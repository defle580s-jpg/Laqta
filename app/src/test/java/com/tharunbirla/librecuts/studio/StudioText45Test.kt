package com.tharunbirla.librecuts.studio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 4.5: جولة نصوص ثالثة — 48 نمطاً و20 حركة، عينة بطاقات حية، بلا تراجع فارغ. */
class StudioText45Test {

    private fun item(animIn: String = "none", animOut: String = "none") = TextItem(
        text = "نص", startMs = 1000, durationMs = 4000,
        xFrac = 0.5f, yFrac = 0.8f, sizeFrac = 0.06f,
        animIn = animIn, animInMs = 1000, animOut = animOut, animOutMs = 1000
    )

    @Test fun newPresetsExistAndSearchable() {
        for (id in listOf(
            "title_forest", "title_gold_slant", "title_sky_outline",
            "sub_purple", "sub_amber_outline", "sub_pink_outline",
            "pop_electric", "pop_yellow_tag", "pop_glow_green",
            "calm_rose", "calm_sky", "calm_brown_slant"
        )) {
            assertTrue(id, TextStyles.presets.any { it.id == id })
        }
        // بحث متسامح يجد الجديد، والقديم بمعرفاته كما هو
        assertEquals(1, TextStyles.filter(null, "كهربائي").size)
        assertEquals(1, TextStyles.filter(null, "بنفسجيه").size)
        assertTrue(TextStyles.presets.any { it.id == "title_bold" })
        // كل نمط جديد يطبق ويماثل نفسه فوراً
        for (p in TextStyles.presets) {
            val it = item()
            p.applyTo(it)
            assertTrue(p.id, p.matches(it))
        }
    }

    @Test fun newAnimsEndpointsExportAndNormalize() {
        for (anim in listOf("wave", "tilt", "punch", "flip")) {
            val settled = TextMath.poseAt(item(animIn = anim), 2500)!!
            assertEquals(anim, 1f, settled.opacity, 0.001f)
            assertEquals(anim, 1f, settled.scale, 0.001f)
            assertEquals(anim, 0.5f, settled.xFrac, 0.001f)
            assertEquals(anim, 0.8f, settled.yFrac, 0.001f)
            assertEquals(anim, 0f, settled.rotationDeg, 0.001f)
            assertEquals(anim, 0f,
                TextMath.poseAt(item(animIn = anim), 1000)!!.opacity, 0.001f)
            // تعبير تصدير لكل قناة متغيرة يذكر صيغة الحركة نفسها
            assertTrue(anim, TextMath.isVarying(item(animIn = anim),
                TextMath.Channel.OPACITY))
        }
        assertTrue(TextMath.channelExpression(item(animIn = "wave"),
            TextMath.Channel.Y).contains("0.045*sin("))
        assertTrue(TextMath.channelExpression(item(animOut = "tilt"),
            TextMath.Channel.ROTATION).contains("+32*"))
        assertTrue(TextMath.channelExpression(item(animIn = "punch"),
            TextMath.Channel.SCALE).contains("1+0.9*(1-"))
        assertTrue(TextMath.channelExpression(item(animOut = "flip"),
            TextMath.Channel.SCALE).contains("0.12+0.88*abs(2*"))
        assertEquals(1.9f, TextMath.maxScale(item(animIn = "punch")), 0.001f)
        // مجال الدوران يشمل الجديد فلا تُقصّ الأطراف تصديراً
        assertEquals(-32f to 0f, TextMath.rotationRange(item(animIn = "tilt")))
        assertEquals(0f to 32f, TextMath.rotationRange(item(animOut = "tilt")))
        assertEquals(-10f to 10f, TextMath.rotationRange(item(animIn = "wave")))
        // النص يقبلها في المسودة والتراكب يرفضها
        val overlay = OverlayItem(animIn = "wave")
        val text = item(animIn = "wave")
        StudioProject(
            textItems = mutableListOf(text), overlayItems = mutableListOf(overlay)
        ).normalize()
        assertEquals("wave", text.animIn)
        assertEquals("none", overlay.animIn)
    }
}
