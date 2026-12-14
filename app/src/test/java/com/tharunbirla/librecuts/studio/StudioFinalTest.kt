package com.tharunbirla.librecuts.studio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * اختبارات 2.6 «الفحص الشامل الأخير»: سقوف مسارات لم تكن
 * مسقوفة، أسماء وكي فريم وبيتات مصنوعة، مسودة قديمة جداً
 * تُفتح، وأمر تصدير مركب بكل الطبقات معاً.
 */
class StudioFinalTest {

    private fun clip(name: String = "a") = VideoClip(
        uri = "file:///$name.mp4", name = name,
        sourceDurationMs = 6000L, hasAudio = true,
        width = 640, height = 360, fps = 30f
    )

    @Test fun trackCountsAreCappedInNormalize() {
        val p = StudioProject(
            clips = (0 until 600).map { clip("c$it") }
                .toMutableList(),
            audioClips = (0 until 600).map {
                AudioClip(
                    uri = "file:///m$it.mp3",
                    sourceDurationMs = 3000L,
                    startMs = it * 1000L
                )
            }.toMutableList(),
            textItems = (0 until 600).map {
                TextItem(text = "نص $it", startMs = it * 1000L)
            }.toMutableList()
        )
        p.normalize()
        assertEquals(StudioProject.MAX_CLIPS, p.clips.size)
        assertEquals(StudioProject.MAX_AUDIO_CLIPS, p.audioClips.size)
        assertEquals(StudioProject.MAX_TEXT_ITEMS, p.textItems.size)
        // الأقرب زمنياً يبقى لا ذيل القائمة المصنوعة
        assertEquals(0L, p.audioClips.first().startMs)
        assertEquals(0L, p.textItems.first().startMs)
    }

    @Test fun keyframesBeatsAndNamesAreCapped() {
        val audio = AudioClip(
            uri = "file:///m.mp3", name = "م".repeat(500),
            sourceDurationMs = 600_000L,
            keyframes = (0 until 1000).map {
                VolumeKeyframe(offsetMs = it * 500L, volume = 1f)
            }.toMutableList(),
            beatsMs = (0 until 20000).map { it * 25L }
                .toMutableList()
        )
        val text = TextItem(
            text = "عنوان", durationMs = 600_000L,
            keyframes = (0 until 1000).map {
                TextKeyframe(offsetMs = it * 500L)
            }.toMutableList()
        )
        val p = StudioProject(
            name = "مشروع".repeat(100),
            clips = mutableListOf(clip("ط".repeat(500))),
            audioClips = mutableListOf(audio),
            textItems = mutableListOf(text)
        )
        p.normalize()
        assertTrue(p.name.length <= 200)
        assertTrue(p.clips[0].name.length <= 200)
        assertTrue(audio.name.length <= 200)
        assertTrue(
            audio.keyframes.size <=
                StudioProject.MAX_AUDIO_KEYFRAMES
        )
        assertTrue(text.keyframes.size <= StudioProject.MAX_TEXT_KEYFRAMES)
        assertTrue(audio.beatsMs.size <= StudioProject.MAX_BEATS)
        // تخفيض العيّنة يحفظ الطرفين لا يقصّ الذيل
        assertEquals(0L, audio.keyframes.first().offsetMs)
        assertEquals(999L * 500L, audio.keyframes.last().offsetMs)
        assertEquals(0L, text.keyframes.last().offsetMs -
            999L * 500L)
    }

    @Test fun veryOldDraftJsonStillOpens() {
        // مسودة 1.4: لا ترجمة/إطار/حركة/تحسين/انتقال/تراكب حديث
        val json = """
            {"id":"old14","name":"قديم","clips":[
              {"id":"c1","uri":"file:///a.mp4","name":"a",
               "sourceDurationMs":5000,"width":640,"height":360}
            ],"audioClips":[
              {"id":"m1","uri":"file:///m.mp3","name":"موسيقى",
               "sourceDurationMs":4000,"startMs":0,"volume":0.8}
            ],"textItems":[
              {"id":"t1","text":"عنوان","startMs":0,
               "durationMs":2000,"xFrac":0.5,"yFrac":0.8,
               "sizeFrac":0.05,"color":-1}
            ]}
        """.trimIndent()
        val p = DraftStore.fromJson(json)
        assertTrue(p != null)
        p!!
        assertEquals(1, p.clips.size)
        assertEquals(1, p.audioClips.size)
        assertEquals(1, p.textItems.size)
        assertTrue(p.subtitleCues.isEmpty())
        assertTrue(p.durationMs >= 5000L)
        // ذهاب وإياب بلا فقدان
        val again = DraftStore.fromJson(DraftStore.toJson(p))
        assertEquals(1, again!!.clips.size)
        assertEquals("عنوان", again.textItems[0].text)
    }

    @Test fun corruptedDraftJsonIsRejectedNotCrash() {
        assertEquals(null, DraftStore.fromJson("{ليس json"))
        assertEquals(null, DraftStore.fromJson(""))
        val p = DraftStore.fromJson(
            """{"clips":[null,{"uri":""}],"audioClips":[null],
               "textItems":[null],"overlayItems":[null],
               "subtitleCues":[null]}"""
        )
        assertTrue(p != null)
        assertTrue(p!!.clips.isEmpty())
    }

    @Test fun compositeExportCommandHasEveryLayer() {
        val c1 = clip("a").apply {
            color = ColorGrade(presetId = "warm")
            frame = ClipFrame(fit = "fill", bg = "blur")
            motion = ClipMotion(camera = "zoom_in")
            transitionAfter = ClipTransition(
                type = "fade", durationMs = 500L
            )
        }
        val c2 = clip("b")
        val music = AudioClip(
            uri = "file:///music.mp3", name = "موسيقى",
            sourceDurationMs = 11000L, startMs = 0L,
            kind = "music"
        )
        val voice = AudioClip(
            uri = "file:///voice.m4a", name = "تعليق",
            sourceDurationMs = 3000L, startMs = 1000L,
            kind = "voice", duckClip = true
        )
        val text = TextItem(
            text = "عنوان", startMs = 500L, durationMs = 4000L
        )
        val cue = SubtitleCue(
            startMs = 2000L, endMs = 2100L, text = "سطر سريع"
        )
        val overlay = OverlayItem(
            kind = "sticker", stickerId = "heart",
            startMs = 0L, durationMs = 5000L
        )
        val p = StudioProject(
            clips = mutableListOf(c1, c2),
            audioClips = mutableListOf(music, voice),
            textItems = mutableListOf(text),
            overlayItems = mutableListOf(overlay),
            subtitleCues = mutableListOf(cue),
            aspect = "9:16"
        )
        p.normalize()
        // مقطعان 6ث بانتقال متداخل 0.5ث = 11.5ث
        assertEquals(11500L, p.mainDurationMs)
        val args = ExportCommand.build(
            p,
            clipInputs = listOf("/tmp/a.mp4", "/tmp/b.mp4"),
            audioInputs = listOf("/tmp/music.mp3", "/tmp/voice.m4a"),
            outputPath = "/tmp/out.mp4",
            textRenders = listOf(
                ExportCommand.RenderedText(
                    text, "/tmp/text.png", 200, 60, 1f,
                    bakedRotation = true, bakedOpacity = true
                )
            ),
            colorLutPaths = listOf("/tmp/a.cube", null),
            overlayInputs = listOf(
                ExportCommand.OverlayInput(
                    overlay, "/tmp/sticker.png", 200, 200
                )
            ),
            subtitleRenders = listOf(
                ExportCommand.RenderedSubtitle(
                    cue, "/tmp/sub.png", 300, 50, 0, 20
                )
            )
        )
        val joined = args.joinToString(" ")
        assertTrue(joined.contains("lut3d"))
        assertTrue(joined.contains("[vout]"))
        assertTrue(joined.contains("[aout]"))
        // نافذة ترجمة 0.1ث بدقة ملي: 2.0 حتى 2.1
        assertTrue(
            joined.contains("between(t,2.0000,2.1000)") ||
                joined.contains("gte(t,2.0000)") &&
                joined.contains("lt(t,2.1000)")
        )
        // مدة الإخراج الكلية في -t
        val tIdx = args.indexOf("-t")
        assertTrue(tIdx >= 0)
        assertEquals("11.5000", args[tIdx + 1])
    }
}
