// FSS Insights 서버(Cloudflare Worker)
//  - /news    : 네이버 뉴스 검색 프록시. 네이버 키는 이 서버의 비밀값으로만 존재한다.
//  - /library : 자료실. 구글 드라이브의 공유 폴더 목록·파일을 읽기 전용으로 중계한다.
//  - /stats   : 국내 금융 통계(한국은행 ECOS). 키는 이 서버의 비밀값(ECOS_API_KEY)으로만 존재한다.
//  - /law     : 국가법령정보 Open API(DRF) 중계. 인증값(LAW_OC)은 이 서버의 비밀값으로만 존재한다.
//  - /dart    : 기업 개황 및 공시(DART). DART Open API(개황·최대주주·재무·정기/주요사항/기타 공시)를 중계한다. 인증키는 이 서버의 비밀값(DART_API_KEY)으로만 존재한다.
//  - /usage   : 익명 사용 통계(일일 핑) 수집, /admin 은 관리자 통계 화면(usage-lib.js).
//  - /fisis   : 금융통계정보시스템(FISIS) Open API 중계(금융회사 목록·총자산 순위·주요 경영정보). 인증키는 이 서버의 비밀값(FISIS_API_KEY)으로만 존재한다.
//  - /fetch   : 웹 버전 전용. 브라우저가 직접 못 읽는(CORS) 기관·시세 사이트를 허용 목록 안에서만 대신 읽는다(web-lib.js).
//  - /heatmap : 코스피·코스닥 시가총액 상위 150 히트맵 자료(NAVER 시총순 목록을 정리, 10초 캐시: heatmap-lib.js).
//  - /board   : 웹 익명게시판(D1 DB 공용). 공지 작성·글/댓글 강제 삭제는 ADMIN_TOKEN 으로 보호한다(board-lib.js).
// 웹 버전(fss-insights-web)은 앱 토큰을 숨길 수 없어서, 허용 출처(WEB_ORIGINS)에서 온 요청은 토큰 없이 받고 IP별 요청 수를 제한한다.
import fisisData from "./fisis-data.json";
import { usagePing, adminApi, adminPage, adminExclude, adminUser, adminTag } from "./usage-lib.js";
import { publicNotices, adminNotices, noticesPage } from "./notices-lib.js";
import { handleBoard } from "./board-lib.js";
import { adminCalls, recordCall } from "./calls-lib.js";
import { cacheControl, shared, snapOf, toResponse } from "./cache-lib.js";
import { company as dartCompany, corpCount, filings as dartFilings, finance as dartFinance, holders as dartHolders, redact as dartRedact, searchCorps, webSearchCorps, withDartClass } from "./dart-lib.js";
import { heatmap } from "./heatmap-lib.js";
import { handleFunds } from "./fund-lib.js";
import { handleKofia } from "./kofia-lib.js";
import { corsPreflight, proxyFetch, webAccess, withCors } from "./web-lib.js";
import { CLOSED, FISIS_SECTORS, buildMetrics, fetchTable, fisisFetch, num, rowsOf, specListNos, statementOf } from "./fisis-lib.js";

const NAVER = "https://openapi.naver.com/v1/search/news.json";
const DRIVE = "https://www.googleapis.com/drive/v3/files";
const FOLDER = "application/vnd.google-apps.folder";
// 구글 문서 형식은 내려받을 때 PDF/엑셀로 변환한다.
const EXPORTS = {
  "application/vnd.google-apps.document": ["application/pdf", ".pdf"],
  "application/vnd.google-apps.presentation": ["application/pdf", ".pdf"],
  "application/vnd.google-apps.spreadsheet": ["application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", ".xlsx"],
  "application/vnd.google-apps.drawing": ["application/pdf", ".pdf"],
};

const clamp = (value, min, max, fallback) => {
  const n = parseInt(value, 10);
  return Number.isFinite(n) ? Math.min(max, Math.max(min, n)) : fallback;
};
const json = (data, status = 200) =>
  new Response(JSON.stringify(data), { status, headers: { "Content-Type": "application/json; charset=utf-8" } });
const fail = (status, message) => json({ error: message }, status);
const ID = /^[A-Za-z0-9_-]{10,100}$/;

export default {
  async fetch(request, env, ctx) {
    const url = new URL(request.url);
    recordCall(env, ctx, request, url); // 경로별 호출 수 집계(calls-lib.js)
    // 웹 버전: 허용 출처의 요청만 토큰 없이 받고, 응답에 CORS 머리글을 붙인다.
    const web = webAccess(request, url, env);
    if (web) {
      if (request.method === "OPTIONS") return corsPreflight(web.origin);
      const blocked = await web.check();
      if (blocked) return withCors(blocked, web.origin);
      return withCors(await route(request, url, env, ctx, true), web.origin);
    }
    return route(request, url, env, ctx, false);
  },
};

async function route(request, url, env, ctx, fromWeb) {
  {
    // 관리자 통계 화면은 자체 토큰(ADMIN_TOKEN)으로 보호한다(앱 토큰과 별개).
    if (url.pathname === "/admin" && request.method === "GET") return adminPage();
    if (url.pathname === "/admin/api" && request.method === "GET") {
      try {
        return await adminApi(request, url, env);
      } catch (e) {
        return fail(502, `통계 조회 오류: ${e.message}`);
      }
    }
    if (url.pathname === "/admin/user" && request.method === "GET") {
      try {
        return await adminUser(request, url, env);
      } catch (e) {
        return fail(502, `접속자 조회 오류: ${e.message}`);
      }
    }
    if (url.pathname === "/admin/exclude" && request.method === "POST") {
      try {
        return await adminExclude(request, env);
      } catch (e) {
        return fail(502, `제외 목록 오류: ${e.message}`);
      }
    }
    if (url.pathname === "/admin/tag" && request.method === "POST") {
      try {
        return await adminTag(request, env);
      } catch (e) {
        return fail(502, `태그 처리 오류: ${e.message}`);
      }
    }
    if (url.pathname === "/admin/calls" && request.method === "GET") {
      try {
        return await adminCalls(request, url, env);
      } catch (e) {
        return fail(502, `호출 수 조회 오류: ${e.message}`);
      }
    }
    if (url.pathname === "/admin/notices" && request.method === "GET") return noticesPage();
    if (url.pathname === "/admin/notices/api") {
      try {
        return await adminNotices(request, env);
      } catch (e) {
        return fail(502, `공지 처리 오류: ${e.message}`);
      }
    }
    // 익명게시판(board-lib.js). 웹에서 토큰 없이 쓰고, 공지 작성·삭제는 ADMIN_TOKEN(X-Admin-Token)으로 보호한다.
    // /board 는 WEB_PATHS 밖이라 CORS(DELETE, X-Admin-Token 포함)를 board-lib 이 직접 붙인다.
    if (url.pathname.startsWith("/board/")) {
      try {
        return await handleBoard(request, env);
      } catch (e) {
        return fail(502, `게시판 오류: ${e.message}`);
      }
    }
    if (!fromWeb && (!env.APP_TOKEN || request.headers.get("X-App-Token") !== env.APP_TOKEN)) {
      return new Response("Unauthorized", { status: 401 });
    }
    if (url.pathname === "/fetch" && fromWeb) {
      try {
        return await proxyFetch(request, url, ctx);
      } catch (e) {
        return fail(502, `사이트 읽기 오류: ${e.message}`);
      }
    }
    // 펀드 순자산 공유(fund-lib.js): 앱이 한국 망에서 받은 자료를 올리고(앱 토큰), 웹·앱이 읽는다.
    if (url.pathname === "/funds/aum" && (request.method === "GET" || request.method === "POST")) {
      try {
        return await handleFunds(request, env, fromWeb);
      } catch (e) {
        return fail(502, "펀드 자료 오류");
      }
    }
    // 자본시장 통계(금투협) 공유(kofia-lib.js): 앱이 한국 망에서 받은 자료를 올리고, 웹이 읽는다.
    if (url.pathname === "/kofia/stats" && (request.method === "GET" || request.method === "POST")) {
      try {
        return await handleKofia(request, env, fromWeb);
      } catch (e) {
        return fail(502, "자본시장 통계 자료 오류");
      }
    }
    if (url.pathname === "/heatmap" && request.method === "GET") {
      try {
        return await heatmap(url, ctx);
      } catch (e) {
        return fail(502, "시총 자료를 읽지 못했습니다.");
      }
    }
    if (url.pathname === "/notices" && request.method === "GET") {
      try {
        // 모든 사용자에게 같은 공용 자료: 30초 동안 인스턴스 안에서 공유한다(관리자가 공지를 바꿔도 곧 반영).
        return toResponse(await shared("notices", 30000, async () => snapOf(await publicNotices(env))));
      } catch (e) {
        return json({ notices: [] });
      }
    }
    if (url.pathname === "/usage/ping" && request.method === "POST") {
      try {
        return await usagePing(request, env);
      } catch (e) {
        return fail(502, "통계 저장 오류");
      }
    }
    if (url.pathname === "/news" && request.method === "GET") return withMoveNotice(await news(url, env, ctx), request, url);
    if (url.pathname === "/stats" && request.method === "GET") {
      try {
        return await stats(url, env, ctx);
      } catch (e) {
        return fail(502, `통계 서버 오류: ${e.message}`);
      }
    }
    if (url.pathname.startsWith("/fisis/") && request.method === "GET") {
      try {
        return await fisis(url, env);
      } catch (e) {
        return fail(502, e.message || "FISIS 서버 오류");
      }
    }
    if (url.pathname.startsWith("/dart/") && request.method === "GET") {
      try {
        return await dart(url, env);
      } catch (e) {
        return fail(e.status || 502, dartRedact(e.message) || "DART 서버 오류");
      }
    }
    if (url.pathname.startsWith("/law/") && request.method === "GET") {
      try {
        return await law(url, env, ctx);
      } catch (e) {
        return fail(502, `법령 서버 오류: ${e.message}`);
      }
    }
    if (url.pathname.startsWith("/library") && request.method === "GET") {
      try {
        return await library(url, env);
      } catch (e) {
        return fail(502, `자료실 서버 오류: ${e.message}`);
      }
    }
    return new Response("Not found", { status: 404 });
  }
}

// 국가법령정보 공동활용 Open API(DRF) 중계. OC 인증값은 이 서버의 비밀값(LAW_OC)으로만 존재하고, 앱이 보낸 OC는 버린다.
const LAW_ORIGIN = "https://www.law.go.kr";
const LAW_ENDPOINTS = new Set(["/DRF/lawSearch.do", "/DRF/lawService.do"]);
async function law(url, env, ctx) {
  if (!env.LAW_OC) return fail(503, "LAW_OC가 설정되지 않았습니다");
  const path = url.pathname.slice("/law".length);
  if (!LAW_ENDPOINTS.has(path)) return new Response("Not found", { status: 404 });
  const params = new URLSearchParams();
  for (const [k, v] of url.searchParams) if (k.toLowerCase() !== "oc") params.append(k, v.slice(0, 200));
  params.set("OC", env.LAW_OC);
  const cacheKey = new Request(`${LAW_ORIGIN}${path}?${[...params].filter(([k]) => k !== "OC").map(([k, v]) => `${k}=${encodeURIComponent(v)}`).join("&")}`);
  const cache = caches.default;
  // 같은 조회는 인스턴스 메모리에서 합치고(1시간), 데이터센터 캐시를 거쳐, 없을 때만 국가법령정보로 간다.
  const snap = await shared(cacheKey.url, 3600000, async () => {
    const hit = await cache.match(cacheKey);
    if (hit) return snapOf(hit);
    const res = await fetch(`${LAW_ORIGIN}${path}?${params}`);
    const fresh = { status: res.status, headers: { "content-type": "application/xml; charset=utf-8", "cache-control": cacheControl(3600, 3600) }, body: await res.arrayBuffer() };
    if (res.ok) ctx.waitUntil(cache.put(cacheKey, toResponse(fresh)));
    return fresh;
  });
  return toResponse(snap);
}

// 옛 웹 주소(hdlee73.github.io)는 새 주소로 301 이동해 서비스 워커를 갱신할 수 없다. 그 출처에서 온 뉴스 요청의 첫 쪽 맨 위에 이동 안내 항목을 끼워 넣는다.
const OLD_WEB_ORIGIN = "https://hdlee73.github.io";
async function withMoveNotice(res, request, url) {
  if (request.headers.get("Origin") !== OLD_WEB_ORIGIN || !res.ok || (url.searchParams.get("start") || "1") !== "1") return res;
  try {
    const data = await res.clone().json();
    if (!Array.isArray(data.items)) return res;
    data.items.unshift({
      title: "[안내] FSS Insights 웹 주소가 바뀌었습니다 — www.fssinsights.com 으로 접속하세요",
      link: "https://www.fssinsights.com/",
      originallink: "https://www.fssinsights.com/",
      description: "현재 화면은 옛 주소(hdlee73.github.io)의 이전 버전이라 업데이트가 표시되지 않습니다. 이 항목을 눌러 새 주소로 이동한 뒤 북마크·홈 화면 아이콘을 바꿔 주세요.",
      pubDate: new Date().toUTCString(),
    });
    const headers = new Headers(res.headers);
    headers.delete("Content-Length");
    return new Response(JSON.stringify(data), { status: res.status, headers });
  } catch {
    return res;
  }
}

// 네이버 검색 키 2개를 번갈아 쓴다. 1번: developers.naver.com 키(2027-06 종료 예정), 2번: 네이버 클라우드 NAVER API HUB 키(NAVER_CLIENT_ID_2/SECRET_2).
// 한쪽이 429(한도 초과)·401·403이면 다른 키로 한 번 더 시도한다. 2번 키가 없으면 1번만 쓴다(기존과 동일). 키 값은 로그에 남기지 않는다.
const NAVER_HUB = "https://naverapihub.apigw.ntruss.com/search/v1/news";
let naverTurn = 0;
async function naverNews(target, display, start, query, env) {
  const q = `query=${encodeURIComponent(query)}&display=${display}&start=${start}&sort=date`;
  const keys = [];
  if (env.NAVER_CLIENT_ID && env.NAVER_CLIENT_SECRET) keys.push({ url: target, headers: { "X-Naver-Client-Id": env.NAVER_CLIENT_ID, "X-Naver-Client-Secret": env.NAVER_CLIENT_SECRET } });
  const id2 = (env.NAVER_CLIENT_ID_2 || "").trim(), secret2 = (env.NAVER_CLIENT_SECRET_2 || "").trim();
  if (id2 && secret2) keys.push({ url: `${NAVER_HUB}?${q}&format=json`, headers: { "X-NCP-APIGW-API-KEY-ID": id2, "X-NCP-APIGW-API-KEY": secret2 } });
  if (!keys.length) return fetch(target); // 키가 없으면 네이버가 인증 오류를 돌려준다
  const first = naverTurn++ % keys.length;
  let last;
  for (let i = 0; i < keys.length; i++) {
    const k = keys[(first + i) % keys.length];
    last = await fetch(k.url, { headers: k.headers });
    if (![429, 401, 403].includes(last.status)) return last;
  }
  return last;
}

async function news(url, env, ctx) {
  const query = (url.searchParams.get("query") || "").trim().slice(0, 200);
  if (!query) return new Response("query required", { status: 400 });
  const display = clamp(url.searchParams.get("display"), 1, 100, 100);
  const start = clamp(url.searchParams.get("start"), 1, 1000, 1);
  const target = `${NAVER}?query=${encodeURIComponent(query)}&display=${display}&start=${start}&sort=date`;
  const cacheKey = new Request(target);
  const cache = caches.default;
  // 같은 검색어는 인스턴스 메모리에서 합치고(2분), 데이터센터 캐시를 거쳐, 없을 때만 네이버로 간다.
  const snap = await shared(cacheKey.url, 120000, async () => {
    const hit = await cache.match(cacheKey);
    if (hit) return snapOf(hit);
    const upstream = await naverNews(target, display, start, query, env);
    const fresh = { status: upstream.status, headers: { "content-type": "application/json; charset=utf-8", "cache-control": cacheControl(120, 120) }, body: await upstream.arrayBuffer() };
    if (upstream.ok) ctx.waitUntil(cache.put(cacheKey, toResponse(fresh)));
    return fresh;
  });
  return toResponse(snap);
}

async function drive(path, env, params) {
  const query = new URLSearchParams({ ...params, key: env.GOOGLE_API_KEY });
  return fetch(`${DRIVE}${path}?${query}`);
}

// 자료실 색인: 지정한 루트 폴더와 하위 폴더(최대 4단계, 60개)의 모든 파일을 한 번 읽어 1분간 기억한다.
// (API 키로는 파일의 parents 값을 읽을 수 없어서 위에서부터 내려가며 폴더별 목록으로 만든다.)
let indexCache = { at: 0, root: "", data: null };

// 설명 속 #태그를 뽑아 태그 목록과 태그를 뺀 설명으로 나눈다.
function splitDescription(text) {
  const tags = [];
  const body = String(text || "").replace(/(^|\s)#([^\s#]{1,20})/g, (m, sp, tag) => { tags.push(tag); return sp; }).replace(/\s+/g, " ").trim();
  return { tags: [...new Set(tags)], body };
}

function toItem(f, parent) {
  const isFolder = f.mimeType === FOLDER;
  const exp = EXPORTS[f.mimeType];
  const native = f.mimeType.startsWith("application/vnd.google-apps.");
  if (!isFolder && native && !exp) return null; // 바로가기·양식 등 내려받을 수 없는 형식은 숨김
  const d = splitDescription(f.description);
  return {
    id: f.id,
    name: f.name,
    folder: isFolder,
    type: exp ? exp[0] : f.mimeType,
    downloadName: exp && !f.name.toLowerCase().endsWith(exp[1]) ? f.name + exp[1] : f.name,
    size: Number(f.size || 0),
    modified: f.modifiedTime || "",
    description: d.body,
    tags: d.tags,
    parent,
  };
}

async function buildIndex(env) {
  const root = env.GDRIVE_FOLDER_ID;
  if (indexCache.data && indexCache.root === root && Date.now() - indexCache.at < 60000) return indexCache.data;
  const byFolder = new Map();
  const files = new Map();
  const names = new Map([[root, ""]]);
  let level = [root];
  for (let depth = 0; depth < 5 && level.length && byFolder.size < 60; depth++) {
    const next = [];
    for (const folder of level) {
      if (byFolder.size >= 60) break;
      const res = await drive("", env, {
        q: `'${folder}' in parents and trashed = false`,
        fields: "files(id,name,mimeType,size,modifiedTime,description)",
        orderBy: "folder,name_natural",
        pageSize: "300",
      });
      if (!res.ok) throw new Error(`드라이브 응답 ${res.status}`);
      const items = ((await res.json()).files || []).map((f) => toItem(f, folder)).filter(Boolean);
      byFolder.set(folder, items);
      for (const item of items) {
        files.set(item.id, item);
        if (item.folder && !names.has(item.id)) { names.set(item.id, item.name); next.push(item.id); }
      }
    }
    level = next;
  }
  const tagCount = new Map();
  for (const item of files.values()) for (const t of item.tags) tagCount.set(t, (tagCount.get(t) || 0) + 1);
  const tags = [...tagCount.entries()].sort((a, b) => b[1] - a[1]).map(([t]) => t).slice(0, 40);
  const data = { root, byFolder, files, names, tags };
  indexCache = { at: Date.now(), root, data };
  return data;
}

// 자료실 폴더들 안에서 본문에 모든 검색어가 들어 있는 파일 ID 집합(드라이브 fullText). 폴더를 20개씩 묶어 조회한다.
async function bodySearch(words, index, env) {
  const esc = (w) => w.replace(/\\/g, "\\\\").replace(/'/g, "\\'");
  const terms = words.slice(0, 5).map((w) => `fullText contains '${esc(w)}'`).join(" and ");
  const folders = [...index.byFolder.keys()];
  const batches = [];
  for (let i = 0; i < folders.length; i += 20) batches.push(folders.slice(i, i + 20));
  const ids = new Set();
  await Promise.all(batches.map(async (batch) => {
    const parents = batch.map((f) => `'${f}' in parents`).join(" or ");
    const res = await drive("", env, { q: `(${parents}) and ${terms} and trashed = false`, fields: "files(id)", pageSize: "100" });
    if (!res.ok) throw new Error(`드라이브 응답 ${res.status}`);
    for (const f of (await res.json()).files || []) if (index.files.has(f.id)) ids.add(f.id);
  }));
  return ids;
}

async function library(url, env) {
  if (!env.GOOGLE_API_KEY || !env.GDRIVE_FOLDER_ID) return fail(501, "자료실(구글 드라이브)이 아직 연결되지 않았습니다.");
  const path = url.pathname.replace(/^\/library/, "").replace(/\/+$/, "");
  let index;
  try {
    index = await buildIndex(env);
  } catch (e) {
    return fail(502, "드라이브 목록을 읽지 못했습니다. 폴더가 '링크가 있는 모든 사용자'로 공유되어 있는지, API 키가 맞는지 확인해 주세요.");
  }

  if (path === "/list") {
    const folder = url.searchParams.get("folder") || index.root;
    if (!index.byFolder.has(folder)) return fail(403, "자료실 밖의 폴더입니다.");
    return json({ folder, root: folder === index.root, tags: index.tags, items: index.byFolder.get(folder) });
  }

  if (path === "/search") {
    const q = (url.searchParams.get("q") || "").trim().slice(0, 60).toLowerCase();
    if (!q) return json({ items: [], tags: index.tags });
    const tagQuery = q.startsWith("#") ? q.slice(1) : null;
    const words = q.split(/\s+/).filter(Boolean);
    const hits = [];
    // 본문 검색: 드라이브가 파일 내용(PDF·문서·오피스 등)을 직접 색인해 두므로 fullText 검색을 그대로 쓴다. 실패하면 제목·설명 검색만 한다.
    const bodyIds = tagQuery !== null ? new Set() : await bodySearch(words, index, env).catch(() => new Set());
    for (const item of index.files.values()) {
      if (item.folder) continue;
      const haystack = `${item.name} ${item.description} ${item.tags.join(" ")}`.toLowerCase();
      const ok = tagQuery !== null ? item.tags.some((t) => t.toLowerCase() === tagQuery) : words.every((w) => haystack.includes(w));
      if (ok || bodyIds.has(item.id)) hits.push({ ...item, location: index.names.get(item.parent) || "", bodyMatch: !ok });
    }
    hits.sort((a, b) => (b.modified || "").localeCompare(a.modified || ""));
    return json({ items: hits.slice(0, 100), tags: index.tags });
  }

  const m = path.match(/^\/file\/([A-Za-z0-9_-]+)$/);
  if (m) {
    const id = m[1];
    const entry = index.files.get(id);
    if (!entry || entry.folder) return fail(403, "자료실 밖의 파일입니다.");
    const meta = await drive(`/${id}`, env, { fields: "name,mimeType" });
    if (!meta.ok) return fail(404, "파일을 찾을 수 없습니다.");
    const info = await meta.json();
    const conv = EXPORTS[info.mimeType];
    const upstream = conv ? await drive(`/${id}/export`, env, { mimeType: conv[0] }) : await drive(`/${id}`, env, { alt: "media" });
    if (!upstream.ok) return fail(502, "파일을 내려받지 못했습니다(구글 변환·전송 한도를 넘었을 수 있습니다).");
    const headers = {
      "Content-Type": conv ? conv[0] : info.mimeType,
      "Content-Disposition": `attachment; filename*=UTF-8''${encodeURIComponent(entry.downloadName)}`,
      "X-Content-Type-Options": "nosniff",
    };
    const length = upstream.headers.get("Content-Length");
    if (length) headers["Content-Length"] = length;
    return new Response(upstream.body, { headers });
  }
  return fail(404, "Not found");
}

// ---- 국내 금융 통계(한국은행 ECOS) ----
// 통계표·항목 코드는 ECOS 통계표/항목 목록(StatisticTableList·StatisticItemList)에서 확인한 값을 쓴다.
// 코드를 모르는 지표(기준금리·외환보유액)만 표 이름·항목 이름 키워드로 찾는다.
// 못 찾거나 값이 없는 지표는 응답에서 빼고 missing에 id를 남긴다.
// 앱은 /stats?ids=a,b,c 로 고른 통계만 요청한다(ids가 없으면 DEFAULT_STAT_IDS).
const ECOS = "https://ecos.bok.or.kr/api";
// scale: 값에 곱해 단위를 바꾼다(십억원 → 조원). want: 항목이 둘 이상인 표에서 행의 항목 이름으로 고른다.
export const STAT_SPECS = [
  { id: "base-rate", name: "한국은행 기준금리", unit: "%", cycle: "D", table: ["기준금리", "여수신금리"], item: ["기준금리"], lastChange: true },
  { id: "call-1d", name: "콜금리(1일)", unit: "%", cycle: "D", tableCode: "817Y002", itemCode: "010101000" },
  { id: "cd-91", name: "CD 91일", unit: "%", cycle: "D", tableCode: "817Y002", itemCode: "010502000" },
  { id: "cp-91", name: "CP 91일", unit: "%", cycle: "D", tableCode: "817Y002", itemCode: "010503000" },
  { id: "ktb-1y", name: "국고채 1년", unit: "%", cycle: "D", tableCode: "817Y002", itemCode: "010190000" },
  { id: "ktb-2y", name: "국고채 2년", unit: "%", cycle: "D", tableCode: "817Y002", itemCode: "010195000" },
  { id: "ktb-3y", name: "국고채 3년", unit: "%", cycle: "D", tableCode: "817Y002", itemCode: "010200000" },
  { id: "ktb-5y", name: "국고채 5년", unit: "%", cycle: "D", tableCode: "817Y002", itemCode: "010200001" },
  { id: "ktb-10y", name: "국고채 10년", unit: "%", cycle: "D", tableCode: "817Y002", itemCode: "010210000" },
  { id: "ktb-20y", name: "국고채 20년", unit: "%", cycle: "D", tableCode: "817Y002", itemCode: "010220000" },
  { id: "ktb-30y", name: "국고채 30년", unit: "%", cycle: "D", tableCode: "817Y002", itemCode: "010230000" },
  { id: "corp-aa", name: "회사채 3년 AA-", unit: "%", cycle: "D", tableCode: "817Y002", itemCode: "010300000" },
  { id: "corp-bbb", name: "회사채 3년 BBB-", unit: "%", cycle: "D", tableCode: "817Y002", itemCode: "010320000" },
  { id: "household-credit", name: "가계신용 잔액", unit: "조원", scale: 0.001, cycle: "Q", tableCode: "151Y001", itemCode: "1000000" },
  { id: "household-credit-loan", name: "가계대출 잔액(분기)", unit: "조원", scale: 0.001, cycle: "Q", tableCode: "151Y001", itemCode: "1100000" },
  { id: "bank-household-loan", name: "은행 가계대출 잔액", unit: "조원", scale: 0.001, cycle: "M", tableCode: "151Y002", want: ["예금은행"] },
  { id: "deposit-household-loan", name: "예금취급기관 가계대출", unit: "조원", scale: 0.001, cycle: "M", tableCode: "151Y002", want: ["예금취급기관"] },
  { id: "bank-mortgage", name: "은행 주택관련대출", unit: "조원", scale: 0.001, cycle: "M", tableCode: "151Y005", itemCode: "11110A0" },
  { id: "bank-delinquency", name: "은행 가계대출 연체율", unit: "%", cycle: "M", tableCode: "901Y054", want: ["가계대출", "은행전체"] },
  { id: "bank-delinquency-corp", name: "은행 기업대출 연체율", unit: "%", cycle: "M", tableCode: "901Y054", want: ["기업대출", "은행전체"] },
  { id: "loan-rate", name: "예금은행 대출금리", unit: "%", cycle: "M", tableCode: "121Y006", itemCode: "BECBLA01" },
  { id: "mortgage-rate", name: "예금은행 주택담보대출금리", unit: "%", cycle: "M", tableCode: "121Y006", itemCode: "BECBLA0302" },
  // 거시경제 지표(금융시장 동향 및 거시경제 지표 메뉴). yoy: 지수를 전년 같은 달 대비 상승률(%)로 바꾼다. digits: 화면에 보일 소수 자릿수.
  { id: "gdp-growth", name: "실질GDP 성장률(전기 대비)", unit: "%", digits: 1, cycle: "Q", tableCode: "200Y102", itemCode: "10111" },
  { id: "cpi-yoy", name: "소비자물가 상승률(전년동월비)", unit: "%", digits: 1, cycle: "M", tableCode: "901Y009", itemCode: "0", yoy: true },
  { id: "ppi-yoy", name: "생산자물가 상승률(전년동월비)", unit: "%", digits: 1, cycle: "M", tableCode: "404Y014", itemCode: "*AA", yoy: true },
  { id: "unemployment", name: "실업률", unit: "%", digits: 1, cycle: "M", tableCode: "901Y027", itemCode: "I61BC/I28A" },
  { id: "employment-rate", name: "고용률", unit: "%", digits: 1, cycle: "M", tableCode: "901Y027", itemCode: "I61E/I28A" },
  { id: "employed", name: "취업자 수", unit: "만명", digits: 0, scale: 0.1, cycle: "M", tableCode: "901Y027", itemCode: "I61BA/I28A" },
  { id: "current-account", name: "경상수지", unit: "억달러", digits: 1, scale: 0.01, cycle: "M", tableCode: "301Y013", itemCode: "000000" },
  { id: "exports-sa", name: "상품수출(계절조정)", unit: "억달러", digits: 0, scale: 0.01, cycle: "M", tableCode: "301Y017", itemCode: "SA110" },
  { id: "usdkrw", name: "원/달러 환율(매매기준율)", unit: "원", digits: 1, cycle: "D", tableCode: "731Y001", itemCode: "0000001" },
  // 분야별 추가 지표(성장·소득, 물가, 고용·인구, 생산·투자·소비, 경기·심리, 대외)
  { id: "consumption-growth", name: "민간소비 증감률(전기 대비)", unit: "%", digits: 1, cycle: "Q", tableCode: "200Y102", itemCode: "10122" },
  { id: "facility-growth", name: "설비투자 증감률(전기 대비)", unit: "%", digits: 1, cycle: "Q", tableCode: "200Y102", itemCode: "10123" },
  { id: "gni-growth", name: "실질 GNI 증감률(전기 대비)", unit: "%", digits: 1, cycle: "Q", tableCode: "200Y102", itemCode: "20112" },
  { id: "core-cpi-yoy", name: "근원물가 상승률(농산물·석유류 제외)", unit: "%", digits: 1, cycle: "M", tableCode: "901Y010", itemCode: "QB", yoy: true },
  { id: "living-cpi-yoy", name: "생활물가 상승률(전년동월비)", unit: "%", digits: 1, cycle: "M", tableCode: "901Y010", itemCode: "110", yoy: true },
  { id: "labor-participation", name: "경제활동참가율", unit: "%", digits: 1, cycle: "M", tableCode: "901Y027", itemCode: "I61D/I28A" },
  { id: "production-yoy", name: "전산업생산 증감률(전년동월비)", unit: "%", digits: 1, cycle: "M", tableCode: "901Y033", itemCode: "A00/1", yoy: true },
  { id: "retail-yoy", name: "소매판매 증감률(불변, 전년동월비)", unit: "%", digits: 1, cycle: "M", tableCode: "901Y100", itemCode: "G0/T2", yoy: true },
  { id: "facility-index-yoy", name: "설비투자지수 증감률(전년동월비)", unit: "%", digits: 1, cycle: "M", tableCode: "901Y066", itemCode: "I15A", yoy: true },
  { id: "utilization", name: "제조업 평균가동률", unit: "%", digits: 1, cycle: "M", tableCode: "901Y025", itemCode: "I31A" },
  { id: "ccsi", name: "소비자심리지수", unit: "", digits: 1, cycle: "M", tableCode: "511Y002", itemCode: "FME/99988" },
  { id: "esi", name: "경제심리지수", unit: "", digits: 1, cycle: "M", tableCode: "513Y001", itemCode: "E1000" },
  { id: "bsi", name: "기업경기실사지수(전산업 업황실적)", unit: "", digits: 0, cycle: "M", tableCode: "512Y013", itemCode: "99988/AA" },
  { id: "leading-index", name: "선행지수 순환변동치", unit: "", digits: 1, cycle: "M", tableCode: "901Y067", itemCode: "I16E" },
  { id: "imports-sa", name: "상품수입(FOB)", unit: "억달러", digits: 0, scale: 0.01, cycle: "M", tableCode: "301Y017", itemCode: "SA120" },
  { id: "fx-reserves", name: "외환보유액", unit: "", cycle: "M", table: ["외환보유액"], item: [] },
];
export const DEFAULT_STAT_IDS = ["base-rate", "ktb-3y", "ktb-10y", "cd-91", "corp-aa", "household-credit", "bank-household-loan", "bank-delinquency", "loan-rate", "fx-reserves"];

let tableCache = { at: 0, rows: null };

async function ecos(env, path) {
  const res = await fetch(`${ECOS}/${path.replace("{key}", env.ECOS_API_KEY)}`);
  if (!res.ok) throw new Error(`ECOS ${res.status}`);
  const body = await res.json();
  if (body.RESULT) throw new Error(`ECOS ${body.RESULT.CODE}`);
  return body;
}

export const pick = (rows, keywords, nameOf) => {
  const hits = rows.filter((r) => keywords.every((k) => nameOf(r).includes(k)));
  return hits.sort((a, b) => nameOf(a).length - nameOf(b).length)[0] || null;
};

// back: 월·분기 통계에서 되짚어 볼 기간(개월). 항목을 지정하지 않는 조회는 행이 많아 짧게 잡는다.
export const range = (cycle, now = new Date(), back = 36) => {
  const pad = (n) => String(n).padStart(2, "0");
  const ymd = (d) => `${d.getUTCFullYear()}${pad(d.getUTCMonth() + 1)}${pad(d.getUTCDate())}`;
  const ym = (d) => `${d.getUTCFullYear()}${pad(d.getUTCMonth() + 1)}`;
  const monthsAgo = new Date(Date.UTC(now.getUTCFullYear(), now.getUTCMonth() - back, 1));
  if (cycle === "D") return [ymd(new Date(now.getTime() - 400 * 86400000)), ymd(now)];
  if (cycle === "Q") return [`${monthsAgo.getUTCFullYear()}Q${Math.floor(monthsAgo.getUTCMonth() / 3) + 1}`, `${now.getUTCFullYear()}Q4`];
  return [ym(monthsAgo), ym(now)];
};

// INFO-200 재시도용 기간: 끝을 어제(일별)·전월(월별)·전분기로 당기고 시작은 넉넉히 둔다.
export const retryRange = (cycle, now = new Date()) => {
  const pad = (n) => String(n).padStart(2, "0");
  if (cycle === "D") {
    const f = (d) => `${d.getUTCFullYear()}${pad(d.getUTCMonth() + 1)}${pad(d.getUTCDate())}`;
    return [f(new Date(now.getTime() - 120 * 86400000)), f(new Date(now.getTime() - 86400000))];
  }
  if (cycle === "Q") return [`${now.getUTCFullYear() - 3}Q1`, `${now.getUTCFullYear()}Q3`];
  const end = new Date(Date.UTC(now.getUTCFullYear(), now.getUTCMonth() - 1, 1));
  const start = new Date(Date.UTC(now.getUTCFullYear(), now.getUTCMonth() - 36, 1));
  const ym = (d) => `${d.getUTCFullYear()}${pad(d.getUTCMonth() + 1)}`;
  return [ym(start), ym(end)];
};

// 항목 이름 끝의 각주 표시("은행전체 1)")를 뗀다.
const plainName = (name) => String(name || "").replace(/\s*\d+\)\s*$/, "").trim();

// want의 이름이 모두 행의 항목 이름(ITEM_NAME1~4) 중에 있는 행만 남긴다.
export const filterRows = (rows, want) =>
  rows.filter((r) => {
    const names = [1, 2, 3, 4].map((i) => plainName(r[`ITEM_NAME${i}`]));
    return want.every((w) => names.includes(w));
  });

// 지수 행을 전년 같은 달(분기는 같은 분기) 대비 상승률(%) 행으로 바꾼다. 비교할 전년 값이 없는 행은 뺀다.
export const toYoy = (rows) => {
  const byTime = new Map(rows.map((r) => [String(r.TIME), parseFloat(String(r.DATA_VALUE).replace(/,/g, ""))]));
  const prevYear = (t) => (/^\d{6}$/.test(t) ? `${Number(t.slice(0, 4)) - 1}${t.slice(4)}` : /^\d{4}Q\d$/.test(t) ? `${Number(t.slice(0, 4)) - 1}${t.slice(4)}` : "");
  return rows
    .map((r) => {
      const now = byTime.get(String(r.TIME));
      const before = byTime.get(prevYear(String(r.TIME)));
      return Number.isFinite(now) && Number.isFinite(before) && before !== 0 ? { ...r, DATA_VALUE: String(Math.round(((now / before - 1) * 100) * 100) / 100), UNIT_NAME: "%" } : null;
    })
    .filter(Boolean);
};

// ECOS 행(시간순)에서 최근값과 비교값을 뽑는다. lastChange면 마지막으로 값이 바뀌기 전 값을 비교값으로 쓴다.
export const latestPair = (rows, lastChange) => {
  const points = rows
    .map((r) => ({ time: String(r.TIME), value: parseFloat(String(r.DATA_VALUE).replace(/,/g, "")), unit: r.UNIT_NAME || "" }))
    .filter((p) => Number.isFinite(p.value))
    .sort((a, b) => a.time.localeCompare(b.time));
  if (!points.length) return null;
  const last = points[points.length - 1];
  const before = points.slice(0, -1);
  const prev = lastChange ? [...before].reverse().find((p) => p.value !== last.value) : before[before.length - 1];
  return { value: last.value, previous: prev ? prev.value : null, period: last.time, unit: last.unit };
};

async function statOne(spec, env, tables) {
  let tableCode = spec.tableCode;
  let source = spec.tableCode;
  if (!tableCode) {
    const table = pick(tables, spec.table, (r) => r.STAT_NAME);
    if (!table) throw new Error("통계표 없음");
    tableCode = table.STAT_CODE;
    source = table.STAT_NAME;
  }
  let itemCode = spec.itemCode;
  if (!itemCode && !spec.want) {
    const items = (await ecos(env, `StatisticItemList/{key}/json/kr/1/500/${tableCode}`)).StatisticItemList.row;
    const item = spec.item.length ? pick(items, spec.item, (r) => r.ITEM_NAME) : items[0];
    if (!item) throw new Error("항목 없음");
    itemCode = item.ITEM_CODE;
    source += ` / ${item.ITEM_NAME}`;
  }
  const [from, to] = range(spec.cycle, new Date(), spec.want ? 18 : spec.yoy ? 30 : 36);
  const path = `StatisticSearch/{key}/json/kr/1/500/${tableCode}/${spec.cycle}/${from}/${to}` + (itemCode ? `/${itemCode}` : "");
  let rows;
  try {
    rows = (await ecos(env, path)).StatisticSearch.row;
  } catch (e) {
    // ECOS가 일시적으로 INFO-200(해당 데이터 없음)을 돌려주는 경우가 있어, 조회 기간을 바꿔 한 번 더 시도한다.
    if (!/INFO-200/.test(String(e.message))) throw e;
    const [f2, t2] = retryRange(spec.cycle);
    rows = (await ecos(env, `StatisticSearch/{key}/json/kr/1/500/${tableCode}/${spec.cycle}/${f2}/${t2}` + (itemCode ? `/${itemCode}` : ""))).StatisticSearch.row;
  }
  const fetched = rows.length;
  if (spec.want) rows = filterRows(rows, spec.want);
  if (spec.yoy) rows = toYoy(rows);
  const pair = latestPair(rows, spec.lastChange);
  if (!pair) throw new Error(`값 없음(${tableCode} 조회 ${fetched}행, 조건 일치 ${rows.length}행${fetched >= 500 ? ", 500행 한도 도달" : ""})`);
  const scale = spec.scale || 1;
  return {
    id: spec.id,
    name: spec.name,
    cycle: spec.cycle,
    value: pair.value * scale,
    previous: pair.previous == null ? null : pair.previous * scale,
    period: pair.period,
    unit: spec.unit || pair.unit,
    ...(spec.digits != null ? { digits: spec.digits } : {}),
    source,
  };
}

// ids를 알려진 통계로 좁힌다. 비었거나 모르는 id뿐이면 기본 묶음.
export const selectSpecs = (idsParam) => {
  const ids = String(idsParam || "").split(",").map((s) => s.trim()).filter(Boolean).slice(0, 40);
  const chosen = STAT_SPECS.filter((s) => ids.includes(s.id));
  return chosen.length ? chosen : STAT_SPECS.filter((s) => DEFAULT_STAT_IDS.includes(s.id));
};

async function stats(url, env, ctx) {
  if (!env.ECOS_API_KEY) return fail(503, "ECOS_API_KEY가 설정되지 않았습니다");
  const specs = selectSpecs(url.searchParams.get("ids"));
  const cacheKey = new Request(`https://stats.cache/ecos-v5/${specs.map((s) => s.id).sort().join(",")}`);
  const cache = caches.default;
  const snap = await shared(cacheKey.url, 3600000, async () => {
    const hit = await cache.match(cacheKey);
    if (hit) return snapOf(hit);
    if (specs.some((s) => !s.tableCode) && (!tableCache.rows || Date.now() - tableCache.at > 86400000)) {
      tableCache = { at: Date.now(), rows: (await ecos(env, "StatisticTableList/{key}/json/kr/1/5000/")).StatisticTableList.row };
    }
    const settled = await Promise.allSettled(specs.map((s) => statOne(s, env, tableCache.rows)));
    const items = settled.filter((r) => r.status === "fulfilled").map((r) => r.value);
    const missing = specs.filter((_, i) => settled[i].status === "rejected").map((s) => s.id);
    // 못 받은 통계마다 사유(ECOS 오류 코드, 통계표·항목 없음, 값 없음 등)를 남긴다.
    const reasons = Object.fromEntries(specs.flatMap((s, i) => (settled[i].status === "rejected" ? [[s.id, String(settled[i].reason?.message || settled[i].reason).slice(0, 160)]] : [])));
    const fresh = { status: 200, headers: { "content-type": "application/json; charset=utf-8", "cache-control": missing.length ? cacheControl(60, 60) : cacheControl(3600, 3600) }, body: new TextEncoder().encode(JSON.stringify({ items, missing, reasons })).buffer };
    if (items.length && !missing.length) ctx.waitUntil(cache.put(cacheKey, toResponse(fresh)));
    return items.length && !missing.length ? fresh : { ...fresh, volatile: true }; // 일부라도 못 받은 응답은 오래 두지 않는다(일시 오류가 1시간 남는 것을 막음)
  });
  return toResponse(snap);
}

// ---- FISIS (금융통계정보시스템) ----
// Worker는 한 번의 호출에 하위 요청(외부 호출·캐시 포함)을 50건까지만 보낼 수 있다. 그래서 많은 호출이 필요한 작업
// (권역별 회사 목록, 총자산 순위, 통계표·계정 찾기)은 배포할 때 build-fisis-data.mjs가 미리 해서 fisis-data.json에 넣어 둔다.
// 서버는 그 자료로 순위·목록을 바로 돌려주고, 회사 상세만 실시간으로 받는다(통계표 몇 개).
// 화면의 권역: 증권사(F)에는 선물사(W)를 합쳐 보여 준다. 선물사는 FISIS에서 통계표가 따로라 자료도 따로 만든다.
const FISIS_SET = new Set(["F", "G", "A", "H", "I", "E", "C", "M", "L", "ADV"]); // ADV: 투자자문·일임사(배포 때 FISIS에서 찾았을 때만 자료가 있다)
const subSectors = (sector) => (sector === "F" ? ["F", "W"] : [sector]);
const bundled = (sector) => (fisisData && fisisData.sectors && fisisData.sectors[sector]) || null;

// 같은 요청은 서버 메모리에만 잠시 보관한다(Cache API 호출도 하위 요청 한도에 들어가므로 쓰지 않는다).
const fisisMemo = new Map();
async function memo(key, ttl, build) {
  const hot = fisisMemo.get(key);
  if (hot && Date.now() - hot.at < ttl * 1000) return hot.value;
  const pending = memoInflight.get(key);
  if (pending) return pending; // 같은 요청이 동시에 오면 상류 호출을 하나로 합친다
  const p = build();
  memoInflight.set(key, p);
  try {
    const value = await p;
    fisisMemo.set(key, { at: Date.now(), value });
    if (fisisMemo.size > 400) fisisMemo.delete(fisisMemo.keys().next().value);
    return value;
  } finally {
    memoInflight.delete(key);
  }
}
const memoInflight = new Map();

const fisisCall = (env, name, params) => fisisFetch(env.FISIS_API_KEY, name, params);

const FRESH_ASSETS_URL = "https://raw.githubusercontent.com/hdlee73/FSS_insights/fisis-data/fisis-assets.json";
async function freshAssets() {
  try {
    return await memo("fisis-assets", 3600, async () => {
      const r = await fetch(FRESH_ASSETS_URL, { cf: { cacheTtl: 1800 } });
      if (!r.ok) throw new Error(`fisis-assets ${r.status}`);
      return (await r.json()).sectors || {};
    });
  } catch {
    return {};
  }
}

async function fisis(url, env) {
  const action = url.pathname.slice("/fisis/".length);
  const sector = url.searchParams.get("sector") || "";
  if (action === "sectors") return json({ sectors: [...FISIS_SET].filter((s) => bundled(s)) }); // 자료가 만들어진 권역
  if (!FISIS_SET.has(sector)) return fail(400, "지원하지 않는 권역입니다.");
  if (sector === "ADV" && !bundled("ADV")) return fail(404, "FISIS에서 투자자문·일임사 회사별 자료를 찾지 못했습니다.");
  const parts = subSectors(sector).map((s) => ({ sector: s, data: bundled(s) }));
  const ready = parts.filter((p) => p.data);
  if (action === "companies") {
    if (ready.length) return json({ items: ready.flatMap((p) => p.data.companies).map(([code, name]) => ({ code, name })) });
    // 아직 배포 때 자료를 만들지 않은 경우: 회사 목록만 실시간으로 받는다.
    return json(await memo(`companies/${sector}`, 21600, async () => {
      const r = await fisisCall(env, "companySearch", { partDiv: sector });
      return { items: rowsOf(r.list).map((c) => ({ code: String(c.finance_cd || ""), name: String(c.finance_nm || "").trim() })).filter((c) => c.code && c.name && !CLOSED.test(c.name)) };
    }));
  }
  if (action === "ranking") {
    const assets = {};
    for (const p of ready) for (const [code, v] of Object.entries(p.data.assets || {})) assets[code] = { value: v[0], month: v[1], unit: v[2] };
    // 배포 때 고정된 값보다 매일 새로 모은 값(fisis-data 브랜치)이 더 최근이면 그 값을 쓴다. 못 읽으면 배포 때 값 그대로.
    const fresh = await freshAssets();
    for (const sec of Object.values(fresh)) for (const [code, v] of Object.entries(sec || {})) if (assets[code] && Array.isArray(v) && String(v[1]) >= String(assets[code].month) && Number.isFinite(v[0])) assets[code] = { value: v[0], month: v[1], unit: v[2] };
    return json({ assets, next: null, total: ready.reduce((n, p) => n + p.data.companies.length, 0), ranked: ready.length > 0 });
  }
  if (action === "spec") return json(Object.fromEntries(ready.map((p) => [p.sector, p.data.spec]))); // 어떤 통계표·계정을 쓰는지 확인용
  if (action === "profile") {
    const finance = url.searchParams.get("finance") || "";
    if (!/^[0-9A-Za-z]{4,12}$/.test(finance)) return fail(400, "회사 코드가 올바르지 않습니다.");
    if (!ready.length) return fail(503, "경영정보 설정이 아직 만들어지지 않았습니다. 관리자가 Deploy news proxy를 다시 실행해야 합니다.");
    const owner = ready.find((p) => p.data.companies.some(([code]) => code === finance)) || ready[0];
    return json(await memo(`profile/${owner.sector}/${finance}`, 21600, () => fisisProfile(env, owner.data, finance)));
  }
  if (action === "statement") {
    const finance = url.searchParams.get("finance") || "";
    const basis = url.searchParams.get("basis") || "";
    if (!/^[0-9A-Za-z]{4,12}$/.test(finance)) return fail(400, "회사 코드가 올바르지 않습니다.");
    if (!ready.length) return fail(503, "경영정보 설정이 아직 만들어지지 않았습니다. 관리자가 Deploy news proxy를 다시 실행해야 합니다.");
    const owner = ready.find((p) => p.data.companies.some(([code]) => code === finance)) || ready[0];
    return json(await memo(`statement/${owner.sector}/${finance}/${basis}`, 21600, () => fisisStatement(env, owner.data, finance, basis)));
  }
  return new Response("Not found", { status: 404 });
}

/** 재무제표 보기: 재무 항목이 들어 있는 통계표(요약 재무상태표·손익계산서 등)의 모든 계정을 돌려준다(FISIS가 주는 범위). */
async function fisisStatement(env, data, finance, basis) {
  const spec = data.spec;
  const list = spec.basis[basis] || Object.values(spec.basis)[0] || [];
  const used = [...new Map(list.map((m) => [m.listNo, m.listNm])).entries()].slice(0, 6);
  const tables = await Promise.all(used.map(([listNo]) => fetchTable((p) => fisisCall(env, "statisticsInfoSearch", p), finance, listNo, (spec.terms && spec.terms[listNo]) || "Q").catch(() => null)));
  const sections = used.map(([listNo, listNm], i) => (tables[i] ? { listNo, title: listNm, ...statementOf(tables[i]) } : null)).filter(Boolean);
  if (!sections.length) throw new Error("FISIS에서 이 회사의 재무제표 자료를 받지 못했습니다.");
  return { name: tables.find(Boolean).name, basis: Object.keys(spec.basis).includes(basis) ? basis : Object.keys(spec.basis)[0], sections };
}

/** 한 회사의 경영정보: 미리 찾아 둔 통계표·계정에 맞춰 통계표 몇 개만 받는다. */
async function fisisProfile(env, data, finance) {
  const spec = data.spec;
  const listNos = specListNos(spec).slice(0, 16);
  const companyName = ((data.companies.find(([code]) => code === finance) || [])[1]) || "";
  const errors = [];
  let used = 0; // Worker는 한 번에 하위 요청 50건까지라 45건에서 멈춘다
  const budgeted = (p) => {
    if (++used > 45) throw new Error("FISIS 호출 수가 한도에 가까워 일부 통계표를 건너뜁니다.");
    return fisisCall(env, "statisticsInfoSearch", p);
  };
  const tableList = await Promise.all(
    listNos.map((listNo) =>
      fetchTable(budgeted, finance, listNo, (spec.terms && spec.terms[listNo]) || "Q").catch((e) => {
        errors.push(e);
        return null;
      })
    )
  );
  const tables = Object.fromEntries(listNos.map((l, i) => [l, tableList[i]]));
  const result = buildMetrics(spec, tables);
  if (!result.metrics.length && errors.length) throw errors[0]; // 자료가 없는 것과 조회가 실패한 것을 구분한다
  return { name: result.name || companyName, term: result.term, basisOptions: result.basisOptions, metrics: result.metrics };
}

/** 기업 개황 및 공시(DART): /dart/search, /dart/company, /dart/holders, /dart/filings, /dart/finance */
async function dart(url, env) {
  const action = url.pathname.slice("/dart/".length);
  const corp = url.searchParams.get("corp") || "";
  const needCorp = () => {
    if (!/^\d{8}$/.test(corp)) throw Object.assign(new Error("회사 코드가 올바르지 않습니다."), { status: 400 });
  };
  if (action === "search") {
    const q = (url.searchParams.get("q") || "").trim().slice(0, 40);
    const lookup = (c) => memo(`dart/company/${c}`, 21600, () => dartCompany(env, c));
    // DART 누리집 검색(정식명칭·과거 상호 포함)을 먼저, 서버의 회사 목록 검색을 보충으로 합친다.
    const [web, local] = await Promise.all([memo(`dart/websearch/${q}`, 3600, () => webSearchCorps(q)).catch(() => []), Promise.resolve(searchCorps(q))]);
    if (!web.length && !local.length && corpCount() === 0) return fail(503, "회사 목록이 아직 만들어지지 않았습니다. 관리자가 DART_API_KEY를 등록하고 Deploy news proxy를 다시 실행해야 합니다.");
    const seen = new Set(web.map((w) => w.corp));
    const extra = await withDartClass(local.filter((c) => !seen.has(c.corp)), lookup);
    return json({ items: [...web.map(({ web: _w, ...it }) => it), ...extra].slice(0, 15) });
  }
  if (action === "company") {
    needCorp();
    return json(await memo(`dart/company/${corp}`, 21600, () => dartCompany(env, corp)));
  }
  if (action === "holders") {
    needCorp();
    return json(await memo(`dart/holders/${corp}`, 21600, () => dartHolders(env, corp)));
  }
  if (action === "filings") {
    needCorp();
    const type = url.searchParams.get("type") || "";
    const from = url.searchParams.get("from") || "";
    const to = url.searchParams.get("to") || "";
    return json(await memo(`dart/filings/${corp}/${type}/${from}/${to}`, 600, () => dartFilings(env, corp, type, from, to)));
  }
  if (action === "finance") {
    needCorp();
    return json(await memo(`dart/finance/${corp}`, 21600, async () => {
      const c = await memo(`dart/company/${corp}`, 21600, () => dartCompany(env, corp));
      return dartFinance(env, corp, c.accountMonth);
    }));
  }
  return new Response("Not found", { status: 404 });
}
