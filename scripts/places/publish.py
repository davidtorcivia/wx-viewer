#!/usr/bin/env python3
"""Publish WX Viewer city packs and regional land sheets to Cloudflare R2 (via wrangler).

Designed so adding or updating a city or region is one command:
  python scripts/places/publish.py                        # sync all cities + regions to R2
  python scripts/places/publish.py --city ny              # sync one city + update cities/catalogue.json
  python scripts/places/publish.py --region rockies       # sync one region + update sheets/catalogue.json
  python scripts/places/publish.py --add-region foo.sheets --bounds ...  # register & publish a region
  python scripts/places/publish.py --deploy               # also run `wrangler deploy` in places-host/
  python scripts/places/publish.py --dry-run              # print plan without touching R2
"""
from __future__ import annotations

import argparse
from concurrent.futures import ThreadPoolExecutor, as_completed
import hashlib
import json
import os
import re
import shutil
import subprocess
import sys
import tempfile
import urllib.error
import urllib.request
from pathlib import Path
from typing import Any

ROOT = Path(__file__).resolve().parents[2]
HOST_DIR = ROOT / "places-host"
CITIES_DIR = ROOT / "app/src/main/assets/cities"
SHEETS_DIR = ROOT / "app/src/main/assets/sheets"
DEFAULT_BUCKET = "wx-places"
DEFAULT_ORIGIN = "https://packs.disinfo.zone"

CITY_KEYS = ("city", "name", "kind", "version", "engine", "format", "bytes", "sha256", "lat", "lon", "km", "quickBytes", "quickSha256", "looksBytes", "looksSha256")
SHEET_KEYS = ("land", "bytes", "sha256", "version", "bounds")


def sha256_file(path: Path) -> tuple[int, str]:
    h = hashlib.sha256()
    size = 0
    with path.open("rb") as f:
        while chunk := f.read(1 << 20):
            size += len(chunk)
            h.update(chunk)
    return size, h.hexdigest()


def hosted_city_key(entry: dict[str, Any], ext: str) -> str:
    return f"cities/{entry['city']}.{entry['version']}.{entry['sha256'][:12]}.{ext}"


def hosted_sheet_key(entry: dict[str, Any]) -> str:
    ver = entry.get("version")
    if ver:
        return f"sheets/{entry['land']}.{ver}.{entry['sha256'][:12]}.sheets"
    return f"sheets/{entry['land']}.{entry['sha256'][:12]}.sheets"


def wrangler_cmd(*args: str) -> list[str]:
    exe = shutil.which("wrangler")
    if exe:
        return [exe, *args]
    npx = shutil.which("npx") or shutil.which("npx.cmd") or "npx"
    return [npx, "--yes", "wrangler", *args]


def run_wrangler(args: list[str], cwd: Path = HOST_DIR) -> subprocess.CompletedProcess[str]:
    env = {**os.environ, "WRANGLER_HIDE_BANNER": "true"}
    return subprocess.run(wrangler_cmd(*args), cwd=cwd, env=env, text=True, capture_output=True)


def remote_exists(origin: str, key: str, expected_size: int) -> bool:
    """Fast HEAD check against the deployed Worker to skip unchanged content-addressed binaries."""
    url = f"{origin.rstrip('/')}/{key}"
    req = urllib.request.Request(url, method="HEAD", headers={"User-Agent": "wx-places-publish/1.0"})
    try:
        with urllib.request.urlopen(req, timeout=8) as resp:
            length = resp.headers.get("Content-Length")
            return resp.status == 200 and length is not None and int(length) == expected_size
    except Exception:
        return False


def r2_put(bucket: str, key: str, local_file: Path, content_type: str, cache_control: str, dry_run: bool) -> str:
    size = local_file.stat().st_size
    if dry_run:
        return f"  [dry-run] PUT r2://{bucket}/{key} ({size:,} B, {content_type})"
    res = run_wrangler([
        "r2", "object", "put", f"{bucket}/{key}",
        "--file", str(local_file),
        "--content-type", content_type,
        "--cache-control", cache_control,
        "--remote",
    ])
    if res.returncode != 0:
        raise RuntimeError(f"wrangler r2 object put failed for {key}:\n{res.stderr or res.stdout}")
    return f"  PUT r2://{bucket}/{key} ({size:,} B)"


def load_city_catalogue(cities_dir: Path = CITIES_DIR) -> dict[str, Any]:
    return json.loads((cities_dir / "catalogue.json").read_text(encoding="utf-8"))


def load_sheet_catalogue(sheets_dir: Path = SHEETS_DIR) -> dict[str, Any]:
    return json.loads((sheets_dir / "catalogue.json").read_text(encoding="utf-8"))


def build_city_entries(cities_dir: Path = CITIES_DIR, include_companions: bool = True) -> tuple[list[dict[str, Any]], list[tuple[str, Path]]]:
    """Validate city packs against catalogue.json and return (hosted_entries, uploads)."""
    cat = load_city_catalogue(cities_dir)
    hosted_entries: list[dict[str, Any]] = []
    uploads: list[tuple[str, Path]] = []
    for raw in cat["cities"]:
        city = raw["city"]
        pack = cities_dir / f"{city}.pack"
        if not pack.is_file():
            raise FileNotFoundError(f"Missing city pack: {pack}")
        size, digest = sha256_file(pack)
        if size != raw["bytes"] or digest != raw["sha256"]:
            raise ValueError(f"{pack.name} does not match catalogue.json (got {size} B / {digest[:12]}, expected {raw['bytes']} B / {raw['sha256'][:12]})")
        entry = dict(raw)
        uploads.append((hosted_city_key(entry, "pack"), pack))
        if include_companions and entry.get("kind") == "kit":
            for ext, size_key, sha_key in (("quick", "quickBytes", "quickSha256"), ("looks", "looksBytes", "looksSha256")):
                companion = cities_dir / f"{city}.{ext}"
                if companion.is_file():
                    c_size, c_sha = sha256_file(companion)
                    entry[size_key] = c_size
                    entry[sha_key] = c_sha
                    uploads.append((hosted_city_key(entry, ext), companion))
        hosted_entries.append({k: entry[k] for k in CITY_KEYS if k in entry})
    return hosted_entries, uploads


def build_sheet_entries(sheets_dir: Path = SHEETS_DIR) -> tuple[list[dict[str, Any]], list[tuple[str, Path]]]:
    """Validate regional land sheets against catalogue.json and return (hosted_entries, uploads)."""
    cat = load_sheet_catalogue(sheets_dir)
    hosted_entries: list[dict[str, Any]] = []
    uploads: list[tuple[str, Path]] = []
    for raw in cat["sheets"]:
        land = raw["land"]
        sheet = sheets_dir / f"{land}.sheets"
        if not sheet.is_file():
            raise FileNotFoundError(f"Missing regional sheet: {sheet}")
        size, digest = sha256_file(sheet)
        if size != raw["bytes"] or digest != raw["sha256"]:
            raise ValueError(f"{sheet.name} does not match catalogue.json (got {size} B / {digest[:12]}, expected {raw['bytes']} B / {raw['sha256'][:12]})")
        entry = dict(raw)
        uploads.append((hosted_sheet_key(entry), sheet))
        hosted_entries.append({k: entry[k] for k in SHEET_KEYS if k in entry})
    return hosted_entries, uploads


def format_city_catalogue(entries: list[dict[str, Any]]) -> str:
    lines = ["  " + json.dumps(e, separators=(", ", ": ")) for e in sorted(entries, key=lambda x: x["city"])]
    return '{"format": 1, "cities": [\n' + ",\n".join(lines) + "\n]}\n"


def format_sheet_catalogue(entries: list[dict[str, Any]]) -> str:
    lines = ["  " + json.dumps(e, separators=(", ", ": ")) for e in sorted(entries, key=lambda x: x["land"])]
    return '{"format": 2, "sheets": [\n' + ",\n".join(lines) + "\n]}\n"


def format_manifest(origin: str, cities: list[dict[str, Any]], sheets: list[dict[str, Any]]) -> str:
    manifest = {
        "format": 1,
        "origin": origin.rstrip("/"),
        "citiesCatalogue": f"{origin.rstrip('/')}/cities/catalogue.json",
        "sheetsCatalogue": f"{origin.rstrip('/')}/sheets/catalogue.json",
        "cities": [
            {
                **c,
                "url": f"{origin.rstrip('/')}/{hosted_city_key(c, 'pack')}",
                **({"quickUrl": f"{origin.rstrip('/')}/{hosted_city_key(c, 'quick')}"} if "quickSha256" in c else {}),
                **({"looksUrl": f"{origin.rstrip('/')}/{hosted_city_key(c, 'looks')}"} if "looksSha256" in c else {}),
            }
            for c in sorted(cities, key=lambda x: x["city"])
        ],
        "sheets": [
            {
                **s,
                "url": f"{origin.rstrip('/')}/{hosted_sheet_key(s)}",
            }
            for s in sorted(sheets, key=lambda x: x["land"])
        ],
    }
    return json.dumps(manifest, indent=2) + "\n"


def register_region(sheet_path: Path, bounds: list[float] | None, sheets_dir: Path = SHEETS_DIR) -> str:
    """Copy a new/updated .sheets file into assets/sheets/ and update its catalogue.json."""
    if not sheet_path.is_file() or sheet_path.suffix != ".sheets":
        raise ValueError(f"Expected an existing .sheets file, got: {sheet_path}")
    land = sheet_path.stem
    if not re.fullmatch(r"[a-z]{1,24}", land):
        raise ValueError(f"Region name must be 1-24 lowercase letters: {land}")
    size, digest = sha256_file(sheet_path)
    dest = sheets_dir / f"{land}.sheets"
    if sheet_path.resolve() != dest.resolve():
        shutil.copy2(sheet_path, dest)
    cat = load_sheet_catalogue(sheets_dir)
    by_land = {e["land"]: dict(e) for e in cat["sheets"]}
    entry: dict[str, Any] = {"land": land, "bytes": size, "sha256": digest}
    if bounds is not None:
        if len(bounds) != 4 or not (-90 <= bounds[0] < bounds[2] <= 90 and -180 <= bounds[1] < bounds[3] <= 180):
            raise ValueError("--bounds expects S W N E (degrees, e.g. 54 -170 72 -130)")
        entry["bounds"] = bounds
    elif land in by_land and "bounds" in by_land[land]:
        entry["bounds"] = by_land[land]["bounds"]
    by_land[land] = entry
    (sheets_dir / "catalogue.json").write_text(format_sheet_catalogue(list(by_land.values())), encoding="utf-8")
    print(f"Registered region '{land}' ({size:,} B, sha256={digest[:12]}) in {sheets_dir / 'catalogue.json'}")
    return land


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Publish WX Viewer city packs and region sheets to Cloudflare R2.")
    parser.add_argument("--bucket", default=DEFAULT_BUCKET, help=f"R2 bucket name (default: {DEFAULT_BUCKET})")
    parser.add_argument("--origin", default=DEFAULT_ORIGIN, help=f"Public HTTPS origin (default: {DEFAULT_ORIGIN})")
    parser.add_argument("--city", action="append", default=[], help="Publish only these city ID(s) (repeatable)")
    parser.add_argument("--region", action="append", default=[], help="Publish only these region name(s) (repeatable)")
    parser.add_argument("--add-region", type=Path, help="Register a new/updated <region>.sheets file locally before publishing")
    parser.add_argument("--bounds", type=float, nargs=4, metavar=("SOUTH", "WEST", "NORTH", "EAST"), help="Optional dynamic geographic bbox for --add-region")
    parser.add_argument("--skip-companions", action="store_true", help="Upload only .pack files (omit .quick and .looks companions)")
    parser.add_argument("--force", action="store_true", help="Re-upload immutable binaries even if already present at --origin")
    parser.add_argument("--concurrency", type=int, default=6, help="Parallel R2 uploads (default: 6)")
    parser.add_argument("--deploy", action="store_true", help="Also deploy the Cloudflare Worker (places-host/)")
    parser.add_argument("--dry-run", action="store_true", help="Show planned uploads without modifying Cloudflare")
    args = parser.parse_args(argv)

    if args.add_region:
        land = register_region(args.add_region, args.bounds)
        if not args.region:
            args.region.append(land)

    city_entries, city_uploads = build_city_entries(include_companions=not args.skip_companions)
    sheet_entries, sheet_uploads = build_sheet_entries()

    # Filter binary uploads if targeted, while always publishing complete consistent catalogues
    filter_cities = set(args.city)
    filter_regions = set(args.region)
    only_some = bool(filter_cities or filter_regions)

    selected_uploads: list[tuple[str, Path]] = []
    if not only_some or filter_cities:
        for key, path in city_uploads:
            city_id = key.split("/", 1)[1].split(".", 1)[0]
            if not filter_cities or city_id in filter_cities:
                selected_uploads.append((key, path))
    if not only_some or filter_regions:
        for key, path in sheet_uploads:
            land_id = key.split("/", 1)[1].split(".", 1)[0]
            if not filter_regions or land_id in filter_regions:
                selected_uploads.append((key, path))

    immutable = "public, max-age=31536000, immutable"
    short_cache = "public, max-age=300, stale-while-revalidate=3600"

    to_upload = selected_uploads
    if not args.force and not args.dry_run and selected_uploads:
        with ThreadPoolExecutor(max_workers=max(1, args.concurrency)) as pool:
            checks = {pool.submit(remote_exists, args.origin, key, path.stat().st_size): (key, path) for key, path in selected_uploads}
            pending = []
            skipped = 0
            for fut in as_completed(checks):
                item = checks[fut]
                if fut.result():
                    skipped += 1
                else:
                    pending.append(item)
            if skipped:
                print(f"Skipped {skipped} already-hosted immutable object(s) (use --force to re-upload)")
            to_upload = sorted(pending, key=lambda x: x[0])

    total_bytes = sum(p.stat().st_size for _, p in to_upload)
    print(f"Uploading {len(to_upload)} binary object(s) ({total_bytes / 1e6:.2f} MB) + catalogues to r2://{args.bucket}", flush=True)

    if to_upload:
        with ThreadPoolExecutor(max_workers=max(1, args.concurrency)) as pool:
            futs = [pool.submit(r2_put, args.bucket, key, path, "application/octet-stream", immutable, args.dry_run) for key, path in to_upload]
            for fut in as_completed(futs):
                print(fut.result(), flush=True)

    with tempfile.TemporaryDirectory() as tmp:
        tmp_dir = Path(tmp)
        cities_cat = tmp_dir / "cities-catalogue.json"
        sheets_cat = tmp_dir / "sheets-catalogue.json"
        manifest = tmp_dir / "manifest.json"
        cities_cat.write_text(format_city_catalogue(city_entries), encoding="utf-8")
        sheets_cat.write_text(format_sheet_catalogue(sheet_entries), encoding="utf-8")
        manifest.write_text(format_manifest(args.origin, city_entries, sheet_entries), encoding="utf-8")

        if not only_some or filter_cities:
            print(r2_put(args.bucket, "cities/catalogue.json", cities_cat, "application/json; charset=utf-8", short_cache, args.dry_run), flush=True)
        if not only_some or filter_regions:
            print(r2_put(args.bucket, "sheets/catalogue.json", sheets_cat, "application/json; charset=utf-8", short_cache, args.dry_run), flush=True)
        print(r2_put(args.bucket, "manifest.json", manifest, "application/json; charset=utf-8", short_cache, args.dry_run), flush=True)

    if args.deploy:
        if args.dry_run:
            print("  [dry-run] wrangler deploy (places-host/)")
        else:
            print("Deploying Cloudflare Worker (places-host/)...", flush=True)
            res = run_wrangler(["deploy"], cwd=HOST_DIR)
            if res.returncode != 0:
                raise RuntimeError(f"wrangler deploy failed:\n{res.stderr or res.stdout}")
            print(res.stdout.strip())

    print("Done.")
    return 0


if __name__ == "__main__":
    try:
        sys.exit(main())
    except Exception as exc:
        print(f"Error: {exc}", file=sys.stderr)
        sys.exit(1)
