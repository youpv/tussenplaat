// Links the page to a silent stand-in for the Spotify app, through the real
// Radio program and a private session bus. Run it with: make spotify-test
const assert = require('node:assert/strict')
const { spawn } = require('node:child_process')
const { readFileSync } = require('node:fs')
const http = require('node:http')
const { chromium } = require('playwright')
const port = 48661, origin = 'http://127.0.0.1:' + port
const shots = process.env.RADIO_RENDER_DIR

const post = (path, headers) => new Promise((resolve,reject) => {
  const request = http.request({ host:'127.0.0.1',port,path,method:'POST',headers },response => {
    response.resume()
    resolve(response.statusCode)
  })
  request.on('error',reject)
  request.end('{}')
})

;(async () => {
  const played = []
  const app = spawn('/usr/bin/python3',['desktop/tests/mpris.py'],{ stdio:['ignore','pipe','inherit'] })
  app.stdout.on('data',data => played.push(...String(data).trim().split('\n').map(line => line.split(' '))))
  const radio = spawn('desktop/radio',['--no-browser','--port',String(port)],{ stdio:['ignore','pipe','inherit'] })
  await new Promise(resolve => radio.stdout.once('data',resolve))
  const browser = await chromium.launch({ args:['--mute-audio','--disable-background-networking'] })
  try {
    // Another website or a page without the header cannot drive the app.
    assert.equal(await post('/spotify/open',{}),403)
    assert.equal(await post('/spotify/open',{ 'X-Radio':'1',Origin:'https://example.com' }),403)
    assert.equal(await post('/spotify/open',{ 'X-Radio':'1',Host:'example.com' }),403)
    const page = await browser.newPage({ viewport:{ width:1366,height:850 },locale:'nl-NL' })
    const problems = []
    page.on('pageerror',error => problems.push(error.message))
    const audio = readFileSync('assets/music/impactmoderato.mp3')
    const headers = { 'Access-Control-Allow-Origin':'*','Access-Control-Allow-Headers':'*' }
    await page.context().route('https://**/*',route => /bb-mp3$/.test(route.request().url()) ?
      route.fulfill({ body:Buffer.concat([audio,audio,audio]),contentType:'audio/mpeg',headers }) : route.abort())
    await page.goto(origin)
    const wait = (test,arg) => page.waitForFunction(test,arg,{ timeout:20000 })
    await wait(() => spotifyApp?.ready)
    await page.click('#spotify-nav')
    assert.equal(await page.evaluate(() => settings.spotify),true)
    assert.match(await page.textContent('#spotify-state'),/^Spotifast speelt tijdens reclame/)
    if (shots) await page.screenshot({ path:shots + '/spotify-linked.png' })
    await page.keyboard.press('Escape')
    await page.click('#play')
    await wait(() => audible && state.size >= 13)
    await page.keyboard.press('s')
    await wait(() => state.spotify && state.total === 9000)
    const first = await page.evaluate(() => state.title)
    assert.ok(first)
    if (shots) await page.screenshot({ path:shots + '/spotify-playing.png' })
    // A second skip picks another recording within the same interruption.
    await page.click('#skip')
    await wait(title => state.spotify && state.title !== title && state.total === 9000,first)
    // Pausing Radio pauses the app at the same position.
    await page.click('#play')
    await wait(() => spotifyApp.event === 'held')
    await page.waitForTimeout(700)
    await page.click('#play')
    await wait(() => state.spotify && state.elapsed > 2500)
    await wait(() => !state.filler)
    // The page renders about a second ahead of what you hear.
    for (let n=0;n<40 && played.length<5;n++) await page.waitForTimeout(100)
    await page.waitForTimeout(600)
    assert.deepEqual(played.map(line => line[1]),['play','play','pause','resume','pause'],JSON.stringify(played))
    const end = Number(played.at(-1)[2])
    assert.ok(end >= 5.9 && end <= 6.6,'paused at ' + end)
    assert.equal(await page.evaluate(() => state.filler),false)
    // Without the link Radio uses its own song.
    await page.click('[data-open=settings]')
    await page.click('#spotify-unlink')
    assert.equal(await page.evaluate(() => settings.spotify),false)
    await page.keyboard.press('Escape')
    await page.keyboard.press('s')
    await wait(() => state.filler && !state.spotify && state.elapsed > 200)
    assert.equal(played.length,5)
    assert.deepEqual(problems,[])
    console.log('Spotify-koppeling OK · gepauzeerd op',end,'van 9 s')
  } finally {
    await browser.close()
    radio.kill()
    app.kill()
  }
})().catch(error => { console.error(error); process.exitCode = 1 })
