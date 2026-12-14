package com.tharunbirla.librecuts.studio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * اختبارات مراجعة مستقلة لـ1.8: بقية إطار الطرفين، تقسيم/
 * تجميد داخل النافذة، قفل الجيران، تطبيع معلّق/تالف، كسب
 * qsin الحقيقي، واتجاهات كل الأنواع.
 */
class StudioTransitionReviewTest {

    private fun clip(
        name: String,
        durationMs: Long = 4000L,
        image: Boolean = false,
        hasAudio: Boolean = true
    ) = VideoClip(
        uri = "file:///$name.${if (image) "jpg" else "mp4"}",
        name = name,
        sourceDurationMs = durationMs,
        isImage = image,
        hasAudio = hasAudio && !image,
        width = 640, height = 360, fps = 30f
    )

    private fun projectOf(vararg clips: VideoClip) =
        StudioProject(clips = clips.toMutableList())

    private fun withTransition(
        clip: VideoClip, type: String = "fade", durationMs: Long = 1000L,
        crossfade: Boolean = true
    ): VideoClip = clip.apply {
        transitionAfter = ClipTransition(type, durationMs, crossfade)
    }

    @Test fun leftoverGuardProtectsBothSides() {
        // القص المتسلسل القديم: 100 و120 بطلب 2ث يعطي 86
        // فيترك وسطاً 14ms قد يخرج بلا إطارات. الصالح الأكبر 66
        assertEquals(66L, TransitionMath.validDuration(2000, 100, 120))
        assertEquals(66L, TransitionMath.validDuration(2000, 120, 100))
        // لا مدة صالحة أصلاً: أي اختيار يترك بقية 1..33
        assertEquals(0L, TransitionMath.validDuration(2000, 100, 67))
        // استهلاك كامل لطرف صالح
        assertEquals(67L, TransitionMath.validDuration(2000, 1000, 67))
        // ثابت عام: لا بقية وسطى 1..33 في أي طرف أبداً
        for (a in 34L..400L step 7) {
            for (b in 34L..400L step 11) {
                for (req in longArrayOf(100, 500, 2000)) {
                    val d = TransitionMath.validDuration(req, a, b)
                    assertTrue(
                        "a=$a b=$b req=$req d=$d",
                        d == 0L || (d >= 34L &&
                            (a - d == 0L || a - d >= 34L) &&
                            (b - d == 0L || b - d >= 34L))
                    )
                }
            }
        }
        // أقصى اللوحة يطابق الفعّالة عند بلوغه
        val p = projectOf(
            withTransition(clip("a", 100), durationMs = 2000),
            clip("b", 120)
        )
        assertEquals(66L, TransitionMath.effectiveDurationMs(p, 0))
        assertEquals(66L, TransitionMath.maxDurationMs(p, 0))
        assertEquals(100L + 120L - 66L, p.mainDurationMs)
    }

    @Test fun adjacentTransitionsOnShortMiddle() {
        // أوسط مستهلَك كلياً بالأسبق: الثاني فعّالته صفر
        // والبدايات/المدة متسقة بلا تداخل نوافذ
        val p = projectOf(
            withTransition(clip("a"), durationMs = 2000),
            withTransition(clip("b", 600), durationMs = 2000),
            clip("c")
        )
        val eff = TransitionMath.effectiveDurations(p)
        assertEquals(600L, eff[0])
        assertEquals(0L, eff[1])
        assertEquals(3400L, p.clipStartMs(1))
        assertEquals(4000L, p.clipStartMs(2))
        assertEquals(8000L, p.mainDurationMs)
        assertNotNull(TransitionMath.windowAt(p, 3999))
        assertNull(TransitionMath.windowAt(p, 4000))
    }

    @Test fun splitAndFreezeInsideWindowRefused() {
        // داخل النافذة (3000..4000): صادراً ووارداً
        val p = projectOf(
            withTransition(clip("a"), durationMs = 1000), clip("b")
        )
        assertNull(ClipOps.splitClip(p, p.clips[0].id, 3500))
        assertNull(ClipOps.splitClip(p, p.clips[1].id, 3500))
        assertNull(ClipOps.freezeAt(p, p.clips[0].id, 3500))
        assertNull(ClipOps.freezeAt(p, p.clips[1].id, 3500))
        assertEquals(2, p.clips.size)
        assertEquals(7000L, p.mainDurationMs)
        // عند بداية النافذة تقسيم الصادرة يحفظ التوقيت كله
        val edge = projectOf(
            withTransition(clip("a"), durationMs = 1000), clip("b")
        )
        assertNotNull(ClipOps.splitClip(edge, edge.clips[0].id, 3000))
        assertEquals(7000L, edge.mainDurationMs)
        assertEquals(3000L, edge.clipStartMs(2))
        // عند نهاية النافذة تقسيم الواردة يحفظه أيضاً
        val edge2 = projectOf(
            withTransition(clip("a"), durationMs = 1000), clip("b")
        )
        assertNotNull(ClipOps.splitClip(edge2, edge2.clips[1].id, 4000))
        assertEquals(7000L, edge2.mainDurationMs)
        assertEquals(3000L, edge2.clipStartMs(1))
    }

    @Test fun lockedNeighborTransitionSurvivesOps() {
        // حذف جار: انتقال السابق المقفل لا يُمسح
        val del = projectOf(
            withTransition(clip("a").apply { locked = true }, durationMs = 800),
            clip("b"), clip("c")
        )
        assertTrue(ClipOps.deleteClip(del, del.clips[1].id))
        assertNotNull(del.clips[0].transitionAfter)
        // ترتيب حول مقفل: انتقاله يبقى
        val move = projectOf(
            withTransition(clip("a").apply { locked = true }, durationMs = 800),
            clip("b"), clip("c"), clip("d")
        )
        assertTrue(ClipOps.moveClip(move, move.clips[3].id, 1))
        assertNotNull(move.clips[0].transitionAfter)
        // إضافة بعد مقفل: انتقاله يبقى عليه والمُدخل بلا انتقال
        val add = projectOf(
            withTransition(clip("a").apply { locked = true }, durationMs = 800),
            clip("b")
        )
        ClipOps.addClip(add, clip("x"), add.clips[0].id)
        assertEquals(listOf("a", "x", "b"), add.clips.map { it.name })
        assertNotNull(add.clips[0].transitionAfter)
        assertNull(add.clips[1].transitionAfter)
        // تجميد قبل مقطع سابقُه مقفل بانتقال
        val freeze = projectOf(
            withTransition(clip("a").apply { locked = true }, durationMs = 1000),
            clip("b")
        )
        val frozen = ClipOps.freezeAt(freeze, freeze.clips[1].id, 3000)
        assertNotNull(frozen)
        assertNotNull(freeze.clips[0].transitionAfter)
        assertNull(frozen!!.transitionAfter)
    }

    @Test fun normalizeDropsDanglingAndZeroTransitions() {
        // انتقال على آخر مقطع/مقطع وحيد معلّق يُسقط
        val single = projectOf(withTransition(clip("a"), durationMs = 800))
        single.normalize()
        assertNull(single.clips[0].transitionAfter)
        val last = projectOf(
            clip("a"), withTransition(clip("b"), durationMs = 800)
        )
        last.normalize()
        assertNull(last.clips[1].transitionAfter)
        // مدة صفر/سالبة لا تولّد انتقالاً من لا شيء
        for (bad in longArrayOf(0L, -500L)) {
            val p = projectOf(
                clip("a").apply {
                    transitionAfter = ClipTransition("fade", bad)
                },
                clip("b")
            )
            p.normalize()
            assertNull(p.clips[0].transitionAfter)
        }
        // كائن انتقال فارغ في JSON (حقول غائبة) يُسقط لا يصير 100ms
        val json = """
            {"id":"x1","clips":[
              {"id":"c1","uri":"file:///a.mp4","sourceDurationMs":4000,
               "speed":1.0,"volume":1.0,"transitionAfter":{"durationMs":0}},
              {"id":"c2","uri":"file:///b.mp4","sourceDurationMs":4000,
               "speed":1.0,"volume":1.0}],
             "audioClips":[],"textItems":[],"overlayItems":[]}
        """.trimIndent()
        val restored = DraftStore.fromJson(json)
        assertNotNull(restored)
        assertNull(restored!!.clips[0].transitionAfter)
        assertEquals(8000L, restored.mainDurationMs)
        // إضافة في النهاية بعد معلّق: لا انتقال على الحد الجديد
        val append = projectOf(
            withTransition(clip("a"), durationMs = 800)
        )
        ClipOps.addClip(append, clip("b"), null)
        assertNull(append.clips[0].transitionAfter)
        assertNull(append.clips[1].transitionAfter)
        assertEquals(8000L, append.mainDurationMs)
    }

    @Test fun audioGainsMatchAfadeQsin() {
        // qsin في FFmpeg هي sin لا sin² (فحص RMS): عند ربع
        // النافذة الواردة sin(pi/8) والصادرة cos(pi/8)
        val p = projectOf(
            withTransition(clip("a"), durationMs = 1000), clip("b")
        )
        val gains = TransitionMath.originalGainsAt(p, 3250)
        assertEquals(0.9239f, gains.first.second, 0.001f)
        assertEquals(0.3827f, gains.second.second, 0.001f)
        // تلاشي الموسيقى بنفس المنحنى
        assertEquals(
            0.3827f, AudioMath.fadeGain(250, 4000, 1000, 0), 0.001f
        )
        // ducking فوق النافذة يضرب الطرفين معاً
        p.audioClips.add(
            AudioClip(
                uri = "file:///m.mp3", name = "م",
                sourceDurationMs = 8000, startMs = 0, volume = 1f
            )
        )
        val ducked = TransitionMath.originalGainsAt(p, 3500)
        // duckAmount الافتراضي 0.6 تحت موسيقى حاضرة: عامل 0.4
        assertEquals(0.7071f * 0.4f, ducked.first.second, 0.001f)
        assertEquals(0.7071f * 0.4f, ducked.second.second, 0.001f)
    }

    @Test fun allTypePosesDirections() {
        fun pose(type: String, u: Double) = TransitionMath.poseAt(type, u)
        // انزلاق: الواردة تأتي من جهة عكس اسم الاتجاه
        assertTrue(pose("slide_left", 0.0).incoming.txFrac > 0f)
        assertTrue(pose("slide_right", 0.0).incoming.txFrac < 0f)
        assertTrue(pose("slide_up", 0.0).incoming.tyFrac > 0f)
        assertTrue(pose("slide_down", 0.0).incoming.tyFrac < 0f)
        // دفع: الصادرة تخرج باتجاه الاسم والواردة تتبعها
        assertTrue(pose("push_left", 0.5).outgoing.txFrac < 0f)
        assertTrue(pose("push_right", 0.5).outgoing.txFrac > 0f)
        assertTrue(pose("push_up", 0.5).outgoing.tyFrac < 0f)
        assertTrue(pose("push_down", 0.5).outgoing.tyFrac > 0f)
        // مسح: الكشف يبدأ من جهة عكس الاسم ويتقدم نحوه
        assertEquals(
            0.5f, pose("wipe_right", 0.5).incoming.clipFrac!![2], 0.001f
        )
        assertEquals(
            0.5f, pose("wipe_left", 0.5).incoming.clipFrac!![0], 0.001f
        )
        assertEquals(
            0.5f, pose("wipe_down", 0.5).incoming.clipFrac!![3], 0.001f
        )
        assertEquals(
            0.5f, pose("wipe_up", 0.5).incoming.clipFrac!![1], 0.001f
        )
        // تكبير/تصغير/دوران/تمويه/دائرة/أسود/أبيض
        assertTrue(pose("zoom_in", 0.0).incoming.scale < 1f)
        assertTrue(pose("zoom_out", 0.0).incoming.scale > 1f)
        assertEquals(-8f, pose("rotate", 0.0).incoming.rotationDeg, 0.001f)
        assertEquals(0f, pose("rotate", 1.0).incoming.rotationDeg, 0.001f)
        assertTrue(pose("blur", 0.5).outgoing.blurFrac > 0f)
        assertTrue(pose("blur", 0.5).incoming.blurFrac > 0f)
        assertEquals(1f, pose("circle", 1.0).incoming.circleFrac!!, 0.001f)
        assertEquals(1f, pose("fadeblack", 0.5).shadeAlpha, 0.001f)
        assertFalse(pose("fadeblack", 0.5).shadeWhite)
        assertTrue(pose("fadewhite", 0.5).shadeWhite)
        // كل الأنواع تنتهي بواردة كاملة الوضع عند u=1
        for (type in TransitionMath.TYPES) {
            val end = pose(type.id, 1.0)
            assertEquals(type.id, 1f, end.incoming.alpha, 0.001f)
            assertEquals(type.id, 0f, end.incoming.txFrac, 0.001f)
            assertEquals(type.id, 0f, end.incoming.tyFrac, 0.001f)
            assertEquals(type.id, 0f, end.shadeAlpha, 0.001f)
        }
    }

    @Test fun exportSegmentsRespectLeftoverGuard() {
        // 100 و120 بطلب 2ث: فعّالة 66 وقطع وسط 34 و54 لا 14
        val p = projectOf(
            withTransition(clip("a", 100), durationMs = 2000),
            clip("b", 120)
        )
        val args = ExportCommand.build(
            p, listOf("a.mp4", "b.mp4"), emptyList(), "out.mp4"
        )
        val graph = args[args.indexOf("-filter_complex") + 1]
        assertTrue(graph.contains("trim=start=0.0000:duration=0.0340"))
        assertTrue(graph.contains("trim=start=0.0660:duration=0.0540"))
        assertFalse(graph.contains("duration=0.0140"))
        // مقطع واحد بانتقال معلّق: مسار بلا قطع
        val single = projectOf(withTransition(clip("a"), durationMs = 800))
        val singleArgs = ExportCommand.build(
            single, listOf("a.mp4"), emptyList(), "out.mp4"
        )
        val singleGraph =
            singleArgs[singleArgs.indexOf("-filter_complex") + 1]
        assertFalse(singleGraph.contains("vb0"))
        // حدّ فعّالته صفر (أوسط مستهلَك بالأسبق): لا قطعة حدّ
        // له في التصدير، وقطعة الأسبق وحدها
        val zero = projectOf(
            withTransition(clip("a"), durationMs = 2000),
            withTransition(clip("b", 600), durationMs = 2000),
            clip("c")
        )
        assertEquals(0L, TransitionMath.effectiveDurationMs(zero, 1))
        val zeroArgs = ExportCommand.build(
            zero, listOf("a.mp4", "b.mp4", "c.mp4"),
            emptyList(), "out.mp4"
        )
        val zeroGraph = zeroArgs[zeroArgs.indexOf("-filter_complex") + 1]
        assertTrue(zeroGraph.contains("[vb0]"))
        assertFalse(zeroGraph.contains("[vb1]"))
    }

    @Test fun transitionCopyIndependence() {
        // تقسيم/تكرار: تعديل انتقال النصف/النسخة لا يسرّب للأصل
        val dup = projectOf(
            withTransition(clip("a"), type = "fade", durationMs = 800),
            clip("b")
        )
        val copy = ClipOps.duplicateClip(dup, dup.clips[0].id)!!
        copy.transitionAfter!!.type = "circle"
        copy.transitionAfter!!.durationMs = 300
        assertNull(dup.clips[0].transitionAfter)
        val split = projectOf(
            withTransition(clip("a"), type = "fade", durationMs = 800),
            clip("b")
        )
        val right = ClipOps.splitClip(split, split.clips[0].id, 2000)!!
        right.transitionAfter!!.type = "wipe_up"
        assertNull(split.clips[0].transitionAfter)
        assertEquals("wipe_up", split.clips[1].transitionAfter?.type)
    }
}
