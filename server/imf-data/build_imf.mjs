// IMF 간행물 최신 목록을 모아 imf.json 으로 저장한다. node server/imf-data/build_imf.mjs <출력폴더>
// imf.org 는 서버·데이터센터 접속을 막으므로(웹 Worker도 403), 먼저 imf.org 를 시도하고 안 되면 Crossref(IMF DOI 접두어 10.5089, 공개 API)에서 최신순으로 받는다.
import fs from "node:fs";
import path from "node:path";

const out = process.argv[2] || "out";
const UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0 Safari/537.36";
const decode = (s) => String(s || "").replace(/<[^>]+>/g, " ").replace(/&amp;/g, "&").replace(/&lt;/g, "<").replace(/&gt;/g, ">").replace(/&quot;/g, '"').replace(/&#0?39;|&apos;/g, "'").replace(/\s+/g, " ").trim();
const iso = (parts) => {
  const [y, m = 1, d = 1] = parts || [];
  return y ? `${y}-${String(m).padStart(2, "0")}-${String(d).padStart(2, "0")}` : null;
};

async function fromImf() {
  const res = await fetch("https://www.imf.org/en/publications/search", { headers: { "User-Agent": UA, Accept: "text/html" } });
  console.log("imf.org search:", res.status);
  if (!res.ok) throw new Error("imf.org " + res.status);
  const html = await res.text();
  const re = /<a\b[^>]*href="(\/en\/publications\/[^"/?#]+\/issues\/(\d{4})\/(\d{2})\/(\d{2})\/[^"]*)"[^>]*>([\s\S]*?)<\/a>/gi;
  const seen = new Set();
  const items = [];
  for (const m of html.matchAll(re)) {
    const url = new URL(m[1], "https://www.imf.org").href;
    const title = decode(m[5]);
    if (title.length < 4 || seen.has(url)) continue;
    seen.add(url);
    items.push({ title, url, date: `${m[2]}-${m[3]}-${m[4]}`, author: null });
  }
  if (!items.length) throw new Error("imf.org 목록 없음");
  return items;
}

async function fromCrossref() {
  const api = "https://api.crossref.org/works?filter=prefix:10.5089&sort=issued&order=desc&rows=1000&select=DOI,title,issued,URL,container-title,author,type";
  const res = await fetch(api, { headers: { "User-Agent": "imf-data-collector/1.0", Accept: "application/json" } });
  console.log("crossref:", res.status);
  if (!res.ok) throw new Error("crossref " + res.status);
  const today = new Date().toISOString().slice(0, 10);
  const items = [];
  const seen = new Set();
  for (const w of (await res.json()).message.items || []) {
    const title = decode((w.title || [])[0]);
    const date = iso(w.issued?.["date-parts"]?.[0]);
    const url = w.URL || (w.DOI ? "https://doi.org/" + w.DOI : null);
    if (!title || !date || !url || date > today || seen.has(url)) continue;
    // 국가 보고서·기술지원 보고서는 제목이 나라 이름뿐이라 금융 리포트로는 쓸모가 적어 뺀다.
    const series = (w["container-title"] || [])[0] || "";
    if (/country reports|technical assistance/i.test(series)) continue;
    seen.add(url);
    const authors = (w.author || []).map((a) => [a.given, a.family].filter(Boolean).join(" ") || a.name).filter(Boolean);
    items.push({ title, url, date, author: authors.slice(0, 3).join(", ") || null, series: series || null });
  }
  if (!items.length) throw new Error("crossref 목록 없음");
  return items;
}

let items = null;
let source = null;
for (const [name, fn] of [["imf.org", fromImf], ["crossref", fromCrossref]]) {
  try {
    items = await fn();
    source = name;
    break;
  } catch (e) {
    console.log("실패:", name, e.message);
  }
}
if (!items) {
  console.error("IMF 목록을 받지 못했습니다.");
  process.exit(1);
}
items.sort((a, b) => b.date.localeCompare(a.date));
fs.mkdirSync(out, { recursive: true });
fs.writeFileSync(path.join(out, "imf.json"), JSON.stringify({ updated: new Date().toISOString(), source, items: items.slice(0, 200) }));
console.log(`저장: ${source} ${Math.min(items.length, 200)}건, 최신 ${items[0].date} ${items[0].title}`);
for (const x of items.slice(0, 25)) console.log(" ", x.date, "|", x.series, "|", x.title.slice(0, 90));
