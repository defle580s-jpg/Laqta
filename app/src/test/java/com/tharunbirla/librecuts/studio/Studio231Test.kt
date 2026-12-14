package com.tharunbirla.librecuts.studio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * اختبارات 2.3.1 المركزة: SRT بأسطر 0.10/0.11ث متتالية
 * بلا تمديد ولا تكديس، وسحب محتوى الخط الزمني تحت رأس
 * ثابت بالمنتصف.
 */
class Studio231Test {

    private fun stamp(ms: Long): String {
        val h = ms / 3600000
        val m = (ms / 60000) % 60
        val s = (ms / 1000) % 60
        val milli = ms % 1000
        return "%02d:%02d:%02d,%03d".format(h, m, s, milli)
    }

    @Test fun srtShortCuesExactNoOverlapNoDrift() {
        // 174 سطراً مصممة على 0.10 و0.11ث بالتناوب متتالية
        val sb = StringBuilder()
        var t = 0L
        val starts = mutableListOf<Long>()
        for (i in 0 until 174) {
            val dur = if (i % 2 == 0) 100L else 110L
            starts += t
            sb.append(i + 1).append('\n')
                .append(stamp(t)).append(" --> ")
                .append(stamp(t + dur)).append('\n')
                .append("سطر ").append(i).append("\n\n")
            t += dur
        }
        val result = SubtitleMath.parse(sb.toString())
        assertEquals(174, result.cues.size)
        assertEquals(0, result.skipped)
        assertEquals(0, result.repaired)
        result.cues.forEachIndexed { i, cue ->
            assertEquals(starts[i], cue.startMs)
            assertEquals(
                if (i % 2 == 0) 100L else 110L, cue.durationMs
            )
            if (i > 0) {
                // لا تراكب: بداية كل سطر = نهاية سابقه حرفياً
                assertEquals(
                    result.cues[i - 1].endMs, cue.startMs
                )
            }
        }
        // السطر الصحيح عند لحظات دقيقة، وواحد فقط
        assertEquals(
            "سطر 0",
            SubtitleMath.activeAt(result.cues, 0L)[0].text
        )
        assertEquals(
            "سطر 0",
            SubtitleMath.activeAt(result.cues, 99L)[0].text
        )
        assertEquals(
            "سطر 1",
            SubtitleMath.activeAt(result.cues, 100L)[0].text
        )
        assertEquals(
            "سطر 1",
            SubtitleMath.activeAt(result.cues, 209L)[0].text
        )
        assertEquals(
            "سطر 2",
            SubtitleMath.activeAt(result.cues, 210L)[0].text
        )
        val lastStart = starts.last()
        assertEquals(
            "سطر 173",
            SubtitleMath.activeAt(result.cues, lastStart + 50)[0].text
        )
        assertTrue(
            SubtitleMath.activeAt(result.cues, t).isEmpty()
        )
        // نوافذ التصدير = توقيتات الملف حرفياً بلا قصّ
        val windows = SubtitleMath.visibleWindows(result.cues)
        assertEquals(174, windows.size)
        windows.forEach { (cue, end) ->
            assertEquals(cue.endMs, end)
        }
        // التطبيع لا يمدّ سطراً قصيراً
        val p = StudioProject(
            clips = mutableListOf(
                VideoClip(
                    uri = "file:///a.mp4", name = "a",
                    sourceDurationMs = t, width = 640,
                    height = 360
                )
            ),
            subtitleCues = result.cues
                .map { it.copy() }.toMutableList()
        )
        p.normalize()
        assertEquals(100L, p.subtitleCues[0].durationMs)
        assertEquals(110L, p.subtitleCues[1].durationMs)
        assertEquals(174, p.subtitleCues.size)
    }

    @Test fun overlappingCuesLatestStartWinsSingle() {
        val cues = listOf(
            SubtitleCue(
                id = "a", startMs = 0L, endMs = 5000L, text = "أول"
            ),
            SubtitleCue(
                id = "b", startMs = 2000L, endMs = 3000L,
                text = "ثانٍ"
            ),
            SubtitleCue(
                id = "c", startMs = 2000L, endMs = 4000L,
                text = "ثالث"
            )
        )
        // عند التداخل الأحدث بداية، وتساوي البداية للأخير
        assertEquals(
            listOf("ثالث"),
            SubtitleMath.activeAt(cues, 2500L).map { it.text }
        )
        assertEquals(
            listOf("أول"),
            SubtitleMath.activeAt(cues, 4500L).map { it.text }
        )
        val windows = SubtitleMath.visibleWindows(cues)
        // ب نافذته فارغة (بدأ مع ج وخسر)، أ مقصوص عند 2000
        assertEquals(2, windows.size)
        assertEquals(2000L, windows[0].second)
        assertEquals("c", windows[1].first.id)
        assertEquals(4000L, windows[1].second)
    }

    @Test fun centerPlayheadAndContentDragMath() {
        // رأس بالمنتصف: زمن الرأس يقع عند نصف العرض تماماً
        val scroll = StudioNav.centerScrollPx(
            playheadMs = 10000L, pxPerMs = 0.05f,
            widthPx = 1000, originPx = 12f
        )
        assertEquals(
            500f,
            StudioNav.xForTime(10000L, 12f, scroll, 0.05f),
            0.001f
        )
        assertEquals(
            10000L,
            StudioNav.timeForX(500f, 12f, scroll, 0.05f, 60000L)
        )
        // سحب المحتوى يميناً 50px عند 0.05px/ms يرجع 1ث
        assertEquals(
            9000L,
            StudioNav.contentDragTargetMs(
                10000L, 50f, 0.05f, 60000L
            )
        )
        // سحب يساراً يتقدم، وبحدود المشروع
        assertEquals(
            11000L,
            StudioNav.contentDragTargetMs(
                10000L, -50f, 0.05f, 60000L
            )
        )
        assertEquals(
            0L,
            StudioNav.contentDragTargetMs(
                500L, 5000f, 0.05f, 60000L
            )
        )
        assertEquals(
            60000L,
            StudioNav.contentDragTargetMs(
                59500L, -5000f, 0.05f, 60000L
            )
        )
    }
}
