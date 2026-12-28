package com.lokal.music.nativeapp.ui.components

import android.graphics.Bitmap
import android.util.LruCache
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.core.graphics.drawable.toBitmap
import coil.Coil
import coil.request.ImageRequest
import coil.request.SuccessResult
import coil.size.Size
import com.lokal.music.nativeapp.model.RenderingBudget
import com.lokal.music.nativeapp.ui.theme.ambientColorForSeed
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val tinyBlurCache = LruCache<String, ImageBitmap>(24)

/**
 * Fast 3-pass separable box blur on a tiny bitmap (e.g. 48×48).
 * Approximates a wide Gaussian blur in < 0.4ms with ZERO RenderEffect / AdrenoVK shader overhead.
 */
fun blurTinyBitmap(src: Bitmap, radius: Int): Bitmap {
    val w = src.width
    val h = src.height
    if (w <= 2 || h <= 2 || radius <= 0) return src
    val r = radius.coerceIn(1, 16)
    val count = w * h
    var pixels = IntArray(count)
    var temp = IntArray(count)
    src.getPixels(pixels, 0, w, 0, 0, w, h)
    val div = r * 2 + 1

    repeat(3) {
        // Horizontal pass
        for (y in 0 until h) {
            val rowOff = y * w
            var aSum = 0; var rSum = 0; var gSum = 0; var bSum = 0
            for (i in -r..r) {
                val p = pixels[rowOff + i.coerceIn(0, w - 1)]
                aSum += (p ushr 24) and 0xFF
                rSum += (p ushr 16) and 0xFF
                gSum += (p ushr 8) and 0xFF
                bSum += p and 0xFF
            }
            for (x in 0 until w) {
                temp[rowOff + x] = ((aSum / div) shl 24) or ((rSum / div) shl 16) or ((gSum / div) shl 8) or (bSum / div)
                val pOut = pixels[rowOff + (x - r).coerceIn(0, w - 1)]
                val pIn = pixels[rowOff + (x + r + 1).coerceIn(0, w - 1)]
                aSum += ((pIn ushr 24) and 0xFF) - ((pOut ushr 24) and 0xFF)
                rSum += ((pIn ushr 16) and 0xFF) - ((pOut ushr 16) and 0xFF)
                gSum += ((pIn ushr 8) and 0xFF) - ((pOut ushr 8) and 0xFF)
                bSum += (pIn and 0xFF) - (pOut and 0xFF)
            }
        }
        // Vertical pass
        for (x in 0 until w) {
            var aSum = 0; var rSum = 0; var gSum = 0; var bSum = 0
            for (i in -r..r) {
                val p = temp[i.coerceIn(0, h - 1) * w + x]
                aSum += (p ushr 24) and 0xFF
                rSum += (p ushr 16) and 0xFF
                gSum += (p ushr 8) and 0xFF
                bSum += p and 0xFF
            }
            for (y in 0 until h) {
                pixels[y * w + x] = ((aSum / div) shl 24) or ((rSum / div) shl 16) or ((gSum / div) shl 8) or (bSum / div)
                val pOut = temp[(y - r).coerceIn(0, h - 1) * w + x]
                val pIn = temp[(y + r + 1).coerceIn(0, h - 1) * w + x]
                aSum += ((pIn ushr 24) and 0xFF) - ((pOut ushr 24) and 0xFF)
                rSum += ((pIn ushr 16) and 0xFF) - ((pOut ushr 16) and 0xFF)
                gSum += ((pIn ushr 8) and 0xFF) - ((pOut ushr 8) and 0xFF)
                bSum += (pIn and 0xFF) - (pOut and 0xFF)
            }
        }
    }
    return Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
}

/**
 * Software pre-blurred 48×48 artwork image backed by [tinyBlurCache].
 * Completely eliminates full-screen RenderEffect Gaussian blur shaders that stall AdrenoVK on Samsung devices.
 */
@Composable
fun FastBlurredArtwork(
    artworkUri: String?,
    radius: Int = 6,
    colorFilter: ColorFilter? = null,
    contentScale: ContentScale = ContentScale.Crop,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val cacheKey = remember(artworkUri, radius) {
        artworkUri?.takeIf { it.isNotBlank() }?.let { "b48_r$radius:$it" }
    }
    var blurred by remember(cacheKey) {
        mutableStateOf(cacheKey?.let { tinyBlurCache.get(it) })
    }

    LaunchedEffect(cacheKey) {
        if (cacheKey == null || artworkUri.isNullOrBlank()) {
            blurred = null
            return@LaunchedEffect
        }
        tinyBlurCache.get(cacheKey)?.let {
            blurred = it
            return@LaunchedEffect
        }
        val result = withContext(Dispatchers.IO) {
            runCatching {
                val req = ImageRequest.Builder(context)
                    .data(if (artworkUri.startsWith("/")) java.io.File(artworkUri) else artworkUri)
                    .size(Size(48, 48))
                    .allowHardware(false)
                    .crossfade(false)
                    .memoryCacheKey("raw48:$artworkUri")
                    .build()
                val res = Coil.imageLoader(context).execute(req) as? SuccessResult ?: return@runCatching null
                val raw = res.drawable.toBitmap(48, 48, Bitmap.Config.ARGB_8888)
                blurTinyBitmap(raw, radius).asImageBitmap()
            }.getOrNull()
        }
        if (result != null) {
            tinyBlurCache.put(cacheKey, result)
            blurred = result
        }
    }

    val bmp = blurred
    if (bmp != null) {
        Image(
            bitmap = bmp,
            contentDescription = null,
            contentScale = contentScale,
            filterQuality = FilterQuality.High,
            colorFilter = colorFilter,
            modifier = modifier
        )
    }
}

/**
 * Software pre-blurred version of a live video/motion frame (downscaled to 48×48 + blurred once per frame).
 */
@Composable
fun FastBlurredFrame(
    frame: ImageBitmap,
    radius: Int = 5,
    colorFilter: ColorFilter? = null,
    contentScale: ContentScale = ContentScale.Crop,
    modifier: Modifier = Modifier
) {
    val blurred = remember(frame, radius) {
        runCatching {
            val androidBmp = frame.asAndroidBitmap()
            val tiny = Bitmap.createScaledBitmap(androidBmp, 48, 48, true)
            val soft = blurTinyBitmap(tiny, radius)
            if (tiny !== androidBmp && tiny !== soft) tiny.recycle()
            soft.asImageBitmap()
        }.getOrDefault(frame)
    }
    Image(
        bitmap = blurred,
        contentDescription = null,
        contentScale = contentScale,
        filterQuality = FilterQuality.High,
        colorFilter = colorFilter,
        modifier = modifier
    )
}

/**
 * Luminous High-Chroma Multi-Layer Atmospheric Backdrop with smooth track-to-track crossfade:
 * - Uses 48×48 pre-blurred bitmaps (ZERO RenderEffect / GPU blur shader overhead on AdrenoVK!)
 * - Free GPU `graphicsLayer` transforms drive ambient drift with zero 120Hz recompositions.
 */
@Composable
fun AmbientMeshBackdrop(
    artworkUri: String?,
    seed: String?,
    blurIntensity: Int = 78,
    renderingBudget: RenderingBudget = RenderingBudget.FULL,
    animate: Boolean = true,
    modifier: Modifier = Modifier
) {
    val targetFallback = remember(seed) { ambientColorForSeed(seed, Color(0xFF26222C)) }
    val targetSecondary = remember(seed) { ambientColorForSeed("${seed ?: ""}_alt", Color(0xFF1F2B3A)) }
    val fallbackHue by animateColorAsState(
        targetValue = targetFallback,
        animationSpec = tween(durationMillis = 650, easing = FastOutSlowInEasing),
        label = "backdropPrimaryHue"
    )
    val secondaryHue by animateColorAsState(
        targetValue = targetSecondary,
        animationSpec = tween(durationMillis = 650, easing = FastOutSlowInEasing),
        label = "backdropSecondaryHue"
    )

    val clampedIntensity = (blurIntensity / 100f).coerceIn(0.20f, 1.0f)
    val isUltra = renderingBudget == RenderingBudget.ULTRA
    val isPerf = renderingBudget == RenderingBudget.PERFORMANCE
    val shouldDrift = animate && renderingBudget == RenderingBudget.FULL

    val transition = rememberInfiniteTransition(label = "ambientMeshDrift")
    val driftAState = if (shouldDrift) {
        transition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 22_000, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "driftA"
        )
    } else {
        remember { androidx.compose.runtime.mutableFloatStateOf(0.35f) }
    }
    val driftBState = if (shouldDrift) {
        transition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 28_000, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "driftB"
        )
    } else {
        remember { androidx.compose.runtime.mutableFloatStateOf(0.35f) }
    }

    val satPrimary = remember(isPerf) {
        ColorMatrix().apply { setToSaturation(if (isPerf) 1.75f else 2.15f) }
    }
    val satSecondary = remember {
        ColorMatrix().apply { setToSaturation(2.4f) }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color(0xFF0A090C))
    ) {
        if (!isUltra) {
            Crossfade(
                targetState = artworkUri,
                animationSpec = tween(durationMillis = 650, easing = FastOutSlowInEasing),
                label = "backdropArtworkCrossfade",
                modifier = Modifier.fillMaxSize()
            ) { currentUri ->
                Box(modifier = Modifier.fillMaxSize()) {
                    if (!currentUri.isNullOrBlank()) {
                        // Layer 1: Primary high-chroma pre-blurred wash (0 GPU blur shaders!)
                        FastBlurredArtwork(
                            artworkUri = currentUri,
                            radius = if (isPerf) 5 else 7,
                            colorFilter = ColorFilter.colorMatrix(satPrimary),
                            modifier = Modifier
                                .fillMaxSize()
                                .alpha((0.68f + clampedIntensity * 0.26f).coerceIn(0f, 0.96f))
                                .graphicsLayer {
                                    val d = driftAState.value
                                    val s = 1.26f + d * 0.10f
                                    scaleX = s
                                    scaleY = s
                                    translationX = -24f + d * 48f
                                    translationY = -14f + d * 28f
                                    rotationZ = d * 6f
                                }
                        )

                        // Layer 2: Counter-drifting inverted chromatic pool
                        if (!isPerf) {
                            FastBlurredArtwork(
                                artworkUri = currentUri,
                                radius = 9,
                                colorFilter = ColorFilter.colorMatrix(satSecondary),
                                modifier = Modifier
                                    .fillMaxSize()
                                    .alpha((0.28f + clampedIntensity * 0.22f).coerceIn(0f, 0.54f))
                                    .graphicsLayer {
                                        val d = driftBState.value
                                        val s = 1.32f + d * 0.10f
                                        scaleX = s
                                        scaleY = s
                                        translationX = 26f - d * 52f
                                        translationY = 20f - d * 40f
                                        rotationZ = 180f - d * 8f
                                    }
                            )
                        }
                    } else {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(
                                    Brush.radialGradient(
                                        0.0f to fallbackHue.copy(alpha = 0.85f * clampedIntensity),
                                        0.55f to secondaryHue.copy(alpha = 0.55f),
                                        1.0f to Color(0xFF08080A),
                                        center = Offset(280f, 340f),
                                        radius = 1250f
                                    )
                                )
                        )
                    }
                }
            }

            // Layer 3: Subtle smooth radial luminance lift behind artwork center
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.radialGradient(
                            colors = listOf(
                                fallbackHue.copy(alpha = 0.16f * clampedIntensity),
                                Color.White.copy(alpha = 0.06f * clampedIntensity),
                                Color.Transparent
                            ),
                            center = Offset(320f, 440f),
                            radius = 900f
                        )
                    )
            )
        } else {
            // Ultra zero-blur smooth gradient
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.radialGradient(
                            0.0f to fallbackHue.copy(alpha = 0.85f * clampedIntensity),
                            0.55f to secondaryHue.copy(alpha = 0.55f),
                            1.0f to Color(0xFF08080A),
                            center = Offset(280f, 340f),
                            radius = 1250f
                        )
                    )
            )
        }

        // Clean contrast scrim
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        0.00f to Color(0xFF060609).copy(alpha = 0.34f),
                        0.36f to Color(0xFF060609).copy(alpha = 0.14f),
                        0.72f to Color(0xFF060609).copy(alpha = 0.44f),
                        1.00f to Color(0xFF060609).copy(alpha = 0.74f)
                    )
                )
        )
    }
}
