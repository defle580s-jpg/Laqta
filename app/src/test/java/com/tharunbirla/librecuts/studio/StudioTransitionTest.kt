package com.tharunbirla.librecuts.studio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/**
 * اختبارات الانتقالات (1.8): نموذج تداخل، قصّ على الحواف،
 * زمن نافذة، وضع طبقات، كسب صوت، عمليات مقاطع، أمر تصدير،
 * ومسودات 1.7.
 */
class StudioTransitionTest {

    private fun clip(
        name: String,
        durationMs: Long = 4000L,
        image: Boolean = false,
        hasAudio: Boolean = true
    ) = VideoClip(
        uri = "file:///$name.${if (image) "jpg" else "mp4"}",
        name = name,
        sourceDurationMs = durationMs,
        isImage = image,
        hasAudio = hasAudio && !image,
        width = 640, height = 360, fps = 30f
    )

    private fun projectOf(vararg clips: VideoClip) =
        StudioProject(clips = clips.toMutableList())

    private fun withTransition(
        clip: VideoClip, type: String = "fade", durationMs: Long = 1000L,
        crossfade: Boolean = true
    ): VideoClip = clip.apply {
        transitionAfter = ClipTransition(type, durationMs, crossfade)
    }

    @Test fun overlapModelShortensMainDuration() {
        val p = projectOf(
            withTransition(clip("a"), durationMs = 1000),
            withTransition(clip("b"), durationMs = 500),
            clip("c")
        )
        // 4000*3 - 1000 - 500
        assertEquals(10500L, p.mainDurationMs)
        assertEquals(0L, p.clipStartMs(0))
        assertEquals(3000L, p.clipStartMs(1))
        assertEquals(6500L, p.clipStartMs(2))
        // بلا انتقال افتراضياً: المدة مجموع المقاطع
        val plain = projectOf(clip("a"), clip("b"))
        assertEquals(8000L, plain.mainDurationMs)
        assertNull(TransitionMath.windowAt(plain, 4000))
    }

    @Test fun windowAtFindsBoundaryAndProgress() {
        val p = projectOf(
            withTransition(clip("a"), type = "slide_left", durationMs = 1000),
            clip("b")
        )
        assertNull(TransitionMath.windowAt(p, 2999))
        val start = TransitionMath.windowAt(p, 3000)
        assertNotNull(start)
        assertEquals(0, start!!.index)
        assertEquals(3000L, start.startMs)
        assertEquals(0.0, start.u, 0.0001)
        val mid = TransitionMath.windowAt(p, 3500)!!
        assertEquals(0.5, mid.u, 0.0001)
        assertEquals(0.5, mid.p, 0.0001)
        assertEquals("slide_left", mid.type)
        assertNull(TransitionMath.windowAt(p, 4000))
        // locateMain داخل النافذة يعيد الصادرة حتى نهايتها
        assertEquals(0 to 3500L, p.locateMain(3500))
        assertEquals(1 to 1000L, p.locateMain(4000))
    }

    @Test fun effectiveDurationClampedToClipsAndNeighbors() {
        // مقطع أيمن قصير يقصّ المدة
        val short = projectOf(
            withTransition(clip("a"), durationMs = 2000),
            clip("b", durationMs = 600)
        )
        assertEquals(600L, TransitionMath.effectiveDurationMs(short, 0))
        // مقطع أوسط: الانتقالان لا يتداخلان عليه، الأسبق له الأولوية
        val middle = projectOf(
            withTransition(clip("a"), durationMs = 2000),
            withTransition(clip("b", durationMs = 1500), durationMs = 2000),
            clip("c")
        )
        val eff = TransitionMath.effectiveDurations(middle)
        assertEquals(1500L, eff[0])
        assertEquals(0L, eff[1])
        assertEquals(1500L, TransitionMath.maxDurationMs(middle, 0))
        assertEquals(0L, TransitionMath.maxDurationMs(middle, 1))
        // مدة قصوى على مقطع قصير: فعّالة بمدة المقطع كاملة
        val maxed = projectOf(
            withTransition(clip("a", durationMs = 300), durationMs = 2000),
            clip("b", durationMs = 300)
        )
        assertEquals(300L, TransitionMath.effectiveDurationMs(maxed, 0))
        assertEquals(300L, maxed.mainDurationMs)
    }

    @Test fun tinyEffectiveBecomesNoneAndLeftoverGuarded() {
        // بقية وسطى أصغر من إطار تُحمى بقصّ الانتقال
        val p = projectOf(
            withTransition(clip("a", durationMs = 1000), durationMs = 990),
            clip("b")
        )
        val eff = TransitionMath.effectiveDurationMs(p, 0)
        assertEquals(1000L - TransitionMath.MIN_EFFECTIVE_MS, eff)
        // انتقال لا يترك إلا أقل من إطار من الطرفين يلغى
        val tiny = projectOf(
            withTransition(clip("a", durationMs = 100), durationMs = 2000),
            withTransition(clip("b", durationMs = 100), durationMs = 2000),
            clip("c", durationMs = 100)
        )
        val effs = TransitionMath.effectiveDurations(tiny)
        assertTrue(effs[0] in 34..100)
        assertEquals(0L, effs[1])
    }

    @Test fun smoothstepAndPoses() {
        assertEquals(0.0, TransitionMath.smoothstep(0.0), 0.0001)
        assertEquals(1.0, TransitionMath.smoothstep(1.0), 0.0001)
        assertEquals(0.5, TransitionMath.smoothstep(0.5), 0.0001)
        assertTrue(TransitionMath.smoothstep(0.25) < 0.25)
        // تلاشي: واردة شفافة ثم كاملة
        assertEquals(0f, TransitionMath.poseAt("fade", 0.0).incoming.alpha)
        assertEquals(1f, TransitionMath.poseAt("fade", 1.0).incoming.alpha)
        // انزلاق لليسار: واردة من اليمين
        assertEquals(1f, TransitionMath.poseAt("slide_left", 0.0).incoming.txFrac)
        assertEquals(0f, TransitionMath.poseAt("slide_left", 1.0).incoming.txFrac)
        // دفع: الطبقتان تتحركان
        val push = TransitionMath.poseAt("push_left", 0.5)
        assertEquals(-0.5f, push.outgoing.txFrac)
        assertEquals(0.5f, push.incoming.txFrac)
        // أسود: حجاب كامل عند المنتصف والواردة تظهر تحته
        val black = TransitionMath.poseAt("fadeblack", 0.5)
        assertEquals(1f, black.shadeAlpha)
        assertFalse(black.shadeWhite)
        assertEquals(0f, TransitionMath.poseAt("fadeblack", 0.25).incoming.alpha)
        assertEquals(1f, TransitionMath.poseAt("fadeblack", 0.75).incoming.alpha)
        assertTrue(TransitionMath.poseAt("fadewhite", 0.5).shadeWhite)
        // مسح ودائرة
        assertNotNull(TransitionMath.poseAt("wipe_right", 0.5).incoming.clipFrac)
        assertEquals(
            0.5f, TransitionMath.poseAt("circle", 0.5).incoming.circleFrac!!
        )
        // كل الأنواع معرّفة بأسماء عربية
        assertTrue(TransitionMath.TYPES.size >= 20)
        assertTrue(TransitionMath.TYPES.all { it.name.isNotBlank() })
    }

    @Test fun audioCrossfadeGainsAndHardCut() {
        val p = projectOf(
            withTransition(clip("a"), durationMs = 1000),
            clip("b")
        )
        val (outMid, inMid) = TransitionMath.originalGainsAt(p, 3500)
        assertEquals(0, outMid.first)
        assertEquals(1, inMid.first)
        // cos/sin عند المنتصف = afade qsin في التصدير
        assertEquals(0.7071f, outMid.second, 0.001f)
        assertEquals(0.7071f, inMid.second, 0.001f)
        val (outStart, inStart) = TransitionMath.originalGainsAt(p, 3000)
        assertEquals(1f, outStart.second, 0.001f)
        assertEquals(0f, inStart.second, 0.001f)
        // قطع عند المنتصف بلا تلاشٍ
        val hard = projectOf(
            withTransition(clip("a"), durationMs = 1000, crossfade = false),
            clip("b")
        )
        assertEquals(1f, TransitionMath.originalGainsAt(hard, 3400).first.second)
        assertEquals(0f, TransitionMath.originalGainsAt(hard, 3400).second.second)
        assertEquals(0f, TransitionMath.originalGainsAt(hard, 3600).first.second)
        assertEquals(1f, TransitionMath.originalGainsAt(hard, 3600).second.second)
        // صامت/صورة: التلاشي لا ينكسر والكسب صفر لجهته
        val silent = projectOf(
            withTransition(clip("a", hasAudio = false), durationMs = 1000),
            clip("b", image = true)
        )
        val gains = TransitionMath.originalGainsAt(silent, 3500)
        assertEquals(0f, gains.first.second)
        assertEquals(0f, gains.second.second)
        // خارج النافذة: كسب المقطع الحالي فقط
        val outside = TransitionMath.originalGainsAt(p, 1000)
        assertEquals(0 to 1f, outside.first)
        assertEquals(-1 to 0f, outside.second)
    }

    @Test fun clipOpsTransitionSemantics() {
        // تقسيم: الأيمن يرث الانتقال وبين النصفين لا شيء
        val split = projectOf(
            withTransition(clip("a"), type = "circle", durationMs = 800),
            clip("b")
        )
        val right = ClipOps.splitClip(split, split.clips[0].id, 2000)
        assertNotNull(right)
        assertNull(split.clips[0].transitionAfter)
        assertEquals("circle", split.clips[1].transitionAfter?.type)
        // تكرار: النسخة ترث وبين الأصل ونسخته لا شيء
        val dup = projectOf(
            withTransition(clip("a"), durationMs = 800), clip("b")
        )
        ClipOps.duplicateClip(dup, dup.clips[0].id)
        assertNull(dup.clips[0].transitionAfter)
        assertNotNull(dup.clips[1].transitionAfter)
        // حذف: انتقال السابق يُمسح
        val del = projectOf(
            withTransition(clip("a"), durationMs = 800),
            clip("b"), clip("c")
        )
        ClipOps.deleteClip(del, del.clips[1].id)
        assertNull(del.clips[0].transitionAfter)
        // إضافة بينهما: الانتقال ينتقل للمُدخل
        val add = projectOf(
            withTransition(clip("a"), durationMs = 800), clip("b")
        )
        ClipOps.addClip(add, clip("x"), add.clips[0].id)
        assertNull(add.clips[0].transitionAfter)
        assertNotNull(add.clips[1].transitionAfter)
        // ترتيب: الحدود المتأثرة تُمسح
        val move = projectOf(
            withTransition(clip("a"), durationMs = 800),
            withTransition(clip("b"), durationMs = 800),
            clip("c")
        )
        ClipOps.moveClip(move, move.clips[0].id, 2)
        // الترتيب صار b,c,a: حدّ b→c لم يتغير فيبقى انتقاله،
        // وانتقال المنقول وحدّ موضعه الجديد يُمسحان
        assertEquals("b", move.clips[0].name)
        assertNotNull(move.clips[0].transitionAfter)
        assertNull(move.clips[1].transitionAfter)
        assertNull(move.clips[2].transitionAfter)
        // قفل: تقسيم/تكرار/حذف المقفل مرفوض فلا يمس انتقاله
        val locked = projectOf(
            withTransition(clip("a").apply { locked = true }, durationMs = 800),
            clip("b")
        )
        assertNull(ClipOps.splitClip(locked, locked.clips[0].id, 2000))
        assertNotNull(locked.clips[0].transitionAfter)
    }

    @Test fun draft17OpensAndRoundTrips() {
        // مسودة 1.7 بلا حقل الانتقال
        val old = """
            {"id":"draft17","name":"قديم","clips":[
              {"id":"c1","uri":"file:///a.mp4","name":"a",
               "sourceDurationMs":4000,"trimStartMs":0,"trimEndMs":0,
               "isImage":false,"hasAudio":true,"width":640,"height":360,
               "speed":1.0,"speedPoints":[],"reversed":false,
               "freezeDurationMs":0,"volume":1.0,"muted":false,
               "locked":false,"fps":30.0},
              {"id":"c2","uri":"file:///b.mp4","name":"b",
               "sourceDurationMs":4000,"trimStartMs":0,"trimEndMs":0,
               "isImage":false,"hasAudio":true,"width":640,"height":360,
               "speed":1.0,"speedPoints":[],"reversed":false,
               "freezeDurationMs":0,"volume":1.0,"muted":false,
               "locked":false,"fps":30.0}],
             "audioClips":[],"textItems":[],"overlayItems":[],
             "originalVolume":1.0,"originalMuted":false,"duckAmount":0.6}
        """.trimIndent()
        val restored = DraftStore.fromJson(old)
        assertNotNull(restored)
        assertEquals(2, restored!!.clips.size)
        assertNull(restored.clips[0].transitionAfter)
        assertEquals(8000L, restored.mainDurationMs)
        // ذهاب وإياب 1.8
        restored.clips[0].transitionAfter =
            ClipTransition("wipe_left", 1200, audioCrossfade = false)
        val again = DraftStore.fromJson(DraftStore.toJson(restored))!!
        assertEquals("wipe_left", again.clips[0].transitionAfter?.type)
        assertEquals(1200L, again.clips[0].transitionAfter?.durationMs)
        assertFalse(again.clips[0].transitionAfter!!.audioCrossfade)
        assertEquals(6800L, again.mainDurationMs)
        // نوع مجهول ومدة تالفة تُطبّع
        val corrupt = projectOf(
            clip("a").apply {
                transitionAfter = ClipTransition("bogus", 99999)
            },
            clip("b")
        )
        corrupt.normalize()
        assertEquals("fade", corrupt.clips[0].transitionAfter?.type)
        assertEquals(
            TransitionMath.MAX_DURATION_MS,
            corrupt.clips[0].transitionAfter?.durationMs
        )
    }

    @Test fun exportCommandSegmentsAndCrossfade() {
        val p = projectOf(
            withTransition(clip("a"), type = "fade", durationMs = 1000),
            withTransition(clip("b", hasAudio = false), type = "slide_left", durationMs = 500),
            clip("c")
        )
        val args = ExportCommand.build(
            p,
            listOf("a.mp4", "b.mp4", "c.mp4"),
            emptyList(),
            "out.mp4"
        )
        val graph = args[args.indexOf("-filter_complex") + 1]
        // قطع وسط وحدود وconcat واحد للفيديو وآخر للصوت
        assertTrue(graph.contains("[vmid0]"))
        assertTrue(graph.contains("[vb0]"))
        assertTrue(graph.contains("[vb1]"))
        assertTrue(graph.contains("concat=n=5:v=1:a=0"))
        assertTrue(graph.contains("concat=n=5:v=0:a=1"))
        // تلاشي صوتي متقاطع qsin وخلط
        assertTrue(graph.contains("afade=t=out:st=0:d=1.0000:curve=qsin"))
        assertTrue(graph.contains("afade=t=in:st=0:d=1.0000:curve=qsin"))
        assertTrue(graph.contains("amix=inputs=2"))
        // انزلاق بتعبير smoothstep
        assertTrue(graph.contains("overlay=x='640*(1-((3*pow("))
        // مدة الإخراج = الرئيسية بعد التداخل
        val tIndex = args.indexOf("-t")
        assertEquals("10.5000", args[tIndex + 1])
        // بلا انتقالات: مسار concat الأصلي بلا قطع
        val plain = ExportCommand.build(
            projectOf(clip("a"), clip("b")),
            listOf("a.mp4", "b.mp4"), emptyList(), "out.mp4"
        )
        val plainGraph = plain[plain.indexOf("-filter_complex") + 1]
        assertFalse(plainGraph.contains("vmid"))
        assertTrue(plainGraph.contains("concat=n=2:v=1:a=0"))
    }

    @Test fun exportCommandAllTypesAndHardAudioCut() {
        for (type in TransitionMath.TYPES) {
            val p = projectOf(
                withTransition(
                    clip("a"), type = type.id, durationMs = 800,
                    crossfade = false
                ),
                clip("b", image = true)
            )
            val args = ExportCommand.build(
                p, listOf("a.mp4", "b.jpg"), emptyList(), "out.mp4"
            )
            val graph = args[args.indexOf("-filter_complex") + 1]
            assertTrue(type.id, graph.contains("[vb0]"))
            // قطع صوتي عند المنتصف: نصفا قطعة الحدّ
            assertTrue(type.id, graph.contains("[atailh0]"))
            assertTrue(type.id, graph.contains("[aheadh0]"))
            assertFalse(type.id, graph.contains("afade"))
            assertTrue(abs(p.mainDurationMs - 7200L) == 0L)
        }
    }

    @Test fun exportWithSpeedCurveReverseFreezeImageColorText() {
        val a = withTransition(clip("a"), type = "blur", durationMs = 1000)
        a.speed = 2f
        a.color = ColorGrade(presetId = "warm", presetStrength = 0.5f)
        val b = withTransition(
            clip("b", image = true), type = "circle", durationMs = 1000
        )
        val c = clip("c").apply { reversed = true }
        val p = projectOf(a, b, c)
        p.textItems.add(TextItem(text = "نص", startMs = 1000, durationMs = 2000))
        p.audioClips.add(
            AudioClip(
                uri = "file:///m.mp3", name = "موسيقى",
                sourceDurationMs = 6000, startMs = 0
            )
        )
        val args = ExportCommand.build(
            p,
            listOf("a.mp4", "b.jpg", "c.mp4"),
            listOf("m.mp3"),
            "out.mp4",
            textRenders = listOf(
                ExportCommand.RenderedText(
                    p.textItems[0], "text.png", 200, 60, 1f,
                    bakedRotation = true, bakedOpacity = true
                )
            ),
            colorLutPaths = listOf("warm.cube", null, null)
        )
        val graph = args[args.indexOf("-filter_complex") + 1]
        assertTrue(graph.contains("lut3d"))
        assertTrue(graph.contains("reverse"))
        assertTrue(graph.contains("[vb0]"))
        assertTrue(graph.contains("[vb1]"))
        assertTrue(graph.contains("overlay=")) // نص + انتقالات
        assertTrue(graph.contains("amix=inputs=2")) // أصلي + موسيقى
    }

    @Test fun library118CategorizedSearchableDistinct() {
        // 3.5/4.1/5.3: 88 نوعاً مصنفاً، كلها في تصنيفات معلنة، بلا تكرار
        assertEquals(128, TransitionMath.TYPES.size) // 118 قديم + 10 xfade (7.2)
        assertEquals(
            128, TransitionMath.TYPES.map { it.id }.distinct().size
        )
        assertTrue(TransitionMath.TYPES.all {
            it.category in TransitionMath.CATEGORIES &&
                it.name.isNotBlank() && it.hint.isNotBlank()
        })
        for (cat in TransitionMath.CATEGORIES) {
            assertTrue(cat, TransitionMath.filter(cat, "").isNotEmpty())
            assertTrue(
                TransitionMath.filter(cat, "").all { it.category == cat }
            )
        }
        assertEquals(128, TransitionMath.filter(null, "").size)
        assertTrue(
            TransitionMath.filter(null, "قطري").size >= 8
        )
        assertTrue(
            TransitionMath.filter(null, "ستارة")
                .all { it.name.contains("ستارة") }
        )
        assertTrue(TransitionMath.filter(null, "لا يوجد هذا").isEmpty())
        // لا مكرر مقنّع: وضع منتصف التقدم مختلف لكل نوع
        fun sig(id: String): String {
            val pose = TransitionMath.poseAt(id, 0.5)
            fun layer(l: TransitionMath.LayerPose) = listOf(
                l.alpha, l.txFrac, l.tyFrac, l.scale,
                l.scaleX, l.scaleY,
                l.rotationDeg, l.blurFrac, l.shapeFrac
            ).joinToString(",") { "%.3f".format(it) } +
                "|" + (l.clipFrac?.joinToString(",") {
                    "%.3f".format(it)
                } ?: "-") + "|" + (l.circleFrac ?: -1f) +
                "|" + (l.shapeKind ?: "-")
            return layer(pose.outgoing) + ">" + layer(pose.incoming) +
                "|" + pose.shadeAlpha + pose.shadeWhite +
                pose.shadeGray + pose.shadeAmber +
                pose.shadeTeal +
                pose.shadeCrimson
        }
        // أنواع xfade معاينتها تقريبية معلنة وقد تشابه وضعاً
        // قديماً؛ تميّزها الحقيقي اسم xfade في التصدير
        val sigs = TransitionMath.TYPES
            .filter { !it.id.startsWith("xf_") }
            .map { sig(it.id) }
        assertEquals(sigs.size, sigs.distinct().size)
        assertEquals(
            10, TransitionMath.XFADE_NAMES.values.distinct().size)
        // نهاية كل انتقال: الواردة كاملة في مكانها بلا حجاب
        for (type in TransitionMath.TYPES) {
            val end = TransitionMath.poseAt(type.id, 1.0)
            assertEquals(type.id, 1f, end.incoming.alpha, 0.001f)
            assertEquals(type.id, 0f, end.incoming.txFrac, 0.001f)
            assertEquals(type.id, 0f, end.incoming.tyFrac, 0.001f)
            assertEquals(type.id, 1f, end.incoming.scale, 0.001f)
            assertEquals(type.id, 0f, end.incoming.rotationDeg, 0.001f)
            assertEquals(type.id, 0f, end.shadeAlpha, 0.001f)
            end.incoming.clipFrac?.let { c ->
                assertTrue(type.id, c[0] <= 0.001f && c[1] <= 0.001f)
                assertTrue(type.id, c[2] >= 0.999f && c[3] >= 0.999f)
            }
            if (end.incoming.shapeKind != null) {
                assertEquals(type.id, 1f, end.incoming.shapeFrac, 0.001f)
            }
        }
        // ارتداد: يتجاوز الموضع قليلاً ثم يستقر (حركة حقيقية)
        assertTrue(
            TransitionMath.poseAt("bounce_up", 0.8).incoming.tyFrac < 0f
        )
        assertEquals(
            0.0, TransitionMath.easeOutBack(0.0), 0.0001
        )
        assertEquals(
            1.0, TransitionMath.easeOutBack(1.0), 0.0001
        )
        assertTrue(TransitionMath.poseAt("fade_gray", 0.5).shadeGray)
    }
}
