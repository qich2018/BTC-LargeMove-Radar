package com.leizong.monitor.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class BinanceMarketClient(
    private val onTrade: (TradeTick) -> Unit,
    private val onTicker: (String, Double) -> Unit,
    private val onStatus: (String) -> Unit
) {
    private val http = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .pingInterval(20, TimeUnit.SECONDS)
        .build()
    private val sockets = ConcurrentHashMap<String, WebSocket>()
    private val tickerSockets = ConcurrentHashMap<String, WebSocket>()
    private val retryCounts = ConcurrentHashMap<String, Int>()
    private val tickerRetryCounts = ConcurrentHashMap<String, Int>()
    private val retryScheduler: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor()
    private val closed = AtomicBoolean(false)

    suspend fun ticker(symbol: String): Pair<Double, Double> = withContext(Dispatchers.IO) {
        val url = "https://api.binance.com/api/v3/ticker/24hr?symbol=$symbol"
        val response = http.newCall(Request.Builder().url(url).build()).execute()
        response.use {
            if (!it.isSuccessful) error("Binance ticker HTTP ${it.code}")
            val j = JSONObject(it.body?.string() ?: "{}")
            j.getString("lastPrice").toDouble() to j.getString("priceChangePercent").toDouble()
        }
    }

    suspend fun klines(symbol: String, interval: String, limit: Int = 750): List<Candle> = withContext(Dispatchers.IO) {
        val url = "https://api.binance.com/api/v3/klines?symbol=$symbol&interval=$interval&limit=$limit"
        val response = http.newCall(Request.Builder().url(url).build()).execute()
        response.use {
            if (!it.isSuccessful) error("Binance klines HTTP ${it.code}")
            val rows = JSONArray(it.body?.string() ?: "[]")
            (0 until rows.length()).map { i ->
                val row = rows.getJSONArray(i)
                Candle(row.getLong(0), row.getString(1).toDouble(), row.getString(2).toDouble(),
                    row.getString(3).toDouble(), row.getString(4).toDouble(), row.getString(5).toDouble(),
                    row.getString(9).toDouble(), row.getLong(6))
            }
        }
    }

    suspend fun minuteCloseAt(symbol: String, targetTime: Long): Pair<Double, Long>? = withContext(Dispatchers.IO) {
        val minuteStart = targetTime / 60_000L * 60_000L
        val url = "https://api.binance.com/api/v3/klines?symbol=$symbol&interval=1m&startTime=$minuteStart&limit=1"
        val response = http.newCall(Request.Builder().url(url).build()).execute()
        response.use {
            if (!it.isSuccessful) error("Binance historical kline HTTP ${it.code}")
            val rows = JSONArray(it.body?.string() ?: "[]")
            if (rows.length() == 0) return@withContext null
            val row = rows.getJSONArray(0)
            val openTime = row.getLong(0)
            val closeTime = row.getLong(6)
            if (openTime > targetTime || closeTime < targetTime) return@withContext null
            row.getString(4).toDouble() to closeTime
        }
    }

    suspend fun firstTradeAtOrAfter(symbol: String, targetTime: Long): TradeTick? {
        return aggTrades(symbol, targetTime, 1000).firstOrNull { it.eventTime >= targetTime }
    }

    suspend fun aggTrades(symbol: String, startTime: Long, limit: Int = 1000): List<TradeTick> = withContext(Dispatchers.IO) {
        val url = "https://api.binance.com/api/v3/aggTrades?symbol=$symbol&startTime=$startTime&limit=$limit"
        val response = http.newCall(Request.Builder().url(url).build()).execute()
        response.use {
            if (!it.isSuccessful) error("Binance aggTrades HTTP ${it.code}")
            val rows = JSONArray(it.body?.string() ?: "[]")
            (0 until rows.length()).map { i ->
                val row = rows.getJSONObject(i)
                TradeTick(symbol, row.getString("p").toDouble(), row.getString("q").toDouble(),
                    row.getBoolean("m"), row.getLong("T"))
            }
        }
    }


    fun connectTicker(symbol: String) {
        if (closed.get() || tickerSockets.containsKey(symbol)) return
        val request = Request.Builder()
            .url("wss://stream.binance.com:9443/ws/${symbol.lowercase()}@ticker")
            .build()
        val socket = http.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: okhttp3.Response) {
                tickerRetryCounts.remove(symbol)
                tickerSockets[symbol] = webSocket
                onStatus("$symbol 实时价格推送已连接")
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                try {
                    val j = JSONObject(text)
                    onTicker(symbol, j.getString("c").toDouble())
                } catch (_: Exception) {
                    onStatus("$symbol 实时价格解析异常")
                }
            }

            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {}

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: okhttp3.Response?) {
                tickerSockets.remove(symbol, webSocket)
                onStatus("$symbol 实时价格流中断，准备重连")
                scheduleTickerReconnect(symbol)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                tickerSockets.remove(symbol, webSocket)
                if (!closed.get()) scheduleTickerReconnect(symbol)
            }
        })
        tickerSockets.putIfAbsent(symbol, socket)
    }

    private fun scheduleTickerReconnect(symbol: String) {
        if (closed.get()) return
        val attempt = (tickerRetryCounts[symbol] ?: 0) + 1
        tickerRetryCounts[symbol] = attempt
        val delaySeconds = (1L shl attempt.coerceAtMost(6)).coerceAtMost(60L)
        retryScheduler.schedule({
            if (!closed.get() && !tickerSockets.containsKey(symbol)) connectTicker(symbol)
        }, delaySeconds, TimeUnit.SECONDS)
    }

    fun connectAggTrades(symbol: String) {
        if (closed.get() || sockets.containsKey(symbol)) return
        val request = Request.Builder()
            .url("wss://stream.binance.com:9443/ws/${symbol.lowercase()}@aggTrade")
            .build()
        val socket = http.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: okhttp3.Response) {
                retryCounts.remove(symbol)
                sockets[symbol] = webSocket
                onStatus("$symbol 逐笔成交已连接")
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                try {
                    val j = JSONObject(text)
                    onTrade(TradeTick(symbol, j.getString("p").toDouble(), j.getString("q").toDouble(), j.getBoolean("m"), j.getLong("T")))
                } catch (_: Exception) {
                    onStatus("$symbol 成交数据解析异常")
                }
            }

            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {}

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: okhttp3.Response?) {
                sockets.remove(symbol, webSocket)
                onStatus("$symbol WebSocket 中断，准备自动重连")
                scheduleReconnect(symbol)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                sockets.remove(symbol, webSocket)
                if (!closed.get()) {
                    onStatus("$symbol WebSocket 已关闭，准备自动重连")
                    scheduleReconnect(symbol)
                }
            }
        })
        sockets.putIfAbsent(symbol, socket)
    }

    private fun scheduleReconnect(symbol: String) {
        if (closed.get()) return
        val attempt = (retryCounts[symbol] ?: 0) + 1
        retryCounts[symbol] = attempt
        val delaySeconds = (1L shl attempt.coerceAtMost(6)).coerceAtMost(60L)
        retryScheduler.schedule({
            if (!closed.get() && !sockets.containsKey(symbol)) connectAggTrades(symbol)
        }, delaySeconds, TimeUnit.SECONDS)
    }

    fun close() {
        if (!closed.compareAndSet(false, true)) return
        sockets.values.forEach { it.close(1000, "monitor stopped") }
        tickerSockets.values.forEach { it.close(1000, "monitor stopped") }
        sockets.clear()
        tickerSockets.clear()
        retryScheduler.shutdownNow()
        // Keep OkHttp's dispatcher reusable for in-flight REST calls; the repository is recreated on restart.
    }
}
