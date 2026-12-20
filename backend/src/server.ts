import { createServer, type IncomingMessage, type ServerResponse } from "node:http";
import { readFile } from "node:fs/promises";
import { readers, ReaderError } from "./readers.ts";
import { verifyAppCheck } from "./appcheck.ts";
import { RateLimiter } from "./ratelimit.ts";
import { cacheFromEnv, keyFor, normalizeAddress } from "./cache.ts";

/**
 * Three narrow endpoints, no general proxy (docs/BACKEND_DESIGN.md):
 *   GET  /v1/catalog          the live decor catalog (public, cacheable)
 *   POST /v1/facade/analyze   {image: base64 JPEG, context} -> FacadeAnalysis    (App Check)
 *   POST /v1/property/record  {address} -> RentCast property record              (App Check)
 */
const PORT = Number(process.env.PORT ?? 8080);
const CATALOG_PATH = process.env.CATALOG_PATH ?? "catalog/decor_catalog.json";
const MAX_IMAGE_BYTES = 3_000_000; // the app sends ≤1280 px JPEGs, well under this
const facadeLimit = new RateLimiter(Number(process.env.FACADE_PER_HOUR ?? 20), 3600_000);
const recordLimit = new RateLimiter(Number(process.env.RECORD_PER_HOUR ?? 30), 3600_000);
// A ceiling for the whole instance, so many devices (or forged identities) together can't run up the model bill.
const facadeTotal = new RateLimiter(Number(process.env.FACADE_TOTAL_PER_HOUR ?? 600), 3600_000);
const recordTotal = new RateLimiter(Number(process.env.RECORD_TOTAL_PER_HOUR ?? 300), 3600_000);
const chain = readers();
const cache = cacheFromEnv();
const tooMany = () => new ReaderError("Too many requests — try again later", 429);

function send(res: ServerResponse, status: number, body: unknown, headers: Record<string, string> = {}) {
  const text = typeof body === "string" ? body : JSON.stringify(body);
  res.writeHead(status, { "content-type": "application/json; charset=utf-8", ...headers });
  res.end(text);
}

async function json(req: IncomingMessage, limit: number): Promise<Record<string, unknown>> {
  const chunks: Buffer[] = [];
  let size = 0;
  for await (const c of req) {
    size += (c as Buffer).length;
    if (size > limit) throw new ReaderError("Request too large", 413);
    chunks.push(c as Buffer);
  }
  try { return JSON.parse(Buffer.concat(chunks).toString("utf8")); } catch { throw new ReaderError("Bad JSON", 400); }
}

/**
 * Who is calling, for rate limits: the App Check app id plus the client address. Only the right-most
 * X-Forwarded-For entry is trusted: Cloud Run's front end appends the real client address there, while
 * anything to its left was sent by the client and can be forged to dodge the limit.
 */
export function caller(xff: string | undefined, socketAddr: string | undefined, appId: string): string {
  const parts = xff?.split(",").map((p) => p.trim()).filter(Boolean);
  return appId + "|" + (parts?.[parts.length - 1] ?? socketAddr ?? "?");
}

async function analyze(body: Record<string, unknown>) {
  const image = typeof body.image === "string" ? body.image : "";
  const context = typeof body.context === "string" ? body.context.slice(0, 500) : "";
  if (!image || image.length * 0.75 > MAX_IMAGE_BYTES) throw new ReaderError("Missing or oversized image", 400);
  if (chain.length === 0) throw new ReaderError("Photo reading is not configured", 503);
  // Same photo + same property data = same reading: a share link's viewers reuse the first one.
  return cache.get("facade", keyFor("facade", image, context), () => readFacade(image, context),
    () => { if (!facadeTotal.take("all")) throw tooMany(); });
}

async function readFacade(image: string, context: string) {
  let last: unknown;
  for (const r of chain) {
    try { return { reader: r.name, analysis: await r.analyze(image, context) }; } catch (e) { last = e; console.warn(`${r.name} failed:`, (e as Error).message); }
  }
  throw last instanceof ReaderError ? last : new ReaderError("Photo reading failed", 502);
}

async function record(body: Record<string, unknown>) {
  const key = process.env.RENTCAST_API_KEY;
  if (!key) throw new ReaderError("Property records are not configured", 503);
  const address = typeof body.address === "string" ? body.address.trim().slice(0, 200) : "";
  if (address.length < 5) throw new ReaderError("Missing address", 400);
  return cache.get("record", keyFor("record", normalizeAddress(address)), () => fetchRecord(key, address),
    () => { if (!recordTotal.take("all")) throw tooMany(); });
}

async function fetchRecord(key: string, address: string) {
  const r = await fetch("https://api.rentcast.io/v1/properties?address=" + encodeURIComponent(address), {
    headers: { "X-Api-Key": key, accept: "application/json" }, signal: AbortSignal.timeout(10_000),
  });
  if (r.status === 404) return null;
  if (!r.ok) throw new ReaderError("Property records error " + r.status, 502);
  const list = (await r.json()) as Record<string, any>[];
  const p = list[0];
  if (!p) return null;
  // Only the fields the app uses: no owner names, sale history or tax data leave the server.
  const f = p.features ?? {};
  return {
    sqft: p.squareFootage ?? null, yearBuilt: p.yearBuilt ?? null, propertyType: p.propertyType ?? null,
    floors: f.floorCount ?? null, architecture: f.architectureType ?? null, roofType: f.roofType ?? null,
    exterior: f.exteriorType ?? null, garage: typeof f.garage === "boolean" ? f.garage : null,
  };
}

export const server = createServer(async (req, res) => {
  const url = new URL(req.url ?? "/", "http://x");
  try {
    if (req.method === "GET" && url.pathname === "/healthz") return send(res, 200, { ok: true, cache: { hits: cache.hits, misses: cache.misses } });
    if (req.method === "GET" && url.pathname === "/v1/catalog") {
      return send(res, 200, await readFile(CATALOG_PATH, "utf8"), { "cache-control": "public, max-age=3600" });
    }
    if (req.method === "POST" && (url.pathname === "/v1/facade/analyze" || url.pathname === "/v1/property/record")) {
      const app = await verifyAppCheck(req.headers["x-firebase-appcheck"] as string | undefined);
      if (!app) return send(res, 401, { error: "Unverified app" });
      const facade = url.pathname === "/v1/facade/analyze";
      const who = caller(req.headers["x-forwarded-for"] as string | undefined, req.socket.remoteAddress, app);
      // Per-device limit on every call; the instance-wide budget (facadeTotal/recordTotal) only on cache misses.
      if (!(facade ? facadeLimit : recordLimit).take(who)) throw tooMany();
      const body = await json(req, facade ? MAX_IMAGE_BYTES * 1.4 : 4096);
      return send(res, 200, facade ? await analyze(body) : { record: await record(body) });
    }
    send(res, 404, { error: "Not found" });
  } catch (e) {
    if (e instanceof ReaderError) return send(res, e.status, { error: e.message });
    console.error(e);
    send(res, 500, { error: "Server error" });
  }
});

if (process.argv[1] && import.meta.url.endsWith(process.argv[1].split("/").pop()!)) {
  server.listen(PORT, () => console.log(`twinkletrim backend on :${PORT} · readers: ${chain.map((r) => r.name).join(", ") || "none"}`));
}
