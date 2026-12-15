package com.leizong.monitor.data

import kotlin.math.abs

/**
 * Transparent heuristic score, not a calibrated probability.
 * A signal is withheld until enough candles and trade flow are available.
 */
object SignalEngine {
    fun evaluate(candles1m: List<Candle>, candles5m: List<Candle>, candles15m: List<Candle>, trades: List<TradeTick>, now: Long = System.currentTimeMillis(), tradeFlow: TradeFlow? = null): Signal {
        val completed1m = candles1m.dropLast(1)
        val tenHour = completed1m.takeLast(600)
        val high10h = tenHour.takeIf { it.size >= 600 }?.maxOf { it.high }
        val low10h = tenHour.takeIf { it.size >= 600 }?.minOf { it.low }
        val volumeBase = tenHour.takeIf { it.size >= 20 }?.dropLast(1)?.takeLast(19)?.map { it.volume }?.average()
        val volumeRatio = if (volumeBase != null && volumeBase > 0.0 && tenHour.isNotEmpty()) tenHour.last().volume / volumeBase else null
        val recentTrades = trades.filter { it.eventTime >= now - 30 * 60 * 1000L && it.eventTime <= now }
        val flow = tradeFlow ?: TradeFlow(
            recentTrades.filter { it.isAggressiveBuy }.sumOf { it.quoteQuantity },
            recentTrades.filterNot { it.isAggressiveBuy }.sumOf { it.quoteQuantity },
            recentTrades.size
        )
        if (candles1m.size < 30 || candles5m.size < 8 || candles15m.size < 4 || flow.tradeCount < 20) {
            return Signal(Direction.NEUTRAL, 0, 0.5, null, null, "数据不足，等待更多真实行情", high10h, low10h, volumeRatio)
        }
        val buy = flow.buyQuote
        val sell = flow.sellQuote
        val flowTotal = buy + sell
        if (flowTotal <= 0.0) return Signal(Direction.NEUTRAL, 0, 0.5, null, null, "成交额不足", high10h, low10h, volumeRatio)
        val buyRatio = buy / flowTotal

        val closes1 = candles1m.map { it.close }
        val closes5 = candles5m.map { it.close }
        val closes15 = candles15m.map { it.close }
        val rsi = rsi(closes1, 14)
        val macd = macdHistogram(closes1)
        val momentum1 = pct(closes1.last(), closes1[closes1.lastIndex - 4])
        val momentum5 = pct(closes5.last(), closes5[closes5.lastIndex - 2])
        val momentum15 = pct(closes15.last(), closes15[closes15.lastIndex - 1])

        var score = 0
        score += when { buyRatio > 0.60 -> 2; buyRatio < 0.40 -> -2; else -> 0 }
        score += momentum1.signPoints(0.08)
        score += momentum5.signPoints(0.12)
        score += momentum15.signPoints(0.18)
        score += when { rsi != null && rsi in 52.0..68.0 -> 1; rsi != null && rsi in 32.0..48.0 -> -1; else -> 0 }
        score += when { macd != null && macd > 0 -> 1; macd != null && macd < 0 -> -1; else -> 0 }

        val direction = when {
            score >= 4 -> Direction.BULLISH
            score <= -4 -> Direction.BEARISH
            else -> Direction.NEUTRAL
        }
        val reason = "主动买入 ${(buyRatio * 100).toInt()}%；1m ${"%.3f".format(momentum1)}%，5m ${"%.3f".format(momentum5)}%，15m ${"%.3f".format(momentum15)}%"
        return Signal(direction, score, buyRatio, rsi, macd, reason, high10h, low10h, volumeRatio)
    }

    private fun Double.signPoints(threshold: Double): Int = when { this > threshold -> 1; this < -threshold -> -1; else -> 0 }
    private fun pct(now: Double, before: Double): Double = if (before == 0.0) 0.0 else (now / before - 1.0) * 100.0

    private fun rsi(values: List<Double>, period: Int): Double? {
        if (values.size <= period) return null
        var gains = 0.0; var losses = 0.0
        for (i in values.size - period until values.size) {
            val d = values[i] - values[i - 1]
            if (d > 0) gains += d else losses -= d
        }
        if (losses == 0.0) return 100.0
        val rs = gains / losses
        return 100.0 - 100.0 / (1.0 + rs)
    }

    private fun ema(values: List<Double>, period: Int): List<Double> {
        if (values.isEmpty()) return emptyList()
        val alpha = 2.0 / (period + 1.0)
        val out = ArrayList<Double>(values.size)
        var current = values.first()
        values.forEachIndexed { i, v -> current = if (i == 0) v else alpha * v + (1 - alpha) * current; out.add(current) }
        return out
    }

    private fun macdHistogram(values: List<Double>): Double? {
        if (values.size < 35) return null
        val fast = ema(values, 12); val slow = ema(values, 26)
        val line = values.indices.map { fast[it] - slow[it] }
        val signal = ema(line, 9)
        return line.last() - signal.last()
    }
}
