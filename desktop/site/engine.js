// One codec, delay buffer, detector and player on Android and the web.
// The worker and the offline replay both use this exact bridge.
class RadioEngine {
  static async create(binary, library = new Map(), trace = null) {
    const engine = new RadioEngine()
    const decoder = new TextDecoder()
    const string = pointer => {
      const bytes = new Uint8Array(engine.api.memory.buffer)
      const end = bytes.indexOf(0, pointer)
      if (end < 0) throw new RangeError('Ongeldige tekst uit de speler')
      return decoder.decode(bytes.subarray(pointer, end))
    }
    const round = x => Math.sign(x) * Math.floor(Math.abs(x) + 0.5)
    const env = {
      trace: trace || (() => {}),
      roundf: round, lroundf: round, cosf: Math.cos, sinf: Math.sin,
      logf: Math.log, log10f: Math.log10, log10: Math.log10,
      readSong(path, offset, dest, capacity) {
        const file = library.get(string(path))
        if (!file || offset < 0 || offset > file.length) return -1
        const packet = file.subarray(offset, offset + capacity)
        new Uint8Array(engine.api.memory.buffer, dest, packet.length).set(packet)
        return packet.length
      },
      measured(frames, gain, style, era, bpm, energy) {
        const name = ['','pop','rock','acoustic','soul','funk'][style]
        engine.measurement = { frames, gain, style:name, era, bpm, energy }
      },
      publish(artist, title, art, status, delay, buffered, elapsed, total, size, filler, pendingLive, buffering, utcMs) {
        engine.state = {
          artist: string(artist), title: string(title), art: string(art), status: string(status),
          delay, buffered, elapsed, total, size, utcMs, filler: !!filler, pendingLive: !!pendingLive, buffering: !!buffering,
        }
      },
    }
    engine.audit = trace ? 1 : 0
    engine.encoder = new TextEncoder()
    const result = await WebAssembly.instantiate(binary, { env })
    engine.api = (result.instance || result).exports
    return engine
  }

  start(station) {
    const index = ['npo2', 'npo5', 'klassiek', 'radio10', 'sky'].indexOf(station)
    if (index < 0) throw new RangeError('Onbekende zender')
    this.api.start(index, this.audit)
    this.station = station
  }

  fields(...values) {
    const data = this.encoder.encode(values.map(s => String(s || '').replaceAll('\0', '')).join('\0') + '\0')
    this.copy(data)
  }

  copy(data) {
    if (data.length > 384 * 1024) throw new RangeError('Pakket te groot')
    new Uint8Array(this.api.memory.buffer, this.api.input(), data.length).set(data)
  }

  add({ file, artist, title, style, era, bpm, energy, frames, gain, personal }) {
    this.fields(file, artist, title, style)
    this.measurement = null
    this.api.song(+era || 0, +bpm || 0, +(energy ?? -1), frames || 0, gain ?? 1, +!!personal)
    return this.measurement
  }

  configure({ lookahead = 12, ads = true, news = false, talk = false, shows = [], avoid = [], artists = [], skipBandsIL = false }) {
    const npo2 = this.station === 'npo2'
    this.api.configure(Math.min(15, Math.max(10, Math.trunc(lookahead) || 12)), +ads, +(npo2 && news), +(npo2 && talk))
    if (shows.length) {
      const names = this.encoder.encode(shows.map(s => s.name).join('\0') + '\0')
      const data = new Uint8Array(shows.length * 16 + names.length)
      const times = new DataView(data.buffer)
      shows.forEach(({ start = 0, end = 0 },i) => {
        times.setFloat64(16*i,start,true)
        times.setFloat64(16*i+8,end,true)
      })
      data.set(names,shows.length * 16)
      this.copy(data)
    }
    this.api.programmes(shows.length)
    if (avoid.length || artists.length) this.fields(...avoid.flatMap(s => [s.artist, s.title]), ...artists)
    this.api.avoid(avoid.length, artists.length, +skipBandsIL)
  }

  metadata({ artist, title, art, start, end }) {
    this.fields(artist, title, art)
    this.api.metadata(start, end || 0)
  }

  streamTitle(text, behindMs, spotMs = 0, spotStartMs = 0) {
    this.fields(text)
    this.api.title(Math.round(behindMs), spotMs, spotStartMs)
  }

  feed(data, arrival, eof = false) {
    for (let offset = 0; offset < data.length || (!data.length && eof && !offset); offset += 8192) {
      const packet = data.subarray(offset, offset + 8192)
      this.copy(packet)
      this.api.feed(packet.length, arrival, +(eof && offset + 8192 >= data.length))
    }
  }

  history(data) {
    this.copy(data)
    this.api.history(data.length)
  }

  rank(choices) {
    for (const { artist, title, style, era, bpm, energy, durationMs } of choices.slice(0, 512)) {
      this.fields(artist, title, style)
      this.api.candidate(+era || 0, +bpm || 0, +(energy ?? -1), +durationMs || 0)
    }
    const count = this.api.rank()
    const [target, ...order] = new Int32Array(this.api.memory.buffer, this.api.input(), count + 1)
    return { target, order }
  }

  render(out, offset = 0) {
    const count = this.api.render()
    if (count) out.set(new Int16Array(this.api.memory.buffer, this.api.pcm(), count * 2), offset)
    return count
  }

  outside() {
    const view = this.api.outside()
    return { state:['off','idle','requested','playing','returning'][view & 7], more:!!(view & 8), enough:!!(view & 16), request:view >> 5 }
  }

  snapshot() {
    this.api.snapshot()
    return this.state
  }
}

if (typeof module !== 'undefined') module.exports = RadioEngine
