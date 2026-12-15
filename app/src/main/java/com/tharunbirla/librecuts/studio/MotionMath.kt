package com.tharunbirla.librecuts.studio

import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/**
 * حساب حركة الكاميرا وكي فريم المقطع والمؤثرات المرئية (2.3،
 * نقي قابل لاختبار وحدة): نفس الصيغ تخدم شييدر معاينة
 * الفيديو ورسم معاينة الصورة وتعبيرات FFmpeg في التصدير.
 *
 * الوضع: الإطار المؤلَّف كله (محتوى + هوامش إطار 2.1) يتحرك
 * كطبقة فوق خلفية صلبة (لون خلفية الإطار إن كانت صلبة وإلا
 * سوداء): مركز كسور من الإخراج، وحجم مضاعف، ودوران، وشفافية.
 * الكي فريم اليدوي أساس، وحركة الكاميرا الجاهزة تُركّب فوقه
 * (موضع جمعاً وحجم ضرباً ودوران جمعاً)، والاهتزاز إزاحة
 * جيبية في الموضع نفسه معاينة وتصديراً.
 *
 * المؤثرات بأسماء وصفية صادقة. المطابق حسابياً بين المعاينة
 * والتصدير: الاهتزاز والوميض والمرآة والانقسام والموجة
 * والظل المزدوج. التقريبي المُعلن في اللوحة: حبيبات الفيلم
 * (نمط عشوائي مختلف)، ضبابية الحركة (معاينة اتجاهية مقابل
 * خلط إطارات متتابعة في التصدير)، التوهج (نصف قطر مختلف)،
 * والخطوط القديمة (مجال لمعان التصدير مقابل RGB المعاينة).
 */
object MotionMath {

    data class CameraDef(val id: String, val name: String)
    data class EffectDef(
        val id: String,
        val name: String,
        /** ملاحظة صدق تظهر في اللوحة عند اختيار المؤثر. */
        val note: String
    )

    val CAMERAS = listOf(
        CameraDef("none", "بلا حركة"),
        CameraDef("zoom_in", "تقريب تدريجي"),
        CameraDef("zoom_out", "إبعاد تدريجي"),
        CameraDef("pan_right", "انزلاق المحتوى لليمين"),
        CameraDef("pan_left", "انزلاق المحتوى لليسار"),
        CameraDef("pan_up", "انزلاق المحتوى لأعلى"),
        CameraDef("pan_down", "انزلاق المحتوى لأسفل"),
        CameraDef("rotate", "دوران خفيف")
    )

    val EFFECTS = listOf(
        EffectDef("none", "بلا مؤثر", ""),
        EffectDef(
            "shake", "اهتزاز",
            "اهتزاز جيبي بنفس الصيغة في المعاينة والتصدير، " +
                "مع تكبير تعويضي حتى لا تظهر حواف فارغة."
        ),
        EffectDef(
            "flash", "وميض",
            "نبضات إضاءة دورية بنفس الصيغة في المعاينة والتصدير."
        ),
        EffectDef(
            "motion_blur", "ضبابية حركة تقريبية",
            "تقريبية: المعاينة تمويه اتجاهي، والتصدير يخلط " +
                "إطارات متتابعة فقد يتأخر أثرها أجزاء إطار."
        ),
        EffectDef(
            "grain", "حبيبات فيلم",
            "تقريبية: نمط الحبيبات العشوائي يختلف بين " +
                "المعاينة والتصدير، والقوة نفسها."
        ),
        EffectDef(
            "old_lines", "خطوط قديمة",
            "خطوط مسح وشريط متحرك؛ فرق بسيط ممكن بين " +
                "المعاينة والتصدير لاختلاف مجال اللمعان."
        ),
        EffectDef(
            "glow", "توهج",
            "تقريبي: نصف قطر التوهج في المعاينة أقصر منه " +
                "في التصدير."
        ),
        EffectDef(
            "ghost", "ظل مزدوج",
            "نسخة شفافة مزاحة أفقياً فوق الأصل، بنفس " +
                "الإزاحة والشفافية معاينة وتصديراً."
        ),
        EffectDef(
            "mirror", "مرآة",
            "النصف الأيمن انعكاس الأيسر، والقوة تمزجه مع الأصل."
        ),
        EffectDef(
            "split", "انقسام مزدوج",
            "الإطار كاملاً مضغوطاً في كل نصف، والقوة تمزجه مع الأصل."
        ),
        EffectDef(
            "wave", "موجة خفيفة",
            "إزاحة جيبية أفقية بنفس الصيغة معاينة وتصديراً؛ " +
                "قد يبطئ التصدير على دقة عالية."
        )
    )

    fun cameraById(id: String?): CameraDef =
        CAMERAS.firstOrNull { it.id == id } ?: CAMERAS[0]

    fun effectById(id: String?): EffectDef =
        EFFECTS.firstOrNull { it.id == id } ?: EFFECTS[0]

    fun motionOf(clip: VideoClip): ClipMotion =
        clip.motion?.deepCopy() ?: ClipMotion()

    fun isEmpty(m: ClipMotion?): Boolean = m == null ||
        (cameraById(m.camera).id == "none" &&
            effectById(m.effect).id == "none" &&
            m.keyframes.isEmpty() &&
            // قوة/مدة مضبوطة قبل اختيار كاميرا/مؤثر تبقى
            // محفوظة ولا يبتلعها التطبيع فيقفز المنزلق
            m.cameraStrength == 0.5f && m.effectStrength == 0.5f &&
            m.cameraDurationMs == 0L)

    /** للمقطع أي أثر مرئي فعلي (حركة أو مؤثر بقوة أو كي فريم). */
    fun isActive(clip: VideoClip): Boolean {
        val m = clip.motion ?: return false
        if (m.keyframes.isNotEmpty()) return true
        if (cameraById(m.camera).id != "none" &&
            sane(m.cameraStrength) > 0.001f
        ) return true
        return effectById(m.effect).id != "none" &&
            sane(m.effectStrength) > 0.001f
    }

    /** وضع الإطار المؤلَّف عند إزاحة داخل المقطع. */
    data class Pose(
        val xFrac: Float = 0.5f,
        val yFrac: Float = 0.5f,
        val scale: Float = 1f,
        val rotationDeg: Float = 0f,
        val opacity: Float = 1f
    ) {
        val isIdentity: Boolean
            get() = abs(xFrac - 0.5f) < 0.0005f &&
                abs(yFrac - 0.5f) < 0.0005f &&
                abs(scale - 1f) < 0.0005f &&
                abs(rotationDeg) < 0.01f &&
                opacity > 0.999f
    }

    private fun sane(v: Float): Float = if (v.isFinite()) v else 0f

    fun smooth(u: Double): Double {
        val x = u.coerceIn(0.0, 1.0)
        return x * x * (3.0 - 2.0 * x)
    }

    /** مدة حركة الكاميرا الفعّالة: 0 أو أطول من المقطع = كامله. */
    fun cameraDurationMs(clip: VideoClip): Long {
        val m = clip.motion ?: return clip.durationMs
        val dur = clip.durationMs
        return if (m.cameraDurationMs <= 0L) dur
        else min(m.cameraDurationMs, dur).coerceAtLeast(1L)
    }

    /** تقدّم حركة الكاميرا الناعم 0..1 عند إزاحة داخل المقطع. */
    fun cameraProgress(clip: VideoClip, offsetMs: Long): Double {
        val dur = cameraDurationMs(clip)
        if (dur <= 0L) return 1.0
        return smooth(offsetMs.toDouble() / dur)
    }

    /**
     * مساهمة الكاميرا وحدها في الوضع (بلا كي فريم ولا اهتزاز):
     * تقريب/إبعاد حتى +60% عند قوة كاملة، انزلاق ±9% من
     * الإطار مع تكبير تعويضي 35%، دوران ±4° مع تعويض 12%.
     */
    fun cameraPose(clip: VideoClip, offsetMs: Long): Pose {
        val m = clip.motion ?: return Pose()
        val s = sane(m.cameraStrength).coerceIn(0f, 1f).toDouble()
        if (s <= 0.001) return Pose()
        val u = cameraProgress(clip, offsetMs)
        return when (cameraById(m.camera).id) {
            "zoom_in" -> Pose(scale = (1.0 + 0.6 * s * u).toFloat())
            "zoom_out" -> Pose(scale = (1.0 + 0.6 * s * (1.0 - u)).toFloat())
            "pan_right" -> Pose(
                xFrac = (0.5 + (u - 0.5) * 0.18 * s).toFloat(),
                scale = (1.0 + 0.35 * s).toFloat()
            )
            "pan_left" -> Pose(
                xFrac = (0.5 - (u - 0.5) * 0.18 * s).toFloat(),
                scale = (1.0 + 0.35 * s).toFloat()
            )
            "pan_up" -> Pose(
                yFrac = (0.5 - (u - 0.5) * 0.18 * s).toFloat(),
                scale = (1.0 + 0.35 * s).toFloat()
            )
            "pan_down" -> Pose(
                yFrac = (0.5 + (u - 0.5) * 0.18 * s).toFloat(),
                scale = (1.0 + 0.35 * s).toFloat()
            )
            "rotate" -> Pose(
                scale = (1.0 + 0.12 * s).toFloat(),
                rotationDeg = ((u - 0.5) * 8.0 * s).toFloat()
            )
            else -> Pose()
        }
    }

    /** وضع الكي فريم اليدوي وحده (استيفاء خطي، ثبات عند الطرفين). */
    fun keyframePose(clip: VideoClip, offsetMs: Long): Pose {
        val kfs = clip.motion?.keyframes
            ?.filter { it.offsetMs.isFiniteOffset() }
            ?.sortedBy { it.offsetMs }
            ?: return Pose()
        if (kfs.isEmpty()) return Pose()
        fun of(kf: ClipKeyframe) = Pose(
            xFrac = sane(kf.xFrac).coerceIn(-0.5f, 1.5f),
            yFrac = sane(kf.yFrac).coerceIn(-0.5f, 1.5f),
            scale = sane(kf.scale).coerceIn(0.1f, 3f),
            rotationDeg = sane(kf.rotationDeg).coerceIn(-360f, 360f),
            opacity = sane(kf.opacity).coerceIn(0f, 1f)
        )
        if (offsetMs <= kfs.first().offsetMs) return of(kfs.first())
        if (offsetMs >= kfs.last().offsetMs) return of(kfs.last())
        for (i in 0 until kfs.lastIndex) {
            val a = kfs[i]
            val b = kfs[i + 1]
            if (offsetMs in a.offsetMs..b.offsetMs) {
                val span = (b.offsetMs - a.offsetMs).toDouble()
                val t = if (span <= 0.0) 1.0
                else (offsetMs - a.offsetMs) / span
                val pa = of(a)
                val pb = of(b)
                fun lerp(x: Float, y: Float) =
                    (x + (y - x) * t).toFloat()
                return Pose(
                    xFrac = lerp(pa.xFrac, pb.xFrac),
                    yFrac = lerp(pa.yFrac, pb.yFrac),
                    scale = lerp(pa.scale, pb.scale),
                    rotationDeg = lerp(pa.rotationDeg, pb.rotationDeg),
                    opacity = lerp(pa.opacity, pb.opacity)
                )
            }
        }
        return of(kfs.last())
    }

    private fun Long.isFiniteOffset(): Boolean = this in -3_600_000L..3_600_000L

    /**
     * إزاحة الاهتزاز (كسور إطار) عند زمن داخل المقطع بالثواني:
     * جيبيتان بترددين مختلفين حتى لا يبدو منتظماً، وسعة حتى
     * 2.5% أفقياً و1.8% عمودياً عند قوة كاملة.
     */
    fun shakeOffset(clip: VideoClip, offsetMs: Long): Pair<Float, Float> {
        val m = clip.motion ?: return 0f to 0f
        if (effectById(m.effect).id != "shake") return 0f to 0f
        val s = sane(m.effectStrength).coerceIn(0f, 1f)
        if (s <= 0.001f) return 0f to 0f
        val t = offsetMs / 1000.0
        val dx = 0.025 * s * sin(2.0 * PI * 7.0 * t)
        val dy = 0.018 * s * sin(2.0 * PI * 9.3 * t + 1.7)
        return dx.toFloat() to dy.toFloat()
    }

    /** تكبير تعويضي للاهتزاز حتى لا تنكشف حواف فارغة. */
    fun shakeScale(clip: VideoClip): Float {
        val m = clip.motion ?: return 1f
        if (effectById(m.effect).id != "shake") return 1f
        val s = sane(m.effectStrength).coerceIn(0f, 1f)
        return 1f + 0.07f * s
    }

    /** الوضع الكامل: كي فريم ∘ كاميرا ∘ اهتزاز. */
    fun poseAt(clip: VideoClip, offsetMs: Long): Pose {
        val kf = keyframePose(clip, offsetMs)
        val cam = cameraPose(clip, offsetMs)
        val (sx, sy) = shakeOffset(clip, offsetMs)
        return Pose(
            xFrac = kf.xFrac + (cam.xFrac - 0.5f) + sx,
            yFrac = kf.yFrac + (cam.yFrac - 0.5f) + sy,
            scale = (kf.scale * cam.scale * shakeScale(clip))
                .coerceIn(0.05f, 4f),
            rotationDeg = kf.rotationDeg + cam.rotationDeg,
            opacity = kf.opacity
        )
    }

    /** هل الوضع ثابت طوال المقطع (لا كاميرا متحركة ولا كي فريم متغير)؟ */
    fun poseIsConstant(clip: VideoClip): Boolean {
        val m = clip.motion ?: return true
        if (effectById(m.effect).id == "shake" &&
            sane(m.effectStrength) > 0.001f
        ) return false
        val camId = cameraById(m.camera).id
        if (camId != "none" && sane(m.cameraStrength) > 0.001f) {
            // انزلاق/دوران/تقريب كلها تتقدم مع الزمن
            return false
        }
        val kfs = m.keyframes
        if (kfs.size < 2) return true
        val first = kfs.first()
        return kfs.all {
            it.xFrac == first.xFrac && it.yFrac == first.yFrac &&
                it.scale == first.scale &&
                it.rotationDeg == first.rotationDeg &&
                it.opacity == first.opacity
        }
    }

    /**
     * هندسة الوضع ثابتة (موضع/حجم/دوران) ولو تغيّرت الشفافية:
     * تصديرها بلا scale/rotate متغيرين لكل إطار، والشفافية
     * وحدها متغيرة. مراجعة 2.3: شفافية فقط كانت تدفع لوحة
     * دوران قطرية عملاقة كل إطار بلا أي دوران.
     */
    fun geometryIsConstant(clip: VideoClip): Boolean {
        val m = clip.motion ?: return true
        if (effectById(m.effect).id == "shake" &&
            sane(m.effectStrength) > 0.001f
        ) return false
        if (cameraById(m.camera).id != "none" &&
            sane(m.cameraStrength) > 0.001f
        ) return false
        val kfs = m.keyframes
        if (kfs.size < 2) return true
        val first = kfs.first()
        return kfs.all {
            it.xFrac == first.xFrac && it.yFrac == first.yFrac &&
                it.scale == first.scale &&
                it.rotationDeg == first.rotationDeg
        }
    }

    /** دوران الوضع صفر طوال المقطع (لا rotate في التصدير). */
    fun rotationIsZero(clip: VideoClip): Boolean {
        val m = clip.motion ?: return true
        if (cameraById(m.camera).id == "rotate" &&
            sane(m.cameraStrength) > 0.001f
        ) return false
        return m.keyframes.all { abs(sane(it.rotationDeg)) < 0.01f }
    }

    /** حجم الوضع ثابت (انزلاق/دوران/اهتزاز تعويضها ثابت). */
    fun scaleIsConstant(clip: VideoClip): Boolean {
        val m = clip.motion ?: return true
        val camId = cameraById(m.camera).id
        if ((camId == "zoom_in" || camId == "zoom_out") &&
            sane(m.cameraStrength) > 0.001f
        ) return false
        val kfs = m.keyframes
        if (kfs.size < 2) return true
        val first = kfs.first().scale
        return kfs.all { it.scale == first }
    }

    /** أقصى شفافية وضع في المقطع (لاستبعاد غير المرئي كلياً). */
    fun maxOpacity(clip: VideoClip): Float {
        val kfs = clip.motion?.keyframes ?: return 1f
        if (kfs.isEmpty()) return 1f
        return kfs.maxOf { sane(it.opacity).coerceIn(0f, 1f) }
    }

    /** مقدار الوميض المضاف 0..0.8 عند إزاحة داخل المقطع. */
    fun flashAmount(clip: VideoClip, offsetMs: Long): Float {
        val m = clip.motion ?: return 0f
        if (effectById(m.effect).id != "flash") return 0f
        val s = sane(m.effectStrength).coerceIn(0f, 1f)
        val t = offsetMs / 1000.0
        val pulse = max(0.0, sin(2.0 * PI * 2.0 * t)).pow(8.0)
        return (0.8 * s * pulse).toFloat()
    }

    /** لون خلفية الوضع: صلب الإطار إن كان صلباً وإلا أسود. */
    fun poseBgColor(project: StudioProject, clip: VideoClip): Int {
        val (outW, outH) = FrameMath.outputSize(project)
        val eff = FrameMath.effective(clip, outW, outH)
        return if (eff.bg == "blur" || eff.bg == "gradient") {
            0xFF000000.toInt()
        } else {
            FrameMath.solidColor(eff)
        }
    }

    /** توقيع حركة لذاكرة معاينة الصورة (بلا زمن). */
    fun signature(clip: VideoClip): String {
        val m = clip.motion ?: return "none"
        return listOf(
            m.camera, m.cameraStrength.toString(),
            m.cameraDurationMs.toString(), m.effect,
            m.effectStrength.toString(),
            m.keyframes.joinToString(",") {
                "${it.offsetMs}:${it.xFrac}:${it.yFrac}:" +
                    "${it.scale}:${it.rotationDeg}:${it.opacity}"
            }
        ).joinToString("|")
    }

    // ---------- تعبيرات FFmpeg (t بالثواني داخل المقطع) ----------

    private fun f(v: Double): String = String.format(Locale.US, "%.6f", v)

    /** تعبير تقدّم الكاميرا الناعم smoothstep(clip(t/المدة)). */
    private fun progressExpr(clip: VideoClip): String {
        val dur = cameraDurationMs(clip) / 1000.0
        val u = "clip(t/${f(max(0.001, dur))},0,1)"
        return "(($u)*($u)*(3-2*($u)))"
    }

    /** تعبير قناة كي فريم خطي متقطع (ثبات عند الطرفين). */
    private fun keyframeExpr(
        clip: VideoClip, pick: (ClipKeyframe) -> Float, base: Float,
        lo: Float, hi: Float
    ): String {
        // قيم مقصوصة كمعاينة keyframePose حرفياً حتى لو وصل
        // التصدير بلا normalize (مسودة مصنوعة): تعبير x=9 كان
        // يرمي الإطار خارجاً بينما المعاينة تقصّه عند 1.5.
        // المكررة الإزاحة: الأولى تفوز كالمعاينة والتطبيع
        val kfs = clip.motion?.keyframes?.sortedBy { it.offsetMs }
            ?.distinctBy { it.offsetMs }
            ?: return f(base.toDouble())
        if (kfs.isEmpty()) return f(base.toDouble())
        fun v(kf: ClipKeyframe) =
            sane(pick(kf)).coerceIn(lo, hi).toDouble()
        var expr = f(v(kfs.last()))
        for (i in kfs.lastIndex - 1 downTo 0) {
            val a = kfs[i]
            val b = kfs[i + 1]
            val ta = a.offsetMs / 1000.0
            val tb = b.offsetMs / 1000.0
            val lerp = if (tb > ta) {
                "(${f(v(a))}+(${f(v(b))}-${f(v(a))})" +
                    "*(t-${f(ta)})/${f(tb - ta)})"
            } else f(v(b))
            expr = "if(lt(t,${f(tb)}),$lerp,$expr)"
        }
        val first = kfs.first()
        if (first.offsetMs > 0L) {
            expr = "if(lt(t,${f(first.offsetMs / 1000.0)})," +
                "${f(v(first))},$expr)"
        }
        return expr
    }

    /** مساهمة الكاميرا في قناة (x/y/scale/rot) كتعبير أو null. */
    private fun cameraExpr(clip: VideoClip, channel: String): String? {
        val m = clip.motion ?: return null
        val s = sane(m.cameraStrength).coerceIn(0f, 1f).toDouble()
        if (s <= 0.001) return null
        val u = progressExpr(clip)
        return when (cameraById(m.camera).id) {
            "zoom_in" -> if (channel == "scale") {
                "(1+${f(0.6 * s)}*$u)"
            } else null
            "zoom_out" -> if (channel == "scale") {
                "(1+${f(0.6 * s)}*(1-$u))"
            } else null
            "pan_right" -> when (channel) {
                "x" -> "(($u-0.5)*${f(0.18 * s)})"
                "scale" -> f(1.0 + 0.35 * s)
                else -> null
            }
            "pan_left" -> when (channel) {
                "x" -> "(-($u-0.5)*${f(0.18 * s)})"
                "scale" -> f(1.0 + 0.35 * s)
                else -> null
            }
            "pan_up" -> when (channel) {
                "y" -> "(-($u-0.5)*${f(0.18 * s)})"
                "scale" -> f(1.0 + 0.35 * s)
                else -> null
            }
            "pan_down" -> when (channel) {
                "y" -> "(($u-0.5)*${f(0.18 * s)})"
                "scale" -> f(1.0 + 0.35 * s)
                else -> null
            }
            "rotate" -> when (channel) {
                "rot" -> "(($u-0.5)*${f(8.0 * s)})"
                "scale" -> f(1.0 + 0.12 * s)
                else -> null
            }
            else -> null
        }
    }

    private fun shakeExpr(clip: VideoClip, channel: String): String? {
        val m = clip.motion ?: return null
        if (effectById(m.effect).id != "shake") return null
        val s = sane(m.effectStrength).coerceIn(0f, 1f).toDouble()
        if (s <= 0.001) return null
        return if (channel == "x") {
            "(${f(0.025 * s)}*sin(${f(2.0 * PI * 7.0)}*t))"
        } else {
            "(${f(0.018 * s)}*sin(${f(2.0 * PI * 9.3)}*t+1.7))"
        }
    }

    /** تعبير مركز x كسراً من عرض الإخراج. */
    fun xExpression(clip: VideoClip): String {
        var expr = keyframeExpr(clip, { it.xFrac }, 0.5f, -0.5f, 1.5f)
        cameraExpr(clip, "x")?.let { expr = "($expr+$it)" }
        shakeExpr(clip, "x")?.let { expr = "($expr+$it)" }
        return expr
    }

    /** تعبير مركز y كسراً من ارتفاع الإخراج. */
    fun yExpression(clip: VideoClip): String {
        var expr = keyframeExpr(clip, { it.yFrac }, 0.5f, -0.5f, 1.5f)
        cameraExpr(clip, "y")?.let { expr = "($expr+$it)" }
        shakeExpr(clip, "y")?.let { expr = "($expr+$it)" }
        return expr
    }

    /** تعبير مضاعف الحجم (كي فريم × كاميرا × تعويض اهتزاز). */
    fun scaleExpression(clip: VideoClip): String {
        var expr = keyframeExpr(clip, { it.scale }, 1f, 0.1f, 3f)
        cameraExpr(clip, "scale")?.let { expr = "($expr*$it)" }
        val ss = shakeScale(clip)
        if (ss > 1.0005f) expr = "($expr*${f(ss.toDouble())})"
        return "clip($expr,0.05,4)"
    }

    /** تعبير الدوران بالراديان (لـrotate في FFmpeg). */
    fun rotationRadExpression(clip: VideoClip): String {
        var expr = keyframeExpr(clip, { it.rotationDeg }, 0f, -360f, 360f)
        cameraExpr(clip, "rot")?.let { expr = "($expr+$it)" }
        return "(($expr)*${f(PI / 180.0)})"
    }

    /** تعبير الشفافية 0..1. */
    fun opacityExpression(clip: VideoClip): String =
        "clip(${keyframeExpr(clip, { it.opacity }, 1f, 0f, 1f)},0,1)"

    /** هل تتغير الشفافية مع الزمن (تحتاج geq لا ثابتاً)؟ */
    fun opacityVaries(clip: VideoClip): Boolean {
        val kfs = clip.motion?.keyframes ?: return false
        if (kfs.size < 2) return false
        val first = kfs.first().opacity
        return kfs.any { abs(it.opacity - first) > 0.001f }
    }

    /** أقصى حجم وضع تقريبي لتحديد لوحة دوران التصدير. */
    fun maxScale(clip: VideoClip): Float {
        val m = clip.motion ?: return 1f
        val kfMax = m.keyframes.maxOfOrNull {
            sane(it.scale).coerceIn(0.1f, 3f)
        } ?: 1f
        val s = sane(m.cameraStrength).coerceIn(0f, 1f)
        val camMax = when (cameraById(m.camera).id) {
            "zoom_in", "zoom_out" -> 1f + 0.6f * s
            "pan_right", "pan_left", "pan_up", "pan_down" -> 1f + 0.35f * s
            "rotate" -> 1f + 0.12f * s
            else -> 1f
        }
        return (kfMax * camMax * shakeScale(clip)).coerceIn(0.05f, 4f)
    }

    /** إزاحة الظل المزدوج بالبكسل لعرض إخراج [outW]. */
    fun ghostShiftPx(clip: VideoClip, outW: Int): Int {
        val s = sane(clip.motion?.effectStrength ?: 0f).coerceIn(0f, 1f)
        return max(1, (0.04f * s * outW).toInt())
            .coerceAtMost(max(1, outW / 2))
    }

    /** شفافية نسخة الظل المزدوج. */
    fun ghostAlpha(clip: VideoClip): Float =
        0.45f * sane(clip.motion?.effectStrength ?: 0f).coerceIn(0f, 1f)

    /** سعة الموجة بالبكسل لارتفاع إخراج [outH]. */
    fun waveAmpPx(clip: VideoClip, outH: Int): Double {
        val s = sane(clip.motion?.effectStrength ?: 0f).coerceIn(0f, 1f)
        return 0.033 * s * outH
    }
}
