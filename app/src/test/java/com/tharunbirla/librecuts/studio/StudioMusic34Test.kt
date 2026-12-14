package com.tharunbirla.librecuts.studio

import com.tharunbirla.librecuts.AudioSort
import com.tharunbirla.librecuts.GeneratedAudio
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.sqrt

/** 3.4: مكتبة موسيقى ومؤثرات مولّدة أكبر — كتالوج صادق وكل عنصر يُسمع فعلاً. */
class StudioMusic34Test {

    @Test fun catalogIsLargeCategorizedAndHonestlyNamed() {
        val items = GeneratedAudio.items
        assertEquals(156, items.size)
        assertEquals(156, items.map { it.id }.toSet().size)
        assertEquals(156, items.map { it.name }.toSet().size)
        assertEquals(
            GeneratedAudio.categories.toSet(),
            items.map { it.category }.toSet()
        )
        for (cat in GeneratedAudio.categories) {
            assertTrue(cat, items.count { it.category == cat } >= 9)
        }
        val music = items.filter { it.isMusic }
        assertEquals(29, music.size)
        for (m in music) {
            // لا ادعاء أغانٍ جاهزة: التسمية نفسها تقول مولّد، ومدة مقطع حقيقية
            assertTrue(m.name, m.name.contains("مولّد"))
            assertTrue(m.name, m.seconds in 7.0..24.0)
            assertEquals(GeneratedAudio.CAT_MUSIC, m.category)
        }
        for (item in items) {
            assertTrue(item.name, item.seconds in 0.1..24.0)
            assertTrue(item.source in setOf("effect", "generated_music"))
        }
        // مؤثرات ما قبل 3.4 باقية بأسمائها حتى تُعاد نسخها المحفوظة
        val names = items.map { it.name }.toSet()
        for (old in listOf(
            "صفير صاعد", "صفير هابط", "نقرة", "فرقعة", "جرس تنبيه",
            "طبلة عميقة", "تصفيق", "نغمة نجاح صاعدة", "عدّ تنازلي", "نبض قلب"
        )) assertTrue(old, old in names)
    }

    @Test fun everyItemActuallySoundsWithoutClipping() {
        // تركيب فعلي بمعدل أخفض للسرعة، بنفس صيغ الإنتاج
        for (item in GeneratedAudio.items) {
            val samples = GeneratedAudio.renderSamples(item, 8000)
            assertEquals(
                item.name,
                (item.seconds * 8000).toInt(), samples.size
            )
            var peak = 0.0
            var sumSq = 0.0
            var clipped = 0
            for (s in samples) {
                val v = s / 32767.0
                peak = maxOf(peak, abs(v))
                sumSq += v * v
                if (abs(v) > 0.98) clipped++
            }
            val rms = sqrt(sumSq / samples.size)
            assertTrue("${item.name} peak=$peak", peak > 0.25)
            assertTrue("${item.name} rms=$rms", rms > 0.03)
            assertTrue(
                "${item.name} clipped=$clipped/${samples.size}",
                clipped < samples.size / 100
            )
        }
    }

    @Test fun noNearDuplicatesByEnvelopeFingerprint() {
        // بصمة غلاف من 24 خانة RMS؛ شبه المكرر يرتبط بقوة بأخيه
        fun fingerprint(id: String): DoubleArray {
            val item = GeneratedAudio.byId(id)!!
            // معدل أعلى هنا حتى لا تتنكر العملات المعدنية كضوضاء تصفيق
            val samples = GeneratedAudio.renderSamples(item, 22050)
            // غلاف + معدل عبور صفر (يميز صفيراً صاعداً من هابط بنفس الغلاف)
            val bins = DoubleArray(48)
            for (b in 0 until 24) {
                val from = b * samples.size / 24
                val to = (b + 1) * samples.size / 24
                var sumSq = 0.0
                var crossings = 0
                for (i in from until to) {
                    val v = samples[i] / 32767.0
                    sumSq += v * v
                    if (i > from && (samples[i] >= 0) != (samples[i - 1] >= 0)) {
                        crossings++
                    }
                }
                bins[b] = sqrt(sumSq / maxOf(1, to - from))
                bins[24 + b] = crossings.toDouble() / maxOf(1, to - from) * 3.0
            }
            return bins
        }
        val prints = GeneratedAudio.items.map { it.id to fingerprint(it.id) }
        for (a in prints.indices) {
            for (b in a + 1 until prints.size) {
                val (idA, fa) = prints[a]
                val (idB, fb) = prints[b]
                val itemA = GeneratedAudio.byId(idA)!!
                val itemB = GeneratedAudio.byId(idB)!!
                // مدة مختلفة جداً ليست تكراراً مهما تشابه الغلاف
                if (abs(itemA.seconds - itemB.seconds) > 0.35) continue
                // ارتباط بيرسون (متمركز) لا جيب تمام: البصمات الموجبة
                // المسطحة تتشابه جيبياً دائماً ولو اختلف الصوت
                val ma = fa.average(); val mb = fb.average()
                var dot = 0.0; var na = 0.0; var nb = 0.0
                for (k in fa.indices) {
                    dot += (fa[k] - ma) * (fb[k] - mb)
                    na += (fa[k] - ma) * (fa[k] - ma)
                    nb += (fb[k] - mb) * (fb[k] - mb)
                }
                val corr = dot / (sqrt(na) * sqrt(nb) + 1e-12)
                assertTrue("$idA ~ $idB corr=$corr", corr < 0.93)
            }
        }
    }

    @Test fun arabicSearchAndCategoryFilter() {
        // ة/ه وهمزات وتشكيل لا تكسر البحث
        assertTrue(GeneratedAudio.search("نغمه نجاح", null)
            .any { it.id == "success" })
        assertTrue(GeneratedAudio.search("إيقاع", null)
            .any { it.id == "music_cheerful" })
        assertTrue(GeneratedAudio.search("مطر", GeneratedAudio.CAT_NATURE)
            .any { it.id == "rain" })
        assertTrue(GeneratedAudio.search("مطر", GeneratedAudio.CAT_ALERT)
            .isEmpty())
        assertEquals(
            GeneratedAudio.items.count { it.category == GeneratedAudio.CAT_MUSIC },
            GeneratedAudio.search("", GeneratedAudio.CAT_MUSIC).size
        )
        assertTrue(GeneratedAudio.matches("نغمة نجاح صاعدة", "تنبيه", "نغمه"))
        assertTrue(!GeneratedAudio.matches("نغمة نجاح", "تنبيه", "مطر"))
    }

    @Test fun sortingByNameAndDuration() {
        val data = listOf(
            Triple("باء", 3000L, 0), Triple("ألف", 1000L, 1),
            Triple("جيم", 2000L, 2)
        )
        assertEquals(
            listOf(0, 1, 2),
            GeneratedAudio.sorted(data, AudioSort.DEFAULT, { it.first }, { it.second })
                .map { it.third }
        )
        assertEquals(
            listOf(1, 0, 2),
            GeneratedAudio.sorted(data, AudioSort.NAME, { it.first }, { it.second })
                .map { it.third }
        )
        assertEquals(
            listOf(1, 2, 0),
            GeneratedAudio.sorted(data, AudioSort.SHORTEST, { it.first }, { it.second })
                .map { it.third }
        )
        assertEquals(
            listOf(0, 2, 1),
            GeneratedAudio.sorted(data, AudioSort.LONGEST, { it.first }, { it.second })
                .map { it.third }
        )
    }
}
