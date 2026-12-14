package com.tharunbirla.librecuts.studio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * اختبارات 5.9: 15 نوعاً جديداً (103)، منحنيان جديدان
 * (11)، وwindowAt بمرور واحد بلا مصفوفات لكل إطار.
 */
class StudioTransition59Test {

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
        "fade_teal", "drift_fade", "cross_drift",
        "slide_fade_up", "push_right_shrink",
        "push_down_shrink", "zoom_tilt", "shrink_spin_out",
        "stretch_in", "octagon", "circle_top",
        "diag_curtain_rev", "pendulum_in", "orbit_in",
        "wave_in"
    )

    @Test fun library118Searchable() {
        assertEquals(128, TransitionMath.TYPES.size) // 118 قديم + 10 xfade (7.2)
        assertEquals(13, TransitionMath.EASINGS.size)
        val searches = mapOf(
            "فيروزي" to "fade_teal",
            "ثمانية" to "octagon",
            "ستارة معاكسة" to "diag_curtain_rev",
            "بندول" to "pendulum_in",
            "مدار وارد" to "orbit_in",
            "دفع يمين تصغير" to "push_right_shrink",
            "تمدد" to "stretch_in"
        )
        for ((q, id) in searches) {
            assertTrue(
                q, TransitionMath.filter(null, q).any { it.id == id }
            )
        }
        for (cat in TransitionMath.CATEGORIES) {
            assertEquals(
                cat, TransitionMath.filter(cat, "").size,
                TransitionMath.CATEGORY_COUNTS[cat]
            )
        }
    }

    @Test fun newTypesPoseEndpoints() {
        val teal = TransitionMath.poseAt("fade_teal", 0.5)
        assertEquals(1f, teal.shadeAlpha, 0.001f)
        assertTrue(teal.shadeTeal)
        assertTrue(!teal.shadeAmber && !teal.shadeWhite)
        val cross = TransitionMath.poseAt("cross_drift", 0.5)
        assertEquals(1.1f, cross.outgoing.scale, 0.001f)
        assertEquals(-0.05f, cross.outgoing.tyFrac, 0.001f)
        assertEquals(0.95f, cross.incoming.scale, 0.001f)
        val pushR = TransitionMath.poseAt(
            "push_right_shrink", 0.5
        )
        assertEquals(0.5f, pushR.outgoing.txFrac, 0.001f)
        assertEquals(-0.5f, pushR.incoming.txFrac, 0.001f)
        val pushD = TransitionMath.poseAt(
            "push_down_shrink", 0.5
        )
        assertEquals(0.5f, pushD.outgoing.tyFrac, 0.001f)
        assertEquals(-0.5f, pushD.incoming.tyFrac, 0.001f)
        val spin = TransitionMath.poseAt(
            "shrink_spin_out", 0.5
        )
        assertEquals(-60f, spin.outgoing.rotationDeg, 0.001f)
        assertEquals(0.725f, spin.outgoing.scale, 0.001f)
        val stretch = TransitionMath.poseAt("stretch_in", 0.5)
        assertEquals(1.175f, stretch.incoming.scaleX, 0.001f)
        assertEquals(0.825f, stretch.incoming.scaleY, 0.001f)
        // مدار: فوق الوسط عند البداية وتحت قليلاً بالمنتصف
        assertEquals(
            -0.3f,
            TransitionMath.poseAt("orbit_in", 0.0)
                .incoming.tyFrac, 0.001f
        )
        assertEquals(
            0.15f,
            TransitionMath.poseAt("orbit_in", 0.5)
                .incoming.tyFrac, 0.001f
        )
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
            "fade_teal" to "150-g(X,Y)",
            "drift_fade" to "640*0.12*(1-(",
            "cross_drift" to "360*0.1*(1-(",
            "slide_fade_up" to "y='360*(1-(",
            "push_right_shrink" to
                "(main_w-overlay_w)/2+640*(",
            "push_down_shrink" to
                "(main_h-overlay_h)/2+360*(",
            "zoom_tilt" to "iw*(0.55+0.45*(",
            "shrink_spin_out" to "-120*(",
            "stretch_in" to "iw*(1.35-0.35*(",
            "octagon" to "1.4142*(",
            "circle_top" to "hypot(X-W/2,Y)",
            "diag_curtain_rev" to "abs(Y/H-X/W)",
            "pendulum_in" to "22*(1-(",
            "orbit_in" to "640*0.4*(1-(",
            "wave_in" to "360*0.18*(1-("
        )
        for ((type, marker) in markers) {
            assertTrue(
                type, graphOf(projectWith(type)).contains(marker)
            )
        }
        // منحنيان جديدان: قيم وأطراف وتعبير تصدير
        assertEquals(
            0.125, TransitionMath.ease("quad_inout", 0.25),
            1e-9
        )
        assertEquals(
            0.875, TransitionMath.ease("quad_inout", 0.75),
            1e-9
        )
        assertEquals(
            0.0, TransitionMath.ease("elastic_out", 0.0), 1e-9
        )
        assertEquals(
            1.0, TransitionMath.ease("elastic_out", 1.0), 1e-9
        )
        assertTrue(
            TransitionMath.ease("elastic_out", 0.1) > 1.2
        )
        assertTrue(
            TransitionMath.ease("elastic_out", 0.3) < 0.9
        )
        assertTrue(
            graphOf(projectWith("slide_left", "quad_inout"))
                .contains("2*pow(min(max(t/1.0000,0),1),2)")
        )
        assertTrue(
            graphOf(projectWith("slide_left", "elastic_out"))
                .contains("pow(2,-10*(min(max(t/1.0000,0),1)))")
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

    @Test fun windowAtMatchesEffectiveDurations() {
        // مقاطع قصيرة وطلبات كبيرة: القص المتسلسل نفسه
        // في windowAt أحادي المرور وeffectiveDurations
        val clips = mutableListOf(
            clip("a", 1200L), clip("b", 900L),
            clip("c", 3000L), clip("d", 500L),
            clip("e", 2000L)
        )
        clips[0].transitionAfter =
            ClipTransition("fade", 2000L, true, "smooth")
        clips[1].transitionAfter =
            ClipTransition("slide_left", 1500L, true, "linear")
        clips[3].transitionAfter =
            ClipTransition("circle", 2000L, true, "back")
        val project = StudioProject(clips = clips)
        val eff = TransitionMath.effectiveDurations(project)
        val starts = TransitionMath.clipStartsMs(project)
        var t = 0L
        while (t < 8000L) {
            val expected = eff.indices.firstOrNull { i ->
                eff[i] > 0L &&
                    t in starts[i + 1] until starts[i + 1] + eff[i]
            }
            val window = TransitionMath.windowAt(project, t)
            assertEquals("t=$t", expected, window?.index)
            if (window != null && expected != null) {
                assertEquals(starts[expected + 1], window.startMs)
                assertEquals(eff[expected], window.durationMs)
            }
            t += 37L
        }
    }
}
