package com.bompotis.etesian.glance.ai

import android.content.ContextWrapper
import android.content.Intent
import com.bompotis.etesian.glance.search.Kind
import com.bompotis.etesian.glance.search.Result
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

/** The phone's tools with a fake search: what the model gets, and what opens. */
class PhoneToolsTest {
    private val started = ArrayList<Intent>()
    private val asked = ArrayList<Set<Kind>>()
    private val anna = Result(Kind.CONTACT, "Anna Smith", "+30 210", open = Intent())
    private val tools = PhoneTools(ContextWrapper(null), { started += it }, { _, kinds -> asked += kinds; listOf(anna) },
        { ZonedDateTime.of(2026, 12, 18, 9, 30, 0, 0, ZoneId.of("Europe/Athens")) })

    @Test fun leavingGlanceAlwaysAsks() {
        val confirm = tools.specs().filter { it.confirm }.map { it.name }.toSet()
        assertEquals(setOf(PhoneTools.OPEN_RESULT, PhoneTools.OPEN_URL, PhoneTools.DIAL, PhoneTools.MESSAGE, PhoneTools.EMAIL), confirm)
    }

    @Test fun searchGivesRefsThatOpen() {
        val r = tools.run(ToolCall("1", PhoneTools.SEARCH, """{"query":"anna","kinds":"contacts, messages"}"""))
        val first = JSONArray(r.content).getJSONObject(0)
        assertEquals("r1", first.getString("ref")); assertEquals("contacts", first.getString("kind")); assertEquals("+30 210", first.getString("detail"))
        assertEquals(setOf(Kind.CONTACT, Kind.MESSAGE), asked.single())
        assertEquals("Open “Anna Smith”", tools.describe(ToolCall("2", PhoneTools.OPEN_RESULT, """{"ref":"r1"}""")))
        assertEquals("Opened “Anna Smith”", tools.run(ToolCall("2", PhoneTools.OPEN_RESULT, """{"ref":"r1"}""")).content)
        assertEquals(1, started.size)
        assertTrue(tools.run(ToolCall("3", PhoneTools.OPEN_RESULT, """{"ref":"r9"}""")).isError)
    }

    @Test fun searchEverywhereButTheWebAndAsk() {
        tools.run(ToolCall("1", PhoneTools.SEARCH, """{"query":"x"}"""))
        assertTrue(Kind.WEB !in asked.single() && Kind.ASK !in asked.single() && Kind.CHAT in asked.single())
    }

    @Test fun dateTime() {
        val o = JSONObject(tools.run(ToolCall("1", PhoneTools.DATETIME, "")).content)
        assertEquals("2026-12-18T09:30:00+02:00", o.getString("datetime")); assertEquals("Friday", o.getString("weekday"))
        assertEquals("Europe/Athens", o.getString("time_zone"))
    }

    @Test fun onlyWebAddresses() {
        assertTrue(tools.run(ToolCall("1", PhoneTools.OPEN_URL, """{"url":"file:///sdcard/x"}""")).isError)
        assertTrue(started.isEmpty())
    }
}

/** The chat that runs the tools is not among its own search results. */
class PhoneToolsOwnChatTest {
    @Test fun searchLeavesTheRunningChatOut() {
        val mine = Result(Kind.CHAT, "This chat", open = Intent(), key = "chat:7")
        val other = Result(Kind.CHAT, "Older chat", open = Intent(), key = "chat:3")
        val tools = PhoneTools(ContextWrapper(null), {}, { _, _ -> listOf(mine, other) }, currentChat = { 7L })
        val found = JSONArray(tools.run(ToolCall("1", PhoneTools.SEARCH, """{"query":"chat"}""")).content)
        assertEquals(1, found.length()); assertEquals("Older chat", found.getJSONObject(0).getString("title"))
    }
}
