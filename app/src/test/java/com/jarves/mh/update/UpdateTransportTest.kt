package com.jarves.mh.update

import com.jarves.mh.BuildConfig
import java.net.ServerSocket
import kotlin.concurrent.thread
import java.io.IOException
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URL
import java.security.MessageDigest
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class UpdateTransportTest {
    @get:Rule val temp = TemporaryFolder()
    private val server = ServerSocket().apply { bind(InetSocketAddress("127.0.0.1", 0)) }
    private val transport = UpdateTransport({ _, _ -> "Rejected" }) { url ->
        URL("http://127.0.0.1:${server.localPort}/" + URL(url).host)
            .openConnection(Proxy.NO_PROXY) as HttpURLConnection
    }
    private val bytes = "abcdefghij".toByteArray()
    private val hash = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    private val version = BuildConfig.VERSION_CODE + 1L
    private val info = AppUpdateInfo(version, "new", "https://host/apk", hash, 10, "")
    private val manifest = """{"versionCode":$version,"url":"https://host/apk","sha256":"$hash","sizeBytes":10}"""

    @After fun stop() = server.close()

    private val replies = java.util.concurrent.ConcurrentHashMap<String, (List<String>) -> String>()
    private val worker = thread(isDaemon = true) {
        while (!server.isClosed) {
            val socket = try { server.accept() } catch (_: IOException) { break }
            socket.use {
                val reader = it.getInputStream().bufferedReader()
                val headers = generateSequence { reader.readLine()?.takeIf(String::isNotEmpty) }.toList()
                val host = headers.first().substringAfter(" /").substringBefore(" ")
                it.getOutputStream().write(replies.getValue(host)(headers).toByteArray())
            }
        }
    }

    private fun respond(host: String, status: Int, body: String) {
        replies[host] = { "HTTP/1.1 $status Test\r\nConnection: close\r\n\r\n$body" }
    }

    @Test fun distinguishStableAndUnpublished() {
        respond("github.com", 404, "missing")
        respond("api.github.com", 404, "missing")
        respond("host", 200, manifest)
        respond("current", 200, manifest.replace(":$version,", ":${BuildConfig.VERSION_CODE},"))
        assertEquals(UpdateCheck.Unpublished, transport.check(BuildConfig.APP_UPDATE_MANIFEST_URL))
        assertTrue(transport.check("https://host") is UpdateCheck.Available)
        assertEquals(UpdateCheck.Current, transport.check("https://current"))
    }

    @Test fun malformedNetworkAndMissingAssetAreFailures() {
        respond("github.com", 404, "missing")
        respond("api.github.com", 200, "{}")
        respond("invalid", 200, "oops")
        respond("bad", 200, manifest.replace(hash, "bad"))
        respond("down", 503, "busy")
        for (url in listOf(BuildConfig.APP_UPDATE_MANIFEST_URL, "https://invalid", "https://down", "https://bad")) {
            assertTrue(transport.check(url) is UpdateCheck.Failed)
        }
        val offline = UpdateTransport({ _, _ -> "" }) { throw IOException() }
        assertTrue(offline.check("https://host") is UpdateCheck.Failed)
    }

    @Test fun interruptedThenResumedWithExactRange() {
        val partial = temp.newFile()
        replies["host"] = { headers ->
            if (headers.any { it.equals("Range: bytes=4-", ignoreCase = true) }) {
                "HTTP/1.1 206 Partial\r\nContent-Range: bytes 4-9/10\r\nConnection: close\r\n\r\nefghij"
            } else {
                "HTTP/1.1 200 OK\r\nContent-Length: 10\r\nConnection: close\r\n\r\nabcd"
            }
        }
        assertThrows(IllegalStateException::class.java) { transport.stage(info, partial, { _, _ -> }) { _, _ -> fail() } }
        assertEquals(4L, partial.length())
        var verified = false
        transport.stage(info, partial, { _, _ -> }) { apk, code ->
            assertEquals(version, code)
            assertArrayEquals(bytes, apk.readBytes())
            verified = true
        }
        assertTrue(verified)
    }

    @Test fun rejectBadRangeDigestOrApkIdentity() {
        val file = temp.newFile()
        file.writeText("abc")
        respond("host", 206, "defghij")
        fun reject() {
            assertThrows(IllegalStateException::class.java) {
                transport.stage(info, file, { _, _ -> }) { _, _ -> error("Wrong signer") }
            }
            assertFalse(file.exists())
        }
        reject()
        file.writeText("0123456789")
        reject()
        file.writeBytes(bytes)
        reject()
    }
}
