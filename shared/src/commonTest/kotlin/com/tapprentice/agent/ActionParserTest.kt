package com.tapprentice.agent

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

class ActionParserTest {
    private fun action(raw: String) = assertIs<ParsedStep.Ok>(ActionParser.parse(raw)).action

    @Test
    fun readsOneLineCommands() {
        assertEquals(AgentAction.Tap(12), action("tap 12"))
        assertEquals(AgentAction.Tap(12), action("```\nTap [12]\n```\nThis opens search"))
        assertEquals(AgentAction.Type(4, "hello | there {x}", false), action("type 4 hello | there {x}"))
        assertEquals(AgentAction.Type(4, "lofi music", true), action("enter 4 \"lofi music\""))
        assertEquals(AgentAction.OpenApp("Google Maps"), action("open Google Maps"))
        assertEquals(AgentAction.Done("The rate is 60 Hz."), action("done The rate is 60 Hz."))
        assertEquals(AgentAction.TapPoint(500, 120), action("point 500 120"))
        assertEquals(
            AgentAction.AddEvent("Dentist visit", "2026-01-31T15:00", "2026-01-31T16:00", "Main Street"),
            action("event 2026-01-31T15:00 2026-01-31T16:00 Dentist visit @ Main Street")
        )
        assertEquals(AgentAction.AddEvent("Dentist", null, null, null), action("event Dentist"))
    }

    @Test
    fun thePlanLineIsIgnored() {
        assertEquals(AgentAction.Tap(3), action(" Open search first.\ndo: tap 3"))
        assertEquals(AgentAction.Tap(3), action("plan: tap 9 looks wrong\ndo: tap 3"))
        assertEquals(AgentAction.Tap(3), action("plan: search\ntap 3"))
        assertIs<ParsedStep.Invalid>(ActionParser.parse("plan: I should tap 3"))
    }

    @Test
    fun guideRepliesCarryAnInstruction() {
        val step = assertIs<ParsedStep.Ok>(ActionParser.parse("tap 3 | Tap Search", guide = true))
        assertEquals(AgentAction.Tap(3), step.action)
        assertEquals("Tap Search", step.why)
    }

    @Test
    fun readsPlainAndFencedReplies() {
        assertEquals(AgentAction.Tap(12), action("""{"a":"tap","id":12,"why":"Open search"}"""))
        assertEquals(AgentAction.Tap(12), action("Sure:\n```json\n{\"action\": \"click\", \"id\": \"[12]\"}\n```"))
    }

    @Test
    fun bracesAndQuotesInsideTextDoNotEndTheObject() {
        assertEquals(AgentAction.Type(3, "a } \"b\" {", false), action("""{"a":"type","id":3,"text":"a } \"b\" {"} trailing"""))
    }

    @Test
    fun onlyTheFirstObjectCounts() {
        assertEquals(AgentAction.Back, action("""{"a":"back"} {"a":"tap","id":1}"""))
    }

    @Test
    fun incompleteObjectIsNotReportedAsComplete() {
        assertNull(ActionParser.firstJsonObject("""{"a":"type","text":"hel"""))
        assertNull(ActionParser.firstJsonObject("thinking"))
    }

    @Test
    fun rejectsBadValues() {
        listOf(
            "I will tap it", "tap", "tap search", "type 4", "timer soon", "point 5000 1", "", """{"a":"tap"}""", """{"a":"tap","id":0}""", """{"a":"format_phone"}""",
            """{"a":"tap_xy","x":5000,"y":1}""", """{"a":"timer","seconds":-5}""", """{"id":4}""",
        ).forEach { assertIs<ParsedStep.Invalid>(ActionParser.parse(it), it) }
    }

    @Test
    fun scrollDefaultsToDown() {
        assertEquals(AgentAction.Scroll(null, ScrollDirection.DOWN), action("""{"a":"scroll"}"""))
        assertEquals(AgentAction.Scroll(null, ScrollDirection.UP), action("""{"a":"scroll","dir":"up"}"""))
    }
}
