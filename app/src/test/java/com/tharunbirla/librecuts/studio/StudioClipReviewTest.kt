package com.tharunbirla.librecuts.studio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** اختبارات مراجعة 1.6 المستقلة: كل اختبار يقابل عيباً وُجد وأُصلح. */
class StudioClipReviewTest {

    private fun video(
        name: String = "مقطع", source: Long = 10000,
        trimStart: Long = 0, trimEnd: Long = 0
    ) = VideoClip(
        uri = "file:///$name.mp4", name = name,
        sourceDurationMs = source, trimStartMs = trimStart, trimEndMs = trimEnd,
        hasAudio = true, width = 640, height = 360, fps = 30f
    )

    private fun project(vararg clips: VideoClip) =
        StudioProject(clips = clips.toMutableList())

    @Test fun trimToDurationLeftEdgeRepeatIsIdempotent() {
        // قص يسار بدلتا من بداية لا تتحرك كان يأكل المقطع كل حركة
        val clip = video(source = 10000)
        val p = project(video("قبل", 4000), clip)
        repeat(5) {
            ClipOps.trimToDuration(p, clip.id, leftEdge = true, newDurationMs = 9000)
        }
        assertEquals(9000L, clip.durationMs)
        assertEquals(1000L, clip.trimStartMs)
        // يميناً أيضاً، وتمديد عودة
        repeat(3) {
            ClipOps.trimToDuration(p, clip.id, leftEdge = false, newDurationMs = 7000)
        }
        assertEquals(7000L, clip.durationMs)
        ClipOps.trimToDuration(p, clip.id, leftEdge = true, newDurationMs = 8000)
        assertEquals(8000L, clip.durationMs)
        assertEquals(0L, clip.trimStartMs)
        // مقفل يرفض، وهدف صفر يُثبّت عند الحد الأدنى لا ينهار
        clip.locked = true
        assertFalse(ClipOps.trimToDuration(p, clip.id, true, 1000))
        clip.locked = false
        ClipOps.trimToDuration(p, clip.id, false, 0)
        assertEquals(ClipMath.MIN_CLIP_MS, clip.durationMs)
    }

    @Test fun trimToDurationImageFreezeCurve() {
        val image = VideoClip(
            uri = "file:///a.jpg", isImage = true, sourceDurationMs = 5000
        )
        val p = project(image)
        repeat(3) { ClipOps.trimToDuration(p, image.id, true, 3000) }
        assertEquals(3000L, image.durationMs)
        val freeze = video().apply { trimStartMs = 2000; freezeDurationMs = 2000 }
        val p2 = project(freeze)
        repeat(3) { ClipOps.trimToDuration(p2, freeze.id, true, 4500) }
        assertEquals(4500L, freeze.durationMs)
        // منحنى: تكرار نفس الهدف يتقارب ولا يهرب
        val curved = video(source = 10000).apply {
            speedPoints = ClipOps.curvePresetPoints(listOf(0.5f, 2f)).toMutableList()
        }
        val p3 = project(curved)
        val target = curved.durationMs - 1000
        repeat(6) { ClipOps.trimToDuration(p3, curved.id, true, target) }
        assertTrue(kotlin.math.abs(curved.durationMs - target) <= 60L)
    }

    @Test fun splitSlowShortClipDoesNotCrashOrShift() {
        // 150ms مصدر عند ×0.1 = 1.5ث خطاً: كان coerceIn(100,50) ينهار
        val clip = video(source = 150).apply { speed = 0.1f }
        val p = project(clip)
        assertEquals(1500L, clip.durationMs)
        val right = ClipOps.splitClip(p, clip.id, 750)
        assertNotNull(right)
        assertEquals(750L, p.clips[0].durationMs)
        assertEquals(750L, p.clips[1].durationMs)
        // قص عند 100ms خطاً وسرعة 0.1: القطع عند 10ms مصدر لا 100
        val slow = video(source = 10000).apply { speed = 0.1f }
        val p2 = project(slow)
        assertNotNull(ClipOps.splitClip(p2, slow.id, 100))
        assertEquals(100L, p2.clips[0].durationMs)
        // تجميد داخل مقطع بطيء قصير يقسم ويدخل بين النصفين
        val slow2 = video(source = 150).apply { speed = 0.1f }
        val p3 = project(slow2)
        val freeze = ClipOps.freezeAt(p3, slow2.id, 750, freezeMs = 1000)
        assertNotNull(freeze)
        assertEquals(3, p3.clips.size)
        assertTrue(ClipMath.isFreeze(p3.clips[1]))
    }

    @Test fun trimShortSegmentDoesNotCrash() {
        val clip = video(source = 10000, trimStart = 0, trimEnd = 50)
        val p = project(clip)
        // جزء 50ms أصغر من MIN_CLIP_MS: coerceIn بحد أعلى سالب كان ينهار
        ClipOps.trimEdge(p, clip.id, leftEdge = true, targetMs = 10)
        ClipOps.trimToDuration(p, clip.id, leftEdge = true, newDurationMs = 10)
        assertTrue(clip.durationMs >= ClipMath.MIN_CLIP_MS)
    }

    @Test fun duplicateLockedRefusedEverywhere() {
        val clip = video().apply { locked = true }
        val p = project(clip)
        assertNull(ClipOps.duplicateClip(p, clip.id))
        assertEquals(1, p.clips.size)
        val audio = AudioClip(
            uri = "file:///m.mp3", sourceDurationMs = 5000, locked = true
        )
        p.audioClips += audio
        assertNull(ProjectOps.duplicateAudio(p, audio.id))
        val text = TextItem(text = "نص", locked = true)
        p.textItems += text
        assertNull(TextOps.duplicateText(p, text.id))
    }

    @Test fun replaceShorterShiftsTrimWindow() {
        val clip = video(source = 10000, trimStart = 8000, trimEnd = 10000)
        val p = project(clip)
        assertTrue(ClipOps.replaceClip(p, clip.id, video("جديد", 5000)))
        // نافذة 2ث تُزاح لآخر المصدر لا تُسحق لآخر 100ms
        assertEquals(3000L, clip.trimStartMs)
        assertEquals(2000L, clip.durationMs)
        // قص حتى نهاية المصدر (trimEnd=0) بنفس المنطق
        val clip2 = video(source = 10000, trimStart = 8000, trimEnd = 0)
        val p2 = project(clip2)
        assertTrue(ClipOps.replaceClip(p2, clip2.id, video("جديد", 5000)))
        assertEquals(3000L, clip2.trimStartMs)
        assertEquals(2000L, clip2.durationMs)
        // استبدال بلا صوت وعمودي
        val vertical = video("عمودي", 6000).apply {
            hasAudio = false; width = 720; height = 1280
        }
        assertTrue(ClipOps.replaceClip(p2, clip2.id, vertical))
        assertFalse(clip2.hasAudio)
        assertEquals(720, clip2.width)
        assertEquals(1280, clip2.height)
    }

    @Test fun setTrimDisjointWindowKeepsCurveShape() {
        val clip = video(source = 20000, trimStart = 0, trimEnd = 5000).apply {
            speedPoints = ClipOps.curvePresetPoints(listOf(0.5f, 2f)).toMutableList()
        }
        val p = project(clip)
        // نقل النافذة كلياً لمكان آخر كان يسطّح المنحنى لسرعة الحافة
        ClipOps.setTrim(p, clip.id, 10000, 15000)
        assertEquals(0.5f, ClipMath.speedAtU(clip, 0.0), 0.01f)
        assertEquals(2f, ClipMath.speedAtU(clip, 1.0), 0.01f)
    }

    @Test fun normalizeCorruptDraftValues() {
        val blank = VideoClip(uri = "", sourceDurationMs = 5000)
        val zeroSource = video("صفر", 0)
        val manyPoints = video("منحنى", 10000).apply {
            speedPoints = (0..5000).map {
                SpeedPoint(it / 5000f, 1f + (it % 3) * 0.5f)
            }.toMutableList()
        }
        val shortSegment = video("قصير", 10000, trimStart = 0, trimEnd = 50)
            .apply { speed = 0.1f }
        val p = StudioProject(
            id = "../../evil", clips = mutableListOf(blank, zeroSource, manyPoints, shortSegment)
        )
        p.overlayItems += OverlayItem(
            uri = "file:///o.png", startMs = Long.MAX_VALUE / 2,
            durationMs = Long.MAX_VALUE / 2, xFrac = Float.NaN
        )
        p.normalize()
        assertFalse(p.id.contains("/"))
        assertFalse(p.id.contains("."))
        assertEquals(3, p.clips.size) // بلا uri أُسقط
        assertTrue(zeroSource.sourceDurationMs >= ClipMath.MIN_CLIP_MS)
        assertTrue(manyPoints.speedPoints.size <= StudioProject.MAX_SPEED_POINTS)
        assertTrue(manyPoints.durationMs > 0L)
        // جزء مصدر 50ms عند ×0.1 يبقى 500ms خطاً لا يُوسَّع فوق القطع
        assertEquals(500L, shortSegment.durationMs)
        assertTrue(p.overlayItems[0].endMs in 0..(StudioProject.MAX_TIMELINE_MS + 600_000L))
        assertTrue(p.durationMs in 0..(StudioProject.MAX_TIMELINE_MS + 600_000L))
    }

    @Test fun setptsTinyCurveCoefficientNotZero() {
        // منحنى ساعة بسرعة 1→1.001: k≈2.7e-7 كان يُنسّق 0.000000
        val clip = video(source = 3_600_000).apply {
            speedPoints = mutableListOf(SpeedPoint(0f, 1f), SpeedPoint(1f, 1.001f))
        }
        val expr = ClipMath.setptsExpression(clip)
        assertTrue(expr.contains("log(1+"))
        assertFalse(expr.contains("/0.000000"))
        assertFalse(expr.contains("NaN"))
        // atempo وسرعة NaN لا ينتجان تعبيراً باطلاً
        assertTrue(ClipMath.atempoChain(Double.NaN).isEmpty())
        val nanClip = video().apply { speed = Float.NaN }
        assertFalse(ClipMath.setptsExpression(nanClip).contains("NaN"))
        assertTrue(nanClip.durationMs > 0L)
    }

    @Test fun outputSizeCapsAndUsesKnownDims() {
        val huge = video().apply { width = 8000; height = 4000 }
        assertEquals(3840 to 1920, ExportCommand.outputSize(project(huge)))
        val unknown = video().apply { width = 0; height = 0 }
        val vertical = video("عمودي").apply { width = 720; height = 1280 }
        assertEquals(
            720 to 1280,
            ExportCommand.outputSize(project(unknown, vertical))
        )
    }

    @Test fun exportFallbackEncoderArgs() {
        val p = project(video())
        val x264 = ExportCommand.build(p, listOf("a.mp4"), emptyList(), "o.mp4")
        assertTrue(x264.contains("-crf"))
        val mpeg4 = ExportCommand.build(
            p, listOf("a.mp4"), emptyList(), "o.mp4", videoEncoder = "mpeg4"
        )
        assertTrue(mpeg4.contains("-q:v"))
        assertFalse(mpeg4.contains("-crf"))
    }

    @Test fun reverseCurveTrimCombinedMapping() {
        val clip = video(source = 10000, trimStart = 2000, trimEnd = 8000).apply {
            reversed = true
            speedPoints = ClipOps.curvePresetPoints(listOf(0.5f, 2f, 0.5f))
                .toMutableList()
        }
        assertEquals(8000L, ClipMath.sourceTimeAt(clip, 0))
        assertTrue(kotlin.math.abs(ClipMath.sourceTimeAt(clip, clip.durationMs) - 2000L) <= 2L)
        val total = clip.durationMs
        val p = project(clip)
        val right = ClipOps.splitClip(p, clip.id, total / 2)
        assertNotNull(right)
        assertTrue(kotlin.math.abs(p.mainDurationMs - total) <= 2L)
        assertTrue(p.clips.all { it.reversed && ClipMath.hasCurve(it) })
        // ذهاب وإياب عبر المنحنى المتطرف
        val extreme = video(source = 10000).apply {
            speedPoints = ClipOps.curvePresetPoints(
                listOf(0.1f, 5f, 0.1f, 5f, 0.1f)
            ).toMutableList()
        }
        for (offset in listOf(0L, 100L, 1000L, extreme.durationMs / 2, extreme.durationMs)) {
            val d = ClipMath.projectToSourceMs(extreme, offset.toDouble())
            val back = ClipMath.sourceToProjectMs(extreme, d)
            assertEquals(offset.toDouble(), back, 2.0)
        }
        // سرعة قصوى على مصدر قصير: مدة الخط لا تنهار تحت الحد
        val tiny = video(source = 100).apply { speed = 5f }
        assertEquals(ClipMath.MIN_CLIP_MS, tiny.durationMs)
        tiny.speed = 0.1f
        assertEquals(1000L, tiny.durationMs)
    }

    @Test fun deleteLastClipLeavesEmptyProject() {
        val clip = video()
        val p = project(clip)
        p.audioClips += AudioClip(uri = "file:///m.mp3", sourceDurationMs = 3000)
        assertTrue(ClipOps.deleteClip(p, clip.id))
        assertTrue(p.clips.isEmpty())
        // مدة المشروع من الموسيقى وحدها، والتطبيع لا ينهار
        p.normalize()
        assertEquals(3000L, p.durationMs)
    }
}
