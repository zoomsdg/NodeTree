package com.example.nodechain.overlay

import android.content.Context

object OverlayPrefs {
    private const val FILE = "overlay"
    private const val TARGETS = "targets"
    private const val CHAIN = "chain"
    private const val ENABLED = "enabled"
    fun targets(context: Context): Set<String> = context.getSharedPreferences(FILE, 0)
        .getStringSet(TARGETS, emptySet()).orEmpty()
    private const val SECOND = "secondChain"
    fun chainIds(context: Context): List<String> = with(context.getSharedPreferences(FILE, 0)) {
        listOfNotNull(getString(CHAIN, null), getString(SECOND, null)).distinct()
    }
    fun enabled(context: Context): Boolean = context.getSharedPreferences(FILE, 0).getBoolean(ENABLED, false)
    fun saver(context: Context) = context.getSharedPreferences(FILE, 0).getBoolean("saver", false)
    fun save(context: Context, targets: Set<String>, ids: List<String>, enabled: Boolean, saver: Boolean = saver(context)) {
        context.getSharedPreferences(FILE, 0).edit().putStringSet(TARGETS, targets)
            .putString(CHAIN, ids.firstOrNull()).putString(SECOND, ids.getOrNull(1))
            .putBoolean("saver", saver).putBoolean(ENABLED, enabled && ids.isNotEmpty()).apply()
        OverlayMonitorService.refresh()
        MonitorRecovery.sync(context)
    }
}
