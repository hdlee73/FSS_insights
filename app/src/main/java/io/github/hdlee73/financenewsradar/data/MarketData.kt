package io.github.hdlee73.financenewsradar.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.net.URLEncoder
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.util.Locale

/** 증시 동향 탭의 종목(지수·주식·ETF). [symbol]은 Yahoo 형식(005930.KS, ^SOX, AAPL). */
data class Instrument(val symbol: String, val name: String, val currency: String, val type: String) {
    val isIndex: Boolean get() = type == TYPE_INDEX
    val isKorean: Boolean get() = currency == "KRW"

    companion object {
        const val TYPE_INDEX = "INDEX"
        const val TYPE_ETF = "ETF"
        const val TYPE_EQUITY = "EQUITY"
        const val TYPE_FX = "FX"
        const val TYPE_RATE = "RATE"
    }
}

data class Quote(val price: Double, val previous: Double?, val timeSeconds: Long, val market: String) {
    val change: Double? get() = previous?.takeIf { it > 0 }?.let { price - it }
    val changePercent: Double? get() = previous?.takeIf { it > 0 }?.let { (price - it) / it * 100 }
}

/** 투자자별 순매수(억원, KRX+NXT 합산). 장중에는 잠정치이며 [bizdate]는 yyyyMMdd. */
data class InvestorFlow(
    val bizdate: String, val personal: Double, val foreign: Double, val institutional: Double,
    /** 합산에서 빠진 거래소 안내(예: "NXT 미반영(KRX만 합산)"). 둘 다 반영됐으면 빈 문자열. */
    val partial: String = ""
)

/** 최근 1년 일별 종가와 기간 최고가·최저가. */
data class PriceHistory(val closes: List<Double>, val high: Double, val low: Double, val dates: List<String> = emptyList())

/** 당일(장이 끝났으면 가장 최근 거래일)의 분봉 종가. [previous]는 그래프 기준선(전일 종가). */
/**
 * 당일 흐름 그래프 자료. [points]는 가장 최근 거래일(오늘 또는 마지막 거래일)의 분봉, [previous]는 그날의 전일 종가(기준선).
 * 전일 비교 모드에서는 [prevPoints](전 거래일 분봉), [open](그날 시가), [status](장중·마감·휴장·개장 전 배지),
 * [sessionBars](하루 전체 분봉 개수, 장중 그래프의 가로 비율에 사용), [live](장중 여부)를 함께 담는다.
 */
data class IntradaySeries(
    val points: List<Double>,
    val previous: Double?,
    val prevPoints: List<Double> = emptyList(),
    val open: Double? = null,
    val status: String? = null,
    val sessionBars: Int = 0,
    val live: Boolean = true
)

/**
 * 한국거래소가 평소(09:00~15:30)보다 1시간 늦게 열고 닫는 날(수능일 등)의 개장·종료 시각(수능일은 10:00~16:30, 한국거래소 공지).
 * 휴장일 목록이 따로 없고 "오늘 분봉이 없음"으로 추정하므로, 지연개장일은 여기 등록해야 휴장으로 오판하지 않는다. 해마다 확인해 추가한다.
 */
internal data class KrxLateSession(val open: java.time.LocalTime, val close: java.time.LocalTime)

internal val KRX_LATE_OPEN: Map<java.time.LocalDate, KrxLateSession> = mapOf(
    java.time.LocalDate.of(2026, 11, 19) to KrxLateSession(java.time.LocalTime.of(10, 0), java.time.LocalTime.of(16, 30)),
    java.time.LocalDate.of(2027, 1, 4) to KrxLateSession(java.time.LocalTime.of(10, 0), java.time.LocalTime.of(16, 30)),
    java.time.LocalDate.of(2027, 11, 18) to KrxLateSession(java.time.LocalTime.of(10, 0), java.time.LocalTime.of(16, 30))
)

/** 아시아 거래소 점심 휴장(현지시각 hhmm 시작·끝)과 하루 분봉 수. */
private val ASIA_LUNCH = mapOf("Asia/Tokyo" to (1130 to 1230), "Asia/Hong_Kong" to (1200 to 1300), "Asia/Shanghai" to (1130 to 1300))
private val ASIA_BARS = mapOf("Asia/Tokyo" to 300, "Asia/Hong_Kong" to 330, "Asia/Shanghai" to 240, "Asia/Taipei" to 270)

/** 전일 비교 그래프 자료와 상황 배지를 만든다. [nowSec]는 테스트에서 시각을 고정하려는 용도. */
internal fun buildCompare(
    days: List<SessionDay>, zone: ZoneId, lastEpoch: Long, bars: Int, h24: Boolean, kr: Boolean,
    fallbackPrevious: Double?, price: Double?, nowSec: Long = System.currentTimeMillis() / 1000,
    sessionStart: Long? = null, sessionEnd: Long? = null,
    dayShiftSec: Long = 0, futuresDelay: Boolean = false
): IntradaySeries {
    val last = days.last()
    val prev = days[days.size - 2]
    // 선물은 미국 동부 18:00에 거래일이 시작하므로 달력 날짜 대신 [dayShiftSec]만큼 민 날짜로 "오늘"을 판단한다.
    val now = java.time.Instant.ofEpochSecond(nowSec + dayShiftSec).atZone(zone)
    val today = now.toLocalDate()
    val nowTime = now.toLocalTime()
    val hhmm = nowTime.hour * 100 + nowTime.minute
    val weekday = today.dayOfWeek.value in 1..5
    // 해외 지수는 Yahoo가 15~20분 지연되므로 "마지막 분봉 15분 이내"로 보면 장중에도 마감으로 나온다 → 거래소 정규장 시간으로 판정.
    val hasSession = !kr && sessionStart != null && sessionEnd != null
    val inSession = hasSession && last.date == today && nowSec >= sessionStart!! && nowSec <= sessionEnd!! + 600
    val lunch = ASIA_LUNCH[zone.id]
    val onLunch = lunch != null && inSession && hhmm >= lunch.first && hhmm < lunch.second
    val live = h24 || (if (hasSession) inSession else last.date == today && (nowSec - lastEpoch) <= 15 * 60)
    val points = last.closes.toMutableList()
    if (live && price != null && price.isFinite() && price > 0) points[points.lastIndex] = price
    fun md(d: java.time.LocalDate) = "${d.monthValue}/${d.dayOfMonth}"
    val lateOpen = if (kr && weekday) KRX_LATE_OPEN[today]?.open else null
    val lateWait = lateOpen != null && last.date != today && nowTime < lateOpen.plusMinutes(10)
    val beforeOpen = hasSession && weekday && java.time.Instant.ofEpochSecond(sessionStart!!).atZone(zone).toLocalTime().let {
        hhmm < it.hour * 100 + it.minute + 20
    }
    val status = when {
        // CME 선물은 거래소가 무료 시세를 약 10분 늦춰 내보내므로, 3분 넘게 뒤처지면 지연 분을 알린다.
        h24 -> if (futuresDelay && nowSec - lastEpoch >= 180) "지연 ${(nowSec - lastEpoch + 30) / 60}분" else null
        onLunch -> "점심 휴장"
        live -> "장중"
        last.date == today -> "마감"
        lateWait -> "지연개장 · %02d:%02d 개장".format(lateOpen!!.hour, lateOpen.minute)
        kr && weekday && nowTime < java.time.LocalTime.of(9, 10) -> "개장 전"
        kr -> "휴장 · ${md(last.date)} 마감"
        !hasSession -> "마감 ${md(last.date)}(미국)"
        beforeOpen -> "개장 전"
        zone.id.startsWith("America/") -> "마감 ${md(last.date)}(미국)"
        else -> "휴장 · ${md(last.date)} 마감"
    }
    return IntradaySeries(
        points, fallbackPrevious ?: prev.closes.last(), prev.closes,
        last.open ?: points.first(), status, bars, live
    )
}

/** 거래일 하나의 분봉 종가와 시가. */
internal data class SessionDay(val date: java.time.LocalDate, val closes: List<Double>, val open: Double?)

/** 로컬에 저장하는 관심종목. 저장된 값이 없을 때만 기본 종목을 보여 준다. */
class WatchlistStore(context: Context) {
    private val preferences = context.getSharedPreferences("market_watchlist", Context.MODE_PRIVATE)

    fun load(): List<Instrument> {
        val raw = preferences.getString(ITEMS, null) ?: run {
            preferences.edit().putBoolean(SOX_REMOVED, true).apply()
            return DEFAULT_WATCH
        }
        val loaded = parse(raw)
        // 예전 기본 목록에 들어 있던 필라델피아 반도체 지수를 이미 저장한 목록에서도 한 번만 제거한다.
        if (!preferences.getBoolean(SOX_REMOVED, false)) {
            val cleaned = loaded.filter { it.symbol != "^SOX" }
            if (cleaned.size != loaded.size) save(cleaned)
            preferences.edit().putBoolean(SOX_REMOVED, true).apply()
            return cleaned
        }
        return loaded
    }

    private fun parse(raw: String): List<Instrument> {
        return runCatching {
            val array = JSONArray(raw)
            (0 until array.length()).map {
                val o = array.getJSONObject(it)
                Instrument(o.getString("symbol"), o.getString("name"), o.getString("currency"), o.getString("type"))
            }
        }.getOrDefault(DEFAULT_WATCH)
    }

    fun save(items: List<Instrument>) {
        val array = JSONArray()
        items.forEach {
            array.put(JSONObject().put("symbol", it.symbol).put("name", it.name).put("currency", it.currency).put("type", it.type))
        }
        preferences.edit().putString(ITEMS, array.toString()).apply()
    }

    /** 위쪽 지수·시세 패널(코스피·코스닥 아래 6칸)에 고른 심볼 목록. 저장된 값이 없으면 기본값. */
    fun loadPanelSlots(): List<String> =
        preferences.getString(PANEL, null)?.split(",")?.filter { it.isNotBlank() } ?: emptyList()

    fun savePanelSlots(symbols: List<String>) {
        preferences.edit().putString(PANEL, symbols.joinToString(",")).apply()
    }

    /**
     * 국내 금융 통계 선택. 저장된 값이 없으면 예전의 "숨김" 설정을 반영한 기본값(시장동향)과
     * 기본 브리핑 통계(국고채 3년·회사채 3년 AA-)를 쓴다.
     */
    fun loadStatSelection(): StatSelection {
        val market = preferences.getStringSet(STAT_MARKET, null)
            ?: (DEFAULT_MARKET_STATS.toSet() - (preferences.getStringSet(HIDDEN_STATS, emptySet()) ?: emptySet()))
        val briefing = preferences.getStringSet(STAT_BRIEFING, null) ?: DEFAULT_BRIEFING_STATS.toSet()
        return StatSelection(market, briefing)
    }

    fun saveStatSelection(selection: StatSelection) {
        preferences.edit().putStringSet(STAT_MARKET, selection.market).putStringSet(STAT_BRIEFING, selection.briefing).apply()
    }

    /** 거시경제 지표 선택. 저장된 값이 없으면 기본 4개. */
    fun loadMacroSelection(): Set<String> = preferences.getStringSet(MACRO_SELECTED, null) ?: DEFAULT_MACRO.toSet()

    fun saveMacroSelection(ids: Set<String>) {
        preferences.edit().putStringSet(MACRO_SELECTED, ids).apply()
    }

    /** 거시경제 지표 중 오늘의 브리핑에도 보일 것. 저장된 값이 없으면 소비자물가 상승률·실업률. */
    fun loadMacroBriefing(): Set<String> = preferences.getStringSet(MACRO_BRIEFING, null) ?: DEFAULT_BRIEFING_MACRO.toSet()

    fun saveMacroBriefing(ids: Set<String>) {
        preferences.edit().putStringSet(MACRO_BRIEFING, ids).apply()
    }

    /** 자본시장 통계에서 숨긴 항목 키. 저장된 값이 없으면 전부 보이고, 새로 생긴 항목도 기본으로 보인다. */
    fun loadKofiaHidden(): Set<String> = preferences.getStringSet(KOFIA_HIDDEN, null) ?: emptySet()

    fun saveKofiaHidden(hidden: Set<String>) {
        preferences.edit().putStringSet(KOFIA_HIDDEN, hidden).apply()
    }

    /**
     * 증시동향 지표 선택. 저장된 값이 없으면 예전의 6칸 구성(저장돼 있으면 그대로)을 이어받고,
     * 브리핑은 예전처럼 일부 지표(S&P 500·WTI·US 10Y·필라델피아 반도체)를 뺀 값으로 시작한다.
     */
    fun loadIndexSelection(): IndexSelection {
        val saved = preferences.getStringSet(INDEX_MARKET, null)
        val market = saved ?: (KOREA_INDEXES.map { it.symbol } + panelSlots(loadPanelSlots()).map { it.symbol }).toSet()
        val briefing = preferences.getStringSet(INDEX_BRIEFING, null) ?: BRIEFING_DEFAULT_INDEXES
        // 나스닥100 선물을 기본에 새로 넣었으므로, 이미 지표를 골라 둔 사용자에게도 한 번만 추가한다(이후 빼면 그대로 유지).
        if (!preferences.getBoolean(NQ_ADDED, false)) {
            val migrated = IndexSelection(market + NQ_FUTURES, briefing + NQ_FUTURES)
            preferences.edit().putBoolean(NQ_ADDED, true).apply()
            saveIndexSelection(migrated)
            return migrated
        }
        return IndexSelection(market, briefing)
    }

    fun saveIndexSelection(selection: IndexSelection) {
        preferences.edit().putStringSet(INDEX_MARKET, selection.market).putStringSet(INDEX_BRIEFING, selection.briefing).apply()
    }

    /** 관심종목 카드 그래프: true면 당일(장 마감 후엔 직전 거래일), false면 1년 추이. 모든 종목에 공통으로 적용한다. */
    fun loadWatchIntraday(): Boolean = preferences.getBoolean(WATCH_INTRADAY, true)

    fun saveWatchIntraday(value: Boolean) {
        preferences.edit().putBoolean(WATCH_INTRADAY, value).apply()
    }

    /** 증시동향 지수 칸 그래프: true면 당일, false면 1년 추이. 기본은 당일. */
    fun loadIndexIntraday(): Boolean = preferences.getBoolean(INDEX_INTRADAY, true)

    fun saveIndexIntraday(value: Boolean) {
        preferences.edit().putBoolean(INDEX_INTRADAY, value).apply()
    }

    private companion object {
        const val INDEX_INTRADAY = "index_chart_intraday_v1"
        const val WATCH_INTRADAY = "watch_chart_intraday_v1"
        const val INDEX_MARKET = "index_market_v1"
        const val INDEX_BRIEFING = "index_briefing_v1"
        const val NQ_ADDED = "index_nq_futures_added_v1"
        const val HIDDEN_STATS = "hidden_stats"
        const val STAT_MARKET = "stat_market_v1"
        const val STAT_BRIEFING = "stat_briefing_v1"
        const val MACRO_SELECTED = "macro_selected_v1"
        const val MACRO_BRIEFING = "macro_briefing_v1"
        const val KOFIA_HIDDEN = "kofia_hidden_v1"
        const val ITEMS = "items"
        const val PANEL = "panel_slots"
        const val SOX_REMOVED = "sox_removed_v17"
    }
}

/**
 * 하이닉스 ADR 티커는 앱에 박아 두지 않고 처음 실행할 때 Yahoo 검색으로 찾아 바꿔 넣는다
 * (MarketViewModel.resolveAdr). 못 찾으면 목록에서 뺀다.
 */
const val ADR_PLACEHOLDER = "HYNIX_ADR"

val DEFAULT_WATCH = listOf(
    Instrument("005930.KS", "삼성전자", "KRW", Instrument.TYPE_EQUITY),
    Instrument("000660.KS", "SK하이닉스", "KRW", Instrument.TYPE_EQUITY),
    Instrument(ADR_PLACEHOLDER, "SK하이닉스 ADR", "USD", Instrument.TYPE_EQUITY),
    Instrument("069500.KS", "KODEX 200", "KRW", Instrument.TYPE_ETF)
)

/** 화면 맨 위 첫 줄에 고정으로 보여 주는 국내 지수. */
val KOREA_INDEXES = listOf(
    Instrument("^KS11", "KOSPI", "KRW", Instrument.TYPE_INDEX),
    Instrument("^KQ11", "KOSDAQ", "KRW", Instrument.TYPE_INDEX)
)

/** 코스피·코스닥 아래 기본 칸 수(S&P 500·Nasdaq·나스닥100 선물·환율·WTI·US 10Y·Gold). */
const val PANEL_SLOT_COUNT = 7

private fun idx(symbol: String, name: String) = Instrument(symbol, name, "USD", Instrument.TYPE_INDEX)
private fun quoteOf(symbol: String, name: String) = Instrument(symbol, name, "USD", Instrument.TYPE_EQUITY)

/** 둘째·셋째 줄에 고를 수 있는 시장 지표. 앞에서부터 [PANEL_SLOT_COUNT]개가 기본값이다. */
val PANEL_CATALOG = listOf(
    // 기본 7칸
    idx("^GSPC", "S&P 500"),
    idx("^IXIC", "Nasdaq"),
    idx("NQ=F", "Nasdaq 100 Futures (나스닥100선물)"),
    Instrument("KRW=X", "USD/KRW", "KRW", Instrument.TYPE_FX),
    quoteOf("CL=F", "WTI"),
    Instrument("^TNX", "US 10Y", "USD", Instrument.TYPE_RATE),
    quoteOf("GC=F", "Gold"),
    // 미국 지수·변동성
    idx("^DJI", "Dow Jones"),
    idx("^SOX", "Philadelphia Semiconductor"),
    idx("^NDX", "Nasdaq 100"),
    idx("^RUT", "Russell 2000"),
    idx("^VIX", "VIX"),
    // 아시아·유럽 지수
    idx("^N225", "Nikkei 225"),
    idx("^HSI", "Hang Seng"),
    idx("000001.SS", "Shanghai Composite"),
    idx("^TWII", "Taiwan Weighted"),
    idx("^STOXX50E", "Euro Stoxx 50"),
    idx("^GDAXI", "DAX"),
    idx("^FTSE", "FTSE 100"),
    // 환율
    Instrument("DX-Y.NYB", "Dollar Index", "USD", Instrument.TYPE_FX),
    Instrument("JPY=X", "USD/JPY", "USD", Instrument.TYPE_FX),
    Instrument("EURKRW=X", "EUR/KRW", "KRW", Instrument.TYPE_FX),
    Instrument("CNYKRW=X", "CNY/KRW", "KRW", Instrument.TYPE_FX),
    // 금리
    Instrument("^FVX", "US 5Y", "USD", Instrument.TYPE_RATE),
    Instrument("^TYX", "US 30Y", "USD", Instrument.TYPE_RATE),
    // 원자재·코인
    quoteOf("BZ=F", "Brent"),
    quoteOf("SI=F", "Silver"),
    quoteOf("HG=F", "Copper"),
    quoteOf("NG=F", "Natural Gas"),
    quoteOf("BTC-USD", "Bitcoin"),
    quoteOf("ETH-USD", "Ethereum")
)

val DEFAULT_PANEL_SLOTS: List<String> = PANEL_CATALOG.take(PANEL_SLOT_COUNT).map { it.symbol }

/** 저장된 칸 구성([saved])을 6칸으로 맞춘다. 모르는 심볼·중복은 버리고 모자라면 기본값 순서로 채운다. */
fun panelSlots(saved: List<String>): List<Instrument> {
    val chosen = saved.mapNotNull { symbol -> PANEL_CATALOG.firstOrNull { it.symbol == symbol } }.distinct().take(PANEL_SLOT_COUNT)
    if (chosen.size == PANEL_SLOT_COUNT) return chosen
    val fill = DEFAULT_PANEL_SLOTS.mapNotNull { symbol -> PANEL_CATALOG.firstOrNull { it.symbol == symbol } }
        .filter { it !in chosen } + PANEL_CATALOG.filter { it !in chosen }
    return (chosen + fill.distinct()).take(PANEL_SLOT_COUNT)
}

/** 증시동향·브리핑에서 고를 수 있는 지표 전체(코스피·코스닥 포함). 화면에는 이 순서로 보인다. */
val INDEX_CHOICES: List<Instrument> = KOREA_INDEXES + PANEL_CATALOG

/** 처음에 브리핑 시장 지표에서 뺀 항목: S&P 500, WTI, US 10Y, 필라델피아 반도체. */
const val NQ_FUTURES = "NQ=F"

val BRIEFING_EXCLUDED_DEFAULT = setOf("^GSPC", "CL=F", "^TNX", "^SOX")
/** 오늘의 브리핑 시장 지표 기본값(사용자가 따로 고르기 전): KOSPI·KOSDAQ·나스닥·S&P 500·환율. */
val BRIEFING_DEFAULT_INDEXES = setOf("^KS11", "^KQ11", "^IXIC", "^GSPC", "KRW=X")

/** 사용자가 고른 증시 지표: 증시동향에 보일 것과 오늘의 브리핑에 보일 것(심볼). */
data class IndexSelection(val market: Set<String>, val briefing: Set<String>) {
    val all: Set<String> get() = market + briefing
    val marketItems: List<Instrument> get() = INDEX_CHOICES.filter { it.symbol in market }
    val briefingItems: List<Instrument> get() = INDEX_CHOICES.filter { it.symbol in briefing }
}

/** 검색 전에 보여 주는 자주 찾는 종목. */
val POPULAR_INSTRUMENTS = listOf(
    Instrument("005930.KS", "삼성전자", "KRW", Instrument.TYPE_EQUITY),
    Instrument("000660.KS", "SK하이닉스", "KRW", Instrument.TYPE_EQUITY),
    Instrument("035420.KS", "NAVER", "KRW", Instrument.TYPE_EQUITY),
    Instrument("035720.KS", "카카오", "KRW", Instrument.TYPE_EQUITY),
    Instrument("005380.KS", "현대차", "KRW", Instrument.TYPE_EQUITY),
    Instrument("069500.KS", "KODEX 200", "KRW", Instrument.TYPE_ETF),
    Instrument("360750.KS", "TIGER 미국S&P500", "KRW", Instrument.TYPE_ETF),
    Instrument("133690.KS", "TIGER 미국나스닥100", "KRW", Instrument.TYPE_ETF),
    Instrument("^KS11", "코스피", "KRW", Instrument.TYPE_INDEX),
    Instrument("^KQ11", "코스닥", "KRW", Instrument.TYPE_INDEX),
    Instrument("AAPL", "애플 · Apple", "USD", Instrument.TYPE_EQUITY),
    Instrument("MSFT", "마이크로소프트 · Microsoft", "USD", Instrument.TYPE_EQUITY),
    Instrument("NVDA", "엔비디아 · NVIDIA", "USD", Instrument.TYPE_EQUITY),
    Instrument("TSLA", "테슬라 · Tesla", "USD", Instrument.TYPE_EQUITY),
    Instrument("MU", "마이크론 · Micron", "USD", Instrument.TYPE_EQUITY),
    Instrument("VOO", "Vanguard S&P 500 ETF", "USD", Instrument.TYPE_ETF),
    Instrument("SPY", "SPDR S&P 500 ETF", "USD", Instrument.TYPE_ETF),
    Instrument("QQQ", "Invesco QQQ ETF", "USD", Instrument.TYPE_ETF),
    Instrument("SOXX", "iShares 반도체 ETF", "USD", Instrument.TYPE_ETF),
    Instrument("^IXIC", "나스닥 종합지수", "USD", Instrument.TYPE_INDEX),
    Instrument("^GSPC", "S&P 500 지수", "USD", Instrument.TYPE_INDEX),
    Instrument("^DJI", "다우존스 지수", "USD", Instrument.TYPE_INDEX),
    Instrument("^NDX", "나스닥 100 지수", "USD", Instrument.TYPE_INDEX),
    Instrument("^SOX", "필라델피아 반도체 지수", "USD", Instrument.TYPE_INDEX),
    Instrument("^VIX", "VIX 변동성 지수", "USD", Instrument.TYPE_INDEX)
)

/** 지수 이름의 별칭(검색용). */
private val INDEX_ALIASES = mapOf(
    "^IXIC" to "nasdaq composite ixic 나스닥 나스닥종합 나스닥지수",
    "^GSPC" to "s&p 500 sp500 snp 에스앤피 gspc",
    "NQ=F" to "nasdaq 100 futures nq 나스닥100선물 나스닥선물 선물",
    "^DJI" to "dow jones djia 다우 다우지수",
    "^NDX" to "nasdaq 100 nasdaq100 나스닥100 ndx",
    "^SOX" to "philadelphia semiconductor sox 필라델피아 반도체지수",
    "^VIX" to "volatility vix 변동성 공포지수",
    "^KS11" to "kospi 코스피",
    "^KQ11" to "kosdaq 코스닥"
)

private fun normalized(value: String) = value.replace(Regex("\\s+"), "").lowercase(Locale.ROOT)

/** 내장 목록에서 이름·코드·별칭으로 찾는다(네트워크 없이). */
fun searchLocal(query: String): List<Instrument> {
    val key = normalized(query)
    if (key.isEmpty()) return emptyList()
    return POPULAR_INSTRUMENTS.filter {
        normalized(it.name).contains(key) || normalized(it.symbol).contains(key) ||
            normalized(INDEX_ALIASES[it.symbol].orEmpty()).contains(key)
    }
}

/** 시세 제공처 응답의 "1,234" 형식 숫자를 읽는다. */
internal fun parseNumber(text: String): Double = text.replace(",", "").trim().toDouble()

/** NAVER 등락 방향 코드(4·5=하락, 1·2=상승, 3=보합)를 반영한 전일 대비 값. */
internal fun signedChange(amount: Double, directionCode: String): Double = when (directionCode) {
    "4", "5" -> -kotlin.math.abs(amount)
    "1", "2" -> kotlin.math.abs(amount)
    "3" -> 0.0
    else -> amount
}

/**
 * 공개 시세 조회(API 키 없음). 한국 종목·지수는 NAVER, 미국·환율은 Yahoo Finance를 쓰며
 * 정식 계약형 API가 아니므로 지연·중단·호출 제한이 있을 수 있다.
 */
class MarketClient(private val context: Context) {

    private fun get(url: String): String {
        val c = URI(url).toURL().openConnection() as HttpURLConnection
        c.connectTimeout = 8_000
        c.readTimeout = 10_000
        c.setRequestProperty("User-Agent", "Mozilla/5.0 FSSInsights/1.0")
        c.setRequestProperty("Accept", "application/json,text/xml,*/*")
        c.setRequestProperty("Referer", "https://m.stock.naver.com/")
        try {
            if (c.responseCode != 200) error("시세 제공처 응답 ${c.responseCode}")
            val out = ByteArrayOutputStream()
            c.inputStream.use { input ->
                val buffer = ByteArray(8192)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    out.write(buffer, 0, n)
                    if (out.size() > 8_000_000) error("응답 크기 초과")
                }
            }
            val charset = if (c.contentType.orEmpty().lowercase(Locale.ROOT).contains("euc-kr")) charset("EUC-KR") else Charsets.UTF_8
            return String(out.toByteArray(), charset)
        } finally {
            c.disconnect()
        }
    }

    private fun enc(value: String): String = URLEncoder.encode(value, "UTF-8")

    private fun checkedSymbol(raw: String): String {
        require(Regex("[A-Za-z0-9^.=\\-]{1,32}").matches(raw)) { "잘못된 종목 코드" }
        return raw.uppercase(Locale.ROOT)
    }

    private fun tradeTime(text: String): Long {
        if (text.isBlank()) return 0
        return runCatching { LocalDateTime.parse(text.replace(" ", "T")).atZone(ZoneId.of("Asia/Seoul")).toEpochSecond() }
            .recoverCatching { OffsetDateTime.parse(text).toEpochSecond() }
            .getOrDefault(0)
    }

    suspend fun quote(raw: String): Quote = withContext(Dispatchers.IO) {
        val symbol = checkedSymbol(raw)
        when {
            symbol == "^KS11" || symbol == "^KQ11" -> {
                // 웹 v3.13.2·v3.10.25와 같은 순서: NAVER 실시간(polling, 초 단위) → basic(1분 단위) 두 번 → 직전 NAVER 값 → 야후(20분 지연)
                val name = if (symbol == "^KS11") "KOSPI" else "KOSDAQ"
                val basic = "https://m.stock.naver.com/api/index/$name/basic"
                val q = runCatching { naverQuote("https://polling.finance.naver.com/api/realtime/domestic/index/$name", polling = true) }
                    .recoverCatching { naverQuote(basic) }
                    .recoverCatching { naverQuote(basic) }
                    .map { keepNewest(symbol, it) }
                    .getOrNull()
                if (q != null) { lastNaver[symbol] = q; q } else lastNaver[symbol] ?: yahooQuote(symbol)
            }
            Regex("[A-Z0-9]{6}\\.(KS|KQ)").matches(symbol) ->
                runCatching { naverQuote("https://m.stock.naver.com/api/stock/${symbol.substring(0, 6)}/basic") }
                    .getOrElse { yahooQuote(symbol) }
            else -> yahooQuote(symbol)
        }
    }

    /**
     * 코스피(^KS11)·코스닥(^KQ11) 투자자별 순매수 금액(억원) = KRX + NXT 합산(NAVER 증권 '투자자 동향' 자료).
     * 한쪽만 읽히거나 날짜가 다르면 같은 날짜 값만 합치고 [InvestorFlow.partial]에 빠진 쪽을 적는다. 둘 다 실패하면 예외.
     */
    suspend fun investors(raw: String): InvestorFlow = withContext(Dispatchers.IO) {
        val symbol = checkedSymbol(raw)
        require(symbol == "^KS11" || symbol == "^KQ11") { "투자자별 매매동향은 코스피·코스닥만 제공" }
        val market = if (symbol == "^KS11") "KOSPI" else "KOSDAQ"
        val results = coroutineScope {
            listOf("KRX", "NXT").map { ex -> ex to async { runCatching { exchangeFlow(market, ex) } } }.map { (ex, d) -> ex to d.await() }
        }
        val ok = results.mapNotNull { (ex, r) -> r.getOrNull()?.let { ex to it } }
        if (ok.isEmpty()) throw results.firstNotNullOfOrNull { it.second.exceptionOrNull() } ?: IllegalStateException("투자자 동향 조회 실패")
        val date = ok.maxOf { it.second.bizdate }
        val used = ok.filter { it.second.bizdate == date }
        val missing = listOf("KRX", "NXT").filter { n -> used.none { it.first == n } }
        InvestorFlow(
            date,
            used.sumOf { it.second.personal },
            used.sumOf { it.second.foreign },
            used.sumOf { it.second.institutional },
            if (missing.isEmpty()) "" else "${missing.joinToString("·")} 미반영(${used.joinToString("+") { it.first }}만 합산)"
        )
    }

    /** 한 거래소(KRX 또는 NXT)의 시장별 투자자 순매수(억원). 한 번 실패하면 한 번 더 읽는다. */
    private fun exchangeFlow(market: String, exchange: String): InvestorFlow {
        val url = "https://m.stock.naver.com/front-api/market/investorTrend?marketType=$market&tradeType=$exchange&periodType=DAILY"
        val o = try { JSONObject(get(url)) } catch (e: Exception) { Thread.sleep(1_500); JSONObject(get(url)) }
        val res = o.optJSONObject("result")
        if (!o.optBoolean("isSuccess", true) || res == null) error("투자자 동향 응답 오류")
        val items = res.optJSONArray("items") ?: error("투자자 동향 응답 오류")
        val v = mutableMapOf<String, Double>()
        for (i in 0 until items.length()) {
            val it = items.getJSONObject(i)
            val n = it.optDouble("netBuyAmount", Double.NaN)
            if (n.isFinite()) v[it.optString("investorType")] = n / 1e8 // 원 → 억원
        }
        val p = v["individual"]; val f = v["foreigner"]; val inst = v["organization"]
        if (p == null || f == null || inst == null) error("투자자 동향 값 없음")
        return InvestorFlow(res.optString("toDate").ifEmpty { res.optString("fromDate") }, p, f, inst)
    }

    /** 같은 출처에서 직전에 받은 값보다 시세 기준 시각이 과거인 응답(NAVER 서버별 갱신 차)은 버리고 직전 값을 쓴다(웹 keepNewest와 같음). */
    private val lastNaver = java.util.concurrent.ConcurrentHashMap<String, Quote>()

    private fun keepNewest(symbol: String, q: Quote): Quote {
        val prev = lastNaver[symbol] ?: return q
        val behind = prev.timeSeconds - q.timeSeconds
        return if (q.timeSeconds > 0 && prev.timeSeconds > 0 && behind in 1 until 30 * 60) prev else q
    }

    private fun naverQuote(url: String, polling: Boolean = false): Quote {
        val root = JSONObject(get(url))
        // polling 응답은 { datas: [ {...} ] } 모양
        val o = if (polling) root.optJSONArray("datas")?.optJSONObject(0) ?: error("가격 없음") else root
        val price = parseNumber(o.getString("closePrice"))
        val direction = o.optJSONObject("compareToPreviousPrice")?.optString("code").orEmpty()
        val change = signedChange(parseNumber(o.getString("compareToPreviousClosePrice")), direction)
        val previous = price - change
        if (!price.isFinite() || price <= 0 || !previous.isFinite() || previous <= 0) error("가격 없음")
        return Quote(price, previous, tradeTime(o.optString("localTradedAt")), o.optString("marketStatus"))
    }

    private fun yahooChart(symbol: String, range: String, interval: String = "1d", hosts: List<String> = listOf("query1.finance.yahoo.com", "query2.finance.yahoo.com")): JSONObject {
        var last: Exception? = null
        for (host in hosts) {
            try {
                val root = JSONObject(get("https://$host/v8/finance/chart/${enc(symbol)}?range=$range&interval=$interval"))
                val result = root.getJSONObject("chart").optJSONArray("result")
                if (result == null || result.length() == 0) error("해당 종목 시세가 없습니다")
                return result.getJSONObject(0)
            } catch (e: Exception) {
                UsageStats.recordError("api:quote")
                last = e
            }
        }
        throw last ?: IllegalStateException("시세 연결 실패")
    }

    private fun yahooQuote(symbol: String): Quote {
        // 선물(=F)은 일봉에 진행 중인 오늘 봉이 비어 와서 전일 종가를 이틀 전 종가로 잘못 잡는다. 5분봉 응답은 직전 거래일 정산가(previousClose)를 함께 주므로 그것을 쓴다.
        val future = symbol.endsWith("=F")
        val iv = if (future) "5m" else "1d"
        var chart = yahooChart(symbol, "5d", iv)
        // 야후 서버(query1/query2)마다 갱신 시점이 달라 한쪽만 하루 전 값을 줄 때가 있다(S&P 500 제보). 기준 시각이 20분 넘게 오래됐으면 두 곳을 모두 받아 가장 최신 값을 쓴다.
        fun stamp(c: JSONObject) = c.optJSONObject("meta")?.optLong("regularMarketTime", 0) ?: 0L
        if (stamp(chart) > 0 && System.currentTimeMillis() / 1000 - stamp(chart) > 20 * 60) {
            for (host in listOf("query2.finance.yahoo.com", "query1.finance.yahoo.com")) {
                val other = runCatching { yahooChart(symbol, "5d", iv, listOf(host)) }.getOrNull() ?: continue
                if (stamp(other) > stamp(chart)) chart = other
            }
        }
        val meta = chart.getJSONObject("meta")
        val price = meta.getDouble("regularMarketPrice")
        if (!price.isFinite() || price <= 0) error("유효한 가격 없음")
        val marketTime = meta.optLong("regularMarketTime", 0)
        // 지수·환율은 일별 봉에서 전일 종가를 구해 '오늘' 변동이 5일 전 기준이 되지 않게 한다.
        var previous = if (symbol.startsWith("^") || symbol.endsWith("=X")) Double.NaN else meta.optDouble("previousClose", Double.NaN)
        if (!previous.isFinite()) {
            val zone = ZoneId.of(meta.optString("exchangeTimezoneName", "America/New_York"))
            // 선물은 미국 동부 18:00(한국 08:00)에 새 거래일이 시작하므로 그 기준으로 "전 거래일"을 가린다.
            val shift = if (future) 6 * 3600L else 0L
            val latest = java.time.Instant.ofEpochSecond(marketTime + shift).atZone(zone).toLocalDate()
            val timestamps = chart.optJSONArray("timestamp")
            val closes = chart.getJSONObject("indicators").getJSONArray("quote").getJSONObject(0).getJSONArray("close")
            for (i in 0 until (timestamps?.length() ?: 0)) {
                val day = java.time.Instant.ofEpochSecond(timestamps!!.getLong(i) + shift).atZone(zone).toLocalDate()
                val close = closes.optDouble(i, Double.NaN)
                if (day.isBefore(latest) && close.isFinite() && close > 0) previous = close
            }
        }
        return Quote(price, previous.takeIf { it.isFinite() }, marketTime, meta.optString("exchangeName"))
    }

    /**
     * 당일 흐름 그래프용 5분봉. 최근 5일치를 받아 거래소 현지 날짜별로 묶는다.
     * 헤더의 등락(전일 대비)과 그래프가 어긋나지 않도록 다음 원칙을 지킨다.
     *  - 가장 최근 거래일 점이 2개만 있어도 그 날을 쓴다(장 시작 직후 전 거래일 그래프가 보이지 않게).
     *  - 기준선은 그래프가 보여 주는 날의 전 거래일 종가다. 헤더 기준 [fallbackPrevious]는 그래프가 가장 최근 거래일일 때만 쓴다.
     *  - 시세([price])가 같은 날 것이면 마지막 점을 시세로 맞춰, 출처(NAVER·Yahoo)가 달라도 끝점이 헤더 값과 같게 한다.
     */
    suspend fun intraday(raw: String, fallbackPrevious: Double?, price: Double? = null, compare: Boolean = false): IntradaySeries = withContext(Dispatchers.IO) {
        val symbol = checkedSymbol(raw)
        if (compare) runCatching { compareSeries(symbol, fallbackPrevious, price) }.getOrNull()?.let { return@withContext it }
        // 국내 지수·종목은 헤더 시세와 같은 NAVER 5분봉을 우선 쓴다(출처가 같아 끝점·기준선이 어긋나지 않는다).
        if (fallbackPrevious != null) runCatching { naverIntraday(symbol, fallbackPrevious, price) }.getOrNull()?.let { return@withContext it }
        val chart = yahooChart(symbol, "5d", "5m")
        val meta = chart.getJSONObject("meta")
        val zone = ZoneId.of(meta.optString("exchangeTimezoneName", "UTC"))
        val timestamps = chart.optJSONArray("timestamp") ?: error("분봉 자료 없음")
        val closes = chart.getJSONObject("indicators").getJSONArray("quote").getJSONObject(0).getJSONArray("close")
        val byDay = java.util.TreeMap<java.time.LocalDate, MutableList<Double>>()
        for (i in 0 until timestamps.length()) {
            val close = closes.optDouble(i, Double.NaN)
            if (!close.isFinite() || close <= 0) continue
            val day = java.time.Instant.ofEpochSecond(timestamps.getLong(i)).atZone(zone).toLocalDate()
            byDay.getOrPut(day) { ArrayList() } += close
        }
        val days = byDay.keys.toList()
        val latest = days.lastOrNull() ?: error("분봉 자료 없음")
        val pick = if ((byDay[latest]?.size ?: 0) >= MIN_INTRADAY_POINTS_OPEN) latest
            else days.lastOrNull { (byDay[it]?.size ?: 0) >= MIN_INTRADAY_POINTS } ?: latest
        val points = byDay.getValue(pick).toMutableList()
        if (points.size < 2) error("분봉 자료 부족")
        val before = days.lastOrNull { it.isBefore(pick) }?.let { byDay[it]?.last() }
        if (pick == latest && price != null && price.isFinite() && price > 0) points[points.lastIndex] = price
        IntradaySeries(points, if (pick == latest) fallbackPrevious ?: before else before ?: fallbackPrevious)
    }

    /** 오늘(KST) 5분봉. 국내 지수·종목이 아니거나 오늘 점이 2개 미만이면 null(→ Yahoo로 대체). */
    private fun naverIntraday(symbol: String, previous: Double, price: Double?): IntradaySeries? {
        val path = when {
            symbol == "^KS11" -> "index/KOSPI"
            symbol == "^KQ11" -> "index/KOSDAQ"
            Regex("[A-Z0-9]{6}\\.(KS|KQ)").matches(symbol) -> "item/${symbol.substring(0, 6)}"
            else -> return null
        }
        val day = java.time.LocalDate.now(ZoneId.of("Asia/Seoul")).format(java.time.format.DateTimeFormatter.BASIC_ISO_DATE)
        val rows = JSONArray(get("https://api.stock.naver.com/chart/domestic/$path/minute5?startDateTime=${day}0900&endDateTime=${day}1700"))
        val points = (0 until rows.length()).map { rows.getJSONObject(it).optDouble("currentPrice", Double.NaN) }
            .filter { it.isFinite() && it > 0 }.toMutableList()
        if (points.size < 2) return null
        if (price != null && price.isFinite() && price > 0) points[points.lastIndex] = price
        return IntradaySeries(points, previous)
    }

    /**
     * 전일 비교용 1분봉(24시간 지표는 5분봉). 국내 지수·종목은 NAVER, 그 밖은 Yahoo.
     * 장중이면 오늘 흐름, 마감 후·휴장·개장 전이면 마지막 거래일 하루를 보여 주고 [IntradaySeries.status]로 상황을 알린다.
     */
    private fun compareSeries(symbol: String, fallbackPrevious: Double?, price: Double?): IntradaySeries? {
        val kst = ZoneId.of("Asia/Seoul")
        val naver = naverSessions(symbol)
        val zone: ZoneId
        val days: List<SessionDay>
        val lastEpoch: Long
        val bars: Int
        val h24 = symbol.endsWith("=X") || symbol.endsWith("=F")
        val kr: Boolean
        var dayShift = 0L
        var sStart: Long? = null
        var sEnd: Long? = null
        if (naver != null) {
            zone = kst; days = naver.first; lastEpoch = naver.second; bars = 391; kr = true
        } else {
            val interval = if (h24) "5m" else "1m"
            val chart = yahooChart(symbol, if (h24) "3d" else "5d", interval)
            val meta = chart.getJSONObject("meta")
            zone = ZoneId.of(meta.optString("exchangeTimezoneName", "UTC"))
            val reg = meta.optJSONObject("currentTradingPeriod")?.optJSONObject("regular")
            if (reg != null && reg.optLong("start") > 0 && reg.optLong("end") > 0) { sStart = reg.getLong("start"); sEnd = reg.getLong("end") }
            val ts = chart.optJSONArray("timestamp") ?: return null
            val quote = chart.getJSONObject("indicators").getJSONArray("quote").getJSONObject(0)
            val cl = quote.getJSONArray("close")
            val op = quote.optJSONArray("open")
            val closes = java.util.TreeMap<java.time.LocalDate, MutableList<Double>>()
            val opens = HashMap<java.time.LocalDate, Double>()
            var last = 0L
            // 선물(=F)은 미국 동부 18:00(한국 08:00)에 새 거래일이 시작한다. 달력 날짜(자정)로 나누면 한국 저녁에 오늘 선이 일부만 채워진다.
            if (symbol.endsWith("=F") && zone.id.startsWith("America/")) dayShift = 6 * 3600L
            for (i in 0 until ts.length()) {
                val c = cl.optDouble(i, Double.NaN)
                if (!c.isFinite() || c <= 0) continue
                val day = java.time.Instant.ofEpochSecond(ts.getLong(i) + dayShift).atZone(zone).toLocalDate()
                closes.getOrPut(day) { ArrayList() } += c
                val o = op?.optDouble(i, Double.NaN) ?: Double.NaN
                if (o.isFinite() && o > 0) opens.putIfAbsent(day, o)
                last = ts.getLong(i)
            }
            days = closes.entries.filter { it.value.size >= 2 }.map { SessionDay(it.key, it.value, opens[it.key]) }
            lastEpoch = last; bars = if (h24) 288 else ASIA_BARS[zone.id] ?: 390; kr = false
        }
        if (days.size < 2) return null
        return buildCompare(days, zone, lastEpoch, bars, h24, kr, fallbackPrevious, price, sessionStart = sStart, sessionEnd = sEnd, dayShiftSec = dayShift, futuresDelay = symbol.endsWith("=F"))
    }

    /** NAVER 1분봉(09:00~15:30)을 최근 거래일별로 묶어 최소 2거래일을 돌려준다. 국내 지수·종목이 아니면 null. */
    private fun naverSessions(symbol: String): Pair<List<SessionDay>, Long>? {
        val path = when {
            symbol == "^KS11" -> "index/KOSPI"
            symbol == "^KQ11" -> "index/KOSDAQ"
            Regex("[A-Z0-9]{6}\\.(KS|KQ)").matches(symbol) -> "item/${symbol.substring(0, 6)}"
            else -> return null
        }
        val kst = ZoneId.of("Asia/Seoul")
        val fmt = java.time.format.DateTimeFormatter.BASIC_ISO_DATE
        val today = java.time.LocalDate.now(kst)
        for (span in listOf(4L, 12L)) {
            val rows = JSONArray(get("https://api.stock.naver.com/chart/domestic/$path/minute?startDateTime=${today.minusDays(span).format(fmt)}0900&endDateTime=${today.format(fmt)}1700"))
            val closes = java.util.TreeMap<String, MutableList<Double>>()
            val opens = HashMap<String, Double>()
            var lastKey = ""
            for (i in 0 until rows.length()) {
                val row = rows.getJSONObject(i)
                val dt = row.optString("localDateTime")
                if (dt.length < 12) continue
                val hhmm = dt.substring(8, 12).toIntOrNull() ?: continue
                val c = row.optDouble("currentPrice", Double.NaN)
                val limit = KRX_LATE_OPEN[java.time.LocalDate.parse(dt.substring(0, 8), fmt)]?.close?.let { it.hour * 100 + it.minute } ?: 1530
                if (hhmm < 900 || hhmm > limit || !c.isFinite() || c <= 0) continue
                closes.getOrPut(dt.substring(0, 8)) { ArrayList() } += c
                val o = row.optDouble("openPrice", Double.NaN)
                if (o.isFinite() && o > 0) opens.putIfAbsent(dt.substring(0, 8), o)
                lastKey = dt
            }
            val days = closes.entries.filter { it.value.size >= 2 }
                .map { SessionDay(java.time.LocalDate.parse(it.key, fmt), it.value, opens[it.key]) }
            if (days.size >= 2) {
                val lastEpoch = java.time.LocalDateTime.parse(lastKey, java.time.format.DateTimeFormatter.ofPattern("yyyyMMddHHmmss")).atZone(kst).toEpochSecond()
                return days to lastEpoch
            }
        }
        return null
    }

    /** 최근 1년 일별 종가. 1시간 동안은 캐시 파일을 쓴다. */
    suspend fun history(raw: String): PriceHistory = withContext(Dispatchers.IO) {
        val symbol = checkedSymbol(raw)
        val file = File(context.cacheDir, "market-history-" + symbol.replace(Regex("[^A-Za-z0-9]"), "_") + ".json")
        if (file.exists() && System.currentTimeMillis() - file.lastModified() < 3_600_000) {
            runCatching { return@withContext decodeHistory(JSONObject(file.readText())) }
        }
        val result = runCatching { yahooHistory(symbol) }.getOrElse {
            if (!Regex("[A-Z0-9]{6}\\.(KS|KQ)").matches(symbol)) throw it
            naverHistory(symbol.substring(0, 6))
        }
        runCatching { file.writeText(encodeHistory(result).toString()) }
        result
    }

    private fun encodeHistory(h: PriceHistory) =
        JSONObject().put("closes", JSONArray(h.closes)).put("high", h.high).put("low", h.low).put("dates", JSONArray(h.dates))

    private fun decodeHistory(o: JSONObject): PriceHistory {
        val a = o.getJSONArray("closes")
        val d = o.optJSONArray("dates")
        val dates = if (d != null && d.length() == a.length()) (0 until d.length()).map { d.getString(it) } else emptyList()
        return PriceHistory((0 until a.length()).map { a.getDouble(it) }, o.getDouble("high"), o.getDouble("low"), dates)
    }

    private fun yahooHistory(symbol: String): PriceHistory {
        val chart = yahooChart(symbol, "1y")
        val values = chart.getJSONObject("indicators").getJSONArray("quote").getJSONObject(0)
        val closes = values.getJSONArray("close")
        val highs = values.getJSONArray("high")
        val lows = values.getJSONArray("low")
        val points = ArrayList<Double>()
        val days = ArrayList<String>()
        val stamps = chart.optJSONArray("timestamp")
        val zone = ZoneId.of(chart.optJSONObject("meta")?.optString("exchangeTimezoneName", "UTC") ?: "UTC")
        var high = -Double.MAX_VALUE
        var low = Double.MAX_VALUE
        for (i in 0 until closes.length()) {
            val close = closes.optDouble(i, Double.NaN)
            if (!close.isFinite()) continue
            days += if (stamps != null) java.time.Instant.ofEpochSecond(stamps.getLong(i)).atZone(zone).toLocalDate().toString().replace("-", "") else ""

            highs.optDouble(i, close).takeIf { it.isFinite() }?.let { high = maxOf(high, it) }
            lows.optDouble(i, close).takeIf { it.isFinite() }?.let { low = minOf(low, it) }
            points += close
        }
        if (points.size < 2) error("1년 차트 자료가 부족합니다")
        return PriceHistory(points, high, low, if (days.all { it.isNotEmpty() }) days else emptyList())
    }

    /** NAVER 일봉 XML: item data="날짜|시가|고가|저가|종가|거래량". */
    private fun naverHistory(code: String): PriceHistory {
        val xml = get("https://fchart.stock.naver.com/sise.nhn?symbol=$code&timeframe=day&count=260&requestType=0")
        val points = ArrayList<Double>()
        val days = ArrayList<String>()
        var high = -Double.MAX_VALUE
        var low = Double.MAX_VALUE
        val cutoff = java.time.LocalDate.now(ZoneId.of("Asia/Seoul")).minusYears(1)
        for (m in Regex("<item data=\"([^\"]+)\"").findAll(xml)) {
            val v = m.groupValues[1].split("|")
            if (v.size < 5) continue
            val day = runCatching { java.time.LocalDate.parse(v[0], java.time.format.DateTimeFormatter.BASIC_ISO_DATE) }.getOrNull() ?: continue
            if (day.isBefore(cutoff)) continue
            val close = parseNumber(v[4])
            if (close <= 0) continue
            high = maxOf(high, parseNumber(v[2]))
            low = minOf(low, parseNumber(v[3]))
            points += close
            days += v[0]
        }
        if (points.size < 2) error("차트 자료 없음")
        return PriceHistory(points, high, low, days)
    }

    private fun etfCatalog(): List<Instrument> {
        val prefs = context.getSharedPreferences("market_catalog", Context.MODE_PRIVATE)
        val cached = prefs.getString("etfs", "").orEmpty()
        fun decode(text: String): List<Instrument> {
            val a = JSONArray(text)
            return (0 until a.length()).map { a.getJSONObject(it) }.map {
                Instrument(it.getString("symbol"), it.getString("name"), "KRW", Instrument.TYPE_ETF)
            }
        }
        if (cached.isNotEmpty() && System.currentTimeMillis() - prefs.getLong("time", 0) < 86_400_000) return decode(cached)
        return try {
            val items = JSONObject(get("https://finance.naver.com/api/sise/etfItemList.nhn")).getJSONObject("result").getJSONArray("etfItemList")
            val out = JSONArray()
            for (i in 0 until items.length()) {
                val item = items.getJSONObject(i)
                val code = item.getString("itemcode").uppercase(Locale.ROOT)
                if (Regex("[A-Z0-9]{6}").matches(code)) out.put(JSONObject().put("symbol", "$code.KS").put("name", item.getString("itemname")))
            }
            if (out.length() == 0) error("ETF 목록 없음")
            prefs.edit().putString("etfs", out.toString()).putLong("time", System.currentTimeMillis()).apply()
            decode(out.toString())
        } catch (e: Exception) {
            UsageStats.recordError("api:search")
            if (cached.isNotEmpty()) decode(cached) else throw e
        }
    }

    /** 이름·코드로 한국/미국 주식·ETF·지수를 찾는다. 내장 목록 → NAVER ETF·자동완성 → Yahoo 순서. */
    suspend fun search(query: String): List<Instrument> = withContext(Dispatchers.IO) {
        require(query.length <= 80) { "검색어가 너무 깁니다" }
        val key = normalized(query)
        val out = LinkedHashMap<String, Instrument>()
        searchLocal(query).forEach { out[it.symbol] = it }
        var last: Exception? = null
        runCatching {
            etfCatalog().filter { normalized(it.name).contains(key) || normalized(it.symbol).contains(key) }
                .sortedBy { val n = normalized(it.name); if (n == key) 0 else if (n.startsWith(key)) 1 else 2 }
                .forEach { out.putIfAbsent(it.symbol, it) }
        }.onFailure { last = it as? Exception }
        runCatching {
            collectDomestic(JSONObject(get("https://m.stock.naver.com/front-api/search/autoComplete?query=${enc(query)}&target=stock,index")), out)
        }.onFailure { last = it as? Exception }
        val hasHangul = Regex(".*[가-힣].*").matches(query)
        if (!(out.isNotEmpty() && hasHangul)) {
            runCatching {
                val path = "/v1/finance/search?q=${enc(query)}&quotesCount=20&newsCount=0"
                val body = runCatching { get("https://query1.finance.yahoo.com$path") }.getOrElse { get("https://query2.finance.yahoo.com$path") }
                val quotes = JSONObject(body).optJSONArray("quotes") ?: JSONArray()
                for (i in 0 until quotes.length()) {
                    val v = quotes.getJSONObject(i)
                    val kind = v.optString("quoteType")
                    val symbol = v.optString("symbol")
                    val korean = symbol.endsWith(".KS") || symbol.endsWith(".KQ") || symbol == "^KS11" || symbol == "^KQ11"
                    val us = v.optString("exchange") in US_EXCHANGES ||
                        (kind == "INDEX" && Regex("\\^[A-Z0-9]{2,8}").matches(symbol))
                    if ((korean || us) && kind in setOf("EQUITY", "ETF", "INDEX")) {
                        out.putIfAbsent(symbol, Instrument(symbol, v.optString("shortname", v.optString("longname", symbol)), if (korean) "KRW" else "USD", kind))
                    }
                }
            }.onFailure { last = it as? Exception }
        }
        if (out.isEmpty() && last != null) throw IllegalStateException("검색 연결 실패 · 종목 코드로 다시 검색해 주세요", last)
        out.values.toList()
    }

    private fun collectDomestic(value: Any?, out: MutableMap<String, Instrument>) {
        when (value) {
            is JSONObject -> {
                val code = value.optString("code")
                val name = value.optString("name")
                val reuters = value.optString("reutersCode")
                val isStock = value.optString("url").contains("/domestic/stock/") || Regex("[A-Z0-9]{6}\\.(KS|KQ)").matches(reuters)
                if (Regex("[A-Z0-9]{6}").matches(code) && name.isNotEmpty() && isStock) {
                    val symbol = if (Regex("[A-Z0-9]{6}\\.(KS|KQ)").matches(reuters)) reuters
                    else code + if (value.optString("typeName").contains("코스닥")) ".KQ" else ".KS"
                    out.putIfAbsent(symbol, Instrument(symbol, name, "KRW", Instrument.TYPE_EQUITY))
                    return
                }
                for (k in value.keys()) collectDomestic(value.opt(k), out)
            }
            is JSONArray -> for (i in 0 until value.length()) collectDomestic(value.opt(i), out)
        }
    }

    private companion object {
        const val MIN_INTRADAY_POINTS = 6
        const val MIN_INTRADAY_POINTS_OPEN = 2
        val US_EXCHANGES = setOf("NMS", "NYQ", "NGM", "NCM", "ASE", "PCX", "BTS", "NASDAQ", "NYSE", "NYSEArca")
    }
}
