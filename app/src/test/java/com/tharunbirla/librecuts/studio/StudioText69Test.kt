package com.tharunbirla.librecuts.studio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 6.9: جولة نصوص سابعة — 96 نمطاً و36 حركة، حد اختيار حي، ظل يُحيا. */
class StudioText69Test {

    private fun item(animIn: String = "none", animOut: String = "none") = TextItem(
        text = "نص", startMs = 1000, durationMs = 4000,
        xFrac = 0.5f, yFrac = 0.8f, sizeFrac = 0.06f,
        animIn = animIn, animInMs = 1000, animOut = animOut, animOutMs = 1000
    )

    @Test fun newPresetsExistSearchableAndApply() {
        for (id in listOf(
            "title_yellow_blast", "title_pink_outline", "title_brown_sky",
            "sub_white_red", "sub_phosphor", "sub_lilac_outline",
            "pop_hot_pink_bar", "pop_gold_navy_outline", "pop_fire_glow",
            "calm_gray_pale_yellow", "calm_slate_peri", "calm_olive_cream"
        )) {
            assertTrue(id, TextStyles.presets.any { it.id == id })
        }
        assertEquals(96, TextStyles.presets.size)
        for (cat in TextStyles.categories) {
            assertEquals(cat, 24, TextStyles.CATEGORY_COUNTS[cat])
        }
        assertEquals(1, TextStyles.filter(null, "أصفر صارخ").size)
        assertEquals(1, TextStyles.filter(null, "فسفورية").size)
        assertEquals(1, TextStyles.filter(null, "ناري").size)
        assertEquals(1, TextStyles.filter(null, "على كريمي").size)
        // القديم أولاً بمعرفاته، وكل نمط يطبق ويماثل نفسه فوراً،
        // وقيمه داخل مدى منزلقات اللوحة فلا قفزة عند أول لمس
        assertEquals("title_bold", TextStyles.presets.first().id)
        for (p in TextStyles.presets) {
            val it = item()
            p.applyTo(it)
            assertTrue(p.id, p.matches(it))
            assertTrue(p.id, p.strokeWidthFrac in 0f..0.40f)
            assertTrue(p.id, p.shadowBlurFrac in 0f..0.50f)
            assertTrue(p.id, p.lineSpacing in 0.8f..2.0f)
            assertTrue(p.id, p.textScaleX in 0.7f..1.3f)
            assertTrue(p.id, p.skewX in -0.3f..0.3f)
            assertTrue(p.id, p.letterSpacingEm in 0f..0.30f)
        }
        // تعديل يدوي بعد التطبيق يكسر المطابقة (حد البطاقة يتبعها في اللوحة)
        val it = item()
        TextStyles.presets.first { it.id == "pop_fire_glow" }.applyTo(it)
        it.color = 0xFF000000.toInt()
        assertFalse(TextStyles.presets.first { it.id == "pop_fire_glow" }.matches(it))
    }

    @Test fun newAnimsEndpointsExportAndNormalize() {
        for (anim in listOf("comet", "jelly", "tornado", "whip")) {
            val settled = TextMath.poseAt(item(animIn = anim), 2500)!!
            assertEquals(anim, 1f, settled.opacity, 0.001f)
            assertEquals(anim, 1f, settled.scale, 0.001f)
            assertEquals(anim, 0.5f, settled.xFrac, 0.001f)
            assertEquals(anim, 0.8f, settled.yFrac, 0.001f)
            assertEquals(anim, 0f, settled.rotationDeg, 0.001f)
            assertEquals(anim, 0f,
                TextMath.poseAt(item(animIn = anim), 1000)!!.opacity, 0.001f)
            val before = TextMath.poseAt(item(animOut = anim), 2500)!!
            assertEquals(anim, 1f, before.opacity, 0.001f)
            assertEquals(anim, 1f, before.scale, 0.001f)
            assertTrue(anim, TextMath.isVarying(item(animIn = anim),
                TextMath.Channel.OPACITY))
            assertTrue(anim, TextMath.isVarying(item(animOut = anim),
                TextMath.Channel.SCALE))
            assertTrue(anim, TextMath.isVarying(item(animIn = anim),
                TextMath.Channel.ROTATION))
        }
        assertTrue(TextMath.isVarying(item(animIn = "comet"), TextMath.Channel.X))
        assertTrue(TextMath.isVarying(item(animIn = "comet"), TextMath.Channel.Y))
        assertTrue(TextMath.isVarying(item(animIn = "jelly"), TextMath.Channel.Y))
        assertFalse(TextMath.isVarying(item(animIn = "jelly"), TextMath.Channel.X))
        assertTrue(TextMath.isVarying(item(animIn = "tornado"), TextMath.Channel.X))
        assertTrue(TextMath.isVarying(item(animIn = "whip"), TextMath.Channel.X))
        assertFalse(TextMath.isVarying(item(animIn = "whip"), TextMath.Channel.Y))
        // ذروة الهلامي في maxScale فلا تضبب صورة التصدير، والباقي بلا تجاوز
        assertEquals(1.3f, TextMath.maxScale(item(animIn = "jelly")), 0.001f)
        assertEquals(1.3f, TextMath.maxScale(item(animOut = "jelly")), 0.001f)
        for (anim in listOf("comet", "tornado", "whip")) {
            assertEquals(anim, 1f, TextMath.maxScale(item(animIn = anim)), 0.001f)
            assertEquals(anim, 1f, TextMath.maxScale(item(animOut = anim)), 0.001f)
        }
        // تعبيرات التصدير تحمل صيغ المعاينة نفسها
        assertTrue(TextMath.channelExpression(item(animIn = "comet"),
            TextMath.Channel.X).contains("-0.30*(1-"))
        assertTrue(TextMath.channelExpression(item(animOut = "comet"),
            TextMath.Channel.Y).contains("-0.18*"))
        assertTrue(TextMath.channelExpression(item(animIn = "jelly"),
            TextMath.Channel.SCALE).contains("1+0.35*sin("))
        assertTrue(TextMath.channelExpression(item(animOut = "tornado"),
            TextMath.Channel.ROTATION).contains("-360*"))
        assertTrue(TextMath.channelExpression(item(animIn = "tornado"),
            TextMath.Channel.SCALE).contains("0.25+0.75*"))
        assertTrue(TextMath.channelExpression(item(animIn = "whip"),
            TextMath.Channel.ROTATION).contains("-55*sin("))
        assertTrue(TextMath.channelExpression(item(animOut = "whip"),
            TextMath.Channel.SCALE).contains("1-0.25*sin("))
        // مجال الدوران يشمل الجديد فلا تُقصّ الأطراف تصديراً
        assertEquals(-40f to 0f, TextMath.rotationRange(item(animIn = "comet")))
        assertEquals(0f to 40f, TextMath.rotationRange(item(animOut = "comet")))
        assertEquals(-8f to 8f, TextMath.rotationRange(item(animIn = "jelly")))
        assertEquals(0f to 360f, TextMath.rotationRange(item(animIn = "tornado")))
        assertEquals(-360f to 0f, TextMath.rotationRange(item(animOut = "tornado")))
        assertEquals(-42f to 14f, TextMath.rotationRange(item(animIn = "whip")))
        assertEquals(-14f to 42f, TextMath.rotationRange(item(animOut = "whip")))
        // النص يقبلها في المسودة والتراكب يرفضها
        val overlay = OverlayItem(animIn = "tornado")
        val text = item(animIn = "comet", animOut = "whip")
        StudioProject(
            textItems = mutableListOf(text), overlayItems = mutableListOf(overlay)
        ).normalize()
        assertEquals("comet", text.animIn)
        assertEquals("whip", text.animOut)
        assertEquals("none", overlay.animIn)
    }

    @Test fun invisibleShadowColorStaysDisabledUntilRevived() {
        // أساس عيب 6.9: لون ظل شفاف في مسودة خارجية يُطفأ في التطبيع،
        // ومنزلق التمويه يحييه بلون افتراضي عند أول تحريك (في اللوحة)
        val text = item().apply {
            shadowEnabled = true
            shadowColor = 0x00112233
            shadowBlurFrac = 0.3f
        }
        StudioProject(textItems = mutableListOf(text)).normalize()
        assertFalse(text.shadowEnabled)
        assertEquals(0, text.shadowColor ushr 24)
    }
}
