package com.leizong.monitor.monitor

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.IBinder
import com.leizong.monitor.data.MarketRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job
import kotlin.math.abs

/** User-started foreground monitor; Android power and service limits still apply. */
class MonitorService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var repository: MarketRepository? = null
    private var btcEnabled = true
    private var ethEnabled = true
    private var monitorJob: Job? = null

    override fun onCreate() {
        super.onCreate()
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) manager.createNotificationChannel(
            NotificationChannel(CHANNEL, "雷总监控器后台监控", NotificationManager.IMPORTANCE_LOW)
        )
        startForeground(NOTIFICATION_ID, buildNotification("正在初始化行情连接"))
        repository = MarketRepository(applicationContext, status = { status -> updateNotification(status) })
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val servicePrefs = getSharedPreferences("radar_settings", MODE_PRIVATE)
        if (intent?.action == ACTION_STOP) {
            servicePrefs.edit().putBoolean("monitor_running", false).apply()
            stopSelf()
            return START_NOT_STICKY
        }
        servicePrefs.edit().putBoolean("monitor_running", true).apply()
        val saved = getSharedPreferences("radar_settings", MODE_PRIVATE)
        btcEnabled = intent?.getBooleanExtra(EXTRA_BTC, saved.getBoolean("btc_enabled", true))
            ?: saved.getBoolean("btc_enabled", true)
        ethEnabled = intent?.getBooleanExtra(EXTRA_ETH, saved.getBoolean("eth_enabled", true))
            ?: saved.getBoolean("eth_enabled", true)
        monitorJob?.cancel()
        monitorJob = serviceScope.launch {
            var btcReady = false
            var ethReady = false
            var previousBtcPrice: Double? = null
            var previousEthPrice: Double? = null
            while (isActive) {
                var fastMarket = false
                try {
                    if (btcEnabled && !btcReady) {
                        repository!!.warmup("BTCUSDT")
                        btcReady = true
                    }
                    if (ethEnabled && !ethReady) {
                        repository!!.warmup("ETHUSDT")
                        ethReady = true
                    }
                    if (btcEnabled && btcReady) {
                        val (price, _) = repository!!.ticker("BTCUSDT")
                        val previous = previousBtcPrice
                        if (previous != null && previous > 0.0 && abs(price / previous - 1.0) >= 0.0025) fastMarket = true
                        previousBtcPrice = price
                        repository!!.analyze("BTCUSDT", price)
                    }
                    if (ethEnabled && ethReady) {
                        val (price, _) = repository!!.ticker("ETHUSDT")
                        val previous = previousEthPrice
                        if (previous != null && previous > 0.0 && abs(price / previous - 1.0) >= 0.0025) fastMarket = true
                        previousEthPrice = price
                        repository!!.analyze("ETHUSDT", price)
                    }
                    updateNotification("BTC/ETH 监控运行中")
                } catch (_: Exception) {
                    updateNotification("网络异常 · 正在自动恢复并补充行情")
                }
                // Normal cadence is 15s; after a >=0.25% move since the previous sample, tighten to 5s.
                delay(if (fastMarket) 5_000L else 15_000L)
            }
        }
        return START_STICKY
    }

    private fun buildNotification(message: String): Notification =
        if (Build.VERSION.SDK_INT >= 26) {
            Notification.Builder(this, CHANNEL).setContentTitle("雷总监控器后台监控")
                .setContentText(message).setSmallIcon(android.R.drawable.ic_menu_view).setOngoing(true).build()
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this).setContentTitle("雷总监控器后台监控")
                .setContentText(message).setSmallIcon(android.R.drawable.ic_menu_view).setOngoing(true).build()
        }

    private fun updateNotification(message: String) {
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, buildNotification(message.take(100)))
    }

    override fun onDestroy() {
        monitorJob?.cancel()
        serviceScope.cancel()
        repository?.close()
        repository = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val ACTION_START = "com.leizong.monitor.action.START"
        const val ACTION_STOP = "com.leizong.monitor.action.STOP"
        const val EXTRA_BTC = "extra_btc_enabled"
        const val EXTRA_ETH = "extra_eth_enabled"
        private const val CHANNEL = "lei_monitor_service"
        private const val NOTIFICATION_ID = 3001
    }
}
