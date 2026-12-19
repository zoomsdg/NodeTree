package com.example.nodechain.overlay

import android.content.Context

object OverlayPrefs {
    private const val FILE = "overlay"
    private const val TARGETS = "targets"
    private const val CHAIN = "chain"
    private const val ENABLED = "enabled"
    fun targets(context: Context): Set<String> = context.getSharedPreferences(FILE, 0)
        .getStringSet(TARGETS, emptySet()).orEmpty()
    fun chainId(context: Context): String? = context.getSharedPreferences(FILE, 0).getString(CHAIN, null)
    fun enabled(context: Context): Boolean = context.getSharedPreferences(FILE, 0).getBoolean(ENABLED, false)
    fun save(context: Context, targets: Set<String>, chainId: String?, enabled: Boolean) {
        context.getSharedPreferences(FILE, 0).edit().putStringSet(TARGETS, targets)
            .putString(CHAIN, chainId).putBoolean(ENABLED, enabled).apply()
    }
}
