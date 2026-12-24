const $ = id => document.getElementById(id)
const all = selector => [...document.querySelectorAll(selector)]
const root = document.documentElement
const player = new Player(onPlayback)
const lists = new Map(stations.map(s => [s.id,[]]))
const clock = new Intl.DateTimeFormat('nl-NL', { hour:'2-digit', minute:'2-digit' })

function read(name) {
  try { return JSON.parse(localStorage.getItem('radio.' + name)) }
  catch { return null }
}
function persist(name, value) {
  try { localStorage.setItem('radio.' + name, JSON.stringify(value)); return true }
  catch { return false }
}
function readList(name) {
  const songs = read(name)
  return Array.isArray(songs) ? songs.filter(s => typeof s?.title === 'string' && typeof s.artist === 'string'
    && typeof s.when === 'number' && Number.isFinite(new Date(s.when).getTime()) && typeof s.station === 'string') : []
}
function seconds(ms) {
  const s = Math.max(0, Math.ceil(ms / 1000))
  return Math.floor(s/60) + ':' + String(s%60).padStart(2,'0')
}
function create(tag, text, className) {
  const node = document.createElement(tag)
  if (text) node.textContent = text
  if (className) node.className = className
  return node
}
function symbol(name) {
  const i = create('i')
  i.dataset.icon = name
  i.innerHTML = icon(name)
  return i
}
function label(element, name, key) {
  element.setAttribute('aria-label', name)
  element.title = key ? name + ' (' + key + ')' : name
}
function glyph(button, name) {
  const old = button.querySelector('i')
  if (old?.dataset.icon !== name) old ? old.replaceWith(symbol(name)) : button.prepend(symbol(name))
}
let avoid = readList('avoid').filter(song => song.artist.length <= 180 && song.title.length <= 240).slice(0,200)
function changeRule(song, add) {
  const others = avoid.filter(s => s.artist !== song.artist || s.title !== song.title)
  avoid = add ? [song, ...others].slice(0, 200) : others
  const stored = persist('avoid',avoid)
  player.send('config',{ options:options() })
  showRules()
  if (!stored) message('Tussenplaat onthoudt dit alleen zolang dit venster open is.')
  return stored
}
function showRules() {
  $('omitted').hidden = !avoid.length
  $('omitted-count').textContent = ' · ' + avoid.length
  $('omitted-list').replaceChildren()
  for (const song of avoid) {
    const row = create('div',null,'row')
    const allow = create('button','Weer toestaan','link')
    label(allow,'Weer toestaan · ' + song.title + ' van ' + song.artist)
    allow.onclick = () => {
      clearTimeout(toastTimeout)
      $('toast').replaceChildren()
      changeRule(song,false)
      const focus = $('omitted-list').querySelector('button') || $('artist-name')
      focus.focus()
    }
    row.append(create('span',song.artist + ' · ' + song.title),allow)
    $('omitted-list').append(row)
  }
}
function offerRule(song, saved = false) {
  if (!song || song.artist.length > 180 || song.title.length > 240) return
  clearTimeout(toastTimeout)
  const button = create('button',saved ? 'Weer toestaan' : 'Voortaan overslaan')
  button.onclick = () => {
    if (changeRule(song,!saved)) {
      offerRule(song,!saved)
      $('toast').querySelector('button').focus({ preventScroll:true })
    }
  }
  $('toast').replaceChildren(create('span',song.title + ' · ' + song.artist), button)
  toastTimeout = setTimeout(() => $('toast').replaceChildren(),10000)
}
let toastTimeout
function message(text) {
  clearTimeout(toastTimeout)
  $('toast').textContent = text
  toastTimeout = setTimeout(() => { $('toast').textContent = '' }, 3900)
}

const switches = { ads:true, news:false, talk:false, skipBandsIL:false, artwork:true, remember:true }
const previous = read('settings')
const settings = { lookahead:12,theme:'auto',level:80 }
for (const [k,v] of Object.entries(switches)) settings[k] = typeof previous?.[k] === 'boolean' ? previous[k] : v
if ([10,12,15].includes(previous?.lookahead)) settings.lookahead = previous.lookahead
if (['auto','light','dark'].includes(previous?.theme)) settings.theme = previous.theme
if (Number.isInteger(previous?.level) && previous.level >= 0 && previous.level <= 100) settings.level = previous.level
settings.spotify = previous?.spotify === true
// The first versions had one switch per artist. Keep what was chosen there.
settings.artists = Array.isArray(previous?.artists) ? previous.artists.filter(name => typeof name === 'string' && name).slice(0,100) :
  ['Ella Langley','Ed Sheeran','Taylor Swift','Alex Warren','Stella Lefty'].filter(name => previous?.['skip' + name.replace(' ','')] === true)
const dark = matchMedia('(prefers-color-scheme: dark)')
function theme() {
  root.dataset.tone = settings.theme === 'auto' ? (dark.matches ? 'dark' : 'light') : settings.theme
}
function options() {
  const guide = guides.get(selected.id)
  const shows = guide ? showRulesFor([...guide.ignored],guide.slots) : []
  return { ads:settings.ads, news:settings.news, talk:settings.talk, lookahead:settings.lookahead, shows, avoid, artists:settings.artists, skipBandsIL:settings.skipBandsIL }
}
function configure() {
  persist('settings',settings)
  player.send('config',{ options:options() })
  theme()
  render()
}
dark.addEventListener('change',theme)
theme()
let selected = stations.find(s => s.id === read('station')) || stations[0]
let saved = readList('saved'), heard = readList('heard')
let state = null, audible = false, fault = '', lastTrack = '', mediaTrack = ''
let timer = null, timerId, muted = false, mini, lastCover = '', selectedTab = 'saved'
let proposed = [], matches = [], query = 0, pendingSkip = false
const currentList = () => lists.get(selected.id)
const latest = () => currentList().findLast(item => item.start <= Date.now() && (!item.end || item.end > Date.now()))
const library = () => player.additions.map(entry => entry.item)
function current() {
  if (!state?.title || !state.artist || state.artist === selected.name) return null
  const match = currentList().findLast(track => key(track) === key(state))
  return { artist:state.artist,title:state.title,station:state.spotify ? 'Spotify' : state.filler ? 'Eigen muziek' : selected.name,
    when:Date.now(),id:match?.id,art:coverUrl(state.art) }
}
function onPlayback(event) {
  switch(event.type) {
    case 'state':
      state = event.state
      if (state.filler && pendingSkip) pendingSkip = false
      break
    case 'audible': audible = true; fault = ''; break
    case 'starved': audible = false; break
    case 'retry': fault = 'Opnieuw verbinden…'; break
    case 'error': fault = 'Afspelen mislukt. Open Tussenplaat in een recente browser en probeer het opnieuw.'; break
    case 'sleep': endSleep(); return
    case 'track':
      lists.set(selected.id,[...currentList().filter(t => t.start !== event.track.start),event.track].slice(-50))
      presets()
      return
    case 'matches':
      if (event.query !== query) return
      showMatches(event)
      return
  }
  render()
}

function updateCover(url) {
  if (lastCover === url) return
  lastCover = url
  const image = $('cover')
  image.hidden = true
  if (!url) { image.removeAttribute('src'); return }
  image.onload = () => { if (url === lastCover) image.hidden = false }
  image.onerror = () => { image.hidden = true }
  image.src = url
}

function render() {
  const active = player.playing, waiting = active && !audible
  const real = current(), preview = !state ? latest() : null
  const title = state?.title || preview?.title || selected.name
  const artist = title === selected.name ? selected.description : state?.artist || preview?.artist || selected.name
  const filler = !!state?.filler
  const back = state?.delay || 0
  root.dataset.playing = String(active && audible)
  const set = (id, value) => { if ($(id).textContent !== value) $(id).textContent = value }
  const reason = state?.status?.replace(/ overslaan$/,'')
  set('broadcast',waiting ? 'Verbinden' : active ? (state?.spotify && reason === 'Eigen muziek' ? 'Spotify' : filler ? reason : 'Op de radio') : state ? 'Gepauzeerd' : 'Nu op')
  set('station', selected.name + (state?.spotify ? ' · Spotify' : ''))
  set('title',selected.id === 'klassiek' && !filler ? title.replace(/ - compleet$/, '') : title)
  set('artist',filler ? artist : artistLabel(selected.id, artist))
  $('artist').title = artist
  $('title').parentElement.dataset.length = title.length > 58 ? 'epic' : title.length > 28 ? 'long' : title.length > 16 ? 'medium' : 'short'
  updateCover(settings.artwork ? coverUrl(state?.art || preview?.art) : '')
  const filter = settings.ads ? 'Reclamefilter aan' : 'Reclamefilter uit'
  const timing = real ? currentList().findLast(song => key(real) === key(song)) : preview
  const at = state?.utcMs || Date.now()
  const progress = timing && timing.start <= at && timing.end > at ? seconds(at-timing.start) + ' / ' + seconds(timing.end-timing.start) : ''
  const currentStatus = state?.spotify && !state.total ? 'Spotify starten…' : filler ? seconds(state.elapsed) + ' / ' + seconds(state.total) + ' · uitzending bewaard'
    : back >= 1000 ? seconds(back) + ' achter op live' : progress || settings.lookahead + ' s vooruitluisteren'
  set('status', fault || (pendingSkip && !filler ? 'Een nummer kiezen…' :
    waiting ? (state?.buffered ? 'Buffer vullen · ' + seconds(state.buffered) : 'Stream openen…') : currentStatus))
  $('filters').querySelector('span').textContent = filter
  $('filters').classList.toggle('off',!settings.ads)
  set('quality',selected.bitrate + ' kbps · Stereo')
  const pos = filler && state.total ? state.elapsed/state.total :
    waiting ? (state?.buffered || 0)/(settings.lookahead*1000) : 1 - back / Math.max(60000,Math.ceil(back/60000)*60000)
  $('needle').style.left = (Math.min(1,Math.max(0,pos))*100) + '%'
  set('behind',state?.pendingLive ? 'Straks live' : (filler || back >= 1000) ? 'Naar live' : 'Live')
  $('live').disabled = !active || waiting || state?.pendingLive || (!filler && back < 1000)
  glyph($('play'),active ? 'pause' : 'play')
  label($('play'),active ? 'Pauzeren' : 'Afspelen','spatie')
  $('skip').disabled = !active || !audible || (filler && !state.spotify) || pendingSkip
  label($('skip'),filler && !state.spotify ? 'Overslaan kan weer na dit nummer' : 'Nummer overslaan','S')
  const canKeep = real || preview
  const kept = canKeep && saved.some(song => key(canKeep) === key(song))
  $('save').disabled = !canKeep
  $('save').setAttribute('aria-pressed',String(!!kept))
  label($('save'),kept ? 'Uit bewaard halen' : 'Nummer bewaren','B')
  const identity = selected.id + '|' + title + '|' + artist
  if (mediaTrack !== identity + lastCover) {
    mediaTrack = identity + lastCover
    document.title = title === selected.name ? title : title + ' · ' + selected.name
    if ('mediaSession' in navigator) {
      const art = settings.artwork && coverUrl(state?.art || preview?.art)
      navigator.mediaSession.metadata = new MediaMetadata({ title, artist, album:selected.name, artwork:art ? [{ src:art }] : [] })
    }
  }
  if (lastTrack !== identity) {
    if (active && audible && real && settings.remember && key(heard[0] || {}) !== key(real)) {
      heard = [real,...heard].slice(0,100)
      persist('heard',heard)
      if ($('collection').open && selectedTab === 'history') showSongs()
    }
    if (active && audible && real) lastTrack = identity
    else if (!active && !state) lastTrack = ''
  }
  if ('mediaSession' in navigator) navigator.mediaSession.playbackState = active ? 'playing' : 'paused'
  if (mini) drawMini()
}

function tune(station, start = true) {
  if (selected !== station || !root.dataset.ready) {
    root.dataset.ready = 'true'
    selected = station
    state = null
    lastTrack = ''
    fault = ''
    pendingSkip = false
    audible = false
    persist('station',station.id)
    root.dataset.station = station.id
    $('print').innerHTML = poster(station)
    presets()
  }
  if (guides.get(station.id)?.ignored.size) refreshGuide(station)
  if (start && (!player.playing || player.standby !== station.id)) {
    fault = ''
    player.start(station, currentList().slice(-12), options()).then(shareSpotify)
  }
  render()
}
function pause() {
  player.pause()
  fault = ''
  pendingSkip = false
  render()
}
function toggle() { if (player.playing) pause(); else tune(selected) }
function skip() {
  if ($('skip').disabled) return
  offerRule(current())
  pendingSkip = !state.filler
  player.send('skip')
  setTimeout(() => {
    if (pendingSkip) { pendingSkip = false; render() }
  },1800)
  render()
}
function goLive() {
  if ($('live').disabled) return
  player.send('live')
  if (state?.filler) message('Na dit nummer ga je terug naar live.')
}
function volume() {
  const level = muted ? 0 : settings.level
  player.setLevel(level/100)
  $('level').value = level
  $('level').style.setProperty('--volume',level+'%')
  glyph($('mute'),level ? 'volume' : 'muted')
  label($('mute'),level ? 'Geluid uit' : 'Geluid aan','M')
}
function mute() {
  if (settings.level === 0) { settings.level = 60; muted = false }
  else muted = !muted
  volume()
}
function remember(song) {
  if (!song) return
  const exists = saved.some(row => key(row) === key(song))
  saved = exists ? saved.filter(row => key(row) !== key(song)) :
    [{ artist:song.artist, title:song.title, id:song.id, station:song.station || selected.name, when:Date.now() },...saved]
  const stored = persist('saved',saved)
  if (!$('collection').open) message(exists ? 'Uit bewaard gehaald' : stored ? 'Nummer bewaard' : 'Bewaard tot je dit tabblad sluit')
  render()
}
function save() { remember(current() || (!state && latest())) }

function presets() {
  for (const [index,station] of stations.entries()) {
    const button = $('preset-'+station.id)
    const song = lists.get(station.id).findLast(t => t.start <= Date.now() && (!t.end || t.end > Date.now()))
    const subtitle = song ? artistLabel(station.id,song.artist) : station.description
    const details = song ? song.artist + ' · ' + song.title : station.description
    button.setAttribute('aria-pressed', String(station === selected))
    button.title = station.name + ' · ' + details + ' (' + (index + 1) + ')'
    button.querySelector('.station-info span').textContent = subtitle
  }
}

async function refresh(station) {
  try {
    const response = await fetch(station.tracks,{ credentials:'omit',signal:AbortSignal.timeout(8000) })
    if (!response.ok) return
    const songs = playlist(await response.json())
    if (!songs.length) return
    lists.set(station.id,songs)
    if (selected === station) {
      player.send('tracks',{ station:station.id,tracks:songs.slice(-12) })
      shareSpotify()
      render()
    }
    presets()
  } catch { /* The audio carries titles even when the playlist is offline. */ }
}
function refreshAll() {
  if (guides.get(selected.id)?.ignored.size) refreshGuide(selected)
  for (const station of stations) if (station.tracks && (station === selected || !document.hidden)) refresh(station)
}

function updateClock() {
  $('timer').classList.toggle('running',!!timer)
  $('cancel').hidden = !timer
  const left = timer ? timer.until-Date.now() : 0
  if (timer && left <= 0) { endSleep(); return }
  const time = timer ? (timer.after ? 'Na dit nummer' : seconds(left)) : 'Slaaptimer'
  $('time-left').textContent = time
  $('sleep-state').textContent = !timer ? 'Kies wanneer de radio stopt.' : timer.after ?
    'De radio stopt na dit nummer, uiterlijk om ' + clock.format(timer.until) + '.' :
    'Nog ' + seconds(left) + '. De radio stopt om ' + clock.format(timer.until) + '.'
  label($('timer'),timer ? 'Slaaptimer · ' + time : time)
  for (const button of all('[data-minutes]'))
    button.setAttribute('aria-pressed',String(+button.dataset.minutes === timer?.minutes))
}

function setSleep(minutes) {
  clearTimeout(timerId)
  timer = minutes ? { minutes, after:minutes === -1, until:Date.now()+(minutes === -1 ? 15 : minutes)*60000 } : null
  if (timer) timerId = setTimeout(endSleep, timer.until-Date.now())
  player.arm(timer)
  updateClock()
  if ($('sleep').open) $('sleep').close()
}
function endSleep() {
  if (!timer) return
  pause()
  setSleep(0)
  message('De slaaptimer heeft de radio gepauzeerd.')
}
function chooseTab(tab) {
  selectedTab = tab
  for (const button of all('[data-tab]')) button.setAttribute('aria-pressed',String(button.dataset.tab === tab))
  $('explain').textContent = {
    saved:'Je bewaarde nummers staan op deze computer.',
    history:settings.remember ? 'De laatste 100 nummers die je hier hebt gehoord.' : 'Je luistergeschiedenis staat uit.',
    suggestions:'De speler kiest nummers die bij de zender passen. Je opent ze in Spotify.',
    local:'Tijdens reclame gaan je eigen nummers voor. Zonder tags leest Tussenplaat de naam uit ‘Artiest - Titel.flac’. Mp3, FLAC en WAV werken.',
  }[tab]
  $('local-files').hidden = tab !== 'local'
  $('clear').hidden = tab !== 'history' || !heard.length
  $('search').hidden = tab === 'local'
  $('search').value = ''
  if (tab === 'suggestions') discover()
  else showSongs()
}

function showMatches({ target,order }) {
  if (selectedTab !== 'suggestions') return
  matches = order.map(i => proposed[i])
  $('explain').textContent = 'Gekozen voor ' + selected.name + ' op stijl' + (target ? ' en speelduur' : '') +
    '. Open je een nummer in Spotify, dan pauzeert de radio.'
  showSongs()
}

let previewEngine
async function discover() {
  const request = ++query
  const airing = currentList().filter(t => t.start <= Date.now())
  proposed = candidates(selected.id,airing,bundle.catalogue,current())
  matches = []
  $('songs').textContent = 'Passende nummers zoeken…'
  if (player.standby === selected.id && player.ready) {
    player.send('rank',{ choices:proposed,query:request })
    return
  }
  try {
    previewEngine ||= bytes('radio.wasm').then(binary => RadioEngine.create(binary))
    const engine = await previewEngine
    if (query !== request) return
    engine.start(selected.id)
    engine.configure(options())
    for (const tr of airing) engine.metadata(tr)
    showMatches(engine.rank(proposed))
  } catch {
    $('songs').textContent = 'Kan de muzieklijst niet lezen. Probeer het opnieuw.'
    previewEngine = null
  }
}

function showSongs() {
  const source = { saved, history:heard, suggestions:matches, local:library() }[selectedTab]
  const filter = key({ title:$('search').value })
  const songs = source.filter(s => key(s).includes(filter))
  const target = $('songs')
  target.replaceChildren()
  if (!songs.length) {
    target.append(create('p',filter ? 'Geen nummer gevonden.' : {
      saved:'Tik op het hartje bij een nummer dat je wilt bewaren.',
      history:'Zodra je een nummer hebt gehoord, vind je het hier terug.',
      local:'Er zijn nog geen eigen nummers gekozen.',
      suggestions:'Geen passende nummers gevonden.',
    }[selectedTab]))
    return
  }
  for (const song of songs.slice(0,200)) {
    const row = create('div',null,'song')
    const info = create('div')
    info.append(create('strong',song.title),create('span',song.artist))
    const local = selectedTab === 'local'
    const duration = local ? song.frames/48 : +song.durationMs
    if (duration) {
      const extra = [song.estimate ? '± ' + seconds(duration) : seconds(duration)]
      if (+song.era > 0) extra.push(song.era)
      if (+song.bpm > 0) extra.push(song.bpm+' BPM')
      info.append(create('small',extra.join(' · ')))
    } else {
      const when = new Date(song.when)
      info.append(create('small',[song.station,when.toLocaleDateString('nl-NL',{ day:'numeric', month:'short' }),clock.format(when)].join(' · ')))
    }
    const actions = create('div',null,'song-actions')
    if (!local) {
      const heart = create('button',null,'icon')
      heart.append(symbol('heart'))
      const update = () => {
        const kept = saved.some(row => key(row) === key(song))
        heart.setAttribute('aria-pressed',String(kept))
        label(heart,(kept ? 'Verwijder ' : 'Bewaar ') + song.title)
      }
      update()
      heart.onclick = () => {
        remember(song)
        if (selectedTab === 'saved') showSongs()
        else update()
      }
      const open = create('a','Spotify')
      open.append(symbol('external'))
      open.href = spotifyUrl(song)
      open.target = '_blank'
      open.rel = 'noopener noreferrer'
      label(open,(song.id ? 'Open ' : 'Zoek ') + song.title + ' in Spotify')
      open.onclick = () => { if (player.playing) pause() }
      actions.append(heart,open)
    }
    row.append(info,actions)
    target.append(row)
  }
}

function showPane(name) {
  for (const tab of all('[role=tab]')) {
    const chosen = tab.id === 'tab-' + name
    tab.setAttribute('aria-selected',String(chosen))
    tab.tabIndex = chosen ? 0 : -1
    $(tab.getAttribute('aria-controls')).hidden = !chosen
  }
}

function skipArtist(value, add) {
  const name = value.trim().replace(/\s+/g,' ')
  const same = other => key({ title:other }) === key({ title:name })
  if (!key({ title:name })) return false
  if (add && settings.artists.some(same)) {
    $('artist-state').textContent = name + ' staat al in de lijst.'
    return false
  }
  if (add && settings.artists.length >= 100) {
    $('artist-state').textContent = 'De lijst is vol. Haal eerst een artiest weg.'
    return false
  }
  settings.artists = add ? [...settings.artists,name] : settings.artists.filter(other => !same(other))
  $('artist-state').textContent = add ? 'Je hoort ' + name + ' niet meer.' : name + ' mag weer.'
  configure()
  showArtists()
  return true
}

function showArtists() {
  $('artist-list').replaceChildren(...[...settings.artists].sort((a,b) => a.localeCompare(b,'nl')).map(name => {
    const item = create('li')
    const remove = create('button',null,'icon')
    remove.append(symbol('close'))
    label(remove,name + ' weer toestaan')
    remove.onclick = () => { skipArtist(name,false); $('artist-name').focus() }
    item.append(create('span',name),remove)
    return item
  }))
  const now = state?.filler ? null : current() || latest()
  const name = now && now.artist !== selected.name && now.artist.length <= 180 ? now.artist : ''
  const listed = settings.artists.some(other => key({ title:other }) === key({ title:name }))
  $('artist-current').hidden = !name || listed
  $('artist-current').textContent = name + ' overslaan (nu op de radio)'
  $('artist-current').onclick = () => { skipArtist(name,true); $('artist-name').focus() }
}

// Only the Radio program on this computer can reach the Spotify app. A page
// opened as a file or from a website has no such partner.
const hosted = location.protocol === 'http:' && location.hostname === '127.0.0.1'
const phone = matchMedia('(pointer:coarse) and (max-width:760px)').matches
// A page opened from its own folder knows where the program is. A downloaded
// copy has no such program next to it.
const home = location.protocol === 'file:' ? decodeURIComponent(location.pathname).match(/^(.*)\/build\/Radio\.html$/)?.[1] : null
let spotifyApp = null
function shareSpotify() {
  if (hosted) player.send('spotify',{ linked:settings.spotify, status:spotifyApp,
    choices:candidates(selected.id,currentList().filter(t => t.start <= Date.now()),bundle.catalogue,current()).filter(song => song.id) })
}
function linkSpotify(value) {
  settings.spotify = value
  persist('settings',settings)
  shareSpotify()
  if (value && spotifyApp?.reason === 'closed') openSpotify()
  showSources()
}
async function openSpotify() {
  $('spotify-link').disabled = true
  try { await fetch('/spotify/open',{ method:'POST',body:'{}',headers:{ 'Content-Type':'application/json','X-Radio':'1' } }) }
  catch { spotifyApp = null }
  setTimeout(() => { $('spotify-link').disabled = false },3000)
  showSources()
}
function showSources() {
  const app = spotifyApp?.app || 'Spotify', reason = spotifyApp?.reason
  const linked = hosted && settings.spotify
  const offer = 'Spotify speelt tijdens reclame een nummer dat bij de zender past.'
  const text = !hosted ? offer + (phone ? ' Op je telefoon koppel je Spotify in de Android-app van Radio.' : ' Daarvoor heeft Tussenplaat een klein programma op je computer nodig. Dat werkt op Linux.') :
    !spotifyApp ? 'Tussenplaat op deze computer reageert niet. Start Tussenplaat opnieuw vanuit je programmamenu.' :
    reason === 'missing' ? 'Er staat geen Spotify-app op deze computer. Spotifast en de app van Spotify werken allebei.' :
    !linked ? offer + (app === 'Spotify' ? '' : ' Tussenplaat gebruikt ' + app + ' op deze computer.') :
    reason === 'closed' ? app + ' is gesloten. Tot die tijd hoor je andere muziek.' :
    reason === 'busy' ? app + ' speelt al iets. Pauzeer het, dan kan Tussenplaat zelf een nummer kiezen.' :
    app + ' speelt tijdens reclame een nummer dat bij de zender past.'
  $('spotify-state').textContent = text
  $('spotify-card').classList.toggle('linked',linked && !reason && !!spotifyApp)
  $('spotify-crossfade').hidden = !linked
  $('spotify-setup').hidden = hosted || phone || !home
  $('spotify-guide').hidden = hosted || phone || !!home
  $('spotify-actions').hidden = !hosted
  $('spotify-link').hidden = !hosted || !spotifyApp || reason === 'missing' || (linked && reason !== 'closed')
  $('spotify-link').textContent = linked ? app + ' openen' : 'Spotify koppelen'
  $('spotify-unlink').hidden = !linked
  const nav = linked ? 'Spotify gekoppeld' : 'Spotify koppelen'
  $('spotify-nav').querySelector('span').textContent = nav
  $('spotify-nav').classList.toggle('running',linked)
  label($('spotify-nav'),nav)
  const count = player.additions.length
  $('own-state').textContent = count ? (count === 1 ? '1 nummer staat klaar.' : count + ' nummers staan klaar.') + ' Ze gaan voor op de muziek van Radio.' :
    'Speel je eigen mp3-, FLAC- of WAV-bestanden. Ze blijven op deze computer.'
}

function openPanel(id, tab = id === 'settings' ? 'music' : 'saved') {
  if (id === 'settings') {
    showPane(tab)
    showRules()
    showArtists()
    showSources()
    $('guide-station').value = selected.guide ? selected.id : 'npo2'
    $('show-search').value = ''
    showCount()
    if ($('programmes').open) openGuide()
  }
  if (id === 'collection') chooseTab(tab)
  if (id === 'sleep') updateClock()
  $(id).showModal()
}
async function miniPlayer() {
  if (mini) { mini.close(); return }
  try {
    const win = await documentPictureInPicture.requestWindow({ width:370,height:158 })
    mini = win
    const doc = win.document
    doc.documentElement.lang = 'nl'
    doc.title = 'Tussenplaat'
    doc.head.append(document.querySelector('style').cloneNode(true))
    const style = create('style')
    style.textContent = 'body{display:grid;align-content:center;min-height:100vh;padding:14px;gap:12px}strong,small{display:block;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}strong{font-size:19px;letter-spacing:-.03em}small{color:var(--soft)}.transport{justify-content:space-between}.play{width:50px}.skip span{display:inline}#mini-info{min-width:0}'
    doc.head.append(style)
    const info = create('div',null)
    info.id = 'mini-info'
    info.append(create('strong'), create('small'))
    const controls = create('div',null,'transport')
    for (const id of ['play','skip','save','mute']) {
      const button = $(id).cloneNode(true)
      button.onclick = () => $(id).click()
      controls.append(button)
    }
    doc.body.append(info,controls)
    win.addEventListener('pagehide',() => { mini = null })
    drawMini()
  } catch { message('De minispeler kon niet openen.') }
}
function drawMini() {
  const doc = mini.document
  doc.documentElement.dataset.tone = root.dataset.tone
  doc.querySelector('strong').textContent = $('title').textContent
  doc.querySelector('small').textContent = $('artist').textContent + ' · ' + selected.name
  for (const id of ['play','skip','save','mute']) {
    const button = doc.getElementById(id)
    const original = $(id)
    const shape = original.querySelector('i').dataset.icon
    glyph(button,shape)
    label(button,original.getAttribute('aria-label'))
    button.disabled = original.disabled
    if (id === 'save') button.setAttribute('aria-pressed', original.getAttribute('aria-pressed'))
  }
}

for (const el of all('i[data-icon]')) el.innerHTML = icon(el.dataset.icon)
for (const [index,station] of stations.entries()) {
  const button = create('button',null,'station')
  button.id = 'preset-' + station.id
  button.dataset.station = station.id
  const thumbnail = create('span',null,'station-art')
  thumbnail.innerHTML = poster(station,true)
  const info = create('span',null,'station-info')
  info.append(create('b',station.name),create('span',station.description))
  button.append(thumbnail,info,create('span',String(index+1),'station-number'))
  button.onclick = () => tune(station)
  $('stations').append(button)
}
for (const dialog of all('dialog')) {
  const close = create('button',null,'icon close')
  close.append(symbol('close'))
  label(close,'Sluiten')
  close.onclick = () => dialog.close()
  dialog.prepend(close)
  dialog.addEventListener('click',event => {
    if (event.target !== dialog) return
    const r = dialog.getBoundingClientRect()
    if (event.clientX < r.left || event.clientX > r.right || event.clientY < r.top || event.clientY > r.bottom) dialog.close()
  })
}
for (const button of all('[data-open]')) {
  button.setAttribute('aria-haspopup','dialog')
  button.onclick = () => openPanel(button.dataset.open)
}
for (const button of all('[data-tab]')) button.onclick = () => chooseTab(button.dataset.tab)
for (const minutes of [15,30,45,60,90,-1]) {
  const button = create('button',minutes === -1 ? 'Na dit nummer' : minutes + ' min')
  button.dataset.minutes = minutes
  button.onclick = () => setSleep(minutes)
  $('durations').append(button)
}
$('custom').onsubmit = event => {
  event.preventDefault()
  const value = Number($('minutes').value)
  if (Number.isInteger(value) && value >= 1 && value <= 720) setSleep(value)
}
$('cancel').onclick = () => setSleep(0)
$('recent').onclick = () => openPanel('collection','history')
$('clear').onclick = () => {
  heard = []
  persist('heard',heard)
  chooseTab('history')
}
$('search').oninput = showSongs
$('import').onchange = async () => {
  const files = [...$('import').files]
  if (!files.length) return
  $('import').disabled = true
  const progress = n => { $('import-state').textContent = n + ' van ' + files.length + ' ingelezen…' }
  progress(0)
  try {
    const count = await player.add(files,$('genre').value,progress)
    $('import-state').textContent = count + ' toegevoegd.' + (count !== files.length ?
      ' Alleen herkenbare nummers van 15 seconden tot 15 minuten die bij de zenders passen. Kies bij een ontbrekend genre zelf de stijl. Maximaal 200 MB per bestand en 512 MB in totaal.' : '')
    if (selectedTab === 'local') showSongs()
  } catch { $('import-state').textContent = 'Kan dit bestand niet openen. Kies een mp3-, FLAC- of WAV-bestand.' }
  finally { $('import').value = ''; $('import').disabled = false }
}
$('credits-link').onclick = () => { $('settings').close(); openPanel('credits') }
for (const name of Object.keys(switches)) {
  $(name).checked = settings[name]
  $(name).onchange = () => { settings[name] = $(name).checked; configure() }
}
for (const [id,key,parse] of [['theme','theme',String],['ahead','lookahead',Number]]) {
  $(id).querySelector('[value="' + settings[key] + '"]').checked = true
  $(id).onchange = event => { settings[key] = parse(event.target.value); configure() }
}
$('artist-form').onsubmit = event => {
  event.preventDefault()
  if (skipArtist($('artist-name').value,true)) $('artist-name').value = ''
}
for (const tab of all('[role=tab]')) {
  tab.onclick = () => showPane(tab.id.slice(4))
  tab.onkeydown = event => {
    const move = { ArrowDown:1,ArrowRight:1,ArrowUp:-1,ArrowLeft:-1 }[event.key]
    if (!move) return
    event.preventDefault()
    const tabs = all('[role=tab]')
    const next = tabs[(tabs.indexOf(tab) + move + tabs.length) % tabs.length]
    showPane(next.id.slice(4))
    next.focus()
  }
}
$('spotify-nav').onclick = () => {
  if (hosted && !settings.spotify) linkSpotify(true)
  openPanel('settings','music')
}
$('spotify-link').onclick = () => settings.spotify ? openSpotify() : linkSpotify(true)
$('spotify-unlink').onclick = () => { linkSpotify(false); $('spotify-link').focus() }
$('own-open').onclick = () => { $('settings').close(); openPanel('collection','local') }
$('play').onclick = toggle
$('live').onclick = goLive
$('save').onclick = save
$('skip').onclick = skip
$('mute').onclick = mute
$('level').oninput = () => {
  muted = false
  settings.level = +$('level').value
  volume()
  persist('settings',settings)
}
$('mini').hidden = !('documentPictureInPicture' in window)
$('mini').onclick = miniPlayer
$('sink').hidden = !(navigator.mediaDevices?.selectAudioOutput && window.AudioContext?.prototype.setSinkId)
$('sink').onclick = async () => {
  try {
    const sink = await navigator.mediaDevices.selectAudioOutput()
    if (player.ready) await player.audio.setSinkId(sink.deviceId)
    player.outputId = sink.deviceId
    $('device-state').textContent = 'Gekozen luidspreker · ' + (sink.label || 'Systeem')
  } catch { $('device-state').textContent = 'De geluidsuitvoer is niet gewijzigd.' }
}

const actions = { ' ':toggle, s:skip, l:goLive, m:mute, b:save, t:() => openPanel('sleep'), '?':() => openPanel('keys') }
for (const [n,station] of stations.entries()) actions[n+1] = () => tune(station)
for (const [text,keycap] of [['Afspelen of pauzeren','Spatie'],['Zender kiezen','1 – ' + stations.length],['Nummer overslaan','S'],
  ['Naar live','L'],['Bewaren','B'],['Geluid aan of uit','M'],['Slaaptimer','T'],['Sneltoetsen','?']])
  $('shortcuts').append(create('dt',text),create('dd',keycap))
window.addEventListener('keydown', event => {
  if (event.ctrlKey || event.metaKey || event.altKey || event.repeat || document.querySelector('dialog[open]')) return
  if (/^(INPUT|SELECT|TEXTAREA)$/.test(event.target.tagName) || (event.key === ' ' && event.target.matches('button:focus-visible'))) return
  const action = actions[event.key.toLowerCase()]
  if (action) { event.preventDefault(); action() }
})
if ('mediaSession' in navigator) {
  for (const [name,fn] of Object.entries({ play:() => tune(selected), pause, stop:pause, nexttrack:skip }))
    try { navigator.mediaSession.setActionHandler(name,fn) } catch { /* Optional media key. */ }
}
if (hosted) {
  const events = new EventSource('/spotify/events')
  events.onmessage = event => {
    spotifyApp = JSON.parse(event.data)
    player.send('spotify',{ status:spotifyApp })
    showSources()
  }
  events.onerror = () => { spotifyApp = null; showSources() }
}
$('spotify-command').textContent = (home ? (/^[\w./-]+$/.test(home) ? home : "'" + home.replaceAll("'","'\\''") + "'") + '/' : '') + 'desktop/radio --install'
$('spotify-copy').onclick = async () => {
  try {
    await navigator.clipboard.writeText($('spotify-command').textContent)
    $('spotify-copy').textContent = 'Gekopieerd'
    setTimeout(() => { $('spotify-copy').textContent = 'Kopiëren' },2000)
  } catch { getSelection().selectAllChildren($('spotify-command')) }
}
showSources()
volume()
prepareGuides()
tune(selected,false)
refreshAll()
setInterval(refreshAll,20000)
setInterval(() => { if (timer) updateClock() },1000)
document.addEventListener('visibilitychange',() => { if (!document.hidden) { if (timer) updateClock(); presets() } })
