package com.lokal.music.nativeapp.ui.screens

import com.lokal.music.nativeapp.ui.theme.LokalType
import com.lokal.music.nativeapp.ui.theme.LokalRadius
import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.EaseInOutCubic
import androidx.compose.animation.core.EaseOutCubic
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import com.lokal.music.nativeapp.ui.components.ShareCardStudioContent
import com.lokal.music.nativeapp.ui.components.SongInfoDetailsContent
import kotlin.math.PI
import kotlin.math.sin
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.foundation.Canvas
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.viewinterop.AndroidView
import coil.Coil
import coil.request.ImageRequest
import coil.size.Size
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.zIndex
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import com.lokal.music.nativeapp.audio.LokalUiState
import com.lokal.music.nativeapp.audio.NativeMusicVideoResolver
import com.lokal.music.nativeapp.audio.OutputRouteType
import com.lokal.music.nativeapp.audio.PlayerController
import com.lokal.music.nativeapp.audio.ResolvedNativeVideo
import com.lokal.music.nativeapp.audio.formatTimeMs
import com.lokal.music.nativeapp.model.*
import com.lokal.music.nativeapp.ui.components.AmbientMeshBackdrop
import com.lokal.music.nativeapp.ui.components.FastBlurredArtwork
import com.lokal.music.nativeapp.ui.components.FastBlurredFrame
import com.lokal.music.nativeapp.ui.components.LyricBreakDots
import com.lokal.music.nativeapp.ui.components.LyricMotionLine
import com.lokal.music.nativeapp.ui.components.rememberSwipeToSkipState
import com.lokal.music.nativeapp.ui.components.rememberVsyncPositionMsState
import com.lokal.music.nativeapp.ui.components.sheetPullDown
import com.lokal.music.nativeapp.ui.components.swipeToSkip
import com.lokal.music.nativeapp.ui.components.swipeToSkipInPlace
import com.lokal.music.nativeapp.ui.components.ResponsiveTrackArtwork
import com.lokal.music.nativeapp.ui.components.RotatingCd
import com.lokal.music.nativeapp.ui.components.TrackArtwork
import com.lokal.music.nativeapp.ui.theme.CalSansFontFamily
import com.lokal.music.nativeapp.ui.theme.DMMonoFontFamily
import com.lokal.music.nativeapp.ui.theme.LocalLokalPalette
import com.lokal.music.nativeapp.ui.theme.LocalReducedMotion
import com.lokal.music.nativeapp.ui.theme.LokalSpringEasing
import com.lokal.music.nativeapp.ui.theme.TabularNumStyle
import com.lokal.music.nativeapp.ui.theme.ambientColorForSeed
import kotlin.math.abs
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

private enum class RightStageMode {
    LYRICS, QUEUE, DSP, SIGNAL, OUTPUT, SLEEP, SHARE, INFO
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun NowPlayingFullSheet(
    state: LokalUiState,
    controller: PlayerController,
    isTablet: Boolean,
    isExpanded: Boolean = true,
    isSheetSettled: Boolean = true,
    initialPanel: String? = null,
    onConsumeInitialPanel: () -> Unit = {},
    onCollapse: () -> Unit,
    onDragDismissStart: () -> Unit = {},
    onDragDismissDelta: (Float) -> Unit = {},
    onDragDismissEnd: (Float) -> Unit = {},
    onNavigateToAlbum: (String) -> Unit,
    onNavigateToArtist: (String) -> Unit,
    onAddToPlaylist: (Track) -> Unit
) {
    val context = LocalContext.current
    val palette = LocalLokalPalette.current
    val reducedMotion = LocalReducedMotion.current
    val track = state.currentTrack

    val isCastActive = state.activeCastDevice != null
    val isRemoteActive = isCastActive || state.remoteState.connected || track?.isRemoteStream == true
    val activeDeviceLabel = when {
        state.activeCastDevice != null -> state.activeCastDevice.name
        state.remoteState.connected -> state.remoteState.deviceName.ifBlank { "Remote Desktop" }
        else -> state.activeOutputDeviceName
    }
    val activeDeviceIcon = when {
        state.activeCastDevice?.isSonos == true -> Icons.Default.Speaker
        isRemoteActive -> Icons.Default.Cast
        else -> when (state.activeOutputRouteType) {
            OutputRouteType.USB_DAC -> Icons.Default.Usb
            OutputRouteType.BLUETOOTH_SPEAKER -> Icons.Default.Speaker
            OutputRouteType.BLUETOOTH_HEADPHONES -> Icons.Default.Headphones
            OutputRouteType.WIRED_HEADPHONES -> Icons.Default.Headphones
            OutputRouteType.CAST_REMOTE -> Icons.Default.Cast
            OutputRouteType.SPEAKER -> Icons.Default.Speaker
        }
    }

    var rightMode by remember { mutableStateOf(RightStageMode.LYRICS) }
    var mobileOverlayOpen by remember { mutableStateOf(false) }
    var speedDialogOpen by remember { mutableStateOf(false) }
    var videoStageOpen by remember { mutableStateOf(false) }
    var videoFillMode by remember { mutableStateOf(false) }
    var streamedDownloadBusy by remember { mutableStateOf(false) }
    var wasPlayingBeforeVideo by remember { mutableStateOf(false) }
    var videoPosMs by remember(track?.id, videoStageOpen) { mutableLongStateOf(0L) }
    var videoDurMs by remember(track?.id, videoStageOpen) { mutableLongStateOf(0L) }
    var videoPlaying by remember(track?.id, videoStageOpen) { mutableStateOf(true) }
    var videoSeekRequest by remember(track?.id, videoStageOpen) { mutableStateOf<Pair<Long, Int>?>(null) }
    var videoPlayToggleNonce by remember(track?.id, videoStageOpen) { mutableIntStateOf(0) }
    var liveMotionFrame by remember(track?.id) { mutableStateOf<ImageBitmap?>(null) }
    var liveVideoFrame by remember(track?.id, videoStageOpen) { mutableStateOf<ImageBitmap?>(null) }
    var spaceModeOpen by remember { mutableStateOf(false) }
    val spaceProgress = remember { Animatable(0f) }
    var spaceCoverRect by remember { mutableStateOf(Rect.Zero) }
    LaunchedEffect(spaceModeOpen) {
        if (spaceModeOpen) {
            spaceProgress.animateTo(1f, tween(durationMillis = 620, easing = LinearEasing))
        } else {
            spaceProgress.animateTo(0f, tween(durationMillis = 500, easing = LinearEasing))
        }
    }
    var clearViewHidden by remember { mutableStateOf(false) }
    var moreMenuOpen by remember { mutableStateOf(false) }
    var appearanceSheetOpen by remember { mutableStateOf(false) }
    var lastNonZeroVol by remember { mutableFloatStateOf(0.85f) }

    LaunchedEffect(initialPanel) {
        when (initialPanel) {
            "queue" -> {
                rightMode = RightStageMode.QUEUE
                mobileOverlayOpen = true
                onConsumeInitialPanel()
            }
            "lyrics" -> {
                rightMode = RightStageMode.LYRICS
                mobileOverlayOpen = true
                onConsumeInitialPanel()
            }
            "video" -> {
                videoStageOpen = true
                onConsumeInitialPanel()
            }
        }
    }

    // Prefetch adjacent queue covers into RAM so cover swiping NEVER shows an empty frame.
    LaunchedEffect(state.currentIndex, state.queue) {
        val loader = Coil.imageLoader(context)
        val indices = listOf(
            state.currentIndex - 1,
            state.currentIndex,
            state.currentIndex + 1,
            state.currentIndex + 2
        )
        indices.mapNotNull { state.queue.getOrNull(it)?.artworkUri }
            .filter { it.isNotBlank() }
            .distinct()
            .forEach { uri ->
                loader.enqueue(
                    ImageRequest.Builder(context)
                        .data(uri)
                        .size(Size(1024, 1024))
                        .memoryCacheKey("$uri@full")
                        .diskCacheKey("$uri@full")
                        .build()
                )
            }
    }

    fun closeVideoStage() {
        if (videoStageOpen) {
            videoStageOpen = false
            controller.resumeAfterVideo(wasPlayingBeforeVideo)
            wasPlayingBeforeVideo = false
        }
    }
    val skipState = rememberSwipeToSkipState()
    val haptic = LocalHapticFeedback.current
    var likeBurstKind by remember { mutableIntStateOf(0) } // 0 none, 1 like, 2 unlike
    var likeBurstNonce by remember { mutableIntStateOf(0) }
    LaunchedEffect(likeBurstNonce) {
        if (likeBurstNonce > 0) {
            delay(1150)
            likeBurstKind = 0
        }
    }
    val likeFromArtwork = {
        state.currentTrack?.let { t ->
            likeBurstKind = if (!t.liked) 1 else 2
            likeBurstNonce++
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            controller.toggleLike(t.id)
        }
        Unit
    }
    val canSwipeNext = state.queue.size > 1 && (state.currentIndex < state.queue.lastIndex || state.repeatMode == RepeatMode.ALL)
    val canSwipePrev = state.queue.size > 1 && state.currentIndex > 0
    val swipeModifier = Modifier.swipeToSkip(
        state = skipState,
        onNext = { controller.nextTrack() },
        onPrevious = { controller.previousTrack() },
        onCommitted = { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove) },
        canNext = canSwipeNext,
        canPrevious = canSwipePrev
    )

    // Pre-warm adjacent cover bitmaps in Coil's memory cache so swiping never flashes a placeholder.
    LaunchedEffect(track?.id, state.currentIndex, state.queue.size) {
        skipState.onTrackChanged(track?.id)
        val prev = state.queue.getOrNull(state.currentIndex - 1)?.artworkUri
        val next = state.queue.getOrNull(state.currentIndex + 1)?.artworkUri
            ?: if (state.repeatMode == RepeatMode.ALL) state.queue.firstOrNull()?.artworkUri else null
        val loader = coil.Coil.imageLoader(context)
        listOfNotNull(prev, next).forEach { art ->
            loader.enqueue(
                coil.request.ImageRequest.Builder(context)
                    .data(art)
                    .size(Size(1024, 1024))
                    .memoryCacheKey("$art@full")
                    .diskCacheKey("$art@full")
                    .build()
            )
        }
    }

    // Full-bleed cover: no sliding screen, the artwork crossfades (Flutter behaviour).
    val inPlaceSwipeModifier = Modifier.swipeToSkipInPlace(
        canNext = canSwipeNext,
        canPrevious = canSwipePrev,
        onNext = { controller.nextTrack() },
        onPrevious = { controller.previousTrack() },
        onCommitted = { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
    )

    val lyricsPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            try {
                val text = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                if (!text.isNullOrBlank()) {
                    controller.importLocalLyrics(text, "Local File")
                    rightMode = RightStageMode.LYRICS
                    if (!isTablet) mobileOverlayOpen = true
                }
            } catch (_: Throwable) {
            }
        }
    }

    val hasSyncedLyrics = remember(state.lyricsDocument) {
        val doc = state.lyricsDocument
        doc != null && doc.synced && doc.lines.isNotEmpty()
    }
    val canShowVideo = track != null && state.musicVideosEnabled && !state.matchedMusicVideoId.isNullOrBlank()
    val motionDisabledForTrack = track != null && (
        state.renderingBudget == RenderingBudget.ULTRA ||
            controller.isMotionDisabledFor(track)
        )
    val effectiveArtworkStyle = state.playerArtworkStyle
    val isFullscreenCover = state.fullscreenCoverMode && !videoStageOpen && !spaceModeOpen && track != null

    LaunchedEffect(track?.id) {
        clearViewHidden = false
        if (videoStageOpen) {
            videoStageOpen = false
            wasPlayingBeforeVideo = false
        }
    }
    LaunchedEffect(hasSyncedLyrics) {
        if (!hasSyncedLyrics) spaceModeOpen = false
    }

    BackHandler(enabled = isExpanded) {
        when {
            spaceModeOpen -> spaceModeOpen = false
            appearanceSheetOpen -> appearanceSheetOpen = false
            moreMenuOpen -> moreMenuOpen = false
            videoStageOpen -> closeVideoStage()
            clearViewHidden -> clearViewHidden = false
            !isTablet && mobileOverlayOpen -> mobileOverlayOpen = false
            else -> onCollapse()
        }
    }

    fun openPanel(mode: RightStageMode) {
        closeVideoStage()
        spaceModeOpen = false
        if (!isTablet && mobileOverlayOpen && rightMode == mode) {
            mobileOverlayOpen = false
        } else {
            rightMode = mode
            if (!isTablet) mobileOverlayOpen = true
        }
        if (mode == RightStageMode.LYRICS && state.lyricsDocument == null && track != null) {
            controller.loadLyricsForTrack(track)
        }
    }

    fun toggleFullscreenCover() {
        clearViewHidden = false
        controller.setFullscreenCoverMode(!state.fullscreenCoverMode)
    }

    val targetAmbientColor = remember(track?.id, palette.accent) {
        ambientColorForSeed(track?.let { "${it.artist}:${it.album}" }, palette.accent)
    }
    val ambientColor by animateColorAsState(
        targetValue = targetAmbientColor,
        animationSpec = tween(durationMillis = 550),
        label = "playerAmbientColor"
    )

    val chromeAlpha by animateFloatAsState(
        targetValue = if (isFullscreenCover && clearViewHidden) 0f else 1f,
        animationSpec = tween(260),
        label = "clearViewChrome"
    )
    val effectiveChromeAlpha = chromeAlpha * (1f - EaseOutCubic.transform((spaceProgress.value / 0.68f).coerceIn(0f, 1f)))

    Box(
        modifier = Modifier
            .fillMaxSize()
            .sheetPullDown(
                enabled = !mobileOverlayOpen && !spaceModeOpen && !moreMenuOpen && !appearanceSheetOpen,
                onStart = onDragDismissStart,
                onDragDown = onDragDismissDelta,
                onEnd = onDragDismissEnd
            )
            .background(Color(0xFF0A090C))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) {
                if (isFullscreenCover && clearViewHidden) clearViewHidden = false
            }
    ) {
        // Fullscreen Cover Mode (1:1 Flutter FullBleedArtworkFrame + vertically mirrored reflection blur):
        // Keep MotionCoverVideo mounted once settled so pulling down pauses in <1ms instead of synchronously
        // calling ExoPlayer.release() on frame 1 of the slide-down gesture!
        val motionPlaybackActive = isSheetSettled && state.isPlaying && !mobileOverlayOpen && !moreMenuOpen && !appearanceSheetOpen
        val showFullscreenPoster = isFullscreenCover && !spaceModeOpen && !videoStageOpen
        var motionEverSettled by remember(track?.id) { mutableStateOf(false) }
        LaunchedEffect(isSheetSettled, track?.id) {
            if (isSheetSettled) {
                delay(320L)
                motionEverSettled = true
            }
        }
        LaunchedEffect(motionPlaybackActive, motionDisabledForTrack, track?.id) {
            if (!motionPlaybackActive || motionDisabledForTrack) {
                liveMotionFrame = null
            }
        }
        LaunchedEffect(videoStageOpen) {
            if (!videoStageOpen) {
                liveVideoFrame = null
            }
        }

        // Skip occluded AmbientMeshBackdrop when Fullscreen Cover covers the full screen (cuts blur passes in half!).
        if (!showFullscreenPoster) {
            AmbientMeshBackdrop(
                artworkUri = track?.artworkUri,
                seed = track?.album,
                renderingBudget = state.renderingBudget,
                animate = !reducedMotion && isSheetSettled
            )
            val dynamicBgFrame = if (videoStageOpen) liveVideoFrame else liveMotionFrame
            if (dynamicBgFrame != null && state.renderingBudget == RenderingBudget.FULL && !reducedMotion) {
                FastBlurredFrame(
                    frame = dynamicBgFrame,
                    radius = 7,
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            scaleX = 1.4f
                            scaleY = 1.4f
                            alpha = if (videoStageOpen) 0.72f else 0.62f
                        }
                )
            }
        }

        if (showFullscreenPoster && track != null) {
            val posterScale by animateFloatAsState(
                targetValue = if (motionPlaybackActive && !motionDisabledForTrack) 1.03f else 1.0f,
                animationSpec = tween(3200, easing = LokalSpringEasing),
                label = "fullscreenPosterScale"
            )
            val scrimAlpha by animateFloatAsState(
                targetValue = if (clearViewHidden) 0.14f else 1f,
                animationSpec = tween(420),
                label = "fullscreenScrim"
            )
            val submenuVeilAlpha by animateFloatAsState(
                targetValue = if (mobileOverlayOpen) 0.72f else 0f,
                animationSpec = tween(220),
                label = "fullscreenSubmenuVeil"
            )
            val posterFadeBrush = remember {
                val stops = Array(17) { i ->
                    val t = i / 16f
                    val smoother = t * t * t * (t * (t * 6f - 15f) + 10f)
                    (0.58f + 0.42f * t) to Color.Black.copy(alpha = 1f - smoother)
                }
                Brush.verticalGradient(0f to Color.Black, *stops)
            }
            val reflectionMaskBrush = remember {
                Brush.verticalGradient(
                    0.00f to Color.Transparent,
                    0.16f to Color.Black,
                    0.82f to Color.Black.copy(alpha = 0.92f),
                    1.00f to Color.Black.copy(alpha = 0.72f)
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .then(if (!mobileOverlayOpen) inPlaceSwipeModifier else Modifier)
                    .then(
                        if (!mobileOverlayOpen) {
                            Modifier.combinedClickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = { clearViewHidden = !clearViewHidden },
                                onDoubleClick = likeFromArtwork
                            )
                        } else {
                            Modifier
                        }
                    )
            ) {
                if (likeBurstKind != 0) {
                    LikeBurstOverlay(kind = likeBurstKind, nonce = likeBurstNonce, modifier = Modifier.fillMaxSize().zIndex(5f))
                }
                Crossfade(
                    targetState = track.artworkUri,
                    animationSpec = tween(durationMillis = 800),
                    label = "fullscreenPosterCrossfade",
                    modifier = Modifier.fillMaxSize()
                ) { uri ->
                    if (!uri.isNullOrBlank()) {
                        val glowRequest = remember(uri) {
                            ImageRequest.Builder(context)
                                .data(uri)
                                .size(Size(160, 160))
                                .crossfade(false)
                                .memoryCacheKey("fc_glow160:$uri")
                                .build()
                        }
                        val reflectRequest = remember(uri) {
                            ImageRequest.Builder(context)
                                .data(uri)
                                .size(Size(256, 256))
                                .crossfade(false)
                                .memoryCacheKey("fc_refl256:$uri")
                                .build()
                        }
                        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                            val statusTop = with(androidx.compose.ui.platform.LocalDensity.current) {
                                WindowInsets.statusBars.getTop(this).toDp()
                            }
                            val bannerHeight = minOf(maxHeight, maxWidth + statusTop + 56.dp)
                            val reflectionTop = (bannerHeight - 96.dp).coerceAtLeast(0.dp)
                            val reflectionHeight = (maxHeight - reflectionTop).coerceAtLeast(180.dp)

                            // Pre-blurred ambient base glow (follows live moving cover frames when available; 0 RenderEffect!)
                            val baseLiveFrame = liveMotionFrame
                            if (baseLiveFrame != null) {
                                FastBlurredFrame(
                                    frame = baseLiveFrame,
                                    radius = 8,
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .graphicsLayer { scaleX = 1.45f; scaleY = 1.45f; alpha = 0.68f }
                                )
                            } else {
                                FastBlurredArtwork(
                                    artworkUri = uri,
                                    radius = 8,
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .graphicsLayer { scaleX = 1.45f; scaleY = 1.45f; alpha = 0.65f }
                                )
                            }

                            // Vertically mirrored reflection blur projecting down behind controls (follows live moving cover!)
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopCenter)
                                    .padding(top = reflectionTop)
                                    .fillMaxWidth()
                                    .height(reflectionHeight)
                                    .clipToBounds()
                                    .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
                                    .drawWithContent {
                                        drawContent()
                                        drawRect(brush = reflectionMaskBrush, blendMode = BlendMode.DstIn)
                                    }
                            ) {
                                if (baseLiveFrame != null) {
                                    FastBlurredFrame(
                                        frame = baseLiveFrame,
                                        radius = 5,
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .graphicsLayer {
                                                scaleY = -1.16f
                                                scaleX = 1.12f
                                            }
                                    )
                                } else {
                                    FastBlurredArtwork(
                                        artworkUri = uri,
                                        radius = 5,
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .graphicsLayer {
                                                scaleY = -1.16f
                                                scaleX = 1.12f
                                            }
                                    )
                                }
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .background(
                                            Brush.verticalGradient(
                                                0.00f to Color.White.copy(alpha = 0.06f),
                                                0.45f to Color.White.copy(alpha = 0.02f),
                                                1.00f to Color.Transparent
                                            )
                                        )
                                )
                            }

                            // Top full-bleed square/banner artwork (with hoisted smootherStep gradient)
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopCenter)
                                    .fillMaxWidth()
                                    .height(bannerHeight)
                                    .clipToBounds()
                                    .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
                                    .drawWithContent {
                                        drawContent()
                                        drawRect(brush = posterFadeBrush, blendMode = BlendMode.DstIn)
                                    }
                            ) {
                                AsyncImage(
                                    model = uri,
                                    contentDescription = track.title,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .scale(posterScale)
                                )
                                val motion = if (state.bitPerfectVerified && !state.motionArtDuringBitPerfect) null else state.activeMotionCover
                                if (motionEverSettled && motion != null && state.motionCoversEnabled && !motionDisabledForTrack && state.renderingBudget == RenderingBudget.FULL && !motion.isSpotifyCanvas) {
                                    MotionCoverVideo(
                                        url = motion.verticalUrl ?: motion.url,
                                        playing = motionPlaybackActive,
                                        onLiveFrame = { liveMotionFrame = it },
                                        modifier = Modifier.fillMaxSize()
                                    )
                                }
                            }
                            // Spotify Canvas fills full vertical backdrop behind controls
                            val canvasMotion = if (state.bitPerfectVerified && !state.motionArtDuringBitPerfect) null else state.activeMotionCover
                            if (motionEverSettled && canvasMotion != null && canvasMotion.isSpotifyCanvas && state.motionCoversEnabled && !motionDisabledForTrack && state.renderingBudget == RenderingBudget.FULL) {
                                MotionCoverVideo(
                                    url = canvasMotion.verticalUrl ?: canvasMotion.url,
                                    playing = motionPlaybackActive,
                                    onLiveFrame = { liveMotionFrame = it },
                                    modifier = Modifier.fillMaxSize()
                                )
                            }
                        }
                    }
                }
                // Adaptive subtle readability scrim over lower controls (keeps glass/controls legible)
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .alpha(scrimAlpha)
                        .background(
                            Brush.verticalGradient(
                                0.00f to Color(0xFF060609).copy(alpha = 0.28f),
                                0.14f to Color.Transparent,
                                0.48f to Color.Transparent,
                                0.62f to Color(0xFF060609).copy(alpha = 0.34f),
                                0.84f to Color(0xFF060609).copy(alpha = 0.56f),
                                1.00f to Color(0xFF060609).copy(alpha = 0.72f)
                            )
                        )
                )
                if (submenuVeilAlpha > 0.001f) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color(0xFF060609).copy(alpha = submenuVeilAlpha))
                    )
                }
            }
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            // Centered header: Minimize left · Device playing name pill dead-center · More (•••) right (Cast lives under •••)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp)
                    .padding(horizontal = 16.dp)
                    .alpha(effectiveChromeAlpha)
            ) {
                Box(modifier = Modifier.align(Alignment.CenterStart)) {
                    PlayerHeaderCircleButton(
                        icon = Icons.Default.KeyboardArrowDown,
                        contentDescription = "Minimize player",
                        iconSize = 24.dp,
                        onClick = onCollapse
                    )
                }

                Box(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(horizontal = 56.dp)
                        .widthIn(max = 220.dp)
                        .heightIn(min = 38.dp)
                        .clip(RoundedCornerShape(50))
                        .background(Color.White.copy(alpha = 0.12f))
                        .border(0.75.dp, Color.White.copy(alpha = 0.21f), RoundedCornerShape(50))
                        .clickable { openPanel(RightStageMode.OUTPUT) }
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(7.dp)
                    ) {
                        Icon(
                            imageVector = activeDeviceIcon,
                            contentDescription = activeDeviceLabel,
                            tint = if (isRemoteActive) palette.accent else Color.White,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = activeDeviceLabel,
                            fontFamily = CalSansFontFamily,
                            fontSize = LokalType.Body,
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Box(modifier = Modifier.align(Alignment.CenterEnd)) {
                    PlayerHeaderCircleButton(
                        icon = Icons.Default.MoreHoriz,
                        contentDescription = "More options",
                        iconSize = 20.dp,
                        onClick = {
                            appearanceSheetOpen = false
                            moreMenuOpen = true
                        }
                    )
                }
            }

            // MAIN STAGE (Tablet Split-Stage · Mobile Single Viewport)
            if (track == null) {
                Box(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    contentAlignment = Alignment.Center
                ) {
                    Text("No track playing", color = Color.White.copy(alpha = 0.65f))
                }
            } else {
                val stageHPad = if (isTablet) 32.dp else 20.dp
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .alpha(effectiveChromeAlpha),
                    contentAlignment = if (isFullscreenCover) Alignment.BottomCenter else Alignment.Center
                ) {
                    val leftStageContent: @Composable (Modifier) -> Unit = { stageModifier ->
                            Column(
                                modifier = stageModifier,
                                verticalArrangement = if (isFullscreenCover) Arrangement.spacedBy(12.dp) else Arrangement.SpaceBetween,
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                // Artwork Stage (Hidden in Fullscreen Cover Mode because full-bleed poster IS the stage)
                                if (!isFullscreenCover) {
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .fillMaxWidth()
                                            .then(if (videoStageOpen && canShowVideo) Modifier else Modifier.padding(vertical = 8.dp)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        if (videoStageOpen && canShowVideo && state.matchedMusicVideoId != null) {
                                            VideoStageBox(
                                                videoId = state.matchedMusicVideoId,
                                                title = track.title,
                                                fallbackArtUri = track.artworkUri,
                                                fillMode = videoFillMode,
                                                seekRequest = videoSeekRequest,
                                                playToggleNonce = videoPlayToggleNonce,
                                                onClockUpdate = { pos, dur, playing ->
                                                    videoPosMs = pos
                                                    videoDurMs = dur
                                                    videoPlaying = playing
                                                },
                                                onToggleFill = { videoFillMode = !videoFillMode },
                                                onClose = { closeVideoStage() },
                                                onLiveFrame = { liveVideoFrame = it }
                                            )
                                        } else {
                                            // Native Jetpack Compose HorizontalPager: each song in the queue is its own real page
                                            // (beyondViewportPageCount = 1 keeps adjacent covers GPU-resident -> 120fps zero-jank swiping,
                                            // zero snap-back, zero stale-cover ghosting, supports rapid multi-swipes!).
                                            val queuePages = remember(state.queue, track.id) {
                                                if (state.queue.isNotEmpty()) state.queue else listOf(track)
                                            }
                                            val safeIdx = state.currentIndex.coerceIn(0, (queuePages.size - 1).coerceAtLeast(0))
                                            val queueIdentity = remember(queuePages) { (queuePages.firstOrNull()?.id ?: "") to queuePages.size }
                                            val pagerState = rememberPagerState(
                                                initialPage = safeIdx,
                                                pageCount = { queuePages.size }
                                            )
                                            var userInitiatedDrag by remember(queueIdentity) { mutableStateOf(false) }
                                            LaunchedEffect(pagerState) {
                                                pagerState.interactionSource.interactions.collect { interaction ->
                                                    if (interaction is DragInteraction.Start) {
                                                        userInitiatedDrag = true
                                                    }
                                                }
                                            }
                                            LaunchedEffect(safeIdx, queueIdentity) {
                                                if (!userInitiatedDrag && pagerState.currentPage != safeIdx) {
                                                    if (abs(pagerState.currentPage - safeIdx) <= 2) {
                                                        pagerState.animateScrollToPage(safeIdx)
                                                    } else {
                                                        pagerState.scrollToPage(safeIdx)
                                                    }
                                                }
                                            }
                                            LaunchedEffect(pagerState.settledPage, pagerState.isScrollInProgress, userInitiatedDrag) {
                                                if (userInitiatedDrag && !pagerState.isScrollInProgress) {
                                                    userInitiatedDrag = false
                                                    if (pagerState.settledPage != safeIdx &&
                                                        pagerState.settledPage in queuePages.indices
                                                    ) {
                                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                        controller.jumpToQueueIndex(pagerState.settledPage)
                                                    }
                                                }
                                            }
                                            val coverScale by animateFloatAsState(
                                                targetValue = if (state.isPlaying) 1.0f else 0.94f,
                                                animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessLow),
                                                label = "coverScale"
                                            )

                                            HorizontalPager(
                                                state = pagerState,
                                                beyondViewportPageCount = 1,
                                                pageSpacing = 18.dp,
                                                modifier = Modifier
                                                    .fillMaxHeight(0.92f)
                                                    .fillMaxWidth()
                                            ) { pageIdx ->
                                                val pageTrack = queuePages.getOrNull(pageIdx) ?: track
                                                val isActivePage = pageTrack.id == track.id
                                                val pageOffset = ((pagerState.currentPage - pageIdx) + pagerState.currentPageOffsetFraction)
                                                    .let { abs(it).coerceIn(0f, 1f) }
                                                val depthScale = (1f - 0.06f * pageOffset) * if (isActivePage) coverScale else 0.96f
                                                val depthAlpha = 1f - 0.22f * pageOffset

                                                Box(
                                                    modifier = Modifier.fillMaxSize(),
                                                    contentAlignment = Alignment.Center
                                                ) {
                                                    val squareMotion = if (state.bitPerfectVerified && !state.motionArtDuringBitPerfect) null else state.activeMotionCover
                                                    val trackHasMotion = isActivePage && squareMotion != null &&
                                                        state.motionCoversEnabled && !motionDisabledForTrack && state.renderingBudget == RenderingBudget.FULL
                                                    val hasActivePageMotion = motionEverSettled && trackHasMotion && !pagerState.isScrollInProgress

                                                    if (effectiveArtworkStyle == PlayerArtworkStyle.ROTATING_CD) {
                                                        Box(
                                                            modifier = Modifier
                                                                .fillMaxHeight()
                                                                .aspectRatio(1f)
                                                                .widthIn(max = 316.dp)
                                                                .graphicsLayer {
                                                                    scaleX = depthScale
                                                                    scaleY = depthScale
                                                                    alpha = depthAlpha
                                                                }
                                                                .combinedClickable(
                                                                    interactionSource = remember { MutableInteractionSource() },
                                                                    indication = null,
                                                                    onClick = {},
                                                                    onDoubleClick = likeFromArtwork
                                                                ),
                                                            contentAlignment = Alignment.Center
                                                        ) {
                                                            RotatingCd(
                                                                spinning = isSheetSettled && isActivePage && state.isPlaying && !trackHasMotion && !pagerState.isScrollInProgress && state.renderingBudget != RenderingBudget.ULTRA,
                                                                holeColor = Color(0xFF0A090C),
                                                                shadowColor = ambientColor,
                                                                resetRotation = trackHasMotion,
                                                                modifier = Modifier.fillMaxSize()
                                                            ) {
                                                                ResponsiveTrackArtwork(
                                                                    artworkUri = pageTrack.artworkUri,
                                                                    cornerRadius = 0.dp,
                                                                    seed = "${pageTrack.artist}:${pageTrack.album}",
                                                                    showBorder = false,
                                                                    modifier = Modifier.fillMaxSize()
                                                                )
                                                                if (hasActivePageMotion && squareMotion != null) {
                                                                    MotionCoverVideo(
                                                                        url = squareMotion.url,
                                                                        playing = motionPlaybackActive,
                                                                        onLiveFrame = { liveMotionFrame = it },
                                                                        modifier = Modifier.fillMaxSize().clip(CircleShape)
                                                                    )
                                                                }
                                                            }
                                                        }
                                                    } else {
                                                        Box(
                                                            modifier = Modifier
                                                                .fillMaxHeight()
                                                                .aspectRatio(1f)
                                                                .widthIn(max = 344.dp)
                                                                .onGloballyPositioned { coords ->
                                                                    if (isActivePage) spaceCoverRect = coords.boundsInRoot()
                                                                }
                                                                .graphicsLayer {
                                                                    scaleX = depthScale
                                                                    scaleY = depthScale
                                                                    alpha = depthAlpha
                                                                }
                                                                .shadow(
                                                                    elevation = if (isActivePage && state.isPlaying) 28.dp else 14.dp,
                                                                    shape = RoundedCornerShape(LokalRadius.Lg),
                                                                    ambientColor = ambientColor,
                                                                    spotColor = Color.Black.copy(alpha = 0.65f)
                                                                )
                                                                .clip(RoundedCornerShape(LokalRadius.Lg))
                                                                .combinedClickable(
                                                                    interactionSource = remember { MutableInteractionSource() },
                                                                    indication = null,
                                                                    onClick = {},
                                                                    onDoubleClick = likeFromArtwork
                                                                )
                                                        ) {
                                                            if (isActivePage && likeBurstKind != 0) {
                                                            LikeBurstOverlay(kind = likeBurstKind, nonce = likeBurstNonce, modifier = Modifier.fillMaxSize().zIndex(2f))
                                                        }
                                                        ResponsiveTrackArtwork(
                                                                artworkUri = pageTrack.artworkUri,
                                                                cornerRadius = LokalRadius.Lg,
                                                                seed = "${pageTrack.artist}:${pageTrack.album}",
                                                                showBorder = true,
                                                                modifier = Modifier.fillMaxSize()
                                                            )
                                                            if (hasActivePageMotion && squareMotion != null) {
                                                                MotionCoverVideo(
                                                                    url = squareMotion.url,
                                                                    playing = motionPlaybackActive,
                                                                    onLiveFrame = { liveMotionFrame = it },
                                                                    modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(LokalRadius.Lg))
                                                                )
                                                            }
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }

                                // Track Identity Row
                                Column(
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = stageHPad),
                                    verticalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                                            Text(
                                                text = track.title,
                                                fontFamily = CalSansFontFamily,
                                                fontSize = LokalType.Display,
                                                lineHeight = 29.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                color = Color.White,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(6.dp))
                                                    .clickable {
                                                        if (track.album.isNotBlank()) {
                                                            onNavigateToAlbum(track.album)
                                                        } else {
                                                            Toast.makeText(context, "No album info for this song", Toast.LENGTH_SHORT).show()
                                                        }
                                                    }
                                            )
                                            Spacer(Modifier.height(3.dp))
                                            val artistCredits = remember(track.artist) {
                                                splitArtistCredits(track.artist).ifEmpty { listOf(track.artist) }
                                            }
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                Row(
                                                    modifier = Modifier
                                                        .weight(1f, fill = false)
                                                        .horizontalScroll(rememberScrollState()),
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    artistCredits.forEachIndexed { idx, singleArtist ->
                                                        if (idx > 0) {
                                                            Text(
                                                                text = ", ",
                                                                fontSize = LokalType.BodyLarge,
                                                                color = Color.White.copy(alpha = 0.58f)
                                                            )
                                                        }
                                                        Text(
                                                            text = singleArtist,
                                                            fontSize = LokalType.BodyLarge,
                                                            color = Color.White.copy(alpha = 0.78f),
                                                            maxLines = 1,
                                                            modifier = Modifier
                                                                .clip(RoundedCornerShape(4.dp))
                                                                .clickable { onNavigateToArtist(singleArtist) }
                                                                .padding(vertical = 2.dp)
                                                        )
                                                    }
                                                }
                                                Text(" · ", color = Color.White.copy(alpha = 0.45f), fontSize = LokalType.BodyLarge)
                                                if (videoStageOpen) {
                                                    Text(
                                                        text = "VIDEO",
                                                        fontFamily = DMMonoFontFamily,
                                                        fontSize = LokalType.Micro,
                                                        fontWeight = FontWeight.Bold,
                                                        letterSpacing = 0.6.sp,
                                                        color = Color.White.copy(alpha = 0.85f)
                                                    )
                                                } else {
                                                    Box(
                                                        modifier = Modifier
                                                            .clip(RoundedCornerShape(5.dp))
                                                            .border(
                                                                0.75.dp,
                                                                if (track.hasAtmos) palette.accent.copy(alpha = 0.7f) else Color.White.copy(alpha = 0.35f),
                                                                RoundedCornerShape(5.dp)
                                                            )
                                                            .clickable { openPanel(RightStageMode.SIGNAL) }
                                                            .padding(horizontal = 6.dp, vertical = 2.dp)
                                                    ) {
                                                        Text(
                                                            text = if (track.hasAtmos) "DOLBY ATMOS" else formatTrackSpec(track),
                                                            fontFamily = DMMonoFontFamily,
                                                            fontSize = LokalType.Micro,
                                                            fontWeight = FontWeight.SemiBold,
                                                            color = if (track.hasAtmos) palette.accent else Color.White.copy(alpha = 0.88f),
                                                            maxLines = 1
                                                        )
                                                    }
                                                }
                                            }
                                        }

                                        Box(
                                            modifier = Modifier
                                                .size(40.dp)
                                                .clip(CircleShape)
                                                .background(Color.White.copy(alpha = 0.09f))
                                                .border(1.dp, Color.White.copy(alpha = 0.12f), CircleShape)
                                                .clickable {
                                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                    speedDialogOpen = true
                                                },
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.Speed,
                                                contentDescription = "Playback speed",
                                                tint = palette.accent,
                                                modifier = Modifier.size(20.dp)
                                            )
                                        }
                                        if (speedDialogOpen) {
                                            Dialog(onDismissRequest = { speedDialogOpen = false }) {
                                                Surface(
                                                    shape = RoundedCornerShape(LokalRadius.Xl),
                                                    color = palette.surfaceElevated,
                                                    tonalElevation = 8.dp
                                                ) {
                                                    Column(
                                                        modifier = Modifier
                                                            .fillMaxWidth()
                                                            .padding(20.dp),
                                                        verticalArrangement = Arrangement.spacedBy(14.dp)
                                                    ) {
                                                        Text(
                                                            "Playback Speed",
                                                            fontFamily = CalSansFontFamily,
                                                            fontSize = LokalType.TitleLarge,
                                                            fontWeight = FontWeight.Bold,
                                                            color = palette.textPrimary
                                                        )
                                                        Text(
                                                            "${"%.2f".format(state.playbackSpeed)}×",
                                                            fontFamily = DMMonoFontFamily,
                                                            fontSize = LokalType.TitleLarge,
                                                            color = palette.accent,
                                                            modifier = Modifier.align(Alignment.CenterHorizontally)
                                                        )
                                                        Slider(
                                                            value = state.playbackSpeed,
                                                            onValueChange = { controller.setPlaybackSpeed(it) },
                                                            valueRange = 0.5f..2f,
                                                            steps = 149,
                                                            colors = SliderDefaults.colors(
                                                                thumbColor = palette.accent,
                                                                activeTrackColor = palette.accent,
                                                                inactiveTrackColor = palette.border2
                                                            )
                                                        )
                                                        Row(
                                                            modifier = Modifier.fillMaxWidth(),
                                                            horizontalArrangement = Arrangement.SpaceBetween
                                                        ) {
                                                            Text("0.50×", fontFamily = DMMonoFontFamily, fontSize = LokalType.Caption, color = palette.textMuted)
                                                            Text("2.00×", fontFamily = DMMonoFontFamily, fontSize = LokalType.Caption, color = palette.textMuted)
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }

                                    // Clean Scrubber (drives Music Video clock directly when Video stage is active, 1:1 Flutter!)
                                    val videoClockActive = videoStageOpen && videoDurMs > 0L
                                    PlayerTimeline(
                                        state = state,
                                        controller = controller,
                                        track = track,
                                        overridePositionMs = if (videoClockActive) videoPosMs else null,
                                        overrideDurationMs = if (videoClockActive) videoDurMs else null,
                                        onSeek = { targetMs ->
                                            if (videoClockActive) {
                                                videoPosMs = targetMs
                                                videoSeekRequest = targetMs to ((videoSeekRequest?.second ?: 0) + 1)
                                            } else {
                                                controller.seekTo(targetMs)
                                            }
                                        }
                                    )

                                    // Sculpted 3-Pad Morphing Transport + Shuffle / Repeat (drives Music Video play/pause in video mode!)
                                    SculptedTransportRow(
                                        state = state,
                                        controller = controller,
                                        overrideIsPlaying = if (videoStageOpen) videoPlaying else null,
                                        onOverridePlayPause = if (videoStageOpen) {
                                            { videoPlayToggleNonce += 1 }
                                        } else null
                                    )

                                    // Slimmer, manageable unboxed volume bar (1:1 Flutter _buildOptionsStrip cues)
                                    CompactVolumeBar(
                                        volume = state.volume,
                                        onVolumeChange = { v ->
                                            if (v > 0.01f) lastNonZeroVol = v
                                            controller.setVolume(v)
                                        },
                                        onToggleMute = {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            if (state.volume > 0.01f) {
                                                lastNonZeroVol = state.volume
                                                controller.setVolume(0f)
                                            } else {
                                                controller.setVolume(lastNonZeroVol.coerceAtLeast(0.5f))
                                            }
                                        }
                                    )

                                    Spacer(Modifier.height(4.dp))
                                }
                            }
                    }

                    val rightStageContent: @Composable (Modifier) -> Unit = { stageModifier ->
                            Column(
                                modifier = stageModifier.padding(horizontal = stageHPad, vertical = 8.dp)
                            ) {
                                if (!isTablet) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(bottom = 10.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                                            modifier = Modifier
                                                .weight(1f)
                                                .clip(RoundedCornerShape(LokalRadius.Md))
                                                .clickable { mobileOverlayOpen = false }
                                        ) {
                                            TrackArtwork(
                                                artworkUri = track.artworkUri,
                                                size = 36.dp,
                                                cornerRadius = 7.dp,
                                                seed = "${track.artist}:${track.album}"
                                            )
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(track.title, fontSize = LokalType.BodyLarge, fontWeight = FontWeight.SemiBold, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                Text(track.artist, fontSize = LokalType.Small, color = Color.White.copy(alpha = 0.62f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            }
                                        }
                                        Spacer(Modifier.width(8.dp))
                                        Box(
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(50))
                                                .background(Color.White.copy(alpha = 0.14f))
                                                .clickable { mobileOverlayOpen = false }
                                                .padding(horizontal = 13.dp, vertical = 6.dp)
                                        ) {
                                            Text("Player", fontSize = LokalType.Small, fontWeight = FontWeight.Medium, color = Color.White)
                                        }
                                    }
                                    HorizontalDivider(color = Color.White.copy(alpha = 0.12f))
                                    Spacer(Modifier.height(10.dp))
                                }

                                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                                    AnimatedContent(
                                        targetState = rightMode,
                                        transitionSpec = {
                                            (fadeIn(tween(240, easing = LokalSpringEasing)) +
                                                slideInVertically(tween(240, easing = LokalSpringEasing)) { it / 28 }) togetherWith
                                                (fadeOut(tween(180)) + slideOutVertically(tween(180)) { -it / 36 })
                                        },
                                        label = "rightStagePanelTransition"
                                    ) { mode ->
                                        when (mode) {
                                            RightStageMode.LYRICS -> LyricsStagePanel(
                                                state = state,
                                                controller = controller,
                                                hasSyncedLyrics = hasSyncedLyrics,
                                                onOpenSpace = { spaceModeOpen = true },
                                                onImportLyrics = { lyricsPicker.launch(arrayOf("text/*", "*/*")) }
                                            )
                                            RightStageMode.QUEUE -> QueueStagePanel(state = state, controller = controller)
                                            RightStageMode.DSP -> EqStagePanel(state = state, controller = controller)
                                            RightStageMode.SIGNAL -> SignalStagePanel(verdict = state.signalPath)
                                            RightStageMode.OUTPUT -> OutputStagePanel(
                                                state = state,
                                                controller = controller
                                            )
                                            RightStageMode.SLEEP -> SleepAndSpeedStagePanel(
                                                state = state,
                                                controller = controller
                                            )
                                            RightStageMode.INFO -> TrackInfoStagePanel(
                                                track = track,
                                                onOpenSignalPath = { openPanel(RightStageMode.SIGNAL) }
                                            )
                                            RightStageMode.SHARE -> ShareStudioStagePanel(track = track, state = state, controller = controller)
                                        }
                                    }
                                }
                            }
                    }

                    if (!isTablet) {
                        AnimatedContent(
                            targetState = mobileOverlayOpen,
                            transitionSpec = {
                                if (targetState) {
                                    (fadeIn(tween(260, easing = LokalSpringEasing)) +
                                        slideInVertically(tween(300, easing = LokalSpringEasing)) { it / 16 }) togetherWith
                                        (fadeOut(tween(180)) + scaleOut(tween(220), targetScale = 0.96f))
                                } else {
                                    (fadeIn(tween(260, easing = LokalSpringEasing)) +
                                        scaleIn(tween(280, easing = LokalSpringEasing), initialScale = 0.96f)) togetherWith
                                        (fadeOut(tween(180)) + slideOutVertically(tween(220)) { it / 16 })
                                }
                            },
                            label = "mobilePlayerStageTransition",
                            modifier = Modifier.fillMaxSize().widthIn(max = 1200.dp)
                        ) { overlayOpen ->
                            Box(
                                modifier = Modifier.fillMaxSize(),
                                contentAlignment = if (!overlayOpen && isFullscreenCover) Alignment.BottomCenter else Alignment.Center
                            ) {
                                if (overlayOpen) {
                                    rightStageContent(Modifier.fillMaxSize())
                                } else {
                                    leftStageContent(
                                        when {
                                            isFullscreenCover -> Modifier.widthIn(max = 520.dp).fillMaxWidth().padding(bottom = 8.dp)
                                            videoStageOpen -> Modifier.fillMaxSize()
                                            else -> Modifier.fillMaxSize().widthIn(max = 450.dp)
                                        }
                                    )
                                }
                            }
                        }
                    } else {
                        Row(
                            modifier = Modifier
                                .fillMaxSize()
                                .widthIn(max = 1200.dp),
                            horizontalArrangement = if (isTablet && !isFullscreenCover) Arrangement.spacedBy(36.dp) else Arrangement.Center,
                            verticalAlignment = if (isFullscreenCover && !mobileOverlayOpen) Alignment.Bottom else Alignment.CenterVertically
                        ) {
                            leftStageContent(
                                if (isFullscreenCover && !mobileOverlayOpen) Modifier.widthIn(max = 520.dp).fillMaxWidth().padding(bottom = 8.dp)
                                else Modifier.weight(0.46f).widthIn(max = 430.dp)
                            )
                            if (!isFullscreenCover || mobileOverlayOpen) {
                                rightStageContent(Modifier.weight(0.54f).fillMaxHeight())
                            }
                        }
                    }
                }
            }

            // Exact first 4 footer pills: Queue · Lyrics · Space · Share (Output removed — lives in centered top pill)
            val sleepLabel = state.sleepTimerRemainingSec?.let { "${(it + 59) / 60}m" } ?: "Sleep"
            val panelActive = isTablet || mobileOverlayOpen
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp)
                    .alpha(effectiveChromeAlpha)
            ) {
                val chipWidth = ((maxWidth - 24.dp) / 4f).coerceAtLeast(68.dp)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    FooterPillChip(
                        icon = Icons.AutoMirrored.Filled.QueueMusic,
                        label = "Queue",
                        active = !videoStageOpen && panelActive && rightMode == RightStageMode.QUEUE,
                        modifier = Modifier.width(chipWidth),
                        onClick = { openPanel(RightStageMode.QUEUE) }
                    )
                    FooterPillChip(
                        icon = Icons.Default.Lyrics,
                        label = "Lyrics",
                        active = !videoStageOpen && panelActive && rightMode == RightStageMode.LYRICS,
                        modifier = Modifier.width(chipWidth),
                        onClick = { openPanel(RightStageMode.LYRICS) }
                    )
                    if (hasSyncedLyrics || state.lyricsLoading) {
                        FooterPillChip(
                            icon = Icons.Default.OpenInFull,
                            label = "Space",
                            active = spaceModeOpen,
                            modifier = Modifier.width(chipWidth),
                            onClick = {
                                closeVideoStage()
                                spaceModeOpen = true
                                if (state.lyricsDocument == null && track != null) {
                                    controller.loadLyricsForTrack(track)
                                }
                            }
                        )
                    }
                    FooterPillChip(
                        icon = Icons.Default.Share,
                        label = "Share",
                        active = !videoStageOpen && panelActive && rightMode == RightStageMode.SHARE,
                        modifier = Modifier.width(chipWidth),
                        onClick = { openPanel(RightStageMode.SHARE) }
                    )
                    if (canShowVideo || videoStageOpen) {
                        FooterPillChip(
                            icon = if (videoStageOpen) Icons.Default.Album else Icons.Default.Videocam,
                            label = if (videoStageOpen) "Audio" else "Video",
                            active = videoStageOpen,
                            modifier = Modifier.width(chipWidth),
                            onClick = {
                                if (videoStageOpen) {
                                    closeVideoStage()
                                } else {
                                    mobileOverlayOpen = false
                                    wasPlayingBeforeVideo = controller.pauseForVideo()
                                    videoStageOpen = true
                                }
                            }
                        )
                    }
                    if (track != null && state.motionCoversEnabled && (state.activeMotionCover != null || controller.isMotionDisabledFor(track))) {
                        val disabledNow = controller.isMotionDisabledFor(track)
                        FooterPillChip(
                            icon = if (disabledNow) Icons.Default.MotionPhotosOff else Icons.Default.MotionPhotosOn,
                            label = if (disabledNow) "Static" else "Cover",
                            active = !disabledNow,
                            modifier = Modifier.width(chipWidth),
                            onClick = { controller.togglePerSongMotion(track.id) }
                        )
                    }
                    FooterPillChip(
                        icon = Icons.Default.Bedtime,
                        label = sleepLabel,
                        active = !videoStageOpen && panelActive && rightMode == RightStageMode.SLEEP,
                        modifier = Modifier.width(chipWidth),
                        onClick = { openPanel(RightStageMode.SLEEP) }
                    )
                    FooterPillChip(
                        icon = Icons.Default.Tune,
                        label = if (state.eqEnabled) "EQ*" else "EQ",
                        active = !videoStageOpen && panelActive && rightMode == RightStageMode.DSP,
                        modifier = Modifier.width(chipWidth),
                        onClick = { openPanel(RightStageMode.DSP) }
                    )
                }
            }
        }

        // Flutter 1:1 SpaceCoverBloomReveal transition (620ms enter / 500ms exit)
        // Outward bloom cutout + expanding 1.5dp white specular glint + delayed subtitle reveal
        val sp = spaceProgress.value
        if ((sp > 0.001f || spaceModeOpen) && track != null) {
            val bloomT = EaseInOutCubic.transform(sp.coerceIn(0f, 1f))
            val subtitleAlpha = EaseInOutCubic.transform(((sp - 0.44f) / 0.41f).coerceIn(0f, 1f))
            val coverCornerPx = with(androidx.compose.ui.platform.LocalDensity.current) {
                (if (isFullscreenCover) 0.dp else LokalRadius.Lg).toPx()
            }
            Box(modifier = Modifier.fillMaxSize()) {
                // Outward expanding Space canvas clipped to interpolated bloom RRect
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            alpha = (sp / 0.25f).coerceIn(0f, 1f)
                            clip = true
                            shape = object : androidx.compose.ui.graphics.Shape {
                                override fun createOutline(
                                    size: androidx.compose.ui.geometry.Size,
                                    layoutDirection: androidx.compose.ui.unit.LayoutDirection,
                                    density: androidx.compose.ui.unit.Density
                                ): androidx.compose.ui.graphics.Outline {
                                    val src = if (spaceCoverRect != Rect.Zero && !isFullscreenCover) {
                                        spaceCoverRect.inflate(4f)
                                    } else {
                                        Rect(0f, 0f, size.width, size.height * 0.62f)
                                    }
                                    val dst = Rect(-size.width * 0.04f, -size.height * 0.04f, size.width * 1.04f, size.height * 1.04f)
                                    val cur = Rect(
                                        left = src.left + (dst.left - src.left) * bloomT,
                                        top = src.top + (dst.top - src.top) * bloomT,
                                        right = src.right + (dst.right - src.right) * bloomT,
                                        bottom = src.bottom + (dst.bottom - src.bottom) * bloomT
                                    )
                                    val cr = coverCornerPx * (1f - bloomT)
                                    return androidx.compose.ui.graphics.Outline.Rounded(
                                        androidx.compose.ui.geometry.RoundRect(cur, CornerRadius(cr, cr))
                                    )
                                }
                            }
                        }
                ) {
                    SpaceModeOverlay(
                        state = state,
                        controller = controller,
                        contentAlpha = subtitleAlpha,
                        onExit = { spaceModeOpen = false }
                    )
                }

                // Expanding 1.5dp white specular glint stroke (p in 0.005..0.75)
                if (sp in 0.005f..0.75f) {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val src = if (spaceCoverRect != Rect.Zero && !isFullscreenCover) {
                            spaceCoverRect.inflate(4f)
                        } else {
                            Rect(0f, 0f, size.width, size.height * 0.62f)
                        }
                        val dst = Rect(-size.width * 0.04f, -size.height * 0.04f, size.width * 1.04f, size.height * 1.04f)
                        val cur = Rect(
                            left = src.left + (dst.left - src.left) * bloomT,
                            top = src.top + (dst.top - src.top) * bloomT,
                            right = src.right + (dst.right - src.right) * bloomT,
                            bottom = src.bottom + (dst.bottom - src.bottom) * bloomT
                        )
                        val cr = coverCornerPx * (1f - bloomT)
                        val glintAlpha = (0.095f * sin(PI * (sp / 0.75))).toFloat().coerceIn(0f, 0.14f)
                        drawRoundRect(
                            color = Color.White.copy(alpha = glintAlpha),
                            topLeft = Offset(cur.left, cur.top),
                            size = androidx.compose.ui.geometry.Size(cur.width, cur.height),
                            cornerRadius = CornerRadius(cr, cr),
                            style = Stroke(width = 1.5.dp.toPx())
                        )
                    }
                }
            }
        }
    }

    // 1:1 Flutter FULL PLAYER 3-DOTS MENU (`SongActionsBottomSheet(nowPlaying: true, hideMediaActions: true)`)
    if (moreMenuOpen && track != null) {
        val isLocalFile = !track.isRemoteStream && !track.uri.startsWith("http", ignoreCase = true)
        ModalBottomSheet(
            onDismissRequest = { moreMenuOpen = false },
            containerColor = palette.surfaceCard,
            dragHandle = { BottomSheetDefaults.DragHandle(color = Color.White.copy(alpha = 0.24f)) }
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
                    modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    TrackArtwork(artworkUri = track.artworkUri, size = 52.dp, cornerRadius = 8.dp, seed = track.album)
                    Column(modifier = Modifier.weight(1f)) {
                        Text(track.title, fontSize = 16.sp, fontWeight = FontWeight.Bold, color = palette.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("${track.artist} · ${track.album}", fontSize = 13.sp, color = palette.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                HorizontalDivider(color = palette.border)
                Spacer(Modifier.height(4.dp))

                if (isLocalFile && state.remoteState.connected) {
                    MoreMenuItem(Icons.Default.Send, "Send to desktop") {
                        controller.handoffPushToDesktop()
                        moreMenuOpen = false
                    }
                }
                if (track.isRemoteStream) {
                    MoreMenuItem(
                        icon = Icons.Default.Download,
                        label = if (streamedDownloadBusy) "Downloading…" else "Download to Music"
                    ) {
                        if (streamedDownloadBusy) return@MoreMenuItem
                        streamedDownloadBusy = true
                        controller.downloadTrackToMusic(track) { result ->
                            streamedDownloadBusy = false
                            val message = result.fold(
                                onSuccess = { path -> "Downloaded to $path" },
                                onFailure = { error -> error.message ?: "Download failed" }
                            )
                            Toast.makeText(context, message, Toast.LENGTH_LONG).show()
                        }
                    }
                }
                MoreMenuItem(Icons.Default.Radio, "Start radio") {
                    controller.startRadioFromTrack(track)
                    moreMenuOpen = false
                }
                MoreMenuItem(
                    icon = if (track.liked) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                    label = if (track.liked) "Unlike" else "Like",
                    iconTint = if (track.liked) palette.accent else null
                ) {
                    controller.toggleLike(track.id)
                    moreMenuOpen = false
                }
                MoreMenuItem(Icons.Default.PlaylistAdd, "Add to a playlist") {
                    moreMenuOpen = false
                    onAddToPlaylist(track)
                }
                if (isLocalFile) {
                    MoreMenuItem(Icons.Default.Share, "Share") {
                        moreMenuOpen = false
                        try {
                            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_TEXT, "${track.title} — ${track.artist}")
                            }
                            context.startActivity(Intent.createChooser(sendIntent, "Share song"))
                        } catch (_: Throwable) {}
                    }
                }
                MoreMenuItem(Icons.Default.Info, "Song info") {
                    moreMenuOpen = false
                    openPanel(RightStageMode.INFO)
                }
                MoreMenuItem(Icons.Default.Style, "Share as card") {
                    moreMenuOpen = false
                    openPanel(RightStageMode.SHARE)
                }
            }
        }
    }

    // PLAYER APPEARANCE QUICK-SHEET (1:1 port of FullPlayerModal.tsx)
    if (appearanceSheetOpen) {
        ModalBottomSheet(
            onDismissRequest = { appearanceSheetOpen = false },
            containerColor = Color(0xF5121216),
            dragHandle = { BottomSheetDefaults.DragHandle(color = Color.White.copy(alpha = 0.24f)) }
        ) {
            PlayerAppearanceQuickSheet(
                state = state,
                controller = controller
            )
        }
    }
}

@Composable
private fun PlayerHeaderCircleButton(
    icon: ImageVector,
    contentDescription: String,
    tint: Color = Color.White,
    iconSize: Dp = 20.dp,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .size(38.dp)
            .clip(CircleShape)
            .background(Color.White.copy(alpha = 0.09f))
            .border(1.dp, Color.White.copy(alpha = 0.13f), CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, contentDescription = contentDescription, tint = tint, modifier = Modifier.size(iconSize))
    }
}

@Composable
private fun PlayerTimeline(
    state: LokalUiState,
    controller: PlayerController,
    track: Track,
    overridePositionMs: Long? = null,
    overrideDurationMs: Long? = null,
    onSeek: (Long) -> Unit
) {
    val clock by controller.clockState.collectAsStateWithLifecycle()
    val isLiveRadio = track.id.startsWith("radio:")
    if (isLiveRadio) {
        val pulseTransition = rememberInfiniteTransition(label = "liveRadioDot")
        val dotAlpha by pulseTransition.animateFloat(
            initialValue = 0.45f,
            targetValue = 1.0f,
            animationSpec = infiniteRepeatable(tween(900), androidx.compose.animation.core.RepeatMode.Reverse),
            label = "liveDotAlpha"
        )
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .height(54.dp),
            verticalArrangement = Arrangement.Center
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(Color(0xFFFF453A).copy(alpha = dotAlpha))
                )
                Text(
                    text = "LIVE",
                    fontFamily = DMMonoFontFamily,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.2.sp,
                    color = Color.White
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(2.dp)
                        .clip(RoundedCornerShape(1.dp))
                        .background(Color.White.copy(alpha = 0.22f))
                )
                val radioMeta = listOfNotNull(
                    track.bitrateKbps?.takeIf { it > 0 }?.let { "$it kbps" },
                    track.codec.takeIf { it.isNotBlank() && !it.equals("audio", true) }?.uppercase()
                ).joinToString(" · ")
                Text(
                    text = radioMeta.ifBlank { state.activeRadioStationName ?: "Stream" },
                    fontFamily = DMMonoFontFamily,
                    fontSize = 11.sp,
                    color = Color.White.copy(alpha = 0.68f),
                    maxLines = 1
                )
            }
        }
        return
    }

    val duration = (overrideDurationMs ?: clock.durationMs.takeIf { it > 0 } ?: state.durationMs).coerceAtLeast(1L)
    val effectivePositionMs = overridePositionMs ?: clock.positionMs
    var dragRatio by remember(track.id) { mutableStateOf<Float?>(null) }
    val progressRatio = dragRatio ?: (effectivePositionMs.toFloat() / duration.toFloat()).coerceIn(0f, 1f)
    val displayPosSec = ((progressRatio * duration).toLong() / 1000L) * 1000L
    val remainingSec = ((duration - (progressRatio * duration).toLong()).coerceAtLeast(0L) / 1000L) * 1000L

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .height(54.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        when (state.seekbarStyle) {
            SeekbarStyle.WAVEFORM -> {
                val peaks = remember(track.id) { deterministicWaveformPeaks("${track.id}:${track.title}", 48) }
                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(34.dp)
                        .pointerInput(track.id, duration) {
                            detectTapGestures { offset ->
                                val r = (offset.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                                onSeek((r * duration).toLong())
                            }
                        }
                        .pointerInput(track.id, duration) {
                            detectHorizontalDragGestures(
                                onDragEnd = {
                                    dragRatio?.let { onSeek((it * duration).toLong()) }
                                    dragRatio = null
                                },
                                onDragCancel = { dragRatio = null },
                                onHorizontalDrag = { change, _ ->
                                    dragRatio = (change.position.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                                }
                            )
                        }
                ) {
                    val n = peaks.size
                    val gap = 2.5.dp.toPx()
                    val barW = ((size.width - gap * (n - 1)) / n).coerceAtLeast(1.5f)
                    val unplayed = Color.White.copy(alpha = 0.24f)
                    for (idx in 0 until n) {
                        val pk = peaks[idx].coerceIn(0.16f, 1.0f)
                        val barH = size.height * pk
                        val x = idx * (barW + gap)
                        val y = (size.height - barH) * 0.5f
                        val pct = idx.toFloat() / n.toFloat()
                        drawRoundRect(
                            color = if (pct <= progressRatio) Color.White else unplayed,
                            topLeft = Offset(x, y),
                            size = androidx.compose.ui.geometry.Size(barW, barH),
                            cornerRadius = CornerRadius(barW * 0.5f, barW * 0.5f)
                        )
                    }
                }
            }

            SeekbarStyle.WAVE -> {
                val waveTransition = rememberInfiniteTransition(label = "waveSeek")
                val wavePhase by waveTransition.animateFloat(
                    initialValue = 0f,
                    targetValue = (kotlin.math.PI * 2.0).toFloat(),
                    animationSpec = infiniteRepeatable(tween(1900, easing = LinearEasing)),
                    label = "wavePhase"
                )
                val ampScale by animateFloatAsState(
                    targetValue = if (state.isPlaying) 1f else 0.15f,
                    animationSpec = tween(320),
                    label = "waveAmp"
                )
                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(34.dp)
                        .pointerInput(track.id, duration) {
                            detectTapGestures { offset ->
                                val r = (offset.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                                onSeek((r * duration).toLong())
                            }
                        }
                        .pointerInput(track.id, duration) {
                            detectHorizontalDragGestures(
                                onDragEnd = {
                                    dragRatio?.let { onSeek((it * duration).toLong()) }
                                    dragRatio = null
                                },
                                onDragCancel = { dragRatio = null },
                                onHorizontalDrag = { change, _ ->
                                    change.consume()
                                    dragRatio = (change.position.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                                }
                            )
                        }
                ) {
                    val cy = size.height * 0.5f
                    val playX = (size.width * progressRatio).coerceIn(0f, size.width)
                    val trackH = 3.dp.toPx()
                    val amp = 4.2.dp.toPx() * ampScale
                    val freq = 0.095f
                    // Unplayed straight line
                    if (playX < size.width) {
                        drawLine(
                            color = Color.White.copy(alpha = 0.24f),
                            start = Offset(playX, cy),
                            end = Offset(size.width, cy),
                            strokeWidth = trackH,
                            cap = androidx.compose.ui.graphics.StrokeCap.Round
                        )
                    }
                    // Played flowing sine wave
                    if (playX > 1f) {
                        val path = androidx.compose.ui.graphics.Path()
                        val step = 4f
                        var x = 0f
                        while (x <= playX) {
                            val y = cy + kotlin.math.sin((x * freq - wavePhase).toDouble()).toFloat() * amp
                            if (x == 0f) path.moveTo(x, y) else path.lineTo(x, y)
                            x += step
                        }
                        drawPath(
                            path = path,
                            color = Color.White,
                            style = androidx.compose.ui.graphics.drawscope.Stroke(
                                width = trackH,
                                cap = androidx.compose.ui.graphics.StrokeCap.Round
                            )
                        )
                    }
                    drawCircle(color = Color.White, radius = 5.5.dp.toPx(), center = Offset(playX.coerceIn(5.5.dp.toPx(), (size.width - 5.5.dp.toPx()).coerceAtLeast(5.5.dp.toPx())), cy))
                }
            }

            SeekbarStyle.PIXELS -> {
                val peaks = remember(track.id) { deterministicWaveformPeaks("${track.id}:px", 36) }
                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(34.dp)
                        .pointerInput(track.id, duration) {
                            detectTapGestures { offset ->
                                val r = (offset.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                                onSeek((r * duration).toLong())
                            }
                        }
                        .pointerInput(track.id, duration) {
                            detectHorizontalDragGestures(
                                onDragEnd = {
                                    dragRatio?.let { onSeek((it * duration).toLong()) }
                                    dragRatio = null
                                },
                                onDragCancel = { dragRatio = null },
                                onHorizontalDrag = { change, _ ->
                                    change.consume()
                                    dragRatio = (change.position.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                                }
                            )
                        }
                ) {
                    val cols = peaks.size
                    val rows = 3
                    val gap = 2.dp.toPx()
                    val cellW = ((size.width - gap * (cols - 1)) / cols).coerceAtLeast(2f)
                    val cellH = 4.5.dp.toPx()
                    val gridH = rows * cellH + (rows - 1) * gap
                    val topOffset = (size.height - gridH) * 0.5f
                    val activeCol = (progressRatio * cols).toInt().coerceIn(0, cols)
                    for (c in 0 until cols) {
                        val lit = c < activeCol
                        val isHead = c == activeCol
                        val densityFactor = peaks[c]
                        for (r in 0 until rows) {
                            val drawThis = r == 1 || densityFactor > (if (r == 0) 0.45f else 0.35f)
                            if (!drawThis) continue
                            val color = when {
                                isHead -> Color.White
                                lit -> Color.White.copy(alpha = 0.90f)
                                else -> Color.White.copy(alpha = 0.18f)
                            }
                            drawRoundRect(
                                color = color,
                                topLeft = Offset(c * (cellW + gap), topOffset + r * (cellH + gap)),
                                size = androidx.compose.ui.geometry.Size(cellW, cellH),
                                cornerRadius = CornerRadius(1.2.dp.toPx(), 1.2.dp.toPx())
                            )
                        }
                    }
                }
            }

            SeekbarStyle.PILL -> {
                var dragging by remember(track.id) { mutableStateOf(false) }
                val barH by animateDpAsState(if (dragging) 12.dp else 8.dp, label = "pillSeekH")
                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(34.dp)
                        .pointerInput(track.id, duration) {
                            detectTapGestures { offset ->
                                val r = (offset.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                                onSeek((r * duration).toLong())
                            }
                        }
                        .pointerInput(track.id, duration) {
                            detectHorizontalDragGestures(
                                onDragStart = { dragging = true },
                                onDragEnd = {
                                    dragging = false
                                    dragRatio?.let { onSeek((it * duration).toLong()) }
                                    dragRatio = null
                                },
                                onDragCancel = {
                                    dragging = false
                                    dragRatio = null
                                },
                                onHorizontalDrag = { change, _ ->
                                    change.consume()
                                    dragRatio = (change.position.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                                }
                            )
                        }
                ) {
                    val h = barH.toPx()
                    val cy = size.height * 0.5f
                    val r = CornerRadius(h * 0.5f, h * 0.5f)
                    drawRoundRect(
                        color = Color.White.copy(alpha = 0.22f),
                        topLeft = Offset(0f, cy - h * 0.5f),
                        size = androidx.compose.ui.geometry.Size(size.width, h),
                        cornerRadius = r
                    )
                    if (progressRatio > 0f) {
                        drawRoundRect(
                            color = Color.White,
                            topLeft = Offset(0f, cy - h * 0.5f),
                            size = androidx.compose.ui.geometry.Size((size.width * progressRatio).coerceAtLeast(h), h),
                            cornerRadius = r
                        )
                    }
                }
            }

            SeekbarStyle.LINE -> {
                var dragging by remember(track.id) { mutableStateOf(false) }
                val thumbSize by animateDpAsState(if (dragging) 13.dp else 10.dp, label = "seekThumb")
                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(34.dp)
                        .pointerInput(track.id, duration) {
                            detectTapGestures { offset ->
                                val r = (offset.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                                onSeek((r * duration).toLong())
                            }
                        }
                        .pointerInput(track.id, duration) {
                            detectHorizontalDragGestures(
                                onDragStart = { dragging = true },
                                onDragEnd = {
                                    dragging = false
                                    dragRatio?.let { onSeek((it * duration).toLong()) }
                                    dragRatio = null
                                },
                                onDragCancel = {
                                    dragging = false
                                    dragRatio = null
                                },
                                onHorizontalDrag = { change, _ ->
                                    change.consume()
                                    dragRatio = (change.position.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                                }
                            )
                        }
                ) {
                    val trackH = 3.dp.toPx()
                    val cy = size.height * 0.5f
                    drawRoundRect(
                        color = Color.White.copy(alpha = 0.24f),
                        topLeft = Offset(0f, cy - trackH * 0.5f),
                        size = androidx.compose.ui.geometry.Size(size.width, trackH),
                        cornerRadius = CornerRadius(trackH * 0.5f, trackH * 0.5f)
                    )
                    if (progressRatio > 0f) {
                        drawRoundRect(
                            color = Color.White,
                            topLeft = Offset(0f, cy - trackH * 0.5f),
                            size = androidx.compose.ui.geometry.Size(size.width * progressRatio, trackH),
                            cornerRadius = CornerRadius(trackH * 0.5f, trackH * 0.5f)
                        )
                    }
                    val thumbR = thumbSize.toPx() * 0.5f
                    val cx = (thumbR + (size.width - thumbR * 2f) * progressRatio).coerceIn(thumbR, (size.width - thumbR).coerceAtLeast(thumbR))
                    drawCircle(color = Color.White, radius = thumbR, center = Offset(cx, cy))
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = formatTimeMs(displayPosSec),
                style = TabularNumStyle,
                color = Color.White.copy(alpha = 0.68f)
            )
            Text(
                text = "-${formatTimeMs(remainingSec)}",
                style = TabularNumStyle,
                color = Color.White.copy(alpha = 0.68f)
            )
        }
    }
}

@Composable
private fun SculptedTransportRow(
    state: LokalUiState,
    controller: PlayerController,
    overrideIsPlaying: Boolean? = null,
    onOverridePlayPause: (() -> Unit)? = null
) {
    val palette = LocalLokalPalette.current
    val haptic = LocalHapticFeedback.current
    val effectiveIsPlaying = overrideIsPlaying ?: state.isPlaying
    val playWidth by animateDpAsState(
        targetValue = if (effectiveIsPlaying) 118.dp else 90.dp,
        animationSpec = tween(300, easing = LokalSpringEasing),
        label = "playPadWidth"
    )
    val playRadius by animateDpAsState(
        targetValue = if (effectiveIsPlaying) 32.dp else 20.dp,
        animationSpec = tween(300, easing = LokalSpringEasing),
        label = "playPadRadius"
    )
    val playInteraction = remember { MutableInteractionSource() }
    val playPressed by playInteraction.collectIsPressedAsState()
    val playScale by animateFloatAsState(
        targetValue = if (playPressed) 0.91f else 1.0f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
        label = "playPadPressScale"
    )

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(
            onClick = {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                controller.toggleShuffle()
            },
            modifier = Modifier.size(40.dp)
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(
                    Icons.Default.Shuffle,
                    "Smart Shuffle",
                    tint = if (state.shuffleEnabled) palette.accent else Color.White.copy(alpha = 0.65f),
                    modifier = Modifier.size(19.dp)
                )
                if (state.shuffleEnabled) {
                    Spacer(Modifier.height(2.dp))
                    Box(Modifier.size(4.dp).clip(CircleShape).background(palette.accent))
                }
            }
        }

        Row(
            modifier = Modifier.weight(1f).padding(horizontal = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically
        ) {
            SpringTransportPad(
                modifier = Modifier.weight(1f).widthIn(max = 82.dp).height(54.dp),
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    controller.previousTrack()
                }
            ) {
                Icon(Icons.Default.SkipPrevious, "Previous", tint = Color.White, modifier = Modifier.size(26.dp))
            }

            // Morphing Play/Pause Central Pad
            Box(
                modifier = Modifier
                    .width(playWidth)
                    .height(58.dp)
                    .scale(playScale)
                    .shadow(
                        elevation = if (effectiveIsPlaying) 18.dp else 10.dp,
                        shape = RoundedCornerShape(playRadius),
                        ambientColor = palette.accent,
                        spotColor = palette.accent
                    )
                    .clip(RoundedCornerShape(playRadius))
                    .background(palette.accent)
                    .clickable(
                        interactionSource = playInteraction,
                        indication = null,
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            if (onOverridePlayPause != null) onOverridePlayPause() else controller.togglePlayPause()
                        }
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = if (effectiveIsPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                    contentDescription = "Play/Pause",
                    tint = palette.onAccent,
                    modifier = Modifier.size(28.dp)
                )
            }

            SpringTransportPad(
                modifier = Modifier.weight(1f).widthIn(max = 82.dp).height(54.dp),
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    controller.nextTrack()
                }
            ) {
                Icon(Icons.Default.SkipNext, "Next", tint = Color.White, modifier = Modifier.size(26.dp))
            }
        }

        IconButton(
            onClick = {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                controller.cycleRepeat()
            },
            modifier = Modifier.size(40.dp)
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(
                    imageVector = if (state.repeatMode == RepeatMode.ONE) Icons.Default.RepeatOne else Icons.Default.Repeat,
                    contentDescription = "Repeat",
                    tint = if (state.repeatMode != RepeatMode.OFF) palette.accent else Color.White.copy(alpha = 0.65f),
                    modifier = Modifier.size(19.dp)
                )
                if (state.repeatMode != RepeatMode.OFF) {
                    Spacer(Modifier.height(2.dp))
                    Box(Modifier.size(4.dp).clip(CircleShape).background(palette.accent))
                }
            }
        }
    }
}

@Composable
private fun SpringTransportPad(
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
    content: @Composable BoxScope.() -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.91f else 1.0f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
        label = "padScale"
    )
    val shape = RoundedCornerShape(LokalRadius.Xl)
    Box(
        modifier = modifier
            .scale(scale)
            .clip(shape)
            .background(Color.White.copy(alpha = 0.12f))
            .border(1.dp, Color.White.copy(alpha = 0.15f), shape)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center,
        content = content
    )
}

@Composable
private fun CompactVolumeBar(
    volume: Float,
    onVolumeChange: (Float) -> Unit,
    onToggleMute: () -> Unit
) {
    var dragging by remember { mutableStateOf(false) }
    val thumbSize by animateDpAsState(if (dragging) 11.dp else 9.dp, label = "volThumb")
    val clamped = volume.coerceIn(0f, 1f)

    Box(
        modifier = Modifier.fillMaxWidth(),
        contentAlignment = Alignment.Center
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth(0.62f)
                .widthIn(min = 164.dp, max = 212.dp)
                .height(24.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            BoxWithConstraints(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .pointerInput(Unit) {
                        detectTapGestures { offset ->
                            val frac = (offset.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                            onVolumeChange(frac)
                        }
                    }
                    .pointerInput(Unit) {
                        detectHorizontalDragGestures(
                            onDragStart = { dragging = true },
                            onDragEnd = { dragging = false },
                            onDragCancel = { dragging = false },
                            onHorizontalDrag = { change, _ ->
                                change.consume()
                                val frac = (change.position.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                                onVolumeChange(frac)
                            }
                        )
                    },
                contentAlignment = Alignment.CenterStart
            ) {
                val trackW = maxWidth
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(3.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.22f))
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth(clamped)
                        .height(3.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.92f))
                )
                Box(
                    modifier = Modifier
                        .offset(x = ((trackW - thumbSize) * clamped).coerceAtLeast(0.dp))
                        .size(thumbSize)
                        .clip(CircleShape)
                        .background(Color.White)
                )
            }
            Icon(
                imageVector = if (clamped <= 0.01f) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
                contentDescription = "Mute/Unmute",
                tint = Color.White.copy(alpha = 0.78f),
                modifier = Modifier
                    .size(16.dp)
                    .clickable(onClick = onToggleMute)
            )
        }
    }
}

private fun applyTextureAspectTransform(
    tv: android.view.TextureView,
    vw: Int,
    vh: Int,
    fillCrop: Boolean
) {
    val viewW = tv.width.toFloat()
    val viewH = tv.height.toFloat()
    if (viewW <= 0f || viewH <= 0f || vw <= 0 || vh <= 0) return
    val videoAspect = vw.toFloat() / vh.toFloat()
    val viewAspect = viewW / viewH
    val scaleX: Float
    val scaleY: Float
    if (fillCrop) {
        if (videoAspect > viewAspect) {
            scaleX = videoAspect / viewAspect
            scaleY = 1f
        } else {
            scaleX = 1f
            scaleY = viewAspect / videoAspect
        }
    } else {
        if (videoAspect > viewAspect) {
            scaleX = 1f
            scaleY = viewAspect / videoAspect
        } else {
            scaleX = videoAspect / viewAspect
            scaleY = 1f
        }
    }
    val m = android.graphics.Matrix()
    m.setScale(scaleX, scaleY, viewW / 2f, viewH / 2f)
    tv.setTransform(m)
}

@Composable
internal fun MotionCoverVideo(
    url: String,
    playing: Boolean,
    modifier: Modifier = Modifier,
    onLiveFrame: ((ImageBitmap) -> Unit)? = null
) {
    val context = LocalContext.current
    var firstFrameRendered by remember(url) { mutableStateOf(false) }
    val videoAlpha by animateFloatAsState(
        targetValue = if (firstFrameRendered) 1f else 0f,
        animationSpec = tween(220),
        label = "motionCoverFadeIn"
    )
    var videoWidth by remember(url) { mutableStateOf(0) }
    var videoHeight by remember(url) { mutableStateOf(0) }
    var textureViewRef by remember(url) { mutableStateOf<android.view.TextureView?>(null) }
    val exoPlayer = remember(url) {
        ExoPlayer.Builder(context)
            .setAudioAttributes(androidx.media3.common.AudioAttributes.DEFAULT, /* handleAudioFocus = */ false)
            .build()
            .apply {
                volume = 0f
                repeatMode = androidx.media3.common.Player.REPEAT_MODE_ONE
                setMediaItem(MediaItem.fromUri(url))
                prepare()
            }
    }
    DisposableEffect(exoPlayer) {
        val listener = object : androidx.media3.common.Player.Listener {
            override fun onRenderedFirstFrame() {
                firstFrameRendered = true
            }

            override fun onVideoSizeChanged(size: androidx.media3.common.VideoSize) {
                if (size.width > 0 && size.height > 0) {
                    videoWidth = size.width
                    videoHeight = size.height
                }
            }
        }
        exoPlayer.addListener(listener)
        onDispose {
            exoPlayer.removeListener(listener)
            exoPlayer.clearVideoSurface()
            exoPlayer.release()
        }
    }
    LaunchedEffect(exoPlayer, playing) {
        exoPlayer.playWhenReady = playing
    }
    LaunchedEffect(url, playing, firstFrameRendered, onLiveFrame) {
        val cb = onLiveFrame ?: return@LaunchedEffect
        if (!playing || !firstFrameRendered) return@LaunchedEffect
        while (true) {
            val tv = textureViewRef
            if (tv != null && tv.isAvailable) {
                val bmp = runCatching { tv.getBitmap(32, 32) }.getOrNull()
                if (bmp != null) {
                    cb(bmp.asImageBitmap())
                }
            }
            delay(140L)
        }
    }
    // TextureView (never SurfaceView!) so Compose BlendMode.DstIn smootherStep fades, rounded clips,
    // top banner alignment in Fullscreen Cover mode, live edge-blur sampling, and rapid switches composite cleanly!
    AndroidView(
        factory = { ctx ->
            android.view.TextureView(ctx).apply {
                isOpaque = false
                textureViewRef = this
                exoPlayer.setVideoTextureView(this)
                addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
                    applyTextureAspectTransform(v as android.view.TextureView, videoWidth, videoHeight, true)
                }
            }
        },
        update = { tv ->
            textureViewRef = tv
            exoPlayer.setVideoTextureView(tv)
            applyTextureAspectTransform(tv, videoWidth, videoHeight, true)
        },
        modifier = modifier.alpha(videoAlpha)
    )
}

@Composable
private fun FooterPillChip(
    icon: ImageVector,
    label: String,
    active: Boolean,
    badge: String? = null,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val palette = LocalLokalPalette.current
    val shape = RoundedCornerShape(50)
    Row(
        modifier = modifier
            .height(38.dp)
            .clip(shape)
            .background(if (active) Color.White.copy(alpha = 0.22f) else Color.White.copy(alpha = 0.08f))
            .border(
                1.dp,
                if (active) Color.White.copy(alpha = 0.45f) else Color.White.copy(alpha = 0.16f),
                shape
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = if (active) Color.White else Color.White.copy(alpha = 0.82f),
            modifier = Modifier.size(14.dp)
        )
        Text(
            text = label,
            fontSize = LokalType.Caption,
            fontWeight = FontWeight.Medium,
            color = if (active) Color.White else Color.White.copy(alpha = 0.85f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        if (badge != null) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(palette.accent.copy(alpha = 0.24f))
                    .padding(horizontal = 6.dp, vertical = 1.dp)
            ) {
                Text(
                    text = badge,
                    fontFamily = DMMonoFontFamily,
                    fontSize = LokalType.Micro,
                    color = palette.accent,
                    maxLines = 1
                )
            }
        }
    }
}

private enum class VideoPlaybackMode {
    LOADING,
    NATIVE_MEDIA3,
    IFRAME_FALLBACK
}

@androidx.annotation.OptIn(UnstableApi::class)
@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun VideoStageBox(
    videoId: String,
    title: String,
    fallbackArtUri: String?,
    fillMode: Boolean,
    seekRequest: Pair<Long, Int>?,
    playToggleNonce: Int,
    onClockUpdate: (posMs: Long, durMs: Long, playing: Boolean) -> Unit,
    onToggleFill: () -> Unit,
    onClose: () -> Unit,
    onLiveFrame: ((ImageBitmap?) -> Unit)? = null
) {
    val context = LocalContext.current
    val palette = LocalLokalPalette.current
    var mode by remember(videoId) { mutableStateOf(VideoPlaybackMode.LOADING) }
    var resolvedVideo by remember(videoId) { mutableStateOf<ResolvedNativeVideo?>(null) }
    var embedFailed by remember(videoId) { mutableStateOf(false) }
    var isFullscreen by remember(videoId) { mutableStateOf(false) }
    var nativePlaying by remember(videoId) { mutableStateOf(true) }
    var nativeReady by remember(videoId) { mutableStateOf(false) }
    var nativePosMs by remember(videoId) { mutableLongStateOf(0L) }
    var nativeDurMs by remember(videoId) { mutableLongStateOf(0L) }
    var videoWidth by remember(videoId) { mutableIntStateOf(16) }
    var videoHeight by remember(videoId) { mutableIntStateOf(9) }
    var textureViewRef by remember(videoId) { mutableStateOf<android.view.TextureView?>(null) }
    var liveFrame by remember(videoId) { mutableStateOf<ImageBitmap?>(null) }
    var fullscreenControlsShown by remember(videoId) { mutableStateOf(true) }
    var lastAppliedPlayNonce by remember(videoId) { mutableIntStateOf(playToggleNonce) }
    val ambientThumbUrl = remember(videoId, fallbackArtUri) {
        "https://i.ytimg.com/vi/$videoId/hqdefault.jpg"
    }

    LaunchedEffect(videoId) {
        mode = VideoPlaybackMode.LOADING
        resolvedVideo = null
        embedFailed = false
        nativeReady = false
        val resolved = try {
            withTimeoutOrNull(25_000L) {
                NativeMusicVideoResolver.resolvePlayableVideo(context, videoId)
            }
        } catch (_: Throwable) {
            null
        }
        if (resolved != null) {
            resolvedVideo = resolved
            mode = VideoPlaybackMode.NATIVE_MEDIA3
        } else {
            mode = VideoPlaybackMode.IFRAME_FALLBACK
        }
    }

    val embedHtml = remember(videoId) {
        val origin = "https://com.lokal.music.native"
        """
        <!DOCTYPE html>
        <html>
        <head>
        <meta name="viewport" content="width=device-width,initial-scale=1,maximum-scale=1,user-scalable=no">
        <style>
          html,body{margin:0;padding:0;width:100%;height:100%;background:#000;overflow:hidden;}
          iframe{width:100%;height:100%;border:0;}
        </style>
        </head>
        <body>
        <iframe id="player"
          src="https://www.youtube.com/embed/$videoId?autoplay=1&playsinline=1&rel=0&modestbranding=1&enablejsapi=1&origin=$origin"
          allow="autoplay; encrypted-media; picture-in-picture; fullscreen"
          allowfullscreen></iframe>
        </body>
        </html>
        """.trimIndent()
    }

    val nativePlayer = remember(resolvedVideo) {
        val res = resolvedVideo ?: return@remember null
        val attrs = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
            .build()
        val dataSourceFactory = DefaultHttpDataSource.Factory()
            .setDefaultRequestProperties(res.headers)
            .setAllowCrossProtocolRedirects(true)
        val audioSource = ProgressiveMediaSource.Factory(dataSourceFactory)
            .createMediaSource(MediaItem.fromUri(res.audioUrl))
        val videoSource = ProgressiveMediaSource.Factory(dataSourceFactory)
            .createMediaSource(MediaItem.fromUri(res.videoUrl))
        val merged = MergingMediaSource(true, false, audioSource, videoSource)
        ExoPlayer.Builder(context)
            .setAudioAttributes(attrs, true)
            .setHandleAudioBecomingNoisy(true)
            .build()
            .apply {
                setMediaSource(merged)
                prepare()
                playWhenReady = true
            }
    }

    DisposableEffect(nativePlayer) {
        val player = nativePlayer ?: return@DisposableEffect onDispose {}
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_READY) {
                    nativeReady = true
                    nativeDurMs = player.duration.coerceAtLeast(0L)
                    onClockUpdate(player.currentPosition.coerceAtLeast(0L), nativeDurMs, player.isPlaying)
                }
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                nativePlaying = isPlaying
                onClockUpdate(player.currentPosition.coerceAtLeast(0L), nativeDurMs, isPlaying)
            }

            override fun onVideoSizeChanged(size: androidx.media3.common.VideoSize) {
                if (size.width > 0 && size.height > 0) {
                    videoWidth = size.width
                    videoHeight = size.height
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                mode = VideoPlaybackMode.IFRAME_FALLBACK
            }
        }
        player.addListener(listener)
        onDispose {
            player.removeListener(listener)
            player.clearVideoSurface()
            player.release()
            onLiveFrame?.invoke(null)
        }
    }
    LaunchedEffect(mode, nativeReady, nativePlaying, videoId) {
        if (mode != VideoPlaybackMode.NATIVE_MEDIA3 || !nativeReady || !nativePlaying) return@LaunchedEffect
        while (true) {
            val tv = textureViewRef
            if (tv != null && tv.isAvailable) {
                val bmp = runCatching { tv.getBitmap(32, 18) }.getOrNull()
                if (bmp != null) {
                    val img = bmp.asImageBitmap()
                    liveFrame = img
                    onLiveFrame?.invoke(img)
                }
            }
            delay(110L)
        }
    }

    LaunchedEffect(seekRequest, nativePlayer) {
        val req = seekRequest ?: return@LaunchedEffect
        nativePlayer?.seekTo(req.first)
        nativePosMs = req.first
    }

    LaunchedEffect(playToggleNonce, nativePlayer) {
        if (playToggleNonce != lastAppliedPlayNonce) {
            lastAppliedPlayNonce = playToggleNonce
            nativePlayer?.let { p ->
                if (p.isPlaying) p.pause() else p.play()
            }
        }
    }

    LaunchedEffect(nativePlayer, mode) {
        val player = nativePlayer ?: return@LaunchedEffect
        if (mode != VideoPlaybackMode.NATIVE_MEDIA3) return@LaunchedEffect
        val startMs = System.currentTimeMillis()
        while (mode == VideoPlaybackMode.NATIVE_MEDIA3) {
            nativePosMs = player.currentPosition.coerceAtLeast(0L)
            val d = player.duration
            if (d > 0L) nativeDurMs = d
            onClockUpdate(nativePosMs, nativeDurMs, player.isPlaying)
            if (!nativeReady && System.currentTimeMillis() - startMs > 20_000L) {
                mode = VideoPlaybackMode.IFRAME_FALLBACK
                break
            }
            delay(250L)
        }
    }

    val stageContent: @Composable (Modifier, Boolean) -> Unit = { boxModifier, fullscreen ->
        Box(
            modifier = boxModifier
                .background(Color.Black)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) {
                    if (fullscreen && mode == VideoPlaybackMode.NATIVE_MEDIA3) {
                        fullscreenControlsShown = !fullscreenControlsShown
                    } else if (!fullscreen && mode == VideoPlaybackMode.NATIVE_MEDIA3) {
                        nativePlayer?.let { if (it.isPlaying) it.pause() else it.play() }
                    }
                }
        ) {
            when (mode) {
                VideoPlaybackMode.LOADING -> {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        AsyncImage(
                            model = ambientThumbUrl,
                            contentDescription = title,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize().alpha(0.35f)
                        )
                        Column(
                            verticalArrangement = Arrangement.Center,
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            CircularProgressIndicator(
                                color = palette.accent,
                                strokeWidth = 2.5.dp,
                                modifier = Modifier.size(26.dp)
                            )
                            Spacer(Modifier.height(8.dp))
                            Text(
                                "Loading music video…",
                                color = Color.White.copy(alpha = 0.82f),
                                fontSize = LokalType.Small
                            )
                        }
                    }
                }

                VideoPlaybackMode.NATIVE_MEDIA3 -> {
                    val player = nativePlayer
                    if (player != null) {
                        val shouldFillCrop = fullscreen && fillMode
                        AndroidView(
                            factory = { ctx ->
                                android.view.TextureView(ctx).apply {
                                    isOpaque = true
                                    keepScreenOn = true
                                    textureViewRef = this
                                    player.setVideoTextureView(this)
                                    addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
                                        applyTextureAspectTransform(
                                            v as android.view.TextureView,
                                            videoWidth,
                                            videoHeight,
                                            shouldFillCrop
                                        )
                                    }
                                }
                            },
                            update = { tv ->
                                textureViewRef = tv
                                player.setVideoTextureView(tv)
                                applyTextureAspectTransform(tv, videoWidth, videoHeight, shouldFillCrop)
                            },
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                    if (!nativeReady) {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(color = palette.accent, strokeWidth = 2.dp, modifier = Modifier.size(26.dp))
                        }
                    }
                    // Fullscreen-only transport overlay; inline stage stays 100% uncluttered (1:1 Flutter!)
                    if (fullscreen) {
                        AnimatedVisibility(
                            visible = fullscreenControlsShown,
                            enter = fadeIn(tween(160)),
                            exit = fadeOut(tween(200)),
                            modifier = Modifier.align(Alignment.BottomCenter)
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(
                                        Brush.verticalGradient(
                                            listOf(Color.Transparent, Color.Black.copy(alpha = 0.82f))
                                        )
                                    )
                                    .padding(horizontal = 16.dp, vertical = 10.dp)
                            ) {
                                val dur = nativeDurMs.coerceAtLeast(1L)
                                Slider(
                                    value = (nativePosMs.toFloat() / dur.toFloat()).coerceIn(0f, 1f),
                                    onValueChange = { frac ->
                                        val seekMs = (frac * dur).toLong()
                                        nativePosMs = seekMs
                                        player?.seekTo(seekMs)
                                    },
                                    colors = SliderDefaults.colors(
                                        thumbColor = Color.White,
                                        activeTrackColor = palette.accent,
                                        inactiveTrackColor = Color.White.copy(alpha = 0.28f)
                                    ),
                                    modifier = Modifier.fillMaxWidth().height(20.dp)
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        IconButton(
                                            onClick = {
                                                player?.let {
                                                    if (it.isPlaying) it.pause() else it.play()
                                                }
                                            },
                                            modifier = Modifier.size(34.dp)
                                        ) {
                                            Icon(
                                                if (nativePlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                                contentDescription = if (nativePlaying) "Pause video" else "Play video",
                                                tint = Color.White,
                                                modifier = Modifier.size(22.dp)
                                            )
                                        }
                                        Text(
                                            "${formatTimeMs(nativePosMs)} / ${formatTimeMs(nativeDurMs)}",
                                            fontFamily = DMMonoFontFamily,
                                            fontSize = LokalType.Micro,
                                            color = Color.White.copy(alpha = 0.85f)
                                        )
                                    }
                                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                        IconButton(onClick = onToggleFill, modifier = Modifier.size(34.dp)) {
                                            Icon(
                                                if (fillMode) Icons.Default.FitScreen else Icons.Default.AspectRatio,
                                                contentDescription = if (fillMode) "Fit video" else "Fill video",
                                                tint = Color.White,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                        IconButton(onClick = { isFullscreen = false }, modifier = Modifier.size(34.dp)) {
                                            Icon(
                                                Icons.Default.FullscreenExit,
                                                contentDescription = "Exit fullscreen",
                                                tint = Color.White,
                                                modifier = Modifier.size(20.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                VideoPlaybackMode.IFRAME_FALLBACK -> {
                    if (embedFailed) {
                        Column(
                            modifier = Modifier.fillMaxSize().padding(16.dp),
                            verticalArrangement = Arrangement.Center,
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Icon(Icons.Default.VideocamOff, null, tint = Color.White.copy(alpha = 0.7f), modifier = Modifier.size(30.dp))
                            Spacer(Modifier.height(8.dp))
                            Text("Video unavailable in embed", color = Color.White, fontSize = LokalType.Body)
                            Spacer(Modifier.height(10.dp))
                            Button(
                                onClick = {
                                    try {
                                        val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/watch?v=$videoId"))
                                        context.startActivity(intent)
                                    } catch (_: Throwable) {}
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = palette.accent, contentColor = palette.onAccent),
                                shape = RoundedCornerShape(50)
                            ) {
                                Text("Open video on YouTube", fontWeight = FontWeight.SemiBold)
                            }
                        }
                    } else {
                        AndroidView(
                            factory = { ctx ->
                                WebView(ctx).apply {
                                    setBackgroundColor(android.graphics.Color.BLACK)
                                    settings.javaScriptEnabled = true
                                    settings.domStorageEnabled = true
                                    settings.mediaPlaybackRequiresUserGesture = false
                                    settings.cacheMode = WebSettings.LOAD_DEFAULT
                                    webChromeClient = WebChromeClient()
                                    webViewClient = object : WebViewClient() {
                                        override fun onReceivedError(
                                            view: WebView?,
                                            request: android.webkit.WebResourceRequest?,
                                            error: android.webkit.WebResourceError?
                                        ) {
                                            if (request?.isForMainFrame == true) {
                                                embedFailed = true
                                            }
                                        }
                                    }
                                    loadDataWithBaseURL("https://com.lokal.music.native/", embedHtml, "text/html", "UTF-8", null)
                                }
                            },
                            update = { webView ->
                                if (webView.tag != videoId) {
                                    webView.tag = videoId
                                    webView.loadDataWithBaseURL("https://com.lokal.music.native/", embedHtml, "text/html", "UTF-8", null)
                                }
                            },
                            onRelease = { webView ->
                                webView.loadUrl("about:blank")
                                webView.destroy()
                            },
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }
            }

            // Inline mode: ONLY a discreet top-right fullscreen button (zero clunky controls over the video!).
            // Fullscreen mode: show exit + YouTube link when controls are tapped.
            if (!fullscreen && mode == VideoPlaybackMode.NATIVE_MEDIA3) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(10.dp)
                        .size(30.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.44f))
                        .clickable { isFullscreen = true },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Default.Fullscreen,
                        contentDescription = "Fullscreen video",
                        tint = Color.White.copy(alpha = 0.90f),
                        modifier = Modifier.size(17.dp)
                    )
                }
            } else if (fullscreen && fullscreenControlsShown) {
                Row(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(14.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.62f))
                            .clickable {
                                try {
                                    val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/watch?v=$videoId"))
                                    context.startActivity(intent)
                                } catch (_: Throwable) {}
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Default.OpenInNew, "Open on YouTube", tint = Color.White, modifier = Modifier.size(16.dp))
                    }
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.62f))
                            .clickable { isFullscreen = false },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Default.Close, "Exit fullscreen", tint = Color.White, modifier = Modifier.size(17.dp))
                    }
                }
            }
        }
    }

    if (isFullscreen) {
        Dialog(
            onDismissRequest = { isFullscreen = false },
            properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnBackPress = true)
        ) {
            stageContent(Modifier.fillMaxSize(), true)
        }
    } else {
        // 1:1 Flutter Music Video inline stage: edge-to-edge 16:9 frame + ambient edge-blur projection
        // spilling softly above and below the widescreen edges!
        Box(
            modifier = Modifier.fillMaxWidth(),
            contentAlignment = Alignment.Center
        ) {
            // Ambient Edge Blur Projection (dynamically follows live video edges when playing!)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 14.5f)
                    .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
                    .drawWithContent {
                        drawContent()
                        drawRect(
                            brush = Brush.verticalGradient(
                                0.00f to Color.Transparent,
                                0.24f to Color.Black.copy(alpha = 0.78f),
                                0.50f to Color.Black,
                                0.76f to Color.Black.copy(alpha = 0.78f),
                                1.00f to Color.Transparent
                            ),
                            blendMode = BlendMode.DstIn
                        )
                    }
            ) {
                val frame = liveFrame
                if (frame != null) {
                    FastBlurredFrame(
                        frame = frame,
                        radius = 5,
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                scaleX = 1.18f
                                scaleY = 1.32f
                                alpha = 0.84f
                            }
                    )
                } else {
                    FastBlurredArtwork(
                        artworkUri = ambientThumbUrl,
                        radius = 5,
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                scaleX = 1.18f
                                scaleY = 1.32f
                                alpha = 0.78f
                            }
                    )
                }
            }
            // True edge-to-edge 16:9 video (zero horizontal padding, zero rounded frame, zero overlaid transport)
            stageContent(
                Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f),
                false
            )
        }
    }
}

// ===================== SPACE MODE (Full-Cover Cinema-Subtitle Lyrics) =====================

@Composable
private fun SpaceModeOverlay(
    state: LokalUiState,
    controller: PlayerController,
    contentAlpha: Float = 1f,
    onExit: () -> Unit
) {
    val track = state.currentTrack ?: return
    var controlsVisible by remember { mutableStateOf(true) }
    BackHandler(onBack = onExit)

    val playWidth by animateDpAsState(
        targetValue = if (state.isPlaying) 104.dp else 78.dp,
        animationSpec = tween(280, easing = LokalSpringEasing),
        label = "spacePlayWidth"
    )
    val playRadius by animateDpAsState(
        targetValue = if (state.isPlaying) 30.dp else 18.dp,
        animationSpec = tween(280, easing = LokalSpringEasing),
        label = "spacePlayRadius"
    )

    val rawLines = state.lyricsDocument?.lines.orEmpty()
    val leadLines = remember(rawLines) {
        val out = mutableListOf<Triple<Int, LyricsLine, LyricsLine?>>()
        var i = 0
        while (i < rawLines.size) {
            val l = rawLines[i]
            if (l.isBacking && out.isNotEmpty()) {
                val prev = out.removeAt(out.lastIndex)
                out.add(Triple(prev.first, prev.second, l))
            } else {
                out.add(Triple(i, l, null))
            }
            i++
        }
        out
    }
    val clock by controller.clockState.collectAsStateWithLifecycle()
    val rawActiveIdx = clock.activeLyricLineIndex ?: 0
    val displayActivePos = remember(leadLines, rawActiveIdx) {
        var best = 0
        for (idx in leadLines.indices) {
            if (leadLines[idx].first <= rawActiveIdx) best = idx
        }
        best
    }
    val activeEntry = leadLines.getOrNull(displayActivePos)
    val activeLine = activeEntry?.second
    val activeStandaloneBg = activeEntry?.third
    val nextLine = leadLines.getOrNull(displayActivePos + 1)?.second

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF060609))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) { controlsVisible = !controlsVisible }
    ) {
        // Default Space Mode background: seamless overlapping Full-Cover Art + feathered smootherstep fade + mirrored reflection blur
        AmbientMeshBackdrop(
            artworkUri = track.artworkUri,
            seed = track.album,
            renderingBudget = state.renderingBudget,
            animate = !LocalReducedMotion.current
        )
        val context = LocalContext.current
        val density = androidx.compose.ui.platform.LocalDensity.current
        val statusTop = with(density) { WindowInsets.statusBars.getTop(this).toDp() }
        val spaceBannerFadeBrush = remember {
            val stops = Array(17) { i ->
                val t = i / 16f
                val smoother = t * t * t * (t * (t * 6f - 15f) + 10f)
                (0.54f + 0.46f * t) to Color.Black.copy(alpha = 1f - smoother)
            }
            Brush.verticalGradient(0f to Color.Black, *stops)
        }
        val spaceReflectionMaskBrush = remember {
            Brush.verticalGradient(
                0.00f to Color.Transparent,
                0.22f to Color.Black,
                1.00f to Color.Black
            )
        }
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val bannerHeight = minOf(maxHeight * 0.62f, maxWidth + statusTop + 20.dp)
            val reflectionTop = (bannerHeight - 96.dp).coerceAtLeast(0.dp)
            val reflectionHeight = (maxHeight - reflectionTop).coerceAtLeast(220.dp)

            if (!track.artworkUri.isNullOrBlank()) {
                Crossfade(
                    targetState = track.artworkUri,
                    animationSpec = tween(durationMillis = 520),
                    label = "spaceFullCoverCrossfade",
                    modifier = Modifier.fillMaxSize()
                ) { uri ->
                    if (!uri.isNullOrBlank()) {
                        val glowRequest = remember(uri) {
                            ImageRequest.Builder(context)
                                .data(uri)
                                .size(Size(160, 160))
                                .crossfade(false)
                                .memoryCacheKey("space_glow160:$uri")
                                .build()
                        }
                        val reflectRequest = remember(uri) {
                            ImageRequest.Builder(context)
                                .data(uri)
                                .size(Size(256, 256))
                                .crossfade(false)
                                .memoryCacheKey("space_refl256:$uri")
                                .build()
                        }
                        Box(modifier = Modifier.fillMaxSize()) {
                            // Layer 1: Full-screen pre-blurred ambient wash (0 RenderEffect!)
                            FastBlurredArtwork(
                                artworkUri = uri,
                                radius = 8,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .graphicsLayer {
                                        scaleX = 1.4f
                                        scaleY = 1.4f
                                        alpha = 0.68f
                                    }
                            )

                            // Layer 2: Overlapping mirrored reflection blur fading in seamlessly behind the cover edge
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopCenter)
                                    .padding(top = reflectionTop)
                                    .fillMaxWidth()
                                    .height(reflectionHeight)
                                    .clipToBounds()
                                    .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
                                    .drawWithContent {
                                        drawContent()
                                        drawRect(brush = spaceReflectionMaskBrush, blendMode = BlendMode.DstIn)
                                    }
                            ) {
                                FastBlurredArtwork(
                                    artworkUri = uri,
                                    radius = 5,
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .graphicsLayer {
                                            scaleY = -1f
                                            scaleX = 1.08f
                                        }
                                )
                            }

                            // Layer 3: Edge-to-edge full-bleed cover starting at y = 0 with smootherstep bottom fade
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopCenter)
                                    .fillMaxWidth()
                                    .height(bannerHeight)
                                    .clipToBounds()
                                    .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
                                    .drawWithContent {
                                        drawContent()
                                        drawRect(brush = spaceBannerFadeBrush, blendMode = BlendMode.DstIn)
                                    }
                            ) {
                                AsyncImage(
                                    model = uri,
                                    contentDescription = track.title,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize()
                                )
                            }
                        }
                    }
                }
                // Layer 4: Smooth readability scrim
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                0.00f to Color(0xFF060609).copy(alpha = 0.28f),
                                0.18f to Color.Transparent,
                                0.48f to Color(0xFF060609).copy(alpha = 0.14f),
                                0.68f to Color(0xFF060609).copy(alpha = 0.62f),
                                1.00f to Color(0xFF060609).copy(alpha = 0.86f)
                            )
                        )
                )
            }

            val controlsAlpha by animateFloatAsState(
                targetValue = if (controlsVisible) 1f else 0f,
                animationSpec = tween(220),
                label = "spaceControlsAlpha"
            )

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .padding(horizontal = 22.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                // Short-lived Space Header (keeps fixed height so lyrics never jump)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(56.dp)
                        .graphicsLayer { alpha = controlsAlpha }
                ) {
                    Row(
                        modifier = Modifier.fillMaxSize(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(Color.Black.copy(alpha = 0.34f))
                                .border(1.dp, Color.White.copy(alpha = 0.22f), RoundedCornerShape(50))
                                .then(if (controlsVisible) Modifier.clickable(onClick = onExit) else Modifier)
                                .padding(horizontal = 14.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Icon(Icons.Default.CloseFullscreen, null, tint = Color.White, modifier = Modifier.size(14.dp))
                            Text("Exit Space", fontSize = LokalType.Small, fontWeight = FontWeight.Medium, color = Color.White)
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            SpaceToggleChip(
                                label = "Translate",
                                active = state.showLyricsTranslation,
                                onClick = {
                                    if (controlsVisible) {
                                        controller.setLyricsDisplayPrefs(
                                            showTranslation = !state.showLyricsTranslation,
                                            showRomanization = false
                                        )
                                    }
                                }
                            )
                            SpaceToggleChip(
                                label = "Romaji",
                                active = state.showLyricsRomanization,
                                onClick = {
                                    if (controlsVisible) {
                                        controller.setLyricsDisplayPrefs(
                                            showRomanization = !state.showLyricsRomanization,
                                            showTranslation = false
                                        )
                                    }
                                }
                            )
                        }
                    }
                }

                // Reserve upper artwork focal zone so lyrics sit centered in the lower-middle zone
                Spacer(Modifier.height((bannerHeight - statusTop - 88.dp).coerceAtLeast(180.dp)))

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .graphicsLayer { alpha = contentAlpha },
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (activeLine != null) {
                            val vsyncPosState = rememberVsyncPositionMsState(
                                positionMs = clock.positionMs,
                                anchorUptimeMs = clock.positionAnchorUptimeMs,
                                isPlaying = state.isPlaying,
                                playbackSpeed = state.playbackSpeed,
                                enabled = !LocalReducedMotion.current
                            )
                            val vsyncProvider = remember(vsyncPosState) { { vsyncPosState.value } }
                            AnimatedContent(
                                targetState = activeLine,
                                transitionSpec = {
                                    (fadeIn(tween(260, easing = LokalSpringEasing)) +
                                        slideInVertically(tween(260, easing = LokalSpringEasing)) { it / 5 }) togetherWith
                                        (fadeOut(tween(180)) +
                                            slideOutVertically(tween(180)) { -it / 6 })
                                },
                                label = "spaceActiveLine"
                            ) { shownLine ->
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    if (shownLine.isGap) {
                                        val breakEnd = shownLine.endMs ?: nextLine?.startMs ?: (shownLine.startMs + 4000L)
                                        val exitLeadMs = if (nextLine == null) 50L else 340L
                                        LyricBreakDots(
                                            startMs = shownLine.startMs,
                                            endMs = (breakEnd - exitLeadMs).coerceAtLeast(shownLine.startMs + 200L),
                                            positionMsProvider = vsyncProvider,
                                            dotDiameter = 18.dp,
                                            centered = true,
                                            calm = LocalReducedMotion.current || state.renderingBudget == RenderingBudget.ULTRA,
                                            tint = Color.White
                                        )
                                    } else {
                                        LyricMotionLine(
                                            line = shownLine,
                                            positionMsProvider = vsyncProvider,
                                            style = TextStyle(
                                                fontFamily = CalSansFontFamily,
                                                fontSize = LokalType.Hero,
                                                lineHeight = 38.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                shadow = Shadow(color = Color.White.copy(alpha = 0.42f), blurRadius = 24f)
                                            ),
                                            sungColor = Color.White,
                                            unsungColor = Color.White.copy(alpha = 0.36f),
                                            textAlign = TextAlign.Center,
                                            timing = state.prioritizeSyllableLyrics,
                                            lightweight = state.renderingBudget != RenderingBudget.FULL,
                                            modifier = Modifier.padding(horizontal = 8.dp)
                                        )
                                    }

                                    val bgText = if (shownLine.isGap) null else (shownLine.backgroundText?.takeIf { it.isNotBlank() } ?: activeStandaloneBg?.text)
                                    val bgWords = if (shownLine.backgroundWords.isNotEmpty()) shownLine.backgroundWords else activeStandaloneBg?.words.orEmpty()
                                    if (!bgText.isNullOrBlank()) {
                                        Spacer(Modifier.height(6.dp))
                                        if (bgWords.isNotEmpty() && state.prioritizeSyllableLyrics) {
                                            LyricMotionLine(
                                                line = LyricsLine(startMs = bgWords.first().startMs, endMs = bgWords.last().endMs, text = bgText, words = bgWords, isBacking = true),
                                                positionMsProvider = vsyncProvider,
                                                style = TextStyle(
                                                    fontFamily = CalSansFontFamily,
                                                    fontSize = 17.sp,
                                                    lineHeight = 22.sp,
                                                    fontStyle = FontStyle.Italic,
                                                    fontWeight = FontWeight.Medium,
                                                    shadow = Shadow(color = Color.Black.copy(alpha = 0.6f), blurRadius = 12f)
                                                ),
                                                sungColor = Color.White.copy(alpha = 0.90f),
                                                unsungColor = Color.White.copy(alpha = 0.36f),
                                                textAlign = TextAlign.Center,
                                                timing = true,
                                                lightweight = state.renderingBudget != RenderingBudget.FULL
                                            )
                                        } else {
                                            Text(
                                                text = bgText,
                                                fontFamily = CalSansFontFamily,
                                                fontSize = 17.sp,
                                                lineHeight = 22.sp,
                                                fontStyle = FontStyle.Italic,
                                                fontWeight = FontWeight.Medium,
                                                color = Color.White.copy(alpha = 0.84f),
                                                textAlign = TextAlign.Center
                                            )
                                        }
                                    }

                                    if (state.showLyricsTranslation && !shownLine.translation.isNullOrBlank()) {
                                        Spacer(Modifier.height(8.dp))
                                        Text(
                                            text = shownLine.translation,
                                            fontSize = LokalType.Title,
                                            color = Color.White.copy(alpha = 0.78f),
                                            textAlign = TextAlign.Center
                                        )
                                    }
                                    if (state.showLyricsRomanization && !shownLine.romanization.isNullOrBlank()) {
                                        Spacer(Modifier.height(6.dp))
                                        Text(
                                            text = shownLine.romanization,
                                            fontFamily = DMMonoFontFamily,
                                            fontSize = LokalType.Body,
                                            color = Color.White.copy(alpha = 0.64f),
                                            textAlign = TextAlign.Center
                                        )
                                    }
                                }
                            }
                        }

                        if (nextLine != null && !nextLine.isGap) {
                            Text(
                                text = nextLine.text,
                                fontFamily = CalSansFontFamily,
                                fontSize = LokalType.TitleLarge,
                                lineHeight = 25.sp,
                                color = Color.White.copy(alpha = 0.38f),
                                textAlign = TextAlign.Center,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(top = 6.dp)
                            )
                        }
                    }
                }

                // Fixed-height Tap-to-Hide Transport: fades alpha without collapsing height so lyrics never drop
                Column(
                    modifier = Modifier
                        .widthIn(max = 460.dp)
                        .fillMaxWidth()
                        .padding(top = 8.dp)
                        .graphicsLayer { alpha = controlsAlpha },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    val dur = clock.durationMs.takeIf { it > 0 } ?: state.durationMs.coerceAtLeast(1L)
                    var drag by remember(track.id) { mutableStateOf<Float?>(null) }
                    Slider(
                        value = drag ?: (clock.positionMs.toFloat() / dur.toFloat()).coerceIn(0f, 1f),
                        enabled = controlsVisible,
                        onValueChange = { if (controlsVisible) drag = it },
                        onValueChangeFinished = {
                            if (controlsVisible) {
                                drag?.let { controller.seekTo((it * dur).toLong()) }
                            }
                            drag = null
                        },
                        colors = SliderDefaults.colors(
                            thumbColor = Color.White,
                            activeTrackColor = Color.White,
                            inactiveTrackColor = Color.White.copy(alpha = 0.22f),
                            disabledThumbColor = Color.White,
                            disabledActiveTrackColor = Color.White,
                            disabledInactiveTrackColor = Color.White.copy(alpha = 0.22f)
                        )
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        SpringTransportPad(
                            modifier = Modifier.size(width = 56.dp, height = 46.dp),
                            onClick = { if (controlsVisible) controller.previousTrack() }
                        ) {
                            Icon(Icons.Default.SkipPrevious, "Previous", tint = Color.White, modifier = Modifier.size(22.dp))
                        }
                        Box(
                            modifier = Modifier
                                .width(playWidth)
                                .height(50.dp)
                                .clip(RoundedCornerShape(playRadius))
                                .background(Color.White)
                                .then(if (controlsVisible) Modifier.clickable { controller.togglePlayPause() } else Modifier),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                if (state.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                "Play/Pause",
                                tint = Color(0xFF0A0A0C),
                                modifier = Modifier.size(24.dp)
                            )
                        }
                        SpringTransportPad(
                            modifier = Modifier.size(width = 56.dp, height = 46.dp),
                            onClick = { if (controlsVisible) controller.nextTrack() }
                        ) {
                            Icon(Icons.Default.SkipNext, "Next", tint = Color.White, modifier = Modifier.size(22.dp))
                        }
                    }
                    Text(
                        text = "Tap anywhere to hide or reveal controls",
                        fontSize = LokalType.Caption,
                        color = Color.White.copy(alpha = 0.42f),
                        modifier = Modifier.padding(bottom = 10.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun SpaceToggleChip(label: String, active: Boolean, onClick: () -> Unit) {
    val palette = LocalLokalPalette.current
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(if (active) palette.accent else Color.White.copy(alpha = 0.10f))
            .border(1.dp, if (active) Color.Transparent else Color.White.copy(alpha = 0.16f), RoundedCornerShape(50))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp)
    ) {
        Text(
            text = label,
            fontSize = LokalType.Small,
            fontWeight = FontWeight.Medium,
            color = if (active) palette.onAccent else Color.White
        )
    }
}

// ===================== RIGHT STAGE PANELS =====================

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LyricsStagePanel(
    state: LokalUiState,
    controller: PlayerController,
    hasSyncedLyrics: Boolean,
    onOpenSpace: () -> Unit,
    onImportLyrics: () -> Unit
) {
    val palette = LocalLokalPalette.current
    val doc = state.lyricsDocument
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    var showSourceSheet by remember { mutableStateOf(false) }
    var showSearchSheet by remember { mutableStateOf(false) }
    var autoFollow by remember { mutableStateOf(true) }
    var lastUserScrollMs by remember { mutableLongStateOf(0L) }
    val isUserDragging by listState.interactionSource.collectIsDraggedAsState()
    var lyricsViewportHeightPx by remember { mutableIntStateOf(600) }

    // Only pause auto-follow on genuine USER drags (never on programmatic animateScrollToItem!).
    LaunchedEffect(isUserDragging) {
        if (isUserDragging) {
            autoFollow = false
            lastUserScrollMs = System.currentTimeMillis()
        } else if (!autoFollow && lastUserScrollMs > 0L) {
            delay(3200L)
            autoFollow = true
        }
    }

    // (Auto-follow uses filtered `displayLines` index below so backing rows never shift scroll targets.)

    val timingLabel = when {
        doc == null -> "Not found"
        doc.wordSynced -> "Syllable"
        doc.synced -> "Line"
        else -> "Plain"
    }

    // 1:1 Flutter Lyrics Header
    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Lyrics",
                fontFamily = CalSansFontFamily,
                fontSize = 13.sp,
                letterSpacing = 0.6.sp,
                color = Color.White.copy(alpha = 0.60f)
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.horizontalScroll(rememberScrollState())
            ) {
                IconButton(onClick = onImportLyrics, modifier = Modifier.size(34.dp)) {
                    Icon(Icons.Default.UploadFile, "Import lyrics", tint = Color.White.copy(alpha = 0.78f), modifier = Modifier.size(19.dp))
                }
                if (hasSyncedLyrics) {
                    IconButton(onClick = onOpenSpace, modifier = Modifier.size(34.dp)) {
                        Icon(Icons.Default.OpenInFull, "Space — immersive lyrics", tint = Color.White.copy(alpha = 0.78f), modifier = Modifier.size(18.dp))
                    }
                }
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .clickable { showSourceSheet = true }
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(Icons.Default.Tune, "Lyrics source", tint = Color.White.copy(alpha = 0.80f), modifier = Modifier.size(18.dp))
                    Text(timingLabel, fontSize = 12.sp, color = Color.White.copy(alpha = 0.78f))
                }
                IconButton(
                    onClick = {
                        controller.setLyricsDisplayPrefs(
                            showTranslation = !state.showLyricsTranslation,
                            showRomanization = false
                        )
                    },
                    modifier = Modifier.size(34.dp)
                ) {
                    Icon(
                        Icons.Default.Translate,
                        "Translate lyrics",
                        tint = if (state.showLyricsTranslation) palette.accent else Color.White.copy(alpha = 0.68f),
                        modifier = Modifier.size(19.dp)
                    )
                }
                IconButton(
                    onClick = {
                        controller.setLyricsDisplayPrefs(
                            showRomanization = !state.showLyricsRomanization,
                            showTranslation = false
                        )
                    },
                    modifier = Modifier.size(34.dp)
                ) {
                    Icon(
                        Icons.Default.Abc,
                        "Romanize lyrics",
                        tint = if (state.showLyricsRomanization) palette.accent else Color.White.copy(alpha = 0.68f),
                        modifier = Modifier.size(22.dp)
                    )
                }
                IconButton(onClick = { showSearchSheet = true }, modifier = Modifier.size(34.dp)) {
                    Icon(Icons.Default.Search, "Search online", tint = Color.White.copy(alpha = 0.78f), modifier = Modifier.size(19.dp))
                }
            }
        }

        if (state.lyricsLoading && doc == null) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = Color.White.copy(alpha = 0.75f), strokeWidth = 2.5.dp, modifier = Modifier.size(28.dp))
            }
        } else if (doc == null || (doc.lines.isEmpty() && doc.plainText.isBlank())) {
            Column(
                modifier = Modifier.fillMaxSize().padding(20.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    "No lyrics found",
                    fontFamily = CalSansFontFamily,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.White.copy(alpha = 0.85f)
                )
                Spacer(Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(
                        onClick = { showSearchSheet = true },
                        shape = RoundedCornerShape(50),
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = Color.White.copy(alpha = 0.16f),
                            contentColor = Color.White
                        )
                    ) {
                        Icon(Icons.Default.Search, null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Search online", fontWeight = FontWeight.SemiBold)
                    }
                    OutlinedButton(onClick = onImportLyrics, shape = RoundedCornerShape(50)) {
                        Text("Import .lrc", color = Color.White)
                    }
                }
            }
        } else if (doc.lines.isNotEmpty() && doc.synced) {
            val clock by controller.clockState.collectAsStateWithLifecycle()
            val desktopEase = remember { CubicBezierEasing(0.41f, 0f, 0.12f, 0.99f) }
            val rawActiveIdx = clock.activeLyricLineIndex ?: -1
            val displayLines = remember(doc.lines, state.durationMs, state.crossfadeSec) {
                val out = mutableListOf<Triple<Int, LyricsLine, LyricsLine?>>()
                var i = 0
                while (i < doc.lines.size) {
                    val l = doc.lines[i]
                    if (l.isBacking && !l.isGap && out.isNotEmpty() && !out.last().second.isGap) {
                        val prev = out.removeAt(out.lastIndex)
                        out.add(Triple(prev.first, prev.second, l))
                    } else {
                        out.add(Triple(i, l, null))
                    }
                    i++
                }
                // 1:1 Desktop Electron `withOutroBreak`: append outro 3-dots gap when >= 4s remain after last known vocal end
                val lastSung = out.lastOrNull { !it.second.isGap }?.second
                if (lastSung != null && out.lastOrNull()?.second?.isGap != true && state.durationMs > 0L) {
                    val hasKnownEnd = lastSung.words.isNotEmpty() || lastSung.backgroundWords.isNotEmpty() || lastSung.endStated
                    if (hasKnownEnd) {
                        val maxEnd = out.filter { !it.second.isGap }.maxOfOrNull { entry ->
                            val l = entry.second
                            maxOf(
                                l.words.lastOrNull()?.endMs ?: (if (l.endStated) l.endMs else null) ?: -1L,
                                l.backgroundWords.lastOrNull()?.endMs ?: -1L
                            )
                        } ?: -1L
                        val fadeMs = if (state.crossfadeSec > 0) state.crossfadeSec * 1000L else 0L
                        val outroEnd = state.durationMs - fadeMs
                        if (maxEnd > lastSung.startMs && outroEnd - maxEnd >= 4_000L) {
                            out.add(
                                Triple(
                                    doc.lines.size,
                                    LyricsLine(
                                        startMs = maxEnd,
                                        endMs = outroEnd,
                                        text = "",
                                        words = emptyList(),
                                        isGap = true,
                                        endStated = true
                                    ),
                                    null
                                )
                            )
                        }
                    }
                }
                out
            }
            val activeDisplayIdx = remember(displayLines, rawActiveIdx, clock.positionMs) {
                val lastEntry = displayLines.lastOrNull()
                if (lastEntry != null && lastEntry.first == doc.lines.size && lastEntry.second.isGap && clock.positionMs >= lastEntry.second.startMs) {
                    displayLines.lastIndex
                } else if (rawActiveIdx < 0) {
                    -1
                } else {
                    var best = 0
                    for (idx in displayLines.indices) {
                        if (displayLines[idx].first <= rawActiveIdx) best = idx
                    }
                    best
                }
            }
            val lyricSungColor = remember(state.currentTrack?.album, palette.accent) {
                val base = ambientColorForSeed(state.currentTrack?.let { "${it.artist}:${it.album}" }, palette.accent)
                androidx.compose.ui.graphics.lerp(base, Color.White, 0.72f)
            }
            LaunchedEffect(activeDisplayIdx, autoFollow, lyricsViewportHeightPx) {
                if (autoFollow && activeDisplayIdx >= 0 && activeDisplayIdx < displayLines.size) {
                    val anchorOffset = -(lyricsViewportHeightPx * 0.26f).toInt()
                    listState.animateScrollToItem(index = activeDisplayIdx, scrollOffset = anchorOffset)
                }
            }
            val isBrowsing = !autoFollow || isUserDragging
            BoxWithConstraints(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
                    .drawWithContent {
                        drawContent()
                        drawRect(
                            brush = Brush.verticalGradient(
                                0.00f to Color.Transparent,
                                0.07f to Color.Black,
                                0.90f to Color.Black,
                                1.00f to Color.Transparent
                            ),
                            blendMode = BlendMode.DstIn
                        )
                    }
            ) {
                LaunchedEffect(constraints.maxHeight) {
                    if (constraints.maxHeight > 0) lyricsViewportHeightPx = constraints.maxHeight
                }
                LazyColumn(
                    state = listState,
                    contentPadding = PaddingValues(top = 96.dp, bottom = 260.dp),
                    verticalArrangement = Arrangement.spacedBy(20.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    itemsIndexed(displayLines, key = { _, entry -> "${entry.first}_${entry.second.startMs}_${entry.second.isGap}" }) { displayIdx, entry ->
                        val line = entry.second
                        val standaloneBg = entry.third
                        val d = if (activeDisplayIdx >= 0) abs(displayIdx - activeDisplayIdx) else displayIdx
                        val isCurrent = displayIdx == activeDisplayIdx

                        // 1:1 Desktop Electron collapsible 3-dots liquid metaball instrumental interlude row
                        if (line.isGap) {
                            val isOutro = displayIdx == displayLines.lastIndex && displayLines.none { it.first > entry.first && !it.second.isGap }
                            val nextSungStart = displayLines.drop(displayIdx + 1).firstOrNull { !it.second.isGap }?.second?.startMs
                            val breakEnd = line.endMs ?: nextSungStart ?: (line.startMs + 4000L)
                            val exitLeadMs = if (isOutro) 50L else 340L
                            val dotsEndMs = (breakEnd - exitLeadMs).coerceAtLeast(line.startMs + 200L)

                            val gapHeight by animateDpAsState(
                                targetValue = if (isCurrent) 42.dp else 0.dp,
                                animationSpec = tween(420, easing = desktopEase),
                                label = "gapRowHeight"
                            )
                            val gapAlpha by animateFloatAsState(
                                targetValue = if (isCurrent) 1f else 0f,
                                animationSpec = tween(360, easing = desktopEase),
                                label = "gapRowAlpha"
                            )
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(gapHeight)
                                    .graphicsLayer { alpha = gapAlpha }
                                    .clipToBounds(),
                                contentAlignment = Alignment.CenterStart
                            ) {
                                if (gapAlpha > 0.01f) {
                                    val gapVsyncState = rememberVsyncPositionMsState(
                                        positionMs = clock.positionMs,
                                        anchorUptimeMs = clock.positionAnchorUptimeMs,
                                        isPlaying = state.isPlaying,
                                        playbackSpeed = state.playbackSpeed,
                                        enabled = !LocalReducedMotion.current
                                    )
                                    LyricBreakDots(
                                        startMs = line.startMs,
                                        endMs = dotsEndMs,
                                        positionMsProvider = remember(gapVsyncState) { { gapVsyncState.value } },
                                        dotDiameter = 14.dp,
                                        centered = false,
                                        calm = LocalReducedMotion.current || state.renderingBudget == RenderingBudget.ULTRA,
                                        tint = Color.White
                                    )
                                }
                            }
                            return@itemsIndexed
                        }

                        // 1:1 Desktop Electron distance falloff: alpha [1, 0.62, 0.50, 0.42, 0.34], blur [0, 0.7, 1.1, 1.6, 2.2]dp, scale 1.0 -> 0.965
                        // Constant 28.sp font size across ALL lines prevents text re-wrapping/jump on line change!
                        val targetAlpha = if (isBrowsing) 0.82f else when (d) {
                            0 -> 1.0f
                            1 -> 0.62f
                            2 -> 0.50f
                            3 -> 0.42f
                            else -> 0.34f
                        }
                        val targetScale = if (isCurrent || isBrowsing) 1.0f else 0.965f
                        val targetBlur = if (isBrowsing || state.renderingBudget != RenderingBudget.FULL || Build.VERSION.SDK_INT < Build.VERSION_CODES.S) 0f else when (d) {
                            0 -> 0f
                            1 -> 0.7f
                            2 -> 1.1f
                            3 -> 1.6f
                            else -> 2.2f
                        }
                        val lineAlpha by animateFloatAsState(targetAlpha, tween(420, easing = desktopEase), label = "lyricAlpha")
                        val lineScale by animateFloatAsState(targetScale, tween(420, easing = desktopEase), label = "lyricScale")
                        val lineBlur by animateFloatAsState(targetBlur, tween(420, easing = desktopEase), label = "lyricBlur")
                        val lineColor by animateColorAsState(
                            targetValue = if (isCurrent) lyricSungColor else Color.White.copy(alpha = 0.88f),
                            animationSpec = tween(420, easing = desktopEase),
                            label = "lyricColor"
                        )

                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .then(
                                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && lineBlur > 0.05f) {
                                        Modifier.blur(lineBlur.dp)
                                    } else Modifier
                                )
                                .graphicsLayer {
                                    alpha = lineAlpha
                                    scaleX = lineScale
                                    scaleY = lineScale
                                    transformOrigin = TransformOrigin(0f, 0.5f)
                                }
                                .clip(RoundedCornerShape(LokalRadius.Md))
                                .clickable {
                                    autoFollow = true
                                    controller.seekTo(line.startMs)
                                }
                                .padding(vertical = 2.dp)
                        ) {
                            val activeVsyncProvider: () -> Long = if (isCurrent && (line.words.isNotEmpty() || line.backgroundWords.isNotEmpty() || (standaloneBg?.words?.isNotEmpty() == true)) && state.prioritizeSyllableLyrics) {
                                val st = rememberVsyncPositionMsState(
                                    positionMs = clock.positionMs,
                                    anchorUptimeMs = clock.positionAnchorUptimeMs,
                                    isPlaying = state.isPlaying,
                                    playbackSpeed = state.playbackSpeed,
                                    enabled = !LocalReducedMotion.current
                                )
                                remember(st) { { st.value } }
                            } else {
                                remember(clock.positionMs) { { clock.positionMs } }
                            }

                            if (isCurrent && line.words.isNotEmpty() && state.prioritizeSyllableLyrics) {
                                LyricMotionLine(
                                    line = line,
                                    positionMsProvider = activeVsyncProvider,
                                    style = TextStyle(
                                        fontFamily = CalSansFontFamily,
                                        fontSize = 28.sp,
                                        lineHeight = 35.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        shadow = Shadow(color = lyricSungColor.copy(alpha = 0.38f), blurRadius = 20f)
                                    ),
                                    sungColor = lyricSungColor,
                                    unsungColor = Color(0x6BFFFFFF),
                                    timing = true,
                                    lightweight = state.renderingBudget != RenderingBudget.FULL
                                )
                            } else {
                                Text(
                                    text = line.text,
                                    fontFamily = CalSansFontFamily,
                                    color = lineColor,
                                    fontSize = 28.sp,
                                    lineHeight = 35.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    style = if (isCurrent) TextStyle(shadow = Shadow(color = lyricSungColor.copy(alpha = 0.34f), blurRadius = 16f)) else LocalTextStyle.current
                                )
                            }

                            // Backing vocals / adlibs rendered smoothly in-place (zero vertical height jump on line handover!)
                            val bgText = line.backgroundText?.takeIf { it.isNotBlank() } ?: standaloneBg?.text
                            val bgWords = if (line.backgroundWords.isNotEmpty()) line.backgroundWords else standaloneBg?.words.orEmpty()
                            if (!bgText.isNullOrBlank()) {
                                val bgAlpha by animateFloatAsState(
                                    targetValue = if (isCurrent) 0.88f else 0.44f,
                                    animationSpec = tween(420, easing = desktopEase),
                                    label = "bgVocalAlpha"
                                )
                                val bgShiftDp by animateDpAsState(
                                    targetValue = if (isCurrent) 0.dp else 2.dp,
                                    animationSpec = tween(420, easing = desktopEase),
                                    label = "bgVocalShift"
                                )
                                Box(
                                    modifier = Modifier
                                        .padding(top = 5.dp)
                                        .graphicsLayer {
                                            alpha = bgAlpha
                                            translationY = bgShiftDp.toPx()
                                        }
                                ) {
                                    if (isCurrent && bgWords.isNotEmpty() && state.prioritizeSyllableLyrics) {
                                        LyricMotionLine(
                                            line = LyricsLine(startMs = bgWords.first().startMs, endMs = bgWords.last().endMs, text = bgText, words = bgWords, isBacking = true),
                                            positionMsProvider = activeVsyncProvider,
                                            style = TextStyle(
                                                fontFamily = CalSansFontFamily,
                                                fontSize = 17.sp,
                                                lineHeight = 22.sp,
                                                fontStyle = FontStyle.Italic,
                                                fontWeight = FontWeight.SemiBold
                                            ),
                                            sungColor = lyricSungColor,
                                            unsungColor = Color.White.copy(alpha = 0.42f),
                                            timing = true,
                                            lightweight = state.renderingBudget != RenderingBudget.FULL
                                        )
                                    } else {
                                        Text(
                                            text = bgText,
                                            fontFamily = CalSansFontFamily,
                                            fontSize = 17.sp,
                                            lineHeight = 22.sp,
                                            fontStyle = FontStyle.Italic,
                                            fontWeight = FontWeight.SemiBold,
                                            color = lineColor
                                        )
                                    }
                                }
                            }
                            if (state.showLyricsTranslation && !line.translation.isNullOrBlank()) {
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    line.translation,
                                    fontFamily = CalSansFontFamily,
                                    fontSize = 17.sp,
                                    lineHeight = 22.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Color.White.copy(alpha = if (isCurrent) 0.82f else 0.72f)
                                )
                            }
                            if (state.showLyricsRomanization && !line.romanization.isNullOrBlank()) {
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    line.romanization,
                                    fontFamily = DMMonoFontFamily,
                                    fontSize = 14.sp,
                                    color = Color.White.copy(alpha = 0.56f)
                                )
                            }
                        }
                    }
                }
            }
        } else {
            Text(
                text = doc.plainText,
                fontFamily = CalSansFontFamily,
                color = Color.White,
                fontSize = 26.sp,
                lineHeight = 35.sp,
                fontWeight = FontWeight.ExtraBold,
                modifier = Modifier.verticalScroll(rememberScrollState()).padding(top = 24.dp, bottom = 40.dp)
            )
        }
    }

    // Lyrics Source Selector Bottom Sheet (1:1 Flutter LyricsSourceButton)
    if (showSourceSheet) {
        val track = state.currentTrack
        ModalBottomSheet(
            onDismissRequest = { showSourceSheet = false },
            containerColor = palette.surfaceCard,
            dragHandle = { BottomSheetDefaults.DragHandle(color = Color.White.copy(alpha = 0.24f)) }
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("Lyrics source", style = MaterialTheme.typography.titleLarge, color = palette.textPrimary)
                val providerDisplay = when {
                    doc?.provider == "local:sidecar" -> "Local (Sidecar)"
                    doc?.provider == "local:embedded" -> "Local (Embedded)"
                    doc?.provider.isNullOrBlank() -> "Auto"
                    else -> doc!!.provider
                }
                Text(
                    "$providerDisplay · $timingLabel",
                    fontSize = LokalType.Small,
                    color = palette.accent,
                    fontWeight = FontWeight.SemiBold
                )
                if (track != null) {
                    ListItem(
                        headlineContent = { Text("Refresh search", color = palette.textPrimary) },
                        supportingContent = { Text("Search this source again; keep existing lyrics on a miss.", color = palette.textSecondary, fontSize = 12.sp) },
                        leadingContent = { Icon(Icons.Default.Refresh, null, tint = palette.accent) },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                        modifier = Modifier
                            .clip(RoundedCornerShape(LokalRadius.Md))
                            .clickable {
                                controller.loadLyricsFromProvider(track, state.lyricsProviderOverride, forceRefresh = true)
                                showSourceSheet = false
                            }
                    )
                }
                HorizontalDivider(color = palette.border)
                listOf(
                    "local" to "Local (Embedded / Sidecar)",
                    "auto" to "Automatic (All 8 sources)",
                    "binilyrics" to "BiniLyrics",
                    "betterlyrics" to "BetterLyrics",
                    "betterlyrics_qq" to "BetterLyrics QQ",
                    "lyricsplus" to "LyricsPlus (3 mirrors)",
                    "unison" to "Unison",
                    "lrclib" to "LRCLIB",
                    "kugou" to "Kugou",
                    "lyricsovh" to "Lyrics.ovh"
                ).forEach { (id, label) ->
                    val selected = state.lyricsProviderOverride == id ||
                        (id == "local" && doc?.provider?.startsWith("local", ignoreCase = true) == true) ||
                        (id != "auto" && id != "local" && doc?.provider.equals(id, ignoreCase = true))
                    ListItem(
                        headlineContent = { Text(label, color = palette.textPrimary, fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal) },
                        trailingContent = { if (selected) Icon(Icons.Default.CheckCircle, null, tint = palette.accent) },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                        modifier = Modifier
                            .clip(RoundedCornerShape(LokalRadius.Md))
                            .clickable {
                                if (track != null) {
                                    controller.loadLyricsFromProvider(track, id, forceRefresh = true)
                                }
                                showSourceSheet = false
                            }
                    )
                }
            }
        }
    }

    // Manual Online Lyrics Search Sheet (1:1 Flutter OnlineLyricsSearchSheet)
    if (showSearchSheet) {
        val track = state.currentTrack
        var titleQuery by remember(track?.id) { mutableStateOf(track?.title.orEmpty()) }
        var artistQuery by remember(track?.id) { mutableStateOf(track?.artist.orEmpty()) }
        var results by remember { mutableStateOf<List<LyricsSearchCandidate>>(emptyList()) }
        var searching by remember { mutableStateOf(false) }

        LaunchedEffect(showSearchSheet) {
            if (titleQuery.isNotBlank()) {
                searching = true
                results = controller.searchLyricsOnline("$artistQuery $titleQuery", artistQuery, titleQuery)
                searching = false
            }
        }

        ModalBottomSheet(
            onDismissRequest = { showSearchSheet = false },
            containerColor = palette.surfaceCard,
            dragHandle = { BottomSheetDefaults.DragHandle(color = Color.White.copy(alpha = 0.24f)) }
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("Search online lyrics", style = MaterialTheme.typography.titleLarge, color = palette.textPrimary)
                OutlinedTextField(
                    value = titleQuery,
                    onValueChange = { titleQuery = it },
                    label = { Text("Title") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = artistQuery,
                    onValueChange = { artistQuery = it },
                    label = { Text("Artist") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Button(
                    onClick = {
                        scope.launch {
                            searching = true
                            results = controller.searchLyricsOnline("$artistQuery $titleQuery", artistQuery, titleQuery)
                            searching = false
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = palette.accent, contentColor = palette.onAccent),
                    shape = RoundedCornerShape(50),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Search", fontWeight = FontWeight.SemiBold)
                }
                if (searching) {
                    Box(modifier = Modifier.fillMaxWidth().padding(20.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = palette.accent)
                    }
                } else {
                    LazyColumn(modifier = Modifier.heightIn(max = 280.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        itemsIndexed(results) { _, cand ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(LokalRadius.Md))
                                    .background(Color.White.copy(alpha = 0.06f))
                                    .clickable {
                                        if (track != null) controller.applyLyricsCandidate(track, cand)
                                        showSearchSheet = false
                                    }
                                    .padding(12.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(cand.title, color = palette.textPrimary, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text("${cand.artist} · ${cand.album}", color = palette.textSecondary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                Text(
                                    if (cand.synced) "SYNCED" else "PLAIN",
                                    fontFamily = DMMonoFontFamily,
                                    fontSize = 10.sp,
                                    color = if (cand.synced) palette.accent else palette.textMuted
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun QueueStagePanel(state: LokalUiState, controller: PlayerController) {
    val palette = LocalLokalPalette.current
    val listState = rememberLazyListState()
    val haptic = LocalHapticFeedback.current
    var draggingIdx by remember { mutableIntStateOf(-1) }
    var dragOffset by remember { mutableFloatStateOf(0f) }
    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Up Next", fontFamily = CalSansFontFamily, fontSize = LokalType.TitleLarge, color = Color.White)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "${(state.currentIndex + 1).coerceAtLeast(0)} / ${state.queue.size}",
                    fontFamily = DMMonoFontFamily,
                    fontSize = LokalType.Small,
                    color = Color.White.copy(alpha = 0.62f)
                )
                Text(
                    "Clear",
                    fontSize = LokalType.Small,
                    color = palette.danger,
                    modifier = Modifier.clickable { controller.clearQueue() }
                )
            }
        }
        HorizontalDivider(color = Color.White.copy(alpha = 0.12f))
        LazyColumn(
            state = listState,
            contentPadding = PaddingValues(vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            itemsIndexed(state.queue) { idx, item ->
                val isCur = idx == state.currentIndex
                val lifted = idx == draggingIdx
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .zIndex(if (lifted) 1f else 0f)
                        .graphicsLayer {
                            translationY = if (lifted) dragOffset else 0f
                            val lift = if (lifted) 1.03f else 1f
                            scaleX = lift
                            scaleY = lift
                            shadowElevation = if (lifted) 16.dp.toPx() else 0f
                            shape = RoundedCornerShape(LokalRadius.Md)
                            clip = false
                        }
                        .clip(RoundedCornerShape(LokalRadius.Md))
                        .background(
                            when {
                                lifted -> Color(0xFF26242B)
                                isCur -> Color.White.copy(alpha = 0.09f)
                                else -> Color.Transparent
                            }
                        )
                        .clickable { controller.jumpToQueueIndex(idx) }
                        .padding(horizontal = 8.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        "${idx + 1}",
                        fontFamily = DMMonoFontFamily,
                        fontSize = LokalType.Caption,
                        color = if (isCur) palette.accent else Color.White.copy(alpha = 0.45f),
                        modifier = Modifier.width(20.dp),
                        textAlign = TextAlign.Center
                    )
                    TrackArtwork(artworkUri = item.artworkUri, size = 38.dp, cornerRadius = LokalRadius.Sm, seed = item.album)
                    Column(modifier = Modifier.weight(1f)) {
                        Text(item.title, fontSize = LokalType.BodyLarge, fontWeight = FontWeight.Medium, color = if (isCur) palette.accent else Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("${item.artist} · ${formatTrackSpec(item)}", fontSize = LokalType.Small, color = Color.White.copy(alpha = 0.60f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    IconButton(onClick = { controller.removeFromQueue(idx) }, modifier = Modifier.size(30.dp)) {
                        Icon(Icons.Default.Close, "Remove", tint = Color.White.copy(alpha = 0.45f), modifier = Modifier.size(16.dp))
                    }
                    Icon(
                        imageVector = Icons.Default.DragHandle,
                        contentDescription = "Hold and drag to reorder",
                        tint = Color.White.copy(alpha = if (lifted) 0.9f else 0.45f),
                        modifier = Modifier
                            .size(30.dp)
                            .padding(4.dp)
                            .pointerInput(Unit) {
                                detectDragGesturesAfterLongPress(
                                    onDragStart = {
                                        draggingIdx = idx
                                        dragOffset = 0f
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    },
                                    onDrag = { change, amount ->
                                        change.consume()
                                        dragOffset += amount.y
                                        val items = listState.layoutInfo.visibleItemsInfo
                                        val cur = items.firstOrNull { it.index == draggingIdx }
                                        if (cur != null) {
                                            val center = cur.offset + cur.size / 2f + dragOffset
                                            val target = items.firstOrNull {
                                                it.index != draggingIdx && center >= it.offset && center <= it.offset + it.size
                                            }
                                            if (target != null) {
                                                controller.moveQueueItem(draggingIdx, target.index)
                                                dragOffset += (cur.offset - target.offset).toFloat()
                                                draggingIdx = target.index
                                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            }
                                        }
                                    },
                                    onDragEnd = { draggingIdx = -1; dragOffset = 0f },
                                    onDragCancel = { draggingIdx = -1; dragOffset = 0f }
                                )
                            }
                    )
                }
                HorizontalDivider(color = Color.White.copy(alpha = 0.06f))
            }
        }
    }
}

@Composable
private fun EqStagePanel(state: LokalUiState, controller: PlayerController) {
    val palette = LocalLokalPalette.current
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("10-Band EQ & AutoEQ", fontFamily = CalSansFontFamily, fontSize = LokalType.TitleLarge, color = Color.White)
                Text("Android DSP · Honestly reported as Non-Bit-Perfect", fontSize = LokalType.Small, color = Color.White.copy(alpha = 0.60f))
            }
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(if (state.eqEnabled) palette.accent else Color.White.copy(alpha = 0.14f))
                    .clickable { controller.setEqEnabled(!state.eqEnabled) }
                    .padding(horizontal = 14.dp, vertical = 7.dp)
            ) {
                Text(
                    if (state.eqEnabled) "Active" else "Bypassed",
                    fontSize = LokalType.Small,
                    fontWeight = FontWeight.SemiBold,
                    color = if (state.eqEnabled) palette.onAccent else Color.White
                )
            }
        }

        // Presets
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            state.eqCatalog.presets.forEach { preset ->
                val active = state.eqEnabled && state.activeEqPresetId == preset.id
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(if (active) palette.accent else Color.White.copy(alpha = 0.10f))
                        .clickable { controller.selectEqPreset(preset) }
                        .padding(horizontal = 12.dp, vertical = 7.dp)
                ) {
                    Text(preset.name, fontSize = LokalType.Small, fontWeight = FontWeight.Medium, color = if (active) palette.onAccent else Color.White)
                }
            }
        }

        // 10 Band Sliders
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            state.eqCatalog.bands.forEach { band ->
                val gain = state.customEqGainsDb.getOrElse(band.index) { 0f }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(band.label, fontFamily = DMMonoFontFamily, fontSize = LokalType.Caption, color = Color.White.copy(alpha = 0.72f), modifier = Modifier.width(38.dp))
                    Slider(
                        value = gain,
                        onValueChange = { controller.setEqBandGain(band.index, it) },
                        valueRange = -12f..12f,
                        modifier = Modifier.weight(1f),
                        colors = SliderDefaults.colors(
                            thumbColor = palette.accent,
                            activeTrackColor = palette.accent,
                            inactiveTrackColor = Color.White.copy(alpha = 0.16f)
                        )
                    )
                    Text("%+.1f".format(gain), fontFamily = DMMonoFontFamily, fontSize = LokalType.Caption, color = palette.accent, modifier = Modifier.width(40.dp), textAlign = TextAlign.End)
                }
            }
        }

        // AutoEQ Headphone Profiles
        Text("AutoEQ Headphone Compensation", fontSize = LokalType.Small, fontWeight = FontWeight.Medium, color = Color.White.copy(alpha = 0.62f))
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            LOKAL_AUTO_EQ_PROFILES.chunked(2).forEach { pair ->
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    pair.forEach { hp ->
                        val active = state.eqEnabled && state.activeEqPresetId == "autoeq_${hp.id}"
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(LokalRadius.Md))
                                .background(if (active) palette.accent else Color.White.copy(alpha = 0.09f))
                                .clickable { controller.applyAutoEqProfile(hp) }
                                .padding(horizontal = 12.dp, vertical = 9.dp)
                        ) {
                            Text("${hp.brand} ${hp.model}", fontSize = LokalType.Small, fontWeight = FontWeight.SemiBold, color = if (active) palette.onAccent else Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(hp.formFactor, fontSize = LokalType.Caption, color = if (active) palette.onAccent.copy(alpha = 0.75f) else Color.White.copy(alpha = 0.60f))
                        }
                    }
                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun SignalStagePanel(verdict: SignalPathVerdict?) {
    val palette = LocalLokalPalette.current
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("HONEST SIGNAL TELEMETRY", fontFamily = DMMonoFontFamily, fontSize = LokalType.Caption, color = palette.accent)
        if (verdict == null) {
            Text("Play any track to inspect the active audio signal path.", color = Color.White.copy(alpha = 0.65f))
            return
        }
        Text(verdict.verdictTitle, fontFamily = CalSansFontFamily, fontSize = LokalType.Heading, color = Color.White)
        Text(verdict.verdictDetail, fontSize = LokalType.Body, color = Color.White.copy(alpha = 0.70f))
        HorizontalDivider(color = Color.White.copy(alpha = 0.12f))

        verdict.stages.forEachIndexed { idx, st ->
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                    Text("0${idx + 1}  ${st.title}", fontSize = LokalType.BodyLarge, fontWeight = FontWeight.Medium, color = Color.White)
                    Text(st.detail, fontSize = LokalType.Small, color = Color.White.copy(alpha = 0.65f))
                }
                Text(
                    text = if (st.altersSignal) "Modified" else "Pass",
                    fontFamily = DMMonoFontFamily,
                    fontSize = LokalType.Caption,
                    color = if (st.altersSignal) palette.warning else palette.success
                )
            }
            HorizontalDivider(color = Color.White.copy(alpha = 0.08f))
        }

        verdict.warnings.forEach { warn ->
            Text("• $warn", fontSize = LokalType.Small, color = palette.warning)
        }
    }
}

@Composable
private fun OutputStagePanel(
    state: LokalUiState,
    controller: PlayerController
) {
    val palette = LocalLokalPalette.current
    var showManualLink by remember { mutableStateOf(false) }
    var hostDraft by remember { mutableStateOf("") }
    var pinDraft by remember { mutableStateOf(state.remotePin) }

    LaunchedEffect(Unit) {
        if (state.castDevices.isEmpty() && !state.isDiscoveringCast) {
            controller.discoverCastDevices()
        }
        if (!state.linkDiscoveryRunning) {
            controller.startLinkDiscovery()
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Output Device", fontFamily = CalSansFontFamily, fontSize = LokalType.TitleLarge, color = Color.White)
            if (state.isDiscoveringCast) {
                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = palette.accent)
            } else {
                IconButton(onClick = {
                    controller.discoverCastDevices()
                    controller.startLinkDiscovery()
                }) {
                    Icon(Icons.Default.Refresh, "Scan for devices", tint = palette.accent)
                }
            }
        }
        state.castError?.let {
            Text(it, fontSize = LokalType.Small, color = palette.danger)
        }
        HorizontalDivider(color = Color.White.copy(alpha = 0.12f))

        // This device / Phone speaker
        val isLocal = state.activeCastDevice == null
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(LokalRadius.Md))
                .background(if (isLocal) Color.White.copy(alpha = 0.12f) else Color.White.copy(alpha = 0.05f))
                .clickable { controller.selectLocalOutputRoute("__phone__") }
                .padding(12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(Icons.Default.Smartphone, null, tint = if (isLocal) palette.accent else Color.White.copy(alpha = 0.78f), modifier = Modifier.size(18.dp))
                Column {
                    Text("This Device (${state.activeOutputDeviceName.takeIf { isLocal } ?: "Phone Speaker"})", fontSize = LokalType.BodyLarge, fontWeight = FontWeight.Medium, color = Color.White)
                    Text("Android OS Mixer · Media3 ExoPlayer", fontSize = LokalType.Caption, color = Color.White.copy(alpha = 0.58f))
                }
            }
            if (isLocal) Icon(Icons.Default.Check, null, tint = palette.accent, modifier = Modifier.size(18.dp))
        }

        // Local MediaRouter Bluetooth/USB routes
        state.localOutputRoutes.forEach { route ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(LokalRadius.Md))
                    .background(if (isLocal && route.selected) Color.White.copy(alpha = 0.12f) else Color.White.copy(alpha = 0.05f))
                    .clickable { controller.selectLocalOutputRoute(route.id) }
                    .padding(12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Icon(Icons.Default.Headphones, null, tint = if (isLocal && route.selected) palette.accent else Color.White.copy(alpha = 0.78f), modifier = Modifier.size(18.dp))
                    Column {
                        Text(route.name, fontSize = LokalType.BodyLarge, fontWeight = FontWeight.Medium, color = Color.White)
                        Text(route.type, fontSize = LokalType.Caption, color = Color.White.copy(alpha = 0.58f))
                    }
                }
                if (isLocal && route.selected) Icon(Icons.Default.Check, null, tint = palette.accent, modifier = Modifier.size(18.dp))
            }
        }

        // Google Home / Chromecast & Sonos / DLNA Speakers
        Text("CAST, SONOS & GOOGLE HOME", fontFamily = DMMonoFontFamily, fontSize = LokalType.Micro, color = palette.accent, modifier = Modifier.padding(top = 4.dp))
        if (state.castDevices.isEmpty() && !state.isDiscoveringCast) {
            Text(
                "No Google Home, Chromecast, Sonos, or DLNA speakers found yet. Ensure you're on the same Wi-Fi and tap refresh.",
                fontSize = LokalType.Small,
                color = Color.White.copy(alpha = 0.60f)
            )
        }
        state.castDevices.forEach { dev ->
            val selected = state.activeCastDevice?.id == dev.id && state.activeCastDevice.backend == dev.backend
            val badge = when {
                dev.backend == "chromecast" -> "Google Cast"
                dev.isSonos -> "Sonos"
                else -> "DLNA"
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(LokalRadius.Md))
                    .background(if (selected) Color.White.copy(alpha = 0.14f) else Color.White.copy(alpha = 0.06f))
                    .border(
                        if (selected) 1.dp else 0.dp,
                        if (selected) palette.accent else Color.Transparent,
                        RoundedCornerShape(LokalRadius.Md)
                    )
                    .clickable(enabled = !state.castBusy) {
                        if (selected) controller.disconnectCastDevice() else controller.connectCastDevice(dev)
                    }
                    .padding(12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.weight(1f)) {
                    Icon(
                        if (dev.isSonos) Icons.Default.Speaker else Icons.Default.Cast,
                        null,
                        tint = if (selected) palette.accent else Color.White.copy(alpha = 0.85f),
                        modifier = Modifier.size(18.dp)
                    )
                    Column {
                        Text(dev.name, fontSize = LokalType.BodyLarge, fontWeight = FontWeight.Medium, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(badge, fontSize = LokalType.Caption, color = Color.White.copy(alpha = 0.60f))
                    }
                }
                if (selected) {
                    Text("Disconnect", fontSize = LokalType.Caption, fontWeight = FontWeight.SemiBold, color = palette.accent)
                }
            }
        }

        HorizontalDivider(color = Color.White.copy(alpha = 0.12f))

        // Inline Lokal Link (Desktop LAN pairing & 1-tap handoff — no longer on You page)
        Text("LOKAL LINK · DESKTOP", fontFamily = DMMonoFontFamily, fontSize = LokalType.Micro, color = palette.accent, modifier = Modifier.padding(top = 4.dp))
        if (state.remoteState.connected) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(LokalRadius.Md))
                    .background(palette.accent.copy(alpha = 0.12f))
                    .border(1.dp, palette.accent.copy(alpha = 0.45f), RoundedCornerShape(LokalRadius.Md))
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(Icons.Default.Laptop, null, tint = palette.accent, modifier = Modifier.size(20.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(state.remoteState.deviceName.ifBlank { "Connected Desktop" }, fontSize = LokalType.BodyLarge, fontWeight = FontWeight.SemiBold, color = Color.White)
                        Text("Connected over LAN", fontSize = LokalType.Caption, color = Color.White.copy(alpha = 0.68f))
                    }
                    TextButton(onClick = { controller.disconnectDesktop() }) {
                        Text("Disconnect", color = palette.danger, fontSize = LokalType.Caption)
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    Button(
                        onClick = { controller.handoffPushToDesktop() },
                        colors = ButtonDefaults.buttonColors(containerColor = palette.accent, contentColor = palette.onAccent),
                        shape = RoundedCornerShape(50),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Send to Desktop", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                    }
                    OutlinedButton(
                        onClick = { controller.handoffPullToPhone() },
                        shape = RoundedCornerShape(50),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Pull to Phone", fontSize = 12.sp, color = Color.White, maxLines = 1)
                    }
                }
            }
        } else {
            if (state.discoveredDevices.isEmpty()) {
                Text(
                    "Scanning Wi-Fi for Lokal Desktop peers…",
                    fontSize = LokalType.Small,
                    color = Color.White.copy(alpha = 0.60f)
                )
            } else {
                state.discoveredDevices.forEach { peer ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(LokalRadius.Md))
                            .background(Color.White.copy(alpha = 0.07f))
                            .clickable { controller.connectDesktop(peer.baseUrl, pinDraft.ifBlank { null }) }
                            .padding(12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.weight(1f)) {
                            Icon(Icons.Default.Laptop, null, tint = Color.White.copy(alpha = 0.85f), modifier = Modifier.size(18.dp))
                            Column {
                                Text(peer.name, fontSize = LokalType.BodyLarge, fontWeight = FontWeight.Medium, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(peer.host, fontSize = LokalType.Caption, color = Color.White.copy(alpha = 0.58f))
                            }
                        }
                        Text("Connect", fontSize = LokalType.Small, fontWeight = FontWeight.SemiBold, color = palette.accent)
                    }
                }
            }
            TextButton(onClick = { showManualLink = !showManualLink }) {
                Icon(Icons.Default.Edit, null, modifier = Modifier.size(14.dp), tint = palette.accent)
                Spacer(Modifier.width(6.dp))
                Text(if (showManualLink) "Hide manual IP / PIN" else "Pair with IP / PIN", color = palette.accent, fontSize = LokalType.Small)
            }
            if (showManualLink) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(LokalRadius.Md))
                        .background(Color.White.copy(alpha = 0.06f))
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = hostDraft,
                        onValueChange = { hostDraft = it },
                        label = { Text("Desktop IP:Port") },
                        placeholder = { Text("192.168.1.42:47831") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = pinDraft,
                        onValueChange = { pinDraft = it },
                        label = { Text("PIN (optional)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Button(
                        onClick = {
                            if (hostDraft.isNotBlank()) {
                                controller.connectDesktop(hostDraft.trim(), pinDraft.trim().ifBlank { null })
                            }
                        },
                        enabled = hostDraft.isNotBlank(),
                        colors = ButtonDefaults.buttonColors(containerColor = palette.accent, contentColor = palette.onAccent),
                        shape = RoundedCornerShape(50),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Connect Desktop", fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
        state.linkStatusMessage?.let { msg ->
            Text(msg, fontSize = LokalType.Caption, color = Color.White.copy(alpha = 0.65f))
        }
    }
}

@Composable
private fun SleepAndSpeedStagePanel(
    state: LokalUiState,
    controller: PlayerController
) {
    val palette = LocalLokalPalette.current
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text("Sleep Timer & Playback Speed", fontFamily = CalSansFontFamily, fontSize = LokalType.TitleLarge, color = Color.White)
        HorizontalDivider(color = Color.White.copy(alpha = 0.12f))

        val sleepText = state.sleepTimerRemainingSec?.let { "${it / 60}m ${it % 60}s" } ?: "Off"
        Text("Sleep Timer ($sleepText)", fontSize = LokalType.Body, color = Color.White.copy(alpha = 0.72f))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
            listOf(null to "Off", 15 to "15m", 30 to "30m", 45 to "45m", 60 to "60m").forEach { (mins, label) ->
                val active = (mins == null && state.sleepTimerRemainingSec == null)
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(50))
                        .background(if (active) palette.accent else Color.White.copy(alpha = 0.10f))
                        .clickable { controller.setSleepTimerMinutes(mins) }
                        .padding(vertical = 8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(label, fontFamily = DMMonoFontFamily, fontSize = LokalType.Small, color = if (active) palette.onAccent else Color.White)
                }
            }
        }

        HorizontalDivider(color = Color.White.copy(alpha = 0.12f))

        Text("Playback Speed (${"%.2f×".format(state.playbackSpeed)})", fontSize = LokalType.Body, color = Color.White.copy(alpha = 0.72f))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
            listOf(0.75f, 1.0f, 1.25f, 1.5f, 2.0f).forEach { spd ->
                val active = abs(state.playbackSpeed - spd) < 0.01f
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(50))
                        .background(if (active) palette.accent else Color.White.copy(alpha = 0.10f))
                        .clickable { controller.setPlaybackSpeed(spd) }
                        .padding(vertical = 8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text("${"%.2g".format(spd)}×", fontFamily = DMMonoFontFamily, fontSize = LokalType.Small, color = if (active) palette.onAccent else Color.White)
                }
            }
        }
    }
}

@Composable
private fun TrackInfoStagePanel(track: Track, onOpenSignalPath: () -> Unit) {
    SongInfoDetailsContent(
        track = track,
        onLightText = true,
        onOpenSignalPath = onOpenSignalPath
    )
}

@Composable
private fun ShareStudioStagePanel(track: Track, state: LokalUiState, controller: PlayerController) {
    val clock by controller.clockState.collectAsStateWithLifecycle()
    val lines = state.lyricsDocument?.lines.orEmpty()
    val activeIdx = clock.activeLyricLineIndex ?: 0
    ShareCardStudioContent(
        track = track,
        lines = lines,
        initialActiveIndex = activeIdx,
        onLightText = true
    )
}

@Composable
private fun MoreMenuItem(
    icon: ImageVector,
    label: String,
    iconTint: Color? = null,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 50.dp)
            .clip(RoundedCornerShape(LokalRadius.Md))
            .clickable(onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Icon(icon, null, tint = iconTint ?: Color.White.copy(alpha = 0.72f), modifier = Modifier.size(22.dp))
        Text(label, fontSize = 16.sp, fontWeight = FontWeight.Medium, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun PlayerAppearanceQuickSheet(
    state: LokalUiState,
    controller: PlayerController
) {
    val palette = LocalLokalPalette.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
            .padding(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Column {
            Text("Player Appearance", fontFamily = CalSansFontFamily, fontSize = LokalType.Heading, color = Color.White)
            Text("Now Playing artwork style, seekbar, performance mode & theme", fontSize = LokalType.Small, color = Color.White.copy(alpha = 0.60f))
        }
        HorizontalDivider(color = Color.White.copy(alpha = 0.10f))

        // Artwork Style (Album Cover | Rotating CD — CD disabled while Fullscreen Cover Mode is ON)
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                if (state.fullscreenCoverMode) "Artwork Style · Turn off Fullscreen Cover for Rotating CD" else "Artwork Style",
                fontSize = LokalType.Small,
                color = Color.White.copy(alpha = 0.60f)
            )
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PlayerArtworkStyle.entries.forEach { style ->
                    val disabled = state.fullscreenCoverMode && style == PlayerArtworkStyle.ROTATING_CD
                    val active = state.playerArtworkStyle == style && !disabled
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .alpha(if (disabled) 0.36f else 1f)
                            .clip(RoundedCornerShape(50))
                            .background(if (active) palette.accent else Color.White.copy(alpha = 0.10f))
                            .clickable(enabled = !disabled) { controller.setPlayerArtworkStyle(style) }
                            .padding(vertical = 9.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(style.label, fontSize = LokalType.Small, fontWeight = FontWeight.SemiBold, color = if (active) palette.onAccent else Color.White, maxLines = 1)
                    }
                }
            }
        }

        // Fullscreen Cover + Seekbar Style
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(LokalRadius.Lg))
                    .background(if (state.fullscreenCoverMode) Color.White.copy(alpha = 0.16f) else Color.White.copy(alpha = 0.06f))
                    .border(1.dp, if (state.fullscreenCoverMode) palette.accent else Color.White.copy(alpha = 0.12f), RoundedCornerShape(LokalRadius.Lg))
                    .clickable { controller.setFullscreenCoverMode(!state.fullscreenCoverMode) }
                    .padding(12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Fullscreen Cover", fontSize = LokalType.Body, fontWeight = FontWeight.SemiBold, color = Color.White)
                    Text("Double-tap art", fontSize = LokalType.Caption, color = Color.White.copy(alpha = 0.55f))
                }
                Text(
                    if (state.fullscreenCoverMode) "ON" else "OFF",
                    fontFamily = DMMonoFontFamily,
                    fontSize = LokalType.Caption,
                    color = if (state.fullscreenCoverMode) palette.accent else Color.White.copy(alpha = 0.5f)
                )
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(LokalRadius.Lg))
                    .background(Color.White.copy(alpha = 0.06f))
                    .border(1.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(LokalRadius.Lg))
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text("Seekbar Style", fontSize = LokalType.Small, fontWeight = FontWeight.SemiBold, color = Color.White)
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    SeekbarStyle.entries.forEach { st ->
                        val active = state.seekbarStyle == st
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(if (active) palette.accent else Color.White.copy(alpha = 0.10f))
                                .clickable { controller.setSeekbarStyle(st) }
                                .padding(horizontal = 10.dp, vertical = 5.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(st.shortLabel, fontSize = LokalType.Caption, fontWeight = FontWeight.Medium, color = if (active) palette.onAccent else Color.White, maxLines = 1)
                        }
                    }
                }
            }
        }

        // Performance Mode
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Performance Mode", fontSize = LokalType.Small, color = Color.White.copy(alpha = 0.72f))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                RenderingBudget.entries.forEach { b ->
                    val active = state.renderingBudget == b
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(if (active) palette.accent else Color.White.copy(alpha = 0.10f))
                            .clickable { controller.setRenderingBudget(b) }
                            .padding(horizontal = 11.dp, vertical = 6.dp)
                    ) {
                        Text(b.label, fontSize = LokalType.Caption, fontWeight = FontWeight.Medium, color = if (active) palette.onAccent else Color.White)
                    }
                }
            }
        }

        // Quick Theme & Accent Swatches
        HorizontalDivider(color = Color.White.copy(alpha = 0.10f))
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Theme & Accent", fontSize = LokalType.Small, color = Color.White.copy(alpha = 0.60f))
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                LokalThemeId.entries.forEach { t ->
                    val active = state.themeId == t
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(Color(t.bgHex))
                            .border(if (active) 1.5.dp else 1.dp, if (active) palette.accent else Color(t.border2Hex), RoundedCornerShape(50))
                            .clickable { controller.setThemeId(t) }
                            .padding(horizontal = 11.dp, vertical = 6.dp)
                    ) {
                        Text(t.label, fontSize = LokalType.Small, fontWeight = FontWeight.Medium, color = Color(t.textHex))
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                LOKAL_ACCENT_PRESETS.forEach { preset ->
                    val active = state.accentHex == preset.hex
                    Box(
                        modifier = Modifier
                            .size(28.dp)
                            .clip(CircleShape)
                            .background(Color(preset.hex))
                            .border(if (active) 2.5.dp else 1.dp, if (active) Color.White else Color.Black.copy(alpha = 0.25f), CircleShape)
                            .clickable { controller.setAccentHex(preset.hex) }
                    )
                }
            }
        }
    }
}


// ---- 1:1 port of Desktop Electron `LikeBurst.jsx` (heart pop + ring + sparks / cracked heart shake & drop) ----
private val LIKE_SPARKS = arrayOf(
    floatArrayOf(-90f, 11f, 1.1f), floatArrayOf(-50f, 9.5f, 0.8f), floatArrayOf(-130f, 9.5f, 0.8f),
    floatArrayOf(-15f, 8f, 0.65f), floatArrayOf(-165f, 8f, 0.65f), floatArrayOf(-70f, 6.5f, 0.55f),
    floatArrayOf(-110f, 6.5f, 0.55f), floatArrayOf(20f, 6f, 0.5f)
)

private fun kf(t: Float, times: FloatArray, vals: FloatArray): Float {
    if (t <= times.first()) return vals.first()
    for (i in 1 until times.size) {
        if (t <= times[i]) {
            val f = ((t - times[i - 1]) / (times[i] - times[i - 1])).coerceIn(0f, 1f)
            return vals[i - 1] + (vals[i] - vals[i - 1]) * f
        }
    }
    return vals.last()
}

@Composable
internal fun LikeBurstOverlay(kind: Int, nonce: Int, modifier: Modifier = Modifier) {
    val progress = remember(nonce) { androidx.compose.animation.core.Animatable(0f) }
    val reduced = LocalReducedMotion.current
    LaunchedEffect(nonce) {
        progress.animateTo(1f, tween(if (kind == 2) 950 else 1050, easing = androidx.compose.animation.core.LinearEasing))
    }
    val accent = LocalLokalPalette.current.accent
    val p = progress.value
    BoxWithConstraints(modifier = modifier, contentAlignment = Alignment.Center) {
        val base = minOf(maxWidth, maxHeight)
        val rem = 16.dp
        if (kind == 2) {
            val heartSize = base * 0.34f
            val alpha = kf(p, floatArrayOf(0f, 0.18f, 0.6f, 1f), floatArrayOf(0f, 1f, 1f, 0f))
            val scale = if (reduced) 1f else kf(p, floatArrayOf(0f, 0.18f, 0.6f, 1f), floatArrayOf(1.2f, 1f, 1f, 0.8f))
            val dropY = if (reduced) 0f else kf(p, floatArrayOf(0f, 0.18f, 0.6f, 1f), floatArrayOf(0f, 0f, 4f, 44f))
            val rot = if (reduced) 0f else kf(p, floatArrayOf(0f, 0.18f, 0.6f, 1f), floatArrayOf(0f, 0f, -4f, 10f))
            val shakeT = ((p * 0.95f - 0.15f) / 0.42f).coerceIn(0f, 1f)
            val shake = if (reduced) 0f else kf(shakeT, floatArrayOf(0f, 1f / 6f, 2f / 6f, 3f / 6f, 4f / 6f, 5f / 6f, 1f), floatArrayOf(0f, -9f, 9f, -6f, 6f, -2f, 0f))
            Icon(
                Icons.Default.HeartBroken, null, tint = Color.White,
                modifier = Modifier
                    .size(heartSize)
                    .graphicsLayer {
                        this.alpha = alpha
                        scaleX = scale; scaleY = scale
                        translationX = shake.dp.toPx()
                        translationY = dropY.dp.toPx()
                        rotationZ = rot
                    }
            )
        } else {
            if (!reduced) {
                val ringP = (p / 0.714f).coerceIn(0f, 1f)
                val ringScale = 0.5f + 2.5f * ringP
                Box(
                    modifier = Modifier
                        .size(base * 0.30f)
                        .graphicsLayer { scaleX = ringScale; scaleY = ringScale; alpha = 0.9f * (1f - ringP) }
                        .border(2.dp, Color.White.copy(alpha = 0.7f), CircleShape)
                )
                for (s in LIKE_SPARKS) {
                    val sp = ((p - 0.1f / 1.05f) / (0.85f / 1.05f)).coerceIn(0f, 1f)
                    if (sp > 0f && sp < 1f) {
                        val rad = Math.toRadians(s[0].toDouble())
                        val dist = s[1]
                        val sparkScale = if (sp < 0.5f) sp / 0.5f else 1f - 0.3f * ((sp - 0.5f) / 0.5f)
                        val sparkAlpha = if (sp < 0.5f) sp / 0.5f else 1f - (sp - 0.5f) / 0.5f
                        Icon(
                            Icons.Default.Favorite, null, tint = accent,
                            modifier = Modifier
                                .size(rem * s[2])
                                .graphicsLayer {
                                    translationX = (kotlin.math.cos(rad) * dist * rem.toPx() * sp).toFloat()
                                    translationY = (kotlin.math.sin(rad) * dist * rem.toPx() * sp).toFloat()
                                    scaleX = sparkScale; scaleY = sparkScale; alpha = sparkAlpha
                                }
                        )
                    }
                }
            }
            val times = floatArrayOf(0f, 0.2f, 0.34f, 0.72f, 1f)
            val scale = if (reduced) 1f else kf(p, times, floatArrayOf(0f, 1.3f, 1f, 1f, 0.92f))
            val alpha = if (reduced) kf(p, floatArrayOf(0f, 0.2f, 0.7f, 1f), floatArrayOf(0f, 1f, 1f, 0f)) else kf(p, times, floatArrayOf(0f, 1f, 1f, 1f, 0f))
            val rot = if (reduced) 0f else kf(p, times, floatArrayOf(-14f, 6f, 0f, 0f, 0f))
            val rise = if (reduced) 0f else kf(p, times, floatArrayOf(0f, 0f, 0f, -8f, -30f))
            Icon(
                Icons.Default.Favorite, null, tint = accent,
                modifier = Modifier
                    .size(base * 0.36f)
                    .graphicsLayer {
                        this.alpha = alpha
                        scaleX = scale; scaleY = scale
                        translationY = rise.dp.toPx()
                        rotationZ = rot
                    }
            )
        }
    }
}