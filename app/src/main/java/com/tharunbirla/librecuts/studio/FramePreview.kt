package com.tharunbirla.librecuts.studio

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * معاينة إطار مقطع صورة (2.1): رسم الصورة (بعد لونها) داخل
 * لوحة بنسبة إطار المشروع بنفس حساب [FrameMath] في التصدير —
 * قصّ وتدوير ربعي وقلب وتقويم بتكبير تعويضي وملاءمة وخلفية
 * هوامش (صلبة/تدرج/تمويه من الصورة نفسها بتكبير نسخة مصغرة).
 * الفيديو يخدمه شييدر [ColorPreviewEffect] بنفس الأرقام.
 */
object FramePreview {

    /**
     * لوحة مؤطرة من [original] الملوّنة أصلاً، أو الأصل نفسه
     * إن كان الإطار هوية (يملأ إطار المشروع بلا تحويل).
     */
    fun render(
        original: Bitmap, project: StudioProject, clip: VideoClip
    ): Bitmap {
        val (outW, outH) = FrameMath.outputSize(project)
        val eff = FrameMath.effective(clip, outW, outH)
        if (eff.isIdentity) return original

        // لوحة معاينة بسقف 960 لأكبر بعد بنفس نسبة الإخراج
        val scale = 960.0 / max(outW, outH)
        val canvasW = max(2, (outW * scale).roundToInt())
        val canvasH = max(2, (outH * scale).roundToInt())
        val out = Bitmap.createBitmap(
            canvasW, canvasH, Bitmap.Config.ARGB_8888
        )
        val canvas = Canvas(out)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

        // المحتوى بعد القص والتدوير الربعي والقلب
        val content = transformed(original, eff)

        // الخلفية أولاً (تظهر في هوامش الاحتواء)
        when {
            eff.bg == "blur" && eff.bgVisible -> {
                // نسخة مصغرة جداً مكبّرة بترشيح = تمويه قوي،
                // مغمّقة بمعامل التصدير نفسه 0.85. أبعادها
                // بنسبة المحتوى لا اللوحة: بنسبة اللوحة كانت
                // الصورة تُمدّ لملء الخلفية بدل قصّ تعبئة من
                // المنتصف كالتصدير والشييدر
                val tinyScale = 48f / max(content.width, content.height)
                val tinyW = max(2, (content.width * tinyScale).roundToInt())
                val tinyH = max(2, (content.height * tinyScale).roundToInt())
                val tiny = Bitmap.createScaledBitmap(
                    content, tinyW, tinyH, true
                )
                // ملء اللوحة قصّاً من المنتصف كنسبة التعبئة
                val fillScale = max(
                    canvasW.toFloat() / tinyW, canvasH.toFloat() / tinyH
                )
                val dw = tinyW * fillScale
                val dh = tinyH * fillScale
                val matrix = ColorMatrix().apply {
                    setScale(0.85f, 0.85f, 0.85f, 1f)
                }
                paint.colorFilter = ColorMatrixColorFilter(matrix)
                canvas.drawBitmap(
                    tiny, null,
                    RectF(
                        (canvasW - dw) / 2f, (canvasH - dh) / 2f,
                        (canvasW + dw) / 2f, (canvasH + dh) / 2f
                    ),
                    paint
                )
                paint.colorFilter = null
                if (tiny !== content) tiny.recycle()
            }
            eff.bg == "gradient" && eff.bgVisible -> {
                val (top, bottom) = FrameMath.gradientColors(eff.bgColor)
                paint.shader = LinearGradient(
                    0f, 0f, 0f, canvasH.toFloat(), top, bottom,
                    Shader.TileMode.CLAMP
                )
                canvas.drawRect(
                    0f, 0f, canvasW.toFloat(), canvasH.toFloat(), paint
                )
                paint.shader = null
            }
            else -> canvas.drawColor(FrameMath.solidColor(eff))
        }

        // المحتوى في مستطيله (قد يتجاوز اللوحة في التعبئة
        // فيقصّه حدّ اللوحة)، مع تقويم حول المركز وتكبيره
        val rect = RectF(
            eff.contentX.toFloat() / outW * canvasW,
            eff.contentY.toFloat() / outH * canvasH,
            (eff.contentX + eff.contentW).toFloat() / outW * canvasW,
            (eff.contentY + eff.contentH).toFloat() / outH * canvasH
        )
        canvas.save()
        // مستطيل تعبئة متطرف قد يتجاوز اللوحة بأضعاف: قصّ
        // صريح حتى لا يرسم المحرك خارج حدود اللوحة
        canvas.clipRect(0f, 0f, canvasW.toFloat(), canvasH.toFloat())
        if (kotlin.math.abs(eff.straightenDeg) > 0.01f) {
            val cx = rect.centerX()
            val cy = rect.centerY()
            canvas.translate(cx, cy)
            canvas.rotate(eff.straightenDeg)
            val k = eff.straightenScale.toFloat()
            canvas.scale(k, k)
            canvas.translate(-cx, -cy)
        }
        canvas.drawBitmap(content, null, rect, paint)
        canvas.restore()
        if (content !== original) content.recycle()
        return out
    }

    /** قصّ نسبي ثم تدوير ربعي باتجاه عقارب الساعة ثم قلب. */
    private fun transformed(original: Bitmap, eff: FrameMath.Effective): Bitmap {
        var bmp = original
        if (eff.hasCrop) {
            val x = (original.width * eff.cropLeft).roundToInt()
                .coerceIn(0, original.width - 2)
            val y = (original.height * eff.cropTop).roundToInt()
                .coerceIn(0, original.height - 2)
            val w = (original.width *
                (1f - eff.cropLeft - eff.cropRight)).roundToInt()
                .coerceIn(2, original.width - x)
            val h = (original.height *
                (1f - eff.cropTop - eff.cropBottom)).roundToInt()
                .coerceIn(2, original.height - y)
            bmp = Bitmap.createBitmap(original, x, y, w, h)
        }
        if (eff.rotation90 != 0 || eff.flipH || eff.flipV) {
            val matrix = Matrix()
            if (eff.rotation90 != 0) {
                matrix.postRotate(eff.rotation90 * 90f)
            }
            if (eff.flipH || eff.flipV) {
                matrix.postScale(
                    if (eff.flipH) -1f else 1f,
                    if (eff.flipV) -1f else 1f
                )
            }
            val rotated = Bitmap.createBitmap(
                bmp, 0, 0, bmp.width, bmp.height, matrix, true
            )
            if (bmp !== original && bmp !== rotated) bmp.recycle()
            bmp = rotated
        }
        return bmp
    }

}
