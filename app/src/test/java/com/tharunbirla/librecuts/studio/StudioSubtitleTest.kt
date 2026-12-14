package com.tharunbirla.librecuts.studio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** اختبارات 2.2: ترجمة SRT/VTT وإزاحة وأنماط وتصدير وتعليق صوتي. */
class StudioSubtitleTest {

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

    @Test fun parseSrtArabicTwoLinesAndTags() {
        val srt = """
            1
            00:00:01,000 --> 00:00:03,500
            مرحباً بالعالم
            سطر ثانٍ

            2
            00:00:04.000 --> 00:00:06.000
            <i>نص</i> &amp; تنسيق
        """.trimIndent()
        val result = SubtitleMath.parse(srt)
        assertEquals(2, result.cues.size)
        assertEquals(0, result.skipped)
        assertEquals(1000L, result.cues[0].startMs)
        assertEquals(3500L, result.cues[0].endMs)
        assertEquals("مرحباً بالعالم\nسطر ثانٍ", result.cues[0].text)
        assertEquals("نص & تنسيق", result.cues[1].text)
    }

    @Test fun parseVttSkipsHeaderNoteStyleAndSettings() {
        val vtt = """
            WEBVTT - عنوان

            NOTE تعليق لا يظهر
            سطر تعليق آخر

            STYLE
            ::cue { color: white }

            cue-1
            00:01.500 --> 00:03.000 align:center line:90%
            أهلاً

            00:00:04.000 --> 00:00:05.250
            بالعالم
        """.trimIndent()
        val result = SubtitleMath.parse(vtt)
        assertEquals(2, result.cues.size)
        assertEquals(1500L, result.cues[0].startMs)
        assertEquals(3000L, result.cues[0].endMs)
        assertEquals("أهلاً", result.cues[0].text)
        assertEquals(5250L, result.cues[1].endMs)
    }

    @Test fun parseBrokenAndOverlappingHonestly() {
        val srt = """
            كتلة بلا توقيت أصلاً

            1
            00:00:02,000 --> 00:00:01,000
            نهاية قبل البداية

            2
            00:00:02,500 --> 00:00:04,000
            متداخل مع السابق

            3
            00:00:05,000 --> 00:00:06,000

            4
            00:00:07,000 --> 00:00:07,050
            قصير جداً
        """.trimIndent()
        val result = SubtitleMath.parse(srt)
        assertEquals(3, result.cues.size)
        assertEquals(2, result.skipped) // بلا توقيت + بلا نص
        assertEquals(1, result.repaired) // معكوس فقط؛ القصير يبقى كما في الملف
        assertEquals(2001L, result.cues[0].endMs)
        // الإصلاح الأقصر لا يبتلع السطر التالي
        assertTrue(result.cues[1].startMs > result.cues[0].endMs)
        // قصير 50ms يبقى 50ms حرفياً بلا تمديد
        assertEquals(
            50L,
            result.cues[2].endMs - result.cues[2].startMs
        )
    }

    @Test fun decodeEncodings() {
        val arabic = "1\n00:00:01,000 --> 00:00:02,000\nمرحباً\n"
        assertEquals(
            "مرحباً",
            SubtitleMath.parse(
                SubtitleMath.decode(arabic.toByteArray(Charsets.UTF_8))
            ).cues[0].text
        )
        val bom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) +
            arabic.toByteArray(Charsets.UTF_8)
        assertEquals(
            "مرحباً",
            SubtitleMath.parse(SubtitleMath.decode(bom)).cues[0].text
        )
        val utf16 = byteArrayOf(0xFF.toByte(), 0xFE.toByte()) +
            arabic.toByteArray(Charsets.UTF_16LE)
        assertEquals(
            "مرحباً",
            SubtitleMath.parse(SubtitleMath.decode(utf16)).cues[0].text
        )
        val cp1256 = arabic.toByteArray(
            java.nio.charset.Charset.forName("windows-1256")
        )
        assertEquals(
            "مرحباً",
            SubtitleMath.parse(SubtitleMath.decode(cp1256)).cues[0].text
        )
    }

    @Test fun shiftAllClampsAndRespectsLock() {
        val a = cue(1000, 3000)
        val b = cue(4000, 6000).apply { locked = true }
        val cues = listOf(a, b)
        assertEquals(500L, SubtitleMath.shiftAll(cues, 500))
        assertEquals(1500L, a.startMs)
        assertEquals(4000L, b.startMs) // المقفل لا يتحرك
        // إزاحة سالبة أكبر من بداية أبكر سطر تُقصّ عند الصفر
        assertEquals(-1500L, SubtitleMath.shiftAll(cues, -5000))
        assertEquals(0L, a.startMs)
        assertEquals(0L, SubtitleMath.shiftAll(cues, -100))
        assertEquals(0L, SubtitleMath.shiftAll(emptyList(), 1000))
    }

    @Test fun lanesStackOverlapsOnly() {
        val a = cue(0, 3000)
        val b = cue(1000, 2000)
        val c = cue(1500, 4000)
        val d = cue(4000, 5000)
        val lanes = SubtitleMath.lanes(listOf(a, b, c, d))
        assertEquals(0, lanes[a.id])
        assertEquals(1, lanes[b.id])
        assertEquals(2, lanes[c.id])
        assertEquals(0, lanes[d.id]) // بعد نهاية a وc
        // سطر واحد فقط عند التداخل: الأحدث بداية (2.3.1)
        val active = SubtitleMath.activeAt(listOf(a, b, c, d), 1600)
        assertEquals(1, active.size)
        assertEquals(c.id, active[0].id)
    }

    @Test fun boxTopPositionsAndLanes() {
        val frameH = 1000f
        val boxH = 100f
        val bottom0 = SubtitleMath.boxTop("bottom", frameH, boxH, 0)
        val bottom1 = SubtitleMath.boxTop("bottom", frameH, boxH, 1)
        assertTrue(bottom1 < bottom0) // الحارة الأعلى فوق
        assertEquals(860f, bottom0, 0.01f)
        val top0 = SubtitleMath.boxTop("top", frameH, boxH, 0)
        val top1 = SubtitleMath.boxTop("top", frameH, boxH, 1)
        assertTrue(top1 > top0)
        assertEquals(40f, top0, 0.01f)
        assertEquals(
            450f, SubtitleMath.boxTop("center", frameH, boxH, 0), 0.01f
        )
        // صندوق أطول من الإطار لا يخرج عنه
        assertEquals(
            0f, SubtitleMath.boxTop("bottom", 100f, 300f, 3), 0.01f
        )
    }

    @Test fun presetsAreIndependentCopies() {
        assertTrue(SubtitleMath.PRESETS.size >= 6)
        val style = SubtitleMath.styleForPreset("bold_yellow")
        assertEquals("bold_yellow", style.presetId)
        style.sizeFrac = 0.09f
        val again = SubtitleMath.styleForPreset("bold_yellow")
        assertTrue(again.sizeFrac != 0.09f)
        assertEquals(
            "classic",
            SubtitleMath.styleForPreset("غير معروف").presetId
        )
        // كل نمط جاهز يمرّ بالتطبيع بلا تغيير موضع/حجم
        for (preset in SubtitleMath.PRESETS) {
            val p = project().apply {
                subtitleStyle = SubtitleMath.styleForPreset(preset.id)
            }
            p.normalize()
            assertEquals(preset.id, p.subtitleStyle!!.presetId)
            assertEquals(preset.style.position, p.subtitleStyle!!.position)
        }
    }

    @Test fun toSrtRoundTrip() {
        val cues = listOf(
            cue(4000, 6000, "ثانٍ"),
            cue(1000, 3500, "أول\nبسطرين"),
            cue(7000, 8000, "  ")
        )
        val srt = SubtitleMath.toSrt(cues)
        assertTrue(srt.startsWith("1\n00:00:01,000 --> 00:00:03,500"))
        assertTrue(srt.contains("2\n00:00:04,000 --> 00:00:06,000"))
        val back = SubtitleMath.parse(srt)
        assertEquals(2, back.cues.size)
        assertEquals("أول\nبسطرين", back.cues[0].text)
        assertEquals(
            "01:02:03,456", SubtitleMath.formatTimestamp(3723456)
        )
        assertEquals(3723456L, SubtitleMath.parseTimestamp("01:02:03,456"))
        assertEquals(62500L, SubtitleMath.parseTimestamp("01:02.500"))
        assertEquals(null, SubtitleMath.parseTimestamp("99:99:99,999"))
    }

    @Test fun cueOpsAndNewCue() {
        val fresh = SubtitleMath.newCueAt(7000, 8000)
        assertEquals(7000L, fresh.startMs)
        assertEquals(8000L, fresh.endMs)
        val tail = SubtitleMath.newCueAt(9000, 8000)
        assertEquals(2000L, tail.durationMs)
        val c = cue(1000, 3000)
        assertTrue(SubtitleMath.moveCue(c, -500))
        assertEquals(0L, c.startMs)
        assertEquals(2000L, c.durationMs)
        assertTrue(SubtitleMath.trimCue(c, 500, 600))
        assertEquals(600L, c.endMs) // مدة 100ms تبقى حرفياً
        c.locked = true
        assertFalse(SubtitleMath.moveCue(c, 0))
        assertFalse(SubtitleMath.trimCue(c, 0, 1000))
        val p = project().apply {
            subtitleCues = mutableListOf(cue(0, 2000, "أ"))
        }
        val copy = SubtitleMath.duplicateCue(p, p.subtitleCues[0].id)
        assertEquals(2000L, copy!!.startMs)
        assertEquals(4000L, copy.endMs)
    }

    @Test fun oldDraftAndCorruptSubtitleNormalize() {
        // مسودة 2.1 بلا حقول الترجمة إطلاقاً
        val oldJson = """
            {"id":"old21","name":"قديم","clips":[
              {"id":"c1","uri":"file:///v.mp4","name":"مقطع",
               "sourceDurationMs":6000,"width":640,"height":360,
               "speed":1.0,"volume":1.0}],
             "audioClips":[],"textItems":[],"overlayItems":[],
             "originalVolume":1.0,"duckAmount":0.6,"aspect":"original"}
        """.trimIndent()
        val old = DraftStore.fromJson(oldJson)!!
        assertTrue(old.subtitleCues.isEmpty())
        assertEquals("classic", old.subtitleStyle!!.presetId)
        assertEquals(6000L, old.durationMs)

        val p = project().apply {
            subtitleCues = mutableListOf(
                SubtitleCue(
                    startMs = -500, endMs = -100,
                    text = "x".repeat(900)
                ),
                SubtitleCue(startMs = 5000, endMs = 4000, text = "ب")
            )
            subtitleStyle = SubtitleStyle(
                presetId = "وهمي", sizeFrac = Float.NaN,
                position = "جانب", bgAlpha = 5f
            )
        }
        p.normalize()
        assertEquals(0L, p.subtitleCues[0].startMs)
        assertTrue(p.subtitleCues[0].endMs > p.subtitleCues[0].startMs)
        assertEquals(500, p.subtitleCues[0].text.length)
        assertEquals("classic", p.subtitleStyle!!.presetId)
        assertEquals("bottom", p.subtitleStyle!!.position)
        assertEquals(1f, p.subtitleStyle!!.bgAlpha, 0.001f)
        // ذهاب وإياب JSON بسطور ونمط وتعليق
        p.subtitleCues[1].locked = true
        p.audioClips.add(
            AudioClip(
                uri = "file:///voice.m4a", name = "تعليق",
                source = "record", sourceDurationMs = 3000,
                kind = "voice", duckClip = true, duckClipAmount = 0.8f
            )
        )
        val back = DraftStore.fromJson(DraftStore.toJson(p))!!
        assertEquals(2, back.subtitleCues.size)
        assertTrue(back.subtitleCues[1].locked)
        assertTrue(back.audioClips[0].isVoice)
        assertTrue(back.audioClips[0].duckClip)
        assertEquals(0.8f, back.audioClips[0].duckClipAmount, 0.001f)
    }

    @Test fun voiceDuckOnlyWhenEnabledAndWinsOverMusic() {
        val voice = AudioClip(
            uri = "file:///voice.m4a", name = "تعليق", source = "record",
            sourceDurationMs = 4000, startMs = 1000, trimEndMs = 4000,
            kind = "voice", duckClip = false, duckClipAmount = 0.8f
        )
        val p = project().apply {
            duckAmount = 0.6f
            audioClips = mutableListOf(voice)
        }
        // تعليق بلا تفعيل خفض: لا يخفض، ولا يخضع لخفض الموسيقى
        assertEquals(1f, AudioMath.duckGainAt(p, 3000), 0.001f)
        assertEquals(null, ExportCommand.duckExpression(p))
        voice.duckClip = true
        assertEquals(0.2f, AudioMath.duckGainAt(p, 3000), 0.001f)
        assertTrue(
            ExportCommand.duckExpression(p)!!.contains("0.8000*min(clip(")
        )
        // موسيقى وتعليق معاً: أكبر خفض يفوز
        p.audioClips.add(
            AudioClip(
                uri = "file:///m.mp3", name = "موسيقى",
                sourceDurationMs = 8000, startMs = 0, trimEndMs = 8000
            )
        )
        assertEquals(0.2f, AudioMath.duckGainAt(p, 3000), 0.001f)
        assertEquals(0.4f, AudioMath.duckGainAt(p, 7000), 0.001f)
        val expr = ExportCommand.duckExpression(p)!!
        assertTrue(expr.contains("max("))
        assertTrue(expr.contains("0.6000*min(clip("))
    }

    @Test fun voiceSplitDuplicateKeepKindAndDuck() {
        val voice = AudioClip(
            uri = "file:///voice.m4a", name = "تعليق", source = "record",
            sourceDurationMs = 6000, startMs = 0, trimEndMs = 6000,
            kind = "voice", duckClip = true, duckClipAmount = 0.75f,
            fadeInMs = 300, fadeOutMs = 400
        )
        val p = project().apply { audioClips = mutableListOf(voice) }
        val right = ProjectOps.splitAudio(p, voice.id, 3000)!!
        assertTrue(right.isVoice)
        assertTrue(right.duckClip)
        assertEquals(0.75f, right.duckClipAmount, 0.001f)
        val copy = ProjectOps.duplicateAudio(p, right.id)!!
        assertTrue(copy.isVoice && copy.duckClip)
        // قص الحواف كالموسيقى
        assertTrue(ProjectOps.trimAudio(p, copy.id, copy.startMs + 500, copy.endMs))
        assertEquals(2500L, copy.durationMs)
    }

    @Test fun exportCommandSubtitlesOverTextAndVoiceDuck() {
        val p = project().apply {
            subtitleCues = mutableListOf(
                cue(1000, 4000, "ترجمة عربية\nبسطرين"),
                cue(2000, 5000, "متداخلة")
            )
            textItems = mutableListOf(
                TextItem(text = "عنوان", startMs = 0, durationMs = 8000)
            )
            audioClips = mutableListOf(
                AudioClip(
                    uri = "file:///m.mp3", name = "موسيقى",
                    sourceDurationMs = 8000, trimEndMs = 8000
                ),
                AudioClip(
                    uri = "file:///voice.m4a", name = "تعليق",
                    source = "record", sourceDurationMs = 3000,
                    startMs = 1000, trimEndMs = 3000,
                    kind = "voice", duckClip = true,
                    duckClipAmount = 0.8f
                )
            )
        }
        val lanes = SubtitleMath.lanes(p.subtitleCues)
        val renders = p.subtitleCues.mapIndexed { i, c ->
            ExportCommand.RenderedSubtitle(
                cue = c, path = "/tmp/sub$i.png",
                pngWidth = 400, pngHeight = 90,
                lane = lanes[c.id] ?: 0, marginPx = 5
            )
        }
        val args = ExportCommand.build(
            p, listOf("/tmp/v.mp4"),
            listOf("/tmp/m.mp3", "/tmp/voice.m4a"),
            "/tmp/out.mp4",
            textRenders = listOf(
                ExportCommand.RenderedText(
                    p.textItems[0], "/tmp/t.png", 300, 60, 1f,
                    bakedRotation = true, bakedOpacity = true
                )
            ),
            subtitleRenders = renders
        )
        val joined = args.joinToString(" ")
        assertTrue(joined.contains("/tmp/sub0.png"))
        assertTrue(joined.contains("/tmp/sub1.png"))
        assertTrue(joined.contains("[sub0]"))
        assertTrue(joined.contains("enable='gte(t,1.0000)*lt(t,4.0000)'"))
        assertTrue(joined.contains("enable='gte(t,2.0000)*lt(t,5.0000)'"))
        // الترجمة بعد النص في سلسلة التركيب وتنتهي vout
        val filter = args[args.indexOf("-filter_complex") + 1]
        assertTrue(filter.indexOf("[txt0]") < filter.indexOf("[sub0]"))
        assertTrue(filter.contains("[vout]"))
        // حارة المتداخلة أعلى من حارة الأولى (y أصغر)
        val y0 = Regex("""\[vtxt]\[sub0]overlay=x='[^']*':y=(-?\d+)""")
            .find(filter)!!.groupValues[1].toInt()
        val y1 = Regex("""\[vsub0]\[sub1]overlay=x='[^']*':y=(-?\d+)""")
            .find(filter)!!.groupValues[1].toInt()
        assertTrue(y1 < y0)
        // خفض التعليق والموسيقى في تعبير الأصلي
        assertTrue(filter.contains("0.8000*min(clip("))
        assertTrue(filter.contains("0.6000*min(clip("))
    }

    @Test fun exportOverlayPlusSubtitleWithoutText() {
        val p = project().apply {
            overlayItems = mutableListOf(
                OverlayItem(
                    kind = "sticker", stickerId = "heart",
                    startMs = 0, durationMs = 8000
                )
            )
            subtitleCues = mutableListOf(cue(1000, 3000, "ترجمة"))
        }
        val args = ExportCommand.build(
            p, listOf("/tmp/v.mp4"), emptyList(), "/tmp/out.mp4",
            overlayInputs = listOf(
                ExportCommand.OverlayInput(
                    p.overlayItems[0], "/tmp/sticker.png", 200, 200
                )
            ),
            subtitleRenders = listOf(
                ExportCommand.RenderedSubtitle(
                    p.subtitleCues[0], "/tmp/sub.png", 400, 90, 0, 5
                )
            )
        )
        val filter = args[args.indexOf("-filter_complex") + 1]
        assertTrue(filter.contains("[vov][sub0]overlay="))
        assertTrue(filter.contains("[vout]"))
    }

    @Test fun exportWithoutSubtitlesUnchangedShape() {
        val p = project()
        val args = ExportCommand.build(
            p, listOf("/tmp/v.mp4"), emptyList(), "/tmp/out.mp4"
        )
        val filter = args[args.indexOf("-filter_complex") + 1]
        assertFalse(filter.contains("[sub"))
        assertTrue(filter.contains("[vout]"))
    }
}
