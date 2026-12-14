package com.tharunbirla.librecuts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.sqrt

/** اختبارات 4.3: كولاج أعمق ومكتبات صور أكبر بلا شبه مكرر. */
class PhotoLibrary43Test {

    @Test fun collageLayouts26CoverWithoutOverlap() {
        assertEquals(26, PhotoLibrary.collageLayouts.size)
        assertEquals(
            listOf("شبكة", "أفقي", "عمودي", "كبيرة + صغار", "فسيفساء"),
            PhotoLibrary.collageLayouts.take(5).map { it.name }
        )
        assertEquals(26, PhotoLibrary.collageLayouts.map { it.name }.toSet().size)
        PhotoLibrary.collageLayouts.forEach { assertTrue(it.desc.isNotBlank()) }
        for (layout in PhotoLibrary.collageLayouts.indices) {
            for (count in 2..6) {
                val cells = PhotoLibrary.collageCells(layout, count)
                assertEquals("layout=$layout count=$count", count, cells.size)
                var area = 0f
                for (c in cells) {
                    assertTrue(c[0] >= -0.001f && c[1] >= -0.001f)
                    assertTrue(c[2] <= 1.001f && c[3] <= 1.001f)
                    assertTrue(c[2] > c[0] && c[3] > c[1])
                    area += (c[2] - c[0]) * (c[3] - c[1])
                }
                assertTrue(
                    "تغطية ناقصة layout=$layout count=$count area=$area",
                    abs(area - 1f) < 0.002f
                )
                for (i in cells.indices) for (j in i + 1 until cells.size) {
                    val a = cells[i]; val b = cells[j]
                    val ox = minOf(a[2], b[2]) - maxOf(a[0], b[0])
                    val oy = minOf(a[3], b[3]) - maxOf(a[1], b[1])
                    assertTrue(
                        "تداخل layout=$layout count=$count $i/$j",
                        ox <= 0.001f || oy <= 0.001f
                    )
                }
            }
        }
    }

    @Test fun collageLayoutsDistinctAtFivePhotos() {
        // بصمة خلايا مرتبة: لا تخطيطين شبه متماثلين عند 5 صور
        val prints = PhotoLibrary.collageLayouts.indices.map { layout ->
            PhotoLibrary.collageCells(layout, 5)
                .sortedWith(compareBy({ it[1] }, { it[0] }))
                .flatMap { it.toList() }
        }
        var minDist = Double.MAX_VALUE
        var minPair = ""
        for (i in prints.indices) for (j in i + 1 until prints.size) {
            var sum = 0.0
            for (k in prints[i].indices) {
                val d = (prints[i][k] - prints[j][k]).toDouble()
                sum += d * d
            }
            val rms = sqrt(sum / prints[i].size)
            if (rms < minDist) {
                minDist = rms
                minPair = "${PhotoLibrary.collageLayouts[i].name}/" +
                    PhotoLibrary.collageLayouts[j].name
            }
        }
        assertTrue("شبه مكرر $minPair بمسافة $minDist", minDist > 0.03)
    }

    @Test fun collageBackgrounds56OldPaletteFirst() {
        val bgs = PhotoLibrary.collageBackgrounds
        assertEquals(56, bgs.size)
        assertEquals(56, bgs.map { it.name }.toSet().size)
        // الاثنا عشر القدامى أولاً بنفس الألوان، الأبيض افتراضياً
        assertEquals("أبيض", bgs[0].name)
        assertEquals(0xFFFFFFFF.toInt(), bgs[0].colorA)
        assertEquals(0xFFF97316.toInt(), bgs[2].colorA)
        assertTrue(bgs.take(12).all {
            it.kind == PhotoLibrary.CollageBgKind.SOLID && it.colorA == it.colorB
        })
        assertEquals(24, bgs.count { it.kind == PhotoLibrary.CollageBgKind.GRADIENT })
        assertEquals(20, bgs.count {
            it.kind != PhotoLibrary.CollageBgKind.SOLID &&
                it.kind != PhotoLibrary.CollageBgKind.GRADIENT
        })
        // كل خلفية تركيبة مختلفة فعلاً
        assertEquals(56, bgs.map { Triple(it.kind, it.colorA, it.colorB) }.toSet().size)
        bgs.filter { it.kind != PhotoLibrary.CollageBgKind.SOLID }.forEach {
            assertTrue("لونان متماثلان: ${it.name}", it.colorA != it.colorB)
        }
    }

    @Test fun photoLibrariesGrewBalancedAndSearchable() {
        // فلاتر 110: تصنيفات متوازنة والجديد قابل للبحث المتسامح
        val counts = PhotoLibrary.FILTER_CATEGORIES.map { cat ->
            PhotoLibrary.filters.count { it.category == cat }
        }
        assertEquals(listOf(13, 17, 15, 16, 15, 17, 17), counts)
        assertEquals(
            listOf("نيون"),
            PhotoLibrary.search(PhotoLibrary.filters, "نيون", null,
                { it.name }, { it.category }, { it.desc }).map { it.name }
        )
        // إطارات 49 وملصقات 84 وأنماط 60
        assertEquals(
            listOf(14, 13, 10, 12),
            PhotoLibrary.FRAME_CATEGORIES.map { cat ->
                PhotoLibrary.frames.count { it.category == cat }
            }
        )
        assertEquals(
            listOf(18, 23, 18, 25),
            PhotoLibrary.STICKER_CATEGORIES.map { cat ->
                PhotoLibrary.stickers.count { it.category == cat }
            }
        )
        assertEquals(
            listOf("مظله"),
            PhotoLibrary.search(PhotoLibrary.stickers, "مظله", null,
                { it.name }, { it.category }).map { it.name.replace("ة", "ه") }
        )
        assertEquals(
            1,
            PhotoLibrary.search(PhotoLibrary.frames, "موجي", null,
                { it.name }, { it.category }, { it.desc }).size
        )
        assertEquals(
            1,
            PhotoLibrary.search(PhotoLibrary.textStyles, "ليموني", null,
                { it.name }, { it.category }).size
        )
    }
}
