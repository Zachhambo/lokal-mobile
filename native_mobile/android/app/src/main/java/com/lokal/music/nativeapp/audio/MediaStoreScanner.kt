package com.lokal.music.nativeapp.audio

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import com.lokal.music.nativeapp.core.LocalAudioArtFetcher
import com.lokal.music.nativeapp.model.Track

object MediaStoreScanner {
    private val ALBUM_ART_URI = Uri.parse("content://media/external/audio/albumart")

    /**
     * Unbounded MediaStore audio scanner (no 500-song cap).
     * Indexes 100% of device audio tracks with folder paths, release year, codec, and bitrate.
     */
    fun scanLocalAudio(
        context: Context,
        minDurationMs: Long = 30_000L,
        allowedFolders: Set<String> = emptySet()
    ): List<Track> {
        LocalAudioArtFetcher.clearNegativeCache()
        val normAllowed = allowedFolders
            .map { it.replace('\\', '/').trim('/').lowercase() }
            .filter { it.isNotEmpty() }
            .toSet()
        val results = mutableListOf<Track>()
        val collection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
        } else {
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        }

        val projection = mutableListOf(
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.TITLE,
            MediaStore.Audio.Media.ARTIST,
            MediaStore.Audio.Media.ALBUM,
            MediaStore.Audio.Media.ALBUM_ID,
            MediaStore.Audio.Media.DURATION,
            MediaStore.Audio.Media.MIME_TYPE,
            MediaStore.Audio.Media.DISPLAY_NAME,
            MediaStore.Audio.Media.YEAR,
            MediaStore.Audio.Media.DATE_MODIFIED
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            projection.add(MediaStore.Audio.Media.RELATIVE_PATH)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            projection.add(MediaStore.Audio.Media.BITRATE)
            projection.add(MediaStore.Audio.Media.GENRE)
        }

        val durationFloorMs = if (minDurationMs > 0L) minDurationMs else 1001L
        val selection = "${MediaStore.Audio.Media.IS_MUSIC} != 0 AND ${MediaStore.Audio.Media.DURATION} >= $durationFloorMs"
        val sortOrder = "${MediaStore.Audio.Media.DATE_ADDED} DESC"

        context.contentResolver.query(
            collection,
            projection.toTypedArray(),
            selection,
            null,
            sortOrder
        )?.use { cursor ->
            val idCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
            val titleCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
            val artistCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
            val albumCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM)
            val albumIdCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM_ID)
            val durationCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
            val mimeCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.MIME_TYPE)
            val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DISPLAY_NAME)
            val yearCol = cursor.getColumnIndex(MediaStore.Audio.Media.YEAR)
            val dateModifiedCol = cursor.getColumnIndex(MediaStore.Audio.Media.DATE_MODIFIED)
            val relPathCol = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                cursor.getColumnIndex(MediaStore.Audio.Media.RELATIVE_PATH)
            } else {
                -1
            }
            val bitrateCol = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                cursor.getColumnIndex(MediaStore.Audio.Media.BITRATE)
            } else {
                -1
            }
            val genreCol = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                cursor.getColumnIndex(MediaStore.Audio.Media.GENRE)
            } else {
                -1
            }

            while (cursor.moveToNext()) {
                val id = cursor.getLong(idCol)
                val title = cursor.getString(titleCol)?.takeIf { it.isNotBlank() } ?: "Untitled"
                val artist = cursor.getString(artistCol)?.takeIf { it.isNotBlank() && it != "<unknown>" } ?: "Unknown Artist"
                val album = cursor.getString(albumCol)?.takeIf { it.isNotBlank() && it != "<unknown>" } ?: "Unknown Album"
                val albumId = cursor.getLong(albumIdCol)
                val durationMs = cursor.getLong(durationCol)
                val mime = cursor.getString(mimeCol) ?: ""
                val displayName = cursor.getString(nameCol) ?: ""
                val year = if (yearCol >= 0 && !cursor.isNull(yearCol)) cursor.getInt(yearCol).coerceAtLeast(0) else 0
                val folderPath = if (relPathCol >= 0 && !cursor.isNull(relPathCol)) {
                    cursor.getString(relPathCol)?.trimEnd('/') ?: "Music"
                } else {
                    "Music"
                }
                if (normAllowed.isNotEmpty()) {
                    val normFolder = folderPath.replace('\\', '/').trim('/').lowercase()
                    val matched = normAllowed.any { allowed ->
                        normFolder == allowed || normFolder.startsWith("$allowed/")
                    }
                    if (!matched) continue
                }
                val bitrateKbps = if (bitrateCol >= 0 && !cursor.isNull(bitrateCol)) {
                    val raw = cursor.getInt(bitrateCol)
                    if (raw > 1000) raw / 1000 else raw
                } else {
                    null
                }
                val genre = if (genreCol >= 0 && !cursor.isNull(genreCol)) {
                    cursor.getString(genreCol) ?: ""
                } else {
                    ""
                }

                val contentUri = ContentUris.withAppendedId(collection, id).toString()
                val dateModified = if (dateModifiedCol >= 0 && !cursor.isNull(dateModifiedCol)) cursor.getLong(dateModifiedCol) else 0L
                // Use per-track content URI + DATE_MODIFIED fingerprint so tracks sharing an ALBUM_ID
                // (e.g. Downloads / Unknown Album) never collide on the wrong cover, and rescans invalidate stale art.
                val artUri = if (dateModified > 0L) "$contentUri?m=$dateModified" else contentUri
                val codec = inferCodec(mime, displayName)
                val hasAtmos = displayName.contains("atmos", ignoreCase = true) ||
                    mime.contains("eac3", ignoreCase = true)

                results.add(
                    Track(
                        id = "ms_$id",
                        title = title,
                        artist = artist,
                        album = album,
                        genre = genre,
                        year = year,
                        folderPath = folderPath,
                        durationMs = durationMs,
                        uri = contentUri,
                        artworkUri = artUri,
                        codec = codec,
                        bitrateKbps = bitrateKbps,
                        hasAtmos = hasAtmos
                    )
                )
            }
        }
        return results
    }

    private fun inferCodec(mime: String, displayName: String): String {
        val m = mime.lowercase()
        val ext = displayName.substringAfterLast('.', "").lowercase()
        return when {
            m.contains("flac") || ext == "flac" -> "flac"
            m.contains("alac") || ext == "alac" -> "alac"
            m.contains("wav") || ext == "wav" -> "wav"
            m.contains("aiff") || ext == "aiff" || ext == "aif" -> "aiff"
            ext == "dsf" || ext == "dff" -> "dsd"
            m.contains("opus") || ext == "opus" -> "opus"
            m.contains("ogg") || ext == "ogg" -> "ogg"
            m.contains("mpeg") || ext == "mp3" -> "mp3"
            m.contains("mp4") || m.contains("aac") || ext == "m4a" || ext == "aac" -> "aac"
            ext.isNotBlank() -> ext
            else -> "audio"
        }
    }
}
