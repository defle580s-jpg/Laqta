package com.tharunbirla.librecuts.studio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 3.3: مكتبة أنماط/حركات نص أكبر — كتالوج صادق وصيغ معاينة=تصدير. */
class StudioText33Test {

    private val knownFonts = setOf(
        "cairo", "cairo_bold", "cairo_italic", "system", "system_bold",
        "system_italic", "serif", "serif_bold", "serif_italic",
        "monospace", "monospace_bold", "roboto", "roboto_bold", "roboto_italic"
    )

    private fun item(animIn: String = "none", animOut: String = "none") = TextItem(
        text = "نص", startMs = 1000, durationMs = 4000,
        xFrac = 0.5f, yFrac = 0.8f, sizeFrac = 0.06f,
        animIn = animIn, animInMs = 1000, animOut = animOut, animOutMs = 1000
    )

    @Test fun presetCatalogIsLargeCategorizedAndDistinct() {
        assertEquals(96, TextStyles.presets.size)
        assertEquals(TextStyles.categories.toSet(),
            TextStyles.presets.map { it.category }.toSet())
        for (cat in TextStyles.categories) {
            assertEquals(24, TextStyles.presets.count { it.category == cat })
        }
        // لا تكرار شبه متطابق: كل تركيبة حقول فريدة
        val tuples = TextStyles.presets.map {
            listOf(it.fontId, it.color, it.strokeColor, it.strokeWidthFrac,
                it.shadowEnabled, it.shadowColor, it.shadowBlurFrac, it.bgColor,
                it.align, it.sizeFrac, it.lineSpacing, it.textScaleX, it.skewX,
                it.letterSpacingEm)
        }
        assertEquals(tuples.size, tuples.toSet().size)
        assertEquals(96, TextStyles.presets.map { it.id }.toSet().size)
        for (p in TextStyles.presets) {
            assertTrue(p.fontId in knownFonts)
            assertTrue(p.sizeFrac in 0.03f..0.1f)
            assertTrue(p.textScaleX in 0.7f..1.3f)
            assertTrue(p.skewX in -0.3f..0.3f)
            assertTrue(p.letterSpacingEm in 0f..0.3f)
        }
    }

    @Test fun presetFilterAndApply() {
        assertEquals(24, TextStyles.filter("ترجمة", "").size)
        assertEquals(96, TextStyles.filter(null, "").size)
        assertTrue(TextStyles.filter(null, "توهج").size == 7)
        assertTrue(TextStyles.filter("عناوين", "توهج").isEmpty())
        assertTrue(TextStyles.filter(null, "لا يوجد").isEmpty())
        val it = item()
        val preset = TextStyles.presets.first { it.id == "pop_neon_pink" }
        preset.applyTo(it)
        assertTrue(preset.matches(it))
        assertEquals("cairo_bold", it.fontId)
        it.color = 0xFF000000.toInt()
        assertFalse(preset.matches(it))
    }

    @Test fun newAnimsPoseEndpointsAndMid() {
        for (anim in listOf("pop", "bounce_drop", "spin", "rise_fade", "shrink")) {
            val it = item(animIn = anim)
            val start = TextMath.poseAt(it, 1000)!!
            val settled = TextMath.poseAt(it, 2500)!!
            assertEquals(0f, start.opacity, 0.001f)
            assertEquals(1f, settled.opacity, 0.001f)
            assertEquals(1f, settled.scale, 0.001f)
            assertEquals(0.8f, settled.yFrac, 0.001f)
            assertEquals(0f, settled.rotationDeg, 0.001f)
            val out = item(animOut = anim)
            val before = TextMath.poseAt(out, 2500)!!
            assertEquals(1f, before.opacity, 0.001f)
            assertEquals(1f, before.scale, 0.001f)
        }
        // بصمات مميزة لكل حركة في منتصفها
        assertTrue(TextMath.poseAt(item(animIn = "shrink"), 1100)!!.scale > 1.5f)
        assertTrue(TextMath.poseAt(item(animIn = "pop"), 1900)!!.scale > 1f)
        assertTrue(TextMath.poseAt(item(animIn = "spin"), 1100)!!.rotationDeg < -80f)
        assertTrue(TextMath.poseAt(item(animIn = "bounce_drop"), 1100)!!.yFrac < 0.7f)
        assertTrue(TextMath.poseAt(item(animIn = "rise_fade"), 1100)!!.yFrac > 0.85f)
    }

    @Test fun newAnimsExportExpressionsAndVarying() {
        val pop = item(animIn = "pop")
        assertTrue(TextMath.isVarying(pop, TextMath.Channel.SCALE))
        assertTrue(TextMath.isVarying(pop, TextMath.Channel.OPACITY))
        assertTrue(TextMath.channelExpression(pop, TextMath.Channel.SCALE)
            .contains("0.2+2*"))
        val bounce = item(animIn = "bounce_drop", animOut = "bounce_drop")
        assertTrue(TextMath.isVarying(bounce, TextMath.Channel.Y))
        assertTrue(TextMath.channelExpression(bounce, TextMath.Channel.Y)
            .contains("abs(cos("))
        val spin = item(animIn = "spin")
        assertTrue(TextMath.isVarying(spin, TextMath.Channel.ROTATION))
        assertTrue(TextMath.channelExpression(spin, TextMath.Channel.ROTATION)
            .contains("-120*(1-"))
        assertEquals(1.8f, TextMath.maxScale(item(animIn = "shrink")), 0.001f)
        assertEquals(1.8f, TextMath.maxScale(item(animOut = "shrink")), 0.001f)
    }

    @Test fun normalizeOldDraftAndNewFields() {
        // مسودة قبل 3.3: الحقول الجديدة غائبة (Gson يتركها صفراً)
        val old = item().apply { textScaleX = 0f; skewX = 0f; letterSpacingEm = 0f }
        val p = StudioProject(textItems = mutableListOf(old))
        p.normalize()
        assertEquals(1f, old.textScaleX, 0.001f)
        // قيم مصنوعة خارج المدى تُقصّ، والحركة الجديدة تبقى للنص فقط
        val made = item(animIn = "pop").apply {
            textScaleX = 9f; skewX = -9f; letterSpacingEm = 9f; fontId = "serif_bold"
        }
        val overlay = OverlayItem(animIn = "pop")
        StudioProject(
            textItems = mutableListOf(made), overlayItems = mutableListOf(overlay)
        ).normalize()
        assertEquals(1.3f, made.textScaleX, 0.001f)
        assertEquals(-0.3f, made.skewX, 0.001f)
        assertEquals(0.3f, made.letterSpacingEm, 0.001f)
        assertEquals("pop", made.animIn)
        assertEquals("serif_bold", made.fontId)
        assertEquals("none", overlay.animIn)
    }

    @Test fun letterSpacingGuardedForArabic() {
        val arabic = item().apply { text = "مرحبا"; letterSpacingEm = 0.2f }
        val latin = item().apply { text = "Hello"; letterSpacingEm = 0.2f }
        assertEquals(0f, TextRenderer.effectiveLetterSpacing(arabic), 0.001f)
        assertEquals(0.2f, TextRenderer.effectiveLetterSpacing(latin), 0.001f)
    }
}
