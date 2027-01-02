# Holidays

On some evenings the picture keeps the day: pumpkins on a stoop, a tree in a window. The page never says which day it is, and never greets. Morning, words, number and weather are those of any other day; only who and what is in the picture changes.

**State on 2 January 2027.** 363 dresses are in the list, for the nineteen cities and the sixteen lands, two to thirteen days a place and a feast of several evenings counted once: Christmas, the Fourth of July and New Year in most places, Easter, Thanksgiving and Halloween in many, and days that belong to one place, such as the lanterns of 18 April in Boston or the swallows of the last summer days on the Marsh. They weigh 17.7 of 32 MB. 98 more were taken out on that day, because a figure in them read as a caricature or had no proper face, or because a holy thing was shown wrongly (the star of Slaaviq). None of the others is finished either: each goes to the host only when it has been redrawn and somebody who did not draw it has passed it enlarged. No phone sees any of them before they are published.

## What it is
A **dress** is one small file, `<place>-<day>.dress`, laid over the finished pack of a city or a land. The pack stays as it is, byte for byte. A dress names the pack it was cut for by its SHA-256 and is worn over no other: after a new pack of a place its dresses must be built
anew. It is made in the art library, whose `holidays/BUILD.md` says how, and `holidays/ENGINE.md` what app and presses owe each other.

## Which days
The rules stand in the head of the file under `on`, or in the library's list beside it, and from there in the app's. Any of them is enough:

| rule | that is |
| --- | --- |
| `{"on": "10-31"}` | the same day every year |
| `{"nth": [11, 4, 4]}` | month, weekday (0 is Sunday), which one; -1 is the last |
| `{"easter": -47}` | so many days from Easter Sunday |
| `{"dates": ["2027-02-06"]}` | days that no rule gives, one by one |

**No two dresses of one place may be worn at the same hour**, in any year from 2027 to 2036: whoever makes them strikes the date from the one that gives way (Christmas on 24 and 25 December goes first, then New Year on 31 December and 1 January, then all others), for the app has no rule for it and `add` refuses such a pair.

Each may have `from` and `to`, hours of the clock: `{"on": "01-01", "to": 3}` is New Year until three in the morning. If `to` is not after `from`, it goes on past midnight. Date and clock are those of the **place**, never of the phone. The answer changes at whole hours of that clock: an hour is kept if the rule holds when it begins, so `from` 13.9 is from two on. `DressDays` reckons this, and
`scripts/ci/fixtures/dress-days.json` holds app and tool to the same rules. A kind of rule that the app does not know makes it refuse the whole list, so a new kind needs a new `format`.

## On the phone
All of it is in `app/src/main/java/zone/disinfo/wx/dress/`.

- **The list**, `assets/dresses/dresses.json`, is in every app; another one comes from the host at most every six hours. Each has a number, `serial`, which `add` and `remove` raise with every change. **One list counts, and it alone**: the host's, unless it is missing or has a lower number than the app's own. So a dress that is taken out goes from every phone that hears
  of it, file and all, and from a page that is open, which also goes by the new days at once if the list changes them; and its successor by another name is never due together with it.
- **The older file** of a day is worn on until the newer one is here, if it lies over the same pack. Its hours are those of the newer line, for only those are held against the other days.
- **Fetching** (`Dresses`): for the place on the screen and the saved ones, from 14 days before the day until it is over everywhere on earth; then the file is thrown away. Only if it lies over the very pack that is in use, and only when the page has its first picture and prints, or after ten
  seconds where no chip prints. Store and fetcher are those of the packs ([scene packs](scene-packs.md#fetching)) with a folder of their own (`files/dresses`, at most 8 MB) and an allowance of their own: 1 MB in 30 days over networks that cost money. The owner has confirmed both numbers.
- **Wearing** (`PageDress`): a page asks once, when it opens its pack. If two days fall into its ten days, the nearer one is worn. The press gets the file and, for every hour of the page, a yes or a no; it learns no date. The days of a page are reckoned once and then only looked up. When another dress is to be worn, because one has come or a day is over, the
  scene is opened again while the page rests on Now, never under a hand.
- **How the presses get it:** a city by the `wardrobe` of its `CityEngine`, a land by the `dress` of its `SheetSource`, both from `PageDress` ([cities](scene-packs.md#a-dress-a-holiday-over-a-city), [lands](land-sheets.md#the-dress-of-a-day)). The yes or no travels with the forecast, in `Hours.isDressed`.
- **Whose clock.** Until a forecast has told the zone of a place, nothing is worn there: the page goes by the phone's clock then, and no day is reckoned by that.
- **A broken dress** is refused in the words of the packs, thrown away and not asked for again for a day. The page goes on without it, also if that shows only while it is printed. Whatever is wrong with a dress, **the pack under it is never blamed**: that would take the place its page for a day. If the phone was only short of memory (`Big`), the dress stays and
  has its next chance when the page is opened again.
- **The small prints of the days** know by its checksum which dress was worn in them, so they are made anew when it comes, goes or is switched off.
- **The remembered picture** with which a page begins is never one of a dressed hour: it would be shown for days afterwards.
- **The switch** is in Settings, "Holidays are kept", on from the start. Off, nothing is fetched or worn, and what was fetched goes at once.
- **The live wallpaper** wears what the page would. It looks every quarter of an hour while it is seen, and fetches too, but not before something stands on it. When a newer pack of its city has come, it opens that, for the new dresses are cut for it. The widget and the small prints of Your places wear nothing.

## Add one, or take one out
```sh
scripts/places/add ny-halloween.dress sf-halloween.dress --check    # only look; any number at once
scripts/places/add ny-halloween.dress sf-halloween.dress            # all of them, or none
scripts/places/remove ny-halloween
```
The place is that of the pack it lies over and the day that of its head, whatever the file is called: `boston-fourth.dress` goes in as `door-fourth.dress`, for so Boston is called here. A head without `on` is no fault if the `dresses.json` beside the file, as the art library writes it, has a line with its checksum.
A feast may have several files, one for each evening (`hanukkah1` to `hanukkah8`): each is a day of its own. `add` has the app open every one over its own pack, to the last block, in one run of Gradle for all, and refuses what the app refuses; then it holds them against the rules, the licences and the limits: **100 KB over a city, 120 KB over a land, 32 MB for all**. Another file for the same day gets the next version by itself. It does not print the dress:
look at it in the art library first. Nor does any computer here unpack the pictures of a land's dress, which are WebP: of those only size and length are held.

After a new pack of a place its dresses come in any order, one by one if need be: `add` and the command that put the pack in name those that are still cut for the old one. Until all of them are made anew or taken out, CI is red, for `DressCatalogueTest` opens every dress of the list over the pack of the app.

Publish when you are asked to, after the pack it lies over ([add a place](ADD_A_PLACE.md)). The host takes no list with a lower number than its own, nor another one with the same: if two branches have both changed the list, write a higher `serial` into it by hand. Nor does a checkout that is behind get through with a city: if the host has a higher version of one, nothing goes up.
```sh
scripts/places/publish --dress ny-halloween     # or --city ny, which takes its dresses along
scripts/places/publish --verify
```
Before the very first one the Worker must be deployed once (`--deploy`), or it answers 404 for `/dresses/`. Apps have only the list; the files are in them only if built with `-Pwx.bundlePlaces=true`.

## Tested, and not
On a computer: the days of ten years, leap years, Easter, zones and the two nights when clocks change; fetching, throwing away, clearing and switching off against a server on the same machine; that a page hands its press the right file and hours; and one finished dress of a city and one of a land the whole way, from the host to the press over the app's own
pack, worn on the day, not on the day before, gone after it (`RealDressTest`, with two files in `app/src/test/resources/dresses`; if the pack
under one of them changes, the test says so and wants the new one). **Nobody has seen** a dressed page or wallpaper, neither on a phone nor on an emulator, nor how a land looks while it is opened again at rest.
