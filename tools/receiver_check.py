"""Send independent stereo tones through the real Cast LOAD and local AAC relay.

The Android encoder is replaced by FFmpeg. No discovery, casting, microphone,
media-session control or physical sound output occurs in this test.
"""
import array
import math
import os
from pathlib import Path
import subprocess
import sys
import tempfile


def tone(samples, hz):
    radians = 2 * math.pi * hz / 48000
    real = sum(x * math.cos(i * radians) for i, x in enumerate(samples))
    imag = sum(x * math.sin(i * radians) for i, x in enumerate(samples))
    return math.hypot(real, imag) * 2 / len(samples)


def test(folder):
    run = subprocess.run
    ffmpeg = ["ffmpeg", "-v", "error", "-nostdin"]
    run([*ffmpeg, "-f", "lavfi", "-i",
         "aevalsrc=0.25*sin(2*PI*440*t)|0.10*sin(2*PI*660*t):s=48000:d=3",
         "-c:a", "aac", "-b:a", "192k", "-f", "adts", str(folder / "input.aac")], check=True)
    env = dict(os.environ, RADIO_AAC_PROBE_DIR=str(folder))
    run(["./gradlew", "--no-daemon", "--offline", "-Pandroid.builder.sdkDownload=false",
         ":app:testDebugUnitTest", "--rerun", "--tests",
         "*.RoomCastSessionTest.castLoadProvidesDecodableStereoOverTheTemporaryAudioLink"],
        cwd="android", env=env, check=True)
    link = folder / "output.aac"
    result = run([*ffmpeg, "-i", str(link), "-f", "f32le", "-"],
                 check=True, stdout=subprocess.PIPE)
    pcm = array.array("f", result.stdout)
    if sys.byteorder == "big":
        pcm.byteswap()
    assert 48000 * 6 <= len(pcm) <= 48000 * 6 + 4096
    left, right = pcm[48000:144000:2], pcm[48001:144000:2]
    first, second = tone(left, 440), tone(right, 660)
    assert .20 < first < .30 and .075 < second < .125
    assert tone(left, 660) < .005 and tone(right, 440) < .005
    print(f"Cast LOAD · {link.stat().st_size} bytes · {len(pcm)//2} stereo frames · "
          f"left 440 Hz {first:.3f} · right 660 Hz {second:.3f}")


if __name__ == "__main__":
    Path("build").mkdir(exist_ok=True)
    with tempfile.TemporaryDirectory(dir="build") as directory:
        test(Path(directory).resolve())
