package com.example.nodechain.ui.overlay

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.os.PowerManager
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import java.text.DateFormat
import java.util.Date
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.nodechain.data.ChainStore
import com.example.nodechain.overlay.*

private data class AppChoice(val label: String, val packageName: String)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OverlaySettingsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val chains by ChainStore.chains.collectAsStateWithLifecycle()
    val apps = remember { context.packageManager.getInstalledApplications(0).filter { it.packageName != context.packageName && it.enabled }.map { AppChoice(it.loadLabel(context.packageManager).toString(), it.packageName) }.filter { it.label.isNotBlank() }.distinctBy { it.packageName }.sortedBy { it.label.lowercase() } }
    var selectedApps by remember { mutableStateOf(OverlayPrefs.targets(context)) }
    var savedIds by remember { mutableStateOf(OverlayPrefs.chainIds(context)) }
    var ids by remember { mutableStateOf(savedIds) }
    var enabled by remember { mutableStateOf(OverlayPrefs.enabled(context)) }
    val waiting by MonitorRecovery.scheduled.collectAsStateWithLifecycle()
    var exact by remember { mutableStateOf(false) }
    var saver by remember { mutableStateOf(OverlayPrefs.saver(context)) }
    val running by OverlayMonitorService.running.collectAsStateWithLifecycle()
    LaunchedEffect(running, waiting) { enabled = OverlayPrefs.enabled(context) }
    var notifications by remember { mutableStateOf(false) }
    val requestAlerts = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
    ) { notifications = it }
    val failure by OverlayMonitorService.failure.collectAsStateWithLifecycle()
    var draw by remember { mutableStateOf(false) }
    var usage by remember { mutableStateOf(false) }
    var exempt by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    LifecycleResumeEffect(Unit) {
        enabled = OverlayPrefs.enabled(context)
        exact = context.getSystemService(android.app.AlarmManager::class.java).canScheduleExactAlarms()
        notifications = context.getSystemService(android.app.NotificationManager::class.java).areNotificationsEnabled()
        draw = Settings.canDrawOverlays(context)
        usage = OverlayMonitorService.usageAllowed(context)
        exempt = context.getSystemService(PowerManager::class.java)
            .isIgnoringBatteryOptimizations(context.packageName)
        onPauseOrDispose { }
    }
    fun settings(action: String, specific: Boolean = false) {
        val intent = Intent(action)
        if (specific) intent.data = Uri.parse("package:" + context.packageName)
        error = if (runCatching { context.startActivity(intent) }.isSuccess) null
            else "请在手机系统设置中手动查找该选项"
    }
    val lastExit = remember {
        context.getSystemService(ActivityManager::class.java)
            .getHistoricalProcessExitReasons(context.packageName, 0, 1).firstOrNull()
    }
    var appMenu by remember { mutableStateOf(false) }
    var chainMenu by remember { mutableStateOf(false) }
    Scaffold(topBar = { TopAppBar(title = { Text("悬浮入口") }, navigationIcon = { TextButton(onClick = onBack) { Text("返回") } }) }) { pad ->
        Column(Modifier.padding(pad).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text("进入选定软件时显示节点链入口", style = MaterialTheme.typography.titleMedium)
            Box {
                OutlinedButton(onClick = { appMenu = true }, Modifier.fillMaxWidth()) { Text(if (selectedApps.isEmpty()) "选择目标软件" else "已选择 ${selectedApps.size} 个软件") }
                DropdownMenu(appMenu, { appMenu = false }) {
                    apps.forEach { app -> DropdownMenuItem(text = { Text(if (app.packageName in selectedApps) "✓ ${app.label}" else app.label) }, onClick = { selectedApps = if (app.packageName in selectedApps) selectedApps - app.packageName else selectedApps + app.packageName }) }
                }
            }
            Text(selectedApps.mapNotNull { p -> apps.firstOrNull { it.packageName == p }?.label }.joinToString("、").ifBlank { "尚未选择目标软件" }, style = MaterialTheme.typography.bodyMedium)
            Text("节点链入口（${ids.size}/2）", style = MaterialTheme.typography.titleMedium)
            ids.forEachIndexed { index, id ->
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    val name = chains.find { it.id == id }?.title?.ifBlank { "未命名节点链" } ?: "节点链已删除"
                    Text("${index + 1}. $name", Modifier.weight(1f))
                    TextButton(onClick = { ids = ids - id }) { Text("移除") }
                }
            }
            if (ids.size < 2) {
                val available = chains.filter { it.id !in ids }
                Box {
                    OutlinedButton({ chainMenu = true }, Modifier.fillMaxWidth(), enabled = available.isNotEmpty()) {
                        Text(if (available.isEmpty()) "没有更多节点链" else "添加节点链入口")
                    }
                    DropdownMenu(chainMenu, { chainMenu = false }) {
                        available.forEach { chain ->
                            DropdownMenuItem(text = { Text(chain.title.ifBlank { "未命名节点链" }) },
                                onClick = { ids = ids + chain.id; chainMenu = false })
                        }
                    }
                }
            }
            Text("移除仅影响入口，保留节点链和历史。保存后生效。", style = MaterialTheme.typography.bodySmall)
            Text("周一至周五 08:00–16:00、20:00–23:00 按手机时间监测。锁屏暂停，解锁后立即检查。")
            Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Text("省电模式", Modifier.weight(1f))
                Switch(checked = saver, onCheckedChange = { saver = it })
            }
            Text(if (saver) "目标软件每 8 秒检查，其他软件最长间隔 30 秒。保存后生效。"
                else "均衡模式下目标软件每 4 秒检查，其他软件最长间隔 20 秒。")
            Text("“闹钟和提醒”仅用于按时启动和停止监测。定时切换不会响铃、振动或修改手机闹钟。")
            if (!exact) {
                Text("不授权也能使用，监测可能延迟启动。", style = MaterialTheme.typography.bodySmall)
                TextButton({ settings(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, true) }) {
                    Text("设置闹钟和提醒权限（可选）")
                }
            }
            val ready = draw && usage
            val changed = selectedApps != OverlayPrefs.targets(context) ||
                ids != savedIds || saver != OverlayPrefs.saver(context)
            Text(when {
                !enabled -> "已停用"
                !ready -> "监测暂停，请补齐下方权限"
                waiting -> "已启用 · 等待监测时段"
                failure != null -> failure.orEmpty()
                running -> "正在监测 · 打开已选软件即可使用入口"
                else -> "服务尚未运行"
            }, color = MaterialTheme.colorScheme.primary)
            Button(onClick = {
                enabled = ids.isNotEmpty()
                OverlayPrefs.save(context, selectedApps, ids, enabled, saver)
                savedIds = ids
                if (enabled) OverlayMonitorService.ensureStarted(context)
            }, Modifier.fillMaxWidth(), enabled = if (ids.isEmpty()) savedIds.isNotEmpty()
                else ready && selectedApps.isNotEmpty() && ids.all { id -> chains.any { it.id == id } } &&
                    (!enabled || (!running && !waiting) || changed)) {
                Text(when {
                    ids.isEmpty() && savedIds.isNotEmpty() -> "清空入口并停用"
                    enabled && (running || waiting) -> "保存修改"
                    else -> "保存并启用"
                })
            }
            if (enabled) {
                OutlinedButton(onClick = {
                    OverlayPrefs.save(context, OverlayPrefs.targets(context), savedIds, false)
                    enabled = false
                }, Modifier.fillMaxWidth()) { Text("停用悬浮入口") }
            }
            HorizontalDivider()
            if (draw) Text("悬浮窗权限已开启")
            else TextButton({ settings(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, true) }) { Text("开启悬浮窗权限") }
            if (usage) Text("使用情况访问权限已开启")
            else TextButton({ settings(Settings.ACTION_USAGE_ACCESS_SETTINGS) }) { Text("允许节点链访问使用情况") }
            Text(if (exempt) "已豁免电池优化" else "系统仍在优化电池。若监测经常中断，可将节点链设为不优化，耗电可能增加。")
            TextButton({ settings(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS) }) { Text("查看电池优化设置") }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            Text("启用后开机自动检查，约每 1 小时自检一次，系统可能延迟执行。可在控制中心编辑面板添加「节点链监测」。")
            if (!notifications) {
                TextButton({
                    if (android.os.Build.VERSION.SDK_INT >= 33) {
                        requestAlerts.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                    } else settings(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, true)
                }) { Text("允许通知，接收监测恢复提醒") }
            }
            val history by OverlayMonitorService.history.collectAsStateWithLifecycle()
            val events = history.ifEmpty {
                context.getSharedPreferences("overlay", 0).getString("monitorHistory", "").orEmpty()
            }
            if (events.isNotEmpty()) {
                Text("监测记录（最近 8 条）", style = MaterialTheme.typography.titleSmall)
                Text(events, style = MaterialTheme.typography.bodySmall)
            }
            lastExit?.let {
                val reason = when (it.reason) {
                    ApplicationExitInfo.REASON_LOW_MEMORY -> "内存不足"
                    ApplicationExitInfo.REASON_CRASH, ApplicationExitInfo.REASON_CRASH_NATIVE -> "应用崩溃"
                    ApplicationExitInfo.REASON_ANR -> "应用无响应"
                    ApplicationExitInfo.REASON_USER_REQUESTED -> "用户或系统请求停止"
                    ApplicationExitInfo.REASON_PERMISSION_CHANGE -> "权限变更"
                    ApplicationExitInfo.REASON_PACKAGE_UPDATED -> "应用更新"
                    ApplicationExitInfo.REASON_SIGNALED -> "信号 " + it.status
                    else -> "系统原因码 " + it.reason
                }
                Text("最近一次应用进程退出 · " + DateFormat.getDateTimeInstance().format(Date(it.timestamp)) +
                    " · " + reason + "\n此记录涵盖整个应用，可能与监测无关。",
                    style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}
