package com.tharunbirla.librecuts.studio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * اختبارات 6.5: 15 نوعاً جديداً (118)، منحنيان جديدان
 * (13)، وخرائط معرفات بدل المسح الخطي كل إطار.
 */
class StudioTransition65Test {

    private fun clip(name: String, dur: Long = 4000L) = VideoClip(
        uri = "file:///$name.mp4", name = name,
        sourceDurationMs = dur, hasAudio = true,
        width = 640, height = 360, fps = 30f
    )

    private fun projectWith(
        type: String, easing: String? = "smooth"
    ): StudioProject {
        val a = clip("a")
        a.transitionAfter = ClipTransition(type, 1000L, true, easing)
        return StudioProject(clips = mutableListOf(a, clip("b")))
    }

    private fun graphOf(p: StudioProject): String {
        val args = ExportCommand.build(
            p, listOf("a.mp4", "b.mp4"), emptyList(), "out.mp4"
        )
        return args[args.indexOf("-filter_complex") + 1]
    }

    private val newIds = listOf(
        "fade_crimson", "tilt_settle_fade", "cross_zoom",
        "slide_fade_right", "slide_fade_down", "slide_tilt_in",
        "twist_squeeze_in", "expand_spin_out", "counter_rotate",
        "circle_left", "circle_right", "triangle_down",
        "wave_down_in", "zigzag_down", "shake_circle"
    )

    @Test fun library118Searchable() {
        assertEquals(128, TransitionMath.TYPES.size) // 118 قديم + 10 xfade (7.2)
        assertEquals(13, TransitionMath.EASINGS.size)
        // ثلاثة جديدة لكل تصنيف فوق عدّ 5.9
        assertEquals(17, TransitionMath.CATEGORY_COUNTS["أساسية"])
        assertEquals(
            26, TransitionMath.CATEGORY_COUNTS["انزلاق ودفع"]
        )
        assertEquals(
            26, TransitionMath.CATEGORY_COUNTS["تكبير ودوران"]
        )
        assertEquals(
            27, TransitionMath.CATEGORY_COUNTS["أشكال ومسح"]
        )
        assertEquals(22, TransitionMath.CATEGORY_COUNTS["حركة"])
        val searches = mapOf(
            "قرمزي" to "fade_crimson",
            "مثلثة مقلوبة" to "triangle_down",
            "دوران متقابل" to "counter_rotate",
            "اهتزاز دائري" to "shake_circle",
            "انزلاق مائل" to "slide_tilt_in",
            "دائرية يسار" to "circle_left",
            "متعرج هابط" to "zigzag_down"
        )
        for ((q, id) in searches) {
            assertTrue(
                q, TransitionMath.filter(null, q).any { it.id == id }
            )
        }
        // خرائط المعرفات: معروف ومجهول وnull
        assertEquals(
            "fade_crimson",
            TransitionMath.typeById("fade_crimson").id
        )
        assertEquals("fade", TransitionMath.typeById("nope").id)
        assertEquals("fade", TransitionMath.typeById(null).id)
        assertTrue(TransitionMath.isKnownType("shake_circle"))
        assertTrue(!TransitionMath.isKnownType("nope"))
        assertTrue(!TransitionMath.isKnownType(null))
        assertEquals(
            "bounce_out",
            TransitionMath.easingById("bounce_out").id
        )
        assertEquals(
            "smooth", TransitionMath.easingById(null).id
        )
    }

    @Test fun newTypesPoseEndpoints() {
        val crimson = TransitionMath.poseAt("fade_crimson", 0.5)
        assertEquals(1f, crimson.shadeAlpha, 0.001f)
        assertTrue(crimson.shadeCrimson)
        assertTrue(!crimson.shadeTeal && !crimson.shadeAmber)
        val cross = TransitionMath.poseAt("cross_zoom", 0.5)
        assertEquals(1.15f, cross.outgoing.scale, 0.001f)
        assertEquals(0.9f, cross.incoming.scale, 0.001f)
        val twist = TransitionMath.poseAt("twist_squeeze_in", 0.5)
        assertEquals(0.6f, twist.incoming.scaleX, 0.001f)
        assertEquals(1.15f, twist.incoming.scaleY, 0.001f)
        assertEquals(7f, twist.incoming.rotationDeg, 0.001f)
        val counter = TransitionMath.poseAt("counter_rotate", 0.5)
        assertEquals(5f, counter.outgoing.rotationDeg, 0.001f)
        assertEquals(-5f, counter.incoming.rotationDeg, 0.001f)
        val expand = TransitionMath.poseAt("expand_spin_out", 0.5)
        assertEquals(1.275f, expand.outgoing.scale, 0.001f)
        assertEquals(60f, expand.outgoing.rotationDeg, 0.001f)
        // اهتزاز دائري: إزاحة عمودية عند المنتصف لا أفقية
        val shake = TransitionMath.poseAt("shake_circle", 0.5)
        assertEquals(0f, shake.incoming.txFrac, 0.001f)
        assertEquals(0.0125f, shake.incoming.tyFrac, 0.001f)
        for (id in newIds) {
            val end = TransitionMath.poseAt(id, 1.0)
            assertEquals(id, 1f, end.incoming.alpha, 0.001f)
            assertEquals(id, 0f, end.incoming.txFrac, 0.001f)
            assertEquals(id, 0f, end.incoming.tyFrac, 0.001f)
            assertEquals(id, 1f, end.incoming.scale, 0.001f)
            assertEquals(id, 1f, end.incoming.scaleX, 0.001f)
            assertEquals(id, 1f, end.incoming.scaleY, 0.001f)
            assertEquals(
                id, 0f, end.incoming.rotationDeg, 0.001f
            )
            assertEquals(id, 0f, end.shadeAlpha, 0.001f)
            if (end.incoming.shapeKind != null) {
                assertEquals(
                    id, 1f, end.incoming.shapeFrac, 0.001f
                )
            }
        }
    }

    @Test fun newTypesAndEasingsExport() {
        val markers = mapOf(
            "fade_crimson" to "180-r(X,Y)",
            "tilt_settle_fade" to "iw*(0.94+0.06*(",
            "cross_zoom" to "iw*(1+0.3*(",
            "slide_fade_right" to "x='-640*(1-(",
            "slide_fade_down" to "y='-360*(1-(",
            "slide_tilt_in" to "-8*(1-(",
            "twist_squeeze_in" to "iw*(0.2+0.8*(",
            "expand_spin_out" to "120*(",
            "counter_rotate" to "-10*(1-(",
            "circle_left" to "hypot(X,Y-H/2)",
            "circle_right" to "hypot(X-W,Y-H/2)",
            "triangle_down" to "Y/H,2*(",
            "wave_down_in" to "360*0.3*(1-(",
            "zigzag_down" to "360*0.35*(1-(",
            "shake_circle" to "360*0.025*(1-("
        )
        for ((type, marker) in markers) {
            assertTrue(
                type, graphOf(projectWith(type)).contains(marker)
            )
        }
        // منحنيان جديدان: قيم وأطراف وتعبير تصدير
        assertEquals(
            0.0, TransitionMath.ease("sine_inout", 0.0), 1e-9
        )
        assertEquals(
            0.5, TransitionMath.ease("sine_inout", 0.5), 1e-9
        )
        assertEquals(
            1.0, TransitionMath.ease("sine_inout", 1.0), 1e-9
        )
        assertTrue(
            TransitionMath.ease("sine_inout", 0.25) <
                TransitionMath.ease("smooth", 0.25)
        )
        assertEquals(
            0.0, TransitionMath.ease("bounce_out", 0.0), 1e-9
        )
        assertEquals(
            1.0, TransitionMath.ease("bounce_out", 1.0), 1e-6
        )
        // يبلغ القمة ثم يرتد تحتها ثم يستقر
        assertTrue(
            TransitionMath.ease("bounce_out", 0.3636) > 0.99
        )
        assertEquals(
            0.75, TransitionMath.ease("bounce_out", 0.54545455),
            1e-6
        )
        assertTrue(
            TransitionMath.ease("bounce_out", 0.9) > 0.93
        )
        assertTrue(
            graphOf(projectWith("slide_left", "sine_inout"))
                .contains("cos(PI*(min(max(t/1.0000,0),1)))")
        )
        assertTrue(
            graphOf(projectWith("slide_left", "bounce_out"))
                .contains("7.5625*pow(min(max(t/1.0000,0),1),2)")
        )
        for (e in TransitionMath.EASINGS) {
            for (t in markers.keys) {
                assertTrue(
                    "$t/${e.id}",
                    graphOf(projectWith(t, e.id))
                        .contains("[vb0]")
                )
            }
        }
    }
}
