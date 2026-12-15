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
}
