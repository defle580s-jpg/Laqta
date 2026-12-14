package com.tharunbirla.librecuts.studio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** اختبارات ملاحظات CodeRabbit على ClipOps/ClipMath/ProjectOps. */
class StudioCodeRabbitClipTest {

    private fun video(
        name: String = "مقطع", source: Long = 10000
    ) = VideoClip(
        uri = "file:///$name.mp4", name = name,
        sourceDurationMs = source, hasAudio = true,
        width = 640, height = 360, fps = 30f
    )

    private fun projectOf(count: Int): StudioProject = StudioProject(
        clips = (0 until count).map { video("c$it", 1000) }.toMutableList()
    )

    @Test fun sourceTrimUsesTimelineMinimum() {
        // 150ms مصدر عند ×0.1 = 1500ms خط: القص إلى 500ms خط
        // يبقي 50ms مصدر، ولا يُحبس عند 100ms مصدر/1000ms خط
        val clip = video(source = 150).apply { speed = 0.1f }
        val p = StudioProject(clips = mutableListOf(clip))
        assertEquals(1500L, clip.durationMs)
        assertTrue(ClipOps.trimToDuration(p, clip.id, true, 500))
        assertEquals(50L, ClipMath.sourceLenMs(clip))
        assertEquals(500L, clip.durationMs)
        // تكرار الهدف نفسه لا يقصّر أكثر، والنزول للحد الزمني ممكن
        ClipOps.trimToDuration(p, clip.id, true, 500)
        assertEquals(500L, clip.durationMs)
        assertTrue(ClipOps.trimToDuration(p, clip.id, false, 100))
        assertEquals(10L, ClipMath.sourceLenMs(clip))
        assertEquals(100L, clip.durationMs)
    }

    @Test fun preciseTrimUsesTimelineMinimum() {
        // نافذة مصدر 50ms عند ×0.1 صالحة (500ms خط) وتبقى كما هي
        val slow = video(source = 150).apply { speed = 0.1f }
        val p = StudioProject(clips = mutableListOf(slow))
        assertTrue(ClipOps.setTrim(p, slow.id, 100, 150))
        assertEquals(100L, slow.trimStartMs)
        assertEquals(50L, ClipMath.sourceLenMs(slow))
        assertEquals(500L, slow.durationMs)
        // ونافذة 100ms عند ×5 مدتها 20ms خط فقط: تُوسَّع للحد الزمني
        val fast = video(source = 10000).apply { speed = 5f }
        val p2 = StudioProject(clips = mutableListOf(fast))
        assertTrue(ClipOps.setTrim(p2, fast.id, 0, 100))
        assertEquals(500L, ClipMath.sourceLenMs(fast))
        assertEquals(100L, fast.durationMs)
    }

    @Test fun capacityRejectsInsertDuplicateSplit() {
        val p = projectOf(StudioProject.MAX_CLIPS)
        val idsBefore = p.clips.map { it.id }
        p.clips[0].transitionAfter = ClipTransition()
        // إدخال بعد الأول: رفض بلا طرد الأخير وبلا نقل انتقال
        assertEquals(-1, ClipOps.addClip(p, video("new"), p.clips[0].id))
        assertEquals(idsBefore, p.clips.map { it.id })
        assertNotNull(p.clips[0].transitionAfter)
        // تكرار الأول: رفض وانتقال الأصل باقٍ
        assertNull(ClipOps.duplicateClip(p, p.clips[0].id))
        assertEquals(idsBefore, p.clips.map { it.id })
        assertNotNull(p.clips[0].transitionAfter)
        // تقسيم الأول: رفض قبل تقصير الأصل
        assertNull(ClipOps.splitClip(p, p.clips[0].id, 500))
        assertEquals(idsBefore, p.clips.map { it.id })
        assertEquals(1000L, p.clips[0].durationMs)
    }

    @Test fun freezeReservesBothSlotsInsideClip() {
        // 511 مقطعاً وتجميد داخل الأخير يحتاج خانتين: رفض كامل
        // بلا تقسيم يأكل الأخيرة ثم يطرد النصف الأيمن
        val p = projectOf(StudioProject.MAX_CLIPS - 1)
        val last = p.clips.last()
        val start = p.clipStartMs(p.clips.lastIndex)
        assertNull(ClipOps.freezeAt(p, last.id, start + 500, 1000))
        assertEquals(StudioProject.MAX_CLIPS - 1, p.clips.size)
        assertEquals(1000L, last.durationMs)
        // تجميد عند الحافة يحتاج خانة واحدة فينجح
        assertNotNull(ClipOps.freezeAt(p, last.id, start, 1000))
        assertEquals(StudioProject.MAX_CLIPS, p.clips.size)
    }

    @Test fun keyframeShiftMeasuredWithPreTrimCurve() {
        // منحدر 1×←3× على 10ث، قص البداية لثانية مصدر 5: الزمن
        // المحذوف ≈3466ms بالمنحنى القديم لا ≈2231 بالجديد
        val clip = video(source = 10000).apply {
            speedPoints = mutableListOf(
                SpeedPoint(0f, 1f), SpeedPoint(1f, 3f)
            )
            motion = ClipMotion(
                keyframes = mutableListOf(
                    ClipKeyframe(offsetMs = 4000, xFrac = 0.2f),
                    ClipKeyframe(offsetMs = 5000, xFrac = 0.8f)
                )
            )
        }
        val p = StudioProject(clips = mutableListOf(clip))
        assertTrue(ClipOps.setTrim(p, clip.id, 5000, 10000))
        val offsets = clip.motion!!.keyframes.map { it.offsetMs }
        assertTrue(offsets.any { kotlin.math.abs(it - 534L) <= 2L })
        assertTrue(offsets.any { kotlin.math.abs(it - 1534L) <= 2L })
        assertFalse(offsets.any { kotlin.math.abs(it - 1769L) <= 2L })
    }

    @Test fun audioSegmentsStayAlignedInsideRamp() {
        // منحدر تصاعدي على 40ث: حدث عند ثانية مصدر 5 كان يصل
        // صوتاً قبل صورته بنحو ثانيتين بمتوسط واحد للقطعة
        val clip = video(source = 40000).apply {
            speedPoints = ClipOps.curvePresetPoints(
                listOf(0.3f, 0.6f, 1f, 1.8f, 3f)
            ).toMutableList()
        }
        val segments = ClipMath.audioSegments(clip)
        assertTrue(segments.size > 4)
        assertEquals(0L, segments.first().first)
        assertEquals(40000L, segments.last().second)
        for (i in 0 until segments.lastIndex) {
            assertEquals(segments[i].second, segments[i + 1].first)
        }
        val totalAudio = segments.sumOf { (from, to, avg) -> (to - from) / avg }
        assertEquals(clip.durationMs.toDouble(), totalAudio, 2.0)
        // أقصى انحراف صوت/صورة على عيّنات عبر المنحنى كله
        var audioBefore = 0.0
        var maxError = 0.0
        for ((from, to, avg) in segments) {
            var x = from
            while (x <= to) {
                val audioAt = audioBefore + (x - from) / avg
                val videoAt = ClipMath.sourceToProjectMs(clip, x.toDouble())
                maxError = maxOf(maxError, kotlin.math.abs(audioAt - videoAt))
                x += 125L
            }
            audioBefore += (to - from) / avg
        }
        assertTrue(
            "maxError=$maxError",
            maxError <= ClipMath.MAX_AUDIO_RAMP_ERROR_MS + 10.0
        )
        // سرعة ثابتة ومنحنى مسطّح: قطعة واحدة
        val constant = video(source = 10000).apply { speed = 2f }
        assertEquals(1, ClipMath.audioSegments(constant).size)
        val flat = video(source = 10000).apply {
            speedPoints = mutableListOf(SpeedPoint(0f, 2f), SpeedPoint(1f, 2f))
        }
        assertEquals(1, ClipMath.audioSegments(flat).size)
    }

    private fun audioProject(clip: AudioClip) = StudioProject(
        clips = mutableListOf(video("v", 6000)),
        audioClips = mutableListOf(clip)
    )

    @Test fun deleteSmallAudioRangeClosesGap() {
        // حذف 100ms: التقسيم الثاني كان يفشل فيبقى المحذوف متداخلاً
        val clip = AudioClip(
            uri = "file:///m.mp3", name = "موسيقى",
            sourceDurationMs = 10000, startMs = 1000, trimEndMs = 4000,
            keyframes = mutableListOf(
                VolumeKeyframe(0, 0.5f), VolumeKeyframe(3000, 1.5f)
            )
        )
        val p = audioProject(clip)
        assertTrue(ProjectOps.deleteAudioRange(p, clip.id, 2000, 2100))
        assertEquals(2, p.audioClips.size)
        val sorted = p.audioClips.sortedBy { it.startMs }
        assertEquals(1000L, sorted[0].startMs)
        assertEquals(1000L, sorted[0].durationMs)
        assertEquals(2000L, sorted[1].startMs)
        assertEquals(2900L, sorted[1].durationMs)
        assertEquals(1100L, sorted[1].trimStartMs)
        // مستويا القطع محفوظان عند الوصل
        assertEquals(0.833f, sorted[0].keyframes.last().volume, 0.01f)
        assertEquals(0.867f, sorted[1].keyframes.first().volume, 0.01f)
    }

    @Test fun deleteAudioRangeNearEdgesKeepsRemainder() {
        // حذف يبدأ بعد 100ms من البداية: الباقي الأيسر القصير يبقى
        // ولا يُبتلع كما كان يفعل مسار «الحذف من البداية»
        val clip = AudioClip(
            uri = "file:///m.mp3", name = "موسيقى",
            sourceDurationMs = 10000, startMs = 1000, trimEndMs = 4000
        )
        val p = audioProject(clip)
        assertTrue(ProjectOps.deleteAudioRange(p, clip.id, 1100, 2000))
        val sorted = p.audioClips.sortedBy { it.startMs }
        assertEquals(2, sorted.size)
        assertEquals(100L, sorted[0].durationMs)
        assertEquals(1100L, sorted[1].startMs)
        assertEquals(3000L, sorted[1].durationMs)
        assertEquals(1000L, sorted[1].trimStartMs)
        // حذف الكل
        val clip2 = AudioClip(
            uri = "file:///m.mp3", name = "موسيقى",
            sourceDurationMs = 10000, startMs = 1000, trimEndMs = 4000
        )
        val p2 = audioProject(clip2)
        assertTrue(ProjectOps.deleteAudioRange(p2, clip2.id, 1000, 5000))
        assertTrue(p2.audioClips.isEmpty())
    }

    @Test fun trimAudioShorterThanMinimumDoesNotThrow() {
        // كتلة 150ms: مدى coerceIn فارغ كان ينهار من معالج اللمس
        val clip = AudioClip(
            uri = "file:///m.mp3", name = "قصيرة",
            sourceDurationMs = 150, startMs = 1000, trimEndMs = 150
        )
        val p = audioProject(clip)
        assertFalse(ProjectOps.trimAudio(p, clip.id, 1000, 1150))
        assertFalse(ProjectOps.trimAudio(p, clip.id, 900, 1150))
        assertEquals(1000L, clip.startMs)
        assertEquals(150L, clip.durationMs)
    }
}
