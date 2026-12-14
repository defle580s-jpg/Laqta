package com.tharunbirla.librecuts.studio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StudioClipTest {

    private fun video(
        name: String = "مقطع",
        source: Long = 10000,
        trimStart: Long = 0,
        trimEnd: Long = 0,
        hasAudio: Boolean = true
    ) = VideoClip(
        uri = "file:///$name.mp4", name = name,
        sourceDurationMs = source, trimStartMs = trimStart, trimEndMs = trimEnd,
        hasAudio = hasAudio, width = 640, height = 360, fps = 30f
    )

    private fun project(vararg clips: VideoClip) = StudioProject(
        clips = clips.toMutableList()
    )

    @Test fun constantSpeedDurationAndMapping() {
        val clip = video(trimStart = 2000, trimEnd = 8000).apply { speed = 2f }
        assertEquals(3000L, clip.durationMs)
        assertEquals(4000L, ClipMath.sourceTimeAt(clip, 1000))
        clip.speed = 0.5f
        assertEquals(12000L, clip.durationMs)
        assertEquals(3000L, ClipMath.sourceTimeAt(clip, 2000))
        clip.speed = 5f
        assertEquals(1200L, clip.durationMs)
        clip.speed = 0.1f
        assertEquals(60000L, clip.durationMs)
    }

    @Test fun curveDurationMappingRoundTrip() {
        val clip = video(source = 10000).apply {
            speedPoints = mutableListOf(
                SpeedPoint(0f, 0.5f), SpeedPoint(0.5f, 0.5f), SpeedPoint(1f, 2f)
            )
        }
        // النصف الأول 5000/0.5=10000، الثاني 5000*ln(4)/1.5≈4621
        assertEquals(14621L, clip.durationMs)
        // ذهاب وإياب زمن مشروع <-> مسافة مصدر عبر المنحنى كله
        for (offset in listOf(0L, 2000L, 9999L, 10000L, 12000L, 14621L)) {
            val d = ClipMath.projectToSourceMs(clip, offset.toDouble())
            val back = ClipMath.sourceToProjectMs(clip, d)
            assertEquals(offset.toDouble(), back, 2.0)
        }
        assertEquals(0.5f, ClipMath.speedAtProjectOffset(clip, 0), 0.01f)
        assertEquals(2f, ClipMath.speedAtProjectOffset(clip, clip.durationMs), 0.05f)
        // منتصف النصف الثاني مصدراً (u=0.75) سرعته 1.25
        assertEquals(1.25f, ClipMath.speedAtU(clip, 0.75), 0.01f)
    }

    @Test fun flatCurveKeepsPointSpeed() {
        val clip = video(source = 8000).apply {
            speed = 1f
            speedPoints = mutableListOf(SpeedPoint(0f, 2f), SpeedPoint(1f, 2f))
        }
        assertEquals(4000L, clip.durationMs)
    }

    @Test fun reversedMappingAndDuration() {
        val clip = video(trimStart = 1000, trimEnd = 7000).apply {
            reversed = true
            speed = 2f
        }
        assertEquals(3000L, clip.durationMs)
        assertEquals(7000L, ClipMath.sourceTimeAt(clip, 0))
        assertEquals(5000L, ClipMath.sourceTimeAt(clip, 1000))
        assertEquals(1000L, ClipMath.sourceTimeAt(clip, 3000))
    }

    @Test fun imageAndFreezeDurations() {
        val image = VideoClip(
            uri = "file:///a.jpg", isImage = true, sourceDurationMs = 5000,
            width = 800, height = 600
        )
        assertEquals(5000L, image.durationMs)
        ClipOps.setImageDuration(image, 2500)
        assertEquals(2500L, image.durationMs)
        val freeze = video().apply {
            trimStartMs = 3000
            freezeDurationMs = 2000
        }
        assertEquals(2000L, freeze.durationMs)
        assertEquals(3000L, ClipMath.sourceTimeAt(freeze, 1500))
        assertFalse(ClipMath.clipAudible(freeze))
        assertFalse(ClipMath.clipAudible(image))
    }

    @Test fun splitConstantAndCurve() {
        val p = project(video(source = 10000).apply { speed = 2f })
        val right = ClipOps.splitClip(p, p.clips[0].id, 2000)
        assertNotNull(right)
        assertEquals(2, p.clips.size)
        assertEquals(4000L, ClipMath.sourceLenMs(p.clips[0]))
        assertEquals(4000L, p.clips[1].trimStartMs)
        assertEquals(5000L, p.mainDurationMs)

        val curved = video(source = 10000).apply {
            speedPoints = ClipOps.curvePresetPoints(
                listOf(0.5f, 0.5f, 1f, 2f, 2f)
            ).toMutableList()
        }
        val totalBefore = curved.durationMs
        val p2 = project(curved)
        val cutAt = totalBefore / 2
        val right2 = ClipOps.splitClip(p2, curved.id, cutAt)
        assertNotNull(right2)
        // مجموع النصفين = الأصل (تقريب ملي)
        assertEquals(totalBefore, p2.mainDurationMs)
        // سرعة عند القطع محفوظة في طرفي النصفين
        val leftEnd = ClipMath.speedAtU(p2.clips[0], 1.0)
        val rightStart = ClipMath.speedAtU(p2.clips[1], 0.0)
        assertEquals(leftEnd, rightStart, 0.02f)
    }

    @Test fun splitReversedImageFreeze() {
        val rev = video(trimStart = 1000, trimEnd = 9000).apply { reversed = true }
        val p = project(rev)
        val right = ClipOps.splitClip(p, rev.id, 3000)
        assertNotNull(right)
        // اليسار تشغيله من 9000 نزولاً إلى 6000، واليمين 6000 إلى 1000
        assertEquals(6000L, p.clips[0].trimStartMs)
        assertEquals(9000L, p.clips[0].trimEndMs)
        assertEquals(1000L, p.clips[1].trimStartMs)
        assertEquals(6000L, p.clips[1].trimEndMs)
        assertTrue(p.clips[0].reversed && p.clips[1].reversed)
        assertEquals(8000L, p.mainDurationMs)

        val image = VideoClip(
            uri = "file:///a.jpg", isImage = true, sourceDurationMs = 5000
        )
        val p2 = project(image)
        assertNotNull(ClipOps.splitClip(p2, image.id, 2000))
        assertEquals(2000L, p2.clips[0].durationMs)
        assertEquals(3000L, p2.clips[1].durationMs)

        val freeze = video().apply { trimStartMs = 4000; freezeDurationMs = 3000 }
        val p3 = project(freeze)
        assertNotNull(ClipOps.splitClip(p3, freeze.id, 1000))
        assertEquals(1000L, p3.clips[0].durationMs)
        assertEquals(2000L, p3.clips[1].durationMs)
        assertEquals(4000L, p3.clips[1].trimStartMs)

        // تقسيم عند حافة أو مقفل يرفض
        assertNull(ClipOps.splitClip(p3, p3.clips[0].id, 50))
        p3.clips[0].locked = true
        assertNull(ClipOps.splitClip(p3, p3.clips[0].id, 500))
    }

    @Test fun duplicateDeleteReorderAdd() {
        val a = video("a", 4000)
        val b = video("b", 6000)
        val c = video("c", 2000)
        val p = project(a, b)
        ClipOps.addClip(p, c, afterId = a.id)
        assertEquals(listOf("a", "c", "b"), p.clips.map { it.name })
        val copy = ClipOps.duplicateClip(p, b.id)
        assertNotNull(copy)
        assertEquals(listOf("a", "c", "b", "b"), p.clips.map { it.name })
        assertTrue(ClipOps.moveClip(p, copy!!.id, 0))
        assertEquals("b", p.clips[0].name)
        assertTrue(ClipOps.deleteClip(p, copy.id))
        assertEquals(3, p.clips.size)
        // مقفل لا يحذف ولا ينقل
        a.locked = true
        assertFalse(ClipOps.deleteClip(p, a.id))
        assertFalse(ClipOps.moveClip(p, a.id, 2))
        // إضافة في النهاية
        ClipOps.addClip(p, video("d", 1000))
        assertEquals("d", p.clips.last().name)
    }

    @Test fun trimEdgesNormalReversedCurve() {
        val clip = video(source = 10000, trimStart = 2000, trimEnd = 8000)
        val p = project(clip)
        // سحب اليسرى يميناً ثانية: بداية المصدر 3000
        assertTrue(ClipOps.trimEdge(p, clip.id, leftEdge = true, targetMs = 1000))
        assertEquals(3000L, clip.trimStartMs)
        assertEquals(5000L, clip.durationMs)
        // سحب اليمنى يساراً: النهاية عند 4000 مشروعاً
        assertTrue(ClipOps.trimEdge(p, clip.id, leftEdge = false, targetMs = 4000))
        assertEquals(7000L, clip.trimEndMs)
        // تمديد اليسرى عودة للمصدر المتاح
        assertTrue(ClipOps.trimEdge(p, clip.id, leftEdge = true, targetMs = -500))
        assertEquals(2500L, clip.trimStartMs)

        val rev = video(source = 10000, trimStart = 1000, trimEnd = 9000)
            .apply { reversed = true }
        val p2 = project(rev)
        // يسار العكس = نهاية المصدر: تقصيره ينقص trimEnd
        assertTrue(ClipOps.trimEdge(p2, rev.id, leftEdge = true, targetMs = 2000))
        assertEquals(7000L, rev.trimEndMs)
        assertEquals(1000L, rev.trimStartMs)
        // يمين العكس = بداية المصدر
        assertTrue(ClipOps.trimEdge(p2, rev.id, leftEdge = false, targetMs = 5000))
        assertEquals(2000L, rev.trimStartMs)

        val curved = video(source = 10000).apply {
            speedPoints = ClipOps.curvePresetPoints(
                listOf(0.5f, 1f, 2f)
            ).toMutableList()
        }
        val p3 = project(curved)
        val before = curved.durationMs
        // قص اليسرى بمقدار مشروعي: المدة تنقص والمنحنى يبقى صالحاً
        assertTrue(ClipOps.trimEdge(p3, curved.id, leftEdge = true, targetMs = 1000))
        assertTrue(curved.durationMs < before)
        assertTrue(ClipMath.hasCurve(curved))
        assertTrue(ClipMath.speedAtU(curved, 0.0) > 0.5f)
    }

    @Test fun trimImageFreezeEdges() {
        val image = VideoClip(
            uri = "file:///a.jpg", isImage = true, sourceDurationMs = 5000
        )
        val p = project(image)
        assertTrue(ClipOps.trimEdge(p, image.id, leftEdge = false, targetMs = 8000))
        assertEquals(8000L, image.durationMs)
        assertTrue(ClipOps.trimEdge(p, image.id, leftEdge = true, targetMs = 3000))
        assertEquals(5000L, image.durationMs)

        val freeze = video().apply { trimStartMs = 2000; freezeDurationMs = 2000 }
        val p2 = project(freeze)
        assertTrue(ClipOps.trimEdge(p2, freeze.id, leftEdge = false, targetMs = 3500))
        assertEquals(3500L, freeze.durationMs)
    }

    @Test fun freezeAtInsertsBetweenHalves() {
        val clip = video(source = 10000)
        val p = project(clip)
        val freeze = ClipOps.freezeAt(p, clip.id, 4000, freezeMs = 2000)
        assertNotNull(freeze)
        assertEquals(3, p.clips.size)
        assertEquals(4000L, p.clips[0].durationMs)
        assertEquals(2000L, p.clips[1].durationMs)
        assertEquals(4000L, p.clips[1].trimStartMs)
        assertEquals(6000L, p.clips[2].durationMs)
        assertEquals(12000L, p.mainDurationMs)
        // عند الحافة: يُدخل قبل/بعد بلا تقسيم
        val p2 = project(video(source = 5000))
        assertNotNull(ClipOps.freezeAt(p2, p2.clips[0].id, 0, 1000))
        assertEquals(2, p2.clips.size)
        assertTrue(ClipMath.isFreeze(p2.clips[0]))
    }

    @Test fun replacePreservesTrimSpeedClamped() {
        val clip = video(source = 10000, trimStart = 2000, trimEnd = 8000)
            .apply { speed = 2f; volume = 0.5f }
        val p = project(clip)
        val replacement = video("جديد", source = 5000)
        assertTrue(ClipOps.replaceClip(p, clip.id, replacement))
        assertEquals("جديد", clip.name)
        // نافذة قص 6ث على مصدر 5ث: تُزاح لتشمله كله بدل سحقها
        // (مراجعة 1.6: إبقاء البداية كان يترك 3ث فقط)
        assertEquals(0L, clip.trimStartMs)
        assertEquals(0L, clip.trimEndMs)
        assertEquals(2f, clip.speed, 0.001f)
        assertEquals(0.5f, clip.volume, 0.001f)
        // استبدال بصورة يحفظ مدة العرض
        val image = VideoClip(
            uri = "file:///a.jpg", isImage = true, sourceDurationMs = 5000,
            width = 100, height = 100
        )
        val before = clip.durationMs
        assertTrue(ClipOps.replaceClip(p, clip.id, image))
        assertTrue(clip.isImage)
        assertEquals(before, clip.durationMs)
        // ومقفل يرفض
        clip.locked = true
        assertFalse(ClipOps.replaceClip(p, clip.id, video("x", 3000)))
    }

    @Test fun atempoChainProductAndBounds() {
        for (speed in listOf(0.1, 0.25, 0.5, 1.0, 1.7, 2.0, 4.0, 5.0)) {
            val factors = ClipMath.atempoChain(speed)
            val product = factors.fold(1.0) { acc, f -> acc * f }
            assertEquals(speed, product, 0.001)
            assertTrue(factors.all { it in 0.5..2.0 })
        }
        assertTrue(ClipMath.atempoChain(1.0).isEmpty())
    }

    @Test fun audioSegmentsMatchCurveDuration() {
        val clip = video(source = 10000).apply {
            speedPoints = ClipOps.curvePresetPoints(
                listOf(0.5f, 1f, 2f, 1f, 0.5f)
            ).toMutableList()
        }
        val segments = ClipMath.audioSegments(clip)
        // قطع المنحدر تُقسّم حتى ينحصر انحراف الصوت عن الصورة
        // داخلها، فهي أكثر من قطع النقاط الأربع الأصلية
        assertTrue(segments.size > 4)
        val totalAudioMs = segments.sumOf { (from, to, avg) -> (to - from) / avg }
        assertEquals(clip.durationMs.toDouble(), totalAudioMs, 2.0)
    }

    @Test fun exportCommandMultiClipSilentReverseFreeze() {
        val a = video("a", 6000).apply { speed = 2f }
        val silent = video("b", 4000, hasAudio = false)
        val image = VideoClip(
            uri = "file:///a.jpg", name = "صورة", isImage = true,
            sourceDurationMs = 3000, width = 640, height = 360
        )
        val rev = video("c", 5000).apply { reversed = true }
        val freeze = video("d", 8000).apply {
            trimStartMs = 2000; freezeDurationMs = 1500; hasAudio = false
        }
        val p = project(a, silent, image, rev, freeze)
        p.audioClips += AudioClip(
            uri = "file:///m.mp3", name = "موسيقى",
            sourceDurationMs = 20000, startMs = 1000, trimEndMs = 5000
        )
        p.textItems += TextItem(text = "نص", startMs = 500, durationMs = 2000)
        val args = ExportCommand.build(
            p,
            listOf("a.mp4", "b.mp4", "a.jpg", "c.mp4", "d.mp4"),
            listOf("m.mp3"),
            "out.mp4"
        )
        val joined = args.joinToString(" ")
        assertTrue(joined.contains("atempo=2.0000"))
        assertTrue(joined.contains("reverse"))
        assertTrue(joined.contains("areverse"))
        assertTrue(joined.contains("tpad=stop_mode=clone"))
        assertTrue(joined.contains("anullsrc")) // صامت/صورة/تجميد
        assertTrue(joined.contains("concat=n=5:v=1:a=0"))
        assertTrue(joined.contains("concat=n=5:v=0:a=1"))
        // مدة المشروع: 3000+4000+3000+5000+1500
        assertEquals(16500L, p.mainDurationMs)
        assertTrue(args.contains("16.5000"))
    }

    @Test fun exportCurveUsesSetptsLogAndSegmentAtempo() {
        val clip = video(source = 10000).apply {
            speedPoints = ClipOps.curvePresetPoints(
                listOf(0.5f, 1f, 2f)
            ).toMutableList()
        }
        val p = project(clip)
        val args = ExportCommand.build(p, listOf("a.mp4"), emptyList(), "out.mp4")
        val joined = args.joinToString(" ")
        assertTrue(joined.contains("log(1+"))
        // قطع atempo مقسّمة داخل المنحدر لانحراف ≤40ms لا قطعة
        // بمتوسط واحد لكل نصف منحنى
        assertTrue(joined.contains("asplit=10"))
        assertTrue(joined.contains("atempo="))
    }

    @Test fun oldDraft15LoadsWithClipDefaults() {
        // مسودة بصيغة 1.5: لا حقول سرعة/حجم/قفل في المقطع
        val json = """
            {"id":"old1","name":"قديم","clips":[
              {"id":"c1","uri":"file:///v.mp4","name":"مقطع",
               "sourceDurationMs":8000,"trimStartMs":1000,"trimEndMs":6000,
               "isImage":false,"hasAudio":true,"width":640,"height":360}
            ],"audioClips":[],"textItems":[],"overlayItems":[],
             "originalVolume":1.0,"originalMuted":false,"duckAmount":0.6}
        """.trimIndent()
        val loaded = DraftStore.fromJson(json)
        assertNotNull(loaded)
        val clip = loaded!!.clips[0]
        assertEquals(1f, clip.speed, 0.001f)
        assertEquals(1f, clip.volume, 0.001f)
        assertFalse(clip.muted)
        assertFalse(clip.reversed)
        assertEquals(5000L, clip.durationMs)
        assertTrue(clip.speedPoints.isEmpty())
    }

    @Test fun normalizeCorruptClipValues() {
        val clip = video(source = 10000).apply {
            speed = Float.NaN
            volume = 99f
            speedPoints = mutableListOf(
                SpeedPoint(2f, 99f), SpeedPoint(-1f, 0f),
                SpeedPoint(0.5f, Float.POSITIVE_INFINITY)
            )
        }
        val p = project(clip)
        p.normalize()
        assertTrue(clip.speed in ClipMath.MIN_SPEED..ClipMath.MAX_SPEED)
        assertEquals(2f, clip.volume, 0.001f)
        assertTrue(clip.speedPoints.all {
            it.u in 0f..1f && it.speed in ClipMath.MIN_SPEED..ClipMath.MAX_SPEED
        })
        assertTrue(clip.durationMs > 0L)
    }

    @Test fun perClipVolumeInOriginalGain() {
        val a = video("a", 4000).apply { volume = 0.5f }
        val b = video("b", 4000).apply { muted = true }
        val p = project(a, b)
        p.duckAmount = 0f
        assertEquals(0.5f, AudioMath.originalGainAt(p, 1000), 0.001f)
        assertEquals(0f, AudioMath.originalGainAt(p, 5000), 0.001f)
        assertEquals(0f, AudioMath.originalGainAt(p, 9000), 0.001f) // ذيل
    }

    @Test fun undoSnapshotRoundTripWithClips() {
        val a = video("a", 6000).apply {
            speedPoints = ClipOps.curvePresetPoints(listOf(0.5f, 2f)).toMutableList()
            reversed = true
        }
        val image = VideoClip(
            uri = "file:///a.jpg", isImage = true, sourceDurationMs = 3000
        )
        val p = project(a, image)
        val restored = DraftStore.fromJson(DraftStore.toJson(p))
        assertNotNull(restored)
        assertEquals(p.mainDurationMs, restored!!.mainDurationMs)
        assertTrue(restored.clips[0].reversed)
        assertEquals(2, restored.clips[0].speedPoints.size)
        assertTrue(restored.clips[1].isImage)
    }
}
