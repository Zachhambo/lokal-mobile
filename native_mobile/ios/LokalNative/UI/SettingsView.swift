import SwiftUI
import UIKit
import AVKit

private struct AudioRoutePickerButton: UIViewRepresentable {
    func makeUIView(context: Context) -> AVRoutePickerView {
        let picker = AVRoutePickerView()
        picker.tintColor = .white
        picker.activeTintColor = UIColor(red: 0.91, green: 1.0, blue: 0.34, alpha: 1.0)
        picker.prioritizesVideoDevices = false
        return picker
    }

    func updateUIView(_ uiView: AVRoutePickerView, context: Context) {}
}

private struct ExportedLogFile: Identifiable {
    let id = UUID()
    let url: URL
}

private struct LogShareSheet: UIViewControllerRepresentable {
    let url: URL

    func makeUIViewController(context: Context) -> UIActivityViewController {
        UIActivityViewController(activityItems: [url], applicationActivities: nil)
    }

    func updateUIViewController(_ uiViewController: UIActivityViewController, context: Context) {}
}

struct SettingsView: View {
    @EnvironmentObject var app: AppState
    @Environment(\.dismiss) private var dismiss
    @State private var showSourcesSheet: Bool = false
    @State private var hasCrashReport: Bool = DiagnosticsLogger.shared.hasCrashReport
    @State private var exportedLogItem: ExportedLogFile? = nil
    @State private var logsStatusNote: String? = nil
    @State private var updateChecking: Bool = false
    @State private var updateStatusText: String? = nil
    @State private var updateAvailableVersion: String? = nil
    @State private var showStoreSetup: Bool = false

    var body: some View {
        let accent = app.accentTheme.primaryColor
        let cardFill = app.accentTheme.cardColor
        let maxHour = max(1, Int(app.recap.hourlyClock.max() ?? 1))
        let maxArtistPlays = max(UInt64(1), app.recap.topArtists.map { $0.playCount }.max() ?? 1)

        VStack(spacing: 0) {
            HStack(spacing: 12) {
                LokalGlassCircleButton(systemName: "chevron.down", iconSize: 17) {
                    dismiss()
                }
                Text("Settings")
                    .font(.system(size: 22, weight: .bold))
                    .foregroundColor(.white)
                Spacer()
            }
            .frame(height: 44)
            .padding(.horizontal, 16)
            .padding(.top, 12)
            .padding(.bottom, 6)

            ScrollView(showsIndicators: false) {
                VStack(alignment: .leading, spacing: 16) {

                // Visual Listening Recap Card (Total Plays, Minutes, Artists, Ranked Bars & 24h Clock)
                VStack(alignment: .leading, spacing: 14) {
                    HStack {
                        Text("LISTENING RECAP")
                            .font(.system(size: 10, weight: .heavy))
                            .tracking(1.1)
                            .foregroundColor(accent)
                        Spacer()
                        Text("RUST SQLITE")
                            .font(.system(size: 10, weight: .bold))
                            .foregroundColor(Color(red: 0.45, green: 0.47, blue: 0.56))
                    }

                    HStack {
                        recapMetric("Plays", "\(app.recap.totalPlays)")
                        Spacer()
                        recapMetric("Minutes", String(format: "%.1f", app.recap.totalListeningMinutes))
                        Spacer()
                        recapMetric("Artists", "\(app.recap.uniqueArtists)")
                        Spacer()
                        recapMetric("Tracks", "\(app.recap.uniqueTracks)")
                    }

                    if !app.recap.topArtists.isEmpty {
                        Divider().background(Color.white.opacity(0.08))
                        Text("Top Artists")
                            .font(.system(size: 14, weight: .bold))
                            .foregroundColor(.white)

                        VStack(spacing: 10) {
                            ForEach(Array(app.recap.topArtists.prefix(4).enumerated()), id: \.offset) { idx, artist in
                                let ratio = max(0.12, Double(artist.playCount) / Double(maxArtistPlays))
                                VStack(alignment: .leading, spacing: 4) {
                                    HStack {
                                        Text("\(idx + 1). \(artist.artist)")
                                            .font(.system(size: 13, weight: .semibold))
                                            .foregroundColor(.white)
                                            .lineLimit(1)
                                        Spacer()
                                        Text("\(artist.playCount) plays · \(Int(artist.listeningMinutes))m")
                                            .font(.system(size: 11).monospacedDigit())
                                            .foregroundColor(.gray)
                                    }
                                    GeometryReader { geo in
                                        ZStack(alignment: .leading) {
                                            Capsule().fill(Color.white.opacity(0.07))
                                            Capsule()
                                                .fill(idx == 0 ? accent : app.accentTheme.secondaryColor.opacity(0.78))
                                                .frame(width: geo.size.width * ratio)
                                        }
                                    }
                                    .frame(height: 6)
                                }
                            }
                        }
                    }

                    Divider().background(Color.white.opacity(0.08))
                    HStack {
                        Text("24-Hour Listening Clock")
                            .font(.system(size: 14, weight: .bold))
                            .foregroundColor(.white)
                        Spacer()
                        Text("0h – 23h")
                            .font(.system(size: 11))
                            .foregroundColor(.gray)
                    }

                    HStack(alignment: .bottom, spacing: 3) {
                        ForEach(0..<24, id: \.self) { hour in
                            let count = hour < app.recap.hourlyClock.count ? Int(app.recap.hourlyClock[hour]) : 0
                            let frac = max(0.08, Double(count) / Double(maxHour))
                            RoundedRectangle(cornerRadius: 3)
                                .fill(count > 0 ? accent : Color.white.opacity(0.08))
                                .frame(height: 54.0 * frac)
                        }
                    }
                    .frame(height: 56, alignment: .bottom)
                }
                .padding(18)
                .obsidianCard(cornerRadius: 24, highlight: accent, fill: cardFill)

                // Visual Theme & Accent Swatch Picker
                VStack(alignment: .leading, spacing: 12) {
                    Text("Accent Theme")
                        .font(.system(size: 16, weight: .bold))
                        .foregroundColor(.white)
                    HStack(spacing: 6) {
                        ForEach(AccentTheme.allCases) { theme in
                            let selected = app.accentTheme == theme
                            VStack(spacing: 6) {
                                Circle()
                                    .fill(theme.primaryColor)
                                    .frame(width: 34, height: 34)
                                    .overlay(
                                        Circle().stroke(Color.white, lineWidth: selected ? 3 : 0.6)
                                    )
                                Text(theme.shortLabel)
                                    .font(.system(size: 10, weight: selected ? .bold : .medium))
                                    .foregroundColor(selected ? accent : .gray)
                            }
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 8)
                            .background(selected ? Color.white.opacity(0.06) : Color.clear)
                            .cornerRadius(12)
                            .onTapGesture { app.setAccentTheme(theme) }
                        }
                    }
                }
                .padding(16)
                .obsidianCard(cornerRadius: 20, fill: cardFill)

                // Now Playing Appearance (clean parity with Flutter, no Moving Canvas)
                VStack(alignment: .leading, spacing: 12) {
                    Text("Now Playing")
                        .font(.system(size: 16, weight: .bold))
                        .foregroundColor(.white)

                    Toggle(isOn: Binding(
                        get: { app.showHomeGreeting },
                        set: { app.setShowHomeGreeting($0) }
                    )) {
                        VStack(alignment: .leading, spacing: 2) {
                            Text("Home greeting and subheader")
                                .font(.system(size: 15, weight: .semibold))
                                .foregroundColor(.white)
                            Text("Show the greeting on Local, Discovery and Flow")
                                .font(.system(size: 11))
                                .foregroundColor(.gray)
                        }
                    }
                    .tint(accent)

                    Divider().background(Color.white.opacity(0.08))

                    Toggle(isOn: Binding(
                        get: { app.artworkStyle == .fullscreenCover },
                        set: { app.setArtworkStyle($0 ? .fullscreenCover : .cover) }
                    )) {
                        VStack(alignment: .leading, spacing: 2) {
                            Text("Fullscreen Cover Mode")
                                .font(.system(size: 15, weight: .semibold))
                                .foregroundColor(.white)
                            Text("Edge-to-edge poster art with mirror blur behind controls")
                                .font(.system(size: 11))
                                .foregroundColor(.gray)
                        }
                    }
                    .tint(accent)

                    Divider().background(Color.white.opacity(0.08))

                    Toggle(isOn: Binding(
                        get: { app.motionCoversEnabled },
                        set: { app.setMotionCoversEnabled($0) }
                    )) {
                        VStack(alignment: .leading, spacing: 2) {
                            Text("Moving covers")
                                .font(.system(size: 15, weight: .semibold))
                                .foregroundColor(.white)
                            Text("Play animated covers or Spotify Canvas in the player when available")
                                .font(.system(size: 11))
                                .foregroundColor(.gray)
                        }
                    }
                    .tint(accent)

                    if app.motionCoversEnabled {
                        ScrollView(.horizontal, showsIndicators: false) {
                            HStack(spacing: 6) {
                                ForEach([("apple", "Apple Music"), ("spotify", "Spotify Canvas"), ("tidal", "Tidal"), ("community", "Community"), ("m8tec", "m8tec")], id: \.0) { item in
                                    let on = app.motionCoverSources.contains(item.0)
                                    Button {
                                        app.toggleMotionCoverSource(item.0)
                                    } label: {
                                        Text(item.1)
                                            .font(.system(size: 11, weight: .semibold))
                                            .foregroundColor(on ? .black : .white.opacity(0.8))
                                            .padding(.horizontal, 10)
                                            .padding(.vertical, 6)
                                            .background(on ? accent : Color.white.opacity(0.08))
                                            .clipShape(Capsule())
                                    }
                                    .buttonStyle(.plain)
                                }
                            }
                        }

                        Toggle(isOn: Binding(
                            get: { app.motionSpotifyFirst },
                            set: { app.setMotionSpotifyFirst($0) }
                        )) {
                            Text("Prioritize Spotify Canvas")
                                .font(.system(size: 13, weight: .medium))
                                .foregroundColor(.white.opacity(0.9))
                        }
                        .tint(accent)
                    }

                    Divider().background(Color.white.opacity(0.08))

                    let cdDisabled = app.artworkStyle == .fullscreenCover
                    Toggle(isOn: Binding(
                        get: { app.artworkStyle == .rotatingCD },
                        set: { app.setArtworkStyle($0 ? .rotatingCD : .cover) }
                    )) {
                        VStack(alignment: .leading, spacing: 2) {
                            Text("Rotating CD Artwork")
                                .font(.system(size: 15, weight: .semibold))
                                .foregroundColor(.white)
                            Text(cdDisabled ? "Turn off Fullscreen Cover Mode to use Rotating CD" : "Lokal Desktop-style spinning disc during playback")
                                .font(.system(size: 11))
                                .foregroundColor(.gray)
                        }
                    }
                    .tint(accent)
                    .disabled(cdDisabled)
                    .opacity(cdDisabled ? 0.38 : 1.0)
                }
                .padding(16)
                .obsidianCard(cornerRadius: 20, fill: cardFill)

                // Smart Shuffle Engine & Cooldown Reset
                VStack(alignment: .leading, spacing: 10) {
                    HStack(spacing: 8) {
                        Image(systemName: "shuffle")
                            .foregroundColor(accent)
                        Text("Smart Continuous Shuffle")
                            .font(.system(size: 16, weight: .bold))
                            .foregroundColor(.white)
                    }
                    Text("Adaptive exponential-race weighting scales cooldown to your library size (up to 60 songs) with O(N) artist de-clumping and instant skip cooldown.")
                        .font(.system(size: 12))
                        .foregroundColor(Color(red: 0.58, green: 0.60, blue: 0.68))
                    HStack {
                        Text(app.shuffleStatusMessage ?? (app.shuffleEnabled ? "Status: Active" : "Status: Ready"))
                            .font(.system(size: 12, weight: .semibold))
                            .foregroundColor(.cyan)
                        Spacer()
                        Button {
                            app.resetShuffleCooldown()
                        } label: {
                            Label("Reset Cooldown", systemImage: "arrow.counterclockwise")
                                .font(.system(size: 12, weight: .semibold))
                                .foregroundColor(.white)
                                .padding(.horizontal, 12)
                                .padding(.vertical, 7)
                                .background(Color.white.opacity(0.08))
                                .overlay(Capsule().stroke(Color.white.opacity(0.16), lineWidth: 1))
                                .clipShape(Capsule())
                        }
                        .buttonStyle(.plain)
                    }
                }
                .padding(16)
                .obsidianCard(cornerRadius: 20, fill: cardFill)

                // Playback Speed & Sleep Timer
                VStack(alignment: .leading, spacing: 12) {
                    Text(String(format: "Playback Speed (%.2fx)", app.playbackSpeed))
                        .font(.system(size: 16, weight: .bold))
                        .foregroundColor(.white)
                    HStack(spacing: 6) {
                        ForEach([Float(0.5), 0.75, 1.0, 1.25, 1.5, 2.0], id: \.self) { spd in
                            let selected = abs(app.playbackSpeed - spd) < 0.01
                            Button {
                                app.setPlaybackSpeed(spd)
                            } label: {
                                Text(String(format: "%.2g×", spd))
                                    .font(.system(size: 11, weight: .bold))
                                    .foregroundColor(selected ? Color(red: 0.04, green: 0.04, blue: 0.06) : .white)
                                    .frame(maxWidth: .infinity)
                                    .padding(.vertical, 8)
                                    .background(selected ? accent : app.accentTheme.elevatedColor)
                                    .cornerRadius(10)
                            }
                            .buttonStyle(.plain)
                        }
                    }

                    Divider().background(Color.white.opacity(0.08))

                    let timerText = app.sleepTimerRemainingSec.map { "\($0 / 60)m \($0 % 60)s remaining" } ?? "Off"
                    Text("Sleep Timer (\(timerText))")
                        .font(.system(size: 15, weight: .bold))
                        .foregroundColor(.white)
                    let sleepOpts: [(label: String, mins: Int?)] = [("Off", nil), ("15m", 15), ("30m", 30), ("60m", 60)]
                    HStack(spacing: 8) {
                        ForEach(sleepOpts, id: \.label) { opt in
                            let selected = (opt.mins == nil && app.sleepTimerRemainingSec == nil)
                            Button {
                                app.setSleepTimerMinutes(opt.mins)
                            } label: {
                                Text(opt.label)
                                    .font(.system(size: 12, weight: .bold))
                                    .foregroundColor(selected ? Color(red: 0.04, green: 0.04, blue: 0.06) : .white)
                                    .frame(maxWidth: .infinity)
                                    .padding(.vertical, 8)
                                    .background(selected ? accent : app.accentTheme.elevatedColor)
                                    .cornerRadius(10)
                            }
                            .buttonStyle(.plain)
                        }
                    }
                }
                .padding(16)
                .obsidianCard(cornerRadius: 20, fill: cardFill)

                // Opt-in Online Lyrics, Lokal Link Auto-Discovery & Honest Signal Path Policy
                VStack(alignment: .leading, spacing: 12) {
                    Button {
                        showSourcesSheet = true
                    } label: {
                        HStack {
                            VStack(alignment: .leading, spacing: 2) {
                                Text("Accounts, Sources & Servers")
                                    .font(.system(size: 15, weight: .semibold))
                                    .foregroundColor(.white)
                                Text("ListenBrainz, Last.fm, Spotify, YouTube Music, Kouzu, Subsonic/Jellyfin/WebDAV & Radio")
                                    .font(.system(size: 11))
                                    .foregroundColor(.gray)
                            }
                            Spacer()
                            Image(systemName: "chevron.right")
                                .font(.system(size: 13, weight: .semibold))
                                .foregroundColor(.gray)
                        }
                    }
                    .buttonStyle(.plain)

                    Divider().background(Color.white.opacity(0.08))

                    Toggle(isOn: Binding(get: { app.lyricsAutoFetch }, set: { app.setLyricsAutoFetch($0) })) {
                        VStack(alignment: .leading, spacing: 2) {
                            Text("Auto-Fetch Synced Lyrics")
                                .font(.system(size: 15, weight: .semibold))
                                .foregroundColor(.white)
                            Text("Opt-in lookup via BetterLyrics TTML / LyricsPlus / LRCLIB")
                                .font(.system(size: 11))
                                .foregroundColor(.gray)
                        }
                    }
                    .tint(accent)

                    Divider().background(Color.white.opacity(0.08))

                    Toggle(isOn: Binding(get: { app.linkAutoDiscovery }, set: { app.setLinkAutoDiscovery($0) })) {
                        VStack(alignment: .leading, spacing: 2) {
                            Text("Lokal Link LAN Auto-Discovery")
                                .font(.system(size: 15, weight: .semibold))
                                .foregroundColor(.white)
                            Text("Listen for Lokal Desktop UDP beacons on port 47832")
                                .font(.system(size: 11))
                                .foregroundColor(.gray)
                        }
                    }
                    .tint(accent)

                    Divider().background(Color.white.opacity(0.08))

                    Toggle(isOn: Binding(get: { app.invertTrackSwipe }, set: { app.setInvertTrackSwipe($0) })) {
                        VStack(alignment: .leading, spacing: 2) {
                            Text("Invert Track Swipe Actions")
                                .font(.system(size: 15, weight: .semibold))
                                .foregroundColor(.white)
                            Text("Default: swipe left to Add to Queue, right to Play Next")
                                .font(.system(size: 11))
                                .foregroundColor(.gray)
                        }
                    }
                    .tint(accent)

                    Divider().background(Color.white.opacity(0.08))

                    VStack(alignment: .leading, spacing: 8) {
                        Text("Ignore Short Audio")
                            .font(.system(size: 15, weight: .semibold))
                            .foregroundColor(.white)
                        Text("Hide and skip audio clips shorter than the selected length (ringtones, voice notes, sound effects). Default: 30s.")
                            .font(.system(size: 11))
                            .foregroundColor(.gray)
                        let durOpts: [(sec: Int, label: String)] = [(0, "Off"), (30, "< 30s"), (60, "< 60s")]
                        HStack(spacing: 8) {
                            ForEach(durOpts, id: \.sec) { opt in
                                let selected = app.minTrackDurationSec == opt.sec
                                Button {
                                    app.setMinTrackDurationSec(opt.sec)
                                } label: {
                                    Text(opt.label)
                                        .font(.system(size: 12, weight: .bold))
                                        .foregroundColor(selected ? Color(red: 0.04, green: 0.04, blue: 0.06) : .white)
                                        .frame(maxWidth: .infinity)
                                        .padding(.vertical, 8)
                                        .background(selected ? accent : app.accentTheme.elevatedColor)
                                        .cornerRadius(10)
                                }
                                .buttonStyle(.plain)
                            }
                        }
                    }

                    Divider().background(Color.white.opacity(0.08))

                    // 3 Dedicated Library Media Pre-Scanners (Lyrics · Canvases & Moving Covers · Music Videos)
                    VStack(alignment: .leading, spacing: 10) {
                        Text("Library Media Pre-Scan")
                            .font(.system(size: 15, weight: .semibold))
                            .foregroundColor(.white)
                        Text("Pre-fetch and cache metadata across your library so lyrics, Canvases, moving covers, and music videos load instantaneously.")
                            .font(.system(size: 11))
                            .foregroundColor(.gray)

                        batchScanRow(
                            symbol: "quote.bubble.fill",
                            title: "Scan Lyrics",
                            subtitle: "Cache synced & plain lyrics for all library songs",
                            scan: app.lyricsBatchScan,
                            accent: accent
                        ) { app.startOrCancelLyricsBatchScan() }

                        Divider().background(Color.white.opacity(0.06))

                        batchScanRow(
                            symbol: "sparkles",
                            title: "Scan Canvases & Moving Covers",
                            subtitle: "Pre-fetch Spotify Canvases & moving covers to offline cache",
                            scan: app.motionBatchScan,
                            accent: accent
                        ) { app.startOrCancelMotionBatchScan() }

                        Divider().background(Color.white.opacity(0.06))

                        batchScanRow(
                            symbol: "video.fill",
                            title: "Scan Music Videos",
                            subtitle: "Match official YouTube music videos for all library songs",
                            scan: app.videoBatchScan,
                            accent: accent
                        ) { app.startOrCancelVideoBatchScan() }
                    }

                    Divider().background(Color.white.opacity(0.08))

                    HStack {
                        VStack(alignment: .leading, spacing: 2) {
                            Text("Audio Output & USB DAC")
                                .font(.system(size: 15, weight: .semibold))
                                .foregroundColor(.white)
                            Text("Route to AirPlay, Bluetooth, or USB DAC (CoreAudio sample-rate matching)")
                                .font(.system(size: 11))
                                .foregroundColor(.gray)
                        }
                        Spacer()
                        AudioRoutePickerButton()
                            .frame(width: 44, height: 44)
                            .accessibilityLabel("Choose audio output device")
                    }

                    Divider().background(Color.white.opacity(0.08))

                    Text("Honest Signal Path Policy")
                        .font(.system(size: 14, weight: .bold))
                        .foregroundColor(.orange)
                    Text("Lokal Native iOS plays through AVFoundation & the iOS CoreAudio AVAudioSession mixer. OS-mixed or DSP/speed-processed output is always honestly labeled Non-Bit-Perfect. Exclusive hardware USB DAC transport is never mocked.")
                        .font(.system(size: 12))
                        .foregroundColor(.gray)
                }
                .padding(16)
                .obsidianCard(cornerRadius: 20, fill: cardFill)

                // About, Updates & Diagnostics
                VStack(alignment: .leading, spacing: 8) {
                    let appVersion = (Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String) ?? "10.0.0"
                    let appBuild = (Bundle.main.infoDictionary?["CFBundleVersion"] as? String) ?? "421"
                    Text("Lokal Native \(appVersion)")
                        .font(.system(size: 18, weight: .bold))
                        .foregroundColor(accent)
                    Text("Build \(appBuild) · Rust Core \(LokalCoreBridge.shared.version()) · SwiftUI + AVFoundation")
                        .font(.system(size: 12))
                        .foregroundColor(.gray)
                    Text("License: GPL-3.0 · Bundle ID: app.lokal.mobile")
                        .font(.system(size: 12))
                        .foregroundColor(.gray)

                    Divider().background(Color.white.opacity(0.08)).padding(.vertical, 4)

                    // App Updates (AltStore Classic / SideStore)
                    HStack(spacing: 6) {
                        Image(systemName: "arrow.down.circle.fill")
                            .font(.system(size: 13))
                            .foregroundColor(accent)
                        Text("Updates (AltStore / SideStore)")
                            .font(.system(size: 14, weight: .semibold))
                            .foregroundColor(.white)
                    }

                    if let status = updateStatusText {
                        Text(status)
                            .font(.system(size: 12, weight: updateAvailableVersion != nil ? .semibold : .regular))
                            .foregroundColor(updateAvailableVersion != nil ? accent : .gray)
                    }

                    Button {
                        checkForIosUpdate()
                    } label: {
                        Text(updateChecking ? "Checking for Updates…" : "Check for Updates")
                            .font(.system(size: 13, weight: .bold))
                            .foregroundColor(.black)
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 10)
                            .background(accent.opacity(updateChecking ? 0.55 : 1.0))
                            .clipShape(Capsule())
                    }
                    .disabled(updateChecking)
                    .buttonStyle(.plain)

                    HStack(spacing: 8) {
                        Button {
                            openIosStore(sideStore: false, addSource: false)
                        } label: {
                            Text("Open AltStore")
                                .font(.system(size: 13, weight: .semibold))
                                .foregroundColor(.white)
                                .frame(maxWidth: .infinity)
                                .padding(.vertical, 9)
                                .background(Color.white.opacity(0.08))
                                .overlay(Capsule().stroke(Color.white.opacity(0.16), lineWidth: 1))
                                .clipShape(Capsule())
                        }
                        .buttonStyle(.plain)

                        Button {
                            openIosStore(sideStore: true, addSource: false)
                        } label: {
                            Text("Open SideStore")
                                .font(.system(size: 13, weight: .semibold))
                                .foregroundColor(.white)
                                .frame(maxWidth: .infinity)
                                .padding(.vertical, 9)
                                .background(Color.white.opacity(0.08))
                                .overlay(Capsule().stroke(Color.white.opacity(0.16), lineWidth: 1))
                                .clipShape(Capsule())
                        }
                        .buttonStyle(.plain)
                    }

                    DisclosureGroup(isExpanded: $showStoreSetup) {
                        VStack(alignment: .leading, spacing: 8) {
                            Text("Add the Lokal source once in AltStore Classic or SideStore, then update from My Apps. Keep the same Apple account and do not uninstall to keep your library.")
                                .font(.system(size: 11))
                                .foregroundColor(.gray)
                                .padding(.top, 4)
                            HStack(spacing: 8) {
                                Button {
                                    openIosStore(sideStore: false, addSource: true)
                                } label: {
                                    Text("Add to AltStore")
                                        .font(.system(size: 12, weight: .semibold))
                                        .foregroundColor(.white)
                                        .frame(maxWidth: .infinity)
                                        .padding(.vertical, 8)
                                        .background(Color.white.opacity(0.07))
                                        .clipShape(Capsule())
                                }
                                .buttonStyle(.plain)

                                Button {
                                    openIosStore(sideStore: true, addSource: true)
                                } label: {
                                    Text("Add to SideStore")
                                        .font(.system(size: 12, weight: .semibold))
                                        .foregroundColor(.white)
                                        .frame(maxWidth: .infinity)
                                        .padding(.vertical, 8)
                                        .background(Color.white.opacity(0.07))
                                        .clipShape(Capsule())
                                }
                                .buttonStyle(.plain)
                            }
                            Button {
                                UIPasteboard.general.string = Self.altStoreSourceURL
                                updateStatusText = "Copied AltStore / SideStore source URL"
                            } label: {
                                Text("Copy Source URL")
                                    .font(.system(size: 12, weight: .medium))
                                    .foregroundColor(accent)
                                    .frame(maxWidth: .infinity)
                                    .padding(.vertical, 7)
                                    .background(Color.white.opacity(0.05))
                                    .overlay(Capsule().stroke(accent.opacity(0.35), lineWidth: 1))
                                    .clipShape(Capsule())
                            }
                            .buttonStyle(.plain)
                        }
                    } label: {
                        Text("Set up AltStore / SideStore source")
                            .font(.system(size: 12, weight: .semibold))
                            .foregroundColor(.white.opacity(0.85))
                    }
                    .tint(accent)

                    Divider().background(Color.white.opacity(0.08)).padding(.vertical, 4)

                    HStack(spacing: 6) {
                        Image(systemName: "ladybug.fill")
                            .font(.system(size: 13))
                            .foregroundColor(accent)
                        Text("Diagnostics & Crash Logs")
                            .font(.system(size: 14, weight: .semibold))
                            .foregroundColor(.white)
                    }

                    if hasCrashReport {
                        HStack(spacing: 6) {
                            Image(systemName: "exclamationmark.triangle.fill")
                                .font(.system(size: 12))
                                .foregroundColor(.orange)
                            Text("Previous crash report captured")
                                .font(.system(size: 12, weight: .medium))
                                .foregroundColor(.orange)
                        }
                        .padding(.horizontal, 10)
                        .padding(.vertical, 6)
                        .background(Color.orange.opacity(0.14))
                        .overlay(RoundedRectangle(cornerRadius: 8, style: .continuous).stroke(Color.orange.opacity(0.45), lineWidth: 1))
                        .cornerRadius(8)
                    }

                    VStack(spacing: 8) {
                        Button {
                            if let url = DiagnosticsLogger.shared.exportToTempFile(stateSummary: buildStateSummary()) {
                                exportedLogItem = ExportedLogFile(url: url)
                            } else {
                                logsStatusNote = "Failed to export logs"
                            }
                        } label: {
                            Text("Export Logs (.txt)")
                                .font(.system(size: 13, weight: .bold))
                                .foregroundColor(.black)
                                .frame(maxWidth: .infinity)
                                .padding(.vertical, 10)
                                .background(accent)
                                .clipShape(Capsule())
                        }
                        .buttonStyle(.plain)

                        HStack(spacing: 8) {
                            Button {
                                let report = DiagnosticsLogger.shared.buildExportReport(stateSummary: buildStateSummary())
                                UIPasteboard.general.string = String(report.suffix(120_000))
                                logsStatusNote = "Copied to clipboard"
                            } label: {
                                Text("Copy Logs")
                                    .font(.system(size: 13, weight: .semibold))
                                    .foregroundColor(.white)
                                    .frame(maxWidth: .infinity)
                                    .padding(.vertical, 9)
                                    .background(Color.white.opacity(0.08))
                                    .overlay(Capsule().stroke(Color.white.opacity(0.16), lineWidth: 1))
                                    .clipShape(Capsule())
                            }
                            .buttonStyle(.plain)

                            Button {
                                DiagnosticsLogger.shared.clearLogs()
                                hasCrashReport = false
                                logsStatusNote = "Logs cleared"
                            } label: {
                                Text("Clear")
                                    .font(.system(size: 13, weight: .medium))
                                    .foregroundColor(.gray)
                                    .frame(maxWidth: .infinity)
                                    .padding(.vertical, 9)
                                    .background(Color.white.opacity(0.05))
                                    .overlay(Capsule().stroke(Color.white.opacity(0.12), lineWidth: 1))
                                    .clipShape(Capsule())
                            }
                            .buttonStyle(.plain)
                        }
                    }

                    if let note = logsStatusNote {
                        Text(note)
                            .font(.system(size: 11))
                            .foregroundColor(accent)
                    }
                }
                .padding(16)
                .frame(maxWidth: .infinity, alignment: .leading)
                .obsidianCard(cornerRadius: 20, fill: cardFill)
            }
            .padding(.horizontal, 16)
            .padding(.top, 8)
            .padding(.bottom, 165)
            }
        }
        .background(app.accentTheme.backgroundColor.ignoresSafeArea())
        .sheet(isPresented: $showSourcesSheet) {
            SourcesAndAccountsView()
                .environmentObject(app)
                .preferredColorScheme(.dark)
        }
        .sheet(item: $exportedLogItem) { item in
            LogShareSheet(url: item.url)
        }
    }

    private static let altStoreSourceURL = "https://github.com/lokal-music/mobile/releases/download/mobile/altstore-source.json"

    private func openIosStore(sideStore: Bool, addSource: Bool) {
        let schemes = sideStore ? ["sidestore"] : ["altstore-classic", "altstore"]
        let encoded = Self.altStoreSourceURL.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed) ?? Self.altStoreSourceURL
        func tryNext(_ index: Int) {
            guard index < schemes.count else {
                let storeName = sideStore ? "SideStore" : "AltStore Classic"
                updateStatusText = "\(storeName) could not be opened. Install it first, then add the source URL."
                return
            }
            let raw = addSource ? "\(schemes[index])://source?url=\(encoded)" : "\(schemes[index])://"
            guard let url = URL(string: raw) else {
                tryNext(index + 1)
                return
            }
            UIApplication.shared.open(url, options: [:]) { success in
                if !success {
                    tryNext(index + 1)
                }
            }
        }
        tryNext(0)
    }

    private func checkForIosUpdate() {
        guard !updateChecking else { return }
        updateChecking = true
        updateStatusText = "Checking latest release…"
        updateAvailableVersion = nil
        let currentBuild = Int((Bundle.main.infoDictionary?["CFBundleVersion"] as? String) ?? "0") ?? 0
        let currentVer = (Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String) ?? "10.0.0"

        Task {
            do {
                guard let latestUrl = URL(string: "https://api.github.com/repos/lokal-music/mobile/releases/latest") else {
                    throw URLError(.badURL)
                }
                var req = URLRequest(url: latestUrl)
                req.setValue("application/vnd.github+json", forHTTPHeaderField: "Accept")
                req.setValue("Lokal-Native-iOS", forHTTPHeaderField: "User-Agent")
                req.timeoutInterval = 12
                let (data, resp) = try await URLSession.shared.data(for: req)
                guard let http = resp as? HTTPURLResponse, http.statusCode == 200,
                      let release = try JSONSerialization.jsonObject(with: data) as? [String: Any],
                      let assets = release["assets"] as? [[String: Any]] else {
                    throw URLError(.badServerResponse)
                }
                let manifestStr = assets.first(where: { ($0["name"] as? String) == "Lokal.ipa.json" })?["browser_download_url"] as? String
                guard let manifestStr, let manifestUrl = URL(string: manifestStr),
                      manifestUrl.scheme == "https", manifestUrl.host?.lowercased() == "github.com" else {
                    throw URLError(.fileDoesNotExist)
                }
                var mReq = URLRequest(url: manifestUrl)
                mReq.setValue("Lokal-Native-iOS", forHTTPHeaderField: "User-Agent")
                mReq.timeoutInterval = 12
                let (mData, mResp) = try await URLSession.shared.data(for: mReq)
                guard let mHttp = mResp as? HTTPURLResponse, mHttp.statusCode == 200,
                      let meta = try JSONSerialization.jsonObject(with: mData) as? [String: Any],
                      (meta["bundle_id"] as? String) == "app.lokal.mobile" else {
                    throw URLError(.cannotParseResponse)
                }
                let remoteBuild = Int("\(meta["build"] ?? "")") ?? 0
                let remoteVer = (meta["version"] as? String) ?? ""
                await MainActor.run {
                    updateChecking = false
                    if remoteBuild > currentBuild {
                        updateAvailableVersion = remoteVer
                        updateStatusText = "Update available: Native \(remoteVer) (build \(remoteBuild)) — open AltStore or SideStore to update."
                    } else {
                        updateStatusText = "Up to date (\(currentVer) · build \(currentBuild))"
                    }
                }
            } catch {
                await MainActor.run {
                    updateChecking = false
                    updateStatusText = "Could not check for updates right now."
                }
            }
        }
    }

    private func buildStateSummary() -> String {
        var lines: [String] = [
            "Playing: \(app.isPlaying) | Queue: \(app.queue.count) | Index: \(app.currentIndex)",
            "Output: \(app.activeOutputDeviceName)"
        ]
        if let t = app.currentTrack {
            lines.append("Track: \(t.title) — \(t.artist) | codec=\(t.codec) quality=\(t.qualityTier) remote=\(t.isRemoteStream)")
            lines.append("Artwork: \(DiagnosticsLogger.shared.redactUri(t.artworkUri))")
        } else {
            lines.append("Track: <none>")
        }
        if let err = app.playbackError, !err.isEmpty {
            lines.append("Last playbackError: \(err)")
        }
        return lines.joined(separator: "\n")
    }

    @ViewBuilder
    private func batchScanRow(
        symbol: String,
        title: String,
        subtitle: String,
        scan: MediaBatchScanState,
        accent: Color,
        action: @escaping () -> Void
    ) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            HStack(spacing: 10) {
                Image(systemName: symbol)
                    .font(.system(size: 15, weight: .semibold))
                    .foregroundColor(accent)
                    .frame(width: 22)
                VStack(alignment: .leading, spacing: 2) {
                    Text(title)
                        .font(.system(size: 14, weight: .semibold))
                        .foregroundColor(.white)
                    Text(scan.status ?? subtitle)
                        .font(.system(size: 11))
                        .foregroundColor(scan.running ? accent : .gray)
                        .lineLimit(2)
                }
                Spacer(minLength: 6)
                Button(action: action) {
                    Text(scan.running ? "Stop" : "Scan")
                        .font(.system(size: 12, weight: .bold))
                        .foregroundColor(scan.running ? .red : Color(red: 0.04, green: 0.04, blue: 0.06))
                        .padding(.horizontal, 14)
                        .padding(.vertical, 6)
                        .background(scan.running ? Color.red.opacity(0.18) : accent)
                        .overlay(Capsule().stroke(scan.running ? Color.red.opacity(0.55) : accent, lineWidth: 1))
                        .clipShape(Capsule())
                }
                .buttonStyle(.plain)
            }
            if scan.running && scan.total > 0 {
                ProgressView(value: Double(scan.done), total: Double(scan.total))
                    .tint(accent)
            }
        }
    }

    private func recapMetric(_ label: String, _ value: String) -> some View {
        VStack(spacing: 2) {
            Text(value)
                .font(.system(size: 18, weight: .bold).monospacedDigit())
                .foregroundColor(.white)
            Text(label)
                .font(.system(size: 11))
                .foregroundColor(.gray)
        }
    }
}
