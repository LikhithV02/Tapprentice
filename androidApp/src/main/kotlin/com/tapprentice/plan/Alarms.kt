package com.tapprentice.plan

import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.tapprentice.MainActivity
import com.tapprentice.R
import com.tapprentice.app
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** The phone's clock and the notifications for planned runs. */
class Alarms(private val context: Context) {
    private val alarms = context.getSystemService(AlarmManager::class.java)
    private val shade = context.getSystemService(NotificationManager::class.java)

    init {
        val sound = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
        shade.createNotificationChannels(listOf(
            NotificationChannel(RING, "Planned: unlock alarm", NotificationManager.IMPORTANCE_HIGH).apply {
                setSound(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM), sound)
                enableVibration(true)
                vibrationPattern = longArrayOf(0, 600, 400, 600, 1400)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            },
            NotificationChannel(QUIET, "Planned: waiting and not done", NotificationManager.IMPORTANCE_LOW),
        ))
    }

    fun wakeAt(moment: Long?) {
        val intent = PendingIntent.getBroadcast(context, 0, Intent(context, PlanReceiver::class.java).setAction(PlanReceiver.TIME), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        when {
            moment == null -> alarms.cancel(intent)
            // Exact also lets the run start from the background.
            Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarms.canScheduleExactAlarms() -> alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, moment, intent)
            else -> alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, moment, intent)
        }
    }

    fun ring(plan: Plan, name: String) {
        val screen = PendingIntent.getActivity(
            context, 1, Intent(context, AlarmActivity::class.java).putExtra(AlarmActivity.PLAN, plan.id).putExtra(AlarmActivity.NAME, name).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = build(RING, "$name is ready to run", "Unlock your phone and I'll do the rest.").setCategory(NotificationCompat.CATEGORY_ALARM).setPriority(NotificationCompat.PRIORITY_MAX)
            .setContentIntent(screen).setFullScreenIntent(screen, true).setTimeoutAfter(RING_MILLIS)
            .addAction(0, "In 10 minutes", answer(plan, Answer.LATER)).addAction(0, "Skip", answer(plan, Answer.SKIP)).build()
        n.flags = n.flags or Notification.FLAG_INSISTENT
        // Underneath, so that something is left once the ringing is over.
        showWaiting(plan, name)
        shade.notify(RING_ID, n)
    }

    fun showWaiting(plan: Plan, name: String) = shade.notify(
        WAIT_ID, build(QUIET, "$name is waiting", "It runs when you unlock your phone.").addAction(0, "Skip", answer(plan, Answer.SKIP)).build(),
    )

    fun stopRinging() = shade.cancel(RING_ID)

    fun stopAsking() {
        shade.cancel(RING_ID)
        shade.cancel(WAIT_ID)
    }

    fun tellNotDone(name: String, message: String) = shade.notify(name.hashCode(), build(QUIET, "$name was not done", message).setStyle(NotificationCompat.BigTextStyle().bigText(message)).build())

    /** Null when the alarm can fill the lock screen and make a sound. */
    fun problem(): String? = when {
        !shade.areNotificationsEnabled() -> "Notifications are off for Tapprentice, so the alarm can't ring."
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && !shade.canUseFullScreenIntent() -> "The alarm can't fill the lock screen until you allow it."
        else -> null
    }

    val mustAskToNotify: Boolean
        get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED

    private fun build(channel: String, title: String, text: String) = NotificationCompat.Builder(context, channel).setSmallIcon(R.drawable.ic_notification).setContentTitle(title).setContentText(text)
        .setColor(0xFF1F48C7.toInt()).setAutoCancel(true)
        .setContentIntent(PendingIntent.getActivity(context, 2, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))

    private fun answer(plan: Plan, answer: Answer) = PendingIntent.getBroadcast(
        context, answer.ordinal + 10, Intent(context, PlanReceiver::class.java).setAction(PlanReceiver.ANSWER).putExtra("plan", plan.id).putExtra("answer", answer.name),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private companion object {
        const val RING = "planned_alarm"
        const val QUIET = "planned_quiet"
        const val RING_ID = 1020
        const val WAIT_ID = 1021
        const val RING_MILLIS = 60_000L
    }
}

/** An alarm, an answer from a notification, or something that loses or moves alarms: a restart, an update, a new clock. */
class PlanReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val plans = context.app.plans
        val job = if (intent.action == ANSWER) plans.answer(intent.getLongExtra("plan", 0), Answer.valueOf(intent.getStringExtra("answer") ?: return)) else plans.check()
        // Keeps the phone awake until the next alarm is set.
        val result = goAsync()
        context.app.scope.launch { try { withTimeoutOrNull(8_000) { job.join() } } finally { result.finish() } }
    }

    companion object {
        const val TIME = "com.tapprentice.plan.TIME"
        const val ANSWER = "com.tapprentice.plan.ANSWER"
    }
}
