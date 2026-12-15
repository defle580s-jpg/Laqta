package com.tharunbirla.librecuts.studio

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * حساب إطار المشروع والمقطع (2.1، نقي قابل لاختبار وحدة):
 * نسبة إطار المشروع، أبعاد الإخراج التي تتبعها، ملاءمة كل
 * مقطع داخل الإطار بعد قصّه وتدويره وقلبه وتقويمه، وخلفية
 * الهوامش. نفس الأرقام تخدم شييدر معاينة الفيديو ورسم معاينة
 * الصورة وأوامر FFmpeg في التصدير حتى لا تختلف المعاينة عن
 * الناتج. ترتيب التحويل: قصّ نسبي ← تدوير ربعي باتجاه عقارب
 * الساعة ← قلب ← تقويم بزاوية صغيرة مع تكبير تعويضي حتى لا
 * تظهر زوايا فارغة ← ملاءمة داخل الإطار.
 */
object FrameMath {

    data class Aspect(val id: String, val label: String, val rw: Int, val rh: Int)

    val ASPECTS = listOf(
        Aspect("original", "أصلية", 0, 0),
        Aspect("9:16", "9:16", 9, 16),
        Aspect("16:9", "16:9", 16, 9),
        Aspect("1:1", "1:1", 1, 1),
        Aspect("4:5", "4:5", 4, 5),
        Aspect("3:4", "3:4", 3, 4),
        Aspect("21:9", "21:9", 21, 9)
    )

    fun aspectById(id: String?): Aspect =
        ASPECTS.firstOrNull { it.id == id } ?: ASPECTS[0]

    fun frameOf(clip: VideoClip): ClipFrame = clip.frame?.copy() ?: ClipFrame()

    /**
     * أبعاد إطار الإخراج: الأصلية من أول مقطع معروف الأبعاد كما
     * قبل 2.1 حرفياً، ونسبة مختارة تُبقي الضلع القصير للمصدر
     * (1080p أفقي ← 1080×1920 عمودياً، و720×1280 عمودي ←
     * 1280×720 أفقياً) بسقف 3840 لأكبر بعد. دقة التصدير 2.0
     * تصغّر من هذه الأبعاد بسقف ضلعها القصير فتتبع النسبة.
     */
    fun outputSize(project: StudioProject): Pair<Int, Int> {
        val first = project.clips.firstOrNull { it.width > 0 && it.height > 0 }
        var w = if (first != null) even(first.width) else 1280
        var h = if (first != null) even(first.height) else 720
        val maxDim = max(w, h)
        if (maxDim > 3840) {
            val scale = 3840.0 / maxDim
            w = even((w * scale).toInt().coerceAtLeast(2))
            h = even((h * scale).toInt().coerceAtLeast(2))
        }
        val aspect = aspectById(project.aspect)
        if (aspect.rw == 0) return w to h
        // مصدر شديد الضيق (نسبة >4:1، شريط 3840×4 مثلاً): أساس
        // الضلع القصير وحده كان ينهار بالإخراج إلى 4×8 عديم
        // الفائدة. أرضية ربع الضلع الطويل لا تمسّ أي مصدر عادي
        // (حتى 4:1) وتبقي الإطار قابلاً للاستعمال
        val short = max(min(w, h), (max(w, h) + 3) / 4)
        var ow: Int
        var oh: Int
        if (aspect.rw >= aspect.rh) {
            oh = short
            ow = even((short.toDouble() * aspect.rw / aspect.rh).roundToInt())
        } else {
            ow = short
            oh = even((short.toDouble() * aspect.rh / aspect.rw).roundToInt())
        }
        val outMax = max(ow, oh)
        if (outMax > 3840) {
            val scale = 3840.0 / outMax
            ow = even((ow * scale).toInt().coerceAtLeast(2))
            oh = even((oh * scale).toInt().coerceAtLeast(2))
        }
        return ow to oh
    }

    /**
     * إطار مقطع محلول على إخراج [outW]×[outH]: قيم مقصوصة آمنة
     * حتى بلا normalize، ومستطيل المحتوى بالبكسل (قد يتجاوز
     * الإطار في التعبئة فيُقصّ من المنتصف)، وأبعاد عمل وسيطة
     * بسقف حتى لا يصنع قصّ متطرف النسبة إطاراً وسيطاً عملاقاً
     * في FFmpeg (يُصغّر بنفس النسبة ثم يُقصّ ويُكبّر للإخراج).
     */
    data class Effective(
        val fit: String,
        val bg: String,
        val bgColor: Int,
        val cropLeft: Float,
        val cropTop: Float,
        val cropRight: Float,
        val cropBottom: Float,
        val rotation90: Int,
        val flipH: Boolean,
        val flipV: Boolean,
        val straightenDeg: Float,
        /** نسبة عرض/ارتفاع المحتوى بعد القص والتدوير الربعي. */
        val srcAspect: Double,
        val contentW: Int,
        val contentH: Int,
        val contentX: Int,
        val contentY: Int,
        val workW: Int,
        val workH: Int,
        /** معامل تصغير أبعاد العمل عن المحتوى (1 عادة). */
        val workScale: Double,
        /** تكبير تعويضي قبل التقويم حتى لا تظهر زوايا فارغة. */
        val straightenScale: Double,
        /** الهوامش ظاهرة فعلاً (احتواء بنسبة مختلفة عن الإطار). */
        val bgVisible: Boolean,
        /** الافتراضي القديم: احتواء أسود بلا أي تحويل. */
        val isDefault: Boolean,
        /** المحتوى يملأ الإطار تماماً بلا تحويل ولا هوامش. */
        val isIdentity: Boolean
    ) {
        val hasCrop: Boolean
            get() = cropLeft > 0.0005f || cropTop > 0.0005f ||
                cropRight > 0.0005f || cropBottom > 0.0005f
        val hasTransform: Boolean
            get() = hasCrop || rotation90 != 0 || flipH || flipV ||
                abs(straightenDeg) > 0.01f
    }

    fun effective(clip: VideoClip, outW: Int, outH: Int): Effective {
        val f = frameOf(clip)
        val fit = if (f.fit in FITS) f.fit else "contain"
        val bg = if (f.bg in BGS) f.bg else "black"
        var cl = sane(f.cropLeft).coerceIn(0f, 0.85f)
        var cr = sane(f.cropRight).coerceIn(0f, 0.85f)
        var ct = sane(f.cropTop).coerceIn(0f, 0.85f)
        var cb = sane(f.cropBottom).coerceIn(0f, 0.85f)
        if (cl + cr > 0.9f) {
            val s = 0.9f / (cl + cr); cl *= s; cr *= s
        }
        if (ct + cb > 0.9f) {
            val s = 0.9f / (ct + cb); ct *= s; cb *= s
        }
        val rotation = ((f.rotation90 % 4) + 4) % 4
        val straighten = sane(f.straightenDeg).coerceIn(-15f, 15f)
        val bgColor = (if (f.bgColor == 0) 0xFF23232D.toInt() else f.bgColor) or
            0xFF000000.toInt()

        // أبعاد مصدر مجهولة (فحص فاشل): افتراض نسبة الإخراج
        // حتى لا تنهار الملاءمة، والتصدير يستخدم iw/ih فعلياً
        val srcW = if (clip.width > 0) clip.width.toDouble() else outW.toDouble()
        val srcH = if (clip.height > 0) clip.height.toDouble() else outH.toDouble()
        var croppedW = srcW * (1.0 - cl - cr)
        var croppedH = srcH * (1.0 - ct - cb)
        if (rotation % 2 == 1) {
            val t = croppedW; croppedW = croppedH; croppedH = t
        }
        // سقف واسع: قصّ 90% من ارتفاع 21:9 يعطي نسبة 23 فكان
        // سقف 20 يمدّ المحتوى عمودياً بصمت خلاف الاحتواء
        val srcAspect = (croppedW / max(1.0, croppedH)).coerceIn(0.01, 100.0)
        val outAspect = outW.toDouble() / max(1, outH)

        var contentW: Int
        var contentH: Int
        when (fit) {
            "stretch" -> {
                contentW = outW; contentH = outH
            }
            "fill" -> {
                if (srcAspect > outAspect) {
                    contentH = outH
                    contentW = even((outH * srcAspect).roundToInt())
                } else {
                    contentW = outW
                    contentH = even((outW / srcAspect).roundToInt())
                }
            }
            else -> { // contain
                if (srcAspect > outAspect) {
                    contentW = outW
                    contentH = even((outW / srcAspect).roundToInt())
                } else {
                    contentH = outH
                    contentW = even((outH * srcAspect).roundToInt())
                }
                contentW = min(contentW, outW)
                contentH = min(contentH, outH)
            }
        }
        contentW = max(2, contentW)
        contentH = max(2, contentH)
        val contentX = (outW - contentW) / 2
        val contentY = (outH - contentH) / 2

        // سقف أبعاد العمل: تعبئة قصّ شديد النسبة (21:1 داخل
        // 9:16) كانت إطاراً وسيطاً بعرض عشرات الآلاف ينهار
        // ذاكرةً في FFmpeg والشييدر لا يحتاجه أصلاً
        // سقف أكبر بعد فقط: سقف نسبة للإخراج كان يصغّر تعبئة
        // عادية (16:9 داخل 9:16) ثم يكبّرها فيخسر حدة بلا سبب،
        // وبعدا المحتوى في التعبئة ≥ الإخراج فقصّ العمل المصغّر
        // بنفس المعامل يبقى داخل أبعاد العمل دائماً
        val workScale = min(1.0, 4096.0 / max(contentW, contentH))
        val workW = max(2, even((contentW * workScale).roundToInt()))
        val workH = max(2, even((contentH * workScale).roundToInt()))

        val theta = Math.toRadians(abs(straighten.toDouble()))
        // بلا سقف: سقف 1.6 كان يترك زوايا فارغة عند تقويم
        // محتوى أعرض من ~2.45:1 بزاوية 15° خلاف وعد اللوحة.
        // التصدير يصغّر الأساس قبل التكبير حتى لا يتضخم وسيطه
        val straightenScale = if (theta < 0.0001) 1.0 else
            cos(theta) + max(
                contentW.toDouble() / contentH,
                contentH.toDouble() / contentW
            ) * sin(theta)

        val isDefault = fit == "contain" && bg == "black" &&
            cl <= 0.0005f && ct <= 0.0005f && cr <= 0.0005f && cb <= 0.0005f &&
            rotation == 0 && !f.flipH && !f.flipV && abs(straighten) <= 0.01f
        return Effective(
            fit = fit, bg = bg, bgColor = bgColor,
            cropLeft = cl, cropTop = ct, cropRight = cr, cropBottom = cb,
            rotation90 = rotation, flipH = f.flipH, flipV = f.flipV,
            straightenDeg = straighten, srcAspect = srcAspect,
            contentW = contentW, contentH = contentH,
            contentX = contentX, contentY = contentY,
            workW = workW, workH = workH, workScale = workScale,
            straightenScale = straightenScale,
            bgVisible = contentW < outW || contentH < outH,
            isDefault = isDefault,
            isIdentity = isDefault && contentW == outW && contentH == outH
        )
    }

    /** لون خلفية صلب محلول (أسود/أبيض/مختار) ARGB. */
    fun solidColor(eff: Effective): Int = when (eff.bg) {
        "white" -> 0xFFFFFFFF.toInt()
        "color", "gradient" -> eff.bgColor
        else -> 0xFF000000.toInt()
    }

    /** طرفا التدرج: مختار مفتّح في الأعلى إلى مغمّق في الأسفل. */
    fun gradientColors(bgColor: Int): Pair<Int, Int> =
        mix(bgColor, 0xFFFFFFFF.toInt(), 0.35f) to
            mix(bgColor, 0xFF000000.toInt(), 0.45f)

    fun mix(a: Int, b: Int, t: Float): Int {
        fun ch(shift: Int): Int {
            val av = (a ushr shift) and 0xFF
            val bv = (b ushr shift) and 0xFF
            return (av + (bv - av) * t).roundToInt().coerceIn(0, 255)
        }
        return (0xFF shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }

    /** لون بصيغة FFmpeg ‏0xRRGGBB. */
    fun hexColor(argb: Int): String =
        String.format("0x%06X", argb and 0xFFFFFF)

    /** توقيع إطار للذاكرة المؤقتة لمعاينة الصورة. */
    fun signature(project: StudioProject, clip: VideoClip): String {
        val f = frameOf(clip)
        // أبعاد الإخراج وأبعاد المقطع جزء من التوقيع: حذف/نقل
        // أول مقطع يغيّر نسبة «أصلية» فكانت صورة مؤطرة قديمة
        // تبقى معروضة بتوقيع لا يتغير
        val (outW, outH) = outputSize(project)
        return listOf(
            project.aspect ?: "original", outW.toString(), outH.toString(),
            clip.width.toString(), clip.height.toString(),
            f.fit, f.bg, f.bgColor.toString(),
            f.cropLeft.toString(), f.cropTop.toString(),
            f.cropRight.toString(), f.cropBottom.toString(),
            f.rotation90.toString(), f.flipH.toString(), f.flipV.toString(),
            f.straightenDeg.toString()
        ).joinToString("|")
    }

    /**
     * معاملات شييدر المعاينة لمقطع داخل إطار المشروع. المستطيلات
     * كسور من الإخراج (قد تتجاوزه في التعبئة)، وخلفية التمويه
     * مستطيل تعبئة مستقل حتى تُشتق من المقطع نفسه ممدداً
     * ومقصوصاً من المنتصف كما في التصدير.
     */
    data class PreviewParams(
        val active: Boolean = false,
        val outW: Int = 16,
        val outH: Int = 9,
        val rectX: Float = 0f,
        val rectY: Float = 0f,
        val rectW: Float = 1f,
        val rectH: Float = 1f,
        val fillX: Float = 0f,
        val fillY: Float = 0f,
        val fillW: Float = 1f,
        val fillH: Float = 1f,
        /** 0 صلب، 1 تمويه من المقطع، 2 تدرج. */
        val bgMode: Int = 0,
        val solidColor: Int = 0xFF000000.toInt(),
        val gradientTop: Int = 0xFF000000.toInt(),
        val gradientBottom: Int = 0xFF000000.toInt(),
        val cropLeft: Float = 0f,
        val cropTop: Float = 0f,
        val cropRight: Float = 0f,
        val cropBottom: Float = 0f,
        val rotation90: Int = 0,
        val flipH: Boolean = false,
        val flipV: Boolean = false,
        val straightenRad: Float = 0f,
        val straightenScale: Float = 1f,
        /** نسبة عرض/ارتفاع مستطيل المحتوى لتصحيح زاوية التقويم. */
        val rectAspect: Float = 1f
    )

    fun previewParams(project: StudioProject, clip: VideoClip?): PreviewParams {
        val (outW, outH) = outputSize(project)
        if (clip == null) return PreviewParams(outW = outW, outH = outH)
        val eff = effective(clip, outW, outH)
        // مستطيل تعبئة لخلفية التمويه بغض النظر عن الملاءمة
        val outAspect = outW.toDouble() / max(1, outH)
        val fillW: Int
        val fillH: Int
        if (eff.srcAspect > outAspect) {
            fillH = outH
            fillW = even((outH * eff.srcAspect).roundToInt())
        } else {
            fillW = outW
            fillH = even((outW / eff.srcAspect).roundToInt())
        }
        val (gTop, gBottom) = gradientColors(eff.bgColor)
        return PreviewParams(
            active = !eff.isIdentity,
            outW = outW, outH = outH,
            rectX = eff.contentX.toFloat() / outW,
            rectY = eff.contentY.toFloat() / outH,
            rectW = eff.contentW.toFloat() / outW,
            rectH = eff.contentH.toFloat() / outH,
            fillX = (outW - fillW) / 2f / outW,
            fillY = (outH - fillH) / 2f / outH,
            fillW = fillW.toFloat() / outW,
            fillH = fillH.toFloat() / outH,
            bgMode = when (eff.bg) {
                "blur" -> 1
                "gradient" -> 2
                else -> 0
            },
            solidColor = solidColor(eff),
            gradientTop = gTop, gradientBottom = gBottom,
            cropLeft = eff.cropLeft, cropTop = eff.cropTop,
            cropRight = eff.cropRight, cropBottom = eff.cropBottom,
            rotation90 = eff.rotation90,
            flipH = eff.flipH, flipV = eff.flipV,
            straightenRad = Math.toRadians(eff.straightenDeg.toDouble()).toFloat(),
            straightenScale = eff.straightenScale.toFloat(),
            rectAspect = eff.contentW.toFloat() / max(1, eff.contentH)
        )
    }

    private fun sane(v: Float): Float = if (v.isFinite()) v else 0f

    private fun even(v: Int): Int = max(2, (v + 1) / 2 * 2)

    private val FITS = setOf("contain", "fill", "stretch")
    private val BGS = setOf("black", "white", "color", "blur", "gradient")
}

/** عمليات إطار نقية: تطبيق على مقاطع/الكل وإعادة تعيين، والقفل يُحترم. */
object FrameOps {

    fun frameOf(clip: VideoClip): ClipFrame = FrameMath.frameOf(clip)

    /** تطبيق [frame] على مقاطع [targetIds] غير المقفلة؛ يعيد عدد المتغيرة. */
    fun applyTo(
        project: StudioProject, frame: ClipFrame, targetIds: Collection<String>
    ): Int {
        var changed = 0
        val targets = targetIds.toSet()
        project.clips.forEach { clip ->
            if (clip.id in targets && !clip.locked) {
                clip.frame = frame.copy()
                changed++
            }
        }
        if (changed > 0) project.normalize()
        return changed
    }

    /** تطبيق إطار المقطع المصدر على كل المقاطع غير المقفلة. */
    fun applyToAll(project: StudioProject, sourceClipId: String): Int {
        val source = project.clipById(sourceClipId) ?: return 0
        return applyTo(project, frameOf(source), project.clips.map { it.id })
    }

    /** إعادة تعيين إطار مقاطع غير مقفلة للافتراضي (احتواء أسود). */
    fun reset(project: StudioProject, targetIds: Collection<String>): Int {
        var changed = 0
        val targets = targetIds.toSet()
        project.clips.forEach { clip ->
            if (clip.id in targets && !clip.locked) {
                clip.frame = null
                changed++
            }
        }
        if (changed > 0) project.normalize()
        return changed
    }
}
