package com.tharunbirla.librecuts.studio

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.media.ExifInterface
import android.os.Build
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import java.io.File

/** فحص وسائط (مدة/أبعاد/صوت/اسم) وصور مصغرة للمقطع الرئيسي. */
object MediaProbe {

    data class Info(
        val durationMs: Long = 0L,
        val width: Int = 0,
        val height: Int = 0,
        val hasAudio: Boolean = false,
        val hasVideo: Boolean = false,
        val name: String = "",
        val fps: Float = 0f
    )

    fun displayName(context: Context, uri: Uri): String {
        if (uri.scheme == "file") {
            return File(uri.path ?: "").nameWithoutExtension.ifEmpty { "وسائط" }
        }
        return try {
            context.contentResolver.query(
                uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val raw = cursor.getString(0) ?: ""
                    raw.substringBeforeLast('.').ifEmpty { raw }
                } else ""
            } ?: ""
        } catch (e: Exception) {
            ""
        }.ifEmpty { "وسائط" }
    }

    fun isGif(context: Context, uri: Uri): Boolean {
        val mime = try {
            context.contentResolver.getType(uri)
        } catch (e: Exception) { null }
        if (mime != null) return mime == "image/gif"
        val ext = (uri.path ?: "").substringAfterLast('.', "").lowercase()
        return ext == "gif"
    }

    fun probe(context: Context, uri: Uri): Info {
        if (isGif(context, uri)) {
            // GIF: أبعاد من حدود فك الترميز ومدة من Movie
            // (قديم لكنه الوحيد الذي يعطي مدة GIF بلا مكتبة)
            val bounds = android.graphics.BitmapFactory.Options().apply {
                inJustDecodeBounds = true
            }
            var duration = 0L
            try {
                context.contentResolver.openInputStream(uri)?.use {
                    android.graphics.BitmapFactory.decodeStream(it, null, bounds)
                }
            } catch (e: Exception) { }
            try {
                @Suppress("DEPRECATION")
                val movie = context.contentResolver.openInputStream(uri)
                    ?.use { android.graphics.Movie.decodeStream(it) }
                if (movie != null && movie.duration() > 0) {
                    duration = movie.duration().toLong()
                }
            } catch (e: Exception) { }
            return Info(
                durationMs = duration,
                width = bounds.outWidth.coerceAtLeast(0),
                height = bounds.outHeight.coerceAtLeast(0),
                name = displayName(context, uri)
            )
        }
        if (isImage(context, uri)) {
            // أبعاد الصورة من حدود فك الترميز: بلا هذا يفترض التصدير
            // 1280x720 فيختلف موضع النص عن المعاينة لصورة عمودية
            val bounds = android.graphics.BitmapFactory.Options().apply {
                inJustDecodeBounds = true
            }
            try {
                context.contentResolver.openInputStream(uri)?.use {
                    android.graphics.BitmapFactory.decodeStream(it, null, bounds)
                }
            } catch (e: Exception) { }
            // صورة هاتف باتجاه EXIF: FFmpeg يدوّرها في التصدير
            // فالأبعاد الخام كانت نسبة إطار خاطئة في المعاينة
            val orientation = exifOrientation(context, uri)
            val swapped = orientation ==
                ExifInterface.ORIENTATION_ROTATE_90 ||
                orientation == ExifInterface.ORIENTATION_ROTATE_270 ||
                orientation == ExifInterface.ORIENTATION_TRANSPOSE ||
                orientation == ExifInterface.ORIENTATION_TRANSVERSE
            return Info(
                width = (if (swapped) bounds.outHeight
                    else bounds.outWidth).coerceAtLeast(0),
                height = (if (swapped) bounds.outWidth
                    else bounds.outHeight).coerceAtLeast(0),
                name = displayName(context, uri)
            )
        }
        val retriever = MediaMetadataRetriever()
        return try {
            if (uri.scheme == "file") {
                retriever.setDataSource(uri.path)
            } else {
                retriever.setDataSource(context, uri)
            }
            val duration = retriever.extractMetadata(
                MediaMetadataRetriever.METADATA_KEY_DURATION
            )?.toLongOrNull() ?: 0L
            var w = retriever.extractMetadata(
                MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH
            )?.toIntOrNull() ?: 0
            var h = retriever.extractMetadata(
                MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT
            )?.toIntOrNull() ?: 0
            val rotation = retriever.extractMetadata(
                MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION
            )?.toIntOrNull() ?: 0
            if (rotation == 90 || rotation == 270) {
                val tmp = w; w = h; h = tmp
            }
            val hasAudio = retriever.extractMetadata(
                MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO
            ) == "yes"
            val hasVideo = retriever.extractMetadata(
                MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO
            ) == "yes"
            val fps = retriever.extractMetadata(
                MediaMetadataRetriever.METADATA_KEY_CAPTURE_FRAMERATE
            )?.toFloatOrNull() ?: 0f
            Info(duration, w, h, hasAudio, hasVideo, displayName(context, uri), fps)
        } catch (e: Exception) {
            Info(name = displayName(context, uri))
        } finally {
            try { retriever.release() } catch (e: Exception) { }
        }
    }

    fun isImage(context: Context, uri: Uri): Boolean {
        val mime = try { context.contentResolver.getType(uri) } catch (e: Exception) { null }
        if (mime != null) return mime.startsWith("image/")
        val ext = (uri.path ?: "").substringAfterLast('.', "").lowercase()
        return ext in setOf("jpg", "jpeg", "png", "webp", "bmp", "gif")
    }

    /** صور مصغرة موزعة على مدة المقطع (لشريط المقطع الرئيسي). */
    fun thumbnails(
        context: Context, uri: Uri, durationMs: Long,
        count: Int = 12, heightPx: Int = 160
    ): List<Bitmap> {
        val retriever = MediaMetadataRetriever()
        return try {
            if (uri.scheme == "file") retriever.setDataSource(uri.path)
            else retriever.setDataSource(context, uri)
            val result = mutableListOf<Bitmap>()
            for (i in 0 until count) {
                val atUs = if (durationMs > 0) durationMs * 1000L * i / count else 0L
                val frame = retriever.getFrameAtTime(
                    atUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC
                ) ?: continue
                val scale = heightPx.toFloat() / maxOf(1, frame.height)
                val scaled = Bitmap.createScaledBitmap(
                    frame,
                    maxOf(1, (frame.width * scale).toInt()), heightPx, true
                )
                if (scaled !== frame) frame.recycle()
                result.add(scaled)
            }
            result
        } catch (e: Exception) {
            emptyList()
        } finally {
            try { retriever.release() } catch (e: Exception) { }
        }
    }

    /** إطار واحد عند زمن مصدر معين (معاينة غلاف التصدير 2.0). */
    fun frameAt(
        context: Context, uri: Uri, sourceMs: Long, heightPx: Int = 240
    ): Bitmap? {
        val retriever = MediaMetadataRetriever()
        return try {
            if (uri.scheme == "file") retriever.setDataSource(uri.path)
            else retriever.setDataSource(context, uri)
            val frame = retriever.getFrameAtTime(
                maxOf(0L, sourceMs) * 1000L,
                MediaMetadataRetriever.OPTION_CLOSEST_SYNC
            ) ?: return null
            val scale = heightPx.toFloat() / maxOf(1, frame.height)
            val scaled = Bitmap.createScaledBitmap(
                frame,
                maxOf(1, (frame.width * scale).toInt()), heightPx, true
            )
            if (scaled !== frame) frame.recycle()
            scaled
        } catch (e: Exception) {
            null
        } finally {
            try { retriever.release() } catch (e: Exception) { }
        }
    }

    /** فك صورة بعينة تخفض أكبر بعد إلى [maxDim] حتى لا تنهار الذاكرة لصورة ضخمة. */
    fun imageBitmapSampled(context: Context, uri: Uri, maxDim: Int = 1920): Bitmap? {
        val bounds = android.graphics.BitmapFactory.Options().apply {
            inJustDecodeBounds = true
        }
        try {
            context.contentResolver.openInputStream(uri)?.use {
                android.graphics.BitmapFactory.decodeStream(it, null, bounds)
            }
        } catch (e: Exception) {
            return null
        }
        var sample = 1
        var w = bounds.outWidth
        var h = bounds.outHeight
        while (w > maxDim || h > maxDim) {
            sample *= 2
            w /= 2
            h /= 2
        }
        val options = android.graphics.BitmapFactory.Options().apply {
            inSampleSize = sample
        }
        val decoded = try {
            context.contentResolver.openInputStream(uri)?.use {
                android.graphics.BitmapFactory.decodeStream(it, null, options)
            }
        } catch (e: Exception) {
            null
        } ?: return null
        return applyExifOrientation(context, uri, decoded)
    }

    private fun exifOrientation(context: Context, uri: Uri): Int {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) {
            return ExifInterface.ORIENTATION_NORMAL
        }
        return try {
            context.contentResolver.openInputStream(uri)?.use {
                ExifInterface(it).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL
                )
            } ?: ExifInterface.ORIENTATION_NORMAL
        } catch (e: Exception) {
            ExifInterface.ORIENTATION_NORMAL
        }
    }

    /** تدوير/قلب صورة مفكوكة باتجاه EXIF كما يفعل FFmpeg. */
    private fun applyExifOrientation(
        context: Context, uri: Uri, bitmap: Bitmap
    ): Bitmap {
        val matrix = Matrix()
        when (exifOrientation(context, uri)) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL ->
                matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL ->
                matrix.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.postRotate(90f); matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.postRotate(270f); matrix.postScale(-1f, 1f)
            }
            else -> return bitmap
        }
        return try {
            val rotated = Bitmap.createBitmap(
                bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true
            )
            if (rotated !== bitmap) bitmap.recycle()
            rotated
        } catch (e: Exception) {
            bitmap
        }
    }

    fun imageBitmap(context: Context, uri: Uri): Bitmap? = try {
        context.contentResolver.openInputStream(uri)?.use {
            android.graphics.BitmapFactory.decodeStream(it)
        }
    } catch (e: Exception) {
        null
    }
}

