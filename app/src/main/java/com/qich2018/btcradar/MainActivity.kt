package com.qich2018.btcradar
import android.app.Activity
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.graphics.Color
import android.graphics.Typeface
import android.view.Gravity
import android.widget.*
import org.json.JSONArray
import java.net.URL
import java.net.HttpURLConnection
import java.util.concurrent.Executors
import kotlin.math.abs

class MainActivity:Activity(){
 private val bg=Color.rgb(7,17,30); private val panel=Color.rgb(20,38,59); private val green=Color.rgb(0,213,151); private val amber=Color.rgb(255,184,76); private val pale=Color.rgb(222,235,246); private val muted=Color.rgb(151,172,193)
 private val symbols=listOf("BTCUSDT","ETHUSDT"); private val prices=mutableMapOf<String,Double>(); private val changes=mutableMapOf<String,Double>(); private val buys=mutableMapOf<String,Double>(); private val highs=mutableMapOf<String,Double>(); private val lows=mutableMapOf<String,Double>(); private val dirs=mutableMapOf<String,String>()
 private val starts=mutableMapOf<String,Long>(); private val isOpen=mutableMapOf<String,Boolean>(); private val prefs by lazy{getSharedPreferences("radar3",MODE_PRIVATE)}
 private val handler=Handler(Looper.getMainLooper()); private val pool=Executors.newSingleThreadExecutor(); private var running=true; private var page=0
 private lateinit var body:LinearLayout; private lateinit var status:TextView
 private val loop=object:Runnable{override fun run(){if(running){load();handler.postDelayed(this,15000)}}}
 override fun onCreate(savedInstanceState:Bundle?){super.onCreate(savedInstanceState);window.statusBarColor=bg;window.navigationBarColor=bg
 symbols.forEach{starts[it]=prefs.getLong("start_"+it,0);isOpen[it]=prefs.getBoolean("open_"+it,false)}
 val root=LinearLayout(this).apply{orientation=1;setPadding(16,12,16,8);setBackgroundColor(bg)}
 root.addView(label("BTC大行情雷达",27f,Color.WHITE,true));root.addView(label("V3.0  ·  BTC / ETH  ·  30分钟方向监控",14f,muted))
 status=label("正在连接 Binance…",14f,amber,true);root.addView(status)
 val actions=LinearLayout(this);actions.addView(btn("开始监控"){running=true;load();handler.removeCallbacks(loop);handler.postDelayed(loop,15000)},LinearLayout.LayoutParams(0,52,1f));actions.addView(btn("停止监控"){running=false;handler.removeCallbacks(loop);status.text="监控已停止"},LinearLayout.LayoutParams(0,52,1f));root.addView(actions)
 body=LinearLayout(this).apply{orientation=1};val scroll=ScrollView(this);scroll.addView(body);root.addView(scroll,LinearLayout.LayoutParams(-1,0,1f))
 val nav=LinearLayout(this);listOf("实时雷达","异动预警","预测成绩","设置").forEachIndexed{i,s->nav.addView(btn(s){page=i;render()},LinearLayout.LayoutParams(0,54,1f))};root.addView(nav);setContentView(root);render();load();handler.postDelayed(loop,15000)
 }
 private fun label(s:String,size:Float=14f,color:Int=pale,bold:Boolean=false)=TextView(this).apply{text=s;textSize=size;setTextColor(color);if(bold)setTypeface(null,Typeface.BOLD);setPadding(3,5,3,5)}
 private fun btn(s:String,act:()->Unit)=Button(this).apply{text=s;isAllCaps=false;setTextColor(Color.WHITE);setOnClickListener{act()}}
 private fun panel()=LinearLayout(this).apply{orientation=1;setPadding(16,14,16,14);setBackgroundColor(panel)}
 private fun add(p:LinearLayout,s:String,size:Float=14f,color:Int=pale,bold:Boolean=false){p.addView(label(s,size,color,bold))}
 private fun load(){pool.execute{try{symbols.forEach{sym->val c=URL("https://api.binance.com/api/v3/klines?symbol="+sym+"&interval=1m&limit=60").openConnection() as HttpURLConnection;c.connectTimeout=8000;c.readTimeout=8000
 val a=JSONArray(c.inputStream.bufferedReader().use{it.readText()});c.disconnect();var first=0.0;var last=0.0;var hi=0.0;var lo=Double.MAX_VALUE;var vol=0.0;var buy=0.0
 for(i in 0 until a.length()){val k=a.getJSONArray(i);val o=k.getString(1).toDouble();val h=k.getString(2).toDouble();val l=k.getString(3).toDouble();val cl=k.getString(4).toDouble();if(i==0)first=o;last=cl;hi=maxOf(hi,h);lo=minOf(lo,l);val q=k.getString(7).toDouble();vol+=q;if(cl>=o)buy+=q}
 prices[sym]=last;changes[sym]=if(first>0)(last/first-1)*100 else 0.0;buys[sym]=if(vol>0)buy/vol*100 else 50.0;highs[sym]=hi;lows[sym]=lo
 val score=((buys[sym]!!-50)/50)*0.55+(changes[sym]!!/1.5).coerceIn(-1.0,1.0)*0.45;val d=if(score>0.25)"看涨" else if(score< -0.25)"看跌" else "观望";dirs[sym]=d
 val old=starts[sym]?:0L;if(d!="观望"&&(old==0L||System.currentTimeMillis()-old>=1800000)){starts[sym]=System.currentTimeMillis();isOpen[sym]=false;prefs.edit().putLong("start_"+sym,starts[sym]!!).putBoolean("open_"+sym,false).putString("dir_"+sym,d).apply()}
 };handler.post{status.text="已连接 Binance · "+if(running)"监控中（15秒刷新）" else "已暂停";render()}}catch(e:Exception){handler.post{status.text="连接中断 · 自动重试中"}}}}
 private fun fmt(v:Double?)=if(v==null)"--" else String.format("%.2f",v)
 private fun render(){body.removeAllViews();if(page==0){symbols.forEach{sym->val p=panel();add(p,if(sym.startsWith("BTC"))"BTC / USDT" else "ETH / USDT",20f,Color.WHITE,true);add(p,fmt(prices[sym]),26f,Color.WHITE,true);val d=dirs[sym]?: "等待行情";add(p,"当前判断："+d,18f,if(d=="观望")amber else green,true);val b=buys[sym]?:50.0;add(p,"主动买入 "+fmt(b)+"% / 卖出 "+fmt(100-b)+"%");add(p,"近1小时高 "+fmt(highs[sym])+" / 低 "+fmt(lows[sym]));add(p,"近1小时涨跌 "+fmt(changes[sym])+"%")
 val st=starts[sym]?:0L;val rem=((1800000-(System.currentTimeMillis()-st)).coerceAtLeast(0))/1000;val direction=prefs.getString("dir_"+sym,"观望")?:"观望";add(p,"最近预测："+direction+"   倒计时 "+String.format("%02d:%02d",rem/60,rem%60),18f,amber,true)
 val row=LinearLayout(this);row.addView(btn("开仓"){isOpen[sym]=true;prefs.edit().putBoolean("open_"+sym,true).apply();render()},LinearLayout.LayoutParams(0,48,1f));row.addView(btn("未开仓"){isOpen[sym]=false;prefs.edit().putBoolean("open_"+sym,false).apply();render()},LinearLayout.LayoutParams(0,48,1f));p.addView(row);body.addView(p,LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=12})}}
 else if(page==1){add(body,"异动预警 · 最近监控",22f,Color.WHITE,true);symbols.forEach{sym->val b=buys[sym]?:50.0;val ch=changes[sym]?:0.0;add(body,sym,18f,amber,true);add(body,"价格变化 "+fmt(ch)+"% · 主动买入 "+fmt(b)+"%");add(body,when{abs(ch)>=1.0->"急涨急跌预警";b>=70->"买方力量增强";b<=30->"卖方力量增强";else->"暂无显著异动"},16f,amber,true)};add(body,"当前使用近60根1分钟K线；假突破与10小时突破识别仍需后续完善。",12f,muted)}
 else if(page==2){add(body,"预测成绩",23f,Color.WHITE,true);add(body,"今日预测次数："+symbols.count{(starts[it]?:0)>0},18f,green,true);add(body,"方向预测准确率：待30分钟结果验证");add(body,"实际开仓准确率：待已完成交易验证");add(body,"本次首版尚未完成自动结算与准确率统计，不能把未验证预测计为成功。",13f,amber)}
 else{add(body,"设置",23f,Color.WHITE,true);listOf("智能动态刷新：当前每15秒","监控标的：BTC / ETH","数据来源：Binance 公共行情","断线后自动重试：开启","预测起点本地保存：开启","后台锁屏监控：尚未实现","完整12小时行情缓存：尚未实现","自动交易：关闭").forEach{add(body,it)};add(body,"注意：当前预测为实验信号，不构成交易建议。",13f,amber)}
 }
 override fun onDestroy(){handler.removeCallbacksAndMessages(null);pool.shutdownNow();super.onDestroy()}
}
