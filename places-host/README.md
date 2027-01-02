# wx-places (Cloudflare Worker + R2 Pack Host)

Serves versioned, content-addressed city packs (`.pack`, `.quick`, `.looks`), regional land sheets (`.sheets`), what places wear on some days (`.dress`), and their catalogues (`cities/catalogue.json`, `sheets/catalogue.json`, `dresses/dresses.json`, `manifest.json`) from Cloudflare R2 (`wx-places`) over HTTPS with HTTP/2, immutable edge caching, `ETag` / `304`, and resumable `Range` requests.

## Adding or Updating a City or Region

From the repository root:

```sh
# Sync all cities, regions and dresses from app/src/main/assets/{cities,sheets,dresses} to Cloudflare R2
python scripts/places/publish.py

# Publish a single city or region (skips already-uploaded content-addressed binaries unless --force)
python scripts/places/publish.py --city ny
python scripts/places/publish.py --region rockies

# Publish one dress; those of a named city or region go with it (docs/holidays.md)
python scripts/places/publish.py --dress ny-halloween

# Put a newer sheet of a region into the repository and publish it in one step
python scripts/places/publish.py --add-region path/to/plains.sheets

# Preview what would be uploaded; writes nothing, neither to R2 nor to the repository
python scripts/places/publish.py --dry-run

# Only read: does the host have every file that its lists and the repository name?
python scripts/places/publish.py --verify

# Also deploy Worker code changes
python scripts/places/publish.py --deploy
```

The catalogues and the manifest always name every city, region and dress of the repository. If one of their files is neither on the host nor part of the run, `publish.py` uploads nothing and prints the command that takes it along.

A brand-new region needs its place in the app first (`SettingChoice.kt`), and no `--bounds`: [docs/ADD_A_PLACE.md](../docs/ADD_A_PLACE.md#a-region).

## Endpoints

| Path | Cache-Control | Purpose |
| --- | --- | --- |
| `/health` | `no-store` | Health check |
| `/cities/catalogue.json` (and `/catalogue.json`) | `max-age=300, stale-while-revalidate=3600` + `ETag` | City catalogue (`format: 1`) |
| `/cities/<city>.<version>.<sha12>.(pack\|quick\|looks)` | `max-age=31536000, immutable` + `Range` | City pack & companions |
| `/sheets/catalogue.json` | `max-age=300, stale-while-revalidate=3600` + `ETag` | Region sheets catalogue (`format: 2`) |
| `/sheets/<land>.<sha12>.sheets`, from the second version on `/sheets/<land>.<version>.<sha12>.sheets` | `max-age=31536000, immutable` + `Range` | Regional land sheet |
| `/dresses/dresses.json` | `max-age=300, stale-while-revalidate=3600` + `ETag` | List of dresses (`format: 1`) |
| `/dresses/<place>-<day>.<version>.<sha12>.dress` | `max-age=31536000, immutable` + `Range` | One dress |
| `/manifest.json` | `max-age=300, stale-while-revalidate=3600` + `ETag` | Combined cities + regions + dresses overview |
