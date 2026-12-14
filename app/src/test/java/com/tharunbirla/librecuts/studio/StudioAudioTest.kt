package com.tharunbirla.librecuts.studio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StudioAudioTest {

    private fun music(
        start: Long = 1000, duration: Long = 4000, volume: Float = 1f
    ) = AudioClip(
        uri = "file:///music.mp3", name = "أغنية",
        sourceDurationMs = 10000, startMs = start,
        trimStartMs = 0, trimEndMs = duration, volume = volume
    )

    private fun projectWith(clip: AudioClip) = StudioProject(
        clips = mutableListOf(
            VideoClip(uri = "file:///v.mp4", sourceDurationMs = 6000, hasAudio = true,
                width = 640, height = 360)
        ),
        audioClips = mutableListOf(clip)
    )

    @Test fun fadeIsSmoothAndBounded() {
        assertEquals(0f, AudioMath.fadeGain(0, 4000, 1000, 1000), 0.001f)
        assertEquals(1f, AudioMath.fadeGain(2000, 4000, 1000, 1000), 0.001f)
        assertEquals(0f, AudioMath.fadeGain(4000, 4000, 1000, 1000), 0.001f)
        val mid = AudioMath.fadeGain(500, 4000, 1000, 0)
        assertEquals(0.7071f, mid, 0.001f) // sin(pi/4) = afade qsin
        // رتيب التزايد
        var prev = -1f
        for (t in 0..1000 step 100) {
            val g = AudioMath.fadeGain(t.toLong(), 4000, 1000, 0)
            assertTrue(g >= prev)
            prev = g
        }
    }

    @Test fun keyframeInterpolation() {
        val kfs = listOf(VolumeKeyframe(0, 0.5f), VolumeKeyframe(2000, 1.5f))
        assertEquals(0.5f, AudioMath.keyframeVolume(kfs, 0, 1f), 0.001f)
        assertEquals(1.0f, AudioMath.keyframeVolume(kfs, 1000, 1f), 0.001f)
        assertEquals(1.5f, AudioMath.keyframeVolume(kfs, 2000, 1f), 0.001f)
        assertEquals(1.5f, AudioMath.keyframeVolume(kfs, 9000, 1f), 0.001f)
        assertEquals(0.8f, AudioMath.keyframeVolume(emptyList(), 100, 0.8f), 0.001f)
    }

    @Test fun audioGainCombinesVolumeFadeMute() {
        val clip = music(volume = 2f).apply { fadeInMs = 1000 }
        assertEquals(0f, AudioMath.audioGainAt(clip, 500), 0.001f) // قبل الكتلة
        assertEquals(2f, AudioMath.audioGainAt(clip, 3000), 0.001f)
        clip.muted = true
        assertEquals(0f, AudioMath.audioGainAt(clip, 3000), 0.001f)
    }

    @Test fun duckingLowersOriginalUnderMusic() {
        val clip = music(start = 1000, duration = 4000)
        val project = projectWith(clip).apply { duckAmount = 0.6f }
        assertEquals(1f, AudioMath.duckGainAt(project, 0), 0.001f)
        assertEquals(0.4f, AudioMath.duckGainAt(project, 3000), 0.001f)
        assertEquals(1f, AudioMath.duckGainAt(project, 6000), 0.001f)
        // منحدر ناعم عند الحافة
        val edge = AudioMath.duckGainAt(project, 1000)
        assertTrue(edge in 0.39f..1f)
        clip.muted = true
        assertEquals(1f, AudioMath.duckGainAt(project, 3000), 0.001f)
    }

    @Test fun splitDistributesKeyframesAndFades() {
        val clip = music().apply {
            fadeInMs = 500; fadeOutMs = 700
            keyframes = mutableListOf(
                VolumeKeyframe(0, 0.5f), VolumeKeyframe(3000, 1.5f)
            )
            beatsMs = mutableListOf(500, 2500)
        }
        val project = projectWith(clip)
        val right = ProjectOps.splitAudio(project, clip.id, 3000) // إزاحة 2000
        assertNotNull(right)
        assertEquals(2, project.audioClips.size)
        assertEquals(2000L, clip.durationMs)
        assertEquals(2000L, right!!.durationMs)
        assertEquals(3000L, right.startMs)
        assertEquals(500L, clip.fadeInMs)
        assertEquals(0L, clip.fadeOutMs)
        assertEquals(0L, right.fadeInMs)
        assertEquals(700L, right.fadeOutMs)
        // نقطة عند القطع بقيمة مستوفاة 0.5 + (1.0)*(2000/3000)=1.1667
        assertEquals(1.1667f, clip.keyframes.last().volume, 0.01f)
        assertEquals(1.1667f, right.keyframes.first().volume, 0.01f)
        assertEquals(listOf(500L), clip.beatsMs)
        assertEquals(listOf(500L), right.beatsMs)
        // تقسيم عند الحافة يفشل
        assertEquals(null, ProjectOps.splitAudio(project, clip.id, 1050))
    }

    @Test fun duplicatePlacesAfterEnd() {
        val clip = music()
        val project = projectWith(clip)
        val copy = ProjectOps.duplicateAudio(project, clip.id)
        assertNotNull(copy)
        assertEquals(clip.endMs, copy!!.startMs)
        assertEquals(2, project.audioClips.size)
    }

    @Test fun deleteRangeMiddleClosesGap() {
        val clip = music() // 1000..5000
        val project = projectWith(clip)
        assertTrue(ProjectOps.deleteAudioRange(project, clip.id, 2000, 4000))
        assertEquals(2, project.audioClips.size)
        val sorted = project.audioClips.sortedBy { it.startMs }
        assertEquals(1000L, sorted[0].startMs)
        assertEquals(1000L, sorted[0].durationMs)
        assertEquals(2000L, sorted[1].startMs) // التصق ببداية الحذف
        assertEquals(1000L, sorted[1].durationMs)
        assertEquals(3000L, sorted[1].trimStartMs) // مصدره بعد الجزء المحذوف
    }

    @Test fun deleteRangeFromStart() {
        val clip = music()
        val project = projectWith(clip)
        assertTrue(ProjectOps.deleteAudioRange(project, clip.id, 1000, 3000))
        assertEquals(1, project.audioClips.size)
        val remaining = project.audioClips[0]
        assertEquals(1000L, remaining.startMs)
        assertEquals(2000L, remaining.durationMs)
        assertEquals(2000L, remaining.trimStartMs)
    }

    @Test fun trimAudioRespectsSourceBounds() {
        val clip = music().apply { trimStartMs = 2000; trimEndMs = 6000 }
        // الكتلة 1000..5000، المصدر 2000..6000 من 10000
        val project = projectWith(clip)
        assertTrue(ProjectOps.trimAudio(project, clip.id, 0, 5000))
        assertEquals(0L, clip.startMs)
        assertEquals(1000L, clip.trimStartMs)
        assertTrue(ProjectOps.trimAudio(project, clip.id, 0, 99999))
        assertEquals(10000L, clip.trimStartMs + clip.durationMs)
        // لا يمكن تجاوز بداية الخط الزمني (0) ولو بقي رأس مصدر غير مستخدم
        assertTrue(ProjectOps.trimAudio(project, clip.id, -5000, clip.endMs))
        assertEquals(0L, clip.startMs)
        assertEquals(1000L, clip.trimStartMs)
        // وبعد إزاحة الكتلة يميناً يمكن مدّها يساراً حتى بداية المصدر فقط
        clip.startMs = 3000
        assertTrue(ProjectOps.trimAudio(project, clip.id, 0, clip.endMs))
        assertEquals(2000L, clip.startMs)
        assertEquals(0L, clip.trimStartMs)
    }

    @Test fun exportCommandContainsFullMix() {
        val clip = music().apply {
            fadeInMs = 1000; fadeOutMs = 1000; denoise = true
            keyframes = mutableListOf(
                VolumeKeyframe(0, 0.5f), VolumeKeyframe(2000, 1.5f)
            )
        }
        val project = projectWith(clip).apply {
            duckAmount = 0.6f; denoiseOriginal = true
        }
        val args = ExportCommand.build(
            project, listOf("/tmp/v.mp4"), listOf("/tmp/m.mp3"), "/tmp/out.mp4"
        )
        val joined = args.joinToString(" ")
        assertTrue(joined.contains("afade=t=in"))
        assertTrue(joined.contains("afade=t=out"))
        assertTrue(joined.contains("curve=qsin"))
        assertTrue(joined.contains("afftdn=nr=12"))
        assertTrue(joined.contains("adelay=1000|1000"))
        assertTrue(joined.contains("amix=inputs=2"))
        assertTrue(joined.contains("normalize=0"))
        assertTrue(joined.contains("44100"))
        assertTrue(joined.contains("clip((t-")) // ducking
        assertTrue(joined.contains("if(lt(t,2.0000)")) // كي فريم
        assertTrue(args.contains("-ac") && args.contains("2"))
    }

    @Test fun exportCommandNoMusicStillHasOriginal() {
        val project = projectWith(music()).apply { audioClips.clear() }
        val args = ExportCommand.build(
            project, listOf("/tmp/v.mp4"), emptyList(), "/tmp/out.mp4"
        )
        val joined = args.joinToString(" ")
        assertFalse(joined.contains("amix"))
        assertTrue(joined.contains("[orig]alimiter"))
    }

    @Test fun projectDurationAndLocate() {
        val project = projectWith(music(start = 5000, duration = 4000))
        assertEquals(9000L, project.durationMs)
        assertEquals(0 to 3000L, project.locateMain(3000))
        assertEquals(0 to 6000L, project.locateMain(99999))
    }

    @Test fun formatTimeLatin() {
        assertEquals("0:00.0", AudioMath.formatTime(0))
        assertEquals("1:05.3", AudioMath.formatTime(65300))
    }
}
