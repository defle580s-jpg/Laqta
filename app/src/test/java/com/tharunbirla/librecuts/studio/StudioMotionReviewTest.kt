package com.tharunbirla.librecuts.studio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * اختبارات مراجعة مستقلة 2.3: سقف وسيط عمودي، rotate/scale
 * عبثيان، ألفا geq أحادية، قوى مؤثرات عند الحدود، عدّ
 * تطبيق/تعيين، قياس كي فريم ساحق، حدود قصّ متكررة،
 * تعبيرات مصنوعة بلا تطبيع، ومدة كاميرا بعد تقسيم/تجميد.
 */
class StudioMotionReviewTest {

    private fun clip(
        name: String = "a", durationMs: Long = 8000L
    ) = VideoClip(
        uri = "file:///$name.mp4", name = name,
        sourceDurationMs = durationMs, hasAudio = true,
        width = 1080, height = 1920, fps = 30f
    )

    private fun project(vararg clips: VideoClip): StudioProject {
        val p = StudioProject(clips = clips.toMutableList())
        p.normalize()
        return p
    }

    @Test fun portraitPoseIntermediateCappedByLongSide() {
        val c = clip()
        c.motion = ClipMotion(
            camera = "zoom_in", cameraStrength = 1f,
            keyframes = mutableListOf(
                ClipKeyframe(0L, 0.5f, 0.5f, 3f, 30f, 1f),
                ClipKeyframe(8000L, 0.5f, 0.5f, 3f, 30f, 1f)
            )
        )
        val chain = ExportCommand.motionFilters(c, 1080, 1920, "0")
        // سقف العرض 2304 لا 4096 (الارتفاع هو الضلع الطويل)
        assertTrue(chain.contains("min(2304,"))
        assertTrue(chain.contains("min(4096,"))
        assertFalse(chain.contains("min(4096,trunc(1080"))
        // ثابت هندسياً رغم كاميرا؟ لا: تقريب متغير فـscale eval
        assertTrue(chain.contains("eval=frame"))
    }

    @Test fun noRotateOrScaleEvalWhenUnneeded() {
        // اهتزاز وحده: لا دوران فلا لوحة قطرية، وحجم ثابت
        val shake = clip()
        shake.motion = ClipMotion(
            effect = "shake", effectStrength = 1f
        )
        val shakeChain =
            ExportCommand.motionFilters(shake, 1080, 1920, "0")
        assertFalse(shakeChain.contains("rotate"))
        assertFalse(shakeChain.contains("eval=frame"))
        assertTrue(shakeChain.contains("scale=1156:2054"))
        // تقريب وحده: scale متغير بلا rotate
        val zoom = clip()
        zoom.motion = ClipMotion(
            camera = "zoom_in", cameraStrength = 1f
        )
        val zoomChain =
            ExportCommand.motionFilters(zoom, 1080, 1920, "0")
        assertFalse(zoomChain.contains("rotate"))
        assertTrue(zoomChain.contains("eval=frame"))
        // شفافية فقط متغيرة: هندسة ثابتة، ألفا geq أحادية
        val fade = clip()
        fade.motion = ClipMotion(
            keyframes = mutableListOf(
                ClipKeyframe(0L, 0.5f, 0.5f, 0.5f, 0f, 1f),
                ClipKeyframe(8000L, 0.5f, 0.5f, 0.5f, 0f, 0f)
            )
        )
        val fadeChain =
            ExportCommand.motionFilters(fade, 1080, 1920, "0")
        assertTrue(fadeChain.contains("alphaextract"))
        assertTrue(fadeChain.contains("alphamerge"))
        assertTrue(fadeChain.contains("scale=540:960"))
        assertFalse(fadeChain.contains("rotate"))
        assertFalse(fadeChain.contains("eval=frame"))
        assertTrue(
            fadeChain.indexOf("geq") <
                fadeChain.indexOf("scale=540")
        )
    }

    @Test fun effectStrengthBoundariesMatchPreview() {
        fun chain(effect: String, s: Float) =
            ExportCommand.motionFilters(
                clip().apply {
                    motion = ClipMotion(
                        effect = effect, effectStrength = s
                    )
                }, 640, 360, "0"
            )
        // حبيبات: قوة كاملة alls=45، وضئيلة لا تقفز
        assertTrue(chain("grain", 1f).contains("noise=alls=45"))
        assertTrue(chain("grain", 0.1f).contains("noise=alls=5"))
        assertTrue(chain("grain", 0.01f).contains("noise=alls=1"))
        // ضبابية: أوزان جانبية بقدر القوة
        assertTrue(
            chain("motion_blur", 0.1f)
                .contains("weights='0.0500 0.1000 1")
        )
        assertTrue(
            chain("motion_blur", 1f)
                .contains("weights='0.5000 1.0000 1")
        )
        // وميض: معامل تعويض مجال اللمعان
        assertTrue(
            chain("flash", 1f).contains("eq=brightness='0.6880*")
        )
        // قوة صفر: لا سلسلة لأي مؤثر
        MotionMath.EFFECTS.forEach {
            assertEquals("", chain(it.id, 0f))
        }
    }

    @Test fun applyAndResetCountOnlyRealChanges() {
        val a = clip("a")
        a.motion = ClipMotion(
            camera = "zoom_in", cameraStrength = 0.9f,
            effect = "grain", effectStrength = 0.8f
        )
        val b = clip("b")
        b.motion = a.motion!!.deepCopy()
        val p = project(a, b)
        // الكل مطابق: صفر
        assertEquals(0, MotionOps.applyCameraEffectToAll(p, a.id))
        // إعادة تعيين جزئية تعيد القوى والمدة للافتراضي
        // وتبقي الكي فريم
        a.motion!!.cameraDurationMs = 3000L
        a.motion!!.keyframes = mutableListOf(
            ClipKeyframe(0L, 0.5f, 0.5f, 2f, 0f, 1f)
        )
        assertEquals(
            1, MotionOps.reset(p, a, scopeAll = false,
                keyframesToo = false)
        )
        assertEquals("none", a.motion!!.camera)
        assertEquals(0.5f, a.motion!!.cameraStrength, 0.001f)
        assertEquals(0.5f, a.motion!!.effectStrength, 0.001f)
        assertEquals(0L, a.motion!!.cameraDurationMs)
        // ثانية بلا تغيير: صفر
        assertEquals(
            0, MotionOps.reset(p, a, scopeAll = false,
                keyframesToo = false)
        )
        assertEquals(1, a.motion!!.keyframes.size)
    }

    @Test fun scaleKeyframesCrushKeepsEndPose() {
        val c = clip()
        c.motion = ClipMotion(
            keyframes = mutableListOf(
                ClipKeyframe(0L, 0.5f, 0.5f, 1f, 0f, 1f),
                ClipKeyframe(7900L, 0.5f, 0.5f, 2f, 0f, 0.5f),
                ClipKeyframe(8000L, 0.5f, 0.5f, 3f, 0f, 0f)
            )
        )
        // سحق 8ث إلى 100ms: آخر نقطتين تتصادمان عند النهاية
        MotionOps.scaleKeyframes(c, 8000L, 100L)
        val last = c.motion!!.keyframes.last()
        assertEquals(100L, last.offsetMs)
        assertEquals(3f, last.scale, 0.001f)
        assertEquals(0f, last.opacity, 0.001f)
    }

    @Test fun trimBoundaryNotPlantedWhenPoseSame() {
        val c = clip()
        c.motion = ClipMotion(
            keyframes = mutableListOf(
                ClipKeyframe(0L, 0.5f, 0.5f, 1f, 0f, 1f),
                ClipKeyframe(8000L, 0.5f, 0.5f, 1f, 0f, 1f)
            )
        )
        val p = project(c)
        // قص يسار ثم يمين بوضع ثابت: لا نقاط حدود مكدسة
        assertTrue(ClipOps.trimToDuration(p, c.id, true, 6000L))
        assertTrue(c.motion!!.keyframes.size <= 2)
        assertTrue(ClipOps.trimToDuration(p, c.id, false, 4000L))
        assertTrue(c.motion!!.keyframes.size <= 2)
    }

    @Test fun craftedExpressionsCoercedLikePreview() {
        val c = clip()
        c.motion = ClipMotion(
            keyframes = mutableListOf(
                ClipKeyframe(0L, 9f, -9f, 99f, 999f, 2f),
                ClipKeyframe(0L, 0.1f, 0.1f, 0.1f, 0f, 0f),
                ClipKeyframe(8000L, 0.5f, 0.5f, 1f, 0f, 1f)
            )
        )
        // بلا normalize: التعبيرات مقصوصة كالمعاينة،
        // والمكررة عند صفر لا تظهر (الأولى تفوز)
        val x = MotionMath.xExpression(c)
        assertTrue(x.contains("1.500000"))
        assertFalse(x.contains("9.000000"))
        assertFalse(x.contains("0.100000"))
        val scale = MotionMath.scaleExpression(c)
        assertTrue(scale.contains("3.000000"))
        assertFalse(scale.contains("99"))
        val rot = MotionMath.rotationRadExpression(c)
        assertTrue(rot.contains("360.000000"))
    }

    @Test fun cameraDurationClampedOnSplitAndFreeze() {
        val c = clip(durationMs = 20000L)
        c.motion = ClipMotion(
            camera = "zoom_in", cameraStrength = 1f,
            cameraDurationMs = 10000L
        )
        val p = project(c)
        val right = ClipOps.splitClip(p, c.id, 15000L)!!
        assertEquals(5000L, right.durationMs)
        assertEquals(5000L, right.motion!!.cameraDurationMs)
        assertEquals(10000L, c.motion!!.cameraDurationMs)
        // تجميد 2ث يرث مدة مقصوصة على مدته
        val c2 = clip(durationMs = 20000L)
        c2.motion = ClipMotion(
            camera = "zoom_in", cameraStrength = 1f,
            cameraDurationMs = 10000L
        )
        val p2 = project(c2)
        val freeze = ClipOps.freezeAt(p2, c2.id, 10000L, 2000L)!!
        assertEquals(2000L, freeze.motion!!.cameraDurationMs)
    }

    @Test fun geometryConstantOnlyOpacityVaries() {
        val c = clip()
        c.motion = ClipMotion(
            keyframes = mutableListOf(
                ClipKeyframe(0L, 0.4f, 0.6f, 0.5f, 10f, 1f),
                ClipKeyframe(8000L, 0.4f, 0.6f, 0.5f, 10f, 0f)
            )
        )
        assertTrue(MotionMath.geometryIsConstant(c))
        assertFalse(MotionMath.poseIsConstant(c))
        assertFalse(MotionMath.rotationIsZero(c))
        assertTrue(MotionMath.scaleIsConstant(c))
        c.motion!!.camera = "pan_right"
        c.motion!!.cameraStrength = 1f
        assertFalse(MotionMath.geometryIsConstant(c))
        assertTrue(MotionMath.scaleIsConstant(c))
        c.motion!!.camera = "zoom_in"
        assertFalse(MotionMath.scaleIsConstant(c))
    }
}
