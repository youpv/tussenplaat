"""Reproduce the portable music fixture using NPO track history and the native meter."""
import argparse
import csv
import datetime as dt
import json
from pathlib import Path
import subprocess
import urllib.request
from zoneinfo import ZoneInfo

CHART = "https://www.nporadio2.nl/api/charts/npo-radio-2-top-2000-van-2025-12-25"
LOCAL = ZoneInfo("Europe/Amsterdam")


def profile(path, artist, begin=0, end=None):
    if end is None:
        end = path.stat().st_size
    data = subprocess.check_output(["build/profile", str(path), str(begin), str(end - begin), artist], text=True)
    return data.strip().split("\t")


def chart_samples(folder):
    folder.mkdir(exist_ok=True, parents=True)
    chart = folder / "chart.json"
    if not chart.is_file():
        with urllib.request.urlopen(CHART, timeout=20) as response:
            chart.write_bytes(response.read())
    for item in reversed(json.loads(chart.read_text())["positions"][:9]):
        track, no = item["track"], item["position"]["current"]
        url = track.get("previewUrl") or ""
        bpm, energy, source = "", "", "artist"
        # Audition only previews directly hosted by the NPO. No streaming-service credentials.
        if url.startswith("https://assets.stemtool.npox.nl/audio/"):
            audio = folder / f"{no}.mp3"
            if not audio.exists():
                with urllib.request.urlopen(url, timeout=15) as response:
                    audio.write_bytes(response.read())
            bpm, energy = profile(audio, track["artist"])
            source = "npo-preview"
        yield ["top2000", item["broadcastTime"], track["artist"], track["title"], bpm, energy, source]


def radio_samples(replay, annotations):
    audio = replay / "npo2.mp3"
    # A title can remain on screen throughout an ad. Only use music that was
    # on air for at least half the listed slot as a reference for the vibe test.
    with annotations.open() as stream:
        interruptions = [(float(row["start_s"]), float(row["end_s"]))
                         for row in csv.DictReader(stream, delimiter="\t")
                         if row["label"] in ("ad", "news", "traffic", "dj", "station", "promo")]
    tracks = {}
    titles = []
    with (replay / "events.tsv").open() as f:
        for row in csv.reader(f, delimiter="\t"):
            if row[1] == "origin":
                origin = int(row[2])
            elif row[1] == "icy":
                artist = row[2].removeprefix("StreamTitle='").split(" - ")[0]
                titles.append((origin + int(row[0]) / 24, artist.casefold()))
            elif row[1] == "track":
                tracks[int(row[2])] = (int(row[3]), row[4], row[5])

    def corroborated(start):
        return any(0 <= at-start <= 15_000 and artist == tracks[start][1].casefold()
                   for at, artist in titles)

    # Resolve conflicting API windows before attributing the measured BPM
    # to an artist. The two sources normally agree within 5–9 seconds.
    selected = []
    for start, (end, artist, title) in sorted(tracks.items()):
        if end - start < 30_000 or end < origin + 20000:
            continue
        if selected and tracks[selected[-1]][0] > start + 40_000:
            if corroborated(selected[-1]) or not corroborated(start):
                continue
            selected.pop()
        selected.append(start)
    for start in selected:
        end, artist, title = tracks[start]
        a, b = (start - origin)/1000, (end - origin)/1000
        non_music = sum(max(0, min(b, right)-max(a, left)) for left, right in interruptions)
        if non_music > (b - a)/2:
            continue
        begin_byte = max(0, (start - origin) * 24)
        end_byte = (end - origin) * 24
        if end_byte > audio.stat().st_size:
            continue
        bpm, energy = profile(audio, artist, begin_byte, end_byte)
        time = dt.datetime.fromtimestamp(start/1000, LOCAL)
        yield ["npo2", time.isoformat(), artist, title, bpm, energy, "icecast"]


if __name__ == "__main__":
    args = argparse.ArgumentParser(description=__doc__)
    args.add_argument("--replay", type=Path, default=Path("captures/replay"))
    args.add_argument("--chart", type=Path, default=Path("captures/top2000"))
    args.add_argument("--annotations", type=Path, default=Path("docs/data/annotations.tsv"))
    args.add_argument("--out", type=Path, default=Path("docs/data/history.tsv"))
    options = args.parse_args()
    with options.out.open("w") as f:
        writer = csv.writer(f, delimiter="\t", lineterminator="\n", quoting=csv.QUOTE_NONE, escapechar="\\")
        writer.writerow(["set", "start", "artist", "title", "bpm", "energy", "source"])
        writer.writerows(chart_samples(options.chart))
        writer.writerows(radio_samples(options.replay, options.annotations))
