#!/usr/bin/env python3
"""Gathers the subways, light rail and trams of the country for the zooms at which the tiles of the land do not have them yet.

    pip install mapbox-vector-tile shapely requests
    python3 scripts/map/transit.py <folder for the tiles> app/src/main/assets/land/transit.json

It follows each network from the middle of its city, tile by tile, so that only tiles are fetched through which a line runs; what was fetched once
stays in the folder. The tracks of a line become one stroke. Data: OpenStreetMap, by OpenFreeMap.
"""
import collections
import json
import math
import pathlib
import sys
import time

Z = 14
KINDS = {"subway": "metro", "light_rail": "metro", "monorail": "metro", "tram": "tram"}
# Where to begin. A network that hangs together needs one place; the search looks a tile further on all sides.
BEGIN = {
    "New York": [(-73.987, 40.752), (-74.075, 40.643), (-74.033, 40.735), (-74.165, 40.735), (-74.0, 40.64), (-73.80, 40.65)],
    "Boston": [(-71.061, 42.356), (-71.064, 42.284)], "Philadelphia": [(-75.163, 39.952), (-75.258, 39.962), (-75.12, 39.943)],
    "Washington": [(-77.028, 38.898), (-76.99, 38.900)], "Baltimore": [(-76.615, 39.291), (-76.619, 39.30)], "Atlanta": [(-84.391, 33.754)],
    "Miami": [(-80.195, 25.775)], "Chicago": [(-87.628, 41.882)], "Cleveland": [(-81.694, 41.498)], "Pittsburgh": [(-79.996, 40.441)],
    "Buffalo": [(-78.873, 42.886)], "Detroit": [(-83.05, 42.335)], "Cincinnati": [(-84.512, 39.103)], "Charlotte": [(-80.843, 35.225)],
    "Norfolk": [(-76.288, 36.850)], "Tampa": [(-82.452, 27.945)], "New Orleans": [(-90.070, 29.952)], "Memphis": [(-90.053, 35.143)],
    "St. Louis": [(-90.193, 38.628)], "Kansas City": [(-94.583, 39.099)], "Milwaukee": [(-87.910, 43.038)], "Minneapolis": [(-93.270, 44.980)],
    "Houston": [(-95.364, 29.760)], "Dallas": [(-96.799, 32.781)], "Oklahoma City": [(-97.514, 35.468)], "Denver": [(-104.995, 39.747), (-105.0, 39.753)],
    "Salt Lake City": [(-111.891, 40.766)], "Phoenix": [(-112.074, 33.449)], "Tucson": [(-110.969, 32.222)], "Las Vegas": [(-115.165, 36.118)],
    "Los Angeles": [(-118.251, 34.049), (-118.30, 33.929)], "San Diego": [(-117.161, 32.716), (-117.30, 33.19)], "San Francisco": [(-122.407, 37.785), (-122.27, 37.805), (-121.890, 37.334)],
    "Sacramento": [(-121.494, 38.580)], "Portland": [(-122.679, 45.519)], "Seattle": [(-122.332, 47.604), (-122.44, 47.25)],
    "Honolulu": [(-157.99, 21.37), (-158.03, 21.36)], "San Juan": [(-66.06, 18.41)],
}


def tile(lon, lat):
    n = 1 << Z
    return int((lon + 180) / 360 * n), int((1 - math.asinh(math.tan(math.radians(lat))) / math.pi) / 2 * n)


def crawl(url, begin, folder):
    import mapbox_vector_tile
    import requests
    ask = requests.Session()
    seen, out = set(), []
    queue = collections.deque()
    for lon, lat in begin:
        x, y = tile(lon, lat)
        queue.extend((x + i, y + j) for i in (-1, 0, 1) for j in (-1, 0, 1))
    while queue:
        x, y = queue.popleft()
        if (x, y) in seen:
            continue
        seen.add((x, y))
        if len(seen) > 900:
            raise SystemExit("a network without end: look at where it begins")
        kept = folder / f"{x}-{y}.json"
        if not kept.exists():
            for n in range(4):
                r = ask.get(url.format(z=Z, x=x, y=y), timeout=40)
                if r.ok:
                    break
                time.sleep(2 ** n)
            r.raise_for_status()
            layer = mapbox_vector_tile.decode(r.content, default_options={"y_coord_down": True}).get("transportation", {"features": [], "extent": 4096}) if r.content else {"features": [], "extent": 4096}
            lines = []
            for f in layer["features"]:
                p, g = f["properties"], f["geometry"]
                if p.get("class") != "transit" or "service" in p or p.get("subclass") not in KINDS or "LineString" not in g["type"]:
                    continue
                for part in g["coordinates"] if g["type"] == "MultiLineString" else [g["coordinates"]]:
                    lines.append([KINDS[p["subclass"]], [[c / layer["extent"] for c in at] for at in part]])
            kept.write_text(json.dumps(lines))
            time.sleep(.05)
        for kind, line in json.loads(kept.read_text()):
            out.append((kind, [(x + a, y + b) for a, b in line]))
            for a, b in line:
                for i, j, over in ((-1, 0, a <= 0), (1, 0, a >= 1), (0, -1, b <= 0), (0, 1, b >= 1)):
                    if over:
                        queue.append((x + i, y + j))
    return len(seen), out


def strokes(lines, near, fine):
    """One stroke for tracks that lie within [near] of each other, all in tiles; what it leaves of the others ends on it, so that nothing gapes."""
    from shapely.geometry import LineString, Point
    from shapely.ops import linemerge, nearest_points, unary_union
    from shapely.strtree import STRtree
    # Not cut where tracks cross: of a line that weaves only crumbs would be left.
    one = linemerge([LineString(l) for l in lines if len(l) > 1])
    one = sorted((l.simplify(fine / 3) for l in getattr(one, "geoms", [one])), key=lambda l: -l.length)
    kept = []
    for l in one:
        tree = STRtree(kept) if kept else None
        # A stroke that has others beside it is kept where it is on its own.
        by = [kept[i] for i in tree.query(l.buffer(near))] if kept else []
        rest = l.difference(unary_union(by).buffer(near)) if by else l
        rest = [p for p in getattr(rest, "geoms", [rest]) if not p.is_empty]
        for p in rest:
            at = list(p.coords)
            joined = 0
            for end in (0, -1):
                here = Point(at[end])
                old = [k for k in by if here.distance(k) < near * 1.05]
                if old:
                    to = min((nearest_points(here, k)[1] for k in old), key=here.distance)
                    at.insert(0, (to.x, to.y)) if end == 0 else at.append((to.x, to.y))
                    joined += 1
            # A short bulge beside a stroke is the other track of a station.
            if joined and p.length < near * 2 and (joined == 1 or Point(at[0]).distance(Point(at[-1])) < near * 3):
                continue
            kept.append(LineString(at))
    return [list(l.simplify(fine).coords) for l in kept]


def main(folder, out):
    import requests
    folder = pathlib.Path(folder)
    folder.mkdir(parents=True, exist_ok=True)
    url = requests.get("https://tiles.openfreemap.org/planet", timeout=30).json()["tiles"][0]
    features = []
    for city, begin in BEGIN.items():
        tiles, lines = crawl(url, begin, folder)
        lat = begin[0][1]
        metre = (1 << Z) / (40_075_017 * math.cos(math.radians(lat)))
        told = []
        for kind in ("metro", "tram"):
            own = [l for k, l in lines if k == kind]
            if not own:
                continue
            n = 1 << Z
            parts = [[[round(x / n * 360 - 180, 4), round(math.degrees(math.atan(math.sinh(math.pi * (1 - 2 * y / n)))), 4)] for x, y in l] for l in strokes(own, 45 * metre, 9 * metre)]
            parts = sorted(p for p in parts if len(p) > 1 and p[0] != p[1])
            features.append({"type": "Feature", "properties": {"kind": kind, "city": city}, "geometry": {"type": "MultiLineString", "coordinates": parts}})
            told.append(f"{kind} {len(own)} -> {len(parts)} strokes, {sum(map(len, parts))} points")
        print(city, tiles, "tiles;", "; ".join(told) or "NOTHING", flush=True)
    pathlib.Path(out).write_text(json.dumps({"type": "FeatureCollection", "features": features}, separators=(",", ":")) + "\n")


if __name__ == "__main__":
    main(*sys.argv[1:])
