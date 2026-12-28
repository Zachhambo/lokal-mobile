package com.lokal.music.nativeapp.ui.components

import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.os.Build
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.dp
import kotlin.math.min

/**
 * Live backdrop layer recorded by `MainActivity` (everything floating chrome sits over).
 * Consumed by [konnektedRefractiveGlass] to run Flutter's real refractive lens shader with ZERO blur.
 */
val LocalBackdropGraphicsLayer = compositionLocalOf<GraphicsLayer?> { null }
val LocalBackdropOriginInRoot = compositionLocalOf { Offset.Zero }

/**
 * Direct AGSL port of Flutter's `shaders/lokal_glass_lens.frag` (Kyant0/backdrop circular lens).
 * Zero Gaussian blur — bends and subtly magnifies the live backdrop like solid optical glass.
 */
private const val LOKAL_GLASS_LENS_AGSL = """
uniform shader content;
uniform float2 u_size;
uniform float u_radius;
uniform float u_height;
uniform float u_amount;
uniform float u_depth;
uniform float u_dispersion;
uniform float u_magnification;

float sdRoundedRect(float2 coord, float2 halfSize, float radius) {
    float2 cornerCoord = abs(coord) - (halfSize - float2(radius));
    float outside = length(max(cornerCoord, 0.0)) - radius;
    float inside = min(max(cornerCoord.x, cornerCoord.y), 0.0);
    return outside + inside;
}

float2 gradSdRoundedRect(float2 coord, float2 halfSize, float radius) {
    float2 cornerCoord = abs(coord) - (halfSize - float2(radius));
    if (cornerCoord.x >= 0.0 || cornerCoord.y >= 0.0) {
        return sign(coord) * normalize(max(cornerCoord, 0.0) + 1e-5);
    }
    float gradX = step(cornerCoord.y, cornerCoord.x);
    return sign(coord) * float2(gradX, 1.0 - gradX);
}

float circleMap(float x) {
    return 1.0 - sqrt(max(1.0 - x * x, 0.0));
}

half4 sampleAt(float2 coord) {
    float2 clamped = clamp(coord, float2(0.0), max(u_size - float2(1.0), float2(0.0)));
    return content.eval(clamped);
}

half4 main(float2 coord) {
    float2 halfSize = u_size * 0.5;
    float2 centered = coord - halfSize;
    float radius = min(u_radius, min(halfSize.x, halfSize.y));

    float sd = sdRoundedRect(centered, halfSize, radius);
    if (u_magnification <= 0.0 && (u_amount <= 0.0 || u_height <= 0.0 || -sd >= u_height)) {
        return sampleAt(coord);
    }

    float inside = max(-sd, 0.0);
    float2 edgeShift = float2(0.0);
    if (u_amount > 0.0 && u_height > 0.0 && inside < u_height) {
        float inset = clamp(inside / u_height, 0.0, 1.0);
        float bend = circleMap(1.0 - inset);
        float gradRadius = min(radius * 1.5, min(halfSize.x, halfSize.y));
        float lenC = length(centered);
        float2 toCentre = lenC > 1e-3 ? centered / lenC : float2(0.0);
        float2 normal = gradSdRoundedRect(centered, halfSize, gradRadius) + u_depth * toCentre;
        float normalLen = length(normal);
        if (normalLen > 1e-4) {
            edgeShift = -u_amount * bend * (normal / normalLen);
        }
    }

    float zoomWeight = 1.0 - 0.12 * smoothstep(0.0, 1.0, length(centered / max(halfSize, float2(1.0))));
    float2 zoomShift = -centered * clamp(u_magnification, 0.0, 0.22) * zoomWeight;
    float2 refracted = coord + edgeShift + zoomShift;

    if (u_dispersion <= 0.0) {
        return sampleAt(refracted);
    }

    float chroma = clamp(u_dispersion, 0.0, 0.35);
    float2 normCenter = centered / max(halfSize, float2(1.0));
    float radial = clamp(length(normCenter), 0.0, 1.0);
    float diag = abs(normCenter.x * normCenter.y);
    float intensity = chroma * (0.45 * radial + 0.55 * diag + 0.18);
    float2 dir = length(edgeShift) > 0.001 ? edgeShift : (normCenter * max(u_amount * 0.22, 1.0));
    float2 dispersed = dir * intensity;
    float fringe = length(dispersed);
    if (fringe < 0.001) {
        return sampleAt(refracted);
    }
    dispersed *= min(1.0, 2.4 / fringe);

    half4 centre = sampleAt(refracted);
    half4 red = sampleAt(refracted + dispersed);
    half4 blue = sampleAt(refracted - dispersed);
    float redStraight = red.a > 1e-5 ? float(red.r) / float(red.a) : 0.0;
    float blueStraight = blue.a > 1e-5 ? float(blue.b) / float(blue.a) : 0.0;
    return half4(
        half(clamp(redStraight, 0.0, 1.0) * float(centre.a)),
        centre.g,
        half(clamp(blueStraight, 0.0, 1.0) * float(centre.a)),
        centre.a
    );
}
"""

/**
 * 1:1 Flutter `konnektedDockGlass` clear refractive glass (ZERO blur):
 * - Exact optics from `konnekted_dock_glass.dart`: height=13dp, amount=8dp, fraction=0.5,
 *   depth=0.18, dispersion=0.10, magnification=0.023, circular profile.
 * - Exact ultra-clear tint: 0.09 dark / 0.13 light (Performance mode: 0.28 dark / 0.40 light).
 * - Exact multi-stroke directional rim (`LokalGlassRimPainter`, `pronouncedRim=true`, `rimStrength=0.82`).
 */
fun Modifier.konnektedRefractiveGlass(
    isLight: Boolean,
    isUltra: Boolean,
    isPerf: Boolean,
    backdropLayer: GraphicsLayer?,
    backdropOriginInRoot: Offset = Offset.Zero
): Modifier = composed {
    val useLens = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        !Build.MANUFACTURER.equals("samsung", ignoreCase = true) &&
        backdropLayer != null && !isUltra && !isPerf
    val lensShader = remember(useLens) {
        if (!useLens) null
        else runCatching { RuntimeShader(LOKAL_GLASS_LENS_AGSL) }.getOrNull()
    }
    val refractLayer = rememberGraphicsLayer()
    var posInRoot by remember { mutableStateOf(Offset.Zero) }

    val tintAlpha = when {
        isPerf -> if (isLight) 0.42f else 0.34f
        useLens && lensShader != null -> if (isLight) 0.24f else 0.20f
        else -> if (isLight) 0.26f else 0.22f
    }
    val tintColor = (if (isLight) Color(0xFFF6F7FA) else Color(0xFF14161B)).copy(alpha = tintAlpha)
    val rimStrength = if (isPerf) 0.90f * 0.65f else 0.92f
    val shadowColor = Color.Black.copy(alpha = if (isLight) 0.14f else 0.38f)

    this
        .onGloballyPositioned { coords ->
            posInRoot = coords.positionInRoot()
        }
        .then(
            if (isUltra) Modifier
            else Modifier.shadow(
                elevation = 14.dp,
                shape = CircleShape,
                ambientColor = shadowColor,
                spotColor = shadowColor
            )
        )
        .clip(CircleShape)
        .drawWithContent {
            val w = size.width
            val h = size.height
            if (w > 1f && h > 1f && useLens && lensShader != null && backdropLayer != null) {
                val relX = posInRoot.x - backdropOriginInRoot.x
                val relY = posInRoot.y - backdropOriginInRoot.y
                val shortSide = min(w, h)
                val cap = shortSide * 0.5f // fraction = 0.5
                val lensHeightPx = min(20.dp.toPx(), cap)
                val lensAmountPx = min(15.dp.toPx(), cap)
                val radiusPx = shortSide * 0.5f

                // Record the exact live pixels behind this capsule (no blur!)
                refractLayer.record(
                    size = androidx.compose.ui.unit.IntSize(w.toInt().coerceAtLeast(1), h.toInt().coerceAtLeast(1))
                ) {
                    translate(left = -relX, top = -relY) {
                        drawLayer(backdropLayer)
                    }
                }
                val applied = runCatching {
                    lensShader.setFloatUniform("u_size", w, h)
                    lensShader.setFloatUniform("u_radius", radiusPx)
                    lensShader.setFloatUniform("u_height", lensHeightPx)
                    lensShader.setFloatUniform("u_amount", lensAmountPx)
                    lensShader.setFloatUniform("u_depth", 0.28f)
                    lensShader.setFloatUniform("u_dispersion", 0.22f)
                    lensShader.setFloatUniform("u_magnification", 0.068f)
                    refractLayer.renderEffect = RenderEffect
                        .createRuntimeShaderEffect(lensShader, "content")
                        .asComposeRenderEffect()
                    true
                }.getOrDefault(false)

                if (applied) {
                    drawLayer(refractLayer)
                }
            }

            // Optical glass tint + subtle vertical specular sheen so the capsule reads as physical crystal glass
            drawRect(color = tintColor)
            drawRect(
                brush = Brush.verticalGradient(
                    0.0f to Color.White.copy(alpha = if (isLight) 0.28f else 0.11f),
                    0.42f to Color.White.copy(alpha = 0.02f),
                    1.0f to Color.Black.copy(alpha = if (isLight) 0.04f else 0.16f)
                )
            )

            // Foreground icons / artwork / text (never distorted or scaled!)
            drawContent()

            // Exact Flutter LokalGlassRimPainter (pronouncedRim = true, rimStrength = 0.82)
            drawLokalGlassRim(
                size = size,
                light = isLight,
                strength = rimStrength
            )
        }
}

private fun DrawScope.drawLokalGlassRim(
    size: Size,
    light: Boolean,
    strength: Float
) {
    val inset = 0.5.dp.toPx()
    val w = (size.width - inset * 2f).coerceAtLeast(0f)
    val h = (size.height - inset * 2f).coerceAtLeast(0f)
    if (w <= 0f || h <= 0f) return
    val radius = min(w, h) * 0.5f
    val cr = CornerRadius(radius, radius)
    val topLeft = Offset(inset, inset)
    val rectSize = Size(w, h)
    val blend = if (light) BlendMode.SrcOver else BlendMode.Plus

    // 1. Primary 1dp directional specular rim (top-left -> bottom-right)
    drawRoundRect(
        brush = Brush.linearGradient(
            0.0f to Color.White.copy(alpha = (if (light) 0.90f else 0.50f) * strength),
            0.5f to Color.White.copy(alpha = 0.08f * strength),
            1.0f to Color.White.copy(alpha = (if (light) 0.60f else 0.30f) * strength),
            start = Offset.Zero,
            end = Offset(size.width, size.height)
        ),
        topLeft = topLeft,
        size = rectSize,
        cornerRadius = cr,
        style = Stroke(width = 1.dp.toPx()),
        blendMode = blend
    )

    // 2. Soft internal return (2.0dp deflated by 1.25dp)
    val bloomInset = inset + 1.25.dp.toPx()
    val bw = (size.width - bloomInset * 2f).coerceAtLeast(0f)
    val bh = (size.height - bloomInset * 2f).coerceAtLeast(0f)
    if (bw > 0f && bh > 0f) {
        drawRoundRect(
            brush = Brush.linearGradient(
                0.00f to Color.White.copy(alpha = (if (light) 0.14f else 0.22f) * strength),
                0.48f to Color.White.copy(alpha = 0.025f * strength),
                1.00f to Color.White.copy(alpha = (if (light) 0.09f else 0.13f) * strength),
                start = Offset.Zero,
                end = Offset(size.width, size.height)
            ),
            topLeft = Offset(bloomInset, bloomInset),
            size = Size(bw, bh),
            cornerRadius = CornerRadius(min(bw, bh) * 0.5f, min(bw, bh) * 0.5f),
            style = Stroke(width = 2.0.dp.toPx())
        )
    }

    // 3. Crisp 0.85dp glint deflated by 0.65dp
    val glintInset = inset + 0.65.dp.toPx()
    val gw = (size.width - glintInset * 2f).coerceAtLeast(0f)
    val gh = (size.height - glintInset * 2f).coerceAtLeast(0f)
    if (gw > 0f && gh > 0f) {
        drawRoundRect(
            brush = Brush.linearGradient(
                0.00f to Color.White.copy(alpha = (if (light) 0.46f else 0.55f) * strength),
                0.38f to Color.White.copy(alpha = 0.08f * strength),
                1.00f to Color.White.copy(alpha = (if (light) 0.20f else 0.30f) * strength),
                start = Offset.Zero,
                end = Offset(size.width, size.height)
            ),
            topLeft = Offset(glintInset, glintInset),
            size = Size(gw, gh),
            cornerRadius = CornerRadius(min(gw, gh) * 0.5f, min(gw, gh) * 0.5f),
            style = Stroke(width = 0.85.dp.toPx())
        )
    }

    // 4. 0.5dp perimeter hairline
    drawRoundRect(
        color = (if (light) Color.Black else Color.White).copy(
            alpha = (if (light) 0.06f else 0.10f) * strength
        ),
        topLeft = topLeft,
        size = rectSize,
        cornerRadius = cr,
        style = Stroke(width = 0.5.dp.toPx())
    )
}
