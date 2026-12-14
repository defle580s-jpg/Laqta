package com.tharunbirla.librecuts.studio

import com.tharunbirla.librecuts.GeneratedAudio
import com.tharunbirla.librecuts.PhotoLibrary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * 7.1: تدقيق شامل لـ7.0 بلا أي إضافة — كل كتالوج كاملاً
 * ومسودات قديمة/تالفة/مصنوعة تفتح بقيم آمنة.
 */
class StudioAudit71Test {

    @Test fun all156SoundsRenderAudibleWithoutClipping() {
        assertEquals(156, GeneratedAudio.items.size)
        assertEquals(156, GeneratedAudio.items.map { it.id }.distinct().size)
        for (item in GeneratedAudio.items) {
            val samples = GeneratedAudio.renderSamples(item, 8000)
            assertEquals(item.name, (item.seconds * 8000).toInt(), samples.size)
            var peak = 0.0
            var sumSq = 0.0
            var clipped = 0
            var silentRun = 0
            var maxSilentRun = 0
            for (s in samples) {
                val v = s / 32767.0
                peak = maxOf(peak, abs(v))
                sumSq += v * v
                if (abs(v) > 0.98) clipped++
                if (s.toInt() == 0) {
                    silentRun++
                    maxSilentRun = maxOf(maxSilentRun, silentRun)
                } else silentRun = 0
            }
            val rms = sqrt(sumSq / samples.size)
            assertTrue("${item.name} peak=$peak", peak > 0.25)
            assertTrue("${item.name} rms=$rms", rms > 0.03)
            assertTrue(
                "${item.name} clipped=$clipped/${samples.size}",
                clipped < samples.size / 100
            )
            // صمت داخلي أطول من ثانية = تقطيع مسموع لا تصميم
            assertTrue(
                "${item.name} silentRun=$maxSilentRun",
                maxSilentRun < 8000
            )
        }
    }

    @Test fun all134FiltersChangePixelsReally() {
        // الكتالوج 134 بمنها «طبيعي» (none)؛ 133 فلتراً فعلياً
        assertEquals(134, ColorMath.PRESETS.size)
        val presets = ColorMath.PRESETS.filter { it.id != "none" }
        assertEquals(133, presets.size)
        assertEquals(133, presets.map { it.id }.distinct().size)
        val probes = listOf(
            floatArrayOf(0.2f, 0.4f, 0.6f),
            floatArrayOf(0.7f, 0.3f, 0.2f),
            floatArrayOf(0.5f, 0.5f, 0.5f),
            floatArrayOf(0.1f, 0.8f, 0.3f)
        )
        for (preset in presets) {
            val eff = ColorMath.effective(
                ColorGrade(presetId = preset.id, presetStrength = 1f)
            )
            var maxDiff = 0f
            for (p in probes) {
                val out = ColorMath.apply(eff, p[0], p[1], p[2])
                for (i in 0..2) {
                    assertTrue(preset.name, out[i].isFinite())
                    maxDiff = maxOf(maxDiff, abs(out[i] - p[i]))
                }
            }
            assertTrue("${preset.name} diff=$maxDiff", maxDiff > 0.02f)
        }
    }

    @Test fun all118TransitionsPoseFiniteWithFullEnds() {
        assertEquals(128, TransitionMath.TYPES.size) // 118 قديم + 10 xfade (7.2)
        assertEquals(
            128, TransitionMath.TYPES.map { it.id }.distinct().size
        )
        assertEquals(13, TransitionMath.EASINGS.size)
        for (type in TransitionMath.TYPES) {
            for (easing in TransitionMath.EASINGS) {
                for (u in listOf(0.0, 0.25, 0.5, 0.75, 1.0)) {
                    val pose = TransitionMath.poseAt(type.id, u, easing.id)
                    val values = listOf(
                        pose.outgoing.alpha, pose.incoming.alpha,
                        pose.outgoing.scale, pose.incoming.scale,
                        pose.outgoing.txFrac, pose.incoming.txFrac,
                        pose.outgoing.tyFrac, pose.incoming.tyFrac,
                        pose.outgoing.rotationDeg,
                        pose.incoming.rotationDeg, pose.shadeAlpha
                    )
                    assertTrue(
                        "${type.id}/${easing.id}/$u",
                        values.all { it.isFinite() }
                    )
                }
            }
            val end = TransitionMath.poseAt(type.id, 1.0, "smooth")
            // الواردة كاملة في النهاية (الصادرة قد تبقى تحتها
            // مغطاة، فشفافيتها ليست شرطاً)
            assertTrue(type.id, end.incoming.alpha > 0.99f)
            assertTrue(type.id, end.shadeAlpha < 0.01f)
            assertTrue(type.id, abs(end.incoming.txFrac) < 0.01f)
            assertTrue(type.id, abs(end.incoming.tyFrac) < 0.01f)
        }
    }

    @Test fun textAndPhotoCatalogsCompleteAndDistinct() {
        assertEquals(96, TextStyles.presets.size)
        assertEquals(96, TextStyles.presets.map { it.id }.distinct().size)
        assertEquals(110, PhotoLibrary.filters.size)
        assertEquals(49, PhotoLibrary.frames.size)
        assertEquals(84, PhotoLibrary.stickers.size)
        assertEquals(60, PhotoLibrary.textStyles.size)
        assertEquals(26, PhotoLibrary.collageLayouts.size)
        assertEquals(56, PhotoLibrary.collageBackgrounds.size)
    }

    @Test fun oldAndCorruptDraftsOpenSafely() {
        // مسودة 1.4 الشكل: حقول كثيرة غائبة كلياً
        val old = DraftStore.fromJson(
            """{"id":"old1","name":"قديمة","clips":[{"id":"c1","uri":"content://x/1","sourceDurationMs":5000}],"audioClips":[],"textItems":[]}"""
        )
        assertTrue(old != null)
        assertEquals(1, old!!.clips.size)
        assertEquals(1f, old.clips[0].speed, 0.001f)
        assertEquals(1f, old.clips[0].volume, 0.001f)

        // مسودة مصنوعة بقيم تالفة/خارج المدى في كل مكان
        val corrupt = DraftStore.fromJson(
            """{"id":"../evil","name":null,"createdAt":-5,"updatedAt":99999999999999,"coverMs":-100,"originalVolume":99,"duckAmount":-3,"aspect":"bogus","clips":[{"id":"c","uri":"content://x/2","sourceDurationMs":-1,"speed":0,"volume":99,"color":{"presetId":"nope","brightness":99},"transitionAfter":{"type":"nope","durationMs":99999,"easing":"nope"}},{"id":"c","uri":"content://x/3","sourceDurationMs":4000}],"audioClips":[{"id":"a","uri":"content://x/4","startMs":-9,"volume":99,"fadeInMs":99999}],"textItems":[{"id":"t","text":null,"startMs":-1,"durationMs":0,"opacity":99,"animIn":"nope"}],"overlayItems":[{"id":"o","kind":"video","uri":"","durationMs":0}],"subtitleCues":[{"id":"s","startMs":500,"endMs":100,"text":"مرحبا"}],"subtitleStyle":{"presetId":"nope","sizeFrac":99,"position":"nope"}}"""
        )
        assertTrue(corrupt != null)
        val p = corrupt!!
        assertTrue(!p.id.contains("/"))
        assertEquals(0L, p.coverMs)
        assertTrue(p.createdAt in 1..System.currentTimeMillis())
        assertTrue(p.updatedAt in 1..System.currentTimeMillis())
        assertEquals(2f, p.originalVolume, 0.001f)
        assertEquals(0f, p.duckAmount, 0.001f)
        assertEquals("original", p.aspect)
        assertEquals(2, p.clips.size)
        assertEquals(2, p.clips.map { it.id }.distinct().size)
        assertEquals("none", p.clips[0].color!!.presetId)
        assertEquals(1f, p.clips[0].color!!.brightness, 0.001f)
        assertTrue(p.clips[1].transitionAfter == null)
        assertEquals(0L, p.audioClips[0].startMs)
        assertEquals(5000L, p.audioClips[0].fadeInMs)
        assertEquals("none", p.textItems[0].animIn)
        assertTrue(p.overlayItems.isEmpty())
        assertTrue(p.subtitleCues[0].endMs > p.subtitleCues[0].startMs)
        assertEquals("classic", p.subtitleStyle!!.presetId)
        assertEquals("bottom", p.subtitleStyle!!.position)
        assertTrue(p.durationMs in 0..StudioProject.MAX_TIMELINE_MS + 600_000L)
    }

    @Test fun canvasSaveRestoreBalancedInTimeline() {
        // كراش LC-500 (7.0 على هاتف محمد): restore زائدة في
        // drawOverlayLanes وsave بلا restore في drawSubtitleLanes.
        // فحص مصدر يمنع رجوع عدم التوازن في أي ملف رسم
        val roots = listOf(
            java.io.File("app/src/main/java"),
            java.io.File("../app/src/main/java"),
            java.io.File("src/main/java")
        )
        val root = roots.firstOrNull { it.exists() } ?: return
        root.walkTopDown().filter { it.extension == "kt" }.forEach { f ->
            val text = f.readText()
            val saves = Regex("canvas\\.save\\(\\)")
                .findAll(text).count()
            val restores = Regex("canvas\\.restore\\(\\)")
                .findAll(text).count()
            assertEquals(
                "${f.name} save=$saves restore=$restores",
                saves, restores
            )
        }
    }

    @Test fun garbageJsonReturnsNullNotCrash() {
        assertTrue(DraftStore.fromJson("not json") == null)
        assertTrue(DraftStore.fromJson("") == null)
        assertTrue(DraftStore.fromJson("[]") == null)
        assertTrue(DraftStore.fromJson("{}") != null)
    }
}
