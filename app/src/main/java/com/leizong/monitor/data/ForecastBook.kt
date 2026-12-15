package com.leizong.monitor.data

import android.content.Context
import android.database.Cursor

class ForecastBook(context: Context) {
    private val store = LocalStore(context)

    fun createIfSignal(symbol: String, signal: Signal, price: Double, now: Long = System.currentTimeMillis()): Forecast? {
        if (signal.direction == Direction.NEUTRAL) return null
        val cursor = store.readableDatabase.rawQuery(
            "SELECT direction,score,created_at FROM forecasts WHERE symbol=? ORDER BY created_at DESC LIMIT 1",
            arrayOf(symbol)
        )
        val previous = cursor.use {
            if (!it.moveToFirst()) null
            else Triple(Direction.valueOf(it.getString(0)), it.getInt(1), it.getLong(2))
        }
        // Avoid duplicate records for an unchanged signal, but never suppress a genuine
        // direction flip or a material score change: each such forecast gets its own ID
        // and may overlap an older pending forecast.
        if (previous != null) {
            val sameDirection = previous.first == signal.direction
            val smallScoreChange = kotlin.math.abs(previous.second - signal.score) < 2
            val withinHorizon = now - previous.third < ForecastVerifier.HORIZON_MS
            if (sameDirection && smallScoreChange && withinHorizon) return null
        }
        val forecast = ForecastVerifier.create(symbol, signal, price, now) ?: return null
        store.saveForecast(forecast)
        return forecast
    }

    fun setOpened(id: String, opened: Boolean) = store.markOpened(id, opened)

    fun dueForecasts(symbol: String, now: Long = System.currentTimeMillis()): List<Forecast> {
        val cursor = store.readableDatabase.rawQuery(
            "SELECT id,symbol,direction,reference_price,score,created_at,expires_at,opened,result,verified_price FROM forecasts WHERE symbol=? AND result=? AND expires_at<=? ORDER BY expires_at ASC",
            arrayOf(symbol, ForecastResult.PENDING.name, now.toString())
        )
        return cursor.use { c -> buildList { while (c.moveToNext()) add(c.toForecast()) } }
    }

    fun completeVerification(forecast: Forecast, price: Double, now: Long = System.currentTimeMillis()): Forecast {
        val verified = ForecastVerifier.verify(forecast, price, now)
        if (verified.result != ForecastResult.PENDING) store.saveForecast(verified)
        return verified
    }

    fun verifyDue(symbol: String, price: Double, now: Long = System.currentTimeMillis()): List<Forecast> {
        val db = store.readableDatabase
        val cursor = db.rawQuery(
            "SELECT id,symbol,direction,reference_price,score,created_at,expires_at,opened,result,verified_price FROM forecasts WHERE symbol=? AND result=? AND expires_at<=?",
            arrayOf(symbol, ForecastResult.PENDING.name, now.toString())
        )
        val completed = mutableListOf<Forecast>()
        cursor.use {
            while (it.moveToNext()) {
                val f = it.toForecast()
                val checked = ForecastVerifier.verify(f, price, now)
                store.saveForecast(checked)
                completed += checked
            }
        }
        return completed
    }

    fun recent(limit: Int = 10): List<Forecast> {
        val cursor = store.readableDatabase.rawQuery(
            "SELECT id,symbol,direction,reference_price,score,created_at,expires_at,opened,result,verified_price FROM forecasts ORDER BY created_at DESC LIMIT ?",
            arrayOf(limit.toString())
        )
        return cursor.use { c -> buildList { while (c.moveToNext()) add(c.toForecast()) } }
    }

    fun todayStats(symbol: String? = null, openedOnly: Boolean = false): AccuracyStats {
        val today = java.time.LocalDate.now(java.time.ZoneId.systemDefault()).atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        val where = StringBuilder("created_at>=?")
        val args = mutableListOf(today.toString())
        if (symbol != null) { where.append(" AND symbol=?"); args.add(symbol) }
        if (openedOnly) { where.append(" AND opened=1") }
        val c = store.readableDatabase.rawQuery(
            "SELECT SUM(CASE WHEN result IN (?, ?, ?) THEN 1 ELSE 0 END), SUM(CASE WHEN result=? THEN 1 ELSE 0 END), SUM(CASE WHEN result=? THEN 1 ELSE 0 END), SUM(CASE WHEN result=? THEN 1 ELSE 0 END) FROM forecasts WHERE $where",
            (listOf(ForecastResult.CORRECT.name, ForecastResult.WRONG.name, ForecastResult.FLAT.name, ForecastResult.CORRECT.name, ForecastResult.WRONG.name, ForecastResult.PENDING.name) + args).toTypedArray()
        )
        c.use {
            it.moveToFirst()
            val correct = if (it.isNull(1)) 0 else it.getInt(1)
            val wrong = if (it.isNull(2)) 0 else it.getInt(2)
            val pending = if (it.isNull(3)) 0 else it.getInt(3)
            val verified = correct + wrong
            return AccuracyStats(verified, correct, wrong, if (verified == 0) null else correct * 100.0 / verified, pending)
        }
    }

    fun historicalStats(symbol: String? = null, openedOnly: Boolean = false): AccuracyStats {
        val where = StringBuilder("1=1")
        val args = mutableListOf<String>()
        if (symbol != null) { where.append(" AND symbol=?"); args.add(symbol) }
        if (openedOnly) where.append(" AND opened=1")
        val sql = "SELECT SUM(CASE WHEN result IN (?, ?, ?) THEN 1 ELSE 0 END), SUM(CASE WHEN result=? THEN 1 ELSE 0 END), SUM(CASE WHEN result=? THEN 1 ELSE 0 END), SUM(CASE WHEN result=? THEN 1 ELSE 0 END) FROM forecasts WHERE $where"
        val queryArgs = (listOf(ForecastResult.CORRECT.name, ForecastResult.WRONG.name, ForecastResult.FLAT.name, ForecastResult.CORRECT.name, ForecastResult.WRONG.name, ForecastResult.PENDING.name) + args).toTypedArray()
        val c = store.readableDatabase.rawQuery(sql, queryArgs)
        c.use {
            it.moveToFirst()
            val correct = if (it.isNull(1)) 0 else it.getInt(1)
            val wrong = if (it.isNull(2)) 0 else it.getInt(2)
            val pending = if (it.isNull(3)) 0 else it.getInt(3)
            val denominator = correct + wrong
            return AccuracyStats(denominator, correct, wrong, if (denominator == 0) null else correct * 100.0 / denominator, pending)
        }
    }

    private fun Cursor.toForecast() = Forecast(
        getString(0), getString(1), Direction.valueOf(getString(2)), getDouble(3), getInt(4),
        getLong(5), getLong(6), getInt(7) == 1, ForecastResult.valueOf(getString(8)),
        if (isNull(9)) null else getDouble(9)
    )
}

data class AccuracyStats(val completed: Int, val correct: Int, val wrong: Int, val accuracy: Double?, val pending: Int = 0)
