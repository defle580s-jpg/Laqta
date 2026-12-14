package com.tharunbirla.librecuts.studio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * اختبارات إطار 2.1: نسبة مشروع وأبعاد إخراج، ملاءمة وخلفية،
 * قصّ وتدوير وقلب وتقويم، تحويلها لأوامر FFmpeg، مسودات
 * أقدم، قفل وتطبيق على الكل وإعادة تعيين، وتكامل مع فلاتر
 * وانتقالات وتصدير 2.0.
 */
class StudioFrameTest {

    private fun clip(
        w: Int = 1920, h: Int = 1080, image: Boolean = false
    ) = VideoClip(
        uri = "file:///a.mp4", name = "a",
        sourceDurationMs = 10000L, isImage = image,
        hasAudio = !image, width = w, height = h, fps = 30f
    )

    private fun project(
        aspect: String = "original", vararg clips: VideoClip
    ): StudioProject {
        val p = StudioProject(
            clips = clips.toMutableList(), aspect = aspect
        )
        p.normalize()
        return p
    }

    @Test fun aspectOutputSizesFollowRatioAndShortSide() {
        val land = clip(1920, 1080)
        assertEquals(1920 to 1080, FrameMath.outputSize(project("original", land)))
        assertEquals(1080 to 1920, FrameMath.outputSize(project("9:16", land)))
        assertEquals(1920 to 1080, FrameMath.outputSize(project("16:9", land)))
        assertEquals(1080 to 1080, FrameMath.outputSize(project("1:1", land)))
        assertEquals(1080 to 1350, FrameMath.outputSize(project("4:5", land)))
        assertEquals(1080 to 1440, FrameMath.outputSize(project("3:4", land)))
        assertEquals(2520 to 1080, FrameMath.outputSize(project("21:9", land)))
        // مصدر عمودي: الضلع القصير نفسه أساس النسبة
        val port = clip(720, 1280)
        assertEquals(720 to 1280, FrameMath.outputSize(project("original", port)))
        assertEquals(1280 to 720, FrameMath.outputSize(project("16:9", port)))
        assertEquals(720 to 1280, FrameMath.outputSize(project("9:16", port)))
        // بلا أبعاد معروفة: افتراض 1280x720 ثم النسبة
        val unknown = clip(0, 0)
        assertEquals(720 to 1280, FrameMath.outputSize(project("9:16", unknown)))
        // نسبة مجهولة/مصنوعة تعود للأصلية في normalize
        val crafted = project("7:3", clip())
        assertEquals("original", crafted.aspect)
        assertEquals(1920 to 1080, FrameMath.outputSize(crafted))
    }

    @Test fun exportResolutionFollowsAspectWithSourceCap() {
        val p = project("9:16", clip(1920, 1080))
        val orig = ExportMath.resolve(p, ExportSettings())
        assertEquals(1080, orig.width)
        assertEquals(1920, orig.height)
        val r720 = ExportMath.resolve(p, ExportSettings(resolution = "720"))
        assertEquals(720, r720.width)
        assertEquals(1280, r720.height)
        // طلب 2160 فوق ضلع المصدر القصير يُقصّ بلا تكبير وهمي
        val capped = ExportMath.resolve(p, ExportSettings(resolution = "2160"))
        assertEquals(1080, capped.width)
        assertEquals(1920, capped.height)
        assertTrue(capped.resolutionCapped)
        val square = ExportMath.resolve(
            project("1:1", clip()), ExportSettings(resolution = "480")
        )
        assertEquals(480, square.width)
        assertEquals(480, square.height)
    }

    @Test fun containFillStretchContentRects() {
        val land = clip(1920, 1080)
        // احتواء أفقي داخل عمودي: هوامش فوق وتحت
        val contain = FrameMath.effective(land, 1080, 1920)
        assertEquals(1080, contain.contentW)
        assertEquals(608, contain.contentH)
        assertEquals(0, contain.contentX)
        assertEquals(656, contain.contentY)
        assertTrue(contain.bgVisible)
        assertTrue(contain.isDefault)
        assertFalse(contain.isIdentity)
        // تعبئة: يتجاوز العرض ويُقصّ من المنتصف
        land.frame = ClipFrame(fit = "fill")
        val fill = FrameMath.effective(land, 1080, 1920)
        assertEquals(3414, fill.contentW)
        assertEquals(1920, fill.contentH)
        assertEquals(-1167, fill.contentX)
        assertFalse(fill.bgVisible)
        // تمدد: الإخراج نفسه مهما كانت النسبة
        land.frame = ClipFrame(fit = "stretch")
        val stretch = FrameMath.effective(land, 1080, 1920)
        assertEquals(1080, stretch.contentW)
        assertEquals(1920, stretch.contentH)
        // هوية: نفس النسبة بلا تحويل
        land.frame = null
        assertTrue(FrameMath.effective(land, 1920, 1080).isIdentity)
    }

    @Test fun cropRotationFlipStraightenMath() {
        val c = clip(1920, 1080)
        c.frame = ClipFrame(cropLeft = 0.25f, cropRight = 0.25f)
        var eff = FrameMath.effective(c, 1080, 1920)
        // عرض مقصوص 960 من 1080: نسبة 0.889
        assertEquals(0.889, eff.srcAspect, 0.001)
        assertTrue(eff.hasCrop)
        // تدوير ربعي يبدّل النسبة
        c.frame = ClipFrame(rotation90 = 1)
        eff = FrameMath.effective(c, 1080, 1920)
        assertEquals(0.5625, eff.srcAspect, 0.001)
        assertEquals(1080, eff.contentW)
        assertEquals(1920, eff.contentH)
        // تدوير 180 لا يبدّل
        c.frame = ClipFrame(rotation90 = 2, flipH = true)
        eff = FrameMath.effective(c, 1920, 1080)
        assertEquals(16.0 / 9.0, eff.srcAspect, 0.001)
        // تقويم: تكبير تعويضي يكبر مع الزاوية ونسبة المحتوى
        c.frame = ClipFrame(straightenDeg = 5f)
        val small = FrameMath.effective(c, 1920, 1080)
        assertTrue(small.straightenScale > 1.1)
        assertTrue(small.straightenScale < 1.25)
        c.frame = ClipFrame(straightenDeg = 15f)
        val large = FrameMath.effective(c, 1920, 1080)
        assertTrue(large.straightenScale > small.straightenScale)
        // حدود آمنة بلا normalize: قصّ يلتهم وتقويم عبثي
        c.frame = ClipFrame(
            cropLeft = 0.85f, cropRight = 0.85f, straightenDeg = 90f,
            rotation90 = 7
        )
        eff = FrameMath.effective(c, 1920, 1080)
        assertTrue(eff.cropLeft + eff.cropRight <= 0.901f)
        assertEquals(15f, eff.straightenDeg)
        assertEquals(3, eff.rotation90)
    }

    @Test fun normalizeOldDraftAndCraftedFrame() {
        // مسودة أقدم: لا aspect ولا frame
        val old = StudioProject(clips = mutableListOf(clip()))
        old.aspect = null
        old.normalize()
        assertEquals("original", old.aspect)
        assertNull(old.clips[0].frame)
        assertTrue(
            FrameMath.effective(old.clips[0], 1920, 1080).isIdentity
        )
        // قيم مصنوعة تُقصّ بأمان
        val crafted = clip()
        crafted.frame = ClipFrame(
            fit = "zoom", bg = "rainbow", bgColor = 0,
            cropLeft = Float.NaN, cropRight = 2f,
            cropTop = 0.8f, cropBottom = 0.8f,
            rotation90 = -1, straightenDeg = Float.POSITIVE_INFINITY
        )
        val p = project("9:16", crafted)
        val fr = p.clips[0].frame!!
        assertEquals("contain", fr.fit)
        assertEquals("black", fr.bg)
        assertEquals(0xFF23232D.toInt(), fr.bgColor)
        assertEquals(0f, fr.cropLeft)
        assertTrue(fr.cropTop + fr.cropBottom <= 0.901f)
        assertEquals(3, fr.rotation90)
        assertEquals(0f, fr.straightenDeg)
    }

    @Test fun defaultChainUnchangedFromBefore21() {
        val chain = ExportCommand.clipVideoChain(clip(), 1080, 1920)
        assertTrue(chain.contains(
            "scale=1080:1920:force_original_aspect_ratio=decrease"
        ))
        assertTrue(chain.contains("pad=1080:1920:(ow-iw)/2:(oh-ih)/2"))
        assertFalse(chain.contains("split="))
        assertFalse(chain.contains("transpose"))
    }

    @Test fun fillAndStretchChains() {
        val c = clip()
        c.frame = ClipFrame(fit = "fill")
        var chain = ExportCommand.clipVideoChain(c, 1080, 1920)
        assertTrue(chain.contains("scale=3414:1920"))
        assertTrue(chain.contains("crop=w='min(iw,1080)':h='min(ih,1920)'"))
        assertFalse(chain.contains("pad="))
        c.frame = ClipFrame(fit = "stretch")
        chain = ExportCommand.clipVideoChain(c, 1080, 1920)
        assertTrue(chain.contains("scale=1080:1920:flags=bicubic,setsar=1"))
        assertFalse(chain.contains("crop="))
        assertFalse(chain.contains("pad="))
    }

    @Test fun backgroundChains() {
        val c = clip()
        c.frame = ClipFrame(bg = "white")
        var chain = ExportCommand.clipVideoChain(c, 1080, 1920)
        assertTrue(chain.contains("pad=1080:1920:0:656:color=0xFFFFFF"))
        c.frame = ClipFrame(bg = "color", bgColor = 0xFFFF7A1A.toInt())
        chain = ExportCommand.clipVideoChain(c, 1080, 1920)
        assertTrue(chain.contains("color=0xFF7A1A"))
        // تمويه من المقطع: فرعان وتركيب
        c.frame = ClipFrame(bg = "blur")
        chain = ExportCommand.clipVideoChain(c, 1080, 1920, null, 30, "0")
        assertTrue(chain.contains("split=2[frC0][frB0]"))
        assertTrue(chain.contains("boxblur="))
        assertTrue(chain.contains("colorchannelmixer=rr=0.85"))
        assertTrue(chain.contains("[frBg0][frContent0]overlay=0:656"))
        // تدرج: geq على شريط صغير بألوان الطرفين
        c.frame = ClipFrame(bg = "gradient", bgColor = 0xFF3B5BDB.toInt())
        chain = ExportCommand.clipVideoChain(c, 1080, 1920, null, 30, "1")
        assertTrue(chain.contains("scale=16:64,format=rgb24,geq="))
        assertTrue(chain.contains("overlay=0:656"))
        val (top, bottom) = FrameMath.gradientColors(0xFF3B5BDB.toInt())
        assertTrue(top != bottom)
        // خلفية مع تعبئة غير مرئية: لا فرع ولا كلفة
        c.frame = ClipFrame(fit = "fill", bg = "blur")
        chain = ExportCommand.clipVideoChain(c, 1080, 1920)
        assertFalse(chain.contains("split="))
    }

    @Test fun cropRotateFlipStraightenChains() {
        val c = clip()
        c.frame = ClipFrame(
            cropLeft = 0.1f, cropTop = 0.2f,
            cropRight = 0.3f, cropBottom = 0.05f
        )
        var chain = ExportCommand.clipVideoChain(c, 1920, 1080)
        assertTrue(chain.contains("crop=w='min(iw,max(2,iw*0.6000))'"))
        assertTrue(chain.contains("x='min(iw*0.1000,iw-out_w)'"))
        c.frame = ClipFrame(rotation90 = 1)
        chain = ExportCommand.clipVideoChain(c, 1080, 1920)
        assertTrue(chain.contains("transpose=1"))
        c.frame = ClipFrame(rotation90 = 3, flipH = true, flipV = true)
        chain = ExportCommand.clipVideoChain(c, 1080, 1920)
        assertTrue(chain.contains("transpose=2,hflip,vflip"))
        c.frame = ClipFrame(rotation90 = 2)
        chain = ExportCommand.clipVideoChain(c, 1920, 1080)
        assertTrue(chain.contains("hflip,vflip"))
        // تقويم: تكبير تعويضي ثم rotate بأبعاد العمل
        c.frame = ClipFrame(straightenDeg = 10f)
        chain = ExportCommand.clipVideoChain(c, 1920, 1080)
        assertTrue(chain.contains("rotate=0.1745:ow=1920:oh=1080:c=0x000000"))
    }

    @Test fun frameWithColorFilterOrder() {
        val c = clip()
        c.color = ColorGrade(presetId = "warm", presetStrength = 0.6f)
        c.frame = ClipFrame(bg = "blur")
        val chain = ExportCommand.clipVideoChain(
            c, 1080, 1920, "/tmp/lut.cube", 30, "0"
        )
        // اللون على المحتوى وعلى فرع الخلفية قبل التمويه
        assertEquals(2, chain.split("lut3d").size - 1)
        assertTrue(chain.indexOf("lut3d") < chain.indexOf("overlay="))
        // لون قبل وضع المحتوى في الإطار فلا تتلون هوامش صلبة
        c.frame = ClipFrame(bg = "white")
        val solid = ExportCommand.clipVideoChain(c, 1080, 1920, "/tmp/lut.cube")
        assertTrue(solid.indexOf("lut3d") < solid.indexOf("pad="))
    }

    @Test fun mixedAspectsTransitionsAndExportBuild() {
        val a = clip(1920, 1080).apply {
            frame = ClipFrame(bg = "blur")
            transitionAfter = ClipTransition(type = "fade", durationMs = 500)
        }
        val b = clip(720, 1280).apply {
            frame = ClipFrame(fit = "fill", rotation90 = 1)
        }
        val p = project("1:1", a, b)
        p.textItems.add(TextItem(text = "نص", startMs = 0, durationMs = 3000))
        p.audioClips.add(
            AudioClip(uri = "file:///m.mp3", sourceDurationMs = 20000)
        )
        val args = ExportCommand.build(
            p, listOf("a.mp4", "b.mp4"), listOf("m.mp3"), "out.mp4",
            textRenders = listOf(
                ExportCommand.RenderedText(
                    p.textItems[0], "t.png", 500, 100, 2f,
                    bakedRotation = false, bakedOpacity = false
                )
            )
        )
        val joined = args.joinToString(" ")
        // إخراج مربع 1080 من ضلع المصدر القصير
        assertTrue(joined.contains("overlay=0:236"))
        assertTrue(joined.contains("transpose=1"))
        assertTrue(joined.contains("split=2[frC0][frB0]"))
        // وسوم فروع مميزة لكل مقطع
        assertFalse(joined.contains("frC1"))
    }

    @Test fun applyAllResetAndLock() {
        val a = clip()
        val b = clip().apply { locked = true }
        val c = clip()
        val p = project("original", a, b, c)
        a.frame = ClipFrame(fit = "fill", bg = "blur", cropLeft = 0.1f)
        val changed = FrameOps.applyToAll(p, a.id)
        assertEquals(2, changed)
        assertEquals("fill", c.frame!!.fit)
        assertNull(b.frame) // مقفل لم يُمس
        // نسخ مستقلة: تعديل واحد لا يغيّر الآخر
        c.frame!!.cropLeft = 0.5f
        assertEquals(0.1f, a.frame!!.cropLeft)
        val reset = FrameOps.reset(p, p.clips.map { it.id })
        assertEquals(2, reset)
        assertNull(a.frame)
        assertNull(c.frame)
    }

    @Test fun splitAndFreezeInheritFrameIndependently() {
        val a = clip()
        a.frame = ClipFrame(fit = "fill", rotation90 = 1)
        val p = project("9:16", a)
        val right = ClipOps.splitClip(p, a.id, 5000)
        assertTrue(right != null)
        assertEquals("fill", right!!.frame!!.fit)
        right.frame!!.fit = "contain"
        assertEquals("fill", a.frame!!.fit)
        val freeze = ClipOps.freezeAt(p, a.id, 2000, 1000)
        assertTrue(freeze != null)
        assertEquals(1, freeze!!.frame!!.rotation90)
    }

    @Test fun previewParamsMatchEffective() {
        val c = clip(1920, 1080)
        c.frame = ClipFrame(
            bg = "blur", cropLeft = 0.1f, rotation90 = 1,
            flipH = true, straightenDeg = 5f
        )
        val p = project("9:16", c)
        val params = FrameMath.previewParams(p, c)
        assertTrue(params.active)
        assertEquals(1080, params.outW)
        assertEquals(1920, params.outH)
        assertEquals(1, params.bgMode)
        assertEquals(1, params.rotation90)
        assertTrue(params.flipH)
        assertTrue(params.rectW > 0f && params.rectH > 0f)
        // هوية: غير نشط فيبقى مسار العرض المباشر
        val plain = project("original", clip())
        assertFalse(
            FrameMath.previewParams(plain, plain.clips[0]).active
        )
        // احتواء افتراضي بنسبة مختلفة: نشط (هوامش سوداء بالإطار)
        val mixed = project("9:16", clip())
        val mp = FrameMath.previewParams(mixed, mixed.clips[0])
        assertTrue(mp.active)
        assertEquals(0, mp.bgMode)
        assertEquals(0xFF000000.toInt(), mp.solidColor)
    }

    @Test fun extremeCropFillWorkSizeCapped() {
        val c = clip(3840, 2160)
        c.frame = ClipFrame(
            fit = "fill", cropTop = 0.45f, cropBottom = 0.45f
        )
        val eff = FrameMath.effective(c, 1080, 1920)
        assertTrue(eff.contentW > 10000)
        assertTrue(eff.workW <= 4096)
        assertTrue(eff.workScale < 1.0)
        val chain = ExportCommand.clipVideoChain(c, 1080, 1920)
        assertTrue(chain.contains("scale=${eff.workW}:${eff.workH}"))
        assertTrue(chain.contains("scale=1080:1920:flags=bicubic"))
    }

    @Test fun imageAndFreezeChainsFramed() {
        val img = clip(1200, 900, image = true).apply {
            sourceDurationMs = 3000
            frame = ClipFrame(fit = "fill", rotation90 = 1)
        }
        val imgChain = ExportCommand.clipVideoChain(img, 1080, 1920)
        assertTrue(imgChain.startsWith("trim=duration="))
        assertTrue(imgChain.contains("transpose=1"))
        val freeze = clip().apply {
            freezeDurationMs = 2000
            trimStartMs = 1000
            frame = ClipFrame(bg = "gradient")
        }
        val freezeChain = ExportCommand.clipVideoChain(
            freeze, 1080, 1920, null, 30, "0"
        )
        assertTrue(freezeChain.contains("geq="))
        assertTrue(freezeChain.contains("tpad=stop_mode=clone"))
    }
}
