package com.lokal.music.nativeapp.ui.screens

import com.lokal.music.nativeapp.ui.theme.LokalType
import com.lokal.music.nativeapp.ui.theme.LokalRadius
import android.os.SystemClock
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lokal.music.nativeapp.audio.LokalUiState
import com.lokal.music.nativeapp.audio.PlayerController
import com.lokal.music.nativeapp.audio.formatTimeMs
import com.lokal.music.nativeapp.ui.components.TrackArtwork
import com.lokal.music.nativeapp.ui.theme.LocalLokalPalette
import com.lokal.music.nativeapp.ui.theme.TabularNumStyle
import com.lokal.music.nativeapp.ui.theme.obsidianCard
import org.json.JSONObject

@Composable
fun LinkDevicesScreen(
    state: LokalUiState,
    controller: PlayerController
) {
    val palette = LocalLokalPalette.current
    var manualHost by remember { mutableStateOf("") }
    var manualExpanded by remember { mutableStateOf(false) }
    var desktopSearch by remember { mutableStateOf("") }
    var remoteSection by remember { mutableIntStateOf(0) } // 0 = Remote, 1 = Desktop Queue, 2 = Desktop Library

    // 60fps smooth position interpolation when Desktop is playing
    var interpolatedPosMs by remember { mutableLongStateOf(state.remoteState.positionMs) }
    LaunchedEffect(
        state.remoteState.connected,
        state.remoteState.playing,
        state.remoteState.positionMs,
        state.remoteState.syncedAtElapsedMs,
        state.remoteState.durationMs
    ) {
        val rs = state.remoteState
        if (!rs.connected || !rs.playing) {
            interpolatedPosMs = rs.positionMs
            return@LaunchedEffect
        }
        while (true) {
            withFrameMillis {
                val elapsed = (SystemClock.elapsedRealtime() - rs.syncedAtElapsedMs).coerceAtLeast(0L)
                val next = (rs.positionMs + (elapsed * rs.speed).toLong())
                    .coerceIn(0L, rs.durationMs.coerceAtLeast(rs.positionMs))
                interpolatedPosMs = next
            }
        }
    }

    val activeOutputTitle = if (state.remoteState.connected && state.remoteState.playing && !state.isPlaying) {
        state.remoteState.deviceName
    } else {
        "This Phone"
    }
    val activeOutputSub = when {
        state.remoteState.connected && state.remoteState.playing && !state.isPlaying ->
            "Controlling ${state.remoteState.deviceName} over LAN"
        state.currentTrack?.isRemoteStream == true ->
            "Streaming Handoff from Desktop · Local Output"
        state.isPlaying ->
            "Playing locally via Media3 · OS Mixer"
        else ->
            "Ready for local playback or Desktop Handoff"
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.obsidianBg),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 176.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Header + Discovery Toggle
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Devices & Link", style = MaterialTheme.typography.headlineLarge, color = palette.textPrimary)
                    Text("Lokal Link v2 · Morneye Handoff", style = MaterialTheme.typography.bodyMedium, color = palette.textSecondary)
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(
                            if (state.linkDiscoveryRunning) palette.success.copy(alpha = 0.16f)
                            else palette.accent.copy(alpha = 0.16f)
                        )
                        .border(
                            1.dp,
                            if (state.linkDiscoveryRunning) palette.success.copy(alpha = 0.5f)
                            else palette.accent.copy(alpha = 0.5f),
                            RoundedCornerShape(50)
                        )
                        .clickable {
                            if (state.linkDiscoveryRunning) controller.stopLinkDiscovery()
                            else controller.startLinkDiscovery()
                        }
                        .padding(horizontal = 14.dp, vertical = 9.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(
                            Icons.Default.WifiTethering,
                            contentDescription = null,
                            tint = if (state.linkDiscoveryRunning) palette.success else palette.accent,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = if (state.linkDiscoveryRunning) "Scanning LAN" else "Discover",
                            fontSize = LokalType.Small,
                            fontWeight = FontWeight.Bold,
                            color = if (state.linkDiscoveryRunning) palette.success else palette.accent
                        )
                    }
                }
            }
        }

        // Active Output Header Card
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .obsidianCard(
                        cornerRadius = 22.dp,
                        highlightAccent = true,
                        accentOverride = if (state.remoteState.connected) palette.success else palette.accent
                    )
                    .padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(46.dp)
                        .clip(CircleShape)
                        .background(
                            (if (state.remoteState.connected) palette.success else palette.accent).copy(alpha = 0.16f)
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (activeOutputTitle == "This Phone") Icons.Default.Smartphone else Icons.Default.DesktopMac,
                        contentDescription = null,
                        tint = if (state.remoteState.connected) palette.success else palette.accent,
                        modifier = Modifier.size(22.dp)
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "ACTIVE OUTPUT",
                        fontSize = LokalType.Micro,
                        fontWeight = FontWeight.ExtraBold,
                        letterSpacing = 1.1.sp,
                        color = palette.accent
                    )
                    Text(
                        text = "Playing on: $activeOutputTitle",
                        style = MaterialTheme.typography.titleLarge,
                        color = palette.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = activeOutputSub,
                        style = MaterialTheme.typography.bodyMedium,
                        color = palette.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        state.linkStatusMessage?.let { msg ->
            item {
                Text(msg, fontSize = LokalType.Small, color = palette.secondaryAccent)
            }
        }

        // Connected Remote Deck + Glowing 1-Tap Seamless Handoff Banner
        if (state.remoteState.connected) {
            val rs = state.remoteState
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .obsidianCard(cornerRadius = 24.dp, highlightAccent = true)
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    // Desktop Device Header
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                            Box(Modifier.size(9.dp).clip(CircleShape).background(palette.success))
                            Column {
                                Text(rs.deviceName, style = MaterialTheme.typography.titleMedium, color = palette.textPrimary)
                                Text(rs.baseUrl, fontSize = LokalType.Caption, color = palette.textSecondary)
                            }
                        }
                        TextButton(onClick = { controller.disconnectDesktop() }) {
                            Text("Disconnect", color = palette.danger, fontSize = LokalType.Small, fontWeight = FontWeight.Bold)
                        }
                    }

                    // Glowing 1-Tap Seamless Handoff Banner
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(LokalRadius.Xl))
                            .background(
                                Brush.linearGradient(
                                    listOf(
                                        palette.accent.copy(alpha = 0.16f),
                                        palette.secondaryAccent.copy(alpha = 0.10f)
                                    )
                                )
                            )
                            .border(1.dp, palette.accent.copy(alpha = 0.35f), RoundedCornerShape(LokalRadius.Xl))
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "1-TAP SEAMLESS HANDOFF",
                            fontSize = LokalType.Micro,
                            fontWeight = FontWeight.ExtraBold,
                            letterSpacing = 1.sp,
                            color = palette.accent
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = { controller.handoffPullToPhone() },
                                enabled = !state.isHandoffBusy,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = palette.accent,
                                    contentColor = palette.onAccent
                                ),
                                shape = RoundedCornerShape(50),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Default.Smartphone, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(5.dp))
                                Text("Hand Off to Phone", fontWeight = FontWeight.Bold, fontSize = LokalType.Small, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            OutlinedButton(
                                onClick = { controller.handoffPushToDesktop() },
                                enabled = !state.isHandoffBusy && state.currentTrack != null,
                                shape = RoundedCornerShape(50),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Default.DesktopMac, contentDescription = null, tint = palette.secondaryAccent, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(5.dp))
                                Text("Send to Desktop", color = palette.textPrimary, fontWeight = FontWeight.SemiBold, fontSize = LokalType.Small, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }

                    // Active Desktop Track + 60fps Scrubber
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TrackArtwork(
                            artworkUri = rs.artworkUrl,
                            size = 58.dp,
                            cornerRadius = LokalRadius.Lg,
                            seed = "${rs.artist}:${rs.album}"
                        )
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = rs.title.ifBlank { "Idle on Desktop" },
                                style = MaterialTheme.typography.titleMedium,
                                color = palette.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = rs.artist.ifBlank { rs.album },
                                style = MaterialTheme.typography.bodyMedium,
                                color = palette.textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        IconButton(onClick = { controller.sendDesktopCommand("toggle_like") }) {
                            Icon(
                                if (rs.liked) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                                contentDescription = "Like on Desktop",
                                tint = if (rs.liked) palette.accent else palette.textSecondary
                            )
                        }
                    }

                    val dur = rs.durationMs.coerceAtLeast(1L)
                    Slider(
                        value = (interpolatedPosMs.toFloat() / dur.toFloat()).coerceIn(0f, 1f),
                        onValueChange = { frac ->
                            val targetMs = (frac * dur).toLong()
                            interpolatedPosMs = targetMs
                            controller.sendDesktopCommand("seek", JSONObject().put("position_ms", targetMs))
                        },
                        colors = SliderDefaults.colors(
                            thumbColor = palette.textPrimary,
                            activeTrackColor = palette.accent,
                            inactiveTrackColor = Color.White.copy(alpha = 0.14f)
                        )
                    )
                    Row(
                        Modifier.fillMaxWidth().offset(y = (-6).dp),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(formatTimeMs(interpolatedPosMs), style = TabularNumStyle, color = palette.textSecondary)
                        Text(formatTimeMs(rs.durationMs), style = TabularNumStyle, color = palette.textSecondary)
                    }

                    // Transport Controls
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(onClick = { controller.sendDesktopCommand("toggle_shuffle") }) {
                            Icon(Icons.Default.Shuffle, contentDescription = "Shuffle", tint = if (rs.shuffle) palette.accent else palette.textSecondary)
                        }
                        IconButton(onClick = { controller.sendDesktopCommand("previous") }) {
                            Icon(Icons.Default.SkipPrevious, contentDescription = "Previous", tint = palette.textPrimary, modifier = Modifier.size(30.dp))
                        }
                        Box(
                            modifier = Modifier
                                .size(54.dp)
                                .clip(CircleShape)
                                .background(palette.accent)
                                .clickable { controller.sendDesktopCommand("toggle") },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                if (rs.playing) Icons.Default.Pause else Icons.Default.PlayArrow,
                                contentDescription = "Toggle Desktop Play",
                                tint = palette.onAccent,
                                modifier = Modifier.size(30.dp)
                            )
                        }
                        IconButton(onClick = { controller.sendDesktopCommand("next") }) {
                            Icon(Icons.Default.SkipNext, contentDescription = "Next", tint = palette.textPrimary, modifier = Modifier.size(30.dp))
                        }
                        IconButton(onClick = { controller.sendDesktopCommand("cycle_repeat") }) {
                            Icon(Icons.Default.Repeat, contentDescription = "Repeat", tint = if (rs.repeatMode != "off") palette.accent else palette.textSecondary)
                        }
                    }

                    // Desktop Volume Slider
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.AutoMirrored.Filled.VolumeUp, contentDescription = null, tint = palette.textSecondary, modifier = Modifier.size(19.dp))
                        Slider(
                            value = rs.volume.coerceIn(0f, 1f),
                            onValueChange = { v -> controller.sendDesktopCommand("volume", JSONObject().put("volume", v.toDouble())) },
                            modifier = Modifier.weight(1f),
                            colors = SliderDefaults.colors(thumbColor = palette.accent, activeTrackColor = palette.accent)
                        )
                        Text("${(rs.volume * 100).toInt()}%", style = TabularNumStyle, color = palette.textSecondary)
                    }

                    // Segmented Remote Section Bar (Remote · Queue · Desktop Library)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(50))
                            .background(palette.surfaceElevated)
                            .padding(3.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        listOf("Deck", "Queue (${state.remoteQueue.size})", "Library").forEachIndexed { idx, label ->
                            val selected = remoteSection == idx
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(50))
                                    .background(if (selected) palette.accent else Color.Transparent)
                                    .clickable { remoteSection = idx }
                                    .padding(vertical = 7.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    label,
                                    fontSize = LokalType.Caption,
                                    fontWeight = FontWeight.Bold,
                                    color = if (selected) palette.onAccent else palette.textSecondary,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }
            }

            if (remoteSection == 1) {
                if (state.remoteQueue.isNotEmpty()) {
                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Desktop Queue", style = MaterialTheme.typography.titleMedium, color = palette.textPrimary)
                            TextButton(onClick = { controller.sendDesktopCommand("queue_clear") }) {
                                Text("Clear Queue", color = palette.danger, fontSize = LokalType.Small)
                            }
                        }
                    }
                }
                itemsIndexed(state.remoteQueue) { idx, item ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .obsidianCard(cornerRadius = 15.dp, highlightAccent = item.isCurrent)
                            .clickable { controller.sendDesktopCommand("queue_jump", JSONObject().put("index", idx)) }
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(item.title, color = if (item.isCurrent) palette.accent else palette.textPrimary, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(item.artist, color = palette.textSecondary, style = MaterialTheme.typography.bodyMedium, maxLines = 1)
                        }
                        IconButton(onClick = { controller.sendDesktopCommand("queue_remove", JSONObject().put("index", idx)) }, modifier = Modifier.size(32.dp)) {
                            Icon(Icons.Default.Close, contentDescription = "Remove", tint = palette.textMuted, modifier = Modifier.size(17.dp))
                        }
                    }
                }
            } else if (remoteSection == 2) {
                item {
                    OutlinedTextField(
                        value = desktopSearch,
                        onValueChange = {
                            desktopSearch = it
                            controller.searchDesktopLibrary(it)
                        },
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = { Text("Search Desktop library…", color = palette.textMuted) },
                        leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, tint = palette.accent) },
                        singleLine = true,
                        shape = RoundedCornerShape(50),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = palette.accent,
                            unfocusedBorderColor = palette.cardBorderTop,
                            focusedContainerColor = palette.surfaceCard,
                            unfocusedContainerColor = palette.surfaceCard,
                            focusedTextColor = palette.textPrimary,
                            unfocusedTextColor = palette.textPrimary
                        )
                    )
                }
                itemsIndexed(state.remoteLibraryResults) { _, item ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .obsidianCard(cornerRadius = 15.dp)
                            .clickable { controller.sendDesktopCommand("play_track_id", JSONObject().put("track_id", item.id)) }
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(item.title, color = palette.textPrimary, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("${item.artist} · ${item.album}", color = palette.textSecondary, style = MaterialTheme.typography.bodyMedium, maxLines = 1)
                        }
                        Icon(Icons.Default.PlayArrow, contentDescription = "Play on Desktop", tint = palette.accent)
                    }
                }
            }
        }

        // Live LAN Discovered Desktops (UDP 47832)
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Discovered on Wi-Fi", style = MaterialTheme.typography.titleLarge, color = palette.textPrimary)
                Text("UDP 47832", fontSize = LokalType.Caption, color = palette.textMuted, fontWeight = FontWeight.Bold)
            }
        }
        if (state.discoveredDevices.isEmpty()) {
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .obsidianCard(cornerRadius = LokalRadius.Xl)
                        .padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        if (state.linkDiscoveryRunning) "Listening for Lokal Desktop on your Wi-Fi…"
                        else "No Desktop beacons yet",
                        style = MaterialTheme.typography.titleMedium,
                        color = palette.textPrimary
                    )
                    Text(
                        "Tap Discover to auto-find Lokal Desktop 1.1.0 on the same LAN, or expand Manual Connection below.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = palette.textSecondary
                    )
                }
            }
        } else {
            itemsIndexed(state.discoveredDevices) { _, dev ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .obsidianCard(cornerRadius = LokalRadius.Xl, highlightAccent = dev.playing)
                        .clickable { controller.connectDesktop(dev.baseUrl) }
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(RoundedCornerShape(LokalRadius.Md))
                            .background(palette.accent.copy(alpha = 0.14f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Default.Computer, contentDescription = null, tint = palette.accent, modifier = Modifier.size(22.dp))
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(dev.name, style = MaterialTheme.typography.titleMedium, color = palette.textPrimary)
                        val liveTrack = if (!dev.title.isNullOrBlank()) {
                            "${if (dev.playing) "▶ " else ""}${dev.title}${dev.artist?.let { " · $it" } ?: ""}"
                        } else {
                            "${dev.host}:${dev.port} · Ready"
                        }
                        Text(
                            text = liveTrack + if (dev.pinRequired) " · PIN" else "",
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (dev.playing) palette.accent else palette.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(palette.accent)
                            .padding(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        Text("Connect", fontSize = LokalType.Caption, fontWeight = FontWeight.Bold, color = palette.onAccent)
                    }
                }
            }
        }

        // Collapsible Manual IP + Optional 6-Digit PIN Card
        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .obsidianCard(cornerRadius = LokalRadius.Xl)
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { manualExpanded = !manualExpanded },
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text("Manual IP & PIN Connection", style = MaterialTheme.typography.titleMedium, color = palette.textPrimary)
                        Text("Connect directly if UDP broadcast is blocked", fontSize = LokalType.Small, color = palette.textSecondary)
                    }
                    Icon(
                        imageVector = if (manualExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                        contentDescription = "Toggle Manual Connection",
                        tint = palette.textSecondary
                    )
                }

                AnimatedVisibility(visible = manualExpanded) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 6.dp)) {
                        OutlinedTextField(
                            value = manualHost,
                            onValueChange = { manualHost = it },
                            modifier = Modifier.fillMaxWidth(),
                            placeholder = { Text("192.168.1.42 or 192.168.1.42:47831") },
                            singleLine = true,
                            shape = RoundedCornerShape(LokalRadius.Lg)
                        )
                        OutlinedTextField(
                            value = state.remotePin,
                            onValueChange = { controller.setRemotePin(it) },
                            modifier = Modifier.fillMaxWidth(),
                            placeholder = { Text("Optional 6-digit PIN") },
                            singleLine = true,
                            shape = RoundedCornerShape(LokalRadius.Lg)
                        )
                        Button(
                            onClick = { controller.connectDesktop(manualHost, state.remotePin) },
                            colors = ButtonDefaults.buttonColors(containerColor = palette.accent, contentColor = palette.onAccent),
                            shape = RoundedCornerShape(50),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Connect to Desktop", fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
    }
}
