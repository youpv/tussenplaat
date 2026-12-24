// Paths use the same 24-unit grid for the full player and mini player.
const shapes = {
  play: '<path fill="currentColor" stroke="none" d="M5 4.5q0-2.8 2.4-1.6l13.2 7.6q2.1 1.5 0 3L7.4 21q-2.4 1.4-2.4-1.5Z"/>',
  pause: '<g fill="currentColor" stroke="none"><rect x="4" y="3" width="6" height="18" rx="1.5"/><rect x="14" y="3" width="6" height="18" rx="1.5"/></g>',
  skip: '<path d="M4.5 5.2q0-1.3 1.3-.5L16 11.4q.8.6 0 1.2L5.8 19.3q-1.3.8-1.3-.5Z" fill="currentColor" stroke="none"/><path d="M19.5 5v14" stroke-width="2.6"/>',
  heart: '<path d="M20.5 5.6C18 3 14.6 3.8 12 6.4 9.4 3.8 6 3 3.5 5.6-.3 9.6 3.1 14.4 12 20.5c8.9-6.1 12.3-10.9 8.5-14.9Z"/>',
  collection: '<path d="M3 5v14M7.5 5v14M11.5 5l4.8-1.1L21 18.4 16.3 20Z"/>',
  moon: '<path d="M19 16A9 9 0 0 1 8 4 9 9 0 1 0 20 16Z"/><path d="M17 3v6m-3-3h6"/>',
  mini: '<rect x="2.5" y="4.5" width="19" height="15" rx="2"/><rect x="11" y="11" width="7" height="5" rx=".8" fill="currentColor" stroke-width="1"/>',
  sliders: '<path d="M3 7h3m5 0h10M3 17h10m5 0h3"/><circle cx="8.5" cy="7" r="2.5"/><circle cx="15.5" cy="17" r="2.5"/>',
  volume: '<path d="M3 9h4l5-4v14l-5-4H3ZM16 8.5q3 3.5 0 7m3-10q5.5 6.5 0 13"/>',
  muted: '<path d="M3 9h4l5-4v14l-5-4H3Zm13 0 6 6m-6 0 6-6"/>',
  live: '<circle cx="12" cy="12" r="2" fill="currentColor"/><path d="M7.7 7.7a6 6 0 0 0 0 8.6m8.6 0a6 6 0 0 0 0-8.6M5 5a10 10 0 0 0 0 14m14 0a10 10 0 0 0 0-14"/>',
  history: '<path d="M3.3 10a9 9 0 1 1 .8 7M3 4v6h6m3-3v5l3.5 2"/>',
  filter: '<path d="m12 2.2 8 3V11q0 7.1-8 10.8Q4 18.1 4 11V5.2Z"/><path d="m8.5 12 2.5 2.5 4.5-5"/>',
  keys: '<rect x="1.5" y="5" width="21" height="14" rx="2"/><path d="M5 9h.1m3.3 0h.1m3.3 0h.1m3.3 0h.1m3.3 0h.1M5 12h.1m3.3 0h.1m3.3 0h.1m3.3 0h.1m3.3 0h.1M8 15h8"/>',
  output: '<rect x="7" y="2.5" width="14" height="19" rx="2"/><circle cx="14" cy="14" r="4"/><circle cx="14" cy="6.4" r=".65"/><path d="M3 6v12"/>',
  close: '<path d="m6 6 12 12M6 18 18 6"/>',
  external: '<path d="M5 19 19 5M6 5h13v13"/>',
  look: '<circle cx="12" cy="12" r="9"/><path d="M12 3a9 9 0 0 1 0 18Z" fill="currentColor"/>',
  music: '<path d="M9 18.5V5l11-2v13"/><circle cx="6" cy="18.5" r="3"/><circle cx="17" cy="16" r="3"/>',
  remove: '<path d="M4 12h16"/>',
}

function icon(name) {
  return '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">' +
    shapes[name] + '</svg>'
}

function poster(station, small = false) {
  const [ink, paper, tint, warm, mark] = {
    npo2: ['#b31733','#fbeccf','#f85836','#fc9a46','2'],
    npo5: ['#133f79','#f5eacb','#2678c2','#93d7e3','5'],
    klassiek: ['#43285e','#f9e6d8','#915da7','#edb1b8','K'],
    sky: ['#075369','#fbf3d9','#149fad','#7bd8c9','S'],
    radio10: ['#802c18','#feebc1','#e65016','#f9aa26','10'],
  }[station.id]
  const svg = ['<svg viewBox="0 0 400 400" xmlns="http://www.w3.org/2000/svg" aria-hidden="true">']
  const add = body => svg.push(body)
  const text = (value, x, y, size, weight, tracking, color = paper, anchor = 'start') =>
    add('<text x="' + x + '" y="' + y + '" fill="' + color + '" font-family="Arial, Liberation Sans, sans-serif" font-size="' + size + '" font-weight="' + weight + '" letter-spacing="' + tracking + '" text-anchor="' + anchor + '">' + value + '</text>')
  add('<rect width="400" height="400" fill="' + ink + '"/>')
  if (small) {
    for (let i = 0; i < 3; i++)
      add('<path d="M-20 369 Q220 369 340 142L440 -40" fill="none" stroke="' + [paper,warm,tint][i] + '" stroke-width="42" transform="translate(' + (i*27) + ' ' + (i*29) + ')"/>')
    text(mark,mark === '10' ? 170 : 158, 259,mark === '10' ? 245 : 308,900,-21,paper,'middle')
  } else {
    // Concentric rings bend into the inner sleeve. The ray direction, print
    // colours and type change together on each of the four presets.
    const flip = station.id === 'npo5' || station.id === 'radio10'
    add('<g transform="' + (flip ? 'translate(400,0) scale(-1,1)' : '') + '">')
    const lines = [tint,warm,paper,ink,tint,warm,paper,ink]
    for (let i = 0; i < lines.length; i++) {
      const r = 282 - i*20
      add('<path d="M-90 ' + (225-r) + ' H202 a' + r + ' ' + r + ' 0 0 1 0 ' + (r*2) + ' H-60" stroke="' + lines[i] + '" fill="none" stroke-width="21"/>')
    }
    add('</g>')
    const center = flip ? 196 : 202
    text(mark, center-11, 311, mark === '10' ? 222 : 255, 900, -20, paper, 'middle')
    add('<path d="M0 0H400V54H0ZM0 348H400V400H0Z" fill="' + ink + '"/>')
    const top = station.id === 'sky' ? 'SKY RADIO' : station.id === 'klassiek' ? 'NPO KLASSIEK' : station.id === 'radio10' ? 'RADIO' : 'NPO RADIO'
    text(top,24,39,19,700,1.35)
    for (let n=0;n<11;n++)
      add('<path d="M'+ (331+n*4.4) +' 23v'+ (n%5 ? 10 : 16) +'" stroke="'+paper+'" stroke-width="1.9"/>')
    text('STEREO',24,378,13,700,1.8)
    text(station.bitrate + ' KBPS',376,378,13,700,1.6,paper,'end')
  }
  return svg.join('') + '</svg>'
}
