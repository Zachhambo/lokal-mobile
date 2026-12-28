package com.lokal.music.nativeapp.ui.screens

import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.automirrored.filled.PlaylistPlay
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import com.lokal.music.nativeapp.audio.LokalUiState
import com.lokal.music.nativeapp.audio.PlayerController
import com.lokal.music.nativeapp.model.DetailDestination
import com.lokal.music.nativeapp.model.OnlineAlbumPage
import com.lokal.music.nativeapp.model.OnlineArtistPage
import com.lokal.music.nativeapp.model.OnlineCatalogueAlbum
import com.lokal.music.nativeapp.model.OnlineCatalogueTrack
import com.lokal.music.nativeapp.model.Track
import com.lokal.music.nativeapp.model.splitArtistCredits
import com.lokal.music.nativeapp.ui.components.LocalInvertTrackSwipe
import com.lokal.music.nativeapp.ui.components.SwipeAction
import com.lokal.music.nativeapp.ui.components.SwipeActionRow
import com.lokal.music.nativeapp.ui.components.TrackArtwork
import com.lokal.music.nativeapp.ui.theme.DMMonoFontFamily
import com.lokal.music.nativeapp.ui.theme.LocalLokalPalette
import com.lokal.music.nativeapp.ui.theme.LocalReducedMotion
import com.lokal.music.nativeapp.ui.theme.lokalSurface
import kotlinx.coroutines.launch

private data class MergedTrackEntry(
    val title: String,
    val artist: String,
    val album: String,
    val artworkUrl: String?,
    val durationMs: Long,
    val trackNumber: Int?,
    val discNumber: Int?,
    val previewUrl: String?,
    val owned: Track?
)

private fun normKey(s: String): String =
    s.lowercase().replace(Regex("[^a-z0-9]+"), " ").trim()

private fun formatRunningTime(tracks: List<Track>): String {
    val totalMin = (tracks.sumOf { it.durationMs.coerceAtLeast(0L) } / 60_000L)
    return if (totalMin >= 60) "${totalMin / 60} hr ${totalMin % 60} min" else "$totalMin min"
}

private fun releaseKindLabel(kind: String): String = when (kind) {
    "album" -> "Albums"
    "ep" -> "EPs"
    "single" -> "Singles"
    "compilation" -> "Compilations"
    "live" -> "Live"
    "feature" -> "Features"
    else -> "Releases"
}

private val RELEASE_KIND_ORDER = listOf("album", "ep", "single", "compilation", "live", "feature")

/**
 * Full-screen 1:1 port of Flutter's `LokalMusicDetailPage` + `LokalDetailHeader`:
 * - Stationary edge-to-edge hero artwork with smooth wash into theme background
 * - Progressive top frost overlay with Back, fading title, Online Globe toggle, More menu
 * - Apple Music stylized transparent PNG artist logo (falls back smoothly to bold display text)
 * - Full merged local + online Top Songs / Album tracklist with "In library" check icon
 * - Categorized horizontal discography carousels (Albums, EPs, Singles, Compilations, Live, Features)
 * - Artist Biography & More by Artist
 * - Fullscreen pinch-to-zoom artwork viewer
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MusicDetailScreen(
    destination: DetailDestination,
    state: LokalUiState,
    controller: PlayerController,
    onBack: () -> Unit,
    onNavigate: (DetailDestination) -> Unit,
    onAddToPlaylist: (Track) -> Unit
) {
    val palette = LocalLokalPalette.current
    val reducedMotion = LocalReducedMotion.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val config = LocalConfiguration.current
    val listState = rememberLazyListState()

    val isArtist = destination is DetailDestination.Artist
    val title = when (destination) {
        is DetailDestination.Artist -> destination.name
        is DetailDestination.Album -> destination.title
    }
    val artistName = when (destination) {
        is DetailDestination.Artist -> destination.name
        is DetailDestination.Album -> destination.artist
    }

    val autoOnlinePref = androidx.compose.ui.platform.LocalContext.current
        .getSharedPreferences("lokal_ui", android.content.Context.MODE_PRIVATE)
        .getBoolean("auto_online_albums", true)
    var onlineEnabled by remember(destination) { mutableStateOf(destination.let {
        autoOnlinePref && when (it) {
            is DetailDestination.Artist -> it.initialOnline
            is DetailDestination.Album -> it.initialOnline
        }
    }) }
    var onlineLoading by remember(destination) { mutableStateOf(false) }
    var onlineError by remember(destination) { mutableStateOf<String?>(null) }
    var artistPage by remember(destination) { mutableStateOf<OnlineArtistPage?>(null) }
    var albumPage by remember(destination) { mutableStateOf<OnlineAlbumPage?>(null) }
    var showAllSongs by remember(destination) { mutableStateOf(false) }
    var showMoreMenu by remember { mutableStateOf(false) }
    var showArtworkViewer by remember { mutableStateOf(false) }
    var busyTrackKey by remember { mutableStateOf<String?>(null) }

    BackHandler {
        when {
            showArtworkViewer -> showArtworkViewer = false
            showMoreMenu -> showMoreMenu = false
            else -> onBack()
        }
    }

    val localTracks = remember(state.tracks, destination) {
        val wantedArtist = normKey(artistName)
        val wantedPrimary = splitArtistCredits(artistName).firstOrNull()?.let(::normKey).orEmpty()
        val wantedTitle = normKey(title)
        if (isArtist) {
            state.tracks.filter {
                val a = normKey(it.artist)
                a == wantedArtist || a.contains(wantedArtist) ||
                    splitArtistCredits(it.artist).any { c -> normKey(c) == wantedArtist }
            }.sortedByDescending { it.playCount }
        } else {
            // Issue #688: include every track from the same album (even tracks listing featured/collab artists!)
            val matchingFolders = state.tracks
                .filter {
                    normKey(it.album) == wantedTitle &&
                        it.folderPath.isNotBlank() &&
                        !it.folderPath.equals("Music", ignoreCase = true) &&
                        (wantedPrimary.isEmpty() || splitArtistCredits(it.artist).any { c -> normKey(c) == wantedPrimary })
                }
                .map { it.folderPath.replace('\\', '/').trimEnd('/').lowercase() }
                .toSet()
            state.tracks.filter {
                val trackFolder = it.folderPath.replace('\\', '/').trimEnd('/').lowercase()
                normKey(it.album) == wantedTitle && (
                    wantedPrimary.isEmpty() ||
                        normKey(it.artist) == wantedArtist ||
                        splitArtistCredits(it.artist).any { c -> normKey(c) == wantedPrimary } ||
                        (trackFolder.isNotBlank() && trackFolder in matchingFolders)
                    )
            }
        }
    }

    val localGroupsByAlbum = remember(state.tracks, artistName) {
        val ak = normKey(artistName)
        state.tracks
            .filter { ak.isNotEmpty() && (normKey(it.artist) == ak || normKey(it.artist).contains(ak)) }
            .groupBy { it.album.ifBlank { "Unknown Album" } }
            .entries
            .map { (alb, list) ->
                OnlineCatalogueAlbum(
                    id = "",
                    title = alb,
                    artist = list.first().artist,
                    artworkUrl = list.firstOrNull { !it.artworkUri.isNullOrBlank() }?.artworkUri.orEmpty(),
                    year = list.firstOrNull { it.year > 0 }?.year,
                    trackCount = list.size,
                    kind = "album"
                )
            }
            .sortedByDescending { it.year ?: 0 }
    }

    fun triggerOnlineLoad(forceRefresh: Boolean = false) {
        if (!onlineEnabled) return
        scope.launch {
            onlineLoading = true
            onlineError = null
            when (destination) {
                is DetailDestination.Artist -> {
                    val knownTitles = localTracks.take(40).flatMap {
                        listOfNotNull(it.title, it.album.takeIf { a -> a.isNotBlank() })
                    }
                    controller.fetchOnlineArtistPage(
                        artist = destination.name,
                        knownTitles = knownTitles,
                        appleArtistId = destination.appleArtistId,
                        refresh = forceRefresh
                    ).onSuccess { artistPage = it }
                        .onFailure { onlineError = it.message ?: "Could not load online catalogue." }
                }
                is DetailDestination.Album -> {
                    controller.fetchOnlineAlbumPage(
                        title = destination.title,
                        artist = destination.artist,
                        collectionId = destination.collectionId,
                        refresh = forceRefresh
                    ).onSuccess { albumPage = it }
                        .onFailure { onlineError = it.message ?: "Could not load online album." }
                }
            }
            onlineLoading = false
        }
    }

    LaunchedEffect(destination, onlineEnabled) {
        if (onlineEnabled) triggerOnlineLoad(forceRefresh = false)
    }

    // Merge online & local tracks cleanly (matching Flutter `_entries`)
    val mergedTracks = remember(localTracks, artistPage, albumPage, onlineEnabled, isArtist) {
        val out = mutableListOf<MergedTrackEntry>()
        val seenKeys = mutableSetOf<String>()
        val seenOwnedIds = mutableSetOf<String>()
        val onlineList: List<OnlineCatalogueTrack> = if (onlineEnabled) {
            if (isArtist) artistPage?.topSongs.orEmpty() else albumPage?.tracks.orEmpty()
        } else emptyList()

        for (ot in onlineList) {
            val k = "${normKey(ot.title)}|${normKey(ot.artist)}"
            if (!seenKeys.add(k)) continue
            val ownedMatch = localTracks.firstOrNull {
                normKey(it.title) == normKey(ot.title) && it.id !in seenOwnedIds
            }
            if (ownedMatch != null) seenOwnedIds.add(ownedMatch.id)
            out.add(
                MergedTrackEntry(
                    title = ot.title,
                    artist = ot.artist,
                    album = ot.album,
                    artworkUrl = ownedMatch?.artworkUri ?: ot.artworkUrl.takeIf { it.isNotBlank() },
                    durationMs = ownedMatch?.durationMs ?: ot.durationMs,
                    trackNumber = ot.trackNumber,
                    discNumber = ot.discNumber,
                    previewUrl = ot.previewUrl,
                    owned = ownedMatch
                )
            )
        }
        for (lt in localTracks) {
            if (!seenOwnedIds.add(lt.id)) continue
            val k = "${normKey(lt.title)}|${normKey(lt.artist)}"
            if (!seenKeys.add(k)) continue
            out.add(
                MergedTrackEntry(
                    title = lt.title,
                    artist = lt.artist,
                    album = lt.album,
                    artworkUrl = lt.artworkUri,
                    durationMs = lt.durationMs,
                    trackNumber = null,
                    discNumber = null,
                    previewUrl = null,
                    owned = lt
                )
            )
        }
        out
    }

    val mergedAlbums = remember(artistPage, albumPage, localGroupsByAlbum, onlineEnabled, isArtist, title) {
        val out = mutableListOf<OnlineCatalogueAlbum>()
        val seen = mutableSetOf<String>()
        val onlineSource = if (onlineEnabled) {
            if (isArtist) artistPage?.albums.orEmpty() else albumPage?.moreByArtist.orEmpty()
        } else emptyList()
        for (a in onlineSource) {
            val k = normKey(a.title)
            if (k == normKey(title) && !isArtist) continue
            if (seen.add(a.id.ifBlank { k })) {
                out.add(a)
            }
        }
        for (la in localGroupsByAlbum) {
            val k = normKey(la.title)
            if (!isArtist && k == normKey(title)) continue
            if (out.none { normKey(it.title) == k }) out.add(la)
        }
        out
    }

    val localCover = localTracks.firstOrNull { !it.artworkUri.isNullOrBlank() }?.artworkUri
    val heroImageUrl = when (destination) {
        is DetailDestination.Artist -> {
            (if (onlineEnabled) artistPage?.heroUrl else null)
                ?: artistPage?.heroUrl
                ?: localCover
        }
        is DetailDestination.Album -> {
            (if (onlineEnabled) albumPage?.artworkUrl?.takeIf { it.isNotBlank() } else null)
                ?: destination.artworkUrl?.takeIf { it.isNotBlank() }
                ?: localCover
        }
    }
    val logoUrl = if (isArtist && onlineEnabled) artistPage?.logoUrl else null
    val logoAspect = (artistPage?.logoAspect ?: 1f).coerceIn(0.4f, 6f)

    val displayYear = when (destination) {
        is DetailDestination.Album -> albumPage?.year ?: destination.year.takeIf { it > 0 } ?: localTracks.firstOrNull { it.year > 0 }?.year
        is DetailDestination.Artist -> null
    }
    val metadataLine = if (isArtist) {
        if (localTracks.isEmpty()) null else "${localTracks.size} songs in library"
    } else {
        buildList {
            displayYear?.let { add(it.toString()) }
            add("${mergedTracks.size} songs")
            if (localTracks.isNotEmpty() && localTracks.size >= mergedTracks.size) {
                add(formatRunningTime(localTracks))
            }
            albumPage?.genre?.takeIf { it.isNotBlank() }?.let { add(it) }
        }.joinToString("  ·  ")
    }

    val isFollowed = isArtist && state.followedArtists.any { it.equals(artistName, ignoreCase = true) }
    val isSavedAlbum = !isArtist && state.savedOnlineAlbums.any {
        it.title.equals(title, ignoreCase = true) && it.artist.equals(artistName, ignoreCase = true)
    }
    val allLiked = localTracks.isNotEmpty() && localTracks.all { it.liked }

    val topInset = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val heroHeight = (config.screenHeightDp * 0.48f).coerceIn(330f, 470f).dp + topInset
    val showFloatingTitle by remember {
        derivedStateOf {
            listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 380
        }
    }
    // Issue #689: fade stationary hero smoothly to 0 as user scrolls past it so corners never peek behind song rows!
    val heroAlpha by remember(heroHeight) {
        derivedStateOf {
            if (listState.firstVisibleItemIndex > 0) 0f
            else (1f - (listState.firstVisibleItemScrollOffset / (heroHeight.value * 2.4f))).coerceIn(0f, 1f)
        }
    }

    fun playEntry(entry: MergedTrackEntry, queue: List<MergedTrackEntry>) {
        if (entry.owned != null) {
            val ownedQueue = queue.mapNotNull { it.owned }
            val idx = ownedQueue.indexOfFirst { it.id == entry.owned.id }.coerceAtLeast(0)
            controller.playQueue(ownedQueue, idx, source = title)
        } else {
            val key = "${entry.artist}:${entry.title}"
            busyTrackKey = key
            scope.launch {
                val ok = controller.playOnlineCatalogueTrack(
                    title = entry.title,
                    artist = entry.artist,
                    album = entry.album,
                    artworkUrl = entry.artworkUrl,
                    durationMs = entry.durationMs,
                    previewUrl = entry.previewUrl
                )
                busyTrackKey = null
                if (!ok) {
                    Toast.makeText(context, "Could not resolve a stream for ${entry.title}.", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    fun playAll(shuffle: Boolean) {
        if (localTracks.isNotEmpty()) {
            if (shuffle) controller.playSmartShuffled(localTracks, source = title)
            else controller.playQueue(localTracks, 0, source = title)
        } else if (mergedTracks.isNotEmpty()) {
            val pick = if (shuffle) mergedTracks.random() else mergedTracks.first()
            playEntry(pick, mergedTracks)
        }
    }

    val visibleSongs = if (isArtist && !showAllSongs) mergedTracks.take(5) else mergedTracks

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.obsidianBg)
    ) {
        // Stationary full-bleed hero artwork (+ Apple Music artist motion video when available)
        val artistMotionUrl = if (isArtist && onlineEnabled && state.motionCoversEnabled && !state.ecoDataMode && !reducedMotion) {
            artistPage?.motionUrl?.takeIf { it.isNotBlank() }
        } else null
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(heroHeight)
                .graphicsLayer { alpha = heroAlpha }
        ) {
            if (!heroImageUrl.isNullOrBlank()) {
                AsyncImage(
                    model = heroImageUrl,
                    contentDescription = title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.linearGradient(
                                listOf(palette.surfaceElevated, palette.obsidianBg)
                            )
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (isArtist) Icons.Default.Person else Icons.Default.Album,
                        contentDescription = null,
                        tint = palette.textMuted.copy(alpha = 0.35f),
                        modifier = Modifier.size(96.dp)
                    )
                }
            }
            if (!artistMotionUrl.isNullOrBlank()) {
                MotionCoverVideo(
                    url = artistMotionUrl,
                    playing = true,
                    modifier = Modifier.fillMaxSize()
                )
            }
            // Smooth hero wash into page background
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            0.00f to Color.Black.copy(alpha = 0.25f),
                            0.48f to Color.Transparent,
                            0.78f to palette.obsidianBg.copy(alpha = 0.58f),
                            1.00f to palette.obsidianBg
                        )
                    )
            )
        }

        // Scrollable detail content
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = 175.dp)
        ) {
            // Transparent hero title spacer (tappable to view fullscreen artwork)
            item {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(heroHeight)
                        .clickable(enabled = !heroImageUrl.isNullOrBlank()) { showArtworkViewer = true }
                ) {
                    Column(
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .fillMaxWidth()
                            .padding(horizontal = 24.dp, vertical = 16.dp)
                    ) {
                        Text(
                            text = if (isArtist) "ARTIST" else "ALBUM",
                            fontFamily = DMMonoFontFamily,
                            fontSize = 11.sp,
                            letterSpacing = 1.2.sp,
                            color = Color.White.copy(alpha = 0.78f)
                        )
                        Spacer(Modifier.height(8.dp))

                        // Apple Music stylized transparent PNG artist logo (falls back smoothly to ExtraBold text)
                        if (isArtist && !logoUrl.isNullOrBlank()) {
                            val maxW = (config.screenWidthDp - 48) * 0.82f
                            val desiredH = (maxW / logoAspect).coerceIn(58f, heroHeight.value * 0.28f)
                            AsyncImage(
                                model = logoUrl,
                                contentDescription = title,
                                contentScale = ContentScale.Fit,
                                alignment = Alignment.CenterStart,
                                modifier = Modifier
                                    .width(maxW.dp)
                                    .height(desiredH.dp)
                            )
                        } else {
                            Text(
                                text = title,
                                fontSize = if (isArtist) 40.sp else 30.sp,
                                lineHeight = if (isArtist) 42.sp else 34.sp,
                                fontWeight = FontWeight.ExtraBold,
                                letterSpacing = (-1.2).sp,
                                color = Color.White,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        if (!isArtist && artistName.isNotBlank()) {
                            Spacer(Modifier.height(8.dp))
                            val albumArtists = remember(artistName) { splitArtistCredits(artistName) }
                            Row(
                                modifier = Modifier.horizontalScroll(rememberScrollState()),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                albumArtists.forEachIndexed { idx, singleArtist ->
                                    if (idx > 0) {
                                        Text(", ", fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = palette.accent.copy(alpha = 0.72f))
                                    }
                                    Text(
                                        text = singleArtist,
                                        fontSize = 17.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = palette.accent,
                                        modifier = Modifier.clickable {
                                            onNavigate(DetailDestination.Artist(name = singleArtist, initialOnline = onlineEnabled))
                                        }
                                    )
                                }
                            }
                        }

                        if (!metadataLine.isNullOrBlank()) {
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = metadataLine,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                                color = Color.White.copy(alpha = 0.72f),
                                maxLines = 2
                            )
                        }
                    }
                }
            }

            // Solid body background starting right below the hero
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(palette.obsidianBg)
                        .padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 14.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Button(
                            onClick = { playAll(shuffle = false) },
                            enabled = mergedTracks.isNotEmpty(),
                            colors = ButtonDefaults.buttonColors(containerColor = palette.accent, contentColor = palette.onAccent),
                            shape = RoundedCornerShape(19.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(56.dp)
                        ) {
                            Icon(Icons.Default.PlayArrow, null, modifier = Modifier.size(26.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Play", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                        }
                        Box(
                            modifier = Modifier
                                .size(56.dp)
                                .clip(CircleShape)
                                .background(palette.surfaceCard)
                                .border(1.dp, palette.border, CircleShape)
                                .clickable(enabled = mergedTracks.isNotEmpty()) { playAll(shuffle = true) },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Default.Shuffle, "Shuffle", tint = palette.textPrimary, modifier = Modifier.size(24.dp))
                        }
                        Box(
                            modifier = Modifier
                                .size(56.dp)
                                .clip(CircleShape)
                                .background(if (isFollowed || isSavedAlbum) palette.accent.copy(alpha = 0.16f) else palette.surfaceCard)
                                .border(1.dp, if (isFollowed || isSavedAlbum) palette.accent.copy(alpha = 0.45f) else palette.border, CircleShape)
                                .clickable {
                                    if (isArtist) {
                                        controller.toggleFollowArtist(artistName)
                                    } else {
                                        controller.toggleSaveOnlineAlbum(
                                            OnlineCatalogueAlbum(
                                                id = (destination as DetailDestination.Album).collectionId ?: albumPage?.collectionId.orEmpty(),
                                                title = title,
                                                artist = artistName,
                                                artworkUrl = heroImageUrl.orEmpty(),
                                                year = displayYear,
                                                trackCount = mergedTracks.size,
                                                kind = "album",
                                                url = albumPage?.url.orEmpty()
                                            )
                                        )
                                    }
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = if (isArtist) {
                                    if (isFollowed) Icons.Default.Star else Icons.Default.StarBorder
                                } else {
                                    if (isSavedAlbum) Icons.Default.Favorite else Icons.Default.FavoriteBorder
                                },
                                contentDescription = if (isArtist) "Follow artist" else "Save album",
                                tint = if (isFollowed || isSavedAlbum) palette.accent else palette.textPrimary,
                                modifier = Modifier.size(24.dp)
                            )
                        }
                    }

                    onlineError?.let { err ->
                        Spacer(Modifier.height(10.dp))
                        Text(err, fontSize = 12.sp, color = palette.warning)
                    }
                }
            }

            // Artist Featured Release card
            if (isArtist && mergedAlbums.isNotEmpty()) {
                val featured = mergedAlbums.first()
                item {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(palette.obsidianBg)
                            .padding(horizontal = 20.dp, vertical = 6.dp)
                            .lokalSurface(cornerRadius = 22.dp)
                            .clickable {
                                onNavigate(
                                    DetailDestination.Album(
                                        title = featured.title,
                                        artist = featured.artist,
                                        year = featured.year ?: 0,
                                        collectionId = featured.id.takeIf { it.isNotBlank() },
                                        artworkUrl = featured.artworkUrl.takeIf { it.isNotBlank() },
                                        initialOnline = onlineEnabled
                                    )
                                )
                            }
                            .padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        TrackArtwork(
                            artworkUri = featured.artworkUrl.takeIf { it.isNotBlank() },
                            size = 76.dp,
                            cornerRadius = 14.dp,
                            seed = "${featured.artist}:${featured.title}"
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                featured.year?.toString() ?: "FEATURED RELEASE",
                                fontFamily = DMMonoFontFamily,
                                fontSize = 11.sp,
                                color = palette.textSecondary
                            )
                            Spacer(Modifier.height(3.dp))
                            Text(
                                featured.title,
                                fontSize = 17.sp,
                                fontWeight = FontWeight.ExtraBold,
                                color = palette.textPrimary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                releaseKindLabel(featured.kind).removeSuffix("s"),
                                fontSize = 12.sp,
                                color = palette.textSecondary
                            )
                        }
                        Icon(Icons.Default.ChevronRight, null, tint = palette.textMuted)
                    }
                }
            }

            // Section Title: Top Songs / Songs
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(palette.obsidianBg)
                        .padding(start = 24.dp, end = 16.dp, top = 20.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = if (isArtist) "Top songs" else "Songs",
                        fontSize = 21.sp,
                        fontWeight = FontWeight.Bold,
                        color = palette.textPrimary
                    )
                    if (isArtist && mergedTracks.size > 5) {
                        TextButton(onClick = { showAllSongs = !showAllSongs }) {
                            Text(if (showAllSongs) "Hide" else "See all", color = palette.accent)
                        }
                    }
                }
            }

            if (visibleSongs.isEmpty() && !onlineLoading) {
                item {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(palette.obsidianBg)
                            .padding(32.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(Icons.Default.MusicNote, null, tint = palette.textMuted, modifier = Modifier.size(36.dp))
                        Text(
                            if (onlineEnabled) "No matching tracks found." else "Enable online mode (globe icon) to load catalogue.",
                            fontSize = 13.sp,
                            color = palette.textSecondary
                        )
                    }
                }
            }

            itemsIndexed(visibleSongs, key = { idx, e -> "${e.artist}_${e.title}_$idx" }) { idx, entry ->
                val isBusy = busyTrackKey == "${entry.artist}:${entry.title}"
                val isActive = entry.owned != null && state.currentTrack?.id == entry.owned.id
                val invertSwipe = LocalInvertTrackSwipe.current
                val queueTrackForSwipe: () -> Track = {
                    entry.owned ?: Track(
                        id = "cat:${entry.artist}:${entry.title}",
                        title = entry.title,
                        artist = entry.artist,
                        album = entry.album,
                        durationMs = entry.durationMs,
                        uri = entry.previewUrl.orEmpty(),
                        artworkUri = entry.artworkUrl,
                        codec = "stream",
                        qualityTier = "Stream",
                        isRemoteStream = true
                    )
                }
                val doPlayNext: () -> Unit = {
                    if (entry.owned != null) {
                        controller.playNext(entry.owned)
                        Toast.makeText(context, "Playing next: ${entry.title}", Toast.LENGTH_SHORT).show()
                    } else if (!entry.previewUrl.isNullOrBlank()) {
                        controller.playNext(queueTrackForSwipe())
                        Toast.makeText(context, "Playing next: ${entry.title}", Toast.LENGTH_SHORT).show()
                    } else {
                        Toast.makeText(context, "Stream resolution needed — tap to play", Toast.LENGTH_SHORT).show()
                    }
                }
                val doAddQueue: () -> Unit = {
                    if (entry.owned != null) {
                        controller.addToQueue(entry.owned)
                        Toast.makeText(context, "Added to queue: ${entry.title}", Toast.LENGTH_SHORT).show()
                    } else if (!entry.previewUrl.isNullOrBlank()) {
                        controller.addToQueue(queueTrackForSwipe())
                        Toast.makeText(context, "Added to queue: ${entry.title}", Toast.LENGTH_SHORT).show()
                    } else {
                        Toast.makeText(context, "Stream resolution needed — tap to play", Toast.LENGTH_SHORT).show()
                    }
                }
                val swipeRightAction = if (invertSwipe) {
                    SwipeAction(Icons.AutoMirrored.Filled.PlaylistAdd, "Add to queue", palette.accent, doAddQueue)
                } else {
                    SwipeAction(Icons.AutoMirrored.Filled.PlaylistPlay, "Play next", palette.accent, doPlayNext)
                }
                val swipeLeftAction = if (invertSwipe) {
                    SwipeAction(Icons.AutoMirrored.Filled.PlaylistPlay, "Play next", palette.accent, doPlayNext)
                } else {
                    SwipeAction(Icons.AutoMirrored.Filled.PlaylistAdd, "Add to queue", palette.accent, doAddQueue)
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(palette.obsidianBg)
                ) {
                    SwipeActionRow(
                        startToEnd = swipeRightAction,
                        endToStart = swipeLeftAction
                    ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(palette.obsidianBg)
                        .clickable(enabled = !isBusy) { playEntry(entry, mergedTracks) }
                        .padding(horizontal = 20.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    if (isArtist) {
                        TrackArtwork(
                            artworkUri = entry.artworkUrl,
                            size = 48.dp,
                            cornerRadius = 9.dp,
                            seed = "${entry.artist}:${entry.title}"
                        )
                    } else {
                        Box(modifier = Modifier.width(28.dp), contentAlignment = Alignment.Center) {
                            Text(
                                text = (entry.trackNumber ?: (idx + 1)).toString(),
                                fontFamily = DMMonoFontFamily,
                                fontSize = 13.sp,
                                color = if (isActive) palette.accent else palette.textSecondary
                            )
                        }
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = entry.title,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = if (isActive) palette.accent else palette.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = if (isArtist && entry.album.isNotBlank()) entry.album else entry.artist,
                            fontSize = 12.sp,
                            color = palette.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (isBusy) {
                        CircularProgressIndicator(strokeWidth = 2.dp, color = palette.accent, modifier = Modifier.size(18.dp))
                    } else if (entry.owned != null) {
                        Icon(Icons.Default.CheckCircle, "In library", tint = palette.accent, modifier = Modifier.size(17.dp))
                    }
                    if (entry.owned != null) {
                        IconButton(onClick = { onAddToPlaylist(entry.owned) }, modifier = Modifier.size(32.dp)) {
                            Icon(Icons.Default.MoreVert, "More", tint = palette.textMuted, modifier = Modifier.size(18.dp))
                        }
                    }
                }
                }
                }
            }

            // Categorized Discography Carousels (Artist page: Albums, EPs, Singles, Compilations, Live, Features)
            if (isArtist) {
                RELEASE_KIND_ORDER.forEach { kind ->
                    val sectionAlbums = mergedAlbums.filter { it.kind == kind }
                    if (sectionAlbums.isNotEmpty()) {
                        item(key = "discog_$kind") {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(palette.obsidianBg)
                            ) {
                                Text(
                                    text = releaseKindLabel(kind),
                                    fontSize = 21.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = palette.textPrimary,
                                    modifier = Modifier.padding(start = 24.dp, end = 16.dp, top = 24.dp, bottom = 12.dp)
                                )
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .horizontalScroll(rememberScrollState())
                                        .padding(horizontal = 20.dp),
                                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                                ) {
                                    sectionAlbums.forEach { alb ->
                                        DetailAlbumCard(alb) {
                                            onNavigate(
                                                DetailDestination.Album(
                                                    title = alb.title,
                                                    artist = alb.artist,
                                                    year = alb.year ?: 0,
                                                    collectionId = alb.id.takeIf { it.isNotBlank() },
                                                    artworkUrl = alb.artworkUrl.takeIf { it.isNotBlank() },
                                                    initialOnline = onlineEnabled
                                                )
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            } else if (mergedAlbums.isNotEmpty()) {
                // Album page: More by {artist}
                item {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(palette.obsidianBg)
                    ) {
                        Text(
                            text = "More by $artistName",
                            fontSize = 21.sp,
                            fontWeight = FontWeight.Bold,
                            color = palette.textPrimary,
                            modifier = Modifier.padding(start = 24.dp, end = 16.dp, top = 24.dp, bottom = 12.dp)
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                                .padding(horizontal = 20.dp),
                            horizontalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            mergedAlbums.forEach { alb ->
                                DetailAlbumCard(alb) {
                                    onNavigate(
                                        DetailDestination.Album(
                                            title = alb.title,
                                            artist = alb.artist,
                                            year = alb.year ?: 0,
                                            collectionId = alb.id.takeIf { it.isNotBlank() },
                                            artworkUrl = alb.artworkUrl.takeIf { it.isNotBlank() },
                                            initialOnline = onlineEnabled
                                        )
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Artist Biography
            val bio = if (isArtist && onlineEnabled) artistPage?.biography else null
            if (!bio.isNullOrBlank()) {
                item {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(palette.obsidianBg)
                            .padding(horizontal = 24.dp, vertical = 22.dp)
                    ) {
                        Text("About", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = palette.textPrimary)
                        Spacer(Modifier.height(6.dp))
                        Text(bio, fontSize = 14.sp, lineHeight = 20.sp, color = palette.textSecondary)
                    }
                }
            }

            // Album copyright footer
            val copyright = if (!isArtist && onlineEnabled) albumPage?.copyright else null
            if (!copyright.isNullOrBlank()) {
                item {
                    Text(
                        text = copyright,
                        fontSize = 11.sp,
                        color = palette.textMuted,
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(palette.obsidianBg)
                            .padding(horizontal = 24.dp, vertical = 14.dp)
                    )
                }
            }
        }

        // Progressive floating top bar overlay
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(if (showFloatingTitle) palette.obsidianBg.copy(alpha = 0.90f) else Color.Transparent)
                .statusBarsPadding()
                .padding(horizontal = 16.dp, vertical = 10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .clickable(role = androidx.compose.ui.semantics.Role.Button, onClick = onBack),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.34f))
                            .border(1.dp, Color.White.copy(alpha = 0.18f), CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Default.ArrowBack, "Back", tint = Color.White, modifier = Modifier.size(20.dp))
                    }
                }

                AnimatedVisibility(
                    visible = showFloatingTitle,
                    enter = fadeIn(),
                    exit = fadeOut(),
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        text = title,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                        color = palette.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (!showFloatingTitle) Spacer(Modifier.weight(1f))

                // Online Catalogue Globe Toggle
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .clickable(enabled = !onlineLoading, role = androidx.compose.ui.semantics.Role.Button) { onlineEnabled = !onlineEnabled },
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(if (onlineEnabled) palette.accent.copy(alpha = 0.28f) else Color.Black.copy(alpha = 0.34f))
                            .border(1.dp, if (onlineEnabled) palette.accent.copy(alpha = 0.55f) else Color.White.copy(alpha = 0.18f), CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        if (onlineLoading) {
                            CircularProgressIndicator(strokeWidth = 2.dp, color = Color.White, modifier = Modifier.size(18.dp))
                        } else {
                            Icon(
                                imageVector = Icons.Default.Language,
                                contentDescription = if (onlineEnabled) "Disable online catalogue" else "Enable online catalogue",
                                tint = if (onlineEnabled) palette.accent else Color.White,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }

                // More menu
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .clickable(role = androidx.compose.ui.semantics.Role.Button) { showMoreMenu = true },
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.34f))
                            .border(1.dp, Color.White.copy(alpha = 0.18f), CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Default.MoreHoriz, "More", tint = Color.White, modifier = Modifier.size(20.dp))
                    }
                }
            }
        }
    }

    // More options bottom sheet
    if (showMoreMenu) {
        ModalBottomSheet(
            onDismissRequest = { showMoreMenu = false },
            containerColor = palette.surfaceElevated
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(title, fontSize = 18.sp, fontWeight = FontWeight.Bold, color = palette.textPrimary, modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp))
                if (localTracks.isNotEmpty()) {
                    DetailMenuItem(Icons.Default.QueueMusic, "Add all to queue") {
                        localTracks.forEach { controller.addToQueue(it) }
                        showMoreMenu = false
                        Toast.makeText(context, "Added ${localTracks.size} songs to queue", Toast.LENGTH_SHORT).show()
                    }
                    DetailMenuItem(if (allLiked) Icons.Default.Favorite else Icons.Default.FavoriteBorder, if (allLiked) "Unlike all" else "Like all") {
                        localTracks.forEach { t -> if (t.liked == allLiked) controller.toggleLike(t.id) }
                        showMoreMenu = false
                    }
                    DetailMenuItem(Icons.Default.PlaylistAdd, "Add first track to playlist") {
                        showMoreMenu = false
                        onAddToPlaylist(localTracks.first())
                    }
                }
                if (onlineEnabled) {
                    DetailMenuItem(Icons.Default.Refresh, "Refresh online catalogue") {
                        showMoreMenu = false
                        triggerOnlineLoad(forceRefresh = true)
                    }
                }
                DetailMenuItem(Icons.Default.Share, "Share") {
                    showMoreMenu = false
                    val shareUrl = if (isArtist) artistPage?.url.orEmpty() else albumPage?.url.orEmpty()
                    val text = buildString {
                        append(title)
                        if (!isArtist) append(" — $artistName")
                        if (shareUrl.isNotBlank()) append("\n$shareUrl")
                    }
                    val intent = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_TEXT, text)
                    }
                    context.startActivity(Intent.createChooser(intent, "Share"))
                }
            }
        }
    }

    // Fullscreen pinch-to-zoom artwork viewer
    if (showArtworkViewer && !heroImageUrl.isNullOrBlank()) {
        var scale by remember { mutableFloatStateOf(1f) }
        Dialog(
            onDismissRequest = { showArtworkViewer = false },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black)
                    .pointerInput(Unit) {
                        detectTransformGestures { _, _, zoom, _ ->
                            scale = (scale * zoom).coerceIn(1f, 4f)
                        }
                    }
            ) {
                AsyncImage(
                    model = heroImageUrl,
                    contentDescription = title,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            scaleX = scale
                            scaleY = scale
                        }
                )
                Box(
                    modifier = Modifier
                        .statusBarsPadding()
                        .padding(16.dp)
                        .size(42.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.55f))
                        .clickable { showArtworkViewer = false },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Default.Close, "Close", tint = Color.White)
                }
            }
        }
    }
}

@Composable
private fun DetailAlbumCard(album: OnlineCatalogueAlbum, onClick: () -> Unit) {
    val palette = LocalLokalPalette.current
    Column(
        modifier = Modifier
            .width(152.dp)
            .clickable(onClick = onClick)
    ) {
        TrackArtwork(
            artworkUri = album.artworkUrl.takeIf { it.isNotBlank() },
            size = 152.dp,
            cornerRadius = 14.dp,
            seed = "${album.artist}:${album.title}"
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = album.title,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            color = palette.textPrimary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = album.year?.toString() ?: album.artist,
            fontSize = 12.sp,
            color = palette.textSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun DetailMenuItem(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) {
    val palette = LocalLokalPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Icon(icon, null, tint = palette.accent, modifier = Modifier.size(21.dp))
        Text(label, fontSize = 15.sp, fontWeight = FontWeight.Medium, color = palette.textPrimary)
    }
}
