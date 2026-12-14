package com.tharunbirla.librecuts.studio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * اختبارات 2.5: قوالب جاهزة وشخصية (تطبيق/التقاط/حراسة)،
 * ونسخ/تسمية/عزل المسودات.
 */
class StudioTemplateTest {

    private fun clip(
        name: String = "a", durationMs: Long = 8000L,
        image: Boolean = false, locked: Boolean = false
    ) = VideoClip(
        uri = "file:///$name.mp4", name = name,
        sourceDurationMs = durationMs, isImage = image,
        hasAudio = !image, width = 640, height = 360, fps = 30f,
        locked = locked
    )

    private fun project(vararg clips: VideoClip): StudioProject {
        val p = StudioProject(clips = clips.toMutableList())
        p.normalize()
        return p
    }

    @Test
    fun builtinsAreHonestAndValid() {
        val all = TemplateMath.builtins()
        assertEquals(5, all.size)
        assertEquals(
            listOf(
                "قصة عمودية", "إعلان منتج", "عنوان سينمائي",
                "ترجمة سفلية", "عرض صور"
            ),
            all.map { it.name }
        )
        all.forEach { t ->
            assertFalse(t.personal)
            assertTrue(t.desc.isNotBlank())
            // لا تسميات مضللة
            assertFalse(t.name.contains("AI"))
            assertFalse(t.desc.contains("ذكاء"))
            // كل معرفات الأسلوب معروفة للنظام
            t.aspect?.let { a ->
                assertTrue(FrameMath.ASPECTS.any { it.id == a })
            }
            t.filterId?.let { f ->
                assertTrue(
                    f == "none" || ColorMath.PRESETS.any { it.id == f }
                )
            }
            t.transitionType?.let { tr ->
                assertTrue(tr == "none" || TransitionMath.isKnownType(tr))
            }
            t.camera?.let { c ->
                assertTrue(MotionMath.CAMERAS.any { it.id == c })
            }
        }
    }

    @Test
    fun applyStoryToUserClips() {
        val p = project(clip("a"), clip("b"), clip("c"))
        p.textItems.add(TextItem(text = "قديم", startMs = 0L))
        val story = TemplateMath.builtins()[0]
        val result = TemplateMath.applyTo(story, p)
        assertEquals("9:16", p.aspect)
        assertEquals(3, result.clipsStyled)
        assertEquals(2, result.transitionsSet)
        assertEquals(3, result.textsAdded)
        p.clips.forEach { c ->
            assertEquals("vivid", c.color?.presetId)
            assertEquals(0.7f, c.color!!.presetStrength, 0.001f)
            assertEquals("fill", c.frame?.fit)
            assertEquals("blur", c.frame?.bg)
            assertEquals("zoom_in", c.motion?.camera)
        }
        assertEquals("slide_up", p.clips[0].transitionAfter?.type)
        assertEquals(400L, p.clips[0].transitionAfter?.durationMs)
        assertNull(p.clips[2].transitionAfter)
        // النص القديم استُبدل بنصوص القالب النائبة
        assertEquals(
            listOf("عنوانك هنا", "اكتب وصفاً قصيراً", "تابع للمزيد"),
            p.textItems.map { it.text }
        )
        // نص النهاية قبل نهاية المشروع (24ث - تداخل 0.8 = 23.2)
        val endText = p.textItems.last()
        assertEquals(
            p.mainDurationMs - 2500L, endText.startMs
        )
    }

    @Test
    fun applyToEmptyProjectUsesNominalTiming() {
        val p = StudioProject(name = "جديد")
        val product = TemplateMath.builtins()[1]
        val result = TemplateMath.applyTo(product, p)
        assertEquals("4:5", p.aspect)
        assertEquals(0, result.clipsStyled)
        assertEquals(3, result.textsAdded)
        // نهاية اسمية 15ث: نداء أخير عند 12.5ث
        assertEquals(12_500L, p.textItems.last().startMs)
    }

    @Test
    fun lockedClipsAndTextsSurviveTemplate() {
        val lockedClip = clip("a", locked = true)
        lockedClip.color = ColorGrade(presetId = "mono")
        val p = project(lockedClip, clip("b"))
        p.textItems.add(
            TextItem(text = "مقفل", startMs = 0L, locked = true)
        )
        val result = TemplateMath.applyTo(
            TemplateMath.builtins()[2], p
        )
        assertEquals(1, result.lockedSkipped)
        assertEquals("mono", p.clips[0].color?.presetId)
        assertNull(p.clips[0].transitionAfter)
        assertEquals("cinematic", p.clips[1].color?.presetId)
        assertTrue(p.textItems.any { it.text == "مقفل" && it.locked })
    }

    @Test
    fun slideshowSetsImageDurationOnly() {
        val img = clip("i", durationMs = 9000L, image = true)
        val vid = clip("v", durationMs = 9000L)
        val p = project(img, vid)
        TemplateMath.applyTo(TemplateMath.builtins()[4], p)
        assertEquals(3000L, p.clips[0].durationMs)
        assertEquals(9000L, p.clips[1].durationMs)
        assertEquals("1:1", p.aspect)
    }

    @Test
    fun subtitleTemplateSetsStyleWithoutTouchingFilter() {
        val c = clip("a")
        c.color = ColorGrade(presetId = "warm", presetStrength = 0.5f)
        val p = project(c)
        TemplateMath.applyTo(TemplateMath.builtins()[3], p)
        // filterId=null: فلتر المستخدم يبقى
        assertEquals("warm", p.clips[0].color?.presetId)
        assertEquals("16:9", p.aspect)
        assertEquals("bottom", p.subtitleStyle?.position)
        assertEquals(0.055f, p.subtitleStyle!!.sizeFrac, 0.001f)
        assertEquals("none", p.clips[0].motion?.camera ?: "none")
    }

    @Test
    fun captureThenApplyRoundTrip() {
        val c1 = clip("a")
        c1.color = ColorGrade(presetId = "drama", presetStrength = 0.6f)
        c1.frame = ClipFrame(fit = "fill", bg = "gradient")
        c1.motion = ClipMotion(
            camera = "pan_left", cameraStrength = 0.3f,
            effect = "grain", effectStrength = 0.4f
        )
        c1.transitionAfter = ClipTransition("wipe_left", 700L, false)
        val source = project(c1, clip("b"))
        source.aspect = "3:4"
        source.name = "مشروعي"
        source.textItems.add(
            TextItem(
                text = "عنواني", startMs = 1000L, durationMs = 2000L,
                yFrac = 0.2f, sizeFrac = 0.06f, animIn = "zoom"
            )
        )
        source.subtitleStyle = SubtitleStyle(
            sizeFrac = 0.07f, position = "top"
        )
        val template = TemplateMath.capture(source, "أسلوبي", 123L)
        assertTrue(template.personal)
        assertEquals("أسلوبي", template.name)
        assertEquals(123L, template.createdAt)

        val target = project(clip("x"), clip("y"))
        TemplateMath.applyTo(template, target)
        assertEquals("3:4", target.aspect)
        assertEquals("drama", target.clips[0].color?.presetId)
        assertEquals("fill", target.clips[0].frame?.fit)
        assertEquals("gradient", target.clips[0].frame?.bg)
        assertEquals("pan_left", target.clips[0].motion?.camera)
        assertEquals("wipe_left", target.clips[0].transitionAfter?.type)
        assertEquals(700L, target.clips[0].transitionAfter?.durationMs)
        assertEquals(listOf("عنواني"), target.textItems.map { it.text })
        assertEquals(1000L, target.textItems[0].startMs)
        assertEquals("top", target.subtitleStyle?.position)
        // تعديل الهدف لا يلمس القالب ولا المصدر
        target.clips[0].color!!.presetId = "mono"
        target.textItems[0].text = "تغيّر"
        assertEquals("drama", template.filterId)
        assertEquals("عنواني", template.texts[0].text)
        assertEquals("drama", source.clips[0].color?.presetId)
    }

    @Test
    fun corruptTemplateIsGuarded() {
        val bad = StudioTemplate(
            id = "../evil", name = "  ", aspect = "99:1",
            filterId = "nope", transitionType = "nope",
            camera = "nope", frameFit = "nope", frameBg = "nope",
            filterStrength = Float.NaN, transitionMs = 99999L,
            imageMs = -5L,
            texts = mutableListOf(
                TemplateText(
                    text = "x", anchor = "side", offsetMs = -1L,
                    durationMs = 1L, xFrac = Float.NaN,
                    animIn = "spin"
                ),
                TemplateText(text = "   ")
            )
        )
        val p = project(clip("a"))
        TemplateMath.applyTo(bad, p)
        assertFalse(bad.id.contains("/"))
        assertEquals("قالب", bad.name)
        assertNull(bad.aspect)
        assertNull(bad.filterId)
        assertNull(bad.transitionType)
        assertNull(bad.camera)
        assertEquals(1, p.textItems.size)
        assertEquals("start", bad.texts[0].anchor)
        assertEquals("fade", bad.texts[0].animIn)
        assertEquals(0.5f, p.textItems[0].xFrac, 0.001f)
    }

    @Test
    fun duplicateIsFullyIsolated() {
        val c = clip("a")
        c.color = ColorGrade(presetId = "warm")
        c.motion = ClipMotion(
            camera = "zoom_in",
            keyframes = mutableListOf(ClipKeyframe(offsetMs = 100L))
        )
        c.speedPoints = mutableListOf(SpeedPoint(0f, 1f), SpeedPoint(1f, 2f))
        val source = project(c, clip("b"))
        source.name = "أصلي"
        source.aspect = "9:16"
        source.audioClips.add(
            AudioClip(
                uri = "file:///m.mp3", name = "موسيقى",
                sourceDurationMs = 5000L,
                keyframes = mutableListOf(VolumeKeyframe(0L, 1f)),
                beatsMs = mutableListOf(500L)
            )
        )
        source.textItems.add(
            TextItem(
                text = "نص",
                keyframes = mutableListOf(TextKeyframe(offsetMs = 0L))
            )
        )
        source.overlayItems.add(
            OverlayItem(
                name = "ملصق",
                keyframes = mutableListOf(OverlayKeyframe(offsetMs = 0L))
            )
        )
        source.subtitleCues.add(
            SubtitleCue(startMs = 0L, endMs = 100L, text = "سطر")
        )
        source.normalize()

        val copy = DraftOps.duplicate(source, 999L)
        assertNotEquals(source.id, copy.id)
        assertEquals("أصلي — نسخة", copy.name)
        assertEquals(999L, copy.createdAt)
        assertEquals(999L, copy.updatedAt)
        assertEquals("9:16", copy.aspect)
        // كل معرّفات العناصر جديدة
        assertNotEquals(source.clips[0].id, copy.clips[0].id)
        assertNotEquals(source.audioClips[0].id, copy.audioClips[0].id)
        assertNotEquals(source.textItems[0].id, copy.textItems[0].id)
        assertNotEquals(
            source.overlayItems[0].id, copy.overlayItems[0].id
        )
        assertNotEquals(
            source.subtitleCues[0].id, copy.subtitleCues[0].id
        )
        // تعديل النسخة بعمق لا يلمس الأصل
        copy.clips[0].color!!.presetId = "mono"
        copy.clips[0].motion!!.keyframes[0].offsetMs = 777L
        copy.clips[0].speedPoints[1].speed = 0.5f
        copy.audioClips[0].keyframes[0].volume = 0.1f
        copy.audioClips[0].beatsMs.add(1000L)
        copy.textItems[0].text = "تغيّر"
        copy.textItems[0].keyframes[0].xFrac = 0.1f
        copy.overlayItems[0].keyframes[0].scale = 3f
        copy.subtitleCues[0].text = "تغيّر"
        copy.subtitleStyle!!.sizeFrac = 0.09f
        copy.name = "نسخة معدّلة"
        assertEquals("warm", source.clips[0].color?.presetId)
        assertEquals(100L, source.clips[0].motion!!.keyframes[0].offsetMs)
        assertEquals(2f, source.clips[0].speedPoints[1].speed, 0.001f)
        assertEquals(
            1f, source.audioClips[0].keyframes[0].volume, 0.001f
        )
        assertEquals(1, source.audioClips[0].beatsMs.size)
        assertEquals("نص", source.textItems[0].text)
        assertEquals(0.5f, source.textItems[0].keyframes[0].xFrac, 0.001f)
        assertEquals(1f, source.overlayItems[0].keyframes[0].scale, 0.001f)
        assertEquals("سطر", source.subtitleCues[0].text)
        assertEquals("أصلي", source.name)
    }

    @Test
    fun validNameRules() {
        assertNull(DraftOps.validName(null))
        assertNull(DraftOps.validName(""))
        assertNull(DraftOps.validName("   "))
        assertEquals("مشروعي", DraftOps.validName("  مشروعي  "))
        assertEquals(80, DraftOps.validName("أ".repeat(200))!!.length)
    }

    @Test
    fun oldDraftJsonStillLoadsAndDuplicates() {
        // مسودة بصيغة قديمة بلا حقول 2.1-2.5
        val json = """
            {"id":"old1","name":"قديمة","createdAt":1,"updatedAt":2,
             "clips":[{"id":"c1","uri":"file:///a.mp4","name":"a",
             "sourceDurationMs":5000,"speed":1.0,"volume":1.0}],
             "audioClips":[],"textItems":[],"overlayItems":[]}
        """.trimIndent()
        val loaded = DraftStore.fromJson(json)
        assertTrue(loaded != null)
        assertEquals("قديمة", loaded!!.name)
        assertEquals(1, loaded.clips.size)
        val copy = DraftOps.duplicate(loaded, 50L)
        assertEquals("قديمة — نسخة", copy.name)
        assertNotEquals("old1", copy.id)
        // وتطبيق قالب عليها يعمل
        TemplateMath.applyTo(TemplateMath.builtins()[0], copy)
        assertEquals("9:16", copy.aspect)
        assertEquals("vivid", copy.clips[0].color?.presetId)
    }
}
