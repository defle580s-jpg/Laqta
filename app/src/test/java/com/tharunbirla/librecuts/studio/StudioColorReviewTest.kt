package com.tharunbirla.librecuts.studio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import kotlin.math.abs

/**
 * اختبارات مراجعة مستقلة قاسية لـ1.7: قيم حدية، أبعاد ضيقة/صغيرة
 * تنهار فيها boxblur، ترتيب لون/مكاني، فشل كتابة LUT معزول،
 * قفل مع تطبيق الكل، ومسودة لون جزئية.
 */
class StudioColorReviewTest {

    private fun video(name: String = "مقطع") = VideoClip(
        uri = "file:///$name.mp4", name = name,
        sourceDurationMs = 10000, width = 640, height = 360, fps = 30f
    )

    @Test fun nanGradeNeverReachesFormulaOrCube() {
        // بلا normalize: coerceIn وحده يمرّر NaN كما هو
        val eff = ColorMath.effective(
            ColorGrade(
                presetId = "warm", presetStrength = Float.NaN,
                brightness = Float.NaN, contrast = Float.POSITIVE_INFINITY,
                saturation = Float.NEGATIVE_INFINITY, temperature = Float.NaN,
                sharpness = Float.NaN, blur = Float.POSITIVE_INFINITY,
                fade = Float.NaN
            )
        )
        listOf(
            eff.brightness, eff.contrast, eff.saturation, eff.temperature,
            eff.sharpness, eff.blur, eff.fade
        ).forEach { assertTrue(it.isFinite()) }
        val cube = ColorMath.cubeText(eff, size = 3)
        assertFalse(cube.contains("NaN"))
        assertFalse(cube.contains("Infinity"))
        ColorMath.apply(eff, Float.NaN, 0.5f, 1f).forEach {
            assertTrue(it.isFinite() && it in 0f..1f)
        }
        // حجم جدول 1 كان قسمة على صفر
        val tiny = ColorMath.cubeText(eff, size = 1)
        assertTrue(tiny.contains("LUT_3D_SIZE 2"))
        assertEquals(
            8, tiny.lines().count { it.isNotEmpty() && it[0].isDigit() }
        )
    }

    @Test fun spatialChainSurvivesNarrowAndTinyFrames() {
        val blur = ColorMath.effective(ColorGrade(blur = 1f))
        // مقطع ضيق طويل: نصف قطر الكروما بنفس قيمة اللمعان كان
        // يرفضه boxblur (مستوى الكروما نصف الأبعاد) فيفشل التصدير
        val narrow = ColorMath.spatialChain(blur, 16, 1080)
        assertTrue(narrow.contains("boxblur=luma_radius=6"))
        assertTrue(narrow.contains("chroma_radius=3"))
        // إطار 4x4: كروما بلا نصف قطر بدل الانهيار
        val tiny = ColorMath.spatialChain(blur, 4, 4)
        assertTrue(tiny.contains("luma_radius=1"))
        assertTrue(tiny.contains("chroma_radius=0"))
        // 2x2 وأبعاد صفرية: لا boxblur إطلاقاً
        assertFalse(ColorMath.spatialChain(blur, 2, 2).contains("boxblur"))
        assertFalse(ColorMath.spatialChain(blur, 0, 0).contains("boxblur"))
        // حدة+تمويه معاً على إطار صغير: سلسلة صالحة الشكل
        val both = ColorMath.spatialChain(
            ColorMath.effective(ColorGrade(blur = 1f, sharpness = 1f)),
            16, 16
        )
        assertTrue(both.contains("boxblur="))
        assertTrue(both.contains("unsharp="))
        assertTrue(both.indexOf("boxblur") < both.indexOf("unsharp"))
    }

    @Test fun exportFitsBeforeColorAndPadsAfter() {
        // مصدر ضخم: اللون بعد التصغير للملاءمة لا على 8K كاملة،
        // ونصف قطر التمويه من الارتفاع المُصغّر لا من المصدر
        val clip = video().apply {
            width = 7680; height = 4320
            color = ColorGrade(presetId = "warm", blur = 1f)
        }
        val chain = ExportCommand.clipVideoChain(clip, 640, 360, "/tmp/l.cube")
        assertTrue(chain.indexOf("scale=640:360") < chain.indexOf("lut3d"))
        assertTrue(chain.indexOf("lut3d") < chain.indexOf("pad="))
        assertTrue(chain.contains("boxblur=luma_radius=2"))
        // صورة ضخمة بنفس الترتيب
        val img = video("صورة").apply {
            isImage = true; hasAudio = false
            width = 12000; height = 9000; sourceDurationMs = 3000
            color = ColorGrade(presetId = "mono")
        }
        val imgChain = ExportCommand.clipVideoChain(img, 640, 360, "/tmp/m.cube")
        assertTrue(imgChain.indexOf("scale=") < imgChain.indexOf("lut3d"))
        assertTrue(imgChain.indexOf("lut3d") < imgChain.indexOf("pad="))
    }

    @Test fun lutWritingIsolatesFailuresAndDedupes() {
        val dir = Files.createTempDirectory("laqta-luts").toFile()
        try {
            val warm = ColorMath.effective(ColorGrade(presetId = "warm"))
            val mono = ColorMath.effective(ColorGrade(presetId = "mono"))
            // عائق باسم أول جدول: مجلد مكان الملف فيفشل كتابته وحده
            File(dir, "lut_0.cube").mkdirs()
            val paths = ColorMath.writeLuts(
                listOf(warm, mono, warm, ColorMath.Effective()), dir
            )
            assertNull(paths[0])
            assertNotNull(paths[1])
            assertTrue(File(paths[1]!!).length() > 0L)
            assertNull(paths[2]) // نفس إعدادات الفاشل: نفس النتيجة
            assertNull(paths[3]) // هوية: لا جدول
            // مجلد وجهة هو ملف: كلها null بلا استثناء
            val fileAsDir = File(dir, "not-a-dir").apply { writeText("x") }
            val failed = ColorMath.writeLuts(listOf(mono), fileAsDir)
            assertNull(failed[0])
            // إلغاء التصدير يوقف الكتابة
            val cancelled = ColorMath.writeLuts(
                listOf(mono), File(dir, "sub")
            ) { false }
            assertNull(cancelled[0])
            // مكررات ناجحة تتشارك ملفاً واحداً
            val shared = ColorMath.writeLuts(listOf(mono, mono), File(dir, "ok"))
            assertEquals(shared[0], shared[1])
            // نفس الدرجة اللونية بحدة/تمويه مختلفين: جدول واحد
            // (cubeText لا يستعملهما) رغم اختلاف البصمة الكاملة
            val sharp = mono.copy(sharpness = 0.9f, blur = 0.5f)
            assertTrue(mono.signature() != sharp.signature())
            val colorShared = ColorMath.writeLuts(
                listOf(mono, sharp), File(dir, "color")
            )
            assertNotNull(colorShared[0])
            assertEquals(colorShared[0], colorShared[1])
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun pixelsGradeThenSpatialAndBadDimensions() {
        // أبعاد لا تطابق المصفوفة: نسخة بلا انهيار
        val bad = ColorMath.applyToPixels(
            IntArray(4), 100, 100,
            ColorMath.effective(ColorGrade(brightness = 1f))
        )
        assertEquals(4, bad.size)
        // ترتيب التصدير: لون المركز والجيران أولاً ثم حدة على الناتج
        val pixels = IntArray(9) { 0xFF808080.toInt() }
        pixels[4] = 0xFFFF0000.toInt()
        val eff = ColorMath.effective(
            ColorGrade(presetId = "mono", sharpness = 1f)
        )
        val out = ColorMath.applyToPixels(pixels, 3, 3, eff)
        val centerGraded = ColorMath.apply(eff, 1f, 0f, 0f)[0]
        val neighborGraded = ColorMath.apply(eff, 0.5f, 0.5f, 0.5f)[0]
        val expected = (centerGraded +
            (centerGraded - neighborGraded) * 1.6f).coerceIn(0f, 1f)
        val actual = ((out[4] shr 16) and 0xFF) / 255f
        assertEquals(expected, actual, 0.01f)
        // حدة+تمويه+تطرف مجتمعة: ضمن الحدود والألفا محفوظة
        val extreme = ColorMath.applyToPixels(
            pixels, 3, 3,
            ColorMath.effective(
                ColorGrade(
                    brightness = 1f, contrast = 1f, saturation = 1f,
                    temperature = 1f, blur = 1f, sharpness = 1f, fade = 1f
                )
            )
        )
        extreme.forEach { assertEquals(0xFF, (it ushr 24) and 0xFF) }
    }

    @Test fun approxFallbackCoversHighlightsAndGreenTint() {
        val hi = ColorMath.ffmpegApproxChain(
            ColorMath.effective(ColorGrade(highlights = 1f))
        )
        assertTrue(hi.contains("eq=brightness=0.0800"))
        val cinematic = ColorMath.ffmpegApproxChain(
            ColorMath.effective(ColorGrade(presetId = "cinematic"))
        )
        // تلوين أخضر منفصل للظلال/الإضاءات لا يُهمل في التقريب
        assertFalse(cinematic.contains("gs=0.0000"))
        assertFalse(cinematic.contains("gh=0.0000"))
    }

    @Test fun applyToAllFromLockedSourceAndAllLocked() {
        val source = video("أ").apply {
            locked = true
            color = ColorGrade(presetId = "vivid")
        }
        val free = video("ب")
        val p = StudioProject(clips = mutableListOf(source, free))
        // القفل يحمي المقطع من التغيير لا من القراءة كمصدر
        assertEquals(1, ColorOps.applyToAll(p, source.id))
        assertEquals("vivid", free.color?.presetId)
        assertEquals("vivid", source.color?.presetId)
        // الكل مقفل: صفر بصدق، ولا شيء يتغير
        free.locked = true
        free.color = null
        assertEquals(0, ColorOps.applyToAll(p, source.id))
        assertNull(free.color)
        // لصق على مقفل وحده: صفر
        assertEquals(
            0,
            ColorOps.applyTo(
                p, ColorGrade(presetId = "warm"), listOf(free.id)
            )
        )
        assertNull(free.color)
    }

    @Test fun replaceAndFreezeKeepIndependentColor() {
        val clip = video().apply {
            color = ColorGrade(presetId = "night", brightness = 0.2f)
        }
        val p = StudioProject(clips = mutableListOf(clip))
        val replacement = video("جديد").apply {
            uri = "file:///new.mp4"; sourceDurationMs = 8000
        }
        assertTrue(ClipOps.replaceClip(p, clip.id, replacement))
        assertEquals("night", clip.color?.presetId)
        assertEquals(0.2f, clip.color!!.brightness, 0.001f)
        val freeze = ClipOps.freezeAt(p, clip.id, 1000)
        assertNotNull(freeze)
        freeze!!.color!!.brightness = -0.5f
        assertEquals(0.2f, clip.color!!.brightness, 0.001f)
    }

    @Test fun partialAndCorruptColorDraftOpens() {
        val json = """
            {"id":"p1","name":"x","clips":[
              {"id":"c1","uri":"file:///a.mp4","name":"مقطع",
               "sourceDurationMs":10000,"width":640,"height":360,
               "speed":1.0,"volume":1.0,
               "color":{"presetId":null,"brightness":7.0,"blur":-2.0}},
              {"id":"c2","uri":"file:///b.mp4","name":"ثانٍ",
               "sourceDurationMs":10000,"width":640,"height":360,
               "speed":1.0,"volume":1.0,
               "color":{"presetId":"warm"}}],
             "audioClips":[],"textItems":[],"overlayItems":[]}
        """.trimIndent()
        val opened = DraftStore.fromJson(json)
        assertNotNull(opened)
        val g = opened!!.clips[0].color!!
        assertEquals("none", g.presetId)
        assertEquals(1f, g.brightness, 0.001f)
        assertEquals(0f, g.blur, 0.001f)
        // لون جزئي بلا قوة: يفتح بلا انهيار وقيم ضمن الحدود
        val eff = ColorMath.effective(opened.clips[1].color)
        assertTrue(abs(eff.temperature) <= 1f)
    }

    @Test fun tinyEffectiveDifferenceIsNotEqual() {
        // عبور هوية بأقل من خانة التوقيع المقرّب: القيم نفسها
        // مختلفة فلا يجوز ابتلاع التحديث في المعاينة
        val a = ColorMath.effective(ColorGrade(brightness = 0.0014f))
        val b = ColorMath.effective(ColorGrade(brightness = 0.0006f))
        assertFalse(a.isIdentity)
        assertTrue(b.isIdentity)
        assertFalse(a == b)
        assertEquals(a.signature(), b.signature())
    }
}
