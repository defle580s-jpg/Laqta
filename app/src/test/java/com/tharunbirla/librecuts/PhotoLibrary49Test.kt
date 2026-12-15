package com.tharunbirla.librecuts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** اختبارات 4.9: مكتبات صور وكولاج أكبر بلا شبه مكرر. */
class PhotoLibrary49Test {

    @Test fun newItemsExistSearchableAndOldKeptFirst() {
        // القديم بترتيبه أولاً في كل مكتبة
        assertEquals("طبيعي", PhotoLibrary.filters.first().name)
        assertEquals("أزرق ضبابي", PhotoLibrary.filters[53].name)
        assertEquals("بدون إطار", PhotoLibrary.frames.first().name)
        assertEquals("شريطان جانبيان", PhotoLibrary.frames[24].name)
        assertEquals("قلب", PhotoLibrary.stickers.first().name)
        assertEquals("مظلة", PhotoLibrary.stickers[43].name)
        assertEquals("عنوان أبيض", PhotoLibrary.textStyles.first().name)
        assertEquals("ترجمة ذهبية داكنة", PhotoLibrary.textStyles[27].name)
        assertEquals("شبكة", PhotoLibrary.collageLayouts.first().name)
        assertEquals(
            "كبيرة يسار وشبكة", PhotoLibrary.collageLayouts[9].name)
        assertEquals("أبيض", PhotoLibrary.collageBackgrounds.first().name)
        assertEquals(
            "مائل برتقالي", PhotoLibrary.collageBackgrounds[23].name)

        // الجديد قابل للبحث العربي المتسامح
        assertEquals(
            listOf("قرميدي"),
            PhotoLibrary.search(PhotoLibrary.filters, "قرميدي", null,
                { it.name }, { it.category }, { it.desc }).map { it.name })
        assertEquals(
            1,
            PhotoLibrary.search(PhotoLibrary.frames, "فقاعات", null,
                { it.name }, { it.category }, { it.desc }).size)
        assertEquals(
            1,
            PhotoLibrary.search(PhotoLibrary.stickers, "صاروخ", null,
                { it.name }, { it.category }).size)
        assertEquals(
            1,
            PhotoLibrary.search(PhotoLibrary.textStyles, "ناري", null,
                { it.name }, { it.category }).size)
        // أعداد التصنيفات بعد التوسعة
        assertEquals(
            listOf(15, 15, 15, 15),
            PhotoLibrary.TEXT_CATEGORIES.map { cat ->
                PhotoLibrary.textStyles.count { it.category == cat }
            })
        assertTrue(PhotoLibrary.collageLayouts.drop(10)
            .all { it.desc.isNotBlank() })
        assertEquals(
            26, PhotoLibrary.collageLayouts.map { it.name }.toSet().size)
        assertEquals(
            56, PhotoLibrary.collageBackgrounds
                .map { Triple(it.kind, it.colorA, it.colorB) }.toSet().size)
    }

    @Test fun newCollageLayoutsCoverAtEveryCount() {
        for (layout in 10 until PhotoLibrary.collageLayouts.size) {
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
        // الشريط الوسطي: الصورة الأولى هي الوسطى فعلاً
        val mid = PhotoLibrary.collageCells(12, 5)[0]
        assertTrue(mid[1] > 0.2f && mid[3] < 0.8f && mid[2] - mid[0] > 0.99f)
        // عمود أيمن: الأولى يميناً بكامل الارتفاع
        val right = PhotoLibrary.collageCells(11, 4)[0]
        assertTrue(right[0] > 0.5f && right[3] - right[1] > 0.99f)
    }
}
