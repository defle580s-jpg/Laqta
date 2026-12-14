package com.tharunbirla.librecuts.studio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/** اختبارات الفلاتر والألوان (1.7): صيغة، قوة، حدود، LUT، تصدير، مسودات. */
class StudioColorTest {

    private fun video(name: String = "مقطع", image: Boolean = false) = VideoClip(
        uri = "file:///$name.mp4", name = name,
        sourceDurationMs = 10000, isImage = image,
        hasAudio = !image, width = 640, height = 360, fps = 30f
    )

    private fun grade(preset: String, strength: Float = 1f) =
        ColorGrade(presetId = preset, presetStrength = strength)

    @Test fun identityLeavesPixelsUnchanged() {
        val eff = ColorMath.effective(null)
        assertTrue(eff.isIdentity)
        val out = ColorMath.apply(eff, 0.2f, 0.5f, 0.8f)
        assertEquals(0.2f, out[0], 0.0001f)
        assertEquals(0.5f, out[1], 0.0001f)
        assertEquals(0.8f, out[2], 0.0001f)
        assertTrue(ColorMath.isIdentity(ColorGrade()))
        assertTrue(ColorMath.isIdentity(grade("warm", 0f)))
        assertEquals("", ColorMath.ffmpegApproxChain(eff))
    }

    @Test fun presetStrengthScalesLinearly() {
        val half = ColorMath.effective(grade("warm", 0.5f))
        val full = ColorMath.effective(grade("warm", 1f))
        assertEquals(full.temperature / 2f, half.temperature, 0.0001f)
        assertEquals(full.saturation / 2f, half.saturation, 0.0001f)
        // تعديل فوق الفلتر يُجمع لا يستبدل
        val mixed = ColorMath.effective(
            grade("warm", 1f).apply { temperature = -0.55f }
        )
        assertEquals(0f, mixed.temperature, 0.01f)
    }

    @Test fun monoDesaturatesFully() {
        val eff = ColorMath.effective(grade("mono"))
        val out = ColorMath.apply(eff, 0.9f, 0.2f, 0.1f)
        assertEquals(out[0], out[1], 0.001f)
        assertEquals(out[1], out[2], 0.001f)
        // قوة جزئية: بين اللون والأبيض والأسود
        val half = ColorMath.apply(
            ColorMath.effective(grade("mono", 0.5f)), 0.9f, 0.2f, 0.1f
        )
        assertTrue(half[0] > half[1])
        assertTrue(half[0] - half[1] < 0.7f)
    }

    @Test fun warmAndCoolMoveChannelsOppositely() {
        val warm = ColorMath.apply(
            ColorMath.effective(grade("warm")), 0.5f, 0.5f, 0.5f
        )
        assertTrue(warm[0] > 0.5f)
        assertTrue(warm[2] < 0.5f)
        val cool = ColorMath.apply(
            ColorMath.effective(grade("cool")), 0.5f, 0.5f, 0.5f
        )
        assertTrue(cool[0] < 0.5f)
        assertTrue(cool[2] > 0.5f)
        // حرارة يدوية قصوى لا تخرج عن 0..1
        val extreme = ColorMath.apply(
            ColorMath.effective(ColorGrade(temperature = 1f, tint = 1f)),
            1f, 1f, 1f
        )
        extreme.forEach { assertTrue(it in 0f..1f) }
    }

    @Test fun contrastPivotAndFadeLift() {
        val eff = ColorMath.effective(ColorGrade(contrast = 1f))
        // المنتصف ثابت، الفاتح أفتح والداكن أدكن
        assertEquals(0.5f, ColorMath.apply(eff, 0.5f, 0.5f, 0.5f)[0], 0.001f)
        assertTrue(ColorMath.apply(eff, 0.8f, 0.8f, 0.8f)[0] > 0.8f)
        assertTrue(ColorMath.apply(eff, 0.2f, 0.2f, 0.2f)[0] < 0.2f)
        // بهتان كامل يرفع الأسود ويخفض الأبيض
        val faded = ColorMath.effective(ColorGrade(fade = 1f))
        assertEquals(0.18f, ColorMath.apply(faded, 0f, 0f, 0f)[0], 0.001f)
        assertEquals(0.73f, ColorMath.apply(faded, 1f, 1f, 1f)[0], 0.001f)
    }

    @Test fun shadowsAndHighlightsAreSelective() {
        val sh = ColorMath.effective(ColorGrade(shadows = 1f))
        val darkGain = ColorMath.apply(sh, 0.1f, 0.1f, 0.1f)[0] - 0.1f
        val brightGain = ColorMath.apply(sh, 0.9f, 0.9f, 0.9f)[0] - 0.9f
        assertTrue(darkGain > brightGain * 4f)
        val hi = ColorMath.effective(ColorGrade(highlights = -1f))
        val brightDrop = 0.9f - ColorMath.apply(hi, 0.9f, 0.9f, 0.9f)[0]
        val darkDrop = 0.1f - ColorMath.apply(hi, 0.1f, 0.1f, 0.1f)[0]
        assertTrue(brightDrop > darkDrop * 4f)
    }

    @Test fun extremeAdjustmentsStayInRange() {
        val eff = ColorMath.effective(
            ColorGrade(
                presetId = "cinematic", brightness = 1f, contrast = 1f,
                saturation = 1f, temperature = -1f, tint = 1f,
                shadows = 1f, highlights = 1f, fade = 1f,
                sharpness = 1f, blur = 1f
            )
        )
        for (r in listOf(0f, 0.37f, 1f)) for (g in listOf(0f, 0.62f, 1f)) {
            for (b in listOf(0f, 0.11f, 1f)) {
                ColorMath.apply(eff, r, g, b).forEach {
                    assertTrue(it.isFinite() && it in 0f..1f)
                }
            }
        }
        // حدود الفعّال مقصوصة مهما تجاوز الجمع
        assertTrue(eff.saturation <= 1.2f)
        assertTrue(eff.brightness <= 1f)
    }

    @Test fun cubeMatchesFormulaAtGridPoints() {
        val eff = ColorMath.effective(grade("cinematic", 0.7f))
        val cube = ColorMath.cubeText(eff, size = 5)
        val lines = cube.lines().filter {
            it.isNotEmpty() && it[0].isDigit()
        }
        assertEquals(125, lines.size)
        assertTrue(cube.contains("LUT_3D_SIZE 5"))
        // أول نقطة (0,0,0) وآخر نقطة (1,1,1) ووسط الشبكة
        fun parse(line: String) = line.split(" ").map { it.toFloat() }
        val first = parse(lines.first())
        val expectedFirst = ColorMath.apply(eff, 0f, 0f, 0f)
        for (i in 0..2) assertEquals(expectedFirst[i], first[i], 0.00001f)
        val last = parse(lines.last())
        val expectedLast = ColorMath.apply(eff, 1f, 1f, 1f)
        for (i in 0..2) assertEquals(expectedLast[i], last[i], 0.00001f)
        // ترتيب .cube: الأحمر أسرع — النقطة الثانية (0.25,0,0)
        val second = parse(lines[1])
        val expectedSecond = ColorMath.apply(eff, 0.25f, 0f, 0f)
        for (i in 0..2) assertEquals(expectedSecond[i], second[i], 0.00001f)
    }

    @Test fun approxAndSpatialChains() {
        val eff = ColorMath.effective(
            grade("sunset").apply { sharpness = 0.5f; blur = 0.5f }
        )
        val approx = ColorMath.ffmpegApproxChain(eff)
        assertTrue(approx.contains("eq=brightness="))
        assertTrue(approx.contains("colorbalance="))
        val spatial = ColorMath.spatialChain(eff, 640, 360)
        assertTrue(spatial.contains("boxblur=luma_radius=1"))
        assertTrue(spatial.contains("unsharp=lx=5:ly=5:la=1.100"))
        // نصف القطر يتناسب مع الارتفاع ولا يقل عن 1 ولا يتجاوز
        // نصف أصغر بعد (boxblur يرفض نصف قطر >= نصف البعد)
        val tiny = ColorMath.spatialChain(
            ColorMath.effective(ColorGrade(blur = 1f)), 16, 16
        )
        assertTrue(tiny.contains("luma_radius=1"))
        val huge = ColorMath.spatialChain(
            ColorMath.effective(ColorGrade(blur = 1f)), 3840, 2160
        )
        assertTrue(huge.contains("luma_radius=12"))
        // حدة وحدها بلا لون: ليست هوية لكن لونياً هوية
        val sharpOnly = ColorMath.effective(ColorGrade(sharpness = 1f))
        assertTrue(sharpOnly.isColorIdentity)
        assertFalse(sharpOnly.isIdentity)
    }

    @Test fun exportChainPlacesLutBeforePadAndSpatial() {
        val clip = video().apply {
            color = grade("warm", 0.6f).apply { sharpness = 0.4f }
        }
        val chain = ExportCommand.clipVideoChain(clip, 640, 360, "/tmp/lut.cube")
        assertTrue(chain.contains("lut3d=file='/tmp/lut.cube':interp=tetrahedral"))
        assertTrue(chain.indexOf("lut3d") < chain.indexOf("pad="))
        assertTrue(chain.indexOf("lut3d") < chain.indexOf("unsharp"))
        // بلا مسار LUT: تقريب eq لا انهيار
        val approx = ExportCommand.clipVideoChain(clip, 640, 360, null)
        assertTrue(approx.contains("eq="))
        assertFalse(approx.contains("lut3d"))
        // مقطع طبيعي: لا سلسلة لون إطلاقاً
        val plain = ExportCommand.clipVideoChain(video(), 640, 360, "/tmp/x.cube")
        assertFalse(plain.contains("lut3d"))
        assertFalse(plain.contains("eq="))
    }

    @Test fun exportImageAndVideoDifferentGrades() {
        val img = video("صورة", image = true).apply {
            sourceDurationMs = 3000
            color = grade("mono")
        }
        val vid = video("فيديو").apply { color = grade("sunset", 0.5f) }
        val p = StudioProject(clips = mutableListOf(img, vid))
        val args = ExportCommand.build(
            p, listOf("a.png", "b.mp4"), emptyList(), "out.mp4",
            colorLutPaths = listOf("/tmp/mono.cube", "/tmp/sunset.cube")
        )
        val joined = args.joinToString(" ")
        assertTrue(joined.contains("lut3d=file='/tmp/mono.cube'"))
        assertTrue(joined.contains("lut3d=file='/tmp/sunset.cube'"))
        assertTrue(joined.contains("concat=n=2"))
    }

    @Test fun applyCopyPasteRespectLock() {
        val a = video("أ").apply { color = grade("vivid", 0.8f) }
        val b = video("ب")
        val locked = video("ج").apply { this.locked = true }
        val p = StudioProject(clips = mutableListOf(a, b, locked))
        val changed = ColorOps.applyToAll(p, a.id)
        // 4.2: أ عليه الإعدادات أصلاً فلا يُعدّ متغيراً؛ ب وحده
        // تغيّر والمقفل تُخطي
        assertEquals(1, changed)
        assertEquals("vivid", b.color?.presetId)
        assertEquals(0.8f, b.color!!.presetStrength, 0.001f)
        assertTrue(locked.color == null)
        // نسخة مستقلة: تعديل ب لا يمس أ
        b.color!!.presetStrength = 0.1f
        assertEquals(0.8f, a.color!!.presetStrength, 0.001f)
        // إعادة تعيين النطاق المحدد فقط
        ColorOps.reset(p, listOf(b.id))
        assertTrue(ColorMath.isIdentity(b.color))
        assertFalse(ColorMath.isIdentity(a.color))
    }

    @Test fun splitAndDuplicateKeepIndependentGrades() {
        val clip = video().apply { color = grade("night") }
        val p = StudioProject(clips = mutableListOf(clip))
        val right = ClipOps.splitClip(p, clip.id, 5000)
        assertNotNull(right)
        assertEquals("night", right!!.color?.presetId)
        right.color!!.presetId = "warm"
        assertEquals("night", clip.color?.presetId)
        val copy = ClipOps.duplicateClip(p, clip.id)
        assertNotNull(copy)
        copy!!.color!!.brightness = 0.5f
        assertEquals(0f, clip.color!!.brightness, 0.001f)
        // التجميد يرث فلتر مصدره
        val freeze = ClipOps.freezeAt(p, clip.id, 1000)
        assertNotNull(freeze)
        assertEquals("night", freeze!!.color?.presetId)
    }

    @Test fun oldDraftWithoutColorOpensAndRoundTrips() {
        // مسودة 1.6: لا حقل color في المقطع
        val json16 = """
            {"id":"p1","name":"قديم","clips":[
              {"id":"c1","uri":"file:///a.mp4","name":"مقطع",
               "sourceDurationMs":10000,"trimStartMs":0,"trimEndMs":0,
               "isImage":false,"hasAudio":true,"width":640,"height":360,
               "speed":1.0,"speedPoints":[],"reversed":false,
               "freezeDurationMs":0,"volume":1.0,"muted":false,
               "locked":false,"fps":30.0}],
             "audioClips":[],"textItems":[],"overlayItems":[],
             "originalVolume":1.0,"originalMuted":false,"duckAmount":0.6,
             "denoiseOriginal":false,"denoiseOriginalStrength":12,"coverMs":0}
        """.trimIndent()
        val opened = DraftStore.fromJson(json16)
        assertNotNull(opened)
        assertTrue(ColorMath.isIdentity(opened!!.clips[0].color))
        // ذهاب وإياب 1.7 بإعدادات كاملة
        opened.clips[0].color = grade("cinematic", 0.65f).apply {
            brightness = 0.2f; blur = 0.3f; fade = 0.1f
        }
        val restored = DraftStore.fromJson(DraftStore.toJson(opened))
        val g = restored!!.clips[0].color!!
        assertEquals("cinematic", g.presetId)
        assertEquals(0.65f, g.presetStrength, 0.001f)
        assertEquals(0.2f, g.brightness, 0.001f)
        assertEquals(0.3f, g.blur, 0.001f)
    }

    @Test fun corruptGradeIsNormalized() {
        val clip = video().apply {
            color = ColorGrade(
                presetId = "غير-موجود", presetStrength = 5f,
                brightness = Float.NaN, contrast = -9f,
                saturation = Float.POSITIVE_INFINITY, blur = 3f, fade = -1f
            )
        }
        val p = StudioProject(clips = mutableListOf(clip))
        p.normalize()
        val g = clip.color!!
        assertEquals("none", g.presetId)
        assertEquals(1f, g.presetStrength, 0.001f)
        assertEquals(0f, g.brightness, 0.001f)
        assertEquals(-1f, g.contrast, 0.001f)
        assertEquals(0f, g.saturation, 0.001f)
        assertEquals(1f, g.blur, 0.001f)
        assertEquals(0f, g.fade, 0.001f)
        val eff = ColorMath.effective(g)
        ColorMath.apply(eff, 0.5f, 0.4f, 0.3f).forEach {
            assertTrue(it.isFinite() && it in 0f..1f)
        }
    }

    @Test fun pixelsApplyGradeAndSpatial() {
        // صورة 3x3 حمراء الوسط
        val pixels = IntArray(9) { 0xFF808080.toInt() }
        pixels[4] = 0xFFFF0000.toInt()
        val mono = ColorMath.applyToPixels(
            pixels, 3, 3, ColorMath.effective(grade("mono"))
        )
        val center = mono[4]
        val r = (center shr 16) and 0xFF
        val g = (center shr 8) and 0xFF
        val b = center and 0xFF
        assertTrue(abs(r - g) <= 1 && abs(g - b) <= 1)
        // الأصل لم يُمس
        assertEquals(0xFFFF0000.toInt(), pixels[4])
        // تمويه يقرّب الوسط من جيرانه
        val blurred = ColorMath.applyToPixels(
            pixels, 3, 3, ColorMath.effective(ColorGrade(blur = 1f))
        )
        assertTrue(((blurred[4] shr 16) and 0xFF) < 255)
        // هوية تعيد نسخة مساوية
        val same = ColorMath.applyToPixels(
            pixels, 3, 3, ColorMath.effective(null)
        )
        assertTrue(pixels.contentEquals(same))
    }

    @Test fun allPresetsAreDistinctAndNamed() {
        val ids = ColorMath.PRESETS.map { it.id }
        assertEquals(ids.size, ids.distinct().size)
        assertTrue(ColorMath.PRESETS.size >= 12)
        ColorMath.PRESETS.forEach { preset ->
            assertTrue(preset.name.isNotBlank())
            assertFalse(preset.name.contains("AI"))
            if (preset.id != "none") {
                assertFalse(
                    ColorMath.effective(grade(preset.id)).isColorIdentity
                )
            }
        }
    }
}
