package com.tharunbirla.librecuts.studio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * اختبارات تنقّل الواجهة المبسطة (2.0): رجوع يغلق اللوحة ثم
 * التحديد ثم يخرج، خطوات ±ثانية بحدود، ولمس الشريط يحوّل لزمن
 * صحيح ذهاباً وإياباً.
 */
class StudioNavTest {

    @Test fun backClosesPanelFirst() {
        assertEquals(
            StudioNav.BackAction.CLOSE_PANEL,
            StudioNav.backAction(panelOpen = true, selectionKind = "main")
        )
        assertEquals(
            StudioNav.BackAction.CLOSE_PANEL,
            StudioNav.backAction(panelOpen = true, selectionKind = "none")
        )
    }

    @Test fun backClearsSelectionThenExits() {
        assertEquals(
            StudioNav.BackAction.CLEAR_SELECTION,
            StudioNav.backAction(panelOpen = false, selectionKind = "audio")
        )
        assertEquals(
            StudioNav.BackAction.EXIT,
            StudioNav.backAction(panelOpen = false, selectionKind = "none")
        )
    }

    @Test fun stepOneSecondWithinBounds() {
        assertEquals(4000L, StudioNav.stepTarget(5000, -1000, 60000))
        assertEquals(6000L, StudioNav.stepTarget(5000, 1000, 60000))
    }

    @Test fun stepClampsAtStartAndEnd() {
        assertEquals(0L, StudioNav.stepTarget(500, -1000, 60000))
        assertEquals(0L, StudioNav.stepTarget(0, -1000, 60000))
        assertEquals(60000L, StudioNav.stepTarget(59500, 1000, 60000))
        assertEquals(60000L, StudioNav.stepTarget(60000, 1000, 60000))
        assertEquals(0L, StudioNav.stepTarget(5000, 1000, 0))
    }

    @Test fun tapOnStripConvertsToTime() {
        // أصل 36px (12dp × كثافة 3)، مقياس 0.1px/ms، بلا تمرير
        assertEquals(
            0L, StudioNav.timeForX(36f, 36f, 0f, 0.1f, 60000)
        )
        assertEquals(
            10000L, StudioNav.timeForX(1036f, 36f, 0f, 0.1f, 60000)
        )
        // مع تمرير 500px نفس اللمس زمن أبعد
        assertEquals(
            15000L, StudioNav.timeForX(1036f, 36f, 500f, 0.1f, 60000)
        )
    }

    @Test fun tapClampsOutsideStrip() {
        assertEquals(
            0L, StudioNav.timeForX(-500f, 36f, 0f, 0.1f, 60000)
        )
        assertEquals(
            60000L, StudioNav.timeForX(99999f, 36f, 0f, 0.1f, 60000)
        )
        assertEquals(
            0L, StudioNav.timeForX(500f, 36f, 0f, 0f, 60000)
        )
    }

    @Test fun scrubSnapIgnoresPlayheadAndBeats() {
        // نقاط تنقّل الشريط حدود مقاطع فقط: سحب بطيء قرب رأس
        // التشغيل/بيت لا يلصق بهما، وقرب حد مقطع يلصق بالحد
        val boundaries = listOf(0L, 10000L, 20000L)
        assertEquals(10301L, StudioNav.snapTarget(10301, boundaries, 300))
        assertEquals(10000L, StudioNav.snapTarget(10200, boundaries, 300))
        assertEquals(10000L, StudioNav.snapTarget(9800, boundaries, 300))
        assertEquals(5000L, StudioNav.snapTarget(5000, emptyList(), 300))
        assertEquals(5000L, StudioNav.snapTarget(5000, boundaries, -1))
    }

    @Test fun edgePanOnlyAtEdges() {
        assertEquals(0f, StudioNav.edgePanDeltaPx(500f, 1000, 84f, 30f))
        assertEquals(30f, StudioNav.edgePanDeltaPx(950f, 1000, 84f, 30f))
        assertEquals(-30f, StudioNav.edgePanDeltaPx(40f, 1000, 84f, 30f))
        assertEquals(0f, StudioNav.edgePanDeltaPx(40f, 0, 84f, 30f))
    }

    @Test fun muteIsPerClipNotGlobal() {
        // مقطع غير مكتوم بعد مقطع مكتوم: الزر يكتمه هو فقط
        assertEquals(
            StudioNav.MuteAction.MUTE_CLIP,
            StudioNav.muteAction(true, true, false, false, false)
        )
        assertEquals(
            StudioNav.MuteAction.UNMUTE_CLIP,
            StudioNav.muteAction(true, true, false, false, true)
        )
        // كتم عام يحجب الكل ويُرفع أولاً ولو كان المقطع مكتوماً أيضاً
        assertEquals(
            StudioNav.MuteAction.UNMUTE_GLOBAL,
            StudioNav.muteAction(true, true, false, true, true)
        )
        assertEquals(
            StudioNav.MuteAction.NO_AUDIO,
            StudioNav.muteAction(true, false, false, false, false)
        )
        assertEquals(
            StudioNav.MuteAction.NO_CLIP,
            StudioNav.muteAction(false, false, false, false, false)
        )
        assertEquals(
            StudioNav.MuteAction.LOCKED,
            StudioNav.muteAction(true, true, true, false, false)
        )
    }

    @Test fun panelHeightReservesPreviewOnSmallScreen() {
        // شاشة 640: لوحة 290 كانت تسحق المعاينة تحت 150
        assertEquals(248, StudioNav.panelHeightDp(640, 290))
        assertEquals(290, StudioNav.panelHeightDp(800, 290))
        assertEquals(270, StudioNav.panelHeightDp(800, 270))
        // أرضية قابلة للاستعمال ولو ضاقت الشاشة جداً
        assertEquals(180, StudioNav.panelHeightDp(500, 290))
        assertTrue(StudioNav.panelHeightDp(640, 290) + 392 <= 640)
    }

    @Test fun timeAndXRoundTrip() {
        for (ms in listOf(0L, 1L, 999L, 12345L, 60000L)) {
            val x = StudioNav.xForTime(ms, 36f, 500f, 0.07f)
            assertEquals(
                ms, StudioNav.timeForX(x, 36f, 500f, 0.07f, 60000)
            )
        }
    }
}
