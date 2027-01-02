"""What scripts/places/add, remove and host do. docs/ADD_A_PLACE.md says how to use them.

Whether a pack can be printed is asked of the app itself: KitCitiesTest reads it with the app's own reader and prints it with the app's own press.
Nothing of that is written down here a second time. What is reckoned here is only what lies outside a pack: sizes, versions, circles, licences.
"""
import argparse
import datetime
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
# What a place wears on some days: docs/holidays.md. One over a city, one over a region, and all of them together.
DRESS_LIMITS, DRESSES_LIMIT = {"city": 100_000, "land": 120_000}, 32_000_000
# In these years no two dresses of one place may be worn at the same hour. DressCatalogueTest.kt holds the same.
DRESS_YEARS = range(2027, 2037)
DRESS_KEYS = ("place", "kind", "day", "on", "over", "bytes", "sha256", "version")
KEYS = ("city", "name", "kind", "version", "engine", "format", "bytes", "sha256", "lat", "lon", "km")
# Every test that goes through the cities of the catalogue.
TESTS = ("*.city.CitiesTest", "*.city.CityPackTest", "*.city.press.CityEngineTest", "*.city.press.KitCitiesTest")

# A city of the kit in the app: its pack, the same laid open, and its finished first pictures.
BESIDE = ("pack", "quick", "looks")

# Lays a pack open beside itself, for a quick first picture, and holds the two against each other.
QUICK_TEST = ("*.city.QuickPackTest",)

# Every test that goes through the regions of the list: which there are, whether each opens and prints, and which place gets which.
LAND_TESTS = ("*.sheet.SheetsTest", "*.sheet.SheetPacksTest", "*.sheet.SettingChoiceTest")

# Reads the heads of any number of dresses and opens each over the pack of the app, in one run.
DRESS_HEAD_TEST = ("*.dress.DressHeadTest.theHeadSaysWhatItLiesOverAndWhenAndTheAppOpensTheRest",)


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
        self.dresses = self.root / "app/src/main/assets/dresses"
        self.days = self.dresses / "dresses.json"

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

    def worn(self):
        """The dresses by their names, <place>-<day>."""
        return {f"{d['place']}-{d['day']}": d for d in json.loads(self.days.read_text())["dresses"]}

    def worn_serial(self):
        """The number of the list. A phone that has two lists believes the one with the higher number, and that one alone."""
        return json.loads(self.days.read_text())["serial"]

    def write_worn(self, dresses):
        """Whatever changes in the list, its number goes up: a list that only lacks a dress is told from an older one by nothing else."""
        serial = self.worn_serial() if self.days.exists() else 1
        if self.days.exists() and dress_list(dresses.values(), serial) != dress_list(self.worn().values(), serial):
            serial += 1
        self.days.write_text(dress_list(dresses.values(), serial))

    def write_golden(self, city, lines):
        """The lines of [city] in the place of its old ones; none takes it out. In the order of the catalogue, as golden.js writes them all."""
        rest = [line for line in self.golden.read_text().splitlines() if line.split(" ", 1)[0] != city]
        self.golden.write_text("".join(line + "\n" for line in sorted(rest + list(lines), key=lambda line: line.split(" ", 1)[0])))

    def files(self, city):
        return self.catalogue, self.golden, *(self.assets / f"{city}.{ending}" for ending in BESIDE)


def dress_list(dresses, serial):
    """One a line, as for the cities. [serial] is the number of this list."""
    lines = ["  " + json.dumps({k: d[k] for k in DRESS_KEYS}) for d in sorted(dresses, key=lambda d: (d["place"], d["day"]))]
    return f'{{"format": 1, "serial": {serial}, "dresses": [' + ("\n" + ",\n".join(lines) + "\n" if lines else "") + "]}\n"


def wrong_rules(rules):
    """What DressDays.kt would not read in the days of a dress; None if it reads them. Both are held against scripts/ci/fixtures/dress-days.json."""
    def whole(v, low, high):
        return type(v) in (int, float) and v == int(v) and low <= v <= high

    def date(text, form):
        try:
            return type(text) is str and datetime.datetime.strptime("2028-" + text if form == "%m-%d" else text, "%Y-%m-%d").strftime(form) == text
        except ValueError:
            return False

    if type(rules) is not list or not 1 <= len(rules) <= 12:
        return "\"on\" is a list of one to twelve rules"
    for rule in rules:
        if type(rule) is not dict or len(kinds := set(rule) - {"from", "to"}) != 1:
            return f"{json.dumps(rule)}: a rule has one of on, nth, easter and dates, and from and to if need be"
        kind, = kinds
        v = rule[kind]
        right = {
            "on": lambda: date(v, "%m-%d"),
            "nth": lambda: type(v) is list and len(v) == 3 and whole(v[0], 1, 12) and whole(v[1], 0, 6) and whole(v[2], -1, 5) and v[2] != 0,
            "easter": lambda: whole(v, -80, 80),
            "dates": lambda: type(v) is list and 1 <= len(v) <= 60 and all(date(d, "%Y-%m-%d") for d in v),
        }.get(kind, lambda: False)()
        begin, end = rule.get("from", 0), rule.get("to", 24)
        if not right or not all(type(c) in (int, float) for c in (begin, end)) or not (0 <= begin < 24 and 0 < end <= 24 and begin != end):
            return f"{json.dumps(rule)} is no day: holidays/BUILD.md of the art library says how one is told"
    return None


def easter(year):
    """Easter Sunday, as DayRule.Easter reckons it."""
    a, b, c = year % 19, year // 100, year % 100
    h = (19 * a + b - b // 4 - (b - (b + 8) // 25 + 1) // 3 + 15) % 30
    l = (32 + 2 * (b % 4) + 2 * (c // 4) - h - c % 4) % 7
    m = (a + 11 * h + 22 * l) // 451
    n = h + l - 7 * m + 114
    return datetime.date(year, n // 31, n % 31 + 1)


def is_on(rule, date):
    """Whether [rule] begins on [date], as the DayRules of DressDays.kt say it."""
    if "on" in rule:
        return f"{date:%m-%d}" == rule["on"]
    if "nth" in rule:
        month, weekday, n = rule["nth"]
        if date.month != month or date.isoweekday() % 7 != weekday:
            return False
        return (date + datetime.timedelta(7)).month != month if n < 0 else (date.day - 1) // 7 + 1 == n
    if "easter" in rule:
        return date == easter(date.year) + datetime.timedelta(rule["easter"])
    return f"{date:%Y-%m-%d}" in rule["dates"]


def worn_hours(rules):
    """From when to when a dress with these rules is worn in DRESS_YEARS, by the clock on the wall; what ends at an hour does not hold at it."""
    begin, end = datetime.datetime(DRESS_YEARS[0], 1, 1), datetime.datetime(DRESS_YEARS[-1] + 1, 1, 1)
    spans = []
    # What begins on the last evening before may still go on.
    for day in range(-1, (end - begin).days):
        date = begin + datetime.timedelta(day)
        for rule in rules:
            if is_on(rule, date.date()):
                clock, to = rule.get("from", 0), rule.get("to", 24)
                spans.append((date + datetime.timedelta(hours=clock), date + datetime.timedelta(hours=to if to > clock else to + 24)))
    return [(max(a, begin), min(b, end)) for a, b in spans if b > begin and a < end]


def both_worn(dresses):
    """Of each two dresses over one pack that would be worn at the same hour: their names, and the first such moment. One that is still cut for an older pack of the place is never worn beside a new one."""
    hours = [(f"{d['place']}-{d['day']}", d["over"], worn_hours(d["on"])) for d in dresses]
    found = []
    for i, (one, pack, mine) in enumerate(hours):
        for other, elsewhere, theirs in hours[i + 1:]:
            if pack == elsewhere and (both := [max(a, c) for a, b in mine for c, d in theirs if max(a, c) < min(b, d)]):
                found.append((one, other, min(both)))
    return found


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


def dress_heads(app, files, log, flags):
    """What the app's own readers find at the head of each dress, by the name of its file, and under "wrong" what they have against it when they open it over the pack of the app. One run for all."""
    told, asked = log.with_name("heads.json"), log.with_name("asked.txt")
    asked.write_text("\n".join(str(f.resolve()) for f in files))
    told.unlink(missing_ok=True)
    gradle(app.root, DRESS_HEAD_TEST, log, flags, PLACE_DRESS=str(asked), PLACE_PROOF=str(told))
    if not told.exists():
        raise Stop(f"The app's own test did not get as far as the dresses: {log}\n{tail(log)}")
    return json.loads(told.read_text())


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


def add(argv=None, app=None, ask=ask_app, values=golden, test=gradle, pictures=looks, heads=dress_heads):
    parser = argparse.ArgumentParser(prog="scripts/places/add", description="Holds a finished city pack, the sheets of a region or the dresses of some days against the app and puts them in; a city is printed with the app's own press. docs/ADD_A_PLACE.md, docs/holidays.md")
    parser.add_argument("pack", type=Path, nargs="+", help="<city>.pack, as the kit builds it, or <region>.sheets; or any number of <place>-<day>.dress")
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
        if lost := [str(f) for f in args.pack if not f.is_file()]:
            raise Stop(f"There is no file {', '.join(lost)}")
        if args.pack[0].suffix == ".dress":
            return add_dresses(app, args, heads)
        if len(args.pack) > 1:
            raise Stop("One city or region at a time. Only dresses go in together, and nothing else with them")
        args.pack = args.pack[0]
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
        say_unfit(app)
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
    if not args.check:
        say_unfit(app)
    print("\nNothing is wrong. Nothing was put in, for --check only looks." if args.check else f"\n{land} is in the app. Look at it: docs/ADD_A_PLACE.md, \"A region\". Phones get it only when it is published.")
    return 0


def say_unfit(app, worn=None):
    """A dress is cut for one pack. Under another one nobody is shown it, and the tests of the app fail until it is made anew or taken out. That keeps nothing else out: after a new pack its dresses come one by one."""
    packs = {"city": app.cities(), "land": app.regions()}
    unfit = [name for name, d in (app.worn() if worn is None else worn).items() if packs[d["kind"]].get(d["place"], {}).get("sha256") != d["over"]]
    say("These dresses in the app are still cut for an older pack of their place: nobody is shown them, and CI fails until they are gone. Build them anew and add them, in any order, or take them out with scripts/places/remove:", unfit)


def told_days(file, sha256):
    """The line that the art library wrote of this very file, in the dresses.json beside it. None if there is none."""
    beside = file.with_name("dresses.json")
    if not beside.is_file():
        return None
    try:
        return next((d for d in json.loads(beside.read_text(encoding="utf-8"))["dresses"] if d.get("sha256") == sha256), None)
    except (ValueError, KeyError, TypeError, AttributeError):
        raise Stop(f"{beside} is no list of dresses")


def dress_line(app, file, data, told, worn):
    """The line of the list for one dress, and what is wrong with it. Its place is that of the pack it lies over and its day that of its head; what the file is called says nothing."""
    if "head" not in told:
        return None, [f"the app cannot read its head: {told.get('wrong', 'nothing was said')}"]
    head, wrong = told["head"], []
    kind = "land" if data[:8] == b"WXSHEETS" else "city"
    over = head["over"] if isinstance(head.get("over"), dict) else {}
    packs, sha256 = app.cities() if kind == "city" else app.regions(), hashlib.sha256(data).hexdigest()
    # The library's own name for a place may be another than the app's: the pack decides.
    place, day = next((name for name, p in packs.items() if p["sha256"] == over.get("sha256")), over.get("id")), head.get("day")
    if head.get("kind") != "dress" or type(place) is not str or type(day) is not str or not re.fullmatch("[a-z0-9]{1,24}", day):
        return None, ["it is no dress: its head must have \"kind\":\"dress\", \"day\", \"on\" and \"over\" with the id and sha256 of the pack it lies over"]
    name = f"{place}-{day}"
    base = packs.get(place)
    if base is None:
        wrong.append(f"the app has no {'city' if kind == 'city' else 'region'} \"{place}\"")
    elif over.get("sha256") != base["sha256"]:
        wrong.append(f"it is cut for another pack of {place} than the app has: build it over that one, {base['sha256'][:12]}")
    if "wrong" in told:
        wrong.append(f"the app opens it and refuses it: {told['wrong']}")
    days, beside = head.get("on"), told_days(file, sha256)
    if days is None and beside:
        days = beside.get("on")
    if days is None:
        wrong.append("nobody says on which days it is worn: neither \"on\" in its head, nor a line with its sha256 in a dresses.json beside it")
    elif why := wrong_rules(days):
        wrong.append(why)
    elif beside and beside.get("on") != days:
        wrong.append("its head and the dresses.json beside it tell other days")
    if len(data) > DRESS_LIMITS[kind]:
        wrong.append(f"it is {len(data):,} bytes, over the limit of {DRESS_LIMITS[kind]:,} for one over a {'city' if kind == 'city' else 'region'}: make it lighter")
    version = head.get("version", 1)
    if type(version) is not int or not 1 <= version <= 999_999_999:
        wrong.append(f"{json.dumps(version)} is no version")
        version = 1
    licences = [{"what": one.get("what", ""), "licence": one.get("licence", "")} for one in head.get("licence", [])] if kind == "city" else []
    wrong += [f"app/src/main/assets/licenses/Cities.txt, which people read in the app, lacks this line: \"- {one}\"" for one in unlicensed({"licences": licences}, app.licences.read_text())]
    old = worn.get(name)
    if old and old["kind"] != kind:
        wrong.append(f"{name} is there already, over a {old['kind']}: give the day another name")
    elif old and old["sha256"] != sha256:
        # Phones take the higher number. The art library does not count, so it is done here.
        version = max(version, old["version"] + 1)
    elif old:
        version = old["version"]
    return {"place": place, "kind": kind, "day": day, "on": days, "over": over.get("sha256"), "bytes": len(data), "sha256": sha256, "version": version}, wrong


def add_dresses(app, args, heads):
    """All of them or none. The app is asked once, however many there are; what it says of the list itself CI asks (DressCatalogueTest), and here it is reckoned by the same rules."""
    if any(v is not None for v in (args.lat, args.lon, args.km)):
        raise Stop("A dress has no circle: it is for the places of the pack it lies over")
    if other := [f.name for f in args.pack if f.suffix != ".dress"]:
        raise Stop(f"Dresses go in by themselves, without {', '.join(other)}")
    if len({f.name for f in args.pack}) != len(args.pack):
        raise Stop("Two files of one name: the app tells them apart by it. One after the other")
    log = app.root / "app/build/outputs/places/dresses/log.txt"
    log.parent.mkdir(parents=True, exist_ok=True)
    log.write_text("")
    print("The app opens them over its own packs. This takes a minute or some.", flush=True)
    told, worn = heads(app, args.pack, log, args.gradle.split()), app.worn()
    new, files, wrong = {}, {}, []
    for file in args.pack:
        data = file.read_bytes()
        line, faults = dress_line(app, file, data, told.get(file.name, {}), worn)
        wrong += [f"{file.name}: {fault}" for fault in faults]
        if line and not faults:
            name = f"{line['place']}-{line['day']}"
            if name in new:
                wrong.append(f"{file.name}: {name} is there twice")
            new[name], files[app.dresses / f"{name}.dress"] = line, data
    for one, other, first in both_worn({**worn, **new}.values()):
        wrong.append(f"{one} and {other} would both be worn on {first:%Y-%m-%d}, from {first:%H:%M} on: strike the date from the one that gives way (docs/holidays.md)")
    total = sum(d["bytes"] for d in {**worn, **new}.values())
    if total > DRESSES_LIMIT:
        wrong.append(f"all dresses together would be {total:,} bytes, over the limit of {DRESSES_LIMIT:,}: the owner of the app decides what goes or whether it may grow")
    say("Wrong, and to be mended first:", wrong)
    if wrong:
        print("\nNothing was put in.")
        return 1
    notes = [f"{name} weighs {d['bytes']:,} bytes and is version {d['version']}" for name, d in new.items()] + [f"all dresses weigh {total:,} bytes of {DRESSES_LIMIT:,}"]
    say("To know:", notes)
    say_unfit(app, {n: d for n, d in worn.items() if n not in new})
    if args.check:
        print("\nNothing is wrong. Nothing was put in, for --check only looks.")
        return 0
    before = {f: f.read_bytes() if f.exists() else None for f in (app.days, *files)}
    done = False
    try:
        for file, data in files.items():
            file.write_bytes(data)
        app.write_worn({**worn, **new})
        done = True
    finally:
        if not done:
            for f, old in before.items():
                f.unlink(missing_ok=True) if old is None else f.write_bytes(old)
    print(f"\n{', '.join(new)}: in the app. Phones get them only when they are published: docs/holidays.md.")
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
    parser = argparse.ArgumentParser(prog="scripts/places/remove", description="Takes a city out of the app again, with its dresses; its places get the picture of their region. Or takes out one dress.")
    parser.add_argument("city", help="its short name, \"city\" in the catalogue; or <place>-<day> of a dress")
    args = parser.parse_args(argv)
    app = app or App()
    cities, worn = app.cities(), app.worn()
    if (dress := args.city.removesuffix(".dress")) in worn and dress not in cities:
        undress(app, worn, [dress])
        print(f"{dress} is out: its file and its line in the list. Phones throw theirs away when the list without it is published: scripts/places/publish")
        return 0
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
    dresses = [n for n, d in worn.items() if d["kind"] == "city" and d["place"] == args.city]
    undress(app, worn, dresses)
    print(f"{name} is out: its pack, its line in the catalogue and its check values{', and what it wore: ' + ', '.join(dresses) if dresses else ''}.")
    word = re.compile(rf"\b{re.escape(args.city)}\.pack\b|\"{re.escape(args.city)}\"|\b{re.escape(name)}\b")
    told = [f for folder in ("app/src", "docs", "scripts") for f in sorted((app.root / folder).rglob("*")) if f.suffix in (".kt", ".md", ".js", ".sh", ".py", ".txt") and word.search(f.read_text(errors="replace"))]
    say("These still speak of it, or of something of the same name. Look at each:", [str(f.relative_to(app.root)) for f in told])
    return 0


def undress(app, worn, names):
    if names:
        app.write_worn({n: d for n, d in worn.items() if n not in names})
        for name in names:
            (app.dresses / f"{name}.dress").unlink(missing_ok=True)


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
