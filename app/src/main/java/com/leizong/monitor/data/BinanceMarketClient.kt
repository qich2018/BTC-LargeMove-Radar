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
import java.util.concurrent.TimeUnit

class BinanceMarketClient(
    private val onTrade: (TradeTick) -> Unit,
    private val onStatus: (String) -> Unit
) {
    private val http = OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS).readTimeout(15, TimeUnit.SECONDS).build()
    private val sockets = mutableMapOf<String, WebSocket>()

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

    fun connectAggTrades(symbol: String) {
        if (sockets.containsKey(symbol)) return
        val stream = symbol.lowercase() + "@aggTrade"
        val request = Request.Builder().url("wss://stream.binance.com:9443/ws/$stream").build()
        sockets[symbol] = http.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: okhttp3.Response) { onStatus("$symbol 逐笔成交已连接") }
            override fun onMessage(webSocket: WebSocket, text: String) {
                try {
                    val j = JSONObject(text)
                    onTrade(TradeTick(symbol, j.getString("p").toDouble(), j.getString("q").toDouble(), j.getBoolean("m"), j.getLong("T")))
                } catch (_: Exception) { onStatus("$symbol 成交数据解析异常") }
            }
            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {}
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: okhttp3.Response?) {
                sockets.remove(symbol); onStatus("$symbol WebSocket 中断，等待重连")
            }
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) { sockets.remove(symbol); onStatus("$symbol WebSocket 已关闭") }
        })
    }

    fun close() { sockets.values.forEach { it.close(1000, "monitor stopped") }; sockets.clear(); http.dispatcher.executorService.shutdown() }
}
