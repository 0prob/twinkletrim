import { test } from "node:test";
import assert from "node:assert/strict";
import { MemoryStore, ResultCache, keyFor, normalizeAddress, type Store } from "./cache.ts";

test("a stored result is reused and the budget is only charged on a miss", async () => {
  const c = new ResultCache([new MemoryStore()]);
  let calls = 0, charged = 0;
  const get = () => c.get("record", "k", async () => { calls++; return { floors: 2 }; }, () => { charged++; });
  assert.deepEqual(await get(), { floors: 2 });
  assert.deepEqual(await get(), { floors: 2 });
  assert.equal(calls, 1);
  assert.equal(charged, 1);
});

test("a missing record (null) is cached too", async () => {
  const c = new ResultCache([new MemoryStore()]);
  let calls = 0;
  for (let i = 0; i < 3; i++) assert.equal(await c.get("record", "k", async () => { calls++; return null; }), null);
  assert.equal(calls, 1);
});

test("failures are not cached and concurrent callers share one call", async () => {
  const c = new ResultCache([new MemoryStore()]);
  await assert.rejects(c.get("facade", "k", async () => { throw new Error("busy"); }));
  let calls = 0;
  const slow = () => c.get("facade", "k", async () => { calls++; await new Promise((r) => setTimeout(r, 10)); return "ok"; });
  assert.deepEqual(await Promise.all([slow(), slow(), slow()]), ["ok", "ok", "ok"]);
  assert.equal(calls, 1);
});

test("entries expire, and an over-budget miss throws without calling", async () => {
  let now = 0;
  const c = new ResultCache([new MemoryStore()], () => now);
  let calls = 0;
  await c.get("record", "k", async () => { calls++; return 1; });
  now = 91 * 86_400_000;
  await assert.rejects(c.get("record", "k", async () => { calls++; return 2; }, () => { throw new Error("429"); }));
  assert.equal(calls, 1);
});

test("a slower tier's hit warms the faster tier, and a broken tier is skipped", async () => {
  const fast = new MemoryStore();
  const slow = new MemoryStore();
  await slow.set("k", { value: "\"cached\"", expires: Date.now() + 1000 });
  const broken: Store = { get: async () => { throw new Error("down"); }, set: async () => { throw new Error("down"); } };
  const c = new ResultCache([broken, fast, slow]);
  assert.equal(await c.get("facade", "k", async () => "fresh"), "cached");
  assert.ok(await fast.get("k"));
});

test("memory store evicts the least recently used entry", async () => {
  const m = new MemoryStore(2);
  const e = { value: "1", expires: Infinity };
  await m.set("a", e); await m.set("b", e);
  await m.get("a");
  await m.set("c", e);
  assert.ok(await m.get("a"));
  assert.equal(await m.get("b"), undefined);
});

test("addresses differing only in case or spacing share a key; punctuation is kept", () => {
  assert.equal(normalizeAddress("  12  Main St, Springfield "), "12 main st, springfield");
  assert.notEqual(normalizeAddress("12 Main St, Springfield"), normalizeAddress("12 Main St Springfield"));
  assert.equal(keyFor("record", "a"), keyFor("record", "a"));
  assert.notEqual(keyFor("facade", "ab", "c"), keyFor("facade", "a", "bc"));
});

test("corrupted cache entries are skipped and deleted instead of breaking requests", async () => {
  const mem = new MemoryStore();
  await mem.set("k", { value: "{not-json", expires: Date.now() + 60_000 });
  const c = new ResultCache([mem]);
  assert.deepEqual(await c.get("record", "k", async () => ({ ok: true })), { ok: true });
  assert.deepEqual(await c.get("record", "k", async () => ({ ok: false })), { ok: true });
});

test("expired entries are evicted from memory store", async () => {
  let now = 1000;
  const mem = new MemoryStore();
  await mem.set("k", { value: "1", expires: 2000 });
  const c = new ResultCache([mem], () => now);
  now = 3000;
  await assert.rejects(c.get("record", "k", async () => { throw new Error("fail"); }));
  assert.equal(await mem.get("k"), undefined);
});
