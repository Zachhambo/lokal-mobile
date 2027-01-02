package com.lokal.music.nativeapp.core

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.lokal.music.nativeapp.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

data class LokalUpdateRelease(
    val version: String,
    val versionCode: Int,
    val downloadUrl: String,
    val sha256: String,
    val notes: String,
    val pageUrl: String
)

sealed class UpdateFlowState {
    data object Idle : UpdateFlowState()
    data object Checking : UpdateFlowState()
    data class UpToDate(val message: String) : UpdateFlowState()
    data class Available(val release: LokalUpdateRelease) : UpdateFlowState()
    data class Downloading(
        val release: LokalUpdateRelease,
        val progress: Float,
        val downloadedMb: Float,
        val totalMb: Float
    ) : UpdateFlowState()
    data class Verifying(val release: LokalUpdateRelease) : UpdateFlowState()
    data class NeedsPermission(val release: LokalUpdateRelease, val apkFile: File) : UpdateFlowState()
    data class ReadyToInstall(val release: LokalUpdateRelease, val apkFile: File) : UpdateFlowState()
    data class Error(val message: String) : UpdateFlowState()
}

/**
 * Full in-app Android update flow matching Flutter's `GithubUpdateService` + `LokalUpdateSheet`:
 * 1. Queries GitHub `/repos/Zachhambo/lokal-mobile/releases/latest` + `full-metadata.json`
 * 2. Validates canonical GitHub release asset URLs and SHA-256 checksum format
 * 3. Streams APK into app-private `cacheDir/updates/` with live download progress
 * 4. Verifies SHA-256 digest before launching Android's package installer via FileProvider
 */
object AppUpdater {
    private const val DIRECT_META_URL = "https://github.com/Zachhambo/lokal-mobile/releases/download/mobile/full-metadata.json"
    private const val DIRECT_RELEASE_BASE = "https://github.com/Zachhambo/lokal-mobile/releases/download/mobile"
    private const val LATEST_API = "https://api.github.com/repos/Zachhambo/lokal-mobile/releases/latest"
    private val ALLOWED_REPOS = setOf(
        "zachhambo/lokal-mobile",
        "lokal-music/mobile",
        "lokal-music/lokal-mobile",
        "lokal-konnekt/lokal-mobile"
    )
    private val SHA256_REGEX = Regex("^[0-9a-fA-F]{64}$")

    private fun isTrustedReleaseAssetUrl(urlStr: String, tag: String, filename: String): Boolean {
        val uri = runCatching { Uri.parse(urlStr) }.getOrNull() ?: return false
        if (uri.scheme != "https" || uri.host?.lowercase() != "github.com") return false
        if (!uri.userInfo.isNullOrEmpty() || uri.port != -1 || !uri.query.isNullOrEmpty() || !uri.fragment.isNullOrEmpty()) {
            return false
        }
        val parts = uri.pathSegments ?: return false
        if (parts.size != 6) return false
        val repo = "${parts[0].lowercase()}/${parts[1].lowercase()}"
        return repo in ALLOWED_REPOS &&
            parts[2] == "releases" &&
            parts[3] == "download" &&
            parts[4] == tag &&
            parts[5] == filename
    }

    private fun fetchJson(urlStr: String, isGitHubApi: Boolean = false): JSONObject {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            connectTimeout = 12_000
            readTimeout = 12_000
            useCaches = false
            instanceFollowRedirects = true
            setRequestProperty("Cache-Control", "no-cache")
            setRequestProperty("Pragma", "no-cache")
            setRequestProperty("User-Agent", "Lokal-Mobile/${BuildConfig.VERSION_NAME}")
            if (isGitHubApi) {
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
            }
        }
        return try {
            val code = conn.responseCode
            if (code != 200) error("Update server returned HTTP $code")
            JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
        } finally {
            conn.disconnect()
        }
    }

    suspend fun checkForUpdate(currentVersionCode: Int = BuildConfig.VERSION_CODE): Result<LokalUpdateRelease?> =
        withContext(Dispatchers.IO) {
            runCatching {
                // Primary path: direct release asset download (zero GitHub REST API rate-limit risk on CGNAT/shared Wi-Fi).
                val directMeta = runCatching { fetchJson(DIRECT_META_URL, isGitHubApi = false) }.getOrNull()
                if (directMeta != null) {
                    val remoteCode = directMeta.optInt("versionCode", 0)
                    val remoteVer = directMeta.optString("version", "").trim()
                    val sha256 = directMeta.optString("sha256", "").trim().lowercase()
                    if (remoteCode <= currentVersionCode || remoteVer.isEmpty()) {
                        return@runCatching null
                    }
                    if (!SHA256_REGEX.matches(sha256)) {
                        error("Release checksum metadata is invalid")
                    }
                    val filename = "Lokal-$remoteVer-arm64.apk"
                    val apkUrl = "$DIRECT_RELEASE_BASE/$filename"
                    if (!isTrustedReleaseAssetUrl(apkUrl, "mobile", filename)) {
                        error("Update asset URL rejected")
                    }
                    val notes = runCatching {
                        fetchJson(LATEST_API, isGitHubApi = true).optString("body", "").trim()
                    }.getOrDefault("")
                    return@runCatching LokalUpdateRelease(
                        version = remoteVer,
                        versionCode = remoteCode,
                        downloadUrl = apkUrl,
                        sha256 = sha256,
                        notes = notes,
                        pageUrl = "https://github.com/Zachhambo/lokal-mobile/releases/tag/mobile"
                    )
                }

                // Fallback path: GitHub Releases REST API.
                val rel = fetchJson(LATEST_API, isGitHubApi = true)
                if (rel.optBoolean("draft", false)) return@runCatching null
                val tag = rel.optString("tag_name").takeIf { it.isNotBlank() } ?: return@runCatching null
                val assets = rel.optJSONArray("assets") ?: return@runCatching null

                fun findAsset(name: String): String? {
                    for (i in 0 until assets.length()) {
                        val a = assets.optJSONObject(i) ?: continue
                        if (a.optString("name") == name) {
                            val dl = a.optString("browser_download_url")
                            if (isTrustedReleaseAssetUrl(dl, tag, name)) return dl
                        }
                    }
                    return null
                }

                val metaUrl = findAsset("full-metadata.json") ?: error("Update metadata missing from release")
                val meta = fetchJson(metaUrl, isGitHubApi = false)
                val remoteCode = meta.optInt("versionCode", 0)
                val remoteVer = meta.optString("version", "").trim()
                val sha256 = meta.optString("sha256", "").trim().lowercase()
                if (remoteCode <= currentVersionCode || remoteVer.isEmpty()) {
                    return@runCatching null
                }
                if (!SHA256_REGEX.matches(sha256)) {
                    error("Release checksum metadata is invalid")
                }
                val apkUrl = findAsset("Lokal-$remoteVer-arm64.apk")
                    ?: findAsset("Lokal-$remoteVer-universal.apk")
                    ?: error("Compatible arm64 APK not found in release $remoteVer")

                LokalUpdateRelease(
                    version = remoteVer,
                    versionCode = remoteCode,
                    downloadUrl = apkUrl,
                    sha256 = sha256,
                    notes = rel.optString("body", "").trim(),
                    pageUrl = rel.optString("html_url", "https://github.com/Zachhambo/lokal-mobile/releases/latest")
                )
            }
        }

    suspend fun downloadAndVerify(
        context: Context,
        release: LokalUpdateRelease,
        onProgress: (progress: Float, downloadedMb: Float, totalMb: Float) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val dir = File(context.cacheDir, "updates").apply { mkdirs() }
            // Prune older cached APKs first
            dir.listFiles()?.forEach { old ->
                if (old.name.endsWith(".apk") && old.name != "Lokal-${release.version}.apk") {
                    runCatching { old.delete() }
                }
            }
            val dest = File(dir, "Lokal-${release.version}.apk")
            // Reuse already-downloaded APK if checksum matches
            if (dest.isFile && dest.length() > 1_000_000L && sha256File(dest).equals(release.sha256, ignoreCase = true)) {
                return@runCatching dest
            }
            val tmp = File(dir, "Lokal-${release.version}.apk.part")
            if (tmp.exists()) tmp.delete()

            val conn = (URL(release.downloadUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15_000
                readTimeout = 30_000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "Lokal-Mobile/${BuildConfig.VERSION_NAME}")
            }
            try {
                val code = conn.responseCode
                if (code != 200) error("APK download failed (HTTP $code)")
                val total = conn.contentLengthLong.coerceAtLeast(0L)
                val digest = MessageDigest.getInstance("SHA-256")
                val buf = ByteArray(32 * 1024)
                var received = 0L
                var lastReportMs = 0L

                conn.inputStream.use { input ->
                    FileOutputStream(tmp).use { output ->
                        while (true) {
                            val n = input.read(buf)
                            if (n <= 0) break
                            output.write(buf, 0, n)
                            digest.update(buf, 0, n)
                            received += n
                            val now = System.currentTimeMillis()
                            if (now - lastReportMs >= 100L) {
                                lastReportMs = now
                                val frac = if (total > 0L) (received.toFloat() / total.toFloat()).coerceIn(0f, 1f) else -1f
                                onProgress(frac, received / 1_048_576f, total / 1_048_576f)
                            }
                        }
                    }
                }
                val actualHex = digest.digest().joinToString("") { "%02x".format(it) }
                if (!actualHex.equals(release.sha256, ignoreCase = true)) {
                    tmp.delete()
                    error("APK checksum verification failed. Please retry.")
                }
                if (dest.exists()) dest.delete()
                if (!tmp.renameTo(dest)) {
                    tmp.copyTo(dest, overwrite = true)
                    tmp.delete()
                }
                dest
            } finally {
                conn.disconnect()
            }
        }
    }

    fun canInstallPackages(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.packageManager.canRequestPackageInstalls()
        } else {
            true
        }
    }

    fun openInstallPermissionSettings(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val intent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        }
    }

    fun launchInstaller(context: Context, apkFile: File): Boolean {
        if (!canInstallPackages(context)) return false
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.update_provider",
            apkFile
        )
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        return true
    }

    private fun sha256File(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(32 * 1024)
        file.inputStream().use { input ->
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                digest.update(buf, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
