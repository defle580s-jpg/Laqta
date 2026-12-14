package com.tharunbirla.librecuts.studio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 6.3: جولة نصوص سادسة — 84 نمطاً و32 حركة، خفة وضع، عيب معاملة. */
class StudioText63Test {

    private fun item(animIn: String = "none", animOut: String = "none") = TextItem(
        text = "نص", startMs = 1000, durationMs = 4000,
        xFrac = 0.5f, yFrac = 0.8f, sizeFrac = 0.06f,
        animIn = animIn, animInMs = 1000, animOut = animOut, animOutMs = 1000
    )

    @Test fun newPresetsExistSearchableAndApply() {
        for (id in listOf(
            "title_crimson_slant", "title_ice_outline", "title_copper",
            "sub_black_yellow_bar", "sub_teal_outline", "sub_violet_bar_left",
            "pop_glow_lime", "pop_magenta_outline", "pop_navy_gold_tag",
            "calm_mist", "calm_clay", "calm_pine"
        )) {
            assertTrue(id, TextStyles.presets.any { it.id == id })
        }
        assertEquals(96, TextStyles.presets.size)
        for (cat in TextStyles.categories) {
            assertEquals(cat, 24, TextStyles.CATEGORY_COUNTS[cat])
        }
        assertEquals(1, TextStyles.filter(null, "قرمزي").size)
        assertEquals(1, TextStyles.filter(null, "جليدي").size)
        assertEquals(1, TextStyles.filter(null, "توهج ليموني").size)
        assertEquals(1, TextStyles.filter(null, "صنوبري").size)
        assertEquals(1, TextStyles.filter(null, "ضبابي").size)
        // القديم أولاً بمعرفاته، وكل نمط يطبق ويماثل نفسه فوراً
        assertEquals("title_bold", TextStyles.presets.first().id)
        for (p in TextStyles.presets) {
            val it = item()
            p.applyTo(it)
            assertTrue(p.id, p.matches(it))
        }
    }

    @Test fun newAnimsEndpointsExportAndNormalize() {
        for (anim in listOf("stamp", "boomerang", "twirl_drop", "fold")) {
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
        assertTrue(TextMath.isVarying(item(animIn = "boomerang"),
            TextMath.Channel.X))
        assertTrue(TextMath.isVarying(item(animIn = "twirl_drop"),
            TextMath.Channel.Y))
        assertTrue(TextMath.isVarying(item(animIn = "fold"),
            TextMath.Channel.Y))
        // ذروة الختم في maxScale فلا تضبب صورة التصدير، والباقي بلا تجاوز
        assertEquals(2.4f, TextMath.maxScale(item(animIn = "stamp")), 0.001f)
        assertEquals(2.4f, TextMath.maxScale(item(animOut = "stamp")), 0.001f)
        for (anim in listOf("boomerang", "twirl_drop", "fold")) {
            assertEquals(anim, 1f, TextMath.maxScale(item(animIn = anim)), 0.001f)
            assertEquals(anim, 1f, TextMath.maxScale(item(animOut = anim)), 0.001f)
        }
        // تعبيرات التصدير تحمل صيغ المعاينة نفسها
        assertTrue(TextMath.channelExpression(item(animIn = "stamp"),
            TextMath.Channel.SCALE).contains("1+1.4*(1-"))
        assertTrue(TextMath.channelExpression(item(animOut = "stamp"),
            TextMath.Channel.SCALE).contains("1+1.4*"))
        assertTrue(TextMath.channelExpression(item(animIn = "boomerang"),
            TextMath.Channel.X).contains("+0.16*sin("))
        assertTrue(TextMath.channelExpression(item(animOut = "boomerang"),
            TextMath.Channel.ROTATION).contains("-35*sin("))
        assertTrue(TextMath.channelExpression(item(animIn = "twirl_drop"),
            TextMath.Channel.ROTATION).contains("-180*(1-"))
        assertTrue(TextMath.channelExpression(item(animOut = "fold"),
            TextMath.Channel.SCALE).contains("1-0.85*"))
        // مجال الدوران يشمل الجديد فلا تُقصّ الأطراف تصديراً
        assertEquals(-12f to 0f, TextMath.rotationRange(item(animIn = "stamp")))
        assertEquals(0f to 35f, TextMath.rotationRange(item(animIn = "boomerang")))
        assertEquals(-35f to 0f, TextMath.rotationRange(item(animOut = "boomerang")))
        assertEquals(-180f to 0f, TextMath.rotationRange(item(animIn = "twirl_drop")))
        assertEquals(0f to 180f, TextMath.rotationRange(item(animOut = "twirl_drop")))
        assertEquals(0f to 18f, TextMath.rotationRange(item(animIn = "fold")))
        assertEquals(-18f to 0f, TextMath.rotationRange(item(animOut = "fold")))
        // النص يقبلها في المسودة والتراكب يرفضها
        val overlay = OverlayItem(animIn = "stamp")
        val text = item(animIn = "stamp", animOut = "fold")
        StudioProject(
            textItems = mutableListOf(text), overlayItems = mutableListOf(overlay)
        ).normalize()
        assertEquals("stamp", text.animIn)
        assertEquals("fold", text.animOut)
        assertEquals("none", overlay.animIn)
    }

    @Test fun basePoseSortedAndUnsortedKeyframesAgree() {
        // خفة 6.3: المرتب لا يُفرز من جديد، وغير المرتب بنفس النتيجة
        fun kf(off: Long, x: Float) = TextKeyframe(
            offsetMs = off, xFrac = x, yFrac = 0.8f,
            scale = 1f, rotationDeg = 0f, opacity = 1f
        )
        val sorted = item().apply {
            keyframes = mutableListOf(kf(0, 0.2f), kf(1000, 0.6f), kf(2000, 0.4f))
        }
        val shuffled = item().apply {
            keyframes = mutableListOf(kf(2000, 0.4f), kf(0, 0.2f), kf(1000, 0.6f))
        }
        for (off in listOf(0L, 500L, 1000L, 1500L, 2500L)) {
            assertEquals(off.toString(),
                TextMath.basePoseAt(sorted, off).xFrac,
                TextMath.basePoseAt(shuffled, off).xFrac, 0.001f)
        }
        assertEquals(0.4f, TextMath.basePoseAt(sorted, 500).xFrac, 0.001f)
    }
}
