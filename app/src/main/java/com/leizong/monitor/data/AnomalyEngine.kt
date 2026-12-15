package com.leizong.monitor.data

import kotlin.math.abs

data class Anomaly(val symbol: String, val type: String, val price: Double, val reason: String, val risk: String, val at: Long = System.currentTimeMillis())

object AnomalyEngine {
    fun evaluate(symbol: String, candles: List<Candle>, trades: List<TradeTick>, currentPrice: Double, flow30m: TradeFlow? = null): List<Anomaly> {
        if (candles.size < 601 || currentPrice <= 0.0) return emptyList()
        val completedWindow = candles.dropLast(1).takeLast(600)
        val high = completedWindow.maxOf { it.high }
        val low = completedWindow.minOf { it.low }
        val out = mutableListOf<Anomaly>()
        if (currentPrice > high) out += Anomaly(symbol, "突破10小时高点", currentPrice, "价格高于过去10小时已完成1分钟K线最高价", "高")
        if (currentPrice < low) out += Anomaly(symbol, "跌破10小时低点", currentPrice, "价格低于过去10小时已完成1分钟K线最低价", "高")

        if (candles.size >= 603) {
            val priorRange = candles.dropLast(2).takeLast(600)
            val priorHigh = priorRange.maxOf { it.high }
            val priorLow = priorRange.minOf { it.low }
            val lastCompleted = candles[candles.lastIndex - 1]
            if (lastCompleted.high > priorHigh && lastCompleted.close <= priorHigh) {
                out += Anomaly(symbol, "假突破警告", lastCompleted.close, "已完成1分钟K线曾上破此前10小时高点，但收盘回落至区间内", "高", lastCompleted.closeTime)
            }
            if (lastCompleted.low < priorLow && lastCompleted.close >= priorLow) {
                out += Anomaly(symbol, "假跌破警告", lastCompleted.close, "已完成1分钟K线曾下破此前10小时低点，但收盘回到区间内", "高", lastCompleted.closeTime)
            }
        }

        val flow = flow30m ?: run {
            val recent = trades.filter { it.eventTime >= System.currentTimeMillis() - 30 * 60 * 1000L }
            TradeFlow(recent.filter { it.isAggressiveBuy }.sumOf { it.quoteQuantity },
                recent.filterNot { it.isAggressiveBuy }.sumOf { it.quoteQuantity }, recent.size)
        }
        val total = flow.buyQuote + flow.sellQuote
        if (flow.tradeCount >= 30 && total > 0.0) {
            val buyRatio = flow.buyQuote / total
            if (buyRatio >= .70) out += Anomaly(symbol, "主动买入占优", currentPrice, "最近30分钟主动买入成交额占比达到70%以上", "中")
            if (buyRatio <= .30) out += Anomaly(symbol, "主动卖出占优", currentPrice, "最近30分钟主动卖出成交额占比达到70%以上", "中")
        }

        if (completedWindow.size >= 20) {
            val base = completedWindow.takeLast(20).dropLast(1).map { it.volume }.average()
            val latest = completedWindow.last().volume
            if (base > 0 && latest > base * 3) out += Anomaly(symbol, "成交量异常放大", currentPrice, "最新完整1分钟K线成交量超过前19根均值3倍", "中")
        }

        val recentCandles = candles.takeLast(4)
        if (recentCandles.size == 4) {
            val move = (currentPrice / recentCandles.first().open - 1.0) * 100.0
            if (move >= 1.0) out += Anomaly(symbol, "短时急速拉升", currentPrice, "最近约3分钟价格较首根K线开盘价上涨达到1%", "高")
            if (move <= -1.0) out += Anomaly(symbol, "瀑布式下跌", currentPrice, "最近约3分钟价格较首根K线开盘价下跌达到1%", "高")
        }

        val recentTrades = trades.takeLast(200)
        if (recentTrades.size >= 80) {
            val split = recentTrades.size / 2
            val first = recentTrades.take(split)
            val second = recentTrades.drop(split)
            fun buyRatio(items: List<TradeTick>): Double {
                val buy = items.filter { it.isAggressiveBuy }.sumOf { it.quoteQuantity }
                val sell = items.filterNot { it.isAggressiveBuy }.sumOf { it.quoteQuantity }
                return if (buy + sell <= 0.0) .5 else buy / (buy + sell)
            }
            val beforeRatio = buyRatio(first)
            val afterRatio = buyRatio(second)
            if ((beforeRatio >= .65 && afterRatio <= .35) || (beforeRatio <= .35 && afterRatio >= .65)) {
                out += Anomaly(symbol, "买卖力量突然反转", currentPrice, "前后两组逐笔成交主动买入占比由 ${(beforeRatio * 100).toInt()}% 变为 ${(afterRatio * 100).toInt()}%", "高")
            }
        }
        return out
    }
}
