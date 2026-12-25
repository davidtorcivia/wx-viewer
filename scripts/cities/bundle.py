#!/usr/bin/env python3
"""Puts finished packs of the kit into the app and writes what they are into its catalogue.

    python3 scripts/cities/bundle.py <folder with <city>.pack and index.json> [--host <empty folder>]

The kit's index.json tells which cities there are; the catalogue keeps where each one lies ("lat", "lon", "km"), which only
a person can decide: a new city without it serves no place, and this says so. With --host the same packs are also written
under the names they have on a host, with the catalogue beside them. Nothing is sent anywhere.
"""
import argparse
import hashlib
import json
import sys
from pathlib import Path

ASSETS = Path(__file__).resolve().parents[2] / "app/src/main/assets/cities"
CITY_LIMIT, ALL_LIMIT = 1_000_000, 5_000_000  # docs/scene-packs.md


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("packs", type=Path)
    parser.add_argument("--host", type=Path)
    parser.add_argument("--assets", type=Path, default=ASSETS, help=argparse.SUPPRESS)
    args = parser.parse_args(argv)
    catalogue = args.assets / "catalogue.json"
    before = {c["city"]: c for c in json.loads(catalogue.read_text())["cities"]} if catalogue.exists() else {}
    lines, files = [], []
    for told in json.loads((args.packs / "index.json").read_text())["cities"]:
        city, data = told["city"], (args.packs / f"{told['city']}.pack").read_bytes()
        sha = hashlib.sha256(data).hexdigest()
        if sha != told["sha256"] or len(data) != told["bytes"]:
            sys.exit(f"{city}.pack is not the one in index.json")
        if len(data) > CITY_LIMIT:
            sys.exit(f"{city}.pack is {len(data):,} bytes, over the limit of {CITY_LIMIT:,}")
        old = before.get(city, {})
        if old and old["sha256"] != sha and told["version"] <= old["version"]:
            sys.exit(f"{city}: another pack needs a higher version than {old['version']}")
        # Which press a pack is made for: the app chooses the page by it before it opens one.
        kind = told.get("kind") or old.get("kind") or sys.exit(f"{city}: index.json does not say its kind")
        entry = {key: (told | {"kind": kind})[key] for key in ("city", "name", "kind", "version", "engine", "format", "bytes", "sha256")}
        entry.update({key: old[key] for key in ("lat", "lon", "km") if key in old})
        if "km" not in entry:
            print(f"{city} serves no place: give it lat, lon and km in {catalogue.name}, unless it is the river")
        lines.append("  " + json.dumps(entry))
        files.append((f"{city}.pack", f"{city}.{told['version']}.{sha[:12]}.pack", data))
    total = sum(len(data) for _, _, data in files)
    if total > ALL_LIMIT:
        sys.exit(f"All packs together are {total:,} bytes, over the limit of {ALL_LIMIT:,}")
    text = '{"format": 1, "cities": [\n' + ",\n".join(lines) + "\n]}\n"
    for folder, name in ((args.assets, 0), (args.host, 1)):
        if folder is None:
            continue
        folder.mkdir(parents=True, exist_ok=True)
        for file in files:
            (folder / file[name]).write_bytes(file[2])
        (folder / "catalogue.json").write_text(text)
    print(f"{len(files)} packs, {total:,} bytes")


if __name__ == "__main__":
    main()
