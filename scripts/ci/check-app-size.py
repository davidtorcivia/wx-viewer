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
they have limits of their own. So have the same scenes laid open, assets/cities/*.quick, which spare the phone the unpacking, and their first pictures, assets/cities/*.looks. They are packed already, so a ZIP takes off hardly anything. The settings of all other places, assets/sheets/*.sheets, are counted in the
same way, with limits of their own. So are the dresses of some days, assets/dresses/*.dress.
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
# The sums of cities, open cities, first pictures and settings hold only the app that has them built in (-Pwx.bundlePlaces=true); every other app has none.
# The owner on 2 January 2027, for more cities and regions: lift the app limit as needed. The limits of a single file stayed.
CITIES_LIMIT = 16_000_000  # It was 5, for five cities, then 8. Whose decision this is: docs/app-size.md.
# The cities laid open, for a quick first picture. The owner on 25 December 2026: lift the limit as needed, the point is to keep things small; on 28 December: dramatically quicker.
QUICK_LIMIT = 2_500_000
QUICKS_LIMIT = 32_000_000  # It was 16, then 28 until the twentieth city.
# The sharp first pictures of the cities. The owner on 28 December 2026: still too slow to the first picture.
LOOK_LIMIT = 3_000_000
LOOKS_LIMIT = 32_000_000
# One setting, and all of them. The director of the pictures has set these; the owner has not said yet whether they hold: docs/app-size.md.
SETTING_LIMIT = 4_000_000
SETTINGS_LIMIT = 48_000_000
# What a place wears on some days: docs/holidays.md. One, which over a city may have only 100_000 (scripts/places/places.py holds that), and all of them.
DRESS_LIMIT = 120_000
# All dresses: it was 16 for the first 225; the owner wants every place to keep the whole year.
DRESSES_LIMIT = 32_000_000

LIBRARY = re.compile(r"lib/([^/]+)/[^/]+\.so$")
CODE = re.compile(r"classes\d*\.dex$")
CITY = re.compile(r"assets/cities/([^/]+)\.pack$")
QUICK = re.compile(r"assets/cities/([^/]+)\.quick$")
LOOK = re.compile(r"assets/cities/([^/]+)\.looks$")
SETTING = re.compile(r"assets/sheets/([^/]+)\.sheets$")
DRESS = re.compile(r"assets/dresses/([^/]+)\.dress$")


def kind(name):
    if LIBRARY.match(name):
        return "native libraries"
    if CODE.match(name):
        return "code"
    if name.startswith("res/") or name == "resources.arsc":
        return "resources"
    if CITY.match(name):
        return "cities"
    if QUICK.match(name):
        return "cities, laid open"
    if LOOK.match(name):
        return "first pictures of the cities"
    if SETTING.match(name):
        return "settings"
    if DRESS.match(name):
        return "dresses"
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
    parts, types, written_out, written_out_8, cities, quicks, looks, settings, dresses, sent, sent_quicks, sent_looks, sent_settings, sent_dresses = {}, set(), 0, 0, {}, {}, {}, {}, {}, 0, 0, 0, 0, 0
    with zipfile.ZipFile(path) as app:
        for entry in app.infolist():
            part = kind(entry.filename)
            parts[part] = parts.get(part, 0) + entry.compress_size
            city = CITY.match(entry.filename)
            if city:
                cities[city[1]] = entry.compress_size
                sent += len(zlib.compress(app.read(entry), 9))
            quick = QUICK.match(entry.filename)
            if quick:
                quicks[quick[1]] = entry.compress_size
                sent_quicks += len(zlib.compress(app.read(entry), 9))
            look = LOOK.match(entry.filename)
            if look:
                looks[look[1]] = entry.compress_size
                sent_looks += len(zlib.compress(app.read(entry), 9))
            setting = SETTING.match(entry.filename)
            if setting:
                settings[setting[1]] = entry.compress_size
                sent_settings += len(zlib.compress(app.read(entry), 9))
            dress = DRESS.match(entry.filename)
            if dress:
                dresses[dress[1]] = entry.compress_size
                sent_dresses += len(zlib.compress(app.read(entry), 9))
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
            "cities": cities, "cities_download": sent, "quicks": quicks, "quicks_download": sent_quicks, "looks": looks, "looks_download": sent_looks, "settings": settings, "settings_download": sent_settings,
            "dresses": dresses, "dresses_download": sent_dresses,
            "download": packed(path) - sent - sent_quicks - sent_looks - sent_settings - sent_dresses,
            "installed": size + written_out - pictures(cities, quicks, looks, settings, dresses),
            "installed_8": size + written_out_8 - pictures(cities, quicks, looks, settings, dresses)}


def pictures(*kinds):
    return sum(sum(kind.values()) for kind in kinds)


def faults(app, download_limit=DOWNLOAD_LIMIT, installed_limit=INSTALLED_LIMIT):
    out = []
    if len(app["types"]) != 1:
        out.append(f"{app['name']}: expected libraries for one processor type, found {app['types'] or 'none'}")
    for what, limit in (("download", download_limit), ("installed", installed_limit)):
        if app[what] > limit:
            out.append(f"{app['name']}: {what} {app[what]:,} bytes without cities and settings is over the limit of {limit:,}")
    for city, size in app["cities"].items():
        if size > CITY_LIMIT:
            out.append(f"{app['name']}: the city {city}, {size:,} bytes, is over the limit of {CITY_LIMIT:,}")
    if sum(app["cities"].values()) > CITIES_LIMIT:
        out.append(f"{app['name']}: all cities, {sum(app['cities'].values()):,} bytes, are over the limit of {CITIES_LIMIT:,}; "
                   f"{heaviest(app)} is the heaviest")
    for city, size in app["quicks"].items():
        if size > QUICK_LIMIT:
            out.append(f"{app['name']}: the open city {city}, {size:,} bytes, is over the limit of {QUICK_LIMIT:,}")
    if sum(app["quicks"].values()) > QUICKS_LIMIT:
        out.append(f"{app['name']}: all open cities, {sum(app['quicks'].values()):,} bytes, are over the limit of {QUICKS_LIMIT:,}; "
                   f"{heaviest(app, 'quicks')} is the heaviest")
    for city, size in app["looks"].items():
        if size > LOOK_LIMIT:
            out.append(f"{app['name']}: the first pictures of {city}, {size:,} bytes, are over the limit of {LOOK_LIMIT:,}")
    if sum(app["looks"].values()) > LOOKS_LIMIT:
        out.append(f"{app['name']}: all first pictures, {sum(app['looks'].values()):,} bytes, are over the limit of {LOOKS_LIMIT:,}; "
                   f"{heaviest(app, 'looks')} are the heaviest")
    for land, size in app["settings"].items():
        if size > SETTING_LIMIT:
            out.append(f"{app['name']}: the setting {land}, {size:,} bytes, is over the limit of {SETTING_LIMIT:,}")
    if sum(app["settings"].values()) > SETTINGS_LIMIT:
        out.append(f"{app['name']}: all settings, {sum(app['settings'].values()):,} bytes, are over the limit of {SETTINGS_LIMIT:,}; "
                   f"{heaviest(app, 'settings')} is the heaviest")
    for dress, size in app["dresses"].items():
        if size > DRESS_LIMIT:
            out.append(f"{app['name']}: the dress {dress}, {size:,} bytes, is over the limit of {DRESS_LIMIT:,}")
    if sum(app["dresses"].values()) > DRESSES_LIMIT:
        out.append(f"{app['name']}: all dresses, {sum(app['dresses'].values()):,} bytes, are over the limit of {DRESSES_LIMIT:,}; "
                   f"{heaviest(app, 'dresses')} is the heaviest")
    return out


def warnings(app, installed_limit=INSTALLED_LIMIT):
    if app["installed_8"] <= installed_limit:
        return []
    return [f"{app['name']}: installed on Android 8 {app['installed_8']:,} bytes without cities and settings is over {installed_limit:,}. "
            "This does not fail: the owner has to say whether the limit holds there"]


def heaviest(app, what="cities"):
    one = max(app[what], key=app[what].get)
    return f"{one} ({app[what][one]:,} bytes)"


def table(apps):
    mb = lambda size: f"{size / 1e6:.2f}"
    names = list(dict.fromkeys(part for app in apps for part in app["parts"]))
    rows = [["MB", *(app["name"] for app in apps)], ["---", *("---:" for _ in apps)]]
    rows += [[part, *(mb(app["parts"].get(part, 0)) for app in apps)] for part in names]
    cities = [sum(app["cities"].values()) for app in apps]
    rows.append([f"**download without cities and settings** (limit {mb(DOWNLOAD_LIMIT)})", *(mb(app["download"]) for app in apps)])
    rows.append([f"**installed without cities and settings** (limit {mb(INSTALLED_LIMIT)})", *(mb(app["installed"]) for app in apps)])
    rows.append(["installed without cities and settings on Android 8 (warns only)", *(mb(app["installed_8"]) for app in apps)])
    rows.append([f"**cities** (limit {mb(CITIES_LIMIT)})", *(mb(size) for size in cities)])
    rows.append([f"heaviest city (limit {mb(CITY_LIMIT)})", *(heaviest(app) if app["cities"] else "none" for app in apps)])
    rows.append([f"**cities laid open** (limit {mb(QUICKS_LIMIT)})", *(mb(sum(app["quicks"].values())) for app in apps)])
    rows.append([f"heaviest open city (limit {mb(QUICK_LIMIT)})", *(heaviest(app, "quicks") if app["quicks"] else "none" for app in apps)])
    rows.append([f"**first pictures of the cities** (limit {mb(LOOKS_LIMIT)})", *(mb(sum(app["looks"].values())) for app in apps)])
    rows.append([f"heaviest first pictures (limit {mb(LOOK_LIMIT)})", *(heaviest(app, "looks") if app["looks"] else "none" for app in apps)])
    rows.append([f"**settings** (limit {mb(SETTINGS_LIMIT)})", *(mb(sum(app["settings"].values())) for app in apps)])
    rows.append([f"heaviest setting (limit {mb(SETTING_LIMIT)})", *(heaviest(app, "settings") if app["settings"] else "none" for app in apps)])
    rows.append([f"**dresses** (limit {mb(DRESSES_LIMIT)})", *(mb(sum(app["dresses"].values())) for app in apps)])
    rows.append([f"heaviest dress (limit {mb(DRESS_LIMIT)})", *(heaviest(app, "dresses") if app["dresses"] else "none" for app in apps)])
    rows.append(["download with all", *(mb(app["download"] + app["cities_download"] + app["quicks_download"] + app["looks_download"] + app["settings_download"] + app["dresses_download"]) for app in apps)])
    rows.append(["installed with all", *(mb(app["installed"] + pictures(app["cities"], app["quicks"], app["looks"], app["settings"], app["dresses"])) for app in apps)])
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
