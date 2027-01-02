package com.tapprentice.control

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.tapprentice.app
import com.tapprentice.voice.RecordedSpeech
import java.io.File

/**
 * Lets the benchmark script give tasks over adb. The debug manifest guards it with
 * android.permission.DUMP, which adb holds and ordinary apps cannot. It cannot approve confirmations.
 */
class DebugTaskReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val session = context.app.session
        if (intent.getBooleanExtra("stop", false)) session.stopTask()
        intent.getStringExtra("recording")?.let { name -> session.hearRecording(File(context.filesDir, File(name).name)) }
        intent.getStringExtra("dictate")?.let { name -> context.app.dictation.start(RecordedSpeech(File(context.filesDir, File(name).name))) { context.app.chat.send(it) } }
        intent.getStringExtra("task")?.let(session::submit)
    }
}
