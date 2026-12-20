// The audio device, not a timer in a background tab, sets the pace.
// At most 320 ms of decoded sound sits outside the radio engine.
class RadioOutput extends AudioWorkletProcessor {
  constructor() {
    super()
    this.port.onmessage = ({ data }) => {
      if (data.port) {
        this.bridge = data.port
        this.bridge.onmessage = ({ data }) => {
          if (data.id !== this.id) return
          if (data.type === 'pcm') {
            this.audio.push(data.data)
            this.queued += data.data.length / 2
            this.requested -= data.data.length / 2
            if (data.finish) this.fade = Math.min(9600, this.queued)
          }
        }
      }
      this.id = data.id
      this.audio = []
      this.at = this.queued = this.requested = this.fade = 0
      this.ready = false
    }
  }

  process(inputs, outputs) {
    if (!this.bridge || !this.id) return true
    if (!this.fade && this.queued + this.requested <= 9600) {
      this.requested += 5760
      this.bridge.postMessage({ id: this.id, frames: 5760 })
    }
    const [left, right] = outputs[0]
    if (!this.ready && (this.queued >= 5760 || this.fade)) {
      this.ready = true
      this.port.postMessage({ type: 'audible', id: this.id })
    }
    if (!this.ready) return true
    for (let i = 0; i < left.length; i++) {
      const current = this.audio[0]
      if (!current) {
        this.ready = false
        this.port.postMessage({ type: 'starved', id: this.id })
        break
      }
      // A title-change timer drains the existing PCM before suspension.
      // Starting a pause from the worker would cut up to 320 ms from a song.
      const gain = this.fade ? Math.min(1, (this.queued - 1) / this.fade) : 1
      left[i] = gain * current[this.at++] / 32768
      right[i] = gain * current[this.at++] / 32768
      this.queued--
      if (this.at === current.length) {
        this.audio.shift()
        this.at = 0
      }
      if (this.fade && !this.queued) {
        this.fade = 0
        this.ready = false
        this.port.postMessage({ type: 'sleep', id: this.id })
        break
      }
    }
    return true
  }
}
registerProcessor('radio-output', RadioOutput)
