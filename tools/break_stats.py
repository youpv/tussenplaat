"""Report acoustic calibration and manually labelled break lengths, without using the detector."""
import argparse
import bisect
import csv
import datetime as dt
from pathlib import Path
from statistics import median


def rows(path):
    with path.open() as stream:
        return list(csv.DictReader(stream, delimiter="\t"))


def radio_music(path, end):
    # Keep only verified playlist windows. A stale title on top of a long
    # ad break would otherwise be counted as both music and advertising.
    played = {round(dt.datetime.fromisoformat(row["start"]).timestamp()*1000)
              for row in rows(path.with_name("history.tsv")) if row["set"] == "npo2"}
    spans = set()
    with path.open() as stream:
        for record in csv.reader(stream, delimiter="\t"):
            if record[1] == "origin":
                origin = int(record[2])
            if record[1] != "track" or int(record[2]) not in played:
                continue
            start, stop = ((int(t) - origin) / 1000 for t in record[2:4])
            if 60 < stop <= end and stop - start > 44:
                spans.add((max(0, start + 24), stop - 20))
    return sorted(spans)


def analyse(path, cutoff):
    signals = {}
    for row in rows(path / "signals.tsv"):
        t = int(row["end_cs"]) / 100
        if t <= cutoff:
            signals.setdefault(row["cue"], []).append((t, int(row["milli"]), int(row["programme"])))
    sections = {}
    for label in rows(path / "annotations.tsv"):
        start, end = float(label["start_s"]), float(label["end_s"])
        if end <= cutoff:
            sections.setdefault(label["label"], []).append((start, end))
    sections["music"] = radio_music(path / "events.tsv", cutoff)
    blocks = sections["ad"]
    lengths = [round(b-a, 3) for a, b in blocks]
    print(f"n={len(blocks)} min={min(lengths):.3f} median={median(lengths):.4f} max={max(lengths):.3f}"
          f" total={sum(lengths):.3f} s")
    print("start_s\tend_s\tduration_s\tster_peak\tguitar_peak\tseparators")
    for start, end in blocks:
        intro = next((b for a, b in sections["sterIntro"] if start-.3 <= b < end), start)
        before = max((x for t, x, _ in signals["ster"] if abs(t-intro) < .3), default=0)
        after = max((x for t, x, _ in signals["guitar"] if abs(t-end-1.86) < .3), default=0)
        pings = [t for t, x, _ in signals["ping"] if start < t < end and x >= 550]
        distinct = sum(t - p > .5 for p, t in zip([-1] + pings, pings))
        print(f"{start:.3f}\t{end:.3f}\t{end-start:.3f}\t{before}\t{after}\t{distinct}")
    print("class\tseconds\twindows\tspeech>=1.05\t+programme")
    ticks = signals["speech"]
    times = [t for t, _, _ in ticks]
    for name in ("dj", "news", "traffic", "ad", "music", "station", "promo"):
        spans = sections.get(name, [])
        data = [value for a, b in spans for value in
                ticks[bisect.bisect_left(times, a+3):bisect.bisect_right(times, b)]]
        above = [flag for _, score, flag in data if score >= 1050]
        print(f"{name}\t{sum(b-a for a,b in spans):.2f}\t{len(data)}\t{len(above)}\t{sum(above)}")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--data", type=Path, default=Path("docs/data"))
    parser.add_argument("--until", type=float, default=7200)
    args = parser.parse_args()
    analyse(args.data, args.until)
