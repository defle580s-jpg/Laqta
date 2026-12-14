package com.tharunbirla.librecuts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sqrt

/** اختبارات 6.1: جولة خامسة لقسم الصور — أكبر وأضبط بلا شبه مكرر. */
class PhotoLibrary61Test {

    @Test fun newItemsExistSearchableAndOldKeptFirst() {
        // القديم بترتيبه أولاً في كل مكتبة
        assertEquals("سماوي باهت هادئ", PhotoLibrary.filters[81].name)
        assertEquals("بولارويد علوي", PhotoLibrary.frames[36].name)
        assertEquals("ميدالية", PhotoLibrary.stickers[63].name)
        assertEquals("ترجمة فيروزية داكنة", PhotoLibrary.textStyles[43].name)
        assertEquals(
            "ثلاثة صفوف متفاوتة", PhotoLibrary.collageLayouts[17].name)
        assertEquals(
            "مائل وردي", PhotoLibrary.collageBackgrounds[39].name)

        // الجديد قابل للبحث العربي المتسامح ومتعدد الكلمات
        assertEquals(
            listOf("أزرق صارخ"),
            PhotoLibrary.search(PhotoLibrary.filters, "ازرق صارخ", null,
                { it.name }, { it.category }, { it.desc }).map { it.name })
        assertEquals(
            1,
            PhotoLibrary.search(PhotoLibrary.frames, "معرض", null,
                { it.name }, { it.category }, { it.desc }).size)
        assertEquals(
            1,
            PhotoLibrary.search(PhotoLibrary.stickers, "ندفه", null,
                { it.name }, { it.category }).size)
        assertEquals(
            1,
            PhotoLibrary.search(PhotoLibrary.textStyles, "فيروزي بارز", null,
                { it.name }, { it.category }).size)
        assertEquals(
            56, PhotoLibrary.collageBackgrounds
                .map { Triple(it.kind, it.colorA, it.colorB) }.toSet().size)
    }

    @Test fun newFiltersNotNearDuplicates() {
        // بصمة شبكة 5³: كل فلتر 6.1 فوق 0.05 من أقرب موجود قبله
        val samples = mutableListOf<IntArray>()
        for (r in 0..4) for (g in 0..4) for (b in 0..4) {
            samples += intArrayOf(r * 63, g * 63, b * 63)
        }
        fun print(m: FloatArray) = samples.map { rgb ->
            floatArrayOf(
                (m[0] * rgb[0] + m[1] * rgb[1] + m[2] * rgb[2] + m[4]) / 255f,
                (m[5] * rgb[0] + m[6] * rgb[1] + m[7] * rgb[2] + m[9]) / 255f,
                (m[10] * rgb[0] + m[11] * rgb[1] + m[12] * rgb[2] + m[14]) / 255f
            )
        }
        val prints = PhotoLibrary.filters.map { print(it.matrix) }
        for (i in 82 until 96) {
            var nearest = Double.MAX_VALUE
            var pair = ""
            for (j in prints.indices) {
                if (j == i) continue
                var sum = 0.0
                for (k in samples.indices) for (c in 0..2) {
                    val d = (prints[i][k][c] - prints[j][k][c]).toDouble()
                    sum += d * d
                }
                val rms = sqrt(sum / (samples.size * 3))
                if (rms < nearest) {
                    nearest = rms
                    pair = PhotoLibrary.filters[j].name
                }
            }
            assertTrue(
                "شبه مكرر ${PhotoLibrary.filters[i].name}/$pair بمسافة $nearest",
                nearest > 0.05)
        }
    }

    @Test fun newCollageLayoutsCoverAndFirstPhotoPlace() {
        for (layout in 18 until PhotoLibrary.collageLayouts.size) {
            for (count in 2..6) {
                val cells = PhotoLibrary.collageCells(layout, count)
                assertEquals("layout=$layout count=$count", count, cells.size)
                var area = 0f
                for (c in cells) {
                    assertTrue(c[2] > c[0] && c[3] > c[1])
                    area += (c[2] - c[0]) * (c[3] - c[1])
                }
                assertTrue(
                    "تغطية layout=$layout count=$count area=$area",
                    kotlin.math.abs(area - 1f) < 0.002f)
            }
        }
        // كبيرة وسط: الأولى في الوسط بكامل الارتفاع وأعرض من الشريط
        val big = PhotoLibrary.collageCells(18, 5)[0]
        assertTrue(big[0] > 0.2f && big[2] < 0.8f && big[3] - big[1] > 0.99f)
        val strip = PhotoLibrary.collageCells(20, 5)[0]
        assertTrue(strip[2] - strip[0] < big[2] - big[0] - 0.1f)
        // صفان متفاوتان: الصف العلوي أعلى من النصف
        val top = PhotoLibrary.collageCells(19, 5)[0]
        assertTrue(top[1] < 0.01f && top[3] > 0.55f && top[3] < 0.7f)
        // زاوية كبيرة: الأولى أسفل يميناً
        val corner = PhotoLibrary.collageCells(21, 5)[0]
        assertTrue(corner[0] > 0.4f && corner[1] > 0.4f &&
            corner[2] > 0.99f && corner[3] > 0.99f)
    }
}
