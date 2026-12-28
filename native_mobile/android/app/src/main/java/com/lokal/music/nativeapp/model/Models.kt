package com.lokal.music.nativeapp.model

import kotlin.math.abs

data class Track(
    val id: String,
    val title: String,
    val artist: String,
    val album: String,
    val genre: String = "",
    val year: Int = 0,
    val folderPath: String = "Music",
    val durationMs: Long = 0L,
    val uri: String,
    val artworkUri: String? = null,
    val codec: String = "audio",
    val sampleRateHz: Int? = null,
    val bitDepth: Int? = null,
    val bitrateKbps: Int? = null,
    val qualityTier: String = "Standard",
    val liked: Boolean = false,
    val playCount: Long = 0L,
    val lastPlayedAt: Long? = null,
    val addedAt: Long = 0L,
    val isRemoteStream: Boolean = false,
    val hasMusicVideo: Boolean = false,
    val hasAtmos: Boolean = false,
    val httpHeaders: Map<String, String> = emptyMap()
)

data class AccountsStatus(
    val listenbrainzConnected: Boolean = false,
    val listenbrainzUsername: String = "",
    val lastfmHasApiKeys: Boolean = false,
    val lastfmConnected: Boolean = false,
    val lastfmUsername: String = "",
    val spotifyConnected: Boolean = false,
    val spotifyUsername: String = "",
    val spotifyAutoUpdatePlaylists: Boolean = false,
    val spotifySyncLikes: Boolean = false,
    val ytmConnected: Boolean = false,
    val ytmUsername: String = ""
)

data class OnlineSourceConfig(
    val kouzuEnabled: Boolean = false,
    val kouzuHasKey: Boolean = false,
    val monochromeEnabled: Boolean = false,
    val soundcloudEnabled: Boolean = true,
    val ytmCatalogueEnabled: Boolean = true,
    val globalCatalogue: String = "ytm",
    val sourcePriority: List<String> = listOf("kouzu", "monochrome", "soundcloud", "ytm")
)

data class OnlineTrack(
    val id: String,
    val title: String,
    val artist: String,
    val album: String,
    val durationMs: Long,
    val artworkUrl: String?,
    val streamUrl: String,
    val headers: Map<String, String>,
    val sourceId: String,
    val sourceName: String,
    val codec: String,
    val quality: String,
    val needsStreamResolve: Boolean = false
)

data class OnlineSearchResult(
    val tracks: List<OnlineTrack>,
    val errors: Map<String, String>
)

data class HttpAddon(
    val id: String,
    val label: String,
    val endpoint: String,
    val manifestUrl: String?,
    val signingKey: String,
    val enabled: Boolean,
    val createdAt: Long
)

data class NetworkServer(
    val id: String,
    val label: String,
    val protocol: String,
    val baseUrl: String,
    val username: String,
    val hasCredentials: Boolean,
    val lastSyncedAt: Long?,
    val trackCount: Long,
    val createdAt: Long
)

data class RadioStation(
    val id: String,
    val name: String,
    val url: String,
    val codec: String,
    val bitrateKbps: Int,
    val country: String,
    val tags: String,
    val favicon: String?,
    val countryCode: String = "",
    val isLossless: Boolean = false
)

data class CastDevice(
    val id: String,
    val name: String,
    val backend: String, // "chromecast" | "dlna"
    val isSonos: Boolean = false,
    val locationUrl: String? = null,
    val controlUrl: String? = null,
    val renderingControlUrl: String? = null,
    val topologyControlUrl: String? = null,
    val groupRenderingControlUrl: String? = null
)

data class LocalOutputRoute(
    val id: String,
    val name: String,
    val type: String,
    val selected: Boolean
)

data class CoverFlowAlbum(
    val key: String,
    val album: String,
    val artist: String,
    val year: Int,
    val artworkUri: String?,
    val tracks: List<Track>,
    val specSummary: String
)

data class Playlist(
    val id: String,
    val name: String,
    val description: String,
    val trackCount: Long,
    val createdAt: Long
)

data class SmartMix(
    val id: String,
    val title: String,
    val subtitle: String,
    val tracks: List<Track>
)

data class LyricsWord(
    val startMs: Long,
    val endMs: Long?,
    val text: String
)

data class LyricsLine(
    val startMs: Long,
    val endMs: Long?,
    val text: String,
    val words: List<LyricsWord>,
    val isBacking: Boolean = false,
    val isGap: Boolean = false,
    val endStated: Boolean = false,
    val backgroundText: String? = null,
    val backgroundWords: List<LyricsWord> = emptyList(),
    val translation: String? = null,
    val romanization: String? = null
)

data class LyricsDocument(
    val provider: String,
    val format: String,
    val synced: Boolean,
    val wordSynced: Boolean,
    val lines: List<LyricsLine>,
    val plainText: String
)

data class EqBand(
    val index: Int,
    val frequencyHz: Int,
    val label: String
)

data class EqPreset(
    val id: String,
    val name: String,
    val description: String,
    val gainsDb: List<Float>
)

data class AutoEqProfile(
    val id: String,
    val brand: String,
    val model: String,
    val formFactor: String,
    val gainsDb: List<Float>
)

val LOKAL_AUTO_EQ_PROFILES: List<AutoEqProfile> = listOf(
    AutoEqProfile("hd650", "Sennheiser", "HD 650", "Over-Ear", listOf(4.2f, 2.6f, 0.4f, -1.2f, -0.4f, 0.2f, 0.8f, 1.6f, 2.2f, 1.4f)),
    AutoEqProfile("airpods_pro_2", "Apple", "AirPods Pro 2", "TWS", listOf(1.5f, 0.8f, -0.5f, -0.8f, 0.4f, 1.0f, 1.2f, 0.6f, 1.8f, 1.2f)),
    AutoEqProfile("xm5", "Sony", "WH-1000XM5", "Over-Ear", listOf(-3.5f, -4.0f, -2.5f, -1.0f, 1.2f, 2.0f, 2.4f, 1.8f, 2.2f, 1.0f)),
    AutoEqProfile("blessing3", "Moondrop", "Blessing 3", "IEM", listOf(2.8f, 1.8f, 0.5f, 0.0f, -0.6f, -0.4f, -1.2f, -0.8f, 0.4f, 1.0f)),
    AutoEqProfile("dt1990", "Beyerdynamic", "DT 1990 Pro", "Over-Ear", listOf(3.2f, 2.0f, 0.2f, -0.8f, 0.5f, 0.8f, 1.0f, -2.4f, -4.5f, -1.5f)),
    AutoEqProfile("sundara", "HiFiMAN", "Sundara", "Over-Ear", listOf(4.5f, 3.0f, 1.2f, 0.0f, -0.5f, 0.4f, 1.8f, -0.6f, -1.2f, 0.6f))
)

data class EqCatalog(
    val bands: List<EqBand>,
    val presets: List<EqPreset>
)

data class SignalPathStage(
    val title: String,
    val detail: String,
    val altersSignal: Boolean
)

data class SignalPathVerdict(
    val qualityTier: String,
    val qualityLabel: String,
    val isBitPerfect: Boolean,
    val verdictTitle: String,
    val verdictDetail: String,
    val stages: List<SignalPathStage>,
    val warnings: List<String>
)

data class TopArtistStat(
    val artist: String,
    val playCount: Long,
    val listeningMinutes: Double
)

data class TopTrackStat(
    val trackId: String,
    val title: String,
    val artist: String,
    val playCount: Long,
    val listeningMinutes: Double
)

data class TopAlbumStat(
    val album: String,
    val artist: String,
    val playCount: Long,
    val listeningMinutes: Double
)

data class RecapStats(
    val totalPlays: Long,
    val totalListeningMinutes: Double,
    val uniqueArtists: Int,
    val uniqueTracks: Int,
    val topArtists: List<TopArtistStat>,
    val topTracks: List<TopTrackStat>,
    val hourlyClock: List<Int>,
    val topAlbums: List<TopAlbumStat> = emptyList(),
    val peakHour: Int? = null
)

data class RecapSummary(
    val week: RecapStats = RecapStats(0, 0.0, 0, 0, emptyList(), emptyList(), List(24) { 0 }),
    val month: RecapStats = RecapStats(0, 0.0, 0, 0, emptyList(), emptyList(), List(24) { 0 }),
    val year: RecapStats = RecapStats(0, 0.0, 0, 0, emptyList(), emptyList(), List(24) { 0 }),
    val allTime: RecapStats = RecapStats(0, 0.0, 0, 0, emptyList(), emptyList(), List(24) { 0 }),
    val dayStreak: Int = 0
)

data class OnlineCatalogueTrack(
    val title: String,
    val artist: String,
    val album: String,
    val durationMs: Long,
    val artworkUrl: String,
    val trackNumber: Int? = null,
    val discNumber: Int? = null,
    val previewUrl: String? = null,
    val itunesId: String? = null
)

data class OnlineCatalogueAlbum(
    val id: String,
    val title: String,
    val artist: String,
    val artworkUrl: String,
    val releaseDate: String? = null,
    val year: Int? = null,
    val trackCount: Int? = null,
    val kind: String = "album",
    val url: String = ""
)

data class OnlineArtistPage(
    val artist: String,
    val artistId: String? = null,
    val heroUrl: String? = null,
    val logoUrl: String? = null,
    val logoAspect: Float = 1f,
    val motionUrl: String? = null,
    val biography: String? = null,
    val url: String = "",
    val topSongs: List<OnlineCatalogueTrack> = emptyList(),
    val albums: List<OnlineCatalogueAlbum> = emptyList()
)

data class OnlineAlbumPage(
    val title: String,
    val artist: String,
    val collectionId: String? = null,
    val artworkUrl: String = "",
    val releaseDate: String? = null,
    val year: Int? = null,
    val genre: String? = null,
    val copyright: String? = null,
    val url: String = "",
    val tracks: List<OnlineCatalogueTrack> = emptyList(),
    val moreByArtist: List<OnlineCatalogueAlbum> = emptyList()
)

data class AccountTransferResult(
    val imported: List<String>,
    val count: Int
)

data class MusicVideoMatch(
    val videoId: String?,
    val thumbnailUrl: String?,
    val cached: Boolean
)

data class LyricsSearchCandidate(
    val id: Long,
    val title: String,
    val artist: String,
    val album: String,
    val durationSec: Int,
    val synced: Boolean,
    val provider: String,
    val syncedLyrics: String?,
    val plainLyrics: String?
)

sealed interface DetailDestination {
    data class Album(
        val title: String,
        val artist: String,
        val year: Int = 0,
        val collectionId: String? = null,
        val artworkUrl: String? = null,
        val initialOnline: Boolean = true
    ) : DetailDestination

    data class Artist(
        val name: String,
        val appleArtistId: String? = null,
        val initialOnline: Boolean = true
    ) : DetailDestination
}

data class MilestoneRecord(
    val id: String,
    val title: String,
    val detail: String,
    val unlocked: Boolean,
    val progressText: String
)

data class DiscoveredDevice(
    val id: String,
    val name: String,
    val platform: String,
    val version: String,
    val host: String,
    val port: Int,
    val baseUrl: String,
    val playing: Boolean,
    val title: String?,
    val artist: String?,
    val positionMs: Long,
    val durationMs: Long,
    val pinRequired: Boolean
)

data class DesktopRemoteState(
    val connected: Boolean = false,
    val deviceName: String = "",
    val baseUrl: String = "",
    val playing: Boolean = false,
    val trackId: String? = null,
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    val artworkUrl: String? = null,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val volume: Float = 1.0f,
    val shuffle: Boolean = false,
    val repeatMode: String = "off",
    val liked: Boolean = false,
    val speed: Float = 1.0f,
    val eqEnabled: Boolean = false,
    val syncedAtElapsedMs: Long = 0L
)

data class DesktopQueueItem(
    val id: String,
    val title: String,
    val artist: String,
    val album: String,
    val durationMs: Long,
    val artworkUrl: String? = null,
    val isCurrent: Boolean = false
)

data class HandoffPullResult(
    val track: Track?,
    val positionMs: Long,
    val queue: List<Track>,
    val playing: Boolean
)

enum class RepeatMode {
    OFF, ALL, ONE
}

enum class PrimaryTab(val label: String) {
    HOME("Home"),
    LIBRARY("Library"),
    SEARCH("Search"),
    YOU("You")
}

enum class HomeMode(val label: String) {
    LOCAL("Local"),
    DISCOVERY("Discovery"),
    FLOW("Flow")
}

enum class PlayerArtworkStyle(val id: String, val label: String) {
    COVER("cover", "Album Cover"),
    ROTATING_CD("rotating_cd", "Rotating CD");

    companion object {
        fun fromId(id: String?): PlayerArtworkStyle =
            entries.firstOrNull { it.id == id } ?: COVER
    }
}

enum class SeekbarStyle(val id: String, val label: String, val shortLabel: String) {
    WAVEFORM("waveform", "Waveform", "Bars"),
    WAVE("wave", "Sine Wave", "Wave"),
    PIXELS("pixels", "Pixels", "Pixels"),
    PILL("pill", "Thick Pill", "Pill"),
    LINE("line", "Hairline", "Line");

    companion object {
        fun fromId(id: String?): SeekbarStyle =
            entries.firstOrNull { it.id == id } ?: WAVEFORM
    }
}

enum class RenderingBudget(val id: String, val label: String) {
    FULL("full", "Off"),
    PERFORMANCE("performance", "Performance"),
    ULTRA("ultra", "Ultra");

    companion object {
        fun fromId(id: String?): RenderingBudget =
            entries.firstOrNull { it.id == id } ?: FULL
    }
}

enum class AtmosSpatialMode(val id: String, val label: String, val shortLabel: String, val detail: String) {
    OFF("off", "Off (Stereo Direct)", "Off", "Clean stereo playback without spatial virtualization"),
    DOLBY_ATMOS("dolby_atmos", "Dolby Atmos Spatial", "Dolby Atmos", "7.1.4 binaural object virtualization & elevated air"),
    BINAURAL_STUDIO("binaural_studio", "Studio Binaural", "Binaural", "Near-field monitor crossfeed for natural headphone staging"),
    CONCERT_HALL("concert_hall", "Concert Hall", "Hall", "Wide acoustic chamber reflections with subtle depth");

    companion object {
        fun fromId(id: String?): AtmosSpatialMode =
            entries.firstOrNull { it.id == id } ?: OFF
    }
}

enum class LayoutMode(val id: String, val label: String) {
    ADAPTIVE("adaptive", "Adaptive"),
    TABLET("tablet", "Tablet"),
    MOBILE("mobile", "Mobile");

    companion object {
        fun fromId(id: String?): LayoutMode =
            entries.firstOrNull { it.id == id } ?: ADAPTIVE
    }
}

enum class FlowMood(val label: String) {
    FOCUS("Focus"),
    LATE_NIGHT("Late Night"),
    WARM_ANALOG("Warm Analog"),
    HIGH_ENERGY("High Energy"),
    MELANCHOLIC("Melancholic"),
    AUDIOPHILE("Audiophile")
}

data class FlowConfig(
    val mood: FlowMood = FlowMood.LATE_NIGHT,
    val discoveryAxis: Int = 45,
    val energyAxis: Int = 55,
    val losslessOnly: Boolean = false,
    val excludedGenres: Set<String> = emptySet(),
    val bannedTrackIds: Set<String> = emptySet()
)

enum class DiscoveryProviderId(val id: String, val label: String, val tagline: String) {
    LISTENBRAINZ("listenbrainz", "ListenBrainz", "Weekly Jams & open exploration"),
    YOUTUBE_MUSIC("youtube_music", "YouTube", "Personalized mixes & music videos"),
    SPOTIFY("spotify", "Spotify", "Mixed for You & Liked sync"),
    LASTFM("lastfm", "Last.fm", "Scrobble recommendations & Neighbours"),
    RADIO("radio", "Radio", "Live lossless & 256+ kbps stations worldwide");

    companion object {
        val configurable: List<DiscoveryProviderId> = entries.toList()
    }
}

data class DiscoveryShelfDef(
    val id: String,
    val label: String,
    val provider: DiscoveryProviderId
)

val DISCOVERY_SHELVES: List<DiscoveryShelfDef> = listOf(
    DiscoveryShelfDef("spotify_mixed", "Spotify · Mixed for You", DiscoveryProviderId.SPOTIFY),
    DiscoveryShelfDef("ytm_mixes", "YouTube Music · Personal Mixes", DiscoveryProviderId.YOUTUBE_MUSIC),
    DiscoveryShelfDef("lastfm_picks", "Last.fm · Taste Matches", DiscoveryProviderId.LASTFM),
    DiscoveryShelfDef("listenbrainz_jams", "ListenBrainz · Weekly Jams", DiscoveryProviderId.LISTENBRAINZ),
    DiscoveryShelfDef("lossless_radio", "Lossless Internet Radio", DiscoveryProviderId.RADIO)
)

/**
 * Exact 6 themes from AI Studio `LOKAL_THEMES` (`types/lokal.ts`).
 */
enum class LokalThemeId(
    val id: String,
    val label: String,
    val bgHex: Long,
    val surfaceHex: Long,
    val surface2Hex: Long,
    val surface3Hex: Long,
    val borderHex: Long,
    val border2Hex: Long,
    val textHex: Long,
    val mutedHex: Long,
    val muted2Hex: Long,
    val isLight: Boolean,
    val defaultAccentHex: Long
) {
    DARK(
        id = "dark",
        label = "Dark",
        bgHex = 0xFF0A0A0A,
        surfaceHex = 0xFF111111,
        surface2Hex = 0xFF181818,
        surface3Hex = 0xFF202020,
        borderHex = 0xFF242426,
        border2Hex = 0xFF333338,
        textHex = 0xFFEDEDED,
        mutedHex = 0xFF8C8C93,
        muted2Hex = 0xFF5A5A60,
        isLight = false,
        defaultAccentHex = 0xFFE8FF57
    ),
    OLED(
        id = "oled",
        label = "OLED Black",
        bgHex = 0xFF000000,
        surfaceHex = 0xFF0A0A0A,
        surface2Hex = 0xFF121212,
        surface3Hex = 0xFF1A1A1A,
        borderHex = 0xFF1F1F22,
        border2Hex = 0xFF2C2C30,
        textHex = 0xFFFFFFFF,
        mutedHex = 0xFF8A8A91,
        muted2Hex = 0xFF55555B,
        isLight = false,
        defaultAccentHex = 0xFFE8FF57
    ),
    LIGHT(
        id = "light",
        label = "Light",
        bgHex = 0xFFF5F5F7,
        surfaceHex = 0xFFFFFFFF,
        surface2Hex = 0xFFF2F2F5,
        surface3Hex = 0xFFE8E8EE,
        borderHex = 0xFFE2E2E8,
        border2Hex = 0xFFD0D0D8,
        textHex = 0xFF161618,
        mutedHex = 0xFF66666E,
        muted2Hex = 0xFF9898A2,
        isLight = true,
        defaultAccentHex = 0xFF7C6AFF
    ),
    MIDNIGHT(
        id = "midnight",
        label = "Midnight",
        bgHex = 0xFF0D1117,
        surfaceHex = 0xFF151B23,
        surface2Hex = 0xFF1D242E,
        surface3Hex = 0xFF27303C,
        borderHex = 0xFF2B3440,
        border2Hex = 0xFF3D4856,
        textHex = 0xFFE1E7EF,
        mutedHex = 0xFF8B949E,
        muted2Hex = 0xFF636C76,
        isLight = false,
        defaultAccentHex = 0xFF58A6FF
    ),
    WARM(
        id = "warm",
        label = "Warm Studio",
        bgHex = 0xFF16120F,
        surfaceHex = 0xFF1F1915,
        surface2Hex = 0xFF29211C,
        surface3Hex = 0xFF342A24,
        borderHex = 0xFF3D312A,
        border2Hex = 0xFF504037,
        textHex = 0xFFF2EAE2,
        mutedHex = 0xFFA69588,
        muted2Hex = 0xFF75665B,
        isLight = false,
        defaultAccentHex = 0xFFFF9F43
    ),
    OCEAN(
        id = "ocean",
        label = "Ocean",
        bgHex = 0xFF091522,
        surfaceHex = 0xFF0E2034,
        surface2Hex = 0xFF142B44,
        surface3Hex = 0xFF1B3756,
        borderHex = 0xFF1E3C5C,
        border2Hex = 0xFF2A4E74,
        textHex = 0xFFE4F0FC,
        mutedHex = 0xFF7EA2C4,
        muted2Hex = 0xFF527394,
        isLight = false,
        defaultAccentHex = 0xFF57FFD4
    );

    companion object {
        fun fromId(id: String?): LokalThemeId =
            entries.firstOrNull { it.id == id } ?: DARK
    }
}

data class LokalAccentPreset(
    val id: String,
    val name: String,
    val hex: Long,
    val dimHex: Long
)

/** Exact 12 presets from AI Studio `LOKAL_ACCENT_PRESETS`. */
val LOKAL_ACCENT_PRESETS: List<LokalAccentPreset> = listOf(
    LokalAccentPreset("lime", "Lime", 0xFFE8FF57, 0xFFC8DF47),
    LokalAccentPreset("purple", "Purple", 0xFF7C6AFF, 0xFF6452E6),
    LokalAccentPreset("pink", "Pink", 0xFFFF6AA8, 0xFFE0528F),
    LokalAccentPreset("orange", "Orange", 0xFFFF9F43, 0xFFE08630),
    LokalAccentPreset("blue", "Blue", 0xFF58A6FF, 0xFF3B8CEB),
    LokalAccentPreset("red", "Red", 0xFFFF5757, 0xFFE04242),
    LokalAccentPreset("teal", "Teal", 0xFF57FFD4, 0xFF4AE8C0),
    LokalAccentPreset("white", "White", 0xFFFFFFFF, 0xFFE0E0E0),
    LokalAccentPreset("yellow", "Yellow", 0xFFFFEC57, 0xFFE8D44A),
    LokalAccentPreset("cyan", "Cyan", 0xFF57FFEC, 0xFF4AE8D4),
    LokalAccentPreset("magenta", "Magenta", 0xFFFF57EC, 0xFFE04AD4),
    LokalAccentPreset("gray", "Gray", 0xFF888888, 0xFF666666)
)

data class RadioNowPlaying(
    val artist: String,
    val title: String,
    val display: String,
    val artworkUrl: String?
)

data class DiscoveryTrack(
    val id: String,
    val title: String,
    val artist: String,
    val album: String,
    val durationMs: Long,
    val artworkUrl: String?,
    val videoId: String?,
    val sourceProvider: String
)

data class DiscoveryShelf(
    val id: String,
    val title: String,
    val subtitle: String,
    val artworkUrl: String?,
    val tracks: List<DiscoveryTrack>
)

data class DiscoveryArtist(
    val name: String,
    val subtitle: String,
    val artworkUrl: String?
)

data class DiscoveryAlbum(
    val title: String,
    val artist: String,
    val artworkUrl: String?,
    val year: Int?
)

data class DiscoveryFeed(
    val provider: String,
    val username: String,
    val mixes: List<DiscoveryShelf>,
    val freshFinds: List<DiscoveryTrack>,
    val quickPicks: List<DiscoveryTrack>,
    val artists: List<DiscoveryArtist>,
    val albums: List<DiscoveryAlbum>,
    val error: String?
)

data class MotionCoverResult(
    val url: String,
    val verticalUrl: String?,
    val source: String,
    val isSpotifyCanvas: Boolean,
    val isHls: Boolean
)

data class PlayHistoryEntry(
    val id: Long,
    val trackId: String,
    val title: String,
    val artist: String,
    val album: String,
    val artworkUri: String?,
    val durationPlayedMs: Long,
    val playedAt: Long
)

enum class LibrarySortOrder(val id: String, val label: String) {
    MOST_RECENT("most_recent", "Most Recent"),
    OLDEST("oldest", "Oldest"),
    TITLE_ASC("title_asc", "Title A–Z"),
    TITLE_DESC("title_desc", "Title Z–A"),
    ARTIST("artist", "Artist"),
    ALBUM("album", "Album"),
    MOST_PLAYED("most_played", "Most Played"),
    DURATION("duration", "Duration");

    companion object {
        fun fromId(id: String?): LibrarySortOrder =
            entries.firstOrNull { it.id == id } ?: MOST_RECENT
    }
}

/** Legacy AccentTheme preserved for compatibility with older settings keys. */
enum class AccentTheme(val id: String, val label: String, val hex: Long, val secondaryHex: Long) {
    ACID_LIME("acid_lime", "Lokal Acid Lime", 0xFFE8FF57, 0xFF57FFD4),
    ELECTRIC_VIOLET("electric_violet", "Electric Violet", 0xFF7C6AFF, 0xFF58A6FF),
    CYBER_CYAN("cyber_cyan", "Cyber Cyan", 0xFF57FFEC, 0xFF7C6AFF),
    ROSE_GOLD("rose_gold", "Rose Gold", 0xFFFF6AA8, 0xFFFF9F43),
    OLED("oled", "OLED Pure", 0xFFFFFFFF, 0xFF8A8A91);

    companion object {
        fun fromId(id: String?): AccentTheme =
            entries.firstOrNull { it.id == id } ?: ACID_LIME
    }
}

fun formatTrackSpec(track: Track): String {
    val codec = track.codec.uppercase().ifBlank { "AUDIO" }
    val sr = track.sampleRateHz
    val bd = track.bitDepth
    val br = track.bitrateKbps
    return when {
        sr != null && bd != null -> {
            val khz = if (sr % 1000 == 0) "${sr / 1000}kHz" else "${"%.1f".format(sr / 1000.0)}kHz"
            "$codec $khz/$bd-bit"
        }
        br != null && br > 0 -> "$codec $br kbps"
        else -> codec
    }
}

fun deterministicWaveformPeaks(seed: String, count: Int = 48): List<Float> {
    var hash = 2166136261L
    for (ch in seed) {
        hash = (hash xor ch.code.toLong()) * 16777619L
    }
    return List(count) { idx ->
        hash = hash * 6364136223846793005L + 1442695040888963407L + idx
        val norm = (abs(hash ushr 16) % 1000L) / 1000f
        // Musical envelope: softer intro/outro, richer mid-section
        val pos = idx.toFloat() / (count - 1).coerceAtLeast(1)
        val env = 0.45f + 0.55f * kotlin.math.sin(pos * Math.PI).toFloat()
        (0.18f + norm * 0.82f * env).coerceIn(0.16f, 1.0f)
    }
}
