// Real-time exercise of the downloadable player across an hour change.
// Chromium is muted. A Web Audio analyser measures the post-fade PCM.
const { chromium } = require('playwright')
const { pathToFileURL } = require('node:url')
const { resolve } = require('node:path')
const assert = require('node:assert/strict')
const minutes = Number(process.argv[2] || 25)
assert.ok(Number.isInteger(minutes) && minutes > 0 && minutes <= 120)

async function listen(browser, id) {
  const page = await browser.newPage({locale:'nl-NL'})
  const errors = []
  page.on('pageerror', e => errors.push(e.message))
  await page.goto(pathToFileURL(resolve('build/Radio.html')).href)
  await page.evaluate(() => {
    window.stats = { starved:0, retry:0, titles:[], samples:0, audible:0, maxDelay:0 }
    const original = player.onMessage
    player.onMessage = event => {
      if (event.type === 'starved' || event.type === 'retry') stats[event.type]++
      original(event)
    }
  })
  await page.click('#preset-'+id)
  await page.waitForFunction(()=>audible && state && !state.buffering, null, {timeout:30000})
  await page.evaluate(() => {
    const meter = player.audio.createAnalyser()
    meter.fftSize = 4096
    const sample = new Float32Array(meter.fftSize)
    player.sleepGain.connect(meter)
    window.inspectOutput = () => {
      if (!player.playing) return
      meter.getFloatTimeDomainData(sample)
      stats.samples++
      if (sample.some(s=>Math.abs(s)>.0005)) stats.audible++
      stats.maxDelay = Math.max(stats.maxDelay,state.delay)
      const title = [state.status, state.artist, state.title].filter(Boolean).join(' · ')
      if (stats.titles.at(-1) !== title) stats.titles.push(title)
    }
    window.meterInterval = setInterval(inspectOutput, 500)
  })
  await page.click('#timer')
  await page.fill('#minutes',String(minutes))
  const start = Date.now()
  await page.click('#custom button')
  await page.waitForFunction(()=>!!timer)
  // One explicit skip on the second station also exercises real song
  // boundaries and the return to a delayed broadcast.
  if (id === 'radio10') {
    await page.waitForFunction(()=>!!current(),null,{timeout:30000})
    await page.click('#skip')
    await page.waitForFunction(()=>state.filler)
  }
  let previous = 0
  while (Date.now() - start < minutes*60000 + 10000) {
    const [active,titles] = await page.evaluate(n => [player.playing || timer !== null, stats.titles.slice(n)],previous)
    for (const title of titles) console.log(id,new Date().toISOString(),title)
    previous += titles.length
    if (!active) break
    await page.waitForTimeout(1000)
  }
  const values = await page.evaluate(() => {
    clearInterval(meterInterval)
    return {...stats, stopped:!player.playing && !timer && player.audio.state==='suspended'}
  })
  const titles = values.titles
  console.log(id,{...values,titles:titles.length,seconds:(Date.now()-start)/1000})
  assert.deepEqual(errors,[])
  assert.ok(values.stopped)
  assert.ok(Date.now()-start >= minutes*60000 - 500)
  assert.ok(values.audible > values.samples * .90 && values.samples > minutes*40)
  if (id === 'radio10' && minutes >= 12) assert.ok(titles.at(-1) !== titles[0] && titles.length > 1)
  await page.context().close()
}

;(async () => {
  const browser = await chromium.launch({args:['--disable-features=MediaRouter','--disable-background-networking','--mute-audio']})
  try { await Promise.all(['npo2','radio10'].map(id=>listen(browser,id))) }
  finally { await browser.close() }
})().catch(error=>{console.error(error);process.exitCode=1})
