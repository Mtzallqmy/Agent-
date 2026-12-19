package com.jarves.mh.update

import com.jarves.mh.BuildConfig
import com.jarves.mh.R
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.security.MessageDigest
import org.json.JSONObject

sealed interface UpdateCheck {
    data class Available(val info: AppUpdateInfo) : UpdateCheck
    data object Current : UpdateCheck
    data object Unpublished : UpdateCheck
    data class Failed(val reason: Int, val httpCode: Int? = null) : UpdateCheck
}

internal class UpdateTransport(
    private val str: (Int, Int) -> String,
    private val open: (String) -> HttpURLConnection = { URL(it).openConnection() as HttpURLConnection },
) {
    fun check(url: String): UpdateCheck = try {
        requireHttps(url)
        request(url) { connection ->
            when (val status = connection.responseCode) {
                200 -> {
                    val body = connection.inputStream.bufferedReader().use {
                        val chars = CharArray(128 * 1024)
                        var used = 0
                        while (used < chars.size) {
                            val count = it.read(chars, used, chars.size - used)
                            if (count < 0) break
                            used += count
                        }
                        require(used < chars.size)
                        String(chars, 0, used)
                    }
                    parse(JSONObject(body))
                }
                404 -> {
                    // A missing asset on an existing release is a failed check too.
                    if (url == BuildConfig.APP_UPDATE_MANIFEST_URL) {
                        request("https://api.github.com/repos/Mtzallqmy/Agent-/releases/latest") {
                            if (it.responseCode == 404) UpdateCheck.Unpublished
                            else UpdateCheck.Failed(R.string.update_http, if (it.responseCode == 200) 404 else it.responseCode)
                        }
                    } else UpdateCheck.Failed(R.string.update_http, status)
                }
                else -> UpdateCheck.Failed(R.string.update_http, status)
            }
        }
    } catch (_: IOException) {
        UpdateCheck.Failed(R.string.update_network)
    } catch (_: Exception) {
        UpdateCheck.Failed(R.string.update_invalid)
    }

    private fun request(url: String, block: (HttpURLConnection) -> UpdateCheck): UpdateCheck {
        val connection = open(url)
        try {
            connection.connectTimeout = 8_000
            connection.readTimeout = 10_000
            connection.instanceFollowRedirects = true
            connection.setRequestProperty("Accept", "application/json")
            return block(connection)
        } finally {
            connection.disconnect()
        }
    }

    private fun requireHttps(url: String) {
        val uri = URI(url)
        require(uri.scheme == "https" && !uri.host.isNullOrBlank() && uri.userInfo == null)
    }

    private fun parse(root: JSONObject): UpdateCheck {
        val version = root.get("versionCode").toString().toLong()
        require(version > 0)
        val artifact = root.optJSONObject("artifacts")?.getJSONObject(BuildConfig.APP_VARIANT)
            ?: root.optJSONObject(BuildConfig.APP_VARIANT) ?: root
        val url = artifact.optString("url").ifBlank { artifact.getString("apkUrl") }
        requireHttps(url)
        val checksum = artifact.getString("sha256").lowercase()
        val size = artifact.get("sizeBytes").toString().toLong()
        require(checksum.matches(SHA256_PATTERN) && size > 0L)
        if (version <= BuildConfig.VERSION_CODE) return UpdateCheck.Current
        return UpdateCheck.Available(AppUpdateInfo(
            version, root.optString("versionName", version.toString()), url, checksum, size, root.optString("notes"),
        ))
    }

    fun stage(info: AppUpdateInfo, partial: File, progress: (Long, Long) -> Unit, verifyApk: (File, Long) -> Unit) {
        requireHttps(info.apkUrl)
        require(info.sha256.matches(SHA256_PATTERN) && info.sizeBytes > 0L && info.versionCode > BuildConfig.VERSION_CODE)
        if (partial.length() > info.sizeBytes) partial.delete()
        if (partial.length() < info.sizeBytes) downloadBytes(info, partial, progress)
        check(partial.length() == info.sizeBytes && sha256(partial) == info.sha256) {
            partial.delete()
            str(R.string.rt_update_checksum_failed, 0)
        }
        try {
            verifyApk(partial, info.versionCode)
        } catch (failure: Exception) {
            partial.delete()
            throw failure
        }
    }

    private fun downloadBytes(info: AppUpdateInfo, partial: File, progress: (Long, Long) -> Unit) {
        val offset = partial.length()
        val connection = open(info.apkUrl)
        try {
            connection.connectTimeout = 15_000
            connection.readTimeout = 30_000
            connection.instanceFollowRedirects = true
            connection.setRequestProperty("Accept-Encoding", "identity")
            if (offset > 0L) connection.setRequestProperty("Range", "bytes=$offset-")
            val code = connection.responseCode
            val resume = code == HttpURLConnection.HTTP_PARTIAL && offset > 0L
            if (resume) {
                val expectedRange = "bytes $offset-${info.sizeBytes - 1}/${info.sizeBytes}"
                check(connection.getHeaderField("Content-Range") == expectedRange) {
                    partial.delete()
                    str(R.string.rt_update_download_failed, code)
                }
            } else {
                if (code == 416) partial.delete()
                check(code == HttpURLConnection.HTTP_OK) { str(R.string.rt_update_download_failed, code) }
            }
            var downloaded = if (resume) offset else 0L
            progress(downloaded, info.sizeBytes)
            FileOutputStream(partial, resume).use { output ->
                connection.inputStream.use { input ->
                    val buffer = ByteArray(128 * 1024)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        check(count.toLong() <= info.sizeBytes - downloaded) {
                            partial.delete()
                            str(R.string.rt_update_checksum_failed, 0)
                        }
                        output.write(buffer, 0, count)
                        downloaded += count
                        progress(downloaded, info.sizeBytes)
                    }
                }
            }
            check(downloaded == info.sizeBytes) { str(R.string.rt_update_checksum_failed, 0) }
        } finally {
            connection.disconnect()
        }
    }

    private fun sha256(file: File): String = file.inputStream().use { input ->
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(128 * 1024)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            digest.update(buffer, 0, count)
        }
        digest.digest().joinToString("") { "%02x".format(it) }
    }

    private companion object {
        val SHA256_PATTERN = Regex("[0-9a-f]{64}")
    }
}
