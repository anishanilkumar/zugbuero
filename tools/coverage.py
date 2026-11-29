"""Where the network is poor along the rail lines, added to the offline timetable.

From the Bundesnetzagentur's Mobilfunk-Monitoring (© Bundesnetzagentur, Datenlizenz
Deutschland – Namensnennung 2.0; grid © GeoBasis-DE / BKG): for every 100 × 100 m
cell of Germany, how many networks (Telekom, Vodafone, Telefónica, 1&1) offer 4G or
5G there. Not which ones: the data says only how many.

Kept: the cells along VBB's rail lines (their GTFS shapes), with their neighbours, as
the phone's own route line can be a cell off, where at most one network covers. The
phone then knows, without asking anyone, where a ride has no signal (no network) or
maybe none (one network: likely not yours).

    coverage  (n, e, nets)    n, e: the cell, UTM 32N metres / 100 (as the grid names
                              it, "100mN<n>E<e>"); nets: 0 or 1 networks with 4G or 5G

    python3 tools/coverage.py TIMETABLE.sqlite VBB_GTFS.zip [MOBILFUNK.zip]
"""

from __future__ import annotations

import csv
import io
import math
import os
import re
import sqlite3
import sys
import tempfile
import urllib.request
import zipfile

USER_AGENT = "Zugbuero-timetable (+https://github.com/anishanilkumar/zugbuero)"
# Where the newest data is listed; the file's name changes with each release.
LISTING = "https://gigabitgrundbuch.bund.de/GIGA/DE/Downloads_Suche/start.html"
FALLBACK = "https://data.bundesnetzagentur.de/Bundesnetzagentur/GIGA/DE/MobilfunkMonitoring/2606/202607_MobilfunkMonitoring.zip"
TRAIN_TYPES = {"2", "100", "106", "109"}
STEP_M = 40.0


def utm32(lat: float, lon: float) -> tuple[float, float]:
    """WGS84/ETRS89 to UTM zone 32N (easting, northing), metres. As Coverage.kt."""
    a, f = 6378137.0, 1 / 298.257222101
    k0, lon0 = 0.9996, math.radians(9.0)
    e2 = f * (2 - f)
    ep2 = e2 / (1 - e2)
    phi, lam = math.radians(lat), math.radians(lon)
    n = a / math.sqrt(1 - e2 * math.sin(phi) ** 2)
    t = math.tan(phi) ** 2
    c = ep2 * math.cos(phi) ** 2
    aa = math.cos(phi) * (lam - lon0)
    m = a * ((1 - e2 / 4 - 3 * e2 ** 2 / 64 - 5 * e2 ** 3 / 256) * phi
             - (3 * e2 / 8 + 3 * e2 ** 2 / 32 + 45 * e2 ** 3 / 1024) * math.sin(2 * phi)
             + (15 * e2 ** 2 / 256 + 45 * e2 ** 3 / 1024) * math.sin(4 * phi)
             - (35 * e2 ** 3 / 3072) * math.sin(6 * phi))
    x = k0 * n * (aa + (1 - t + c) * aa ** 3 / 6 + (5 - 18 * t + t * t + 72 * c - 58 * ep2) * aa ** 5 / 120) + 500000.0
    y = k0 * (m + n * math.tan(phi) * (aa * aa / 2 + (5 - t + 9 * c + 4 * c * c) * aa ** 4 / 24
                                        + (61 - 58 * t + t * t + 600 * c - 330 * ep2) * aa ** 6 / 720))
    return x, y


def cell(lat: float, lon: float) -> tuple[int, int]:
    x, y = utm32(lat, lon)
    return int(y // 100), int(x // 100)


def rail_cells(gtfs: str) -> set[tuple[int, int]]:
    """Every cell the rail lines' shapes cross, densified, with its eight neighbours."""
    z = zipfile.ZipFile(gtfs)

    def rows(name):
        with z.open(name) as f:
            yield from csv.DictReader(io.TextIOWrapper(f, encoding="utf-8-sig"))

    routes = {r["route_id"] for r in rows("routes.txt") if r["route_type"] in TRAIN_TYPES}
    shapes = {r["shape_id"] for r in rows("trips.txt") if r["route_id"] in routes and r.get("shape_id")}
    points: dict[str, list[tuple[int, float, float]]] = {}
    for r in rows("shapes.txt"):
        if r["shape_id"] in shapes:
            points.setdefault(r["shape_id"], []).append((int(r["shape_pt_sequence"]), float(r["shape_pt_lat"]), float(r["shape_pt_lon"])))
    cells: set[tuple[int, int]] = set()
    for pts in points.values():
        pts.sort()
        prev = None
        for _, lat, lon in pts:
            xy = utm32(lat, lon)
            if prev is not None:
                d = math.dist(prev, xy)
                for i in range(1, int(d // STEP_M) + 1):
                    t = i * STEP_M / d
                    px, py = prev[0] + (xy[0] - prev[0]) * t, prev[1] + (xy[1] - prev[1]) * t
                    cells.add((int(py // 100), int(px // 100)))
            cells.add((int(xy[1] // 100), int(xy[0] // 100)))
            prev = xy
    return {(n + dn, e + de) for n, e in cells for dn in (-1, 0, 1) for de in (-1, 0, 1)}


def newest_url() -> str:
    try:
        req = urllib.request.Request(LISTING, headers={"User-Agent": USER_AGENT})
        page = urllib.request.urlopen(req, timeout=60).read().decode("utf-8", "replace")
        found = sorted(set(re.findall(r"https://data\.bundesnetzagentur\.de/[^\"' ]+?/\d{6}_MobilfunkMonitoring\.zip", page)))
        if found:
            return found[-1]
    except Exception as e:  # the listing moved: the last known file still does
        print("listing:", e, file=sys.stderr)
    return FALLBACK


def add(db_path: str, gtfs: str, mobil: str, url: str = "") -> dict:
    wanted = rail_cells(gtfs)
    poor: list[tuple[int, int, int]] = []
    seen = 0
    with zipfile.ZipFile(mobil) as z:
        name = next(n for n in z.namelist() if n.lower().endswith(".csv"))
        with z.open(name) as f:
            for r in csv.DictReader(io.TextIOWrapper(f, encoding="utf-8-sig")):
                m = re.fullmatch(r"100mN(\d+)E(\d+)", r["id"])
                if not m:
                    continue
                key = (int(m.group(1)), int(m.group(2)))
                if key not in wanted:
                    continue
                seen += 1
                nets = max(int(r["lte"] or 0), int(r["nr_gesamt"] or 0))
                if nets <= 1:
                    poor.append((key[0], key[1], nets))
    stand = re.search(r"(\d{6})_MobilfunkMonitoring", name)
    db = sqlite3.connect(db_path)
    db.execute("DROP TABLE IF EXISTS coverage")
    db.execute("CREATE TABLE coverage (n INTEGER NOT NULL, e INTEGER NOT NULL, nets INTEGER NOT NULL, PRIMARY KEY (n, e)) WITHOUT ROWID")
    db.executemany("INSERT OR REPLACE INTO coverage VALUES (?, ?, ?)", poor)
    meta = {"coverage_source": "© Bundesnetzagentur, Mobilfunk-Monitoring (dl-de/by-2.0); grid © GeoBasis-DE / BKG" + (f"; {url}" if url else ""),
            "coverage_date": stand.group(1) if stand else ""}
    db.executemany("INSERT OR REPLACE INTO meta VALUES (?, ?)", meta.items())
    db.commit()
    db.execute("VACUUM")
    db.close()
    return {"rail_cells": len(wanted), "found": seen, "poor": len(poor), "dead": sum(1 for p in poor if p[2] == 0), **meta}


def main(argv: list[str]) -> None:
    db, gtfs = argv[0], argv[1]
    if len(argv) > 2:
        print(add(db, gtfs, argv[2]))
        return
    url = newest_url()
    with tempfile.TemporaryDirectory() as d:
        path = os.path.join(d, "mobilfunk.zip")
        req = urllib.request.Request(url, headers={"User-Agent": USER_AGENT})
        with urllib.request.urlopen(req, timeout=600) as r, open(path, "wb") as f:
            while chunk := r.read(1 << 20):
                f.write(chunk)
        print(add(db, gtfs, path, url))


if __name__ == "__main__":
    main(sys.argv[1:])
