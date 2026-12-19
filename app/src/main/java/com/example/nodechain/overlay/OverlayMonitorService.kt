package com.example.nodechain.overlay

import android.app.*
import android.app.usage.UsageStatsManager
import android.content.*
import android.graphics.Color
import android.graphics.PixelFormat
import android.net.Uri
import android.os.*
import android.provider.Settings
import android.view.*
import android.util.Log
import android.widget.TextView
import com.example.nodechain.MainActivity
import com.example.nodechain.data.ChainStore

class OverlayMonitorService : Service() {
    private val channelId = "overlay_monitor"
    private val handler = Handler(Looper.getMainLooper())
    private var bubble: View? = null
    private val check = object : Runnable { override fun run() { update(); handler.postDelayed(this, 1000) } }
    override fun onCreate() {
        super.onCreate()
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel(channelId, "节点链悬浮入口", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
        startForeground(1001, Notification.Builder(this, channelId).setContentTitle("节点链悬浮入口").setContentText("正在监测目标应用").setSmallIcon(com.example.nodechain.R.mipmap.ic_launcher).build())
        handler.post(check)
    }
    override fun onDestroy() { handler.removeCallbacks(check); removeBubble(); super.onDestroy() }
    override fun onBind(intent: Intent?) = null
    private fun update() {
        if (!OverlayPrefs.enabled(this)) { removeBubble(); return }
        if (!Settings.canDrawOverlays(this)) return
        val targets = OverlayPrefs.targets(this)
        val usage = getSystemService(USAGE_STATS_SERVICE) as UsageStatsManager
        val end = System.currentTimeMillis()
        val events = usage.queryEvents(end - 30_000, end)
        val event = android.app.usage.UsageEvents.Event()
        var current: String? = null
        while (events.hasNextEvent()) {
            events.getNextEvent(event)
            if (event.eventType == android.app.usage.UsageEvents.Event.MOVE_TO_FOREGROUND || event.eventType == android.app.usage.UsageEvents.Event.ACTIVITY_RESUMED) current = event.packageName
        }
        if (current == null) current = usage.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, end - 60_000, end).maxByOrNull { it.lastTimeUsed }?.packageName
        if (current != null && current in targets) showBubble() else removeBubble()
        Log.d("NodeChainOverlay", "current=$current targets=$targets bubble=${bubble != null}")
    }
    private fun showBubble() { if (bubble != null) return
        val chain = OverlayPrefs.chainId(this)?.let { ChainStore.chain(it) }
        val view = TextView(this).apply { text = "⛓ ${chain?.title ?: "节点链"}"; setTextColor(Color.WHITE); setBackgroundColor(0xff6750a4.toInt()); setPadding(28, 18, 28, 18)
            setOnClickListener { startActivity(Intent(this@OverlayMonitorService, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("runChainId", OverlayPrefs.chainId(this@OverlayMonitorService))); removeBubble() } }
        val type = if (Build.VERSION.SDK_INT >= 26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY else WindowManager.LayoutParams.TYPE_PHONE
        val lp = WindowManager.LayoutParams(WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT, type, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT).apply { gravity = Gravity.TOP or Gravity.END; y = 180 }
        getSystemService(WINDOW_SERVICE).let { (it as WindowManager).addView(view, lp) }; bubble = view
    }
    private fun removeBubble() { bubble?.let { (getSystemService(WINDOW_SERVICE) as WindowManager).removeView(it) }; bubble = null }
}
