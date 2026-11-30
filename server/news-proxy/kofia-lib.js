// 자본시장 통계(금융투자협회 FreeSIS '한눈에 보는 자본시장통계') 공유 저장소.
// FreeSIS가 해외 IP(Cloudflare Worker 포함)를 막아 서버가 직접 못 받으므로, 한국 망에 있는 앱이 받은 자료를
// POST /kofia/stats 로 올리고 웹은 GET /kofia/stats 로 읽는다(펀드 순자산 /funds/aum 과 같은 방식). D1에 최신 1건만 둔다.
// 올리기는 앱 토큰이 있는 요청만 받고(웹 출처 요청은 거절), 알려진 필드만 다시 직렬화해 저장한다.

const MAX_BODY = 256 * 1024;
const MIN_GAP_MS = 60 * 1000;
const MAX_GROUPS = 4;
const MAX_SECTIONS = 20;
const MAX_ITEMS = 60;

const json = (data, status = 200, extra = {}) =>
  new Response(JSON.stringify(data), { status, headers: { "Content-Type": "application/json; charset=utf-8", ...extra } });

let ready = null;
async function ensure(db) {
  ready ||= db
    .prepare("CREATE TABLE IF NOT EXISTS kofia_stats (id INTEGER PRIMARY KEY, body TEXT NOT NULL, generated_at TEXT, uploaded_at INTEGER)")
    .run()
    .catch((e) => {
      ready = null;
      throw e;
    });
  await ready;
}

const str = (v, max) => String(v ?? "").trim().slice(0, max);
const numOrNull = (v) => (typeof v === "number" && Number.isFinite(v) ? v : null);

/** 올라온 본문을 검증하고 정리한다. 반환: { ok, body, generatedAt } 또는 { ok:false, status, error }. */
export function validateKofia(obj, now = Date.now()) {
  const bad = (error) => ({ ok: false, status: 400, error });
  if (!obj || typeof obj !== "object" || !Array.isArray(obj.groups)) return bad("모양이 올바르지 않습니다.");
  if (obj.groups.length < 1 || obj.groups.length > MAX_GROUPS) return bad("구분 수가 올바르지 않습니다.");
  let count = 0;
  const groups = [];
  for (const g of obj.groups) {
    if (!g || !Array.isArray(g.sections) || g.sections.length < 1 || g.sections.length > MAX_SECTIONS) return bad("소제목 수가 올바르지 않습니다.");
    const sections = [];
    for (const s of g.sections) {
      if (!s || !Array.isArray(s.items) || s.items.length < 1 || s.items.length > MAX_ITEMS) return bad("항목 수가 올바르지 않습니다.");
      const items = s.items.map((i) => ({
        key: str(i?.key, 200), name: str(i?.name, 100), value: str(i?.value, 40),
        change: numOrNull(i?.change), changeText: str(i?.changeText, 40) || "0",
      }));
      if (items.some((i) => !i.key || !i.name || !i.value)) return bad("항목이 올바르지 않습니다.");
      count += items.length;
      sections.push({ title: str(s.title, 100), asOf: str(s.asOf, 20), unit: str(s.unit, 40), items });
    }
    groups.push({ title: str(g.title, 40), sections });
  }
  if (count < 10) return bad("항목이 너무 적습니다.");
  // 올린 시각은 서버 시계로 정한다(클라이언트 값을 믿지 않는다).
  const generatedAt = new Date(now).toISOString();
  return { ok: true, body: JSON.stringify({ generatedAt, source: "금융투자협회 종합통계 포털(앱이 기기에서 직접 수집)", groups }), generatedAt };
}

/** GET /kofia/stats, POST /kofia/stats. 앱 토큰·웹 출처 검사는 worker.js 가 먼저 한다. */
export async function handleKofia(request, env, fromWeb, now = Date.now()) {
  const db = env.DB;
  if (!db) return json({ error: "D1(DB) 바인딩이 연결되지 않았습니다." }, 503);
  await ensure(db);
  const row = await db.prepare("SELECT body, generated_at, uploaded_at FROM kofia_stats WHERE id = 1").first();
  if (request.method === "GET") {
    if (!row) return json({ error: "아직 올라온 자료가 없습니다." }, 404);
    return new Response(row.body, { headers: { "Content-Type": "application/json; charset=utf-8", "Cache-Control": "public, max-age=60" } });
  }
  if (request.method !== "POST") return new Response("Method Not Allowed", { status: 405 });
  if (fromWeb) return json({ error: "웹에서는 올릴 수 없습니다." }, 403);
  const text = await request.text();
  if (text.length > MAX_BODY) return json({ error: "본문이 너무 큽니다." }, 413);
  let obj;
  try {
    obj = JSON.parse(text);
  } catch {
    return json({ error: "JSON을 읽지 못했습니다." }, 400);
  }
  if (row && now - (row.uploaded_at || 0) < MIN_GAP_MS) return json({ stored: false, reason: "방금 올라온 자료가 있습니다." }, 429);
  const v = validateKofia(obj, now);
  if (!v.ok) return json({ error: v.error }, v.status);
  await db.prepare("INSERT OR REPLACE INTO kofia_stats (id, body, generated_at, uploaded_at) VALUES (1, ?, ?, ?)").bind(v.body, v.generatedAt, now).run();
  return json({ stored: true });
}
