"""The timetable the phone keeps, so Zugbüro searches with no signal: Berlin-Brandenburg's trains.

From VBB's open GTFS (CC BY 4.0, https://www.vbb.de/vbbgtfs), only the trains
(RE, RB, FEX and the S-Bahn): no buses, trams or U-Bahn, which is what makes it
small enough for a phone. One SQLite file, read on the phone as it is:

    stations  (num, id, name, lat, lon)       id: VBB's station (parent) id, Transitous's "de-VBB_<id>"
    lines     (id, line, operator, mode)      mode: REGIONAL_RAIL or SUBURBAN, as Transitous says
    trips     (id, line, service, headsign)
    times     (trip, seq, station, arr, dep)  station: stations.num; seconds after midnight of the service day (can pass 24 h)
    services  (id, start, end, days)          days: Monday = 1, Tuesday = 2, ... Sunday = 64
    exceptions(service, date, added)          dates YYYYMMDD
    meta      (key, value)                    built, valid_from, valid_to, source

    python3 tools/offline.py OUT.sqlite [GTFS.zip]
"""

from __future__ import annotations

import csv
import datetime as dt
import io
import os
import sqlite3
import sys
import tempfile
import urllib.request
import zipfile

# Who asks VBB for its file: the app, and where to find out about it.
USER_AGENT = "Zugbuero-timetable (+https://github.com/anishanilkumar/zugbuero)"

SOURCE = "https://www.vbb.de/vbbgtfs"
TRAIN_TYPES = {"2": "REGIONAL_RAIL", "100": "REGIONAL_RAIL", "106": "REGIONAL_RAIL", "109": "SUBURBAN"}
DAYS = ("monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday")

SCHEMA = """
CREATE TABLE stations (num INTEGER PRIMARY KEY, id TEXT NOT NULL UNIQUE, name TEXT NOT NULL, lat REAL NOT NULL, lon REAL NOT NULL);
CREATE TABLE lines (id INTEGER PRIMARY KEY, line TEXT NOT NULL, operator TEXT NOT NULL, mode TEXT NOT NULL);
CREATE TABLE trips (id INTEGER PRIMARY KEY, line INTEGER NOT NULL, service INTEGER NOT NULL, headsign TEXT NOT NULL);
CREATE TABLE times (trip INTEGER NOT NULL, seq INTEGER NOT NULL, station INTEGER NOT NULL, arr INTEGER NOT NULL, dep INTEGER NOT NULL);
CREATE TABLE services (id INTEGER PRIMARY KEY, start TEXT NOT NULL, "end" TEXT NOT NULL, days INTEGER NOT NULL);
CREATE TABLE exceptions (service INTEGER NOT NULL, date TEXT NOT NULL, added INTEGER NOT NULL);
CREATE TABLE meta (key TEXT PRIMARY KEY, value TEXT NOT NULL);
"""
INDEXES = """
CREATE INDEX times_station ON times (station, dep);
CREATE INDEX times_trip ON times (trip, seq);
CREATE INDEX exceptions_date ON exceptions (date);
"""


def rows(z: zipfile.ZipFile, name: str):
    with z.open(name) as f:
        yield from csv.DictReader(io.TextIOWrapper(f, encoding="utf-8-sig"))


def seconds(hms: str) -> int:
    h, m, s = (int(x) for x in hms.split(":"))
    return h * 3600 + m * 60 + s


def download(to: str) -> None:
    req = urllib.request.Request(SOURCE, headers={"User-Agent": USER_AGENT})
    with urllib.request.urlopen(req, timeout=300) as r, open(to, "wb") as f:
        while chunk := r.read(1 << 20):
            f.write(chunk)


def build(out: str, gtfs: str) -> dict:
    z = zipfile.ZipFile(gtfs)
    agencies = {a["agency_id"]: a["agency_name"] for a in rows(z, "agency.txt")}
    lines: dict[str, tuple[int, str, str, str]] = {}
    for r in rows(z, "routes.txt"):
        mode = TRAIN_TYPES.get(r["route_type"])
        if mode:
            lines[r["route_id"]] = (len(lines) + 1, r["route_short_name"], agencies.get(r["agency_id"], ""), mode)

    services: dict[str, int] = {}
    trips: dict[str, tuple[int, int, int, str]] = {}
    for r in rows(z, "trips.txt"):
        line = lines.get(r["route_id"])
        if line is None:
            continue
        sid = services.setdefault(r["service_id"], len(services) + 1)
        trips[r["trip_id"]] = (len(trips) + 1, line[0], sid, r.get("trip_headsign") or "")

    parent: dict[str, str] = {}
    places: dict[str, tuple[str, float, float]] = {}
    for r in rows(z, "stops.txt"):
        parent[r["stop_id"]] = r["parent_station"] or r["stop_id"]
        if not r["parent_station"]:
            places[r["stop_id"]] = (r["stop_name"], float(r["stop_lat"]), float(r["stop_lon"]))

    tmp = out + ".part"
    if os.path.exists(tmp):
        os.remove(tmp)
    db = sqlite3.connect(tmp)
    db.executescript(SCHEMA)
    nums: dict[str, int] = {}
    batch = []
    for r in rows(z, "stop_times.txt"):
        trip = trips.get(r["trip_id"])
        if trip is None:
            continue
        station = parent.get(r["stop_id"], r["stop_id"])
        num = nums.setdefault(station, len(nums) + 1)
        batch.append((trip[0], int(r["stop_sequence"]), num, seconds(r["arrival_time"] or r["departure_time"]),
                      seconds(r["departure_time"] or r["arrival_time"])))
        if len(batch) >= 50_000:
            db.executemany("INSERT INTO times VALUES (?, ?, ?, ?, ?)", batch)
            batch.clear()
    db.executemany("INSERT INTO times VALUES (?, ?, ?, ?, ?)", batch)

    db.executemany("INSERT INTO stations VALUES (?, ?, ?, ?, ?)",
                   [(n, s, *places[s]) for s, n in nums.items() if s in places])
    db.executemany("INSERT INTO lines VALUES (?, ?, ?, ?)", lines.values())
    db.executemany("INSERT INTO trips VALUES (?, ?, ?, ?)", trips.values())
    lo, hi = "99999999", "00000000"
    for r in rows(z, "calendar.txt"):
        if r["service_id"] in services:
            days = sum(1 << i for i, d in enumerate(DAYS) if r[d] == "1")
            db.execute("INSERT INTO services VALUES (?, ?, ?, ?)", (services[r["service_id"]], r["start_date"], r["end_date"], days))
            lo, hi = min(lo, r["start_date"]), max(hi, r["end_date"])
    have = {row[0] for row in db.execute("SELECT id FROM services")}
    for name, sid in services.items():
        if sid not in have:   # only in calendar_dates
            db.execute("INSERT INTO services VALUES (?, '00000000', '00000000', 0)", (sid,))
    db.executemany("INSERT INTO exceptions VALUES (?, ?, ?)",
                   ((services[r["service_id"]], r["date"], 1 if r["exception_type"] == "1" else 0)
                    for r in rows(z, "calendar_dates.txt") if r["service_id"] in services))
    meta = {"built": dt.datetime.now(dt.timezone.utc).isoformat(timespec="seconds"), "valid_from": lo, "valid_to": hi,
            "source": "VBB GTFS, CC BY 4.0 (" + SOURCE + ")", "region": "Berlin-Brandenburg"}
    db.executemany("INSERT INTO meta VALUES (?, ?)", meta.items())
    db.executescript(INDEXES)
    db.commit()
    db.execute("VACUUM")
    db.close()
    os.replace(tmp, out)
    return {**meta, "stations": len(nums), "trips": len(trips), "bytes": os.path.getsize(out)}


def main(argv: list[str]) -> None:
    out = argv[0]
    if len(argv) > 1:
        print(build(out, argv[1]))
        return
    with tempfile.TemporaryDirectory() as d:
        z = os.path.join(d, "vbb.zip")
        download(z)
        print(build(out, z))


if __name__ == "__main__":
    main(sys.argv[1:])
