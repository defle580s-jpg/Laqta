package com.tharunbirla.librecuts.studio

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.random.Random

/**
 * معاينة مؤثر مقطع صورة ثابتة (2.3): الوضع (كاميرا/كي فريم/
 * اهتزاز/شفافية) يطبّقه تحويل العرض في الواجهة حياً،
 * والمؤثر نفسه يُخبز هنا على اللوحة المؤطرة بنفس حساب
 * MotionMath قدر الإمكان: مرآة/انقسام/ظل/موجة (شبكة)/
 * خطوط/حبيبات/وميض/توهج/ضبابية تقريبية. الفيديو يخدمه
 * شييدر GL بنفس الصيغ، والتصدير FFmpeg.
 */
object MotionPreview {

    /** مؤثرات تحتاج خبزاً على صورة (الاهتزاز في الوضع). */
    fun needsBake(clip: VideoClip): Boolean {
        val m = clip.motion ?: return false
        val id = MotionMath.effectById(m.effect).id
        return id != "none" && id != "shake" &&
            m.effectStrength > 0.001f
    }

    /**
     * توقيع خبز يشمل زمناً مقاساً 100ms للمؤثرات المتحركة
     * (وميض/حبيبات/خطوط/موجة) وثابتاً لغيرها حتى لا يُعاد
     * حساب صورة ثابتة مع كل نبضة.
     */
    fun bakeSignature(clip: VideoClip, offsetMs: Long): String {
        if (!needsBake(clip)) return "none"
        val id = MotionMath.effectById(clip.motion?.effect).id
        val timePart = when (id) {
            "flash", "grain", "old_lines", "wave" -> offsetMs / 100L
            else -> 0L
        }
        return MotionMath.signature(clip) + "|bake|" + timePart
    }

    /** لوحة جديدة بالمؤثر، أو الأصل نفسه إن لا مؤثر. */
    fun renderEffect(
        original: Bitmap, clip: VideoClip, offsetMs: Long
    ): Bitmap {
        if (!needsBake(clip)) return original
        val m = clip.motion ?: return original
        val s = m.effectStrength.coerceIn(0f, 1f)
        val w = original.width
        val h = original.height
        if (w < 4 || h < 4) return original
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val paint = Paint(
            Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG
        )
        when (MotionMath.effectById(m.effect).id) {
            "flash" -> {
                canvas.drawBitmap(original, 0f, 0f, paint)
                val amp = MotionMath.flashAmount(clip, offsetMs)
                if (amp > 0.001f) {
                    paint.color = 0xFFFFFFFF.toInt()
                    paint.alpha = (amp * 255).roundToInt()
                        .coerceIn(0, 255)
                    canvas.drawRect(
                        0f, 0f, w.toFloat(), h.toFloat(), paint
                    )
                    paint.alpha = 255
                }
            }
            "motion_blur" -> {
                // تقريبية كالشييدر: متوسط خمس عيّنات أفقية.
                // الترتيب السابق (نسخ شفافة ثم أصل معتم فوقها)
                // كان يخفي الضبابية من الداخل كله فلا يظهر إلا
                // عند الحواف. ألفا متتابعة 255,128,85,64,51
                // تعطي متوسطاً متساوي الأوزان كالشييدر
                val dx = max(1f, 0.012f * s * w)
                val alphas = intArrayOf(255, 128, 85, 64, 51)
                for ((i, k) in (-2..2).withIndex()) {
                    paint.alpha = alphas[i]
                    canvas.drawBitmap(original, k * dx, 0f, paint)
                }
                paint.alpha = 255
            }
            "grain" -> {
                canvas.drawBitmap(original, 0f, 0f, paint)
                // حبيبات مولّدة صغيرة ممدودة: نمط مختلف عن
                // التصدير كما هو معلن، والقوة نفسها تقريباً
                val gw = max(2, w / 2)
                val gh = max(2, h / 2)
                val noise = Bitmap.createBitmap(
                    gw, gh, Bitmap.Config.ARGB_8888
                )
                val rnd = Random(offsetMs / 100L * 7919L + 13L)
                val pixels = IntArray(gw * gh)
                // سعة تجعل انحراف الناتج بعد ألفا 110 قريباً
                // من انحراف شييدر الفيديو (25.8×القوة)
                val amp = (0.9f * s * 127).roundToInt()
                    .coerceAtMost(127)
                for (i in pixels.indices) {
                    val v = 128 + rnd.nextInt(-amp, amp + 1)
                    pixels[i] = (0xFF shl 24) or (v shl 16) or
                        (v shl 8) or v
                }
                noise.setPixels(pixels, 0, gw, 0, 0, gw, gh)
                paint.alpha = 110
                paint.colorFilter = ColorMatrixColorFilter(
                    ColorMatrix().apply { setSaturation(0f) }
                )
                canvas.drawBitmap(
                    noise, null,
                    RectF(0f, 0f, w.toFloat(), h.toFloat()), paint
                )
                paint.alpha = 255
                paint.colorFilter = null
                noise.recycle()
            }
            "old_lines" -> {
                canvas.drawBitmap(original, 0f, 0f, paint)
                paint.color = 0xFF000000.toInt()
                paint.alpha = (0.55f * s * 255).roundToInt()
                var y = 0
                while (y < h) {
                    canvas.drawRect(
                        0f, y.toFloat(), w.toFloat(),
                        (y + 1).toFloat(), paint
                    )
                    y += 3
                }
                // شريط ساطع ينزل ببطء كصيغة التصدير
                val bandC = ((offsetMs / 1000f * 0.25f) % 1f) * h
                val sigma = max(2f, 0.03f * h)
                paint.color = 0xFFFFFFFF.toInt()
                var by = (bandC - sigma * 2).roundToInt()
                val byEnd = (bandC + sigma * 2).roundToInt()
                while (by <= byEnd) {
                    if (by in 0 until h) {
                        val d = (by - bandC) / sigma
                        val a = 0.128f * s *
                            kotlin.math.exp(-d * d)
                        paint.alpha = (a * 255).roundToInt()
                            .coerceIn(0, 255)
                        canvas.drawRect(
                            0f, by.toFloat(), w.toFloat(),
                            (by + 1).toFloat(), paint
                        )
                    }
                    by++
                }
                paint.alpha = 255
            }
            "glow" -> {
                canvas.drawBitmap(original, 0f, 0f, paint)
                // تقريبي: نسخة مصغرة مكبرة مفتّحة فوق الأصل
                val tinyW = max(2, w / 16)
                val tinyH = max(2, h / 16)
                val tiny = Bitmap.createScaledBitmap(
                    original, tinyW, tinyH, true
                )
                // مزج شاشة كالشييدر والتصدير لا تركيب عادي
                // كان يبيّض الصورة كلها بدل توهج الإضاءات
                paint.alpha = (0.65f * s * 255).roundToInt()
                    .coerceIn(0, 255)
                paint.xfermode = android.graphics.PorterDuffXfermode(
                    android.graphics.PorterDuff.Mode.SCREEN
                )
                canvas.drawBitmap(
                    tiny, null,
                    RectF(0f, 0f, w.toFloat(), h.toFloat()), paint
                )
                paint.xfermode = null
                paint.alpha = 255
                if (tiny !== original) tiny.recycle()
            }
            "ghost" -> {
                canvas.drawBitmap(original, 0f, 0f, paint)
                val shift = MotionMath.ghostShiftPx(clip, w).toFloat()
                paint.alpha = (MotionMath.ghostAlpha(clip) * 255)
                    .roundToInt().coerceIn(0, 255)
                canvas.drawBitmap(original, shift, 0f, paint)
                paint.alpha = 255
            }
            "mirror" -> {
                canvas.drawBitmap(original, 0f, 0f, paint)
                val half = max(2, w / 2)
                val left = Bitmap.createBitmap(original, 0, 0, half, h)
                val matrix = Matrix().apply { preScale(-1f, 1f) }
                val flipped = Bitmap.createBitmap(
                    left, 0, 0, half, h, matrix, true
                )
                paint.alpha = (s * 255).roundToInt().coerceIn(0, 255)
                canvas.drawBitmap(
                    flipped, (w - half).toFloat(), 0f, paint
                )
                paint.alpha = 255
                if (left !== original) left.recycle()
                if (flipped !== left) flipped.recycle()
            }
            "split" -> {
                canvas.drawBitmap(original, 0f, 0f, paint)
                val half = max(2, w / 2)
                paint.alpha = (s * 255).roundToInt().coerceIn(0, 255)
                canvas.drawBitmap(
                    original, null,
                    RectF(0f, 0f, half.toFloat(), h.toFloat()), paint
                )
                canvas.drawBitmap(
                    original, null,
                    RectF(half.toFloat(), 0f, (half * 2).toFloat(),
                        h.toFloat()),
                    paint
                )
                paint.alpha = 255
            }
            "wave" -> {
                // شبكة Canvas بإزاحة جيبية صيغة التصدير نفسها:
                // عيّنة المصدر عند X+amp*sin(Y/24+2πt) تعني
                // رسم نقطة الشبكة عند X-amp*sin(...)
                val cols = 24
                val rows = 32
                val verts = FloatArray((cols + 1) * (rows + 1) * 2)
                val amp = MotionMath.waveAmpPx(clip, h).toFloat()
                val t = offsetMs / 1000.0
                var i = 0
                for (r in 0..rows) {
                    val y = h.toFloat() * r / rows
                    val disp = amp * kotlin.math.sin(
                        y / 24.0 + 2.0 * Math.PI * t
                    ).toFloat()
                    for (c in 0..cols) {
                        val x = w.toFloat() * c / cols
                        verts[i++] = x - disp
                        verts[i++] = y
                    }
                }
                // الأصل تحت الشبكة: حواف الموجة لا تظهر سوداء
                canvas.drawBitmap(original, 0f, 0f, paint)
                canvas.drawBitmapMesh(original, cols, rows, verts, 0,
                    null, 0, paint)
            }
            else -> canvas.drawBitmap(original, 0f, 0f, paint)
        }
        return out
    }
}
