package com.leizong.monitor.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

class LocalStore(context: Context) : SQLiteOpenHelper(context, "lei_monitor.db", null, 5) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE forecasts(id TEXT PRIMARY KEY, symbol TEXT NOT NULL, direction TEXT NOT NULL, reference_price REAL NOT NULL, score INTEGER NOT NULL, created_at INTEGER NOT NULL, expires_at INTEGER NOT NULL, opened INTEGER NOT NULL DEFAULT 0, result TEXT NOT NULL, verified_price REAL)""")
        db.execSQL("""CREATE TABLE candles(symbol TEXT NOT NULL, interval TEXT NOT NULL, open_time INTEGER NOT NULL, open REAL, high REAL, low REAL, close REAL, volume REAL, taker_buy REAL, close_time INTEGER, PRIMARY KEY(symbol, interval, open_time))""")
        db.execSQL("""CREATE TABLE alerts(id INTEGER PRIMARY KEY AUTOINCREMENT, symbol TEXT NOT NULL, kind TEXT NOT NULL, price REAL NOT NULL, reason TEXT NOT NULL, risk TEXT NOT NULL, created_at INTEGER NOT NULL)""")
        db.execSQL("CREATE INDEX idx_forecasts_created ON forecasts(created_at)")
        db.execSQL("CREATE INDEX idx_candles_time ON candles(open_time)")
        db.execSQL("CREATE TABLE signals(symbol TEXT PRIMARY KEY, direction TEXT NOT NULL, score INTEGER NOT NULL, buy_ratio REAL NOT NULL, rsi REAL, macd REAL, reason TEXT NOT NULL, updated_at INTEGER NOT NULL, high10h REAL, low10h REAL, volume_ratio REAL)")
        db.execSQL("CREATE TABLE trades(symbol TEXT NOT NULL, event_time INTEGER NOT NULL, price REAL NOT NULL, quantity REAL NOT NULL, buyer_is_maker INTEGER NOT NULL, PRIMARY KEY(symbol,event_time,price,quantity))")
        db.execSQL("CREATE TABLE positions(id TEXT PRIMARY KEY, symbol TEXT NOT NULL, direction TEXT NOT NULL, entry_price REAL NOT NULL, opened_at INTEGER NOT NULL, expires_at INTEGER NOT NULL, result TEXT NOT NULL, exit_price REAL)")
    }
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) db.execSQL("CREATE TABLE IF NOT EXISTS signals(symbol TEXT PRIMARY KEY, direction TEXT NOT NULL, score INTEGER NOT NULL, buy_ratio REAL NOT NULL, rsi REAL, macd REAL, reason TEXT NOT NULL, updated_at INTEGER NOT NULL)")
        if (oldVersion < 3) db.execSQL("CREATE TABLE IF NOT EXISTS trades(symbol TEXT NOT NULL, event_time INTEGER NOT NULL, price REAL NOT NULL, quantity REAL NOT NULL, buyer_is_maker INTEGER NOT NULL, PRIMARY KEY(symbol,event_time,price,quantity))")
        if (oldVersion < 4) {
            db.execSQL("ALTER TABLE signals ADD COLUMN high10h REAL")
            db.execSQL("ALTER TABLE signals ADD COLUMN low10h REAL")
            db.execSQL("ALTER TABLE signals ADD COLUMN volume_ratio REAL")
        }
        if (oldVersion < 5) {
            db.execSQL("CREATE TABLE IF NOT EXISTS positions(id TEXT PRIMARY KEY, symbol TEXT NOT NULL, direction TEXT NOT NULL, entry_price REAL NOT NULL, opened_at INTEGER NOT NULL, expires_at INTEGER NOT NULL, result TEXT NOT NULL, exit_price REAL)")
        }
    }

    @Synchronized fun saveTrades(items: List<TradeTick>) {
        if (items.isEmpty()) return
        val db = writableDatabase
        db.beginTransaction()
        try {
            items.forEach { tick ->
                val values = ContentValues().apply {
                    put("symbol", tick.symbol); put("event_time", tick.eventTime); put("price", tick.price)
                    put("quantity", tick.quantity); put("buyer_is_maker", if (tick.buyerIsMaker) 1 else 0)
                }
                db.insertWithOnConflict("trades", null, values, SQLiteDatabase.CONFLICT_IGNORE)
            }
            db.execSQL("DELETE FROM trades WHERE event_time < ?", arrayOf(System.currentTimeMillis() - 12 * 60 * 60 * 1000L))
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    fun latestTradeTime(symbol: String): Long? {
        val c = readableDatabase.rawQuery("SELECT MAX(event_time) FROM trades WHERE symbol=?", arrayOf(symbol))
        return c.use { if (it.moveToFirst() && !it.isNull(0)) it.getLong(0) else null }
    }

    fun recentTradeFlow(symbol: String, since: Long): TradeFlow {
        val c = readableDatabase.rawQuery(
            "SELECT COALESCE(SUM(CASE WHEN buyer_is_maker=0 THEN price*quantity ELSE 0 END),0), COALESCE(SUM(CASE WHEN buyer_is_maker=1 THEN price*quantity ELSE 0 END),0), COUNT(*) FROM trades WHERE symbol=? AND event_time>=?",
            arrayOf(symbol, since.toString())
        )
        return c.use {
            if (!it.moveToFirst()) TradeFlow(0.0, 0.0, 0)
            else TradeFlow(it.getDouble(0), it.getDouble(1), it.getInt(2))
        }
    }

    fun recentTrades(symbol: String, limit: Int = 2000): List<TradeTick> {
        val c = readableDatabase.rawQuery("SELECT event_time,price,quantity,buyer_is_maker FROM trades WHERE symbol=? ORDER BY event_time DESC LIMIT ?", arrayOf(symbol, limit.toString()))
        return c.use { cursor -> buildList {
            while (cursor.moveToNext()) add(TradeTick(symbol, cursor.getDouble(1), cursor.getDouble(2), cursor.getInt(3) == 1, cursor.getLong(0)))
        }.asReversed() }
    }

    @Synchronized fun saveSignal(symbol: String, signal: Signal, at: Long = System.currentTimeMillis()) {
        val values = ContentValues().apply {
            put("symbol", symbol); put("direction", signal.direction.name); put("score", signal.score); put("buy_ratio", signal.buyRatio)
            if (signal.rsi == null) putNull("rsi") else put("rsi", signal.rsi)
            if (signal.macdHistogram == null) putNull("macd") else put("macd", signal.macdHistogram)
            put("reason", signal.reason); put("updated_at", at)
            if (signal.high10h == null) putNull("high10h") else put("high10h", signal.high10h)
            if (signal.low10h == null) putNull("low10h") else put("low10h", signal.low10h)
            if (signal.volumeRatio == null) putNull("volume_ratio") else put("volume_ratio", signal.volumeRatio)
        }
        writableDatabase.insertWithOnConflict("signals", null, values, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun latestSignal(symbol: String): Signal? {
        val c = readableDatabase.rawQuery("SELECT direction,score,buy_ratio,rsi,macd,reason,high10h,low10h,volume_ratio FROM signals WHERE symbol=?", arrayOf(symbol))
        return c.use { if (!it.moveToFirst()) null else Signal(Direction.valueOf(it.getString(0)), it.getInt(1), it.getDouble(2), if (it.isNull(3)) null else it.getDouble(3), if (it.isNull(4)) null else it.getDouble(4), it.getString(5), if (it.isNull(6)) null else it.getDouble(6), if (it.isNull(7)) null else it.getDouble(7), if (it.isNull(8)) null else it.getDouble(8)) }
    }

    @Synchronized fun saveForecast(f: Forecast) {
        val v = ContentValues().apply {
            put("id", f.id); put("symbol", f.symbol); put("direction", f.direction.name); put("reference_price", f.referencePrice)
            put("score", f.score); put("created_at", f.createdAt); put("expires_at", f.expiresAt); put("opened", if (f.opened) 1 else 0)
            put("result", f.result.name); if (f.verifiedPrice == null) putNull("verified_price") else put("verified_price", f.verifiedPrice)
        }
        writableDatabase.insertWithOnConflict("forecasts", null, v, SQLiteDatabase.CONFLICT_REPLACE)
    }

    @Synchronized fun markOpened(id: String, opened: Boolean) {
        writableDatabase.execSQL("UPDATE forecasts SET opened=? WHERE id=?", arrayOf(if (opened) 1 else 0, id))
    }

    @Synchronized fun latestForecastCreatedAt(symbol: String): Long? {
        val c = readableDatabase.rawQuery("SELECT MAX(created_at) FROM forecasts WHERE symbol=?", arrayOf(symbol))
        return c.use { if (it.moveToFirst() && !it.isNull(0)) it.getLong(0) else null }
    }

    @Synchronized fun saveCandles(symbol: String, interval: String, candles: List<Candle>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            candles.forEach { c ->
                val v = ContentValues().apply {
                    put("symbol", symbol); put("interval", interval); put("open_time", c.openTime); put("open", c.open)
                    put("high", c.high); put("low", c.low); put("close", c.close); put("volume", c.volume)
                    put("taker_buy", c.takerBuyBaseVolume); put("close_time", c.closeTime)
                }
                db.insertWithOnConflict("candles", null, v, SQLiteDatabase.CONFLICT_REPLACE)
            }
            db.execSQL("DELETE FROM candles WHERE open_time < ?", arrayOf(System.currentTimeMillis() - 12 * 60 * 60 * 1000L))
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }


    @Synchronized fun savePosition(p: ActualPosition) {
        val v = ContentValues().apply {
            put("id", p.id); put("symbol", p.symbol); put("direction", p.direction.name)
            put("entry_price", p.entryPrice); put("opened_at", p.openedAt); put("expires_at", p.expiresAt)
            put("result", p.result.name); if (p.exitPrice == null) putNull("exit_price") else put("exit_price", p.exitPrice)
        }
        writableDatabase.insertWithOnConflict("positions", null, v, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun pendingPositions(symbol: String, now: Long): List<ActualPosition> {
        val c = readableDatabase.rawQuery("SELECT id,symbol,direction,entry_price,opened_at,expires_at,result,exit_price FROM positions WHERE symbol=? AND result=? AND expires_at<=? ORDER BY expires_at", arrayOf(symbol, ForecastResult.PENDING.name, now.toString()))
        return c.use { cur -> buildList {
            while (cur.moveToNext()) add(ActualPosition(cur.getString(0),cur.getString(1),Direction.valueOf(cur.getString(2)),cur.getDouble(3),cur.getLong(4),cur.getLong(5),ForecastResult.valueOf(cur.getString(6)),if(cur.isNull(7)) null else cur.getDouble(7)))
        } }
    }

    @Synchronized fun completePosition(position: ActualPosition, exitPrice: Double) {
        val move = (exitPrice / position.entryPrice - 1.0) * 100.0
        val result = when {
            kotlin.math.abs(move) < ForecastVerifier.MIN_MOVE_PERCENT -> ForecastResult.FLAT
            position.direction == Direction.BULLISH && move > 0 -> ForecastResult.CORRECT
            position.direction == Direction.BEARISH && move < 0 -> ForecastResult.CORRECT
            else -> ForecastResult.WRONG
        }
        writableDatabase.execSQL("UPDATE positions SET result=?, exit_price=? WHERE id=? AND result=?", arrayOf(result.name, exitPrice, position.id, ForecastResult.PENDING.name))
    }

    fun positionStats(symbol: String? = null, todayOnly: Boolean = true): AccuracyStats {
        val conditions = mutableListOf("1=1")
        val args = mutableListOf<String>()
        if (todayOnly) {
            val zone = java.time.ZoneId.systemDefault()
            val day = java.time.LocalDate.now(zone)
            conditions.add("opened_at>=? AND opened_at<?")
            args.add(day.atStartOfDay(zone).toInstant().toEpochMilli().toString())
            args.add(day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli().toString())
        }
        if (symbol != null) { conditions.add("symbol=?"); args.add(symbol) }
        val counts = mutableMapOf<String, Int>()
        readableDatabase.rawQuery("SELECT result, COUNT(*) FROM positions WHERE " + conditions.joinToString(" AND ") + " GROUP BY result", args.toTypedArray()).use { cursor ->
            while (cursor.moveToNext()) counts[cursor.getString(0)] = cursor.getInt(1)
        }
        val correct = counts[ForecastResult.CORRECT.name] ?: 0
        val wrong = counts[ForecastResult.WRONG.name] ?: 0
        val pending = counts[ForecastResult.PENDING.name] ?: 0
        return AccuracyStats(correct + wrong, correct, wrong, if (correct + wrong == 0) null else correct * 100.0 / (correct + wrong), pending)
    }

    fun recentPositions(limit: Int = 20): List<ActualPosition> {
        val c = readableDatabase.rawQuery("SELECT id,symbol,direction,entry_price,opened_at,expires_at,result,exit_price FROM positions ORDER BY opened_at DESC LIMIT ?", arrayOf(limit.toString()))
        return c.use { cur -> buildList {
            while (cur.moveToNext()) add(ActualPosition(cur.getString(0),cur.getString(1),Direction.valueOf(cur.getString(2)),cur.getDouble(3),cur.getLong(4),cur.getLong(5),ForecastResult.valueOf(cur.getString(6)),if(cur.isNull(7)) null else cur.getDouble(7)))
        } }
    }

    @Synchronized fun addAlert(symbol: String, kind: String, price: Double, reason: String, risk: String, at: Long = System.currentTimeMillis()) {
        val v = ContentValues().apply { put("symbol", symbol); put("kind", kind); put("price", price); put("reason", reason); put("risk", risk); put("created_at", at) }
        writableDatabase.insert("alerts", null, v)
    }

    fun recentAlerts(limit: Int = 100): List<Anomaly> {
        val c = readableDatabase.rawQuery("SELECT symbol,kind,price,reason,risk,created_at FROM alerts ORDER BY created_at DESC LIMIT ?", arrayOf(limit.toString()))
        return c.use { cursor ->
            buildList {
                while (cursor.moveToNext()) add(Anomaly(cursor.getString(0), cursor.getString(1), cursor.getDouble(2), cursor.getString(3), cursor.getString(4), cursor.getLong(5)))
            }
        }
    }
}
