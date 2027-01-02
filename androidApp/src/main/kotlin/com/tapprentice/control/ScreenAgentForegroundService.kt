package com.tapprentice.control

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.tapprentice.R
import com.tapprentice.app

/** Keeps the session visible in the notification shade, with a way to end it from anywhere. */
class ScreenAgentForegroundService : Service() {
    private val session by lazy { app.session }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_END) {
            session.endSession()
            stopSelf()
            return START_NOT_STICKY
        }
        val mic = intent?.getBooleanExtra(EXTRA_MIC, false) == true
        var type = 0
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) type = ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        if (mic && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "Screen agent", NotificationManager.IMPORTANCE_LOW)
        )
        try {
            try {
                ServiceCompat.startForeground(this, NOTIFICATION_ID, notification(this), type)
            } catch (e: SecurityException) {
                // From the floating button Android may refuse the microphone here. Screen access allows it by itself.
                if (!mic) throw e
                Log.w("ScreenAgentFg", "In the foreground without the microphone: ${e.message}")
                ServiceCompat.startForeground(this, NOTIFICATION_ID, notification(this), if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0)
            }
        } catch (e: Exception) {
            Log.e("ScreenAgentFg", "Could not run in the foreground", e)
            session.endSession()
            stopSelf()
        }
        return START_NOT_STICKY
    }

    companion object {
        private const val CHANNEL = "screen_agent"
        private const val NOTIFICATION_ID = 1010
        private const val ACTION_END = "com.tapprentice.control.END"
        private const val EXTRA_MIC = "mic"

        private fun notification(context: Context) = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Screen agent is on")
            .setContentText("Tapprentice can see and operate your screen until you end the session.")
            .setOngoing(true)
            .addAction(0, "End session", PendingIntent.getService(context, 0, Intent(context, ScreenAgentForegroundService::class.java).setAction(ACTION_END), PendingIntent.FLAG_IMMUTABLE))
            .build()

        fun start(context: Context, microphone: Boolean) {
            val intent = Intent(context, ScreenAgentForegroundService::class.java).putExtra(EXTRA_MIC, microphone)
            try {
                context.startForegroundService(intent)
                Log.i("ScreenAgentFg", "Started in the foreground")
            } catch (e: IllegalStateException) {
                // Android may refuse this to a planned run. Screen access keeps the app alive without it, so only the notification is missing.
                Log.w("ScreenAgentFg", "Not allowed in the foreground, going on without it: ${e.javaClass.simpleName}")
                val shade = context.getSystemService(NotificationManager::class.java)
                shade.createNotificationChannel(NotificationChannel(CHANNEL, "Screen agent", NotificationManager.IMPORTANCE_LOW))
                shade.notify(NOTIFICATION_ID, notification(context))
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, ScreenAgentForegroundService::class.java))
            context.getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)
        }
    }
}
