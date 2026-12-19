package com.example.nodechain.ui.overlay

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
    var message by remember { mutableStateOf(if (enabled) "悬浮入口已启用" else "悬浮入口未启用") }
    var appMenu by remember { mutableStateOf(false) }
    var chainMenu by remember { mutableStateOf(false) }
    Scaffold(topBar = { TopAppBar(title = { Text("悬浮入口") }, navigationIcon = { TextButton(onClick = onBack) { Text("返回") } }) }) { pad ->
        Column(Modifier.padding(pad).padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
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
            Button(onClick = {
                if (!Settings.canDrawOverlays(context)) {
                    message = "请先在系统页面开启悬浮窗权限，返回后再次点击启用"
                    context.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}")))
                } else {
                    OverlayPrefs.save(context, selectedApps, selectedChain, true)
                    enabled = true
                    message = "已启用，打开目标软件后会显示入口"
                    context.startService(Intent(context, OverlayMonitorService::class.java))
                }
            }, Modifier.fillMaxWidth(), enabled = selectedApps.isNotEmpty() && selectedChain != null && !enabled) { Text("保存并启用") }
            OutlinedButton(onClick = { OverlayPrefs.save(context, selectedApps, selectedChain, false); enabled = false; message = "已停用" }, Modifier.fillMaxWidth(), enabled = enabled) { Text("停用悬浮入口") }
            Text(message, color = if (enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
            Text("悬浮窗权限：${if (Settings.canDrawOverlays(context)) "已开启" else "未开启"}", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

