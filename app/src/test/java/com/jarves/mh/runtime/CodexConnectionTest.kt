package com.jarves.mh.runtime

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class CodexConnectionTest {
    private val token = "x".repeat(43)
    private val client = CodexConnection("demo", "https://host:8443", token)
    private val body = JSONObject("""{"project":"demo","root":"/demo","status":"approval","revision":7,"turn":"a","thread":"b","diff":"+one","approval":"single","text":"hello","result":""}""")

    @Test fun enforcesHttpsOriginAndProject() {
        for (url in listOf("http://host", "https://user@host", "https://host/foo", "https://host?key=x", "https://host#test")) {
            assertTrue(runCatching { CodexConnection("demo", url, token) }.isFailure)
        }
        assertTrue(runCatching { CodexConnection("demo", "https://host", "") }.isFailure)
        assertTrue(runCatching { CodexState.read("other", body) }.isFailure)
    }

    @Test fun approvalsNeedDiffAndOnlyUseTheOutstandingHandle() {
        val pending = CodexState.read("demo", body)
        assertEquals("single", client.payload(CodexAction.DECLINE, pending, "").getString("approval"))
        assertEquals("single", client.payload(CodexAction.ACCEPT, pending, "").getString("approval"))
        assertTrue(runCatching { CodexState.read("demo", body.put("diff", "")) }.isFailure)
        assertTrue(runCatching { client.payload(CodexAction.ACCEPT, pending.copy(status = "completed"), "") }.isFailure)
    }

    @Test fun reconnectNeverResendsPromptAndCancelIsTurnBound() {
        val pending = CodexState.read("demo", body)
        assertEquals("""{"after":7}""", client.payload(CodexAction.STATE, pending, "write").toString())
        assertEquals("a", client.payload(CodexAction.CANCEL, pending, "").getString("turn"))
        assertTrue(runCatching { client.payload(CodexAction.START, pending, "write") }.isFailure)
        assertEquals(7L, client.payload(CodexAction.START, pending.copy(status = "ready"), "write").getLong("revision"))
    }
}
