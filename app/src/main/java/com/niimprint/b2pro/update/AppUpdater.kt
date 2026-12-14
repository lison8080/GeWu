package com.niimprint.b2pro.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.niimprint.b2pro.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import kotlin.coroutines.coroutineContext

data class RemoteReleaseInfo(
    val versionCode: Int,
    val versionName: String,
    val apkUrl: String,
    val releaseNotes: String,
    val forceUpdate: Boolean = false,
    val sizeBytes: Long = 0L
)

enum class UpdateStage {
    IDLE,
    CHECKING,
    UP_TO_DATE,
    UPDATE_AVAILABLE,
    DOWNLOADING,
    READY_TO_INSTALL,
    ERROR
}

data class AppUpdateState(
    val stage: UpdateStage = UpdateStage.IDLE,
    val serverUrl: String = BuildConfig.DEFAULT_UPDATE_URL,
    val release: RemoteReleaseInfo? = null,
    val downloadProgress: Float = 0f,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val downloadedFile: File? = null,
    val errorMessage: String? = null,
    val lastCheckedAt: Long? = null
) {
    val hasNewVersion: Boolean
        get() = release != null && release.versionCode > BuildConfig.VERSION_CODE
}

object AppUpdater {

    private const val PREFS_NAME = "niim_updater_prefs"
    private const val KEY_UPDATE_URL = "update_server_url"

    fun loadServerUrl(context: Context): String {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getString(KEY_UPDATE_URL, null)
            ?.takeIf { it.isNotBlank() }
            ?: BuildConfig.DEFAULT_UPDATE_URL
    }

    fun saveServerUrl(context: Context, rawUrl: String): String {
        val normalized = normalizeManifestUrl(rawUrl)
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_UPDATE_URL, normalized)
            .apply()
        return normalized
    }

    /**
     * Normalizes user-entered URL:
     * - "192.168.19.103:8899" -> "http://192.168.19.103:8899/version.json"
     * - "http://192.168.19.103:8899" -> "http://192.168.19.103:8899/version.json"
     * - "https://example.com/app/version.json" -> kept as-is
     */
    fun normalizeManifestUrl(input: String): String {
        var trimmed = input.trim()
        if (trimmed.isEmpty()) return BuildConfig.DEFAULT_UPDATE_URL
        if (!trimmed.startsWith("http://", ignoreCase = true) &&
            !trimmed.startsWith("https://", ignoreCase = true)
        ) {
            trimmed = "http://$trimmed"
        }
        val uri = runCatching { URI(trimmed) }.getOrNull()
        val path = uri?.path.orEmpty()
        return if (path.isEmpty() || path == "/") {
            "${trimmed.trimEnd('/')}/version.json"
        } else {
            trimmed
        }
    }

    fun parseReleaseJson(rawJson: String, manifestUrl: String): RemoteReleaseInfo {
        val fields = parseFlatJsonObject(rawJson)
        val versionCode = fields["versionCode"]?.toIntOrNull() ?: 0
        val versionName = fields["versionName"]?.takeIf { it.isNotBlank() } ?: "v$versionCode"
        val rawApkUrl = fields["apkUrl"]?.takeIf { it.isNotBlank() } ?: "/download"
        val resolvedApkUrl = resolveApkUrl(manifestUrl, rawApkUrl)
        val notes = fields["releaseNotes"]?.takeIf { it.isNotBlank() } ?: "优化稳定性与打印体验"
        val force = fields["forceUpdate"].equals("true", ignoreCase = true)
        val size = fields["sizeBytes"]?.toLongOrNull() ?: 0L
        if (versionCode <= 0) {
            throw IllegalArgumentException("更新清单缺少有效的 versionCode")
        }
        return RemoteReleaseInfo(
            versionCode = versionCode,
            versionName = versionName,
            apkUrl = resolvedApkUrl,
            releaseNotes = notes,
            forceUpdate = force,
            sizeBytes = size
        )
    }

    private fun parseFlatJsonObject(json: String): Map<String, String> {
        val result = LinkedHashMap<String, String>()
        var i = 0
        val n = json.length

        fun skipWs() {
            while (i < n && json[i].isWhitespace()) i++
        }

        fun readString(): String {
            val sb = StringBuilder()
            if (i < n && json[i] == '"') i++
            while (i < n) {
                val ch = json[i++]
                if (ch == '"') break
                if (ch == '\\' && i < n) {
                    when (val esc = json[i++]) {
                        'n' -> sb.append('\n')
                        'r' -> sb.append('\r')
                        't' -> sb.append('\t')
                        '"', '\\', '/' -> sb.append(esc)
                        'u' -> if (i + 4 <= n) {
                            val code = json.substring(i, i + 4).toIntOrNull(16)
                            if (code != null) sb.append(code.toChar())
                            i += 4
                        }
                        else -> sb.append(esc)
                    }
                } else {
                    sb.append(ch)
                }
            }
            return sb.toString()
        }

        skipWs()
        if (i < n && json[i] == '{') i++
        while (i < n) {
            skipWs()
            if (i >= n || json[i] == '}') break
            if (json[i] == ',') {
                i++
                continue
            }
            if (json[i] != '"') break
            val key = readString()
            skipWs()
            if (i < n && json[i] == ':') i++
            skipWs()
            if (i >= n) break
            val value = if (json[i] == '"') {
                readString()
            } else {
                val start = i
                while (i < n && json[i] != ',' && json[i] != '}' && !json[i].isWhitespace()) i++
                json.substring(start, i)
            }
            result[key] = value
        }
        return result
    }

    private fun resolveApkUrl(manifestUrl: String, apkUrl: String): String {
        if (apkUrl.startsWith("http://", ignoreCase = true) ||
            apkUrl.startsWith("https://", ignoreCase = true)
        ) {
            return apkUrl
        }
        return runCatching { URI(manifestUrl).resolve(apkUrl).toString() }.getOrDefault(apkUrl)
    }

    suspend fun fetchReleaseInfo(rawServerUrl: String): RemoteReleaseInfo = withContext(Dispatchers.IO) {
        val manifestUrl = normalizeManifestUrl(rawServerUrl)
        val conn = (URL(manifestUrl).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 6_000
            readTimeout = 8_000
            setRequestProperty("Accept", "application/json")
            setRequestProperty("Cache-Control", "no-cache")
        }
        try {
            val code = conn.responseCode
            if (code !in 200..299) {
                throw IllegalStateException("服务器返回 HTTP $code")
            }
            val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            parseReleaseJson(body, manifestUrl)
        } finally {
            conn.disconnect()
        }
    }

    suspend fun downloadApk(
        context: Context,
        apkUrl: String,
        expectedSize: Long,
        onProgress: (downloaded: Long, total: Long, fraction: Float) -> Unit
    ): File = withContext(Dispatchers.IO) {
        val updatesDir = File(context.cacheDir, "updates").apply { mkdirs() }
        val tempFile = File(updatesDir, "update_download.apk.tmp")
        val targetFile = File(updatesDir, "update_latest.apk")
        if (tempFile.exists()) tempFile.delete()

        val conn = (URL(apkUrl).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 8_000
            readTimeout = 20_000
            instanceFollowRedirects = true
        }

        try {
            val code = conn.responseCode
            if (code !in 200..299) {
                throw IllegalStateException("下载失败 (HTTP $code)")
            }
            val headerLen = conn.contentLengthLong
            val total = when {
                headerLen > 0L -> headerLen
                expectedSize > 0L -> expectedSize
                else -> -1L
            }

            conn.inputStream.use { input ->
                FileOutputStream(tempFile).use { output ->
                    val buffer = ByteArray(16 * 1024)
                    var downloaded = 0L
                    var lastEmit = 0L
                    while (true) {
                        coroutineContext.ensureActive()
                        val read = input.read(buffer)
                        if (read <= 0) break
                        output.write(buffer, 0, read)
                        downloaded += read
                        val now = System.currentTimeMillis()
                        if (now - lastEmit >= 120L || (total > 0 && downloaded >= total)) {
                            lastEmit = now
                            val frac = if (total > 0) (downloaded.toFloat() / total.toFloat()).coerceIn(0f, 1f) else 0f
                            onProgress(downloaded, total, frac)
                        }
                    }
                    output.flush()
                    onProgress(downloaded, if (total > 0) total else downloaded, 1f)
                }
            }

            if (targetFile.exists()) targetFile.delete()
            if (!tempFile.renameTo(targetFile)) {
                tempFile.copyTo(targetFile, overwrite = true)
                tempFile.delete()
            }
            targetFile
        } catch (e: Exception) {
            tempFile.delete()
            throw e
        } finally {
            conn.disconnect()
        }
    }

    /**
     * Triggers Android system APK installer.
     * Returns true if install intent launched, false if user must first allow "Install unknown apps".
     */
    fun launchApkInstall(context: Context, apkFile: File): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !context.packageManager.canRequestPackageInstalls()
        ) {
            val settingsIntent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(settingsIntent)
            return false
        }

        val apkUri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apkFile
        )
        val installIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(apkUri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(installIntent)
        return true
    }
}
