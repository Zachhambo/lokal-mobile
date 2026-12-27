import AVKit
import AVFoundation
import SwiftUI
import UIKit
import WebKit

/// 1:1 Flutter `KonnektedMiniPlayer` inside `KonnektedDock`:
/// `58pt` full capsule, circular `40pt` art, `13pt` bold title, `11pt` artist-only subtitle,
/// Play/Pause · Next · Queue, `2pt` progress bar inset `24pt`, swipe-to-skip & drag-up-to-open.
struct MiniPlayerBar: View {
    @EnvironmentObject var app: AppState
    var collapseProgress: CGFloat = 0
    var onOpenTap: () -> Void = {}
    var onOpenQueue: () -> Void = {}
    var onOpenDrag: (CGFloat) -> Void = { _ in }
    var onOpenDragEnd: (CGFloat) -> Void = { _ in }

    @State private var horizontalDrag: CGFloat = 0

    var body: some View {
        if let track = app.currentTrack {
            let accent = app.accentTheme.primaryColor
            let ambient = ambientColorForSeed("\(track.artist):\(track.album)", fallback: accent)

            ZStack(alignment: .bottom) {
                // Horizontal legibility scrim
                LinearGradient(
                    stops: [
                        .init(color: .clear, location: 0.00),
                        .init(color: Color.black.opacity(0.31), location: 0.17),
                        .init(color: Color.black.opacity(0.38), location: 0.55),
                        .init(color: Color.black.opacity(0.23), location: 1.00)
                    ],
                    startPoint: .leading,
                    endPoint: .trailing
                )

                let t = max(0, min(1, collapseProgress))
                let artSize = 40 - 9 * t
                let nextReveal = max(0, min(1, 1 - (t / 0.56)))
                let queueReveal = max(0, min(1, 1 - ((t - 0.18) / 0.70)))
                HStack(spacing: 10 - 2 * t) {
                    TrackArtworkView(
                        urlString: track.artworkUri,
                        size: artSize,
                        cornerRadius: artSize / 2,
                        accent: accent,
                        seed: "\(track.artist):\(track.album)"
                    )
                    VStack(alignment: .leading, spacing: 2) {
                        Text(track.title)
                            .font(.system(size: 13, weight: .bold))
                            .foregroundColor(.white)
                            .lineLimit(1)
                            .shadow(color: .black.opacity(0.80), radius: 5)
                        HStack(spacing: 6) {
                            Text(track.artist)
                                .font(.system(size: 11, weight: .regular))
                                .foregroundColor(Color.white.opacity(0.78))
                                .lineLimit(1)
                                .shadow(color: .black.opacity(0.80), radius: 4)
                            if app.remoteState.connected {
                                HStack(spacing: 4) {
                                    Image(systemName: "desktopcomputer")
                                        .font(.system(size: 9))
                                    Text(app.remoteState.deviceName)
                                        .font(.system(size: 10, weight: .semibold))
                                        .lineLimit(1)
                                }
                                .foregroundColor(accent)
                                .padding(.horizontal, 7)
                                .padding(.vertical, 2)
                                .background(accent.opacity(0.15))
                                .clipShape(Capsule())
                            }
                        }
                    }
                    Spacer(minLength: 4)
                    Button {
                        UIImpactFeedbackGenerator(style: .light).impactOccurred()
                        app.togglePlayPause()
                    } label: {
                        Image(systemName: app.isPlaying ? "pause.fill" : "play.fill")
                            .font(.system(size: 21 - 4 * t, weight: .bold))
                            .foregroundColor(.white)
                            .frame(width: 34 - 4 * t, height: 34 - 4 * t)
                    }
                    .buttonStyle(.plain)

                    if nextReveal > 0.02 {
                        Button {
                            UIImpactFeedbackGenerator(style: .light).impactOccurred()
                            app.nextTrack()
                        } label: {
                            Image(systemName: "forward.end.fill")
                                .font(.system(size: 17, weight: .semibold))
                                .foregroundColor(.white)
                                .frame(width: 32 * nextReveal, height: 34)
                                .opacity(Double(nextReveal))
                        }
                        .buttonStyle(.plain)
                        .allowsHitTesting(nextReveal >= 0.85)
                    }

                    if queueReveal > 0.02 {
                        Button {
                            UIImpactFeedbackGenerator(style: .light).impactOccurred()
                            onOpenQueue()
                        } label: {
                            Image(systemName: "list.bullet")
                                .font(.system(size: 17, weight: .semibold))
                                .foregroundColor(.white)
                                .frame(width: 32 * queueReveal, height: 34)
                                .opacity(Double(queueReveal))
                        }
                        .buttonStyle(.plain)
                        .allowsHitTesting(queueReveal >= 0.85)
                    }
                }
                .padding(.leading, 12 - 3 * t)
                .padding(.trailing, 4 - 2 * t)
                .padding(.vertical, 4 * (1 - t))

                MiniPlayerProgressBar(accent: accent)
                    .frame(height: 2)
                    .padding(.horizontal, 24)
            }
            .frame(height: 58)
            .offset(x: horizontalDrag * 0.45)
            .clipShape(Capsule())
            .liquidGlass(cornerRadius: 29, highlight: app.isPlaying ? ambient : nil)
            .contentShape(Capsule())
            .onTapGesture(perform: onOpenTap)
            .gesture(
                DragGesture(minimumDistance: 12)
                    .onChanged { value in
                        if abs(value.translation.width) > abs(value.translation.height) {
                            horizontalDrag = value.translation.width
                        } else if value.translation.height < 0 {
                            onOpenDrag(-value.translation.height)
                        }
                    }
                    .onEnded { value in
                        if abs(horizontalDrag) > 64 {
                            UISelectionFeedbackGenerator().selectionChanged()
                            if horizontalDrag < 0 { app.nextTrack() } else { app.previousTrack() }
                        } else if value.translation.height < 0 {
                            let estVelUp = -(value.predictedEndTranslation.height - value.translation.height) * 4.0
                            onOpenDragEnd(estVelUp)
                        }
                        withAnimation(.spring(response: 0.28, dampingFraction: 0.8)) {
                            horizontalDrag = 0
                        }
                    }
            )
        }
    }
}

private enum NowPlayingSubSheet: Identifiable {
    case more
    case eq
    case signalPath
    case speed
    case sleepTimer
    case output

    var id: String {
        switch self {
        case .more: return "more"
        case .eq: return "eq"
        case .signalPath: return "signal"
        case .speed: return "speed"
        case .sleepTimer: return "sleep"
        case .output: return "output"
        }
    }
}

private enum PlayerOverlayPanel: Equatable {
    case none, lyrics, queue, share
}

private struct MusicVideoWebView: UIViewRepresentable {
    let videoId: String
    var liveSnapshot: Binding<UIImage?>? = nil

    final class Coordinator {
        var timer: Timer?
        weak var webView: WKWebView?
        var snapshotBinding: Binding<UIImage?>?
        var activeVideoId: String?

        func startSamplingIfNeeded() {
            guard snapshotBinding != nil, timer == nil else { return }
            timer = Timer.scheduledTimer(withTimeInterval: 0.22, repeats: true) { [weak self] _ in
                guard let self, let web = self.webView, let binding = self.snapshotBinding else { return }
                guard web.window != nil, web.bounds.width > 10, web.bounds.height > 10 else { return }
                let cfg = WKSnapshotConfiguration()
                cfg.rect = web.bounds
                cfg.snapshotWidth = NSNumber(value: 48)
                web.takeSnapshot(with: cfg) { image, _ in
                    guard let image else { return }
                    DispatchQueue.main.async {
                        binding.wrappedValue = image
                    }
                }
            }
        }

        func stopSampling() {
            timer?.invalidate()
            timer = nil
        }

        deinit {
            stopSampling()
        }
    }

    func makeCoordinator() -> Coordinator { Coordinator() }

    func makeUIView(context: Context) -> WKWebView {
        let cfg = WKWebViewConfiguration()
        cfg.allowsInlineMediaPlayback = true
        cfg.mediaTypesRequiringUserActionForPlayback = []
        let web = WKWebView(frame: .zero, configuration: cfg)
        web.isOpaque = false
        web.backgroundColor = .black
        web.scrollView.isScrollEnabled = false
        context.coordinator.webView = web
        context.coordinator.snapshotBinding = liveSnapshot
        context.coordinator.startSamplingIfNeeded()
        return web
    }

    func updateUIView(_ uiView: WKWebView, context: Context) {
        context.coordinator.webView = uiView
        context.coordinator.snapshotBinding = liveSnapshot
        context.coordinator.startSamplingIfNeeded()
        if context.coordinator.activeVideoId == videoId { return }
        context.coordinator.activeVideoId = videoId
        uiView.accessibilityIdentifier = videoId
        let html = """
        <!DOCTYPE html><html><head>
        <meta name="viewport" content="width=device-width,initial-scale=1,maximum-scale=1,user-scalable=no">
        <style>html,body{margin:0;padding:0;width:100%;height:100%;background:#000;overflow:hidden;}iframe{width:100%;height:100%;border:0;}</style>
        </head><body>
        <iframe src="https://www.youtube.com/embed/\(videoId)?autoplay=1&playsinline=1&rel=0&modestbranding=1&enablejsapi=1"
          allow="autoplay; encrypted-media; picture-in-picture; fullscreen" allowfullscreen></iframe>
        </body></html>
        """
        uiView.loadHTMLString(html, baseURL: URL(string: "https://app.lokal.mobile.native/"))
    }

    static func dismantleUIView(_ uiView: WKWebView, coordinator: Coordinator) {
        coordinator.stopSampling()
        DispatchQueue.main.async {
            coordinator.snapshotBinding?.wrappedValue = nil
        }
    }
}

/// Shared single-decoder AVQueuePlayer host so a moving cover drives BOTH the main artwork
/// and its dynamic blurred mirrored reflection / ambient backdrop with zero double decoding.
final class SharedMotionPlayerHost: ObservableObject {
    @Published private(set) var player: AVQueuePlayer?
    private var looper: AVPlayerLooper?
    private var loadedUrl: String?

    func sync(urlString: String?, isPlaying: Bool) {
        guard let urlString, !urlString.isEmpty else {
            teardown()
            return
        }
        if loadedUrl != urlString {
            teardown()
            loadedUrl = urlString
            let resolvedUrl: URL? = {
                if urlString.hasPrefix("file://") {
                    let rawPath = String(urlString.dropFirst("file://".count))
                    let decoded = rawPath.removingPercentEncoding ?? rawPath
                    return URL(fileURLWithPath: decoded)
                }
                if urlString.hasPrefix("/") {
                    return URL(fileURLWithPath: urlString)
                }
                return URL(string: urlString)
            }()
            if let url = resolvedUrl {
                let item = AVPlayerItem(url: url)
                let qp = AVQueuePlayer(playerItem: item)
                qp.isMuted = true
                qp.actionAtItemEnd = .none
                looper = AVPlayerLooper(player: qp, templateItem: item)
                player = qp
            }
        }
        if isPlaying {
            player?.play()
        } else {
            player?.pause()
        }
    }

    func teardown() {
        looper?.disableLooping()
        looper = nil
        player?.pause()
        player = nil
        loadedUrl = nil
    }

    deinit {
        teardown()
    }
}

struct SharedAVPlayerLayerView: UIViewRepresentable {
    let player: AVPlayer
    var videoGravity: AVLayerVideoGravity = .resizeAspectFill

    final class LayerHostView: UIView {
        override class var layerClass: AnyClass { AVPlayerLayer.self }
        var playerLayer: AVPlayerLayer { layer as! AVPlayerLayer }
    }

    func makeUIView(context: Context) -> LayerHostView {
        let view = LayerHostView()
        view.backgroundColor = .clear
        view.clipsToBounds = true
        view.playerLayer.videoGravity = videoGravity
        view.playerLayer.player = player
        return view
    }

    func updateUIView(_ uiView: LayerHostView, context: Context) {
        if uiView.playerLayer.player !== player {
            uiView.playerLayer.player = player
        }
        if uiView.playerLayer.videoGravity != videoGravity {
            uiView.playerLayer.videoGravity = videoGravity
        }
    }
}

private struct AirPlayRoutePickerView: UIViewRepresentable {
    func makeUIView(context: Context) -> AVRoutePickerView {
        let picker = AVRoutePickerView()
        picker.tintColor = .white
        picker.activeTintColor = UIColor.systemGreen
        picker.prioritizesVideoDevices = false
        return picker
    }
    func updateUIView(_ uiView: AVRoutePickerView, context: Context) {}
}

struct MotionCoverAVPlayerView: UIViewRepresentable {
    let urlString: String
    let isPlaying: Bool

    final class PlayerHostView: UIView {
        override class var layerClass: AnyClass { AVPlayerLayer.self }
        var playerLayer: AVPlayerLayer { layer as! AVPlayerLayer }
        var queuePlayer: AVQueuePlayer?
        var looper: AVPlayerLooper?
        var loadedUrl: String?
    }

    func makeUIView(context: Context) -> PlayerHostView {
        let view = PlayerHostView()
        view.backgroundColor = .clear
        view.clipsToBounds = true
        view.playerLayer.videoGravity = .resizeAspectFill
        return view
    }

    func updateUIView(_ uiView: PlayerHostView, context: Context) {
        if uiView.loadedUrl != urlString {
            uiView.looper?.disableLooping()
            uiView.looper = nil
            uiView.queuePlayer?.pause()
            uiView.loadedUrl = urlString
            let resolvedUrl: URL? = {
                if urlString.hasPrefix("file://") {
                    let rawPath = String(urlString.dropFirst("file://".count))
                    let decoded = rawPath.removingPercentEncoding ?? rawPath
                    return URL(fileURLWithPath: decoded)
                }
                if urlString.hasPrefix("/") {
                    return URL(fileURLWithPath: urlString)
                }
                return URL(string: urlString)
            }()
            if let url = resolvedUrl {
                let item = AVPlayerItem(url: url)
                let qp = AVQueuePlayer(playerItem: item)
                qp.isMuted = true
                qp.actionAtItemEnd = .none
                uiView.looper = AVPlayerLooper(player: qp, templateItem: item)
                uiView.queuePlayer = qp
                uiView.playerLayer.player = qp
            }
        }
        if isPlaying {
            uiView.queuePlayer?.play()
        } else {
            uiView.queuePlayer?.pause()
        }
    }

    static func dismantleUIView(_ uiView: PlayerHostView, coordinator: ()) {
        uiView.looper?.disableLooping()
        uiView.looper = nil
        uiView.queuePlayer?.pause()
        uiView.queuePlayer = nil
        uiView.playerLayer.player = nil
    }
}

struct NowPlayingSheet: View {
    @EnvironmentObject var app: AppState
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var initialPanel: String? = nil
    var isSheetSettled: Bool = true
    var onConsumeInitialPanel: () -> Void = {}
    var onCollapse: () -> Void = {}
    var onDragDismissStart: () -> Void = {}
    var onDragDismissDelta: (CGFloat) -> Void = { _ in }
    var onDragDismissEnd: (CGFloat) -> Void = { _ in }
    var onOpenDevices: () -> Void = {}
    var onNavigateToAlbum: (String, String, Int, String?) -> Void = { _, _, _, _ in }
    var onNavigateToArtist: (String) -> Void = { _ in }

    @State private var overlayPanel: PlayerOverlayPanel = .none
    @State private var spaceModeOpen = false
    @State private var spaceControlsVisible = true
    @State private var videoStageOpen = false
    @State private var videoFullscreenPresented = false
    @State private var liveVideoSnapshot: UIImage? = nil
    @StateObject private var motionHost = SharedMotionPlayerHost()
    @State private var wasPlayingBeforeVideo = false
    @State private var pagerIndex: Int = 0
    @State private var syncingPagerFromApp = false
    @State private var showLyricsSourceSheet = false
    @State private var showLyricsSearchSheet = false
    @State private var manualLinkExpanded = false
    @State private var manualHostDraft = ""
    @State private var manualPinDraft = ""
    @State private var autoFollowLyrics = true
    @State private var lyricsResumeToken: UUID = UUID()
    @State private var activeSubSheet: NowPlayingSubSheet? = nil
    @State private var lastNonZeroVol: Float = 0.85
    @State private var artworkDragX: CGFloat = 0
    @State private var showLikeBurst = false
    @State private var cdAngle: Double = 0
    @State private var clearViewHidden = false
    @State private var isPullingDown = false
    @State private var motionEverSettled = false
    @State private var motionSettleWork: DispatchWorkItem? = nil

    private var activeDeviceLabel: String {
        if let cast = app.activeCastDevice { return cast.name }
        if app.remoteState.connected || app.currentTrack?.isRemoteStream == true {
            return app.remoteState.deviceName.isEmpty ? "Remote Desktop" : app.remoteState.deviceName
        }
        return app.activeOutputDeviceName
    }

    private var activeDeviceIcon: String {
        if let cast = app.activeCastDevice { return cast.isSonos ? "hifispeaker.fill" : "airplayaudio" }
        if app.remoteState.connected || app.currentTrack?.isRemoteStream == true {
            return "airplayaudio"
        }
        return app.activeOutputIconName
    }

    /// Opaque until 58% of the banner, then dissolves to clear along a smootherStep curve (BitChord's artworkBottomFade).
    private static func coverFadeStops() -> [Gradient.Stop] {
        var stops: [Gradient.Stop] = [Gradient.Stop(color: Color.black, location: 0.0)]
        for i in 0...16 {
            let t: Double = Double(i) / 16.0
            let smoother: Double = t * t * t * (t * (t * 6.0 - 15.0) + 10.0)
            stops.append(Gradient.Stop(color: Color.black.opacity(1.0 - smoother), location: 0.58 + 0.42 * t))
        }
        return stops
    }

    private func scheduleMotionSettleUpdate(settled: Bool) {
        motionSettleWork?.cancel()
        motionSettleWork = nil
        if settled {
            if motionEverSettled { return }
            let work = DispatchWorkItem {
                motionEverSettled = true
            }
            motionSettleWork = work
            DispatchQueue.main.asyncAfter(deadline: .now() + 0.08, execute: work)
        }
    }

    @ViewBuilder
    private func fullCoverImage(urlString: String, width: CGFloat, height: CGFloat, maxDim: CGFloat? = nil) -> some View {
        CachedFullCoverImageView(urlString: urlString, width: width, height: height, maxDim: maxDim)
    }

    var body: some View {
        let accent = app.accentTheme.primaryColor
        let track = app.currentTrack
        let ambient = ambientColorForSeed(track.map { "\($0.artist):\($0.album)" }, fallback: accent)
        let isFullscreenCover = app.artworkStyle == .fullscreenCover && !videoStageOpen && !spaceModeOpen
        let motionPlaybackActive = isSheetSettled && app.isPlaying && overlayPanel == .none && activeSubSheet == nil && !reduceMotion
        let motionAllowedForTrack = track.map { !app.isMotionDisabled(for: $0) } ?? false
        let activeMotionUrl: String? = (
            (isSheetSettled || motionEverSettled) &&
            !videoStageOpen &&
            !spaceModeOpen &&
            app.motionCoversEnabled &&
            motionAllowedForTrack &&
            !reduceMotion
        ) ? (isFullscreenCover ? (app.activeMotionCover?.verticalUrl ?? app.activeMotionCover?.url) : app.activeMotionCover?.url) : nil

        ZStack(alignment: .top) {
            // Skip occluded blurred backdrop when fullscreen cover provides its own base glow + reflection blur.
            if !isFullscreenCover {
                FullBleedBlurredBackdropView(
                    urlString: track?.artworkUri,
                    ambient: ambient,
                    background: app.accentTheme.backgroundColor,
                    isPlaying: isSheetSettled && app.isPlaying && !reduceMotion
                )
                // Dynamic blurred backdrop reacting to live video or moving cover frames!
                if videoStageOpen, let snap = liveVideoSnapshot {
                    Image(uiImage: snap)
                        .resizable()
                        .scaledToFill()
                        .scaleEffect(1.4)
                        .blur(radius: 44)
                        .saturation(1.22)
                        .opacity(0.72)
                        .ignoresSafeArea()
                } else if let mp = motionHost.player, activeMotionUrl != nil {
                    SharedAVPlayerLayerView(player: mp)
                        .scaleEffect(1.4)
                        .blur(radius: 44)
                        .saturation(1.18)
                        .opacity(0.62)
                        .ignoresSafeArea()
                }
            } else {
                app.accentTheme.backgroundColor.ignoresSafeArea()
            }

            // Fullscreen Cover Mode (1:1 Flutter FullBleedArtworkFrame + vertically mirrored reflection blur):
            // Kept mounted while submenus (Queue/Lyrics/EQ/Sleep) open so AVPlayer pauses cleanly instead of
            // tearing down mid-animation (zero jank!).
            if isFullscreenCover, let track = track {
                GeometryReader { geo in
                    let topInset = max(geo.safeAreaInsets.top, 44)
                    let bannerH = min(geo.size.height, geo.size.width + topInset + 56)
                    let reflectionTop = max(0, bannerH - 92)
                    let reflectionH = max(180, geo.size.height - reflectionTop)
                    let fadeStops = Self.coverFadeStops()
                    ZStack(alignment: .top) {
                        if let urlStr = track.artworkUri {
                            // Ambient base glow (downsampled 160px texture for 120Hz compositing)
                            fullCoverImage(urlString: urlStr, width: geo.size.width, height: geo.size.height, maxDim: 160)
                                .scaleEffect(1.42)
                                .blur(radius: 48)
                                .saturation(1.12)
                                .opacity(0.65)
                                .frame(width: geo.size.width, height: geo.size.height)
                                .clipped()
                                .id("fc-blur-" + urlStr)
                                .transition(.opacity)

                            // Vertically mirrored reflection blur projecting down behind lower controls (follows live moving cover!)
                            ZStack {
                                if let mp = motionHost.player, activeMotionUrl != nil {
                                    SharedAVPlayerLayerView(player: mp)
                                        .scaleEffect(x: 1.12, y: -1.16)
                                        .blur(radius: 34)
                                        .saturation(1.18)
                                } else {
                                    fullCoverImage(urlString: urlStr, width: geo.size.width, height: reflectionH, maxDim: 256)
                                        .scaleEffect(x: 1.12, y: -1.16)
                                        .blur(radius: 34)
                                        .saturation(1.18)
                                }
                                LinearGradient(
                                    stops: [
                                        .init(color: Color.white.opacity(0.06), location: 0.0),
                                        .init(color: Color.white.opacity(0.02), location: 0.45),
                                        .init(color: .clear, location: 1.0)
                                    ],
                                    startPoint: .top,
                                    endPoint: .bottom
                                )
                            }
                            .frame(width: geo.size.width, height: reflectionH)
                            .clipped()
                            .mask(
                                LinearGradient(
                                    stops: [
                                        .init(color: .clear, location: 0.00),
                                        .init(color: .black, location: 0.16),
                                        .init(color: .black.opacity(0.92), location: 0.82),
                                        .init(color: .black.opacity(0.72), location: 1.00)
                                    ],
                                    startPoint: .top,
                                    endPoint: .bottom
                                )
                            )
                            .drawingGroup()
                            .offset(y: reflectionTop)
                            .id("fc-reflect-" + urlStr)
                            .transition(.opacity)

                            // Top full-bleed cover banner with smootherStep dissolve into mirrored reflection
                            fullCoverImage(urlString: urlStr, width: geo.size.width, height: bannerH)
                                .frame(width: geo.size.width, height: bannerH)
                                .clipped()
                                .mask(
                                    LinearGradient(stops: fadeStops, startPoint: .top, endPoint: .bottom)
                                )
                                .id("fc-art-" + urlStr)
                                .transition(.opacity)
                        }
                        if let mp = motionHost.player, let motion = app.activeMotionCover, activeMotionUrl != nil {
                            if motion.isSpotifyCanvas {
                                SharedAVPlayerLayerView(player: mp)
                                    .frame(width: geo.size.width, height: geo.size.height)
                                    .clipped()
                            } else {
                                SharedAVPlayerLayerView(player: mp)
                                    .frame(width: geo.size.width, height: bannerH)
                                    .clipped()
                                    .mask(LinearGradient(stops: fadeStops, startPoint: .top, endPoint: .bottom))
                            }
                        }
                        LinearGradient(
                            stops: [
                                .init(color: Color.black.opacity(0.28), location: 0.00),
                                .init(color: .clear, location: 0.14),
                                .init(color: .clear, location: 0.48),
                                .init(color: Color.black.opacity(0.34), location: 0.62),
                                .init(color: Color.black.opacity(0.56), location: 0.84),
                                .init(color: Color.black.opacity(0.72), location: 1.00)
                            ],
                            startPoint: .top,
                            endPoint: .bottom
                        )
                        .opacity(clearViewHidden ? 0.14 : 1.0)

                        // Smooth dark veil when overlay panel (Queue/Lyrics/Share) opens over Canvas
                        Color.black
                            .opacity(overlayPanel != .none ? 0.72 : 0.0)
                            .animation(.easeInOut(duration: 0.22), value: overlayPanel)
                    }
                    .animation(.easeInOut(duration: 0.8), value: track.artworkUri)
                    .ignoresSafeArea()
                    .allowsHitTesting(overlayPanel == .none)
                    .onTapGesture {
                        withAnimation(.easeInOut(duration: 0.25)) { clearViewHidden.toggle() }
                    }
                    .onTapGesture(count: 2) {
                        UIImpactFeedbackGenerator(style: .medium).impactOccurred()
                        if !track.liked {
                            withAnimation(.spring(response: 0.25, dampingFraction: 0.6)) {
                                showLikeBurst = true
                            }
                            DispatchQueue.main.asyncAfter(deadline: .now() + 0.65) {
                                withAnimation(.easeOut(duration: 0.22)) { showLikeBurst = false }
                            }
                        }
                        app.toggleLike(track.id)
                    }
                }
                .ignoresSafeArea()
            }

            VStack(spacing: 10) {
                // Centered Header: Minimize left · Dead-center device name pill · ONLY ••• right (Cast lives under •••)
                    ZStack {
                        HStack {
                            headerCircleButton(symbol: "chevron.down") {
                                onCollapse()
                            }
                            Spacer()
                            headerCircleButton(symbol: "ellipsis") {
                                activeSubSheet = .more
                            }
                        }

                        Button {
                            activeSubSheet = .output
                        } label: {
                            HStack(spacing: 6) {
                                Image(systemName: activeDeviceIcon)
                                    .font(.system(size: 13, weight: .semibold))
                                    .foregroundColor(app.remoteState.connected ? accent : .white)
                                Text(activeDeviceLabel)
                                    .font(.system(size: 13, weight: .semibold))
                                    .foregroundColor(.white)
                                    .lineLimit(1)
                            }
                            .padding(.horizontal, 14)
                            .padding(.vertical, 8)
                            .background(Color.white.opacity(0.12))
                            .overlay(Capsule().stroke(Color.white.opacity(0.21), lineWidth: 0.75))
                            .clipShape(Capsule())
                            .frame(maxWidth: 210)
                        }
                        .buttonStyle(.plain)
                    }
                    .padding(.horizontal, 18)
                    .padding(.top, 10)
                    .opacity(clearViewHidden && isFullscreenCover ? 0 : 1)

                    if let track = track {
                        Group {
                            if overlayPanel == .lyrics {
                                VStack(spacing: 8) {
                                    overlayHeader(track: track, accent: accent)
                                    karaokeLyricsStage(track: track, accent: accent)
                                        .frame(maxHeight: .infinity)
                                }
                                .transition(.opacity.combined(with: .move(edge: .bottom)))
                            } else if overlayPanel == .queue {
                                VStack(spacing: 8) {
                                    overlayHeader(track: track, accent: accent)
                                    upNextStage(accent: accent)
                                        .frame(maxHeight: .infinity)
                                }
                                .transition(.opacity.combined(with: .move(edge: .bottom)))
                            } else if overlayPanel == .share {
                                VStack(spacing: 8) {
                                    overlayHeader(track: track, accent: accent)
                                    shareCardStage(track: track, accent: accent)
                                        .frame(maxHeight: .infinity)
                                }
                                .transition(.opacity.combined(with: .move(edge: .bottom)))
                            } else {
                                VStack(spacing: 10) {
                                    if !isFullscreenCover {
                                        coverStage(track: track, accent: accent, ambient: ambient)
                                            .frame(maxHeight: .infinity)
                                    } else {
                                        Spacer()
                                    }

                                    // Track Identity + Heart (Clickable title -> Album, split artists -> Individual Artist pages)
                                    HStack(alignment: .center) {
                                        VStack(alignment: .leading, spacing: 3) {
                                            Button {
                                                if !track.album.isEmpty {
                                                    onNavigateToAlbum(track.album, track.artist, track.year, track.artworkUri)
                                                }
                                            } label: {
                                                Text(track.title)
                                                    .font(.system(size: 23, weight: .bold))
                                                    .foregroundColor(.white)
                                                    .lineLimit(1)
                                            }
                                            .buttonStyle(.plain)

                                            HStack(spacing: 6) {
                                                let credits = splitArtistCredits(track.artist)
                                                let displayCredits = credits.isEmpty ? [track.artist] : credits
                                                ScrollView(.horizontal, showsIndicators: false) {
                                                    HStack(spacing: 0) {
                                                        ForEach(Array(displayCredits.enumerated()), id: \.offset) { idx, artistName in
                                                            if idx > 0 {
                                                                Text(", ")
                                                                    .font(.system(size: 14))
                                                                    .foregroundColor(Color.white.opacity(0.55))
                                                            }
                                                            Button {
                                                                onNavigateToArtist(artistName)
                                                            } label: {
                                                                Text(artistName)
                                                                    .font(.system(size: 14))
                                                                    .foregroundColor(Color.white.opacity(0.76))
                                                                    .lineLimit(1)
                                                            }
                                                            .buttonStyle(.plain)
                                                        }
                                                    }
                                                }
                                                Text("·")
                                                    .foregroundColor(Color.white.opacity(0.45))
                                                if videoStageOpen {
                                                    Text("VIDEO")
                                                        .font(.system(size: 9, weight: .bold))
                                                        .tracking(0.6)
                                                        .foregroundColor(Color.white.opacity(0.88))
                                                } else {
                                                    Button {
                                                        activeSubSheet = .signalPath
                                                    } label: {
                                                        Text(track.hasAtmos ? "DOLBY ATMOS" : track.qualityTier.uppercased())
                                                            .font(.system(size: 9, weight: .bold))
                                                            .foregroundColor(track.hasAtmos ? accent : Color.white.opacity(0.90))
                                                            .padding(.horizontal, 6)
                                                            .padding(.vertical, 2)
                                                            .overlay(
                                                                RoundedRectangle(cornerRadius: 4)
                                                                    .stroke(track.hasAtmos ? accent.opacity(0.7) : Color.white.opacity(0.35), lineWidth: 0.75)
                                                            )
                                                    }
                                                    .buttonStyle(.plain)
                                                }
                                            }
                                        }
                                        Spacer()
                                        Button {
                                            UIImpactFeedbackGenerator(style: .light).impactOccurred()
                                            withAnimation(.spring(response: 0.28, dampingFraction: 0.6)) {
                                                app.toggleLike(track.id)
                                            }
                                        } label: {
                                            Image(systemName: track.liked ? "heart.fill" : "heart")
                                                .font(.system(size: 21))
                                                .foregroundColor(track.liked ? accent : Color.white.opacity(0.85))
                                                .frame(width: 40, height: 40)
                                                .background(Color.white.opacity(0.09))
                                                .overlay(Circle().stroke(Color.white.opacity(0.12), lineWidth: 1))
                                                .clipShape(Circle())
                                        }
                                        .buttonStyle(.plain)
                                    }
                                    .padding(.horizontal, 22)
                                    .opacity(clearViewHidden && isFullscreenCover ? 0 : 1)

                                    // Transport Deck + Unboxed Volume Slider
                                    VStack(spacing: 10) {
                                        transportDeck(accent: accent)
                                        unboxedVolumeBar()
                                    }
                                    .padding(.horizontal, 22)
                                    .opacity(clearViewHidden && isFullscreenCover ? 0 : 1)
                                }
                                .transition(.opacity)
                            }
                        }
                        .animation(.easeInOut(duration: 0.26), value: overlayPanel)

                        // Unboxed horizontal scrollable pill-strip footer (NO outer background box)
                        footerPillStrip(accent: accent)
                            .opacity(clearViewHidden && isFullscreenCover ? 0 : 1)
                            .padding(.bottom, 10)
                    } else {
                        Spacer()
                        Text("No track playing")
                            .foregroundColor(Color.white.opacity(0.65))
                        Spacer()
                    }
                }
                .padding(.top, 44)
                .padding(.bottom, 14)

            if spaceModeOpen, let track = track {
                spaceModeOverlay(track: track, accent: accent)
                    .transition(.asymmetric(
                        insertion: .opacity.combined(with: .scale(scale: 1.02)).animation(.timingCurve(0.42, 0, 0.58, 1, duration: 0.62)),
                        removal: .opacity.combined(with: .scale(scale: 0.98)).animation(.timingCurve(0.42, 0, 0.58, 1, duration: 0.50))
                    ))
                    .zIndex(5)
            }
        }
        .animation(reduceMotion ? nil : (spaceModeOpen ? .timingCurve(0.42, 0, 0.58, 1, duration: 0.62) : .timingCurve(0.42, 0, 0.58, 1, duration: 0.50)), value: spaceModeOpen)
        .simultaneousGesture(
            DragGesture(minimumDistance: 16)
                .onChanged { value in
                    guard overlayPanel == .none, !spaceModeOpen, activeSubSheet == nil else { return }
                    if value.translation.height > abs(value.translation.width) && value.translation.height > 0 {
                        if !isPullingDown {
                            isPullingDown = true
                            onDragDismissStart()
                        }
                        onDragDismissDelta(value.translation.height)
                    }
                }
                .onEnded { value in
                    if isPullingDown {
                        isPullingDown = false
                        let estVelDown = (value.predictedEndTranslation.height - value.translation.height) * 4.0
                        onDragDismissEnd(estVelDown)
                    } else if isFullscreenCover, overlayPanel == .none, activeSubSheet == nil,
                              abs(value.translation.width) > 80,
                              abs(value.translation.width) > abs(value.translation.height) * 1.5 {
                        // Full cover never slides the screen: the artwork crossfades, this only skips.
                        UISelectionFeedbackGenerator().selectionChanged()
                        if value.translation.width < 0 { app.nextTrack() } else { app.previousTrack() }
                    }
                }
        )
        .sheet(item: $activeSubSheet) { sheet in
            switch sheet {
            case .more:
                moreOptionsSheet(accent: accent)
            case .eq:
                graphicEqSheet(accent: accent)
            case .signalPath:
                signalPathSheet(accent: accent)
            case .speed:
                speedSheet(accent: accent)
            case .sleepTimer:
                sleepTimerSheet(accent: accent)
            case .output:
                outputAndCastSheet(accent: accent)
            }
        }
        .onAppear {
            app.refreshOutputRoute()
            pagerIndex = max(0, app.currentIndex)
            prefetchAdjacentCovers()
            scheduleMotionSettleUpdate(settled: isSheetSettled)
            if initialPanel == "queue" {
                overlayPanel = .queue
                onConsumeInitialPanel()
            } else if initialPanel == "lyrics" {
                overlayPanel = .lyrics
                onConsumeInitialPanel()
            }
        }
        .onChange(of: isSheetSettled) { settled in
            scheduleMotionSettleUpdate(settled: settled)
        }
        .onChange(of: app.currentTrack?.id) { _ in
            motionEverSettled = isSheetSettled
        }
        .onChange(of: app.currentIndex) { newIdx in
            let safe = max(0, newIdx)
            if pagerIndex != safe {
                syncingPagerFromApp = true
                withAnimation(.easeInOut(duration: 0.24)) {
                    pagerIndex = safe
                }
                DispatchQueue.main.async {
                    syncingPagerFromApp = false
                }
            }
            prefetchAdjacentCovers()
            if videoStageOpen {
                videoStageOpen = false
                liveVideoSnapshot = nil
                wasPlayingBeforeVideo = false
            }
        }
        .onChange(of: activeMotionUrl) { newUrl in
            motionHost.sync(urlString: newUrl, isPlaying: motionPlaybackActive)
        }
        .onChange(of: motionPlaybackActive) { playing in
            motionHost.sync(urlString: activeMotionUrl, isPlaying: playing)
        }
        .onDisappear {
            motionHost.teardown()
            liveVideoSnapshot = nil
        }
        .fullScreenCover(isPresented: $videoFullscreenPresented) {
            if let vid = app.matchedMusicVideoId {
                ZStack(alignment: .topTrailing) {
                    Color.black.ignoresSafeArea()
                    MusicVideoWebView(videoId: vid)
                        .ignoresSafeArea()
                    Button {
                        videoFullscreenPresented = false
                    } label: {
                        Image(systemName: "xmark")
                            .font(.system(size: 15, weight: .bold))
                            .foregroundColor(.white)
                            .frame(width: 36, height: 36)
                            .background(Color.black.opacity(0.62))
                            .clipShape(Circle())
                    }
                    .padding(.top, 52)
                    .padding(.trailing, 18)
                }
            }
        }
        .onChange(of: initialPanel) { panel in
            if panel == "queue" {
                overlayPanel = .queue
                onConsumeInitialPanel()
            } else if panel == "lyrics" {
                overlayPanel = .lyrics
                onConsumeInitialPanel()
            }
        }
        .onChange(of: app.isPlaying) { playing in
            guard playing, app.artworkStyle == .rotatingCD, !reduceMotion else { return }
            withAnimation(.linear(duration: 11).repeatForever(autoreverses: false)) {
                cdAngle += 360
            }
        }
    }

    private func headerCircleButton(symbol: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Image(systemName: symbol)
                .font(.system(size: 16, weight: .semibold))
                .foregroundColor(.white)
                .frame(width: 38, height: 38)
                .background(Color.white.opacity(0.10))
                .overlay(Circle().stroke(Color.white.opacity(0.14), lineWidth: 1))
                .clipShape(Circle())
        }
        .buttonStyle(.plain)
    }

    private func overlayHeader(track: Track, accent: Color) -> some View {
        HStack(spacing: 10) {
            TrackArtworkView(
                urlString: track.artworkUri,
                size: 36,
                cornerRadius: 7,
                accent: accent,
                seed: "\(track.artist):\(track.album)"
            )
            VStack(alignment: .leading, spacing: 1) {
                Text(track.title)
                    .font(.system(size: 14, weight: .semibold))
                    .foregroundColor(.white)
                    .lineLimit(1)
                Text(track.artist)
                    .font(.system(size: 12))
                    .foregroundColor(Color.white.opacity(0.62))
                    .lineLimit(1)
            }
            Spacer()
            Button("Player") {
                overlayPanel = .none
            }
            .font(.system(size: 12, weight: .semibold))
            .foregroundColor(.white)
            .padding(.horizontal, 13)
            .padding(.vertical, 6)
            .background(Color.white.opacity(0.14))
            .clipShape(Capsule())
            .buttonStyle(.plain)
        }
        .padding(.horizontal, 20)
    }

    private func prefetchAdjacentCovers() {
        let q = app.queue
        let idx = app.currentIndex
        let urls = [idx - 1, idx, idx + 1, idx + 2].compactMap { i -> String? in
            guard i >= 0 && i < q.count else { return nil }
            return q[i].artworkUri
        }
        LokalImageCache.shared.prefetch(urls: urls)
    }

    private func closeVideoStage() {
        if videoStageOpen {
            videoStageOpen = false
            app.resumeAfterVideo(wasPlayingBeforeVideo)
            wasPlayingBeforeVideo = false
        }
    }

    @ViewBuilder
    private func coverStage(track: Track, accent: Color, ambient: Color) -> some View {
        GeometryReader { geo in
            let side = min(geo.size.width - 44, geo.size.height - 16, 350)
            let motionPlaybackActive = isSheetSettled && app.isPlaying && overlayPanel == .none && activeSubSheet == nil && !reduceMotion

            ZStack {
                if videoStageOpen, let vid = app.matchedMusicVideoId {
                    // 1:1 Flutter Music Video inline stage: true edge-to-edge 16:9 + ambient edge-blur projection
                    // spilling above & below the widescreen bars, with ONLY a discreet top-right fullscreen button.
                    let videoW = geo.size.width
                    let videoH = videoW * 9 / 16
                    ZStack {
                        Group {
                            if let snap = liveVideoSnapshot {
                                Image(uiImage: snap)
                                    .resizable()
                                    .scaledToFill()
                            } else {
                                AsyncImage(url: URL(string: "https://i.ytimg.com/vi/\(vid)/hqdefault.jpg")) { phase in
                                    if case .success(let img) = phase {
                                        img.resizable().scaledToFill()
                                    } else {
                                        Color.clear
                                    }
                                }
                            }
                        }
                        .frame(width: videoW * 1.16, height: videoH * 1.65)
                        .blur(radius: 44)
                        .opacity(0.78)
                        .mask(
                            LinearGradient(
                                stops: [
                                    .init(color: .clear, location: 0.00),
                                    .init(color: .black.opacity(0.80), location: 0.24),
                                    .init(color: .black, location: 0.50),
                                    .init(color: .black.opacity(0.80), location: 0.76),
                                    .init(color: .clear, location: 1.00)
                                ],
                                startPoint: .top,
                                endPoint: .bottom
                            )
                        )

                        ZStack(alignment: .topTrailing) {
                            MusicVideoWebView(videoId: vid, liveSnapshot: $liveVideoSnapshot)
                                .frame(width: videoW, height: videoH)
                            Button {
                                videoFullscreenPresented = true
                            } label: {
                                Image(systemName: "arrow.up.left.and.arrow.down.right")
                                    .font(.system(size: 13, weight: .semibold))
                                    .foregroundColor(.white.opacity(0.92))
                                    .frame(width: 30, height: 30)
                                    .background(Color.black.opacity(0.45))
                                    .clipShape(Circle())
                            }
                            .buttonStyle(.plain)
                            .padding(10)
                        }
                    }
                } else {
                    // Native UIKit paged carousel (TabView .page): every queue track is its own real page
                    // -> 120Hz ProMotion swiping, zero snap-back, zero stale-cover ghosting, instant rapid swipes!
                    let pages = app.queue.isEmpty ? [track] : app.queue
                    TabView(selection: $pagerIndex) {
                        ForEach(Array(pages.enumerated()), id: \.offset) { idx, pageTrack in
                            let isActivePage = pageTrack.id == track.id
                            let motionAllowed = !app.isMotionDisabled(for: pageTrack)
                            let trackHasMotion = isActivePage && app.motionCoversEnabled && motionAllowed && !reduceMotion && app.activeMotionCover != nil
                            let activeMotion: MotionCoverResult? = ((isSheetSettled || motionEverSettled) && trackHasMotion)
                                ? app.activeMotionCover
                                : nil
                            ZStack {
                                if app.artworkStyle == .rotatingCD {
                                    ZStack {
                                        ResponsiveTrackArtworkView(
                                            urlString: pageTrack.artworkUri,
                                            cornerRadius: side / 2,
                                            accent: accent,
                                            seed: "\(pageTrack.artist):\(pageTrack.album)",
                                            showBorder: false
                                        )
                                        .frame(width: side, height: side)
                                        .clipShape(Circle())
                                        if let mp = motionHost.player, activeMotion != nil {
                                            SharedAVPlayerLayerView(player: mp)
                                                .frame(width: side, height: side)
                                                .clipShape(Circle())
                                        }
                                        Circle()
                                            .stroke(Color.white.opacity(0.24), lineWidth: 2)
                                            .frame(width: side, height: side)
                                        Circle()
                                            .fill(Color.white.opacity(0.18))
                                            .frame(width: side * 0.31, height: side * 0.31)
                                            .overlay(Circle().stroke(Color.white.opacity(0.4), lineWidth: 1.5))
                                        Circle()
                                            .fill(app.accentTheme.backgroundColor)
                                            .frame(width: side * 0.11, height: side * 0.11)
                                    }
                                    .rotationEffect(.degrees((isSheetSettled && isActivePage && !trackHasMotion) ? cdAngle : 0))
                                    .shadow(color: ambient.opacity(isActivePage && app.isPlaying ? 0.42 : 0.18), radius: 24, x: 0, y: 12)
                                } else {
                                    ZStack {
                                        ResponsiveTrackArtworkView(
                                            urlString: pageTrack.artworkUri,
                                            cornerRadius: 18,
                                            accent: accent,
                                            seed: "\(pageTrack.artist):\(pageTrack.album)",
                                            showBorder: true
                                        )
                                        if let mp = motionHost.player, activeMotion != nil {
                                            SharedAVPlayerLayerView(player: mp)
                                                .clipShape(RoundedRectangle(cornerRadius: 18, style: .continuous))
                                        }
                                    }
                                    .frame(width: side, height: side)
                                    .scaleEffect((!isActivePage || app.isPlaying || reduceMotion) ? 1.0 : 0.93)
                                    .shadow(color: ambient.opacity(isActivePage && app.isPlaying ? 0.42 : 0.16), radius: isActivePage && app.isPlaying ? 26 : 12, x: 0, y: 12)
                                    .animation(reduceMotion ? nil : .spring(response: 0.42, dampingFraction: 0.78), value: app.isPlaying)
                                }
                            }
                            .frame(width: geo.size.width, height: geo.size.height)
                            .contentShape(Rectangle())
                            .onTapGesture(count: 2) {
                                UIImpactFeedbackGenerator(style: .medium).impactOccurred()
                                if !pageTrack.liked {
                                    withAnimation(.spring(response: 0.25, dampingFraction: 0.6)) {
                                        showLikeBurst = true
                                    }
                                    DispatchQueue.main.asyncAfter(deadline: .now() + 0.65) {
                                        withAnimation(.easeOut(duration: 0.22)) { showLikeBurst = false }
                                    }
                                }
                                app.toggleLike(pageTrack.id)
                            }
                            .tag(idx)
                        }
                    }
                    .tabViewStyle(.page(indexDisplayMode: .never))
                    .onChange(of: pagerIndex) { newIdx in
                        guard !syncingPagerFromApp else { return }
                        if newIdx != app.currentIndex && app.queue.indices.contains(newIdx) {
                            UISelectionFeedbackGenerator().selectionChanged()
                            app.jumpToQueueIndex(newIdx)
                        }
                    }
                }

                if showLikeBurst {
                    Image(systemName: "heart.fill")
                        .font(.system(size: 86))
                        .foregroundColor(.white)
                        .shadow(color: .black.opacity(0.4), radius: 12)
                        .transition(.scale.combined(with: .opacity))
                        .allowsHitTesting(false)
                }
            }
            .frame(width: geo.size.width, height: geo.size.height)
        }
    }

    private func unboxedVolumeBar() -> some View {
        let clamped = max(0.0, min(1.0, Double(app.volume)))
        return HStack(spacing: 8) {
            GeometryReader { geo in
                let w = max(1, geo.size.width)
                let thumb: CGFloat = 9
                ZStack(alignment: .leading) {
                    Capsule()
                        .fill(Color.white.opacity(0.22))
                        .frame(height: 3)
                    Capsule()
                        .fill(Color.white.opacity(0.92))
                        .frame(width: w * clamped, height: 3)
                    Circle()
                        .fill(Color.white)
                        .frame(width: thumb, height: thumb)
                        .offset(x: max(0, (w - thumb) * clamped))
                }
                .frame(height: 24)
                .contentShape(Rectangle())
                .gesture(
                    DragGesture(minimumDistance: 0)
                        .onChanged { value in
                            let frac = max(0.0, min(1.0, Double(value.location.x / w)))
                            let fv = Float(frac)
                            if fv > 0.01 { lastNonZeroVol = fv }
                            app.setVolume(fv)
                        }
                )
            }
            .frame(height: 24)

            Button {
                UIImpactFeedbackGenerator(style: .light).impactOccurred()
                if app.volume > 0.01 {
                    lastNonZeroVol = app.volume
                    app.setVolume(0)
                } else {
                    app.setVolume(max(0.5, lastNonZeroVol))
                }
            } label: {
                Image(systemName: app.volume <= 0.01 ? "speaker.slash.fill" : "speaker.wave.2.fill")
                    .font(.system(size: 13))
                    .foregroundColor(Color.white.opacity(0.80))
                    .frame(width: 22, height: 22)
            }
            .buttonStyle(.plain)
        }
        .frame(maxWidth: 205)
        .frame(maxWidth: .infinity, alignment: .center)
    }

    private func footerPillStrip(accent: Color) -> some View {
        let sleepLabel = app.sleepTimerRemainingSec.map { "\(($0 + 59) / 60)m" } ?? "Sleep"
        let hasVideo = app.matchedMusicVideoId != nil
        return GeometryReader { geo in
            let chipWidth = max(68, (geo.size.width - 36 - 24) / 4)
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 8) {
                    // Exact first 4 footer pills: Queue · Lyrics · Space · Share (Output removed — lives in centered top pill)
                    footerPill(icon: "list.bullet", label: "Queue", active: !videoStageOpen && overlayPanel == .queue, accent: accent, width: chipWidth) {
                        overlayPanel = overlayPanel == .queue ? .none : .queue
                    }
                    footerPill(icon: "quote.bubble", label: "Lyrics", active: !videoStageOpen && overlayPanel == .lyrics, accent: accent, width: chipWidth) {
                        overlayPanel = overlayPanel == .lyrics ? .none : .lyrics
                        if overlayPanel == .lyrics, app.lyricsDocument == nil, let t = app.currentTrack {
                            app.loadLyrics(for: t)
                        }
                    }
                    if app.hasSyncedLyrics {
                        footerPill(icon: "arrow.up.left.and.arrow.down.right", label: "Space", active: spaceModeOpen, accent: accent, width: chipWidth) {
                            closeVideoStage()
                            spaceControlsVisible = true
                            withAnimation(reduceMotion ? nil : .spring(response: 0.52, dampingFraction: 0.88)) {
                                spaceModeOpen = true
                            }
                        }
                    }
                    footerPill(icon: "square.and.arrow.up", label: "Share", active: !videoStageOpen && overlayPanel == .share, accent: accent, width: chipWidth) {
                        overlayPanel = overlayPanel == .share ? .none : .share
                    }
                    if hasVideo || videoStageOpen {
                        footerPill(icon: videoStageOpen ? "opticaldisc" : "video", label: videoStageOpen ? "Audio" : "Video", active: videoStageOpen, accent: accent, width: chipWidth) {
                            if videoStageOpen {
                                closeVideoStage()
                            } else {
                                overlayPanel = .none
                                wasPlayingBeforeVideo = app.pauseForVideo()
                                videoStageOpen = true
                            }
                        }
                    }
                    if let cur = app.currentTrack, app.motionCoversEnabled, (app.activeMotionCover != nil || app.isMotionDisabled(for: cur)) {
                        let disabled = app.isMotionDisabled(for: cur)
                        footerPill(
                            icon: disabled ? "photo" : "sparkles",
                            label: disabled ? "Static" : "Cover",
                            active: !disabled,
                            accent: accent,
                            width: chipWidth
                        ) {
                            UIImpactFeedbackGenerator(style: .light).impactOccurred()
                            app.togglePerSongMotion(track: cur)
                        }
                    }
                    footerPill(icon: "moon.zzz.fill", label: sleepLabel, active: app.sleepTimerRemainingSec != nil, accent: accent, width: chipWidth) {
                        activeSubSheet = .sleepTimer
                    }
                    footerPill(icon: "slider.vertical.3", label: app.eqEnabled ? "EQ*" : "EQ", active: app.eqEnabled, accent: accent, width: chipWidth) {
                        activeSubSheet = .eq
                    }
                }
                .padding(.horizontal, 18)
                .padding(.vertical, 4)
            }
        }
        .frame(height: 46)
    }

    private func footerPill(icon: String, label: String, active: Bool, accent: Color, width: CGFloat, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            HStack(spacing: 4) {
                Image(systemName: icon)
                    .font(.system(size: 12, weight: .semibold))
                Text(label)
                    .font(.system(size: 11, weight: .semibold))
                    .lineLimit(1)
            }
            .foregroundColor(active ? accent : .white)
            .frame(width: width, height: 36)
            .background(active ? accent.opacity(0.20) : Color.white.opacity(0.08))
            .overlay(Capsule().stroke(active ? accent.opacity(0.55) : Color.white.opacity(0.14), lineWidth: 0.75))
            .clipShape(Capsule())
        }
        .buttonStyle(.plain)
    }

    @ViewBuilder
    private func spaceModeOverlay(track: Track, accent: Color) -> some View {
        let grouped = groupLeadAndBackingLines(app.lyricsDocument?.lines ?? [])

        GeometryReader { geo in
            let safeTop = geo.safeAreaInsets.top
            let bannerHeight = min(geo.size.height * 0.62, geo.size.width + safeTop + 20)
            let reflectionTop = max(0, bannerHeight - 96)
            let reflectionHeight = max(220, geo.size.height - reflectionTop)
            let bannerStops: [Gradient.Stop] = [Gradient.Stop(color: .black, location: 0.0)] + (0...16).map { i -> Gradient.Stop in
                let t = Double(i) / 16.0
                let smoother = t * t * t * (t * (t * 6.0 - 15.0) + 10.0)
                return Gradient.Stop(color: Color.black.opacity(1.0 - smoother), location: 0.54 + 0.46 * t)
            }

            ZStack(alignment: .top) {
                Color(red: 0.024, green: 0.024, blue: 0.035).ignoresSafeArea()

                // Seamless overlapping Space Mode background: ambient glow + mirrored reflection + smootherstep full cover
                if let urlStr = track.artworkUri {
                    ZStack(alignment: .top) {
                        // Layer 1: Full-screen ambient blurred base
                        fullCoverImage(urlString: urlStr, width: geo.size.width, height: geo.size.height, maxDim: 160)
                            .scaleEffect(1.4)
                            .blur(radius: 84)
                            .opacity(0.68)
                            .frame(width: geo.size.width, height: geo.size.height)
                            .clipped()

                        // Layer 2: Overlapping mirrored reflection blur fading in seamlessly behind cover edge
                        fullCoverImage(urlString: urlStr, width: geo.size.width, height: reflectionHeight, maxDim: 256)
                            .scaleEffect(x: 1.08, y: -1)
                            .blur(radius: 52)
                            .frame(width: geo.size.width, height: reflectionHeight)
                            .clipped()
                            .mask(
                                LinearGradient(
                                    stops: [
                                        .init(color: .clear, location: 0.00),
                                        .init(color: .black, location: 0.22),
                                        .init(color: .black, location: 1.00)
                                    ],
                                    startPoint: .top,
                                    endPoint: .bottom
                                )
                            )
                            .offset(y: reflectionTop)

                        // Layer 3: Edge-to-edge full-bleed cover starting at y = 0 with smootherstep bottom fade
                        fullCoverImage(urlString: urlStr, width: geo.size.width, height: bannerHeight)
                            .frame(width: geo.size.width, height: bannerHeight)
                            .clipped()
                            .mask(
                                LinearGradient(
                                    stops: bannerStops,
                                    startPoint: .top,
                                    endPoint: .bottom
                                )
                            )
                    }
                    .drawingGroup()
                    .ignoresSafeArea()

                    // Layer 4: Smooth readability scrim
                    LinearGradient(
                        stops: [
                            .init(color: Color.black.opacity(0.28), location: 0.00),
                            .init(color: .clear, location: 0.18),
                            .init(color: Color.black.opacity(0.14), location: 0.48),
                            .init(color: Color.black.opacity(0.62), location: 0.68),
                            .init(color: Color.black.opacity(0.86), location: 1.00)
                        ],
                        startPoint: .top,
                        endPoint: .bottom
                    )
                    .ignoresSafeArea()
                }

                VStack(spacing: 0) {
                    // Header keeps fixed height so lyrics never jump
                    HStack {
                        Button {
                            withAnimation(reduceMotion ? nil : .spring(response: 0.38, dampingFraction: 0.90)) {
                                spaceModeOpen = false
                            }
                        } label: {
                            HStack(spacing: 5) {
                                Image(systemName: "arrow.down.right.and.arrow.up.left")
                                    .font(.system(size: 12, weight: .semibold))
                                Text("Exit Space")
                                    .font(.system(size: 13, weight: .semibold))
                            }
                            .foregroundColor(.white)
                            .padding(.horizontal, 14)
                            .padding(.vertical, 8)
                            .background(Color.black.opacity(0.34))
                            .overlay(Capsule().stroke(Color.white.opacity(0.22), lineWidth: 0.75))
                            .clipShape(Capsule())
                        }
                        .buttonStyle(.plain)

                        Spacer()

                        HStack(spacing: 6) {
                            Button {
                                app.showLyricsTranslation.toggle()
                                if app.showLyricsTranslation { app.showLyricsRomanization = false }
                            } label: {
                                Text("Translate")
                                    .font(.system(size: 12, weight: .semibold))
                                    .foregroundColor(app.showLyricsTranslation ? .black : .white)
                                    .padding(.horizontal, 11)
                                    .padding(.vertical, 6)
                                    .background(app.showLyricsTranslation ? accent : Color.white.opacity(0.12))
                                    .clipShape(Capsule())
                            }
                            .buttonStyle(.plain)
                            Button {
                                app.showLyricsRomanization.toggle()
                                if app.showLyricsRomanization { app.showLyricsTranslation = false }
                            } label: {
                                Text("Romaji")
                                    .font(.system(size: 12, weight: .semibold))
                                    .foregroundColor(app.showLyricsRomanization ? .black : .white)
                                    .padding(.horizontal, 11)
                                    .padding(.vertical, 6)
                                    .background(app.showLyricsRomanization ? accent : Color.white.opacity(0.12))
                                    .clipShape(Capsule())
                            }
                            .buttonStyle(.plain)
                        }
                    }
                    .padding(.horizontal, 22)
                    .padding(.top, max(safeTop + 8, 52))
                    .frame(height: max(safeTop + 56, 100), alignment: .bottom)
                    .opacity(spaceControlsVisible ? 1 : 0)
                    .allowsHitTesting(spaceControlsVisible)

                    // Reserve upper artwork focal zone so lyrics sit centered in lower-middle zone
                    Color.clear
                        .frame(height: max(180, bannerHeight - max(safeTop + 56, 100) - 24))

                    Spacer(minLength: 0)

                    SpaceLyricsStageView(grouped: grouped, reduceMotion: reduceMotion)

                    Spacer(minLength: 0)

                    // Fixed-height tap-to-hide transport controls (fade opacity without shifting lyrics)
                    VStack(spacing: 10) {
                        SpaceSeekSliderView()
                            .padding(.horizontal, 24)

                        HStack(spacing: 18) {
                            Button { app.previousTrack() } label: {
                                Image(systemName: "backward.fill")
                                    .font(.system(size: 20))
                                    .foregroundColor(.white)
                                    .frame(width: 48, height: 44)
                            }
                            .buttonStyle(.plain)

                            Button { app.togglePlayPause() } label: {
                                Image(systemName: app.isPlaying ? "pause.fill" : "play.fill")
                                    .font(.system(size: 22, weight: .bold))
                                    .foregroundColor(Color(red: 0.04, green: 0.04, blue: 0.06))
                                    .frame(width: app.isPlaying ? 96 : 74, height: 48)
                                    .background(Color.white)
                                    .clipShape(Capsule())
                            }
                            .buttonStyle(.plain)

                            Button { app.nextTrack() } label: {
                                Image(systemName: "forward.fill")
                                    .font(.system(size: 20))
                                    .foregroundColor(.white)
                                    .frame(width: 48, height: 44)
                            }
                            .buttonStyle(.plain)
                        }
                        Text("Tap anywhere to hide or reveal controls")
                            .font(.system(size: 11))
                            .foregroundColor(Color.white.opacity(0.42))
                            .padding(.bottom, 16)
                    }
                    .padding(.top, 8)
                    .opacity(spaceControlsVisible ? 1 : 0)
                    .allowsHitTesting(spaceControlsVisible)
                }
                .padding(.bottom, 14)
            }
            .contentShape(Rectangle())
            .onTapGesture {
                withAnimation(.easeInOut(duration: 0.22)) {
                    spaceControlsVisible.toggle()
                }
            }
        }
        .ignoresSafeArea()
    }

    private func groupLeadAndBackingLines(_ lines: [LyricsLine]) -> [(origIdx: Int, lead: LyricsLine, standaloneBg: LyricsLine?)] {
        var out: [(origIdx: Int, lead: LyricsLine, standaloneBg: LyricsLine?)] = []
        for (i, line) in lines.enumerated() {
            if line.isBacking && !line.isGap, !out.isEmpty, !out.last!.lead.isGap {
                let prev = out.removeLast()
                out.append((origIdx: prev.origIdx, lead: prev.lead, standaloneBg: line))
            } else {
                out.append((origIdx: i, lead: line, standaloneBg: nil))
            }
        }
        // 1:1 Desktop Electron `withOutroBreak`: append outro 3-dots gap when >= 4s remain after last vocal end
        if let lastSung = out.last(where: { !$0.lead.isGap })?.lead,
           out.last?.lead.isGap != true,
           app.durationMs > 0 {
            let hasKnownEnd = !lastSung.words.isEmpty || !lastSung.backgroundWords.isEmpty || lastSung.endStated
            if hasKnownEnd {
                var maxEnd: Int64 = -1
                for item in out where !item.lead.isGap {
                    let l = item.lead
                    let leadEnd = l.words.last?.endMs ?? (l.endStated ? l.endMs : nil) ?? -1
                    let bgEnd = l.backgroundWords.last?.endMs ?? -1
                    maxEnd = max(maxEnd, max(leadEnd, bgEnd))
                }
                if maxEnd > lastSung.startMs && app.durationMs - maxEnd >= 4000 {
                    out.append((
                        origIdx: lines.count,
                        lead: LyricsLine(
                            startMs: maxEnd,
                            endMs: app.durationMs,
                            text: "",
                            words: [],
                            isBacking: false,
                            isGap: true,
                            endStated: true
                        ),
                        standaloneBg: nil
                    ))
                }
            }
        }
        return out
    }

    @ViewBuilder
    private func shareCardStage(track: Track, accent: Color) -> some View {
        ShareCardStageView(track: track, accent: accent)
    }

    @ViewBuilder
    private func karaokeLyricsStage(track: Track, accent: Color) -> some View {
        let doc = app.lyricsDocument
        let timingLabel: String = {
            guard let doc else { return "Not found" }
            if doc.wordSynced { return "Syllable" }
            if doc.synced { return "Line" }
            return "Plain"
        }()

        VStack(alignment: .leading, spacing: 8) {
            // 1:1 Flutter Lyrics Header
            HStack {
                Text("Lyrics")
                    .font(.system(size: 13, weight: .semibold))
                    .foregroundColor(Color.white.opacity(0.60))
                Spacer()
                HStack(spacing: 4) {
                    if app.hasSyncedLyrics {
                        Button {
                            spaceControlsVisible = true
                            withAnimation(reduceMotion ? nil : .spring(response: 0.52, dampingFraction: 0.88)) {
                                spaceModeOpen = true
                            }
                        } label: {
                            Image(systemName: "arrow.up.left.and.arrow.down.right")
                                .font(.system(size: 15))
                                .foregroundColor(Color.white.opacity(0.78))
                                .frame(width: 30, height: 30)
                        }
                        .buttonStyle(.plain)
                    }
                    Button { showLyricsSourceSheet = true } label: {
                        HStack(spacing: 4) {
                            Image(systemName: "slider.horizontal.3")
                                .font(.system(size: 14))
                            Text(timingLabel)
                                .font(.system(size: 12))
                        }
                        .foregroundColor(Color.white.opacity(0.80))
                        .padding(.horizontal, 8)
                        .padding(.vertical, 4)
                    }
                    .buttonStyle(.plain)
                    Button {
                        app.showLyricsTranslation.toggle()
                        if app.showLyricsTranslation { app.showLyricsRomanization = false }
                    } label: {
                        Image(systemName: "globe")
                            .font(.system(size: 16))
                            .foregroundColor(app.showLyricsTranslation ? accent : Color.white.opacity(0.65))
                            .frame(width: 30, height: 30)
                    }
                    .buttonStyle(.plain)
                    Button {
                        app.showLyricsRomanization.toggle()
                        if app.showLyricsRomanization { app.showLyricsTranslation = false }
                    } label: {
                        Image(systemName: "textformat.abc")
                            .font(.system(size: 16))
                            .foregroundColor(app.showLyricsRomanization ? accent : Color.white.opacity(0.65))
                            .frame(width: 30, height: 30)
                    }
                    .buttonStyle(.plain)
                    Button { showLyricsSearchSheet = true } label: {
                        Image(systemName: "magnifyingglass")
                            .font(.system(size: 15))
                            .foregroundColor(Color.white.opacity(0.78))
                            .frame(width: 30, height: 30)
                    }
                    .buttonStyle(.plain)
                }
            }
            .padding(.horizontal, 22)

            if app.lyricsLoading && doc == nil {
                VStack { Spacer(); ProgressView().tint(.white); Spacer() }
                    .frame(maxWidth: .infinity)
            } else if let doc, !doc.lines.isEmpty && doc.synced {
                let grouped = groupLeadAndBackingLines(doc.lines)
                let lyricSungColor = ambientColorForSeed("\(track.artist):\(track.album)", fallback: accent)
                KaraokeSyncedLyricsScrollView(
                    doc: doc,
                    grouped: grouped,
                    lyricSungColor: lyricSungColor,
                    reduceMotion: reduceMotion,
                    autoFollowLyrics: $autoFollowLyrics,
                    lyricsResumeToken: $lyricsResumeToken
                )
            } else if let doc, !doc.plainText.isEmpty {
                ScrollView {
                    Text(doc.plainText)
                        .font(.system(size: 26, weight: .heavy))
                        .foregroundColor(.white)
                        .lineSpacing(8)
                        .padding(.horizontal, 22)
                        .padding(.vertical, 24)
                }
            } else {
                VStack(spacing: 14) {
                    Spacer()
                    Text("No lyrics found")
                        .font(.system(size: 22, weight: .bold))
                        .foregroundColor(Color.white.opacity(0.85))
                    Button { showLyricsSearchSheet = true } label: {
                        Label("Search online", systemImage: "magnifyingglass")
                            .font(.system(size: 14, weight: .semibold))
                            .foregroundColor(.white)
                            .padding(.horizontal, 20)
                            .padding(.vertical, 11)
                            .background(Color.white.opacity(0.16))
                            .clipShape(Capsule())
                    }
                    .buttonStyle(.plain)
                    Spacer()
                }
                .frame(maxWidth: .infinity)
            }
        }
        .sheet(isPresented: $showLyricsSourceSheet) {
            NavigationView {
                List {
                    Section {
                        Button("Refresh search") {
                            app.loadLyricsFromProvider(for: track, provider: app.lyricsProviderOverride, forceRefresh: true)
                            showLyricsSourceSheet = false
                        }
                    }
                    Section("Source") {
                        ForEach([
                            ("local", "Local (Embedded / Sidecar)"),
                            ("auto", "Automatic (All 8 sources)"),
                            ("binilyrics", "BiniLyrics"),
                            ("betterlyrics", "BetterLyrics"),
                            ("betterlyrics_qq", "BetterLyrics QQ"),
                            ("lyricsplus", "LyricsPlus (3 mirrors)"),
                            ("unison", "Unison"),
                            ("lrclib", "LRCLIB"),
                            ("kugou", "Kugou"),
                            ("lyricsovh", "Lyrics.ovh")
                        ], id: \.0) { pid, label in
                            Button {
                                app.loadLyricsFromProvider(for: track, provider: pid, forceRefresh: true)
                                showLyricsSourceSheet = false
                            } label: {
                                HStack {
                                    Text(label)
                                    Spacer()
                                    if app.lyricsProviderOverride == pid || (pid == "local" && (app.lyricsDocument?.provider.lowercased().hasPrefix("local") ?? false)) {
                                        Image(systemName: "checkmark.circle.fill").foregroundColor(accent)
                                    }
                                }
                            }
                        }
                    }
                }
                .navigationTitle("Lyrics source")
                .navigationBarTitleDisplayMode(.inline)
            }
            .preferredColorScheme(.dark)
            .presentationDetents([.medium])
        }
        .sheet(isPresented: $showLyricsSearchSheet) {
            OnlineLyricsSearchSheetView(track: track, accent: accent)
                .environmentObject(app)
        }
    }

    @ViewBuilder
    private func upNextStage(accent: Color) -> some View {
        VStack(spacing: 8) {
            HStack {
                Text("Up Next (\(app.queue.count))\(app.shuffleEnabled ? " · Smart Shuffled" : "")")
                    .font(.system(size: 15, weight: .bold))
                    .foregroundColor(.white)
                Spacer()
                EditButton()
                    .font(.system(size: 12, weight: .semibold))
                    .foregroundColor(accent)
                Button("Clear") { app.clearQueue() }
                    .font(.system(size: 12, weight: .semibold))
                    .foregroundColor(.red)
            }
            .padding(.horizontal, 22)

            List {
                ForEach(Array(app.queue.enumerated()), id: \.element.id) { idx, item in
                    let isCur = idx == app.currentIndex
                    HStack(spacing: 10) {
                        TrackArtworkView(
                            urlString: item.artworkUri,
                            size: 40,
                            cornerRadius: 9,
                            accent: accent,
                            seed: "\(item.artist):\(item.album)"
                        )
                        VStack(alignment: .leading, spacing: 2) {
                            Text(item.title)
                                .foregroundColor(isCur ? accent : .white)
                                .font(.system(size: 14, weight: .semibold))
                                .lineLimit(1)
                            Text(item.artist)
                                .foregroundColor(Color.white.opacity(0.62))
                                .font(.system(size: 12))
                                .lineLimit(1)
                        }
                        Spacer()
                    }
                    .listRowBackground(isCur ? accent.opacity(0.14) : Color.clear)
                    .contentShape(Rectangle())
                    .onTapGesture { app.jumpToQueueIndex(idx) }
                }
                .onDelete { offsets in
                    for idx in offsets.sorted(by: >) {
                        app.removeFromQueue(idx)
                    }
                }
                .onMove { from, to in
                    UIImpactFeedbackGenerator(style: .light).impactOccurred()
                    app.moveQueueItem(from: from, to: to)
                }
            }
            .listStyle(.plain)
            .scrollContentBackground(.hidden)
        }
    }

    @ViewBuilder
    private func transportDeck(accent: Color) -> some View {
        VStack(spacing: 6) {
            PlayerTimelineView(accent: accent)

            HStack {
                Button {
                    UISelectionFeedbackGenerator().selectionChanged()
                    app.toggleShuffle()
                } label: {
                    VStack(spacing: 3) {
                        Image(systemName: "shuffle")
                            .font(.system(size: 18, weight: .semibold))
                            .foregroundColor(app.shuffleEnabled ? accent : Color.white.opacity(0.65))
                        Circle()
                            .fill(app.shuffleEnabled ? accent : Color.clear)
                            .frame(width: 4, height: 4)
                    }
                }
                Spacer()
                Button {
                    UIImpactFeedbackGenerator(style: .light).impactOccurred()
                    app.previousTrack()
                } label: {
                    Image(systemName: "backward.fill")
                        .font(.system(size: 26))
                        .foregroundColor(.white)
                }
                Spacer()
                Button {
                    UIImpactFeedbackGenerator(style: .light).impactOccurred()
                    app.togglePlayPause()
                } label: {
                    ZStack {
                        RoundedRectangle(cornerRadius: app.isPlaying ? 32 : 20, style: .continuous)
                            .fill(accent)
                            .frame(width: app.isPlaying ? 104 : 84, height: 58)
                            .shadow(color: accent.opacity(0.35), radius: 14)
                        Image(systemName: app.isPlaying ? "pause.fill" : "play.fill")
                            .font(.system(size: 26, weight: .bold))
                            .foregroundColor(Color(red: 0.04, green: 0.04, blue: 0.06))
                    }
                }
                .animation(reduceMotion ? nil : .spring(response: 0.30, dampingFraction: 0.78), value: app.isPlaying)
                Spacer()
                Button {
                    UIImpactFeedbackGenerator(style: .light).impactOccurred()
                    app.nextTrack()
                } label: {
                    Image(systemName: "forward.fill")
                        .font(.system(size: 26))
                        .foregroundColor(.white)
                }
                Spacer()
                Button {
                    UISelectionFeedbackGenerator().selectionChanged()
                    app.cycleRepeat()
                } label: {
                    VStack(spacing: 3) {
                        Image(systemName: app.repeatMode == .one ? "repeat.1" : "repeat")
                            .font(.system(size: 18, weight: .semibold))
                            .foregroundColor(app.repeatMode != .off ? accent : Color.white.opacity(0.65))
                        Circle()
                            .fill(app.repeatMode != .off ? accent : Color.clear)
                            .frame(width: 4, height: 4)
                    }
                }
            }
            .padding(.top, 4)
        }
    }

    /// 1:1 Flutter Full Player 3-Dots Menu (`SongActionsBottomSheet(nowPlaying: true, hideMediaActions: true)`)
    @ViewBuilder
    private func moreOptionsSheet(accent: Color) -> some View {
        if let track = app.currentTrack {
            let isLocal = !track.isRemoteStream && !track.uri.lowercased().hasPrefix("http")
            VStack(alignment: .leading, spacing: 0) {
                HStack(spacing: 14) {
                    TrackArtworkView(urlString: track.artworkUri, size: 52, cornerRadius: 8, accent: accent, seed: track.album)
                    VStack(alignment: .leading, spacing: 2) {
                        Text(track.title)
                            .font(.system(size: 16, weight: .bold))
                            .foregroundColor(.white)
                            .lineLimit(1)
                        Text("\(track.artist) · \(track.album)")
                            .font(.system(size: 13))
                            .foregroundColor(Color.white.opacity(0.62))
                            .lineLimit(1)
                    }
                    Spacer()
                }
                .padding(.horizontal, 24)
                .padding(.top, 20)
                .padding(.bottom, 12)

                Divider().background(Color.white.opacity(0.10))

                VStack(spacing: 0) {
                    if isLocal && app.remoteState.connected {
                        moreRow(icon: "paperplane.fill", label: "Send to desktop") {
                            app.handoffPushToDesktop()
                            activeSubSheet = nil
                        }
                    }
                    moreRow(icon: "dot.radiowaves.left.and.right", label: "Start radio") {
                        app.playSmartShuffled(app.tracks, source: "Radio: \(track.title)")
                        activeSubSheet = nil
                    }
                    moreRow(
                        icon: track.liked ? "heart.fill" : "heart",
                        label: track.liked ? "Unlike" : "Like",
                        tint: track.liked ? accent : nil
                    ) {
                        app.toggleLike(track.id)
                        activeSubSheet = nil
                    }
                    moreRow(icon: "text.badge.plus", label: "Add to a playlist") {
                        activeSubSheet = nil
                    }
                    if isLocal {
                        moreRow(icon: "square.and.arrow.up", label: "Share") {
                            UIPasteboard.general.string = "\(track.title) — \(track.artist)"
                            activeSubSheet = nil
                        }
                    }
                    moreRow(icon: "rectangle.stack", label: "Share as card") {
                        activeSubSheet = nil
                        overlayPanel = .share
                    }
                }
                .padding(.vertical, 6)
                Spacer(minLength: 16)
            }
            .background(app.accentTheme.cardColor.ignoresSafeArea())
            .preferredColorScheme(.dark)
            .presentationDetents([.medium])
        }
    }

    private func moreRow(icon: String, label: String, tint: Color? = nil, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            HStack(spacing: 16) {
                Image(systemName: icon)
                    .font(.system(size: 19))
                    .foregroundColor(tint ?? Color.white.opacity(0.70))
                    .frame(width: 24)
                Text(label)
                    .font(.system(size: 16, weight: .medium))
                    .foregroundColor(.white)
                Spacer()
            }
            .padding(.horizontal, 24)
            .frame(minHeight: 50)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }

    @ViewBuilder
    private func outputAndCastSheet(accent: Color) -> some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 14) {
                HStack {
                    Text("Audio Output & Cast")
                        .font(.system(size: 20, weight: .bold))
                        .foregroundColor(.white)
                    Spacer()
                    if app.isDiscoveringCast {
                        ProgressView().tint(accent)
                    } else {
                        Button {
                            app.discoverCastDevices()
                        } label: {
                            Image(systemName: "arrow.clockwise")
                                .foregroundColor(accent)
                        }
                    }
                }

                if let err = app.castError {
                    Text(err)
                        .font(.system(size: 12))
                        .foregroundColor(.red)
                }

                // This Device & AirPlay
                HStack {
                    Image(systemName: activeDeviceIcon)
                        .font(.system(size: 18))
                        .foregroundColor(accent)
                    VStack(alignment: .leading, spacing: 2) {
                        Text(activeDeviceLabel)
                            .font(.system(size: 15, weight: .semibold))
                            .foregroundColor(.white)
                        Text(app.activeCastDevice != nil ? "Casting · Tap below to return to phone" : "iOS CoreAudio / AirPlay")
                            .font(.system(size: 12))
                            .foregroundColor(.gray)
                    }
                    Spacer()
                    if app.activeCastDevice != nil {
                        Button("Return") {
                            app.disconnectCastDevice()
                        }
                        .font(.system(size: 12, weight: .semibold))
                        .foregroundColor(accent)
                    } else {
                        AirPlayRoutePickerView()
                            .frame(width: 36, height: 36)
                    }
                }
                .padding(14)
                .obsidianCard(cornerRadius: 16, fill: app.accentTheme.cardColor)

                // Sonos & DLNA Speakers
                Text("SONOS & DLNA SPEAKERS")
                    .font(.system(size: 10, weight: .heavy))
                    .foregroundColor(accent)

                if app.castDevices.isEmpty && !app.isDiscoveringCast {
                    Text("No Sonos or DLNA speakers found yet. Ensure you are on the same Wi-Fi and tap refresh.")
                        .font(.system(size: 12))
                        .foregroundColor(.gray)
                }

                ForEach(app.castDevices) { dev in
                    let selected = app.activeCastDevice?.id == dev.id
                    HStack {
                        Image(systemName: dev.isSonos ? "hifispeaker.fill" : "airplayaudio")
                            .foregroundColor(selected ? accent : .white)
                        VStack(alignment: .leading, spacing: 2) {
                            Text(dev.name)
                                .font(.system(size: 14, weight: .semibold))
                                .foregroundColor(.white)
                            Text(dev.isSonos ? "Sonos" : "DLNA")
                                .font(.system(size: 11))
                                .foregroundColor(.gray)
                        }
                        Spacer()
                        Text(selected ? "Disconnect" : "Connect")
                            .font(.system(size: 12, weight: .semibold))
                            .foregroundColor(accent)
                    }
                    .padding(12)
                    .obsidianCard(cornerRadius: 14, fill: app.accentTheme.cardColor)
                    .onTapGesture {
                        if selected { app.disconnectCastDevice() } else { app.connectCastDevice(dev) }
                    }
                }

                // Inline Lokal Link · Desktop (sole home of Lokal Link now — removed from You page)
                Divider().background(Color.white.opacity(0.12))
                Text("LOKAL LINK · DESKTOP")
                    .font(.system(size: 10, weight: .heavy))
                    .foregroundColor(accent)

                if app.remoteState.connected {
                    VStack(spacing: 10) {
                        HStack {
                            Image(systemName: "desktopcomputer")
                                .foregroundColor(accent)
                            VStack(alignment: .leading, spacing: 2) {
                                Text(app.remoteState.deviceName)
                                    .font(.system(size: 15, weight: .semibold))
                                    .foregroundColor(.white)
                                Text("Connected over LAN")
                                    .font(.system(size: 11))
                                    .foregroundColor(.gray)
                            }
                            Spacer()
                            Button("Disconnect") { app.disconnectDesktop() }
                                .font(.system(size: 12, weight: .semibold))
                                .foregroundColor(.red)
                        }
                        HStack(spacing: 8) {
                            Button { app.handoffPushToDesktop() } label: {
                                Text("Send to Desktop")
                                    .font(.system(size: 12, weight: .bold))
                                    .foregroundColor(.black)
                                    .frame(maxWidth: .infinity)
                                    .padding(.vertical, 9)
                                    .background(accent)
                                    .clipShape(Capsule())
                            }
                            .buttonStyle(.plain)
                            Button { app.handoffPullToPhone() } label: {
                                Text("Pull to Phone")
                                    .font(.system(size: 12, weight: .semibold))
                                    .foregroundColor(.white)
                                    .frame(maxWidth: .infinity)
                                    .padding(.vertical, 9)
                                    .background(Color.white.opacity(0.10))
                                    .clipShape(Capsule())
                            }
                            .buttonStyle(.plain)
                        }
                    }
                    .padding(12)
                    .obsidianCard(cornerRadius: 14, fill: app.accentTheme.cardColor)
                } else {
                    if app.discoveredDevices.isEmpty {
                        Text("Scanning Wi-Fi for Lokal Desktop peers…")
                            .font(.system(size: 12))
                            .foregroundColor(.gray)
                    } else {
                        ForEach(app.discoveredDevices) { peer in
                            HStack {
                                Image(systemName: "desktopcomputer")
                                    .foregroundColor(.white)
                                VStack(alignment: .leading, spacing: 2) {
                                    Text(peer.name)
                                        .font(.system(size: 14, weight: .semibold))
                                        .foregroundColor(.white)
                                    Text(peer.host)
                                        .font(.system(size: 11))
                                        .foregroundColor(.gray)
                                }
                                Spacer()
                                Button("Connect") {
                                    app.connectDesktop(hostOrUrl: peer.baseUrl, pin: manualPinDraft.isEmpty ? nil : manualPinDraft)
                                }
                                .font(.system(size: 12, weight: .semibold))
                                .foregroundColor(accent)
                            }
                            .padding(12)
                            .obsidianCard(cornerRadius: 14, fill: app.accentTheme.cardColor)
                        }
                    }

                    Button {
                        manualLinkExpanded.toggle()
                    } label: {
                        Label(manualLinkExpanded ? "Hide manual IP / PIN" : "Pair with IP / PIN", systemImage: "pencil")
                            .font(.system(size: 12, weight: .semibold))
                            .foregroundColor(accent)
                    }
                    .buttonStyle(.plain)

                    if manualLinkExpanded {
                        VStack(spacing: 8) {
                            TextField("192.168.1.42:47831", text: $manualHostDraft)
                                .textFieldStyle(.roundedBorder)
                                .autocorrectionDisabled()
                            TextField("PIN (optional)", text: $manualPinDraft)
                                .textFieldStyle(.roundedBorder)
                            Button {
                                let clean = manualHostDraft.trimmingCharacters(in: .whitespacesAndNewlines)
                                if !clean.isEmpty {
                                    app.connectDesktop(hostOrUrl: clean, pin: manualPinDraft.isEmpty ? nil : manualPinDraft)
                                }
                            } label: {
                                Text("Connect Desktop")
                                    .font(.system(size: 13, weight: .bold))
                                    .foregroundColor(.black)
                                    .frame(maxWidth: .infinity)
                                    .padding(.vertical, 10)
                                    .background(accent)
                                    .clipShape(Capsule())
                            }
                            .buttonStyle(.plain)
                        }
                        .padding(12)
                        .obsidianCard(cornerRadius: 14, fill: app.accentTheme.cardColor)
                    }
                }
            }
            .padding(20)
        }
        .background(app.accentTheme.backgroundColor.ignoresSafeArea())
        .preferredColorScheme(.dark)
        .presentationDetents([.medium, .large])
        .onAppear {
            if app.castDevices.isEmpty && !app.isDiscoveringCast {
                app.discoverCastDevices()
            }
        }
    }

    @ViewBuilder
    private func graphicEqSheet(accent: Color) -> some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 14) {
                HStack {
                    VStack(alignment: .leading, spacing: 2) {
                        Text("10-Band Graphic EQ")
                            .font(.system(size: 20, weight: .bold))
                            .foregroundColor(.white)
                        Text("DSP-processed · Non-Bit-Perfect")
                            .font(.system(size: 12))
                            .foregroundColor(.orange)
                    }
                    Spacer()
                    Toggle("", isOn: Binding(get: { app.eqEnabled }, set: { app.setEqEnabled($0) }))
                        .labelsHidden()
                        .tint(accent)
                }

                LazyVGrid(columns: [GridItem(.flexible()), GridItem(.flexible()), GridItem(.flexible())], spacing: 8) {
                    ForEach(app.eqCatalog.presets) { preset in
                        let selected = app.activeEqPresetId == preset.id
                        Button {
                            app.selectEqPreset(preset)
                        } label: {
                            Text(preset.name)
                                .font(.system(size: 11, weight: .bold))
                                .foregroundColor(selected ? .black : .white)
                                .lineLimit(1)
                                .frame(maxWidth: .infinity)
                                .padding(.vertical, 8)
                                .background(selected ? accent : app.accentTheme.cardColor)
                                .clipShape(Capsule())
                        }
                        .buttonStyle(.plain)
                    }
                }

                VStack(spacing: 8) {
                    ForEach(app.eqCatalog.bands) { band in
                        let val = band.index < app.customEqGainsDb.count ? app.customEqGainsDb[band.index] : 0
                        HStack(spacing: 10) {
                            Text(band.label)
                                .font(.system(size: 11, weight: .semibold))
                                .foregroundColor(.gray)
                                .frame(width: 38, alignment: .leading)
                            Slider(
                                value: Binding(
                                    get: { Double(val) },
                                    set: { app.setEqBandGain(index: band.index, gainDb: Float($0)) }
                                ),
                                in: -12...12
                            )
                            .tint(accent)
                            Text(String(format: "%+.1f", val))
                                .font(.system(size: 11, weight: .medium).monospacedDigit())
                                .foregroundColor(accent)
                                .frame(width: 40, alignment: .trailing)
                        }
                    }
                }
                .padding(14)
                .obsidianCard(cornerRadius: 18, fill: app.accentTheme.cardColor)
            }
            .padding(20)
        }
        .background(app.accentTheme.backgroundColor.ignoresSafeArea())
        .preferredColorScheme(.dark)
    }

    @ViewBuilder
    private func signalPathSheet(accent: Color) -> some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 12) {
                Text("Honest Signal Path Inspector")
                    .font(.system(size: 20, weight: .bold))
                    .foregroundColor(.white)

                if let sp = app.signalPath {
                    VStack(alignment: .leading, spacing: 6) {
                        Text(sp.verdictTitle)
                            .font(.system(size: 16, weight: .bold))
                            .foregroundColor(sp.isBitPerfect ? .green : .orange)
                        Text(sp.verdictDetail)
                            .font(.system(size: 13))
                            .foregroundColor(.gray)
                        Text("Bit-Perfect: \(sp.isBitPerfect ? "Verified Exclusive" : "NO — iOS CoreAudio AVAudioSession Mixer")")
                            .font(.system(size: 12, weight: .bold))
                            .foregroundColor(.white)
                    }
                    .padding(16)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .obsidianCard(cornerRadius: 18, highlight: sp.isBitPerfect ? .green : .orange, fill: app.accentTheme.cardColor)

                    ForEach(Array(sp.stages.enumerated()), id: \.offset) { idx, stage in
                        HStack(spacing: 12) {
                            Text("\(idx + 1)")
                                .font(.system(size: 12, weight: .bold))
                                .foregroundColor(stage.altersSignal ? .orange : accent)
                                .frame(width: 28, height: 28)
                                .background((stage.altersSignal ? Color.orange : accent).opacity(0.18))
                                .clipShape(Circle())
                            VStack(alignment: .leading, spacing: 2) {
                                Text(stage.title)
                                    .font(.system(size: 14, weight: .semibold))
                                    .foregroundColor(.white)
                                Text(stage.detail)
                                    .font(.system(size: 12))
                                    .foregroundColor(stage.altersSignal ? .orange : .gray)
                            }
                        }
                        .padding(12)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .obsidianCard(cornerRadius: 14, fill: app.accentTheme.cardColor)
                    }
                } else {
                    Text("Play a track to inspect the active audio signal path.")
                        .foregroundColor(.gray)
                }
            }
            .padding(20)
        }
        .background(app.accentTheme.backgroundColor.ignoresSafeArea())
        .preferredColorScheme(.dark)
    }

    @ViewBuilder
    private func speedSheet(accent: Color) -> some View {
        VStack(alignment: .leading, spacing: 14) {
            Text("Playback Speed")
                .font(.system(size: 20, weight: .bold))
                .foregroundColor(.white)
            HStack(spacing: 8) {
                ForEach([Float(0.5), 0.75, 1.0, 1.25, 1.5, 2.0], id: \.self) { spd in
                    let selected = abs(app.playbackSpeed - spd) < 0.01
                    Button {
                        app.setPlaybackSpeed(spd)
                        activeSubSheet = nil
                    } label: {
                        Text(String(format: "%.2g×", spd))
                            .font(.system(size: 12, weight: .bold))
                            .foregroundColor(selected ? .black : .white)
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 12)
                            .background(selected ? accent : app.accentTheme.cardColor)
                            .cornerRadius(12)
                    }
                    .buttonStyle(.plain)
                }
            }
            Spacer()
        }
        .padding(20)
        .background(app.accentTheme.backgroundColor.ignoresSafeArea())
        .preferredColorScheme(.dark)
        .presentationDetents([.height(190)])
    }

    @ViewBuilder
    private func sleepTimerSheet(accent: Color) -> some View {
        let timerOptions: [(label: String, mins: Int?)] = [
            ("Off", nil), ("15m", 15), ("30m", 30), ("60m", 60)
        ]
        VStack(alignment: .leading, spacing: 12) {
            Text("Sleep Timer")
                .font(.system(size: 20, weight: .bold))
                .foregroundColor(.white)
            if let rem = app.sleepTimerRemainingSec {
                Text("Active: \(rem / 60)m \(rem % 60)s remaining")
                    .font(.system(size: 13))
                    .foregroundColor(.cyan)
            } else {
                Text("Timer Off")
                    .font(.system(size: 13))
                    .foregroundColor(.gray)
            }
            HStack(spacing: 10) {
                ForEach(timerOptions, id: \.label) { opt in
                    let selected = (opt.mins == nil && app.sleepTimerRemainingSec == nil)
                    Button {
                        app.setSleepTimerMinutes(opt.mins)
                        activeSubSheet = nil
                    } label: {
                        Text(opt.label)
                            .font(.system(size: 13, weight: .bold))
                            .foregroundColor(selected ? .black : .white)
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 12)
                            .background(selected ? accent : app.accentTheme.cardColor)
                            .cornerRadius(12)
                    }
                    .buttonStyle(.plain)
                }
            }
            Spacer()
        }
        .padding(20)
        .background(app.accentTheme.backgroundColor.ignoresSafeArea())
        .preferredColorScheme(.dark)
        .presentationDetents([.height(210)])
    }
}

private struct OnlineLyricsSearchSheetView: View {
    @EnvironmentObject var app: AppState
    @Environment(\.dismiss) private var dismiss
    let track: Track
    let accent: Color

    @State private var titleQuery: String = ""
    @State private var artistQuery: String = ""
    @State private var results: [LyricsSearchCandidate] = []
    @State private var searching: Bool = false

    var body: some View {
        NavigationView {
            VStack(spacing: 10) {
                TextField("Title", text: $titleQuery)
                    .textFieldStyle(.roundedBorder)
                TextField("Artist", text: $artistQuery)
                    .textFieldStyle(.roundedBorder)
                Button {
                    runSearch()
                } label: {
                    Text("Search")
                        .font(.system(size: 14, weight: .bold))
                        .foregroundColor(.black)
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 10)
                        .background(accent)
                        .clipShape(Capsule())
                }
                .buttonStyle(.plain)

                if searching {
                    Spacer()
                    ProgressView().tint(accent)
                    Spacer()
                } else {
                    List(results) { cand in
                        Button {
                            app.applyLyricsCandidate(for: track, candidate: cand)
                            dismiss()
                        } label: {
                            HStack {
                                VStack(alignment: .leading, spacing: 2) {
                                    Text(cand.title)
                                        .font(.system(size: 14, weight: .semibold))
                                        .foregroundColor(.white)
                                        .lineLimit(1)
                                    Text("\(cand.artist) · \(cand.album)")
                                        .font(.system(size: 12))
                                        .foregroundColor(.gray)
                                        .lineLimit(1)
                                }
                                Spacer()
                                Text(cand.synced ? "SYNCED" : "PLAIN")
                                    .font(.system(size: 10, weight: .bold, design: .monospaced))
                                    .foregroundColor(cand.synced ? accent : .gray)
                            }
                        }
                    }
                    .listStyle(.plain)
                }
            }
            .padding(16)
            .navigationTitle("Search online lyrics")
            .navigationBarTitleDisplayMode(.inline)
            .onAppear {
                titleQuery = track.title
                artistQuery = track.artist
                runSearch()
            }
        }
        .preferredColorScheme(.dark)
        .presentationDetents([.medium, .large])
    }

    private func runSearch() {
        searching = true
        app.searchLyricsOnline(query: "\(artistQuery) \(titleQuery)", artist: artistQuery, title: titleQuery) { list in
            results = list
            searching = false
        }
    }
}

// MARK: - Clock-isolated leaf views (prevent 4Hz position ticks from re-evaluating root/sheet bodies)

private struct MiniPlayerProgressBar: View {
    @EnvironmentObject private var clock: PlaybackClock
    let accent: Color

    var body: some View {
        let progress = clock.durationMs > 0
            ? min(1.0, max(0.0, Double(clock.positionMs) / Double(clock.durationMs)))
            : 0.0
        GeometryReader { geo in
            ZStack(alignment: .leading) {
                Color.white.opacity(0.06)
                accent.frame(width: geo.size.width * progress)
            }
        }
    }
}

private struct CachedFullCoverImageView: View {
    let urlString: String
    let width: CGFloat
    let height: CGFloat
    var maxDim: CGFloat? = nil

    @State private var loadedImage: UIImage? = nil
    @State private var loadedForKey: String? = nil

    private var cacheKey: String {
        maxDim.map { "\(Int($0)):\(urlString)" } ?? urlString
    }

    private func cachedHit() -> UIImage? {
        if let maxDim {
            return LokalImageCache.shared.downsampledImage(for: urlString, maxDim: maxDim)
        }
        return LokalImageCache.shared.image(for: urlString)
    }

    var body: some View {
        let displayed = cachedHit() ?? (loadedForKey == cacheKey ? loadedImage : nil)
        Group {
            if let uiImg = displayed {
                Image(uiImage: uiImg)
                    .resizable()
                    .scaledToFill()
            } else {
                Color.clear
            }
        }
        .frame(width: width, height: height)
        .clipped()
        .onAppear { load() }
        .onChange(of: cacheKey) { _ in load() }
    }

    private func load() {
        let key = cacheKey
        if let hit = cachedHit() {
            loadedImage = hit
            loadedForKey = key
            return
        }
        let targetUrl = urlString
        if let maxDim {
            LokalImageCache.shared.loadDownsampled(urlString: targetUrl, maxDim: maxDim) { img in
                guard cacheKey == key else { return }
                loadedImage = img
                loadedForKey = img == nil ? nil : key
            }
        } else {
            LokalImageCache.shared.load(urlString: targetUrl) { img in
                guard cacheKey == key else { return }
                loadedImage = img
                loadedForKey = img == nil ? nil : key
            }
        }
    }
}

private struct PlayerTimelineView: View {
    @EnvironmentObject private var app: AppState
    @EnvironmentObject private var clock: PlaybackClock
    let accent: Color

    @State private var isDraggingSlider = false
    @State private var dragFraction: Double = 0

    var body: some View {
        let dur = max(1, clock.durationMs)
        let currentFrac = isDraggingSlider
            ? dragFraction
            : min(1.0, max(0.0, Double(clock.positionMs) / Double(dur)))
        let elapsedMs = Int64(currentFrac * Double(dur))

        VStack(spacing: 6) {
            // Fixed-height custom scrubber so tapping/dragging NEVER shifts UI elements
            GeometryReader { geo in
                let w = max(1, geo.size.width)
                let thumb: CGFloat = isDraggingSlider ? 13 : 10
                ZStack(alignment: .leading) {
                    Capsule()
                        .fill(Color.white.opacity(0.24))
                        .frame(height: 3)
                    Capsule()
                        .fill(Color.white)
                        .frame(width: w * currentFrac, height: 3)
                    Circle()
                        .fill(Color.white)
                        .frame(width: thumb, height: thumb)
                        .offset(x: max(0, (w - thumb) * currentFrac))
                }
                .frame(height: 30)
                .contentShape(Rectangle())
                .gesture(
                    DragGesture(minimumDistance: 0)
                        .onChanged { value in
                            let frac = max(0.0, min(1.0, Double(value.location.x / w)))
                            isDraggingSlider = true
                            dragFraction = frac
                        }
                        .onEnded { value in
                            let frac = max(0.0, min(1.0, Double(value.location.x / w)))
                            app.seek(to: Int64(frac * Double(dur)))
                            isDraggingSlider = false
                        }
                )
            }
            .frame(height: 30)

            HStack {
                Text(formatTimeMs(elapsedMs))
                    .font(.system(size: 12, weight: .medium).monospacedDigit())
                    .foregroundColor(Color.white.opacity(0.68))
                Spacer()
                Text("-\(formatTimeMs(max(0, clock.durationMs - elapsedMs)))")
                    .font(.system(size: 12, weight: .medium).monospacedDigit())
                    .foregroundColor(Color.white.opacity(0.68))
            }
        }
    }
}

private struct SpaceSeekSliderView: View {
    @EnvironmentObject private var app: AppState
    @EnvironmentObject private var clock: PlaybackClock

    var body: some View {
        let dur = max(1.0, Double(clock.durationMs))
        Slider(
            value: Binding(
                get: { max(0.0, min(1.0, Double(clock.positionMs) / dur)) },
                set: { app.seek(to: Int64($0 * dur)) }
            )
        )
        .tint(.white)
    }
}

private struct SpaceLyricsStageView: View {
    @EnvironmentObject private var app: AppState
    @EnvironmentObject private var clock: PlaybackClock
    let grouped: [(origIdx: Int, lead: LyricsLine, standaloneBg: LyricsLine?)]
    let reduceMotion: Bool

    var body: some View {
        let rawActiveIdx = clock.activeLyricLineIndex ?? 0
        let displayActiveIdx: Int = {
            var best = 0
            for (i, item) in grouped.enumerated() {
                if item.origIdx <= rawActiveIdx { best = i }
            }
            return best
        }()
        let activeEntry = grouped.indices.contains(displayActiveIdx) ? grouped[displayActiveIdx] : nil
        let nextLine = (displayActiveIdx + 1 < grouped.count) ? grouped[displayActiveIdx + 1].lead : nil

        if let entry = activeEntry {
            let activeLine = entry.lead
            let bgText = (activeLine.backgroundText?.isEmpty == false) ? activeLine.backgroundText : entry.standaloneBg?.text
            let bgWords = !activeLine.backgroundWords.isEmpty ? activeLine.backgroundWords : (entry.standaloneBg?.words ?? [])

            TimelineView(.animation(minimumInterval: nil, paused: !app.isPlaying || reduceMotion)) { timeline in
                let vsyncPos = extrapolatedPositionMs(
                    baseMs: clock.positionMs,
                    anchorDate: clock.positionAnchorDate,
                    isPlaying: app.isPlaying,
                    speed: app.playbackSpeed,
                    now: timeline.date
                )
                VStack(spacing: 10) {
                    if activeLine.isGap {
                        let breakEnd = activeLine.endMs ?? nextLine?.startMs ?? (activeLine.startMs + 4000)
                        let exitLeadMs: Int64 = nextLine == nil ? 50 : 340
                        LyricBreakDotsView(
                            startMs: activeLine.startMs,
                            endMs: max(activeLine.startMs + 200, breakEnd - exitLeadMs),
                            positionMs: vsyncPos,
                            dotDiameter: 18,
                            centered: true,
                            calm: reduceMotion,
                            tint: .white
                        )
                    } else {
                        LyricMotionLineView(
                            line: activeLine,
                            positionMs: vsyncPos,
                            fontSize: 32,
                            fontWeight: .bold,
                            sungColor: .white,
                            unsungColor: Color.white.opacity(0.36),
                            alignment: .center,
                            timing: true,
                            reduceMotion: reduceMotion
                        )
                        .shadow(color: Color.white.opacity(0.38), radius: 18)
                        .padding(.horizontal, 24)
                    }

                    if !activeLine.isGap, let bgText, !bgText.isEmpty {
                        if !bgWords.isEmpty {
                            LyricMotionLineView(
                                line: LyricsLine(
                                    startMs: bgWords.first?.startMs ?? activeLine.startMs,
                                    endMs: bgWords.last?.endMs,
                                    text: bgText,
                                    words: bgWords,
                                    isBacking: true,
                                    translation: nil,
                                    romanization: nil
                                ),
                                positionMs: vsyncPos,
                                fontSize: 17,
                                fontWeight: .medium,
                                sungColor: Color.white.opacity(0.88),
                                unsungColor: Color.white.opacity(0.36),
                                alignment: .center,
                                timing: true,
                                reduceMotion: reduceMotion
                            )
                            .italic()
                            .padding(.horizontal, 28)
                        } else {
                            Text(bgText)
                                .font(.system(size: 17, weight: .medium))
                                .italic()
                                .foregroundColor(Color.white.opacity(0.84))
                                .multilineTextAlignment(.center)
                                .padding(.horizontal, 28)
                        }
                    }

                    if app.showLyricsTranslation, let tr = activeLine.translation, !tr.isEmpty {
                        Text(tr)
                            .font(.system(size: 17, weight: .medium))
                            .foregroundColor(Color.white.opacity(0.78))
                            .multilineTextAlignment(.center)
                            .padding(.horizontal, 24)
                    }
                    if app.showLyricsRomanization, let rm = activeLine.romanization, !rm.isEmpty {
                        Text(rm)
                            .font(.system(size: 14, design: .monospaced))
                            .foregroundColor(Color.white.opacity(0.64))
                            .multilineTextAlignment(.center)
                            .padding(.horizontal, 24)
                    }

                    if let nextLine, !nextLine.isGap {
                        Text(nextLine.text)
                            .font(.system(size: 19, weight: .semibold))
                            .foregroundColor(Color.white.opacity(0.38))
                            .multilineTextAlignment(.center)
                            .lineLimit(2)
                            .padding(.horizontal, 28)
                            .padding(.top, 4)
                    }
                }
            }
            .id(displayActiveIdx)
            .transition(.opacity.combined(with: .offset(y: 12)))
            .animation(reduceMotion ? nil : .easeOut(duration: 0.28), value: displayActiveIdx)
        }
    }
}

private struct ShareCardStageView: View {
    @EnvironmentObject private var app: AppState
    @EnvironmentObject private var clock: PlaybackClock
    let track: Track
    let accent: Color

    var body: some View {
        let quote = app.lyricsDocument?.lines.first(where: { $0.startMs <= clock.positionMs })?.text ?? "\(track.title) — \(track.album)"
        VStack(spacing: 16) {
            VStack(alignment: .leading, spacing: 14) {
                HStack(spacing: 12) {
                    TrackArtworkView(urlString: track.artworkUri, size: 50, cornerRadius: 10, accent: accent, seed: track.album)
                    VStack(alignment: .leading, spacing: 2) {
                        Text(track.title)
                            .font(.system(size: 16, weight: .bold))
                            .foregroundColor(.white)
                            .lineLimit(1)
                        Text(track.artist)
                            .font(.system(size: 13))
                            .foregroundColor(Color.white.opacity(0.70))
                            .lineLimit(1)
                    }
                }
                Text("“\(quote)”")
                    .font(.system(size: 20, weight: .bold))
                    .foregroundColor(.white)
                Divider().background(Color.white.opacity(0.14))
                HStack {
                    Text("LOKAL STUDIO")
                        .font(.system(size: 10, weight: .heavy, design: .monospaced))
                        .foregroundColor(Color.white.opacity(0.55))
                    Spacer()
                    Text(track.qualityTier.uppercased())
                        .font(.system(size: 10, weight: .bold, design: .monospaced))
                        .foregroundColor(Color.white.opacity(0.55))
                }
            }
            .padding(18)
            .background(Color.white.opacity(0.08))
            .overlay(RoundedRectangle(cornerRadius: 22).stroke(Color.white.opacity(0.16), lineWidth: 1))
            .clipShape(RoundedRectangle(cornerRadius: 22))
            .padding(.horizontal, 22)

            Button {
                UIPasteboard.general.string = "“\(quote)” — \(track.title) by \(track.artist) (via Lokal)"
                UIImpactFeedbackGenerator(style: .light).impactOccurred()
            } label: {
                Text("Copy Share Card Quote")
                    .font(.system(size: 14, weight: .bold))
                    .foregroundColor(.black)
                    .padding(.horizontal, 24)
                    .padding(.vertical, 12)
                    .background(accent)
                    .clipShape(Capsule())
            }
            .buttonStyle(.plain)
            Spacer()
        }
        .padding(.top, 18)
    }
}

private struct KaraokeSyncedLyricsScrollView: View {
    @EnvironmentObject private var app: AppState
    @EnvironmentObject private var clock: PlaybackClock
    let doc: LyricsDocument
    let grouped: [(origIdx: Int, lead: LyricsLine, standaloneBg: LyricsLine?)]
    let lyricSungColor: Color
    let reduceMotion: Bool
    @Binding var autoFollowLyrics: Bool
    @Binding var lyricsResumeToken: UUID

    var body: some View {
        let rawActiveIdx = clock.activeLyricLineIndex ?? -1
        let activeDisplayIdx: Int = {
            if let last = grouped.last, last.origIdx == doc.lines.count, last.lead.isGap, clock.positionMs >= last.lead.startMs {
                return grouped.count - 1
            }
            guard rawActiveIdx >= 0 else { return -1 }
            var best = 0
            for (i, item) in grouped.enumerated() {
                if item.origIdx <= rawActiveIdx { best = i }
            }
            return best
        }()
        let desktopCurve: Animation = .timingCurve(0.41, 0.0, 0.12, 0.99, duration: 0.42)
        let isBrowsing = !autoFollowLyrics

        ScrollViewReader { proxy in
            ScrollView(showsIndicators: false) {
                LazyVStack(alignment: .leading, spacing: 20) {
                    ForEach(Array(grouped.enumerated()), id: \.offset) { displayIdx, entry in
                        let line = entry.lead
                        let standaloneBg = entry.standaloneBg
                        let bgText = (line.backgroundText?.isEmpty == false) ? line.backgroundText : standaloneBg?.text
                        let bgWords = !line.backgroundWords.isEmpty ? line.backgroundWords : (standaloneBg?.words ?? [])
                        let d = activeDisplayIdx >= 0 ? abs(displayIdx - activeDisplayIdx) : displayIdx
                        let isCurrent = displayIdx == activeDisplayIdx

                        if line.isGap {
                            let isOutro = displayIdx == grouped.count - 1 && !grouped.dropFirst(displayIdx + 1).contains(where: { !$0.lead.isGap })
                            let nextSungStart = grouped.dropFirst(displayIdx + 1).first(where: { !$0.lead.isGap })?.lead.startMs
                            let breakEnd = line.endMs ?? nextSungStart ?? (line.startMs + 4000)
                            let exitLeadMs: Int64 = isOutro ? 50 : 340
                            let dotsEndMs = max(line.startMs + 200, breakEnd - exitLeadMs)

                            HStack {
                                if isCurrent {
                                    TimelineView(.animation(minimumInterval: nil, paused: !app.isPlaying || reduceMotion)) { timeline in
                                        let vsyncPos = extrapolatedPositionMs(
                                            baseMs: clock.positionMs,
                                            anchorDate: clock.positionAnchorDate,
                                            isPlaying: app.isPlaying,
                                            speed: app.playbackSpeed,
                                            now: timeline.date
                                        )
                                        LyricBreakDotsView(
                                            startMs: line.startMs,
                                            endMs: dotsEndMs,
                                            positionMs: vsyncPos,
                                            dotDiameter: 14,
                                            centered: false,
                                            calm: reduceMotion,
                                            tint: .white
                                        )
                                    }
                                }
                                Spacer()
                            }
                            .frame(height: isCurrent ? 42 : 0)
                            .opacity(isCurrent ? 1 : 0)
                            .clipped()
                            .animation(reduceMotion ? nil : desktopCurve, value: isCurrent)
                            .id(displayIdx)
                        } else {
                            let op: Double = isBrowsing ? 0.82 : (d == 0 ? 1.0 : (d == 1 ? 0.62 : (d == 2 ? 0.50 : (d == 3 ? 0.42 : 0.34))))
                            let sc: CGFloat = (isCurrent || isBrowsing) ? 1.0 : 0.965
                            let blurR: CGFloat = (isBrowsing || reduceMotion) ? 0 : (d == 0 ? 0 : (d == 1 ? 0.7 : (d == 2 ? 1.1 : (d == 3 ? 1.6 : 2.2))))

                            VStack(alignment: .leading, spacing: 5) {
                                if isCurrent && (!line.words.isEmpty || !bgWords.isEmpty) {
                                    TimelineView(.animation(minimumInterval: nil, paused: !app.isPlaying || reduceMotion)) { timeline in
                                        let vsyncPos = extrapolatedPositionMs(
                                            baseMs: clock.positionMs,
                                            anchorDate: clock.positionAnchorDate,
                                            isPlaying: app.isPlaying,
                                            speed: app.playbackSpeed,
                                            now: timeline.date
                                        )
                                        VStack(alignment: .leading, spacing: 5) {
                                            if !line.words.isEmpty {
                                                LyricMotionLineView(
                                                    line: line,
                                                    positionMs: vsyncPos,
                                                    fontSize: 28,
                                                    fontWeight: .heavy,
                                                    sungColor: lyricSungColor,
                                                    unsungColor: Color.white.opacity(0.42),
                                                    alignment: .leading,
                                                    timing: true,
                                                    reduceMotion: reduceMotion
                                                )
                                                .shadow(color: lyricSungColor.opacity(0.38), radius: 14)
                                            } else {
                                                Text(line.text)
                                                    .font(.system(size: 28, weight: .heavy))
                                                    .foregroundColor(lyricSungColor)
                                                    .shadow(color: lyricSungColor.opacity(0.34), radius: 12)
                                            }
                                            if let bgText, !bgText.isEmpty {
                                                if !bgWords.isEmpty {
                                                    LyricMotionLineView(
                                                        line: LyricsLine(
                                                            startMs: bgWords.first?.startMs ?? line.startMs,
                                                            endMs: bgWords.last?.endMs,
                                                            text: bgText,
                                                            words: bgWords,
                                                            isBacking: true,
                                                            translation: nil,
                                                            romanization: nil
                                                        ),
                                                        positionMs: vsyncPos,
                                                        fontSize: 17,
                                                        fontWeight: .semibold,
                                                        sungColor: lyricSungColor,
                                                        unsungColor: Color.white.opacity(0.42),
                                                        alignment: .leading,
                                                        timing: true,
                                                        reduceMotion: reduceMotion
                                                    )
                                                    .italic()
                                                    .opacity(0.88)
                                                } else {
                                                    Text(bgText)
                                                        .font(.system(size: 17, weight: .semibold))
                                                        .italic()
                                                        .foregroundColor(lyricSungColor)
                                                        .opacity(0.88)
                                                }
                                            }
                                        }
                                    }
                                } else {
                                    Text(line.text)
                                        .font(.system(size: 28, weight: .heavy))
                                        .foregroundColor(isCurrent ? lyricSungColor : Color.white.opacity(0.88))
                                        .shadow(color: isCurrent ? lyricSungColor.opacity(0.34) : .clear, radius: 10)
                                    if let bgText, !bgText.isEmpty {
                                        Text(bgText)
                                            .font(.system(size: 17, weight: .semibold))
                                            .italic()
                                            .foregroundColor(isCurrent ? lyricSungColor : Color.white.opacity(0.88))
                                            .opacity(isCurrent ? 0.88 : 0.44)
                                            .offset(y: isCurrent ? 0 : 2)
                                    }
                                }
                                if app.showLyricsTranslation, let tr = line.translation, !tr.isEmpty {
                                    Text(tr)
                                        .font(.system(size: 16, weight: .semibold))
                                        .foregroundColor(Color.white.opacity(isCurrent ? 0.82 : 0.72))
                                }
                                if app.showLyricsRomanization, let rm = line.romanization, !rm.isEmpty {
                                    Text(rm)
                                        .font(.system(size: 13, design: .monospaced))
                                        .foregroundColor(Color.white.opacity(0.56))
                                }
                            }
                            .multilineTextAlignment(.leading)
                            .blur(radius: blurR)
                            .scaleEffect(sc, anchor: .leading)
                            .opacity(op)
                            .animation(reduceMotion ? nil : desktopCurve, value: activeDisplayIdx)
                            .animation(reduceMotion ? nil : desktopCurve, value: isBrowsing)
                            .id(displayIdx)
                            .onTapGesture {
                                autoFollowLyrics = true
                                app.seek(to: line.startMs)
                            }
                        }
                    }
                }
                .padding(.horizontal, 22)
                .padding(.top, 96)
                .padding(.bottom, 260)
            }
            .simultaneousGesture(
                DragGesture(minimumDistance: 6).onChanged { _ in
                    autoFollowLyrics = false
                    let tok = UUID()
                    lyricsResumeToken = tok
                    DispatchQueue.main.asyncAfter(deadline: .now() + 3.2) {
                        if lyricsResumeToken == tok { autoFollowLyrics = true }
                    }
                }
            )
            .mask(
                LinearGradient(
                    stops: [
                        .init(color: .clear, location: 0.00),
                        .init(color: .black, location: 0.07),
                        .init(color: .black, location: 0.90),
                        .init(color: .clear, location: 1.00)
                    ],
                    startPoint: .top,
                    endPoint: .bottom
                )
            )
            .onChange(of: clock.activeLyricLineIndex) { _ in
                if autoFollowLyrics && activeDisplayIdx >= 0 {
                    withAnimation(reduceMotion ? nil : .timingCurve(0.41, 0.0, 0.12, 0.99, duration: 0.56)) {
                        proxy.scrollTo(activeDisplayIdx, anchor: UnitPoint(x: 0, y: 0.26))
                    }
                }
            }
        }
    }
}
