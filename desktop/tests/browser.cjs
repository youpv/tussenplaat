// Load the finished file exactly as a listener does. The browser's audio
// device is muted, but an analyser measures the samples leaving the mixer.
const assert = require('node:assert/strict')
const { pathToFileURL } = require('node:url')
const { readFileSync } = require('node:fs')
const { resolve } = require('node:path')
const { chromium } = require('playwright')
const live = process.argv.includes('--live')
const longTimer = process.argv.includes('--timer')
const shots = process.env.RADIO_RENDER_DIR
const portable = pathToFileURL(resolve('build/Radio.html')).href

function fixture(page) {
  // Local, real stereo MP3 plus ICY title bytes. Do not contact a station,
  // send a search to Spotify or use a physical receiver in offline tests.
  const source = readFileSync('assets/music/impactmoderato.mp3').subarray(0,600000)
  const parts = []
  const title = Buffer.from("StreamTitle='Herbie Hancock - Rockit';")
  for (let i=0;i<source.length;i+=16000) {
    parts.push(source.subarray(i,i+16000))
    if (i===0) parts.push(Buffer.from([3]),title,Buffer.alloc(48-title.length))
    else parts.push(Buffer.from([0]))
  }
  const audio = Buffer.concat(parts)
  const now = new Date(Date.now()-60000)
  const localTime = d => new Intl.DateTimeFormat('sv-SE',{
    timeZone:'Europe/Amsterdam',year:'numeric',month:'2-digit',day:'2-digit',
    hour:'2-digit',minute:'2-digit',second:'2-digit',hourCycle:'h23',
  }).format(d).replace(' ','T')
  const response = { data:[{
    artist:'Herbie Hancock',title:'Rockit',startdatetime:localTime(now),
    enddatetime:localTime(+now+300000),
  }] }
  return page.context().route('https://**/*',async route => {
    const target = new URL(route.request().url())
    const headers = { 'Access-Control-Allow-Origin':'*','Access-Control-Allow-Headers':'*','Access-Control-Expose-Headers':'*' }
    if (route.request().method()==='OPTIONS') return route.fulfill({ status:204,headers })
    if (target.hostname === 'radio.test' && /^\/(index[.]html|radio[.]wasm|[a-z0-9]+[.]mp3)$/.test(target.pathname)) {
      return route.fulfill({ path:resolve('build/web' + target.pathname) })
    }
    if (target.pathname==='/api/broadcasts') return route.fulfill({ json:{data:[{
      title:'Nu op de radio',startdatetime:localTime(now),stopdatetime:localTime(+now+3600000)
    }]},headers })
    if (target.pathname==='/api/tracks') return route.fulfill({ json:response,headers })
    if (target.pathname.endsWith('sb-mp3')) return route.fulfill({ status:503,headers })
    if (target.pathname.endsWith('bb-mp3')) return route.fulfill({ body:audio, contentType:'audio/mpeg',
      headers:{ ...headers,'icy-metaint':'16000' } })
    if (target.hostname==='playerservices.streamtheworld.com') {
      assert.equal(route.request().headers().range,'bytes=0-')
      return route.fulfill({ body:source,contentType:'audio/mpeg',headers })
    }
    await route.abort()
  })
}

async function exercise(browser, url) {
  const page = await browser.newPage({ viewport:{ width:1366,height:850 },reducedMotion:'reduce',locale:'nl-NL' })
  const problems = []
  const shot = async name => {
    if (shots) await page.screenshot({path:resolve(shots,name+'.png'),fullPage:true})
  }
  page.on('pageerror',error => problems.push(error.message))
  page.on('crash',() => problems.push('renderer crashed'))
  if (!live) await fixture(page)
  await page.goto(url)
  const wait = (fn,arg) => page.waitForFunction(fn,arg,{timeout:live ? 25000 : 10000})
  const click = selector => page.click(selector,{timeout:4000})
  assert.equal(await page.locator('.station').count(),5)
  assert.equal(await page.evaluate(()=>player.audio),undefined)
  await page.addScriptTag({path:require.resolve('axe-core/axe.min.js')})
  const access = async () => {
    const violations = await page.evaluate(async () =>
      (await axe.run(document,{runOnly:['wcag2a','wcag2aa','wcag21a','wcag21aa']})).violations
        .map(row=>[row.id,row.nodes.slice(0,4).map(n=>n.target[0])]))
    assert.deepEqual(violations,[])
  }
  await access()
  await shot('desktop-idle')
  if (!live) {
    assert.deepEqual(await page.evaluate(()=>options().artists),[])
    assert.equal(await page.evaluate(()=>options().skipBandsIL),false)
    // Choices from a version with one switch per artist survive.
    await page.evaluate(()=>localStorage.setItem('radio.settings',JSON.stringify({ skipEllaLangley:true,skipEdSheeran:true,skipTaylorSwift:false,skipBandsIL:true })))
    await page.reload()
    await page.addScriptTag({path:require.resolve('axe-core/axe.min.js')})
    assert.deepEqual(await page.evaluate(()=>options().artists),['Ella Langley','Ed Sheeran'])
    // The preview uses its own engine before the first press of Play.
    await page.evaluate(()=>bundle.catalogue.push({
      id:'a'.repeat(22),artist:'Ed Sheeran & Elton John',title:'Merry Christmas',durationMs:200000,
    }))
    await click('[data-open=collection]')
    await click('[data-tab=suggestions]')
    await wait(()=>matches.length>50)
    assert.ok(!await page.evaluate(()=>matches.some(t=>t.artist.includes('Ed Sheeran'))))
    await page.keyboard.press('Escape')
    await click('[data-open=settings]')
    await click('#tab-skip')
    assert.equal(await page.evaluate(()=>options().skipBandsIL),true)
    await click('#skipBandsIL')
    assert.equal(await page.evaluate(()=>options().skipBandsIL),false)
    await click('[aria-label="Ed Sheeran weer toestaan"]')
    assert.deepEqual(await page.evaluate(()=>options().artists),['Ella Langley'])
    await page.fill('#artist-name','  Racoon ')
    await page.keyboard.press('Enter')
    await page.fill('#artist-name','racoon')
    await page.keyboard.press('Enter')
    assert.match(await page.textContent('#artist-state'),/staat al in de lijst/)
    assert.deepEqual(await page.evaluate(()=>options().artists),['Ella Langley','Racoon'])
    await access()
    await click('#tab-music')
    // Only a page in its own folder can name the program to run.
    assert.equal(await page.isVisible('#spotify-command'),url === portable)
    assert.equal(await page.isVisible('#spotify-guide'),url !== portable)
    await access()
    await page.focus('#tab-music')
    await page.keyboard.press('ArrowDown')
    assert.ok(await page.isVisible('#pane-skip'))
    await page.keyboard.press('Escape')
  }
  const ids = ['npo2','npo5','klassiek','radio10','sky']
  let analyser = false
  for (const [index,id] of ids.entries()) {
    await page.keyboard.press(String(index+1))
    await wait(id=>selected.id === id && state?.size >= 13 && audible && player.audio.state==='running',id)
    if (!analyser) {
      await page.evaluate(()=>{
        window.meter = player.audio.createAnalyser()
        window.meter.fftSize = 4096
        player.sleepGain.connect(window.meter)
      })
      analyser = true
    }
    const peak = await page.evaluate(async () => {
      const buffer = new Float32Array(window.meter.fftSize)
      let max = 0
      for (let n=0;n<12;n++) {
        await new Promise(resolve=>setTimeout(resolve,80))
        window.meter.getFloatTimeDomainData(buffer)
        for (const sample of buffer) max = Math.max(max,Math.abs(sample))
      }
      return max
    })
    assert.ok(peak>.0001 && peak<=1, id+' output peak '+peak)
    if (live && (id==='radio10' || id==='sky')) {
      // The first browser request originally ended after 32768 bytes.
      // Demand continuous sound beyond that burst and verify the side channel.
      await page.waitForTimeout(6000)
      await wait(()=>state.buffered>9000 && audible && (currentList().length>0 || state.filler))
    }
    console.log(id,await page.evaluate(()=>[state.title,state.status,state.buffered,player.audio.sampleRate]),'peak',peak.toFixed(3))
    await shot('desktop-'+id)
    if (id!=='npo2' || live) continue
    if (await page.isVisible('#mini')) {
      await click('#mini')
      await wait(()=>!!mini?.document.querySelector('#play'))
      assert.equal(await page.evaluate(()=>mini.document.querySelector('strong').textContent),'Rockit')
      await page.evaluate(()=>mini.document.querySelector('#mute').click())
      assert.equal(await page.inputValue('#level'),'0')
      await page.evaluate(()=>mini.document.querySelector('#mute').click())
      await click('#mini')
      await wait(()=>!mini)
      console.log('Minispeler OK')
    }
    await click('#save')
    assert.equal(await page.getAttribute('#save','aria-pressed'),'true')
    await click('[data-open=collection]')
    assert.equal(await page.locator('#songs .song').count(),1)
    await click('[data-tab=history]')
    assert.equal(await page.locator('#songs .song').count(),1)
    await click('[data-tab=suggestions]')
    await wait(()=>document.querySelectorAll('#songs .song').length>50)
    assert.ok(await page.evaluate(()=>matches.some(t=>t.artist.includes('Ed Sheeran'))))
    await page.fill('#search','Fleetwood Mac')
    assert.ok(await page.locator('.song a[href^="https://open.spotify.com/track/"]').count())
    await access()
    await click('[data-tab=local]')
    await page.selectOption('#genre','pop')
    await page.locator('#import').setInputFiles('assets/music/impactmoderato.mp3')
    await wait(()=>player.additions.length===1 && state.size===14)
    await page.keyboard.press('Escape')
    await page.keyboard.press('s')
    await wait(()=>state.filler && state.elapsed>200)
    const before = await page.evaluate(()=>[state.title,state.elapsed])
    assert.equal(await page.evaluate(()=>read('avoid')),null)
    await click('#toast button')
    assert.deepEqual(await page.evaluate(()=>read('avoid').map(t=>t.title)),['Rockit'])
    await access()
    await shot('desktop-rule')
    await click('#toast button')
    assert.equal(await page.evaluate(()=>read('avoid').length),0)
    await click('#toast button')
    await click('[data-open=settings]')
    await click('#tab-skip')
    await click('#omitted summary')
    await access()
    await click('#omitted-list button')
    assert.equal(await page.evaluate(()=>read('avoid').length),0)
    await page.keyboard.press('Escape')
    await click('#live')
    await wait(()=>state.pendingLive)
    await click('#play')
    await wait(()=>player.audio.state==='suspended')
    await click('#play')
    await wait(()=>player.audio.state==='running' && state.elapsed>1200)
    const after = await page.evaluate(()=>[state.title,state.elapsed])
    assert.equal(before[0],after[0])
    assert.ok(after[1]>before[1])
    await shot('desktop-replacement')
  }
  assert.equal(await page.locator('#preset-sky').getAttribute('aria-pressed'),'true')
  await page.keyboard.press('m')
  assert.equal(await page.inputValue('#level'),'0')
  await page.keyboard.press('m')
  await page.keyboard.press('t')
  await click('[data-minutes="15"]')
  await wait(()=>timer?.minutes===15)
  await click('#timer')
  await click('#cancel')
  assert.equal(await page.evaluate(()=>timer),null)
  await click('[data-open=settings]')
  await click('#tab-look')
  await page.check('#theme [value=dark]')
  await access()
  await click('#tab-listen')
  await page.check('#ahead [value="15"]')
  await access()
  await click('#tab-skip')
  await click('#news')
  await click('#programmes summary')
  await wait(()=>guides.get('npo2').slots.length > 0)
  await shot('desktop-guide')
  await page.fill('#show-search','spijkers')
  await click('#show-list input')
  assert.deepEqual(await page.evaluate(()=>read('shows.npo2').map(x=>x.toLowerCase())),['spijkers met koppen'])
  assert.deepEqual(await page.evaluate(()=>options().shows),[])
  if (!live) {
    await page.selectOption('#guide-station','npo5')
    await wait(()=>guides.get('npo5').slots.length === 1)
    await click('#show-list input')
    assert.deepEqual(await page.evaluate(()=>read('shows.npo5')),['Nu op de radio'])
  }
  await access()
  await click('#programmes summary')
  await access()
  await shot('desktop-settings')
  await page.keyboard.press('Escape')
  for (const width of [320,375,700,789,940,1024,1440]) {
    await page.setViewportSize({width,height:800})
    assert.equal(await page.evaluate(()=>document.documentElement.scrollWidth),width)
    assert.ok(await page.evaluate(()=>document.querySelector('#play').getBoundingClientRect().width>=48))
    if (width===375) { await shot('desktop-slim'); await access() }
  }
  await click('#play')
  await page.reload()
  assert.equal(await page.evaluate(()=>player.playing),false)
  assert.deepEqual(await page.evaluate(()=>[selected.id,settings.lookahead,settings.news,guides.get('npo2').ignored.size===1,
    document.documentElement.dataset.tone]),['sky',15,true,true,'dark'])
  if (!live) {
    assert.deepEqual(await page.evaluate(()=>options().artists),['Ella Langley','Racoon'])
    assert.equal(await page.evaluate(()=>saved.length),1)
    await page.keyboard.press('1')
    await wait(()=>audible && state.title==='Rockit')
    await click('#timer')
    await click('[data-minutes="-1"]')
    await wait(()=>timer?.after)
    await page.keyboard.press('s')
    await wait(()=>!player.playing && !timer && player.audio.state==='suspended')
    await click('#play')
    await wait(()=>player.playing && player.audio.state==='running' && state.filler && state.elapsed>1200)
    await click('#play')
    console.log('Na dit nummer OK')
    await page.keyboard.press('2')
    await wait(()=>audible && state.filler && state.status==='Nu op de radio overslaan')
    assert.ok(await page.evaluate(()=>options().shows[0].end > Date.now()))
    await click('#play')
    console.log('Programma overslaan OK')
  }
  if (longTimer) {
    await page.keyboard.press('1')
    await wait(()=>audible)
    await click('#timer')
    await page.fill('#minutes','1')
    const start = Date.now()
    await click('#custom button')
    await wait(()=>timer?.minutes===1)
    await page.waitForFunction(()=>player.sleepGain.gain.value<.9,null,{timeout:61000})
    const gain = await page.evaluate(()=>player.sleepGain.gain.value)
    await page.waitForFunction(()=>!player.playing && !timer && player.audio.state==='suspended',null,{timeout:6500})
    const elapsed = Date.now()-start
    assert.ok(elapsed>=59500 && elapsed<62750)
    console.log('Slaaptimer',elapsed+' ms, gain',gain.toFixed(2))
  }
  assert.deepEqual(problems,[])
  console.log('Browser OK',live?'live':'offline',url === portable ? 'bestand' : 'site',await browser.version())
  await page.context().close()
}

;(async()=>{
  const browser = await chromium.launch({ args:['--disable-features=MediaRouter','--disable-background-networking','--mute-audio'] })
  try {
    await exercise(browser,portable)
    if (!live) await exercise(browser,'https://radio.test/index.html')
  } finally { await browser.close() }
})().catch(error=>{ console.error(error);process.exitCode=1 })
