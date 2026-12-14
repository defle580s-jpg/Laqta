package com.tharunbirla.librecuts.studio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** اختبارات 5.4: فلاتر أكثر، بحث جاهز النص، عدّ تصنيفات محفوظ. */
class StudioColor54Test {

    @Test fun newPresetsExistSearchableAndEffective() {
        assertEquals(134, ColorMath.PRESETS.size)
        for (id in listOf(
            "high_key", "soft_saturated", "deep_sunset_red", "honey",
            "midnight_blue", "cold_turquoise", "red_film",
            "warm_shadow_cool_light", "deep_blue_mono", "violet_mono",
            "reverse_hue_turn", "strong_hue_turn", "deep_sage_calm",
            "dark_rose_calm"
        )) {
            assertEquals(id, ColorMath.presetById(id).id)
            assertFalse(
                ColorMath.effective(ColorGrade(presetId = id))
                    .isColorIdentity
            )
            // جدول LUT من الصيغة نفسها للجديد أيضاً
            assertTrue(
                ColorMath.cubeText(
                    ColorMath.effective(ColorGrade(presetId = id)),
                    size = 3
                ).contains("LUT_3D_SIZE 3")
            )
        }
        // بحث عربي متسامح ومتعدد الكلمات يجد الجديد باسمه ووصفه
        assertTrue(
            ColorMath.filter(null, "عسلي")
                .any { it.id == "honey" }
        )
        assertTrue(
            ColorMath.filter(null, "ظل دافئ نور")
                .any { it.id == "warm_shadow_cool_light" }
        )
        assertTrue(
            ColorMath.filter(null, "اضاءه عاليه")
                .any { it.id == "high_key" }
        )
        assertTrue(
            ColorMath.filter("زاهي", "دوران")
                .all { it.category == "زاهي" }
        )
        // القديم أولاً بمعرفاته كما هو (مسودات قديمة)
        assertEquals("none", ColorMath.PRESETS.first().id)
        assertEquals("warm", ColorMath.presetById("warm").id)
    }

    @Test fun categoryCountsAndSearchTextReady() {
        assertEquals(
            mapOf(
                "أساسي" to 15, "دافئ" to 20, "بارد" to 19,
                "سينمائي" to 19, "أبيض وأسود" to 18,
                "زاهي" to 21, "هادئ" to 22
            ),
            ColorMath.CATEGORY_COUNTS
        )
        assertEquals(
            ColorMath.PRESETS.size,
            ColorMath.CATEGORY_COUNTS.values.sum()
        )
        // نص البحث مطبّع جاهز ويطابق نتيجة البحث الفعلية
        for (p in ColorMath.PRESETS) {
            assertTrue(p.searchText.isNotBlank())
            assertEquals(
                p.searchText,
                com.tharunbirla.librecuts.GeneratedAudio
                    .normalizeArabic("${p.name} ${p.category} ${p.hint}")
            )
        }
        assertEquals(134, ColorMath.filter(null, "  ").size)
        assertTrue(ColorMath.filter("بارد", "غروب").isEmpty())
    }

    @Test fun hueTurnPairOppositeAndStrong() {
        val plus = ColorMath.effective(
            ColorGrade(presetId = "strong_hue_turn")
        )
        val minus = ColorMath.effective(
            ColorGrade(presetId = "reverse_hue_turn")
        )
        assertEquals(90f, plus.hueDeg, 0.001f)
        assertEquals(-90f, minus.hueDeg, 0.001f)
        // الاتجاهان يعطيان نتيجتين مختلفتين فعلاً على لون مشبع
        val a = ColorMath.apply(plus, 0.9f, 0.2f, 0.1f)
        val b = ColorMath.apply(minus, 0.9f, 0.2f, 0.1f)
        assertTrue(
            (0..2).any { kotlin.math.abs(a[it] - b[it]) > 0.2f }
        )
    }
}
