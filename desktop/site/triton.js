// Triton's sideband channel and the audio share a fresh session identifier.
// A cue's timestamp is relative to this specific MP3 connection, in ms.
function tritonCue(message) {
  const { type, name, parameters: p, timestamp } = message || {}
  if (type !== 'onCuePoint' || !p || !Number.isSafeInteger(timestamp) || timestamp < 0) return null
  const at = timestamp
  const category = String(p.stwcueCategory || '').toUpperCase()
  if (name === 'ad' && !category && at === 0 && p.ad_type === 'break' && p.cue_title === 'Advertisement') {
    const duration = Number(p.cue_time_duration)
    if (!Number.isSafeInteger(duration) || duration <= 0 || duration > 120000) return null
    return { at, preRollMs:duration }
  }
  if (name === 'ad' && category === 'COMMERCIAL' && p.ad_type === 'break') {
    const duration = Number(p.cue_time_duration)
    const start = Number(p.cue_time_start)
    return { at, category, name, commercial:true,
      spotMs: Number.isSafeInteger(duration) && duration > 0 && duration <= 120000 ? duration : 0,
      spotStartMs: Number.isSafeInteger(start) && start >= 1e12 && start <= 4e12 ? start : 0 }
  }
  if (category !== 'MUSIC' && name !== 'track') return { at, category, name, commercial:false }
  const artist = String(p.track_artist_name || '').trim().slice(0, 180)
  const title = String(p.cue_title || '').trim().slice(0, 240)
  const start = Number(p.cue_time_start)
  const length = Number(p.cue_time_duration)
  if (!artist || !title || !Number.isSafeInteger(start) || start < 1e12 || start > 4e12) return null
  const end = length > 0 && length <= 3600000 ? start + length : 0
  return { at, category, name, track: { artist, title, start, end } }
}

function applyTritonCue(engine, cue, headMs) {
  if (cue.preRollMs) engine.api.preRoll(cue.preRollMs)
  else if (cue.track) engine.streamTitle(cue.track.artist + ' - ' + cue.track.title, headMs - cue.at)
  else if (cue.commercial) engine.streamTitle('', headMs - cue.at, cue.spotMs, cue.spotStartMs)
}

async function sideband(response, onCue) {
  if (!response.ok || !response.headers.get('content-type')?.startsWith('text/event-stream')) {
    throw new Error('De zender geeft tijdelijk geen titels door.')
  }
  const decoder = new TextDecoder()
  let text = ''
  for await (const packet of response.body) {
    text += decoder.decode(packet, { stream: true })
    const messages = text.split(/\r?\n\r?\n/)
    text = messages.pop()
    if (text.length > 65536) throw new RangeError('Onleesbare titel')
    for (const raw of messages) {
      const data = raw.split(/\r?\n/).filter(s => s.startsWith('data:')).map(s => s.slice(5)).join('\n')
      if (!data.trim()) continue
      let cue
      try { cue = tritonCue(JSON.parse(data)) } catch { continue }
      if (cue) onCue(cue)
    }
  }
}

if (typeof module !== 'undefined') module.exports = { tritonCue, applyTritonCue, sideband }
