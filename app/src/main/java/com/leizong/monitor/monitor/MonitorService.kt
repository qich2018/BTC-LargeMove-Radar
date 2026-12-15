package com.leizong.monitor.monitor

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.IBinder
import com.leizong.monitor.data.MarketRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * User-initiated foreground market monitor. Android battery policy and OEM task killers
 * can still interrupt foreground services; the UI must never promise uninterrupted operation.
 */
class MonitorService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var repository: MarketRepository? = null

    override fun onCreate() {
        super.onCreate()
        createChannel()
        startForeground(NOTIFICATION_ID, buildNotification("正在初始化行情连接"))
        repository = MarketRepository(applicationContext) { updateNotification(it) }
        serviceScope.launch {
            val repo = repository ?: return@launch
            val symbols = listOf("BTCUSDT", "ETHUSDT")
            symbols.forEach { symbol ->
                try { repo.warmup(symbol) } catch (e: Exception) { updateNotification("$symbol 初始化失败，稍后重试") }
            }
            while (isActive) {
                for (symbol in symbols) {
                    try {
                        val (price, _) = repo.ticker(symbol)
                        repo.analyze(symbol, price)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        updateNotification("$symbol 网络异常，等待自动恢复")
                    }
                }
                delay(30_000)
            }
        }
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CHANNEL, "雷总监控器后台监控", NotificationManager.IMPORTANCE_LOW)
            )
        }
    }

    private fun buildNotification(message: String): Notification {
        return if (Build.VERSION.SDK_INT >= 26) {
            Notification.Builder(this, CHANNEL)
                .setContentTitle("雷总监控器")
                .setContentText(message)
                .setSmallIcon(android.R.drawable.ic_menu_view)
                .setOngoing(true)
                .build()
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
                .setContentTitle("雷总监控器")
                .setContentText(message)
                .setSmallIcon(android.R.drawable.ic_menu_view)
                .setOngoing(true)
                .build()
        }
    }

    private fun updateNotification(message: String) {
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, buildNotification(message))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    override fun onDestroy() {
        repository?.close()
        repository = null
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val CHANNEL = "lei_monitor_service"
        private const val NOTIFICATION_ID = 3001
    }
}
