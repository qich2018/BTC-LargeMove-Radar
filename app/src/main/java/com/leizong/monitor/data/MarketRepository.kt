package com.leizong.monitor.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import java.util.UUID

class MarketRepository(
    context: Context,
    private val status: (String) -> Unit = {}
) {
    private val store = LocalStore(context.applicationContext)
    private val forecastBook = ForecastBook(context.applicationContext)
    private val trades = ConcurrentHashMap<String, MutableList<TradeTick>>()
    private val lastAlertAt = ConcurrentHashMap<String, Long>()
    private val tradeBatchCounts = ConcurrentHashMap<String, java.util.concurrent.atomic.AtomicInteger>()
    private val lastTradeBackfillAt = ConcurrentHashMap<String, Long>()
    private val client = BinanceMarketClient(
        onTrade = { tick ->
            val list = trades.getOrPut(tick.symbol) { mutableListOf() }
            val batch = synchronized(list) {
                list.add(tick)
                while (list.size > 2000) list.removeAt(0)
                if ((tradeBatchCounts.getOrPut(tick.symbol) { java.util.concurrent.atomic.AtomicInteger(0) }.incrementAndGet() % 25) == 0) list.takeLast(25).toList() else emptyList()
            }
            if (batch.isNotEmpty()) store.saveTrades(batch)
        },
        onStatus = status
    )

    suspend fun warmup(symbol: String) = withContext(Dispatchers.IO) {
        for (interval in listOf("1m", "5m", "15m")) {
            val candles = client.klines(symbol, interval, 750)
            store.saveCandles(symbol, interval, candles)
        }
        val cached = store.recentTrades(symbol)
        val list = trades.getOrPut(symbol) { mutableListOf() }
        synchronized(list) { list.clear(); list.addAll(cached) }
        val now = System.currentTimeMillis()
        var startAt = maxOf((store.latestTradeTime(symbol) ?: 0L) + 1L, now - 30 * 60 * 1000L)
        var continueBackfill = true
        repeat(50) {
            if (!continueBackfill) return@repeat
            val recovered = client.aggTrades(symbol, startAt, 1000)
            if (recovered.isEmpty()) {
                continueBackfill = false
            } else {
                store.saveTrades(recovered)
                synchronized(list) {
                    list.addAll(recovered)
                    while (list.size > 2000) list.removeAt(0)
                }
                val nextStart = recovered.last().eventTime + 1L
                if (nextStart <= startAt || recovered.size < 1000) continueBackfill = false
                else startAt = nextStart
            }
        }
        client.connectAggTrades(symbol)
        status("$symbol 初始K线已补齐，逐笔成交连接中")
    }


    suspend fun ticker(symbol: String): Pair<Double, Double> = client.ticker(symbol)

    private suspend fun backfillTradeGap(symbol: String) = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val previous = lastTradeBackfillAt[symbol] ?: 0L
        if (now - previous < 120_000L) return@withContext
        lastTradeBackfillAt[symbol] = now
        var startAt = (store.latestTradeTime(symbol) ?: (now - 12 * 60 * 60 * 1000L)) + 1L
        repeat(5) {
            val recovered = client.aggTrades(symbol, startAt, 1000)
            if (recovered.isEmpty()) return@withContext
            store.saveTrades(recovered)
            val list = trades.getOrPut(symbol) { mutableListOf() }
            synchronized(list) {
                val newest = list.lastOrNull()?.eventTime ?: 0L
                list.addAll(recovered.filter { it.eventTime > newest })
                list.sortBy { it.eventTime }
                while (list.size > 2000) list.removeAt(0)
            }
            val next = recovered.last().eventTime + 1L
            if (next <= startAt || recovered.size < 1000) return@withContext
            startAt = next
        }
    }

    suspend fun analyze(symbol: String, currentPrice: Double): Signal = withContext(Dispatchers.Default) {
        backfillTradeGap(symbol)
        val c1 = client.klines(symbol, "1m", 750)
        val c5 = client.klines(symbol, "5m", 80)
        val c15 = client.klines(symbol, "15m", 60)
        store.saveCandles(symbol, "1m", c1)
        store.saveCandles(symbol, "5m", c5)
        store.saveCandles(symbol, "15m", c15)
        val ticks = trades[symbol]?.let { synchronized(it) { it.toList() } } ?: emptyList()
        val now = System.currentTimeMillis()
        val rollingFlow = store.recentTradeFlow(symbol, now - 30 * 60 * 1000L)
        val signal = SignalEngine.evaluate(c1, c5, c15, ticks, now, rollingFlow)
        store.saveSignal(symbol, signal)
        if (signal.direction != Direction.NEUTRAL) {
            forecastBook.createIfSignal(symbol, signal, currentPrice, now)
        }
        store.pendingPositions(symbol, now).forEach { position ->
            val expiryTrade = try { client.firstTradeAtOrAfter(symbol, position.expiresAt) } catch (_: Exception) { null }
            if (expiryTrade != null && expiryTrade.eventTime - position.expiresAt <= 120_000L) {
                store.completePosition(position, expiryTrade.price)
            }
        }
        forecastBook.dueForecasts(symbol, now).forEach { due ->
            val expiryTrade = try {
                client.firstTradeAtOrAfter(symbol, due.expiresAt)
            } catch (_: Exception) {
                null
            }
            // Use the first real trade at/after the 30-minute horizon, not the close
            // of the containing 1-minute candle (which can be up to 60 seconds late).
            if (expiryTrade != null && expiryTrade.eventTime - due.expiresAt <= 120_000L) {
                forecastBook.completeVerification(due, expiryTrade.price, now)
            }
        }
        AnomalyEngine.evaluate(symbol, c1, ticks, currentPrice, rollingFlow).forEach { anomaly ->
            val key = "${anomaly.symbol}:${anomaly.type}"
            val previous = lastAlertAt[key] ?: 0L
            if (now - previous >= 60_000L) {
                store.addAlert(anomaly.symbol, anomaly.type, anomaly.price, anomaly.reason, anomaly.risk, anomaly.at)
                lastAlertAt[key] = now
            }
        }
        signal
    }

    fun latestSignal(symbol: String) = store.latestSignal(symbol)
    fun forecasts() = forecastBook.recent()
    fun markOpened(id: String, opened: Boolean) = forecastBook.setOpened(id, opened)
    fun openActualPosition(symbol: String, direction: Direction, entryPrice: Double, now: Long = System.currentTimeMillis()): ActualPosition {
        require(direction != Direction.NEUTRAL && entryPrice > 0.0)
        val position = ActualPosition(UUID.randomUUID().toString(), symbol, direction, entryPrice, now, now + ForecastVerifier.HORIZON_MS)
        store.savePosition(position)
        return position
    }
    fun actualPositions() = store.recentPositions()

    fun stats(symbol: String? = null, openedOnly: Boolean = false) = if (openedOnly) store.positionStats(symbol) else forecastBook.todayStats(symbol)
    fun historicalStats(symbol: String? = null, openedOnly: Boolean = false) = if (openedOnly) store.positionStats(symbol, false) else forecastBook.historicalStats(symbol)
    fun alerts() = store.recentAlerts()
    fun close() = client.close()
}
