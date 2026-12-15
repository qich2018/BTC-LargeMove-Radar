package com.leizong.monitor.data

import kotlin.math.abs

data class Anomaly(val symbol: String, val type: String, val price: Double, val reason: String, val risk: String, val at: Long = System.currentTimeMillis())

object AnomalyEngine {
    fun evaluate(symbol: String, candles: List<Candle>, trades: List<TradeTick>, currentPrice: Double): List<Anomaly> {
        // Exclude the currently forming candle so its own high/low cannot mask a live breakout.
        if (candles.size < 601 || currentPrice <= 0.0) return emptyList()
        val completedWindow = candles.dropLast(1).takeLast(600)
        val high = completedWindow.maxOf { it.high }
        val low = completedWindow.minOf { it.low }
        val out = mutableListOf<Anomaly>()
        if (currentPrice > high) out += Anomaly(symbol, "突破10小时高点", currentPrice, "价格高于过去10小时已缓存K线最高价", "高")
        if (currentPrice < low) out += Anomaly(symbol, "跌破10小时低点", currentPrice, "价格低于过去10小时已缓存K线最低价", "高")

        val recent = trades.takeLast(100)
        if (recent.size >= 30) {
            val buy = recent.filter { it.isAggressiveBuy }.sumOf { it.quoteQuantity }
            val sell = recent.filterNot { it.isAggressiveBuy }.sumOf { it.quoteQuantity }
            val total = buy + sell
            if (total > 0) {
                val ratio = buy / total
                if (ratio >= .70) out += Anomaly(symbol, "主动买入占优", currentPrice, "最近100笔聚合成交主动买入额占比达到70%以上", "中")
                if (ratio <= .30) out += Anomaly(symbol, "主动卖出占优", currentPrice, "最近100笔聚合成交主动卖出额占比达到70%以上", "中")
            }
        }
        if (completedWindow.size >= 20) {
            val base = completedWindow.takeLast(20).dropLast(1).map { it.volume }.average()
            val latest = completedWindow.last().volume
            if (base > 0 && latest > base * 3) out += Anomaly(symbol, "成交量异常放大", currentPrice, "最新完整K线成交量超过前19根均值3倍", "中")
        }
        val last = candles.takeLast(3)
        if (last.size == 3) {
            val move = abs((last.last().close / last.first().open - 1.0) * 100.0)
            if (move >= 1.0) out += Anomaly(symbol, if (last.last().close > last.first().open) "短时急速拉升" else "短时快速下跌", currentPrice, "最近3根1分钟K线累计变动达到1%", "高")
        }
        return out
    }
}
