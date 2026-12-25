#!/usr/bin/env python3
"""The size gate: says what an app file for one phone weighs, and fails when it is over the limit.

    python3 scripts/ci/check-app-size.py wx-viewer-arm64-v8a.apk ...

Two sizes count, both in decimal megabytes:

* download: the app file packed as the ZIP that CI hands out. Our libraries and our code are not
  packed in the app file, so the ZIP, not the file itself, is what goes over the air.
* installed: the app file as it lies on the phone, and a second copy of all libraries and code that are
  packed in it, for Android must write those out before it can run them. The machine code Android
  makes from the busiest part of the code comes on top; it cannot be measured without a phone.
  This is so from Android 9 on. Android 8, the oldest that the app runs on, writes the code out even if it is
  not packed. That size has a line of its own and a warning when it is over the limit, but it does not fail:
  whether the limit is meant for Android 8 too, the owner of the app has not said yet.

The scenes of the cities, assets/cities/*.pack, are counted for themselves: both sizes are those of the app without them, and
they have limits of their own. They are packed already, so a ZIP takes off hardly anything.
"""
import argparse
import re
import sys
import zipfile
import zlib
from pathlib import Path

# docs/app-size.md. Raise a limit only when the owner of the app says so.
DOWNLOAD_LIMIT = 8_000_000
INSTALLED_LIMIT = 20_000_000  # It was 16, then 17.5. The owner on 25 December 2026: raise it as needed, the point is to keep things small.
CITY_LIMIT = 1_000_000
CITIES_LIMIT = 8_000_000  # It was 5, for five cities. Whose decision this is: docs/app-size.md.

LIBRARY = re.compile(r"lib/([^/]+)/[^/]+\.so$")
CODE = re.compile(r"classes\d*\.dex$")
CITY = re.compile(r"assets/cities/([^/]+)\.pack$")


def kind(name):
    if LIBRARY.match(name):
        return "native libraries"
    if CODE.match(name):
        return "code"
    if name.startswith("res/") or name == "resources.arsc":
        return "resources"
    if CITY.match(name):
        return "cities"
    if name.startswith("assets/"):
        return "assets"
    return "other"


def packed(path):
    """The size of one file in a ZIP at level 9, without the ZIP's own hundred bytes."""
    pack, size = zlib.compressobj(9, zlib.DEFLATED, -zlib.MAX_WBITS), 0
    with open(path, "rb") as source:
        while block := source.read(1 << 20):
            size += len(pack.compress(block))
    return size + len(pack.flush())


def measure(path):
    path = Path(path)
    parts, types, written_out, written_out_8, cities, sent = {}, set(), 0, 0, {}, 0
    with zipfile.ZipFile(path) as app:
        for entry in app.infolist():
            part = kind(entry.filename)
            parts[part] = parts.get(part, 0) + entry.compress_size
            city = CITY.match(entry.filename)
            if city:
                cities[city[1]] = entry.compress_size
                sent += len(zlib.compress(app.read(entry), 9))
            library = LIBRARY.match(entry.filename)
            if library:
                types.add(library[1])
            code = CODE.match(entry.filename)
            is_packed = entry.compress_type != zipfile.ZIP_STORED
            if (library or code) and is_packed:
                written_out += entry.file_size
            if code or library and is_packed:
                written_out_8 += entry.file_size
    size = path.stat().st_size
    parts["file list, alignment, signature"] = size - sum(parts.values())
    return {"name": path.name, "types": sorted(types), "parts": parts, "file": size,
            "cities": cities, "cities_download": sent, "download": packed(path) - sent,
            "installed": size + written_out - sum(cities.values()),
            "installed_8": size + written_out_8 - sum(cities.values())}


def faults(app, download_limit=DOWNLOAD_LIMIT, installed_limit=INSTALLED_LIMIT):
    out = []
    if len(app["types"]) != 1:
        out.append(f"{app['name']}: expected libraries for one processor type, found {app['types'] or 'none'}")
    for what, limit in (("download", download_limit), ("installed", installed_limit)):
        if app[what] > limit:
            out.append(f"{app['name']}: {what} {app[what]:,} bytes without cities is over the limit of {limit:,}")
    for city, size in app["cities"].items():
        if size > CITY_LIMIT:
            out.append(f"{app['name']}: the city {city}, {size:,} bytes, is over the limit of {CITY_LIMIT:,}")
    if sum(app["cities"].values()) > CITIES_LIMIT:
        out.append(f"{app['name']}: all cities, {sum(app['cities'].values()):,} bytes, are over the limit of {CITIES_LIMIT:,}; "
                   f"{heaviest(app)} is the heaviest")
    return out


def warnings(app, installed_limit=INSTALLED_LIMIT):
    if app["installed_8"] <= installed_limit:
        return []
    return [f"{app['name']}: installed on Android 8 {app['installed_8']:,} bytes without cities is over {installed_limit:,}. "
            "This does not fail: the owner has to say whether the limit holds there"]


def heaviest(app):
    city = max(app["cities"], key=app["cities"].get)
    return f"{city} ({app['cities'][city]:,} bytes)"


def table(apps):
    mb = lambda size: f"{size / 1e6:.2f}"
    names = list(dict.fromkeys(part for app in apps for part in app["parts"]))
    rows = [["MB", *(app["name"] for app in apps)], ["---", *("---:" for _ in apps)]]
    rows += [[part, *(mb(app["parts"].get(part, 0)) for app in apps)] for part in names]
    cities = [sum(app["cities"].values()) for app in apps]
    rows.append([f"**download without cities** (limit {mb(DOWNLOAD_LIMIT)})", *(mb(app["download"]) for app in apps)])
    rows.append([f"**installed without cities** (limit {mb(INSTALLED_LIMIT)})", *(mb(app["installed"]) for app in apps)])
    rows.append(["installed without cities on Android 8 (warns only)", *(mb(app["installed_8"]) for app in apps)])
    rows.append([f"**cities** (limit {mb(CITIES_LIMIT)})", *(mb(size) for size in cities)])
    rows.append([f"heaviest city (limit {mb(CITY_LIMIT)})", *(heaviest(app) if app["cities"] else "none" for app in apps)])
    rows.append(["download with cities", *(mb(app["download"] + app["cities_download"]) for app in apps)])
    rows.append(["installed with cities", *(mb(app["installed"] + size) for app, size in zip(apps, cities))])
    return "\n".join(f"| {' | '.join(row)} |" for row in rows)


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("apk", nargs="+", type=Path)
    apps = [measure(path) for path in parser.parse_args(argv).apk]
    print(table(apps))
    for warning in (warning for app in apps for warning in warnings(app)):
        print(f"\nWarning: {warning}")
    found = [fault for app in apps for fault in faults(app)]
    for fault in found:
        print(fault, file=sys.stderr)
    return 1 if found else 0


if __name__ == "__main__":
    sys.exit(main())
