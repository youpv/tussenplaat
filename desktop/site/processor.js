// The audio device, not a timer in a background tab, sets the pace.
// About a second of decoded sound sits outside the radio engine. A browser
// that is busy elsewhere can keep the decoder waiting for hundreds of
// milliseconds, and 200 ms was not enough to bridge that.
const low = 43200, batch = 5760
class RadioOutput extends AudioWorkletProcessor {
  constructor() {
    super()
    this.port.onmessage = ({ data }) => {
      if (data.port) {
        this.bridge = data.port
        this.bridge.onmessage = ({ data }) => {
          if (data.id !== this.id) return
          if (data.type === 'pcm') {
            this.audio.push(data.data)
            this.queued += data.data.length / 2
            this.requested -= data.data.length / 2
            if (data.finish) this.fade = Math.min(9600, this.queued)
          }
        }
      }
      this.id = data.id
      this.audio = []
      this.at = this.queued = this.requested = this.fade = 0
      this.ready = false
    }
  }

  process(inputs, outputs) {
    if (!this.bridge || !this.id) return true
    if (!this.fade && this.queued + this.requested <= low) {
      this.requested += batch
      this.bridge.postMessage({ id: this.id, frames: batch })
    }
    const [left, right] = outputs[0]
    if (!this.ready && (this.queued >= batch || this.fade)) {
      this.ready = true
      this.port.postMessage({ type: 'audible', id: this.id })
    }
    if (!this.ready) return true
    for (let i = 0; i < left.length; i++) {
      const current = this.audio[0]
      if (!current) {
        this.ready = false
        this.port.postMessage({ type: 'starved', id: this.id })
        break
      }
      // A title-change timer drains the existing PCM before suspension.
      // Starting a pause from the worker would cut up to a second from a song.
      const gain = this.fade ? Math.min(1, (this.queued - 1) / this.fade) : 1
      left[i] = gain * current[this.at++] / 32768
      right[i] = gain * current[this.at++] / 32768
      this.queued--
      if (this.at === current.length) {
        this.audio.shift()
        this.at = 0
      }
      if (this.fade && !this.queued) {
        this.fade = 0
        this.ready = false
        this.port.postMessage({ type: 'sleep', id: this.id })
        break
      }
    }
    return true
  }
}
registerProcessor('radio-output', RadioOutput)
