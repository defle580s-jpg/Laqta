package com.tharunbirla.librecuts.studio

import com.tharunbirla.librecuts.AudioSort
import com.tharunbirla.librecuts.GeneratedAudio
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 5.2: جولة رابعة للموسيقى والمؤثرات — 102 عنصر، 3 مقاطع طويلة جديدة. */
class StudioMusic52Test {

    @Test fun catalogGrewBalancedWithNewItems() {
        val counts = GeneratedAudio.items.groupingBy { it.category }.eachCount()
        assertEquals(25, counts[GeneratedAudio.CAT_TRANSITION])
        assertEquals(24, counts[GeneratedAudio.CAT_TAP])
        assertEquals(25, counts[GeneratedAudio.CAT_ALERT])
        assertEquals(24, counts[GeneratedAudio.CAT_NATURE])
        assertEquals(29, counts[GeneratedAudio.CAT_MOTION])
        assertEquals(29, counts[GeneratedAudio.CAT_MUSIC])
        for (id in listOf(
            "laser_zap", "portal_cross", "water_ripple",
            "pen_clicks", "water_drop", "key_turn",
            "referee_whistle", "service_bell", "notification_steps",
            "frog_croaks", "leaves_rustle", "seagull_cries",
            "door_slam", "bouncing_ball", "train_pass",
            "music_wedding_eastern", "music_evening_bells", "music_fast_arp"
        )) assertTrue(id, GeneratedAudio.byId(id) != null)
    }

    @Test fun newLongMusicHonestlyNamedAndLong() {
        for (id in listOf(
            "music_wedding_eastern", "music_evening_bells", "music_fast_arp"
        )) {
            val m = GeneratedAudio.byId(id)!!
            assertTrue(m.name, m.isMusic && m.name.contains("مولّد"))
            assertTrue(m.name, m.seconds in 14.0..24.0)
        }
        val music = GeneratedAudio.items.filter { it.isMusic }
        assertEquals(21, music.count { it.seconds >= 14.0 })
        assertEquals(8, music.count { it.seconds < 14.0 })
    }

    @Test fun keywordSearchAndSortStillExact() {
        assertTrue(GeneratedAudio.search("زفاف", null)
            .any { it.id == "music_wedding_eastern" })
        assertTrue(GeneratedAudio.search("نورس", null)
            .any { it.id == "seagull_cries" })
        assertTrue(GeneratedAudio.search("قفل", GeneratedAudio.CAT_TAP)
            .any { it.id == "key_turn" })
        assertTrue(GeneratedAudio.search("قفل", GeneratedAudio.CAT_NATURE)
            .isEmpty())
        // بحث متعدد الكلمات بإملاء متسامح عبر النص الجاهز
        assertTrue(GeneratedAudio.search("جرس خدمه", null)
            .any { it.id == "service_bell" })
        val names = listOf("باء", "ألف", "جيم")
        assertEquals(
            listOf("ألف", "باء", "جيم"),
            GeneratedAudio.sorted(names, AudioSort.NAME, { it }, { 0L })
        )
    }
}
