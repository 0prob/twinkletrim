import { createHash } from "node:crypto";
import type { CollectionReference, Timestamp } from "firebase-admin/firestore";

/**
 * Results already paid for (a RentCast record, an AI façade reading), kept so the same house never costs
 * twice: a shared design link opened by ten people makes one paid call, not ten.
 *
 * Two tiers: an in-memory LRU per Cloud Run instance, and Firestore (CACHE_STORE=firestore) so the cache
 * survives scale-to-zero and is shared by every instance. Only successful results are stored; a missing
 * property record (RentCast 404) is a success and is stored too.
 */
export type Kind = "record" | "facade";

interface Entry { value: string; expires: number }

export interface Store {
  get(key: string): Promise<Entry | undefined>;
  set(key: string, e: Entry): Promise<void>;
  delete?(key: string): Promise<void>;
}

export class MemoryStore implements Store {
  private map = new Map<string, Entry>();
  private max: number;
  constructor(max = 5000) { this.max = max; }
  async get(key: string) {
    const e = this.map.get(key);
    if (e) { this.map.delete(key); this.map.set(key, e); } // most recently used goes to the end
    return e;
  }
  async set(key: string, e: Entry) {
    this.map.delete(key);
    this.map.set(key, e);
    if (this.map.size > this.max) this.map.delete(this.map.keys().next().value!);
  }
  async delete(key: string) {
    this.map.delete(key);
  }
}

/**
 * Firestore collection `cache`, one document per key. Give the collection a TTL policy on `expiresAt`
 * (gcloud firestore fields ttls update expiresAt --collection-group=cache) so old entries delete themselves.
 */
export class FirestoreStore implements Store {
  private init: Promise<{ col: CollectionReference; Timestamp: typeof Timestamp }>;
  constructor(collection = "cache") {
    this.init = (async () => {
      const { initializeApp, getApps } = await import("firebase-admin/app");
      const { getFirestore, Timestamp } = await import("firebase-admin/firestore");
      if (getApps().length === 0) initializeApp();
      return { col: getFirestore().collection(collection), Timestamp };
    })();
  }
  async get(key: string) {
    const { col } = await this.init;
    const d = await col.doc(key).get();
    if (!d.exists) return undefined;
    const x = d.data();
    if (!x || typeof x.value !== "string" || typeof x.expiresAt?.toMillis !== "function") return undefined;
    return { value: x.value, expires: (x.expiresAt as Timestamp).toMillis() };
  }
  async set(key: string, e: Entry) {
    const { col, Timestamp } = await this.init;
    await col.doc(key).set({ value: e.value, expiresAt: Timestamp.fromMillis(e.expires) });
  }
}

const DAY = 86_400_000;

/**
 * How long a stored result stays valid. Property records barely change (a sale or remodel can update
 * stories or garage); a façade reading belongs to one exact photo, so it can't go stale, only be replaced
 * by a newer photo with a different key. A "no record" answer is kept shorter in case RentCast adds the house.
 */
export function ttlMs(kind: Kind, value: unknown): number {
  if (kind === "facade") return 365 * DAY;
  return value == null ? 30 * DAY : 90 * DAY;
}

/**
 * Case and spacing only: "12  Main St, Springfield" and "12 main st, springfield" are one key. Punctuation is
 * kept because RentCast parses on commas; the caller sends this exact string upstream, so a cache key always
 * names exactly the request that filled it (no two inputs RentCast reads differently can share an entry).
 */
export function normalizeAddress(a: string): string {
  return a.toLowerCase().replace(/\s+/g, " ").trim();
}

export function keyFor(kind: Kind, ...parts: string[]): string {
  const h = createHash("sha256");
  for (const p of parts) h.update(p).update("\u0000");
  return kind + "_" + h.digest("hex");
}

export class ResultCache {
  private stores: Store[];
  private now: () => number;
  private inflight = new Map<string, Promise<unknown>>();
  hits = 0;
  misses = 0;
  constructor(stores: Store[], now = () => Date.now()) { this.stores = stores; this.now = now; }

  /**
   * The stored value for [key], or the result of [compute] (stored on success). Concurrent callers for the
   * same key share one [compute]. [onMiss] runs only when a paid call is about to happen, so a budget
   * check there doesn't count cache hits. A store that fails is skipped: the cache never breaks a request.
   */
  async get<T>(kind: Kind, key: string, compute: () => Promise<T>, onMiss: () => void = () => {}): Promise<T> {
    const running = this.inflight.get(key);
    if (running) return running as Promise<T>;
    for (let i = 0; i < this.stores.length; i++) {
      const e = await this.stores[i].get(key).catch(() => undefined);
      if (!e) continue;
      if (e.expires <= this.now()) {
        await this.stores[i].delete?.(key).catch(() => {});
        continue;
      }
      let parsed: T;
      try {
        parsed = JSON.parse(e.value) as T;
      } catch {
        await this.stores[i].delete?.(key).catch(() => {});
        continue;
      }
      this.hits++;
      for (let j = 0; j < i; j++) await this.stores[j].set(key, e).catch(() => {}); // warm the faster tiers
      return parsed;
    }
    const runningAfterStores = this.inflight.get(key);
    if (runningAfterStores) return runningAfterStores as Promise<T>;
    onMiss();
    this.misses++;
    const p = compute().then(async (v) => {
      const e = { value: JSON.stringify(v ?? null), expires: this.now() + ttlMs(kind, v) };
      await Promise.all(this.stores.map((s) => s.set(key, e).catch((err) => console.warn("cache write failed:", (err as Error).message))));
      return v;
    }).finally(() => this.inflight.delete(key));
    this.inflight.set(key, p);
    return p;
  }
}

export function cacheFromEnv(env = process.env): ResultCache {
  const n = Number(env.CACHE_MEMORY_ENTRIES);
  const max = Number.isInteger(n) && n > 0 ? n : 5000;
  const stores: Store[] = [new MemoryStore(max)];
  if (env.CACHE_STORE === "firestore") stores.push(new FirestoreStore());
  return new ResultCache(stores);
}
