package com.lokal.music.nativeapp.core

import com.lokal.music.nativeapp.model.*
import org.json.JSONArray
import org.json.JSONObject

object LokalCoreBridge {
    @Volatile
    private var loaded = false

    init {
        try {
            System.loadLibrary("lokal_mobile_core")
            loaded = true
        } catch (t: Throwable) {
            loaded = false
        }
    }

    val isNativeLoaded: Boolean get() = loaded

    @JvmStatic
    external fun nativeInit(dbPath: String): String

    @JvmStatic
    external fun nativeDispatch(jsonCmd: String): String

    @JvmStatic
    external fun nativeVersion(): String
}

class LokalCoreClient {
    fun init(dbPath: String): Result<String> {
        if (!LokalCoreBridge.isNativeLoaded) {
            return Result.failure(IllegalStateException("liblokal_mobile_core.so not loaded"))
        }
        val raw = LokalCoreBridge.nativeInit(dbPath)
        val obj = JSONObject(raw)
        return if (obj.optBoolean("ok", false)) {
            Result.success(obj.optJSONObject("data")?.optString("version", "1.1.0") ?: "1.1.0")
        } else {
            Result.failure(RuntimeException(obj.optString("error", "init failed")))
        }
    }

    fun dispatchRaw(op: String, payload: JSONObject = JSONObject()): Result<Any?> {
        if (!LokalCoreBridge.isNativeLoaded) {
            return Result.failure(IllegalStateException("Rust core native library unavailable"))
        }
        val envelope = JSONObject()
            .put("op", op)
            .put("payload", payload)
        val raw = LokalCoreBridge.nativeDispatch(envelope.toString())
        val obj = JSONObject(raw)
        return if (obj.optBoolean("ok", false)) {
            Result.success(obj.opt("data"))
        } else {
            Result.failure(RuntimeException(obj.optString("error", "dispatch error for $op")))
        }
    }

    fun upsertTracks(tracks: List<Track>): Result<Int> {
        val arr = JSONArray()
        for (t in tracks) {
            arr.put(
                JSONObject()
                    .put("id", t.id)
                    .put("title", t.title)
                    .put("artist", t.artist)
                    .put("album", t.album)
                    .put("genre", t.genre)
                    .put("duration_ms", t.durationMs)
                    .put("uri", t.uri)
                    .put("artwork_uri", t.artworkUri ?: JSONObject.NULL)
                    .put("codec", t.codec)
                    .put("sample_rate_hz", t.sampleRateHz ?: JSONObject.NULL)
                    .put("bit_depth", t.bitDepth ?: JSONObject.NULL)
                    .put("bitrate_kbps", t.bitrateKbps ?: JSONObject.NULL)
                    .put("folder_path", t.folderPath)
                    .put("year", t.year)
            )
        }
        return dispatchRaw("upsert_tracks", JSONObject().put("tracks", arr)).map {
            (it as? JSONObject)?.optInt("upserted", 0) ?: 0
        }
    }

    fun listTracks(limit: Int = 1_000_000, offset: Int = 0): List<Track> {
        val res = dispatchRaw("list_tracks", JSONObject().put("limit", limit).put("offset", offset))
        val arr = res.getOrNull() as? JSONArray ?: return emptyList()
        return parseTrackArray(arr)
    }

    fun searchTracks(query: String, limit: Int = 100_000): List<Track> {
        val res = dispatchRaw("search_tracks", JSONObject().put("query", query).put("limit", limit))
        val arr = res.getOrNull() as? JSONArray ?: return emptyList()
        return parseTrackArray(arr)
    }

    fun toggleLike(trackId: String): Boolean? {
        val res = dispatchRaw("toggle_like", JSONObject().put("track_id", trackId))
        return (res.getOrNull() as? JSONObject)?.optBoolean("liked")
    }

    fun recordPlay(track: Track, durationPlayedMs: Long) {
        dispatchRaw(
            "record_play",
            JSONObject()
                .put("track_id", track.id)
                .put("title", track.title)
                .put("artist", track.artist)
                .put("duration_played_ms", durationPlayedMs)
        )
    }

    fun recordShuffleVisit(trackId: String) {
        if (trackId.isBlank()) return
        dispatchRaw("record_shuffle_visit", JSONObject().put("track_id", trackId))
    }

    fun resetShuffleCooldown() {
        dispatchRaw("reset_shuffle_cooldown")
    }

    fun smartShuffle(tracks: List<Track>, pinTrackId: String? = null): List<Track> {
        if (tracks.size <= 1) return tracks
        val arr = JSONArray()
        val byId = LinkedHashMap<String, ArrayDeque<Track>>()
        for (t in tracks) {
            arr.put(JSONObject().put("id", t.id).put("artist", t.artist))
            byId.getOrPut(t.id) { ArrayDeque() }.addLast(t)
        }
        val payload = JSONObject().put("tracks", arr)
        if (!pinTrackId.isNullOrBlank()) {
            payload.put("pin_track_id", pinTrackId)
        }
        val obj = dispatchRaw("smart_shuffle", payload).getOrNull() as? JSONObject ?: return tracks
        val ids = obj.optJSONArray("ordered_ids") ?: return tracks
        val out = ArrayList<Track>(tracks.size)
        for (i in 0 until ids.length()) {
            val id = ids.optString(i)
            val bucket = byId[id]
            if (bucket != null && bucket.isNotEmpty()) {
                out.add(bucket.removeFirst())
            }
        }
        for (remaining in byId.values) {
            while (remaining.isNotEmpty()) out.add(remaining.removeFirst())
        }
        return out
    }

    fun recentlyPlayed(limit: Int = 20): List<Track> {
        val res = dispatchRaw("recently_played", JSONObject().put("limit", limit))
        val arr = res.getOrNull() as? JSONArray ?: return emptyList()
        return parseTrackArray(arr)
    }

    fun smartMixes(): List<SmartMix> {
        val res = dispatchRaw("smart_mixes")
        val arr = res.getOrNull() as? JSONArray ?: return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val m = arr.optJSONObject(i) ?: continue
                add(
                    SmartMix(
                        id = m.optString("id"),
                        title = m.optString("title"),
                        subtitle = m.optString("subtitle"),
                        tracks = parseTrackArray(m.optJSONArray("tracks") ?: JSONArray())
                    )
                )
            }
        }
    }

    fun listPlaylists(): List<Playlist> {
        val res = dispatchRaw("list_playlists")
        val arr = res.getOrNull() as? JSONArray ?: return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val p = arr.optJSONObject(i) ?: continue
                add(
                    Playlist(
                        id = p.optString("id"),
                        name = p.optString("name"),
                        description = p.optString("description"),
                        trackCount = p.optLong("track_count"),
                        createdAt = p.optLong("created_at")
                    )
                )
            }
        }
    }

    fun createPlaylist(name: String, description: String = ""): Playlist? {
        val res = dispatchRaw(
            "create_playlist",
            JSONObject().put("name", name).put("description", description)
        )
        val p = res.getOrNull() as? JSONObject ?: return null
        return Playlist(
            id = p.optString("id"),
            name = p.optString("name"),
            description = p.optString("description"),
            trackCount = p.optLong("track_count"),
            createdAt = p.optLong("created_at")
        )
    }

    fun addTrackToPlaylist(playlistId: String, trackId: String) {
        dispatchRaw(
            "add_track_to_playlist",
            JSONObject().put("playlist_id", playlistId).put("track_id", trackId)
        )
    }

    fun playlistTracks(playlistId: String): List<Track> {
        val res = dispatchRaw("playlist_tracks", JSONObject().put("playlist_id", playlistId))
        val arr = res.getOrNull() as? JSONArray ?: return emptyList()
        return parseTrackArray(arr)
    }

    fun removeTrackFromPlaylist(playlistId: String, trackId: String) {
        dispatchRaw(
            "remove_track_from_playlist",
            JSONObject().put("playlist_id", playlistId).put("track_id", trackId)
        )
    }

    fun renamePlaylist(playlistId: String, newName: String) {
        dispatchRaw(
            "rename_playlist",
            JSONObject().put("playlist_id", playlistId).put("name", newName)
        )
    }

    fun deletePlaylist(playlistId: String) {
        dispatchRaw(
            "delete_playlist",
            JSONObject().put("playlist_id", playlistId)
        )
    }

    fun getSetting(key: String): String? {
        val res = dispatchRaw("get_setting", JSONObject().put("key", key))
        val obj = res.getOrNull() as? JSONObject ?: return null
        return if (obj.isNull("value")) null else obj.optString("value")
    }

    fun setSetting(key: String, value: String) {
        dispatchRaw("set_setting", JSONObject().put("key", key).put("value", value))
    }

    fun eqCatalog(): EqCatalog {
        val res = dispatchRaw("eq_catalog")
        val obj = res.getOrNull() as? JSONObject ?: return EqCatalog(emptyList(), emptyList())
        val bandsArr = obj.optJSONArray("bands") ?: JSONArray()
        val presetsArr = obj.optJSONArray("presets") ?: JSONArray()
        val bands = buildList {
            for (i in 0 until bandsArr.length()) {
                val b = bandsArr.optJSONObject(i) ?: continue
                add(
                    EqBand(
                        index = b.optInt("index"),
                        frequencyHz = b.optInt("frequency_hz"),
                        label = b.optString("label")
                    )
                )
            }
        }
        val presets = buildList {
            for (i in 0 until presetsArr.length()) {
                val p = presetsArr.optJSONObject(i) ?: continue
                val gArr = p.optJSONArray("gains_db") ?: JSONArray()
                val gains = buildList {
                    for (j in 0 until gArr.length()) add(gArr.optDouble(j, 0.0).toFloat())
                }
                add(
                    EqPreset(
                        id = p.optString("id"),
                        name = p.optString("name"),
                        description = p.optString("description"),
                        gainsDb = gains
                    )
                )
            }
        }
        return EqCatalog(bands, presets)
    }

    fun evaluateSignalPath(
        track: Track,
        eqEnabled: Boolean,
        playbackSpeed: Float,
        outputRoute: String = "Android Media3 / OS Mixer",
        extraDspActive: Boolean = false,
        osMixed: Boolean = true,
        exclusiveHardwareTransport: Boolean = false
    ): SignalPathVerdict? {
        val payload = JSONObject()
            .put("platform", "Android")
            .put("engine", if (!osMixed && exclusiveHardwareTransport) "Media3 ExoPlayer (Bit-Perfect USB Mixer)" else "Media3 ExoPlayer")
            .put("codec", track.codec)
            .put("sample_rate_hz", track.sampleRateHz ?: JSONObject.NULL)
            .put("bit_depth", track.bitDepth ?: JSONObject.NULL)
            .put("bitrate_kbps", track.bitrateKbps ?: JSONObject.NULL)
            .put("os_mixed", osMixed)
            .put("exclusive_hardware_transport", exclusiveHardwareTransport)
            .put("eq_enabled", eqEnabled)
            .put("dsp_enabled", eqEnabled || extraDspActive || kotlin.math.abs(playbackSpeed - 1.0f) > 0.005f)
            .put("playback_speed", playbackSpeed.toDouble())
            .put("output_route", outputRoute)

        val obj = dispatchRaw("evaluate_signal_path", payload).getOrNull() as? JSONObject ?: return null
        val stagesArr = obj.optJSONArray("stages") ?: JSONArray()
        val warningsArr = obj.optJSONArray("warnings") ?: JSONArray()
        return SignalPathVerdict(
            qualityTier = obj.optString("quality_tier"),
            qualityLabel = obj.optString("quality_label"),
            isBitPerfect = obj.optBoolean("is_bit_perfect", false),
            verdictTitle = obj.optString("verdict_title"),
            verdictDetail = obj.optString("verdict_detail"),
            stages = buildList {
                for (i in 0 until stagesArr.length()) {
                    val s = stagesArr.optJSONObject(i) ?: continue
                    add(
                        SignalPathStage(
                            title = s.optString("title"),
                            detail = s.optString("detail"),
                            altersSignal = s.optBoolean("alters_signal", false)
                        )
                    )
                }
            },
            warnings = buildList {
                for (i in 0 until warningsArr.length()) add(warningsArr.optString(i))
            }
        )
    }

    fun parseLyrics(raw: String, provider: String = "local"): LyricsDocument? {
        val payload = JSONObject()
            .put("raw", raw)
            .put("provider", provider)
        val obj = dispatchRaw("parse_lyrics", payload).getOrNull() as? JSONObject ?: return null
        return parseLyricsDoc(obj)
    }

    fun fetchLyricsFromProvider(
        artist: String,
        title: String,
        album: String?,
        durationSec: Long?,
        provider: String,
        forceRefresh: Boolean = true
    ): LyricsDocument? {
        val payload = JSONObject()
            .put("artist", artist)
            .put("title", title)
            .put("album", album ?: JSONObject.NULL)
            .put("duration_sec", durationSec ?: JSONObject.NULL)
            .put("provider", provider)
            .put("force_refresh", forceRefresh)
        val data = dispatchRaw("fetch_lyrics_provider", payload).getOrNull() as? JSONObject ?: return null
        val docObj = data.optJSONObject("document") ?: return null
        return parseLyricsDoc(docObj)
    }

    fun searchLyricsOnline(query: String, artist: String? = null, title: String? = null): List<LyricsSearchCandidate> {
        val payload = JSONObject()
            .put("query", query)
            .put("artist", artist ?: JSONObject.NULL)
            .put("title", title ?: JSONObject.NULL)
        val arr = dispatchRaw("search_lyrics_online", payload).getOrNull() as? JSONArray ?: return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                add(
                    LyricsSearchCandidate(
                        id = o.optLong("id", 0L),
                        title = o.optString("title"),
                        artist = o.optString("artist"),
                        album = o.optString("album"),
                        durationSec = o.optInt("duration_sec", 0),
                        synced = o.optBoolean("synced", false),
                        provider = o.optString("provider", "lrclib"),
                        syncedLyrics = o.optString("synced_lyrics").takeIf { it.isNotBlank() && it != "null" },
                        plainLyrics = o.optString("plain_lyrics").takeIf { it.isNotBlank() && it != "null" }
                    )
                )
            }
        }
    }

    fun applyLyricsCandidate(
        artist: String,
        title: String,
        album: String?,
        provider: String,
        format: String,
        raw: String
    ): LyricsDocument? {
        val payload = JSONObject()
            .put("artist", artist)
            .put("title", title)
            .put("album", album ?: JSONObject.NULL)
            .put("provider", provider)
            .put("format", format)
            .put("raw", raw)
        val data = dispatchRaw("apply_lyrics_candidate", payload).getOrNull() as? JSONObject ?: return null
        val docObj = data.optJSONObject("document") ?: return null
        return parseLyricsDoc(docObj)
    }

    fun findMusicVideo(
        trackId: String,
        artist: String,
        title: String,
        durationMs: Long,
        force: Boolean = false
    ): MusicVideoMatch {
        val payload = JSONObject()
            .put("track_id", trackId)
            .put("artist", artist)
            .put("title", title)
            .put("duration_ms", durationMs)
            .put("force", force)
        val obj = dispatchRaw("find_music_video", payload).getOrNull() as? JSONObject
            ?: return MusicVideoMatch(null, null, false)
        return MusicVideoMatch(
            videoId = obj.optString("video_id").takeIf { it.isNotBlank() && it != "null" },
            thumbnailUrl = obj.optString("thumbnail_url").takeIf { it.isNotBlank() && it != "null" },
            cached = obj.optBoolean("cached", false)
        )
    }

    fun listCachedMusicVideos(): Map<String, MusicVideoMatch> {
        val obj = dispatchRaw("list_cached_music_videos", JSONObject()).getOrNull() as? JSONObject
            ?: return emptyMap()
        val arr = obj.optJSONArray("items") ?: return emptyMap()
        val out = LinkedHashMap<String, MusicVideoMatch>(arr.length())
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val trackId = item.optString("track_id").takeIf { it.isNotBlank() } ?: continue
            val videoId = item.optString("video_id").takeIf { it.isNotBlank() && it != "null" } ?: continue
            val thumb = item.optString("thumbnail_url").takeIf { it.isNotBlank() && it != "null" }
            out[trackId] = MusicVideoMatch(videoId = videoId, thumbnailUrl = thumb, cached = true)
        }
        return out
    }

    fun fetchLyrics(
        artist: String,
        title: String,
        album: String?,
        durationSec: Long?,
        allowNetwork: Boolean
    ): LyricsDocument? {
        val payload = JSONObject()
            .put("artist", artist)
            .put("title", title)
            .put("album", album ?: JSONObject.NULL)
            .put("duration_sec", durationSec ?: JSONObject.NULL)
            .put("allow_network", allowNetwork)
        val obj = dispatchRaw("fetch_lyrics", payload).getOrNull() as? JSONObject ?: return null
        return parseLyricsDoc(obj)
    }

    fun recapStats(topLimit: Int = 5): RecapStats {
        val obj = dispatchRaw("recap_stats", JSONObject().put("top_limit", topLimit)).getOrNull() as? JSONObject
            ?: return RecapStats(0, 0.0, 0, 0, emptyList(), emptyList(), List(24) { 0 })
        return parseRecapStats(obj)
    }

    fun recapSummary(topLimit: Int = 5): RecapSummary {
        val obj = dispatchRaw("recap_summary", JSONObject().put("top_limit", topLimit)).getOrNull() as? JSONObject
            ?: return RecapSummary()
        return RecapSummary(
            week = obj.optJSONObject("week")?.let { parseRecapStats(it) } ?: RecapStats(0, 0.0, 0, 0, emptyList(), emptyList(), List(24) { 0 }),
            month = obj.optJSONObject("month")?.let { parseRecapStats(it) } ?: RecapStats(0, 0.0, 0, 0, emptyList(), emptyList(), List(24) { 0 }),
            year = obj.optJSONObject("year")?.let { parseRecapStats(it) } ?: RecapStats(0, 0.0, 0, 0, emptyList(), emptyList(), List(24) { 0 }),
            allTime = obj.optJSONObject("all_time")?.let { parseRecapStats(it) } ?: RecapStats(0, 0.0, 0, 0, emptyList(), emptyList(), List(24) { 0 }),
            dayStreak = obj.optInt("day_streak", 0)
        )
    }

    private fun parseRecapStats(obj: JSONObject): RecapStats {
        val artistsArr = obj.optJSONArray("top_artists") ?: JSONArray()
        val tracksArr = obj.optJSONArray("top_tracks") ?: JSONArray()
        val albumsArr = obj.optJSONArray("top_albums") ?: JSONArray()
        val clockArr = obj.optJSONArray("hourly_clock") ?: JSONArray()

        return RecapStats(
            totalPlays = obj.optLong("total_plays"),
            totalListeningMinutes = obj.optDouble("total_listening_minutes", 0.0),
            uniqueArtists = obj.optInt("unique_artists"),
            uniqueTracks = obj.optInt("unique_tracks"),
            topArtists = buildList {
                for (i in 0 until artistsArr.length()) {
                    val a = artistsArr.optJSONObject(i) ?: continue
                    add(
                        TopArtistStat(
                            artist = a.optString("artist"),
                            playCount = a.optLong("play_count"),
                            listeningMinutes = a.optDouble("listening_minutes", 0.0)
                        )
                    )
                }
            },
            topTracks = buildList {
                for (i in 0 until tracksArr.length()) {
                    val t = tracksArr.optJSONObject(i) ?: continue
                    add(
                        TopTrackStat(
                            trackId = t.optString("track_id"),
                            title = t.optString("title"),
                            artist = t.optString("artist"),
                            playCount = t.optLong("play_count"),
                            listeningMinutes = t.optDouble("listening_minutes", 0.0)
                        )
                    )
                }
            },
            topAlbums = buildList {
                for (i in 0 until albumsArr.length()) {
                    val a = albumsArr.optJSONObject(i) ?: continue
                    add(
                        TopAlbumStat(
                            album = a.optString("album"),
                            artist = a.optString("artist"),
                            playCount = a.optLong("play_count"),
                            listeningMinutes = a.optDouble("listening_minutes", 0.0)
                        )
                    )
                }
            },
            peakHour = if (obj.isNull("peak_hour") || !obj.has("peak_hour")) null else obj.optInt("peak_hour"),
            hourlyClock = buildList {
                for (i in 0 until clockArr.length()) add(clockArr.optInt(i))
            }.ifEmpty { List(24) { 0 } }
        )
    }

    fun accountsExportBundle(): Result<String> =
        dispatchRaw("accounts_export_bundle").map {
            (it as? JSONObject)?.toString(2) ?: "{}"
        }

    fun accountsImportBundle(bundleJson: String): Result<AccountTransferResult> =
        dispatchRaw("accounts_import_bundle", JSONObject().put("bundle_json", bundleJson)).map { raw ->
            val obj = raw as? JSONObject ?: JSONObject()
            val arr = obj.optJSONArray("imported") ?: JSONArray()
            val list = buildList {
                for (i in 0 until arr.length()) add(arr.optString(i))
            }
            AccountTransferResult(imported = list, count = obj.optInt("count", list.size))
        }

    fun fetchOnlineArtistPage(
        artist: String,
        knownTitles: List<String> = emptyList(),
        appleArtistId: String? = null,
        refresh: Boolean = false
    ): Result<OnlineArtistPage> {
        val titlesArr = JSONArray()
        knownTitles.take(60).forEach { titlesArr.put(it) }
        val payload = JSONObject()
            .put("artist", artist)
            .put("known_titles", titlesArr)
            .put("refresh", refresh)
        if (!appleArtistId.isNullOrBlank()) payload.put("apple_artist_id", appleArtistId)
        return dispatchRaw("fetch_online_artist_page", payload).map { raw ->
            val obj = raw as? JSONObject ?: throw RuntimeException("Empty artist page response")
            OnlineArtistPage(
                artist = obj.optString("artist", artist),
                artistId = if (obj.isNull("artist_id")) null else obj.optString("artist_id").takeIf { it.isNotBlank() },
                heroUrl = if (obj.isNull("hero_url")) null else obj.optString("hero_url").takeIf { it.isNotBlank() },
                logoUrl = if (obj.isNull("logo_url")) null else obj.optString("logo_url").takeIf { it.isNotBlank() },
                logoAspect = obj.optDouble("logo_aspect", 1.0).toFloat().coerceIn(0.4f, 6f),
                motionUrl = if (obj.isNull("motion_url")) null else obj.optString("motion_url").takeIf { it.isNotBlank() },
                biography = if (obj.isNull("biography")) null else obj.optString("biography").takeIf { it.isNotBlank() },
                url = obj.optString("url", ""),
                topSongs = parseCatalogueTracks(obj.optJSONArray("top_songs")),
                albums = parseCatalogueAlbums(obj.optJSONArray("albums"))
            )
        }
    }

    fun fetchOnlineAlbumPage(
        title: String,
        artist: String,
        collectionId: String? = null,
        refresh: Boolean = false
    ): Result<OnlineAlbumPage> {
        val payload = JSONObject()
            .put("title", title)
            .put("artist", artist)
            .put("refresh", refresh)
        if (!collectionId.isNullOrBlank()) payload.put("collection_id", collectionId)
        return dispatchRaw("fetch_online_album_page", payload).map { raw ->
            val obj = raw as? JSONObject ?: throw RuntimeException("Empty album page response")
            OnlineAlbumPage(
                title = obj.optString("title", title),
                artist = obj.optString("artist", artist),
                collectionId = if (obj.isNull("collection_id")) null else obj.optString("collection_id").takeIf { it.isNotBlank() },
                artworkUrl = obj.optString("artwork_url", ""),
                releaseDate = if (obj.isNull("release_date")) null else obj.optString("release_date").takeIf { it.isNotBlank() },
                year = if (obj.isNull("year")) null else obj.optInt("year"),
                genre = if (obj.isNull("genre")) null else obj.optString("genre").takeIf { it.isNotBlank() },
                copyright = if (obj.isNull("copyright")) null else obj.optString("copyright").takeIf { it.isNotBlank() },
                url = obj.optString("url", ""),
                tracks = parseCatalogueTracks(obj.optJSONArray("tracks")),
                moreByArtist = parseCatalogueAlbums(obj.optJSONArray("more_by_artist"))
            )
        }
    }

    private fun parseCatalogueTracks(arr: JSONArray?): List<OnlineCatalogueTrack> {
        if (arr == null) return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val t = arr.optJSONObject(i) ?: continue
                add(
                    OnlineCatalogueTrack(
                        title = t.optString("title"),
                        artist = t.optString("artist"),
                        album = t.optString("album"),
                        durationMs = t.optLong("duration_ms", 0L),
                        artworkUrl = t.optString("artwork_url", ""),
                        trackNumber = if (t.isNull("track_number")) null else t.optInt("track_number"),
                        discNumber = if (t.isNull("disc_number")) null else t.optInt("disc_number"),
                        previewUrl = if (t.isNull("preview_url")) null else t.optString("preview_url").takeIf { it.isNotBlank() },
                        itunesId = if (t.isNull("itunes_id")) null else t.optString("itunes_id").takeIf { it.isNotBlank() }
                    )
                )
            }
        }
    }

    private fun parseCatalogueAlbums(arr: JSONArray?): List<OnlineCatalogueAlbum> {
        if (arr == null) return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val a = arr.optJSONObject(i) ?: continue
                add(
                    OnlineCatalogueAlbum(
                        id = a.optString("id"),
                        title = a.optString("title"),
                        artist = a.optString("artist"),
                        artworkUrl = a.optString("artwork_url", ""),
                        releaseDate = if (a.isNull("release_date")) null else a.optString("release_date").takeIf { it.isNotBlank() },
                        year = if (a.isNull("year")) null else a.optInt("year"),
                        trackCount = if (a.isNull("track_count")) null else a.optInt("track_count"),
                        kind = a.optString("kind", "album"),
                        url = a.optString("url", "")
                    )
                )
            }
        }
    }

    // --- Lokal Link v2 Discovery, Remote & Seamless Handoff ---

    fun startLinkDiscovery(): Result<Boolean> =
        dispatchRaw("link_start_discovery").map { (it as? JSONObject)?.optBoolean("running", false) ?: false }

    fun stopLinkDiscovery() {
        dispatchRaw("link_stop_discovery")
    }

    fun discoveredDevices(): List<DiscoveredDevice> {
        val obj = dispatchRaw("link_discovered_devices").getOrNull() as? JSONObject ?: return emptyList()
        val arr = obj.optJSONArray("devices") ?: return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val d = arr.optJSONObject(i) ?: continue
                add(
                    DiscoveredDevice(
                        id = d.optString("id"),
                        name = d.optString("name"),
                        platform = d.optString("platform"),
                        version = d.optString("version"),
                        host = d.optString("host"),
                        port = d.optInt("port", 47831),
                        baseUrl = d.optString("base_url"),
                        playing = d.optBoolean("playing", false),
                        title = if (d.isNull("title")) null else d.optString("title"),
                        artist = if (d.isNull("artist")) null else d.optString("artist"),
                        positionMs = d.optLong("position_ms", 0L),
                        durationMs = d.optLong("duration_ms", 0L),
                        pinRequired = d.optBoolean("pin_required", false)
                    )
                )
            }
        }
    }

    fun linkInfo(baseUrl: String, pin: String?): Result<JSONObject> =
        dispatchRaw("link_info", linkPayload(baseUrl, pin)).map { it as? JSONObject ?: JSONObject() }

    fun linkState(baseUrl: String, pin: String?): Result<JSONObject> =
        dispatchRaw("link_state", linkPayload(baseUrl, pin)).map { it as? JSONObject ?: JSONObject() }

    fun linkQueue(baseUrl: String, pin: String?): Result<JSONObject> =
        dispatchRaw("link_queue", linkPayload(baseUrl, pin)).map { it as? JSONObject ?: JSONObject() }

    fun linkLibrarySearch(baseUrl: String, pin: String?, query: String): Result<JSONObject> =
        dispatchRaw("link_library", linkPayload(baseUrl, pin).put("query", query)).map {
            it as? JSONObject ?: JSONObject()
        }

    fun linkRegisterDevice(baseUrl: String, pin: String?, deviceId: String, deviceName: String): Result<JSONObject> =
        dispatchRaw(
            "link_register_device",
            linkPayload(baseUrl, pin)
                .put("device_id", deviceId)
                .put("device_name", deviceName)
                .put("platform", "android")
        ).map { it as? JSONObject ?: JSONObject() }

    fun linkCommand(baseUrl: String, pin: String?, command: String, args: JSONObject? = null): Result<JSONObject> {
        val payload = linkPayload(baseUrl, pin).put("command", command)
        if (args != null) payload.put("args", args)
        return dispatchRaw("link_command", payload).map { it as? JSONObject ?: JSONObject() }
    }

    fun linkHandoffPull(baseUrl: String, pin: String?): Result<HandoffPullResult> {
        return dispatchRaw("link_handoff_pull", linkPayload(baseUrl, pin)).map { raw ->
            val obj = raw as? JSONObject ?: throw RuntimeException("Empty handoff response")
            val topStream = if (obj.isNull("stream_url")) null else obj.optString("stream_url")
            val topArt = if (obj.isNull("artwork_url")) null else obj.optString("artwork_url")
            val activeTrack = obj.optJSONObject("track")?.let { parseHandoffTrack(it, topStream, topArt) }
            val qArr = obj.optJSONArray("queue") ?: JSONArray()
            val queue = buildList {
                for (i in 0 until qArr.length()) {
                    val item = qArr.optJSONObject(i) ?: continue
                    val parsed = parseHandoffTrack(item, null, null)
                    if (parsed != null) add(parsed)
                }
            }
            HandoffPullResult(
                track = activeTrack,
                positionMs = obj.optLong("position_ms", 0L),
                queue = queue,
                playing = obj.optBoolean("playing", true)
            )
        }
    }

    fun linkHandoffPush(
        baseUrl: String,
        pin: String?,
        track: Track,
        positionMs: Long,
        play: Boolean = true
    ): Result<JSONObject> {
        val payload = linkPayload(baseUrl, pin)
            .put("track_id", track.id)
            .put("title", track.title)
            .put("artist", track.artist)
            .put("position_ms", positionMs)
            .put("play", play)
        return dispatchRaw("link_handoff_push", payload).map { it as? JSONObject ?: JSONObject() }
    }

    // --- Real Accounts & Scrobbling ---

    fun accountsStatus(): AccountsStatus {
        val obj = dispatchRaw("accounts_status").getOrNull() as? JSONObject ?: return AccountsStatus()
        return AccountsStatus(
            listenbrainzConnected = obj.optBoolean("listenbrainz_connected", false),
            listenbrainzUsername = obj.optString("listenbrainz_username"),
            lastfmHasApiKeys = obj.optBoolean("lastfm_has_api_keys", false),
            lastfmConnected = obj.optBoolean("lastfm_connected", false),
            lastfmUsername = obj.optString("lastfm_username"),
            spotifyConnected = obj.optBoolean("spotify_connected", false),
            spotifyUsername = obj.optString("spotify_username"),
            spotifyAutoUpdatePlaylists = obj.optBoolean("spotify_auto_update_playlists", false),
            spotifySyncLikes = obj.optBoolean("spotify_sync_likes", false),
            ytmConnected = obj.optBoolean("ytm_connected", false),
            ytmUsername = obj.optString("ytm_username")
        )
    }

    fun lbConnect(token: String): Result<String> =
        dispatchRaw("lb_connect", JSONObject().put("token", token)).map {
            (it as? JSONObject)?.optString("username").orEmpty()
        }

    fun lbDisconnect(): Result<Unit> = dispatchRaw("lb_disconnect").map { }

    fun lastfmSaveKeys(apiKey: String, sharedSecret: String): Result<Unit> =
        dispatchRaw(
            "lastfm_save_keys",
            JSONObject().put("api_key", apiKey).put("shared_secret", sharedSecret)
        ).map { }

    fun lastfmRequestToken(): Result<Pair<String, String>> =
        dispatchRaw("lastfm_request_token").map { raw ->
            val obj = raw as? JSONObject ?: throw RuntimeException("Invalid Last.fm response")
            obj.optString("token") to obj.optString("auth_url")
        }

    fun lastfmExchangeSession(token: String? = null): Result<String> {
        val p = JSONObject()
        if (!token.isNullOrBlank()) p.put("token", token)
        return dispatchRaw("lastfm_exchange_session", p).map {
            (it as? JSONObject)?.optString("username").orEmpty()
        }
    }

    fun lastfmDisconnect(): Result<Unit> = dispatchRaw("lastfm_disconnect").map { }

    fun spotifySaveSession(
        cookie: String,
        username: String? = null,
        autoUpdatePlaylists: Boolean? = null,
        syncLikes: Boolean? = null
    ): Result<Unit> {
        val p = JSONObject().put("cookie", cookie)
        if (!username.isNullOrBlank()) p.put("username", username)
        if (autoUpdatePlaylists != null) p.put("auto_update_playlists", autoUpdatePlaylists)
        if (syncLikes != null) p.put("sync_likes", syncLikes)
        return dispatchRaw("spotify_save_session", p).map { }
    }

    fun spotifyUpdateFlags(autoUpdatePlaylists: Boolean?, syncLikes: Boolean?): Result<Unit> {
        val p = JSONObject()
        if (autoUpdatePlaylists != null) p.put("auto_update_playlists", autoUpdatePlaylists)
        if (syncLikes != null) p.put("sync_likes", syncLikes)
        return dispatchRaw("spotify_update_flags", p).map { }
    }

    fun spotifyDisconnect(): Result<Unit> = dispatchRaw("spotify_disconnect").map { }

    fun ytmSaveSession(
        cookiesJson: String,
        visitorData: String? = null,
        clientVersion: String? = null,
        username: String? = null
    ): Result<Unit> {
        val p = JSONObject().put("cookies_json", cookiesJson)
        if (!visitorData.isNullOrBlank()) p.put("visitor_data", visitorData)
        if (!clientVersion.isNullOrBlank()) p.put("client_version", clientVersion)
        if (!username.isNullOrBlank()) p.put("username", username)
        return dispatchRaw("ytm_save_session", p).map { }
    }

    fun ytmDisconnect(): Result<Unit> = dispatchRaw("ytm_disconnect").map { }

    fun scrobbleEvent(track: Track, nowPlaying: Boolean) {
        if (track.title.isBlank() || track.artist.isBlank()) return
        dispatchRaw(
            "scrobble_event",
            JSONObject()
                .put("title", track.title)
                .put("artist", track.artist)
                .put("album", track.album)
                .put("duration_ms", track.durationMs)
                .put("now_playing", nowPlaying)
        )
    }

    // --- Online Sources, HTTP Add-ons, Network Servers & Radio ---

    fun sourcesGetConfig(): OnlineSourceConfig {
        val obj = dispatchRaw("sources_get_config").getOrNull() as? JSONObject ?: return OnlineSourceConfig()
        val prioArr = obj.optJSONArray("source_priority")
        val prio = if (prioArr != null) {
            (0 until prioArr.length()).mapNotNull { prioArr.optString(it).takeIf { s -> s.isNotBlank() } }
        } else listOf("kouzu", "monochrome", "soundcloud", "ytm")
        return OnlineSourceConfig(
            kouzuEnabled = obj.optBoolean("kouzu_enabled", false),
            kouzuHasKey = obj.optBoolean("kouzu_has_key", false),
            monochromeEnabled = obj.optBoolean("monochrome_enabled", false),
            soundcloudEnabled = obj.optBoolean("soundcloud_enabled", true),
            ytmCatalogueEnabled = obj.optBoolean("ytm_catalogue_enabled", true),
            globalCatalogue = obj.optString("global_catalogue", "ytm"),
            sourcePriority = prio
        )
    }

    fun sourcesUpdateConfig(
        kouzuEnabled: Boolean? = null,
        monochromeEnabled: Boolean? = null,
        soundcloudEnabled: Boolean? = null,
        ytmCatalogueEnabled: Boolean? = null,
        globalCatalogue: String? = null,
        sourcePriority: List<String>? = null
    ): Result<OnlineSourceConfig> {
        val p = JSONObject()
        if (kouzuEnabled != null) p.put("kouzu_enabled", kouzuEnabled)
        if (monochromeEnabled != null) p.put("monochrome_enabled", monochromeEnabled)
        if (soundcloudEnabled != null) p.put("soundcloud_enabled", soundcloudEnabled)
        if (ytmCatalogueEnabled != null) p.put("ytm_catalogue_enabled", ytmCatalogueEnabled)
        if (globalCatalogue != null) p.put("global_catalogue", globalCatalogue)
        if (sourcePriority != null) p.put("source_priority", JSONArray(sourcePriority))
        return dispatchRaw("sources_update_config", p).map {
            sourcesGetConfig()
        }
    }

    fun kouzuSetKey(apiKey: String): Result<Boolean> =
        dispatchRaw("kouzu_set_key", JSONObject().put("api_key", apiKey)).map {
            (it as? JSONObject)?.optBoolean("has_key", false) ?: false
        }

    fun kouzuCheckUsage(): Result<JSONObject> =
        dispatchRaw("kouzu_check_usage").map { it as? JSONObject ?: JSONObject() }

    fun httpAddonsList(): List<HttpAddon> {
        val arr = dispatchRaw("http_addons_list").getOrNull() as? JSONArray ?: return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                add(parseHttpAddon(o))
            }
        }
    }

    fun httpAddonAdd(url: String, signingKey: String): Result<HttpAddon> =
        dispatchRaw("http_addon_add", JSONObject().put("url", url).put("signing_key", signingKey)).map {
            parseHttpAddon(it as? JSONObject ?: throw RuntimeException("Invalid add-on response"))
        }

    fun httpAddonToggle(id: String, enabled: Boolean): Result<Unit> =
        dispatchRaw("http_addon_toggle", JSONObject().put("id", id).put("enabled", enabled)).map { }

    fun httpAddonDelete(id: String): Result<Unit> =
        dispatchRaw("http_addon_delete", JSONObject().put("id", id)).map { }

    fun onlineSearchAll(query: String, limit: Int = 15, source: String? = null): OnlineSearchResult {
        val p = JSONObject().put("query", query).put("limit", limit)
        if (!source.isNullOrBlank()) p.put("source", source)
        val obj = dispatchRaw("online_search_all", p).getOrNull() as? JSONObject
            ?: return OnlineSearchResult(emptyList(), emptyMap())
        val tracksArr = obj.optJSONArray("tracks") ?: JSONArray()
        val tracks = buildList {
            for (i in 0 until tracksArr.length()) {
                val t = tracksArr.optJSONObject(i) ?: continue
                val headersObj = t.optJSONObject("headers")
                val headers = buildMap<String, String> {
                    headersObj?.keys()?.forEach { k -> put(k, headersObj.optString(k)) }
                }
                add(
                    OnlineTrack(
                        id = t.optString("id"),
                        title = t.optString("title"),
                        artist = t.optString("artist"),
                        album = t.optString("album"),
                        durationMs = t.optLong("duration_ms", 0L),
                        artworkUrl = if (t.isNull("artwork_url")) null else t.optString("artwork_url").takeIf { it.isNotBlank() },
                        streamUrl = t.optString("stream_url"),
                        headers = headers,
                        sourceId = t.optString("source_id"),
                        sourceName = t.optString("source_name"),
                        codec = t.optString("codec"),
                        quality = t.optString("quality"),
                        needsStreamResolve = t.optBoolean("needs_stream_resolve", false)
                    )
                )
            }
        }
        val errorsObj = obj.optJSONObject("errors")
        val errors = buildMap<String, String> {
            errorsObj?.keys()?.forEach { k -> put(k, errorsObj.optString(k)) }
        }
        return OnlineSearchResult(tracks, errors)
    }

    fun soundcloudResolveStream(transcodingUrl: String): Result<String> =
        dispatchRaw("soundcloud_resolve_stream", JSONObject().put("transcoding_url", transcodingUrl)).map {
            (it as? JSONObject)?.optString("stream_url").orEmpty()
        }

    fun ytmGetSession(): JSONObject =
        dispatchRaw("ytm_get_session").getOrNull() as? JSONObject ?: JSONObject()

    fun ytmResolveStream(videoId: String, preferMp4Only: Boolean = false): Result<JSONObject> =
        dispatchRaw(
            "ytm_resolve_stream",
            JSONObject().put("video_id", videoId).put("prefer_mp4_only", preferMp4Only)
        ).map { it as? JSONObject ?: JSONObject() }

    fun soundcloudResolveTrack(trackId: String, transcodingUrl: String? = null, allowOggHls: Boolean = true): Result<JSONObject> {
        val p = JSONObject()
            .put("track_id", trackId)
            .put("allow_ogg_hls", allowOggHls)
        if (!transcodingUrl.isNullOrBlank()) p.put("transcoding_url", transcodingUrl)
        return dispatchRaw("soundcloud_resolve_track", p).map { it as? JSONObject ?: JSONObject() }
    }

    fun kouzuResolveStream(videoId: String, preferSaver: Boolean = false): Result<JSONObject> =
        dispatchRaw(
            "kouzu_resolve_stream",
            JSONObject().put("video_id", videoId).put("prefer_saver", preferSaver)
        ).map { it as? JSONObject ?: JSONObject() }

    fun monochromeResolveStream(trackId: String): Result<JSONObject> =
        dispatchRaw("monochrome_resolve_stream", JSONObject().put("track_id", trackId))
            .map { it as? JSONObject ?: JSONObject() }

    fun httpAddonResolveStream(addonId: String, trackId: String, cacheDir: String? = null): Result<JSONObject> {
        val p = JSONObject().put("addon_id", addonId).put("track_id", trackId)
        if (!cacheDir.isNullOrBlank()) p.put("cache_dir", cacheDir)
        return dispatchRaw("http_addon_resolve_stream", p).map { it as? JSONObject ?: JSONObject() }
    }

    fun networkServersList(): List<NetworkServer> {
        val arr = dispatchRaw("network_servers_list").getOrNull() as? JSONArray ?: return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                add(parseNetworkServer(o))
            }
        }
    }

    fun networkServerSave(
        id: String? = null,
        label: String,
        protocol: String,
        baseUrl: String,
        username: String,
        password: String
    ): Result<NetworkServer> {
        val p = JSONObject()
            .put("label", label)
            .put("protocol", protocol)
            .put("base_url", baseUrl)
            .put("username", username)
            .put("password", password)
        if (!id.isNullOrBlank()) p.put("id", id)
        return dispatchRaw("network_server_save", p).map {
            parseNetworkServer(it as? JSONObject ?: throw RuntimeException("Invalid server response"))
        }
    }

    fun networkServerTest(id: String): Result<Boolean> =
        dispatchRaw("network_server_test", JSONObject().put("id", id)).map {
            (it as? JSONObject)?.optBoolean("ok", false) ?: false
        }

    fun networkServerSync(id: String): Result<Int> =
        dispatchRaw("network_server_sync", JSONObject().put("id", id)).map {
            (it as? JSONObject)?.optInt("synced", 0) ?: 0
        }

    fun networkServerDelete(id: String): Result<Unit> =
        dispatchRaw("network_server_delete", JSONObject().put("id", id)).map { }

    fun radioSearch(
        query: String,
        limit: Int = 60,
        countryCode: String = "",
        tag: String = "",
        offset: Int = 0,
        losslessOnly: Boolean = false
    ): List<RadioStation> {
        val p = JSONObject()
            .put("query", query)
            .put("limit", limit)
            .put("country_code", countryCode)
            .put("tag", tag)
            .put("offset", offset)
            .put("lossless_only", losslessOnly)
        val arr = dispatchRaw("radio_search", p).getOrNull() as? JSONArray
            ?: return emptyList()
        return parseRadioArray(arr)
    }

    fun radioNowPlaying(url: String, icyTitle: String? = null): RadioNowPlaying? {
        val p = JSONObject().put("url", url)
        if (!icyTitle.isNullOrBlank()) p.put("icy_title", icyTitle)
        val o = dispatchRaw("radio_now_playing", p).getOrNull() as? JSONObject ?: return null
        val title = o.optString("title")
        if (title.isBlank()) return null
        return RadioNowPlaying(
            artist = o.optString("artist"),
            title = title,
            display = o.optString("display", title),
            artworkUrl = if (o.isNull("artwork_url")) null else o.optString("artwork_url").takeIf { it.isNotBlank() }
        )
    }

    fun discoveryFetch(
        provider: String,
        forceRefresh: Boolean = false,
        spotifyAccessToken: String? = null,
        spotifyClientToken: String? = null,
        spotifyHashes: JSONObject? = null
    ): DiscoveryFeed {
        val p = JSONObject()
            .put("provider", provider)
            .put("force_refresh", forceRefresh)
        if (!spotifyAccessToken.isNullOrBlank()) p.put("spotify_access_token", spotifyAccessToken)
        if (!spotifyClientToken.isNullOrBlank()) p.put("spotify_client_token", spotifyClientToken)
        if (spotifyHashes != null) p.put("spotify_hashes", spotifyHashes)
        val o = dispatchRaw("discovery_fetch", p).getOrNull() as? JSONObject
            ?: return DiscoveryFeed(provider, "", emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), "Discovery request failed")
        fun parseTracks(arr: JSONArray?): List<DiscoveryTrack> = buildList {
            if (arr == null) return@buildList
            for (i in 0 until arr.length()) {
                val t = arr.optJSONObject(i) ?: continue
                add(
                    DiscoveryTrack(
                        id = t.optString("id"),
                        title = t.optString("title"),
                        artist = t.optString("artist"),
                        album = t.optString("album"),
                        durationMs = t.optLong("duration_ms", 0L),
                        artworkUrl = if (t.isNull("artwork_url")) null else t.optString("artwork_url").takeIf { it.isNotBlank() },
                        videoId = if (t.isNull("video_id")) null else t.optString("video_id").takeIf { it.isNotBlank() },
                        sourceProvider = t.optString("source_provider", provider)
                    )
                )
            }
        }
        val mixes = buildList {
            val arr = o.optJSONArray("mixes") ?: JSONArray()
            for (i in 0 until arr.length()) {
                val m = arr.optJSONObject(i) ?: continue
                add(
                    DiscoveryShelf(
                        id = m.optString("id"),
                        title = m.optString("title"),
                        subtitle = m.optString("subtitle"),
                        artworkUrl = if (m.isNull("artwork_url")) null else m.optString("artwork_url").takeIf { it.isNotBlank() },
                        tracks = parseTracks(m.optJSONArray("tracks"))
                    )
                )
            }
        }
        val artists = buildList {
            val arr = o.optJSONArray("artists") ?: JSONArray()
            for (i in 0 until arr.length()) {
                val a = arr.optJSONObject(i) ?: continue
                add(
                    DiscoveryArtist(
                        name = a.optString("name"),
                        subtitle = a.optString("subtitle"),
                        artworkUrl = if (a.isNull("artwork_url")) null else a.optString("artwork_url").takeIf { it.isNotBlank() }
                    )
                )
            }
        }
        val albums = buildList {
            val arr = o.optJSONArray("albums") ?: JSONArray()
            for (i in 0 until arr.length()) {
                val al = arr.optJSONObject(i) ?: continue
                add(
                    DiscoveryAlbum(
                        title = al.optString("title"),
                        artist = al.optString("artist"),
                        artworkUrl = if (al.isNull("artwork_url")) null else al.optString("artwork_url").takeIf { it.isNotBlank() },
                        year = if (al.isNull("year")) null else al.optInt("year")
                    )
                )
            }
        }
        return DiscoveryFeed(
            provider = o.optString("provider", provider),
            username = o.optString("username"),
            mixes = mixes,
            freshFinds = parseTracks(o.optJSONArray("fresh_finds")),
            quickPicks = parseTracks(o.optJSONArray("quick_picks")),
            artists = artists,
            albums = albums,
            error = if (o.isNull("error")) null else o.optString("error").takeIf { it.isNotBlank() }
        )
    }

    fun motionCoverResolve(
        title: String,
        artist: String,
        album: String,
        spotifyAccessToken: String? = null,
        spotifyClientToken: String? = null,
        spotifyCanvasHash: String? = null,
        spotifySearchHash: String? = null,
        offlineDir: String? = null
    ): MotionCoverResult? {
        val p = JSONObject()
            .put("title", title)
            .put("artist", artist)
            .put("album", album)
        if (!spotifyAccessToken.isNullOrBlank()) p.put("spotify_access_token", spotifyAccessToken)
        if (!spotifyClientToken.isNullOrBlank()) p.put("spotify_client_token", spotifyClientToken)
        if (!spotifyCanvasHash.isNullOrBlank()) p.put("spotify_canvas_hash", spotifyCanvasHash)
        if (!spotifySearchHash.isNullOrBlank()) p.put("spotify_search_hash", spotifySearchHash)
        if (!offlineDir.isNullOrBlank()) p.put("offline_dir", offlineDir)
        val o = dispatchRaw("motion_cover_resolve", p).getOrNull() as? JSONObject ?: return null
        val url = o.optString("url")
        if (url.isBlank()) return null
        return MotionCoverResult(
            url = url,
            verticalUrl = if (o.isNull("vertical_url")) null else o.optString("vertical_url").takeIf { it.isNotBlank() },
            source = o.optString("source", "apple"),
            isSpotifyCanvas = o.optBoolean("is_spotify_canvas", false),
            isHls = o.optBoolean("is_hls", url.contains(".m3u8"))
        )
    }

    fun artistPortraitResolve(artist: String): String? {
        if (artist.isBlank()) return null
        val o = dispatchRaw("artist_portrait_resolve", JSONObject().put("artist", artist)).getOrNull() as? JSONObject
            ?: return null
        return if (o.isNull("url")) null else o.optString("url").takeIf { it.isNotBlank() }
    }

    fun playHistoryList(limit: Int = 500, offset: Int = 0): List<PlayHistoryEntry> {
        val arr = dispatchRaw("play_history_list", JSONObject().put("limit", limit).put("offset", offset))
            .getOrNull() as? JSONArray ?: return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                add(
                    PlayHistoryEntry(
                        id = o.optLong("id"),
                        trackId = o.optString("track_id"),
                        title = o.optString("title"),
                        artist = o.optString("artist"),
                        album = o.optString("album"),
                        artworkUri = if (o.isNull("artwork_uri")) null else o.optString("artwork_uri").takeIf { it.isNotBlank() },
                        durationPlayedMs = o.optLong("duration_played_ms"),
                        playedAt = o.optLong("played_at")
                    )
                )
            }
        }
    }

    fun importPlayHistory(entries: JSONArray): Int {
        if (entries.length() == 0) return 0
        val o = dispatchRaw("import_play_history", JSONObject().put("entries", entries)).getOrNull() as? JSONObject
            ?: return 0
        return o.optInt("imported", 0)
    }

    fun importFlutterIsar(path: String): Int {
        val o = dispatchRaw("import_flutter_isar", JSONObject().put("path", path)).getOrNull() as? JSONObject
            ?: return 0
        return o.optInt("history_imported", 0)
    }

    fun importFlutterPlaylists(
        playlistsJson: String,
        isarPath: String? = null,
        backupSongsJson: String? = null
    ): Int {
        val payload = JSONObject().put("playlists_json", playlistsJson)
        if (!isarPath.isNullOrBlank()) payload.put("isar_path", isarPath)
        if (!backupSongsJson.isNullOrBlank()) payload.put("backup_songs_json", backupSongsJson)
        val o = dispatchRaw("import_flutter_playlists", payload).getOrNull() as? JSONObject ?: return 0
        return o.optInt("tracks_linked", 0)
    }

    fun importFlutterMotionCache(offlineDir: String): Int {
        val o = dispatchRaw("import_flutter_motion_cache", JSONObject().put("offline_dir", offlineDir)).getOrNull() as? JSONObject
            ?: return 0
        return o.optInt("imported", 0)
    }

    fun radioFavoritesList(): List<RadioStation> {
        val arr = dispatchRaw("radio_favorites_list").getOrNull() as? JSONArray ?: return emptyList()
        return parseRadioArray(arr)
    }

    fun radioFavoriteToggle(station: RadioStation): List<RadioStation> {
        val obj = JSONObject()
            .put("id", station.id)
            .put("name", station.name)
            .put("url", station.url)
            .put("codec", station.codec)
            .put("bitrate_kbps", station.bitrateKbps)
            .put("country", station.country)
            .put("country_code", station.countryCode)
            .put("tags", station.tags)
            .put("favicon", station.favicon ?: JSONObject.NULL)
            .put("is_lossless", station.isLossless)
        val arr = dispatchRaw("radio_favorite_toggle", JSONObject().put("station", obj)).getOrNull() as? JSONArray
            ?: return emptyList()
        return parseRadioArray(arr)
    }

    private fun parseRadioArray(arr: JSONArray): List<RadioStation> = buildList {
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            add(
                RadioStation(
                    id = o.optString("id"),
                    name = o.optString("name"),
                    url = o.optString("url"),
                    codec = o.optString("codec"),
                    bitrateKbps = o.optInt("bitrate_kbps", 0),
                    country = o.optString("country"),
                    tags = o.optString("tags"),
                    favicon = if (o.isNull("favicon")) null else o.optString("favicon").takeIf { it.isNotBlank() },
                    countryCode = o.optString("country_code"),
                    isLossless = o.optBoolean("is_lossless", false)
                )
            )
        }
    }

    private fun parseHttpAddon(o: JSONObject) = HttpAddon(
        id = o.optString("id"),
        label = o.optString("label"),
        endpoint = o.optString("endpoint"),
        manifestUrl = if (o.isNull("manifest_url")) null else o.optString("manifest_url").takeIf { it.isNotBlank() },
        signingKey = o.optString("signing_key"),
        enabled = o.optBoolean("enabled", true),
        createdAt = o.optLong("created_at", 0L)
    )

    private fun parseNetworkServer(o: JSONObject) = NetworkServer(
        id = o.optString("id"),
        label = o.optString("label"),
        protocol = o.optString("protocol"),
        baseUrl = o.optString("base_url"),
        username = o.optString("username"),
        hasCredentials = o.optBoolean("has_credentials", false),
        lastSyncedAt = if (o.isNull("last_synced_at")) null else o.optLong("last_synced_at"),
        trackCount = o.optLong("track_count", 0L),
        createdAt = o.optLong("created_at", 0L)
    )

    // --- Sonos & DLNA/UPnP Casting + Embedded LAN HTTP Server ---

    fun castDlnaDiscover(timeoutMs: Long = 3500L): List<CastDevice> {
        val arr = dispatchRaw("cast_dlna_discover", JSONObject().put("timeout_ms", timeoutMs)).getOrNull() as? JSONArray
            ?: return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                add(parseCastDevice(o))
            }
        }
    }

    fun castDlnaResolveCoordinator(device: CastDevice): CastDevice {
        val res = dispatchRaw("cast_dlna_resolve_coordinator", JSONObject().put("device", castDeviceToJson(device))).getOrNull() as? JSONObject
        return if (res != null) parseCastDevice(res) else device
    }

    fun castServerPublishFile(filePath: String, filename: String, contentType: String): Result<String> =
        dispatchRaw(
            "cast_server_publish_file",
            JSONObject().put("file_path", filePath).put("filename", filename).put("content_type", contentType)
        ).map { (it as? JSONObject)?.optString("url").orEmpty() }

    fun castServerPublishRelay(remoteUrl: String, filename: String, headers: Map<String, String>, contentType: String): Result<String> {
        val h = JSONObject()
        headers.forEach { (k, v) -> h.put(k, v) }
        return dispatchRaw(
            "cast_server_publish_relay",
            JSONObject().put("remote_url", remoteUrl).put("filename", filename).put("headers", h).put("content_type", contentType)
        ).map { (it as? JSONObject)?.optString("url").orEmpty() }
    }

    fun castDlnaLoad(
        controlUrl: String,
        mediaUrl: String,
        title: String,
        artist: String,
        album: String,
        artworkUrl: String?,
        contentType: String,
        isSonos: Boolean,
        autoplay: Boolean = true
    ): Result<Unit> = dispatchRaw(
        "cast_dlna_load",
        JSONObject()
            .put("control_url", controlUrl)
            .put("media_url", mediaUrl)
            .put("title", title)
            .put("artist", artist)
            .put("album", album)
            .put("artwork_url", artworkUrl ?: JSONObject.NULL)
            .put("content_type", contentType)
            .put("is_sonos", isSonos)
            .put("autoplay", autoplay)
    ).map { }

    fun castDlnaPlay(controlUrl: String): Result<Unit> =
        dispatchRaw("cast_dlna_play", JSONObject().put("control_url", controlUrl)).map { }

    fun castDlnaPause(controlUrl: String): Result<Unit> =
        dispatchRaw("cast_dlna_pause", JSONObject().put("control_url", controlUrl)).map { }

    fun castDlnaStop(controlUrl: String): Result<Unit> =
        dispatchRaw("cast_dlna_stop", JSONObject().put("control_url", controlUrl)).map { }

    fun castDlnaSeek(controlUrl: String, positionMs: Long): Result<Unit> =
        dispatchRaw("cast_dlna_seek", JSONObject().put("control_url", controlUrl).put("position_ms", positionMs)).map { }

    fun castDlnaGetPosition(controlUrl: String): JSONObject? =
        dispatchRaw("cast_dlna_get_position", JSONObject().put("control_url", controlUrl)).getOrNull() as? JSONObject

    fun castDlnaGetVolume(renderingControlUrl: String?, groupRenderingControlUrl: String?): Double? {
        val p = JSONObject()
        if (!renderingControlUrl.isNullOrBlank()) p.put("rendering_control_url", renderingControlUrl)
        if (!groupRenderingControlUrl.isNullOrBlank()) p.put("group_rendering_control_url", groupRenderingControlUrl)
        val obj = dispatchRaw("cast_dlna_get_volume", p).getOrNull() as? JSONObject ?: return null
        return if (obj.isNull("volume")) null else obj.optDouble("volume")
    }

    fun castDlnaSetVolume(renderingControlUrl: String?, groupRenderingControlUrl: String?, volume: Double): Result<Unit> {
        val p = JSONObject().put("volume", volume)
        if (!renderingControlUrl.isNullOrBlank()) p.put("rendering_control_url", renderingControlUrl)
        if (!groupRenderingControlUrl.isNullOrBlank()) p.put("group_rendering_control_url", groupRenderingControlUrl)
        return dispatchRaw("cast_dlna_set_volume", p).map { }
    }

    private fun parseCastDevice(o: JSONObject) = CastDevice(
        id = o.optString("id"),
        name = o.optString("name"),
        backend = o.optString("backend", "dlna"),
        isSonos = o.optBoolean("is_sonos", false),
        locationUrl = if (o.isNull("location_url")) null else o.optString("location_url").takeIf { it.isNotBlank() },
        controlUrl = if (o.isNull("control_url")) null else o.optString("control_url").takeIf { it.isNotBlank() },
        renderingControlUrl = if (o.isNull("rendering_control_url")) null else o.optString("rendering_control_url").takeIf { it.isNotBlank() },
        topologyControlUrl = if (o.isNull("topology_control_url")) null else o.optString("topology_control_url").takeIf { it.isNotBlank() },
        groupRenderingControlUrl = if (o.isNull("group_rendering_control_url")) null else o.optString("group_rendering_control_url").takeIf { it.isNotBlank() }
    )

    private fun castDeviceToJson(d: CastDevice) = JSONObject()
        .put("id", d.id)
        .put("name", d.name)
        .put("backend", d.backend)
        .put("is_sonos", d.isSonos)
        .put("location_url", d.locationUrl ?: JSONObject.NULL)
        .put("control_url", d.controlUrl ?: JSONObject.NULL)
        .put("rendering_control_url", d.renderingControlUrl ?: JSONObject.NULL)
        .put("topology_control_url", d.topologyControlUrl ?: JSONObject.NULL)
        .put("group_rendering_control_url", d.groupRenderingControlUrl ?: JSONObject.NULL)

    private fun linkPayload(baseUrl: String, pin: String?): JSONObject {
        val p = JSONObject().put("base_url", baseUrl)
        if (!pin.isNullOrBlank()) p.put("pin", pin.trim())
        return p
    }

    private fun parseHandoffTrack(obj: JSONObject, fallbackStream: String?, fallbackArt: String?): Track? {
        val stream = (if (obj.isNull("stream_url")) null else obj.optString("stream_url"))
            ?.takeIf { it.isNotBlank() } ?: fallbackStream ?: return null
        val art = (if (obj.isNull("artwork_url")) null else obj.optString("artwork_url"))
            ?.takeIf { it.isNotBlank() } ?: fallbackArt
        val codec = obj.optString("codec").ifBlank { obj.optString("quality", "audio") }.ifBlank { "audio" }.lowercase()
        val id = obj.optString("id").ifBlank { obj.optString("track_id") }.ifBlank { stream }
        val durationMs = if (obj.has("duration_ms") && !obj.isNull("duration_ms")) {
            obj.optLong("duration_ms", 0L)
        } else if (obj.has("duration_secs") && !obj.isNull("duration_secs")) {
            (obj.optDouble("duration_secs", 0.0) * 1000.0).toLong()
        } else {
            0L
        }
        return Track(
            id = id,
            title = obj.optString("title", "Unknown Track"),
            artist = obj.optString("artist", "Unknown Artist"),
            album = obj.optString("album", "Desktop Handoff"),
            durationMs = durationMs.coerceAtLeast(0L),
            uri = stream,
            artworkUri = art,
            codec = codec,
            sampleRateHz = if (obj.isNull("sample_rate_hz")) null else obj.optInt("sample_rate_hz"),
            bitDepth = if (obj.isNull("bit_depth")) null else obj.optInt("bit_depth"),
            bitrateKbps = if (obj.isNull("bitrate_kbps")) null else obj.optInt("bitrate_kbps"),
            qualityTier = if (codec in listOf("flac", "alac", "wav", "aiff", "dsf")) "Lossless" else "High",
            isRemoteStream = true
        )
    }

    private fun parseTrackArray(arr: JSONArray): List<Track> = buildList {
        for (i in 0 until arr.length()) {
            val t = arr.optJSONObject(i) ?: continue
            add(
                Track(
                    id = t.optString("id"),
                    title = t.optString("title"),
                    artist = t.optString("artist"),
                    album = t.optString("album"),
                    genre = t.optString("genre"),
                    durationMs = t.optLong("duration_ms"),
                    uri = t.optString("uri"),
                    artworkUri = if (t.isNull("artwork_uri")) null else t.optString("artwork_uri"),
                    codec = t.optString("codec", "audio"),
                    sampleRateHz = if (t.isNull("sample_rate_hz")) null else t.optInt("sample_rate_hz"),
                    bitDepth = if (t.isNull("bit_depth")) null else t.optInt("bit_depth"),
                    bitrateKbps = if (t.isNull("bitrate_kbps")) null else t.optInt("bitrate_kbps"),
                    qualityTier = t.optString("quality_tier", "Standard"),
                    liked = t.optBoolean("liked", false),
                    playCount = t.optLong("play_count", 0L),
                    lastPlayedAt = if (t.isNull("last_played_at")) null else t.optLong("last_played_at"),
                    addedAt = t.optLong("added_at", 0L),
                    folderPath = t.optString("folder_path", "").ifBlank { "Music" },
                    year = t.optInt("year", 0)
                )
            )
        }
    }

    private fun parseLyricsDoc(obj: JSONObject): LyricsDocument {
        val linesArr = obj.optJSONArray("lines") ?: JSONArray()
        val lines = buildList {
            for (i in 0 until linesArr.length()) {
                val l = linesArr.optJSONObject(i) ?: continue
                val wArr = l.optJSONArray("words") ?: JSONArray()
                val words = buildList {
                    for (j in 0 until wArr.length()) {
                        val w = wArr.optJSONObject(j) ?: continue
                        add(
                            LyricsWord(
                                startMs = w.optLong("start_ms"),
                                endMs = if (w.isNull("end_ms")) null else w.optLong("end_ms"),
                                text = w.optString("text")
                            )
                        )
                    }
                }
                val bwArr = l.optJSONArray("background_words") ?: JSONArray()
                val bgWords = buildList {
                    for (j in 0 until bwArr.length()) {
                        val w = bwArr.optJSONObject(j) ?: continue
                        add(
                            LyricsWord(
                                startMs = w.optLong("start_ms"),
                                endMs = if (w.isNull("end_ms")) null else w.optLong("end_ms"),
                                text = w.optString("text")
                            )
                        )
                    }
                }
                val bgText = if (l.isNull("background_text")) null else l.optString("background_text").takeIf { it.isNotBlank() }
                add(
                    LyricsLine(
                        startMs = l.optLong("start_ms"),
                        endMs = if (l.isNull("end_ms")) null else l.optLong("end_ms"),
                        text = l.optString("text"),
                        words = words,
                        isBacking = l.optBoolean("is_backing", false),
                        isGap = l.optBoolean("is_gap", false),
                        endStated = l.optBoolean("end_stated", false),
                        backgroundText = bgText,
                        backgroundWords = bgWords
                    )
                )
            }
        }
        return LyricsDocument(
            provider = obj.optString("provider", "local"),
            format = obj.optString("format", "plain"),
            synced = obj.optBoolean("synced", false),
            wordSynced = obj.optBoolean("word_synced", false),
            lines = lines,
            plainText = obj.optString("plain_text", "")
        )
    }
}
