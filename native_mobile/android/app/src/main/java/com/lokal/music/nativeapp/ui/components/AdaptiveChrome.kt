package com.lokal.music.nativeapp.ui.components

import com.lokal.music.nativeapp.ui.theme.LokalType
import com.lokal.music.nativeapp.ui.theme.LokalRadius
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.runtime.derivedStateOf
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lokal.music.nativeapp.audio.PlayerController
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.awaitVerticalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.gestures.verticalDrag
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.lerp as lerpDp
import androidx.compose.ui.util.lerp
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.sin
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lokal.music.nativeapp.R
import com.lokal.music.nativeapp.audio.LokalUiState
import com.lokal.music.nativeapp.model.PrimaryTab
import com.lokal.music.nativeapp.model.RenderingBudget
import com.lokal.music.nativeapp.model.formatTrackSpec
import com.lokal.music.nativeapp.ui.theme.DMMonoFontFamily
import com.lokal.music.nativeapp.ui.theme.LocalLokalPalette
import com.lokal.music.nativeapp.ui.theme.LokalSpringEasing
import com.lokal.music.nativeapp.ui.theme.lokalGlass
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeEffect

/**
 * 1:1 Flutter `KonnektedDock` + `konnektedDockGlass` visual parity:
 * - Capsule shapes (`999.dp`), `58.dp` miniplayer, `58.dp` tab capsule, `58.dp` search circle
 * - Circular `40.dp` cover art, `13.sp` bold marquee title, `11.sp` artist-only subtitle
 * - Play/Pause (`29.dp`), Next (`24.dp`), Queue (`22.dp`), `2.dp` inset progress bar
 * - Sliding `50.dp` `14%` accent capsule indicator across Home · Library · You
 * - Keeps `swipeToSkip` and finger-driven upward drag to open the full player
 */
private fun Modifier.konnektedDockGlass(
    isLight: Boolean,
    isUltra: Boolean,
    isPerf: Boolean,
    hazeState: HazeState?
): Modifier {
    val fillAlpha = when {
        isPerf -> if (isLight) 0.40f else 0.28f
        else -> if (isLight) 0.16f else 0.12f
    }
    val baseFill = (if (isLight) Color(0xFFFAFAFA) else Color(0xFF121212)).copy(alpha = fillAlpha)
    val rimStrength = if (isPerf) 0.82f * 0.6f else 0.82f
    val primaryRim = Brush.linearGradient(
        0.0f to Color.White.copy(alpha = (if (isLight) 0.90f else 0.50f) * rimStrength),
        0.5f to Color.White.copy(alpha = 0.08f * rimStrength),
        1.0f to Color.White.copy(alpha = (if (isLight) 0.60f else 0.30f) * rimStrength)
    )
    val glintRim = Brush.linearGradient(
        0.0f to Color.White.copy(alpha = (if (isLight) 0.46f else 0.55f) * rimStrength),
        0.38f to Color.White.copy(alpha = 0.08f * rimStrength),
        1.0f to Color.White.copy(alpha = (if (isLight) 0.20f else 0.30f) * rimStrength)
    )
    val shadowColor = Color.Black.copy(alpha = if (isLight) 0.10f else 0.30f)
    return this
        .then(
            if (isUltra) Modifier
            else Modifier.shadow(
                elevation = 16.dp,
                shape = CircleShape,
                ambientColor = shadowColor,
                spotColor = shadowColor
            )
        )
        .clip(CircleShape)
        .then(
            if (hazeState != null && !isUltra) {
                Modifier.hazeEffect(
                    state = hazeState,
                    style = HazeStyle(
                        backgroundColor = if (isLight) Color.White else Color(0xFF121212),
                        tint = HazeTint(baseFill),
                        blurRadius = 18.dp,
                        noiseFactor = 0f
                    )
                )
            } else {
                Modifier.background(baseFill, CircleShape)
            }
        )
        .border(width = 1.dp, brush = primaryRim, shape = CircleShape)
        .border(width = 0.85.dp, brush = glintRim, shape = CircleShape)
        .border(
            width = 0.5.dp,
            color = (if (isLight) Color.Black else Color.White).copy(alpha = (if (isLight) 0.06f else 0.10f) * rimStrength),
            shape = CircleShape
        )
}

private val DockEaseInOutCubic = CubicBezierEasing(0.42f, 0.0f, 0.58f, 1.0f)
private val DockEaseOutCubic = CubicBezierEasing(0.33f, 1.0f, 0.68f, 1.0f)

private fun dockSelectedIconLeftSquash(t: Float): Float {
    if (t <= 0.16f || t >= 0.82f) return 1.0f
    val phase = (t - 0.16f) / 0.66f
    val wave = sin(PI * phase).toFloat()
    val pulse = wave * wave
    return 1.0f - 0.24f * pulse * pulse
}

@Composable
fun MobileGlassDock(
    activeTab: PrimaryTab,
    settingsOpen: Boolean,
    state: LokalUiState,
    nowPlayingExpanded: Boolean,
    onSelectTab: (PrimaryTab) -> Unit,
    onTogglePlayPause: () -> Unit,
    onNext: () -> Unit,
    onOpenFullPlayer: () -> Unit,
    modifier: Modifier = Modifier,
    controller: PlayerController? = null,
    onPrevious: () -> Unit = {},
    onOpenQueue: () -> Unit = onOpenFullPlayer,
    hazeState: HazeState? = null,
    sheetProgressProvider: () -> Float = { 0f },
    dockOccluded: Boolean = false,
    sheetInteractive: Boolean = false,
    dockCollapsed: Boolean = false,
    onExpandDock: () -> Unit = {},
    onMiniPlayerTopChanged: (Float) -> Unit = {},
    onOpenDrag: (Float) -> Unit = {},
    onOpenDragEnd: (Float) -> Unit = {}
) {
    val palette = LocalLokalPalette.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val isUltra = palette.renderingBudget == RenderingBudget.ULTRA
    val isPerf = palette.renderingBudget == RenderingBudget.PERFORMANCE
    val effectiveHaze = if (dockOccluded) null else hazeState
    val hasMini = state.currentTrack != null
    val wantsCollapse by remember(dockCollapsed, hasMini, dockOccluded) {
        derivedStateOf { dockCollapsed && hasMini && !dockOccluded && sheetProgressProvider() < 0.05f }
    }

    // 1:1 Flutter KonnektedDock 250ms easeInOutCubic collapse controller (collapse-only squash)
    val collapseAnim = remember { Animatable(0f) }
    var isCollapsing by remember { mutableStateOf(false) }
    LaunchedEffect(wantsCollapse) {
        val target = if (wantsCollapse) 1f else 0f
        isCollapsing = target > collapseAnim.value
        collapseAnim.animateTo(target, tween(durationMillis = 250, easing = DockEaseInOutCubic))
    }
    val t = collapseAnim.value

    val mainTabs = remember {
        listOf(
            Triple(PrimaryTab.HOME, "Home", Icons.Default.Home),
            Triple(PrimaryTab.LIBRARY, "Library", Icons.Default.LibraryMusic),
            Triple(PrimaryTab.YOU, "You", Icons.Default.Person)
        )
    }
    val selectedTabIdx = mainTabs.indexOfFirst { !settingsOpen && it.first == activeTab }
    val lastValidIdx = remember { mutableIntStateOf(0) }
    if (selectedTabIdx >= 0) lastValidIdx.intValue = selectedTabIdx

    // 1:1 Flutter _TabCapsule drag-to-switch state (continuous lens position, zero jump-back)
    val selectionPos = remember { Animatable(lastValidIdx.intValue.toFloat()) }
    var dragX by remember { mutableStateOf<Float?>(null) }
    var dragIdx by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(selectedTabIdx) {
        if (selectedTabIdx >= 0 && dragX == null) {
            selectionPos.animateTo(selectedTabIdx.toFloat(), tween(durationMillis = 160, easing = DockEaseOutCubic))
        }
    }
    val indicatorAlpha by animateFloatAsState(
        targetValue = if (selectedTabIdx >= 0 || dragX != null) 1f else 0f,
        animationSpec = tween(durationMillis = 200),
        label = "dockIndicatorAlpha"
    )
    val lensScale by animateFloatAsState(
        targetValue = if (dragX != null) 1.08f else 1.0f,
        animationSpec = tween(durationMillis = 200),
        label = "dockLensScale"
    )

    val barHeight = 58.dp
    val miniHeight = 58.dp
    val collapsedHeight = 48.dp
    val gap = 8.dp
    val inlineInset = 14.dp
    val inlineSpacing = 14.dp
    val topOffset = if (hasMini) miniHeight + gap else 0.dp
    val containerHeight = lerpDp(topOffset + barHeight, collapsedHeight, t)

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(start = 14.dp, end = 14.dp, top = 6.dp, bottom = 8.dp)
            .widthIn(max = 560.dp)
            .height(containerHeight)
    ) {
        val totalW = maxWidth
        val capsuleOpenW = (totalW - barHeight - gap).coerceAtLeast(120.dp)
        val capsuleLeft = lerpDp(0.dp, inlineInset, t)
        val capsuleTop = lerpDp(topOffset, 0.dp, t)
        val capsuleW = lerpDp(capsuleOpenW, collapsedHeight, t)
        val capsuleH = lerpDp(barHeight, collapsedHeight, t)

        val searchLeft = lerpDp(totalW - barHeight, totalW - inlineInset - collapsedHeight, t)
        val searchTop = lerpDp(topOffset, 0.dp, t)
        val searchSize = lerpDp(barHeight, collapsedHeight, t)

        val miniOpenW = totalW
        val miniShutW = (totalW - (inlineInset + collapsedHeight + inlineSpacing) * 2).coerceAtLeast(80.dp)
        val miniLeft = lerpDp(0.dp, inlineInset + collapsedHeight + inlineSpacing, t)
        val miniW = lerpDp(miniOpenW, miniShutW, t)
        val miniH = lerpDp(miniHeight, collapsedHeight, t)

        // 1. Miniplayer Pill (morphs inline between the two 48dp circles when collapsed)
        if (hasMini) {
            MobileFloatingMiniPlayer(
                state = state,
                controller = controller,
                collapseProgress = t,
                onExpand = { if (!sheetInteractive) onOpenFullPlayer() },
                onTogglePlayPause = onTogglePlayPause,
                onNext = onNext,
                onPrevious = onPrevious,
                onOpenQueue = { if (!sheetInteractive) onOpenQueue() },
                hazeState = effectiveHaze,
                onOpenDrag = onOpenDrag,
                onOpenDragEnd = onOpenDragEnd,
                modifier = Modifier
                    .offset(x = miniLeft, y = 0.dp)
                    .width(miniW)
                    .height(miniH)
                    .onGloballyPositioned { coords ->
                        onMiniPlayerTopChanged(coords.positionInRoot().y)
                    }
                    .graphicsLayer {
                        val a = (1f - sheetProgressProvider() * 3.5f).coerceIn(0f, 1f)
                        alpha = a
                        translationY = (1f - a) * 14f
                    }
            )
        }

        // 2. Tabs Capsule (`Home · Library · You`) with Drag-to-Switch & Shared Active Icon Morph
        val shownTabIdx = (dragIdx ?: lastValidIdx.intValue).coerceIn(0, mainTabs.lastIndex)
        val latestOnSelectTab by rememberUpdatedState(onSelectTab)
        val latestSelectedTab by rememberUpdatedState(activeTab)
        val expandInteraction = remember { MutableInteractionSource() }
        Box(
            modifier = Modifier
                .offset(x = capsuleLeft, y = capsuleTop)
                .width(capsuleW)
                .height(capsuleH)
                .konnektedDockGlass(palette.isLight, isUltra, isPerf, effectiveHaze)
                .let { base ->
                    if (t <= 0.5f) {
                        base.pointerInput(capsuleOpenW) {
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                val slopped = awaitHorizontalTouchSlopOrCancellation(down.id) { change, _ ->
                                    change.consume()
                                }
                                if (slopped != null) {
                                    val insetPx = 4.dp.toPx()
                                    val capW = capsuleOpenW.toPx()
                                    val slotPx = ((capW - insetPx * 2f) / 3f).coerceAtLeast(1f)
                                    fun idxAt(x: Float) = ((x - insetPx) / slotPx).toInt().coerceIn(0, 2)

                                    var curX = slopped.position.x.coerceIn(0f, capW)
                                    var curIdx = idxAt(curX)
                                    dragX = curX
                                    dragIdx = curIdx
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)

                                    horizontalDrag(slopped.id) { change ->
                                        change.consume()
                                        curX = change.position.x.coerceIn(0f, capW)
                                        val nextIdx = idxAt(curX)
                                        if (nextIdx != curIdx) {
                                            curIdx = nextIdx
                                            dragIdx = nextIdx
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        }
                                        dragX = curX
                                    }

                                    val finalPos = (((curX - insetPx) / slotPx) - 0.5f).coerceIn(0f, 2f)
                                    val chosen = mainTabs[curIdx].first
                                    dragX = null
                                    dragIdx = null
                                    scope.launch {
                                        selectionPos.snapTo(finalPos)
                                        if (chosen != latestSelectedTab) {
                                            latestOnSelectTab(chosen)
                                        }
                                        selectionPos.animateTo(
                                            mainTabs.indexOfFirst { it.first == chosen }.coerceAtLeast(0).toFloat(),
                                            tween(durationMillis = 160, easing = DockEaseOutCubic)
                                        )
                                    }
                                }
                            }
                        }
                    } else {
                        base.clickable(
                            interactionSource = expandInteraction,
                            indication = null,
                            onClick = onExpandDock
                        )
                    }
                }
        ) {
            val insetDp = 4.dp
            val slotW = ((capsuleOpenW - insetDp * 2) / 3f).coerceAtLeast(1.dp)
            val expandedAlpha = (1f - t * 1.45f).coerceIn(0f, 1f)

            // Expanded tabs row + scrubbing pill lens
            if (expandedAlpha > 0.01f) {
                Box(
                    modifier = Modifier
                        .requiredWidth(capsuleOpenW)
                        .fillMaxHeight()
                        .padding(insetDp)
                        .alpha(expandedAlpha)
                ) {
                    val lensLeftDp = if (dragX != null) {
                        val rawDp = with(androidx.compose.ui.platform.LocalDensity.current) { dragX!!.toDp() }
                        (rawDp - slotW / 2 - insetDp).coerceIn(0.dp, capsuleOpenW - insetDp * 2 - slotW)
                    } else {
                        slotW * selectionPos.value.coerceIn(0f, 2f)
                    }
                    Box(
                        modifier = Modifier
                            .offset(x = lensLeftDp)
                            .width(slotW)
                            .height(50.dp)
                            .graphicsLayer {
                                scaleX = lensScale
                                scaleY = lensScale
                                alpha = indicatorAlpha
                            }
                            .clip(CircleShape)
                            .background(palette.accent.copy(alpha = if (dragX != null) 0.20f else 0.14f))
                    )
                    Row(
                        modifier = Modifier.fillMaxSize(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        mainTabs.forEachIndexed { i, (tab, label, icon) ->
                            val active = if (dragIdx != null) i == dragIdx else (!settingsOpen && activeTab == tab)
                            val isShown = i == shownTabIdx
                            val interaction = remember { MutableInteractionSource() }
                            val textShadow = remember(palette.isLight) {
                                Shadow(
                                    color = (if (palette.isLight) Color.White else Color.Black).copy(alpha = if (palette.isLight) 0.85f else 0.88f),
                                    offset = Offset.Zero,
                                    blurRadius = 4f
                                )
                            }
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight()
                                    .clickable(
                                        interactionSource = interaction,
                                        indication = null,
                                        enabled = t <= 0.5f,
                                        onClick = { onSelectTab(tab) }
                                    ),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center
                            ) {
                                if (isShown) {
                                    Spacer(Modifier.size(22.dp))
                                } else {
                                    Icon(
                                        imageVector = icon,
                                        contentDescription = label,
                                        tint = if (active) palette.accent else palette.textPrimary,
                                        modifier = Modifier.size(22.dp)
                                    )
                                }
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    text = label,
                                    style = TextStyle(
                                        fontSize = 11.sp,
                                        fontWeight = if (active) FontWeight.Bold else FontWeight.SemiBold,
                                        color = if (active) palette.accent else palette.textPrimary,
                                        shadow = textShadow
                                    ),
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }
            }

            // Shared Active Tab Icon (travels from its slot center to circle center with collapse-only left squash)
            val fromX = insetDp + slotW * (shownTabIdx + 0.5f)
            val centreX = lerpDp(fromX, capsuleW * 0.5f, t)
            val centreY = lerpDp(22.dp, 24.dp, t)
            val squash = if (isCollapsing) dockSelectedIconLeftSquash(t) else 1.0f
            val sharedActive = (!settingsOpen && activeTab == mainTabs[shownTabIdx].first) || dragIdx != null || t > 0.5f
            Icon(
                imageVector = mainTabs[shownTabIdx].third,
                contentDescription = mainTabs[shownTabIdx].second,
                tint = if (sharedActive) palette.accent else palette.textPrimary,
                modifier = Modifier
                    .offset(x = centreX - 11.dp, y = centreY - 11.dp)
                    .size(22.dp)
                    .graphicsLayer {
                        scaleX = 1.08f * squash
                        scaleY = 1.08f
                    }
            )
        }

        // 3. Separate Circular Search Glass Button (58dp -> 48dp)
        val searchActive = !settingsOpen && activeTab == PrimaryTab.SEARCH
        Box(
            modifier = Modifier
                .offset(x = searchLeft, y = searchTop)
                .size(searchSize)
                .konnektedDockGlass(palette.isLight, isUltra, isPerf, effectiveHaze)
                .clickable { onSelectTab(PrimaryTab.SEARCH) },
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(4.dp)
                    .clip(CircleShape)
                    .background(if (searchActive) palette.accent.copy(alpha = 0.14f) else Color.Transparent),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.Search,
                    contentDescription = "Search",
                    tint = if (searchActive) palette.accent else palette.textPrimary,
                    modifier = Modifier.size(lerpDp(26.dp, 23.dp, t))
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MobileFloatingMiniPlayer(
    state: LokalUiState,
    onExpand: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onNext: () -> Unit,
    modifier: Modifier = Modifier,
    controller: PlayerController? = null,
    collapseProgress: Float = 0f,
    onPrevious: () -> Unit = {},
    onOpenQueue: () -> Unit = onExpand,
    hazeState: HazeState? = null,
    /** Upward finger travel in px while dragging the mini player open. */
    onOpenDrag: (Float) -> Unit = {},
    /** Release; argument is the upward velocity in px/s (0 if the gesture was cancelled). */
    onOpenDragEnd: (Float) -> Unit = {}
) {
    val track = state.currentTrack ?: return
    val t = collapseProgress.coerceIn(0f, 1f)
    val palette = LocalLokalPalette.current
    val isUltra = palette.renderingBudget == RenderingBudget.ULTRA
    val isPerf = palette.renderingBudget == RenderingBudget.PERFORMANCE

    val skipState = rememberSwipeToSkipState()
    val haptic = LocalHapticFeedback.current
    val legibilityColor = if (palette.isLight) Color.White else Color.Black
    val titleShadow = remember(palette.isLight) {
        Shadow(
            color = legibilityColor.copy(alpha = if (palette.isLight) 0.85f else 0.80f),
            offset = Offset.Zero,
            blurRadius = 5f
        )
    }
    val subShadow = remember(palette.isLight) {
        Shadow(
            color = legibilityColor.copy(alpha = 0.80f),
            offset = Offset.Zero,
            blurRadius = 4f
        )
    }

    val latestOnOpenDrag by rememberUpdatedState(onOpenDrag)
    val latestOnOpenDragEnd by rememberUpdatedState(onOpenDragEnd)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(58.dp)
            .swipeToSkip(
                state = skipState,
                onNext = onNext,
                onPrevious = onPrevious,
                onCommitted = { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
            )
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    var total = 0f
                    val slopped = awaitVerticalTouchSlopOrCancellation(down.id) { change, over ->
                        if (over < 0f) {
                            change.consume()
                            total = over
                        }
                    }
                    if (slopped != null) {
                        var ended = false
                        try {
                            val tracker = VelocityTracker()
                            tracker.addPosition(slopped.uptimeMillis, slopped.position)
                            latestOnOpenDrag(-total)
                            val completed = verticalDrag(slopped.id) { change ->
                                total = (total + change.positionChange().y).coerceAtMost(0f)
                                tracker.addPosition(change.uptimeMillis, change.position)
                                change.consume()
                                latestOnOpenDrag(-total)
                            }
                            ended = true
                            latestOnOpenDragEnd(if (completed) -tracker.calculateVelocity().y else 0f)
                        } finally {
                            if (!ended) {
                                latestOnOpenDragEnd(0f)
                            }
                        }
                    }
                }
            }
            .konnektedDockGlass(palette.isLight, isUltra, isPerf, hazeState)
            .clickable(onClick = onExpand)
    ) {
        // Horizontal legibility scrim (1:1 Flutter stops: 0, 0.17, 0.55, 1.0)
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.horizontalGradient(
                        0.00f to Color.Transparent,
                        0.17f to legibilityColor.copy(alpha = 0.31f),
                        0.55f to legibilityColor.copy(alpha = 0.38f),
                        1.00f to legibilityColor.copy(alpha = 0.23f)
                    )
                )
        )

        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(
                    start = lerpDp(12.dp, 9.dp, t),
                    end = lerpDp(4.dp, 2.dp, t),
                    top = lerpDp(4.dp, 0.dp, t),
                    bottom = lerpDp(4.dp, 0.dp, t)
                ),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Circular cover art (40dp -> 31dp on collapse)
            val artSize = lerpDp(40.dp, 31.dp, t)
            TrackArtwork(
                artworkUri = track.artworkUri,
                size = artSize,
                cornerRadius = artSize / 2,
                seed = "${track.artist}:${track.album}"
            )
            Spacer(Modifier.width(lerpDp(10.dp, 8.dp, t)))
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.Center
            ) {
                Text(
                    text = track.title,
                    style = TextStyle(
                        color = palette.textPrimary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        shadow = titleShadow
                    ),
                    maxLines = 1,
                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                )
                Spacer(Modifier.height(2.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = track.artist,
                        style = TextStyle(
                            color = palette.textPrimary.copy(alpha = 0.78f),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Normal,
                            shadow = subShadow
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (state.remoteState.connected) {
                        Spacer(Modifier.width(6.dp))
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(20.dp))
                                .background(palette.accent.copy(alpha = 0.15f))
                                .padding(horizontal = 8.dp, vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.DesktopWindows,
                                contentDescription = null,
                                tint = palette.accent,
                                modifier = Modifier.size(11.dp)
                            )
                            Text(
                                text = state.remoteState.deviceName.ifBlank { "Desktop" },
                                color = palette.accent,
                                fontSize = 10.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
            // Exact Flutter action morph: Play/Pause (29->24dp), Next (fades by t/0.56), Queue (fades by (t-0.18)/0.70)
            val nextReveal = (1f - DockEaseInOutCubic.transform((t / 0.56f).coerceIn(0f, 1f))).coerceIn(0f, 1f)
            val queueReveal = (1f - DockEaseInOutCubic.transform(((t - 0.18f) / 0.70f).coerceIn(0f, 1f))).coerceIn(0f, 1f)
            IconButton(
                onClick = onTogglePlayPause,
                modifier = Modifier.size(lerpDp(44.dp, 40.dp, t))
            ) {
                Icon(
                    imageVector = if (state.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                    contentDescription = if (state.isPlaying) "Pause" else "Play",
                    tint = palette.textPrimary,
                    modifier = Modifier.size(lerpDp(28.dp, 24.dp, t))
                )
            }
            if (nextReveal > 0.02f) {
                IconButton(
                    onClick = onNext,
                    enabled = nextReveal >= 0.85f,
                    modifier = Modifier
                        .width(44.dp * nextReveal)
                        .height(44.dp)
                        .alpha(nextReveal)
                ) {
                    Icon(
                        imageVector = Icons.Default.SkipNext,
                        contentDescription = "Next track",
                        tint = palette.textPrimary,
                        modifier = Modifier.size(24.dp)
                    )
                }
            }
            if (queueReveal > 0.02f) {
                IconButton(
                    onClick = onOpenQueue,
                    enabled = queueReveal >= 0.85f,
                    modifier = Modifier
                        .width(44.dp * queueReveal)
                        .height(44.dp)
                        .alpha(queueReveal)
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.QueueMusic,
                        contentDescription = "Open queue",
                        tint = palette.textPrimary,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }
        }

        // Bottom 2dp progress bar inset 24dp from capsule edges (zero parent recomposition via clockState!)
        MiniPlayerProgressBar(
            controller = controller,
            fallbackDurationMs = state.durationMs,
            trackColor = if (palette.isLight) Color.Black.copy(alpha = 0.06f) else Color.White.copy(alpha = 0.06f),
            fillColor = palette.accent,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .height(2.dp)
        )
    }
}

@Composable
private fun MiniPlayerProgressBar(
    controller: PlayerController?,
    fallbackDurationMs: Long,
    trackColor: Color,
    fillColor: Color,
    modifier: Modifier = Modifier
) {
    val clockState = controller?.clockState?.collectAsStateWithLifecycle()
    Canvas(modifier = modifier) {
        drawRect(color = trackColor)
        val c = clockState?.value
        val dur = (c?.durationMs ?: fallbackDurationMs).coerceAtLeast(1L)
        val pos = c?.positionMs ?: 0L
        val ratio = (pos.toFloat() / dur.toFloat()).coerceIn(0f, 1f)
        if (ratio > 0f) {
            drawRect(color = fillColor, size = size.copy(width = size.width * ratio))
        }
    }
}

/**
 * 1:1 Dedicated Tablet Compact Navigation Rail (`DesktopWorkspaceChrome.tsx` `TabletNavRail`, 76dp wide).
 */
@Composable
fun TabletNavRail(
    activeTab: PrimaryTab,
    settingsOpen: Boolean,
    hasLinkActivity: Boolean,
    onSelectTab: (PrimaryTab) -> Unit,
    onSmartShuffle: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalLokalPalette.current

    Column(
        modifier = modifier
            .width(76.dp)
            .fillMaxHeight()
            .background(palette.surfaceCard)
            .border(width = 1.dp, color = palette.border)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Image(
                painter = painterResource(id = R.drawable.lokal_icon),
                contentDescription = "Lokal",
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(34.dp)
                    .clip(RoundedCornerShape(LokalRadius.Sm))
            )

            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                RailButton(
                    active = !settingsOpen && activeTab == PrimaryTab.HOME,
                    icon = Icons.Default.Home,
                    label = "Home",
                    onClick = { onSelectTab(PrimaryTab.HOME) }
                )
                RailButton(
                    active = !settingsOpen && activeTab == PrimaryTab.LIBRARY,
                    icon = Icons.Default.LibraryMusic,
                    label = "Library",
                    onClick = { onSelectTab(PrimaryTab.LIBRARY) }
                )
                RailButton(
                    active = !settingsOpen && activeTab == PrimaryTab.SEARCH,
                    icon = Icons.Default.Search,
                    label = "Search",
                    onClick = { onSelectTab(PrimaryTab.SEARCH) }
                )
                RailButton(
                    active = !settingsOpen && activeTab == PrimaryTab.YOU,
                    icon = Icons.Default.Person,
                    label = "You",
                    showDot = hasLinkActivity,
                    onClick = { onSelectTab(PrimaryTab.YOU) }
                )
            }
        }

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            HorizontalDivider(
                color = palette.border,
                modifier = Modifier.width(42.dp).padding(bottom = 6.dp)
            )
            RailButton(
                active = false,
                icon = Icons.Default.Shuffle,
                label = "Shuffle",
                onClick = onSmartShuffle
            )
            RailButton(
                active = settingsOpen,
                icon = Icons.Default.Settings,
                label = "Settings",
                onClick = onOpenSettings
            )
        }
    }
}

@Composable
private fun RailButton(
    active: Boolean,
    icon: ImageVector,
    label: String,
    showDot: Boolean = false,
    onClick: () -> Unit
) {
    val palette = LocalLokalPalette.current
    Column(
        modifier = Modifier
            .width(56.dp)
            .clip(RoundedCornerShape(LokalRadius.Lg))
            .background(if (active) palette.accent.copy(alpha = 0.15f) else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Box {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = if (active) palette.accent else palette.textSecondary,
                modifier = Modifier.size(20.dp)
            )
            if (showDot && !active) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .offset(x = 3.dp, y = (-2).dp)
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(palette.accent)
                )
            }
        }
        Text(
            text = label,
            fontSize = LokalType.Micro,
            fontWeight = FontWeight.Medium,
            color = if (active) palette.accent else palette.textSecondary,
            maxLines = 1
        )
    }
}

/**
 * 1:1 Dedicated Tablet Floating Optical Glass Transport Bar (`FloatingChrome.tsx` `TabletFloatingPlayerBar`).
 */
@Composable
fun TabletFloatingPlayerBar(
    state: LokalUiState,
    onTogglePlayPause: () -> Unit,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onToggleLike: (String) -> Unit,
    onOpenFullPlayer: () -> Unit,
    modifier: Modifier = Modifier,
    controller: PlayerController? = null
) {
    val track = state.currentTrack ?: return
    val palette = LocalLokalPalette.current

    Box(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 24.dp, vertical = 14.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 700.dp)
                .fillMaxWidth()
                .lokalGlass(cornerRadius = 22.dp, strong = true)
                .clickable(onClick = onOpenFullPlayer)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(64.dp)
                    .padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    TrackArtwork(
                        artworkUri = track.artworkUri,
                        size = 44.dp,
                        cornerRadius = LokalRadius.Md,
                        seed = "${track.artist}:${track.album}"
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = track.title,
                            fontSize = LokalType.BodyLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = palette.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = "${track.artist} · ",
                                fontSize = LokalType.Small,
                                color = palette.textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = formatTrackSpec(track),
                                fontFamily = DMMonoFontFamily,
                                fontSize = LokalType.Caption,
                                color = palette.textSecondary,
                                maxLines = 1
                            )
                        }
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    IconButton(onClick = { onToggleLike(track.id) }, modifier = Modifier.size(44.dp)) {
                        Icon(
                            imageVector = if (track.liked) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                            contentDescription = if (track.liked) "Unlike track" else "Like track",
                            tint = if (track.liked) palette.accent else palette.textSecondary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    IconButton(onClick = onPrev, modifier = Modifier.size(44.dp)) {
                        Icon(Icons.Default.SkipPrevious, "Previous track", tint = palette.textPrimary, modifier = Modifier.size(24.dp))
                    }
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .background(palette.accent)
                            .clickable(onClick = onTogglePlayPause),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (state.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                            contentDescription = if (state.isPlaying) "Pause" else "Play",
                            tint = palette.onAccent,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                    IconButton(onClick = onNext, modifier = Modifier.size(44.dp)) {
                        Icon(Icons.Default.SkipNext, "Next track", tint = palette.textPrimary, modifier = Modifier.size(24.dp))
                    }
                    IconButton(onClick = onOpenFullPlayer, modifier = Modifier.size(44.dp)) {
                        Icon(Icons.Default.OpenInFull, "Expand full player", tint = palette.textSecondary, modifier = Modifier.size(18.dp))
                    }
                }
            }
            MiniPlayerProgressBar(
                controller = controller,
                fallbackDurationMs = state.durationMs,
                trackColor = if (palette.isLight) Color.Black.copy(alpha = 0.08f) else Color.White.copy(alpha = 0.10f),
                fillColor = palette.accent,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .height(2.dp)
                    .clip(CircleShape)
            )
        }
    }
}
