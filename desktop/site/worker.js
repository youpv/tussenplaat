const files = new Map()
const personal = new Map()
let radio, library, output, playing, options, station, current
let spotify
let id = 0, wanted = 0, lastState = 0, startedAt = 0, timer = null, lastTrack = null

function notify(type, data = {}) { postMessage({ id, type, ...data }) }
function report(force) {
  if (!force && performance.now() - lastState < 200) return
  lastState = performance.now()
  const state = spotify.describe(radio.snapshot())
  notify('state', { state })
  const current = trackKey(state)
  if (current) lastTrack = current
}

function trackKey(state) {
  return state.title && !state.buffering ?
    [state.filler, state.artist, state.title].join('|').toLowerCase() : null
}

function sleep() {
  setTimer(null)
  playing?.abort()
  playing = null
  spotify.hold(true)
  notify('sleep')
}

function setTimer(value) {
  clearTimeout(timer?.timeout)
  timer = value
  if (timer) {
    if (timer.after) timer.track = lastTrack
    timer.timeout = setTimeout(sleep, Math.max(timer.until - Date.now(), 0))
  }
}

function deliver() {
  if (!playing || !startedAt || performance.now() - startedAt < 700 || !wanted) return
  // The worklet can ask for more than one batch during startup.
  const buffer = new Int16Array(wanted * 2)
  let frames = 0, finish = false
  while (frames < wanted) {
    const n = radio.render(buffer, 2 * frames)
    if (!n) break
    frames += n
    if (timer?.after) {
      // Only a title change confirmed at the listener's cursor counts.
      // Check every 20 ms while armed, independently of screen updates.
      const current = trackKey(spotify.describe(radio.snapshot()))
      if (current && timer.track && timer.track !== current) {
        finish = true
        break
      }
      if (current) timer.track = current
    }
  }
  if (frames) {
    const data = buffer.subarray(0, 2 * frames)
    wanted -= frames
    output.postMessage({ id, type: 'pcm', data, finish }, [data.buffer])
    if (finish) {
      setTimer(null)
      playing.abort()
      playing = null
      spotify.hold(true)
    }
    spotify.follow(radio)
  }
  report()
}

async function prefix(url, signal) {
  if (!url || !options.ads) return
  const stop = new AbortController()
  const close = () => stop.abort()
  const timeout = setTimeout(close, 1500)
  signal.addEventListener('abort', close, { once: true })
  try {
    const res = await fetch(url, { signal: stop.signal, credentials: 'omit' })
    if (!res.ok || +res.headers.get('icy-metaint')) return
    const history = new Uint8Array(384 * 1024)
    const reader = res.body.getReader()
    let n = 0
    while (n < history.length) {
      const { done, value } = await reader.read()
      if (done) return
      const part = value.subarray(0, history.length - n)
      history.set(part, n)
      n += part.length
    }
    return history
  } catch { /* the main stream works independently */ }
  finally {
    clearTimeout(timeout)
    close()
    signal.removeEventListener('abort', close)
  }
}

const delay = ms => new Promise(resolve => setTimeout(resolve, ms))

async function triton(stream, mount, session, signal, cue) {
  const target = new URL(stream.url)
  if (target.protocol !== 'https:' || !target.hostname.endsWith('.live.streamtheworld.com')) return
  target.pathname = '/' + mount + '_SBM'
  target.search = new URLSearchParams({ sbmid: session })
  let retry = 1000
  while (!signal.aborted) {
    try {
      const result = await fetch(target, { signal, credentials: 'omit', headers: { Accept: 'text/event-stream' } })
      await sideband(result, point => { if (!signal.aborted) cue(point) })
    } catch { /* Sideband loss must never close a playing socket. */ }
    if (signal.aborted) return
    await delay(retry)
    retry = Math.min(30000, retry * 2)
  }
}

async function listen(owner, resumed = false) {
  // Icecast repeats the last seconds on a new connection and the engine
  // removes the overlap, so a quick reconnect is inaudible.
  let retry = 250
  let opening = true
  while (!owner.signal.aborted) {
    const connection = new AbortController()
    const { signal } = connection
    const cancel = () => connection.abort()
    owner.signal.addEventListener('abort', cancel, { once: true })
    let timeout = setTimeout(cancel, 13000)
    try {
      const earlier = opening ? prefix(station.history, signal) : null
      const session = station.mount ? crypto.randomUUID() : null
      const url = new URL(station.url)
      if (session) url.searchParams.set('sbmid', session)
      // With the browser's default headers the Radio 10 gateway ends the response
      // at 32 KiB. An open media range keeps the stream and sideband alive.
      const res = await fetch(url, {
        credentials: 'omit', signal, headers: session ? { Range:'bytes=0-' } : { 'Icy-MetaData': '1' },
      })
      if (!res.ok || !res.headers.get('content-type')?.startsWith('audio/')) throw new Error('Geen audio')
      const events = []
      if (session) triton(res, station.mount, session, signal, cue => {
        if (cue.track) {
          radio.metadata(cue.track)
          notify('track', { track: cue.track })
        }
        events.push(cue)
      })
      const before = await earlier
      if (signal.aborted) break
      if (before) radio.history(before)
      const interval = +res.headers.get('icy-metaint') || 0
      radio.api.connect(interval, +resumed)
      opening = false
      let bytes = 0
      for await (const data of res.body) {
        if (signal.aborted) break
        clearTimeout(timeout)
        // Longer than this and the 12 s buffer runs out before the reconnect.
        timeout = setTimeout(cancel, 4000)
        if (!startedAt) {
          startedAt = performance.now()
          setTimeout(deliver, 715)
        }
        radio.feed(data, Date.now())
        resumed = false
        bytes += data.length
        while (bytes >= 4096 && events.length && events[0].at <= bytes / 16) {
          applyTritonCue(radio, events.shift(), bytes / 16)
        }
        retry = 250
        deliver()
      }
    } catch (error) {
      if (!owner.signal.aborted) console.warn('Verbinding', error.message, error.stack)
      if (!owner.signal.aborted) notify('retry')
    } finally {
      clearTimeout(timeout)
      owner.signal.removeEventListener('abort', cancel)
      cancel()
    }
    if (owner.signal.aborted) break
    await delay(retry)
    retry = Math.min(16000, retry * 2)
  }
}

function tune(data) {
  playing?.abort()
  spotify.reset()
  id = data.id
  wanted = startedAt = lastState = 0
  lastTrack = null
  station = data.station
  options = data.options
  radio.start(station.id)
  radio.configure(options)
  for (const item of library) radio.add(item)
  for (const item of personal.values()) radio.add(item)
  for (const track of data.tracks) radio.metadata(track)
  if (timer?.after) timer.track = null
  notify('tuned')
  playing = new AbortController()
  listen(playing)
  report(true)
}

onmessage = async ({ data }) => {
  switch (data.type) {
    case 'init':
      output = data.port
      output.onmessage = ({ data }) => {
        if (data.id !== id) return
        wanted = Math.min(wanted + data.frames, 57600)
        deliver()
      }
      for (const [file, bytes] of data.files) files.set(file, bytes)
      library = data.library
      radio = await RadioEngine.create(data.binary, files)
      spotify = new SpotifyLink(data.origin)
      notify('ready')
      break
    case 'tune': tune(data); break
    case 'timer': setTimer(data.timer); break
    case 'pause':
      playing?.abort()
      playing = null
      spotify.hold(true)
      break
    // Sent when the listener links the app and whenever its state changes.
    case 'spotify':
      if ('linked' in data) spotify.linked = data.linked
      if (data.choices) spotify.choices = data.choices
      if (data.status) spotify.update(data.status, radio)
      if (id) report(true)
      break
    case 'resume':
      if (!id || playing) break
      options = data.options
      radio.configure(options)
      for (const track of data.tracks) radio.metadata(track)
      playing = new AbortController()
      spotify.hold(false)
      listen(playing, true)
      report(true)
      break
    case 'skip': if (id && !spotify.skip(radio)) radio.api.skip(); break
    case 'live': if (id) radio.api.live(); break
    case 'config':
      options = data.options
      if (id) radio.configure(options)
      break
    case 'tracks':
      if (id && station.id === data.station) for (const track of data.tracks) radio.metadata(track)
      break
    case 'rank':
      if (id) notify('matches', { ...radio.rank(data.choices), query: data.query })
      break
    case 'personal': {
      // Measure away from the output loop to avoid draining its PCM queue.
      const { item } = data
      files.set(item.file, data.bytes)
      personal.set(item.file, item)
      if (id) radio.add(item)
      break
    }
  }
}
