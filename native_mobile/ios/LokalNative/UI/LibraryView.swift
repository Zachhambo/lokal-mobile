import SwiftUI
import UIKit
import UniformTypeIdentifiers

private struct LibraryAlbumItem: Identifiable {
    let id: String
    let title: String
    let artist: String
    let year: Int
    let collectionId: String?
    let artworkUrl: String?
    let trackCount: Int
    let isOnlineSaved: Bool
    let latestAddedAt: Int64
    let totalPlays: Int64
    let totalDurationMs: Int64
}

private struct LibraryArtistItem: Identifiable {
    let id: String
    let name: String
    let trackCount: Int
    let albumCount: Int
    let artworkUrl: String?
    let isFollowed: Bool
    let totalPlays: Int64
}

private enum ArtistSortOption: String, CaseIterable, Identifiable {
    case az = "A–Z"
    case za = "Z–A"
    case mostSongs = "Most songs"
    case mostPlayed = "Most played"
    var id: String { rawValue }
}

struct LibraryView: View {
    @EnvironmentObject var app: AppState
    var onOpenSettings: () -> Void = {}
    var onOpenDetail: (DetailDestination) -> Void = { _ in }

    @State private var selectedTab = 0
    @State private var showImporter = false
    @State private var showNewPlaylist = false
    @State private var newPlaylistName = ""

    // Hierarchical folder browser state
    @State private var currentFolderPath: String = ""

    // Full-screen playlist state (nil = list, "__liked__" = Liked Songs, else playlist ID)
    @State private var activePlaylistId: String? = nil
    @State private var activePlaylistTracks: [Track] = []
    @State private var albumSearchQuery = ""
    @State private var artistSearchQuery = ""
    @State private var artistSort: ArtistSortOption = .az
    @State private var openGenre: GenreGroup? = nil
    @State private var showRenameAlert = false
    @State private var renameText = ""
    @State private var showDeleteConfirm = false
    @State private var showM3uImporter = false
    @State private var m3uStatusMessage: String? = nil

    private let tabs = ["Songs", "Albums", "Artists", "Genres", "Playlists", "Folders"]
    private let albumGridColumns = [GridItem(.flexible(), spacing: 12), GridItem(.flexible(), spacing: 12)]

    private func norm(_ s: String) -> String {
        s.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
    }

    private func normalizeFolder(_ raw: String) -> String {
        let trimmed = raw
            .replacingOccurrences(of: "\\", with: "/")
            .trimmingCharacters(in: CharacterSet(charactersIn: "/ "))
        return trimmed.isEmpty ? "Music" : trimmed
    }

    private var sortedSongs: [Track] {
        switch app.librarySortOrder {
        case .mostRecent: return app.filteredTracks.sorted { $0.addedAt > $1.addedAt }
        case .oldest: return app.filteredTracks.sorted { $0.addedAt < $1.addedAt }
        case .titleAsc: return app.filteredTracks.sorted { $0.title.localizedCaseInsensitiveCompare($1.title) == .orderedAscending }
        case .titleDesc: return app.filteredTracks.sorted { $0.title.localizedCaseInsensitiveCompare($1.title) == .orderedDescending }
        case .artist: return app.filteredTracks.sorted { $0.artist.localizedCaseInsensitiveCompare($1.artist) == .orderedAscending }
        case .album: return app.filteredTracks.sorted { $0.album.localizedCaseInsensitiveCompare($1.album) == .orderedAscending }
        case .mostPlayed: return app.filteredTracks.sorted { $0.playCount > $1.playCount }
        case .duration: return app.filteredTracks.sorted { $0.durationMs > $1.durationMs }
        }
    }

    private var mergedAlbums: [LibraryAlbumItem] {
        var map: [String: LibraryAlbumItem] = [:]
        var buckets: [String: [Track]] = [:]
        var bucketArtistCounts: [String: [String: Int]] = [:]
        var folderToKey: [String: String] = [:]
        for t in app.filteredTracks {
            let albTitle = t.album.isEmpty ? "Unknown Album" : t.album
            let normAlb = norm(albTitle)
            let primaryDisplay = splitArtistCredits(t.artist).first.flatMap { $0.isEmpty ? nil : $0 }
                ?? (t.artist.isEmpty ? "Unknown Artist" : t.artist)
            let primaryArtist = norm(primaryDisplay)
            let normFolder = normalizeFolder(t.folderPath).lowercased()
            let folderKey: String? = (!normFolder.isEmpty && normFolder != "music") ? "\(normAlb)||\(normFolder)" : nil
            let key = folderKey.flatMap { folderToKey[$0] } ?? "\(normAlb)||\(primaryArtist)"
            if let fk = folderKey, folderToKey[fk] == nil { folderToKey[fk] = key }
            buckets[key, default: []].append(t)
            bucketArtistCounts[key, default: [:]][primaryDisplay, default: 0] += 1
        }
        for (key, tracks) in buckets {
            let title = tracks.first?.album.isEmpty == false ? tracks[0].album : "Unknown Album"
            let artist = bucketArtistCounts[key]?.max(by: { $0.value < $1.value })?.key
                ?? (tracks.first?.artist.isEmpty == false ? tracks[0].artist : "Unknown Artist")
            let year = tracks.map(\.year).filter { $0 > 0 }.max() ?? 0
            let art = tracks.first(where: { $0.artworkUri != nil })?.artworkUri
            map[key] = LibraryAlbumItem(
                id: key,
                title: title,
                artist: artist,
                year: year,
                collectionId: nil,
                artworkUrl: art,
                trackCount: tracks.count,
                isOnlineSaved: false,
                latestAddedAt: tracks.map(\.addedAt).max() ?? 0,
                totalPlays: tracks.reduce(0) { $0 + $1.playCount },
                totalDurationMs: tracks.reduce(0) { $0 + $1.durationMs }
            )
        }
        let q = norm(app.searchQuery)
        for saved in app.savedOnlineAlbums {
            if !q.isEmpty && !norm(saved.title).contains(q) && !norm(saved.artist).contains(q) {
                continue
            }
            let key = "\(norm(saved.artist))|\(norm(saved.title))"
            if map[key] == nil {
                map[key] = LibraryAlbumItem(
                    id: "online|\(key)",
                    title: saved.title,
                    artist: saved.artist,
                    year: saved.year ?? 0,
                    collectionId: saved.id.isEmpty ? nil : saved.id,
                    artworkUrl: saved.artworkUrl.isEmpty ? nil : saved.artworkUrl,
                    trackCount: saved.trackCount ?? 0,
                    isOnlineSaved: true,
                    latestAddedAt: 0,
                    totalPlays: 0,
                    totalDurationMs: 0
                )
            }
        }
        switch app.librarySortOrder {
        case .mostRecent: return map.values.sorted { $0.latestAddedAt > $1.latestAddedAt }
        case .oldest: return map.values.sorted { $0.latestAddedAt < $1.latestAddedAt }
        case .titleDesc: return map.values.sorted { $0.title.localizedCaseInsensitiveCompare($1.title) == .orderedDescending }
        case .artist: return map.values.sorted { $0.artist.localizedCaseInsensitiveCompare($1.artist) == .orderedAscending }
        case .mostPlayed: return map.values.sorted { $0.totalPlays > $1.totalPlays }
        case .duration: return map.values.sorted { $0.totalDurationMs > $1.totalDurationMs }
        default: return map.values.sorted { $0.title.localizedCaseInsensitiveCompare($1.title) == .orderedAscending }
        }
    }

    private var mergedArtists: [LibraryArtistItem] {
        var map: [String: LibraryArtistItem] = [:]
        let grouped = Dictionary(grouping: app.filteredTracks) {
            norm($0.artist.isEmpty ? "Unknown Artist" : $0.artist)
        }
        for (key, tracks) in grouped {
            let name = tracks.first?.artist.isEmpty == false ? tracks[0].artist : "Unknown Artist"
            let albums = Set(tracks.map { norm($0.album) }).count
            let art = tracks.first(where: { $0.artworkUri != nil })?.artworkUri
            map[key] = LibraryArtistItem(
                id: key,
                name: name,
                trackCount: tracks.count,
                albumCount: albums,
                artworkUrl: art,
                isFollowed: app.followedArtists.contains(key),
                totalPlays: tracks.reduce(0) { $0 + $1.playCount }
            )
        }
        let q = norm(app.searchQuery)
        for followed in app.followedArtists {
            let clean = followed.trimmingCharacters(in: .whitespacesAndNewlines)
            if clean.isEmpty { continue }
            let key = norm(clean)
            if !q.isEmpty && !key.contains(q) { continue }
            if map[key] == nil {
                map[key] = LibraryArtistItem(
                    id: "followed|\(key)",
                    name: clean,
                    trackCount: 0,
                    albumCount: 0,
                    artworkUrl: nil,
                    isFollowed: true,
                    totalPlays: 0
                )
            }
        }
        let aq = norm(artistSearchQuery)
        let filtered = aq.isEmpty ? Array(map.values) : map.values.filter { norm($0.name).contains(aq) }
        switch artistSort {
        case .az:
            return filtered.sorted { $0.name.localizedCaseInsensitiveCompare($1.name) == .orderedAscending }
        case .za:
            return filtered.sorted { $0.name.localizedCaseInsensitiveCompare($1.name) == .orderedDescending }
        case .mostSongs:
            return filtered.sorted {
                if $0.trackCount != $1.trackCount { return $0.trackCount > $1.trackCount }
                return $0.name.localizedCaseInsensitiveCompare($1.name) == .orderedAscending
            }
        case .mostPlayed:
            return filtered.sorted {
                if $0.totalPlays != $1.totalPlays { return $0.totalPlays > $1.totalPlays }
                return $0.name.localizedCaseInsensitiveCompare($1.name) == .orderedAscending
            }
        }
    }

    private var likedTracks: [Track] {
        app.tracks.filter(\.liked)
    }

    private var activeCustomPlaylist: PlaylistModel? {
        guard let pid = activePlaylistId, pid != "__liked__" else { return nil }
        return app.playlists.first(where: { $0.id == pid })
    }

    private func folderChildren(at base: String) -> (subfolders: [(name: String, fullPath: String, count: Int)], tracks: [Track]) {
        let prefix = base.isEmpty ? "" : "\(base)/"
        var folderCounts: [String: (fullPath: String, count: Int)] = [:]
        var directTracks: [Track] = []
        for track in app.filteredTracks {
            let fp = normalizeFolder(track.folderPath)
            if base.isEmpty {
                let parts = fp.split(separator: "/").map(String.init)
                if let first = parts.first {
                    let prev = folderCounts[first]
                    folderCounts[first] = (first, (prev?.count ?? 0) + 1)
                } else {
                    directTracks.append(track)
                }
            } else if fp == base {
                directTracks.append(track)
            } else if fp.hasPrefix(prefix) {
                let rest = String(fp.dropFirst(prefix.count))
                if let first = rest.split(separator: "/").first.map(String.init) {
                    let full = "\(base)/\(first)"
                    let prev = folderCounts[first]
                    folderCounts[first] = (full, (prev?.count ?? 0) + 1)
                }
            }
        }
        let sortedFolders = folderCounts
            .map { (name: $0.key, fullPath: $0.value.fullPath, count: $0.value.count) }
            .sorted { $0.name.localizedCaseInsensitiveCompare($1.name) == .orderedAscending }
        let sortedTracks = directTracks.sorted {
            $0.title.localizedCaseInsensitiveCompare($1.title) == .orderedAscending
        }
        return (sortedFolders, sortedTracks)
    }

    private func folderRecursiveTracks(at base: String) -> [Track] {
        if base.isEmpty { return app.filteredTracks }
        let prefix = "\(base)/"
        return app.filteredTracks.filter {
            let fp = normalizeFolder($0.folderPath)
            return fp == base || fp.hasPrefix(prefix)
        }
    }

    private func openPlaylist(_ id: String) {
        activePlaylistId = id
        if id == "__liked__" {
            activePlaylistTracks = likedTracks
        } else {
            activePlaylistTracks = []
            app.loadPlaylistTracks(id) { loaded in
                activePlaylistTracks = loaded
            }
        }
    }

    var body: some View {
        let accent = app.accentTheme.primaryColor
        let cardFill = app.accentTheme.cardColor

        ZStack {
            VStack(spacing: 12) {
                // Clean 44pt Flutter-style Header
                HStack(spacing: 10) {
                    Text("Library")
                        .font(.system(size: 26, weight: .heavy))
                        .foregroundColor(.white)
                    Spacer()
                    if selectedTab == 0 || selectedTab == 1 {
                        Menu {
                            ForEach(LibrarySortOrder.allCases) { order in
                                Button {
                                    app.setLibrarySortOrder(order)
                                } label: {
                                    if app.librarySortOrder == order {
                                        Label(order.label, systemImage: "checkmark")
                                    } else {
                                        Text(order.label)
                                    }
                                }
                            }
                        } label: {
                            Image(systemName: "arrow.up.arrow.down")
                                .font(.system(size: 16, weight: .semibold))
                                .foregroundColor(.white)
                                .frame(width: 44, height: 44)
                                .background(Color.white.opacity(0.08))
                                .overlay(Circle().stroke(Color.white.opacity(0.14), lineWidth: 1))
                                .clipShape(Circle())
                        }
                    }
                    Menu {
                        Button {
                            showNewPlaylist = true
                        } label: {
                            Label("New Playlist", systemImage: "music.note.list")
                        }
                        Button {
                            showImporter = true
                        } label: {
                            Label("Import Audio Files", systemImage: "folder.badge.plus")
                        }
                        Button {
                            app.scanDocumentsLibrary()
                        } label: {
                            Label(app.isScanning ? "Scanning…" : "Scan Library", systemImage: "arrow.clockwise")
                        }
                    } label: {
                        Image(systemName: "plus")
                            .font(.system(size: 18, weight: .semibold))
                            .foregroundColor(.white)
                            .frame(width: 44, height: 44)
                            .background(Color.white.opacity(0.08))
                            .overlay(Circle().stroke(Color.white.opacity(0.14), lineWidth: 1))
                            .clipShape(Circle())
                    }

                    LokalGlassCircleButton(systemName: "gearshape.fill", iconSize: 18, action: onOpenSettings)
                }
                .frame(height: 44)
                .padding(.horizontal, 16)
                .padding(.top, 8)

                // Floating Search Capsule
                HStack(spacing: 8) {
                    Image(systemName: "magnifyingglass")
                        .foregroundColor(accent)
                        .font(.system(size: 15, weight: .semibold))
                    TextField("Search songs, albums, artists, folders…", text: Binding(
                        get: { app.searchQuery },
                        set: { app.updateSearch($0) }
                    ))
                    .foregroundColor(.white)
                    .font(.system(size: 14))
                    .autocorrectionDisabled()
                    if !app.searchQuery.isEmpty {
                        Button { app.updateSearch("") } label: {
                            Image(systemName: "xmark.circle.fill")
                                .foregroundColor(.gray)
                        }
                        .buttonStyle(.plain)
                    }
                }
                .padding(.horizontal, 14)
                .padding(.vertical, 10)
                .background(cardFill)
                .overlay(Capsule().stroke(Color.white.opacity(0.09), lineWidth: 1))
                .clipShape(Capsule())
                .padding(.horizontal, 16)

                // Scrollable Capsule Tab Pills
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 8) {
                        ForEach(0..<tabs.count, id: \.self) { idx in
                            let selected = selectedTab == idx
                            Button {
                                withAnimation(.spring(response: 0.28, dampingFraction: 0.82)) {
                                    selectedTab = idx
                                }
                            } label: {
                                Text(tabs[idx])
                                    .font(.system(size: 13, weight: .bold))
                                    .foregroundColor(selected ? Color(red: 0.04, green: 0.04, blue: 0.06) : Color(red: 0.72, green: 0.74, blue: 0.82))
                                    .padding(.horizontal, 15)
                                    .padding(.vertical, 8)
                                    .background(Capsule().fill(selected ? accent : cardFill))
                                    .overlay(Capsule().stroke(selected ? accent : Color.white.opacity(0.09), lineWidth: 1))
                            }
                            .buttonStyle(.plain)
                        }
                    }
                    .padding(.horizontal, 16)
                }

                // Tab Content
                ScrollView(showsIndicators: false) {
                    switch selectedTab {
                    case 0:
                        songsTab(accent: accent)
                    case 1:
                        albumsTab(accent: accent, cardFill: cardFill)
                    case 2:
                        artistsTab(accent: accent, cardFill: cardFill)
                    case 3:
                        genresTab(accent: accent)
                    case 4:
                        playlistsTab(accent: accent, cardFill: cardFill)
                    default:
                        foldersTab(accent: accent, cardFill: cardFill)
                    }
                }
            }
            .background(app.accentTheme.backgroundColor.ignoresSafeArea())

            // Full-Screen Playlist / Liked Songs View (no modal popup)
            if let pid = activePlaylistId {
                playlistFullScreenView(
                    playlistId: pid,
                    accent: accent,
                    cardFill: cardFill
                )
                .transition(.move(edge: .trailing))
                .zIndex(20)
            }

            // In-place Genre Song Browser
            if let g = openGenre {
                genreDetailView(group: g, accent: accent)
                    .transition(.move(edge: .trailing))
                    .zIndex(21)
            }
        }
        .animation(.easeInOut(duration: 0.24), value: activePlaylistId)
        .animation(.easeInOut(duration: 0.24), value: openGenre?.id)
        .sheet(isPresented: $showImporter) {
            AudioDocumentPicker { urls in app.importAudioFiles(urls) }
        }
        .alert("New Playlist", isPresented: $showNewPlaylist) {
            TextField("Playlist name", text: $newPlaylistName)
            Button("Create") {
                let name = newPlaylistName.trimmingCharacters(in: .whitespacesAndNewlines)
                if !name.isEmpty { app.createPlaylist(name: name) }
                newPlaylistName = ""
            }
            Button("Cancel", role: .cancel) { newPlaylistName = "" }
        }
        .alert("Rename Playlist", isPresented: $showRenameAlert) {
            TextField("Playlist name", text: $renameText)
            Button("Save") {
                if let pl = activeCustomPlaylist {
                    let clean = renameText.trimmingCharacters(in: .whitespacesAndNewlines)
                    if !clean.isEmpty {
                        app.renamePlaylist(playlistId: pl.id, newName: clean)
                    }
                }
            }
            Button("Cancel", role: .cancel) {}
        }
        .confirmationDialog(
            "Delete \"\(activeCustomPlaylist?.name ?? "Playlist")\"?",
            isPresented: $showDeleteConfirm,
            titleVisibility: .visible
        ) {
            Button("Delete Playlist", role: .destructive) {
                if let pl = activeCustomPlaylist {
                    app.deletePlaylist(playlistId: pl.id)
                    activePlaylistId = nil
                }
            }
            Button("Cancel", role: .cancel) {}
        }
    }

    @ViewBuilder
    private func genresTab(accent: Color) -> some View {
        let summary = GenreTaxonomy.summarize(app.tracks)
        let visibleGroups = summary.noGenre.isEmpty
            ? summary.genres
            : (summary.genres + [GenreGroup(name: "No genre", tracks: summary.noGenre, isUnclassified: true)])

        VStack(alignment: .leading, spacing: 12) {
            Text("\(summary.genres.count) genres")
                .font(.system(size: 11, weight: .semibold, design: .monospaced))
                .foregroundColor(.gray)
                .padding(.horizontal, 22)
                .padding(.top, 4)

            LazyVGrid(columns: [GridItem(.flexible(), spacing: 14), GridItem(.flexible(), spacing: 14)], spacing: 14) {
                ForEach(visibleGroups) { group in
                    let tone = GenreTaxonomy.toneFor(group.name)
                    Button {
                        openGenre = group
                    } label: {
                        ZStack(alignment: .topLeading) {
                            LinearGradient(
                                stops: [
                                    .init(color: tone.highlight, location: 0.0),
                                    .init(color: tone.base, location: 0.45),
                                    .init(color: tone.base, location: 1.0)
                                ],
                                startPoint: .topLeading,
                                endPoint: .bottomTrailing
                            )
                            Rectangle()
                                .fill(Color.white.opacity(0.21))
                                .frame(height: 1)
                                .padding(.horizontal, 1)
                                .padding(.top, 1)
                            Image(systemName: tone.symbol)
                                .font(.system(size: 92, weight: .bold))
                                .foregroundColor(Color.white.opacity(0.19))
                                .rotationEffect(.radians(-0.18))
                                .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .bottomTrailing)
                                .offset(x: 18, y: 20)
                            VStack(alignment: .leading) {
                                Text(group.name)
                                    .font(.system(size: 22, weight: .heavy))
                                    .italic(tone.italic)
                                    .foregroundColor(.white)
                                    .lineLimit(3)
                                    .multilineTextAlignment(.leading)
                                Spacer()
                                Text(group.tracks.count == 1 ? "1 song" : "\(group.tracks.count) songs")
                                    .font(.system(size: 11, weight: .bold))
                                    .foregroundColor(.white)
                                    .padding(.horizontal, 10)
                                    .padding(.vertical, 5)
                                    .background(Color.white.opacity(0.13))
                                    .overlay(Capsule().stroke(Color.white.opacity(0.22), lineWidth: 1))
                                    .clipShape(Capsule())
                            }
                            .padding(EdgeInsets(top: 16, leading: 16, bottom: 14, trailing: 12))
                        }
                        .frame(height: 166)
                        .clipShape(RoundedRectangle(cornerRadius: 24, style: .continuous))
                    }
                    .buttonStyle(.plain)
                }
            }
            .padding(.horizontal, 20)
            .padding(.bottom, 165)
        }
        .padding(.top, 8)
    }

    @ViewBuilder
    private func genreDetailView(group: GenreGroup, accent: Color) -> some View {
        VStack(spacing: 0) {
            HStack(spacing: 12) {
                LokalGlassCircleButton(systemName: "chevron.left", iconSize: 16) {
                    openGenre = nil
                }
                VStack(alignment: .leading, spacing: 2) {
                    Text(group.name)
                        .font(.system(size: 20, weight: .bold))
                        .foregroundColor(.white)
                        .lineLimit(1)
                    Text(group.tracks.count == 1 ? "1 song" : "\(group.tracks.count) songs")
                        .font(.system(size: 12))
                        .foregroundColor(.gray)
                }
                Spacer()
                Button {
                    app.playSmartShuffled(group.tracks, source: group.name)
                } label: {
                    Image(systemName: "shuffle").foregroundColor(accent)
                }
                .buttonStyle(.plain)
                Button {
                    app.playQueue(group.tracks, startIndex: 0, source: group.name)
                } label: {
                    Text("Play")
                        .font(.system(size: 13, weight: .bold))
                        .foregroundColor(.black)
                        .padding(.horizontal, 14)
                        .padding(.vertical, 7)
                        .background(accent)
                        .clipShape(Capsule())
                }
                .buttonStyle(.plain)
            }
            .padding(.horizontal, 16)
            .padding(.vertical, 10)

            ScrollView(showsIndicators: false) {
                LazyVStack(spacing: 4) {
                    ForEach(Array(group.tracks.enumerated()), id: \.offset) { idx, track in
                        HStack(spacing: 12) {
                            TrackArtworkView(urlString: track.artworkUri, size: 46, cornerRadius: 10, accent: accent, seed: "\(track.artist):\(track.album)")
                            VStack(alignment: .leading, spacing: 2) {
                                Text(track.title).font(.system(size: 14, weight: .semibold)).foregroundColor(app.currentTrack?.id == track.id ? accent : .white).lineLimit(1)
                                Text(track.artist).font(.system(size: 12)).foregroundColor(.gray).lineLimit(1)
                            }
                            Spacer()
                        }
                        .padding(.horizontal, 16)
                        .padding(.vertical, 6)
                        .contentShape(Rectangle())
                        .onTapGesture {
                            app.playQueue(group.tracks, startIndex: idx, source: group.name)
                        }
                    }
                }
                .padding(.bottom, 165)
            }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .background(app.accentTheme.backgroundColor.ignoresSafeArea())
    }

    @ViewBuilder
    private func songsTab(accent: Color) -> some View {
        let songs = sortedSongs
        if songs.isEmpty {
            emptyState(icon: "music.note", title: "No songs found", subtitle: "Import audio files or clear your search filter.")
        } else {
            LazyVStack(spacing: 2) {
                ForEach(Array(songs.enumerated()), id: \.element.id) { idx, track in
                    TrackRowView(
                        track: track,
                        isActive: app.currentTrack?.id == track.id,
                        accent: accent,
                        onTap: { app.playQueue(songs, startIndex: idx, source: "Library") },
                        onLike: { app.toggleLike(track.id) },
                        onPlayNext: { app.playNext(track) },
                        onAddQueue: { app.addToQueue(track) },
                        onViewAlbum: { albumName in
                            onOpenDetail(.album(
                                title: albumName,
                                artist: track.artist,
                                year: track.year,
                                collectionId: nil,
                                artworkUrl: track.artworkUri,
                                initialOnline: true
                            ))
                        }
                    )
                }
            }
            .padding(.horizontal, 12)
            .padding(.bottom, 165)
        }
    }

    @ViewBuilder
    private func albumsTab(accent: Color, cardFill: Color) -> some View {
        let aq = albumSearchQuery.trimmingCharacters(in: .whitespacesAndNewlines)
        let filteredAlbums = aq.isEmpty ? mergedAlbums : mergedAlbums.filter {
            $0.title.localizedCaseInsensitiveContains(aq) ||
                $0.artist.localizedCaseInsensitiveContains(aq) ||
                ($0.year > 0 && String($0.year).contains(aq))
        }
        if mergedAlbums.isEmpty {
            emptyState(icon: "square.stack", title: "No albums yet", subtitle: "Local albums and saved online releases appear here.")
        } else {
            VStack(alignment: .leading, spacing: 12) {
                HStack(spacing: 8) {
                    Image(systemName: "magnifyingglass").foregroundColor(.gray)
                    TextField("Search albums, artists, or year…", text: $albumSearchQuery)
                        .foregroundColor(.white)
                        .font(.system(size: 14))
                        .autocorrectionDisabled()
                    if !albumSearchQuery.isEmpty {
                        Button { albumSearchQuery = "" } label: {
                            Image(systemName: "xmark.circle.fill").foregroundColor(.gray)
                        }
                        .buttonStyle(.plain)
                    }
                }
                .padding(.horizontal, 14)
                .padding(.vertical, 10)
                .background(Color.white.opacity(0.08))
                .clipShape(Capsule())
                .padding(.horizontal, 16)

                LazyVGrid(columns: albumGridColumns, spacing: 12) {
                    ForEach(filteredAlbums) { album in
                    VStack(alignment: .leading, spacing: 8) {
                        ZStack(alignment: .bottomTrailing) {
                            TrackArtworkView(
                                urlString: album.artworkUrl,
                                size: 152,
                                cornerRadius: 14,
                                accent: accent,
                                seed: "\(album.artist):\(album.title)"
                            )
                            .frame(maxWidth: .infinity)
                            if album.isOnlineSaved {
                                Text("ONLINE")
                                    .font(.system(size: 9, weight: .heavy))
                                    .foregroundColor(.black)
                                    .padding(.horizontal, 6)
                                    .padding(.vertical, 3)
                                    .background(accent)
                                    .clipShape(Capsule())
                                    .padding(6)
                            } else if album.trackCount > 0 {
                                Text("\(album.trackCount)")
                                    .font(.system(size: 10, weight: .bold))
                                    .foregroundColor(accent)
                                    .padding(.horizontal, 7)
                                    .padding(.vertical, 3)
                                    .background(Color.black.opacity(0.75))
                                    .clipShape(Capsule())
                                    .padding(6)
                            }
                        }
                        Text(album.title)
                            .font(.system(size: 14, weight: .semibold))
                            .foregroundColor(.white)
                            .lineLimit(1)
                        Text(album.artist)
                            .font(.system(size: 12))
                            .foregroundColor(Color(red: 0.58, green: 0.60, blue: 0.68))
                            .lineLimit(1)
                    }
                    .padding(10)
                    .obsidianCard(cornerRadius: 18, fill: cardFill)
                    .onTapGesture {
                        onOpenDetail(.album(
                            title: album.title,
                            artist: album.artist,
                            year: album.year,
                            collectionId: album.collectionId,
                            artworkUrl: album.artworkUrl,
                            initialOnline: true
                        ))
                    }
                }
            }
            .padding(.horizontal, 16)
            .padding(.bottom, 165)
            }
        }
    }

    @ViewBuilder
    private func artistsTab(accent: Color, cardFill: Color) -> some View {
        let artists = mergedArtists
        VStack(alignment: .leading, spacing: 10) {
            HStack(spacing: 8) {
                Image(systemName: "magnifyingglass").foregroundColor(.gray)
                TextField("Search artists…", text: $artistSearchQuery)
                    .foregroundColor(.white)
                    .font(.system(size: 14))
                    .autocorrectionDisabled()
                if !artistSearchQuery.isEmpty {
                    Button { artistSearchQuery = "" } label: {
                        Image(systemName: "xmark.circle.fill").foregroundColor(.gray)
                    }
                    .buttonStyle(.plain)
                }
            }
            .padding(.horizontal, 14)
            .padding(.vertical, 10)
            .background(Color.white.opacity(0.08))
            .clipShape(Capsule())
            .padding(.horizontal, 16)

            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 8) {
                    ForEach(ArtistSortOption.allCases) { opt in
                        let selected = artistSort == opt
                        Button {
                            artistSort = opt
                        } label: {
                            Text(opt.rawValue)
                                .font(.system(size: 12, weight: .semibold))
                                .foregroundColor(selected ? .black : .white)
                                .padding(.horizontal, 12)
                                .padding(.vertical, 6)
                                .background(selected ? accent : Color.white.opacity(0.08))
                                .clipShape(Capsule())
                        }
                        .buttonStyle(.plain)
                    }
                }
                .padding(.horizontal, 16)
            }

            if artists.isEmpty {
                emptyState(
                    icon: "person.2",
                    title: artistSearchQuery.isEmpty ? "No artists yet" : "No matching artists",
                    subtitle: artistSearchQuery.isEmpty ? "Local artists and followed artists appear here." : "Try another artist name."
                )
            } else {
                LazyVStack(spacing: 10) {
                    ForEach(artists) { artist in
                    let tint = ambientColorForSeed(artist.name, fallback: accent)
                    HStack(spacing: 12) {
                        ZStack {
                            Circle()
                                .fill(LinearGradient(colors: [tint.opacity(0.36), app.accentTheme.elevatedColor], startPoint: .topLeading, endPoint: .bottomTrailing))
                                .frame(width: 46, height: 46)
                                .overlay(Circle().stroke(tint.opacity(0.45), lineWidth: 1))
                            Text(String(artist.name.trimmingCharacters(in: .whitespaces).prefix(1)).uppercased())
                                .font(.system(size: 18, weight: .bold))
                                .foregroundColor(.white)
                        }
                        VStack(alignment: .leading, spacing: 2) {
                            Text(artist.name)
                                .font(.system(size: 15, weight: .semibold))
                                .foregroundColor(.white)
                                .lineLimit(1)
                            if artist.trackCount > 0 {
                                Text("\(artist.albumCount) album\(artist.albumCount == 1 ? "" : "s") · \(artist.trackCount) songs")
                                    .font(.system(size: 12))
                                    .foregroundColor(Color(red: 0.58, green: 0.60, blue: 0.68))
                            } else {
                                Text("Following")
                                    .font(.system(size: 12, weight: .medium))
                                    .foregroundColor(accent)
                            }
                        }
                        Spacer()
                        if artist.isFollowed {
                            Image(systemName: "checkmark.circle.fill")
                                .font(.system(size: 14))
                                .foregroundColor(accent)
                        }
                        Image(systemName: "chevron.right")
                            .font(.system(size: 13, weight: .semibold))
                            .foregroundColor(Color(red: 0.45, green: 0.47, blue: 0.56))
                    }
                    .padding(12)
                    .obsidianCard(cornerRadius: 18, fill: cardFill)
                    .onTapGesture {
                        onOpenDetail(.artist(
                            name: artist.name,
                            appleArtistId: nil,
                            initialOnline: true
                        ))
                    }
                }
                }
                .padding(.horizontal, 16)
                .padding(.bottom, 165)
            }
        }
    }

    @ViewBuilder
    private func playlistsTab(accent: Color, cardFill: Color) -> some View {
        LazyVStack(spacing: 10) {
            HStack(spacing: 10) {
                Button {
                    showNewPlaylist = true
                } label: {
                    Label("New Playlist", systemImage: "plus.circle.fill")
                        .font(.system(size: 14, weight: .bold))
                        .foregroundColor(Color(red: 0.04, green: 0.04, blue: 0.06))
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 12)
                        .background(accent)
                        .clipShape(Capsule())
                }
                .buttonStyle(.plain)

                Button {
                    showM3uImporter = true
                } label: {
                    Label("Import .m3u", systemImage: "square.and.arrow.down")
                        .font(.system(size: 14, weight: .semibold))
                        .foregroundColor(.white)
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 12)
                        .background(cardFill)
                        .overlay(Capsule().stroke(Color.white.opacity(0.16), lineWidth: 1))
                        .clipShape(Capsule())
                }
                .buttonStyle(.plain)
            }
            .fileImporter(
                isPresented: $showM3uImporter,
                allowedContentTypes: [.m3uPlaylist, .plainText, .data],
                allowsMultipleSelection: false
            ) { result in
                if case .success(let urls) = result, let url = urls.first {
                    let accessed = url.startAccessingSecurityScopedResource()
                    defer { if accessed { url.stopAccessingSecurityScopedResource() } }
                    let name = url.deletingPathExtension().lastPathComponent
                    if let content = try? String(contentsOf: url, encoding: .utf8), !content.isEmpty {
                        app.importM3uPlaylist(name: name, content: content) { matched, total in
                            m3uStatusMessage = matched > 0
                                ? "Imported \"\(name)\" (\(matched)/\(total) songs matched)"
                                : "No matching local songs found in \(total) entries."
                        }
                    } else {
                        m3uStatusMessage = "Could not read selected playlist file."
                    }
                }
            }
            .alert("Playlist Import", isPresented: Binding(get: { m3uStatusMessage != nil }, set: { if !$0 { m3uStatusMessage = nil } })) {
                Button("OK", role: .cancel) { m3uStatusMessage = nil }
            } message: {
                Text(m3uStatusMessage ?? "")
            }

            // Pinned Liked Songs playlist
            HStack(spacing: 12) {
                ZStack {
                    RoundedRectangle(cornerRadius: 12, style: .continuous)
                        .fill(LinearGradient(colors: [Color.pink.opacity(0.85), accent.opacity(0.85)], startPoint: .topLeading, endPoint: .bottomTrailing))
                        .frame(width: 48, height: 48)
                    Image(systemName: "heart.fill")
                        .font(.system(size: 18, weight: .bold))
                        .foregroundColor(.white)
                }
                VStack(alignment: .leading, spacing: 2) {
                    Text("Liked Songs")
                        .font(.system(size: 15, weight: .bold))
                        .foregroundColor(.white)
                    Text("\(likedTracks.count) song\(likedTracks.count == 1 ? "" : "s")")
                        .font(.system(size: 12))
                        .foregroundColor(Color(red: 0.58, green: 0.60, blue: 0.68))
                }
                Spacer()
                Image(systemName: "chevron.right")
                    .font(.system(size: 13, weight: .semibold))
                    .foregroundColor(Color(red: 0.45, green: 0.47, blue: 0.56))
            }
            .padding(12)
            .obsidianCard(cornerRadius: 18, fill: cardFill)
            .onTapGesture {
                openPlaylist("__liked__")
            }

            ForEach(app.playlists) { pl in
                HStack(spacing: 12) {
                    ZStack {
                        RoundedRectangle(cornerRadius: 12, style: .continuous)
                            .fill(accent.opacity(0.14))
                            .frame(width: 48, height: 48)
                        Image(systemName: "music.note.list")
                            .foregroundColor(accent)
                    }
                    VStack(alignment: .leading, spacing: 2) {
                        Text(pl.name)
                            .font(.system(size: 15, weight: .semibold))
                            .foregroundColor(.white)
                        Text("\(pl.trackCount) song\(pl.trackCount == 1 ? "" : "s")")
                            .font(.system(size: 12))
                            .foregroundColor(Color(red: 0.58, green: 0.60, blue: 0.68))
                    }
                    Spacer()
                    Image(systemName: "chevron.right")
                        .font(.system(size: 13, weight: .semibold))
                        .foregroundColor(Color(red: 0.45, green: 0.47, blue: 0.56))
                }
                .padding(12)
                .obsidianCard(cornerRadius: 18, fill: cardFill)
                .onTapGesture {
                    openPlaylist(pl.id)
                }
            }
        }
        .padding(.horizontal, 16)
        .padding(.bottom, 165)
    }

    @ViewBuilder
    private func foldersTab(accent: Color, cardFill: Color) -> some View {
        let children = folderChildren(at: currentFolderPath)
        let recursiveTracks = folderRecursiveTracks(at: currentFolderPath)
        let segments = currentFolderPath.isEmpty ? [] : currentFolderPath.split(separator: "/").map(String.init)

        LazyVStack(alignment: .leading, spacing: 10) {
            // Breadcrumbs + Back
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 6) {
                    if !currentFolderPath.isEmpty {
                        Button {
                            let parent = segments.dropLast().joined(separator: "/")
                            currentFolderPath = parent
                        } label: {
                            Image(systemName: "chevron.left")
                                .font(.system(size: 12, weight: .bold))
                                .foregroundColor(.white)
                                .frame(width: 28, height: 28)
                                .background(Color.white.opacity(0.09))
                                .clipShape(Circle())
                        }
                        .buttonStyle(.plain)
                    }

                    Button {
                        currentFolderPath = ""
                    } label: {
                        Text("Root")
                            .font(.system(size: 12, weight: currentFolderPath.isEmpty ? .bold : .medium))
                            .foregroundColor(currentFolderPath.isEmpty ? .black : .white)
                            .padding(.horizontal, 10)
                            .padding(.vertical, 5)
                            .background(currentFolderPath.isEmpty ? accent : Color.white.opacity(0.08))
                            .clipShape(Capsule())
                    }
                    .buttonStyle(.plain)

                    ForEach(Array(segments.enumerated()), id: \.offset) { idx, seg in
                        Image(systemName: "chevron.right")
                            .font(.system(size: 10))
                            .foregroundColor(.gray)
                        let target = segments.prefix(idx + 1).joined(separator: "/")
                        let isLast = idx == segments.count - 1
                        Button {
                            currentFolderPath = target
                        } label: {
                            Text(seg)
                                .font(.system(size: 12, weight: isLast ? .bold : .medium))
                                .foregroundColor(isLast ? .black : .white)
                                .padding(.horizontal, 10)
                                .padding(.vertical, 5)
                                .background(isLast ? accent : Color.white.opacity(0.08))
                                .clipShape(Capsule())
                        }
                        .buttonStyle(.plain)
                    }
                }
            }

            if !recursiveTracks.isEmpty {
                HStack(spacing: 10) {
                    Button {
                        app.playQueue(recursiveTracks, startIndex: 0, source: currentFolderPath.isEmpty ? "Folders" : (segments.last ?? "Folder"))
                    } label: {
                        Label("Play All (\(recursiveTracks.count))", systemImage: "play.fill")
                            .font(.system(size: 13, weight: .bold))
                            .foregroundColor(.black)
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 10)
                            .background(accent)
                            .clipShape(Capsule())
                    }
                    .buttonStyle(.plain)

                    Button {
                        app.playSmartShuffled(recursiveTracks, source: currentFolderPath.isEmpty ? "Folders" : (segments.last ?? "Folder"))
                    } label: {
                        Label("Shuffle", systemImage: "shuffle")
                            .font(.system(size: 13, weight: .semibold))
                            .foregroundColor(.white)
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 10)
                            .background(Color.white.opacity(0.08))
                            .overlay(Capsule().stroke(Color.white.opacity(0.14), lineWidth: 1))
                            .clipShape(Capsule())
                    }
                    .buttonStyle(.plain)
                }
            }

            if children.subfolders.isEmpty && children.tracks.isEmpty {
                emptyState(icon: "folder", title: "Empty folder", subtitle: "No subfolders or audio files here.")
            } else {
                ForEach(children.subfolders, id: \.fullPath) { folder in
                    HStack(spacing: 12) {
                        ZStack {
                            RoundedRectangle(cornerRadius: 12, style: .continuous)
                                .fill(accent.opacity(0.14))
                                .frame(width: 44, height: 44)
                            Image(systemName: "folder.fill")
                                .font(.system(size: 18))
                                .foregroundColor(accent)
                        }
                        VStack(alignment: .leading, spacing: 2) {
                            Text(folder.name)
                                .font(.system(size: 15, weight: .semibold))
                                .foregroundColor(.white)
                                .lineLimit(1)
                            Text("\(folder.count) song\(folder.count == 1 ? "" : "s")")
                                .font(.system(size: 12))
                                .foregroundColor(Color(red: 0.58, green: 0.60, blue: 0.68))
                        }
                        Spacer()
                        Image(systemName: "chevron.right")
                            .font(.system(size: 13, weight: .semibold))
                            .foregroundColor(Color(red: 0.45, green: 0.47, blue: 0.56))
                    }
                    .padding(12)
                    .obsidianCard(cornerRadius: 18, fill: cardFill)
                    .onTapGesture {
                        currentFolderPath = folder.fullPath
                    }
                }

                ForEach(Array(children.tracks.enumerated()), id: \.element.id) { idx, track in
                    TrackRowView(
                        track: track,
                        isActive: app.currentTrack?.id == track.id,
                        accent: accent,
                        onTap: { app.playQueue(children.tracks, startIndex: idx, source: segments.last ?? "Folder") },
                        onLike: { app.toggleLike(track.id) },
                        onPlayNext: { app.playNext(track) },
                        onAddQueue: { app.addToQueue(track) },
                        onViewAlbum: { albumName in
                            onOpenDetail(.album(
                                title: albumName,
                                artist: track.artist,
                                year: track.year,
                                collectionId: nil,
                                artworkUrl: track.artworkUri,
                                initialOnline: true
                            ))
                        }
                    )
                }
            }
        }
        .padding(.horizontal, 16)
        .padding(.bottom, 165)
    }

    @ViewBuilder
    private func playlistFullScreenView(playlistId: String, accent: Color, cardFill: Color) -> some View {
        let isLiked = playlistId == "__liked__"
        let displayTitle = isLiked ? "Liked Songs" : (activeCustomPlaylist?.name ?? "Playlist")
        let rows = isLiked ? likedTracks : activePlaylistTracks

        VStack(spacing: 0) {
            // Clean 44pt floating top bar
            HStack(spacing: 10) {
                LokalGlassCircleButton(systemName: "chevron.left", iconSize: 17) {
                    activePlaylistId = nil
                }
                Text(displayTitle)
                    .font(.system(size: 18, weight: .bold))
                    .foregroundColor(.white)
                    .lineLimit(1)
                Spacer()
                if !isLiked, let pl = activeCustomPlaylist {
                    Menu {
                        Button {
                            renameText = pl.name
                            showRenameAlert = true
                        } label: {
                            Label("Rename Playlist", systemImage: "pencil")
                        }
                        Button(role: .destructive) {
                            showDeleteConfirm = true
                        } label: {
                            Label("Delete Playlist", systemImage: "trash")
                        }
                    } label: {
                        Image(systemName: "ellipsis")
                            .font(.system(size: 18, weight: .semibold))
                            .foregroundColor(.white)
                            .frame(width: 44, height: 44)
                            .background(Color.white.opacity(0.08))
                            .overlay(Circle().stroke(Color.white.opacity(0.14), lineWidth: 1))
                            .clipShape(Circle())
                    }
                }
            }
            .frame(height: 44)
            .padding(.horizontal, 16)
            .padding(.top, 8)
            .padding(.bottom, 10)

            ScrollView(showsIndicators: false) {
                VStack(alignment: .leading, spacing: 14) {
                    HStack(spacing: 14) {
                        ZStack {
                            if isLiked {
                                RoundedRectangle(cornerRadius: 18, style: .continuous)
                                    .fill(LinearGradient(colors: [Color.pink.opacity(0.85), accent.opacity(0.85)], startPoint: .topLeading, endPoint: .bottomTrailing))
                                    .frame(width: 82, height: 82)
                                Image(systemName: "heart.fill")
                                    .font(.system(size: 30, weight: .bold))
                                    .foregroundColor(.white)
                            } else {
                                TrackArtworkView(
                                    urlString: rows.first(where: { $0.artworkUri != nil })?.artworkUri,
                                    size: 82,
                                    cornerRadius: 18,
                                    accent: accent,
                                    seed: displayTitle
                                )
                            }
                        }
                        VStack(alignment: .leading, spacing: 4) {
                            Text(isLiked ? "FAVOURITES" : "PLAYLIST")
                                .font(.system(size: 10, weight: .heavy))
                                .tracking(1.1)
                                .foregroundColor(accent)
                            Text(displayTitle)
                                .font(.system(size: 22, weight: .bold))
                                .foregroundColor(.white)
                                .lineLimit(2)
                            Text("\(rows.count) song\(rows.count == 1 ? "" : "s")")
                                .font(.system(size: 13))
                                .foregroundColor(Color(red: 0.62, green: 0.64, blue: 0.72))
                        }
                        Spacer()
                    }

                    HStack(spacing: 10) {
                        Button {
                            if !rows.isEmpty { app.playQueue(rows, startIndex: 0, source: displayTitle) }
                        } label: {
                            Label("Play All", systemImage: "play.fill")
                                .font(.system(size: 14, weight: .bold))
                                .foregroundColor(.black)
                                .frame(maxWidth: .infinity)
                                .padding(.vertical, 11)
                                .background(accent)
                                .clipShape(Capsule())
                        }
                        .buttonStyle(.plain)
                        .disabled(rows.isEmpty)

                        Button {
                            if !rows.isEmpty { app.playSmartShuffled(rows, source: displayTitle) }
                        } label: {
                            Label("Shuffle", systemImage: "shuffle")
                                .font(.system(size: 14, weight: .semibold))
                                .foregroundColor(.white)
                                .frame(maxWidth: .infinity)
                                .padding(.vertical, 11)
                                .background(Color.white.opacity(0.08))
                                .overlay(Capsule().stroke(Color.white.opacity(0.14), lineWidth: 1))
                                .clipShape(Capsule())
                        }
                        .buttonStyle(.plain)
                        .disabled(rows.isEmpty)
                    }

                    if rows.isEmpty {
                        emptyState(
                            icon: isLiked ? "heart" : "music.note.list",
                            title: isLiked ? "No liked songs yet" : "Playlist is empty",
                            subtitle: isLiked ? "Tap the heart on any song to save it here." : "Add songs from the player or library menu."
                        )
                    } else {
                        LazyVStack(spacing: 4) {
                            ForEach(Array(rows.enumerated()), id: \.offset) { idx, track in
                                HStack(spacing: 4) {
                                    TrackRowView(
                                        track: track,
                                        isActive: app.currentTrack?.id == track.id,
                                        accent: accent,
                                        onTap: { app.playQueue(rows, startIndex: idx, source: displayTitle) },
                                        onLike: { app.toggleLike(track.id) },
                                        onPlayNext: { app.playNext(track) },
                                        onAddQueue: { app.addToQueue(track) },
                                        onViewAlbum: { albumName in
                                            onOpenDetail(.album(
                                                title: albumName,
                                                artist: track.artist,
                                                year: track.year,
                                                collectionId: nil,
                                                artworkUrl: track.artworkUri,
                                                initialOnline: true
                                            ))
                                        }
                                    )
                                    if !isLiked {
                                        Button {
                                            app.removeTrackFromPlaylist(playlistId: playlistId, trackId: track.id) { updated in
                                                activePlaylistTracks = updated
                                            }
                                        } label: {
                                            Image(systemName: "minus.circle")
                                                .font(.system(size: 17))
                                                .foregroundColor(Color.white.opacity(0.5))
                                                .frame(width: 34, height: 34)
                                        }
                                        .buttonStyle(.plain)
                                    }
                                }
                            }
                        }
                    }
                }
                .padding(.horizontal, 16)
                .padding(.top, 6)
                .padding(.bottom, 165)
            }
        }
        .background(app.accentTheme.backgroundColor.ignoresSafeArea())
    }

    private func emptyState(icon: String, title: String, subtitle: String) -> some View {
        VStack(spacing: 8) {
            Image(systemName: icon)
                .font(.system(size: 30))
                .foregroundColor(.gray.opacity(0.7))
            Text(title)
                .font(.system(size: 16, weight: .semibold))
                .foregroundColor(.white)
            Text(subtitle)
                .font(.system(size: 12))
                .foregroundColor(.gray)
                .multilineTextAlignment(.center)
        }
        .frame(maxWidth: .infinity)
        .padding(.vertical, 44)
    }
}

struct AudioDocumentPicker: UIViewControllerRepresentable {
    let onPicked: ([URL]) -> Void

    func makeCoordinator() -> Coordinator { Coordinator(onPicked: onPicked) }

    func makeUIViewController(context: Context) -> UIDocumentPickerViewController {
        let picker = UIDocumentPickerViewController(forOpeningContentTypes: [UTType.audio], asCopy: false)
        picker.allowsMultipleSelection = true
        picker.delegate = context.coordinator
        return picker
    }

    func updateUIViewController(_ uiViewController: UIDocumentPickerViewController, context: Context) {}

    final class Coordinator: NSObject, UIDocumentPickerDelegate {
        let onPicked: ([URL]) -> Void
        init(onPicked: @escaping ([URL]) -> Void) { self.onPicked = onPicked }

        func documentPicker(_ controller: UIDocumentPickerViewController, didPickDocumentsAt urls: [URL]) {
            onPicked(urls)
        }
    }
}
