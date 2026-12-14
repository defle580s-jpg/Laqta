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
            maxError <= ClipMath.MAX_AUDIO_RAMP_ERROR_MS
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

    @Test fun capacitySignalsAreDistinctFromOtherRejections() {
        // سعة ممتلئة: تكرار/تقسيم صالح الموضع = CapacityFull،
        // وموضع تقسيم غير صالح = Rejected ولو السعة ممتلئة،
        // والأصل وانتقاله لا يُمسّان، وإشارة addClip ‏-1 باقية
        val p = projectOf(StudioProject.MAX_CLIPS)
        p.clips[0].transitionAfter = ClipTransition()
        assertEquals(
            ClipOpResult.CapacityFull(1, 0),
            ClipOps.duplicateClipResult(p, p.clips[0].id)
        )
        assertNotNull(p.clips[0].transitionAfter)
        assertEquals(
            ClipOpResult.CapacityFull(1, 0),
            ClipOps.splitClipResult(p, p.clips[0].id, 500)
        )
        assertEquals(
            ClipOpResult.Rejected,
            ClipOps.splitClipResult(p, p.clips[0].id, 50)
        )
        assertEquals(1000L, p.clips[0].durationMs)
        assertEquals(-1, ClipOps.addClip(p, video("new"), p.clips[0].id))
        // مقفل = Rejected لا سعة
        p.clips[1].locked = true
        assertEquals(
            ClipOpResult.Rejected,
            ClipOps.duplicateClipResult(p, p.clips[1].id)
        )
        // تجميد وسطي بـ511 يحتاج خانتين والمتاح واحدة؛ الحافة تنجح
        val p2 = projectOf(StudioProject.MAX_CLIPS - 1)
        val last = p2.clips.last()
        val start = p2.clipStartMs(p2.clips.lastIndex)
        assertEquals(
            ClipOpResult.CapacityFull(2, 1),
            ClipOps.freezeAtResult(p2, last.id, start + 500, 1000)
        )
        assertEquals(StudioProject.MAX_CLIPS - 1, p2.clips.size)
        assertTrue(
            ClipOps.freezeAtResult(p2, last.id, start, 1000)
                is ClipOpResult.Success
        )
        assertEquals(StudioProject.MAX_CLIPS, p2.clips.size)
    }

    @Test fun preciseTrimExpandsOtherEdgeAtSourceBoundary() {
        // نافذة 0..200 عند ×5 (40ms خط): قصّ البداية إلى 150 يتراجع
        // بها لحدّ المصدر 0 وما يزال دون الحد، فيُوسَّع الطرف الآخر
        // (النهاية) حتى تبلغ النافذة 100ms خط لا اعتماد 40ms
        val clip = video(source = 10000).apply {
            speed = 5f
            trimEndMs = 200
        }
        val p = StudioProject(clips = mutableListOf(clip))
        assertTrue(ClipOps.setTrim(p, clip.id, 150, 200))
        assertEquals(0L, clip.trimStartMs)
        assertEquals(500L, ClipMath.sourceLenMs(clip))
        assertEquals(100L, clip.durationMs)
        // مصدر كله دون الحد الزمني (200ms عند ×5 = 40ms خط): رفض
        // بلا اعتماد وبلا نجاح كاذب، والمقطع كما هو
        val tiny = video(source = 200).apply { speed = 5f }
        val p2 = StudioProject(clips = mutableListOf(tiny))
        assertFalse(ClipOps.setTrim(p2, tiny.id, 0, 100))
        assertEquals(0L, tiny.trimStartMs)
        assertEquals(200L, ClipMath.sourceLenMs(tiny))
    }

    @Test fun audioSegmentsAlignedAfterBoundaryQuantization() {
        // منحدرات حادة وأطوال غير مستديرة: الانحراف المقاس على
        // القطع المُصدَرة بحدود ملي صحيحة يبقى ضمن 40ms
        val cases = listOf(
            3000L to listOf(0.1f, 5f),
            7777L to listOf(0.13f, 4.7f, 0.21f, 3.3f),
            12345L to listOf(5f, 0.1f, 2.9f, 0.15f, 4.9f),
            50000L to listOf(0.1f, 5f)
        )
        for ((len, speeds) in cases) {
            val clip = video(source = len).apply {
                speedPoints = ClipOps.curvePresetPoints(speeds)
                    .toMutableList()
            }
            val segments = ClipMath.audioSegments(clip)
            assertEquals(0L, segments.first().first)
            assertEquals(len, segments.last().second)
            var audioBefore = 0.0
            var maxError = 0.0
            for ((from, to, avg) in segments) {
                var x = from.toDouble()
                while (x <= to.toDouble()) {
                    val audioAt = audioBefore + (x - from) / avg
                    val videoAt = ClipMath.sourceToProjectMs(clip, x)
                    maxError = maxOf(
                        maxError, kotlin.math.abs(audioAt - videoAt)
                    )
                    x += 13.0
                }
                audioBefore += (to - from) / avg
            }
            assertTrue(
                "len=$len maxError=$maxError",
                maxError <= ClipMath.MAX_AUDIO_RAMP_ERROR_MS
            )
        }
    }

    @Test fun reversedTrimLimitsUsePlaybackEdges() {
        // منحدر 0.1←5: بقاء رأس التشغيل (بطيء) يحتاج مصدراً
        // قليلاً وبقاء ذيله (سريع) يحتاج كثيراً. الخريطة
        // الإنتاجية trimMinSpans تُختبر مباشرة أمامياً
        // ومعكوساً (CodeRabbit ج3): تبديل حدّيها يُفشل هنا
        fun ramp(reversed: Boolean) = video(source = 10000).apply {
            this.reversed = reversed
            speedPoints = mutableListOf(
                SpeedPoint(0f, 0.1f), SpeedPoint(1f, 5f)
            )
        }
        // أمامي: قص بداية المصدر يبقي ذيل التشغيل السريع
        // (كثير) وقص نهايته يبقي رأسه البطيء (قليل)
        val fwd = ramp(false)
        val (fwdFromStart, fwdFromEnd) = trimMinSpans(fwd)
        assertEquals(
            ClipMath.minRetainedSourceMs(fwd, fromStart = true),
            fwdFromStart
        )
        assertEquals(
            ClipMath.minRetainedSourceMs(fwd, fromStart = false),
            fwdFromEnd
        )
        assertTrue(fwdFromStart > 400L)
        assertTrue(fwdFromEnd < 50L)
        // معكوس: بداية المصدر هي ذيل التشغيل، فينعكس الحدان
        val rev = ramp(true)
        val (revFromStart, revFromEnd) = trimMinSpans(rev)
        assertEquals(
            ClipMath.minRetainedSourceMs(rev, fromStart = false),
            revFromStart
        )
        assertEquals(
            ClipMath.minRetainedSourceMs(rev, fromStart = true),
            revFromEnd
        )
        assertTrue(revFromStart < 50L)
        assertTrue(revFromEnd > 400L)
    }

    @Test fun speedGestureRestoresCameraDurationBeforeClamp() {
        // مدة الكاميرا الأصلية تُستعاد قبل قصّها في إيماءة
        // السرعة (فُصلت عن اختبار حدود القص، CodeRabbit ج3)
        val roots = listOf(
            "app/src/main/java",
            "../app/src/main/java",
            "src/main/java"
        )
        val rel = "com/tharunbirla/librecuts/studio/ClipPanel.kt"
        val panel = roots.map { java.io.File(it, rel) }
            .firstOrNull { it.isFile }?.readText()
            ?: throw AssertionError(
                "لم يُوجد $rel في أي جذر مرشح: $roots"
            )
        val restore = panel.indexOf(
            "clip.motion?.cameraDurationMs =\n" +
                "                                speedGestureCameraDurationMs"
        )
        val clamp = panel.indexOf(
            "MotionOps.clampCameraDuration(clip)", restore
        )
        assertTrue(restore >= 0 && clamp > restore)
    }

    @Test fun trimAudioShortRemainderCanGrow() {
        // بقية 50ms ومصدر متاح يميناً: النمو إلى 500 ينجح بدل رفض
        // حدّ بداية محسوب من النهاية القديمة القصيرة
        val clip = AudioClip(
            uri = "file:///m.mp3", name = "بقية",
            sourceDurationMs = 1000, startMs = 0, trimEndMs = 50
        )
        val p = audioProject(clip)
        assertTrue(ProjectOps.trimAudio(p, clip.id, 0, 500))
        assertEquals(500L, clip.durationMs)
        assertEquals(500L, clip.trimEndMs)
        // طلب لا يبلغ الحد الأدنى يبقى مرفوضاً بلا تغيير
        val clip2 = AudioClip(
            uri = "file:///m.mp3", name = "بقية",
            sourceDurationMs = 1000, startMs = 0, trimEndMs = 50
        )
        val p2 = audioProject(clip2)
        assertFalse(ProjectOps.trimAudio(p2, clip2.id, 0, 100))
        assertEquals(50L, clip2.durationMs)
        // بقية عند نهاية المصدر تنمو يساراً ضمن المصدر السابق
        val clip3 = AudioClip(
            uri = "file:///m.mp3", name = "بقية",
            sourceDurationMs = 1000, startMs = 500,
            trimStartMs = 950
        )
        val p3 = audioProject(clip3)
        assertTrue(ProjectOps.trimAudio(p3, clip3.id, 350, 550))
        assertEquals(350L, clip3.startMs)
        assertEquals(800L, clip3.trimStartMs)
        assertEquals(200L, clip3.durationMs)
    }

    @Test fun deleteAudioRangeKeepsExactShortRemainder() {
        // حذف 0..950 من 1000: الباقي 950..1000 بالضبط، لا يوسّعه
        // تطبيع trimStartMs إلى 900..1000
        val clip = AudioClip(
            uri = "file:///m.mp3", name = "موسيقى",
            sourceDurationMs = 1000, startMs = 0
        )
        val p = audioProject(clip)
        assertTrue(ProjectOps.deleteAudioRange(p, clip.id, 0, 950))
        assertEquals(1, p.audioClips.size)
        assertEquals(950L, clip.trimStartMs)
        assertEquals(50L, clip.durationMs)
        // وباقٍ أيمن قصير بعد باقٍ أيسر أيضاً بحدّه الدقيق
        val clip2 = AudioClip(
            uri = "file:///m.mp3", name = "موسيقى",
            sourceDurationMs = 1000, startMs = 0
        )
        val p2 = audioProject(clip2)
        assertTrue(ProjectOps.deleteAudioRange(p2, clip2.id, 100, 950))
        val sorted = p2.audioClips.sortedBy { it.startMs }
        assertEquals(2, sorted.size)
        assertEquals(100L, sorted[0].durationMs)
        assertEquals(950L, sorted[1].trimStartMs)
        assertEquals(50L, sorted[1].durationMs)
        assertEquals(100L, sorted[1].startMs)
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
