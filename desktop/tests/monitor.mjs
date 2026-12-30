import { readFileSync } from 'node:fs'
import assert from 'node:assert/strict'
import RadioEngine from '../site/engine.js'

const songs = JSON.parse(readFileSync('build/web/library.json'))
const media = new Map(songs.map(t => [t.file, readFileSync('assets/music/' + t.file)]))

// Test the PCM that goes to the worklet. A jump is legal only inside
// a rejoin fade. Track both songs independently during overlaps.
export async function playing(station, firstRadioSeconds = 0) {
  const skips = []
  let cursor = null, completed = 0, starts = 0, position = 0, next = 0, brief = 0
  let until = null
  function trace(stage, radioAt, frames, songAt, length, incomingAt, incomingLength, progress) {
    if (radioAt >= 0) {
      if (cursor === null && starts > 0) {
        assert.equal(stage, 4, 'joining inside a break starts with music, then a return fade')
        assert.equal(progress, 0)
        skips.push([0, radioAt])
      } else if (cursor === null) assert.ok(Math.abs(radioAt - firstRadioSeconds * 48000) < 4800, 'start at the expected buffer position')
      else if (cursor !== radioAt) {
        assert.ok(stage === 4 || stage === 5, 'only a return fade or a jump past a received block can advance the station')
        assert.equal(progress, 0)
        assert.ok(radioAt > cursor)
        // During a jump the old position still sounds for the 750 ms fade.
        skips.push([stage === 5 ? cursor + 36000 : cursor, radioAt])
      }
      cursor = radioAt + frames
    }
    if (songAt >= 0) {
      assert.equal(songAt, position)
      if (songAt === 0) starts++
      position += frames
      if (incomingAt >= 0) {
        assert.ok(incomingAt + frames < incomingLength)
        assert.equal(incomingAt, next)
        if (!incomingAt) starts++
        next += frames
      }
      // Only the song that filled the break the listener tuned in to may end
      // early, before the middle and within a normal fade.
      if (stage === 4 && progress === 0 && length - songAt > 72000) {
        assert.ok(starts === 1 && skips.length === 1 && skips[0][0] === 0 && songAt < length / 2)
        until = songAt + 72000
        brief++
      }
      if (position === (until ?? length)) {
        until = null
        assert.ok(stage === 3 || stage === 4)
        completed++
        position = next
        next = 0
      }
    }
  }
  const engine = await RadioEngine.create(readFileSync('build/web/radio.wasm'), media, trace)
  engine.start(station)
  engine.configure({})
  for (const item of songs) engine.add(item)
  return { engine, skips, get starts() { return starts }, get completed() { return completed }, get brief() { return brief } }
}
