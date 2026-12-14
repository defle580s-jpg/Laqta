package com.tharunbirla.librecuts.studio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * اختبارات 2.3: حركة كاميرا جاهزة، كي فريم مقطع يدوي،
 * مؤثرات مرئية وصفية، تعبيرات تصدير FFmpeg، مسودات أقدم
 * وتالفة، قفل ونطاق وإعادة تعيين، وتكامل مع إطار وفلاتر
 * وانتقالات وتراكب ونص وترجمة وموسيقى.
 */
class StudioMotionTest {

    private fun clip(
        name: String = "a", durationMs: Long = 8000L,
        image: Boolean = false
    ) = VideoClip(
        uri = "file:///$name.mp4", name = name,
        sourceDurationMs = durationMs, isImage = image,
        hasAudio = !image, width = 640, height = 360, fps = 30f
    )

    private fun project(vararg clips: VideoClip): StudioProject {
        val p = StudioProject(clips = clips.toMutableList())
        p.normalize()
        return p
    }

    private fun motionClip(
        camera: String = "none", effect: String = "none",
        cameraStrength: Float = 1f, effectStrength: Float = 1f,
        cameraDurationMs: Long = 0L
    ): VideoClip {
        val c = clip()
        c.motion = ClipMotion(
            camera = camera, cameraStrength = cameraStrength,
            cameraDurationMs = cameraDurationMs,
            effect = effect, effectStrength = effectStrength
        )
        return c
    }

    @Test fun cameraZoomInOutAndDurationHold() {
        val zoomIn = motionClip(camera = "zoom_in")
        assertEquals(1f, MotionMath.poseAt(zoomIn, 0L).scale, 0.001f)
        assertEquals(1.3f, MotionMath.poseAt(zoomIn, 4000L).scale, 0.001f)
        assertEquals(1.6f, MotionMath.poseAt(zoomIn, 8000L).scale, 0.001f)
        val zoomOut = motionClip(camera = "zoom_out")
        assertEquals(1.6f, MotionMath.poseAt(zoomOut, 0L).scale, 0.001f)
        assertEquals(1f, MotionMath.poseAt(zoomOut, 8000L).scale, 0.001f)
        // مدة أقصر من المقطع: تكتمل ثم تثبت
        val short = motionClip(camera = "zoom_in", cameraDurationMs = 2000L)
        assertEquals(1.6f, MotionMath.poseAt(short, 2000L).scale, 0.001f)
        assertEquals(1.6f, MotionMath.poseAt(short, 7000L).scale, 0.001f)
        // قوة نصف = نصف الأثر
        val half = motionClip(camera = "zoom_in", cameraStrength = 0.5f)
        assertEquals(1.3f, MotionMath.poseAt(half, 8000L).scale, 0.001f)
    }

    @Test fun cameraPanFourDirectionsWithOverscan() {
        val right = motionClip(camera = "pan_right")
        assertEquals(0.41f, MotionMath.poseAt(right, 0L).xFrac, 0.001f)
        assertEquals(0.59f, MotionMath.poseAt(right, 8000L).xFrac, 0.001f)
        assertEquals(1.35f, MotionMath.poseAt(right, 4000L).scale, 0.001f)
        val left = motionClip(camera = "pan_left")
        assertEquals(0.59f, MotionMath.poseAt(left, 0L).xFrac, 0.001f)
        assertEquals(0.41f, MotionMath.poseAt(left, 8000L).xFrac, 0.001f)
        val up = motionClip(camera = "pan_up")
        assertEquals(0.59f, MotionMath.poseAt(up, 0L).yFrac, 0.001f)
        assertEquals(0.41f, MotionMath.poseAt(up, 8000L).yFrac, 0.001f)
        val down = motionClip(camera = "pan_down")
        assertEquals(0.41f, MotionMath.poseAt(down, 0L).yFrac, 0.001f)
        assertEquals(0.59f, MotionMath.poseAt(down, 8000L).yFrac, 0.001f)
        // إزاحة قصوى داخل هامش التكبير التعويضي: لا حافة فارغة
        val pose = MotionMath.poseAt(right, 8000L)
        assertTrue(pose.xFrac + pose.scale / 2f >= 1f)
        assertTrue(pose.xFrac - pose.scale / 2f <= 0f)
    }

    @Test fun cameraRotateLight() {
        val rot = motionClip(camera = "rotate")
        assertEquals(-4f, MotionMath.poseAt(rot, 0L).rotationDeg, 0.01f)
        assertEquals(0f, MotionMath.poseAt(rot, 4000L).rotationDeg, 0.01f)
        assertEquals(4f, MotionMath.poseAt(rot, 8000L).rotationDeg, 0.01f)
        assertEquals(1.12f, MotionMath.poseAt(rot, 4000L).scale, 0.001f)
    }

    @Test fun keyframeInterpolationAllChannelsAndHoldEnds() {
        val c = clip()
        c.motion = ClipMotion(
            keyframes = mutableListOf(
                ClipKeyframe(2000L, 0.2f, 0.3f, 0.5f, -30f, 0f),
                ClipKeyframe(6000L, 0.8f, 0.7f, 2f, 30f, 1f)
            )
        )
        // قبل الأولى/بعد الأخيرة ثبات
        assertEquals(0.2f, MotionMath.poseAt(c, 0L).xFrac, 0.001f)
        assertEquals(0.8f, MotionMath.poseAt(c, 8000L).xFrac, 0.001f)
        val mid = MotionMath.poseAt(c, 4000L)
        assertEquals(0.5f, mid.xFrac, 0.001f)
        assertEquals(0.5f, mid.yFrac, 0.001f)
        assertEquals(1.25f, mid.scale, 0.001f)
        assertEquals(0f, mid.rotationDeg, 0.01f)
        assertEquals(0.5f, mid.opacity, 0.001f)
    }

    @Test fun cameraComposesOverKeyframe() {
        val c = motionClip(camera = "zoom_in")
        c.motion!!.keyframes = mutableListOf(
            ClipKeyframe(0L, 0.5f, 0.5f, 2f, 10f, 0.5f)
        )
        val end = MotionMath.poseAt(c, 8000L)
        assertEquals(3.2f, end.scale, 0.001f) // 2 × 1.6
        assertEquals(10f, end.rotationDeg, 0.01f)
        assertEquals(0.5f, end.opacity, 0.001f)
    }

    @Test fun shakeOffsetAndFlashFormula() {
        val shake = motionClip(effect = "shake")
        val (dx0, dy0) = MotionMath.shakeOffset(shake, 0L)
        assertEquals(0f, dx0, 0.0001f)
        assertTrue(dy0 != 0f)
        // ربع دورة التردد الأفقي 7Hz عند ~35.7ms قريب القمة
        val (dxPeak, _) = MotionMath.shakeOffset(shake, 36L)
        assertTrue(dxPeak > 0.02f)
        assertEquals(1.07f, MotionMath.shakeScale(shake), 0.001f)
        val flash = motionClip(effect = "flash")
        assertEquals(0f, MotionMath.flashAmount(flash, 0L), 0.001f)
        // قمة sin عند 125ms لدورة 2Hz
        assertEquals(0.8f, MotionMath.flashAmount(flash, 125L), 0.01f)
        assertEquals(0f, MotionMath.flashAmount(flash, 250L), 0.01f)
    }

    @Test fun effectCatalogHonestNamesAndNotes() {
        assertEquals(11, MotionMath.EFFECTS.size)
        assertEquals(8, MotionMath.CAMERAS.size)
        // لا تسميات مضللة
        MotionMath.EFFECTS.forEach {
            assertFalse(it.name.contains("AI"))
            assertFalse(it.name.contains("ذكاء"))
        }
        // التقريبي معلن في ملاحظته
        listOf("motion_blur", "grain", "glow").forEach { id ->
            assertTrue(
                MotionMath.effectById(id).note.contains("تقريب")
            )
        }
        assertTrue(
            MotionMath.effectById("old_lines").note.contains("فرق")
        )
    }

    @Test fun exportExpressionsMatchPoseMath() {
        val c = motionClip(camera = "zoom_in")
        c.motion!!.keyframes = mutableListOf(
            ClipKeyframe(0L, 0.5f, 0.5f, 1f, 0f, 1f),
            ClipKeyframe(8000L, 0.5f, 0.5f, 1f, 0f, 0f)
        )
        val scale = MotionMath.scaleExpression(c)
        assertTrue(scale.contains("clip(t/8"))
        assertTrue(scale.contains("0.6"))
        val opacity = MotionMath.opacityExpression(c)
        assertTrue(opacity.contains("if(lt(t,8"))
        assertTrue(MotionMath.opacityVaries(c))
        val chain = ExportCommand.motionFilters(c, 640, 360, "0")
        assertTrue(chain.contains("scale=w='max(2,min(4096"))
        assertTrue(chain.contains("eval=frame"))
        // لا دوران في الوضع: لا rotate عبثي بلوحة قطرية
        assertFalse(chain.contains("rotate"))
        assertTrue(chain.contains("overlay=x='"))
        // ألفا geq قبل scale المتغير (درس 1.5)
        assertTrue(chain.indexOf("geq") < chain.indexOf("scale=w="))
        assertTrue(chain.contains("alphaextract"))
        // زمن geq كبير T ولا lt مكسورة
        assertTrue(chain.contains("lt(T,"))
        assertFalse(chain.contains("lT("))
    }

    @Test fun exportEffectChains() {
        fun chain(effect: String) = ExportCommand.motionFilters(
            motionClip(effect = effect), 640, 360, "0"
        )
        assertTrue(chain("flash").contains("eq=brightness="))
        assertTrue(chain("flash").contains("eval=frame"))
        assertTrue(chain("grain").contains("noise=alls=45"))
        assertTrue(chain("motion_blur").contains("tmix=frames=5:weights="))
        assertTrue(chain("old_lines").contains("geq=lum="))
        assertTrue(chain("old_lines").contains("mod(Y,3)"))
        assertTrue(chain("glow").contains("gblur=sigma="))
        assertTrue(chain("glow").contains("blend=all_mode=screen"))
        assertTrue(chain("ghost").contains("colorchannelmixer=aa=0.45"))
        assertTrue(chain("mirror").contains("hflip"))
        assertTrue(chain("split").contains("hstack"))
        assertTrue(chain("wave").contains("geq=r='r(X+"))
        // اهتزاز في الوضع: overlay بإزاحة جيبية
        val shake = chain("shake")
        assertTrue(shake.contains("sin("))
        assertTrue(shake.contains("overlay=x='"))
        // بلا مؤثر/قوة صفر: سلسلة فارغة حرفياً
        assertEquals("", chain("none"))
        val zero = motionClip(effect = "grain", effectStrength = 0f)
        assertEquals("", ExportCommand.motionFilters(zero, 640, 360, "0"))
        assertEquals(
            "",
            ExportCommand.motionFilters(clip(), 640, 360, "0")
        )
    }

    @Test fun staticPoseAndInvisibleClipExport() {
        val c = clip()
        c.motion = ClipMotion(
            keyframes = mutableListOf(
                ClipKeyframe(0L, 0.5f, 0.5f, 0.5f, 0f, 0.5f)
            )
        )
        val chain = ExportCommand.motionFilters(c, 640, 360, "0")
        assertTrue(chain.contains("scale=320:180"))
        assertTrue(chain.contains("colorchannelmixer=aa=0.5"))
        assertFalse(chain.contains("eval=frame"))
        // غير مرئي كلياً: خلفية فقط
        c.motion!!.keyframes[0].opacity = 0f
        val invisible = ExportCommand.motionFilters(c, 640, 360, "0")
        assertTrue(invisible.contains("drawbox"))
        assertFalse(invisible.contains("overlay"))
        // وضع هوية ثابت: لا سلسلة
        c.motion!!.keyframes[0] =
            ClipKeyframe(0L, 0.5f, 0.5f, 1f, 0f, 1f)
        assertEquals("", ExportCommand.motionFilters(c, 640, 360, "0"))
    }

    @Test fun oldDraftAndCraftedNormalize() {
        // مسودة 2.2 بلا حقل motion
        val json = """
            {"id":"p1","name":"x","clips":[{"id":"c1",
            "uri":"file:///a.mp4","name":"a",
            "sourceDurationMs":8000,"width":640,"height":360,
            "speed":1,"volume":1}],"audioClips":[],
            "textItems":[],"overlayItems":[]}
        """.trimIndent()
        val restored = DraftStore.fromJson(json)
        assertTrue(restored != null)
        assertNull(restored!!.clips[0].motion)
        assertEquals(
            "",
            ExportCommand.motionFilters(restored.clips[0], 640, 360, "0")
        )
        // قيم مصنوعة/NaN تُقصّ ولا تنهار
        val c = clip()
        c.motion = ClipMotion(
            camera = "warp", cameraStrength = Float.NaN,
            cameraDurationMs = -5L, effect = "laser",
            effectStrength = 7f,
            keyframes = mutableListOf(
                ClipKeyframe(-100L, 9f, -9f, 99f, 999f, 2f),
                ClipKeyframe(999_999L, 0.5f, 0.5f, 1f, 0f, 1f)
            )
        )
        val p = project(c)
        val m = p.clips[0].motion!!
        assertEquals("none", m.camera)
        assertEquals("none", m.effect)
        assertEquals(0.5f, m.cameraStrength, 0.001f)
        assertEquals(1f, m.effectStrength, 0.001f)
        assertEquals(0L, m.keyframes[0].offsetMs)
        assertEquals(8000L, m.keyframes[1].offsetMs)
        assertEquals(3f, m.keyframes[0].scale, 0.001f)
        // ذهاب وإياب JSON بحركة وكي فريم
        val c2 = motionClip(camera = "pan_right", effect = "grain")
        c2.motion!!.keyframes = mutableListOf(
            ClipKeyframe(1000L, 0.4f, 0.6f, 1.5f, 20f, 0.8f)
        )
        val round = DraftStore.fromJson(
            DraftStore.toJson(project(c2))
        )!!
        val rm = round.clips[0].motion!!
        assertEquals("pan_right", rm.camera)
        assertEquals("grain", rm.effect)
        assertEquals(1, rm.keyframes.size)
        assertEquals(0.4f, rm.keyframes[0].xFrac, 0.001f)
    }

    @Test fun applyAllResetAndLock() {
        val a = motionClip(camera = "zoom_in", effect = "mirror")
        a.motion!!.keyframes = mutableListOf(
            ClipKeyframe(0L, 0.5f, 0.5f, 2f, 0f, 1f)
        )
        val b = clip("b")
        val locked = clip("c").apply { locked = true }
        val p = project(a, b, locked)
        val count = MotionOps.applyCameraEffectToAll(p, a.id)
        // المتغيرة فعلاً فقط: المصدر مطابق أصلاً والمقفل يُتخطى
        assertEquals(1, count)
        assertEquals("zoom_in", b.motion!!.camera)
        assertEquals("mirror", b.motion!!.effect)
        // الكي فريم لا يُنسخ، والمقفل لا يُمس
        assertTrue(b.motion!!.keyframes.isEmpty())
        assertNull(locked.motion)
        // إعادة تعيين الكل تبقي الكي فريم عند طلب ذلك
        MotionOps.reset(p, a, scopeAll = true, keyframesToo = false)
        assertEquals("none", a.motion!!.camera)
        assertEquals(1, a.motion!!.keyframes.size)
        // تصفير كامل
        MotionOps.reset(p, a, scopeAll = false, keyframesToo = true)
        assertNull(a.motion)
        // مقفل: لا كي فريم ولا تحرير وضع
        assertEquals(-1L, MotionOps.upsertKeyframe(locked, 0L))
        assertFalse(
            MotionOps.editPoseChannel(locked, 0L) { it.scale = 2f }
        )
    }

    @Test fun keyframeUpsertMergeDeleteNeighbor() {
        val c = clip()
        assertEquals(2000L, MotionOps.upsertKeyframe(c, 2000L))
        // قريبة ضمن 60ms تُدمج في الأقرب
        assertEquals(2000L, MotionOps.upsertKeyframe(c, 2040L))
        assertEquals(1, c.motion!!.keyframes.size)
        MotionOps.upsertKeyframe(c, 6000L)
        assertEquals(2, c.motion!!.keyframes.size)
        assertEquals(
            6000L,
            MotionOps.neighborKeyframe(c, 2000L, forward = true)
        )
        assertEquals(
            2000L,
            MotionOps.neighborKeyframe(c, 6000L, forward = false)
        )
        assertTrue(MotionOps.deleteKeyframeNear(c, 6100L))
        assertFalse(MotionOps.deleteKeyframeNear(c, 4000L))
        // تحرير وضع ينشئ نقطة بوضع الحالي
        val c2 = clip()
        assertTrue(
            MotionOps.editPoseChannel(c2, 3000L) { it.scale = 2f }
        )
        assertEquals(2f, MotionMath.poseAt(c2, 3000L).scale, 0.001f)
        assertEquals(2f, MotionMath.poseAt(c2, 0L).scale, 0.001f)
    }

    @Test fun splitDuplicateFreezeInheritMotion() {
        val c = motionClip(camera = "zoom_in", effect = "grain")
        c.motion!!.keyframes = mutableListOf(
            ClipKeyframe(0L, 0.5f, 0.5f, 1f, 0f, 1f),
            ClipKeyframe(8000L, 0.5f, 0.5f, 2f, 0f, 1f)
        )
        val p = project(c)
        val right = ClipOps.splitClip(p, c.id, 4000L)!!
        // وضع القطع 1.5 محفوظ في الطرفين بلا قفزة
        assertEquals(
            1.5f,
            MotionMath.keyframePose(c, 4000L).scale, 0.001f
        )
        assertEquals(
            1.5f,
            MotionMath.keyframePose(right, 0L).scale, 0.001f
        )
        assertEquals(
            2f,
            MotionMath.keyframePose(right, 4000L).scale, 0.001f
        )
        assertEquals("grain", right.motion!!.effect)
        // استقلال: تعديل نصف لا يغيّر الآخر
        right.motion!!.effectStrength = 0.1f
        assertEquals(1f, c.motion!!.effectStrength, 0.001f)
        // تكرار مستقل
        val dup = ClipOps.duplicateClip(p, c.id)!!
        dup.motion!!.keyframes[0].scale = 3f
        assertEquals(1f, c.motion!!.keyframes[0].scale, 0.001f)
        // تجميد يرث كاميرا/مؤثر بلا كي فريم
        val p2 = project(motionClip(camera = "pan_left", effect = "flash"))
        val freeze = ClipOps.freezeAt(p2, p2.clips[0].id, 4000L)!!
        assertEquals("pan_left", freeze.motion!!.camera)
        assertEquals("flash", freeze.motion!!.effect)
        assertTrue(freeze.motion!!.keyframes.isEmpty())
    }

    @Test fun trimAndSpeedAdjustKeyframes() {
        val c = clip()
        c.motion = ClipMotion(
            keyframes = mutableListOf(
                ClipKeyframe(0L, 0.5f, 0.5f, 1f, 0f, 1f),
                ClipKeyframe(8000L, 0.5f, 0.5f, 2f, 0f, 1f)
            )
        )
        val p = project(c)
        // قص يسار 2ث: النقاط تُزاح ووضع البداية وضع القطع
        assertTrue(ClipOps.trimToDuration(p, c.id, true, 6000L))
        assertEquals(6000L, c.durationMs)
        assertEquals(
            1.25f,
            MotionMath.keyframePose(c, 0L).scale, 0.01f
        )
        assertEquals(
            2f,
            MotionMath.keyframePose(c, 6000L).scale, 0.001f
        )
        // سرعة ×2: الإزاحات تُقاس على المدة الجديدة
        assertTrue(ClipOps.setSpeed(p, c.id, 2f))
        assertEquals(3000L, c.durationMs)
        assertEquals(
            2f,
            MotionMath.keyframePose(c, 3000L).scale, 0.001f
        )
        assertTrue(
            c.motion!!.keyframes.all { it.offsetMs in 0..3000L }
        )
    }

    @Test fun exportWithFrameFilterTransitionOverlayTextSubtitleMusic() {
        val a = motionClip(camera = "zoom_in", effect = "grain")
        a.color = ColorGrade(presetId = "warm", presetStrength = 0.8f)
        a.frame = ClipFrame(fit = "fill", bg = "blur")
        a.transitionAfter = ClipTransition(type = "fade", durationMs = 1000L)
        val b = clip("b", 6000L)
        b.motion = ClipMotion(
            effect = "mirror", effectStrength = 0.7f,
            keyframes = mutableListOf(
                ClipKeyframe(0L, 0.5f, 0.5f, 1f, 0f, 1f),
                ClipKeyframe(6000L, 0.5f, 0.5f, 1f, 0f, 0.4f)
            )
        )
        val p = project(a, b)
        p.aspect = "9:16"
        p.audioClips = mutableListOf(
            AudioClip(
                uri = "file:///m.mp3", name = "m",
                sourceDurationMs = 5000L, startMs = 0L
            )
        )
        p.textItems = mutableListOf(
            TextItem(text = "نص", startMs = 0L, durationMs = 3000L)
        )
        p.overlayItems = mutableListOf(
            OverlayItem(
                name = "قلب", startMs = 0L, durationMs = 3000L
            )
        )
        p.subtitleCues = mutableListOf(
            SubtitleCue(startMs = 0L, endMs = 2000L, text = "ترجمة")
        )
        p.normalize()
        val args = ExportCommand.build(
            p,
            listOf("a.mp4", "b.mp4"),
            listOf("m.mp3"),
            "out.mp4",
            textRenders = listOf(
                ExportCommand.RenderedText(
                    p.textItems[0], "t.png", 200, 60, 1f,
                    bakedRotation = true, bakedOpacity = true
                )
            ),
            overlayInputs = listOf(
                ExportCommand.OverlayInput(p.overlayItems[0], "s.png")
            ),
            subtitleRenders = listOf(
                ExportCommand.RenderedSubtitle(
                    p.subtitleCues[0], "sub.png", 300, 50, 0, 20
                )
            )
        )
        val cmd = args.joinToString(" ")
        assertTrue(cmd.contains("noise=alls="))
        assertTrue(cmd.contains("hflip"))
        assertTrue(cmd.contains("lut3d") || cmd.contains("eq="))
        // وسوم فروع الحركة فريدة بالمقطع
        assertTrue(cmd.contains("moFg0"))
        assertTrue(cmd.contains("moA1"))
        assertTrue(cmd.contains("[moFg0]"))
        assertTrue(cmd.contains("[moA1]"))
    }

    @Test fun imageAndFreezeMotionChains() {
        val img = clip(image = true)
        img.motion = ClipMotion(camera = "zoom_in", effect = "flash")
        val imgChain = ExportCommand.clipVideoChain(img, 640, 360)
        assertTrue(imgChain.contains("eq=brightness="))
        assertTrue(imgChain.contains("overlay=x='"))
        val freeze = clip()
        freeze.freezeDurationMs = 3000L
        freeze.trimStartMs = 1000L
        freeze.motion = ClipMotion(effect = "old_lines")
        val freezeChain = ExportCommand.clipVideoChain(freeze, 640, 360)
        assertTrue(freezeChain.contains("geq=lum="))
        assertTrue(freezeChain.contains("tpad"))
    }

    @Test fun shaderHasMotionUniformsAndComposed() {
        val shader = ColorPreviewEffect.FRAGMENT_SHADER
        assertTrue(shader.contains("uniform vec4 uPose"))
        assertTrue(shader.contains("vec3 composed(vec2 p)"))
        assertTrue(shader.contains("vec3 effectSample(vec2 q)"))
        assertTrue(shader.contains("uEffectId"))
        // vertex قياسي بلا كود fragment ملصق (درس مراجعة 2.1)
        assertFalse(
            ColorPreviewEffect.VERTEX_SHADER.contains("gl_FragColor")
        )
        assertEquals(10, ColorPreviewEffect.EFFECT_IDS["wave"])
    }

    @Test fun simpleShaderIsGradeOnlyFallback() {
        // 2.7: احتياطي فلتر فقط إن فشل الشييدر الكامل على GPU
        val simple = ColorPreviewEffect.SIMPLE_FRAGMENT_SHADER
        assertTrue(simple.contains("uniform float uSaturation"))
        assertTrue(simple.contains("gl_FragColor"))
        assertFalse(simple.contains("uPose"))
        assertFalse(simple.contains("composed"))
    }
}
