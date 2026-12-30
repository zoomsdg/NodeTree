package com.example.nodechain.overlay

import android.app.*
import android.app.usage.UsageStatsManager
import android.app.usage.UsageEvents
import android.content.*
import android.graphics.Color
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.content.res.Configuration
import android.text.TextUtils
import android.net.Uri
import kotlinx.coroutines.flow.MutableStateFlow
import android.os.*
import android.provider.Settings
import android.view.*
import android.util.Log
import android.widget.TextView
import android.widget.LinearLayout
import com.example.nodechain.data.ChainStore
import kotlin.math.roundToInt

class OverlayMonitorService : Service() {
    private val channelId = "overlay_monitor"
    private var targets = emptySet<String>()
    private var ids = emptyList<String>()
    private var saver = false
    private var chainSnapshot: List<com.example.nodechain.data.NodeChain>? = null
    private var entries = emptyList<Pair<String, String>>()
    private var stableSince = 0L
    private var verifyAt = 0L
    private val handler = Handler(Looper.getMainLooper())
    private var shownEntries = emptyList<Pair<String, String>>()
    private var bubble: View? = null
    private val overlayContext by lazy {
        val display = getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
        createWindowContext(requireNotNull(display), WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null)
    }
    private val windows by lazy { overlayContext.getSystemService(WindowManager::class.java) }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // 下次检查前台应用时，按新屏幕可用区域恢复相对位置。
        removeBubble()
    }
    private val screen = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            handler.removeCallbacks(check)
            lastQuery = 0L
            underlyingApp = null
            verifyAt = 0L
            if (intent.action == Intent.ACTION_SCREEN_OFF) removeBubble()
            else handler.post(check)
        }
    }

    override fun onCreate() {
        super.onCreate()
        instance = this
        registerReceiver(screen, IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
        })
    }

    private fun reload() {
        targets = OverlayPrefs.targets(this)
        ids = OverlayPrefs.chainIds(this)
        saver = OverlayPrefs.saver(this)
        chainSnapshot = null
        verifyAt = 0L
        handler.removeCallbacks(check)
        handler.post(check)
    }

    companion object {
        private var instance: OverlayMonitorService? = null
        fun refresh() { instance?.reload() }

        // 非公开、可被系统忽略的启动提示。荣耀的模式编号依赖固件。
        private const val WINDOW_MODE = "android.activity.windowingMode"
        private const val FREEFORM = 5
        private const val HONOR_FREEFORM = 102
        val running = MutableStateFlow(false)
        val failure = MutableStateFlow<String?>(null)
        val history = MutableStateFlow("")

        internal fun record(context: Context, event: String) {
            val prefs = context.getSharedPreferences("overlay", MODE_PRIVATE)
            val time = java.text.SimpleDateFormat("MM-dd HH:mm:ss", java.util.Locale.ROOT)
                .format(java.util.Date())
            val lines = "$time  $event\n" + prefs.getString("monitorHistory", "").orEmpty()
            history.value = lines.lineSequence().take(8).joinToString("\n").trimEnd()
            prefs.edit().putString("monitorHistory", history.value).apply()
        }

        fun usageAllowed(context: Context) =
            context.getSystemService(AppOpsManager::class.java).checkOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName
            ) == AppOpsManager.MODE_ALLOWED

        fun restoreIfEnabled(context: Context) {
            when {
                !OverlayPrefs.enabled(context) -> record(context, "恢复检查 · 已主动停用，跳过")
                !MonitorSchedule.active() -> record(context, "等待监测时段")
                !Settings.canDrawOverlays(context) -> record(context, "恢复检查 · 缺少悬浮窗权限")
                !usageAllowed(context) -> record(context, "恢复检查 · 缺少使用情况访问权限")
                running.value -> record(context, "恢复检查 · 服务已运行")
                else -> {
                    record(context, "恢复检查 · 请求启动服务")
                    ensureStarted(context)
                }
            }
        }

        fun ensureStarted(context: Context, notifyOnFailure: Boolean = true) {
            if (!OverlayPrefs.enabled(context) || !MonitorSchedule.active() || running.value ||
                !Settings.canDrawOverlays(context) || !usageAllowed(context)) return
            failure.value = null
            try {
                context.startForegroundService(Intent(context, OverlayMonitorService::class.java))
            } catch (e: RuntimeException) {
                failure.value = "启动失败，请检查后台运行限制并重试"
                record(context, "启动失败 · ${e.javaClass.simpleName}")
                Log.e("NodeChainOverlay", "Start failed", e)
                if (notifyOnFailure) MonitorRecovery.remind(context)
            }
        }
    }

    private val check = object : Runnable {
        private var retries = 0
        private var permissionMisses = 0
        override fun run() {
            val service = this@OverlayMonitorService
            if (!OverlayPrefs.enabled(service) || !MonitorSchedule.active()) {
                removeBubble()
                MonitorRecovery.sync(service)
                stopSelf()
                return
            }
            try {
                if (!getSystemService(PowerManager::class.java).isInteractive ||
                    getSystemService(KeyguardManager::class.java).isKeyguardLocked) {
                    removeBubble()
                    lastQuery = 0L
                    verifyAt = 0L
                    return
                }
                val now = SystemClock.elapsedRealtime()
                if (now >= verifyAt && (!Settings.canDrawOverlays(service) || !usageAllowed(service))) {
                    if (++permissionMisses >= 4) {
                        record(service, "权限持续不可用，停止监测")
                        MonitorRecovery.remind(service, true)
                        stopSelf()
                        return
                    }
                    removeBubble()
                    if (permissionMisses == 1) record(service, "权限暂不可用，等待复查")
                    handler.postDelayed(this, 10_000L)
                    return
                }
                if (now >= verifyAt) verifyAt = now + 60_000L
                val restored = permissionMisses > 0
                permissionMisses = 0
                val previous = underlyingApp
                val reset = lastQuery == 0L
                val targetActive = update()
                if (reset || previous != underlyingApp) stableSince = now
                if (retries > 0 || restored) record(service, "监测已恢复")
                retries = 0
                failure.value = null
                val interval = MonitorSchedule.pollMs(targetActive, now - stableSince, saver)
                val remaining = MonitorSchedule.next().toInstant().toEpochMilli() - System.currentTimeMillis()
                handler.postDelayed(this, minOf(interval, remaining.coerceAtLeast(1L)))
            } catch (e: RuntimeException) {
                verifyAt = 0L
                if (retries++ == 0) {
                    record(service, "监测异常 · ${e.javaClass.simpleName}，自动重试")
                    Log.e("NodeChainOverlay", "Monitor failed", e)
                }
                removeBubble()
                failure.value = "监测暂时中断，正在自动重试"
                handler.postDelayed(this, 10_000L * retries.coerceAtMost(6))
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!OverlayPrefs.enabled(this) || !MonitorSchedule.active()) {
            MonitorRecovery.sync(this)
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
            record(this, "前台服务启动失败 · ${e.javaClass.simpleName}")
            Log.e("NodeChainOverlay", "Foreground failed", e)
            MonitorRecovery.remind(this)
            stopSelf()
            return START_NOT_STICKY
        }
        running.value = true
        MonitorRecovery.onServiceStarted(this)
        record(this, if (intent == null) "系统重建监测服务" else "应用启动监测服务")
        failure.value = null
        reload()
        return START_STICKY
    }

    override fun onDestroy() {
        instance = null
        unregisterReceiver(screen)
        record(this, when {
            !OverlayPrefs.enabled(this) -> "已主动停用"
            !MonitorSchedule.active() -> "监测时段结束"
            else -> "服务销毁，开关仍开启"
        })
        running.value = false
        handler.removeCallbacks(check)
        removeBubble()
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?) = null

    private var underlyingApp: String? = null
    private var lastQuery = 0L

    private fun update(): Boolean {
        val usage = getSystemService(USAGE_STATS_SERVICE) as UsageStatsManager
        val end = System.currentTimeMillis()
        // 自由窗口关闭时，下层应用可能一直处于 resumed 状态，不会再发一次事件。
        val since = if (lastQuery in 1..end) lastQuery - 1000 else end - 30_000
        val events = usage.queryEvents(since, end)
        lastQuery = end
        val event = UsageEvents.Event()
        while (events.hasNextEvent()) {
            events.getNextEvent(event)
            if (event.packageName == packageName &&
                (event.className == OverlayRunActivity::class.java.name ||
                    event.className == RestoreMonitorActivity::class.java.name)) continue
            if (event.eventType == UsageEvents.Event.ACTIVITY_RESUMED) {
                underlyingApp = event.packageName
            }
        }
        if (underlyingApp == null) underlyingApp = usage.queryUsageStats(
            UsageStatsManager.INTERVAL_DAILY, end - 60_000, end
        ).maxByOrNull { it.lastTimeUsed }?.packageName
        val targetActive = underlyingApp in targets
        if (!OverlayRunActivity.visible && targetActive) showBubble() else removeBubble()
        return targetActive
    }
    private fun showBubble() {
        val snapshot = ChainStore.chains.value
        if (chainSnapshot !== snapshot) {
            entries = ids.mapNotNull { id ->
                snapshot.firstOrNull { it.id == id }?.let { id to it.title.ifBlank { "未命名节点链" } }
            }
            chainSnapshot = snapshot
        }
        if (bubble != null && entries == shownEntries) return
        removeBubble()
        if (entries.isEmpty()) return
        val metrics = windows.currentWindowMetrics
        val types = WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()
        val insets = metrics.windowInsets.getInsetsIgnoringVisibility(types)
        val width = metrics.bounds.width() - insets.left - insets.right
        val height = metrics.bounds.height() - insets.top - insets.bottom
        if (width <= 0 || height <= 0) return
        val dp = resources.displayMetrics.density
        val view = LinearLayout(overlayContext)
        val gap = (4 * dp).roundToInt()
        entries.forEachIndexed { index, (id, title) ->
            val button = TextView(overlayContext).apply {
                text = "⛓ $title"
                setTextColor(Color.WHITE)
                setBackgroundColor(if (index == 0) 0xff6750a4.toInt() else 0xff00695c.toInt())
                setPadding((10 * dp).roundToInt(), 0, (10 * dp).roundToInt(), 0)
                gravity = Gravity.CENTER
                minimumHeight = (48 * dp).roundToInt()
                maxWidth = if (entries.size == 1) (width * 0.7f).roundToInt() else (width - gap) / 2
                setSingleLine()
                ellipsize = TextUtils.TruncateAt.END
                setOnClickListener {
                    val service = this@OverlayMonitorService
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
            view.addView(button, LinearLayout.LayoutParams(-2, -2).apply {
                if (index > 0) marginStart = gap
            })
        }
        view.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.AT_MOST),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.AT_MOST))
        val maxX = width - view.measuredWidth
        val maxY = height - view.measuredHeight
        val prefs = getSharedPreferences("overlay", MODE_PRIVATE)
        val lp = WindowManager.LayoutParams(
            view.measuredWidth, view.measuredHeight, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.LEFT
            setFitInsetsTypes(types)
            setFitInsetsIgnoringVisibility(true)
            x = (prefs.getFloat("positionX", 1f) * maxX).roundToInt()
            y = (prefs.getFloat("positionY", 0.08f) * maxY).roundToInt()
        }
        val slop = ViewConfiguration.get(view.context).scaledTouchSlop
        var downX = 0f
        var downY = 0f
        var startX = 0
        var startY = 0
        var dragging = false
        val drag = View.OnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.rawX
                    downY = event.rawY
                    startX = lp.x
                    startY = lp.y
                    dragging = false
                }
                MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP -> {
                    val dx = event.rawX - downX
                    val dy = event.rawY - downY
                    if (dx * dx + dy * dy > slop * slop) dragging = true
                    if (dragging) {
                        lp.x = (startX + dx).roundToInt().coerceIn(0, maxX)
                        lp.y = (startY + dy).roundToInt().coerceIn(0, maxY)
                        windows.updateViewLayout(view, lp)
                        if (event.actionMasked == MotionEvent.ACTION_UP) {
                            prefs.edit().apply {
                                if (maxX > 0) putFloat("positionX", lp.x.toFloat() / maxX)
                                if (maxY > 0) putFloat("positionY", lp.y.toFloat() / maxY)
                            }.apply()
                        }
                    } else if (event.actionMasked == MotionEvent.ACTION_UP) {
                        v.performClick()
                    }
                }
                MotionEvent.ACTION_CANCEL -> {
                    lp.x = startX
                    lp.y = startY
                    if (v.isAttachedToWindow) windows.updateViewLayout(view, lp)
                }
            }
            true
        }
        for (i in 0 until view.childCount) view.getChildAt(i).setOnTouchListener(drag)
        windows.addView(view, lp)
        shownEntries = entries
        bubble = view
    }

    private fun removeBubble() {
        bubble?.let { runCatching { windows.removeView(it) } }
        bubble = null
    }
}
