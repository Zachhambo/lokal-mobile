import AVFoundation
import Foundation
import MediaPlayer

final class AudioEngine: NSObject, AVPlayerItemMetadataOutputPushDelegate {
    private let player = AVPlayer()
    private var timeObserver: Any?
    private var endObserver: NSObjectProtocol?
    private var failObserver: NSObjectProtocol?
    private var statusObservation: NSKeyValueObservation?
    private var routeObserver: NSObjectProtocol?
    private var volumeObservation: NSKeyValueObservation?
    private var metadataOutput: AVPlayerItemMetadataOutput?
    private var volumeView: MPVolumeView?
    private var currentPlaybackSpeed: Float = 1.0

    var onPositionUpdate: ((Int64, Int64, Bool) -> Void)?
    var onTrackEnded: (() -> Void)?
    var onPlaybackError: ((String) -> Void)?
    var onRouteChanged: ((String, String) -> Void)?
    var onSystemVolumeChanged: ((Float) -> Void)?
    var onTimedMetadataTitle: ((String) -> Void)?
    var onRemoteNext: (() -> Void)?
    var onRemotePrevious: (() -> Void)?
    var onRemoteToggle: (() -> Void)?
    var onRemoteSeek: ((Int64) -> Void)?

    override init() {
        super.init()
        configureAudioSession()
        configureRemoteCommands()
        attachObservers()
    }

    deinit {
        if let observer = timeObserver {
            player.removeTimeObserver(observer)
        }
        if let endObs = endObserver {
            NotificationCenter.default.removeObserver(endObs)
        }
        if let failObs = failObserver {
            NotificationCenter.default.removeObserver(failObs)
        }
        statusObservation?.invalidate()
        if let routeObs = routeObserver {
            NotificationCenter.default.removeObserver(routeObs)
        }
        volumeObservation?.invalidate()
    }

    private func configureAudioSession() {
        do {
            let session = AVAudioSession.sharedInstance()
            try session.setCategory(.playback, mode: .default)
            try session.setActive(true)
        } catch {
            // Audio session activation may retry upon playback.
        }
    }

    /// Requests CoreAudio hardware sample-rate matching when a USB DAC is attached and speed == 1.0x.
    /// Honest note: CoreAudio always owns the graph on iOS, so this improves matching without claiming bit-perfect exclusivity.
    func applyPreferredSampleRateIfUsb(sampleRateHz: Int?) {
        let session = AVAudioSession.sharedInstance()
        let isUsb = session.currentRoute.outputs.contains { $0.portType == .usbAudio }
        guard isUsb, abs(currentPlaybackSpeed - 1.0) < 0.005, let hz = sampleRateHz, hz >= 44100 else {
            return
        }
        try? session.setPreferredSampleRate(Double(hz))
    }

    func actualOutputSampleRateHz() -> Double {
        AVAudioSession.sharedInstance().sampleRate
    }

    private func configureRemoteCommands() {
        let center = MPRemoteCommandCenter.shared()
        center.playCommand.isEnabled = true
        center.pauseCommand.isEnabled = true
        center.togglePlayPauseCommand.isEnabled = true
        center.nextTrackCommand.isEnabled = true
        center.previousTrackCommand.isEnabled = true
        center.changePlaybackPositionCommand.isEnabled = true

        center.playCommand.addTarget { [weak self] _ in
            self?.play()
            return .success
        }
        center.pauseCommand.addTarget { [weak self] _ in
            self?.pause()
            return .success
        }
        center.togglePlayPauseCommand.addTarget { [weak self] _ in
            self?.onRemoteToggle?()
            return .success
        }
        center.nextTrackCommand.addTarget { [weak self] _ in
            self?.onRemoteNext?()
            return .success
        }
        center.previousTrackCommand.addTarget { [weak self] _ in
            self?.onRemotePrevious?()
            return .success
        }
        center.changePlaybackPositionCommand.addTarget { [weak self] event in
            if let posEvent = event as? MPChangePlaybackPositionCommandEvent {
                self?.onRemoteSeek?(Int64(posEvent.positionTime * 1000.0))
                return .success
            }
            return .commandFailed
        }
    }

    private func attachObservers() {
        let interval = CMTime(seconds: 0.25, preferredTimescale: 600)
        timeObserver = player.addPeriodicTimeObserver(forInterval: interval, queue: .main) { [weak self] time in
            guard let self else { return }
            let posMs = Int64(max(0, time.seconds.isFinite ? time.seconds * 1000.0 : 0))
            let durSec = self.player.currentItem?.duration.seconds ?? 0
            let durMs = Int64(durSec.isFinite && durSec > 0 ? durSec * 1000.0 : 0)
            let isPlaying = self.player.timeControlStatus == .playing
                || self.player.timeControlStatus == .waitingToPlayAtSpecifiedRate
                || self.player.rate > 0
            self.onPositionUpdate?(posMs, durMs, isPlaying)
            self.updateNowPlayingElapsed(positionMs: posMs, durationMs: durMs, isPlaying: isPlaying)
        }

        endObserver = NotificationCenter.default.addObserver(
            forName: .AVPlayerItemDidPlayToEndTime,
            object: nil,
            queue: .main
        ) { [weak self] note in
            guard let self, note.object as? AVPlayerItem === self.player.currentItem else { return }
            self.onTrackEnded?()
        }

        failObserver = NotificationCenter.default.addObserver(
            forName: .AVPlayerItemFailedToPlayToEndTime,
            object: nil,
            queue: .main
        ) { [weak self] note in
            guard let self, note.object as? AVPlayerItem === self.player.currentItem else { return }
            let err = note.userInfo?[AVPlayerItemFailedToPlayToEndTimeErrorKey] as? Error
            self.onPlaybackError?("Playback failed: \(err?.localizedDescription ?? "stream error")")
        }

        routeObserver = NotificationCenter.default.addObserver(
            forName: AVAudioSession.routeChangeNotification,
            object: nil,
            queue: .main
        ) { [weak self] _ in
            guard let self else { return }
            let route = self.currentOutputRoute()
            self.onRouteChanged?(route.name, route.symbol)
        }

        volumeObservation = AVAudioSession.sharedInstance().observe(\.outputVolume, options: [.initial, .new]) { [weak self] session, _ in
            DispatchQueue.main.async {
                self?.onSystemVolumeChanged?(session.outputVolume)
            }
        }
    }

    func loadAndPlay(track: Track, startPositionMs: Int64 = 0, autoPlay: Bool = true) {
        guard let url = resolvePlayableURL(track.uri) else { return }
        configureAudioSession()
        let item: AVPlayerItem
        if !track.httpHeaders.isEmpty {
            let asset = AVURLAsset(url: url, options: ["AVURLAssetHTTPHeaderFieldsKey": track.httpHeaders])
            item = AVPlayerItem(asset: asset)
        } else {
            item = AVPlayerItem(url: url)
        }
        statusObservation?.invalidate()
        statusObservation = item.observe(\.status, options: [.new]) { [weak self] observed, _ in
            if observed.status == .failed {
                DispatchQueue.main.async {
                    let msg = observed.error?.localizedDescription ?? "Unsupported or unreachable audio stream"
                    self?.onPlaybackError?("Playback failed: \(msg)")
                }
            }
        }
        let metaOut = AVPlayerItemMetadataOutput(identifiers: nil)
        metaOut.setDelegate(self, queue: .main)
        item.add(metaOut)
        self.metadataOutput = metaOut
        player.replaceCurrentItem(with: item)
        if startPositionMs > 0 {
            let cm = CMTime(seconds: Double(startPositionMs) / 1000.0, preferredTimescale: 600)
            player.seek(to: cm, toleranceBefore: .zero, toleranceAfter: .zero)
        }
        updateNowPlayingMetadata(track: track, positionMs: startPositionMs, isPlaying: autoPlay)
        if autoPlay {
            player.playImmediately(atRate: currentPlaybackSpeed)
        } else {
            player.pause()
        }
    }

    func metadataOutput(
        _ output: AVPlayerItemMetadataOutput,
        didOutputTimedMetadataGroups groups: [AVTimedMetadataGroup],
        from track: AVPlayerItemTrack?
    ) {
        for group in groups {
            for item in group.items {
                if let raw = item.stringValue?.trimmingCharacters(in: .whitespacesAndNewlines), !raw.isEmpty {
                    onTimedMetadataTitle?(raw)
                    return
                }
            }
        }
    }

    func play() {
        configureAudioSession()
        player.playImmediately(atRate: currentPlaybackSpeed)
    }

    func pause() {
        player.pause()
    }

    func seek(to positionMs: Int64) {
        let cm = CMTime(seconds: Double(max(0, positionMs)) / 1000.0, preferredTimescale: 600)
        player.seek(to: cm, toleranceBefore: .zero, toleranceAfter: .zero)
    }

    func setPlaybackSpeed(_ speed: Float) {
        currentPlaybackSpeed = max(0.5, min(2.0, speed))
        if player.rate > 0 {
            player.rate = currentPlaybackSpeed
        }
    }

    func setPlayerVolume(_ value: Float) {
        let clamped = max(0.0, min(1.0, value))
        player.volume = clamped
        DispatchQueue.main.async { [weak self] in
            guard let self else { return }
            if self.volumeView == nil {
                self.volumeView = MPVolumeView(frame: .zero)
            }
            if let slider = self.volumeView?.subviews.first(where: { $0 is UISlider }) as? UISlider {
                slider.value = clamped
            }
        }
    }

    func playerVolume() -> Float {
        player.volume
    }

    func currentOutputRoute() -> (name: String, symbol: String) {
        let outputs = AVAudioSession.sharedInstance().currentRoute.outputs
        guard let first = outputs.first else {
            return ("Speaker", "speaker.wave.2.fill")
        }
        let portName = first.portName.trimmingCharacters(in: .whitespacesAndNewlines)
        let lower = portName.lowercased()
        switch first.portType {
        case .builtInSpeaker, .builtInReceiver:
            return ("Speaker", "speaker.wave.2.fill")
        case .airPlay:
            return (portName.isEmpty ? "AirPlay" : portName, "airplayaudio")
        case .bluetoothA2DP, .bluetoothHFP, .bluetoothLE:
            let symbol: String
            if lower.contains("airpod") {
                symbol = "airpodspro"
            } else if lower.contains("speaker") || lower.contains("soundbar") || lower.contains("homepod") || lower.contains("boom") || lower.contains("flip") {
                symbol = "hifispeaker.fill"
            } else {
                symbol = "headphones"
            }
            return (portName.isEmpty ? "Bluetooth" : portName, symbol)
        case .usbAudio:
            return (portName.isEmpty ? "USB DAC" : portName, "cable.connector")
        case .headphones:
            return (portName.isEmpty ? "Headphones" : portName, "headphones")
        default:
            return (portName.isEmpty ? "Speaker" : portName, "speaker.wave.2.fill")
        }
    }

    func currentOutputRouteName() -> String {
        currentOutputRoute().name
    }

    private func resolvePlayableURL(_ uri: String) -> URL? {
        if uri.hasPrefix("http://") || uri.hasPrefix("https://") || uri.hasPrefix("file://") {
            return URL(string: uri)
        }
        return URL(fileURLWithPath: uri)
    }

    func updateNowPlayingMetadata(track: Track, positionMs: Int64, isPlaying: Bool) {
        var info: [String: Any] = [
            MPMediaItemPropertyTitle: track.title,
            MPMediaItemPropertyArtist: track.artist,
            MPMediaItemPropertyAlbumTitle: track.album,
            MPMediaItemPropertyPlaybackDuration: Double(track.durationMs) / 1000.0,
            MPNowPlayingInfoPropertyElapsedPlaybackTime: Double(positionMs) / 1000.0,
            MPNowPlayingInfoPropertyPlaybackRate: isPlaying ? Double(currentPlaybackSpeed) : 0.0
        ]
        MPNowPlayingInfoCenter.default().nowPlayingInfo = info
    }

    private func updateNowPlayingElapsed(positionMs: Int64, durationMs: Int64, isPlaying: Bool) {
        guard var info = MPNowPlayingInfoCenter.default().nowPlayingInfo else { return }
        info[MPNowPlayingInfoPropertyElapsedPlaybackTime] = Double(positionMs) / 1000.0
        if durationMs > 0 {
            info[MPMediaItemPropertyPlaybackDuration] = Double(durationMs) / 1000.0
        }
        info[MPNowPlayingInfoPropertyPlaybackRate] = isPlaying ? Double(currentPlaybackSpeed) : 0.0
        MPNowPlayingInfoCenter.default().nowPlayingInfo = info
    }

    /// Scan local audio files in the app's Files-visible Documents directory.
    static func scanDocumentsDirectory() -> [[String: Any]] {
        let fm = FileManager.default
        guard let docs = fm.urls(for: .documentDirectory, in: .userDomainMask).first else {
            return []
        }
        let supportedExts: Set<String> = ["flac", "alac", "wav", "aiff", "aif", "m4a", "mp3", "aac", "ogg", "opus"]
        var tracks: [[String: Any]] = []

        if let enumerator = fm.enumerator(at: docs, includingPropertiesForKeys: [.isRegularFileKey]) {
            for case let fileURL as URL in enumerator {
                let ext = fileURL.pathExtension.lowercased()
                guard supportedExts.contains(ext) else { continue }
                let asset = AVURLAsset(url: fileURL)
                let durationSec = CMTimeGetSeconds(asset.duration)
                let durationMs = durationSec.isFinite && durationSec > 0 ? Int64(durationSec * 1000.0) : 0

                var title = fileURL.deletingPathExtension().lastPathComponent
                var artist = "Unknown Artist"
                var album = "Documents"

                for item in asset.commonMetadata {
                    if item.commonKey == .commonKeyTitle, let val = item.stringValue, !val.isEmpty {
                        title = val
                    } else if item.commonKey == .commonKeyArtist, let val = item.stringValue, !val.isEmpty {
                        artist = val
                    } else if item.commonKey == .commonKeyAlbumName, let val = item.stringValue, !val.isEmpty {
                        album = val
                    }
                }

                tracks.append([
                    "title": title,
                    "artist": artist,
                    "album": album,
                    "duration_ms": durationMs,
                    "uri": fileURL.absoluteString,
                    "codec": ext
                ])
            }
        }
        return tracks
    }

    static func copyImportedURLsToDocuments(_ urls: [URL]) -> Int {
        let fm = FileManager.default
        guard let docs = fm.urls(for: .documentDirectory, in: .userDomainMask).first else {
            return 0
        }
        var imported = 0
        for url in urls {
            let needsStop = url.startAccessingSecurityScopedResource()
            defer {
                if needsStop { url.stopAccessingSecurityScopedResource() }
            }
            let dest = docs.appendingPathComponent(url.lastPathComponent)
            do {
                if fm.fileExists(atPath: dest.path) {
                    try fm.removeItem(at: dest)
                }
                try fm.copyItem(at: url, to: dest)
                imported += 1
            } catch {
                // Skip unreadable file
            }
        }
        return imported
    }
}
