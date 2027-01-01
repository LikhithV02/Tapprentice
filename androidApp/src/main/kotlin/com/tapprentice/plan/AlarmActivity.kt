package com.tapprentice.plan

import android.app.KeyguardManager
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.lifecycleScope
import com.tapprentice.app
import com.tapprentice.ui.AppButton
import com.tapprentice.ui.Logo
import com.tapprentice.ui.Tone
import com.tapprentice.ui.theme.AppTheme
import com.tapprentice.ui.theme.LocalAppType
import com.tapprentice.ui.theme.Workwear
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

/** The alarm, over the lock screen. Android does the unlocking, and this app never sees how. */
class AlarmActivity : ComponentActivity() {
    private val plan by lazy { intent.getLongExtra(PLAN, 0) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        enableEdgeToEdge(SystemBarStyle.dark(android.graphics.Color.TRANSPARENT), SystemBarStyle.dark(android.graphics.Color.TRANSPARENT))
        // No longer than it rings. What is left then is a quiet notification.
        lifecycleScope.launch { delay(SHOWN_MILLIS); finish() }
        val name = intent.getStringExtra(NAME).orEmpty()
        setContent {
            AppTheme {
                val t = LocalAppType.current
                Column(Modifier.fillMaxSize().background(Workwear).safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp), Arrangement.spacedBy(14.dp)) {
                    Logo(112.dp, onWorkwear = true)
                    Text(DateFormat.getTimeInstance(DateFormat.SHORT).format(Date()), color = Color.White, style = t.welcome.copy(fontSize = 60.sp, lineHeight = 64.sp))
                    Text("$name is ready to run", color = Color.White, style = t.welcome)
                    Text("Unlock your phone and I'll do the rest.", color = Color.White, style = t.body)
                    Spacer(Modifier.padding(top = 24.dp))
                    AppButton("Unlock and run", Modifier.fillMaxWidth().heightIn(min = 60.dp), Tone.CHALK) { unlock() }
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        AppButton("In 10 minutes", Modifier.weight(1f).heightIn(min = 60.dp), Tone.DEEP) { answer(Answer.LATER) }
                        AppButton("Skip", Modifier.weight(1f).heightIn(min = 60.dp), Tone.DEEP) { answer(Answer.SKIP) }
                    }
                }
            }
        }
    }

    private fun unlock() {
        app.alarms.stopRinging()
        val lock = getSystemService(KeyguardManager::class.java)
        if (!lock.isKeyguardLocked) return answer(Answer.RUN)
        // Android may announce the unlock before it answers here.
        app.plans.expect(plan, true)
        lock.requestDismissKeyguard(this, object : KeyguardManager.KeyguardDismissCallback() {
            override fun onDismissSucceeded() = answer(Answer.RUN)
            override fun onDismissCancelled() = app.plans.expect(plan, false)
            override fun onDismissError() = app.plans.expect(plan, false)
        })
    }

    private fun answer(a: Answer) {
        app.plans.answer(plan, a)
        finish()
    }

    companion object {
        const val PLAN = "plan"
        const val NAME = "name"
        private const val SHOWN_MILLIS = 65_000L
    }
}
