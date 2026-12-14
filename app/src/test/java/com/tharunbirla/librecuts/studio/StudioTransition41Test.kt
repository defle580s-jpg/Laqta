package com.tharunbirla.librecuts.studio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * اختبارات 4.1: منحنيات سرعة الانتقال (معاينة = تصدير)،
 * 10 أنواع جديدة، وتطبيع البحث العربي.
 */
class StudioTransition41Test {

    private fun clip(name: String) = VideoClip(
        uri = "file:///$name.mp4", name = name,
        sourceDurationMs = 4000L, hasAudio = true,
        width = 640, height = 360, fps = 30f
    )

    private fun projectWith(
        type: String, easing: String?
    ): StudioProject {
        val a = clip("a")
        a.transitionAfter = ClipTransition(type, 1000L, true, easing)
        return StudioProject(
            clips = mutableListOf(a, clip("b"))
        )
    }

    private fun graphOf(p: StudioProject): String {
        val args = ExportCommand.build(
            p, listOf("a.mp4", "b.mp4"), emptyList(), "out.mp4"
        )
        return args[args.indexOf("-filter_complex") + 1]
    }

    @Test fun easingsEndpointsDistinctAndOrdered() {
        assertEquals(13, TransitionMath.EASINGS.size)
        for (e in TransitionMath.EASINGS) {
            assertEquals(e.id, 0.0, TransitionMath.ease(e.id, 0.0), 1e-9)
            assertEquals(e.id, 1.0, TransitionMath.ease(e.id, 1.0), 1e-9)
            // خارج النطاق يُقصّ ولا ينفجر
            assertEquals(e.id, 0.0, TransitionMath.ease(e.id, -1.0), 1e-9)
            assertEquals(e.id, 1.0, TransitionMath.ease(e.id, 2.0), 1e-9)
        }
        // عند الربع: بداية بطيئة < ناعم < خطي < نهاية بطيئة
        val slow = TransitionMath.ease("ease_in", 0.25)
        val smooth = TransitionMath.ease("smooth", 0.25)
        val linear = TransitionMath.ease("linear", 0.25)
        val fast = TransitionMath.ease("ease_out", 0.25)
        assertTrue(slow < smooth && smooth < linear && linear < fast)
        // ارتداد يتجاوز 1 قبل النهاية ثم يستقر، ولا يهبط تحت 0
        assertTrue(TransitionMath.ease("back", 0.8) > 1.0)
        var u = 0.0
        while (u <= 1.0) {
            assertTrue(TransitionMath.ease("back", u) >= 0.0)
            u += 0.01
        }
        // مجهول/غياب = ناعم (مسودة أقدم)
        assertEquals(
            TransitionMath.ease("smooth", 0.3),
            TransitionMath.ease(null, 0.3), 1e-9
        )
        assertEquals(
            "smooth", TransitionMath.easingById("bogus").id
        )
    }

    @Test fun easingReachesPoseAndWindowAlphaClamped() {
        // انزلاق بخطي عند الربع: إزاحة 0.75 بالضبط
        val pose = TransitionMath.poseAt("slide_left", 0.25, "linear")
        assertEquals(0.75f, pose.incoming.txFrac, 0.001f)
        // ارتداد: الموضع يتجاوز مكانه والشفافية مقصوصة عند 1
        val back = TransitionMath.poseAt("slide_left", 0.8, "back")
        assertTrue(back.incoming.txFrac < 0f)
        val fadeBack = TransitionMath.poseAt("fade", 0.8, "back")
        assertEquals(1f, fadeBack.incoming.alpha, 0.001f)
        val shrinkBack =
            TransitionMath.poseAt("shrink_out", 0.8, "back")
        assertEquals(0f, shrinkBack.outgoing.alpha, 0.001f)
        // النافذة تحمل المنحنى وتقدمها مُسهَّل
        val p = projectWith("fade", "ease_in")
        val w = TransitionMath.windowAt(p, 3500)!!
        assertEquals("ease_in", w.easing)
        assertEquals(0.125, w.p, 1e-9)
        // تلاشي للأسود: النصفان بنفس المنحنى
        val half = TransitionMath.poseAt(
            "fadeblack", 0.25, "linear"
        )
        assertEquals(0.5f, half.shadeAlpha, 0.001f)
    }

    @Test fun easingExportExpressionsMatchPreview() {
        // الافتراضي حرفياً كما قبل 4.1
        assertTrue(
            graphOf(projectWith("slide_left", "smooth"))
                .contains("overlay=x='640*(1-((3*pow(")
        )
        assertTrue(
            graphOf(projectWith("slide_left", null))
                .contains("overlay=x='640*(1-((3*pow(")
        )
        assertTrue(
            graphOf(projectWith("slide_left", "linear"))
                .contains("(min(max(t/1.0000,0),1))")
        )
        assertTrue(
            graphOf(projectWith("slide_left", "ease_in"))
                .contains("(pow(min(max(t/1.0000,0),1),3))")
        )
        assertTrue(
            graphOf(projectWith("slide_left", "ease_out"))
                .contains("(1-pow(1-(min(max(t/1.0000,0),1)),3))")
        )
        assertTrue(
            graphOf(projectWith("slide_left", "back"))
                .contains("2.70158*pow((min(max(t/1.0000,0),1))-1,3)")
        )
        // كل منحنى مع كل نوع يبني رسماً بقطعة حدّ
        for (e in TransitionMath.EASINGS) {
            for (t in TransitionMath.TYPES) {
                val g = graphOf(projectWith(t.id, e.id))
                assertTrue("${t.id}/${e.id}", g.contains("[vb0]"))
            }
        }
    }

    @Test fun newTypesPoseAndExport() {
        val dolly = TransitionMath.poseAt("dolly_through", 0.5)
        assertEquals(1.25f, dolly.outgoing.scale, 0.001f)
        assertEquals(0.925f, dolly.incoming.scale, 0.001f)
        val spin = TransitionMath.poseAt("spin_in", 0.5)
        assertEquals(-90f, spin.incoming.rotationDeg, 0.001f)
        val sqH = TransitionMath.poseAt("squeeze_h", 0.5)
        assertEquals(0.55f, sqH.incoming.scaleX, 0.001f)
        assertEquals(1f, sqH.incoming.scaleY, 0.001f)
        val sqV = TransitionMath.poseAt("squeeze_v", 0.5)
        assertEquals(0.55f, sqV.incoming.scaleY, 0.001f)
        // ارتداد هابط/يسار: بداية خارج الإطار من الجهة الصحيحة
        assertEquals(
            -1f,
            TransitionMath.poseAt("bounce_down", 0.0)
                .incoming.tyFrac, 0.001f
        )
        assertEquals(
            -1f,
            TransitionMath.poseAt("bounce_left", 0.0)
                .incoming.txFrac, 0.001f
        )
        val arc = TransitionMath.poseAt("arc_in", 0.5)
        assertEquals(-0.25f, arc.incoming.tyFrac, 0.001f)
        // تعبيرات التصدير المميزة لكل جديد
        val markers = mapOf(
            "dolly_through" to "iw*(1+0.5*(",
            "spin_in" to "(-180)*PI/180",
            "zoom_corner_br" to "0.3*(1-(",
            "squeeze_h" to "iw*(0.1+0.9*(",
            "squeeze_v" to "ih*(0.1+0.9*(",
            "circle_tr" to "hypot(X-W,Y)",
            "circle_bl" to "hypot(X,Y-H)",
            "arc_in" to "0.25*sin(("
        )
        for ((type, marker) in markers) {
            assertTrue(type, graphOf(projectWith(type, "smooth"))
                .contains(marker))
        }
    }

    @Test fun arabicSearchNormalization() {
        // ة/ه وهمزات وتشكيل لا تحجب النتيجة
        assertTrue(
            TransitionMath.filter(null, "ستاره")
                .any { it.id == "curtain_h" }
        )
        assertTrue(
            TransitionMath.filter(null, "إرتداد")
                .any { it.id == "bounce_up" }
        )
        assertTrue(
            TransitionMath.filter(null, "مُعيّنة")
                .any { it.id == "diamond" }
        )
        assertTrue(
            TransitionMath.filter(null, "دائريه من اعلى اليمين")
                .any { it.id == "circle_tr" }
        )
    }

    @Test fun normalizeFixesUnknownEasing() {
        val p = projectWith("fade", "bogus")
        p.normalize()
        assertEquals("smooth", p.clips[0].transitionAfter?.easing)
        val kept = projectWith("fade", "back")
        kept.normalize()
        assertEquals("back", kept.clips[0].transitionAfter?.easing)
    }
}
