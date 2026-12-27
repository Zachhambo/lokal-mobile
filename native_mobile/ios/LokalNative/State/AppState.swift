import Combine
import Foundation
import SwiftUI
import UIKit

struct MediaBatchScanState {
    var running: Bool = false
    var done: Int = 0
    var total: Int = 0
    var found: Int = 0
    var status: String? = nil
}

@MainActor
final class PlaybackClock: ObservableObject {
    @Published var positionMs: Int64 = 0
    var positionAnchorDate: Date = Date()
    @Published var durationMs: Int64 = 0
    @Published var activeLyricLineIndex: Int? = nil
}

@MainActor
final class AppState: ObservableObject {
    private nonisolated let core = LokalCoreBridge.shared
    private let engine = AudioEngine()
    private nonisolated let bgQueue = DispatchQueue(label: "app.lokal.native.core", qos: .userInitiated)
    let clock = PlaybackClock()

    // Library
    @Published var tracks: [Track] = [] {
        didSet { rebuildCoverFlowAlbums() }
    }
    @Published var filteredTracks: [Track] = []
    @Published var searchQuery: String = ""
    @Published var recentlyPlayed: [Track] = []
    @Published var smartMixes: [SmartMix] = []
    @Published var playlists: [PlaylistModel] = []
    @Published var recap: RecapStats = .empty
    @Published var recapSummary: RecapSummary = .empty
    @Published var profileName: String = "Listener"
    @Published var followedArtists: Set<String> = []
    @Published var savedOnlineAlbums: [OnlineCatalogueAlbum] = []
    @Published var isScanning: Bool = false
    @Published var scanStatus: String? = nil

    // Playback
    @Published var queue: [Track] = []
    @Published var currentIndex: Int = -1
    @Published var currentTrack: Track? = nil
    @Published var playingFrom: String = "Library"
    @Published var isPlaying: Bool = false
    var positionMs: Int64 {
        get { clock.positionMs }
        set { clock.positionMs = newValue }
    }
    var positionAnchorDate: Date {
        get { clock.positionAnchorDate }
        set { clock.positionAnchorDate = newValue }
    }
    @Published var durationMs: Int64 = 0 {
        didSet {
            if clock.durationMs != durationMs {
                clock.durationMs = durationMs
            }
        }
    }
    @Published var shuffleEnabled: Bool = false
    @Published var shuffleStatusMessage: String? = nil
    @Published var repeatMode: RepeatMode = .off
    @Published var playbackSpeed: Float = 1.0
    @Published var volume: Float = 0.85
    @Published var sleepTimerRemainingSec: Int? = nil
    @Published var showNowPlayingSheet: Bool = false
    @Published var artworkStyle: PlayerArtworkStyle = .cover
    @Published var activeOutputDeviceName: String = "Speaker"
    @Published var activeOutputIconName: String = "speaker.wave.2.fill"

    var hasSyncedLyrics: Bool {
        guard let doc = lyricsDocument else { return false }
        return doc.synced && !doc.lines.isEmpty
    }

    @Published var coverFlowSeed: Int = Int.random(in: 1...Int(Int32.max)) {
        didSet { rebuildCoverFlowAlbums() }
    }
    @Published var coverFlowIndex: Int? = nil
    @Published private(set) var albumsForCoverFlow: [CoverFlowAlbum] = []

    private func rebuildCoverFlowAlbums() {
        let grouped = Dictionary(grouping: tracks) { track in
            let alb = track.album.trimmingCharacters(in: .whitespacesAndNewlines)
            return alb.isEmpty ? "Singles" : alb
        }
        let all: [CoverFlowAlbum] = grouped.keys.sorted().compactMap { albumName in
            guard let items = grouped[albumName], let first = items.first else { return nil }
            let artist = first.artist.isEmpty ? "Unknown Artist" : first.artist
            let spec = first.qualityTier.isEmpty ? first.codec.uppercased() : first.qualityTier
            return CoverFlowAlbum(
                key: "\(artist)::\(albumName)",
                album: albumName,
                artist: artist,
                artworkUri: items.compactMap(\.artworkUri).first,
                tracks: items,
                specSummary: spec
            )
        }
        let withArt = all.filter { ($0.artworkUri ?? "").isEmpty == false }
        var pool = withArt.count >= 6 ? withArt : all
        var state = UInt64(bitPattern: Int64(coverFlowSeed)) &+ 0x9E3779B97F4A7C15
        if pool.count > 1 {
            for i in stride(from: pool.count - 1, through: 1, by: -1) {
                state = state &* 6364136223846793005 &+ 1442695040888963407
                let j = Int((state >> 33) % UInt64(i + 1))
                pool.swapAt(i, j)
            }
        }
        albumsForCoverFlow = Array(pool.prefix(24))
    }

    // EQ & Honest Signal Path
    @Published var eqCatalog: EqCatalog = EqCatalog(bands: [], presets: [])
    @Published var eqEnabled: Bool = false
    @Published var activeEqPresetId: String = "flat"
    @Published var customEqGainsDb: [Float] = Array(repeating: 0, count: 10)
    @Published var signalPath: SignalPathVerdict? = nil

    // Lyrics
    @Published var lyricsAutoFetch: Bool = true
    @Published var invertTrackSwipe: Bool = false
    @Published var lyricsLoading: Bool = false
    @Published var lyricsDocument: LyricsDocument? = nil
    var activeLyricLineIndex: Int? {
        get { clock.activeLyricLineIndex }
        set {
            if clock.activeLyricLineIndex != newValue {
                clock.activeLyricLineIndex = newValue
            }
        }
    }
    @Published var lyricsProviderOverride: String = "auto"
    @Published var showLyricsTranslation: Bool = true
    @Published var showLyricsRomanization: Bool = false

    // Music Video matching
    @Published var matchedMusicVideoId: String? = nil
    @Published var musicVideoLoading: Bool = false

    // Discovery feed customization
    @Published var hiddenDiscoveryShelves: Set<String> = []
    @Published var discoveryShelfOrder: [String] = ["mixes", "albums", "radio"]
    @Published var enabledDiscoveryProviders: Set<String> = ["listenbrainz", "youtube", "spotify", "lastfm", "radio"]
    @Published var playbackError: String? = nil

    // Theme & Settings
    @Published var accentTheme: AccentTheme = .acidLime
    @Published var showHomeGreeting: Bool = true
    @Published var motionCoversEnabled: Bool = true
    @Published var motionCoverSources: Set<String> = ["apple", "tidal", "community", "m8tec", "spotify"]
    @Published var motionSpotifyFirst: Bool = false
    @Published var motionDisabledSongs: Set<String> = []
    @Published var activeMotionCover: MotionCoverResult? = nil
    @Published var librarySortOrder: LibrarySortOrder = .mostRecent
    @Published var minTrackDurationSec: Int = 30
    @Published var lyricsBatchScan = MediaBatchScanState()
    @Published var motionBatchScan = MediaBatchScanState()
    @Published var videoBatchScan = MediaBatchScanState()
    @Published var discoveryFeeds: [String: DiscoveryFeed] = [:]
    @Published var discoveryLoadingProvider: String? = nil
    @Published var artistPortraits: [String: String] = [:]
    @Published var fullPlayHistory: [PlayHistoryEntry] = []
    @Published var activeRadioStationName: String? = nil
    @Published var activeRadioStationIcon: String? = nil
    @Published var linkAutoDiscovery: Bool = false

    // Real Rust-backed Accounts, Online Sources, HTTP Add-ons, Network Servers & Radio
    @Published var accountsStatus: AccountsStatus = .empty
    @Published var onlineSourceConfig: OnlineSourceConfig = .defaultConfig
    @Published var httpAddons: [HttpAddon] = []
    @Published var networkServers: [NetworkServer] = []
    @Published var radioStations: [RadioStation] = []
    @Published var radioRowMetadata: [String: RadioNowPlaying] = [:]
    @Published var radioFavorites: [RadioStation] = []
    @Published var radioCountryCode: String = ""
    @Published var radioTag: String = ""
    @Published var radioLosslessOnly: Bool = false
    @Published var radioHasMore: Bool = false
    @Published var radioLoading: Bool = false
    @Published var onlineSearchResults: [OnlineTrack] = []
    @Published var onlineSearchErrors: [String: String] = [:]
    @Published var onlineSearchLoading: Bool = false

    // Sonos & DLNA/UPnP Casting
    @Published var castDevices: [CastDevice] = []
    @Published var activeCastDevice: CastDevice? = nil
    @Published var isDiscoveringCast: Bool = false
    @Published var castBusy: Bool = false
    @Published var castError: String? = nil

    private var dlnaPollTimer: Timer?

    // Lokal Link v2 (Morneye-style Multi-Device Discovery, Remote & Seamless Handoff)
    @Published var linkDiscoveryRunning: Bool = false
    @Published var discoveredDevices: [DiscoveredDevice] = []
    @Published var remoteState = DesktopRemoteState()
    @Published var remoteQueue: [DesktopQueueItem] = []
    @Published var remoteLibraryResults: [DesktopQueueItem] = []
    @Published var remotePin: String = ""
    @Published var linkStatusMessage: String? = nil
    @Published var isHandoffBusy: Bool = false

    private var remoteTimer: Timer?
    private var discoveryTimer: Timer?
    private var sleepTimer: Timer?
    private var unshuffledQueue: [Track] = []
    private var hasDeferredRestoredTrack: Bool = false
    private var lastPersistDate: Date = .distantPast
    private var deviceId: String = UUID().uuidString

    init() {
        setupCoreAndEngine()
    }

    private func setupCoreAndEngine() {
        let dbPath = FlutterMigration.resolveAndMigrateDatabasePath()
        _ = core.initialize(dbPath: dbPath)
        FlutterMigration.runIfNeeded(core: core)

        engine.onPositionUpdate = { [weak self] posMs, durMs, playing in
            guard let self else { return }
            if self.hasDeferredRestoredTrack { return }
            self.clock.positionAnchorDate = Date()
            if self.clock.positionMs != posMs {
                self.clock.positionMs = posMs
            }
            if durMs > 0 && self.durationMs != durMs { self.durationMs = durMs }
            if self.isPlaying != playing { self.isPlaying = playing }
            let nextLine = self.computeActiveLine(posMs: posMs)
            if self.clock.activeLyricLineIndex != nextLine {
                self.clock.activeLyricLineIndex = nextLine
            }
            if playing && Date().timeIntervalSince(self.lastPersistDate) >= 5.0 {
                self.persistLastPlayed()
            }
        }
        engine.onPlaybackError = { [weak self] msg in
            guard let self else { return }
            DiagnosticsLogger.shared.log(level: "ERROR", tag: "Player", message: msg)
            self.isPlaying = false
            self.playbackError = msg
        }
        engine.onTrackEnded = { [weak self] in
            self?.handleTrackEnded()
        }
        engine.onRouteChanged = { [weak self] name, symbol in
            guard let self else { return }
            self.activeOutputDeviceName = name
            self.activeOutputIconName = symbol
        }
        engine.onSystemVolumeChanged = { [weak self] vol in
            guard let self, self.activeCastDevice == nil else { return }
            if abs(self.volume - vol) > 0.001 {
                self.volume = vol
            }
        }
        engine.onTimedMetadataTitle = { [weak self] icy in
            self?.handleRadioIcyMetadata(icy)
        }
        let initialRoute = engine.currentOutputRoute()
        activeOutputDeviceName = initialRoute.name
        activeOutputIconName = initialRoute.symbol
        engine.setPlayerVolume(volume)
        engine.onRemoteNext = { [weak self] in self?.nextTrack() }
        engine.onRemotePrevious = { [weak self] in self?.previousTrack() }
        engine.onRemoteToggle = { [weak self] in self?.togglePlayPause() }
        engine.onRemoteSeek = { [weak self] pos in self?.seek(to: pos) }

        loadInitialData()
    }

    private func loadInitialData() {
        bgQueue.async { [weak self] in
            let core = LokalCoreBridge.shared
            let accentStr = Self.getSettingSync("accent_theme")
            let showGreeting = Self.getSettingSync("show_home_greeting") != "false"
            let motionOn = Self.getSettingSync("motion_covers_enabled") != "false"
            let motionSrcRaw = Self.getSettingSync("motion_cover_sources") ?? ""
            let motionSrcs: Set<String> = {
                let parsed = Set(motionSrcRaw.split(separator: ",").map { $0.trimmingCharacters(in: .whitespacesAndNewlines).lowercased() }.filter { !$0.isEmpty })
                return parsed.isEmpty ? ["apple", "tidal", "community", "m8tec", "spotify"] : parsed
            }()
            let motionSpFirst = Self.getSettingSync("motion_spotify_first") == "true"
            let savedDisabledMotion = Set(
                (Self.getSettingSync("motion_disabled_songs") ?? "")
                    .components(separatedBy: "||")
                    .map { $0.trimmingCharacters(in: .whitespacesAndNewlines).lowercased() }
                    .filter { !$0.isEmpty }
            )
            let sortOrd = LibrarySortOrder(rawValue: Self.getSettingSync("library_sort_order") ?? "") ?? .mostRecent
            let minDurSec = max(0, Int(Self.getSettingSync("min_track_duration_sec") ?? "30") ?? 30)
            let lyricsOptIn = Self.getSettingSync("lyrics_auto_fetch") != "false"
            let invertSwipe = Self.getSettingSync("swipe_queue_directions_reversed") == "true"
            let linkAuto = Self.getSettingSync("link_auto_discovery") == "true"
            let savedDevId = Self.getSettingSync("device_id") ?? UUID().uuidString
            let artStyleRaw = Self.getSettingSync("player_artwork_style")
            _ = core.dispatchRaw(op: "set_setting", payload: ["key": "device_id", "value": savedDevId])

            let eq = core.dispatchDecode(op: "eq_catalog", as: EqCatalog.self) ?? EqCatalog(bands: [], presets: [])
            let allTracks = core.dispatchDecode(op: "list_tracks", payload: ["limit": 500, "offset": 0], as: [Track].self) ?? []
            if !allTracks.isEmpty && Self.getSettingSync("flutter_playlists_v4_hydrated") != "true" {
                FlutterMigration.reconcileFlutterPlaylists(core: core)
            }
            let recent = core.dispatchDecode(op: "recently_played", payload: ["limit": 20], as: [Track].self) ?? []
            let historyFull = core.dispatchDecode(op: "play_history_list", payload: ["limit": 500, "offset": 0], as: [PlayHistoryEntry].self) ?? []
            let mixes = core.dispatchDecode(op: "smart_mixes", as: [SmartMix].self) ?? []
            let pls = core.dispatchDecode(op: "list_playlists", as: [PlaylistModel].self) ?? []
            let recapStats = core.dispatchDecode(op: "recap_stats", payload: ["top_limit": 5], as: RecapStats.self) ?? .empty
            let summary = core.dispatchDecode(op: "recap_summary", payload: ["top_limit": 5], as: RecapSummary.self) ?? .empty
            let savedProfile = Self.getSettingSync("profile_name").flatMap { $0.isEmpty ? nil : $0 } ?? "Listener"
            let savedFollowed = Set((Self.getSettingSync("followed_artists") ?? "").components(separatedBy: "||").filter { !$0.isEmpty })
            let defaultShelfOrder = ["mixes", "albums", "radio"]
            let radioFavs = core.dispatchDecode(op: "radio_favorites_list", as: [RadioStation].self) ?? []
            let savedSnapshotRaw = Self.getSettingSync("last_played_snapshot_v1") ?? ""
            let savedShelfOrder: [String] = {
                let raw = (Self.getSettingSync("discovery_shelf_order") ?? "")
                    .components(separatedBy: ",")
                    .map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }
                    .filter { defaultShelfOrder.contains($0) }
                if raw.isEmpty { return defaultShelfOrder }
                var seen = Set<String>()
                var merged: [String] = []
                for id in raw where !seen.contains(id) {
                    seen.insert(id)
                    merged.append(id)
                }
                for id in defaultShelfOrder where !seen.contains(id) {
                    merged.append(id)
                }
                return merged
            }()
            let savedAlbums: [OnlineCatalogueAlbum] = {
                guard let raw = Self.getSettingSync("saved_online_albums_json"), let d = raw.data(using: .utf8) else { return [] }
                return (try? JSONDecoder().decode([OnlineCatalogueAlbum].self, from: d)) ?? []
            }()
            let accStatus = core.dispatchDecode(op: "accounts_status", as: AccountsStatus.self) ?? .empty
            let srcCfg = core.dispatchDecode(op: "sources_get_config", as: OnlineSourceConfig.self) ?? .defaultConfig
            let addonsList = core.dispatchDecode(op: "http_addons_list", as: [HttpAddon].self) ?? []
            let serversList = core.dispatchDecode(op: "network_servers_list", as: [NetworkServer].self) ?? []

            DispatchQueue.main.async {
                guard let self else { return }
                self.deviceId = savedDevId
                self.accentTheme = AccentTheme(rawValue: accentStr ?? "") ?? .acidLime
                self.showHomeGreeting = showGreeting
                self.motionCoversEnabled = motionOn
                self.motionCoverSources = motionSrcs
                self.motionSpotifyFirst = motionSpFirst
                self.motionDisabledSongs = savedDisabledMotion
                self.librarySortOrder = sortOrd
                self.minTrackDurationSec = minDurSec
                self.fullPlayHistory = historyFull
                if let raw = artStyleRaw, let style = PlayerArtworkStyle(rawValue: raw) {
                    self.artworkStyle = style
                }
                self.lyricsAutoFetch = lyricsOptIn
                self.invertTrackSwipe = invertSwipe
                self.linkAutoDiscovery = linkAuto
                self.eqCatalog = eq
                self.tracks = allTracks
                self.filteredTracks = allTracks
                self.recentlyPlayed = recent
                self.smartMixes = mixes
                self.playlists = pls
                self.recap = recapStats
                self.recapSummary = summary
                self.profileName = savedProfile
                self.followedArtists = savedFollowed
                self.discoveryShelfOrder = savedShelfOrder
                self.radioFavorites = radioFavs
                self.savedOnlineAlbums = savedAlbums
                self.accountsStatus = accStatus
                self.onlineSourceConfig = srcCfg
                self.httpAddons = addonsList
                self.networkServers = serversList
                self.restoreLastPlayedSnapshot(raw: savedSnapshotRaw, libraryTracks: allTracks)
                if linkAuto && !self.linkDiscoveryRunning {
                    self.toggleLinkDiscovery()
                }
            }
        }
    }

    nonisolated private static func getSettingSync(_ key: String) -> String? {
        let res = LokalCoreBridge.shared.dispatchRaw(op: "get_setting", payload: ["key": key])
        guard let dict = res.data as? [String: Any] else { return nil }
        return dict["value"] as? String
    }

    nonisolated private static func smartShuffleSync(_ tracks: [Track], pinTrackId: String?) -> [Track] {
        guard tracks.count > 1 else { return tracks }
        let candidates: [[String: Any]] = tracks.map { ["id": $0.id, "artist": $0.artist] }
        var payload: [String: Any] = ["tracks": candidates]
        if let pin = pinTrackId, !pin.isEmpty {
            payload["pin_track_id"] = pin
        }
        let res = LokalCoreBridge.shared.dispatchRaw(op: "smart_shuffle", payload: payload)
        guard res.ok,
              let dict = res.data as? [String: Any],
              let orderedIds = dict["ordered_ids"] as? [String] else {
            return tracks
        }
        var buckets: [String: [Track]] = [:]
        for t in tracks {
            buckets[t.id, default: []].append(t)
        }
        var out: [Track] = []
        out.reserveCapacity(tracks.count)
        for id in orderedIds {
            if var list = buckets[id], !list.isEmpty {
                out.append(list.removeFirst())
                buckets[id] = list
            }
        }
        for remaining in buckets.values {
            out.append(contentsOf: remaining)
        }
        return out
    }

    // --- Library & Files Import ---

    func startOrCancelLyricsBatchScan() {
        if lyricsBatchScan.running {
            lyricsBatchGen += 1
            lyricsBatchScan.running = false
            lyricsBatchScan.status = "Stopped (\(lyricsBatchScan.found) found)"
            return
        }
        let list = tracks.filter { !$0.id.hasPrefix("radio:") }
        guard !list.isEmpty else {
            lyricsBatchScan = MediaBatchScanState(status: "Import or scan your library first")
            return
        }
        lyricsBatchGen += 1
        let gen = lyricsBatchGen
        lyricsBatchScan = MediaBatchScanState(running: true, done: 0, total: list.count, found: 0, status: "Scanning lyrics…")
        DispatchQueue.global(qos: .utility).async { [weak self] in
            guard let self else { return }
            var found = 0
            for (idx, tr) in list.enumerated() {
                if DispatchQueue.main.sync(execute: { self.lyricsBatchGen != gen }) { return }
                let localPair = LocalLyricsReader.readLocalLyrics(uri: tr.uri)
                var hasHit = !(localPair?.0 ?? "").isEmpty
                if !hasHit {
                    var payload: [String: Any] = [
                        "artist": tr.artist,
                        "title": tr.title,
                        "allow_network": true
                    ]
                    if !tr.album.isEmpty { payload["album"] = tr.album }
                    if tr.durationMs > 0 { payload["duration_sec"] = tr.durationMs / 1000 }
                    if let doc = self.core.dispatchDecode(op: "fetch_lyrics", payload: payload, as: LyricsDocument.self),
                       (!doc.lines.isEmpty || !doc.plainText.isEmpty) {
                        hasHit = true
                    }
                }
                if hasHit { found += 1 }
                let done = idx + 1
                if done == list.count || done % 3 == 0 {
                    let f = found
                    DispatchQueue.main.async {
                        guard self.lyricsBatchGen == gen else { return }
                        self.lyricsBatchScan = MediaBatchScanState(running: true, done: done, total: list.count, found: f, status: "\(done) / \(list.count) · \(f) found")
                    }
                }
            }
            let finalFound = found
            DispatchQueue.main.async {
                guard self.lyricsBatchGen == gen else { return }
                self.lyricsBatchScan = MediaBatchScanState(running: false, done: list.count, total: list.count, found: finalFound, status: "Done · \(finalFound) / \(list.count) lyrics cached")
            }
        }
    }

    func startOrCancelMotionBatchScan() {
        if motionBatchScan.running {
            motionBatchGen += 1
            motionBatchScan.running = false
            motionBatchScan.status = "Stopped (\(motionBatchScan.found) found)"
            return
        }
        let list = tracks.filter { !$0.id.hasPrefix("radio:") }
        guard !list.isEmpty else {
            motionBatchScan = MediaBatchScanState(status: "Import or scan your library first")
            return
        }
        motionBatchGen += 1
        let gen = motionBatchGen
        let offlineDir = Self.motionOfflineDirPath()
        let wantsSpotify = accountsStatus.spotifyConnected && motionCoverSources.contains("spotify")
        motionBatchScan = MediaBatchScanState(running: true, done: 0, total: list.count, found: 0, status: "Preparing Spotify & motion sources…")

        let runBatch = { [weak self] in
            guard let self else { return }
            DispatchQueue.global(qos: .utility).async {
                var found = 0
                for (idx, tr) in list.enumerated() {
                    if DispatchQueue.main.sync(execute: { self.motionBatchGen != gen }) { return }
                    let hit = self.core.dispatchDecode(
                        op: "motion_cover_resolve",
                        payload: [
                            "title": tr.title,
                            "artist": tr.artist,
                            "album": tr.album,
                            "offline_dir": offlineDir
                        ],
                        as: MotionCoverResult.self
                    )
                    if let hit {
                        found += 1
                        let k = "\(tr.artist.trimmingCharacters(in: .whitespacesAndNewlines).lowercased())::\(tr.title.trimmingCharacters(in: .whitespacesAndNewlines).lowercased())::\(tr.album.trimmingCharacters(in: .whitespacesAndNewlines).lowercased())"
                        DispatchQueue.main.async { self.motionCoverMemoryCache[k] = CachedMotionEntry(result: hit) }
                    }
                    let done = idx + 1
                    if done == list.count || done % 2 == 0 {
                        let f = found
                        DispatchQueue.main.async {
                            guard self.motionBatchGen == gen else { return }
                            self.motionBatchScan = MediaBatchScanState(running: true, done: done, total: list.count, found: f, status: "\(done) / \(list.count) · \(f) found")
                        }
                    }
                }
                let finalFound = found
                DispatchQueue.main.async {
                    guard self.motionBatchGen == gen else { return }
                    self.motionBatchScan = MediaBatchScanState(running: false, done: list.count, total: list.count, found: finalFound, status: "Done · \(finalFound) / \(list.count) canvases/covers cached")
                }
            }
        }

        if wantsSpotify {
            bgQueue.async { [weak self] in
                guard let self else { return }
                if !self.hasFreshSpotifyWebTokens() {
                    self.ensureSpotifyWebTokens(forceRefresh: false) { _ in runBatch() }
                } else {
                    runBatch()
                }
            }
        } else {
            runBatch()
        }
    }

    func startOrCancelVideoBatchScan() {
        if videoBatchScan.running {
            videoBatchGen += 1
            videoBatchScan.running = false
            videoBatchScan.status = "Stopped (\(videoBatchScan.found) found)"
            return
        }
        let list = tracks.filter { !$0.id.hasPrefix("radio:") }
        guard !list.isEmpty else {
            videoBatchScan = MediaBatchScanState(status: "Import or scan your library first")
            return
        }
        videoBatchGen += 1
        let gen = videoBatchGen
        videoBatchScan = MediaBatchScanState(running: true, done: 0, total: list.count, found: 0, status: "Scanning music videos…")
        DispatchQueue.global(qos: .utility).async { [weak self] in
            guard let self else { return }
            var found = 0
            for (idx, tr) in list.enumerated() {
                if DispatchQueue.main.sync(execute: { self.videoBatchGen != gen }) { return }
                let payload: [String: Any] = [
                    "track_id": tr.id,
                    "artist": tr.artist,
                    "title": tr.title,
                    "duration_ms": tr.durationMs,
                    "force": false
                ]
                if let m = self.core.dispatchDecode(op: "find_music_video", payload: payload, as: MusicVideoMatch.self),
                   let vid = m.videoId, !vid.isEmpty {
                    found += 1
                }
                let done = idx + 1
                if done == list.count || done % 3 == 0 {
                    let f = found
                    DispatchQueue.main.async {
                        guard self.videoBatchGen == gen else { return }
                        self.videoBatchScan = MediaBatchScanState(running: true, done: done, total: list.count, found: f, status: "\(done) / \(list.count) · \(f) found")
                    }
                }
            }
            let finalFound = found
            DispatchQueue.main.async {
                guard self.videoBatchGen == gen else { return }
                self.videoBatchScan = MediaBatchScanState(running: false, done: list.count, total: list.count, found: finalFound, status: "Done · \(finalFound) / \(list.count) music videos cached")
            }
        }
    }

    func scanDocumentsLibrary() {
        guard !isScanning else { return }
        isScanning = true
        scanStatus = "Scanning Files / Documents directory…"
        bgQueue.async { [weak self] in
            let core = LokalCoreBridge.shared
            let found = AudioEngine.scanDocumentsDirectory()
            _ = core.dispatchRaw(op: "upsert_tracks", payload: ["tracks": found])
            FlutterMigration.reconcileFlutterPlaylists(core: core)
            let allTracks = core.dispatchDecode(op: "list_tracks", payload: ["limit": 500, "offset": 0], as: [Track].self) ?? []
            let mixes = core.dispatchDecode(op: "smart_mixes", as: [SmartMix].self) ?? []
            let updatedPls = core.dispatchDecode(op: "list_playlists", as: [PlaylistModel].self) ?? []
            DispatchQueue.main.async {
                guard let self else { return }
                self.isScanning = false
                self.tracks = allTracks
                self.filteredTracks = self.searchQuery.isEmpty ? allTracks : self.filteredTracks
                self.smartMixes = mixes
                self.playlists = updatedPls
                self.scanStatus = "Indexed \(found.count) audio files into Rust SQLite WAL"
            }
        }
    }

    func importAudioFiles(_ urls: [URL]) {
        bgQueue.async { [weak self] in
            let count = AudioEngine.copyImportedURLsToDocuments(urls)
            DispatchQueue.main.async {
                self?.scanStatus = "Imported \(count) file(s); indexing…"
                self?.scanDocumentsLibrary()
            }
        }
    }

    func updateSearch(_ query: String) {
        searchQuery = query
        bgQueue.async { [weak self] in
            guard let self else { return }
            let hits = self.core.dispatchDecode(
                op: "search_tracks",
                payload: ["query": query, "limit": 200],
                as: [Track].self
            ) ?? []
            DispatchQueue.main.async {
                self.filteredTracks = hits
            }
        }
    }

    func toggleLike(_ trackId: String) {
        let directTrack = tracks.first(where: { $0.id == trackId })
            ?? queue.first(where: { $0.id == trackId })
            ?? (currentTrack?.id == trackId ? currentTrack : nil)
        let resolvedId: String = {
            if tracks.contains(where: { $0.id == trackId }) { return trackId }
            if let dt = directTrack {
                let wt = dt.title.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
                let wa = dt.artist.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
                if let byUri = tracks.first(where: { $0.uri == dt.uri }) { return byUri.id }
                if let byMeta = tracks.first(where: {
                    $0.title.trimmingCharacters(in: .whitespacesAndNewlines).lowercased() == wt &&
                        $0.artist.trimmingCharacters(in: .whitespacesAndNewlines).lowercased() == wa
                }) { return byMeta.id }
            }
            return trackId
        }()
        let prevLiked = tracks.first(where: { $0.id == resolvedId })?.liked ?? directTrack?.liked ?? false
        let optimistic = !prevLiked
        let applyLiked: (Bool) -> Void = { [weak self] val in
            guard let self else { return }
            self.tracks = self.tracks.map { var m = $0; if m.id == resolvedId || m.id == trackId { m.liked = val }; return m }
            self.filteredTracks = self.filteredTracks.map { var m = $0; if m.id == resolvedId || m.id == trackId { m.liked = val }; return m }
            if var cur = self.currentTrack, (cur.id == resolvedId || cur.id == trackId) {
                cur.liked = val
                self.currentTrack = cur
            }
            self.queue = self.queue.map { var m = $0; if m.id == resolvedId || m.id == trackId { m.liked = val }; return m }
        }
        applyLiked(optimistic)

        bgQueue.async { [weak self] in
            guard let self else { return }
            let res = self.core.dispatchRaw(op: "toggle_like", payload: ["track_id": resolvedId])
            guard let dict = res.data as? [String: Any], let dbLiked = dict["liked"] as? Bool else {
                DispatchQueue.main.async { applyLiked(prevLiked) }
                return
            }
            if dbLiked != optimistic {
                DispatchQueue.main.async { applyLiked(dbLiked) }
            }
        }
    }

    func importM3uPlaylist(name: String, content: String, completion: @escaping (Int, Int) -> Void) {
        let cleanName = name.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ? "Imported Playlist" : name.trimmingCharacters(in: .whitespacesAndNewlines)
        let library = tracks
        bgQueue.async { [weak self] in
            guard let self else {
                DispatchQueue.main.async { completion(0, 0) }
                return
            }
            let normalized = content.replacingOccurrences(of: "\r\n", with: "\n").replacingOccurrences(of: "\r", with: "\n")
            var entries: [(path: String, inf: String?)] = []
            var pendingInf: String? = nil
            for raw in normalized.components(separatedBy: "\n") {
                let line = raw.trimmingCharacters(in: .whitespacesAndNewlines)
                if line.isEmpty { continue }
                if line.uppercased().hasPrefix("#EXTINF:") {
                    let afterComma = line.split(separator: ",", maxSplits: 1).dropFirst().first.map(String.init)?.trimmingCharacters(in: .whitespacesAndNewlines)
                    pendingInf = (afterComma?.isEmpty == false) ? afterComma : nil
                } else if line.hasPrefix("#") {
                    continue
                } else {
                    entries.append((path: line, inf: pendingInf))
                    pendingInf = nil
                }
            }
            guard !entries.isEmpty else {
                DispatchQueue.main.async { completion(0, 0) }
                return
            }
            let norm: (String) -> String = { s in
                s.lowercased().components(separatedBy: CharacterSet.alphanumerics.inverted).filter { !$0.isEmpty }.joined(separator: " ")
            }
            var byFile: [String: Track] = [:]
            var byArtTitle: [String: Track] = [:]
            var byTitle: [String: Track] = [:]
            for t in library {
                let fname = URL(string: t.uri)?.lastPathComponent.lowercased() ?? t.uri.components(separatedBy: "/").last?.lowercased() ?? ""
                if !fname.isEmpty && byFile[fname] == nil { byFile[fname] = t }
                let ak = "\(norm(t.artist))|\(norm(t.title))"
                if byArtTitle[ak] == nil { byArtTitle[ak] = t }
                let tk = norm(t.title)
                if byTitle[tk] == nil { byTitle[tk] = t }
            }
            var matched: [String] = []
            var seen = Set<String>()
            for entry in entries {
                let decoded = entry.path.removingPercentEncoding ?? entry.path
                let fname = decoded.replacingOccurrences(of: "\\", with: "/").components(separatedBy: "/").last?.lowercased() ?? ""
                let stem = fname.components(separatedBy: ".").dropLast().joined(separator: ".")
                var hit = byFile[fname]
                if hit == nil, let inf = entry.inf {
                    let parts = inf.components(separatedBy: " - ")
                    if parts.count >= 2 {
                        hit = byArtTitle["\(norm(parts[0]))|\(norm(parts[1]))"] ?? byTitle[norm(parts[1])]
                    } else {
                        hit = byTitle[norm(inf)]
                    }
                }
                if hit == nil && !stem.isEmpty {
                    let parts = stem.components(separatedBy: " - ")
                    if parts.count >= 2 {
                        hit = byArtTitle["\(norm(parts[0]))|\(norm(parts[1]))"] ?? byTitle[norm(parts[1])]
                    } else {
                        hit = byTitle[norm(stem)]
                    }
                }
                if let h = hit, seen.insert(h.id).inserted {
                    matched.append(h.id)
                }
            }
            if !matched.isEmpty {
                let created = self.core.dispatchRaw(op: "create_playlist", payload: ["name": cleanName, "description": "Imported from M3U (\(matched.count)/\(entries.count))"])
                if let dict = created.data as? [String: Any], let pid = dict["id"] as? String {
                    for tid in matched {
                        _ = self.core.dispatchRaw(op: "add_track_to_playlist", payload: ["playlist_id": pid, "track_id": tid])
                    }
                }
                let updatedPlaylists = self.core.dispatchDecode(op: "list_playlists", as: [PlaylistModel].self) ?? self.playlists
                DispatchQueue.main.async {
                    self.playlists = updatedPlaylists
                    completion(matched.count, entries.count)
                }
            } else {
                DispatchQueue.main.async { completion(0, entries.count) }
            }
        }
    }

    func createPlaylist(name: String) {
        let trimmed = name.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return }
        bgQueue.async { [weak self] in
            guard let self else { return }
            _ = self.core.dispatchRaw(op: "create_playlist", payload: ["name": trimmed])
            let pls = self.core.dispatchDecode(op: "list_playlists", as: [PlaylistModel].self) ?? []
            DispatchQueue.main.async { self.playlists = pls }
        }
    }

    func loadPlaylistTracks(_ playlistId: String, completion: @escaping ([Track]) -> Void) {
        bgQueue.async { [weak self] in
            guard let self else { return }
            let tracks = self.core.dispatchDecode(op: "playlist_tracks", payload: ["playlist_id": playlistId], as: [Track].self) ?? []
            DispatchQueue.main.async { completion(tracks) }
        }
    }

    func playPlaylist(_ playlistId: String, name: String = "Playlist") {
        loadPlaylistTracks(playlistId) { [weak self] tracks in
            if !tracks.isEmpty {
                self?.playQueue(tracks, startIndex: 0, source: name)
            }
        }
    }

    func playPlaylistShuffled(_ playlistId: String, name: String = "Playlist") {
        loadPlaylistTracks(playlistId) { [weak self] tracks in
            if !tracks.isEmpty {
                self?.playSmartShuffled(tracks, source: name)
            }
        }
    }

    // --- Playback & Queue (Rust Smart Shuffle) ---

    func playQueue(
        _ items: [Track],
        startIndex: Int = 0,
        startPositionMs: Int64 = 0,
        autoPlay: Bool = true,
        source: String = "Library",
        keepShuffleOrder: Bool = false
    ) {
        guard !items.isEmpty else { return }
        clearRepeatOneOnManualSwitch()
        if !keepShuffleOrder {
            unshuffledQueue = items
        }
        let idx = max(0, min(startIndex, items.count - 1))
        let active = items[idx]

        if shuffleEnabled && !keepShuffleOrder && items.count > 1 {
            bgQueue.async { [weak self] in
                let ordered = Self.smartShuffleSync(items, pinTrackId: active.id)
                DispatchQueue.main.async {
                    self?.applyQueue(ordered, startIndex: 0, startPositionMs: startPositionMs, autoPlay: autoPlay, source: source)
                }
            }
            return
        }

        applyQueue(items, startIndex: idx, startPositionMs: startPositionMs, autoPlay: autoPlay, source: source)
    }

    /// Spotify behavior: manually changing tracks disables Repeat One.
    private func clearRepeatOneOnManualSwitch() {
        if repeatMode == .one {
            repeatMode = .off
        }
    }

    func playSmartShuffled(_ items: [Track], source: String = "Smart Shuffle") {
        guard !items.isEmpty else { return }
        clearRepeatOneOnManualSwitch()
        unshuffledQueue = items
        shuffleEnabled = true
        shuffleStatusMessage = nil
        bgQueue.async { [weak self] in
            let ordered = Self.smartShuffleSync(items, pinTrackId: nil)
            DispatchQueue.main.async {
                self?.applyQueue(ordered, startIndex: 0, startPositionMs: 0, autoPlay: true, source: source)
            }
        }
    }

    private func applyQueue(
        _ items: [Track],
        startIndex: Int,
        startPositionMs: Int64,
        autoPlay: Bool,
        source: String
    ) {
        guard !items.isEmpty else { return }
        hasDeferredRestoredTrack = false
        let idx = max(0, min(startIndex, items.count - 1))
        let track = items[idx]
        queue = items
        currentIndex = idx
        currentTrack = track
        playingFrom = source
        positionMs = startPositionMs
        durationMs = track.durationMs
        isPlaying = autoPlay

        if let cast = activeCastDevice {
            engine.pause()
            if track.uri.hasPrefix("lokal-pending://") {
                resolveAndLoadQueueItem(at: idx, autoPlay: autoPlay)
            } else {
                loadTrackOnActiveCast(cast, track: track, startPositionMs: startPositionMs, autoPlay: autoPlay)
                onActiveTrackChanged(track)
                scheduleUpcomingPrefetch(from: idx)
            }
            return
        }

        if track.uri.hasPrefix("lokal-pending://") {
            resolveAndLoadQueueItem(at: idx, autoPlay: autoPlay)
            return
        }

        engine.loadAndPlay(track: track, startPositionMs: startPositionMs, autoPlay: autoPlay)
        onActiveTrackChanged(track)
        scheduleUpcomingPrefetch(from: idx)
    }

    func playNext(_ track: Track) {
        if queue.isEmpty {
            playQueue([track], startIndex: 0)
            return
        }
        let insertAt = min(currentIndex + 1, queue.count)
        queue.insert(track, at: insertAt)
    }

    func addToQueue(_ track: Track) {
        if queue.isEmpty {
            playQueue([track], startIndex: 0)
        } else {
            queue.append(track)
        }
    }

    func jumpToQueueIndex(_ index: Int) {
        guard queue.indices.contains(index) else { return }
        clearRepeatOneOnManualSwitch()
        applyQueue(queue, startIndex: index, startPositionMs: 0, autoPlay: true, source: playingFrom)
    }

    func removeFromQueue(_ index: Int) {
        guard queue.indices.contains(index) else { return }
        queue.remove(at: index)
        if queue.isEmpty {
            engine.pause()
            currentIndex = -1
            currentTrack = nil
            isPlaying = false
        } else if index < currentIndex {
            currentIndex -= 1
        } else if index == currentIndex {
            let nextIdx = min(index, queue.count - 1)
            applyQueue(queue, startIndex: nextIdx, startPositionMs: 0, autoPlay: true, source: playingFrom)
        }
    }

    func moveQueueItem(from source: IndexSet, to destination: Int) {
        let currentId = currentTrack?.id
        queue.move(fromOffsets: source, toOffset: destination)
        if let id = currentId, let newIdx = queue.firstIndex(where: { $0.id == id }) {
            currentIndex = newIdx
        }
    }

    func setVolume(_ value: Float) {
        let clamped = max(0.0, min(1.0, value))
        volume = clamped
        if let cast = activeCastDevice {
            var payload: [String: Any] = ["volume": Double(clamped)]
            if let rc = cast.renderingControlUrl { payload["rendering_control_url"] = rc }
            if let grc = cast.groupRenderingControlUrl { payload["group_rendering_control_url"] = grc }
            bgQueue.async { [weak self] in
                _ = self?.core.dispatchRaw(op: "cast_dlna_set_volume", payload: payload)
            }
            return
        }
        engine.setPlayerVolume(clamped)
    }

    func setArtworkStyle(_ style: PlayerArtworkStyle) {
        artworkStyle = style
        bgQueue.async { [weak self] in
            _ = self?.core.dispatchRaw(op: "set_setting", payload: ["key": "player_artwork_style", "value": style.rawValue])
        }
    }

    func setShowHomeGreeting(_ enabled: Bool) {
        showHomeGreeting = enabled
        bgQueue.async { [weak self] in
            _ = self?.core.dispatchRaw(op: "set_setting", payload: ["key": "show_home_greeting", "value": enabled ? "true" : "false"])
        }
    }

    func setMotionCoversEnabled(_ enabled: Bool) {
        motionCoversEnabled = enabled
        if !enabled { activeMotionCover = nil }
        bgQueue.async { [weak self] in
            _ = self?.core.dispatchRaw(op: "set_setting", payload: ["key": "motion_covers_enabled", "value": enabled ? "true" : "false"])
        }
        if enabled, let cur = currentTrack { resolveMotionCover(for: cur) }
    }

    func toggleMotionCoverSource(_ sourceId: String) {
        if motionCoverSources.contains(sourceId) {
            motionCoverSources.remove(sourceId)
        } else {
            motionCoverSources.insert(sourceId)
        }
        motionCoverMemoryCache.removeAll()
        activeMotionCover = nil
        let csv = motionCoverSources.sorted().joined(separator: ",")
        bgQueue.async { [weak self] in
            guard let self else { return }
            _ = self.core.dispatchRaw(op: "set_setting", payload: ["key": "motion_cover_sources", "value": csv])
            DispatchQueue.main.async {
                if let cur = self.currentTrack { self.resolveMotionCover(for: cur) }
            }
        }
    }

    func setMotionSpotifyFirst(_ enabled: Bool) {
        motionSpotifyFirst = enabled
        if enabled { motionCoverSources.insert("spotify") }
        motionCoverMemoryCache.removeAll()
        activeMotionCover = nil
        let csv = motionCoverSources.sorted().joined(separator: ",")
        bgQueue.async { [weak self] in
            guard let self else { return }
            _ = self.core.dispatchRaw(op: "set_setting", payload: ["key": "motion_spotify_first", "value": enabled ? "true" : "false"])
            if enabled {
                _ = self.core.dispatchRaw(op: "set_setting", payload: ["key": "motion_cover_sources", "value": csv])
            }
            DispatchQueue.main.async {
                if let cur = self.currentTrack { self.resolveMotionCover(for: cur) }
            }
        }
    }

    private var spotifyMinting = false
    private var lastSpotifyMintFail: Date? = nil
    private var pendingRadioRows: Set<String> = []
    private let radioRowQueue = DispatchQueue(label: "app.lokal.radioRowMeta", qos: .utility)
    private struct CachedMotionEntry {
        let result: MotionCoverResult?
    }
    private var motionCoverMemoryCache: [String: CachedMotionEntry] = [:]
    private var pendingDiscoveryTracks: [String: DiscoveryTrack] = [:]
    private var prefetchGeneration: Int = 0
    private var resolvingQueueIds: Set<String> = []
    private var lyricsBatchGen: Int = 0
    private var motionBatchGen: Int = 0
    private var videoBatchGen: Int = 0

    nonisolated private static func motionOfflineDirPath() -> String {
        let fm = FileManager.default
        let base = fm.urls(for: .applicationSupportDirectory, in: .userDomainMask).first
            ?? fm.urls(for: .cachesDirectory, in: .userDomainMask).first!
        let dir = base.appendingPathComponent("motion_art_offline", isDirectory: true)
        try? fm.createDirectory(at: dir, withIntermediateDirectories: true)
        return dir.path
    }

    func motionSongKey(for track: Track) -> String {
        let a = track.artist.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        let t = track.title.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        return "\(a)::\(t)"
    }

    func isMotionDisabled(for track: Track) -> Bool {
        motionDisabledSongs.contains(motionSongKey(for: track)) || motionDisabledSongs.contains(track.id)
    }

    func togglePerSongMotion(track: Track) {
        let key = motionSongKey(for: track)
        if motionDisabledSongs.contains(key) || motionDisabledSongs.contains(track.id) {
            motionDisabledSongs.remove(key)
            motionDisabledSongs.remove(track.id)
        } else {
            motionDisabledSongs.insert(key)
        }
        let encoded = motionDisabledSongs.sorted().joined(separator: "||")
        bgQueue.async { [weak self] in
            _ = self?.core.dispatchRaw(op: "set_setting", payload: ["key": "motion_disabled_songs", "value": encoded])
        }
        if currentTrack?.id == track.id {
            if isMotionDisabled(for: track) {
                activeMotionCover = nil
            } else {
                resolveMotionCover(for: track)
            }
        }
    }

    private func hasFreshSpotifyWebTokens() -> Bool {
        guard let raw = Self.getSettingSync("spotify_web_tokens_v1"),
              let d = raw.data(using: .utf8),
              let obj = try? JSONSerialization.jsonObject(with: d) as? [String: Any],
              let tok = obj["accessToken"] as? String, !tok.isEmpty,
              let exp = (obj["expiresAtMs"] as? NSNumber)?.doubleValue else { return false }
        return exp > (Date().timeIntervalSince1970 * 1000.0 + 60_000.0)
    }

    func ensureSpotifyWebTokens(forceRefresh: Bool = false, completion: @escaping (Bool) -> Void) {
        bgQueue.async { [weak self] in
            guard let self else { completion(false); return }
            guard let cookie = Self.getSettingSync("spotify_cookie")?.trimmingCharacters(in: .whitespacesAndNewlines),
                  !cookie.isEmpty else {
                completion(false)
                return
            }
            if !forceRefresh && self.hasFreshSpotifyWebTokens() {
                completion(true)
                return
            }
            DispatchQueue.main.async {
                if self.spotifyMinting {
                    completion(false)
                    return
                }
                if !forceRefresh, let fail = self.lastSpotifyMintFail, Date().timeIntervalSince(fail) < 45 {
                    completion(false)
                    return
                }
                self.spotifyMinting = true
                LokalSpotifySession.shared.mintTokens(rawSpDc: cookie) { [weak self] jsonStr in
                    guard let self else { completion(false); return }
                    self.spotifyMinting = false
                    if let jsonStr, !jsonStr.isEmpty {
                        self.lastSpotifyMintFail = nil
                        self.bgQueue.async {
                            _ = self.core.dispatchRaw(op: "set_setting", payload: ["key": "spotify_web_tokens_v1", "value": jsonStr])
                            completion(true)
                        }
                    } else {
                        self.lastSpotifyMintFail = Date()
                        completion(false)
                    }
                }
            }
        }
    }

    func loadRadioRowMetadata(for station: RadioStation) {
        guard !station.url.isEmpty, radioRowMetadata[station.id] == nil, !pendingRadioRows.contains(station.id) else { return }
        pendingRadioRows.insert(station.id)
        let stId = station.id
        let url = station.url
        radioRowQueue.async { [weak self] in
            guard let self else { return }
            let np = self.core.dispatchDecode(op: "radio_now_playing", payload: ["url": url], as: RadioNowPlaying.self)
            DispatchQueue.main.async {
                self.pendingRadioRows.remove(stId)
                if let np, (!np.display.isEmpty || !(np.artworkUrl ?? "").isEmpty) {
                    self.radioRowMetadata[stId] = np
                }
            }
        }
    }

    func resolveMotionCover(for track: Track) {
        guard motionCoversEnabled, !track.id.hasPrefix("radio:"), !isMotionDisabled(for: track) else {
            activeMotionCover = nil
            return
        }
        let expectedId = track.id
        let cacheKey = "\(motionSongKey(for: track))::\(track.album.trimmingCharacters(in: .whitespacesAndNewlines).lowercased())"
        let prefersSpotify = motionSpotifyFirst && accountsStatus.spotifyConnected && motionCoverSources.contains("spotify")
        // Instant RAM hit OR persisted miss (0ms on back/forth swipes!)
        if let entry = motionCoverMemoryCache[cacheKey] {
            guard let cached = entry.result else {
                activeMotionCover = nil
                return
            }
            let srcOk = motionCoverSources.contains(cached.source.lowercased())
            let priorityOk = !prefersSpotify || cached.isSpotifyCanvas || cached.source.lowercased() == "spotify"
            if srcOk && priorityOk {
                activeMotionCover = cached
                return
            }
        }
        let offlineDir = Self.motionOfflineDirPath()
        let wantsSpotify = accountsStatus.spotifyConnected && motionCoverSources.contains("spotify")
        // Always check SQLite persistent cache & local clips FIRST (<1ms) — never block on Spotify WebView minting!
        bgQueue.async { [weak self] in
            guard let self else { return }
            var res = self.core.dispatchDecode(
                op: "motion_cover_resolve",
                payload: [
                    "title": track.title,
                    "artist": track.artist,
                    "album": track.album,
                    "offline_dir": offlineDir
                ],
                as: MotionCoverResult.self
            )
            let needsSpotifyUpgrade = res == nil || (prefersSpotify && !(res?.isSpotifyCanvas ?? false))
            if needsSpotifyUpgrade && wantsSpotify && !self.hasFreshSpotifyWebTokens() {
                self.ensureSpotifyWebTokens(forceRefresh: false) { ok in
                    if ok {
                        self.bgQueue.async {
                            let upgraded = self.core.dispatchDecode(
                                op: "motion_cover_resolve",
                                payload: [
                                    "title": track.title,
                                    "artist": track.artist,
                                    "album": track.album,
                                    "offline_dir": offlineDir
                                ],
                                as: MotionCoverResult.self
                            ) ?? res
                            DispatchQueue.main.async {
                                self.motionCoverMemoryCache.removeAll()
                                self.motionCoverMemoryCache[cacheKey] = CachedMotionEntry(result: upgraded)
                                if self.currentTrack?.id == expectedId && !self.isMotionDisabled(for: track) {
                                    self.activeMotionCover = upgraded
                                }
                            }
                        }
                    } else {
                        DispatchQueue.main.async {
                            if self.currentTrack?.id == expectedId && !self.isMotionDisabled(for: track) {
                                self.activeMotionCover = res
                            }
                        }
                    }
                }
                return
            }
            let hasFreshSp = self.hasFreshSpotifyWebTokens()
            DispatchQueue.main.async {
                if res != nil || !wantsSpotify || hasFreshSp {
                    self.motionCoverMemoryCache[cacheKey] = CachedMotionEntry(result: res)
                }
                if self.currentTrack?.id == expectedId && !self.isMotionDisabled(for: track) {
                    self.activeMotionCover = res
                }
            }
        }
    }

    private func handleRadioIcyMetadata(_ icy: String) {
        guard let cur = currentTrack, cur.id.hasPrefix("radio:") else { return }
        let clean = icy.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !clean.isEmpty, clean != lastIcyRaw, clean != activeRadioStationName else { return }
        lastIcyRaw = clean
        let trackId = cur.id
        let uri = cur.uri
        bgQueue.async { [weak self] in
            guard let self else { return }
            if let np = self.core.dispatchDecode(op: "radio_now_playing", payload: ["url": uri, "icy_title": clean], as: RadioNowPlaying.self) {
                DispatchQueue.main.async {
                    self.applyRadioMetadataUpdate(trackId: trackId, np: np)
                }
            }
        }
    }

    private func startRadioNowPlayingPoller(for track: Track) {
        let trackId = track.id
        let uri = track.uri
        let pollOnce = { [weak self] in
            guard let self else { return }
            self.bgQueue.async {
                if let np = self.core.dispatchDecode(op: "radio_now_playing", payload: ["url": uri], as: RadioNowPlaying.self) {
                    DispatchQueue.main.async {
                        self.applyRadioMetadataUpdate(trackId: trackId, np: np)
                    }
                }
            }
        }
        pollOnce()
        radioPollTimer = Timer.scheduledTimer(withTimeInterval: 30.0, repeats: true) { _ in
            pollOnce()
        }
    }

    private func applyRadioMetadataUpdate(trackId: String, np: RadioNowPlaying) {
        guard let cur = currentTrack, cur.id == trackId else { return }
        let stationName = activeRadioStationName ?? (cur.album.isEmpty ? "Live Radio" : cur.album)
        let incomingTitle = np.title.trimmingCharacters(in: .whitespacesAndNewlines)
        let incomingArtist = np.artist.trimmingCharacters(in: .whitespacesAndNewlines)
        let incomingArt = (np.artworkUrl?.trimmingCharacters(in: .whitespacesAndNewlines)).flatMap { $0.isEmpty ? nil : $0 }

        // Ignore transient empty polls so we never wipe a resolved song title/cover back to the station logo.
        if incomingTitle.isEmpty && incomingArtist.isEmpty && incomingArt == nil { return }

        let hasResolvedTrack = !cur.title.isEmpty && cur.title.caseInsensitiveCompare(stationName) != .orderedSame
        let newTitle = !incomingTitle.isEmpty ? incomingTitle : (hasResolvedTrack ? cur.title : stationName)
        let newArtist = !incomingArtist.isEmpty ? incomingArtist : (!incomingTitle.isEmpty ? stationName : (hasResolvedTrack ? cur.artist : stationName))
        let sameTrack = newTitle.caseInsensitiveCompare(cur.title) == .orderedSame &&
            newArtist.caseInsensitiveCompare(cur.artist) == .orderedSame
        let newArt: String? = {
            if let incomingArt { return incomingArt }
            if sameTrack, let existing = cur.artworkUri, !existing.isEmpty { return existing }
            if !sameTrack, let icon = activeRadioStationIcon, !icon.isEmpty { return icon }
            return cur.artworkUri ?? activeRadioStationIcon
        }()
        if cur.title == newTitle && cur.artist == newArtist && cur.artworkUri == newArt { return }
        var updated = cur
        updated.title = newTitle
        updated.artist = newArtist
        updated.album = stationName
        updated.artworkUri = newArt
        currentTrack = updated
        queue = queue.map { $0.id == trackId ? updated : $0 }
        engine.updateNowPlayingMetadata(track: updated, positionMs: positionMs, isPlaying: isPlaying)
    }

    func loadDiscoveryFeed(provider: String, forceRefresh: Bool = false) {
        let key = provider.lowercased()
        let rustProv: String = {
            switch key {
            case "youtube", "youtube_music": return "youtube"
            case "last.fm", "lastfm": return "lastfm"
            default: return key
            }
        }()
        if !forceRefresh, let existing = discoveryFeeds[key], existing.error == nil { return }
        discoveryLoadingProvider = key
        let performFetch: (Bool, Bool) -> Void = { [weak self] force, allowRetryMint in
            guard let self else { return }
            self.bgQueue.async {
                let feed = self.core.dispatchDecode(
                    op: "discovery_fetch",
                    payload: ["provider": rustProv, "force_refresh": force],
                    as: DiscoveryFeed.self
                ) ?? DiscoveryFeed(provider: rustProv, username: "", mixes: [], freshFinds: [], quickPicks: [], artists: [], albums: [], error: "Discovery unavailable")
                let needsMint = rustProv == "spotify" && allowRetryMint && self.accountsStatus.spotifyConnected &&
                    ((feed.error?.contains("SPOTIFY_NEEDS_WEB_SESSION") == true) || (feed.mixes.isEmpty && feed.quickPicks.isEmpty))
                if needsMint {
                    self.ensureSpotifyWebTokens(forceRefresh: true) { ok in
                        if ok {
                            self.bgQueue.async {
                                let retried = self.core.dispatchDecode(
                                    op: "discovery_fetch",
                                    payload: ["provider": rustProv, "force_refresh": true],
                                    as: DiscoveryFeed.self
                                ) ?? feed
                                DispatchQueue.main.async {
                                    self.discoveryFeeds[key] = retried
                                    if self.discoveryLoadingProvider == key { self.discoveryLoadingProvider = nil }
                                }
                            }
                        } else {
                            let cleanFeed = DiscoveryFeed(
                                provider: feed.provider, username: feed.username,
                                mixes: feed.mixes, freshFinds: feed.freshFinds, quickPicks: feed.quickPicks,
                                artists: feed.artists, albums: feed.albums,
                                error: "Could not refresh Spotify Web Player session — re-paste your sp_dc cookie in Accounts."
                            )
                            DispatchQueue.main.async {
                                self.discoveryFeeds[key] = cleanFeed
                                if self.discoveryLoadingProvider == key { self.discoveryLoadingProvider = nil }
                            }
                        }
                    }
                    return
                }
                DispatchQueue.main.async {
                    self.discoveryFeeds[key] = feed
                    if self.discoveryLoadingProvider == key {
                        self.discoveryLoadingProvider = nil
                    }
                }
            }
        }
        // Only mint Spotify tokens up-front on explicit pull-to-refresh; persisted SQLite cache loads in <2ms!
        if forceRefresh && rustProv == "spotify" && accountsStatus.spotifyConnected {
            bgQueue.async { [weak self] in
                guard let self else { return }
                if !self.hasFreshSpotifyWebTokens() {
                    self.ensureSpotifyWebTokens(forceRefresh: true) { _ in performFetch(true, false) }
                } else {
                    performFetch(true, true)
                }
            }
        } else {
            performFetch(forceRefresh, rustProv == "spotify")
        }
    }

    func playDiscoveryTrack(_ track: DiscoveryTrack, sourceLabel: String = "Discovery") {
        playDiscoveryQueue([track], startIndex: 0, sourceLabel: sourceLabel)
    }

    func playDiscoveryQueue(_ discoveryTracks: [DiscoveryTrack], startIndex: Int, sourceLabel: String = "Discovery") {
        guard !discoveryTracks.isEmpty else { return }
        let safeStart = max(0, min(startIndex, discoveryTracks.count - 1))
        let localSnapshot = tracks
        let batchTag = UUID().uuidString.prefix(8)
        var builtQueue: [Track] = []
        builtQueue.reserveCapacity(discoveryTracks.count)

        for (idx, dt) in discoveryTracks.enumerated() {
            if let local = localSnapshot.first(where: {
                $0.title.caseInsensitiveCompare(dt.title) == .orderedSame &&
                ($0.artist.localizedCaseInsensitiveContains(dt.artist) || dt.artist.localizedCaseInsensitiveContains($0.artist))
            }) {
                builtQueue.append(local)
            } else {
                let placeholderId = "disc:\(batchTag):\(idx)"
                pendingDiscoveryTracks[placeholderId] = dt
                builtQueue.append(Track(
                    id: placeholderId,
                    title: dt.title,
                    artist: dt.artist,
                    album: dt.album,
                    genre: "",
                    durationMs: dt.durationMs,
                    uri: "lokal-pending://discovery/\(placeholderId)",
                    artworkUri: dt.artworkUrl,
                    codec: "stream",
                    sampleRateHz: nil,
                    bitDepth: nil,
                    bitrateKbps: nil,
                    qualityTier: "Stream",
                    liked: false,
                    playCount: 0,
                    lastPlayedAt: nil,
                    addedAt: 0,
                    isRemoteStream: true,
                    httpHeaders: [:]
                ))
            }
        }

        unshuffledQueue = builtQueue
        shuffleEnabled = false
        applyQueue(builtQueue, startIndex: safeStart, startPositionMs: 0, autoPlay: true, source: sourceLabel)
    }

    private nonisolated func resolveDiscoveryTrackSync(_ dt: DiscoveryTrack, placeholderId: String) -> Track? {
        if let vid = dt.videoId, !vid.isEmpty {
            let res = core.dispatchRaw(op: "ytm_resolve_stream", payload: ["video_id": vid, "prefer_mp4_only": true])
            if res.ok, let dict = res.data as? [String: Any], let u = dict["stream_url"] as? String, !u.isEmpty {
                let headers = (dict["headers"] as? [String: String]) ?? [:]
                let codec = (dict["codec"] as? String).flatMap { $0.isEmpty ? nil : $0 } ?? "aac"
                let br = (dict["bitrate_kbps"] as? NSNumber)?.intValue
                return Track(
                    id: placeholderId,
                    title: dt.title,
                    artist: dt.artist,
                    album: dt.album,
                    genre: "",
                    durationMs: dt.durationMs,
                    uri: u,
                    artworkUri: dt.artworkUrl,
                    codec: codec,
                    sampleRateHz: nil,
                    bitDepth: nil,
                    bitrateKbps: br,
                    qualityTier: "HIGH",
                    liked: false,
                    playCount: 0,
                    lastPlayedAt: nil,
                    addedAt: 0,
                    isRemoteStream: true,
                    httpHeaders: headers
                )
            }
        }

        let q = "\(dt.artist) \(dt.title)".trimmingCharacters(in: .whitespacesAndNewlines)
        guard !q.isEmpty,
              let res = core.dispatchDecode(op: "online_search_all", payload: ["query": q, "limit": 6], as: OnlineSearchResult.self) else {
            return nil
        }
        for cand in res.tracks {
            if let resolved = resolveOnlineTrackSync(cand, overrideId: placeholderId, fallbackTitle: dt.title, fallbackArtist: dt.artist, fallbackAlbum: dt.album, fallbackArt: dt.artworkUrl) {
                return resolved
            }
        }
        return nil
    }

    private nonisolated func resolveOnlineTrackSync(
        _ online: OnlineTrack,
        overrideId: String? = nil,
        fallbackTitle: String? = nil,
        fallbackArtist: String? = nil,
        fallbackAlbum: String? = nil,
        fallbackArt: String? = nil
    ) -> Track? {
        var finalUrl = online.streamUrl
        var finalHeaders = online.headers
        var finalCodec = online.codec.isEmpty ? "audio" : online.codec
        var finalQuality = online.quality.isEmpty ? "Stream" : online.quality
        var finalSr: Int? = nil
        var finalBd: Int? = nil
        var finalBr: Int? = nil

        if online.sourceId == "ytm" {
            let res = core.dispatchRaw(op: "ytm_resolve_stream", payload: ["video_id": online.id, "prefer_mp4_only": true])
            guard res.ok, let dict = res.data as? [String: Any], let u = dict["stream_url"] as? String, !u.isEmpty else { return nil }
            finalUrl = u
            if let h = dict["headers"] as? [String: String] { finalHeaders = h }
            if let c = dict["codec"] as? String, !c.isEmpty { finalCodec = c }
            finalBr = (dict["bitrate_kbps"] as? NSNumber)?.intValue
            finalQuality = "HIGH"
        } else if online.sourceId == "soundcloud" {
            let res = core.dispatchRaw(op: "soundcloud_resolve_track", payload: ["track_id": online.id, "transcoding_url": online.streamUrl, "allow_ogg_hls": false])
            guard res.ok, let dict = res.data as? [String: Any], let u = dict["stream_url"] as? String, !u.isEmpty else { return nil }
            finalUrl = u
            if let c = dict["codec"] as? String, !c.isEmpty { finalCodec = c }
            if let q = dict["quality"] as? String, !q.isEmpty { finalQuality = q }
            finalBr = (dict["bitrate_kbps"] as? NSNumber)?.intValue
        } else if online.sourceId == "kouzu" {
            let res = core.dispatchRaw(op: "kouzu_resolve_stream", payload: ["video_id": online.id, "prefer_saver": false])
            guard res.ok, let dict = res.data as? [String: Any], let u = dict["stream_url"] as? String, !u.isEmpty else { return nil }
            finalUrl = u
            if let h = dict["headers"] as? [String: String] { finalHeaders = h }
            if let c = dict["codec"] as? String, !c.isEmpty { finalCodec = c }
            if let q = dict["quality"] as? String, !q.isEmpty { finalQuality = q }
            finalBr = (dict["bitrate_kbps"] as? NSNumber)?.intValue
            finalSr = (dict["sample_rate_hz"] as? NSNumber)?.intValue
            finalBd = (dict["bit_depth"] as? NSNumber)?.intValue
        } else if online.sourceId == "monochrome" {
            let res = core.dispatchRaw(op: "monochrome_resolve_stream", payload: ["track_id": online.id])
            guard res.ok, let dict = res.data as? [String: Any], let u = dict["stream_url"] as? String, !u.isEmpty else { return nil }
            finalUrl = u
            if let c = dict["codec"] as? String, !c.isEmpty { finalCodec = c }
            if let q = dict["quality"] as? String, !q.isEmpty { finalQuality = q }
            finalSr = (dict["sample_rate_hz"] as? NSNumber)?.intValue
            finalBd = (dict["bit_depth"] as? NSNumber)?.intValue
        } else if online.sourceId.hasPrefix("http:") {
            let cacheDir = FileManager.default.temporaryDirectory.appendingPathComponent("addon_streams").path
            let res = core.dispatchRaw(op: "http_addon_resolve_stream", payload: ["addon_id": online.sourceId, "track_id": online.id, "cache_dir": cacheDir])
            guard res.ok, let dict = res.data as? [String: Any], let u = dict["stream_url"] as? String, !u.isEmpty else { return nil }
            finalUrl = u
            if let h = dict["headers"] as? [String: String] { finalHeaders = h }
            if let c = dict["codec"] as? String, !c.isEmpty { finalCodec = c }
            if let q = dict["quality"] as? String, !q.isEmpty { finalQuality = q }
        } else if online.needsStreamResolve {
            let res = core.dispatchRaw(op: "soundcloud_resolve_stream", payload: ["transcoding_url": online.streamUrl])
            guard res.ok, let u = (res.data as? [String: Any])?["stream_url"] as? String, !u.isEmpty else { return nil }
            finalUrl = u
        }

        guard !finalUrl.isEmpty else { return nil }
        return Track(
            id: overrideId ?? "online:\(online.sourceId):\(online.id)",
            title: (fallbackTitle?.isEmpty == false) ? fallbackTitle! : online.title,
            artist: (fallbackArtist?.isEmpty == false) ? fallbackArtist! : online.artist,
            album: (fallbackAlbum?.isEmpty == false) ? fallbackAlbum! : online.album,
            genre: "",
            durationMs: online.durationMs,
            uri: finalUrl,
            artworkUri: fallbackArt ?? online.artworkUrl,
            codec: finalCodec,
            sampleRateHz: finalSr,
            bitDepth: finalBd,
            bitrateKbps: finalBr,
            qualityTier: finalQuality,
            liked: false,
            playCount: 0,
            lastPlayedAt: nil,
            addedAt: 0,
            isRemoteStream: !finalUrl.hasPrefix("file://"),
            httpHeaders: finalHeaders
        )
    }

    private func resolveAndLoadQueueItem(at index: Int, autoPlay: Bool) {
        guard queue.indices.contains(index) else { return }
        let placeholder = queue[index]
        guard let dt = pendingDiscoveryTracks[placeholder.id] else {
            playbackError = "Stream unavailable for \(placeholder.title)"
            return
        }
        let targetId = placeholder.id
        resolvingQueueIds.insert(targetId)
        bgQueue.async { [weak self] in
            guard let self else { return }
            let resolved = self.resolveDiscoveryTrackSync(dt, placeholderId: targetId)
            DispatchQueue.main.async {
                self.resolvingQueueIds.remove(targetId)
                guard let resolved else {
                    self.playbackError = "No playable stream found for \(dt.title)"
                    if self.currentTrack?.id == targetId && self.currentIndex + 1 < self.queue.count {
                        self.nextTrack()
                    }
                    return
                }
                self.pendingDiscoveryTracks.removeValue(forKey: targetId)
                if let qIdx = self.queue.firstIndex(where: { $0.id == targetId }) {
                    self.queue[qIdx] = resolved
                }
                if let uIdx = self.unshuffledQueue.firstIndex(where: { $0.id == targetId }) {
                    self.unshuffledQueue[uIdx] = resolved
                }
                if self.currentTrack?.id == targetId {
                    self.currentTrack = resolved
                    self.durationMs = resolved.durationMs
                    if let cast = self.activeCastDevice {
                        self.loadTrackOnActiveCast(cast, track: resolved, startPositionMs: 0, autoPlay: autoPlay)
                    } else {
                        self.engine.loadAndPlay(track: resolved, startPositionMs: 0, autoPlay: autoPlay)
                    }
                    self.onActiveTrackChanged(resolved)
                    self.scheduleUpcomingPrefetch(from: self.currentIndex)
                }
            }
        }
    }

    /// 1:1 Flutter QueuePreResolver 4-song lookahead: pre-resolves +1 immediately and +2..+4 staggered by 1.8s
    /// so Next / auto-advance in Discovery queues plays seamlessly with zero wait.
    private func scheduleUpcomingPrefetch(from activeIndex: Int) {
        prefetchGeneration += 1
        let gen = prefetchGeneration
        let upcomingIndices = (1...4).map { activeIndex + $0 }.filter { queue.indices.contains($0) }
        for (offset, qIdx) in upcomingIndices.enumerated() {
            let item = queue[qIdx]
            guard item.uri.hasPrefix("lokal-pending://"),
                  let dt = pendingDiscoveryTracks[item.id],
                  !resolvingQueueIds.contains(item.id) else { continue }
            let targetId = item.id
            let delaySec: Double = offset == 0 ? 0.15 : Double(offset) * 1.8
            DispatchQueue.main.asyncAfter(deadline: .now() + delaySec) { [weak self] in
                guard let self, self.prefetchGeneration == gen,
                      !self.resolvingQueueIds.contains(targetId),
                      self.queue.contains(where: { $0.id == targetId && $0.uri.hasPrefix("lokal-pending://") }) else { return }
                self.resolvingQueueIds.insert(targetId)
                self.bgQueue.async {
                    let resolved = self.resolveDiscoveryTrackSync(dt, placeholderId: targetId)
                    DispatchQueue.main.async {
                        self.resolvingQueueIds.remove(targetId)
                        guard let resolved else { return }
                        self.pendingDiscoveryTracks.removeValue(forKey: targetId)
                        if let idx = self.queue.firstIndex(where: { $0.id == targetId }) {
                            self.queue[idx] = resolved
                        }
                        if let uIdx = self.unshuffledQueue.firstIndex(where: { $0.id == targetId }) {
                            self.unshuffledQueue[uIdx] = resolved
                        }
                    }
                }
            }
        }
    }

    func resolveArtistPortrait(_ artist: String) {
        let key = artist.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        guard !key.isEmpty, artistPortraits[key] == nil, !pendingPortraits.contains(key) else { return }
        pendingPortraits.insert(key)
        bgQueue.async { [weak self] in
            guard let self else { return }
            let res = self.core.dispatchRaw(op: "artist_portrait_resolve", payload: ["artist": artist])
            let url = (res.data as? [String: Any])?["url"] as? String
            DispatchQueue.main.async {
                self.pendingPortraits.remove(key)
                if let url, !url.isEmpty {
                    self.artistPortraits[key] = url
                }
            }
        }
    }

    func loadFullPlayHistory() {
        bgQueue.async { [weak self] in
            guard let self else { return }
            let entries = self.core.dispatchDecode(op: "play_history_list", payload: ["limit": 500, "offset": 0], as: [PlayHistoryEntry].self) ?? []
            DispatchQueue.main.async {
                self.fullPlayHistory = entries
            }
        }
    }

    func setLibrarySortOrder(_ order: LibrarySortOrder) {
        librarySortOrder = order
        bgQueue.async { [weak self] in
            _ = self?.core.dispatchRaw(op: "set_setting", payload: ["key": "library_sort_order", "value": order.rawValue])
        }
    }

    func setMinTrackDurationSec(_ seconds: Int) {
        let clamped = max(0, seconds)
        minTrackDurationSec = clamped
        bgQueue.async { [weak self] in
            guard let self else { return }
            _ = self.core.dispatchRaw(op: "set_setting", payload: ["key": "min_track_duration_sec", "value": String(clamped)])
            let allTracks = self.core.dispatchDecode(op: "list_tracks", payload: ["limit": 500, "offset": 0], as: [Track].self) ?? []
            let mixes = self.core.dispatchDecode(op: "smart_mixes", as: [SmartMix].self) ?? []
            let q = self.searchQuery
            let hits: [Track] = q.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
                ? allTracks
                : (self.core.dispatchDecode(op: "search_tracks", payload: ["query": q, "limit": 200], as: [Track].self) ?? [])
            DispatchQueue.main.async {
                self.tracks = allTracks
                self.filteredTracks = hits
                self.smartMixes = mixes
            }
        }
    }

    func refreshOutputRoute() {
        let route = engine.currentOutputRoute()
        activeOutputDeviceName = route.name
        activeOutputIconName = route.symbol
    }

    func clearQueue() {
        hasDeferredRestoredTrack = false
        engine.pause()
        unshuffledQueue = []
        queue = []
        currentIndex = -1
        currentTrack = nil
        isPlaying = false
        positionMs = 0
        durationMs = 0
        bgQueue.async { [weak self] in
            _ = self?.core.dispatchRaw(op: "set_setting", payload: ["key": "last_played_snapshot_v1", "value": ""])
        }
    }

    func persistLastPlayed() {
        guard let track = currentTrack, !track.id.hasPrefix("radio:") else { return }
        lastPersistDate = Date()
        var trackDict: [String: Any] = [
            "id": track.id,
            "title": track.title,
            "artist": track.artist,
            "album": track.album,
            "durationMs": track.durationMs,
            "uri": track.uri,
            "codec": track.codec,
            "qualityTier": track.qualityTier,
            "isRemoteStream": track.isRemoteStream
        ]
        if let art = track.artworkUri { trackDict["artworkUri"] = art }
        let snap: [String: Any] = [
            "trackId": track.id,
            "positionMs": max(0, positionMs),
            "currentIndex": max(0, currentIndex),
            "source": playingFrom,
            "queueIds": Array(queue.prefix(200).map(\.id)),
            "trackJson": trackDict
        ]
        guard let data = try? JSONSerialization.data(withJSONObject: snap),
              let jsonStr = String(data: data, encoding: .utf8) else { return }
        bgQueue.async { [weak self] in
            _ = self?.core.dispatchRaw(op: "set_setting", payload: ["key": "last_played_snapshot_v1", "value": jsonStr])
        }
    }

    private func restoreLastPlayedSnapshot(raw: String, libraryTracks: [Track]) {
        guard currentTrack == nil,
              !raw.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty,
              let data = raw.data(using: .utf8),
              let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let trackId = obj["trackId"] as? String, !trackId.isEmpty else { return }
        let byId = Dictionary(libraryTracks.map { ($0.id, $0) }, uniquingKeysWith: { first, _ in first })
        let qIds = obj["queueIds"] as? [String] ?? []
        let restoredQ = qIds.compactMap { byId[$0] }
        let restoredTrack: Track? = byId[trackId] ?? {
            guard let tj = obj["trackJson"] as? [String: Any],
                  let tid = tj["id"] as? String,
                  let uri = tj["uri"] as? String else { return nil }
            return Track(
                id: tid,
                title: tj["title"] as? String ?? "Unknown",
                artist: tj["artist"] as? String ?? "",
                album: tj["album"] as? String ?? "",
                genre: "",
                durationMs: (tj["durationMs"] as? NSNumber)?.int64Value ?? 0,
                uri: uri,
                artworkUri: tj["artworkUri"] as? String,
                codec: tj["codec"] as? String ?? "audio",
                sampleRateHz: nil,
                bitDepth: nil,
                bitrateKbps: nil,
                qualityTier: tj["qualityTier"] as? String ?? "Local",
                liked: false,
                playCount: 0,
                lastPlayedAt: nil,
                addedAt: 0,
                isRemoteStream: tj["isRemoteStream"] as? Bool ?? false,
                httpHeaders: [:]
            )
        }()
        guard let track = restoredTrack else { return }
        let finalQ = restoredQ.isEmpty ? [track] : restoredQ
        let storedIdx = (obj["currentIndex"] as? NSNumber)?.intValue ?? 0
        let finalIdx = (finalQ.indices.contains(storedIdx) && finalQ[storedIdx].id == track.id)
            ? storedIdx
            : (finalQ.firstIndex(where: { $0.id == track.id }) ?? 0)
        let savedPos = max(0, (obj["positionMs"] as? NSNumber)?.int64Value ?? 0)
        let source = (obj["source"] as? String).flatMap { $0.isEmpty ? nil : $0 } ?? "Library"
        hasDeferredRestoredTrack = true
        queue = finalQ
        currentIndex = finalIdx
        currentTrack = track
        positionMs = savedPos
        durationMs = track.durationMs
        playingFrom = source
        isPlaying = false
        updateSignalPath(for: track)
        loadLyrics(for: track, forceNetwork: false)
    }

    func togglePlayPause() {
        if let cast = activeCastDevice, let ctrl = cast.controlUrl {
            let wasPlaying = isPlaying
            isPlaying = !wasPlaying
            let op = wasPlaying ? "cast_dlna_pause" : "cast_dlna_play"
            bgQueue.async { [weak self] in
                _ = self?.core.dispatchRaw(op: op, payload: ["control_url": ctrl])
            }
            return
        }
        if hasDeferredRestoredTrack && !queue.isEmpty {
            applyQueue(queue, startIndex: max(0, currentIndex), startPositionMs: positionMs, autoPlay: true, source: playingFrom)
            return
        }
        if isPlaying {
            engine.pause()
            isPlaying = false
            persistLastPlayed()
        } else {
            engine.play()
            isPlaying = true
        }
    }

    func nextTrack() {
        guard !queue.isEmpty else { return }
        clearRepeatOneOnManualSwitch()
        if let cur = currentTrack {
            recordShuffleVisit(cur.id)
        }
        if currentIndex + 1 < queue.count {
            applyQueue(queue, startIndex: currentIndex + 1, startPositionMs: 0, autoPlay: true, source: playingFrom)
        } else if repeatMode == .all {
            if shuffleEnabled && unshuffledQueue.count > 1 {
                let sourceList = unshuffledQueue
                let srcLabel = playingFrom
                bgQueue.async { [weak self] in
                    let fresh = Self.smartShuffleSync(sourceList, pinTrackId: nil)
                    DispatchQueue.main.async {
                        self?.applyQueue(fresh, startIndex: 0, startPositionMs: 0, autoPlay: true, source: srcLabel)
                    }
                }
            } else {
                applyQueue(queue, startIndex: 0, startPositionMs: 0, autoPlay: true, source: playingFrom)
            }
        }
    }

    func previousTrack() {
        guard !queue.isEmpty else { return }
        if positionMs >= 10_000 {
            seek(to: 0)
            return
        }
        clearRepeatOneOnManualSwitch()
        if let cur = currentTrack {
            recordShuffleVisit(cur.id)
        }
        let prevIdx = currentIndex > 0 ? currentIndex - 1 : (repeatMode == .all ? queue.count - 1 : 0)
        applyQueue(queue, startIndex: prevIdx, startPositionMs: 0, autoPlay: true, source: playingFrom)
    }

    func seek(to ms: Int64) {
        let clamped = max(0, ms)
        positionMs = clamped
        positionAnchorDate = Date()
        if let cast = activeCastDevice, let ctrl = cast.controlUrl {
            bgQueue.async { [weak self] in
                _ = self?.core.dispatchRaw(op: "cast_dlna_seek", payload: ["control_url": ctrl, "position_ms": clamped])
            }
            return
        }
        if hasDeferredRestoredTrack {
            persistLastPlayed()
            return
        }
        engine.seek(to: clamped)
        persistLastPlayed()
    }

    func toggleShuffle() {
        shuffleEnabled.toggle()
        let isNowShuffled = shuffleEnabled
        let sourceList = unshuffledQueue.isEmpty ? queue : unshuffledQueue
        let current = currentTrack
        guard sourceList.count > 1 else { return }

        bgQueue.async { [weak self] in
            let reordered = isNowShuffled
                ? Self.smartShuffleSync(sourceList, pinTrackId: current?.id)
                : sourceList
            let newIdx = current.flatMap { cur in reordered.firstIndex(where: { $0.id == cur.id }) } ?? 0
            DispatchQueue.main.async {
                guard let self else { return }
                self.queue = reordered
                self.currentIndex = newIdx
            }
        }
    }

    func resetShuffleCooldown() {
        bgQueue.async { [weak self] in
            _ = self?.core.dispatchRaw(op: "reset_shuffle_cooldown")
            DispatchQueue.main.async {
                self?.shuffleStatusMessage = "Shuffle cooldown reset"
            }
        }
    }

    private func recordShuffleVisit(_ trackId: String) {
        guard !trackId.isEmpty else { return }
        bgQueue.async { [weak self] in
            _ = self?.core.dispatchRaw(op: "record_shuffle_visit", payload: ["track_id": trackId])
        }
    }

    func cycleRepeat() {
        switch repeatMode {
        case .off: repeatMode = .all
        case .all: repeatMode = .one
        case .one: repeatMode = .off
        }
    }

    func setPlaybackSpeed(_ speed: Float) {
        playbackSpeed = speed
        engine.setPlaybackSpeed(speed)
        if let cur = currentTrack { updateSignalPath(for: cur) }
    }

    func setSleepTimerMinutes(_ minutes: Int?) {
        sleepTimer?.invalidate()
        sleepTimer = nil
        guard let mins = minutes, mins > 0 else {
            sleepTimerRemainingSec = nil
            return
        }
        sleepTimerRemainingSec = mins * 60
        sleepTimer = Timer.scheduledTimer(withTimeInterval: 1.0, repeats: true) { [weak self] timer in
            DispatchQueue.main.async {
                guard let self else {
                    timer.invalidate()
                    return
                }
                if let rem = self.sleepTimerRemainingSec, rem > 1 {
                    self.sleepTimerRemainingSec = rem - 1
                } else {
                    timer.invalidate()
                    self.sleepTimer = nil
                    self.sleepTimerRemainingSec = nil
                    self.engine.pause()
                    self.isPlaying = false
                }
            }
        }
    }

    private func handleTrackEnded() {
        if repeatMode == .one, let cur = currentTrack {
            engine.loadAndPlay(track: cur, startPositionMs: 0, autoPlay: true)
        } else {
            nextTrack()
        }
    }

    private var radioPollTimer: Timer?
    private var radioSearchSeq: Int = 0
    private var lastIcyRaw: String? = nil
    private var pendingPortraits: Set<String> = []

    private func onActiveTrackChanged(_ track: Track) {
        updateSignalPath(for: track)
        loadLyrics(for: track, forceNetwork: false)
        discoverMusicVideo(for: track, force: false)
        recordShuffleVisit(track.id)
        radioPollTimer?.invalidate()
        radioPollTimer = nil
        lastIcyRaw = nil
        if track.id.hasPrefix("radio:") {
            activeMotionCover = nil
            startRadioNowPlayingPoller(for: track)
        } else {
            activeRadioStationName = nil
            activeRadioStationIcon = nil
            activeMotionCover = nil
            resolveMotionCover(for: track)
        }
        bgQueue.async { [weak self] in
            guard let self else { return }
            _ = self.core.dispatchRaw(op: "scrobble_event", payload: [
                "title": track.title,
                "artist": track.artist,
                "album": track.album,
                "duration_ms": track.durationMs,
                "now_playing": true
            ])
            _ = self.core.dispatchRaw(op: "record_play", payload: [
                "track_id": track.id,
                "title": track.title,
                "artist": track.artist,
                "duration_played_ms": max(30_000, track.durationMs)
            ])
            _ = self.core.dispatchRaw(op: "scrobble_event", payload: [
                "title": track.title,
                "artist": track.artist,
                "album": track.album,
                "duration_ms": track.durationMs,
                "now_playing": false
            ])
            let recent = self.core.dispatchDecode(op: "recently_played", payload: ["limit": 20], as: [Track].self) ?? []
            let recapStats = self.core.dispatchDecode(op: "recap_stats", payload: ["top_limit": 5], as: RecapStats.self) ?? .empty
            DispatchQueue.main.async {
                self.recentlyPlayed = recent
                self.recap = recapStats
            }
        }
    }

    // --- EQ & Honest Signal Path ---

    func setEqEnabled(_ enabled: Bool) {
        eqEnabled = enabled
        if let cur = currentTrack { updateSignalPath(for: cur) }
    }

    func selectEqPreset(_ preset: EqPreset) {
        activeEqPresetId = preset.id
        customEqGainsDb = preset.gainsDb
        if preset.id != "flat" { eqEnabled = true }
        if let cur = currentTrack { updateSignalPath(for: cur) }
    }

    func setEqBandGain(index: Int, gainDb: Float) {
        guard customEqGainsDb.indices.contains(index) else { return }
        customEqGainsDb[index] = max(-12, min(12, gainDb))
        activeEqPresetId = "custom"
        eqEnabled = true
        if let cur = currentTrack { updateSignalPath(for: cur) }
    }

    private func updateSignalPath(for track: Track) {
        let route = engine.currentOutputRouteName()
        let eqOn = eqEnabled
        let spd = playbackSpeed
        bgQueue.async { [weak self] in
            guard let self else { return }
            var payload: [String: Any] = [
                "platform": "iOS",
                "engine": "AVFoundation AVPlayer",
                "codec": track.codec,
                "os_mixed": true,
                "exclusive_hardware_transport": false,
                "eq_enabled": eqOn,
                "dsp_enabled": eqOn || abs(spd - 1.0) > 0.005,
                "playback_speed": Double(spd),
                "output_route": track.isRemoteStream ? "LAN Stream → \(route)" : route
            ]
            if let sr = track.sampleRateHz { payload["sample_rate_hz"] = sr }
            if let bd = track.bitDepth { payload["bit_depth"] = bd }
            if let br = track.bitrateKbps { payload["bitrate_kbps"] = br }

            let verdict = self.core.dispatchDecode(op: "evaluate_signal_path", payload: payload, as: SignalPathVerdict.self)
            DispatchQueue.main.async { self.signalPath = verdict }
        }
    }

    // --- Lyrics ---

    func setLyricsAutoFetch(_ enabled: Bool) {
        lyricsAutoFetch = enabled
        bgQueue.async { [weak self] in
            _ = self?.core.dispatchRaw(op: "set_setting", payload: ["key": "lyrics_auto_fetch", "value": enabled ? "true" : "false"])
        }
        if let cur = currentTrack { loadLyrics(for: cur, forceNetwork: enabled) }
    }

    func setInvertTrackSwipe(_ enabled: Bool) {
        invertTrackSwipe = enabled
        bgQueue.async { [weak self] in
            _ = self?.core.dispatchRaw(op: "set_setting", payload: ["key": "swipe_queue_directions_reversed", "value": enabled ? "true" : "false"])
        }
    }

    private func lyricsSyncRank(_ doc: LyricsDocument?) -> Int {
        guard let doc else { return 0 }
        if doc.lines.isEmpty && doc.plainText.isEmpty { return 0 }
        if doc.wordSynced { return 3 }
        if doc.synced { return 2 }
        return 1
    }

    func loadLyrics(for track: Track, forceNetwork: Bool = false) {
        let expectedTrackId = track.id
        let allowNet = forceNetwork || lyricsAutoFetch
        lyricsLoading = true
        lyricsDocument = nil
        activeLyricLineIndex = nil
        lyricsProviderOverride = "auto"
        bgQueue.async { [weak self] in
            guard let self else { return }
            // 1. Check local sidecar & embedded tags FIRST (1:1 Flutter priority: local lyrics always win on auto-load).
            var localDoc: LyricsDocument? = nil
            if let local = LocalLyricsReader.readLocalLyrics(uri: track.uri) {
                if let parsed = self.core.dispatchDecode(
                    op: "parse_lyrics",
                    payload: ["raw": local.raw, "provider": local.provider],
                    as: LyricsDocument.self
                ), (!parsed.lines.isEmpty || !parsed.plainText.isEmpty) {
                    localDoc = parsed
                }
            }
            if let localDoc, !forceNetwork {
                DispatchQueue.main.async {
                    guard self.currentTrack?.id == expectedTrackId else { return }
                    self.lyricsLoading = false
                    self.lyricsDocument = localDoc
                    self.lyricsProviderOverride = "local"
                }
                return
            }
            if let localDoc {
                DispatchQueue.main.async {
                    guard self.currentTrack?.id == expectedTrackId else { return }
                    self.lyricsDocument = localDoc
                }
            }

            // 2. Check local SQLite cache BEFORE any network fetch!
            var basePayload: [String: Any] = [
                "artist": track.artist,
                "title": track.title,
                "album": track.album,
                "allow_network": false
            ]
            if track.durationMs > 0 { basePayload["duration_sec"] = Int(track.durationMs / 1000) }
            if !forceNetwork,
               let cachedDoc = self.core.dispatchDecode(op: "fetch_lyrics", payload: basePayload, as: LyricsDocument.self),
               (!cachedDoc.lines.isEmpty || !cachedDoc.plainText.isEmpty) {
                DispatchQueue.main.async {
                    guard self.currentTrack?.id == expectedTrackId else { return }
                    self.lyricsLoading = false
                    self.lyricsDocument = cachedDoc
                }
                return
            }

            if !allowNet {
                DispatchQueue.main.async {
                    guard self.currentTrack?.id == expectedTrackId else { return }
                    self.lyricsLoading = false
                }
                return
            }

            // 3. Online fetch ONLY when neither local nor cache had lyrics (or user forced refresh).
            basePayload["allow_network"] = true
            let onlineDoc = self.core.dispatchDecode(op: "fetch_lyrics", payload: basePayload, as: LyricsDocument.self)
            let bestDoc = onlineDoc ?? localDoc
            DispatchQueue.main.async {
                guard self.currentTrack?.id == expectedTrackId else { return }
                self.lyricsLoading = false
                self.lyricsDocument = bestDoc
            }
        }
    }

    func loadLyricsFromProvider(for track: Track, provider: String, forceRefresh: Bool = true) {
        lyricsLoading = true
        lyricsProviderOverride = provider
        bgQueue.async { [weak self] in
            guard let self else { return }
            if provider.lowercased() == "local" || provider.lowercased().hasPrefix("local:") {
                var localDoc: LyricsDocument? = nil
                if let local = LocalLyricsReader.readLocalLyrics(uri: track.uri) {
                    if let parsed = self.core.dispatchDecode(
                        op: "parse_lyrics",
                        payload: ["raw": local.raw, "provider": local.provider],
                        as: LyricsDocument.self
                    ), (!parsed.lines.isEmpty || !parsed.plainText.isEmpty) {
                        localDoc = parsed
                    }
                }
                DispatchQueue.main.async {
                    self.lyricsLoading = false
                    if let localDoc { self.lyricsDocument = localDoc }
                }
                return
            }
            var payload: [String: Any] = [
                "artist": track.artist,
                "title": track.title,
                "album": track.album,
                "provider": provider,
                "force_refresh": forceRefresh
            ]
            if track.durationMs > 0 { payload["duration_sec"] = Int(track.durationMs / 1000) }
            let doc = self.core.dispatchDecode(op: "fetch_lyrics_provider", payload: payload, as: LyricsDocument.self)
            DispatchQueue.main.async {
                self.lyricsLoading = false
                if let doc { self.lyricsDocument = doc }
            }
        }
    }

    func searchLyricsOnline(query: String, artist: String?, title: String?, completion: @escaping ([LyricsSearchCandidate]) -> Void) {
        bgQueue.async { [weak self] in
            guard let self else {
                DispatchQueue.main.async { completion([]) }
                return
            }
            var payload: [String: Any] = ["query": query]
            if let artist, !artist.isEmpty { payload["artist"] = artist }
            if let title, !title.isEmpty { payload["title"] = title }
            let res = self.core.dispatchDecode(op: "search_lyrics_online", payload: payload, as: [LyricsSearchCandidate].self) ?? []
            DispatchQueue.main.async { completion(res) }
        }
    }

    func applyLyricsCandidate(for track: Track, candidate: LyricsSearchCandidate) {
        let format = (candidate.syncedLyrics?.isEmpty == false) ? "lrc" : "plain"
        guard let raw = candidate.syncedLyrics ?? candidate.plainLyrics, !raw.isEmpty else { return }
        lyricsLoading = true
        bgQueue.async { [weak self] in
            guard let self else { return }
            let payload: [String: Any] = [
                "artist": track.artist,
                "title": track.title,
                "album": track.album,
                "provider": candidate.provider,
                "format": format,
                "raw": raw
            ]
            let doc = self.core.dispatchDecode(op: "apply_lyrics_candidate", payload: payload, as: LyricsDocument.self)
            DispatchQueue.main.async {
                self.lyricsLoading = false
                if let doc { self.lyricsDocument = doc }
            }
        }
    }

    func discoverMusicVideo(for track: Track, force: Bool = false) {
        let expectedId = track.id
        matchedMusicVideoId = nil
        musicVideoLoading = true
        bgQueue.async { [weak self] in
            guard let self else { return }
            let payload: [String: Any] = [
                "track_id": track.id,
                "artist": track.artist,
                "title": track.title,
                "duration_ms": track.durationMs,
                "force": force
            ]
            let res = self.core.dispatchDecode(op: "find_music_video", payload: payload, as: MusicVideoMatch.self)
            DispatchQueue.main.async {
                if self.currentTrack?.id == expectedId {
                    self.matchedMusicVideoId = res?.videoId
                    self.musicVideoLoading = false
                }
            }
        }
    }

    func pauseForVideo() -> Bool {
        let wasPlaying = isPlaying
        if wasPlaying {
            engine.pause()
            isPlaying = false
        }
        return wasPlaying
    }

    func resumeAfterVideo(_ shouldResume: Bool) {
        if shouldResume && !isPlaying {
            engine.play()
            isPlaying = true
        }
    }

    func refreshHome() {
        coverFlowSeed = Int.random(in: 1...Int(Int32.max))
        coverFlowIndex = nil
        bgQueue.async { [weak self] in
            guard let self else { return }
            let mixes = self.core.dispatchDecode(op: "smart_mixes", payload: [:], as: [SmartMix].self) ?? []
            let rec = self.core.dispatchDecode(op: "recently_played", payload: ["limit": 24], as: [Track].self) ?? []
            DispatchQueue.main.async {
                if !mixes.isEmpty { self.smartMixes = mixes }
                if !rec.isEmpty { self.recentlyPlayed = rec }
            }
        }
    }

    func toggleDiscoveryProvider(_ id: String) {
        if enabledDiscoveryProviders.contains(id) {
            enabledDiscoveryProviders.remove(id)
        } else {
            enabledDiscoveryProviders.insert(id)
        }
    }

    func toggleDiscoveryShelf(_ id: String) {
        if hiddenDiscoveryShelves.contains(id) {
            hiddenDiscoveryShelves.remove(id)
        } else {
            hiddenDiscoveryShelves.insert(id)
        }
    }

    func moveDiscoveryShelf(from source: IndexSet, to destination: Int) {
        discoveryShelfOrder.move(fromOffsets: source, toOffset: destination)
        let joined = discoveryShelfOrder.joined(separator: ",")
        bgQueue.async { [weak self] in
            _ = self?.core.dispatchRaw(op: "set_setting", payload: ["key": "discovery_shelf_order", "value": joined])
        }
    }

    /// 1:1 port of Desktop Electron `src/lyrics/timing.js::focusRowUntilVocalsFinish`:
    /// leads focus by 300ms unless an earlier sung line's lead or backing vocals are still singing.
    private func computeActiveLine(posMs: Int64) -> Int? {
        guard let lines = lyricsDocument?.lines, !lines.isEmpty else {
            return nil
        }
        let targetMs = posMs + 300
        guard targetMs >= lines[0].startMs else { return nil }
        var lo = 0
        var hi = lines.count
        while lo < hi {
            let mid = (lo + hi) / 2
            if lines[mid].startMs <= targetMs { lo = mid + 1 } else { hi = mid }
        }
        let latest = max(0, lo - 1)
        if latest > 0 {
            for i in stride(from: latest - 1, through: 0, by: -1) {
                let line = lines[i]
                if line.isGap || line.isBacking || line.startMs > posMs { continue }
                let leadEnd = line.words.last?.endMs ?? (line.endStated ? line.endMs : nil)
                let bgEnd = line.backgroundWords.last?.endMs
                let knownEnd = max(leadEnd ?? -1, bgEnd ?? -1)
                if knownEnd > posMs { return i }
            }
        }
        return latest
    }

    // --- Theme & Auto Discovery ---

    func setAccentTheme(_ theme: AccentTheme) {
        accentTheme = theme
        bgQueue.async { [weak self] in
            _ = self?.core.dispatchRaw(op: "set_setting", payload: ["key": "accent_theme", "value": theme.rawValue])
        }
    }

    func setLinkAutoDiscovery(_ enabled: Bool) {
        linkAutoDiscovery = enabled
        bgQueue.async { [weak self] in
            _ = self?.core.dispatchRaw(op: "set_setting", payload: ["key": "link_auto_discovery", "value": enabled ? "true" : "false"])
        }
        if enabled && !linkDiscoveryRunning {
            toggleLinkDiscovery()
        } else if !enabled && linkDiscoveryRunning {
            toggleLinkDiscovery()
        }
    }

    // --- Lokal Link v2 Discovery, Remote & Seamless Handoff ---

    func toggleLinkDiscovery() {
        if linkDiscoveryRunning {
            discoveryTimer?.invalidate()
            discoveryTimer = nil
            bgQueue.async { [weak self] in _ = self?.core.dispatchRaw(op: "link_stop_discovery") }
            linkDiscoveryRunning = false
        } else {
            bgQueue.async { [weak self] in
                guard let self else { return }
                let res = self.core.dispatchRaw(op: "link_start_discovery")
                let started = (res.data as? [String: Any])?["running"] as? Bool ?? false
                DispatchQueue.main.async {
                    self.linkDiscoveryRunning = started
                    self.linkStatusMessage = started ? "Listening for Lokal Desktop on UDP 47832" : "UDP discovery unavailable"
                    if started { self.startDiscoveryTimer() }
                }
            }
        }
    }

    private func startDiscoveryTimer() {
        discoveryTimer?.invalidate()
        discoveryTimer = Timer.scheduledTimer(withTimeInterval: 1.5, repeats: true) { [weak self] _ in
            guard let self else { return }
            self.bgQueue.async {
                let res = self.core.dispatchRaw(op: "link_discovered_devices")
                guard let dict = res.data as? [String: Any],
                      let rawList = dict["devices"],
                      let jsonData = try? JSONSerialization.data(withJSONObject: rawList),
                      let parsed = try? JSONDecoder().decode([DiscoveredDevice].self, from: jsonData) else { return }
                DispatchQueue.main.async { self.discoveredDevices = parsed }
            }
        }
    }

    func connectDesktop(hostOrUrl: String, pin: String? = nil) {
        let trimmed = hostOrUrl.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return }
        let normalized: String
        if trimmed.hasPrefix("http://") || trimmed.hasPrefix("https://") {
            normalized = trimmed.trimmingCharacters(in: CharacterSet(charactersIn: "/"))
        } else if trimmed.contains(":") {
            normalized = "http://\(trimmed)"
        } else {
            normalized = "http://\(trimmed):47831"
        }
        let effPin = (pin ?? remotePin).trimmingCharacters(in: .whitespacesAndNewlines)
        remotePin = effPin
        linkStatusMessage = "Connecting to \(normalized)…"

        let devId = self.deviceId
        let devName = UIDevice.current.name
        bgQueue.async { [weak self] in
            let core = LokalCoreBridge.shared
            var payload: [String: Any] = ["base_url": normalized]
            if !effPin.isEmpty { payload["pin"] = effPin }
            let infoRes = core.dispatchRaw(op: "link_info", payload: payload)
            guard infoRes.ok, let info = infoRes.data as? [String: Any] else {
                DispatchQueue.main.async { self?.linkStatusMessage = "Connection failed: \(infoRes.error ?? "unreachable")" }
                return
            }
            let name = (info["name"] as? String) ?? normalized
            var regPayload = payload
            regPayload["device_id"] = devId
            regPayload["device_name"] = devName
            regPayload["platform"] = "ios"
            _ = core.dispatchRaw(op: "link_register_device", payload: regPayload)

            DispatchQueue.main.async {
                guard let self else { return }
                self.remoteState.connected = true
                self.remoteState.deviceName = name
                self.remoteState.baseUrl = normalized
                self.linkStatusMessage = "Connected to \(name)"
                self.startRemotePolling(baseUrl: normalized, pin: effPin)
            }
        }
    }

    func disconnectDesktop() {
        remoteTimer?.invalidate()
        remoteTimer = nil
        remoteState = DesktopRemoteState()
        remoteQueue = []
        remoteLibraryResults = []
        linkStatusMessage = "Disconnected from Desktop"
    }

    private func startRemotePolling(baseUrl: String, pin: String) {
        remoteTimer?.invalidate()
        remoteTimer = Timer.scheduledTimer(withTimeInterval: 1.0, repeats: true) { [weak self] _ in
            guard let self else { return }
            self.bgQueue.async {
                var payload: [String: Any] = ["base_url": baseUrl]
                if !pin.isEmpty { payload["pin"] = pin }

                if let st = self.core.dispatchRaw(op: "link_state", payload: payload).data as? [String: Any] {
                    let trackDict = (st["track"] as? [String: Any]) ?? (st["current_track"] as? [String: Any])
                    let playing = (st["playing"] as? Bool) ?? (st["is_playing"] as? Bool) ?? false
                    let title = (trackDict?["title"] as? String) ?? (st["title"] as? String) ?? ""
                    let artist = (trackDict?["artist"] as? String) ?? (st["artist"] as? String) ?? ""
                    let album = (trackDict?["album"] as? String) ?? (st["album"] as? String) ?? ""
                    let posMs = (st["position_ms"] as? NSNumber)?.int64Value ?? 0
                    let durMs = (st["duration_ms"] as? NSNumber)?.int64Value ?? (trackDict?["duration_ms"] as? NSNumber)?.int64Value ?? 0
                    let vol = (st["volume"] as? NSNumber)?.floatValue ?? 1.0
                    let shuf = (st["shuffle"] as? Bool) ?? false
                    let rep = (st["repeat"] as? String) ?? "off"
                    let liked = (st["liked"] as? Bool) ?? false
                    let spd = (st["speed"] as? NSNumber)?.floatValue ?? 1.0
                    let rawArt = (trackDict?["artwork_url"] as? String) ?? (st["artwork_url"] as? String)
                    let resolvedArt = Self.resolveRemoteUrl(baseUrl: baseUrl, path: rawArt, pin: pin)
                    DispatchQueue.main.async {
                        self.remoteState.playing = playing
                        self.remoteState.title = title
                        self.remoteState.artist = artist
                        self.remoteState.album = album
                        self.remoteState.artworkUrl = resolvedArt
                        self.remoteState.positionMs = posMs
                        self.remoteState.durationMs = durMs
                        self.remoteState.volume = vol
                        self.remoteState.shuffle = shuf
                        self.remoteState.repeatMode = rep
                        self.remoteState.liked = liked
                        self.remoteState.speed = spd
                        self.remoteState.syncedAt = Date()
                    }
                }

                if let qDict = self.core.dispatchRaw(op: "link_queue", payload: payload).data as? [String: Any],
                   let arr = (qDict["queue"] as? [[String: Any]]) ?? (qDict["items"] as? [[String: Any]]) {
                    let curIdx = (qDict["current_index"] as? Int) ?? -1
                    let items = arr.enumerated().map { (idx, it) in
                        let durMs = (it["duration_ms"] as? NSNumber)?.int64Value
                            ?? ((it["duration_secs"] as? NSNumber).map { Int64($0.doubleValue * 1000.0) })
                            ?? 0
                        return DesktopQueueItem(
                            id: (it["id"] as? String) ?? (it["track_id"] as? String) ?? "\(idx)",
                            title: (it["title"] as? String) ?? "Unknown",
                            artist: (it["artist"] as? String) ?? "",
                            album: (it["album"] as? String) ?? "",
                            durationMs: max(0, durMs),
                            isCurrent: idx == curIdx || ((it["is_current"] as? Bool) ?? false)
                        )
                    }
                    DispatchQueue.main.async { self.remoteQueue = items }
                }
            }
        }
    }

    func sendDesktopCommand(_ command: String, args: [String: Any]? = nil) {
        guard remoteState.connected, !remoteState.baseUrl.isEmpty else { return }
        let baseUrl = remoteState.baseUrl
        let pin = remotePin
        bgQueue.async { [weak self] in
            var payload: [String: Any] = ["base_url": baseUrl, "command": command]
            if !pin.isEmpty { payload["pin"] = pin }
            if let args { payload["args"] = args }
            _ = self?.core.dispatchRaw(op: "link_command", payload: payload)
        }
    }

    func searchDesktopLibrary(_ query: String) {
        guard remoteState.connected, !remoteState.baseUrl.isEmpty else { return }
        let baseUrl = remoteState.baseUrl
        let pin = remotePin
        bgQueue.async { [weak self] in
            guard let self else { return }
            var payload: [String: Any] = ["base_url": baseUrl, "query": query]
            if !pin.isEmpty { payload["pin"] = pin }
            if let dict = self.core.dispatchRaw(op: "link_library", payload: payload).data as? [String: Any],
               let arr = (dict["tracks"] as? [[String: Any]]) ?? (dict["items"] as? [[String: Any]]) {
                let items = arr.enumerated().map { (idx, t) in
                    let durMs = (t["duration_ms"] as? NSNumber)?.int64Value
                        ?? ((t["duration_secs"] as? NSNumber).map { Int64($0.doubleValue * 1000.0) })
                        ?? 0
                    return DesktopQueueItem(
                        id: (t["id"] as? String) ?? (t["track_id"] as? String) ?? "\(idx)",
                        title: (t["title"] as? String) ?? "Unknown",
                        artist: (t["artist"] as? String) ?? "",
                        album: (t["album"] as? String) ?? "",
                        durationMs: max(0, durMs),
                        isCurrent: false
                    )
                }
                DispatchQueue.main.async { self.remoteLibraryResults = items }
            }
        }
    }

    /// 1-Tap Seamless Handoff: Pull Desktop playback & queue onto iPhone at exact millisecond.
    func handoffPullToPhone() {
        guard remoteState.connected, !remoteState.baseUrl.isEmpty else { return }
        let baseUrl = remoteState.baseUrl
        let pin = remotePin
        isHandoffBusy = true
        linkStatusMessage = "Pulling playback to this iPhone…"
        bgQueue.async { [weak self] in
            guard let self else { return }
            var payload: [String: Any] = ["base_url": baseUrl]
            if !pin.isEmpty { payload["pin"] = pin }
            let res = self.core.dispatchRaw(op: "link_handoff_pull", payload: payload)
            guard res.ok, let obj = res.data as? [String: Any] else {
                DispatchQueue.main.async {
                    self.isHandoffBusy = false
                    self.linkStatusMessage = "Handoff pull failed: \(res.error ?? "error")"
                }
                return
            }
            let posMs = (obj["position_ms"] as? NSNumber)?.int64Value ?? 0
            let topStream = obj["stream_url"] as? String
            let topArt = obj["artwork_url"] as? String
            var handoffTracks: [Track] = []
            if let tDict = obj["track"] as? [String: Any],
               let parsed = Self.parseHandoffTrack(tDict, fallbackStream: topStream, fallbackArt: topArt) {
                handoffTracks.append(parsed)
            }
            if let qArr = obj["queue"] as? [[String: Any]] {
                for qDict in qArr {
                    if let parsed = Self.parseHandoffTrack(qDict, fallbackStream: nil, fallbackArt: nil),
                       !handoffTracks.contains(where: { $0.id == parsed.id }) {
                        handoffTracks.append(parsed)
                    }
                }
            }
            DispatchQueue.main.async {
                self.isHandoffBusy = false
                if !handoffTracks.isEmpty {
                    self.playQueue(
                        handoffTracks,
                        startIndex: 0,
                        startPositionMs: posMs,
                        autoPlay: true,
                        source: "Remote Desktop",
                        keepShuffleOrder: true
                    )
                    self.linkStatusMessage = "Playing on iPhone from \(formatTimeMs(posMs))"
                } else {
                    self.linkStatusMessage = "No active streamable track on Desktop"
                }
            }
        }
    }

    /// 1-Tap Seamless Handoff: Send iPhone playback cleanly back to Desktop.
    func handoffPushToDesktop() {
        guard remoteState.connected, !remoteState.baseUrl.isEmpty, let track = currentTrack else { return }
        let baseUrl = remoteState.baseUrl
        let pin = remotePin
        let posMs = positionMs
        isHandoffBusy = true
        linkStatusMessage = "Sending playback to \(remoteState.deviceName)…"
        bgQueue.async { [weak self] in
            guard let self else { return }
            var payload: [String: Any] = [
                "base_url": baseUrl,
                "track_id": track.id,
                "title": track.title,
                "artist": track.artist,
                "position_ms": posMs,
                "play": true
            ]
            if !pin.isEmpty { payload["pin"] = pin }
            let res = self.core.dispatchRaw(op: "link_handoff_push", payload: payload)
            DispatchQueue.main.async {
                self.isHandoffBusy = false
                if res.ok {
                    self.engine.pause()
                    self.isPlaying = false
                    self.linkStatusMessage = "Sent '\(track.title)' to \(self.remoteState.deviceName)"
                } else {
                    self.linkStatusMessage = "Handoff push failed: \(res.error ?? "error")"
                }
            }
        }
    }

    nonisolated private static func resolveRemoteUrl(baseUrl: String, path: String?, pin: String) -> String? {
        guard let raw = path?.trimmingCharacters(in: .whitespacesAndNewlines), !raw.isEmpty else {
            return nil
        }
        var full: String
        if raw.hasPrefix("http://") || raw.hasPrefix("https://") {
            full = raw
        } else {
            let cleanBase = baseUrl.trimmingCharacters(in: CharacterSet(charactersIn: "/"))
            let cleanPath = raw.hasPrefix("/") ? raw : "/\(raw)"
            full = cleanBase + cleanPath
        }
        if !pin.isEmpty && !full.contains("pin=") {
            full += (full.contains("?") ? "&" : "?") + "pin=" + pin
        }
        return full
    }

    nonisolated private static func parseHandoffTrack(_ dict: [String: Any], fallbackStream: String?, fallbackArt: String?) -> Track? {
        guard let stream = (dict["stream_url"] as? String) ?? fallbackStream, !stream.isEmpty else {
            return nil
        }
        let codec = ((dict["codec"] as? String) ?? (dict["quality"] as? String) ?? "audio").lowercased()
        let durMs = (dict["duration_ms"] as? NSNumber)?.int64Value
            ?? ((dict["duration_secs"] as? NSNumber).map { Int64($0.doubleValue * 1000.0) })
            ?? 0
        return Track(
            id: (dict["id"] as? String) ?? (dict["track_id"] as? String) ?? stream,
            title: (dict["title"] as? String) ?? "Unknown Track",
            artist: (dict["artist"] as? String) ?? "Unknown Artist",
            album: (dict["album"] as? String) ?? "Desktop Handoff",
            genre: "",
            durationMs: max(0, durMs),
            uri: stream,
            artworkUri: (dict["artwork_url"] as? String) ?? fallbackArt,
            codec: codec,
            sampleRateHz: (dict["sample_rate_hz"] as? NSNumber)?.intValue,
            bitDepth: (dict["bit_depth"] as? NSNumber)?.intValue,
            bitrateKbps: (dict["bitrate_kbps"] as? NSNumber)?.intValue,
            qualityTier: ["flac", "alac", "wav", "aiff", "dsf"].contains(codec) ? "Lossless" : "High",
            liked: false,
            playCount: 0,
            lastPlayedAt: nil,
            addedAt: 0,
            isRemoteStream: true
        )
    }

    // --- Real Accounts, Online Sources, HTTP Add-ons, Network Servers & Radio ---

    func refreshAccountsAndSources() {
        bgQueue.async { [weak self] in
            guard let self else { return }
            let acc = self.core.dispatchDecode(op: "accounts_status", as: AccountsStatus.self) ?? .empty
            let cfg = self.core.dispatchDecode(op: "sources_get_config", as: OnlineSourceConfig.self) ?? .defaultConfig
            let addons = self.core.dispatchDecode(op: "http_addons_list", as: [HttpAddon].self) ?? []
            let servers = self.core.dispatchDecode(op: "network_servers_list", as: [NetworkServer].self) ?? []
            DispatchQueue.main.async {
                self.accountsStatus = acc
                self.onlineSourceConfig = cfg
                self.httpAddons = addons
                self.networkServers = servers
            }
        }
    }

    func connectListenBrainz(token: String, completion: @escaping (Result<String, Error>) -> Void) {
        bgQueue.async { [weak self] in
            guard let self else { return }
            let res = self.core.dispatchRaw(op: "lb_connect", payload: ["token": token])
            let acc = self.core.dispatchDecode(op: "accounts_status", as: AccountsStatus.self) ?? .empty
            DispatchQueue.main.async {
                self.accountsStatus = acc
                if res.ok {
                    let user = (res.data as? [String: Any])?["username"] as? String ?? ""
                    completion(.success(user))
                } else {
                    completion(.failure(Self.simpleError(res.error ?? "ListenBrainz connection failed")))
                }
            }
        }
    }

    func disconnectListenBrainz() {
        bgQueue.async { [weak self] in
            guard let self else { return }
            _ = self.core.dispatchRaw(op: "lb_disconnect")
            let acc = self.core.dispatchDecode(op: "accounts_status", as: AccountsStatus.self) ?? .empty
            DispatchQueue.main.async { self.accountsStatus = acc }
        }
    }

    func saveLastFmKeys(apiKey: String, sharedSecret: String, completion: @escaping (Result<Void, Error>) -> Void) {
        bgQueue.async { [weak self] in
            guard let self else { return }
            let res = self.core.dispatchRaw(op: "lastfm_save_keys", payload: ["api_key": apiKey, "shared_secret": sharedSecret])
            let acc = self.core.dispatchDecode(op: "accounts_status", as: AccountsStatus.self) ?? .empty
            DispatchQueue.main.async {
                self.accountsStatus = acc
                if res.ok { completion(.success(())) }
                else { completion(.failure(Self.simpleError(res.error ?? "Could not save keys"))) }
            }
        }
    }

    func requestLastFmAuth(completion: @escaping (Result<String, Error>) -> Void) {
        bgQueue.async { [weak self] in
            guard let self else { return }
            let res = self.core.dispatchRaw(op: "lastfm_request_token")
            DispatchQueue.main.async {
                if res.ok, let url = (res.data as? [String: Any])?["auth_url"] as? String, !url.isEmpty {
                    completion(.success(url))
                } else {
                    completion(.failure(Self.simpleError(res.error ?? "Could not start Last.fm authorization")))
                }
            }
        }
    }

    func completeLastFmAuth(completion: @escaping (Result<String, Error>) -> Void) {
        bgQueue.async { [weak self] in
            guard let self else { return }
            let res = self.core.dispatchRaw(op: "lastfm_exchange_session")
            let acc = self.core.dispatchDecode(op: "accounts_status", as: AccountsStatus.self) ?? .empty
            DispatchQueue.main.async {
                self.accountsStatus = acc
                if res.ok {
                    let user = (res.data as? [String: Any])?["username"] as? String ?? ""
                    completion(.success(user))
                } else {
                    completion(.failure(Self.simpleError(res.error ?? "Authorization not completed yet")))
                }
            }
        }
    }

    func disconnectLastFm() {
        bgQueue.async { [weak self] in
            guard let self else { return }
            _ = self.core.dispatchRaw(op: "lastfm_disconnect")
            let acc = self.core.dispatchDecode(op: "accounts_status", as: AccountsStatus.self) ?? .empty
            DispatchQueue.main.async { self.accountsStatus = acc }
        }
    }

    func saveSpotifySession(cookie: String, username: String?, completion: @escaping (Result<Void, Error>) -> Void) {
        bgQueue.async { [weak self] in
            guard let self else { return }
            var payload: [String: Any] = ["cookie": cookie]
            if let u = username, !u.isEmpty { payload["username"] = u }
            let res = self.core.dispatchRaw(op: "spotify_save_session", payload: payload)
            let acc = self.core.dispatchDecode(op: "accounts_status", as: AccountsStatus.self) ?? .empty
            DispatchQueue.main.async {
                self.accountsStatus = acc
                if res.ok {
                    completion(.success(()))
                    self.ensureSpotifyWebTokens(forceRefresh: true) { ok in
                        if ok {
                            DispatchQueue.main.async {
                                self.loadDiscoveryFeed(provider: "spotify", forceRefresh: true)
                                if let cur = self.currentTrack { self.resolveMotionCover(for: cur) }
                            }
                        }
                    }
                }
                else { completion(.failure(Self.simpleError(res.error ?? "Failed to save Spotify session"))) }
            }
        }
    }

    func updateSpotifyFlags(autoUpdatePlaylists: Bool? = nil, syncLikes: Bool? = nil) {
        var payload: [String: Any] = [:]
        if let v = autoUpdatePlaylists { payload["auto_update_playlists"] = v }
        if let v = syncLikes { payload["sync_likes"] = v }
        bgQueue.async { [weak self] in
            guard let self else { return }
            _ = self.core.dispatchRaw(op: "spotify_update_flags", payload: payload)
            let acc = self.core.dispatchDecode(op: "accounts_status", as: AccountsStatus.self) ?? .empty
            DispatchQueue.main.async { self.accountsStatus = acc }
        }
    }

    func disconnectSpotify() {
        bgQueue.async { [weak self] in
            guard let self else { return }
            _ = self.core.dispatchRaw(op: "spotify_disconnect")
            let acc = self.core.dispatchDecode(op: "accounts_status", as: AccountsStatus.self) ?? .empty
            DispatchQueue.main.async { self.accountsStatus = acc }
        }
    }

    func saveYtmSession(cookiesJson: String, visitorData: String?, clientVersion: String?, username: String?, completion: @escaping (Result<Void, Error>) -> Void) {
        var payload: [String: Any] = ["cookies_json": cookiesJson]
        if let v = visitorData, !v.isEmpty { payload["visitor_data"] = v }
        if let v = clientVersion, !v.isEmpty { payload["client_version"] = v }
        if let v = username, !v.isEmpty { payload["username"] = v }
        bgQueue.async { [weak self] in
            guard let self else { return }
            let res = self.core.dispatchRaw(op: "ytm_save_session", payload: payload)
            let acc = self.core.dispatchDecode(op: "accounts_status", as: AccountsStatus.self) ?? .empty
            DispatchQueue.main.async {
                self.accountsStatus = acc
                if res.ok { completion(.success(())) }
                else { completion(.failure(Self.simpleError(res.error ?? "Failed to save YouTube Music session"))) }
            }
        }
    }

    func disconnectYtm() {
        bgQueue.async { [weak self] in
            guard let self else { return }
            _ = self.core.dispatchRaw(op: "ytm_disconnect")
            let acc = self.core.dispatchDecode(op: "accounts_status", as: AccountsStatus.self) ?? .empty
            DispatchQueue.main.async { self.accountsStatus = acc }
        }
    }

    func updateOnlineSources(
        kouzuEnabled: Bool? = nil,
        monochromeEnabled: Bool? = nil,
        soundcloudEnabled: Bool? = nil,
        ytmCatalogueEnabled: Bool? = nil,
        sourcePriority: [String]? = nil
    ) {
        var payload: [String: Any] = [:]
        if let v = kouzuEnabled { payload["kouzu_enabled"] = v }
        if let v = monochromeEnabled { payload["monochrome_enabled"] = v }
        if let v = soundcloudEnabled { payload["soundcloud_enabled"] = v }
        if let v = ytmCatalogueEnabled { payload["ytm_catalogue_enabled"] = v }
        if let v = sourcePriority { payload["source_priority"] = v }
        bgQueue.async { [weak self] in
            guard let self else { return }
            let cfg = self.core.dispatchDecode(op: "sources_update_config", payload: payload, as: OnlineSourceConfig.self) ?? .defaultConfig
            DispatchQueue.main.async { self.onlineSourceConfig = cfg }
        }
    }

    func setKouzuKey(_ key: String, completion: @escaping (Result<Bool, Error>) -> Void) {
        bgQueue.async { [weak self] in
            guard let self else { return }
            let res = self.core.dispatchRaw(op: "kouzu_set_key", payload: ["api_key": key])
            let cfg = self.core.dispatchDecode(op: "sources_get_config", as: OnlineSourceConfig.self) ?? .defaultConfig
            DispatchQueue.main.async {
                self.onlineSourceConfig = cfg
                if res.ok {
                    let hasKey = (res.data as? [String: Any])?["has_key"] as? Bool ?? false
                    completion(.success(hasKey))
                } else {
                    completion(.failure(Self.simpleError(res.error ?? "Could not save Kouzu key")))
                }
            }
        }
    }

    func checkKouzuUsage(completion: @escaping (Result<String, Error>) -> Void) {
        bgQueue.async { [weak self] in
            guard let self else { return }
            let res = self.core.dispatchRaw(op: "kouzu_check_usage")
            DispatchQueue.main.async {
                if res.ok, let dict = res.data as? [String: Any] {
                    let used = dict["usageToday"] ?? dict["used"] ?? dict["requests_used"] ?? dict["count"]
                    let limit = dict["dailyLimit"] ?? dict["streamLimit"] ?? dict["limit"] ?? dict["quota"] ?? dict["max"]
                    let remaining = dict["remainingToday"]
                    if let u = used, let l = limit {
                        let rem = remaining.map { " (\($0) left)" } ?? ""
                        completion(.success("Today: \(u) / \(l)\(rem)"))
                    } else if let u = used {
                        completion(.success("Today: \(u)"))
                    } else {
                        completion(.success("API key valid"))
                    }
                } else {
                    completion(.failure(Self.simpleError(res.error ?? "Usage check failed")))
                }
            }
        }
    }

    func addHttpAddon(url: String, signingKey: String, completion: @escaping (Result<HttpAddon, Error>) -> Void) {
        bgQueue.async { [weak self] in
            guard let self else { return }
            let res = self.core.dispatchDecode(op: "http_addon_add", payload: ["url": url, "signing_key": signingKey], as: HttpAddon.self)
            let list = self.core.dispatchDecode(op: "http_addons_list", as: [HttpAddon].self) ?? []
            DispatchQueue.main.async {
                self.httpAddons = list
                if let addon = res { completion(.success(addon)) }
                else { completion(.failure(Self.simpleError("Could not verify HTTP add-on manifest"))) }
            }
        }
    }

    func toggleHttpAddon(id: String, enabled: Bool) {
        bgQueue.async { [weak self] in
            guard let self else { return }
            _ = self.core.dispatchRaw(op: "http_addon_toggle", payload: ["id": id, "enabled": enabled])
            let list = self.core.dispatchDecode(op: "http_addons_list", as: [HttpAddon].self) ?? []
            DispatchQueue.main.async { self.httpAddons = list }
        }
    }

    func deleteHttpAddon(id: String) {
        bgQueue.async { [weak self] in
            guard let self else { return }
            _ = self.core.dispatchRaw(op: "http_addon_delete", payload: ["id": id])
            let list = self.core.dispatchDecode(op: "http_addons_list", as: [HttpAddon].self) ?? []
            DispatchQueue.main.async { self.httpAddons = list }
        }
    }

    func saveNetworkServer(label: String, protocolName: String, baseUrl: String, username: String, password: String, completion: @escaping (Result<NetworkServer, Error>) -> Void) {
        let payload: [String: Any] = [
            "label": label,
            "protocol": protocolName,
            "base_url": baseUrl,
            "username": username,
            "password": password
        ]
        bgQueue.async { [weak self] in
            guard let self else { return }
            let res = self.core.dispatchRaw(op: "network_server_save", payload: payload)
            let list = self.core.dispatchDecode(op: "network_servers_list", as: [NetworkServer].self) ?? []
            DispatchQueue.main.async {
                self.networkServers = list
                if res.ok, let found = list.first(where: { $0.label == label }) ?? list.last {
                    completion(.success(found))
                } else {
                    completion(.failure(Self.simpleError(res.error ?? "Failed to save server")))
                }
            }
        }
    }

    func testNetworkServer(id: String, completion: @escaping (Result<Bool, Error>) -> Void) {
        bgQueue.async { [weak self] in
            guard let self else { return }
            let res = self.core.dispatchRaw(op: "network_server_test", payload: ["id": id])
            DispatchQueue.main.async {
                if res.ok {
                    let ok = (res.data as? [String: Any])?["ok"] as? Bool ?? false
                    completion(.success(ok))
                } else {
                    completion(.failure(Self.simpleError(res.error ?? "Test failed")))
                }
            }
        }
    }

    func syncNetworkServer(id: String, completion: @escaping (Result<Int, Error>) -> Void) {
        bgQueue.async { [weak self] in
            guard let self else { return }
            let res = self.core.dispatchRaw(op: "network_server_sync", payload: ["id": id])
            let list = self.core.dispatchDecode(op: "network_servers_list", as: [NetworkServer].self) ?? []
            let allTracks = self.core.dispatchDecode(op: "list_tracks", payload: ["limit": 500, "offset": 0], as: [Track].self) ?? []
            DispatchQueue.main.async {
                self.networkServers = list
                self.tracks = allTracks
                self.filteredTracks = self.searchQuery.trimmingCharacters(in: .whitespaces).isEmpty ? allTracks : self.filteredTracks
                if res.ok {
                    let count = (res.data as? [String: Any])?["synced"] as? Int ?? 0
                    completion(.success(count))
                } else {
                    completion(.failure(Self.simpleError(res.error ?? "Sync failed")))
                }
            }
        }
    }

    func deleteNetworkServer(id: String) {
        bgQueue.async { [weak self] in
            guard let self else { return }
            _ = self.core.dispatchRaw(op: "network_server_delete", payload: ["id": id])
            let list = self.core.dispatchDecode(op: "network_servers_list", as: [NetworkServer].self) ?? []
            let allTracks = self.core.dispatchDecode(op: "list_tracks", payload: ["limit": 500, "offset": 0], as: [Track].self) ?? []
            DispatchQueue.main.async {
                self.networkServers = list
                self.tracks = allTracks
                self.filteredTracks = allTracks
            }
        }
    }

    func searchRadio(query: String, countryCode: String? = nil, tag: String? = nil, losslessOnly: Bool? = nil, append: Bool = false) {
        let cc = countryCode ?? radioCountryCode
        let tg = tag ?? radioTag
        let ll = losslessOnly ?? radioLosslessOnly
        let offset = append ? radioStations.count : 0
        radioCountryCode = cc
        radioTag = tg
        radioLosslessOnly = ll
        radioLoading = true
        bgQueue.async { [weak self] in
            guard let self else { return }
            let payload: [String: Any] = [
                "query": query,
                "limit": 60,
                "offset": offset,
                "country_code": cc,
                "tag": tg,
                "lossless_only": ll
            ]
            let fetched = self.core.dispatchDecode(op: "radio_search", payload: payload, as: [RadioStation].self) ?? []
            DispatchQueue.main.async {
                if append {
                    let seen = Set(self.radioStations.map(\.id))
                    self.radioStations.append(contentsOf: fetched.filter { !seen.contains($0.id) })
                } else {
                    self.radioStations = fetched
                }
                self.radioHasMore = fetched.count >= 30
                self.radioLoading = false
            }
        }
    }

    func toggleRadioFavorite(_ station: RadioStation) {
        let payload: [String: Any] = [
            "station": [
                "id": station.id,
                "name": station.name,
                "url": station.url,
                "codec": station.codec,
                "bitrate_kbps": station.bitrateKbps,
                "country": station.country,
                "country_code": station.countryCode,
                "tags": station.tags,
                "favicon": station.favicon ?? NSNull(),
                "is_lossless": station.isLossless
            ]
        ]
        bgQueue.async { [weak self] in
            guard let self else { return }
            let updated = self.core.dispatchDecode(op: "radio_favorite_toggle", payload: payload, as: [RadioStation].self) ?? self.radioFavorites
            DispatchQueue.main.async {
                self.radioFavorites = updated
            }
        }
    }

    func searchOnline(query: String) {
        let trimmed = query.trimmingCharacters(in: .whitespacesAndNewlines)
        guard trimmed.count >= 2 else {
            onlineSearchResults = []
            onlineSearchErrors = [:]
            onlineSearchLoading = false
            return
        }
        onlineSearchLoading = true
        bgQueue.async { [weak self] in
            guard let self else { return }
            let result = self.core.dispatchDecode(
                op: "online_search_all",
                payload: ["query": trimmed, "limit": 15],
                as: OnlineSearchResult.self
            ) ?? OnlineSearchResult(tracks: [], errors: [:])
            DispatchQueue.main.async {
                self.onlineSearchResults = result.tracks
                self.onlineSearchErrors = result.errors
                self.onlineSearchLoading = false
            }
        }
    }

    func playOnlineTrack(_ online: OnlineTrack, onError: @escaping (String) -> Void = { _ in }) {
        bgQueue.async { [weak self] in
            guard let self else { return }
            var finalUrl = online.streamUrl
            var finalHeaders = online.headers
            var finalCodec = online.codec.isEmpty ? "audio" : online.codec
            var finalQuality = online.quality.isEmpty ? "Stream" : online.quality
            var finalSr: Int? = nil
            var finalBd: Int? = nil
            var finalBr: Int? = nil

            func fail(_ msg: String) {
                DiagnosticsLogger.shared.log(level: "WARN", tag: "Online", message: "playOnlineTrack(\(online.sourceId)/\(online.id)) failed: \(msg)")
                DispatchQueue.main.async {
                    self.playbackError = msg
                    onError(msg)
                }
            }

            if online.sourceId == "ytm" {
                let res = self.core.dispatchRaw(op: "ytm_resolve_stream", payload: ["video_id": online.id, "prefer_mp4_only": true])
                guard res.ok, let dict = res.data as? [String: Any], let u = dict["stream_url"] as? String, !u.isEmpty else {
                    fail(res.error ?? "Could not resolve YouTube audio stream")
                    return
                }
                finalUrl = u
                if let h = dict["headers"] as? [String: String] { finalHeaders = h }
                if let c = dict["codec"] as? String, !c.isEmpty { finalCodec = c }
                finalBr = (dict["bitrate_kbps"] as? NSNumber)?.intValue
                finalQuality = "HIGH"
            } else if online.sourceId == "soundcloud" {
                let res = self.core.dispatchRaw(op: "soundcloud_resolve_track", payload: ["track_id": online.id, "transcoding_url": online.streamUrl, "allow_ogg_hls": false])
                guard res.ok, let dict = res.data as? [String: Any], let u = dict["stream_url"] as? String, !u.isEmpty else {
                    fail(res.error ?? "Could not resolve SoundCloud stream")
                    return
                }
                finalUrl = u
                if let c = dict["codec"] as? String, !c.isEmpty { finalCodec = c }
                if let q = dict["quality"] as? String, !q.isEmpty { finalQuality = q }
                finalBr = (dict["bitrate_kbps"] as? NSNumber)?.intValue
            } else if online.sourceId == "kouzu" {
                let res = self.core.dispatchRaw(op: "kouzu_resolve_stream", payload: ["video_id": online.id, "prefer_saver": false])
                guard res.ok, let dict = res.data as? [String: Any], let u = dict["stream_url"] as? String, !u.isEmpty else {
                    fail(res.error ?? "Could not resolve Kouzu stream")
                    return
                }
                finalUrl = u
                if let h = dict["headers"] as? [String: String] { finalHeaders = h }
                if let c = dict["codec"] as? String, !c.isEmpty { finalCodec = c }
                if let q = dict["quality"] as? String, !q.isEmpty { finalQuality = q }
                finalBr = (dict["bitrate_kbps"] as? NSNumber)?.intValue
                finalSr = (dict["sample_rate_hz"] as? NSNumber)?.intValue
                finalBd = (dict["bit_depth"] as? NSNumber)?.intValue
            } else if online.sourceId == "monochrome" {
                let res = self.core.dispatchRaw(op: "monochrome_resolve_stream", payload: ["track_id": online.id])
                guard res.ok, let dict = res.data as? [String: Any], let u = dict["stream_url"] as? String, !u.isEmpty else {
                    fail(res.error ?? "Monochrome stream unavailable")
                    return
                }
                finalUrl = u
                if let c = dict["codec"] as? String, !c.isEmpty { finalCodec = c }
                if let q = dict["quality"] as? String, !q.isEmpty { finalQuality = q }
                finalSr = (dict["sample_rate_hz"] as? NSNumber)?.intValue
                finalBd = (dict["bit_depth"] as? NSNumber)?.intValue
            } else if online.sourceId.hasPrefix("http:") {
                let cacheDir = FileManager.default.temporaryDirectory.appendingPathComponent("addon_streams").path
                let res = self.core.dispatchRaw(op: "http_addon_resolve_stream", payload: ["addon_id": online.sourceId, "track_id": online.id, "cache_dir": cacheDir])
                guard res.ok, let dict = res.data as? [String: Any], let u = dict["stream_url"] as? String, !u.isEmpty else {
                    fail(res.error ?? "Could not resolve HTTP add-on stream")
                    return
                }
                finalUrl = u
                if let h = dict["headers"] as? [String: String] { finalHeaders = h }
                if let c = dict["codec"] as? String, !c.isEmpty { finalCodec = c }
                if let q = dict["quality"] as? String, !q.isEmpty { finalQuality = q }
            } else if online.needsStreamResolve {
                let res = self.core.dispatchRaw(op: "soundcloud_resolve_stream", payload: ["transcoding_url": online.streamUrl])
                if res.ok, let resolved = (res.data as? [String: Any])?["stream_url"] as? String, !resolved.isEmpty {
                    finalUrl = resolved
                } else {
                    fail(res.error ?? "Could not resolve stream URL")
                    return
                }
            }

            guard !finalUrl.isEmpty else {
                fail("No playable stream URL")
                return
            }
            let track = Track(
                id: "online:\(online.sourceId):\(online.id)",
                title: online.title,
                artist: online.artist,
                album: online.album,
                genre: "",
                durationMs: online.durationMs,
                uri: finalUrl,
                artworkUri: online.artworkUrl,
                codec: finalCodec,
                sampleRateHz: finalSr,
                bitDepth: finalBd,
                bitrateKbps: finalBr,
                qualityTier: finalQuality,
                liked: false,
                playCount: 0,
                lastPlayedAt: nil,
                addedAt: 0,
                isRemoteStream: !finalUrl.hasPrefix("file://"),
                httpHeaders: finalHeaders
            )
            DispatchQueue.main.async {
                self.playQueue([track], startIndex: 0, source: online.sourceName, keepShuffleOrder: true)
            }
        }
    }

    func playRadioStation(_ station: RadioStation) {
        activeRadioStationName = station.name
        activeRadioStationIcon = station.favicon
        let track = Track(
            id: "radio:\(station.id)",
            title: station.name,
            artist: station.tags.isEmpty ? "Live Radio" : station.tags,
            album: station.name,
            genre: "",
            durationMs: 0,
            uri: station.url,
            artworkUri: station.favicon,
            codec: station.codec.isEmpty ? "mp3" : station.codec,
            sampleRateHz: nil,
            bitDepth: nil,
            bitrateKbps: station.bitrateKbps > 0 ? station.bitrateKbps : nil,
            qualityTier: station.bitrateKbps > 0 ? "\(station.bitrateKbps) kbps" : "Live",
            liked: false,
            playCount: 0,
            lastPlayedAt: nil,
            addedAt: 0,
            isRemoteStream: true
        )
        playQueue([track], startIndex: 0, source: "Internet Radio", keepShuffleOrder: true)
    }

    nonisolated private static func simpleError(_ message: String) -> NSError {
        NSError(domain: "LokalNative", code: -1, userInfo: [NSLocalizedDescriptionKey: message])
    }

    // --- Sonos & DLNA/UPnP Casting ---

    func discoverCastDevices() {
        guard !isDiscoveringCast else { return }
        isDiscoveringCast = true
        castError = nil
        bgQueue.async { [weak self] in
            guard let self else { return }
            let devices = self.core.dispatchDecode(op: "cast_dlna_discover", payload: ["timeout_ms": 3200], as: [CastDevice].self) ?? []
            DispatchQueue.main.async {
                self.castDevices = devices
                self.isDiscoveringCast = false
            }
        }
    }

    func connectCastDevice(_ device: CastDevice) {
        guard !castBusy else { return }
        castBusy = true
        castError = nil
        let track = currentTrack
        let resumePos = positionMs
        let wasPlaying = isPlaying
        engine.pause()

        bgQueue.async { [weak self] in
            guard let self else { return }
            var target = device
            if device.isSonos, let encoded = try? JSONEncoder().encode(device),
               let dict = try? JSONSerialization.jsonObject(with: encoded) as? [String: Any],
               let resolved = self.core.dispatchDecode(op: "cast_dlna_resolve_coordinator", payload: ["device": dict], as: CastDevice.self) {
                target = resolved
            }
            guard let ctrl = target.controlUrl, !ctrl.isEmpty else {
                DispatchQueue.main.async {
                    self.castBusy = false
                    self.castError = "Speaker does not expose AVTransport control."
                }
                return
            }
            if let t = track, let url = self.publishTrackForCast(t) {
                let mime = Self.mimeType(for: t.codec)
                _ = self.core.dispatchRaw(op: "cast_dlna_load", payload: [
                    "control_url": ctrl,
                    "media_url": url,
                    "title": t.title,
                    "artist": t.artist,
                    "album": t.album,
                    "artwork_url": t.artworkUri ?? NSNull(),
                    "content_type": mime,
                    "is_sonos": target.isSonos,
                    "autoplay": wasPlaying
                ])
                if resumePos > 2000 {
                    _ = self.core.dispatchRaw(op: "cast_dlna_seek", payload: ["control_url": ctrl, "position_ms": resumePos])
                }
            }
            var volPayload: [String: Any] = [:]
            if let rc = target.renderingControlUrl { volPayload["rendering_control_url"] = rc }
            if let grc = target.groupRenderingControlUrl { volPayload["group_rendering_control_url"] = grc }
            let remoteVol = (self.core.dispatchRaw(op: "cast_dlna_get_volume", payload: volPayload).data as? [String: Any])?["volume"] as? Double

            DispatchQueue.main.async {
                self.activeCastDevice = target
                self.activeOutputDeviceName = target.name
                self.activeOutputIconName = target.isSonos ? "hifispeaker.fill" : "airplayaudio"
                if let rv = remoteVol { self.volume = Float(max(0, min(1, rv))) }
                self.isPlaying = wasPlaying
                self.castBusy = false
                self.startDlnaPolling(target)
            }
        }
    }

    func disconnectCastDevice() {
        dlnaPollTimer?.invalidate()
        dlnaPollTimer = nil
        if let ctrl = activeCastDevice?.controlUrl {
            bgQueue.async { [weak self] in
                _ = self?.core.dispatchRaw(op: "cast_dlna_stop", payload: ["control_url": ctrl])
            }
        }
        activeCastDevice = nil
        refreshOutputRoute()
    }

    private func loadTrackOnActiveCast(_ cast: CastDevice, track: Track, startPositionMs: Int64, autoPlay: Bool) {
        isPlaying = autoPlay
        bgQueue.async { [weak self] in
            guard let self, let ctrl = cast.controlUrl, let url = self.publishTrackForCast(track) else { return }
            _ = self.core.dispatchRaw(op: "cast_dlna_load", payload: [
                "control_url": ctrl,
                "media_url": url,
                "title": track.title,
                "artist": track.artist,
                "album": track.album,
                "artwork_url": track.artworkUri ?? NSNull(),
                "content_type": Self.mimeType(for: track.codec),
                "is_sonos": cast.isSonos,
                "autoplay": autoPlay
            ])
            if startPositionMs > 2000 {
                _ = self.core.dispatchRaw(op: "cast_dlna_seek", payload: ["control_url": ctrl, "position_ms": startPositionMs])
            }
        }
    }

    private func startDlnaPolling(_ device: CastDevice) {
        dlnaPollTimer?.invalidate()
        guard let ctrl = device.controlUrl else { return }
        dlnaPollTimer = Timer.scheduledTimer(withTimeInterval: 1.5, repeats: true) { [weak self] _ in
            guard let self else { return }
            self.bgQueue.async {
                guard let info = self.core.dispatchDecode(op: "cast_dlna_get_position", payload: ["control_url": ctrl], as: DlnaPositionInfo.self) else { return }
                var volPayload: [String: Any] = [:]
                if let rc = device.renderingControlUrl { volPayload["rendering_control_url"] = rc }
                if let grc = device.groupRenderingControlUrl { volPayload["group_rendering_control_url"] = grc }
                let rv = (self.core.dispatchRaw(op: "cast_dlna_get_volume", payload: volPayload).data as? [String: Any])?["volume"] as? Double
                DispatchQueue.main.async {
                    guard self.activeCastDevice?.id == device.id else { return }
                    self.clock.positionAnchorDate = Date()
                    if self.clock.positionMs != info.positionMs {
                        self.clock.positionMs = info.positionMs
                    }
                    if info.durationMs > 0 && self.durationMs != info.durationMs {
                        self.durationMs = info.durationMs
                    }
                    if self.isPlaying != info.playing {
                        self.isPlaying = info.playing
                    }
                    if let v = rv {
                        let fv = Float(max(0, min(1, v)))
                        if abs(self.volume - fv) > 0.001 { self.volume = fv }
                    }
                }
            }
        }
    }

    nonisolated private func publishTrackForCast(_ track: Track) -> String? {
        let ext = track.codec.isEmpty ? "flac" : track.codec.lowercased()
        let filename = "track.\(ext)"
        let mime = Self.mimeType(for: ext)
        if track.uri.hasPrefix("http://") || track.uri.hasPrefix("https://") {
            if track.httpHeaders.isEmpty { return track.uri }
            let res = core.dispatchRaw(op: "cast_server_publish_relay", payload: [
                "remote_url": track.uri,
                "filename": filename,
                "headers": track.httpHeaders,
                "content_type": mime
            ])
            return (res.data as? [String: Any])?["url"] as? String
        }
        let path: String
        if let u = URL(string: track.uri), u.isFileURL {
            path = u.path
        } else {
            path = track.uri
        }
        let res = core.dispatchRaw(op: "cast_server_publish_file", payload: [
            "file_path": path,
            "filename": filename,
            "content_type": mime
        ])
        return (res.data as? [String: Any])?["url"] as? String
    }

    nonisolated private static func mimeType(for codec: String) -> String {
        switch codec.lowercased() {
        case "flac": return "audio/flac"
        case "wav": return "audio/wav"
        case "alac", "m4a", "aac": return "audio/mp4"
        case "ogg", "opus": return "audio/ogg"
        default: return "audio/mpeg"
        }
    }

    // MARK: - v3.4.0 Parity Helpers (Profile, Playlists CRUD, Transfer, Online Detail Pages)

    func updateProfileName(_ name: String) {
        let clean = name.trimmingCharacters(in: .whitespacesAndNewlines)
        let resolved = clean.isEmpty ? "Listener" : clean
        profileName = resolved
        bgQueue.async {
            _ = LokalCoreBridge.shared.dispatchRaw(op: "set_setting", payload: ["key": "profile_name", "value": resolved])
        }
    }

    func toggleFollowArtist(_ artist: String) {
        if let existing = followedArtists.first(where: { $0.caseInsensitiveCompare(artist) == .orderedSame }) {
            followedArtists.remove(existing)
        } else {
            followedArtists.insert(artist)
        }
        let encoded = followedArtists.sorted().joined(separator: "||")
        bgQueue.async {
            _ = LokalCoreBridge.shared.dispatchRaw(op: "set_setting", payload: ["key": "followed_artists", "value": encoded])
        }
    }

    func isAlbumSavedOnline(title: String, artist: String) -> Bool {
        savedOnlineAlbums.contains {
            $0.title.caseInsensitiveCompare(title) == .orderedSame &&
            $0.artist.caseInsensitiveCompare(artist) == .orderedSame
        }
    }

    func toggleSaveOnlineAlbum(_ album: OnlineCatalogueAlbum) {
        if let idx = savedOnlineAlbums.firstIndex(where: {
            $0.title.caseInsensitiveCompare(album.title) == .orderedSame &&
            $0.artist.caseInsensitiveCompare(album.artist) == .orderedSame
        }) {
            savedOnlineAlbums.remove(at: idx)
        } else {
            savedOnlineAlbums.insert(album, at: 0)
        }
        let snapshot = savedOnlineAlbums
        bgQueue.async {
            if let data = try? JSONEncoder().encode(snapshot), let str = String(data: data, encoding: .utf8) {
                _ = LokalCoreBridge.shared.dispatchRaw(op: "set_setting", payload: ["key": "saved_online_albums_json", "value": str])
            }
        }
    }

    func removeTrackFromPlaylist(playlistId: String, trackId: String, completion: @escaping ([Track]) -> Void) {
        bgQueue.async { [weak self] in
            let core = LokalCoreBridge.shared
            _ = core.dispatchRaw(op: "remove_track_from_playlist", payload: ["playlist_id": playlistId, "track_id": trackId])
            let pls = core.dispatchDecode(op: "list_playlists", as: [PlaylistModel].self) ?? []
            let trs = core.dispatchDecode(op: "playlist_tracks", payload: ["playlist_id": playlistId], as: [Track].self) ?? []
            DispatchQueue.main.async {
                self?.playlists = pls
                completion(trs)
            }
        }
    }

    func renamePlaylist(playlistId: String, newName: String) {
        let clean = newName.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !clean.isEmpty else { return }
        bgQueue.async { [weak self] in
            let core = LokalCoreBridge.shared
            _ = core.dispatchRaw(op: "rename_playlist", payload: ["playlist_id": playlistId, "name": clean])
            let pls = core.dispatchDecode(op: "list_playlists", as: [PlaylistModel].self) ?? []
            DispatchQueue.main.async { self?.playlists = pls }
        }
    }

    func deletePlaylist(playlistId: String) {
        bgQueue.async { [weak self] in
            let core = LokalCoreBridge.shared
            _ = core.dispatchRaw(op: "delete_playlist", payload: ["playlist_id": playlistId])
            let pls = core.dispatchDecode(op: "list_playlists", as: [PlaylistModel].self) ?? []
            DispatchQueue.main.async { self?.playlists = pls }
        }
    }

    func exportAccountsBundle(completion: @escaping (Result<String, Error>) -> Void) {
        bgQueue.async {
            let res = LokalCoreBridge.shared.dispatchRaw(op: "accounts_export_bundle")
            DispatchQueue.main.async {
                if res.ok, let dict = res.data as? [String: Any],
                   let data = try? JSONSerialization.data(withJSONObject: dict, options: [.prettyPrinted]),
                   let str = String(data: data, encoding: .utf8) {
                    completion(.success(str))
                } else {
                    completion(.failure(NSError(domain: "Lokal", code: 1, userInfo: [NSLocalizedDescriptionKey: res.error ?? "Export failed"])))
                }
            }
        }
    }

    func importAccountsBundle(_ bundleJson: String, completion: @escaping (Result<AccountTransferResult, Error>) -> Void) {
        bgQueue.async { [weak self] in
            let core = LokalCoreBridge.shared
            let res = core.dispatchRaw(op: "accounts_import_bundle", payload: ["bundle_json": bundleJson])
            guard res.ok, let dict = res.data as? [String: Any] else {
                DispatchQueue.main.async {
                    completion(.failure(NSError(domain: "Lokal", code: 1, userInfo: [NSLocalizedDescriptionKey: res.error ?? "Import failed"])))
                }
                return
            }
            let imported = (dict["imported"] as? [String]) ?? []
            let count = (dict["count"] as? Int) ?? imported.count
            let accStatus = core.dispatchDecode(op: "accounts_status", as: AccountsStatus.self) ?? .empty
            let srcCfg = core.dispatchDecode(op: "sources_get_config", as: OnlineSourceConfig.self) ?? .defaultConfig
            let addonsList = core.dispatchDecode(op: "http_addons_list", as: [HttpAddon].self) ?? []
            let serversList = core.dispatchDecode(op: "network_servers_list", as: [NetworkServer].self) ?? []
            DispatchQueue.main.async {
                self?.accountsStatus = accStatus
                self?.onlineSourceConfig = srcCfg
                self?.httpAddons = addonsList
                self?.networkServers = serversList
                completion(.success(AccountTransferResult(imported: imported, count: count)))
            }
        }
    }

    func fetchOnlineArtistPage(artist: String, knownTitles: [String], appleArtistId: String? = nil, refresh: Bool = false, completion: @escaping (Result<OnlineArtistPage, Error>) -> Void) {
        DispatchQueue.global(qos: .userInitiated).async {
            var payload: [String: Any] = ["artist": artist, "known_titles": Array(knownTitles.prefix(60)), "refresh": refresh]
            if let aid = appleArtistId, !aid.isEmpty { payload["apple_artist_id"] = aid }
            if let page = LokalCoreBridge.shared.dispatchDecode(op: "fetch_online_artist_page", payload: payload, as: OnlineArtistPage.self) {
                DispatchQueue.main.async { completion(.success(page)) }
            } else {
                DispatchQueue.main.async { completion(.failure(NSError(domain: "Lokal", code: 2, userInfo: [NSLocalizedDescriptionKey: "Could not load online artist page."]))) }
            }
        }
    }

    func fetchOnlineAlbumPage(title: String, artist: String, collectionId: String? = nil, refresh: Bool = false, completion: @escaping (Result<OnlineAlbumPage, Error>) -> Void) {
        DispatchQueue.global(qos: .userInitiated).async {
            var payload: [String: Any] = ["title": title, "artist": artist, "refresh": refresh]
            if let cid = collectionId, !cid.isEmpty { payload["collection_id"] = cid }
            if let page = LokalCoreBridge.shared.dispatchDecode(op: "fetch_online_album_page", payload: payload, as: OnlineAlbumPage.self) {
                DispatchQueue.main.async { completion(.success(page)) }
            } else {
                DispatchQueue.main.async { completion(.failure(NSError(domain: "Lokal", code: 2, userInfo: [NSLocalizedDescriptionKey: "Could not load online album page."]))) }
            }
        }
    }

    func playOnlineCatalogueTrack(title: String, artist: String, album: String, artworkUrl: String?, durationMs: Int64, previewUrl: String?, completion: @escaping (Bool) -> Void) {
        bgQueue.async { [weak self] in
            let res = LokalCoreBridge.shared.dispatchRaw(op: "online_search_all", payload: ["query": "\(artist) \(title)", "limit": 8])
            if let dict = res.data as? [String: Any],
               let tracksArr = dict["tracks"],
               let jsonData = try? JSONSerialization.data(withJSONObject: tracksArr),
               let results = try? JSONDecoder().decode([OnlineTrack].self, from: jsonData),
               let match = results.first(where: { $0.title.caseInsensitiveCompare(title) == .orderedSame }) ?? results.first {
                DispatchQueue.main.async {
                    self?.playOnlineTrack(match)
                    completion(true)
                }
                return
            }
            if let prev = previewUrl, !prev.isEmpty {
                let tr = Track(
                    id: "preview:\(artist.lowercased()):\(title.lowercased())",
                    title: title,
                    artist: artist,
                    album: album,
                    genre: "",
                    durationMs: durationMs > 0 ? durationMs : 30000,
                    uri: prev,
                    artworkUri: artworkUrl,
                    codec: "aac",
                    qualityTier: "Preview",
                    liked: false,
                    playCount: 0,
                    addedAt: 0,
                    isRemoteStream: true
                )
                DispatchQueue.main.async {
                    self?.playQueue([tr], startIndex: 0, source: "Online Preview")
                    completion(true)
                }
                return
            }
            DispatchQueue.main.async { completion(false) }
        }
    }
}
