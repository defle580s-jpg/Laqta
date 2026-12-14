package com.tharunbirla.librecuts.studio

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import java.io.File
import java.io.FileOutputStream
import kotlin.math.ceil
import kotlin.math.max

/**
 * رسم سطر الترجمة نفسه في المعاينة والتصدير (2.2): تشكيل
 * عربي من محرك نص أندرويد سطراً سطراً، التفاف على عرض
 * الإطار، حدّ وخلفية مستديرة من نمط المشروع. التصدير يرسم
 * صندوق السطر صورة PNG شفافة ويضعه ExportCommand بنفس
 * [SubtitleMath.boxTop] — أضمن للعربية من drawtext.
 */
object SubtitleRenderer {

    data class BoxSize(val width: Float, val height: Float)

    data class Rendered(val file: File, val width: Int, val height: Int)

    private fun paint(context: Context, fontSizePx: Float): Paint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = TextFonts.typeface(context, "cairo_bold")
            textSize = fontSizePx
            isSubpixelText = true
            textAlign = Paint.Align.CENTER
        }

    private fun padX(fontSizePx: Float) = fontSizePx * 0.55f
    private fun padY(fontSizePx: Float) = fontSizePx * 0.28f
    private fun hasBg(style: SubtitleStyle): Boolean =
        style.bgColor != 0 && style.bgAlpha > 0.01f

    // ذاكرة التفاف صغيرة: المعاينة ترسم كل إطار وكان قياس
    // كل كلمة يتكرر بنفس النص والحجم وعرض الإطار
    private val wrapCache = object : LinkedHashMap<String, List<String>>(
        64, 0.75f, true
    ) {
        override fun removeEldestEntry(
            eldest: MutableMap.MutableEntry<String, List<String>>
        ): Boolean = size > 64
    }

    /**
     * أسطر العرض: الأسطر الصريحة تبقى، والسطر الأطول من
     * 92% من عرض الإطار يلتف على حدود الكلمات (كلمة واحدة
     * أطول من الإطار تبقى كما هي وتُقصّ بصرياً لا تنهار).
     */
    fun wrapLines(
        context: Context, text: String, fontSizePx: Float, frameW: Float
    ): List<String> {
        val key = "${fontSizePx.toInt()}|${frameW.toInt()}|$text"
        synchronized(wrapCache) { wrapCache[key]?.let { return it } }
        val p = paint(context, fontSizePx)
        val maxW = max(10f, frameW * 0.92f - padX(fontSizePx) * 2)
        val result = mutableListOf<String>()
        for (rawLine in text.replace("\r\n", "\n").replace('\r', '\n').split("\n")) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            if (p.measureText(line) <= maxW) {
                result += line
                continue
            }
            var current = ""
            for (word in line.split(Regex("\\s+"))) {
                // كلمة واحدة أطول من الإطار (رابط/هاشتاغ) كانت
                // تُقصّ من الطرفين متمركزة: تُكسر على حدود
                // الحروف حتى يظهر كلها
                val pieces = if (p.measureText(word) > maxW) {
                    breakLongWord(p, word, maxW)
                } else listOf(word)
                for (piece in pieces) {
                    val candidate = if (current.isEmpty()) piece
                        else "$current $piece"
                    if (current.isNotEmpty() &&
                        p.measureText(candidate) > maxW
                    ) {
                        result += current
                        current = piece
                    } else {
                        current = candidate
                    }
                }
            }
            if (current.isNotEmpty()) result += current
        }
        synchronized(wrapCache) { wrapCache[key] = result }
        return result
    }

    /** كسر كلمة أطول من عرض الإطار لأجزاء تناسبه (بلا شطر زوج بديل). */
    private fun breakLongWord(
        p: Paint, word: String, maxW: Float
    ): List<String> {
        val pieces = mutableListOf<String>()
        var start = 0
        var i = 0
        while (i < word.length) {
            val step = if (word[i].isHighSurrogate() &&
                i + 1 < word.length
            ) 2 else 1
            val next = i + step
            if (next > start &&
                p.measureText(word.substring(start, next)) > maxW
            ) {
                if (i > start) {
                    pieces += word.substring(start, i)
                    start = i
                } else {
                    // حرف واحد أعرض من الإطار: يبقى وحده
                    pieces += word.substring(start, next)
                    start = next
                    i = next
                    continue
                }
            }
            i = next
        }
        if (start < word.length) pieces += word.substring(start)
        return pieces.ifEmpty { listOf(word) }
    }

    /** حجم صندوق السطر (نص + حشوة) عند حجم خط معيّن. */
    fun measure(
        context: Context, cue: SubtitleCue, style: SubtitleStyle,
        fontSizePx: Float, frameW: Float
    ): BoxSize {
        val lines = wrapLines(context, cue.text, fontSizePx, frameW)
        if (lines.isEmpty()) return BoxSize(1f, 1f)
        val p = paint(context, fontSizePx)
        val textW = lines.maxOf { p.measureText(it) }
        val fm = p.fontMetrics
        val lineH = (fm.descent - fm.ascent) * 1.12f
        val w = minOf(frameW * 0.96f, textW + padX(fontSizePx) * 2)
        val h = lineH * lines.size + padY(fontSizePx) * 2
        return BoxSize(max(1f, w), max(1f, h))
    }

    /**
     * رسم صندوق سطر بحيث يكون أعلاه [top] داخل إطار عرضه
     * [frameW] وارتفاعه [frameH]، متمركزاً أفقياً. المعاينة
     * تمرر أبعاد مستطيل الإطار على الشاشة والتصدير أبعاد
     * الإخراج، فتتطابق النسب.
     */
    fun draw(
        context: Context, canvas: Canvas, cue: SubtitleCue,
        style: SubtitleStyle, frameLeft: Float, frameTop: Float,
        frameW: Float, frameH: Float, lane: Int, alpha: Float = 1f,
        offsetBelow: Float = -1f
    ) {
        if (cue.text.isBlank() || alpha <= 0f) return
        val fontSizePx = style.sizeFrac * frameH
        val box = measure(context, cue, style, fontSizePx, frameW)
        val left = frameLeft + (frameW - box.width) / 2f
        val top = frameTop + SubtitleMath.boxTop(
            style.position, frameH, box.height, lane, offsetBelow
        )
        drawBox(
            context, canvas, cue, style, fontSizePx, frameW,
            left, top, box, alpha
        )
    }

    private fun drawBox(
        context: Context, canvas: Canvas, cue: SubtitleCue,
        style: SubtitleStyle, fontSizePx: Float, frameW: Float,
        left: Float, top: Float, box: BoxSize, alpha: Float
    ) {
        val a = (alpha.coerceIn(0f, 1f) * 255f).toInt()
        val layer = if (a < 255) canvas.saveLayerAlpha(null, a) else -1
        if (hasBg(style)) {
            val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = style.bgColor
                this.alpha = (style.bgAlpha.coerceIn(0f, 1f) * 255f).toInt()
                this.style = Paint.Style.FILL
            }
            val radius = fontSizePx * 0.30f
            canvas.drawRoundRect(
                RectF(left, top, left + box.width, top + box.height),
                radius, radius, bgPaint
            )
        }
        val lines = wrapLines(context, cue.text, fontSizePx, frameW)
        val p = paint(context, fontSizePx)
        val fm = p.fontMetrics
        val lineH = (fm.descent - fm.ascent) * 1.12f
        val cx = left + box.width / 2f
        var baseline = top + padY(fontSizePx) - fm.ascent
        // مرور الحد أولاً ثم التعبئة حتى لا يأكل الحدّ الحروف
        val passes = mutableListOf<Boolean>()
        if (style.outlineColor != 0 && style.outlineWidthFrac > 0f) {
            passes += true
        }
        passes += false
        for (isStroke in passes) {
            if (isStroke) {
                p.style = Paint.Style.STROKE
                p.strokeWidth = style.outlineWidthFrac * fontSizePx
                p.strokeJoin = Paint.Join.ROUND
                p.color = style.outlineColor
            } else {
                p.style = Paint.Style.FILL
                p.color = style.textColor
            }
            var y = baseline
            for (line in lines) {
                canvas.drawText(line, cx, y, p)
                y += lineH
            }
        }
        if (layer >= 0) canvas.restoreToCount(layer)
    }

    /**
     * صورة PNG شفافة لصندوق السطر بدقة الإخراج. هامش صغير
     * حول الصندوق حتى لا يُقصّ الحدّ، ويحسبه ExportCommand
     * في موضع التركيب.
     */
    fun renderForExport(
        context: Context, cue: SubtitleCue, style: SubtitleStyle,
        outWidth: Int, outHeight: Int, destFile: File
    ): Rendered {
        val fontSizePx = style.sizeFrac * outHeight
        val box = measure(
            context, cue, style, fontSizePx, outWidth.toFloat()
        )
        val margin = ceil(fontSizePx * 0.25f + 2f).toInt()
        // سقف بأبعاد الإطار نفسه: صندوق بمئات الأسطر كان
        // Bitmap ‏4096×4096 (67MB) رغم أن ما خارج الإطار لا
        // يظهر أصلاً (boxTop يقصّ الأعلى عند صفر)
        val bmpW = (ceil(box.width).toInt() + margin * 2)
            .coerceIn(2, outWidth + margin * 2)
        val bmpH = (ceil(box.height).toInt() + margin * 2)
            .coerceIn(2, outHeight + margin * 2)
        val bitmap = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(bitmap)
            drawBox(
                context, canvas, cue, style, fontSizePx,
                outWidth.toFloat(), margin.toFloat(), margin.toFloat(),
                box, 1f
            )
            destFile.parentFile?.mkdirs()
            FileOutputStream(destFile).use { out ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
        } finally {
            bitmap.recycle()
        }
        return Rendered(destFile, bmpW, bmpH)
    }

    /** هامش صورة التصدير حول الصندوق (نفس حساب renderForExport). */
    fun exportMarginPx(style: SubtitleStyle, outHeight: Int): Int =
        ceil(style.sizeFrac * outHeight * 0.25f + 2f).toInt()
}
