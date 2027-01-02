package com.lokal.music.nativeapp.ui.screens

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lokal.music.nativeapp.audio.LokalUiState
import com.lokal.music.nativeapp.audio.PlayerController
import com.lokal.music.nativeapp.model.CoverFlowAlbum
import com.lokal.music.nativeapp.model.DetailDestination
import com.lokal.music.nativeapp.model.GenreGroup
import com.lokal.music.nativeapp.model.GenreTaxonomy
import com.lokal.music.nativeapp.model.LibrarySortOrder
import com.lokal.music.nativeapp.model.Playlist
import com.lokal.music.nativeapp.model.Track
import com.lokal.music.nativeapp.model.formatTrackSpec
import com.lokal.music.nativeapp.model.splitArtistCredits
import com.lokal.music.nativeapp.ui.components.AppleCoverFlow
import com.lokal.music.nativeapp.ui.components.LokalGlassCircleButton
import com.lokal.music.nativeapp.ui.components.TrackArtwork
import com.lokal.music.nativeapp.ui.components.TrackRow
import com.lokal.music.nativeapp.ui.theme.DMMonoFontFamily
import com.lokal.music.nativeapp.ui.theme.LocalLokalPalette
import com.lokal.music.nativeapp.ui.theme.LokalRadius
import com.lokal.music.nativeapp.ui.theme.LokalType
import com.lokal.music.nativeapp.ui.theme.ambientColorForSeed
import com.lokal.music.nativeapp.ui.theme.lokalSurface
import kotlinx.coroutines.launch

private enum class LibrarySectionTab(val label: String) {
    ALBUMS("Albums"),
    SONGS("Songs"),
    ARTISTS("Artists"),
    GENRES("Genres"),
    FOLDERS("Folders"),
    PLAYLISTS("Playlists"),
    VIDEOS("Videos")
}

private enum class PlaylistSortOrder(val label: String) {
    DEFAULT("Default order"),
    TITLE_ASC("Title A–Z"),
    TITLE_DESC("Title Z–A"),
    ARTIST("Artist"),
    ALBUM("Album"),
    RECENT("Recently added"),
    DURATION("Duration")
}

private enum class QualityFilter(val label: String) {
    ALL("All"),
    HI_RES("Hi-Res"),
    LOSSLESS("Lossless"),
    HIGH("High"),
    STANDARD("Standard")
}

private sealed interface OpenPlaylist {
    data object Liked : OpenPlaylist
    data class Custom(val playlist: Playlist) : OpenPlaylist
}

private data class FolderEntry(
    val name: String,
    val fullPath: String,
    val totalTracks: Int
)

private fun normalizeFolderPath(raw: String): String {
    val clean = raw.replace('\\', '/').trim().trim('/')
    return if (clean.isEmpty()) "Music" else clean
}

private fun formatPlaylistDuration(tracks: List<Track>): String {
    val mins = tracks.sumOf { it.durationMs.coerceAtLeast(0L) } / 60_000L
    return if (mins >= 60) "${mins / 60} hr ${mins % 60} min" else "$mins min"
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(
    state: LokalUiState,
    controller: PlayerController,
    isTablet: Boolean,
    initialAlbumName: String?,
    initialArtistName: String?,
    onConsumeInitialNav: () -> Unit,
    onScanLibrary: () -> Unit,
    onOpenSettings: () -> Unit,
    onAddToPlaylist: (Track) -> Unit,
    onOpenDetail: (DetailDestination) -> Unit,
    onOpenVideo: () -> Unit = {}
) {
    val palette = LocalLokalPalette.current
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    val m3uLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val displayName = runCatching {
                    context.contentResolver.query(
                        uri,
                        arrayOf(android.provider.OpenableColumns.DISPLAY_NAME),
                        null, null, null
                    )?.use { c ->
                        if (c.moveToFirst()) c.getString(0) else null
                    }
                }.getOrNull()?.substringBeforeLast('.') ?: "Imported Playlist"
                val text = runCatching {
                    context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                }.getOrNull().orEmpty()
                if (text.isBlank()) {
                    Toast.makeText(context, "Selected playlist file is empty.", Toast.LENGTH_SHORT).show()
                } else {
                    val (matched, total) = controller.importM3uPlaylist(displayName, text)
                    val msg = if (matched > 0) {
                        "Imported \"$displayName\" ($matched / $total songs matched)"
                    } else {
                        "No matching local songs found in $total entries."
                    }
                    Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                }
            }
        }
    }
    var section by remember { mutableStateOf(LibrarySectionTab.ALBUMS) }
    var albumViewCoverFlow by remember { mutableStateOf(false) }
    var qualityFilter by remember { mutableStateOf(QualityFilter.ALL) }
    var localFilter by remember { mutableStateOf("") }
    var showAddMenu by remember { mutableStateOf(false) }
    var showSortMenu by remember { mutableStateOf(false) }
    var showCreatePlaylist by remember { mutableStateOf(false) }
    var newPlaylistName by remember { mutableStateOf("") }
    var openPlaylist by remember { mutableStateOf<OpenPlaylist?>(null) }
    var currentFolderPath by remember { mutableStateOf<String?>(null) }

    BackHandler(
        enabled = openPlaylist != null ||
            (section == LibrarySectionTab.FOLDERS && currentFolderPath != null) ||
            (section == LibrarySectionTab.ALBUMS && albumViewCoverFlow)
    ) {
        when {
            openPlaylist != null -> openPlaylist = null
            section == LibrarySectionTab.FOLDERS && currentFolderPath != null -> {
                val parent = currentFolderPath!!.substringBeforeLast('/', missingDelimiterValue = "")
                currentFolderPath = parent.takeIf { it.isNotEmpty() }
            }
            section == LibrarySectionTab.ALBUMS && albumViewCoverFlow -> albumViewCoverFlow = false
        }
    }

    // Handle external navigation links
    LaunchedEffect(initialAlbumName, initialArtistName) {
        if (!initialAlbumName.isNullOrBlank()) {
            val match = state.tracks.firstOrNull { it.album.equals(initialAlbumName, ignoreCase = true) }
            onOpenDetail(
                DetailDestination.Album(
                    title = match?.album ?: initialAlbumName,
                    artist = match?.artist.orEmpty(),
                    year = match?.year ?: 0,
                    artworkUrl = match?.artworkUri,
                    initialOnline = true
                )
            )
            onConsumeInitialNav()
        } else if (!initialArtistName.isNullOrBlank()) {
            onOpenDetail(DetailDestination.Artist(name = initialArtistName, initialOnline = true))
            onConsumeInitialNav()
        }
    }

    // Merge local albums + saved online albums (Issue #688: group by normalized album + primary artist / folder so features don't split albums!)
    val localAlbums = remember(state.tracks, state.librarySortOrder) {
        val buckets = LinkedHashMap<String, MutableList<Track>>()
        val bucketArtistCounts = HashMap<String, HashMap<String, Int>>()
        val albumFolderToKey = HashMap<String, String>()
        state.tracks.forEach { t ->
            val albTitle = t.album.ifBlank { "Unknown Album" }
            val normAlb = albTitle.trim().lowercase()
            val primaryDisplay = splitArtistCredits(t.artist).firstOrNull()?.takeIf { it.isNotBlank() }
                ?: t.artist.ifBlank { "Unknown Artist" }
            val primaryArt = primaryDisplay.trim().lowercase()
            val normFolder = t.folderPath.replace('\\', '/').trimEnd('/').lowercase()
            val folderKey = if (normFolder.isNotBlank() && normFolder != "music") "$normAlb||$normFolder" else null
            val existingKey = folderKey?.let { albumFolderToKey[it] }
            val key = existingKey ?: "$normAlb||$primaryArt"
            if (folderKey != null) albumFolderToKey.putIfAbsent(folderKey, key)
            buckets.getOrPut(key) { mutableListOf() }.add(t)
            val counts = bucketArtistCounts.getOrPut(key) { HashMap() }
            counts[primaryDisplay] = (counts[primaryDisplay] ?: 0) + 1
        }
        val list = buckets.entries.map { (key, trs) ->
            val first = trs.first()
            val displayArtist = bucketArtistCounts[key]?.maxByOrNull { it.value }?.key
                ?: first.artist.ifBlank { "Unknown Artist" }
            CoverFlowAlbum(
                key = "local_$key",
                album = first.album.ifBlank { "Unknown Album" },
                artist = displayArtist,
                year = trs.map { it.year }.filter { it > 0 }.maxOrNull() ?: first.year,
                artworkUri = trs.firstOrNull { !it.artworkUri.isNullOrBlank() }?.artworkUri,
                tracks = trs,
                specSummary = formatTrackSpec(first)
            )
        }
        when (state.librarySortOrder) {
            LibrarySortOrder.MOST_RECENT -> list.sortedByDescending { a -> a.tracks.maxOfOrNull { it.addedAt } ?: 0L }
            LibrarySortOrder.OLDEST -> list.sortedBy { a -> a.tracks.minOfOrNull { it.addedAt } ?: 0L }
            LibrarySortOrder.TITLE_DESC -> list.sortedByDescending { it.album.lowercase() }
            LibrarySortOrder.ARTIST -> list.sortedBy { it.artist.lowercase() }
            LibrarySortOrder.MOST_PLAYED -> list.sortedByDescending { a -> a.tracks.sumOf { it.playCount } }
            LibrarySortOrder.DURATION -> list.sortedByDescending { a -> a.tracks.sumOf { it.durationMs } }
            else -> list.sortedBy { it.album.lowercase() }
        }
    }

    val savedOnlyAlbums = remember(localAlbums, state.savedOnlineAlbums) {
        val localKeys = localAlbums.map { "${it.album.lowercase()}|${it.artist.lowercase()}" }.toSet()
        state.savedOnlineAlbums.filter { "${it.title.lowercase()}|${it.artist.lowercase()}" !in localKeys }
    }

    // Merge local artists + followed artists
    val artists = remember(state.tracks, state.followedArtists) {
        val map = LinkedHashMap<String, MutableList<Track>>()
        state.tracks.forEach { t ->
            val names = splitArtistCredits(t.artist).ifEmpty { listOf("Unknown Artist") }
            names.forEach { raw ->
                val name = raw.ifBlank { "Unknown Artist" }
                val key = map.keys.firstOrNull { it.equals(name, ignoreCase = true) } ?: name
                map.getOrPut(key) { mutableListOf() }.add(t)
            }
        }
        state.followedArtists.forEach { name ->
            if (name.isNotBlank() && map.keys.none { it.equals(name, ignoreCase = true) }) {
                map[name] = mutableListOf()
            }
        }
        map.entries.sortedBy { it.key.lowercase() }
    }

    val genreSummary = remember(state.tracks) {
        GenreTaxonomy.summarize(state.tracks)
    }
    var albumSearchQuery by remember { mutableStateOf("") }
    var openGenre by remember { mutableStateOf<GenreGroup?>(null) }
    BackHandler(enabled = section == LibrarySectionTab.GENRES && openGenre != null) {
        openGenre = null
    }

    val normalizedTracksByFolder = remember(state.tracks) {
        state.tracks.map { it to normalizeFolderPath(it.folderPath) }
    }

    val folderChildren = remember(normalizedTracksByFolder, currentFolderPath) {
        val prefix = currentFolderPath?.let { "$it/" } ?: ""
        val childCounts = LinkedHashMap<String, Int>()
        val directTracks = mutableListOf<Track>()

        for ((track, path) in normalizedTracksByFolder) {
            if (currentFolderPath == null) {
                val top = path.substringBefore('/')
                childCounts[top] = (childCounts[top] ?: 0) + 1
            } else if (path == currentFolderPath) {
                directTracks.add(track)
            } else if (path.startsWith(prefix)) {
                val remainder = path.removePrefix(prefix)
                val nextSeg = remainder.substringBefore('/')
                val full = "$currentFolderPath/$nextSeg"
                childCounts[full] = (childCounts[full] ?: 0) + 1
            }
        }

        val subfolders = childCounts.entries.map { (full, count) ->
            FolderEntry(
                name = full.substringAfterLast('/'),
                fullPath = full,
                totalTracks = count
            )
        }.sortedBy { it.name.lowercase() }

        val recursiveTracks = if (currentFolderPath == null) {
            state.tracks
        } else {
            normalizedTracksByFolder
                .filter { (_, path) -> path == currentFolderPath || path.startsWith(prefix) }
                .map { it.first }
        }
        Triple(subfolders, directTracks, recursiveTracks)
    }

    val filteredSongs = remember(state.tracks, qualityFilter, localFilter, state.librarySortOrder) {
        val q = localFilter.trim().lowercase()
        val matched = state.tracks.filter { t ->
            val matchesQuality = when (qualityFilter) {
                QualityFilter.ALL -> true
                QualityFilter.HI_RES -> t.qualityTier.contains("Hi-Res", ignoreCase = true)
                QualityFilter.LOSSLESS -> t.qualityTier.equals("Lossless", ignoreCase = true)
                QualityFilter.HIGH -> t.qualityTier.equals("High", ignoreCase = true)
                QualityFilter.STANDARD -> t.qualityTier.equals("Standard", ignoreCase = true)
            }
            val matchesQuery = q.isBlank() ||
                t.title.lowercase().contains(q) ||
                t.artist.lowercase().contains(q) ||
                t.album.lowercase().contains(q)
            matchesQuality && matchesQuery
        }
        when (state.librarySortOrder) {
            LibrarySortOrder.MOST_RECENT -> matched.sortedByDescending { it.addedAt }
            LibrarySortOrder.OLDEST -> matched.sortedBy { it.addedAt }
            LibrarySortOrder.TITLE_ASC -> matched.sortedBy { it.title.lowercase() }
            LibrarySortOrder.TITLE_DESC -> matched.sortedByDescending { it.title.lowercase() }
            LibrarySortOrder.ARTIST -> matched.sortedWith(compareBy<Track> { it.artist.lowercase() }.thenBy { it.title.lowercase() })
            LibrarySortOrder.ALBUM -> matched.sortedWith(compareBy<Track> { it.album.lowercase() }.thenBy { it.title.lowercase() })
            LibrarySortOrder.MOST_PLAYED -> matched.sortedByDescending { it.playCount }
            LibrarySortOrder.DURATION -> matched.sortedByDescending { it.durationMs }
        }
    }

    val qualityCounts = remember(state.tracks) {
        mapOf(
            QualityFilter.ALL to state.tracks.size,
            QualityFilter.HI_RES to state.tracks.count { it.qualityTier.contains("Hi-Res", ignoreCase = true) },
            QualityFilter.LOSSLESS to state.tracks.count { it.qualityTier.equals("Lossless", ignoreCase = true) },
            QualityFilter.HIGH to state.tracks.count { it.qualityTier.equals("High", ignoreCase = true) },
            QualityFilter.STANDARD to state.tracks.count { it.qualityTier.equals("Standard", ignoreCase = true) }
        )
    }

    // Full-screen Playlist View (Liked Songs or User Playlist — NO popup!)
    openPlaylist?.let { target ->
        val isLiked = target is OpenPlaylist.Liked
        val playlistObj = (target as? OpenPlaylist.Custom)?.let { custom ->
            state.playlists.firstOrNull { it.id == custom.playlist.id } ?: custom.playlist
        }
        val likedTracks = remember(state.tracks) { state.tracks.filter { it.liked } }
        var customTracks by remember(playlistObj?.id) { mutableStateOf<List<Track>>(emptyList()) }
        var loadingTracks by remember(playlistObj?.id) { mutableStateOf(!isLiked) }

        LaunchedEffect(playlistObj?.id) {
            if (playlistObj != null) {
                loadingTracks = true
                controller.loadPlaylistTracks(playlistObj.id) {
                    customTracks = it
                    loadingTracks = false
                }
            }
        }

        PlaylistFullScreenView(
            title = if (isLiked) "Liked Songs" else playlistObj?.name ?: "Playlist",
            isCustom = !isLiked,
            tracks = if (isLiked) likedTracks else customTracks,
            loading = loadingTracks,
            activeTrackId = state.currentTrack?.id,
            isPlaying = state.isPlaying,
            onBack = { openPlaylist = null },
            onPlayAll = { ordered ->
                if (ordered.isNotEmpty()) controller.playQueue(ordered, 0, source = if (isLiked) "Liked Songs" else playlistObj?.name ?: "Playlist")
            },
            onShuffle = { ordered ->
                if (ordered.isNotEmpty()) controller.playSmartShuffled(ordered, source = if (isLiked) "Liked Songs" else playlistObj?.name ?: "Playlist")
            },
            onPlayTrack = { ordered, idx ->
                controller.playQueue(ordered, idx, source = if (isLiked) "Liked Songs" else playlistObj?.name ?: "Playlist")
            },
            onToggleLike = { controller.toggleLike(it) },
            onPlayNext = { controller.playNext(it) },
            onAddToQueue = { controller.addToQueue(it) },
            onAddToPlaylist = onAddToPlaylist,
            onRemoveFromPlaylist = if (playlistObj != null) { tr ->
                controller.removeTrackFromPlaylist(playlistObj.id, tr.id) { updated -> customTracks = updated }
            } else null,
            onRenamePlaylist = if (playlistObj != null) { newName ->
                controller.renamePlaylist(playlistObj.id, newName)
            } else null,
            onDeletePlaylist = if (playlistObj != null) {
                {
                    controller.deletePlaylist(playlistObj.id)
                    openPlaylist = null
                }
            } else null
        )
        return
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.obsidianBg)
    ) {
        // 1:1 Flutter Clean Library Header
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 20.dp, end = 16.dp, top = 12.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(44.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Library",
                    fontSize = 26.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = (-0.8).sp,
                    color = palette.textPrimary,
                    modifier = Modifier.weight(1f)
                )

                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (section == LibrarySectionTab.SONGS || section == LibrarySectionTab.ALBUMS) {
                        Box {
                            LokalGlassCircleButton(
                                icon = Icons.Default.SwapVert,
                                contentDescription = "Sort library",
                                onClick = { showSortMenu = true }
                            )
                            DropdownMenu(
                                expanded = showSortMenu,
                                onDismissRequest = { showSortMenu = false },
                                containerColor = palette.surfaceElevated
                            ) {
                                LibrarySortOrder.entries.forEach { order ->
                                    val selected = state.librarySortOrder == order
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                order.label,
                                                color = if (selected) palette.accent else palette.textPrimary,
                                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal
                                            )
                                        },
                                        trailingIcon = if (selected) {
                                            { Icon(Icons.Default.Check, null, tint = palette.accent, modifier = Modifier.size(16.dp)) }
                                        } else null,
                                        onClick = {
                                            controller.setLibrarySortOrder(order)
                                            showSortMenu = false
                                        }
                                    )
                                }
                            }
                        }
                    }
                    LokalGlassCircleButton(
                        icon = Icons.Default.Add,
                        contentDescription = "Add music or playlist",
                        onClick = { showAddMenu = true }
                    )
                    LokalGlassCircleButton(
                        icon = Icons.Default.Settings,
                        contentDescription = "Settings",
                        onClick = onOpenSettings
                    )
                }
            }

            state.scanStatus?.let {
                Spacer(Modifier.height(6.dp))
                Text(it, fontFamily = DMMonoFontFamily, fontSize = LokalType.Caption, color = palette.accent)
            }

            Spacer(Modifier.height(12.dp))

            // Clean capsule tab row (no heavy underline divider)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                LibrarySectionTab.entries.forEach { tab ->
                    val active = section == tab
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(if (active) palette.accent else palette.surfaceCard)
                            .border(1.dp, if (active) palette.accent else palette.border, RoundedCornerShape(50))
                            .clickable {
                                section = tab
                                if (tab != LibrarySectionTab.FOLDERS) currentFolderPath = null
                            }
                            .padding(horizontal = 14.dp, vertical = 7.dp)
                    ) {
                        Text(
                            text = tab.label,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = if (active) palette.onAccent else palette.textSecondary
                        )
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
        }

        // Body
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            when (section) {
                LibrarySectionTab.ALBUMS -> {
                    val aq = albumSearchQuery.trim()
                    val filteredLocalAlbums = remember(localAlbums, aq) {
                        if (aq.isEmpty()) localAlbums
                        else localAlbums.filter {
                            it.album.contains(aq, ignoreCase = true) ||
                                it.artist.contains(aq, ignoreCase = true) ||
                                (it.year > 0 && it.year.toString().contains(aq))
                        }
                    }
                    val filteredSavedAlbums = remember(savedOnlyAlbums, aq) {
                        if (aq.isEmpty()) savedOnlyAlbums
                        else savedOnlyAlbums.filter {
                            it.title.contains(aq, ignoreCase = true) ||
                                it.artist.contains(aq, ignoreCase = true) ||
                                ((it.year ?: 0) > 0 && it.year.toString().contains(aq))
                        }
                    }
                    Column(modifier = Modifier.fillMaxSize()) {
                        OutlinedTextField(
                            value = albumSearchQuery,
                            onValueChange = { albumSearchQuery = it },
                            placeholder = { Text("Search albums, artists, or year…", color = palette.textMuted, fontSize = LokalType.Body) },
                            leadingIcon = { Icon(Icons.Default.Search, null, tint = palette.textSecondary) },
                            trailingIcon = {
                                if (albumSearchQuery.isNotEmpty()) {
                                    IconButton(onClick = { albumSearchQuery = "" }) {
                                        Icon(Icons.Default.Close, "Clear", tint = palette.textSecondary)
                                    }
                                }
                            },
                            singleLine = true,
                            shape = RoundedCornerShape(50),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 20.dp, vertical = 6.dp)
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 20.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("${filteredLocalAlbums.size + filteredSavedAlbums.size} Albums", fontSize = LokalType.Body, color = palette.textSecondary)
                            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                                Text(
                                    "Grid",
                                    fontSize = LokalType.Small,
                                    fontWeight = FontWeight.Medium,
                                    color = if (!albumViewCoverFlow) palette.accent else palette.textSecondary,
                                    modifier = Modifier.clickable { albumViewCoverFlow = false }
                                )
                                Text(
                                    "Cover Flow",
                                    fontSize = LokalType.Small,
                                    fontWeight = FontWeight.Medium,
                                    color = if (albumViewCoverFlow) palette.accent else palette.textSecondary,
                                    modifier = Modifier.clickable { albumViewCoverFlow = true }
                                )
                            }
                        }

                        if (albumViewCoverFlow) {
                            Box(modifier = Modifier.fillMaxSize().padding(top = 12.dp)) {
                                AppleCoverFlow(
                                    albums = filteredLocalAlbums,
                                    onPlayAlbum = { controller.playQueue(it.tracks, 0, source = it.album) },
                                    onPlayTrackFromAlbum = { tr, list, name ->
                                        val idx = list.indexOfFirst { it.id == tr.id }.coerceAtLeast(0)
                                        controller.playQueue(list, idx, source = name)
                                    },
                                    onSelectAlbum = {
                                        onOpenDetail(
                                            DetailDestination.Album(
                                                title = it.album,
                                                artist = it.artist,
                                                year = it.year,
                                                artworkUrl = it.artworkUri,
                                                initialOnline = true
                                            )
                                        )
                                    }
                                )
                            }
                        } else {
                            LazyVerticalGrid(
                                columns = GridCells.Adaptive(minSize = if (isTablet) 180.dp else 160.dp),
                                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 176.dp),
                                verticalArrangement = Arrangement.spacedBy(16.dp),
                                horizontalArrangement = Arrangement.spacedBy(16.dp)
                            ) {
                                items(filteredLocalAlbums, key = { it.key }) { album ->
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable {
                                                onOpenDetail(
                                                    DetailDestination.Album(
                                                        title = album.album,
                                                        artist = album.artist,
                                                        year = album.year,
                                                        artworkUrl = album.artworkUri,
                                                        initialOnline = true
                                                    )
                                                )
                                            },
                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Box(modifier = Modifier.fillMaxWidth().aspectRatio(1f)) {
                                            TrackArtwork(
                                                artworkUri = album.artworkUri,
                                                size = 180.dp,
                                                cornerRadius = LokalRadius.Sm,
                                                seed = album.key,
                                                modifier = Modifier.fillMaxSize()
                                            )
                                        }
                                        Text(album.album, style = MaterialTheme.typography.titleMedium, color = palette.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(
                                            buildString {
                                                append(album.artist)
                                                if (album.year > 0) append(" · ${album.year}")
                                            },
                                            fontSize = LokalType.Small,
                                            color = palette.textSecondary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                                itemsIndexed(filteredSavedAlbums, key = { idx, saved -> "saved_${idx}_${saved.id}_${saved.title}" }) { _, saved ->
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable {
                                                onOpenDetail(
                                                    DetailDestination.Album(
                                                        title = saved.title,
                                                        artist = saved.artist,
                                                        year = saved.year ?: 0,
                                                        collectionId = saved.id.takeIf { it.isNotBlank() },
                                                        artworkUrl = saved.artworkUrl.takeIf { it.isNotBlank() },
                                                        initialOnline = true
                                                    )
                                                )
                                            },
                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Box(modifier = Modifier.fillMaxWidth().aspectRatio(1f)) {
                                            TrackArtwork(
                                                artworkUri = saved.artworkUrl.takeIf { it.isNotBlank() },
                                                size = 180.dp,
                                                cornerRadius = LokalRadius.Sm,
                                                seed = "${saved.artist}:${saved.title}",
                                                modifier = Modifier.fillMaxSize()
                                            )
                                            Box(
                                                modifier = Modifier
                                                    .align(Alignment.TopEnd)
                                                    .padding(8.dp)
                                                    .clip(RoundedCornerShape(50))
                                                    .background(Color.Black.copy(alpha = 0.65f))
                                                    .padding(horizontal = 8.dp, vertical = 3.dp)
                                            ) {
                                                Text("SAVED", fontFamily = DMMonoFontFamily, fontSize = 9.sp, color = palette.accent)
                                            }
                                        }
                                        Text(saved.title, style = MaterialTheme.typography.titleMedium, color = palette.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(saved.artist, fontSize = LokalType.Small, color = palette.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                            }
                        }
                    }
                }

                LibrarySectionTab.SONGS -> {
                    Column(modifier = Modifier.fillMaxSize()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                                .padding(horizontal = 18.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            QualityFilter.entries.forEach { qf ->
                                val active = qualityFilter == qf
                                val count = qualityCounts[qf] ?: 0
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(50))
                                        .background(if (active) palette.accent else palette.surfaceCard)
                                        .border(1.dp, if (active) palette.accent else palette.border, RoundedCornerShape(50))
                                        .clickable { qualityFilter = qf }
                                        .padding(horizontal = 11.dp, vertical = 6.dp)
                                ) {
                                    Text(
                                        "${qf.label} $count",
                                        fontFamily = DMMonoFontFamily,
                                        fontSize = 11.sp,
                                        color = if (active) palette.onAccent else palette.textSecondary
                                    )
                                }
                            }
                        }

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 18.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            OutlinedTextField(
                                value = localFilter,
                                onValueChange = { localFilter = it },
                                modifier = Modifier.weight(1f),
                                placeholder = { Text("Filter songs…", fontSize = LokalType.Body, color = palette.textMuted) },
                                singleLine = true,
                                shape = RoundedCornerShape(50),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = palette.accent,
                                    unfocusedBorderColor = palette.border,
                                    focusedContainerColor = palette.surfaceCard,
                                    unfocusedContainerColor = palette.surfaceCard
                                )
                            )
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(50))
                                    .background(palette.accent)
                                    .clickable {
                                        if (filteredSongs.isNotEmpty()) controller.playQueue(filteredSongs, 0, source = "Songs")
                                    }
                                    .padding(horizontal = 14.dp, vertical = 10.dp)
                            ) {
                                Text("Play", fontSize = LokalType.Small, fontWeight = FontWeight.SemiBold, color = palette.onAccent)
                            }
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(50))
                                    .background(palette.surfaceElevated)
                                    .clickable {
                                        if (filteredSongs.isNotEmpty()) controller.playSmartShuffled(filteredSongs, source = "Library Shuffle")
                                    }
                                    .padding(horizontal = 12.dp, vertical = 10.dp)
                            ) {
                                Icon(Icons.Default.Shuffle, "Shuffle", tint = palette.textPrimary, modifier = Modifier.size(16.dp))
                            }
                        }

                        LazyColumn(
                            contentPadding = PaddingValues(start = 10.dp, end = 10.dp, top = 4.dp, bottom = 175.dp),
                            verticalArrangement = Arrangement.spacedBy(1.dp)
                        ) {
                            itemsIndexed(filteredSongs, key = { _, t -> t.id }) { idx, track ->
                                TrackRow(
                                    track = track,
                                    index = idx,
                                    isActive = state.currentTrack?.id == track.id,
                                    isPlaying = state.isPlaying,
                                    onClick = { controller.playQueue(filteredSongs, idx, source = "Library") },
                                    onToggleLike = { controller.toggleLike(track.id) },
                                    onPlayNext = { controller.playNext(track) },
                                    onAddToQueue = { controller.addToQueue(track) },
                                    onAddToPlaylist = { onAddToPlaylist(track) },
                                    onViewAlbum = { albumName ->
                                        onOpenDetail(
                                            DetailDestination.Album(
                                                title = albumName,
                                                artist = track.artist,
                                                year = track.year,
                                                artworkUrl = track.artworkUri,
                                                initialOnline = true
                                            )
                                        )
                                    }
                                )
                            }
                        }
                    }
                }

                LibrarySectionTab.ARTISTS -> {
                    var artistSearch by remember { mutableStateOf("") }
                    var artistSort by remember { mutableStateOf(0) } // 0=A-Z, 1=Z-A, 2=Most songs, 3=Most played
                    val filteredArtists = remember(artists, artistSearch, artistSort) {
                        val q = artistSearch.trim().lowercase()
                        val base = if (q.isEmpty()) artists else artists.filter { it.key.lowercase().contains(q) }
                        when (artistSort) {
                            1 -> base.sortedByDescending { it.key.lowercase() }
                            2 -> base.sortedByDescending { it.value.size }
                            3 -> base.sortedByDescending { e -> e.value.sumOf { it.playCount } }
                            else -> base.sortedBy { it.key.lowercase() }
                        }
                    }
                    Column(modifier = Modifier.fillMaxSize()) {
                        OutlinedTextField(
                            value = artistSearch,
                            onValueChange = { artistSearch = it },
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 18.dp, vertical = 6.dp),
                            placeholder = { Text("Search artists…", fontSize = LokalType.Body, color = palette.textMuted) },
                            leadingIcon = { Icon(Icons.Default.Search, null, tint = palette.textSecondary, modifier = Modifier.size(18.dp)) },
                            trailingIcon = {
                                if (artistSearch.isNotEmpty()) {
                                    IconButton(onClick = { artistSearch = "" }) {
                                        Icon(Icons.Default.Close, "Clear", tint = palette.textSecondary, modifier = Modifier.size(16.dp))
                                    }
                                }
                            },
                            singleLine = true,
                            shape = RoundedCornerShape(50),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = palette.accent,
                                unfocusedBorderColor = palette.border,
                                focusedContainerColor = palette.surfaceCard,
                                unfocusedContainerColor = palette.surfaceCard
                            )
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                                .padding(horizontal = 18.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            listOf("A–Z", "Z–A", "Most songs", "Most played").forEachIndexed { idx, label ->
                                val active = artistSort == idx
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(50))
                                        .background(if (active) palette.accent else palette.surfaceCard)
                                        .border(1.dp, if (active) palette.accent else palette.border, RoundedCornerShape(50))
                                        .clickable { artistSort = idx }
                                        .padding(horizontal = 11.dp, vertical = 5.dp)
                                ) {
                                    Text(
                                        label,
                                        fontSize = LokalType.Caption,
                                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                                        color = if (active) palette.onAccent else palette.textSecondary
                                    )
                                }
                            }
                            Text(
                                "${filteredArtists.size} artists",
                                fontFamily = DMMonoFontFamily,
                                fontSize = LokalType.Micro,
                                color = palette.textMuted,
                                modifier = Modifier.padding(start = 6.dp)
                            )
                        }
                        LazyColumn(
                            contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 6.dp, bottom = 175.dp)
                        ) {
                            items(filteredArtists, key = { it.key }) { (artistName, artistTracks) ->
                                val albumCount = remember(artistTracks) { artistTracks.map { it.album }.distinct().size }
                                val artUri = artistTracks.firstOrNull { !it.artworkUri.isNullOrBlank() }?.artworkUri
                                val isFollowed = state.followedArtists.any { it.equals(artistName, ignoreCase = true) }
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            onOpenDetail(DetailDestination.Artist(name = artistName, initialOnline = true))
                                        }
                                        .padding(vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    TrackArtwork(artworkUri = artUri, size = 46.dp, cornerRadius = 50.dp, seed = artistName)
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(artistName, style = MaterialTheme.typography.titleMedium, color = palette.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(
                                            if (artistTracks.isEmpty()) "Followed artist"
                                            else "$albumCount album${if (albumCount == 1) "" else "s"} · ${artistTracks.size} tracks",
                                            fontSize = LokalType.Small,
                                            color = palette.textSecondary
                                        )
                                    }
                                    if (isFollowed) {
                                        Icon(Icons.Default.Star, null, tint = palette.accent, modifier = Modifier.size(16.dp))
                                    }
                                    Icon(Icons.Default.ChevronRight, null, tint = palette.textMuted, modifier = Modifier.size(18.dp))
                                }
                                HorizontalDivider(color = palette.border)
                            }
                        }
                    }
                }

                LibrarySectionTab.GENRES -> {
                    val activeGenre = openGenre
                    if (activeGenre != null) {
                        Column(modifier = Modifier.fillMaxSize()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                LokalGlassCircleButton(
                                    icon = Icons.Default.ArrowBack,
                                    contentDescription = "Back to Genres",
                                    onClick = { openGenre = null }
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        activeGenre.name,
                                        style = MaterialTheme.typography.titleLarge,
                                        color = palette.textPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        "${activeGenre.tracks.size} songs",
                                        fontSize = LokalType.Small,
                                        color = palette.textSecondary
                                    )
                                }
                                IconButton(onClick = { controller.playSmartShuffled(activeGenre.tracks, source = activeGenre.name) }) {
                                    Icon(Icons.Default.Shuffle, "Shuffle", tint = palette.accent)
                                }
                                Button(
                                    onClick = { controller.playQueue(activeGenre.tracks, 0, source = activeGenre.name) },
                                    colors = ButtonDefaults.buttonColors(containerColor = palette.accent, contentColor = palette.onAccent),
                                    shape = RoundedCornerShape(50),
                                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
                                ) {
                                    Icon(Icons.Default.PlayArrow, null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Play", fontWeight = FontWeight.SemiBold, fontSize = LokalType.Small)
                                }
                            }
                            LazyColumn(
                                contentPadding = PaddingValues(start = 10.dp, end = 10.dp, bottom = 175.dp)
                            ) {
                                itemsIndexed(activeGenre.tracks, key = { idx, t -> "${t.id}_$idx" }) { idx, track ->
                                    TrackRow(
                                        track = track,
                                        index = idx,
                                        isActive = state.currentTrack?.id == track.id,
                                        isPlaying = state.isPlaying,
                                        onClick = { controller.playQueue(activeGenre.tracks, idx, source = activeGenre.name) },
                                        onToggleLike = { controller.toggleLike(track.id) },
                                        onPlayNext = { controller.playNext(track) },
                                        onAddToQueue = { controller.addToQueue(track) },
                                        onAddToPlaylist = { onAddToPlaylist(track) },
                                        onViewAlbum = { alb ->
                                            onOpenDetail(DetailDestination.Album(title = alb, artist = track.artist, year = track.year, artworkUrl = track.artworkUri, initialOnline = true))
                                        }
                                    )
                                }
                            }
                        }
                    } else {
                        val visibleGroups = remember(genreSummary) {
                            if (genreSummary.noGenre.isNotEmpty()) {
                                genreSummary.genres + GenreGroup("No genre", genreSummary.noGenre, isUnclassified = true)
                            } else {
                                genreSummary.genres
                            }
                        }
                        val cols = if (isTablet) 4 else 2
                        Column(modifier = Modifier.fillMaxSize()) {
                            Text(
                                text = "${genreSummary.genres.size} genres",
                                fontFamily = DMMonoFontFamily,
                                fontSize = LokalType.Caption,
                                color = palette.textSecondary,
                                modifier = Modifier.padding(start = 22.dp, end = 22.dp, top = 8.dp, bottom = 4.dp)
                            )
                            LazyVerticalGrid(
                                columns = GridCells.Fixed(cols),
                                contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 175.dp),
                                horizontalArrangement = Arrangement.spacedBy(14.dp),
                                verticalArrangement = Arrangement.spacedBy(14.dp),
                                modifier = Modifier.fillMaxSize()
                            ) {
                                items(visibleGroups, key = { "${it.name}_${it.isUnclassified}" }) { group ->
                                    val tone = remember(group.name) { GenreTaxonomy.toneFor(group.name) }
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(166.dp)
                                            .clip(RoundedCornerShape(24.dp))
                                            .background(
                                                Brush.linearGradient(
                                                    colorStops = arrayOf(
                                                        0.0f to tone.highlight,
                                                        0.45f to tone.base,
                                                        1.0f to tone.base
                                                    )
                                                )
                                            )
                                            .clickable { openGenre = group }
                                    ) {
                                        // 1px top highlight bar
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 1.dp, vertical = 1.dp)
                                                .height(1.dp)
                                                .background(Color.White.copy(alpha = 0.21f))
                                        )
                                        // Rotated watermark icon at bottom-right
                                        Icon(
                                            imageVector = tone.icon,
                                            contentDescription = null,
                                            tint = Color.White.copy(alpha = 0.19f),
                                            modifier = Modifier
                                                .align(Alignment.BottomEnd)
                                                .offset(x = 25.dp, y = 31.dp)
                                                .size(126.dp)
                                                .rotate(-10.3f)
                                        )
                                        Column(
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .padding(start = 16.dp, top = 16.dp, end = 12.dp, bottom = 14.dp),
                                            verticalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Text(
                                                text = group.name,
                                                color = Color.White,
                                                fontSize = 22.sp,
                                                lineHeight = 23.sp,
                                                letterSpacing = (-0.65).sp,
                                                fontWeight = FontWeight.ExtraBold,
                                                fontStyle = if (tone.italic) FontStyle.Italic else FontStyle.Normal,
                                                maxLines = 3,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Box(
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(30.dp))
                                                    .background(Color.White.copy(alpha = 0.13f))
                                                    .border(1.dp, Color.White.copy(alpha = 0.22f), RoundedCornerShape(30.dp))
                                                    .padding(horizontal = 10.dp, vertical = 5.dp)
                                            ) {
                                                Text(
                                                    text = if (group.tracks.size == 1) "1 song" else "${group.tracks.size} songs",
                                                    color = Color.White,
                                                    fontSize = 11.sp,
                                                    fontWeight = FontWeight.Bold
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // HIERARCHICAL NAVIGABLE FOLDERS BROWSER
                LibrarySectionTab.FOLDERS -> {
                    val (subfolders, directTracks, recursiveTracks) = folderChildren
                    val breadcrumbs = remember(currentFolderPath) {
                        if (currentFolderPath == null) emptyList()
                        else {
                            val parts = currentFolderPath!!.split('/')
                            parts.indices.map { i -> parts[i] to parts.take(i + 1).joinToString("/") }
                        }
                    }

                    Column(modifier = Modifier.fillMaxSize()) {
                        if (currentFolderPath != null) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState())
                                    .padding(horizontal = 16.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                IconButton(
                                    onClick = {
                                        val parent = currentFolderPath!!.substringBeforeLast('/', missingDelimiterValue = "")
                                        currentFolderPath = parent.takeIf { it.isNotEmpty() }
                                    },
                                    modifier = Modifier.size(48.dp)
                                ) {
                                    Icon(Icons.Default.ArrowBack, "Up folder", tint = palette.textPrimary, modifier = Modifier.size(20.dp))
                                }
                                Text(
                                    "Folders",
                                    fontSize = 13.sp,
                                    color = palette.textSecondary,
                                    modifier = Modifier.clickable { currentFolderPath = null }
                                )
                                breadcrumbs.forEachIndexed { idx, (label, path) ->
                                    Icon(Icons.Default.ChevronRight, null, tint = palette.textMuted, modifier = Modifier.size(15.dp))
                                    val isLast = idx == breadcrumbs.lastIndex
                                    Text(
                                        label,
                                        fontSize = 13.sp,
                                        fontWeight = if (isLast) FontWeight.Bold else FontWeight.Medium,
                                        color = if (isLast) palette.accent else palette.textSecondary,
                                        modifier = Modifier.clickable { currentFolderPath = path }
                                    )
                                }
                            }

                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 18.dp, vertical = 4.dp),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Button(
                                    onClick = {
                                        if (recursiveTracks.isNotEmpty()) controller.playQueue(recursiveTracks, 0, source = currentFolderPath!!.substringAfterLast('/'))
                                    },
                                    colors = ButtonDefaults.buttonColors(containerColor = palette.accent, contentColor = palette.onAccent),
                                    shape = RoundedCornerShape(50),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(Icons.Default.PlayArrow, null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Play All", fontWeight = FontWeight.SemiBold)
                                }
                                OutlinedButton(
                                    onClick = {
                                        if (recursiveTracks.isNotEmpty()) controller.playSmartShuffled(recursiveTracks, source = currentFolderPath!!.substringAfterLast('/'))
                                    },
                                    shape = RoundedCornerShape(50),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(Icons.Default.Shuffle, null, tint = palette.accent, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Shuffle", color = palette.textPrimary)
                                }
                            }

                            val heroTrack = recursiveTracks.firstOrNull()
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 18.dp, vertical = 10.dp)
                                    .lokalSurface(cornerRadius = LokalRadius.Lg)
                                    .padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(14.dp)
                            ) {
                                TrackArtwork(
                                    artworkUri = heroTrack?.artworkUri,
                                    size = 96.dp,
                                    cornerRadius = LokalRadius.Md,
                                    seed = currentFolderPath
                                )
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(5.dp)
                                ) {
                                    Text(
                                        currentFolderPath!!.substringAfterLast('/'),
                                        style = MaterialTheme.typography.headlineSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = palette.textPrimary,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        "${recursiveTracks.size} track${if (recursiveTracks.size == 1) "" else "s"}",
                                        fontSize = LokalType.Body,
                                        color = palette.textSecondary
                                    )
                                    Text(
                                        currentFolderPath!!,
                                        fontSize = LokalType.Small,
                                        color = palette.textMuted,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }

                        LazyColumn(
                            contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 6.dp, bottom = 175.dp)
                        ) {
                            if (subfolders.isEmpty() && directTracks.isEmpty()) {
                                item {
                                    Column(
                                        modifier = Modifier.fillMaxWidth().padding(36.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Icon(Icons.Default.FolderOpen, null, tint = palette.textMuted, modifier = Modifier.size(36.dp))
                                        Text("No folders indexed yet. Scan your music library to browse folders.", fontSize = 13.sp, color = palette.textSecondary)
                                    }
                                }
                            }

                            items(subfolders, key = { "dir_${it.fullPath}" }) { folder ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { currentFolderPath = folder.fullPath }
                                        .padding(vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(42.dp)
                                            .clip(RoundedCornerShape(LokalRadius.Md))
                                            .background(palette.accent.copy(alpha = 0.14f)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(Icons.Default.Folder, null, tint = palette.accent, modifier = Modifier.size(22.dp))
                                    }
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(folder.name, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = palette.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text("${folder.totalTracks} track${if (folder.totalTracks == 1) "" else "s"}", fontSize = LokalType.Small, color = palette.textSecondary)
                                    }
                                    Icon(Icons.Default.ChevronRight, null, tint = palette.textMuted, modifier = Modifier.size(20.dp))
                                }
                                HorizontalDivider(color = palette.border)
                            }

                            itemsIndexed(directTracks, key = { _, t -> "tr_${t.id}" }) { idx, track ->
                                TrackRow(
                                    track = track,
                                    index = idx,
                                    isActive = state.currentTrack?.id == track.id,
                                    isPlaying = state.isPlaying,
                                    onClick = { controller.playQueue(directTracks, idx, source = currentFolderPath?.substringAfterLast('/') ?: "Folder") },
                                    onToggleLike = { controller.toggleLike(track.id) },
                                    onPlayNext = { controller.playNext(track) },
                                    onAddToQueue = { controller.addToQueue(track) },
                                    onAddToPlaylist = { onAddToPlaylist(track) },
                                    onViewAlbum = { albumName ->
                                        onOpenDetail(DetailDestination.Album(title = albumName, artist = track.artist, year = track.year, artworkUrl = track.artworkUri))
                                    }
                                )
                            }
                        }
                    }
                }

                // PLAYLISTS (opens FULL-SCREEN Playlist view — no modal popup!)
                LibrarySectionTab.PLAYLISTS -> {
                    val likedTracks = remember(state.tracks) { state.tracks.filter { it.liked } }
                    LazyColumn(
                        contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 12.dp, bottom = 175.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        item {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Button(
                                    onClick = { showCreatePlaylist = true },
                                    colors = ButtonDefaults.buttonColors(containerColor = palette.accent, contentColor = palette.onAccent),
                                    shape = RoundedCornerShape(50),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(Icons.Default.Add, null, modifier = Modifier.size(17.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("New Playlist", fontWeight = FontWeight.SemiBold)
                                }
                                OutlinedButton(
                                    onClick = {
                                        m3uLauncher.launch(arrayOf("audio/x-mpegurl", "application/vnd.apple.mpegurl", "text/*", "*/*"))
                                    },
                                    shape = RoundedCornerShape(50),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(Icons.Default.FileUpload, null, modifier = Modifier.size(17.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Import .m3u", fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }

                        item {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .lokalSurface(cornerRadius = LokalRadius.Lg)
                                    .clickable { openPlaylist = OpenPlaylist.Liked }
                                    .padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    Box(
                                        modifier = Modifier.size(44.dp).clip(RoundedCornerShape(LokalRadius.Md)).background(palette.accent.copy(alpha = 0.16f)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(Icons.Default.Favorite, null, tint = palette.accent, modifier = Modifier.size(21.dp))
                                    }
                                    Column {
                                        Text("Liked Songs", style = MaterialTheme.typography.titleMedium, color = palette.textPrimary)
                                        Text("${likedTracks.size} favorites", fontSize = LokalType.Small, color = palette.textSecondary)
                                    }
                                }
                                Icon(Icons.Default.ChevronRight, null, tint = palette.textMuted)
                            }
                        }

                        items(state.playlists, key = { it.id }) { pl ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .lokalSurface(cornerRadius = LokalRadius.Lg)
                                    .clickable { openPlaylist = OpenPlaylist.Custom(pl) }
                                    .padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.weight(1f)) {
                                    Box(
                                        modifier = Modifier.size(44.dp).clip(RoundedCornerShape(LokalRadius.Md)).background(palette.surfaceElevated),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(Icons.AutoMirrored.Filled.QueueMusic, null, tint = palette.textPrimary, modifier = Modifier.size(21.dp))
                                    }
                                    Column {
                                        Text(pl.name, style = MaterialTheme.typography.titleMedium, color = palette.textPrimary)
                                        Text("${pl.trackCount} songs", fontSize = LokalType.Small, color = palette.textSecondary)
                                    }
                                }
                                Icon(Icons.Default.ChevronRight, null, tint = palette.textMuted)
                            }
                        }
                    }
                }

                // MUSIC VIDEOS (16:9 thumbnail grid of matched/cached music videos)
                LibrarySectionTab.VIDEOS -> {
                    val videoEntries = remember(state.tracks, state.cachedMusicVideos) {
                        state.tracks.mapNotNull { t ->
                            val mv = state.cachedMusicVideos[t.id]
                            if (mv != null && !mv.videoId.isNullOrBlank()) t to mv else null
                        }
                    }
                    if (videoEntries.isEmpty()) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = 28.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(72.dp)
                                    .clip(RoundedCornerShape(22.dp))
                                    .background(palette.accent.copy(alpha = 0.14f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    Icons.Default.OndemandVideo,
                                    null,
                                    tint = palette.accent,
                                    modifier = Modifier.size(34.dp)
                                )
                            }
                            Spacer(Modifier.height(14.dp))
                            Text(
                                "No Music Videos Found Yet",
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                                color = palette.textPrimary
                            )
                            Spacer(Modifier.height(6.dp))
                            Text(
                                if (state.videoBatchScan.running) {
                                    state.videoBatchScan.status ?: "Scanning music videos…"
                                } else {
                                    "Scan your library to match official music videos for your songs."
                                },
                                fontSize = LokalType.Body,
                                color = palette.textSecondary
                            )
                            Spacer(Modifier.height(18.dp))
                            Button(
                                onClick = { controller.startOrCancelVideoBatchScan() },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = palette.accent,
                                    contentColor = palette.onAccent
                                ),
                                shape = RoundedCornerShape(50)
                            ) {
                                Icon(
                                    if (state.videoBatchScan.running) Icons.Default.Stop else Icons.Default.TravelExplore,
                                    null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    if (state.videoBatchScan.running) "Stop Scan" else "Scan for Music Videos",
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    } else {
                        LazyVerticalGrid(
                            columns = GridCells.Fixed(if (isTablet) 3 else 2),
                            contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 12.dp, bottom = 175.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalArrangement = Arrangement.spacedBy(16.dp)
                        ) {
                            items(videoEntries, key = { (t, _) -> "vid_${t.id}" }) { (track, mv) ->
                                val thumbUrl = mv.thumbnailUrl
                                    ?: mv.videoId?.let { "https://i.ytimg.com/vi/$it/hqdefault.jpg" }
                                    ?: track.artworkUri
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(LokalRadius.Lg))
                                        .clickable {
                                            val allVideoTracks = videoEntries.map { it.first }
                                            val idx = allVideoTracks.indexOfFirst { it.id == track.id }.coerceAtLeast(0)
                                            controller.playQueue(allVideoTracks, idx, source = "Music Videos")
                                            onOpenVideo()
                                        },
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .aspectRatio(16f / 9f)
                                            .clip(RoundedCornerShape(LokalRadius.Md))
                                            .background(palette.surfaceElevated)
                                    ) {
                                        coil.compose.AsyncImage(
                                            model = thumbUrl,
                                            contentDescription = track.title,
                                            contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                                            modifier = Modifier.fillMaxSize()
                                        )
                                        Box(
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .background(
                                                    Brush.verticalGradient(
                                                        listOf(Color.Transparent, Color.Black.copy(alpha = 0.55f))
                                                    )
                                                )
                                        )
                                        Box(
                                            modifier = Modifier
                                                .align(Alignment.Center)
                                                .size(38.dp)
                                                .clip(CircleShape)
                                                .background(Color.Black.copy(alpha = 0.55f))
                                                .border(1.dp, Color.White.copy(alpha = 0.28f), CircleShape),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(
                                                Icons.Default.PlayArrow,
                                                null,
                                                tint = Color.White,
                                                modifier = Modifier.size(22.dp)
                                            )
                                        }
                                        if (track.durationMs > 0L) {
                                            val durSec = track.durationMs / 1000L
                                            Box(
                                                modifier = Modifier
                                                    .align(Alignment.BottomEnd)
                                                    .padding(6.dp)
                                                    .clip(RoundedCornerShape(6.dp))
                                                    .background(Color.Black.copy(alpha = 0.72f))
                                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                                            ) {
                                                Text(
                                                    text = "%d:%02d".format(durSec / 60L, durSec % 60L),
                                                    fontFamily = DMMonoFontFamily,
                                                    fontSize = 10.sp,
                                                    color = Color.White
                                                )
                                            }
                                        }
                                    }
                                    Column(modifier = Modifier.padding(horizontal = 2.dp)) {
                                        Text(
                                            track.title,
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            color = palette.textPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            track.artist,
                                            fontSize = LokalType.Small,
                                            color = palette.textSecondary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showAddMenu) {
        ModalBottomSheet(
            onDismissRequest = { showAddMenu = false },
            containerColor = palette.surfaceElevated
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("Add to Library", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = palette.textPrimary)
                Row(
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable {
                        showAddMenu = false
                        showCreatePlaylist = true
                    }.padding(14.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Default.PlaylistAdd, null, tint = palette.accent)
                    Column {
                        Text("New playlist", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = palette.textPrimary)
                        Text("Create a custom local playlist", fontSize = 12.sp, color = palette.textSecondary)
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable {
                        showAddMenu = false
                        onScanLibrary()
                    }.padding(14.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Default.CreateNewFolder, null, tint = palette.accent)
                    Column {
                        Text("Scan music library", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = palette.textPrimary)
                        Text("Index local audio files and folder structure", fontSize = 12.sp, color = palette.textSecondary)
                    }
                }
            }
        }
    }

    if (showCreatePlaylist) {
        AlertDialog(
            onDismissRequest = { showCreatePlaylist = false },
            containerColor = palette.surfaceElevated,
            title = { Text("Create Playlist", color = palette.textPrimary) },
            text = {
                OutlinedTextField(
                    value = newPlaylistName,
                    onValueChange = { newPlaylistName = it },
                    placeholder = { Text("Playlist name") },
                    singleLine = true,
                    shape = RoundedCornerShape(LokalRadius.Md)
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    controller.createPlaylist(newPlaylistName)
                    newPlaylistName = ""
                    showCreatePlaylist = false
                }) { Text("Create", color = palette.accent, fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(onClick = { showCreatePlaylist = false }) { Text("Cancel", color = palette.textSecondary) }
            }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PlaylistFullScreenView(
    title: String,
    isCustom: Boolean,
    tracks: List<Track>,
    loading: Boolean,
    activeTrackId: String?,
    isPlaying: Boolean,
    onBack: () -> Unit,
    onPlayAll: (List<Track>) -> Unit,
    onShuffle: (List<Track>) -> Unit,
    onPlayTrack: (List<Track>, Int) -> Unit,
    onToggleLike: (String) -> Unit,
    onPlayNext: (Track) -> Unit,
    onAddToQueue: (Track) -> Unit,
    onAddToPlaylist: (Track) -> Unit,
    onRemoveFromPlaylist: ((Track) -> Unit)?,
    onRenamePlaylist: ((String) -> Unit)?,
    onDeletePlaylist: (() -> Unit)?
) {
    val palette = LocalLokalPalette.current
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    var showMenu by remember { mutableStateOf(false) }
    var showSortMenu by remember { mutableStateOf(false) }
    var sortOrder by remember(title) { mutableStateOf(PlaylistSortOrder.DEFAULT) }
    var showRename by remember { mutableStateOf(false) }
    var renameDraft by remember(title) { mutableStateOf(title) }
    val sortedTracks = remember(tracks, sortOrder) {
        when (sortOrder) {
            PlaylistSortOrder.DEFAULT -> tracks
            PlaylistSortOrder.TITLE_ASC -> tracks.sortedBy { it.title.lowercase() }
            PlaylistSortOrder.TITLE_DESC -> tracks.sortedByDescending { it.title.lowercase() }
            PlaylistSortOrder.ARTIST -> tracks.sortedBy { it.artist.lowercase() }
            PlaylistSortOrder.ALBUM -> tracks.sortedBy { it.album.lowercase() }
            PlaylistSortOrder.RECENT -> tracks.sortedByDescending { it.addedAt }
            PlaylistSortOrder.DURATION -> tracks.sortedByDescending { it.durationMs }
        }
    }
    val heroArt = tracks.firstOrNull { !it.artworkUri.isNullOrBlank() }?.artworkUri

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.obsidianBg)
    ) {
        // Hero Header
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(
                        listOf(
                            ambientColorForSeed(title, palette.accent).copy(alpha = 0.28f),
                            palette.obsidianBg
                        )
                    )
                )
                .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 14.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth().height(44.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    LokalGlassCircleButton(icon = Icons.Default.ArrowBack, contentDescription = "Back", onClick = onBack)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box {
                            LokalGlassCircleButton(
                                icon = Icons.Default.SwapVert,
                                contentDescription = "Sort playlist",
                                onClick = { showSortMenu = true }
                            )
                            DropdownMenu(
                                expanded = showSortMenu,
                                onDismissRequest = { showSortMenu = false },
                                modifier = Modifier.background(palette.surfaceElevated)
                            ) {
                                PlaylistSortOrder.entries.forEach { opt ->
                                    val selected = sortOrder == opt
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                opt.label,
                                                color = if (selected) palette.accent else palette.textPrimary,
                                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal
                                            )
                                        },
                                        trailingIcon = {
                                            if (selected) Icon(Icons.Default.Check, null, tint = palette.accent, modifier = Modifier.size(16.dp))
                                        },
                                        onClick = {
                                            sortOrder = opt
                                            showSortMenu = false
                                        }
                                    )
                                }
                            }
                        }
                        if (isCustom) {
                            LokalGlassCircleButton(icon = Icons.Default.MoreHoriz, contentDescription = "Playlist options", onClick = { showMenu = true })
                        }
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    if (!heroArt.isNullOrBlank()) {
                        TrackArtwork(artworkUri = heroArt, size = 86.dp, cornerRadius = 16.dp, seed = title)
                    } else {
                        Box(
                            modifier = Modifier
                                .size(86.dp)
                                .clip(RoundedCornerShape(16.dp))
                                .background(palette.accent.copy(alpha = 0.16f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                if (isCustom) Icons.AutoMirrored.Filled.QueueMusic else Icons.Default.Favorite,
                                null,
                                tint = palette.accent,
                                modifier = Modifier.size(38.dp)
                            )
                        }
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text("PLAYLIST", fontFamily = DMMonoFontFamily, fontSize = 10.sp, letterSpacing = 1.sp, color = palette.accent)
                        Text(title, fontSize = 24.sp, fontWeight = FontWeight.ExtraBold, color = palette.textPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(
                            if (tracks.isEmpty()) "0 songs" else "${tracks.size} songs · ${formatPlaylistDuration(tracks)}",
                            fontSize = 13.sp,
                            color = palette.textSecondary
                        )
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    Button(
                        onClick = { onPlayAll(sortedTracks) },
                        enabled = sortedTracks.isNotEmpty(),
                        colors = ButtonDefaults.buttonColors(containerColor = palette.accent, contentColor = palette.onAccent),
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.weight(1f).height(50.dp)
                    ) {
                        Icon(Icons.Default.PlayArrow, null, modifier = Modifier.size(22.dp))
                        Spacer(Modifier.width(5.dp))
                        Text("Play", fontWeight = FontWeight.Bold)
                    }
                    OutlinedButton(
                        onClick = { onShuffle(sortedTracks) },
                        enabled = sortedTracks.isNotEmpty(),
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.weight(1f).height(50.dp)
                    ) {
                        Icon(Icons.Default.Shuffle, null, tint = palette.accent, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Shuffle", color = palette.textPrimary, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }

        if (loading) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = palette.accent)
            }
        } else if (sortedTracks.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
                Text(
                    if (isCustom) "No songs in this playlist yet. Add tracks from any song menu."
                    else "Tap the heart on any song to save it here.",
                    fontSize = 14.sp,
                    color = palette.textSecondary
                )
            }
        } else {
            LazyColumn(contentPadding = PaddingValues(start = 10.dp, end = 10.dp, bottom = 175.dp)) {
                itemsIndexed(sortedTracks, key = { idx, t -> "${t.id}_$idx" }) { idx, track ->
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Box(modifier = Modifier.weight(1f)) {
                            TrackRow(
                                track = track,
                                index = idx,
                                isActive = activeTrackId == track.id,
                                isPlaying = isPlaying,
                                onClick = { onPlayTrack(sortedTracks, idx) },
                                onToggleLike = { onToggleLike(track.id) },
                                onPlayNext = { onPlayNext(track) },
                                onAddToQueue = { onAddToQueue(track) },
                                onAddToPlaylist = { onAddToPlaylist(track) }
                            )
                        }
                        if (onRemoveFromPlaylist != null) {
                            IconButton(onClick = { onRemoveFromPlaylist(track) }, modifier = Modifier.size(34.dp)) {
                                Icon(Icons.Default.RemoveCircleOutline, "Remove", tint = palette.textMuted, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }
        }
    }

    if (showMenu && isCustom) {
        ModalBottomSheet(onDismissRequest = { showMenu = false }, containerColor = palette.surfaceElevated) {
            Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(title, fontSize = 18.sp, fontWeight = FontWeight.Bold, color = palette.textPrimary, modifier = Modifier.padding(bottom = 6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable {
                        showMenu = false
                        renameDraft = title
                        showRename = true
                    }.padding(14.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Default.Edit, null, tint = palette.accent)
                    Text("Rename playlist", fontSize = 15.sp, color = palette.textPrimary)
                }
                Row(
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable {
                        showMenu = false
                        onDeletePlaylist?.invoke()
                    }.padding(14.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Default.Delete, null, tint = palette.danger)
                    Text("Delete playlist", fontSize = 15.sp, color = palette.danger)
                }
            }
        }
    }

    if (showRename) {
        AlertDialog(
            onDismissRequest = { showRename = false },
            containerColor = palette.surfaceElevated,
            title = { Text("Rename Playlist", color = palette.textPrimary) },
            text = {
                OutlinedTextField(value = renameDraft, onValueChange = { renameDraft = it }, singleLine = true, shape = RoundedCornerShape(LokalRadius.Md))
            },
            confirmButton = {
                TextButton(onClick = {
                    onRenamePlaylist?.invoke(renameDraft)
                    showRename = false
                }) { Text("Save", color = palette.accent, fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(onClick = { showRename = false }) { Text("Cancel", color = palette.textSecondary) }
            }
        )
    }
}
