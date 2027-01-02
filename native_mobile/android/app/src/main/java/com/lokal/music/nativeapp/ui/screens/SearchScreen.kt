package com.lokal.music.nativeapp.ui.screens

import com.lokal.music.nativeapp.ui.theme.LokalType
import com.lokal.music.nativeapp.ui.theme.LokalRadius
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lokal.music.nativeapp.LokalNativeApplication
import com.lokal.music.nativeapp.audio.LokalUiState
import com.lokal.music.nativeapp.audio.PlayerController
import com.lokal.music.nativeapp.model.OnlineTrack
import com.lokal.music.nativeapp.model.Track
import com.lokal.music.nativeapp.morneye.MorneyeResult
import com.lokal.music.nativeapp.ui.components.LokalGlassCircleButton
import com.lokal.music.nativeapp.ui.components.TrackArtwork
import com.lokal.music.nativeapp.ui.components.TrackRow
import com.lokal.music.nativeapp.ui.theme.DMMonoFontFamily
import com.lokal.music.nativeapp.ui.theme.LocalLokalPalette
import com.lokal.music.nativeapp.ui.theme.lokalSurface
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private enum class SearchScopeTab(val label: String) {
    ALL("All Sources"),
    LIBRARY("Local Library"),
    ONLINE("Online"),
    ALBUMS("Albums"),
    ARTISTS("Artists"),
    FOLDERS("Folders")
}

@Composable
fun SearchScreen(
    state: LokalUiState,
    controller: PlayerController,
    onOpenSettings: () -> Unit,
    onOpenAddons: () -> Unit = onOpenSettings,
    onOpenSources: () -> Unit = onOpenSettings,
    onAddToPlaylist: (Track) -> Unit,
    onViewAlbum: (String) -> Unit
) {
    val palette = LocalLokalPalette.current
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val morneye = remember { (context.applicationContext as LokalNativeApplication).morneye }
    val addons by morneye.addons.collectAsState()
    val hasEnabledAddons = remember(addons) { addons.any { it.enabled } }

    var scope by remember { mutableStateOf(SearchScopeTab.LIBRARY) }
    var onlineTracks by remember { mutableStateOf<List<OnlineTrack>>(emptyList()) }
    var onlineErrors by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var onlineResults by remember { mutableStateOf<List<MorneyeResult>>(emptyList()) }
    var onlineLoading by remember { mutableStateOf(false) }
    var onlineStatus by remember { mutableStateOf<String?>(null) }
    var downloadingKey by remember { mutableStateOf<String?>(null) }
    var selectedOnlineProvider by remember { mutableStateOf<String?>(null) }
    var collapsedProviders by remember { mutableStateOf<Set<String>>(emptySet()) }

    val q = state.searchQuery.trim().lowercase()
    val rawQuery = state.searchQuery.trim()

    LaunchedEffect(rawQuery, hasEnabledAddons) {
        if (rawQuery.length < 2) {
            onlineTracks = emptyList()
            onlineErrors = emptyMap()
            onlineResults = emptyList()
            onlineLoading = false
            return@LaunchedEffect
        }
        onlineLoading = true
        delay(350)
        try {
            val unified = controller.onlineSearchAll(rawQuery, limit = 15)
            onlineTracks = unified.tracks
            onlineErrors = unified.errors
            onlineResults = if (hasEnabledAddons) {
                try { morneye.search(rawQuery, 20, allowPrompt = true) } catch (_: Throwable) { emptyList() }
            } else emptyList()
            onlineStatus = null
        } catch (e: Throwable) {
            onlineTracks = emptyList()
            onlineResults = emptyList()
            onlineStatus = e.message ?: "Online search failed"
        } finally {
            onlineLoading = false
        }
    }
    val matchedTracks = remember(state.filteredTracks, state.tracks, q) {
        if (q.isBlank()) state.tracks.take(10) else state.filteredTracks
    }
    val matchedAlbums = remember(state.tracks, q) {
        state.tracks
            .groupBy { it.album.ifBlank { "Unknown Album" } }
            .entries
            .filter { (album, list) ->
                q.isBlank() || album.lowercase().contains(q) || list.any { it.artist.lowercase().contains(q) }
            }
            .take(12)
    }
    val matchedArtists = remember(state.tracks, q) {
        state.tracks
            .groupBy { it.artist.ifBlank { "Unknown Artist" } }
            .entries
            .filter { (artist, _) -> q.isBlank() || artist.lowercase().contains(q) }
            .take(12)
    }
    val matchedFolders = remember(state.tracks, q) {
        state.tracks
            .groupBy { it.folderPath.ifBlank { "Music" } }
            .entries
            .filter { (folder, tracks) ->
                q.isBlank() || folder.lowercase().contains(q) ||
                    tracks.any { it.title.lowercase().contains(q) }
            }
            .sortedBy { it.key.lowercase() }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.obsidianBg),
        contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 14.dp, bottom = 175.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // 1:1 Flutter clean Search Header
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(44.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "Search",
                    style = MaterialTheme.typography.headlineLarge,
                    fontSize = 26.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = (-0.8).sp,
                    color = palette.textPrimary
                )
                LokalGlassCircleButton(
                    icon = Icons.Default.Settings,
                    contentDescription = "Settings",
                    onClick = onOpenSettings
                )
            }
        }

        // Main Search Input
        item {
            OutlinedTextField(
                value = state.searchQuery,
                onValueChange = { controller.updateSearchQuery(it) },
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("Search tracks, artists, albums, genres…", color = palette.textMuted, fontSize = LokalType.BodyLarge) },
                leadingIcon = { Icon(Icons.Default.Search, null, tint = palette.textSecondary, modifier = Modifier.size(20.dp)) },
                trailingIcon = {
                    if (state.searchQuery.isNotEmpty()) {
                        IconButton(onClick = { controller.updateSearchQuery("") }) {
                            Icon(Icons.Default.Close, "Clear", tint = palette.textSecondary, modifier = Modifier.size(18.dp))
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(LokalRadius.Lg),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = palette.accent,
                    unfocusedBorderColor = palette.border2,
                    focusedContainerColor = palette.surfaceCard,
                    unfocusedContainerColor = palette.surfaceCard,
                    focusedTextColor = palette.textPrimary,
                    unfocusedTextColor = palette.textPrimary
                )
            )
        }

        // Scope Pills
        item {
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SearchScopeTab.entries.forEach { tab ->
                    val active = scope == tab
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(if (active) palette.accent else palette.surfaceCard)
                            .clickable { scope = tab }
                            .padding(horizontal = 14.dp, vertical = 8.dp)
                    ) {
                        Text(
                            tab.label,
                            fontSize = LokalType.Body,
                            fontWeight = FontWeight.Medium,
                            color = if (active) palette.onAccent else palette.textSecondary
                        )
                    }
                }
            }
        }

        // Online Sources + Mornye Add-on Results (grouped by provider with filter chips & collapse toggles)
        if (scope == SearchScopeTab.ONLINE || (scope == SearchScopeTab.ALL && rawQuery.length >= 2)) {
            val groupedOnline = LinkedHashMap<String, Pair<MutableList<OnlineTrack>, MutableList<MorneyeResult>>>()
            onlineTracks.forEach { t ->
                val label = t.sourceName.ifBlank { t.sourceId.uppercase() }
                groupedOnline.getOrPut(label) { mutableListOf<OnlineTrack>() to mutableListOf<MorneyeResult>() }.first.add(t)
            }
            onlineResults.forEach { r ->
                val label = r.addonName.ifBlank { r.addonKey }
                groupedOnline.getOrPut(label) { mutableListOf<OnlineTrack>() to mutableListOf<MorneyeResult>() }.second.add(r)
            }
            val providerNames = groupedOnline.keys.toList()
            val effectiveFilter = selectedOnlineProvider?.takeIf { it in groupedOnline }
            val visibleProviders = if (effectiveFilter != null) listOf(effectiveFilter) else providerNames

            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "Online (${onlineTracks.size + onlineResults.size})",
                        style = MaterialTheme.typography.titleLarge,
                        color = palette.textPrimary
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (onlineLoading) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = palette.accent
                            )
                        }
                        TextButton(onClick = onOpenSources) { Text("Sources", fontSize = LokalType.Caption) }
                        TextButton(onClick = onOpenAddons) { Text("Add-ons", fontSize = LokalType.Caption) }
                    }
                }
            }
            if (providerNames.size > 1) {
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        val allSelected = effectiveFilter == null
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(if (allSelected) palette.accent else palette.surfaceCard)
                                .clickable { selectedOnlineProvider = null }
                                .padding(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Text(
                                "All Providers",
                                fontSize = LokalType.Caption,
                                fontWeight = FontWeight.Medium,
                                color = if (allSelected) palette.onAccent else palette.textSecondary
                            )
                        }
                        providerNames.forEach { pName ->
                            val count = groupedOnline[pName]?.let { it.first.size + it.second.size } ?: 0
                            val active = effectiveFilter == pName
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(50))
                                    .background(if (active) palette.accent else palette.surfaceCard)
                                    .clickable { selectedOnlineProvider = if (active) null else pName }
                                    .padding(horizontal = 12.dp, vertical = 6.dp)
                            ) {
                                Text(
                                    "$pName ($count)",
                                    fontSize = LokalType.Caption,
                                    fontWeight = FontWeight.Medium,
                                    color = if (active) palette.onAccent else palette.textSecondary,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }
            }
            if (onlineErrors.isNotEmpty()) {
                item {
                    Text(
                        onlineErrors.entries.joinToString(" · ") { "${it.key.uppercase()}: ${it.value}" },
                        fontSize = LokalType.Caption,
                        color = palette.danger
                    )
                }
            }
            onlineStatus?.let { msg ->
                item { Text(msg, fontSize = LokalType.Small, color = palette.textSecondary) }
            }
            if (!onlineLoading && rawQuery.length < 2) {
                item {
                    Text(
                        "Type at least 2 characters to search online sources (Kouzu, Monochrome, SoundCloud, YTM, HTTP & Mornye add-ons).",
                        style = MaterialTheme.typography.bodyMedium,
                        color = palette.textSecondary
                    )
                }
            } else if (!onlineLoading && onlineTracks.isEmpty() && onlineResults.isEmpty()) {
                item {
                    Text(
                        "No online matches for “$rawQuery”.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = palette.textSecondary
                    )
                }
            } else {
                visibleProviders.forEach { providerLabel ->
                    val pair = groupedOnline[providerLabel] ?: return@forEach
                    val pTracks = pair.first
                    val pResults = pair.second
                    val pTotal = pTracks.size + pResults.size
                    val isCollapsed = providerLabel in collapsedProviders && effectiveFilter == null

                    item(key = "prov_hdr_$providerLabel") {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(LokalRadius.Md))
                                .clickable {
                                    collapsedProviders = if (providerLabel in collapsedProviders) {
                                        collapsedProviders - providerLabel
                                    } else {
                                        collapsedProviders + providerLabel
                                    }
                                }
                                .padding(horizontal = 4.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    providerLabel.uppercase(),
                                    fontFamily = DMMonoFontFamily,
                                    fontSize = LokalType.Caption,
                                    fontWeight = FontWeight.Bold,
                                    color = palette.accent
                                )
                                Text(
                                    "$pTotal",
                                    fontFamily = DMMonoFontFamily,
                                    fontSize = LokalType.Micro,
                                    color = palette.textSecondary
                                )
                            }
                            Icon(
                                imageVector = if (isCollapsed) Icons.Default.ExpandMore else Icons.Default.ExpandLess,
                                contentDescription = if (isCollapsed) "Expand $providerLabel" else "Collapse $providerLabel",
                                tint = palette.textMuted,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }

                    if (!isCollapsed) {
                        items(pTracks, key = { "online_${it.sourceId}_${it.id}" }) { t ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .lokalSurface(cornerRadius = LokalRadius.Lg)
                                    .clickable {
                                        controller.playOnlineTrack(
                                            t,
                                            onError = { err ->
                                                onlineStatus = err
                                                Toast.makeText(context, err, Toast.LENGTH_LONG).show()
                                            }
                                        )
                                    }
                                    .padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                TrackArtwork(
                                    artworkUri = t.artworkUrl,
                                    size = 48.dp,
                                    cornerRadius = LokalRadius.Sm,
                                    seed = "${t.artist}:${t.title}"
                                )
                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(t.title, style = MaterialTheme.typography.titleMedium, color = palette.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(
                                        t.album.takeIf { it.isNotBlank() }?.let { "${t.artist} · $it" } ?: t.artist,
                                        fontSize = LokalType.Small,
                                        color = palette.textSecondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    val qBadge = t.quality.ifBlank { t.codec }.uppercase()
                                    if (qBadge.isNotBlank()) {
                                        Text(qBadge, fontFamily = DMMonoFontFamily, fontSize = LokalType.Micro, color = palette.textSecondary, maxLines = 1)
                                    }
                                }
                                IconButton(onClick = {
                                    controller.playOnlineTrack(
                                        t,
                                        onResolved = { resolved ->
                                            controller.downloadTrackToMusic(resolved) { result ->
                                                val message = result.fold(
                                                    onSuccess = { path -> "Downloaded to $path" },
                                                    onFailure = { error -> error.message ?: "Download failed" }
                                                )
                                                onlineStatus = message
                                                Toast.makeText(context, message, Toast.LENGTH_LONG).show()
                                            }
                                        },
                                        onError = { err ->
                                            onlineStatus = err
                                            Toast.makeText(context, err, Toast.LENGTH_LONG).show()
                                        },
                                        playResolved = false
                                    )
                                }) {
                                    Icon(Icons.Default.Download, "Download", tint = palette.accent)
                                }
                                Icon(Icons.Default.PlayArrow, "Stream", tint = palette.accent)
                            }
                        }
                        items(pResults, key = { "morneye_${it.addonKey}_${it.id}" }) { r ->
                            val rowKey = "${r.addonKey}:${r.id}"
                            val isBusy = downloadingKey == rowKey
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .lokalSurface(cornerRadius = LokalRadius.Lg)
                                    .clickable(enabled = downloadingKey == null) {
                                        coroutineScope.launch {
                                            downloadingKey = rowKey
                                            onlineStatus = "Preparing ${r.title}…"
                                            try {
                                                val file = morneye.fetch(r, preferAtmos = state.preferDolbyAtmos) { done, total ->
                                                    onlineStatus = if (total > 0) {
                                                        "Downloading ${r.title}: ${done * 100 / total}%"
                                                    } else {
                                                        "Downloading ${r.title}: ${done / 1024} KB"
                                                    }
                                                }
                                                val atmosVerified = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                                    com.lokal.music.nativeapp.audio.LokalAtmos.isAtmosFile(file.path)
                                                }
                                                controller.playQueue(
                                                    listOf(
                                                        Track(
                                                            id = "morneye:${r.addonKey}:${r.id}",
                                                            title = r.title,
                                                            artist = r.artist,
                                                            album = r.album ?: "",
                                                            durationMs = r.durationMs ?: 0L,
                                                            uri = Uri.fromFile(file).toString(),
                                                            artworkUri = r.artworkUrl,
                                                            isRemoteStream = false,
                                                            hasAtmos = atmosVerified
                                                        )
                                                    ),
                                                    source = r.addonName
                                                )
                                                onlineStatus = null
                                            } catch (e: Throwable) {
                                                val err = e.message ?: "Could not play this track"
                                                onlineStatus = err
                                                Toast.makeText(context, err, Toast.LENGTH_LONG).show()
                                            } finally {
                                                downloadingKey = null
                                            }
                                        }
                                    }
                                    .padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                TrackArtwork(
                                    artworkUri = r.artworkUrl,
                                    size = 48.dp,
                                    cornerRadius = LokalRadius.Sm,
                                    seed = "${r.artist}:${r.title}"
                                )
                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(r.title, style = MaterialTheme.typography.titleMedium, color = palette.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(
                                        r.album?.takeIf { it.isNotBlank() }?.let { "${r.artist} · $it" } ?: r.artist,
                                        fontSize = LokalType.Small,
                                        color = palette.textSecondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    val qBadge = listOfNotNull(
                                        r.quality?.uppercase(),
                                        if (r.atmosAvailable) "ATMOS" else null
                                    ).joinToString(" · ")
                                    if (qBadge.isNotBlank()) {
                                        Text(qBadge, fontFamily = DMMonoFontFamily, fontSize = LokalType.Micro, color = palette.accent, maxLines = 1)
                                    }
                                }
                                if (isBusy) {
                                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = palette.accent)
                                } else {
                                    IconButton(onClick = {
                                        coroutineScope.launch {
                                            downloadingKey = rowKey
                                            try {
                                                val file = morneye.fetch(r, preferAtmos = state.preferDolbyAtmos)
                                                controller.importDownloadedFileToMusic(
                                                    file,
                                                    Track(
                                                        id = "morneye:${r.addonKey}:${r.id}",
                                                        title = r.title,
                                                        artist = r.artist,
                                                        album = r.album ?: "",
                                                        durationMs = r.durationMs ?: 0L,
                                                        uri = Uri.fromFile(file).toString(),
                                                        artworkUri = r.artworkUrl
                                                    )
                                                ) { result ->
                                                    val message = result.fold(
                                                        onSuccess = { path -> "Downloaded to $path" },
                                                        onFailure = { error -> error.message ?: "Download failed" }
                                                    )
                                                    onlineStatus = message
                                                    Toast.makeText(context, message, Toast.LENGTH_LONG).show()
                                                }
                                            } catch (e: Throwable) {
                                                val err = e.message ?: "Download failed"
                                                onlineStatus = err
                                                Toast.makeText(context, err, Toast.LENGTH_LONG).show()
                                            } finally {
                                                downloadingKey = null
                                            }
                                        }
                                    }) {
                                        Icon(Icons.Default.Download, "Download", tint = palette.accent)
                                    }
                                    Icon(Icons.Default.PlayArrow, "Download & Play", tint = palette.accent)
                                }
                            }
                        }
                    }
                }
            }
        }

        // Tracks Section
        if (scope == SearchScopeTab.ALL || scope == SearchScopeTab.LIBRARY) {
            item {
                Text(
                    "Local Library (${matchedTracks.size})",
                    style = MaterialTheme.typography.titleLarge,
                    color = palette.textPrimary
                )
            }
            if (matchedTracks.isEmpty()) {
                item {
                    Text(
                        if (q.isBlank()) "Scan your library to search all local tracks." else "No local matches for “${state.searchQuery}”.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = palette.textSecondary
                    )
                }
            } else {
                itemsIndexed(matchedTracks, key = { _, t -> "search_${t.id}" }) { idx, track ->
                    TrackRow(
                        track = track,
                        isActive = state.currentTrack?.id == track.id,
                        isPlaying = state.isPlaying,
                        onClick = { controller.playQueue(matchedTracks, idx, source = "Search") },
                        onToggleLike = { controller.toggleLike(track.id) },
                        onPlayNext = { controller.playNext(track) },
                        onAddToQueue = { controller.addToQueue(track) },
                        onAddToPlaylist = { onAddToPlaylist(track) },
                        onViewAlbum = onViewAlbum
                    )
                }
            }
        }

        // Albums Section
        if ((scope == SearchScopeTab.ALL || scope == SearchScopeTab.ALBUMS) && matchedAlbums.isNotEmpty()) {
            item {
                Text("Albums (${matchedAlbums.size})", style = MaterialTheme.typography.titleLarge, color = palette.textPrimary)
            }
            items(matchedAlbums, key = { "alb_${it.key}" }) { (albumName, list) ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .lokalSurface(cornerRadius = LokalRadius.Lg)
                        .clickable { onViewAlbum(albumName) }
                        .padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    TrackArtwork(artworkUri = list.firstOrNull()?.artworkUri, size = 48.dp, cornerRadius = LokalRadius.Sm, seed = albumName)
                    Column(modifier = Modifier.weight(1f)) {
                        Text(albumName, style = MaterialTheme.typography.titleMedium, color = palette.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("${list.first().artist} · ${list.size} tracks", fontSize = LokalType.Small, color = palette.textSecondary, maxLines = 1)
                    }
                    Icon(Icons.Default.ChevronRight, null, tint = palette.textMuted)
                }
            }
        }

        // Artists Section
        if ((scope == SearchScopeTab.ALL || scope == SearchScopeTab.ARTISTS) && matchedArtists.isNotEmpty()) {
            item {
                Text("Artists (${matchedArtists.size})", style = MaterialTheme.typography.titleLarge, color = palette.textPrimary)
            }
            items(matchedArtists, key = { "art_${it.key}" }) { (artistName, list) ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .lokalSurface(cornerRadius = LokalRadius.Lg)
                        .clickable { controller.playQueue(list, 0, source = artistName) }
                        .padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    TrackArtwork(artworkUri = list.firstOrNull()?.artworkUri, size = 44.dp, cornerRadius = 50.dp, seed = artistName)
                    Column(modifier = Modifier.weight(1f)) {
                        Text(artistName, style = MaterialTheme.typography.titleMedium, color = palette.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("${list.size} local tracks", fontSize = LokalType.Small, color = palette.textSecondary)
                    }
                    Icon(Icons.Default.PlayArrow, "Play", tint = palette.accent)
                }
            }

            if ((scope == SearchScopeTab.ALL || scope == SearchScopeTab.FOLDERS) && matchedFolders.isNotEmpty()) {
                item {
                    Text("Folders (${matchedFolders.size})", style = MaterialTheme.typography.titleLarge, color = palette.textPrimary)
                }
                items(matchedFolders, key = { "folder_${it.key}" }) { (folderName, tracks) ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .lokalSurface(cornerRadius = LokalRadius.Lg)
                            .clickable { controller.playQueue(tracks, 0, source = folderName) }
                            .padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .clip(RoundedCornerShape(LokalRadius.Sm))
                                .background(palette.accent.copy(alpha = 0.14f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Default.Folder, null, tint = palette.accent)
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(folderName, style = MaterialTheme.typography.titleMedium, color = palette.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("${tracks.size} local tracks", fontSize = LokalType.Small, color = palette.textSecondary)
                        }
                        Icon(Icons.Default.PlayArrow, "Play folder", tint = palette.accent)
                    }
                }
            }
        }
    }
}
