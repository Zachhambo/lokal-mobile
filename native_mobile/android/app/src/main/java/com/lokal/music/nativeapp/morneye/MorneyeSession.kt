package com.lokal.music.nativeapp.morneye

import android.net.Uri
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.security.MessageDigest
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * 1:1 Android port of Flutter's `morneye_session.dart` (`MorneyeSignedSession`):
 * HMAC-SHA256 rolling-window signed gateway sessions, grant exchange, automatic refresh,
 * persistent 429 cooldown, 503 provider retries, and 401/428 verification handling.
 */
class MorneyeSignedSession(
    private val config: JSONObject,
    private val storage: MorneyeStorage,
    private val permissions: MorneyePermissions,
    private val appVersion: String,
    ownerKey: String
) {
    private val random = SecureRandom()
    private val flightMutex = Mutex()
    private val namespace: String = sha256Hex(
        listOf(
            config.optString("namespace").ifBlank { ownerKey },
            config.optString("baseUrl"),
            config.optString("appVersion").ifBlank { "ext-1.0" },
            config.optString("platform").ifBlank { "extension" }
        ).joinToString("\n")
    )

    private val cfgAppVersion = config.optString("appVersion").ifBlank { "ext-1.0" }
    private val cfgPlatform = config.optString("platform").ifBlank { "extension" }
    private val endpoints = config.optJSONObject("endpoints") ?: JSONObject()
    private val callbackUrl = config.optString("callbackUrl").ifBlank { "spotiflac://session-grant" }

    @Volatile private var pendingUrl: String? = null
    @Volatile private var pendingState: String? = null
    @Volatile private var pendingCreatedMs: Long = 0L
    @Volatile private var pendingGrant: String? = null
    @Volatile private var blocked: Boolean = false
    @Volatile private var generation: Int = 0

    private fun randomHex(bytes: Int): String =
        ByteArray(bytes).also { random.nextBytes(it) }.joinToString("") { "%02x".format(it) }

    private fun randomToken(bytes: Int): String =
        Base64.encodeToString(
            ByteArray(bytes).also { random.nextBytes(it) },
            Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
        )

    private fun sha256Hex(input: String): String =
        MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    private fun hmacB64Url(key: ByteArray, value: String): String {
        val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(key, "HmacSHA256")) }
        return Base64.encodeToString(
            mac.doFinal(value.toByteArray(Charsets.UTF_8)),
            Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
        )
    }

    private fun isoNowMs(): String {
        val fmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US)
        fmt.timeZone = TimeZone.getTimeZone("UTC")
        return fmt.format(Date())
    }

    private fun parseIsoMs(raw: String): Long? {
        if (raw.isBlank()) return null
        return try {
            val cleaned = raw.replace(Regex("""\.(\d{3})\d*Z$"""), ".$1Z")
            val fmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US)
            fmt.timeZone = TimeZone.getTimeZone("UTC")
            fmt.parse(cleaned)?.time
        } catch (_: Exception) {
            try {
                val fmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
                fmt.timeZone = TimeZone.getTimeZone("UTC")
                fmt.parse(raw)?.time
            } catch (_: Exception) {
                null
            }
        }
    }

    private fun record(): JSONObject {
        val rec = storage.read(namespace, "session")
        if (rec.optString("install_id").isBlank()) {
            rec.put("install_id", randomHex(16))
            storage.write(namespace, "session", rec)
        }
        return rec
    }

    private fun save(rec: JSONObject) = storage.write(namespace, "session", rec)

    fun usable(rec: JSONObject = record()): Boolean {
        val exp = parseIsoMs(rec.optString("expires_at")) ?: return false
        return rec.optString("session_id").isNotBlank() &&
            rec.optString("session_secret").isNotBlank() &&
            exp > System.currentTimeMillis()
    }

    fun isReady(): Boolean = usable() && !blocked

    fun endpoint(path: String): String {
        val base = config.getString("baseUrl").trimEnd('/')
        val baseUri = Uri.parse(base)
        val full = "$base/${path.trimStart('/')}"
        val uri = Uri.parse(full)
        val basePath = baseUri.path.orEmpty().trimEnd('/')
        if (uri.scheme != baseUri.scheme || uri.authority != baseUri.authority ||
            !uri.path.orEmpty().startsWith("$basePath/")
        ) {
            throw MorneyeException("Signed-session path escaped its base URL")
        }
        return full
    }

    fun status(): JSONObject {
        val rec = record()
        return JSONObject()
            .put("authenticated", usable(rec) && !blocked)
            .put("verification_required", pendingUrl != null)
            .put("expires_at", rec.optString("expires_at"))
            .put("session_id", rec.optString("session_id"))
            .put("install_id", rec.optString("install_id"))
            .put("app_version", cfgAppVersion)
            .put("platform", cfgPlatform)
            .put("auth_url", pendingUrl ?: "")
    }

    fun clear(): JSONObject {
        val rec = record()
        generation++
        save(JSONObject().put("install_id", rec.optString("install_id")))
        pendingUrl = null
        pendingState = null
        pendingGrant = null
        blocked = false
        return JSONObject().put("success", true)
    }

    private fun verification(): JSONObject = JSONObject()
        .put("ok", false)
        .put("status", 428)
        .put("statusCode", 428)
        .put("code", "VERIFY_REQUIRED")
        .put("error_code", "VERIFY_REQUIRED")
        .put("needsVerification", true)
        .put("error", "VERIFY_REQUIRED")
        .put("auth_url", pendingUrl ?: "")
        .put("open_auth_url", pendingUrl ?: "")

    private fun rateLimitError(): String? {
        val until = storage.read(namespace, "ratelimit").optLong("until", 0L)
        val rem = until - System.currentTimeMillis()
        if (rem <= 0L) return null
        val secs = ((rem + 999L) / 1000L)
        return "The add-on service is rate limiting requests (HTTP 429). Try again in $secs seconds."
    }

    private fun rememberRateLimit(statusHeaders: Map<String, String>, body: String) {
        val contract = try { JSONObject(body) } catch (_: Exception) { JSONObject() }
        val rawHeader = statusHeaders.entries.firstOrNull { it.key.equals("retry-after", true) }?.value
        val headerSec = rawHeader?.toDoubleOrNull() ?: 0.0
        val bodySec = contract.optDouble("retry_after_seconds", 0.0).takeIf { !it.isNaN() } ?: 0.0
        val secs = maxOf(headerSec, bodySec).let { if (it <= 0.0) 60 else kotlin.math.ceil(it).toInt() }
        val until = System.currentTimeMillis() + secs * 1000L
        val prev = storage.read(namespace, "ratelimit").optLong("until", 0L)
        storage.write(namespace, "ratelimit", JSONObject().put("until", maxOf(prev, until)))
    }

    private fun signedHeaders(rec: JSONObject, method: String, url: String, body: String): Map<String, String> {
        val prefix = config.optString("headerPrefix").ifBlank { "X-Sig-" }
        val timestamp = isoNowMs()
        val bodyHash = sha256Hex(body)
        val windowSec = config.optInt("timeWindowSeconds", 300).coerceAtLeast(1)
        val window = (System.currentTimeMillis() / 1000L) / windowSec
        val sessionId = rec.getString("session_id")
        val rolling = hmacB64Url(rec.getString("session_secret").toByteArray(Charsets.UTF_8), "$window:$sessionId")
        val nonce = randomHex(12)
        val path = Uri.parse(url).path ?: "/"
        val canonical = listOf(
            config.optString("schemeLabel").ifBlank { "SPOTIFLAC-HMAC-V1" },
            method.uppercase(Locale.US),
            path,
            "",
            bodyHash,
            timestamp,
            nonce,
            sessionId,
            cfgAppVersion,
            cfgPlatform
        ).joinToString("\n")
        return mapOf(
            "${prefix}Session" to sessionId,
            "${prefix}Timestamp" to timestamp,
            "${prefix}Nonce" to nonce,
            "${prefix}Body-SHA256" to bodyHash,
            "${prefix}Signature" to hmacB64Url(rolling.toByteArray(Charsets.UTF_8), canonical),
            "${prefix}App-Version" to cfgAppVersion,
            "${prefix}Platform" to cfgPlatform
        )
    }

    private suspend fun httpJson(
        urlStr: String,
        method: String = "GET",
        body: String = "",
        headers: Map<String, String> = emptyMap()
    ): Triple<Int, Map<String, String>, String> = withContext(Dispatchers.IO) {
        val url = MorneyeNetwork.validate(urlStr, permissions)
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = method.uppercase(Locale.US)
            connectTimeout = 15_000
            readTimeout = 30_000
            instanceFollowRedirects = false
            setRequestProperty("Accept", "application/json")
            if (headers.keys.none { it.equals("user-agent", true) }) {
                setRequestProperty("User-Agent", "Lokal/$cfgAppVersion Morneye-compatible/${MorneyePackages.currentCompatVersion()}")
            }
            headers.forEach { (k, v) -> setRequestProperty(k, v) }
            if (body.isNotEmpty() && method.uppercase(Locale.US) !in setOf("GET", "HEAD")) {
                doOutput = true
                if (!headers.keys.any { it.equals("content-type", true) }) {
                    setRequestProperty("Content-Type", "application/json")
                }
                outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
        }
        val status = conn.responseCode
        val respHeaders = LinkedHashMap<String, String>()
        conn.headerFields.forEach { (k, v) ->
            if (k != null && !v.isNullOrEmpty()) respHeaders[k.lowercase(Locale.US)] = v.joinToString(", ")
        }
        val stream = if (status in 200..399) conn.inputStream else conn.errorStream
        val text = stream?.use { input ->
            val out = ByteArrayOutputStream()
            val buf = ByteArray(16 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                out.write(buf, 0, n)
                if (out.size() > 8 * 1024 * 1024) break
            }
            String(out.toByteArray(), Charsets.UTF_8)
        } ?: ""
        conn.disconnect()
        Triple(status, respHeaders, text)
    }

    suspend fun bootstrap(): Boolean = flightMutex.withLock {
        val gen = generation
        val rec = record()
        val bootPath = endpoints.optString("bootstrap").ifBlank { "/bootstrap" }
        val baseUrl = Uri.parse(endpoint(bootPath)).buildUpon()
            .appendQueryParameter("app_version", cfgAppVersion)
            .appendQueryParameter("install_id", rec.getString("install_id"))
            .build().toString()
        val (status, _, bodyText) = httpJson(baseUrl)
        if (status !in 200..299) throw MorneyeException("Signed-session bootstrap returned HTTP $status")
        val body = JSONObject(bodyText)
        if (gen != generation) throw MorneyeException("Session changed during authentication")
        if (body.optString("session_id").isNotBlank() &&
            body.optString("session_secret").isNotBlank() &&
            body.optString("expires_at").isNotBlank()
        ) {
            body.keys().forEach { k -> rec.put(k, body.get(k)) }
            save(rec)
            pendingUrl = null
            pendingState = null
            blocked = false
            return@withLock true
        }
        var authUrl = body.optString("auth_url").ifBlank { body.optString("challenge_url") }
        var state = randomToken(24)
        if (authUrl.isBlank() && body.optString("challenge_id").isNotBlank()) {
            val cb = Uri.parse(callbackUrl).buildUpon()
                .appendQueryParameter("cb_version", "v2grant")
                .appendQueryParameter("state", state)
                .build().toString()
            val chalPath = endpoints.optString("challenge").ifBlank { "/challenge" }
            authUrl = Uri.parse(endpoint(chalPath)).buildUpon()
                .appendQueryParameter("id", body.getString("challenge_id"))
                .appendQueryParameter("cb", cb)
                .build().toString()
        }
        if (authUrl.isBlank()) throw MorneyeException("Signed-session bootstrap gave no verification page")
        MorneyeNetwork.validate(authUrl, permissions)
        var challengeUri = Uri.parse(authUrl)
        val nested = challengeUri.getQueryParameter("cb")
            ?: challengeUri.getQueryParameter("callback_url")
            ?: challengeUri.getQueryParameter("redirect_uri")
        val nestedState = nested?.let { Uri.parse(it).getQueryParameter("state") }
        state = challengeUri.getQueryParameter("state") ?: nestedState ?: state
        if (challengeUri.getQueryParameter("state") == null && nestedState == null) {
            challengeUri = challengeUri.buildUpon().appendQueryParameter("state", state).build()
        }
        pendingUrl = challengeUri.toString()
        pendingState = state
        pendingCreatedMs = System.currentTimeMillis()
        false
    }

    private fun returnedGrant(uri: Uri): String? =
        listOf("grant", "code").firstNotNullOfOrNull { uri.getQueryParameter(it)?.takeIf { v -> v.isNotBlank() } }

    private fun callbackTarget(raw: String): Uri? {
        val uri = try { Uri.parse(raw) } catch (_: Exception) { return null }
        val expected = Uri.parse(callbackUrl)
        fun matches(t: Uri) = t.scheme == expected.scheme && t.authority == expected.authority && t.path == expected.path
        if (matches(uri)) return uri
        val nested = uri.getQueryParameter("cb") ?: return null
        val target = try { Uri.parse(nested) } catch (_: Exception) { return null }
        return if (matches(target) && returnedGrant(target) != null) target else null
    }

    fun isCallback(raw: String): Boolean = callbackTarget(raw) != null

    suspend fun callback(raw: String): JSONObject {
        val uri = callbackTarget(raw)
        val expected = Uri.parse(callbackUrl)
        val state = uri?.getQueryParameter("state")
        if (uri == null || uri.scheme != expected.scheme || uri.authority != expected.authority ||
            uri.path != expected.path || pendingUrl == null ||
            System.currentTimeMillis() - pendingCreatedMs > 3 * 60_000L ||
            state == null || state != pendingState
        ) {
            throw MorneyeException("Invalid or expired verification callback")
        }
        val grant = returnedGrant(uri)
            ?: throw MorneyeException("The verification page returned no grant. Please try verification again.")
        pendingGrant = grant
        return completeGrant(grant)
    }

    suspend fun completeGrant(grantOpt: String? = null): JSONObject {
        val grant = grantOpt?.takeIf { it.isNotBlank() } ?: pendingGrant
            ?: throw MorneyeException("No pending verification grant")
        val gen = generation
        val rec = record()
        val exchPath = endpoints.optString("exchange").ifBlank { "/session/exchange" }
        val body = JSONObject()
            .put("grant", grant)
            .put("install_id", rec.getString("install_id"))
            .put("app_version", cfgAppVersion)
            .put("platform", cfgPlatform)
            .toString()
        val (status, _, text) = httpJson(endpoint(exchPath), "POST", body)
        if (status !in 200..299) throw MorneyeException("Session exchange returned HTTP $status")
        val res = JSONObject(text)
        if (res.optString("session_id").isBlank() ||
            res.optString("session_secret").isBlank() ||
            res.optString("expires_at").isBlank()
        ) {
            throw MorneyeException("Session exchange omitted its session fields")
        }
        if (gen != generation) throw MorneyeException("Session changed during authentication")
        rec.put("session_id", res.getString("session_id"))
            .put("session_secret", res.getString("session_secret"))
            .put("expires_at", res.getString("expires_at"))
        save(rec)
        pendingUrl = null
        pendingState = null
        pendingGrant = null
        blocked = false
        return JSONObject().put("success", true)
    }

    private suspend fun maybeRefresh(rec: JSONObject) {
        val path = endpoints.optString("refresh").ifBlank { return }
        val exp = parseIsoMs(rec.optString("expires_at")) ?: return
        if (exp - System.currentTimeMillis() > 60 * 60_000L) return
        val gen = generation
        val url = endpoint(path)
        val body = JSONObject().put("install_id", rec.getString("install_id")).toString()
        val (status, _, text) = httpJson(url, "POST", body, signedHeaders(rec, "POST", url, body))
        if (status !in 200..299) return
        val next = try { JSONObject(text) } catch (_: Exception) { return }
        if (gen == generation && record().optString("session_id") == rec.optString("session_id")) {
            listOf("session_id", "session_secret", "expires_at").forEach { k ->
                if (next.has(k) && !next.isNull(k)) rec.put(k, next.get(k))
            }
            save(rec)
        }
    }

    suspend fun signedFetch(
        method: String,
        path: String,
        body: String = "",
        headers: Map<String, String> = emptyMap()
    ): JSONObject {
        rateLimitError()?.let {
            return JSONObject().put("ok", false).put("status", 429).put("statusCode", 429).put("error", it)
        }
        return try {
            var rec = record()
            if (!usable(rec) || blocked) {
                if (!bootstrap()) return verification()
                rec = record()
            }
            try { maybeRefresh(rec) } catch (_: Throwable) {}
            rec = record()
            for (attempt in 0 until 3) {
                val url = endpoint(path)
                val merged = LinkedHashMap<String, String>()
                merged.putAll(headers)
                merged.putAll(signedHeaders(rec, method, url, body))
                val (status, respHeaders, respBody) = httpJson(url, method, body, merged)
                if (status == 429) {
                    rememberRateLimit(respHeaders, respBody)
                    val err = rateLimitError() ?: "Rate limited"
                    com.lokal.music.nativeapp.core.LokalDiagnostics.warn("Stream", "Mornye signedFetch $method $path -> HTTP 429 ($err)")
                    return JSONObject().put("ok", false).put("status", 429).put("statusCode", 429).put("error", err)
                }
                val contract = try { JSONObject(respBody) } catch (_: Exception) { JSONObject() }
                val code = contract.optString("code").trim().uppercase(Locale.US)
                if (status == 503 && contract.optString("origin") == "provider" &&
                    code == "PROVIDER_UNAVAILABLE" && contract.optBoolean("retryable") && attempt < 2
                ) {
                    val waitSec = contract.optInt("retry_after_seconds", 1).coerceIn(1, 30)
                    delay(waitSec * 1000L)
                    continue
                }
                val authInvalid = status == 403 && code == "REQUEST_AUTH_INVALID"
                val reset = status == 401 && contract.optString("origin") == "gateway" &&
                    code == "SESSION_INVALID" && contract.optString("action") == "bootstrap_session"
                val verify = status == 428 && contract.optString("origin") == "gateway" &&
                    code == "VERIFY_REQUIRED" && contract.optString("action") == "verify"
                if (authInvalid && attempt < 1) {
                    try { maybeRefresh(rec) } catch (_: Throwable) {}
                    rec = record()
                    if (!usable(rec) && !bootstrap()) return verification()
                    rec = record()
                    continue
                }
                if ((reset || verify) && attempt < 1) {
                    if (reset) clear() else blocked = true
                    if (!bootstrap()) return verification()
                    rec = record()
                    continue
                }
                val headersObj = JSONObject()
                respHeaders.forEach { (k, v) -> headersObj.put(k, v) }
                val terminalClient = status in 400..499 && status != 408 && status != 429
                val retryMode = contract.optString("retry_mode").ifBlank { if (terminalClient) "none" else "" }
                val retrySeconds = contract.optDouble("retry_after_seconds", 0.0)
                val needsVerify = status == 428 || code == "VERIFY_REQUIRED"
                if (status !in 200..299) {
                    com.lokal.music.nativeapp.core.LokalDiagnostics.warn(
                        "Stream",
                        "Mornye signedFetch $method $path -> HTTP $status code=$code needsVerify=$needsVerify"
                    )
                }
                val out = JSONObject()
                    .put("ok", status in 200..299)
                    .put("status", status)
                    .put("statusCode", status)
                    .put("body", respBody)
                    .put("headers", headersObj)
                    .put("code", code)
                    .put("retryable", contract.optBoolean("retryable") && retryMode != "none")
                    .put("retryMode", retryMode)
                    .put("retryAfterSeconds", retrySeconds)
                    .put("needsVerification", needsVerify)
                if (code.isNotEmpty()) {
                    out.put("error_code", code)
                        .put("error_origin", contract.optString("origin"))
                        .put("error_action", contract.optString("action"))
                        .put("retry_after_seconds", retrySeconds)
                }
                return out
            }
            com.lokal.music.nativeapp.core.LokalDiagnostics.warn("Stream", "Mornye signedFetch $method $path -> exhausted retries")
            JSONObject().put("ok", false).put("status", 0).put("statusCode", 0).put("error", "Signed request failed")
        } catch (e: Throwable) {
            val msg = e.message ?: "Signed request failed"
            com.lokal.music.nativeapp.core.LokalDiagnostics.warn("Stream", "Mornye signedFetch $method $path threw: $msg")
            JSONObject().put("ok", false).put("status", 0).put("statusCode", 0).put("error", msg)
        }
    }
}
