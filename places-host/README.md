# wx-places (Cloudflare Worker + R2 Pack Host)

Serves versioned, content-addressed city packs (`.pack`, `.quick`, `.looks`), regional land sheets (`.sheets`), and their catalogues (`cities/catalogue.json`, `sheets/catalogue.json`, `manifest.json`) from Cloudflare R2 (`wx-places`) over HTTPS with HTTP/2, immutable edge caching, `ETag` / `304`, and resumable `Range` requests.

## Adding or Updating a City or Region

From the repository root:

```sh
# Sync all cities and regions from app/src/main/assets/{cities,sheets} to Cloudflare R2
python scripts/places/publish.py

# Publish a single city or region (skips already-uploaded content-addressed binaries unless --force)
python scripts/places/publish.py --city ny
python scripts/places/publish.py --region rockies

# Add a brand-new regional sheet directly and publish it in one step
python scripts/places/publish.py --add-region path/to/alaska.sheets

# Preview what would be uploaded without modifying R2
python scripts/places/publish.py --dry-run

# Also deploy Worker code changes
python scripts/places/publish.py --deploy
```

## Endpoints

| Path | Cache-Control | Purpose |
| --- | --- | --- |
| `/health` | `no-store` | Health check |
| `/cities/catalogue.json` (and `/catalogue.json`) | `max-age=300, stale-while-revalidate=3600` + `ETag` | City catalogue (`format: 1`) |
| `/cities/<city>.<version>.<sha12>.(pack\|quick\|looks)` | `max-age=31536000, immutable` + `Range` | City pack & companions |
| `/sheets/catalogue.json` | `max-age=300, stale-while-revalidate=3600` + `ETag` | Region sheets catalogue (`format: 2`) |
| `/sheets/<land>.<sha12>.sheets` | `max-age=31536000, immutable` + `Range` | Regional land sheet |
| `/manifest.json` | `max-age=300, stale-while-revalidate=3600` + `ETag` | Combined cities + regions overview |
