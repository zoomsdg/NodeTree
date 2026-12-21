package com.example.nodechain.overlay

import android.app.*
import android.app.usage.UsageStatsManager
import android.content.*
import android.graphics.Color
import android.graphics.PixelFormat
import android.net.Uri
import kotlinx.coroutines.flow.MutableStateFlow
import android.os.*
import android.provider.Settings
import android.view.*
import android.util.Log
import android.widget.TextView
import com.example.nodechain.data.ChainStore

class OverlayMonitorService : Service() {
    private val channelId = "overlay_monitor"
    private val handler = Handler(Looper.getMainLooper())
    private var bubble: View? = null
    companion object {
        // 非公开、可被系统忽略的启动提示。荣耀的模式编号依赖固件。
        private const val WINDOW_MODE = "android.activity.windowingMode"
        private const val FREEFORM = 5
        private const val HONOR_FREEFORM = 102
        val running = MutableStateFlow(false)
        val failure = MutableStateFlow<String?>(null)

        fun usageAllowed(context: Context) =
            context.getSystemService(AppOpsManager::class.java).checkOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName
            ) == AppOpsManager.MODE_ALLOWED

        fun ensureStarted(context: Context) {
            if (!OverlayPrefs.enabled(context) || running.value ||
                !Settings.canDrawOverlays(context) || !usageAllowed(context)) return
            failure.value = null
            try {
                context.startForegroundService(Intent(context, OverlayMonitorService::class.java))
            } catch (e: RuntimeException) {
                failure.value = "启动失败，请检查后台运行限制并重试"
                Log.e("NodeChainOverlay", "Start failed", e)
            }
        }
    }

    private val check = object : Runnable {
        override fun run() {
            if (!OverlayPrefs.enabled(this@OverlayMonitorService) ||
                !Settings.canDrawOverlays(this@OverlayMonitorService) ||
                !usageAllowed(this@OverlayMonitorService)) {
                stopSelf()
                return
            }
            try {
                update()
                handler.postDelayed(this, 1000)
            } catch (e: RuntimeException) {
                failure.value = "监测中断，请检查权限后重试"
                Log.e("NodeChainOverlay", "Monitor failed", e)
                stopSelf()
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!OverlayPrefs.enabled(this) || !Settings.canDrawOverlays(this) || !usageAllowed(this)) {
            stopSelf()
            return START_NOT_STICKY
        }
        val channel = NotificationChannel(channelId, "节点链悬浮入口", NotificationManager.IMPORTANCE_LOW)
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        val notification = Notification.Builder(this, channelId)
            .setContentTitle("节点链悬浮入口")
            .setContentText("正在监测目标应用")
            .setSmallIcon(com.example.nodechain.R.mipmap.ic_launcher)
            .setOngoing(true)
            .build()
        try {
            startForeground(1001, notification)
        } catch (e: RuntimeException) {
            failure.value = "系统拒绝运行前台服务，请检查后台运行限制"
            Log.e("NodeChainOverlay", "Foreground failed", e)
            stopSelf()
            return START_NOT_STICKY
        }
        running.value = true
        failure.value = null
        handler.removeCallbacks(check)
        handler.post(check)
        return START_STICKY
    }

    override fun onDestroy() {
        running.value = false
        handler.removeCallbacks(check)
        removeBubble()
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?) = null

    private fun update() {
        if (!getSystemService(PowerManager::class.java).isInteractive ||
            getSystemService(KeyguardManager::class.java).isKeyguardLocked) {
            removeBubble()
            return
        }
        val targets = OverlayPrefs.targets(this)
        val usage = getSystemService(USAGE_STATS_SERVICE) as UsageStatsManager
        val end = System.currentTimeMillis()
        val events = usage.queryEvents(end - 30_000, end)
        val event = android.app.usage.UsageEvents.Event()
        var current: String? = null
        while (events.hasNextEvent()) {
            events.getNextEvent(event)
            if (event.eventType == android.app.usage.UsageEvents.Event.ACTIVITY_RESUMED) current = event.packageName
        }
        if (current == null) current = usage.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, end - 60_000, end).maxByOrNull { it.lastTimeUsed }?.packageName
        if (current != null && current in targets) showBubble() else removeBubble()
    }
    private fun showBubble() { if (bubble != null) return
        val chain = OverlayPrefs.chainId(this)?.let { ChainStore.chain(it) }
        val view = TextView(this).apply { text = "⛓ ${chain?.title ?: "节点链"}"; setTextColor(Color.WHITE); setBackgroundColor(0xff6750a4.toInt()); setPadding(28, 18, 28, 18)
            setOnClickListener {
                val service = this@OverlayMonitorService
                val id = OverlayPrefs.chainId(service) ?: return@setOnClickListener
                val run = Intent(service, OverlayRunActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NEW_DOCUMENT)
                    data = Uri.fromParts("nodechain", id, null)
                    putExtra("chainId", id)
                }
                val honor = Build.BRAND.equals("HONOR", true) || Build.MANUFACTURER.equals("HONOR", true)
                val modes = if (honor) listOf(HONOR_FREEFORM, FREEFORM) else listOf(FREEFORM)
                for (mode in modes) {
                    val options = ActivityOptions.makeBasic().toBundle().apply {
                        putInt(WINDOW_MODE, mode)
                    }
                    try {
                        service.startActivity(run, options)
                        removeBubble()
                        return@setOnClickListener
                    } catch (e: RuntimeException) {
                        Log.w("NodeChainOverlay", "Window mode $mode rejected", e)
                    }
                }
                android.widget.Toast.makeText(service, "系统拒绝了小窗请求", android.widget.Toast.LENGTH_SHORT).show()
            }
        }
        val type = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        val lp = WindowManager.LayoutParams(WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT, type, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT).apply { gravity = Gravity.TOP or Gravity.END; y = 180 }
        getSystemService(WINDOW_SERVICE).let { (it as WindowManager).addView(view, lp) }; bubble = view
    }
    private fun removeBubble() { bubble?.let { (getSystemService(WINDOW_SERVICE) as WindowManager).removeView(it) }; bubble = null }
}
