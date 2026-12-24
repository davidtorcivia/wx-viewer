#!/usr/bin/env python3
"""The size gate: says what an app file for one phone weighs, and fails when it is over the limit.

    python3 scripts/ci/check-app-size.py wx-viewer-arm64-v8a.apk ...

Two sizes count, both in decimal megabytes:

* download: the app file packed as the ZIP that CI hands out. Our libraries and our code are not
  packed in the app file, so the ZIP, not the file itself, is what goes over the air.
* installed: the app file as it lies on the phone, and a second copy of all libraries and code that are
  packed in it, for Android must write those out before it can run them. The machine code Android
  makes from the busiest part of the code comes on top; it cannot be measured without a phone.
"""
import argparse
import re
import sys
import zipfile
import zlib
from pathlib import Path

# docs/app-size.md. Raise a limit only when the owner of the app says so.
DOWNLOAD_LIMIT = 8_000_000
INSTALLED_LIMIT = 16_000_000

LIBRARY = re.compile(r"lib/([^/]+)/[^/]+\.so$")
CODE = re.compile(r"classes\d*\.dex$")


def kind(name):
    if LIBRARY.match(name):
        return "native libraries"
    if CODE.match(name):
        return "code"
    if name.startswith("res/") or name == "resources.arsc":
        return "resources"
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
    parts, types, written_out = {}, set(), 0
    with zipfile.ZipFile(path) as app:
        for entry in app.infolist():
            part = kind(entry.filename)
            parts[part] = parts.get(part, 0) + entry.compress_size
            library = LIBRARY.match(entry.filename)
            if library:
                types.add(library[1])
            if (library or CODE.match(entry.filename)) and entry.compress_type != zipfile.ZIP_STORED:
                written_out += entry.file_size
    size = path.stat().st_size
    parts["file list, alignment, signature"] = size - sum(parts.values())
    return {"name": path.name, "types": sorted(types), "parts": parts, "file": size,
            "download": packed(path), "installed": size + written_out}


def faults(app, download_limit=DOWNLOAD_LIMIT, installed_limit=INSTALLED_LIMIT):
    out = []
    if len(app["types"]) != 1:
        out.append(f"{app['name']}: expected libraries for one processor type, found {app['types'] or 'none'}")
    for what, limit in (("download", download_limit), ("installed", installed_limit)):
        if app[what] > limit:
            out.append(f"{app['name']}: {what} {app[what]:,} bytes is over the limit of {limit:,}")
    return out


def table(apps):
    mb = lambda size: f"{size / 1e6:.2f}"
    names = list(dict.fromkeys(part for app in apps for part in app["parts"]))
    rows = [["MB", *(app["name"] for app in apps)], ["---", *("---:" for _ in apps)]]
    rows += [[part, *(mb(app["parts"].get(part, 0)) for app in apps)] for part in names]
    rows.append([f"**download** (limit {mb(DOWNLOAD_LIMIT)})", *(mb(app["download"]) for app in apps)])
    rows.append([f"**installed** (limit {mb(INSTALLED_LIMIT)})", *(mb(app["installed"]) for app in apps)])
    return "\n".join(f"| {' | '.join(row)} |" for row in rows)


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("apk", nargs="+", type=Path)
    apps = [measure(path) for path in parser.parse_args(argv).apk]
    print(table(apps))
    found = [fault for app in apps for fault in faults(app)]
    for fault in found:
        print(fault, file=sys.stderr)
    return 1 if found else 0


if __name__ == "__main__":
    sys.exit(main())
