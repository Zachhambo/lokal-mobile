package com.lokal.music.nativeapp.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.automirrored.filled.PlaylistPlay
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lokal.music.nativeapp.audio.formatTimeMs
import com.lokal.music.nativeapp.model.Track
import com.lokal.music.nativeapp.model.formatTrackSpec
import com.lokal.music.nativeapp.ui.theme.CalSansFontFamily
import com.lokal.music.nativeapp.ui.theme.DMMonoFontFamily
import com.lokal.music.nativeapp.ui.theme.LocalLokalPalette
import com.lokal.music.nativeapp.ui.theme.LokalRadius
import com.lokal.music.nativeapp.ui.theme.LokalType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.text.DateFormat
import java.util.Date
import java.util.Locale

data class EnrichedTrackMetadata(
    val fileSizeBytes: Long? = null,
    val albumArtist: String? = null,
    val trackNumber: String? = null,
    val discNumber: String? = null,
    val channels: Int? = null,
    val sampleRateHz: Int? = null,
    val bitrateKbps: Int? = null,
    val mimeType: String? = null,
    val displayPath: String? = null
)

fun formatFileSize(bytes: Long?): String {
    if (bytes == null || bytes <= 0L) return "Unknown"
    return when {
        bytes >= 1024L * 1024L * 1024L -> String.format(Locale.US, "%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0))
        bytes >= 1024L * 1024L -> String.format(Locale.US, "%.2f MB", bytes / (1024.0 * 1024.0))
        bytes >= 1024L -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
        else -> "$bytes B"
    }
}

fun trackSourceLabel(track: Track): String {
    val id = track.id.lowercase(Locale.US)
    val uri = track.uri.lowercase(Locale.US)
    return when {
        id.startsWith("morneye:") -> "Morneye add-on"
        id.startsWith("online:kouzu:") -> "Kouzu"
        id.startsWith("online:monochrome:") -> "Monochrome"
        id.startsWith("online:ytm:") -> "YouTube Music"
        id.startsWith("online:soundcloud:") -> "SoundCloud"
        id.startsWith("online:http:") -> "HTTP add-on"
        id.startsWith("radio:") -> "Internet Radio"
        id.startsWith("smb:") || uri.startsWith("smb://") -> "Network server (SMB)"
        id.startsWith("dav:") || id.contains("webdav") -> "WebDAV"
        id.startsWith("subsonic:") -> "Subsonic"
        id.startsWith("jellyfin:") -> "Jellyfin"
        track.isRemoteStream || uri.startsWith("http") -> "Online source"
        else -> "Local file"
    }
}

@Composable
fun rememberEnrichedTrackMetadata(track: Track): EnrichedTrackMetadata {
    val context = LocalContext.current
    var meta by remember(track.id, track.uri) {
        mutableStateOf(
            EnrichedTrackMetadata(
                sampleRateHz = track.sampleRateHz,
                bitrateKbps = track.bitrateKbps,
                displayPath = track.folderPath.takeIf { it.isNotBlank() } ?: track.uri
            )
        )
    }
    LaunchedEffect(track.id, track.uri) {
        meta = withContext(Dispatchers.IO) { loadEnrichedMetadata(context, track) }
    }
    return meta
}

private fun loadEnrichedMetadata(context: Context, track: Track): EnrichedTrackMetadata {
    var sizeBytes: Long? = null
    var albumArtist: String? = null
    var trackNum: String? = null
    var discNum: String? = null
    var channels: Int? = null
    var sampleRate: Int? = track.sampleRateHz
    var bitrate: Int? = track.bitrateKbps
    var mime: String? = null
    var displayPath: String? = track.folderPath.takeIf { it.isNotBlank() } ?: track.uri

    val isHttp = track.uri.startsWith("http://", ignoreCase = true) || track.uri.startsWith("https://", ignoreCase = true)
    if (!isHttp && track.uri.isNotBlank()) {
        runCatching {
            val uri = if (track.uri.startsWith("/")) Uri.fromFile(File(track.uri)) else Uri.parse(track.uri)
            if (uri.scheme == ContentResolver.SCHEME_FILE || track.uri.startsWith("/")) {
                val f = File(uri.path ?: track.uri)
                if (f.isFile) {
                    sizeBytes = f.length()
                    displayPath = f.absolutePath
                }
            } else if (uri.scheme == ContentResolver.SCHEME_CONTENT) {
                context.contentResolver.query(
                    uri,
                    arrayOf(OpenableColumns.SIZE, @Suppress("DEPRECATION") android.provider.MediaStore.Audio.Media.DATA),
                    null,
                    null,
                    null
                )?.use { c ->
                    if (c.moveToFirst()) {
                        val sizeIdx = c.getColumnIndex(OpenableColumns.SIZE)
                        if (sizeIdx >= 0 && !c.isNull(sizeIdx)) {
                            sizeBytes = c.getLong(sizeIdx).takeIf { it > 0L }
                        }
                        @Suppress("DEPRECATION")
                        val dataIdx = c.getColumnIndex(android.provider.MediaStore.Audio.Media.DATA)
                        if (dataIdx >= 0 && !c.isNull(dataIdx)) {
                            val p = c.getString(dataIdx)
                            if (!p.isNullOrBlank()) displayPath = p
                        }
                    }
                }
                if (sizeBytes == null) {
                    context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { afd ->
                        if (afd.length > 0L) sizeBytes = afd.length
                    }
                }
            }

            val retriever = MediaMetadataRetriever()
            try {
                if (uri.scheme == ContentResolver.SCHEME_CONTENT) {
                    var ok = false
                    try {
                        retriever.setDataSource(context, uri)
                        ok = true
                    } catch (_: Throwable) {}
                    if (!ok) {
                        context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                            retriever.setDataSource(pfd.fileDescriptor)
                        }
                    }
                } else {
                    retriever.setDataSource(uri.path ?: track.uri)
                }
                albumArtist = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST)?.takeIf { it.isNotBlank() }
                trackNum = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_CD_TRACK_NUMBER)?.takeIf { it.isNotBlank() }
                discNum = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DISC_NUMBER)?.takeIf { it.isNotBlank() }
                mime = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_MIMETYPE)?.takeIf { it.isNotBlank() }
                if (bitrate == null || bitrate == 0) {
                    bitrate = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE)?.toIntOrNull()?.div(1000)
                }
                if (sampleRate == null || sampleRate == 0) {
                    sampleRate = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_SAMPLERATE)?.toIntOrNull()
                }
            } finally {
                runCatching { retriever.release() }
            }

            val extractor = MediaExtractor()
            try {
                if (uri.scheme == ContentResolver.SCHEME_CONTENT) {
                    extractor.setDataSource(context, uri, null)
                } else {
                    extractor.setDataSource(uri.path ?: track.uri)
                }
                for (i in 0 until extractor.trackCount) {
                    val fmt = extractor.getTrackFormat(i)
                    val m = fmt.getString(MediaFormat.KEY_MIME).orEmpty()
                    if (m.startsWith("audio/")) {
                        if (mime.isNullOrBlank()) mime = m
                        if (fmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                            channels = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        }
                        if ((sampleRate == null || sampleRate == 0) && fmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                            sampleRate = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        }
                        break
                    }
                }
            } catch (_: Throwable) {
            } finally {
                runCatching { extractor.release() }
            }
        }
    }

    return EnrichedTrackMetadata(
        fileSizeBytes = sizeBytes,
        albumArtist = albumArtist,
        trackNumber = trackNum,
        discNumber = discNum,
        channels = channels,
        sampleRateHz = sampleRate,
        bitrateKbps = bitrate,
        mimeType = mime,
        displayPath = displayPath
    )
}

@Composable
fun SongInfoDetailsContent(
    track: Track,
    onLightText: Boolean = false,
    onOpenSignalPath: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val palette = LocalLokalPalette.current
    val enriched = rememberEnrichedTrackMetadata(track)
    val primaryColor = if (onLightText) Color.White else palette.textPrimary
    val secondaryColor = if (onLightText) Color.White.copy(alpha = 0.58f) else palette.textSecondary
    val dividerColor = if (onLightText) Color.White.copy(alpha = 0.10f) else palette.border

    val addedStr = remember(track.addedAt) {
        if (track.addedAt > 0L) {
            runCatching { DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(track.addedAt)) }.getOrNull()
        } else null
    }

    val channelLabel = when (enriched.channels) {
        1 -> "Mono (1 ch)"
        2 -> "Stereo (2 ch)"
        6 -> "5.1 (6 ch)"
        8 -> "7.1 (8 ch)"
        null -> null
        else -> "${enriched.channels} ch"
    }

    val sampleRateLabel = enriched.sampleRateHz?.takeIf { it > 0 }?.let { hz ->
        if (hz % 1000 == 0) "${hz / 1000} kHz" else String.format(Locale.US, "%.1f kHz", hz / 1000.0)
    }
    val bitDepthLabel = track.bitDepth?.takeIf { it > 0 }?.let { "$it-bit" }
    val bitrateLabel = enriched.bitrateKbps?.takeIf { it > 0 }?.let { "$it kbps" }
    val formatLabel = buildString {
        append(track.codec.uppercase(Locale.US).ifBlank { enriched.mimeType?.substringAfter('/')?.uppercase(Locale.US) ?: "AUDIO" })
        if (!track.qualityTier.isBlank()) append(" · ${track.qualityTier}")
    }

    val rows = buildList {
        add("Title" to track.title)
        add("Artist" to track.artist)
        if (track.album.isNotBlank()) add("Album" to track.album)
        if (!enriched.albumArtist.isNullOrBlank() && enriched.albumArtist != track.artist) {
            add("Album artist" to enriched.albumArtist)
        }
        if (track.durationMs > 0L) add("Duration" to formatTimeMs(track.durationMs))
        add("Source" to trackSourceLabel(track))
        add("File size" to formatFileSize(enriched.fileSizeBytes))
        add("Format" to formatLabel)
        if (track.hasAtmos) add("Spatial audio" to "Dolby Atmos (E-AC-3 JOC / AC-4)")
        if (sampleRateLabel != null) add("Sample rate" to sampleRateLabel)
        if (bitDepthLabel != null) add("Bit depth" to bitDepthLabel)
        if (bitrateLabel != null) add("Bitrate" to bitrateLabel)
        if (channelLabel != null) add("Channels" to channelLabel)
        add("Resolution" to formatTrackSpec(track))
        if (track.genre.isNotBlank()) add("Genre" to track.genre)
        if (track.year > 0) add("Year" to track.year.toString())
        if (!enriched.trackNumber.isNullOrBlank()) add("Track #" to enriched.trackNumber)
        if (!enriched.discNumber.isNullOrBlank()) add("Disc #" to enriched.discNumber)
        if (addedStr != null) add("Added" to addedStr)
        add("Local plays" to track.playCount.toString())
        val pathText = enriched.displayPath.orEmpty()
        if (pathText.isNotBlank()) add("File path" to pathText)
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Text(
            "Song Info & File Details",
            fontFamily = CalSansFontFamily,
            fontSize = LokalType.TitleLarge,
            color = primaryColor
        )
        Text(
            "Tap file path to copy · Verified metadata & decoder record",
            fontSize = LokalType.Small,
            color = secondaryColor
        )
        Spacer(Modifier.height(8.dp))
        HorizontalDivider(color = dividerColor)

        rows.forEach { (label, value) ->
            val isPath = label == "File path"
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .let { m ->
                        if (isPath) {
                            m.clickable {
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                cm?.setPrimaryClip(ClipData.newPlainText("File path", value))
                                Toast.makeText(context, "Copied path", Toast.LENGTH_SHORT).show()
                            }
                        } else m
                    }
                    .padding(vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top
            ) {
                Text(
                    label,
                    fontSize = LokalType.Body,
                    color = secondaryColor,
                    modifier = Modifier.padding(end = 16.dp)
                )
                Text(
                    value,
                    fontFamily = if (isPath || label in setOf("File size", "Sample rate", "Bitrate", "Bit depth", "Duration", "Local plays")) DMMonoFontFamily else null,
                    fontSize = if (isPath) LokalType.Caption else LokalType.Body,
                    fontWeight = FontWeight.Medium,
                    color = primaryColor,
                    maxLines = if (isPath) 3 else 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
            }
            HorizontalDivider(color = dividerColor.copy(alpha = 0.65f))
        }

        if (onOpenSignalPath != null) {
            Spacer(Modifier.height(12.dp))
            Button(
                onClick = onOpenSignalPath,
                colors = ButtonDefaults.buttonColors(containerColor = palette.accent, contentColor = palette.onAccent),
                shape = RoundedCornerShape(50),
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Default.GraphicEq, null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Inspect Signal Path", fontWeight = FontWeight.SemiBold)
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SongInfoBottomSheet(
    track: Track,
    onDismiss: () -> Unit,
    onOpenSignalPath: (() -> Unit)? = null
) {
    val palette = LocalLokalPalette.current
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = palette.surfaceCard,
        dragHandle = { BottomSheetDefaults.DragHandle(color = palette.textMuted.copy(alpha = 0.45f)) }
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 580.dp)
                .padding(horizontal = 24.dp)
        ) {
            SongInfoDetailsContent(
                track = track,
                onLightText = false,
                onOpenSignalPath = onOpenSignalPath?.let { cb ->
                    {
                        onDismiss()
                        cb()
                    }
                }
            )
        }
    }
}

fun shareTrackNative(context: Context, track: Track) {
    try {
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, "${track.title} — ${track.artist}\n${track.album}".trim())
        }
        context.startActivity(Intent.createChooser(sendIntent, "Share song"))
    } catch (_: Throwable) {}
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TrackActionsBottomSheet(
    track: Track,
    onDismiss: () -> Unit,
    onPlayNext: () -> Unit,
    onAddToQueue: () -> Unit,
    onToggleLike: () -> Unit,
    onAddToPlaylist: (() -> Unit)? = null,
    onRemoveFromPlaylist: (() -> Unit)? = null,
    onStartRadio: (() -> Unit)? = null,
    onViewAlbum: ((String) -> Unit)? = null,
    onViewArtist: ((String) -> Unit)? = null,
    onSendToDesktop: (() -> Unit)? = null,
    onShareAsCard: (() -> Unit)? = null,
    onDeleteTrack: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val palette = LocalLokalPalette.current
    var showSongInfo by remember { mutableStateOf(false) }
    var showShareCard by remember { mutableStateOf(false) }
    var showDeleteConfirm by remember { mutableStateOf(false) }
    val isLocalFile = !track.isRemoteStream && !track.uri.startsWith("http", ignoreCase = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = palette.surfaceCard,
        dragHandle = { BottomSheetDefaults.DragHandle(color = palette.textMuted.copy(alpha = 0.45f)) }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                TrackArtwork(
                    artworkUri = track.artworkUri,
                    size = 52.dp,
                    cornerRadius = 8.dp,
                    seed = "${track.artist}:${track.album}"
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        track.title,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        color = palette.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        listOfNotNull(track.artist.takeIf { it.isNotBlank() }, track.album.takeIf { it.isNotBlank() })
                            .joinToString(" · "),
                        fontSize = 13.sp,
                        color = palette.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            HorizontalDivider(color = palette.border)
            Spacer(Modifier.height(4.dp))

            if (onRemoveFromPlaylist != null) {
                SheetActionRow(Icons.Default.PlaylistRemove, "Remove from playlist", palette.danger) {
                    onDismiss()
                    onRemoveFromPlaylist()
                }
            }
            SheetActionRow(Icons.AutoMirrored.Filled.PlaylistPlay, "Play next", palette.accent) {
                onDismiss()
                onPlayNext()
            }
            SheetActionRow(Icons.AutoMirrored.Filled.PlaylistAdd, "Add to queue") {
                onDismiss()
                onAddToQueue()
            }
            if (isLocalFile && onSendToDesktop != null) {
                SheetActionRow(Icons.Default.Send, "Send to desktop") {
                    onDismiss()
                    onSendToDesktop()
                }
            }
            if (onStartRadio != null) {
                SheetActionRow(Icons.Default.Radio, "Start radio") {
                    onDismiss()
                    onStartRadio()
                }
            }
            SheetActionRow(
                icon = if (track.liked) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                label = if (track.liked) "Unlike" else "Like",
                tint = if (track.liked) palette.accent else null
            ) {
                onDismiss()
                onToggleLike()
            }
            if (onAddToPlaylist != null) {
                SheetActionRow(Icons.Default.PlaylistAdd, "Add to a playlist") {
                    onDismiss()
                    onAddToPlaylist()
                }
            }
            if (onViewAlbum != null && track.album.isNotBlank()) {
                SheetActionRow(Icons.Default.Album, "Go to album") {
                    onDismiss()
                    onViewAlbum(track.album)
                }
            }
            if (onViewArtist != null && track.artist.isNotBlank()) {
                SheetActionRow(Icons.Default.Person, "Go to artist") {
                    onDismiss()
                    onViewArtist(track.artist)
                }
            }
            SheetActionRow(Icons.Default.Info, "Song info") {
                showSongInfo = true
            }
            SheetActionRow(Icons.Default.Share, "Share") {
                onDismiss()
                shareTrackNative(context, track)
            }
            SheetActionRow(Icons.Default.Style, "Share as card") {
                if (onShareAsCard != null) {
                    onDismiss()
                    onShareAsCard()
                } else {
                    showShareCard = true
                }
            }
            if (isLocalFile && onDeleteTrack != null) {
                HorizontalDivider(color = palette.border, modifier = Modifier.padding(vertical = 6.dp))
                SheetActionRow(Icons.Default.DeleteOutline, "Remove from library", palette.danger) {
                    showDeleteConfirm = true
                }
            }
        }
    }

    if (showSongInfo) {
        SongInfoBottomSheet(
            track = track,
            onDismiss = { showSongInfo = false }
        )
    }

    if (showShareCard) {
        ShareCardBottomSheet(
            track = track,
            lines = emptyList(),
            initialActiveIndex = 0,
            onDismiss = { showShareCard = false }
        )
    }

    if (showDeleteConfirm && onDeleteTrack != null) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            containerColor = palette.surfaceElevated,
            title = { Text("Remove from library?", color = palette.textPrimary) },
            text = { Text("Remove “${track.title}” from Lokal's library index?", color = palette.textSecondary) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDeleteConfirm = false
                        onDismiss()
                        onDeleteTrack()
                    }
                ) {
                    Text("Remove", color = palette.danger, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) {
                    Text("Cancel", color = palette.textSecondary)
                }
            }
        )
    }
}

@Composable
private fun SheetActionRow(
    icon: ImageVector,
    label: String,
    tint: Color? = null,
    onClick: () -> Unit
) {
    val palette = LocalLokalPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(LokalRadius.Md))
            .clickable(onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint ?: palette.textPrimary.copy(alpha = 0.84f),
            modifier = Modifier.size(22.dp)
        )
        Text(
            label,
            fontSize = 15.sp,
            fontWeight = FontWeight.Medium,
            color = tint ?: palette.textPrimary
        )
    }
}
