import test from 'node:test'
import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'
import fileTags from '../site/mp3-tags.js'
import stationsApi from '../site/stations.js'
import triton from '../site/triton.js'
import RadioEngine from '../site/engine.js'

const { playlist, npoTime, spotifyUrl, candidates, key } = stationsApi
const binary = await readFile('build/web/radio.wasm')
const [head, ...rows] = (await readFile('assets/music/spotify.tsv','utf8')).trim().split('\n')
const catalog = rows.map(row => {
  const song = Object.fromEntries(row.split('\t').map((field,index) => [head.split('\t')[index],field]))
  return { ...song,id:song.uri.split(':').pop() }
})

test('Station time, metadata limits and validated recording links', () => {
  assert.equal(npoTime('2026-07-04T10:00:00'),Date.parse('2026-07-04T08:00:00Z'))
  assert.equal(npoTime('2026-12-20T01:00:00'),Date.parse('2026-12-20T00:00:00Z'))
  assert.equal(npoTime('2026-03-29T02:11:00'),0)
  assert.equal(npoTime('2026-12-20'),0)
  const octet = "Steele Johnson, Graeme [klarinet],Shifrin, David [klarinet],Kibbey, Bridget [harp]"
  assert.equal(stationsApi.artistLabel('klassiek',octet),'Graeme Steele Johnson, David Shifrin e.a.')
  assert.equal(stationsApi.artistLabel('npo2',octet),octet)
  const npo = {
    artist:'Bill Withers',title:'Who Is He (And What Is He To You)',
    startdatetime:'2026-12-20T00:49:39',enddatetime:'2026-12-20T00:52:51',
    spotify_url:'https://open.spotify.com/track/1KywyxekfDEp3Ym7YP7S25',
    image_url_400x400:'https://i.scdn.co/image/ab67616d0000b27398e08f603553915a041b6937',
  }
  const tracks = playlist({ data:[null,'',{}, { ...npo, artist:null, composer_name:'Bach',
    image_url_400x400:'https://i.scdn.co.test/image/a',spotify_url:'https://example.com/track/1KywyxekfDEp3Ym7YP7S25' }, npo] })
  assert.equal(tracks.length,2)
  assert.equal(tracks[0].artist,'Bach')
  assert.equal(tracks[0].art,'')
  assert.equal(tracks[0].id,undefined)
  assert.equal(spotifyUrl(tracks[1]),npo.spotify_url)
  assert.equal(tracks[1].end - tracks[1].start,192000)
  assert.match(spotifyUrl({artist:'A/B',title:'?'}), /search\/A%2FB%20%3F$/)
  assert.equal(key({artist:'Beyoncé',title:'Halo'}),key({artist:'BEYONCE',title:'Halo - Remaster'}))
})

test('Real Radio 10 cue split across SSE packets yields exact song times, not an epoch in seconds',async () => {
  const packet = {
    type:'onCuePoint',name:'track',timestamp:203050,parameters:{
      stwcueCategory:'MUSIC',track_artist_name:'Adele',cue_title:'Someone Like You',
      cue_time_start:'1797723848250 ',cue_time_duration:'278784',
    },
  }
  const text = 'data: {broken}\n\n' + JSON.stringify(packet,null,'\t').split('\n').map(l => 'data:' + l).join('\r\n') + '\r\n\r\n'
  const response = new Response(new ReadableStream({ start(controller) {
    for (let i=0;i<text.length;i+=7) controller.enqueue(new TextEncoder().encode(text.slice(i,i+7)))
    controller.close()
  } }), { headers:{ 'Content-Type':'text/event-stream; charset=utf-8' } })
  const cues = []
  await triton.sideband(response,cue => cues.push(cue))
  assert.equal(cues.length,1)
  assert.equal(cues[0].at,203050)
  assert.equal(cues[0].track.end,1797724127034)
  assert.equal(cues[0].track.artist,'Adele')
  assert.equal(triton.tritonCue({...packet,timestamp:-1}),null)
})

test('WebAssembly ranks off-queue tracks, excludes repeats, hardcore and nonclassical music on Klassiek',async () => {
  const engine = await RadioEngine.create(binary)
  const recent = catalog.find(s => s.artist === 'Fleetwood Mac')
  const more = { artist:'Bill Withers',title:'Who Is He (And What Is He To You)', id:'1KywyxekfDEp3Ym7YP7S25',start:1,end:192001 }
  const choices = candidates('npo2',[more,...Array(6).fill(recent)],catalog)
  assert.ok(choices.some(t => t.id === more.id && t.durationMs === 192000))
  assert.ok(!choices.some(t => t.id === recent.id))
  choices.push({ artist:'Mismatch',title:'Happy Hardcore',style:'hardcore',durationMs:126000 })
  for (const id of ['npo2','npo5','radio10','sky']) {
    engine.start(id)
    engine.configure({})
    const list = engine.rank(choices).order
    assert.ok(list.length >= 50)
    engine.configure({avoid:[choices[list[0]]]})
    const after = engine.rank(choices).order
    assert.ok(!after.includes(list[0]))
    assert.ok(after.includes(list[1]))
    engine.configure({})
    assert.deepEqual(engine.rank(choices).order,list)
    assert.ok(list.every(index => choices[index].artist !== 'Mismatch' && choices[index].style !== 'classical'))
  }
  engine.start('klassiek')
  const classical = engine.rank(catalog).order
  assert.ok(classical.length > 10)
  assert.ok(classical.every(index => catalog[index].style === 'classical'))
})

test('Artist filters apply to the broadcast and suggestions independently of saved songs',async () => {
  const songs = JSON.parse(await readFile('build/web/library.json'))
  const music = songs.find(s => s.file === 'impactmoderato.mp3')
  const audio = await readFile('assets/music/' + music.file)
  const engine = await RadioEngine.create(binary,new Map([[music.file,audio]]))
  const duet = { artist:'Ed Sheeran & Elton John',title:'Merry Christmas' }
  const guest = { artist:'Riley Green',title:'Duet (feat. Ella Langley)' }
  const cover = { artist:'Another Artist',title:duet.title }
  const choices = [duet,guest,cover]
  engine.start('npo2')
  engine.configure({ artists:['Ella Langley','Ed Sheeran','Taylor Swift','Alex Warren','Stella Lefty'], skipBandsIL:true })
  const more = [{artist:'Temper City',title:'Self Aware'},{artist:'Taylor Swift',title:'Santa Baby'},
    {artist:'Alex Warren',title:'Ordinary'},{artist:'Lola Marsh',title:'Wishing Girl'}]
  assert.deepEqual(engine.rank([...choices,...more]).order,[2])
  assert.deepEqual(engine.rank([{artist:'Someone Else',title:'Self Aware'}]).order,[0])
  engine.configure({ artists:['Ella Langley'],avoid:[cover] })
  assert.deepEqual(engine.rank(choices).order,[0])
  assert.equal(engine.rank(more).order.length,more.length)
  engine.add(music)
  engine.api.connect(0)
  engine.feed(audio.subarray(0,320000),Date.now())
  engine.streamTitle(duet.artist + ' - ' + duet.title,15000)
  const out = new Int16Array(1920)
  assert.equal(engine.render(out),960)
  assert.equal(engine.snapshot().artist,duet.artist)
  engine.configure({ artists:['Ed Sheeran'],avoid:[cover] })
  assert.deepEqual(engine.rank(choices).order,[1])
  assert.equal(engine.render(out),960)
  assert.equal(engine.snapshot().filler,true)
  assert.equal(engine.snapshot().title,music.title)
})

test('Rapid switching resets the station and keeps the same bounded song library',async () => {
  const songs = JSON.parse(await readFile('build/web/library.json'))
  const files = new Map(await Promise.all(songs.map(async song => [song.file,await readFile('assets/music/'+song.file)])))
  const engine = await RadioEngine.create(binary,files)
  const sample = files.get('impactmoderato.mp3')
  for (let i=0;i<12;i++) {
    engine.start(stationsApi.stations[i%stationsApi.stations.length].id)
    engine.configure({ lookahead:10 })
    for (const song of songs) engine.add(song)
    engine.api.connect(0)
    engine.feed(sample.subarray(0,320000),Date.now())
    engine.streamTitle('Herbie Hancock - Rockit',15000)
    const out = new Int16Array(1920)
    assert.equal(engine.render(out),960)
    assert.equal(engine.snapshot().size,13)
    assert.equal(engine.snapshot().artist,'Herbie Hancock')
    assert.ok(engine.api.memory.buffer.byteLength < 64*1024*1024)
  }
})

test('Personal MP3s use ID3v2.3/4 text tags, or the chosen style if genre is absent', () => {
  for (const version of [3,4]) {
    const size = n => Buffer.from([0,0,n >> 7,n & 127])
    const frames = Object.entries({TIT2:'Tijd', TPE1:'Frédérique', TCON:'Rock', TBPM:'106', TDRC:'1994-09-10'}).map(([field,text]) => {
      const value = Buffer.concat([Buffer.from([3]),Buffer.from(text)])
      return Buffer.concat([Buffer.from(field),size(value.length),Buffer.alloc(2),value])
    })
    const tags = Buffer.concat(frames)
    const bytes = Buffer.concat([Buffer.from('ID3'),Buffer.from([version,0,0]),size(tags.length),tags,Buffer.alloc(1024)])
    const item = fileTags('demo.mp3',bytes,'Acoustic')
    assert.equal(item.artist,'Frédérique')
    assert.equal(item.title,'Tijd')
    assert.equal(item.style,'Rock')
    assert.equal(item.era,1994)
    assert.equal(item.bpm,106)
  }
  const plain = fileTags('04 - Mijn band - De nacht.mp3',Buffer.alloc(1024),'funk')
  assert.equal(plain.artist,'Mijn band')
  assert.equal(plain.title,'De nacht')
  assert.equal(plain.style,'funk')
})

test('The 20 December NPO Radio 2 feed yields new playable links without a queue or built-in catalogue', async () => {
  const history = playlist(JSON.parse(await readFile('android/app/src/test/resources/npo2-airplay.json','utf8')))
  const more = candidates('npo2',history,[])
  assert.equal(history.length,50)
  assert.equal(more.length,16)
  const player = await RadioEngine.create(binary)
  player.start('npo2')
  player.configure({})
  for (const track of history) player.metadata(track)
  const ranked = player.rank(more).order.map(i=>more[i])
  assert.equal(ranked.length,16)
  assert.ok(ranked.every(item => history.slice(-6).every(t=>t.id!==item.id)))
  assert.ok(ranked.every(item => item.durationMs>0 && spotifyUrl(item).includes('/track/')))
  const all = candidates('npo2',history,catalog)
  console.log('Radio 2 · 50 songs ·',more.length,'new links ·',player.rank(all).order.length,'eligible with catalogue')
})

test('The NPO guide keeps the Dutch programme time and falls back to in-stream names', () => {
  const { schedule,showRulesFor } = stationsApi
  const noon = { title:'Spijkers Met Koppen',startdatetime:'2026-12-19T12:00:00',stopdatetime:'2026-12-19T14:00:00' }
  const night = { title:'Radio 5 Muzieknacht',startdatetime:'2026-12-19T23:00:00',stopdatetime:'2026-12-20T06:00:00' }
  const slots = schedule({ data:[noon,night] })
  assert.equal(slots[1].end-slots[1].start,7*3600000)
  assert.deepEqual(showRulesFor(['Spijkers met Koppen','Blokhuis'],slots),[
    { name:noon.title,start:1797678000000,end:1797685200000 }, { name:'Blokhuis' }
  ])
  for (const data of [[noon,noon],[null],[night,noon],[{ ...night, title:'x\0y' }],[{ ...night,stopdatetime:night.startdatetime }]]) {
    assert.deepEqual(schedule({ data }),[])
  }
})

test('FLAC and WAV files are read by contents and keep their tags',async () => {
  const flac = new Uint8Array(await readFile('core/test/tone.flac'))
  const item = fileTags('01 - iets.flac',flac)
  assert.deepEqual([item.artist,item.title,item.style,item.era],['Proefband','Vijftien kilohertz','Rock',1984])
  const chunk = (id,data) => { const size = Buffer.alloc(4); size.writeUInt32LE(data.length); return Buffer.concat([Buffer.from(id),size,data,Buffer.alloc(data.length & 1)]) }
  const format = Buffer.from([1,0,1,0,0x44,0xac,0,0,0x88,0x58,1,0,2,0,16,0])
  const pcm = Buffer.alloc(44100*2*16)
  for (let i=0;i<pcm.length/2;i++) pcm.writeInt16LE(Math.round(9000*Math.sin(i*2*Math.PI*440/44100)),2*i)
  const body = Buffer.concat([Buffer.from('WAVE'),chunk('fmt ',format),chunk('LIST',Buffer.concat([Buffer.from('INFO'),
    chunk('IART',Buffer.from('Queen')),chunk('INAM',Buffer.from('Proef'))])),chunk('data',pcm)])
  const wav = new Uint8Array(chunk('RIFF',body))
  const tagged = fileTags('Band - Naam.wav',wav,'rock')
  assert.deepEqual([tagged.artist,tagged.title,tagged.style],['Queen','Proef','rock'])
  assert.equal(fileTags('Band - Naam.flac',new Uint8Array(500)).title,'Naam')
  const engine = await RadioEngine.create(binary,new Map([[item.file,flac],[tagged.file,wav]]))
  engine.start('npo2')
  for (const song of [item,tagged]) assert.equal(engine.add(song)?.frames,16*48000,song.title)
})
