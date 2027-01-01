package com.tapprentice.plan

import com.tapprentice.data.PlanJson
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.ExperimentalTime

@OptIn(ExperimentalTime::class)
class TimingTest {
    private val india = TimeZone.of("Asia/Kolkata")
    private fun at(s: String, zone: TimeZone = india) = LocalDateTime.parse(s).toInstant(zone).toEpochMilliseconds()
    private fun timing(start: String, every: Every? = null, interval: Int = 1, days: Set<DayOfWeek> = emptySet(), ends: Ends = Ends(), time: String = "21:00") =
        Timing(LocalTime.parse(time), LocalDate.parse(start), every, interval, days, ends)
    private fun Timing.first(n: Int) = dates().take(n).joinToString(" ") { it.toString().drop(5) }

    @Test
    fun onceHappensOnce() {
        val t = timing("2027-01-04")
        assertEquals(at("2027-01-04T21:00"), t.next(at("2027-01-01T10:00"), india))
        assertNull(t.next(at("2027-01-04T21:00"), india))
    }

    @Test
    fun everyDayCrossesTheYear() {
        assertEquals("12-30 12-31 01-01 01-02", timing("2026-12-30", Every.DAY).first(4))
        assertEquals("12-30 01-02 01-05", timing("2026-12-30", Every.DAY, 3).first(3))
        assertEquals(at("2027-01-02T21:00"), timing("2026-12-30", Every.DAY).next(at("2027-01-01T21:00"), india))
    }

    @Test
    fun everyWeekTakesTheDaysThatWerePicked() {
        // 4 January 2027 is a Monday.
        assertEquals("01-04 01-11 01-18", timing("2027-01-04", Every.WEEK).first(3))
        val workdays = DayOfWeek.entries.take(5).toSet()
        assertEquals("01-07 01-08 01-11 01-12", timing("2027-01-07", Every.WEEK, days = workdays).first(4))
        assertEquals("01-08 01-22 02-05", timing("2027-01-08", Every.WEEK, 2, setOf(DayOfWeek.FRIDAY)).first(3))
        // The days before the start are left out, and every second week counts from the week of the start.
        assertEquals("01-06 01-18 01-20", timing("2027-01-06", Every.WEEK, 2, setOf(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY)).first(3))
    }

    @Test
    fun everyMonthUsesTheLastDayOfAShortOne() {
        assertEquals("01-31 02-28 03-31 04-30", timing("2027-01-31", Every.MONTH).first(4))
        assertEquals("01-29 02-29", timing("2028-01-29", Every.MONTH).first(2))
        assertEquals("01-05 04-05", timing("2027-01-05", Every.MONTH, 3).first(2))
    }

    @Test
    fun itEndsOnADateOrAfterSoManyTimes() {
        assertEquals(3, timing("2027-01-01", Every.DAY, ends = Ends(on = LocalDate.parse("2027-01-03"))).dates().count())
        assertEquals(4, timing("2027-01-01", Every.DAY, ends = Ends(after = 4)).dates().count())
        assertNull(timing("2027-01-01", Every.DAY, ends = Ends(after = 2)).next(at("2027-01-02T21:00"), india))
    }

    @Test
    fun onlyTheLatestOfSeveralMissedTimesIsDue() {
        val t = timing("2027-01-01", Every.DAY)
        assertEquals(at("2027-01-04T21:00"), t.due(at("2027-01-01T21:00"), at("2027-01-05T09:00"), india))
        assertNull(t.due(at("2027-01-04T21:00"), at("2027-01-05T09:00"), india))
    }

    @Test
    fun changingClocksNeitherSkipsNorRepeats() {
        val berlin = TimeZone.of("Europe/Berlin")
        // 02:30 does not exist on 28 March 2027 and comes twice on 31 October 2027.
        val spring = timing("2027-03-27", Every.DAY, time = "02:30")
        val a = spring.next(at("2027-03-27T02:30", berlin), berlin)!!
        assertEquals(at("2027-03-28T03:30", berlin), a)
        assertEquals(at("2027-03-29T02:30", berlin), spring.next(a, berlin))
        val autumn = timing("2027-10-31", Every.DAY, time = "02:30")
        val b = autumn.next(at("2027-10-31T00:00", berlin), berlin)!!
        assertEquals(at("2027-11-01T02:30", berlin), autumn.next(b, berlin))
    }

    @Test
    fun nineInTheEveningStaysNineInAnotherPlace() {
        val t = timing("2027-01-01", Every.DAY); val london = TimeZone.of("Europe/London")
        assertEquals(at("2027-01-02T21:00", london), t.next(at("2027-01-02T10:00", london), london))
    }

    @Test
    fun itIsSaidInWords() {
        assertEquals("Every week on Monday to Friday at 7:00 am", timing("2027-01-04", Every.WEEK, days = DayOfWeek.entries.take(5).toSet(), time = "07:00").inWords(false))
        assertEquals("Every 2 weeks on Friday at 18:00, until 30 June", timing("2027-01-08", Every.WEEK, 2, ends = Ends(on = LocalDate.parse("2027-06-30")), time = "18:00").inWords(true))
        assertEquals("Every day at 9:00 pm", timing("2027-01-08", Every.DAY).inWords(false))
        assertEquals("Every month on the 31st, or the last day at 12:05 am, 3 times", timing("2027-01-31", Every.MONTH, ends = Ends(after = 3), time = "00:05").inWords(false))
        assertEquals("Once, 4 January at 12:00 pm", timing("2027-01-04", time = "12:00").inWords(false))
        assertEquals("Every week on Monday, Wednesday and Friday at 9:00 pm", timing("2027-01-04", Every.WEEK, days = setOf(DayOfWeek.FRIDAY, DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY)).inWords(false))
    }

    @Test
    fun savingKeepsEverything() {
        for (t in listOf(timing("2027-01-04"), timing("2027-01-08", Every.WEEK, 2, setOf(DayOfWeek.FRIDAY, DayOfWeek.MONDAY), Ends(after = 5)), timing("2027-01-31", Every.MONTH, ends = Ends(on = LocalDate.parse("2027-12-31"))))) {
            val p = Plan(1, 2, mapOf("text" to "a \"b\"\nc"), t, WhenLocked.QUIET, handled = 3)
            assertEquals(Triple(p.values, p.timing, p.whenLocked), PlanJson.decode(PlanJson.encode(p)))
        }
    }
}
