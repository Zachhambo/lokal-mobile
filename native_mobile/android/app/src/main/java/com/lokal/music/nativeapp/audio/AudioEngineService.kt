package com.lokal.music.nativeapp.audio

import android.app.PendingIntent
import android.content.Intent
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.lokal.music.nativeapp.MainActivity
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Response
import java.util.Collections
import java.util.LinkedHashMap
import java.util.concurrent.TimeUnit

/**
 * Bounded, host-scoped registry of per-URL HTTP headers (e.g. Kouzu Bearer key, WebDAV Basic Auth,
 * HLS/DASH manifest auth headers) injected into ExoPlayer requests across MediaController IPC boundaries.
 * Strips sensitive auth headers on cross-origin redirects to avoid CDN HTTP 400/403.
 */
object StreamHeaderStore {
    private const val MAX_ENTRIES = 64
    private data class Entry(val host: String, val headers: Map<String, String>)

    private val entries: MutableMap<String, Entry> = Collections.synchronizedMap(
        object : LinkedHashMap<String, Entry>(MAX_ENTRIES, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Entry>?): Boolean =
                size > MAX_ENTRIES
        }
    )

    private val hostEntries: MutableMap<String, Map<String, String>> = Collections.synchronizedMap(
        object : LinkedHashMap<String, Map<String, String>>(MAX_ENTRIES, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Map<String, String>>?): Boolean =
                size > MAX_ENTRIES
        }
    )

    fun isSensitiveHeader(name: String): Boolean {
        val lower = name.lowercase()
        return lower == "authorization" ||
            lower == "cookie" ||
            lower == "x-api-key" ||
            (lower.startsWith("x-") && lower.contains("token"))
    }

    fun register(uri: String, headers: Map<String, String>) {
        if (uri.isNotBlank() && headers.isNotEmpty()) {
            val host = runCatching { Uri.parse(uri).host?.lowercase().orEmpty() }.getOrDefault("")
            val copy = HashMap(headers)
            entries[uri] = Entry(host, copy)
            if (host.isNotEmpty()) {
                hostEntries[host] = copy
            }
        }
    }

    fun lookup(uri: String): Map<String, String>? {
        val targetHost = runCatching { Uri.parse(uri).host?.lowercase().orEmpty() }.getOrDefault("")
        entries[uri]?.let { exact ->
            return if (exact.host.isNotEmpty() && targetHost.isNotEmpty() &&
                targetHost != exact.host && !targetHost.endsWith(".${exact.host}")
            ) {
                exact.headers.filterKeys { !isSensitiveHeader(it) }
            } else {
                exact.headers
            }
        }
        if (targetHost.isEmpty()) return null
        // Exact host match first for HLS/DASH child manifests and media segments (.ts/.m4s/.aac).
        hostEntries[targetHost]?.let { return it }
        // Parent domain match (same-site subdomains only, never cross-origin).
        synchronized(hostEntries) {
            for ((host, headers) in hostEntries) {
                if (host.isNotEmpty() && targetHost.endsWith(".$host")) {
                    return headers
                }
            }
        }
        return null
    }
}

private const val DEFAULT_STREAM_USER_AGENT =
    "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Mobile Safari/537.36"

private class SafeRedirectInterceptor(private val maxRedirects: Int = 5) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        var request = chain.request()
        if (request.header("User-Agent").isNullOrBlank()) {
            request = request.newBuilder().header("User-Agent", DEFAULT_STREAM_USER_AGENT).build()
        }
        var response = chain.proceed(request)
        var redirects = 0
        while (response.code in setOf(301, 302, 303, 307, 308) && redirects < maxRedirects) {
            val location = response.header("Location") ?: break
            val nextUrl = request.url.resolve(location) ?: break
            val prevHost = request.url.host.lowercase()
            val nextHost = nextUrl.host.lowercase()
            val crossHost = nextHost != prevHost
            val builder = request.newBuilder().url(nextUrl)
            if (crossHost) {
                for (name in request.headers.names()) {
                    if (StreamHeaderStore.isSensitiveHeader(name)) {
                        builder.removeHeader(name)
                    }
                }
            }
            if (response.code == 303 || ((response.code == 301 || response.code == 302) && request.method == "POST")) {
                builder.method("GET", null)
            }
            response.close()
            request = builder.build()
            response = chain.proceed(request)
            redirects++
        }
        return response
    }
}

class AudioEngineService : MediaSessionService() {
    private var mediaSession: MediaSession? = null

    companion object {
        @Volatile
        var skipSilenceRequested: Boolean = false
            private set

        @Volatile
        private var activePlayerRef: ExoPlayer? = null

        fun setSkipSilence(enabled: Boolean) {
            skipSilenceRequested = enabled
            activePlayerRef?.let { p ->
                p.applicationLooper.let { looper ->
                    android.os.Handler(looper).post {
                        runCatching { p.skipSilenceEnabled = enabled }
                    }
                }
            }
        }
    }

    @OptIn(UnstableApi::class)
    override fun onCreate() {
        super.onCreate()
        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()

        val okHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .addInterceptor(SafeRedirectInterceptor(maxRedirects = 5))
            .build()

        val httpFactory = OkHttpDataSource.Factory(okHttpClient)
            .setUserAgent(DEFAULT_STREAM_USER_AGENT)
        val baseFactory = DefaultDataSource.Factory(this, httpFactory)
        val resolvingFactory = ResolvingDataSource.Factory(baseFactory) { spec: DataSpec ->
            val headers = StreamHeaderStore.lookup(spec.uri.toString())
            if (!headers.isNullOrEmpty()) {
                spec.buildUpon().setHttpRequestHeaders(headers).build()
            } else {
                spec
            }
        }

        val player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(resolvingFactory))
            .setAudioAttributes(audioAttributes, true)
            .setHandleAudioBecomingNoisy(true)
            .build()
        player.skipSilenceEnabled = skipSilenceRequested
        activePlayerRef = player

        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val sessionActivity = PendingIntent.getActivity(
            this,
            0,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        mediaSession = MediaSession.Builder(this, player)
            .setId("LokalNativeMediaSession")
            .setSessionActivity(sessionActivity)
            .build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? =
        mediaSession

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Swiping the app out of Recents must stop playback, notification, and the service completely.
        mediaSession?.player?.let { p ->
            p.pause()
            p.stop()
            p.clearMediaItems()
        }
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        activePlayerRef = null
        mediaSession?.run {
            player.release()
            release()
        }
        mediaSession = null
        super.onDestroy()
    }
}
