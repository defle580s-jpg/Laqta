package com.tharunbirla.librecuts.studio

import com.tharunbirla.librecuts.GeneratedAudio
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 7.0: جولة سابعة للموسيقى والمؤثرات — 156 عنصراً، 3 مقاطع طويلة بمقامات جديدة. */
class StudioMusic70Test {

    @Test fun catalogGrewBalancedWithNewItems() {
        val counts = GeneratedAudio.items.groupingBy { it.category }.eachCount()
        assertEquals(25, counts[GeneratedAudio.CAT_TRANSITION])
        assertEquals(24, counts[GeneratedAudio.CAT_TAP])
        assertEquals(25, counts[GeneratedAudio.CAT_ALERT])
        assertEquals(24, counts[GeneratedAudio.CAT_NATURE])
        assertEquals(29, counts[GeneratedAudio.CAT_MOTION])
        assertEquals(29, counts[GeneratedAudio.CAT_MUSIC])
        assertEquals(156, GeneratedAudio.items.size)
        assertEquals(counts, GeneratedAudio.CATEGORY_COUNTS)
        for (id in listOf(
            "spring_boing", "radio_tuning", "reverse_cymbal",
            "triangle_ding", "bubble_wrap", "keys_jangle",
            "kettle_whistle", "music_box_alert", "school_bell",
            "crows_distant", "pebble_waves", "ice_crackle",
            "tennis_rally", "fireworks_launch", "vacuum_pass",
            "music_whole_tone_dream", "music_blues_groove",
            "music_hungarian_dance"
        )) assertTrue(id, GeneratedAudio.byId(id) != null)
    }

    @Test fun newLongMusicHonestlyNamedAndLong() {
        for (id in listOf(
            "music_whole_tone_dream", "music_blues_groove",
            "music_hungarian_dance"
        )) {
            val m = GeneratedAudio.byId(id)!!
            assertTrue(m.name, m.isMusic && m.name.contains("مولّد"))
            assertTrue(m.name, m.seconds in 14.0..24.0)
        }
        val music = GeneratedAudio.items.filter { it.isMusic }
        assertEquals(21, music.count { it.seconds >= 14.0 })
        assertEquals(8, music.count { it.seconds < 14.0 })
    }

    @Test fun keywordSearchFindsNewItems() {
        assertTrue(GeneratedAudio.search("نابض كرتوني", null)
            .any { it.id == "spring_boing" })
        assertTrue(GeneratedAudio.search("غلايه", GeneratedAudio.CAT_ALERT)
            .any { it.id == "kettle_whistle" })
        assertTrue(GeneratedAudio.search("غلاية", GeneratedAudio.CAT_NATURE)
            .isEmpty())
        assertTrue(GeneratedAudio.search("بلوز طويل", null)
            .any { it.id == "music_blues_groove" })
        assertTrue(GeneratedAudio.search("ألعاب نارية", null)
            .any { it.id == "fireworks_launch" })
        assertTrue(GeneratedAudio.search("جليد", null)
            .any { it.id == "ice_crackle" })
    }
}
