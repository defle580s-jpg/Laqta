package com.tharunbirla.librecuts.studio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sqrt

/** اختبارات مكتبة الفلاتر (3.6): كتالوج مصنف قابل للبحث بلا شبه مكرر. */
class StudioColor36Test {

    @Test fun catalogIs134CategorizedWithHints() {
        assertEquals(134, ColorMath.PRESETS.size)
        assertEquals(
            ColorMath.PRESETS.size,
            ColorMath.PRESETS.map { it.id }.toSet().size
        )
        assertEquals(
            ColorMath.PRESETS.size,
            ColorMath.PRESETS.map { it.name }.toSet().size
        )
        for (cat in ColorMath.CATEGORIES) {
            assertTrue(
                "تصنيف فارغ: $cat",
                ColorMath.PRESETS.count { it.category == cat } >= 3
            )
        }
        ColorMath.PRESETS.forEach { p ->
            assertTrue(p.category in ColorMath.CATEGORIES)
            assertTrue("بلا وصف: ${p.id}", p.hint.isNotBlank())
            assertFalse(p.name.contains("AI"))
            assertFalse(p.hint.contains("AI"))
            if (p.id != "none") {
                assertFalse(
                    "فلتر بلا أثر: ${p.id}",
                    ColorMath.effective(
                        ColorGrade(presetId = p.id)
                    ).isColorIdentity
                )
            }
        }
    }

    @Test fun noNearDuplicatePresetsByFingerprint() {
        // بصمة كل فلتر: مخرجات الصيغة نفسها على شبكة ألوان 5³
        val samples = mutableListOf<FloatArray>()
        for (r in 0..4) for (g in 0..4) for (b in 0..4) {
            samples += floatArrayOf(r / 4f, g / 4f, b / 4f)
        }
        val prints = ColorMath.PRESETS.map { p ->
            val eff = ColorMath.effective(ColorGrade(presetId = p.id))
            p.id to samples.map { ColorMath.apply(eff, it[0], it[1], it[2]) }
        }
        var minDist = Double.MAX_VALUE
        var minPair = ""
        for (i in prints.indices) {
            for (j in i + 1 until prints.size) {
                var sum = 0.0
                for (k in samples.indices) {
                    for (c in 0..2) {
                        val d = (prints[i].second[k][c] -
                            prints[j].second[k][c]).toDouble()
                        sum += d * d
                    }
                }
                val rms = sqrt(sum / (samples.size * 3))
                if (rms < minDist) {
                    minDist = rms
                    minPair = "${prints[i].first}/${prints[j].first}"
                }
            }
        }
        assertTrue(
            "شبه مكرر: $minPair بمسافة $minDist",
            minDist > 0.035
        )
    }

    @Test fun searchAndCategoryFilter() {
        assertEquals(134, ColorMath.filter(null, "").size)
        assertEquals(18, ColorMath.filter("أبيض وأسود", "").size)
        assertTrue(ColorMath.filter(null, "غروب").any { it.id == "sunset" })
        // بحث عربي متسامح: ة/ه وهمزات
        assertTrue(ColorMath.filter(null, "صحيفه").any { it.id == "newspaper" })
        assertTrue(ColorMath.filter(null, "ألوان").any { it.id == "pop" })
        // وصف قابل للبحث
        assertTrue(ColorMath.filter(null, "بهتان").size >= 3)
        // تصنيف + بحث معاً
        assertTrue(
            ColorMath.filter("بارد", "ليل").all { it.category == "بارد" }
        )
        assertTrue(ColorMath.filter("بارد", "غروب").isEmpty())
        assertTrue(ColorMath.filter(null, "لا يوجد هذا").isEmpty())
    }

    @Test fun oldPresetsKeepIdsAndValues() {
        // مسودات ما قبل 3.6 تفتح بنفس النتيجة
        val warm = ColorMath.effective(ColorGrade(presetId = "warm"))
        assertEquals(0.55f, warm.temperature, 0.0001f)
        val mono = ColorMath.effective(ColorGrade(presetId = "mono"))
        assertEquals(-1f, mono.saturation, 0.0001f)
        val cinematic =
            ColorMath.effective(ColorGrade(presetId = "cinematic"))
        assertEquals(0.045f, cinematic.shadowB, 0.0001f)
        for (id in listOf(
            "none", "warm", "cool", "cinematic", "mono", "faded",
            "vivid", "sunset", "night", "vintage", "sepia", "nature",
            "portrait", "drama", "pastel"
        )) {
            assertEquals(id, ColorMath.presetById(id).id)
        }
    }

    @Test fun newPresetStrengthAndLutFollowSameFormula() {
        val half = ColorMath.effective(
            ColorGrade(presetId = "teal_orange", presetStrength = 0.5f)
        )
        val full = ColorMath.effective(
            ColorGrade(presetId = "teal_orange", presetStrength = 1f)
        )
        assertEquals(full.shadowB / 2f, half.shadowB, 0.0001f)
        // جدول LUT من الصيغة نفسها: ركنه الأحمر = apply(1,0,0)
        val cube = ColorMath.cubeText(full, size = 5)
        val lines = cube.lines().filter {
            it.isNotBlank() && it[0].isDigit()
        }
        assertEquals(125, lines.size)
        val expected = ColorMath.apply(full, 1f, 0f, 0f)
        val redCorner = lines[4].split(" ").map { it.toFloat() }
        for (c in 0..2) {
            assertEquals(expected[c], redCorner[c], 0.00001f)
        }
    }
}
