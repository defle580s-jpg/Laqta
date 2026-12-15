package com.tharunbirla.librecuts.studio

import kotlin.math.PI
import kotlin.math.min
import kotlin.math.sin

/**
 * حسابات الصوت النقية (بلا أندرويد) — نفس الصيغ في المعاينة والتصدير:
 * تلاشي بمنحنى ربع-جيب ناعم (يقابل afade curve=qsin في FFmpeg:
 * qsin هي sin نفسها لا مربعها، بفحص RMS على عينة مولّدة)،
 * كي فريم باستيفاء خطي، وducking بمنحدرات ناعمة حول كتل الموسيقى.
 */
object AudioMath {

    const val DUCK_RAMP_MS = 350L

    /** معامل تلاشي 0..1 عند إزاحة [offsetMs] داخل كتلة مدتها [durationMs]. */
    fun fadeGain(offsetMs: Long, durationMs: Long, fadeInMs: Long, fadeOutMs: Long): Float {
        if (durationMs <= 0L) return 0f
        var g = 1f
        val fi = min(fadeInMs, durationMs)
        if (fi > 0L && offsetMs < fi) {
            val x = offsetMs.toFloat() / fi.toFloat()
            g *= sin(x * PI / 2.0).toFloat()
        }
        val fo = min(fadeOutMs, durationMs)
        val remaining = durationMs - offsetMs
        if (fo > 0L && remaining < fo) {
            val x = (remaining.toFloat() / fo.toFloat()).coerceIn(0f, 1f)
            g *= sin(x * PI / 2.0).toFloat()
        }
        return g.coerceIn(0f, 1f)
    }

    /**
     * مستوى الكي فريم عند [offsetMs]: استيفاء خطي بين النقاط،
     * وثبات على أول/آخر نقطة خارجها. بلا نقاط يعيد [baseVolume].
     */
    fun keyframeVolume(
        keyframes: List<VolumeKeyframe>,
        offsetMs: Long,
        baseVolume: Float
    ): Float {
        if (keyframes.isEmpty()) return baseVolume
        val sorted = keyframes.sortedBy { it.offsetMs }
        if (offsetMs <= sorted.first().offsetMs) return sorted.first().volume
        if (offsetMs >= sorted.last().offsetMs) return sorted.last().volume
        for (i in 0 until sorted.lastIndex) {
            val a = sorted[i]
            val b = sorted[i + 1]
            if (offsetMs in a.offsetMs..b.offsetMs) {
                val span = (b.offsetMs - a.offsetMs).toFloat()
                if (span <= 0f) return b.volume
                val t = (offsetMs - a.offsetMs).toFloat() / span
                return a.volume + (b.volume - a.volume) * t
            }
        }
        return sorted.last().volume
    }

    /** كسب كتلة صوت كاملاً (مستوى/كي فريم × تلاشي × كتم) عند زمن خط زمني. */
    fun audioGainAt(clip: AudioClip, timelineMs: Long): Float {
        if (clip.muted) return 0f
        val offset = timelineMs - clip.startMs
        if (offset < 0L || offset > clip.durationMs) return 0f
        val level = keyframeVolume(clip.keyframes, offset, clip.volume)
        return (level * fadeGain(offset, clip.durationMs, clip.fadeInMs, clip.fadeOutMs))
            .coerceIn(0f, 2f)
    }

    /** هل الكتلة مسموعة أصلاً (تُفعّل الـducking)؟ */
    fun isAudible(clip: AudioClip): Boolean =
        !clip.muted && clip.durationMs > 0L &&
            (clip.volume > 0.01f || clip.keyframes.any { it.volume > 0.01f })

    /**
     * مقدار خفض كتلة واحدة للصوت الأصلي: الموسيقى بمقدار
     * المشروع العام، والتعليق الصوتي (2.2) فقط إن فعّل
     * المستخدم خفض المقطع أثناءه وبمقداره الخاص.
     */
    fun duckAmountFor(project: StudioProject, clip: AudioClip): Float =
        if (clip.isVoice) {
            if (clip.duckClip) clip.duckClipAmount.coerceIn(0f, 1f) else 0f
        } else {
            project.duckAmount.coerceIn(0f, 1f)
        }

    /**
     * معامل خفض الصوت الأصلي عند [timelineMs]: 1 بلا خفض،
     * وينقص بأكبر خفض حاضر (موسيقى أو تعليق مفعّل الخفض)،
     * بمنحدر ناعم [DUCK_RAMP_MS] دخولاً وخروجاً. نفس الصيغة
     * في تعبير تصدير ExportCommand.
     */
    fun duckGainAt(project: StudioProject, timelineMs: Long): Float {
        var reduction = 0f
        for (clip in project.audioClips) {
            val amount = duckAmountFor(project, clip)
            if (amount <= 0f || !isAudible(clip)) continue
            val rampIn = ((timelineMs - (clip.startMs - DUCK_RAMP_MS)).toFloat() /
                DUCK_RAMP_MS).coerceIn(0f, 1f)
            val rampOut = (((clip.endMs + DUCK_RAMP_MS) - timelineMs).toFloat() /
                DUCK_RAMP_MS).coerceIn(0f, 1f)
            reduction = maxOf(reduction, amount * min(rampIn, rampOut))
            if (reduction >= 1f) break
        }
        return 1f - reduction
    }

    /**
     * كسب الصوت الأصلي للمشغّل الرئيسي عند زمن خط زمني: مستوى/كتم
     * المقطع الحالي (1.6) × المستوى العام × ducking، وداخل نافذة
     * انتقال (1.8) عامل التلاشي الصادر. كسب الواردة في
     * [TransitionMath.originalGainsAt]. صورة/تجميد/ذيل = صمت،
     * والعكس صامت في المعاينة فقط (التصدير يعكس الصوت فعلاً).
     */
    fun originalGainAt(project: StudioProject, timelineMs: Long): Float =
        TransitionMath.originalGainsAt(project, timelineMs).first.second

    /** تنسيق زمن m:ss.d بأرقام لاتينية. */
    fun formatTime(ms: Long): String {
        val total = maxOf(0L, ms)
        val minutes = total / 60000L
        val seconds = (total % 60000L) / 1000L
        val tenths = (total % 1000L) / 100L
        return "%d:%02d.%d".format(minutes, seconds, tenths)
    }
}
