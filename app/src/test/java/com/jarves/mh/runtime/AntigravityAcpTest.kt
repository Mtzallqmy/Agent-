package com.jarves.mh.runtime

import com.jarves.mh.model.RuntimeEvent
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class AntigravityAcpTest {
    private val responses = mutableListOf<JSONObject>()
    private val events = mutableListOf<RuntimeEvent>()
    private lateinit var acp: AntigravityAcp

    private suspend fun setup(approve: Boolean) {
        acp = AntigravityAcp("local", "/workspace/demo", "remote", "prompt", "Use terminal",
            save = { assertEquals("remote", it) }, send = { responses.add(it) }, emit = {
                events.add(it)
                if (it is RuntimeEvent.ToolRequested) acp.answer(it.request, approve)
            })
        acp.initialize()
        acp.receive("""{"jsonrpc":"2.0","id":1,"result":{"protocolVersion":1,"agentCapabilities":{"loadSession":true}}}""")
        assertEquals("session/load", responses.last().getString("method"))
        acp.receive("""{"jsonrpc":"2.0","id":2,"result":{}}""")
        assertEquals("session/prompt", responses.last().getString("method"))
    }

    private val request = """{"jsonrpc":"2.0","id":"req","method":"session/request_permission","params":{"sessionId":"remote",
        "toolCall":{"toolCallId":"tool","title":"Write demo.txt"},"options":[{"kind":"allow_always","optionId":"unsafe"},
        {"kind":"allow_once","optionId":"once"},{"kind":"reject_once","optionId":"no"}]}}"""

    @Test fun respondsToExactRequestAndWaitsForResult() = runBlocking {
        for (accepted in listOf(true, false)) {
            setup(accepted)
            acp.receive(request)
            val answer = responses.last()
            assertEquals("req", answer.getString("id"))
            assertEquals(if (accepted) "once" else "no",
                answer.getJSONObject("result").getJSONObject("outcome").getString("optionId"))
            assertTrue(events.last() is RuntimeEvent.PermissionSent)
            acp.receive("""{"jsonrpc":"2.0","method":"session/update","params":{"sessionId":"remote",
                "update":{"sessionUpdate":"tool_call_update","toolCallId":"tool","status":"failed"}}}""")
            assertEquals("failed", (events.last() as RuntimeEvent.ToolCompleted).summary)
            acp.cancel()
            assertEquals("session/cancel", responses.last().getString("method"))
        }
    }

    @Test fun unsupportedOptionsAreCancelled() = runBlocking {
        setup(true)
        assertTrue(runCatching { acp.receive(request.replace("allow_once", "allow_always")) }.isFailure)
        assertEquals("cancelled", responses.last().getJSONObject("result").getJSONObject("outcome").getString("outcome"))
        assertTrue(events.isEmpty())
    }
}
