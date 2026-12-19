package com.jarves.mh.runtime

import com.jarves.mh.data.ApiKeyVault
import java.net.URI
import javax.net.ssl.HttpsURLConnection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

internal data class CodexState(
    val revision: Long,
    val status: String,
    val thread: String,
    val turn: String,
    val approval: String,
    val root: String,
    val text: String,
    val diff: String,
    val result: String,
) {
    val canStart get() = status in setOf("ready", "completed", "interrupted", "failed")
    val canCancel get() = status in setOf("running", "approval", "deciding") && turn.isNotBlank()

    companion object {
        fun read(project: String, body: JSONObject): CodexState {
            require(body.getString("project") == project)
            return CodexState(
                body.getLong("revision"), body.getString("status"), body.getString("thread"),
                body.getString("turn"), body.getString("approval"), body.getString("root"),
                body.getString("text"), body.getString("diff"), body.getString("result"),
            ).also {
                require(it.root.startsWith("/") && it.revision > 0)
                if (it.status == "approval") require(it.canCancel && it.approval.isNotBlank() && it.diff.isNotBlank())
            }
        }
    }
}

internal enum class CodexAction { STATE, START, ACCEPT, DECLINE, CANCEL }

internal class CodexConnection(val project: String, val origin: String, private val token: String) {
    init {
        val uri = URI(origin)
        require(uri.scheme == "https" && !uri.host.isNullOrBlank() && uri.userInfo == null && uri.path.isEmpty())
        require(uri.query == null && uri.fragment == null && uri.port != 0 && uri.port <= 65535)
        require(project.matches(Regex("[a-zA-Z0-9_.-]{1,128}")))
        require(token.matches(Regex("[a-zA-Z0-9_-]{43,128}")))
    }

    fun payload(action: CodexAction, previous: CodexState?, prompt: String): JSONObject = JSONObject().apply {
        when (action) {
            CodexAction.STATE -> previous?.let { put("after", it.revision) }
            CodexAction.START -> {
                require(previous != null && previous.canStart && prompt.isNotBlank() && prompt.length <= 16000)
                put("revision", previous.revision)
                put("prompt", prompt)
            }
            CodexAction.CANCEL -> {
                require(previous != null && previous.canCancel)
                put("turn", previous.turn)
            }
            CodexAction.ACCEPT, CodexAction.DECLINE -> {
                require(previous != null && previous.status == "approval" && previous.approval.isNotBlank())
                put("approval", previous.approval)
            }
        }
    }

    suspend fun perform(action: CodexAction, previous: CodexState?, prompt: String = "") = withContext(Dispatchers.IO) {
        val data = payload(action, previous, prompt).toString().toByteArray()
        val connection = URI("$origin/${action.name.lowercase()}").toURL().openConnection() as HttpsURLConnection
        try {
            connection.requestMethod = "POST"
            connection.instanceFollowRedirects = false
            connection.useCaches = false
            connection.connectTimeout = 8_000
            connection.readTimeout = 15_000
            connection.doOutput = true
            connection.setFixedLengthStreamingMode(data.size)
            connection.setRequestProperty("Authorization", "Bearer $token")
            connection.setRequestProperty("X-Agent-Project", project)
            connection.setRequestProperty("Content-Type", "application/json")
            connection.outputStream.use { it.write(data) }
            check(connection.responseCode == 200)
            require(connection.contentLength in 1..(2 * 1024 * 1024))
            val buffer = ByteArray(connection.contentLength)
            java.io.DataInputStream(connection.inputStream).use { it.readFully(buffer) }
            CodexState.read(project, JSONObject(buffer.decodeToString()))
        } finally {
            connection.disconnect()
        }
    }
}

/** A remote provider has its own auth, project root and session lifecycle, never a local CLI or API model. */
internal class CodexDriver(private val vault: ApiKeyVault) : RegisteredAgent {
    override val stableId = "codex"
    fun configured(project: String): CodexConnection? {
        val pair = vault.get("codex.$project")?.split('|', limit = 2) ?: return null
        return CodexConnection(project, pair.first(), pair.last())
    }

    fun configure(project: String, address: String, token: String): CodexConnection {
        val connection = CodexConnection(project, address.trim().trimEnd('/'), token.trim())
        vault.put("codex.$project", "${connection.origin}|${token.trim()}")
        return connection
    }

    fun disconnect(project: String) = vault.remove("codex.$project")
}
