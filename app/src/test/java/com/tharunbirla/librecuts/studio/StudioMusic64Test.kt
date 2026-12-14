package com.tharunbirla.librecuts.studio

import com.tharunbirla.librecuts.GeneratedAudio
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 6.4: جولة سادسة للموسيقى والمؤثرات — 138 عنصراً، 3 مقاطع طويلة بمقامات جديدة. */
class StudioMusic64Test {

    @Test fun catalogGrewBalancedWithNewItems() {
        val counts = GeneratedAudio.items.groupingBy { it.category }.eachCount()
        assertEquals(25, counts[GeneratedAudio.CAT_TRANSITION])
        assertEquals(24, counts[GeneratedAudio.CAT_TAP])
        assertEquals(25, counts[GeneratedAudio.CAT_ALERT])
        assertEquals(24, counts[GeneratedAudio.CAT_NATURE])
        assertEquals(29, counts[GeneratedAudio.CAT_MOTION])
        assertEquals(29, counts[GeneratedAudio.CAT_MUSIC])
        assertEquals(counts, GeneratedAudio.CATEGORY_COUNTS)
        for (id in listOf(
            "vinyl_scratch", "harp_gliss", "pulse_accel",
            "tambourine_shake", "typewriter_keys", "domino_fall",
            "washer_done", "phone_vibrate", "crossing_bell",
            "cicadas_summer", "woodpecker_knocks", "wire_wind_hum",
            "sliding_door", "bowling_strike", "hand_saw_wood",
            "music_mixolydian_road", "music_melodic_night",
            "music_hijazkar_dance"
        )) assertTrue(id, GeneratedAudio.byId(id) != null)
    }

    @Test fun newLongMusicHonestlyNamedAndLong() {
        for (id in listOf(
            "music_mixolydian_road", "music_melodic_night",
            "music_hijazkar_dance"
        )) {
            val m = GeneratedAudio.byId(id)!!
            assertTrue(m.name, m.isMusic && m.name.contains("مولّد"))
            assertTrue(m.name, m.seconds in 14.0..24.0)
        }
        val music = GeneratedAudio.items.filter { it.isMusic }
        assertEquals(21, music.count { it.seconds >= 14.0 })
        assertEquals(8, music.count { it.seconds < 14.0 })
    }

    @Test fun keywordSearchAndWordMatching() {
        assertTrue(GeneratedAudio.search("دومينو", null)
            .any { it.id == "domino_fall" })
        assertTrue(GeneratedAudio.search("غساله", GeneratedAudio.CAT_ALERT)
            .any { it.id == "washer_done" })
        assertTrue(GeneratedAudio.search("غسالة", GeneratedAudio.CAT_NATURE)
            .isEmpty())
        assertTrue(GeneratedAudio.search("حجاز كار طويل", null)
            .any { it.id == "music_hijazkar_dance" })
        assertTrue(GeneratedAudio.search("بولينغ", null)
            .any { it.id == "bowling_strike" })
        // كلمات الاستعلام تُطبّع مرة وتطابق نصاً مطبّعاً جاهزاً (6.4)
        val words = GeneratedAudio.queryWords("أغنيةٌ هادئة")
        assertEquals(listOf("اغنيه", "هاديه"), words)
        assertTrue(
            GeneratedAudio.matchesWords(
                GeneratedAudio.normalizeArabic("أغنية هادئة للمساء"), words
            )
        )
        assertTrue(
            !GeneratedAudio.matchesWords(
                GeneratedAudio.normalizeArabic("أغنية صاخبة"), words
            )
        )
        assertTrue(GeneratedAudio.matchesWords("أي نص", emptyList()))
    }
}
