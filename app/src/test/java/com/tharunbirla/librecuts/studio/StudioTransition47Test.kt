package com.tharunbirla.librecuts.studio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * اختبارات 4.7: 12 نوعاً جديداً (73)، منحنيان جديدان،
 * وإصلاح مقياس التمويه في التصدير.
 */
class StudioTransition47Test {

    private fun clip(name: String) = VideoClip(
        uri = "file:///$name.mp4", name = name,
        sourceDurationMs = 4000L, hasAudio = true,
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

    @Test fun library118BalancedAndSearchable() {
        assertEquals(128, TransitionMath.TYPES.size) // 118 قديم + 10 xfade (7.2)
        val counts = TransitionMath.CATEGORIES.associateWith {
            TransitionMath.filter(it, "").size
        }
        assertEquals(
            mapOf(
                "أساسية" to 17, "انزلاق ودفع" to 26,
                "تكبير ودوران" to 26, "أشكال ومسح" to 27,
                "حركة" to 22, "انتقالات xfade" to 10
            ), counts
        )
        val searches = mapOf(
            "بكسلات" to "pixelate", "قلب أفقي" to "flip_h",
            "تدحرج" to "roll_in", "حلزوني" to "spiral_in",
            "سداسية" to "hexagon", "مثلثة" to "triangle",
            "مرن" to "elastic_zoom", "دوران الصادرة" to "spin_out"
        )
        for ((q, id) in searches) {
            assertTrue(
                q, TransitionMath.filter(null, q).any { it.id == id }
            )
        }
    }

    @Test fun newTypesPoseEndpoints() {
        // قلب: تبديل الطبقة عند المنتصف وانكماش للمحور
        val flipStart = TransitionMath.poseAt("flip_h", 0.0)
        assertEquals(1f, flipStart.outgoing.alpha, 0.001f)
        assertEquals(0f, flipStart.incoming.alpha, 0.001f)
        val flipMid = TransitionMath.poseAt("flip_h", 0.5)
        assertEquals(0f, flipMid.incoming.scaleX, 0.001f)
        assertEquals(1f, flipMid.incoming.scaleY, 0.001f)
        val flipV = TransitionMath.poseAt("flip_v", 0.25, "linear")
        assertEquals(0.5f, flipV.outgoing.scaleY, 0.001f)
        assertEquals(1f, flipV.outgoing.scaleX, 0.001f)
        // مرن يتجاوز الحجم الكامل قبل الاستقرار
        assertTrue(
            TransitionMath.poseAt("elastic_zoom", 0.5)
                .incoming.scale > 1f
        )
        // تدحرج: خارج الإطار مدوّراً دورة كاملة عند البداية
        val roll = TransitionMath.poseAt("roll_in", 0.0)
        assertEquals(1f, roll.incoming.txFrac, 0.001f)
        assertEquals(-360f, roll.incoming.rotationDeg, 0.001f)
        // حلزوني يبدأ فوق الوسط ويدور
        val spiral = TransitionMath.poseAt("spiral_in", 0.0)
        assertEquals(-0.35f, spiral.incoming.tyFrac, 0.001f)
        assertEquals(-90f, spiral.incoming.rotationDeg, 0.001f)
        // دفع مع تصغير ودوران صادرة وتكبير زاوية وتكسير
        assertEquals(
            0.9f,
            TransitionMath.poseAt("push_shrink", 0.5)
                .outgoing.scale, 0.001f
        )
        assertEquals(
            90f,
            TransitionMath.poseAt("spin_out", 0.5)
                .outgoing.rotationDeg, 0.001f
        )
        assertEquals(
            -0.15f,
            TransitionMath.poseAt("zoom_corner_tl", 0.5)
                .incoming.txFrac, 0.001f
        )
        assertEquals(
            1.075f,
            TransitionMath.poseAt("pixelate", 0.5)
                .outgoing.scale, 0.001f
        )
        for (id in listOf(
            "pixelate", "push_shrink", "zoom_corner_tl",
            "spin_out", "elastic_zoom", "triangle", "hexagon",
            "diag_wipe_rev", "flip_h", "flip_v", "roll_in",
            "spiral_in"
        )) {
            val end = TransitionMath.poseAt(id, 1.0)
            assertEquals(id, 1f, end.incoming.alpha, 0.001f)
            assertEquals(id, 0f, end.incoming.txFrac, 0.001f)
            assertEquals(id, 0f, end.incoming.tyFrac, 0.001f)
            assertEquals(id, 1f, end.incoming.scale, 0.001f)
            assertEquals(id, 1f, end.incoming.scaleX, 0.001f)
            assertEquals(id, 1f, end.incoming.scaleY, 0.001f)
            assertEquals(id, 0f, end.incoming.rotationDeg, 0.001f)
        }
    }

    @Test fun newTypesAndEasingsExport() {
        val markers = mapOf(
            "pixelate" to "flags=neighbor",
            "push_shrink" to "iw*(1-0.2*(",
            "zoom_corner_tl" to "-640*0.3*(1-(",
            "spin_out" to "180*(",
            "elastic_zoom" to "iw*(0.6+0.4*(1+2.70158",
            "triangle" to "abs(X-W/2)/(W/2)+(H-Y)/H",
            "hexagon" to "1.732*(Y-H/2)",
            "diag_wipe_rev" to "(W-X)/W+Y/H",
            "flip_h" to "iw*abs(1-2*(",
            "flip_v" to "ih*abs(1-2*(",
            "roll_in" to "-360*(1-(",
            "spiral_in" to "sin(2*PI*t/1.0000)"
        )
        for ((type, marker) in markers) {
            assertTrue(
                type, graphOf(projectWith(type)).contains(marker)
            )
        }
        // منحنيان جديدان: أطراف وترتيب وتعبير تصدير
        for (id in listOf("smoother", "expo_out")) {
            assertEquals(id, 0.0, TransitionMath.ease(id, 0.0), 1e-9)
            assertEquals(id, 1.0, TransitionMath.ease(id, 1.0), 1e-9)
        }
        assertTrue(
            TransitionMath.ease("smoother", 0.25) <
                TransitionMath.ease("smooth", 0.25)
        )
        assertTrue(
            TransitionMath.ease("expo_out", 0.25) >
                TransitionMath.ease("ease_out", 0.25)
        )
        assertTrue(
            graphOf(projectWith("slide_left", "smoother"))
                .contains("pow(min(max(t/1.0000,0),1),3)*")
        )
        assertTrue(
            graphOf(projectWith("slide_left", "expo_out"))
                .contains("pow(2,-10*(min(max(t/1.0000,0),1)))")
        )
        // كل منحنى مع كل نوع جديد يبني رسماً
        for (e in TransitionMath.EASINGS) {
            for (t in markers.keys) {
                assertTrue(
                    "$t/${e.id}",
                    graphOf(projectWith(t, e.id)).contains("[vb0]")
                )
            }
        }
    }

    @Test fun blurExportAppliesPoseScale() {
        // عيب 4.7: مقياس تمويه المعاينة 1.08 كان غائباً
        // من التصدير فيخرج بملء الإطار
        val g = graphOf(projectWith("blur"))
        assertTrue(g.contains("iw*(1+0.08*("))
        assertTrue(g.contains("iw*(1+0.08*(1-("))
    }
}
