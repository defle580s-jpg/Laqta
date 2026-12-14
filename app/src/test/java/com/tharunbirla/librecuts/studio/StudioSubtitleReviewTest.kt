package com.tharunbirla.librecuts.studio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** اختبارات مراجعة مستقلة قاسية 2.2: عيوب وُجدت وأُصلحت. */
class StudioSubtitleReviewTest {

    private fun project() = StudioProject(
        clips = mutableListOf(
            VideoClip(
                uri = "file:///v.mp4", sourceDurationMs = 8000,
                hasAudio = true, width = 640, height = 360
            )
        )
    )

    private fun cue(start: Long, end: Long, text: String = "سطر") =
        SubtitleCue(startMs = start, endMs = end, text = text)

    @Test fun duckExpressionThreeClipsNestedMax() {
        // max(a,b,c) في FFmpeg ثنائية فقط: ثلاث كتل خافضة
        // كانت تنهار بالتصدير كله
        val p = project().apply {
            audioClips = mutableListOf(
                AudioClip(
                    uri = "file:///m.mp3", sourceDurationMs = 8000,
                    trimEndMs = 8000
                ),
                AudioClip(
                    uri = "file:///v1.m4a", source = "record",
                    sourceDurationMs = 3000, startMs = 1000,
                    trimEndMs = 3000, kind = "voice",
                    duckClip = true, duckClipAmount = 0.8f
                ),
                AudioClip(
                    uri = "file:///v2.m4a", source = "record",
                    sourceDurationMs = 3000, startMs = 5000,
                    trimEndMs = 3000, kind = "voice",
                    duckClip = true, duckClipAmount = 0.7f
                )
            )
        }
        val expr = ExportCommand.duckExpression(p)!!
        assertTrue(expr.contains("max(max("))
        assertFalse(Regex("""max\([^()]*,[^()]*,[^()]*\)""").containsMatchIn(expr))
    }

    @Test fun parseHeaderGluedAndEncodings() {
        // WEBVTT ملتصقة بأول سطر بلا سطر فارغ
        val vtt = "WEBVTT\nKind: captions\n00:01.000 --> 00:02.000\nأهلاً\n"
        val r = SubtitleMath.parse(vtt)
        assertEquals(1, r.cues.size)
        assertEquals("أهلاً", r.cues[0].text)
        assertEquals(0, r.skipped)
        // دقائق تتجاوز 59 في صيغة mm:ss
        assertEquals(75 * 60_000L, SubtitleMath.parseTimestamp("75:00.000"))
        val long = SubtitleMath.parse(
            "1\n75:00.000 --> 75:02.000\nطويل\n"
        )
        assertEquals(1, long.cues.size)
        // UTF-16 بلا علامة وUTF-32 بعلامة
        val arabic = "1\n00:00:01,000 --> 00:00:02,000\nمرحباً\n"
        assertEquals(
            "مرحباً",
            SubtitleMath.parse(
                SubtitleMath.decode(arabic.toByteArray(Charsets.UTF_16LE))
            ).cues[0].text
        )
        assertEquals(
            "مرحباً",
            SubtitleMath.parse(
                SubtitleMath.decode(arabic.toByteArray(Charsets.UTF_16BE))
            ).cues[0].text
        )
        val utf32 = byteArrayOf(0xFF.toByte(), 0xFE.toByte(), 0, 0) +
            arabic.toByteArray(java.nio.charset.Charset.forName("UTF-32LE"))
        assertEquals(
            "مرحباً",
            SubtitleMath.parse(SubtitleMath.decode(utf32)).cues[0].text
        )
    }

    @Test fun cleanTextKeepsMathAndDecodesEntities() {
        assertEquals(
            "5 < 6 و 7 > 4",
            SubtitleMath.cleanText("5 < 6 و 7 > 4")
        )
        assertEquals(
            "أول\nثانٍ",
            SubtitleMath.cleanText("أول<br>ثانٍ")
        )
        assertEquals(
            "أول\nثانٍ",
            SubtitleMath.cleanText("أول\\Nثانٍ")
        )
        // كيان رقمي عربي &#1575; = ا
        assertEquals("ا", SubtitleMath.cleanText("&#1575;"))
        assertEquals("ا", SubtitleMath.cleanText("&#x627;"))
        assertEquals(
            "نص",
            SubtitleMath.cleanText("<v محمد>نص</v>")
        )
    }

    @Test fun srtRoundTripBlankLineInsideCue() {
        val cues = listOf(cue(1000, 3000, "أول\n\nثانٍ بعد فراغ"))
        val back = SubtitleMath.parse(SubtitleMath.toSrt(cues))
        assertEquals(1, back.cues.size)
        assertEquals("أول\nثانٍ بعد فراغ", back.cues[0].text)
    }

    @Test fun trimLeftEdgeDoesNotPushEndAndSetTimesRejects() {
        val c = cue(1000, 3000)
        // سحب اليسرى بعد اليمنى: البداية تقف عند النهاية-الحد
        assertTrue(SubtitleMath.trimCue(c, 9000, 3000))
        assertEquals(3000L, c.endMs)
        assertEquals(3000L - SubtitleMath.MIN_CUE_MS, c.startMs)
        // تعيين نهاية قبل بداية يُرفض ولا يغيّر شيئاً
        val d = cue(1000, 3000)
        assertFalse(SubtitleMath.setTimes(d, 5000, 4000))
        assertEquals(1000L, d.startMs)
        assertEquals(3000L, d.endMs)
        assertTrue(SubtitleMath.setTimes(d, 5000, 5100))
        assertEquals(5100L, d.endMs) // 100ms حرفياً بلا تمديد
    }

    @Test fun shiftAndOpsRespectTimelineCeiling() {
        val a = cue(3_598_000, 3_600_000)
        // إزاحة موجبة تتوقف عند سقف الخط لا تتكدس بعده
        val applied = SubtitleMath.shiftAll(listOf(a), 60_000)
        assertEquals(
            SubtitleMath.MAX_CUE_END_MS - 3_600_000L, applied
        )
        assertEquals(SubtitleMath.MAX_CUE_END_MS, a.endMs)
        assertEquals(0L, SubtitleMath.shiftAll(listOf(a), 1000))
        // تكرار عند السقف يُرفض بدل نسخة مقصوصة المدة
        val p = project().apply {
            subtitleCues = mutableListOf(cue(3_599_000, 3_600_000))
        }
        assertNull(
            SubtitleMath.duplicateCue(p, p.subtitleCues[0].id)
        )
        // سطر جديد عند السقف يبقى داخله
        val fresh = SubtitleMath.newCueAt(9_999_999, 9_999_999)
        assertTrue(fresh.endMs <= SubtitleMath.MAX_CUE_END_MS)
        assertTrue(fresh.durationMs >= SubtitleMath.MIN_CUE_MS)
        // نقل لبعيد يحفظ المدة داخل السقف
        val m = cue(0, 2000)
        assertTrue(SubtitleMath.moveCue(m, 9_999_999))
        assertEquals(2000L, m.durationMs)
        assertTrue(m.endMs <= SubtitleMath.MAX_CUE_END_MS)
    }

    @Test fun stackedOffsetUnequalHeights() {
        // سطر طويل (3 أسطر، ارتفاع 90) في حارة 0 وقصير (30)
        // في حارة 1: إزاحة القصير ارتفاع الطويل+فجوة لا
        // ارتفاعه هو، فلا يغطيه
        val tall = cue(0, 4000, "طويل")
        val short = cue(1000, 3000, "قصير")
        val cues = listOf(tall, short)
        val lanes = SubtitleMath.lanes(cues)
        assertEquals(0, lanes[tall.id])
        assertEquals(1, lanes[short.id])
        val heights = mapOf(tall.id to 90f, short.id to 30f)
        val offset = SubtitleMath.stackedOffset(
            short, cues, lanes, heights, gap = 12f
        )
        assertEquals(102f, offset, 0.01f)
        val topShort = SubtitleMath.boxTop(
            "bottom", 1000f, 30f, 1, offset
        )
        val topTall = SubtitleMath.boxTop("bottom", 1000f, 90f, 0, 0f)
        // أسفل القصير فوق أعلى الطويل بفجوة
        assertEquals(topTall - 12f, topShort + 30f, 0.01f)
        // سطر لا يتداخل زمنياً لا يفرض إزاحة
        val later = cue(5000, 6000, "لاحق")
        val cues2 = listOf(tall, short, later)
        val lanes2 = SubtitleMath.lanes(cues2)
        assertEquals(
            0f,
            SubtitleMath.stackedOffset(
                later, cues2, lanes2, heights, 12f
            ),
            0.01f
        )
    }

    @Test fun lanesThousandOverlappingValid() {
        val cues = (0 until 1000).map { cue(0, 10_000, "س$it") }
        val lanes = SubtitleMath.lanes(cues)
        assertEquals(1000, lanes.size)
        assertEquals(1000, lanes.values.toSet().size)
        // متسلسلة بلا تداخل: كلها حارة صفر
        val seq = (0 until 1000).map {
            cue(it * 1000L, it * 1000L + 900, "س$it")
        }
        assertTrue(SubtitleMath.lanes(seq).values.all { it == 0 })
        // فارغة تُستبعد افتراضياً وتُشمل عند الطلب (مسار زمني)
        val blank = cue(0, 5000, "")
        assertFalse(SubtitleMath.lanes(listOf(blank)).containsKey(blank.id))
        assertTrue(
            SubtitleMath.lanes(listOf(blank), includeBlank = true)
                .containsKey(blank.id)
        )
    }

    @Test fun normalizeCraftedVoiceAndSubtitleCap() {
        val p = project().apply {
            audioClips = mutableListOf(
                AudioClip(
                    uri = "file:///v.m4a", source = "record",
                    sourceDurationMs = 3000, trimEndMs = 3_600_000,
                    kind = "voice", duckClip = true
                )
            )
            // فوق السقف: سالب/ضخم لا يسبقان الصالح
            subtitleCues = (0 until 1005).map {
                cue(it * 1000L, it * 1000L + 500, "س$it")
            }.toMutableList()
            subtitleCues.add(0, cue(9_999_999, 9_999_999 + 500, "ضخم"))
        }
        p.normalize()
        // نهاية قص بعد المصدر تعود لنهاية المصدر لا ساعة صمت
        assertEquals(3000L, p.audioClips[0].durationMs)
        assertEquals(1000, p.subtitleCues.size)
        assertTrue(p.subtitleCues.none { it.text == "ضخم" })
        // قص نص لا يشطر زوجاً بديلاً
        val emoji = "a".repeat(499) + "😀"
        val taken = SubtitleMath.safeTake(emoji, 500)
        assertEquals(499, taken.length)
    }

    @Test fun exportSubtitleOffsetYUsesStackedHeights() {
        val p = project().apply {
            subtitleCues = mutableListOf(
                cue(0, 4000, "طويل"),
                cue(1000, 3000, "قصير")
            )
        }
        val lanes = SubtitleMath.lanes(p.subtitleCues)
        val renders = listOf(
            ExportCommand.RenderedSubtitle(
                p.subtitleCues[0], "/tmp/a.png", 400, 100, 0, 5, 0f
            ),
            ExportCommand.RenderedSubtitle(
                p.subtitleCues[1], "/tmp/b.png", 400, 40, 1, 5, 102f
            )
        )
        assertEquals(1, lanes[p.subtitleCues[1].id])
        val args = ExportCommand.build(
            p, listOf("/tmp/v.mp4"), emptyList(), "/tmp/out.mp4",
            subtitleRenders = renders
        )
        val filter = args[args.indexOf("-filter_complex") + 1]
        val y0 = Regex("""\[sub0]overlay=x='[^']*':y=(-?\d+)""")
            .find(filter)!!.groupValues[1].toInt()
        val y1 = Regex("""\[sub1]overlay=x='[^']*':y=(-?\d+)""")
            .find(filter)!!.groupValues[1].toInt()
        // صندوقا PNG: الطويل 100 والقصير 40؛ أسفل القصير
        // (y1+40) فوق أعلى الطويل (y0) تقريباً بفجوة الإزاحة
        assertTrue(y1 + 40 <= y0)
    }
}
