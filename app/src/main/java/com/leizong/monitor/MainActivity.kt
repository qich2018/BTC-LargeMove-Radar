package com.leizong.monitor

import android.os.Bundle
import android.content.Intent
import android.os.Build
import android.Manifest
import android.content.pm.PackageManager
import com.leizong.monitor.monitor.MonitorService
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.leizong.monitor.data.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val Navy = Color(0xFF071426)
private val Panel = Color(0xFF10243B)
private val Cyan = Color(0xFF48C7E8)
private val Green = Color(0xFF28D17C)
private val Red = Color(0xFFFF5B66)
private val Amber = Color(0xFFFFC857)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { RadarApp() }
    }
}

@Composable
private fun RadarApp() {
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    var page by remember { mutableIntStateOf(0) }
    var running by remember { mutableStateOf(context.getSharedPreferences("radar_settings", android.content.Context.MODE_PRIVATE).getBoolean("monitor_running", false)) }
    var connection by remember { mutableStateOf("尚未启动监控") }
    var btcPrice by remember { mutableDoubleStateOf(0.0) }
    var ethPrice by remember { mutableDoubleStateOf(0.0) }
    var btcChange by remember { mutableDoubleStateOf(0.0) }
    var ethChange by remember { mutableDoubleStateOf(0.0) }
    var btcSignal by remember { mutableStateOf<Signal?>(null) }
    var ethSignal by remember { mutableStateOf<Signal?>(null) }
    var forecasts by remember { mutableStateOf<List<Forecast>>(emptyList()) }
    var openingIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var actualPositions by remember { mutableStateOf<List<ActualPosition>>(emptyList()) }
    var alerts by remember { mutableStateOf<List<Anomaly>>(emptyList()) }
    var alertFilter by remember { mutableStateOf("全部") }
    var allStats by remember { mutableStateOf(AccuracyStats(0, 0, 0, null)) }
    var openedStats by remember { mutableStateOf(AccuracyStats(0, 0, 0, null)) }
    var btcStats by remember { mutableStateOf(AccuracyStats(0, 0, 0, null)) }
    var ethStats by remember { mutableStateOf(AccuracyStats(0, 0, 0, null)) }
    var btcOpenedStats by remember { mutableStateOf(AccuracyStats(0, 0, 0, null)) }
    var ethOpenedStats by remember { mutableStateOf(AccuracyStats(0, 0, 0, null)) }
    var lifetimeStats by remember { mutableStateOf(AccuracyStats(0, 0, 0, null)) }
    var lifetimeOpenedStats by remember { mutableStateOf(AccuracyStats(0, 0, 0, null)) }
    val preferences = remember { context.getSharedPreferences("radar_settings", android.content.Context.MODE_PRIVATE) }
    var btcEnabled by remember { mutableStateOf(preferences.getBoolean("btc_enabled", true)) }
    var ethEnabled by remember { mutableStateOf(preferences.getBoolean("eth_enabled", true)) }
    var lastUpdate by remember { mutableStateOf("等待数据") }
    var clockNow by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (isActive) {
            clockNow = System.currentTimeMillis()
            delay(1_000L)
        }
    }
    val repository = remember { MarketRepository(context.applicationContext) { msg -> connection = msg } }
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            running = true
        } else {
            connection = "通知权限未开启；后台监控通知可能无法正常显示"
        }
    }

    DisposableEffect(repository) {
        onDispose { repository.close() }
    }

    LaunchedEffect(btcEnabled, ethEnabled) {
        preferences.edit().putBoolean("btc_enabled", btcEnabled).putBoolean("eth_enabled", ethEnabled).apply()
    }

    LaunchedEffect(running) {
        preferences.edit().putBoolean("monitor_running", running).apply()
    }

    LaunchedEffect(running, btcEnabled, ethEnabled) {
        val serviceIntent = Intent(context, MonitorService::class.java)
        if (running) {
            try {
                serviceIntent.putExtra(MonitorService.EXTRA_BTC, btcEnabled)
            serviceIntent.putExtra(MonitorService.EXTRA_ETH, ethEnabled)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(serviceIntent)
                else context.startService(serviceIntent)
            } catch (_: Exception) {
                connection = "后台服务启动失败，请检查通知与系统限制"
            }
        } else {
            context.stopService(serviceIntent)
        }
    }

    fun refreshHistory() {
        scope.launch(Dispatchers.IO) {
            val f = repository.forecasts()
            val positions = repository.actualPositions()
            val a = repository.alerts()
            val s1 = repository.stats()
            val s2 = repository.stats(openedOnly = true)
            val bs = repository.stats("BTCUSDT")
            val es = repository.stats("ETHUSDT")
            val bos = repository.stats("BTCUSDT", openedOnly = true)
            val eos = repository.stats("ETHUSDT", openedOnly = true)
            val ls = repository.historicalStats()
            val los = repository.historicalStats(openedOnly = true)
            withContext(Dispatchers.Main) {
                forecasts = f
                actualPositions = positions
                alerts = a
                allStats = s1
                openedStats = s2
                btcStats = bs; ethStats = es
                btcOpenedStats = bos; ethOpenedStats = eos
                lifetimeStats = ls; lifetimeOpenedStats = los
            }
        }
    }

    fun recordPosition(symbol: String, direction: Direction) {
        if (!running || symbol in openingIds) return
        openingIds = openingIds + symbol
        val openedAt = System.currentTimeMillis()
        scope.launch {
            try {
                val price = repository.ticker(symbol).first
                require(price.isFinite() && price > 0)
                withContext(Dispatchers.IO) { repository.openActualPosition(symbol, direction, price, openedAt) }
                refreshHistory()
                android.widget.Toast.makeText(context, "已记录开仓，30分钟后结算", android.widget.Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                android.widget.Toast.makeText(context, "开仓记录失败，请检查网络后重试", android.widget.Toast.LENGTH_LONG).show()
            } finally {
                delay(1500L)
                openingIds = openingIds - symbol
            }
        }
    }

    LaunchedEffect(Unit) { refreshHistory() }

    LaunchedEffect(running, btcEnabled, ethEnabled) {
        if (!running) return@LaunchedEffect
        connection = "正在读取 Binance 行情；后台分析由前台服务负责"
        while (isActive) {
            try {
                if (btcEnabled) {
                    val (p, c) = repository.ticker("BTCUSDT")
                    btcPrice = p
                    btcChange = c
                    btcSignal = withContext(Dispatchers.IO) { repository.latestSignal("BTCUSDT") }
                }
                if (ethEnabled) {
                    val (p, c) = repository.ticker("ETHUSDT")
                    ethPrice = p
                    ethChange = c
                    ethSignal = withContext(Dispatchers.IO) { repository.latestSignal("ETHUSDT") }
                }
                connection = "Binance 公共行情已连接"
                lastUpdate = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
                refreshHistory()
            } catch (e: Exception) {
                connection = "网络异常，正在尝试恢复：${e.message ?: "连接失败"}"
            }
            delay(30_000)
        }
    }

    MaterialTheme(colorScheme = darkColorScheme(primary = Cyan, background = Navy, surface = Panel, onBackground = Color.White, onSurface = Color.White)) {
        Scaffold(containerColor = Navy, bottomBar = {
            NavigationBar(containerColor = Panel) {
                listOf("实时雷达", "异动预警", "预测成绩", "设置").forEachIndexed { i, label ->
                    NavigationBarItem(selected = page == i, onClick = { page = i }, icon = { Text(listOf("◉", "⚠", "▤", "⚙")[i], fontSize = 18.sp) }, label = { Text(label, fontSize = 10.sp) })
                }
            }
        }) { padding ->
            LazyColumn(Modifier.fillMaxSize().padding(padding).padding(horizontal = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                item {
                    Spacer(Modifier.height(8.dp))
                    Text("雷总监控器", fontSize = 24.sp, fontWeight = FontWeight.Bold, color = Color.White)
                    Text("V3.0 · BTC / ETH · 30分钟行情辅助", color = Cyan, fontSize = 12.sp)
                    Text("$connection · 更新：$lastUpdate", color = if (connection.contains("已连接")) Green else Amber, fontSize = 11.sp)
                }
                when (page) {
                    0 -> {
                        item {
                            if (btcEnabled) CoinCard("BTC/USDT", btcPrice, btcChange, btcSignal, forecasts.firstOrNull { it.symbol == "BTCUSDT" }, clockNow, running, "BTCUSDT" in openingIds) { direction -> recordPosition("BTCUSDT", direction) }
                            if (ethEnabled) CoinCard("ETH/USDT", ethPrice, ethChange, ethSignal, forecasts.firstOrNull { it.symbol == "ETHUSDT" }, clockNow, running, "ETHUSDT" in openingIds) { direction -> recordPosition("ETHUSDT", direction) }
                            Button(onClick = {
                                if (!running && Build.VERSION.SDK_INT >= 33 &&
                                    context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                                ) {
                                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                } else {
                                    running = !running
                                }
                            }, modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = if (running) Red else Green)) {
                                Text(if (running) "停止监控" else "开始监控")
                            }
                            Text("评分为规则信号，不代表上涨概率；数据不足时保持观望。", color = Amber, fontSize = 11.sp)
                        }
                        item { Text("最近预测", color = Color.White, fontWeight = FontWeight.Bold) }
                        items(forecasts.take(10), key = { it.id }) { f ->
                            ForecastCard(f)
                        }
                        item { Text("我的实际开仓记录（独立30分钟结算）", color = Color.White, fontWeight = FontWeight.Bold) }
                        items(actualPositions.take(10), key = { "position-" + it.id }) { position -> ActualPositionCard(position, clockNow) }
                    }
                    1 -> {
                        item {
                            Text("异动预警中心", color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.Bold)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                listOf("全部", "BTC", "ETH").forEach { filter ->
                                    FilterChip(selected = alertFilter == filter, onClick = { alertFilter = filter }, label = { Text(filter) })
                                }
                            }
                        }
                        val visibleAlerts = alerts.filter { alertFilter == "全部" || it.symbol.startsWith(alertFilter) }
                        if (visibleAlerts.isEmpty()) item { Text("暂无符合条件的本地预警记录", color = Color.LightGray) }
                        items(visibleAlerts, key = { "${it.symbol}-${it.type}-${it.at}" }) { a -> AlertCard(a) }
                    }
                    2 -> {
                        item { Text("今日总体预测成绩", color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.Bold) }
                        item { StatsCard(allStats) }
                        item { Text("今日实际开仓成绩", color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.Bold) }
                        item { StatsCard(openedStats) }
                        item { Text("BTC 总体预测准确率", color = Color.White, fontWeight = FontWeight.Bold) }
                        item { StatsCard(btcStats) }
                        item { Text("ETH 总体预测准确率", color = Color.White, fontWeight = FontWeight.Bold) }
                        item { StatsCard(ethStats) }
                        item { Text("BTC 实际开仓准确率", color = Color.White, fontWeight = FontWeight.Bold) }
                        item { StatsCard(btcOpenedStats) }
                        item { Text("ETH 实际开仓准确率", color = Color.White, fontWeight = FontWeight.Bold) }
                        item { StatsCard(ethOpenedStats) }
                        item { Text("历史累计总体成绩", color = Color.White, fontWeight = FontWeight.Bold) }
                        item { StatsCard(lifetimeStats) }
                        item { Text("历史累计实际开仓成绩", color = Color.White, fontWeight = FontWeight.Bold) }
                        item { StatsCard(lifetimeOpenedStats) }
                    }
                    else -> {
                        item { Text("监控设置", color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.Bold) }
                        item { SettingSwitch("BTC 监控", btcEnabled) { btcEnabled = it } }
                        item { SettingSwitch("ETH 监控", ethEnabled) { ethEnabled = it } }
                        item { SettingSwitch("监控运行", running) { running = it } }
                        item { Text("数据源：Binance 公共行情，不需要 API Key。价格轮询约30秒；成交通过 WebSocket。", color = Color.LightGray) }
                        item { Text("BTC/ETH开关保存在本机。后台服务使用 Android 前台通知运行。请允许通知，并按手机系统说明调整电池优化；系统仍可能限制后台运行。", color = Amber) }
                        item { Text("当前版本尚未提供声音报警、音量调节和系统 VPN 状态读取。", color = Amber) }
                    }
                }
                item { Spacer(Modifier.height(12.dp)) }
            }
        }
    }
}

@Composable
private fun CoinCard(name: String, price: Double, change: Double, signal: Signal?, forecast: Forecast?, now: Long, running: Boolean, opening: Boolean, onOpen: (Direction) -> Unit) {
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(15.dp)) {
        Column(Modifier.padding(14.dp)) {
            Text(name, color = Cyan, fontWeight = FontWeight.Bold)
            Text(if (price > 0) "%,.4f USDT".format(price) else "--", color = Color.White, fontSize = 25.sp, fontWeight = FontWeight.Bold)
            Text("24小时涨跌：${if (price > 0) "%.2f%%".format(change) else "--"}", color = if (change >= 0) Green else Red)
            Text("综合判断：${signal?.direction?.label() ?: "观望"}    信号评分：${signal?.score ?: 0}", color = signal?.direction?.color() ?: Amber)
            Text("最近30分钟主动买入：${signal?.let { "%.1f%%".format(it.buyRatio * 100) } ?: "--"}    主动卖出：${signal?.let { "%.1f%%".format((1.0 - it.buyRatio) * 100) } ?: "--"}", color = Color.LightGray)
            Text("10小时高点：${signal?.high10h?.let { "%,.4f".format(it) } ?: "--"}    10小时低点：${signal?.low10h?.let { "%,.4f".format(it) } ?: "--"}", color = Color.LightGray)
            Text("成交量 / 前19分钟均量：${signal?.volumeRatio?.let { "%.2f倍".format(it) } ?: "--"}", color = if ((signal?.volumeRatio ?: 0.0) >= 3.0) Amber else Color.LightGray)
            Text("RSI：${signal?.rsi?.let { "%.1f".format(it) } ?: "--"}    MACD柱：${signal?.macdHistogram?.let { "%.5f".format(it) } ?: "--"}", color = Color.LightGray)
            Text("判断依据：${signal?.reason ?: "等待足够数据"}", color = Color.LightGray, fontSize = 11.sp)
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { onOpen(Direction.BULLISH) }, enabled = running && !opening, modifier = Modifier.weight(1f), colors = ButtonDefaults.buttonColors(containerColor = Green, contentColor = Navy)) { Text(if (opening) "记录中" else "开仓看涨") }
                Button(onClick = { onOpen(Direction.BEARISH) }, enabled = running && !opening, modifier = Modifier.weight(1f), colors = ButtonDefaults.buttonColors(containerColor = Red, contentColor = Navy)) { Text(if (opening) "记录中" else "开仓看跌") }
            }
            Text(if (running) "仅记录，不自动下单" else "开始监控后可记录开仓", color = Color.LightGray, fontSize = 11.sp)
            Text("最近预测：${forecast?.direction?.label() ?: "暂无有效预测"}", color = Amber)
            if (forecast != null && forecast.result == ForecastResult.PENDING) {
                val remain = ((forecast.expiresAt - now).coerceAtLeast(0) / 1000)
                Text("验证倒计时：%02d:%02d".format(remain / 60, remain % 60), color = Cyan)
                Text("参考价：${forecast.referencePrice}", color = Color.LightGray, fontSize = 11.sp)
            }
        }
    }
}

@Composable
private fun ForecastCard(f: Forecast) {
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Panel)) {
        Column(Modifier.padding(12.dp)) {
            Text("${f.symbol} · ${f.direction.label()} · ${f.result.label()}", color = f.direction.color(), fontWeight = FontWeight.Bold)
            Text("参考价：${f.referencePrice} · 评分：${f.score}", color = Color.LightGray, fontSize = 12.sp)
            Text("生成：${timeText(f.createdAt)} · 到期：${timeText(f.expiresAt)}", color = Color.LightGray, fontSize = 11.sp)
            Text("实际开仓另行记录", color = Amber, fontSize = 12.sp)
            if (f.result != ForecastResult.PENDING) Text("验证价格：${f.verifiedPrice ?: "--"}", color = Color.LightGray, fontSize = 11.sp)
        }
    }
}


@Composable
private fun ActualPositionCard(position: ActualPosition, now: Long) {
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Panel)) {
        Column(Modifier.padding(12.dp)) {
            Text(position.symbol + " · 实际开仓 · " + position.direction.label(), color = position.direction.color(), fontWeight = FontWeight.Bold)
            Text("开仓价：" + position.entryPrice, color = Color.LightGray, fontSize = 12.sp)
            Text("开仓：" + timeText(position.openedAt) + " · 计划结算：" + timeText(position.expiresAt), color = Color.LightGray, fontSize = 11.sp)
            if (position.result == ForecastResult.PENDING) {
                val remain = ((position.expiresAt - now).coerceAtLeast(0) / 1000)
                Text("实际开仓倒计时：%02d:%02d".format(remain / 60, remain % 60), color = Cyan)
                Text("待到期后用 Binance 成交价自动结算", color = Amber, fontSize = 11.sp)
            } else {
                Text("结算：" + position.result.label() + " · 结算价：" + (position.exitPrice ?: "--"), color = if(position.result == ForecastResult.CORRECT) Green else Amber)
            }
        }
    }
}

@Composable
private fun AlertCard(a: Anomaly) {
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Panel)) {
        Column(Modifier.padding(12.dp)) {
            Text("${a.symbol} · ${a.type} · 风险${a.risk}", color = if (a.risk == "高") Red else Amber, fontWeight = FontWeight.Bold)
            Text("触发价格：${a.price}", color = Color.White)
            Text(a.reason, color = Color.LightGray, fontSize = 12.sp)
            Text(timeText(a.at), color = Color.LightGray, fontSize = 10.sp)
        }
    }
}

@Composable
private fun StatsCard(s: AccuracyStats) {
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Panel)) {
        Column(Modifier.padding(14.dp)) {
            Text("已验证：${s.completed}    正确：${s.correct}    错误：${s.wrong}    待验证：${s.pending}", color = Color.White)
            Text("准确率：${formatRate(s.accuracy)}", color = Cyan, fontSize = 22.sp, fontWeight = FontWeight.Bold)
            Text("待验证与波动不足的预测不计入准确率分母", color = Color.LightGray, fontSize = 11.sp)
        }
    }
}

@Composable
private fun SettingSwitch(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = Color.White)
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

private fun Direction.label() = when (this) { Direction.BULLISH -> "看涨"; Direction.BEARISH -> "看跌"; Direction.NEUTRAL -> "观望" }
private fun Direction.color() = when (this) { Direction.BULLISH -> Green; Direction.BEARISH -> Red; Direction.NEUTRAL -> Amber }
private fun ForecastResult.label() = when (this) { ForecastResult.PENDING -> "待验证"; ForecastResult.CORRECT -> "正确"; ForecastResult.WRONG -> "错误"; ForecastResult.FLAT -> "波动不足" }
private fun formatRate(value: Double?) = value?.let { "%.1f%%".format(it) } ?: "暂无数据"
private fun timeText(time: Long) = SimpleDateFormat("MM-dd HH:mm:ss", Locale.getDefault()).format(Date(time))
