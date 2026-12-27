import SwiftUI
import UniformTypeIdentifiers
import WebKit

struct SourcesAndAccountsView: View {
    @EnvironmentObject var app: AppState
    @Environment(\.dismiss) private var dismiss

    private enum SectionTab: String, CaseIterable, Identifiable {
        case accounts = "Accounts"
        case sources = "Sources"
        case servers = "Servers"
        case radio = "Radio"
        var id: String { rawValue }
    }

    @State private var activeTab: SectionTab = .accounts
    @State private var feedbackMessage: String? = nil
    @State private var feedbackIsError: Bool = false

    // Accounts drafts
    @State private var showYtmSignIn: Bool = false
    @State private var lbToken: String = ""
    @State private var lbBusy: Bool = false
    @State private var lfApiKey: String = ""
    @State private var lfSecret: String = ""
    @State private var lfBusy: Bool = false
    @State private var lfPendingAuth: Bool = false
    @State private var spCookie: String = ""
    @State private var spUsername: String = ""

    // Sources drafts
    @State private var kouzuKey: String = ""
    @State private var kouzuUsage: String? = nil
    @State private var addonUrl: String = ""
    @State private var addonKey: String = ""

    // Servers drafts
    @State private var srvProtocol: String = "subsonic"
    @State private var srvLabel: String = ""
    @State private var srvUrl: String = ""
    @State private var srvUser: String = ""
    @State private var srvPass: String = ""
    @State private var busyServerId: String? = nil

    // Radio draft
    @State private var radioQuery: String = ""

    // Transfer Accounts & Keys drafts
    @State private var showBundleImporter: Bool = false
    @State private var showPasteBundle: Bool = false
    @State private var pasteBundleDraft: String = ""

    var body: some View {
        let accent = app.accentTheme.primaryColor

        NavigationView {
            ScrollView(showsIndicators: false) {
                VStack(alignment: .leading, spacing: 16) {
                    Picker("Section", selection: $activeTab) {
                        ForEach(SectionTab.allCases) { tab in
                            Text(tab.rawValue).tag(tab)
                        }
                    }
                    .pickerStyle(.segmented)

                    if let msg = feedbackMessage {
                        Text(msg)
                            .font(.system(size: 12, weight: .medium))
                            .foregroundColor(feedbackIsError ? .red : accent)
                            .padding(10)
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .background((feedbackIsError ? Color.red : accent).opacity(0.12))
                            .cornerRadius(12)
                    }

                    switch activeTab {
                    case .accounts:
                        accountsSection(accent: accent)
                    case .sources:
                        sourcesSection(accent: accent)
                    case .servers:
                        serversSection(accent: accent)
                    case .radio:
                        radioSection(accent: accent)
                    }
                }
                .padding(.horizontal, 16)
                .padding(.top, 12)
                .padding(.bottom, 40)
            }
            .background(app.accentTheme.backgroundColor.ignoresSafeArea())
            .navigationTitle("Accounts & Sources")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .navigationBarTrailing) {
                    Button("Done") { dismiss() }
                        .foregroundColor(accent)
                }
            }
        }
        .preferredColorScheme(.dark)
        .sheet(isPresented: $showYtmSignIn) {
            YouTubeMusicWebViewSheet(
                accent: accent,
                onCaptured: { cookiesJson, visitorData, clientVersion, username in
                    showYtmSignIn = false
                    app.saveYtmSession(cookiesJson: cookiesJson, visitorData: visitorData, clientVersion: clientVersion, username: username) { res in
                        switch res {
                        case .success:
                            showNotice("Signed in to YouTube Music", isError: false)
                        case .failure(let err):
                            showNotice(err.localizedDescription, isError: true)
                        }
                    }
                }
            )
            .preferredColorScheme(.dark)
        }
        .fileImporter(isPresented: $showBundleImporter, allowedContentTypes: [.json, .plainText]) { result in
            if case .success(let url) = result {
                let accessed = url.startAccessingSecurityScopedResource()
                defer { if accessed { url.stopAccessingSecurityScopedResource() } }
                if let data = try? Data(contentsOf: url), let json = String(data: data, encoding: .utf8) {
                    app.importAccountsBundle(json) { res in
                        switch res {
                        case .success(let r):
                            showNotice(r.imported.isEmpty ? "No non-empty credentials found." : "Imported: \(r.imported.joined(separator: ", "))", isError: false)
                        case .failure(let err):
                            showNotice(err.localizedDescription, isError: true)
                        }
                    }
                } else {
                    showNotice("Could not read selected file.", isError: true)
                }
            }
        }
        .sheet(isPresented: $showPasteBundle) {
            NavigationView {
                VStack(spacing: 12) {
                    TextEditor(text: $pasteBundleDraft)
                        .font(.system(size: 12, design: .monospaced))
                        .padding(8)
                        .background(Color.white.opacity(0.06))
                        .cornerRadius(12)
                    Spacer()
                }
                .padding(16)
                .background(app.accentTheme.backgroundColor.ignoresSafeArea())
                .navigationTitle("Paste Accounts JSON")
                .navigationBarTitleDisplayMode(.inline)
                .toolbar {
                    ToolbarItem(placement: .navigationBarLeading) {
                        Button("Cancel") { showPasteBundle = false }
                    }
                    ToolbarItem(placement: .navigationBarTrailing) {
                        Button("Import") {
                            let json = pasteBundleDraft
                            pasteBundleDraft = ""
                            showPasteBundle = false
                            app.importAccountsBundle(json) { res in
                                switch res {
                                case .success(let r):
                                    showNotice(r.imported.isEmpty ? "No non-empty credentials found." : "Imported: \(r.imported.joined(separator: ", "))", isError: false)
                                case .failure(let err):
                                    showNotice(err.localizedDescription, isError: true)
                                }
                            }
                        }
                        .foregroundColor(accent)
                    }
                }
            }
            .preferredColorScheme(.dark)
        }
    }

    private func showNotice(_ text: String, isError: Bool) {
        feedbackMessage = text
        feedbackIsError = isError
    }

    // MARK: - Accounts

    @ViewBuilder
    private func accountsSection(accent: Color) -> some View {
        let acc = app.accountsStatus
        let cardFill = app.accentTheme.cardColor

        // YouTube Music
        VStack(alignment: .leading, spacing: 10) {
            HStack {
                VStack(alignment: .leading, spacing: 2) {
                    Text("YouTube Music")
                        .font(.system(size: 16, weight: .bold))
                        .foregroundColor(.white)
                    Text(acc.ytmConnected ? "Signed in\(acc.ytmUsername.isEmpty ? "" : " (\(acc.ytmUsername))")" : "Not signed in")
                        .font(.system(size: 12))
                        .foregroundColor(acc.ytmConnected ? accent : .gray)
                }
                Spacer()
                if acc.ytmConnected {
                    Button("Sign out") {
                        clearWebCookies()
                        app.disconnectYtm()
                        showNotice("Signed out of YouTube Music", isError: false)
                    }
                    .font(.system(size: 12, weight: .semibold))
                    .foregroundColor(.gray)
                }
            }
            if !acc.ytmConnected {
                Button {
                    showYtmSignIn = true
                } label: {
                    Label("Sign in with YouTube Music", systemImage: "person.crop.circle.badge.plus")
                        .font(.system(size: 13, weight: .bold))
                        .foregroundColor(Color(red: 0.04, green: 0.04, blue: 0.06))
                        .padding(.horizontal, 14)
                        .padding(.vertical, 9)
                        .background(accent)
                        .clipShape(Capsule())
                }
                .buttonStyle(.plain)
            }
        }
        .padding(16)
        .obsidianCard(cornerRadius: 20, fill: cardFill)

        // ListenBrainz
        VStack(alignment: .leading, spacing: 10) {
            HStack {
                VStack(alignment: .leading, spacing: 2) {
                    Text("ListenBrainz")
                        .font(.system(size: 16, weight: .bold))
                        .foregroundColor(.white)
                    Text(acc.listenbrainzConnected ? "Connected as \(acc.listenbrainzUsername.isEmpty ? "verified user" : acc.listenbrainzUsername)" : "Validate your user token to scrobble")
                        .font(.system(size: 12))
                        .foregroundColor(acc.listenbrainzConnected ? accent : .gray)
                }
                Spacer()
                if acc.listenbrainzConnected {
                    Button("Disconnect") {
                        app.disconnectListenBrainz()
                        showNotice("Disconnected ListenBrainz", isError: false)
                    }
                    .font(.system(size: 12, weight: .semibold))
                    .foregroundColor(.gray)
                }
            }
            if !acc.listenbrainzConnected {
                SecureField("ListenBrainz user token", text: $lbToken)
                    .textFieldStyle(.roundedBorder)
                HStack(spacing: 10) {
                    Button {
                        lbBusy = true
                        app.connectListenBrainz(token: lbToken.trimmingCharacters(in: .whitespaces)) { res in
                            lbBusy = false
                            switch res {
                            case .success(let user):
                                lbToken = ""
                                showNotice("Connected ListenBrainz (\(user))", isError: false)
                            case .failure(let err):
                                showNotice(err.localizedDescription, isError: true)
                            }
                        }
                    } label: {
                        Text(lbBusy ? "Validating…" : "Validate & Connect")
                            .font(.system(size: 13, weight: .bold))
                            .foregroundColor(Color(red: 0.04, green: 0.04, blue: 0.06))
                            .padding(.horizontal, 14)
                            .padding(.vertical, 8)
                            .background(accent)
                            .clipShape(Capsule())
                    }
                    .disabled(lbBusy || lbToken.trimmingCharacters(in: .whitespaces).isEmpty)
                    .buttonStyle(.plain)

                    Button("Get Token") {
                        if let url = URL(string: "https://listenbrainz.org/settings/") {
                            UIApplication.shared.open(url)
                        }
                    }
                    .font(.system(size: 12, weight: .semibold))
                    .foregroundColor(accent)
                }
            }
        }
        .padding(16)
        .obsidianCard(cornerRadius: 20, fill: cardFill)

        // Last.fm
        VStack(alignment: .leading, spacing: 10) {
            HStack {
                VStack(alignment: .leading, spacing: 2) {
                    Text("Last.fm Scrobbling")
                        .font(.system(size: 16, weight: .bold))
                        .foregroundColor(.white)
                    Text(
                        acc.lastfmConnected
                            ? "Connected as \(acc.lastfmUsername.isEmpty ? "verified user" : acc.lastfmUsername)"
                            : (acc.lastfmHasApiKeys ? "API keys saved · Authorize in Safari" : "Enter API key & shared secret")
                    )
                    .font(.system(size: 12))
                    .foregroundColor(acc.lastfmConnected ? accent : .gray)
                }
                Spacer()
                if acc.lastfmConnected {
                    Button("Disconnect") {
                        lfPendingAuth = false
                        app.disconnectLastFm()
                        showNotice("Disconnected Last.fm", isError: false)
                    }
                    .font(.system(size: 12, weight: .semibold))
                    .foregroundColor(.gray)
                }
            }
            if !acc.lastfmConnected {
                TextField(acc.lastfmHasApiKeys ? "Replace API key" : "Last.fm API key", text: $lfApiKey)
                    .textFieldStyle(.roundedBorder)
                SecureField(acc.lastfmHasApiKeys ? "Replace shared secret" : "Last.fm shared secret", text: $lfSecret)
                    .textFieldStyle(.roundedBorder)
                HStack(spacing: 8) {
                    Button("Save Keys") {
                        lfBusy = true
                        app.saveLastFmKeys(apiKey: lfApiKey.trimmingCharacters(in: .whitespaces), sharedSecret: lfSecret.trimmingCharacters(in: .whitespaces)) { res in
                            lfBusy = false
                            switch res {
                            case .success:
                                lfApiKey = ""; lfSecret = ""
                                showNotice("Saved Last.fm API keys", isError: false)
                            case .failure(let err):
                                showNotice(err.localizedDescription, isError: true)
                            }
                        }
                    }
                    .disabled(lfBusy || lfApiKey.isEmpty || lfSecret.isEmpty)
                    .font(.system(size: 12, weight: .semibold))
                    .foregroundColor(.white)

                    Button("Authorize") {
                        lfBusy = true
                        app.requestLastFmAuth { res in
                            lfBusy = false
                            switch res {
                            case .success(let authUrl):
                                lfPendingAuth = true
                                if let url = URL(string: authUrl) {
                                    UIApplication.shared.open(url)
                                }
                            case .failure(let err):
                                showNotice(err.localizedDescription, isError: true)
                            }
                        }
                    }
                    .disabled(lfBusy || !acc.lastfmHasApiKeys)
                    .font(.system(size: 12, weight: .bold))
                    .foregroundColor(accent)

                    if lfPendingAuth || acc.lastfmHasApiKeys {
                        Button("Complete") {
                            lfBusy = true
                            app.completeLastFmAuth { res in
                                lfBusy = false
                                switch res {
                                case .success(let user):
                                    lfPendingAuth = false
                                    showNotice("Connected Last.fm (\(user))", isError: false)
                                case .failure(let err):
                                    showNotice(err.localizedDescription, isError: true)
                                }
                            }
                        }
                        .disabled(lfBusy)
                        .font(.system(size: 12, weight: .semibold))
                        .foregroundColor(.white)
                    }
                }
            }
        }
        .padding(16)
        .obsidianCard(cornerRadius: 20, fill: cardFill)

        // Spotify
        VStack(alignment: .leading, spacing: 10) {
            HStack {
                VStack(alignment: .leading, spacing: 2) {
                    Text("Spotify")
                        .font(.system(size: 16, weight: .bold))
                        .foregroundColor(.white)
                    Text(acc.spotifyConnected ? "Session saved\(acc.spotifyUsername.isEmpty ? "" : " (\(acc.spotifyUsername))")" : "Paste your sp_dc cookie")
                        .font(.system(size: 12))
                        .foregroundColor(acc.spotifyConnected ? accent : .gray)
                }
                Spacer()
                if acc.spotifyConnected {
                    Button("Disconnect") {
                        app.disconnectSpotify()
                        showNotice("Disconnected Spotify", isError: false)
                    }
                    .font(.system(size: 12, weight: .semibold))
                    .foregroundColor(.gray)
                }
            }
            if !acc.spotifyConnected {
                SecureField("Spotify sp_dc cookie", text: $spCookie)
                    .textFieldStyle(.roundedBorder)
                TextField("Display name (optional)", text: $spUsername)
                    .textFieldStyle(.roundedBorder)
                Button("Save Session") {
                    app.saveSpotifySession(
                        cookie: spCookie.trimmingCharacters(in: .whitespaces),
                        username: spUsername.trimmingCharacters(in: .whitespaces).isEmpty ? nil : spUsername.trimmingCharacters(in: .whitespaces)
                    ) { res in
                        switch res {
                        case .success:
                            spCookie = ""; spUsername = ""
                            showNotice("Spotify session saved", isError: false)
                        case .failure(let err):
                            showNotice(err.localizedDescription, isError: true)
                        }
                    }
                }
                .disabled(spCookie.trimmingCharacters(in: .whitespaces).isEmpty)
                .font(.system(size: 13, weight: .bold))
                .foregroundColor(Color(red: 0.04, green: 0.04, blue: 0.06))
                .padding(.horizontal, 14)
                .padding(.vertical, 8)
                .background(accent)
                .clipShape(Capsule())
                .buttonStyle(.plain)
            }
            Toggle("Auto-update imported playlists", isOn: Binding(
                get: { acc.spotifyAutoUpdatePlaylists },
                set: { app.updateSpotifyFlags(autoUpdatePlaylists: $0) }
            ))
            .tint(accent)
            .font(.system(size: 13))
            .foregroundColor(.white)

            Toggle("Sync liked tracks", isOn: Binding(
                get: { acc.spotifySyncLikes },
                set: { app.updateSpotifyFlags(syncLikes: $0) }
            ))
            .tint(accent)
            .font(.system(size: 13))
            .foregroundColor(.white)
        }
        .padding(16)
        .obsidianCard(cornerRadius: 20, fill: cardFill)

        // Transfer Accounts & Keys (Flutter ↔ Native)
        VStack(alignment: .leading, spacing: 10) {
            Text("Transfer Accounts & Keys (Flutter ↔ Native)")
                .font(.system(size: 16, weight: .bold))
                .foregroundColor(.white)
            Text("Import ListenBrainz, Last.fm, Spotify, YouTube Music, Kouzu, HTTP add-ons and server credentials from the Flutter app export, or copy a bundle from Native.")
                .font(.system(size: 12))
                .foregroundColor(.gray)
            HStack(spacing: 8) {
                Button {
                    showBundleImporter = true
                } label: {
                    Label("Import File", systemImage: "doc.badge.plus")
                        .font(.system(size: 12, weight: .bold))
                        .foregroundColor(Color(red: 0.04, green: 0.04, blue: 0.06))
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 9)
                        .background(accent)
                        .clipShape(Capsule())
                }
                .buttonStyle(.plain)

                Button {
                    showPasteBundle = true
                } label: {
                    Label("Paste JSON", systemImage: "doc.on.clipboard")
                        .font(.system(size: 12, weight: .semibold))
                        .foregroundColor(.white)
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 9)
                        .background(Color.white.opacity(0.08))
                        .clipShape(Capsule())
                }
                .buttonStyle(.plain)
            }
            Button {
                app.exportAccountsBundle { res in
                    switch res {
                    case .success(let json):
                        UIPasteboard.general.string = json
                        showNotice("Copied accounts & keys JSON to clipboard.", isError: false)
                    case .failure(let err):
                        showNotice(err.localizedDescription, isError: true)
                    }
                }
            } label: {
                Label("Copy Export JSON", systemImage: "square.on.square")
                    .font(.system(size: 12, weight: .semibold))
                    .foregroundColor(.white)
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 8)
                    .background(Color.white.opacity(0.08))
                    .clipShape(Capsule())
            }
            .buttonStyle(.plain)
        }
        .padding(16)
        .obsidianCard(cornerRadius: 20, fill: cardFill)
    }

    // MARK: - Sources & HTTP Add-ons

    @ViewBuilder
    private func sourcesSection(accent: Color) -> some View {
        let cfg = app.onlineSourceConfig
        let cardFill = app.accentTheme.cardColor

        VStack(alignment: .leading, spacing: 10) {
            Toggle(isOn: Binding(
                get: { cfg.kouzuEnabled },
                set: { app.updateOnlineSources(kouzuEnabled: $0) }
            )) {
                VStack(alignment: .leading, spacing: 2) {
                    Text("Kouzu (Muzo Data)")
                        .font(.system(size: 16, weight: .bold))
                        .foregroundColor(.white)
                    Text(cfg.kouzuHasKey ? "API key saved · Bearer auth sent on stream" : "Requires API key")
                        .font(.system(size: 12))
                        .foregroundColor(.gray)
                }
            }
            .disabled(!cfg.kouzuHasKey)
            .tint(accent)

            SecureField(cfg.kouzuHasKey ? "Replace key (blank to clear)" : "Kouzu API key", text: $kouzuKey)
                .textFieldStyle(.roundedBorder)

            HStack(spacing: 10) {
                Button(kouzuKey.isEmpty && cfg.kouzuHasKey ? "Clear Key" : "Save Key") {
                    app.setKouzuKey(kouzuKey.trimmingCharacters(in: .whitespaces)) { res in
                        switch res {
                        case .success(let hasKey):
                            kouzuKey = ""
                            kouzuUsage = nil
                            showNotice(hasKey ? "Kouzu key saved" : "Kouzu key cleared", isError: false)
                        case .failure(let err):
                            showNotice(err.localizedDescription, isError: true)
                        }
                    }
                }
                .font(.system(size: 12, weight: .bold))
                .foregroundColor(accent)

                if cfg.kouzuHasKey {
                    Button("Check Usage") {
                        app.checkKouzuUsage { res in
                            switch res {
                            case .success(let text): kouzuUsage = text
                            case .failure(let err): kouzuUsage = err.localizedDescription
                            }
                        }
                    }
                    .font(.system(size: 12, weight: .semibold))
                    .foregroundColor(.white)
                }
            }
            if let usage = kouzuUsage {
                Text(usage)
                    .font(.system(size: 12))
                    .foregroundColor(accent)
            }
        }
        .padding(16)
        .obsidianCard(cornerRadius: 20, fill: cardFill)

        VStack(alignment: .leading, spacing: 10) {
            Text("Built-in Sources")
                .font(.system(size: 16, weight: .bold))
                .foregroundColor(.white)
            Toggle("Monochrome (Lossless · may gate with 401)", isOn: Binding(
                get: { cfg.monochromeEnabled },
                set: { app.updateOnlineSources(monochromeEnabled: $0) }
            ))
            .tint(accent).foregroundColor(.white).font(.system(size: 13))
            Toggle("SoundCloud", isOn: Binding(
                get: { cfg.soundcloudEnabled },
                set: { app.updateOnlineSources(soundcloudEnabled: $0) }
            ))
            .tint(accent).foregroundColor(.white).font(.system(size: 13))
            Toggle("YouTube Music Catalogue", isOn: Binding(
                get: { cfg.ytmCatalogueEnabled },
                set: { app.updateOnlineSources(ytmCatalogueEnabled: $0) }
            ))
            .tint(accent).foregroundColor(.white).font(.system(size: 13))
        }
        .padding(16)
        .obsidianCard(cornerRadius: 20, fill: cardFill)

        VStack(alignment: .leading, spacing: 8) {
            Text("Source Priority")
                .font(.system(size: 16, weight: .bold))
                .foregroundColor(.white)
            ForEach(Array(cfg.sourcePriority.enumerated()), id: \.offset) { idx, srcId in
                HStack {
                    Text("\(idx + 1). \(sourceLabel(srcId))")
                        .font(.system(size: 13, weight: .medium))
                        .foregroundColor(.white)
                    Spacer()
                    Button {
                        guard idx > 0 else { return }
                        var next = cfg.sourcePriority
                        next.swapAt(idx - 1, idx)
                        app.updateOnlineSources(sourcePriority: next)
                    } label: {
                        Image(systemName: "arrow.up")
                            .foregroundColor(idx > 0 ? accent : .gray.opacity(0.4))
                    }
                    .disabled(idx == 0)
                    Button {
                        guard idx < cfg.sourcePriority.count - 1 else { return }
                        var next = cfg.sourcePriority
                        next.swapAt(idx, idx + 1)
                        app.updateOnlineSources(sourcePriority: next)
                    } label: {
                        Image(systemName: "arrow.down")
                            .foregroundColor(idx < cfg.sourcePriority.count - 1 ? accent : .gray.opacity(0.4))
                    }
                    .disabled(idx == cfg.sourcePriority.count - 1)
                }
                .padding(.vertical, 4)
            }
        }
        .padding(16)
        .obsidianCard(cornerRadius: 20, fill: cardFill)

        VStack(alignment: .leading, spacing: 10) {
            Text("HTTP Music Add-ons")
                .font(.system(size: 16, weight: .bold))
                .foregroundColor(.white)
            Text("Note: Sandboxed JS Mornye add-ons (.sflx) are currently Android-only.")
                .font(.system(size: 11))
                .foregroundColor(.gray)
            TextField("HTTPS add-on URL", text: $addonUrl)
                .textFieldStyle(.roundedBorder)
            SecureField("Optional HMAC signing key", text: $addonKey)
                .textFieldStyle(.roundedBorder)
            Button("Verify & Add") {
                app.addHttpAddon(url: addonUrl.trimmingCharacters(in: .whitespaces), signingKey: addonKey.trimmingCharacters(in: .whitespaces)) { res in
                    switch res {
                    case .success(let addon):
                        addonUrl = ""; addonKey = ""
                        showNotice("Added \(addon.label)", isError: false)
                    case .failure(let err):
                        showNotice(err.localizedDescription, isError: true)
                    }
                }
            }
            .disabled(!addonUrl.trimmingCharacters(in: .whitespaces).hasPrefix("https://"))
            .font(.system(size: 12, weight: .bold))
            .foregroundColor(accent)

            ForEach(app.httpAddons) { addon in
                HStack {
                    VStack(alignment: .leading, spacing: 2) {
                        Text(addon.label).font(.system(size: 13, weight: .semibold)).foregroundColor(.white)
                        Text(addon.endpoint).font(.system(size: 11)).foregroundColor(.gray).lineLimit(1)
                    }
                    Spacer()
                    Toggle("", isOn: Binding(
                        get: { addon.enabled },
                        set: { app.toggleHttpAddon(id: addon.id, enabled: $0) }
                    ))
                    .labelsHidden()
                    .tint(accent)
                    Button {
                        app.deleteHttpAddon(id: addon.id)
                    } label: {
                        Image(systemName: "trash").foregroundColor(.red)
                    }
                }
                .padding(.vertical, 4)
            }
        }
        .padding(16)
        .obsidianCard(cornerRadius: 20, fill: cardFill)
    }

    // MARK: - Network Servers

    @ViewBuilder
    private func serversSection(accent: Color) -> some View {
        let cardFill = app.accentTheme.cardColor

        VStack(alignment: .leading, spacing: 10) {
            Text("Add Network Music Server")
                .font(.system(size: 16, weight: .bold))
                .foregroundColor(.white)
            Picker("Protocol", selection: $srvProtocol) {
                Text("Subsonic").tag("subsonic")
                Text("Jellyfin").tag("jellyfin")
                Text("WebDAV").tag("webdav")
            }
            .pickerStyle(.segmented)
            TextField("Server label", text: $srvLabel).textFieldStyle(.roundedBorder)
            TextField("Base URL (https://…)", text: $srvUrl).textFieldStyle(.roundedBorder)
            TextField(srvProtocol == "jellyfin" ? "User ID (optional)" : "Username", text: $srvUser).textFieldStyle(.roundedBorder)
            SecureField(srvProtocol == "jellyfin" ? "API Key / Access Token" : "Password", text: $srvPass).textFieldStyle(.roundedBorder)
            Button("Save Server") {
                app.saveNetworkServer(
                    label: srvLabel.trimmingCharacters(in: .whitespaces),
                    protocolName: srvProtocol,
                    baseUrl: srvUrl.trimmingCharacters(in: .whitespaces),
                    username: srvUser.trimmingCharacters(in: .whitespaces),
                    password: srvPass
                ) { res in
                    switch res {
                    case .success(let srv):
                        srvLabel = ""; srvUrl = ""; srvUser = ""; srvPass = ""
                        showNotice("Saved \(srv.label)", isError: false)
                    case .failure(let err):
                        showNotice(err.localizedDescription, isError: true)
                    }
                }
            }
            .disabled(srvLabel.isEmpty || srvUrl.isEmpty)
            .font(.system(size: 13, weight: .bold))
            .foregroundColor(Color(red: 0.04, green: 0.04, blue: 0.06))
            .padding(.horizontal, 14)
            .padding(.vertical, 8)
            .background(accent)
            .clipShape(Capsule())
            .buttonStyle(.plain)
        }
        .padding(16)
        .obsidianCard(cornerRadius: 20, fill: cardFill)

        ForEach(app.networkServers) { srv in
            let busy = busyServerId == srv.id
            VStack(alignment: .leading, spacing: 8) {
                HStack {
                    Text(srv.label).font(.system(size: 15, weight: .bold)).foregroundColor(.white)
                    Spacer()
                    Text(srv.protocolName.uppercased()).font(.system(size: 10, weight: .heavy)).foregroundColor(accent)
                }
                Text("\(srv.baseUrl) · \(srv.trackCount) synced tracks")
                    .font(.system(size: 11))
                    .foregroundColor(.gray)
                    .lineLimit(1)
                HStack(spacing: 12) {
                    Button("Test") {
                        busyServerId = srv.id
                        app.testNetworkServer(id: srv.id) { res in
                            busyServerId = nil
                            switch res {
                            case .success(let ok): showNotice(ok ? "\(srv.label): OK" : "\(srv.label): failed", isError: !ok)
                            case .failure(let err): showNotice(err.localizedDescription, isError: true)
                            }
                        }
                    }
                    .disabled(busy)
                    .font(.system(size: 12, weight: .semibold))
                    .foregroundColor(.white)

                    Button(busy ? "Syncing…" : "Sync") {
                        busyServerId = srv.id
                        app.syncNetworkServer(id: srv.id) { res in
                            busyServerId = nil
                            switch res {
                            case .success(let count): showNotice("Synced \(count) tracks from \(srv.label)", isError: false)
                            case .failure(let err): showNotice(err.localizedDescription, isError: true)
                            }
                        }
                    }
                    .disabled(busy)
                    .font(.system(size: 12, weight: .bold))
                    .foregroundColor(accent)

                    Spacer()
                    Button {
                        app.deleteNetworkServer(id: srv.id)
                    } label: {
                        Image(systemName: "trash").foregroundColor(.red)
                    }
                    .disabled(busy)
                }
            }
            .padding(16)
            .obsidianCard(cornerRadius: 20, fill: cardFill)
        }
    }

    // MARK: - Radio

    @ViewBuilder
    private func radioSection(accent: Color) -> some View {
        let cardFill = app.accentTheme.cardColor
        HStack(spacing: 8) {
            TextField("Search stations (jazz, ambient, flac…)", text: $radioQuery)
                .textFieldStyle(.roundedBorder)
            Button("Search") {
                app.searchRadio(query: radioQuery)
            }
            .disabled(app.radioLoading)
            .font(.system(size: 13, weight: .bold))
            .foregroundColor(accent)
        }

        if app.radioLoading {
            ProgressView().tint(accent).frame(maxWidth: .infinity)
        }

        ForEach(app.radioStations) { st in
            HStack(spacing: 12) {
                Image(systemName: "dot.radiowaves.left.and.right")
                    .foregroundColor(accent)
                VStack(alignment: .leading, spacing: 2) {
                    Text(st.name).font(.system(size: 14, weight: .semibold)).foregroundColor(.white).lineLimit(1)
                    Text([st.codec.uppercased(), st.bitrateKbps > 0 ? "\(st.bitrateKbps) kbps" : nil, st.country.isEmpty ? nil : st.country].compactMap { $0 }.joined(separator: " · "))
                        .font(.system(size: 11))
                        .foregroundColor(.gray)
                        .lineLimit(1)
                }
                Spacer()
                Image(systemName: "play.fill").foregroundColor(accent)
            }
            .padding(12)
            .obsidianCard(cornerRadius: 16, fill: cardFill)
            .onTapGesture {
                app.playRadioStation(st)
            }
        }
    }

    private func sourceLabel(_ id: String) -> String {
        switch id {
        case "kouzu": return "Kouzu (Muzo Data)"
        case "monochrome": return "Monochrome (Lossless)"
        case "soundcloud": return "SoundCloud"
        case "ytm": return "YouTube Music Catalogue"
        default: return id
        }
    }

    private func clearWebCookies() {
        let store = WKWebsiteDataStore.default().httpCookieStore
        store.getAllCookies { cookies in
            for cookie in cookies where cookie.domain.contains("youtube") || cookie.domain.contains("google") {
                store.delete(cookie)
            }
        }
    }
}

// MARK: - iOS 16+ WKWebView YouTube Music Sign-In Sheet

struct YouTubeMusicWebViewSheet: View {
    let accent: Color
    let onCaptured: (String, String?, String?, String) -> Void
    @Environment(\.dismiss) private var dismiss

    @State private var webView: WKWebView? = nil
    @State private var onMusicPage: Bool = false
    @State private var statusText: String? = nil
    @State private var capturing: Bool = false

    private let loginURL = URL(string: "https://accounts.google.com/ServiceLogin?ltmpl=music&service=youtube&passive=true&continue=https%3A%2F%2Fmusic.youtube.com%2F")!

    var body: some View {
        NavigationView {
            VStack(spacing: 0) {
                Text("If Google cannot use your passkey here, choose \"Try another way\" to use your password.")
                    .font(.system(size: 11))
                    .foregroundColor(Color.white.opacity(0.68))
                    .padding(.horizontal, 14)
                    .padding(.vertical, 8)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .background(Color.white.opacity(0.06))
                if let text = statusText {
                    Text(text)
                        .font(.system(size: 12))
                        .foregroundColor(.red)
                        .padding(8)
                }
                YtmWKWebViewContainer(
                    url: loginURL,
                    onWebViewReady: { wv in webView = wv },
                    onURLChanged: { current in
                        onMusicPage = current.hasPrefix("https://music.youtube.com")
                        if onMusicPage { statusText = nil }
                    }
                )
                HStack(spacing: 12) {
                    Text(onMusicPage ? "Choose your profile, then confirm." : "Sign in with Google to continue.")
                        .font(.system(size: 12))
                        .foregroundColor(Color.white.opacity(0.70))
                        .lineLimit(2)
                    Spacer()
                    Button {
                        captureSession()
                    } label: {
                        Text(capturing ? "Saving…" : "Use this account")
                            .font(.system(size: 13, weight: .bold))
                            .foregroundColor(.black)
                            .padding(.horizontal, 16)
                            .padding(.vertical, 9)
                            .background(onMusicPage && !capturing ? accent : Color.gray.opacity(0.45))
                            .clipShape(Capsule())
                    }
                    .disabled(!onMusicPage || capturing)
                    .buttonStyle(.plain)
                }
                .padding(.horizontal, 14)
                .padding(.vertical, 10)
                .background(Color.black.opacity(0.92))
            }
            .navigationTitle("YouTube Music Sign In")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .navigationBarLeading) {
                    Button("Cancel") { dismiss() }
                }
            }
        }
    }

    private func captureSession() {
        guard let wv = webView else { return }
        capturing = true
        statusText = nil
        let js = """
        (function() {
          try {
            if (!window.ytcfg || typeof window.ytcfg.get !== 'function') return null;
            return JSON.stringify({
              loggedIn: !!window.ytcfg.get('LOGGED_IN'),
              visitorData: String(window.ytcfg.get('VISITOR_DATA') || ''),
              clientVersion: String(window.ytcfg.get('INNERTUBE_CLIENT_VERSION') || '')
            });
          } catch (e) { return null; }
        })()
        """
        wv.evaluateJavaScript(js) { raw, _ in
            guard let jsonStr = raw as? String,
                  let data = jsonStr.data(using: .utf8),
                  let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
                  (obj["loggedIn"] as? Bool) == true else {
                capturing = false
                statusText = "Sign in to YouTube Music completely, then tap Use this account."
                return
            }
            let visitor = obj["visitorData"] as? String
            let clientVer = obj["clientVersion"] as? String
            wv.configuration.websiteDataStore.httpCookieStore.getAllCookies { cookies in
                var map: [String: String] = [:]
                for c in cookies where c.domain.contains("youtube") || c.domain.contains("google") {
                    map[c.name] = c.value
                }
                let hasSigning = !(map["SAPISID"] ?? "").isEmpty ||
                    !(map["__Secure-3PAPISID"] ?? "").isEmpty ||
                    !(map["__Secure-1PAPISID"] ?? "").isEmpty
                guard hasSigning,
                      let encoded = try? JSONSerialization.data(withJSONObject: map),
                      let cookiesJson = String(data: encoded, encoding: .utf8) else {
                    capturing = false
                    statusText = "Session is still missing Google signing cookies. Wait a second and retry."
                    return
                }
                onCaptured(cookiesJson, visitor, clientVer, "YouTube Music Account")
            }
        }
    }
}

private struct YtmWKWebViewContainer: UIViewRepresentable {
    let url: URL
    let onWebViewReady: (WKWebView) -> Void
    let onURLChanged: (String) -> Void

    func makeCoordinator() -> Coordinator {
        Coordinator(onURLChanged: onURLChanged)
    }

    func makeUIView(context: Context) -> WKWebView {
        let cfg = WKWebViewConfiguration()
        cfg.websiteDataStore = .default()
        let wv = WKWebView(frame: .zero, configuration: cfg)
        wv.navigationDelegate = context.coordinator
        wv.load(URLRequest(url: url))
        DispatchQueue.main.async {
            onWebViewReady(wv)
        }
        return wv
    }

    func updateUIView(_ uiView: WKWebView, context: Context) {}

    final class Coordinator: NSObject, WKNavigationDelegate {
        let onURLChanged: (String) -> Void
        init(onURLChanged: @escaping (String) -> Void) {
            self.onURLChanged = onURLChanged
        }
        func webView(_ webView: WKWebView, didFinish navigation: WKNavigation!) {
            onURLChanged(webView.url?.absoluteString ?? "")
        }
    }
}
