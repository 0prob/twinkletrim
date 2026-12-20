import { test } from "node:test";
import assert from "node:assert/strict";
import { RateLimiter } from "./ratelimit.ts";
import { looksLikeAnalysis, SCHEMA } from "./facade.ts";
import { caller } from "./server.ts";

test("rate limiter allows max per window, then resets", () => {
  const r = new RateLimiter(2, 1000);
  assert.equal(r.take("a", 0), true);
  assert.equal(r.take("a", 10), true);
  assert.equal(r.take("a", 20), false);
  assert.equal(r.take("b", 20), true);
  assert.equal(r.take("a", 1001), true);
});

test("schema requires every field the app parses", () => {
  const req = (SCHEMA as { required: string[] }).required;
  for (const k of ["houseVisible", "eaves", "rakes", "windows", "doors", "shrubs", "wallSpots", "notes"]) assert.ok(req.includes(k), k);
  assert.equal(looksLikeAnalysis({ houseVisible: true, eaves: [], windows: [], houseLeft: 0.1 }), true);
  assert.equal(looksLikeAnalysis({ houseVisible: true }), false);
});

test("rate-limit identity uses the proxy-appended address, not client-sent ones", () => {
  assert.equal(caller("6.6.6.6, 203.0.113.9", "10.0.0.1", "app"), "app|203.0.113.9");
  assert.equal(caller("1.1.1.1, 2.2.2.2, 203.0.113.9", undefined, "app"), "app|203.0.113.9");
  assert.equal(caller(undefined, "10.0.0.1", "app"), "app|10.0.0.1");
});

test("rate limiter bounds tracked keys even under unique-key floods", () => {
  const r = new RateLimiter(2, 60_000, 3);
  assert.equal(r.take("k1", 0), true);
  assert.equal(r.take("k2", 0), true);
  assert.equal(r.take("k3", 0), true);
  assert.equal(r.take("k4", 0), true); // evicts oldest (k1) rather than growing past maxKeys
  assert.equal(r.take("k4", 0), true);
  assert.equal(r.take("k4", 0), false);
});
