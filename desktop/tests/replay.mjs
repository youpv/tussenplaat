// Feed the portable build the same live bytes and 20 ms clock as make replay.
import { readFileSync } from 'node:fs'
import assert from 'node:assert/strict'
import stationsApi from '../site/stations.js'
import { playing } from './monitor.mjs'

const rate = 48000
const wire = readFileSync('captures/replay/npo2.mp3')
const titles = new Map()
const playlist = []
let origin
for (const row of readFileSync('docs/data/events.tsv', 'utf8').trimEnd().split('\n')) {
  const [offset, type, first, last, artist, title] = row.split('\t')
  if (type === 'origin') origin = +first
  if (type === 'track') playlist.push({ offset: +offset, start: +first, end: +last, artist, title })
  if (type === 'icy') titles.set(+offset, Buffer.from(first))
}
const labels = readFileSync('docs/data/annotations.tsv', 'utf8').trimEnd().split('\n').slice(1).map(row => {
  const [start, end, type] = row.split('\t')
  return { start: Math.round(+start * rate), end: Math.round(+end * rate), type }
})

const playback = await playing('npo2')
const { engine, skips } = playback
const skipShow = process.argv.includes('--show')
const [show] = stationsApi.schedule({ data:[{
  title:'Spijkers Met Koppen', startdatetime:'2026-12-19T12:00:00', stopdatetime:'2026-12-19T14:00:00'
}] })
if (skipShow) engine.configure({ shows:stationsApi.showRulesFor(['Spijkers met Koppen'], [show]) })
// The capture contains reconnects. Every captured title lies on a 128-byte
// boundary, but only eight of them lie on the first connection's 64 kB grid.
const interval = 128
for (const [at,title] of titles) assert.ok(at % interval === 0 && title.length <= 4080)
engine.api.connect(interval)
const packet = Buffer.alloc(480 + 4*(1+4080))
let delivered = 0
const pcm = new Int16Array(1920)
let active = false, i = 0, nonzero = 0
for (let offset = 0; offset < wire.length;) {
  const until = Math.min(wire.length, offset + 480)
  while (offset < until) {
    while (playlist[i]?.offset <= offset) engine.metadata(playlist[i++])
    const stop = Math.min(until, playlist[i]?.offset ?? Infinity)
    let used = 0
    while (offset < stop) {
      const end = Math.min(stop,offset + interval - offset % interval)
      used += wire.copy(packet,used,offset,end)
      offset = end
      if (offset % interval) continue
      const title = titles.get(offset)
      const n = Math.ceil((title?.length || 0) / 16)
      packet[used++] = n
      if (title) {
        title.copy(packet,used)
        packet.fill(0,used + title.length,used + n*16)
        used += n*16
        delivered++
      }
    }
    engine.feed(packet.subarray(0,used), origin + Math.floor(offset / 24), offset === wire.length)
  }
  const n = engine.render(pcm)
  if (n) active = true
  if (active) assert.equal(n, 960, 'audio underflow')
  if (pcm[0]) nonzero++
}
assert.equal(delivered, titles.size)
assert.equal(i,playlist.length)
const { starts, completed } = playback
assert.ok(nonzero > 700000)
const overlap = label => skips.reduce((sum, [a,b]) => sum + Math.max(0, Math.min(b,label.end)-Math.max(a,label.start)), 0)
const ads = labels.filter(l => l.type === 'ad')
const lost = type => labels.filter(l => l.type === type).reduce((sum, l) => sum + overlap(l), 0)
const length = ads.reduce((sum, l) => sum + l.end - l.start, 0)
const precision = lost('ad') / skips.reduce((sum, [a,b]) => sum + b - a, 0)
const output = { seconds: wire.length/24000, titles:delivered, tracks:i, returns: skips.length, starts, completed,
  leakageSeconds: (length-lost('ad'))/rate, memoryMiB: engine.api.memory.buffer.byteLength/(1024*1024) }
// Talk and news inside a manually excluded show are meant to be replaced.
console.log(skipShow ? { ...output, programme:show.name } :
  { ...output, precision, presenterLost:lost('dj')/rate, newsLost:lost('news')/rate })
assert.equal(lost('ad'), length)
if (skipShow) {
  const start = (show.start-origin)*rate/1000, end = (show.end-origin)*rate/1000
  const windows = skips.filter(([a,b]) => a < end && b > start)
  assert.equal(windows.length, 1)
  assert.equal(overlap({start,end}),7200*rate)
  const hello = labels.find(row => row.type === 'dj' && row.start >= end)
  assert.ok(hello.start-end < rate*60 && windows[0][1] + 1.5*rate < hello.start)
  assert.equal(overlap(hello),0)
  console.log(show.name, '7200 s, one return, next presenter intact')
} else {
  assert.equal(skips.length, 12)
  assert.equal(ads.length, skips.length)
  assert.equal(lost('dj') + lost('news'), 0)
  assert.ok(precision >= .98)
}
assert.equal(starts, completed)
assert.ok(starts >= 12)
