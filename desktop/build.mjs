import { readFile, writeFile, copyFile } from 'node:fs/promises'
import { basename } from 'node:path'

const read = file => readFile(file, 'utf8')
const source = name => read('desktop/site/' + name)
const script = s => JSON.stringify(s).replaceAll('<', '\\u003c')
const escape = s => s.replaceAll('&', '&amp;').replaceAll('<', '&lt;')
const bundle = JSON.parse(await read('build/web/library.json'))
const [header, ...rows] = (await read('assets/music/spotify.tsv')).trim().split(/\r?\n/)
const keys = header.split('\t')
const catalogue = rows.map(row => {
  const { uri, ...track } = Object.fromEntries(row.split('\t').map((field, i) => [keys[i], field]))
  return { ...track, id: uri.split(':').pop() }
})
const join = async names => (await Promise.all(names.map(source))).join('\n;\n')
// The Android and web players share the Radio 2 list, including weekly shows
// which do not appear in the current day's NPO feed.
const titles = await read('android/app/src/main/res/values/programmes.xml')
const npo2Shows = [...titles.matchAll(/<item>([^<]+)<\/item>/g)].map(m => m[1].replaceAll('&amp;','&'))
const codes = {
  npo2Shows,
  worker: await join(['engine.js','triton.js','spotify.js','worker.js']),
  scan: await join(['engine.js','mp3-tags.js','scan.js']),
  processor: await source('processor.js'),
  library: bundle, catalogue,
}
codes.css = await source('radio.css')
const credits = await read('assets/music/CREDITS.txt')
const decoderLicense = (await Promise.all(['minimp3','dr_libs'].map(name => read('core/vendor/' + name + '/LICENSE')))).join('\n\n')
const front = await join(['engine.js','illustrations.js','stations.js','player.js','programmes.js','app.js'])
const html = (await source('index.html'))
  .replace('/*STYLE*/', () => codes.css)
  .replace('/*CREDITS*/', () => escape(credits))
  .replace('/*LICENSE*/', () => escape(decoderLicense))
  .replace('/*SCRIPTS*/', () => "'use strict';\nconst bundle = " + script(codes) + ';\n' + front)
const media = [ ['radio.wasm','build/web/radio.wasm'], ...bundle.map(t => [t.file, 'assets/music/' + t.file]) ]
const chunks = []
for (const [file, origin] of media) {
  if (file !== basename(file)) throw Error('Onveilige bestandsnaam')
  if (file !== 'radio.wasm') await copyFile(origin, 'build/web/' + file)
  chunks.push('<script type="application/octet-stream" id="data-' + file + '">' + (await readFile(origin)).toString('base64') + '</script>')
}
await writeFile('build/web/index.html', html.replace('<!--MEDIA-->', ''))
const portable = html.replace('<!--MEDIA-->', () => chunks.join('\n'))
await writeFile('build/Radio.html', portable)
console.log('Radio.html', (portable.length / 1048576).toFixed(1), 'MiB,', bundle.length, 'mp3’s,', catalogue.length, 'Spotify-verwijzingen')
