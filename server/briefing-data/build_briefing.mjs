// AI 시황 요약 생성기. 하루 두 번(07시 아침판=전일 한국+미국 마감, 13시 장중판=국내 증시만) 돌려
// briefing-data 브랜치에 briefing.json을 올린다. 웹·앱은 이 파일을 raw.githubusercontent.com에서 읽는다.
// 사용법: node build_briefing.mjs <out_dir> <prev_dir> <morning|noon>
// 필요: 환경변수 ANTHROPIC_API_KEY (없으면 아무것도 쓰지 않고 정상 종료한다).
import { mkdirSync, readFileSync, writeFileSync, existsSync } from "node:fs";

const [OUT = "out", PREV = "/tmp/prev", EDITION_ARG] = process.argv.slice(2);
const KEY = process.env.ANTHROPIC_API_KEY;
const MODEL = process.env.BRIEFING_MODEL || "claude-sonnet-5-5";

const kst = new Date(Date.now() + 9 * 3600e3);
const edition = EDITION_ARG === "morning" || EDITION_ARG === "noon" ? EDITION_ARG : kst.getUTCHours() < 10 ? "morning" : "noon";
const pad = (n) => String(n).padStart(2, "0");
const today = `${kst.getUTCFullYear()}-${pad(kst.getUTCMonth() + 1)}-${pad(kst.getUTCDate())}`;
const nowKst = `${today} ${pad(kst.getUTCHours())}:${pad(kst.getUTCMinutes())}`;
const dow = ["일", "월", "화", "수", "목", "금", "토"][kst.getUTCDay()];

if (!KEY) { console.log("ANTHROPIC_API_KEY 없음 — 건너뜀"); process.exit(0); }

const common = `오늘은 ${today}(${dow}) KST ${nowKst}입니다. 웹 검색으로 실제 보도·시세를 확인해 아래 JSON만 출력하세요(설명·마크다운 금지).
규칙: 확인하지 못한 수치는 지어내지 말고 해당 항목을 빼세요. 한국 증시가 휴장이면 직전 영업일 기준이라고 밝히세요. 문장은 짧은 존댓말("~했습니다"). 투자 권유·전망 단정은 금지.
issues: 증시와 무관하게 사회적으로 이슈가 된 사건·이벤트 3건(제목, 기사 URL, 매체명). 사건·사고는 사실관계를 단정하지 말고 보도된 제목 위주로, 반드시 검색으로 확인한 실제 기사 URL만 쓰세요. 증시·경제 뉴스는 제외.`;
const spec = edition === "morning"
  ? `[아침판] 전 영업일 한국 증시 마감과 미국 증시 마감을 요약합니다.
{"title":"AI 시황 요약 · 아침판","basis":"11/30 마감 기준 형식","indices":[{"name":"코스피","value":"5,221.17","change":"+6.21%","dir":"up|down|flat"},{"name":"코스닥",...},{"name":"원/달러",...},{"name":"S&P500",...},{"name":"나스닥",...}],"bullets":["국내: …","수급: 코스피 외국인·기관·개인 순매수/순매도(조·억원)","미국: …","환율: …"],"issues":[{"title":"","url":"","source":""}]}`
  : `[장중판] 국내 증시(코스피·코스닥)만 다룹니다. 미국·해외 지표는 쓰지 마세요. 지금 시각까지의 당일 흐름을 요약합니다.
{"title":"AI 시황 요약 · 국내 장중판","basis":"13:00 기준 국내 증시","indices":[{"name":"코스피","value":"","change":"","dir":"up|down|flat"},{"name":"코스닥",...},{"name":"원/달러",...}],"bullets":["지수: 시가·장중 고저 흐름","수급: 개인·외국인·기관 순매수/순매도","업종: 강세·약세 업종","점검: 확인할 포인트 한 줄"],"issues":[{"title":"","url":"","source":""}]}`;

async function call(messages) {
  const res = await fetch("https://api.anthropic.com/v1/messages", {
    method: "POST",
    headers: { "x-api-key": KEY, "anthropic-version": "2023-06-01", "content-type": "application/json" },
    body: JSON.stringify({ model: MODEL, max_tokens: 3000, messages, tools: [{ type: "web_search_20250305", name: "web_search", max_uses: 10, user_location: { type: "approximate", country: "KR", timezone: "Asia/Seoul" } }] }),
    signal: AbortSignal.timeout(240000),
  });
  if (!res.ok) throw new Error("Anthropic API " + res.status);
  return res.json();
}

const messages = [{ role: "user", content: common + "\n\n" + spec }];
let data, urls = new Set(), text = "";
for (let i = 0; i < 4; i++) { // pause_turn이면 이어서 진행
  data = await call(messages);
  for (const b of data.content || []) {
    if (b.type === "web_search_tool_result" && Array.isArray(b.content)) for (const r of b.content) if (r.url) urls.add(r.url);
    if (b.type === "text") text += b.text;
  }
  if (data.stop_reason !== "pause_turn") break;
  messages.push({ role: "assistant", content: data.content });
}
const m = text.match(/\{[\s\S]*\}/);
if (!m) throw new Error("JSON 응답 없음");
const j = JSON.parse(m[0]);

const s = (v, n) => String(v ?? "").trim().slice(0, n);
const clean = {
  edition,
  title: s(j.title, 40) || (edition === "morning" ? "AI 시황 요약 · 아침판" : "AI 시황 요약 · 국내 장중판"),
  basis: s(j.basis, 60),
  generatedAt: new Date().toISOString(),
  generatedKst: nowKst,
  model: MODEL,
  indices: (Array.isArray(j.indices) ? j.indices : []).slice(0, 6).map((x) => ({ name: s(x.name, 12), value: s(x.value, 14), change: s(x.change, 14), dir: ["up", "down"].includes(x.dir) ? x.dir : "flat" })).filter((x) => x.name && x.value),
  bullets: (Array.isArray(j.bullets) ? j.bullets : []).slice(0, 5).map((x) => s(x, 200)).filter(Boolean),
  // 검색 결과에 실제로 나온 주소만 싣는다(모델이 지어낸 링크 차단).
  issues: (Array.isArray(j.issues) ? j.issues : []).filter((x) => /^https:\/\//.test(x?.url || "") && urls.has(x.url)).slice(0, 3).map((x) => ({ title: s(x.title, 90), url: x.url, source: s(x.source, 20) })),
};
if (clean.bullets.length < 2 || clean.indices.length < 1) throw new Error("요약 항목 부족 — 갱신하지 않음");

let prev = {};
try { prev = JSON.parse(readFileSync(PREV + "/briefing.json", "utf8")); } catch {}
const out = { updatedAt: clean.generatedAt, morning: prev.morning || null, noon: prev.noon || null };
out[edition] = clean;
mkdirSync(OUT, { recursive: true });
writeFileSync(OUT + "/briefing.json", JSON.stringify(out));
console.log(`OK ${edition}: indices ${clean.indices.length}, bullets ${clean.bullets.length}, issues ${clean.issues.length}`);
