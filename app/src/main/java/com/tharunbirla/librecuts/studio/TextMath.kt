package com.tharunbirla.librecuts.studio

import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * حسابات النص النقية (بلا أندرويد) — مصدر الحقيقة الواحد للمعاينة والتصدير:
 * وضع النص (موضع/حجم/دوران/شفافية) عند أي زمن = أساس أو استيفاء كي فريم خطي،
 * ثم حركة دخول/خروج بتخفيف smoothstep. تعبيرات FFmpeg تُبنى هنا من نفس الصيغ
 * حتى يطابق التصدير المعاينة.
 */
object TextMath {

    const val SLIDE_X_FRAC = 0.18f   // مسافة انزلاق أفقي كسراً من العرض
    const val SLIDE_Y_FRAC = 0.14f   // مسافة انزلاق عمودي كسراً من الارتفاع
    const val ZOOM_MIN = 0.3f         // أصغر معامل تكبير عند بدء/نهاية الزوم

    /** حركات تحمل تلاشياً في الشفافية (دخولاً وخروجاً). */
    private val FADE_IN_ANIMS = setOf(
        "fade", "zoom", "pop", "bounce_drop", "spin", "rise_fade", "shrink",
        "swing", "shake", "elastic", "spiral", "drift",
        "wave", "tilt", "punch", "flip",
        "arc", "roll", "heartbeat", "zigzag",
        "orbit", "swoop", "hang", "breathe",
        "stamp", "boomerang", "twirl_drop", "fold",
        "comet", "jelly", "tornado", "whip"
    )

    /** وضع نص لحظي: مركز كسوراً من الإطار، scale مضاعف الحجم، شفافية 0..1. */
    data class Pose(
        val xFrac: Float,
        val yFrac: Float,
        val scale: Float,
        val rotationDeg: Float,
        val opacity: Float
    )

    enum class Channel { X, Y, SCALE, ROTATION, OPACITY }

    fun smooth(p: Float): Float {
        val x = p.coerceIn(0f, 1f)
        return x * x * (3f - 2f * x)
    }

    /** الوضع الأساسي (كي فريم أو قيم الكتلة) بلا حركة دخول/خروج. */
    fun basePoseAt(item: TextItem, offsetMs: Long): Pose {
        // normalize يبقي النقاط مرتبة: فحص بلا تخصيص بدل فرز وقائمة
        // جديدة مع كل إطار معاينة لكل نص (6.3)؛ غير المرتب يُفرز كما قبل
        val raw = item.keyframes
        var sorted = true
        for (i in 1 until raw.size) {
            if (raw[i].offsetMs < raw[i - 1].offsetMs) { sorted = false; break }
        }
        val kfs = if (sorted) raw else raw.sortedBy { it.offsetMs }
        if (kfs.isEmpty()) {
            return Pose(item.xFrac, item.yFrac, 1f, item.rotationDeg, item.opacity)
        }
        if (offsetMs <= kfs.first().offsetMs) return poseOf(kfs.first())
        if (offsetMs >= kfs.last().offsetMs) return poseOf(kfs.last())
        for (i in 0 until kfs.lastIndex) {
            val a = kfs[i]
            val b = kfs[i + 1]
            if (offsetMs in a.offsetMs..b.offsetMs) {
                val span = (b.offsetMs - a.offsetMs).toFloat()
                val t = if (span > 0f) (offsetMs - a.offsetMs).toFloat() / span else 1f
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

    private fun poseOf(kf: TextKeyframe) =
        Pose(kf.xFrac, kf.yFrac, kf.scale, kf.rotationDeg, kf.opacity)

    private fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t

    /**
     * الوضع الكامل عند زمن خط زمني، أو null خارج كتلة النص
     * (عند لحظة النهاية تماماً النص غير ظاهر).
     */
    /**
     * مدة حركة فعّالة: لا تتجاوز مدة الكتلة أبداً، حتى تكتمل الحركة داخلها
     * (حركة 2ث على كتلة 0.2ث كانت تترك النص باهتاً/منزاحاً طوال حياته).
     * القيمة المخزنة لا تتغير؛ إن مُدّت الكتلة عادت الحركة لمدتها الأصلية.
     * نفس القيمة في المعاينة وتعبيرات التصدير.
     */
    fun effectiveAnimInMs(item: TextItem): Long =
        min(item.animInMs, item.durationMs).coerceAtLeast(0L)

    fun effectiveAnimOutMs(item: TextItem): Long =
        min(item.animOutMs, item.durationMs).coerceAtLeast(0L)

    fun poseAt(item: TextItem, timelineMs: Long): Pose? {
        val offset = timelineMs - item.startMs
        if (offset < 0L || offset >= item.durationMs) return null
        var pose = basePoseAt(item, offset)
        // حركة الدخول: e من 0 إلى 1
        val animInMs = effectiveAnimInMs(item)
        if (item.animIn != "none" && animInMs > 0L && offset < animInMs) {
            val e = smooth(offset.toFloat() / animInMs.toFloat())
            pose = applyAnimIn(pose, item.animIn, e)
        }
        // حركة الخروج: e من 0 (بدء الخروج) إلى 1 (النهاية)
        val animOutMs = effectiveAnimOutMs(item)
        val remaining = item.durationMs - offset
        if (item.animOut != "none" && animOutMs > 0L && remaining < animOutMs) {
            val e = smooth(1f - remaining.toFloat() / animOutMs.toFloat())
            pose = applyAnimOut(pose, item.animOut, e)
        }
        return pose.copy(opacity = pose.opacity.coerceIn(0f, 1f))
    }

    // حركات 3.3: صيغ مغلقة بسيطة تُنسخ حرفياً في تعبيرات FFmpeg أدناه
    private fun popInScale(e: Float) = 0.2f + 2f * e - 1.2f * e * e
    private fun popOutScale(e: Float) = 1f + 0.3f * e - e * e
    private fun bounceOffset(e: Float): Float =
        0.22f * abs(cos(e * 1.5f * Math.PI.toFloat())) * (1f - e)

    // حركات 3.9: نفس الصيغ المغلقة في تعبيرات FFmpeg أدناه حرفياً
    private fun swingDeg(e: Float, amp: Float): Float =
        amp * sin(e * 2f * Math.PI.toFloat())
    private fun shakeX(e: Float, amp: Float): Float =
        0.03f * sin(e * 4f * Math.PI.toFloat()) * amp
    private fun elasticInScale(e: Float): Float =
        1f - 0.8f * (1f - e) * cos(e * 2f * Math.PI.toFloat())
    private fun elasticOutScale(e: Float): Float =
        1f + 0.8f * e * cos(e * 2f * Math.PI.toFloat())

    private fun applyAnimIn(pose: Pose, anim: String, e: Float): Pose = when (anim) {
        "fade" -> pose.copy(opacity = pose.opacity * e)
        "pop" -> pose.copy(
            scale = pose.scale * popInScale(e), opacity = pose.opacity * e
        )
        "bounce_drop" -> pose.copy(
            yFrac = pose.yFrac - bounceOffset(e), opacity = pose.opacity * e
        )
        "spin" -> pose.copy(
            rotationDeg = pose.rotationDeg - 120f * (1f - e),
            scale = pose.scale * (0.6f + 0.4f * e),
            opacity = pose.opacity * e
        )
        "rise_fade" -> pose.copy(
            yFrac = pose.yFrac + (1f - e) * SLIDE_Y_FRAC,
            opacity = pose.opacity * e
        )
        "shrink" -> pose.copy(
            scale = pose.scale * (1.8f - 0.8f * e), opacity = pose.opacity * e
        )
        "zoom" -> pose.copy(
            scale = pose.scale * (ZOOM_MIN + (1f - ZOOM_MIN) * e),
            opacity = pose.opacity * e
        )
        "swing" -> pose.copy(
            rotationDeg = pose.rotationDeg + swingDeg(e, -22f) * (1f - e),
            opacity = pose.opacity * e
        )
        "shake" -> pose.copy(
            xFrac = pose.xFrac + shakeX(e, 1f - e), opacity = pose.opacity * e
        )
        "elastic" -> pose.copy(
            scale = pose.scale * elasticInScale(e), opacity = pose.opacity * e
        )
        "spiral" -> pose.copy(
            xFrac = pose.xFrac + 0.06f * (1f - e) * cos(e * 2f * Math.PI.toFloat()),
            yFrac = pose.yFrac + 0.06f * (1f - e) * sin(e * 2f * Math.PI.toFloat()),
            rotationDeg = pose.rotationDeg - 270f * (1f - e),
            scale = pose.scale * (0.35f + 0.65f * e),
            opacity = pose.opacity * e
        )
        "drift" -> pose.copy(
            xFrac = pose.xFrac - (1f - e) * 0.14f,
            yFrac = pose.yFrac + (1f - e) * 0.10f,
            opacity = pose.opacity * e
        )
        // حركات 4.5: نفس الصيغ المغلقة في تعبيرات FFmpeg أدناه حرفياً
        "wave" -> pose.copy(
            yFrac = pose.yFrac + 0.045f * sin(e * 3f * Math.PI.toFloat()) * (1f - e),
            rotationDeg = pose.rotationDeg +
                10f * sin(e * 3f * Math.PI.toFloat()) * (1f - e),
            opacity = pose.opacity * e
        )
        "tilt" -> pose.copy(
            xFrac = pose.xFrac - 0.10f * (1f - e),
            rotationDeg = pose.rotationDeg - 32f * (1f - e),
            scale = pose.scale * (0.75f + 0.25f * e),
            opacity = pose.opacity * e
        )
        "punch" -> pose.copy(
            scale = pose.scale * (1f + 0.9f * (1f - e) * (1f - e)),
            opacity = pose.opacity * e
        )
        "flip" -> pose.copy(
            scale = pose.scale * (0.12f + 0.88f * abs(2f * e - 1f)),
            opacity = pose.opacity * e
        )
        // حركات 5.1: نفس الصيغ المغلقة في تعبيرات FFmpeg أدناه حرفياً
        "arc" -> pose.copy(
            xFrac = pose.xFrac - 0.16f * (1f - e),
            yFrac = pose.yFrac - 0.10f * sin(e * Math.PI.toFloat()),
            scale = pose.scale * (0.8f + 0.2f * e),
            opacity = pose.opacity * e
        )
        "roll" -> pose.copy(
            xFrac = pose.xFrac - 0.22f * (1f - e),
            rotationDeg = pose.rotationDeg - 180f * (1f - e),
            opacity = pose.opacity * e
        )
        "heartbeat" -> pose.copy(
            scale = pose.scale *
                (1f + 0.22f * abs(sin(e * 2f * Math.PI.toFloat())) * (1f - e)),
            opacity = pose.opacity * e
        )
        "zigzag" -> pose.copy(
            xFrac = pose.xFrac +
                0.05f * sin(e * 3f * Math.PI.toFloat()) * (1f - e),
            yFrac = pose.yFrac + 0.12f * (1f - e),
            rotationDeg = pose.rotationDeg +
                8f * sin(e * 3f * Math.PI.toFloat()) * (1f - e),
            opacity = pose.opacity * e
        )
        // حركات 5.7: نفس الصيغ المغلقة في تعبيرات FFmpeg أدناه حرفياً
        "orbit" -> pose.copy(
            xFrac = pose.xFrac +
                0.10f * (cos(e * 2f * Math.PI.toFloat()) - 1f) * (1f - e),
            yFrac = pose.yFrac +
                0.07f * sin(e * 2f * Math.PI.toFloat()) * (1f - e),
            scale = pose.scale * (0.7f + 0.3f * e),
            rotationDeg = pose.rotationDeg +
                45f * sin(e * 2f * Math.PI.toFloat()) * (1f - e),
            opacity = pose.opacity * e
        )
        "swoop" -> pose.copy(
            xFrac = pose.xFrac - 0.20f * (1f - e) * (1f - e),
            yFrac = pose.yFrac + 0.08f * (1f - e) * (1f - e),
            scale = pose.scale * (0.6f + 0.4f * e),
            rotationDeg = pose.rotationDeg - 25f * (1f - e),
            opacity = pose.opacity * e
        )
        "hang" -> pose.copy(
            yFrac = pose.yFrac - 0.16f * (1f - e),
            rotationDeg = pose.rotationDeg +
                28f * sin(e * 2f * Math.PI.toFloat()) * (1f - e),
            opacity = pose.opacity * e
        )
        "breathe" -> pose.copy(
            scale = pose.scale *
                (0.5f + 0.5f * e + 0.18f * sin(e * Math.PI.toFloat())),
            opacity = pose.opacity * e
        )
        // حركات 6.3: نفس الصيغ المغلقة في تعبيرات FFmpeg أدناه حرفياً
        "stamp" -> pose.copy(
            scale = pose.scale * (1f + 1.4f * (1f - e) * (1f - e) * (1f - e)),
            rotationDeg = pose.rotationDeg - 12f * (1f - e),
            opacity = pose.opacity * e
        )
        "boomerang" -> pose.copy(
            xFrac = pose.xFrac + 0.16f * sin(e * Math.PI.toFloat()),
            yFrac = pose.yFrac - 0.06f * sin(e * Math.PI.toFloat()),
            scale = pose.scale * (0.8f + 0.2f * e),
            rotationDeg = pose.rotationDeg + 35f * sin(e * Math.PI.toFloat()),
            opacity = pose.opacity * e
        )
        "twirl_drop" -> pose.copy(
            yFrac = pose.yFrac - 0.20f * (1f - e),
            scale = pose.scale * (0.6f + 0.4f * e),
            rotationDeg = pose.rotationDeg - 180f * (1f - e),
            opacity = pose.opacity * e
        )
        "fold" -> pose.copy(
            yFrac = pose.yFrac + 0.06f * (1f - e),
            scale = pose.scale * (0.15f + 0.85f * e * e),
            rotationDeg = pose.rotationDeg + 18f * (1f - e),
            opacity = pose.opacity * e
        )
        // حركات 6.9: نفس الصيغ المغلقة في تعبيرات FFmpeg أدناه حرفياً
        "comet" -> pose.copy(
            xFrac = pose.xFrac - 0.30f * (1f - e) * (1f - e),
            yFrac = pose.yFrac - 0.18f * (1f - e) * (1f - e),
            scale = pose.scale * (0.4f + 0.6f * e),
            rotationDeg = pose.rotationDeg - 40f * (1f - e),
            opacity = pose.opacity * e
        )
        "jelly" -> pose.copy(
            yFrac = pose.yFrac +
                0.03f * sin(e * 3f * Math.PI.toFloat()) * (1f - e),
            scale = pose.scale *
                (1f + 0.35f * sin(e * 3f * Math.PI.toFloat()) * (1f - e)),
            rotationDeg = pose.rotationDeg +
                8f * sin(e * 3f * Math.PI.toFloat()) * (1f - e),
            opacity = pose.opacity * e
        )
        "tornado" -> pose.copy(
            xFrac = pose.xFrac +
                0.10f * (1f - e) * sin(e * 4f * Math.PI.toFloat()),
            yFrac = pose.yFrac +
                0.05f * (1f - e) * cos(e * 4f * Math.PI.toFloat()),
            scale = pose.scale * (0.25f + 0.75f * e),
            rotationDeg = pose.rotationDeg + 360f * (1f - e),
            opacity = pose.opacity * e
        )
        "whip" -> pose.copy(
            xFrac = pose.xFrac +
                0.09f * sin(e * 2f * Math.PI.toFloat()) * (1f - e),
            scale = pose.scale * (1f - 0.25f * sin(e * Math.PI.toFloat())),
            rotationDeg = pose.rotationDeg -
                55f * sin(e * 2f * Math.PI.toFloat()) * (1f - e),
            opacity = pose.opacity * e
        )
        "slide_up" -> pose.copy(yFrac = pose.yFrac + (1f - e) * SLIDE_Y_FRAC)
        "slide_down" -> pose.copy(yFrac = pose.yFrac - (1f - e) * SLIDE_Y_FRAC)
        "slide_left" -> pose.copy(xFrac = pose.xFrac + (1f - e) * SLIDE_X_FRAC)
        "slide_right" -> pose.copy(xFrac = pose.xFrac - (1f - e) * SLIDE_X_FRAC)
        else -> pose
    }

    private fun applyAnimOut(pose: Pose, anim: String, e: Float): Pose = when (anim) {
        "fade" -> pose.copy(opacity = pose.opacity * (1f - e))
        "pop" -> pose.copy(
            scale = pose.scale * popOutScale(e), opacity = pose.opacity * (1f - e)
        )
        "bounce_drop" -> pose.copy(
            yFrac = pose.yFrac + bounceOffset(1f - e),
            opacity = pose.opacity * (1f - e)
        )
        "spin" -> pose.copy(
            rotationDeg = pose.rotationDeg + 120f * e,
            scale = pose.scale * (1f - 0.4f * e),
            opacity = pose.opacity * (1f - e)
        )
        "rise_fade" -> pose.copy(
            yFrac = pose.yFrac - e * SLIDE_Y_FRAC,
            opacity = pose.opacity * (1f - e)
        )
        "shrink" -> pose.copy(
            scale = pose.scale * (1f + 0.8f * e), opacity = pose.opacity * (1f - e)
        )
        "zoom" -> pose.copy(
            scale = pose.scale * (1f - (1f - ZOOM_MIN) * e),
            opacity = pose.opacity * (1f - e)
        )
        "swing" -> pose.copy(
            rotationDeg = pose.rotationDeg + swingDeg(e, 22f) * e,
            opacity = pose.opacity * (1f - e)
        )
        "shake" -> pose.copy(
            xFrac = pose.xFrac + shakeX(e, e), opacity = pose.opacity * (1f - e)
        )
        "elastic" -> pose.copy(
            scale = pose.scale * elasticOutScale(e),
            opacity = pose.opacity * (1f - e)
        )
        "spiral" -> pose.copy(
            xFrac = pose.xFrac + 0.06f * e * cos(e * 2f * Math.PI.toFloat()),
            yFrac = pose.yFrac + 0.06f * e * sin(e * 2f * Math.PI.toFloat()),
            rotationDeg = pose.rotationDeg + 270f * e,
            scale = pose.scale * (1f - 0.65f * e),
            opacity = pose.opacity * (1f - e)
        )
        "drift" -> pose.copy(
            xFrac = pose.xFrac + e * 0.14f,
            yFrac = pose.yFrac - e * 0.10f,
            opacity = pose.opacity * (1f - e)
        )
        "wave" -> pose.copy(
            yFrac = pose.yFrac + 0.045f * sin(e * 3f * Math.PI.toFloat()) * e,
            rotationDeg = pose.rotationDeg +
                10f * sin(e * 3f * Math.PI.toFloat()) * e,
            opacity = pose.opacity * (1f - e)
        )
        "tilt" -> pose.copy(
            xFrac = pose.xFrac + 0.10f * e,
            rotationDeg = pose.rotationDeg + 32f * e,
            scale = pose.scale * (1f - 0.25f * e),
            opacity = pose.opacity * (1f - e)
        )
        "punch" -> pose.copy(
            scale = pose.scale * (1f + 0.9f * e * e),
            opacity = pose.opacity * (1f - e)
        )
        "flip" -> pose.copy(
            scale = pose.scale * (0.12f + 0.88f * abs(2f * e - 1f)),
            opacity = pose.opacity * (1f - e)
        )
        "arc" -> pose.copy(
            xFrac = pose.xFrac + 0.16f * e,
            yFrac = pose.yFrac - 0.10f * sin(e * Math.PI.toFloat()),
            scale = pose.scale * (1f - 0.2f * e),
            opacity = pose.opacity * (1f - e)
        )
        "roll" -> pose.copy(
            xFrac = pose.xFrac + 0.22f * e,
            rotationDeg = pose.rotationDeg + 180f * e,
            opacity = pose.opacity * (1f - e)
        )
        "heartbeat" -> pose.copy(
            scale = pose.scale *
                (1f + 0.22f * abs(sin(e * 2f * Math.PI.toFloat())) * e),
            opacity = pose.opacity * (1f - e)
        )
        "zigzag" -> pose.copy(
            xFrac = pose.xFrac + 0.05f * sin(e * 3f * Math.PI.toFloat()) * e,
            yFrac = pose.yFrac - 0.12f * e,
            rotationDeg = pose.rotationDeg +
                8f * sin(e * 3f * Math.PI.toFloat()) * e,
            opacity = pose.opacity * (1f - e)
        )
        "orbit" -> pose.copy(
            xFrac = pose.xFrac +
                0.10f * (1f - cos(e * 2f * Math.PI.toFloat())) * e,
            yFrac = pose.yFrac +
                0.07f * sin(e * 2f * Math.PI.toFloat()) * e,
            scale = pose.scale * (1f - 0.3f * e),
            rotationDeg = pose.rotationDeg +
                45f * sin(e * 2f * Math.PI.toFloat()) * e,
            opacity = pose.opacity * (1f - e)
        )
        "swoop" -> pose.copy(
            xFrac = pose.xFrac + 0.20f * e * e,
            yFrac = pose.yFrac - 0.08f * e * e,
            scale = pose.scale * (1f - 0.4f * e),
            rotationDeg = pose.rotationDeg + 25f * e,
            opacity = pose.opacity * (1f - e)
        )
        "hang" -> pose.copy(
            yFrac = pose.yFrac - 0.16f * e,
            rotationDeg = pose.rotationDeg +
                28f * sin(e * 2f * Math.PI.toFloat()) * e,
            opacity = pose.opacity * (1f - e)
        )
        "breathe" -> pose.copy(
            scale = pose.scale *
                (1f - 0.5f * e + 0.18f * sin(e * Math.PI.toFloat())),
            opacity = pose.opacity * (1f - e)
        )
        "stamp" -> pose.copy(
            scale = pose.scale * (1f + 1.4f * e * e * e),
            rotationDeg = pose.rotationDeg + 12f * e,
            opacity = pose.opacity * (1f - e)
        )
        "boomerang" -> pose.copy(
            xFrac = pose.xFrac - 0.16f * sin(e * Math.PI.toFloat()),
            yFrac = pose.yFrac - 0.06f * sin(e * Math.PI.toFloat()),
            scale = pose.scale * (1f - 0.2f * e),
            rotationDeg = pose.rotationDeg - 35f * sin(e * Math.PI.toFloat()),
            opacity = pose.opacity * (1f - e)
        )
        "twirl_drop" -> pose.copy(
            yFrac = pose.yFrac - 0.20f * e,
            scale = pose.scale * (1f - 0.4f * e),
            rotationDeg = pose.rotationDeg + 180f * e,
            opacity = pose.opacity * (1f - e)
        )
        "fold" -> pose.copy(
            yFrac = pose.yFrac + 0.06f * e,
            scale = pose.scale * (1f - 0.85f * e * e),
            rotationDeg = pose.rotationDeg - 18f * e,
            opacity = pose.opacity * (1f - e)
        )
        "comet" -> pose.copy(
            xFrac = pose.xFrac + 0.30f * e * e,
            yFrac = pose.yFrac - 0.18f * e * e,
            scale = pose.scale * (1f - 0.6f * e * e),
            rotationDeg = pose.rotationDeg + 40f * e,
            opacity = pose.opacity * (1f - e)
        )
        "jelly" -> pose.copy(
            yFrac = pose.yFrac + 0.03f * sin(e * 3f * Math.PI.toFloat()) * e,
            scale = pose.scale *
                (1f + 0.35f * sin(e * 3f * Math.PI.toFloat()) * e),
            rotationDeg = pose.rotationDeg +
                8f * sin(e * 3f * Math.PI.toFloat()) * e,
            opacity = pose.opacity * (1f - e)
        )
        "tornado" -> pose.copy(
            xFrac = pose.xFrac + 0.10f * e * sin(e * 4f * Math.PI.toFloat()),
            yFrac = pose.yFrac + 0.05f * e * cos(e * 4f * Math.PI.toFloat()),
            scale = pose.scale * (1f - 0.75f * e),
            rotationDeg = pose.rotationDeg - 360f * e,
            opacity = pose.opacity * (1f - e)
        )
        "whip" -> pose.copy(
            xFrac = pose.xFrac + 0.09f * sin(e * 2f * Math.PI.toFloat()) * e,
            scale = pose.scale * (1f - 0.25f * sin(e * Math.PI.toFloat())),
            rotationDeg = pose.rotationDeg -
                55f * sin(e * 2f * Math.PI.toFloat()) * e,
            opacity = pose.opacity * (1f - e)
        )
        "slide_up" -> pose.copy(yFrac = pose.yFrac - e * SLIDE_Y_FRAC)
        "slide_down" -> pose.copy(yFrac = pose.yFrac + e * SLIDE_Y_FRAC)
        "slide_left" -> pose.copy(xFrac = pose.xFrac - e * SLIDE_X_FRAC)
        "slide_right" -> pose.copy(xFrac = pose.xFrac + e * SLIDE_X_FRAC)
        else -> pose
    }

    /** هل تتغير قناة عبر الزمن (كي فريم مختلف أو حركة)؟ يقرر فلاتر التصدير. */
    fun isVarying(item: TextItem, channel: Channel): Boolean {
        val values = item.keyframes.map { channelValue(it, channel) }
        if (values.isNotEmpty() && values.max() - values.min() > 0.001f) return true
        val anims = listOf(
            if (effectiveAnimInMs(item) > 0L) item.animIn else "none",
            if (effectiveAnimOutMs(item) > 0L) item.animOut else "none"
        )
        return when (channel) {
            Channel.X -> anims.any {
                it == "slide_left" || it == "slide_right" ||
                    it == "shake" || it == "spiral" || it == "drift" || it == "tilt" ||
                    it == "arc" || it == "roll" || it == "zigzag" ||
                    it == "orbit" || it == "swoop" || it == "boomerang" ||
                    it == "comet" || it == "tornado" || it == "whip"
            }
            Channel.Y -> anims.any {
                it == "slide_up" || it == "slide_down" ||
                    it == "bounce_drop" || it == "rise_fade" ||
                    it == "spiral" || it == "drift" || it == "wave" ||
                    it == "arc" || it == "zigzag" || it == "orbit" ||
                    it == "swoop" || it == "hang" || it == "boomerang" ||
                    it == "twirl_drop" || it == "fold" || it == "comet" ||
                    it == "jelly" || it == "tornado"
            }
            Channel.SCALE -> anims.any {
                it == "zoom" || it == "pop" || it == "spin" || it == "shrink" ||
                    it == "elastic" || it == "spiral" || it == "tilt" ||
                    it == "punch" || it == "flip" || it == "arc" ||
                    it == "heartbeat" || it == "orbit" || it == "swoop" ||
                    it == "breathe" || it == "stamp" || it == "boomerang" ||
                    it == "twirl_drop" || it == "fold" || it == "comet" ||
                    it == "jelly" || it == "tornado" || it == "whip"
            }
            Channel.ROTATION -> anims.any {
                it == "spin" || it == "swing" || it == "spiral" ||
                    it == "wave" || it == "tilt" || it == "roll" ||
                    it == "zigzag" || it == "orbit" || it == "swoop" ||
                    it == "hang" || it == "stamp" || it == "boomerang" ||
                    it == "twirl_drop" || it == "fold" || it == "comet" ||
                    it == "jelly" || it == "tornado" || it == "whip"
            }
            Channel.OPACITY -> anims.any { it != "none" && it != "slide_up" && it != "slide_down" &&
                it != "slide_left" && it != "slide_right" }
        }
    }

    private fun channelValue(kf: TextKeyframe, channel: Channel): Float = when (channel) {
        Channel.X -> kf.xFrac
        Channel.Y -> kf.yFrac
        Channel.SCALE -> kf.scale
        Channel.ROTATION -> kf.rotationDeg
        Channel.OPACITY -> kf.opacity
    }

    private fun baseValue(item: TextItem, channel: Channel): Float = when (channel) {
        Channel.X -> item.xFrac
        Channel.Y -> item.yFrac
        Channel.SCALE -> 1f
        Channel.ROTATION -> item.rotationDeg
        Channel.OPACITY -> item.opacity
    }

    /** أكبر معامل حجم عبر الزمن (لدقة صورة النص المرسومة عند التصدير). */
    fun maxScale(item: TextItem): Float {
        var m = max(1f, item.keyframes.maxOfOrNull { it.scale } ?: 1f)
        // ذروة حجم الحركة حتى لا تُكبَّر صورة التصدير فتضبب (shrink يبدأ 1.8×)
        for (anim in listOf(item.animIn, item.animOut)) {
            m = max(m, when (anim) {
                "shrink" -> 1.8f
                "elastic" -> 1.8f // ذروة الخروج 1.8، والدخول 1.4
                "punch" -> 1.9f
                "heartbeat" -> 1.22f
                "pop" -> 1.04f
                "stamp" -> 2.4f // ذروة الختم دخولاً وخروجاً
                "jelly" -> 1.3f // ذروة الهلامي عند سدس الحركة تقريباً
                else -> 1f
            })
        }
        return m
    }

    /**
     * مجال الدوران الفعلي كاملاً: الأساس/الكي فريم + إزاحة حركة الدخول
     * والخروج. صندوق rotate في التصدير كان يُحسب من الأساس وحده فتُقصّ
     * أطراف النص الدوّار (spin) في التصدير بينما المعاينة تُظهرها كاملة.
     */
    fun rotationRange(item: TextItem): Pair<Float, Float> {
        val base = if (item.keyframes.isEmpty()) {
            listOf(item.rotationDeg)
        } else item.keyframes.map { it.rotationDeg }
        var lo = base.min()
        var hi = base.max()
        fun add(anim: String, ms: Long, entering: Boolean) {
            if (ms <= 0L) return
            val (a, b) = when (anim) {
                "spin" -> if (entering) -120f to 0f else 0f to 120f
                "spiral" -> if (entering) -270f to 0f else 0f to 270f
                "swing" -> -22f to 22f
                "wave" -> -10f to 10f
                "tilt" -> if (entering) -32f to 0f else 0f to 32f
                "roll" -> if (entering) -180f to 0f else 0f to 180f
                "zigzag" -> -8f to 8f
                "orbit" -> -45f to 45f
                "swoop" -> if (entering) -25f to 0f else 0f to 25f
                "hang" -> -28f to 28f
                "stamp" -> if (entering) -12f to 0f else 0f to 12f
                "boomerang" -> if (entering) 0f to 35f else -35f to 0f
                "twirl_drop" -> if (entering) -180f to 0f else 0f to 180f
                "fold" -> if (entering) 0f to 18f else -18f to 0f
                "comet" -> if (entering) -40f to 0f else 0f to 40f
                "jelly" -> -8f to 8f
                "tornado" -> if (entering) 0f to 360f else -360f to 0f
                // ذروة السوط عند ربع/ثلاثة أرباع الحركة، بحد آمن
                "whip" -> if (entering) -42f to 14f else -14f to 42f
                else -> return
            }
            lo += a; hi += b
        }
        add(item.animIn, effectiveAnimInMs(item), true)
        add(item.animOut, effectiveAnimOutMs(item), false)
        return lo to hi
    }

    /** الحجم الفعّال (كسر ارتفاع) عند إزاحة: الأساسي × معامل الكي فريم. */
    fun effectiveSizeFrac(item: TextItem, offsetMs: Long): Float =
        item.sizeFrac * basePoseAt(item, offsetMs).scale

    // ---------- تحويل إحداثيات المعاينة ----------
    data class FitRect(val left: Float, val top: Float, val width: Float, val height: Float)

    /** مستطيل إطار الإخراج داخل منطقة المعاينة (fit-center). */
    fun fitRect(viewW: Float, viewH: Float, aspectW: Int, aspectH: Int): FitRect {
        if (viewW <= 0f || viewH <= 0f) return FitRect(0f, 0f, max(0f, viewW), max(0f, viewH))
        val aspect = if (aspectW > 0 && aspectH > 0) {
            aspectW.toFloat() / aspectH.toFloat()
        } else 16f / 9f
        var w = viewW
        var h = w / aspect
        if (h > viewH) {
            h = viewH
            w = h * aspect
        }
        return FitRect((viewW - w) / 2f, (viewH - h) / 2f, w, h)
    }

    fun fracToPxX(rect: FitRect, xFrac: Float): Float = rect.left + xFrac * rect.width
    fun fracToPxY(rect: FitRect, yFrac: Float): Float = rect.top + yFrac * rect.height
    fun pxToFracX(rect: FitRect, px: Float): Float =
        if (rect.width > 0f) (px - rect.left) / rect.width else 0.5f
    fun pxToFracY(rect: FitRect, py: Float): Float =
        if (rect.height > 0f) (py - rect.top) / rect.height else 0.5f

    // ---------- تعبيرات FFmpeg (نفس الصيغ أعلاه) ----------
    private fun f(v: Double): String = String.format(Locale.US, "%.4f", v)

    /** تعبير smoothstep لمعامل تقدم p (نص تعبير). */
    private fun smoothExpr(p: String): String = "(($p)*($p)*(3-2*($p)))"

    /** تعبير قناة أساسي (كي فريم خطي متقطع أو ثابت) كدالة في [timeVar] بالثواني. */
    private fun baseChannelExpr(item: TextItem, channel: Channel, timeVar: String): String {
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
                "(${f(va)}+(${f(vb)}-${f(va)})*($timeVar-${f(ta)})/${f(tb - ta)})"
            } else f(vb)
            expr = "if(lt($timeVar,${f(tb)}),$lerp,$expr)"
        }
        val first = kfs.first()
        if (first.offsetMs > 0L) {
            val t0 = (item.startMs + first.offsetMs) / 1000.0
            expr = "if(lt($timeVar,${f(t0)}),${f(channelValue(first, channel).toDouble())},$expr)"
        }
        return expr
    }

    /**
     * تعبير FFmpeg كامل لقناة (أساس/كي فريم + حركة دخول/خروج) كدالة في [timeVar]
     * (ثوانٍ على الخط الزمني؛ للـgeq يُمرر "(N/30+بداية)" لأن N محلي).
     */
    fun channelExpression(item: TextItem, channel: Channel, timeVar: String = "t"): String {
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
                channel == Channel.OPACITY && item.animIn in FADE_IN_ANIMS ->
                    "($expr)*$eIn"
                channel == Channel.SCALE && item.animIn == "zoom" ->
                    "($expr)*(${f(ZOOM_MIN.toDouble())}+${f(1.0 - ZOOM_MIN)}*$eIn)"
                channel == Channel.SCALE && item.animIn == "pop" ->
                    "($expr)*(0.2+2*$eIn-1.2*$eIn*$eIn)"
                channel == Channel.SCALE && item.animIn == "spin" ->
                    "($expr)*(0.6+0.4*$eIn)"
                channel == Channel.SCALE && item.animIn == "shrink" ->
                    "($expr)*(1.8-0.8*$eIn)"
                channel == Channel.ROTATION && item.animIn == "spin" ->
                    "($expr)-120*(1-$eIn)"
                channel == Channel.Y && item.animIn == "bounce_drop" ->
                    "($expr)-0.22*abs(cos($eIn*4.712389))*(1-$eIn)"
                channel == Channel.Y && item.animIn == "rise_fade" ->
                    "($expr)+(1-$eIn)*${f(SLIDE_Y_FRAC.toDouble())}"
                channel == Channel.ROTATION && item.animIn == "swing" ->
                    "($expr)-22*sin($eIn*6.283185)*(1-$eIn)"
                channel == Channel.X && item.animIn == "shake" ->
                    "($expr)+0.03*sin($eIn*12.566371)*(1-$eIn)"
                channel == Channel.SCALE && item.animIn == "elastic" ->
                    "($expr)*(1-0.8*(1-$eIn)*cos($eIn*6.283185))"
                channel == Channel.X && item.animIn == "spiral" ->
                    "($expr)+0.06*(1-$eIn)*cos($eIn*6.283185)"
                channel == Channel.Y && item.animIn == "spiral" ->
                    "($expr)+0.06*(1-$eIn)*sin($eIn*6.283185)"
                channel == Channel.ROTATION && item.animIn == "spiral" ->
                    "($expr)-270*(1-$eIn)"
                channel == Channel.SCALE && item.animIn == "spiral" ->
                    "($expr)*(0.35+0.65*$eIn)"
                channel == Channel.X && item.animIn == "drift" ->
                    "($expr)-(1-$eIn)*0.14"
                channel == Channel.Y && item.animIn == "drift" ->
                    "($expr)+(1-$eIn)*0.10"
                channel == Channel.Y && item.animIn == "wave" ->
                    "($expr)+0.045*sin($eIn*9.424778)*(1-$eIn)"
                channel == Channel.ROTATION && item.animIn == "wave" ->
                    "($expr)+10*sin($eIn*9.424778)*(1-$eIn)"
                channel == Channel.X && item.animIn == "tilt" ->
                    "($expr)-0.10*(1-$eIn)"
                channel == Channel.ROTATION && item.animIn == "tilt" ->
                    "($expr)-32*(1-$eIn)"
                channel == Channel.SCALE && item.animIn == "tilt" ->
                    "($expr)*(0.75+0.25*$eIn)"
                channel == Channel.SCALE && item.animIn == "punch" ->
                    "($expr)*(1+0.9*(1-$eIn)*(1-$eIn))"
                channel == Channel.SCALE && item.animIn == "flip" ->
                    "($expr)*(0.12+0.88*abs(2*$eIn-1))"
                channel == Channel.X && item.animIn == "arc" ->
                    "($expr)-0.16*(1-$eIn)"
                channel == Channel.Y && item.animIn == "arc" ->
                    "($expr)-0.10*sin($eIn*3.141593)"
                channel == Channel.SCALE && item.animIn == "arc" ->
                    "($expr)*(0.8+0.2*$eIn)"
                channel == Channel.X && item.animIn == "roll" ->
                    "($expr)-0.22*(1-$eIn)"
                channel == Channel.ROTATION && item.animIn == "roll" ->
                    "($expr)-180*(1-$eIn)"
                channel == Channel.SCALE && item.animIn == "heartbeat" ->
                    "($expr)*(1+0.22*abs(sin($eIn*6.283185))*(1-$eIn))"
                channel == Channel.X && item.animIn == "zigzag" ->
                    "($expr)+0.05*sin($eIn*9.424778)*(1-$eIn)"
                channel == Channel.Y && item.animIn == "zigzag" ->
                    "($expr)+0.12*(1-$eIn)"
                channel == Channel.ROTATION && item.animIn == "zigzag" ->
                    "($expr)+8*sin($eIn*9.424778)*(1-$eIn)"
                channel == Channel.X && item.animIn == "orbit" ->
                    "($expr)+0.10*(cos($eIn*6.283185)-1)*(1-$eIn)"
                channel == Channel.Y && item.animIn == "orbit" ->
                    "($expr)+0.07*sin($eIn*6.283185)*(1-$eIn)"
                channel == Channel.SCALE && item.animIn == "orbit" ->
                    "($expr)*(0.7+0.3*$eIn)"
                channel == Channel.ROTATION && item.animIn == "orbit" ->
                    "($expr)+45*sin($eIn*6.283185)*(1-$eIn)"
                channel == Channel.X && item.animIn == "swoop" ->
                    "($expr)-0.20*(1-$eIn)*(1-$eIn)"
                channel == Channel.Y && item.animIn == "swoop" ->
                    "($expr)+0.08*(1-$eIn)*(1-$eIn)"
                channel == Channel.SCALE && item.animIn == "swoop" ->
                    "($expr)*(0.6+0.4*$eIn)"
                channel == Channel.ROTATION && item.animIn == "swoop" ->
                    "($expr)-25*(1-$eIn)"
                channel == Channel.Y && item.animIn == "hang" ->
                    "($expr)-0.16*(1-$eIn)"
                channel == Channel.ROTATION && item.animIn == "hang" ->
                    "($expr)+28*sin($eIn*6.283185)*(1-$eIn)"
                channel == Channel.SCALE && item.animIn == "breathe" ->
                    "($expr)*(0.5+0.5*$eIn+0.18*sin($eIn*3.141593))"
                channel == Channel.SCALE && item.animIn == "stamp" ->
                    "($expr)*(1+1.4*(1-$eIn)*(1-$eIn)*(1-$eIn))"
                channel == Channel.ROTATION && item.animIn == "stamp" ->
                    "($expr)-12*(1-$eIn)"
                channel == Channel.X && item.animIn == "boomerang" ->
                    "($expr)+0.16*sin($eIn*3.141593)"
                channel == Channel.Y && item.animIn == "boomerang" ->
                    "($expr)-0.06*sin($eIn*3.141593)"
                channel == Channel.SCALE && item.animIn == "boomerang" ->
                    "($expr)*(0.8+0.2*$eIn)"
                channel == Channel.ROTATION && item.animIn == "boomerang" ->
                    "($expr)+35*sin($eIn*3.141593)"
                channel == Channel.Y && item.animIn == "twirl_drop" ->
                    "($expr)-0.20*(1-$eIn)"
                channel == Channel.SCALE && item.animIn == "twirl_drop" ->
                    "($expr)*(0.6+0.4*$eIn)"
                channel == Channel.ROTATION && item.animIn == "twirl_drop" ->
                    "($expr)-180*(1-$eIn)"
                channel == Channel.Y && item.animIn == "fold" ->
                    "($expr)+0.06*(1-$eIn)"
                channel == Channel.SCALE && item.animIn == "fold" ->
                    "($expr)*(0.15+0.85*$eIn*$eIn)"
                channel == Channel.ROTATION && item.animIn == "fold" ->
                    "($expr)+18*(1-$eIn)"
                channel == Channel.X && item.animIn == "comet" ->
                    "($expr)-0.30*(1-$eIn)*(1-$eIn)"
                channel == Channel.Y && item.animIn == "comet" ->
                    "($expr)-0.18*(1-$eIn)*(1-$eIn)"
                channel == Channel.SCALE && item.animIn == "comet" ->
                    "($expr)*(0.4+0.6*$eIn)"
                channel == Channel.ROTATION && item.animIn == "comet" ->
                    "($expr)-40*(1-$eIn)"
                channel == Channel.Y && item.animIn == "jelly" ->
                    "($expr)+0.03*sin($eIn*9.424778)*(1-$eIn)"
                channel == Channel.SCALE && item.animIn == "jelly" ->
                    "($expr)*(1+0.35*sin($eIn*9.424778)*(1-$eIn))"
                channel == Channel.ROTATION && item.animIn == "jelly" ->
                    "($expr)+8*sin($eIn*9.424778)*(1-$eIn)"
                channel == Channel.X && item.animIn == "tornado" ->
                    "($expr)+0.10*(1-$eIn)*sin($eIn*12.566371)"
                channel == Channel.Y && item.animIn == "tornado" ->
                    "($expr)+0.05*(1-$eIn)*cos($eIn*12.566371)"
                channel == Channel.SCALE && item.animIn == "tornado" ->
                    "($expr)*(0.25+0.75*$eIn)"
                channel == Channel.ROTATION && item.animIn == "tornado" ->
                    "($expr)+360*(1-$eIn)"
                channel == Channel.X && item.animIn == "whip" ->
                    "($expr)+0.09*sin($eIn*6.283185)*(1-$eIn)"
                channel == Channel.SCALE && item.animIn == "whip" ->
                    "($expr)*(1-0.25*sin($eIn*3.141593))"
                channel == Channel.ROTATION && item.animIn == "whip" ->
                    "($expr)-55*sin($eIn*6.283185)*(1-$eIn)"
                channel == Channel.Y && item.animIn == "slide_up" ->
                    "($expr)+(1-$eIn)*${f(SLIDE_Y_FRAC.toDouble())}"
                channel == Channel.Y && item.animIn == "slide_down" ->
                    "($expr)-(1-$eIn)*${f(SLIDE_Y_FRAC.toDouble())}"
                channel == Channel.X && item.animIn == "slide_left" ->
                    "($expr)+(1-$eIn)*${f(SLIDE_X_FRAC.toDouble())}"
                channel == Channel.X && item.animIn == "slide_right" ->
                    "($expr)-(1-$eIn)*${f(SLIDE_X_FRAC.toDouble())}"
                else -> expr
            }
        }
        val eOut = animOutE()
        if (eOut != null) {
            expr = when {
                channel == Channel.OPACITY && item.animOut in FADE_IN_ANIMS ->
                    "($expr)*(1-$eOut)"
                channel == Channel.SCALE && item.animOut == "zoom" ->
                    "($expr)*(1-${f(1.0 - ZOOM_MIN)}*$eOut)"
                channel == Channel.SCALE && item.animOut == "pop" ->
                    "($expr)*(1+0.3*$eOut-$eOut*$eOut)"
                channel == Channel.SCALE && item.animOut == "spin" ->
                    "($expr)*(1-0.4*$eOut)"
                channel == Channel.SCALE && item.animOut == "shrink" ->
                    "($expr)*(1+0.8*$eOut)"
                channel == Channel.ROTATION && item.animOut == "spin" ->
                    "($expr)+120*$eOut"
                channel == Channel.Y && item.animOut == "bounce_drop" ->
                    "($expr)+0.22*abs(cos((1-$eOut)*4.712389))*$eOut"
                channel == Channel.Y && item.animOut == "rise_fade" ->
                    "($expr)-$eOut*${f(SLIDE_Y_FRAC.toDouble())}"
                channel == Channel.ROTATION && item.animOut == "swing" ->
                    "($expr)+22*sin($eOut*6.283185)*$eOut"
                channel == Channel.X && item.animOut == "shake" ->
                    "($expr)+0.03*sin($eOut*12.566371)*$eOut"
                channel == Channel.SCALE && item.animOut == "elastic" ->
                    "($expr)*(1+0.8*$eOut*cos($eOut*6.283185))"
                channel == Channel.X && item.animOut == "spiral" ->
                    "($expr)+0.06*$eOut*cos($eOut*6.283185)"
                channel == Channel.Y && item.animOut == "spiral" ->
                    "($expr)+0.06*$eOut*sin($eOut*6.283185)"
                channel == Channel.ROTATION && item.animOut == "spiral" ->
                    "($expr)+270*$eOut"
                channel == Channel.SCALE && item.animOut == "spiral" ->
                    "($expr)*(1-0.65*$eOut)"
                channel == Channel.X && item.animOut == "drift" ->
                    "($expr)+$eOut*0.14"
                channel == Channel.Y && item.animOut == "drift" ->
                    "($expr)-$eOut*0.10"
                channel == Channel.Y && item.animOut == "wave" ->
                    "($expr)+0.045*sin($eOut*9.424778)*$eOut"
                channel == Channel.ROTATION && item.animOut == "wave" ->
                    "($expr)+10*sin($eOut*9.424778)*$eOut"
                channel == Channel.X && item.animOut == "tilt" ->
                    "($expr)+0.10*$eOut"
                channel == Channel.ROTATION && item.animOut == "tilt" ->
                    "($expr)+32*$eOut"
                channel == Channel.SCALE && item.animOut == "tilt" ->
                    "($expr)*(1-0.25*$eOut)"
                channel == Channel.SCALE && item.animOut == "punch" ->
                    "($expr)*(1+0.9*$eOut*$eOut)"
                channel == Channel.SCALE && item.animOut == "flip" ->
                    "($expr)*(0.12+0.88*abs(2*$eOut-1))"
                channel == Channel.X && item.animOut == "arc" ->
                    "($expr)+0.16*$eOut"
                channel == Channel.Y && item.animOut == "arc" ->
                    "($expr)-0.10*sin($eOut*3.141593)"
                channel == Channel.SCALE && item.animOut == "arc" ->
                    "($expr)*(1-0.2*$eOut)"
                channel == Channel.X && item.animOut == "roll" ->
                    "($expr)+0.22*$eOut"
                channel == Channel.ROTATION && item.animOut == "roll" ->
                    "($expr)+180*$eOut"
                channel == Channel.SCALE && item.animOut == "heartbeat" ->
                    "($expr)*(1+0.22*abs(sin($eOut*6.283185))*$eOut)"
                channel == Channel.X && item.animOut == "zigzag" ->
                    "($expr)+0.05*sin($eOut*9.424778)*$eOut"
                channel == Channel.Y && item.animOut == "zigzag" ->
                    "($expr)-0.12*$eOut"
                channel == Channel.ROTATION && item.animOut == "zigzag" ->
                    "($expr)+8*sin($eOut*9.424778)*$eOut"
                channel == Channel.X && item.animOut == "orbit" ->
                    "($expr)+0.10*(1-cos($eOut*6.283185))*$eOut"
                channel == Channel.Y && item.animOut == "orbit" ->
                    "($expr)+0.07*sin($eOut*6.283185)*$eOut"
                channel == Channel.SCALE && item.animOut == "orbit" ->
                    "($expr)*(1-0.3*$eOut)"
                channel == Channel.ROTATION && item.animOut == "orbit" ->
                    "($expr)+45*sin($eOut*6.283185)*$eOut"
                channel == Channel.X && item.animOut == "swoop" ->
                    "($expr)+0.20*$eOut*$eOut"
                channel == Channel.Y && item.animOut == "swoop" ->
                    "($expr)-0.08*$eOut*$eOut"
                channel == Channel.SCALE && item.animOut == "swoop" ->
                    "($expr)*(1-0.4*$eOut)"
                channel == Channel.ROTATION && item.animOut == "swoop" ->
                    "($expr)+25*$eOut"
                channel == Channel.Y && item.animOut == "hang" ->
                    "($expr)-0.16*$eOut"
                channel == Channel.ROTATION && item.animOut == "hang" ->
                    "($expr)+28*sin($eOut*6.283185)*$eOut"
                channel == Channel.SCALE && item.animOut == "breathe" ->
                    "($expr)*(1-0.5*$eOut+0.18*sin($eOut*3.141593))"
                channel == Channel.SCALE && item.animOut == "stamp" ->
                    "($expr)*(1+1.4*$eOut*$eOut*$eOut)"
                channel == Channel.ROTATION && item.animOut == "stamp" ->
                    "($expr)+12*$eOut"
                channel == Channel.X && item.animOut == "boomerang" ->
                    "($expr)-0.16*sin($eOut*3.141593)"
                channel == Channel.Y && item.animOut == "boomerang" ->
                    "($expr)-0.06*sin($eOut*3.141593)"
                channel == Channel.SCALE && item.animOut == "boomerang" ->
                    "($expr)*(1-0.2*$eOut)"
                channel == Channel.ROTATION && item.animOut == "boomerang" ->
                    "($expr)-35*sin($eOut*3.141593)"
                channel == Channel.Y && item.animOut == "twirl_drop" ->
                    "($expr)-0.20*$eOut"
                channel == Channel.SCALE && item.animOut == "twirl_drop" ->
                    "($expr)*(1-0.4*$eOut)"
                channel == Channel.ROTATION && item.animOut == "twirl_drop" ->
                    "($expr)+180*$eOut"
                channel == Channel.Y && item.animOut == "fold" ->
                    "($expr)+0.06*$eOut"
                channel == Channel.SCALE && item.animOut == "fold" ->
                    "($expr)*(1-0.85*$eOut*$eOut)"
                channel == Channel.ROTATION && item.animOut == "fold" ->
                    "($expr)-18*$eOut"
                channel == Channel.X && item.animOut == "comet" ->
                    "($expr)+0.30*$eOut*$eOut"
                channel == Channel.Y && item.animOut == "comet" ->
                    "($expr)-0.18*$eOut*$eOut"
                channel == Channel.SCALE && item.animOut == "comet" ->
                    "($expr)*(1-0.6*$eOut*$eOut)"
                channel == Channel.ROTATION && item.animOut == "comet" ->
                    "($expr)+40*$eOut"
                channel == Channel.Y && item.animOut == "jelly" ->
                    "($expr)+0.03*sin($eOut*9.424778)*$eOut"
                channel == Channel.SCALE && item.animOut == "jelly" ->
                    "($expr)*(1+0.35*sin($eOut*9.424778)*$eOut)"
                channel == Channel.ROTATION && item.animOut == "jelly" ->
                    "($expr)+8*sin($eOut*9.424778)*$eOut"
                channel == Channel.X && item.animOut == "tornado" ->
                    "($expr)+0.10*$eOut*sin($eOut*12.566371)"
                channel == Channel.Y && item.animOut == "tornado" ->
                    "($expr)+0.05*$eOut*cos($eOut*12.566371)"
                channel == Channel.SCALE && item.animOut == "tornado" ->
                    "($expr)*(1-0.75*$eOut)"
                channel == Channel.ROTATION && item.animOut == "tornado" ->
                    "($expr)-360*$eOut"
                channel == Channel.X && item.animOut == "whip" ->
                    "($expr)+0.09*sin($eOut*6.283185)*$eOut"
                channel == Channel.SCALE && item.animOut == "whip" ->
                    "($expr)*(1-0.25*sin($eOut*3.141593))"
                channel == Channel.ROTATION && item.animOut == "whip" ->
                    "($expr)-55*sin($eOut*6.283185)*$eOut"
                channel == Channel.Y && item.animOut == "slide_up" ->
                    "($expr)-$eOut*${f(SLIDE_Y_FRAC.toDouble())}"
                channel == Channel.Y && item.animOut == "slide_down" ->
                    "($expr)+$eOut*${f(SLIDE_Y_FRAC.toDouble())}"
                channel == Channel.X && item.animOut == "slide_left" ->
                    "($expr)-$eOut*${f(SLIDE_X_FRAC.toDouble())}"
                channel == Channel.X && item.animOut == "slide_right" ->
                    "($expr)+$eOut*${f(SLIDE_X_FRAC.toDouble())}"
                else -> expr
            }
        }
        return when (channel) {
            Channel.OPACITY -> "clip($expr,0,1)"
            Channel.SCALE -> "max(0.05,$expr)"
            else -> expr
        }
    }

    /** قيمة قناة ثابتة إن لم تتغير (لخبزها في صورة التصدير). */
    fun constantValue(item: TextItem, channel: Channel): Float =
        if (item.keyframes.isEmpty()) baseValue(item, channel)
        else channelValue(item.keyframes.first(), channel)

    /**
     * أكبر شفافية ممكنة عبر حياة الكتلة (الحركة تخفض فقط). صفر يعني نصاً
     * غير مرئي أبداً: التصدير يتخطى رسمه وتركيبه كلياً بدل geq/overlay عبثاً.
     */
    fun maxOpacity(item: TextItem): Float =
        if (item.keyframes.isEmpty()) item.opacity
        else item.keyframes.maxOf { it.opacity }

    /**
     * خفض العيّنة الفائقة حتى يدخل صندوق المحتوى المدوّر كله ضمن [cap]px
     * في كل بُعد. بلا أرضية دنيا: نص ضخم (500 حرف/أسطر كثيرة/حجم أقصى)
     * كان ينتج Bitmap بعشرات آلاف البكسلات وينهار التصدير OOM.
     */
    fun fitSupersample(
        contentWidth: Float, contentHeight: Float,
        rotationDeg: Float, supersample: Float, cap: Float = 4096f
    ): Float {
        if (contentWidth <= 0f || contentHeight <= 0f || supersample <= 0f) {
            return supersample
        }
        val rad = Math.toRadians(rotationDeg.toDouble())
        val c = abs(cos(rad)).toFloat()
        val sn = abs(sin(rad)).toFloat()
        val boxW = contentWidth * c + contentHeight * sn
        val boxH = contentWidth * sn + contentHeight * c
        val maxBox = max(boxW, boxH)
        if (maxBox <= cap) return supersample
        return supersample * cap / maxBox
    }

    /**
     * أبعاد إخراج rotate في التصدير: أكبر صندوق مدوّر فعلياً عبر مجال
     * الدوران [minDeg]..[maxDeg] ومعامل الحجم الأقصى، بدل مربع قطر كامل
     * (نص عريض قصير بدوران صغير كان يُدوَّر في مربع 4096×4096 كل إطار).
     * القيم القصوى لـ w|cos|+h|sin| عند الطرفين أو عند زاوية القطر.
     */
    fun rotatedOutputSize(
        width: Int, height: Int, scaleFactor: Float,
        minDeg: Float, maxDeg: Float
    ): Pair<Int, Int> {
        val w = width * scaleFactor
        val h = height * scaleFactor
        val diagAngle = Math.toDegrees(kotlin.math.atan2(h.toDouble(), w.toDouble()))
        var bestW = 0.0
        var bestH = 0.0
        // مرشحات: الطرفان + زوايا القطر بكل أرباعها داخل المجال
        val candidates = mutableListOf(minDeg.toDouble(), maxDeg.toDouble())
        for (base in listOf(diagAngle, 90.0 - diagAngle, 90.0 + diagAngle, 180.0 - diagAngle, 180.0 + diagAngle, 270.0 - diagAngle, 270.0 + diagAngle, 360.0 - diagAngle)) {
            for (shift in listOf(-360.0, 0.0, 360.0)) {
                val a = base + shift
                if (a in minDeg.toDouble()..maxDeg.toDouble()) candidates += a
            }
        }
        for (deg in candidates) {
            val rad = Math.toRadians(deg)
            val c = abs(cos(rad))
            val sn = abs(sin(rad))
            bestW = max(bestW, w * c + h * sn)
            bestH = max(bestH, w * sn + h * c)
        }
        // +2 هامش تقريب scale/rotate حتى لا يُقصّ طرف
        return ceil(bestW).toInt().coerceAtLeast(2) + 2 to
            ceil(bestH).toInt().coerceAtLeast(2) + 2
    }

    fun approxEqual(a: Float, b: Float): Boolean = abs(a - b) < 0.001f
}
