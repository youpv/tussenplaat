const stations = [
  { id: 'npo2', name: 'NPO Radio 2', host: 'nporadio2', channel: 2, description: 'Pop en rock' },
  { id: 'npo5', name: 'NPO Radio 5', host: 'nporadio5', channel: 5, description: 'Evergreens' },
  { id: 'klassiek', name: 'NPO Klassiek', host: 'npoklassiek', channel: 4, description: 'Klassieke muziek' },
  { id: 'radio10', name: 'Radio 10', mount: 'RADIO10', description: 'Grootste hits' },
  { id: 'sky', name: 'Sky Radio', mount: 'SKYRADIO', description: 'Non-stop pop' },
].map(station => station.host ? {
  ...station, bitrate: 192,
  url: 'https://icecast.omroep.nl/radio' + station.channel + '-bb-mp3',
  history: 'https://icecast.omroep.nl/radio' + station.channel + '-sb-mp3',
  tracks: 'https://www.' + station.host + '.nl/api/tracks',
  guide: 'https://www.' + station.host + '.nl/api/broadcasts',
} : {
  ...station, bitrate: 128,
  url: 'https://playerservices.streamtheworld.com/api/livestream-redirect/' + station.mount + '.mp3',
})

const amsterdam = new Intl.DateTimeFormat('sv-SE', {
  timeZone: 'Europe/Amsterdam', year: 'numeric', month: '2-digit', day: '2-digit',
  hourCycle: 'h23', hour: '2-digit', minute: '2-digit', second: '2-digit',
})

function npoTime(value) {
  // The NPO feed uses local station time even when the laptop doesn't.
  if (typeof value !== 'string' || !/^\d{4}-\d\d-\d\dT\d\d:\d\d:\d\d(?:\.\d{1,6})?$/.test(value)) return 0
  const wall = Date.parse(value + 'Z')
  if (!Number.isFinite(wall)) return 0
  for (const offset of [2, 1]) {
    const time = wall - offset * 3600000
    if (amsterdam.format(time).replace(' ', 'T') === value.slice(0, 19)) return time
  }
  return 0
}

function showName(name) {
  return typeof name === 'string' && !name.includes('\0') && name.trim().length <= 128 ? name.trim() : ''
}

function schedule(response) {
  if (!Array.isArray(response?.data) || response.data.length > 96) return []
  const slots = []
  for (const row of response.data) {
    const name = showName(row?.title)
    const start = npoTime(row?.startdatetime)
    const end = npoTime(row?.stopdatetime)
    if (!name || !start || end <= start || end-start > 86400000 || start < slots.at(-1)?.end) return []
    slots.push({ name,start,end })
  }
  return slots
}

function showRulesFor(names,slots) {
  return names.flatMap(name => {
    const found = slots.filter(row => row.name.toLowerCase() === name.toLowerCase())
    return found.length ? found : [{ name }]
  })
}

function recording(value) {
  return typeof value === 'string' ? /^https:\/\/open\.spotify\.com\/(?:intl-[\w-]+\/)?track\/([a-zA-Z0-9]{22})(?:[?#].*)?$/.exec(value)?.[1] : undefined
}

function coverUrl(value) {
  return typeof value === 'string' && value.length < 2048 &&
    /^https:\/\/(?:i\.scdn\.co|npo-artistdb\.b-cdn\.net|media\.cdr\.nl)\//.test(value) ? value : ''
}

function playlist(response) {
  if (!Array.isArray(response?.data)) return []
  const text = s => typeof s === 'string' ? s.trim() : ''
  return response.data.slice(0, 50).flatMap(row => {
    if (!row) return []
    const artist = (text(row.artist) || text(row.composer_name)).slice(0, 180)
    const title = text(row.title).slice(0, 240)
    const start = npoTime(row.startdatetime)
    const end = npoTime(row.enddatetime)
    if (!artist || !title || !start) return []
    return [{ artist, title, start, end: end > start ? end : 0, art: coverUrl(row.image_url_400x400), id: recording(row.spotify_url) }]
  }).sort((a,b) => a.start-b.start)
}

function key(track) {
  return [track.artist, track.title?.split(' - ')[0]].join(' ').normalize('NFD')
    .toLowerCase().replace(/[\u0300-\u036f]/g, '').replace(/[^\p{L}\d]/gu, '')
}

// NPO Klassiek sometimes puts a complete list of soloists and instruments
// in the artist field. Keep the original in the playlist and saved rules.
function artistLabel(station, artist) {
  if (station !== 'klassiek' || !artist.includes('],')) return artist
  const credits = artist.split('],')
  if (credits.length < 3) return artist.replaceAll('],', '], ')
  const names = credits.slice(0, 2).map(credit => {
    const name = credit.split(' [')[0].trim()
    const pair = name.split(', ')
    return pair.length === 2 ? pair.reverse().join(' ') : name
  })
  return names.join(', ') + ' e.a.'
}

function candidates(station, tracks, catalog, current) {
  // Keep the recent broadcast as a reference, never recommend the song
  // someone is trying to skip. Use known recording lengths ahead of air time.
  const excluded = new Set(tracks.slice(-6).map(key))
  if (current) excluded.add(key(current))
  const ids = new Set()
  const choices = []
  function add(track) {
    if (ids.has(track.id) || excluded.has(key(track))) return
    ids.add(track.id)
    excluded.add(key(track))
    choices.push(track)
  }
  for (const item of catalog) {
    if ((item.style === 'classical') === (station === 'klassiek')) add(item)
  }
  for (const item of tracks.slice(0, -6).reverse()) {
    if (item.id && item.end-item.start >= 30000 && item.end-item.start <= 900000)
      add({ ...item, durationMs:item.end-item.start, estimate:true })
  }
  return choices
}

function spotifyUrl(song) {
  return song.id && /^[a-zA-Z0-9]{22}$/.test(song.id) ?
    'https://open.spotify.com/track/' + song.id :
    'https://open.spotify.com/search/' + encodeURIComponent(song.artist + ' ' + song.title)
}

if (typeof module !== 'undefined') module.exports = { stations, schedule, showRulesFor, npoTime, recording, playlist, key, candidates, spotifyUrl, artistLabel }
