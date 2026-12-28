package com.lokal.music.nativeapp

import com.lokal.music.nativeapp.ui.theme.LokalType
import com.lokal.music.nativeapp.ui.theme.LokalRadius
import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import com.lokal.music.nativeapp.ui.components.LocalBackdropGraphicsLayer
import com.lokal.music.nativeapp.ui.components.LocalBackdropOriginInRoot
import com.lokal.music.nativeapp.ui.components.MorneyeAuthDialog
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import android.widget.Toast
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlin.math.abs
import kotlin.math.sign
import kotlinx.coroutines.launch
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lokal.music.nativeapp.audio.PlayerController
import com.lokal.music.nativeapp.core.AppUpdater
import com.lokal.music.nativeapp.core.LokalUpdateRelease
import com.lokal.music.nativeapp.core.UpdateFlowState
import com.lokal.music.nativeapp.model.DetailDestination
import com.lokal.music.nativeapp.model.HomeMode
import com.lokal.music.nativeapp.model.LayoutMode
import com.lokal.music.nativeapp.model.PrimaryTab
import com.lokal.music.nativeapp.model.Track
import com.lokal.music.nativeapp.ui.components.LocalInvertTrackSwipe
import com.lokal.music.nativeapp.ui.components.MobileGlassDock
import com.lokal.music.nativeapp.ui.components.TabletFloatingPlayerBar
import com.lokal.music.nativeapp.ui.components.TabletNavRail
import com.lokal.music.nativeapp.ui.screens.*
import com.lokal.music.nativeapp.ui.theme.LocalLokalPalette
import com.lokal.music.nativeapp.ui.theme.LocalReducedMotion
import com.lokal.music.nativeapp.ui.theme.LokalNativeTheme
import com.lokal.music.nativeapp.ui.theme.LokalSpringEasing
import com.lokal.music.nativeapp.ui.theme.lokalSurface2
import kotlin.math.max

class MainActivity : ComponentActivity() {
    private lateinit var controller: PlayerController

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // Unlock highest native display refresh rate (120Hz / 144Hz) for butter-smooth lyrics & gestures.
        try {
            val activeDisplay = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) display else @Suppress("DEPRECATION") windowManager.defaultDisplay
            val currentMode = activeDisplay?.mode
            val bestMode = activeDisplay?.supportedModes
                ?.filter { currentMode == null || (it.physicalWidth == currentMode.physicalWidth && it.physicalHeight == currentMode.physicalHeight) }
                ?.maxByOrNull { it.refreshRate }
            if (bestMode != null) {
                val attrs = window.attributes
                attrs.preferredDisplayModeId = bestMode.modeId
                window.attributes = attrs
            }
        } catch (_: Throwable) {
        }
        val app = application as LokalNativeApplication
        controller = PlayerController(applicationContext, app.core)
        controller.attachActivity(this)

        setContent {
            val themeSlice by remember(controller) {
                controller.state
                    .map { Triple(it.themeId, it.accentHex, it.renderingBudget) to it.invertTrackSwipe }
                    .distinctUntilChanged()
            }.collectAsStateWithLifecycle(
                initialValue = Triple(
                    controller.state.value.themeId,
                    controller.state.value.accentHex,
                    controller.state.value.renderingBudget
                ) to controller.state.value.invertTrackSwipe
            )
            val (themeTriple, invertSwipe) = themeSlice
            val (themeId, accentHex, renderingBudget) = themeTriple
            LaunchedEffect(themeId.isLight) {
                val style = if (themeId.isLight) {
                    SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
                } else {
                    SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                }
                enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
            }
            LokalNativeTheme(
                themeId = themeId,
                accentHex = accentHex,
                renderingBudget = renderingBudget
            ) {
                val cfg = LocalConfiguration.current
                val windowSpec = remember(cfg.screenWidthDp) {
                    com.lokal.music.nativeapp.ui.theme.LokalWindowSpec.fromWidthDp(cfg.screenWidthDp)
                }
                CompositionLocalProvider(
                    LocalInvertTrackSwipe provides invertSwipe,
                    com.lokal.music.nativeapp.ui.theme.LocalLokalWindowSpec provides windowSpec
                ) {
                    LokalNativeRoot(controller = controller)
                }
            }
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (::controller.isInitialized && controller.dispatchCastVolumeKey(event)) {
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onDestroy() {
        if (::controller.isInitialized) {
            controller.release()
        }
        super.onDestroy()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LokalNativeRoot(controller: PlayerController) {
    val context = LocalContext.current
    val config = LocalConfiguration.current
    val state by controller.state.collectAsStateWithLifecycle()
    val palette = LocalLokalPalette.current

    val isTablet = when (state.layoutMode) {
        LayoutMode.TABLET -> true
        LayoutMode.MOBILE -> false
        LayoutMode.ADAPTIVE -> config.smallestScreenWidthDp >= 600
    }

    var currentTab by remember { mutableStateOf(PrimaryTab.HOME) }
    val tabHistory = remember { mutableStateListOf<PrimaryTab>() }
    var homeMode by remember { mutableStateOf(HomeMode.LOCAL) }
    var settingsOpen by remember { mutableStateOf(false) }
    var initialSettingsCategory by remember { mutableStateOf(SettingsCategory.APPEARANCE) }
    var nowPlayingExpanded by remember { mutableStateOf(false) }
    var pendingLibraryAlbum by remember { mutableStateOf<String?>(null) }
    var pendingLibraryArtist by remember { mutableStateOf<String?>(null) }
    var detailStack by remember { mutableStateOf<List<DetailDestination>>(emptyList()) }
    var trackForAddToPlaylist by remember { mutableStateOf<Track?>(null) }
    var initialPlayerPanel by remember { mutableStateOf<String?>(null) }
    var startupUpdateState by remember { mutableStateOf<UpdateFlowState?>(null) }
    val updateScope = rememberCoroutineScope()

    LaunchedEffect(Unit) {
        kotlinx.coroutines.delay(1200L)
        val first = AppUpdater.checkForUpdate()
        val result = if (first.isSuccess) {
            first
        } else {
            com.lokal.music.nativeapp.core.LokalDiagnostics.warn(
                "Updater",
                "Startup update check failed, retrying once: ${first.exceptionOrNull()?.message}"
            )
            kotlinx.coroutines.delay(4000L)
            AppUpdater.checkForUpdate()
        }
        result.onSuccess { rel ->
            if (rel != null) {
                startupUpdateState = UpdateFlowState.Available(rel)
            }
        }.onFailure { err ->
            com.lokal.music.nativeapp.core.LokalDiagnostics.warn(
                "Updater",
                "Startup update check failed after retry: ${err.message}"
            )
        }
    }

    fun pushDetail(dest: DetailDestination) {
        detailStack = detailStack + dest
    }

    fun popDetail() {
        if (detailStack.isNotEmpty()) detailStack = detailStack.dropLast(1)
    }

    val audioPermission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        Manifest.permission.READ_MEDIA_AUDIO
    } else {
        Manifest.permission.READ_EXTERNAL_STORAGE
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) controller.scanDeviceLibrary()
    }

    fun requestScanWithPermission() {
        val granted = ContextCompat.checkSelfPermission(context, audioPermission) == PackageManager.PERMISSION_GRANTED
        if (granted) controller.scanDeviceLibrary() else permissionLauncher.launch(audioPermission)
    }

    fun openSettings(category: SettingsCategory = SettingsCategory.APPEARANCE) {
        initialSettingsCategory = category
        settingsOpen = true
    }

    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
    var suppressNextTabCrossfade by remember { mutableStateOf(false) }
    var dockCollapsed by remember { mutableStateOf(false) }

    LaunchedEffect(currentTab) {
        if (suppressNextTabCrossfade) {
            kotlinx.coroutines.yield()
            suppressNextTabCrossfade = false
        }
    }

    fun selectTab(tab: PrimaryTab) {
        focusManager.clearFocus(force = true)
        dockCollapsed = false
        if (tab == PrimaryTab.SEARCH && currentTab == PrimaryTab.SEARCH && !settingsOpen) {
            val prev = if (tabHistory.isNotEmpty()) tabHistory.removeAt(tabHistory.lastIndex) else PrimaryTab.HOME
            detailStack = emptyList()
            currentTab = prev
            return
        }
        if (settingsOpen && tab != currentTab) {
            suppressNextTabCrossfade = true
        }
        if (tab != currentTab) {
            tabHistory.remove(tab)
            tabHistory.add(currentTab)
            if (tabHistory.size > 6) tabHistory.removeAt(0)
        }
        settingsOpen = false
        detailStack = emptyList()
        currentTab = tab
    }

    BackHandler(enabled = settingsOpen && !nowPlayingExpanded) {
        settingsOpen = false
    }
    BackHandler(enabled = detailStack.isNotEmpty() && !settingsOpen && !nowPlayingExpanded) {
        popDetail()
    }
    BackHandler(enabled = !settingsOpen && detailStack.isEmpty() && !nowPlayingExpanded && (tabHistory.isNotEmpty() || currentTab != PrimaryTab.HOME)) {
        if (tabHistory.isNotEmpty()) {
            currentTab = tabHistory.removeAt(tabHistory.lastIndex)
        } else {
            currentTab = PrimaryTab.HOME
        }
    }

    val backdropLayer = rememberGraphicsLayer()
    var backdropOriginInRoot by remember { mutableStateOf(Offset.Zero) }
    val morneyePackages = remember(context) { (context.applicationContext as LokalNativeApplication).morneye }
    val pendingMornyeVerify by morneyePackages.pendingVerification.collectAsState()
    val reducedMotion = LocalReducedMotion.current
    val lifecycleOwner = LocalLifecycleOwner.current

    // Persist last-played track & position on background/stop (1:1 Flutter cold-start restoration)
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP) {
                controller.persistLastPlayed()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // Surface real online/local playback errors instead of silent failure
    LaunchedEffect(state.playbackError) {
        val msg = state.playbackError ?: return@LaunchedEffect
        Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
        controller.clearPlaybackError()
    }

    // 1:1 Flutter DockScrollHysteresis (24dp threshold, active user drag only, resets on reverse/tab switch)
    val density = LocalDensity.current
    val densityScale = density.density
    val collapseThresholdPx = with(density) { 24.dp.toPx() }
    val dockScrollConnection = remember(collapseThresholdPx) {
        object : NestedScrollConnection {
            var pending = 0f
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput && abs(available.y) > 0.5f) {
                    // available.y < 0 means finger moves UP (scrolling down into content -> collapse)
                    val delta = -available.y
                    val requested = delta > 0f
                    if (requested == dockCollapsed) {
                        pending = 0f
                    } else {
                        if (pending != 0f && sign(pending) != sign(delta)) pending = 0f
                        pending += delta
                        if (abs(pending) >= collapseThresholdPx) {
                            pending = 0f
                            dockCollapsed = requested
                        }
                    }
                }
                return Offset.Zero
            }
        }
    }

    // One 0..1 value drives the full player: 0 = sunk into the mini player, 1 = open.
    // Dragging UP on the mini player and dragging DOWN on the full player both move this same value.
    val sheetProgress = remember { Animatable(0f) }
    val sheetScope = rememberCoroutineScope()
    var dragSnapJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    val minTravelPx = with(density) { 200.dp.toPx() }
    var rootHeightPx by remember { mutableFloatStateOf(0f) }
    var miniPlayerTopPx by remember { mutableFloatStateOf(0f) }
    var draggingSheet by remember { mutableStateOf(false) }
    val travelPx = max(if (!isTablet && miniPlayerTopPx > 0f) miniPlayerTopPx else rootHeightPx, minTravelPx)
    val sheetProgressProvider = remember { { sheetProgress.value } }
    val showFullSheet by remember { derivedStateOf { nowPlayingExpanded || sheetProgress.value > 0.001f } }
    val isSheetSettled by remember { derivedStateOf { nowPlayingExpanded && !draggingSheet && sheetProgress.value >= 0.98f } }
    val dockOccluded by remember { derivedStateOf { sheetProgress.value > 0.30f } }
    val sheetInteractive by remember { derivedStateOf { sheetProgress.value >= 0.20f } }

    val openSpring = remember {
        spring<Float>(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 390f)
    }
    val closeSpring = remember {
        spring<Float>(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 210f)
    }
    LaunchedEffect(nowPlayingExpanded, reducedMotion) {
        if (!draggingSheet) {
            val target = if (nowPlayingExpanded) 1f else 0f
            if (reducedMotion) sheetProgress.snapTo(target)
            else sheetProgress.animateTo(target, if (nowPlayingExpanded) openSpring else closeSpring)
        }
    }

    CompositionLocalProvider(
        LocalBackdropGraphicsLayer provides backdropLayer,
        LocalBackdropOriginInRoot provides backdropOriginInRoot
    ) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .onSizeChanged { rootHeightPx = it.height.toFloat() }
            .background(palette.obsidianBg)
    ) {
        Row(modifier = Modifier.fillMaxSize()) {
            // Tablet Left Compact Frosted Navigation Rail (≥ 768dp)
            if (isTablet) {
                TabletNavRail(
                    activeTab = currentTab,
                    settingsOpen = settingsOpen,
                    hasLinkActivity = state.remoteState.connected || state.discoveredDevices.isNotEmpty(),
                    onSelectTab = {
                        selectTab(it)
                    },
                    onSmartShuffle = {
                        if (state.tracks.isNotEmpty()) {
                            controller.playSmartShuffled(state.tracks, source = "Smart Shuffle")
                        }
                    },
                    onOpenSettings = { openSettings(SettingsCategory.APPEARANCE) }
                )
            }

            // Main Content Canvas (statusBarsPadding applied per screen so MusicDetailScreen renders edge-to-edge)
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .nestedScroll(dockScrollConnection)
                    .onGloballyPositioned { coords -> backdropOriginInRoot = coords.positionInRoot() }
                    // Record live backdrop for clear refractive glass dock; skip entirely when Now Playing covers the screen.
                    .drawWithContent {
                        if (dockOccluded) {
                            drawContent()
                        } else {
                            backdropLayer.record {
                                this@drawWithContent.drawContent()
                            }
                            drawLayer(backdropLayer)
                        }
                    }
            ) {
                // Keep Crossfade mounted as the base layer so Back from Detail/Settings never resets Cover Flow or Library state.
                Crossfade(
                    targetState = currentTab,
                    animationSpec = tween(durationMillis = if (suppressNextTabCrossfade) 0 else 220, easing = LokalSpringEasing),
                    label = "tabCrossfade",
                    modifier = Modifier.fillMaxSize().statusBarsPadding()
                ) { tab ->
                        when (tab) {
                            PrimaryTab.HOME -> HomeScreen(
                                state = state,
                                homeMode = homeMode,
                                onChangeHomeMode = { homeMode = it },
                                onScanLibrary = { requestScanWithPermission() },
                                onOpenSettings = { cat -> openSettings(cat) },
                                onPlayTracks = { list, idx, src -> controller.playQueue(list, idx, source = src) },
                                onSmartShuffle = { pool, src -> controller.playSmartShuffled(pool, source = src) },
                                onToggleLike = { controller.toggleLike(it) },
                                onPlayNext = { controller.playNext(it) },
                                onAddToQueue = { controller.addToQueue(it) },
                                onAddToPlaylist = { trackForAddToPlaylist = it },
                                onOpenAlbum = { albumName ->
                                    val match = state.tracks.firstOrNull { it.album.equals(albumName, ignoreCase = true) }
                                    pushDetail(
                                        DetailDestination.Album(
                                            title = match?.album ?: albumName,
                                            artist = match?.artist.orEmpty(),
                                            year = match?.year ?: 0,
                                            artworkUrl = match?.artworkUri,
                                            initialOnline = true
                                        )
                                    )
                                },
                                onToggleDiscoveryProvider = { controller.toggleDiscoveryProvider(it) },
                                onToggleDiscoveryShelf = { controller.toggleDiscoveryShelf(it) },
                                onMoveDiscoveryShelf = { from, to -> controller.moveDiscoveryShelf(from, to) },
                                onToggleFollowArtist = { controller.toggleFollowArtist(it) },
                                onUpdateFlowConfig = { controller.updateFlowConfig(it) },
                                onSaveFlowPlaylist = { name, tracks -> controller.saveTracksAsPlaylist(name, tracks) },
                                onRefreshHome = { controller.refreshHomeMixes() },
                                controller = controller
                            )

                            PrimaryTab.LIBRARY -> LibraryScreen(
                                state = state,
                                controller = controller,
                                isTablet = isTablet,
                                initialAlbumName = pendingLibraryAlbum,
                                initialArtistName = pendingLibraryArtist,
                                onConsumeInitialNav = {
                                    pendingLibraryAlbum = null
                                    pendingLibraryArtist = null
                                },
                                onScanLibrary = { requestScanWithPermission() },
                                onOpenSettings = { openSettings(SettingsCategory.APPEARANCE) },
                                onAddToPlaylist = { trackForAddToPlaylist = it },
                                onOpenDetail = { pushDetail(it) },
                                onOpenVideo = {
                                    initialPlayerPanel = "video"
                                    nowPlayingExpanded = true
                                }
                            )

                            PrimaryTab.SEARCH -> SearchScreen(
                                state = state,
                                controller = controller,
                                onOpenSettings = { openSettings(SettingsCategory.APPEARANCE) },
                                onOpenAddons = { openSettings(SettingsCategory.ADDONS) },
                                onOpenSources = { openSettings(SettingsCategory.SOURCES) },
                                onAddToPlaylist = { trackForAddToPlaylist = it },
                                onViewAlbum = { albumName ->
                                    val match = state.tracks.firstOrNull { it.album.equals(albumName, ignoreCase = true) }
                                    pushDetail(
                                        DetailDestination.Album(
                                            title = match?.album ?: albumName,
                                            artist = match?.artist.orEmpty(),
                                            year = match?.year ?: 0,
                                            artworkUrl = match?.artworkUri,
                                            initialOnline = true
                                        )
                                    )
                                }
                            )

                            PrimaryTab.YOU -> YouRecapScreen(
                                state = state,
                                controller = controller,
                                onOpenSettings = { openSettings(SettingsCategory.APPEARANCE) },
                                onOpenAccounts = { openSettings(SettingsCategory.ACCOUNTS) }
                            )
                        }
                    }

                if (detailStack.isNotEmpty() && !settingsOpen) {
                    Box(modifier = Modifier.fillMaxSize().background(palette.obsidianBg)) {
                        MusicDetailScreen(
                            destination = detailStack.last(),
                            state = state,
                            controller = controller,
                            onBack = { popDetail() },
                            onNavigate = { pushDetail(it) },
                            onAddToPlaylist = { trackForAddToPlaylist = it }
                        )
                    }
                }
                if (settingsOpen) {
                    Box(modifier = Modifier.fillMaxSize().background(palette.obsidianBg).statusBarsPadding()) {
                        SettingsScreen(
                            state = state,
                            controller = controller,
                            isTablet = isTablet,
                            initialCategory = initialSettingsCategory,
                            onScanLibrary = { requestScanWithPermission() },
                            onClose = { settingsOpen = false }
                        )
                    }
                }

                // Tablet Floating Optical-Glass Player Bar
                if (isTablet && state.currentTrack != null && !nowPlayingExpanded) {
                    TabletFloatingPlayerBar(
                        state = state,
                        controller = controller,
                        onTogglePlayPause = { controller.togglePlayPause() },
                        onPrev = { controller.previousTrack() },
                        onNext = { controller.nextTrack() },
                        onToggleLike = { controller.toggleLike(it) },
                        onOpenFullPlayer = { nowPlayingExpanded = true },
                        modifier = Modifier.align(Alignment.BottomCenter)
                    )
                }
            }
        }

        // Mobile Optical Liquid Glass Dock + Mini-Player
        if (!isTablet) {
            MobileGlassDock(
                activeTab = currentTab,
                settingsOpen = settingsOpen,
                state = state,
                controller = controller,
                nowPlayingExpanded = nowPlayingExpanded,
                onSelectTab = {
                    dockCollapsed = false
                    selectTab(it)
                },
                dockCollapsed = dockCollapsed,
                onExpandDock = { dockCollapsed = false },
                onTogglePlayPause = { controller.togglePlayPause() },
                onNext = { controller.nextTrack() },
                onPrevious = { controller.previousTrack() },
                onOpenFullPlayer = {
                    initialPlayerPanel = null
                    nowPlayingExpanded = true
                },
                onOpenQueue = {
                    initialPlayerPanel = "queue"
                    nowPlayingExpanded = true
                },
                hazeState = null,
                sheetProgressProvider = sheetProgressProvider,
                dockOccluded = dockOccluded,
                sheetInteractive = sheetInteractive,
                onMiniPlayerTopChanged = { miniPlayerTopPx = it },
                onOpenDrag = { travelUpPx ->
                    draggingSheet = true
                    val target = (travelUpPx / travelPx).coerceIn(0f, 1f)
                    dragSnapJob?.cancel()
                    dragSnapJob = sheetScope.launch { sheetProgress.snapTo(target) }
                },
                onOpenDragEnd = { upwardVelocityPxPerSec ->
                    dragSnapJob?.cancel()
                    val open = sheetProgress.value >= 0.25f || upwardVelocityPxPerSec >= 700f * densityScale
                    nowPlayingExpanded = open
                    draggingSheet = false
                    sheetScope.launch {
                        val target = if (open) 1f else 0f
                        if (reducedMotion) {
                            sheetProgress.snapTo(target)
                        } else {
                            sheetProgress.animateTo(
                                targetValue = target,
                                animationSpec = if (open) openSpring else closeSpring,
                                initialVelocity = upwardVelocityPxPerSec / travelPx
                            )
                        }
                    }
                },
                modifier = Modifier.align(Alignment.BottomCenter)
            )
        }

        // Safety settle guard: guarantees the sheet can NEVER hang mid-screen after any drag or cancellation.
        LaunchedEffect(nowPlayingExpanded, draggingSheet) {
            if (!draggingSheet) {
                val target = if (nowPlayingExpanded) 1f else 0f
                if (kotlin.math.abs(sheetProgress.value - target) > 0.001f) {
                    if (reducedMotion) {
                        sheetProgress.snapTo(target)
                    } else {
                        sheetProgress.animateTo(
                            targetValue = target,
                            animationSpec = if (nowPlayingExpanded) openSpring else closeSpring
                        )
                    }
                }
            }
        }

        // Full-Screen Finger-Driven Now Playing Stage Overlay (Mobile + Tablet Split-Stage)
        if (showFullSheet) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .drawBehind {
                        val p = sheetProgress.value.coerceIn(0f, 1f)
                        if (p > 0.001f) {
                            drawRect(Color.Black.copy(alpha = 0.60f * p))
                        }
                    }
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        val p = sheetProgress.value.coerceIn(0f, 1f)
                        translationY = (1f - p) * travelPx
                        if (p < 0.995f) {
                            val quantizedDp = (kotlin.math.round(36f * (1f - p) * 2f) / 2f).dp
                            shape = RoundedCornerShape(quantizedDp)
                            clip = true
                        } else {
                            clip = false
                        }
                        alpha = (p / 0.12f).coerceIn(0f, 1f)
                    }
            ) {
                NowPlayingFullSheet(
                    state = state,
                    controller = controller,
                    isTablet = isTablet,
                    isExpanded = nowPlayingExpanded,
                    isSheetSettled = isSheetSettled,
                    initialPanel = initialPlayerPanel,
                    onConsumeInitialPanel = { initialPlayerPanel = null },
                    onCollapse = { nowPlayingExpanded = false },
                    onDragDismissStart = {
                        draggingSheet = true
                        dragSnapJob?.cancel()
                        sheetScope.launch { sheetProgress.stop() }
                    },
                    onDragDismissDelta = { rawDownPx ->
                        val knee = travelPx * 0.40f
                        val resisted = if (rawDownPx <= knee) rawDownPx else knee + (rawDownPx - knee) * 0.5f
                        val target = (1f - resisted / travelPx).coerceIn(0f, 1f)
                        dragSnapJob?.cancel()
                        dragSnapJob = sheetScope.launch { sheetProgress.snapTo(target) }
                    },
                    onDragDismissEnd = { velocityDownPxPerSec ->
                        dragSnapJob?.cancel()
                        draggingSheet = false
                        val shouldClose = sheetProgress.value < 0.75f || velocityDownPxPerSec >= 700f * densityScale
                        nowPlayingExpanded = !shouldClose
                        sheetScope.launch {
                            val target = if (shouldClose) 0f else 1f
                            if (reducedMotion) {
                                sheetProgress.snapTo(target)
                            } else {
                                sheetProgress.animateTo(
                                    targetValue = target,
                                    animationSpec = if (shouldClose) closeSpring else openSpring,
                                    initialVelocity = -velocityDownPxPerSec / travelPx
                                )
                            }
                        }
                    },
                    onNavigateToAlbum = { albumName ->
                        nowPlayingExpanded = false
                        settingsOpen = false
                        val match = state.tracks.firstOrNull { it.album.equals(albumName, ignoreCase = true) }
                        pushDetail(
                            DetailDestination.Album(
                                title = match?.album ?: albumName,
                                artist = match?.artist ?: state.currentTrack?.artist.orEmpty(),
                                year = match?.year ?: 0,
                                artworkUrl = match?.artworkUri ?: state.currentTrack?.artworkUri,
                                initialOnline = true
                            )
                        )
                    },
                    onNavigateToArtist = { artistName ->
                        nowPlayingExpanded = false
                        settingsOpen = false
                        pushDetail(DetailDestination.Artist(name = artistName, initialOnline = true))
                    },
                    onAddToPlaylist = { trackForAddToPlaylist = it }
                )
            }
        }

        // Floating online stream resolution toast (Kouzu caching / fallback feedback)
        AnimatedVisibility(
            visible = state.onlineLoadingStatus != null,
            enter = fadeIn(tween(180)) + slideInVertically { -it / 2 },
            exit = fadeOut(tween(180)) + slideOutVertically { -it / 2 },
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(top = 10.dp, start = 20.dp, end = 20.dp)
        ) {
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(palette.surfaceElevated.copy(alpha = 0.96f))
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    strokeWidth = 2.dp,
                    color = palette.accent
                )
                Text(
                    text = state.onlineLoadingStatus.orEmpty(),
                    fontSize = LokalType.Small,
                    fontWeight = FontWeight.Medium,
                    color = palette.textPrimary,
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                )
            }
        }
    }

    // Shared Add-to-Playlist Sheet
    trackForAddToPlaylist?.let { targetTrack ->
        var newName by remember { mutableStateOf("") }
        ModalBottomSheet(
            onDismissRequest = { trackForAddToPlaylist = null },
            containerColor = palette.surfaceCard,
            dragHandle = { BottomSheetDefaults.DragHandle(color = palette.border2) }
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text("Add to Playlist", style = MaterialTheme.typography.titleLarge, color = palette.textPrimary)
                Text(
                    "${targetTrack.title} · ${targetTrack.artist}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = palette.textSecondary,
                    maxLines = 1
                )

                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = newName,
                        onValueChange = { newName = it },
                        placeholder = { Text("New playlist name", color = palette.textMuted, fontSize = LokalType.Body) },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(LokalRadius.Md)
                    )
                    Button(
                        onClick = {
                            if (newName.isNotBlank()) {
                                controller.saveTracksAsPlaylist(newName, listOf(targetTrack))
                                trackForAddToPlaylist = null
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = palette.accent, contentColor = palette.onAccent),
                        shape = RoundedCornerShape(50)
                    ) {
                        Icon(Icons.Default.Add, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Create", fontWeight = FontWeight.SemiBold)
                    }
                }

                if (state.playlists.isNotEmpty()) {
                    LazyColumn(
                        modifier = Modifier.heightIn(max = 260.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        items(state.playlists, key = { it.id }) { pl ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .lokalSurface2(cornerRadius = LokalRadius.Md)
                                    .clickable {
                                        controller.addTrackToPlaylist(pl.id, targetTrack.id)
                                        trackForAddToPlaylist = null
                                    }
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Icon(Icons.AutoMirrored.Filled.QueueMusic, null, tint = palette.accent, modifier = Modifier.size(18.dp))
                                    Text(pl.name, color = palette.textPrimary, fontWeight = FontWeight.Medium)
                                }
                                Text("${pl.trackCount} songs", fontSize = LokalType.Small, color = palette.textSecondary)
                            }
                        }
                    }
                }
            }
        }
    }

    // Automatic In-App Update Dialog (download + SHA-256 verify + FileProvider install)
    startupUpdateState?.let { st ->
        fun beginUpdate(rel: LokalUpdateRelease) {
            startupUpdateState = UpdateFlowState.Downloading(rel, 0f, 0f, 0f)
            updateScope.launch {
                val res = AppUpdater.downloadAndVerify(context, rel) { frac, dlMb, totMb ->
                    updateScope.launch(kotlinx.coroutines.Dispatchers.Main) {
                        startupUpdateState = UpdateFlowState.Downloading(rel, frac, dlMb, totMb)
                    }
                }
                res.onSuccess { apk ->
                    startupUpdateState = if (AppUpdater.launchInstaller(context, apk)) {
                        UpdateFlowState.ReadyToInstall(rel, apk)
                    } else {
                        UpdateFlowState.NeedsPermission(rel, apk)
                    }
                }.onFailure { err ->
                    startupUpdateState = UpdateFlowState.Error(err.message ?: "Update failed")
                }
            }
        }

        AlertDialog(
            onDismissRequest = {
                if (st !is UpdateFlowState.Downloading && st !is UpdateFlowState.Verifying) {
                    startupUpdateState = null
                }
            },
            containerColor = palette.surfaceCard,
            title = {
                Text(
                    when (st) {
                        is UpdateFlowState.Available -> "Update Available · Native ${st.release.version}"
                        is UpdateFlowState.Downloading -> "Downloading Native ${st.release.version}…"
                        is UpdateFlowState.Verifying -> "Verifying Update…"
                        is UpdateFlowState.NeedsPermission -> "Allow App Installs"
                        is UpdateFlowState.ReadyToInstall -> "Ready to Install"
                        is UpdateFlowState.Error -> "Update Error"
                        else -> "Lokal Update"
                    },
                    color = palette.textPrimary,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    when (st) {
                        is UpdateFlowState.Available -> {
                            Text(
                                st.release.notes.ifBlank { "A new version of Lokal Native is ready to install." }.take(400),
                                color = palette.textSecondary,
                                fontSize = LokalType.Small
                            )
                        }
                        is UpdateFlowState.Downloading -> {
                            val pct = if (st.progress >= 0f) "${(st.progress * 100).toInt()}%" else ""
                            val mb = if (st.totalMb > 0f) "%.1f / %.1f MB".format(st.downloadedMb, st.totalMb) else "%.1f MB".format(st.downloadedMb)
                            Text("Downloading verified APK… $pct ($mb)", color = palette.textSecondary, fontSize = LokalType.Small)
                            if (st.progress >= 0f) {
                                LinearProgressIndicator(progress = { st.progress }, modifier = Modifier.fillMaxWidth(), color = palette.accent)
                            } else {
                                LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = palette.accent)
                            }
                        }
                        is UpdateFlowState.NeedsPermission -> {
                            Text(
                                "Enable 'Allow from this source' in Android settings, then return here and tap Install.",
                                color = palette.textSecondary,
                                fontSize = LokalType.Small
                            )
                        }
                        is UpdateFlowState.ReadyToInstall -> {
                            Text(
                                "Native ${st.release.version} passed SHA-256 verification and is ready to install.",
                                color = palette.textSecondary,
                                fontSize = LokalType.Small
                            )
                        }
                        is UpdateFlowState.Error -> {
                            Text(st.message, color = MaterialTheme.colorScheme.error, fontSize = LokalType.Small)
                        }
                        else -> {}
                    }
                }
            },
            confirmButton = {
                when (st) {
                    is UpdateFlowState.Available -> {
                        Button(
                            onClick = { beginUpdate(st.release) },
                            colors = ButtonDefaults.buttonColors(containerColor = palette.accent, contentColor = palette.onAccent)
                        ) { Text("Download & Install") }
                    }
                    is UpdateFlowState.NeedsPermission -> {
                        Button(
                            onClick = {
                                if (AppUpdater.canInstallPackages(context)) {
                                    AppUpdater.launchInstaller(context, st.apkFile)
                                    startupUpdateState = UpdateFlowState.ReadyToInstall(st.release, st.apkFile)
                                } else {
                                    AppUpdater.openInstallPermissionSettings(context)
                                }
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = palette.accent, contentColor = palette.onAccent)
                        ) { Text(if (AppUpdater.canInstallPackages(context)) "Install Now" else "Open Settings") }
                    }
                    is UpdateFlowState.ReadyToInstall -> {
                        Button(
                            onClick = { AppUpdater.launchInstaller(context, st.apkFile) },
                            colors = ButtonDefaults.buttonColors(containerColor = palette.accent, contentColor = palette.onAccent)
                        ) { Text("Install") }
                    }
                    is UpdateFlowState.Error -> {
                        Button(onClick = { startupUpdateState = null }) { Text("Close") }
                    }
                    else -> {}
                }
            },
            dismissButton = {
                if (st !is UpdateFlowState.Downloading && st !is UpdateFlowState.Verifying) {
                    TextButton(onClick = { startupUpdateState = null }) {
                        Text("Later", color = palette.textSecondary)
                    }
                }
            }
        )
    }

    pendingMornyeVerify?.let { pv ->
        MorneyeAuthDialog(
            packages = morneyePackages,
            addon = pv.addon,
            url = pv.url,
            onDismiss = { verified -> pv.complete(verified) }
        )
    }
    } // CompositionLocalProvider (LocalBackdropGraphicsLayer)
}
