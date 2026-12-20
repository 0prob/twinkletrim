/**
 * Fixed-window limit per caller, in memory. Per Cloud Run instance, so the real ceiling is this times
 * the instance count: set max-instances accordingly. Enough to stop one device draining the model budget.
 */
export class RateLimiter {
  private hits = new Map<string, { n: number; until: number }>();
  private max: number;
  private windowMs: number;
  private maxKeys: number;
  constructor(max: number, windowMs: number, maxKeys = 50_000) {
    this.max = Math.max(0, max);
    this.windowMs = windowMs;
    this.maxKeys = maxKeys;
  }

  take(key: string, now = Date.now()): boolean {
    if (this.max === 0) return false;
    const h = this.hits.get(key);
    if (!h || h.until <= now) {
      if (this.hits.size >= this.maxKeys) {
        this.sweep(now);
        while (this.hits.size >= this.maxKeys) this.hits.delete(this.hits.keys().next().value!);
      }
      this.hits.delete(key);
      this.hits.set(key, { n: 1, until: now + this.windowMs });
      return true;
    }
    if (h.n >= this.max) return false;
    h.n++;
    return true;
  }

  private sweep(now: number) { for (const [k, v] of this.hits) if (v.until <= now) this.hits.delete(k); }
}
