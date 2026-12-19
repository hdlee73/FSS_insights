#!/usr/bin/env python3
"""금융감독원 금융소비자 정보포털 파인 '금융꿀팁' 목록을 모아 tips.json으로 만든다(제목·번호·날짜·링크만).

웹의 '금융소비자 지킴이 > 금융꿀팁'이 consumer-data 브랜치의 tips.json을 읽고, 받지 못하면 앱에 들어 있는 data/consumer/tips.json을 쓴다.
목록 표의 한 줄(<tr>)에서 nttId 링크와 칸(번호·분류·제목·담당부서·등록일)을 읽는다. 사이트 모양이 바뀌어 한 건도 못 읽으면 실패로 끝낸다(이전 자료 유지).

사용: python3 build_tips.py tips.json [--maxpages 3]
"""
import argparse
import datetime as dt
import html
import json
import re
import sys
import time
import urllib.request

BASE = "https://fine.fss.or.kr"
LIST = BASE + "/fine/bbs/B0000340/list.do?menuNo=900014&pageIndex={p}"
VIEW = BASE + "/fine/bbs/B0000340/view.do?nttId={id}&menuNo=900014"
UA = {"User-Agent": "Mozilla/5.0 (compatible; fss-insights-data/1.0)"}


def fetch(url, tries=4):
    err = None
    for i in range(tries):
        try:
            with urllib.request.urlopen(urllib.request.Request(url, headers=UA), timeout=60) as r:
                return r.read().decode("utf-8", "replace")
        except Exception as e:  # noqa: BLE001
            err = e
            time.sleep(1.5 * (i + 1))
    raise err


def txt(s):
    return re.sub(r"\s+", " ", html.unescape(re.sub(r"<[^>]+>", " ", s or ""))).strip()


def parse_list(page_html):
    out = []
    for tr in re.findall(r"<tr[^>]*>(.*?)</tr>", page_html, re.S):
        m = re.search(r'nttId=(\d+)[^"]*"[^>]*>(.*?)</a>', tr, re.S)
        if not m:
            continue
        tds = [txt(x) for x in re.findall(r"<td[^>]*>(.*?)</td>", tr, re.S)]
        date = re.search(r"\d{4}-\d{2}-\d{2}", tr)
        title = txt(m.group(2))
        no = re.search(r"\d+", tds[0]) if tds else None
        if not date or not title:
            continue
        out.append({
            "no": int(no.group(0)) if no else None,
            "cat": tds[1] if len(tds) > 1 and not re.search(r"\d{4}-\d{2}-\d{2}", tds[1]) else "",
            "title": re.sub(r"^\[?금융꿀팁\s*\d+\]?\s*", "", title),
            "dept": next((x for x in tds[2:] if x and x != title and not re.search(r"\d{4}-\d{2}-\d{2}|^\d+$", x)), ""),
            "date": date.group(0),
            "url": VIEW.format(id=m.group(1)),
        })
    return out


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("out")
    ap.add_argument("--maxpages", type=int, default=3)
    a = ap.parse_args()
    items, seen = [], set()
    for p in range(1, a.maxpages + 1):
        rows = parse_list(fetch(LIST.format(p=p)))
        new = [r for r in rows if r["url"] not in seen]
        for r in new:
            seen.add(r["url"])
        items += new
        if not new:
            break
    if not items:
        sys.exit("금융꿀팁 목록을 한 건도 읽지 못했습니다(사이트 모양이 바뀌었을 수 있습니다).")
    items.sort(key=lambda r: (r["date"], r["no"] or 0), reverse=True)
    data = {
        "asOf": dt.date.today().isoformat(),
        "source": "금융감독원 금융소비자 정보포털 파인 > 금융꿀팁 (제목·번호·날짜·링크만 수록)",
        "listUrl": BASE + "/fine/bbs/B0000340/list.do?menuNo=900014",
        "items": items[:60],
    }
    json.dump(data, open(a.out, "w", encoding="utf-8"), ensure_ascii=False, indent=1)
    print(len(items), "건, 최신", items[0]["date"], items[0]["title"])


if __name__ == "__main__":
    main()
