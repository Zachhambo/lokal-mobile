package com.lokal.music.nativeapp.core

import android.content.ContentUris
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.BitmapDrawable
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.LruCache
import android.util.Size as AndroidSize
import coil.ImageLoader
import coil.decode.DataSource
import coil.fetch.DrawableResult
import coil.fetch.FetchResult
import coil.fetch.Fetcher
import coil.request.Options
import coil.size.pxOrElse
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest

/**
 * Resilient local audio artwork fetcher for Android 10–17 / OEM ROMs (Xiaomi HyperOS, etc.)
 * where legacy `content://media/external/audio/albumart/<id>` URIs fail `openInputStream()`
 * after MediaStore purges album thumbnails or hashes `ALBUM_ID` to a negative 64-bit value.
 *
 * Extraction tiers:
 *   1. Persistent app-owned disk thumbnail cache (`cacheDir/local_art_thumbs`).
 *   2. API 29+ `ContentResolver.loadThumbnail(uri, ...)`.
 *   3. `ContentResolver.openInputStream(uri)` downsampled decode.
 *   4. Resolve first track `_ID` for `ALBUM_ID` (supports negative 64-bit IDs) -> API 29+ `loadThumbnail(trackUri, ...)`.
 *   5. `MediaMetadataRetriever.embeddedPicture` on the audio track URI -> downsampled decode.
 */
class LocalAudioArtFetcher(
    private val context: Context,
    private val uri: Uri,
    private val options: Options
) : Fetcher {

    override suspend fun fetch(): FetchResult? = withContext(Dispatchers.IO) {
        val rawPx = maxOf(
            options.size.width.pxOrElse { 512 },
            options.size.height.pxOrElse { 512 }
        )
        val bucket = when {
            rawPx <= 256 -> 256
            rawPx <= 512 -> 512
            else -> 1440
        }
        val uriStr = uri.toString()
        val cleanUri = if (uri.query != null) uri.buildUpon().clearQuery().build() else uri
        val legacyDir = File(context.cacheDir, "local_art_thumbs")
        if (legacyDir.exists()) runCatching { legacyDir.deleteRecursively() }
        val thumbDir = File(context.cacheDir, "local_art_thumbs_v2").apply { mkdirs() }
        val hash = sha256Hex(uriStr)
        val thumbFile = File(thumbDir, "${hash}_$bucket.jpg")

        // Tier 0: app-owned persistent thumbnail cache (immune to MediaStore thumb wipes).
        if (thumbFile.exists() && thumbFile.length() > 0L) {
            val cached = runCatching { BitmapFactory.decodeFile(thumbFile.absolutePath) }.getOrNull()
            if (cached != null) {
                return@withContext DrawableResult(
                    drawable = BitmapDrawable(context.resources, cached),
                    isSampled = true,
                    dataSource = DataSource.DISK
                )
            } else {
                thumbFile.delete()
            }
        }

        if (negativeCache.get(uriStr) == true) {
            return@withContext null
        }

        val bitmap = extractionSemaphore.withPermit {
            // Re-check disk cache after acquiring permit in case a sibling request just populated it.
            if (thumbFile.exists() && thumbFile.length() > 0L) {
                runCatching { BitmapFactory.decodeFile(thumbFile.absolutePath) }.getOrNull()?.let {
                    return@withPermit it
                }
            }

            // Resolve underlying track URI (per-track /audio/media/<id> or legacy /audio/albumart/<id>).
            val path = cleanUri.path.orEmpty()
            val trackUri: Uri? = when {
                path.contains("/audio/media/") -> cleanUri
                path.contains("/audio/albumart/") -> {
                    val albumId = cleanUri.lastPathSegment?.toLongOrNull()
                    if (albumId != null) findFirstTrackUriForAlbum(albumId) else null
                }
                else -> null
            }

            // Tier 1 (Highest Quality): full-resolution embedded FLAC/ID3/MP4 cover art FIRST.
            // MediaStore albumart/<id> thumbnails are often blurry ~256–320px JPEGs and collide across albums.
            if (trackUri != null) {
                val fromEmbedded = decodeEmbeddedPicture(trackUri, bucket)
                if (fromEmbedded != null) return@withPermit fromEmbedded

                // Tier 1.5 (Issue #691): non-embedded album cover art in the track's folder (.jpg/.jpeg/.png/.webp).
                val fromFolder = decodeFolderCover(trackUri, bucket)
                if (fromFolder != null) return@withPermit fromFolder
            }

            // Tier 2: API 29+ ContentResolver.loadThumbnail(trackUri or cleanUri)
            if (trackUri != null) {
                val fromTrackThumb = loadThumbnailSafe(trackUri, bucket)
                if (fromTrackThumb != null) return@withPermit fromTrackThumb
            }
            val fromUriThumb = loadThumbnailSafe(cleanUri, bucket)
            if (fromUriThumb != null) return@withPermit fromUriThumb

            // Tier 3: openInputStream(cleanUri) downsampled decode
            val fromStream = decodeFromStream(cleanUri, bucket)
            if (fromStream != null) return@withPermit fromStream

            null
        }

        if (bitmap == null) {
            negativeCache.put(uriStr, true)
            return@withContext null
        }

        persistThumbnailAtomic(thumbFile, bitmap)
        DrawableResult(
            drawable = BitmapDrawable(context.resources, bitmap),
            isSampled = true,
            dataSource = DataSource.DISK
        )
    }

    private fun loadThumbnailSafe(target: Uri, bucket: Int): Bitmap? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        return runCatching {
            context.contentResolver.loadThumbnail(target, AndroidSize(bucket, bucket), null)
        }.getOrNull()
    }

    private fun decodeFromStream(target: Uri, maxDim: Int): Bitmap? {
        return runCatching {
            val bytes = context.contentResolver.openInputStream(target)?.use { it.readBytes() }
                ?: return null
            if (bytes.isEmpty()) return null
            decodeSampledBytes(bytes, maxDim)
        }.getOrNull()
    }

    private fun findFirstTrackUriForAlbum(albumId: Long): Uri? {
        val collection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
        } else {
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        }
        return runCatching {
            context.contentResolver.query(
                collection,
                arrayOf(MediaStore.Audio.Media._ID),
                "${MediaStore.Audio.Media.ALBUM_ID} = ?",
                arrayOf(albumId.toString()),
                "${MediaStore.Audio.Media._ID} ASC"
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val id = cursor.getLong(0)
                    ContentUris.withAppendedId(collection, id)
                } else {
                    null
                }
            }
        }.getOrNull()
    }

    private fun decodeEmbeddedPicture(trackUri: Uri, maxDim: Int): Bitmap? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, trackUri)
            val pic = retriever.embeddedPicture ?: return null
            if (pic.isEmpty()) return null
            decodeSampledBytes(pic, maxDim)
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    @Suppress("DEPRECATION")
    private fun decodeFolderCover(trackUri: Uri, maxDim: Int): Bitmap? {
        return runCatching {
            val dataPath = context.contentResolver.query(
                trackUri,
                arrayOf(MediaStore.Audio.Media.DATA),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            } ?: return@runCatching null

            val parent = File(dataPath).parentFile ?: return@runCatching null
            if (!parent.isDirectory || !parent.canRead()) return@runCatching null
            val imageExts = setOf("jpg", "jpeg", "png", "webp")
            val files = parent.listFiles { f ->
                f.isFile && f.length() in 1024L..(16L * 1024L * 1024L) &&
                    f.extension.lowercase() in imageExts
            }?.takeIf { it.isNotEmpty() } ?: return@runCatching null

            val priorityNames = listOf("cover", "folder", "front", "album", "artwork")
            val preferred = priorityNames.firstNotNullOfOrNull { stem ->
                files.firstOrNull { it.nameWithoutExtension.equals(stem, ignoreCase = true) }
            } ?: files.sortedBy { it.name.lowercase() }.firstOrNull() ?: return@runCatching null

            decodeSampledBytes(preferred.readBytes(), maxDim)
        }.getOrNull()
    }

    private fun decodeSampledBytes(bytes: ByteArray, maxDim: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (maxOf(bounds.outWidth / sample, bounds.outHeight / sample) > maxDim * 2) {
            sample *= 2
        }
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) ?: return null
        val longest = maxOf(decoded.width, decoded.height)
        if (longest <= maxDim) return decoded
        val scale = maxDim.toFloat() / longest.toFloat()
        val dstW = (decoded.width * scale).toInt().coerceAtLeast(1)
        val dstH = (decoded.height * scale).toInt().coerceAtLeast(1)
        val scaled = Bitmap.createScaledBitmap(decoded, dstW, dstH, true)
        if (scaled !== decoded) decoded.recycle()
        return scaled
    }

    private fun persistThumbnailAtomic(target: File, bitmap: Bitmap) {
        runCatching {
            val tmp = File(target.parentFile, "${target.name}.tmp")
            FileOutputStream(tmp).use { out ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, 94, out)
            }
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
        }
    }

    class Factory(private val context: Context) : Fetcher.Factory<Uri> {
        override fun create(data: Uri, options: Options, imageLoader: ImageLoader): Fetcher? {
            if (data.scheme != "content" || data.authority != "media") return null
            val path = data.path.orEmpty()
            if (!path.contains("/audio/albumart/") && !path.contains("/audio/media/")) return null
            return LocalAudioArtFetcher(context.applicationContext, data, options)
        }
    }

    companion object {
        private val extractionSemaphore = Semaphore(4)
        private val negativeCache = LruCache<String, Boolean>(512)

        fun clearNegativeCache() {
            negativeCache.evictAll()
        }

        private fun sha256Hex(input: String): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
            val sb = StringBuilder(digest.size * 2)
            for (b in digest) {
                val v = b.toInt() and 0xFF
                sb.append("0123456789abcdef"[v ushr 4])
                sb.append("0123456789abcdef"[v and 0x0F])
            }
            return sb.toString()
        }
    }
}
