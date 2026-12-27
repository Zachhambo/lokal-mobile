package com.lokal.music.nativeapp.ui.screens

import com.lokal.music.nativeapp.ui.theme.LokalType
import com.lokal.music.nativeapp.ui.theme.LokalRadius
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.zIndex
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.lokal.music.nativeapp.R
import com.lokal.music.nativeapp.audio.LokalUiState
import com.lokal.music.nativeapp.audio.PlayerController
import com.lokal.music.nativeapp.model.*
import com.lokal.music.nativeapp.ui.components.AppleCoverFlow
import com.lokal.music.nativeapp.ui.components.LokalGlassCircleButton
import com.lokal.music.nativeapp.ui.components.LokalHomeModePill
import com.lokal.music.nativeapp.ui.components.TrackArtwork
import com.lokal.music.nativeapp.ui.components.TrackRow
import com.lokal.music.nativeapp.ui.components.YouTubeMusicSignInDialog
import android.widget.Toast
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import com.lokal.music.nativeapp.ui.theme.DMMonoFontFamily
import com.lokal.music.nativeapp.ui.theme.LocalLokalPalette
import com.lokal.music.nativeapp.ui.theme.lokalSurface
import com.lokal.music.nativeapp.ui.theme.lokalSurface2
import java.util.Calendar
import kotlin.math.abs

private enum class LocalShelfTab(val label: String) {
    MIXES("Made for You"),
    ROTATION("Heavy Rotation"),
    RECENT("Recently Added")
}

/**
 * The Spotify / YouTube Music / Last.fm / ListenBrainz shelves currently render the same local
 * smart mixes under a provider label (core.smartMixes() knows nothing about those services).
 * Hidden until each shelf is fed by its own provider data, so the UI does not claim otherwise.
 */
private val RADIO_COUNTRIES = listOf(
    "" to "Worldwide", "FR" to "France", "US" to "USA", "GB" to "UK",
    "DE" to "Germany", "CA" to "Canada", "NL" to "Netherlands", "IT" to "Italy",
    "ES" to "Spain", "JP" to "Japan", "AU" to "Australia", "BR" to "Brazil",
    "BE" to "Belgium", "CH" to "Switzerland"
)

private val RADIO_TAGS = listOf(
    "" to "All", "jazz" to "Jazz", "electronic" to "Electronic", "rock" to "Rock",
    "classical" to "Classical", "hip hop" to "Hip-Hop", "ambient" to "Ambient",
    "soul" to "Soul", "pop" to "Pop", "world" to "World"
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun HomeScreen(
    state: LokalUiState,
    homeMode: HomeMode,
    onChangeHomeMode: (HomeMode) -> Unit,
    onScanLibrary: () -> Unit,
    onOpenSettings: (SettingsCategory) -> Unit,
    onPlayTracks: (List<Track>, Int, String) -> Unit,
    onSmartShuffle: (List<Track>, String) -> Unit,
    onToggleLike: (String) -> Unit,
    onPlayNext: (Track) -> Unit,
    onAddToQueue: (Track) -> Unit,
    onAddToPlaylist: (Track) -> Unit,
    onOpenAlbum: (String) -> Unit,
    onToggleDiscoveryProvider: (String) -> Unit,
    onToggleDiscoveryShelf: (String) -> Unit,
    onMoveDiscoveryShelf: (Int, Int) -> Unit = { _, _ -> },
    onToggleFollowArtist: (String) -> Unit,
    onUpdateFlowConfig: (FlowConfig) -> Unit,
    onSaveFlowPlaylist: (String, List<Track>) -> Unit,
    onRefreshHome: () -> Unit = {},
    controller: PlayerController? = null
) {
    val context = LocalContext.current
    val palette = LocalLokalPalette.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    var localShelf by remember { mutableStateOf(LocalShelfTab.MIXES) }
    var selectedProvider by remember(state.discoverySelectedSource) {
        mutableStateOf(
            DiscoveryProviderId.entries.firstOrNull { it.id == state.discoverySelectedSource }
                ?: DiscoveryProviderId.LISTENBRAINZ
        )
    }
    var customizeOpen by remember { mutableStateOf(false) }
    var showInlineYtmDialog by remember { mutableStateOf(false) }
    var showInlineSpotifyDialog by remember { mutableStateOf(false) }
    var showInlineLbDialog by remember { mutableStateOf(false) }
    var radioMode by remember { mutableIntStateOf(0) } // 0=Explore, 1=Favorites, 2=Lossless
    var radioQuery by remember { mutableStateOf("") }
    var radioLoadedOnce by remember { mutableStateOf(false) }
    var flowSeedNonce by remember { mutableIntStateOf(0) }
    var discoveryRefreshNonce by remember { mutableIntStateOf(0) }
    var isRefreshing by remember { mutableStateOf(false) }

    val greeting = remember {
        when (Calendar.getInstance().get(Calendar.HOUR_OF_DAY)) {
            in 5..11 -> "Good morning"
            in 12..17 -> "Good afternoon"
            else -> "Good evening"
        }
    }

    val coverFlowSeed = state.coverFlowSeed
    val coverFlowAlbums = remember(state.tracks, coverFlowSeed) {
        val map = LinkedHashMap<String, MutableList<Track>>()
        state.tracks.forEach { t ->
            val key = "${t.album.ifBlank { "Unknown Album" }}__${t.artist.ifBlank { "Unknown Artist" }}"
            map.getOrPut(key) { mutableListOf() }.add(t)
        }
        val all = map.entries.map { (key, list) ->
            val first = list.first()
            CoverFlowAlbum(
                key = key,
                album = first.album.ifBlank { "Unknown Album" },
                artist = first.artist.ifBlank { "Unknown Artist" },
                year = first.year,
                artworkUri = list.firstOrNull { !it.artworkUri.isNullOrBlank() }?.artworkUri,
                tracks = list,
                specSummary = formatTrackSpec(first)
            )
        }
        val withArt = all.filter { !it.artworkUri.isNullOrBlank() }
        val pool = if (withArt.size >= 6) withArt else all
        val rng = java.util.Random(coverFlowSeed.toLong())
        pool.shuffled(rng).take(24)
    }

    val heavyRotation = remember(state.tracks, state.recentlyPlayed) {
        val byPlays = state.tracks.sortedByDescending { it.playCount }.take(8)
        if (byPlays.any { it.playCount > 0 }) byPlays else state.recentlyPlayed.ifEmpty { state.tracks.take(8) }
    }

    val recentlyAdded = remember(state.tracks) {
        state.tracks.sortedByDescending { it.addedAt }.take(8)
    }

    val allGenres = remember(state.tracks) {
        state.tracks.map { it.genre.trim() }.filter { it.isNotBlank() }.distinct().sorted()
    }

    val flowQueue = remember(state.tracks, state.flowConfig, flowSeedNonce) {
        buildFlowQueue(state.tracks, state.flowConfig, flowSeedNonce).take(10)
    }

    val uniqueArtists = remember(state.tracks) {
        state.tracks
            .groupBy { it.artist.ifBlank { "Unknown Artist" } }
            .entries
            .map { (artist, list) ->
                Triple(artist, list.firstOrNull { !it.artworkUri.isNullOrBlank() }?.artworkUri, list)
            }
            .sortedByDescending { it.third.size }
    }

    LaunchedEffect(homeMode, selectedProvider, discoveryRefreshNonce, state.listenBrainzConnected, state.youtubeMusicConnected, state.spotifyConnected, state.lastFmConnected) {
        if (homeMode == HomeMode.DISCOVERY && selectedProvider != DiscoveryProviderId.RADIO) {
            val connected = when (selectedProvider) {
                DiscoveryProviderId.LISTENBRAINZ -> state.listenBrainzConnected
                DiscoveryProviderId.YOUTUBE_MUSIC -> state.youtubeMusicConnected
                DiscoveryProviderId.SPOTIFY -> state.spotifyConnected
                DiscoveryProviderId.LASTFM -> state.lastFmConnected
                else -> false
            }
            if (connected) {
                controller?.loadDiscoveryFeed(selectedProvider.id, forceRefresh = discoveryRefreshNonce > 0)
            }
        }
    }

    LaunchedEffect(homeMode, selectedProvider, radioMode, radioQuery, state.radioCountryCode, state.radioTag) {
        if (homeMode == HomeMode.DISCOVERY && selectedProvider == DiscoveryProviderId.RADIO && radioMode != 1) {
            if (radioLoadedOnce && radioQuery.isNotBlank()) delay(220L)
            radioLoadedOnce = true
            controller?.searchRadio(
                query = radioQuery,
                countryCode = state.radioCountryCode,
                tag = state.radioTag,
                losslessOnly = (radioMode == 2),
                append = false
            )
        }
    }

    val homeListContent: @Composable () -> Unit = {
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.obsidianBg),
        contentPadding = PaddingValues(bottom = 175.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp)
    ) {
        // 1:1 Flutter KonnektedHomeTopBar: Logo + Floating Glass Mode Capsule + Circular Glass Settings Wheel
        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 20.dp, end = 16.dp, top = 12.dp)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.CenterStart)
                            .size(48.dp)
                            .clip(RoundedCornerShape(LokalRadius.Sm))
                            .clickable { onOpenSettings(SettingsCategory.APPEARANCE) },
                        contentAlignment = Alignment.CenterStart
                    ) {
                        Image(
                            painter = painterResource(id = R.drawable.lokal_icon),
                            contentDescription = "Lokal settings",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(32.dp)
                                .clip(RoundedCornerShape(LokalRadius.Sm))
                        )
                    }

                    Box(modifier = Modifier.align(Alignment.Center)) {
                        LokalHomeModePill(
                            selected = homeMode,
                            onSelect = onChangeHomeMode
                        )
                    }

                    Box(modifier = Modifier.align(Alignment.CenterEnd)) {
                        LokalGlassCircleButton(
                            icon = Icons.Default.Settings,
                            contentDescription = "Settings",
                            onClick = { onOpenSettings(SettingsCategory.APPEARANCE) }
                        )
                    }
                }

                if (state.showHomeGreeting) {
                    Spacer(Modifier.height(14.dp))

                    Text(
                        text = greeting,
                        style = MaterialTheme.typography.headlineLarge,
                        fontSize = 32.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = (-0.7).sp,
                        color = palette.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = when (homeMode) {
                            HomeMode.LOCAL -> if (state.tracks.isEmpty()) "Add local music to start listening." else "${state.tracks.size} songs in your library"
                            HomeMode.DISCOVERY -> "Fresh picks from your connected sources."
                            HomeMode.FLOW -> "Endless tailored queue tuned to your taste."
                        },
                        fontSize = 14.sp,
                        color = palette.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        // ===================== LOCAL MODE =====================
        if (homeMode == HomeMode.LOCAL) {
            if (state.tracks.isEmpty()) {
                item {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 18.dp)
                            .lokalSurface(cornerRadius = LokalRadius.Xl, highlightAccent = true)
                            .padding(22.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.LibraryMusic,
                            contentDescription = null,
                            tint = palette.accent,
                            modifier = Modifier.size(28.dp)
                        )
                        Text(
                            text = "Scan Your Local Library",
                            style = MaterialTheme.typography.headlineMedium,
                            color = palette.textPrimary
                        )
                        Text(
                            text = "Index FLAC, ALAC, WAV, MP3 & AAC tracks into the unbounded Rust SQLite library to populate Cover Flow and Personal Mixes.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = palette.textSecondary
                        )
                        Button(
                            onClick = onScanLibrary,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = palette.accent,
                                contentColor = palette.onAccent
                            ),
                            shape = RoundedCornerShape(50)
                        ) {
                            Icon(Icons.Default.Refresh, null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(if (state.isScanning) "Scanning…" else "Scan Local Music", fontWeight = FontWeight.SemiBold)
                        }
                        state.scanStatus?.let {
                            Text(it, fontSize = LokalType.Small, color = palette.secondaryAccent)
                        }
                    }
                }
            } else {
                // 1:1 Unboxed Apple Cover Flow (edge-to-edge, NO outer card, NO Play/Scrubber/Shuffle buttons)
                item {
                    AppleCoverFlow(
                        albums = coverFlowAlbums,
                        initialIndex = state.coverFlowIndex,
                        onActiveIndexChanged = { controller?.setCoverFlowIndex(it) },
                        // One queue for the whole Cover Flow: previous/next walk the covers in order.
                        onPlayAlbum = { album ->
                            val pairs = coverFlowAlbums.mapNotNull { a -> a.tracks.firstOrNull()?.let { a to it } }
                            val idx = pairs.indexOfFirst { it.first.key == album.key }.coerceAtLeast(0)
                            if (pairs.isEmpty()) onPlayTracks(album.tracks, 0, album.album)
                            else onPlayTracks(pairs.map { it.second }, idx, "Cover Flow")
                        },
                        onPlayTrackFromAlbum = { track, albumTracks, albumName ->
                            val idx = albumTracks.indexOfFirst { it.id == track.id }.coerceAtLeast(0)
                            onPlayTracks(albumTracks, idx, albumName)
                        },
                        onSelectAlbum = { album -> onOpenAlbum(album.album) }
                    )
                }

                // Underlined Made for You | Heavy Rotation | Recently Added shelf
                item {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 18.dp)
                    ) {
                        HorizontalDivider(color = palette.border)
                        Spacer(Modifier.height(14.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(18.dp),
                                modifier = Modifier.horizontalScroll(rememberScrollState())
                            ) {
                                LocalShelfTab.entries.forEach { tab ->
                                    val active = localShelf == tab
                                    Column(
                                        modifier = Modifier.clickable { localShelf = tab },
                                        horizontalAlignment = Alignment.CenterHorizontally
                                    ) {
                                        Text(
                                            text = tab.label,
                                            fontSize = LokalType.BodyLarge,
                                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                                            color = if (active) palette.textPrimary else palette.textSecondary
                                        )
                                        Spacer(Modifier.height(6.dp))
                                        Box(
                                            modifier = Modifier
                                                .width(if (active) 48.dp else 0.dp)
                                                .height(2.dp)
                                                .clip(CircleShape)
                                                .background(if (active) palette.accent else Color.Transparent)
                                        )
                                    }
                                }
                            }
                            if (localShelf != LocalShelfTab.MIXES) {
                                Text(
                                    text = "Play all",
                                    fontSize = LokalType.Small,
                                    fontWeight = FontWeight.Medium,
                                    color = palette.accent,
                                    modifier = Modifier.clickable {
                                        val list = if (localShelf == LocalShelfTab.ROTATION) heavyRotation else recentlyAdded
                                        if (list.isNotEmpty()) onPlayTracks(list, 0, localShelf.label)
                                    }
                                )
                            }
                        }
                    }
                }

                if (localShelf == LocalShelfTab.MIXES) {
                    item {
                        val mixes = state.smartMixes
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 18.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            if (mixes.isEmpty()) {
                                Text(
                                    text = "Play or like a few songs to build personalized local mixes.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = palette.textSecondary
                                )
                            } else {
                                mixes.chunked(2).forEach { pair ->
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                                    ) {
                                        pair.forEach { mix ->
                                            val lead = mix.tracks.firstOrNull()
                                            Row(
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .clip(RoundedCornerShape(LokalRadius.Md))
                                                    .clickable {
                                                        if (mix.tracks.isNotEmpty()) {
                                                            onPlayTracks(mix.tracks, 0, mix.title)
                                                        }
                                                    }
                                                    .padding(vertical = 4.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                                            ) {
                                                TrackArtwork(
                                                    artworkUri = lead?.artworkUri,
                                                    size = 58.dp,
                                                    cornerRadius = LokalRadius.Sm,
                                                    seed = mix.title
                                                )
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Text(
                                                        text = "${mix.tracks.size} tracks",
                                                        fontFamily = DMMonoFontFamily,
                                                        fontSize = LokalType.Caption,
                                                        color = palette.textSecondary
                                                    )
                                                    Text(
                                                        text = mix.title,
                                                        style = MaterialTheme.typography.titleLarge,
                                                        fontSize = LokalType.Title,
                                                        color = palette.textPrimary,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                    Text(
                                                        text = mix.subtitle,
                                                        fontSize = LokalType.Small,
                                                        color = palette.textSecondary,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                }
                                            }
                                        }
                                        if (pair.size == 1) Spacer(Modifier.weight(1f))
                                    }
                                }
                            }
                        }
                    }
                } else {
                    val activeList = if (localShelf == LocalShelfTab.ROTATION) heavyRotation else recentlyAdded
                    itemsIndexed(activeList, key = { _, t -> "${localShelf.name}_${t.id}" }) { idx, track ->
                        Box(modifier = Modifier.padding(horizontal = 10.dp)) {
                            TrackRow(
                                track = track,
                                index = idx,
                                isActive = state.currentTrack?.id == track.id,
                                isPlaying = state.isPlaying,
                                onClick = { onPlayTracks(activeList, idx, localShelf.label) },
                                onToggleLike = { onToggleLike(track.id) },
                                onPlayNext = { onPlayNext(track) },
                                onAddToQueue = { onAddToQueue(track) },
                                onAddToPlaylist = { onAddToPlaylist(track) },
                                onViewAlbum = { onOpenAlbum(it) }
                            )
                        }
                    }
                }
            }
        }

        // ===================== DISCOVERY MODE =====================
        if (homeMode == HomeMode.DISCOVERY) {
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    // Exact 5 Discovery chips (NO "All Sources", NO "Followed Artists"; long-press to customize)
                    Box(
                        modifier = Modifier.fillMaxWidth(),
                        contentAlignment = Alignment.Center
                    ) {
                        Row(
                            modifier = Modifier
                                .horizontalScroll(rememberScrollState())
                                .clip(CircleShape)
                                .background(palette.surfaceCard.copy(alpha = 0.72f))
                                .border(1.dp, palette.border, CircleShape)
                                .padding(3.dp),
                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            DiscoveryProviderId.configurable.forEach { provider ->
                                DiscoverySourceChip(
                                    label = provider.label,
                                    active = selectedProvider == provider,
                                    onClick = {
                                        selectedProvider = provider
                                        controller?.setDiscoverySelectedSource(provider.id)
                                    },
                                    onLongClick = {
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        customizeOpen = true
                                    }
                                )
                            }
                        }
                    }

                    HorizontalDivider(color = palette.border)
                }
            }

            when (selectedProvider) {
                DiscoveryProviderId.LISTENBRAINZ -> {
                    item(key = "disc_listenbrainz") {
                        if (!state.listenBrainzConnected) {
                            DiscoveryConnectCard(
                                icon = Icons.Default.Explore,
                                title = "Connect ListenBrainz for Discovery",
                                subtitle = "Add your ListenBrainz user token to unlock Daily & Weekly Jams, personalized recommendations, and listening stats.",
                                primaryLabel = "Add Token",
                                onPrimary = { showInlineLbDialog = true },
                                secondaryLabel = "Open Accounts",
                                onSecondary = { onOpenSettings(SettingsCategory.ACCOUNTS) }
                            )
                        } else {
                            RealDiscoveryFeedSection(
                                providerTitle = "ListenBrainz",
                                subtitle = "Weekly Jams & collaborative filtering for ${state.listenBrainzUsername.ifBlank { "Listener" }}",
                                feed = state.discoveryFeeds[DiscoveryProviderId.LISTENBRAINZ.id],
                                loading = state.discoveryLoadingProvider == DiscoveryProviderId.LISTENBRAINZ.id,
                                onRefresh = { controller?.loadDiscoveryFeed(DiscoveryProviderId.LISTENBRAINZ.id, forceRefresh = true) },
                                onManage = { onOpenSettings(SettingsCategory.ACCOUNTS) },
                                onPlayQueue = { list, idx, src -> controller?.playDiscoveryQueue(list, idx, src) },
                                onOpenArtist = { name -> onOpenAlbum(name) },
                                onOpenAlbum = { al -> onOpenAlbum(al.title) }
                            )
                        }
                    }
                }

                DiscoveryProviderId.YOUTUBE_MUSIC -> {
                    item(key = "disc_ytm") {
                        if (!state.youtubeMusicConnected) {
                            DiscoveryConnectCard(
                                icon = Icons.Default.PlayCircleOutline,
                                title = "Sign in to YouTube Music",
                                subtitle = "Sign in with Google directly in the app to load your mixes, personalized picks, and music video matching.",
                                primaryLabel = "Sign in",
                                onPrimary = { showInlineYtmDialog = true },
                                secondaryLabel = "Accounts",
                                onSecondary = { onOpenSettings(SettingsCategory.ACCOUNTS) }
                            )
                        } else {
                            RealDiscoveryFeedSection(
                                providerTitle = "YouTube Music",
                                subtitle = "Signed in (${state.youtubeMusicUsername.ifBlank { "Connected" }})",
                                feed = state.discoveryFeeds[DiscoveryProviderId.YOUTUBE_MUSIC.id],
                                loading = state.discoveryLoadingProvider == DiscoveryProviderId.YOUTUBE_MUSIC.id,
                                onRefresh = { controller?.loadDiscoveryFeed(DiscoveryProviderId.YOUTUBE_MUSIC.id, forceRefresh = true) },
                                onManage = { onOpenSettings(SettingsCategory.ACCOUNTS) },
                                onPlayQueue = { list, idx, src -> controller?.playDiscoveryQueue(list, idx, src) },
                                onOpenArtist = { name -> onOpenAlbum(name) },
                                onOpenAlbum = { al -> onOpenAlbum(al.title) }
                            )
                        }
                    }
                }

                DiscoveryProviderId.SPOTIFY -> {
                    item(key = "disc_spotify") {
                        if (!state.spotifyConnected) {
                            DiscoveryConnectCard(
                                icon = Icons.Default.LibraryMusic,
                                title = "Connect Spotify for Discovery",
                                subtitle = "Paste your Spotify sp_dc session cookie to unlock your Mixed for You shelves and playlist sync.",
                                primaryLabel = "Enter cookie",
                                onPrimary = { showInlineSpotifyDialog = true },
                                secondaryLabel = "Accounts",
                                onSecondary = { onOpenSettings(SettingsCategory.ACCOUNTS) }
                            )
                        } else {
                            RealDiscoveryFeedSection(
                                providerTitle = "Spotify",
                                subtitle = "Connected (${state.spotifyUsername.ifBlank { "Spotify session" }})",
                                feed = state.discoveryFeeds[DiscoveryProviderId.SPOTIFY.id],
                                loading = state.discoveryLoadingProvider == DiscoveryProviderId.SPOTIFY.id,
                                onRefresh = { controller?.loadDiscoveryFeed(DiscoveryProviderId.SPOTIFY.id, forceRefresh = true) },
                                onManage = { onOpenSettings(SettingsCategory.ACCOUNTS) },
                                onPlayQueue = { list, idx, src -> controller?.playDiscoveryQueue(list, idx, src) },
                                onOpenArtist = { name -> onOpenAlbum(name) },
                                onOpenAlbum = { al -> onOpenAlbum(al.title) }
                            )
                        }
                    }
                }

                DiscoveryProviderId.LASTFM -> {
                    item(key = "disc_lastfm") {
                        if (!state.lastFmConnected) {
                            DiscoveryConnectCard(
                                icon = Icons.Default.GraphicEq,
                                title = "Connect Last.fm for Discovery",
                                subtitle = "Link your Last.fm account in Settings → Accounts to unlock scrobble-based recommendations and Neighbours.",
                                primaryLabel = "Open Accounts",
                                onPrimary = { onOpenSettings(SettingsCategory.ACCOUNTS) },
                                secondaryLabel = "Use ListenBrainz",
                                onSecondary = {
                                    selectedProvider = DiscoveryProviderId.LISTENBRAINZ
                                    controller?.setDiscoverySelectedSource(DiscoveryProviderId.LISTENBRAINZ.id)
                                }
                            )
                        } else {
                            RealDiscoveryFeedSection(
                                providerTitle = "Last.fm",
                                subtitle = "Scrobble graph for ${state.lastFmUsername.ifBlank { "Listener" }}",
                                feed = state.discoveryFeeds[DiscoveryProviderId.LASTFM.id],
                                loading = state.discoveryLoadingProvider == DiscoveryProviderId.LASTFM.id,
                                onRefresh = { controller?.loadDiscoveryFeed(DiscoveryProviderId.LASTFM.id, forceRefresh = true) },
                                onManage = { onOpenSettings(SettingsCategory.ACCOUNTS) },
                                onPlayQueue = { list, idx, src -> controller?.playDiscoveryQueue(list, idx, src) },
                                onOpenArtist = { name -> onOpenAlbum(name) },
                                onOpenAlbum = { al -> onOpenAlbum(al.title) }
                            )
                        }
                    }
                }

                DiscoveryProviderId.RADIO -> {
                    item(key = "disc_radio_controls") {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 18.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            // Active station banner
                            state.currentTrack?.takeIf { it.id.startsWith("radio:") }?.let { activeStation ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .lokalSurface(cornerRadius = LokalRadius.Lg)
                                        .padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    TrackArtwork(artworkUri = activeStation.artworkUri, size = 44.dp, cornerRadius = 10.dp, seed = activeStation.title)
                                    Column(Modifier.weight(1f)) {
                                        Text("ON AIR", fontFamily = DMMonoFontFamily, fontSize = LokalType.Micro, color = palette.accent, fontWeight = FontWeight.Bold)
                                        Text(activeStation.title, fontSize = LokalType.BodyLarge, fontWeight = FontWeight.SemiBold, color = palette.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text("${activeStation.codec.uppercase()} · ${activeStation.qualityTier}", fontSize = LokalType.Caption, color = palette.textSecondary, maxLines = 1)
                                    }
                                    IconButton(onClick = { controller?.togglePlayPause() }) {
                                        Icon(
                                            if (state.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                            contentDescription = "Play/Pause",
                                            tint = palette.accent
                                        )
                                    }
                                }
                            }

                            OutlinedTextField(
                                value = radioQuery,
                                onValueChange = { radioQuery = it },
                                placeholder = { Text("Search stations worldwide", color = palette.textMuted, fontSize = LokalType.Body) },
                                leadingIcon = { Icon(Icons.Default.Search, null, tint = palette.textSecondary) },
                                trailingIcon = {
                                    if (radioQuery.isNotEmpty()) {
                                        IconButton(onClick = { radioQuery = "" }) {
                                            Icon(Icons.Default.Close, "Clear", tint = palette.textSecondary)
                                        }
                                    }
                                },
                                singleLine = true,
                                shape = RoundedCornerShape(50),
                                modifier = Modifier.fillMaxWidth()
                            )

                            // Explore / Favorites / Lossless chips
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                listOf(0 to "Explore", 1 to "Favorites (${state.radioFavorites.size})", 2 to "Lossless").forEach { (idx, label) ->
                                    FilterChip(
                                        selected = radioMode == idx,
                                        onClick = { radioMode = idx },
                                        label = { Text(label, fontSize = LokalType.Small) }
                                    )
                                }
                            }

                            // Country selector + Genre tags (update state only; LaunchedEffect dispatches one fast search)
                            Row(
                                modifier = Modifier.horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                RADIO_COUNTRIES.forEach { (code, label) ->
                                    FilterChip(
                                        selected = state.radioCountryCode == code,
                                        onClick = {
                                            controller?.setRadioFilters(countryCode = code, tag = state.radioTag)
                                        },
                                        label = { Text(label, fontSize = LokalType.Caption) }
                                    )
                                }
                            }
                            Row(
                                modifier = Modifier.horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                RADIO_TAGS.forEach { (tagId, label) ->
                                    FilterChip(
                                        selected = state.radioTag == tagId,
                                        onClick = {
                                            controller?.setRadioFilters(countryCode = state.radioCountryCode, tag = tagId)
                                        },
                                        label = { Text(label, fontSize = LokalType.Caption) }
                                    )
                                }
                            }
                        }
                    }

                    val displayedStations = if (radioMode == 1) {
                        state.radioFavorites.filter { st ->
                            val q = radioQuery.trim()
                            (q.isEmpty() || st.name.contains(q, true) || st.tags.contains(q, true)) &&
                                (state.radioCountryCode.isEmpty() || st.countryCode.equals(state.radioCountryCode, true)) &&
                                (state.radioTag.isEmpty() || st.tags.contains(state.radioTag, true))
                        }
                    } else {
                        state.radioStations
                    }

                    if (state.radioLoading && displayedStations.isEmpty()) {
                        item(key = "radio_loading") {
                            Box(modifier = Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                                CircularProgressIndicator(color = palette.accent, strokeWidth = 2.5.dp)
                            }
                        }
                    } else if (displayedStations.isEmpty()) {
                        item(key = "radio_empty") {
                            Box(modifier = Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                                Text(
                                    if (radioMode == 1) "No favorite stations yet. Tap ♥ on any station to save it."
                                    else "No 256+ kbps / lossless stations matched your filters.",
                                    color = palette.textSecondary,
                                    fontSize = LokalType.Body
                                )
                            }
                        }
                    } else {
                        item(key = "radio_stations_list_${radioMode}") {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 18.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                displayedStations.forEach { station ->
                                    LaunchedEffect(station.id) {
                                        controller?.loadRadioRowMetadata(station)
                                    }
                                    val isFav = state.radioFavorites.any { it.id == station.id || it.url == station.url }
                                    val isPlayingThis = state.currentTrack?.id == "radio:${station.id}"
                                    val liveMeta = state.radioRowMetadata[station.id]
                                    val rowArt = liveMeta?.artworkUrl?.takeIf { it.isNotBlank() } ?: station.favicon
                                    val hasLiveArt = !liveMeta?.artworkUrl.isNullOrBlank()
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(LokalRadius.Md))
                                            .background(if (isPlayingThis) palette.accent.copy(alpha = 0.14f) else palette.surfaceCard.copy(alpha = 0.65f))
                                            .clickable { controller?.playRadioStation(station) }
                                            .padding(horizontal = 12.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                                    ) {
                                        Box(modifier = Modifier.size(46.dp)) {
                                            TrackArtwork(
                                                artworkUri = rowArt,
                                                size = 46.dp,
                                                cornerRadius = 10.dp,
                                                seed = liveMeta?.title?.ifBlank { station.name } ?: station.name
                                            )
                                            if (hasLiveArt && !station.favicon.isNullOrBlank()) {
                                                Box(
                                                    modifier = Modifier
                                                        .align(Alignment.BottomEnd)
                                                        .size(18.dp)
                                                        .clip(RoundedCornerShape(5.dp))
                                                        .background(Color.Black.copy(alpha = 0.72f))
                                                        .padding(1.5.dp)
                                                ) {
                                                    TrackArtwork(
                                                        artworkUri = station.favicon,
                                                        size = 15.dp,
                                                        cornerRadius = 4.dp,
                                                        seed = station.name
                                                    )
                                                }
                                            }
                                        }
                                        Column(Modifier.weight(1f)) {
                                            Text(
                                                station.name,
                                                fontSize = LokalType.BodyLarge,
                                                fontWeight = FontWeight.SemiBold,
                                                color = if (isPlayingThis) palette.accent else palette.textPrimary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            if (!liveMeta?.display.isNullOrBlank()) {
                                                Text(
                                                    liveMeta!!.display,
                                                    fontSize = LokalType.Small,
                                                    color = palette.accent.copy(alpha = 0.92f),
                                                    fontWeight = FontWeight.Medium,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                                Text(
                                                    if (station.isLossless) "LOSSLESS · ${station.codec}" else "${station.codec} · ${station.bitrateKbps} kbps",
                                                    fontFamily = DMMonoFontFamily,
                                                    fontSize = LokalType.Micro,
                                                    color = if (station.isLossless) palette.losslessCyan else palette.textSecondary
                                                )
                                                if (station.country.isNotBlank()) {
                                                    Text("· ${station.country}", fontSize = LokalType.Caption, color = palette.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                }
                                            }
                                        }
                                        IconButton(onClick = { controller?.toggleRadioFavorite(station) }, modifier = Modifier.size(34.dp)) {
                                            Icon(
                                                if (isFav) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                                                contentDescription = if (isFav) "Remove favorite" else "Save favorite",
                                                tint = if (isFav) palette.accent else palette.textSecondary,
                                                modifier = Modifier.size(19.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        if (radioMode != 1 && state.radioHasMore) {
                            item(key = "radio_more") {
                                Box(modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp), contentAlignment = Alignment.Center) {
                                    OutlinedButton(
                                        onClick = {
                                            controller?.searchRadio(radioQuery, state.radioCountryCode, state.radioTag, losslessOnly = (radioMode == 2), append = true)
                                        },
                                        shape = RoundedCornerShape(50)
                                    ) {
                                        Text(if (state.radioLoading) "Loading…" else "Show more stations", color = palette.accent)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // ===================== FLOW MODE =====================
        if (homeMode == HomeMode.FLOW) {
            item {
                val cfg = state.flowConfig
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp)
                        .lokalSurface(cornerRadius = LokalRadius.Xl)
                ) {
                    Box(
                        modifier = Modifier
                            .matchParentSize()
                            .background(
                                Brush.linearGradient(
                                    listOf(
                                        Color(0x267C6AFF),
                                        Color(0x1FFF6AA8),
                                        palette.accent.copy(alpha = 0.14f)
                                    )
                                )
                            )
                    )
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Column {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Icon(Icons.Default.AutoAwesome, null, tint = palette.accent, modifier = Modifier.size(14.dp))
                                Text("Infinite Flow Radio", fontSize = LokalType.Small, fontWeight = FontWeight.Medium, color = palette.accent)
                            }
                            Text(
                                text = cfg.mood.label,
                                style = MaterialTheme.typography.headlineLarge,
                                fontSize = LokalType.DisplayLarge,
                                color = palette.textPrimary
                            )
                        }

                        // Mood Pills
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            FlowMood.entries.forEach { mood ->
                                val active = cfg.mood == mood
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(50))
                                        .background(if (active) palette.textPrimary else palette.surfaceElevated)
                                        .clickable { onUpdateFlowConfig(cfg.copy(mood = mood)) }
                                        .padding(horizontal = 13.dp, vertical = 7.dp)
                                ) {
                                    Text(
                                        text = mood.label,
                                        fontSize = LokalType.Small,
                                        fontWeight = FontWeight.Medium,
                                        color = if (active) palette.obsidianBg else palette.textSecondary
                                    )
                                }
                            }
                        }

                        // Familiar <-> Deep Cuts slider
                        Column {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("Familiar ↔ Deep Cuts", fontSize = LokalType.Small, color = palette.textSecondary)
                                Text("${cfg.discoveryAxis}%", fontFamily = DMMonoFontFamily, fontSize = LokalType.Small, color = palette.textPrimary)
                            }
                            Slider(
                                value = cfg.discoveryAxis.toFloat(),
                                onValueChange = { onUpdateFlowConfig(cfg.copy(discoveryAxis = it.toInt())) },
                                valueRange = 0f..100f,
                                colors = SliderDefaults.colors(
                                    thumbColor = palette.textPrimary,
                                    activeTrackColor = palette.accent,
                                    inactiveTrackColor = palette.border2
                                )
                            )
                        }

                        // Calm <-> Energetic slider
                        Column {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("Calm ↔ Energetic", fontSize = LokalType.Small, color = palette.textSecondary)
                                Text("${cfg.energyAxis}%", fontFamily = DMMonoFontFamily, fontSize = LokalType.Small, color = palette.textPrimary)
                            }
                            Slider(
                                value = cfg.energyAxis.toFloat(),
                                onValueChange = { onUpdateFlowConfig(cfg.copy(energyAxis = it.toInt())) },
                                valueRange = 0f..100f,
                                colors = SliderDefaults.colors(
                                    thumbColor = palette.textPrimary,
                                    activeTrackColor = palette.accent,
                                    inactiveTrackColor = palette.border2
                                )
                            )
                        }

                        // Lossless & Hi-Res only toggle
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Lossless & Hi-Res only", fontSize = LokalType.Body, color = palette.textPrimary)
                            Switch(
                                checked = cfg.losslessOnly,
                                onCheckedChange = { onUpdateFlowConfig(cfg.copy(losslessOnly = it)) },
                                colors = SwitchDefaults.colors(checkedTrackColor = palette.accent, checkedThumbColor = palette.onAccent)
                            )
                        }

                        // Genre Exclusion Chips
                        if (allGenres.isNotEmpty()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                allGenres.take(12).forEach { genre ->
                                    val excluded = genre in cfg.excludedGenres
                                    Row(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(50))
                                            .background(if (excluded) palette.danger.copy(alpha = 0.16f) else palette.surfaceElevated)
                                            .clickable {
                                                val next = if (excluded) cfg.excludedGenres - genre else cfg.excludedGenres + genre
                                                onUpdateFlowConfig(cfg.copy(excludedGenres = next))
                                            }
                                            .padding(horizontal = 10.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Icon(
                                            if (excluded) Icons.Default.Close else Icons.Default.Check,
                                            null,
                                            tint = if (excluded) palette.danger else palette.textSecondary,
                                            modifier = Modifier.size(12.dp)
                                        )
                                        Text(
                                            genre,
                                            fontSize = LokalType.Small,
                                            color = if (excluded) palette.danger else palette.textSecondary
                                        )
                                    }
                                }
                            }
                        }

                        // Start Flow + Refresh + Save Playlist
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Button(
                                onClick = {
                                    if (flowQueue.isNotEmpty()) {
                                        onPlayTracks(flowQueue, 0, "Flow · ${cfg.mood.label}")
                                    }
                                },
                                enabled = flowQueue.isNotEmpty(),
                                colors = ButtonDefaults.buttonColors(containerColor = palette.accent, contentColor = palette.onAccent),
                                shape = RoundedCornerShape(50),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Default.PlayArrow, null, modifier = Modifier.size(17.dp))
                                Spacer(Modifier.width(5.dp))
                                Text("Start Flow", fontWeight = FontWeight.SemiBold)
                            }
                            IconButton(
                                onClick = { flowSeedNonce += 1 },
                                modifier = Modifier
                                    .size(40.dp)
                                    .clip(CircleShape)
                                    .background(palette.surfaceElevated)
                            ) {
                                Icon(Icons.Default.Refresh, "Refresh Flow", tint = palette.textPrimary, modifier = Modifier.size(18.dp))
                            }
                            IconButton(
                                onClick = {
                                    if (flowQueue.isNotEmpty()) {
                                        onSaveFlowPlaylist("Flow · ${cfg.mood.label}", flowQueue)
                                    }
                                },
                                modifier = Modifier
                                    .size(40.dp)
                                    .clip(CircleShape)
                                    .background(palette.surfaceElevated)
                            ) {
                                Icon(Icons.Default.BookmarkAdd, "Save Flow as Playlist", tint = palette.textPrimary, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }

            // Generated Flow Queue Header + Rows
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Generated Queue (${flowQueue.size})",
                        fontSize = LokalType.Body,
                        fontWeight = FontWeight.Medium,
                        color = palette.textSecondary
                    )
                    if (state.flowConfig.bannedTrackIds.isNotEmpty()) {
                        Text(
                            text = "Restore ${state.flowConfig.bannedTrackIds.size} banned",
                            fontSize = LokalType.Small,
                            color = palette.accent,
                            modifier = Modifier.clickable {
                                onUpdateFlowConfig(state.flowConfig.copy(bannedTrackIds = emptySet()))
                            }
                        )
                    }
                }
            }

            itemsIndexed(flowQueue, key = { _, t -> "flow_${t.id}" }) { idx, track ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(modifier = Modifier.weight(1f)) {
                        TrackRow(
                            track = track,
                            index = idx,
                            isActive = state.currentTrack?.id == track.id,
                            isPlaying = state.isPlaying,
                            onClick = { onPlayTracks(flowQueue, idx, "Flow · ${state.flowConfig.mood.label}") },
                            onToggleLike = { onToggleLike(track.id) },
                            onPlayNext = { onPlayNext(track) },
                            onAddToQueue = { onAddToQueue(track) },
                            onAddToPlaylist = { onAddToPlaylist(track) }
                        )
                    }
                    IconButton(
                        onClick = {
                            onUpdateFlowConfig(
                                state.flowConfig.copy(bannedTrackIds = state.flowConfig.bannedTrackIds + track.id)
                            )
                        },
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(Icons.Default.Block, "Ban from Flow", tint = palette.textMuted, modifier = Modifier.size(15.dp))
                    }
                }
            }
        }
    }
    }

    if (homeMode == HomeMode.LOCAL || homeMode == HomeMode.DISCOVERY) {
        PullToRefreshBox(
            isRefreshing = isRefreshing,
            onRefresh = {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                isRefreshing = true
                scope.launch {
                    onRefreshHome()
                    discoveryRefreshNonce += 1
                    delay(450)
                    isRefreshing = false
                }
            },
            modifier = Modifier.fillMaxSize()
        ) {
            homeListContent()
        }
    } else {
        homeListContent()
    }

    // Customize Discovery Feed modal sheet (opened by long-pressing a Discovery source chip)
    if (customizeOpen) {
        ModalBottomSheet(
            onDismissRequest = { customizeOpen = false },
            containerColor = palette.surfaceCard,
            dragHandle = { BottomSheetDefaults.DragHandle(color = palette.border2) }
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    "Customize Discovery",
                    style = MaterialTheme.typography.titleLarge,
                    color = palette.textPrimary
                )
                Text(
                    "Choose providers and sections to show in your feed.",
                    fontSize = LokalType.Small,
                    color = palette.textSecondary
                )
                Text(
                    "DISCOVERY PROVIDERS",
                    fontFamily = DMMonoFontFamily,
                    fontSize = LokalType.Caption,
                    color = palette.textSecondary
                )
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    DiscoveryProviderId.configurable.forEach { p ->
                        val enabled = p.id in state.enabledDiscoveryProviders
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .lokalSurface2(cornerRadius = LokalRadius.Md)
                                .clickable {
                                    onToggleDiscoveryProvider(p.id)
                                    if (selectedProvider == p && enabled) {
                                        selectedProvider = DiscoveryProviderId.LISTENBRAINZ
                                    }
                                }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                                Text(p.label, fontSize = LokalType.Body, fontWeight = FontWeight.Medium, color = palette.textPrimary)
                                Text(p.tagline, fontSize = LokalType.Caption, color = palette.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            CheckCircleBadge(checked = enabled)
                        }
                    }
                }
                Text(
                    "SHELF ORDER & VISIBILITY · HOLD HANDLE TO DRAG",
                    fontFamily = DMMonoFontFamily,
                    fontSize = LokalType.Caption,
                    color = palette.textSecondary
                )
                val shelfById = remember { DISCOVERY_SHELVES.associateBy { it.id } }
                val orderedShelves = remember(state.discoveryShelfOrder) {
                    val base = state.discoveryShelfOrder.mapNotNull { shelfById[it] }
                    val missing = DISCOVERY_SHELVES.filter { d -> base.none { it.id == d.id } }
                    base + missing
                }
                val density = LocalDensity.current
                val rowStridePx = with(density) { 54.dp.toPx() }
                var draggedShelfId by remember { mutableStateOf<String?>(null) }
                var dragOffsetY by remember { mutableFloatStateOf(0f) }

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    orderedShelves.forEachIndexed { idx, shelf ->
                        key(shelf.id) {
                            val visible = shelf.id !in state.hiddenDiscoveryShelves
                            val isDragged = draggedShelfId == shelf.id
                            val currentIdx by rememberUpdatedState(idx)
                            val maxIdx by rememberUpdatedState(orderedShelves.lastIndex)

                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .zIndex(if (isDragged) 2f else 0f)
                                    .graphicsLayer {
                                        translationY = if (isDragged) dragOffsetY else 0f
                                        scaleX = if (isDragged) 1.02f else 1f
                                        scaleY = if (isDragged) 1.02f else 1f
                                        shadowElevation = if (isDragged) 16f else 0f
                                    }
                                    .lokalSurface2(cornerRadius = LokalRadius.Md)
                                    .clickable { onToggleDiscoveryShelf(shelf.id) }
                                    .padding(horizontal = 10.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(30.dp)
                                        .pointerInput(shelf.id) {
                                            detectDragGesturesAfterLongPress(
                                                onDragStart = {
                                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                    draggedShelfId = shelf.id
                                                    dragOffsetY = 0f
                                                },
                                                onDragEnd = {
                                                    draggedShelfId = null
                                                    dragOffsetY = 0f
                                                },
                                                onDragCancel = {
                                                    draggedShelfId = null
                                                    dragOffsetY = 0f
                                                },
                                                onDrag = { change, dragAmount ->
                                                    change.consume()
                                                    dragOffsetY += dragAmount.y
                                                    if (dragOffsetY > rowStridePx * 0.65f && currentIdx < maxIdx) {
                                                        val target = (currentIdx + 1).coerceAtMost(maxIdx)
                                                        onMoveDiscoveryShelf(currentIdx, target)
                                                        dragOffsetY -= rowStridePx
                                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                    } else if (dragOffsetY < -rowStridePx * 0.65f && currentIdx > 0) {
                                                        val target = (currentIdx - 1).coerceAtLeast(0)
                                                        onMoveDiscoveryShelf(currentIdx, target)
                                                        dragOffsetY += rowStridePx
                                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                    }
                                                }
                                            )
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        Icons.Default.DragHandle,
                                        contentDescription = "Drag to reorder ${shelf.label}",
                                        tint = if (isDragged) palette.accent else palette.textSecondary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                                Text(
                                    shelf.label,
                                    fontSize = LokalType.Body,
                                    fontWeight = FontWeight.Medium,
                                    color = palette.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                IconButton(
                                    onClick = { if (idx > 0) onMoveDiscoveryShelf(idx, idx - 1) },
                                    enabled = idx > 0,
                                    modifier = Modifier.size(28.dp)
                                ) {
                                    Icon(
                                        Icons.Default.KeyboardArrowUp,
                                        contentDescription = "Move up",
                                        tint = if (idx > 0) palette.textSecondary else palette.textSecondary.copy(alpha = 0.25f),
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                                IconButton(
                                    onClick = { if (idx < orderedShelves.lastIndex) onMoveDiscoveryShelf(idx, idx + 1) },
                                    enabled = idx < orderedShelves.lastIndex,
                                    modifier = Modifier.size(28.dp)
                                ) {
                                    Icon(
                                        Icons.Default.KeyboardArrowDown,
                                        contentDescription = "Move down",
                                        tint = if (idx < orderedShelves.lastIndex) palette.textSecondary else palette.textSecondary.copy(alpha = 0.25f),
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                                CheckCircleBadge(checked = visible)
                            }
                        }
                    }
                }
                Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
                    TextButton(onClick = { customizeOpen = false }) {
                        Text("Done", color = palette.accent, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }

    // Inline 1-tap YouTube Music Sign-In Sheet (no Settings detour)
    if (showInlineYtmDialog && controller != null) {
        YouTubeMusicSignInDialog(
            onCaptured = { sess ->
                showInlineYtmDialog = false
                controller.saveYtmSession(
                    cookiesJson = sess.cookiesJson,
                    visitorData = sess.visitorData,
                    clientVersion = sess.clientVersion,
                    username = sess.username
                ) { res ->
                    res.onSuccess {
                        Toast.makeText(context, "Signed in to YouTube Music", Toast.LENGTH_SHORT).show()
                    }.onFailure { err ->
                        Toast.makeText(context, err.message ?: "Failed to save YTM session", Toast.LENGTH_LONG).show()
                    }
                }
            },
            onDismiss = { showInlineYtmDialog = false }
        )
    }

    // Inline Spotify Cookie Prompt
    if (showInlineSpotifyDialog && controller != null) {
        var spCookie by remember { mutableStateOf("") }
        var spBusy by remember { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { if (!spBusy) showInlineSpotifyDialog = false },
            containerColor = palette.surfaceCard,
            title = { Text("Connect Spotify", color = palette.textPrimary) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Paste your Spotify sp_dc cookie to enable Mixed for You & playlist sync.", fontSize = LokalType.Small, color = palette.textSecondary)
                    OutlinedTextField(
                        value = spCookie,
                        onValueChange = { spCookie = it },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        label = { Text("sp_dc cookie") },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    enabled = !spBusy && spCookie.isNotBlank(),
                    onClick = {
                        spBusy = true
                        controller.saveSpotifySession(spCookie.trim(), null, true, true) { res ->
                            spBusy = false
                            res.onSuccess {
                                showInlineSpotifyDialog = false
                                Toast.makeText(context, "Spotify connected", Toast.LENGTH_SHORT).show()
                            }.onFailure { err ->
                                Toast.makeText(context, err.message ?: "Invalid Spotify cookie", Toast.LENGTH_LONG).show()
                            }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = palette.accent, contentColor = palette.onAccent)
                ) { Text(if (spBusy) "Saving…" else "Connect") }
            },
            dismissButton = {
                TextButton(onClick = { showInlineSpotifyDialog = false }) { Text("Cancel") }
            }
        )
    }

    // Inline ListenBrainz Token Prompt
    if (showInlineLbDialog && controller != null) {
        var lbToken by remember { mutableStateOf("") }
        var lbBusy by remember { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { if (!lbBusy) showInlineLbDialog = false },
            containerColor = palette.surfaceCard,
            title = { Text("Connect ListenBrainz", color = palette.textPrimary) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Paste your ListenBrainz user token from listenbrainz.org/settings.", fontSize = LokalType.Small, color = palette.textSecondary)
                    OutlinedTextField(
                        value = lbToken,
                        onValueChange = { lbToken = it },
                        singleLine = true,
                        label = { Text("User token") },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    enabled = !lbBusy && lbToken.isNotBlank(),
                    onClick = {
                        lbBusy = true
                        controller.connectListenBrainz(lbToken.trim()) { res ->
                            lbBusy = false
                            res.onSuccess { user ->
                                showInlineLbDialog = false
                                Toast.makeText(context, "Connected ListenBrainz ($user)", Toast.LENGTH_SHORT).show()
                            }.onFailure { err ->
                                Toast.makeText(context, err.message ?: "Invalid token", Toast.LENGTH_LONG).show()
                            }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = palette.accent, contentColor = palette.onAccent)
                ) { Text(if (lbBusy) "Connecting…" else "Connect") }
            },
            dismissButton = {
                TextButton(onClick = { showInlineLbDialog = false }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun DiscoveryConnectCard(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
    primaryLabel: String,
    onPrimary: () -> Unit,
    secondaryLabel: String? = null,
    onSecondary: (() -> Unit)? = null
) {
    val palette = LocalLokalPalette.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 18.dp, vertical = 12.dp)
            .lokalSurface(cornerRadius = LokalRadius.Xl)
            .padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Icon(icon, null, tint = palette.accent, modifier = Modifier.size(34.dp))
        Text(title, style = MaterialTheme.typography.titleLarge, color = palette.textPrimary)
        Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = palette.textSecondary)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 6.dp)) {
            Button(
                onClick = onPrimary,
                colors = ButtonDefaults.buttonColors(containerColor = palette.accent, contentColor = palette.onAccent),
                shape = RoundedCornerShape(50)
            ) {
                Text(primaryLabel, fontWeight = FontWeight.SemiBold)
            }
            if (secondaryLabel != null && onSecondary != null) {
                OutlinedButton(onClick = onSecondary, shape = RoundedCornerShape(50)) {
                    Text(secondaryLabel, color = palette.textPrimary)
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DiscoverySourceChip(
    label: String,
    active: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit
) {
    val palette = LocalLokalPalette.current
    Box(
        modifier = Modifier
            .heightIn(min = 38.dp)
            .clip(CircleShape)
            .background(if (active) palette.accent else Color.Transparent)
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick
            )
            .padding(horizontal = 12.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            color = if (active) palette.onAccent else palette.textSecondary.copy(alpha = 0.85f),
            maxLines = 1
        )
    }
}

@Composable
private fun FilterPill(
    label: String,
    active: Boolean,
    onClick: () -> Unit
) {
    val palette = LocalLokalPalette.current
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(if (active) palette.accent else palette.surfaceElevated)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 7.dp)
    ) {
        Text(
            text = label,
            fontSize = LokalType.Body,
            fontWeight = FontWeight.Medium,
            color = if (active) palette.onAccent else palette.textPrimary,
            maxLines = 1
        )
    }
}

@Composable
private fun CheckCircleBadge(checked: Boolean) {
    val palette = LocalLokalPalette.current
    Box(
        modifier = Modifier
            .size(20.dp)
            .clip(CircleShape)
            .background(if (checked) palette.accent else palette.border2),
        contentAlignment = Alignment.Center
    ) {
        if (checked) {
            Icon(Icons.Default.Check, null, tint = palette.onAccent, modifier = Modifier.size(13.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RealDiscoveryFeedSection(
    providerTitle: String,
    subtitle: String,
    feed: DiscoveryFeed?,
    loading: Boolean,
    onRefresh: () -> Unit,
    onManage: () -> Unit,
    onPlayQueue: (List<DiscoveryTrack>, Int, String) -> Unit,
    onOpenArtist: (String) -> Unit,
    onOpenAlbum: (DiscoveryAlbum) -> Unit
) {
    val palette = LocalLokalPalette.current
    var expandedShelf by remember { mutableStateOf<DiscoveryShelf?>(null) }
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(providerTitle, style = MaterialTheme.typography.titleLarge, color = palette.textPrimary)
                Text(subtitle, fontSize = LokalType.Small, color = palette.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            TextButton(onClick = onManage) {
                Text("Manage", color = palette.accent, fontSize = LokalType.Small)
            }
        }

        if (loading && feed == null) {
            Box(modifier = Modifier.fillMaxWidth().padding(vertical = 36.dp), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    CircularProgressIndicator(color = palette.accent, strokeWidth = 2.5.dp)
                    Text("Loading $providerTitle discovery…", fontSize = LokalType.Small, color = palette.textSecondary)
                }
            }
            return
        }

        if (feed == null || (feed.mixes.isEmpty() && feed.quickPicks.isEmpty() && feed.freshFinds.isEmpty() && feed.artists.isEmpty() && feed.albums.isEmpty())) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp)
                    .lokalSurface(cornerRadius = LokalRadius.Xl)
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(feed?.error ?: "No $providerTitle picks loaded yet.", fontSize = LokalType.Body, color = palette.textSecondary)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = onRefresh,
                        colors = ButtonDefaults.buttonColors(containerColor = palette.accent, contentColor = palette.onAccent)
                    ) { Text("Retry") }
                    OutlinedButton(onClick = onManage) { Text("Accounts", color = palette.textPrimary) }
                }
            }
            return
        }

        // Personalized Mixes / Shelves
        if (feed.mixes.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "MADE FOR YOU",
                    fontFamily = DMMonoFontFamily,
                    fontSize = 11.sp,
                    letterSpacing = 1.sp,
                    color = palette.textSecondary,
                    modifier = Modifier.padding(horizontal = 20.dp)
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 18.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    feed.mixes.forEach { shelf ->
                        Column(
                            modifier = Modifier
                                .width(154.dp)
                                .lokalSurface(cornerRadius = LokalRadius.Lg)
                                .clickable { expandedShelf = shelf }
                                .padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            TrackArtwork(
                                artworkUri = shelf.artworkUrl,
                                size = 134.dp,
                                cornerRadius = LokalRadius.Md,
                                seed = "${providerTitle}:${shelf.title}"
                            )
                            Text(shelf.title, fontSize = LokalType.Body, fontWeight = FontWeight.SemiBold, color = palette.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                "${shelf.tracks.size} tracks · ${shelf.subtitle}",
                                fontSize = LokalType.Caption,
                                color = palette.textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }

        // Quick Picks
        if (feed.quickPicks.isNotEmpty()) {
            Column(
                modifier = Modifier.padding(horizontal = 18.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    "QUICK PICKS",
                    fontFamily = DMMonoFontFamily,
                    fontSize = 11.sp,
                    letterSpacing = 1.sp,
                    color = palette.textSecondary,
                    modifier = Modifier.padding(horizontal = 2.dp)
                )
                feed.quickPicks.take(12).forEachIndexed { idx, tr ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(LokalRadius.Md))
                            .background(palette.surfaceCard.copy(alpha = 0.65f))
                            .clickable { onPlayQueue(feed.quickPicks, idx, "$providerTitle · Quick Picks") }
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        TrackArtwork(artworkUri = tr.artworkUrl, size = 44.dp, cornerRadius = 8.dp, seed = "${tr.artist}:${tr.title}")
                        Column(modifier = Modifier.weight(1f)) {
                            Text(tr.title, fontSize = LokalType.BodyLarge, fontWeight = FontWeight.SemiBold, color = palette.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(tr.artist, fontSize = LokalType.Small, color = palette.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Icon(Icons.Default.PlayArrow, null, tint = palette.accent, modifier = Modifier.size(20.dp))
                    }
                }
            }
        }

        // Fresh Finds
        if (feed.freshFinds.isNotEmpty()) {
            Column(
                modifier = Modifier.padding(horizontal = 18.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    "FRESH FINDS",
                    fontFamily = DMMonoFontFamily,
                    fontSize = 11.sp,
                    letterSpacing = 1.sp,
                    color = palette.textSecondary,
                    modifier = Modifier.padding(horizontal = 2.dp)
                )
                feed.freshFinds.take(16).forEachIndexed { idx, tr ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(LokalRadius.Md))
                            .background(palette.surfaceCard.copy(alpha = 0.55f))
                            .clickable { onPlayQueue(feed.freshFinds, idx, "$providerTitle · Fresh Finds") }
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        TrackArtwork(artworkUri = tr.artworkUrl, size = 42.dp, cornerRadius = 8.dp, seed = "${tr.artist}:${tr.title}")
                        Column(modifier = Modifier.weight(1f)) {
                            Text(tr.title, fontSize = LokalType.Body, fontWeight = FontWeight.SemiBold, color = palette.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                buildString {
                                    append(tr.artist)
                                    if (tr.album.isNotBlank()) append(" · ${tr.album}")
                                },
                                fontSize = LokalType.Caption,
                                color = palette.textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Icon(Icons.Default.PlayArrow, null, tint = palette.textSecondary, modifier = Modifier.size(18.dp))
                    }
                }
            }
        }

        // Full Mix / Playlist Tracklist Sheet (browse & play ALL tracks with full queue + 4-song prefetch!)
        expandedShelf?.let { shelf ->
            ModalBottomSheet(
                onDismissRequest = { expandedShelf = null },
                containerColor = palette.surfaceCard,
                dragHandle = { BottomSheetDefaults.DragHandle(color = Color.White.copy(alpha = 0.24f)) }
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp)
                        .padding(bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        TrackArtwork(artworkUri = shelf.artworkUrl, size = 56.dp, cornerRadius = 10.dp, seed = shelf.title)
                        Column(modifier = Modifier.weight(1f)) {
                            Text(shelf.title, style = MaterialTheme.typography.titleLarge, color = palette.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("${shelf.tracks.size} tracks · ${shelf.subtitle}", fontSize = LokalType.Small, color = palette.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Button(
                            onClick = {
                                if (shelf.tracks.isNotEmpty()) {
                                    onPlayQueue(shelf.tracks, 0, shelf.title)
                                    expandedShelf = null
                                }
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = palette.accent, contentColor = palette.onAccent),
                            shape = RoundedCornerShape(50)
                        ) {
                            Icon(Icons.Default.PlayArrow, null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Play", fontWeight = FontWeight.SemiBold)
                        }
                    }
                    LazyColumn(
                        modifier = Modifier.heightIn(max = 420.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        itemsIndexed(shelf.tracks, key = { idx, t -> "${t.id}_$idx" }) { idx, tr ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(LokalRadius.Md))
                                    .background(palette.surfaceElevated.copy(alpha = 0.55f))
                                    .clickable {
                                        onPlayQueue(shelf.tracks, idx, shelf.title)
                                        expandedShelf = null
                                    }
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Text(
                                    "${idx + 1}",
                                    fontFamily = DMMonoFontFamily,
                                    fontSize = LokalType.Caption,
                                    color = palette.textMuted,
                                    modifier = Modifier.width(24.dp)
                                )
                                TrackArtwork(artworkUri = tr.artworkUrl, size = 38.dp, cornerRadius = 6.dp, seed = "${tr.artist}:${tr.title}")
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(tr.title, fontSize = LokalType.Body, fontWeight = FontWeight.SemiBold, color = palette.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(tr.artist, fontSize = LokalType.Caption, color = palette.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                }
            }
        }

        // Top Albums
        if (feed.albums.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "TOP RELEASES",
                    fontFamily = DMMonoFontFamily,
                    fontSize = 11.sp,
                    letterSpacing = 1.sp,
                    color = palette.textSecondary,
                    modifier = Modifier.padding(horizontal = 20.dp)
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 18.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    feed.albums.take(12).forEach { al ->
                        Column(
                            modifier = Modifier
                                .width(136.dp)
                                .clickable { onOpenAlbum(al) },
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            TrackArtwork(artworkUri = al.artworkUrl, size = 136.dp, cornerRadius = LokalRadius.Md, seed = "${al.artist}:${al.title}")
                            Text(al.title, fontSize = LokalType.Small, fontWeight = FontWeight.SemiBold, color = palette.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(al.artist, fontSize = LokalType.Caption, color = palette.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }

        // Top Artists
        if (feed.artists.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "ARTISTS FOR YOU",
                    fontFamily = DMMonoFontFamily,
                    fontSize = 11.sp,
                    letterSpacing = 1.sp,
                    color = palette.textSecondary,
                    modifier = Modifier.padding(horizontal = 20.dp)
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 18.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    feed.artists.take(12).forEach { ar ->
                        Column(
                            modifier = Modifier
                                .width(92.dp)
                                .clickable { onOpenArtist(ar.name) },
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            TrackArtwork(artworkUri = ar.artworkUrl, size = 76.dp, cornerRadius = 38.dp, seed = ar.name)
                            Text(ar.name, fontSize = LokalType.Caption, fontWeight = FontWeight.SemiBold, color = palette.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DiscoveryProviderShelf(
    title: String,
    subtitle: String,
    connected: Boolean,
    connectLabel: String,
    mixes: List<SmartMix>,
    badgeText: String,
    onConnect: () -> Unit,
    onPlayMix: (SmartMix) -> Unit
) {
    val palette = LocalLokalPalette.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 18.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                Text(title, style = MaterialTheme.typography.titleLarge, color = palette.textPrimary)
                Text(subtitle, fontSize = LokalType.Small, color = palette.textSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            if (!connected) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(palette.accent)
                        .clickable(onClick = onConnect)
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Text(connectLabel, fontSize = LokalType.Small, fontWeight = FontWeight.SemiBold, color = palette.onAccent)
                }
            } else {
                Text(
                    "Connected",
                    fontSize = LokalType.Small,
                    fontFamily = DMMonoFontFamily,
                    color = palette.success,
                    modifier = Modifier.clickable(onClick = onConnect)
                )
            }
        }

        if (!connected) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .lokalSurface(cornerRadius = LokalRadius.Lg)
                    .padding(14.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Sign in via Settings → Accounts to sync personal mixes and match local tracks.",
                    fontSize = LokalType.Body,
                    color = palette.textSecondary,
                    modifier = Modifier.weight(1f).padding(end = 10.dp)
                )
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(palette.surfaceElevated)
                        .clickable(onClick = onConnect)
                        .padding(horizontal = 12.dp, vertical = 7.dp)
                ) {
                    Text("Account Setup", fontSize = LokalType.Small, fontWeight = FontWeight.SemiBold, color = palette.textPrimary)
                }
            }
        } else if (mixes.isNotEmpty()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                mixes.forEach { mix ->
                    val lead = mix.tracks.firstOrNull()
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .clickable { onPlayMix(mix) },
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .aspectRatio(1f)
                                .clip(RoundedCornerShape(LokalRadius.Md))
                        ) {
                            TrackArtwork(
                                artworkUri = lead?.artworkUri,
                                size = 180.dp,
                                cornerRadius = LokalRadius.Md,
                                seed = "${badgeText}_${mix.title}",
                                modifier = Modifier.fillMaxSize()
                            )
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopStart)
                                    .padding(8.dp)
                                    .clip(RoundedCornerShape(50))
                                    .background(Color.Black.copy(alpha = 0.62f))
                                    .padding(horizontal = 8.dp, vertical = 3.dp)
                            ) {
                                Text(badgeText, fontSize = LokalType.Micro, color = Color.White, fontWeight = FontWeight.Medium)
                            }
                        }
                        Text(mix.title, style = MaterialTheme.typography.titleMedium, color = palette.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("${mix.tracks.size} matched tracks", fontFamily = DMMonoFontFamily, fontSize = LokalType.Caption, color = palette.textSecondary)
                    }
                }
                if (mixes.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

private fun buildFlowQueue(tracks: List<Track>, config: FlowConfig, seedNonce: Int): List<Track> {
    if (tracks.isEmpty()) return emptyList()
    val filtered = tracks.filter { t ->
        if (t.id in config.bannedTrackIds) return@filter false
        if (config.losslessOnly && !t.qualityTier.contains("Lossless", ignoreCase = true)) return@filter false
        if (t.genre.isNotBlank() && t.genre in config.excludedGenres) return@filter false
        true
    }.ifEmpty { tracks }

    val wantDeepCuts = config.discoveryAxis >= 55
    return filtered.sortedByDescending { t ->
        var score = 0.0
        if (t.liked) score += if (wantDeepCuts) 0.5 else 2.2
        score += if (wantDeepCuts) {
            if (t.playCount == 0L) 3.0 else 1.0 / (t.playCount + 1.0)
        } else {
            (t.playCount.coerceAtMost(20)) * 0.25
        }
        if (config.mood == FlowMood.AUDIOPHILE && t.qualityTier.contains("Lossless", ignoreCase = true)) {
            score += 3.0
        }
        val jitter = (abs((t.id.hashCode() * 31 + seedNonce * 131)) % 100) / 50.0
        score + jitter
    }
}
