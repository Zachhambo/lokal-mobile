package com.lokal.music.nativeapp.ui.components

import com.lokal.music.nativeapp.ui.theme.LokalType
import com.lokal.music.nativeapp.ui.theme.LokalRadius
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.automirrored.filled.PlaylistPlay
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.size.Size
import com.lokal.music.nativeapp.core.LokalDiagnostics
import com.lokal.music.nativeapp.audio.formatTimeMs
import com.lokal.music.nativeapp.model.Track
import com.lokal.music.nativeapp.model.formatTrackSpec
import com.lokal.music.nativeapp.ui.theme.DMMonoFontFamily
import com.lokal.music.nativeapp.ui.theme.LocalLokalPalette
import com.lokal.music.nativeapp.ui.theme.TabularNumStyle
import com.lokal.music.nativeapp.ui.theme.ambientColorForSeed

val LocalInvertTrackSwipe = staticCompositionLocalOf { false }

@Composable
fun TrackArtwork(
    artworkUri: String?,
    size: Dp,
    cornerRadius: Dp = 10.dp,
    seed: String? = null,
    modifier: Modifier = Modifier
) {
    val palette = LocalLokalPalette.current
    val context = LocalContext.current
    val density = LocalDensity.current
    val tint = remember(seed, palette.accent) { ambientColorForSeed(seed, palette.accent) }
    val shape = RoundedCornerShape(cornerRadius)
    val px = remember(size, density) { with(density) { size.roundToPx().coerceIn(96, 1024) } }
    val request = remember(artworkUri, px, context) {
        if (artworkUri.isNullOrBlank()) null
        else ImageRequest.Builder(context)
            .data(artworkUri)
            .size(Size(px, px))
            .memoryCacheKey("$artworkUri@$px")
            .diskCacheKey("$artworkUri@$px")
            .crossfade(false)
            .build()
    }
    Box(
        modifier = modifier
            .size(size)
            .clip(shape)
            .background(
                Brush.linearGradient(
                    listOf(
                        tint.copy(alpha = 0.36f),
                        palette.surfaceElevated
                    )
                )
            )
            .border(1.dp, palette.border, shape),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = Icons.Default.Album,
            contentDescription = null,
            tint = Color.White.copy(alpha = 0.65f),
            modifier = Modifier.size(size * 0.40f)
        )
        if (request != null) {
            // Key by artworkUri so LazyColumn/LazyVerticalGrid slot reuse never stalls Coil 2.7.0.
            key(artworkUri) {
                AsyncImage(
                    model = request,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            }
        }
    }
}

@Composable
fun ResponsiveTrackArtwork(
    artworkUri: String?,
    cornerRadius: Dp,
    seed: String? = null,
    showBorder: Boolean = true,
    contentScale: ContentScale = ContentScale.Crop,
    modifier: Modifier = Modifier
) {
    val palette = LocalLokalPalette.current
    val context = LocalContext.current
    val tint = remember(seed, palette.accent) { ambientColorForSeed(seed, palette.accent) }
    val shape = RoundedCornerShape(cornerRadius)
    val request = remember(artworkUri, context) {
        if (artworkUri.isNullOrBlank()) null
        else ImageRequest.Builder(context)
            .data(artworkUri)
            .size(Size(1024, 1024))
            .memoryCacheKey("$artworkUri@full")
            .diskCacheKey("$artworkUri@full")
            .crossfade(false)
            .build()
    }

    Box(
        modifier = modifier
            .clip(shape)
            .background(
                Brush.linearGradient(
                    listOf(
                        tint.copy(alpha = 0.36f),
                        palette.surfaceElevated,
                        Color(0xFF101014)
                    )
                )
            )
            .let { m -> if (showBorder) m.border(1.dp, Color.White.copy(alpha = 0.14f), shape) else m },
        contentAlignment = Alignment.Center
    ) {
        if (request == null) {
            Icon(
                imageVector = Icons.Default.Album,
                contentDescription = null,
                tint = Color.White.copy(alpha = 0.55f),
                modifier = Modifier.fillMaxSize(0.34f)
            )
        } else {
            // Key by artworkUri so Coil never stalls on a reused ConstraintsSizeResolver or ghosts a previous cover.
            key(artworkUri) {
                AsyncImage(
                    model = request,
                    contentDescription = null,
                    contentScale = contentScale,
                    onError = { err ->
                        LokalDiagnostics.warn(
                            "Artwork",
                            "Cover load failed: ${err.result.throwable.message ?: err.result.throwable.javaClass.simpleName} uri=${LokalDiagnostics.redactUri(artworkUri)}"
                        )
                    },
                    modifier = Modifier.fillMaxSize()
                )
            }
        }
    }
}

@Composable
fun QualityBadge(tier: String, modifier: Modifier = Modifier) {
    val palette = LocalLokalPalette.current
    val lower = tier.lowercase()
    val (label, tint) = when {
        lower.contains("hi-res") -> "HI-RES" to palette.hiResGold
        lower.contains("lossless") -> "LOSSLESS" to palette.losslessCyan
        lower.contains("high") -> "HIGH" to palette.textSecondary
        else -> tier.uppercase().take(10) to palette.textMuted
    }
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(LokalRadius.Sm))
            .background(tint.copy(alpha = 0.13f))
            .border(0.75.dp, tint.copy(alpha = 0.38f), RoundedCornerShape(LokalRadius.Sm))
            .padding(horizontal = 6.dp, vertical = 2.dp)
    ) {
        Text(
            text = label,
            fontFamily = DMMonoFontFamily,
            color = tint,
            fontSize = LokalType.Micro,
            fontWeight = FontWeight.Medium,
            letterSpacing = 0.4.sp,
            maxLines = 1
        )
    }
}

@Composable
private fun PlayingBarsIndicator(color: Color) {
    val transition = rememberInfiniteTransition(label = "playingBars")
    val b1 by transition.animateFloat(
        initialValue = 0.35f,
        targetValue = 0.95f,
        animationSpec = infiniteRepeatable(tween(420), RepeatMode.Reverse),
        label = "b1"
    )
    val b2 by transition.animateFloat(
        initialValue = 0.95f,
        targetValue = 0.30f,
        animationSpec = infiniteRepeatable(tween(510), RepeatMode.Reverse),
        label = "b2"
    )
    val b3 by transition.animateFloat(
        initialValue = 0.45f,
        targetValue = 0.85f,
        animationSpec = infiniteRepeatable(tween(370), RepeatMode.Reverse),
        label = "b3"
    )
    Row(
        modifier = Modifier.height(14.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.Bottom
    ) {
        Box(Modifier.width(2.5.dp).fillMaxHeight(b1).clip(RoundedCornerShape(2.dp)).background(color))
        Box(Modifier.width(2.5.dp).fillMaxHeight(b2).clip(RoundedCornerShape(2.dp)).background(color))
        Box(Modifier.width(2.5.dp).fillMaxHeight(b3).clip(RoundedCornerShape(2.dp)).background(color))
    }
}

/**
 * 1:1 port of AI Studio `TrackRow.tsx`:
 * Hairline clean row with optional track index / live playing bars, 44dp artwork, title,
 * artist · DM Mono spec, heart toggle, context menu, and tabular duration.
 */
@Composable
fun TrackRow(
    track: Track,
    isActive: Boolean,
    isPlaying: Boolean = false,
    index: Int? = null,
    showSpec: Boolean = true,
    onClick: () -> Unit,
    onToggleLike: () -> Unit,
    onPlayNext: () -> Unit,
    onAddToQueue: () -> Unit,
    onAddToPlaylist: (() -> Unit)? = null,
    onViewAlbum: ((String) -> Unit)? = null
) {
    val palette = LocalLokalPalette.current
    var menuExpanded by remember { mutableStateOf(false) }
    val heartScale by animateFloatAsState(
        targetValue = if (track.liked) 1.12f else 1.0f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
        label = "heartScale"
    )
    val spec = remember(track.id, track.codec, track.sampleRateHz, track.bitDepth, track.bitrateKbps) {
        formatTrackSpec(track)
    }

    val invertSwipe = LocalInvertTrackSwipe.current
    val swipeRightAction = if (invertSwipe) {
        SwipeAction(Icons.AutoMirrored.Filled.PlaylistAdd, "Add to queue", palette.accent, onAddToQueue)
    } else {
        SwipeAction(Icons.AutoMirrored.Filled.PlaylistPlay, "Play next", palette.accent, onPlayNext)
    }
    val swipeLeftAction = if (invertSwipe) {
        SwipeAction(Icons.AutoMirrored.Filled.PlaylistPlay, "Play next", palette.accent, onPlayNext)
    } else {
        SwipeAction(Icons.AutoMirrored.Filled.PlaylistAdd, "Add to queue", palette.accent, onAddToQueue)
    }
    SwipeActionRow(
        startToEnd = swipeRightAction,
        endToStart = swipeLeftAction
    ) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(LokalRadius.Lg))
            .background(if (isActive) palette.accent.copy(alpha = 0.10f) else palette.obsidianBg)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (index != null) {
            Box(modifier = Modifier.width(22.dp), contentAlignment = Alignment.Center) {
                if (isActive && isPlaying) {
                    PlayingBarsIndicator(color = palette.accent)
                } else {
                    Text(
                        text = "${index + 1}",
                        style = TabularNumStyle,
                        fontSize = LokalType.Small,
                        color = if (isActive) palette.accent else palette.textMuted
                    )
                }
            }
            Spacer(Modifier.width(8.dp))
        }

        TrackArtwork(
            artworkUri = track.artworkUri,
            size = 44.dp,
            cornerRadius = LokalRadius.Sm,
            seed = "${track.artist}:${track.album}"
        )
        Spacer(Modifier.width(12.dp))

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = track.title,
                color = if (isActive) palette.accent else palette.textPrimary,
                fontSize = LokalType.BodyLarge,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(2.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = track.artist,
                    color = palette.textSecondary,
                    fontSize = LokalType.Small,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                if (showSpec) {
                    Text(
                        text = " · ",
                        color = palette.textMuted,
                        fontSize = LokalType.Small
                    )
                    Text(
                        text = spec,
                        style = TabularNumStyle,
                        fontSize = LokalType.Caption,
                        color = palette.textSecondary.copy(alpha = 0.85f),
                        maxLines = 1
                    )
                }
            }
        }

        if (track.durationMs > 0L) {
            Spacer(Modifier.width(6.dp))
            Text(
                text = formatTimeMs(track.durationMs),
                style = TabularNumStyle,
                fontSize = LokalType.Caption,
                color = palette.textMuted
            )
        }

        IconButton(onClick = onToggleLike, modifier = Modifier.size(48.dp)) {
            Icon(
                imageVector = if (track.liked) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                contentDescription = if (track.liked) "Unlike track" else "Like track",
                tint = if (track.liked) palette.accent else palette.textMuted,
                modifier = Modifier
                    .size(18.dp)
                    .scale(heartScale)
            )
        }

        Box {
            IconButton(onClick = { menuExpanded = true }, modifier = Modifier.size(48.dp)) {
                Icon(
                    imageVector = Icons.Default.MoreHoriz,
                    contentDescription = "More actions for ${track.title}",
                    tint = palette.textSecondary,
                    modifier = Modifier.size(20.dp)
                )
            }
            DropdownMenu(
                expanded = menuExpanded,
                onDismissRequest = { menuExpanded = false },
                containerColor = palette.surfaceElevated
            ) {
                DropdownMenuItem(
                    leadingIcon = { Icon(Icons.Default.QueuePlayNext, null, tint = palette.accent, modifier = Modifier.size(18.dp)) },
                    text = { Text("Play Next", color = palette.textPrimary) },
                    onClick = {
                        menuExpanded = false
                        onPlayNext()
                    }
                )
                DropdownMenuItem(
                    leadingIcon = { Icon(Icons.AutoMirrored.Filled.PlaylistAdd, null, tint = palette.textSecondary, modifier = Modifier.size(18.dp)) },
                    text = { Text("Add to Queue", color = palette.textPrimary) },
                    onClick = {
                        menuExpanded = false
                        onAddToQueue()
                    }
                )
                if (onAddToPlaylist != null) {
                    DropdownMenuItem(
                        leadingIcon = { Icon(Icons.Default.PlaylistAdd, null, tint = palette.textSecondary, modifier = Modifier.size(18.dp)) },
                        text = { Text("Add to Playlist", color = palette.textPrimary) },
                        onClick = {
                            menuExpanded = false
                            onAddToPlaylist()
                        }
                    )
                }
                if (onViewAlbum != null && track.album.isNotBlank()) {
                    DropdownMenuItem(
                        leadingIcon = { Icon(Icons.Default.Album, null, tint = palette.secondaryAccent, modifier = Modifier.size(18.dp)) },
                        text = { Text("View Album", color = palette.textPrimary) },
                        onClick = {
                            menuExpanded = false
                            onViewAlbum(track.album)
                        }
                    )
                }
            }
        }
    }
    }
}
