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
    private const val RETRY_JOB = 3102
    private const val INTERVAL_MS = 60 * 60_000L
    private const val RETRY_DELAY_MS = 15_000L
    private const val MAX_AUTO_RETRIES = 3
    private const val RETRY_COUNT = "monitorRecoveryRetryCount"
    private const val ALERT = 3101
    private const val CHANNEL = "monitor_recovery"

    val scheduled = kotlinx.coroutines.flow.MutableStateFlow(false)

    private fun scheduleBoundary(context: Context, enabled: Boolean) {
        val alarms = context.getSystemService(AlarmManager::class.java)
        val event = PendingIntent.getBroadcast(context, 3103,
            Intent(context, MonitorBootReceiver::class.java), PendingIntent.FLAG_IMMUTABLE)
        if (!enabled) {
            alarms.cancel(event)
            return
        }
        // 不主动唤醒休眠设备，唤醒后按当时的本地时间重新判断。
        val at = MonitorSchedule.next().toInstant().toEpochMilli()
        if (alarms.canScheduleExactAlarms()) {
            try {
                alarms.setExact(AlarmManager.RTC, at, event)
                return
            } catch (_: SecurityException) {
                // 授权可能刚被撤销。
            }
        }
        alarms.set(AlarmManager.RTC, at, event)
    }

    fun sync(context: Context) {
        val scheduler = context.getSystemService(JobScheduler::class.java)
        val enabled = OverlayPrefs.enabled(context)
        scheduleBoundary(context, enabled)
        scheduled.value = enabled && !MonitorSchedule.active()
        if (!enabled || scheduled.value) {
            OverlayMonitorService.failure.value = null
            scheduler.cancel(RETRY_JOB)
            context.getSharedPreferences("overlay", 0).edit().remove(RETRY_COUNT).apply()
            dismiss(context)
            context.stopService(Intent(context, OverlayMonitorService::class.java))
        }
        if (!enabled) {
            scheduler.cancel(JOB)
        } else if (scheduled.value) {
            // 休息时段撤销每小时自检。闹钟授权被撤销时仍能在下次开始后尝试恢复。
            val delay = MonitorSchedule.next().toInstant().toEpochMilli() - System.currentTimeMillis()
            val backup = JobInfo.Builder(JOB, ComponentName(context, MonitorJob::class.java))
                .setMinimumLatency(delay.coerceAtLeast(0L) + 60_000L)
                .setPersisted(true).build()
            if (scheduler.schedule(backup) != JobScheduler.RESULT_SUCCESS) {
                OverlayMonitorService.record(context, "系统未接受下次监测恢复任务")
            }
        } else if (scheduler.getPendingJob(JOB)?.intervalMillis != INTERVAL_MS) {
            val job = JobInfo.Builder(JOB, ComponentName(context, MonitorJob::class.java))
                .setPeriodic(INTERVAL_MS).setPersisted(true).build()
            if (scheduler.schedule(job) != JobScheduler.RESULT_SUCCESS) {
                OverlayMonitorService.record(context, "系统未接受定时自检任务")
            }
        }
    }

    fun check(context: Context, source: String) {
        if (!OverlayPrefs.enabled(context) || !MonitorSchedule.active() || OverlayMonitorService.running.value) return
        OverlayMonitorService.record(context, source)
        if (!Settings.canDrawOverlays(context) || !OverlayMonitorService.usageAllowed(context)) {
            remind(context, true)
        } else {
            // JobService 处于后台时，系统可能暂时拒绝启动前台服务。先静默重试，
            // 避免一次瞬时回收就把恢复责任交给用户点击通知。
            OverlayMonitorService.ensureStarted(context, notifyOnFailure = false)
            if (!OverlayMonitorService.running.value && OverlayMonitorService.failure.value != null) {
                scheduleRetryOrRemind(context)
            }
        }
    }

    private fun scheduleRetryOrRemind(context: Context) {
        val prefs = context.getSharedPreferences("overlay", 0)
        val count = prefs.getInt(RETRY_COUNT, 0) + 1
        prefs.edit().putInt(RETRY_COUNT, count).apply()
        if (count >= MAX_AUTO_RETRIES) {
            remind(context)
            return
        }
        val scheduler = context.getSystemService(JobScheduler::class.java)
        if (scheduler.getPendingJob(RETRY_JOB) == null) {
            val retry = JobInfo.Builder(RETRY_JOB, ComponentName(context, MonitorJob::class.java))
                .setMinimumLatency(RETRY_DELAY_MS)
                .setOverrideDeadline(RETRY_DELAY_MS * 2)
                .build()
            scheduler.schedule(retry)
        }
    }

    fun onServiceStarted(context: Context) {
        context.getSharedPreferences("overlay", 0).edit().remove(RETRY_COUNT).apply()
        context.getSystemService(JobScheduler::class.java).cancel(RETRY_JOB)
        dismiss(context)
    }

    fun dismiss(context: Context) = context.getSystemService(NotificationManager::class.java).cancel(ALERT)

    fun remind(context: Context, permissions: Boolean = false) {
        val manager = context.getSystemService(NotificationManager::class.java)
        if (!OverlayPrefs.enabled(context) || !MonitorSchedule.active() || !manager.areNotificationsEnabled()) return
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
        MonitorRecovery.sync(this)
        MonitorRecovery.check(this, "定时自检发现服务未运行")
        return false
    }
    override fun onStopJob(params: JobParameters) = false
}

class MonitorBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        MonitorRecovery.sync(context)
        MonitorRecovery.check(context, if (intent.action == Intent.ACTION_BOOT_COMPLETED) "开机检查" else "监测时段与配置检查")
    }
}

class MonitorTile : TileService() {
    private var observer: Job? = null

    override fun onStartListening() {
        super.onStartListening()
        observer?.cancel()
        MonitorRecovery.scheduled.value = OverlayPrefs.enabled(this) && !MonitorSchedule.active()
        observer = MainScope().launch {
            kotlinx.coroutines.flow.combine(OverlayMonitorService.running, MonitorRecovery.scheduled) {
                active, waiting -> active to waiting
            }.collect { (active, waiting) ->
                qsTile?.apply {
                    state = if (active || waiting) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
                    subtitle = if (waiting) "等待监测时段" else if (active) "正在监测" else "未运行"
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
        val enable = !(OverlayMonitorService.running.value || MonitorRecovery.scheduled.value)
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
