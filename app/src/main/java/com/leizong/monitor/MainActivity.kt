package com.leizong.monitor

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

private val Navy = Color(0xFF071426)
private val Panel = Color(0xFF10243B)
private val Cyan = Color(0xFF48C7E8)
private val Green = Color(0xFF28D17C)
private val Red = Color(0xFFFF5B66)
private val Amber = Color(0xFFFFC857)
private val client = OkHttpClient.Builder().callTimeout(8, TimeUnit.SECONDS).build()

data class CoinState(val symbol: String, val price: String = "--", val change: String = "--", val status: String = "等待行情", val error: String? = null)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { RadarApp() }
    }
}

@Composable
private fun RadarApp() {
    var page by remember { mutableIntStateOf(0) }
    var running by remember { mutableStateOf(true) }
    var btc by remember { mutableStateOf(CoinState("BTCUSDT")) }
    var eth by remember { mutableStateOf(CoinState("ETHUSDT")) }
    var connection by remember { mutableStateOf("正在连接 Binance…") }
    val alerts = remember { mutableStateListOf<String>() }

    LaunchedEffect(running) {
        if (!running) return@LaunchedEffect
        while (isActive) {
            try {
                suspend fun ticker(symbol: String): CoinState {
                    val request = Request.Builder().url("https://api.binance.com/api/v3/ticker/24hr?symbol=$symbol").build()
                    val response = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { client.newCall(request).execute() }
                    response.use {
                        if (!it.isSuccessful) error("HTTP ${it.code}")
                        val j = JSONObject(it.body?.string() ?: error("空数据"))
                        return CoinState(symbol, j.getString("lastPrice"), j.getString("priceChangePercent") + "%", "行情已更新")
                    }
                }
                btc = ticker("BTCUSDT")
                eth = ticker("ETHUSDT")
                connection = "Binance REST 已连接 · 自动刷新约 5 秒"
            } catch (e: Exception) {
                connection = "连接异常：${e.message ?: "网络不可用"}"
                btc = btc.copy(status = "等待重连")
                eth = eth.copy(status = "等待重连")
            }
            delay(5_000)
        }
    }

    MaterialTheme(colorScheme = darkColorScheme(
        primary = Cyan, background = Navy, surface = Panel,
        onBackground = Color.White, onSurface = Color.White
    )) {
        Scaffold(containerColor = Navy, bottomBar = {
            NavigationBar(containerColor = Panel) {
                listOf("实时雷达", "异动预警", "预测成绩", "设置").forEachIndexed { i, label ->
                    val icon = listOf(Icons.Default.Radar, Icons.Default.NotificationsActive, Icons.Default.Assessment, Icons.Default.Settings)[i]
                    NavigationBarItem(selected = page == i, onClick = { page = i }, icon = { Icon(icon, null) }, label = { Text(label, fontSize = 10.sp) })
                }
            }
        }) { padding ->
            Column(Modifier.fillMaxSize().padding(padding).padding(16.dp)) {
                Text("雷总监控器", fontSize = 24.sp, fontWeight = FontWeight.Bold, color = Color.White)
                Text("V3.0 · BTC / ETH 30分钟行情辅助", color = Cyan, fontSize = 12.sp)
                Spacer(Modifier.height(12.dp))
                when (page) {
                    0 -> {
                        Text(connection, color = if (connection.startsWith("Binance")) Green else Amber, fontSize = 12.sp)
                        Spacer(Modifier.height(10.dp))
                        CoinCard(btc)
                        CoinCard(eth)
                        Text("综合方向引擎：开发中。数据不足时保持观望。", color = Amber, fontSize = 12.sp)
                        Spacer(Modifier.height(8.dp))
                        Button(onClick = { running = !running }, colors = ButtonDefaults.buttonColors(containerColor = if (running) Red else Green)) {
                            Text(if (running) "停止行情刷新" else "开始行情刷新")
                        }
                    }
                    1 -> {
                        Text("异动预警中心", color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.Bold)
                        Text("当前版本尚未启用真实异动规则。", color = Amber)
                        if (alerts.isEmpty()) Text("暂无已确认预警", color = Color.LightGray)
                    }
                    2 -> {
                        Text("预测成绩", color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.Bold)
                        Text("预测引擎尚未启用，当前没有可统计的真实预测记录。", color = Amber)
                        Text("总体预测准确率：暂无数据", color = Color.White)
                        Text("实际开仓准确率：暂无数据", color = Color.White)
                    }
                    else -> {
                        Text("设置", color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.Bold)
                        Text("行情刷新：${if (running) "运行中" else "已停止"}", color = Color.White)
                        Text("数据源：Binance 公共行情，无需 API Key", color = Color.LightGray)
                        Text("后台前台服务、声音、历史缓存与 VPN 状态检测将在后续开发阶段接入。", color = Amber)
                    }
                }
            }
        }
    }
}

@Composable
private fun CoinCard(coin: CoinState) {
    Card(Modifier.fillMaxWidth().padding(bottom = 12.dp), colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                Text(coin.symbol, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 17.sp)
                Text(coin.status, color = if (coin.status == "行情已更新") Green else Amber, fontSize = 11.sp)
            }
            Spacer(Modifier.height(8.dp))
            Text(if (coin.price == "--") "--" else "${coin.price} USDT", color = Color.White, fontSize = 25.sp, fontWeight = FontWeight.Bold)
            Text("24小时涨跌：${coin.change}", color = if (coin.change.startsWith("-")) Red else Green)
            Spacer(Modifier.height(8.dp))
            Text("30分钟方向：观望（预测引擎开发中）", color = Amber, fontSize = 13.sp)
        }
    }
}
