import SwiftUI
import UIKit

/// Strict 4pt / 8pt spacing scale mirrored 1:1 with Android `LokalSpace` (Apple HIG base).
enum LokalSpace {
    static let xxs: CGFloat = 4
    static let xs: CGFloat = 8
    static let sm: CGFloat = 12
    static let md: CGFloat = 16
    static let lg: CGFloat = 20
    static let xl: CGFloat = 24
    static let xxl: CGFloat = 32
    static let xxxl: CGFloat = 48
    static let screenHorizontal: CGFloat = 16
    static let screenHorizontalPad: CGFloat = 24
    static let cardPadding: CGFloat = 16
    static let sectionGap: CGFloat = 24
    static let touchTarget: CGFloat = 44
}

/// Unified corner-radius scale mirrored with Android `LokalRadius`.
enum LokalRadius {
    static let xs: CGFloat = 4
    static let sm: CGFloat = 8
    static let md: CGFloat = 12
    static let lg: CGFloat = 16
    static let xl: CGFloat = 20
    static let xxl: CGFloat = 24
    static let sheet: CGFloat = 28
}

/// Semantic Apple HIG typography styles with Dynamic Type scaling.
enum LokalTypography {
    static let largeTitle: Font = .system(.largeTitle, design: .default).weight(.bold)
    static let title1: Font = .system(.title, design: .default).weight(.bold)
    static let title2: Font = .system(.title2, design: .default).weight(.semibold)
    static let title3: Font = .system(.title3, design: .default).weight(.semibold)
    static let headline: Font = .headline
    static let body: Font = .body
    static let subheadline: Font = .subheadline
    static let footnote: Font = .footnote
    static let caption: Font = .caption.monospacedDigit()
}

/// Shared in-memory artwork cache so cover swiping renders adjacent covers synchronously on frame 0
/// with ZERO empty placeholder flashes.
final class LokalImageCache {
    static let shared = LokalImageCache()
    private let cache = NSCache<NSString, UIImage>()
    private let smallCache = NSCache<NSString, UIImage>()
    private var inFlight: [String: [(UIImage?) -> Void]] = [:]
    private let lock = NSLock()

    private init() {
        cache.countLimit = 120
        smallCache.countLimit = 80
    }

    func image(for urlString: String?) -> UIImage? {
        guard let urlString, !urlString.isEmpty else { return nil }
        return cache.object(forKey: urlString as NSString)
    }

    func downsampledImage(for urlString: String?, maxDim: CGFloat = 160) -> UIImage? {
        guard let urlString, !urlString.isEmpty else { return nil }
        let key = "\(Int(maxDim)):\(urlString)" as NSString
        if let hit = smallCache.object(forKey: key) { return hit }
        if let full = cache.object(forKey: urlString as NSString) {
            let scaled = Self.downsample(full, maxDim: maxDim)
            smallCache.setObject(scaled, forKey: key)
            return scaled
        }
        return nil
    }

    func loadDownsampled(urlString: String, maxDim: CGFloat = 160, completion: @escaping (UIImage?) -> Void) {
        let key = "\(Int(maxDim)):\(urlString)" as NSString
        if let hit = smallCache.object(forKey: key) {
            completion(hit)
            return
        }
        load(urlString: urlString) { [weak self] img in
            guard let img, let self else {
                completion(nil)
                return
            }
            DispatchQueue.global(qos: .userInitiated).async {
                let scaled = Self.downsample(img, maxDim: maxDim)
                self.smallCache.setObject(scaled, forKey: key)
                DispatchQueue.main.async {
                    completion(scaled)
                }
            }
        }
    }

    private static func downsample(_ image: UIImage, maxDim: CGFloat) -> UIImage {
        let size = image.size
        let longest = max(size.width, size.height)
        guard longest > maxDim, longest > 0 else { return image }
        let scale = maxDim / longest
        let target = CGSize(width: max(1, (size.width * scale).rounded()), height: max(1, (size.height * scale).rounded()))
        let fmt = UIGraphicsImageRendererFormat()
        fmt.scale = 1.0
        fmt.opaque = false
        return UIGraphicsImageRenderer(size: target, format: fmt).image { _ in
            image.draw(in: CGRect(origin: .zero, size: target))
        }
    }

    func load(urlString: String, completion: ((UIImage?) -> Void)? = nil) {
        if let hit = cache.object(forKey: urlString as NSString) {
            completion?(hit)
            return
        }

        lock.lock()
        if inFlight[urlString] != nil {
            if let completion {
                inFlight[urlString]?.append(completion)
            }
            lock.unlock()
            return
        }
        inFlight[urlString] = completion.map { [$0] } ?? []
        lock.unlock()

        func finish(_ img: UIImage?) {
            if let img {
                cache.setObject(img, forKey: urlString as NSString)
            }
            lock.lock()
            let callbacks = inFlight.removeValue(forKey: urlString) ?? []
            lock.unlock()
            DispatchQueue.main.async {
                for cb in callbacks {
                    cb(img)
                }
            }
        }

        // Local file path fast path (never send local paths through URLSession).
        if urlString.hasPrefix("file://") || urlString.hasPrefix("/") {
            let path: String
            if urlString.hasPrefix("file://"), let u = URL(string: urlString) {
                path = u.path
            } else {
                path = urlString
            }
            DispatchQueue.global(qos: .userInitiated).async {
                let img = UIImage(contentsOfFile: path)
                if img == nil {
                    DiagnosticsLogger.shared.log(
                        level: "WARN",
                        tag: "Artwork",
                        message: "Local cover decode failed: \(DiagnosticsLogger.shared.redactUri(urlString))"
                    )
                }
                finish(img)
            }
            return
        }

        guard let url = URL(string: urlString) else {
            DiagnosticsLogger.shared.log(
                level: "WARN",
                tag: "Artwork",
                message: "Invalid cover URL: \(DiagnosticsLogger.shared.redactUri(urlString))"
            )
            finish(nil)
            return
        }

        URLSession.shared.dataTask(with: url) { data, response, error in
            let img = data.flatMap { UIImage(data: $0) }
            if img == nil {
                let status = (response as? HTTPURLResponse)?.statusCode ?? 0
                let reason = error?.localizedDescription ?? "HTTP \(status) decode-failed"
                DiagnosticsLogger.shared.log(
                    level: "WARN",
                    tag: "Artwork",
                    message: "Cover load failed (\(reason)): \(DiagnosticsLogger.shared.redactUri(urlString))"
                )
            }
            finish(img)
        }.resume()
    }

    func prefetch(urls: [String?]) {
        for raw in urls {
            guard let s = raw, !s.isEmpty else { continue }
            load(urlString: s)
        }
    }
}

/// Deterministic rich saturated ambient color derived from a track or album seed string.
func ambientColorForSeed(_ seed: String?, fallback: Color) -> Color {
    guard let s = seed, !s.isEmpty else { return fallback }
    var hash: UInt64 = 2166136261
    for scalar in s.unicodeScalars {
        hash = (hash ^ UInt64(scalar.value)) &* 16777619
    }
    let hue = Double(hash % 360) / 360.0
    return Color(hue: hue, saturation: 0.72, brightness: 0.84)
}

/// Crisp solid Spatial Obsidian content card with subtle 1px top-edge light catch.
/// Keeps text and artwork razor-sharp (never muddy glass-on-glass).
struct ObsidianCardModifier: ViewModifier {
    var cornerRadius: CGFloat = 20
    var highlightColor: Color? = nil
    var cardFill: Color = Color(red: 0.075, green: 0.075, blue: 0.106)

    func body(content: Content) -> some View {
        content
            .background(
                RoundedRectangle(cornerRadius: cornerRadius, style: .continuous)
                    .fill(cardFill)
            )
            .overlay(
                RoundedRectangle(cornerRadius: cornerRadius, style: .continuous)
                    .stroke(
                        LinearGradient(
                            colors: [
                                (highlightColor ?? .white).opacity(highlightColor == nil ? 0.10 : 0.55),
                                Color.white.opacity(0.02)
                            ],
                            startPoint: .top,
                            endPoint: .bottom
                        ),
                        lineWidth: 1
                    )
            )
    }
}

/// Optical Clear Liquid Glass surface (iOS 26/27 Liquid Glass — NO heavy frost):
/// Transparent specular refractive container with crisp rim highlight and subtle sheen.
struct LiquidGlassModifier: ViewModifier {
    var cornerRadius: CGFloat = 28
    var highlightColor: Color? = nil

    func body(content: Content) -> some View {
        let shape = RoundedRectangle(cornerRadius: cornerRadius, style: .continuous)
        content
            .background(
                shape
                    .fill(
                        LinearGradient(
                            colors: [
                                Color.white.opacity(0.16),
                                Color(red: 0.06, green: 0.06, blue: 0.08).opacity(0.32),
                                Color.white.opacity(0.05)
                            ],
                            startPoint: .top,
                            endPoint: .bottom
                        )
                    )
            )
            .overlay(
                shape
                    .stroke(
                        LinearGradient(
                            colors: [
                                (highlightColor ?? .white).opacity(highlightColor == nil ? 0.38 : 0.68),
                                Color.white.opacity(0.10),
                                (highlightColor ?? .white).opacity(highlightColor == nil ? 0.20 : 0.26)
                            ],
                            startPoint: .top,
                            endPoint: .bottom
                        ),
                        lineWidth: 1
                    )
            )
    }
}

extension View {
    func obsidianCard(
        cornerRadius: CGFloat = 20,
        highlight: Color? = nil,
        fill: Color = Color(red: 0.075, green: 0.075, blue: 0.106)
    ) -> some View {
        modifier(ObsidianCardModifier(cornerRadius: cornerRadius, highlightColor: highlight, cardFill: fill))
    }

    func liquidGlass(cornerRadius: CGFloat = 28, highlight: Color? = nil) -> some View {
        modifier(LiquidGlassModifier(cornerRadius: cornerRadius, highlightColor: highlight))
    }

    func obsidianGlass(cornerRadius: CGFloat = 20, highlight: Color? = nil) -> some View {
        obsidianCard(cornerRadius: cornerRadius, highlight: highlight)
    }
}

struct QualityPillView: View {
    let tier: String
    let accent: Color

    var body: some View {
        let lower = tier.lowercased()
        let isHiRes = lower.contains("hi-res")
        let isLossless = lower.contains("lossless")
        let label = isHiRes ? "HI-RES" : (isLossless ? "LOSSLESS" : (lower.contains("high") ? "HIGH" : String(tier.uppercased().prefix(8))))
        let tint: Color = isHiRes
            ? Color(red: 1.0, green: 0.82, blue: 0.40)
            : (isLossless ? Color(red: 0.0, green: 0.90, blue: 1.0) : Color(red: 0.58, green: 0.60, blue: 0.68))

        Text(label)
            .font(.system(size: 9, weight: .heavy))
            .tracking(0.6)
            .foregroundColor(tint)
            .padding(.horizontal, 6)
            .padding(.vertical, 2)
            .background(tint.opacity(0.14))
            .overlay(RoundedRectangle(cornerRadius: 6, style: .continuous).stroke(tint.opacity(0.42), lineWidth: 0.75))
            .cornerRadius(6)
    }
}

struct TrackArtworkView: View {
    let urlString: String?
    let size: CGFloat
    var cornerRadius: CGFloat = 12
    let accent: Color
    var seed: String? = nil

    @State private var loadedImage: UIImage? = nil
    @State private var loadedForUrl: String? = nil

    var body: some View {
        let tint = ambientColorForSeed(seed, fallback: accent)
        let displayed = LokalImageCache.shared.image(for: urlString) ?? (loadedForUrl == urlString ? loadedImage : nil)
        ZStack {
            LinearGradient(
                colors: [tint.opacity(0.36), Color(red: 0.11, green: 0.11, blue: 0.17), Color(red: 0.06, green: 0.06, blue: 0.09)],
                startPoint: .topLeading,
                endPoint: .bottomTrailing
            )
            if let uiImg = displayed {
                Image(uiImage: uiImg)
                    .resizable()
                    .scaledToFill()
            } else {
                Image(systemName: "music.note")
                    .font(.system(size: size * 0.36, weight: .semibold))
                    .foregroundColor(tint.opacity(0.85))
            }
        }
        .frame(width: size, height: size)
        .clipShape(RoundedRectangle(cornerRadius: cornerRadius, style: .continuous))
        .overlay(
            RoundedRectangle(cornerRadius: cornerRadius, style: .continuous)
                .stroke(Color.white.opacity(0.11), lineWidth: 1)
        )
        .onAppear { loadArtwork(urlString) }
        .onChange(of: urlString) { newVal in loadArtwork(newVal) }
    }

    private func loadArtwork(_ raw: String?) {
        guard let s = raw, !s.isEmpty else {
            loadedImage = nil
            loadedForUrl = nil
            return
        }
        if let hit = LokalImageCache.shared.image(for: s) {
            loadedImage = hit
            loadedForUrl = s
            return
        }
        LokalImageCache.shared.load(urlString: s) { img in
            guard urlString == s else { return }
            loadedImage = img
            loadedForUrl = img == nil ? nil : s
        }
    }
}

/// Edge-to-edge continuous blurred album-cover backdrop with smooth crossfade on track change.
/// Uses a cached downsampled 160px texture + `.drawingGroup()` so blurs stay smooth at 120Hz.
struct FullBleedBlurredBackdropView: View {
    let urlString: String?
    let ambient: Color
    let background: Color
    let isPlaying: Bool

    @State private var activeUrl: String? = nil
    @State private var previousUrl: String? = nil

    var body: some View {
        GeometryReader { geo in
            ZStack {
                background

                if let prev = previousUrl, prev != activeUrl {
                    CachedBackdropImageView(urlString: prev, width: geo.size.width, height: geo.size.height, opacity: 0.56, maxDim: 160, blurRadius: 36, saturation: 1.32)
                }

                if let urlStr = activeUrl ?? urlString {
                    CachedBackdropImageView(urlString: urlStr, width: geo.size.width, height: geo.size.height, opacity: 0.60, maxDim: 160, blurRadius: 36, saturation: 1.32)
                        .id(urlStr)
                        .transition(.opacity)
                }

                // Seamless full-width color wash & obsidian vertical transition (constant on play/pause!)
                LinearGradient(
                    stops: [
                        .init(color: Color(red: 0.03, green: 0.03, blue: 0.05).opacity(0.42), location: 0.00),
                        .init(color: ambient.opacity(0.20), location: 0.28),
                        .init(color: Color(red: 0.04, green: 0.04, blue: 0.06).opacity(0.74), location: 0.62),
                        .init(color: background.opacity(0.97), location: 1.00)
                    ],
                    startPoint: .top,
                    endPoint: .bottom
                )
                .animation(.easeInOut(duration: 0.6), value: ambient)
            }
            .frame(width: geo.size.width, height: geo.size.height)
            .drawingGroup()
            .onAppear { activeUrl = urlString }
            .onChange(of: urlString) { newVal in
                previousUrl = activeUrl
                withAnimation(.easeInOut(duration: 0.6)) {
                    activeUrl = newVal
                }
            }
        }
        .ignoresSafeArea()
    }
}

/// Async cached image layer for large blurred/ambient backdrops (zero sync disk I/O in `body`).
struct CachedBackdropImageView: View {
    let urlString: String
    let width: CGFloat
    let height: CGFloat
    var opacity: Double = 1.0
    var maxDim: CGFloat = 160
    var blurRadius: CGFloat = 36
    var saturation: Double = 1.2

    @State private var loadedImage: UIImage? = nil
    @State private var loadedForUrl: String? = nil

    var body: some View {
        let displayed = LokalImageCache.shared.downsampledImage(for: urlString, maxDim: maxDim)
            ?? (loadedForUrl == urlString ? loadedImage : nil)
        Group {
            if let uiImg = displayed {
                Image(uiImage: uiImg)
                    .resizable()
                    .scaledToFill()
                    .frame(width: width * 1.18, height: height * 1.18)
                    .blur(radius: blurRadius)
                    .saturation(saturation)
                    .opacity(opacity)
            } else {
                Color.clear
            }
        }
        .frame(width: width, height: height)
        .clipped()
        .onAppear { fetch(urlString) }
        .onChange(of: urlString) { newVal in fetch(newVal) }
    }

    private func fetch(_ raw: String) {
        if let hit = LokalImageCache.shared.downsampledImage(for: raw, maxDim: maxDim) {
            loadedImage = hit
            loadedForUrl = raw
            return
        }
        LokalImageCache.shared.loadDownsampled(urlString: raw, maxDim: maxDim) { img in
            guard urlString == raw else { return }
            loadedImage = img
            loadedForUrl = img == nil ? nil : raw
        }
    }
}

/// Full-cover artwork container backed by `LokalImageCache` so swiping never flashes blank frames.
struct ResponsiveTrackArtworkView: View {
    let urlString: String?
    var cornerRadius: CGFloat = 22
    let accent: Color
    var seed: String? = nil
    var showBorder: Bool = true

    @State private var loadedImage: UIImage? = nil
    @State private var loadedForUrl: String? = nil

    var body: some View {
        let tint = ambientColorForSeed(seed, fallback: accent)
        let displayed = LokalImageCache.shared.image(for: urlString) ?? (loadedForUrl == urlString ? loadedImage : nil)
        ZStack {
            LinearGradient(
                colors: [tint.opacity(0.36), Color(red: 0.11, green: 0.11, blue: 0.17), Color(red: 0.06, green: 0.06, blue: 0.09)],
                startPoint: .topLeading,
                endPoint: .bottomTrailing
            )
            if let img = displayed {
                Image(uiImage: img)
                    .resizable()
                    .scaledToFill()
            } else {
                Image(systemName: "music.note")
                    .font(.system(size: 64, weight: .semibold))
                    .foregroundColor(tint.opacity(0.85))
            }
        }
        .aspectRatio(1, contentMode: .fit)
        .clipShape(RoundedRectangle(cornerRadius: cornerRadius, style: .continuous))
        .overlay(
            RoundedRectangle(cornerRadius: cornerRadius, style: .continuous)
                .stroke(Color.white.opacity(showBorder ? 0.12 : 0.0), lineWidth: 1)
        )
        .onAppear {
            loadArtwork(urlString)
        }
        .onChange(of: urlString) { newVal in
            loadArtwork(newVal)
        }
    }

    private func loadArtwork(_ raw: String?) {
        guard let s = raw, !s.isEmpty else {
            loadedImage = nil
            loadedForUrl = nil
            return
        }
        if let hit = LokalImageCache.shared.image(for: s) {
            loadedImage = hit
            loadedForUrl = s
            return
        }
        LokalImageCache.shared.load(urlString: s) { img in
            guard urlString == s else { return }
            loadedImage = img
            loadedForUrl = img == nil ? nil : s
        }
    }
}

struct TrackRowView: View {
    @EnvironmentObject private var app: AppState
    let track: Track
    let isActive: Bool
    let accent: Color
    let onTap: () -> Void
    let onLike: () -> Void
    let onPlayNext: () -> Void
    let onAddQueue: () -> Void
    var onViewAlbum: ((String) -> Void)? = nil

    @State private var swipeOffset: CGFloat = 0
    @State private var swipeArmed: Bool = false

    var body: some View {
        let invert = app.invertTrackSwipe
        let isRight = swipeOffset > 0
        let showQueueIcon = isRight ? invert : !invert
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

            rowContent
                .offset(x: swipeOffset)
                .highPriorityGesture(
                    DragGesture(minimumDistance: 18)
                        .onChanged { value in
                            guard abs(value.translation.width) > abs(value.translation.height) * 1.2 else { return }
                            let clamped = max(-108, min(108, value.translation.width))
                            swipeOffset = clamped
                            let past = abs(clamped) >= 72
                            if past != swipeArmed {
                                swipeArmed = past
                                if past { UIImpactFeedbackGenerator(style: .light).impactOccurred() }
                            }
                        }
                        .onEnded { value in
                            let dx = swipeOffset
                            let armed = swipeArmed
                            swipeArmed = false
                            withAnimation(.spring(response: 0.28, dampingFraction: 0.80)) {
                                swipeOffset = 0
                            }
                            if armed {
                                if dx > 0 {
                                    if invert { onAddQueue() } else { onPlayNext() }
                                } else {
                                    if invert { onPlayNext() } else { onAddQueue() }
                                }
                            }
                        }
                )
        }
        .clipShape(RoundedRectangle(cornerRadius: 15, style: .continuous))
    }

    private var rowContent: some View {
        HStack(spacing: 12) {
            ZStack {
                TrackArtworkView(
                    urlString: track.artworkUri,
                    size: 48,
                    cornerRadius: 11,
                    accent: accent,
                    seed: "\(track.artist):\(track.album)"
                )
                if isActive {
                    RoundedRectangle(cornerRadius: 11, style: .continuous)
                        .fill(Color.black.opacity(0.45))
                        .frame(width: 48, height: 48)
                    Image(systemName: "waveform")
                        .font(.system(size: 16, weight: .bold))
                        .foregroundColor(accent)
                }
            }

            VStack(alignment: .leading, spacing: 3) {
                Text(track.title)
                    .font(.system(size: 15, weight: .semibold))
                    .foregroundColor(isActive ? accent : .white)
                    .lineLimit(1)
                HStack(spacing: 6) {
                    QualityPillView(tier: track.qualityTier, accent: accent)
                    Text(subtitleText)
                        .font(.system(size: 12))
                        .foregroundColor(Color(red: 0.58, green: 0.60, blue: 0.68))
                        .lineLimit(1)
                }
            }

            Spacer()

            Button {
                withAnimation(.spring(response: 0.28, dampingFraction: 0.62)) {
                    onLike()
                }
            } label: {
                Image(systemName: track.liked ? "heart.fill" : "heart")
                    .font(.system(size: 16))
                    .foregroundColor(track.liked ? accent : Color(red: 0.55, green: 0.57, blue: 0.65))
                    .scaleEffect(track.liked ? 1.12 : 1.0)
            }
            .buttonStyle(.plain)
            .frame(minWidth: LokalSpace.touchTarget, minHeight: LokalSpace.touchTarget)
            .accessibilityLabel(track.liked ? "Unlike track" : "Like track")

            Menu {
                Button {
                    onPlayNext()
                } label: {
                    Label("Play Next", systemImage: "text.insert")
                }
                Button {
                    onAddQueue()
                } label: {
                    Label("Add to Queue", systemImage: "text.append")
                }
                if let viewAlbum = onViewAlbum, !track.album.isEmpty {
                    Button {
                        viewAlbum(track.album)
                    } label: {
                        Label("View Album", systemImage: "square.stack")
                    }
                }
            } label: {
                Image(systemName: "ellipsis")
                    .foregroundColor(Color(red: 0.55, green: 0.57, blue: 0.65))
                    .frame(width: LokalSpace.touchTarget, height: LokalSpace.touchTarget)
            }
            .accessibilityLabel("More actions for \(track.title)")
        }
        .padding(.horizontal, LokalSpace.sm)
        .padding(.vertical, LokalSpace.xs)
        .background(isActive ? accent.opacity(0.10) : Color.clear)
        .cornerRadius(15)
        .contentShape(Rectangle())
        .onTapGesture(perform: onTap)
    }

    private var subtitleText: String {
        var parts = [track.artist]
        if !track.album.isEmpty { parts.append(track.album) }
        if track.durationMs > 0 { parts.append(formatTimeMs(track.durationMs)) }
        return parts.joined(separator: " · ")
    }
}

/// Unified 44pt circular glass header button matching Flutter's `LokalGlassButton`.
struct LokalGlassCircleButton: View {
    let systemName: String
    var tint: Color = .white
    var size: CGFloat = 44
    var iconSize: CGFloat = 19
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            Image(systemName: systemName)
                .font(.system(size: iconSize, weight: .semibold))
                .foregroundColor(tint)
                .frame(width: size, height: size)
                .background(Color.white.opacity(0.08))
                .overlay(Circle().stroke(Color.white.opacity(0.14), lineWidth: 1))
                .clipShape(Circle())
        }
        .buttonStyle(.plain)
    }
}
