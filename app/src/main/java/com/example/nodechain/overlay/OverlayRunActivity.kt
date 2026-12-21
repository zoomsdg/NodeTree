package com.example.nodechain.overlay

import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import com.example.nodechain.ui.run.RunScreen
import com.example.nodechain.ui.theme.NodeChainTheme

class OverlayRunActivity : ComponentActivity() {
    companion object {
        private var started = 0
        val visible get() = started > 0
    }

    override fun onStart() {
        super.onStart()
        started++
    }

    override fun onStop() {
        started--
        super.onStop()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 启动边界只是建议。系统按全屏启动时，不占用原应用的屏幕。
        if (savedInstanceState == null && !isInMultiWindowMode) {
            Toast.makeText(this, "系统未按小窗打开，请从手机的多任务菜单开启小窗", Toast.LENGTH_LONG).show()
            finishAndRemoveTask()
            return
        }
        val chainId = intent.getStringExtra("chainId").orEmpty()
        setContent {
            NodeChainTheme {
                RunScreen(chainId = chainId, onExit = { finish() })
            }
        }
    }
}
