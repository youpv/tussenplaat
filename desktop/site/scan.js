// Separate worker. Measuring a personal MP3 must not block live decoding.
let prepared
const privateFiles = new Map()
onmessage = async ({ data }) => {
  if (data.type === 'init') { prepared = RadioEngine.create(data.binary,privateFiles); return }
  const engine = await prepared
  const { packet, name } = data
  const item = fileTags(name,packet,data.fallbackStyle)
  engine.start('npo2')
  privateFiles.set(item.file,packet)
  const info = engine.add(item)
  privateFiles.clear()
  if (!info) postMessage(null)
  else postMessage({ item:{ ...item,...info }, bytes:packet }, [packet.buffer])
}
