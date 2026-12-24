#!/usr/bin/python3
"""A silent stand-in for the Spotify app on its own session bus. Every song
lasts 9 s. Like the real app, it moves on to another song at the end."""
import sys
import time

from gi.repository import Gio, GLib

SPEC = """<node><interface name="org.mpris.MediaPlayer2.Player">
<method name="Pause"/><method name="Play"/><method name="OpenUri"><arg direction="in" type="s"/></method>
<property name="PlaybackStatus" type="s" access="read"/><property name="Metadata" type="a{sv}" access="read"/>
<property name="Position" type="x" access="read"/></interface></node>"""
LENGTH = 9.0
song = {"id": "", "at": 0.0, "since": None}


def position():
    return song["at"] + (time.monotonic() - song["since"] if song["since"] else 0)


def log(*words):
    print(f"{time.monotonic():.2f}", *words, flush=True)


def start(recording):
    song.update(id=recording, at=0.0, since=time.monotonic())
    log("play", recording)


def tick():
    if song["since"] and position() >= LENGTH:
        start("X" * 22)
    return True


def call(bus, sender, path, interface, method, args, reply):
    if method == "OpenUri":
        recording = args.unpack()[0].rsplit(":", 1)[-1]
        GLib.timeout_add(500, lambda: start(recording) and False)
    elif method == "Pause" and song["since"]:
        song.update(at=position(), since=None)
        log("pause", round(song["at"], 1))
    elif method == "Play" and not song["since"]:
        song["since"] = time.monotonic()
        log("resume")
    reply.return_value(None)


def read(bus, sender, path, interface, name):
    if name == "PlaybackStatus":
        return GLib.Variant("s", "Playing" if song["since"] else "Paused")
    if name == "Position":
        return GLib.Variant("x", int(position() * 1e6))
    return GLib.Variant("a{sv}", {} if not song["id"] else {
        # Spotifast writes the recording as hex in its object path.
        "mpris:trackid": GLib.Variant("o", "/spotifast/Track/t" + ("spotify:track:" + song["id"]).encode().hex()),
        "mpris:length": GLib.Variant("x", int(LENGTH * 1e6)),
        "xesam:title": GLib.Variant("s", "Proefnummer"),
    })


def ready(bus, name):
    interface = Gio.DBusNodeInfo.new_for_xml(SPEC).interfaces[0]
    bus.register_object("/org/mpris/MediaPlayer2", interface, call, read, None)


Gio.bus_own_name(Gio.BusType.SESSION, "org.mpris.MediaPlayer2.spotifast", 0, ready, None, lambda *_: sys.exit(1))
GLib.timeout_add(20, tick)
GLib.MainLoop().run()
