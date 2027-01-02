#!/usr/bin/env python3
"""Publish WX Viewer city packs, regional land sheets and the dresses of some days to Cloudflare R2 (via wrangler).

Designed so adding or updating a city or region is one command:
  python scripts/places/publish.py                        # sync all cities + regions to R2
  python scripts/places/publish.py --city ny              # sync one city + update cities/catalogue.json
  python scripts/places/publish.py --region rockies       # sync one region + update sheets/catalogue.json
  python scripts/places/publish.py --dress ny-halloween   # sync one dress + update dresses/dresses.json
  python scripts/places/publish.py --add-region foo.sheets   # register & publish a region
  python scripts/places/publish.py --deploy               # also run `wrangler deploy` in places-host/
  python scripts/places/publish.py --dry-run              # print the plan; writes nothing, neither on the host nor here
  python scripts/places/publish.py --verify               # only read: is everything there that the lists name?

A city or region takes its dresses with it. The lists always name every city, region and dress of the repository. So before one goes up, every file in it is either uploaded in the same
run or asked for at the host; if one is missing, nothing is uploaded and the command that helps is printed. A list that nobody asked for goes up as well if the host's is another than the one here.
"""
from __future__ import annotations

import argparse
from concurrent.futures import ThreadPoolExecutor, as_completed
import hashlib
import json
import os
import re
import shlex
import shutil
import subprocess
import sys
import tempfile
import urllib.error
import urllib.request
from pathlib import Path
from typing import Any

sys.path.insert(0, str(Path(__file__).resolve().parent))
from places import LAND_LIMIT, LANDS_LIMIT, Stop, dress_list  # noqa: E402

ROOT = Path(__file__).resolve().parents[2]
HOST_DIR = ROOT / "places-host"
CITIES_DIR = ROOT / "app/src/main/assets/cities"
SHEETS_DIR = ROOT / "app/src/main/assets/sheets"
SETTING_CHOICE = ROOT / "app/src/main/java/zone/disinfo/wx/sheet/SettingChoice.kt"
DEFAULT_BUCKET = "wx-places"
DEFAULT_ORIGIN = "https://packs.disinfo.zone"

JSON_TYPE = "application/json; charset=utf-8"
SHORT_CACHE = "public, max-age=300, stale-while-revalidate=3600"
# The first apps that fetched regions held the host's list to what one app may have built in.
FIRST_APPS_LIMIT = 32_000_000

CITY_KEYS = ("city", "name", "kind", "version", "engine", "format", "bytes", "sha256", "lat", "lon", "km", "quickBytes", "quickSha256", "looksBytes", "looksSha256")
SHEET_KEYS = ("land", "bytes", "sha256", "version", "bounds")


class Silent(Exception):
    """The host did not say whether it has a file."""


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
    # As SheetEntry.hosted in the app: the first version has no number in its name.
    ver = entry.get("version", 1)
    if ver > 1:
        return f"sheets/{entry['land']}.{ver}.{entry['sha256'][:12]}.sheets"
    return f"sheets/{entry['land']}.{entry['sha256'][:12]}.sheets"


def dress_name(entry: dict[str, Any]) -> str:
    return f"{entry['place']}-{entry['day']}"


def hosted_dress_key(entry: dict[str, Any]) -> str:
    # As DressEntry.stored in the app.
    return f"dresses/{dress_name(entry)}.{entry['version']}.{entry['sha256'][:12]}.dress"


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
    """Fast HEAD check against the deployed Worker, whether it has this file in this size. Raises Silent if it does not say."""
    try:
        with ask(origin, key, "HEAD") as resp:
            length = resp.headers.get("Content-Length")
            return resp.status == 200 and length is not None and int(length) == expected_size
    except urllib.error.HTTPError as e:
        if e.code == 404:
            return False
        raise Silent(f"{key}: {e}") from e
    except (OSError, ValueError) as e:
        raise Silent(f"{key}: {e}") from e


def remote_text(origin: str, key: str) -> str | None:
    """A list as the host gives it to phones; None if it has none."""
    try:
        with ask(origin, key, "GET") as resp:
            return resp.read(1 << 20).decode("utf-8")
    except urllib.error.HTTPError as e:
        if e.code == 404:
            return None
        raise Stop(f"The host does not answer. {key}: {e}") from e
    except (OSError, ValueError) as e:
        raise Stop(f"The host does not answer. {key}: {e}") from e


def ask(origin: str, key: str, method: str) -> Any:
    request = urllib.request.Request(f"{origin.rstrip('/')}/{key}", method=method, headers={"User-Agent": "wx-places-publish/1.0"})
    return urllib.request.urlopen(request, timeout=8)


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
                if not companion.is_file():
                    raise Stop(f"{city}.{ext} is missing: every phone would wait for its first picture, and nobody would hear of it. scripts/places/add makes it; --skip-companions goes without")
                c_size, c_sha = sha256_file(companion)
                entry[size_key] = c_size
                entry[sha_key] = c_sha
                uploads.append((hosted_city_key(entry, ext), companion))
        hosted_entries.append({k: entry[k] for k in CITY_KEYS if k in entry})
    return hosted_entries, uploads


def build_sheet_entries(sheets_dir: Path = SHEETS_DIR, added: dict[str, Any] | None = None, added_path: Path | None = None) -> tuple[list[dict[str, Any]], list[tuple[str, Path]]]:
    """Validate regional land sheets against catalogue.json and return (hosted_entries, uploads). [added] is counted as if it stood in the list already."""
    lines = {e["land"]: e for e in load_sheet_catalogue(sheets_dir)["sheets"]}
    if added:
        lines[added["land"]] = added
    hosted_entries: list[dict[str, Any]] = []
    uploads: list[tuple[str, Path]] = []
    for land, raw in lines.items():
        sheet = added_path if added and added_path and land == added["land"] else sheets_dir / f"{land}.sheets"
        if not sheet.is_file():
            raise FileNotFoundError(f"Missing regional sheet: {sheet}")
        size, digest = sha256_file(sheet)
        if size != raw["bytes"] or digest != raw["sha256"]:
            raise ValueError(f"{sheet.name} does not match catalogue.json (got {size} B / {digest[:12]}, expected {raw['bytes']} B / {raw['sha256'][:12]})")
        entry = dict(raw)
        uploads.append((hosted_sheet_key(entry), sheet))
        hosted_entries.append({k: entry[k] for k in SHEET_KEYS if k in entry})
    return hosted_entries, uploads


def dress_serial(text: str | None) -> int | None:
    """The number of a list of dresses; None if it has none that a phone would read."""
    try:
        serial = json.loads(text or "")["serial"]
    except (ValueError, KeyError, TypeError):
        return None
    return serial if type(serial) is int else None


def must_be_believed(there: str | None, ours: str) -> None:
    """Stops if phones would not take the list of dresses [ours] in the place of the one that is [there]. They go by its number: a list with a lower one would be taken for older, and one with the same for the same."""
    serial, mine = dress_serial(there), dress_serial(ours)
    if serial is not None and mine < serial:
        raise Stop(f"Nothing was uploaded. The list of dresses on the host has the number {serial} and that of the repository only {mine}: this repository is behind, and phones would not believe it. Bring it up to date first")
    if serial == mine and json.loads(there) != json.loads(ours):
        raise Stop(f"Nothing was uploaded. The list of dresses on the host has the number {serial} too, and names others. Write {serial + 1} behind \"serial\" in app/src/main/assets/dresses/dresses.json, or phones would not take the new one")


def must_not_be_older(there: str | None, ours: str) -> None:
    """Stops if the host's list of cities has a newer pack of one of them than [ours]. A list with other lines goes up unasked, so one from a checkout that is behind would take every phone back."""
    def versions(text: str | None) -> dict[str, int]:
        try:
            return {e["city"]: e["version"] for e in json.loads(text or "")["cities"] if type(e["version"]) is int}
        except (ValueError, KeyError, TypeError):
            return {}

    mine = versions(ours)
    if newer := sorted(f"{city} {version} (here {mine[city]})" for city, version in versions(there).items() if version > mine.get(city, version)):
        raise Stop(f"Nothing was uploaded. The host has newer packs than this repository: {', '.join(newer)}. It is behind, bring it up to date first")


def differs(what: str, there: str | None, ours: str, skip_companions: bool = False) -> bool:
    """Whether the list on the host tells anything else than [ours]. None, or one that nobody can read, does. That the cities go up without their companions in this run is no difference."""
    def told(text: str | None) -> Any:
        whole = json.loads(text or "")
        lines = [{k: v for k, v in e.items() if not (skip_companions and k.startswith(("quick", "looks")))} for e in whole[what]]
        return {**whole, what: sorted(lines, key=lambda e: json.dumps(e, sort_keys=True))}

    try:
        return told(there) != told(ours)
    except (ValueError, KeyError, TypeError, AttributeError):
        return True


def build_dress_entries(dresses_dir: Path, cities: list[dict[str, Any]], sheets: list[dict[str, Any]]) -> tuple[list[dict[str, Any]], list[tuple[str, Path]]] | None:
    """The same for the dresses, which must lie over the packs that go with them. None where there is no list of them."""
    if not (dresses_dir / "dresses.json").is_file():
        return None
    packs = {("city", c["city"]): c["sha256"] for c in cities} | {("land", s["land"]): s["sha256"] for s in sheets}
    entries = json.loads((dresses_dir / "dresses.json").read_text(encoding="utf-8"))["dresses"]
    uploads: list[tuple[str, Path]] = []
    for entry in entries:
        file = dresses_dir / f"{dress_name(entry)}.dress"
        if not file.is_file():
            raise FileNotFoundError(f"Missing dress: {file}")
        size, digest = sha256_file(file)
        if size != entry["bytes"] or digest != entry["sha256"]:
            raise ValueError(f"{file.name} does not match dresses.json (got {size} B / {digest[:12]}, expected {entry['bytes']} B / {entry['sha256'][:12]})")
        if packs.get((entry["kind"], entry["place"])) != entry["over"]:
            raise Stop(f"{file.name} is cut for another pack of {entry['place']} than the one that is published: nobody would be shown it. Build it anew, or take it out: scripts/places/remove {dress_name(entry)}")
        uploads.append((hosted_dress_key(entry), file))
    return entries, uploads


def format_city_catalogue(entries: list[dict[str, Any]]) -> str:
    lines = ["  " + json.dumps(e, separators=(", ", ": ")) for e in sorted(entries, key=lambda x: x["city"])]
    return '{"format": 1, "cities": [\n' + ",\n".join(lines) + "\n]}\n"


def format_sheet_catalogue(entries: list[dict[str, Any]]) -> str:
    lines = ["  " + json.dumps(e, separators=(", ", ": ")) for e in sorted(entries, key=lambda x: x["land"])]
    return '{"format": 2, "sheets": [\n' + ",\n".join(lines) + "\n]}\n"


def format_manifest(origin: str, cities: list[dict[str, Any]], sheets: list[dict[str, Any]], dresses: list[dict[str, Any]] | None = None) -> str:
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
    if dresses is not None:
        manifest["dressesCatalogue"] = f"{origin.rstrip('/')}/dresses/dresses.json"
        manifest["dresses"] = [{**d, "url": f"{origin.rstrip('/')}/{hosted_dress_key(d)}"} for d in sorted(dresses, key=dress_name)]
    return json.dumps(manifest, indent=2) + "\n"


def known_lands(setting_choice: Path = SETTING_CHOICE) -> set[str]:
    """The regions whose places the app knows by its own table. A box from the host has no say about them."""
    names = setting_choice.read_text(encoding="utf-8").split("enum class Setting", 1)[1].split("}", 1)[0]
    return set(re.findall(r'\w+\("([a-z]{1,24})"\)', names))


def region_line(sheet_path: Path, bounds: list[float] | None, sheets_dir: Path = SHEETS_DIR) -> dict[str, Any]:
    """The line of the list for a new or updated .sheets file. Writes nothing."""
    if not sheet_path.is_file() or sheet_path.suffix != ".sheets":
        raise Stop(f"Expected an existing .sheets file, got: {sheet_path}")
    land = sheet_path.stem
    if not re.fullmatch(r"[a-z]{1,24}", land):
        raise Stop(f"Region name must be 1-24 lowercase letters: {land}")
    size, digest = sha256_file(sheet_path)
    lands = {e["land"]: e for e in load_sheet_catalogue(sheets_dir)["sheets"]}
    if size > LAND_LIMIT:
        raise Stop(f"{land} is {size:,} bytes, over the limit of {LAND_LIMIT:,}: every phone would refuse the whole list for it")
    total = size + sum(e["bytes"] for name, e in lands.items() if name != land)
    if total > LANDS_LIMIT:
        raise Stop(f"all regions together would be {total:,} bytes, over the limit of {LANDS_LIMIT:,}")
    entry = {k: v for k, v in lands.get(land, {}).items() if k in SHEET_KEYS} | {"land": land, "bytes": size, "sha256": digest}
    if bounds is not None:
        if len(bounds) != 4 or not (-90 <= bounds[0] < bounds[2] <= 90 and -180 <= bounds[1] < bounds[3] <= 180):
            raise Stop("--bounds expects S W N E (degrees, e.g. 54 -170 72 -130)")
        if land in known_lands():
            raise Stop(f"SettingChoice.kt says which places {land} has, and a box is too coarse for it: leave --bounds out")
        entry["bounds"] = bounds
    return {k: entry[k] for k in SHEET_KEYS if k in entry}


def register_region(sheet_path: Path, bounds: list[float] | None, sheets_dir: Path = SHEETS_DIR) -> str:
    """Copy a new/updated .sheets file into assets/sheets/ and update its catalogue.json."""
    entry = region_line(sheet_path, bounds, sheets_dir)
    land = entry["land"]
    dest = sheets_dir / f"{land}.sheets"
    if sheet_path.resolve() != dest.resolve():
        shutil.copy2(sheet_path, dest)
    by_land = {e["land"]: dict(e) for e in load_sheet_catalogue(sheets_dir)["sheets"]} | {land: entry}
    (sheets_dir / "catalogue.json").write_text(format_sheet_catalogue(list(by_land.values())), encoding="utf-8")
    print(f"Registered region '{land}' ({entry['bytes']:,} B, sha256={entry['sha256'][:12]}) in {sheets_dir / 'catalogue.json'}")
    return land


def name_of(key: str) -> str:
    """The city, region or dress that a file on the host belongs to."""
    return key.split("/", 1)[1].split(".", 1)[0]


def hosted(origin: str, sizes: dict[str, int], concurrency: int) -> tuple[set[str], str | None]:
    """Which of these files lie on the host in their right size; and what went wrong if it did not answer for all of them."""
    there: set[str] = set()
    silent = None
    with ThreadPoolExecutor(max_workers=max(1, concurrency)) as pool:
        checks = {pool.submit(remote_exists, origin, key, size): key for key, size in sizes.items()}
        for fut in as_completed(checks):
            try:
                if fut.result():
                    there.add(checks[fut])
            except Silent as e:
                silent = str(e)
    return there, silent


def helping_command(args: argparse.Namespace, missing: list[str]) -> str:
    """The same call once more, with what it lacked."""
    words = ["scripts/places/publish"]
    for flag, value, usual in (("--bucket", args.bucket, DEFAULT_BUCKET), ("--origin", args.origin, DEFAULT_ORIGIN)):
        if value != usual:
            words += [flag, value]
    regions = list(args.region)
    if args.add_region:
        words += ["--add-region", str(args.add_region)]
        words += ["--bounds", *(repr(v).removesuffix(".0") for v in args.bounds)] if args.bounds else []
        regions = [land for land in regions if land != args.add_region.stem]
    for flag, folder, asked in (("--city", "cities/", args.city), ("--region", "sheets/", regions), ("--dress", "dresses/", args.dress)):
        for name in dict.fromkeys(asked + sorted(name_of(key) for key in missing if key.startswith(folder))):
            words += [flag, name]
    words += [flag for flag, on in (("--skip-companions", args.skip_companions), ("--force", args.force), ("--deploy", args.deploy)) if on]
    return shlex.join(words)


def put_text(bucket: str, key: str, text: str, dry_run: bool) -> str:
    """A list, which is not a file here. A dry run does not make one either."""
    if dry_run:
        return f"  [dry-run] PUT r2://{bucket}/{key} ({len(text.encode()):,} B, {JSON_TYPE})"
    with tempfile.TemporaryDirectory() as tmp:
        file = Path(tmp) / key.replace("/", "-")
        file.write_text(text, encoding="utf-8")
        return r2_put(bucket, key, file, JSON_TYPE, SHORT_CACHE, dry_run)


def named_files(what: str, entries: list[dict[str, Any]]) -> dict[str, int]:
    """Every file that a list of cities, sheets or dresses names, with its size."""
    if what == "dresses":
        return {hosted_dress_key(e): e["bytes"] for e in entries}
    if what == "sheets":
        return {hosted_sheet_key(e): e["bytes"] for e in entries}
    return {hosted_city_key(e, ext): e[size] for e in entries for ext, size in (("pack", "bytes"), ("quick", "quickBytes"), ("looks", "looksBytes")) if size in e}


def verify(origin: str, cities: list[dict[str, Any]], sheets: list[dict[str, Any]], dresses: list[dict[str, Any]] | None, concurrency: int, dresses_text: str | None = None) -> int:
    """Holds the host against its own lists and against the repository. Only reads."""
    wrong: list[str] = []
    wanted: dict[str, tuple[int, str]] = {}
    lists = [("cities", "catalogue.json", lambda e: e["city"], cities), ("sheets", "catalogue.json", lambda e: e["land"], sheets)]
    if dresses is not None:
        lists.append(("dresses", "dresses.json", dress_name, dresses))
    for what, file_name, name, ours in lists:
        for key, size in named_files(what, ours).items():
            wanted[key] = size, "not published yet"
        key = f"{what}/{file_name}"
        text = remote_text(origin, key)
        if text is None:
            wrong.append(f"{key} is not on the host")
            continue
        try:
            told = {name(e): e for e in json.loads(text)[what]}
            files = named_files(what, list(told.values()))
        except (ValueError, KeyError, TypeError):
            wrong.append(f"{key} on the host is no list")
            continue
        for file, size in files.items():
            wanted[file] = size, "the host's own list names it, so phones ask for it in vain"
        here = {name(e): e for e in ours}
        for one in sorted(here.keys() | told.keys()):
            if one not in told:
                wrong.append(f"{key} on the host does not name {one}")
            elif one not in here:
                wrong.append(f"{key} on the host names {one}, which is not in the repository")
            elif here[one] != told[one]:
                wrong.append(f"{key} on the host has another {one} than the repository")
    if dresses is not None and (told := dress_serial(remote_text(origin, "dresses/dresses.json"))) != (mine := dress_serial(dresses_text)):
        wrong.append(f"dresses/dresses.json on the host has the number {told}, that of the repository {mine}")
    if remote_text(origin, "manifest.json") != format_manifest(origin, cities, sheets, dresses):
        wrong.append("manifest.json on the host is another than the repository's")
    there, silent = hosted(origin, {key: size for key, (size, _) in wanted.items()}, concurrency)
    if silent:
        raise Stop(f"The host does not answer for every file, so nothing can be said: {silent}")
    wrong += [f"{key} is missing or of another size: {why}" for key, (_, why) in sorted(wanted.items()) if key not in there]
    for line in wrong:
        print(f"  - {line}")
    if wrong:
        print("Lists may be five minutes old on their way: if something was published just now, ask again. Otherwise: scripts/places/publish")
        return 1
    print(f"{len(wanted)} files and {'three' if dresses is None else 'four'} lists at {origin} are those of the repository.")
    return 0


def main(argv: list[str] | None = None, cities_dir: Path = CITIES_DIR, sheets_dir: Path = SHEETS_DIR, dresses_dir: Path | None = None) -> int:
    try:
        return publish(argv, cities_dir, sheets_dir, dresses_dir or sheets_dir.parent / "dresses")
    except Stop as e:
        print(e, file=sys.stderr)
        return 1


def publish(argv: list[str] | None, cities_dir: Path, sheets_dir: Path, dresses_dir: Path) -> int:
    parser = argparse.ArgumentParser(prog="scripts/places/publish", description="Publish WX Viewer city packs, region sheets and dresses to Cloudflare R2.")
    parser.add_argument("--bucket", default=DEFAULT_BUCKET, help=f"R2 bucket name (default: {DEFAULT_BUCKET})")
    parser.add_argument("--origin", default=DEFAULT_ORIGIN, help=f"Public HTTPS origin (default: {DEFAULT_ORIGIN})")
    parser.add_argument("--city", action="append", default=[], help="Publish only these city ID(s) (repeatable)")
    parser.add_argument("--region", action="append", default=[], help="Publish only these region name(s) (repeatable)")
    parser.add_argument("--dress", action="append", default=[], help="Publish only these dress(es), <place>-<day> (repeatable). Those of a named city or region go with it")
    parser.add_argument("--add-region", type=Path, help="Register a new/updated <region>.sheets file locally before publishing")
    parser.add_argument("--bounds", type=float, nargs=4, metavar=("SOUTH", "WEST", "NORTH", "EAST"), help="Geographic bbox for --add-region, only for a region that SettingChoice.kt does not know")
    parser.add_argument("--skip-companions", action="store_true", help="Upload only .pack files (omit .quick and .looks companions)")
    parser.add_argument("--force", action="store_true", help="Re-upload immutable binaries even if already present at --origin")
    parser.add_argument("--concurrency", type=int, default=6, help="Parallel R2 uploads (default: 6)")
    parser.add_argument("--deploy", action="store_true", help="Also deploy the Cloudflare Worker (places-host/)")
    parser.add_argument("--dry-run", action="store_true", help="Ask the host what it has and show what would be uploaded. Writes nothing, neither there nor here")
    parser.add_argument("--verify", action="store_true", help="Only read: does the host have every file that its lists and the repository name?")
    args = parser.parse_args(argv)
    if args.bounds and not args.add_region:
        parser.error("--bounds belongs to --add-region")
    if args.verify:
        if args.city or args.region or args.dress or args.add_region or args.skip_companions or args.force or args.deploy or args.dry_run:
            parser.error("--verify looks at everything and changes nothing: it goes with --origin and --concurrency only")
        cities, sheets = build_city_entries(cities_dir)[0], build_sheet_entries(sheets_dir)[0]
        worn = build_dress_entries(dresses_dir, cities, sheets)
        return verify(args.origin, cities, sheets, worn[0] if worn else None, args.concurrency, (dresses_dir / "dresses.json").read_text(encoding="utf-8") if worn else None)

    added = None
    if args.add_region:
        added = region_line(args.add_region, args.bounds, sheets_dir)
        if added["land"] not in args.region:
            args.region.append(added["land"])
    city_entries, city_uploads = build_city_entries(cities_dir, include_companions=not args.skip_companions)
    sheet_entries, sheet_uploads = build_sheet_entries(sheets_dir, added, args.add_region)
    worn = build_dress_entries(dresses_dir, city_entries, sheet_entries)
    dress_entries, dress_uploads = worn or (None, [])
    dresses_text = None if worn is None else dress_list(dress_entries, dress_serial((dresses_dir / "dresses.json").read_text(encoding="utf-8")))
    of_place = {dress_name(d): d["place"] in (args.city if d["kind"] == "city" else args.region) for d in dress_entries or []}
    for what, asked, there in (("city", args.city, {e["city"] for e in city_entries}), ("region", args.region, {e["land"] for e in sheet_entries}), ("dress", args.dress, set(of_place))):
        if unknown := [name for name in asked if name not in there]:
            raise Stop(f"There is no {what} {', '.join(unknown)}. There are: {', '.join(sorted(there))}")

    # Without a name everything goes up. With one, the lists still name everything, so the rest must be on the host already.
    only_some = bool(args.city or args.region or args.dress)

    def is_asked(key: str) -> bool:
        name = name_of(key)
        if key.startswith("dresses/"):
            return name in args.dress or of_place[name]
        return name in (args.city if key.startswith("cities/") else args.region)

    files = dict(city_uploads + sheet_uploads + dress_uploads)
    selected = {key: path for key, path in files.items() if not only_some or is_asked(key)}
    there, silent = hosted(args.origin, {key: path.stat().st_size for key, path in files.items() if key not in selected or not args.force}, args.concurrency)
    missing = sorted(key for key in files if key not in selected and key not in there)
    if missing:
        lines = "\n".join(f"  - {key}" for key in missing)
        why = f"\nThe host did not answer for all of them: {silent}" if silent else ""
        raise Stop(f"Nothing was uploaded. The lists would name files that are not on {args.origin}, and phones would ask for them in vain:\n{lines}{why}\n"
                   f"This uploads them too:\n  {helping_command(args, missing)}")

    # A list goes up with what it was asked for. Any other one too if the host's is another, as after a run that broke off: they speak of each other, and every file they name is there now.
    # Those of the packs first, for that of the dresses says which packs they are cut for.
    lists = [("cities", "cities/catalogue.json", format_city_catalogue(city_entries), bool(args.city)), ("sheets", "sheets/catalogue.json", format_sheet_catalogue(sheet_entries), bool(args.region))]
    if dresses_text is not None:
        lists.append(("dresses", "dresses/dresses.json", dresses_text, any(key.startswith("dresses/") for key in selected)))
    to_tell: list[tuple[str, str]] = []
    besides: list[str] = []
    for what, key, text, is_named in lists:
        is_named = is_named or not only_some
        told = None if is_named and what == "sheets" else remote_text(args.origin, key)
        if what == "cities":
            must_not_be_older(told, text)
        if what == "dresses":
            must_be_believed(told, text)
        if is_named or differs(what, told, text, args.skip_companions):
            to_tell.append((key, text))
            besides += [] if is_named else [key]
    if args.add_region and not args.dry_run:
        register_region(args.add_region, args.bounds, sheets_dir)

    immutable = "public, max-age=31536000, immutable"
    to_upload = sorted((key, path) for key, path in selected.items() if key not in there)
    if len(to_upload) < len(selected):
        print(f"Skipped {len(selected) - len(to_upload)} already-hosted immutable object(s) (use --force to re-upload)")
    if silent:
        print(f"The host did not answer for every file, and what it did not speak of is uploaded: {silent}")
    weight = sum(e["bytes"] for e in sheet_entries)
    if any(key.startswith("sheets/") for key, _ in to_tell) and weight > FIRST_APPS_LIMIT:
        print(f"Note: this list of regions names {weight:,} bytes. The first apps that fetched regions, until 2 January 2027, refuse a list over {FIRST_APPS_LIMIT:,} and go on with the one they have.")

    total_bytes = sum(p.stat().st_size for _, p in to_upload)
    print(f"Uploading {len(to_upload)} binary object(s) ({total_bytes / 1e6:.2f} MB) + catalogues to r2://{args.bucket}", flush=True)
    for key in besides:
        print(f"{key} goes up too: that of the host is another than the one here", flush=True)

    # If one of them fails, this ends here, and no list names it.
    if to_upload:
        with ThreadPoolExecutor(max_workers=max(1, args.concurrency)) as pool:
            futs = [pool.submit(r2_put, args.bucket, key, path, "application/octet-stream", immutable, args.dry_run) for key, path in to_upload]
            for fut in as_completed(futs):
                print(fut.result(), flush=True)

    for key, text in to_tell:
        print(put_text(args.bucket, key, text, args.dry_run), flush=True)
    print(put_text(args.bucket, "manifest.json", format_manifest(args.origin, city_entries, sheet_entries, dress_entries), args.dry_run), flush=True)

    if args.deploy:
        if args.dry_run:
            print("  [dry-run] wrangler deploy (places-host/)")
        else:
            print("Deploying Cloudflare Worker (places-host/)...", flush=True)
            res = run_wrangler(["deploy"], cwd=HOST_DIR)
            if res.returncode != 0:
                raise RuntimeError(f"wrangler deploy failed:\n{res.stderr or res.stdout}")
            print(res.stdout.strip())

    print("Done. Nothing was written." if args.dry_run else "Done. In five minutes: scripts/places/publish --verify")
    return 0


if __name__ == "__main__":
    try:
        sys.exit(main())
    except Exception as exc:
        print(f"Error: {exc}", file=sys.stderr)
        sys.exit(1)
