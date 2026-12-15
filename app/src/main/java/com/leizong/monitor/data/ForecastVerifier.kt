package com.leizong.monitor.data

import java.util.UUID
import kotlin.math.abs

object ForecastVerifier {
    const val HORIZON_MS = 30 * 60 * 1000L
    // A 0.05% move is the initial flat band; keep configurable and report flat separately.
    const val MIN_MOVE_PERCENT = 0.05

    fun create(symbol: String, signal: Signal, referencePrice: Double, now: Long = System.currentTimeMillis()): Forecast? {
        if (signal.direction == Direction.NEUTRAL || referencePrice <= 0.0) return null
        return Forecast(UUID.randomUUID().toString(), symbol, signal.direction, referencePrice, signal.score, now, now + HORIZON_MS, false)
    }

    fun verifyPosition(position: ActualPosition, marketPrice: Double, now: Long): ActualPosition {
        if (position.result != ForecastResult.PENDING || now < position.expiresAt ||
            !marketPrice.isFinite() || marketPrice <= 0.0 || !position.entryPrice.isFinite() || position.entryPrice <= 0.0) return position
        val move = (marketPrice / position.entryPrice - 1.0) * 100.0
        val result = when {
            abs(move) < MIN_MOVE_PERCENT -> ForecastResult.FLAT
            position.direction == Direction.BULLISH && move > 0 -> ForecastResult.CORRECT
            position.direction == Direction.BEARISH && move < 0 -> ForecastResult.CORRECT
            else -> ForecastResult.WRONG
        }
        return position.copy(result = result, exitPrice = marketPrice)
    }

    fun verify(forecast: Forecast, marketPrice: Double, now: Long = System.currentTimeMillis()): Forecast {
        if (forecast.result != ForecastResult.PENDING || now < forecast.expiresAt || marketPrice <= 0.0) return forecast
        val move = (marketPrice / forecast.referencePrice - 1.0) * 100.0
        val result = when {
            abs(move) < MIN_MOVE_PERCENT -> ForecastResult.FLAT
            forecast.direction == Direction.BULLISH && move > 0 -> ForecastResult.CORRECT
            forecast.direction == Direction.BEARISH && move < 0 -> ForecastResult.CORRECT
            else -> ForecastResult.WRONG
        }
        return forecast.copy(result = result, verifiedPrice = marketPrice)
    }
}
