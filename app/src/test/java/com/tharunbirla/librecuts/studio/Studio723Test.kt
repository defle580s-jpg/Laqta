package com.tharunbirla.librecuts.studio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 7.2.3: إصلاحات تدقيق LUT/معاينة وتايملاين + خطا
 * Tajawal/Almarai بجانب القديم بلا حذف أي عنصر.
 */
class Studio723Test {

    @Test fun lutStrengthUniformInBothShaders() {
        // القوة uniform يُمزج به ناتج الجدول مع الأصل في
        // الشييدرين، فلا توليد أطلس مع كل خطوة منزلق
        for (shader in listOf(
            ColorPreviewEffect.FRAGMENT_SHADER,
            ColorPreviewEffect.SIMPLE_FRAGMENT_SHADER
        )) {
            assertTrue(shader.contains("uniform float uLutStrength"))
            assertTrue(
                shader.contains("mix(c, lut, uLutStrength)")
            )
        }
        // مزج الجدول نفسه (تصدير/صورة) يبقى حسابياً كما كان
        val n = 32
        val table = FloatArray(33 * 33 * 33 * 3)
        var i = 0
        for (b in 0..n) for (g in 0..n) for (r in 0..n) {
            table[i++] = 1f - r / 32f
            table[i++] = g / 32f
            table[i++] = b / 32f
        }
        val half = LutCatalog.sample(
            LutCatalog.mixed(table, 0.5f), 0f, 0f, 0f
        )
        assertEquals(0.5f, half[0], 0.001f)
    }

    @Test fun normalizeLutIdAndStrength() {
        val unknown = StudioProject(
            clips = mutableListOf(
                VideoClip(
                    uri = "file:///a.mp4", sourceDurationMs = 4000,
                    color = ColorGrade(
                        lutId = "غير-موجود", lutStrength = Float.NaN
                    )
                )
            )
        )
        unknown.normalize()
        assertNull(unknown.clips[0].color?.lutId)
        assertEquals(1f, unknown.clips[0].color!!.lutStrength, 0f)

        val known = StudioProject(
            clips = mutableListOf(
                VideoClip(
                    uri = "file:///a.mp4", sourceDurationMs = 4000,
                    color = ColorGrade(
                        lutId = "chilly", lutStrength = 2.5f
                    )
                )
            )
        )
        known.normalize()
        assertEquals("chilly", known.clips[0].color?.lutId)
        assertEquals(1f, known.clips[0].color!!.lutStrength, 0f)
    }

    @Test fun redrawSeekTargetNeverZeroOffset() {
        // عند 0 إزاحة -1 كانت تُقصّ لنفس الموضع فلا إعادة رسم
        assertEquals(1L, StudioNav.redrawSeekTarget(0L, -1L))
        assertEquals(1L, StudioNav.redrawSeekTarget(0L, 1L))
        assertEquals(999L, StudioNav.redrawSeekTarget(1000L, -1L))
        assertEquals(1001L, StudioNav.redrawSeekTarget(1000L, 1L))
    }

    @Test fun visibleClipSeekSkipsIncomingTransition() {
        // واردة تبدأ 4000 وانتقالها 1000: البحث بعد النافذة
        assertEquals(
            5010L,
            StudioNav.visibleClipSeekMs(4000L, 4000L, 1000L, 0L)
        )
        // داخل النافذة نفسها أيضاً يُبحث لما بعدها
        assertEquals(
            5010L,
            StudioNav.visibleClipSeekMs(4000L, 4000L, 1000L, 4500L)
        )
        // يعرضه فعلاً بعد النافذة: لا بحث
        assertNull(
            StudioNav.visibleClipSeekMs(4000L, 4000L, 1000L, 6000L)
        )
        // نافذة تستهلك المقطع كله: منتصفه
        assertEquals(
            4500L,
            StudioNav.visibleClipSeekMs(4000L, 1000L, 1000L, 0L)
        )
        // بلا انتقال: بداية المقطع تقريباً كما كان
        assertEquals(
            4010L,
            StudioNav.visibleClipSeekMs(4000L, 4000L, 0L, 0L)
        )
    }

    @Test fun transitionWindowSeekToMiddle() {
        assertEquals(
            4500L,
            StudioNav.transitionWindowSeekMs(4000L, 1000L, 0L)
        )
        assertEquals(
            4500L,
            StudioNav.transitionWindowSeekMs(4000L, 1000L, 9000L)
        )
        assertNull(
            StudioNav.transitionWindowSeekMs(4000L, 1000L, 4200L)
        )
        // بلا انتقال فعّال: حدّ المقطعين نفسه
        assertEquals(
            4000L,
            StudioNav.transitionWindowSeekMs(4000L, 0L, 0L)
        )
        assertNull(
            StudioNav.transitionWindowSeekMs(4000L, 0L, 4000L)
        )
    }

    @Test fun tajawalAlmaraiAddedOldFontsKept() {
        val ids = TextFonts.choices.map { it.id }
        assertTrue("tajawal" in ids)
        assertTrue("tajawal_bold" in ids)
        assertTrue("almarai" in ids)
        assertTrue("almarai_bold" in ids)
        // القديم كله باقٍ بلا حذف
        for (old in listOf(
            "cairo", "cairo_bold", "cairo_italic", "system",
            "system_bold", "system_italic", "serif", "serif_bold",
            "serif_italic", "monospace", "monospace_bold",
            "roboto", "roboto_bold", "roboto_italic"
        )) {
            assertTrue(old, old in ids)
        }
        assertEquals(ids.size, ids.toSet().size)
        // normalize لا يعيد الخطين الجديدين إلى Cairo
        for (font in listOf("tajawal", "almarai_bold")) {
            val project = StudioProject(
                clips = mutableListOf(
                    VideoClip(
                        uri = "file:///a.mp4",
                        sourceDurationMs = 4000
                    )
                ),
                textItems = mutableListOf(
                    TextItem(text = "نص", fontId = font)
                )
            )
            project.normalize()
            assertEquals(font, project.textItems[0].fontId)
        }
    }
}
