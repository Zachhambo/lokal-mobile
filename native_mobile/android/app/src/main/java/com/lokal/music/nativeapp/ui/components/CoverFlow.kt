package com.lokal.music.nativeapp.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.compose.ui.zIndex
import coil.compose.AsyncImage
import com.lokal.music.nativeapp.model.CoverFlowAlbum
import com.lokal.music.nativeapp.model.RenderingBudget
import com.lokal.music.nativeapp.model.Track
import com.lokal.music.nativeapp.ui.theme.DMMonoFontFamily
import com.lokal.music.nativeapp.ui.theme.LocalLokalPalette
import com.lokal.music.nativeapp.ui.theme.LocalReducedMotion
import com.lokal.music.nativeapp.ui.theme.LokalRadius
import com.lokal.music.nativeapp.ui.theme.LokalType
import com.lokal.music.nativeapp.ui.theme.ambientColorForSeed
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlin.math.sin

// Reference-calibrated geometry matching Flutter `LokalCoverFlow` 1:1.
private const val CF_FIRST_CENTER = 0.91f
private const val CF_FAR_STEP = 0.18f
private const val CF_SIDE_DEPTH = 0.60f
private const val CF_FOCAL_LENGTH = 1.92f
private const val CF_FIRST_SCREEN_CENTER = CF_FIRST_CENTER / (1f + CF_SIDE_DEPTH / CF_FOCAL_LENGTH)
private const val CF_FAR_SCREEN_STEP = CF_FAR_STEP / (1f + CF_SIDE_DEPTH / CF_FOCAL_LENGTH)
private const val CF_START_SLOPE = 0.70f
private const val CF_FAN_ANGLE_DEG = 60f
private const val CF_VANISH_Y = 0.16f
private const val CF_MAX_GLIDE_SPEED = 14f
private const val CF_MAX_FLING_VELOCITY = 18f
private const val CF_FLING_PROJECTION = 0.30f
private val EaseOutCubic = CubicBezierEasing(0.33f, 1f, 0.68f, 1f)

private fun depthDistance(distance: Float): Float {
    val a = abs(distance)
    if (a >= 1f) return CF_SIDE_DEPTH
    return CF_SIDE_DEPTH * a * a * (3f - 2f * a)
}

private fun projectedCenterDistance(distance: Float): Float {
    val a = abs(distance)
    if (a >= 1f) return CF_FIRST_SCREEN_CENTER + (a - 1f) * CF_FAR_SCREEN_STEP
    val c2 = 3f * CF_FIRST_SCREEN_CENTER - 2f * CF_START_SLOPE - CF_FAR_SCREEN_STEP
    val c3 = CF_START_SLOPE + CF_FAR_SCREEN_STEP - 2f * CF_FIRST_SCREEN_CENTER
    return CF_START_SLOPE * a + c2 * a * a + c3 * a * a * a
}

private fun centerDistance(distance: Float): Float {
    val a = abs(distance)
    return projectedCenterDistance(a) * (1f + depthDistance(a) / CF_FOCAL_LENGTH)
}

/**
 * 1:1 port of Flutter's `LokalCoverFlow`:
 * - Continuous fractional position with momentum glide & rubber-band ends
 * - Stable `key(album.key)` per cover (no state recycling / teleporting)
 * - Clean square sleeves with soft shadow (NO fake floor reflection, horizon line, or dimming box)
 * - **Tap** any cover to bring it forward and play immediately
 * - **Long-press** the facing cover to flip it 180° to its track list
 */
@Composable
fun AppleCoverFlow(
    albums: List<CoverFlowAlbum>,
    onPlayAlbum: (CoverFlowAlbum) -> Unit,
    onPlayTrackFromAlbum: (Track, List<Track>, String) -> Unit,
    onSelectAlbum: (CoverFlowAlbum) -> Unit,
    initialIndex: Int = -1,
    onActiveIndexChanged: (Int) -> Unit = {},
    compact: Boolean = false,
    modifier: Modifier = Modifier
) {
    if (albums.isEmpty()) return

    val palette = LocalLokalPalette.current
    val density = LocalDensity.current
    val config = LocalConfiguration.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val systemReduced = LocalReducedMotion.current
    val isPerf = palette.renderingBudget != RenderingBudget.FULL
    val reduced = systemReduced || isPerf
    val isTablet = com.lokal.music.nativeapp.ui.theme.LocalLokalWindowSpec.current.isTablet || config.screenWidthDp >= 600

    val lastIndex = max(0, albums.lastIndex)
    val initialCenter = if (initialIndex in albums.indices) initialIndex else (albums.size / 2).coerceIn(0, lastIndex)
    val position = remember { Animatable(initialCenter.toFloat()) }
    val flipAnim = remember { Animatable(0f) }

    LaunchedEffect(albums.size, albums.firstOrNull()?.key) {
        val target = if (initialIndex in albums.indices) initialIndex else (albums.size / 2).coerceIn(0, lastIndex)
        position.snapTo(target.toFloat())
    }

    val activeIndex by remember(lastIndex) {
        derivedStateOf { position.value.roundToInt().coerceIn(0, lastIndex) }
    }
    var lastHapticIndex by remember { mutableIntStateOf(initialCenter) }
    LaunchedEffect(activeIndex) {
        onActiveIndexChanged(activeIndex)
        if (activeIndex != lastHapticIndex) {
            lastHapticIndex = activeIndex
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        }
        if (flipAnim.value > 0f) {
            if (systemReduced) flipAnim.snapTo(0f) else flipAnim.animateTo(0f, tween(280, easing = EaseOutCubic))
        }
    }

    fun glideTo(targetRaw: Float) {
        val target = targetRaw.coerceIn(0f, lastIndex.toFloat())
        val dist = abs(target - position.value)
        scope.launch {
            if (dist < 0.0001f || systemReduced) {
                position.snapTo(target)
            } else {
                val ms = ((1000f * 3f * dist) / CF_MAX_GLIDE_SPEED).coerceIn(220f, 6000f).toInt()
                position.animateTo(target, tween(durationMillis = ms, easing = EaseOutCubic))
            }
        }
    }

    fun settle(velocityAlbumsPerSec: Float) {
        val safeVel = if (velocityAlbumsPerSec.isFinite()) {
            velocityAlbumsPerSec.coerceIn(-CF_MAX_FLING_VELOCITY, CF_MAX_FLING_VELOCITY)
        } else 0f
        val projected = position.value + safeVel * CF_FLING_PROJECTION
        glideTo(projected.roundToInt().toFloat())
    }

    fun toggleFlip() {
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        scope.launch {
            val target = if (flipAnim.value > 0.5f) 0f else 1f
            if (systemReduced) flipAnim.snapTo(target) else flipAnim.animateTo(target, tween(450, easing = EaseOutCubic))
        }
    }

    val latestAlbums by rememberUpdatedState(albums)
    val latestOnPlayAlbum by rememberUpdatedState(onPlayAlbum)

    fun selectAndPlay(index: Int) {
        val current = latestAlbums
        if (current.isEmpty()) return
        val safe = index.coerceIn(0, current.lastIndex)
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        if (flipAnim.value > 0f) {
            scope.launch {
                if (systemReduced) flipAnim.snapTo(0f) else flipAnim.animateTo(0f, tween(250))
            }
        }
        if (safe != activeIndex) {
            glideTo(safe.toFloat())
        }
        latestOnPlayAlbum(current[safe])
    }

    val active = albums[activeIndex]

    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val maxCap = when {
            compact -> 210.dp
            isTablet -> 360.dp
            else -> 250.dp
        }
        val widthBound = maxWidth * (if (isTablet) 0.46f else 0.60f)
        val heightBound = config.screenHeightDp.dp * (if (isTablet) 0.44f else 0.30f)
        val sleeveDp = min(maxCap, min(widthBound, heightBound))
        val sleevePx = with(density) { sleeveDp.toPx() }
        val stageWidthPx = with(density) { maxWidth.toPx() }
        val albumWidthPx = sleevePx * 0.55f
        val stageHeightDp = sleeveDp * 1.18f
        val stageHeightPx = with(density) { stageHeightDp.toPx() }
        val topOffsetPx = sleevePx * 0.06f
        val sleeveShape = RoundedCornerShape(LokalRadius.Xs.plus(2.dp)) // 6.dp matching Flutter

        fun projectedQuad(index: Int): List<Offset> {
            val d = index - position.value
            val ad = abs(d)
            val s = sign(d)
            val near = ad.coerceIn(0f, 1f)
            val dx = if (reduced) d * sleevePx * 1.06f else s * sleevePx * centerDistance(ad)
            val depth = if (reduced) 0f else -sleevePx * depthDistance(ad)
            val angleRad = (if (reduced) 0f else -s * (2f * near - near * near) * CF_FAN_ANGLE_DEG * Math.PI.toFloat() / 180f) +
                (if (index == activeIndex) flipAnim.value * Math.PI.toFloat() else 0f)
            val vanish = sleevePx * CF_VANISH_Y
            fun project(x: Float, y: Float): Offset {
                val wx = dx + cos(angleRad) * x
                val wz = depth - sin(angleRad) * x
                val sc = if (reduced) 1f else 1f / (1f - wz / (CF_FOCAL_LENGTH * sleevePx))
                return Offset(
                    stageWidthPx / 2f + wx * sc,
                    topOffsetPx + sleevePx * 0.50f + (if (reduced) y else vanish + (y - vanish) * sc)
                )
            }
            val half = sleevePx / 2f
            return listOf(
                project(-half, -half),
                project(half, -half),
                project(half, half),
                project(-half, half)
            )
        }

        fun insideQuad(pt: Offset, corners: List<Offset>): Boolean {
            var signFlag: Boolean? = null
            for (i in corners.indices) {
                val a = corners[i]
                val b = corners[(i + 1) % corners.size]
                val cross = (b.x - a.x) * (pt.y - a.y) - (b.y - a.y) * (pt.x - a.x)
                if (abs(cross) < 0.0001f) continue
                val pos = cross > 0f
                if (signFlag != null && signFlag != pos) return false
                signFlag = pos
            }
            return signFlag != null
        }

        fun indexAt(x: Float, y: Float): Int {
            val offset = x - stageWidthPx / 2f
            if (reduced) {
                return (position.value + offset / (sleevePx * 1.06f)).roundToInt().coerceIn(0, lastIndex)
            }
            val pos = position.value
            val radius = 5
            val first = max(0, floor(pos).toInt() - radius)
            val last = min(lastIndex, ceil(pos).toInt() + radius)
            val order = (first..last).sortedBy { abs(it - pos) }
            val pt = Offset(x, y)
            for (i in order) {
                if (insideQuad(pt, projectedQuad(i))) return i
            }
            var best = 0
            var minDist = Float.POSITIVE_INFINITY
            for (i in 0..lastIndex) {
                val d = i - pos
                val proj = sign(d) * projectedCenterDistance(d)
                val dist = abs(proj * sleevePx - offset)
                if (dist < minDist) {
                    minDist = dist
                    best = i
                }
            }
            return best
        }

        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(stageHeightDp)
                    .pointerInput(albums, reduced, sleevePx, stageWidthPx) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            val isCenterFlipped = flipAnim.value > 0.5f
                            val hitIdx = indexAt(down.position.x, down.position.y)
                            // When the center sleeve is flipped, let its inner tracklist & PLAY button handle taps/scrolls.
                            if (isCenterFlipped && hitIdx == activeIndex) {
                                return@awaitEachGesture
                            }

                            var dragging = false
                            var longPressed = false
                            val tracker = VelocityTracker()
                            tracker.addPosition(down.uptimeMillis, down.position)

                            // Race horizontal drag slop against long-press timeout.
                            val dragChange = try {
                                withTimeout(viewConfiguration.longPressTimeoutMillis) {
                                    awaitHorizontalTouchSlopOrCancellation(down.id) { change, over ->
                                        change.consume()
                                        dragging = true
                                        scope.launch { position.stop() }
                                        val nextRaw = position.value - over / albumWidthPx
                                        val next = if (nextRaw < 0f || nextRaw > lastIndex.toFloat()) {
                                            position.value - over / albumWidthPx / 3f
                                        } else nextRaw
                                        scope.launch { position.snapTo(next) }
                                    }
                                }
                            } catch (_: TimeoutCancellationException) {
                                longPressed = true
                                if (hitIdx == activeIndex) {
                                    toggleFlip()
                                } else {
                                    glideTo(hitIdx.toFloat())
                                }
                                null
                            }

                            if (dragging && dragChange != null) {
                                tracker.addPosition(dragChange.uptimeMillis, dragChange.position)
                                val completed = horizontalDrag(dragChange.id) { change ->
                                    val dx = change.positionChange().x
                                    change.consume()
                                    tracker.addPosition(change.uptimeMillis, change.position)
                                    val step = -dx / albumWidthPx
                                    val rawNext = position.value + step
                                    val next = if (rawNext < 0f || rawNext > lastIndex.toFloat()) {
                                        position.value + step / 3f
                                    } else rawNext
                                    scope.launch { position.snapTo(next) }
                                }
                                val vx = if (completed) tracker.calculateVelocity().x else 0f
                                settle(-vx / albumWidthPx)
                            } else if (!longPressed) {
                                // Clean tap: only trigger if pointer lifted cleanly without being consumed by a scroll.
                                val endChange = currentEvent.changes.firstOrNull { it.id == down.id }
                                if (endChange != null && !endChange.pressed && !endChange.isConsumed) {
                                    selectAndPlay(hitIdx)
                                }
                            }
                        }
                    },
                contentAlignment = Alignment.TopCenter
            ) {
                val pos = position.value
                val radius = if (reduced) 2 else 5
                val first = max(0, floor(pos).toInt() - radius)
                val last = min(lastIndex, ceil(pos).toInt() + radius)
                val visible = (first..last).sortedByDescending { abs(it - pos) }

                visible.forEach { i ->
                    val album = albums[i]
                    key(album.key) {
                        val d = i - pos
                        val ad = abs(d)
                        val s = sign(d)
                        val near = ad.coerceIn(0f, 1f)
                        val isCenter = i == activeIndex
                        val flip = if (isCenter) flipAnim.value else 0f
                        val showBack = flip > 0.5f

                        val depth = if (reduced) 0f else depthDistance(ad)
                        val scale = if (reduced) 1f else 1f / (1f + depth / CF_FOCAL_LENGTH)
                        val tx = if (reduced) d * sleevePx * 1.06f else s * sleevePx * projectedCenterDistance(ad)
                        val rotY = (if (reduced) 0f else -s * (2f * near - near * near) * CF_FAN_ANGLE_DEG) + (flip * 180f)
                        val alphaVal = (1f - (ad - 4f).coerceIn(0f, 1f))
                        val camDist = (CF_FOCAL_LENGTH * sleeveDp.value / 72f).coerceAtLeast(6f)

                        // Pre-allocated per-sleeve drawing buffers (zero allocations per frame!)
                        val polyMatrix = remember { android.graphics.Matrix() }
                        val polySrc = remember { FloatArray(8) }
                        val polyDst = remember { FloatArray(8) }
                        val dropPaint = remember {
                            android.graphics.Paint().apply {
                                isAntiAlias = true
                                color = 0x52000000
                            }
                        }

                        Box(
                            modifier = Modifier
                                .padding(top = sleeveDp * 0.06f)
                                .size(sleeveDp)
                                .zIndex(100f - ad)
                                .graphicsLayer { alpha = alphaVal }
                                .drawWithContent {
                                    // Exact port of Flutter's matrix: translate + rotate about the cover's own
                                    // centre, THEN the perspective divide from the stage centre, with the
                                    // vanishing point 16% below. projectedQuad is the same model the hit test
                                    // uses, so what is drawn is what is tapped.
                                    val quad = projectedQuad(i)
                                    val ox = stageWidthPx / 2f - sleevePx / 2f
                                    val oy = topOffsetPx
                                    polySrc[0] = 0f; polySrc[1] = 0f
                                    polySrc[2] = size.width; polySrc[3] = 0f
                                    polySrc[4] = size.width; polySrc[5] = size.height
                                    polySrc[6] = 0f; polySrc[7] = size.height
                                    for (k in 0 until 4) {
                                        polyDst[k * 2] = quad[k].x - ox
                                        polyDst[k * 2 + 1] = quad[k].y - oy
                                    }
                                    polyMatrix.reset()
                                    val ok = polyMatrix.setPolyToPoly(polySrc, 0, polyDst, 0, 4)
                                    drawIntoCanvas { c ->
                                        val nc = c.nativeCanvas
                                        nc.save()
                                        if (ok) nc.concat(polyMatrix)
                                        if (!isPerf) {
                                            val dn = density.density
                                            nc.drawRoundRect(
                                                2f * dn,
                                                12f * dn,
                                                size.width - 2f * dn,
                                                size.height + 10f * dn,
                                                8f * dn,
                                                8f * dn,
                                                dropPaint
                                            )
                                        }
                                        drawContent()
                                        nc.restore()
                                    }
                                }
                        ) {
                            Box(Modifier.fillMaxSize().clip(sleeveShape)) {
                            if (showBack) {
                                CoverSleeveBack(
                                    album = album,
                                    onFlipBack = { toggleFlip() },
                                    onPlayAlbum = { onPlayAlbum(album) },
                                    onPlayTrackFromAlbum = onPlayTrackFromAlbum
                                )
                            } else {
                                CoverSleeveArtwork(
                                    album = album,
                                    modifier = Modifier.fillMaxSize()
                                )
                            }
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(4.dp))

            // Clean centered caption below stage (title + artist)
            AnimatedContent(
                targetState = active,
                transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(140)) },
                label = "cfCaption"
            ) { shown ->
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = shown.album,
                        style = MaterialTheme.typography.titleMedium,
                        fontSize = LokalType.Title,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.textPrimary,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .clip(RoundedCornerShape(LokalRadius.Sm))
                            .clickable { onSelectAlbum(shown) }
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                    Text(
                        text = shown.artist,
                        fontSize = LokalType.BodyLarge,
                        color = palette.textSecondary,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            if (isTablet && !compact) {
                Row(
                    modifier = Modifier.padding(top = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    IconButton(
                        enabled = activeIndex > 0,
                        onClick = { glideTo((activeIndex - 1).toFloat()) }
                    ) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Previous album",
                            tint = if (activeIndex > 0) palette.textPrimary else palette.textMuted
                        )
                    }
                    Text(
                        text = "${activeIndex + 1} / ${albums.size}",
                        fontFamily = DMMonoFontFamily,
                        fontSize = LokalType.Micro,
                        color = palette.textSecondary
                    )
                    IconButton(
                        enabled = activeIndex < lastIndex,
                        onClick = { glideTo((activeIndex + 1).toFloat()) }
                    ) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowForward,
                            contentDescription = "Next album",
                            tint = if (activeIndex < lastIndex) palette.textPrimary else palette.textMuted
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CoverSleeveBack(
    album: CoverFlowAlbum,
    onFlipBack: () -> Unit,
    onPlayAlbum: () -> Unit,
    onPlayTrackFromAlbum: (Track, List<Track>, String) -> Unit
) {
    val palette = LocalLokalPalette.current
    val shape = RoundedCornerShape(6.dp)
    Column(
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer { rotationY = 180f }
            .background(palette.surfaceElevated)
            .border(1.dp, palette.border2, shape)
            .padding(14.dp),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = album.album,
                fontSize = LokalType.Body,
                fontWeight = FontWeight.SemiBold,
                color = palette.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).padding(end = 6.dp)
            )
            Text(
                text = "Cover",
                fontFamily = DMMonoFontFamily,
                fontSize = LokalType.Micro,
                color = palette.accent,
                modifier = Modifier.clickable(onClick = onFlipBack)
            )
        }
        Spacer(Modifier.height(6.dp))
        LazyColumn(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            itemsIndexed(album.tracks) { idx, tr ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(LokalRadius.Xs))
                        .clickable { onPlayTrackFromAlbum(tr, album.tracks, album.album) }
                        .padding(vertical = 3.dp, horizontal = 2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "${idx + 1}",
                        fontFamily = DMMonoFontFamily,
                        fontSize = LokalType.Micro,
                        color = palette.textMuted,
                        modifier = Modifier.width(20.dp)
                    )
                    Text(
                        text = tr.title,
                        fontSize = LokalType.Caption,
                        color = palette.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(LokalRadius.Md))
                .background(palette.accent)
                .clickable(onClick = onPlayAlbum)
                .padding(horizontal = 12.dp, vertical = 6.dp)
        ) {
            Text(
                text = "PLAY",
                fontFamily = DMMonoFontFamily,
                fontSize = LokalType.Micro,
                fontWeight = FontWeight.SemiBold,
                color = palette.onAccent
            )
        }
    }
}

@Composable
private fun CoverSleeveArtwork(
    album: CoverFlowAlbum,
    modifier: Modifier = Modifier
) {
    val palette = LocalLokalPalette.current
    val fallback = remember(album.key) { ambientColorForSeed(album.key, palette.accent) }
    Box(
        modifier = modifier.background(
            Brush.linearGradient(listOf(fallback.copy(alpha = 0.45f), palette.surfaceElevated))
        ),
        contentAlignment = Alignment.Center
    ) {
        if (!album.artworkUri.isNullOrBlank()) {
            val ctx = androidx.compose.ui.platform.LocalContext.current
            val req = remember(album.artworkUri) {
                val uri = album.artworkUri.orEmpty()
                coil.request.ImageRequest.Builder(ctx)
                    .data(if (uri.startsWith("/")) java.io.File(uri) else uri)
                    .size(coil.size.Size(384, 384))
                    .memoryCacheKey("cf384:$uri")
                    .diskCacheKey("cf384:$uri")
                    .crossfade(false)
                    .build()
            }
            AsyncImage(
                model = req,
                contentDescription = "${album.album} by ${album.artist}",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            Text(
                text = album.album,
                style = MaterialTheme.typography.titleMedium,
                color = palette.textPrimary,
                textAlign = TextAlign.Center,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(14.dp)
            )
        }
    }
}
