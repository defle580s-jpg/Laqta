package com.tharunbirla.librecuts.studio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sqrt

/** اختبارات 6.6: فلاتر أكثر ببصمة، عدّ تصنيفات، هوية مظهر. */
class StudioColor66Test {

    private val newIds = listOf(
        "shadows_max_lift", "highlights_max_tame", "contrast_absolute",
        "warm_lime", "warm_magenta_fire", "antique_brown_dark",
        "cold_violet_pop", "polar_teal_pop", "snow_blue_faded",
        "blue_shadow_green_light", "magenta_shadow_yellow_light",
        "yellow_shadow_cyan_light",
        "cyan_mono", "orange_mono", "lime_mono_dark",
        "hue_third_fire", "hue_third_polar", "saturation_super",
        "violet_fade_full", "yellow_fade_max", "night_faded_deep"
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
            ColorMath.filter(null, "ظلال مفتوحه اقصى")
                .any { it.id == "shadows_max_lift" }
        )
        assertTrue(
            ColorMath.filter(null, "ظل وردي نور اصفر")
                .any { it.id == "magenta_shadow_yellow_light" }
        )
        assertTrue(
            ColorMath.filter(null, "رمادي فيروزي")
                .any { it.id == "cyan_mono" }
        )
        assertTrue(
            ColorMath.filter("هادئ", "بهتان")
                .all { it.category == "هادئ" }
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
        assertEquals("none", ColorMath.presetById("from_future").id)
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

    @Test fun extremesReachEffectiveAndLookIdentityStable() {
        // حدود جديدة تصل الصيغة فعلاً (معاينة وLUT معاً)
        assertEquals(
            1f,
            ColorMath.effective(
                ColorGrade(presetId = "shadows_max_lift")
            ).shadows, 0.001f
        )
        assertEquals(
            -1f,
            ColorMath.effective(
                ColorGrade(presetId = "highlights_max_tame")
            ).highlights, 0.001f
        )
        assertEquals(
            1.2f,
            ColorMath.effective(
                ColorGrade(presetId = "saturation_super")
            ).saturation, 0.001f
        )
        // -0.0 هوية نفسها كـ0.0 في بصمة المظهر (6.6)
        assertEquals(
            ColorMath.gradeSignature(ColorGrade(brightness = 0f)),
            ColorMath.gradeSignature(ColorGrade(brightness = -0.0f))
        )
        // فك مظهر محفوظ: معرف جديد معروف ومجهول يسقط لطبيعي
        val known = ColorMath.decodeLook(
            ColorMath.encodeLook(
                ColorMath.SavedLook(
                    "اختبار", ColorGrade(presetId = "cyan_mono")
                )
            )
        )
        assertEquals("cyan_mono", known?.grade?.presetId)
        val unknown = ColorMath.decodeLook(
            "اختبار|from_future|1.000|0.000|0.000|0.000|0.000|" +
                "0.000|0.000|0.000|0.000|0.000|0.000|0.000"
        )
        assertEquals("none", unknown?.grade?.presetId)
    }
}
