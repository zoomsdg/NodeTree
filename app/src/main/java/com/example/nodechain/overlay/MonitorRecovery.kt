package com.example.nodechain.overlay

import android.app.*
import android.app.job.*
import android.content.*
import android.provider.Settings
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.Toast
import com.example.nodechain.MainActivity
import com.example.nodechain.R
import com.example.nodechain.data.ChainStore
import kotlinx.coroutines.*

object MonitorRecovery {
    private const val JOB = 3100
    private const val INTERVAL_MS = 60 * 60_000L
    private const val ALERT = 3101
    private const val CHANNEL = "monitor_recovery"

    fun sync(context: Context) {
        val scheduler = context.getSystemService(JobScheduler::class.java)
        if (!OverlayPrefs.enabled(context)) {
            scheduler.cancel(JOB)
            dismiss(context)
            context.stopService(Intent(context, OverlayMonitorService::class.java))
        } else if (scheduler.getPendingJob(JOB)?.intervalMillis != INTERVAL_MS) {
            val job = JobInfo.Builder(JOB, ComponentName(context, MonitorJob::class.java))
                .setPeriodic(INTERVAL_MS).setPersisted(true).build()
            if (scheduler.schedule(job) != JobScheduler.RESULT_SUCCESS) {
                OverlayMonitorService.record(context, "系统未接受定时自检任务")
            }
        }
    }

    fun check(context: Context, source: String) {
        if (!OverlayPrefs.enabled(context) || OverlayMonitorService.running.value) return
        OverlayMonitorService.record(context, source)
        if (!Settings.canDrawOverlays(context) || !OverlayMonitorService.usageAllowed(context)) {
            remind(context, true)
        } else {
            OverlayMonitorService.ensureStarted(context)
        }
    }

    fun dismiss(context: Context) = context.getSystemService(NotificationManager::class.java).cancel(ALERT)

    fun remind(context: Context, permissions: Boolean = false) {
        val manager = context.getSystemService(NotificationManager::class.java)
        if (!OverlayPrefs.enabled(context) || !manager.areNotificationsEnabled()) return
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "监测恢复提醒", NotificationManager.IMPORTANCE_DEFAULT))
        val target = if (permissions) MainActivity::class.java else RestoreMonitorActivity::class.java
        val action = PendingIntent.getActivity(context, ALERT, Intent(context, target)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE)
        val notification = Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_monitor).setContentTitle("节点链监测已中断")
            .setContentText(if (permissions) "请打开悬浮入口设置检查权限" else "点此恢复监测")
            .setContentIntent(action).setAutoCancel(true).setOnlyAlertOnce(true).build()
        manager.notify(ALERT, notification)
    }
}

class MonitorJob : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        MonitorRecovery.check(this, "定时自检发现服务未运行")
        return false
    }
    override fun onStopJob(params: JobParameters) = false
}

class MonitorBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        MonitorRecovery.sync(context)
        MonitorRecovery.check(context, if (intent.action == Intent.ACTION_BOOT_COMPLETED) "开机检查" else "更新后检查")
    }
}

class MonitorTile : TileService() {
    private var observer: Job? = null

    override fun onStartListening() {
        super.onStartListening()
        observer?.cancel()
        observer = MainScope().launch {
            OverlayMonitorService.running.collect { active ->
                qsTile?.apply {
                    state = if (active) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
                    subtitle = if (active) "正在监测" else "未运行"
                    updateTile()
                }
            }
        }
    }

    override fun onStopListening() {
        observer?.cancel()
        super.onStopListening()
    }

    override fun onClick() {
        if (isLocked) unlockAndRun { toggle() } else toggle()
    }

    private fun toggle() {
        val enable = !OverlayMonitorService.running.value
        val targets = OverlayPrefs.targets(this)
        val ids = OverlayPrefs.chainIds(this)
        if (enable && (targets.isEmpty() || ids.none { ChainStore.chain(it) != null } ||
                !Settings.canDrawOverlays(this) || !OverlayMonitorService.usageAllowed(this))) {
            Toast.makeText(this, "请先在节点链的悬浮入口中配置软件、节点链和权限", Toast.LENGTH_LONG).show()
            return
        }
        OverlayPrefs.save(this, targets, ids, enable)
        if (enable) OverlayMonitorService.ensureStarted(this)
    }
}
