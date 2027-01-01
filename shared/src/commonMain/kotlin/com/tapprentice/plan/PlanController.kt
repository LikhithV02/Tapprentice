package com.tapprentice.plan

import com.tapprentice.agent.nowMillis
import com.tapprentice.chat.TaskReport
import com.tapprentice.chat.TaskState
import com.tapprentice.routine.Routine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.datetime.TimeZone

/** What planned runs need from the phone. Called on the main thread. */
interface PlanPhone {
    fun isLocked(): Boolean
    /** Why it must not be taken over now, such as a call, or null when it is free. */
    suspend fun busyWith(): String?
    /** Wakes the app at this moment, also from sleep. Null for no alarm. There is only ever one. */
    fun wakeAt(moment: Long?)
    /** Asks for the phone to be unlocked. [again] when it was put off before. */
    fun ring(plan: Plan, routine: Routine)
    fun showWaiting(plan: Plan, routine: Routine)
    /** Takes back what the two above have shown. */
    fun stopAsking()
    /** A few seconds to say no. True to go on. */
    suspend fun countDown(routine: Routine, due: Long): Boolean
    /** Like [com.tapprentice.chat.PhoneAgent.run], but nobody may be there to answer. */
    fun run(routine: Routine, values: Map<String, String>, onEnd: (TaskReport) -> Unit): String?
    fun tellNotDone(routine: Routine, message: String)
}

enum class Answer { RUN, LATER, SKIP }

/** Runs routines at their times. Everything it must not forget is in the store, so it can start again from there at any moment. */
class PlanController(
    private val scope: CoroutineScope,
    private val store: PlanStore,
    private val routines: suspend () -> List<Routine>,
    private val phone: PlanPhone,
    private val onImproved: (Routine) -> Unit = {},
    private val now: () -> Long = ::nowMillis,
    private val zone: () -> TimeZone = { TimeZone.currentSystemDefault() },
) {
    val plans: StateFlow<List<Plan>> = store.plans().stateIn(scope, SharingStarted.Eagerly, emptyList())

    private val turn = Mutex()
    private var running: Job? = null
    private var active = false
    /** For this planned time the user has been asked, and is not asked again before the moment beside it. */
    private val asked = HashMap<Long, Pair<Long, Long>>()
    private var agreed: Long? = null
    private val setUp = scope.launch {
        store.all().filter { it.last?.state == TaskState.RUNNING }.forEach { store.save(it.copy(last = it.last!!.copy(state = TaskState.INTERRUPTED, message = "It was interrupted, so check how far it got."))) }
    }

    fun nextRun(plan: Plan): Long? = if (plan.on) plan.timing.next(maxOf(plan.handled, now()), zone()) else null

    /** Returns why it can't be saved, or null. */
    suspend fun save(plan: Plan): String? {
        if (plan.id == 0L && store.all().size >= MAX_PLANS) return "There can be $MAX_PLANS at most. Delete one first."
        if (plan.timing.next(now(), zone()) == null) return "That time has passed."
        // Only from here on, also for a plan that is changed or switched on again.
        store.save(plan.copy(handled = now(), on = true))
        check().join()
        return null
    }

    fun switch(plan: Plan, on: Boolean) = scope.launch {
        store.save(plan.copy(on = on, handled = now()))
        check()
    }

    fun delete(plan: Plan) = scope.launch {
        store.delete(plan.id)
        check()
    }

    /** The user is unlocking the phone for this plan, so it needs no warning then. False when they gave up. */
    fun expect(planId: Long, unlocking: Boolean) { agreed = planId.takeIf { unlocking } }

    /** From the alarm or its notification. */
    fun answer(planId: Long, answer: Answer) = scope.launch {
        val plan = store.all().firstOrNull { it.id == planId } ?: return@launch
        val due = plan.timing.due(plan.handled, now(), zone()) ?: return@launch phone.stopAsking()
        phone.stopAsking()
        when (answer) {
            Answer.RUN -> agreed = planId
            Answer.LATER -> asked[planId] = due to now() + LATER
            Answer.SKIP -> finish(plan, due, TaskState.CANCELLED, "You skipped it.")
        }
        check()
    }

    /**
     * Looks at what is due and does the next thing about it. Call it whenever something may have changed: an alarm,
     * an unlock, a restart, a new clock. Calling it too often does no harm.
     */
    fun check(): Job = scope.launch { setUp.join(); turn.withLock { look() } }

    private suspend fun look() {
        if (active) return
        val at = now(); val zone = zone()
        val all = store.all().filter { it.on }
        val due = all.mapNotNull { p -> p.timing.due(p.handled, at, zone)?.let { p to it } }.sortedBy { it.second }
        val open = due.filter { (p, d) ->
            (at < d + PATIENCE).also { if (!it) miss(p, d, if (phone.isLocked()) "The phone stayed locked." else "The phone wasn't free in time.") }
        }
        var wake = all.mapNotNull { it.timing.next(at, zone) }.minOrNull()
        fun wakeBy(moment: Long) { wake = minOf(wake ?: moment, moment) }
        open.forEach { wakeBy(it.second + PATIENCE) }

        for ((plan, d) in open) {
            val routine = routines().firstOrNull { it.id == plan.routineId } ?: continue
            if (phone.isLocked()) {
                val seen = asked[plan.id]?.takeIf { it.first == d }
                if (plan.whenLocked == WhenLocked.SKIP) miss(plan, d, "The phone was locked.")
                else if (seen == null || (seen.second != NEVER && at >= seen.second)) {
                    asked[plan.id] = d to NEVER
                    if (plan.whenLocked == WhenLocked.ALARM) phone.ring(plan, routine) else phone.showWaiting(plan, routine)
                } else if (seen.second != NEVER) wakeBy(seen.second)
                // One thing at a time is asked for. The others come after it.
                break
            }
            if (phone.busyWith() != null) { wakeBy(at + RETRY); break }
            start(plan, d, routine)
            break
        }
        phone.wakeAt(wake)
    }

    private fun start(plan: Plan, due: Long, routine: Routine) {
        active = true
        running = scope.launch {
            try {
                phone.stopAsking()
                val sure = agreed == plan.id
                agreed = null
                if (!sure && !phone.countDown(routine, due)) return@launch finish(plan, due, TaskState.CANCELLED, "You said not now.")
                // Much can happen in those seconds. If it did, this is looked at again from the start.
                val still = store.all().firstOrNull { it.id == plan.id }?.takeIf { it.on && it.handled < due } ?: return@launch
                if (phone.isLocked() || phone.busyWith() != null) return@launch
                // Saved first, so that whatever happens next, this time is never run again.
                withContext(NonCancellable) { store.save(still.copy(handled = due, last = PlanResult(TaskState.RUNNING, "", due, now()))) }
                val report = run(routine, still.values)
                report.improved?.let(onImproved)
                store.all().firstOrNull { it.id == plan.id }?.let { store.save(it.copy(last = PlanResult(report.state, report.message, due, now()))) }
                if (report.state != TaskState.DONE && report.state != TaskState.STOPPED) phone.tellNotDone(routine, report.message)
                delay(BETWEEN)
            } finally {
                active = false
                check()
            }
        }
    }

    private suspend fun run(routine: Routine, values: Map<String, String>): TaskReport {
        val missing = routine.parts.filter { values[it.name].isNullOrBlank() }
        if (missing.isNotEmpty()) return TaskReport(TaskState.FAILED, "It needs a value for ${missing.joinToString { it.name }}. Open the plan and fill it in.", emptyList())
        val end = kotlinx.coroutines.CompletableDeferred<TaskReport>()
        phone.run(routine, values) { end.complete(it) }?.let { return TaskReport(TaskState.FAILED, it, emptyList()) }
        return end.await()
    }

    private suspend fun miss(plan: Plan, due: Long, why: String) {
        finish(plan, due, TaskState.FAILED, "Missed. $why")
        phone.stopAsking()
        routines().firstOrNull { it.id == plan.routineId }?.let { phone.tellNotDone(it, "Missed. $why") }
    }

    private suspend fun finish(plan: Plan, due: Long, state: TaskState, message: String) {
        asked.remove(plan.id)
        if (agreed == plan.id) agreed = null
        store.save(plan.copy(handled = due, last = PlanResult(state, message, due, now())))
    }

    companion object {
        const val MAX_PLANS = 20
        /** How long a planned time waits for the phone. */
        const val PATIENCE = 60 * 60_000L
        private const val LATER = 10 * 60_000L
        private const val RETRY = 60_000L
        private const val BETWEEN = 5_000L
        private const val NEVER = Long.MAX_VALUE
    }
}
