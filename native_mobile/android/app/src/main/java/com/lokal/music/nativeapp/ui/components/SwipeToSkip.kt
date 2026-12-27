package com.lokal.music.nativeapp.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onSizeChanged
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.sign

/**
 * Seamless 1:1 adjacent-card deck swipe for non-fullscreen cover art:
 * - Current cover follows finger smoothly (subtle 5% scale, zero jarring tilt).
 * - Incoming adjacent cover slides cleanly into center alongside the outgoing cover.
 * - On commit, the incoming cover lands dead-center at full scale/alpha and holds until
 *   the player emits the new track ID, snapping offset to 0 in the exact same frame so
 *   there is NEVER an old-cover snap-back or flash!
 */
class SwipeToSkipState internal constructor(private val scope: CoroutineScope) {
    internal val offsetX = Animatable(0f)
    internal var widthPx = 0f
    internal var gapPx = 28f

    var committedDir by mutableStateOf(0f)
        private set
    private var settleJob: Job? = null
    private var lastTrackId: String? = null

    val translationX: Float get() = offsetX.value
    val stridePx: Float get() = (widthPx + gapPx).coerceAtLeast(1f)
    val progress: Float get() = (abs(offsetX.value) / stridePx).coerceIn(0f, 1f)

    fun onTrackChanged(trackId: String?) {
        if (trackId != null && trackId != lastTrackId) {
            lastTrackId = trackId
            if (committedDir != 0f) {
                settleJob?.cancel()
                committedDir = 0f
                scope.launch { offsetX.snapTo(0f) }
            }
        }
    }

    internal fun dragTo(x: Float) {
        scope.launch { offsetX.snapTo(x) }
    }

    internal fun interrupt() {
        settleJob?.cancel()
        committedDir = 0f
        scope.launch { offsetX.stop() }
    }

    internal fun release(
        velocityPxPerSec: Float,
        flingThresholdPx: Float,
        canNext: Boolean,
        canPrevious: Boolean,
        onNext: () -> Unit,
        onPrevious: () -> Unit,
        onCommitted: () -> Unit
    ) {
        val x = offsetX.value
        val dir = if (abs(velocityPxPerSec) > flingThresholdPx) sign(velocityPxPerSec) else sign(x)
        val allowed = (dir < 0f && canNext) || (dir > 0f && canPrevious)
        val commit = allowed && widthPx > 0f && (abs(x) > widthPx * 0.22f || abs(velocityPxPerSec) > flingThresholdPx)
        settleJob?.cancel()
        settleJob = scope.launch {
            if (commit && dir != 0f) {
                committedDir = dir
                val target = dir * stridePx
                offsetX.animateTo(
                    target,
                    tween(durationMillis = 190, easing = FastOutSlowInEasing)
                )
                onCommitted()
                if (dir < 0f) onNext() else onPrevious()
                // Hold the visually landed incoming cover until onTrackChanged() swaps the center slot;
                // safety timeout resets cleanly if the track didn't change (e.g. >10s restart or repeat-one).
                delay(240L)
                if (committedDir != 0f) {
                    committedDir = 0f
                    offsetX.snapTo(0f)
                }
            } else {
                committedDir = 0f
                offsetX.animateTo(
                    0f,
                    spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMedium)
                )
            }
        }
    }
}

@Composable
fun rememberSwipeToSkipState(): SwipeToSkipState {
    val scope = rememberCoroutineScope()
    return remember { SwipeToSkipState(scope) }
}

fun Modifier.swipeToSkip(
    state: SwipeToSkipState,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onCommitted: () -> Unit = {},
    canNext: Boolean = true,
    canPrevious: Boolean = true,
    flingThresholdDpPerSec: Float = 520f
): Modifier = composed {
    val latestNext by rememberUpdatedState(onNext)
    val latestPrev by rememberUpdatedState(onPrevious)
    val latestCommitted by rememberUpdatedState(onCommitted)
    val latestCanNext by rememberUpdatedState(canNext)
    val latestCanPrev by rememberUpdatedState(canPrevious)
    this
        .onSizeChanged {
            state.widthPx = it.width.toFloat()
            state.gapPx = (it.width * 0.08f).coerceIn(18f, 36f)
        }
        .pointerInput(state) {
            val flingThresholdPx = flingThresholdDpPerSec * density
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                var raw = 0f
                val slopped = awaitHorizontalTouchSlopOrCancellation(down.id) { change, overSlop ->
                    change.consume()
                    raw = overSlop
                }
                if (slopped != null) {
                    state.interrupt()
                    val tracker = VelocityTracker()
                    tracker.addPosition(slopped.uptimeMillis, slopped.position)
                    val damped0 = applyEdgeResistance(raw, latestCanNext, latestCanPrev)
                    state.dragTo(damped0)
                    val completed = horizontalDrag(slopped.id) { change ->
                        raw += change.positionChange().x
                        tracker.addPosition(change.uptimeMillis, change.position)
                        change.consume()
                        state.dragTo(applyEdgeResistance(raw, latestCanNext, latestCanPrev))
                    }
                    val vx = if (completed) tracker.calculateVelocity().x else 0f
                    state.release(
                        vx,
                        flingThresholdPx,
                        latestCanNext,
                        latestCanPrev,
                        latestNext,
                        latestPrev,
                        latestCommitted
                    )
                }
            }
        }
        .graphicsLayer {
            translationX = state.translationX
            val p = state.progress
            val s = 1f - 0.05f * p
            scaleX = s
            scaleY = s
            alpha = 1f - 0.18f * p
        }
}

private fun applyEdgeResistance(raw: Float, canNext: Boolean, canPrevious: Boolean): Float {
    if (raw < 0f && !canNext) return raw * 0.25f
    if (raw > 0f && !canPrevious) return raw * 0.25f
    return raw
}

/**
 * Swipe to skip WITHOUT moving anything: for the full-bleed cover, where sliding the whole screen looks wrong.
 * The artwork crossfades instead (like Flutter's full cover); this only decides next/previous.
 */
fun Modifier.swipeToSkipInPlace(
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onCommitted: () -> Unit = {},
    canNext: Boolean = true,
    canPrevious: Boolean = true,
    flingThresholdDpPerSec: Float = 550f
): Modifier = composed {
    val latestCanNextIp by rememberUpdatedState(canNext)
    val latestCanPrevIp by rememberUpdatedState(canPrevious)
    var lastCommitUptime by remember { mutableStateOf(0L) }
    val latestNext by rememberUpdatedState(onNext)
    val latestPrev by rememberUpdatedState(onPrevious)
    val latestCommitted by rememberUpdatedState(onCommitted)
    var widthPx by remember { mutableStateOf(1f) }
    this
        .onSizeChanged { widthPx = it.width.toFloat().coerceAtLeast(1f) }
        .pointerInput(Unit) {
            val flingThresholdPx = flingThresholdDpPerSec * density
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                var raw = 0f
                val slopped = awaitHorizontalTouchSlopOrCancellation(down.id) { change, overSlop ->
                    change.consume()
                    raw = overSlop
                }
                if (slopped != null) {
                    val tracker = VelocityTracker()
                    tracker.addPosition(slopped.uptimeMillis, slopped.position)
                    val completed = horizontalDrag(slopped.id) { change ->
                        raw += change.positionChange().x
                        tracker.addPosition(change.uptimeMillis, change.position)
                        change.consume()
                    }
                    val vx = if (completed) tracker.calculateVelocity().x else 0f
                    val commit = abs(raw) > widthPx * 0.18f || abs(vx) > flingThresholdPx
                    val dir = if (abs(vx) > flingThresholdPx) sign(vx) else sign(raw)
                    val allowed = (dir < 0f && latestCanNextIp) || (dir > 0f && latestCanPrevIp)
                    val now = android.os.SystemClock.uptimeMillis()
                    // Throttle: rapid-fire swipes would spawn a decoder + image pipeline per track and crash the app.
                    if (commit && dir != 0f && allowed && now - lastCommitUptime >= 320L) {
                        lastCommitUptime = now
                        latestCommitted()
                        if (dir < 0f) latestNext() else latestPrev()
                    }
                }
            }
        }
}
