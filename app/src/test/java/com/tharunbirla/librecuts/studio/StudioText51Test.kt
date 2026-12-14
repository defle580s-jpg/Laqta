package com.tharunbirla.librecuts.studio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 5.1: جولة نصوص رابعة — 60 نمطاً و24 حركة، لوحة أخف، منزلق مدة متزامن. */
class StudioText51Test {

    private fun item(animIn: String = "none", animOut: String = "none") = TextItem(
        text = "نص", startMs = 1000, durationMs = 4000,
        xFrac = 0.5f, yFrac = 0.8f, sizeFrac = 0.06f,
        animIn = animIn, animInMs = 1000, animOut = animOut, animOutMs = 1000
    )

    @Test fun newPresetsExistSearchableAndApply() {
        for (id in listOf(
            "title_red_dark", "title_teal_outline", "title_mono_blue",
            "sub_green_outline", "sub_white_bar", "sub_sky_bar",
            "pop_glow_purple", "pop_forest_tag", "pop_red_outline",
            "calm_lavender", "calm_olive", "calm_beige"
        )) {
            assertTrue(id, TextStyles.presets.any { it.id == id })
        }
        assertEquals(24, TextStyles.filter("هادئ", "").size)
        assertEquals(1, TextStyles.filter(null, "فيروزي").size)
        assertEquals(1, TextStyles.filter(null, "لافندر").size)
        assertEquals(1, TextStyles.filter(null, "زيتوني").size)
        // القديم أولاً بمعرفاته، وكل نمط يطبق ويماثل نفسه فوراً
        assertEquals("title_bold", TextStyles.presets.first().id)
        for (p in TextStyles.presets) {
            val it = item()
            p.applyTo(it)
            assertTrue(p.id, p.matches(it))
        }
    }

    @Test fun newAnimsEndpointsExportAndNormalize() {
        for (anim in listOf("arc", "roll", "heartbeat", "zigzag")) {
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
        }
        // قنوات متغيرة صحيحة لكل حركة
        assertTrue(TextMath.isVarying(item(animIn = "arc"), TextMath.Channel.Y))
        assertTrue(TextMath.isVarying(item(animIn = "arc"), TextMath.Channel.SCALE))
        assertTrue(TextMath.isVarying(item(animIn = "roll"), TextMath.Channel.ROTATION))
        assertTrue(TextMath.isVarying(item(animIn = "heartbeat"), TextMath.Channel.SCALE))
        assertTrue(TextMath.isVarying(item(animIn = "zigzag"), TextMath.Channel.X))
        // تعبيرات التصدير تحمل صيغ المعاينة نفسها
        assertTrue(TextMath.channelExpression(item(animIn = "arc"),
            TextMath.Channel.Y).contains("-0.10*sin("))
        assertTrue(TextMath.channelExpression(item(animOut = "roll"),
            TextMath.Channel.ROTATION).contains("+180*"))
        assertTrue(TextMath.channelExpression(item(animIn = "heartbeat"),
            TextMath.Channel.SCALE).contains("1+0.22*abs(sin("))
        assertTrue(TextMath.channelExpression(item(animOut = "zigzag"),
            TextMath.Channel.X).contains("+0.05*sin("))
        assertEquals(1.22f, TextMath.maxScale(item(animIn = "heartbeat")), 0.001f)
        // مجال الدوران يشمل الجديد فلا تُقصّ الأطراف تصديراً
        assertEquals(-180f to 0f, TextMath.rotationRange(item(animIn = "roll")))
        assertEquals(0f to 180f, TextMath.rotationRange(item(animOut = "roll")))
        assertEquals(-8f to 8f, TextMath.rotationRange(item(animIn = "zigzag")))
        // النص يقبلها في المسودة والتراكب يرفضها
        val overlay = OverlayItem(animIn = "arc")
        val text = item(animIn = "arc")
        StudioProject(
            textItems = mutableListOf(text), overlayItems = mutableListOf(overlay)
        ).normalize()
        assertEquals("arc", text.animIn)
        assertEquals("none", overlay.animIn)
    }
}
