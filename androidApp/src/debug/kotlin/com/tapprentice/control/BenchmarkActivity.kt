package com.tapprentice.control

import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import com.tapprentice.agent.AgentMode
import com.tapprentice.app
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** Lets the benchmark script start a session. The debug manifest lets only adb open it. */
class BenchmarkActivity : ComponentActivity() {
    override fun onResume() {
        super.onResume()
        lifecycleScope.launch {
            ScreenAgentService.connected.first { it != null }
            app.session.endSession()
            app.session.startSession(AgentMode.ACT)
            finish()
        }
    }
}
