package com.lokal.music.nativeapp.ui.components

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color as AColor
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.TextDecrease
import androidx.compose.material.icons.filled.TextIncrease
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.core.graphics.drawable.toBitmap
import coil.ImageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.lokal.music.nativeapp.model.LyricsLine
import com.lokal.music.nativeapp.model.Track
import com.lokal.music.nativeapp.model.formatTrackSpec
import com.lokal.music.nativeapp.ui.theme.DMMonoFontFamily
import com.lokal.music.nativeapp.ui.theme.LocalLokalPalette
import com.lokal.music.nativeapp.ui.theme.LokalRadius
import com.lokal.music.nativeapp.ui.theme.LokalType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import kotlin.math.max

enum class ShareCardTemplate(val label: String) {
    ALBUM_ART("Album Art"),
    LYRIC("Lyric"),
    SOLID_COLOR("Solid Color"),
    MINIMAL("Minimal")
}

private const val CARD_W = 1080
private const val CARD_H = 1350
private const val MAX_LYRIC_LINES = 4

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ShareCardBottomSheet(
    track: Track,
    lines: List<LyricsLine>,
    initialActiveIndex: Int = 0,
    onDismiss: () -> Unit
) {
    val palette = LocalLokalPalette.current
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = palette.surfaceCard,
        dragHandle = { BottomSheetDefaults.DragHandle(color = palette.textMuted.copy(alpha = 0.45f)) }
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 680.dp)
                .padding(horizontal = 20.dp)
                .padding(bottom = 20.dp)
        ) {
            ShareCardStudioContent(track = track, lines = lines, initialActiveIndex = initialActiveIndex, onLightText = false)
        }
    }
}

@Composable
fun ShareCardStudioContent(
    track: Track,
    lines: List<LyricsLine>,
    initialActiveIndex: Int = 0,
    onLightText: Boolean = true
) {
    val context = LocalContext.current
    val palette = LocalLokalPalette.current
    val scope = rememberCoroutineScope()

    val selectableLines = remember(lines) {
        lines.filter { !it.isGap && it.text.isNotBlank() }
    }
    var template by remember(track.id) {
        mutableStateOf(if (selectableLines.isNotEmpty()) ShareCardTemplate.LYRIC else ShareCardTemplate.ALBUM_ART)
    }
    var selectedIndices by remember(track.id, selectableLines.size) {
        mutableStateOf(
            if (selectableLines.isEmpty()) emptyList()
            else listOf(initialActiveIndex.coerceIn(0, selectableLines.lastIndex))
        )
    }
    var autoFit by remember(track.id) { mutableStateOf(true) }
    var lyricFontSize by remember(track.id) { mutableIntStateOf(28) }
    var artworkBitmap by remember(track.artworkUri) { mutableStateOf<Bitmap?>(null) }
    var previewBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var busy by remember { mutableStateOf(false) }

    val primaryTextColor = if (onLightText) Color.White else palette.textPrimary
    val secondaryTextColor = if (onLightText) Color.White.copy(alpha = 0.65f) else palette.textSecondary
    val chipInactiveBg = if (onLightText) Color.White.copy(alpha = 0.12f) else palette.surfaceElevated

    LaunchedEffect(track.artworkUri) {
        artworkBitmap = withContext(Dispatchers.IO) { loadArtworkBitmap(context, track.artworkUri) }
    }

    val selectedQuote = remember(selectedIndices, selectableLines, track.title, track.album) {
        if (selectableLines.isEmpty()) {
            listOfNotNull(track.title.takeIf { it.isNotBlank() }, track.album.takeIf { it.isNotBlank() }).joinToString("\n")
        } else {
            selectedIndices.sorted().mapNotNull { selectableLines.getOrNull(it)?.text }.joinToString("\n")
        }
    }

    LaunchedEffect(template, artworkBitmap, selectedQuote, autoFit, lyricFontSize, track.id) {
        previewBitmap = withContext(Dispatchers.Default) {
            renderShareCardBitmap(
                track = track,
                artwork = artworkBitmap,
                template = template,
                quoteText = selectedQuote,
                lyricSp = if (autoFit) null else lyricFontSize
            )
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 4:5 Live Card Preview
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(4f / 5f)
                .clip(RoundedCornerShape(LokalRadius.Xl))
                .background(Color(0xFF0E0E12))
                .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(LokalRadius.Xl)),
            contentAlignment = Alignment.Center
        ) {
            previewBitmap?.let { bmp ->
                Image(
                    bitmap = bmp.asImageBitmap(),
                    contentDescription = "Share card preview",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } ?: CircularProgressIndicator(color = palette.accent, strokeWidth = 2.dp)
        }

        // 4 Template Preset Selector
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            ShareCardTemplate.entries.forEach { preset ->
                val active = template == preset
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(if (active) palette.accent else chipInactiveBg)
                        .border(
                            1.dp,
                            if (active) palette.accent else Color.White.copy(alpha = 0.10f),
                            RoundedCornerShape(50)
                        )
                        .clickable { template = preset }
                        .padding(horizontal = 14.dp, vertical = 8.dp)
                ) {
                    Text(
                        preset.label,
                        fontSize = LokalType.Small,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                        color = if (active) palette.onAccent else primaryTextColor,
                        maxLines = 1
                    )
                }
            }
        }

        // Multi-line Lyric Picker & Font Size Controls (Lyric template only)
        if (template == ShareCardTemplate.LYRIC && selectableLines.isNotEmpty()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Select lyrics", fontSize = LokalType.Body, fontWeight = FontWeight.SemiBold, color = primaryTextColor)
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(palette.accent.copy(alpha = 0.18f))
                            .padding(horizontal = 8.dp, vertical = 2.dp)
                    ) {
                        Text(
                            "${selectedIndices.size}/$MAX_LYRIC_LINES",
                            fontFamily = DMMonoFontFamily,
                            fontSize = LokalType.Caption,
                            color = palette.accent
                        )
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(if (autoFit) palette.accent else chipInactiveBg)
                            .clickable { autoFit = !autoFit }
                            .padding(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        Text(
                            "Auto",
                            fontSize = LokalType.Caption,
                            fontWeight = FontWeight.SemiBold,
                            color = if (autoFit) palette.onAccent else primaryTextColor
                        )
                    }
                    IconButton(
                        onClick = { autoFit = false; lyricFontSize = (lyricFontSize - 2).coerceIn(16, 40) },
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(Icons.Default.TextDecrease, "Smaller", tint = primaryTextColor, modifier = Modifier.size(18.dp))
                    }
                    IconButton(
                        onClick = { autoFit = false; lyricFontSize = (lyricFontSize + 2).coerceIn(16, 40) },
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(Icons.Default.TextIncrease, "Larger", tint = primaryTextColor, modifier = Modifier.size(18.dp))
                    }
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 176.dp)
                    .clip(RoundedCornerShape(LokalRadius.Md))
                    .background(chipInactiveBg.copy(alpha = 0.55f))
                    .verticalScroll(rememberScrollState())
                    .padding(vertical = 4.dp)
            ) {
                selectableLines.forEachIndexed { idx, line ->
                    val isSelected = idx in selectedIndices
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                selectedIndices = if (isSelected) {
                                    if (selectedIndices.size > 1) selectedIndices - idx else selectedIndices
                                } else {
                                    val next = if (selectedIndices.size >= MAX_LYRIC_LINES) {
                                        selectedIndices.sorted().drop(1) + idx
                                    } else {
                                        selectedIndices + idx
                                    }
                                    next.sorted()
                                }
                            }
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = if (isSelected) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
                            contentDescription = null,
                            tint = if (isSelected) palette.accent else secondaryTextColor,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            line.text,
                            fontSize = LokalType.Body,
                            color = if (isSelected) primaryTextColor else secondaryTextColor,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }

        // Share & Save PNG Action Buttons
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            OutlinedButton(
                onClick = {
                    val bmp = previewBitmap ?: return@OutlinedButton
                    if (busy) return@OutlinedButton
                    busy = true
                    scope.launch {
                        val saved = withContext(Dispatchers.IO) { saveBitmapToGallery(context, bmp) }
                        busy = false
                        Toast.makeText(
                            context,
                            if (saved) "Saved card to Pictures/Lokal" else "Could not save image",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                },
                shape = RoundedCornerShape(50),
                border = androidx.compose.foundation.BorderStroke(1.dp, if (onLightText) Color.White.copy(alpha = 0.25f) else palette.border2),
                modifier = Modifier.weight(1f)
            ) {
                Icon(Icons.Default.Download, null, tint = primaryTextColor, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Save", color = primaryTextColor, fontWeight = FontWeight.SemiBold)
            }
            Button(
                onClick = {
                    val bmp = previewBitmap ?: return@Button
                    if (busy) return@Button
                    busy = true
                    scope.launch {
                        val shared = withContext(Dispatchers.IO) { shareBitmapPng(context, bmp, track) }
                        busy = false
                        if (!shared) {
                            Toast.makeText(context, "Could not share card", Toast.LENGTH_SHORT).show()
                        }
                    }
                },
                colors = ButtonDefaults.buttonColors(containerColor = palette.accent, contentColor = palette.onAccent),
                shape = RoundedCornerShape(50),
                modifier = Modifier.weight(1.3f)
            ) {
                Icon(Icons.Default.Share, null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Share Card", fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

private suspend fun loadArtworkBitmap(context: Context, artworkUri: String?): Bitmap? {
    if (artworkUri.isNullOrBlank()) return null
    return runCatching {
        val data: Any = if (artworkUri.startsWith("/")) File(artworkUri) else artworkUri
        val req = ImageRequest.Builder(context)
            .data(data)
            .size(1080, 1080)
            .allowHardware(false)
            .build()
        val result = coil.Coil.imageLoader(context).execute(req)
        (result as? SuccessResult)?.drawable?.toBitmap(config = Bitmap.Config.ARGB_8888)
    }.getOrNull()
}

private fun dominantColorOf(bitmap: Bitmap?): Int {
    if (bitmap == null) return AColor.rgb(34, 38, 62)
    return runCatching {
        val scaled = Bitmap.createScaledBitmap(bitmap, 24, 24, true)
        var r = 0L; var g = 0L; var b = 0L; var count = 0L
        for (y in 0 until scaled.height) {
            for (x in 0 until scaled.width) {
                val px = scaled.getPixel(x, y)
                r += AColor.red(px)
                g += AColor.green(px)
                b += AColor.blue(px)
                count++
            }
        }
        if (scaled !== bitmap) scaled.recycle()
        if (count == 0L) AColor.rgb(34, 38, 62)
        else AColor.rgb((r / count).toInt(), (g / count).toInt(), (b / count).toInt())
    }.getOrDefault(AColor.rgb(34, 38, 62))
}

private fun brightenColor(color: Int, factor: Float): Int {
    val hsv = FloatArray(3)
    AColor.colorToHSV(color, hsv)
    hsv[1] = (hsv[1] * 1.15f).coerceIn(0f, 0.9f)
    hsv[2] = (hsv[2] * factor).coerceIn(0.18f, 0.98f)
    return AColor.HSVToColor(hsv)
}

private fun darkenColor(color: Int, factor: Float): Int {
    val hsv = FloatArray(3)
    AColor.colorToHSV(color, hsv)
    hsv[2] = (hsv[2] * factor).coerceIn(0.05f, 0.65f)
    return AColor.HSVToColor(hsv)
}

private fun withAlpha(color: Int, alpha: Float): Int =
    AColor.argb((alpha.coerceIn(0f, 1f) * 255).toInt(), AColor.red(color), AColor.green(color), AColor.blue(color))

private fun renderShareCardBitmap(
    track: Track,
    artwork: Bitmap?,
    template: ShareCardTemplate,
    quoteText: String,
    lyricSp: Int?
): Bitmap {
    val bmp = Bitmap.createBitmap(CARD_W, CARD_H, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bmp)
    val dom = dominantColorOf(artwork)
    val accent = brightenColor(dom, 1.45f)
    val deep = darkenColor(dom, 0.30f)
    val specBadge = formatTrackSpec(track).ifBlank { track.codec.uppercase() }

    val boldType = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    val medType = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
    val monoType = Typeface.MONOSPACE

    fun drawCenterCropped(src: Bitmap, dst: RectF, radius: Float = 0f, paint: Paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)) {
        val shader = BitmapShader(src, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        val scale = max(dst.width() / src.width, dst.height() / src.height)
        val dx = dst.left + (dst.width() - src.width * scale) / 2f
        val dy = dst.top + (dst.height() - src.height * scale) / 2f
        val matrix = Matrix().apply {
            setScale(scale, scale)
            postTranslate(dx, dy)
        }
        shader.setLocalMatrix(matrix)
        paint.shader = shader
        canvas.drawRoundRect(dst, radius, radius, paint)
    }

    fun drawBrandBadge(x: Float, y: Float, textColor: Int, pillBg: Int) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = pillBg }
        val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = textColor
            textSize = 26f
            typeface = monoType
            isFakeBoldText = true
            letterSpacing = 0.14f
        }
        val label = "LOKAL"
        val tw = tp.measureText(label)
        val rect = RectF(x, y, x + tw + 48f, y + 54f)
        canvas.drawRoundRect(rect, 27f, 27f, p)
        canvas.drawText(label, x + 24f, y + 36f, tp)
    }

    fun drawFormatBadge(rightX: Float, y: Float, textColor: Int, pillBg: Int) {
        if (specBadge.isBlank()) return
        val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = textColor
            textSize = 23f
            typeface = monoType
            letterSpacing = 0.06f
        }
        val tw = tp.measureText(specBadge)
        val rect = RectF(rightX - tw - 40f, y, rightX, y + 54f)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = pillBg }
        canvas.drawRoundRect(rect, 27f, 27f, p)
        canvas.drawText(specBadge, rect.left + 20f, y + 36f, tp)
    }

    when (template) {
        ShareCardTemplate.ALBUM_ART -> {
            if (artwork != null) {
                drawCenterCropped(artwork, RectF(0f, 0f, CARD_W.toFloat(), CARD_H.toFloat()))
            } else {
                canvas.drawRect(0f, 0f, CARD_W.toFloat(), CARD_H.toFloat(), Paint().apply {
                    shader = LinearGradient(0f, 0f, CARD_W.toFloat(), CARD_H.toFloat(), dom, deep, Shader.TileMode.CLAMP)
                })
            }
            val scrim = Paint().apply {
                shader = LinearGradient(
                    0f, 0f, 0f, CARD_H.toFloat(),
                    intArrayOf(AColor.argb(120, 0, 0, 0), AColor.argb(20, 0, 0, 0), AColor.argb(120, 0, 0, 0), AColor.argb(235, 6, 6, 8)),
                    floatArrayOf(0f, 0.25f, 0.62f, 1f),
                    Shader.TileMode.CLAMP
                )
            }
            canvas.drawRect(0f, 0f, CARD_W.toFloat(), CARD_H.toFloat(), scrim)
            drawBrandBadge(64f, 64f, AColor.WHITE, AColor.argb(120, 0, 0, 0))
            drawFormatBadge(CARD_W - 64f, 64f, AColor.WHITE, AColor.argb(120, 0, 0, 0))

            canvas.drawRoundRect(RectF(68f, 1020f, 152f, 1029f), 5f, 5f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accent })
            val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = AColor.WHITE; textSize = 78f; typeface = boldType }
            val titleLayout = StaticLayout.Builder.obtain(track.title, 0, track.title.length, titlePaint, CARD_W - 136)
                .setMaxLines(2).setEllipsize(android.text.TextUtils.TruncateAt.END).build()
            canvas.save(); canvas.translate(68f, 1054f); titleLayout.draw(canvas); canvas.restore()

            val artistY = 1054f + titleLayout.height + 18f
            val artistTp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = AColor.argb(220, 255, 255, 255); textSize = 44f; typeface = medType }
            val artistLayout = StaticLayout.Builder.obtain(track.artist, 0, track.artist.length, artistTp, CARD_W - 136)
                .setMaxLines(1).setEllipsize(android.text.TextUtils.TruncateAt.END).build()
            canvas.save(); canvas.translate(68f, artistY); artistLayout.draw(canvas); canvas.restore()

            if (track.album.isNotBlank()) {
                val albText = track.album.uppercase()
                val albTp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = AColor.argb(165, 255, 255, 255); textSize = 30f; typeface = monoType; letterSpacing = 0.08f
                }
                val albLayout = StaticLayout.Builder.obtain(albText, 0, albText.length, albTp, CARD_W - 136)
                    .setMaxLines(1).setEllipsize(android.text.TextUtils.TruncateAt.END).build()
                canvas.save(); canvas.translate(68f, artistY + artistLayout.height + 12f); albLayout.draw(canvas); canvas.restore()
            }
        }

        ShareCardTemplate.LYRIC -> {
            // Soft blurred-like backdrop (downscale -> upscale for zero RenderScript dependency)
            if (artwork != null) {
                val tiny = Bitmap.createScaledBitmap(artwork, 36, 45, true)
                drawCenterCropped(tiny, RectF(-40f, -40f, CARD_W + 40f, CARD_H + 40f))
                tiny.recycle()
            } else {
                canvas.drawColor(deep)
            }
            canvas.drawRect(0f, 0f, CARD_W.toFloat(), CARD_H.toFloat(), Paint().apply {
                shader = LinearGradient(0f, 0f, 0f, CARD_H.toFloat(), withAlpha(deep, 0.55f), withAlpha(deep, 0.90f), Shader.TileMode.CLAMP)
            })
            canvas.drawRect(0f, 0f, CARD_W.toFloat(), CARD_H.toFloat(), Paint().apply {
                shader = RadialGradient(160f, 180f, 820f, withAlpha(accent, 0.36f), AColor.TRANSPARENT, Shader.TileMode.CLAMP)
            })

            // Header mini artwork + song meta
            val artRect = RectF(68f, 76f, 206f, 214f)
            if (artwork != null) {
                drawCenterCropped(artwork, artRect, radius = 24f)
            } else {
                canvas.drawRoundRect(artRect, 24f, 24f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accent })
            }
            canvas.drawRoundRect(artRect, 24f, 24f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE; strokeWidth = 3f; color = AColor.argb(60, 255, 255, 255)
            })
            val htPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = AColor.WHITE; textSize = 44f; typeface = boldType }
            val htLayout = StaticLayout.Builder.obtain(track.title, 0, track.title.length, htPaint, CARD_W - 302)
                .setMaxLines(1).setEllipsize(android.text.TextUtils.TruncateAt.END).build()
            canvas.save(); canvas.translate(234f, 96f); htLayout.draw(canvas); canvas.restore()
            val haPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = AColor.argb(200, 255, 255, 255); textSize = 34f; typeface = medType }
            val haLayout = StaticLayout.Builder.obtain(track.artist, 0, track.artist.length, haPaint, CARD_W - 302)
                .setMaxLines(1).setEllipsize(android.text.TextUtils.TruncateAt.END).build()
            canvas.save(); canvas.translate(234f, 96f + htLayout.height + 8f); haLayout.draw(canvas); canvas.restore()

            // Center lyric block with accent vertical bar (auto-fit font size so multi-line quotes never clip)
            val textW = CARD_W - 186
            val maxLyricH = 740
            var computedPx = when {
                lyricSp != null -> lyricSp * 3.0f
                quoteText.length <= 42 -> 84f
                quoteText.length <= 95 -> 72f
                quoteText.length <= 160 -> 60f
                else -> 50f
            }.coerceIn(38f, 112f)
            var lyricLayout: StaticLayout
            while (true) {
                val lp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = AColor.WHITE
                    textSize = computedPx
                    typeface = boldType
                }
                lyricLayout = StaticLayout.Builder.obtain(quoteText, 0, quoteText.length, lp, textW)
                    .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                    .setLineSpacing(10f, 1.08f)
                    .setMaxLines(10)
                    .setEllipsize(android.text.TextUtils.TruncateAt.END)
                    .build()
                if (lyricLayout.height <= maxLyricH || computedPx <= 32f) break
                computedPx -= 4f
            }
            val topY = (CARD_H * 0.50f - lyricLayout.height / 2f).coerceIn(260f, CARD_H - 220f - lyricLayout.height)
            val barRect = RectF(68f, topY + 6f, 79f, topY + lyricLayout.height - 6f)
            canvas.drawRoundRect(barRect, 6f, 6f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(0f, barRect.top, 0f, barRect.bottom, accent, withAlpha(accent, 0.35f), Shader.TileMode.CLAMP)
            })
            canvas.save(); canvas.translate(108f, topY); lyricLayout.draw(canvas); canvas.restore()

            // Footer divider + brand + album
            canvas.drawLine(68f, 1188f, CARD_W - 68f, 1188f, Paint().apply { strokeWidth = 2f; color = AColor.argb(45, 255, 255, 255) })
            drawBrandBadge(68f, 1218f, AColor.WHITE, AColor.argb(45, 255, 255, 255))
            if (track.album.isNotBlank()) {
                val albStr = track.album.uppercase()
                val ap = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = AColor.argb(180, 255, 255, 255); textSize = 26f; typeface = monoType
                }
                val albL = StaticLayout.Builder.obtain(albStr, 0, albStr.length, ap, CARD_W - 340)
                    .setAlignment(Layout.Alignment.ALIGN_OPPOSITE).setMaxLines(1).setEllipsize(android.text.TextUtils.TruncateAt.END).build()
                canvas.save(); canvas.translate(272f, 1228f); albL.draw(canvas); canvas.restore()
            }
        }

        ShareCardTemplate.SOLID_COLOR -> {
            canvas.drawRect(0f, 0f, CARD_W.toFloat(), CARD_H.toFloat(), Paint().apply {
                shader = LinearGradient(0f, 0f, 0f, CARD_H.toFloat(), dom, deep, Shader.TileMode.CLAMP)
            })
            canvas.drawRect(0f, 0f, CARD_W.toFloat(), CARD_H.toFloat(), Paint().apply {
                shader = RadialGradient(CARD_W / 2f, CARD_H * 0.38f, 700f, withAlpha(accent, 0.38f), AColor.TRANSPARENT, Shader.TileMode.CLAMP)
            })
            drawBrandBadge(64f, 64f, AColor.WHITE, AColor.argb(55, 255, 255, 255))
            drawFormatBadge(CARD_W - 64f, 64f, AColor.WHITE, AColor.argb(55, 255, 255, 255))

            val size = 660f
            val left = (CARD_W - size) / 2f
            val top = 230f
            val artRect = RectF(left, top, left + size, top + size)
            if (artwork != null) {
                drawCenterCropped(artwork, artRect, radius = 38f)
            } else {
                canvas.drawRoundRect(artRect, 38f, 38f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accent })
            }
            canvas.drawRoundRect(artRect, 38f, 38f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE; strokeWidth = 3f; color = AColor.argb(75, 255, 255, 255)
            })

            val tp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = AColor.WHITE; textSize = 68f; typeface = boldType }
            val tl = StaticLayout.Builder.obtain(track.title, 0, track.title.length, tp, CARD_W - 140)
                .setAlignment(Layout.Alignment.ALIGN_CENTER).setMaxLines(2).setEllipsize(android.text.TextUtils.TruncateAt.END).build()
            canvas.save(); canvas.translate(70f, 960f); tl.draw(canvas); canvas.restore()

            val sub = listOfNotNull(track.artist.takeIf { it.isNotBlank() }, track.album.takeIf { it.isNotBlank() }).joinToString(" · ")
            val subTp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = AColor.argb(210, 255, 255, 255); textSize = 36f; typeface = medType
            }
            val subL = StaticLayout.Builder.obtain(sub, 0, sub.length, subTp, CARD_W - 140)
                .setAlignment(Layout.Alignment.ALIGN_CENTER).setMaxLines(2).setEllipsize(android.text.TextUtils.TruncateAt.END).build()
            canvas.save(); canvas.translate(70f, 960f + tl.height + 24f); subL.draw(canvas); canvas.restore()
        }

        ShareCardTemplate.MINIMAL -> {
            canvas.drawColor(AColor.rgb(246, 245, 241))
            val frame = RectF(42f, 42f, CARD_W - 42f, CARD_H - 42f)
            canvas.drawRoundRect(frame, 36f, 36f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE; strokeWidth = 3f; color = AColor.argb(38, 16, 17, 22)
            })
            drawBrandBadge(84f, 84f, AColor.rgb(16, 17, 22), AColor.argb(18, 16, 17, 22))
            drawFormatBadge(CARD_W - 84f, 84f, AColor.rgb(16, 17, 22), AColor.argb(18, 16, 17, 22))

            val size = 624f
            val left = (CARD_W - size) / 2f
            val artRect = RectF(left, 236f, left + size, 236f + size)
            if (artwork != null) {
                drawCenterCropped(artwork, artRect, radius = 24f)
            } else {
                canvas.drawRoundRect(artRect, 24f, 24f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = dom })
            }
            canvas.drawRoundRect(RectF(CARD_W / 2f - 44f, 924f, CARD_W / 2f + 44f, 932f), 4f, 4f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accent })

            val tp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = AColor.rgb(16, 17, 22); textSize = 62f; typeface = boldType }
            val tl = StaticLayout.Builder.obtain(track.title, 0, track.title.length, tp, CARD_W - 180)
                .setAlignment(Layout.Alignment.ALIGN_CENTER).setMaxLines(2).setEllipsize(android.text.TextUtils.TruncateAt.END).build()
            canvas.save(); canvas.translate(90f, 966f); tl.draw(canvas); canvas.restore()

            val subTp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = AColor.rgb(90, 92, 102); textSize = 36f; typeface = medType
            }
            val subL = StaticLayout.Builder.obtain(track.artist, 0, track.artist.length, subTp, CARD_W - 180)
                .setAlignment(Layout.Alignment.ALIGN_CENTER).setMaxLines(1).setEllipsize(android.text.TextUtils.TruncateAt.END).build()
            canvas.save(); canvas.translate(90f, 966f + tl.height + 18f); subL.draw(canvas); canvas.restore()
            if (track.album.isNotBlank()) {
                val albStr = track.album.uppercase()
                val albTp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = AColor.rgb(132, 134, 144); textSize = 26f; typeface = monoType
                }
                val albL = StaticLayout.Builder.obtain(albStr, 0, albStr.length, albTp, CARD_W - 180)
                    .setAlignment(Layout.Alignment.ALIGN_CENTER).setMaxLines(1).setEllipsize(android.text.TextUtils.TruncateAt.END).build()
                canvas.save(); canvas.translate(90f, 966f + tl.height + 18f + subL.height + 10f); albL.draw(canvas); canvas.restore()
            }
        }
    }
    return bmp
}

private fun shareBitmapPng(context: Context, bitmap: Bitmap, track: Track): Boolean {
    return runCatching {
        val dir = File(context.cacheDir, "share_cards").apply { mkdirs() }
        val file = File(dir, "lokal-card.png")
        FileOutputStream(file).use { out ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.update_provider", file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "image/png"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_TEXT, "${track.title} — ${track.artist}\nLokal")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, "Share card"))
        true
    }.getOrDefault(false)
}

private fun saveBitmapToGallery(context: Context, bitmap: Bitmap): Boolean {
    return runCatching {
        val name = "lokal_card_${System.currentTimeMillis()}.png"
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, name)
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/Lokal")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
        }
        val resolver = context.contentResolver
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return false
        resolver.openOutputStream(uri)?.use { out ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            values.clear()
            values.put(MediaStore.Images.Media.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
        }
        true
    }.getOrDefault(false)
}
