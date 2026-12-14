package com.tharunbirla.librecuts.studio

import com.tharunbirla.librecuts.GeneratedAudio
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 5.8: جولة خامسة للموسيقى والمؤثرات — 120 عنصراً، 3 مقاطع طويلة بمقامات جديدة. */
class StudioMusic58Test {

    @Test fun catalogGrewBalancedWithNewItems() {
        val counts = GeneratedAudio.items.groupingBy { it.category }.eachCount()
        assertEquals(25, counts[GeneratedAudio.CAT_TRANSITION])
        assertEquals(24, counts[GeneratedAudio.CAT_TAP])
        assertEquals(25, counts[GeneratedAudio.CAT_ALERT])
        assertEquals(24, counts[GeneratedAudio.CAT_NATURE])
        assertEquals(29, counts[GeneratedAudio.CAT_MOTION])
        assertEquals(29, counts[GeneratedAudio.CAT_MUSIC])
        // العدّ المحفوظ يطابق الكتالوج فعلاً (شرائح الورقة تقرأه)
        assertEquals(counts, GeneratedAudio.CATEGORY_COUNTS)
        for (id in listOf(
            "tom_fill", "bubble_rise", "tape_rewind",
            "cork_pop", "mouse_clicks", "chalk_taps",
            "microwave_beeps", "elevator_ding", "monitor_beeps",
            "bee_buzz", "wind_chimes", "cave_drips",
            "cash_register", "skateboard_roll", "helicopter_pass",
            "music_kurd_evening", "music_lydian_bright", "music_blues_light"
        )) assertTrue(id, GeneratedAudio.byId(id) != null)
        assertTrue(GeneratedAudio.byId("no_such_item") == null)
    }

    @Test fun newLongMusicHonestlyNamedAndLong() {
        for (id in listOf(
            "music_kurd_evening", "music_lydian_bright", "music_blues_light"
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
        assertTrue(GeneratedAudio.search("نحله", null)
            .any { it.id == "bee_buzz" })
        assertTrue(GeneratedAudio.search("مصعد", GeneratedAudio.CAT_ALERT)
            .any { it.id == "elevator_ding" })
        assertTrue(GeneratedAudio.search("مصعد", GeneratedAudio.CAT_NATURE)
            .isEmpty())
        assertTrue(GeneratedAudio.search("بلوز طويل", null)
            .any { it.id == "music_blues_light" })
        assertTrue(GeneratedAudio.search("كاسيت", null)
            .any { it.id == "tape_rewind" })
    }
}
