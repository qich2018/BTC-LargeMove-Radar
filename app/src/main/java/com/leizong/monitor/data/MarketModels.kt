package com.leizong.monitor.data

data class TradeTick(
    val symbol: String,
    val price: Double,
    val quantity: Double,
    val buyerIsMaker: Boolean,
    val eventTime: Long
) {
    val quoteQuantity: Double get() = price * quantity
    // Binance aggTrade m=true means buyer was maker, so the aggressor was the seller.
    val isAggressiveBuy: Boolean get() = !buyerIsMaker
}

data class TradeFlow(val buyQuote: Double, val sellQuote: Double, val tradeCount: Int)

data class Candle(
    val openTime: Long,
    val open: Double,
    val high: Double,
    val low: Double,
    val close: Double,
    val volume: Double,
    val takerBuyBaseVolume: Double,
    val closeTime: Long
) {
    val takerSellBaseVolume: Double get() = (volume - takerBuyBaseVolume).coerceAtLeast(0.0)
}

enum class Direction { BULLISH, BEARISH, NEUTRAL }
enum class ForecastResult { PENDING, CORRECT, WRONG, FLAT }

data class Forecast(
    val id: String,
    val symbol: String,
    val direction: Direction,
    val referencePrice: Double,
    val score: Int,
    val createdAt: Long,
    val expiresAt: Long,
    val opened: Boolean,
    val result: ForecastResult = ForecastResult.PENDING,
    val verifiedPrice: Double? = null
)

data class Signal(
    val direction: Direction,
    val score: Int,
    val buyRatio: Double,
    val rsi: Double?,
    val macdHistogram: Double?,
    val reason: String,
    val high10h: Double? = null,
    val low10h: Double? = null,
    val volumeRatio: Double? = null
)

data class ActualPosition(
    val id: String,
    val symbol: String,
    val direction: Direction,
    val entryPrice: Double,
    val openedAt: Long,
    val expiresAt: Long,
    val result: ForecastResult = ForecastResult.PENDING,
    val exitPrice: Double? = null
)
