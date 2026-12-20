import { readFile, writeFile } from 'node:fs/promises'
import RadioEngine from './site/engine.js'

const files = new Map()
const engine = await RadioEngine.create(await readFile('build/web/radio.wasm'), files)
engine.start('npo2')
const [header, ...rows] = (await readFile('assets/music/catalog.tsv', 'utf8')).trim().split(/\r?\n/)
const keys = header.split('\t')
const catalogue = rows.map(row => Object.fromEntries(row.split('\t').map((field, i) => [keys[i], field])))
for (const item of catalogue) {
  files.set(item.file, await readFile('assets/music/' + item.file))
  const result = engine.add(item)
  if (!result?.frames || !Number.isFinite(result.gain)) throw new Error('Kon nummer niet meten: ' + item.file)
  Object.assign(item, result)
  files.clear()
}
const snapshot = engine.snapshot()
if (snapshot.size !== rows.length) throw new Error('Een nummer ontbreekt')
console.log('WebAssembly', snapshot.size, 'songs,', engine.api.memory.buffer.byteLength / 65536, 'memory pages')
await writeFile('build/web/library.json', JSON.stringify(catalogue) + '\n')
