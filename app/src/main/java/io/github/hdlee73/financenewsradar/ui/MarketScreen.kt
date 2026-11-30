package io.github.hdlee73.financenewsradar.ui

import android.app.Application
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewModelScope
import io.github.hdlee73.financenewsradar.data.ADR_PLACEHOLDER
import io.github.hdlee73.financenewsradar.data.BRIEFING_EXCLUDED_DEFAULT
import io.github.hdlee73.financenewsradar.data.DEFAULT_PANEL_SLOTS
import io.github.hdlee73.financenewsradar.data.InvestorFlow
import io.github.hdlee73.financenewsradar.data.INDEX_CHOICES
import io.github.hdlee73.financenewsradar.data.IndexSelection
import io.github.hdlee73.financenewsradar.data.Instrument
import io.github.hdlee73.financenewsradar.data.IntradaySeries
import io.github.hdlee73.financenewsradar.data.KOREA_INDEXES
import io.github.hdlee73.financenewsradar.data.MarketClient
import io.github.hdlee73.financenewsradar.data.PANEL_CATALOG
import io.github.hdlee73.financenewsradar.data.POPULAR_INSTRUMENTS
import io.github.hdlee73.financenewsradar.data.PriceHistory
import io.github.hdlee73.financenewsradar.data.Quote
import io.github.hdlee73.financenewsradar.data.DEFAULT_BRIEFING_MACRO
import io.github.hdlee73.financenewsradar.data.DEFAULT_BRIEFING_STATS
import io.github.hdlee73.financenewsradar.data.DEFAULT_MARKET_STATS
import io.github.hdlee73.financenewsradar.data.DEFAULT_MACRO
import io.github.hdlee73.financenewsradar.data.MACRO_CATALOG
import io.github.hdlee73.financenewsradar.data.STAT_CATALOG
import io.github.hdlee73.financenewsradar.data.StatSelection
import io.github.hdlee73.financenewsradar.data.StatItem
import io.github.hdlee73.financenewsradar.data.KofiaApi
import io.github.hdlee73.financenewsradar.data.KofiaGroup
import io.github.hdlee73.financenewsradar.data.StatsApi
import io.github.hdlee73.financenewsradar.data.periodLabel
import io.github.hdlee73.financenewsradar.data.WatchlistStore
import io.github.hdlee73.financenewsradar.data.panelSlots
import io.github.hdlee73.financenewsradar.data.searchLocal
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

data class MarketUiState(
    /** 증시동향·브리핑에 보일 지수·환율·금리 선택. */
    val indexes: IndexSelection = IndexSelection(
        (KOREA_INDEXES.map { it.symbol } + DEFAULT_PANEL_SLOTS).toSet(),
        (KOREA_INDEXES.map { it.symbol } + DEFAULT_PANEL_SLOTS).toSet() - BRIEFING_EXCLUDED_DEFAULT
    ),
    /** 지수 칸 그래프용 당일(장 마감 후엔 직전 거래일) 분봉. */
    val intraday: Map<String, IntradaySeries> = emptyMap(),
    val watch: List<Instrument> = emptyList(),
    /** 관심종목 카드 그래프 종류(전체 공통): true면 당일, false면 1년 추이. */
    val watchIntraday: Boolean = true,
    /** 증시동향 지수 칸 그래프 종류: true면 당일, false면 1년 추이. */
    val indexIntraday: Boolean = true,
    val quotes: Map<String, Quote> = emptyMap(),
    /** 코스피·코스닥 투자자별 순매수(심볼 → 금액). */
    val investors: Map<String, InvestorFlow> = emptyMap(),
    val histories: Map<String, PriceHistory> = emptyMap(),
    val isRefreshing: Boolean = false,
    val failed: Boolean = false,
    /** 한국은행 ECOS 기반 국내 금융 통계(서버 /stats). 못 가져온 항목은 없다. */
    val stats: List<StatItem> = emptyList(),
    /** 고른 통계 중 서버가 값을 주지 않은 것(서버에 없거나 한국은행에 값이 없음). */
    val statsMissing: Set<String> = emptySet(),
    /** 서버가 알려 준 통계별 못 받은 사유(id → 사유). */
    val statsReasons: Map<String, String> = emptyMap(),
    /** 통계를 받는 중(선택을 바꾼 직후 포함). */
    val statsLoading: Boolean = false,
    /** 거시경제 지표(한국은행 ECOS, 서버 /stats)와 사용자가 고른 지표 id. */
    val macro: List<StatItem> = emptyList(),
    val macroSelection: Set<String> = DEFAULT_MACRO.toSet(),
    val macroBriefing: Set<String> = DEFAULT_BRIEFING_MACRO.toSet(),
    val macroMissing: Set<String> = emptySet(),
    val macroReasons: Map<String, String> = emptyMap(),
    val macroLoading: Boolean = false,
    /** 금융투자협회 자본시장 통계(펀드·자금동향). */
    val kofia: List<KofiaGroup> = emptyList(),
    val kofiaLoading: Boolean = false,
    val kofiaFailed: Boolean = false,
    /** 자본시장 통계에서 사용자가 숨긴 항목 키. */
    val kofiaHidden: Set<String> = emptySet(),
    /** 사용자가 고른 국내 금융 통계(시장동향 탭 / 오늘의 브리핑). */
    val statSelection: StatSelection = StatSelection(DEFAULT_MARKET_STATS.toSet(), DEFAULT_BRIEFING_STATS.toSet())
)

class MarketViewModel(application: Application) : AndroidViewModel(application) {
    private val client = MarketClient(application)
    private val store = WatchlistStore(application)
    private val statsApi = StatsApi(application)
    private val kofiaApi = KofiaApi()
    private var kofiaLoadedAt = 0L
    private var statsLoadedAt = 0L
    /** 통계 요청 번호. 선택을 바꾼 뒤 늦게 도착한 이전 요청의 응답이 새 결과를 덮어쓰지 않게 한다. */
    private var statsRequest = 0
    private var macroLoadedAt = 0L
    private var macroRequest = 0
    private val _state = MutableStateFlow(MarketUiState(watch = store.load(), indexes = store.loadIndexSelection(), statSelection = store.loadStatSelection(), macroSelection = store.loadMacroSelection(), macroBriefing = store.loadMacroBriefing(), kofiaHidden = store.loadKofiaHidden(), watchIntraday = store.loadWatchIntraday(), indexIntraday = store.loadIndexIntraday()))
    val state: StateFlow<MarketUiState> = _state.asStateFlow()
    private var refreshJob: Job? = null
    private val chartFailedAt = HashMap<String, Long>()
    private val intradayTriedAt = HashMap<String, Long>()

    init {
        // 앞서 설치한 테스트 빌드가 넣어 둔 마이크론 대용 항목도 ADR 자리표시로 바꾼다.
        if (_state.value.watch.any { it.symbol == "MU" && it.name.contains("ADR 대용") }) {
            setWatch(_state.value.watch.map { if (it.symbol == "MU" && it.name.contains("ADR 대용")) it.copy(symbol = ADR_PLACEHOLDER, name = "SK하이닉스 ADR") else it })
        }
        if (_state.value.watch.any { it.symbol == ADR_PLACEHOLDER }) resolveAdr()
    }

    /** SK하이닉스 미국 상장 종목(ADR)을 Yahoo 검색으로 찾아 자리표시 항목을 실제 티커로 바꾼다. */
    private fun resolveAdr() {
        viewModelScope.launch {
            val search = runCatching { client.search("SK hynix") }
            val found = search.getOrNull()
                ?.firstOrNull { !it.isKorean && !it.isIndex && it.name.contains("hynix", ignoreCase = true) }
            val current = _state.value.watch
            if (found != null) {
                val exists = current.any { it.symbol == found.symbol }
                setWatch(current.mapNotNull {
                    if (it.symbol != ADR_PLACEHOLDER) it else if (exists) null else it.copy(symbol = found.symbol, name = "SK하이닉스 ADR")
                })
                refresh()
            } else if (search.isSuccess) {
                // 검색은 됐는데 미국 상장 종목이 없을 때만 목록에서 뺀다(네트워크 오류면 다음 실행에서 다시 시도).
                setWatch(current.filterNot { it.symbol == ADR_PLACEHOLDER })
            }
        }
    }

    /** 지수 패널과 관심종목 시세를 불러온다. 한꺼번에 6개까지만 동시에 요청한다. */
    fun refresh() {
        if (refreshJob?.isActive == true) return
        refreshJob = viewModelScope.launch {
            _state.update { it.copy(isRefreshing = true) }
            val symbols = (indexSymbols() + _state.value.watch.map { it.symbol }).distinct()
            var anyFailed = false
            symbols.chunked(6).forEach { chunk ->
                coroutineScope {
                    chunk.map { symbol ->
                        async {
                            runCatching { client.quote(symbol) }
                                .onSuccess { q -> _state.update { it.copy(quotes = it.quotes + (symbol to q)) } }
                                .onFailure { anyFailed = true }
                        }
                    }.awaitAll()
                }
            }
            _state.update { it.copy(isRefreshing = false, failed = anyFailed) }
            loadInvestors()
            loadIntraday()
            loadCharts()
            loadStats()
            loadMacro()
            loadKofia()
        }
    }

    /** 지수 패널에 쓰는 심볼(코스피·코스닥은 항상 받고, 고른 지표를 더한다). */
    private fun indexSymbols(): List<String> = (KOREA_INDEXES.map { it.symbol } + _state.value.indexes.all).distinct()

    /** 국내 금융 통계는 일·월·분기 자료라 30분에 한 번만 받는다. [force]면 선택을 바꾼 직후처럼 바로 다시 받는다. */
    private suspend fun loadStats(force: Boolean = false) {
        if (!force && System.currentTimeMillis() - statsLoadedAt < 1_800_000) return
        statsLoadedAt = System.currentTimeMillis()
        val request = ++statsRequest
        val ids = _state.value.statSelection.all
        _state.update { it.copy(statsLoading = true) }
        runCatching { statsApi.load(ids) }
            .onSuccess { result ->
                // 그 사이 선택이 또 바뀌었으면 이 응답은 버린다(새 요청이 결과를 채운다).
                if (request != statsRequest) return@onSuccess
                if (result.items.isEmpty()) statsLoadedAt = 0L
                _state.update { it.copy(stats = result.items.ifEmpty { it.stats }, statsMissing = result.missing, statsReasons = result.reasons, statsLoading = false) }
            }
            .onFailure { if (request == statsRequest) { statsLoadedAt = 0L; _state.update { it.copy(statsLoading = false) } } }
    }

    /** 거시경제 지표는 월·분기 자료가 중심이라 30분에 한 번만 받는다. [force]면 선택을 바꾼 직후처럼 바로 다시 받는다. */
    private suspend fun loadMacro(force: Boolean = false) {
        if (!force && System.currentTimeMillis() - macroLoadedAt < 1_800_000) return
        macroLoadedAt = System.currentTimeMillis()
        val request = ++macroRequest
        val ids = MACRO_CATALOG.map { it.id }.filter { it in _state.value.macroSelection || it in _state.value.macroBriefing }
        if (ids.isEmpty()) { _state.update { it.copy(macroLoading = false) }; return }
        _state.update { it.copy(macroLoading = true) }
        runCatching { statsApi.load(ids) }
            .onSuccess { result ->
                if (request != macroRequest) return@onSuccess
                // 서버가 아직 거시경제 지표를 모르면 기본 통계 묶음을 돌려주므로, 요청한 id만 남긴다.
                val items = result.items.filter { it.id in ids }
                if (items.isEmpty()) macroLoadedAt = 0L
                _state.update { it.copy(macro = items.ifEmpty { it.macro }, macroMissing = result.missing, macroReasons = result.reasons, macroLoading = false) }
            }
            .onFailure { if (request == macroRequest) { macroLoadedAt = 0L; _state.update { it.copy(macroLoading = false) } } }
    }

    /** 거시경제 지표 선택을 저장하고 바로 다시 받아 온다. */
    fun setMacroSelection(ids: Set<String>, briefing: Set<String>) {
        store.saveMacroSelection(ids)
        store.saveMacroBriefing(briefing)
        _state.update { it.copy(macroSelection = ids, macroBriefing = briefing) }
        viewModelScope.launch { loadMacro(force = true) }
    }

    /** 자본시장 통계(펀드·자금동향)는 일 단위 자료라 10분에 한 번만 받는다. */
    private suspend fun loadKofia() {
        if (System.currentTimeMillis() - kofiaLoadedAt < 600_000) return
        kofiaLoadedAt = System.currentTimeMillis()
        _state.update { it.copy(kofiaLoading = true) }
        runCatching { kofiaApi.load() }
            .onSuccess { groups ->
                _state.update { it.copy(kofia = groups, kofiaLoading = false, kofiaFailed = false) }
                // 웹이 읽도록 서버에 올린다(실패해도 화면에는 영향 없음).
                viewModelScope.launch { runCatching { kofiaApi.upload(groups) } }
            }
            .onFailure { kofiaLoadedAt = 0L; _state.update { it.copy(kofiaLoading = false, kofiaFailed = true) } }
    }

    /** 자본시장 통계에서 보지 않을 항목을 저장한다. */
    fun setKofiaHidden(hidden: Set<String>) {
        store.saveKofiaHidden(hidden)
        _state.update { it.copy(kofiaHidden = hidden) }
    }

    /** 통계 선택을 저장하고, 새로 고른 통계를 바로 다시 받아 온다. */
    fun setStatSelection(selection: StatSelection) {
        store.saveStatSelection(selection)
        _state.update { it.copy(statSelection = selection) }
        viewModelScope.launch { loadStats(force = true) }
    }

    /** 관심종목 그래프를 1년 추이/당일 중 고르고 저장한다. 당일을 고르면 분봉을 바로 받는다. */
    fun setWatchIntraday(value: Boolean) {
        store.saveWatchIntraday(value)
        _state.update { it.copy(watchIntraday = value) }
        if (value) viewModelScope.launch { loadIntraday() }
    }

    /** 증시동향 지수 칸 그래프를 당일/1년 추이 중 고르고 저장한다. 1년을 고르면 일별 시세를 바로 받는다. */
    fun setIndexIntraday(value: Boolean) {
        store.saveIndexIntraday(value)
        _state.update { it.copy(indexIntraday = value) }
        if (value) viewModelScope.launch { loadIntraday() } else viewModelScope.launch { loadCharts() }
    }

    /** 증시동향·브리핑에 보일 지표 선택을 저장하고 시세를 다시 받아 온다. */
    fun setIndexSelection(selection: IndexSelection) {
        store.saveIndexSelection(selection)
        _state.update { it.copy(indexes = selection) }
        refresh()
    }

    /** 지수 패널만 가볍게 갱신(화면이 열려 있는 동안 10초마다). */
    fun refreshPanel() {
        viewModelScope.launch {
            indexSymbols().map { symbol ->
                async { runCatching { client.quote(symbol) }.onSuccess { q -> _state.update { it.copy(quotes = it.quotes + (symbol to q)) } } }
            }.awaitAll()
            loadInvestors()
            loadIntraday()
        }
    }

    /** 코스피·코스닥 투자자별 순매수를 받는다(실패하면 직전 값을 그대로 둔다). */
    private suspend fun loadInvestors() {
        KOREA_INDEXES.map { it.symbol }.map { symbol ->
            viewModelScope.async { runCatching { client.investors(symbol) }.onSuccess { f -> _state.update { it.copy(investors = it.investors + (symbol to f)) } } }
        }.awaitAll()
    }

    /** 지수 칸 그래프(당일 분봉)를 1분에 한 번만 다시 받는다. 실패해도 1분 뒤에 다시 시도한다. */
    private suspend fun loadIntraday() {
        val now = System.currentTimeMillis()
        val symbols = if (_state.value.watchIntraday) (indexSymbols() + _state.value.watch.map { it.symbol }).distinct() else indexSymbols()
        val todo = symbols.filter { now - (intradayTriedAt[it] ?: 0) > 60_000 }
        todo.forEach { intradayTriedAt[it] = now }
        todo.chunked(4).forEach { chunk ->
            coroutineScope {
                chunk.map { symbol ->
                    async {
                        runCatching { client.intraday(symbol, _state.value.quotes[symbol]?.previous, _state.value.quotes[symbol]?.price, compare = true) }
                            .onSuccess { series -> _state.update { it.copy(intraday = it.intraday + (symbol to series)) } }
                    }
                }.awaitAll()
            }
        }
    }

    private suspend fun loadCharts() {
        val now = System.currentTimeMillis()
        val symbols = (_state.value.watch.map { it.symbol } + if (_state.value.indexIntraday) emptyList() else indexSymbols()).distinct()
        val todo = symbols.filter {
            it !in _state.value.histories && now - (chartFailedAt[it] ?: 0) > 60_000
        }
        todo.chunked(2).forEach { chunk ->
            coroutineScope {
                chunk.map { symbol ->
                    async {
                        runCatching { client.history(symbol) }
                            .onSuccess { h -> _state.update { it.copy(histories = it.histories + (symbol to h)) } }
                            .onFailure { chartFailedAt[symbol] = System.currentTimeMillis() }
                    }
                }.awaitAll()
            }
        }
    }

    private fun setWatch(list: List<Instrument>) {
        store.save(list)
        _state.update { it.copy(watch = list) }
    }

    fun add(items: List<Instrument>) {
        val existing = _state.value.watch.map { it.symbol }.toSet()
        val fresh = items.filter { it.symbol !in existing }
        if (fresh.isEmpty()) return
        setWatch(_state.value.watch + fresh)
        refresh()
    }

    fun remove(item: Instrument) = setWatch(_state.value.watch.filterNot { it.symbol == item.symbol })

    fun move(item: Instrument, offset: Int) {
        val list = _state.value.watch.toMutableList()
        val from = list.indexOfFirst { it.symbol == item.symbol }
        val to = from + offset
        if (from < 0 || to !in list.indices) return
        list.add(to, list.removeAt(from))
        setWatch(list)
    }

    suspend fun search(query: String): List<Instrument> = client.search(query)
}

private val UpColor = Color(0xFFDC5C60)
private val DownColor = Color(0xFF4B7BC8)
private val ChartColor = Color(0xFF62A893)
private val SoftFill = Color(0xFFEAF2FB)
private val SoftLine = Color(0xFFE3ECF6)

@Composable
internal fun changeColor(change: Double?): Color = when {
    change == null || change == 0.0 -> MaterialTheme.colorScheme.onSurfaceVariant
    change > 0 -> UpColor
    else -> DownColor
}

private fun grouped(value: Double, digits: Int): String =
    String.format(Locale.KOREA, "%,.${digits}f", value)

/** 상승은 ▲, 하락은 ▼로 표시한다(+/- 부호는 쓰지 않는다). */
private fun signed(value: Double, digits: Int, suffix: String = ""): String =
    (if (value > 0) "▲" else if (value < 0) "▼" else "") + grouped(kotlin.math.abs(value), digits) + suffix

/** 대비 금액과 등락률을 "▼92.30 (▼1.30%)"처럼 등락률을 괄호 안에 묶어 표시한다. */
internal fun deltaText(item: Instrument, quote: Quote): String? =
    quote.change?.let { "${signed(it, changeDigits(item))} (${signed(quote.changePercent ?: 0.0, 2, "%")})" }

internal fun priceText(item: Instrument, value: Double): String = when {
    item.type == Instrument.TYPE_FX -> grouped(value, 2) + if (item.currency == "KRW") "원" else ""
    item.type == Instrument.TYPE_RATE -> grouped(value, 3) + "%"
    item.isIndex -> grouped(value, 2)
    item.currency == "USD" -> "$" + grouped(value, 2)
    else -> grouped(value, 0) + "원"
}

private fun changeDigits(item: Instrument) = if (item.isIndex || item.currency == "USD" || item.type == Instrument.TYPE_FX) 2 else 0

private val StampFormat = DateTimeFormatter.ofPattern("M. d. HH:mm:ss", Locale.KOREA).withZone(ZoneId.of("Asia/Seoul"))

private fun stamp(quote: Quote?): String = when {
    quote == null -> "시세 연결 중"
    quote.timeSeconds == 0L -> "기준시각 없음"
    else -> StampFormat.format(Instant.ofEpochSecond(quote.timeSeconds)) + " 기준" + when {
        quote.market == "OPEN" -> " · 장중 · 5초 갱신"
        quote.market == "CLOSE" -> " · 장마감"
        System.currentTimeMillis() / 1000 - quote.timeSeconds > 300 -> " · 지연/장마감"
        else -> " · 최근 시세"
    }
}

/** 금융시장 동향 탭: 증시동향(지수·환율 패널, 관심종목)과 국내 금융 통계. */
@Composable
fun MarketScreen(viewModel: MarketViewModel, modifier: Modifier = Modifier) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var adding by remember { mutableStateOf(false) }
    var editing by rememberSaveable { mutableStateOf(false) }
    var watchCollapsed by rememberSaveable { mutableStateOf(false) }
    var removing by remember { mutableStateOf<Instrument?>(null) }
    var indexPicking by remember { mutableStateOf(false) }
    var statPicking by remember { mutableStateOf(false) }
    var kofiaPicking by remember { mutableStateOf(false) }
    var macroPicking by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()

    // 화면이 보이는 동안만 갱신한다(탭을 벗어나거나 앱이 백그라운드로 가면 중단, 돌아오면 바로 한 번 갱신): 지수 5초, 전체 20초.
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            viewModel.refresh()
            var tick = 0
            while (true) {
                delay(5_000)
                tick++
                if (tick % 4 == 0) viewModel.refresh() else viewModel.refreshPanel()
            }
        }
    }

    Box(modifier.fillMaxSize()) {
    LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 0.dp, bottom = 16.dp)) {
        item {
            // 목록의 좌우 여백(12dp)을 넘어 화면 전체 폭으로 그린다.
            LargeTitle(
                "금융시장 동향 및 거시경제 지표", subtitle = "지수·환율·금리·거시경제 지표를 한눈에",
                modifier = Modifier.layout { measurable, constraints ->
                    val extra = 24.dp.roundToPx()
                    val placeable = measurable.measure(constraints.copy(minWidth = constraints.maxWidth + extra, maxWidth = constraints.maxWidth + extra))
                    layout(constraints.maxWidth, placeable.height) { placeable.place(-extra / 2, 0) }
                }
            ) {
                IconButton(onClick = viewModel::refresh, enabled = !state.isRefreshing) {
                    Icon(Icons.Default.Refresh, contentDescription = "시세 새로고침")
                }
            }
        }
        item {
            SubHeading("증시동향") {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SoftButton(onClick = { viewModel.setIndexIntraday(!state.indexIntraday) }) { Text(if (state.indexIntraday) "그래프: 당일" else "그래프: 1년", fontSize = 12.sp) }
                    SoftButton(onClick = { indexPicking = true }) { Text("지표 선택", fontSize = 12.sp) }
                }
            }
        }
        item { IndexPanel(state) }
        item {
            WatchSection(
                state = state,
                collapsed = watchCollapsed,
                editing = editing,
                onToggleCollapsed = { watchCollapsed = !watchCollapsed },
                onToggleEditing = { editing = !editing },
                onChartMode = viewModel::setWatchIntraday,
                onAdd = { adding = true },
                onMove = viewModel::move,
                onRemove = { removing = it }
            )
        }
        item { StatsPanel(state, state.statSelection.market) { statPicking = true } }
        item { MacroPanel(state) { macroPicking = true } }
        item { CapitalMarketPanel(state.kofia, state.kofiaHidden, state.kofiaLoading, state.kofiaFailed) { kofiaPicking = true } }
        item {
            Text(
                if (state.failed) "일부 시세를 불러오지 못했습니다. 새로고침으로 다시 시도해 주세요."
                else "공개 시세 기반이라 지연되거나 중단될 수 있습니다. 국내는 NAVER, 해외·환율은 Yahoo Finance. CME 선물(나스닥100선물 등)은 약 10분 지연됩니다.",
                Modifier.fillMaxWidth().padding(horizontal = 2.dp, vertical = 14.dp),
                style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }

    ScrollToTopButton(listState)
    }

    removing?.let { item ->
        AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text("관심종목 삭제") },
            text = { Text("${item.name}을(를) 관심종목에서 삭제할까요?") },
            confirmButton = { TextButton(onClick = { viewModel.remove(item); removing = null }) { Text("삭제") } },
            dismissButton = { TextButton(onClick = { removing = null }) { Text("취소") } }
        )
    }
    if (statPicking) {
        StatPickerDialog(state.statSelection, onDismiss = { statPicking = false }) { viewModel.setStatSelection(it); statPicking = false }
    }
    if (macroPicking) {
        MacroPickerDialog(state.macroSelection, state.macroBriefing, onDismiss = { macroPicking = false }) { market, briefing -> viewModel.setMacroSelection(market, briefing); macroPicking = false }
    }
    if (kofiaPicking) {
        KofiaPickerDialog(state.kofia, state.kofiaHidden, onDismiss = { kofiaPicking = false }) { viewModel.setKofiaHidden(it); kofiaPicking = false }
    }
    if (indexPicking) {
        IndexPickerDialog(state.indexes, onDismiss = { indexPicking = false }) { viewModel.setIndexSelection(it); indexPicking = false }
    }
    if (adding) {
        AddInstrumentDialog(
            owned = state.watch.map { it.symbol }.toSet(),
            search = viewModel::search,
            onDismiss = { adding = false },
            onConfirm = { viewModel.add(it); adding = false }
        )
    }
}

/** 소제목(증시동향, 국내 금융 통계): 왼쪽에 강조선을 두고 오른쪽 끝에 선택 버튼 등을 둔다. */
@Composable
internal fun SubHeading(title: String, trailing: @Composable () -> Unit = {}) {
    Row(Modifier.fillMaxWidth().padding(start = 2.dp, top = 6.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(4.dp).height(18.dp).background(MaterialTheme.colorScheme.primary, RoundedCornerShape(2.dp)))
        Text(title, Modifier.weight(1f).padding(start = 8.dp), style = MaterialTheme.typography.titleLarge.copy(fontSize = 18.sp))
        trailing()
    }
}

@Composable
internal fun SoftButton(onClick: () -> Unit, enabled: Boolean = true, content: @Composable () -> Unit) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(6.dp),
        color = if (isSystemInDarkTheme()) MaterialTheme.colorScheme.surfaceVariant else SoftFill,
        border = BorderStroke(1.dp, if (isSystemInDarkTheme()) MaterialTheme.colorScheme.outlineVariant else SoftLine)
    ) {
        Box(Modifier.heightIn(min = 36.dp).widthIn(min = 36.dp).padding(horizontal = 10.dp), contentAlignment = Alignment.Center) { content() }
    }
}

private val TileTintLight = Color(0xFFEAF0FA)
private val TileTintDark = Color(0xFF1B2433)

/** 고른 지표를 보여 준다. 코스피·코스닥은 넓은 칸(두 칸이 한 줄), 나머지는 세 칸씩 한 줄(배경색 다름). */
@Composable
private fun IndexPanel(state: MarketUiState) {
    val chosen = state.indexes.marketItems
    val wide = chosen.filter { w -> KOREA_INDEXES.any { it.symbol == w.symbol } }
    val small = chosen - wide.toSet()
    Column(Modifier.fillMaxWidth().padding(bottom = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (chosen.isEmpty()) {
            Text(
                "표시할 지표가 없습니다. 오른쪽 위 '지표 선택'에서 고르세요.",
                Modifier.fillMaxWidth().border(BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant), RoundedCornerShape(10.dp)).padding(12.dp),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        if (wide.isNotEmpty()) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                wide.forEach {
                    IndexTile(it, state.quotes[it.symbol], state.intraday[it.symbol], state.histories[it.symbol], state.indexIntraday, wide = true, tinted = false, modifier = Modifier.weight(1f), investors = state.investors[it.symbol], showInvestors = true)
                }
                if (wide.size == 1) Spacer(Modifier.weight(1f))
            }
        }
        small.chunked(3).forEach { items ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items.forEach { item ->
                    IndexTile(item, state.quotes[item.symbol], state.intraday[item.symbol], state.histories[item.symbol], state.indexIntraday, wide = false, tinted = true, modifier = Modifier.weight(1f))
                }
                repeat(3 - items.size) { Spacer(Modifier.weight(1f)) }
            }
        }
        Text(
            stamp(state.quotes["^KS11"]) + " · 해외 지수·환율은 지연될 수 있음 · 그래프는 " + if (state.indexIntraday) "당일(장 마감 후엔 직전 거래일) 흐름" else "최근 1년 추이",
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.5.sp),
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/** 지수 칸 안쪽 아래에 개인·외국인·기관계 순매수(억원)를 보여 준다. 매수 우위는 빨강, 매도 우위는 파랑. */
@Composable
internal fun InvestorRow(flow: InvestorFlow?) {
    HorizontalDivider(Modifier.padding(top = 6.dp, bottom = 4.dp), color = MaterialTheme.colorScheme.outlineVariant)
    Text("투자자별 순매수(억원·KRX+NXT 합산)" + (flow?.partial?.takeIf { it.isNotEmpty() }?.let { " ※$it" } ?: ""), style = TextStyle(fontSize = 9.sp, fontWeight = FontWeight.Bold), color = MaterialTheme.colorScheme.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
    Row(Modifier.fillMaxWidth()) {
        listOf("개인" to flow?.personal, "외국인" to flow?.foreign, "기관계" to flow?.institutional).forEach { (label, value) ->
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(label, style = TextStyle(fontSize = 9.5.sp), color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                Text(
                    value?.let { (if (it > 0) "+" else "") + grouped(it, 0) } ?: "—",
                    style = TextStyle(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.3).sp),
                    color = changeColor(value), maxLines = 1
                )
            }
        }
    }
}

@Composable
private fun IndexTile(
    item: Instrument, quote: Quote?, series: IntradaySeries?, history: PriceHistory?, showIntraday: Boolean, wide: Boolean, tinted: Boolean, modifier: Modifier = Modifier,
    investors: InvestorFlow? = null, showInvestors: Boolean = false
) {
    val color = changeColor(quote?.change)
    val price = quote?.let { priceText(item, it.price) } ?: "—"
    val delta = quote?.let { deltaText(item, it) } ?: "전일 대비 —"
    val shape = RoundedCornerShape(10.dp)
    val dark = isSystemInDarkTheme()
    val fill = if (tinted) (if (dark) TileTintDark else TileTintLight) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
    val border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    val nameStyle = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Bold)
    val priceStyle = TextStyle(fontSize = if (wide) 18.sp else 15.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.4).sp)
    val deltaStyle = TextStyle(fontSize = if (wide) 10.5.sp else 9.5.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.3).sp)
    Column(
        modifier.background(fill, shape)
            .border(border, shape)
            .clip(shape)
            .padding(horizontal = 8.dp, vertical = 8.dp)
    ) {
        if (wide) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.weight(1f)) {
                    NameWithTag(item.name, series?.status, nameStyle, MaterialTheme.colorScheme.primary, showIntraday)
                    Text(price, Modifier.padding(top = 2.dp), style = priceStyle, color = MaterialTheme.colorScheme.onSurface, maxLines = 1)
                }
                if (showIntraday) IntradayChart(series, color, Modifier.weight(0.8f).height(30.dp))
                else YearChart(item, history, Modifier.weight(0.8f).height(86.dp))
            }
            // 등락률 괄호까지 들어가도록 차트 아래 칸 전체 폭을 쓴다(차트 옆 좁은 칸에서는 잘림).
            Text(delta, Modifier.padding(top = 2.dp), style = deltaStyle, color = color, maxLines = 1)
            if (showInvestors) InvestorRow(investors)
        } else {
            NameWithTag(item.name, series?.status, nameStyle, MaterialTheme.colorScheme.primary, showIntraday)
            // 코스피·코스닥 이외 칸은 수치를 오른쪽 끝에 맞춘다.
            Text(price, Modifier.fillMaxWidth().padding(top = 1.dp), style = priceStyle, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.End)
            Text(delta, Modifier.fillMaxWidth().padding(top = 1.dp), style = deltaStyle, color = color, maxLines = 1, textAlign = TextAlign.End)
            if (showIntraday) IntradayChart(series, color, Modifier.fillMaxWidth().padding(top = 4.dp).height(26.dp))
            else YearChart(item, history, Modifier.fillMaxWidth().padding(top = 2.dp).height(86.dp))
        }
    }
}

internal fun statText(item: StatItem, value: Double): String {
    val digits = item.digits ?: if (item.isRate) 2 else if (item.unit == "조원") 1 else if (kotlin.math.abs(value) >= 1000) 0 else 1
    return grouped(value, digits) + (if (item.isRate) "%" else if (item.unit.isNotBlank()) " ${item.unit}" else "")
}

internal fun statDelta(item: StatItem): String? {
    val change = item.change ?: return null
    val digits = item.digits ?: if (item.isRate) 2 else if (item.unit == "조원") 2 else if (kotlin.math.abs(item.value) >= 1000) 0 else 1
    val percent = if (item.isRate) "" else item.changePercent?.let { " (${signed(it, 2, "%")})" }.orEmpty()
    // 금리는 %p 차이를 그대로 보여 준다.
    return signed(change, digits) + (if (item.isRate) "%p" else "") + percent
}

/** 한국은행 ECOS 국내 금융 통계. 증시 타일과 달리 구분별 목록(이름·기준일 / 값·증감)으로 보여 준다. 보일 통계는 "통계 선택"에서 고른다. */
@Composable
private fun StatsPanel(state: MarketUiState, selected: Set<String>, onPick: () -> Unit) {
    val visible = STAT_CATALOG.mapNotNull { def -> state.stats.firstOrNull { it.id == def.id && def.id in selected } }
    // 고른 통계인데 서버 응답에 없는 것: 조용히 빼지 않고 이름을 알려 준다.
    val absent = STAT_CATALOG.filter { it.id in selected && state.stats.none { s -> s.id == it.id } }
    Column(Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
        SubHeading("국내 금융 통계(한국은행 ECOS)") { SoftButton(onClick = onPick) { Text("통계 선택", fontSize = 12.sp) } }
        val shape = RoundedCornerShape(10.dp)
        if (visible.isEmpty()) {
            Text(
                if (selected.isEmpty()) "표시할 통계가 없습니다. 오른쪽 위 '통계 선택'에서 고르세요." else if (state.statsLoading) "통계를 불러오는 중입니다…" else "통계를 서버에서 받지 못했습니다.",
                Modifier.fillMaxWidth().border(BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant), shape).padding(12.dp),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else Column(Modifier.fillMaxWidth().border(BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant), shape).clip(shape)) {
            visible.groupBy { it.group }.entries
                .sortedBy { e -> STAT_CATALOG.indexOfFirst { it.group == e.key }.let { if (it < 0) Int.MAX_VALUE else it } }
                .forEach { (group, rows) ->
                    Text(
                        group,
                        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant).padding(horizontal = 12.dp, vertical = 6.dp),
                        style = MaterialTheme.typography.labelMedium.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.primary
                    )
                    // 관심종목처럼 한 줄에 두 개씩. 긴 값(외환보유액 등)은 잘리지 않게 줄바꿈한다.
                    rows.chunked(2).forEachIndexed { row, pair ->
                        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
                            pair.forEachIndexed { col, item ->
                                if (col > 0) VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                                StatCell(item, Modifier.weight(1f))
                            }
                            if (pair.size == 1) Spacer(Modifier.weight(1f))
                        }
                        if (row < (rows.size - 1) / 2) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    }
                }
        }
        if (absent.isNotEmpty() && !state.statsLoading && state.stats.isNotEmpty()) {
            Text(
                "받지 못한 통계: " + absent.joinToString("; ") { d -> d.name + (state.statsReasons[d.id]?.let { " [$it]" } ?: "") } +
                    if (state.statsReasons.isEmpty()) ". 서버가 아직 해당 통계를 지원하지 않거나 한국은행에 값이 없습니다(서버 재배포 필요)." else ".",
                Modifier.padding(start = 2.dp, top = 6.dp),
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp), color = MaterialTheme.colorScheme.error
            )
        }
        Text(
            "한국은행 ECOS 기준. 기준금리는 직전 변경 대비, 나머지는 직전 관측값 대비.",
            Modifier.padding(start = 2.dp, top = 6.dp),
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.5.sp), color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/** 거시경제 지표(한국은행 ECOS): 국내 금융 통계와 같은 모양으로, 고른 지표를 구분별로 보여 준다. */
@Composable
private fun MacroPanel(state: MarketUiState, onPick: () -> Unit) {
    val selected = state.macroSelection
    val visible = MACRO_CATALOG.mapNotNull { def -> state.macro.firstOrNull { it.id == def.id && def.id in selected } }
    val absent = MACRO_CATALOG.filter { it.id in selected && state.macro.none { s -> s.id == it.id } }
    Column(Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
        SubHeading("거시경제 지표(한국은행 ECOS)") { SoftButton(onClick = onPick) { Text("지표 선택", fontSize = 12.sp) } }
        val shape = RoundedCornerShape(10.dp)
        if (visible.isEmpty()) {
            Text(
                if (selected.isEmpty()) "표시할 지표가 없습니다. 오른쪽 위 '지표 선택'에서 고르세요." else if (state.macroLoading) "거시경제 지표를 불러오는 중입니다…" else "거시경제 지표를 받지 못했습니다. 서버 업데이트 전이거나 한국은행 ECOS 응답이 없을 수 있습니다.",
                Modifier.fillMaxWidth().border(BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant), shape).padding(12.dp),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else Column(Modifier.fillMaxWidth().border(BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant), shape).clip(shape)) {
            visible.groupBy { it.group }.entries
                .sortedBy { e -> MACRO_CATALOG.indexOfFirst { it.group == e.key }.let { if (it < 0) Int.MAX_VALUE else it } }
                .forEach { (group, rows) ->
                    Text(
                        group,
                        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant).padding(horizontal = 12.dp, vertical = 6.dp),
                        style = MaterialTheme.typography.labelMedium.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.primary
                    )
                    rows.chunked(2).forEachIndexed { row, pair ->
                        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
                            pair.forEachIndexed { col, item ->
                                if (col > 0) VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                                StatCell(item, Modifier.weight(1f))
                            }
                            if (pair.size == 1) Spacer(Modifier.weight(1f))
                        }
                        if (row < (rows.size - 1) / 2) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    }
                }
        }
        if (absent.isNotEmpty() && !state.macroLoading && state.macro.isNotEmpty()) {
            Text(
                "받지 못한 지표: " + absent.joinToString("; ") { d -> d.name + (state.macroReasons[d.id]?.let { " [$it]" } ?: "") },
                Modifier.padding(start = 2.dp, top = 6.dp),
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp), color = MaterialTheme.colorScheme.error
            )
        }
        Text(
            "한국은행 ECOS 기준. 분기·월 지표는 발표 주기에 따라 갱신되며 직전 관측값 대비 변화를 보입니다. 물가 상승률은 전년동월비, 성장률은 전기비입니다.",
            Modifier.padding(start = 2.dp, top = 6.dp),
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.5.sp), color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/** 거시경제 지표 선택: 지표마다 "시장동향" / "브리핑" 체크로 어디에 보일지 고른다. */
@Composable
private fun MacroPickerDialog(current: Set<String>, currentBriefing: Set<String>, onDismiss: () -> Unit, onSave: (Set<String>, Set<String>) -> Unit) {
    var market by remember { mutableStateOf(current) }
    var briefing by remember { mutableStateOf(currentBriefing) }
    fun toggle(set: Set<String>, id: String) = if (id in set) set - id else set + id
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("표시할 거시경제 지표 선택") },
        text = {
            LazyColumn(Modifier.heightIn(max = 460.dp)) {
                item {
                    Row(Modifier.fillMaxWidth().padding(bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Spacer(Modifier.weight(1f))
                        Text("시장동향", Modifier.width(56.dp), style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.Center)
                        Text("브리핑", Modifier.width(56.dp), style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.Center)
                    }
                }
                MACRO_CATALOG.groupBy { it.group }.forEach { (group, defs) ->
                    item(key = "g-$group") {
                        Text(group, Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 2.dp), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                    }
                    items(defs, key = { it.id }) { def ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(def.name, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                            Box(Modifier.width(56.dp), contentAlignment = Alignment.Center) {
                                Checkbox(def.id in market, { market = toggle(market, def.id) })
                            }
                            Box(Modifier.width(56.dp), contentAlignment = Alignment.Center) {
                                Checkbox(def.id in briefing, { briefing = toggle(briefing, def.id) })
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onSave(market, briefing) }) { Text("저장") } },
        dismissButton = {
            Row {
                TextButton(onClick = { market = DEFAULT_MACRO.toSet(); briefing = DEFAULT_BRIEFING_MACRO.toSet() }) { Text("기본값") }
                TextButton(onClick = onDismiss) { Text("취소") }
            }
        }
    )
}

@Composable
private fun StatCell(item: StatItem, modifier: Modifier = Modifier) {
    val color = changeColor(item.change)
    Column(modifier.padding(horizontal = 8.dp, vertical = 6.dp)) {
        Text(item.name, style = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(periodLabel(item.period) + " 기준", style = TextStyle(fontSize = 9.sp), color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        Text(statText(item, item.value), Modifier.padding(top = 2.dp), style = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.3).sp, lineHeight = 15.sp))
        Text(statDelta(item) ?: "직전 값 —", style = TextStyle(fontSize = 9.5.sp, fontWeight = FontWeight.Medium), color = color)
    }
}

/** 국내 금융 통계 선택: 후보마다 "시장동향" / "브리핑" 체크로 어디에 보일지 고른다. */
@Composable
private fun StatPickerDialog(current: StatSelection, onDismiss: () -> Unit, onSave: (StatSelection) -> Unit) {
    var market by remember { mutableStateOf(current.market) }
    var briefing by remember { mutableStateOf(current.briefing) }
    fun toggle(set: Set<String>, id: String) = if (id in set) set - id else set + id
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("표시할 통계 선택") },
        text = {
            LazyColumn(Modifier.heightIn(max = 460.dp)) {
                item {
                    Row(Modifier.fillMaxWidth().padding(bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Spacer(Modifier.weight(1f))
                        Text("시장동향", Modifier.width(56.dp), style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.Center)
                        Text("브리핑", Modifier.width(56.dp), style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.Center)
                    }
                }
                STAT_CATALOG.groupBy { it.group }.forEach { (group, defs) ->
                    item(key = "g-$group") {
                        Text(group, Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 2.dp), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                    }
                    items(defs, key = { it.id }) { def ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(def.name, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                            Box(Modifier.width(56.dp), contentAlignment = Alignment.Center) {
                                Checkbox(def.id in market, { market = toggle(market, def.id) })
                            }
                            Box(Modifier.width(56.dp), contentAlignment = Alignment.Center) {
                                Checkbox(def.id in briefing, { briefing = toggle(briefing, def.id) })
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onSave(StatSelection(market, briefing)) }) { Text("저장") } },
        dismissButton = {
            Row {
                TextButton(onClick = { market = DEFAULT_MARKET_STATS.toSet(); briefing = DEFAULT_BRIEFING_STATS.toSet() }) { Text("기본값") }
                TextButton(onClick = onDismiss) { Text("취소") }
            }
        }
    )
}

/**
 * 전일 종가 기준선(점선)과 당일 흐름선, 마지막 점.
 * [compare]이고 전 거래일 분봉이 있으면 왼쪽에 전일(회색)·세로 구분선·전일 종가→오늘 시가 연결선(갭 방향 색)·오른쪽에 오늘을 그린다.
 * 장중에는 오늘 선이 거래 시간 비율만큼만 채워지고, 마감·휴장 후에는 끝까지 채워진다.
 */
@Composable
internal fun IntradayChart(series: IntradaySeries?, color: Color, modifier: Modifier = Modifier, compare: Boolean = true) {
    val gray = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
    val gapColor = series?.let { changeColor((it.open ?: it.points.firstOrNull() ?: 0.0) - (it.previous ?: it.prevPoints.lastOrNull() ?: 0.0)) } ?: color
    Canvas(modifier) {
        val data = series ?: return@Canvas
        val pts = data.points
        if (pts.size < 2) return@Canvas
        val base = data.previous?.takeIf { it > 0 }
        val prev = if (compare) data.prevPoints else emptyList()
        var lo = pts.min()
        var hi = pts.max()
        if (base != null) { lo = minOf(lo, base); hi = maxOf(hi, base) }
        if (prev.size >= 2) { lo = minOf(lo, prev.min()); hi = maxOf(hi, prev.max()) }
        val open = data.open
        if (prev.size >= 2 && open != null) { lo = minOf(lo, open); hi = maxOf(hi, open) }
        val span = (hi - lo).takeIf { it > 0 } ?: 1.0
        val pad = 3.dp.toPx()
        fun yOf(v: Double) = pad + (size.height - 2 * pad) * (1f - ((v - lo) / span).toFloat())
        val dash = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 3.dp.toPx()))
        if (prev.size >= 2) {
            val mid = size.width * 0.4f
            val px = mid - 3.dp.toPx()
            val ox = mid + 3.dp.toPx()
            val bars = data.sessionBars.takeIf { it > 1 } ?: pts.size
            val endX = if (data.live) ox + (size.width - pad - ox) * ((pts.size - 1f) / (bars - 1f)).coerceIn(0.02f, 1f) else size.width - pad
            val baseY = base?.let { yOf(it) }
            if (baseY != null) drawLine(color.copy(alpha = 0.55f), Offset(0f, baseY), Offset(size.width, baseY), strokeWidth = 1.dp.toPx(), pathEffect = dash)
            val prevPath = Path()
            prev.forEachIndexed { i, v -> val x = i / (prev.size - 1f) * px; if (i == 0) prevPath.moveTo(x, yOf(v)) else prevPath.lineTo(x, yOf(v)) }
            drawPath(prevPath, gray, style = Stroke(width = 1.2.dp.toPx(), cap = StrokeCap.Round))
            drawLine(gray, Offset(mid, 0f), Offset(mid, size.height), strokeWidth = 1.dp.toPx(), pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(2.dp.toPx(), 3.dp.toPx())))
            val firstY = yOf(open ?: pts.first())
            drawLine(gapColor, Offset(px, yOf(prev.last())), Offset(ox, firstY), strokeWidth = 2.dp.toPx(), cap = StrokeCap.Round)
            val line = Path()
            pts.forEachIndexed { i, v -> val x = ox + (endX - ox) * i / (pts.size - 1f); if (i == 0) line.moveTo(x, yOf(v)) else line.lineTo(x, yOf(v)) }
            drawPath(line, color, style = Stroke(width = 1.5.dp.toPx(), cap = StrokeCap.Round))
            drawCircle(color, radius = 2.6.dp.toPx(), center = Offset(endX, yOf(pts.last())))
            return@Canvas
        }
        fun xOf(i: Int) = i / (pts.size - 1f) * (size.width - pad)
        val line = Path()
        pts.forEachIndexed { i, v -> if (i == 0) line.moveTo(xOf(i), yOf(v)) else line.lineTo(xOf(i), yOf(v)) }
        val baseY = base?.let { yOf(it) } ?: size.height
        val area = Path().apply {
            addPath(line)
            lineTo(xOf(pts.lastIndex), baseY)
            lineTo(xOf(0), baseY)
            close()
        }
        drawPath(area, color.copy(alpha = 0.16f))
        if (base != null) {
            drawLine(color.copy(alpha = 0.55f), Offset(0f, baseY), Offset(size.width, baseY), strokeWidth = 1.dp.toPx(), pathEffect = dash)
        }
        drawPath(line, color, style = Stroke(width = 1.4.dp.toPx(), cap = StrokeCap.Round))
        drawCircle(color, radius = 2.6.dp.toPx(), center = Offset(xOf(pts.lastIndex), yOf(pts.last())))
    }
}

/**
 * 지표 이름과 상황 배지. 배지가 지연 표시(긴 문구)일 때는 이름이 긴 칸(나스닥100선물)에서 배지가 잘리지 않도록 이름 아래 줄에 둔다.
 */
@Composable
internal fun NameWithTag(
    name: String, status: String?, style: TextStyle, color: Color, showTag: Boolean = true,
    gap: androidx.compose.ui.unit.Dp = 4.dp, modifier: Modifier = Modifier
) {
    if (showTag && status?.startsWith("지연") == true) {
        Column(modifier) {
            Text(name, style = style, color = color, maxLines = 2)
            StatusTag(status, Modifier.padding(top = 2.dp))
        }
    } else {
        Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(gap)) {
            Text(name, style = style, color = color, maxLines = 1, softWrap = false)
            if (showTag) StatusTag(status)
        }
    }
}

/** 지표 이름 옆 상황 배지(장중·마감·휴장·개장 전). 상황을 알 수 없으면 아무것도 그리지 않는다. */
@Composable
internal fun StatusTag(status: String?, modifier: Modifier = Modifier) {
    // 장중과 시세 지연(CME 선물)만 표시한다. 마감·휴장·개장 전 같은 설명은 지수명을 가리므로 넣지 않는다.
    if (status != "장중" && status?.startsWith("지연") != true) return
    val live = status == "장중"
    Text(
        status,
        modifier.background(
            if (live) Color(0x22DC5C60) else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.12f),
            RoundedCornerShape(6.dp)
        ).padding(horizontal = 4.dp, vertical = 1.dp),
        style = TextStyle(fontSize = 8.5.sp, fontWeight = FontWeight.Medium),
        color = if (live) Color(0xFFDC5C60) else MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1, softWrap = false, overflow = TextOverflow.Clip
    )
}

/** 증시동향 지표 선택: 후보마다 "증시동향" / "브리핑" 체크로 어디에 보일지 고른다(통계 선택과 같은 방식). */
@Composable
private fun IndexPickerDialog(current: IndexSelection, onDismiss: () -> Unit, onSave: (IndexSelection) -> Unit) {
    var market by remember { mutableStateOf(current.market) }
    var briefing by remember { mutableStateOf(current.briefing) }
    fun toggle(set: Set<String>, id: String) = if (id in set) set - id else set + id
    val defaultMarket = (KOREA_INDEXES.map { it.symbol } + DEFAULT_PANEL_SLOTS).toSet()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("표시할 지표 선택") },
        text = {
            LazyColumn(Modifier.heightIn(max = 460.dp)) {
                item {
                    Row(Modifier.fillMaxWidth().padding(bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Spacer(Modifier.weight(1f))
                        Text("증시동향", Modifier.width(56.dp), style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.Center)
                        Text("브리핑", Modifier.width(56.dp), style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.Center)
                    }
                }
                items(INDEX_CHOICES, key = { it.symbol }) { item ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f).padding(vertical = 2.dp)) {
                            Text(item.name, style = MaterialTheme.typography.bodyMedium)
                            Text(item.symbol.removePrefix("^"), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Box(Modifier.width(56.dp), contentAlignment = Alignment.Center) {
                            Checkbox(item.symbol in market, { market = toggle(market, item.symbol) })
                        }
                        Box(Modifier.width(56.dp), contentAlignment = Alignment.Center) {
                            Checkbox(item.symbol in briefing, { briefing = toggle(briefing, item.symbol) })
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onSave(IndexSelection(market, briefing)) }) { Text("저장") } },
        dismissButton = {
            Row {
                TextButton(onClick = { market = defaultMarket; briefing = defaultMarket - BRIEFING_EXCLUDED_DEFAULT }) { Text("기본값") }
                TextButton(onClick = onDismiss) { Text("취소") }
            }
        }
    )
}

/** 증시동향 아래의 관심종목: 접을 수 있고, 한 줄에 두 종목을 작은 글씨로 보여 준다. 편집(순서·삭제)과 종목 추가도 이 안에서 한다. */
@Composable
private fun WatchSection(
    state: MarketUiState,
    collapsed: Boolean,
    editing: Boolean,
    onToggleCollapsed: () -> Unit,
    onToggleEditing: () -> Unit,
    onChartMode: (Boolean) -> Unit,
    onAdd: () -> Unit,
    onMove: (Instrument, Int) -> Unit,
    onRemove: (Instrument) -> Unit
) {
    val shape = RoundedCornerShape(10.dp)
    Column(Modifier.fillMaxWidth().padding(bottom = 14.dp).border(BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant), shape).clip(shape)) {
        Row(
            Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant).clickable(onClick = onToggleCollapsed).padding(start = 12.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("관심종목", style = MaterialTheme.typography.titleMedium.copy(fontSize = 14.sp, fontWeight = FontWeight.Bold))
            Text("${state.watch.size}", Modifier.padding(start = 6.dp), style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.sp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.weight(1f))
            if (!collapsed) {
                TextButton(onClick = { onChartMode(!state.watchIntraday) }, contentPadding = PaddingValues(horizontal = 8.dp)) {
                    Text(if (state.watchIntraday) "그래프: 당일" else "그래프: 1년", fontSize = 12.sp)
                }
                TextButton(onClick = onToggleEditing, contentPadding = PaddingValues(horizontal = 8.dp)) { Text(if (editing) "완료" else "편집", fontSize = 12.sp) }
                TextButton(onClick = onAdd, contentPadding = PaddingValues(horizontal = 8.dp)) { Text("+ 종목", fontSize = 12.sp) }
            }
            IconButton(onClick = onToggleCollapsed, modifier = Modifier.size(36.dp)) {
                Icon(if (collapsed) Icons.Default.KeyboardArrowDown else Icons.Default.KeyboardArrowUp, contentDescription = if (collapsed) "관심종목 펼치기" else "관심종목 접기")
            }
        }
        if (!collapsed) {
            if (state.watch.isEmpty()) {
                Text("표시할 종목을 추가해 주세요.", Modifier.fillMaxWidth().padding(16.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                state.watch.chunked(2).forEachIndexed { row, pair ->
                    if (row > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Row(Modifier.fillMaxWidth()) {
                        pair.forEachIndexed { col, item ->
                            val index = row * 2 + col
                            WatchCell(
                                item = item,
                                quote = state.quotes[item.symbol],
                                history = state.histories[item.symbol],
                                intraday = state.intraday[item.symbol],
                                showIntraday = state.watchIntraday,
                                editing = editing,
                                canUp = index > 0,
                                canDown = index < state.watch.lastIndex,
                                onUp = { onMove(item, -1) },
                                onDown = { onMove(item, 1) },
                                onRemove = { onRemove(item) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                        if (pair.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@Composable
private fun WatchCell(
    item: Instrument,
    quote: Quote?,
    history: PriceHistory?,
    intraday: IntradaySeries?,
    showIntraday: Boolean,
    editing: Boolean,
    canUp: Boolean,
    canDown: Boolean,
    onUp: () -> Unit,
    onDown: () -> Unit,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier
) {
    val color = changeColor(quote?.change)
    Column(modifier.padding(horizontal = 8.dp, vertical = 6.dp)) {
        Text(item.name, style = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                quote?.let { priceText(item, it.price) } ?: "—",
                Modifier.weight(1f), style = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.3).sp), color = color, maxLines = 1, overflow = TextOverflow.Ellipsis
            )
            if (showIntraday) IntradayChart(intraday, color, Modifier.width(44.dp).height(18.dp), compare = false)
        }
        Text(
            quote?.let { deltaText(item, it) } ?: "—",
            style = TextStyle(fontSize = 9.5.sp, fontWeight = FontWeight.Medium), color = color, maxLines = 1, overflow = TextOverflow.Ellipsis
        )
        if (!showIntraday && history != null) YearChart(item, history, Modifier.fillMaxWidth().padding(top = 2.dp).height(86.dp))
        if (editing) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                IconButton(onClick = onUp, enabled = canUp, modifier = Modifier.size(28.dp)) { Icon(Icons.Default.ArrowUpward, contentDescription = "앞으로", Modifier.size(16.dp)) }
                IconButton(onClick = onDown, enabled = canDown, modifier = Modifier.size(28.dp)) { Icon(Icons.Default.ArrowDownward, contentDescription = "뒤로", Modifier.size(16.dp)) }
                IconButton(onClick = onRemove, modifier = Modifier.size(28.dp)) { Icon(Icons.Default.Delete, contentDescription = "삭제", Modifier.size(16.dp), tint = MaterialTheme.colorScheme.error) }
            }
        }
    }
}

private fun compactPrice(item: Instrument, value: Double): String = when {
    item.isIndex -> grouped(value, 2)
    item.currency == "USD" -> "$" + grouped(value, 2)
    else -> grouped(value, 0) + "원"
}

@Composable
private fun Sparkline(closes: List<Double>, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        if (closes.size < 2) return@Canvas
        val lo = closes.min()
        val span = (closes.max() - lo).takeIf { it > 0 } ?: 1.0
        val path = Path()
        closes.forEachIndexed { i, v ->
            val x = i / (closes.size - 1f) * size.width
            val y = size.height - ((v - lo) / span).toFloat() * size.height
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawPath(path, ChartColor, style = Stroke(width = 1.6.dp.toPx(), cap = StrokeCap.Round))
    }
}

/**
 * 1년 그래프(지수 칸): 꺾은선에 시작·최고·최저 가격과 일자를 점과 글자로 표시한다(종가 기준).
 * 글자는 선 위·아래 띠에 놓고, 서로 겹치면 반대 띠나 옆으로 옮기며, 그래도 안 되면 날짜를 뺀다. 최고는 빨강, 최저는 파랑, 시작은 회색.
 */
@Composable
private fun YearChart(item: Instrument, history: PriceHistory?, modifier: Modifier = Modifier) {
    val closes = history?.closes.orEmpty()
    val dates = history?.dates.orEmpty()
    val measurer = rememberTextMeasurer()
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Canvas(modifier) {
        if (closes.size < 2) return@Canvas
        val band = 22.dp.toPx()
        val pad = 3.dp.toPx()
        val chartH = size.height - 2 * band
        val lo = closes.min()
        val span = (closes.max() - lo).takeIf { it > 0 } ?: 1.0
        fun xOf(i: Int) = pad + i / (closes.size - 1f) * (size.width - 2 * pad)
        fun yOf(v: Double) = band + chartH * (1f - ((v - lo) / span).toFloat()) * 0.9f + chartH * 0.05f
        val path = Path()
        closes.forEachIndexed { i, v -> if (i == 0) path.moveTo(xOf(i), yOf(v)) else path.lineTo(xOf(i), yOf(v)) }
        drawPath(path, ChartColor, style = Stroke(width = 1.6.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))

        val hi = closes.indices.maxByOrNull { closes[it] } ?: 0
        val low = closes.indices.minByOrNull { closes[it] } ?: 0
        val groups = LinkedHashMap<Int, MutableList<String>>()
        if (closes[hi] != closes[low]) {
            groups.getOrPut(hi) { mutableListOf() }.add("최고")
            groups.getOrPut(low) { mutableListOf() }.add("최저")
        }
        groups.getOrPut(0) { mutableListOf() }.add("시작")
        fun valueText(v: Double) =
            if (v >= 1000 && item.type != Instrument.TYPE_FX && item.type != Instrument.TYPE_RATE) grouped(v, 0) else priceText(item, v).removeSuffix("원")
        fun dateText(i: Int): String {
            val d = dates.getOrNull(i) ?: return ""
            return if (d.length >= 8) "${d.substring(2, 4)}.${d.substring(4, 6).toInt()}.${d.substring(6, 8).toInt()}" else ""
        }
        class Mark(val i: Int, val names: List<String>, val color: Color, val top: Boolean, val fixed: Boolean)
        val marks = groups.map { (i, names) ->
            val up = "최고" in names
            val down = "최저" in names
            val y = yOf(closes[i])
            Mark(i, names, if (up) UpColor else if (down) DownColor else muted, if (up) true else if (down) false else y < band + chartH / 2, up || down)
        }.sortedByDescending { it.fixed }
        val bold = TextStyle(fontSize = 8.5.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.2).sp)
        val regular = TextStyle(fontSize = 8.5.sp, letterSpacing = (-0.2).sp, lineHeight = 10.sp, textAlign = TextAlign.Center)
        val placed = mapOf(true to mutableListOf<ClosedFloatingPointRange<Float>>(), false to mutableListOf<ClosedFloatingPointRange<Float>>())
        fun clash(top: Boolean, l: Float, w: Float) = placed.getValue(top).firstOrNull { l < it.endInclusive + 3f && l + w + 3f > it.start }
        for (m in marks) {
            val head = m.names.joinToString("·") + " " + valueText(closes[m.i])
            val date = dateText(m.i)
            for (withDate in if (date.isEmpty()) listOf(false) else listOf(true, false)) {
                val text = buildAnnotatedString {
                    withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(head) }
                    if (withDate) {
                        append("\n")
                        withStyle(SpanStyle(fontSize = 7.5.sp)) { append("($date)") }
                    }
                }
                val layout = measurer.measure(text, regular.copy(color = m.color))
                val w = layout.size.width.toFloat()
                var l = (xOf(m.i) - w / 2).coerceIn(0f, size.width - w)
                var top = m.top
                var ok = true
                if (clash(top, l, w) != null) {
                    if (clash(!top, l, w) == null) top = !top
                    else {
                        val c = clash(top, l, w)!!
                        if (c.endInclusive + 3f + w <= size.width) l = c.endInclusive + 3f
                        else if (c.start - 3f - w >= 0f) l = c.start - 3f - w
                        else ok = false
                    }
                }
                if (!ok) continue
                placed.getValue(top).add(l..(l + w))
                drawText(layout, topLeft = Offset(l, if (top) 0f else size.height - band + 1.dp.toPx()))
                break
            }
            drawCircle(Color.White, 4.dp.toPx(), Offset(xOf(m.i), yOf(closes[m.i])))
            drawCircle(m.color, 3.dp.toPx(), Offset(xOf(m.i), yOf(closes[m.i])))
        }
    }
}

/** 관심종목 추가: 이름·코드 검색 + 한국/미국 필터, 여러 개를 체크해 한꺼번에 추가. */
@Composable
private fun AddInstrumentDialog(
    owned: Set<String>,
    search: suspend (String) -> List<Instrument>,
    onDismiss: () -> Unit,
    onConfirm: (List<Instrument>) -> Unit
) {
    var query by remember { mutableStateOf("") }
    var market by remember { mutableStateOf("ALL") }
    var results by remember { mutableStateOf(POPULAR_INSTRUMENTS) }
    var status by remember { mutableStateOf("자주 찾는 종목") }
    var searching by remember { mutableStateOf(false) }
    var submit by remember { mutableStateOf(0) }
    val selected = remember { mutableStateOf(listOf<Instrument>()) }

    LaunchedEffect(submit) {
        val q = query.trim()
        if (submit == 0 || q.isEmpty()) return@LaunchedEffect
        searching = true
        status = "검색 중…"
        results = searchLocal(q)
        runCatching { search(q) }
            .onSuccess { results = it; status = if (it.isEmpty()) "검색 결과가 없습니다" else "검색 결과 ${it.size}건" }
            .onFailure { status = it.message ?: "검색하지 못했습니다" }
        searching = false
    }

    val shown = results.filter { market == "ALL" || it.isKorean == (market == "KR") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("관심종목 선택") },
        text = {
            Column {
                SearchPill(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = "주식·ETF·지수 이름 또는 코드",
                    onSearch = { submit++ },
                    containerColor = MaterialTheme.colorScheme.surfaceVariant
                )
                Row(Modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("ALL" to "전체", "KR" to "한국", "US" to "미국").forEach { (key, label) ->
                        PillChip(label, selected = market == key, onClick = { market = key })
                    }
                }
                Text(status, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                LazyColumn(Modifier.heightIn(max = 320.dp)) {
                    items(shown, key = { it.symbol }) { item ->
                        val already = item.symbol in owned
                        val checked = already || selected.value.any { it.symbol == item.symbol }
                        Row(
                            Modifier.fillMaxWidth().clickable(enabled = !already) {
                                selected.value = if (checked) selected.value.filterNot { it.symbol == item.symbol } else selected.value + item
                            },
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(checked = checked, onCheckedChange = null, enabled = !already)
                            Column(Modifier.padding(start = 8.dp, top = 6.dp, bottom = 6.dp)) {
                                Text(item.name, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(
                                    "${item.symbol} · ${if (item.isKorean) "한국" else "미국"} · " +
                                        (when (item.type) { Instrument.TYPE_ETF -> "ETF"; Instrument.TYPE_INDEX -> "지수"; else -> "주식" }) +
                                        if (already) " · 추가됨" else "",
                                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(selected.value) }, enabled = selected.value.isNotEmpty() && !searching) {
                Text(if (selected.value.isEmpty()) "선택 종목 추가" else "${selected.value.size}개 추가")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("닫기") } }
    )
}
