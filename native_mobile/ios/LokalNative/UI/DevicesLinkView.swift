import SwiftUI

struct DevicesLinkView: View {
    @EnvironmentObject var app: AppState
    @State private var manualHost = ""
    @State private var manualExpanded = false
    @State private var desktopSearch = ""
    @State private var remoteSubTab = 0

    var body: some View {
        let accent = app.accentTheme.primaryColor
        let cardFill = app.accentTheme.cardColor
        let activeOutputTitle = (app.remoteState.connected && app.remoteState.playing && !app.isPlaying)
            ? app.remoteState.deviceName
            : "This iPhone"
        let activeOutputSub: String = {
            if app.remoteState.connected && app.remoteState.playing && !app.isPlaying {
                return "Controlling \(app.remoteState.deviceName) over LAN"
            } else if app.currentTrack?.isRemoteStream == true {
                return "Streaming Handoff from Desktop · Local Output"
            } else if app.isPlaying {
                return "Playing locally via AVFoundation · CoreAudio Mixer"
            }
            return "Ready for local playback or Desktop Handoff"
        }()

        ScrollView(showsIndicators: false) {
            VStack(alignment: .leading, spacing: 16) {
                // Header + Discover Button
                HStack {
                    VStack(alignment: .leading, spacing: 2) {
                        Text("Devices & Link")
                            .font(.system(size: 30, weight: .bold))
                            .foregroundColor(.white)
                        Text("Lokal Link v2 · Mornye Handoff")
                            .font(.system(size: 12))
                            .foregroundColor(Color(red: 0.58, green: 0.60, blue: 0.68))
                    }
                    Spacer()
                    Button {
                        app.toggleLinkDiscovery()
                    } label: {
                        Label(app.linkDiscoveryRunning ? "Scanning" : "Discover", systemImage: "dot.radiowaves.left.and.right")
                            .font(.system(size: 12, weight: .bold))
                            .foregroundColor(app.linkDiscoveryRunning ? .green : accent)
                            .padding(.horizontal, 13)
                            .padding(.vertical, 8)
                            .background((app.linkDiscoveryRunning ? Color.green : accent).opacity(0.16))
                            .overlay(Capsule().stroke((app.linkDiscoveryRunning ? Color.green : accent).opacity(0.45), lineWidth: 1))
                            .clipShape(Capsule())
                    }
                    .buttonStyle(.plain)
                }

                // Active Output Header Card
                HStack(spacing: 14) {
                    ZStack {
                        Circle()
                            .fill((app.remoteState.connected ? Color.green : accent).opacity(0.16))
                            .frame(width: 44, height: 44)
                        Image(systemName: activeOutputTitle == "This iPhone" ? "iphone" : "desktopcomputer")
                            .font(.system(size: 19, weight: .semibold))
                            .foregroundColor(app.remoteState.connected ? .green : accent)
                    }
                    VStack(alignment: .leading, spacing: 2) {
                        Text("ACTIVE OUTPUT")
                            .font(.system(size: 10, weight: .heavy))
                            .tracking(1.1)
                            .foregroundColor(accent)
                        Text("Playing on: \(activeOutputTitle)")
                            .font(.system(size: 17, weight: .bold))
                            .foregroundColor(.white)
                            .lineLimit(1)
                        Text(activeOutputSub)
                            .font(.system(size: 12))
                            .foregroundColor(Color(red: 0.58, green: 0.60, blue: 0.68))
                            .lineLimit(1)
                    }
                    Spacer()
                }
                .padding(16)
                .obsidianCard(cornerRadius: 22, highlight: app.remoteState.connected ? .green : accent, fill: cardFill)

                if let msg = app.linkStatusMessage {
                    Text(msg)
                        .font(.system(size: 12))
                        .foregroundColor(.cyan)
                }

                // Connected Desktop Remote Deck + 1-Tap Seamless Handoff Banner
                if app.remoteState.connected {
                    connectedDesktopCard(accent: accent, cardFill: cardFill)
                }

                // Discovered LAN Desktops (UDP 47832)
                HStack {
                    Text("Discovered on Wi-Fi")
                        .font(.system(size: 18, weight: .bold))
                        .foregroundColor(.white)
                    Spacer()
                    Text("UDP 47832")
                        .font(.system(size: 11, weight: .bold))
                        .foregroundColor(Color(red: 0.45, green: 0.47, blue: 0.56))
                }

                if app.discoveredDevices.isEmpty {
                    VStack(alignment: .leading, spacing: 6) {
                        Text(app.linkDiscoveryRunning ? "Listening for Lokal Desktop on Wi-Fi…" : "No Desktop beacons yet")
                            .font(.system(size: 15, weight: .semibold))
                            .foregroundColor(.white)
                        Text("Tap Discover to auto-find Lokal Desktop 1.1.0 on the same LAN, or expand Manual Connection below.")
                            .font(.system(size: 12))
                            .foregroundColor(Color(red: 0.58, green: 0.60, blue: 0.68))
                    }
                    .padding(16)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .obsidianCard(cornerRadius: 18, fill: cardFill)
                } else {
                    ForEach(app.discoveredDevices) { dev in
                        HStack(spacing: 12) {
                            ZStack {
                                RoundedRectangle(cornerRadius: 12, style: .continuous)
                                    .fill(accent.opacity(0.14))
                                    .frame(width: 44, height: 44)
                                Image(systemName: "desktopcomputer")
                                    .font(.system(size: 19))
                                    .foregroundColor(accent)
                            }
                            VStack(alignment: .leading, spacing: 2) {
                                Text(dev.name)
                                    .font(.system(size: 15, weight: .semibold))
                                    .foregroundColor(.white)
                                Text(deviceLiveSubtitle(dev))
                                    .font(.system(size: 12))
                                    .foregroundColor(dev.playing ? accent : Color(red: 0.58, green: 0.60, blue: 0.68))
                                    .lineLimit(1)
                            }
                            Spacer()
                            Text("Connect")
                                .font(.system(size: 11, weight: .bold))
                                .foregroundColor(Color(red: 0.04, green: 0.04, blue: 0.06))
                                .padding(.horizontal, 12)
                                .padding(.vertical, 6)
                                .background(accent)
                                .clipShape(Capsule())
                        }
                        .padding(14)
                        .obsidianCard(cornerRadius: 18, highlight: dev.playing ? accent : nil, fill: cardFill)
                        .onTapGesture { app.connectDesktop(hostOrUrl: dev.baseUrl) }
                    }
                }

                // Collapsible Manual IP + Optional 6-Digit PIN Card
                VStack(alignment: .leading, spacing: 10) {
                    Button {
                        withAnimation(.spring(response: 0.30, dampingFraction: 0.85)) {
                            manualExpanded.toggle()
                        }
                    } label: {
                        HStack {
                            VStack(alignment: .leading, spacing: 2) {
                                Text("Manual IP & PIN Connection")
                                    .font(.system(size: 15, weight: .bold))
                                    .foregroundColor(.white)
                                Text("Connect directly if UDP broadcast is blocked")
                                    .font(.system(size: 12))
                                    .foregroundColor(Color(red: 0.58, green: 0.60, blue: 0.68))
                            }
                            Spacer()
                            Image(systemName: manualExpanded ? "chevron.up" : "chevron.down")
                                .foregroundColor(.gray)
                        }
                    }
                    .buttonStyle(.plain)

                    if manualExpanded {
                        TextField("192.168.1.42 or 192.168.1.42:47831", text: $manualHost)
                            .textFieldStyle(.plain)
                            .foregroundColor(.white)
                            .padding(12)
                            .background(Color.white.opacity(0.06))
                            .cornerRadius(12)
                            .autocorrectionDisabled()
                            .textInputAutocapitalization(.never)

                        TextField("Optional 6-digit PIN", text: $app.remotePin)
                            .textFieldStyle(.plain)
                            .foregroundColor(.white)
                            .padding(12)
                            .background(Color.white.opacity(0.06))
                            .cornerRadius(12)
                            .keyboardType(.numberPad)

                        Button {
                            app.connectDesktop(hostOrUrl: manualHost, pin: app.remotePin)
                        } label: {
                            Text("Connect to Desktop")
                                .font(.system(size: 14, weight: .bold))
                                .foregroundColor(Color(red: 0.04, green: 0.04, blue: 0.06))
                                .frame(maxWidth: .infinity)
                                .padding(.vertical, 12)
                                .background(accent)
                                .clipShape(Capsule())
                        }
                        .buttonStyle(.plain)
                    }
                }
                .padding(16)
                .obsidianCard(cornerRadius: 20, fill: cardFill)
            }
            .padding(.horizontal, 16)
            .padding(.top, 12)
            .padding(.bottom, 165)
        }
        .background(app.accentTheme.backgroundColor.ignoresSafeArea())
    }

    @ViewBuilder
    private func connectedDesktopCard(accent: Color, cardFill: Color) -> some View {
        let rs = app.remoteState
        VStack(alignment: .leading, spacing: 14) {
            HStack {
                Circle().fill(Color.green).frame(width: 9, height: 9)
                VStack(alignment: .leading) {
                    Text(rs.deviceName)
                        .font(.system(size: 16, weight: .bold))
                        .foregroundColor(.white)
                    Text(rs.baseUrl)
                        .font(.system(size: 11))
                        .foregroundColor(.gray)
                }
                Spacer()
                Button("Disconnect") { app.disconnectDesktop() }
                    .font(.system(size: 12, weight: .bold))
                    .foregroundColor(.red)
            }

            // Glowing 1-Tap Seamless Handoff Banner
            VStack(alignment: .leading, spacing: 8) {
                Text("1-TAP SEAMLESS HANDOFF")
                    .font(.system(size: 10, weight: .heavy))
                    .tracking(1.0)
                    .foregroundColor(accent)
                HStack(spacing: 8) {
                    Button {
                        app.handoffPullToPhone()
                    } label: {
                        Label("Hand Off to Phone", systemImage: "iphone")
                            .font(.system(size: 12, weight: .bold))
                            .foregroundColor(Color(red: 0.04, green: 0.04, blue: 0.06))
                            .lineLimit(1)
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 10)
                            .background(accent)
                            .clipShape(Capsule())
                    }
                    .buttonStyle(.plain)
                    .disabled(app.isHandoffBusy)

                    Button {
                        app.handoffPushToDesktop()
                    } label: {
                        Label("Send to Desktop", systemImage: "desktopcomputer")
                            .font(.system(size: 12, weight: .semibold))
                            .foregroundColor(.white)
                            .lineLimit(1)
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 10)
                            .background(Color.white.opacity(0.08))
                            .overlay(Capsule().stroke(Color.cyan.opacity(0.45), lineWidth: 1))
                            .clipShape(Capsule())
                    }
                    .buttonStyle(.plain)
                    .disabled(app.isHandoffBusy || app.currentTrack == nil)
                }
            }
            .padding(12)
            .background(
                LinearGradient(
                    colors: [accent.opacity(0.16), app.accentTheme.secondaryColor.opacity(0.08)],
                    startPoint: .topLeading,
                    endPoint: .bottomTrailing
                )
            )
            .overlay(RoundedRectangle(cornerRadius: 16, style: .continuous).stroke(accent.opacity(0.35), lineWidth: 1))
            .cornerRadius(16)

            // Live Desktop Track
            HStack(spacing: 12) {
                TrackArtworkView(
                    urlString: rs.artworkUrl,
                    size: 56,
                    cornerRadius: 12,
                    accent: accent,
                    seed: "\(rs.artist):\(rs.album)"
                )
                VStack(alignment: .leading, spacing: 2) {
                    Text(rs.title.isEmpty ? "Idle on Desktop" : rs.title)
                        .font(.system(size: 15, weight: .bold))
                        .foregroundColor(.white)
                        .lineLimit(1)
                    Text(rs.artist.isEmpty ? rs.album : rs.artist)
                        .font(.system(size: 12))
                        .foregroundColor(.gray)
                        .lineLimit(1)
                }
                Spacer()
                Button { app.sendDesktopCommand("toggle_like") } label: {
                    Image(systemName: rs.liked ? "heart.fill" : "heart")
                        .foregroundColor(rs.liked ? accent : .gray)
                }
            }

            // 60fps Interpolated Desktop Scrubber
            TimelineView(.periodic(from: .now, by: 0.05)) { context in
                let elapsedMs = rs.playing ? Int64(max(0, context.date.timeIntervalSince(rs.syncedAt) * 1000.0 * Double(rs.speed))) : 0
                let displayPos = min(max(rs.durationMs, rs.positionMs), rs.positionMs + elapsedMs)
                let dur = max(1, rs.durationMs)
                let frac = min(1.0, max(0.0, Double(displayPos) / Double(dur)))

                VStack(spacing: 4) {
                    Slider(
                        value: Binding(
                            get: { frac },
                            set: { newVal in
                                app.sendDesktopCommand("seek", args: ["position_ms": Int64(newVal * Double(dur))])
                            }
                        ),
                        in: 0...1
                    )
                    .tint(accent)
                    HStack {
                        Text(formatTimeMs(displayPos))
                            .font(.system(size: 11, weight: .medium).monospacedDigit())
                            .foregroundColor(.gray)
                        Spacer()
                        Text(formatTimeMs(rs.durationMs))
                            .font(.system(size: 11, weight: .medium).monospacedDigit())
                            .foregroundColor(.gray)
                    }
                }
            }

            // Transport Controls
            HStack(spacing: 24) {
                Button { app.sendDesktopCommand("toggle_shuffle") } label: {
                    Image(systemName: "shuffle").foregroundColor(rs.shuffle ? accent : .gray)
                }
                Button { app.sendDesktopCommand("previous") } label: {
                    Image(systemName: "backward.fill").font(.system(size: 22)).foregroundColor(.white)
                }
                Button { app.sendDesktopCommand("toggle") } label: {
                    ZStack {
                        Circle().fill(accent).frame(width: 50, height: 50)
                        Image(systemName: rs.playing ? "pause.fill" : "play.fill")
                            .font(.system(size: 20, weight: .bold))
                            .foregroundColor(Color(red: 0.04, green: 0.04, blue: 0.06))
                    }
                }
                Button { app.sendDesktopCommand("next") } label: {
                    Image(systemName: "forward.fill").font(.system(size: 22)).foregroundColor(.white)
                }
                Button { app.sendDesktopCommand("cycle_repeat") } label: {
                    Image(systemName: "repeat").foregroundColor(rs.repeatMode != "off" ? accent : .gray)
                }
            }
            .frame(maxWidth: .infinity)

            // Desktop Volume Slider
            HStack {
                Image(systemName: "speaker.wave.2.fill").foregroundColor(.gray)
                Slider(
                    value: Binding(
                        get: { Double(rs.volume) },
                        set: { v in app.sendDesktopCommand("volume", args: ["volume": v]) }
                    ),
                    in: 0...1
                )
                .tint(accent)
                Text("\(Int(rs.volume * 100))%")
                    .font(.system(size: 11, weight: .medium).monospacedDigit())
                    .foregroundColor(.gray)
            }

            // Segmented Sub-Tab (Deck · Queue · Library)
            let subLabels = ["Deck", "Queue (\(app.remoteQueue.count))", "Library"]
            HStack(spacing: 4) {
                ForEach(0..<subLabels.count, id: \.self) { idx in
                    let sel = remoteSubTab == idx
                    Button {
                        remoteSubTab = idx
                    } label: {
                        Text(subLabels[idx])
                            .font(.system(size: 11, weight: .bold))
                            .foregroundColor(sel ? Color(red: 0.04, green: 0.04, blue: 0.06) : .gray)
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 7)
                            .background(Capsule().fill(sel ? accent : Color.clear))
                    }
                    .buttonStyle(.plain)
                }
            }
            .padding(3)
            .background(app.accentTheme.elevatedColor)
            .clipShape(Capsule())

            if remoteSubTab == 1 {
                if !app.remoteQueue.isEmpty {
                    HStack {
                        Text("Desktop Queue")
                            .font(.system(size: 13, weight: .bold))
                            .foregroundColor(.white)
                        Spacer()
                        Button("Clear Queue") {
                            app.sendDesktopCommand("queue_clear")
                        }
                        .font(.system(size: 11, weight: .semibold))
                        .foregroundColor(.red)
                    }
                }
                ForEach(Array(app.remoteQueue.enumerated()), id: \.offset) { idx, item in
                    HStack {
                        VStack(alignment: .leading, spacing: 2) {
                            Text(item.title)
                                .foregroundColor(item.isCurrent ? accent : .white)
                                .font(.system(size: 13, weight: .semibold))
                                .lineLimit(1)
                            Text(item.artist)
                                .foregroundColor(.gray)
                                .font(.system(size: 11))
                                .lineLimit(1)
                        }
                        Spacer()
                        Button { app.sendDesktopCommand("queue_remove", args: ["index": idx]) } label: {
                            Image(systemName: "xmark").foregroundColor(.gray)
                        }
                    }
                    .padding(10)
                    .background(Color.white.opacity(0.04))
                    .cornerRadius(11)
                    .onTapGesture { app.sendDesktopCommand("queue_jump", args: ["index": idx]) }
                }
            } else if remoteSubTab == 2 {
                TextField("Search Desktop library…", text: $desktopSearch)
                    .textFieldStyle(.plain)
                    .foregroundColor(.white)
                    .padding(10)
                    .background(Color.white.opacity(0.06))
                    .cornerRadius(12)
                    .onChange(of: desktopSearch) { q in app.searchDesktopLibrary(q) }

                ForEach(app.remoteLibraryResults) { item in
                    HStack {
                        VStack(alignment: .leading, spacing: 2) {
                            Text(item.title)
                                .foregroundColor(.white)
                                .font(.system(size: 13, weight: .semibold))
                                .lineLimit(1)
                            Text("\(item.artist) · \(item.album)")
                                .foregroundColor(.gray)
                                .font(.system(size: 11))
                                .lineLimit(1)
                        }
                        Spacer()
                        Image(systemName: "play.fill").foregroundColor(accent)
                    }
                    .padding(10)
                    .background(Color.white.opacity(0.04))
                    .cornerRadius(11)
                    .onTapGesture { app.sendDesktopCommand("play_track_id", args: ["track_id": item.id]) }
                }
            }
        }
        .padding(16)
        .obsidianCard(cornerRadius: 24, highlight: accent, fill: cardFill)
    }

    private func deviceLiveSubtitle(_ dev: DiscoveredDevice) -> String {
        let base: String
        if let title = dev.title, !title.isEmpty {
            let prefix = dev.playing ? "▶ " : ""
            let art = dev.artist.map { " · \($0)" } ?? ""
            base = "\(prefix)\(title)\(art)"
        } else {
            base = "\(dev.host):\(dev.port) · Ready"
        }
        return base + (dev.pinRequired ? " · PIN" : "")
    }
}
