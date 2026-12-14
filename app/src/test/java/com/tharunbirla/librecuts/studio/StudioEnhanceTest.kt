package com.tharunbirla.librecuts.studio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * اختبارات 2.4: تحسين المقطع — خرائط قوة عند الحدود،
 * سلاسل فلاتر تثبيت/ضوضاء/حدة/إضاءة/صوت/تطبيع، مسودة
 * أقدم وتالفة، نطاق وقفل وتطبيق وإعادة تعيين، وراثة
 * تقسيم/تجميد، وأمر تصدير مجتمع.
 */
class StudioEnhanceTest {

    private fun clip(
        name: String = "a", durationMs: Long = 8000L,
        image: Boolean = false
    ) = VideoClip(
        uri = "file:///$name.mp4", name = name,
        sourceDurationMs = durationMs, isImage = image,
        hasAudio = !image, width = 640, height = 360, fps = 30f
    )

    private fun project(vararg clips: VideoClip): StudioProject {
        val p = StudioProject(clips = clips.toMutableList())
        p.normalize()
        return p
    }

    private fun full(): VideoClip {
        val c = clip()
        c.enhance = ClipEnhance(
            stabilize = 0.5f, denoise = 0.5f, sharpen = 0.5f,
            lightFix = 0.5f, audioDenoise = 0.5f,
            loudnessMode = "dynaudnorm", loudness = 0.5f
        )
        return c
    }

    @Test fun strengthMapsAtBounds() {
        assertEquals(5, EnhanceMath.smoothingFrames(0f))
        assertEquals(30, EnhanceMath.smoothingFrames(1f))
        assertEquals(30, EnhanceMath.smoothingFrames(9f))
        assertEquals(2, EnhanceMath.extraZoomPct(0f))
        assertEquals(10, EnhanceMath.extraZoomPct(1f))
        assertEquals(3, EnhanceMath.shakiness(0f))
        assertEquals(10, EnhanceMath.shakiness(1f))
        assertEquals(4, EnhanceMath.audioNr(0f))
        assertEquals(24, EnhanceMath.audioNr(1f))
        assertEquals(-23, EnhanceMath.loudnormTarget(0f))
        assertEquals(-14, EnhanceMath.loudnormTarget(1f))
        assertEquals(-23, EnhanceMath.loudnormTarget(-2f))
        // deshake: مضاعفات 16 فقط (FFmpeg 8 يرفض غيرها)
        assertEquals(16, EnhanceMath.deshakeRadius(0f))
        assertEquals(16, EnhanceMath.deshakeRadius(0.03f))
        assertEquals(32, EnhanceMath.deshakeRadius(0.25f))
        assertEquals(48, EnhanceMath.deshakeRadius(0.5f))
        assertEquals(64, EnhanceMath.deshakeRadius(1f))
        assertEquals(64, EnhanceMath.deshakeRadius(9f))
    }

    @Test fun emptyEnhanceNoFiltersAndLegacyChain() {
        val c = clip()
        assertEquals("", EnhanceMath.preFilters(c, "/tmp/t.trf"))
        assertEquals("", EnhanceMath.postFilters(c))
        assertEquals("", EnhanceMath.audioFilters(c))
        assertFalse(EnhanceMath.isActive(c))
        // سلسلة مقطع بلا تحسين حرفياً كما قبل 2.4
        val chain = ExportCommand.clipVideoChain(c, 640, 360)
        assertFalse(chain.contains("vidstab"))
        assertFalse(chain.contains("hqdn3d"))
        assertFalse(chain.contains("unsharp"))
        // قوة صفر صريحة = مطفأ لا فلتر ضعيف
        c.enhance = ClipEnhance(
            stabilize = 0f, denoise = 0f, sharpen = 0f,
            lightFix = 0f, audioDenoise = 0f
        )
        assertEquals("", EnhanceMath.preFilters(c, "/tmp/t.trf"))
        assertEquals("", EnhanceMath.postFilters(c))
        assertEquals("", EnhanceMath.audioFilters(c))
    }

    @Test fun stabilizeVidstabAndDeshakeFallback() {
        val c = full()
        val pre = EnhanceMath.preFilters(c, "/tmp/a b.trf")
        assertTrue(pre.contains("vidstabtransform=input='/tmp/a b.trf'"))
        assertTrue(pre.contains("smoothing=18"))
        assertTrue(pre.contains("optzoom=1:zoom=6"))
        // بلا ملف تحويلات: بديل deshake
        val fallback = EnhanceMath.preFilters(c, null)
        assertTrue(fallback.contains("deshake=rx=48:ry=48"))
        assertFalse(fallback.contains("vidstab"))
        // صورة/تجميد: لا تثبيت
        val img = clip(image = true)
        img.enhance = ClipEnhance(stabilize = 1f, denoise = 0.5f)
        assertFalse(
            EnhanceMath.preFilters(img, "/tmp/t.trf")
                .contains("vidstab")
        )
        assertFalse(EnhanceMath.needsStabilize(img))
    }

    @Test fun denoiseModesSharpenLight() {
        val c = full()
        val pre = EnhanceMath.preFilters(c, "/tmp/t.trf")
        assertTrue(pre.contains("hqdn3d=5.500:4.125:6.000:4.500"))
        assertTrue(pre.contains("histeq=strength=0.175"))
        // ترتيب: تثبيت ثم ضوضاء ثم إضاءة
        assertTrue(
            pre.indexOf("vidstab") < pre.indexOf("hqdn3d") &&
                pre.indexOf("hqdn3d") < pre.indexOf("histeq")
        )
        c.enhance!!.denoiseMode = "nlmeans"
        c.enhance!!.denoise = 1f
        assertTrue(
            EnhanceMath.preFilters(c, "/tmp/t.trf")
                .contains("nlmeans=s=6.000:p=5:r=9")
        )
        // حدة بعد الإطار: unsharp بقوة مخططة
        assertEquals(
            "unsharp=5:5:1.150:5:5:0", EnhanceMath.postFilters(c)
        )
        c.enhance!!.sharpen = 1f
        assertEquals(
            "unsharp=5:5:2.000:5:5:0", EnhanceMath.postFilters(c)
        )
    }

    @Test fun audioDenoiseAndLoudnessModes() {
        val c = full()
        assertEquals(
            "afftdn=nr=14:nf=-25,dynaudnorm=f=150:g=15:" +
                "p=0.840:m=7.500:s=5",
            EnhanceMath.audioFilters(c)
        )
        c.enhance!!.loudnessMode = "loudnorm"
        c.enhance!!.loudness = 1f
        assertEquals(
            "afftdn=nr=14:nf=-25,loudnorm=I=-14:TP=-1.5:" +
                "LRA=11,aresample=44100",
            EnhanceMath.audioFilters(c)
        )
        c.enhance!!.loudnessMode = "none"
        c.enhance!!.audioDenoise = 0f
        assertEquals("", EnhanceMath.audioFilters(c))
    }

    @Test fun detectArgsMatchClipTrim() {
        val c = full()
        c.trimStartMs = 2000L
        c.trimEndMs = 6000L
        val args = EnhanceMath.detectArgs(c, "in.mp4", "/tmp/t.trf")
        assertEquals("ffmpeg", args[0])
        val vf = args[args.indexOf("-vf") + 1]
        assertTrue(vf.contains("trim=start=2.0000:end=6.0000"))
        assertTrue(vf.contains("vidstabdetect=shakiness=7"))
        assertTrue(vf.contains("result='/tmp/t.trf'"))
        assertTrue(args.contains("-an"))
    }

    @Test fun normalizeOldAndCorruptDraft() {
        // مسودة أقدم: بلا enhance
        val old = project(clip())
        assertNull(old.clips[0].enhance)
        // مصنوعة: قيم خارج الحدود وأنماط مجهولة وNaN
        val c = clip()
        c.enhance = ClipEnhance(
            stabilize = 5f, denoise = Float.NaN,
            denoiseMode = "bogus", sharpen = -1f,
            lightFix = 2f, audioDenoise = 0.5f,
            loudnessMode = "bogus", loudness = 9f
        )
        project(c)
        val e = c.enhance!!
        assertEquals(1f, e.stabilize, 0.001f)
        assertEquals(0f, e.denoise, 0.001f)
        assertEquals("hqdn3d", e.denoiseMode)
        assertEquals(0f, e.sharpen, 0.001f)
        assertEquals(1f, e.lightFix, 0.001f)
        assertEquals("none", e.loudnessMode)
        assertEquals(1f, e.loudness, 0.001f)
        // فارغ كلياً يعود null، وقوة/نمط مضبوطان قبل
        // الاختيار يبقيان
        val empty = clip()
        empty.enhance = ClipEnhance()
        project(empty)
        assertNull(empty.enhance)
        val preset = clip()
        preset.enhance = ClipEnhance(denoiseMode = "nlmeans")
        project(preset)
        assertEquals("nlmeans", preset.enhance!!.denoiseMode)
    }

    @Test fun scopeLockApplyReset() {
        val a = full()
        val b = clip("b")
        val locked = clip("c").apply { locked = true }
        val p = project(a, b, locked)
        // نطاق الكل يتخطى المقفل
        EnhanceOps.targets(p, a, scopeAll = true)
            .forEach { it.sharpen = 0.9f }
        assertEquals(0.9f, b.enhance!!.sharpen, 0.001f)
        assertNull(locked.enhance)
        assertEquals(2, EnhanceOps.editableCount(p, a, true))
        // تطبيق على الكل: المتغيرة فقط والمقفل يُتخطى
        b.enhance = null
        assertEquals(1, EnhanceOps.applyToAll(p, a.id))
        assertEquals(a.enhance, b.enhance)
        assertEquals(0, EnhanceOps.applyToAll(p, a.id))
        assertNull(locked.enhance)
        // نسخ مستقلة
        b.enhance!!.sharpen = 0.1f
        assertEquals(0.9f, a.enhance!!.sharpen, 0.001f)
        // إعادة تعيين النطاق
        assertEquals(2, EnhanceOps.reset(p, a, scopeAll = true))
        assertNull(a.enhance)
        assertNull(b.enhance)
        assertEquals(0, EnhanceOps.reset(p, a, scopeAll = true))
    }

    @Test fun splitDuplicateFreezeInherit() {
        val a = full()
        val p = project(a)
        val right = ClipOps.splitClip(p, a.id, 4000L)!!
        assertEquals(0.5f, right.enhance!!.stabilize, 0.001f)
        right.enhance!!.stabilize = 0.1f
        assertEquals(0.5f, a.enhance!!.stabilize, 0.001f)
        // تجميد يرث صورة التحسين بلا تثبيت/صوت
        val p2 = project(full())
        val freeze = ClipOps.freezeAt(
            p2, p2.clips[0].id, 2000L, 2000L
        )!!
        assertEquals(0f, freeze.enhance!!.stabilize, 0.001f)
        assertEquals(0.5f, freeze.enhance!!.denoise, 0.001f)
        assertEquals(0f, freeze.enhance!!.audioDenoise, 0.001f)
        assertEquals("none", freeze.enhance!!.loudnessMode)
    }

    @Test fun previewClipCapsDuration() {
        val c = full()
        val prev = EnhanceMath.previewClip(c)
        assertTrue(prev.durationMs in 2900L..3100L)
        assertEquals(0.5f, prev.enhance!!.stabilize, 0.001f)
        assertNull(prev.transitionAfter)
        // الأصل لم يُمس
        assertEquals(8000L, c.durationMs)
        val img = clip(image = true, durationMs = 9000L)
        assertEquals(
            3000L, EnhanceMath.previewClip(img).durationMs
        )
    }

    @Test fun exportCommandCombined() {
        val a = full()
        a.volume = 1.5f
        val b = clip("b", 4000L)
        val p = project(a, b)
        val args = ExportCommand.build(
            p, listOf("a.mp4", "b.mp4"), emptyList(), "out.mp4",
            stabilizePaths = listOf("/tmp/t.trf", null)
        )
        val graph = args[args.indexOf("-filter_complex") + 1]
        assertTrue(graph.contains("vidstabtransform"))
        assertTrue(graph.contains("hqdn3d"))
        assertTrue(graph.contains("histeq"))
        assertTrue(graph.contains("unsharp"))
        assertTrue(graph.contains("afftdn=nr=14"))
        assertTrue(graph.contains("dynaudnorm"))
        // تحسين الصوت قبل مستوى المقطع
        assertTrue(
            graph.indexOf("afftdn") < graph.indexOf("volume=1.5000")
        )
        // بلا مسار تحويلات: deshake في السلسلة
        val fallback = ExportCommand.build(
            p, listOf("a.mp4", "b.mp4"), emptyList(), "out.mp4"
        )
        val fg = fallback[fallback.indexOf("-filter_complex") + 1]
        assertTrue(fg.contains("deshake"))
        assertFalse(fg.contains("vidstabtransform"))
    }
}
