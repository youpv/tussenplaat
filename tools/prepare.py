"""Join overlapping NPO Icecast connections and make a causal replay timeline."""
import argparse
import datetime as dt
import hashlib
import json
from pathlib import Path
import statistics
from zoneinfo import ZoneInfo

LOCAL = ZoneInfo("Europe/Amsterdam")
BYTE_RATE = 24_000  # 192 kbit/s constant bitrate


def timestamp(text):
    if not text:
        return 0
    value = dt.datetime.fromisoformat(text)
    if value.tzinfo is None:
        value = value.replace(tzinfo=LOCAL)
    return round(value.timestamp() * 1000)


def records(path):
    with path.open() as stream:
        return [json.loads(row) for row in stream if row.endswith("\n")]


def overlap(a, b):
    # Compare every overlapping byte, including the last partial MP3 frame.
    size = a.stat().st_size
    with a.open("rb") as previous, b.open("rb") as following:
        window = min(size, 2 * 1024 * 1024)
        previous.seek(size - window)
        tail = previous.read()
        head = following.read(window)
        start = tail.rfind(head[:2048])
        if start < 0 or tail[start:] != head[:window - start]:
            raise ValueError(f"No continuous audio overlap between {a} and {b}. Use separate replays.")
        return window - start


def prepare(out, folders):
    segments = []
    polls = []
    for folder in folders:
        for record in records(folder / "npo2.jsonl"):
            if "fileName" in record:
                if int(record["bitrate"]) * 125 != BYTE_RATE:
                    raise ValueError("This timeline requires the 192 kbit/s NPO stream")
                segments.append((folder / record["fileName"], []))
            elif "offset" in record:
                segments[-1][1].append(record)
        polls.extend(records(folder / "tracks.jsonl"))
    if not segments:
        raise ValueError("No audio recorded")

    events, clocks, parts = [], [], []
    total = 0
    digest = hashlib.sha256()
    out.mkdir(exist_ok=True, parents=True)
    with (out / "npo2.mp3").open("wb") as target:
        for index, (path, rows) in enumerate(segments):
            n = path.stat().st_size
            shared = overlap(path, segments[index+1][0]) if index+1 < len(segments) else 0
            keep = n - shared
            if shared == 0:
                keep -= keep % 576
            if keep % 576:
                raise ValueError("NPO join is not on a 48 kHz MPEG-1 Layer III frame boundary")
            parts.append(dict(path=f"{path.parent.name}/{path.name}", offset=total, size=keep, overlap=shared))
            with path.open("rb") as source:
                left = keep
                while left:
                    block = source.read(min(left, 1024 * 1024))
                    if not block:
                        raise EOFError(path)
                    digest.update(block)
                    target.write(block)
                    left -= len(block)
            for row in rows:
                if row["offset"] > keep:
                    continue
                offset = total + row["offset"]
                if "icy" in row:
                    events.append((offset, "icy", row["icy"]))
                elif row["offset"] >= 40 * BYTE_RATE:
                    clocks.append(timestamp(row["utc"]) - offset * 1000 / BYTE_RATE)
            total += keep

    origin = round(statistics.median(clocks))
    last = {}
    for poll in sorted(polls, key=lambda x: x["utc"]):
        offset = (timestamp(poll["utc"]) - origin) * BYTE_RATE // 1000
        if offset > total:
            continue
        for song in reversed((poll.get("tracks") or [])[:12]):
            start = timestamp(song["startdatetime"])
            if not start or song == last.get(start):
                continue
            last[start] = song
            events.append((max(0, offset), "track", start, timestamp(song["enddatetime"]),
                           song["artist"], song["title"]))
    with (out / "events.tsv").open("w") as log:
        print(0, "origin", origin, sep="\t", file=log)
        for event in sorted(events):
            print(*(str(x).replace("\t", " ").replace("\n", " ") for x in event), sep="\t", file=log)

    arrival = dt.datetime.fromtimestamp(origin/1000, LOCAL)
    deviations = [abs(clock - origin) for clock in clocks]
    manifest = dict(start=arrival.isoformat(), duration=total / BYTE_RATE,
                    sha256=digest.hexdigest(), parts=parts, clocks=len(clocks),
                    medianAbsoluteErrorMs=round(statistics.median(deviations), 1),
                    apiRequests=len(polls), apiErrors=sum("error" in r for r in polls))
    (out / "capture.json").write_text(json.dumps(manifest, indent=2) + "\n")
    print(json.dumps(manifest, indent=2))


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("out", type=Path)
    parser.add_argument("folders", type=Path, nargs="+")
    args = parser.parse_args()
    prepare(args.out, args.folders)
