// Channels carry PCM directly from the decoder worker to the audio thread.
// The window receives only state changes, so scrolling never drives playback.
function scriptUrl(script) {
  return URL.createObjectURL(new Blob([script], { type:'text/javascript' }))
}

function background(script) {
  const url = scriptUrl(script)
  try { return new Worker(url) } finally { URL.revokeObjectURL(url) }
}

async function bytes(file) {
  const tag = document.getElementById('data-' + file)
  if (tag) {
    const encoded = tag.textContent
    if (Uint8Array.fromBase64) return Uint8Array.fromBase64(encoded)
    const result = new Uint8Array(encoded.length * .75)
    let offset = 0
    for (let i=0; i<encoded.length; i+=65536) {
      const chunk = atob(encoded.slice(i,i+65536))
      for (let j=0; j<chunk.length; j++) result[offset++] = chunk.charCodeAt(j)
    }
    return result.subarray(0,offset)
  }
  const response = await fetch(file, { credentials:'omit' })
  if (!response.ok) throw new Error('Bestand ontbreekt')
  return new Uint8Array(await response.arrayBuffer())
}

class Player {
  constructor(onMessage) {
    this.onMessage = onMessage
    this.generation = 0
    this.command = 0
    this.playing = false
    this.standby = null
    this.outputId = ''
    this.volume = .8
    this.sleeper = null
    this.additions = []
  }

  async setup() {
    const context = this.audio = new AudioContext({ sampleRate:48000, latencyHint:'playback' })
    if (!context.audioWorklet || context.sampleRate !== 48000 || !isSecureContext) throw Error('Geen Web Audio')
    // file:// pages have an opaque origin in Chromium. A data module also
    // works there when a blob module is rejected by the worklet loader.
    await context.audioWorklet.addModule('data:text/javascript;charset=utf-8,' + encodeURIComponent(bundle.processor), { credentials:'omit' })
    const node = this.node = new AudioWorkletNode(context, 'radio-output', { outputChannelCount:[2], numberOfInputs:0 })
    this.gain = context.createGain()
    this.sleepGain = context.createGain()
    this.gain.gain.value = this.volume
    node.connect(this.gain).connect(this.sleepGain).connect(context.destination)
    const bridge = new MessageChannel()
    node.port.postMessage({ port:bridge.port1, id:0 }, [bridge.port1])
    node.port.onmessage = ({ data }) => {
      if (data.id === this.generation && this.playing) this.onMessage(data)
    }
    const binary = await bytes('radio.wasm')
    const files = await Promise.all(bundle.library.map(async item => [item.file,await bytes(item.file)]))
    const thread = this.thread = background(bundle.worker)
    await new Promise((resolve,reject) => {
      thread.onmessage = ({ data }) => {
        if (data.type === 'ready') resolve()
        else if (data.type === 'sleep') this.onMessage(data)
        else if (data.id === this.generation) {
          if (data.type === 'tuned') this.node.port.postMessage({ id:data.id })
          else this.onMessage(data)
        }
      }
      thread.onerror = error => {
        reject(error)
        if (this.ready) this.fail()
      }
      thread.postMessage({ type:'init', origin:location.origin, binary, files, library:bundle.library, port:bridge.port2 },
        [bridge.port2, binary.buffer, ...files.map(entry => entry[1].buffer)])
    })
    for (const added of this.additions) this.send('personal', added)
    if (this.outputId) await context.setSinkId(this.outputId)
    this.ready = true
  }

  send(type, data) {
    this.thread?.postMessage({ type, ...data })
  }

  async start(station, tracks, options) {
    this.playing = true
    const order = ++this.command
    try {
      if (!this.pending) this.pending = this.setup()
      // Resume within the user gesture, before fetching the decoder.
      await Promise.all([this.pending, this.audio?.resume()])
      if (order !== this.command) return
      this.arm(this.sleeper)
      if (this.standby === station.id) {
        this.send('resume', { tracks, options })
        return
      }
      this.standby = station.id
      this.generation++
      this.node.port.postMessage({ id:0 })
      this.send('tune', { id:this.generation, station, tracks, options })
    } catch (error) { console.error('Radio', error); if (order === this.command) this.fail() }
  }

  fail() {
    this.pause()
    this.ready = false
    this.thread?.terminate()
    this.thread = this.pending = this.standby = null
    this.audio?.close().catch(() => {})
    this.audio = null
    this.onMessage({ type:'error' })
  }

  pause() {
    this.command++
    this.playing = false
    this.send('pause')
    if (this.audio && this.audio.state !== 'closed') this.audio.suspend().catch(() => {})
  }

  setLevel(value) {
    this.volume = value
    if (this.gain) this.gain.gain.setTargetAtTime(value, this.audio.currentTime, .02)
  }

  arm(timer) {
    this.sleeper = timer
    this.send('timer', { timer })
    if (!this.ready || this.audio.state === 'closed') return
    const time = this.audio.currentTime
    const gain = this.sleepGain.gain
    gain.cancelScheduledValues(time)
    gain.setValueAtTime(1,time)
    if (timer) {
      const remaining = Math.max(.001,(timer.until-Date.now())/1000)
      gain.setValueAtTime(1,time+Math.max(0,remaining-5))
      gain.linearRampToValueAtTime(0,time+remaining)
    }
  }

  async add(inputs, fallbackStyle, progress) {
    const scan = background(bundle.scan)
    const binary = await bytes('radio.wasm')
    scan.postMessage({ type:'init', binary }, [binary.buffer])
    try {
      let size = this.additions.reduce((sum, item) => sum + item.bytes.byteLength, 0)
      let added = 0
      for (const file of inputs) {
        if (file.size > 200000000 || size + file.size > 512000000 || !/\.(mp3|flac|wav)$/i.test(file.name)) continue
        if (this.additions.some(a => a.item.file === file.name + ':' + file.size)) continue
        const packet = new Uint8Array(await file.arrayBuffer())
        const result = await new Promise((resolve,reject) => {
          scan.onmessage = event => resolve(event.data)
          scan.onerror = reject
          scan.postMessage({ type:'scan', name:file.name, fallbackStyle, packet }, [packet.buffer])
        })
        if (result?.item) {
          this.additions.push(result)
          this.send('personal', result)
          added++
          size += file.size
          progress(added)
        }
      }
      return added
    } finally { scan.terminate() }
  }
}
