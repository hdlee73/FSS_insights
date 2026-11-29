// 앱 전용 화면: 웹 증시동향의 시가총액 히트맵(코스피·코스닥)과 ETF 순자산 히트맵을 한 화면에 모아 보여 준다.
// 히트맵 코드(js/lib/heatmap*.js)는 웹과 같은 파일을 쓰고, 이 파일만 tools/sync_web_assets.py 가 앱에 복사한다.
import { h } from "../core.js";
import { heatmapPanel } from "../lib/heatmap.js";
import { etfHeatmapPanel } from "../lib/heatmap-etf.js";

export async function render(root, params, ctx) {
  const alive = () => ctx.alive();
  root.append(
    h("div", { class: "hm-col" }, heatmapPanel("KOSPI", { alive }).el),
    h("div", { class: "hm-col" }, heatmapPanel("KOSDAQ", { alive }).el),
    h("div", { class: "hm-etfwrap" }, etfHeatmapPanel({ alive }).el)
  );
}
