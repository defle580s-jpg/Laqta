package com.tharunbirla.librecuts.studio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sqrt

/** 3.9: جولة نصوص ثانية — 36 نمطاً و5 حركات جديدة متميزة ببصمة. */
class StudioText39Test {

    private fun item(animIn: String = "none", animOut: String = "none") = TextItem(
        text = "نص", startMs = 1000, durationMs = 4000,
        xFrac = 0.5f, yFrac = 0.8f, sizeFrac = 0.06f,
        animIn = animIn, animInMs = 1000, animOut = animOut, animOutMs = 1000
    )

    private fun rgb(c: Int): List<Double> {
        val a = (c ushr 24) / 255.0
        return listOf(
            ((c shr 16) and 0xFF) / 255.0 * a,
            ((c shr 8) and 0xFF) / 255.0 * a,
            (c and 0xFF) / 255.0 * a, a
        )
    }

    @Test fun presets96WithFingerprintNoNearDuplicates() {
        assertEquals(96, TextStyles.presets.size)
        fun vec(p: TextStyles.Preset): List<Double> =
            rgb(p.color) + rgb(p.bgColor) + rgb(p.strokeColor) +
                rgb(if (p.shadowEnabled) p.shadowColor else 0) + listOf(
                p.sizeFrac * 8.0, p.lineSpacing.toDouble(), p.textScaleX.toDouble(),
                p.skewX * 2.0, p.letterSpacingEm * 2.0, p.strokeWidthFrac.toDouble(),
                if (p.shadowEnabled) p.shadowBlurFrac.toDouble() else 0.0
            )
        var min = Double.MAX_VALUE
        var pair = ""
        for (i in TextStyles.presets.indices) {
            for (j in i + 1 until TextStyles.presets.size) {
                val a = TextStyles.presets[i]
                val b = TextStyles.presets[j]
                var d = vec(a).zip(vec(b)).sumOf { (x, y) -> (x - y) * (x - y) }
                if (a.fontId != b.fontId) d += 0.25
                if (a.align != b.align) d += 0.25
                d = sqrt(d)
                if (d < min) { min = d; pair = "${a.id}/${b.id}" }
            }
        }
        assertTrue("أقرب نمطين $pair بمسافة $min", min > 0.15)
        // بحث عربي متسامح: ه بدل ة وهمزات
        assertTrue(TextStyles.filter(null, "ترجمه").isNotEmpty())
        assertTrue(TextStyles.filter(null, "كلاسيكي مائل").size == 1)
        assertEquals(24, TextStyles.filter("بارز", "").size)
    }

    @Test fun newAnimsEndpointsAndFingerprint() {
        val all = listOf(
            "none", "fade", "slide_up", "slide_down", "slide_left", "slide_right",
            "zoom", "pop", "bounce_drop", "spin", "rise_fade", "shrink",
            "swing", "shake", "elastic", "spiral", "drift",
            "wave", "tilt", "punch", "flip",
            "arc", "roll", "heartbeat", "zigzag",
            "orbit", "swoop", "hang", "breathe",
            "stamp", "boomerang", "twirl_drop", "fold",
            "comet", "jelly", "tornado", "whip"
        )
        for (anim in listOf("swing", "shake", "elastic", "spiral", "drift")) {
            val settled = TextMath.poseAt(item(animIn = anim), 2500)!!
            assertEquals(1f, settled.opacity, 0.001f)
            assertEquals(1f, settled.scale, 0.001f)
            assertEquals(0.5f, settled.xFrac, 0.001f)
            assertEquals(0.8f, settled.yFrac, 0.001f)
            assertEquals(0f, settled.rotationDeg, 0.001f)
            assertEquals(0f, TextMath.poseAt(item(animIn = anim), 1000)!!.opacity, 0.001f)
        }
        // بصمة وضع كل حركة (دخولاً وخروجاً) لا شبه مكرر بين أي حركتين
        fun vec(anim: String, entering: Boolean): List<Double> {
            val out = mutableListOf<Double>()
            for (p in listOf(200L, 400L, 600L, 800L)) {
                val t = if (entering) 1000 + p else 4000 + p
                val pose = TextMath.poseAt(
                    if (entering) item(animIn = anim) else item(animOut = anim), t
                )!!
                out += listOf(
                    (pose.xFrac - 0.5) * 3, (pose.yFrac - 0.8) * 3,
                    pose.scale.toDouble(), pose.rotationDeg / 90.0,
                    pose.opacity.toDouble()
                )
            }
            return out
        }
        for (entering in listOf(true, false)) {
            var min = Double.MAX_VALUE
            var pair = ""
            for (i in all.indices) for (j in i + 1 until all.size) {
                val d = sqrt(
                    vec(all[i], entering).zip(vec(all[j], entering))
                        .sumOf { (x, y) -> (x - y) * (x - y) }
                )
                if (d < min) { min = d; pair = "${all[i]}/${all[j]}" }
            }
            assertTrue("أقرب حركتين $pair بمسافة $min", min > 0.08)
        }
    }

    @Test fun newAnimsExportVaryingAndRotationRange() {
        val spiral = item(animIn = "spiral")
        for (ch in TextMath.Channel.values()) {
            assertTrue("$ch", TextMath.isVarying(spiral, ch))
        }
        assertTrue(
            TextMath.channelExpression(spiral, TextMath.Channel.ROTATION)
                .contains("-270*(1-")
        )
        assertTrue(
            TextMath.channelExpression(item(animOut = "elastic"), TextMath.Channel.SCALE)
                .contains("1+0.8*")
        )
        assertTrue(
            TextMath.channelExpression(item(animIn = "shake"), TextMath.Channel.X)
                .contains("sin(")
        )
        assertTrue(TextMath.isVarying(item(animIn = "drift"), TextMath.Channel.Y))
        assertTrue(TextMath.isVarying(item(animIn = "swing"), TextMath.Channel.ROTATION))
        assertEquals(1.8f, TextMath.maxScale(item(animOut = "elastic")), 0.001f)
        // عيب 3.9: مجال الدوران يشمل الحركة فلا تُقصّ أطراف spin/spiral تصديراً
        assertEquals(-120f to 0f, TextMath.rotationRange(item(animIn = "spin")))
        assertEquals(0f to 270f, TextMath.rotationRange(item(animOut = "spiral")))
        assertEquals(-22f to 22f, TextMath.rotationRange(item(animIn = "swing")))
        val still = item(animIn = "spin").apply { animInMs = 0 }
        assertEquals(0f to 0f, TextMath.rotationRange(still))
        // التراكب لا يقبل حركات النص الجديدة
        val overlay = OverlayItem(animIn = "spiral")
        val text = item(animIn = "spiral")
        StudioProject(
            textItems = mutableListOf(text), overlayItems = mutableListOf(overlay)
        ).normalize()
        assertEquals("spiral", text.animIn)
        assertEquals("none", overlay.animIn)
    }
}
