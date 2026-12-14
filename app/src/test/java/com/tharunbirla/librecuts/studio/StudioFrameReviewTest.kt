package com.tharunbirla.librecuts.studio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * اختبارات مراجعة مستقلة 2.1: شييدر المعاينة، زوايا التقويم،
 * خلفية التمويه المحدودة، مصادر حدية، وتوقيع الصورة المؤطرة.
 */
class StudioFrameReviewTest {

    private fun clip(w: Int = 1920, h: Int = 1080) = VideoClip(
        uri = "file:///a.mp4", name = "a",
        sourceDurationMs = 10000L, hasAudio = true,
        width = w, height = h, fps = 30f
    )

    private fun project(
        aspect: String = "original", vararg clips: VideoClip
    ): StudioProject {
        val p = StudioProject(
            clips = clips.toMutableList(), aspect = aspect
        )
        p.normalize()
        return p
    }

    @Test fun previewShaderVertexAndFragmentSeparated() {
        // كود fragment ملصق في vertex كان يمنع تجميع الشييدر
        // كله فتموت معاينة الفلاتر والإطار على الهاتف
        val vertex = ColorPreviewEffect.VERTEX_SHADER
        val fragment = ColorPreviewEffect.FRAGMENT_SHADER
        assertTrue(vertex.contains("gl_Position"))
        assertFalse(vertex.contains("texture2D"))
        assertFalse(vertex.contains("uCrop"))
        assertEquals(1, vertex.split("void main").size - 1)
        assertEquals(1, fragment.split("void main").size - 1)
        listOf(
            "uRect", "uFillRect", "uBgMode", "uSolidColor",
            "uGradTop", "uGradBottom", "uCrop", "uRotation",
            "uFlip", "uStraighten"
        ).forEach {
            assertTrue("$it missing", fragment.contains("uniform"))
            assertTrue("$it missing", fragment.contains(it))
        }
    }

    @Test fun straightenScaleUncappedForWideContent() {
        val c = clip(2520, 1080) // 21:9
        c.frame = ClipFrame(straightenDeg = 15f)
        val eff = FrameMath.effective(c, 2520, 1080)
        // cos15 + (21/9)*sin15 = 1.57 تقريباً؛ أعرض من ذلك
        // كان سقف 1.6 يترك زوايا فارغة
        assertTrue(eff.straightenScale > 1.55)
        val wider = clip(3840, 1080)
        wider.frame = ClipFrame(straightenDeg = 15f)
        val eff2 = FrameMath.effective(wider, 3840, 1080)
        assertTrue(eff2.straightenScale > 1.8)
    }

    @Test fun straightenCornersUseBackgroundNotBlack() {
        val c = clip()
        // خلفية بيضاء: زوايا التقويم بيضاء لا سوداء
        c.frame = ClipFrame(bg = "white", straightenDeg = 10f)
        var chain = ExportCommand.clipVideoChain(c, 1080, 1920)
        assertTrue(chain.contains(":c=0xFFFFFF"))
        assertFalse(chain.contains(":c=black"))
        // تمويه/تدرج: زوايا شفافة فوق فرع الخلفية
        c.frame = ClipFrame(bg = "blur", straightenDeg = 10f)
        chain = ExportCommand.clipVideoChain(c, 1080, 1920, null, 30, "0")
        assertTrue(chain.contains("format=rgba"))
        assertTrue(chain.contains(":c=none"))
        c.frame = ClipFrame(bg = "gradient", straightenDeg = 10f)
        chain = ExportCommand.clipVideoChain(c, 1080, 1920, null, 30, "0")
        assertTrue(chain.contains(":c=none"))
        // تمدد + تدرج + تقويم: فرع خلفية رغم غياب الهوامش
        c.frame = ClipFrame(
            fit = "stretch", bg = "gradient", straightenDeg = 10f
        )
        chain = ExportCommand.clipVideoChain(c, 1080, 1920, null, 30, "0")
        assertTrue(chain.contains("split=2"))
        assertTrue(chain.contains("geq="))
        // احتواء مطابق النسبة + تمويه + تقويم: فرع أيضاً
        c.frame = ClipFrame(bg = "blur", straightenDeg = 10f)
        chain = ExportCommand.clipVideoChain(c, 1920, 1080, null, 30, "0")
        assertTrue(chain.contains("split=2"))
    }

    @Test fun straightenLargeContentDownscalesBaseNotZoom() {
        val c = clip(3840, 2160)
        c.frame = ClipFrame(fit = "fill", straightenDeg = 15f)
        val chain = ExportCommand.clipVideoChain(c, 3840, 2160)
        // وسيط مكبّر بسقف 4096 وأبعاد rotate = الأساس المصغّر
        // ثم عودة لأبعاد العمل: لا زوايا سوداء
        assertTrue(chain.contains("rotate=0.2618:ow="))
        assertFalse(chain.contains("ow=3840"))
        assertTrue(chain.contains("scale=3840:2160:flags=bicubic,setsar=1") ||
            chain.contains("crop="))
    }

    @Test fun blurBackgroundBoundedAndTransformOnce() {
        val c = clip(7680, 384)
        c.frame = ClipFrame(bg = "blur", rotation90 = 1)
        val chain = ExportCommand.clipVideoChain(c, 1080, 1920, null, 30, "0")
        // لا scale increase من مصدر شديد النسبة (وسيط عملاق)
        assertFalse(chain.contains("force_original_aspect_ratio=increase"))
        assertTrue(chain.contains("ih*1080/1920"))
        // transpose مرة واحدة قبل split لا في الفرعين
        assertEquals(1, chain.split("transpose=1").size - 1)
        assertTrue(
            chain.indexOf("transpose=1") < chain.indexOf("split=2")
        )
    }

    @Test fun extremeNarrowAndSquareAnd8kOutputSizes() {
        // شريط شديد الضيق: لا انهيار إلى أبعاد عبثية
        val strip = clip(3840, 16)
        val (w1, h1) = FrameMath.outputSize(project("9:16", strip))
        assertTrue(w1 >= 480 && h1 > w1)
        // مربع: الضلع القصير أساس كما قبل
        assertEquals(
            1080 to 1920,
            FrameMath.outputSize(project("9:16", clip(1080, 1080)))
        )
        // 8K بسقف 3840 ثم النسبة
        assertEquals(
            2160 to 3840,
            FrameMath.outputSize(project("9:16", clip(7680, 4320)))
        )
        assertEquals(
            3840 to 2160,
            FrameMath.outputSize(project("original", clip(7680, 4320)))
        )
        // عمودي ضيق عادي لا تمسه أرضية الربع
        assertEquals(
            640 to 360,
            FrameMath.outputSize(project("16:9", clip(360, 1440)))
        )
    }

    @Test fun extremeCropAspectPreserved() {
        val c = clip(2520, 1080)
        c.frame = ClipFrame(cropTop = 0.45f, cropBottom = 0.45f)
        val eff = FrameMath.effective(c, 1920, 1080)
        // 2520 / 108 = 23.3 لا سقف 20 يمدّها
        assertEquals(23.33, eff.srcAspect, 0.05)
        // تعبئة متطرفة: أبعاد عمل مقصوصة وقصّ وسيط دقيق النسبة
        c.frame = ClipFrame(
            fit = "fill", cropTop = 0.45f, cropBottom = 0.45f
        )
        val fill = FrameMath.effective(c, 1080, 1920)
        assertTrue(fill.workW <= 4096)
        val chain = ExportCommand.clipVideoChain(c, 1080, 1920)
        assertTrue(chain.contains("scale=1080:1920:flags=bicubic"))
    }

    @Test fun signatureTracksOutputSizeAndClipDims() {
        val img = clip(1200, 900).apply { isImage = true }
        val land = clip(1920, 1080)
        val p1 = project("original", land, img)
        val sig1 = FrameMath.signature(p1, img)
        // حذف أول مقطع يغيّر نسبة «أصلية» فيتغير التوقيع
        val p2 = project("original", img)
        assertTrue(sig1 != FrameMath.signature(p2, img))
        // تغيّر أبعاد المقطع نفسه (استبدال) يغيّر التوقيع
        img.width = 900
        img.height = 1200
        assertTrue(sig1 != FrameMath.signature(p1, img))
    }

    @Test fun combinedCropRotateFlipStraightenChain() {
        val c = clip()
        c.frame = ClipFrame(
            fit = "fill", bg = "blur",
            cropLeft = 0.4f, cropRight = 0.4f,
            cropTop = 0.4f, cropBottom = 0.4f,
            rotation90 = 1, flipH = true, flipV = true,
            straightenDeg = -15f
        )
        val chain = ExportCommand.clipVideoChain(c, 1080, 1920, null, 30, "0")
        val cropAt = chain.indexOf("crop=w='min(iw")
        val transposeAt = chain.indexOf("transpose=1")
        val flipAt = chain.indexOf("hflip,vflip")
        val rotateAt = chain.indexOf("rotate=-0.2618")
        assertTrue(cropAt in 0 until transposeAt)
        assertTrue(transposeAt < flipAt)
        assertTrue(flipAt < rotateAt)
        // تعبئة: لا فرع تمويه رغم bg=blur
        assertFalse(chain.contains("boxblur"))
    }
}
