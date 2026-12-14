package com.tharunbirla.librecuts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** اختبارات 5.5: جولة رابعة لقسم الصور — أكبر وأخف بلا شبه مكرر. */
class PhotoLibrary55Test {

    @Test fun newItemsExistSearchableAndOldKeptFirst() {
        // القديم بترتيبه أولاً في كل مكتبة
        assertEquals("بنفسجي باهت عميق", PhotoLibrary.filters[67].name)
        assertEquals("شريطان علوي وسفلي", PhotoLibrary.frames[30].name)
        assertEquals("نظارة", PhotoLibrary.stickers[53].name)
        assertEquals("ترجمة وردية داكنة", PhotoLibrary.textStyles[35].name)
        assertEquals(
            "عمودان متفاوتان", PhotoLibrary.collageLayouts[13].name)
        assertEquals(
            "مائل أزرق", PhotoLibrary.collageBackgrounds[31].name)

        // الجديد قابل للبحث العربي المتسامح ومتعدد الكلمات
        assertEquals(
            listOf("شوكولاتة"),
            PhotoLibrary.search(PhotoLibrary.filters, "شوكولاته", null,
                { it.name }, { it.category }, { it.desc }).map { it.name })
        assertEquals(
            listOf("أحمر ناري دافئ"),
            PhotoLibrary.search(PhotoLibrary.filters, "احمر ناري", null,
                { it.name }, { it.category }, { it.desc }).map { it.name })
        assertEquals(
            1,
            PhotoLibrary.search(PhotoLibrary.frames, "هلال", null,
                { it.name }, { it.category }, { it.desc }).size)
        assertEquals(
            1,
            PhotoLibrary.search(PhotoLibrary.stickers, "ميداليه", null,
                { it.name }, { it.category }).size)
        assertEquals(
            1,
            PhotoLibrary.search(PhotoLibrary.textStyles, "كهربائي", null,
                { it.name }, { it.category }).size)

        // أعداد التصنيفات المحفوظة تطابق الكتالوج فعلاً
        assertEquals(
            PhotoLibrary.filters.size,
            PhotoLibrary.FILTER_COUNTS.values.sum())
        assertEquals(
            PhotoLibrary.frames.size,
            PhotoLibrary.FRAME_COUNTS.values.sum())
        assertEquals(
            PhotoLibrary.stickers.size,
            PhotoLibrary.STICKER_COUNTS.values.sum())
        assertEquals(
            PhotoLibrary.textStyles.size,
            PhotoLibrary.TEXT_COUNTS.values.sum())
        assertEquals(
            listOf(14, 13, 10, 12),
            PhotoLibrary.FRAME_CATEGORIES.map {
                PhotoLibrary.FRAME_COUNTS[it] ?: 0
            })
        assertEquals(
            56, PhotoLibrary.collageBackgrounds
                .map { Triple(it.kind, it.colorA, it.colorB) }.toSet().size)
    }

    @Test fun searchIndicesMatchSearchAndUseReadyText() {
        // بحث الأرقام على النص الجاهز يعطي نتائج البحث نفسه تماماً
        for (q in listOf("", "دافئ", "احمر ناري", "لا يوجد هذا")) {
            val bySearch = PhotoLibrary.search(
                PhotoLibrary.filters, q, null,
                { it.name }, { it.category }, { it.desc })
                .map { it.name }
            val byIndices = PhotoLibrary.searchIndices(
                PhotoLibrary.filters, q, null,
                { it.category }, { it.searchText })
                .map { PhotoLibrary.filters[it].name }
            assertEquals("q=$q", bySearch, byIndices)
        }
        val warm = PhotoLibrary.searchIndices(
            PhotoLibrary.filters, "", "دافئ",
            { it.category }, { it.searchText })
        assertEquals(17, warm.size)
        assertTrue(warm.all {
            PhotoLibrary.filters[it].category == "دافئ"
        })
        // نص البحث مطبّع فعلاً (ة→ه وهمزات)
        assertTrue(PhotoLibrary.filters
            .first { it.name == "شوكولاتة" }.searchText.contains("شوكولاته"))
    }

    @Test fun newCollageLayoutsCoverAndFirstPhotoPlace() {
        for (layout in 14 until PhotoLibrary.collageLayouts.size) {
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
        // عمود أيسر: الأولى يساراً بكامل الارتفاع
        val left = PhotoLibrary.collageCells(15, 4)[0]
        assertTrue(left[0] < 0.01f && left[3] - left[1] > 0.99f)
        // صف سفلي: آخر صورتين في الأسفل
        val bottom = PhotoLibrary.collageCells(14, 5).takeLast(2)
        assertTrue(bottom.all { it[1] > 0.5f && it[3] > 0.99f })
        // ثلاثة أعمدة: الأولى في العمود الأعرض يساراً
        val wide = PhotoLibrary.collageCells(16, 5)[0]
        assertTrue(wide[0] < 0.01f && wide[2] - wide[0] > 0.45f)
    }
}
