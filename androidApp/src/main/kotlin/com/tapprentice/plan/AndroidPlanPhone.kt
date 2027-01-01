package com.tapprentice.plan

import android.app.KeyguardManager
import android.content.Context
import android.os.PowerManager
import com.tapprentice.chat.TaskReport
import com.tapprentice.control.ScreenAgentSession
import com.tapprentice.routine.Routine

class AndroidPlanPhone(context: Context, private val session: ScreenAgentSession, private val alarms: Alarms) : PlanPhone {
    private val lock = context.getSystemService(KeyguardManager::class.java)
    private val power = context.getSystemService(PowerManager::class.java)

    /** With the screen off, a phone without a lock can't be tapped either. */
    override fun isLocked() = lock.isKeyguardLocked || !power.isInteractive
    override suspend fun busyWith() = session.busyWith()
    override fun wakeAt(moment: Long?) = alarms.wakeAt(moment)
    override fun ring(plan: Plan, routine: Routine) = alarms.ring(plan, routine.name)
    override fun showWaiting(plan: Plan, routine: Routine) = alarms.showWaiting(plan, routine.name)
    override fun stopAsking() = alarms.stopAsking()
    override suspend fun countDown(routine: Routine, due: Long) = session.countDown(routine.name)
    override fun run(routine: Routine, values: Map<String, String>, onEnd: (TaskReport) -> Unit) = session.runPlanned(routine, values, onEnd)
    override fun tellNotDone(routine: Routine, message: String) = alarms.tellNotDone(routine.name, message)
}
