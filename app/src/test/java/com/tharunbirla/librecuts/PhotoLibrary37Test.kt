package com.tharunbirla.librecuts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sqrt

/** اختبارات مكتبات قسم الصور (3.7): مصنفة، قابلة للبحث، بلا مكرر. */
class PhotoLibrary37Test {

    @Test fun filterCatalog110CategorizedOld12Preserved() {
        assertEquals(110, PhotoLibrary.filters.size)
        assertEquals(
            listOf(
                "طبيعي", "أبيض وأسود", "سيبيا", "دافئ", "بارد", "حيوي",
                "باهت", "درامي", "وردي", "سينمائي", "ذهبي", "عتيق"
            ),
            PhotoLibrary.filters.take(12).map { it.name }
        )
        assertEquals(110, PhotoLibrary.filters.map { it.name }.toSet().size)
        for (cat in PhotoLibrary.FILTER_CATEGORIES) {
            assertTrue(
                "تصنيف صغير: $cat",
                PhotoLibrary.filters.count { it.category == cat } >= 3
            )
        }
        PhotoLibrary.filters.forEach { f ->
            assertTrue(f.category in PhotoLibrary.FILTER_CATEGORIES)
            assertTrue("بلا وصف: ${f.name}", f.desc.isNotBlank())
            assertFalse(f.name.contains("AI"))
            assertEquals(20, f.matrix.size)
        }
        // الطبيعي هوية فعلاً
        val px = intArrayOf(0xFF804020.toInt(), 0xFF102030.toInt())
        assertTrue(
            px.contentEquals(
                PhotoLibrary.applyMatrix(px, PhotoLibrary.filters[0].matrix)
            )
        )
    }

    @Test fun noNearDuplicateFiltersByFingerprint() {
        val samples = mutableListOf<IntArray>()
        for (r in 0..4) for (g in 0..4) for (b in 0..4) {
            samples += intArrayOf(r * 63, g * 63, b * 63)
        }
        val prints = PhotoLibrary.filters.map { f ->
            f.name to samples.map { rgb ->
                val m = f.matrix
                floatArrayOf(
                    (m[0] * rgb[0] + m[1] * rgb[1] + m[2] * rgb[2] + m[4]) / 255f,
                    (m[5] * rgb[0] + m[6] * rgb[1] + m[7] * rgb[2] + m[9]) / 255f,
                    (m[10] * rgb[0] + m[11] * rgb[1] + m[12] * rgb[2] + m[14]) / 255f
                )
            }
        }
        var minDist = Double.MAX_VALUE
        var minPair = ""
        for (i in prints.indices) for (j in i + 1 until prints.size) {
            var sum = 0.0
            for (k in samples.indices) for (c in 0..2) {
                val d = (prints[i].second[k][c] - prints[j].second[k][c]).toDouble()
                sum += d * d
            }
            val rms = sqrt(sum / (samples.size * 3))
            if (rms < minDist) {
                minDist = rms
                minPair = "${prints[i].first}/${prints[j].first}"
            }
        }
        assertTrue("شبه مكرر $minPair بمسافة $minDist", minDist > 0.02)
    }

    @Test fun framesStickersTextStylesDistinctAndCategorized() {
        assertEquals(49, PhotoLibrary.frames.size)
        assertEquals(
            PhotoLibrary.frames.size,
            PhotoLibrary.frames.map { it.kind }.toSet().size
        )
        assertEquals(
            PhotoLibrary.FrameKind.NONE, PhotoLibrary.frames[0].kind
        )
        for (cat in PhotoLibrary.FRAME_CATEGORIES) {
            assertTrue(PhotoLibrary.frames.count { it.category == cat } >= 2)
        }
        PhotoLibrary.frames.forEach {
            assertTrue(it.desc.isNotBlank())
            assertFalse(it.name.contains("AI"))
        }

        assertEquals(84, PhotoLibrary.stickers.size)
        assertEquals(
            listOf("قلب", "نجمة", "سهم", "دائرة", "مربع", "مثلث", "بريق", "صح"),
            PhotoLibrary.stickers.take(8).map { it.name }
        )
        assertEquals(84, PhotoLibrary.stickers.map { it.name }.toSet().size)
        for (cat in PhotoLibrary.STICKER_CATEGORIES) {
            assertTrue(PhotoLibrary.stickers.count { it.category == cat } >= 4)
        }

        assertEquals(60, PhotoLibrary.textStyles.size)
        assertEquals(
            60, PhotoLibrary.textStyles.map { it.name }.toSet().size
        )
        // كل نمط تركيبة مختلفة فعلاً
        assertEquals(
            60,
            PhotoLibrary.textStyles.map {
                listOf(
                    it.fontId, it.color, it.outlineColor, it.bgColor,
                    it.shadow, it.skew, it.sizeFrac
                )
            }.toSet().size
        )
        for (cat in PhotoLibrary.TEXT_CATEGORIES) {
            assertEquals(15, PhotoLibrary.textStyles.count { it.category == cat })
        }
        // خطوط موجودة فعلاً فقط (مدمجة بترخيص أو نظام)
        val realFonts = setOf(
            "cairo", "cairo_bold", "cairo_italic", "roboto_bold",
            "system", "system_bold", "serif", "serif_bold",
            "serif_italic", "monospace_bold"
        )
        PhotoLibrary.textStyles.forEach {
            assertTrue("خط غير موجود: ${it.fontId}", it.fontId in realFonts)
            assertTrue(it.sizeFrac in 0.04f..0.16f)
        }
    }

    @Test fun arabicSearchAndCategories() {
        val warm = PhotoLibrary.search(
            PhotoLibrary.filters, "", "دافئ", { it.name }, { it.category },
            { it.desc }
        )
        assertTrue(warm.isNotEmpty() && warm.all { it.category == "دافئ" })
        // بحث متسامح: همزة/ة
        val sunset = PhotoLibrary.search(
            PhotoLibrary.filters, "غروب", null, { it.name }, { it.category },
            { it.desc }
        )
        assertEquals(listOf("غروب"), sunset.map { it.name })
        val hearts = PhotoLibrary.search(
            PhotoLibrary.stickers, "قلب", null, { it.name }, { it.category }
        )
        assertEquals(listOf("قلب", "قلب في دائرة"), hearts.map { it.name })
        val polaroid = PhotoLibrary.search(
            PhotoLibrary.frames, "بولارويد", null, { it.name },
            { it.category }, { it.desc }
        )
        assertEquals(
            listOf("بولارويد", "بولارويد علوي", "بولارويد جانبي"), polaroid.map { it.name })
        val subs = PhotoLibrary.search(
            PhotoLibrary.textStyles, "ترجمه", null, { it.name }, { it.category }
        )
        assertEquals(15, subs.size)
        assertTrue(
            PhotoLibrary.search(
                PhotoLibrary.filters, "لا يوجد هذا", null,
                { it.name }, { it.category }, { it.desc }
            ).isEmpty()
        )
    }

    @Test fun applyMatrixMonoAndClamp() {
        val mono = PhotoLibrary.filters[1].matrix // أبيض وأسود
        val out = PhotoLibrary.applyMatrix(
            intArrayOf(0xFFFF0000.toInt(), 0xFF00FF00.toInt()), mono
        )
        for (p in out) {
            val r = (p shr 16) and 0xFF
            val g = (p shr 8) and 0xFF
            val b = p and 0xFF
            assertEquals(r, g); assertEquals(g, b)
            assertEquals(0xFF, (p ushr 24) and 0xFF)
        }
        // فلتر قوي لا يخرج عن 0..255
        val strong = PhotoLibrary.filters.first { it.name == "درامي" }
        val clamped = PhotoLibrary.applyMatrix(
            intArrayOf(0xFFFFFFFF.toInt(), 0xFF000000.toInt()), strong.matrix
        )
        assertEquals(255, (clamped[0] shr 16) and 0xFF)
        assertEquals(0, (clamped[1] shr 16) and 0xFF)
    }
}
