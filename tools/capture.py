"""Record compressed live radio, ICY offsets, arrival clock and playlist snapshots."""
import argparse
import datetime as dt
import json
from pathlib import Path
import threading
import time
import urllib.request

STREAMS = {
    "npo2": "https://icecast.omroep.nl/radio2-bb-mp3",
    "npo2sb": "https://icecast.omroep.nl/radio2-sb-mp3",
    "npo5": "https://icecast.omroep.nl/radio5-bb-mp3",
    "klassiek": "https://icecast.omroep.nl/radio4-bb-mp3",
    "radio10": "https://playerservices.streamtheworld.com/api/livestream-redirect/RADIO10.mp3",
    "538": "https://playerservices.streamtheworld.com/api/livestream-redirect/RADIO538.mp3",
    "sky": "https://playerservices.streamtheworld.com/api/livestream-redirect/SKYRADIO.mp3",
}
PLAYLIST = "https://www.nporadio2.nl/api/tracks"


def now():
    return dt.datetime.now(dt.timezone.utc).isoformat(timespec="milliseconds")


def log(file, **fields):
    print(json.dumps(dict(utc=now(), **fields), ensure_ascii=False), file=file, flush=True)


def record(out, station, stop):
    with (out / (station + ".jsonl")).open("x") as events:
        index = 0
        while time.monotonic() < stop:
            try:
                request = urllib.request.Request(STREAMS[station], headers={"Icy-MetaData": "1"})
                with urllib.request.urlopen(request, timeout=15) as stream:
                    if not stream.headers.get_content_type().startswith("audio/"):
                        raise ValueError(stream.headers.get_content_type())
                    size = int(stream.headers.get("icy-metaint", 0))
                    name = f"{station}-{index:02}.mp3"
                    index += 1
                    log(events, fileName=name, url=STREAMS[station], bitrate=stream.headers.get("icy-br"), metaint=size)
                    with (out / name).open("xb", buffering=0) as audio:
                        next_clock = 0
                        while time.monotonic() < stop:
                            block = stream.read(size or 16384)
                            if not block:
                                raise EOFError("stream closed")
                            audio.write(block)
                            if time.monotonic() >= next_clock:
                                log(events, offset=audio.tell())
                                next_clock = time.monotonic() + 10
                            if size:
                                length = 16 * stream.read(1)[0]
                                if length:
                                    field = stream.read(length).rstrip(b"\0")
                                    try:
                                        data = field.decode("utf-8")
                                    except UnicodeDecodeError:
                                        data = field.decode("latin-1")
                                    log(events, offset=audio.tell(), icy=data)
                        log(events, end=audio.tell())
            except Exception as error:
                log(events, error=str(error))
                time.sleep(2)


def playlist(out, stop):
    with (out / "tracks.jsonl").open("x") as events:
        last = None
        while time.monotonic() < stop:
            try:
                with urllib.request.urlopen(PLAYLIST, timeout=10) as response:
                    snapshot = [{k: row.get(k) for k in ("artist", "title", "startdatetime", "enddatetime")}
                                for row in json.load(response)["data"]]
                    log(events, server=response.headers.get("date"), tracks=snapshot if last != snapshot else None)
                    last = snapshot
            except Exception as error:
                log(events, error=str(error))
            time.sleep(max(0, min(15, stop - time.monotonic())))


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("out", type=Path)
    parser.add_argument("--minutes", type=float, default=240)
    parser.add_argument("--compare-minutes", type=float, default=0)
    parser.add_argument("--extra-minutes", type=float, default=0,
                        help="Also capture Radio 5, Klassiek and Radio 10 with ICY metadata")
    parser.add_argument("--history-minutes", type=float, default=0,
                        help="Also capture the lower bitrate for late-join tests")
    args = parser.parse_args()
    args.out.mkdir(parents=True, exist_ok=False)
    start = time.monotonic()
    stop = start + args.minutes * 60
    threads = [threading.Thread(target=playlist, args=(args.out, stop))]
    for station in STREAMS:
        duration = args.history_minutes if station == "npo2sb" else args.compare_minutes
        if station in {"npo5", "klassiek", "radio10"}:
            duration = args.extra_minutes
        end = stop if station == "npo2" else min(stop, start + duration * 60)
        if end > start:
            threads.append(threading.Thread(target=record, args=(args.out, station, end)))
    for worker in threads:
        worker.start()
    for worker in threads:
        worker.join()
