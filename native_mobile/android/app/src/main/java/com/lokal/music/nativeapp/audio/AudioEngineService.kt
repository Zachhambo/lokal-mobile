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
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.lokal.music.nativeapp.MainActivity
import java.util.Collections
import java.util.LinkedHashMap

/**
 * Bounded, host-scoped registry of per-URL HTTP headers (e.g. Kouzu Bearer key, WebDAV Basic Auth)
 * injected into ExoPlayer requests across MediaController IPC boundaries.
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

    fun register(uri: String, headers: Map<String, String>) {
        if (uri.isNotBlank() && headers.isNotEmpty()) {
            val host = runCatching { Uri.parse(uri).host?.lowercase().orEmpty() }.getOrDefault("")
            entries[uri] = Entry(host, HashMap(headers))
        }
    }

    fun lookup(uri: String): Map<String, String>? {
        val exact = entries[uri] ?: return null
        val targetHost = runCatching { Uri.parse(uri).host?.lowercase().orEmpty() }.getOrDefault("")
        if (exact.host.isNotEmpty() && targetHost.isNotEmpty() &&
            targetHost != exact.host && !targetHost.endsWith(".${exact.host}")
        ) {
            return exact.headers.filterKeys { k ->
                !k.equals("Authorization", true) &&
                    !k.equals("Cookie", true) &&
                    !k.equals("X-API-Key", true)
            }
        }
        return exact.headers
    }
}

class AudioEngineService : MediaSessionService() {
    private var mediaSession: MediaSession? = null

    @OptIn(UnstableApi::class)
    override fun onCreate() {
        super.onCreate()
        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()

        val httpFactory = DefaultHttpDataSource.Factory()
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(15_000)
            .setReadTimeoutMs(30_000)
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
        mediaSession?.run {
            player.release()
            release()
        }
        mediaSession = null
        super.onDestroy()
    }
}
