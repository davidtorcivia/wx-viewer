"""What scripts/places/add, remove and host do. docs/ADD_A_PLACE.md says how to use them.

Whether a pack can be printed is asked of the app itself: KitCitiesTest reads it with the app's own reader and prints it with the app's own press.
Nothing of that is written down here a second time. What is reckoned here is only what lies outside a pack: sizes, versions, circles, licences.
"""
import argparse
import hashlib
import json
import math
import os
import re
import shutil
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
# docs/app-size.md; raised only when the owner of the app says so. What one file may weigh is what a phone fetches. What all may weigh together holds
# the repository and the app that has everything built in (-Pwx.bundlePlaces=true); no phone fetches all of them.
CITY_LIMIT, ALL_LIMIT = 1_000_000, 16_000_000
LAND_LIMIT, LANDS_LIMIT = 4_000_000, 48_000_000
LAND_KEYS = ("land", "bytes", "sha256", "version", "bounds")
KEYS = ("city", "name", "kind", "version", "engine", "format", "bytes", "sha256", "lat", "lon", "km")
# Every test that goes through the cities of the catalogue.
TESTS = ("*.city.CitiesTest", "*.city.CityPackTest", "*.city.press.CityEngineTest", "*.city.press.KitCitiesTest")

# A city of the kit in the app: its pack, the same laid open, and its finished first pictures.
BESIDE = ("pack", "quick", "looks")

# Lays a pack open beside itself, for a quick first picture, and holds the two against each other.
QUICK_TEST = ("*.city.QuickPackTest",)

# Every test that goes through the regions of the list: which there are, whether each opens and prints, and which place gets which.
LAND_TESTS = ("*.sheet.SheetsTest", "*.sheet.SheetPacksTest", "*.sheet.SettingChoiceTest")


class Stop(Exception):
    """Something is wrong; the text says what, for whoever has to mend it."""


class App:
    """The files of the app that know a city."""

    def __init__(self, root=ROOT):
        self.root = Path(root)
        self.assets = self.root / "app/src/main/assets/cities"
        self.catalogue = self.assets / "catalogue.json"
        self.golden = self.root / "app/src/test/resources/cities-golden.txt"
        self.licences = self.root / "app/src/main/assets/licenses/Cities.txt"
        self.sheets = self.root / "app/src/main/assets/sheets"
        self.lands = self.sheets / "catalogue.json"

    def cities(self):
        return {c["city"]: c for c in json.loads(self.catalogue.read_text())["cities"]}

    def write(self, cities):
        # One city a line: scripts/verify-preview-apk.sh reads it so.
        lines = ["  " + json.dumps({k: cities[c][k] for k in KEYS if k in cities[c]}) for c in sorted(cities)]
        self.catalogue.write_text('{"format": 1, "cities": [\n' + ",\n".join(lines) + "\n]}\n")

    def regions(self):
        return {c["land"]: c for c in json.loads(self.lands.read_text())["sheets"]}

    def write_regions(self, lands):
        # One a line, as for the cities.
        lines = ["  " + json.dumps({k: lands[c][k] for k in LAND_KEYS if k in lands[c]}) for c in sorted(lands)]
        self.lands.write_text('{"format": 2, "sheets": [\n' + ",\n".join(lines) + "\n]}\n")

    def write_golden(self, city, lines):
        """The lines of [city] in the place of its old ones; none takes it out. In the order of the catalogue, as golden.js writes them all."""
        rest = [line for line in self.golden.read_text().splitlines() if line.split(" ", 1)[0] != city]
        self.golden.write_text("".join(line + "\n" for line in sorted(rest + list(lines), key=lambda line: line.split(" ", 1)[0])))

    def files(self, city):
        return self.catalogue, self.golden, *(self.assets / f"{city}.{ending}" for ending in BESIDE)


def kilometres(a, b):
    """As CityCatalogue.kilometres."""
    (y1, x1), (y2, x2) = [(math.radians(p["lat"]), math.radians(p["lon"])) for p in (a, b)]
    h = math.sin((y2 - y1) / 2) ** 2 + math.cos(y1) * math.cos(y2) * math.sin((x2 - x1) / 2) ** 2
    return 2 * 6371 * math.asin(min(1, math.sqrt(h)))


def entry(facts, data, circle, cities, only_look=False):
    """The line of the catalogue for a pack with these [facts]; what is wrong with it beside the others; and what is only to be known."""
    wrong, notes = [], []
    city = facts["city"]
    old = cities.get(city)
    line = {**{k: facts[k] for k in ("city", "name", "kind", "version", "engine", "format")}, "bytes": len(data), "sha256": hashlib.sha256(data).hexdigest()}
    if len(data) > CITY_LIMIT:
        wrong.append(f"the pack is {len(data):,} bytes, over the limit of {CITY_LIMIT:,} for a city: make it lighter")
    total = len(data) + sum(c["bytes"] for name, c in cities.items() if name != city)
    if total > ALL_LIMIT:
        wrong.append(f"all packs together would be {total:,} bytes, over the limit of {ALL_LIMIT:,}: the owner of the app decides what goes or whether it may grow")
    if old and old["name"] != facts["name"]:
        wrong.append(f"the short name \"{city}\" belongs to {old['name']}: give the new city another \"id\"")
    elif old and old["sha256"] != line["sha256"] and facts["version"] <= old["version"]:
        wrong.append(f"another pack of {old['name']} needs a higher version than {old['version']}, this one has {facts['version']}")
    if any(v is None for v in circle):
        if any(v is not None for v in circle):
            wrong.append("a circle is all three: --lat, --lon and --km")
        elif old and "km" in old:
            circle = old["lat"], old["lon"], old["km"]
        else:
            (notes if only_look else wrong).append("nobody has said which place it is for: --lat and --lon of its middle, --km how far it reaches")
    if all(v is not None for v in circle):
        lat, lon, km = circle
        if not (-90 <= lat <= 90 and -180 <= lon <= 180 and 0 < km <= 500):
            wrong.append(f"no such circle: {lat}, {lon}, {km} km")
        else:
            line.update(lat=lat, lon=lon, km=km)
            for other in cities.values():
                if other["city"] == city or "km" not in other:
                    continue
                far = kilometres(line, other)
                if far < .5:
                    wrong.append(f"{other['name']} lies in the same place: which of the two would be shown is chance")
                elif far < km + other["km"]:
                    notes.append(f"its circle meets that of {other['name']}, {far:.0f} km away: there the nearer of the two is shown")
    notes.append(f"{facts['name']} weighs {len(data):,} bytes, all cities {total:,} of {ALL_LIMIT:,}")
    return line, wrong, notes


def unlicensed(facts, text):
    """Lines that people must be able to read in the app, and cannot yet."""
    return [f"{one['what']}: {one['licence']}" for one in facts.get("licences", ()) if one["what"] not in text or one["licence"] not in text]


def run(command, root, log, **more):
    with open(log, "a") as out:
        return subprocess.run(command, cwd=root, stdout=out, stderr=subprocess.STDOUT, env={**os.environ, **more}).returncode


def gradle(root, tests, log, flags, **more):
    if not (os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT") or (root / "local.properties").exists()):
        raise Stop("The app cannot be asked: ANDROID_HOME does not say where the Android SDK is (BUILDING.md)")
    names = [word for test in tests for word in ("--tests", test)]
    return run(["bash", "./gradlew", *flags, ":app:testDebugUnitTest", *names, "--rerun"], root, log, **more)


def ask_app(app, pack, folder, flags, pictures=True):
    """What the app's own reader and press say to [pack], as KitCitiesTest writes it down; and the pictures they print, in [folder]/prints."""
    shutil.rmtree(folder, ignore_errors=True)
    calls = folder / "calls"
    calls.mkdir(parents=True)
    log = folder / "log.txt"
    try:
        if pictures and run(["node", "scripts/cities/proof.js", "begin", str(calls), "scripts/cities/prints"], app.root, log):
            raise Stop(f"No browser to print with: node and playwright are needed, NODE_PATH says where it is. More in {log}. Without pictures: --no-pictures")
        code = gradle(app.root, ["*.city.press.KitCitiesTest"], log, flags, PLACE_PACK=str(pack.resolve()), PLACE_PROOF=str(calls))
        told = calls / "place.json"
        if not told.exists():
            raise Stop(f"The app's own test did not get as far as the pack: {log}\n{tail(log)}")
        facts = json.loads(told.read_text())
        if code and not facts["wrong"]:
            raise Stop(f"The app's own test failed: {log}\n{tail(log)}")
        if pictures and not facts["wrong"]:
            # There is nothing to hold them against: they are for the eye.
            if run(["node", "scripts/cities/proof.js", "end", str(calls), str(calls), str(folder / "prints")], app.root, log):
                facts["wrong"].append(f"the calls of the press do not run in a browser: {tail(log, 3)}")
        return facts
    finally:
        # A hundred megabytes and more.
        shutil.rmtree(calls, ignore_errors=True)


def tail(log, lines=25):
    return "\n".join(log.read_text(errors="replace").strip().splitlines()[-lines:])


def golden(app, kit, city):
    reader = next((f for f in (kit / "pack", kit) if (f / "unpack.js").exists()), None) if kit else None
    if reader is None:
        raise Stop("--kit must be the folder \"kit\" of the art library: its own reader says what is in the pack, and the app's reader is held against that")
    done = subprocess.run(["node", "scripts/cities/golden.js", str(reader.resolve()), city], cwd=app.root, capture_output=True, text=True)
    if done.returncode or not done.stdout:
        raise Stop(f"The kit's reader does not read the pack: {done.stderr.strip()[-600:]}")
    return done.stdout.splitlines()


def looks(app, kit, city, log):
    """Prints the sharp first pictures of the city out of its pack with the kit's own press: a minute or two."""
    pack = app.assets / f"{city}.pack"
    if run(["node", "scripts/places/looks.js", str(kit.resolve()), str(pack), str(pack.with_suffix(".looks"))], app.root, log):
        raise Stop(f"Its first pictures cannot be printed: node and playwright are needed, NODE_PATH says where they are. More in {log}\n{tail(log, 5)}")


def say(title, lines):
    if lines:
        print(f"\n{title}")
        for line in lines:
            print(f"  - {line}")


def add(argv=None, app=None, ask=ask_app, values=golden, test=gradle, pictures=looks):
    parser = argparse.ArgumentParser(prog="scripts/places/add", description="Holds a finished city pack, or the sheets of a region, against the app, prints it with the app's own press and puts it in. docs/ADD_A_PLACE.md")
    parser.add_argument("pack", type=Path, help="<city>.pack, as the kit builds it, or <region>.sheets")
    parser.add_argument("--lat", type=float, help="middle of the circle in which people get this city, degrees north")
    parser.add_argument("--lon", type=float, help="degrees east: in America below nought")
    parser.add_argument("--km", type=float, help="how far the circle reaches")
    parser.add_argument("--kit", type=Path, help="the folder kit of the art library")
    parser.add_argument("--check", action="store_true", help="only look: nothing is put in")
    parser.add_argument("--no-pictures", action="store_true", help="no browser here: nothing for the eye")
    parser.add_argument("--gradle", default="", metavar="FLAGS", help="more words for Gradle, as --gradle='--offline --max-workers=2'")
    args = parser.parse_args(argv)
    app = app or App()
    try:
        if not args.pack.is_file():
            raise Stop(f"There is no file {args.pack}")
        if args.pack.suffix == ".sheets":
            return add_region(app, args, test)
        data = args.pack.read_bytes()
        folder = app.root / "app/build/outputs/places" / args.pack.stem
        print("The app reads the pack and prints it. This takes some minutes.", flush=True)
        facts = ask(app, args.pack, folder, args.gradle.split(), not args.no_pictures)
        wrong = list(facts["wrong"])
        line, notes = None, []
        # A file that is no pack has no name.
        if "city" in facts:
            line, more, notes = entry(facts, data, (args.lat, args.lon, args.km), app.cities(), args.check)
            wrong += more + [f"app/src/main/assets/licenses/Cities.txt, which people read in the app, lacks this line: \"- {one}\"" for one in unlicensed(facts, app.licences.read_text())]
        say("Wrong, and to be mended first:", wrong)
        say("Missing. The app goes on without it, but it is seen; mend it in the city:", facts["missing"])
        say("To know:", notes)
        if (folder / "prints").is_dir():
            print(f"\nLook at every picture in {folder / 'prints'}")
        if wrong:
            print("\nNothing was put in.")
            return 1
        if args.check:
            print("\nNothing is wrong. Nothing was put in, for --check only looks.")
            return 0
        put(app, line, data, args, values, test, pictures, folder / "log.txt")
        print(f"\n{line['name']} is in the app, for {line['km']:g} km around {line['lat']}, {line['lon']}. The tests that go through the cities passed.")
        print("Still to do by hand: docs/ADD_A_PLACE.md, from step 4. Phones get it only when it is published, step 6.")
        return 0
    except Stop as e:
        print(e, file=sys.stderr)
        return 1


def add_region(app, args, test):
    """The app itself says whether it can print the region: it is put in, asked, and taken out again if it cannot, or if somebody only looks."""
    if any(v is not None for v in (args.lat, args.lon, args.km)):
        raise Stop("A region has no circle. Which places it has, SettingChoice.kt says")
    data, land, lands = args.pack.read_bytes(), args.pack.stem, app.regions()
    if not re.fullmatch("[a-z]{1,24}", land):
        raise Stop(f"\"{land}\" is no name for a region: small letters only")
    if len(data) > LAND_LIMIT:
        raise Stop(f"the region is {len(data):,} bytes, over the limit of {LAND_LIMIT:,}: make it lighter")
    total = len(data) + sum(c["bytes"] for name, c in lands.items() if name != land)
    if total > LANDS_LIMIT:
        raise Stop(f"all regions together would be {total:,} bytes, over the limit of {LANDS_LIMIT:,}")
    file = app.sheets / f"{land}.sheets"
    before = {f: f.read_bytes() if f.exists() else None for f in (app.lands, file)}
    log = app.root / "app/build/outputs/places" / land / "log.txt"
    log.parent.mkdir(parents=True, exist_ok=True)
    log.write_text("")
    done = False
    try:
        file.write_bytes(data)
        # A newer file of a region keeps its version and its bounds: phones tell it from the old one by its checksum.
        app.write_regions({**lands, land: {**lands.get(land, {}), "land": land, "bytes": len(data), "sha256": hashlib.sha256(data).hexdigest()}})
        if test(app.root, LAND_TESTS, log, args.gradle.split()):
            raise Stop(f"\nThe tests that go through the regions fail with it, so it was taken out again. More in {log}\n{failures(log)}")
        done = not args.check
    finally:
        if not done:
            for f, old in before.items():
                f.unlink(missing_ok=True) if old is None else f.write_bytes(old)
    say("To know:", [f"{land} weighs {len(data):,} bytes, all regions {total:,} of {LANDS_LIMIT:,}"])
    print("\nNothing is wrong. Nothing was put in, for --check only looks." if args.check else f"\n{land} is in the app. Look at it: docs/ADD_A_PLACE.md, \"A region\". Phones get it only when it is published.")
    return 0


def put(app, line, data, args, values, test, pictures, log):
    """All of it or nothing: what fails leaves the app as it was."""
    city = line["city"]
    before = {f: f.read_bytes() if f.exists() else None for f in app.files(city)}
    done = False
    try:
        (app.assets / f"{city}.pack").write_bytes(data)
        app.write({**app.cities(), city: line})
        app.write_golden(city, values(app, args.kit, city))
        log.parent.mkdir(parents=True, exist_ok=True)
        if line["kind"] == "kit":
            pictures(app, args.kit, city, log)
        if line["kind"] == "kit" and test(app.root, QUICK_TEST, log, args.gradle.split(), PLACE_QUICK=city):
            raise Stop(f"\nIt cannot be laid open, so it was taken out again. More in {log}\n{failures(log)}")
        if test(app.root, TESTS, log, args.gradle.split()):
            raise Stop(f"\nThe tests that go through the cities fail with it, so it was taken out again. More in {log}\n{failures(log)}")
        done = True
    finally:
        if not done:
            for file, old in before.items():
                if old is None:
                    file.unlink(missing_ok=True)
                else:
                    file.write_bytes(old)


def failures(log):
    lines = log.read_text(errors="replace").splitlines()
    return "\n".join(line for i, line in enumerate(lines) if "FAILED" in line or i and "FAILED" in lines[i - 1]) or tail(log)


def remove(argv=None, app=None):
    parser = argparse.ArgumentParser(prog="scripts/places/remove", description="Takes a city out of the app again. Its places get the picture of their region.")
    parser.add_argument("city", help="its short name, \"city\" in the catalogue")
    args = parser.parse_args(argv)
    app = app or App()
    cities = app.cities()
    if args.city not in cities:
        print(f"There is no city \"{args.city}\". There are: {', '.join(cities)}", file=sys.stderr)
        return 1
    if "km" not in cities[args.city]:
        print("The river belongs to no place, and the app counts on it. It stays.", file=sys.stderr)
        return 1
    name = cities.pop(args.city)["name"]
    app.write(cities)
    app.write_golden(args.city, [])
    for ending in BESIDE:
        (app.assets / f"{args.city}.{ending}").unlink(missing_ok=True)
    print(f"{name} is out: its pack, its line in the catalogue and its check values.")
    word = re.compile(rf"\b{re.escape(args.city)}\.pack\b|\"{re.escape(args.city)}\"|\b{re.escape(name)}\b")
    told = [f for folder in ("app/src", "docs", "scripts") for f in sorted((app.root / folder).rglob("*")) if f.suffix in (".kt", ".md", ".js", ".sh", ".py", ".txt") and word.search(f.read_text(errors="replace"))]
    say("These still speak of it, or of something of the same name. Look at each:", [str(f.relative_to(app.root)) for f in told])
    return 0


def host(argv=None, app=None):
    parser = argparse.ArgumentParser(prog="scripts/places/host", description="Writes all packs of the app under the names they have on a host, and the catalogue. Nothing is sent anywhere.")
    parser.add_argument("folder", type=Path, help="an empty folder")
    args = parser.parse_args(argv)
    app = app or App()
    args.folder.mkdir(parents=True, exist_ok=True)
    if any(args.folder.iterdir()):
        print(f"{args.folder} is not empty", file=sys.stderr)
        return 1
    cities = app.cities().values()
    for c in cities:
        data = (app.assets / f"{c['city']}.pack").read_bytes()
        if hashlib.sha256(data).hexdigest() != c["sha256"]:
            print(f"{c['city']}.pack is not the one in the catalogue", file=sys.stderr)
            return 1
        (args.folder / f"{c['city']}.{c['version']}.{c['sha256'][:12]}.pack").write_bytes(data)
    shutil.copyfile(app.catalogue, args.folder / app.catalogue.name)
    print(f"{len(cities)} packs, {sum(c['bytes'] for c in cities):,} bytes, and their catalogue")
    return 0
