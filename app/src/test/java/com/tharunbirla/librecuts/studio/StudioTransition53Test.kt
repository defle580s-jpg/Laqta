package com.tharunbirla.librecuts.studio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * اختبارات 5.3: 15 نوعاً جديداً (88)، منحنيان جديدان (9)،
 * إصلاح سداسي المعاينة/التصدير، وبحث متعدد الكلمات.
 */
class StudioTransition53Test {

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

    private val newIds = listOf(
        "fade_amber", "rise_diag_fade", "slide_fade_left",
        "push_up_shrink", "slide_shrink_in", "zoom_corner_tr",
        "zoom_corner_bl", "zoom_left", "zoom_right",
        "pentagon", "diag_curtain", "circle_bottom",
        "roll_left", "shake_v", "zigzag_in"
    )

    @Test fun library118SearchableMultiWord() {
        assertEquals(128, TransitionMath.TYPES.size) // 118 قديم + 10 xfade (7.2)
        assertEquals(13, TransitionMath.EASINGS.size)
        val searches = mapOf(
            "كهرماني" to "fade_amber",
            "خماسية" to "pentagon",
            "ستارة قطرية" to "diag_curtain",
            "تدحرج يسار" to "roll_left",
            "متعرج" to "zigzag_in",
            // متعدد الكلمات: بلا «ال» في الكلمة الثانية
            "دوران صادرة" to "spin_out",
            "تكبير زاوية" to "zoom_corner_tr"
        )
        for ((q, id) in searches) {
            assertTrue(
                q, TransitionMath.filter(null, q).any { it.id == id }
            )
        }
        // كلمة غائبة تستبعد الكل
        assertTrue(
            TransitionMath.filter(null, "دوران غيرموجود").isEmpty()
        )
        // عدّ التصنيفات المحفوظ يطابق الفلترة
        for (cat in TransitionMath.CATEGORIES) {
            assertEquals(
                cat, TransitionMath.filter(cat, "").size,
                TransitionMath.CATEGORY_COUNTS[cat]
            )
        }
    }

    @Test fun newTypesPoseEndpoints() {
        // كهرماني: حجاب كامل عند المنتصف بلونه وحده
        val amber = TransitionMath.poseAt("fade_amber", 0.5)
        assertEquals(1f, amber.shadeAlpha, 0.001f)
        assertTrue(amber.shadeAmber)
        assertTrue(!amber.shadeWhite && !amber.shadeGray)
        // دفع لأعلى مع تصغير ودفع قطري/انزلاق مصغّر
        val push = TransitionMath.poseAt("push_up_shrink", 0.5)
        assertEquals(-0.5f, push.outgoing.tyFrac, 0.001f)
        assertEquals(0.9f, push.outgoing.scale, 0.001f)
        assertEquals(0.95f, push.incoming.scale, 0.001f)
        assertEquals(
            0.85f,
            TransitionMath.poseAt("slide_shrink_in", 0.5)
                .incoming.scale, 0.001f
        )
        // زوايا التكبير اكتملت الأربع بمواضع متميزة
        val tr = TransitionMath.poseAt("zoom_corner_tr", 0.5)
        assertEquals(0.15f, tr.incoming.txFrac, 0.001f)
        assertEquals(-0.15f, tr.incoming.tyFrac, 0.001f)
        val bl = TransitionMath.poseAt("zoom_corner_bl", 0.5)
        assertEquals(-0.15f, bl.incoming.txFrac, 0.001f)
        assertEquals(0.15f, bl.incoming.tyFrac, 0.001f)
        assertEquals(
            -0.125f,
            TransitionMath.poseAt("zoom_left", 0.5).incoming.txFrac,
            0.001f
        )
        // تدحرج من اليسار ومتعرج
        val roll = TransitionMath.poseAt("roll_left", 0.0)
        assertEquals(-1f, roll.incoming.txFrac, 0.001f)
        assertEquals(360f, roll.incoming.rotationDeg, 0.001f)
        val zig = TransitionMath.poseAt("zigzag_in", 0.125, "linear")
        assertTrue(zig.incoming.tyFrac > 0.05f)
        // نهاية كل جديد: واردة كاملة في مكانها
        for (id in newIds) {
            val end = TransitionMath.poseAt(id, 1.0)
            assertEquals(id, 1f, end.incoming.alpha, 0.001f)
            assertEquals(id, 0f, end.incoming.txFrac, 0.001f)
            assertEquals(id, 0f, end.incoming.tyFrac, 0.001f)
            assertEquals(id, 1f, end.incoming.scale, 0.001f)
            assertEquals(id, 0f, end.incoming.rotationDeg, 0.001f)
            assertEquals(id, 0f, end.shadeAlpha, 0.001f)
            if (end.incoming.shapeKind != null) {
                assertEquals(id, 1f, end.incoming.shapeFrac, 0.001f)
            }
        }
    }

    @Test fun newTypesAndEasingsExport() {
        val markers = mapOf(
            "fade_amber" to "176-g(X,Y)",
            "rise_diag_fade" to "640*0.12*(1-(",
            "slide_fade_left" to "overlay=x='640*(1-(",
            "push_up_shrink" to "-360*(",
            "slide_shrink_in" to "iw*(0.7+0.3*(",
            "zoom_corner_tr" to "+640*0.3*(1-(",
            "zoom_corner_bl" to "-640*0.3*(1-(",
            "zoom_left" to "-640*0.25*(1-(",
            "zoom_right" to "+640*0.25*(1-(",
            "pentagon" to "1.3968*(",
            "diag_curtain" to "abs(X/W+Y/H-1)",
            "circle_bottom" to "hypot(X-W/2,Y-H)",
            "roll_left" to "360*(1-(",
            "shake_v" to "360*0.03*(1-(",
            "zigzag_in" to "640*0.35*(1-("
        )
        for ((type, marker) in markers) {
            assertTrue(
                type, graphOf(projectWith(type)).contains(marker)
            )
        }
        // إصلاح 5.3: حدّ قناع السداسي 1.366 يغطي الزوايا
        assertTrue(
            graphOf(projectWith("hexagon")).contains("1.366*(")
        )
        // منحنيان جديدان: أطراف وترتيب وتعبير
        for (id in listOf("expo_in", "steps")) {
            assertEquals(id, 0.0, TransitionMath.ease(id, 0.0), 1e-9)
            assertEquals(id, 1.0, TransitionMath.ease(id, 1.0), 1e-9)
        }
        assertTrue(
            TransitionMath.ease("expo_in", 0.5) <
                TransitionMath.ease("ease_in", 0.5)
        )
        assertEquals(
            0.25, TransitionMath.ease("steps", 0.3), 1e-9
        )
        assertEquals(
            0.75, TransitionMath.ease("steps", 0.99), 1e-9
        )
        assertTrue(
            graphOf(projectWith("slide_left", "expo_in"))
                .contains("pow(2,10*(min(max(t/1.0000,0),1))-10)")
        )
        assertTrue(
            graphOf(projectWith("slide_left", "steps"))
                .contains("floor((min(max(t/1.0000,0),1))*4)/4")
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
}
