package com.example.nodechain.overlay

import android.app.Activity

/** 点击恢复提醒时检查本地配置，完成后自动退出。 */
class RestoreMonitorActivity : Activity() {
    override fun onResume() {
        super.onResume()
        try {
            OverlayMonitorService.restoreIfEnabled(this)
        } finally {
            finish()
        }
    }
}
