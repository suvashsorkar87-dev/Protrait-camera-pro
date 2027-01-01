package com.example.data

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.exifinterface.media.ExifInterface
import com.example.model.CapturedMediaItem
import com.example.model.MediaExifDetails
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class PendingVideoOutput(
    val uri: Uri?,
    val legacyFile: File?,
)

class MediaStoreRepository(private val context: Context) {

    companion object {
        const val ALBUM_FOLDER = "iPhonePortraitPro"
        val RELATIVE_DIR = "${Environment.DIRECTORY_DCIM}/$ALBUM_FOLDER"
    }

    private fun timestampName(prefix: String, ext: String): String {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())
        return "${prefix}_${stamp}.${ext}"
    }

    suspend fun saveJpeg(
        bitmap: Bitmap,
        prefix: String = "PORTRAIT",
        apertureFStop: Float? = null,
        iso: Int? = null,
        exposureTimeNs: Long? = null,
        processingNote: String? = null,
    ): Uri? = withContext(Dispatchers.IO) {
        val fileName = timestampName(prefix, "jpg")
        val resolver = context.contentResolver

        // Write to a temp file first so ExifInterface can write full tags cleanly
        val tempFile = File(context.cacheDir, fileName)
        return@withContext try {
            FileOutputStream(tempFile).use { out ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, 96, out)
                out.flush()
            }

            runCatching {
                val exif = ExifInterface(tempFile.absolutePath)
                exif.setAttribute(ExifInterface.TAG_MAKE, Build.MANUFACTURER)
                exif.setAttribute(ExifInterface.TAG_MODEL, Build.MODEL)
                exif.setAttribute(
                    ExifInterface.TAG_SOFTWARE,
                    "iPhone Portrait Camera Pro",
                )
                exif.setAttribute(
                    ExifInterface.TAG_DATETIME_ORIGINAL,
                    SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US).format(Date()),
                )
                exif.setAttribute(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL.toString(),
                )
                if (apertureFStop != null) {
                    exif.setAttribute(ExifInterface.TAG_F_NUMBER, "%.2f".format(Locale.US, apertureFStop))
                    exif.setAttribute(ExifInterface.TAG_APERTURE_VALUE, "%.2f".format(Locale.US, apertureFStop))
                }
                if (iso != null) {
                    exif.setAttribute(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY, iso.toString())
                }
                if (exposureTimeNs != null && exposureTimeNs > 0L) {
                    exif.setAttribute(
                        ExifInterface.TAG_EXPOSURE_TIME,
                        "%.6f".format(Locale.US, exposureTimeNs / 1_000_000_000.0),
                    )
                }
                exif.setAttribute(ExifInterface.TAG_FOCAL_LENGTH, "460/100") // ~24-26mm equiv
                if (!processingNote.isNullOrBlank()) {
                    exif.setAttribute(ExifInterface.TAG_USER_COMMENT, processingNote)
                }
                exif.saveAttributes()
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                    put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                    put(MediaStore.Images.Media.RELATIVE_PATH, RELATIVE_DIR)
                    put(MediaStore.Images.Media.WIDTH, bitmap.width)
                    put(MediaStore.Images.Media.HEIGHT, bitmap.height)
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
                val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                    ?: return@withContext null
                resolver.openOutputStream(uri)?.use { dst ->
                    tempFile.inputStream().use { src -> src.copyTo(dst) }
                }
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
                uri
            } else {
                @Suppress("DEPRECATION")
                val dir = File(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DCIM),
                    ALBUM_FOLDER,
                ).apply { mkdirs() }
                val dest = File(dir, fileName)
                tempFile.copyTo(dest, overwrite = true)
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                    put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                    @Suppress("DEPRECATION")
                    put(MediaStore.Images.Media.DATA, dest.absolutePath)
                    put(MediaStore.Images.Media.WIDTH, bitmap.width)
                    put(MediaStore.Images.Media.HEIGHT, bitmap.height)
                }
                resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                    ?: Uri.fromFile(dest)
            }
        } finally {
            tempFile.delete()
        }
    }

    fun createPendingVideoOutput(isCinematic: Boolean): PendingVideoOutput {
        val prefix = if (isCinematic) "CINEMATIC" else "VIDEO"
        val fileName = timestampName(prefix, "mp4")
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, fileName)
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                put(MediaStore.Video.Media.RELATIVE_PATH, RELATIVE_DIR)
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
            val uri = context.contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
            PendingVideoOutput(uri = uri, legacyFile = null)
        } else {
            @Suppress("DEPRECATION")
            val dir = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DCIM),
                ALBUM_FOLDER,
            ).apply { mkdirs() }
            PendingVideoOutput(uri = null, legacyFile = File(dir, fileName))
        }
    }

    fun finalizePendingVideo(output: PendingVideoOutput, width: Int, height: Int, durationMs: Long): Uri? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && output.uri != null) {
            val values = ContentValues().apply {
                put(MediaStore.Video.Media.IS_PENDING, 0)
                put(MediaStore.Video.Media.WIDTH, width)
                put(MediaStore.Video.Media.HEIGHT, height)
                put(MediaStore.Video.Media.DURATION, durationMs)
            }
            context.contentResolver.update(output.uri, values, null, null)
            output.uri
        } else if (output.legacyFile != null && output.legacyFile.exists()) {
            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, output.legacyFile.name)
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                @Suppress("DEPRECATION")
                put(MediaStore.Video.Media.DATA, output.legacyFile.absolutePath)
                put(MediaStore.Video.Media.WIDTH, width)
                put(MediaStore.Video.Media.HEIGHT, height)
                put(MediaStore.Video.Media.DURATION, durationMs)
            }
            context.contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
                ?: Uri.fromFile(output.legacyFile)
        } else {
            null
        }
    }

    fun discardPendingVideo(output: PendingVideoOutput) {
        if (output.uri != null) {
            runCatching { context.contentResolver.delete(output.uri, null, null) }
        }
        output.legacyFile?.delete()
    }

    suspend fun loadCaptures(): List<CapturedMediaItem> = withContext(Dispatchers.IO) {
        val items = mutableListOf<CapturedMediaItem>()
        items += queryImages()
        items += queryVideos()
        items.sortedByDescending { it.dateAddedSec }
    }

    private fun queryImages(): List<CapturedMediaItem> {
        val list = mutableListOf<CapturedMediaItem>()
        val projection = arrayOf(
            MediaStore.Images.Media._ID,
            MediaStore.Images.Media.DISPLAY_NAME,
            MediaStore.Images.Media.MIME_TYPE,
            MediaStore.Images.Media.DATE_ADDED,
            MediaStore.Images.Media.WIDTH,
            MediaStore.Images.Media.HEIGHT,
            MediaStore.Images.Media.SIZE,
        )
        val selection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            "${MediaStore.Images.Media.RELATIVE_PATH} LIKE ?"
        } else {
            @Suppress("DEPRECATION")
            "${MediaStore.Images.Media.DATA} LIKE ?"
        }
        val selectionArgs = arrayOf("%$ALBUM_FOLDER%")
        runCatching {
            context.contentResolver.query(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                projection,
                selection,
                selectionArgs,
                "${MediaStore.Images.Media.DATE_ADDED} DESC",
            )?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
                val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DISPLAY_NAME)
                val mimeCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.MIME_TYPE)
                val dateCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DATE_ADDED)
                val wCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.WIDTH)
                val hCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.HEIGHT)
                val sCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.SIZE)
                while (cursor.moveToNext()) {
                    val id = cursor.getLong(idCol)
                    val uri = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id)
                    list += CapturedMediaItem(
                        id = id,
                        uri = uri,
                        displayName = cursor.getString(nameCol) ?: "Photo",
                        mimeType = cursor.getString(mimeCol) ?: "image/jpeg",
                        isVideo = false,
                        dateAddedSec = cursor.getLong(dateCol),
                        width = cursor.getInt(wCol),
                        height = cursor.getInt(hCol),
                        durationMs = 0L,
                        sizeBytes = cursor.getLong(sCol),
                    )
                }
            }
        }
        return list
    }

    private fun queryVideos(): List<CapturedMediaItem> {
        val list = mutableListOf<CapturedMediaItem>()
        val projection = arrayOf(
            MediaStore.Video.Media._ID,
            MediaStore.Video.Media.DISPLAY_NAME,
            MediaStore.Video.Media.MIME_TYPE,
            MediaStore.Video.Media.DATE_ADDED,
            MediaStore.Video.Media.WIDTH,
            MediaStore.Video.Media.HEIGHT,
            MediaStore.Video.Media.DURATION,
            MediaStore.Video.Media.SIZE,
        )
        val selection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            "${MediaStore.Video.Media.RELATIVE_PATH} LIKE ?"
        } else {
            @Suppress("DEPRECATION")
            "${MediaStore.Video.Media.DATA} LIKE ?"
        }
        val selectionArgs = arrayOf("%$ALBUM_FOLDER%")
        runCatching {
            context.contentResolver.query(
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                projection,
                selection,
                selectionArgs,
                "${MediaStore.Video.Media.DATE_ADDED} DESC",
            )?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media._ID)
                val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DISPLAY_NAME)
                val mimeCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.MIME_TYPE)
                val dateCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DATE_ADDED)
                val wCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.WIDTH)
                val hCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.HEIGHT)
                val dCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DURATION)
                val sCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.SIZE)
                while (cursor.moveToNext()) {
                    val id = cursor.getLong(idCol)
                    val uri = ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, id)
                    list += CapturedMediaItem(
                        id = id,
                        uri = uri,
                        displayName = cursor.getString(nameCol) ?: "Video",
                        mimeType = cursor.getString(mimeCol) ?: "video/mp4",
                        isVideo = true,
                        dateAddedSec = cursor.getLong(dateCol),
                        width = cursor.getInt(wCol),
                        height = cursor.getInt(hCol),
                        durationMs = cursor.getLong(dCol),
                        sizeBytes = cursor.getLong(sCol),
                    )
                }
            }
        }
        return list
    }

    suspend fun deleteItem(item: CapturedMediaItem): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            context.contentResolver.delete(item.uri, null, null) > 0
        }.getOrDefault(false)
    }

    suspend fun readExifDetails(item: CapturedMediaItem): MediaExifDetails = withContext(Dispatchers.IO) {
        val dateStr = SimpleDateFormat("MMM d, yyyy • h:mm a", Locale.getDefault())
            .format(Date(item.dateAddedSec * 1000L))
        val sizeStr = formatFileSize(item.sizeBytes)
        val resStr = if (item.width > 0 && item.height > 0) "${item.width} × ${item.height}" else "Unknown"

        if (item.isVideo) {
            return@withContext MediaExifDetails(
                aperture = null,
                iso = null,
                shutterSpeed = null,
                focalLength = null,
                resolution = resStr,
                fileSize = sizeStr,
                dateFormatted = dateStr,
                cameraModel = Build.MODEL,
                processingNote = if (item.displayName.startsWith("CINEMATIC")) {
                    "Live AI Bokeh Portrait Video"
                } else {
                    "1080p Cinematic Video"
                },
            )
        }

        var aperture: String? = null
        var iso: String? = null
        var shutter: String? = null
        var focal: String? = null
        var model: String? = null
        var comment: String? = null

        runCatching {
            context.contentResolver.openInputStream(item.uri)?.use { stream ->
                val exif = ExifInterface(stream)
                exif.getAttribute(ExifInterface.TAG_F_NUMBER)?.let {
                    aperture = "f/$it"
                }
                exif.getAttribute(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY)?.let {
                    iso = "ISO $it"
                }
                exif.getAttributeDouble(ExifInterface.TAG_EXPOSURE_TIME, 0.0).takeIf { it > 0.0 }?.let { t ->
                    shutter = if (t >= 0.8) "${"%.1f".format(t)}s" else "1/${(1.0 / t).toInt().coerceAtLeast(1)}s"
                }
                exif.getAttributeDouble(ExifInterface.TAG_FOCAL_LENGTH, 0.0).takeIf { it > 0.0 }?.let {
                    focal = "${"%.1f".format(it)} mm"
                }
                model = exif.getAttribute(ExifInterface.TAG_MODEL)
                comment = exif.getAttribute(ExifInterface.TAG_USER_COMMENT)
            }
        }

        MediaExifDetails(
            aperture = aperture,
            iso = iso,
            shutterSpeed = shutter,
            focalLength = focal,
            resolution = resStr,
            fileSize = sizeStr,
            dateFormatted = dateStr,
            cameraModel = model ?: Build.MODEL,
            processingNote = comment,
        )
    }

    private fun formatFileSize(bytes: Long): String {
        if (bytes <= 0L) return "0 KB"
        val mb = bytes / (1024.0 * 1024.0)
        return if (mb >= 1.0) "%.1f MB".format(mb) else "${(bytes / 1024L).coerceAtLeast(1L)} KB"
    }
}
