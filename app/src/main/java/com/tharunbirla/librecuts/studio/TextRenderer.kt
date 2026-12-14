package com.tharunbirla.librecuts.studio

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import java.io.File
import java.io.FileOutputStream
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * رسم النص نفسه في المعاينة والتصدير (نفس الكود): تشكيل عربي/ثنائي اتجاه
 * من محرك نص أندرويد عبر Canvas.drawText سطراً سطراً، حدّ وظل وخلفية
 * ومحاذاة وتباعد أسطر. التصدير يرسم صورة PNG شفافة بدقة متناسبة مع دقة
 * الإخراج (مع عيّنة فائقة عند التكبير) وتُركّب overlay في FFmpeg —
 * أضمن للعربية من drawtext الذي قد يكسر التشكيل/الاتجاه.
 */
object TextRenderer {

    data class BlockSize(val width: Float, val height: Float)

    /** نتيجة رسم صورة التصدير: ملف وأبعاده ومعامل العيّنة الفائقة وما خُبز فيها. */
    data class Rendered(
        val file: File,
        val width: Int,
        val height: Int,
        val supersample: Float,
        val bakedRotation: Boolean,
        val bakedOpacity: Boolean
    )

    /** تباعد الحروف يكسر وصل الحروف العربية، فيُلغى إن وُجد حرف عربي. */
    fun effectiveLetterSpacing(item: TextItem): Float =
        if (item.text.any { it.code in 0x0600..0x06FF || it.code in 0xFB50..0xFDFF ||
                it.code in 0xFE70..0xFEFF }) 0f else item.letterSpacingEm

    private fun paint(context: Context, item: TextItem, fontSizePx: Float): Paint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = TextFonts.typeface(context, item.fontId)
            textSize = fontSizePx
            isSubpixelText = true
            textScaleX = item.textScaleX
            textSkewX = item.skewX
            letterSpacing = effectiveLetterSpacing(item)
        }

    fun lines(item: TextItem): List<String> =
        item.text.replace("\r\n", "\n").replace('\r', '\n').split("\n")

    private fun bgPadX(fontSizePx: Float) = fontSizePx * 0.45f
    private fun bgPadY(fontSizePx: Float) = fontSizePx * 0.22f
    private fun hasBg(item: TextItem) = (item.bgColor ushr 24) != 0

    // ذاكرة قياس صغيرة: المعاينة تقيس كل كتلة كل إطار (20fps أثناء التشغيل)
    // وقياس 500 حرف متعدد الأسطر كل مرة هدر؛ المفتاح كل ما يؤثر في الحجم
    private data class MeasureKey(
        val text: String, val fontId: String, val fontSizePx: Float,
        val lineSpacing: Float, val hasBg: Boolean,
        val textScaleX: Float, val letterSpacingEm: Float
    )
    private val measureCache = object : LinkedHashMap<MeasureKey, BlockSize>(32, 0.75f, true) {
        override fun removeEldestEntry(
            eldest: MutableMap.MutableEntry<MeasureKey, BlockSize>
        ): Boolean = size > 64
    }

    /** حجم كتلة النص (مع حشوة الخلفية إن وُجدت) عند حجم خط معيّن، بلا هامش حد/ظل. */
    fun measure(context: Context, item: TextItem, fontSizePx: Float): BlockSize {
        val key = MeasureKey(
            item.text, item.fontId, fontSizePx, item.lineSpacing, hasBg(item),
            item.textScaleX, effectiveLetterSpacing(item)
        )
        synchronized(measureCache) { measureCache[key]?.let { return it } }
        val result = measureUncached(context, item, fontSizePx)
        synchronized(measureCache) { measureCache[key] = result }
        return result
    }

    private fun measureUncached(context: Context, item: TextItem, fontSizePx: Float): BlockSize {
        val p = paint(context, item, fontSizePx)
        val ls = lines(item)
        var textW = 0f
        for (line in ls) {
            textW = max(textW, if (line.isEmpty()) 0f else p.measureText(line))
        }
        val fm = p.fontMetrics
        val baseLine = fm.descent - fm.ascent
        val textH = baseLine + (ls.size - 1) * baseLine * item.lineSpacing
        val w = textW + if (hasBg(item)) bgPadX(fontSizePx) * 2 else 0f
        val h = textH + if (hasBg(item)) bgPadY(fontSizePx) * 2 else 0f
        return BlockSize(max(1f, w), max(1f, h))
    }

    /** هامش إضافي حول الكتلة للحد والظل حتى لا يُقصّا. */
    fun margin(item: TextItem, fontSizePx: Float): Float {
        var m = fontSizePx * 0.08f + 2f + abs(item.skewX) * fontSizePx
        if (item.strokeColor != 0 && item.strokeWidthFrac > 0f) {
            m += item.strokeWidthFrac * fontSizePx / 2f
        }
        if (item.shadowEnabled && (item.shadowColor ushr 24) != 0) {
            m += item.shadowBlurFrac * fontSizePx + fontSizePx * 0.06f
        }
        return m
    }

    /**
     * رسم النص متمركزاً عند (centerX, centerY) على لوحة، بوضع [pose]
     * وحجم خط أساسي [baseFontSizePx] (قبل معامل scale) وشفافية عرض
     * [displayOpacity] (قد تختلف عن وضع التحرير بحد أدنى للمعاينة فقط).
     */
    fun draw(
        context: Context,
        canvas: Canvas,
        item: TextItem,
        centerX: Float,
        centerY: Float,
        baseFontSizePx: Float,
        pose: TextMath.Pose,
        displayOpacity: Float
    ) {
        if (item.text.isBlank() || displayOpacity <= 0f) return
        val fontSizePx = baseFontSizePx * pose.scale
        val block = measure(context, item, fontSizePx)
        val alpha = (displayOpacity.coerceIn(0f, 1f) * 255f).toInt()
        canvas.save()
        canvas.rotate(pose.rotationDeg, centerX, centerY)
        // طبقة ألفا جماعية: الشفافية تُطبق على الكتلة كلها لا كل عنصر وحده
        val layer = if (alpha < 255) {
            canvas.saveLayerAlpha(null, alpha)
        } else -1
        drawBlock(context, canvas, item, centerX, centerY, fontSizePx, block)
        if (layer >= 0) canvas.restoreToCount(layer)
        canvas.restore()
    }

    private fun drawBlock(
        context: Context,
        canvas: Canvas,
        item: TextItem,
        centerX: Float,
        centerY: Float,
        fontSizePx: Float,
        block: BlockSize
    ) {
        val left = centerX - block.width / 2f
        val top = centerY - block.height / 2f
        if (hasBg(item)) {
            val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = item.bgColor
                style = Paint.Style.FILL
            }
            val radius = fontSizePx * 0.25f
            canvas.drawRoundRect(
                RectF(left, top, left + block.width, top + block.height),
                radius, radius, bgPaint
            )
        }
        val p = paint(context, item, fontSizePx)
        val fm = p.fontMetrics
        val baseLine = fm.descent - fm.ascent
        val lineHeight = baseLine * item.lineSpacing
        val padX = if (hasBg(item)) bgPadX(fontSizePx) else 0f
        val padY = if (hasBg(item)) bgPadY(fontSizePx) else 0f
        p.textAlign = when (item.align) {
            "left" -> Paint.Align.LEFT
            "right" -> Paint.Align.RIGHT
            else -> Paint.Align.CENTER
        }
        val x = when (item.align) {
            "left" -> left + padX
            "right" -> left + block.width - padX
            else -> centerX
        }
        var baseline = top + padY - fm.ascent
        val ls = lines(item)
        // مرور الحد أولاً ثم التعبئة (والظل مع التعبئة فقط حتى لا يتضاعف)
        val passes = mutableListOf<Pair<Boolean, Boolean>>() // (حد؟, ظل؟)
        if (item.strokeColor != 0 && item.strokeWidthFrac > 0f) passes += true to false
        passes += false to item.shadowEnabled
        for ((isStroke, withShadow) in passes) {
            if (isStroke) {
                p.style = Paint.Style.STROKE
                p.strokeWidth = item.strokeWidthFrac * fontSizePx
                p.strokeJoin = Paint.Join.ROUND
                p.color = item.strokeColor
                p.clearShadowLayer()
            } else {
                p.style = Paint.Style.FILL
                p.color = item.color
                if (withShadow && (item.shadowColor ushr 24) != 0) {
                    p.setShadowLayer(
                        item.shadowBlurFrac * fontSizePx,
                        fontSizePx * 0.04f,
                        fontSizePx * 0.05f,
                        item.shadowColor
                    )
                } else {
                    p.clearShadowLayer()
                }
            }
            var y = baseline
            for (line in ls) {
                if (line.isNotEmpty()) canvas.drawText(line, x, y, p)
                y += lineHeight
            }
        }
    }

    /**
     * رسم صورة PNG شفافة للنص بدقة الإخراج: حجم الخط = sizeFrac × ارتفاع
     * الإخراج × عيّنة فائقة (أكبر تكبير عبر الزمن، بسقف) حتى يبقى حاداً
     * عند التكبير. الدوران/الشفافية الثابتان يُخبزان في الصورة، والمتغيران
     * يتركان لفلاتر FFmpeg (rotate/geq) بنفس حسابات المعاينة.
     */
    fun renderForExport(
        context: Context,
        item: TextItem,
        outWidth: Int,
        outHeight: Int,
        destFile: File
    ): Rendered {
        val rotationVarying = TextMath.isVarying(item, TextMath.Channel.ROTATION)
        val opacityVarying = TextMath.isVarying(item, TextMath.Channel.OPACITY)
        var supersample = max(TextMath.maxScale(item), minSupersample(item, outHeight))
            .coerceIn(1f, 2.5f)
        val baseFontPx = item.sizeFrac * outHeight
        val bakedRotation = !rotationVarying
        val rotation = if (bakedRotation) {
            TextMath.constantValue(item, TextMath.Channel.ROTATION)
        } else 0f
        // سقف أبعاد الصورة 4096 في كل بُعد بعد الدوران، بلا أرضية للعيّنة:
        // نص ضخم كان يفلت من السقف (أرضية 0.25) وينهار OOM عند createBitmap
        val probe = measure(context, item, baseFontPx * supersample)
        val probeMargin = margin(item, baseFontPx * supersample)
        supersample = TextMath.fitSupersample(
            probe.width + probeMargin * 2, probe.height + probeMargin * 2,
            rotation, supersample
        )
        val fontPx = baseFontPx * supersample
        val block = measure(context, item, fontPx)
        val m = margin(item, fontPx)
        val contentW = block.width + m * 2
        val contentH = block.height + m * 2
        val rad = Math.toRadians(rotation.toDouble())
        val bmpW = ceil(
            abs(contentW * cos(rad)) + abs(contentH * sin(rad))
        ).toInt().coerceAtLeast(2)
        val bmpH = ceil(
            abs(contentW * sin(rad)) + abs(contentH * cos(rad))
        ).toInt().coerceAtLeast(2)
        val bakedOpacity = !opacityVarying
        val displayOpacity = if (bakedOpacity) {
            TextMath.constantValue(item, TextMath.Channel.OPACITY)
        } else 1f
        val bitmap = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(bitmap)
            val pose = TextMath.Pose(0.5f, 0.5f, 1f, rotation, 1f)
            // الشفافية الثابتة تُخبز ألفاً جماعياً؛ المتغيرة تترك للـgeq
            draw(
                context, canvas, item,
                bmpW / 2f, bmpH / 2f,
                fontPx, pose, displayOpacity
            )
            destFile.parentFile?.mkdirs()
            FileOutputStream(destFile).use { out ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
        } finally {
            bitmap.recycle()
        }
        return Rendered(destFile, bmpW, bmpH, supersample, bakedRotation, bakedOpacity)
    }

    /** أصغر عيّنة فائقة معقولة لصورة صغيرة جداً (نص ضئيل على إخراج ضخم). */
    fun minSupersample(item: TextItem, outHeight: Int): Float =
        min(2.5f, max(1f, 24f / max(1f, item.sizeFrac * outHeight)))
}
