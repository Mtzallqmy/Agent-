package com.jarves.mh.runtime

import com.jarves.mh.model.RiskLevel
import com.jarves.mh.model.RuntimeEvent
import com.jarves.mh.model.ToolRequest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject

/** One ACP prompt. Never submit an equivalent headless prompt after an ACP failure. */
internal class AntigravityAcp(
    private val session: String,
    private val cwd: String,
    private val resume: String?,
    private val prompt: String,
    private val terminalHint: String,
    private val save: (String) -> Unit,
    private val send: (JSONObject) -> Unit,
    private val emit: suspend (RuntimeEvent) -> Unit,
) {
    @Volatile private var pending: Pair<ToolRequest, CompletableDeferred<Boolean>>? = null
    @Volatile private var remote = ""
    private var stage = 1
    private val tools = mutableMapOf<String, String>()

    fun initialize() = call("initialize", JSONObject().put("protocolVersion", 1)
        .put("clientCapabilities", JSONObject()).put("clientInfo", JSONObject().put("name", "agent-studio").put("version", "1")))

    private fun call(method: String, params: JSONObject) =
        send(JSONObject().put("jsonrpc", "2.0").put("id", stage).put("method", method).put("params", params))

    fun answer(request: ToolRequest, approved: Boolean) {
        pending?.takeIf { it.first == request }?.second?.complete(approved)
    }

    fun cancel() {
        pending?.second?.cancel()
        if (remote.isNotBlank()) send(JSONObject().put("jsonrpc", "2.0").put("method", "session/cancel")
            .put("params", JSONObject().put("sessionId", remote)))
    }

    suspend fun receive(line: String): Boolean {
        val msg = runCatching { JSONObject(line) }.getOrNull() ?: return false
        if (msg.optString("jsonrpc") != "2.0") return false
        val method = msg.optString("method")
        if (method.isNotEmpty()) {
            val params = msg.optJSONObject("params") ?: JSONObject()
            when {
                method == "session/request_permission" -> permission(msg.get("id"), params)
                msg.has("id") -> send(JSONObject().put("jsonrpc", "2.0").put("id", msg.get("id"))
                    .put("error", JSONObject().put("code", -32601).put("message", "Unsupported capability")))
                method == "session/update" && stage == 3 && params.optString("sessionId") == remote ->
                    update(params.getJSONObject("update"))
            }
            return false
        }
        if (msg.optInt("id") != stage) return false
        val result = msg.optJSONObject("result") ?: error(terminalHint)
        when (stage) {
            1 -> {
                check(result.optInt("protocolVersion") == 1) { terminalHint }
                val params = JSONObject().put("cwd", cwd).put("mcpServers", JSONArray())
                stage = 2
                if (resume == null) call("session/new", params)
                else {
                    val caps = result.getJSONObject("agentCapabilities")
                    val methodName = when {
                        caps.optJSONObject("sessionCapabilities")?.optJSONObject("resume") != null -> "session/resume"
                        caps.optBoolean("loadSession") -> "session/load"
                        else -> error(terminalHint)
                    }
                    call(methodName, params.put("sessionId", resume))
                }
            }
            2 -> {
                remote = resume ?: result.getString("sessionId")
                check(remote.isNotBlank()) { terminalHint }
                save(remote)
                stage = 3
                call("session/prompt", JSONObject().put("sessionId", remote)
                    .put("prompt", JSONArray().put(JSONObject().put("type", "text").put("text", prompt))))
            }
            3 -> {
                check(result.optString("stopReason") == "end_turn") { terminalHint }
                stage = 4
                return true
            }
        }
        return false
    }

    private suspend fun permission(id: Any, params: JSONObject) {
        val outcome = JSONObject().put("outcome", "cancelled")
        fun respond() = send(JSONObject().put("jsonrpc", "2.0").put("id", id)
            .put("result", JSONObject().put("outcome", outcome)))
        val options = params.optJSONArray("options") ?: JSONArray()
        fun option(kind: String) = (0 until options.length()).mapNotNull { options.optJSONObject(it) }
            .singleOrNull { it.optString("kind") == kind }?.optString("optionId")?.takeIf { it.isNotBlank() }
        val allow = option("allow_once")
        val reject = option("reject_once")
        val tool = params.optJSONObject("toolCall")
        val title = tool?.optString("title").orEmpty()
        if (stage != 3 || params.optString("sessionId") != remote || allow == null || reject == null ||
            title.isBlank() || tool?.optString("toolCallId").isNullOrBlank()
        ) {
            respond()
            error(terminalHint)
        }
        val request = ToolRequest(sessionId = session, toolName = "Antigravity", explanation = redactToolDetail(title),
            commandPreview = tool?.optJSONObject("rawInput")?.toString()?.let(::redactToolDetail), risk = RiskLevel.HIGH)
        val decision = CompletableDeferred<Boolean>()
        pending = request to decision
        try {
            emit(RuntimeEvent.ToolRequested(session, request))
            val accepted = withTimeout(5 * 60_000L) { decision.await() }
            outcome.put("outcome", "selected").put("optionId", if (accepted) allow else reject)
            respond()
            // The provider reports the actual tool result via session/update.
            emit(RuntimeEvent.PermissionSent(session, request.approvalId))
        } finally {
            pending = null
        }
    }

    private suspend fun update(value: JSONObject) {
        when (value.optString("sessionUpdate")) {
            "agent_message_chunk" -> value.optJSONObject("content")?.optString("text")?.takeIf { it.isNotEmpty() }
                ?.let { emit(RuntimeEvent.AssistantDelta(session, it)) }
            "tool_call", "tool_call_update" -> {
                val id = value.getString("toolCallId")
                val title = value.optString("title").ifBlank { tools[id] ?: "Antigravity" }
                tools[id] = redactToolDetail(title)
                when (val status = value.optString("status")) {
                    "completed", "failed", "cancelled", "rejected" ->
                        emit(RuntimeEvent.ToolCompleted(session, tools.remove(id) ?: "Antigravity", status))
                    else -> emit(RuntimeEvent.ToolStarted(session, tools.getValue(id), status))
                }
            }
        }
    }
}
