import SwiftUI

/// Full-screen 1:1 port of Flutter's `LokalMusicDetailPage` + `LokalDetailHeader`:
/// - Stationary edge-to-edge hero artwork with smooth wash into background
/// - Apple Music stylized transparent PNG artist logo (falls back to ExtraBold title)
/// - Floating Back / Online Catalogue Globe / More glass controls
/// - Play / Shuffle / Follow-or-Save action bar
/// - Merged local + online Top Songs / Album tracklist with "In library" check icon
/// - Categorized discography carousels (Albums, EPs, Singles, Compilations, Live, Features)
/// - Biography & More by Artist
struct MusicDetailView: View {
    @EnvironmentObject var app: AppState
    let destination: DetailDestination
    var topSafeAreaInset: CGFloat = 0
    let onBack: () -> Void
    let onNavigate: (DetailDestination) -> Void

    private struct MergedEntry: Identifiable {
        let id: String
        let title: String
        let artist: String
        let album: String
        let artworkUrl: String?
        let durationMs: Int64
        let trackNumber: Int?
        let previewUrl: String?
        let owned: Track?
    }

    @State private var onlineEnabled: Bool = true
    @State private var onlineLoading: Bool = false
    @State private var onlineError: String? = nil
    @State private var artistPage: OnlineArtistPage? = nil
    @State private var albumPage: OnlineAlbumPage? = nil
    @State private var showAllSongs: Bool = false
    @State private var showMoreSheet: Bool = false
    @State private var busyKey: String? = nil

    private var isArtist: Bool {
        if case .artist = destination { return true }
        return false
    }

    private var titleText: String {
        switch destination {
        case .artist(let name, _, _): return name
        case .album(let title, _, _, _, _, _): return title
        }
    }

    private var artistName: String {
        switch destination {
        case .artist(let name, _, _): return name
        case .album(_, let artist, _, _, _, _): return artist
        }
    }

    private func norm(_ s: String) -> String {
        s.lowercased().components(separatedBy: CharacterSet.alphanumerics.inverted).filter { !$0.isEmpty }.joined(separator: " ")
    }

    private var localTracks: [Track] {
        let ak = norm(artistName)
        let primaryAk = splitArtistCredits(artistName).first.map(norm) ?? ak
        let tk = norm(titleText)
        if isArtist {
            return app.tracks.filter {
                let a = norm($0.artist)
                return a == ak || a.contains(ak) || splitArtistCredits($0.artist).contains(where: { norm($0) == ak })
            }.sorted { $0.playCount > $1.playCount }
        }
        // Issue #688: match every track belonging to the album (including tracks listing featured/collab artists!)
        let matchingFolders = Set(app.tracks.compactMap { tr -> String? in
            guard norm(tr.album) == tk else { return nil }
            let f = tr.folderPath.replacingOccurrences(of: "\\", with: "/").trimmingCharacters(in: CharacterSet(charactersIn: "/")).lowercased()
            guard !f.isEmpty && f != "music" else { return nil }
            if primaryAk.isEmpty || splitArtistCredits(tr.artist).contains(where: { norm($0) == primaryAk }) {
                return f
            }
            return nil
        })
        return app.tracks.filter { tr in
            guard norm(tr.album) == tk else { return false }
            let f = tr.folderPath.replacingOccurrences(of: "\\", with: "/").trimmingCharacters(in: CharacterSet(charactersIn: "/")).lowercased()
            return primaryAk.isEmpty ||
                norm(tr.artist) == ak ||
                splitArtistCredits(tr.artist).contains(where: { norm($0) == primaryAk }) ||
                (!f.isEmpty && matchingFolders.contains(f))
        }
    }

    private var mergedTracks: [MergedEntry] {
        var out: [MergedEntry] = []
        var seenKeys = Set<String>()
        var seenOwned = Set<String>()
        let onlineList: [OnlineCatalogueTrack] = onlineEnabled ? (isArtist ? (artistPage?.topSongs ?? []) : (albumPage?.tracks ?? [])) : []

        for ot in onlineList {
            let k = "\(norm(ot.title))|\(norm(ot.artist))"
            if !seenKeys.insert(k).inserted { continue }
            let match = localTracks.first(where: { norm($0.title) == norm(ot.title) && !seenOwned.contains($0.id) })
            if let m = match { seenOwned.insert(m.id) }
            out.append(MergedEntry(
                id: k,
                title: ot.title,
                artist: ot.artist,
                album: ot.album,
                artworkUrl: match?.artworkUri ?? (ot.artworkUrl.isEmpty ? nil : ot.artworkUrl),
                durationMs: match?.durationMs ?? ot.durationMs,
                trackNumber: ot.trackNumber,
                previewUrl: ot.previewUrl,
                owned: match
            ))
        }
        for lt in localTracks {
            if !seenOwned.insert(lt.id).inserted { continue }
            let k = "\(norm(lt.title))|\(norm(lt.artist))"
            if !seenKeys.insert(k).inserted { continue }
            out.append(MergedEntry(
                id: lt.id,
                title: lt.title,
                artist: lt.artist,
                album: lt.album,
                artworkUrl: lt.artworkUri,
                durationMs: lt.durationMs,
                trackNumber: nil,
                previewUrl: nil,
                owned: lt
            ))
        }
        return out
    }

    private var mergedAlbums: [OnlineCatalogueAlbum] {
        var out: [OnlineCatalogueAlbum] = []
        var seen = Set<String>()
        let onlineSrc = onlineEnabled ? (isArtist ? (artistPage?.albums ?? []) : (albumPage?.moreByArtist ?? [])) : []
        for a in onlineSrc {
            if !isArtist && norm(a.title) == norm(titleText) { continue }
            let k = a.id.isEmpty ? norm(a.title) : a.id
            if seen.insert(k).inserted { out.append(a) }
        }
        let ak = norm(artistName)
        let localGrouped = Dictionary(grouping: app.tracks.filter { !ak.isEmpty && norm($0.artist).contains(ak) }) {
            $0.album.isEmpty ? "Unknown Album" : $0.album
        }
        for (alb, list) in localGrouped {
            if !isArtist && norm(alb) == norm(titleText) { continue }
            if !out.contains(where: { norm($0.title) == norm(alb) }) {
                out.append(OnlineCatalogueAlbum(
                    id: "",
                    title: alb,
                    artist: list.first?.artist ?? artistName,
                    artworkUrl: list.compactMap(\.artworkUri).first ?? "",
                    releaseDate: nil,
                    year: list.first(where: { $0.year > 0 })?.year,
                    trackCount: list.count,
                    kind: "album",
                    url: ""
                ))
            }
        }
        return out
    }

    private var heroUrl: String? {
        switch destination {
        case .artist:
            return (onlineEnabled ? artistPage?.heroUrl : nil) ?? artistPage?.heroUrl ?? localTracks.compactMap(\.artworkUri).first
        case .album(_, _, _, _, let art, _):
            return (onlineEnabled ? (albumPage?.artworkUrl.isEmpty == false ? albumPage?.artworkUrl : nil) : nil) ?? art ?? localTracks.compactMap(\.artworkUri).first
        }
    }

    private func kindLabel(_ kind: String) -> String {
        switch kind {
        case "album": return "Albums"
        case "ep": return "EPs"
        case "single": return "Singles"
        case "compilation": return "Compilations"
        case "live": return "Live"
        case "feature": return "Features"
        default: return "Releases"
        }
    }

    private func loadOnline(refresh: Bool = false) {
        guard onlineEnabled else { return }
        onlineLoading = true
        onlineError = nil
        switch destination {
        case .artist(let name, let aid, _):
            let known = localTracks.prefix(40).flatMap { [$0.title, $0.album] }.filter { !$0.isEmpty }
            app.fetchOnlineArtistPage(artist: name, knownTitles: known, appleArtistId: aid, refresh: refresh) { res in
                onlineLoading = false
                switch res {
                case .success(let p): artistPage = p
                case .failure(let e): onlineError = e.localizedDescription
                }
            }
        case .album(let title, let artist, _, let cid, _, _):
            app.fetchOnlineAlbumPage(title: title, artist: artist, collectionId: cid, refresh: refresh) { res in
                onlineLoading = false
                switch res {
                case .success(let p): albumPage = p
                case .failure(let e): onlineError = e.localizedDescription
                }
            }
        }
    }

    var body: some View {
        let accent = app.accentTheme.primaryColor
        let bg = app.accentTheme.backgroundColor
        let isFollowed = isArtist && app.followedArtists.contains { $0.caseInsensitiveCompare(artistName) == .orderedSame }
        let isSaved = !isArtist && app.isAlbumSavedOnline(title: titleText, artist: artistName)
        let entries = mergedTracks
        let visible = (isArtist && !showAllSongs) ? Array(entries.prefix(5)) : entries
        let albums = mergedAlbums
        let kinds = ["album", "ep", "single", "compilation", "live", "feature"]

        GeometryReader { geo in
            let effectiveTop = max(topSafeAreaInset, geo.safeAreaInsets.top)
            let heroH = min(460, max(320, geo.size.height * 0.48)) + effectiveTop

            ZStack(alignment: .top) {
                bg.ignoresSafeArea()

                // Stationary full-bleed hero artwork (+ Apple Music artist motion video when available)
                ZStack {
                    if let h = heroUrl, let url = URL(string: h) {
                        AsyncImage(url: url) { phase in
                            if case .success(let image) = phase {
                                image.resizable().scaledToFill()
                            }
                        }
                        .frame(width: geo.size.width, height: heroH)
                        .clipped()
                    } else {
                        LinearGradient(colors: [app.accentTheme.elevatedColor, bg], startPoint: .top, endPoint: .bottom)
                    }
                    if isArtist, onlineEnabled, app.motionCoversEnabled,
                       let motion = artistPage?.motionUrl, !motion.isEmpty {
                        MotionCoverAVPlayerView(urlString: motion, isPlaying: true)
                            .frame(width: geo.size.width, height: heroH)
                            .clipped()
                    }
                    LinearGradient(
                        stops: [
                            .init(color: Color.black.opacity(0.28), location: 0.0),
                            .init(color: Color.clear, location: 0.48),
                            .init(color: bg.opacity(0.60), location: 0.78),
                            .init(color: bg, location: 1.0)
                        ],
                        startPoint: .top,
                        endPoint: .bottom
                    )
                }
                .frame(width: geo.size.width, height: heroH)
                .ignoresSafeArea(edges: .top)

                ScrollView(showsIndicators: false) {
                    VStack(alignment: .leading, spacing: 0) {
                        // Hero text / Apple stylized PNG artist logo
                        VStack(alignment: .leading, spacing: 8) {
                            Spacer()
                            Text(isArtist ? "ARTIST" : "ALBUM")
                                .font(.system(size: 11, weight: .semibold, design: .monospaced))
                                .tracking(1.2)
                                .foregroundColor(Color.white.opacity(0.78))

                            if isArtist, onlineEnabled, let logoStr = artistPage?.logoUrl, let logoUrl = URL(string: logoStr) {
                                let aspect = max(0.4, min(6.0, artistPage?.logoAspect ?? 1.0))
                                let maxW = (geo.size.width - 48) * 0.82
                                let h = min(heroH * 0.28, max(54, maxW / aspect))
                                AsyncImage(url: logoUrl) { phase in
                                    if case .success(let image) = phase {
                                        image.resizable().scaledToFit()
                                    } else {
                                        Text(titleText)
                                            .font(.system(size: 38, weight: .heavy))
                                            .foregroundColor(.white)
                                    }
                                }
                                .frame(maxWidth: maxW, maxHeight: h, alignment: .leading)
                            } else {
                                Text(titleText)
                                    .font(.system(size: isArtist ? 40 : 30, weight: .heavy))
                                    .foregroundColor(.white)
                                    .lineLimit(3)
                            }

                            if !isArtist && !artistName.isEmpty {
                                let parts = splitArtistCredits(artistName)
                                ScrollView(.horizontal, showsIndicators: false) {
                                    HStack(spacing: 0) {
                                        ForEach(Array(parts.enumerated()), id: \.offset) { idx, name in
                                            if idx > 0 {
                                                Text(", ")
                                                    .font(.system(size: 17, weight: .semibold))
                                                    .foregroundColor(accent.opacity(0.75))
                                            }
                                            Button {
                                                onNavigate(.artist(name: name, appleArtistId: nil, initialOnline: onlineEnabled))
                                            } label: {
                                                Text(name)
                                                    .font(.system(size: 17, weight: .semibold))
                                                    .foregroundColor(accent)
                                            }
                                            .buttonStyle(.plain)
                                        }
                                    }
                                }
                            }
                        }
                        .padding(.horizontal, 24)
                        .padding(.bottom, 16)
                        .frame(width: geo.size.width, height: heroH, alignment: .bottomLeading)

                        // Opaque body
                        VStack(alignment: .leading, spacing: 18) {
                            // Play / Shuffle / Follow-or-Save bar
                            HStack(spacing: 12) {
                                Button {
                                    if !localTracks.isEmpty {
                                        app.playQueue(localTracks, startIndex: 0, source: titleText)
                                    } else if let first = entries.first {
                                        playEntry(first, all: entries)
                                    }
                                } label: {
                                    HStack(spacing: 6) {
                                        Image(systemName: "play.fill")
                                        Text("Play").fontWeight(.bold)
                                    }
                                    .font(.system(size: 16))
                                    .foregroundColor(.black)
                                    .frame(maxWidth: .infinity)
                                    .frame(height: 54)
                                    .background(accent)
                                    .cornerRadius(18)
                                }
                                .buttonStyle(.plain)
                                .disabled(entries.isEmpty)

                                Button {
                                    if !localTracks.isEmpty {
                                        app.playSmartShuffled(localTracks, source: titleText)
                                    } else if let pick = entries.randomElement() {
                                        playEntry(pick, all: entries)
                                    }
                                } label: {
                                    Image(systemName: "shuffle")
                                        .font(.system(size: 20, weight: .semibold))
                                        .foregroundColor(.white)
                                        .frame(width: 54, height: 54)
                                        .background(app.accentTheme.cardColor)
                                        .overlay(Circle().stroke(Color.white.opacity(0.14), lineWidth: 1))
                                        .clipShape(Circle())
                                }
                                .buttonStyle(.plain)

                                Button {
                                    if isArtist {
                                        app.toggleFollowArtist(artistName)
                                    } else {
                                        let alb = OnlineCatalogueAlbum(
                                            id: albumPage?.collectionId ?? "",
                                            title: titleText,
                                            artist: artistName,
                                            artworkUrl: heroUrl ?? "",
                                            releaseDate: albumPage?.releaseDate,
                                            year: albumPage?.year,
                                            trackCount: entries.count,
                                            kind: "album",
                                            url: albumPage?.url ?? ""
                                        )
                                        app.toggleSaveOnlineAlbum(alb)
                                    }
                                } label: {
                                    Image(systemName: isArtist ? (isFollowed ? "star.fill" : "star") : (isSaved ? "heart.fill" : "heart"))
                                        .font(.system(size: 20, weight: .semibold))
                                        .foregroundColor((isFollowed || isSaved) ? accent : .white)
                                        .frame(width: 54, height: 54)
                                        .background((isFollowed || isSaved) ? accent.opacity(0.18) : app.accentTheme.cardColor)
                                        .overlay(Circle().stroke((isFollowed || isSaved) ? accent.opacity(0.5) : Color.white.opacity(0.14), lineWidth: 1))
                                        .clipShape(Circle())
                                }
                                .buttonStyle(.plain)
                            }
                            .padding(.horizontal, 20)

                            if let err = onlineError {
                                Text(err).font(.system(size: 12)).foregroundColor(.orange).padding(.horizontal, 20)
                            }

                            // Top Songs / Songs
                            HStack {
                                Text(isArtist ? "Top songs" : "Songs")
                                    .font(.system(size: 21, weight: .bold))
                                    .foregroundColor(.white)
                                Spacer()
                                if isArtist && entries.count > 5 {
                                    Button(showAllSongs ? "Hide" : "See all") {
                                        showAllSongs.toggle()
                                    }
                                    .font(.system(size: 13, weight: .semibold))
                                    .foregroundColor(accent)
                                }
                            }
                            .padding(.horizontal, 20)

                            LazyVStack(spacing: 2) {
                                ForEach(Array(visible.enumerated()), id: \.element.id) { idx, entry in
                                    DetailSwipeTrackRow(
                                        accent: accent,
                                        bg: bg,
                                        invertSwipe: app.invertTrackSwipe,
                                        onPlayNext: {
                                            if let owned = entry.owned {
                                                app.playNext(owned)
                                            } else if let prev = entry.previewUrl, !prev.isEmpty {
                                                app.playNext(Track(
                                                    id: "cat:\(entry.artist):\(entry.title)",
                                                    title: entry.title,
                                                    artist: entry.artist,
                                                    album: entry.album,
                                                    genre: "",
                                                    durationMs: entry.durationMs,
                                                    uri: prev,
                                                    artworkUri: entry.artworkUrl,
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
                                        },
                                        onAddQueue: {
                                            if let owned = entry.owned {
                                                app.addToQueue(owned)
                                            } else if let prev = entry.previewUrl, !prev.isEmpty {
                                                app.addToQueue(Track(
                                                    id: "cat:\(entry.artist):\(entry.title)",
                                                    title: entry.title,
                                                    artist: entry.artist,
                                                    album: entry.album,
                                                    genre: "",
                                                    durationMs: entry.durationMs,
                                                    uri: prev,
                                                    artworkUri: entry.artworkUrl,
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
                                    ) {
                                        HStack(spacing: 12) {
                                            if isArtist {
                                                TrackArtworkView(urlString: entry.artworkUrl, size: 46, cornerRadius: 9, accent: accent, seed: entry.id)
                                            } else {
                                                Text("\(entry.trackNumber ?? (idx + 1))")
                                                    .font(.system(size: 13, design: .monospaced))
                                                    .foregroundColor(.gray)
                                                    .frame(width: 26)
                                            }
                                            VStack(alignment: .leading, spacing: 2) {
                                                Text(entry.title)
                                                    .font(.system(size: 15, weight: .semibold))
                                                    .foregroundColor(.white)
                                                    .lineLimit(1)
                                                Text(isArtist && !entry.album.isEmpty ? entry.album : entry.artist)
                                                    .font(.system(size: 12))
                                                    .foregroundColor(.gray)
                                                    .lineLimit(1)
                                            }
                                            Spacer()
                                            if busyKey == entry.id {
                                                ProgressView().tint(accent)
                                            } else if entry.owned != nil {
                                                Image(systemName: "checkmark.circle")
                                                    .foregroundColor(accent)
                                                    .font(.system(size: 16))
                                            }
                                        }
                                        .padding(.horizontal, 20)
                                        .padding(.vertical, 8)
                                        .background(bg)
                                        .contentShape(Rectangle())
                                        .onTapGesture {
                                            playEntry(entry, all: entries)
                                        }
                                    }
                                }
                            }

                            // Discography carousels
                            if isArtist {
                                ForEach(kinds, id: \.self) { kind in
                                    let list = albums.filter { $0.kind == kind }
                                    if !list.isEmpty {
                                        VStack(alignment: .leading, spacing: 10) {
                                            Text(kindLabel(kind))
                                                .font(.system(size: 21, weight: .bold))
                                                .foregroundColor(.white)
                                                .padding(.horizontal, 20)
                                            ScrollView(.horizontal, showsIndicators: false) {
                                                HStack(spacing: 14) {
                                                    ForEach(list) { alb in
                                                        albumCard(alb, accent: accent)
                                                    }
                                                }
                                                .padding(.horizontal, 20)
                                            }
                                        }
                                    }
                                }
                            } else if !albums.isEmpty {
                                VStack(alignment: .leading, spacing: 10) {
                                    Text("More by \(artistName)")
                                        .font(.system(size: 21, weight: .bold))
                                        .foregroundColor(.white)
                                        .padding(.horizontal, 20)
                                    ScrollView(.horizontal, showsIndicators: false) {
                                        HStack(spacing: 14) {
                                            ForEach(albums) { alb in
                                                albumCard(alb, accent: accent)
                                            }
                                        }
                                        .padding(.horizontal, 20)
                                    }
                                }
                            }

                            // Biography
                            if isArtist, onlineEnabled, let bio = artistPage?.biography, !bio.isEmpty {
                                VStack(alignment: .leading, spacing: 6) {
                                    Text("About")
                                        .font(.system(size: 18, weight: .bold))
                                        .foregroundColor(.white)
                                    Text(bio)
                                        .font(.system(size: 14))
                                        .foregroundColor(.gray)
                                }
                                .padding(.horizontal, 20)
                            }
                        }
                        .padding(.top, 12)
                        .padding(.bottom, 165)
                        .background(bg)
                    }
                }

                // Floating Top Controls
                HStack(spacing: 10) {
                    LokalGlassCircleButton(systemName: "chevron.left", size: 42, action: onBack)
                    Spacer()
                    Button {
                        onlineEnabled.toggle()
                        if onlineEnabled { loadOnline(refresh: false) }
                    } label: {
                        Group {
                            if onlineLoading {
                                ProgressView().tint(.white)
                            } else {
                                Image(systemName: "globe")
                                    .font(.system(size: 19, weight: .semibold))
                                    .foregroundColor(onlineEnabled ? accent : .white)
                            }
                        }
                        .frame(width: 42, height: 42)
                        .background(onlineEnabled ? accent.opacity(0.24) : Color.black.opacity(0.36))
                        .overlay(Circle().stroke(onlineEnabled ? accent.opacity(0.55) : Color.white.opacity(0.18), lineWidth: 1))
                        .clipShape(Circle())
                    }
                    .buttonStyle(.plain)

                    LokalGlassCircleButton(systemName: "ellipsis", size: 42) {
                        showMoreSheet = true
                    }
                }
                .padding(.horizontal, 16)
                .padding(.top, effectiveTop + 8)
            }
        }
        .ignoresSafeArea(edges: .top)
        .onAppear {
            switch destination {
            case .artist(_, _, let initOn): onlineEnabled = initOn
            case .album(_, _, _, _, _, let initOn): onlineEnabled = initOn
            }
            if onlineEnabled { loadOnline(refresh: false) }
        }
        .confirmationDialog(titleText, isPresented: $showMoreSheet) {
            if onlineEnabled {
                Button("Refresh online catalogue") { loadOnline(refresh: true) }
            }
            if !localTracks.isEmpty {
                Button("Add all to queue") {
                    for t in localTracks { app.addToQueue(t) }
                }
            }
            Button("Cancel", role: .cancel) {}
        }
    }

    private func albumCard(_ alb: OnlineCatalogueAlbum, accent: Color) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            TrackArtworkView(urlString: alb.artworkUrl.isEmpty ? nil : alb.artworkUrl, size: 148, cornerRadius: 14, accent: accent, seed: "\(alb.artist):\(alb.title)")
            Text(alb.title)
                .font(.system(size: 14, weight: .semibold))
                .foregroundColor(.white)
                .lineLimit(2)
            Text(alb.year.map(String.init) ?? alb.artist)
                .font(.system(size: 12))
                .foregroundColor(.gray)
                .lineLimit(1)
        }
        .frame(width: 148)
        .onTapGesture {
            onNavigate(.album(title: alb.title, artist: alb.artist, year: alb.year ?? 0, collectionId: alb.id.isEmpty ? nil : alb.id, artworkUrl: alb.artworkUrl.isEmpty ? nil : alb.artworkUrl, initialOnline: onlineEnabled))
        }
    }

    private func playEntry(_ entry: MergedEntry, all: [MergedEntry]) {
        if let owned = entry.owned {
            let ownedQ = all.compactMap(\.owned)
            let idx = ownedQ.firstIndex(where: { $0.id == owned.id }) ?? 0
            app.playQueue(ownedQ, startIndex: idx, source: titleText)
        } else {
            busyKey = entry.id
            app.playOnlineCatalogueTrack(title: entry.title, artist: entry.artist, album: entry.album, artworkUrl: entry.artworkUrl, durationMs: entry.durationMs, previewUrl: entry.previewUrl) { _ in
                busyKey = nil
            }
        }
    }
}

private struct DetailSwipeTrackRow<Content: View>: View {
    let accent: Color
    let bg: Color
    let invertSwipe: Bool
    let onPlayNext: () -> Void
    let onAddQueue: () -> Void
    @ViewBuilder let content: () -> Content

    @State private var swipeOffset: CGFloat = 0
    @State private var swipeArmed: Bool = false

    var body: some View {
        let isRight = swipeOffset > 0
        let showQueueIcon = isRight ? invertSwipe : !invertSwipe
        let progress = min(1.0, abs(swipeOffset) / 72.0)

        ZStack {
            if swipeOffset != 0 {
                HStack {
                    if isRight {
                        Image(systemName: showQueueIcon ? "text.append" : "text.insert")
                            .font(.system(size: 18, weight: .bold))
                            .foregroundColor(accent)
                            .scaleEffect(0.75 + 0.25 * progress)
                            .opacity(Double(progress))
                            .padding(.leading, 20)
                        Spacer()
                    } else {
                        Spacer()
                        Image(systemName: showQueueIcon ? "text.append" : "text.insert")
                            .font(.system(size: 18, weight: .bold))
                            .foregroundColor(accent)
                            .scaleEffect(0.75 + 0.25 * progress)
                            .opacity(Double(progress))
                            .padding(.trailing, 20)
                    }
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .background(accent.opacity(0.16 + 0.14 * Double(progress)))
            }

            content()
                .offset(x: swipeOffset)
                .gesture(
                    DragGesture(minimumDistance: 16)
                        .onChanged { value in
                            guard abs(value.translation.width) > abs(value.translation.height) * 1.1 else { return }
                            let clamped = max(-108, min(108, value.translation.width))
                            swipeOffset = clamped
                            let nowArmed = abs(clamped) >= 64
                            if nowArmed != swipeArmed {
                                swipeArmed = nowArmed
                                if nowArmed { UIImpactFeedbackGenerator(style: .light).impactOccurred() }
                            }
                        }
                        .onEnded { _ in
                            let dx = swipeOffset
                            withAnimation(.spring(response: 0.28, dampingFraction: 0.82)) {
                                swipeOffset = 0
                                swipeArmed = false
                            }
                            if dx > 64 {
                                if invertSwipe { onAddQueue() } else { onPlayNext() }
                            } else if dx < -64 {
                                if invertSwipe { onPlayNext() } else { onAddQueue() }
                            }
                        }
                )
        }
        .clipped()
    }
}
