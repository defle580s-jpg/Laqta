package com.tharunbirla.librecuts.studio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sqrt

/** اختبارات 6.0: فلاتر أكثر ببصمة، عدّ تصنيفات، بحث بالمعرف. */
class StudioColor60Test {

    private val newIds = listOf(
        "dark_pure", "max_bright", "ultra_flat",
        "warm_yellow", "fire_red", "warm_pink_max",
        "ice_green", "pale_violet_cool", "sky_saturated",
        "green_magenta_film", "yellow_film", "deep_teal_film",
        "yellow_mono", "white_mono", "black_mono",
        "hue_third_turn", "hue_third_reverse", "dark_saturated",
        "max_fade_green", "dark_blue_calm", "deep_rose_calm"
    )

    @Test fun newPresetsExistSearchableAndEffective() {
        assertEquals(134, ColorMath.PRESETS.size)
        assertEquals(21, newIds.size)
        for (id in newIds) {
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
            ColorMath.filter(null, "احمر ناري")
                .any { it.id == "fire_red" }
        )
        assertTrue(
            ColorMath.filter(null, "ظل اخضر نور")
                .any { it.id == "green_magenta_film" }
        )
        assertTrue(
            ColorMath.filter(null, "رمادي اصفر")
                .any { it.id == "yellow_mono" }
        )
        assertTrue(
            ColorMath.filter("زاهي", "ثلث")
                .all { it.category == "زاهي" }
        )
        assertEquals(
            mapOf(
                "أساسي" to 15, "دافئ" to 20, "بارد" to 19,
                "سينمائي" to 19, "أبيض وأسود" to 18,
                "زاهي" to 21, "هادئ" to 22
            ),
            ColorMath.CATEGORY_COUNTS
        )
        // القديم أولاً بمعرفاته كما هو (مسودات قديمة)
        assertEquals("none", ColorMath.PRESETS.first().id)
        assertEquals("warm", ColorMath.presetById("warm").id)
        // معرف مجهول (مسودة أحدث) يسقط لطبيعي لا ينهار
        assertEquals("none", ColorMath.presetById("from_future").id)
        assertEquals("none", ColorMath.presetById(null).id)
    }

    @Test fun eachNewPresetFingerprintAbove005FromNearest() {
        val samples = mutableListOf<FloatArray>()
        for (r in 0..4) for (g in 0..4) for (b in 0..4) {
            samples += floatArrayOf(r / 4f, g / 4f, b / 4f)
        }
        val prints = ColorMath.PRESETS.map { p ->
            val eff = ColorMath.effective(ColorGrade(presetId = p.id))
            p.id to samples.map { ColorMath.apply(eff, it[0], it[1], it[2]) }
        }
        for ((id, print) in prints) {
            if (id !in newIds) continue
            var nearest = Double.MAX_VALUE
            var nearestId = ""
            for ((otherId, other) in prints) {
                if (otherId == id) continue
                var sum = 0.0
                for (k in samples.indices) {
                    for (c in 0..2) {
                        val d = (print[k][c] - other[k][c]).toDouble()
                        sum += d * d
                    }
                }
                val rms = sqrt(sum / (samples.size * 3))
                if (rms < nearest) {
                    nearest = rms
                    nearestId = otherId
                }
            }
            assertTrue(
                "جديد شبه مكرر: $id/$nearestId بمسافة $nearest",
                nearest > 0.05
            )
        }
    }

    @Test fun hueThirdTurnPairOppositeAndStrong() {
        val plus = ColorMath.effective(
            ColorGrade(presetId = "hue_third_turn")
        )
        val minus = ColorMath.effective(
            ColorGrade(presetId = "hue_third_reverse")
        )
        assertEquals(120f, plus.hueDeg, 0.001f)
        assertEquals(-120f, minus.hueDeg, 0.001f)
        val a = ColorMath.apply(plus, 0.9f, 0.2f, 0.1f)
        val b = ColorMath.apply(minus, 0.9f, 0.2f, 0.1f)
        assertTrue(
            (0..2).any { kotlin.math.abs(a[it] - b[it]) > 0.2f }
        )
    }
}
