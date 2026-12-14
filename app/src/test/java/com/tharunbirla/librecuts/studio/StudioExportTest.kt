package com.tharunbirla.librecuts.studio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * اختبارات تصدير 2.0: دقة وإطارات بسقف المصدر ونسبة المشروع،
 * جودة CRF/معدل بت، حجم تقديري، أوامر فيديو وصوت فقط وغلاف.
 */
class StudioExportTest {

    private fun clip(
        w: Int = 1920, h: Int = 1080, fps: Float = 30f,
        durationMs: Long = 60000L, image: Boolean = false
    ) = VideoClip(
        uri = "file:///a.mp4", name = "a",
        sourceDurationMs = durationMs, isImage = image,
        hasAudio = !image, width = w, height = h, fps = fps
    )

    private fun project(vararg clips: VideoClip): StudioProject {
        val p = StudioProject(clips = clips.toMutableList())
        p.normalize()
        return p
    }

    @Test fun resolutionFollowsProjectAspect() {
        val p = project(clip(1080, 1920))
        val r = ExportMath.resolve(
            p, ExportSettings(resolution = "720")
        )
        assertEquals(720, r.width)
        assertEquals(1280, r.height)
        val land = ExportMath.resolve(
            project(clip()), ExportSettings(resolution = "480")
        )
        assertEquals(854, land.width)
        assertEquals(480, land.height)
    }

    @Test fun resolutionCappedAtSourceNoUpscale() {
        val p = project(clip(1280, 720))
        val r = ExportMath.resolve(
            p, ExportSettings(resolution = "2160")
        )
        assertEquals(1280, r.width)
        assertEquals(720, r.height)
        assertTrue(r.resolutionCapped)
        assertEquals(720, r.sourceShortSide)
        val orig = ExportMath.resolve(p, ExportSettings())
        assertFalse(orig.resolutionCapped)
        assertEquals(1280, orig.width)
    }

    @Test fun fpsCappedAtSource() {
        val p = project(clip(fps = 30f))
        val r = ExportMath.resolve(p, ExportSettings(fpsChoice = 60))
        assertEquals(30, r.fps)
        assertTrue(r.fpsCapped)
        assertTrue(r.fpsKnown)
        val lower = ExportMath.resolve(p, ExportSettings(fpsChoice = 24))
        assertEquals(24, lower.fps)
        assertFalse(lower.fpsCapped)
        val original = ExportMath.resolve(p, ExportSettings())
        assertEquals(30, original.fps)
    }

    @Test fun fpsOriginalFromFastestClipAndUnknownDeclared() {
        val p = project(clip(fps = 24f), clip(fps = 59.94f))
        assertEquals(60, ExportMath.resolve(p, ExportSettings()).fps)
        val unknown = project(clip(fps = 0f))
        val r = ExportMath.resolve(unknown, ExportSettings(fpsChoice = 60))
        assertEquals(30, r.fps)
        assertFalse(r.fpsKnown)
        // صور فقط: حركة النص/التراكب حقيقية حتى 60
        val images = project(clip(image = true))
        assertEquals(
            60,
            ExportMath.resolve(images, ExportSettings(fpsChoice = 60)).fps
        )
    }

    @Test fun qualityPresetsAndManual() {
        val p = project(clip())
        assertEquals(
            18, ExportMath.resolve(p, ExportSettings(quality = "high")).crf
        )
        assertEquals(
            23,
            ExportMath.resolve(p, ExportSettings(quality = "medium")).crf
        )
        val low = ExportMath.resolve(p, ExportSettings(quality = "low"))
        assertEquals(28, low.crf)
        assertEquals(96, low.audioBitrateKbps)
        val manualCrf = ExportMath.resolve(
            p, ExportSettings(quality = "manual", crf = 15)
        )
        assertEquals(15, manualCrf.crf)
        assertEquals(0, manualCrf.videoBitrateKbps)
        val manualRate = ExportMath.resolve(
            p,
            ExportSettings(
                quality = "manual", manualUseBitrate = true,
                videoBitrateKbps = 5000
            )
        )
        assertEquals(-1, manualRate.crf)
        assertEquals(5000, manualRate.videoBitrateKbps)
    }

    @Test fun estimateBitrateAndAudioExactish() {
        val p = project(clip(durationMs = 60000))
        // فيديو 8000 + صوت 192 kbps لمدة 60ث
        val est = ExportMath.estimateBytes(
            p,
            ExportSettings(
                quality = "manual", manualUseBitrate = true,
                videoBitrateKbps = 8000
            )
        )
        val expected = (8192.0 * 1000 / 8 * 60 * 1.02 + 8192).toLong()
        assertEquals(expected, est)
        // صوت فقط 192kbps دقيقة ≈ 1.44MB
        val audio = ExportMath.estimateBytes(
            p,
            ExportSettings(mode = "audio", audioBitrateKbps = 192)
        )
        assertTrue(audio in 1_400_000..1_500_000)
    }

    @Test fun estimateCrfGrowsWithQualityAndResolution() {
        val p = project(clip(durationMs = 60000))
        val high = ExportMath.estimateBytes(
            p, ExportSettings(quality = "high")
        )
        val low = ExportMath.estimateBytes(
            p, ExportSettings(quality = "low")
        )
        val small = ExportMath.estimateBytes(
            p, ExportSettings(quality = "high", resolution = "480")
        )
        assertTrue(high > low)
        assertTrue(high > small)
        // 1080p30 عالي دقيقة: مرتبة عشرات الميغابايت لا مئات
        assertTrue(high in 30_000_000..150_000_000)
    }

    @Test fun sanitizeAndCoverClamp() {
        assertEquals(
            "فيديو_جديد",
            ExportMath.sanitizeFileName("فيديو/جديد.mp4", "Laqta")
        )
        assertEquals(
            "Laqta", ExportMath.sanitizeFileName("  .mp4 ", "Laqta")
        )
        val p = project(clip(durationMs = 10000))
        assertEquals(9900L, ExportMath.clampCoverMs(p, 999999))
        assertEquals(0L, ExportMath.clampCoverMs(p, -5))
    }

    @Test fun videoCommandUsesSettingsEverywhere() {
        val p = project(clip(fps = 60f, durationMs = 10000))
        val args = ExportCommand.build(
            p, listOf("a.mp4"), emptyList(), "out.mp4",
            settings = ExportSettings(
                resolution = "720", fpsChoice = 60, quality = "low"
            )
        )
        val joined = args.joinToString(" ")
        assertTrue(joined.contains("scale=1280:720"))
        assertTrue(joined.contains("fps=60"))
        assertFalse(joined.contains("fps=30"))
        assertTrue(args.contains("-crf"))
        assertEquals("28", args[args.indexOf("-crf") + 1])
        assertEquals("60", args[args.indexOf("-r") + 1])
        assertEquals("96k", args[args.indexOf("-b:a") + 1])
    }

    @Test fun manualBitrateCommand() {
        val p = project(clip(durationMs = 10000))
        val args = ExportCommand.build(
            p, listOf("a.mp4"), emptyList(), "out.mp4",
            settings = ExportSettings(
                quality = "manual", manualUseBitrate = true,
                videoBitrateKbps = 4000
            )
        )
        assertFalse(args.contains("-crf"))
        assertEquals("4000k", args[args.indexOf("-b:v") + 1])
        assertTrue(args.contains("-maxrate"))
    }

    @Test fun audioOnlyCommands() {
        val p = project(clip(durationMs = 10000))
        p.audioClips.add(
            AudioClip(
                uri = "file:///m.mp3", name = "m",
                sourceDurationMs = 10000, startMs = 0
            )
        )
        p.normalize()
        val m4a = ExportCommand.buildAudioOnly(
            p, listOf("a.mp4"), listOf("m.mp3"), emptyList(),
            "out.m4a", ExportSettings(mode = "audio", audioFormat = "m4a")
        )
        assertTrue(m4a.contains("aac"))
        assertTrue(m4a.contains("-vn"))
        assertFalse(m4a.joinToString(" ").contains("[vout]"))
        assertTrue(m4a.joinToString(" ").contains("amix"))
        val mp3 = ExportCommand.buildAudioOnly(
            p, listOf("a.mp4"), listOf("m.mp3"), emptyList(),
            "out.mp3",
            ExportSettings(
                mode = "audio", audioFormat = "mp3",
                audioBitrateKbps = 128
            )
        )
        assertTrue(mp3.contains("libmp3lame"))
        assertEquals("128k", mp3[mp3.indexOf("-b:a") + 1])
        assertFalse(mp3.contains("+faststart"))
    }

    @Test fun coverCommands() {
        val extract = ExportCommand.buildCoverExtract("v.mp4", 2500, "c.jpg")
        assertEquals("2.5000", extract[extract.indexOf("-ss") + 1])
        assertTrue(extract.contains("-frames:v"))
        val embed = ExportCommand.buildCoverEmbed("v.mp4", "c.jpg", "o.mp4")
        assertTrue(embed.contains("attached_pic"))
        assertTrue(embed.contains("copy"))
    }

    @Test fun settingsNormalizedRejectsGarbage() {
        val s = ExportSettings(
            mode = "x", resolution = "9999", fpsChoice = 17,
            quality = "ultra", crf = 99, audioFormat = "wav",
            audioBitrateKbps = 9999
        ).normalized()
        assertEquals("video", s.mode)
        assertEquals("original", s.resolution)
        assertEquals(0, s.fpsChoice)
        assertEquals("high", s.quality)
        assertEquals(35, s.crf)
        assertEquals("m4a", s.audioFormat)
        assertEquals(320, s.audioBitrateKbps)
    }
}
