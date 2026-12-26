// The Spotify app plays its own songs. This side only chooses one, asks the
// Radio program on this computer to start it and tells the engine how far it is.
// Lives in the worker, where a hidden tab cannot slow it down.
class SpotifyLink {
  constructor(origin) {
    this.origin = origin
    this.linked = false
    this.status = null
    this.choices = []
    this.recent = []
    this.asked = 0
    this.serial = 0
    this.song = null
    this.offered = false
  }

  async command(name, data = {}) {
    try {
      const response = await fetch(this.origin + '/spotify/' + name, {
        method:'POST', body:JSON.stringify(data), signal:AbortSignal.timeout(8000),
        headers:{ 'Content-Type':'application/json', 'X-Radio':'1' },
      })
      return response.ok ? await response.json() : null
    } catch { return null }
  }

  reset() {
    this.asked = 0
    this.offered = false
    this.release()
  }

  release() {
    if (!this.song) return
    this.command('stop',{ token:this.song.token })
    this.song = null
  }

  hold(value) {
    if (this.song) this.command(value ? 'hold' : 'resume',{ token:this.song.token })
  }

  // After every rendered batch. The engine raises one request per song.
  follow(radio) {
    const available = this.linked && !!this.status?.ready && this.choices.length > 0
    if (available !== this.offered) {
      this.offered = available
      radio.api.external(+available)
    }
    const { state, request, enough } = radio.outside()
    if (enough && this.song?.playing) {
      this.release()
      radio.api.externalFailed(request)
    }
    if (state === 'requested' && request !== this.asked) {
      this.asked = request
      this.start(radio,request)
    }
  }

  next(radio) {
    const order = radio.rank(this.choices).order.map(i => this.choices[i])
    return order.find(song => !this.recent.includes(song.id)) || order[0]
  }

  async start(radio, request) {
    const choice = this.next(radio)
    if (!choice) return radio.api.externalFailed(request)
    this.recent = [choice.id,...this.recent].slice(0,Math.min(40,Math.floor(this.choices.length/2)))
    const song = this.song = { ...choice, token:Date.now().toString(36) + '-' + ++this.serial, request, playing:false }
    const result = await this.command('play',{ token:song.token, id:song.id, title:song.title })
    // Another song, station or pause overtook this one while the app started.
    if (this.song !== song) {
      if (result?.started) this.command('stop',{ token:song.token })
      return
    }
    const current = radio.outside()
    const started = result?.started && current.request === request && (current.state === 'playing' ||
      radio.api.externalStarted(request,Math.round((result.length - result.position) * 1000) - 3000))
    if (!started) {
      this.release()
      radio.api.externalFailed(request)
      return
    }
    Object.assign(song,{ playing:true, length:result.length, position:result.position, at:performance.now() })
  }

  // A different song within the same interruption.
  skip(radio) {
    if (!this.song?.playing) return false
    const { request } = this.song
    radio.api.externalRemaining(request,-1)
    this.start(radio,request)
    return true
  }

  update(status, radio) {
    this.status = status
    const song = this.song
    if (!song?.playing || status.token !== song.token) return
    if (status.event === 'playing' || status.event === 'held') {
      Object.assign(song,{ length:status.length, position:status.position, at:performance.now(), held:status.event === 'held' })
      radio.api.externalRemaining(song.request,Math.round((status.length - status.position) * 1000) - 3000)
    } else {
      this.song = null
      if (status.event === 'ended') radio.api.externalEnded(song.request)
      else radio.api.externalFailed(song.request)
    }
  }

  // The engine is silent meanwhile and does not know the title.
  describe(state) {
    const song = this.song
    if (!song || !state.filler || state.title) return state
    const passed = song.playing && !song.held ? (performance.now() - song.at) / 1000 : 0
    return { ...state, spotify:true, artist:song.artist, title:song.title, art:song.art || '',
      elapsed:song.playing ? Math.round(Math.min(song.length,song.position + passed) * 1000) : 0,
      total:song.playing ? Math.round(song.length * 1000) : 0 }
  }
}

if (typeof module !== 'undefined') module.exports = SpotifyLink
