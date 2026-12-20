// Replay each sideband event at the recorded MP3 byte offset. This includes
// joining mid-spot without any of the programme audio preceding the ad.
import { readFileSync } from 'node:fs'
import assert from 'node:assert/strict'
import triton from '../site/triton.js'
import { playing } from './monitor.mjs'

const events = readFileSync('docs/data/triton-cues.tsv','utf8').trimEnd().split('\n').slice(1).map(s => s.split('\t'))
for (const [file, minute, opening, closing] of [
  ['radio10-join/radio10-00.mp3', 29, 0, 114.26],
  ['radio10-next/radio10-00.mp3', 31, 0, 23.06],
  ['sky-holdout/sky-00.mp3', 22, 140.74, 511.98],
  ['sky-start/sky-00.mp3', 20, 0, 20.035],
  ['sky-start2/sky-00.mp3', 21],
  ['sky-browser/sky-00.mp3', 54, 76.313, 442.446],
  ['sky-join-web/sky-00.mp3', 55, 0, 356.399],
]) {
  const cues = events.filter(([path])=>path===file).map(([, bytes, at, name, artist, title, start, duration])=>({
    bytes:+bytes,
    cue:triton.tritonCue({ type:'onCuePoint', name:name==='preroll' ? 'ad' : name, timestamp:+at,
      parameters:name === 'preroll' ? { cue_title:title, cue_time_duration:duration, ad_type:'break' } : name === 'track' ?
      { stwcueCategory:'MUSIC', track_artist_name:artist, cue_title:title, cue_time_start:start, cue_time_duration:duration } :
      { stwcueCategory:'COMMERCIAL', ad_type:'break' } }),
  }))
  const playback = await playing(file.startsWith('sky-') ? 'sky' : 'radio10')
  const burst = cues[0].bytes // All first packets arrived before the 700 ms startup delay.
  const { engine, skips } = playback
  const wire = readFileSync('captures/stations/' + file)
  const pcm = new Int16Array(1920)
  const origin = Date.UTC(2026, 11, 20, 10, minute)
  engine.api.connect(0)
  for (let offset=0;offset<wire.length;) {
    const end = Math.min(offset+320,wire.length)
    engine.feed(wire.subarray(offset,end),Math.round(origin + end/16),end===wire.length)
    offset = end
    while (cues.length && cues[0].bytes <= offset && cues[0].cue.at <= offset / 16) {
      const { cue } = cues.shift()
      if (cue.track) engine.metadata(cue.track)
      triton.applyTritonCue(engine,cue,offset / 16)
    }
    if (offset >= burst) engine.render(pcm)
  }
  for (let i=0;i<30000 && engine.render(pcm);++i) {}
  const seconds = skips.map(pair=>pair.map(value=>value/48000))
  console.log(file, seconds, playback.starts, 'started,', playback.completed, 'finished')
  assert.equal(cues.length,0)
  if (opening === undefined) {
    assert.equal(seconds.length,0)
    assert.equal(playback.starts,0)
    continue
  }
  assert.equal(seconds.length,1)
  assert.ok(Math.abs(seconds[0][0]-opening) < .20,'opening')
  assert.ok(Math.abs(seconds[0][1]-closing) < .18,'closing')
  assert.equal(playback.starts,playback.completed)
}
