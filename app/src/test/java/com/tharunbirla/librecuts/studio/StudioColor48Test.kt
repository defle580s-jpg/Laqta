package com.tharunbirla.librecuts.studio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** اختبارات 4.8: فلاتر أكثر، إعادة تسمية مظهري، منع المكرر الفعلي. */
class StudioColor48Test {

    @Test fun newPresetsExistSearchableAndEffective() {
        assertEquals(134, ColorMath.PRESETS.size)
        for (id in listOf(
            "flat_light", "punch_contrast", "burnt_orange",
            "brick_red", "polar_deep", "emerald_cool",
            "night_green_film", "violet_film", "green_mono",
            "rose_mono", "purple_pop", "neon_green",
            "pale_green_calm", "deep_lavender_calm"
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
        // بحث عربي متسامح يجد الجديد باسمه ووصفه
        assertTrue(
            ColorMath.filter(null, "قرميدي")
                .any { it.id == "brick_red" }
        )
        assertTrue(
            ColorMath.filter(null, "مسطحه")
                .any { it.id == "flat_light" }
        )
        assertTrue(
            ColorMath.filter("زاهي", "صارخ")
                .all { it.category == "زاهي" }
        )
        // القديم أولاً بمعرفاته كما هو (مسودات قديمة)
        assertEquals("none", ColorMath.PRESETS.first().id)
        assertEquals("warm", ColorMath.presetById("warm").id)
    }

    @Test fun effectiveSignatureCatchesDisguisedDuplicates() {
        // قوة «طبيعي» لا أثر لها: نفس النتيجة رغم اختلاف الإعدادات
        val a = ColorGrade(presetId = "none", presetStrength = 0.3f,
            brightness = 0.2f)
        val b = ColorGrade(presetId = "none", presetStrength = 1f,
            brightness = 0.2f)
        assertTrue(
            ColorMath.gradeSignature(a) != ColorMath.gradeSignature(b)
        )
        assertEquals(
            ColorMath.effectiveSignature(a),
            ColorMath.effectiveSignature(b)
        )
        // فلتر بقوة صفر = لا فلتر، أياً كان اسمه
        val c = ColorGrade(presetId = "sunset", presetStrength = 0f,
            contrast = 0.1f)
        val d = ColorGrade(presetId = "none", contrast = 0.1f)
        assertEquals(
            ColorMath.effectiveSignature(c),
            ColorMath.effectiveSignature(d)
        )
        // فرق فعلي ولو بالحدة يغيّر البصمة
        assertTrue(
            ColorMath.effectiveSignature(a) !=
                ColorMath.effectiveSignature(a.copy(sharpness = 0.5f))
        )
    }

    @Test fun renameLookRules() {
        val looks = listOf(
            ColorMath.SavedLook(
                "مظهري 1", ColorGrade(presetId = "warm")
            ),
            ColorMath.SavedLook(
                "غروبي", ColorGrade(presetId = "sunset")
            )
        )
        // إعادة تسمية صالحة تبقي الإعدادات والترتيب
        val renamed = ColorMath.renameLook(looks, looks[0], "  دافئ خاص  ")!!
        assertEquals("دافئ خاص", renamed[0].name)
        assertEquals("warm", renamed[0].grade.presetId)
        assertEquals("غروبي", renamed[1].name)
        // فارغ/فواصل فقط/مستعمل بإملاء متسامح/غير موجود = null
        assertNull(ColorMath.renameLook(looks, looks[0], "   "))
        assertNull(ColorMath.renameLook(looks, looks[0], "غروبى"))
        assertNull(
            ColorMath.renameLook(
                looks,
                ColorMath.SavedLook(
                    "شبح", ColorGrade(presetId = "cool")
                ),
                "جديد"
            )
        )
        // نفس الاسم: لا تغيير ولا خطأ
        assertEquals(looks, ColorMath.renameLook(looks, looks[0], "مظهري 1"))
        // فواصل التخزين تُنظَّف والطول يُقصّ، والترميز يبقى سليماً
        val cleaned = ColorMath.renameLook(
            looks, looks[0], "أ|ب\n" + "ط".repeat(60)
        )!!
        assertFalse(cleaned[0].name.contains('|'))
        assertTrue(cleaned[0].name.length <= 40)
        val decoded = ColorMath.decodeLook(
            ColorMath.encodeLook(cleaned[0])
        )!!
        assertEquals(cleaned[0].name, decoded.name)
        assertEquals(36, ColorMath.MAX_SAVED_LOOKS)
    }
}
