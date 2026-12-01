// AI 시황 요약 조립기. Claude 예약 작업(07:00·13:00 KST)이 쓴다. API 키·LLM 호출 없음.
// 사용법:
//   node build_briefing.mjs facts <morning|noon>            → 시세·수급 수치를 모아 JSON으로 출력(수치는 전부 여기서만 나온다)
//   node build_briefing.mjs build <morning|noon> <ai.json> <prev_dir> <out_dir>
//        ai.json = {"bullets":["…"], "issues":[{"title","url","source"}]} (문장·뉴스만 AI가 쓴다)
//        → facts를 다시 모아 수치 칩을 채우고, 직전 briefing.json에 합쳐 <out_dir>/briefing.json 으로 쓴다.
import { mkdirSync, readFileSync, writeFileSync } from "node:fs";
import { execFileSync } from "node:child_process";

const [CMD, EDITION, A3, A4, A5] = process.argv.slice(2);
const kst = new Date(Date.now() + 9 * 3600e3);
const pad = (n) => String(n).padStart(2, "0");
const today = `${kst.getUTCFullYear()}-${pad(kst.getUTCMonth() + 1)}-${pad(kst.getUTCDate())}`;
const nowKst = `${today} ${pad(kst.getUTCHours())}:${pad(kst.getUTCMinutes())}`;
// Node 내장 fetch는 실행 환경의 프록시를 따르지 않을 수 있어 curl로 읽는다(예약 작업·Actions 어디서든 동작).
const get = async (url) => JSON.parse(execFileSync("curl", ["-sS", "-f", "-m", "20", "--retry", "3", "--retry-all-errors", "-A", "Mozilla/5.0", url], { encoding: "utf8", maxBuffer: 8e6 }));
const num = (s) => Number(String(s).replace(/,/g, ""));
const fmt = (v, d = 2) => v.toLocaleString("en-US", { minimumFractionDigits: d, maximumFractionDigits: d });
const dirOf = (c) => (c > 0 ? "up" : c < 0 ? "down" : "flat");
const pct = (p) => (p > 0 ? "+" : p < 0 ? "−" : "") + Math.abs(p).toFixed(2) + "%";

async function krIndex(code, name) {
  const d = await get(`https://m.stock.naver.com/api/index/${code}/basic`);
  const sign = ["4", "5"].includes(d.compareToPreviousPrice?.code) ? -1 : ["1", "2"].includes(d.compareToPreviousPrice?.code) ? 1 : 0;
  const value = num(d.closePrice), change = sign * num(d.compareToPreviousClosePrice), p = sign * num(d.fluctuationsRatio);
  return { name, value: fmt(value), change: pct(p), dir: dirOf(sign), raw: { value, change, pct: p }, status: d.marketStatus, tradedAt: d.localTradedAt };
}
async function yahoo(sym, name, d = 2) {
  const r = (await get(`https://query1.finance.yahoo.com/v8/finance/chart/${encodeURIComponent(sym)}?range=7d&interval=1d`)).chart.result[0];
  const closes = r.indicators.quote[0].close.map((v, i) => [r.timestamp[i], v]).filter(([, v]) => v != null);
  const [t1, last] = closes[closes.length - 1], prev = closes.length > 1 ? closes[closes.length - 2][1] : r.meta.chartPreviousClose;
  const change = last - prev, p = (change / prev) * 100;
  return { name, value: fmt(last, d), change: sym === "KRW=X" ? (change > 0 ? "+" : change < 0 ? "−" : "") + Math.abs(change).toFixed(1) : pct(p), dir: dirOf(change), raw: { value: last, change, pct: p }, date: new Date((t1 + 9 * 3600) * 1000).toISOString().slice(0, 10) };
}
async function investors(market) {
  const d = (await get(`https://m.stock.naver.com/front-api/market/investorTrend?marketType=${market}&tradeType=KRX&periodType=DAILY`)).result;
  const o = { date: d.toDate };
  for (const it of d.items) o[it.investorType] = it.netBuyAmount; // 원
  return o;
}
const jo = (won) => (won / 1e12 >= 1 || won / 1e12 <= -1) ? `${won >= 0 ? "+" : "−"}${Math.abs(won / 1e12).toFixed(2)}조원` : `${won >= 0 ? "+" : "−"}${Math.round(Math.abs(won) / 1e8).toLocaleString("en-US")}억원`;

// 오늘의 이슈 후보: 네이트뉴스 사회 일간 랭킹 상위 기사(제목·주소). AI는 이 중에서만 고르고, 제목은 원문 그대로 쓴다.
async function newsCandidates() {
  let buf;
  for (let i = 0; i < 4 && !buf; i++) { // 네이트 서버가 가끔 연결을 끊어 몇 번 다시 시도한다
    try { buf = execFileSync("curl", ["-sS", "-f", "-m", "20", "-L", "-A", "Mozilla/5.0", "https://news.nate.com/rank/interest?sc=soc&p=day"], { maxBuffer: 8e6, stdio: ["ignore", "pipe", "ignore"] }); }
    catch { await new Promise((r) => setTimeout(r, 3000)); }
  }
  if (!buf) return [];
  const html = new TextDecoder("euc-kr").decode(buf);
  const seen = new Set(), out = [];
  for (const m of html.matchAll(/<a href="\/\/news\.nate\.com\/view\/(\d{8}n\d+)[^"]*"[^>]*>\s*([\s\S]*?)<\/a>/g)) {
    if (seen.has(m[1])) continue;
    // 제목은 <strong class="tit"> 또는 <h2 class="tit">에 있고, 없으면 링크 텍스트 첫머리를 쓴다.
    const t = (/<(?:strong|h2)[^>]*>([\s\S]*?)<\/(?:strong|h2)>/.exec(m[2])?.[1] ?? m[2]).replace(/<[^>]+>/g, " ").replace(/&quot;/g, '"').replace(/&amp;/g, "&").replace(/&#39;|&apos;/g, "'").replace(/\s+/g, " ").trim();
    if (t.length < 10 || /^\d{2}-\d{2}/.test(t)) continue;
    seen.add(m[1]);
    out.push({ title: t.slice(0, 90), url: `https://news.nate.com/view/${m[1]}`, source: "네이트뉴스" });
    if (out.length >= 30) break;
  }
  return out;
}

async function facts(edition) {
  const [kospi, kosdaq, krw] = await Promise.all([krIndex("KOSPI", "코스피"), krIndex("KOSDAQ", "코스닥"), yahoo("KRW=X", "원/달러", 1)]);
  const inv = await investors("KOSPI").catch(() => null), invQ = await investors("KOSDAQ").catch(() => null);
  const tradedDay = kospi.tradedAt.slice(0, 10);
  const f = { edition, generatedKst: nowKst, krTradedDay: tradedDay, krStatus: kospi.status, kospi, kosdaq, krw, investors: { kospi: inv, kosdaq: invQ } };
  if (inv) f.investorsText = `코스피 외국인 ${jo(inv.foreigner)}, 개인 ${jo(inv.individual)}, 기관 ${jo(inv.organization)} (${inv.date} 기준)`;
  if (edition === "morning") {
    const [spx, ndx, dji] = await Promise.all([yahoo("^GSPC", "S&P500"), yahoo("^IXIC", "나스닥"), yahoo("^DJI", "다우", 2)]);
    f.us = { spx, ndx, dji };
  }
  // 장중판은 오늘 국내장이 열린 날에만 만든다(휴장이면 건너뜀).
  f.newsCandidates = await newsCandidates().catch(() => []);
  f.skip = edition === "noon" && tradedDay !== today ? "국내 증시 휴장(오늘 거래 없음)" : null;
  return f;
}
const strip = ({ raw, status, tradedAt, date, ...x }) => x;

if (CMD === "facts") {
  console.log(JSON.stringify(await facts(EDITION), null, 1));
} else if (CMD === "build") {
  const edition = EDITION, ai = JSON.parse(readFileSync(A3, "utf8")), prevDir = A4, outDir = A5;
  const f = await facts(edition);
  if (f.skip) { console.log("SKIP " + f.skip); process.exit(0); }
  const s = (v, n) => String(v ?? "").trim().slice(0, n);
  const [m, d] = f.krTradedDay.slice(5).split("-");
  const indices = edition === "morning"
    ? [f.kospi, f.kosdaq, f.krw, f.us.spx, f.us.ndx].map(strip)
    : [f.kospi, f.kosdaq, f.krw].map(strip);
  const clean = {
    edition,
    title: edition === "morning" ? "AI 시황 요약 · 아침판" : "AI 시황 요약 · 국내 장중판",
    basis: edition === "morning" ? `${+m}/${+d} 마감 기준` : `${nowKst.slice(11)} 기준 · 국내 증시`,
    generatedAt: new Date().toISOString(),
    generatedKst: nowKst,
    indices,
    bullets: (Array.isArray(ai.bullets) ? ai.bullets : []).slice(0, 5).map((x) => s(x, 220)).filter(Boolean),
    // 이슈는 후보 목록에 실제로 있는 기사만 받고, 제목·매체는 원문 그대로 쓴다(AI가 제목을 바꾸거나 주소를 지어내지 못함).
    issues: (Array.isArray(ai.issues) ? ai.issues : []).map((x) => f.newsCandidates.find((c) => c.url === String(x?.url || "").replace(/\?.*$/, ""))).filter(Boolean).filter((x, i, a) => a.indexOf(x) === i).slice(0, 3),
  };
  if (clean.bullets.length < 2) throw new Error("요약 문장 부족 — 갱신하지 않음");
  let prev = {};
  try { prev = JSON.parse(readFileSync(prevDir + "/briefing.json", "utf8")); } catch {}
  const out = { updatedAt: clean.generatedAt, morning: prev.morning || null, noon: prev.noon || null };
  out[edition] = clean;
  mkdirSync(outDir, { recursive: true });
  writeFileSync(outDir + "/briefing.json", JSON.stringify(out));
  console.log(`OK ${edition}: indices ${clean.indices.length}, bullets ${clean.bullets.length}, issues ${clean.issues.length}`);
} else { console.error("사용법: facts|build"); process.exit(1); }
