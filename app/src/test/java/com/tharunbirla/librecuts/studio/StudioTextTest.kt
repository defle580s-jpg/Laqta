package com.tharunbirla.librecuts.studio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StudioTextTest {

    private fun text(
        start: Long = 1000, duration: Long = 4000
    ) = TextItem(
        text = "مرحبا بالعالم", startMs = start, durationMs = duration,
        xFrac = 0.5f, yFrac = 0.8f, sizeFrac = 0.06f
    )

    private fun projectWith(item: TextItem) = StudioProject(
        clips = mutableListOf(
            VideoClip(
                uri = "file:///v.mp4", sourceDurationMs = 8000, hasAudio = true,
                width = 640, height = 360
            )
        ),
        textItems = mutableListOf(item)
    )

    @Test fun poseOutsideBlockIsNull() {
        val item = text()
        assertNull(TextMath.poseAt(item, 999))
        assertNull(TextMath.poseAt(item, 5000)) // لحظة النهاية: غير ظاهر
        assertNotNull(TextMath.poseAt(item, 1000))
        assertNotNull(TextMath.poseAt(item, 4999))
    }

    @Test fun keyframeInterpolationAllChannels() {
        val item = text().apply {
            keyframes = mutableListOf(
                TextKeyframe(0, 0.2f, 0.3f, 1f, 0f, 0f),
                TextKeyframe(2000, 0.8f, 0.7f, 2f, 90f, 1f)
            )
        }
        val mid = TextMath.poseAt(item, 2000)!! // إزاحة 1000 = المنتصف
        assertEquals(0.5f, mid.xFrac, 0.001f)
        assertEquals(0.5f, mid.yFrac, 0.001f)
        assertEquals(1.5f, mid.scale, 0.001f)
        assertEquals(45f, mid.rotationDeg, 0.001f)
        assertEquals(0.5f, mid.opacity, 0.001f)
        // ثبات قبل أول نقطة وبعد آخرها
        assertEquals(0.2f, TextMath.basePoseAt(item, 0).xFrac, 0.001f)
        assertEquals(0.8f, TextMath.basePoseAt(item, 3999).xFrac, 0.001f)
    }

    @Test fun fadeAnimationSmooth() {
        val item = text().apply {
            animIn = "fade"; animInMs = 1000
            animOut = "fade"; animOutMs = 1000
        }
        assertEquals(0f, TextMath.poseAt(item, 1000)!!.opacity, 0.001f)
        assertEquals(0.5f, TextMath.poseAt(item, 1500)!!.opacity, 0.001f)
        assertEquals(1f, TextMath.poseAt(item, 3000)!!.opacity, 0.001f)
        assertEquals(0.5f, TextMath.poseAt(item, 4500)!!.opacity, 0.001f)
        // رتيب أثناء الدخول
        var prev = -1f
        for (t in 1000..2000 step 100) {
            val o = TextMath.poseAt(item, t.toLong())!!.opacity
            assertTrue(o >= prev)
            prev = o
        }
    }

    @Test fun slideAndZoomAnimation() {
        val slide = text().apply { animIn = "slide_up"; animInMs = 1000 }
        val atStart = TextMath.poseAt(slide, 1000)!!
        assertEquals(0.8f + TextMath.SLIDE_Y_FRAC, atStart.yFrac, 0.001f)
        assertEquals(0.8f, TextMath.poseAt(slide, 2000)!!.yFrac, 0.001f)

        val slideOut = text().apply { animOut = "slide_left"; animOutMs = 1000 }
        assertEquals(0.5f, TextMath.poseAt(slideOut, 4000)!!.xFrac, 0.001f)
        val nearEnd = TextMath.poseAt(slideOut, 4999)!!
        assertTrue(nearEnd.xFrac < 0.5f - TextMath.SLIDE_X_FRAC * 0.99f)

        val zoom = text().apply { animIn = "zoom"; animInMs = 1000 }
        val z0 = TextMath.poseAt(zoom, 1000)!!
        assertEquals(TextMath.ZOOM_MIN, z0.scale, 0.001f)
        assertEquals(0f, z0.opacity, 0.001f)
        val z1 = TextMath.poseAt(zoom, 2000)!!
        assertEquals(1f, z1.scale, 0.001f)
        assertEquals(1f, z1.opacity, 0.001f)
    }

    @Test fun opacityZeroStaysZero() {
        val item = text().apply { opacity = 0f }
        assertEquals(0f, TextMath.poseAt(item, 2000)!!.opacity, 0.001f)
        assertFalse(TextMath.isVarying(item, TextMath.Channel.OPACITY))
    }

    @Test fun splitDistributesKeyframesAndAnim() {
        val item = text().apply {
            animIn = "fade"; animInMs = 500
            animOut = "zoom"; animOutMs = 500
            keyframes = mutableListOf(
                TextKeyframe(0, 0.2f, 0.5f, 1f, 0f, 1f),
                TextKeyframe(3000, 0.8f, 0.5f, 1f, 0f, 1f)
            )
        }
        val project = projectWith(item)
        val right = TextOps.splitText(project, item.id, 3000) // إزاحة 2000
        assertNotNull(right)
        assertEquals(2, project.textItems.size)
        assertEquals(2000L, item.durationMs)
        assertEquals(2000L, right!!.durationMs)
        assertEquals(3000L, right.startMs)
        assertEquals("fade", item.animIn)
        assertEquals("none", item.animOut)
        assertEquals("none", right.animIn)
        assertEquals("zoom", right.animOut)
        // نقطة عند القطع بقيمة مستوفاة x=0.2+0.6*(2/3)=0.6 في الطرفين
        assertEquals(0.6f, item.keyframes.last().xFrac, 0.01f)
        assertEquals(0.6f, right.keyframes.first().xFrac, 0.01f)
        assertEquals(1000L, right.keyframes.last().offsetMs)
        // تقسيم عند الحافة أو مقفل يفشل
        assertNull(TextOps.splitText(project, item.id, 1050))
        item.locked = true
        assertNull(TextOps.splitText(project, item.id, 2000))
    }

    @Test fun duplicateAndTrimText() {
        val item = text().apply {
            keyframes = mutableListOf(TextKeyframe(1000, 0.5f, 0.5f, 1f, 0f, 1f))
        }
        val project = projectWith(item)
        val copy = TextOps.duplicateText(project, item.id)
        assertNotNull(copy)
        assertEquals(item.endMs, copy!!.startMs)
        assertEquals(1, copy.keyframes.size)
        copy.keyframes[0].xFrac = 0.1f
        assertEquals(0.5f, item.keyframes[0].xFrac, 0.001f) // نسخة عميقة

        // قص من اليسار يحرّك الكي فريم مع البداية
        assertTrue(TextOps.trimText(project, item.id, 1500, 5000))
        assertEquals(1500L, item.startMs)
        assertEquals(3500L, item.durationMs)
        // النقطة الأصلية تحركت مع البداية + نقطة حدود مزروعة عند الصفر
        assertTrue(item.keyframes.any { it.offsetMs == 500L })
        assertEquals(0L, item.keyframes[0].offsetMs)
        // قص يبتلع الكي فريم: تُزرع نقطة حدود بوضعها بدل قفز النص لقيمه الأساسية
        assertTrue(TextOps.trimText(project, item.id, 2500, 5000))
        assertEquals(1, item.keyframes.size)
        assertEquals(0L, item.keyframes[0].offsetMs)
        assertEquals(0.5f, TextMath.basePoseAt(item, 0).xFrac, 0.001f)
        // حد أدنى للمدة
        assertTrue(TextOps.trimText(project, item.id, 2500, 2600))
        assertEquals(TextOps.MIN_TEXT_MS, item.durationMs)
        // مقفل لا يُقصّ ولا يتحرك
        item.locked = true
        assertFalse(TextOps.trimText(project, item.id, 0, 5000))
        assertFalse(TextOps.moveText(project, item.id, 0))
    }

    @Test fun applyPoseEditWritesKeyframeWhenPresent() {
        val item = text().apply {
            keyframes = mutableListOf(
                TextKeyframe(0, 0.2f, 0.5f, 1f, 0f, 1f),
                TextKeyframe(3000, 0.8f, 0.5f, 1f, 0f, 1f)
            )
        }
        TextOps.applyPoseEdit(item, 1500, xFrac = 0.9f, opacity = 0.4f)
        assertEquals(3, item.keyframes.size)
        val pose = TextMath.basePoseAt(item, 1500)
        assertEquals(0.9f, pose.xFrac, 0.001f)
        assertEquals(0.4f, pose.opacity, 0.001f)
        // بلا كي فريم: قيم أساسية، والحجم يُطوى في sizeFrac
        val plain = text()
        TextOps.applyPoseEdit(plain, 100, xFrac = 0.3f, scale = 2f,
            referenceSizeFrac = 0.06f)
        assertEquals(0.3f, plain.xFrac, 0.001f)
        assertEquals(0.12f, plain.sizeFrac, 0.001f)
        assertTrue(plain.keyframes.isEmpty())
    }

    @Test fun setEffectiveSizeRespectsKeyframes() {
        val item = text().apply {
            keyframes = mutableListOf(TextKeyframe(0, 0.5f, 0.5f, 1f, 0f, 1f))
        }
        TextOps.setEffectiveSize(item, 0, 0.12f)
        assertEquals(0.06f, item.sizeFrac, 0.001f) // الأساسي ثابت
        assertEquals(0.12f, TextMath.effectiveSizeFrac(item, 0), 0.001f)
        val plain = text()
        TextOps.setEffectiveSize(plain, 0, 0.1f)
        assertEquals(0.1f, plain.sizeFrac, 0.001f)
    }

    @Test fun coordinateConversionRoundTrip() {
        val rect = TextMath.fitRect(1000f, 500f, 16, 9)
        // 16:9 داخل 1000x500: الارتفاع هو القيد
        assertEquals(500f, rect.height, 0.01f)
        assertEquals(500f * 16 / 9, rect.width, 0.01f)
        assertEquals((1000f - rect.width) / 2, rect.left, 0.01f)
        assertEquals(0f, rect.top, 0.01f)
        val px = TextMath.fracToPxX(rect, 0.25f)
        assertEquals(0.25f, TextMath.pxToFracX(rect, px), 0.0001f)
        val py = TextMath.fracToPxY(rect, 0.8f)
        assertEquals(0.8f, TextMath.pxToFracY(rect, py), 0.0001f)
        // عمودي 9:16
        val portrait = TextMath.fitRect(500f, 1000f, 9, 16)
        assertEquals(500f, portrait.width, 0.01f)
        assertEquals(500f * 16 / 9, portrait.height, 0.01f)
    }

    @Test fun channelExpressionsMatchMath() {
        val item = text().apply {
            animIn = "fade"; animInMs = 1000
            keyframes = mutableListOf(
                TextKeyframe(0, 0.2f, 0.5f, 1f, 0f, 0f),
                TextKeyframe(2000, 0.8f, 0.5f, 2f, 45f, 1f)
            )
        }
        val x = TextMath.channelExpression(item, TextMath.Channel.X)
        assertTrue(x.contains("if(lt(t,3.0000)")) // نقطة ثانية عند 1+2 ث
        assertTrue(x.contains("0.2000"))
        assertTrue(x.contains("0.8000"))
        val opacity = TextMath.channelExpression(item, TextMath.Channel.OPACITY)
        assertTrue(opacity.startsWith("clip("))
        assertTrue(opacity.contains("clip((t-1.0000)/1.0000,0,1)")) // تلاشي الدخول
        assertTrue(opacity.contains("3-2*")) // smoothstep
        val scale = TextMath.channelExpression(item, TextMath.Channel.SCALE)
        assertTrue(scale.startsWith("max(0.05,"))
        // متغير زمن بديل للـgeq
        val geqOpacity = TextMath.channelExpression(
            item, TextMath.Channel.OPACITY, "(N/30+1.0000)"
        )
        assertTrue(geqOpacity.contains("N/30"))
        assertFalse(geqOpacity.contains("(t-"))
    }

    @Test fun varyingDetection() {
        val plain = text()
        assertFalse(TextMath.isVarying(plain, TextMath.Channel.X))
        assertFalse(TextMath.isVarying(plain, TextMath.Channel.OPACITY))
        val faded = text().apply { animIn = "fade"; animInMs = 500 }
        assertTrue(TextMath.isVarying(faded, TextMath.Channel.OPACITY))
        assertFalse(TextMath.isVarying(faded, TextMath.Channel.SCALE))
        val zoomed = text().apply { animOut = "zoom"; animOutMs = 500 }
        assertTrue(TextMath.isVarying(zoomed, TextMath.Channel.SCALE))
        assertTrue(TextMath.isVarying(zoomed, TextMath.Channel.OPACITY))
        val kf = text().apply {
            keyframes = mutableListOf(
                TextKeyframe(0, 0.5f, 0.5f, 1f, 10f, 1f),
                TextKeyframe(1000, 0.5f, 0.5f, 1f, 10f, 1f)
            )
        }
        assertFalse(TextMath.isVarying(kf, TextMath.Channel.ROTATION))
        kf.keyframes[1].rotationDeg = 80f
        assertTrue(TextMath.isVarying(kf, TextMath.Channel.ROTATION))
    }

    @Test fun exportCommandWithAnimatedText() {
        val item = text().apply {
            animIn = "slide_up"; animInMs = 800
            keyframes = mutableListOf(
                TextKeyframe(0, 0.3f, 0.8f, 1f, 0f, 0f),
                TextKeyframe(2000, 0.7f, 0.4f, 1.5f, 30f, 1f)
            )
        }
        val project = projectWith(item)
        val render = ExportCommand.RenderedText(
            item, "/tmp/text_0.png", 400, 90, 1.5f,
            bakedRotation = false, bakedOpacity = false
        )
        val args = ExportCommand.build(
            project, listOf("/tmp/v.mp4"), emptyList(), "/tmp/out.mp4",
            textRenders = listOf(render)
        )
        val joined = args.joinToString(" ")
        assertTrue(joined.contains("-loop 1 -framerate 30 -i /tmp/text_0.png"))
        assertTrue(joined.contains("[v0]null[vbase]"))
        // نافذة النص تُقص بطولها من صفر ثم تُزاح، لا بفك إطارات ما قبل البداية
        assertTrue(joined.contains("trim=duration=4.0000"))
        assertFalse(joined.contains("trim=start=1.0000"))
        assertTrue(joined.contains("setpts=PTS-STARTPTS+1.0000/TB"))
        assertTrue(joined.contains("geq="))
        assertTrue(joined.contains("alpha(X,Y)"))
        assertTrue(joined.contains("scale=w='max(2,iw*"))
        assertTrue(joined.contains("eval=frame"))
        assertTrue(joined.contains("rotate=a='"))
        assertTrue(joined.contains("c=none"))
        assertTrue(joined.contains("overlay=x='"))
        assertTrue(joined.contains("main_w-overlay_w/2"))
        assertTrue(joined.contains("enable='gte(t,1.0000)*lt(t,5.0000)'[vout]"))
        assertTrue(args.contains("[vout]"))
    }

    @Test fun exportCommandStaticTextBaked() {
        val item = text()
        val project = projectWith(item)
        val render = ExportCommand.RenderedText(
            item, "/tmp/text_0.png", 400, 90, 1f,
            bakedRotation = true, bakedOpacity = true
        )
        val args = ExportCommand.build(
            project, listOf("/tmp/v.mp4"), emptyList(), "/tmp/out.mp4",
            textRenders = listOf(render)
        )
        val joined = args.joinToString(" ")
        assertFalse(joined.contains("geq="))
        assertFalse(joined.contains("rotate="))
        assertFalse(joined.contains("scale=w='max(2,iw*"))
        assertTrue(joined.contains("overlay=x='(0.5000)*main_w-overlay_w/2'"))
    }

    @Test fun exportCommandNoTextUnchanged() {
        val project = projectWith(text()).apply { textItems.clear() }
        val args = ExportCommand.build(
            project, listOf("/tmp/v.mp4"), emptyList(), "/tmp/out.mp4"
        )
        val joined = args.joinToString(" ")
        assertTrue(joined.contains("[v0]null[vout]"))
        assertFalse(joined.contains("overlay="))
    }

    @Test fun normalizeOldDraftTextDefaults() {
        // محاكاة Gson لمسودة 1.4: حقول جديدة صفر/null
        val old = TextItem(
            text = "قديم", startMs = 0, durationMs = 3000,
            xFrac = 0.5f, yFrac = 0.8f, sizeFrac = 0.05f,
            color = 0xFFFFFFFF.toInt(),
            fontId = "", align = "", animIn = "", animOut = "",
            opacity = 0f, lineSpacing = 0f,
            strokeWidthFrac = 0f, shadowBlurFrac = 0f, shadowColor = 0,
            animInMs = 0, animOutMs = 0
        )
        val project = projectWith(old)
        project.normalize()
        assertEquals("cairo", old.fontId)
        assertEquals("center", old.align)
        assertEquals("none", old.animIn)
        assertEquals(1f, old.opacity, 0.001f) // لا يختفي نص قديم
        assertEquals(1f, old.lineSpacing, 0.001f)
        assertEquals(500L, old.animInMs)
        // شفافية صفر مقصودة في 1.5 تبقى (lineSpacing سليم)
        val intentional = text().apply { opacity = 0f }
        projectWith(intentional).normalize()
        assertEquals(0f, intentional.opacity, 0.001f)
    }

    @Test fun exportTailBeyondMainFreezesLastFrame() {
        // نص حتى 10ث ومقطع 8ث: ذيل ثانيتين بتجميد آخر إطار
        val item = text(start = 6000, duration = 4000)
        val project = projectWith(item)
        assertEquals(10000L, project.durationMs)
        val render = ExportCommand.RenderedText(
            item, "/tmp/text_0.png", 400, 90, 1f,
            bakedRotation = true, bakedOpacity = true
        )
        val args = ExportCommand.build(
            project, listOf("/tmp/v.mp4"), emptyList(), "/tmp/out.mp4",
            textRenders = listOf(render)
        )
        val joined = args.joinToString(" ")
        assertTrue(joined.contains("[v0]null[vcat]"))
        assertTrue(joined.contains("tpad=stop_mode=clone:stop_duration=2.0000[vbase]"))
        assertTrue(args.contains("10.0000")) // -t مدة المشروع الكاملة
    }

    @Test fun newTextPlacement() {
        val atPlayhead = TextOps.newText(2000, 10000)
        assertEquals(2000L, atPlayhead.startMs)
        assertEquals(3000L, atPlayhead.durationMs)
        val nearEnd = TextOps.newText(9500, 10000)
        assertEquals(7000L, nearEnd.startMs)
        assertEquals(3000L, nearEnd.durationMs)
        val shortProject = TextOps.newText(0, 2000)
        assertEquals(2000L, shortProject.durationMs)
    }

    @Test fun upsertKeyframeExactBeatsNearbyNeighbor() {
        // نقاط 0/50/100 وتحرير عند 100: كانت نقطة 50 تُسحب فوق 100 فتضيع النقطتان
        val item = text().apply {
            keyframes = mutableListOf(
                TextKeyframe(0, 0.1f, 0.5f, 1f, 0f, 1f),
                TextKeyframe(50, 0.2f, 0.5f, 1f, 0f, 1f),
                TextKeyframe(100, 0.3f, 0.5f, 1f, 0f, 1f)
            )
        }
        TextOps.upsertKeyframe(item, 100, TextMath.Pose(0.9f, 0.5f, 1f, 0f, 1f))
        assertEquals(3, item.keyframes.size)
        assertEquals(listOf(0L, 50L, 100L), item.keyframes.map { it.offsetMs })
        assertEquals(0.2f, item.keyframes[1].xFrac, 0.001f) // الجارة لم تُمس
        assertEquals(0.9f, item.keyframes[2].xFrac, 0.001f)
        // لا إزاحات مكررة حتى لو وُجدت مسبقاً
        item.keyframes.add(TextKeyframe(100, 0.4f, 0.5f, 1f, 0f, 1f))
        TextOps.upsertKeyframe(item, 100, TextMath.Pose(0.8f, 0.5f, 1f, 0f, 1f))
        assertEquals(1, item.keyframes.count { it.offsetMs == 100L })
    }

    @Test fun trimPreservesPoseAtCutBoundary() {
        // استيفاء x من 0.2 إلى 0.8 عبر 4ث: قص اليسار عند المنتصف يثبّت x=0.5
        val item = text().apply {
            keyframes = mutableListOf(
                TextKeyframe(0, 0.2f, 0.5f, 1f, 0f, 1f),
                TextKeyframe(4000, 0.8f, 0.5f, 1f, 0f, 1f)
            )
        }
        val project = projectWith(item)
        assertTrue(TextOps.trimText(project, item.id, 3000, 5000)) // إزاحة 2000
        assertEquals(0.5f, TextMath.basePoseAt(item, 0).xFrac, 0.01f)
        assertEquals(0.8f, TextMath.basePoseAt(item, 2000).xFrac, 0.01f)
        // قص اليمين يزرع نقطة عند النهاية الجديدة بنفس الوضع
        val item2 = text().apply {
            keyframes = mutableListOf(
                TextKeyframe(0, 0.2f, 0.5f, 1f, 0f, 1f),
                TextKeyframe(4000, 0.8f, 0.5f, 1f, 0f, 1f)
            )
        }
        val project2 = projectWith(item2)
        assertTrue(TextOps.trimText(project2, item2.id, 1000, 3000))
        assertEquals(0.5f, TextMath.basePoseAt(item2, 2000).xFrac, 0.01f)
        // منزلق المدة نفس الحفاظ
        val item3 = text().apply {
            keyframes = mutableListOf(TextKeyframe(3000, 0.2f, 0.5f, 1f, 0f, 1f))
        }
        TextOps.setDuration(item3, 1000)
        assertEquals(0.2f, TextMath.basePoseAt(item3, 1000).xFrac, 0.001f)
    }

    @Test fun clampKeyframeOffsetAdjacentKeyframes() {
        val offsets = listOf(0L, 40L, 80L)
        // جارتان أقرب من ضعف الهامش: النقطة تبقى مكانها لا تعبر جارتها
        assertEquals(40L, TextOps.clampKeyframeOffset(offsets, 1, 5000, 4000))
        assertEquals(40L, TextOps.clampKeyframeOffset(offsets, 1, -5000, 4000))
        val spaced = listOf(0L, 1000L, 2000L)
        assertEquals(1950L, TextOps.clampKeyframeOffset(spaced, 1, 5000, 4000))
        assertEquals(50L, TextOps.clampKeyframeOffset(spaced, 1, -5000, 4000))
        assertEquals(0L, TextOps.clampKeyframeOffset(spaced, 0, -5000, 4000))
        assertEquals(4000L, TextOps.clampKeyframeOffset(spaced, 2, 99999, 4000))
    }

    @Test fun newTextAtOrAfterProjectEndStaysInside() {
        val atEnd = TextOps.newText(10000, 10000)
        assertEquals(7000L, atEnd.startMs)
        assertEquals(10000L, atEnd.endMs)
        val afterEnd = TextOps.newText(25000, 10000)
        assertEquals(7000L, afterEnd.startMs)
        val shortAfter = TextOps.newText(5000, 2000)
        assertEquals(0L, shortAfter.startMs)
        assertEquals(2000L, shortAfter.durationMs)
    }

    @Test fun animationLongerThanBlockCompletesInside() {
        val item = text(duration = 200).apply {
            animIn = "fade"; animInMs = 2000
            animOut = "slide_up"; animOutMs = 5000
        }
        assertEquals(200L, TextMath.effectiveAnimInMs(item))
        assertEquals(200L, TextMath.effectiveAnimOutMs(item))
        // منتصف الكتلة: تلاشي دخول نصف مكتمل بدل بقائه شبه مخفي
        val mid = TextMath.poseAt(item, 1100)!!
        assertTrue(mid.opacity > 0.4f)
        // تعبير التصدير يستخدم المدة الفعّالة نفسها
        val expr = TextMath.channelExpression(item, TextMath.Channel.OPACITY)
        assertTrue(expr.contains("/0.2000"))
        assertFalse(expr.contains("/2.0000"))
    }

    @Test fun applyPoseEditOutsideBlockWritesEdgeKeyframe() {
        val item = text().apply {
            keyframes = mutableListOf(TextKeyframe(0, 0.2f, 0.5f, 1f, 0f, 1f))
        }
        // رأس تشغيل قبل الكتلة بكثير: لا قيم أساسية ميتة
        TextOps.applyPoseEdit(item, -5000, xFrac = 0.9f)
        assertEquals(0.9f, TextMath.basePoseAt(item, 0).xFrac, 0.001f)
        assertEquals(0.5f, item.xFrac, 0.001f) // الأساسي لم يُمس عبثاً
    }

    @Test fun maxOpacityAndExportFitHelpers() {
        val invisible = text().apply { opacity = 0f; animIn = "fade"; animInMs = 500 }
        assertEquals(0f, TextMath.maxOpacity(invisible), 0.001f)
        val kfInvisible = text().apply {
            keyframes = mutableListOf(
                TextKeyframe(0, 0.5f, 0.5f, 1f, 0f, 0f),
                TextKeyframe(1000, 0.5f, 0.5f, 1f, 0f, 0f)
            )
        }
        assertEquals(0f, TextMath.maxOpacity(kfInvisible), 0.001f)
        // محتوى ضخم: العيّنة تنخفض بلا أرضية حتى يدخل الصندوق المدوّر السقف
        val fitted = TextMath.fitSupersample(20000f, 8000f, 45f, 2.5f)
        val rad = Math.toRadians(45.0)
        val boxW = (20000f * kotlin.math.cos(rad) + 8000f * kotlin.math.sin(rad)) *
            (fitted / 2.5f)
        assertTrue(boxW <= 4096.1)
        assertTrue(fitted < 1f)
        // دوران ضيق لنص عريض: صندوق ضيق لا مربع قطر
        val (ow, oh) = TextMath.rotatedOutputSize(1000, 100, 1f, 0f, 10f)
        assertTrue(ow in 1000..1030)
        assertTrue(oh in 250..290)
        val (fw, fh) = TextMath.rotatedOutputSize(1000, 100, 1f, -180f, 180f)
        assertTrue(fw >= 1004 && fh >= 1004) // دوران كامل يحتاج القطر فعلاً
    }

    @Test fun normalizeHardensCorruptDraftValues() {
        val item = text().apply {
            opacity = Float.NaN
            xFrac = Float.POSITIVE_INFINITY
            startMs = Long.MAX_VALUE
            fontId = "bogus"; animIn = "explode"; align = "diagonal"
            color = 0x00FF0000
            text = "x".repeat(600)
            keyframes = mutableListOf(
                TextKeyframe(0, Float.NaN, 0.5f, Float.NaN, 0f, Float.NaN)
            )
        }
        val twin = text().apply { id = item.id }
        val project = projectWith(item).apply { textItems.add(twin) }
        project.normalize()
        assertEquals(1f, item.opacity, 0.001f)
        assertEquals(0.5f, item.xFrac, 0.001f)
        assertEquals(StudioProject.MAX_TIMELINE_MS, item.startMs)
        assertEquals("cairo", item.fontId)
        assertEquals("none", item.animIn)
        assertEquals("center", item.align)
        assertEquals(0xFFFF0000.toInt(), item.color)
        assertEquals(500, item.text.length)
        assertEquals(1f, item.keyframes[0].scale, 0.001f)
        assertTrue(item.id != twin.id) // معرفات مكررة تُجدَّد
    }

    @Test fun draftStoreOpens14JsonAndNullElements() {
        // مسودة بصيغة 1.4: حقول النص الجديدة غائبة كلياً
        val json14 = """{"id":"p1","name":"قديم","clips":[{"id":"c1","uri":"file:///v.mp4",
            "name":"مقطع","sourceDurationMs":8000,"trimStartMs":0,"trimEndMs":0,
            "isImage":false,"hasAudio":true,"width":640,"height":360}],
            "audioClips":[],"textItems":[{"id":"t1","text":"مرحبا","startMs":0,
            "durationMs":3000,"xFrac":0.5,"yFrac":0.8,"sizeFrac":0.05,
            "color":-1,"locked":false}],"overlayItems":[],
            "originalVolume":1.0,"originalMuted":false,"duckAmount":0.6,
            "denoiseOriginal":false,"denoiseOriginalStrength":12,"coverMs":0}"""
        val opened = DraftStore.fromJson(json14)
        assertNotNull(opened)
        val item = opened!!.textItems[0]
        assertEquals(1f, item.opacity, 0.001f)
        assertEquals("cairo", item.fontId)
        assertEquals(500L, item.animInMs)
        // عناصر null داخل القوائم لا تُسقط المسودة كلها
        val withNulls = json14.replace("\"audioClips\":[]", "\"audioClips\":[null]")
            .replace("\"overlayItems\":[]", "\"overlayItems\":[null]")
        val opened2 = DraftStore.fromJson(withNulls)
        assertNotNull(opened2)
        assertTrue(opened2!!.audioClips.isEmpty())
        assertEquals(1, opened2.textItems.size)
        // ذهاب وإياب 1.5 بكي فريم وحركة
        item.animIn = "zoom"; item.animInMs = 700
        item.keyframes.add(TextKeyframe(1000, 0.3f, 0.4f, 1.5f, 30f, 0.5f))
        val roundTrip = DraftStore.fromJson(DraftStore.toJson(opened))
        assertNotNull(roundTrip)
        assertEquals("zoom", roundTrip!!.textItems[0].animIn)
        assertEquals(1, roundTrip.textItems[0].keyframes.size)
        assertEquals(30f, roundTrip.textItems[0].keyframes[0].rotationDeg, 0.001f)
    }

    @Test fun exportRotateBoxAndTinyOutputSize() {
        val item = text().apply {
            keyframes = mutableListOf(
                TextKeyframe(0, 0.5f, 0.5f, 1f, 0f, 1f),
                TextKeyframe(2000, 0.5f, 0.5f, 1f, 10f, 1f)
            )
        }
        val project = projectWith(item)
        val render = ExportCommand.RenderedText(
            item, "/tmp/text_0.png", 1000, 100, 1f,
            bakedRotation = false, bakedOpacity = true
        )
        val joined = ExportCommand.build(
            project, listOf("/tmp/v.mp4"), emptyList(), "/tmp/out.mp4",
            textRenders = listOf(render)
        ).joinToString(" ")
        // صندوق دوران ضيق لا مربع قطر 1005x1005
        assertFalse(joined.contains("ow=1005:oh=1005"))
        assertTrue(joined.contains("rotate=a="))
        // مقطع بأبعاد 1x1 لا ينتج scale=0:0
        val tiny = projectWith(text()).apply {
            clips[0].width = 1; clips[0].height = 1
        }
        assertEquals(2 to 2, ExportCommand.outputSize(tiny))
    }
}
