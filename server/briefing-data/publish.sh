#!/usr/bin/env bash
# briefing.json을 briefing-data 브랜치에 올린다(이력 없는 고아 브랜치를 매번 새로 만들어 강제로 덮음 → 레포 용량 증가 없음).
# 사용법: publish.sh <briefing.json 경로>   (레포 안에서 실행)
set -euo pipefail
SRC="$(realpath "$1")"
tmp="$(mktemp -d)"; cp "$SRC" "$tmp/briefing.json"
git config user.name "briefing-bot"; git config user.email "noreply@github.com"
git checkout --orphan briefing-data-tmp
git rm -rf . >/dev/null 2>&1 || true
cp "$tmp/briefing.json" ./briefing.json
git add briefing.json
git commit -qm "data: $(date -u +%FT%TZ)"
git push -f origin HEAD:refs/heads/briefing-data
