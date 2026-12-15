package com.tharunbirla.librecuts.studio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/** اختبارات المرحلة 1 (7.2): LUT ‏20 + xfade ‏10 + Lottie ‏15، بلا حذف قديم. */
class StudioPhase1Test {

    @Test fun lutCatalogHas20AndOldPresetsKept() {
        assertEquals(20, LutCatalog.ITEMS.size)
        assertEquals(20, LutCatalog.ITEMS.map { it.id }.toSet().size)
        assertEquals(20, LutCatalog.ITEMS.map { it.file }.toSet().size)
        assertTrue(ColorMath.PRESETS.size >= 134)
    }

    @Test fun cubeParseAndSampleAndMix() {
        val sb = StringBuilder("LUT_3D_SIZE 33\n")
        val n = 32
        for (b in 0..n) for (g in 0..n) for (r in 0..n) {
            sb.append("${r / 32f} ${g / 32f} ${b / 32f}\n")
        }
        val table = LutCatalog.parseCube(sb.toString())
        assertNotNull(table)
        val c = LutCatalog.sample(table!!, 0.25f, 0.5f, 0.75f)
        assertEquals(0.25f, c[0], 0.001f)
        assertEquals(0.5f, c[1], 0.001f)
        assertEquals(0.75f, c[2], 0.001f)
        // مزج قوة صفر = هوية تماماً
        val zero = LutCatalog.mixed(table, 0f)
        val z = LutCatalog.sample(zero, 0.3f, 0.6f, 0.9f)
        assertEquals(0.3f, z[0], 0.001f)
        assertEquals(null, LutCatalog.parseCube("LUT_3D_SIZE 2\n0 0 0\n"))
    }

    @Test fun binaryLutDecode721() {
        // 7.2.1: أصول ثنائية 8-بت بدل نص .cube
        assertTrue(LutCatalog.ITEMS.all { it.file.endsWith(".lutbin") })
        val bytes = ByteArray(33 * 33 * 33 * 3)
        bytes[0] = 0; bytes[1] = 127; bytes[2] = 255.toByte()
        val t = LutCatalog.decodeBinary(bytes)
        assertNotNull(t)
        assertEquals(0f, t!![0], 0.001f)
        assertEquals(127 / 255f, t[1], 0.001f)
        assertEquals(1f, t[2], 0.001f)
        assertEquals(null, LutCatalog.decodeBinary(ByteArray(10)))
    }

    @Test fun xfadeTypesAddedOldKept() {
        assertEquals(10, TransitionMath.XFADE_NAMES.size)
        assertTrue(TransitionMath.TYPES.size >= 128)
        for (id in TransitionMath.XFADE_NAMES.keys) {
            assertTrue(TransitionMath.isKnownType(id))
            val pose = TransitionMath.poseAt(id, 0.5)
            assertTrue(abs(pose.incoming.alpha) <= 1f)
        }
        assertTrue("انتقالات xfade" in TransitionMath.CATEGORIES)
    }

    @Test fun xfadeExportChain() {
        val clip = VideoClip(
            uri = "file:///a.mp4", sourceDurationMs = 4000,
            trimEndMs = 4000, width = 1280, height = 720,
            transitionAfter = ClipTransition("xf_wipeleft", 500)
        )
        val clip2 = VideoClip(
            uri = "file:///b.mp4", sourceDurationMs = 4000,
            trimEndMs = 4000, width = 1920, height = 1080
        )
        val project = StudioProject(
            clips = mutableListOf(clip, clip2)
        )
        val args = ExportCommand.build(
            project, listOf("/tmp/a.mp4", "/tmp/b.mp4"),
            emptyList(), "/tmp/out.mp4"
        )
        val joined = args.joinToString(" ")
        assertTrue(joined.contains("xfade=transition=wipeleft"))
        assertTrue(joined.contains("fps=30,scale=1280:720"))
        assertTrue(joined.contains("settb=AVTB,format=yuv420p"))
        assertTrue(joined.contains("offset=0"))
    }

    @Test fun assetLutExportChain() {
        val clip = VideoClip(
            uri = "file:///a.mp4", sourceDurationMs = 4000,
            trimEndMs = 4000, width = 640, height = 360,
            color = ColorGrade(lutId = "slay_amber", lutStrength = 0.8f)
        )
        val chain = ExportCommand.clipVideoChain(
            clip, 640, 360, null, assetLutPath = "/tmp/asset.cube"
        )
        assertTrue(chain.contains("lut3d=file='/tmp/asset.cube'"))
    }

    @Test fun lottieCatalogAndNormalize() {
        assertEquals(15, LottieCatalog.ITEMS.size)
        assertEquals(15, LottieCatalog.ITEMS.map { it.id }.toSet().size)
        val item = OverlayOps.newLottie(
            LottieCatalog.ITEMS[0].id, 0, 10000
        )
        assertEquals("lottie", item.kind)
        val project = StudioProject(
            clips = mutableListOf(
                VideoClip(uri = "file:///a.mp4", sourceDurationMs = 10000)
            ),
            overlayItems = mutableListOf(
                item,
                OverlayItem(kind = "lottie", stickerId = "غير-موجود")
            )
        )
        project.normalize()
        assertEquals(2, project.overlayItems.size)
        assertTrue(
            LottieCatalog.byId(project.overlayItems[1].stickerId) != null
        )
    }

    @Test fun lutInBothPreviewShaders722() {
        // 7.2.2: الشييدر البسيط الاحتياطي كان بلا LUT فاختفت
        // فلاتر LUT على OPPO (فشل الكامل -> بسيط -> لا أثر)
        for (shader in listOf(
            ColorPreviewEffect.FRAGMENT_SHADER,
            ColorPreviewEffect.SIMPLE_FRAGMENT_SHADER
        )) {
            assertTrue(shader.contains("uniform sampler2D uLutTex"))
            assertTrue(shader.contains("uniform float uLutOn"))
            assertTrue(shader.contains("vec3 applyLut(vec3 c)"))
            assertTrue(shader.contains("applyLut("))
        }
        // بكسلات: جدول رمادي (Ink Stone) يحوّل لوناً نارياً لرمادي
        val n = 33
        val bytes = ByteArray(n * n * n * 3)
        var i = 0
        for (b in 0 until n) for (g in 0 until n) for (r in 0 until n) {
            val y = ((r * 0.2126 + g * 0.7152 + b * 0.0722) * 255 / 32)
                .toInt().coerceIn(0, 255).toByte()
            bytes[i++] = y; bytes[i++] = y; bytes[i++] = y
        }
        val table = LutCatalog.decodeBinary(bytes)!!
        val c = LutCatalog.sample(table, 1f, 0.45f, 0.05f)
        assertEquals(c[0], c[1], 0.01f)
        assertEquals(c[1], c[2], 0.01f)
        assertTrue(c[0] > 0.3f && c[0] < 0.8f)
    }
}
