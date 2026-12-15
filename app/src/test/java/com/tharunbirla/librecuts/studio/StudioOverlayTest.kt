package com.tharunbirla.librecuts.studio

import com.google.gson.Gson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/**
 * اختبارات التراكب والملصقات (1.9): وضع/كي فريم/حركة،
 * هندسة قصّ، قناع، كروما، مزج، عمليات كتل، أمر تصدير
 * (ملصق/صورة/فيديو PiP/كروما/قناع/مزج/نص وموسيقى وانتقال)،
 * ومسودات 1.8.
 */
class StudioOverlayTest {

    private fun clip(
        name: String, durationMs: Long = 6000L, hasAudio: Boolean = true
    ) = VideoClip(
        uri = "file:///$name.mp4", name = name,
        sourceDurationMs = durationMs, hasAudio = hasAudio,
        width = 640, height = 360, fps = 30f
    )

    private fun sticker(
        startMs: Long = 1000L, durationMs: Long = 3000L
    ) = OverlayItem(
        name = "قلب", kind = "sticker", stickerId = "heart",
        startMs = startMs, durationMs = durationMs,
        xFrac = 0.5f, yFrac = 0.5f, scaleFrac = 0.3f
    )

    private fun videoPip(
        startMs: Long = 1000L, durationMs: Long = 3000L
    ) = OverlayItem(
        uri = "file:///pip.mp4", name = "PiP", kind = "video",
        startMs = startMs, durationMs = durationMs,
        xFrac = 0.75f, yFrac = 0.25f, scaleFrac = 0.35f,
        width = 320, height = 240, sourceDurationMs = 10000L,
        hasAudio = true
    )

    private fun projectOf(
        vararg overlays: OverlayItem
    ): StudioProject {
        val p = StudioProject(
            clips = mutableListOf(clip("main")),
            overlayItems = overlays.toMutableList()
        )
        p.normalize()
        return p
    }

    @Test fun poseOutsideAndInsideWindow() {
        val item = sticker()
        assertNull(OverlayMath.poseAt(item, 999))
        assertNull(OverlayMath.poseAt(item, 4000))
        val pose = OverlayMath.poseAt(item, 2000)!!
        assertEquals(0.5f, pose.xFrac, 0.001f)
        assertEquals(1f, pose.opacity, 0.001f)
    }

    @Test fun keyframeInterpolationAllChannels() {
        val item = sticker().apply {
            keyframes = mutableListOf(
                OverlayKeyframe(0, 0.2f, 0.3f, 1f, 0f, 1f),
                OverlayKeyframe(2000, 0.8f, 0.7f, 2f, 90f, 0.4f)
            )
        }
        val mid = OverlayMath.basePoseAt(item, 1000)
        assertEquals(0.5f, mid.xFrac, 0.001f)
        assertEquals(0.5f, mid.yFrac, 0.001f)
        assertEquals(1.5f, mid.scale, 0.001f)
        assertEquals(45f, mid.rotationDeg, 0.001f)
        assertEquals(0.7f, mid.opacity, 0.001f)
        // قبل أول نقطة وبعد آخرها تثبت القيم
        assertEquals(0.2f, OverlayMath.basePoseAt(item, -500).xFrac, 0.001f)
        assertEquals(0.8f, OverlayMath.basePoseAt(item, 9999).xFrac, 0.001f)
        assertTrue(OverlayMath.isVarying(item, OverlayMath.Channel.X))
        assertTrue(OverlayMath.isVarying(item, OverlayMath.Channel.SCALE))
        assertTrue(OverlayMath.isVarying(item, OverlayMath.Channel.ROTATION))
        assertTrue(OverlayMath.isVarying(item, OverlayMath.Channel.OPACITY))
    }

    @Test fun animInOutFadeSlideZoom() {
        val fade = sticker().apply {
            animIn = "fade"; animInMs = 1000
            animOut = "fade"; animOutMs = 1000
        }
        assertEquals(0f, OverlayMath.poseAt(fade, 1000)!!.opacity, 0.001f)
        assertEquals(0.5f, OverlayMath.poseAt(fade, 1500)!!.opacity, 0.001f)
        assertEquals(1f, OverlayMath.poseAt(fade, 2000)!!.opacity, 0.001f)
        assertEquals(0.5f, OverlayMath.poseAt(fade, 3500)!!.opacity, 0.001f)
        val slide = sticker().apply { animIn = "slide_up"; animInMs = 1000 }
        assertTrue(OverlayMath.poseAt(slide, 1000)!!.yFrac > 0.5f)
        assertEquals(0.5f, OverlayMath.poseAt(slide, 2000)!!.yFrac, 0.001f)
        val zoom = sticker().apply { animIn = "zoom"; animInMs = 1000 }
        assertEquals(
            TextMath.ZOOM_MIN,
            OverlayMath.poseAt(zoom, 1000)!!.scale, 0.001f
        )
        // حركة أطول من الكتلة تُقصّ على مدتها فتكتمل داخلها
        val short = sticker(durationMs = 400).apply {
            animIn = "fade"; animInMs = 5000
        }
        assertEquals(400L, OverlayMath.effectiveAnimInMs(short))
        assertEquals(1f, OverlayMath.poseAt(short, 1399)!!.opacity, 0.01f)
    }

    @Test fun displayGeometryAndCropAspect() {
        val item = videoPip() // 320x240 نسبة 4:3
        assertEquals(4f / 3f, OverlayMath.displayAspect(item), 0.001f)
        val (w, h) = OverlayMath.displaySizePx(item, 640, 360, 1f)
        assertEquals(224f, w, 0.1f)
        assertEquals(168f, h, 0.1f)
        // قصّ نصف العرض يضاعف النحافة
        item.cropLeft = 0.25f; item.cropRight = 0.25f
        assertEquals(2f / 3f, OverlayMath.displayAspect(item), 0.001f)
        assertTrue(OverlayMath.hasCrop(item))
        // ملصق عريض نسبته من شكله
        val arrow = sticker().apply { stickerId = "arrow_right" }
        assertEquals(1.8f, OverlayMath.sourceAspect(arrow), 0.001f)
        assertTrue(OverlayMath.STICKERS.size >= 30)
        assertTrue(OverlayMath.STICKERS.all { it.name.isNotBlank() })
        assertEquals(
            OverlayMath.STICKERS.size,
            OverlayMath.STICKERS.map { it.id }.distinct().size
        )
    }

    @Test fun maskAlphaRectCircleLinearFeather() {
        val rect = sticker().apply {
            maskType = "rect"; maskSize = 0.5f; maskFeather = 0f
        }
        assertEquals(1f, OverlayMath.maskAlphaAt(rect, 0.5f, 0.5f), 0.001f)
        assertEquals(0f, OverlayMath.maskAlphaAt(rect, 0.1f, 0.5f), 0.001f)
        assertEquals(0f, OverlayMath.maskAlphaAt(rect, 0.5f, 0.9f), 0.001f)
        val circle = sticker().apply {
            maskType = "circle"; maskSize = 1f; maskFeather = 0f
        }
        assertEquals(1f, OverlayMath.maskAlphaAt(circle, 0.5f, 0.5f), 0.001f)
        // ركن الصندوق خارج الدائرة المنقوشة
        assertEquals(0f, OverlayMath.maskAlphaAt(circle, 0.02f, 0.02f), 0.001f)
        assertEquals(1f, OverlayMath.maskAlphaAt(circle, 0.98f, 0.5f), 0.001f)
        val linear = sticker().apply {
            maskType = "linear"; maskAngleDeg = 0f
            maskPos = 0.5f; maskFeather = 0f
        }
        assertEquals(1f, OverlayMath.maskAlphaAt(linear, 0.25f, 0.5f), 0.001f)
        assertEquals(0f, OverlayMath.maskAlphaAt(linear, 0.75f, 0.5f), 0.001f)
        // خطي عمودي: الحدّ أفقي
        linear.maskAngleDeg = 90f
        assertEquals(1f, OverlayMath.maskAlphaAt(linear, 0.5f, 0.25f), 0.001f)
        assertEquals(0f, OverlayMath.maskAlphaAt(linear, 0.5f, 0.75f), 0.001f)
        // تمويه: عند الحدّ نفسه 0.5، وداخله جزئياً بين 0 و1
        val feathered = sticker().apply {
            maskType = "rect"; maskSize = 0.5f; maskFeather = 0.2f
        }
        assertEquals(
            0.5f, OverlayMath.maskAlphaAt(feathered, 0.75f, 0.5f), 0.001f
        )
        val partial = OverlayMath.maskAlphaAt(feathered, 0.77f, 0.5f)
        assertTrue(partial in 0.01f..0.49f)
        assertEquals(1f, OverlayMath.maskAlphaAt(feathered, 0.5f, 0.5f), 0.001f)
        // تعبير geq موجود فقط مع قناع
        assertNull(OverlayMath.maskGeqExpression(sticker()))
        assertNotNull(OverlayMath.maskGeqExpression(feathered))
        assertTrue(
            OverlayMath.maskGeqExpression(feathered)!!.contains("clip(")
        )
    }

    @Test fun chromaAlphaAndMapping() {
        val item = videoPip().apply {
            chromaEnabled = true
            chromaColor = 0xFF00C853.toInt()
            chromaTolerance = 0.35f
            chromaSoftness = 0.25f
        }
        // لون المفتاح نفسه شفاف، والأحمر البعيد معتم
        assertEquals(0f, OverlayMath.chromaAlpha(0, 200, 83, item), 0.001f)
        assertEquals(1f, OverlayMath.chromaAlpha(255, 0, 0, item), 0.001f)
        // تسامح أكبر يلتهم لوناً أقرب
        val near = OverlayMath.chromaAlpha(40, 190, 90, item)
        item.chromaTolerance = 0.9f
        assertTrue(OverlayMath.chromaAlpha(40, 190, 90, item) <= near)
        // بلا تفعيل لا أثر
        item.chromaEnabled = false
        assertEquals(1f, OverlayMath.chromaAlpha(0, 200, 83, item), 0.001f)
        // خرائط FFmpeg ضمن حدود colorkey
        assertTrue(OverlayMath.chromaSimilarity(0f) in 0.01..1.0)
        assertTrue(OverlayMath.chromaSimilarity(1f) in 0.01..1.0)
        assertTrue(OverlayMath.chromaBlend(1f) in 0.0..1.0)
        assertEquals("0x00C853", OverlayMath.chromaColorHex(item))
    }

    @Test fun blendChannelMath() {
        assertEquals(0.75f, OverlayMath.blendChannel("screen", 0.5f, 0.5f), 0.001f)
        assertEquals(0.25f, OverlayMath.blendChannel("multiply", 0.5f, 0.5f), 0.001f)
        assertEquals(1f, OverlayMath.blendChannel("addition", 0.7f, 0.5f), 0.001f)
        assertEquals(0.5f, OverlayMath.blendChannel("normal", 0.2f, 0.5f), 0.001f)
        // شاشة مع أسود = الأساس، ضرب مع أبيض = الأساس
        assertEquals(0.4f, OverlayMath.blendChannel("screen", 0.4f, 0f), 0.001f)
        assertEquals(0.4f, OverlayMath.blendChannel("multiply", 0.4f, 1f), 0.001f)
    }

    @Test fun splitDuplicateTrimMoveReorder() {
        val pip = videoPip().apply {
            trimStartMs = 2000
            keyframes = mutableListOf(
                OverlayKeyframe(0, 0.2f, 0.2f, 1f, 0f, 1f),
                OverlayKeyframe(2000, 0.8f, 0.8f, 1f, 0f, 1f)
            )
        }
        val p = projectOf(pip)
        val right = OverlayOps.splitOverlay(p, pip.id, 2500)!!
        assertEquals(1500L, pip.durationMs)
        assertEquals(1500L, right.durationMs)
        // مصدر الأيمن يكمل من موضع القطع لا من أوله
        assertEquals(3500L, right.trimStartMs)
        assertEquals(2000L, pip.trimStartMs)
        // وضع عند القطع محفوظ في الطرفين
        val leftEnd = OverlayMath.basePoseAt(pip, 1500)
        val rightStart = OverlayMath.basePoseAt(right, 0)
        assertEquals(leftEnd.xFrac, rightStart.xFrac, 0.001f)
        // تقسيم عند الحافة/مقفل مرفوض
        assertNull(OverlayOps.splitOverlay(p, pip.id, 1100))
        pip.locked = true
        assertNull(OverlayOps.splitOverlay(p, pip.id, 1750))
        assertNull(OverlayOps.duplicateOverlay(p, pip.id))
        pip.locked = false
        val copy = OverlayOps.duplicateOverlay(p, pip.id)!!
        assertEquals(pip.endMs, copy.startMs)
        assertFalse(copy.locked)
        // نسخة عميقة للكي فريم
        copy.keyframes.first().xFrac = 0.99f
        assertTrue(pip.keyframes.first().xFrac != 0.99f)
        // ترتيب طبقات
        val orderBefore = p.overlayItems.map { it.id }
        assertTrue(OverlayOps.reorderOverlay(p, copy.id, forward = false))
        assertTrue(p.overlayItems.map { it.id } != orderBefore)
        assertFalse(
            OverlayOps.reorderOverlay(
                p, p.overlayItems.first().id, forward = false
            )
        )
    }

    @Test fun trimEdgesRespectSourceBounds() {
        val pip = videoPip().apply { trimStartMs = 1000 }
        val p = projectOf(pip)
        // قصّ يسار للداخل يحرّك بداية المصدر
        assertTrue(OverlayOps.trimOverlay(p, pip.id, 1500, pip.endMs))
        assertEquals(1500L, pip.startMs)
        assertEquals(1500L, pip.trimStartMs)
        assertEquals(2500L, pip.durationMs)
        // تمديد يساراً لا يتجاوز بداية المصدر
        assertTrue(OverlayOps.trimOverlay(p, pip.id, 0, pip.endMs))
        assertEquals(0L, pip.trimStartMs)
        assertEquals(0L, pip.startMs)
        // تمديد يميناً لا يتجاوز نهاية المصدر (10000)
        assertTrue(
            OverlayOps.trimOverlay(p, pip.id, pip.startMs, 999_999)
        )
        assertEquals(10000L, pip.durationMs)
        // منزلق مدة بنفس الحدّ
        OverlayOps.setDuration(pip, 999_999)
        assertEquals(10000L, pip.durationMs)
        // ملصق بلا مصدر يمتد بحرية
        val st = sticker()
        val p2 = projectOf(st)
        assertTrue(OverlayOps.trimOverlay(p2, st.id, st.startMs, 20000))
        assertEquals(19000L, st.durationMs)
    }

    @Test fun poseEditWithAndWithoutKeyframes() {
        val item = sticker()
        OverlayOps.applyPoseEdit(
            item, 0, xFrac = 0.3f, scale = 2f,
            referenceScaleFrac = 0.3f, opacity = 0.5f
        )
        assertEquals(0.3f, item.xFrac, 0.001f)
        assertEquals(0.6f, item.scaleFrac, 0.001f)
        assertEquals(0.5f, item.opacity, 0.001f)
        // بوجود كي فريم تُكتب نقطة عند رأس التشغيل
        OverlayOps.upsertKeyframe(
            item, 0, OverlayMath.basePoseAt(item, 0)
        )
        OverlayOps.applyPoseEdit(item, 1500, xFrac = 0.9f)
        assertEquals(2, item.keyframes.size)
        assertEquals(0.9f, OverlayMath.basePoseAt(item, 1500).xFrac, 0.001f)
        // دمج نقطة قريبة لا تكرار إزاحة
        OverlayOps.upsertKeyframe(
            item, 1530, OverlayMath.basePoseAt(item, 1530)
        )
        assertEquals(2, item.keyframes.size)
        assertTrue(OverlayOps.removeKeyframeNear(item, 1500))
        assertEquals(1, item.keyframes.size)
        // حجم فعّال مع كي فريم
        OverlayOps.setEffectiveScaleFrac(item, 0, 0.3f)
        assertEquals(
            0.3f,
            item.scaleFrac * OverlayMath.basePoseAt(item, 0).scale,
            0.01f
        )
    }

    @Test fun placementAvoidsTailExtension() {
        // عند نهاية المشروع تنتهي الكتلة عند النهاية
        val (start, dur) = OverlayOps.placement(5900, 6000, 3000)
        assertEquals(6000L, start + dur)
        // داخل المشروع تُقصّ على البقية
        val (s2, d2) = OverlayOps.placement(4000, 6000, 3000)
        assertEquals(4000L, s2)
        assertEquals(2000L, d2)
        val item = OverlayOps.newSticker("heart", 1000, 6000)
        assertEquals("sticker", item.kind)
        assertEquals(3000L, item.durationMs)
    }

    @Test fun exportCommandStickerImagePipChromaMaskBlend() {
        val st = sticker().apply {
            rotationDeg = 30f
            opacity = 0.8f
            animIn = "fade"; animInMs = 500
        }
        val pip = videoPip(startMs = 2000).apply {
            chromaEnabled = true
            maskType = "circle"; maskSize = 0.9f; maskFeather = 0.15f
            blendMode = "screen"
            volume = 0.7f
            cropLeft = 0.1f
            keyframes = mutableListOf(
                OverlayKeyframe(0, 0.7f, 0.3f, 1f, 0f, 1f),
                OverlayKeyframe(3000, 0.3f, 0.7f, 1.5f, 45f, 0.6f)
            )
        }
        val img = OverlayItem(
            uri = "file:///photo.jpg", name = "صورة", kind = "image",
            startMs = 500, durationMs = 2000, scaleFrac = 0.4f,
            width = 800, height = 600, blendMode = "multiply"
        )
        val p = projectOf(st, pip, img)
        p.audioClips.add(
            AudioClip(
                uri = "file:///music.mp3", name = "موسيقى",
                sourceDurationMs = 6000, startMs = 0
            )
        )
        val text = TextItem(
            text = "نص", startMs = 1000, durationMs = 2000
        )
        p.textItems.add(text)
        val args = ExportCommand.build(
            p,
            clipInputs = listOf("main.mp4"),
            audioInputs = listOf("music.mp3"),
            outputPath = "out.mp4",
            textRenders = listOf(
                ExportCommand.RenderedText(
                    text, "text.png", 200, 60, 1f,
                    bakedRotation = true, bakedOpacity = true
                )
            ),
            overlayInputs = listOf(
                ExportCommand.OverlayInput(st, "sticker.png", 256, 256),
                ExportCommand.OverlayInput(pip, "pip.mp4", 320, 240),
                ExportCommand.OverlayInput(img, "photo.jpg", 800, 600)
            )
        )
        val joined = args.joinToString(" ")
        // مداخل: رئيسي، موسيقى، ملصق/صورة بحلقة، PiP، نص
        assertTrue(joined.contains("-loop 1 -framerate 30 -i sticker.png"))
        assertTrue(joined.contains("-i pip.mp4"))
        assertTrue(joined.contains("-loop 1 -framerate 30 -i photo.jpg"))
        val fc = args[args.indexOf("-filter_complex") + 1]
        // ملصق: دوران وشفافية متغيرة geq وتركيب overlay بنافذة
        assertTrue(fc.contains("rotate=a="))
        assertTrue(fc.contains("geq="))
        assertTrue(fc.contains("enable='gte(t,1.0000)*lt(t,4.0000)'"))
        // PiP: قصّ مصدر وتراكب وكروما وقناع ومزج شاشة
        assertTrue(fc.contains("trim=start=0.0000:duration=3.0000"))
        assertTrue(fc.contains("crop=w='max(2,iw*0.9000)'"))
        assertTrue(fc.contains("colorkey=color=0x00C853"))
        assertTrue(fc.contains("blend=all_mode=screen"))
        assertTrue(fc.contains("alphamerge"))
        assertTrue(fc.contains("scale=w='max(2,"))
        assertTrue(fc.contains("eval=frame"))
        // صورة: مزج ضرب
        assertTrue(fc.contains("blend=all_mode=multiply"))
        // صوت PiP في الخلط بمستواه وموضعه
        assertTrue(fc.contains("volume=0.7000"))
        assertTrue(fc.contains("adelay=2000|2000"))
        assertTrue(fc.contains("[ova1]"))
        // النص فوق التراكب: مدخله بعد مداخل التراكب وتركيبه أخيراً
        assertTrue(fc.indexOf("[txt0]") > fc.indexOf("[ov2]") ||
            fc.contains("[vov]"))
        assertTrue(fc.contains("[vout]"))
        // بلا تراكب يبقى الأمر كما كان (لا فلاتر تراكب)
        val plain = ExportCommand.build(
            StudioProject(clips = mutableListOf(clip("main"))),
            listOf("main.mp4"), emptyList(), "out.mp4"
        ).joinToString(" ")
        assertFalse(plain.contains("colorkey"))
        assertFalse(plain.contains("[ov"))
    }

    @Test fun exportInvisibleOverlayKeepsAudioOnly() {
        val pip = videoPip().apply { opacity = 0f }
        val p = projectOf(pip)
        val args = ExportCommand.build(
            p, listOf("main.mp4"), emptyList(), "out.mp4",
            overlayInputs = listOf(
                ExportCommand.OverlayInput(pip, "pip.mp4", 320, 240)
            )
        )
        val fc = args[args.indexOf("-filter_complex") + 1]
        // لا تركيب فيديو لكن الصوت يبقى
        assertFalse(fc.contains("[ov0]"))
        assertTrue(fc.contains("[ova0]"))
        // مكتوم: لا صوت أيضاً
        pip.muted = true
        val args2 = ExportCommand.build(
            p, listOf("main.mp4"), emptyList(), "out.mp4",
            overlayInputs = listOf(
                ExportCommand.OverlayInput(pip, "pip.mp4", 320, 240)
            )
        )
        val fc2 = args2[args2.indexOf("-filter_complex") + 1]
        assertFalse(fc2.contains("[ova0]"))
    }

    @Test fun exportWithTransitionFilterTextMusic() {
        val a = clip("a", 4000).apply {
            transitionAfter = ClipTransition("fade", 1000, true)
            color = ColorGrade(presetId = "warm", presetStrength = 0.8f)
        }
        val b = clip("b", 4000)
        val p = StudioProject(
            clips = mutableListOf(a, b),
            overlayItems = mutableListOf(sticker(startMs = 2500))
        )
        p.normalize()
        val args = ExportCommand.build(
            p, listOf("a.mp4", "b.mp4"), emptyList(), "out.mp4",
            overlayInputs = listOf(
                ExportCommand.OverlayInput(
                    p.overlayItems[0], "sticker.png", 256, 256
                )
            )
        )
        val fc = args[args.indexOf("-filter_complex") + 1]
        assertTrue(fc.contains("[vb0]")) // قطعة حدّ انتقال
        assertTrue(fc.contains("[ov0]"))
        // مدة المشروع بعد خصم تداخل الانتقال
        assertEquals(7000L, p.durationMs)
        assertTrue(args.contains("7.0000"))
    }

    @Test fun draft18OpensSafelyAndRoundTrip19() {
        // مسودة 1.8: تراكب بالحقول القديمة فقط
        val json18 = """
        {"id":"p1","name":"مشروع","clips":[
          {"id":"c1","uri":"file:///a.mp4","name":"a",
           "sourceDurationMs":6000,"width":640,"height":360,
           "speed":1.0,"volume":1.0}],
         "audioClips":[],"textItems":[],
         "overlayItems":[
          {"id":"o1","uri":"","name":"تراكب","startMs":1000,
           "durationMs":3000,"xFrac":0.5,"yFrac":0.5,
           "scaleFrac":0.4,"rotationDeg":0,"opacity":1,
           "locked":false},
          {"id":"o2","uri":"file:///x.jpg","name":"صورة",
           "startMs":0,"durationMs":2000,"xFrac":0.5,"yFrac":0.5,
           "scaleFrac":0.4,"rotationDeg":0,"opacity":1,
           "locked":false}],
         "originalVolume":1.0,"duckAmount":0.6}
        """.trimIndent()
        val restored = DraftStore.fromJson(json18)
        assertNotNull(restored)
        assertEquals(2, restored!!.overlayItems.size)
        val legacy = restored.overlayItems[0]
        assertEquals("sticker", legacy.kind)
        assertEquals("heart", legacy.stickerId)
        assertEquals(1f, legacy.volume, 0.001f)
        assertEquals(1f, legacy.maskSize, 0.001f)
        assertEquals("image", restored.overlayItems[1].kind)
        // ذهاب وإياب 1.9 بكل الحقول
        val pip = videoPip().apply {
            chromaEnabled = true
            maskType = "linear"; maskAngleDeg = 45f; maskPos = 0.7f
            blendMode = "addition"
            cropTop = 0.1f
            animIn = "zoom"; animOut = "slide_left"
            keyframes = mutableListOf(
                OverlayKeyframe(0, 0.2f, 0.2f, 1f, 0f, 1f),
                OverlayKeyframe(1500, 0.8f, 0.6f, 1.4f, 30f, 0.7f)
            )
        }
        val p = projectOf(pip)
        val back = DraftStore.fromJson(DraftStore.toJson(p))!!
        val item = back.overlayItems.single()
        assertEquals("video", item.kind)
        assertTrue(item.chromaEnabled)
        assertEquals("linear", item.maskType)
        assertEquals(45f, item.maskAngleDeg, 0.001f)
        assertEquals("addition", item.blendMode)
        assertEquals(2, item.keyframes.size)
        assertEquals("zoom", item.animIn)
        // JSON خام بـGson لا يفقد الحقول
        assertTrue(Gson().toJson(p).contains("chromaEnabled"))
    }

    @Test fun normalizeCorruptOverlayValues() {
        val bad = OverlayItem(
            uri = "file:///pip.mp4", kind = "unknown_kind",
            startMs = Long.MAX_VALUE / 2, durationMs = -5,
            xFrac = Float.NaN, scaleFrac = -1f, opacity = 5f,
            cropLeft = 0.9f, cropRight = 0.9f,
            maskType = "hexagon_mask", maskSize = 0f,
            blendMode = "vivid", chromaTolerance = Float.NaN,
            animIn = "spin", volume = 99f,
            keyframes = mutableListOf(
                OverlayKeyframe(-100, Float.NaN, 0f, 0f, 0f, 2f),
                OverlayKeyframe(999_999, 0f, 0f, 1f, 0f, 1f)
            )
        )
        val noUri = OverlayItem(uri = "", kind = "video", name = "شبح")
        val p = StudioProject(
            clips = mutableListOf(clip("main")),
            overlayItems = mutableListOf(bad, noUri)
        )
        p.normalize()
        // فيديو بلا uri يُسقط، والتالف يُقصّ بأمان
        assertEquals(1, p.overlayItems.size)
        val item = p.overlayItems.single()
        assertEquals("image", item.kind)
        assertTrue(item.startMs in 0..StudioProject.MAX_TIMELINE_MS)
        assertTrue(item.durationMs >= 200)
        assertTrue(item.xFrac.isFinite())
        assertTrue(item.scaleFrac in 0.02f..2f)
        assertTrue(item.opacity in 0f..1f)
        assertTrue(item.cropLeft + item.cropRight <= 0.95f + 0.001f)
        assertEquals("none", item.maskType)
        assertEquals("normal", item.blendMode)
        assertEquals("none", item.animIn)
        assertTrue(item.volume in 0f..2f)
        assertTrue(item.keyframes.all {
            it.offsetMs in 0..item.durationMs && it.xFrac.isFinite()
        })
        assertTrue(abs(p.durationMs) < Long.MAX_VALUE / 4)
    }

    @Test fun channelExpressionMatchesPose() {
        val item = sticker().apply {
            animIn = "fade"; animInMs = 1000
            keyframes = mutableListOf(
                OverlayKeyframe(0, 0.2f, 0.5f, 1f, 0f, 1f),
                OverlayKeyframe(2000, 0.8f, 0.5f, 1f, 0f, 0.5f)
            )
        }
        val xExpr = OverlayMath.channelExpression(
            item, OverlayMath.Channel.X
        )
        assertTrue(xExpr.contains("0.2000"))
        assertTrue(xExpr.contains("0.8000"))
        val opacityExpr = OverlayMath.channelExpression(
            item, OverlayMath.Channel.OPACITY
        )
        assertTrue(opacityExpr.startsWith("clip("))
        // تعبير geq بزمن N
        val geqExpr = OverlayMath.channelExpression(
            item, OverlayMath.Channel.OPACITY, "(N/30+1.0000)"
        )
        assertTrue(geqExpr.contains("N/30"))
    }

    @Test fun exportConstantKeyframeScaleAndMaskOpacity() {
        // كي فريم وحيد بحجم مضاعف: التصدير كان يتجاهله
        val st = sticker().apply {
            keyframes = mutableListOf(
                OverlayKeyframe(0, 0.5f, 0.5f, 2f, 0f, 1f)
            )
        }
        val p = projectOf(st)
        val fc = ExportCommand.build(
            p, listOf("main.mp4"), emptyList(), "out.mp4",
            overlayInputs = listOf(
                ExportCommand.OverlayInput(st, "sticker.png", 256, 256)
            )
        ).let { it[it.indexOf("-filter_complex") + 1] }
        // عرض أساسي 0.3*640=192 مضروباً في 2 = 384
        assertTrue(fc.contains("scale=384:384"))
        // قناع + شفافية ثابتة: الشفافية كانت تُنسى مع geq القناع
        val masked = sticker().apply {
            maskType = "circle"; opacity = 0.5f
        }
        val p2 = projectOf(masked)
        val fc2 = ExportCommand.build(
            p2, listOf("main.mp4"), emptyList(), "out.mp4",
            overlayInputs = listOf(
                ExportCommand.OverlayInput(masked, "sticker.png", 256, 256)
            )
        ).let { it[it.indexOf("-filter_complex") + 1] }
        assertTrue(fc2.contains("*0.5000"))
        assertFalse(fc2.contains("colorchannelmixer"))
    }

    @Test fun exportHugeScaleCappedAndGifLoops() {
        val huge = sticker().apply {
            scaleFrac = 2f
            keyframes = mutableListOf(
                OverlayKeyframe(0, 0.5f, 0.5f, 5f, 0f, 1f),
                OverlayKeyframe(2000, 0.5f, 0.5f, 5f, 0f, 1f)
            )
        }
        val gif = OverlayItem(
            uri = "file:///a.gif", name = "gif", kind = "gif",
            startMs = 0, durationMs = 3000, width = 100, height = 100,
            sourceDurationMs = 1000
        )
        val p = projectOf(huge, gif)
        val args = ExportCommand.build(
            p, listOf("main.mp4"), emptyList(), "out.mp4",
            overlayInputs = listOf(
                ExportCommand.OverlayInput(huge, "sticker.png", 256, 256),
                ExportCommand.OverlayInput(gif, "a.gif", 100, 100)
            )
        )
        val joined = args.joinToString(" ")
        assertTrue(joined.contains("-stream_loop -1 -i a.gif"))
        val fc = args[args.indexOf("-filter_complex") + 1]
        // لا أبعاد تحجيم فوق سقف 4096
        val scaleDims = Regex("scale=(\\d+):(\\d+)").findAll(fc)
            .flatMap { listOf(it.groupValues[1], it.groupValues[2]) }
            .map { it.toInt() }.toList()
        assertTrue(scaleDims.isNotEmpty())
        assertTrue(scaleDims.all { it <= 4096 })
    }

    @Test fun splitInsideFadeKeepsAppearance() {
        val item = sticker().apply {
            animIn = "fade"; animInMs = 2000
            animOut = "fade"; animOutMs = 1000
        }
        val p = projectOf(item)
        // عند 1500 من بدايتها (1000+500) التلاشي جزئي
        val before = OverlayMath.poseAt(item, 1500)!!.opacity
        assertTrue(before in 0.01f..0.99f)
        val right = OverlayOps.splitOverlay(p, item.id, 1500)!!
        val leftEnd = OverlayMath.poseAt(item, 1499)!!.opacity
        val rightStart = OverlayMath.poseAt(right, 1500)!!.opacity
        assertEquals(before, rightStart, 0.02f)
        assertEquals(before, leftEnd, 0.02f)
        // الحركة خُبزت كي فريم فلا مضاعفة ولا بقاء تلاشي مزدوج
        assertEquals("none", item.animIn)
        assertEquals("none", right.animOut)
        // نهاية الأيمن تلاشت كلياً كما الأصل
        assertTrue(OverlayMath.poseAt(right, 3999)!!.opacity < 0.05f)
    }

    @Test fun effectiveScaleRescalesBaseAndLockedGuards() {
        val item = sticker().apply {
            scaleFrac = 0.02f
            keyframes = mutableListOf(
                OverlayKeyframe(0, 0.5f, 0.5f, 1f, 0f, 1f),
                OverlayKeyframe(2000, 0.5f, 0.5f, 2f, 0f, 1f)
            )
        }
        OverlayOps.setEffectiveScaleFrac(item, 0, 2f)
        assertEquals(
            2f, item.scaleFrac * OverlayMath.basePoseAt(item, 0).scale,
            0.01f
        )
        // وضع الطرف الآخر الفعّال لم يتغير (0.02*2=0.04)
        assertEquals(
            0.04f,
            item.scaleFrac * OverlayMath.basePoseAt(item, 2000).scale,
            0.01f
        )
        item.locked = true
        val dur = item.durationMs
        OverlayOps.setDuration(item, 5000)
        assertEquals(dur, item.durationMs)
        OverlayOps.applyPoseEdit(item, 0, xFrac = 0.1f)
        assertTrue(OverlayMath.basePoseAt(item, 0).xFrac != 0.1f)
        assertFalse(OverlayOps.removeKeyframeNear(item, 0))
    }

    @Test fun trimBothEdgesRespectsSourceAndNormalizeCaps() {
        val pip = videoPip().apply { trimStartMs = 1000 }
        val p = projectOf(pip)
        // تحريك الحافتين معاً لا يتجاوز نهاية المصدر
        assertTrue(OverlayOps.trimOverlay(p, pip.id, 2000, 999_999))
        assertTrue(pip.trimStartMs + pip.durationMs <= 10000L)
        // كي فريم فوق السقف: تخفيض عيّنة يحفظ الطرفين
        val many = sticker(durationMs = 600_000).apply {
            keyframes = (0..999).map {
                OverlayKeyframe(it * 500L, 0.5f, 0.5f, 1f, 0f, 1f)
            }.toMutableList()
        }
        val p2 = StudioProject(
            clips = mutableListOf(clip("main")),
            overlayItems = mutableListOf(many)
        )
        p2.normalize()
        assertTrue(many.keyframes.size <= 256)
        assertEquals(0L, many.keyframes.first().offsetMs)
        assertEquals(999 * 500L, many.keyframes.last().offsetMs)
        // سقف طبقات مسودة مصنوعة
        val p3 = StudioProject(
            clips = mutableListOf(clip("main")),
            overlayItems = (1..400).map { sticker() }.toMutableList()
        )
        p3.normalize()
        assertEquals(256, p3.overlayItems.size)
    }
}
