package com.lokal.music.nativeapp.morneye

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.ZipInputStream

class MorneyePackageError(message: String) : Exception(message)

data class MorneyeAddon(
    val key: String,
    val manifest: JSONObject,
    val enabled: Boolean,
    val repositoryId: String? = null
) {
    val name: String get() = manifest.optString("name", key)
    val displayName: String get() = manifest.optString("displayName", key)
    val version: String get() = manifest.optString("version")
    val description: String get() = manifest.optString("description")
    val permissions: MorneyePermissions get() = MorneyePermissions.fromJson(manifest.optJSONObject("permissions"))
    val types: List<String>
        get() = manifest.optJSONArray("type")?.let { a -> (0 until a.length()).map { a.optString(it) } } ?: emptyList()
    val domains: List<String> get() = permissions.network
    val signedSession: JSONObject? get() = manifest.optJSONObject("signedSession")
    val canSearch: Boolean
        get() = types.contains("metadata_provider") || types.contains("download_provider") ||
            manifest.optJSONObject("urlHandler")?.optBoolean("enabled") == true
    val canDownload: Boolean get() = permissions.file && types.contains("download_provider")

    val settingsSchema: List<JSONObject>
        get() = manifest.optJSONArray("settings")?.let { a ->
            (0 until a.length()).mapNotNull { a.optJSONObject(it) }
        } ?: emptyList()

    val qualityOptions: List<Pair<String, String>>
        get() = manifest.optJSONArray("qualityOptions")?.let { a ->
            (0 until a.length()).mapNotNull { i ->
                val obj = a.optJSONObject(i)
                if (obj != null) {
                    val id = obj.optString("id").ifBlank { obj.optString("value") }
                    val label = obj.optString("label").ifBlank { obj.optString("name").ifBlank { id } }
                    if (id.isNotBlank()) id to label else null
                } else {
                    val s = a.optString(i)
                    if (s.isNotBlank()) s to s else null
                }
            }
        } ?: emptyList()

    val globalActions: List<JSONObject>
        get() = manifest.optJSONArray("globalActions")?.let { a ->
            (0 until a.length()).mapNotNull { a.optJSONObject(it) }
        } ?: emptyList()
}

data class MorneyeAccess(
    val kind: String, // "verification" | "login" | "settings" | "none"
    val ready: Boolean,
    val verified: Boolean,
    val missing: List<String>
) {
    val label: String
        get() = when {
            ready -> "Ready"
            kind == "verification" && !verified -> "Needs verification"
            kind == "login" && !verified -> "Needs login"
            missing.isNotEmpty() -> "Needs ${missing.first()}"
            else -> "Setup required"
        }
}

data class MorneyeRepository(
    val id: String,
    val url: String,
    val name: String,
    val entries: List<JSONObject> = emptyList(),
    val refreshedAt: Long? = null,
    val error: String? = null
) {
    val official: Boolean get() = url == MorneyePackages.OFFICIAL_REGISTRY_URL
}

data class MorneyeCatalogueEntry(
    val repositoryId: String,
    val raw: JSONObject,
    val installed: MorneyeAddon?,
    val compatible: Boolean
) {
    val id: String get() = raw.optString("id").ifBlank { raw.optString("name") }
    val name: String get() = raw.optString("display_name").ifBlank { raw.optString("name").ifBlank { id } }
    val version: String get() = raw.optString("version")
    val description: String get() = raw.optString("description")
    val category: String get() = raw.optString("category")
    val updateAvailable: Boolean
        get() = installed != null && MorneyePackages.compareVersions(version, installed.version) > 0
}

/** A search hit from an add-on. */
data class MorneyeResult(
    val addonKey: String,
    val addonName: String,
    val id: String,
    val title: String,
    val artist: String,
    val album: String?,
    val artworkUrl: String?,
    val durationMs: Long?,
    val quality: String? = null,
    val atmosAvailable: Boolean = false,
    val atmosCodec: String? = null
)

/** Active verification request surfaced to `MainActivity` so auth popups work over any screen. */
data class PendingMorneyeVerification(
    val addon: MorneyeAddon,
    val url: String,
    private val result: CompletableDeferred<Boolean>
) {
    fun complete(verified: Boolean) {
        result.complete(verified)
    }
}

/**
 * Installs, manages repositories, configures, authenticates, searches, and downloads
 * Mornye add-on packages (.sflx / .morneye-ext / .spotiflac-ext).
 */
class MorneyePackages(private val context: Context) {
    private val root = File(context.filesDir, "morneye")
    private val packages = File(root, "packages")
    private val index = File(root, "index.json")
    private val reposFile = File(root, "repos.json")
    private val storage = MorneyeStorage(context)
    private val runtimes = HashMap<String, MorneyeRuntime>()
    private val hosts = HashMap<String, MorneyeHost>()
    private val sessions = HashMap<String, MorneyeSignedSession>()
    private val runtimeLock = Mutex()
    private val autoUpdateLock = Mutex()
    private val verifyPromptLock = Mutex()
    private val rawTrackCache = ConcurrentHashMap<String, JSONObject>()

    private val _pendingVerification = MutableStateFlow<PendingMorneyeVerification?>(null)
    val pendingVerification: StateFlow<PendingMorneyeVerification?> = _pendingVerification.asStateFlow()

    private val _addons = MutableStateFlow<List<MorneyeAddon>>(emptyList())
    val addons: StateFlow<List<MorneyeAddon>> = _addons.asStateFlow()

    private val _repos = MutableStateFlow<List<MorneyeRepository>>(emptyList())
    val repos: StateFlow<List<MorneyeRepository>> = _repos.asStateFlow()

    private val _catalogue = MutableStateFlow<List<MorneyeCatalogueEntry>>(emptyList())
    val catalogue: StateFlow<List<MorneyeCatalogueEntry>> = _catalogue.asStateFlow()

    private val appVersion: String = try {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "3"
    } catch (_: Exception) { "3" }

    init {
        load()
    }

    private fun load() {
        val indexObj = try { JSONObject(index.readText()) } catch (_: Exception) { JSONObject() }
        val enabled = indexObj.optJSONObject("enabled") ?: JSONObject()
        val origins = indexObj.optJSONObject("repoOrigins") ?: JSONObject()
        val found = packages.listFiles { f -> f.isDirectory }.orEmpty().mapNotNull { dir ->
            try {
                val manifest = validateManifest(JSONObject(File(dir, "manifest.json").readText()))
                MorneyeAddon(
                    key = dir.name,
                    manifest = manifest,
                    enabled = enabled.optBoolean(dir.name, true),
                    repositoryId = origins.optString(dir.name).takeIf { it.isNotBlank() }
                )
            } catch (_: Exception) {
                null
            }
        }.sortedBy { it.displayName.lowercase(Locale.US) }
        _addons.value = found
        loadRepos()
        rebuildCatalogue()
    }

    private fun saveIndex() {
        root.mkdirs()
        val enabled = JSONObject()
        val origins = JSONObject()
        _addons.value.forEach {
            enabled.put(it.key, it.enabled)
            if (!it.repositoryId.isNullOrBlank()) origins.put(it.key, it.repositoryId)
        }
        index.writeText(JSONObject().put("enabled", enabled).put("repoOrigins", origins).toString())
    }

    private fun loadRepos() {
        val loaded = ArrayList<MorneyeRepository>()
        try {
            val arr = JSONArray(reposFile.readText())
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val url = o.optString("url")
                if (url.isBlank()) continue
                val entriesArr = o.optJSONArray("entries") ?: JSONArray()
                val entries = (0 until entriesArr.length()).mapNotNull { entriesArr.optJSONObject(it) }
                loaded += MorneyeRepository(
                    id = o.optString("id").ifBlank { sha256Hex(url).take(16) },
                    url = url,
                    name = o.optString("name").ifBlank { if (url == OFFICIAL_REGISTRY_URL) "Mornye official" else Uri.parse(url).host.orEmpty() },
                    entries = entries,
                    refreshedAt = if (o.isNull("refreshedAt")) null else o.optLong("refreshedAt"),
                    error = if (o.isNull("error")) null else o.optString("error").takeIf { it.isNotBlank() }
                )
            }
        } catch (_: Exception) {
            // start with default official repo
        }
        if (loaded.none { it.url == OFFICIAL_REGISTRY_URL }) {
            loaded.add(
                0,
                MorneyeRepository(
                    id = sha256Hex(OFFICIAL_REGISTRY_URL).take(16),
                    url = OFFICIAL_REGISTRY_URL,
                    name = "Mornye official"
                )
            )
            _repos.value = loaded
            saveRepos()
        } else {
            _repos.value = loaded
        }
        syncCompatVersionFromRepos()
    }

    private fun syncCompatVersionFromRepos() {
        for (repo in _repos.value) {
            if (!repo.official) continue
            for (entry in repo.entries) {
                updateCompatVersionAtLeast(entry.optString("min_app_version").ifBlank { null })
            }
        }
    }

    private fun saveRepos() {
        root.mkdirs()
        val arr = JSONArray()
        _repos.value.forEach { r ->
            val entriesArr = JSONArray()
            r.entries.forEach { entriesArr.put(it) }
            arr.put(
                JSONObject()
                    .put("id", r.id)
                    .put("url", r.url)
                    .put("name", r.name)
                    .put("entries", entriesArr)
                    .put("refreshedAt", r.refreshedAt ?: JSONObject.NULL)
                    .put("error", r.error ?: JSONObject.NULL)
            )
        }
        reposFile.writeText(arr.toString())
    }

    private fun rebuildCatalogue() {
        val byName = _addons.value.associateBy { it.name }
        val out = ArrayList<MorneyeCatalogueEntry>()
        for (repo in _repos.value) {
            for (entry in repo.entries) {
                val id = entry.optString("id").ifBlank { entry.optString("name") }
                val compat = areRuntimeFeaturesSupported(entry.optJSONArray("requiredRuntimeFeatures"))
                out += MorneyeCatalogueEntry(
                    repositoryId = repo.id,
                    raw = entry,
                    installed = byName[id],
                    compatible = compat
                )
            }
        }
        _catalogue.value = out
    }

    // ---- repositories --------------------------------------------------------------------

    suspend fun addRepo(rawUrl: String): MorneyeRepository = withContext(Dispatchers.IO) {
        var uri = try { Uri.parse(rawUrl.trim()) } catch (_: Exception) {
            throw MorneyePackageError("Invalid repository URL")
        }
        if (uri.scheme != "https" || !uri.userInfo.isNullOrEmpty() || uri.host.isNullOrBlank()) {
            throw MorneyePackageError("Repository URLs must use HTTPS")
        }
        val path = uri.path.orEmpty()
        if (!path.lowercase(Locale.US).endsWith(".json")) {
            uri = uri.buildUpon().path("${path.trimEnd('/')}/registry.json").build()
        }
        val href = uri.buildUpon().fragment(null).build().toString()
        val id = sha256Hex(href).take(16)
        if (_repos.value.none { it.id == id }) {
            _repos.value = _repos.value + MorneyeRepository(id = id, url = href, name = uri.host.orEmpty())
            saveRepos()
        }
        refreshRepo(id)
        _repos.value.first { it.id == id }
    }

    fun removeRepo(id: String) {
        _repos.value = _repos.value.filter { it.id != id || it.official }
        saveRepos()
        rebuildCatalogue()
    }

    suspend fun refreshAllRepos() = withContext(Dispatchers.IO) {
        for (repo in _repos.value) {
            try { refreshRepo(repo.id) } catch (_: Throwable) {}
        }
        runCatching { autoUpdateInstalledAddons() }
    }

    suspend fun autoUpdateInstalledAddons(): Int = withContext(Dispatchers.IO) {
        autoUpdateLock.withLock {
            val candidates = _catalogue.value.filter {
                it.installed != null && it.compatible && it.updateAvailable
            }
            var updated = 0
            for (entry in candidates) {
                val ok = runCatching { installFromRepo(entry.repositoryId, entry.id) }.isSuccess
                if (ok) updated++
            }
            updated
        }
    }

    suspend fun syncAndAutoUpdateIfStale(maxAgeMs: Long = 6L * 60L * 60L * 1000L) = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val stale = _repos.value.any { it.refreshedAt == null || (now - it.refreshedAt) > maxAgeMs }
        if (stale) {
            refreshAllRepos()
        }
    }

    suspend fun refreshRepo(id: String): List<MorneyeCatalogueEntry> = withContext(Dispatchers.IO) {
        val repo = _repos.value.firstOrNull { it.id == id }
            ?: throw MorneyePackageError("Repository not found")
        try {
            val bytes = downloadDocument(repo.url, 2 * 1024 * 1024)
            val indexObj = JSONObject(String(bytes, Charsets.UTF_8))
            val extList = indexObj.optJSONArray("extensions")
            if (indexObj.optInt("version", -1) != 1 || extList == null || extList.length() > 2000) {
                throw MorneyePackageError("Invalid Morneye registry")
            }
            val parsedEntries = ArrayList<JSONObject>()
            val seenIds = HashSet<String>()
            for (i in 0 until extList.length()) {
                val e = extList.optJSONObject(i) ?: continue
                val cat = e.optString("category")
                if (cat != "download" && cat != "integration") continue
                val extId = e.optString("id").ifBlank { e.optString("name") }
                val sha = e.optString("sha256")
                val dlUrl = e.optString("download_url")
                val valid = Regex("^[a-z0-9][a-z0-9_-]{0,99}$").matches(extId) &&
                    e.optString("version").isNotBlank() &&
                    Regex("^[a-fA-F0-9]{64}$").matches(sha) &&
                    try { Uri.parse(dlUrl).scheme == "https" } catch (_: Exception) { false }
                if (!valid) {
                    if (cat == "download") throw MorneyePackageError("Invalid registry package entry: $extId")
                    continue
                }
                if (!seenIds.add(extId)) continue
                parsedEntries += JSONObject(e.toString()).put("id", extId)
            }
            val rawTitle = indexObj.optString("name").replace(Regex("[\\u0000-\\u001f]"), "").trim()
            val updatedName = if (!repo.official && rawTitle.isNotEmpty()) rawTitle.take(80) else repo.name
            _repos.value = _repos.value.map {
                if (it.id == id) it.copy(name = updatedName, entries = parsedEntries, refreshedAt = System.currentTimeMillis(), error = null)
                else it
            }
            saveRepos()
            syncCompatVersionFromRepos()
            rebuildCatalogue()
        } catch (e: Throwable) {
            _repos.value = _repos.value.map {
                if (it.id == id) it.copy(error = e.message ?: "Refresh failed") else it
            }
            saveRepos()
            throw e
        }
        _catalogue.value.filter { it.repositoryId == id }
    }

    suspend fun installFromRepo(repositoryId: String, entryId: String): MorneyeAddon = withContext(Dispatchers.IO) {
        val entry = _catalogue.value.firstOrNull { it.repositoryId == repositoryId && it.id == entryId }
            ?: throw MorneyePackageError("Package not found in this repository")
        val dlUrl = entry.raw.optString("download_url")
        val path = try { Uri.parse(dlUrl).path.orEmpty() } catch (_: Exception) { "" }
        if (!isPackageFileName(path)) {
            throw MorneyePackageError("Choose a .sflx, .spotiflac-ext or .morneye-ext package")
        }
        val bytes = downloadDocument(dlUrl, 32 * 1024 * 1024)
        val digest = sha256Hex(bytes)
        val expectedSha = entry.raw.optString("sha256").lowercase(Locale.US)
        if (digest != expectedSha) {
            throw MorneyePackageError("Package SHA-256 does not match its repository")
        }
        installBytes(bytes, expectedId = entry.id, expectedVersion = entry.version, repositoryId = repositoryId)
    }

    private fun downloadDocument(urlStr: String, maxBytes: Int): ByteArray {
        val uri = Uri.parse(urlStr)
        val host = uri.host ?: throw MorneyePackageError("Invalid URL host")
        val perms = MorneyePermissions(network = listOf(host), storage = false, file = false, allowHttp = false)
        var current = MorneyeNetwork.validate(urlStr, perms)
        var redirects = 0
        while (true) {
            val conn = (current.openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 15_000
                readTimeout = 30_000
                setRequestProperty("User-Agent", "Lokal/$appVersion Morneye-compatible/${currentCompatVersion()}")
            }
            val status = conn.responseCode
            if (status in 300..399 && conn.getHeaderField("Location") != null) {
                if (++redirects > 5) { conn.disconnect(); throw MorneyePackageError("Too many redirects") }
                val next = URI(current.toString()).resolve(conn.getHeaderField("Location")).toString()
                val nextHost = Uri.parse(next).host ?: throw MorneyePackageError("Invalid redirect host")
                val nextPerms = MorneyePermissions(network = listOf(nextHost), storage = false, file = false, allowHttp = false)
                current = MorneyeNetwork.validate(next, nextPerms)
                conn.disconnect()
                continue
            }
            if (status !in 200..299) {
                conn.disconnect()
                throw MorneyePackageError("Download returned HTTP $status")
            }
            val bytes = conn.inputStream.use { readLimited(it, maxBytes) }
            conn.disconnect()
            return bytes
        }
    }

    // ---- install -------------------------------------------------------------------------

    suspend fun install(uri: Uri): MorneyeAddon = withContext(Dispatchers.IO) {
        val bytes = context.contentResolver.openInputStream(uri)?.use { readLimited(it, 32 * 1024 * 1024) }
            ?: throw MorneyePackageError("Could not open that file")
        installBytes(bytes)
    }

    private suspend fun installBytes(
        bytes: ByteArray,
        expectedId: String? = null,
        expectedVersion: String? = null,
        repositoryId: String? = null
    ): MorneyeAddon {
        val files = unzip(bytes)
        val manifestBytes = files["manifest.json"]
        val codeBytes = files["index.js"]
        if (manifestBytes == null || codeBytes == null) {
            throw MorneyePackageError("A Morneye package needs manifest.json and index.js at its root")
        }
        if (codeBytes.size > 8 * 1024 * 1024) throw MorneyePackageError("Addon script exceeds 8 MB")
        val manifest = validateManifest(
            try { JSONObject(String(manifestBytes, Charsets.UTF_8)) } catch (_: Exception) {
                throw MorneyePackageError("Invalid Morneye package manifest")
            }
        )
        val key = manifest.getString("name")
        if (expectedId != null && key != expectedId) {
            throw MorneyePackageError("Package identity does not match its registry entry")
        }
        if (expectedVersion != null && manifest.optString("version") != expectedVersion) {
            throw MorneyePackageError("Package version does not match its registry entry")
        }
        val previous = _addons.value.firstOrNull { it.key == key }
        if (previous != null && compareVersions(manifest.optString("version"), previous.version) < 0) {
            throw MorneyePackageError("Cannot downgrade an installed addon")
        }
        val dir = File(packages, key)
        val staging = File(packages, ".staging-$key").also { it.deleteRecursively(); it.mkdirs() }
        files.forEach { (name, data) ->
            val target = File(staging, name)
            if (!target.canonicalPath.startsWith(staging.canonicalPath + File.separator)) {
                throw MorneyePackageError("Addon package contains an unsafe archive path")
            }
            target.parentFile?.mkdirs()
            target.writeBytes(data)
        }
        runtimeLock.withLock {
            runtimes.remove(key)?.close()
            hosts.remove(key)
            sessions.remove(key)
        }
        dir.deleteRecursively()
        if (!staging.renameTo(dir)) throw MorneyePackageError("Could not store the add-on")
        val addon = MorneyeAddon(key, manifest, previous?.enabled ?: true, repositoryId ?: previous?.repositoryId)
        _addons.value = (_addons.value.filter { it.key != key } + addon).sortedBy { it.displayName.lowercase(Locale.US) }
        saveIndex()
        rebuildCatalogue()
        return addon
    }

    fun setEnabled(key: String, enabled: Boolean) {
        _addons.value = _addons.value.map { if (it.key == key) it.copy(enabled = enabled) else it }
        saveIndex()
        if (!enabled) runtimes.remove(key)?.close()
    }

    suspend fun uninstall(key: String) = withContext(Dispatchers.IO) {
        runtimeLock.withLock {
            runtimes.remove(key)?.close()
            hosts.remove(key)
            sessions.remove(key)
        }
        File(packages, key).deleteRecursively()
        storage.delete(key)
        _addons.value = _addons.value.filter { it.key != key }
        saveIndex()
        rebuildCatalogue()
    }

    // ---- settings, quality, access, auth & actions --------------------------------------

    fun getSettings(key: String): JSONObject {
        val addon = _addons.value.firstOrNull { it.key == key } ?: return JSONObject()
        return settings(addon)
    }

    fun saveSettings(key: String, values: JSONObject) {
        val current = storage.read(key, "settings")
        values.keys().forEach { k ->
            if (values.isNull(k)) current.remove(k) else current.put(k, values.get(k))
        }
        storage.write(key, "settings", current)
        // Restart runtime on next call so updated settings apply cleanly
        runtimes.remove(key)?.close()
    }

    fun getQuality(key: String): String {
        val addon = _addons.value.firstOrNull { it.key == key } ?: return ""
        val s = settings(addon)
        return s.optString("quality").ifBlank {
            addon.qualityOptions.firstOrNull()?.first.orEmpty()
        }
    }

    fun setQuality(key: String, quality: String) {
        val current = storage.read(key, "settings")
        current.put("quality", quality)
        storage.write(key, "settings", current)
    }

    private fun settings(addon: MorneyeAddon): JSONObject {
        val values = JSONObject()
        val schema = addon.manifest.optJSONArray("settings")
        if (schema != null) for (i in 0 until schema.length()) {
            val field = schema.optJSONObject(i) ?: continue
            if (field.has("default") && field.has("key")) values.put(field.getString("key"), field.get("default"))
        }
        val saved = storage.read(addon.key, "settings")
        saved.keys().forEach { values.put(it, saved.get(it)) }
        return values
    }

    private fun sessionFor(addon: MorneyeAddon): MorneyeSignedSession? {
        val cfg = addon.signedSession ?: return null
        return sessions.getOrPut(addon.key) {
            MorneyeSignedSession(cfg, storage, addon.permissions, appVersion, addon.key)
        }
    }

    fun accessStatus(addon: MorneyeAddon): MorneyeAccess {
        val values = settings(addon)
        val missing = addon.settingsSchema.mapNotNull { field ->
            val required = field.optBoolean("required")
            val type = field.optString("type")
            val k = field.optString("key")
            if (required && type != "button" && k.isNotBlank() && values.optString(k).isBlank()) {
                field.optString("label").ifBlank { k }
            } else null
        }
        if (addon.signedSession != null) {
            val verified = try { sessionFor(addon)?.isReady() == true } catch (_: Exception) { false }
            return MorneyeAccess("verification", ready = verified && missing.isEmpty(), verified = verified, missing = missing)
        }
        val hasLoginAction = addon.globalActions.any { item ->
            val hay = "${item.optString("action")} ${item.optString("label")}"
            Regex("log\\s*in|sign\\s*in|connect|auth|account", RegexOption.IGNORE_CASE).containsMatchIn(hay)
        }
        if (hasLoginAction) {
            val auth = try { storage.read(addon.key, "auth") } catch (_: Exception) { JSONObject() }
            val hasTokens = auth.optString("access_token").isNotBlank() ||
                auth.optString("refresh_token").isNotBlank() ||
                auth.optString("code").isNotBlank()
            val hasCreds = try { storage.read(addon.key, "credentials").length() > 0 } catch (_: Exception) { false }
            val verified = hasTokens || hasCreds
            return MorneyeAccess("login", ready = verified && missing.isEmpty(), verified = verified, missing = missing)
        }
        return MorneyeAccess(
            kind = if (missing.isEmpty()) "none" else "settings",
            ready = missing.isEmpty(),
            verified = true,
            missing = missing
        )
    }

    suspend fun verify(key: String): String? {
        val addon = _addons.value.firstOrNull { it.key == key }
            ?: throw MorneyePackageError("This addon is not installed")
        val session = sessionFor(addon)
        if (session != null) {
            val ready = session.bootstrap()
            if (ready) return null
            return session.status().optString("auth_url").takeIf { it.isNotBlank() }
        }
        val auth = storage.read(key, "auth")
        return auth.optJSONObject("pending")?.optString("url")?.takeIf { it.isNotBlank() }
    }

    fun isAuthCallback(key: String, url: String): Boolean {
        val addon = _addons.value.firstOrNull { it.key == key } ?: return false
        val session = sessions[key] ?: sessionFor(addon)
        if (session != null && session.status().optBoolean("verification_required")) {
            if (session.isCallback(url)) return true
        }
        val auth = try { storage.read(key, "auth") } catch (_: Exception) { return false }
        val callback = auth.optJSONObject("pending")?.optString("callback").orEmpty()
        if (callback.isBlank()) return false
        val expected = try { Uri.parse(callback) } catch (_: Exception) { return false }
        val actual = try { Uri.parse(url) } catch (_: Exception) { return false }
        return actual.scheme == expected.scheme &&
            actual.authority == expected.authority &&
            actual.path == expected.path
    }

    suspend fun handleAuthCallback(key: String, rawUrl: String): JSONObject {
        val addon = _addons.value.firstOrNull { it.key == key }
            ?: throw MorneyePackageError("This addon is not installed")
        val session = sessions[key] ?: sessionFor(addon)
        if (session != null && session.isCallback(rawUrl)) {
            return session.callback(rawUrl)
        }
        val auth = storage.read(key, "auth")
        val pending = auth.optJSONObject("pending")
            ?: throw MorneyePackageError("Invalid or expired OAuth callback")
        val createdAt = pending.optLong("createdAt", 0L)
        val uri = Uri.parse(rawUrl)
        if (System.currentTimeMillis() - createdAt > 180_000L ||
            uri.getQueryParameter("state") != pending.optString("state")
        ) {
            throw MorneyePackageError("Invalid or expired OAuth callback")
        }
        auth.put("code", uri.getQueryParameter("code").orEmpty())
        auth.remove("pending")
        storage.write(key, "auth", auth)
        return JSONObject().put("success", true)
    }

    suspend fun logout(key: String) {
        val addon = _addons.value.firstOrNull { it.key == key } ?: return
        sessionFor(addon)?.clear()
        try {
            runtimes[key]?.takeIf { !it.closed && it.methods.contains("clearAuth") }?.invoke("clearAuth", JSONArray())
        } catch (_: Throwable) {}
        storage.write(key, "auth", JSONObject())
        storage.write(key, "credentials", JSONObject())
    }

    suspend fun invokeAction(key: String, action: String, input: Any? = null): JSONObject {
        val rt = runtime(key)
        val args = JSONArray().apply { if (input != null) put(input) }
        val res = rt.invoke(action, args, 30_000L)
        return when (res) {
            is JSONObject -> res.optJSONObject("result") ?: res
            else -> JSONObject().put("success", true).put("value", res ?: JSONObject.NULL)
        }
    }

    // ---- running -------------------------------------------------------------------------

    private suspend fun runtime(key: String, heapMb: Int = 64): MorneyeRuntime = runtimeLock.withLock {
        val addon = _addons.value.firstOrNull { it.key == key }
        if (addon == null || !addon.enabled) throw MorneyePackageError("This addon is not installed or is turned off")
        if (heapMb <= 64) {
            runtimes[key]?.takeIf { !it.closed }?.let { return@withLock it }
        }
        val code = withContext(Dispatchers.IO) { File(File(packages, key), "index.js").readText() }
        val bootstrap = withContext(Dispatchers.IO) { context.assets.open("morneye_bootstrap.js").bufferedReader().use { it.readText() } }
        val config = JSONObject()
            .put("permissions", addon.manifest.optJSONObject("permissions") ?: JSONObject())
            .put("signedSession", addon.manifest.opt("signedSession") ?: JSONObject.NULL)
            .put("settings", settings(addon))
            .put("rawFfmpeg", addon.manifest.optJSONObject("capabilities")?.opt("rawFfmpeg") ?: JSONObject.NULL)
            .put("heapMb", heapMb.coerceIn(64, 256))
        val session = sessionFor(addon)
        val host = MorneyeHost(
            context = context,
            addonKey = key,
            permissions = addon.permissions,
            storage = storage,
            appVersion = appVersion,
            workDir = File(context.cacheDir, "morneye/work/$key"),
            session = session
        )
        if (heapMb <= 64) hosts[key] = host
        val started = MorneyeRuntime.start(code, bootstrap, config, host)
        if (heapMb <= 64) runtimes[key] = started
        if (started.methods.contains("initialize")) started.invoke("initialize", JSONArray().put(settings(addon)))
        started
    }

    private fun sniffAudioExtension(file: File): String {
        return try {
            val header = ByteArray(12)
            val n = file.inputStream().use { it.read(header) }
            when {
                n >= 4 && header[0] == 'f'.code.toByte() && header[1] == 'L'.code.toByte() &&
                    header[2] == 'a'.code.toByte() && header[3] == 'C'.code.toByte() -> ".flac"
                n >= 8 && header[4] == 'f'.code.toByte() && header[5] == 't'.code.toByte() &&
                    header[6] == 'y'.code.toByte() && header[7] == 'p'.code.toByte() -> ".m4a"
                n >= 4 && header[0] == 'O'.code.toByte() && header[1] == 'g'.code.toByte() &&
                    header[2] == 'g'.code.toByte() && header[3] == 'S'.code.toByte() -> ".ogg"
                n >= 3 && header[0] == 'I'.code.toByte() && header[1] == 'D'.code.toByte() &&
                    header[2] == '3'.code.toByte() -> ".mp3"
                n >= 2 && (header[0].toInt() and 0xFF) == 0xFF && (header[1].toInt() and 0xE0) == 0xE0 -> ".mp3"
                else -> ".flac"
            }
        } catch (_: Throwable) { ".flac" }
    }

    /**
     * Ensures [addonKey] is ready/verified. When [allowPrompt] is true (interactive taps),
     * automatically opens the verification dialog over the active screen and awaits completion.
     */
    suspend fun ensureVerified(addonKey: String, allowPrompt: Boolean = true): Boolean {
        val addon = _addons.value.firstOrNull { it.key == addonKey && it.enabled } ?: return false
        if (accessStatus(addon).ready) return true
        if (!allowPrompt) return false
        return verifyPromptLock.withLock {
            val fresh = _addons.value.firstOrNull { it.key == addonKey && it.enabled } ?: return@withLock false
            if (accessStatus(fresh).ready) return@withLock true
            val url = try { verify(addonKey) } catch (_: Throwable) { null }
            if (url.isNullOrBlank()) return@withLock accessStatus(fresh).ready
            val deferred = CompletableDeferred<Boolean>()
            _pendingVerification.value = PendingMorneyeVerification(fresh, url, deferred)
            try {
                deferred.await() && accessStatus(fresh).ready
            } finally {
                _pendingVerification.value = null
            }
        }
    }

    private fun isVerificationError(msg: String?): Boolean {
        if (msg.isNullOrBlank()) return false
        val l = msg.lowercase(Locale.US)
        return l.contains("verify_required") || l.contains("verification") ||
            l.contains("needs login") || l.contains("http 428") || l.contains("status 428") ||
            l.contains("http 401") || l.contains("status 401") || l.contains("unauthorized")
    }

    /**
     * Resolves one search hit to a local audio file: verify (auto-popup when interactive) →
     * getTrack → checkAvailability → download. Retries once after verification if the gateway
     * responds with 401/428/VERIFY_REQUIRED.
     */
    suspend fun fetch(
        hit: MorneyeResult,
        preferAtmos: Boolean = false,
        allowPrompt: Boolean = true,
        onProgress: (Long, Long) -> Unit = { _, _ -> }
    ): File {
        val addon = _addons.value.firstOrNull { it.key == hit.addonKey && it.enabled }
            ?: throw MorneyePackageError("This addon is not installed or is turned off")
        if (!addon.permissions.file) {
            throw MorneyePackageError("${addon.displayName} has no file permission, so it cannot download")
        }
        if (!accessStatus(addon).ready) {
            if (!ensureVerified(addon.key, allowPrompt)) {
                throw MorneyePackageError("${addon.displayName} needs verification before playback.")
            }
        }
        return try {
            fetchInternal(addon, hit, preferAtmos, onProgress)
        } catch (e: Throwable) {
            val shouldPrompt = isVerificationError(e.message) || !accessStatus(addon).ready
            if (allowPrompt && shouldPrompt && ensureVerified(addon.key, allowPrompt = true)) {
                fetchInternal(addon, hit, preferAtmos, onProgress)
            } else {
                throw e
            }
        }
    }

    private suspend fun fetchInternal(
        addon: MorneyeAddon,
        hit: MorneyeResult,
        preferAtmos: Boolean,
        onProgress: (Long, Long) -> Unit
    ): File {
        // Isolated 256 MiB worker for downloads (prevents QuickJS OOM during segment decryption)
        val dlRt = runtime(addon.key, heapMb = 256)
        if (!dlRt.methods.contains("download")) {
            dlRt.close()
            throw MorneyePackageError("${addon.displayName} cannot download tracks")
        }
        var track = JSONObject()
        rawTrackCache["${addon.key}:${hit.id}"]?.let { cached ->
            track = JSONObject(cached.toString())
        }
        if (track.length() == 0 && dlRt.methods.contains("getTrack")) {
            (dlRt.invoke("getTrack", JSONArray().put(hit.id)) as? JSONObject)?.let { track = it }
        }
        if (track.length() == 0) {
            track.put("id", hit.id)
                .put("name", hit.title)
                .put("artists", hit.artist)
                .put("album_name", hit.album ?: "")
                .put("duration_ms", hit.durationMs ?: 0)
        } else {
            if (track.optString("name").isBlank()) track.put("name", hit.title)
            if (track.optString("artists").isBlank()) track.put("artists", hit.artist)
            if (track.optLong("duration_ms", 0L) <= 0L && (hit.durationMs ?: 0L) > 0L) {
                track.put("duration_ms", hit.durationMs)
            }
        }
        val providerKey = addon.name.lowercase(Locale.US).removeSuffix("-web")
        val providerIdField = "${providerKey}_id"
        if (!track.has(providerIdField) || track.isNull(providerIdField) || track.optString(providerIdField).isBlank()) {
            track.put(providerIdField, hit.id)
        }
        var trackId = hit.id
        var preparedContext: Any? = null
        if (dlRt.methods.contains("checkAvailability")) {
            val options = JSONObject()
                .put("track", track)
                .put("duration_ms", track.opt("duration_ms") ?: 0)
                .put(providerIdField, hit.id)
            for (idKey in listOf("spotify_id", "deezer_id", "qobuz_id", "tidal_id", "amazon_id", "isrc")) {
                if (!track.isNull(idKey)) {
                    track.optString(idKey).takeIf { it.isNotBlank() && it != "null" }?.let { options.put(idKey, it) }
                }
            }
            var ok = dlRt.invoke(
                "checkAvailability",
                JSONArray().put(track.optString("isrc")).put(track.optString("name")).put(track.optString("artists")).put(options),
                25_000
            ) as? JSONObject
            if ((ok == null || !ok.optBoolean("available")) && dlRt.methods.contains("enrichTrack")) {
                (dlRt.invoke("enrichTrack", JSONArray().put(track), 20_000) as? JSONObject)?.let { enriched ->
                    enriched.keys().forEach { k ->
                        val v = enriched.opt(k)
                        if (v != null && v !== JSONObject.NULL && v.toString().isNotBlank() && v != 0) {
                            track.put(k, v)
                        }
                    }
                    options.put("track", track)
                    for (idKey in listOf("spotify_id", "deezer_id", "qobuz_id", "tidal_id", "amazon_id", "isrc")) {
                        if (!track.isNull(idKey)) {
                            track.optString(idKey).takeIf { it.isNotBlank() && it != "null" }?.let { options.put(idKey, it) }
                        }
                    }
                    ok = dlRt.invoke(
                        "checkAvailability",
                        JSONArray().put(track.optString("isrc")).put(track.optString("name")).put(track.optString("artists")).put(options),
                        25_000
                    ) as? JSONObject
                }
            }
            if (ok == null || !ok.optBoolean("available")) {
                val reason = ok?.optString("reason")?.takeIf { it.isNotBlank() } ?: "The addon cannot provide this track"
                com.lokal.music.nativeapp.core.LokalDiagnostics.warn(
                    "Stream",
                    "Mornye checkAvailability(${addon.displayName}/${hit.id}) unavailable: $reason"
                )
                dlRt.close()
                throw MorneyePackageError(reason)
            }
            trackId = ok!!.optString("track_id").ifBlank { ok!!.optString("trackId") }.ifBlank { hit.id }
            preparedContext = ok!!.opt("preparedContext")
        }
        var quality = getQuality(addon.key)
        if (preferAtmos && hit.atmosAvailable && com.lokal.music.nativeapp.audio.LokalAtmos.capabilities().available) {
            val atmosOpt = addon.qualityOptions.firstOrNull { (id, label) ->
                val hay = "$id $label".uppercase(Locale.US)
                hay.contains("ATMOS") || hay.contains("EC3") || hay.contains("EAC3") || hay.contains("JOC")
            }?.first
            if (!atmosOpt.isNullOrBlank()) quality = atmosOpt
        }
        val dir = File(context.cacheDir, "morneye/work/${addon.key}/${System.currentTimeMillis()}")
        dir.mkdirs()
        val out = File(dir, "audio.bin")
        val dlOpts = JSONObject()
            .put("resolutionTimeoutMs", 60000)
            .put("track_id", trackId)
            .put("track_name", track.optString("name").ifBlank { hit.title })
            .put("artist_name", track.optString("artists").ifBlank { hit.artist })
            .put("album_name", track.optString("album_name").ifBlank { hit.album.orEmpty() })
            .put("duration_ms", track.optLong("duration_ms", hit.durationMs ?: 0L))
            .put("quality", quality)
        for (idKey in listOf("spotify_id", "deezer_id", "qobuz_id", "tidal_id", "amazon_id", "isrc")) {
            if (!track.isNull(idKey)) {
                track.optString(idKey).takeIf { it.isNotBlank() && it != "null" }?.let { dlOpts.put(idKey, it) }
            }
        }
        if (preparedContext != null && preparedContext !== JSONObject.NULL) {
            dlOpts.put("preparedContext", preparedContext)
        }
        try {
            val result = dlRt.invoke(
                "download",
                JSONArray().put(trackId).put(quality).put(out.path).put(dlOpts),
                30 * 60_000L
            ) as? JSONObject
            if (result == null || !result.optBoolean("success")) {
                val errMsg = result?.optString("error_message")?.takeIf { it.isNotBlank() }
                    ?: result?.optString("error")?.takeIf { it.isNotBlank() } ?: "The addon download failed"
                com.lokal.music.nativeapp.core.LokalDiagnostics.warn(
                    "Stream",
                    "Mornye download(${addon.displayName}/${hit.id}, q=$quality) failed: $errMsg"
                )
                throw MorneyePackageError(errMsg)
            }
            val needsFfmpeg = result.optBoolean("requires_ffmpeg") ||
                ((result.has("decryption") || result.optString("decryption_key").isNotBlank()) &&
                    !result.optBoolean("transformed") && !result.optBoolean("decrypted"))
            if (needsFfmpeg) {
                throw MorneyePackageError("This track requires FFmpeg decryption, which is not bundled in this native build yet.")
            }
            val path = listOf("file_path", "filePath", "path").map { result.optString(it) }.firstOrNull { it.isNotBlank() } ?: out.path
            var file = File(path).canonicalFile
            val base = File(context.cacheDir, "morneye/work/${addon.key}").canonicalFile
            if (!file.path.startsWith(base.path + File.separator) || !file.isFile || file.length() == 0L) {
                throw MorneyePackageError("The addon produced no usable file")
            }
            if (file.extension.equals("bin", true) || file.extension.isBlank()) {
                val ext = sniffAudioExtension(file)
                val renamed = File(file.parentFile, "audio$ext")
                if (file.renameTo(renamed)) file = renamed
            }
            return file
        } finally {
            dlRt.close()
        }
    }

    /** Searches every enabled add-on in parallel; one add-on's failure or timeout never hides or blocks the others. */
    suspend fun search(query: String, limit: Int = 20, allowPrompt: Boolean = false): List<MorneyeResult> {
        val enabled = _addons.value.filter { it.enabled }
        if (enabled.isEmpty()) return emptyList()
        return coroutineScope {
            enabled.map { addon ->
                async(Dispatchers.IO) {
                    try {
                        withTimeoutOrNull(12_000L) {
                            searchOne(addon, query, limit)
                        } ?: run {
                            com.lokal.music.nativeapp.core.LokalDiagnostics.warn(
                                "Stream",
                                "Mornye search(${addon.displayName}) timed out after 12s"
                            )
                            emptyList()
                        }
                    } catch (e: Throwable) {
                        val msg = e.message ?: e.javaClass.simpleName
                        if (allowPrompt && isVerificationError(msg) && ensureVerified(addon.key, allowPrompt = true)) {
                            try {
                                withTimeoutOrNull(12_000L) { searchOne(addon, query, limit) } ?: emptyList()
                            } catch (retryErr: Throwable) {
                                com.lokal.music.nativeapp.core.LokalDiagnostics.warn(
                                    "Stream",
                                    "Mornye search retry(${addon.displayName}) failed: ${retryErr.message ?: retryErr.javaClass.simpleName}"
                                )
                                emptyList()
                            }
                        } else {
                            com.lokal.music.nativeapp.core.LokalDiagnostics.warn(
                                "Stream",
                                "Mornye search(${addon.displayName}) failed: $msg"
                            )
                            emptyList()
                        }
                    }
                }
            }.awaitAll().flatten()
        }
    }

    private suspend fun searchOne(addon: MorneyeAddon, query: String, limit: Int): List<MorneyeResult> {
        val rt = runtime(addon.key)
        val handler = addon.manifest.optJSONObject("urlHandler")
        val raw: Any? = when {
            handler?.optBoolean("enabled") == true && Regex("^[a-z]+:", RegexOption.IGNORE_CASE).containsMatchIn(query) && rt.methods.contains("handleUrl") ->
                rt.invoke("handleUrl", JSONArray().put(query))
            rt.methods.contains("searchTracks") -> rt.invoke("searchTracks", JSONArray().put(query).put(limit))
            rt.methods.contains("customSearch") -> {
                val filterArr = addon.manifest.optJSONObject("searchBehavior")?.optJSONArray("filters")
                val preferredFilter = buildList {
                    if (filterArr != null) {
                        for (i in 0 until filterArr.length()) {
                            val f = filterArr.optString(i).ifBlank { filterArr.optJSONObject(i)?.optString("id").orEmpty() }
                            if (f.isNotBlank()) add(f)
                        }
                    }
                }.firstOrNull { it.equals("tracks", true) || it.equals("songs", true) } ?: "tracks"
                rt.invoke(
                    "customSearch",
                    JSONArray().put(query).put(JSONObject().put("limit", limit).put("filter", preferredFilter))
                )
            }
            else -> null
        }
        val list: JSONArray = when (raw) {
            is JSONArray -> raw
            is JSONObject -> raw.optJSONArray("tracks")
                ?: raw.optJSONObject("album")?.optJSONArray("tracks")
                ?: raw.optJSONObject("artist")?.optJSONArray("top_tracks")
                ?: raw.optJSONObject("track")?.let { JSONArray().put(it) }
                ?: JSONArray()
            else -> JSONArray()
        }
        val isAmazon = addon.name.lowercase(Locale.US).startsWith("amazon")
        val amazonIndex = HashMap<String, Int>()
        val results = ArrayList<MorneyeResult>()
        for (i in 0 until list.length()) {
            val t = list.optJSONObject(i) ?: continue
            val id = t.opt("id")?.toString()?.takeIf { it.isNotBlank() && it != "null" } ?: continue
            val title = t.optString("name").ifBlank { t.optString("title") }
            if (title.isBlank()) continue
            val itemType = if (t.isNull("item_type")) "" else t.optString("item_type").trim().lowercase(Locale.US)
            if (itemType.isNotEmpty() && itemType != "track" && itemType != "song") continue
            val artist = when (val a = t.opt("artists") ?: t.opt("artist")) {
                is String -> a
                is JSONArray -> (0 until a.length()).joinToString(", ") { idx -> a.opt(idx).let { v -> (v as? JSONObject)?.optString("name") ?: v.toString() } }
                is JSONObject -> a.optString("name")
                else -> ""
            }
            val album = when (val a = t.opt("album")) {
                is String -> a
                is JSONObject -> a.optString("name").ifBlank { a.optString("title") }
                else -> t.optString("album_name").ifBlank { null }
            }?.takeIf { it.isNotBlank() && it != "null" }
            val duration = (t.opt("duration_ms") as? Number)?.toLong()
                ?: (t.opt("duration") as? Number)?.toLong()?.let { if (it < 100_000) it * 1000 else it }
            val quality = t.optString("quality").takeIf { it.isNotBlank() && it != "null" }
            val audioModes = (t.optJSONArray("audioModes") ?: t.optJSONArray("audio_modes"))?.let { arr ->
                (0 until arr.length()).map { arr.optString(it).uppercase(Locale.US) }
            } ?: emptyList()
            val codecStr = (t.optString("codec").ifBlank { t.optString("audio_codec") }).lowercase(Locale.US)
            val atmosFlag = t.optBoolean("atmos_available") || t.optBoolean("atmosAvailable") ||
                t.optBoolean("dolby_atmos") || t.optBoolean("is_atmos") ||
                audioModes.any { it.contains("DOLBY_ATMOS") || it == "ATMOS" } ||
                codecStr in setOf("eac3-joc", "ec-3", "eac3", "ac4")
            val atmosCodec = when {
                codecStr.contains("ac4") -> "ac4"
                atmosFlag -> "eac3-joc"
                else -> null
            }
            rawTrackCache["${addon.key}:$id"] = JSONObject(t.toString())
            if (isAmazon) {
                val prevIdx = amazonIndex[id]
                if (prevIdx != null) {
                    val prev = results[prevIdx]
                    if (atmosFlag && !prev.atmosAvailable) {
                        results[prevIdx] = prev.copy(atmosAvailable = true, atmosCodec = atmosCodec)
                    }
                    continue
                }
                amazonIndex[id] = results.size
            }
            results += MorneyeResult(
                addon.key, addon.displayName, id, title, artist, album, artwork(t), duration,
                quality, atmosAvailable = atmosFlag, atmosCodec = atmosCodec
            )
        }
        return results
    }

    private fun upgradeArtworkUrl(raw: String): String {
        var u = raw.trim()
        // Apple / iTunes artwork thumbnails
        u = u.replace(Regex("""/\d{2,3}x\d{2,3}(bb|cc|sr)?\."""), "/1200x1200bb.")
        // Amazon Music thumbnails (._SL120_., ._SX120_., ._SS120_., ._SR120,120_.)
        u = u.replace(Regex("""\._S[XYLSR]\d+(?:,\d+)?_"""), "._SL1200_")
        return u
    }

    private fun bestImageFromArray(arr: JSONArray): String? {
        var bestUrl: String? = null
        var bestArea = -1L
        for (i in 0 until arr.length()) {
            val item = arr.opt(i)
            val url: String?
            val area: Long
            if (item is JSONObject) {
                url = item.optString("url").takeIf { it.startsWith("http") }
                val w = item.optLong("width", 0L).coerceAtLeast(0L)
                val h = item.optLong("height", 0L).coerceAtLeast(0L)
                area = if (w > 0 && h > 0) w * h else maxOf(w, h)
            } else {
                url = item?.toString()?.takeIf { it.startsWith("http") }
                area = 0L
            }
            if (url != null && (bestUrl == null || area > bestArea)) {
                bestUrl = url
                bestArea = area
            }
        }
        return bestUrl?.let(::upgradeArtworkUrl)
    }

    private fun artwork(track: JSONObject): String? {
        for (key in listOf("images", "image", "cover_art", "cover_url", "coverUrl", "artwork_url", "artworkUrl", "thumbnail", "album_art", "albumArt")) {
            when (val v = track.opt(key)) {
                is String -> if (v.startsWith("http")) return upgradeArtworkUrl(v)
                is JSONArray -> bestImageFromArray(v)?.let { return it }
            }
        }
        (track.opt("album") as? JSONObject)?.let { album ->
            for (key in listOf("images", "image", "cover_art", "cover_url")) {
                when (val v = album.opt(key)) {
                    is String -> if (v.startsWith("http")) return upgradeArtworkUrl(v)
                    is JSONArray -> bestImageFromArray(v)?.let { return it }
                }
            }
        }
        return null
    }

    // ---- package checks ------------------------------------------------------------------

    private fun readLimited(stream: java.io.InputStream, limit: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(32 * 1024)
        while (true) {
            val n = stream.read(buffer)
            if (n < 0) break
            out.write(buffer, 0, n)
            if (out.size() > limit) throw MorneyePackageError("Addon package exceeds 32 MB")
        }
        return out.toByteArray()
    }

    private fun unzip(bytes: ByteArray): Map<String, ByteArray> {
        val files = LinkedHashMap<String, ByteArray>()
        var total = 0L
        var count = 0
        try {
            ZipInputStream(bytes.inputStream()).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    if (++count > 100) throw MorneyePackageError("Addon package contains too many files")
                    val name = entry.name
                    val unsafe = name.isEmpty() || name.contains('\\') || name.startsWith("/") ||
                        Regex("^[A-Za-z]:").containsMatchIn(name) || name.split('/').any { it == ".." || it == "." } ||
                        files.containsKey(name)
                    if (unsafe) throw MorneyePackageError("Addon package contains an unsafe archive path")
                    if (entry.isDirectory) continue
                    val data = readLimited64(zip, 64L * 1024 * 1024 - total)
                    total += data.size
                    files[name] = data
                }
            }
        } catch (error: MorneyePackageError) {
            throw error
        } catch (_: Exception) {
            throw MorneyePackageError("This isn’t a Morneye package")
        }
        return files
    }

    private fun readLimited64(stream: java.io.InputStream, limit: Long): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(32 * 1024)
        while (true) {
            val n = stream.read(buffer)
            if (n < 0) break
            out.write(buffer, 0, n)
            if (out.size() > limit) throw MorneyePackageError("Unpacked addon package exceeds 64 MB")
        }
        return out.toByteArray()
    }

    private fun validateManifest(json: JSONObject): JSONObject {
        val name = json.optString("name")
        if (!Regex("^[a-z0-9][a-z0-9_-]{0,99}$").matches(name) ||
            json.opt("displayName") !is String ||
            !Regex("""^\d+\.\d+\.\d+(?:[-+][\w.-]+)?$""").matches(json.optString("version"))
        ) throw MorneyePackageError("Invalid Morneye package manifest")
        val types = json.optJSONArray("type")?.let { a -> (0 until a.length()).map { a.optString(it) } }
        val linkReader = json.optJSONObject("urlHandler")?.optBoolean("enabled") == true
        if (types == null || !(types.contains("download_provider") || (types.contains("metadata_provider") && linkReader))) {
            throw MorneyePackageError("Only download-capable or playlist-link Morneye addons can be installed")
        }
        updateCompatVersionAtLeast(json.optString("minAppVersion").ifBlank { null })
        json.optJSONArray("requiredRuntimeFeatures")?.let { req ->
            for (i in 0 until req.length()) {
                val match = Regex("^([A-Za-z]+)@(\\d+)$").find(req.optString(i))
                val have = match?.let { FEATURES[it.groupValues[1]] }
                if (have == null || have < match.groupValues[2].toInt()) {
                    throw MorneyePackageError("Unsupported runtime feature: ${req.optString(i)}")
                }
            }
        }
        val permissions = json.optJSONObject("permissions")
        val network = permissions?.optJSONArray("network")
        if (network == null || network.length() > 100 ||
            (0 until network.length()).any { !Regex("^(?:\\*\\.)?[a-z0-9.-]+$", RegexOption.IGNORE_CASE).matches(network.opt(it) as? String ?: "") }
        ) throw MorneyePackageError("Invalid addon network permissions")
        if (json.optJSONObject("signedSession") != null && permissions?.optBoolean("storage") != true) {
            throw MorneyePackageError("Signed sessions require storage permission")
        }
        if ((json.optJSONArray("settings")?.length() ?: 0) > 100 || (json.optJSONArray("qualityOptions")?.length() ?: 0) > 30) {
            throw MorneyePackageError("Addon manifest is too large")
        }
        return json
    }

    companion object {
        const val OFFICIAL_REGISTRY_URL = "https://raw.githubusercontent.com/mornyeapp/Mornye-Extension/refs/heads/main/registry.json"
        const val BASE_COMPAT_VERSION = "5.6.0"
        @Volatile
        private var dynamicCompatVersion: String = BASE_COMPAT_VERSION
        private val SEMVER_PREFIX_REGEX = Regex("""^\d+\.\d+\.\d+""")
        private val FEATURE_REQ_REGEX = Regex("^([A-Za-z]+)@(\\d+)$")
        private val FEATURES = mapOf(
            "signedSession" to 3, "sessionRefresh" to 1, "sessionGrant" to 1, "globalAction" to 1,
            "webviewAuth" to 1, "downloadSegments" to 1, "patternedFileTransform" to 1,
            "preparedContext" to 1, "accountForms" to 1, "accountDownloadMode" to 1,
            "directMedia" to 1, "deferredPreview" to 1
        )

        fun currentCompatVersion(): String = dynamicCompatVersion

        fun updateCompatVersionAtLeast(candidate: String?) {
            val clean = candidate?.trim()?.takeIf { SEMVER_PREFIX_REGEX.containsMatchIn(it) } ?: return
            if (compareVersions(clean, dynamicCompatVersion) > 0) {
                dynamicCompatVersion = clean
            }
        }

        fun areRuntimeFeaturesSupported(req: JSONArray?): Boolean {
            if (req == null) return true
            for (i in 0 until req.length()) {
                val match = FEATURE_REQ_REGEX.find(req.optString(i)) ?: return false
                val have = FEATURES[match.groupValues[1]] ?: return false
                val need = match.groupValues[2].toIntOrNull() ?: return false
                if (have < need) return false
            }
            return true
        }

        fun isPackageFileName(filename: String): Boolean =
            Regex("""\.(?:sflx|morneye-ext|spotiflac-ext)$""", RegexOption.IGNORE_CASE).containsMatchIn(filename)

        fun compareVersions(a: String?, b: String?): Int {
            fun parts(v: String?) = (v ?: "0").split('.').map { it.toIntOrNull() ?: 0 }
            val l = parts(a)
            val r = parts(b)
            for (i in 0 until maxOf(l.size, r.size)) {
                val d = l.getOrElse(i) { 0 } - r.getOrElse(i) { 0 }
                if (d != 0) return d.coerceIn(-1, 1)
            }
            return 0
        }

        private fun sha256Hex(input: String): String = sha256Hex(input.toByteArray(Charsets.UTF_8))
        private fun sha256Hex(bytes: ByteArray): String =
            MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    }
}
