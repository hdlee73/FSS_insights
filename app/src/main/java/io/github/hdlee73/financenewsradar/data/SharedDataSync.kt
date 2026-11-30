package io.github.hdlee73.financenewsradar.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 금융투자협회(FreeSIS)는 해외 IP(서버)를 막아 한국 망의 기기만 받을 수 있다. 웹 화면(앱에 내장된 웹 포함)은 서버가
 * 모아 둔 자료를 읽으므로, 앱을 열 때 기기가 대신 받아 서버(/funds/aum, /kofia/stats)에 올려 둔다.
 * 어느 화면을 열었는지와 상관없이 앞으로 올 때마다(30분에 한 번까지) 조용히 실행하고, 실패해도 화면에는 영향이 없다.
 */
object SharedDataSync {
    private const val MIN_GAP_MS = 30L * 60 * 1000
    @Volatile private var lastRun = 0L

    suspend fun run(context: Context) {
        val now = System.currentTimeMillis()
        if (now - lastRun < MIN_GAP_MS) return
        lastRun = now
        withContext(Dispatchers.IO) {
            val app = context.applicationContext
            runCatching { FundAumRepository(app).load(false) }
            runCatching {
                val api = KofiaApi()
                api.upload(api.load())
            }
        }
    }
}
