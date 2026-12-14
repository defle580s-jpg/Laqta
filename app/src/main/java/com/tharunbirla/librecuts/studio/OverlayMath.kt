package com.tharunbirla.librecuts.studio

import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * حسابات التراكب النقية (بلا أندرويد) — مصدر الحقيقة الواحد
 * للمعاينة والتصدير (1.9): وضع الكتلة (موضع/حجم/دوران/شفافية)
 * عند أي زمن = أساس أو استيفاء كي فريم خطي ثم حركة دخول/خروج
 * بتخفيف smoothstep (نفس أسماء وصيغ حركة النص)، وهندسة القصّ
 * والقناع والكروما والمزج، وتعبيرات FFmpeg المبنية من نفس الصيغ.
 */
object OverlayMath {

    const val MIN_OVERLAY_MS = 200L

    /** وضع تراكب لحظي: مركز كسوراً من الإطار، scale مضاعف الحجم. */
    data class Pose(
        val xFrac: Float,
        val yFrac: Float,
        val scale: Float,
        val rotationDeg: Float,
        val opacity: Float
    )

    enum class Channel { X, Y, SCALE, ROTATION, OPACITY }

    // ---------- الملصقات المرسومة داخل التطبيق ----------
    /** ملصق: [aspect] العرض/الارتفاع الطبيعي لشكله. */
    data class StickerDef(
        val id: String,
        val name: String,
        val category: String,
        val aspect: Float = 1f
    )

    val STICKERS: List<StickerDef> = listOf(
        // أشكال
        StickerDef("circle", "دائرة", "أشكال"),
        StickerDef("ring", "حلقة", "أشكال"),
        StickerDef("square", "مربع", "أشكال"),
        StickerDef("rounded_square", "مربع مدوّر", "أشكال"),
        StickerDef("triangle", "مثلث", "أشكال"),
        StickerDef("diamond", "معيّن", "أشكال"),
        StickerDef("pentagon", "خماسي", "أشكال"),
        StickerDef("hexagon", "سداسي", "أشكال"),
        StickerDef("half_circle", "نصف دائرة", "أشكال", 2f),
        // أسهم
        StickerDef("arrow_right", "سهم لليمين", "أسهم", 1.8f),
        StickerDef("arrow_left", "سهم لليسار", "أسهم", 1.8f),
        StickerDef("arrow_up", "سهم للأعلى", "أسهم", 0.62f),
        StickerDef("arrow_down", "سهم للأسفل", "أسهم", 0.62f),
        StickerDef("arrow_curve", "سهم منحني", "أسهم"),
        StickerDef("chevron", "زاوية توجيه", "أسهم", 1.4f),
        // قلوب ونجوم
        StickerDef("heart", "قلب", "قلوب ونجوم"),
        StickerDef("heart_outline", "قلب مفرّغ", "قلوب ونجوم"),
        StickerDef("star", "نجمة", "قلوب ونجوم"),
        StickerDef("sparkle", "لمعة", "قلوب ونجوم"),
        StickerDef("moon", "هلال", "قلوب ونجوم"),
        StickerDef("sun", "شمس", "قلوب ونجوم"),
        StickerDef("flower", "زهرة", "قلوب ونجوم"),
        // فقاعات كلام
        StickerDef("speech_rect", "فقاعة كلام", "فقاعات", 1.35f),
        StickerDef("speech_oval", "فقاعة بيضوية", "فقاعات", 1.35f),
        StickerDef("thought", "فقاعة تفكير", "فقاعات", 1.3f),
        StickerDef("burst", "فقاعة صراخ", "فقاعات"),
        // إطارات وخطوط
        StickerDef("frame_rect", "إطار مستطيل", "إطارات", 1.5f),
        StickerDef("frame_circle", "إطار دائري", "إطارات"),
        StickerDef("frame_corners", "إطار زوايا", "إطارات", 1.5f),
        StickerDef("ribbon", "شريط", "إطارات", 2.4f),
        StickerDef("line", "خط", "إطارات", 4f),
        StickerDef("zigzag", "خط متعرج", "إطارات", 2.6f),
        // علامات
        StickerDef("check", "علامة صح", "علامات"),
        StickerDef("cross", "علامة خطأ", "علامات"),
        StickerDef("plus", "زائد", "علامات"),
        StickerDef("exclaim", "تعجب", "علامات", 0.5f),
        StickerDef("question", "استفهام", "علامات", 0.7f)
    )

    fun stickerById(id: String?): StickerDef? =
        STICKERS.firstOrNull { it.id == id }

    val BLEND_MODES: List<Pair<String, String>> = listOf(
        "normal" to "عادي",
        "screen" to "شاشة",
        "multiply" to "ضرب",
        "addition" to "إضافة"
    )

    val MASK_TYPES: List<Pair<String, String>> = listOf(
        "none" to "بلا قناع",
        "rect" to "مستطيل",
        "circle" to "دائرة",
        "linear" to "خطي"
    )

    val ANIMS: List<Pair<String, String>> = listOf(
        "none" to "بلا حركة",
        "fade" to "تلاشٍ",
        "slide_up" to "صعود",
        "slide_down" to "نزول",
        "slide_left" to "لليسار",
        "slide_right" to "لليمين",
        "zoom" to "تكبير"
    )

    fun kindLabel(item: OverlayItem): String = when (item.kind) {
        "sticker" -> "ملصق"
        "image" -> "صورة"
        "video" -> "فيديو صورة داخل صورة"
        "gif" -> "صورة متحركة GIF"
        else -> "تراكب"
    }

    // ---------- الهندسة ----------
    /** نسبة أبعاد المصدر قبل القص (ملصق من شكله، وسائط من أبعادها). */
    fun sourceAspect(item: OverlayItem): Float {
        if (item.kind == "sticker") {
            return stickerById(item.stickerId)?.aspect ?: 1f
        }
        if (item.kind == "lottie") {
            return LottieCatalog.byId(item.stickerId)?.aspect ?: 1f
        }
        return if (item.width > 0 && item.height > 0) {
            item.width.toFloat() / item.height.toFloat()
        } else 16f / 9f
    }

    /** نسبة أبعاد الكتلة المعروضة بعد قصّ التراكب نفسه. */
    fun displayAspect(item: OverlayItem): Float {
        val keptW = (1f - item.cropLeft - item.cropRight).coerceAtLeast(0.05f)
        val keptH = (1f - item.cropTop - item.cropBottom).coerceAtLeast(0.05f)
        return sourceAspect(item) * keptW / keptH
    }

    /**
     * أبعاد الكتلة بالبكسل في إطار [outW]x[outH] عند معامل حجم
     * [poseScale]: العرض = scaleFrac × عرض الإخراج × المعامل.
     */
    fun displaySizePx(
        item: OverlayItem, outW: Int, outH: Int, poseScale: Float
    ): Pair<Float, Float> {
        val w = item.scaleFrac * outW * poseScale
        val h = w / displayAspect(item)
        return w to h
    }

    fun hasCrop(item: OverlayItem): Boolean =
        item.cropLeft > 0.001f || item.cropRight > 0.001f ||
            item.cropTop > 0.001f || item.cropBottom > 0.001f

    // ---------- الوضع والحركة ----------
    fun smooth(p: Float): Float {
        val x = p.coerceIn(0f, 1f)
        return x * x * (3f - 2f * x)
    }

    /** الوضع الأساسي (كي فريم أو قيم الكتلة) بلا حركة دخول/خروج. */
    fun basePoseAt(item: OverlayItem, offsetMs: Long): Pose {
        val kfs = item.keyframes.sortedBy { it.offsetMs }
        if (kfs.isEmpty()) {
            return Pose(
                item.xFrac, item.yFrac, 1f, item.rotationDeg, item.opacity
            )
        }
        if (offsetMs <= kfs.first().offsetMs) return poseOf(kfs.first())
        if (offsetMs >= kfs.last().offsetMs) return poseOf(kfs.last())
        for (i in 0 until kfs.lastIndex) {
            val a = kfs[i]
            val b = kfs[i + 1]
            if (offsetMs in a.offsetMs..b.offsetMs) {
                val span = (b.offsetMs - a.offsetMs).toFloat()
                val t = if (span > 0f) {
                    (offsetMs - a.offsetMs).toFloat() / span
                } else 1f
                return Pose(
                    lerp(a.xFrac, b.xFrac, t),
                    lerp(a.yFrac, b.yFrac, t),
                    lerp(a.scale, b.scale, t),
                    lerp(a.rotationDeg, b.rotationDeg, t),
                    lerp(a.opacity, b.opacity, t)
                )
            }
        }
        return poseOf(kfs.last())
    }

    private fun poseOf(kf: OverlayKeyframe) =
        Pose(kf.xFrac, kf.yFrac, kf.scale, kf.rotationDeg, kf.opacity)

    private fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t

    /** مدة حركة فعّالة لا تتجاوز مدة الكتلة (كما في النص). */
    fun effectiveAnimInMs(item: OverlayItem): Long =
        min(item.animInMs, item.durationMs).coerceAtLeast(0L)

    fun effectiveAnimOutMs(item: OverlayItem): Long =
        min(item.animOutMs, item.durationMs).coerceAtLeast(0L)

    /** الوضع الكامل عند زمن خط زمني، أو null خارج الكتلة. */
    fun poseAt(item: OverlayItem, timelineMs: Long): Pose? {
        val offset = timelineMs - item.startMs
        if (offset < 0L || offset >= item.durationMs) return null
        var pose = basePoseAt(item, offset)
        val animInMs = effectiveAnimInMs(item)
        if (item.animIn != "none" && animInMs > 0L && offset < animInMs) {
            val e = smooth(offset.toFloat() / animInMs.toFloat())
            pose = applyAnimIn(pose, item.animIn, e)
        }
        val animOutMs = effectiveAnimOutMs(item)
        val remaining = item.durationMs - offset
        if (item.animOut != "none" && animOutMs > 0L &&
            remaining < animOutMs
        ) {
            val e = smooth(1f - remaining.toFloat() / animOutMs.toFloat())
            pose = applyAnimOut(pose, item.animOut, e)
        }
        return pose.copy(opacity = pose.opacity.coerceIn(0f, 1f))
    }

    private fun applyAnimIn(pose: Pose, anim: String, e: Float): Pose =
        when (anim) {
            "fade" -> pose.copy(opacity = pose.opacity * e)
            "zoom" -> pose.copy(
                scale = pose.scale * (TextMath.ZOOM_MIN +
                    (1f - TextMath.ZOOM_MIN) * e),
                opacity = pose.opacity * e
            )
            "slide_up" -> pose.copy(
                yFrac = pose.yFrac + (1f - e) * TextMath.SLIDE_Y_FRAC
            )
            "slide_down" -> pose.copy(
                yFrac = pose.yFrac - (1f - e) * TextMath.SLIDE_Y_FRAC
            )
            "slide_left" -> pose.copy(
                xFrac = pose.xFrac + (1f - e) * TextMath.SLIDE_X_FRAC
            )
            "slide_right" -> pose.copy(
                xFrac = pose.xFrac - (1f - e) * TextMath.SLIDE_X_FRAC
            )
            else -> pose
        }

    private fun applyAnimOut(pose: Pose, anim: String, e: Float): Pose =
        when (anim) {
            "fade" -> pose.copy(opacity = pose.opacity * (1f - e))
            "zoom" -> pose.copy(
                scale = pose.scale * (1f - (1f - TextMath.ZOOM_MIN) * e),
                opacity = pose.opacity * (1f - e)
            )
            "slide_up" -> pose.copy(
                yFrac = pose.yFrac - e * TextMath.SLIDE_Y_FRAC
            )
            "slide_down" -> pose.copy(
                yFrac = pose.yFrac + e * TextMath.SLIDE_Y_FRAC
            )
            "slide_left" -> pose.copy(
                xFrac = pose.xFrac - e * TextMath.SLIDE_X_FRAC
            )
            "slide_right" -> pose.copy(
                xFrac = pose.xFrac + e * TextMath.SLIDE_X_FRAC
            )
            else -> pose
        }

    /** هل تتغير قناة عبر الزمن (كي فريم مختلف أو حركة)؟ */
    fun isVarying(item: OverlayItem, channel: Channel): Boolean {
        val values = item.keyframes.map { channelValue(it, channel) }
        if (values.isNotEmpty() && values.max() - values.min() > 0.001f) {
            return true
        }
        val anims = listOf(
            if (effectiveAnimInMs(item) > 0L) item.animIn else "none",
            if (effectiveAnimOutMs(item) > 0L) item.animOut else "none"
        )
        return when (channel) {
            Channel.X -> anims.any { it == "slide_left" || it == "slide_right" }
            Channel.Y -> anims.any { it == "slide_up" || it == "slide_down" }
            Channel.SCALE -> anims.any { it == "zoom" }
            Channel.ROTATION -> false
            Channel.OPACITY -> anims.any { it == "fade" || it == "zoom" }
        }
    }

    private fun channelValue(kf: OverlayKeyframe, channel: Channel): Float =
        when (channel) {
            Channel.X -> kf.xFrac
            Channel.Y -> kf.yFrac
            Channel.SCALE -> kf.scale
            Channel.ROTATION -> kf.rotationDeg
            Channel.OPACITY -> kf.opacity
        }

    private fun baseValue(item: OverlayItem, channel: Channel): Float =
        when (channel) {
            Channel.X -> item.xFrac
            Channel.Y -> item.yFrac
            Channel.SCALE -> 1f
            Channel.ROTATION -> item.rotationDeg
            Channel.OPACITY -> item.opacity
        }

    /** أكبر معامل حجم عبر الزمن (لدقة صورة الملصق/التصغير المسبق). */
    fun maxScale(item: OverlayItem): Float =
        max(1f, item.keyframes.maxOfOrNull { it.scale } ?: 1f)

    /** ذروة معامل الحجم الفعلية (قد تكون دون 1 بكي فريم مصغّر). */
    fun peakScale(item: OverlayItem): Float =
        item.keyframes.maxOfOrNull { it.scale } ?: 1f

    /** أكبر شفافية ممكنة؛ صفر = غير مرئي أبداً (الصوت يبقى). */
    fun maxOpacity(item: OverlayItem): Float =
        if (item.keyframes.isEmpty()) item.opacity
        else item.keyframes.maxOf { it.opacity }

    /** قيمة قناة ثابتة إن لم تتغير. */
    fun constantValue(item: OverlayItem, channel: Channel): Float =
        if (item.keyframes.isEmpty()) baseValue(item, channel)
        else channelValue(item.keyframes.first(), channel)

    // ---------- القناع ----------
    /**
     * ألفا القناع عند نقطة معيارية (u,v) داخل الكتلة بعد القصّ،
     * 0..1. مستطيل/دائرة بحجم maskSize حول المركز، وخطي بحدّ
     * عند maskPos باتجاه maskAngleDeg، وتمويه حافة maskFeather
     * يحوّل الحدّ الحاد إلى منحدر ناعم حوله (عند الحدّ نفسه 0.5).
     * نفس الصيغة في معاينة الصورة وشييدر الفيديو وgeq التصدير.
     */
    fun maskAlphaAt(item: OverlayItem, u: Float, v: Float): Float {
        val feather = item.maskFeather
        fun ramp(signed: Float): Float =
            // signed>0 داخل القناع؛ المنحدر بعرض 2×feather حول الحدّ
            if (feather <= 0.001f) {
                if (signed >= 0f) 1f else 0f
            } else {
                (0.5f + signed / (2f * feather)).coerceIn(0f, 1f)
            }
        return when (item.maskType) {
            "rect" -> {
                val half = item.maskSize / 2f
                val dist = max(abs(u - 0.5f), abs(v - 0.5f)) / half
                ramp(1f - dist)
            }
            "circle" -> {
                val half = item.maskSize / 2f
                val du = (u - 0.5f) / half
                val dv = (v - 0.5f) / half
                ramp(1f - sqrt(du * du + dv * dv))
            }
            "linear" -> {
                val rad = Math.toRadians(item.maskAngleDeg.toDouble())
                val d = (u - 0.5f) * cos(rad).toFloat() +
                    (v - 0.5f) * sin(rad).toFloat() + 0.5f
                ramp(item.maskPos - d)
            }
            else -> 1f
        }
    }

    /** تعبير geq لألفا القناع (X/Y/W/H) بنفس صيغة [maskAlphaAt]. */
    fun maskGeqExpression(item: OverlayItem): String? {
        if (item.maskType == "none") return null
        val feather = item.maskFeather.toDouble()
        fun ramp(signed: String): String =
            if (feather <= 0.001) "if(gte($signed,0),1,0)"
            else "clip(0.5+($signed)/${f(2.0 * feather)},0,1)"
        val signed = when (item.maskType) {
            "rect" -> {
                val half = item.maskSize / 2.0
                "(1-max(abs(X/W-0.5),abs(Y/H-0.5))/${f(half)})"
            }
            "circle" -> {
                val half = item.maskSize / 2.0
                "(1-sqrt(pow((X/W-0.5)/${f(half)},2)" +
                    "+pow((Y/H-0.5)/${f(half)},2)))"
            }
            "linear" -> {
                val rad = Math.toRadians(item.maskAngleDeg.toDouble())
                "(${f(item.maskPos.toDouble())}-((X/W-0.5)*${f(cos(rad))}" +
                    "+(Y/H-0.5)*${f(sin(rad))}+0.5))"
            }
            else -> return null
        }
        return ramp(signed)
    }

    // ---------- الكروما ----------
    /**
     * تشابه colorkey في FFmpeg من تسامح الواجهة 0..1: خريطة
     * خطية 0.02..0.52 (فوقها يلتهم ألواناً بعيدة عن المفتاح).
     */
    fun chromaSimilarity(tolerance: Float): Double =
        0.02 + 0.50 * tolerance.coerceIn(0f, 1f)

    /** تنعيم colorkey (blend) من تنعيم الواجهة 0..1. */
    fun chromaBlend(softness: Float): Double =
        0.5 * softness.coerceIn(0f, 1f)

    /**
     * ألفا كروما معاينة لبكسل RGB (0..255) مقابل لون مفتاحي:
     * مسافة RGB معيارية، شفاف داخل التشابه، ومنحدر بعرض
     * التنعيم بعده — تقريب قريب من colorkey التصدير (الذي
     * يعمل في RGB أيضاً) لا تطابق بكسل-ببكسل، مُعلن في اللوحة.
     */
    fun chromaAlpha(
        r: Int, g: Int, b: Int, item: OverlayItem
    ): Float {
        if (!item.chromaEnabled) return 1f
        val kr = (item.chromaColor shr 16) and 0xFF
        val kg = (item.chromaColor shr 8) and 0xFF
        val kb = item.chromaColor and 0xFF
        val dist = sqrt(
            ((r - kr) * (r - kr) + (g - kg) * (g - kg) +
                (b - kb) * (b - kb)).toDouble()
        ) / (255.0 * sqrt(3.0))
        val sim = chromaSimilarity(item.chromaTolerance)
        val blend = chromaBlend(item.chromaSoftness)
        return when {
            dist <= sim -> 0f
            blend <= 0.001 -> 1f
            else -> ((dist - sim) / blend).coerceIn(0.0, 1.0).toFloat()
        }
    }

    /** لون مفتاحي بصيغة FFmpeg ‏0xRRGGBB. */
    fun chromaColorHex(item: OverlayItem): String =
        String.format(Locale.US, "0x%06X", item.chromaColor and 0xFFFFFF)

    // ---------- المزج ----------
    /**
     * بكسل مزج معاينة (قناة واحدة 0..1): نتيجة وضع المزج قبل
     * التركيب بألفا التراكب فوق الأساس — نفس دلالة سلسلة
     * blend+alphamerge+overlay في التصدير.
     */
    fun blendChannel(mode: String, base: Float, over: Float): Float =
        when (mode) {
            "screen" -> 1f - (1f - base) * (1f - over)
            "multiply" -> base * over
            "addition" -> min(1f, base + over)
            else -> over
        }

    // ---------- تعبيرات FFmpeg (نفس الصيغ أعلاه) ----------
    private fun f(v: Double): String = String.format(Locale.US, "%.4f", v)

    private fun smoothExpr(p: String): String = "(($p)*($p)*(3-2*($p)))"

    private fun baseChannelExpr(
        item: OverlayItem, channel: Channel, timeVar: String
    ): String {
        val kfs = item.keyframes.sortedBy { it.offsetMs }
        if (kfs.isEmpty()) return f(baseValue(item, channel).toDouble())
        var expr = f(channelValue(kfs.last(), channel).toDouble())
        for (i in kfs.lastIndex - 1 downTo 0) {
            val a = kfs[i]
            val b = kfs[i + 1]
            val ta = (item.startMs + a.offsetMs) / 1000.0
            val tb = (item.startMs + b.offsetMs) / 1000.0
            val va = channelValue(a, channel).toDouble()
            val vb = channelValue(b, channel).toDouble()
            val lerp = if (tb > ta) {
                "(${f(va)}+(${f(vb)}-${f(va)})*($timeVar-${f(ta)})" +
                    "/${f(tb - ta)})"
            } else f(vb)
            expr = "if(lt($timeVar,${f(tb)}),$lerp,$expr)"
        }
        val first = kfs.first()
        if (first.offsetMs > 0L) {
            val t0 = (item.startMs + first.offsetMs) / 1000.0
            expr = "if(lt($timeVar,${f(t0)})," +
                "${f(channelValue(first, channel).toDouble())},$expr)"
        }
        return expr
    }

    /**
     * تعبير FFmpeg كامل لقناة (أساس/كي فريم + حركة) كدالة في
     * [timeVar] ثوانٍ على الخط الزمني؛ للـgeq يُمرر "(N/30+بداية)".
     */
    fun channelExpression(
        item: OverlayItem, channel: Channel, timeVar: String = "t"
    ): String {
        var expr = baseChannelExpr(item, channel, timeVar)
        val startSec = item.startMs / 1000.0
        val endSec = item.endMs / 1000.0

        fun animInE(): String? {
            val animMs = effectiveAnimInMs(item)
            if (item.animIn == "none" || animMs <= 0L) return null
            val d = animMs / 1000.0
            return smoothExpr("clip(($timeVar-${f(startSec)})/${f(d)},0,1)")
        }
        fun animOutE(): String? {
            val animMs = effectiveAnimOutMs(item)
            if (item.animOut == "none" || animMs <= 0L) return null
            val d = animMs / 1000.0
            return smoothExpr("clip(($timeVar-${f(endSec - d)})/${f(d)},0,1)")
        }

        val eIn = animInE()
        if (eIn != null) {
            expr = when {
                channel == Channel.OPACITY &&
                    (item.animIn == "fade" || item.animIn == "zoom") ->
                    "($expr)*$eIn"
                channel == Channel.SCALE && item.animIn == "zoom" ->
                    "($expr)*(${f(TextMath.ZOOM_MIN.toDouble())}" +
                        "+${f(1.0 - TextMath.ZOOM_MIN)}*$eIn)"
                channel == Channel.Y && item.animIn == "slide_up" ->
                    "($expr)+(1-$eIn)*${f(TextMath.SLIDE_Y_FRAC.toDouble())}"
                channel == Channel.Y && item.animIn == "slide_down" ->
                    "($expr)-(1-$eIn)*${f(TextMath.SLIDE_Y_FRAC.toDouble())}"
                channel == Channel.X && item.animIn == "slide_left" ->
                    "($expr)+(1-$eIn)*${f(TextMath.SLIDE_X_FRAC.toDouble())}"
                channel == Channel.X && item.animIn == "slide_right" ->
                    "($expr)-(1-$eIn)*${f(TextMath.SLIDE_X_FRAC.toDouble())}"
                else -> expr
            }
        }
        val eOut = animOutE()
        if (eOut != null) {
            expr = when {
                channel == Channel.OPACITY &&
                    (item.animOut == "fade" || item.animOut == "zoom") ->
                    "($expr)*(1-$eOut)"
                channel == Channel.SCALE && item.animOut == "zoom" ->
                    "($expr)*(1-${f(1.0 - TextMath.ZOOM_MIN)}*$eOut)"
                channel == Channel.Y && item.animOut == "slide_up" ->
                    "($expr)-$eOut*${f(TextMath.SLIDE_Y_FRAC.toDouble())}"
                channel == Channel.Y && item.animOut == "slide_down" ->
                    "($expr)+$eOut*${f(TextMath.SLIDE_Y_FRAC.toDouble())}"
                channel == Channel.X && item.animOut == "slide_left" ->
                    "($expr)-$eOut*${f(TextMath.SLIDE_X_FRAC.toDouble())}"
                channel == Channel.X && item.animOut == "slide_right" ->
                    "($expr)+$eOut*${f(TextMath.SLIDE_X_FRAC.toDouble())}"
                else -> expr
            }
        }
        return when (channel) {
            Channel.OPACITY -> "clip($expr,0,1)"
            Channel.SCALE -> "max(0.05,$expr)"
            else -> expr
        }
    }
}
