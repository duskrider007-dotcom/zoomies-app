"""Packs the drivable roads of an OpenStreetMap extract, with their speed limits, for the app.

    pip install osmium numpy
    python build_road_limits.py british-columbia-latest.osm.pbf app/src/main/assets/roads/bc.bin

The extract comes from https://download.geofabrik.de (© OpenStreetMap contributors, ODbL).

Most main roads carry a posted limit. Where one is missing, the limit of the same named road next
to it is used; failing that it is guessed (BC: 50 in built-up areas, 80 outside) and marked so.

File, big-endian:
    "ZRD1", int32 date yyyymmdd, int32 tiles, then per tile int32 key and int32 offset (sorted by
    key), then int32 end offset. key = row * 20000 + column, row = floor((lat - 48) / 0.02),
    column = floor((lon + 140) / 0.03).
    A tile is a run of polylines up to the next offset: uint8 limit km/h (0 = unknown), uint8 flags
    (1 = guessed, 2 = ramp), uint8 points, then per point int16 north and int16 east of the tile's
    south-west corner in 1e-5 degrees.
"""
import datetime, math, os, re, struct, sys
from collections import Counter, defaultdict

import numpy as np
import osmium

ROADS = ["motorway", "trunk", "primary", "secondary", "tertiary", "unclassified", "residential", "living_street"]
LINKS = {"motorway_link", "trunk_link", "primary_link", "secondary_link", "tertiary_link"}
LAT0, LON0, DLAT, DLON, UNIT = 48.0, -140.0, 0.02, 0.03, 1e-5
GUESSED, RAMP = 1, 2


def kmh(text):
    m = re.fullmatch(r"\s*(\d+)\s*(mph)?\s*", text or "")
    if not m:
        return None
    v = int(m[1]) * (1.609344 if m[2] else 1)
    return int(round(v / 5) * 5) if 5 <= v <= 130 else None


def read(path):
    ways = []
    for w in osmium.FileProcessor(path, osmium.osm.WAY).with_filter(osmium.filter.KeyFilter("highway")):
        g = w.tags.get
        if g("highway") in LINKS or g("highway") in ROADS:
            both = [v for v in (kmh(g("maxspeed:forward")), kmh(g("maxspeed:backward"))) if v]
            limit = kmh(g("maxspeed")) or (min(both) if both else None)
            ways.append((g("highway"), limit, g("name") or g("ref") or "", [n.ref for n in w.nodes]))
    ids = np.unique(np.concatenate([np.array(w[3], dtype=np.int64) for w in ways]))
    wanted = osmium.IdTracker()
    for i in ids:
        wanted.add_node(int(i))
    lat, lon = np.full(len(ids), np.nan), np.full(len(ids), np.nan)
    for n in osmium.FileProcessor(path, osmium.osm.NODE).with_filter(wanted.id_filter()):
        j = np.searchsorted(ids, n.id)
        lat[j], lon[j] = n.location.lat, n.location.lon
    out = []
    for kind, limit, name, refs in ways:
        k = np.searchsorted(ids, np.array(refs, dtype=np.int64))
        if len(k) >= 2 and not np.isnan(lat[k]).any():
            out.append((kind, limit, name, refs[0], refs[-1], np.c_[lat[k], lon[k]]))
    return out


def built_up(ways):
    """Cells of about 500 m with at least 600 m of residential street in them and their neighbours."""
    street = Counter()
    for kind, _, _, _, _, p in ways:
        if kind in ("residential", "living_street"):
            for a, b in zip(p, p[1:]):
                street[int(a[0] / 0.005), int(a[1] / 0.0075)] += math.hypot((b[0] - a[0]) * 110574, (b[1] - a[1]) * 72000)
    return lambda q: sum(street.get((int(q[0] / 0.005) + i, int(q[1] / 0.0075) + j), 0) for i in (-1, 0, 1) for j in (-1, 0, 1)) >= 600


def fill_gaps(ways):
    """[(limit, flags)] per way."""
    limits = [w[1] for w in ways]
    ends = defaultdict(list)
    for i, w in enumerate(ways):
        if w[2]:
            ends[w[2], w[3]].append(i)
            ends[w[2], w[4]].append(i)
    reached = [0 if l else None for l in limits]
    front = [i for i, l in enumerate(limits) if l]
    for step in range(1, 7):  # Up to six pieces along the same road, nearest first.
        votes = defaultdict(list)
        for i in front:
            for node in (ways[i][3], ways[i][4]):
                for j in ends[ways[i][2], node] if ways[i][2] else ():
                    if limits[j] is None and ways[j][0] == ways[i][0]:
                        votes[j].append(limits[i])
        front = []
        for j, v in votes.items():
            limits[j], reached[j] = min(v), step
            front.append(j)
    town = built_up(ways)
    out = []
    for i, (kind, _, _, _, _, p) in enumerate(ways):
        flags = 0
        limit = limits[i]
        if kind in LINKS:
            flags |= RAMP
        elif limit is None:
            flags |= GUESSED
            limit = 50 if kind in ("residential", "living_street") or town(p[len(p) // 2]) else 80
        out.append((limit or 0, flags))
    return out


def thin(p, metres=3.0):
    """Douglas-Peucker: drops points that lie within [metres] of the line without them."""
    xy = np.c_[p[:, 0] * 110574, p[:, 1] * 111320 * math.cos(math.radians(p[0, 0]))]
    keep = np.zeros(len(p), bool)
    keep[[0, -1]] = True
    stack = [(0, len(p) - 1)]
    while stack:
        a, b = stack.pop()
        if b - a < 2:
            continue
        d = xy[b] - xy[a]
        q = xy[a + 1:b] - xy[a]
        n = math.hypot(*d)
        off = np.abs(q[:, 0] * d[1] - q[:, 1] * d[0]) / n if n > 0.5 else np.hypot(q[:, 0], q[:, 1])
        k = int(off.argmax())
        if off[k] > metres:
            keep[a + 1 + k] = True
            stack += [(a, a + 1 + k), (a + 1 + k, b)]
    return p[keep]


def tiles_of(a, b):
    """Every tile a segment passes through (sampled every ~100 m, corners cut by less than that are covered by the reader's margin)."""
    n = max(1, int(max(abs(b[0] - a[0]) / 0.001, abs(b[1] - a[1]) / 0.0015)) + 1)
    return {(int((a[0] + (b[0] - a[0]) * s / n - LAT0) // DLAT), int((a[1] + (b[1] - a[1]) * s / n - LON0) // DLON)) for s in range(n + 1)}


def pack(ways, limits, path, date):
    tiles = defaultdict(bytearray)
    for (_, _, _, _, _, p), (limit, flags) in zip(ways, limits):
        p = thin(p)
        runs = defaultdict(list)
        for i, (a, b) in enumerate(zip(p, p[1:])):
            for t in tiles_of(a, b):
                r = runs[t]
                if r and r[-1][-1] == i and len(r[-1]) < 250:
                    r[-1].append(i + 1)
                else:
                    r.append([i, i + 1])
        for (row, col), parts in runs.items():
            for part in parts:
                body = tiles[row * 20000 + col]
                body += struct.pack(">BBB", limit, flags, len(part))
                for i in part:
                    north = round((p[i][0] - LAT0 - row * DLAT) / UNIT)
                    east = round((p[i][1] - LON0 - col * DLON) / UNIT)
                    body += struct.pack(">hh", max(-32768, min(32767, north)), max(-32768, min(32767, east)))
    keys = sorted(tiles)
    offset = 12 + 8 * len(keys) + 4
    out = bytearray(b"ZRD1" + struct.pack(">ii", date, len(keys)))
    for k in keys:
        out += struct.pack(">ii", k, offset)
        offset += len(tiles[k])
    out += struct.pack(">i", offset)
    for k in keys:
        out += tiles[k]
    os.makedirs(os.path.dirname(path) or ".", exist_ok=True)
    open(path, "wb").write(out)
    print(f"{len(ways)} roads, {len(keys)} tiles, {len(out) / 1e6:.1f} MB")


if __name__ == "__main__":
    source, target = sys.argv[1:3]
    roads = read(source)
    pack(roads, fill_gaps(roads), target, int(datetime.date.fromtimestamp(os.path.getmtime(source)).strftime("%Y%m%d")))
