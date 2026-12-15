package com.leizong.monitor.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class ForecastVerifierTest {
    private val start = 1_800_000_000_000L

    private fun forecast(direction: Direction): Forecast {
        val signal = Signal(direction, 5, 0.7, 60.0, 0.1, "test")
        return ForecastVerifier.create("BTCUSDT", signal, 100.0, start)!!
    }

    @Test fun neutralSignalDoesNotCreateForecast() {
        val signal = Signal(Direction.NEUTRAL, 0, 0.5, null, null, "insufficient data")
        assertNull(ForecastVerifier.create("BTCUSDT", signal, 100.0, start))
    }

    @Test fun bullishForecastCannotVerifyBeforeThirtyMinutes() {
        val f = forecast(Direction.BULLISH)
        val checked = ForecastVerifier.verify(f, 101.0, f.expiresAt - 1)
        assertEquals(ForecastResult.PENDING, checked.result)
        assertNull(checked.verifiedPrice)
    }

    @Test fun bullishForecastVerifiesCorrectAfterHorizon() {
        val f = forecast(Direction.BULLISH)
        val checked = ForecastVerifier.verify(f, 100.10, f.expiresAt)
        assertEquals(ForecastResult.CORRECT, checked.result)
        assertEquals(100.10, checked.verifiedPrice!!, 0.000001)
    }

    @Test fun bearishForecastVerifiesCorrectAfterHorizon() {
        val f = forecast(Direction.BEARISH)
        val checked = ForecastVerifier.verify(f, 99.90, f.expiresAt)
        assertEquals(ForecastResult.CORRECT, checked.result)
    }

    @Test fun moveInsideFlatBandIsNotCountedAsCorrect() {
        val f = forecast(Direction.BULLISH)
        val checked = ForecastVerifier.verify(f, 100.02, f.expiresAt)
        assertEquals(ForecastResult.FLAT, checked.result)
        assertNotNull(checked.verifiedPrice)
    }

    @Test fun oppositeMoveIsWrong() {
        val f = forecast(Direction.BULLISH)
        val checked = ForecastVerifier.verify(f, 99.90, f.expiresAt)
        assertEquals(ForecastResult.WRONG, checked.result)
    }

    private fun position(direction: Direction) = ActualPosition("test", "BTCUSDT", direction, 100.0, start + 120000, start + 120000 + ForecastVerifier.HORIZON_MS)

    @Test fun actualPositionUsesIndependentExpiry() {
        val p = position(Direction.BULLISH)
        assertEquals(ForecastResult.PENDING, ForecastVerifier.verifyPosition(p, 101.0, p.expiresAt - 1).result)
        assertEquals(ForecastResult.CORRECT, ForecastVerifier.verifyPosition(p, 101.0, p.expiresAt).result)
    }

    @Test fun actualPositionDirectionAndFlatBand() {
        val p = position(Direction.BEARISH)
        assertEquals(ForecastResult.CORRECT, ForecastVerifier.verifyPosition(p, 99.0, p.expiresAt).result)
        assertEquals(ForecastResult.WRONG, ForecastVerifier.verifyPosition(p, 101.0, p.expiresAt).result)
        assertEquals(ForecastResult.FLAT, ForecastVerifier.verifyPosition(p, 100.02, p.expiresAt).result)
    }

    @Test fun actualPositionCannotBeResettled() {
        val p = position(Direction.BULLISH)
        val settled = ForecastVerifier.verifyPosition(p, 101.0, p.expiresAt)
        assertEquals(settled, ForecastVerifier.verifyPosition(settled, 99.0, p.expiresAt + 1000))
    }

    @Test fun invalidExitPriceDoesNotSettlePosition() {
        val p = position(Direction.BULLISH)
        assertEquals(p, ForecastVerifier.verifyPosition(p, Double.NaN, p.expiresAt))
        assertEquals(p, ForecastVerifier.verifyPosition(p, 0.0, p.expiresAt))
    }
}
