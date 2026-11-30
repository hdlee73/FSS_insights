// node server/news-proxy/kofia-lib.test.mjs — 자본시장 통계 공유(/kofia/stats) 검증
import assert from "node:assert/strict";
import { handleKofia, validateKofia } from "./kofia-lib.js";

const item = (i) => ({ key: "펀드>규모>항목" + i, name: "항목" + i, value: "1,234", change: 5, changeText: "5", evil: "<script>" });
const sample = () => ({ groups: [{ title: "펀드", sections: [{ title: "규모", asOf: "26/11/27", unit: "억원", items: Array.from({ length: 12 }, (_, i) => item(i)) }] }] });

let v = validateKofia(sample(), 1000);
assert.ok(v.ok && !v.body.includes("evil"));
assert.equal(validateKofia({ groups: [] }).ok, false);
assert.equal(validateKofia({ groups: [{ title: "x", sections: [{ items: [item(1)] }] }] }).ok, false); // 항목 부족
assert.equal(validateKofia(null).ok, false);

let row = null;
const db = {
  prepare: (sql) => ({
    bind: (...a) => ({ async run() { row = { body: a[0], generated_at: a[1], uploaded_at: a[2] }; return {}; } }),
    async run() { return {}; },
    async first() { return row; },
  }),
};
const env = { DB: db };
const post = (o) => new Request("https://x/kofia/stats", { method: "POST", body: JSON.stringify(o) });
assert.equal((await handleKofia(new Request("https://x/kofia/stats"), env, true)).status, 404);
assert.equal((await handleKofia(post(sample()), env, true)).status, 403);
assert.equal((await handleKofia(post(sample()), env, false, 1_000_000)).status, 200);
assert.equal((await handleKofia(post(sample()), env, false, 1_000_100)).status, 429);
const g = await handleKofia(new Request("https://x/kofia/stats"), env, true);
assert.equal(g.status, 200);
assert.equal((await g.json()).groups[0].sections[0].items.length, 12);
console.log("kofia-lib ok");
