"""Measure repeated waveforms in real Icecast recordings, independently of the app."""
import argparse
import csv
from pathlib import Path
import subprocess
import numpy as np

RATE = 8000
HOP = 240000
FFT = 262144


def decode(path, start, duration):
    # Seek with a pre-roll so MP3 bit reservoir and filter transients are outside the probe.
    skip = min(start, 1)
    return ["ffmpeg", "-v", "error", "-ss", str(start-skip), "-i", str(path),
            "-ss", str(skip), "-t", str(duration), "-ar", str(RATE), "-ac", "1", "-f", "f32le", "-"]


def load_probes(path, source):
    templates = []
    with path.open() as f:
        for record in csv.DictReader(f, delimiter="\t"):
            start, length = float(record["start_s"]), float(record["length_s"])
            pcm = subprocess.check_output(decode(source, start, length))
            x = np.diff(np.frombuffer(pcm, dtype="<f4"))
            if not 0 < len(x) <= FFT-HOP:
                raise ValueError(f"Probe outside input or too long: {record}")
            x -= x.mean()
            x /= np.linalg.norm(x)
            templates.append((record["name"], len(x), np.fft.rfft(x[::-1], FFT), float(record["minimum"])))
    return templates


def survey(source, probes, start, duration):
    templates = load_probes(probes, source)
    print("seconds\tprobe\tr")
    with subprocess.Popen(decode(source, start, duration), stdout=subprocess.PIPE) as stream:
        raw = b""
        offset = 0
        while True:
            raw += stream.stdout.read(4 * FFT - len(raw))
            if len(raw) < 8:
                break
            block = np.diff(np.frombuffer(raw, dtype="<f4"))
            power = np.r_[0, np.cumsum(block ** 2, dtype="float64")]
            spectrum = np.fft.rfft(block, FFT)
            hits = []
            for name, n, kernel, minimum in templates:
                if n > len(block):
                    continue
                dot = np.fft.irfft(spectrum * kernel, FFT)[n-1:len(block)]
                norm = np.sqrt(np.maximum(1e-10, power[n:] - power[:-n]))
                match = (dot / norm)[:HOP]
                peaks = np.flatnonzero(match > minimum)
                if peaks.size:
                    for region in np.split(peaks, np.flatnonzero(np.diff(peaks) > RATE / 2) + 1):
                        peak = region[np.argmax(match[region])]
                        hits.append((start + (offset + peak)/RATE, name, match[peak]))
            for time, name, score in sorted(hits):
                print(f"{time:.5f}\t{name}\t{score:.4f}", flush=True)
            if len(raw) <= 4 * HOP:
                break
            raw = raw[4*HOP:]
            offset += HOP
        if stream.wait() != 0:
            raise RuntimeError("Audio decode failed")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("source", type=Path)
    parser.add_argument("--probes", type=Path, default=Path("docs/data/probes.tsv"))
    parser.add_argument("--start", type=float, default=0)
    parser.add_argument("--duration", type=float, default=24*3600)
    args = parser.parse_args()
    survey(args.source, args.probes, args.start, args.duration)
