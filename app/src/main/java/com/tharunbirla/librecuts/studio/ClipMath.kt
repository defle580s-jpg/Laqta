package com.tharunbirla.librecuts.studio

import java.util.Locale
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max

/**
 * حسابات المقاطع الرئيسية النقية (1.6) — نفس الصيغ في المعاينة والتصدير:
 * قص + سرعة ثابتة/منحنى نقاط + عكس + تجميد + صورة بمدة قابلة.
 *
 * التعريفات: «مسافة المصدر» d من 0 إلى طول الجزء المقصوص باتجاه التشغيل
 * (في العكس: d=0 عند نهاية الجزء وتتقدم نحو بدايته). منحنى السرعة نقاط
 * (u كسر من d، سرعة) باستيفاء خطي، وزمن المشروع تكامل d/s(u) تحليلياً:
 * لقطعة سرعتها من a إلى b على مسافة L: الزمن = L*ln(b/a)/(b-a).
 */
object ClipMath {

    const val MIN_SPEED = 0.1f
    const val MAX_SPEED = 5f
    const val MIN_CLIP_MS = 100L
    const val MAX_FREEZE_MS = 60_000L
    const val MAX_IMAGE_MS = 120_000L

    /** طول جزء المصدر المقصوص (للفيديو) بالملي ثانية. */
    fun sourceLenMs(clip: VideoClip): Long {
        val end = if (clip.trimEndMs > clip.trimStartMs) clip.trimEndMs
            else clip.sourceDurationMs
        return max(0L, end - clip.trimStartMs)
    }

    fun isFreeze(clip: VideoClip): Boolean = clip.freezeDurationMs > 0L && !clip.isImage

    /** مدة المقطع على الخط الزمني بعد القص والسرعة والمنحنى والتجميد. */
    fun timelineDurationMs(clip: VideoClip): Long = when {
        clip.isImage -> max(MIN_CLIP_MS, imageDurationMs(clip))
        isFreeze(clip) -> clip.freezeDurationMs.coerceIn(MIN_CLIP_MS, MAX_FREEZE_MS)
        else -> {
            val len = sourceLenMs(clip)
            if (len <= 0L) MIN_CLIP_MS
            else max(MIN_CLIP_MS, kotlin.math.round(sourceToProjectMs(clip, len.toDouble())).toLong())
        }
    }

    /** مدة عرض الصورة: trimEnd-trimStart إن حُددا وإلا مدة المصدر الاسمية. */
    fun imageDurationMs(clip: VideoClip): Long {
        val trimmed = if (clip.trimEndMs > clip.trimStartMs)
            clip.trimEndMs - clip.trimStartMs else clip.sourceDurationMs
        return trimmed.coerceIn(MIN_CLIP_MS, MAX_IMAGE_MS)
    }

    /** نقاط منحنى فعّالة مرتبة تشمل الطرفين u=0 وu=1 (فارغة = سرعة ثابتة). */
    fun curvePoints(clip: VideoClip): List<SpeedPoint> {
        val pts = clip.speedPoints
            .filter { it.u.isFinite() && it.speed.isFinite() }
            .map {
                SpeedPoint(
                    it.u.coerceIn(0f, 1f),
                    it.speed.coerceIn(MIN_SPEED, MAX_SPEED)
                )
            }
            .sortedBy { it.u }
            .distinctBy { it.u }
        if (pts.size < 2) return emptyList()
        val result = pts.toMutableList()
        if (result.first().u > 0f) result.add(0, SpeedPoint(0f, result.first().speed))
        if (result.last().u < 1f) result.add(SpeedPoint(1f, result.last().speed))
        // منحنى مسطّح (كل نقاطه بسرعة واحدة) يبقى منحنى: سرعته هي
        // سرعة النقاط لا clip.speed، وإسقاطه كان يغيّر المدة فجأة
        return result
    }

    fun hasCurve(clip: VideoClip): Boolean = curvePoints(clip).isNotEmpty()

    /** السرعة اللحظية عند كسر u من مسافة المصدر. */
    fun speedAtU(clip: VideoClip, u: Double): Float {
        val pts = curvePoints(clip)
        if (pts.isEmpty()) return finiteSpeed(clip.speed)
        val x = u.coerceIn(0.0, 1.0)
        for (i in 0 until pts.lastIndex) {
            val a = pts[i]
            val b = pts[i + 1]
            if (x <= b.u) {
                val span = (b.u - a.u).toDouble()
                if (span <= 0.0) return b.speed
                val t = (x - a.u) / span
                return (a.speed + (b.speed - a.speed) * t).toFloat()
            }
        }
        return pts.last().speed
    }

    /**
     * أصغر طول مصدر يجب بقاؤه عند قصّ جهة التشغيل حتى لا تنزل مدة
     * الخط الزمني عن [MIN_CLIP_MS]: الحدّ زمني لا مصدري، فمقطع
     * 150ms عند ×0.1 (1500ms على الخط) يجوز قصّه لبقاء 50ms مصدر
     * (500ms خط) ولا يُحبس عند 100ms مصدر. [fromStart] الباقي ذيل
     * الجزء، وإلا رأسه، وخريطة السرعة الباقية هي ما يُقاس عليه.
     * إن كانت المدة الحالية أصلاً ≤ الحد فلا تقصير (يبقى الكل).
     */
    fun minRetainedSourceMs(clip: VideoClip, fromStart: Boolean): Long {
        val len = sourceLenMs(clip)
        if (len <= 0L) return 0L
        val total = sourceToProjectMs(clip, len.toDouble())
        if (total <= MIN_CLIP_MS.toDouble()) return len
        return if (fromStart) {
            // أقصى قصّ من الرأس: زمنه على الخط ≤ total-MIN
            val maxShorten = projectToSourceMs(
                clip, total - MIN_CLIP_MS
            ).toLong()
            (len - maxShorten).coerceIn(1L, len)
        } else {
            // الباقي رأسٌ مدته على الخط MIN بالضبط
            kotlin.math.ceil(projectToSourceMs(clip, MIN_CLIP_MS.toDouble()) - 1e-6)
                .toLong().coerceIn(1L, len)
        }
    }

    /** السرعة اللحظية عند إزاحة مشروع داخل المقطع. */
    fun speedAtProjectOffset(clip: VideoClip, offsetMs: Long): Float {
        if (clip.isImage || isFreeze(clip)) return 1f
        val len = sourceLenMs(clip).toDouble()
        if (len <= 0.0) return 1f
        val d = projectToSourceMs(clip, offsetMs.toDouble())
        return speedAtU(clip, d / len)
    }

    /** زمن مشروع (ms) يقابل مسافة مصدر [dMs] من بداية التشغيل. */
    fun sourceToProjectMs(clip: VideoClip, dMs: Double): Double {
        val len = sourceLenMs(clip).toDouble()
        if (len <= 0.0) return 0.0
        val d = dMs.coerceIn(0.0, len)
        val pts = curvePoints(clip)
        if (pts.isEmpty()) {
            return d / finiteSpeed(clip.speed)
        }
        var elapsed = 0.0
        for (i in 0 until pts.lastIndex) {
            val a = pts[i]
            val b = pts[i + 1]
            val segStart = a.u * len
            val segEnd = b.u * len
            val segLen = segEnd - segStart
            if (segLen <= 0.0) continue
            if (d >= segEnd) {
                elapsed += segmentTime(segLen, a.speed.toDouble(), b.speed.toDouble())
            } else {
                val x = d - segStart
                val speedAtX = a.speed + (b.speed - a.speed) * (x / segLen)
                elapsed += segmentTime(x, a.speed.toDouble(), speedAtX)
                return elapsed
            }
        }
        return elapsed
    }

    /** مسافة مصدر (ms) تقابل إزاحة مشروع [offsetMs] داخل المقطع. */
    fun projectToSourceMs(clip: VideoClip, offsetMs: Double): Double {
        val len = sourceLenMs(clip).toDouble()
        if (len <= 0.0) return 0.0
        val pts = curvePoints(clip)
        if (pts.isEmpty()) {
            val speed = finiteSpeed(clip.speed).toDouble()
            return (offsetMs * speed).coerceIn(0.0, len)
        }
        var remaining = max(0.0, offsetMs)
        for (i in 0 until pts.lastIndex) {
            val a = pts[i]
            val b = pts[i + 1]
            val segStart = a.u * len
            val segLen = (b.u - a.u) * len
            if (segLen <= 0.0) continue
            val segTime = segmentTime(segLen, a.speed.toDouble(), b.speed.toDouble())
            if (remaining >= segTime) {
                remaining -= segTime
            } else {
                // عكس التكامل: x = a*(exp(k*t)-1)/k حيث k=(b-a)/segLen
                val k = (b.speed - a.speed).toDouble() / segLen
                val x = if (kotlin.math.abs(k) < 1e-12) {
                    remaining * a.speed
                } else {
                    a.speed * (exp(k * remaining) - 1.0) / k
                }
                return (segStart + x).coerceIn(0.0, len)
            }
        }
        return len
    }

    /** زمن عبور مسافة [distMs] بسرعة تتغير خطياً من [a] إلى [b]. */
    private fun segmentTime(distMs: Double, a: Double, b: Double): Double {
        if (distMs <= 0.0) return 0.0
        return if (kotlin.math.abs(b - a) < 1e-9) distMs / a
        else distMs * ln(b / a) / (b - a)
    }

    /** زمن المصدر المطلق عند إزاحة مشروع داخل المقطع (للمعاينة والقص). */
    fun sourceTimeAt(clip: VideoClip, offsetMs: Long): Long {
        if (clip.isImage) return 0L
        if (isFreeze(clip)) return clip.trimStartMs
        val d = projectToSourceMs(clip, offsetMs.toDouble()).toLong()
        val end = clip.trimStartMs + sourceLenMs(clip)
        return if (clip.reversed) (end - d).coerceIn(clip.trimStartMs, end)
        else (clip.trimStartMs + d).coerceIn(clip.trimStartMs, end)
    }

    /** هل صوت المقطع يصل للخلط أصلاً (قبل مستوى/كتم عام وducking)؟ */
    fun clipAudible(clip: VideoClip): Boolean =
        !clip.isImage && !isFreeze(clip) && clip.hasAudio && !clip.muted &&
            clip.volume > 0.001f

    /**
     * سلسلة atempo تحقق سرعة [speed] بعوامل كل منها 0.5..2 (حد FFmpeg
     * الآمن تاريخياً) مع الحفاظ على النغمة. حاصل ضربها = السرعة.
     */
    fun atempoChain(speed: Double): List<Double> {
        var remaining = (if (speed.isFinite()) speed else 1.0)
            .coerceIn(MIN_SPEED.toDouble(), MAX_SPEED.toDouble())
        // منطقة ميتة ضيقة جداً (ج3): 0.001 كانت تبتلع سرعة
        // حقيقية مثل 0.999 فتخرج الصوت بسرعة 1.0. يُحذف
        // الفلتر عند الوحدة الفعلية فقط (ضجيج فاصلة عائمة)
        if (kotlin.math.abs(remaining - 1.0) < 1e-9) return emptyList()
        val factors = mutableListOf<Double>()
        while (remaining > 2.0) {
            factors += 2.0
            remaining /= 2.0
        }
        while (remaining < 0.5) {
            factors += 0.5
            remaining /= 0.5
        }
        factors += remaining
        return factors
    }

    /**
     * تعبير زمن الإخراج (ثوانٍ) كدالة في T (زمن الإدخال بالثواني بعد القص
     * والعكس) لفلتر setpts: ‏setpts='(expr)/TB'‎. نفس تكامل المنحنى أعلاه.
     */
    fun setptsExpression(clip: VideoClip): String {
        val lenSec = sourceLenMs(clip) / 1000.0
        val pts = curvePoints(clip)
        if (pts.isEmpty() || lenSec <= 0.0) {
            val speed = finiteSpeed(clip.speed).toDouble()
            return "T/${f(speed)}"
        }
        // قطع متتالية: (نهاية القطعة بالثواني، تعبير زمنها التراكمي)
        var expr: String? = null
        var elapsed = 0.0
        for (i in pts.lastIndex - 1 downTo 0) {
            val a = pts[i]
            val b = pts[i + 1]
            val x0 = a.u * lenSec
            val x1 = b.u * lenSec
            val segLen = x1 - x0
            if (segLen <= 0.0) continue
            val elapsedBefore = run {
                var sum = 0.0
                for (j in 0 until i) {
                    val p0 = pts[j]
                    val p1 = pts[j + 1]
                    sum += segmentTime(
                        (p1.u - p0.u) * lenSec * 1000.0,
                        p0.speed.toDouble(), p1.speed.toDouble()
                    ) / 1000.0
                }
                sum
            }
            val k = (b.speed - a.speed).toDouble() / segLen
            val local = if (kotlin.math.abs(k) < 1e-9) {
                "(T-${f(x0)})/${f(a.speed.toDouble())}"
            } else {
                "log(1+${f(k)}*(T-${f(x0)})/${f(a.speed.toDouble())})/${f(k)}"
            }
            val piece = "(${f(elapsedBefore)}+$local)"
            expr = if (expr == null) {
                // آخر قطعة: بلا شرط، وما بعدها يُثبّت عند نهاية المقطع
                val total = elapsedBefore + segmentTime(
                    segLen * 1000.0, a.speed.toDouble(), b.speed.toDouble()
                ) / 1000.0
                elapsed = total
                "if(lt(T,${f(x1)}),$piece,${f(total)})"
            } else {
                "if(lt(T,${f(x1)}),$piece,$expr)"
            }
        }
        return expr ?: "T"
    }

    /** أقصى انحراف زمني مسموح بين الصوت والصورة داخل قطعة atempo. */
    const val MAX_AUDIO_RAMP_ERROR_MS = 40.0

    /**
     * قطع الصوت لمنحنى السرعة: (بداية d بالملي، نهاية d، سرعة متوسطة)
     * atempo ثابت لكل قطعة بمدة مطابقة تماماً لزمن المنحنى عند
     * طرفيها، والنغمة محفوظة. مطابقة الطرفين وحدها لا تكفي: حدث
     * داخل منحدر طويل كان يصل صوتاً قبل صورته بثوانٍ لأن متوسطاً
     * واحداً يغطي القطعة كلها، لذا تُقسّم كل قطعة منحدر حتى يبقى
     * أقصى انحراف داخلي ≤ [MAX_AUDIO_RAMP_ERROR_MS]. السرعة
     * الثابتة (بلا منحنى أو منحنى مسطّح) تبقى قطعة واحدة.
     */
    fun audioSegments(clip: VideoClip): List<Triple<Long, Long, Double>> {
        val len = sourceLenMs(clip)
        val pts = curvePoints(clip)
        if (pts.isEmpty() || len <= 0L) {
            return listOf(
                Triple(0L, len, finiteSpeed(clip.speed).toDouble())
            )
        }
        // حدود تقسيم (مسافة مصدر) عبر المنحنى كله
        val bounds = mutableListOf(0.0)
        for (i in 0 until pts.lastIndex) {
            val x0 = pts[i].u.toDouble() * len
            val x1 = pts[i + 1].u.toDouble() * len
            if (x1 <= x0) continue
            subdivideRamp(
                x0, x1,
                pts[i].speed.toDouble(), pts[i + 1].speed.toDouble(),
                depth = 0, out = bounds
            )
        }
        if (bounds.last() < len.toDouble()) bounds += len.toDouble()
        val result = mutableListOf<Triple<Long, Long, Double>>()
        // الحدود تُكمَّم لملي ثانية كاملة (atrim في التصدير)، والتكميم
        // قد يزيح حداً فوق نقطة منحنى أو يوسّع قطعة كانت عند حدّ
        // الخطأ تماماً. لذا لا يُكتفى بقياس ما قبل التكميم: كل قطعة
        // مُصدَرة تُقاس ضد خريطة زمن الصورة الفعلية بعد التكميم،
        // ومتوسطها من زمن الخريطة نفسه لا من سرعتي طرفيها، وتُشطر
        // نصفين (بحدود ملي صحيحة) حتى ينحصر انحرافها الداخلي في
        // [MAX_AUDIO_RAMP_ERROR_MS]. قطعة 1ms انحرافها ≤10ms حتماً
        // (أبطأ سرعة 0.1) فالتقسيم ينتهي دائماً قبلها
        fun emit(start: Long, end: Long) {
            val segTime = sourceToProjectMs(clip, end.toDouble()) -
                sourceToProjectMs(clip, start.toDouble())
            val avg = if (segTime > 0.0) (end - start) / segTime else 1.0
            if (end - start > 1L &&
                audioSegmentErrorMs(clip, start, end, avg) >
                MAX_AUDIO_RAMP_ERROR_MS
            ) {
                val mid = start + (end - start) / 2L
                emit(start, mid)
                emit(mid, end)
                return
            }
            val prev = result.lastOrNull()
            if (prev != null && prev.second == start &&
                kotlin.math.abs(prev.third - avg) <= 1e-6 * avg
            ) {
                // سرعة ثابتة عبر حدود متجاورة: قطعة واحدة لا سلسلة
                result[result.lastIndex] = Triple(prev.first, end, prev.third)
            } else {
                result += Triple(start, end, avg)
            }
        }
        for (i in 0 until bounds.lastIndex) {
            val start = kotlin.math.round(bounds[i]).toLong()
                .coerceIn(0L, len)
            val end = if (i == bounds.lastIndex - 1) len
                else kotlin.math.round(bounds[i + 1]).toLong()
                    .coerceIn(0L, len)
            if (end <= start) continue
            emit(start, end)
        }
        return result.ifEmpty { listOf(Triple(0L, len, 1.0)) }
    }

    /**
     * أقصى انحراف (ms) بين زمن صوت قطعة atempo ثابتة [avg] على
     * [start]..[end] (مسافة مصدر) وزمن الصورة الفعلي من
     * [sourceToProjectMs]. الانحراف أقصاه عند كسور المنحنى داخل
     * القطعة أو حيث السرعة اللحظية = [avg]، فيُقيَّم عندها كلها
     * تحليلياً لا بعيّنات قد تفوّت القمة.
     */
    private fun audioSegmentErrorMs(
        clip: VideoClip, start: Long, end: Long, avg: Double
    ): Double {
        val len = sourceLenMs(clip).toDouble()
        if (len <= 0.0 || avg <= 0.0) return 0.0
        val videoStart = sourceToProjectMs(clip, start.toDouble())
        var maxError = 0.0
        fun check(x: Double) {
            if (x < start.toDouble() || x > end.toDouble()) return
            val error = kotlin.math.abs(
                (x - start) / avg -
                    (sourceToProjectMs(clip, x) - videoStart)
            )
            if (error > maxError) maxError = error
        }
        check(start.toDouble())
        check(end.toDouble())
        val pts = curvePoints(clip)
        for (i in 0 until pts.lastIndex) {
            val x0 = pts[i].u.toDouble() * len
            val x1 = pts[i + 1].u.toDouble() * len
            check(x0)
            check(x1)
            val s0 = pts[i].speed.toDouble()
            val s1 = pts[i + 1].speed.toDouble()
            if (x1 > x0 && avg > minOf(s0, s1) && avg < maxOf(s0, s1)) {
                check(x0 + (x1 - x0) * (avg - s0) / (s1 - s0))
            }
        }
        return maxError
    }

    /**
     * تقسيم منحدر [x0]..[x1] سرعتاه الطرفيتان [s0]/[s1] (خطية بينهما)
     * نصفين حتى ينحصر انحراف atempo الثابت عن زمن الصورة. الانحراف
     * أقصاه حيث السرعة اللحظية = متوسط القطعة، ويُحسب تحليلياً.
     * يضيف نهايات القطع المقبولة إلى [out] بترتيبها.
     */
    private fun subdivideRamp(
        x0: Double, x1: Double, s0: Double, s1: Double,
        depth: Int, out: MutableList<Double>
    ) {
        val segLen = x1 - x0
        val segTime = segmentTime(segLen, s0, s1)
        val avg = if (segTime > 0.0) segLen / segTime else s0
        // موضع تساوي السرعة اللحظية مع المتوسط (أقصى انحراف)
        val error = if (kotlin.math.abs(s1 - s0) < 1e-9 ||
            avg <= minOf(s0, s1) || avg >= maxOf(s0, s1)
        ) 0.0 else {
            val xStar = segLen * (avg - s0) / (s1 - s0)
            val videoAt = segmentTime(xStar, s0, avg)
            kotlin.math.abs(videoAt - xStar / avg)
        }
        if (error <= MAX_AUDIO_RAMP_ERROR_MS || depth >= 12 ||
            segLen <= 10.0
        ) {
            out += x1
            return
        }
        val mid = (x0 + x1) / 2.0
        val sMid = (s0 + s1) / 2.0
        subdivideRamp(x0, mid, s0, sMid, depth + 1, out)
        subdivideRamp(mid, x1, sMid, s1, depth + 1, out)
    }

    /** تنسيق سرعة للعرض: ×0.50 / ×1.00 / ×2.35 */
    fun formatSpeed(speed: Float): String =
        "×" + String.format(Locale.US, "%.2f", speed)

    private fun finiteSpeed(speed: Float): Float =
        (if (speed.isFinite()) speed else 1f).coerceIn(MIN_SPEED, MAX_SPEED)

    // %.9g لا %.6f: معامل منحنى طويل k=(b-a)/segLen قد يكون ~1e-7
    // فيصير "0.000000" وقسمة على صفر في تعبير setpts تنهار بالتصدير
    private fun f(v: Double): String = String.format(Locale.US, "%.9g", v)
}
