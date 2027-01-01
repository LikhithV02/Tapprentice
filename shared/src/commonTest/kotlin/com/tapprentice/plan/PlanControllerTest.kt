package com.tapprentice.plan

import com.tapprentice.agent.SavedStep
import com.tapprentice.chat.TaskReport
import com.tapprentice.chat.TaskState
import com.tapprentice.routine.Part
import com.tapprentice.routine.Routine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PlanControllerTest {
    private val minute = 60_000L
    /** 1 January 1970 at 09:00 in UTC, when everything here is planned. */
    private val nine = 9 * 60 * minute

    private class Store(vararg p: Plan) : PlanStore {
        val rows = MutableStateFlow(p.toList())
        override fun plans() = rows
        override suspend fun all() = rows.value
        override suspend fun save(plan: Plan): Long { val id = if (plan.id == 0L) (rows.value.maxOfOrNull { it.id } ?: 0) + 1 else plan.id; rows.value = rows.value.filter { it.id != id } + plan.copy(id = id); return id }
        override suspend fun delete(id: Long) { rows.value = rows.value.filter { it.id != id } }
    }

    private class Phone(var locked: Boolean = false, var busy: String? = null, var goOn: Boolean = true, var ends: Boolean = true) : PlanPhone {
        val log = mutableListOf<String>(); var wake: Long? = null; var during: () -> Unit = {}
        override fun isLocked() = locked
        override suspend fun busyWith() = busy
        override fun wakeAt(moment: Long?) { wake = moment }
        override fun ring(plan: Plan, routine: Routine) { log += "ring" }
        override fun showWaiting(plan: Plan, routine: Routine) { log += "waiting" }
        override fun stopAsking() = Unit
        override suspend fun countDown(routine: Routine, due: Long): Boolean { log += "count"; during(); return goOn }
        override fun run(routine: Routine, values: Map<String, String>, onEnd: (TaskReport) -> Unit): String? { log += "run ${routine.name}"; if (ends) onEnd(TaskReport(TaskState.DONE, "Finished.", emptyList())); return null }
        override fun tellNotDone(routine: Routine, message: String) { log += "told: $message" }
    }

    private val light = Routine(1, "Light", listOf(SavedStep("home")), emptyList())
    private fun plan(id: Long = 1, every: Every? = Every.DAY, whenLocked: WhenLocked = WhenLocked.ALARM, handled: Long = 0) =
        Plan(id, 1, emptyMap(), Timing(LocalTime(9, 0), LocalDate(1970, 1, 1), every), whenLocked, handled = handled)

    private fun play(store: Store, phone: Phone, start: Long = nine, routine: Routine = light, script: suspend (PlanController, (Long) -> Unit) -> Unit) = runBlocking {
        var clock = start
        val job = Job()
        val c = PlanController(CoroutineScope(coroutineContext + job), store, { listOf(routine) }, phone, now = { clock }, zone = { TimeZone.UTC })
        script(c) { clock = it }
        delay(20)
        job.cancelAndJoin()
    }
    private suspend fun PlanController.look() { check().join(); delay(20) }

    @Test
    fun aFreePhoneRunsItOnceAfterTheWarning() {
        val store = Store(plan()); val phone = Phone()
        play(store, phone) { c, _ -> c.look(); c.look(); c.look() }
        assertEquals(listOf("count", "run Light"), phone.log)
        assertEquals(TaskState.DONE, store.rows.value.single().last?.state); assertEquals(nine, store.rows.value.single().handled)
    }

    @Test
    fun nothingHappensBeforeTheTimeExceptTheAlarm() {
        val phone = Phone()
        play(Store(plan()), phone, start = nine - minute) { c, _ -> c.look() }
        assertTrue(phone.log.isEmpty()); assertEquals(nine, phone.wake)
    }

    @Test
    fun notNowSkipsOnlyThisTime() {
        val store = Store(plan()); val phone = Phone(goOn = false)
        play(store, phone) { c, _ -> c.look(); c.look() }
        assertEquals(listOf("count"), phone.log); assertEquals(nine + 24 * 60 * minute, phone.wake)
    }

    @Test
    fun aLockedPhoneRingsOnceAndRunsWhenItIsUnlocked() {
        val phone = Phone(locked = true)
        play(Store(plan()), phone) { c, to -> c.look(); c.look(); to(nine + 5 * minute); phone.locked = false; c.look() }
        assertEquals(listOf("ring", "count", "run Light"), phone.log)
    }

    @Test
    fun unlockAndRunNeedsNoWarning() {
        val phone = Phone(locked = true)
        play(Store(plan()), phone) { c, _ -> c.look(); phone.locked = false; c.answer(1, Answer.RUN).join(); delay(20) }
        assertEquals(listOf("ring", "run Light"), phone.log)
    }

    @Test
    fun theUnlockMayBeAnnouncedBeforeTheAnswer() {
        val phone = Phone(locked = true)
        play(Store(plan()), phone) { c, _ -> c.look(); c.expect(1, true); phone.locked = false; c.look(); c.answer(1, Answer.RUN).join(); delay(20) }
        assertEquals(listOf("ring", "run Light"), phone.log)
        val gaveUp = Phone(locked = true)
        play(Store(plan()), gaveUp) { c, _ -> c.look(); c.expect(1, true); c.expect(1, false); gaveUp.locked = false; c.look() }
        assertEquals(listOf("ring", "count", "run Light"), gaveUp.log)
    }

    @Test
    fun laterRingsAgainAndSkipDoesNot() {
        val later = Phone(locked = true)
        play(Store(plan()), later) { c, to -> c.look(); c.answer(1, Answer.LATER).join(); c.look(); assertEquals(nine + 10 * minute, later.wake); to(nine + 10 * minute); c.look() }
        assertEquals(listOf("ring", "ring"), later.log)
        val skip = Phone(locked = true); val store = Store(plan())
        play(store, skip) { c, _ -> c.look(); c.answer(1, Answer.SKIP).join(); skip.locked = false; c.look() }
        assertEquals(listOf("ring"), skip.log); assertEquals(TaskState.CANCELLED, store.rows.value.single().last?.state)
    }

    @Test
    fun quietAndSkipDoNotRing() {
        val quiet = Phone(locked = true); play(Store(plan(whenLocked = WhenLocked.QUIET)), quiet) { c, _ -> c.look() }
        assertEquals(listOf("waiting"), quiet.log)
        val skip = Phone(locked = true); play(Store(plan(whenLocked = WhenLocked.SKIP)), skip) { c, _ -> c.look() }
        assertContains(skip.log.single(), "Missed")
    }

    @Test
    fun afterAnHourItIsMissedAndNotRunLater() {
        val store = Store(plan()); val phone = Phone(locked = true)
        play(store, phone) { c, to -> c.look(); assertEquals(nine + 60 * minute, phone.wake); to(nine + 60 * minute); c.look(); phone.locked = false; c.look() }
        assertEquals(listOf("ring", "told: Missed. The phone stayed locked."), phone.log)
        assertContains(store.rows.value.single().last!!.message, "Missed")
    }

    @Test
    fun aCallIsWaitedFor() {
        val phone = Phone(busy = "a call")
        play(Store(plan()), phone) { c, to -> c.look(); assertEquals(nine + minute, phone.wake); phone.busy = null; to(nine + minute); c.look() }
        assertEquals(listOf("count", "run Light"), phone.log)
    }

    @Test
    fun aCallDuringTheWarningStopsIt() {
        val phone = Phone(); phone.during = { phone.busy = "a call" }
        play(Store(plan()), phone) { c, _ -> c.look() }
        assertEquals(listOf("count"), phone.log)
    }

    @Test
    fun aRestartHalfwayNeverRunsItAgain() {
        val store = Store(plan()); val phone = Phone(ends = false)
        play(store, phone) { c, _ -> c.look(); assertEquals(TaskState.RUNNING, store.rows.value.single().last?.state) }
        play(store, phone, start = nine + minute) { c, _ -> c.look() }
        assertEquals(1, phone.log.count { it.startsWith("run") }); assertEquals(TaskState.INTERRUPTED, store.rows.value.single().last?.state)
    }

    @Test
    fun aRestartWhileWaitingAsksAgain() {
        val store = Store(plan()); val phone = Phone(locked = true)
        play(store, phone) { c, _ -> c.look() }; play(store, phone, start = nine + minute) { c, _ -> c.look() }
        assertEquals(listOf("ring", "ring"), phone.log)
    }

    @Test
    fun twoAtOnceRunOneAfterTheOther() {
        val store = Store(plan(1), plan(2)); val phone = Phone()
        play(store, phone) { c, _ -> c.look(); delay(5_200) }
        assertEquals(listOf("count", "run Light", "count", "run Light"), phone.log)
    }

    @Test
    fun aMissingValueIsReportedAndNothingIsTouched() {
        val phone = Phone()
        play(Store(plan()), phone, routine = light.copy(parts = listOf(Part("text", "x")))) { c, _ -> c.look() }
        assertEquals("count", phone.log[0]); assertContains(phone.log[1], "needs a value for text")
    }

    @Test
    fun savingChecksTheTimeAndForgetsWhatWasDue() {
        val store = Store(); val phone = Phone()
        play(store, phone, start = nine + minute) { c, _ ->
            assertNotNull(c.save(plan(0, every = null)))
            assertNull(c.save(plan(0))); delay(20)
        }
        assertTrue(phone.log.isEmpty()); assertEquals(1, store.rows.value.size); assertEquals(nine + 24 * 60 * minute, phone.wake)
    }

    @Test
    fun aPlanThatIsOffDoesNothing() {
        val phone = Phone(); play(Store(plan().copy(on = false)), phone) { c, _ -> c.look() }
        assertTrue(phone.log.isEmpty()); assertNull(phone.wake)
    }
}
