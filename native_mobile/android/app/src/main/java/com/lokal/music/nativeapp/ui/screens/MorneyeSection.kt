package com.lokal.music.nativeapp.ui.screens

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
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
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.lokal.music.nativeapp.LokalNativeApplication
import com.lokal.music.nativeapp.audio.PlayerController
import com.lokal.music.nativeapp.model.Track
import com.lokal.music.nativeapp.morneye.MorneyeAddon
import com.lokal.music.nativeapp.morneye.MorneyeCatalogueEntry
import com.lokal.music.nativeapp.morneye.MorneyePackages
import com.lokal.music.nativeapp.morneye.MorneyeResult
import com.lokal.music.nativeapp.ui.components.MorneyeAuthDialog
import com.lokal.music.nativeapp.ui.theme.LocalLokalPalette
import com.lokal.music.nativeapp.ui.theme.LokalRadius
import com.lokal.music.nativeapp.ui.theme.LokalType
import com.lokal.music.nativeapp.ui.theme.lokalSurface
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * Full 1:1 Morneye add-ons & repositories screen (`morneye_addons_screen.dart`):
 * Installed add-ons (capability badges, setup status pill, Verify/Log in/Set up, expandable
 * settings, quality selector, global actions, remove confirmation, file install) +
 * Repositories (Morneye official + custom HTTPS URLs, refresh, browsable catalogue with Install/Update).
 */
@Composable
fun MorneyeSection(controller: PlayerController) {
    val palette = LocalLokalPalette.current
    val context = LocalContext.current
    val packages = remember { (context.applicationContext as LokalNativeApplication).morneye }
    val addons by packages.addons.collectAsState()
    val repos by packages.repos.collectAsState()
    val catalogue by packages.catalogue.collectAsState()
    val scope = rememberCoroutineScope()

    var tab by remember { mutableIntStateOf(0) } // 0 = Add-ons, 1 = Repositories
    var busy by remember { mutableStateOf(false) }
    var busyMessage by remember { mutableStateOf<String?>(null) }
    var authTarget by remember { mutableStateOf<Pair<MorneyeAddon, String>?>(null) }
    var removeTarget by remember { mutableStateOf<MorneyeAddon?>(null) }
    var expandedAddonKey by remember { mutableStateOf<String?>(null) }
    var repoUrlInput by remember { mutableStateOf("") }
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<MorneyeResult>?>(null) }
    var status by remember { mutableStateOf<String?>(null) }
    var statusVersion by remember { mutableIntStateOf(0) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            busy = true
            busyMessage = "Installing package…"
            try {
                val a = packages.install(uri)
                statusVersion++
                Toast.makeText(context, "Installed ${a.displayName}", Toast.LENGTH_SHORT).show()
            } catch (e: Throwable) {
                Toast.makeText(context, e.message ?: "Install failed", Toast.LENGTH_LONG).show()
            }
            busy = false
            busyMessage = null
        }
    }

    LaunchedEffect(tab) {
        val stale = repos.any {
            it.refreshedAt == null || (System.currentTimeMillis() - it.refreshedAt) > 6L * 60L * 60L * 1000L
        }
        if (tab == 1 && !busy && (catalogue.isEmpty() || stale)) {
            val blocking = catalogue.isEmpty()
            if (blocking) {
                busy = true
                busyMessage = "Refreshing repositories…"
            }
            try { packages.refreshAllRepos() } catch (_: Throwable) {}
            if (blocking) {
                busy = false
                busyMessage = null
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        // Tab selector
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(LokalRadius.Sheet))
                .background(palette.surfaceElevated)
                .border(1.dp, palette.border, RoundedCornerShape(LokalRadius.Sheet))
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            listOf("Installed (${addons.size})", "Repositories (${catalogue.size})").forEachIndexed { idx, label ->
                val active = tab == idx
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(LokalRadius.Sheet))
                        .background(if (active) palette.accent else palette.surfaceElevated)
                        .clickable { tab = idx }
                        .padding(vertical = 8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        label,
                        fontSize = LokalType.Small,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                        color = if (active) palette.onAccent else palette.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        if (busy) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp)
            ) {
                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = palette.accent)
                Text(busyMessage ?: "Working…", fontSize = LokalType.Small, color = palette.textSecondary)
            }
        }

        if (tab == 0) {
            // Header + install from file
            Column(
                modifier = Modifier.fillMaxWidth().lokalSurface(cornerRadius = LokalRadius.Lg).padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("Morneye add-ons", style = MaterialTheme.typography.titleMedium, color = palette.textPrimary)
                Text(
                    "Third-party add-ons run in a sandbox restricted to their declared network domains. " +
                        "Supports signed sessions, OAuth login, per-addon settings, quality selection, search, and downloads. " +
                        "Note: FFmpeg-only decryption steps are not bundled in this native build.",
                    fontSize = LokalType.Small,
                    color = palette.textSecondary
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        enabled = !busy,
                        onClick = { picker.launch(arrayOf("application/zip", "application/octet-stream", "*/*")) },
                        colors = ButtonDefaults.buttonColors(containerColor = palette.accent, contentColor = palette.onAccent)
                    ) {
                        Icon(Icons.Default.Add, null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Install from file")
                    }
                    OutlinedButton(onClick = { tab = 1 }) {
                        Icon(Icons.Default.CloudDownload, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Browse repos")
                    }
                }
            }

            if (addons.isEmpty()) {
                Column(
                    modifier = Modifier.fillMaxWidth().lokalSurface(cornerRadius = LokalRadius.Lg).padding(18.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(Icons.Default.Extension, null, tint = palette.textSecondary, modifier = Modifier.size(28.dp))
                    Text("No add-ons installed", fontSize = LokalType.BodyLarge, color = palette.textPrimary, fontWeight = FontWeight.Medium)
                    Text("Open Repositories to browse the Morneye official catalogue or install a .sflx file.", fontSize = LokalType.Small, color = palette.textSecondary)
                }
            }

            addons.forEach { addon ->
                val access = remember(addon, statusVersion) { packages.accessStatus(addon) }
                val expanded = expandedAddonKey == addon.key
                MorneyeAddonCard(
                    addon = addon,
                    accessLabel = access.label,
                    accessReady = access.ready,
                    accessKind = access.kind,
                    expanded = expanded,
                    packages = packages,
                    onToggleExpand = { expandedAddonKey = if (expanded) null else addon.key },
                    onToggleEnabled = { packages.setEnabled(addon.key, it) },
                    onRequestRemove = { removeTarget = addon },
                    onVerify = {
                        scope.launch {
                            busy = true
                            busyMessage = "Starting verification for ${addon.displayName}…"
                            try {
                                val url = packages.verify(addon.key)
                                if (url != null) {
                                    authTarget = addon to url
                                } else {
                                    statusVersion++
                                    Toast.makeText(context, "${addon.displayName} is ready", Toast.LENGTH_SHORT).show()
                                }
                            } catch (e: Throwable) {
                                Toast.makeText(context, e.message ?: "Verification failed", Toast.LENGTH_LONG).show()
                            }
                            busy = false
                            busyMessage = null
                        }
                    },
                    onLogout = {
                        scope.launch {
                            packages.logout(addon.key)
                            statusVersion++
                            Toast.makeText(context, "Signed out of ${addon.displayName}", Toast.LENGTH_SHORT).show()
                        }
                    },
                    onAction = { actionId, label ->
                        scope.launch {
                            busy = true
                            busyMessage = "Running $label…"
                            try {
                                val res = packages.invokeAction(addon.key, actionId)
                                val authUrl = res.optString("open_auth_url").ifBlank { res.optString("auth_url") }
                                if (authUrl.isNotBlank()) {
                                    authTarget = addon to authUrl
                                } else {
                                    statusVersion++
                                    val msg = res.optString("message").ifBlank { "$label completed" }
                                    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                }
                            } catch (e: Throwable) {
                                Toast.makeText(context, e.message ?: "$label failed", Toast.LENGTH_LONG).show()
                            }
                            busy = false
                            busyMessage = null
                        }
                    },
                    onSettingsChanged = { statusVersion++ }
                )
            }

            if (addons.any { it.enabled }) {
                Column(
                    modifier = Modifier.fillMaxWidth().lokalSurface(cornerRadius = LokalRadius.Lg).padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("Quick search & play", style = MaterialTheme.typography.titleSmall, color = palette.textPrimary)
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        singleLine = true,
                        label = { Text("Search add-ons (or paste a link)") },
                        modifier = Modifier.fillMaxWidth(),
                        trailingIcon = {
                            IconButton(
                                enabled = !busy && query.isNotBlank(),
                                onClick = {
                                    scope.launch {
                                        busy = true
                                        busyMessage = "Searching add-ons…"
                                        results = try { packages.search(query.trim(), 20) } catch (_: Throwable) { emptyList() }
                                        busy = false
                                        busyMessage = null
                                    }
                                }
                            ) { Icon(Icons.Default.Search, "Search") }
                        }
                    )
                    status?.let { Text(it, fontSize = LokalType.Small, color = palette.textSecondary) }
                    results?.let { list ->
                        if (list.isEmpty()) {
                            Text("Nothing found.", fontSize = LokalType.Body, color = palette.textSecondary)
                        }
                        list.forEach { r ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(LokalRadius.Md))
                                    .clickable(enabled = !busy) {
                                        scope.launch {
                                            busy = true
                                            busyMessage = "Preparing ${r.title}…"
                                            status = "Preparing ${r.title}…"
                                            try {
                                                val file = packages.fetch(r, preferAtmos = controller.state.value.preferDolbyAtmos) { done, total ->
                                                    status = if (total > 0) "Downloading ${r.title}: ${done * 100 / total}%"
                                                    else "Downloading ${r.title}: ${done / 1024} KB"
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
                                                            uri = android.net.Uri.fromFile(file).toString(),
                                                            artworkUri = r.artworkUrl,
                                                            isRemoteStream = false,
                                                            hasAtmos = atmosVerified
                                                        )
                                                    ),
                                                    source = r.addonName
                                                )
                                                status = null
                                            } catch (e: Throwable) {
                                                status = e.message ?: "Could not play this track"
                                            }
                                            busy = false
                                            busyMessage = null
                                        }
                                    }
                                    .padding(vertical = 8.dp, horizontal = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(r.title, fontSize = LokalType.BodyLarge, color = palette.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(
                                        listOfNotNull(r.artist.takeIf { it.isNotBlank() }, r.addonName, r.quality).joinToString(" · "),
                                        fontSize = LokalType.Small,
                                        color = palette.textSecondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Icon(Icons.Default.PlayArrow, "Play", tint = palette.accent)
                            }
                        }
                    }
                }
            }
        } else {
            // Repositories panel
            Column(
                modifier = Modifier.fillMaxWidth().lokalSurface(cornerRadius = LokalRadius.Lg).padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Repositories", style = MaterialTheme.typography.titleMedium, color = palette.textPrimary, modifier = Modifier.weight(1f))
                    IconButton(
                        enabled = !busy,
                        onClick = {
                            scope.launch {
                                busy = true
                                busyMessage = "Refreshing all repositories…"
                                try { packages.refreshAllRepos() } catch (_: Throwable) {}
                                busy = false
                                busyMessage = null
                            }
                        }
                    ) { Icon(Icons.Default.Refresh, "Refresh", tint = palette.accent) }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = repoUrlInput,
                        onValueChange = { repoUrlInput = it },
                        singleLine = true,
                        label = { Text("Add HTTPS repository URL") },
                        modifier = Modifier.weight(1f)
                    )
                    Button(
                        enabled = !busy && repoUrlInput.isNotBlank(),
                        onClick = {
                            scope.launch {
                                busy = true
                                busyMessage = "Adding repository…"
                                try {
                                    val added = packages.addRepo(repoUrlInput)
                                    repoUrlInput = ""
                                    Toast.makeText(context, "Added ${added.name}", Toast.LENGTH_SHORT).show()
                                } catch (e: Throwable) {
                                    Toast.makeText(context, e.message ?: "Failed to add repository", Toast.LENGTH_LONG).show()
                                }
                                busy = false
                                busyMessage = null
                            }
                        }
                    ) { Text("Add") }
                }
                repos.forEach { repo ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(LokalRadius.Md))
                            .background(palette.surfaceElevated)
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(repo.name, fontSize = LokalType.Body, fontWeight = FontWeight.SemiBold, color = palette.textPrimary)
                                if (repo.official) {
                                    Text(
                                        "Official",
                                        fontSize = LokalType.Caption,
                                        color = palette.accent,
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(LokalRadius.Sheet))
                                            .background(palette.accent.copy(alpha = 0.14f))
                                            .padding(horizontal = 6.dp, vertical = 1.dp)
                                    )
                                }
                            }
                            Text(
                                repo.error ?: "${repo.entries.size} packages",
                                fontSize = LokalType.Caption,
                                color = if (repo.error != null) palette.danger else palette.textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (!repo.official) {
                            IconButton(onClick = { packages.removeRepo(repo.id) }) {
                                Icon(Icons.Default.DeleteOutline, "Remove repository", tint = palette.textSecondary)
                            }
                        }
                    }
                }
            }

            if (catalogue.isEmpty()) {
                Text(
                    "No catalogue packages loaded yet. Pull refresh above to fetch from Morneye official.",
                    fontSize = LokalType.Small,
                    color = palette.textSecondary
                )
            } else {
                catalogue.forEach { entry ->
                    MorneyeCatalogueRow(
                        entry = entry,
                        busy = busy,
                        onInstall = {
                            scope.launch {
                                busy = true
                                busyMessage = "Installing ${entry.name}…"
                                try {
                                    val installed = packages.installFromRepo(entry.repositoryId, entry.id)
                                    statusVersion++
                                    Toast.makeText(context, "Installed ${installed.displayName}", Toast.LENGTH_SHORT).show()
                                } catch (e: Throwable) {
                                    Toast.makeText(context, e.message ?: "Install failed", Toast.LENGTH_LONG).show()
                                }
                                busy = false
                                busyMessage = null
                            }
                        }
                    )
                }
            }
        }
    }

    authTarget?.let { (addon, url) ->
        MorneyeAuthDialog(
            packages = packages,
            addon = addon,
            url = url,
            onDismiss = { verified ->
                authTarget = null
                statusVersion++
                if (verified) {
                    Toast.makeText(context, "${addon.displayName} verified", Toast.LENGTH_SHORT).show()
                }
            }
        )
    }

    removeTarget?.let { addon ->
        AlertDialog(
            onDismissRequest = { removeTarget = null },
            title = { Text("Remove ${addon.displayName}?") },
            text = { Text("This deletes the package, its settings, and any stored login credentials.") },
            confirmButton = {
                TextButton(onClick = {
                    val key = addon.key
                    removeTarget = null
                    scope.launch {
                        packages.uninstall(key)
                        statusVersion++
                    }
                }) { Text("Remove", color = palette.danger) }
            },
            dismissButton = {
                TextButton(onClick = { removeTarget = null }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun MorneyeAddonCard(
    addon: MorneyeAddon,
    accessLabel: String,
    accessReady: Boolean,
    accessKind: String,
    expanded: Boolean,
    packages: MorneyePackages,
    onToggleExpand: () -> Unit,
    onToggleEnabled: (Boolean) -> Unit,
    onRequestRemove: () -> Unit,
    onVerify: () -> Unit,
    onLogout: () -> Unit,
    onAction: (String, String) -> Unit,
    onSettingsChanged: () -> Unit
) {
    val palette = LocalLokalPalette.current
    val context = LocalContext.current
    var selectedQuality by remember(addon.key) { mutableStateOf(packages.getQuality(addon.key)) }
    val savedSettings = remember(addon.key, expanded) { packages.getSettings(addon.key) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .lokalSurface(cornerRadius = LokalRadius.Lg)
            .clickable { onToggleExpand() }
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    addon.displayName,
                    style = MaterialTheme.typography.titleSmall,
                    color = palette.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.horizontalScroll(rememberScrollState())
                ) {
                    Text("v${addon.version}", fontSize = LokalType.Caption, color = palette.textSecondary)
                    if (addon.canSearch) StatusChip("Search", palette.textSecondary, palette.surfaceElevated)
                    if (addon.canDownload) StatusChip("Download", palette.textSecondary, palette.surfaceElevated)
                    StatusChip(
                        accessLabel,
                        if (accessReady) palette.accent else palette.danger,
                        if (accessReady) palette.accent.copy(alpha = 0.14f) else palette.danger.copy(alpha = 0.14f)
                    )
                }
            }
            Switch(checked = addon.enabled, onCheckedChange = onToggleEnabled)
        }

        if (addon.description.isNotBlank()) {
            Text(addon.description, fontSize = LokalType.Small, color = palette.textSecondary, maxLines = if (expanded) 8 else 2, overflow = TextOverflow.Ellipsis)
        }

        // Inline setup action when not ready
        if (!accessReady && addon.enabled) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (accessKind == "verification") {
                    Button(
                        onClick = onVerify,
                        colors = ButtonDefaults.buttonColors(containerColor = palette.accent, contentColor = palette.onAccent),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
                    ) { Text("Verify", fontSize = LokalType.Small, fontWeight = FontWeight.SemiBold) }
                } else if (accessKind == "login") {
                    val loginAction = addon.globalActions.firstOrNull()
                    if (loginAction != null) {
                        Button(
                            onClick = { onAction(loginAction.optString("action"), loginAction.optString("label").ifBlank { "Log in" }) },
                            colors = ButtonDefaults.buttonColors(containerColor = palette.accent, contentColor = palette.onAccent),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
                        ) { Text(loginAction.optString("label").ifBlank { "Log in" }, fontSize = LokalType.Small, fontWeight = FontWeight.SemiBold) }
                    }
                } else {
                    OutlinedButton(onClick = onToggleExpand) { Text("Set up", fontSize = LokalType.Small) }
                }
            }
        }

        if (expanded) {
            HorizontalDivider(color = palette.border)

            if (addon.qualityOptions.isNotEmpty()) {
                Text("Download quality", fontSize = LokalType.Caption, color = palette.textSecondary, fontWeight = FontWeight.SemiBold)
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    addon.qualityOptions.forEach { (id, label) ->
                        FilterChip(
                            selected = selectedQuality == id,
                            onClick = {
                                selectedQuality = id
                                packages.setQuality(addon.key, id)
                            },
                            label = { Text(label, fontSize = LokalType.Caption) }
                        )
                    }
                }
            }

            // Schema settings editor
            val editableFields = addon.settingsSchema.filter { it.optString("type") != "button" && it.optString("key").isNotBlank() }
            if (editableFields.isNotEmpty()) {
                Text("Settings", fontSize = LokalType.Caption, color = palette.textSecondary, fontWeight = FontWeight.SemiBold)
                editableFields.forEach { field ->
                    val k = field.getString("key")
                    val label = field.optString("label").ifBlank { k }
                    val type = field.optString("type", "text")
                    if (type == "boolean" || type == "toggle") {
                        var checked by remember(addon.key, k) { mutableStateOf(savedSettings.optBoolean(k)) }
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                            Text(label, fontSize = LokalType.Small, color = palette.textPrimary, modifier = Modifier.weight(1f))
                            Switch(
                                checked = checked,
                                onCheckedChange = {
                                    checked = it
                                    packages.saveSettings(addon.key, JSONObject().put(k, it))
                                    onSettingsChanged()
                                }
                            )
                        }
                    } else {
                        var textVal by remember(addon.key, k) { mutableStateOf(savedSettings.optString(k)) }
                        val isSecret = type == "password" || k.contains("key", true) || k.contains("secret", true) || k.contains("token", true)
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            OutlinedTextField(
                                value = textVal,
                                onValueChange = { textVal = it },
                                label = { Text(label, fontSize = LokalType.Caption) },
                                singleLine = true,
                                visualTransformation = if (isSecret) PasswordVisualTransformation() else VisualTransformation.None,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(onClick = {
                                packages.saveSettings(addon.key, JSONObject().put(k, textVal.trim()))
                                onSettingsChanged()
                                Toast.makeText(context, "Saved $label", Toast.LENGTH_SHORT).show()
                            }) { Text("Save") }
                        }
                    }
                }
            }

            // Global actions
            if (addon.globalActions.isNotEmpty()) {
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    addon.globalActions.forEach { act ->
                        val id = act.optString("action")
                        val label = act.optString("label").ifBlank { id }
                        OutlinedButton(onClick = { onAction(id, label) }) {
                            Text(label, fontSize = LokalType.Small)
                        }
                    }
                }
            }

            if (addon.domains.isNotEmpty()) {
                Text("Network: ${addon.domains.joinToString()}", fontSize = LokalType.Caption, color = palette.textSecondary)
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (addon.signedSession != null || accessKind == "login") {
                    TextButton(onClick = onVerify) { Text("Re-verify", fontSize = LokalType.Small) }
                    TextButton(onClick = onLogout) { Text("Sign out", fontSize = LokalType.Small, color = palette.textSecondary) }
                }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onRequestRemove) {
                    Icon(Icons.Default.Delete, null, tint = palette.danger, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Remove", color = palette.danger, fontSize = LokalType.Small)
                }
            }
        }
    }
}

@Composable
private fun MorneyeCatalogueRow(
    entry: MorneyeCatalogueEntry,
    busy: Boolean,
    onInstall: () -> Unit
) {
    val palette = LocalLokalPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .lokalSurface(cornerRadius = LokalRadius.Lg)
            .padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(entry.name, style = MaterialTheme.typography.titleSmall, color = palette.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("v${entry.version}", fontSize = LokalType.Caption, color = palette.textSecondary)
            }
            if (entry.description.isNotBlank()) {
                Text(entry.description, fontSize = LokalType.Small, color = palette.textSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            if (!entry.compatible) {
                Text("Requires newer Morneye runtime", fontSize = LokalType.Caption, color = palette.danger)
            }
        }
        when {
            !entry.compatible -> Text("Incompatible", fontSize = LokalType.Caption, color = palette.textSecondary)
            entry.installed != null && !entry.updateAvailable -> StatusChip("Installed", palette.accent, palette.accent.copy(alpha = 0.14f))
            else -> Button(
                enabled = !busy,
                onClick = onInstall,
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                colors = ButtonDefaults.buttonColors(containerColor = palette.accent, contentColor = palette.onAccent)
            ) {
                Text(if (entry.updateAvailable) "Update" else "Install", fontSize = LokalType.Small, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
private fun StatusChip(text: String, contentColor: androidx.compose.ui.graphics.Color, bgColor: androidx.compose.ui.graphics.Color) {
    Text(
        text,
        fontSize = LokalType.Caption,
        color = contentColor,
        fontWeight = FontWeight.Medium,
        modifier = Modifier
            .clip(RoundedCornerShape(LokalRadius.Sheet))
            .background(bgColor)
            .padding(horizontal = 8.dp, vertical = 2.dp)
    )
}
