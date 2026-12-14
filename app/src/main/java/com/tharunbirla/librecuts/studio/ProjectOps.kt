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
     * حذف جزء [fromMs]..[toMs] (خط زمني) من كتلة: تقسيم عند الحدين ثم حذف الوسط،
     * والجزء الأيمن يلتصق بمكان بداية الحذف (إغلاق الفجوة داخل الكتلة نفسها).
     */
    fun deleteAudioRange(
        project: StudioProject, clipId: String, fromMs: Long, toMs: Long
    ): Boolean {
        val clip = project.audioById(clipId) ?: return false
        if (clip.locked) return false
        val from = max(fromMs, clip.startMs)
        val to = minOf(toMs, clip.endMs)
        if (to - from < 50L) return false
        if (from <= clip.startMs + MIN_CLIP_MS && to >= clip.endMs - MIN_CLIP_MS) {
            project.audioClips.remove(clip)
            return true
        }
        val cutLeft = from > clip.startMs + MIN_CLIP_MS
        val cutRight = to < clip.endMs - MIN_CLIP_MS
        var right: AudioClip? = null
        if (cutRight) right = splitAudio(project, clipId, to)
        if (cutLeft) {
            val mid = splitAudio(project, clipId, from)
            if (mid != null) project.audioClips.remove(mid)
            right?.startMs = from
        } else {
            // الحذف من بداية الكتلة: احذف الأيسر وألصق الأيمن بالبداية
            if (right != null) {
                right.startMs = clip.startMs
                project.audioClips.remove(clip)
            } else {
                // لا يمين (الحذف حتى النهاية تقريباً) والبداية محذوفة = حذف الكل
                project.audioClips.remove(clip)
            }
        }
        project.normalize()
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
        var start = newStartMs.coerceIn(max(0L, minStart), clip.endMs - MIN_CLIP_MS)
        var end = newEndMs.coerceIn(start + MIN_CLIP_MS, max(maxEnd, start + MIN_CLIP_MS))
        if (end - start < MIN_CLIP_MS) return false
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
