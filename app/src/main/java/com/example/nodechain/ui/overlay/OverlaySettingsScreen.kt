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
    var selectedChain by remember { mutableStateOf(OverlayPrefs.chainId(context)) }
    var enabled by remember { mutableStateOf(OverlayPrefs.enabled(context)) }
    val running by OverlayMonitorService.running.collectAsStateWithLifecycle()
    val failure by OverlayMonitorService.failure.collectAsStateWithLifecycle()
    var draw by remember { mutableStateOf(false) }
    var usage by remember { mutableStateOf(false) }
    var exempt by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    LifecycleResumeEffect(Unit) {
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
            Box {
                OutlinedButton(onClick = { chainMenu = true }, Modifier.fillMaxWidth()) { Text(chains.firstOrNull { it.id == selectedChain }?.title ?: "选择节点链") }
                DropdownMenu(chainMenu, { chainMenu = false }) { chains.forEach { chain -> DropdownMenuItem(text = { Text(chain.title) }, onClick = { selectedChain = chain.id; chainMenu = false }) } }
            }
            val ready = draw && usage
            val changed = selectedApps != OverlayPrefs.targets(context) ||
                selectedChain != OverlayPrefs.chainId(context)
            Text(when {
                !enabled -> "已停用"
                !ready -> "监测暂停，请补齐下方权限"
                failure != null -> failure.orEmpty()
                running -> "正在监测 · 打开已选软件即可使用入口"
                else -> "服务尚未运行"
            }, color = MaterialTheme.colorScheme.primary)
            Button(onClick = {
                OverlayPrefs.save(context, selectedApps, selectedChain, true)
                enabled = true
                OverlayMonitorService.ensureStarted(context)
            }, Modifier.fillMaxWidth(), enabled = ready && selectedApps.isNotEmpty() &&
                chains.any { it.id == selectedChain } && (!enabled || !running || changed)) {
                Text(if (enabled && running) "保存修改" else "保存并启用")
            }
            if (enabled) {
                OutlinedButton(onClick = {
                    OverlayPrefs.save(context, OverlayPrefs.targets(context), OverlayPrefs.chainId(context), false)
                    enabled = false
                    context.stopService(Intent(context, OverlayMonitorService::class.java))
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
