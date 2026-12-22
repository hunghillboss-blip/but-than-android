package com.butthan.sothuchi.updater

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedReader
import java.io.File
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL

object AppUpdater {

    private const val REPO_LATEST_RELEASE_URL =
        "https://api.github.com/repos/hunghillboss-blip/but-than-android/releases/latest"
    private const val USER_AGENT = "ButThan-Android-Updater"
    private const val MAX_REDIRECTS = 5

    data class ReleaseInfo(
        val tagName: String,
        val versionName: String,
        val notes: String,
        val apkUrl: String,
        val sizeBytes: Long
    )

    sealed class CheckResult {
        data class UpToDate(val currentVersion: String, val latestTag: String) : CheckResult()
        data class UpdateAvailable(val release: ReleaseInfo) : CheckResult()
        data class Error(val message: String) : CheckResult()
    }

    suspend fun checkLatest(currentVersion: String): CheckResult = withContext(Dispatchers.IO) {
        var conn: HttpURLConnection? = null
        try {
            conn = (URL(REPO_LATEST_RELEASE_URL).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 10_000
                readTimeout = 12_000
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", USER_AGENT)
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { it.readText() }
            if (code !in 200..299) {
                return@withContext CheckResult.Error("Không kiểm tra được bản mới (HTTP $code).")
            }

            val root = JSONObject(body)
            val tagName = root.optString("tag_name", "").trim()
            val cleanRemoteVer = tagName.removePrefix("v").removePrefix("V").trim()
            val notes = root.optString("body", "").trim()

            val assets = root.optJSONArray("assets")
            var apkUrl = ""
            var sizeBytes = 0L
            if (assets != null) {
                for (i in 0 until assets.length()) {
                    val asset = assets.optJSONObject(i) ?: continue
                    val name = asset.optString("name", "")
                    if (name.endsWith(".apk", ignoreCase = true)) {
                        apkUrl = asset.optString("browser_download_url", "")
                        sizeBytes = asset.optLong("size", 0L)
                        break
                    }
                }
            }

            if (apkUrl.isBlank()) {
                return@withContext CheckResult.Error("Bản phát hành $tagName chưa có file .apk.")
            }

            if (isNewerVersion(cleanRemoteVer, currentVersion)) {
                CheckResult.UpdateAvailable(
                    ReleaseInfo(
                        tagName = tagName,
                        versionName = cleanRemoteVer,
                        notes = notes,
                        apkUrl = apkUrl,
                        sizeBytes = sizeBytes
                    )
                )
            } else {
                CheckResult.UpToDate(currentVersion = currentVersion, latestTag = tagName)
            }
        } catch (e: Exception) {
            CheckResult.Error("Lỗi kết nối khi kiểm tra cập nhật: ${e.message ?: "Không xác định"}")
        } finally {
            conn?.disconnect()
        }
    }

    suspend fun downloadApk(
        context: Context,
        apkUrl: String,
        expectedSize: Long,
        onProgress: (percent: Int, downloadedMb: Double, totalMb: Double) -> Unit
    ): File = withContext(Dispatchers.IO) {
        val updatesDir = File(context.cacheDir, "updates").apply { mkdirs() }
        val partFile = File(updatesDir, "ButThan-update.apk.part")
        val finalFile = File(updatesDir, "ButThan-update.apk")
        if (partFile.exists()) partFile.delete()

        var currentUrl = apkUrl
        var conn: HttpURLConnection? = null
        try {
            var redirects = 0
            while (true) {
                conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    instanceFollowRedirects = false
                    connectTimeout = 15_000
                    readTimeout = 30_000
                    setRequestProperty("User-Agent", USER_AGENT)
                }
                val code = conn.responseCode
                if (code == HttpURLConnection.HTTP_MOVED_PERM ||
                    code == HttpURLConnection.HTTP_MOVED_TEMP ||
                    code == HttpURLConnection.HTTP_SEE_OTHER ||
                    code == 307 || code == 308
                ) {
                    val location = conn.getHeaderField("Location")
                        ?: throw IllegalStateException("Máy chủ chuyển hướng nhưng thiếu Location.")
                    conn.disconnect()
                    redirects++
                    if (redirects > MAX_REDIRECTS) {
                        throw IllegalStateException("Chuyển hướng quá nhiều lần khi tải APK.")
                    }
                    currentUrl = URL(URL(currentUrl), location).toString()
                    continue
                }
                if (code !in 200..299) {
                    throw IllegalStateException("Tải bản cập nhật thất bại (HTTP $code).")
                }
                break
            }

            val totalBytes = conn!!.contentLengthLong.takeIf { it > 0L } ?: expectedSize
            val totalMb = totalBytes / (1024.0 * 1024.0)
            var downloaded = 0L
            var lastPercent = -1
            var lastEmitMs = 0L

            BufferedInputStream(conn.inputStream).use { input ->
                FileOutputStream(partFile).use { output ->
                    val buffer = ByteArray(32 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read == -1) break
                        output.write(buffer, 0, read)
                        downloaded += read

                        val percent = if (totalBytes > 0L) {
                            ((downloaded * 100L) / totalBytes).toInt().coerceIn(0, 100)
                        } else {
                            0
                        }
                        val now = System.currentTimeMillis()
                        if (percent != lastPercent || now - lastEmitMs >= 150L) {
                            lastPercent = percent
                            lastEmitMs = now
                            val downloadedMb = downloaded / (1024.0 * 1024.0)
                            withContext(Dispatchers.Main) {
                                onProgress(percent, downloadedMb, totalMb)
                            }
                        }
                    }
                    output.flush()
                }
            }

            if (finalFile.exists()) finalFile.delete()
            if (!partFile.renameTo(finalFile)) {
                partFile.copyTo(finalFile, overwrite = true)
                partFile.delete()
            }
            finalFile
        } finally {
            conn?.disconnect()
        }
    }

    fun triggerInstall(activity: Activity, apkFile: File): Boolean {
        if (!activity.packageManager.canRequestPackageInstalls()) {
            val intent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${activity.packageName}")
            )
            activity.startActivity(intent)
            return false
        }

        val uri = FileProvider.getUriForFile(
            activity,
            "${activity.packageName}.fileprovider",
            apkFile
        )
        val installIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        activity.startActivity(installIntent)
        return true
    }

    fun isNewerVersion(remote: String, local: String): Boolean {
        val rParts = remote.removePrefix("v").removePrefix("V").split(".").mapNotNull { it.toIntOrNull() }
        val lParts = local.removePrefix("v").removePrefix("V").split(".").mapNotNull { it.toIntOrNull() }
        val maxLen = maxOf(rParts.size, lParts.size)
        for (i in 0 until maxLen) {
            val r = rParts.getOrElse(i) { 0 }
            val l = lParts.getOrElse(i) { 0 }
            if (r != l) return r > l
        }
        return false
    }
}
