package com.tharunbirla.librecuts.studio

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import com.airbnb.lottie.LottieComposition
import com.airbnb.lottie.LottieCompositionFactory
import com.airbnb.lottie.LottieDrawable
import java.io.File
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * ملصقات متحركة Lottie (7.2 مرحلة إثبات): 15 ملف JSON من
 * Free Icons في LottieFiles، كل ملف <200KB وبرخصة
 * LottieFiles Simple License موثقة لكل ملف في
 * assets/lottie/LICENSES.md. المعاينة ترندر إطار Lottie
 * الحالي فوق الفيديو، والتصدير يرندر تسلسل PNG بمعدل 15fps
 * لدورة كاملة يركّبه FFmpeg بحلقة فوق المشروع.
 */
object LottieCatalog {

    data class LottieDef(
        val id: String, val name: String, val file: String,
        val width: Int, val height: Int
    ) {
        val aspect: Float get() =
            if (height > 0) width.toFloat() / height else 1f
    }

    // تُملأ من جدول الرخص الموثق (15 ملفاً)
    val ITEMS: List<LottieDef> = listOf(
        LottieDef("heart-like", "قلب", "heart-like.json", 512, 512),
        LottieDef("gold-star", "نجمة ذهبية", "gold-star.json", 400, 400),
        LottieDef("fire-icon", "نار", "fire-icon.json", 500, 500),
        LottieDef("thumbs-up-animation", "إعجاب", "thumbs-up-animation.json", 800, 600),
        LottieDef("confetti", "قصاصات احتفال", "confetti.json", 512, 512),
        LottieDef("music-animation", "موسيقى", "music-animation.json", 1920, 1080),
        LottieDef("laughing-emoji", "ضحك", "laughing-emoji.json", 1080, 1080),
        LottieDef("applause", "تصفيق", "applause.json", 379, 291),
        LottieDef("camera-icon", "كاميرا", "camera-icon.json", 512, 512),
        LottieDef("lightning-bolt", "برق", "lightning-bolt.json", 512, 512),
        LottieDef("king-gold-crown", "تاج", "king-gold-crown.json", 140, 73),
        LottieDef("flying-balloon", "بالون", "flying-balloon.json", 411, 181),
        LottieDef("pointing-arrow", "سهم", "pointing-arrow.json", 114, 171),
        LottieDef("notification-bell", "جرس", "notification-bell.json", 624, 663),
        LottieDef("gift-box", "هدية", "gift-box.json", 500, 500)
    )

    fun byId(id: String?): LottieDef? =
        ITEMS.firstOrNull { it.id == id }

    // 7.2.1 تخفيف: كل التركيبات الـ15 مخزنة (JSON الكلي
    // 244KB) ومصغرات البطاقات مخزنة — قبلها تركيبة واحدة
    // تُطرد بكل ملصق آخر، فكل إعادة بناء لوحة تحلّل وترندر
    // 15 JSON متزامناً على الخيط الرئيسي.
    private val compCache = HashMap<String, LottieComposition?>()
    private val thumbCache = HashMap<String, Bitmap?>()

    fun composition(context: Context, id: String): LottieComposition? {
        val def = byId(id) ?: return null
        synchronized(this) {
            if (compCache.containsKey(id)) return compCache[id]
            val comp = try {
                val json = context.assets.open("lottie/${def.file}")
                    .bufferedReader().readText()
                LottieCompositionFactory.fromJsonStringSync(json, def.id)
                    .value
            } catch (e: Exception) {
                null
            }
            compCache[id] = comp
            return comp
        }
    }

    /** مصغرة بطاقة مخزنة (رندر مرة واحدة في عمر العملية). */
    fun thumbnail(context: Context, id: String): Bitmap? {
        synchronized(this) {
            if (thumbCache.containsKey(id)) return thumbCache[id]
            val bmp = renderFrame(context, id, 0.25f, 144)
            thumbCache[id] = bmp
            return bmp
        }
    }

    /** مدة دورة واحدة بالملي ثانية (0 عند الفشل). */
    fun durationMs(context: Context, id: String): Long =
        composition(context, id)?.duration?.toLong() ?: 0L

    /** رندر إطار عند تقدم 0..1 إلى Bitmap شفافة. */
    fun renderFrame(
        context: Context, id: String, progress: Float,
        widthPx: Int
    ): Bitmap? {
        val def = byId(id) ?: return null
        val comp = composition(context, id) ?: return null
        val w = widthPx.coerceIn(16, 1024)
        val h = max(16, (w / def.aspect).roundToInt().coerceAtMost(1024))
        return try {
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val drawable = LottieDrawable()
            drawable.composition = comp
            drawable.setBounds(0, 0, w, h)
            drawable.progress = progress.coerceIn(0f, 1f)
            drawable.draw(Canvas(bmp))
            bmp
        } catch (e: Exception) {
            null
        }
    }

    const val EXPORT_FPS = 15

    /**
     * رندر دورة كاملة تسلسل PNG للتصدير؛ يعيد نمط المسار
     * frame_%04d.png أو null عند الفشل (لا ادعاء نجاح كاذب).
     */
    fun renderSequence(
        context: Context, item: OverlayItem, dir: File, index: Int,
        shouldContinue: () -> Boolean = { true }
    ): Pair<String, Pair<Int, Int>>? {
        val def = byId(item.stickerId) ?: return null
        val comp = composition(context, def.id) ?: return null
        val durationSec = (comp.duration / 1000f).coerceIn(0.2f, 10f)
        val frames = max(2, (durationSec * EXPORT_FPS).roundToInt())
        val seqDir = File(dir, "lottie_$index")
        seqDir.mkdirs()
        val w = 512
        val h = max(16, (w / def.aspect).roundToInt().coerceAtMost(1024))
        return try {
            val drawable = LottieDrawable()
            drawable.composition = comp
            drawable.setBounds(0, 0, w, h)
            for (f in 0 until frames) {
                if (!shouldContinue()) return null
                val bmp = Bitmap.createBitmap(
                    w, h, Bitmap.Config.ARGB_8888)
                drawable.progress = f.toFloat() / frames
                drawable.draw(Canvas(bmp))
                val file = File(
                    seqDir, "frame_%04d.png".format(f))
                java.io.FileOutputStream(file).use { out ->
                    bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
                }
                bmp.recycle()
                if (!file.isFile || file.length() == 0L) return null
            }
            File(seqDir, "frame_%04d.png").absolutePath to (w to h)
        } catch (e: Exception) {
            null
        }
    }
}
