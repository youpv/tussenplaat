// Without ICY the browser only gets music titles. Re-use the exact song
// offsets from the simultaneous recording, dropping ALL blank ICY events.
import { readFileSync } from 'node:fs'
import assert from 'node:assert/strict'
import { playing } from './monitor.mjs'

const events = readFileSync('docs/data/station-events.tsv', 'utf8').trimEnd().split('\n').map(s => s.split('\t'))
const sideband = readFileSync('docs/data/radio10-sideband.tsv','utf8').trimEnd().split('\n').slice(1).map(s => s.split('\t'))
const rate = 48000
const folder = 'captures/stations/'
for (const [file, minute, expected] of [
  ['radio10-replay.mp3', 24, [[310.49, 496.73]]],
  ['hour-start/radio10-00.mp3', 53, [[128.41, 434.28], [558.33, 790.77]]],
  ['night/radio10-00.mp3', 40, []],
  ['triton-night-half/radio10-00.mp3', 5, []],
]) {
  const cue = !expected.length
    ? sideband.filter(([path])=>path===file).map(([, , , ms, artist, title])=>({ms:+ms, text:artist+' - '+title}))
    : events.filter(([path,,label]) => path === file && label.includes(' - '))
      .map(([, offset, label]) => ({ ms: +offset/16, text: label.slice(13, -2) }))
  assert.ok(cue.length)
  const playback = await playing('radio10')
  const { engine, skips } = playback
  const wire = readFileSync(folder + file)
  const pcm = new Int16Array(1920)
  const origin = Date.UTC(2026, 11, 19, 15, minute)
  engine.api.connect(0)
  for (let offset = 0; offset < wire.length;) {
    const end = Math.min(offset + 320, wire.length)
    engine.feed(wire.subarray(offset, end), Math.round(origin + end/16), end === wire.length)
    offset = end
    while (cue.length && cue[0].ms <= offset/16) {
      const song = cue.shift()
      engine.streamTitle(song.text, offset/16 - song.ms)
    }
    engine.render(pcm)
  }
  // The buffer can still hold the start of the programme after the last break.
  for (let i = 0; i < 30000 && engine.render(pcm); ++i) {}
  const seconds = skips.map(pair => pair.map(value => value / rate))
  console.log(file, seconds, playback.starts, 'started,', playback.completed, 'finished')
  assert.equal(seconds.length, expected.length)
  for (const [i, [start, end]] of seconds.entries()) {
    assert.ok(Math.abs(start - expected[i][0]) < 0.18, 'opening cue')
    assert.ok(Math.abs(end - expected[i][1]) < 0.18, 'closing cue')
  }
  assert.equal(playback.starts, playback.completed)
}
