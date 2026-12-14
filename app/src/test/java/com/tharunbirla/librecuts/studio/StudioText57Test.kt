package com.tharunbirla.librecuts.studio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 5.7: جولة نصوص خامسة — 72 نمطاً و28 حركة، بحث جاهز، مدة صفر تُصلح. */
class StudioText57Test {

    private fun item(animIn: String = "none", animOut: String = "none") = TextItem(
        text = "نص", startMs = 1000, durationMs = 4000,
        xFrac = 0.5f, yFrac = 0.8f, sizeFrac = 0.06f,
        animIn = animIn, animInMs = 1000, animOut = animOut, animOutMs = 1000
    )

    @Test fun newPresetsExistSearchableAndApply() {
        for (id in listOf(
            "title_emerald", "title_magenta_bar", "title_indigo_outline",
            "sub_cyan_outline", "sub_orange_bar", "sub_lime_dark",
            "pop_glow_orange", "pop_teal_tag", "pop_violet_outline",
            "calm_mint", "calm_peach", "calm_steel"
        )) {
            assertTrue(id, TextStyles.presets.any { it.id == id })
        }
        for (cat in TextStyles.categories) {
            assertEquals(cat, 24, TextStyles.CATEGORY_COUNTS[cat])
            assertEquals(cat, 24, TextStyles.filter(cat, "").size)
        }
        // بحث متعدد الكلمات ومتسامح بنص جاهز التطبيع
        assertEquals(1, TextStyles.filter(null, "زمردي عريض").size)
        assertEquals(1, TextStyles.filter(null, "خوخي").size)
        assertEquals(1, TextStyles.filter(null, "فولاذي").size)
        assertTrue(TextStyles.presets.all { it.searchText.isNotEmpty() })
        // القديم أولاً بمعرفاته، وكل نمط يطبق ويماثل نفسه فوراً
        assertEquals("title_bold", TextStyles.presets.first().id)
        for (p in TextStyles.presets) {
            val it = item()
            p.applyTo(it)
            assertTrue(p.id, p.matches(it))
        }
    }

    @Test fun newAnimsEndpointsExportAndNormalize() {
        for (anim in listOf("orbit", "swoop", "hang", "breathe")) {
            val settled = TextMath.poseAt(item(animIn = anim), 2500)!!
            assertEquals(anim, 1f, settled.opacity, 0.001f)
            assertEquals(anim, 1f, settled.scale, 0.001f)
            assertEquals(anim, 0.5f, settled.xFrac, 0.001f)
            assertEquals(anim, 0.8f, settled.yFrac, 0.001f)
            assertEquals(anim, 0f, settled.rotationDeg, 0.001f)
            assertEquals(anim, 0f,
                TextMath.poseAt(item(animIn = anim), 1000)!!.opacity, 0.001f)
            assertTrue(anim, TextMath.isVarying(item(animIn = anim),
                TextMath.Channel.OPACITY))
            assertTrue(anim, TextMath.isVarying(item(animOut = anim),
                TextMath.Channel.OPACITY))
            // لا ذروة حجم فوق الأساس فلا ضبابية تصدير
            assertEquals(anim, 1f, TextMath.maxScale(item(animIn = anim)), 0.001f)
            assertEquals(anim, 1f, TextMath.maxScale(item(animOut = anim)), 0.001f)
        }
        assertTrue(TextMath.isVarying(item(animIn = "orbit"), TextMath.Channel.X))
        assertTrue(TextMath.isVarying(item(animIn = "orbit"), TextMath.Channel.ROTATION))
        assertTrue(TextMath.isVarying(item(animIn = "swoop"), TextMath.Channel.Y))
        assertTrue(TextMath.isVarying(item(animIn = "swoop"), TextMath.Channel.SCALE))
        assertTrue(TextMath.isVarying(item(animIn = "hang"), TextMath.Channel.Y))
        assertTrue(TextMath.isVarying(item(animIn = "breathe"), TextMath.Channel.SCALE))
        // تعبيرات التصدير تحمل صيغ المعاينة نفسها
        assertTrue(TextMath.channelExpression(item(animIn = "orbit"),
            TextMath.Channel.X).contains("0.10*(cos("))
        assertTrue(TextMath.channelExpression(item(animOut = "swoop"),
            TextMath.Channel.X).contains("+0.20*"))
        assertTrue(TextMath.channelExpression(item(animIn = "hang"),
            TextMath.Channel.ROTATION).contains("+28*sin("))
        assertTrue(TextMath.channelExpression(item(animOut = "breathe"),
            TextMath.Channel.SCALE).contains("1-0.5*"))
        // مجال الدوران يشمل الجديد فلا تُقصّ الأطراف تصديراً
        assertEquals(-45f to 45f, TextMath.rotationRange(item(animIn = "orbit")))
        assertEquals(-25f to 0f, TextMath.rotationRange(item(animIn = "swoop")))
        assertEquals(0f to 25f, TextMath.rotationRange(item(animOut = "swoop")))
        assertEquals(-28f to 28f, TextMath.rotationRange(item(animOut = "hang")))
        // النص يقبلها في المسودة والتراكب يرفضها
        val overlay = OverlayItem(animIn = "orbit")
        val text = item(animIn = "orbit")
        StudioProject(
            textItems = mutableListOf(text), overlayItems = mutableListOf(overlay)
        ).normalize()
        assertEquals("orbit", text.animIn)
        assertEquals("none", overlay.animIn)
    }
}
