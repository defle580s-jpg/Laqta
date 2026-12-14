package com.tharunbirla.librecuts.studio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 3.2: مشفّر الأجهزة من «المزيد» صار يصل لأمر التصدير فعلاً. */
class StudioMore32Test {

    private fun project(): StudioProject {
        val p = StudioProject(
            clips = mutableListOf(
                VideoClip(
                    uri = "file:///a.mp4", name = "a",
                    sourceDurationMs = 10000, hasAudio = true,
                    width = 1280, height = 720, fps = 30f
                )
            )
        )
        p.normalize()
        return p
    }

    @Test fun hardwareEncoderUsesExplicitBitrateNotCrf() {
        val args = ExportCommand.build(
            project(), listOf("a.mp4"), emptyList(), "out.mp4",
            videoEncoder = "h264_mediacodec",
            settings = ExportSettings(quality = "high")
        )
        assertEquals(
            "h264_mediacodec", args[args.indexOf("-c:v") + 1]
        )
        assertFalse(args.contains("-crf"))
        assertFalse(args.contains("-preset"))
        val kbps = args[args.indexOf("-b:v") + 1]
            .removeSuffix("k").toInt()
        assertTrue(kbps in 2000..20000)
    }

    @Test fun hardwareEncoderHonorsManualBitrate() {
        val args = ExportCommand.build(
            project(), listOf("a.mp4"), emptyList(), "out.mp4",
            videoEncoder = "h264_mediacodec",
            settings = ExportSettings(
                quality = "manual", manualUseBitrate = true,
                videoBitrateKbps = 4000
            )
        )
        assertEquals("4000k", args[args.indexOf("-b:v") + 1])
    }

    @Test fun softwareEncoderUnchanged() {
        val args = ExportCommand.build(
            project(), listOf("a.mp4"), emptyList(), "out.mp4",
            settings = ExportSettings(quality = "high")
        )
        assertEquals("libx264", args[args.indexOf("-c:v") + 1])
        assertTrue(args.contains("-crf"))
    }
}
