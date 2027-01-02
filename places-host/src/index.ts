// Cloudflare Worker serving WX Viewer city packs, regional land sheets and the dresses of some days from R2.
//
// Contract (docs/scene-packs.md, CityFetcher.kt, SheetFetcher.kt):
//   - Immutable content-addressed binaries: Cache-Control: public, max-age=31536000, immutable
//   - Catalogues: short TTL + ETag + 304 Not Modified via If-None-Match
//   - Resumable HTTP Range requests (206 Partial Content / 416 Range Not Satisfiable)
//   - No redirects (WeatherHttpClient rejects 3xx), no gzip on binary packs, streaming R2 reads

const CITY_PACK_RE = /^\/(?:cities\/)?([a-z0-9_-]{1,32}\.\d{1,9}\.[0-9a-f]{12}\.(?:pack|quick|looks))$/;
const SHEET_PACK_RE = /^\/sheets\/([a-z]{1,24}(?:\.\d{1,9})?\.[0-9a-f]{12}\.sheets)$/;

const DRESS_RE = /^\/dresses\/([a-z0-9_-]{1,32}-[a-z0-9]{1,24}\.\d{1,9}\.[0-9a-f]{12}\.dress)$/;

const IMMUTABLE_CACHE = "public, max-age=31536000, immutable";
const CATALOGUE_CACHE = "public, max-age=300, stale-while-revalidate=3600";

type Route =
  | { kind: "health" }
  | { kind: "catalogue"; key: string }
  | { kind: "binary"; key: string };

function resolveRoute(pathname: string): Route | null {
  if (pathname === "/health") return { kind: "health" };
  if (pathname === "/catalogue.json" || pathname === "/cities/catalogue.json") {
    return { kind: "catalogue", key: "cities/catalogue.json" };
  }
  if (pathname === "/sheets/catalogue.json") {
    return { kind: "catalogue", key: "sheets/catalogue.json" };
  }
  if (pathname === "/dresses/dresses.json") {
    return { kind: "catalogue", key: "dresses/dresses.json" };
  }
  if (pathname === "/manifest.json") {
    return { kind: "catalogue", key: "manifest.json" };
  }
  const city = CITY_PACK_RE.exec(pathname);
  if (city) return { kind: "binary", key: `cities/${city[1]}` };
  const sheet = SHEET_PACK_RE.exec(pathname);
  if (sheet) return { kind: "binary", key: `sheets/${sheet[1]}` };
  const dress = DRESS_RE.exec(pathname);
  if (dress) return { kind: "binary", key: `dresses/${dress[1]}` };
  return null;
}

interface ByteRange {
  offset: number;
  length: number;
  end: number;
}

function parseSingleRange(header: string, totalSize: number): ByteRange | "invalid" | "unsatisfiable" {
  const m = /^bytes=(\d*)-(\d*)$/.exec(header.trim());
  if (!m) return "invalid";
  const [, rawStart, rawEnd] = m;
  if (!rawStart && !rawEnd) return "invalid";
  if (totalSize <= 0) return "unsatisfiable";

  let start: number;
  let end: number;
  if (!rawStart) {
    const suffix = Number(rawEnd);
    if (!Number.isSafeInteger(suffix) || suffix <= 0) return "unsatisfiable";
    start = Math.max(0, totalSize - suffix);
    end = totalSize - 1;
  } else {
    start = Number(rawStart);
    end = rawEnd ? Number(rawEnd) : totalSize - 1;
    if (!Number.isSafeInteger(start) || !Number.isSafeInteger(end)) return "invalid";
    if (start >= totalSize || start > end) return "unsatisfiable";
    end = Math.min(end, totalSize - 1);
  }
  return { offset: start, length: end - start + 1, end };
}

function etagMatches(ifNoneMatch: string | null, httpEtag: string): boolean {
  if (!ifNoneMatch) return false;
  const clean = (tag: string) => tag.trim().replace(/^W\//, "");
  const target = clean(httpEtag);
  return ifNoneMatch.split(",").some((part) => {
    const candidate = clean(part);
    return candidate === "*" || candidate === target;
  });
}

function baseHeaders(contentType: string, cacheControl: string): Headers {
  const h = new Headers();
  h.set("Content-Type", contentType);
  h.set("Cache-Control", cacheControl);
  h.set("X-Content-Type-Options", "nosniff");
  h.set("Access-Control-Allow-Origin", "*");
  h.set("Access-Control-Allow-Methods", "GET, HEAD, OPTIONS");
  h.set("Access-Control-Allow-Headers", "Range, If-None-Match");
  h.set("Access-Control-Expose-Headers", "Content-Length, Content-Range, ETag, Accept-Ranges");
  return h;
}

function jsonError(status: number, message: string): Response {
  const headers = baseHeaders("application/json; charset=utf-8", "no-store");
  return new Response(JSON.stringify({ error: message }), { status, headers });
}

export default {
  async fetch(request: Request, env: Env, ctx: ExecutionContext): Promise<Response> {
    try {
      if (request.method === "OPTIONS") {
        return new Response(null, { status: 204, headers: baseHeaders("text/plain", "public, max-age=86400") });
      }
      if (request.method !== "GET" && request.method !== "HEAD") {
        const headers = baseHeaders("application/json; charset=utf-8", "no-store");
        headers.set("Allow", "GET, HEAD, OPTIONS");
        return new Response(JSON.stringify({ error: "Method not allowed" }), { status: 405, headers });
      }

      const url = new URL(request.url);
      const route = resolveRoute(url.pathname);
      if (!route) return jsonError(404, "Not found");

      if (route.kind === "health") {
        const headers = baseHeaders("application/json; charset=utf-8", "no-store");
        return new Response(request.method === "HEAD" ? null : JSON.stringify({ ok: true }), { status: 200, headers });
      }

      const isHead = request.method === "HEAD";
      const rangeHeader = request.headers.get("Range");
      const ifNoneMatch = request.headers.get("If-None-Match");
      const cache = caches.default;
      const cacheKey = new Request(new URL(`/${route.key}`, url.origin).toString(), { method: "GET" });

      // Edge cache fast path for full GET requests (catalogues & full binaries)
      if (!isHead && !rangeHeader) {
        const cached = await cache.match(cacheKey);
        if (cached) {
          const cachedEtag = cached.headers.get("ETag");
          if (cachedEtag && etagMatches(ifNoneMatch, cachedEtag)) {
            const h = baseHeaders(cached.headers.get("Content-Type") ?? "application/octet-stream", cached.headers.get("Cache-Control") ?? CATALOGUE_CACHE);
            h.set("ETag", cachedEtag);
            return new Response(null, { status: 304, headers: h });
          }
          return cached;
        }
      }

      if (route.kind === "catalogue") {
        const head = isHead ? await env.PLACES.head(route.key) : null;
        if (isHead) {
          if (!head) return jsonError(404, "Catalogue not found");
          const h = baseHeaders("application/json; charset=utf-8", CATALOGUE_CACHE);
          h.set("ETag", head.httpEtag);
          h.set("Content-Length", String(head.size));
          if (etagMatches(ifNoneMatch, head.httpEtag)) return new Response(null, { status: 304, headers: h });
          return new Response(null, { status: 200, headers: h });
        }

        const obj = await env.PLACES.get(route.key);
        if (!obj) return jsonError(404, "Catalogue not found");
        const h = baseHeaders("application/json; charset=utf-8", CATALOGUE_CACHE);
        h.set("ETag", obj.httpEtag);
        h.set("Content-Length", String(obj.size));
        if (etagMatches(ifNoneMatch, obj.httpEtag)) {
          // Cancel body stream when returning 304 so no resources leak
          await obj.body.cancel();
          return new Response(null, { status: 304, headers: h });
        }
        const response = new Response(obj.body, { status: 200, headers: h });
        ctx.waitUntil(cache.put(cacheKey, response.clone()));
        return response;
      }

      // Immutable binary pack / quick / looks / sheets
      if (isHead) {
        const meta = await env.PLACES.head(route.key);
        if (!meta) return jsonError(404, "Pack not found");
        const h = baseHeaders("application/octet-stream", IMMUTABLE_CACHE);
        h.set("Accept-Ranges", "bytes");
        h.set("Content-Length", String(meta.size));
        h.set("ETag", meta.httpEtag);
        if (etagMatches(ifNoneMatch, meta.httpEtag)) return new Response(null, { status: 304, headers: h });
        return new Response(null, { status: 200, headers: h });
      }

      if (rangeHeader) {
        const meta = await env.PLACES.head(route.key);
        if (!meta) return jsonError(404, "Pack not found");
        const parsed = parseSingleRange(rangeHeader, meta.size);
        if (parsed === "invalid" || parsed === "unsatisfiable") {
          const h = baseHeaders("application/json; charset=utf-8", "no-store");
          h.set("Content-Range", `bytes */${meta.size}`);
          return new Response(JSON.stringify({ error: "Range not satisfiable" }), { status: 416, headers: h });
        }
        const part = await env.PLACES.get(route.key, { range: { offset: parsed.offset, length: parsed.length } });
        if (!part) return jsonError(404, "Pack not found");
        const h = baseHeaders("application/octet-stream", IMMUTABLE_CACHE);
        h.set("Accept-Ranges", "bytes");
        h.set("Content-Range", `bytes ${parsed.offset}-${parsed.end}/${meta.size}`);
        h.set("Content-Length", String(parsed.length));
        h.set("ETag", part.httpEtag);
        return new Response(part.body, { status: 206, headers: h });
      }

      const obj = await env.PLACES.get(route.key);
      if (!obj) return jsonError(404, "Pack not found");
      const h = baseHeaders("application/octet-stream", IMMUTABLE_CACHE);
      h.set("Accept-Ranges", "bytes");
      h.set("Content-Length", String(obj.size));
      h.set("ETag", obj.httpEtag);
      if (etagMatches(ifNoneMatch, obj.httpEtag)) {
        await obj.body.cancel();
        return new Response(null, { status: 304, headers: h });
      }
      const response = new Response(obj.body, { status: 200, headers: h });
      ctx.waitUntil(cache.put(cacheKey, response.clone()));
      return response;
    } catch (err) {
      console.error(JSON.stringify({ event: "wx_places_error", message: err instanceof Error ? err.message : String(err) }));
      return jsonError(500, "Internal error");
    }
  },
} satisfies ExportedHandler<Env>;
