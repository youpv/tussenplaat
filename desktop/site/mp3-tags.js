// Read only the text tags used by the selector. Ignore malformed, embedded
// artwork, encrypted and compressed frames. Bytes never leave the worker.
function fileTags(name, bytes, fallbackStyle) {
  const values = {}
  const ascii = (at,n) => String.fromCharCode(...bytes.subarray(at,at+n))
  function size(start, safe) {
    let n=0
    for (const byte of bytes.subarray(start,start+4)) {
      if (safe && byte>=128) return -1
      n = n*(safe ? 128 : 256)+byte
    }
    return n
  }
  function text(data) {
    const encoding = ['windows-1252','utf-16le','utf-16be','utf-8'][data[0]]
    if (!encoding) return ''
    const hasBom = data[0]===1 && data[1]===254 && data[2]===255
    return new TextDecoder(hasBom ? 'utf-16be' : encoding).decode(data.subarray(1,2049)).split('\0')[0].trim()
  }
  const view = new DataView(bytes.buffer,bytes.byteOffset,bytes.byteLength)
  const utf8 = (at,n) => new TextDecoder().decode(bytes.subarray(at,at+Math.min(n,2048))).trim()
  if (bytes.length>=42 && ascii(0,4)==='fLaC') {
    // Vorbis comments: little-endian lengths, NAME=value.
    const names = { ARTIST:'TPE1',TITLE:'TIT2',DATE:'TDRC',YEAR:'TYER',GENRE:'TCON',BPM:'TBPM' }
    for (let at=4,last=false;!last && at+4<=bytes.length;) {
      last = bytes[at]>=128
      const kind = bytes[at] & 127, end = at+4+(view.getUint32(at) & 0xffffff)
      if (end>bytes.length) break
      if (kind===4 && at+12<=end) {
        let p = at+8+view.getUint32(at+4,true)
        const count = p+4<=end ? view.getUint32(p,true) : 0
        p += 4
        for (let n=0;n<Math.min(count,256) && p+4<=end;n++) {
          const length = view.getUint32(p,true)
          p += 4
          if (p+length>end) break
          const line = utf8(p,length), split = line.indexOf('=')
          const id = names[line.slice(0,split).toUpperCase()]
          if (split>0 && id) values[id] ||= line.slice(split+1).trim()
          p += length
        }
      }
      at = end
    }
  }
  if (bytes.length>=12 && ascii(0,4)==='RIFF' && ascii(8,4)==='WAVE') {
    const names = { IART:'TPE1',INAM:'TIT2',ICRD:'TDRC',IGNR:'TCON' }
    for (let at=12;at+8<=bytes.length;) {
      const length = view.getUint32(at+4,true), end = Math.min(at+8+length,bytes.length)
      if (ascii(at,4)==='LIST' && ascii(at+8,4)==='INFO')
        for (let p=at+12;p+8<=end;) {
          const n = view.getUint32(p+4,true), id = names[ascii(p,4)]
          if (id && p+8+n<=end) values[id] ||= utf8(p+8,n).split('\0')[0].trim()
          p += 8+n+(n & 1)
        }
      at += 8+length+(length & 1)
    }
  }
  const version = bytes[3]
  if (bytes.length>=10 && ascii(0,3)==='ID3' && (version===3 || version===4) && !(bytes[5] & 128)) {
    const end = Math.min(10+size(6,true),bytes.length,4*1024*1024)
    let offset = 10
    if (bytes[5] & 64) {
      const ext = size(offset,version===4)
      if (ext<4) offset=end
      else offset+=ext+(version===3 ? 4 : 0)
    }
    for (let n=0;n<256 && offset+10<=end;n++) {
      const id = ascii(offset,4)
      const length = size(offset+4,version===4)
      if (length<1 || offset+10+length>end) break
      if (bytes[offset+9]===0 && ['TPE1','TIT2','TYER','TDRC','TCON','TBPM'].includes(id))
        values[id]=text(bytes.subarray(offset+10,offset+10+length))
      offset+=10+length
    }
  }
  const tail = bytes.length-128
  if (tail>=0 && ascii(tail,3)==='TAG') {
    const read = (offset,n) => new TextDecoder('windows-1252').decode(bytes.subarray(tail+offset,tail+offset+n)).split('\0')[0].trim()
    values.TIT2 ||= read(3,30)
    values.TPE1 ||= read(33,30)
    values.TYER ||= read(93,4)
    values.TCON ||= String(bytes.at(-1))
  }
  const label = name.replace(/\.[^.]*$/,'').replace(/^\s*\d{1,3}[. _-]+/, '')
  const split = label.indexOf(' - ')
  const artist = values.TPE1 || (split < 0 ? 'Eigen muziek' : label.slice(0,split).trim())
  const title = values.TIT2 || (split < 0 ? label : label.slice(split+3).trim())
  const style = values.TCON || fallbackStyle
  const bpm = Number(values.TBPM)
  const era = Number((values.TDRC || values.TYER || '').slice(0,4))
  return {
    file:name + ':' + bytes.length,artist:artist.slice(0,180),title:title.slice(0,240),personal:true,
    style, bpm:bpm>=40 && bpm<=400 ? bpm : 0, era:era>=1900 && era<=2100 ? era : 0,
  }
}

if (typeof module !== 'undefined') module.exports = fileTags
