// The guide belongs to the station. A saved title remains a usable in-stream
// rule on days when the NPO only publishes the names of today's programmes.
const guides = new Map()
const guideClock = new Intl.DateTimeFormat('nl-NL', { timeZone:'Europe/Amsterdam', hour:'2-digit', minute:'2-digit' })

function prepareGuides() {
  for (const station of stations.filter(s => s.guide)) {
    const saved = read('shows.' + station.id)
    const ignored = new Set(Array.isArray(saved) ? saved.slice(0,96).map(showName).filter(Boolean) : [])
    guides.set(station.id,{ station, ignored, slots:[], refresh:0, loading:false })
    $('guide-station').add(new Option(station.name,station.id))
  }
  $('programmes').ontoggle = () => { if ($('programmes').open) openGuide() }
  $('guide-station').onchange = openGuide
  $('show-search').oninput = drawGuide
}

async function refreshGuide(station) {
  const guide = guides.get(station.id)
  if (guide.loading || guide.refresh > Date.now()) return
  guide.loading = true
  guide.refresh = Date.now()+60000
  try {
    const response = await fetch(station.guide,{ credentials:'omit',signal:AbortSignal.timeout(8000) })
    if (!response.ok) return
    const slots = schedule(await response.json())
    if (!slots.length) return
    // Keep yesterday's last slots while a time-shifted listener crosses midnight.
    const recent = guide.slots.filter(slot => slot.end <= slots[0].start && slot.end > Date.now()-3600000)
    guide.slots = [...recent,...slots].slice(-96)
    guide.refresh = Math.max(guide.refresh,Math.min(Date.now()+1800000,slots.at(-1).end))
    if (station === selected && guide.ignored.size) player.send('config',{ options:options() })
  } catch { /* The in-stream programme titles are independent of this request. */ }
  finally {
    guide.loading = false
    if ($('programmes').open && $('guide-station').value === station.id) drawGuide()
  }
}

function showCount() {
  const count = [...guides.values()].reduce((total,guide) => total + guide.ignored.size,0)
  $('show-count').textContent = count ? ' · ' + count : ''
}
function openGuide() {
  const guide = guides.get($('guide-station').value)
  $('show-search').value = ''
  refreshGuide(guide.station)
  drawGuide()
}

function drawGuide() {
  const id = $('guide-station').value
  const { ignored, slots, loading } = guides.get(id)
  const list = $('show-list')
  const query = $('show-search').value.trim().toLowerCase()
  const now = Date.now()
  const live = slots.find(s => s.start <= now && now < s.end)
  $('guide-status').textContent = slots.length ? 'Kies de programma’s die je voortaan wilt vervangen door muziek. Tijden zijn in Nederlandse tijd.'
    : loading ? 'Gids ophalen…' : 'De gids is nog niet beschikbaar. De speler gebruikt de programmatitels uit de uitzending.'
  const names = [live?.name,...ignored,...slots.map(s=>s.name),...(id==='npo2' ? bundle.npo2Shows : [])]
  const seen = new Set()
  const rows = []
  for (const name of names) {
    if (!name || !name.toLowerCase().includes(query) || seen.has(name.toLowerCase())) continue
    seen.add(name.toLowerCase())
    const row = create('label',null,'row')
    const caption = create('span',name)
    const matches = slots.filter(s => s.name.toLowerCase()===name.toLowerCase())
    if (matches.length) {
      const intervals = matches.map(s => guideClock.format(s.start) + ' – ' + guideClock.format(s.end))
      caption.append(create('small',(matches.includes(live) ? 'Nu · ' : '') + intervals.join(', ')))
    }
    const input = create('input')
    input.type = 'checkbox'
    input.setAttribute('role','switch')
    const rule = [...ignored].find(title => title.toLowerCase() === name.toLowerCase()) || name
    input.checked = ignored.has(rule)
    input.onchange = () => {
      if (input.checked && ignored.size >= 96) {
        input.checked = false
        $('guide-status').textContent = 'Je kunt per zender 96 programma’s overslaan.'
        return
      }
      if (input.checked) ignored.add(rule)
      else ignored.delete(rule)
      if (!persist('shows.' + id,[...ignored])) $('guide-status').textContent = 'Je keuze blijft geldig tot je dit tabblad sluit.'
      showCount()
      if (selected.id === id) player.send('config',{ options:options() })
    }
    row.append(caption,input)
    rows.push(row)
  }
  list.replaceChildren(...rows)
  if (!rows.length && !loading) list.append(create('p',query ? 'Geen programma gevonden.' : 'Er staan nog geen programma’s in de gids.','note'))
  list.scrollTop = 0
}
