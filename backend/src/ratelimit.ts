/**
 * Fixed-window limit per caller, in memory. Per Cloud Run instance, so the real ceiling is this times
 * the instance count: set max-instances accordingly. Enough to stop one device draining the model budget.
 */
export class RateLimiter {
  private hits = new Map<string, { n: number; until: number }>();
  private max: number;
  private windowMs: number;
  constructor(max: number, windowMs: number) { this.max = max; this.windowMs = windowMs; }

  take(key: string, now = Date.now()): boolean {
    const h = this.hits.get(key);
    if (!h || h.until <= now) {
      if (this.hits.size > 50_000) this.sweep(now);
      this.hits.set(key, { n: 1, until: now + this.windowMs });
      return true;
    }
    if (h.n >= this.max) return false;
    h.n++;
    return true;
  }

  private sweep(now: number) { for (const [k, v] of this.hits) if (v.until <= now) this.hits.delete(k); }
}
