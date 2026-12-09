// 웹 버전(fss-insights-web, PWA) 지원.
// 웹은 소스가 공개되어 앱 토큰을 숨길 수 없다. 그래서 허용 출처(WEB_ORIGINS, 쉼표로 구분)에서 온 브라우저 요청만
// 토큰 없이 받고, 남용을 막으려고 IP별 요청 수를 제한한다(WEB_LIMIT 바인딩, wrangler.toml).
// 네이버 뉴스(/news)도 웹 뉴스검색에서 쓴다(네이버 키는 서버 비밀값에만 있다).

import { cacheControl, shared, snapOf, toResponse } from "./cache-lib.js";

const WEB_PATHS = /^\/(news|law|dart|fisis|stats|library|fetch|heatmap|notices|funds|kofia|usage\/ping)(\/|$)/;

// /fetch 가 대신 읽어 줄 수 있는 사이트(앱이 기기에서 직접 읽던 곳). 이 밖의 주소는 거절한다.
const FETCH_HOSTS = [
  "fss.or.kr", "fsc.go.kr", "kcmi.re.kr", "kif.re.kr", "imf.org", "iosco.org", "bis.org", "fsb.org", "esma.europa.eu",
  "sec.gov", "mas.gov.sg", "bok.or.kr", "mofe.go.kr", "moef.go.kr", "stock.naver.com", "finance.naver.com",
  "finance.yahoo.com", "kofia.or.kr", "kofiabond.or.kr", "krx.co.kr",
  "news.google.com", // 뉴스검색: 네이버가 안 될 때 대신 쓰는 Google 뉴스 RSS
  "api.open-meteo.com", // 브리핑 날씨: 직장 망 등에서 브라우저가 직접 못 읽을 때 대신 읽는다
];
const MAX_BYTES = 4 * 1024 * 1024;
const UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0 Safari/537.36";

export function allowedHost(host) {
  return FETCH_HOSTS.some((h) => host === h || host.endsWith("." + h));
}

/** 허용 출처에서 온 웹 요청이면 { origin, check } 를, 아니면 null. check()는 한도를 넘었을 때 429 응답을 돌려준다. */
export function webAccess(request, url, env) {
  const origin = request.headers.get("Origin");
  if (!origin || !WEB_PATHS.test(url.pathname)) return null;
  const allowed = String(env.WEB_ORIGINS || "").split(",").map((s) => s.trim()).filter(Boolean);
  if (!allowed.includes(origin)) return null;
  return {
    origin,
    async check() {
      if (!env.WEB_LIMIT) return null;
      const ip = request.headers.get("CF-Connecting-IP") || "unknown";
      const { success } = await env.WEB_LIMIT.limit({ key: ip });
      return success ? null : new Response(JSON.stringify({ error: "요청이 너무 많습니다. 잠시 뒤 다시 시도해 주세요." }), {
        status: 429,
        headers: { "Content-Type": "application/json; charset=utf-8", "Retry-After": "60" },
      });
    },
  };
}

export function corsPreflight(origin) {
  return new Response(null, {
    status: 204,
    headers: {
      "Access-Control-Allow-Origin": origin,
      "Access-Control-Allow-Methods": "GET, POST, OPTIONS",
      "Access-Control-Allow-Headers": "Content-Type",
      "Access-Control-Max-Age": "86400",
      Vary: "Origin",
    },
  });
}

export function withCors(response, origin) {
  const out = new Response(response.body, response);
  out.headers.set("Access-Control-Allow-Origin", origin);
  out.headers.set("Access-Control-Expose-Headers", "Content-Disposition, X-Final-Url");
  out.headers.append("Vary", "Origin");
  return out;
}

/**
 * GET /fetch?url=… (POST는 본문을 그대로 넘김): 허용된 사이트의 응답을 바이트 그대로 돌려준다(문자 집합은 브라우저가 판단).
 * &ref=… 를 주면 Referer로 보낸다(목록을 자기 사이트에서 부른 요청만 받는 곳: 금융연구원 등). ref도 허용된 사이트여야 한다.
 * GET 결과는 10분간 캐시해 같은 목록을 여러 사람이 열어도 기관 사이트에 한 번만 간다.
 */
export async function proxyFetch(request, url, ctx) {
  let target;
  try {
    target = new URL(url.searchParams.get("url") || "");
  } catch {
    return new Response("url required", { status: 400 });
  }
  if (target.protocol !== "https:" && target.protocol !== "http:") return new Response("bad url", { status: 400 });
  if (!allowedHost(target.hostname)) return new Response("허용되지 않은 사이트입니다.", { status: 403 });
  const isPost = request.method === "POST";
  let referer = null;
  try {
    const ref = url.searchParams.get("ref");
    if (ref && allowedHost(new URL(ref).hostname)) referer = new URL(ref).href;
  } catch {
    /* 잘못된 ref는 무시 */
  }
  const ttl = cacheSeconds(target);
  const build = async () => {
    const init = {
      method: isPost ? "POST" : "GET",
      redirect: "follow",
      headers: {
        "User-Agent": UA,
        Accept: "text/html,application/xhtml+xml,application/xml;q=0.9,application/json;q=0.8,*/*;q=0.5",
        "Accept-Language": "ko-KR,ko;q=0.9,en;q=0.5",
      },
    };
    if (referer) init.headers.Referer = referer;
    if (isPost) {
      init.body = postBody;
      init.headers["Content-Type"] = request.headers.get("Content-Type") || "application/x-www-form-urlencoded";
    }
    const upstream = await fetch(target.href, init);
    const finalUrl = upstream.url || target.href;
    if (!allowedHost(new URL(finalUrl).hostname)) return { status: 403, headers: { "content-type": "text/plain; charset=utf-8" }, body: new TextEncoder().encode("허용되지 않은 사이트로 이동했습니다.").buffer };
    const bytes = await upstream.arrayBuffer();
    if (bytes.byteLength > MAX_BYTES) return { status: 413, headers: { "content-type": "text/plain; charset=utf-8" }, body: new TextEncoder().encode("응답이 너무 큽니다.").buffer };
    return {
      status: upstream.status,
      headers: {
        "content-type": upstream.headers.get("Content-Type") || "application/octet-stream",
        // 실시간 시세(현재가·분봉)는 3초, 그 밖의 시세는 1분, 목록은 10분 동안 캐시한다. 느린 자료는 지난 뒤에도 잠시 낡은 값을 먼저 보여 주고 뒤에서 갱신한다.
        "cache-control": ttl <= 3 ? cacheControl(ttl) : cacheControl(ttl, ttl),
        "x-final-url": finalUrl,
      },
      body: bytes,
    };
  };
  let postBody = null;
  if (isPost) {
    postBody = await request.arrayBuffer();
    if (postBody.byteLength > 32 * 1024) return new Response("body too large", { status: 413 });
    return toResponse(await build());
  }
  // GET: 인스턴스 메모리 → 같은 요청 합치기 → 데이터센터 캐시(Cache API) → 상류 순서로 찾는다.
  // 같은 시세·목록을 여러 사용자가 열어도 상류 사이트에는 한 번만 간다.
  const cache = caches.default;
  const cacheKey = new Request(`https://fetch-cache.invalid/?u=${encodeURIComponent(target.href)}&r=${encodeURIComponent(referer || "")}`);
  const snap = await shared(cacheKey.url, ttl * 1000, async () => {
    const hit = await cache.match(cacheKey);
    if (hit) return snapOf(hit);
    const fresh = await build();
    const ok = fresh.status >= 200 && fresh.status < 300;
    if (ok && ttl > 0) ctx.waitUntil(cache.put(cacheKey, toResponse(fresh)));
    return fresh;
  });
  return toResponse(snap);
}

/** 실시간 시세(NAVER 현재가·분봉, Yahoo 차트)는 짧게, 그 밖의 시세는 1분, 나머지는 10분 캐시한다. */
export function cacheSeconds(target) {
  const host = target.hostname, path = target.pathname;
  // NAVER 실시간(polling) 지수·종목 시세는 초 단위로 바뀌므로 3초만 캐시한다.
  if (host === "polling.finance.naver.com" && path.startsWith("/api/realtime/")) return 3;
  const quoteSite = /(^|\.)(stock\.naver\.com|finance\.yahoo\.com)$/.test(host);
  if (!quoteSite) return 600;
  if (/(^|\.)finance\.yahoo\.com$/.test(host) && path.startsWith("/v8/finance/chart/")) return 3;
  if (/(^|\.)stock\.naver\.com$/.test(host) && (/\/basic$/.test(path) || /\/chart\/domestic\/.+\/minute$/.test(path))) return 3;
  return 60;
}
