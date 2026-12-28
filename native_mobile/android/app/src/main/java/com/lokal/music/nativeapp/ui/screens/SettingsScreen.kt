package com.lokal.music.nativeapp.ui.screens

import com.lokal.music.nativeapp.ui.theme.LokalType
import com.lokal.music.nativeapp.ui.theme.LokalRadius
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.webkit.CookieManager
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import com.lokal.music.nativeapp.ui.components.LokalGlassCircleButton
import com.lokal.music.nativeapp.ui.components.YouTubeMusicSignInDialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lokal.music.nativeapp.BuildConfig
import com.lokal.music.nativeapp.R
import java.net.HttpURLConnection
import java.net.URL
import org.json.JSONObject
import com.lokal.music.nativeapp.audio.LokalUiState
import com.lokal.music.nativeapp.audio.PlayerController
import com.lokal.music.nativeapp.core.AppUpdater
import com.lokal.music.nativeapp.core.LokalCoreBridge
import com.lokal.music.nativeapp.core.LokalDiagnostics
import com.lokal.music.nativeapp.core.UpdateFlowState
import com.lokal.music.nativeapp.model.*
import com.lokal.music.nativeapp.ui.theme.DMMonoFontFamily
import com.lokal.music.nativeapp.ui.theme.LocalLokalPalette
import com.lokal.music.nativeapp.ui.theme.lokalSurface
import com.lokal.music.nativeapp.ui.theme.lokalSurface2
import kotlin.math.abs

enum class SettingsCategory(
    val label: String,
    val subtitle: String,
    val icon: ImageVector,
    val keywords: String
) {
    APPEARANCE(
        "Appearance & Now Playing",
        "6 themes, 12 accents, Rotating CD, seekbar & performance mode",
        Icons.Default.Palette,
        "theme dark oled light midnight warm ocean accent rotating cd cover waveform hairline performance mode"
    ),
    PLAYBACK(
        "Playback & Lyrics",
        "Crossfade, gapless, speed, sleep timer, Smart Shuffle & lyrics",
        Icons.Default.Tune,
        "playback crossfade gapless skip silence replaygain shuffle cooldown speed sleep lyrics syllable"
    ),
    AUDIO(
        "Audio, Bit-Perfect & DAC",
        "USB DAC bit-perfect mode, Bluetooth, Dolby Atmos & signal path",
        Icons.Default.SpatialAudio,
        "audio bit perfect usb dac uac2 bluetooth atmos dolby spatial signal path quality ceiling eco"
    ),
    LIBRARY(
        "Library & Storage",
        "MediaStore scan, short-audio filter & lossless audit",
        Icons.Default.Storage,
        "library storage scan mediastore lossless flac short duration 30s 60s ignore ringtone clip"
    ),
    SOURCES(
        "Online Sources, Servers & Radio",
        "Kouzu, Monochrome, SoundCloud, HTTP Add-ons, Subsonic/Jellyfin/WebDAV & Radio",
        Icons.Default.CloudQueue,
        "sources kouzu muzo monochrome soundcloud http addon subsonic navidrome jellyfin webdav radio"
    ),
    ACCOUNTS(
        "Accounts & YouTube Music",
        "YouTube Music, Spotify, Last.fm, ListenBrainz & Lokal Link",
        Icons.Default.Link,
        "accounts youtube music innertubex spotify lastfm listenbrainz scrobble link udp"
    ),
    ADDONS(
        "Mornye add-ons",
        "Sandboxed add-ons that find music from other sources",
        Icons.Default.Extension,
        "mornye morneye addon add-on extension plugin sflx provider source"
    ),
    ABOUT(
        "About Lokal",
        "Version ${BuildConfig.VERSION_NAME} (Native), diagnostics, Rust Core & GPL-3.0 license",
        Icons.Default.Info,
        "about version rust license gpl logs crash diagnostics export"
    )
}

@Composable
fun SettingsScreen(
    state: LokalUiState,
    controller: PlayerController,
    isTablet: Boolean,
    initialCategory: SettingsCategory = SettingsCategory.APPEARANCE,
    onScanLibrary: () -> Unit,
    onClose: () -> Unit
) {
    val palette = LocalLokalPalette.current
    val context = LocalContext.current
    val folderPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            val docId = runCatching {
                android.provider.DocumentsContract.getTreeDocumentId(uri)
            }.getOrNull().orEmpty()
            val relativePath = docId.substringAfter(':', "").trim().trim('/')
            if (relativePath.isNotEmpty()) {
                controller.addCustomMusicFolder(relativePath)
                Toast.makeText(context, "Added folder: $relativePath", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(context, "Pick a subfolder (e.g. Music or FLAC) instead of storage root.", Toast.LENGTH_LONG).show()
            }
        }
    }
    var activeCategory by remember(initialCategory) { mutableStateOf(initialCategory) }
    var mobileDrillOpen by remember(initialCategory) { mutableStateOf(initialCategory != SettingsCategory.APPEARANCE) }
    var searchQuery by remember { mutableStateOf("") }

    BackHandler(enabled = !isTablet && mobileDrillOpen) {
        mobileDrillOpen = false
    }

    val q = searchQuery.trim().lowercase()
    val visibleCategories = remember(q) {
        if (q.isBlank()) SettingsCategory.entries
        else SettingsCategory.entries.filter {
            it.label.lowercase().contains(q) || it.subtitle.lowercase().contains(q) || it.keywords.contains(q)
        }
    }
    val effectiveCategory = if (activeCategory in visibleCategories) activeCategory else visibleCategories.firstOrNull() ?: SettingsCategory.APPEARANCE

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.obsidianBg)
    ) {
        // 1:1 Flutter Clean Settings Header (circular glass Back/Close chevron, NO bright accent "Done" button)
        Column(modifier = Modifier.fillMaxWidth().padding(start = 20.dp, end = 16.dp, top = 12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth().height(44.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                LokalGlassCircleButton(
                    icon = Icons.Default.ChevronLeft,
                    contentDescription = "Back",
                    onClick = {
                        if (!isTablet && mobileDrillOpen) mobileDrillOpen = false else onClose()
                    }
                )
                Text(
                    text = if (!isTablet && mobileDrillOpen) effectiveCategory.label else "Settings",
                    style = MaterialTheme.typography.headlineLarge,
                    fontSize = 24.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = (-0.6).sp,
                    color = palette.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
            }

            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("Filter settings…", fontSize = LokalType.Body, color = palette.textMuted) },
                leadingIcon = { Icon(Icons.Default.Search, null, tint = palette.textSecondary, modifier = Modifier.size(18.dp)) },
                trailingIcon = {
                    if (searchQuery.isNotEmpty()) {
                        IconButton(onClick = { searchQuery = "" }) {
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
                    unfocusedContainerColor = palette.surfaceCard,
                    focusedTextColor = palette.textPrimary,
                    unfocusedTextColor = palette.textPrimary
                )
            )
            Spacer(Modifier.height(6.dp))
        }

        // Master-Detail Split Preferences (Tablet side-by-side; Mobile clean drill-down)
        Row(modifier = Modifier.weight(1f).fillMaxWidth()) {
            if (isTablet || !mobileDrillOpen) {
                LazyColumn(
                    modifier = Modifier
                        .weight(if (isTablet) 0.36f else 1f)
                        .fillMaxHeight(),
                    contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 175.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    visibleCategories.forEach { cat ->
                        item(key = cat.name) {
                            val active = effectiveCategory == cat && (isTablet || mobileDrillOpen)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(LokalRadius.Lg))
                                    .background(if (active) palette.accent.copy(alpha = 0.14f) else Color.Transparent)
                                    .clickable {
                                        activeCategory = cat
                                        mobileDrillOpen = true
                                    }
                                    .padding(horizontal = 12.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.weight(1f)) {
                                    Icon(cat.icon, null, tint = if (active) palette.accent else palette.textPrimary, modifier = Modifier.size(19.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(cat.label, fontSize = LokalType.BodyLarge, fontWeight = FontWeight.Medium, color = if (active) palette.accent else palette.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(cat.subtitle, fontSize = LokalType.Small, color = palette.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                                if (!isTablet) {
                                    Icon(Icons.Default.ChevronRight, null, tint = palette.textMuted, modifier = Modifier.size(18.dp))
                                }
                            }
                        }
                    }
                }
            }

            if (isTablet) {
                VerticalDivider(color = palette.border)
            }

            if (isTablet || mobileDrillOpen) {
                LazyColumn(
                    modifier = Modifier
                        .weight(if (isTablet) 0.64f else 1f)
                        .fillMaxHeight(),
                    contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 14.dp, bottom = 175.dp),
                    verticalArrangement = Arrangement.spacedBy(18.dp)
                ) {
                    when (effectiveCategory) {
                        SettingsCategory.APPEARANCE -> {
                            // 6 Themes
                            item {
                                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    SectionEyebrow("THEME")
                                    LokalThemeId.entries.chunked(3).forEach { row ->
                                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            row.forEach { t ->
                                                val active = state.themeId == t
                                                Column(
                                                    modifier = Modifier
                                                        .weight(1f)
                                                        .clip(RoundedCornerShape(LokalRadius.Lg))
                                                        .background(Color(t.bgHex))
                                                        .border(if (active) 2.dp else 1.dp, if (active) palette.accent else Color(t.border2Hex), RoundedCornerShape(LokalRadius.Lg))
                                                        .clickable { controller.setThemeId(t) }
                                                        .padding(10.dp),
                                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                                ) {
                                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                                        Box(Modifier.size(14.dp).clip(CircleShape).background(Color(t.defaultAccentHex)))
                                                        if (active) Icon(Icons.Default.Check, null, tint = Color(t.textHex), modifier = Modifier.size(14.dp))
                                                    }
                                                    Text(t.label, fontSize = LokalType.Small, fontWeight = FontWeight.SemiBold, color = Color(t.textHex), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                }
                                            }
                                        }
                                    }
                                }
                            }

                            // 12 Accent Presets
                            item {
                                HorizontalDivider(color = palette.border)
                                Spacer(Modifier.height(14.dp))
                                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    SectionEyebrow("ACCENT COLOR (12 PRESETS)")
                                    Row(
                                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        LOKAL_ACCENT_PRESETS.forEach { preset ->
                                            val active = state.accentHex == preset.hex
                                            Row(
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(50))
                                                    .background(palette.surfaceElevated)
                                                    .border(if (active) 1.5.dp else 1.dp, if (active) Color(preset.hex) else palette.border, RoundedCornerShape(50))
                                                    .clickable { controller.setAccentHex(preset.hex) }
                                                    .padding(horizontal = 10.dp, vertical = 7.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
                                                Box(Modifier.size(12.dp).clip(CircleShape).background(Color(preset.hex)))
                                                Text(preset.name, fontSize = LokalType.Small, fontWeight = FontWeight.Medium, color = palette.textPrimary)
                                            }
                                        }
                                    }
                                }
                            }

                            // NOW PLAYING APPEARANCE SECTION
                            item {
                                HorizontalDivider(color = palette.border)
                                Spacer(Modifier.height(14.dp))
                                Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                                    SectionEyebrow("NOW PLAYING")

                                    SettingsPillChoiceRow(
                                        title = "Now Playing Artwork Style",
                                        subtitle = if (state.fullscreenCoverMode) {
                                            "Turn off Fullscreen Cover Mode to use Rotating CD"
                                        } else {
                                            "Album Cover or Lokal Desktop Rotating CD"
                                        },
                                        options = PlayerArtworkStyle.entries.map { it to it.label },
                                        selected = if (state.fullscreenCoverMode) PlayerArtworkStyle.COVER else state.playerArtworkStyle,
                                        disabledOptions = if (state.fullscreenCoverMode) setOf(PlayerArtworkStyle.ROTATING_CD) else emptySet(),
                                        onSelect = { controller.setPlayerArtworkStyle(it) }
                                    )

                                    SettingsToggleRow(
                                        title = "Home greeting and subheader",
                                        subtitle = "Show the greeting and listening subtitle on Local, Discovery and Flow. Turn off to free up vertical space.",
                                        checked = state.showHomeGreeting,
                                        onCheckedChange = { controller.setShowHomeGreeting(it) }
                                    )

                                    SettingsToggleRow(
                                        title = "Fullscreen Cover Mode",
                                        subtitle = "Edge-to-edge poster art behind player controls (or double-tap artwork)",
                                        checked = state.fullscreenCoverMode,
                                        onCheckedChange = { controller.setFullscreenCoverMode(it) }
                                    )

                                    SettingsToggleRow(
                                        title = "Moving covers",
                                        subtitle = "Play an animated cover or Spotify Canvas in the player when available",
                                        checked = state.motionCoversEnabled,
                                        onCheckedChange = { controller.setMotionCoversEnabled(it) }
                                    )

                                    if (state.motionCoversEnabled) {
                                        Column(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .lokalSurface(cornerRadius = 14.dp)
                                                .padding(12.dp),
                                            verticalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Text(
                                                "MOVING COVER SOURCES",
                                                fontFamily = DMMonoFontFamily,
                                                fontSize = 10.sp,
                                                letterSpacing = 0.8.sp,
                                                color = palette.textSecondary
                                            )
                                            Row(
                                                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
                                                listOf(
                                                    "apple" to "Apple Music",
                                                    "spotify" to "Spotify Canvas",
                                                    "tidal" to "Tidal",
                                                    "community" to "Community",
                                                    "m8tec" to "m8tec"
                                                ).forEach { (id, label) ->
                                                    val enabled = id in state.motionCoverSources
                                                    FilterChip(
                                                        selected = enabled,
                                                        onClick = { controller.toggleMotionCoverSource(id) },
                                                        label = { Text(label, fontSize = LokalType.Caption) }
                                                    )
                                                }
                                            }
                                            SettingsToggleRow(
                                                title = "Prioritize Spotify Canvas",
                                                subtitle = "Check Spotify Canvas before album motion covers",
                                                checked = state.motionSpotifyFirst,
                                                onCheckedChange = { controller.setMotionSpotifyFirst(it) }
                                            )
                                        }
                                    }

                                    run {
                                        val uiPrefs = remember { context.getSharedPreferences("lokal_ui", Context.MODE_PRIVATE) }
                                        var autoOnline by remember { mutableStateOf(uiPrefs.getBoolean("auto_online_albums", true)) }
                                        SettingsToggleRow(
                                            title = "Auto-load online album & artist info",
                                            subtitle = "Fetch the online catalogue automatically when opening albums and artists",
                                            checked = autoOnline,
                                            onCheckedChange = {
                                                autoOnline = it
                                                uiPrefs.edit().putBoolean("auto_online_albums", it).apply()
                                            }
                                        )
                                    }

                                    SettingsPillChoiceRow(
                                        title = "Seekbar Style",
                                        subtitle = "Bars, flowing sine wave, pixel matrix, pill, or hairline",
                                        options = SeekbarStyle.entries.map { it to it.label },
                                        selected = state.seekbarStyle,
                                        onSelect = { controller.setSeekbarStyle(it) }
                                    )

                                    SettingsPillChoiceRow(
                                        title = "Performance Mode",
                                        subtitle = "Off (full chromatic drift) · Performance (reduced blur) · Ultra (solid gradient)",
                                        options = RenderingBudget.entries.map { it to it.label },
                                        selected = state.renderingBudget,
                                        onSelect = { controller.setRenderingBudget(it) }
                                    )
                                }
                            }
                        }

                        SettingsCategory.PLAYBACK -> {
                            item {
                                val bpLocked = state.bitPerfectUsbEnabled
                                Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                                    if (bpLocked) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .lokalSurface2(cornerRadius = LokalRadius.Lg)
                                                .padding(16.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                                        ) {
                                            Icon(Icons.Default.GraphicEq, contentDescription = null, tint = palette.accent)
                                            Text(
                                                "DSP controls (Crossfade, ReplayGain, Skip Silence, Playback Speed) are locked off while Bit-Perfect USB DAC mode is active.",
                                                fontSize = LokalType.Small,
                                                color = palette.textPrimary
                                            )
                                        }
                                    }

                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                        Text("Crossfade Duration", fontSize = LokalType.BodyLarge, fontWeight = FontWeight.Medium, color = if (bpLocked) palette.textMuted else palette.textPrimary)
                                        Text(if (state.crossfadeSec == 0 || bpLocked) "Off" else "${state.crossfadeSec}s", fontFamily = DMMonoFontFamily, fontSize = LokalType.Small, color = if (bpLocked) palette.textMuted else palette.accent)
                                    }
                                    Slider(
                                        value = if (bpLocked) 0f else state.crossfadeSec.toFloat(),
                                        onValueChange = { if (!bpLocked) controller.setPlaybackPref(crossfadeSec = it.toInt()) },
                                        enabled = !bpLocked,
                                        valueRange = 0f..12f,
                                        colors = SliderDefaults.colors(thumbColor = palette.accent, activeTrackColor = palette.accent, inactiveTrackColor = palette.border2)
                                    )
                                    if (!bpLocked && state.crossfadeSec > 0) {
                                        SettingsPillChoiceRow(
                                            title = "Crossfade Curve",
                                            subtitle = "Transition volume contour",
                                            options = listOf("equal_power" to "Equal power", "linear" to "Linear", "sqrt" to "Square root", "s_curve" to "S-curve"),
                                            selected = state.crossfadeCurve,
                                            onSelect = { controller.setPlaybackPref(crossfadeCurve = it) }
                                        )
                                    }

                                    SettingsToggleRow("Gapless Playback", if (bpLocked) "Managed directly by USB DAC path" else "Seamless album & live set transitions", state.gapless) { controller.setPlaybackPref(gapless = it) }
                                    SettingsToggleRow("Skip Silence", "Trim dead air automatically between tracks (disabled in bit-perfect)", state.skipSilence && !bpLocked) {
                                        if (!bpLocked) controller.setPlaybackPref(skipSilence = it)
                                    }
                                    SettingsToggleRow("Duck on Interruption", "Lower volume briefly during notification / focus events", state.duckOnInterruption) { controller.setPlaybackPref(duckOnInterruption = it) }

                                    HorizontalDivider(color = palette.border)
                                    SettingsPillChoiceRow(
                                        title = "ReplayGain Mode",
                                        subtitle = if (bpLocked) "Locked off in Bit-Perfect mode" else "Tag-based loudness normalization (Non-Bit-Perfect DSP)",
                                        options = listOf("off" to "Off", "track" to "Track", "album" to "Album", "smart" to "Smart"),
                                        selected = if (bpLocked) "off" else state.replayGainMode,
                                        onSelect = { if (!bpLocked) controller.setPlaybackPref(replayGainMode = it) }
                                    )
                                    if (!bpLocked && state.replayGainMode != "off") {
                                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                            Text("ReplayGain Pre-Amp", fontSize = LokalType.BodyLarge, fontWeight = FontWeight.Medium, color = palette.textPrimary)
                                            Text("${if (state.replayGainPreampDb >= 0f) "+" else ""}${"%.1f".format(state.replayGainPreampDb)} dB", fontFamily = DMMonoFontFamily, fontSize = LokalType.Small, color = palette.accent)
                                        }
                                        Slider(
                                            value = state.replayGainPreampDb,
                                            onValueChange = { controller.setPlaybackPref(replayGainPreampDb = it) },
                                            valueRange = -18f..18f,
                                            colors = SliderDefaults.colors(thumbColor = palette.accent, activeTrackColor = palette.accent, inactiveTrackColor = palette.border2)
                                        )
                                        SettingsToggleRow("Prevent Clipping", "Cap positive ReplayGain boost using peak tags", state.replayGainPreventClipping) { controller.setPlaybackPref(replayGainPreventClipping = it) }
                                    }

                                    HorizontalDivider(color = palette.border)
                                    SettingsToggleRow("Invert Track Swipe Actions", "Default: swipe left to Add to Queue, right to Play Next", state.invertTrackSwipe) { controller.setInvertTrackSwipe(it) }
                                    SettingsToggleRow("Auto-Fetch Synced Lyrics", "Opt-in lookup via BetterLyrics TTML / LyricsPlus / LRCLIB", state.lyricsAutoFetch) { controller.setLyricsAutoFetch(it) }
                                    SettingsToggleRow("Prioritize Syllable-Synced Lyrics", "Highlight word-by-word karaoke timing when available", state.prioritizeSyllableLyrics) { controller.setLyricsDisplayPrefs(prioritizeSyllable = it) }

                                    HorizontalDivider(color = palette.border)
                                    SettingsPillChoiceRow(
                                        title = "Playback Speed",
                                        subtitle = if (bpLocked) "Locked at 1.00× in Bit-Perfect mode" else "Current: ${"%.2fx".format(state.playbackSpeed)}",
                                        options = listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f).map { it to "${"%.2g".format(it)}×" },
                                        selected = if (bpLocked) 1.0f else listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f).minBy { abs(it - state.playbackSpeed) },
                                        onSelect = { if (!bpLocked) controller.setPlaybackSpeed(it) }
                                    )

                                    HorizontalDivider(color = palette.border)
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                                            Text("Smart Shuffle Cooldown Memory", fontSize = LokalType.BodyLarge, fontWeight = FontWeight.Medium, color = palette.textPrimary)
                                            Text(state.shuffleStatusMessage ?: "Adaptive exponential-race weighting + O(N) artist de-clumping", fontSize = LokalType.Small, color = palette.textSecondary)
                                        }
                                        OutlinedButton(onClick = { controller.resetShuffleCooldown() }, shape = RoundedCornerShape(50)) {
                                            Text("Reset", color = palette.accent, fontSize = LokalType.Small)
                                        }
                                    }
                                }
                            }
                        }

                        SettingsCategory.AUDIO -> {
                            item {
                                Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                                    // USB DAC & Verified Bit-Perfect Mode (1:1 Flutter parity, Android 14+ official API)
                                    Column(
                                        modifier = Modifier.fillMaxWidth().lokalSurface(cornerRadius = LokalRadius.Lg).padding(16.dp),
                                        verticalArrangement = Arrangement.spacedBy(12.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text("USB DAC & Bit-Perfect Output", style = MaterialTheme.typography.titleMedium, color = palette.textPrimary)
                                                Text(
                                                    state.bitPerfectStatusDetail,
                                                    fontFamily = DMMonoFontFamily,
                                                    fontSize = LokalType.Caption,
                                                    color = if (state.bitPerfectVerified) palette.losslessCyan else palette.textSecondary
                                                )
                                            }
                                            TextButton(onClick = { controller.refreshUsbDacDevices() }) {
                                                Text("Refresh", color = palette.accent, fontSize = LokalType.Small)
                                            }
                                        }

                                        if (state.usbDacDevices.isEmpty()) {
                                            Text(
                                                "No USB audio DAC detected. Connect a USB-C DAC to inspect bit-perfect sample rates and bit depths.",
                                                fontSize = LokalType.Small,
                                                color = palette.textSecondary
                                            )
                                        } else {
                                            state.usbDacDevices.forEach { dac ->
                                                Column(
                                                    modifier = Modifier.fillMaxWidth().lokalSurface2(cornerRadius = LokalRadius.Md).padding(12.dp),
                                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                                ) {
                                                    Text(dac.name, fontSize = LokalType.BodyLarge, fontWeight = FontWeight.SemiBold, color = palette.textPrimary)
                                                    val rates = if (dac.bitPerfectRatesHz.isNotEmpty()) {
                                                        dac.bitPerfectRatesHz.joinToString(" · ") { if (it % 1000 == 0) "${it / 1000}k" else "${"%.1f".format(it / 1000.0)}k" }
                                                    } else {
                                                        dac.allSampleRatesHz.take(6).joinToString(" · ") { if (it % 1000 == 0) "${it / 1000}k" else "${"%.1f".format(it / 1000.0)}k" }.ifBlank { "Standard PCM" }
                                                    }
                                                    val bpBadge = if (dac.supportsBitPerfectApi) "Bit-Perfect API 34+: $rates" else "OS Mixer only: $rates"
                                                    Text(bpBadge, fontFamily = DMMonoFontFamily, fontSize = LokalType.Caption, color = if (dac.supportsBitPerfectApi) palette.losslessCyan else palette.textSecondary)
                                                }
                                            }
                                        }

                                        SettingsToggleRow(
                                            title = "Bit-Perfect (USB DAC)",
                                            subtitle = "Uses Android 14+ MIXER_BEHAVIOR_BIT_PERFECT when lossless & DSP-free. Locks EQ, Crossfade, ReplayGain, Skip Silence & Speed.",
                                            checked = state.bitPerfectUsbEnabled,
                                            onCheckedChange = { controller.setBitPerfectUsbEnabled(it) }
                                        )
                                        SettingsToggleRow(
                                            title = "Auto Bit-Perfect on USB DAC Attach",
                                            subtitle = "Automatically request bit-perfect USB mixer when a DAC is plugged in (Android 14+)",
                                            checked = state.autoEngageUsbDac,
                                            onCheckedChange = { controller.setUsbBtPref(autoEngageUsbDac = it) }
                                        )
                                        SettingsToggleRow(
                                            title = "Moving Covers During Bit-Perfect",
                                            subtitle = "Keep animated covers paused during bit-perfect output when off to avoid glitches",
                                            checked = state.motionArtDuringBitPerfect,
                                            onCheckedChange = { controller.setUsbBtPref(motionArtDuringBitPerfect = it) }
                                        )
                                        SettingsToggleRow(
                                            title = "Pause on USB DAC Attach",
                                            subtitle = "Pause playback when a USB DAC is connected",
                                            checked = state.pauseOnUsbAttach,
                                            onCheckedChange = { controller.setUsbBtPref(pauseOnUsbAttach = it) }
                                        )
                                        SettingsToggleRow(
                                            title = "Pause on USB DAC Detach",
                                            subtitle = "Prevent blasting speakers when unplugging a DAC",
                                            checked = state.pauseOnUsbDetach,
                                            onCheckedChange = { controller.setUsbBtPref(pauseOnUsbDetach = it) }
                                        )
                                    }

                                    // Bluetooth & Connection Behavior
                                    Column(
                                        modifier = Modifier.fillMaxWidth().lokalSurface(cornerRadius = LokalRadius.Lg).padding(16.dp),
                                        verticalArrangement = Arrangement.spacedBy(12.dp)
                                    ) {
                                        Text("Bluetooth & Connection Behavior", style = MaterialTheme.typography.titleMedium, color = palette.textPrimary)
                                        SettingsToggleRow(
                                            title = "Pause on Bluetooth Disconnect",
                                            subtitle = "Stop playback automatically when headphones or speaker disconnect",
                                            checked = state.pauseOnBtDisconnect,
                                            onCheckedChange = { controller.setUsbBtPref(pauseOnBtDisconnect = it) }
                                        )
                                        SettingsToggleRow(
                                            title = "Resume on Bluetooth Reconnect",
                                            subtitle = "Resume the active track when your Bluetooth device reconnects",
                                            checked = state.resumeOnBtReconnect,
                                            onCheckedChange = { controller.setUsbBtPref(resumeOnBtReconnect = it) }
                                        )
                                    }

                                    SettingsPillChoiceRow(
                                        title = "Streaming Quality Ceiling",
                                        subtitle = "Cap bandwidth for remote streams",
                                        options = listOf("Hi-Res", "Lossless", "High", "Eco").map { it to it },
                                        selected = state.qualityCeiling,
                                        onSelect = { controller.setPlaybackPref(qualityCeiling = it) }
                                    )
                                    SettingsToggleRow(
                                        title = "Eco Data Mode on Cellular",
                                        subtitle = "Step down remote streams when away from Wi-Fi",
                                        checked = state.ecoDataMode,
                                        onCheckedChange = { controller.setPlaybackPref(ecoDataMode = it) }
                                    )
                                    HorizontalDivider(color = palette.border)

                                    // Real Dolby Atmos Streaming (Tidal & Amazon Music — E-AC-3 JOC / AC-4)
                                    val caps = state.atmosCapabilities
                                    Column(
                                        modifier = Modifier.fillMaxWidth().lokalSurface(cornerRadius = LokalRadius.Lg).padding(16.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Text("Dolby Atmos Streaming (Tidal & Amazon Music)", style = MaterialTheme.typography.titleMedium, color = palette.textPrimary)
                                        Text(
                                            "Streams native E-AC-3 JOC / AC-4 Dolby Atmos tracks from compatible Tidal and Amazon Music add-ons without transcoding or fake DSP virtualization.",
                                            fontSize = LokalType.Small,
                                            color = palette.textSecondary
                                        )
                                        Text(
                                            buildString {
                                                append("Device E-AC-3 JOC: ")
                                                append(if (caps.jocDecoder || caps.passthrough) "Supported" else "Unavailable")
                                                if (caps.passthrough) append(" (direct passthrough)")
                                                append(" · AC-4: ")
                                                append(if (caps.ac4Decoder || caps.ac4Passthrough) "Supported" else "Unavailable")
                                            },
                                            fontFamily = DMMonoFontFamily,
                                            fontSize = LokalType.Caption,
                                            color = if (caps.available) palette.accent else palette.textSecondary
                                        )
                                        SettingsToggleRow(
                                            title = "Prefer Dolby Atmos streams when available",
                                            subtitle = "Requests Atmos versions from Tidal/Amazon add-ons when this device decodes them",
                                            checked = state.preferDolbyAtmos,
                                            onCheckedChange = { controller.setPreferDolbyAtmos(it) }
                                        )
                                    }

                                    Column(
                                        modifier = Modifier.fillMaxWidth().lokalSurface2(cornerRadius = LokalRadius.Lg).padding(16.dp),
                                        verticalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Text("Honest Signal Path Policy", fontSize = LokalType.BodyLarge, fontWeight = FontWeight.SemiBold, color = palette.warning)
                                        Text(
                                            "Lokal Native Android reports Bit-Perfect strictly when Android 14+ confirms MIXER_BEHAVIOR_BIT_PERFECT on a connected USB DAC with lossless PCM and zero DSP. OS-mixed, EQ, ReplayGain, Crossfade, Skip Silence, Bluetooth, and speed-adjusted audio are always honestly labeled Non-Bit-Perfect.",
                                            fontSize = LokalType.Small,
                                            color = palette.textSecondary
                                        )
                                    }
                                }
                            }
                        }

                        SettingsCategory.LIBRARY -> {
                            item {
                                val lossless = state.tracks.count { it.qualityTier.contains("Lossless", ignoreCase = true) }
                                Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                                    Row(horizontalArrangement = Arrangement.spacedBy(28.dp)) {
                                        Column {
                                            Text("${state.tracks.size}", style = MaterialTheme.typography.headlineMedium, color = palette.textPrimary)
                                            Text("Indexed Tracks", fontSize = LokalType.Small, color = palette.textSecondary)
                                        }
                                        Column {
                                            Text("$lossless", style = MaterialTheme.typography.headlineMedium, color = palette.accent)
                                            Text("Verified Lossless", fontSize = LokalType.Small, color = palette.textSecondary)
                                        }
                                    }

                                    // Music Library Folders (Issue #691: avoid voice notes / ringtones + folder cover art detection)
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .lokalSurface2(cornerRadius = LokalRadius.Lg)
                                            .padding(16.dp),
                                        verticalArrangement = Arrangement.spacedBy(12.dp)
                                    ) {
                                        Text(
                                            "Music Library Folders",
                                            fontSize = LokalType.BodyLarge,
                                            fontWeight = FontWeight.SemiBold,
                                            color = palette.textPrimary
                                        )
                                        Text(
                                            if (state.customMusicFolders.isEmpty()) {
                                                "Scanning all device audio folders. Pick specific folders to exclude voice recordings, WhatsApp audio, or game files. Non-embedded folder covers (.jpg, .png, .webp) are detected automatically."
                                            } else {
                                                "Only scanning the folders listed below. Non-embedded folder covers (.jpg, .png, .webp) are detected automatically."
                                            },
                                            fontSize = LokalType.Small,
                                            color = palette.textSecondary
                                        )
                                        state.customMusicFolders.forEach { folder ->
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .lokalSurface(cornerRadius = LokalRadius.Md)
                                                    .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.SpaceBetween
                                            ) {
                                                Row(
                                                    modifier = Modifier.weight(1f),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                                ) {
                                                    Icon(Icons.Default.Folder, contentDescription = null, tint = palette.accent, modifier = Modifier.size(18.dp))
                                                    Text(
                                                        folder,
                                                        fontSize = LokalType.Small,
                                                        fontWeight = FontWeight.Medium,
                                                        color = palette.textPrimary,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                }
                                                IconButton(
                                                    onClick = { controller.removeCustomMusicFolder(folder) },
                                                    modifier = Modifier.size(48.dp)
                                                ) {
                                                    Icon(Icons.Default.Close, contentDescription = "Remove $folder", tint = palette.textSecondary, modifier = Modifier.size(18.dp))
                                                }
                                            }
                                        }
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            OutlinedButton(
                                                onClick = { folderPickerLauncher.launch(null) },
                                                shape = RoundedCornerShape(50)
                                            ) {
                                                Icon(Icons.Default.CreateNewFolder, contentDescription = null, tint = palette.accent, modifier = Modifier.size(16.dp))
                                                Spacer(Modifier.width(6.dp))
                                                Text("Add Folder", color = palette.accent, fontSize = LokalType.Small)
                                            }
                                            if (state.customMusicFolders.isNotEmpty()) {
                                                TextButton(onClick = { controller.clearCustomMusicFolders() }) {
                                                    Text("All Folders", color = palette.textSecondary, fontSize = LokalType.Small)
                                                }
                                            }
                                        }
                                    }

                                    // Ignore Short Audio (<30s default, configurable Off / 30s / 60s)
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .lokalSurface2(cornerRadius = LokalRadius.Lg)
                                            .padding(14.dp),
                                        verticalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    "Ignore short audio",
                                                    fontSize = LokalType.BodyLarge,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = palette.textPrimary
                                                )
                                                Text(
                                                    "Hide and skip clips shorter than the chosen length (ringtones, voice notes, sound effects). Enabled at 30s by default.",
                                                    fontSize = LokalType.Small,
                                                    color = palette.textSecondary
                                                )
                                            }
                                        }
                                        val durationOptions = listOf(0 to "Off", 30 to "< 30s", 60 to "< 60s")
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            durationOptions.forEach { (sec, label) ->
                                                val selected = state.minTrackDurationSec == sec
                                                Box(
                                                    modifier = Modifier
                                                        .weight(1f)
                                                        .clip(RoundedCornerShape(50))
                                                        .background(if (selected) palette.accent else Color.White.copy(alpha = 0.08f))
                                                        .border(
                                                            1.dp,
                                                            if (selected) palette.accent else Color.White.copy(alpha = 0.14f),
                                                            RoundedCornerShape(50)
                                                        )
                                                        .clickable { controller.setMinTrackDurationSec(sec) }
                                                        .padding(vertical = 9.dp),
                                                    contentAlignment = Alignment.Center
                                                ) {
                                                    Text(
                                                        label,
                                                        fontSize = LokalType.Small,
                                                        fontWeight = FontWeight.SemiBold,
                                                        color = if (selected) palette.onAccent else palette.textPrimary
                                                    )
                                                }
                                            }
                                        }
                                    }

                                    Button(
                                        onClick = onScanLibrary,
                                        colors = ButtonDefaults.buttonColors(containerColor = palette.accent, contentColor = palette.onAccent),
                                        shape = RoundedCornerShape(50)
                                    ) {
                                        Icon(Icons.Default.Refresh, null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text(if (state.isScanning) "Scanning…" else "Rescan Full Device Library (No Limit)", fontWeight = FontWeight.SemiBold)
                                    }
                                    state.scanStatus?.let {
                                        Text(it, fontFamily = DMMonoFontFamily, fontSize = LokalType.Small, color = palette.secondaryAccent)
                                    }

                                    // 3 Dedicated Library Media Pre-Scanners (Lyrics · Canvases & Moving Covers · Music Videos)
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .lokalSurface2(cornerRadius = LokalRadius.Lg)
                                            .padding(14.dp),
                                        verticalArrangement = Arrangement.spacedBy(12.dp)
                                    ) {
                                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                            Text(
                                                "Library Media Pre-Scan",
                                                fontSize = LokalType.BodyLarge,
                                                fontWeight = FontWeight.SemiBold,
                                                color = palette.textPrimary
                                            )
                                            Text(
                                                "Pre-fetch and cache metadata across your library so lyrics, Canvases, moving covers, and music videos load instantaneously.",
                                                fontSize = LokalType.Small,
                                                color = palette.textSecondary
                                            )
                                        }

                                        @Composable
                                        fun BatchScanRow(
                                            icon: ImageVector,
                                            title: String,
                                            subtitle: String,
                                            scan: com.lokal.music.nativeapp.audio.MediaBatchScanState,
                                            onToggle: () -> Unit
                                        ) {
                                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                                Row(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                                ) {
                                                    Icon(icon, null, tint = palette.accent, modifier = Modifier.size(18.dp))
                                                    Column(modifier = Modifier.weight(1f)) {
                                                        Text(title, fontSize = LokalType.Body, fontWeight = FontWeight.SemiBold, color = palette.textPrimary)
                                                        Text(
                                                            scan.status ?: subtitle,
                                                            fontSize = LokalType.Caption,
                                                            color = if (scan.running) palette.accent else palette.textSecondary
                                                        )
                                                    }
                                                    Box(
                                                        modifier = Modifier
                                                            .clip(RoundedCornerShape(50))
                                                            .background(if (scan.running) palette.danger.copy(alpha = 0.20f) else palette.accent)
                                                            .border(
                                                                1.dp,
                                                                if (scan.running) palette.danger.copy(alpha = 0.55f) else palette.accent,
                                                                RoundedCornerShape(50)
                                                            )
                                                            .clickable(onClick = onToggle)
                                                            .padding(horizontal = 14.dp, vertical = 6.dp)
                                                    ) {
                                                        Text(
                                                            if (scan.running) "Stop" else "Scan",
                                                            fontSize = LokalType.Small,
                                                            fontWeight = FontWeight.SemiBold,
                                                            color = if (scan.running) palette.danger else palette.onAccent
                                                        )
                                                    }
                                                }
                                                if (scan.running && scan.total > 0) {
                                                    LinearProgressIndicator(
                                                        progress = { (scan.done.toFloat() / scan.total.toFloat()).coerceIn(0f, 1f) },
                                                        color = palette.accent,
                                                        trackColor = Color.White.copy(alpha = 0.10f),
                                                        modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(50))
                                                    )
                                                }
                                            }
                                        }

                                        HorizontalDivider(color = palette.border)
                                        BatchScanRow(
                                            icon = Icons.Default.Lyrics,
                                            title = "Scan Lyrics",
                                            subtitle = "Cache synced & plain lyrics for all library songs",
                                            scan = state.lyricsBatchScan,
                                            onToggle = { controller.startOrCancelLyricsBatchScan() }
                                        )
                                        HorizontalDivider(color = palette.border)
                                        BatchScanRow(
                                            icon = Icons.Default.AutoAwesome,
                                            title = "Scan Canvases & Moving Covers",
                                            subtitle = "Pre-fetch Spotify Canvases & moving covers to offline cache",
                                            scan = state.motionBatchScan,
                                            onToggle = { controller.startOrCancelMotionBatchScan() }
                                        )
                                        HorizontalDivider(color = palette.border)
                                        BatchScanRow(
                                            icon = Icons.Default.OndemandVideo,
                                            title = "Scan Music Videos",
                                            subtitle = "Match official YouTube music videos for all library songs",
                                            scan = state.videoBatchScan,
                                            onToggle = { controller.startOrCancelVideoBatchScan() }
                                        )
                                    }
                                }
                            }
                        }

                        SettingsCategory.SOURCES -> {
                            item { SourcesSection(state = state, controller = controller) }
                        }

                        SettingsCategory.ACCOUNTS -> {
                            item {
                                val context = LocalContext.current
                                val acc = state.accountsStatus
                                var showYtmDialog by remember { mutableStateOf(false) }

                                var lbTokenDraft by remember { mutableStateOf("") }
                                var lbBusy by remember { mutableStateOf(false) }

                                var lfKeyDraft by remember { mutableStateOf("") }
                                var lfSecretDraft by remember { mutableStateOf("") }
                                var lfBusy by remember { mutableStateOf(false) }
                                var lfPendingAuth by remember { mutableStateOf(false) }

                                var spCookieDraft by remember { mutableStateOf("") }
                                var spUserDraft by remember { mutableStateOf("") }
                                var spBusy by remember { mutableStateOf(false) }

                                Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                                    // YouTube Music (Real In-App WebView Sign-In)
                                    Column(
                                        modifier = Modifier.fillMaxWidth().lokalSurface(cornerRadius = LokalRadius.Lg).padding(14.dp),
                                        verticalArrangement = Arrangement.spacedBy(12.dp)
                                    ) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Column(Modifier.weight(1f)) {
                                                Text("YouTube Music", style = MaterialTheme.typography.titleMedium, color = palette.textPrimary)
                                                Text(
                                                    if (acc.ytmConnected) "Signed in${acc.ytmUsername.takeIf { it.isNotBlank() }?.let { " ($it)" } ?: ""}"
                                                    else "Not signed in · Tap below to authenticate via Google",
                                                    fontSize = LokalType.Small,
                                                    color = if (acc.ytmConnected) palette.accent else palette.textSecondary
                                                )
                                            }
                                            if (acc.ytmConnected) {
                                                OutlinedButton(onClick = {
                                                    CookieManager.getInstance().removeAllCookies(null)
                                                    controller.disconnectYtm {
                                                        Toast.makeText(context, "Signed out of YouTube Music", Toast.LENGTH_SHORT).show()
                                                    }
                                                }) { Text("Sign out", fontSize = LokalType.Small) }
                                            }
                                        }
                                        if (!acc.ytmConnected) {
                                            Button(
                                                onClick = { showYtmDialog = true },
                                                colors = ButtonDefaults.buttonColors(containerColor = palette.accent, contentColor = palette.onAccent),
                                                shape = RoundedCornerShape(50)
                                            ) {
                                                Icon(Icons.Default.Login, null, modifier = Modifier.size(16.dp))
                                                Spacer(Modifier.width(6.dp))
                                                Text("Sign in with YouTube Music", fontWeight = FontWeight.SemiBold, fontSize = LokalType.Small)
                                            }
                                        }
                                        SettingsToggleRow(
                                            title = "Match Official Music Videos",
                                            subtitle = "Enable contextual Video pill in Full Player for matched tracks",
                                            checked = state.youtubeMusicMatchVideos,
                                            onCheckedChange = { controller.updateAccountSettings(youtubeMusicMatchVideos = it) }
                                        )
                                    }

                                    // ListenBrainz (Real Token Validation + Scrobbling)
                                    Column(
                                        modifier = Modifier.fillMaxWidth().lokalSurface(cornerRadius = LokalRadius.Lg).padding(14.dp),
                                        verticalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Column(Modifier.weight(1f)) {
                                                Text("ListenBrainz", style = MaterialTheme.typography.titleMedium, color = palette.textPrimary)
                                                Text(
                                                    if (acc.listenbrainzConnected) "Connected as ${acc.listenbrainzUsername.ifBlank { "verified user" }} · Scrobbling active"
                                                    else "Not linked · Paste your ListenBrainz user token",
                                                    fontSize = LokalType.Small,
                                                    color = if (acc.listenbrainzConnected) palette.accent else palette.textSecondary
                                                )
                                            }
                                            if (acc.listenbrainzConnected) {
                                                OutlinedButton(onClick = {
                                                    controller.disconnectListenBrainz {
                                                        Toast.makeText(context, "Disconnected ListenBrainz", Toast.LENGTH_SHORT).show()
                                                    }
                                                }) { Text("Disconnect", fontSize = LokalType.Small) }
                                            }
                                        }
                                        if (!acc.listenbrainzConnected) {
                                            OutlinedTextField(
                                                value = lbTokenDraft,
                                                onValueChange = { lbTokenDraft = it },
                                                singleLine = true,
                                                visualTransformation = PasswordVisualTransformation(),
                                                label = { Text("ListenBrainz user token") },
                                                modifier = Modifier.fillMaxWidth()
                                            )
                                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                Button(
                                                    enabled = !lbBusy && lbTokenDraft.isNotBlank(),
                                                    onClick = {
                                                        lbBusy = true
                                                        controller.connectListenBrainz(lbTokenDraft.trim()) { res ->
                                                            lbBusy = false
                                                            res.onSuccess { user ->
                                                                lbTokenDraft = ""
                                                                Toast.makeText(context, "Connected ListenBrainz ($user)", Toast.LENGTH_SHORT).show()
                                                            }.onFailure { err ->
                                                                Toast.makeText(context, err.message ?: "Validation failed", Toast.LENGTH_LONG).show()
                                                            }
                                                        }
                                                    },
                                                    colors = ButtonDefaults.buttonColors(containerColor = palette.accent, contentColor = palette.onAccent)
                                                ) { Text(if (lbBusy) "Validating…" else "Validate & Connect", fontSize = LokalType.Small) }
                                                OutlinedButton(onClick = {
                                                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://listenbrainz.org/settings/")))
                                                }) { Text("Get Token", fontSize = LokalType.Small) }
                                            }
                                        }
                                    }

                                    // Last.fm (Real API Keys + Browser OAuth + Session Exchange)
                                    Column(
                                        modifier = Modifier.fillMaxWidth().lokalSurface(cornerRadius = LokalRadius.Lg).padding(14.dp),
                                        verticalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Column(Modifier.weight(1f)) {
                                                Text("Last.fm Scrobbling", style = MaterialTheme.typography.titleMedium, color = palette.textPrimary)
                                                Text(
                                                    when {
                                                        acc.lastfmConnected -> "Connected as ${acc.lastfmUsername.ifBlank { "verified user" }} · Scrobbling active"
                                                        acc.lastfmHasApiKeys -> "API keys saved · Authorize in browser to finish"
                                                        else -> "Enter your Last.fm API key & shared secret"
                                                    },
                                                    fontSize = LokalType.Small,
                                                    color = if (acc.lastfmConnected) palette.accent else palette.textSecondary
                                                )
                                            }
                                            if (acc.lastfmConnected) {
                                                OutlinedButton(onClick = {
                                                    controller.disconnectLastFm {
                                                        lfPendingAuth = false
                                                        Toast.makeText(context, "Disconnected Last.fm", Toast.LENGTH_SHORT).show()
                                                    }
                                                }) { Text("Disconnect", fontSize = LokalType.Small) }
                                            }
                                        }
                                        if (!acc.lastfmConnected) {
                                            OutlinedTextField(
                                                value = lfKeyDraft,
                                                onValueChange = { lfKeyDraft = it },
                                                singleLine = true,
                                                label = { Text(if (acc.lastfmHasApiKeys) "Replace API key" else "Last.fm API key") },
                                                modifier = Modifier.fillMaxWidth()
                                            )
                                            OutlinedTextField(
                                                value = lfSecretDraft,
                                                onValueChange = { lfSecretDraft = it },
                                                singleLine = true,
                                                visualTransformation = PasswordVisualTransformation(),
                                                label = { Text(if (acc.lastfmHasApiKeys) "Replace shared secret" else "Last.fm shared secret") },
                                                modifier = Modifier.fillMaxWidth()
                                            )
                                            Row(
                                                modifier = Modifier.horizontalScroll(rememberScrollState()),
                                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                                            ) {
                                                OutlinedButton(
                                                    enabled = !lfBusy && lfKeyDraft.isNotBlank() && lfSecretDraft.isNotBlank(),
                                                    onClick = {
                                                        lfBusy = true
                                                        controller.saveLastFmKeys(lfKeyDraft.trim(), lfSecretDraft.trim()) { res ->
                                                            lfBusy = false
                                                            res.onSuccess {
                                                                lfKeyDraft = ""; lfSecretDraft = ""
                                                                Toast.makeText(context, "Saved Last.fm API keys", Toast.LENGTH_SHORT).show()
                                                            }.onFailure { err ->
                                                                Toast.makeText(context, err.message ?: "Save failed", Toast.LENGTH_LONG).show()
                                                            }
                                                        }
                                                    }
                                                ) { Text("Save Keys", fontSize = LokalType.Small) }

                                                Button(
                                                    enabled = !lfBusy && acc.lastfmHasApiKeys,
                                                    onClick = {
                                                        lfBusy = true
                                                        controller.requestLastFmAuth { res ->
                                                            lfBusy = false
                                                            res.onSuccess { (_, authUrl) ->
                                                                lfPendingAuth = true
                                                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(authUrl)))
                                                            }.onFailure { err ->
                                                                Toast.makeText(context, err.message ?: "Auth request failed", Toast.LENGTH_LONG).show()
                                                            }
                                                        }
                                                    },
                                                    colors = ButtonDefaults.buttonColors(containerColor = palette.accent, contentColor = palette.onAccent)
                                                ) { Text("Authorize in Browser", fontSize = LokalType.Small) }

                                                if (lfPendingAuth || acc.lastfmHasApiKeys) {
                                                    OutlinedButton(
                                                        enabled = !lfBusy,
                                                        onClick = {
                                                            lfBusy = true
                                                            controller.completeLastFmAuth { res ->
                                                                lfBusy = false
                                                                res.onSuccess { user ->
                                                                    lfPendingAuth = false
                                                                    Toast.makeText(context, "Connected Last.fm ($user)", Toast.LENGTH_SHORT).show()
                                                                }.onFailure { err ->
                                                                    Toast.makeText(context, err.message ?: "Complete authorization after approving in browser", Toast.LENGTH_LONG).show()
                                                                }
                                                            }
                                                        }
                                                    ) { Text("Complete Authorization", fontSize = LokalType.Small) }
                                                }
                                            }
                                        }
                                    }

                                    // Spotify (Real Cookie Session + Playlist/Likes Sync Flags)
                                    Column(
                                        modifier = Modifier.fillMaxWidth().lokalSurface(cornerRadius = LokalRadius.Lg).padding(14.dp),
                                        verticalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Column(Modifier.weight(1f)) {
                                                Text("Spotify", style = MaterialTheme.typography.titleMedium, color = palette.textPrimary)
                                                Text(
                                                    if (acc.spotifyConnected) "Session saved${acc.spotifyUsername.takeIf { it.isNotBlank() }?.let { " ($it)" } ?: ""}"
                                                    else "Not linked · Paste your sp_dc cookie",
                                                    fontSize = LokalType.Small,
                                                    color = if (acc.spotifyConnected) palette.accent else palette.textSecondary
                                                )
                                            }
                                            if (acc.spotifyConnected) {
                                                OutlinedButton(onClick = {
                                                    controller.disconnectSpotify {
                                                        Toast.makeText(context, "Disconnected Spotify", Toast.LENGTH_SHORT).show()
                                                    }
                                                }) { Text("Disconnect", fontSize = LokalType.Small) }
                                            }
                                        }
                                        if (!acc.spotifyConnected) {
                                            OutlinedTextField(
                                                value = spCookieDraft,
                                                onValueChange = { spCookieDraft = it },
                                                singleLine = true,
                                                visualTransformation = PasswordVisualTransformation(),
                                                label = { Text("Spotify sp_dc cookie") },
                                                modifier = Modifier.fillMaxWidth()
                                            )
                                            OutlinedTextField(
                                                value = spUserDraft,
                                                onValueChange = { spUserDraft = it },
                                                singleLine = true,
                                                label = { Text("Display name (optional)") },
                                                modifier = Modifier.fillMaxWidth()
                                            )
                                            Button(
                                                enabled = !spBusy && spCookieDraft.isNotBlank(),
                                                onClick = {
                                                    spBusy = true
                                                    controller.saveSpotifySession(
                                                        cookie = spCookieDraft.trim(),
                                                        username = spUserDraft.trim().ifBlank { null },
                                                        autoUpdatePlaylists = acc.spotifyAutoUpdatePlaylists,
                                                        syncLikes = acc.spotifySyncLikes
                                                    ) { res ->
                                                        spBusy = false
                                                        res.onSuccess {
                                                            spCookieDraft = ""; spUserDraft = ""
                                                            Toast.makeText(context, "Spotify session saved", Toast.LENGTH_SHORT).show()
                                                        }.onFailure { err ->
                                                            Toast.makeText(context, err.message ?: "Failed to save session", Toast.LENGTH_LONG).show()
                                                        }
                                                    }
                                                },
                                                colors = ButtonDefaults.buttonColors(containerColor = palette.accent, contentColor = palette.onAccent)
                                            ) { Text(if (spBusy) "Saving…" else "Save Session", fontSize = LokalType.Small) }
                                        }
                                        SettingsToggleRow(
                                            title = "Auto-update imported playlists",
                                            subtitle = "Keep synced Spotify playlists fresh when connected",
                                            checked = acc.spotifyAutoUpdatePlaylists,
                                            onCheckedChange = { controller.updateSpotifyFlags(autoUpdatePlaylists = it, syncLikes = null) }
                                        )
                                        SettingsToggleRow(
                                            title = "Sync liked tracks",
                                            subtitle = "Mirror Spotify Liked Songs into your library",
                                            checked = acc.spotifySyncLikes,
                                            onCheckedChange = { controller.updateSpotifyFlags(autoUpdatePlaylists = null, syncLikes = it) }
                                        )
                                    }

                                    // Transfer Accounts & Keys (Flutter ↔ Native)
                                    AccountsTransferCard(controller = controller)

                                    HorizontalDivider(color = palette.border)
                                    SettingsToggleRow(
                                        title = "Lokal Link LAN Auto-Discovery",
                                        subtitle = "Listen for Lokal Desktop UDP beacons on port 47832 at startup",
                                        checked = state.linkAutoDiscovery,
                                        onCheckedChange = { controller.setLinkAutoDiscovery(it) }
                                    )
                                }

                                if (showYtmDialog) {
                                    YouTubeMusicSignInDialog(
                                        onCaptured = { captured ->
                                            showYtmDialog = false
                                            controller.saveYtmSession(
                                                cookiesJson = captured.cookiesJson,
                                                visitorData = captured.visitorData,
                                                clientVersion = captured.clientVersion,
                                                username = captured.username
                                            ) { res ->
                                                res.onSuccess {
                                                    Toast.makeText(context, "Signed in to YouTube Music", Toast.LENGTH_SHORT).show()
                                                }.onFailure { err ->
                                                    Toast.makeText(context, err.message ?: "Failed to save YTM session", Toast.LENGTH_LONG).show()
                                                }
                                            }
                                        },
                                        onDismiss = { showYtmDialog = false }
                                    )
                                }
                            }
                        }

                        SettingsCategory.ADDONS -> {
                            item { MorneyeSection(controller) }
                        }

                        SettingsCategory.ABOUT -> {
                            item {
                                val aboutContext = LocalContext.current
                                val aboutScope = rememberCoroutineScope()
                                var hasCrash by remember { mutableStateOf(LokalDiagnostics.hasCrashReport(aboutContext)) }
                                var exportingLogs by remember { mutableStateOf(false) }
                                var updateState by remember { mutableStateOf<UpdateFlowState>(UpdateFlowState.Idle) }

                                fun buildStateSummary(): String {
                                    val t = state.currentTrack
                                    return buildString {
                                        appendLine("Playing: ${state.isPlaying} | Queue: ${state.queue.size} | Index: ${state.currentIndex}")
                                        appendLine("Output: ${state.activeOutputDeviceName} (${state.activeOutputRouteType})")
                                        if (t != null) {
                                            appendLine("Track: ${t.title} — ${t.artist} | codec=${t.codec} quality=${t.qualityTier} remote=${t.isRemoteStream}")
                                            appendLine("Artwork: ${LokalDiagnostics.redactUri(t.artworkUri)}")
                                        } else {
                                            appendLine("Track: <none>")
                                        }
                                        if (!state.playbackError.isNullOrBlank()) {
                                            appendLine("Last playbackError: ${state.playbackError}")
                                        }
                                    }
                                }

                                fun shareLogsViaSheet() {
                                    if (exportingLogs) return
                                    exportingLogs = true
                                    val summary = buildStateSummary()
                                    aboutScope.launch {
                                        val result = withContext(Dispatchers.IO) {
                                            runCatching {
                                                val report = LokalDiagnostics.buildExportReport(aboutContext, summary)
                                                val dir = java.io.File(aboutContext.cacheDir, "share_cards").apply { mkdirs() }
                                                val file = java.io.File(dir, "lokal-native-logs-${LokalDiagnostics.fileTimestamp()}.txt")
                                                file.writeText(report, Charsets.UTF_8)
                                                androidx.core.content.FileProvider.getUriForFile(
                                                    aboutContext,
                                                    "${aboutContext.packageName}.update_provider",
                                                    file
                                                )
                                            }
                                        }
                                        exportingLogs = false
                                        result.onSuccess { uri ->
                                            val intent = Intent(Intent.ACTION_SEND).apply {
                                                type = "text/plain"
                                                putExtra(Intent.EXTRA_STREAM, uri)
                                                putExtra(Intent.EXTRA_SUBJECT, "Lokal Native Logs")
                                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                            }
                                            aboutContext.startActivity(Intent.createChooser(intent, "Share Lokal Logs"))
                                        }.onFailure { err ->
                                            LokalDiagnostics.error("Diagnostics", "Export logs failed", err)
                                            Toast.makeText(aboutContext, "Export failed: ${err.message ?: "unknown error"}", Toast.LENGTH_LONG).show()
                                        }
                                    }
                                }

                                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                                        Image(
                                            painter = painterResource(id = R.drawable.lokal_icon),
                                            contentDescription = "Lokal",
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.size(50.dp).clip(RoundedCornerShape(LokalRadius.Md))
                                        )
                                        Column {
                                            Text("Lokal Native ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.titleLarge, color = palette.textPrimary)
                                            Text(
                                                "Build ${BuildConfig.VERSION_CODE} · Rust Core ${if (LokalCoreBridge.isNativeLoaded) LokalCoreBridge.nativeVersion() else "ready"} · Jetpack Compose + Media3",
                                                fontSize = LokalType.Small,
                                                color = palette.textSecondary
                                            )
                                        }
                                    }
                                    Text(
                                        "1:1 Lokal Studio Acoustic Design System: Cal Sans + DM Mono typography, 6 themes, Apple Cover Flow, Tablet Split-Stage, High-Chroma Atmospheric Blur, Rotating CD, Space Mode lyrics, unbounded Rust SQLite library, and honest signal path transparency.",
                                        fontSize = LokalType.Body,
                                        color = palette.textSecondary
                                    )

                                    // App Updates Card (full in-app download + SHA-256 verify + FileProvider install)
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .lokalSurface(cornerRadius = 16.dp)
                                            .padding(14.dp),
                                        verticalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Icon(Icons.Default.SystemUpdate, null, tint = palette.accent, modifier = Modifier.size(18.dp))
                                            Text("App Updates", fontWeight = FontWeight.SemiBold, color = palette.textPrimary)
                                        }
                                        when (val st = updateState) {
                                            is UpdateFlowState.Idle -> {
                                                Text(
                                                    "Current: Native ${BuildConfig.VERSION_NAME} (build ${BuildConfig.VERSION_CODE})",
                                                    fontSize = LokalType.Small,
                                                    color = palette.textSecondary
                                                )
                                            }
                                            is UpdateFlowState.Checking -> {
                                                Text("Checking GitHub releases…", fontSize = LokalType.Small, color = palette.textSecondary)
                                                LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = palette.accent)
                                            }
                                            is UpdateFlowState.UpToDate -> {
                                                Text(st.message, fontSize = LokalType.Small, color = palette.textSecondary)
                                            }
                                            is UpdateFlowState.Available -> {
                                                Text(
                                                    "Native ${st.release.version} (build ${st.release.versionCode}) is available",
                                                    fontSize = LokalType.Small,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = palette.accent
                                                )
                                                if (st.release.notes.isNotBlank()) {
                                                    Text(
                                                        st.release.notes.take(280),
                                                        fontSize = LokalType.Caption,
                                                        color = palette.textSecondary,
                                                        maxLines = 4,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                }
                                            }
                                            is UpdateFlowState.Downloading -> {
                                                val pct = if (st.progress >= 0f) "${(st.progress * 100).toInt()}%" else ""
                                                val mb = if (st.totalMb > 0f) "%.1f / %.1f MB".format(st.downloadedMb, st.totalMb) else "%.1f MB".format(st.downloadedMb)
                                                Text(
                                                    "Downloading Native ${st.release.version}… $pct ($mb)",
                                                    fontSize = LokalType.Small,
                                                    color = palette.accent
                                                )
                                                if (st.progress >= 0f) {
                                                    LinearProgressIndicator(
                                                        progress = { st.progress },
                                                        modifier = Modifier.fillMaxWidth(),
                                                        color = palette.accent
                                                    )
                                                } else {
                                                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = palette.accent)
                                                }
                                            }
                                            is UpdateFlowState.Verifying -> {
                                                Text("Verifying SHA-256 signature…", fontSize = LokalType.Small, color = palette.accent)
                                                LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = palette.accent)
                                            }
                                            is UpdateFlowState.NeedsPermission -> {
                                                Text(
                                                    "Allow Lokal to install app updates in Android settings, then tap Install.",
                                                    fontSize = LokalType.Small,
                                                    color = palette.accent
                                                )
                                            }
                                            is UpdateFlowState.ReadyToInstall -> {
                                                Text(
                                                    "Native ${st.release.version} verified and ready to install.",
                                                    fontSize = LokalType.Small,
                                                    color = palette.accent,
                                                    fontWeight = FontWeight.SemiBold
                                                )
                                            }
                                            is UpdateFlowState.Error -> {
                                                Text(st.message, fontSize = LokalType.Small, color = MaterialTheme.colorScheme.error)
                                            }
                                        }

                                        fun startDownloadAndInstall(release: com.lokal.music.nativeapp.core.LokalUpdateRelease) {
                                            updateState = UpdateFlowState.Downloading(release, 0f, 0f, 0f)
                                            aboutScope.launch {
                                                val dl = AppUpdater.downloadAndVerify(aboutContext, release) { frac, dlMb, totMb ->
                                                    aboutScope.launch(kotlinx.coroutines.Dispatchers.Main) {
                                                        updateState = UpdateFlowState.Downloading(release, frac, dlMb, totMb)
                                                    }
                                                }
                                                dl.onSuccess { file ->
                                                    if (AppUpdater.launchInstaller(aboutContext, file)) {
                                                        updateState = UpdateFlowState.ReadyToInstall(release, file)
                                                    } else {
                                                        updateState = UpdateFlowState.NeedsPermission(release, file)
                                                    }
                                                }.onFailure { err ->
                                                    updateState = UpdateFlowState.Error(err.message ?: "Download failed")
                                                }
                                            }
                                        }

                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            val busy = updateState is UpdateFlowState.Checking ||
                                                updateState is UpdateFlowState.Downloading ||
                                                updateState is UpdateFlowState.Verifying
                                            Button(
                                                onClick = {
                                                    updateState = UpdateFlowState.Checking
                                                    aboutScope.launch {
                                                        AppUpdater.checkForUpdate().onSuccess { rel ->
                                                            updateState = if (rel != null) {
                                                                UpdateFlowState.Available(rel)
                                                            } else {
                                                                UpdateFlowState.UpToDate("Up to date (Native ${BuildConfig.VERSION_NAME} · build ${BuildConfig.VERSION_CODE})")
                                                            }
                                                        }.onFailure { err ->
                                                            updateState = UpdateFlowState.Error("Update check failed: ${err.message ?: "offline"}")
                                                        }
                                                    }
                                                },
                                                enabled = !busy,
                                                modifier = Modifier.weight(1f),
                                                colors = ButtonDefaults.buttonColors(containerColor = palette.accent, contentColor = palette.onAccent)
                                            ) {
                                                Text(if (updateState is UpdateFlowState.Checking) "Checking…" else "Check for Updates", maxLines = 1)
                                            }

                                            when (val st = updateState) {
                                                is UpdateFlowState.Available -> {
                                                    OutlinedButton(
                                                        onClick = { startDownloadAndInstall(st.release) },
                                                        modifier = Modifier.weight(1f)
                                                    ) {
                                                        Text("Update to ${st.release.version}", maxLines = 1)
                                                    }
                                                }
                                                is UpdateFlowState.NeedsPermission -> {
                                                    OutlinedButton(
                                                        onClick = {
                                                            if (AppUpdater.canInstallPackages(aboutContext)) {
                                                                AppUpdater.launchInstaller(aboutContext, st.apkFile)
                                                                updateState = UpdateFlowState.ReadyToInstall(st.release, st.apkFile)
                                                            } else {
                                                                AppUpdater.openInstallPermissionSettings(aboutContext)
                                                            }
                                                        },
                                                        modifier = Modifier.weight(1f)
                                                    ) {
                                                        Text(if (AppUpdater.canInstallPackages(aboutContext)) "Install Now" else "Allow Install", maxLines = 1)
                                                    }
                                                }
                                                is UpdateFlowState.ReadyToInstall -> {
                                                    OutlinedButton(
                                                        onClick = { AppUpdater.launchInstaller(aboutContext, st.apkFile) },
                                                        modifier = Modifier.weight(1f)
                                                    ) {
                                                        Text("Install ${st.release.version}", maxLines = 1)
                                                    }
                                                }
                                                else -> {}
                                            }
                                        }
                                    }

                                    // Diagnostics & Crash Logs Card
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .lokalSurface(cornerRadius = 16.dp)
                                            .padding(14.dp),
                                        verticalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Icon(Icons.Default.BugReport, null, tint = palette.accent, modifier = Modifier.size(18.dp))
                                            Text("Diagnostics & Crash Logs", fontWeight = FontWeight.SemiBold, color = palette.textPrimary)
                                        }
                                        if (hasCrash) {
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clip(RoundedCornerShape(10.dp))
                                                    .background(Color(0xFFFFB74D).copy(alpha = 0.14f))
                                                    .border(1.dp, Color(0xFFFFB74D).copy(alpha = 0.45f), RoundedCornerShape(10.dp))
                                                    .padding(horizontal = 10.dp, vertical = 7.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                                            ) {
                                                Icon(Icons.Default.Warning, null, tint = Color(0xFFFFB74D), modifier = Modifier.size(16.dp))
                                                Text(
                                                    "Previous crash report captured",
                                                    fontSize = LokalType.Small,
                                                    fontWeight = FontWeight.Medium,
                                                    color = Color(0xFFFFB74D)
                                                )
                                            }
                                        }
                                        Text(
                                            "Exports the last crash stack trace, runtime breadcrumbs, playback errors, and app logcat (secrets & cookies redacted).",
                                            fontSize = LokalType.Small,
                                            color = palette.textSecondary
                                        )
                                        Column(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Button(
                                                onClick = { shareLogsViaSheet() },
                                                enabled = !exportingLogs,
                                                modifier = Modifier.fillMaxWidth(),
                                                colors = ButtonDefaults.buttonColors(containerColor = palette.accent, contentColor = palette.onAccent)
                                            ) {
                                                Text(if (exportingLogs) "Preparing…" else "Share Logs (.txt)", maxLines = 1)
                                            }
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                OutlinedButton(
                                                    onClick = {
                                                        val summary = buildStateSummary()
                                                        aboutScope.launch {
                                                            val tail = withContext(Dispatchers.IO) {
                                                                val report = LokalDiagnostics.buildExportReport(aboutContext, summary)
                                                                if (report.length > 120_000) report.takeLast(120_000) else report
                                                            }
                                                            val cm = aboutContext.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                                            cm.setPrimaryClip(ClipData.newPlainText("Lokal Native Logs", tail))
                                                            Toast.makeText(aboutContext, "Logs copied to clipboard", Toast.LENGTH_SHORT).show()
                                                        }
                                                    },
                                                    modifier = Modifier.weight(1f)
                                                ) {
                                                    Text("Copy Logs", maxLines = 1)
                                                }
                                                OutlinedButton(
                                                    onClick = {
                                                        LokalDiagnostics.clearLogs(aboutContext)
                                                        hasCrash = false
                                                        Toast.makeText(aboutContext, "Diagnostic logs cleared", Toast.LENGTH_SHORT).show()
                                                    },
                                                    modifier = Modifier.weight(1f)
                                                ) {
                                                    Text("Clear", color = palette.textSecondary, maxLines = 1)
                                                }
                                            }
                                        }
                                    }

                                    Text("License: GPL-3.0 · Package: ${BuildConfig.APPLICATION_ID}", fontFamily = DMMonoFontFamily, fontSize = LokalType.Small, color = palette.textMuted)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SectionEyebrow(label: String) {
    val palette = LocalLokalPalette.current
    Text(
        text = label,
        fontFamily = DMMonoFontFamily,
        fontSize = LokalType.Caption,
        fontWeight = FontWeight.Medium,
        color = palette.textSecondary
    )
}

@Composable
internal fun SettingsToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    val palette = LocalLokalPalette.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, fontSize = LokalType.BodyLarge, fontWeight = FontWeight.Medium, color = palette.textPrimary)
            Text(subtitle, fontSize = LokalType.Small, color = palette.textSecondary)
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedTrackColor = palette.accent,
                checkedThumbColor = palette.onAccent
            )
        )
    }
}

@Composable
private fun <T> SettingsPillChoiceRow(
    title: String,
    subtitle: String,
    options: List<Pair<T, String>>,
    selected: T,
    disabledOptions: Set<T> = emptySet(),
    onSelect: (T) -> Unit
) {
    val palette = LocalLokalPalette.current
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Column {
            Text(title, fontSize = LokalType.BodyLarge, fontWeight = FontWeight.Medium, color = palette.textPrimary)
            Text(subtitle, fontSize = LokalType.Small, color = palette.textSecondary)
        }
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            options.forEach { (value, label) ->
                val disabled = value in disabledOptions
                val active = value == selected && !disabled
                Box(
                    modifier = Modifier
                        .alpha(if (disabled) 0.36f else 1f)
                        .clip(RoundedCornerShape(50))
                        .background(if (active) palette.accent else palette.surfaceElevated)
                        .clickable(enabled = !disabled) { onSelect(value) }
                        .padding(horizontal = 13.dp, vertical = 7.dp)
                ) {
                    Text(
                        label,
                        fontSize = LokalType.Small,
                        fontWeight = FontWeight.Medium,
                        color = if (active) palette.onAccent else palette.textSecondary
                    )
                }
            }
        }
    }
}

@Composable
private fun AccountsTransferCard(controller: PlayerController) {
    val palette = LocalLokalPalette.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var statusIsError by remember { mutableStateOf(false) }
    var showPasteDialog by remember { mutableStateOf(false) }
    var pasteDraft by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }

    fun handleImport(rawJson: String) {
        if (rawJson.isBlank()) return
        busy = true
        scope.launch {
            val res = controller.importAccountsBundle(rawJson)
            busy = false
            res.onSuccess { r ->
                statusIsError = false
                statusMessage = if (r.imported.isEmpty()) {
                    "Bundle loaded, but no non-empty credentials were found."
                } else {
                    "Imported: ${r.imported.joinToString(", ")}"
                }
                Toast.makeText(context, statusMessage, Toast.LENGTH_LONG).show()
            }.onFailure { err ->
                statusIsError = true
                statusMessage = err.message ?: "Import failed"
                Toast.makeText(context, statusMessage, Toast.LENGTH_LONG).show()
            }
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            try {
                val text = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                if (!text.isNullOrBlank()) handleImport(text)
            } catch (e: Throwable) {
                statusIsError = true
                statusMessage = e.message ?: "Could not read file"
            }
        }
    }

    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val res = controller.exportAccountsBundle()
                res.onSuccess { json ->
                    try {
                        context.contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { it.write(json) }
                        statusIsError = false
                        statusMessage = "Exported accounts & keys JSON successfully."
                        Toast.makeText(context, statusMessage, Toast.LENGTH_SHORT).show()
                    } catch (e: Throwable) {
                        statusIsError = true
                        statusMessage = e.message ?: "Could not write file"
                    }
                }.onFailure { err ->
                    statusIsError = true
                    statusMessage = err.message ?: "Export failed"
                }
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .lokalSurface(cornerRadius = LokalRadius.Lg)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text("Transfer Accounts & Keys (Flutter ↔ Native)", style = MaterialTheme.typography.titleMedium, color = palette.textPrimary)
            Text(
                "Import ListenBrainz, Last.fm, Spotify, YouTube Music, Kouzu, HTTP add-ons and server credentials from the Flutter app export, or export a bundle from Native.",
                fontSize = LokalType.Small,
                color = palette.textSecondary
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            Button(
                enabled = !busy,
                onClick = { importLauncher.launch(arrayOf("application/json", "text/*", "*/*")) },
                colors = ButtonDefaults.buttonColors(containerColor = palette.accent, contentColor = palette.onAccent),
                modifier = Modifier.weight(1f)
            ) {
                Icon(Icons.Default.FileOpen, null, modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(5.dp))
                Text("Import File", fontSize = LokalType.Small, maxLines = 1)
            }
            OutlinedButton(
                enabled = !busy,
                onClick = { showPasteDialog = true },
                modifier = Modifier.weight(1f)
            ) {
                Icon(Icons.Default.ContentPaste, null, modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(5.dp))
                Text("Paste JSON", fontSize = LokalType.Small, maxLines = 1)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            OutlinedButton(
                enabled = !busy,
                onClick = { exportLauncher.launch("lokal-accounts-keys.json") },
                modifier = Modifier.weight(1f)
            ) {
                Icon(Icons.Default.FileDownload, null, modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(5.dp))
                Text("Export File", fontSize = LokalType.Small, maxLines = 1)
            }
            OutlinedButton(
                enabled = !busy,
                onClick = {
                    scope.launch {
                        controller.exportAccountsBundle().onSuccess { json ->
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            cm?.setPrimaryClip(ClipData.newPlainText("Lokal Accounts Bundle", json))
                            statusIsError = false
                            statusMessage = "Copied accounts & keys JSON to clipboard."
                            Toast.makeText(context, statusMessage, Toast.LENGTH_SHORT).show()
                        }
                    }
                },
                modifier = Modifier.weight(1f)
            ) {
                Icon(Icons.Default.ContentCopy, null, modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(5.dp))
                Text("Copy JSON", fontSize = LokalType.Small, maxLines = 1)
            }
        }
        statusMessage?.let { msg ->
            Text(
                msg,
                fontSize = LokalType.Small,
                color = if (statusIsError) palette.danger else palette.accent
            )
        }
    }

    if (showPasteDialog) {
        AlertDialog(
            onDismissRequest = { showPasteDialog = false },
            containerColor = palette.surfaceElevated,
            title = { Text("Paste Accounts & Keys JSON", color = palette.textPrimary) },
            text = {
                OutlinedTextField(
                    value = pasteDraft,
                    onValueChange = { pasteDraft = it },
                    placeholder = { Text("{\"format\":\"lokal-accounts-bundle\",...}") },
                    minLines = 5,
                    maxLines = 9,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val json = pasteDraft
                    pasteDraft = ""
                    showPasteDialog = false
                    handleImport(json)
                }) {
                    Text("Import", color = palette.accent, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showPasteDialog = false }) {
                    Text("Cancel", color = palette.textSecondary)
                }
            }
        )
    }
}
