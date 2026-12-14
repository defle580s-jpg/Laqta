package com.tharunbirla.librecuts

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import java.io.File
import java.io.OutputStream
import kotlin.math.max
import kotlin.math.min

/** Shared helpers for the standalone photo editor and collage maker (Laqta 1.2). */
object LaqtaPhoto {
    const val MAX_DIM = 2048
    val BG = Color.parseColor("#14100C")
    val SURFACE = Color.parseColor("#221A13")
    val SURFACE2 = Color.parseColor("#2E2318")
    val ORANGE = Color.parseColor("#F97316")
    val ORANGE_DARK = Color.parseColor("#EA580C")
    val CREAM = Color.parseColor("#FFF7ED")
    val MUTED = Color.parseColor("#C9B8A6")

    val PALETTE = intArrayOf(
        Color.WHITE, Color.BLACK, ORANGE, Color.parseColor("#EF4444"),
        Color.parseColor("#F59E0B"), Color.parseColor("#22C55E"),
        Color.parseColor("#06B6D4"), Color.parseColor("#3B82F6"),
        Color.parseColor("#8B5CF6"), Color.parseColor("#EC4899"),
        Color.parseColor("#78716C"), Color.parseColor("#7C2D12")
    )

    // الخط يُحمَّل مرة واحدة (6.7): كان يُقرأ من الأصول مع كل
    // بطاقة/شريحة/تسمية تُبنى في لوحات الصور والكولاج
    @Volatile private var cachedCairo: Typeface? = null
    @Volatile private var cachedCairoBold: Typeface? = null

    fun cairo(ctx: Context): Typeface = cachedCairo ?: try {
        Typeface.createFromAsset(ctx.assets, "fonts/Cairo.ttf")
            .also { cachedCairo = it }
    } catch (e: Exception) {
        Typeface.DEFAULT_BOLD
    }

    fun cairoBold(ctx: Context): Typeface = cachedCairoBold ?:
        Typeface.create(cairo(ctx), Typeface.BOLD)
            .also { cachedCairoBold = it }

    fun dp(ctx: Context, v: Int): Int = (v * ctx.resources.displayMetrics.density).toInt()

    fun roundedBg(color: Int, radiusDp: Int, ctx: Context, strokeColor: Int = 0): GradientDrawable =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(ctx, radiusDp).toFloat()
            if (strokeColor != 0) setStroke(dp(ctx, 2), strokeColor)
        }

    fun chip(ctx: Context, label: String, selected: Boolean, onClick: () -> Unit): Button =
        Button(ctx).apply {
            text = label
            isAllCaps = false
            textSize = 13f
            typeface = cairo(ctx)
            setTextColor(if (selected) Color.WHITE else CREAM)
            background = roundedBg(if (selected) ORANGE_DARK else SURFACE2, 20, ctx)
            minHeight = 0; minimumHeight = 0
            setPadding(dp(ctx, 14), dp(ctx, 7), dp(ctx, 14), dp(ctx, 7))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = dp(ctx, 8); topMargin = dp(ctx, 4); bottomMargin = dp(ctx, 4) }
            setOnClickListener { onClick() }
        }

    fun swatch(ctx: Context, color: Int, selected: Boolean, onClick: () -> Unit): View =
        View(ctx).apply {
            val s = dp(ctx, 34)
            layoutParams = LinearLayout.LayoutParams(s, s).apply {
                marginEnd = dp(ctx, 8); topMargin = dp(ctx, 4); bottomMargin = dp(ctx, 4)
            }
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(color)
                setStroke(dp(ctx, if (selected) 3 else 1), if (selected) ORANGE else Color.parseColor("#554433"))
            }
            setOnClickListener { onClick() }
        }

    fun label(ctx: Context, text: String, size: Float = 14f, color: Int = CREAM, bold: Boolean = false): TextView =
        TextView(ctx).apply {
            this.text = text
            textSize = size
            setTextColor(color)
            typeface = if (bold) cairoBold(ctx) else cairo(ctx)
        }

    /** Slider row: label + % value + SeekBar. Values are integers in [min..max]. */
    fun sliderRow(
        ctx: Context, title: String, min: Int, max: Int, value: Int,
        suffix: String = "%",
        onChange: (Int) -> Unit, onRelease: ((Int) -> Unit)? = null
    ): View {
        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(ctx, 6), 0, dp(ctx, 2))
        }
        val head = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        val tvTitle = label(ctx, title, 13.5f)
        val tvVal = label(ctx, "$value$suffix", 13.5f, ORANGE, bold = true).apply {
            gravity = Gravity.END
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        head.addView(tvTitle); head.addView(tvVal)
        val seek = SeekBar(ctx).apply {
            this.max = max - min
            progress = value - min
            progressTintList = android.content.res.ColorStateList.valueOf(ORANGE)
            thumbTintList = android.content.res.ColorStateList.valueOf(ORANGE)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    if (fromUser) {
                        val v = p + min
                        tvVal.text = "$v$suffix"
                        onChange(v)
                    }
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {
                    onRelease?.invoke((sb?.progress ?: 0) + min)
                }
            })
        }
        root.addView(head); root.addView(seek)
        return root
    }

    /**
     * Loads an image down-sampled so its longest side is <= [maxDim], applying
     * EXIF orientation (rotate/flip). Returns null on failure. Caller owns bitmap.
     */
    fun loadBitmap(ctx: Context, uri: Uri, maxDim: Int = MAX_DIM): Bitmap? {
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            // فكّ الحدود فقط يعيد null حتى لصورة صالحة: نفحص
            // غياب التيار وحده ونتجاهل قيمة الإرجاع، والتحقق
            // من الأبعاد يأتي تالياً
            val boundsStream = ctx.contentResolver.openInputStream(uri)
                ?: return null
            boundsStream.use {
                BitmapFactory.decodeStream(it, null, bounds)
            }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            var sample = 1
            while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxDim) sample *= 2
            val opts = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            var bmp = ctx.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, opts)
            } ?: return null

            // EXIF orientation
            val orientation = try {
                ctx.contentResolver.openInputStream(uri)?.use {
                    ExifInterface(it).getAttributeInt(
                        ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL
                    )
                } ?: ExifInterface.ORIENTATION_NORMAL
            } catch (e: Exception) {
                ExifInterface.ORIENTATION_NORMAL
            }
            val m = Matrix()
            when (orientation) {
                ExifInterface.ORIENTATION_ROTATE_90 -> m.postRotate(90f)
                ExifInterface.ORIENTATION_ROTATE_180 -> m.postRotate(180f)
                ExifInterface.ORIENTATION_ROTATE_270 -> m.postRotate(270f)
                ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> m.postScale(-1f, 1f)
                ExifInterface.ORIENTATION_FLIP_VERTICAL -> m.postScale(1f, -1f)
                ExifInterface.ORIENTATION_TRANSPOSE -> { m.postRotate(90f); m.postScale(-1f, 1f) }
                ExifInterface.ORIENTATION_TRANSVERSE -> { m.postRotate(270f); m.postScale(-1f, 1f) }
            }
            if (!m.isIdentity) {
                val rotated = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
                if (rotated !== bmp) bmp.recycle()
                bmp = rotated
            }
            // Final cap (sample rounding can leave it slightly above maxDim).
            val longest = max(bmp.width, bmp.height)
            if (longest > maxDim) {
                val scale = maxDim.toFloat() / longest
                val scaled = Bitmap.createScaledBitmap(
                    bmp, max(1, (bmp.width * scale).toInt()),
                    max(1, (bmp.height * scale).toInt()), true
                )
                if (scaled !== bmp) bmp.recycle()
                bmp = scaled
            }
            bmp
        } catch (e: Exception) {
            null
        } catch (e: OutOfMemoryError) {
            null
        }
    }

    /** Draws [bmp] center-cropped (cover) into [dst] on [canvas]. */
    fun drawCover(canvas: Canvas, bmp: Bitmap, dst: RectF, paint: Paint) {
        val scale = max(dst.width() / bmp.width, dst.height() / bmp.height)
        val w = dst.width() / scale
        val h = dst.height() / scale
        val left = (bmp.width - w) / 2f
        val top = (bmp.height - h) / 2f
        val src = Rect(
            left.toInt(), top.toInt(),
            min(bmp.width, (left + w).toInt() + 1), min(bmp.height, (top + h).toInt() + 1)
        )
        canvas.drawBitmap(bmp, src, dst, paint)
    }

    /** Cheap box blur via repeated down/up scaling; good enough for letterbox fill. */
    fun blurredCopy(src: Bitmap, targetW: Int, targetH: Int): Bitmap {
        val smallW = max(8, targetW / 24)
        val smallH = max(8, targetH / 24)
        var small = Bitmap.createScaledBitmap(src, smallW, smallH, true)
        repeat(2) {
            val up = Bitmap.createScaledBitmap(small, smallW * 2, smallH * 2, true)
            // createScaledBitmap يعيد المصدر نفسه إن طابقت
            // أبعاده الهدف: تدويره هنا يقتل صورة المستخدم
            // قبل رسمها فوق الخلفية المموّهة
            if (up !== small && small !== src) small.recycle()
            small = Bitmap.createScaledBitmap(up, smallW, smallH, true)
            if (small !== up) up.recycle()
        }
        val out = Bitmap.createBitmap(max(1, targetW), max(1, targetH), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        drawCover(canvas, small, RectF(0f, 0f, targetW.toFloat(), targetH.toFloat()),
            Paint(Paint.FILTER_BITMAP_FLAG))
        // Slight darkening so the photo stands out.
        canvas.drawColor(Color.argb(70, 0, 0, 0))
        if (small !== src) small.recycle()
        return out
    }

    /**
     * Saves to Pictures/Laqta via MediaStore. [format] "jpg" or "png".
     * Returns display name on success, null on failure. Call off the UI thread.
     */
    @Suppress("DEPRECATION") // DATA/المجلد العام قبل Q فقط
    fun saveToGallery(ctx: Context, bmp: Bitmap, format: String, quality: Int, prefix: String): String? {
        val isPng = format.equals("png", ignoreCase = true)
        val name = "${prefix}_${System.currentTimeMillis()}.${if (isPng) "png" else "jpg"}"
        val mime = if (isPng) "image/png" else "image/jpeg"
        // مجلد اللقطات المختار من «المزيد» إن وُجد (3.2)
        if (com.tharunbirla.librecuts.utils.ExportFolders
                .customTreeUri(ctx, com.tharunbirla.librecuts.utils.ExportFolders.KEY_SNAPSHOT) != null
        ) {
            return com.tharunbirla.librecuts.utils.ExportFolders.writeStreamIfCustom(
                ctx,
                com.tharunbirla.librecuts.utils.ExportFolders.KEY_SNAPSHOT,
                name, mime
            ) { out ->
                bmp.compress(
                    if (isPng) Bitmap.CompressFormat.PNG
                    else Bitmap.CompressFormat.JPEG,
                    quality.coerceIn(10, 100), out
                )
            }
        }
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, name)
            put(MediaStore.Images.Media.MIME_TYPE, mime)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/Laqta")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            } else {
                // قبل Q لا RELATIVE_PATH: بلا مسار صريح يقع الحفظ
                // في جذر Pictures لا Pictures/Laqta المعروضة
                val dir = File(
                    Environment.getExternalStoragePublicDirectory(
                        Environment.DIRECTORY_PICTURES
                    ), "Laqta"
                )
                if (!dir.exists()) dir.mkdirs()
                put(MediaStore.Images.Media.DATA, File(dir, name).absolutePath)
            }
        }
        val resolver = ctx.contentResolver
        // insert قد يرمي IllegalArgumentException (قيم/مجلد
        // مرفوض من المزوّد) بدل null: بلا مسكها ينهار الحفظ
        // بدل رسالة الفشل التي يعرضها المستدعي عند null
        val uri = try {
            resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
        } catch (e: IllegalArgumentException) {
            null
        } ?: return null
        return try {
            val out: OutputStream = resolver.openOutputStream(uri) ?: throw IllegalStateException("no stream")
            out.use {
                val ok = bmp.compress(
                    if (isPng) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG,
                    quality.coerceIn(10, 100), it
                )
                if (!ok) throw IllegalStateException("compress failed")
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
            }
            name
        } catch (e: Exception) {
            try { resolver.delete(uri, null, null) } catch (_: Exception) {}
            null
        }
    }
}
