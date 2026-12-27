import SwiftUI

struct SearchView: View {
    @EnvironmentObject var app: AppState
    var onOpenSettings: () -> Void = {}
    var onOpenDetail: (DetailDestination) -> Void = { _ in }

    private enum Scope: String, CaseIterable, Identifiable {
        case all = "All"
        case tracks = "Tracks"
        case online = "Online"
        case albums = "Albums"
        case artists = "Artists"
        var id: String { rawValue }
    }

    @State private var scope: Scope = .all
    @State private var searchWorkItem: DispatchWorkItem? = nil
    @State private var onlineStatus: String? = nil

    var body: some View {
        let accent = app.accentTheme.primaryColor
        let cardFill = app.accentTheme.cardColor
        let q = app.searchQuery.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()

        let matchedTracks = q.isEmpty ? Array(app.tracks.prefix(12)) : app.filteredTracks
        let matchedAlbums = app.albumsForCoverFlow.filter {
            q.isEmpty || $0.album.lowercased().contains(q) || $0.artist.lowercased().contains(q)
        }
        let artistGroups = Dictionary(grouping: app.tracks) { $0.artist.isEmpty ? "Unknown Artist" : $0.artist }
        let matchedArtists = artistGroups.keys.sorted().filter {
            q.isEmpty || $0.lowercased().contains(q)
        }.prefix(16)

        ScrollView(showsIndicators: false) {
            VStack(alignment: .leading, spacing: 16) {
                HStack {
                    Text("Search")
                        .font(.system(size: 26, weight: .heavy))
                        .foregroundColor(.white)
                    Spacer()
                    LokalGlassCircleButton(systemName: "gearshape.fill", iconSize: 18, action: onOpenSettings)
                }
                .frame(height: 44)

                // Search bar
                HStack(spacing: 10) {
                    Image(systemName: "magnifyingglass")
                        .foregroundColor(.gray)
                    TextField("Search tracks, artists, albums…", text: Binding(
                        get: { app.searchQuery },
                        set: { value in
                            app.updateSearch(value)
                            searchWorkItem?.cancel()
                            let item = DispatchWorkItem {
                                app.searchOnline(query: value)
                            }
                            searchWorkItem = item
                            DispatchQueue.main.asyncAfter(deadline: .now() + 0.35, execute: item)
                        }
                    ))
                    .foregroundColor(.white)
                    .autocorrectionDisabled()
                    if !app.searchQuery.isEmpty {
                        Button {
                            app.updateSearch("")
                        } label: {
                            Image(systemName: "xmark.circle.fill")
                                .foregroundColor(.gray)
                        }
                        .buttonStyle(.plain)
                    }
                }
                .padding(.horizontal, 14)
                .padding(.vertical, 12)
                .obsidianCard(cornerRadius: 16, fill: cardFill)

                // Scope pills
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 8) {
                        ForEach(Scope.allCases) { tab in
                            let active = scope == tab
                            Button {
                                scope = tab
                            } label: {
                                Text(tab.rawValue)
                                    .font(.system(size: 13, weight: .semibold))
                                    .foregroundColor(active ? Color(red: 0.04, green: 0.04, blue: 0.06) : Color(red: 0.68, green: 0.70, blue: 0.78))
                                    .padding(.horizontal, 14)
                                    .padding(.vertical, 8)
                                    .background(active ? accent : cardFill)
                                    .clipShape(Capsule())
                            }
                            .buttonStyle(.plain)
                        }
                    }
                }

                // Online search results (Kouzu, Monochrome, SoundCloud, YTM, HTTP add-ons)
                if scope == .online || (scope == .all && q.count >= 2) {
                    HStack {
                        Text("Online (\(app.onlineSearchResults.count))")
                            .font(.system(size: 18, weight: .bold))
                            .foregroundColor(.white)
                        Spacer()
                        if app.onlineSearchLoading {
                            ProgressView().tint(accent)
                        }
                    }

                    if !app.onlineSearchErrors.isEmpty {
                        Text(app.onlineSearchErrors.map { "\($0.key.uppercased()): \($0.value)" }.joined(separator: " · "))
                            .font(.system(size: 11))
                            .foregroundColor(.red)
                    }
                    if let status = onlineStatus {
                        Text(status)
                            .font(.system(size: 11))
                            .foregroundColor(.red)
                    }

                    if !app.onlineSearchLoading && q.count < 2 {
                        Text("Type at least 2 characters to search online sources (Kouzu, Monochrome, SoundCloud, YTM & HTTP add-ons).")
                            .font(.system(size: 12))
                            .foregroundColor(.gray)
                    } else if !app.onlineSearchLoading && app.onlineSearchResults.isEmpty {
                        Text("No online matches for “\(app.searchQuery)”.")
                            .font(.system(size: 12))
                            .foregroundColor(.gray)
                    } else {
                        LazyVStack(spacing: 8) {
                            ForEach(app.onlineSearchResults, id: \.selfId) { item in
                                HStack(spacing: 12) {
                                    TrackArtworkView(
                                        urlString: item.artworkUrl,
                                        size: 48,
                                        cornerRadius: 10,
                                        accent: accent,
                                        seed: "\(item.artist):\(item.title)"
                                    )
                                    VStack(alignment: .leading, spacing: 2) {
                                        Text(item.title)
                                            .font(.system(size: 15, weight: .semibold))
                                            .foregroundColor(.white)
                                            .lineLimit(1)
                                        Text(item.album.isEmpty ? item.artist : "\(item.artist) · \(item.album)")
                                            .font(.system(size: 12))
                                            .foregroundColor(.gray)
                                            .lineLimit(1)
                                        HStack(spacing: 6) {
                                            Text(item.sourceName.uppercased())
                                                .font(.system(size: 9, weight: .heavy))
                                                .foregroundColor(accent)
                                            let badge = (item.quality.isEmpty ? item.codec : item.quality).uppercased()
                                            if !badge.isEmpty {
                                                Text(badge)
                                                    .font(.system(size: 9, weight: .bold))
                                                    .foregroundColor(.gray)
                                            }
                                        }
                                    }
                                    Spacer()
                                    Image(systemName: "play.fill")
                                        .font(.system(size: 14))
                                        .foregroundColor(accent)
                                }
                                .padding(10)
                                .obsidianCard(cornerRadius: 16, fill: cardFill)
                                .onTapGesture {
                                    onlineStatus = nil
                                    app.playOnlineTrack(item) { err in
                                        onlineStatus = err
                                    }
                                }
                            }
                        }
                    }

                    HStack(spacing: 8) {
                        Image(systemName: "info.circle")
                            .font(.system(size: 11))
                            .foregroundColor(.gray)
                        Text("Sandboxed Mornye JS add-ons (.sflx) are currently Android-only.")
                            .font(.system(size: 10))
                            .foregroundColor(.gray)
                    }
                    .padding(.horizontal, 4)
                }

                if scope == .all || scope == .tracks {
                    Text("Local Tracks (\(matchedTracks.count))")
                        .font(.system(size: 18, weight: .bold))
                        .foregroundColor(.white)

                    if matchedTracks.isEmpty {
                        Text(q.isEmpty ? "Import audio files to search your local library." : "No local matches for “\(app.searchQuery)”.")
                            .font(.system(size: 13))
                            .foregroundColor(.gray)
                    } else {
                        LazyVStack(spacing: 4) {
                            ForEach(Array(matchedTracks.enumerated()), id: \.element.id) { idx, track in
                                TrackRowView(
                                    track: track,
                                    isActive: app.currentTrack?.id == track.id,
                                    accent: accent,
                                    onTap: { app.playQueue(matchedTracks, startIndex: idx, source: "Search") },
                                    onLike: { app.toggleLike(track.id) },
                                    onPlayNext: { app.playNext(track) },
                                    onAddQueue: { app.addToQueue(track) }
                                )
                            }
                        }
                    }
                }

                if (scope == .all || scope == .albums) && !matchedAlbums.isEmpty {
                    Text("Albums (\(matchedAlbums.count))")
                        .font(.system(size: 18, weight: .bold))
                        .foregroundColor(.white)

                    LazyVStack(spacing: 8) {
                        ForEach(matchedAlbums.prefix(16)) { album in
                            HStack(spacing: 12) {
                                TrackArtworkView(
                                    urlString: album.artworkUri,
                                    size: 48,
                                    cornerRadius: 10,
                                    accent: accent,
                                    seed: album.key
                                )
                                VStack(alignment: .leading, spacing: 2) {
                                    Text(album.album)
                                        .font(.system(size: 15, weight: .semibold))
                                        .foregroundColor(.white)
                                        .lineLimit(1)
                                    Text("\(album.artist) · \(album.tracks.count) tracks")
                                        .font(.system(size: 12))
                                        .foregroundColor(.gray)
                                        .lineLimit(1)
                                }
                                Spacer()
                                Image(systemName: "play.fill")
                                    .font(.system(size: 14))
                                    .foregroundColor(accent)
                            }
                            .padding(10)
                            .obsidianCard(cornerRadius: 16, fill: cardFill)
                            .onTapGesture {
                                onOpenDetail(.album(
                                    title: album.album,
                                    artist: album.artist,
                                    year: album.tracks.first?.year ?? 0,
                                    collectionId: nil,
                                    artworkUrl: album.artworkUri,
                                    initialOnline: true
                                ))
                            }
                        }
                    }
                }

                if (scope == .all || scope == .artists) && !matchedArtists.isEmpty {
                    Text("Artists (\(matchedArtists.count))")
                        .font(.system(size: 18, weight: .bold))
                        .foregroundColor(.white)

                    LazyVStack(spacing: 8) {
                        ForEach(Array(matchedArtists), id: \.self) { artistName in
                            let list = artistGroups[artistName] ?? []
                            HStack(spacing: 12) {
                                TrackArtworkView(
                                    urlString: list.first?.artworkUri,
                                    size: 44,
                                    cornerRadius: 22,
                                    accent: accent,
                                    seed: artistName
                                )
                                VStack(alignment: .leading, spacing: 2) {
                                    Text(artistName)
                                        .font(.system(size: 15, weight: .semibold))
                                        .foregroundColor(.white)
                                        .lineLimit(1)
                                    Text("\(list.count) local tracks")
                                        .font(.system(size: 12))
                                        .foregroundColor(.gray)
                                }
                                Spacer()
                                Image(systemName: "play.fill")
                                    .font(.system(size: 14))
                                    .foregroundColor(accent)
                            }
                            .padding(10)
                            .obsidianCard(cornerRadius: 16, fill: cardFill)
                            .onTapGesture {
                                onOpenDetail(.artist(
                                    name: artistName,
                                    appleArtistId: nil,
                                    initialOnline: true
                                ))
                            }
                        }
                    }
                }
            }
            .padding(.horizontal, 16)
            .padding(.top, 12)
            .padding(.bottom, 165)
        }
        .background(app.accentTheme.backgroundColor.ignoresSafeArea())
    }
}
