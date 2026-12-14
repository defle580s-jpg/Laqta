package com.tharunbirla.librecuts.studio

import com.tharunbirla.librecuts.GeneratedAudio
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 4.6: جولة ثالثة للموسيقى والمؤثرات — 84 عنصراً، 3 مقاطع طويلة جديدة. */
class StudioMusic46Test {

    @Test fun catalogGrewBalancedWithNewItems() {
        val counts = GeneratedAudio.items.groupingBy { it.category }.eachCount()
        assertEquals(25, counts[GeneratedAudio.CAT_TRANSITION])
        assertEquals(24, counts[GeneratedAudio.CAT_TAP])
        assertEquals(25, counts[GeneratedAudio.CAT_ALERT])
        assertEquals(24, counts[GeneratedAudio.CAT_NATURE])
        assertEquals(29, counts[GeneratedAudio.CAT_MOTION])
        assertEquals(29, counts[GeneratedAudio.CAT_MUSIC])
        for (id in listOf(
            "chord_swell", "bass_riser", "glitch_stutter",
            "finger_snap", "stone_clicks", "dice_roll",
            "warning_chirps", "soft_triple_chime", "old_alarm_clock",
            "owl_hoot", "heavy_rain_roof", "desert_wind",
            "brake_squeal", "hammer_nails", "train_whistle",
            "music_eastern_long", "music_celebration", "music_meditation"
        )) assertTrue(id, GeneratedAudio.byId(id) != null)
    }

    @Test fun newLongMusicHonestlyNamedAndLong() {
        for (id in listOf(
            "music_eastern_long", "music_celebration", "music_meditation"
        )) {
            val m = GeneratedAudio.byId(id)!!
            assertTrue(m.name, m.isMusic && m.name.contains("مولّد"))
            assertTrue(m.name, m.seconds in 14.0..24.0)
        }
        val music = GeneratedAudio.items.filter { it.isMusic }
        assertEquals(21, music.count { it.seconds >= 14.0 })
        assertEquals(8, music.count { it.seconds < 14.0 })
    }

    @Test fun keywordSearchFindsNewBySynonym() {
        assertTrue(GeneratedAudio.search("عود", null)
            .any { it.id == "music_eastern_long" })
        assertTrue(GeneratedAudio.search("تأمل", null)
            .any { it.id == "music_meditation" })
        assertTrue(GeneratedAudio.search("قطار", null)
            .any { it.id == "train_whistle" })
        assertTrue(GeneratedAudio.search("منبه", GeneratedAudio.CAT_ALERT)
            .any { it.id == "old_alarm_clock" })
        assertTrue(GeneratedAudio.search("قطار", GeneratedAudio.CAT_NATURE)
            .isEmpty())
    }
}
