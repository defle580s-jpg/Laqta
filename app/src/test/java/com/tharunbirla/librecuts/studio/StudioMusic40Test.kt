package com.tharunbirla.librecuts.studio

import com.tharunbirla.librecuts.GeneratedAudio
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 4.0: جولة ثانية للموسيقى والمؤثرات — 66 عنصراً ومقاطع أطول أغنى. */
class StudioMusic40Test {

    @Test fun catalogGrewWithExactCategoryCounts() {
        val counts = GeneratedAudio.items.groupingBy { it.category }.eachCount()
        assertEquals(25, counts[GeneratedAudio.CAT_TRANSITION])
        assertEquals(24, counts[GeneratedAudio.CAT_TAP])
        assertEquals(25, counts[GeneratedAudio.CAT_ALERT])
        assertEquals(24, counts[GeneratedAudio.CAT_NATURE])
        assertEquals(29, counts[GeneratedAudio.CAT_MOTION])
        assertEquals(29, counts[GeneratedAudio.CAT_MUSIC])
        // الجديد كله موجود بمعرفاته
        for (id in listOf(
            "paper_flip", "reverse_swoosh", "sparkle_rise", "glass_tap",
            "switch_toggle", "message_chime", "two_tone_alarm", "waterfall",
            "crickets", "stream", "camera_shutter", "zipper", "bike_bell",
            "splash", "drum_roll", "music_piano_calm", "music_lofi",
            "music_cinematic", "music_folk", "music_travel", "music_focus"
        )) assertTrue(id, GeneratedAudio.byId(id) != null)
    }

    @Test fun longMusicIsLongerAndHonestlyNamed() {
        val music = GeneratedAudio.items.filter { it.isMusic }
        val long = music.filter { it.seconds >= 14.0 }
        assertEquals(21, long.size)
        for (m in long) {
            assertTrue(m.name, m.name.contains("مولّد"))
            assertTrue(m.name, m.seconds in 14.0..24.0)
        }
        // القديم القصير باقٍ كما هو (نسخه المحفوظة تُعاد بلا تكرار)
        assertEquals(8, music.count { it.seconds < 14.0 })
    }

    @Test fun keywordSearchFindsBySynonym() {
        // مرادفات لا تظهر في الاسم نفسه
        assertTrue(GeneratedAudio.search("استرخاء", null)
            .any { it.id == "music_lofi" })
        assertTrue(GeneratedAudio.search("دراسة", null)
            .any { it.id == "music_focus" })
        assertTrue(GeneratedAudio.search("كاميرا", null)
            .any { it.id == "camera_shutter" })
        assertTrue(GeneratedAudio.search("صفحة", null)
            .any { it.id == "paper_flip" })
        assertTrue(GeneratedAudio.search("استرخاء", GeneratedAudio.CAT_NATURE)
            .isEmpty())
    }
}
