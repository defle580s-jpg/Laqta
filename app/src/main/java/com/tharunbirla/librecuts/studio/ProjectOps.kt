package com.tharunbirla.librecuts.studio

import kotlin.math.max

/**
 * عمليات تعديل نقية على المشروع (تقسيم/تكرار/حذف جزء/قص) — قابلة لاختبار وحدة.
 * كل عملية تعيد true إن تغيّر شيء فعلاً. التراجع مسؤولية الواجهة (لقطات JSON).
 */
object ProjectOps {

    const val MIN_CLIP_MS = 200L

    /**
     * تقسيم كتلة صوت عند زمن خط زمني [atMs] داخلها.
     * الكي فريم والبيتات والتلاشي تُوزع بصدق: النصف الأول يحتفظ بتلاشي الدخول
     * والثاني بتلاشي الخروج، ونقطة كي فريم تُزرع عند القطع بقيمتها المستوفاة
     * حتى لا يقفز المستوى.
     */
    fun splitAudio(project: StudioProject, clipId: String, atMs: Long): AudioClip? {
        val clip = project.audioById(clipId) ?: return null
        if (clip.locked) return null
        // سقف الصوت قبل أي تعديل (ج4): التقسيم عند الامتلاء
        // كان يضيف ثم يُسقط normalize كتلة أخرى غير مرتبطة
        // (الأخيرة زمنياً) ويُبلَّغ نجاح. الرفض null يصل
        // المستدعي فيعلن فشلاً والمشروع كما هو
        if (project.audioClips.size >= StudioProject.MAX_AUDIO_CLIPS) {
            return null
        }
        val offset = atMs - clip.startMs
        if (offset < MIN_CLIP_MS || offset > clip.durationMs - MIN_CLIP_MS) return null

        val levelAtCut = AudioMath.keyframeVolume(clip.keyframes, offset, clip.volume)
        val right = clip.copy(
            id = newId(),
            startMs = atMs,
            trimStartMs = clip.trimStartMs + offset,
            fadeInMs = 0L,
            keyframes = clip.keyframes
                .filter { it.offsetMs > offset }
                .map { VolumeKeyframe(it.offsetMs - offset, it.volume) }
                .toMutableList(),
            beatsMs = clip.beatsMs.filter { it > offset }
                .map { it - offset }.toMutableList()
        )
        if (clip.keyframes.isNotEmpty()) {
            right.keyframes.add(0, VolumeKeyframe(0L, levelAtCut))
        }
        // النصف الأيسر: قص نهايته عند القطع
        clip.trimEndMs = clip.trimStartMs + offset
        clip.fadeOutMs = 0L
        clip.keyframes = clip.keyframes.filter { it.offsetMs < offset }.toMutableList()
        if (right.keyframes.isNotEmpty() || clip.keyframes.isNotEmpty()) {
            clip.keyframes.add(VolumeKeyframe(offset, levelAtCut))
        }
        clip.beatsMs = clip.beatsMs.filter { it < offset }.toMutableList()

        val idx = project.audioClips.indexOf(clip)
        project.audioClips.add(idx + 1, right)
        project.normalize()
        return right
    }

    /** تكرار كتلة صوت مباشرة بعد نهايتها (أو عند أول فراغ بعدها). */
    fun duplicateAudio(project: StudioProject, clipId: String): AudioClip? {
        val clip = project.audioById(clipId) ?: return null
        if (clip.locked) return null
        // كما التقسيم (ج4): رفض قبل التعديل عند الامتلاء بدل
        // إضافة يُسقط normalize بسببها كتلة غير مرتبطة
        if (project.audioClips.size >= StudioProject.MAX_AUDIO_CLIPS) {
            return null
        }
        val copy = clip.copy(
            id = newId(),
            startMs = clip.endMs,
            locked = false,
            keyframes = clip.keyframes.map { it.copy() }.toMutableList(),
            beatsMs = clip.beatsMs.toMutableList()
        )
        project.audioClips.add(copy)
        project.normalize()
        return copy
    }

    /**
     * حذف جزء [fromMs]..[toMs] (خط زمني) من كتلة وإغلاق الفجوة
     * داخلها: تُحسب القطعتان الباقيتان مباشرة قبل أي تعديل، لا
     * بتقسيمين متتاليين — حذف 100ms كان ينجح تقسيمه الأول ويفشل
     * الثاني (قطعة وسطى دون حدّ التقسيم 200ms) فيبقى المحذوف
     * متداخلاً مع إبلاغ نجاح. بقايا أقصر من حدّ التقسيم تبقى كما
     * هي (حذف دقيق من حافة لا يبتلع ما قبل التحديد ولا ما بعده).
     * الكي فريم/البيتات/التلاشي توزع كما في [splitAudio] عند كل قطع.
     */
    fun deleteAudioRange(
        project: StudioProject, clipId: String, fromMs: Long, toMs: Long
    ): Boolean {
        val clip = project.audioById(clipId) ?: return false
        if (clip.locked) return false
        val from = max(fromMs, clip.startMs)
        val to = minOf(toMs, clip.endMs)
        if (to - from < 50L) return false
        val leftLen = from - clip.startMs
        val rightOffset = to - clip.startMs
        val rightLen = clip.durationMs - rightOffset
        // قطعتان باقيتان تحتاجان خانة إضافية: بلا حجزها كان
        // التطبيع يُسقط كتلة أخرى عند الامتلاء
        if (leftLen > 0L && rightLen > 0L &&
            project.audioClips.size >= StudioProject.MAX_AUDIO_CLIPS
        ) return false

        // كل القيم من الحالة الأصلية قبل أي تعديل
        val levelAtFrom = AudioMath.keyframeVolume(
            clip.keyframes, leftLen, clip.volume
        )
        val levelAtTo = AudioMath.keyframeVolume(
            clip.keyframes, rightOffset, clip.volume
        )
        val hasKeyframes = clip.keyframes.isNotEmpty()
        val leftKeyframes = clip.keyframes
            .filter { it.offsetMs < leftLen }
            .map { it.copy() }.toMutableList()
        if (hasKeyframes && leftLen > 0L) {
            leftKeyframes += VolumeKeyframe(leftLen, levelAtFrom)
        }
        val rightKeyframes = clip.keyframes
            .filter { it.offsetMs > rightOffset }
            .map { VolumeKeyframe(it.offsetMs - rightOffset, it.volume) }
            .toMutableList()
        if (hasKeyframes && rightLen > 0L) {
            rightKeyframes.add(0, VolumeKeyframe(0L, levelAtTo))
        }
        val leftBeats = clip.beatsMs.filter { it < leftLen }.toMutableList()
        val rightBeats = clip.beatsMs.filter { it > rightOffset }
            .map { it - rightOffset }.toMutableList()

        // حدود مصدر البقايا الدقيقة قبل التطبيع: normalize يقصّ
        // trimStartMs عند sourceDurationMs-100 فيوسّع باقياً أيمن
        // قصيراً (حذف 0..950 من 1000 كان يترك 900..1000 بدل
        // 950..1000). تُعاد الحدود الدقيقة بعد التطبيع
        val exactRemainders = mutableListOf<Triple<AudioClip, Long, Long>>()
        when {
            leftLen <= 0L && rightLen <= 0L -> {
                project.audioClips.remove(clip)
            }
            rightLen <= 0L -> {
                // باقٍ أيسر فقط في مكانه بهويته
                clip.trimEndMs = clip.trimStartMs + leftLen
                clip.fadeOutMs = 0L
                clip.keyframes = leftKeyframes
                clip.beatsMs = leftBeats
                exactRemainders += Triple(
                    clip, clip.trimStartMs, clip.trimEndMs
                )
            }
            leftLen <= 0L -> {
                // باقٍ أيمن فقط يلتصق ببداية الكتلة الأصلية
                clip.trimStartMs += rightOffset
                clip.fadeInMs = 0L
                clip.keyframes = rightKeyframes
                clip.beatsMs = rightBeats
                exactRemainders += Triple(
                    clip, clip.trimStartMs, clip.trimEndMs
                )
            }
            else -> {
                val right = clip.copy(
                    id = newId(),
                    startMs = clip.startMs + leftLen,
                    trimStartMs = clip.trimStartMs + rightOffset,
                    fadeInMs = 0L,
                    keyframes = rightKeyframes,
                    beatsMs = rightBeats
                )
                clip.trimEndMs = clip.trimStartMs + leftLen
                clip.fadeOutMs = 0L
                clip.keyframes = leftKeyframes
                clip.beatsMs = leftBeats
                exactRemainders += Triple(
                    clip, clip.trimStartMs, clip.trimEndMs
                )
                exactRemainders += Triple(
                    right, right.trimStartMs, right.trimEndMs
                )
                val idx = project.audioClips.indexOf(clip)
                project.audioClips.add(idx + 1, right)
            }
        }
        project.normalize()
        for ((remainder, exactStart, exactEnd) in exactRemainders) {
            if (project.audioClips.none { it === remainder }) continue
            remainder.trimStartMs = exactStart
            remainder.trimEndMs = exactEnd
            // إزاحات قُصّت/قُبلت على مدة موسّعة بالتطبيع تعود
            // لحدود الباقي الدقيق
            remainder.keyframes = remainder.keyframes
                .filter { it.offsetMs in 0..remainder.durationMs }
                .toMutableList()
            remainder.beatsMs = remainder.beatsMs
                .filter { it in 0..remainder.durationMs }
                .toMutableList()
        }
        return true
    }

    /** قص حواف كتلة صوت بسحب: بداية/نهاية خط زمني جديدتان ضمن حدود المصدر. */
    fun trimAudio(
        project: StudioProject, clipId: String,
        newStartMs: Long, newEndMs: Long
    ): Boolean {
        val clip = project.audioById(clipId) ?: return false
        if (clip.locked) return false
        val sourceEnd = if (clip.trimEndMs > 0L) clip.trimEndMs else clip.sourceDurationMs
        // أقصى امتداد يساراً/يميناً بحسب المصدر المتاح
        val minStart = clip.startMs - clip.trimStartMs
        val maxEnd = clip.endMs + (clip.sourceDurationMs - sourceEnd)
        val minAllowedStart = max(0L, minStart)
        // حدّ البداية من النهاية المطلوبة مقيّدة بالمصدر المتاح لا
        // من نهاية الكتلة القديمة: بقية قصيرة (50ms) نهايتها القديمة
        // كانت تجعل maxAllowedStart قبل minAllowedStart فتُرفض حتى
        // وهي قابلة للنمو يميناً لحدّ المصدر. طلب لا يبلغ MIN_CLIP_MS
        // حتى بأقصى نمو ممكن يبقى مرفوضاً كما كان
        val boundedEnd = minOf(newEndMs, maxEnd)
        val maxAllowedStart = boundedEnd - MIN_CLIP_MS
        var start: Long
        var end: Long
        if (clip.durationMs >= MIN_CLIP_MS &&
            newStartMs == clip.startMs &&
            newEndMs < clip.startMs + MIN_CLIP_MS
        ) {
            // سحب حافة يمين تجاوز الحد الأدنى (ج3): اليسار
            // ثابت فلا يُرفض الطلب لحدّ بداية سالب/أصغر من
            // المسموح ولا تنزاح الحافة اليسرى تعويضاً، بل
            // تُثبَّت النهاية عند الحد الأدنى نفسه. مصدرها
            // متاح حتماً: نهاية الكتلة الحالية أبعد وmaxEnd
            // لا يقصّر عنها
            start = clip.startMs
            end = clip.startMs + MIN_CLIP_MS
        } else {
            // كتلة بلا مجال بداية صالح (بقية قصيرة طلبها لا
            // يبلغ MIN_CLIP_MS حتى بنموّها المطلوب): coerceIn
            // بمدى فارغ كان يرمي من معالج اللمس، فتبقى كما هي
            if (maxAllowedStart < minAllowedStart) return false
            start = newStartMs.coerceIn(minAllowedStart, maxAllowedStart)
            end = newEndMs.coerceIn(
                start + MIN_CLIP_MS, max(maxEnd, start + MIN_CLIP_MS)
            )
            if (end - start < MIN_CLIP_MS) return false
        }
        val deltaStart = start - clip.startMs
        clip.trimStartMs += deltaStart
        clip.startMs = start
        clip.trimEndMs = clip.trimStartMs + (end - start)
        if (clip.trimEndMs >= clip.sourceDurationMs) clip.trimEndMs = 0L
        // الكي فريم والبيتات تتحرك مع القص من اليسار
        if (deltaStart != 0L) {
            clip.keyframes = clip.keyframes
                .map { VolumeKeyframe(it.offsetMs - deltaStart, it.volume) }
                .filter { it.offsetMs in 0..clip.durationMs }.toMutableList()
            clip.beatsMs = clip.beatsMs.map { it - deltaStart }
                .filter { it in 0..clip.durationMs }.toMutableList()
        }
        project.normalize()
        return true
    }

    /** إضافة/تحديث كي فريم عند إزاحة داخل الكتلة. */
    fun upsertKeyframe(clip: AudioClip, offsetMs: Long, volume: Float) {
        val off = offsetMs.coerceIn(0L, clip.durationMs)
        // الأقرب لا الأولى (نفس عيب نص 1.5): لا تسحب جارة فوق نقطة موجودة
        val existing = clip.keyframes
            .filter { kotlin.math.abs(it.offsetMs - off) < 60L }
            .minByOrNull { kotlin.math.abs(it.offsetMs - off) }
        val kf = if (existing != null) {
            existing.offsetMs = off
            existing.volume = volume.coerceIn(0f, 2f)
            existing
        } else {
            VolumeKeyframe(off, volume.coerceIn(0f, 2f)).also { clip.keyframes.add(it) }
        }
        clip.keyframes = clip.keyframes
            .filter { it === kf || it.offsetMs != kf.offsetMs }
            .sortedBy { it.offsetMs }.toMutableList()
    }

    /** حذف أقرب كي فريم لإزاحة معطاة ضمن سماحية؛ يعيد true إن حُذف. */
    fun removeKeyframeNear(clip: AudioClip, offsetMs: Long, toleranceMs: Long = 400L): Boolean {
        val nearest = clip.keyframes.minByOrNull { kotlin.math.abs(it.offsetMs - offsetMs) }
            ?: return false
        if (kotlin.math.abs(nearest.offsetMs - offsetMs) > toleranceMs) return false
        clip.keyframes.remove(nearest)
        return true
    }
}
