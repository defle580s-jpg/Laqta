package com.tharunbirla.librecuts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sqrt

/** اختبارات 6.7: جولة سادسة لقسم الصور — أكبر وأضبط بلا شبه مكرر. */
class PhotoLibrary67Test {

    @Test fun newItemsExistSearchableAndOldKeptFirst() {
        // القديم بترتيبه أولاً في كل مكتبة
        assertEquals("وردي رمادي داكن", PhotoLibrary.filters[95].name)
        assertEquals("بولارويد جانبي", PhotoLibrary.frames[42].name)
        assertEquals("كرة", PhotoLibrary.stickers[73].name)
        assertEquals("ترجمة ذهبية فاتحة", PhotoLibrary.textStyles[51].name)
        assertEquals(
            "زاوية كبيرة وشبكة", PhotoLibrary.collageLayouts[21].name)
        assertEquals(
            "مائل أخضر", PhotoLibrary.collageBackgrounds[47].name)

        // الجديد قابل للبحث العربي المتسامح ومتعدد الكلمات
        assertEquals(
            listOf("ليموني صارخ"),
            PhotoLibrary.search(PhotoLibrary.filters, "ليموني صارخ", null,
                { it.name }, { it.category }, { it.desc }).map { it.name })
        assertEquals(
            1,
            PhotoLibrary.search(PhotoLibrary.frames, "مزاح", null,
                { it.name }, { it.category }, { it.desc }).size)
        assertEquals(
            1,
            PhotoLibrary.search(PhotoLibrary.stickers, "بوصله", null,
                { it.name }, { it.category }).size)
        assertEquals(
            1,
            PhotoLibrary.search(PhotoLibrary.textStyles, "قرمزي كلاسيكي", null,
                { it.name }, { it.category }).size)
        assertEquals(
            56, PhotoLibrary.collageBackgrounds
                .map { Triple(it.kind, it.colorA, it.colorB) }.toSet().size)
    }

    @Test fun newFiltersNotNearDuplicates() {
        // بصمة شبكة 5³: كل فلتر 6.7 فوق 0.05 من أقرب موجود قبله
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
        for (i in 96 until prints.size) {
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
        for (layout in 22 until PhotoLibrary.collageLayouts.size) {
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
        // كبيرة أعلى يسار: الأولى أعلى يساراً وأعرض من النصف
        val corner = PhotoLibrary.collageCells(22, 5)[0]
        assertTrue(corner[0] < 0.01f && corner[1] < 0.01f &&
            corner[2] > 0.5f && corner[3] > 0.5f)
        // صفوف متناوبة: الصف الأول أعرض يساراً والثاني أعرض يميناً
        val rows = PhotoLibrary.collageCells(23, 5)
        assertTrue(rows[0][2] - rows[0][0] > 0.6f)
        assertTrue(rows[2][2] - rows[2][0] < 0.4f)
        // أعمدة متناوبة: العمود الأول أطول أعلى والثاني أقصر
        val cols = PhotoLibrary.collageCells(24, 5)
        assertTrue(cols[0][3] - cols[0][1] > 0.6f)
        assertTrue(cols[2][3] - cols[2][1] < 0.4f)
        // صفان معكوسان: أول العلوي أعرض من آخره، وأول السفلي أضيق من آخره
        val rev = PhotoLibrary.collageCells(25, 5)
        assertTrue(rev[0][2] - rev[0][0] > rev[2][2] - rev[2][0])
        assertTrue(rev[3][2] - rev[3][0] < rev[4][2] - rev[4][0])
    }
}
