// Replay each sideband event at the recorded MP3 byte offset. This includes
// joining mid-spot without any of the programme audio preceding the ad.
import { readFileSync } from 'node:fs'
import assert from 'node:assert/strict'
import triton from '../site/triton.js'
import { playing } from './monitor.mjs'

const events = readFileSync('docs/data/triton-cues.tsv','utf8').trimEnd().split('\n').slice(1).map(s => s.split('\t'))
for (const [file, onset, expected, firstRadioSeconds, musicOnly] of [
  ['radio10-join/radio10-00.mp3', '11:29:29.712', [[0, 114.26]]],
  // The burst includes the end of the break. No song starts for its last seconds.
  ['radio10-next/radio10-00.mp3', '11:31:00.482', [], 23.18],
  ['sky-holdout/sky-00.mp3', '11:22:31.838', [[140.74, 511.98]]],
  ['sky-start/sky-00.mp3', '11:20:55.413', [[0, 20.035]]],
  ['sky-start2/sky-00.mp3', '11:21:09.394', []],
  ['sky-browser/sky-00.mp3', '10:54:11.369', [[76.313, 442.446]]],
  ['sky-join-web/sky-00.mp3', '10:55:37.500', [[0, 356.399]]],
  // Both joins repeated an expired NIX18 message during the news. Only the
  // first received a pre-roll. A 5.751 s sponsor follows the traffic report.
  ['sky-1300/sky-00.mp3', '11:59:32.652', [[0, 15.046], [68.048, 73.799]]],
  ['sky-1300-b/sky-00.mp3', '11:59:52.323', [[47.673, 53.424]]],
  // The station promotion begins 39 s before the opening ident.
  ['sky-1330/sky-00.mp3', '12:02:52.251', [[1264.875, 1675.36]]],
  ['sky-1400/sky-00.mp3', '12:35:58.498', [[1092.86, 1448.19]]],
  // The initial 30 s burst already contains the full 15 s pre-roll.
  // Playback starts in the song. A separate 29.996 s spot follows the second ident.
  ['radio10-1400/radio10-00.mp3', '12:51:49.195', [[214.79, 539.173]], 17.78],
  // Same audio, with only the music title. The campaign tones must suffice.
  ['radio10-1400/radio10-00.mp3', '12:51:49.195', [[214.79, 539.173]], 17.78, true],
]) {
  const cues = events.filter(([path])=>path===file).map(([, bytes, at, name, artist, title, start, duration])=>({
    bytes:+bytes,
    cue:triton.tritonCue({ type:'onCuePoint', name:name==='preroll' ? 'ad' : name, timestamp:+at,
      parameters:name === 'preroll' ? { cue_title:title, cue_time_duration:duration, ad_type:'break' } : name === 'track' ?
      { stwcueCategory:'MUSIC', track_artist_name:artist, cue_title:title, cue_time_start:start, cue_time_duration:duration } :
      { stwcueCategory:'COMMERCIAL', ad_type:'break', cue_title:title, cue_time_start:start, cue_time_duration:duration } }),
  }))
  const playback = await playing(file.startsWith('sky-') ? 'sky' : 'radio10', firstRadioSeconds)
  const burst = cues[0].bytes // All first packets arrived before the 700 ms startup delay.
  const { engine, skips } = playback
  const wire = readFileSync('captures/stations/' + file)
  const pcm = new Int16Array(1920)
  const origin = Date.parse('2026-12-20T'+onset+'Z')
  engine.api.connect(0)
  for (let offset=0;offset<wire.length;) {
    const end = Math.min(offset+320,wire.length)
    engine.feed(wire.subarray(offset,end),Math.round(origin + Math.max(0, end - burst)/16),end===wire.length)
    offset = end
    while (cues.length && cues[0].bytes <= offset && cues[0].cue.at <= offset / 16) {
      const { cue } = cues.shift()
      if (cue.track) engine.metadata(cue.track)
      if (!musicOnly || cue.track) triton.applyTritonCue(engine,cue,offset / 16)
    }
    if (offset >= burst) engine.render(pcm)
  }
  for (let i=0;i<30000 && engine.render(pcm);++i) {}
  const seconds = skips.map(pair=>pair.map(value=>value/48000))
  console.log(file + (musicOnly ? ' (music only)' : ''), seconds, playback.starts, 'started,', playback.completed, 'finished', playback.brief, 'early')
  assert.equal(cues.length,0)
  assert.equal(seconds.length,expected.length)
  if (!expected.length) assert.equal(playback.starts,0)
  for (const [index,[opening,closing]] of expected.entries()) {
    const [left,returned] = seconds[index]
    assert.ok(Math.abs(left-opening) < .20,'opening')
    assert.ok(Math.abs(returned-closing) < .18,'closing')
    assert.ok(returned >= closing,'the last samples of a spot cannot be aired')
  }
  assert.equal(playback.starts,playback.completed)
}
