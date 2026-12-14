package com.tharunbirla.librecuts.studio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** اختبارات 4.2: فلاتر أكثر، دوران ألوان يدوي، مكتبة «مظهري». */
class StudioColor42Test {

    @Test fun catalog134WithCategoryCounts() {
        assertEquals(134, ColorMath.PRESETS.size)
        val counts = ColorMath.CATEGORIES.associateWith { cat ->
            ColorMath.PRESETS.count { it.category == cat }
        }
        assertEquals(
            mapOf(
                "أساسي" to 15, "دافئ" to 20, "بارد" to 19,
                "سينمائي" to 19, "أبيض وأسود" to 18,
                "زاهي" to 21, "هادئ" to 22
            ),
            counts
        )
        for (id in listOf(
            "balanced_light", "deep_black", "rose_sunset", "copper",
            "violet_night", "forest_cool", "yellow_green_film",
            "dark_blue_film", "warm_mono", "cool_mono", "neon_pink",
            "electric_blue", "lemon", "pale_rose", "pale_blue",
            "sandy_calm"
        )) {
            assertEquals(id, ColorMath.presetById(id).id)
            assertFalse(
                ColorMath.effective(ColorGrade(presetId = id))
                    .isColorIdentity
            )
        }
        // بحث يجد الجديد باسمه ووصفه
        assertTrue(
            ColorMath.filter(null, "ليموني").any { it.id == "lemon" }
        )
        assertTrue(
            ColorMath.filter("هادئ", "بهتان")
                .all { it.category == "هادئ" }
        )
    }

    @Test fun manualHueAddsToPresetAndExports() {
        val manual = ColorGrade(hueDeg = 30f)
        assertFalse(ColorMath.isIdentity(manual))
        assertEquals(30f, ColorMath.effective(manual).hueDeg, 0.001f)
        // يجمع فوق دوران الفلتر بقوته
        val mixed = ColorGrade(
            presetId = "neon_pink", presetStrength = 0.5f, hueDeg = 10f
        )
        assertEquals(32.5f, ColorMath.effective(mixed).hueDeg, 0.001f)
        // دوران وحده يغيّر اللون فعلاً ويدخل جدول LUT والتقريب
        val eff = ColorMath.effective(manual)
        val out = ColorMath.apply(eff, 0.9f, 0.2f, 0.1f)
        assertTrue(kotlin.math.abs(out[1] - 0.2f) > 0.05f)
        assertTrue(ColorMath.cubeText(eff, size = 3).contains("LUT_3D_SIZE 3"))
        assertTrue(ColorMath.ffmpegApproxChain(eff).contains("hue=h=30"))
        // قيم تالفة/خارج الحدود لا تفسد الصيغة
        val bad = ColorGrade(hueDeg = Float.NaN)
        assertEquals(0f, ColorMath.effective(bad).hueDeg, 0.001f)
        val huge = ColorGrade(hueDeg = 500f)
        assertEquals(120f, ColorMath.effective(huge).hueDeg, 0.001f)
    }

    @Test fun savedLookRoundTripAndSignature() {
        val grade = ColorGrade(
            presetId = "sunset", presetStrength = 0.7f,
            brightness = 0.1f, contrast = -0.2f, saturation = 0.3f,
            temperature = -0.1f, tint = 0.05f, shadows = 0.15f,
            highlights = -0.05f, sharpness = 0.4f, blur = 0.1f,
            fade = 0.25f, hueDeg = -18f
        )
        val look = ColorMath.SavedLook("مظهري 3", grade)
        val decoded = ColorMath.decodeLook(ColorMath.encodeLook(look))!!
        assertEquals("مظهري 3", decoded.name)
        assertEquals(
            ColorMath.gradeSignature(grade),
            ColorMath.gradeSignature(decoded.grade)
        )
        // نفس الإعدادات = نفس البصمة (منع الحفظ المكرر)،
        // وأي فرق ولو بالحدة يغيّرها
        assertEquals(
            ColorMath.gradeSignature(grade),
            ColorMath.gradeSignature(grade.copy())
        )
        assertTrue(
            ColorMath.gradeSignature(grade) !=
                ColorMath.gradeSignature(grade.copy(sharpness = 0.5f))
        )
        assertEquals(
            "مظهري 2",
            ColorMath.nextLookName(listOf("مظهري 1", "مظهري 3"))
        )
        assertEquals("مظهري 1", ColorMath.nextLookName(emptyList()))
    }

    @Test fun decodeLookToleratesCorruption() {
        assertNull(ColorMath.decodeLook(""))
        assertNull(ColorMath.decodeLook("مظهري 1|warm|0.5"))
        assertNull(
            ColorMath.decodeLook(
                "مظهري 1|warm|ليس رقماً|0|0|0|0|0|0|0|0|0|0|0"
            )
        )
        // فلتر غير معروف: طبيعي مع بقاء التعديلات، وقيم تُقصّ
        val future = ColorMath.decodeLook(
            "مظهري 9|future_filter|2|5|0|0|0|0|0|0|0|90|0|0"
        )!!
        assertEquals("none", future.grade.presetId)
        assertEquals(1f, future.grade.presetStrength, 0.001f)
        assertEquals(1f, future.grade.brightness, 0.001f)
        assertEquals(60f, future.grade.hueDeg, 0.001f)
    }

    @Test fun applyToCountsOnlyRealChanges() {
        fun clip(name: String, color: ColorGrade? = null) = VideoClip(
            uri = "file:///$name.mp4", name = name,
            sourceDurationMs = 10000, width = 640, height = 360,
            fps = 30f, color = color
        )
        val warm = ColorGrade(presetId = "warm")
        val a = clip("أ", warm.copy())
        val b = clip("ب")
        val project = StudioProject(clips = mutableListOf(a, b))
        // أ عليه الإعدادات أصلاً: يتغير ب وحده
        assertEquals(
            1,
            ColorOps.applyTo(project, warm, listOf(a.id, b.id))
        )
        // إعادة التطبيق: لا تغيير فعلي إطلاقاً
        assertEquals(
            0,
            ColorOps.applyTo(project, warm, listOf(a.id, b.id))
        )
        // إعادة تعيين مقطع بلا لون: لا شيء يتغير
        val c = clip("ج")
        val p2 = StudioProject(clips = mutableListOf(c))
        assertEquals(0, ColorOps.reset(p2, listOf(c.id)))
        assertNull(c.color)
    }
}
