package com.lokal.music.nativeapp.audio

import android.app.Activity
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.ContentValues
import android.database.ContentObserver
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.os.Environment
import android.provider.MediaStore
import android.media.audiofx.Equalizer
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.view.KeyEvent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.lokal.music.nativeapp.cast.CastManager
import com.lokal.music.nativeapp.core.FlutterMigration
import com.lokal.music.nativeapp.core.LokalCoreClient
import com.lokal.music.nativeapp.core.LokalDiagnostics
import com.lokal.music.nativeapp.core.SpotifyWebSession
import com.lokal.music.nativeapp.model.*
import java.io.File
import java.io.IOException
import java.net.URL
import java.lang.ref.WeakReference
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.guava.await
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

enum class OutputRouteType {
    SPEAKER,
    BLUETOOTH_HEADPHONES,
    BLUETOOTH_SPEAKER,
    WIRED_HEADPHONES,
    USB_DAC,
    CAST_REMOTE
}

data class MediaBatchScanState(
    val running: Boolean = false,
    val done: Int = 0,
    val total: Int = 0,
    val found: Int = 0,
    val status: String? = null
)

@androidx.compose.runtime.Immutable
data class PlaybackClockState(
    val positionMs: Long = 0L,
    val positionAnchorUptimeMs: Long = 0L,
    val durationMs: Long = 0L,
    val activeLyricLineIndex: Int? = null
)

data class LokalUiState(
    val tracks: List<Track> = emptyList(),
    val filteredTracks: List<Track> = emptyList(),
    val searchQuery: String = "",
    val recentlyPlayed: List<Track> = emptyList(),
    val smartMixes: List<SmartMix> = emptyList(),
    val playlists: List<Playlist> = emptyList(),
    val recap: RecapStats = RecapStats(0, 0.0, 0, 0, emptyList(), emptyList(), List(24) { 0 }),
    val recapSummary: RecapSummary = RecapSummary(),
    val isScanning: Boolean = false,
    val scanStatus: String? = null,

    // Active playback
    val queue: List<Track> = emptyList(),
    val currentIndex: Int = -1,
    val currentTrack: Track? = null,
    val playingFrom: String = "Library",
    val isPlaying: Boolean = false,
    val positionMs: Long = 0L,
    val positionAnchorUptimeMs: Long = 0L,
    val durationMs: Long = 0L,
    val shuffleEnabled: Boolean = false,
    val shuffleStatusMessage: String? = null,
    val repeatMode: RepeatMode = RepeatMode.OFF,
    val playbackSpeed: Float = 1.0f,
    val volume: Float = 0.85f,
    val sleepTimerRemainingSec: Int? = null,

    // EQ, Dolby Atmos / Spatial & Honest Signal Path
    val eqCatalog: EqCatalog = EqCatalog(emptyList(), emptyList()),
    val eqEnabled: Boolean = false,
    val activeEqPresetId: String = "flat",
    val customEqGainsDb: List<Float> = List(10) { 0f },
    val atmosMode: AtmosSpatialMode = AtmosSpatialMode.OFF,
    val atmosSpatialWidth: Int = 65,
    val atmosCapabilities: AtmosCapabilities = AtmosCapabilities(),
    val preferDolbyAtmos: Boolean = true,
    val signalPath: SignalPathVerdict? = null,

    // Synced Lyrics
    val lyricsAutoFetch: Boolean = true,
    val invertTrackSwipe: Boolean = false,
    val lyricsLoading: Boolean = false,
    val lyricsDocument: LyricsDocument? = null,
    val activeLyricLineIndex: Int? = null,
    val prioritizeSyllableLyrics: Boolean = true,
    val showLyricsTranslation: Boolean = true,
    val showLyricsRomanization: Boolean = false,
    val lyricsProviderOverride: String = "auto",
    val matchedMusicVideoId: String? = null,
    val musicVideoLoading: Boolean = false,
    val cachedMusicVideos: Map<String, MusicVideoMatch> = emptyMap(),
    val onlineLoadingStatus: String? = null,

    // Theme, Layout & Now Playing Appearance (1:1 AI Studio Design System)
    val themeId: LokalThemeId = LokalThemeId.DARK,
    val accentHex: Long = LokalThemeId.DARK.defaultAccentHex,
    val accentTheme: AccentTheme = AccentTheme.ACID_LIME,
    val layoutMode: LayoutMode = LayoutMode.ADAPTIVE,
    val playerArtworkStyle: PlayerArtworkStyle = PlayerArtworkStyle.COVER,
    val fullscreenCoverMode: Boolean = false,
    val showHomeGreeting: Boolean = true,
    val seekbarStyle: SeekbarStyle = SeekbarStyle.WAVEFORM,
    val backgroundBlurIntensity: Int = 78,
    val renderingBudget: RenderingBudget = RenderingBudget.FULL,
    val musicVideosEnabled: Boolean = true,
    val movingCoverProvider: String = "Apple Music",
    val motionCoversEnabled: Boolean = true,
    val motionCoverSources: Set<String> = setOf("apple", "tidal", "community", "m8tec", "spotify"),
    val motionSpotifyFirst: Boolean = false,
    val activeMotionCover: MotionCoverResult? = null,
    val perSongDisabledMotionIds: Set<String> = emptySet(),
    val librarySortOrder: LibrarySortOrder = LibrarySortOrder.MOST_RECENT,
    val minTrackDurationSec: Int = 30,
    val customMusicFolders: List<String> = emptyList(),
    val lyricsBatchScan: MediaBatchScanState = MediaBatchScanState(),
    val motionBatchScan: MediaBatchScanState = MediaBatchScanState(),
    val videoBatchScan: MediaBatchScanState = MediaBatchScanState(),
    val discoveryFeeds: Map<String, DiscoveryFeed> = emptyMap(),
    val discoveryLoadingProvider: String? = null,
    val artistPortraits: Map<String, String?> = emptyMap(),
    val fullPlayHistory: List<PlayHistoryEntry> = emptyList(),
    val activeRadioStationName: String? = null,
    val activeRadioStationIcon: String? = null,
    val crossfadeSec: Int = 0,
    val crossfadeCurve: String = "equal_power",
    val gapless: Boolean = true,
    val skipSilence: Boolean = false,
    val replayGain: Boolean = false,
    val replayGainMode: String = "off",
    val replayGainPreampDb: Float = 0f,
    val replayGainPreventClipping: Boolean = true,
    val duckOnInterruption: Boolean = true,
    val qualityCeiling: String = "Hi-Res",
    val ecoDataMode: Boolean = false,
    // Bit-Perfect USB DAC & Connection Behavior (1:1 Flutter parity)
    val bitPerfectUsbEnabled: Boolean = false,
    val autoEngageUsbDac: Boolean = true,
    val pauseOnUsbAttach: Boolean = false,
    val pauseOnUsbDetach: Boolean = true,
    val motionArtDuringBitPerfect: Boolean = false,
    val pauseOnBtDisconnect: Boolean = true,
    val resumeOnBtReconnect: Boolean = false,
    val bitPerfectVerified: Boolean = false,
    val bitPerfectStatusDetail: String = "Android OS mixer",
    val usbDacDevices: List<UsbDacInfo> = emptyList(),
    val linkAutoDiscovery: Boolean = false,
    val rotatingCd: Boolean = false,
    val hiddenShelves: Set<String> = emptySet(),

    // Home Discovery & Flow State
    val coverFlowSeed: Int = (System.currentTimeMillis() and 0x7FFFFFFF).toInt(),
    val coverFlowIndex: Int = -1,
    val enabledDiscoveryProviders: Set<String> = DiscoveryProviderId.configurable.map { it.id }.toSet(),
    val hiddenDiscoveryShelves: Set<String> = emptySet(),
    val discoveryShelfOrder: List<String> = DISCOVERY_SHELVES.map { it.id },
    val discoverySelectedSource: String = DiscoveryProviderId.LISTENBRAINZ.id,
    val followedArtists: Set<String> = emptySet(),
    val flowConfig: FlowConfig = FlowConfig(),
    val playbackError: String? = null,

    // Connected Accounts & YouTube Music / InnerTubeX Preferences
    val profileName: String = "Listener",
    val profileAvatarPath: String? = null,
    val savedOnlineAlbums: List<OnlineCatalogueAlbum> = emptyList(),
    val spotifyConnected: Boolean = false,
    val spotifyUsername: String = "",
    val youtubeMusicConnected: Boolean = false,
    val youtubeMusicUsername: String = "",
    val youtubeMusicResolverClient: String = "InnerTubeX",
    val youtubeMusicPoTokenSolver: Boolean = true,
    val youtubeMusicMatchVideos: Boolean = true,
    val lastFmConnected: Boolean = false,
    val lastFmUsername: String = "",
    val listenBrainzConnected: Boolean = false,
    val listenBrainzUsername: String = "",

    // Real Rust-backed Accounts, Online Sources, HTTP Add-ons, Network Servers & Radio
    val accountsStatus: AccountsStatus = AccountsStatus(),
    val onlineSourceConfig: OnlineSourceConfig = OnlineSourceConfig(),
    val httpAddons: List<HttpAddon> = emptyList(),
    val networkServers: List<NetworkServer> = emptyList(),
    val radioStations: List<RadioStation> = emptyList(),
    val radioRowMetadata: Map<String, RadioNowPlaying> = emptyMap(),
    val radioFavorites: List<RadioStation> = emptyList(),
    val radioCountryCode: String = "",
    val radioTag: String = "",
    val radioLosslessOnly: Boolean = false,
    val radioHasMore: Boolean = false,
    val radioLoading: Boolean = false,

    // Lokal Link v2 (Morneye-style Multi-Device Discovery, Remote & Handoff)
    val linkDiscoveryRunning: Boolean = false,
    val discoveredDevices: List<DiscoveredDevice> = emptyList(),
    val remoteState: DesktopRemoteState = DesktopRemoteState(),
    val remoteQueue: List<DesktopQueueItem> = emptyList(),
    val remoteLibraryResults: List<DesktopQueueItem> = emptyList(),
    val remotePin: String = "",
    val linkStatusMessage: String? = null,
    val isHandoffBusy: Boolean = false,

    // Active Audio Output Route & Casting (Google Cast / Sonos / DLNA)
    val activeOutputDeviceName: String = "Speaker",
    val activeOutputRouteType: OutputRouteType = OutputRouteType.SPEAKER,
    val castDevices: List<CastDevice> = emptyList(),
    val localOutputRoutes: List<LocalOutputRoute> = emptyList(),
    val activeCastDevice: CastDevice? = null,
    val isDiscoveringCast: Boolean = false,
    val castBusy: Boolean = false,
    val castError: String? = null
)

class PlayerController(
    private val context: Context,
    private val core: LokalCoreClient
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _state = MutableStateFlow(LokalUiState())
    val state: StateFlow<LokalUiState> = _state.asStateFlow()
    private val _clockState = MutableStateFlow(PlaybackClockState())
    val clockState: StateFlow<PlaybackClockState> = _clockState.asStateFlow()

    private var mediaController: MediaController? = null
    private var equalizer: Equalizer? = null
    private val castManager = CastManager(context)
    private var volumeObserver: ContentObserver? = null
    private var volumeReceiver: BroadcastReceiver? = null
    private var dlnaPollJob: Job? = null
    private var radioSearchJob: Job? = null
    private var radioSearchSeq: Int = 0
    private var librarySearchJob: Job? = null
    private var librarySearchSeq: Int = 0
    private var radioNowPlayingJob: Job? = null
    private data class CachedMotionEntry(val result: MotionCoverResult?)
    private var motionCoverJob: Job? = null
    private val motionCoverMemoryCache = java.util.concurrent.ConcurrentHashMap<String, CachedMotionEntry>()
    private var prefetchJob: Job? = null
    private val pendingDiscoveryMeta = java.util.concurrent.ConcurrentHashMap<String, DiscoveryTrack>()
    private val resolvedPendingCache = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, Track>>()
    private var lyricsBatchJob: Job? = null
    private var lyricsLoadJob: Job? = null
    private var motionBatchJob: Job? = null
    private var videoBatchJob: Job? = null
    private var onlinePlayJob: Job? = null
    private var lastIcyRaw: String? = null
    private var hostActivityRef: WeakReference<Activity>? = null
    private val spotifyMintMutex = Mutex()
    private var lastSpotifyMintFailUptimeMs: Long = 0L
    private val radioRowSemaphore = Semaphore(2)
    private val pendingRadioRowLookups = java.util.Collections.synchronizedSet(HashSet<String>())
    private val pendingPortraitLookups = java.util.Collections.synchronizedSet(HashSet<String>())
    private val audioManager: AudioManager? = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private val usbBitPerfect = UsbBitPerfectController(context) { reason ->
        _state.update { it.copy(bitPerfectVerified = false, bitPerfectStatusDetail = reason) }
        _state.value.currentTrack?.let { updateSignalPath(it) }
    }
    private val audioDeviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
            val prevRoute = _state.value.activeOutputRouteType
            refreshOutputDevice()
            refreshUsbDacDevices()
            val addedUsb = addedDevices?.any {
                it.type == AudioDeviceInfo.TYPE_USB_DEVICE ||
                    it.type == AudioDeviceInfo.TYPE_USB_HEADSET
            } == true
            val addedBt = addedDevices?.any {
                it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                    it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO
            } == true
            val st = _state.value
            if (addedUsb) {
                if (st.pauseOnUsbAttach && st.isPlaying) {
                    mediaController?.pause()
                }
                if (st.autoEngageUsbDac && !st.bitPerfectUsbEnabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    setBitPerfectUsbEnabled(true)
                } else {
                    st.currentTrack?.let { updateSignalPath(it) }
                }
            } else if (addedBt && prevRoute != OutputRouteType.BLUETOOTH_HEADPHONES && prevRoute != OutputRouteType.BLUETOOTH_SPEAKER) {
                if (st.resumeOnBtReconnect && st.currentTrack != null && !st.isPlaying) {
                    mediaController?.play()
                }
            }
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
            val removedUsb = removedDevices?.any {
                it.type == AudioDeviceInfo.TYPE_USB_DEVICE ||
                    it.type == AudioDeviceInfo.TYPE_USB_HEADSET
            } == true
            val removedBt = removedDevices?.any {
                it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                    it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO
            } == true
            refreshOutputDevice()
            refreshUsbDacDevices()
            val st = _state.value
            if (removedUsb) {
                usbBitPerfect.clear()
                _state.update { it.copy(bitPerfectVerified = false, bitPerfectStatusDetail = "No USB DAC connected") }
                if (st.pauseOnUsbDetach && st.isPlaying) {
                    mediaController?.pause()
                }
                st.currentTrack?.let { updateSignalPath(it) }
            }
            if (removedBt && st.pauseOnBtDisconnect && st.isPlaying) {
                mediaController?.pause()
            }
        }
    }
    private var sleepTimerJob: Job? = null
    private var remotePollJob: Job? = null
    private var discoveryPollJob: Job? = null
    private var lastRecordedTrackId: String? = null
    private var unshuffledQueue: List<Track> = emptyList()
    private var isReshufflingCycle: Boolean = false
    private data class PendingQueueApply(
        val ordered: List<Track>,
        val startIndex: Int,
        val startPositionMs: Long,
        val autoPlay: Boolean,
        val source: String
    )

    private var pendingQueueApply: PendingQueueApply? = null
    @Volatile
    private var hasDeferredRestoredTrack: Boolean = false
    private var lastPersistUptimeMs: Long = 0L
    private val deviceId: String = core.getSetting("device_id") ?: UUID.randomUUID().toString().also {
        core.setSetting("device_id", it)
    }

    init {
        loadInitialState()
        registerOutputDeviceCallback()
        registerHardwareVolumeSync()
        setupCastManager()
        refreshOutputDevice()
        connectMediaController()
        startPositionTicker()
    }

    private fun registerHardwareVolumeSync() {
        val syncVolume = {
            if (_state.value.activeCastDevice == null) {
                val vol = readSystemVolumeFraction()
                if (kotlin.math.abs(_state.value.volume - vol) > 0.001f) {
                    _state.update { it.copy(volume = vol) }
                }
            }
        }
        try {
            val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
                override fun onChange(selfChange: Boolean) { syncVolume() }
            }
            volumeObserver = observer
            context.contentResolver.registerContentObserver(Settings.System.CONTENT_URI, true, observer)
        } catch (_: Throwable) {}
        try {
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(ctx: Context?, intent: Intent?) {
                    if (intent?.action == "android.media.VOLUME_CHANGED_ACTION") syncVolume()
                }
            }
            volumeReceiver = receiver
            val filter = IntentFilter("android.media.VOLUME_CHANGED_ACTION")
            if (Build.VERSION.SDK_INT >= 33) {
                context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                @Suppress("DEPRECATION")
                context.registerReceiver(receiver, filter)
            }
        } catch (_: Throwable) {}
    }

    private fun setupCastManager() {
        castManager.onStatus = { posMs, durMs, playing, finished ->
            if (_state.value.activeCastDevice?.backend == "chromecast") {
                val safeDur = if (durMs > 0) durMs else _clockState.value.durationMs
                _clockState.value = _clockState.value.copy(
                    positionMs = posMs,
                    positionAnchorUptimeMs = SystemClock.uptimeMillis(),
                    durationMs = safeDur
                )
                val cur = _state.value
                if (cur.isPlaying != playing || (durMs > 0 && cur.durationMs != durMs)) {
                    _state.update {
                        it.copy(
                            durationMs = if (durMs > 0) durMs else it.durationMs,
                            isPlaying = playing
                        )
                    }
                }
                if (finished) nextTrack()
            }
        }
        castManager.onVolumeChanged = { vol ->
            if (_state.value.activeCastDevice?.backend == "chromecast") {
                _state.update { it.copy(volume = vol.toFloat().coerceIn(0f, 1f)) }
            }
        }
        castManager.onSessionEnded = {
            if (_state.value.activeCastDevice?.backend == "chromecast") {
                _state.update { it.copy(activeCastDevice = null) }
                refreshOutputDevice()
            }
        }
        castManager.start()
    }

    private fun registerOutputDeviceCallback() {
        try {
            audioManager?.registerAudioDeviceCallback(audioDeviceCallback, Handler(Looper.getMainLooper()))
        } catch (_: Throwable) {
        }
    }

    fun refreshOutputDevice() {
        val am = audioManager ?: return
        try {
            val outputs = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            val usb = outputs.firstOrNull {
                it.type == AudioDeviceInfo.TYPE_USB_DEVICE ||
                    it.type == AudioDeviceInfo.TYPE_USB_ACCESSORY ||
                    it.type == AudioDeviceInfo.TYPE_USB_HEADSET
            }
            val bt = outputs.firstOrNull {
                it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                    it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                    (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                        (it.type == AudioDeviceInfo.TYPE_BLE_HEADSET ||
                            it.type == AudioDeviceInfo.TYPE_BLE_SPEAKER ||
                            it.type == AudioDeviceInfo.TYPE_BLE_BROADCAST))
            }
            val wired = outputs.firstOrNull {
                it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                    it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET
            }

            fun cleanName(dev: AudioDeviceInfo, fallback: String): String {
                val raw = dev.productName?.toString()?.trim().orEmpty()
                if (raw.isBlank()) return fallback
                if (raw.equals(Build.MODEL, ignoreCase = true)) return fallback
                return raw
            }

            val (name, route) = when {
                usb != null -> cleanName(usb, "USB DAC") to OutputRouteType.USB_DAC
                bt != null -> {
                    val label = cleanName(bt, "Bluetooth")
                    val lower = label.lowercase()
                    val isSpeaker = lower.contains("speaker") || lower.contains("soundbar") ||
                        lower.contains("boombox") || lower.contains("homepod") || lower.contains("soundlink") ||
                        lower.contains("flip ") || lower.contains("charge ") || lower.contains("boom ")
                    val btRoute = if (isSpeaker || (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && bt.type == AudioDeviceInfo.TYPE_BLE_SPEAKER)) {
                        OutputRouteType.BLUETOOTH_SPEAKER
                    } else {
                        OutputRouteType.BLUETOOTH_HEADPHONES
                    }
                    label to btRoute
                }
                wired != null -> cleanName(wired, "Headphones") to OutputRouteType.WIRED_HEADPHONES
                else -> "Speaker" to OutputRouteType.SPEAKER
            }
            _state.update { it.copy(activeOutputDeviceName = name, activeOutputRouteType = route) }
        } catch (_: Throwable) {
        }
    }

    private fun loadInitialState() {
        scope.launch(Dispatchers.IO) {
            val savedAccent = AccentTheme.fromId(core.getSetting("accent_theme"))
            val savedThemeId = LokalThemeId.fromId(core.getSetting("theme_id"))
            val savedAccentHex = core.getSetting("accent_hex")?.toLongOrNull() ?: savedThemeId.defaultAccentHex
            val savedLayoutMode = LayoutMode.fromId(core.getSetting("layout_mode"))
            val savedArtworkStyle = core.getSetting("player_artwork_style")?.let {
                if (it.equals("canvas", ignoreCase = true)) PlayerArtworkStyle.COVER else PlayerArtworkStyle.fromId(it)
            } ?: if (core.getSetting("rotating_cd") == "true") PlayerArtworkStyle.ROTATING_CD else PlayerArtworkStyle.COVER
            val savedFullscreenCover = core.getSetting("fullscreen_cover_mode") == "true"
            val savedSeekbarStyle = SeekbarStyle.fromId(core.getSetting("seekbar_style"))
            val savedBlurIntensity = core.getSetting("bg_blur_intensity")?.toIntOrNull()?.coerceIn(20, 100) ?: 78
            val savedBudget = RenderingBudget.fromId(core.getSetting("rendering_budget"))
            val savedVideos = core.getSetting("music_videos_enabled") != "false"
            val savedMotionProvider = core.getSetting("moving_cover_provider") ?: "Apple Music"
            val savedPerSongDisabledMotion = (
                core.getSetting("per_song_disabled_motion").orEmpty().split(",") +
                    core.getSetting("motion_disabled_songs").orEmpty().split("\n")
                ).map { it.trim() }.filter { it.isNotEmpty() }.toSet()
            val savedAtmosMode = AtmosSpatialMode.OFF
            val savedPreferAtmos = core.getSetting("prefer_dolby_atmos") != "false"
            val atmosCaps = LokalAtmos.capabilities()
            val savedAtmosWidth = core.getSetting("atmos_width")?.toIntOrNull()?.coerceIn(10, 100) ?: 65
            val savedCrossfade = core.getSetting("crossfade_sec")?.toIntOrNull()?.coerceIn(0, 12) ?: 0
            val savedCrossfadeCurve = core.getSetting("crossfade_curve") ?: "equal_power"
            val savedGapless = core.getSetting("gapless") != "false"
            val savedSkipSilence = core.getSetting("skip_silence") == "true"
            val savedReplayGainMode = core.getSetting("replay_gain_mode")
                ?: if (core.getSetting("replay_gain") == "true") "track" else "off"
            val savedReplayGain = savedReplayGainMode != "off"
            val savedReplayGainPreamp = core.getSetting("replay_gain_preamp_db")?.toFloatOrNull()?.coerceIn(-18f, 18f) ?: 0f
            val savedReplayGainClipping = core.getSetting("replay_gain_prevent_clipping") != "false"
            val savedDuck = core.getSetting("duck_on_interruption") != "false"
            val savedBitPerfectUsb = core.getSetting("uac2_bit_perfect_enabled") == "true"
            val savedAutoEngageUsb = core.getSetting("uac2_auto_engage_usb_dac") != "false"
            val savedPauseUsbAttach = core.getSetting("pause_on_usb_attach") == "true"
            val savedPauseUsbDetach = core.getSetting("pause_on_usb_detach") != "false"
            val savedMotionInBp = core.getSetting("motion_art_during_bit_perfect") == "true"
            val savedPauseBtDisconnect = core.getSetting("pause_on_bt_disconnect") != "false"
            val savedResumeBtReconnect = core.getSetting("resume_on_bt_reconnect") == "true"
            val detectedDacs = usbBitPerfect.enumerateUsbDacs()
            AudioEngineService.setSkipSilence(savedSkipSilence && !savedBitPerfectUsb)
            val savedQualityCeiling = core.getSetting("quality_ceiling") ?: "Hi-Res"
            val savedEcoData = core.getSetting("eco_data_mode") == "true"
            val savedPrioritizeSyllable = core.getSetting("prioritize_syllable_lyrics") != "false"
            val savedShowTrans = core.getSetting("show_lyrics_translation") != "false"
            val savedShowRomaji = core.getSetting("show_lyrics_romanization") == "true"
            val savedEnabledProviders = core.getSetting("enabled_discovery_providers")
                ?.split(",")?.map { it.trim() }?.filter { it.isNotEmpty() }?.toSet()
                ?.takeIf { it.isNotEmpty() }
                ?: DiscoveryProviderId.configurable.map { it.id }.toSet()
            val savedHiddenDiscovery = core.getSetting("hidden_discovery_shelves").orEmpty()
                .split(",").map { it.trim() }.filter { it.isNotEmpty() }.toSet()
            val defaultShelfIds = DISCOVERY_SHELVES.map { it.id }
            val savedShelfOrderRaw = core.getSetting("discovery_shelf_order").orEmpty()
                .split(",").map { it.trim() }.filter { it in defaultShelfIds }.distinct()
            val savedDiscoveryOrder = savedShelfOrderRaw + defaultShelfIds.filter { it !in savedShelfOrderRaw }
            val savedSelectedSource = core.getSetting("discovery_selected_source")
                ?.takeIf { id -> DiscoveryProviderId.entries.any { it.id == id } }
                ?: DiscoveryProviderId.LISTENBRAINZ.id
            val radioFavorites = core.radioFavoritesList()
            val savedFollowedArtists = core.getSetting("followed_artists").orEmpty()
                .split("||").map { it.trim() }.filter { it.isNotEmpty() }.toSet()
            val savedProfileName = core.getSetting("profile_name")?.takeIf { it.isNotBlank() } ?: "Listener"
            val savedProfileAvatar = core.getSetting("profile_avatar_path")?.takeIf { it.isNotBlank() && File(it).exists() }
            val savedOnlineAlbums = parseSavedOnlineAlbums(core.getSetting("saved_online_albums_json"))
            val accountsStatus = core.accountsStatus()
            val onlineSourceConfig = core.sourcesGetConfig()
            val httpAddons = core.httpAddonsList()
            val networkServers = core.networkServersList()
            val savedYtmClient = core.getSetting("ytm_resolver_client") ?: "InnerTubeX"
            val savedYtmPo = core.getSetting("ytm_po_token_solver") != "false"
            val savedYtmMatchVideos = core.getSetting("ytm_match_videos") != "false"

            val lyricsOptIn = core.getSetting("lyrics_auto_fetch") != "false"
            val savedShowHomeGreeting = core.getSetting("show_home_greeting") != "false"
            val savedMotionEnabled = core.getSetting("motion_covers_enabled") != "false"
            val savedMotionSources = core.getSetting("motion_cover_sources")
                ?.split(",")?.map { it.trim().lowercase() }?.filter { it.isNotEmpty() }?.toSet()
                ?.takeIf { it.isNotEmpty() }
                ?: setOf("apple", "tidal", "community", "m8tec", "spotify")
            val savedMotionSpFirst = core.getSetting("motion_spotify_first") == "true"
            val savedLibrarySort = LibrarySortOrder.fromId(core.getSetting("library_sort_order"))
            val savedMinTrackDurationSec = core.getSetting("min_track_duration_sec")?.toIntOrNull()?.coerceAtLeast(0) ?: 30
            val savedCustomFolders = core.getSetting("custom_music_folders")
                ?.split("\n")
                ?.map { it.replace('\\', '/').trim().trim('/') }
                ?.filter { it.isNotEmpty() }
                ?.distinct()
                ?: emptyList()
            val invertSwipe = core.getSetting("swipe_queue_directions_reversed") == "true"
            val linkAuto = core.getSetting("link_auto_discovery") == "true"
            val hiddenShelves = core.getSetting("hidden_shelves").orEmpty()
                .split(",").map { it.trim() }.filter { it.isNotEmpty() }.toSet()
            val eqCatalog = core.eqCatalog()
            val tracks = core.listTracks()
            if (tracks.isNotEmpty() && core.getSetting("flutter_playlists_v4_hydrated") != "true") {
                FlutterMigration.reconcileFlutterPlaylists(context, core)
            }
            val needsArtworkMigration = core.getSetting("artwork_uri_v2_migrated") != "1" &&
                tracks.any { tr ->
                    val art = tr.artworkUri.orEmpty()
                    art.contains("/audio/albumart/") || art.contains("embedded-artwork:")
                }
            if (needsArtworkMigration) {
                core.setSetting("artwork_uri_v2_migrated", "1")
                scope.launch(Dispatchers.IO) {
                    delay(1200)
                    scanDeviceLibrary()
                }
            }
            val recent = core.recentlyPlayed()
            val historyFull = core.playHistoryList(500, 0)
            val mixes = core.smartMixes()
            val playlists = core.listPlaylists()
            val recap = core.recapStats()
            val recapSummary = core.recapSummary()
            val cachedVideos = runCatching { core.listCachedMusicVideos() }.getOrDefault(emptyMap())
            val sysVol = readSystemVolumeFraction()

            _state.update {
                it.copy(
                    themeId = savedThemeId,
                    accentHex = savedAccentHex,
                    accentTheme = savedAccent,
                    layoutMode = savedLayoutMode,
                    playerArtworkStyle = savedArtworkStyle,
                    fullscreenCoverMode = savedFullscreenCover,
                    showHomeGreeting = savedShowHomeGreeting,
                    seekbarStyle = savedSeekbarStyle,
                    backgroundBlurIntensity = savedBlurIntensity,
                    renderingBudget = savedBudget,
                    musicVideosEnabled = savedVideos,
                    movingCoverProvider = savedMotionProvider,
                    motionCoversEnabled = savedMotionEnabled,
                    motionCoverSources = savedMotionSources,
                    motionSpotifyFirst = savedMotionSpFirst,
                    perSongDisabledMotionIds = savedPerSongDisabledMotion,
                    librarySortOrder = savedLibrarySort,
                    minTrackDurationSec = savedMinTrackDurationSec,
                    customMusicFolders = savedCustomFolders,
                    fullPlayHistory = historyFull,
                    atmosMode = savedAtmosMode,
                    atmosSpatialWidth = savedAtmosWidth,
                    atmosCapabilities = atmosCaps,
                    preferDolbyAtmos = savedPreferAtmos,
                    crossfadeSec = savedCrossfade,
                    crossfadeCurve = savedCrossfadeCurve,
                    gapless = savedGapless,
                    skipSilence = savedSkipSilence,
                    replayGain = savedReplayGain,
                    replayGainMode = savedReplayGainMode,
                    replayGainPreampDb = savedReplayGainPreamp,
                    replayGainPreventClipping = savedReplayGainClipping,
                    duckOnInterruption = savedDuck,
                    bitPerfectUsbEnabled = savedBitPerfectUsb,
                    autoEngageUsbDac = savedAutoEngageUsb,
                    pauseOnUsbAttach = savedPauseUsbAttach,
                    pauseOnUsbDetach = savedPauseUsbDetach,
                    motionArtDuringBitPerfect = savedMotionInBp,
                    pauseOnBtDisconnect = savedPauseBtDisconnect,
                    resumeOnBtReconnect = savedResumeBtReconnect,
                    usbDacDevices = detectedDacs,
                    qualityCeiling = savedQualityCeiling,
                    ecoDataMode = savedEcoData,
                    prioritizeSyllableLyrics = savedPrioritizeSyllable,
                    showLyricsTranslation = savedShowTrans,
                    showLyricsRomanization = savedShowRomaji,
                    invertTrackSwipe = invertSwipe,
                    enabledDiscoveryProviders = savedEnabledProviders,
                    hiddenDiscoveryShelves = savedHiddenDiscovery,
                    discoveryShelfOrder = savedDiscoveryOrder,
                    discoverySelectedSource = savedSelectedSource,
                    followedArtists = savedFollowedArtists,
                    radioFavorites = radioFavorites,
                    profileName = savedProfileName,
                    profileAvatarPath = savedProfileAvatar,
                    savedOnlineAlbums = savedOnlineAlbums,
                    accountsStatus = accountsStatus,
                    onlineSourceConfig = onlineSourceConfig,
                    httpAddons = httpAddons,
                    networkServers = networkServers,
                    spotifyConnected = accountsStatus.spotifyConnected,
                    spotifyUsername = accountsStatus.spotifyUsername,
                    youtubeMusicConnected = accountsStatus.ytmConnected,
                    youtubeMusicUsername = accountsStatus.ytmUsername,
                    youtubeMusicResolverClient = savedYtmClient,
                    youtubeMusicPoTokenSolver = savedYtmPo,
                    youtubeMusicMatchVideos = savedYtmMatchVideos,
                    lastFmConnected = accountsStatus.lastfmConnected,
                    lastFmUsername = accountsStatus.lastfmUsername,
                    listenBrainzConnected = accountsStatus.listenbrainzConnected,
                    listenBrainzUsername = accountsStatus.listenbrainzUsername,
                    lyricsAutoFetch = lyricsOptIn,
                    linkAutoDiscovery = linkAuto,
                    rotatingCd = savedArtworkStyle == PlayerArtworkStyle.ROTATING_CD,
                    hiddenShelves = hiddenShelves,
                    volume = sysVol,
                    eqCatalog = eqCatalog,
                    tracks = tracks,
                    filteredTracks = tracks,
                    recentlyPlayed = recent,
                    smartMixes = mixes,
                    playlists = playlists,
                    recap = recap,
                    recapSummary = recapSummary,
                    cachedMusicVideos = cachedVideos
                )
            }
            restoreLastPlayedSnapshot(tracks)
            if (linkAuto) {
                withContext(Dispatchers.Main) { startLinkDiscovery() }
            }
        }
    }

    private fun connectMediaController() {
        scope.launch {
            try {
                val token = SessionToken(context, ComponentName(context, AudioEngineService::class.java))
                val controller = MediaController.Builder(context, token).buildAsync().await()
                mediaController = controller
                // Always keep Media3 native blind shuffle OFF; Rust Smart Shuffle orders the queue directly.
                controller.shuffleModeEnabled = false
                attachPlayerListener(controller)
                val pending = pendingQueueApply
                if (pending != null) {
                    pendingQueueApply = null
                    applyQueueToMediaController(
                        ordered = pending.ordered,
                        startIndex = pending.startIndex,
                        startPositionMs = pending.startPositionMs,
                        autoPlay = pending.autoPlay,
                        source = pending.source
                    )
                } else if (controller.mediaItemCount > 0) {
                    hasDeferredRestoredTrack = false
                    val dur = controller.duration.takeIf { it > 0 } ?: _state.value.durationMs
                    _state.update {
                        it.copy(
                            isPlaying = isEffectivelyPlaying(controller),
                            durationMs = dur
                        )
                    }
                }
            } catch (_: Throwable) {
                // Service may connect on retry
            }
        }
    }

    private fun isEffectivelyPlaying(player: Player): Boolean =
        player.isPlaying || (player.playWhenReady && player.playbackState == Player.STATE_BUFFERING)

    private fun attachPlayerListener(player: Player) {
        player.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                val effective = isPlaying || isEffectivelyPlaying(player)
                _state.update { it.copy(isPlaying = effective) }
                if (!effective) {
                    persistLastPlayed()
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                val detail = error.cause?.message ?: error.errorCodeName
                LokalDiagnostics.error("Player", "PlaybackException code=${error.errorCodeName}: $detail", error)
                _state.update {
                    it.copy(
                        isPlaying = false,
                        playbackError = "Playback failed: $detail"
                    )
                }
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                _state.update { it.copy(isPlaying = isEffectivelyPlaying(player)) }
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                if (isReshufflingCycle) return
                val prevIdx = _state.value.currentIndex
                val idx = player.currentMediaItemIndex
                val q = _state.value.queue

                // Detect Repeat-All cycle wrap-around while Smart Shuffle is active -> fresh Rust reshuffle!
                if (_state.value.shuffleEnabled &&
                    _state.value.repeatMode == RepeatMode.ALL &&
                    q.size > 1 &&
                    prevIdx == q.lastIndex &&
                    idx == 0 &&
                    (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO ||
                        reason == Player.MEDIA_ITEM_TRANSITION_REASON_SEEK)
                ) {
                    reshuffleCycleFromStart()
                    return
                }

                val track = q.getOrNull(idx)
                if (track != null && track.uri.startsWith("lokal-pending://")) {
                    resolveAndPlayPendingAt(idx)
                    return
                }
                _state.update {
                    it.copy(
                        currentIndex = idx,
                        currentTrack = track,
                        durationMs = player.duration.coerceAtLeast(track?.durationMs ?: 0L)
                    )
                }
                if (track != null) {
                    onActiveTrackChanged(track)
                }
            }

            override fun onMediaMetadataChanged(mediaMetadata: MediaMetadata) {
                val track = _state.value.currentTrack ?: return
                if (!track.id.startsWith("radio:")) return
                val icy = mediaMetadata.title?.toString()?.trim().orEmpty()
                if (icy.isBlank() || icy == lastIcyRaw || icy == _state.value.activeRadioStationName) return
                lastIcyRaw = icy
                scope.launch(Dispatchers.IO) {
                    val np = core.radioNowPlaying(track.uri, icy)
                    if (np != null) {
                        withContext(Dispatchers.Main) {
                            applyRadioMetadataUpdate(track.id, np)
                        }
                    }
                }
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_READY) {
                    val dur = player.duration.takeIf { it > 0 } ?: _state.value.currentTrack?.durationMs ?: 0L
                    _state.update { it.copy(durationMs = dur, isPlaying = isEffectivelyPlaying(player)) }
                } else if (playbackState == Player.STATE_BUFFERING) {
                    _state.update { it.copy(isPlaying = isEffectivelyPlaying(player)) }
                } else if (playbackState == Player.STATE_ENDED &&
                    _state.value.shuffleEnabled &&
                    _state.value.repeatMode == RepeatMode.ALL &&
                    unshuffledQueue.size > 1
                ) {
                    reshuffleCycleFromStart()
                } else if (playbackState == Player.STATE_IDLE || playbackState == Player.STATE_ENDED) {
                    _state.update { it.copy(isPlaying = false) }
                }
            }

            override fun onTracksChanged(tracks: Tracks) {
                val cur = _state.value.currentTrack ?: return
                if (cur.id.startsWith("radio:")) return
                if (!cur.isRemoteStream && !cur.codec.equals("audio", ignoreCase = true) && cur.sampleRateHz != null && cur.sampleRateHz > 0) return
                var selectedFormat: androidx.media3.common.Format? = null
                for (group in tracks.groups) {
                    if (group.type == C.TRACK_TYPE_AUDIO && group.isSelected) {
                        for (i in 0 until group.length) {
                            if (group.isTrackSelected(i)) {
                                selectedFormat = group.getTrackFormat(i)
                                break
                            }
                        }
                        if (selectedFormat != null) break
                    }
                }
                val fmt = selectedFormat ?: return
                val mime = fmt.sampleMimeType.orEmpty().lowercase()
                val codecs = fmt.codecs.orEmpty().lowercase()
                val resolvedCodec = when {
                    mime.contains("eac3-joc") || codecs.contains("ec+3") -> "E-AC-3 JOC"
                    mime.contains("flac") -> "FLAC"
                    mime.contains("alac") -> "ALAC"
                    mime.contains("opus") || codecs.contains("opus") -> "OPUS"
                    mime.contains("vorbis") -> "VORBIS"
                    mime.contains("mp4a") || mime.contains("aac") || codecs.contains("mp4a") -> "AAC"
                    mime.contains("mpeg") || mime.contains("mp3") -> "MP3"
                    mime.contains("raw") || mime.contains("pcm") -> "PCM"
                    mime.startsWith("audio/") -> mime.removePrefix("audio/").uppercase()
                    else -> cur.codec
                }
                val sampleRate = fmt.sampleRate.takeIf { it > 0 } ?: cur.sampleRateHz
                val bitDepth = when (fmt.pcmEncoding) {
                    C.ENCODING_PCM_8BIT -> 8
                    C.ENCODING_PCM_16BIT -> 16
                    C.ENCODING_PCM_24BIT, C.ENCODING_PCM_24BIT_BIG_ENDIAN -> 24
                    C.ENCODING_PCM_32BIT, C.ENCODING_PCM_32BIT_BIG_ENDIAN, C.ENCODING_PCM_FLOAT -> 32
                    else -> cur.bitDepth
                }
                val bitrateKbps = fmt.bitrate.takeIf { it > 0 }?.div(1000) ?: cur.bitrateKbps
                val isLossless = resolvedCodec in setOf("FLAC", "ALAC", "WAV", "PCM")
                val tier = when {
                    resolvedCodec == "E-AC-3 JOC" -> "Atmos"
                    isLossless && ((sampleRate ?: 0) >= 88_200 || (bitDepth ?: 0) >= 24) -> "Hi-Res"
                    isLossless -> "Lossless"
                    (bitrateKbps ?: 0) >= 256 || (resolvedCodec == "OPUS" && (bitrateKbps ?: 0) >= 128) -> "High"
                    cur.isRemoteStream -> "Standard"
                    else -> cur.qualityTier
                }
                val updated = cur.copy(
                    codec = resolvedCodec,
                    sampleRateHz = sampleRate,
                    bitDepth = bitDepth,
                    bitrateKbps = bitrateKbps,
                    qualityTier = tier
                )
                if (updated != cur) {
                    _state.update { s ->
                        s.copy(
                            currentTrack = updated,
                            queue = s.queue.map { if (it.id == cur.id) updated else it }
                        )
                    }
                    updateSignalPath(updated)
                }
            }
        })
    }

    private fun onActiveTrackChanged(track: Track) {
        updateSignalPath(track)
        loadLyricsForTrack(track, forceNetwork = false)
        discoverMusicVideoForTrack(track, force = false)
        persistLastPlayed()
        radioNowPlayingJob?.cancel()
        motionCoverJob?.cancel()
        lastIcyRaw = null
        if (track.id.startsWith("radio:")) {
            _state.update { it.copy(activeMotionCover = null) }
            startRadioNowPlayingPoller(track)
        } else {
            val cachedMotion = if (isMotionDisabledFor(track)) null else motionCoverMemoryCache[motionSongKey(track)]?.result
            _state.update { it.copy(activeRadioStationName = null, activeRadioStationIcon = null, activeMotionCover = cachedMotion) }
            resolveMotionCoverForTrack(track)
            scheduleUpcomingPrefetch()
        }
        // Always notify Rust Smart Shuffle visit immediately (even for quick <3s skips).
        scope.launch(Dispatchers.IO) {
            core.recordShuffleVisit(track.id)
            try { core.scrobbleEvent(track, nowPlaying = true) } catch (_: Throwable) {}
        }
        if (lastRecordedTrackId != track.id) {
            lastRecordedTrackId = track.id
            scope.launch(Dispatchers.IO) {
                core.recordPlay(track, track.durationMs.coerceAtLeast(30_000L))
                try { core.scrobbleEvent(track, nowPlaying = false) } catch (_: Throwable) {}
                refreshLibraryDerived()
            }
        }
    }

    private fun startPositionTicker() {
        scope.launch {
            while (isActive) {
                val controller = mediaController
                val st = _state.value
                if (controller != null && st.currentTrack != null && !hasDeferredRestoredTrack) {
                    val pos = controller.currentPosition.coerceAtLeast(0L)
                    val dur = controller.duration.takeIf { it > 0 } ?: _clockState.value.durationMs.takeIf { it > 0 } ?: st.durationMs
                    val doc = st.lyricsDocument
                    val activeLine = computeActiveLineIndex(doc, pos)
                    val anchorNow = SystemClock.uptimeMillis()
                    _clockState.value = PlaybackClockState(
                        positionMs = pos,
                        positionAnchorUptimeMs = anchorNow,
                        durationMs = dur,
                        activeLyricLineIndex = activeLine
                    )
                    if (dur > 0 && st.durationMs != dur) {
                        _state.update { it.copy(durationMs = dur) }
                    }
                    if (st.isPlaying && anchorNow - lastPersistUptimeMs >= 5_000L) {
                        lastPersistUptimeMs = anchorNow
                        persistLastPlayed()
                    }
                }
                delay(200L)
            }
        }
    }

    /**
     * 1:1 port of Desktop Electron `src/lyrics/timing.js::focusRowUntilVocalsFinish`:
     * leads focus by 300ms for smooth line handover, unless an earlier non-gap row's
     * lead or backing vocals haven't finished singing yet.
     */
    private fun computeActiveLineIndex(doc: LyricsDocument?, positionMs: Long): Int? {
        if (doc == null || doc.lines.isEmpty()) return null
        val leadMs = 300L
        val targetMs = positionMs + leadMs
        if (targetMs < doc.lines.first().startMs) return null
        var lo = 0
        var hi = doc.lines.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (doc.lines[mid].startMs <= targetMs) lo = mid + 1 else hi = mid
        }
        val latest = (lo - 1).coerceAtLeast(0)
        // Hold focus on an earlier sung line if its known vocal end (lead or backing) is still active.
        for (i in (latest - 1) downTo 0) {
            val line = doc.lines[i]
            if (line.isGap || line.isBacking) continue
            if (line.startMs > positionMs) continue
            val leadEnd = line.words.lastOrNull()?.endMs ?: if (line.endStated) line.endMs else null
            val bgEnd = line.backgroundWords.lastOrNull()?.endMs
            val knownEnd = maxOf(leadEnd ?: -1L, bgEnd ?: -1L)
            if (knownEnd > positionMs) return i
        }
        return latest
    }

    // --- Library & MediaStore ---

    fun setMinTrackDurationSec(seconds: Int) {
        val clamped = seconds.coerceAtLeast(0)
        val previous = _state.value.minTrackDurationSec
        _state.update { it.copy(minTrackDurationSec = clamped) }
        scope.launch(Dispatchers.IO) {
            core.setSetting("min_track_duration_sec", clamped.toString())
            val all = core.listTracks()
            val query = _state.value.searchQuery
            val filtered = if (query.isBlank()) all else core.searchTracks(query)
            val recent = core.recentlyPlayed()
            val mixes = core.smartMixes()
            _state.update {
                it.copy(
                    tracks = all,
                    filteredTracks = filtered,
                    recentlyPlayed = recent,
                    smartMixes = mixes
                )
            }
            if (clamped < previous) {
                scanDeviceLibrary()
            }
        }
    }

    private fun ensureScanNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            if (nm.getNotificationChannel(SCAN_NOTIF_CHANNEL_ID) == null) {
                val ch = NotificationChannel(
                    SCAN_NOTIF_CHANNEL_ID,
                    "Library Scans",
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = "Progress for lyrics, canvas/moving cover, and music video scans"
                    setShowBadge(false)
                }
                nm.createNotificationChannel(ch)
            }
        }
    }

    private fun postScanNotification(notifId: Int, title: String, text: String, done: Int, total: Int, ongoing: Boolean) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(context, android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                return
            }
        }
        ensureScanNotificationChannel()
        val builder = NotificationCompat.Builder(context, SCAN_NOTIF_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download_done.takeIf { !ongoing } ?: android.R.drawable.stat_sys_download)
            .setContentTitle(title)
            .setContentText(text)
            .setOnlyAlertOnce(true)
            .setOngoing(ongoing)
            .setAutoCancel(!ongoing)
            .setPriority(NotificationCompat.PRIORITY_LOW)
        if (ongoing && total > 0) {
            builder.setProgress(total, done.coerceIn(0, total), false)
        } else {
            builder.setProgress(0, 0, false)
        }
        runCatching { NotificationManagerCompat.from(context).notify(notifId, builder.build()) }
    }

    fun startOrCancelLyricsBatchScan() {
        if (_state.value.lyricsBatchScan.running) {
            lyricsBatchJob?.cancel()
            lyricsBatchJob = null
            val st = _state.value.lyricsBatchScan
            _state.update { it.copy(lyricsBatchScan = st.copy(running = false, status = "Stopped (${st.found} found)")) }
            postScanNotification(NOTIF_ID_SCAN_LYRICS, "Lyrics Scan Stopped", "${st.done} / ${st.total} · ${st.found} found", st.done, st.total, false)
            return
        }
        val list = _state.value.tracks.filter { !it.id.startsWith("radio:") }
        if (list.isEmpty()) {
            _state.update { it.copy(lyricsBatchScan = MediaBatchScanState(status = "Scan your library first")) }
            return
        }
        lyricsBatchJob?.cancel()
        _state.update { it.copy(lyricsBatchScan = MediaBatchScanState(running = true, done = 0, total = list.size, found = 0, status = "Scanning lyrics…")) }
        postScanNotification(NOTIF_ID_SCAN_LYRICS, "Scanning Lyrics", "0 / ${list.size} songs", 0, list.size, true)
        lyricsBatchJob = scope.launch(Dispatchers.IO) {
            val sem = Semaphore(3)
            val doneCount = java.util.concurrent.atomic.AtomicInteger(0)
            val foundCount = java.util.concurrent.atomic.AtomicInteger(0)
            try {
                coroutineScope {
                    list.map { tr ->
                        async {
                            sem.withPermit {
                                if (!isActive) return@withPermit
                                val localPair = runCatching { LocalLyricsReader.readLocalLyrics(context, tr.uri) }.getOrNull()
                                val hasHit = if (localPair != null && localPair.first.isNotBlank()) {
                                    true
                                } else {
                                    val doc = runCatching {
                                        core.fetchLyrics(
                                            artist = tr.artist,
                                            title = tr.title,
                                            album = tr.album.takeIf { it.isNotBlank() },
                                            durationSec = (tr.durationMs / 1000L).takeIf { it > 0L },
                                            allowNetwork = true
                                        )
                                    }.getOrNull()
                                    doc != null && (doc.lines.isNotEmpty() || doc.plainText.isNotBlank())
                                }
                                if (hasHit) foundCount.incrementAndGet()
                                val d = doneCount.incrementAndGet()
                                val f = foundCount.get()
                                if (d == list.size || d % 4 == 0) {
                                    _state.update {
                                        it.copy(lyricsBatchScan = MediaBatchScanState(running = true, done = d, total = list.size, found = f, status = "$d / ${list.size} · $f found"))
                                    }
                                    postScanNotification(NOTIF_ID_SCAN_LYRICS, "Scanning Lyrics", "$d / ${list.size} · $f found", d, list.size, true)
                                }
                            }
                        }
                    }.awaitAll()
                }
                val f = foundCount.get()
                _state.update {
                    it.copy(lyricsBatchScan = MediaBatchScanState(running = false, done = list.size, total = list.size, found = f, status = "Done · $f / ${list.size} lyrics cached"))
                }
                postScanNotification(NOTIF_ID_SCAN_LYRICS, "Lyrics Scan Complete", "$f / ${list.size} lyrics cached", list.size, list.size, false)
            } catch (_: CancellationException) {
                val d = doneCount.get()
                val f = foundCount.get()
                _state.update {
                    it.copy(lyricsBatchScan = MediaBatchScanState(running = false, done = d, total = list.size, found = f, status = "Stopped at $d / ${list.size} ($f found)"))
                }
                postScanNotification(NOTIF_ID_SCAN_LYRICS, "Lyrics Scan Stopped", "$d / ${list.size} · $f found", d, list.size, false)
            }
        }
    }

    fun startOrCancelMotionBatchScan() {
        if (_state.value.motionBatchScan.running) {
            motionBatchJob?.cancel()
            motionBatchJob = null
            val st = _state.value.motionBatchScan
            _state.update { it.copy(motionBatchScan = st.copy(running = false, status = "Stopped (${st.found} found)")) }
            postScanNotification(NOTIF_ID_SCAN_MOTION, "Canvas Scan Stopped", "${st.done} / ${st.total} · ${st.found} found", st.done, st.total, false)
            return
        }
        val list = _state.value.tracks.filter { !it.id.startsWith("radio:") }
        if (list.isEmpty()) {
            _state.update { it.copy(motionBatchScan = MediaBatchScanState(status = "Scan your library first")) }
            return
        }
        val offlineDir = File(context.filesDir, "motion_art_offline").apply { mkdirs() }.absolutePath
        motionBatchJob?.cancel()
        _state.update { it.copy(motionBatchScan = MediaBatchScanState(running = true, done = 0, total = list.size, found = 0, status = "Preparing Spotify & motion sources…")) }
        postScanNotification(NOTIF_ID_SCAN_MOTION, "Scanning Canvases & Moving Covers", "0 / ${list.size} songs", 0, list.size, true)
        motionBatchJob = scope.launch(Dispatchers.IO) {
            val st = _state.value
            if (st.spotifyConnected && "spotify" in st.motionCoverSources && !hasFreshSpotifyWebTokens()) {
                ensureSpotifyWebTokens(forceRefresh = false)
            }
            val sem = Semaphore(3)
            val doneCount = java.util.concurrent.atomic.AtomicInteger(0)
            val foundCount = java.util.concurrent.atomic.AtomicInteger(0)
            try {
                coroutineScope {
                    list.map { tr ->
                        async {
                            sem.withPermit {
                                if (!isActive) return@withPermit
                                val hit = runCatching {
                                    core.motionCoverResolve(
                                        title = tr.title,
                                        artist = tr.artist,
                                        album = tr.album,
                                        offlineDir = offlineDir
                                    )
                                }.getOrNull()
                                if (hit != null) {
                                    motionCoverMemoryCache[motionSongKey(tr)] = CachedMotionEntry(hit)
                                    foundCount.incrementAndGet()
                                }
                                val d = doneCount.incrementAndGet()
                                val f = foundCount.get()
                                if (d == list.size || d % 3 == 0) {
                                    _state.update {
                                        it.copy(motionBatchScan = MediaBatchScanState(running = true, done = d, total = list.size, found = f, status = "$d / ${list.size} · $f found"))
                                    }
                                    postScanNotification(NOTIF_ID_SCAN_MOTION, "Scanning Canvases & Moving Covers", "$d / ${list.size} · $f found", d, list.size, true)
                                }
                            }
                        }
                    }.awaitAll()
                }
                val f = foundCount.get()
                _state.update {
                    it.copy(motionBatchScan = MediaBatchScanState(running = false, done = list.size, total = list.size, found = f, status = "Done · $f / ${list.size} canvases/covers cached"))
                }
                postScanNotification(NOTIF_ID_SCAN_MOTION, "Canvas Scan Complete", "$f / ${list.size} canvases/covers cached", list.size, list.size, false)
            } catch (_: CancellationException) {
                val d = doneCount.get()
                val f = foundCount.get()
                _state.update {
                    it.copy(motionBatchScan = MediaBatchScanState(running = false, done = d, total = list.size, found = f, status = "Stopped at $d / ${list.size} ($f found)"))
                }
                postScanNotification(NOTIF_ID_SCAN_MOTION, "Canvas Scan Stopped", "$d / ${list.size} · $f found", d, list.size, false)
            }
        }
    }

    fun startOrCancelVideoBatchScan() {
        if (_state.value.videoBatchScan.running) {
            videoBatchJob?.cancel()
            videoBatchJob = null
            val st = _state.value.videoBatchScan
            _state.update { it.copy(videoBatchScan = st.copy(running = false, status = "Stopped (${st.found} found)")) }
            postScanNotification(NOTIF_ID_SCAN_VIDEOS, "Music Video Scan Stopped", "${st.done} / ${st.total} · ${st.found} found", st.done, st.total, false)
            return
        }
        val list = _state.value.tracks.filter { !it.id.startsWith("radio:") }
        if (list.isEmpty()) {
            _state.update { it.copy(videoBatchScan = MediaBatchScanState(status = "Scan your library first")) }
            return
        }
        videoBatchJob?.cancel()
        _state.update { it.copy(videoBatchScan = MediaBatchScanState(running = true, done = 0, total = list.size, found = 0, status = "Scanning music videos…")) }
        postScanNotification(NOTIF_ID_SCAN_VIDEOS, "Scanning Music Videos", "0 / ${list.size} songs", 0, list.size, true)
        videoBatchJob = scope.launch(Dispatchers.IO) {
            val sem = Semaphore(3)
            val doneCount = java.util.concurrent.atomic.AtomicInteger(0)
            val foundCount = java.util.concurrent.atomic.AtomicInteger(0)
            try {
                coroutineScope {
                    list.map { tr ->
                        async {
                            sem.withPermit {
                                if (!isActive) return@withPermit
                                val m = runCatching {
                                    core.findMusicVideo(
                                        trackId = tr.id,
                                        artist = tr.artist,
                                        title = tr.title,
                                        durationMs = tr.durationMs,
                                        force = false
                                    )
                                }.getOrNull()
                                if (m != null && !m.videoId.isNullOrBlank()) {
                                    foundCount.incrementAndGet()
                                    _state.update { cur ->
                                        cur.copy(cachedMusicVideos = cur.cachedMusicVideos + (tr.id to m))
                                    }
                                }
                                val d = doneCount.incrementAndGet()
                                val f = foundCount.get()
                                if (d == list.size || d % 4 == 0) {
                                    _state.update {
                                        it.copy(videoBatchScan = MediaBatchScanState(running = true, done = d, total = list.size, found = f, status = "$d / ${list.size} · $f found"))
                                    }
                                    postScanNotification(NOTIF_ID_SCAN_VIDEOS, "Scanning Music Videos", "$d / ${list.size} · $f found", d, list.size, true)
                                }
                            }
                        }
                    }.awaitAll()
                }
                val f = foundCount.get()
                _state.update {
                    it.copy(videoBatchScan = MediaBatchScanState(running = false, done = list.size, total = list.size, found = f, status = "Done · $f / ${list.size} music videos cached"))
                }
                postScanNotification(NOTIF_ID_SCAN_VIDEOS, "Music Video Scan Complete", "$f / ${list.size} music videos cached", list.size, list.size, false)
            } catch (_: CancellationException) {
                val d = doneCount.get()
                val f = foundCount.get()
                _state.update {
                    it.copy(videoBatchScan = MediaBatchScanState(running = false, done = d, total = list.size, found = f, status = "Stopped at $d / ${list.size} ($f found)"))
                }
                postScanNotification(NOTIF_ID_SCAN_VIDEOS, "Music Video Scan Stopped", "$d / ${list.size} · $f found", d, list.size, false)
            }
        }
    }

    fun scanDeviceLibrary() {
        if (_state.value.isScanning) return
        _state.update { it.copy(isScanning = true, scanStatus = "Scanning device audio via MediaStore…") }
        scope.launch(Dispatchers.IO) {
            try {
                val minMs = _state.value.minTrackDurationSec.toLong() * 1000L
                val allowed = _state.value.customMusicFolders.toSet()
                val found = MediaStoreScanner.scanLocalAudio(context, minDurationMs = minMs, allowedFolders = allowed)
                core.upsertTracks(found)
                FlutterMigration.reconcileFlutterPlaylists(context, core)
                val rawAll = core.listTracks()
                val all = if (allowed.isEmpty()) rawAll else {
                    val normAllowed = allowed.map { it.replace('\\', '/').trim('/').lowercase() }.filter { it.isNotEmpty() }
                    rawAll.filter { tr ->
                        if (!tr.id.startsWith("ms_")) true
                        else {
                            val normFolder = tr.folderPath.replace('\\', '/').trim('/').lowercase()
                            normAllowed.any { a -> normFolder == a || normFolder.startsWith("$a/") }
                        }
                    }
                }
                val recent = core.recentlyPlayed()
                val mixes = core.smartMixes()
                val updatedPlaylists = core.listPlaylists()
                _state.update {
                    it.copy(
                        isScanning = false,
                        scanStatus = "Indexed ${found.size} tracks into Rust SQLite WAL",
                        tracks = all,
                        filteredTracks = if (it.searchQuery.isBlank()) all else core.searchTracks(it.searchQuery),
                        recentlyPlayed = recent,
                        smartMixes = mixes,
                        playlists = updatedPlaylists
                    )
                }
            } catch (e: Throwable) {
                _state.update {
                    it.copy(
                        isScanning = false,
                        scanStatus = "Scan error: ${e.message ?: "permission required"}"
                    )
                }
            }
        }
    }

    fun updateSearchQuery(query: String) {
        librarySearchJob?.cancel()
        val seq = ++librarySearchSeq
        val normalized = query.trim()
        _state.update {
            it.copy(
                searchQuery = query,
                filteredTracks = if (normalized.isEmpty()) it.tracks else it.filteredTracks
            )
        }
        librarySearchJob = scope.launch(Dispatchers.IO) {
            val hits = core.searchTracks(query)
            if (seq == librarySearchSeq) {
                _state.update { it.copy(filteredTracks = hits) }
            }
        }
    }

    fun toggleLike(trackId: String) {
        val stNow = _state.value
        val directTrack = stNow.tracks.firstOrNull { it.id == trackId }
            ?: stNow.queue.firstOrNull { it.id == trackId }
            ?: stNow.currentTrack?.takeIf { it.id == trackId }
        val resolvedId = if (stNow.tracks.any { it.id == trackId }) {
            trackId
        } else if (directTrack != null) {
            val wantedTitle = directTrack.title.trim().lowercase()
            val wantedArtist = directTrack.artist.trim().lowercase()
            stNow.tracks.firstOrNull { it.uri == directTrack.uri }?.id
                ?: stNow.tracks.firstOrNull {
                    it.title.trim().lowercase() == wantedTitle &&
                        it.artist.trim().lowercase() == wantedArtist
                }?.id
                ?: trackId
        } else {
            trackId
        }
        val prevLiked = stNow.tracks.firstOrNull { it.id == resolvedId }?.liked
            ?: directTrack?.liked
            ?: false
        val optimisticLiked = !prevLiked
        // Optimistic instant flip so taps NEVER feel dead or dropped
        _state.update { st ->
            st.copy(
                tracks = st.tracks.map { if (it.id == resolvedId || it.id == trackId) it.copy(liked = optimisticLiked) else it },
                filteredTracks = st.filteredTracks.map { if (it.id == resolvedId || it.id == trackId) it.copy(liked = optimisticLiked) else it },
                currentTrack = if (st.currentTrack?.id == resolvedId || st.currentTrack?.id == trackId) st.currentTrack.copy(liked = optimisticLiked) else st.currentTrack,
                queue = st.queue.map { if (it.id == resolvedId || it.id == trackId) it.copy(liked = optimisticLiked) else it }
            )
        }
        scope.launch(Dispatchers.IO) {
            val dbLiked = core.toggleLike(resolvedId) ?: run {
                // Revert if the track doesn't exist in SQLite at all
                _state.update { st ->
                    st.copy(
                        tracks = st.tracks.map { if (it.id == resolvedId || it.id == trackId) it.copy(liked = prevLiked) else it },
                        filteredTracks = st.filteredTracks.map { if (it.id == resolvedId || it.id == trackId) it.copy(liked = prevLiked) else it },
                        currentTrack = if (st.currentTrack?.id == resolvedId || st.currentTrack?.id == trackId) st.currentTrack.copy(liked = prevLiked) else st.currentTrack,
                        queue = st.queue.map { if (it.id == resolvedId || it.id == trackId) it.copy(liked = prevLiked) else it }
                    )
                }
                return@launch
            }
            if (dbLiked != optimisticLiked) {
                _state.update { st ->
                    st.copy(
                        tracks = st.tracks.map { if (it.id == resolvedId || it.id == trackId) it.copy(liked = dbLiked) else it },
                        filteredTracks = st.filteredTracks.map { if (it.id == resolvedId || it.id == trackId) it.copy(liked = dbLiked) else it },
                        currentTrack = if (st.currentTrack?.id == resolvedId || st.currentTrack?.id == trackId) st.currentTrack.copy(liked = dbLiked) else st.currentTrack,
                        queue = st.queue.map { if (it.id == resolvedId || it.id == trackId) it.copy(liked = dbLiked) else it }
                    )
                }
            }
        }
    }

    suspend fun importM3uPlaylist(playlistName: String, content: String): Pair<Int, Int> = withContext(Dispatchers.IO) {
        val cleanName = playlistName.trim().ifBlank { "Imported Playlist" }
        val rawLines = content.replace("\r\n", "\n").replace("\r", "\n").lines()
        data class M3uEntry(val path: String, val extInfTitle: String?)
        val entries = mutableListOf<M3uEntry>()
        var pendingInf: String? = null
        for (raw in rawLines) {
            val line = raw.trim()
            if (line.isEmpty()) continue
            if (line.startsWith("#EXTINF:", ignoreCase = true)) {
                pendingInf = line.substringAfter(',', "").trim().takeIf { it.isNotBlank() }
            } else if (line.startsWith("#")) {
                continue
            } else {
                entries.add(M3uEntry(path = line, extInfTitle = pendingInf))
                pendingInf = null
            }
        }
        if (entries.isEmpty()) return@withContext (0 to 0)

        val norm: (String) -> String = { s ->
            s.lowercase().replace(Regex("[^a-z0-9]+"), " ").trim()
        }
        val library = _state.value.tracks
        val byFileName = HashMap<String, Track>()
        val byArtistTitle = HashMap<String, Track>()
        val byTitle = HashMap<String, Track>()
        for (t in library) {
            val filePart = t.uri.substringAfterLast('/').substringAfterLast('\\').substringBefore('?').lowercase()
            if (filePart.isNotBlank()) byFileName.putIfAbsent(filePart, t)
            byArtistTitle.putIfAbsent("${norm(t.artist)}|${norm(t.title)}", t)
            byTitle.putIfAbsent(norm(t.title), t)
        }

        val matchedIds = ArrayList<String>(entries.size)
        val seenIds = HashSet<String>()
        for (entry in entries) {
            val decodedPath = runCatching { Uri.decode(entry.path) }.getOrDefault(entry.path)
            val fileName = decodedPath.substringAfterLast('/').substringAfterLast('\\').lowercase()
            val stem = fileName.substringBeforeLast('.', fileName)
            var hit: Track? = byFileName[fileName]
            if (hit == null && !entry.extInfTitle.isNullOrBlank()) {
                val parts = entry.extInfTitle.split(" - ", limit = 2)
                if (parts.size == 2) {
                    hit = byArtistTitle["${norm(parts[0])}|${norm(parts[1])}"]
                        ?: byTitle[norm(parts[1])]
                } else {
                    hit = byTitle[norm(entry.extInfTitle)]
                }
            }
            if (hit == null && stem.isNotBlank()) {
                val parts = stem.split(" - ", limit = 2)
                hit = if (parts.size == 2) {
                    byArtistTitle["${norm(parts[0])}|${norm(parts[1])}"] ?: byTitle[norm(parts[1])]
                } else {
                    byTitle[norm(stem)]
                }
            }
            if (hit != null && seenIds.add(hit.id)) {
                matchedIds.add(hit.id)
            }
        }
        if (matchedIds.isNotEmpty()) {
            val pl = core.createPlaylist(cleanName, "Imported from M3U (${matchedIds.size}/${entries.size})")
            if (pl != null) {
                for (tid in matchedIds) {
                    core.addTrackToPlaylist(pl.id, tid)
                }
            }
            val pls = core.listPlaylists()
            _state.update { it.copy(playlists = pls) }
        }
        matchedIds.size to entries.size
    }

    fun createPlaylist(name: String, description: String = "") {
        if (name.isBlank()) return
        scope.launch(Dispatchers.IO) {
            core.createPlaylist(name.trim(), description.trim())
            val pls = core.listPlaylists()
            _state.update { it.copy(playlists = pls) }
        }
    }

    fun addTrackToPlaylist(playlistId: String, trackId: String) {
        scope.launch(Dispatchers.IO) {
            core.addTrackToPlaylist(playlistId, trackId)
            val pls = core.listPlaylists()
            _state.update { it.copy(playlists = pls) }
        }
    }

    fun playPlaylist(playlistId: String, playlistName: String = "Playlist") {
        scope.launch(Dispatchers.IO) {
            val tracks = core.playlistTracks(playlistId)
            if (tracks.isNotEmpty()) {
                withContext(Dispatchers.Main) { playQueue(tracks, 0, source = playlistName) }
            }
        }
    }

    fun playPlaylistShuffled(playlistId: String, playlistName: String = "Playlist") {
        scope.launch(Dispatchers.IO) {
            val tracks = core.playlistTracks(playlistId)
            if (tracks.isNotEmpty()) {
                withContext(Dispatchers.Main) { playSmartShuffled(tracks, source = playlistName) }
            }
        }
    }

    fun loadPlaylistTracks(playlistId: String, onLoaded: (List<Track>) -> Unit) {
        scope.launch(Dispatchers.IO) {
            val tracks = core.playlistTracks(playlistId)
            withContext(Dispatchers.Main) { onLoaded(tracks) }
        }
    }

    fun removeTrackFromPlaylist(playlistId: String, trackId: String, onDone: (List<Track>) -> Unit = {}) {
        scope.launch(Dispatchers.IO) {
            core.removeTrackFromPlaylist(playlistId, trackId)
            val updatedPlaylists = core.listPlaylists()
            val updatedTracks = core.playlistTracks(playlistId)
            withContext(Dispatchers.Main) {
                _state.update { it.copy(playlists = updatedPlaylists) }
                onDone(updatedTracks)
            }
        }
    }

    fun renamePlaylist(playlistId: String, newName: String) {
        val clean = newName.trim()
        if (clean.isEmpty()) return
        scope.launch(Dispatchers.IO) {
            core.renamePlaylist(playlistId, clean)
            val updatedPlaylists = core.listPlaylists()
            withContext(Dispatchers.Main) {
                _state.update { it.copy(playlists = updatedPlaylists) }
            }
        }
    }

    fun deletePlaylist(playlistId: String) {
        scope.launch(Dispatchers.IO) {
            core.deletePlaylist(playlistId)
            val updatedPlaylists = core.listPlaylists()
            withContext(Dispatchers.Main) {
                _state.update { it.copy(playlists = updatedPlaylists) }
            }
        }
    }

    private fun refreshLibraryDerived() {
        val recent = core.recentlyPlayed()
        val mixes = core.smartMixes()
        val recap = core.recapStats()
        val recapSummary = core.recapSummary()
        _state.update {
            it.copy(
                recentlyPlayed = recent,
                smartMixes = mixes,
                recap = recap,
                recapSummary = recapSummary
            )
        }
    }

    // --- Playback & Queue (Rust Smart Shuffle) ---

    /** Spotify behavior: manually changing tracks disables Repeat One. */
    private fun clearRepeatOneOnManualSwitch() {
        if (_state.value.repeatMode == RepeatMode.ONE) {
            mediaController?.repeatMode = Player.REPEAT_MODE_OFF
            _state.update { it.copy(repeatMode = RepeatMode.OFF) }
        }
    }

    fun playQueue(
        tracks: List<Track>,
        startIndex: Int = 0,
        startPositionMs: Long = 0L,
        autoPlay: Boolean = true,
        source: String = "Library",
        keepShuffleOrder: Boolean = false
    ) {
        if (tracks.isEmpty()) return
        clearRepeatOneOnManualSwitch()
        if (!keepShuffleOrder) {
            unshuffledQueue = tracks
        }
        val safeIndex = startIndex.coerceIn(0, tracks.lastIndex)
        val active = tracks[safeIndex]

        if (_state.value.shuffleEnabled && !keepShuffleOrder && tracks.size > 1) {
            scope.launch(Dispatchers.IO) {
                val ordered = core.smartShuffle(tracks, pinTrackId = active.id)
                withContext(Dispatchers.Main) {
                    applyQueueToMediaController(
                        ordered = ordered,
                        startIndex = 0,
                        startPositionMs = startPositionMs,
                        autoPlay = autoPlay,
                        source = source
                    )
                }
            }
            return
        }

        applyQueueToMediaController(
            ordered = tracks,
            startIndex = safeIndex,
            startPositionMs = startPositionMs,
            autoPlay = autoPlay,
            source = source
        )
    }

    fun playSmartShuffled(tracks: List<Track>, source: String = "Smart Shuffle") {
        if (tracks.isEmpty()) return
        unshuffledQueue = tracks
        _state.update { it.copy(shuffleEnabled = true, shuffleStatusMessage = null) }
        scope.launch(Dispatchers.IO) {
            val ordered = core.smartShuffle(tracks, pinTrackId = null)
            withContext(Dispatchers.Main) {
                applyQueueToMediaController(
                    ordered = ordered,
                    startIndex = 0,
                    startPositionMs = 0L,
                    autoPlay = true,
                    source = source
                )
            }
        }
    }

    private fun applyQueueToMediaController(
        ordered: List<Track>,
        startIndex: Int,
        startPositionMs: Long,
        autoPlay: Boolean,
        source: String
    ) {
        hasDeferredRestoredTrack = false
        val safeIndex = startIndex.coerceIn(0, ordered.lastIndex)
        val mediaItems = ordered.map { trackToMediaItem(it) }
        val active = ordered[safeIndex]

        _state.update {
            it.copy(
                queue = ordered,
                currentIndex = safeIndex,
                currentTrack = active,
                playingFrom = source,
                positionMs = startPositionMs,
                durationMs = active.durationMs
            )
        }

        val cast = _state.value.activeCastDevice
        if (cast != null) {
            try { mediaController?.pause() } catch (_: Throwable) {}
            loadTrackOnActiveCast(cast, active, startPositionMs, autoPlay)
            onActiveTrackChanged(active)
            return
        }

        val controller = mediaController
        if (controller != null) {
            pendingQueueApply = null
            controller.shuffleModeEnabled = false
            controller.setMediaItems(mediaItems, safeIndex, startPositionMs)
            controller.prepare()
            val speed = _state.value.playbackSpeed
            controller.setPlaybackParameters(PlaybackParameters(speed, speed))
            if (autoPlay) controller.play() else controller.pause()
        } else {
            pendingQueueApply = PendingQueueApply(
                ordered = ordered,
                startIndex = safeIndex,
                startPositionMs = startPositionMs,
                autoPlay = autoPlay,
                source = source
            )
        }
        onActiveTrackChanged(active)
    }

    private fun loadTrackOnActiveCast(cast: CastDevice, track: Track, startPositionMs: Long, autoPlay: Boolean) {
        _state.update { it.copy(isPlaying = autoPlay) }
        scope.launch(Dispatchers.IO) {
            val url = publishTrackForCast(track) ?: return@launch
            val mime = mimeForCodec(track.codec)
            if (cast.backend == "chromecast") {
                castManager.load(
                    url = url,
                    title = track.title,
                    artist = track.artist,
                    album = track.album,
                    artworkUrl = track.artworkUri,
                    contentType = mime,
                    autoplay = autoPlay,
                    positionMs = startPositionMs,
                    trackId = track.id
                )
            } else {
                val ctrl = cast.controlUrl ?: return@launch
                core.castDlnaLoad(ctrl, url, track.title, track.artist, track.album, track.artworkUri, mime, cast.isSonos, autoPlay)
                if (startPositionMs > 2000L) core.castDlnaSeek(ctrl, startPositionMs)
            }
        }
    }

    private fun reshuffleCycleFromStart() {
        val sourceList = unshuffledQueue.ifEmpty { _state.value.queue }
        if (sourceList.size <= 1) return
        isReshufflingCycle = true
        val srcLabel = _state.value.playingFrom
        scope.launch(Dispatchers.IO) {
            val ordered = core.smartShuffle(sourceList, pinTrackId = null)
            withContext(Dispatchers.Main) {
                applyQueueToMediaController(
                    ordered = ordered,
                    startIndex = 0,
                    startPositionMs = 0L,
                    autoPlay = true,
                    source = srcLabel
                )
                isReshufflingCycle = false
            }
        }
    }

    fun playNext(track: Track) {
        val currentQueue = _state.value.queue.toMutableList()
        if (currentQueue.isEmpty()) {
            playQueue(listOf(track), 0)
            return
        }
        val insertAt = (_state.value.currentIndex + 1).coerceIn(0, currentQueue.size)
        currentQueue.add(insertAt, track)
        _state.update { it.copy(queue = currentQueue) }
        mediaController?.addMediaItem(insertAt, trackToMediaItem(track))
    }

    fun addToQueue(track: Track) {
        val currentQueue = _state.value.queue.toMutableList()
        if (currentQueue.isEmpty()) {
            playQueue(listOf(track), 0)
            return
        }
        currentQueue.add(track)
        _state.update { it.copy(queue = currentQueue) }
        mediaController?.addMediaItem(trackToMediaItem(track))
    }

    fun jumpToQueueIndex(index: Int) {
        val q = _state.value.queue
        if (index !in q.indices) return
        clearRepeatOneOnManualSwitch()
        val track = q[index]
        if (track.uri.startsWith("lokal-pending://")) {
            resolveAndPlayPendingAt(index)
            return
        }
        val cast = _state.value.activeCastDevice
        if (cast != null) {
            _clockState.value = PlaybackClockState(
                positionMs = 0L,
                positionAnchorUptimeMs = SystemClock.uptimeMillis(),
                durationMs = track.durationMs,
                activeLyricLineIndex = null
            )
            _state.update { it.copy(currentIndex = index, currentTrack = track, positionMs = 0L, durationMs = track.durationMs) }
            loadTrackOnActiveCast(cast, track, 0L, true)
            onActiveTrackChanged(track)
            return
        }
        val c = mediaController
        if (hasDeferredRestoredTrack || c == null || c.mediaItemCount == 0) {
            applyQueueToMediaController(q, index, 0L, autoPlay = true, source = _state.value.playingFrom)
            return
        }
        val sameIdx = c.currentMediaItemIndex == index
        c.seekTo(index, 0L)
        if (c.playbackState == Player.STATE_IDLE || c.playbackState == Player.STATE_ENDED) {
            c.prepare()
        }
        c.play()
        _clockState.value = PlaybackClockState(
            positionMs = 0L,
            positionAnchorUptimeMs = SystemClock.uptimeMillis(),
            durationMs = track.durationMs,
            activeLyricLineIndex = null
        )
        _state.update { it.copy(currentIndex = index, currentTrack = track, positionMs = 0L, durationMs = track.durationMs) }
        if (sameIdx) {
            onActiveTrackChanged(track)
        }
    }

    fun removeFromQueue(index: Int) {
        val q = _state.value.queue.toMutableList()
        if (index !in q.indices) return
        q.removeAt(index)
        mediaController?.removeMediaItem(index)
        val newIdx = mediaController?.currentMediaItemIndex ?: -1
        _state.update {
            it.copy(
                queue = q,
                currentIndex = newIdx,
                currentTrack = q.getOrNull(newIdx)
            )
        }
    }

    fun moveQueueItem(from: Int, to: Int) {
        val q = _state.value.queue.toMutableList()
        if (from !in q.indices || to !in q.indices || from == to) return
        q.add(to, q.removeAt(from))
        mediaController?.moveMediaItem(from, to)
        val newIdx = mediaController?.currentMediaItemIndex ?: _state.value.currentIndex
        _state.update {
            it.copy(
                queue = q,
                currentIndex = newIdx,
                currentTrack = q.getOrNull(newIdx) ?: it.currentTrack
            )
        }
    }

    fun clearQueue() {
        hasDeferredRestoredTrack = false
        mediaController?.clearMediaItems()
        unshuffledQueue = emptyList()
        scope.launch(Dispatchers.IO) { core.setSetting("last_played_snapshot_v1", "") }
        _state.update {
            it.copy(
                queue = emptyList(),
                currentIndex = -1,
                currentTrack = null,
                isPlaying = false,
                positionMs = 0L,
                durationMs = 0L
            )
        }
    }

    fun clearPlaybackError() {
        _state.update { it.copy(playbackError = null) }
    }

    fun setDiscoverySelectedSource(sourceId: String) {
        _state.update { it.copy(discoverySelectedSource = sourceId) }
        scope.launch(Dispatchers.IO) { core.setSetting("discovery_selected_source", sourceId) }
    }

    fun persistLastPlayed() {
        val st = _state.value
        val track = st.currentTrack ?: return
        if (track.id.startsWith("radio:")) return
        lastPersistUptimeMs = SystemClock.uptimeMillis()
        val snap = JSONObject()
            .put("trackId", track.id)
            .put("positionMs", _clockState.value.positionMs.coerceAtLeast(0L))
            .put("currentIndex", st.currentIndex.coerceAtLeast(0))
            .put("source", st.playingFrom)
            .put("queueIds", JSONArray().apply {
                st.queue.take(200).forEach { put(it.id) }
            })
            .put(
                "trackJson",
                JSONObject()
                    .put("id", track.id)
                    .put("title", track.title)
                    .put("artist", track.artist)
                    .put("album", track.album)
                    .put("durationMs", track.durationMs)
                    .put("uri", track.uri)
                    .put("artworkUri", track.artworkUri ?: JSONObject.NULL)
                    .put("codec", track.codec)
                    .put("qualityTier", track.qualityTier)
                    .put("isRemoteStream", track.isRemoteStream)
            )
        val raw = snap.toString()
        scope.launch(Dispatchers.IO) {
            core.setSetting("last_played_snapshot_v1", raw)
        }
    }

    private fun restoreLastPlayedSnapshot(libraryTracks: List<Track>) {
        if (_state.value.currentTrack != null) return
        val raw = core.getSetting("last_played_snapshot_v1")?.trim().orEmpty()
        if (raw.isEmpty()) return
        val obj = runCatching { JSONObject(raw) }.getOrNull() ?: return
        val trackId = obj.optString("trackId")
        if (trackId.isBlank()) return
        val byId = libraryTracks.associateBy { it.id }
        val qArr = obj.optJSONArray("queueIds")
        val restoredQueue = buildList {
            if (qArr != null) {
                for (i in 0 until qArr.length()) {
                    byId[qArr.optString(i)]?.let { add(it) }
                }
            }
        }
        val track = byId[trackId] ?: obj.optJSONObject("trackJson")?.let { tj ->
            Track(
                id = tj.optString("id"),
                title = tj.optString("title"),
                artist = tj.optString("artist"),
                album = tj.optString("album"),
                durationMs = tj.optLong("durationMs", 0L),
                uri = tj.optString("uri"),
                artworkUri = if (tj.isNull("artworkUri")) null else tj.optString("artworkUri").takeIf { it.isNotBlank() },
                codec = tj.optString("codec", "audio"),
                qualityTier = tj.optString("qualityTier", "Local"),
                isRemoteStream = tj.optBoolean("isRemoteStream", false)
            )
        } ?: return
        val finalQueue = if (restoredQueue.isNotEmpty()) restoredQueue else listOf(track)
        val storedIdx = obj.optInt("currentIndex", 0)
        val finalIdx = if (finalQueue.getOrNull(storedIdx)?.id == track.id) storedIdx
        else finalQueue.indexOfFirst { it.id == track.id }.coerceAtLeast(0)
        val savedPos = obj.optLong("positionMs", 0L).coerceIn(0L, track.durationMs.coerceAtLeast(0L).let { if (it > 0) it else Long.MAX_VALUE })
        val source = obj.optString("source").ifBlank { "Library" }
        hasDeferredRestoredTrack = true
        _clockState.value = PlaybackClockState(
            positionMs = savedPos,
            positionAnchorUptimeMs = SystemClock.uptimeMillis(),
            durationMs = track.durationMs,
            activeLyricLineIndex = null
        )
        _state.update {
            it.copy(
                queue = finalQueue,
                currentIndex = finalIdx,
                currentTrack = track,
                positionMs = savedPos,
                durationMs = track.durationMs,
                playingFrom = source,
                isPlaying = false
            )
        }
        updateSignalPath(track)
        loadLyricsForTrack(track, forceNetwork = false)
    }

    fun togglePlayPause() {
        val cast = _state.value.activeCastDevice
        if (cast != null) {
            val playing = _state.value.isPlaying
            if (cast.backend == "chromecast") {
                if (playing) castManager.pause() else castManager.play()
            } else {
                val ctrl = cast.controlUrl ?: return
                scope.launch(Dispatchers.IO) {
                    if (playing) core.castDlnaPause(ctrl) else core.castDlnaPlay(ctrl)
                }
            }
            _state.update { it.copy(isPlaying = !playing) }
            return
        }
        val c = mediaController ?: return
        if ((hasDeferredRestoredTrack || c.mediaItemCount == 0) && _state.value.queue.isNotEmpty()) {
            val st = _state.value
            applyQueueToMediaController(
                ordered = st.queue,
                startIndex = st.currentIndex.coerceAtLeast(0),
                startPositionMs = _clockState.value.positionMs,
                autoPlay = true,
                source = st.playingFrom
            )
            return
        }
        if (isEffectivelyPlaying(c)) {
            c.pause()
            persistLastPlayed()
        } else {
            if (c.playbackState == Player.STATE_ENDED) {
                c.seekTo(0L)
            }
            if (c.playbackState == Player.STATE_IDLE) {
                c.prepare()
            }
            c.play()
        }
    }

    fun nextTrack() {
        clearRepeatOneOnManualSwitch()
        val st = _state.value
        st.currentTrack?.let { cur ->
            scope.launch(Dispatchers.IO) { core.recordShuffleVisit(cur.id) }
        }
        if (st.shuffleEnabled &&
            st.repeatMode == RepeatMode.ALL &&
            st.queue.size > 1 &&
            st.currentIndex >= st.queue.lastIndex
        ) {
            reshuffleCycleFromStart()
            return
        }
        val nextIdx = if (st.queue.isNotEmpty()) {
            val cand = st.currentIndex + 1
            if (cand < st.queue.size) cand else if (st.repeatMode == RepeatMode.ALL) 0 else -1
        } else -1
        val nextTr = st.queue.getOrNull(nextIdx)
        if (nextTr != null && nextTr.uri.startsWith("lokal-pending://")) {
            resolveAndPlayPendingAt(nextIdx)
            return
        }
        val cast = _state.value.activeCastDevice
        if (cast != null && st.queue.isNotEmpty()) {
            val idx = if (nextIdx >= 0) nextIdx else st.queue.lastIndex
            val nextTrack = st.queue.getOrNull(idx) ?: return
            _clockState.value = PlaybackClockState(positionMs = 0L, positionAnchorUptimeMs = SystemClock.uptimeMillis(), durationMs = nextTrack.durationMs, activeLyricLineIndex = null)
            _state.update { it.copy(currentIndex = idx, currentTrack = nextTrack, positionMs = 0L, durationMs = nextTrack.durationMs) }
            loadTrackOnActiveCast(cast, nextTrack, 0L, true)
            onActiveTrackChanged(nextTrack)
            return
        }
        if (nextIdx in st.queue.indices) {
            val c = mediaController
            if (hasDeferredRestoredTrack || c == null || c.mediaItemCount == 0) {
                applyQueueToMediaController(st.queue, nextIdx, 0L, autoPlay = true, source = st.playingFrom)
                return
            }
            c.seekTo(nextIdx, 0L)
            if (c.playbackState == Player.STATE_IDLE || c.playbackState == Player.STATE_ENDED) {
                c.prepare()
            }
            c.play()
            return
        }
        mediaController?.seekToNextMediaItem()
    }

    fun attachActivity(activity: Activity) {
        hostActivityRef = WeakReference(activity)
    }

    private fun hasFreshSpotifyWebTokens(): Boolean {
        val raw = core.getSetting("spotify_web_tokens_v1") ?: return false
        return runCatching {
            val obj = JSONObject(raw)
            val token = obj.optString("accessToken")
            val exp = obj.optLong("expiresAtMs", 0L)
            token.isNotBlank() && exp > System.currentTimeMillis() + 60_000L
        }.getOrDefault(false)
    }

    suspend fun ensureSpotifyWebTokens(forceRefresh: Boolean = false): Boolean {
        val spDc = core.getSetting("spotify_cookie")?.trim().orEmpty()
        if (spDc.isEmpty()) return false
        if (!forceRefresh && hasFreshSpotifyWebTokens()) return true
        return spotifyMintMutex.withLock {
            if (!forceRefresh && hasFreshSpotifyWebTokens()) return@withLock true
            val now = SystemClock.uptimeMillis()
            if (!forceRefresh && lastSpotifyMintFailUptimeMs > 0L && now - lastSpotifyMintFailUptimeMs < 45_000L) {
                return@withLock false
            }
            val activity = hostActivityRef?.get() ?: return@withLock false
            val minted = runCatching { SpotifyWebSession.mintTokens(activity, spDc) }.getOrNull()
            if (minted != null) {
                lastSpotifyMintFailUptimeMs = 0L
                core.setSetting("spotify_web_tokens_v1", minted.toJsonString())
                LokalDiagnostics.info("Spotify", "Minted WebPlayer session tokens (hashes=${minted.queryHashes.keys.joinToString()})")
                true
            } else {
                lastSpotifyMintFailUptimeMs = SystemClock.uptimeMillis()
                false
            }
        }
    }

    fun previousTrack() {
        val st = _state.value
        val cast = st.activeCastDevice
        val livePosMs = if (cast != null) {
            _clockState.value.positionMs
        } else {
            mediaController?.currentPosition?.coerceAtLeast(0L) ?: _clockState.value.positionMs
        }
        // Standard music player 10-second rule: pressing Previous after 10s restarts the current track.
        if (livePosMs >= 10_000L) {
            seekTo(0L)
            return
        }
        clearRepeatOneOnManualSwitch()
        st.currentTrack?.let { cur ->
            scope.launch(Dispatchers.IO) { core.recordShuffleVisit(cur.id) }
        }
        if (cast != null && st.queue.isNotEmpty()) {
            val prevIdx = (st.currentIndex - 1).coerceAtLeast(0)
            val prevTrack = st.queue.getOrNull(prevIdx) ?: return
            _clockState.value = PlaybackClockState(positionMs = 0L, positionAnchorUptimeMs = SystemClock.uptimeMillis(), durationMs = prevTrack.durationMs, activeLyricLineIndex = null)
            _state.update { it.copy(currentIndex = prevIdx, currentTrack = prevTrack, positionMs = 0L, durationMs = prevTrack.durationMs) }
            loadTrackOnActiveCast(cast, prevTrack, 0L, true)
            onActiveTrackChanged(prevTrack)
            return
        }
        val prevIdx = (st.currentIndex - 1).coerceAtLeast(0)
        val prevTr = st.queue.getOrNull(prevIdx)
        if (prevTr != null && prevTr.uri.startsWith("lokal-pending://")) {
            resolveAndPlayPendingAt(prevIdx)
            return
        }
        if (st.queue.isNotEmpty()) {
            val c = mediaController
            if (hasDeferredRestoredTrack || c == null || c.mediaItemCount == 0) {
                applyQueueToMediaController(st.queue, prevIdx, 0L, autoPlay = true, source = st.playingFrom)
                return
            }
            c.seekTo(prevIdx, 0L)
            if (c.playbackState == Player.STATE_IDLE || c.playbackState == Player.STATE_ENDED) {
                c.prepare()
            }
            c.play()
            return
        }
        mediaController?.seekToPreviousMediaItem()
    }

    fun seekTo(positionMs: Long) {
        val clamped = positionMs.coerceAtLeast(0L)
        val cast = _state.value.activeCastDevice
        val anchorNow = SystemClock.uptimeMillis()
        val activeLine = computeActiveLineIndex(_state.value.lyricsDocument, clamped)
        _clockState.value = _clockState.value.copy(
            positionMs = clamped,
            positionAnchorUptimeMs = anchorNow,
            activeLyricLineIndex = activeLine
        )
        if (cast != null) {
            if (cast.backend == "chromecast") {
                castManager.seek(clamped)
            } else {
                cast.controlUrl?.let { ctrl ->
                    scope.launch(Dispatchers.IO) { core.castDlnaSeek(ctrl, clamped) }
                }
            }
            return
        }
        if (hasDeferredRestoredTrack && (mediaController?.mediaItemCount ?: 0) == 0) {
            persistLastPlayed()
            return
        }
        mediaController?.seekTo(clamped)
        persistLastPlayed()
    }

    fun toggleShuffle() {
        val next = !_state.value.shuffleEnabled
        _state.update { it.copy(shuffleEnabled = next) }
        val st = _state.value
        val current = st.currentTrack
        val sourceList = unshuffledQueue.ifEmpty { st.queue }
        if (sourceList.size <= 1) return

        scope.launch(Dispatchers.IO) {
            val reordered = if (next) {
                core.smartShuffle(sourceList, pinTrackId = current?.id)
            } else {
                sourceList
            }
            val targetIdx = if (current != null) {
                reordered.indexOfFirst { it.id == current.id }.coerceAtLeast(0)
            } else 0

            withContext(Dispatchers.Main) {
                replaceQueuePreservingCurrentPlayback(reordered, targetIdx)
            }
        }
    }

    private fun replaceQueuePreservingCurrentPlayback(newQueue: List<Track>, newCurrentIndex: Int) {
        val controller = mediaController
        val oldIdx = _state.value.currentIndex
        val current = newQueue.getOrNull(newCurrentIndex)
        _state.update {
            it.copy(
                queue = newQueue,
                currentIndex = newCurrentIndex,
                currentTrack = current
            )
        }
        if (controller == null) return
        controller.shuffleModeEnabled = false
        if (oldIdx >= 0 && oldIdx < controller.mediaItemCount && current != null) {
            // Splice surrounding items without interrupting the currently playing audio buffer!
            isReshufflingCycle = true
            try {
                if (oldIdx + 1 < controller.mediaItemCount) {
                    controller.removeMediaItems(oldIdx + 1, controller.mediaItemCount)
                }
                if (oldIdx > 0) {
                    controller.removeMediaItems(0, oldIdx)
                }
                val beforeItems = newQueue.take(newCurrentIndex).map { trackToMediaItem(it) }
                val afterItems = newQueue.drop(newCurrentIndex + 1).map { trackToMediaItem(it) }
                if (beforeItems.isNotEmpty()) {
                    controller.addMediaItems(0, beforeItems)
                }
                if (afterItems.isNotEmpty()) {
                    controller.addMediaItems(newCurrentIndex + 1, afterItems)
                }
            } finally {
                isReshufflingCycle = false
            }
        } else {
            val pos = controller.currentPosition.coerceAtLeast(0L)
            val wasPlaying = controller.isPlaying
            controller.setMediaItems(newQueue.map { trackToMediaItem(it) }, newCurrentIndex, pos)
            controller.prepare()
            if (wasPlaying) controller.play()
        }
    }

    fun resetShuffleCooldown() {
        scope.launch(Dispatchers.IO) {
            core.resetShuffleCooldown()
            _state.update { it.copy(shuffleStatusMessage = "Shuffle cooldown reset") }
        }
    }

    fun setLinkAutoDiscovery(enabled: Boolean) {
        _state.update { it.copy(linkAutoDiscovery = enabled) }
        scope.launch(Dispatchers.IO) {
            core.setSetting("link_auto_discovery", if (enabled) "true" else "false")
        }
        if (enabled && !_state.value.linkDiscoveryRunning) {
            startLinkDiscovery()
        } else if (!enabled && _state.value.linkDiscoveryRunning) {
            stopLinkDiscovery()
        }
    }

    fun cycleRepeat() {
        val next = when (_state.value.repeatMode) {
            RepeatMode.OFF -> RepeatMode.ALL
            RepeatMode.ALL -> RepeatMode.ONE
            RepeatMode.ONE -> RepeatMode.OFF
        }
        mediaController?.repeatMode = when (next) {
            RepeatMode.OFF -> Player.REPEAT_MODE_OFF
            RepeatMode.ALL -> Player.REPEAT_MODE_ALL
            RepeatMode.ONE -> Player.REPEAT_MODE_ONE
        }
        _state.update { it.copy(repeatMode = next) }
    }

    fun setPlaybackSpeed(speed: Float) {
        val clamped = speed.coerceIn(0.5f, 2.0f)
        mediaController?.setPlaybackParameters(PlaybackParameters(clamped, clamped))
        _state.update { it.copy(playbackSpeed = clamped) }
        _state.value.currentTrack?.let { updateSignalPath(it) }
    }

    fun setSleepTimerMinutes(minutes: Int?) {
        sleepTimerJob?.cancel()
        if (minutes == null || minutes <= 0) {
            _state.update { it.copy(sleepTimerRemainingSec = null) }
            return
        }
        sleepTimerJob = scope.launch {
            var remaining = minutes * 60
            while (remaining > 0 && isActive) {
                _state.update { it.copy(sleepTimerRemainingSec = remaining) }
                delay(1000L)
                remaining -= 1
            }
            mediaController?.pause()
            _state.update { it.copy(sleepTimerRemainingSec = null) }
        }
    }

    // --- 10-Band EQ & Honest Signal Path ---

    fun setEqEnabled(enabled: Boolean) {
        _state.update { it.copy(eqEnabled = enabled) }
        applyAndroidEqualizer()
        _state.value.currentTrack?.let { updateSignalPath(it) }
    }

    fun selectEqPreset(preset: EqPreset) {
        _state.update {
            it.copy(
                activeEqPresetId = preset.id,
                customEqGainsDb = preset.gainsDb,
                eqEnabled = preset.id != "flat" || it.eqEnabled
            )
        }
        applyAndroidEqualizer()
        _state.value.currentTrack?.let { updateSignalPath(it) }
    }

    fun setEqBandGain(index: Int, gainDb: Float) {
        val current = _state.value.customEqGainsDb.toMutableList()
        if (index !in current.indices) return
        current[index] = gainDb.coerceIn(-12f, 12f)
        _state.update {
            it.copy(
                activeEqPresetId = "custom",
                customEqGainsDb = current,
                eqEnabled = true
            )
        }
        applyAndroidEqualizer()
        _state.value.currentTrack?.let { updateSignalPath(it) }
    }

    private fun applyAndroidEqualizer() {
        try {
            if (equalizer == null) {
                equalizer = Equalizer(0, 0)
            }
            val eq = equalizer ?: return
            eq.enabled = _state.value.eqEnabled
            val gains = _state.value.customEqGainsDb
            val bands = _state.value.eqCatalog.bands
            val hwBands = eq.numberOfBands.toInt()
            val range = eq.bandLevelRange
            val minMb = range[0].toInt()
            val maxMb = range[1].toInt()
            for (b in 0 until hwBands) {
                val centerHz = eq.getCenterFreq(b.toShort()) / 1000
                val nearestIdx = bands.indices.minByOrNull { kotlin.math.abs(bands[it].frequencyHz - centerHz) } ?: 0
                val db = gains.getOrElse(nearestIdx) { 0f }
                val mb = (db * 100f).toInt().coerceIn(minMb, maxMb).toShort()
                eq.setBandLevel(b.toShort(), mb)
            }
        } catch (_: Throwable) {
            // Device hardware EQ unavailable; state remains tracked cleanly for honest DSP reporting.
        }
    }

    private fun updateSignalPath(track: Track) {
        val st = _state.value
        val eqOn = st.eqEnabled
        val speed = st.playbackSpeed
        val replayGainOn = st.replayGain || st.replayGainMode != "off"
        val extraDsp = replayGainOn || st.crossfadeSec > 0 || st.skipSilence
        val anyDsp = eqOn || extraDsp || kotlin.math.abs(speed - 1.0f) > 0.005f
        val isLossless = track.codec.lowercase() in setOf("flac", "alac", "wav", "aiff", "aif", "pcm", "dsd", "dsf", "dff")
        val bpStatus = usbBitPerfect.configureForTrack(
            controller = mediaController,
            sampleRateHz = track.sampleRateHz,
            bitDepth = track.bitDepth,
            isLossless = isLossless,
            enabled = st.bitPerfectUsbEnabled,
            anyDspActive = anyDsp
        )
        _state.update {
            it.copy(
                bitPerfectVerified = bpStatus.verified,
                bitPerfectStatusDetail = bpStatus.reason
            )
        }
        val route = when {
            bpStatus.verified -> "Verified Bit-Perfect → ${bpStatus.deviceName ?: "USB DAC"}"
            track.isRemoteStream -> "LAN Stream → Android OS Mixer"
            else -> "Android Media3 / OS Mixer"
        }
        scope.launch(Dispatchers.IO) {
            val verdict = core.evaluateSignalPath(
                track = track,
                eqEnabled = eqOn,
                playbackSpeed = speed,
                outputRoute = route,
                extraDspActive = extraDsp,
                osMixed = !bpStatus.verified,
                exclusiveHardwareTransport = bpStatus.verified
            )
            _state.update { it.copy(signalPath = verdict) }
        }
    }

    fun refreshUsbDacDevices() {
        val dacs = usbBitPerfect.enumerateUsbDacs()
        _state.update { it.copy(usbDacDevices = dacs) }
    }

    fun setBitPerfectUsbEnabled(enabled: Boolean) {
        _state.update { st ->
            if (enabled) {
                st.copy(
                    bitPerfectUsbEnabled = true,
                    eqEnabled = false,
                    crossfadeSec = 0,
                    skipSilence = false,
                    replayGain = false,
                    replayGainMode = "off",
                    playbackSpeed = 1.0f
                )
            } else {
                st.copy(bitPerfectUsbEnabled = false, bitPerfectVerified = false, bitPerfectStatusDetail = "Bit-perfect mode off (Android OS mixer)")
            }
        }
        if (enabled) {
            applyAndroidEqualizer()
            AudioEngineService.setSkipSilence(false)
            mediaController?.setPlaybackParameters(PlaybackParameters(1.0f, 1.0f))
        } else {
            usbBitPerfect.clear()
        }
        _state.value.currentTrack?.let { updateSignalPath(it) }
        scope.launch(Dispatchers.IO) {
            core.setSetting("uac2_bit_perfect_enabled", enabled.toString())
            if (enabled) {
                core.setSetting("crossfade_sec", "0")
                core.setSetting("skip_silence", "false")
                core.setSetting("replay_gain", "false")
                core.setSetting("replay_gain_mode", "off")
            }
        }
    }

    fun setUsbBtPref(
        autoEngageUsbDac: Boolean = _state.value.autoEngageUsbDac,
        pauseOnUsbAttach: Boolean = _state.value.pauseOnUsbAttach,
        pauseOnUsbDetach: Boolean = _state.value.pauseOnUsbDetach,
        motionArtDuringBitPerfect: Boolean = _state.value.motionArtDuringBitPerfect,
        pauseOnBtDisconnect: Boolean = _state.value.pauseOnBtDisconnect,
        resumeOnBtReconnect: Boolean = _state.value.resumeOnBtReconnect
    ) {
        _state.update {
            it.copy(
                autoEngageUsbDac = autoEngageUsbDac,
                pauseOnUsbAttach = pauseOnUsbAttach,
                pauseOnUsbDetach = pauseOnUsbDetach,
                motionArtDuringBitPerfect = motionArtDuringBitPerfect,
                pauseOnBtDisconnect = pauseOnBtDisconnect,
                resumeOnBtReconnect = resumeOnBtReconnect
            )
        }
        scope.launch(Dispatchers.IO) {
            core.setSetting("uac2_auto_engage_usb_dac", autoEngageUsbDac.toString())
            core.setSetting("pause_on_usb_attach", pauseOnUsbAttach.toString())
            core.setSetting("pause_on_usb_detach", pauseOnUsbDetach.toString())
            core.setSetting("motion_art_during_bit_perfect", motionArtDuringBitPerfect.toString())
            core.setSetting("pause_on_bt_disconnect", pauseOnBtDisconnect.toString())
            core.setSetting("resume_on_bt_reconnect", resumeOnBtReconnect.toString())
        }
    }

    // --- Synced Lyrics (Opt-In Online Fetch + SQLite Cache) ---

    fun setLyricsAutoFetch(enabled: Boolean) {
        _state.update { it.copy(lyricsAutoFetch = enabled) }
        scope.launch(Dispatchers.IO) {
            core.setSetting("lyrics_auto_fetch", if (enabled) "true" else "false")
        }
        _state.value.currentTrack?.let { loadLyricsForTrack(it, forceNetwork = enabled) }
    }

    fun setInvertTrackSwipe(enabled: Boolean) {
        _state.update { it.copy(invertTrackSwipe = enabled) }
        scope.launch(Dispatchers.IO) {
            core.setSetting("swipe_queue_directions_reversed", if (enabled) "true" else "false")
        }
    }

    private fun lyricsSyncRank(doc: LyricsDocument?): Int = when {
        doc == null || (doc.lines.isEmpty() && doc.plainText.isBlank()) -> 0
        doc.wordSynced -> 3
        doc.synced -> 2
        else -> 1
    }

    fun loadLyricsForTrack(track: Track, forceNetwork: Boolean = false) {
        val expectedTrackId = track.id
        val allowNetwork = forceNetwork || _state.value.lyricsAutoFetch
        lyricsLoadJob?.cancel()
        _clockState.value = _clockState.value.copy(activeLyricLineIndex = null)
        _state.update { it.copy(lyricsLoading = true, lyricsDocument = null, activeLyricLineIndex = null, lyricsProviderOverride = "auto") }
        lyricsLoadJob = scope.launch(Dispatchers.IO) {
            // 1. Check local sidecar & embedded tags FIRST (1:1 Flutter priority: local lyrics win instantly with zero network!).
            val localPair = LocalLyricsReader.readLocalLyrics(context, track.uri)
            val localDoc = localPair?.let { (raw, provider) ->
                runCatching { core.parseLyrics(raw, provider) }.getOrNull()
            }?.takeIf { it.lines.isNotEmpty() || it.plainText.isNotBlank() }

            if (_state.value.currentTrack?.id != expectedTrackId) return@launch
            if (localDoc != null && !forceNetwork) {
                _state.update { it.copy(lyricsLoading = false, lyricsDocument = localDoc, lyricsProviderOverride = "local") }
                return@launch
            }
            if (localDoc != null) {
                _state.update { it.copy(lyricsDocument = localDoc) }
            }

            // 2. Check local SQLite cache BEFORE any network fetch!
            if (!forceNetwork) {
                val cachedDoc = runCatching {
                    core.fetchLyrics(
                        artist = track.artist,
                        title = track.title,
                        album = track.album,
                        durationSec = (track.durationMs / 1000L).takeIf { it > 0L },
                        allowNetwork = false
                    )
                }.getOrNull()?.takeIf { it.lines.isNotEmpty() || it.plainText.isNotBlank() }
                if (_state.value.currentTrack?.id != expectedTrackId) return@launch
                if (cachedDoc != null) {
                    _state.update { it.copy(lyricsLoading = false, lyricsDocument = cachedDoc) }
                    return@launch
                }
            }

            if (!allowNetwork) {
                _state.update { it.copy(lyricsLoading = false) }
                return@launch
            }

            // 3. Online fetch ONLY when neither local nor cache had lyrics (or user forced refresh).
            val onlineDoc = core.fetchLyrics(
                artist = track.artist,
                title = track.title,
                album = track.album,
                durationSec = (track.durationMs / 1000L).takeIf { it > 0L },
                allowNetwork = true
            )
            if (_state.value.currentTrack?.id != expectedTrackId) return@launch
            val bestDoc = onlineDoc ?: localDoc
            _state.update { it.copy(lyricsLoading = false, lyricsDocument = bestDoc) }
        }
    }

    fun loadLyricsFromProvider(track: Track, provider: String, forceRefresh: Boolean = true) {
        _state.update { it.copy(lyricsLoading = true, lyricsProviderOverride = provider) }
        scope.launch(Dispatchers.IO) {
            if (provider.equals("local", ignoreCase = true) || provider.startsWith("local:", ignoreCase = true)) {
                val localPair = LocalLyricsReader.readLocalLyrics(context, track.uri)
                val localDoc = localPair?.let { (raw, src) ->
                    runCatching { core.parseLyrics(raw, src) }.getOrNull()
                }?.takeIf { it.lines.isNotEmpty() || it.plainText.isNotBlank() }
                _state.update { st ->
                    st.copy(
                        lyricsLoading = false,
                        lyricsDocument = localDoc ?: st.lyricsDocument
                    )
                }
                return@launch
            }
            val doc = core.fetchLyricsFromProvider(
                artist = track.artist,
                title = track.title,
                album = track.album,
                durationSec = (track.durationMs / 1000L).takeIf { it > 0L },
                provider = provider,
                forceRefresh = forceRefresh
            )
            _state.update { st ->
                st.copy(
                    lyricsLoading = false,
                    lyricsDocument = doc ?: st.lyricsDocument
                )
            }
        }
    }

    suspend fun searchLyricsOnline(query: String, artist: String? = null, title: String? = null): List<LyricsSearchCandidate> =
        withContext(Dispatchers.IO) {
            core.searchLyricsOnline(query, artist, title)
        }

    fun applyLyricsCandidate(track: Track, candidate: LyricsSearchCandidate) {
        val syncedRaw = candidate.syncedLyrics
        val plainRaw = candidate.plainLyrics
        val format = if (!syncedRaw.isNullOrBlank()) "lrc" else "plain"
        val raw = syncedRaw ?: plainRaw ?: return
        _state.update { it.copy(lyricsLoading = true) }
        scope.launch(Dispatchers.IO) {
            val doc = core.applyLyricsCandidate(
                artist = track.artist,
                title = track.title,
                album = track.album,
                provider = candidate.provider,
                format = format,
                raw = raw
            )
            _state.update { it.copy(lyricsLoading = false, lyricsDocument = doc) }
        }
    }

    fun discoverMusicVideoForTrack(track: Track, force: Boolean = false) {
        if (!_state.value.musicVideosEnabled) {
            _state.update { it.copy(matchedMusicVideoId = null, musicVideoLoading = false) }
            return
        }
        val expectedId = track.id
        _state.update { it.copy(matchedMusicVideoId = null, musicVideoLoading = true) }
        scope.launch(Dispatchers.IO) {
            val match = core.findMusicVideo(
                trackId = track.id,
                artist = track.artist,
                title = track.title,
                durationMs = track.durationMs,
                force = force
            )
            if (_state.value.currentTrack?.id == expectedId) {
                _state.update {
                    it.copy(
                        matchedMusicVideoId = match.videoId,
                        musicVideoLoading = false,
                        cachedMusicVideos = if (!match.videoId.isNullOrBlank()) it.cachedMusicVideos + (expectedId to match) else it.cachedMusicVideos
                    )
                }
            }
        }
    }

    fun pauseForVideo(): Boolean {
        val wasPlaying = _state.value.isPlaying
        if (wasPlaying) {
            val mc = mediaController
            if (mc != null && mc.isPlaying) {
                mc.pause()
            } else if (_state.value.activeCastDevice != null) {
                togglePlayPause()
            }
            _state.update { it.copy(isPlaying = false) }
        }
        return wasPlaying
    }

    fun resumeAfterVideo(shouldResume: Boolean) {
        if (shouldResume && !_state.value.isPlaying) {
            mediaController?.play()
            _state.update { it.copy(isPlaying = true) }
        }
    }

    fun setCoverFlowIndex(index: Int) {
        _state.update { it.copy(coverFlowIndex = index) }
    }

    fun refreshHomeMixes() {
        val nextSeed = (System.currentTimeMillis() and 0x7FFFFFFF).toInt()
        _state.update { it.copy(coverFlowSeed = nextSeed, coverFlowIndex = -1) }
        scope.launch(Dispatchers.IO) {
            refreshLibraryDerived()
        }
    }

    // --- Theme, Appearance, Spatial Atmos, Volume & Discovery Settings ---

    private fun readSystemVolumeFraction(): Float {
        return try {
            val am = audioManager ?: return 0.85f
            val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
            val cur = am.getStreamVolume(AudioManager.STREAM_MUSIC)
            (cur.toFloat() / max.toFloat()).coerceIn(0f, 1f)
        } catch (_: Throwable) {
            0.85f
        }
    }

    fun setVolume(fraction: Float) {
        val clamped = fraction.coerceIn(0f, 1f)
        _state.update { it.copy(volume = clamped) }
        val cast = _state.value.activeCastDevice
        if (cast != null) {
            if (cast.backend == "chromecast") {
                castManager.setVolume(clamped.toDouble())
            } else {
                scope.launch(Dispatchers.IO) {
                    core.castDlnaSetVolume(cast.renderingControlUrl, cast.groupRenderingControlUrl, clamped.toDouble())
                }
            }
            return
        }
        try {
            val am = audioManager
            if (am != null) {
                val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                am.setStreamVolume(AudioManager.STREAM_MUSIC, kotlin.math.round(clamped * max).toInt().coerceIn(0, max), 0)
            } else {
                mediaController?.volume = clamped
            }
        } catch (_: Throwable) {
            mediaController?.volume = clamped
        }
    }

    fun dispatchCastVolumeKey(event: KeyEvent): Boolean {
        val cast = _state.value.activeCastDevice ?: return false
        if (cast.backend == "chromecast") return castManager.dispatchVolumeKey(event)
        val code = event.keyCode
        if (code != KeyEvent.KEYCODE_VOLUME_UP && code != KeyEvent.KEYCODE_VOLUME_DOWN) return false
        if (event.action == KeyEvent.ACTION_DOWN) {
            val delta = if (code == KeyEvent.KEYCODE_VOLUME_UP) 0.05f else -0.05f
            setVolume((_state.value.volume + delta).coerceIn(0f, 1f))
        }
        return true
    }

    // --- Google Home / Chromecast & Sonos / DLNA Casting ---

    fun discoverCastDevices() {
        if (_state.value.isDiscoveringCast) return
        _state.update { it.copy(isDiscoveringCast = true, castError = null) }
        scope.launch {
            try {
                val localRoutes = castManager.getLocalOutputRoutes()
                _state.update { it.copy(localOutputRoutes = localRoutes) }
                val ccDeferred = async { castManager.discoverChromecast(3200L) }
                val dlnaDeferred = async(Dispatchers.IO) {
                    try { core.castDlnaDiscover(3200L) } catch (_: Throwable) { emptyList() }
                }
                val combined = dlnaDeferred.await() + ccDeferred.await()
                _state.update {
                    it.copy(
                        castDevices = combined,
                        localOutputRoutes = castManager.getLocalOutputRoutes(),
                        isDiscoveringCast = false
                    )
                }
            } catch (e: Throwable) {
                _state.update {
                    it.copy(isDiscoveringCast = false, castError = e.message ?: "Output scan failed")
                }
            }
        }
    }

    fun selectLocalOutputRoute(routeId: String) {
        if (_state.value.activeCastDevice != null) {
            disconnectCastDevice()
        }
        castManager.selectLocalOutputRoute(routeId)
        refreshOutputDevice()
        _state.update { it.copy(localOutputRoutes = castManager.getLocalOutputRoutes()) }
    }

    fun connectCastDevice(device: CastDevice) {
        if (_state.value.castBusy) return
        _state.update { it.copy(castBusy = true, castError = null) }
        val track = _state.value.currentTrack
        val resumePos = _clockState.value.positionMs
        val wasPlaying = _state.value.isPlaying
        try { mediaController?.pause() } catch (_: Throwable) {}

        scope.launch(Dispatchers.IO) {
            try {
                val target = if (device.backend == "dlna" && device.isSonos) {
                    core.castDlnaResolveCoordinator(device)
                } else device

                val publishedUrl = if (track != null) publishTrackForCast(track) else null
                val mime = track?.let { mimeForCodec(it.codec) } ?: "audio/mpeg"

                if (target.backend == "chromecast") {
                    withContext(Dispatchers.Main) {
                        castManager.connect(target.id) { res ->
                            res.onSuccess {
                                _state.update {
                                    it.copy(
                                        activeCastDevice = target,
                                        activeOutputDeviceName = target.name,
                                        activeOutputRouteType = OutputRouteType.CAST_REMOTE,
                                        castBusy = false
                                    )
                                }
                                if (track != null && !publishedUrl.isNullOrBlank()) {
                                    castManager.load(
                                        url = publishedUrl,
                                        title = track.title,
                                        artist = track.artist,
                                        album = track.album,
                                        artworkUrl = track.artworkUri,
                                        contentType = mime,
                                        autoplay = wasPlaying,
                                        positionMs = resumePos,
                                        trackId = track.id
                                    )
                                }
                            }.onFailure { err ->
                                _state.update { it.copy(castBusy = false, castError = err.message ?: "Cast connect failed") }
                            }
                        }
                    }
                } else {
                    val ctrl = target.controlUrl ?: throw IllegalStateException("Speaker has no AVTransport control URL")
                    if (track != null && !publishedUrl.isNullOrBlank()) {
                        core.castDlnaLoad(
                            controlUrl = ctrl,
                            mediaUrl = publishedUrl,
                            title = track.title,
                            artist = track.artist,
                            album = track.album,
                            artworkUrl = track.artworkUri,
                            contentType = mime,
                            isSonos = target.isSonos,
                            autoplay = wasPlaying
                        ).getOrThrow()
                        if (resumePos > 2000L) {
                            core.castDlnaSeek(ctrl, resumePos)
                        }
                    }
                    val remoteVol = core.castDlnaGetVolume(target.renderingControlUrl, target.groupRenderingControlUrl)
                    withContext(Dispatchers.Main) {
                        _state.update {
                            it.copy(
                                activeCastDevice = target,
                                activeOutputDeviceName = target.name,
                                activeOutputRouteType = OutputRouteType.CAST_REMOTE,
                                volume = remoteVol?.toFloat()?.coerceIn(0f, 1f) ?: it.volume,
                                isPlaying = wasPlaying,
                                castBusy = false
                            )
                        }
                        startDlnaPolling(target)
                    }
                }
            } catch (e: Throwable) {
                withContext(Dispatchers.Main) {
                    _state.update { it.copy(castBusy = false, castError = e.message ?: "Could not connect to ${device.name}") }
                }
            }
        }
    }

    fun disconnectCastDevice() {
        val active = _state.value.activeCastDevice ?: return
        dlnaPollJob?.cancel()
        dlnaPollJob = null
        if (active.backend == "chromecast") {
            castManager.disconnect()
        } else {
            active.controlUrl?.let { ctrl ->
                scope.launch(Dispatchers.IO) { core.castDlnaStop(ctrl) }
            }
        }
        _state.update {
            it.copy(
                activeCastDevice = null,
                volume = readSystemVolumeFraction(),
                castError = null
            )
        }
        refreshOutputDevice()
    }

    private fun startDlnaPolling(device: CastDevice) {
        dlnaPollJob?.cancel()
        val ctrl = device.controlUrl ?: return
        dlnaPollJob = scope.launch(Dispatchers.IO) {
            while (isActive && _state.value.activeCastDevice?.id == device.id) {
                val info = core.castDlnaGetPosition(ctrl)
                if (info != null) {
                    val pos = info.optLong("position_ms", 0L)
                    val dur = info.optLong("duration_ms", 0L)
                    val playing = info.optBoolean("playing", false)
                    withContext(Dispatchers.Main) {
                        val safeDur = if (dur > 0) dur else _clockState.value.durationMs
                        _clockState.value = _clockState.value.copy(
                            positionMs = pos,
                            positionAnchorUptimeMs = SystemClock.uptimeMillis(),
                            durationMs = safeDur
                        )
                        val cur = _state.value
                        if (cur.isPlaying != playing || (dur > 0 && cur.durationMs != dur)) {
                            _state.update {
                                it.copy(
                                    durationMs = if (dur > 0) dur else it.durationMs,
                                    isPlaying = playing
                                )
                            }
                        }
                    }
                }
                val vol = core.castDlnaGetVolume(device.renderingControlUrl, device.groupRenderingControlUrl)
                if (vol != null) {
                    withContext(Dispatchers.Main) {
                        _state.update { it.copy(volume = vol.toFloat().coerceIn(0f, 1f)) }
                    }
                }
                delay(1500L)
            }
        }
    }

    private fun publishTrackForCast(track: Track): String? {
        val ext = track.codec.lowercase().ifBlank { "flac" }
        val safeName = "track.$ext"
        val mime = mimeForCodec(ext)
        if (track.uri.startsWith("http://") || track.uri.startsWith("https://")) {
            return if (track.httpHeaders.isNotEmpty()) {
                core.castServerPublishRelay(track.uri, safeName, track.httpHeaders, mime).getOrNull()
            } else {
                track.uri
            }
        }
        val filePath = if (track.uri.startsWith("file://")) {
            Uri.parse(track.uri).path
        } else if (track.uri.startsWith("content://")) {
            val tmp = File(context.cacheDir, "cast_stage.$ext")
            try {
                context.contentResolver.openInputStream(Uri.parse(track.uri))?.use { input ->
                    tmp.outputStream().use { out -> input.copyTo(out) }
                }
                tmp.absolutePath
            } catch (_: Throwable) { null }
        } else {
            track.uri
        }
        if (filePath.isNullOrBlank()) return null
        return core.castServerPublishFile(filePath, safeName, mime).getOrNull()
    }

    private fun mimeForCodec(codec: String): String = when (codec.lowercase()) {
        "flac" -> "audio/flac"
        "wav" -> "audio/wav"
        "alac", "m4a", "aac" -> "audio/mp4"
        "ogg", "opus" -> "audio/ogg"
        else -> "audio/mpeg"
    }

    fun setThemeId(theme: LokalThemeId) {
        _state.update { it.copy(themeId = theme, accentHex = theme.defaultAccentHex) }
        scope.launch(Dispatchers.IO) {
            core.setSetting("theme_id", theme.id)
            core.setSetting("accent_hex", theme.defaultAccentHex.toString())
        }
    }

    fun setAccentHex(hex: Long) {
        _state.update { it.copy(accentHex = hex) }
        scope.launch(Dispatchers.IO) {
            core.setSetting("accent_hex", hex.toString())
        }
    }

    fun setAccentTheme(theme: AccentTheme) {
        _state.update { it.copy(accentTheme = theme, accentHex = theme.hex) }
        scope.launch(Dispatchers.IO) {
            core.setSetting("accent_theme", theme.id)
            core.setSetting("accent_hex", theme.hex.toString())
        }
    }

    fun setLayoutMode(mode: LayoutMode) {
        _state.update { it.copy(layoutMode = mode) }
        scope.launch(Dispatchers.IO) { core.setSetting("layout_mode", mode.id) }
    }

    fun setPlayerArtworkStyle(style: PlayerArtworkStyle) {
        _state.update {
            it.copy(
                playerArtworkStyle = style,
                rotatingCd = style == PlayerArtworkStyle.ROTATING_CD
            )
        }
        scope.launch(Dispatchers.IO) {
            core.setSetting("player_artwork_style", style.id)
            core.setSetting("rotating_cd", (style == PlayerArtworkStyle.ROTATING_CD).toString())
        }
    }

    fun setRotatingCd(enabled: Boolean) {
        setPlayerArtworkStyle(if (enabled) PlayerArtworkStyle.ROTATING_CD else PlayerArtworkStyle.COVER)
    }

    fun setFullscreenCoverMode(enabled: Boolean) {
        _state.update { it.copy(fullscreenCoverMode = enabled) }
        scope.launch(Dispatchers.IO) { core.setSetting("fullscreen_cover_mode", enabled.toString()) }
    }

    fun setShowHomeGreeting(enabled: Boolean) {
        _state.update { it.copy(showHomeGreeting = enabled) }
        scope.launch(Dispatchers.IO) { core.setSetting("show_home_greeting", enabled.toString()) }
    }

    fun setSeekbarStyle(style: SeekbarStyle) {
        _state.update { it.copy(seekbarStyle = style) }
        scope.launch(Dispatchers.IO) { core.setSetting("seekbar_style", style.id) }
    }

    fun setBackgroundBlurIntensity(intensity: Int) {
        val clamped = intensity.coerceIn(20, 100)
        _state.update { it.copy(backgroundBlurIntensity = clamped) }
        scope.launch(Dispatchers.IO) { core.setSetting("bg_blur_intensity", clamped.toString()) }
    }

    fun setRenderingBudget(budget: RenderingBudget) {
        _state.update { it.copy(renderingBudget = budget) }
        scope.launch(Dispatchers.IO) { core.setSetting("rendering_budget", budget.id) }
    }

    fun setMusicVideosEnabled(enabled: Boolean) {
        _state.update { it.copy(musicVideosEnabled = enabled, youtubeMusicMatchVideos = enabled) }
        scope.launch(Dispatchers.IO) {
            core.setSetting("music_videos_enabled", enabled.toString())
            core.setSetting("ytm_match_videos", enabled.toString())
        }
    }

    fun setMovingCoverProvider(provider: String) {
        _state.update { it.copy(movingCoverProvider = provider) }
        scope.launch(Dispatchers.IO) { core.setSetting("moving_cover_provider", provider) }
    }

    fun motionSongKey(track: Track): String {
        val norm = { s: String -> s.lowercase().replace(Regex("[^a-z0-9]+"), " ").trim() }
        val primary = splitArtistCredits(track.artist).firstOrNull() ?: track.artist
        return "${norm(primary)}|${norm(track.title)}"
    }

    fun isMotionDisabledFor(track: Track): Boolean {
        val disabled = _state.value.perSongDisabledMotionIds
        return track.id in disabled || motionSongKey(track) in disabled
    }

    fun togglePerSongMotion(trackId: String) {
        val current = _state.value.currentTrack?.takeIf { it.id == trackId }
            ?: _state.value.queue.firstOrNull { it.id == trackId }
        val key = current?.let { motionSongKey(it) }
        val cur = _state.value.perSongDisabledMotionIds
        val wasDisabled = trackId in cur || (key != null && key in cur)
        val next = if (wasDisabled) {
            cur - trackId - listOfNotNull(key).toSet()
        } else {
            cur + trackId + listOfNotNull(key).toSet()
        }
        _state.update { st ->
            st.copy(
                perSongDisabledMotionIds = next,
                activeMotionCover = if (!wasDisabled && st.currentTrack?.id == trackId) null else st.activeMotionCover
            )
        }
        scope.launch(Dispatchers.IO) {
            core.setSetting("per_song_disabled_motion", next.joinToString(","))
            core.setSetting("motion_disabled_songs", next.joinToString("\n"))
        }
        if (wasDisabled && current != null && _state.value.currentTrack?.id == trackId) {
            resolveMotionCoverForTrack(current)
        }
    }

    fun setPreferDolbyAtmos(prefer: Boolean) {
        _state.update { it.copy(preferDolbyAtmos = prefer) }
        scope.launch(Dispatchers.IO) { core.setSetting("prefer_dolby_atmos", prefer.toString()) }
    }

    fun setAtmosMode(mode: AtmosSpatialMode) {
        // Legacy no-op kept for source compatibility; Atmos is now strictly real Tidal/Amazon streams.
        _state.update { it.copy(atmosMode = AtmosSpatialMode.OFF) }
    }

    fun setAtmosSpatialWidth(width: Int) {
        _state.update { it.copy(atmosSpatialWidth = width.coerceIn(10, 100)) }
    }

    fun applyAutoEqProfile(profile: AutoEqProfile) {
        _state.update {
            it.copy(
                activeEqPresetId = "autoeq_${profile.id}",
                customEqGainsDb = profile.gainsDb,
                eqEnabled = true
            )
        }
        applyAndroidEqualizer()
        _state.value.currentTrack?.let { updateSignalPath(it) }
    }

    fun importLocalLyrics(rawContent: String, providerLabel: String = "Local File") {
        scope.launch(Dispatchers.IO) {
            val doc = core.parseLyrics(rawContent, providerLabel)
            if (doc != null) {
                _state.update { it.copy(lyricsDocument = doc, lyricsLoading = false) }
            }
        }
    }

    fun setLyricsDisplayPrefs(
        prioritizeSyllable: Boolean = _state.value.prioritizeSyllableLyrics,
        showTranslation: Boolean = _state.value.showLyricsTranslation,
        showRomanization: Boolean = _state.value.showLyricsRomanization
    ) {
        _state.update {
            it.copy(
                prioritizeSyllableLyrics = prioritizeSyllable,
                showLyricsTranslation = showTranslation,
                showLyricsRomanization = showRomanization
            )
        }
        scope.launch(Dispatchers.IO) {
            core.setSetting("prioritize_syllable_lyrics", prioritizeSyllable.toString())
            core.setSetting("show_lyrics_translation", showTranslation.toString())
            core.setSetting("show_lyrics_romanization", showRomanization.toString())
        }
    }

    fun setPlaybackPref(
        crossfadeSec: Int = _state.value.crossfadeSec,
        crossfadeCurve: String = _state.value.crossfadeCurve,
        gapless: Boolean = _state.value.gapless,
        skipSilence: Boolean = _state.value.skipSilence,
        replayGain: Boolean = _state.value.replayGain,
        replayGainMode: String = _state.value.replayGainMode,
        replayGainPreampDb: Float = _state.value.replayGainPreampDb,
        replayGainPreventClipping: Boolean = _state.value.replayGainPreventClipping,
        duckOnInterruption: Boolean = _state.value.duckOnInterruption,
        qualityCeiling: String = _state.value.qualityCeiling,
        ecoDataMode: Boolean = _state.value.ecoDataMode
    ) {
        val effectiveRgMode = if (replayGainMode != _state.value.replayGainMode) replayGainMode
            else if (replayGain != _state.value.replayGain) (if (replayGain) "track" else "off")
            else replayGainMode
        val effectiveRg = effectiveRgMode != "off"
        _state.update {
            it.copy(
                crossfadeSec = crossfadeSec.coerceIn(0, 12),
                crossfadeCurve = crossfadeCurve,
                gapless = gapless,
                skipSilence = skipSilence,
                replayGain = effectiveRg,
                replayGainMode = effectiveRgMode,
                replayGainPreampDb = replayGainPreampDb.coerceIn(-18f, 18f),
                replayGainPreventClipping = replayGainPreventClipping,
                duckOnInterruption = duckOnInterruption,
                qualityCeiling = qualityCeiling,
                ecoDataMode = ecoDataMode
            )
        }
        AudioEngineService.setSkipSilence(skipSilence && !_state.value.bitPerfectUsbEnabled)
        _state.value.currentTrack?.let { updateSignalPath(it) }
        scope.launch(Dispatchers.IO) {
            core.setSetting("crossfade_sec", crossfadeSec.toString())
            core.setSetting("crossfade_curve", crossfadeCurve)
            core.setSetting("gapless", gapless.toString())
            core.setSetting("skip_silence", skipSilence.toString())
            core.setSetting("replay_gain", effectiveRg.toString())
            core.setSetting("replay_gain_mode", effectiveRgMode)
            core.setSetting("replay_gain_preamp_db", replayGainPreampDb.toString())
            core.setSetting("replay_gain_prevent_clipping", replayGainPreventClipping.toString())
            core.setSetting("duck_on_interruption", duckOnInterruption.toString())
            core.setSetting("quality_ceiling", qualityCeiling)
            core.setSetting("eco_data_mode", ecoDataMode.toString())
        }
    }

    fun setProfileName(name: String) {
        val clean = name.trim().ifBlank { "Listener" }
        _state.update { it.copy(profileName = clean) }
        scope.launch(Dispatchers.IO) { core.setSetting("profile_name", clean) }
    }

    fun updateProfile(name: String, avatarPath: String?) {
        val clean = name.trim().ifBlank { "Listener" }
        _state.update { it.copy(profileName = clean, profileAvatarPath = avatarPath) }
        scope.launch(Dispatchers.IO) {
            core.setSetting("profile_name", clean)
            core.setSetting("profile_avatar_path", avatarPath.orEmpty())
        }
    }

    suspend fun exportAccountsBundle(): Result<String> = withContext(Dispatchers.IO) {
        core.accountsExportBundle()
    }

    suspend fun importAccountsBundle(bundleJson: String): Result<AccountTransferResult> = withContext(Dispatchers.IO) {
        val res = core.accountsImportBundle(bundleJson)
        if (res.isSuccess) {
            val accountsStatus = core.accountsStatus()
            val onlineSourceConfig = core.sourcesGetConfig()
            val httpAddons = core.httpAddonsList()
            val networkServers = core.networkServersList()
            _state.update {
                it.copy(
                    accountsStatus = accountsStatus,
                    onlineSourceConfig = onlineSourceConfig,
                    httpAddons = httpAddons,
                    networkServers = networkServers,
                    spotifyConnected = accountsStatus.spotifyConnected,
                    spotifyUsername = accountsStatus.spotifyUsername,
                    youtubeMusicConnected = accountsStatus.ytmConnected,
                    youtubeMusicUsername = accountsStatus.ytmUsername,
                    lastFmConnected = accountsStatus.lastfmConnected,
                    lastFmUsername = accountsStatus.lastfmUsername,
                    listenBrainzConnected = accountsStatus.listenbrainzConnected,
                    listenBrainzUsername = accountsStatus.listenbrainzUsername
                )
            }
        }
        res
    }

    suspend fun fetchOnlineArtistPage(
        artist: String,
        knownTitles: List<String> = emptyList(),
        appleArtistId: String? = null,
        refresh: Boolean = false
    ): Result<OnlineArtistPage> = withContext(Dispatchers.IO) {
        core.fetchOnlineArtistPage(artist, knownTitles, appleArtistId, refresh)
    }

    suspend fun fetchOnlineAlbumPage(
        title: String,
        artist: String,
        collectionId: String? = null,
        refresh: Boolean = false
    ): Result<OnlineAlbumPage> = withContext(Dispatchers.IO) {
        core.fetchOnlineAlbumPage(title, artist, collectionId, refresh)
    }

    suspend fun playOnlineCatalogueTrack(
        title: String,
        artist: String,
        album: String,
        artworkUrl: String?,
        durationMs: Long,
        previewUrl: String? = null
    ): Boolean = withContext(Dispatchers.IO) {
        val query = "$artist $title".trim()
        val search = core.onlineSearchAll(query, limit = 8)
        val ordered = search.tracks.sortedByDescending { it.title.equals(title, ignoreCase = true) }
        for (cand in ordered) {
            val resolved = resolveOnlineStreamSync(cand.copy(artworkUrl = cand.artworkUrl ?: artworkUrl), "online:${cand.sourceId}:${cand.id}")
            if (resolved != null) {
                withContext(Dispatchers.Main) {
                    playQueue(listOf(resolved), startIndex = 0, source = cand.sourceName, keepShuffleOrder = true)
                }
                return@withContext true
            }
        }
        val morneyeTrack = resolveTrackFromMorneye(title, artist, durationMs, artworkUrl, allowPrompt = true)
        if (morneyeTrack != null) {
            withContext(Dispatchers.Main) {
                playQueue(listOf(morneyeTrack), startIndex = 0, source = "Mornye", keepShuffleOrder = true)
            }
            return@withContext true
        }
        if (!previewUrl.isNullOrBlank()) {
            val preview = Track(
                id = "preview:${artist.lowercase()}:${title.lowercase()}",
                title = title,
                artist = artist,
                album = album,
                durationMs = if (durationMs > 0) durationMs else 30_000L,
                uri = previewUrl,
                artworkUri = artworkUrl,
                codec = "aac",
                qualityTier = "Preview",
                isRemoteStream = true
            )
            withContext(Dispatchers.Main) { playQueue(listOf(preview), 0, source = "Online Preview") }
            return@withContext true
        }
        false
    }

    fun isAlbumSavedOnline(title: String, artist: String): Boolean {
        return _state.value.savedOnlineAlbums.any {
            it.title.equals(title, ignoreCase = true) && it.artist.equals(artist, ignoreCase = true)
        }
    }

    fun toggleSaveOnlineAlbum(album: OnlineCatalogueAlbum) {
        val current = _state.value.savedOnlineAlbums.toMutableList()
        val idx = current.indexOfFirst {
            it.title.equals(album.title, ignoreCase = true) && it.artist.equals(album.artist, ignoreCase = true)
        }
        if (idx >= 0) current.removeAt(idx) else current.add(0, album)
        _state.update { it.copy(savedOnlineAlbums = current) }
        scope.launch(Dispatchers.IO) {
            val arr = JSONArray()
            current.forEach { a ->
                arr.put(
                    JSONObject()
                        .put("id", a.id)
                        .put("title", a.title)
                        .put("artist", a.artist)
                        .put("artwork_url", a.artworkUrl)
                        .put("release_date", a.releaseDate ?: JSONObject.NULL)
                        .put("year", a.year ?: JSONObject.NULL)
                        .put("track_count", a.trackCount ?: JSONObject.NULL)
                        .put("kind", a.kind)
                        .put("url", a.url)
                )
            }
            core.setSetting("saved_online_albums_json", arr.toString())
        }
    }

    private fun parseSavedOnlineAlbums(raw: String?): List<OnlineCatalogueAlbum> {
        if (raw.isNullOrBlank()) return emptyList()
        return try {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    add(
                        OnlineCatalogueAlbum(
                            id = o.optString("id"),
                            title = o.optString("title"),
                            artist = o.optString("artist"),
                            artworkUrl = o.optString("artwork_url"),
                            releaseDate = if (o.isNull("release_date")) null else o.optString("release_date"),
                            year = if (o.isNull("year")) null else o.optInt("year"),
                            trackCount = if (o.isNull("track_count")) null else o.optInt("track_count"),
                            kind = o.optString("kind", "album"),
                            url = o.optString("url", "")
                        )
                    )
                }
            }
        } catch (_: Throwable) {
            emptyList()
        }
    }

    fun toggleDiscoveryProvider(providerId: String) {
        val current = _state.value.enabledDiscoveryProviders
        val next = if (providerId in current) {
            if (current.size <= 1) current else current - providerId
        } else {
            current + providerId
        }
        _state.update { it.copy(enabledDiscoveryProviders = next) }
        scope.launch(Dispatchers.IO) {
            core.setSetting("enabled_discovery_providers", next.joinToString(","))
        }
    }

    fun toggleDiscoveryShelf(shelfId: String) {
        val next = _state.value.hiddenDiscoveryShelves.let {
            if (shelfId in it) it - shelfId else it + shelfId
        }
        _state.update { it.copy(hiddenDiscoveryShelves = next) }
        scope.launch(Dispatchers.IO) {
            core.setSetting("hidden_discovery_shelves", next.joinToString(","))
        }
    }

    fun moveDiscoveryShelf(fromIndex: Int, toIndex: Int) {
        val current = _state.value.discoveryShelfOrder.toMutableList()
        if (fromIndex !in current.indices || toIndex !in current.indices || fromIndex == toIndex) return
        val item = current.removeAt(fromIndex)
        current.add(toIndex, item)
        _state.update { it.copy(discoveryShelfOrder = current) }
        scope.launch(Dispatchers.IO) {
            core.setSetting("discovery_shelf_order", current.joinToString(","))
        }
    }

    fun toggleFollowArtist(artist: String) {
        val next = _state.value.followedArtists.let {
            if (artist in it) it - artist else it + artist
        }
        _state.update { it.copy(followedArtists = next) }
        scope.launch(Dispatchers.IO) {
            core.setSetting("followed_artists", next.joinToString("||"))
        }
    }

    fun updateFlowConfig(config: FlowConfig) {
        _state.update { it.copy(flowConfig = config) }
    }

    fun saveTracksAsPlaylist(name: String, tracks: List<Track>) {
        if (name.isBlank() || tracks.isEmpty()) return
        scope.launch(Dispatchers.IO) {
            val pl = core.createPlaylist(name.trim(), "Saved from Flow Radio") ?: return@launch
            tracks.forEach { core.addTrackToPlaylist(pl.id, it.id) }
            val pls = core.listPlaylists()
            _state.update { it.copy(playlists = pls) }
        }
    }

    fun startRadioFromTrack(seed: Track) {
        val all = _state.value.tracks
        val related = all.filter {
            it.id != seed.id && (
                it.artist.equals(seed.artist, ignoreCase = true) ||
                    (seed.genre.isNotBlank() && it.genre.equals(seed.genre, ignoreCase = true))
                )
        }
        val pool = (listOf(seed) + related + all.filter { it.id != seed.id }).distinctBy { it.id }.take(40)
        playSmartShuffled(pool, source = "Radio · ${seed.title}")
    }

    fun updateAccountSettings(
        youtubeMusicResolverClient: String = _state.value.youtubeMusicResolverClient,
        youtubeMusicPoTokenSolver: Boolean = _state.value.youtubeMusicPoTokenSolver,
        youtubeMusicMatchVideos: Boolean = _state.value.youtubeMusicMatchVideos
    ) {
        _state.update {
            it.copy(
                youtubeMusicResolverClient = youtubeMusicResolverClient,
                youtubeMusicPoTokenSolver = youtubeMusicPoTokenSolver,
                youtubeMusicMatchVideos = youtubeMusicMatchVideos,
                musicVideosEnabled = youtubeMusicMatchVideos
            )
        }
        scope.launch(Dispatchers.IO) {
            core.setSetting("ytm_resolver_client", youtubeMusicResolverClient)
            core.setSetting("ytm_po_token_solver", youtubeMusicPoTokenSolver.toString())
            core.setSetting("ytm_match_videos", youtubeMusicMatchVideos.toString())
            core.setSetting("music_videos_enabled", youtubeMusicMatchVideos.toString())
        }
    }

    fun refreshAccountsAndSources() {
        scope.launch(Dispatchers.IO) {
            val acc = core.accountsStatus()
            val cfg = core.sourcesGetConfig()
            val addons = core.httpAddonsList()
            val servers = core.networkServersList()
            _state.update {
                it.copy(
                    accountsStatus = acc,
                    onlineSourceConfig = cfg,
                    httpAddons = addons,
                    networkServers = servers,
                    spotifyConnected = acc.spotifyConnected,
                    spotifyUsername = acc.spotifyUsername,
                    youtubeMusicConnected = acc.ytmConnected,
                    youtubeMusicUsername = acc.ytmUsername,
                    lastFmConnected = acc.lastfmConnected,
                    lastFmUsername = acc.lastfmUsername,
                    listenBrainzConnected = acc.listenbrainzConnected,
                    listenBrainzUsername = acc.listenbrainzUsername
                )
            }
        }
    }

    private fun applyAccountsStatus(acc: AccountsStatus) {
        _state.update {
            it.copy(
                accountsStatus = acc,
                spotifyConnected = acc.spotifyConnected,
                spotifyUsername = acc.spotifyUsername,
                youtubeMusicConnected = acc.ytmConnected,
                youtubeMusicUsername = acc.ytmUsername,
                lastFmConnected = acc.lastfmConnected,
                lastFmUsername = acc.lastfmUsername,
                listenBrainzConnected = acc.listenbrainzConnected,
                listenBrainzUsername = acc.listenbrainzUsername
            )
        }
    }

    // --- Real Accounts (ListenBrainz / Last.fm / Spotify / YouTube Music) ---

    fun connectListenBrainz(token: String, onDone: (Result<String>) -> Unit) {
        scope.launch(Dispatchers.IO) {
            val res = core.lbConnect(token)
            val acc = core.accountsStatus()
            withContext(Dispatchers.Main) {
                applyAccountsStatus(acc)
                onDone(res)
            }
        }
    }

    fun disconnectListenBrainz(onDone: () -> Unit = {}) {
        scope.launch(Dispatchers.IO) {
            core.lbDisconnect()
            val acc = core.accountsStatus()
            withContext(Dispatchers.Main) {
                applyAccountsStatus(acc)
                onDone()
            }
        }
    }

    fun saveLastFmKeys(apiKey: String, sharedSecret: String, onDone: (Result<Unit>) -> Unit) {
        scope.launch(Dispatchers.IO) {
            val res = core.lastfmSaveKeys(apiKey, sharedSecret)
            val acc = core.accountsStatus()
            withContext(Dispatchers.Main) {
                applyAccountsStatus(acc)
                onDone(res)
            }
        }
    }

    fun requestLastFmAuth(onDone: (Result<Pair<String, String>>) -> Unit) {
        scope.launch(Dispatchers.IO) {
            val res = core.lastfmRequestToken()
            withContext(Dispatchers.Main) { onDone(res) }
        }
    }

    fun completeLastFmAuth(token: String? = null, onDone: (Result<String>) -> Unit) {
        scope.launch(Dispatchers.IO) {
            val res = core.lastfmExchangeSession(token)
            val acc = core.accountsStatus()
            withContext(Dispatchers.Main) {
                applyAccountsStatus(acc)
                onDone(res)
            }
        }
    }

    fun disconnectLastFm(onDone: () -> Unit = {}) {
        scope.launch(Dispatchers.IO) {
            core.lastfmDisconnect()
            val acc = core.accountsStatus()
            withContext(Dispatchers.Main) {
                applyAccountsStatus(acc)
                onDone()
            }
        }
    }

    fun saveSpotifySession(
        cookie: String,
        username: String?,
        autoUpdatePlaylists: Boolean,
        syncLikes: Boolean,
        onDone: (Result<Unit>) -> Unit
    ) {
        scope.launch(Dispatchers.IO) {
            val res = core.spotifySaveSession(cookie, username, autoUpdatePlaylists, syncLikes)
            val acc = core.accountsStatus()
            withContext(Dispatchers.Main) {
                applyAccountsStatus(acc)
                onDone(res)
            }
            if (res.isSuccess) {
                val minted = ensureSpotifyWebTokens(forceRefresh = true)
                if (minted) {
                    loadDiscoveryFeed("spotify", forceRefresh = true)
                    _state.value.currentTrack?.let { resolveMotionCoverForTrack(it) }
                }
            }
        }
    }

    fun updateSpotifyFlags(autoUpdatePlaylists: Boolean?, syncLikes: Boolean?) {
        scope.launch(Dispatchers.IO) {
            core.spotifyUpdateFlags(autoUpdatePlaylists, syncLikes)
            val acc = core.accountsStatus()
            withContext(Dispatchers.Main) { applyAccountsStatus(acc) }
        }
    }

    fun disconnectSpotify(onDone: () -> Unit = {}) {
        scope.launch(Dispatchers.IO) {
            core.spotifyDisconnect()
            val acc = core.accountsStatus()
            withContext(Dispatchers.Main) {
                applyAccountsStatus(acc)
                onDone()
            }
        }
    }

    fun saveYtmSession(
        cookiesJson: String,
        visitorData: String?,
        clientVersion: String?,
        username: String?,
        onDone: (Result<Unit>) -> Unit
    ) {
        scope.launch(Dispatchers.IO) {
            val res = core.ytmSaveSession(cookiesJson, visitorData, clientVersion, username)
            val acc = core.accountsStatus()
            withContext(Dispatchers.Main) {
                applyAccountsStatus(acc)
                onDone(res)
            }
        }
    }

    fun disconnectYtm(onDone: () -> Unit = {}) {
        scope.launch(Dispatchers.IO) {
            core.ytmDisconnect()
            val acc = core.accountsStatus()
            withContext(Dispatchers.Main) {
                applyAccountsStatus(acc)
                onDone()
            }
        }
    }

    // --- Online Sources, HTTP Add-ons, Network Servers & Radio ---

    fun updateOnlineSourceConfig(
        kouzuEnabled: Boolean? = null,
        monochromeEnabled: Boolean? = null,
        soundcloudEnabled: Boolean? = null,
        ytmCatalogueEnabled: Boolean? = null,
        globalCatalogue: String? = null,
        sourcePriority: List<String>? = null
    ) {
        scope.launch(Dispatchers.IO) {
            val cfg = core.sourcesUpdateConfig(
                kouzuEnabled = kouzuEnabled,
                monochromeEnabled = monochromeEnabled,
                soundcloudEnabled = soundcloudEnabled,
                ytmCatalogueEnabled = ytmCatalogueEnabled,
                globalCatalogue = globalCatalogue,
                sourcePriority = sourcePriority
            ).getOrNull() ?: core.sourcesGetConfig()
            withContext(Dispatchers.Main) {
                _state.update { it.copy(onlineSourceConfig = cfg) }
            }
        }
    }

    fun setKouzuKey(apiKey: String, onDone: (Result<Boolean>) -> Unit) {
        scope.launch(Dispatchers.IO) {
            val res = core.kouzuSetKey(apiKey)
            val cfg = core.sourcesGetConfig()
            withContext(Dispatchers.Main) {
                _state.update { it.copy(onlineSourceConfig = cfg) }
                onDone(res)
            }
        }
    }

    fun checkKouzuUsage(onDone: (Result<String>) -> Unit) {
        scope.launch(Dispatchers.IO) {
            val res = core.kouzuCheckUsage().map { json ->
                val used = json.opt("usageToday") ?: json.opt("used") ?: json.opt("requests_used") ?: json.opt("count")
                val limit = json.opt("dailyLimit") ?: json.opt("streamLimit") ?: json.opt("limit") ?: json.opt("quota") ?: json.opt("max")
                val remaining = json.opt("remainingToday")
                val tier = json.optString("plan").ifBlank { json.optString("tier") }
                buildString {
                    if (tier.isNotBlank()) append("Plan: $tier · ")
                    if (used != null && limit != null) append("Today: $used / $limit")
                    else if (used != null) append("Today: $used")
                    if (remaining != null) append(" ($remaining left)")
                    if (isEmpty()) append("Key valid (${json.toString().take(120)})")
                }
            }
            withContext(Dispatchers.Main) { onDone(res) }
        }
    }

    fun addHttpAddon(url: String, signingKey: String, onDone: (Result<HttpAddon>) -> Unit) {
        scope.launch(Dispatchers.IO) {
            val res = core.httpAddonAdd(url, signingKey)
            val list = core.httpAddonsList()
            withContext(Dispatchers.Main) {
                _state.update { it.copy(httpAddons = list) }
                onDone(res)
            }
        }
    }

    fun toggleHttpAddon(id: String, enabled: Boolean) {
        scope.launch(Dispatchers.IO) {
            core.httpAddonToggle(id, enabled)
            val list = core.httpAddonsList()
            withContext(Dispatchers.Main) { _state.update { it.copy(httpAddons = list) } }
        }
    }

    fun deleteHttpAddon(id: String) {
        scope.launch(Dispatchers.IO) {
            core.httpAddonDelete(id)
            val list = core.httpAddonsList()
            withContext(Dispatchers.Main) { _state.update { it.copy(httpAddons = list) } }
        }
    }

    fun saveNetworkServer(
        id: String? = null,
        label: String,
        protocol: String,
        baseUrl: String,
        username: String,
        password: String,
        onDone: (Result<NetworkServer>) -> Unit
    ) {
        scope.launch(Dispatchers.IO) {
            val res = core.networkServerSave(id, label, protocol, baseUrl, username, password)
            val list = core.networkServersList()
            withContext(Dispatchers.Main) {
                _state.update { it.copy(networkServers = list) }
                onDone(res)
            }
        }
    }

    fun testNetworkServer(id: String, onDone: (Result<Boolean>) -> Unit) {
        scope.launch(Dispatchers.IO) {
            val res = core.networkServerTest(id)
            withContext(Dispatchers.Main) { onDone(res) }
        }
    }

    fun syncNetworkServer(id: String, onDone: (Result<Int>) -> Unit) {
        scope.launch(Dispatchers.IO) {
            val res = core.networkServerSync(id)
            val list = core.networkServersList()
            val allTracks = core.listTracks()
            val q = _state.value.searchQuery.trim()
            val filtered = if (q.isBlank()) allTracks else core.searchTracks(q)
            withContext(Dispatchers.Main) {
                _state.update { it.copy(networkServers = list, tracks = allTracks, filteredTracks = filtered) }
                refreshLibraryDerived()
                onDone(res)
            }
        }
    }

    fun deleteNetworkServer(id: String) {
        scope.launch(Dispatchers.IO) {
            core.networkServerDelete(id)
            val list = core.networkServersList()
            val allTracks = core.listTracks()
            val q = _state.value.searchQuery.trim()
            val filtered = if (q.isBlank()) allTracks else core.searchTracks(q)
            withContext(Dispatchers.Main) {
                _state.update { it.copy(networkServers = list, tracks = allTracks, filteredTracks = filtered) }
                refreshLibraryDerived()
            }
        }
    }

    fun setRadioFilters(countryCode: String = _state.value.radioCountryCode, tag: String = _state.value.radioTag) {
        _state.update { it.copy(radioCountryCode = countryCode, radioTag = tag) }
    }

    fun searchRadio(
        query: String,
        countryCode: String = _state.value.radioCountryCode,
        tag: String = _state.value.radioTag,
        losslessOnly: Boolean = _state.value.radioLosslessOnly,
        append: Boolean = false
    ) {
        val seq = ++radioSearchSeq
        val currentOffset = if (append) _state.value.radioStations.size else 0
        _state.update {
            it.copy(
                radioLoading = true,
                radioCountryCode = countryCode,
                radioTag = tag,
                radioLosslessOnly = losslessOnly
            )
        }
        radioSearchJob?.cancel()
        radioSearchJob = scope.launch(Dispatchers.IO) {
            val pageSize = 60
            val fetched = try {
                core.radioSearch(
                    query = query.trim(),
                    limit = pageSize,
                    countryCode = countryCode,
                    tag = tag,
                    offset = currentOffset,
                    losslessOnly = losslessOnly
                )
            } catch (_: Throwable) {
                emptyList()
            }
            if (seq != radioSearchSeq) return@launch
            withContext(Dispatchers.Main) {
                if (seq != radioSearchSeq) return@withContext
                _state.update { prev ->
                    val merged = if (append) {
                        val seen = prev.radioStations.map { it.id }.toHashSet()
                        prev.radioStations + fetched.filter { seen.add(it.id) }
                    } else {
                        fetched
                    }
                    prev.copy(
                        radioStations = merged,
                        radioHasMore = fetched.size >= 30,
                        radioLoading = false
                    )
                }
            }
        }
    }

    private fun startRadioNowPlayingPoller(track: Track) {
        radioNowPlayingJob?.cancel()
        radioNowPlayingJob = scope.launch(Dispatchers.IO) {
            while (true) {
                val cur = _state.value.currentTrack
                if (cur == null || cur.id != track.id) break
                val np = runCatching { core.radioNowPlaying(track.uri, null) }.getOrNull()
                if (np != null) {
                    withContext(Dispatchers.Main) {
                        applyRadioMetadataUpdate(track.id, np)
                    }
                }
                delay(30_000L)
            }
        }
    }

    private fun applyRadioMetadataUpdate(trackId: String, np: RadioNowPlaying) {
        val st = _state.value
        val cur = st.currentTrack ?: return
        if (cur.id != trackId) return
        val stationName = st.activeRadioStationName ?: cur.album.ifBlank { "Live Radio" }
        val stationIcon = st.activeRadioStationIcon

        // Ignore transient empty polls so we never wipe a resolved song title/cover back to the station logo.
        val incomingTitle = np.title.trim()
        val incomingArtist = np.artist.trim()
        val incomingArt = np.artworkUrl?.takeIf { it.isNotBlank() }
        if (incomingTitle.isEmpty() && incomingArtist.isEmpty() && incomingArt == null) return

        val hasResolvedTrack = !cur.title.equals(stationName, ignoreCase = true) && cur.title.isNotBlank()
        val newTitle = when {
            incomingTitle.isNotEmpty() -> incomingTitle
            hasResolvedTrack -> cur.title
            else -> stationName
        }
        val newArtist = when {
            incomingArtist.isNotEmpty() -> incomingArtist
            incomingTitle.isNotEmpty() -> stationName
            hasResolvedTrack -> cur.artist
            else -> stationName
        }
        // Never wipe or ping-pong a valid artworkUri back to stationIcon when a track poll omits artwork.
        val newArt = when {
            incomingArt != null && incomingArt != cur.artworkUri -> incomingArt
            !cur.artworkUri.isNullOrBlank() -> cur.artworkUri
            else -> stationIcon
        }
        if (cur.title == newTitle && cur.artist == newArtist && cur.artworkUri == newArt) return
        val updated = cur.copy(
            title = newTitle,
            artist = newArtist,
            album = stationName,
            artworkUri = newArt
        )
        _state.update { s ->
            val q = s.queue.map { if (it.id == trackId) updated else it }
            s.copy(currentTrack = updated, queue = q)
        }
        // Keep lockscreen notification in sync when live radio track changes
        val mc = mediaController ?: return
        val curItem = mc.currentMediaItem ?: return
        val newMeta = curItem.mediaMetadata.buildUpon()
            .setTitle(newTitle)
            .setArtist(newArtist)
            .setAlbumTitle(stationName)
            .apply { if (!newArt.isNullOrBlank()) setArtworkUri(Uri.parse(newArt)) }
            .build()
        runCatching {
            mc.replaceMediaItem(mc.currentMediaItemIndex, curItem.buildUpon().setMediaMetadata(newMeta).build())
        }
    }

    fun loadRadioRowMetadata(station: RadioStation) {
        if (station.url.isBlank()) return
        if (_state.value.radioRowMetadata.containsKey(station.id) || !pendingRadioRowLookups.add(station.id)) return
        scope.launch(Dispatchers.IO) {
            try {
                radioRowSemaphore.withPermit {
                    val np = runCatching { core.radioNowPlaying(station.url, null) }.getOrNull()
                    if (np != null && (np.display.isNotBlank() || !np.artworkUrl.isNullOrBlank())) {
                        withContext(Dispatchers.Main) {
                            _state.update { st ->
                                st.copy(radioRowMetadata = st.radioRowMetadata + (station.id to np))
                            }
                        }
                    }
                }
            } finally {
                pendingRadioRowLookups.remove(station.id)
            }
        }
    }

    // --- Real Online Personalized Discovery Feeds ---

    fun loadDiscoveryFeed(providerId: String, forceRefresh: Boolean = false) {
        val normProv = when (providerId) {
            "youtube_music" -> "youtube"
            else -> providerId
        }
        if (!forceRefresh && _state.value.discoveryFeeds[providerId]?.error == null && _state.value.discoveryFeeds.containsKey(providerId)) {
            return
        }
        _state.update { it.copy(discoveryLoadingProvider = providerId) }
        scope.launch(Dispatchers.IO) {
            // Only mint Spotify tokens up-front on explicit pull-to-refresh; cached feeds load instantly from SQLite!
            if (forceRefresh && normProv == "spotify" && _state.value.spotifyConnected) {
                ensureSpotifyWebTokens(forceRefresh = !hasFreshSpotifyWebTokens())
            }
            var feed = runCatching {
                core.discoveryFetch(provider = normProv, forceRefresh = forceRefresh)
            }.getOrElse { err ->
                DiscoveryFeed(normProv, "", emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), err.message ?: "Discovery unavailable")
            }
            // If Spotify tokens were missing/expired/rejected, mint via WebView and retry once immediately!
            if (normProv == "spotify" && _state.value.spotifyConnected &&
                (feed.error?.contains("SPOTIFY_NEEDS_WEB_SESSION") == true || (feed.mixes.isEmpty() && feed.quickPicks.isEmpty()))
            ) {
                if (ensureSpotifyWebTokens(forceRefresh = true)) {
                    feed = runCatching {
                        core.discoveryFetch(provider = normProv, forceRefresh = true)
                    }.getOrDefault(feed)
                } else if (feed.error?.startsWith("SPOTIFY_NEEDS_WEB_SESSION") == true) {
                    feed = feed.copy(error = "Could not refresh Spotify Web Player session — re-paste your sp_dc cookie in Accounts.")
                }
            }
            withContext(Dispatchers.Main) {
                _state.update { st ->
                    st.copy(
                        discoveryFeeds = st.discoveryFeeds + (providerId to feed),
                        discoveryLoadingProvider = if (st.discoveryLoadingProvider == providerId) null else st.discoveryLoadingProvider
                    )
                }
            }
        }
    }

    fun playDiscoveryTrack(track: DiscoveryTrack, sourceLabel: String = "Discovery") {
        playDiscoveryQueue(listOf(track), 0, sourceLabel)
    }

    /**
     * Full Discovery queue playback with 1:1 Flutter 4-song predictive lookahead pre-resolution:
     * - Enqueues the ENTIRE shelf/list (local matches resolved immediately; remote tracks enter as
     *   placeholders `lokal-pending://...` so Next/Previous & Queue sheet work seamlessly).
     * - Resolves `startIndex` immediately and starts playback.
     * - Prefetches the next 4 upcoming pending tracks in play order in the background (staggered
     *   after track +1 which starts immediately) and hot-swaps their MediaItems in place!
     */
    fun playDiscoveryQueue(tracks: List<DiscoveryTrack>, startIndex: Int, sourceLabel: String = "Discovery") {
        if (tracks.isEmpty()) return
        val safeStart = startIndex.coerceIn(0, tracks.lastIndex)
        val localLibrary = _state.value.tracks
        val builtQueue = tracks.mapIndexed { idx, dt ->
            val localMatch = localLibrary.firstOrNull {
                it.title.equals(dt.title, ignoreCase = true) &&
                    (it.artist.equals(dt.artist, ignoreCase = true) ||
                        it.artist.contains(dt.artist, ignoreCase = true) ||
                        dt.artist.contains(it.artist, ignoreCase = true))
            }
            if (localMatch != null) {
                localMatch
            } else {
                val pendingId = "disc:${dt.id.ifBlank { "$idx:${dt.artist}:${dt.title}" }}"
                val cached = resolvedPendingCache[pendingId]?.takeIf {
                    SystemClock.uptimeMillis() - it.first < 20 * 60 * 1000L
                }?.second
                if (cached != null) {
                    cached
                } else {
                    pendingDiscoveryMeta[pendingId] = dt
                    Track(
                        id = pendingId,
                        title = dt.title,
                        artist = dt.artist,
                        album = dt.album.ifBlank { sourceLabel },
                        genre = "",
                        durationMs = dt.durationMs,
                        uri = "lokal-pending://$pendingId",
                        artworkUri = dt.artworkUrl,
                        codec = "stream",
                        sampleRateHz = null,
                        bitDepth = null,
                        bitrateKbps = null,
                        qualityTier = "Online",
                        liked = false,
                        playCount = 0,
                        lastPlayedAt = null,
                        addedAt = System.currentTimeMillis(),
                        isRemoteStream = true
                    )
                }
            }
        }
        unshuffledQueue = builtQueue
        _state.update {
            it.copy(
                queue = builtQueue,
                currentIndex = safeStart,
                currentTrack = builtQueue[safeStart],
                playingFrom = sourceLabel,
                shuffleEnabled = false
            )
        }
        val first = builtQueue[safeStart]
        if (!first.uri.startsWith("lokal-pending://")) {
            playQueue(builtQueue, safeStart, source = sourceLabel, keepShuffleOrder = true)
            scheduleUpcomingPrefetch()
        } else {
            resolveAndPlayPendingAt(safeStart)
        }
    }

    private suspend fun resolveTrackFromMorneye(
        title: String,
        artist: String,
        durationMs: Long,
        artworkUrl: String?,
        fixedId: String? = null,
        allowPrompt: Boolean = true
    ): Track? {
        return try {
            val morneye = (context.applicationContext as? com.lokal.music.nativeapp.LokalNativeApplication)?.morneye
                ?: return null
            val query = "$artist $title".trim()
            if (query.isBlank()) return null
            val hits = morneye.search(query, limit = 6)
            if (hits.isEmpty()) return null
            val best = hits.maxByOrNull { h ->
                var score = 0
                if (h.title.equals(title, ignoreCase = true)) score += 6
                else if (h.title.contains(title, ignoreCase = true) || title.contains(h.title, ignoreCase = true)) score += 3
                if (artist.isNotBlank() && h.artist.contains(artist, ignoreCase = true)) score += 4
                if (durationMs > 0L && (h.durationMs ?: 0L) > 0L) {
                    val diff = kotlin.math.abs((h.durationMs ?: 0L) - durationMs)
                    if (diff <= 5_000L) score += 3 else if (diff <= 15_000L) score += 1
                }
                score
            } ?: return null
            val file = morneye.fetch(best, preferAtmos = _state.value.preferDolbyAtmos, allowPrompt = allowPrompt)
            val atmosVerified = LokalAtmos.isAtmosFile(file.path)
            Track(
                id = fixedId ?: "morneye:${best.addonKey}:${best.id}",
                title = best.title,
                artist = best.artist,
                album = best.album ?: "",
                durationMs = best.durationMs ?: durationMs,
                uri = Uri.fromFile(file).toString(),
                artworkUri = best.artworkUrl ?: artworkUrl,
                codec = file.extension.uppercase().ifBlank { "FLAC" },
                qualityTier = best.quality?.takeIf { it.isNotBlank() } ?: "Lossless",
                isRemoteStream = false,
                hasAtmos = atmosVerified
            )
        } catch (e: Throwable) {
            LokalDiagnostics.warn("Morneye", "Fallback resolve($artist - $title) failed: ${e.message ?: e.javaClass.simpleName}")
            null
        }
    }

    private suspend fun resolveDiscoveryToTrack(pendingId: String, dt: DiscoveryTrack, allowPrompt: Boolean = true): Track? {
        resolvedPendingCache[pendingId]?.takeIf {
            SystemClock.uptimeMillis() - it.first < 20 * 60 * 1000L
        }?.let { return it.second }

        var resolved: Track? = null
        if (!dt.videoId.isNullOrBlank()) {
            val ytCandidate = OnlineTrack(
                id = dt.videoId,
                title = dt.title,
                artist = dt.artist,
                album = dt.album,
                durationMs = dt.durationMs,
                artworkUrl = dt.artworkUrl,
                streamUrl = "https://music.youtube.com/watch?v=${dt.videoId}",
                headers = emptyMap(),
                sourceId = "ytm",
                sourceName = "YouTube Music",
                codec = "aac",
                quality = "HIGH",
                needsStreamResolve = true
            )
            resolved = resolveOnlineStreamSync(ytCandidate, pendingId)
        }
        if (resolved == null) {
            val query = "${dt.artist} ${dt.title}".trim()
            val candidates = runCatching { core.onlineSearchAll(query, limit = 8).tracks }.getOrDefault(emptyList())
            val ordered = candidates.sortedByDescending { it.title.equals(dt.title, ignoreCase = true) }
            for (cand in ordered) {
                resolved = resolveOnlineStreamSync(cand.copy(artworkUrl = cand.artworkUrl ?: dt.artworkUrl), pendingId)
                if (resolved != null) break
            }
        }
        if (resolved == null) {
            resolved = resolveTrackFromMorneye(dt.title, dt.artist, dt.durationMs, dt.artworkUrl, fixedId = pendingId, allowPrompt = allowPrompt)
        }
        val finalTrack = resolved ?: return null
        resolvedPendingCache[pendingId] = SystemClock.uptimeMillis() to finalTrack
        if (resolvedPendingCache.size > 120) {
            resolvedPendingCache.keys.firstOrNull()?.let { resolvedPendingCache.remove(it) }
        }
        return finalTrack
    }

    private suspend fun resolveOnlineStreamSync(track: OnlineTrack, fixedId: String): Track? {
        var finalUrl = track.streamUrl
        var finalHeaders = track.headers
        var finalCodec = track.codec.ifBlank { "audio" }
        var finalQuality = track.quality.ifBlank { "Stream" }
        var finalBitrate: Int? = null
        var finalSampleRate: Int? = null
        var finalBitDepth: Int? = null

        fun parseHdrs(obj: JSONObject?): Map<String, String> {
            if (obj == null) return emptyMap()
            val out = HashMap<String, String>()
            obj.keys().forEach { k -> obj.optString(k).takeIf { it.isNotBlank() }?.let { out[k] = it } }
            return out
        }

        val result = when {
            track.sourceId == "ytm" -> {
                val sess = core.ytmGetSession()
                val cookieHdr = sess.optString("cookie_header").takeIf { it.isNotBlank() }
                val vd = sess.optString("visitor_data").takeIf { it.isNotBlank() }
                val nativeAudio = NativeMusicVideoResolver.resolvePlayableAudio(context, track.id, cookieHdr, vd)
                if (nativeAudio != null) {
                    finalUrl = nativeAudio.audioUrl
                    finalHeaders = nativeAudio.headers
                    finalCodec = nativeAudio.codec
                    finalBitrate = nativeAudio.bitrateKbps
                    finalQuality = "HIGH"
                    null
                } else {
                    val r = core.ytmResolveStream(track.id, preferMp4Only = false)
                    val obj = r.getOrNull()
                    val u = obj?.optString("stream_url").orEmpty()
                    if (obj == null || u.isBlank()) {
                        r.exceptionOrNull()?.message ?: "YTM returned empty stream URL"
                    } else {
                        finalUrl = u
                        finalHeaders = parseHdrs(obj.optJSONObject("headers"))
                        finalCodec = obj.optString("codec").ifBlank { finalCodec }
                        finalBitrate = obj.optInt("bitrate_kbps", 0).takeIf { it > 0 }
                        null
                    }
                }
            }
            track.sourceId == "soundcloud" -> {
                val r = core.soundcloudResolveTrack(track.id, track.streamUrl, allowOggHls = true)
                val obj = r.getOrNull()
                val u = obj?.optString("stream_url").orEmpty()
                if (obj == null || u.isBlank()) {
                    r.exceptionOrNull()?.message ?: "SoundCloud returned empty stream URL"
                } else {
                    finalUrl = u
                    finalHeaders = parseHdrs(obj.optJSONObject("headers"))
                    finalCodec = obj.optString("codec").ifBlank { finalCodec }
                    finalQuality = obj.optString("quality").ifBlank { finalQuality }
                    finalBitrate = obj.optInt("bitrate_kbps", 0).takeIf { it > 0 }
                    null
                }
            }
            track.sourceId == "kouzu" -> {
                val r = core.kouzuResolveStream(track.id, preferSaver = _state.value.ecoDataMode)
                val obj = r.getOrNull()
                val u = obj?.optString("stream_url").orEmpty()
                if (obj == null || u.isBlank()) {
                    r.exceptionOrNull()?.message ?: "Kouzu returned empty stream URL"
                } else {
                    finalUrl = u
                    finalHeaders = parseHdrs(obj.optJSONObject("headers"))
                    finalCodec = obj.optString("codec").ifBlank { finalCodec }
                    finalQuality = obj.optString("quality").ifBlank { finalQuality }
                    finalBitrate = obj.optInt("bitrate_kbps", 0).takeIf { it > 0 }
                    finalSampleRate = obj.optInt("sample_rate_hz", 0).takeIf { it > 0 }
                    finalBitDepth = obj.optInt("bit_depth", 0).takeIf { it > 0 }
                    null
                }
            }
            track.sourceId == "monochrome" -> {
                val r = core.monochromeResolveStream(track.id)
                val obj = r.getOrNull()
                val u = obj?.optString("stream_url").orEmpty()
                if (obj == null || u.isBlank()) {
                    r.exceptionOrNull()?.message ?: "Monochrome returned empty stream URL"
                } else {
                    finalUrl = u
                    finalHeaders = parseHdrs(obj.optJSONObject("headers"))
                    finalCodec = obj.optString("codec").ifBlank { finalCodec }
                    finalQuality = obj.optString("quality").ifBlank { finalQuality }
                    finalSampleRate = obj.optInt("sample_rate_hz", 0).takeIf { it > 0 }
                    finalBitDepth = obj.optInt("bit_depth", 0).takeIf { it > 0 }
                    null
                }
            }
            track.sourceId.startsWith("http:") -> {
                val cacheDir = File(context.cacheDir, "addon_streams").apply { mkdirs() }.absolutePath
                val r = core.httpAddonResolveStream(track.sourceId, track.id, cacheDir)
                val obj = r.getOrNull()
                val u = obj?.optString("stream_url").orEmpty()
                if (obj == null || u.isBlank()) {
                    r.exceptionOrNull()?.message ?: "HTTP add-on returned empty stream URL"
                } else {
                    finalUrl = u
                    finalHeaders = parseHdrs(obj.optJSONObject("headers"))
                    finalCodec = obj.optString("codec").ifBlank { finalCodec }
                    finalQuality = obj.optString("quality").ifBlank { finalQuality }
                    null
                }
            }
            else -> {
                if (finalUrl.isBlank()) "Empty stream URL" else null
            }
        }
        if (result != null) {
            LokalDiagnostics.warn("Stream", "resolve(${track.sourceId}/${track.id}) failed for '${track.title}': $result")
            return null
        }
        LokalDiagnostics.info("Stream", "resolve(${track.sourceId}/${track.id}) ok codec=$finalCodec quality=$finalQuality")
        return Track(
            id = fixedId,
            title = track.title,
            artist = track.artist,
            album = track.album.ifBlank { track.sourceName },
            genre = "",
            durationMs = track.durationMs,
            uri = finalUrl,
            artworkUri = track.artworkUrl,
            codec = finalCodec,
            sampleRateHz = finalSampleRate,
            bitDepth = finalBitDepth,
            bitrateKbps = finalBitrate,
            qualityTier = finalQuality,
            liked = false,
            playCount = 0,
            lastPlayedAt = null,
            addedAt = System.currentTimeMillis(),
            isRemoteStream = true,
            httpHeaders = finalHeaders
        )
    }

    private fun resolveAndPlayPendingAt(index: Int) {
        val q = _state.value.queue
        val pending = q.getOrNull(index) ?: return
        val dt = pendingDiscoveryMeta[pending.id] ?: DiscoveryTrack(
            id = pending.id,
            title = pending.title,
            artist = pending.artist,
            album = pending.album,
            durationMs = pending.durationMs,
            artworkUrl = pending.artworkUri,
            videoId = null,
            sourceProvider = "discovery"
        )
        _state.update { it.copy(currentIndex = index, currentTrack = pending, positionMs = 0L) }
        scope.launch(Dispatchers.IO) {
            val resolved = resolveDiscoveryToTrack(pending.id, dt)
            withContext(Dispatchers.Main) {
                if (resolved == null) {
                    _state.update { it.copy(playbackError = "No playable source found for ${pending.title}") }
                    return@withContext
                }
                val latestQ = _state.value.queue.toMutableList()
                val curIdx = latestQ.indexOfFirst { it.id == pending.id }
                if (curIdx < 0) return@withContext
                latestQ[curIdx] = resolved
                unshuffledQueue = unshuffledQueue.map { if (it.id == pending.id) resolved else it }
                playQueue(latestQ, curIdx, source = _state.value.playingFrom, keepShuffleOrder = true)
                scheduleUpcomingPrefetch()
            }
        }
    }

    /** 1:1 Flutter `QueuePreResolver`: pre-resolves the next 4 upcoming pending online tracks in play order. */
    private fun scheduleUpcomingPrefetch() {
        prefetchJob?.cancel()
        val st = _state.value
        val q = st.queue
        val curIdx = st.currentIndex
        if (q.size <= 1 || curIdx !in q.indices) return
        val repeatAll = st.repeatMode == RepeatMode.ALL
        val upcoming = mutableListOf<Pair<Int, Track>>()
        var step = 1
        while (upcoming.size < 4 && step < q.size) {
            val idx = curIdx + step
            if (idx >= q.size && !repeatAll) break
            val wrapped = idx % q.size
            val candidate = q[wrapped]
            if (candidate.uri.startsWith("lokal-pending://")) {
                upcoming.add(wrapped to candidate)
            }
            step++
        }
        if (upcoming.isEmpty()) return

        prefetchJob = scope.launch(Dispatchers.IO) {
            for ((posInWindow, pair) in upcoming.withIndex()) {
                if (!isActive) break
                if (posInWindow > 0) delay(1800L) // Immediate for +1, staggered 1.8s for +2..+4 (matching Flutter!)
                val (_, pending) = pair
                val dt = pendingDiscoveryMeta[pending.id] ?: continue
                val resolved = resolveDiscoveryToTrack(pending.id, dt, allowPrompt = false) ?: continue
                withContext(Dispatchers.Main) {
                    val liveQ = _state.value.queue.toMutableList()
                    val idxNow = liveQ.indexOfFirst { it.id == pending.id }
                    if (idxNow >= 0 && liveQ[idxNow].uri.startsWith("lokal-pending://")) {
                        liveQ[idxNow] = resolved
                        unshuffledQueue = unshuffledQueue.map { if (it.id == pending.id) resolved else it }
                        _state.update { it.copy(queue = liveQ) }
                        val mc = mediaController
                        if (mc != null && idxNow < mc.mediaItemCount && idxNow != mc.currentMediaItemIndex) {
                            runCatching { mc.replaceMediaItem(idxNow, trackToMediaItem(resolved)) }
                        }
                    }
                }
            }
        }
    }

    // --- Moving Covers & Spotify Canvas ---

    fun setMotionCoversEnabled(enabled: Boolean) {
        _state.update { it.copy(motionCoversEnabled = enabled, activeMotionCover = if (enabled) it.activeMotionCover else null) }
        scope.launch(Dispatchers.IO) { core.setSetting("motion_covers_enabled", enabled.toString()) }
        if (enabled) {
            _state.value.currentTrack?.let { resolveMotionCoverForTrack(it) }
        }
    }

    fun toggleMotionCoverSource(sourceId: String) {
        val cur = _state.value.motionCoverSources
        val next = if (sourceId in cur) cur - sourceId else cur + sourceId
        motionCoverMemoryCache.clear()
        _state.update { it.copy(motionCoverSources = next, activeMotionCover = null) }
        scope.launch(Dispatchers.IO) {
            core.setSetting("motion_cover_sources", next.joinToString(","))
            withContext(Dispatchers.Main) {
                _state.value.currentTrack?.let { resolveMotionCoverForTrack(it) }
            }
        }
    }

    fun setMotionSpotifyFirst(enabled: Boolean) {
        val nextSources = if (enabled) _state.value.motionCoverSources + "spotify" else _state.value.motionCoverSources
        motionCoverMemoryCache.clear()
        _state.update { it.copy(motionSpotifyFirst = enabled, motionCoverSources = nextSources, activeMotionCover = null) }
        scope.launch(Dispatchers.IO) {
            core.setSetting("motion_spotify_first", enabled.toString())
            if (enabled) core.setSetting("motion_cover_sources", nextSources.joinToString(","))
            withContext(Dispatchers.Main) {
                _state.value.currentTrack?.let { resolveMotionCoverForTrack(it) }
            }
        }
    }

    fun resolveMotionCoverForTrack(track: Track) {
        motionCoverJob?.cancel()
        val st = _state.value
        if (!st.motionCoversEnabled || st.ecoDataMode || st.renderingBudget != RenderingBudget.FULL || isMotionDisabledFor(track)) {
            _state.update { it.copy(activeMotionCover = null) }
            return
        }
        val songKey = motionSongKey(track)
        val prefersSpotify = st.motionSpotifyFirst && st.spotifyConnected && "spotify" in st.motionCoverSources
        // Instant RAM hit OR persisted miss (0ms on back/forth swipes!)
        motionCoverMemoryCache[songKey]?.let { entry ->
            val hit = entry.result
            if (hit == null) {
                _state.update { it.copy(activeMotionCover = null) }
                return
            }
            val srcEnabled = hit.source.lowercase() in st.motionCoverSources
            val priorityOk = !prefersSpotify || hit.isSpotifyCanvas || hit.source.equals("spotify", ignoreCase = true)
            if (srcEnabled && priorityOk) {
                _state.update { it.copy(activeMotionCover = hit) }
                return
            }
        }
        val offlineDir = File(context.filesDir, "motion_art_offline").apply { mkdirs() }.absolutePath
        motionCoverJob = scope.launch(Dispatchers.IO) {
            // Always check SQLite persistent cache & local clips FIRST (<1ms) and emit immediately!
            var res = runCatching {
                core.motionCoverResolve(
                    title = track.title,
                    artist = track.artist,
                    album = track.album,
                    offlineDir = offlineDir
                )
            }.getOrNull()
            if (res != null) {
                motionCoverMemoryCache[songKey] = CachedMotionEntry(res)
                withContext(Dispatchers.Main) {
                    if (_state.value.currentTrack?.id == track.id && !isMotionDisabledFor(track)) {
                        _state.update { it.copy(activeMotionCover = res) }
                    }
                }
            }
            val wantsSpotify = st.spotifyConnected && "spotify" in st.motionCoverSources
            val needsSpotifyUpgrade = res == null || (prefersSpotify && !res.isSpotifyCanvas)
            if (needsSpotifyUpgrade && wantsSpotify && !hasFreshSpotifyWebTokens()) {
                val minted = ensureSpotifyWebTokens(forceRefresh = false)
                if (minted) {
                    motionCoverMemoryCache.clear()
                    val upgraded = runCatching {
                        core.motionCoverResolve(
                            title = track.title,
                            artist = track.artist,
                            album = track.album,
                            offlineDir = offlineDir
                        )
                    }.getOrNull()
                    if (upgraded != null) {
                        res = upgraded
                    }
                }
            }
            val shouldCacheInRam = res != null || !wantsSpotify || hasFreshSpotifyWebTokens()
            if (shouldCacheInRam) {
                motionCoverMemoryCache[songKey] = CachedMotionEntry(res)
            }
            withContext(Dispatchers.Main) {
                if (_state.value.currentTrack?.id == track.id && !isMotionDisabledFor(track)) {
                    _state.update { it.copy(activeMotionCover = res) }
                }
            }
        }
    }

    // --- Artist Portraits (You page Week / Month / Year cards) ---

    fun resolveArtistPortrait(artist: String) {
        val key = artist.trim().lowercase()
        if (key.isEmpty()) return
        if (_state.value.artistPortraits.containsKey(key) || !pendingPortraitLookups.add(key)) return
        scope.launch(Dispatchers.IO) {
            val url = runCatching { core.artistPortraitResolve(artist) }.getOrNull()
            withContext(Dispatchers.Main) {
                _state.update { it.copy(artistPortraits = it.artistPortraits + (key to url)) }
            }
            pendingPortraitLookups.remove(key)
        }
    }

    // --- Full Play History & Library Sort ---

    fun loadFullPlayHistory() {
        scope.launch(Dispatchers.IO) {
            val list = core.playHistoryList(500, 0)
            withContext(Dispatchers.Main) {
                _state.update { it.copy(fullPlayHistory = list) }
            }
        }
    }

    fun addCustomMusicFolder(rawPath: String) {
        val cleaned = rawPath.substringAfter(':', rawPath)
            .replace('\\', '/')
            .trim()
            .trim('/')
        if (cleaned.isEmpty()) return
        val current = _state.value.customMusicFolders
        if (current.any { it.equals(cleaned, ignoreCase = true) }) return
        val updated = current + cleaned
        _state.update { it.copy(customMusicFolders = updated) }
        scope.launch(Dispatchers.IO) {
            core.setSetting("custom_music_folders", updated.joinToString("\n"))
        }
        scanDeviceLibrary()
    }

    fun removeCustomMusicFolder(path: String) {
        val updated = _state.value.customMusicFolders.filterNot { it.equals(path, ignoreCase = true) }
        _state.update { it.copy(customMusicFolders = updated) }
        scope.launch(Dispatchers.IO) {
            core.setSetting("custom_music_folders", updated.joinToString("\n"))
        }
        scanDeviceLibrary()
    }

    fun clearCustomMusicFolders() {
        _state.update { it.copy(customMusicFolders = emptyList()) }
        scope.launch(Dispatchers.IO) {
            core.setSetting("custom_music_folders", "")
        }
        scanDeviceLibrary()
    }

    fun setLibrarySortOrder(order: LibrarySortOrder) {
        _state.update { it.copy(librarySortOrder = order) }
        scope.launch(Dispatchers.IO) { core.setSetting("library_sort_order", order.id) }
    }

    fun toggleRadioFavorite(station: RadioStation) {
        scope.launch(Dispatchers.IO) {
            val updated = core.radioFavoriteToggle(station)
            withContext(Dispatchers.Main) {
                _state.update { it.copy(radioFavorites = updated) }
            }
        }
    }

    suspend fun onlineSearchAll(query: String, limit: Int = 15, source: String? = null): OnlineSearchResult =
        withContext(Dispatchers.IO) { core.onlineSearchAll(query, limit, source) }

    fun playOnlineTrack(
        track: OnlineTrack,
        onResolved: ((Track) -> Unit)? = null,
        onError: (String) -> Unit = {},
        playResolved: Boolean = true
    ) {
        onlinePlayJob?.cancel()
        val initialStatus = if (track.sourceId == "kouzu") {
            "Loading “${track.title}” from Kouzu (caching if uncached)…"
        } else {
            "Loading “${track.title}” from ${track.sourceName}…"
        }
        _state.update { it.copy(onlineLoadingStatus = initialStatus) }
        onlinePlayJob = scope.launch(Dispatchers.IO) {
            try {
            var finalUrl = track.streamUrl
            var finalHeaders = track.headers
            var finalCodec = track.codec.ifBlank { "audio" }
            var finalQuality = track.quality.ifBlank { "Stream" }
            var finalBitrate: Int? = null
            var finalSampleRate: Int? = null
            var finalBitDepth: Int? = null

            fun fail(msg: String) {
                LokalDiagnostics.warn("Stream", "playOnlineTrack(${track.sourceId}/${track.id}) FAILED for '${track.title}': $msg")
                scope.launch(Dispatchers.Main) {
                    _state.update { it.copy(playbackError = msg) }
                    onError(msg)
                }
            }

            LokalDiagnostics.info("Stream", "playOnlineTrack(${track.sourceId}/${track.id}) start '${track.artist} - ${track.title}'")

            suspend fun tryFallback(primaryError: String): Boolean {
                LokalDiagnostics.warn("Online", "Primary source ${track.sourceId}/${track.id} failed ($primaryError); trying fallback sources")
                _state.update { it.copy(onlineLoadingStatus = "“${track.title}” unavailable on ${track.sourceName} — trying fallback…") }
                val query = "${track.artist} ${track.title}".trim()
                if (query.isNotBlank()) {
                    val altCandidates = runCatching { core.onlineSearchAll(query, limit = 8).tracks }
                        .getOrDefault(emptyList())
                        .filter { it.sourceId != track.sourceId }
                        .sortedByDescending { it.title.equals(track.title, ignoreCase = true) }
                    for (cand in altCandidates) {
                        val resolved = resolveOnlineStreamSync(
                            cand.copy(artworkUrl = cand.artworkUrl ?: track.artworkUrl),
                            "online:${cand.sourceId}:${cand.id}"
                        )
                        if (resolved != null) {
                            withContext(Dispatchers.Main) {
                                playQueue(listOf(resolved), startIndex = 0, source = cand.sourceName, keepShuffleOrder = true)
                            }
                            return true
                        }
                    }
                    val morneyeTrack = resolveTrackFromMorneye(track.title, track.artist, track.durationMs, track.artworkUrl, allowPrompt = true)
                    if (morneyeTrack != null) {
                        withContext(Dispatchers.Main) {
                            playQueue(listOf(morneyeTrack), startIndex = 0, source = "Mornye", keepShuffleOrder = true)
                        }
                        return true
                    }
                }
                return false
            }

            fun parseHeaders(obj: JSONObject?): Map<String, String> {
                if (obj == null) return emptyMap()
                val out = HashMap<String, String>()
                obj.keys().forEach { k ->
                    val v = obj.optString(k)
                    if (v.isNotBlank()) out[k] = v
                }
                return out
            }

            var primaryErr: String? = null
            when {
                track.sourceId == "ytm" -> {
                    val sess = core.ytmGetSession()
                    val cookieHdr = sess.optString("cookie_header").takeIf { it.isNotBlank() }
                    val vd = sess.optString("visitor_data").takeIf { it.isNotBlank() }
                    val nativeAudio = NativeMusicVideoResolver.resolvePlayableAudio(context, track.id, cookieHdr, vd)
                    if (nativeAudio != null) {
                        finalUrl = nativeAudio.audioUrl
                        finalHeaders = nativeAudio.headers
                        finalCodec = nativeAudio.codec
                        finalBitrate = nativeAudio.bitrateKbps
                        finalQuality = "HIGH"
                    } else {
                        val rustRes = core.ytmResolveStream(track.id, preferMp4Only = false)
                        val obj = rustRes.getOrNull()
                        val u = obj?.optString("stream_url").orEmpty()
                        if (rustRes.isFailure || u.isBlank()) {
                            primaryErr = rustRes.exceptionOrNull()?.message ?: "Could not resolve YouTube audio stream."
                        } else {
                            finalUrl = u
                            finalHeaders = parseHeaders(obj?.optJSONObject("headers"))
                            finalCodec = obj?.optString("codec")?.ifBlank { finalCodec } ?: finalCodec
                            finalBitrate = obj?.optInt("bitrate_kbps", 0)?.takeIf { it > 0 }
                        }
                    }
                }

                track.sourceId == "soundcloud" -> {
                    val res = core.soundcloudResolveTrack(track.id, track.streamUrl, allowOggHls = true)
                    val obj = res.getOrNull()
                    val u = obj?.optString("stream_url").orEmpty()
                    if (res.isFailure || u.isBlank()) {
                        primaryErr = res.exceptionOrNull()?.message ?: "Could not resolve SoundCloud stream."
                    } else {
                        finalUrl = u
                        finalHeaders = parseHeaders(obj?.optJSONObject("headers"))
                        finalCodec = obj?.optString("codec")?.ifBlank { finalCodec } ?: finalCodec
                        finalQuality = obj?.optString("quality")?.ifBlank { finalQuality } ?: finalQuality
                        finalBitrate = obj?.optInt("bitrate_kbps", 0)?.takeIf { it > 0 }
                    }
                }

                track.sourceId == "kouzu" -> {
                    val res = core.kouzuResolveStream(track.id, preferSaver = _state.value.ecoDataMode)
                    val obj = res.getOrNull()
                    val u = obj?.optString("stream_url").orEmpty()
                    if (res.isFailure || u.isBlank()) {
                        primaryErr = res.exceptionOrNull()?.message ?: "Could not resolve Kouzu stream."
                    } else {
                        finalUrl = u
                        finalHeaders = parseHeaders(obj?.optJSONObject("headers"))
                        finalCodec = obj?.optString("codec")?.ifBlank { finalCodec } ?: finalCodec
                        finalQuality = obj?.optString("quality")?.ifBlank { finalQuality } ?: finalQuality
                        finalBitrate = obj?.optInt("bitrate_kbps", 0)?.takeIf { it > 0 }
                        finalSampleRate = obj?.optInt("sample_rate_hz", 0)?.takeIf { it > 0 }
                        finalBitDepth = obj?.optInt("bit_depth", 0)?.takeIf { it > 0 }
                    }
                }

                track.sourceId == "monochrome" -> {
                    val res = core.monochromeResolveStream(track.id)
                    val obj = res.getOrNull()
                    val u = obj?.optString("stream_url").orEmpty()
                    if (res.isFailure || u.isBlank()) {
                        primaryErr = res.exceptionOrNull()?.message ?: "Monochrome stream unavailable."
                    } else {
                        finalUrl = u
                        finalHeaders = parseHeaders(obj?.optJSONObject("headers"))
                        finalCodec = obj?.optString("codec")?.ifBlank { finalCodec } ?: finalCodec
                        finalQuality = obj?.optString("quality")?.ifBlank { finalQuality } ?: finalQuality
                        finalSampleRate = obj?.optInt("sample_rate_hz", 0)?.takeIf { it > 0 }
                        finalBitDepth = obj?.optInt("bit_depth", 0)?.takeIf { it > 0 }
                    }
                }

                track.sourceId.startsWith("http:") -> {
                    val cacheDir = File(context.cacheDir, "addon_streams").apply { mkdirs() }.absolutePath
                    val res = core.httpAddonResolveStream(track.sourceId, track.id, cacheDir)
                    val obj = res.getOrNull()
                    val u = obj?.optString("stream_url").orEmpty()
                    if (res.isFailure || u.isBlank()) {
                        primaryErr = res.exceptionOrNull()?.message ?: "Could not resolve HTTP add-on stream."
                    } else {
                        finalUrl = u
                        finalHeaders = parseHeaders(obj?.optJSONObject("headers"))
                        finalCodec = obj?.optString("codec")?.ifBlank { finalCodec } ?: finalCodec
                        finalQuality = obj?.optString("quality")?.ifBlank { finalQuality } ?: finalQuality
                    }
                }

                track.needsStreamResolve -> {
                    val resolved = core.soundcloudResolveStream(track.streamUrl)
                    val u = resolved.getOrNull().orEmpty()
                    if (resolved.isFailure || u.isBlank()) {
                        primaryErr = resolved.exceptionOrNull()?.message ?: "Could not resolve stream URL."
                    } else {
                        finalUrl = u
                    }
                }
            }

            if (primaryErr != null) {
                if (!tryFallback(primaryErr)) {
                    fail(primaryErr)
                }
                return@launch
            }

            if (finalUrl.isBlank()) {
                fail("No playable stream URL for this track.")
                return@launch
            }
            val playable = Track(
                id = "online:${track.sourceId}:${track.id}",
                title = track.title,
                artist = track.artist,
                album = track.album,
                durationMs = track.durationMs,
                uri = finalUrl,
                artworkUri = track.artworkUrl,
                codec = finalCodec,
                sampleRateHz = finalSampleRate,
                bitDepth = finalBitDepth,
                bitrateKbps = finalBitrate,
                qualityTier = finalQuality,
                isRemoteStream = !finalUrl.startsWith("file://"),
                httpHeaders = finalHeaders
            )
            onResolved?.invoke(playable)
            if (playResolved) {
                withContext(Dispatchers.Main) {
                    playQueue(listOf(playable), startIndex = 0, source = track.sourceName, keepShuffleOrder = true)
                }
            }
            } finally {
                _state.update { cur ->
                    if (cur.onlineLoadingStatus == null) cur
                    else cur.copy(onlineLoadingStatus = null)
                }
            }
        }
    }

            fun downloadTrackToMusic(
                track: Track,
                onResult: (Result<String>) -> Unit
            ) {
                scope.launch(Dispatchers.IO) {
                    try {
                        val source = URL(track.uri)
                        val connection = source.openConnection()
                        track.httpHeaders.forEach { (key, value) -> connection.setRequestProperty(key, value) }
                        connection.connectTimeout = 30_000
                        connection.readTimeout = 30_000
                        val mimeType = connection.contentType?.takeIf { it.isNotBlank() } ?: when {
                            track.codec.contains("flac", ignoreCase = true) -> "audio/flac"
                            track.codec.contains("mp3", ignoreCase = true) -> "audio/mpeg"
                            track.codec.contains("ogg", ignoreCase = true) -> "audio/ogg"
                            track.codec.contains("m4a", ignoreCase = true) -> "audio/mp4"
                            else -> "audio/*"
                        }
                        val extension = when {
                            mimeType.contains("flac") -> "flac"
                            mimeType.contains("mpeg") -> "mp3"
                            mimeType.contains("ogg") -> "ogg"
                            mimeType.contains("mp4") -> "m4a"
                            else -> track.codec.takeIf { it.matches(Regex("[a-z0-9]+", RegexOption.IGNORE_CASE)) } ?: "audio"
                        }
                        val safeTitle = track.title.replace(Regex("[\\\\/:*?\"<>|]"), "_").ifBlank { "Track" }
                        val safeArtist = track.artist.replace(Regex("[\\\\/:*?\"<>|]"), "_").ifBlank { "Unknown Artist" }
                        val displayName = "$safeArtist - $safeTitle.$extension"
                        val values = ContentValues().apply {
                            put(MediaStore.Audio.Media.DISPLAY_NAME, displayName)
                            put(MediaStore.Audio.Media.MIME_TYPE, mimeType)
                            put(MediaStore.Audio.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MUSIC}/Lokal")
                            put(MediaStore.Audio.Media.TITLE, track.title)
                            put(MediaStore.Audio.Media.ARTIST, track.artist)
                            put(MediaStore.Audio.Media.ALBUM, track.album)
                            put(MediaStore.Audio.Media.IS_PENDING, 1)
                        }
                        val resolver = context.contentResolver
                        val uri = resolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values)
                            ?: throw IOException("Could not create Music-library file")
                        try {
                            resolver.openOutputStream(uri)?.use { output ->
                                connection.getInputStream().use { input ->
                                    input.copyTo(output)
                                }
                            } ?: throw IOException("Could not open Music-library file")
                            values.clear()
                            values.put(MediaStore.Audio.Media.IS_PENDING, 0)
                            resolver.update(uri, values, null, null)
                            withContext(Dispatchers.Main) {
                                onResult(Result.success("${Environment.DIRECTORY_MUSIC}/Lokal/$displayName"))
                            }
                        } catch (e: Throwable) {
                            resolver.delete(uri, null, null)
                            throw e
                        }
                    } catch (e: Throwable) {
                        withContext(Dispatchers.Main) {
                            onResult(Result.failure(e))
                        }
                    }
                }

            }

                fun importDownloadedFileToMusic(
                    sourceFile: File,
                    track: Track,
                    onResult: (Result<String>) -> Unit
                ) {
                    scope.launch(Dispatchers.IO) {
                        try {
                            val mimeType = when {
                                sourceFile.extension.equals("flac", ignoreCase = true) -> "audio/flac"
                                sourceFile.extension.equals("mp3", ignoreCase = true) -> "audio/mpeg"
                                sourceFile.extension.equals("ogg", ignoreCase = true) -> "audio/ogg"
                                sourceFile.extension.equals("m4a", ignoreCase = true) -> "audio/mp4"
                                else -> "audio/*"
                            }
                            val safeTitle = track.title.replace(Regex("[\\\\/:*?\"<>|]"), "_").ifBlank { "Track" }
                            val safeArtist = track.artist.replace(Regex("[\\\\/:*?\"<>|]"), "_").ifBlank { "Unknown Artist" }
                            val displayName = "$safeArtist - $safeTitle.${sourceFile.extension.ifBlank { "audio" }}"
                            val values = ContentValues().apply {
                                put(MediaStore.Audio.Media.DISPLAY_NAME, displayName)
                                put(MediaStore.Audio.Media.MIME_TYPE, mimeType)
                                put(MediaStore.Audio.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MUSIC}/Lokal")
                                put(MediaStore.Audio.Media.TITLE, track.title)
                                put(MediaStore.Audio.Media.ARTIST, track.artist)
                                put(MediaStore.Audio.Media.ALBUM, track.album)
                                put(MediaStore.Audio.Media.IS_PENDING, 1)
                            }
                            val resolver = context.contentResolver
                            val uri = resolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values)
                                ?: throw IOException("Could not create Music-library file")
                            try {
                                resolver.openOutputStream(uri)?.use { output ->
                                    sourceFile.inputStream().use { input -> input.copyTo(output) }
                                } ?: throw IOException("Could not open Music-library file")
                                values.clear()
                                values.put(MediaStore.Audio.Media.IS_PENDING, 0)
                                resolver.update(uri, values, null, null)
                                withContext(Dispatchers.Main) {
                                    onResult(Result.success("${Environment.DIRECTORY_MUSIC}/Lokal/$displayName"))
                                }
                            } catch (e: Throwable) {
                                resolver.delete(uri, null, null)
                                throw e
                            }
                        } catch (e: Throwable) {
                            withContext(Dispatchers.Main) {
                                onResult(Result.failure(e))
                            }
                        }
                    }
                }

    fun playRadioStation(station: RadioStation) {
        _state.update {
            it.copy(
                activeRadioStationName = station.name,
                activeRadioStationIcon = station.favicon
            )
        }
        val playable = Track(
            id = "radio:${station.id}",
            title = station.name,
            artist = station.tags.ifBlank { "Live Radio" },
            album = station.name,
            durationMs = 0L,
            uri = station.url,
            artworkUri = station.favicon,
            codec = station.codec.ifBlank { "mp3" },
            bitrateKbps = station.bitrateKbps.takeIf { it > 0 },
            qualityTier = if (station.bitrateKbps > 0) "${station.bitrateKbps} kbps" else "Live",
            isRemoteStream = true
        )
        playQueue(listOf(playable), startIndex = 0, source = "Internet Radio", keepShuffleOrder = true)
    }

    /** Home shelves can be hidden individually; keeps the Home screen from ever being fully empty of shelves via the UI guard. */
    fun setShelfVisible(shelfId: String, visible: Boolean) {
        val next = _state.value.hiddenShelves.let { if (visible) it - shelfId else it + shelfId }
        _state.update { it.copy(hiddenShelves = next) }
        scope.launch(Dispatchers.IO) {
            core.setSetting("hidden_shelves", next.joinToString(","))
        }
    }

    // --- Lokal Link v2 (Morneye-Style LAN Discovery, Remote Control & Seamless Handoff) ---

    fun setRemotePin(pin: String) {
        _state.update { it.copy(remotePin = pin) }
    }

    fun startLinkDiscovery() {
        scope.launch(Dispatchers.IO) {
            val started = core.startLinkDiscovery().getOrDefault(false)
            _state.update {
                it.copy(
                    linkDiscoveryRunning = started,
                    linkStatusMessage = if (started) "Listening for Lokal Desktop on UDP 47832" else "UDP discovery unavailable on this network"
                )
            }
        }
        discoveryPollJob?.cancel()
        discoveryPollJob = scope.launch {
            while (isActive) {
                val devs = withContext(Dispatchers.IO) { core.discoveredDevices() }
                _state.update { it.copy(discoveredDevices = devs) }
                delay(1500L)
            }
        }
    }

    fun stopLinkDiscovery() {
        discoveryPollJob?.cancel()
        scope.launch(Dispatchers.IO) { core.stopLinkDiscovery() }
        _state.update { it.copy(linkDiscoveryRunning = false) }
    }

    fun connectDesktop(hostOrUrl: String, pin: String? = _state.value.remotePin) {
        val clean = hostOrUrl.trim()
        if (clean.isEmpty()) return
        val normalized = when {
            clean.startsWith("http://") || clean.startsWith("https://") -> clean.trimEnd('/')
            clean.contains(":") -> "http://$clean"
            else -> "http://$clean:47831"
        }
        val effectivePin = pin?.trim().orEmpty()
        _state.update { it.copy(remotePin = effectivePin, linkStatusMessage = "Connecting to $normalized…") }

        scope.launch(Dispatchers.IO) {
            val infoRes = core.linkInfo(normalized, effectivePin.ifBlank { null })
            if (infoRes.isFailure) {
                _state.update {
                    it.copy(linkStatusMessage = "Connection failed: ${infoRes.exceptionOrNull()?.message}")
                }
                return@launch
            }
            val info = infoRes.getOrNull() ?: JSONObject()
            val name = info.optString("name", info.optString("host", normalized))
            val phoneName = "${Build.MANUFACTURER} ${Build.MODEL}".trim()
            core.linkRegisterDevice(normalized, effectivePin.ifBlank { null }, deviceId, phoneName)

            _state.update {
                it.copy(
                    remoteState = it.remoteState.copy(
                        connected = true,
                        deviceName = name,
                        baseUrl = normalized
                    ),
                    linkStatusMessage = "Connected to $name"
                )
            }
            withContext(Dispatchers.Main) { startRemotePolling(normalized, effectivePin) }
        }
    }

    fun disconnectDesktop() {
        remotePollJob?.cancel()
        _state.update {
            it.copy(
                remoteState = DesktopRemoteState(),
                remoteQueue = emptyList(),
                remoteLibraryResults = emptyList(),
                linkStatusMessage = "Disconnected from Desktop"
            )
        }
    }

    private fun startRemotePolling(baseUrl: String, pin: String) {
        remotePollJob?.cancel()
        remotePollJob = scope.launch {
            while (isActive) {
                val p = pin.ifBlank { null }
                val stateJson = withContext(Dispatchers.IO) { core.linkState(baseUrl, p).getOrNull() }
                val queueJson = withContext(Dispatchers.IO) { core.linkQueue(baseUrl, p).getOrNull() }

                if (stateJson != null) {
                    val trackObj = stateJson.optJSONObject("track") ?: stateJson.optJSONObject("current_track")
                    val rawArt = trackObj?.optString("artwork_url")
                        ?.takeIf { it.isNotBlank() }
                        ?: stateJson.optString("artwork_url").takeIf { it.isNotBlank() }
                    val resolvedArt = resolveRemoteUrl(baseUrl, rawArt, p)
                    _state.update { st ->
                        st.copy(
                            remoteState = st.remoteState.copy(
                                connected = true,
                                playing = stateJson.optBoolean("playing", stateJson.optBoolean("is_playing", false)),
                                trackId = trackObj?.optString("id") ?: stateJson.optString("track_id").takeIf { it.isNotBlank() },
                                title = trackObj?.optString("title") ?: stateJson.optString("title", ""),
                                artist = trackObj?.optString("artist") ?: stateJson.optString("artist", ""),
                                album = trackObj?.optString("album") ?: stateJson.optString("album", ""),
                                artworkUrl = resolvedArt,
                                positionMs = stateJson.optLong("position_ms", 0L),
                                durationMs = stateJson.optLong("duration_ms", trackObj?.optLong("duration_ms", 0L) ?: 0L),
                                volume = stateJson.optDouble("volume", 1.0).toFloat(),
                                shuffle = stateJson.optBoolean("shuffle", false),
                                repeatMode = stateJson.optString("repeat", "off"),
                                liked = stateJson.optBoolean("liked", false),
                                speed = stateJson.optDouble("speed", 1.0).toFloat(),
                                eqEnabled = stateJson.optBoolean("eq_enabled", false),
                                syncedAtElapsedMs = SystemClock.elapsedRealtime()
                            )
                        )
                    }
                }

                if (queueJson != null) {
                    val arr = queueJson.optJSONArray("queue") ?: queueJson.optJSONArray("items") ?: JSONArray()
                    val currentIdx = queueJson.optInt("current_index", -1)
                    val items = buildList {
                        for (i in 0 until arr.length()) {
                            val item = arr.optJSONObject(i) ?: continue
                            val itemId = item.optString("id").ifBlank { item.optString("track_id", "$i") }
                            val durMs = if (item.has("duration_ms") && !item.isNull("duration_ms")) {
                                item.optLong("duration_ms", 0L)
                            } else {
                                (item.optDouble("duration_secs", 0.0) * 1000.0).toLong()
                            }
                            add(
                                DesktopQueueItem(
                                    id = itemId,
                                    title = item.optString("title", "Unknown"),
                                    artist = item.optString("artist", ""),
                                    album = item.optString("album", ""),
                                    durationMs = durMs.coerceAtLeast(0L),
                                    artworkUrl = resolveRemoteUrl(baseUrl, item.optString("artwork_url").takeIf { it.isNotBlank() }, p),
                                    isCurrent = i == currentIdx || item.optBoolean("is_current", false)
                                )
                            )
                        }
                    }
                    _state.update { it.copy(remoteQueue = items) }
                }

                delay(1000L)
            }
        }
    }

    fun sendDesktopCommand(command: String, args: JSONObject? = null) {
        val remote = _state.value.remoteState
        if (!remote.connected || remote.baseUrl.isBlank()) return
        val pin = _state.value.remotePin.ifBlank { null }
        scope.launch(Dispatchers.IO) {
            core.linkCommand(remote.baseUrl, pin, command, args)
        }
    }

    fun searchDesktopLibrary(query: String) {
        val remote = _state.value.remoteState
        if (!remote.connected || remote.baseUrl.isBlank()) return
        val pin = _state.value.remotePin.ifBlank { null }
        scope.launch(Dispatchers.IO) {
            val res = core.linkLibrarySearch(remote.baseUrl, pin, query).getOrNull() ?: return@launch
            val arr = res.optJSONArray("tracks") ?: res.optJSONArray("items") ?: JSONArray()
            val items = buildList {
                for (i in 0 until arr.length()) {
                    val t = arr.optJSONObject(i) ?: continue
                    val itemId = t.optString("id").ifBlank { t.optString("track_id", "$i") }
                    val durMs = if (t.has("duration_ms") && !t.isNull("duration_ms")) {
                        t.optLong("duration_ms", 0L)
                    } else {
                        (t.optDouble("duration_secs", 0.0) * 1000.0).toLong()
                    }
                    add(
                        DesktopQueueItem(
                            id = itemId,
                            title = t.optString("title", "Unknown"),
                            artist = t.optString("artist", ""),
                            album = t.optString("album", ""),
                            durationMs = durMs.coerceAtLeast(0L),
                            artworkUrl = resolveRemoteUrl(remote.baseUrl, t.optString("artwork_url").takeIf { it.isNotBlank() }, pin)
                        )
                    )
                }
            }
            _state.update { it.copy(remoteLibraryResults = items) }
        }
    }

    /** Morneye-style 1-Tap Handoff: Pull Desktop playback & queue onto this phone at exact millisecond. */
    fun handoffPullToPhone() {
        val remote = _state.value.remoteState
        if (!remote.connected || remote.baseUrl.isBlank()) return
        val pin = _state.value.remotePin.ifBlank { null }
        _state.update { it.copy(isHandoffBusy = true, linkStatusMessage = "Pulling playback to this phone…") }
        scope.launch(Dispatchers.IO) {
            val res = core.linkHandoffPull(remote.baseUrl, pin)
            withContext(Dispatchers.Main) {
                res.onSuccess { pulled ->
                    val tracks = buildList {
                        pulled.track?.let { add(it) }
                        for (qItem in pulled.queue) {
                            if (pulled.track == null || qItem.id != pulled.track.id) add(qItem)
                        }
                    }
                    if (tracks.isNotEmpty()) {
                        playQueue(
                            tracks = tracks,
                            startIndex = 0,
                            startPositionMs = pulled.positionMs,
                            autoPlay = true,
                            source = "Remote Desktop",
                            keepShuffleOrder = true
                        )
                        _state.update {
                            it.copy(
                                isHandoffBusy = false,
                                linkStatusMessage = "Playing on this phone from ${formatTimeMs(pulled.positionMs)}"
                            )
                        }
                    } else {
                        _state.update {
                            it.copy(
                                isHandoffBusy = false,
                                linkStatusMessage = "Desktop had no active streamable track"
                            )
                        }
                    }
                }.onFailure { err ->
                    _state.update {
                        it.copy(
                            isHandoffBusy = false,
                            linkStatusMessage = "Handoff pull failed: ${err.message}"
                        )
                    }
                }
            }
        }
    }

    /** Morneye-style 1-Tap Handoff: Send active phone track cleanly back to Desktop. */
    fun handoffPushToDesktop() {
        val remote = _state.value.remoteState
        val track = _state.value.currentTrack ?: return
        if (!remote.connected || remote.baseUrl.isBlank()) return
        val pin = _state.value.remotePin.ifBlank { null }
        val pos = _clockState.value.positionMs
        _state.update { it.copy(isHandoffBusy = true, linkStatusMessage = "Sending playback to ${remote.deviceName}…") }
        scope.launch(Dispatchers.IO) {
            val res = core.linkHandoffPush(remote.baseUrl, pin, track, pos, play = true)
            withContext(Dispatchers.Main) {
                res.onSuccess {
                    mediaController?.pause()
                    _state.update {
                        it.copy(
                            isHandoffBusy = false,
                            linkStatusMessage = "Sent '${track.title}' to ${remote.deviceName}"
                        )
                    }
                }.onFailure { err ->
                    _state.update {
                        it.copy(
                            isHandoffBusy = false,
                            linkStatusMessage = "Handoff push failed: ${err.message}"
                        )
                    }
                }
            }
        }
    }

    private fun trackToMediaItem(track: Track): MediaItem {
        if (track.httpHeaders.isNotEmpty()) {
            StreamHeaderStore.register(track.uri, track.httpHeaders)
        }
        val metadata = MediaMetadata.Builder()
            .setTitle(track.title)
            .setArtist(track.artist)
            .setAlbumTitle(track.album)
            .apply {
                track.artworkUri?.takeIf { it.isNotBlank() }?.let { rawArt ->
                    val artUri = when {
                        rawArt.contains("/audio/media/") -> {
                            val cached = com.lokal.music.nativeapp.core.LocalAudioArtFetcher.cachedThumbFile(context, rawArt)
                            if (cached != null) Uri.fromFile(cached) else null
                        }
                        rawArt.startsWith("/") -> Uri.fromFile(File(rawArt))
                        else -> Uri.parse(rawArt)
                    }
                    if (artUri != null) setArtworkUri(artUri)
                }
            }
            .build()
        val uriLower = track.uri.lowercase()
        val mimeHint = when {
            uriLower.contains(".m3u8") -> MimeTypes.APPLICATION_M3U8
            uriLower.contains(".mpd") -> MimeTypes.APPLICATION_MPD
            else -> null
        }
        val mediaUri = if (track.uri.startsWith("/")) {
            Uri.fromFile(File(track.uri))
        } else {
            Uri.parse(track.uri)
        }
        return MediaItem.Builder()
            .setMediaId(track.id)
            .setUri(mediaUri)
            .apply { if (mimeHint != null) setMimeType(mimeHint) }
            .setMediaMetadata(metadata)
            .build()
    }

    private fun resolveRemoteUrl(baseUrl: String, path: String?, pin: String?): String? {
        if (path.isNullOrBlank()) return null
        val full = if (path.startsWith("http://") || path.startsWith("https://")) {
            path
        } else {
            "${baseUrl.trimEnd('/')}/${path.trimStart('/')}"
        }
        return if (!pin.isNullOrBlank() && !full.contains("pin=")) {
            val sep = if (full.contains("?")) "&" else "?"
            "$full${sep}pin=$pin"
        } else {
            full
        }
    }

    fun release() {
        try {
            audioManager?.unregisterAudioDeviceCallback(audioDeviceCallback)
        } catch (_: Throwable) {
        }
        volumeObserver?.let {
            try { context.contentResolver.unregisterContentObserver(it) } catch (_: Throwable) {}
        }
        volumeReceiver?.let {
            try { context.unregisterReceiver(it) } catch (_: Throwable) {}
        }
        dlnaPollJob?.cancel()
        castManager.release()
        remotePollJob?.cancel()
        discoveryPollJob?.cancel()
        sleepTimerJob?.cancel()
        usbBitPerfect.release()
        equalizer?.release()
        mediaController?.release()
        scope.cancel()
    }

    private companion object {
        const val SCAN_NOTIF_CHANNEL_ID = "lokal_batch_scans"
        const val NOTIF_ID_SCAN_LYRICS = 4101
        const val NOTIF_ID_SCAN_MOTION = 4102
        const val NOTIF_ID_SCAN_VIDEOS = 4103
    }
}

fun formatTimeMs(ms: Long): String {
    val totalSec = (ms.coerceAtLeast(0L) / 1000L)
    val mins = totalSec / 60
    val secs = totalSec % 60
    return "%d:%02d".format(mins, secs)
}
