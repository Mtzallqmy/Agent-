package com.jarves.mh.update

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import android.system.Os
import com.jarves.mh.BuildConfig
import com.jarves.mh.R
import com.jarves.mh.ui.AppStrings
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import org.json.JSONObject

data class AppUpdateInfo(
    val versionCode: Long,
    val versionName: String,
    val apkUrl: String,
    val sha256: String,
    val sizeBytes: Long,
    val notes: String,
)

class AppUpdater(
    private val context: Context,
    /**
     * Optional manifest URL override. When non-empty, used in place of
     * [BuildConfig.APP_UPDATE_MANIFEST_URL]. Debug builds populate this
     * from Settings → Update channel so the update flow can be exercised
     * end-to-end against a Cloudflare Tunnel or ngrok HTTPS URL without
     * publishing a release to GitHub.
     */
    private val manifestUrlOverride: String = "",
) {
    private fun str(@androidx.annotation.StringRes id: Int, vararg args: Any): String =
        AppStrings.get(context, id, *args)

    fun check(): AppUpdateInfo? {
        val manifestUrl = manifestUrlOverride.ifBlank { BuildConfig.APP_UPDATE_MANIFEST_URL }
        if (!manifestUrl.startsWith("https://")) return null
        val connection = URL(manifestUrl).openConnection() as HttpURLConnection
        return try {
            connection.connectTimeout = 8_000
            connection.readTimeout = 10_000
            connection.instanceFollowRedirects = true
            connection.setRequestProperty("Accept", "application/json")
            val code = connection.responseCode
            if (code !in 200..299) return null
            val body = connection.inputStream.bufferedReader().use { it.readText() }
            val root = JSONObject(body)
            val versionCode = root.optLong("versionCode")
            if (versionCode <= BuildConfig.VERSION_CODE) return null
            val artifact = root.optJSONObject("artifacts")?.optJSONObject(BuildConfig.APP_VARIANT)
                ?: root.optJSONObject(BuildConfig.APP_VARIANT)
                ?: root
            val url = artifact.optString("url").ifBlank { artifact.optString("apkUrl") }
            if (!url.startsWith("https://")) return null
            val checksum = artifact.optString("sha256").lowercase()
            val size = artifact.optLong("sizeBytes", -1L)
            if (!checksum.matches(SHA256_PATTERN) || size <= 0L) return null
            AppUpdateInfo(
                versionCode = versionCode,
                versionName = root.optString("versionName", versionCode.toString()),
                apkUrl = url,
                sha256 = checksum,
                sizeBytes = size,
                notes = root.optString("notes"),
            )
        } finally {
            connection.disconnect()
        }
    }

    fun download(info: AppUpdateInfo, progress: (Long, Long) -> Unit): File = synchronized(downloadLock) {
        require(info.sha256.matches(SHA256_PATTERN) && info.sizeBytes > 0L && info.apkUrl.startsWith("https://"))
        val directory = File(context.filesDir, "updates").also { it.mkdirs() }
        val basename = "agent-studio-${BuildConfig.APP_VARIANT}"
        val target = File(directory, "$basename.apk")
        val partial = File(directory, "$basename-${info.versionCode}-${info.sha256}.part")
        directory.listFiles()?.filter { it.name.startsWith("$basename-") && it.name.endsWith(".part") && it != partial }
            ?.forEach { it.delete() }

        if (partial.length() > info.sizeBytes) partial.delete()
        if (partial.length() < info.sizeBytes) downloadBytes(info, partial, progress)
        check(partial.length() == info.sizeBytes && sha256(partial) == info.sha256) {
            partial.delete()
            str(R.string.rt_update_checksum_failed)
        }
        try {
            verifyApk(partial, info.versionCode)
        } catch (failure: Exception) {
            partial.delete()
            throw failure
        }
        Os.rename(partial.absolutePath, target.absolutePath)
        progress(info.sizeBytes, info.sizeBytes)
        target
    }

    private fun downloadBytes(info: AppUpdateInfo, partial: File, progress: (Long, Long) -> Unit) {
        val offset = partial.length()
        val connection = URL(info.apkUrl).openConnection() as HttpURLConnection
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
                            str(R.string.rt_update_checksum_failed)
                        }
                        output.write(buffer, 0, count)
                        downloaded += count
                        progress(downloaded, info.sizeBytes)
                    }
                }
            }
            check(downloaded == info.sizeBytes) { str(R.string.rt_update_checksum_failed) }
        } finally {
            connection.disconnect()
        }
    }

    @Suppress("DEPRECATION")
    private fun verifyApk(apk: File, expectedVersionCode: Long) {
        // Android 9/10 archive parsing can leave signingInfo null, so also request the legacy
        // signatures and fall back to them rather than reporting a false key mismatch.
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            PackageManager.GET_SIGNING_CERTIFICATES or PackageManager.GET_SIGNATURES
        } else {
            PackageManager.GET_SIGNATURES
        }
        val archive = context.packageManager.getPackageArchiveInfo(apk.absolutePath, flags)
            ?: error(str(R.string.rt_update_invalid_apk))
        check(archive.packageName == context.packageName) { str(R.string.rt_update_package_mismatch) }
        val archiveVersion = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) archive.longVersionCode else archive.versionCode.toLong()
        check(archiveVersion == expectedVersionCode && archiveVersion > BuildConfig.VERSION_CODE) { str(R.string.rt_update_version_mismatch) }
        val installed = context.packageManager.getPackageInfo(context.packageName, flags)
        val archiveSigners = signerDigests(archive)
        val installedSigners = signerDigests(installed)
        check(archiveSigners.isNotEmpty() && archiveSigners == installedSigners) { str(R.string.rt_update_signature_mismatch) }
    }

    @Suppress("DEPRECATION")
    private fun signerDigests(info: PackageInfo): Set<String> {
        val signers = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.signingInfo?.apkContentsSigners?.takeIf { it.isNotEmpty() } ?: info.signatures
        } else {
            info.signatures
        }
        return signers.orEmpty().map { sha256(it.toByteArray()) }.toSet()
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

    private fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256")
        .digest(bytes).joinToString("") { "%02x".format(it) }

    private companion object {
        val SHA256_PATTERN = Regex("[0-9a-f]{64}")
        val downloadLock = Any()
    }
}
