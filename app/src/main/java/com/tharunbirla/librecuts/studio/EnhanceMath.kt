package com.tharunbirla.librecuts.studio

import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * حساب تحسين المقطع (2.4): تثبيت اهتزاز vidstab بمرحلتين
 * (موجود في ffmpeg-kit-full-gpl المضمّن، تُحقق من مكتبته)
 * مع بديل deshake معلن إن تعذّر التحليل، إزالة ضوضاء صورة
 * hqdn3d أو nlmeans الأبطأ، حدة unsharp، إصلاح إضاءة histeq
 * خفيف (موازنة سطوع عامة لا تكرر منزلقات الفلاتر اليدوية)،
 * إزالة ضوضاء صوت afftdn، وتطبيع مستوى dynaudnorm الديناميكي
 * أو loudnorm بمرور واحد. كلها تصدير فقط: المعاينة الحية لا
 * تطبقها، واللوحة تعلن ذلك مع زر معاينة نتيجة قصيرة مرسومة
 * بنفس سلسلة التصدير. قوة 0 = مطفأ فلا فلتر أصلاً.
 */
object EnhanceMath {

    private fun f(v: Double): String =
        String.format(Locale.US, "%.3f", v)

    private fun sec(ms: Long): String =
        String.format(Locale.US, "%.4f", ms / 1000.0)

    fun enhanceOf(clip: VideoClip): ClipEnhance =
        clip.enhance ?: ClipEnhance()

    /** فارغ كلياً (قوى مضبوطة قبل الاختيار تبقى محفوظة). */
    fun isEmpty(e: ClipEnhance): Boolean =
        e.stabilize <= 0.001f && e.denoise <= 0.001f &&
            e.sharpen <= 0.001f && e.lightFix <= 0.001f &&
            e.audioDenoise <= 0.001f && e.loudnessMode == "none" &&
            e.denoiseMode == "hqdn3d" &&
            kotlin.math.abs(e.loudness - 0.5f) <= 0.001f

    /** أي أثر فعلي في التصدير (شارة الخط الزمني). */
    fun isActive(clip: VideoClip): Boolean {
        val e = clip.enhance ?: return false
        return (e.stabilize > 0.001f && !clip.isImage &&
            !ClipMath.isFreeze(clip)) ||
            e.denoise > 0.001f || e.sharpen > 0.001f ||
            e.lightFix > 0.001f ||
            (e.audioDenoise > 0.001f && clip.hasAudio &&
                !clip.isImage && !ClipMath.isFreeze(clip)) ||
            (e.loudnessMode != "none" && clip.hasAudio &&
                !clip.isImage && !ClipMath.isFreeze(clip))
    }

    fun needsStabilize(clip: VideoClip): Boolean =
        (clip.enhance?.stabilize ?: 0f) > 0.001f &&
            !clip.isImage && !ClipMath.isFreeze(clip)

    // ---------- خرائط القوة (مختبرة عند الحدود) ----------

    /** نعومة vidstab بالإطارات: 5..30. */
    fun smoothingFrames(strength: Float): Int =
        (5 + 25 * strength.coerceIn(0f, 1f)).roundToInt()

    /** تكبير إضافي % فوق التكبير التلقائي مخفي الحواف: 2..10. */
    fun extraZoomPct(strength: Float): Int =
        (2 + 8 * strength.coerceIn(0f, 1f)).roundToInt()

    /** اهتزاز متوقع vidstabdetect: 3..10. */
    fun shakiness(strength: Float): Int =
        (3 + 7 * strength.coerceIn(0f, 1f)).roundToInt()

    /** afftdn nr: 4..24dB. */
    fun audioNr(strength: Float): Int =
        (4 + 20 * strength.coerceIn(0f, 1f)).roundToInt()

    /**
     * نصف قطر بحث deshake البديل: FFmpeg 8 يرفض rx إن لم يكن
     * مضاعفاً لـ16، فالقوة تُقرَّب لأقرب قيمة صالحة 16/32/48/64
     * (كانت 3% تولّد rx=17 فيفشل التصدير كله عند غياب vidstab).
     */
    fun deshakeRadius(strength: Float): Int =
        (16 * (1 + (3 * strength.coerceIn(0f, 1f)).roundToInt()))
            .coerceIn(16, 64)

    /** هدف loudnorm بـLUFS: ‎-23..-14. */
    fun loudnormTarget(strength: Float): Int =
        (-23 + 9 * strength.coerceIn(0f, 1f)).roundToInt()

    // ---------- سلاسل الفلاتر ----------

    private fun escapePath(path: String): String =
        path.replace("\\", "/").replace("'", "'\\''")
            .replace(":", "\\:")

    /**
     * قبل الإطار/القصّ المكاني: التثبيت على هندسة المصدر ثم
     * إزالة ضوضاء الصورة (قبل التصغير أرخص وأنظف) ثم إصلاح
     * الإضاءة على محتوى المصدر وحده لا على هوامش الإطار.
     * [stabilizePath] ملف تحويلات vidstab من مرحلة التحليل؛
     * null = تعذّر التحليل فيُستخدم deshake (يُعلن للمستخدم).
     */
    fun preFilters(clip: VideoClip, stabilizePath: String?): String {
        val e = clip.enhance ?: return ""
        val parts = mutableListOf<String>()
        if (needsStabilize(clip)) {
            val s = e.stabilize
            if (!stabilizePath.isNullOrEmpty()) {
                parts += "vidstabtransform=input=" +
                    "'${escapePath(stabilizePath)}'" +
                    ":smoothing=${smoothingFrames(s)}" +
                    ":optzoom=1:zoom=${extraZoomPct(s)}" +
                    ":interpol=bilinear:crop=black:relative=1"
            } else {
                // deshake: بحث أوسع مع القوة، وحواف سوداء قد
                // تظهر (معلن) لأنه بلا تكبير تعويضي
                val rx = deshakeRadius(s)
                parts += "deshake=rx=$rx:ry=$rx"
            }
        }
        if (e.denoise > 0.001f) {
            val s = e.denoise.toDouble()
            parts += if (e.denoiseMode == "nlmeans") {
                // قوة nlmeans الافتراضية 1؛ نطاقنا 0.6..6
                "nlmeans=s=${f(0.6 + 5.4 * s)}:p=5:r=9"
            } else {
                val luma = 1.0 + 9.0 * s
                "hqdn3d=${f(luma)}:${f(luma * 0.75)}:" +
                    "${f(2.0 + 8.0 * s)}:${f(1.5 + 6.0 * s)}"
            }
        }
        if (e.lightFix > 0.001f) {
            // histeq خفيف بسقف قوة 0.35 حتى لا يقلب الألوان،
            // وهو موازنة عامة مختلفة عن سطوع/تباين الفلاتر
            parts += "histeq=strength=" +
                f(0.35 * e.lightFix.toDouble()) +
                ":intensity=0.5:antibanding=weak"
        }
        return parts.joinToString(",")
    }

    /**
     * بعد الإطار والتصغير لأبعاد العمل: الحدة أخيراً (حدة
     * قبل التصغير تضيع، وبعد إزالة الضوضاء حتى لا تُبرزها).
     */
    fun postFilters(clip: VideoClip): String {
        val e = clip.enhance ?: return ""
        val parts = mutableListOf<String>()
        if (e.sharpen > 0.001f) {
            val amount = 0.3 + 1.7 * e.sharpen.toDouble()
            parts += "unsharp=5:5:${f(amount)}:5:5:0"
        }
        return parts.joinToString(",")
    }

    /**
     * صوت المقطع: afftdn ثم التطبيع (قبل مستوى المقطع
     * والتلاشي وخفض الموسيقى في السلسلة الأصلية العامة).
     * loudnorm بمرور واحد ديناميكي يرفع العيّنة داخلياً
     * فيُعاد أخذها 44.1kHz بعده؛ dynaudnorm أخف وأسرع
     * ويعمل لحظياً بلا قياس مسبق.
     */
    fun audioFilters(clip: VideoClip): String {
        val e = clip.enhance ?: return ""
        val parts = mutableListOf<String>()
        if (e.audioDenoise > 0.001f) {
            parts += "afftdn=nr=${audioNr(e.audioDenoise)}:nf=-25"
        }
        when (e.loudnessMode) {
            "dynaudnorm" -> {
                val peak = 0.70 + 0.28 * e.loudness.toDouble()
                val maxGain = 3.0 + 9.0 * e.loudness.toDouble()
                parts += "dynaudnorm=f=150:g=15:p=${f(peak)}" +
                    ":m=${f(maxGain)}:s=5"
            }
            "loudnorm" -> {
                parts += "loudnorm=I=${loudnormTarget(e.loudness)}" +
                    ":TP=-1.5:LRA=11,aresample=44100"
            }
        }
        return parts.joinToString(",")
    }

    /**
     * أمر مرحلة تحليل vidstab لمقطع: نفس قصّ المصدر في
     * سلسلة التصدير حرفياً حتى يتطابق عدد الإطارات مع
     * vidstabtransform، وبلا صوت وبمخرج null.
     */
    fun detectArgs(
        clip: VideoClip, inputPath: String, transformsPath: String
    ): List<String> {
        val segStart = clip.trimStartMs
        val segEnd = segStart + ClipMath.sourceLenMs(clip)
        val e = enhanceOf(clip)
        return listOf(
            "ffmpeg", "-y", "-i", inputPath,
            "-vf", "trim=start=${sec(segStart)}:end=${sec(segEnd)}," +
                "setpts=PTS-STARTPTS," +
                "vidstabdetect=shakiness=${shakiness(e.stabilize)}" +
                ":accuracy=15:result='${escapePath(transformsPath)}'",
            "-an", "-f", "null", "-"
        )
    }

    /**
     * نسخة مقطع لمعاينة نتيجة قصيرة (حتى 3 ثوانٍ من بدايته
     * على الخط الزمني) بنفس إطاره ولونه وحركته وتحسينه،
     * بلا انتقال. القصّ المصدر يُقاس بنسبة المدة تقريباً
     * عند سرعة/منحنى (معاينة لا تصدير).
     */
    fun previewClip(clip: VideoClip, maxMs: Long = 3000L): VideoClip {
        val copy = clip.copy(
            speedPoints = clip.speedPoints.map { it.copy() }
                .toMutableList(),
            color = clip.color?.copy(),
            transitionAfter = null,
            frame = clip.frame?.copy(),
            motion = clip.motion?.deepCopy(),
            enhance = clip.enhance?.copy()
        )
        if (!clip.isImage && !ClipMath.isFreeze(clip) &&
            clip.durationMs > maxMs
        ) {
            val srcLen = ClipMath.sourceLenMs(clip)
            val scaled = max(
                ClipMath.MIN_CLIP_MS,
                srcLen * maxMs / clip.durationMs
            )
            copy.trimEndMs = copy.trimStartMs + scaled
            // كي فريم بعد نافذة المعاينة تُقصّ لحدودها عند
            // التطبيع في مشروع المعاينة المؤقت
        }
        if (ClipMath.isFreeze(clip) && clip.durationMs > maxMs) {
            copy.freezeDurationMs = maxMs
        }
        if (clip.isImage && clip.durationMs > maxMs) {
            copy.sourceDurationMs = maxMs
            copy.trimStartMs = 0L
            copy.trimEndMs = maxMs
        }
        return copy
    }
}
