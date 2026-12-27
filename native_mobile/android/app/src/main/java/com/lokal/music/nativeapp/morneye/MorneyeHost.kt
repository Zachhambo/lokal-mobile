package com.lokal.music.nativeapp.morneye

import android.content.Context
import android.net.Uri
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URI
import java.net.URL
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Locale
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.Mac
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** The manifest's `permissions`, as far as the host enforces them. */
data class MorneyePermissions(
    val network: List<String>,
    val storage: Boolean,
    val file: Boolean,
    val allowHttp: Boolean
) {
    companion object {
        fun fromJson(json: JSONObject?): MorneyePermissions {
            val net = json?.optJSONArray("network")
            return MorneyePermissions(
                network = if (net == null) emptyList() else (0 until net.length()).mapNotNull { net.optString(it).takeIf { s -> s.isNotEmpty() } },
                storage = json?.optBoolean("storage") == true,
                file = json?.optBoolean("file") == true,
                allowHttp = json?.optBoolean("allowHttp") == true
            )
        }
    }
}

/** Domain rules shared by the installer and the network layer. */
object MorneyeNetwork {
    fun domainAllowed(host: String, domains: List<String>): Boolean = domains.any { d ->
        if (d.startsWith("*.")) host.endsWith(d.substring(1)) && host != d.substring(2)
        else host == d.lowercase()
    }

    fun isPrivate(address: InetAddress): Boolean =
        address.isAnyLocalAddress || address.isLoopbackAddress || address.isLinkLocalAddress ||
            address.isSiteLocalAddress || address.isMulticastAddress ||
            address.address.let { it.size == 4 && (it[0].toInt() and 0xff) == 100 && (it[1].toInt() and 0xc0) == 64 } ||
            address.address.let { it.size == 16 && (it[0].toInt() and 0xfe) == 0xfc }

    /** Throws unless [raw] may be fetched by an add-on with [permissions]. */
    fun validate(raw: String, permissions: MorneyePermissions): URL {
        val uri = try { URI(raw) } catch (_: Exception) { throw MorneyeException("Invalid URL") }
        val scheme = uri.scheme?.lowercase() ?: throw MorneyeException("Invalid URL")
        val host = uri.host?.lowercase() ?: throw MorneyeException("Invalid URL")
        if (uri.userInfo != null || !domainAllowed(host, permissions.network)) {
            throw MorneyeException("Network permission denied for $host")
        }
        if (scheme != "https" && !(scheme == "http" && permissions.allowHttp)) {
            throw MorneyeException("This addon requires HTTPS")
        }
        return uri.toURL()
    }
}

/** Per-add-on key/value state, kept in the app's private storage. Credentials are AES-GCM sealed by an Android Keystore key. */
class MorneyeStorage(private val context: Context) {
    private val dir get() = File(context.filesDir, "morneye/state").also { it.mkdirs() }

    private fun file(addon: String, purpose: String) = File(dir, "$addon.$purpose.json")

    @Synchronized
    fun read(addon: String, purpose: String): JSONObject {
        val f = file(addon, purpose)
        if (!f.exists()) return JSONObject()
        return try {
            val raw = f.readBytes()
            val text = if (purpose == "credentials") String(open(raw), Charsets.UTF_8) else String(raw, Charsets.UTF_8)
            JSONObject(text)
        } catch (_: Exception) {
            JSONObject()
        }
    }

    @Synchronized
    fun write(addon: String, purpose: String, value: JSONObject) {
        val bytes = value.toString().toByteArray(Charsets.UTF_8)
        file(addon, purpose).writeBytes(if (purpose == "credentials") seal(bytes) else bytes)
    }

    @Synchronized
    fun delete(addon: String) {
        dir.listFiles { f -> f.name.startsWith("$addon.") }?.forEach { it.delete() }
    }

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return generator.generateKey()
    }

    private fun seal(data: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        return cipher.iv + cipher.doFinal(data)
    }

    private fun open(data: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, data.copyOfRange(0, 12)))
        return cipher.doFinal(data, 12, data.size - 12)
    }

    private companion object {
        const val KEY_ALIAS = "morneye_credentials_v1"
    }
}

/**
 * Answers an add-on's `host(method, json)` calls with full parity for `http`, `storage`,
 * `credentials`, `session` (HMAC signed gateway), `auth` (OAuth/PKCE), `file` (including
 * `downloadSegments` and `transformPatternedBlocks`), `url`, `matching`, `utils`, and ciphers.
 */
class MorneyeHost(
    private val context: Context,
    private val addonKey: String,
    private val permissions: MorneyePermissions,
    private val storage: MorneyeStorage,
    private val appVersion: String,
    /** The only folder this add-on may read or write. Null leaves file.* unsupported. */
    private val workDir: File? = null,
    val session: MorneyeSignedSession? = null
) {
    private data class StoredCookie(val domain: String, val path: String, val name: String, val value: String)
    private val cookies = ArrayList<StoredCookie>()
    private val random = SecureRandom()

    init {
        loadPersistedCookies()
    }

    suspend fun call(method: String, args: JSONArray): Any? {
        val dot = method.indexOf('.')
        val name = if (dot < 0) method else method.substring(0, dot)
        val action = if (dot < 0) "" else method.substring(dot + 1)
        fun arg(i: Int): Any? = if (i < args.length() && !args.isNull(i)) args.get(i) else null

        when (name) {
            "file" -> if (workDir != null && permissions.file) return fileCall(action, args)
                else return JSONObject().put("success", false).put("error", "file.$action is not available to this add-on")
            "session" -> return sessionCall(action, args)
            "auth" -> return authCall(action, args)
            "ffmpeg" -> return ffmpegCall(action, args)
            "http" -> return http(action, args)
            "storage", "credentials" -> return storageCall(name, action, args)
            "url" -> return when (action) {
                "parse" -> parseUrl("${arg(0)}", arg(1)?.toString())
                "query" -> entriesJson(queryEntries(arg(0)))
                "encode" -> encodeQuery(arg(0))
                else -> null
            }
            "matching" -> return if (action == "normalizeString") normalize("${arg(0)}") else compare("${arg(0)}", "${arg(1)}")
            "gobackend" -> return gobackend(action, args)
            "utils" -> return utils(action, args)
        }
        return when (method) {
            "progress", "log" -> true // guest logs never reach the app's logs: they can hold tokens
            "encode" -> JSONObject().put("__bytes", bytesJson("${arg(0)}".toByteArray(Charsets.UTF_8)))
            "decode" -> String(bytesOf(arg(0)), Charsets.UTF_8)
            "base64Bytes" -> Base64.encodeToString(bytesOf(arg(0)), Base64.NO_WRAP)
            "decodeBase64Bytes" -> JSONObject().put("__bytes", bytesJson(decodeB64("${arg(0) ?: ""}")))
            else -> throw MorneyeException("Unsupported host call: $method")
        }
    }

    // ---- ffmpeg (metadata probe via Android MediaExtractor / MediaMetadataRetriever) ---

    private suspend fun ffmpegCall(action: String, args: JSONArray): Any? = withContext(Dispatchers.IO) {
        if (action != "getInfo") {
            return@withContext JSONObject().put("success", false).put("error", "ffmpeg.$action is not supported in this build yet")
        }
        val rawPath = args.optString(0)
        try {
            val file = sandboxed(rawPath)
            if (!file.isFile) {
                return@withContext JSONObject().put("success", false).put("error", "File not found")
            }
            val retriever = android.media.MediaMetadataRetriever()
            var durationMs = 0L
            var mime = ""
            var bitrate = 0
            var sampleRate = 0
            var channels = 0
            try {
                retriever.setDataSource(file.absolutePath)
                durationMs = retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                mime = retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_MIMETYPE).orEmpty()
                bitrate = retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_BITRATE)?.toIntOrNull() ?: 0
                sampleRate = retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_SAMPLERATE)?.toIntOrNull() ?: 0
            } finally {
                runCatching { retriever.release() }
            }
            val extractor = android.media.MediaExtractor()
            try {
                extractor.setDataSource(file.absolutePath)
                for (i in 0 until extractor.trackCount) {
                    val fmt = extractor.getTrackFormat(i)
                    val trackMime = fmt.getString(android.media.MediaFormat.KEY_MIME).orEmpty()
                    if (trackMime.startsWith("audio/")) {
                        if (mime.isBlank()) mime = trackMime
                        if (sampleRate == 0 && fmt.containsKey(android.media.MediaFormat.KEY_SAMPLE_RATE)) {
                            sampleRate = fmt.getInteger(android.media.MediaFormat.KEY_SAMPLE_RATE)
                        }
                        if (fmt.containsKey(android.media.MediaFormat.KEY_CHANNEL_COUNT)) {
                            channels = fmt.getInteger(android.media.MediaFormat.KEY_CHANNEL_COUNT)
                        }
                        break
                    }
                }
            } catch (_: Throwable) {
                // Keep MediaMetadataRetriever values
            } finally {
                runCatching { extractor.release() }
            }
            JSONObject()
                .put("success", true)
                .put("size", file.length())
                .put("duration", durationMs / 1000.0)
                .put("duration_ms", durationMs)
                .put("format", mime.substringAfter('/').ifBlank { file.extension.lowercase() })
                .put("codec", mime.substringAfter('/').ifBlank { file.extension.lowercase() })
                .put("mime", mime)
                .put("bitrate", bitrate)
                .put("sample_rate", sampleRate)
                .put("channels", channels)
        } catch (e: Throwable) {
            JSONObject().put("success", false).put("error", e.message ?: "ffmpeg.getInfo failed")
        }
    }

    // ---- files ---------------------------------------------------------------------------

    private val maxRead = 16 * 1024 * 1024
    private val maxAudio = 512L * 1024 * 1024

    /** Resolves [raw] inside the work folder; rejects anything that escapes it (including via symlinks). */
    private fun sandboxed(raw: Any?): File {
        val base = workDir!!.also { it.mkdirs() }.canonicalFile
        val text = raw?.toString().orEmpty()
        if (text.isEmpty()) throw MorneyeException("Missing file path")
        val candidate = (if (File(text).isAbsolute) File(text) else File(base, text)).canonicalFile
        if (candidate != base && !candidate.path.startsWith(base.path + File.separator)) {
            throw MorneyeException("File path is outside the addon sandbox")
        }
        return candidate
    }

    private suspend fun fileCall(action: String, args: JSONArray): Any? = withContext(Dispatchers.IO) {
        val raw = if (args.length() > 0 && !args.isNull(0)) args.get(0) else null
        val second = if (args.length() > 1 && !args.isNull(1)) args.get(1) else null
        val opts = args.optJSONObject(2) ?: JSONObject()
        try {
            when (action) {
                "download" -> transfer("$raw", sandboxed(second), opts)
                "downloadSegments" -> downloadSegments(raw as? JSONArray ?: JSONArray(), sandboxed(second), opts)
                "transformPatternedBlocks" -> transformPatternedBlocks(raw, second, opts)
                "exists" -> sandboxed(raw).exists()
                "getSize" -> JSONObject().put("success", true).put("size", sandboxed(raw).length())
                "delete" -> { sandboxed(raw).let { if (it.isFile) it.delete() }; JSONObject().put("success", true) }
                "copy", "move" -> {
                    val from = sandboxed(raw)
                    val to = sandboxed(second).also { it.parentFile?.mkdirs() }
                    if (action == "copy") from.copyTo(to, overwrite = true) else from.renameTo(to) || run { from.copyTo(to, overwrite = true); from.delete() }
                    JSONObject().put("success", true)
                }
                "read", "readBytes" -> {
                    val f = sandboxed(raw)
                    val options = if (action == "readBytes") (second as? JSONObject ?: JSONObject()) else JSONObject()
                    val start = options.optLong("offset", 0L)
                    val length = options.optInt("length", maxRead)
                    if (start < 0 || length < 0 || length > maxRead) throw MorneyeException("Invalid binary read range")
                    java.io.RandomAccessFile(f, "r").use { h ->
                        val size = h.length()
                        if (action == "read" && size > maxRead) throw MorneyeException("File read exceeds 16 MB")
                        h.seek(start)
                        val buf = ByteArray(minOf((size - start).coerceAtLeast(0), length.toLong()).toInt())
                        h.readFully(buf)
                        val data = if (action == "read") String(buf, Charsets.UTF_8) else Base64.encodeToString(buf, Base64.NO_WRAP)
                        JSONObject().put("success", true).put("data", data).put("offset", start).put("size", size)
                            .put("eof", start + buf.size >= size).put("bytes_read", buf.size)
                    }
                }
                "write", "writeBytes" -> {
                    val f = sandboxed(raw).also { it.parentFile?.mkdirs() }
                    val value = if (action == "write") "$second".toByteArray(Charsets.UTF_8) else bytesOf(second)
                    if (value.size > maxRead) throw MorneyeException("File write exceeds 16 MB")
                    val append = opts.optBoolean("append")
                    java.io.RandomAccessFile(f, "rw").use { h ->
                        if (opts.optBoolean("truncate") || (action == "write")) h.setLength(0)
                        h.seek(if (append) h.length() else opts.optLong("offset", 0L).coerceAtLeast(0L))
                        h.write(value)
                    }
                    JSONObject().put("success", true).put("bytes_written", value.size)
                }
                else -> JSONObject().put("success", false).put("error", "file.$action is not supported in this build yet")
            }
        } catch (e: Throwable) {
            JSONObject().put("success", false).put("error", e.message ?: "File operation failed")
        }
    }

    /** Streams [raw] to [target]; every redirect hop is re-checked against the manifest. Progress goes to [onProgress]. */
    private fun transfer(raw: String, target: File, options: JSONObject): JSONObject {
        target.parentFile?.mkdirs()
        val part = File(target.path + ".part")
        var url = MorneyeNetwork.validate(raw, permissions)
        val headers = HashMap<String, String>()
        options.optJSONObject("headers")?.let { h -> h.keys().forEach { k -> headers[k] = h.optString(k) } }
        val directMedia = options.optBoolean("directMedia", false)
        var redirects = 0
        while (true) {
            checkAddress(url.host.lowercase())
            val c = (url.openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 15_000
                readTimeout = 30_000
                headers.forEach { (k, v) -> setRequestProperty(k, v) }
                if (headers.keys.none { it.equals("user-agent", true) }) setRequestProperty("User-Agent", "Lokal/$appVersion Morneye-compatible/${MorneyePackages.currentCompatVersion()}")
                if (!directMedia) {
                    cookieHeader(url.host, url.path)?.let { if (headers.keys.none { k -> k.equals("cookie", true) }) setRequestProperty("Cookie", it) }
                }
            }
            val status = c.responseCode
            if (status in 300..399 && c.getHeaderField("Location") != null) {
                if (++redirects > 5) { c.disconnect(); throw MorneyeException("Too many redirects") }
                val location = c.getHeaderField("Location")
                val resolved = URI(url.toString()).resolve(location)
                val nextUrl = if (directMedia) {
                    if (resolved.scheme?.lowercase() != "https" || resolved.host.isNullOrBlank()) {
                        c.disconnect()
                        throw MorneyeException("Redirect target must be a public HTTPS URL")
                    }
                    checkAddress(resolved.host.lowercase())
                    resolved.toURL()
                } else {
                    MorneyeNetwork.validate(resolved.toString(), permissions)
                }
                if (!nextUrl.host.equals(url.host, ignoreCase = true)) {
                    headers.keys.removeAll { k ->
                        k.equals("authorization", true) || k.equals("cookie", true) ||
                            k.equals("x-api-key", true) ||
                            (k.lowercase().startsWith("x-") && k.lowercase().contains("token"))
                    }
                }
                url = nextUrl
                c.disconnect()
                continue
            }
            if (status !in 200..299) { c.disconnect(); throw MorneyeException("Download failed with HTTP $status") }
            var written = 0L
            c.inputStream.use { input ->
                part.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        written += n
                        if (written > maxAudio) throw MorneyeException("Addon audio exceeds the file size limit")
                        out.write(buf, 0, n)
                        onProgress?.invoke(written, c.contentLengthLong)
                    }
                }
            }
            c.disconnect()
            if (written == 0L) throw MorneyeException("Addon produced an empty file")
            if (target.exists()) target.delete()
            if (!part.renameTo(target)) throw MorneyeException("Could not finish the download")
            return JSONObject().put("success", true).put("size", written).put("path", target.path)
        }
    }

    /** Downloads sequential byte segments into [target] inside the sandbox. */
    private fun downloadSegments(segments: JSONArray, target: File, options: JSONObject): JSONObject {
        target.parentFile?.mkdirs()
        val part = File(target.path + ".part")
        var totalWritten = 0L
        val globalHeaders = HashMap<String, String>()
        options.optJSONObject("headers")?.let { h -> h.keys().forEach { k -> globalHeaders[k] = h.optString(k) } }
        part.outputStream().use { out ->
            for (i in 0 until segments.length()) {
                val seg = segments.opt(i)
                val segUrl = when (seg) {
                    is String -> seg
                    is JSONObject -> seg.optString("url")
                    else -> continue
                }
                if (segUrl.isBlank()) continue
                val headers = HashMap(globalHeaders)
                (seg as? JSONObject)?.optJSONObject("headers")?.let { h -> h.keys().forEach { k -> headers[k] = h.optString(k) } }
                val directMedia = options.optBoolean("directMedia", false)
                var currentUrl = MorneyeNetwork.validate(segUrl, permissions)
                var redirects = 0
                var conn: HttpURLConnection
                while (true) {
                    checkAddress(currentUrl.host.lowercase())
                    val c = (currentUrl.openConnection() as HttpURLConnection).apply {
                        instanceFollowRedirects = false
                        connectTimeout = 15_000
                        readTimeout = 30_000
                        headers.forEach { (k, v) -> setRequestProperty(k, v) }
                        if (!directMedia && headers.keys.none { it.equals("cookie", true) }) {
                            cookieHeader(currentUrl.host, currentUrl.path)?.let { setRequestProperty("Cookie", it) }
                        }
                        if (headers.keys.none { it.equals("user-agent", true) }) {
                            setRequestProperty("User-Agent", "Lokal/$appVersion Morneye-compatible/${MorneyePackages.currentCompatVersion()}")
                        }
                    }
                    val st = c.responseCode
                    storeCookies(currentUrl.host, c.headerFields["Set-Cookie"])
                    if (st in 300..399 && c.getHeaderField("Location") != null) {
                        if (++redirects > 5) { c.disconnect(); throw MorneyeException("Too many redirects") }
                        val location = c.getHeaderField("Location")
                        val resolved = URI(currentUrl.toString()).resolve(location)
                        val nextUrl = if (directMedia) {
                            if (resolved.scheme?.lowercase() != "https" || resolved.host.isNullOrBlank()) {
                                c.disconnect()
                                throw MorneyeException("Redirect target must be a public HTTPS URL")
                            }
                            checkAddress(resolved.host.lowercase())
                            resolved.toURL()
                        } else {
                            MorneyeNetwork.validate(resolved.toString(), permissions)
                        }
                        if (!nextUrl.host.equals(currentUrl.host, ignoreCase = true)) {
                            headers.keys.removeAll { k ->
                                k.equals("authorization", true) || k.equals("cookie", true) ||
                                    k.equals("x-api-key", true) ||
                                    (k.lowercase().startsWith("x-") && k.lowercase().contains("token"))
                            }
                        }
                        currentUrl = nextUrl
                        c.disconnect()
                        continue
                    }
                    conn = c
                    break
                }
                val status = conn.responseCode
                if (status !in 200..299) {
                    conn.disconnect()
                    throw MorneyeException("Segment $i returned HTTP $status")
                }
                conn.inputStream.use { input ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        totalWritten += n
                        if (totalWritten > maxAudio) throw MorneyeException("Addon audio exceeds the file size limit")
                        out.write(buf, 0, n)
                        onProgress?.invoke(totalWritten, -1L)
                    }
                }
                conn.disconnect()
            }
        }
        if (totalWritten == 0L) throw MorneyeException("No segment bytes downloaded")
        if (target.exists()) target.delete()
        if (!part.renameTo(target)) throw MorneyeException("Could not finish segmented download")
        return JSONObject().put("success", true).put("size", totalWritten).put("path", target.path)
    }

    private fun encodedBytes(value: Any?, encoding: String?): ByteArray {
        if (value == null || value === JSONObject.NULL) return ByteArray(0)
        if (value is JSONArray || value is JSONObject) return bytesOf(value)
        val text = value.toString()
        return when (encoding?.lowercase()) {
            "utf8", "utf-8" -> text.toByteArray(Charsets.UTF_8)
            "hex" -> {
                val clean = text.trim()
                if (clean.length % 2 != 0) throw MorneyeException("Invalid hex length")
                ByteArray(clean.length / 2) { i -> clean.substring(i * 2, i * 2 + 2).toInt(16).toByte() }
            }
            "base64url" -> Base64.decode(text.replace('-', '+').replace('_', '/'), Base64.DEFAULT)
            "base64" -> decodeB64(text)
            "raw", "latin1" -> text.toByteArray(Charsets.ISO_8859_1)
            else -> runCatching { decodeB64(text) }.getOrElse { text.toByteArray(Charsets.UTF_8) }
        }
    }

    /** Decrypts/encrypts patterned blocks (e.g. Deezer Blowfish-CBC every 3rd 2048B chunk) matching desktop params. */
    private fun transformPatternedBlocks(srcRaw: Any?, dstRaw: Any?, options: JSONObject): JSONObject {
        val src = sandboxed(srcRaw)
        val dst = sandboxed(dstRaw).also { it.parentFile?.mkdirs() }
        val tmp = File(dst.path + ".tmp")
        val blockSize = options.optInt("segmentSize", options.optInt("blockSize", 2048)).coerceAtLeast(16)
        val interval = options.optInt("transformEvery", options.optInt("interval", 3)).coerceAtLeast(1)
        val offset = options.optInt("transformOffset", 0).coerceAtLeast(0)
        val transformPartial = options.optBoolean("transformPartial", false)
        val algo = options.optString("algorithm", "blowfish")
        val mode = options.optString("mode", "cbc")
        val key = encodedBytes(options.opt("key"), options.optString("keyEncoding").ifBlank { null })
        val iv = encodedBytes(options.opt("iv"), options.optString("ivEncoding").ifBlank { null })
        val decrypt = if (options.has("operation")) {
            !options.optString("operation").equals("encrypt", ignoreCase = true)
        } else {
            options.optBoolean("decrypt", true)
        }
        var blockIdx = 0
        var processed = 0L
        src.inputStream().use { input ->
            tmp.outputStream().use { out ->
                val buf = ByteArray(blockSize)
                while (true) {
                    var filled = 0
                    while (filled < blockSize) {
                        val n = input.read(buf, filled, blockSize - filled)
                        if (n < 0) break
                        filled += n
                    }
                    if (filled == 0) break
                    val chunk = if (filled == blockSize) buf else buf.copyOf(filled)
                    val aligned = blockIdx >= offset && (blockIdx - offset) % interval == 0
                    val sizeOk = filled == blockSize || transformPartial
                    val outChunk = if (aligned && sizeOk && key.isNotEmpty()) {
                        MorneyeBridge.nativeCipher(chunk, algo, mode, key, iv, false, decrypt)
                    } else chunk
                    out.write(outChunk)
                    processed += outChunk.size
                    blockIdx++
                }
            }
        }
        if (dst.exists()) dst.delete()
        if (!tmp.renameTo(dst)) throw MorneyeException("Could not finalize transformed file")
        return JSONObject().put("success", true).put("path", dst.path).put("bytes_processed", processed)
    }

    // ---- signed session ------------------------------------------------------------------

    private suspend fun sessionCall(action: String, args: JSONArray): Any? {
        val s = session ?: return JSONObject().put("ok", false).put("error", "Signed sessions are not configured")
        return try {
            when (action) {
                "status" -> s.status()
                "clear" -> s.clear()
                "completeGrant" -> s.completeGrant(if (args.length() > 0 && !args.isNull(0)) args.optString(0) else null)
                "signedFetch" -> {
                    val method = args.optString(0, "GET")
                    val path = args.optString(1, "/")
                    val body = if (args.length() > 2 && !args.isNull(2)) args.optString(2) else ""
                    val headers = HashMap<String, String>()
                    args.optJSONObject(3)?.let { h -> h.keys().forEach { k -> headers[k] = h.optString(k) } }
                    s.signedFetch(method, path, body, headers)
                }
                else -> JSONObject().put("ok", false).put("error", "Unsupported session.$action")
            }
        } catch (e: Throwable) {
            JSONObject().put("ok", false).put("error", e.message ?: "Session call failed")
        }
    }

    // ---- OAuth / PKCE auth ---------------------------------------------------------------

    private fun authCall(action: String, args: JSONArray): Any? {
        val auth = storage.read(addonKey, "auth")
        val value = if (args.length() > 0 && !args.isNull(0)) args.get(0) else null
        return when (action) {
            "getAuthCode" -> auth.opt("code") ?: JSONObject.NULL
            "getTokens" -> JSONObject()
                .put("access_token", auth.optString("access_token"))
                .put("refresh_token", auth.optString("refresh_token"))
                .put("expires_at", auth.opt("expires_at") ?: JSONObject.NULL)
            "isAuthenticated" -> {
                val exp = auth.optLong("expires_at", 0L)
                auth.optString("access_token").isNotBlank() && (exp == 0L || exp > System.currentTimeMillis())
            }
            "clearAuth" -> {
                storage.write(addonKey, "auth", JSONObject())
                true
            }
            "setAuthCode" -> {
                when (value) {
                    is String -> auth.put("code", value)
                    is JSONObject -> value.keys().forEach { k -> auth.put(k, value.get(k)) }
                }
                storage.write(addonKey, "auth", auth)
                true
            }
            "generatePKCE" -> {
                val len = ((value as? Number)?.toInt() ?: 64).coerceIn(43, 128)
                val raw = ByteArray(96).also { random.nextBytes(it) }
                val verifier = Base64.encodeToString(raw, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING).take(len)
                val challenge = Base64.encodeToString(
                    MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.UTF_8)),
                    Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
                )
                val pkce = JSONObject().put("verifier", verifier).put("challenge", challenge).put("method", "S256")
                auth.put("pkce", pkce)
                storage.write(addonKey, "auth", auth)
                pkce
            }
            "getPKCE" -> auth.optJSONObject("pkce") ?: JSONObject()
            "openAuthUrl", "startOAuthWithPKCE" -> {
                val cfg = value as? JSONObject ?: JSONObject()
                    .put("authUrl", value?.toString().orEmpty())
                    .put("redirectUri", if (args.length() > 1) args.optString(1) else "")
                val rawUrl = cfg.optString("authUrl")
                MorneyeNetwork.validate(rawUrl, permissions)
                val state = Base64.encodeToString(
                    ByteArray(24).also { random.nextBytes(it) },
                    Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
                )
                val builder = Uri.parse(rawUrl).buildUpon().appendQueryParameter("state", state)
                if (action == "startOAuthWithPKCE") {
                    val pkce = authCall("generatePKCE", JSONArray().put(64)) as JSONObject
                    cfg.optString("clientId").takeIf { it.isNotBlank() }?.let { builder.appendQueryParameter("client_id", it) }
                    cfg.optString("redirectUri").takeIf { it.isNotBlank() }?.let { builder.appendQueryParameter("redirect_uri", it) }
                    builder.appendQueryParameter("response_type", "code")
                    val scope = cfg.optString("scope").ifBlank {
                        cfg.optJSONArray("scopes")?.let { a -> (0 until a.length()).joinToString(" ") { a.optString(it) } }.orEmpty()
                    }
                    if (scope.isNotBlank()) builder.appendQueryParameter("scope", scope)
                    builder.appendQueryParameter("code_challenge", pkce.getString("challenge"))
                    builder.appendQueryParameter("code_challenge_method", "S256")
                    cfg.optJSONObject("extraParams")?.let { ep ->
                        ep.keys().forEach { k -> builder.appendQueryParameter(k, ep.optString(k)) }
                    }
                }
                val finalUrl = builder.build().toString()
                auth.put("pending", JSONObject()
                    .put("url", finalUrl)
                    .put("state", state)
                    .put("createdAt", System.currentTimeMillis())
                    .put("callback", cfg.optString("redirectUri"))
                )
                storage.write(addonKey, "auth", auth)
                JSONObject().put("success", true).put("open_auth_url", finalUrl).put("state", state)
            }
            "exchangeCodeWithPKCE" -> {
                val cfg = value as? JSONObject ?: return JSONObject().put("success", false).put("error", "Missing token exchange config")
                val tokenUrl = MorneyeNetwork.validate(cfg.optString("tokenUrl"), permissions)
                checkAddress(tokenUrl.host.lowercase())
                val pkce = auth.optJSONObject("pkce")
                val verifier = cfg.optString("codeVerifier").ifBlank { pkce?.optString("verifier").orEmpty() }
                val form = LinkedHashMap<String, String>()
                form["grant_type"] = "authorization_code"
                form["code"] = cfg.optString("code").ifBlank { auth.optString("code") }
                cfg.optString("clientId").takeIf { it.isNotBlank() }?.let { form["client_id"] = it }
                cfg.optString("clientSecret").takeIf { it.isNotBlank() }?.let { form["client_secret"] = it }
                cfg.optString("redirectUri").takeIf { it.isNotBlank() }?.let { form["redirect_uri"] = it }
                if (verifier.isNotBlank()) form["code_verifier"] = verifier
                val body = form.entries.joinToString("&") { (k, v) ->
                    "${java.net.URLEncoder.encode(k, "UTF-8")}=${java.net.URLEncoder.encode(v, "UTF-8")}"
                }
                val conn = (tokenUrl.openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    doOutput = true
                    connectTimeout = 15_000
                    readTimeout = 20_000
                    setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
                    setRequestProperty("Accept", "application/json")
                }
                conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                val code = conn.responseCode
                val respText = (if (code in 200..299) conn.inputStream else conn.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
                conn.disconnect()
                if (code !in 200..299) {
                    JSONObject().put("success", false).put("status", code).put("error", respText.take(300))
                } else {
                    val tok = JSONObject(respText)
                    tok.optString("access_token").takeIf { it.isNotBlank() }?.let { auth.put("access_token", it) }
                    tok.optString("refresh_token").takeIf { it.isNotBlank() }?.let { auth.put("refresh_token", it) }
                    val expIn = tok.optLong("expires_in", 0L)
                    if (expIn > 0L) auth.put("expires_at", System.currentTimeMillis() + expIn * 1000L)
                    storage.write(addonKey, "auth", auth)
                    JSONObject().put("success", true).put("tokens", tok)
                }
            }
            else -> JSONObject().put("success", false).put("error", "Unsupported auth.$action")
        }
    }

    /** Set by the caller that wants (written, total) updates for a running download. */
    @Volatile var onProgress: ((Long, Long) -> Unit)? = null

    // ---- bytes ---------------------------------------------------------------------------

    private fun bytesJson(bytes: ByteArray) = JSONArray().also { a -> bytes.forEach { a.put(it.toInt() and 0xff) } }

    private fun bytesOf(value: Any?): ByteArray = when (value) {
        is JSONObject -> value.optJSONArray("__bytes")?.let { arr -> ByteArray(arr.length()) { arr.getInt(it).toByte() } } ?: ByteArray(0)
        is JSONArray -> ByteArray(value.length()) { value.getInt(it).toByte() }
        is String -> decodeB64(value)
        else -> ByteArray(0)
    }

    private fun decodeB64(text: String): ByteArray = try {
        Base64.decode(text, Base64.DEFAULT or Base64.URL_SAFE)
    } catch (_: IllegalArgumentException) {
        Base64.decode(text, Base64.DEFAULT)
    }

    private fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(it) }

    // ---- http ----------------------------------------------------------------------------

    private suspend fun http(action: String, args: JSONArray): Any? {
        if (action == "clearCookies") {
            clearCookies()
            return true
        }
        val options = args.optJSONObject(1) ?: JSONObject()
        return try {
            request(args.optString(0), options)
        } catch (error: Throwable) {
            JSONObject().put("ok", false).put("status", 0).put("error", error.message ?: "Request failed")
        }
    }

    private suspend fun request(raw: String, options: JSONObject): JSONObject = withContext(Dispatchers.IO) {
        val method = options.optString("method", "GET").uppercase()
        val body = options.optString("body", "")
        val asFetch = options.optBoolean("asFetch")
        val headers = LinkedHashMap<String, String>()
        options.optJSONObject("headers")?.let { h -> h.keys().forEach { k -> headers[k] = h.optString(k) } }
        if (!asFetch && (body.isNotEmpty() || method == "POST") && headers.keys.none { it.equals("content-type", true) }) {
            headers["Content-Type"] = "application/json"
        }

        var url = MorneyeNetwork.validate(raw, permissions)
        var currentMethod = method
        var currentBody = body
        var redirects = 0
        while (true) {
            checkAddress(url.host.lowercase())
            val connection = (url.openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 15_000
                readTimeout = 30_000
                requestMethod = currentMethod
                headers.forEach { (k, v) -> setRequestProperty(k, v) }
                cookieHeader(url.host, url.path)?.let { if (!headers.keys.any { k -> k.equals("cookie", true) }) setRequestProperty("Cookie", it) }
                if (headers.keys.none { it.equals("user-agent", true) }) setRequestProperty("User-Agent", "Lokal/$appVersion Morneye-compatible/${MorneyePackages.currentCompatVersion()}")
                if (currentBody.isNotEmpty() && currentMethod != "GET" && currentMethod != "HEAD") {
                    doOutput = true
                    outputStream.use { it.write(currentBody.toByteArray(Charsets.UTF_8)) }
                }
            }
            val status = connection.responseCode
            storeCookies(url.host, connection.headerFields["Set-Cookie"])
            if (status in 300..399 && connection.getHeaderField("Location") != null) {
                if (++redirects > 5) throw MorneyeException("Too many redirects")
                val next = URI(url.toString()).resolve(connection.getHeaderField("Location")).toString()
                url = MorneyeNetwork.validate(next, permissions) // every hop is checked against the manifest
                if (status == 303 || ((status == 301 || status == 302) && currentMethod == "POST")) {
                    currentMethod = "GET"
                    currentBody = ""
                }
                connection.disconnect()
                continue
            }
            val stream = if (status >= 400) connection.errorStream else connection.inputStream
            val data = stream?.use { readLimited(it, 16 * 1024 * 1024) } ?: ByteArray(0)
            val responseHeaders = JSONObject()
            connection.headerFields.forEach { (k, v) -> if (k != null) responseHeaders.put(k.lowercase(), v.joinToString(", ")) }
            val out = JSONObject()
                .put("statusCode", status)
                .put("status", status)
                .put("ok", status in 200..299)
                .put("url", url.toString())
                .put("headers", responseHeaders)
                .put("body", String(data, Charsets.UTF_8))
            if (asFetch) out.put("binary", Base64.encodeToString(data, Base64.NO_WRAP))
            connection.disconnect()
            return@withContext out
        }
        @Suppress("UNREACHABLE_CODE")
        throw MorneyeException("unreachable")
    }

    private fun readLimited(stream: java.io.InputStream, limit: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        while (true) {
            val n = stream.read(buffer)
            if (n < 0) break
            out.write(buffer, 0, n)
            if (out.size() > limit) throw MorneyeException("Addon network response exceeds 16 MB")
        }
        return out.toByteArray()
    }

    /** Never reach a private address the manifest didn't name explicitly. */
    private fun checkAddress(host: String) {
        val named = permissions.network.any { !it.startsWith("*.") && it.lowercase() == host }
        val addresses = InetAddress.getAllByName(host)
        if (!named && addresses.any { MorneyeNetwork.isPrivate(it) }) {
            throw MorneyeException("Network permission denied for $host")
        }
    }

    @Synchronized
    private fun loadPersistedCookies() {
        cookies.clear()
        val obj = runCatching { storage.read(addonKey, "network") }.getOrNull() ?: return
        val arr = obj.optJSONArray("cookies") ?: return
        for (i in 0 until arr.length()) {
            val c = arr.optJSONObject(i) ?: continue
            val d = c.optString("domain").lowercase()
            val p = c.optString("path", "/").ifBlank { "/" }
            val n = c.optString("name")
            val v = c.optString("value")
            if (d.isNotEmpty() && n.isNotEmpty()) {
                cookies.add(StoredCookie(d, p, n, v))
            }
        }
    }

    @Synchronized
    private fun persistCookies() {
        val arr = JSONArray()
        for (c in cookies) {
            arr.put(JSONObject().put("domain", c.domain).put("path", c.path).put("name", c.name).put("value", c.value))
        }
        runCatching { storage.write(addonKey, "network", JSONObject().put("cookies", arr)) }
    }

    @Synchronized
    private fun clearCookies() {
        cookies.clear()
        runCatching { storage.write(addonKey, "network", JSONObject().put("cookies", JSONArray())) }
    }

    @Synchronized
    private fun cookieHeader(host: String, path: String = "/"): String? {
        // Reload persisted cookies so cookies acquired by the 64 MiB runtime are visible in the 256 MiB download runtime.
        loadPersistedCookies()
        val h = host.lowercase()
        val p = if (path.startsWith("/")) path else "/$path"
        val matched = LinkedHashMap<String, String>()
        for (c in cookies) {
            val domainMatch = if (c.domain.startsWith(".")) {
                val bare = c.domain.substring(1)
                h == bare || h.endsWith(c.domain)
            } else {
                h == c.domain
            }
            if (domainMatch && (c.path == "/" || p == c.path || p.startsWith(c.path))) {
                matched[c.name] = c.value
            }
        }
        return matched.takeIf { it.isNotEmpty() }?.entries?.joinToString("; ") { "${it.key}=${it.value}" }
    }

    @Synchronized
    private fun storeCookies(host: String, setCookie: List<String>?) {
        if (setCookie.isNullOrEmpty()) return
        loadPersistedCookies()
        var changed = false
        for (header in setCookie) {
            val parts = header.split(';')
            val pair = parts.firstOrNull() ?: continue
            val name = pair.substringBefore('=', "").trim()
            if (name.isEmpty()) continue
            val value = pair.substringAfter('=', "").trim()
            var domain = host.lowercase()
            var path = "/"
            var expired = false
            for (i in 1 until parts.size) {
                val attr = parts[i].trim()
                val k = attr.substringBefore('=').trim().lowercase()
                val v = attr.substringAfter('=', "").trim()
                when (k) {
                    "domain" -> if (v.isNotEmpty()) {
                        val cleaned = v.lowercase().trimStart('.')
                        if (cleaned.isNotEmpty() && (host.lowercase() == cleaned || host.lowercase().endsWith(".$cleaned"))) {
                            domain = ".$cleaned"
                        }
                    }
                    "path" -> if (v.startsWith("/")) path = v
                    "max-age" -> if ((v.toLongOrNull() ?: 1L) <= 0L) expired = true
                    "expires" -> if (v.contains("1970")) expired = true
                }
            }
            cookies.removeAll { it.domain == domain && it.path == path && it.name == name }
            if (!expired && value.isNotEmpty()) {
                cookies.add(StoredCookie(domain, path, name, value))
            }
            changed = true
        }
        if (changed) persistCookies()
    }

    // ---- storage -------------------------------------------------------------------------

    private fun storageCall(purpose: String, action: String, args: JSONArray): Any? {
        if (!permissions.storage) throw MorneyeException("Storage permission denied")
        val saved = storage.read(addonKey, purpose)
        val key = args.optString(0)
        return when (action) {
            "get" -> JSONObject().put("found", saved.has(key)).put("value", if (saved.has(key)) saved.get(key) else JSONObject.NULL)
            "clear" -> { storage.write(addonKey, purpose, JSONObject()); JSONObject().put("success", true) }
            "remove" -> { saved.remove(key); storage.write(addonKey, purpose, saved); JSONObject().put("success", true) }
            "set" -> {
                saved.put(key, if (args.isNull(1)) JSONObject.NULL else args.get(1))
                if (saved.toString().length > 4 * 1024 * 1024) throw MorneyeException("Add-on storage is full")
                storage.write(addonKey, purpose, saved)
                JSONObject().put("success", true)
            }
            else -> throw MorneyeException("Unsupported storage call: $action")
        }
    }

    // ---- url -----------------------------------------------------------------------------

    private fun parseUrl(input: String, base: String?): JSONObject {
        val uri = (if (base == null) URI(input) else URI(base).resolve(input))
        val scheme = uri.scheme ?: throw MorneyeException("Invalid URL")
        val path = if (uri.rawPath.isNullOrEmpty() && uri.host != null) "/" else uri.rawPath ?: ""
        val defaultPort = (scheme == "https" && uri.port == 443) || (scheme == "http" && uri.port == 80)
        val port = if (uri.port > 0 && !defaultPort) "${uri.port}" else ""
        val host = uri.host ?: ""
        val hostWithPort = if (port.isEmpty()) host else "$host:$port"
        val info = (uri.rawUserInfo ?: "").split(":", limit = 2)
        val search = uri.rawQuery?.takeIf { it.isNotEmpty() }?.let { "?$it" } ?: ""
        val hash = uri.rawFragment?.takeIf { it.isNotEmpty() }?.let { "#$it" } ?: ""
        val href = StringBuilder().append(scheme).append(":")
        if (uri.host != null) href.append("//").append(uri.rawAuthority ?: hostWithPort)
        href.append(path).append(search).append(hash)
        return JSONObject()
            .put("href", href.toString())
            .put("origin", if (uri.host != null) "$scheme://$hostWithPort" else "null")
            .put("protocol", "$scheme:")
            .put("host", hostWithPort)
            .put("hostname", host)
            .put("port", port)
            .put("pathname", path)
            .put("search", search)
            .put("hash", hash)
            .put("username", info.firstOrNull() ?: "")
            .put("password", info.getOrNull(1) ?: "")
    }

    private fun decodeForm(value: String) = try { URLDecoder.decode(value, "UTF-8") } catch (_: Exception) { value.replace('+', ' ') }

    private fun queryEntries(init: Any?): List<Pair<String, String>> = when (init) {
        is JSONArray -> (0 until init.length()).mapNotNull { i ->
            init.optJSONArray(i)?.takeIf { it.length() >= 2 }?.let { it.get(0).toString() to it.get(1).toString() }
        }
        is JSONObject -> init.keys().asSequence().map { it to init.get(it).toString() }.toList()
        else -> {
            val text = (init?.toString() ?: "").removePrefix("?")
            text.split('&').filter { it.isNotEmpty() }.map { part ->
                if (part.contains('=')) decodeForm(part.substringBefore('=')) to decodeForm(part.substringAfter('='))
                else decodeForm(part) to ""
            }
        }
    }

    private fun entriesJson(entries: List<Pair<String, String>>) =
        JSONArray().also { a -> entries.forEach { a.put(JSONArray().put(it.first).put(it.second)) } }

    private fun encodeQuery(entries: Any?): String =
        queryEntries(entries).joinToString("&") { "${URLEncoder.encode(it.first, "UTF-8")}=${URLEncoder.encode(it.second, "UTF-8")}" }

    // ---- matching / filenames -------------------------------------------------------------

    private fun normalize(value: String) = value.lowercase()
        .replace(Regex("""\s*[(\[](?:feat\.?|ft\.?|with|remaster(?:ed)?|official).*?[)\]]"""), "")
        .replace(Regex("[^a-z0-9 ]"), "")
        .replace(Regex("\\s+"), " ")
        .trim()

    private fun compare(left: String, right: String): Double {
        val a = left.trim().lowercase().toByteArray(Charsets.UTF_8)
        val b = right.trim().lowercase().toByteArray(Charsets.UTF_8)
        if (a.isEmpty() || b.isEmpty()) return 0.0
        if (a.size > 2000 || b.size > 2000) throw MorneyeException("Matching input is too long")
        var row = IntArray(b.size + 1) { it }
        for (i in 1..a.size) {
            val next = IntArray(b.size + 1).also { it[0] = i }
            for (j in 1..b.size) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                next[j] = minOf(next[j - 1] + 1, row[j] + 1, row[j - 1] + cost)
            }
            row = next
        }
        return 1.0 - row[b.size].toDouble() / maxOf(a.size, b.size)
    }

    private fun sanitize(value: Any?): String {
        var text = (value?.toString() ?: "").replace(Regex("""[<>:"/\\|?*\x00-\x1f]"""), "_")
        text = text.replace(Regex("[. ]+$"), "")
        return if (text.length > 180) text.substring(0, 180) else text
    }

    private fun gobackend(action: String, args: JSONArray): Any? = when (action) {
        "sanitizeFilename" -> sanitize(args.opt(0))
        "buildFilename" -> {
            val values = args.optJSONObject(1) ?: JSONObject()
            sanitize(args.optString(0).replace(Regex("""\{([^}]+)\}""")) { m -> values.opt(m.groupValues[1])?.toString() ?: "" })
        }
        "getLocalTime" -> {
            val now = java.util.Calendar.getInstance()
            JSONObject().put("hour", now.get(java.util.Calendar.HOUR_OF_DAY)).put("minute", now.get(java.util.Calendar.MINUTE))
                .put("second", now.get(java.util.Calendar.SECOND)).put("timezone", now.timeZone.id)
                .put("offset", now.timeZone.getOffset(now.timeInMillis) / 1000)
        }
        "checkISRCExists" -> JSONObject().put("exists", false).put("file_path", "")
        "addToISRCIndex" -> JSONObject().put("success", true)
        "getLyricsLRC" -> JSONObject().put("lyrics", "").put("lrc", "")
        else -> JSONObject().put("success", false).put("error", "gobackend.$action is not supported in this build yet")
    }

    // ---- utils ---------------------------------------------------------------------------

    private suspend fun utils(action: String, args: JSONArray): Any? {
        fun arg(i: Int): Any? = if (i < args.length() && !args.isNull(i)) args.get(i) else null
        fun text(i: Int) = arg(i)?.toString() ?: "null"
        fun keyBytes(v: Any?): ByteArray = if (v is JSONArray || v is JSONObject) bytesOf(v) else (v?.toString() ?: "").toByteArray(Charsets.UTF_8)
        return when (action) {
            "isDownloadCancelled", "isRequestCancelled" -> false
            "appVersion" -> MorneyePackages.currentCompatVersion()
            "appUserAgent" -> "Lokal/$appVersion Morneye-compatible/${MorneyePackages.currentCompatVersion()}"
            "randomUserAgent" -> "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/130.0.0.0 Safari/537.36"
            "setDownloadStatus" -> true
            "getResolutionRemainingMs" -> 60_000
            "sleep" -> { delay((arg(0) as? Number)?.toLong()?.coerceIn(0, 300_000) ?: 0); true }
            "base64Encode" -> Base64.encodeToString(text(0).toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
            "base64Decode" -> try { String(decodeB64(text(0)), Charsets.UTF_8) } catch (_: Exception) { "" }
            "md5" -> hex(MessageDigest.getInstance("MD5").digest(text(0).toByteArray(Charsets.UTF_8)))
            "sha256" -> hex(MessageDigest.getInstance("SHA-256").digest(text(0).toByteArray(Charsets.UTF_8)))
            "hmacSHA256" -> hex(hmac("HmacSHA256", text(1).toByteArray(Charsets.UTF_8), text(0).toByteArray(Charsets.UTF_8)))
            "hmacSHA256Base64" -> Base64.encodeToString(hmac("HmacSHA256", text(1).toByteArray(Charsets.UTF_8), text(0).toByteArray(Charsets.UTF_8)), Base64.NO_WRAP)
            "hmacSHA1" -> bytesJson(hmac("HmacSHA1", keyBytes(arg(0)), keyBytes(arg(1))))
            "encrypt", "decrypt" -> try {
                val derived = MessageDigest.getInstance("SHA-256").digest(text(1).toByteArray(Charsets.UTF_8))
                val data = if (action == "decrypt") {
                    String(MorneyeBridge.nativeOpen(decodeB64(text(0)), derived), Charsets.UTF_8)
                } else {
                    val nonce = ByteArray(12).also { random.nextBytes(it) }
                    Base64.encodeToString(MorneyeBridge.nativeSeal(text(0).toByteArray(Charsets.UTF_8), derived, nonce), Base64.NO_WRAP)
                }
                JSONObject().put("success", true).put("data", data)
            } catch (error: Throwable) {
                JSONObject().put("success", false).put("error", error.message ?: "Cipher failed")
            }
            "encryptBlockCipher", "decryptBlockCipher" -> try {
                val input = encodedBytes(arg(0), (arg(4) as? JSONObject)?.optString("inputEncoding"))
                val algo = text(1)
                val mode = text(2)
                val opts = arg(4) as? JSONObject ?: arg(5) as? JSONObject ?: JSONObject()
                val key = encodedBytes(arg(3), opts.optString("keyEncoding").ifBlank { null })
                val iv = encodedBytes(opts.opt("iv") ?: arg(4), opts.optString("ivEncoding").ifBlank { null })
                val pkcs7 = opts.optBoolean("padding", mode.equals("cbc", true))
                val out = MorneyeBridge.nativeCipher(input, algo, mode, key, iv, pkcs7, action == "decryptBlockCipher")
                JSONObject().put("success", true).put("data", Base64.encodeToString(out, Base64.NO_WRAP)).put("bytes", bytesJson(out))
            } catch (error: Throwable) {
                JSONObject().put("success", false).put("error", error.message ?: "Block cipher failed")
            }
            "decryptCTRSegments" -> try {
                val segments = arg(0) as? JSONArray ?: JSONArray()
                val key = encodedBytes(arg(1), null)
                val baseIv = encodedBytes(arg(2), null)
                val outArr = JSONArray()
                for (i in 0 until segments.length()) {
                    val segBytes = encodedBytes(segments.opt(i), null)
                    val dec = MorneyeBridge.nativeCipher(segBytes, "aes", "ctr", key, baseIv, false, true)
                    outArr.put(Base64.encodeToString(dec, Base64.NO_WRAP))
                }
                JSONObject().put("success", true).put("segments", outArr)
            } catch (error: Throwable) {
                JSONObject().put("success", false).put("error", error.message ?: "CTR segment decryption failed")
            }
            "generateKey" -> {
                val length = (arg(0) as? Number)?.toInt() ?: 32
                if (length < 1 || length > 4096) {
                    JSONObject().put("success", false).put("error", "Invalid key length")
                } else {
                    val key = ByteArray(length).also { random.nextBytes(it) }
                    JSONObject().put("success", true).put("key", Base64.encodeToString(key, Base64.NO_WRAP)).put("hex", hex(key))
                }
            }
            else -> JSONObject().put("success", false).put("error", "utils.$action is not supported in this build yet")
        }
    }

    private fun hmac(algorithm: String, key: ByteArray, data: ByteArray): ByteArray =
        Mac.getInstance(algorithm).apply { init(SecretKeySpec(key, algorithm)) }.doFinal(data)
}
