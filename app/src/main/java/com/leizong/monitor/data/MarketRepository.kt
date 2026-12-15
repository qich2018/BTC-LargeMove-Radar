package com.leizong.monitor.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

class MarketRepository(context: Context, private val status: (String) -> Unit = {}) {
    private val store = LocalStore(context.applicationContext)
    private val forecastBook = ForecastBook(context.applicationContext)
    private val trades = ConcurrentHashMap<String, MutableList<TradeTick>>()
    private val client = BinanceMarketClient(
        onTrade = { tick ->
            val list = trades.getOrPut(tick.symbol) { mutableListOf() }
            synchronized(list) { list.add(tick); while (list.size > 2000) list.removeAt(0) }
        },
        onStatus = status
    )

    suspend fun warmup(symbol: String) = withContext(Dispatchers.IO) {
        for (interval in listOf("1m", "5m", "15m")) {
            val candles = client.klines(symbol, interval, 750)
            store.saveCandles(symbol, interval, candles)
        }
        client.connectAggTrades(symbol)
        status("$symbol 初始K线已补齐，逐笔成交连接中")
    }

    suspend fun analyze(symbol: String, currentPrice: Double): Signal = withContext(Dispatchers.Default) {
        val c1 = client.klines(symbol, "1m", 120)
        val c5 = client.klines(symbol, "5m", 80)
        val c15 = client.klines(symbol, "15m", 60)
        store.saveCandles(symbol, "1m", c1)
        store.saveCandles(symbol, "5m", c5)
        store.saveCandles(symbol, "15m", c15)
        val ticks = trades[symbol]?.let { synchronized(it) { it.toList() } } ?: emptyList()
        val signal = SignalEngine.evaluate(c1, c5, c15, ticks)
        forecastBook.createIfSignal(symbol, signal, currentPrice)
        forecastBook.verifyDue(symbol, currentPrice)
        AnomalyEngine.evaluate(symbol, c1, ticks, currentPrice).forEach {
            store.addAlert(it.symbol, it.type, it.price, it.reason, it.risk, it.at)
        }
        signal
    }

    fun forecasts() = forecastBook.recent()
    fun markOpened(id: String, opened: Boolean) = forecastBook.setOpened(id, opened)
    fun stats(symbol: String? = null, openedOnly: Boolean = false) = forecastBook.todayStats(symbol, openedOnly)
    fun alerts() = store.recentAlerts()
    fun close() = client.close()
}
