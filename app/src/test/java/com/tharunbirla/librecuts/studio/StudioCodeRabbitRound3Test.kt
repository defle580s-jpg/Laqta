package com.tharunbirla.librecuts.studio

import com.tharunbirla.librecuts.DeletedMarkerFile
import com.tharunbirla.librecuts.DurableMediaAccess
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * جولة CodeRabbit الثالثة (نطاق هذه المجموعة): منطق نقي
 * للمنح الدائم/علامة الحذف/atempo/قص الصوت، وحرّاس مصدر
 * لما لا يُختبر على JVM (خيط التصنيف وترتيب الحذف).
 */
class StudioCodeRabbitRound3Test {

    private fun source(rel: String): String {
        val roots = listOf(
            File("app/src/main/java"), File("../app/src/main/java"),
            File("src/main/java")
        )
        for (root in roots) {
            val f = File(root, rel)
            if (f.isFile) return f.readText()
        }
        return ""
    }

    @Test fun mediaDurableOnlyWithRuntimePermissionOrPersistedGrant() {
        val video = listOf("external", "video", "media", "42")
        val uri = "content://media/external/video/media/42"
        // سلطة media وحدها (منح مشاركة مؤقت/إعلان مانيفست) لا تُعفى
        assertFalse(
            DurableMediaAccess.isDurable(
                uri, "media", video, emptySet(), 34, emptySet()
            )
        )
        // إذن نوع آخر أو «المختار فقط» لا يغطي هذا الوسيط
        assertFalse(
            DurableMediaAccess.isDurable(
                uri, "media", video, emptySet(), 34,
                setOf(
                    "android.permission.READ_MEDIA_IMAGES",
                    "android.permission.READ_MEDIA_VISUAL_USER_SELECTED"
                )
            )
        )
        // إذن الفيديو الفعلي وقت التشغيل وصول مستقل
        assertTrue(
            DurableMediaAccess.isDurable(
                uri, "media", video, emptySet(), 34,
                setOf("android.permission.READ_MEDIA_VIDEO")
            )
        )
        // مجموعة غامضة النوع لا تُعفى حتى مع كل الأذونات
        assertFalse(
            DurableMediaAccess.isDurable(
                "content://media/external/file/42", "media",
                listOf("external", "file", "42"), emptySet(), 34,
                setOf(
                    "android.permission.READ_MEDIA_VIDEO",
                    "android.permission.READ_MEDIA_IMAGES",
                    "android.permission.READ_MEDIA_AUDIO"
                )
            )
        )
        // قبل 33: إذن التخزين القديم الفعلي فقط
        assertTrue(
            DurableMediaAccess.isDurable(
                uri, "media", video, emptySet(), 32,
                setOf("android.permission.READ_EXTERNAL_STORAGE")
            )
        )
        assertFalse(
            DurableMediaAccess.isDurable(
                uri, "media", video, emptySet(), 32, emptySet()
            )
        )
        // بادئة الحزمة بلا منح محفوظ ليست دائمة، والمحفوظ يكفي أي سلطة
        val own = "content://com.tharunbirla.librecuts.fileprovider/x/1"
        assertFalse(
            DurableMediaAccess.isDurable(
                own, "com.tharunbirla.librecuts.fileprovider",
                listOf("x", "1"), emptySet(), 34,
                setOf("android.permission.READ_MEDIA_VIDEO")
            )
        )
        assertTrue(
            DurableMediaAccess.isDurable(
                own, "com.tharunbirla.librecuts.fileprovider",
                listOf("x", "1"), setOf(own), 34, emptySet()
            )
        )
    }

    @Test fun shareMimeLookupOffUiThreadAndNoPackageExemption() {
        val text = source("com/tharunbirla/librecuts/MainActivity.kt")
        if (text.isEmpty()) return
        // getType داخل خيط الخلفية، والتوجيه يعود للرئيسي
        val threadAt = text.indexOf("Thread({")
        val typeAt = text.indexOf("contentResolver.getType")
        val uiAt = text.indexOf("runOnUiThread", threadAt)
        assertTrue(threadAt >= 0 && typeAt > threadAt && uiAt > typeAt)
        assertTrue(text.contains("if (isFinishing) return@runOnUiThread"))
        assertTrue(text.contains("if (isDestroyed) return@runOnUiThread"))
        // لا إعفاء سلطة/بادئة حزمة، ولا ClipData يستعلم المزوّد
        assertFalse(text.contains("authority == \"media\" ||"))
        assertFalse(text.contains("startsWith(packageName)"))
        assertFalse(text.contains("ClipData.newUri"))
        // تحقق منح دائم لكل عنصر بعد محاولات التثبيت
        assertTrue(text.contains("persistedUriPermissions"))
        assertTrue(text.contains("DurableMediaAccess.isDurable"))
    }

    @Test fun deletedMarkerWriteIsAtomicReplace() {
        val dir = Files.createTempDirectory("laqta-marker").toFile()
        try {
            val live = File(dir, ".deleted_names")
            live.writeText("old.m4a\t123")
            assertTrue(
                DeletedMarkerFile.write(
                    dir, ".deleted_names", mapOf("a.m4a" to 0L, "b.m4a" to 99L)
                )
            )
            assertEquals("a.m4a\t0\nb.m4a\t99", live.readText())
            assertFalse(File(dir, ".deleted_names.tmp").exists())
            // فارغ يزيل الحي ولا يترك مؤقتاً
            assertTrue(
                DeletedMarkerFile.write(dir, ".deleted_names", emptyMap())
            )
            assertFalse(live.exists())
            assertFalse(File(dir, ".deleted_names.tmp").exists())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun libraryDeleteMarksBeforeIndexAndGraceAfterRemoval() {
        val text = source("com/tharunbirla/librecuts/MusicLibrary.kt")
        if (text.isEmpty()) return
        val deleteBody = text.substringAfter("fun delete(context: Context")
            .substringBefore("private fun draftReferencedNames")
        // علامة معلّقة (0) قبل إزالة الفهرس، وختم المهلة بعدها
        val pendingAt = deleteBody.indexOf("deleted[file.name] = DeletedRecovery.PENDING")
        val indexAt = deleteBody.indexOf("writeIndex(d, entries)", pendingAt)
        val graceAt = deleteBody.indexOf(
            "deleted[file.name] = now"
        )
        assertTrue(pendingAt >= 0 && indexAt > pendingAt && graceAt > indexAt)
        // أثناء الفهرسة: لا ختم مهلة ولا أهلية تنظيف
        assertTrue(text.contains("name !in indexed"))
        assertTrue(text.contains("it.key !in indexed"))
        // الكتابة ذرية مؤقت+sync+rename لا قصّ للحي
        val marker = text.substringAfter("object DeletedMarkerFile")
            .substringBefore("object MusicLibraryStore")
        assertTrue(marker.contains("out.fd.sync()"))
        assertTrue(marker.contains("tmp.renameTo(live)"))
        assertFalse(marker.contains("live.writeText"))
    }

    @Test fun atempoPreservesNearUnitySpeeds() {
        // 0.999 سرعة حقيقية لا وحدة: عاملها يخرج كما هو
        assertEquals(listOf(0.999), ClipMath.atempoChain(0.999))
        assertEquals(listOf(1.0005), ClipMath.atempoChain(1.0005))
        // الوحدة الفعلية وضجيجها فقط بلا فلتر
        assertTrue(ClipMath.atempoChain(1.0).isEmpty())
        assertTrue(ClipMath.atempoChain(1.0 + 1e-12).isEmpty())
        assertTrue(ClipMath.atempoChain(Double.NaN).isEmpty())
    }

    private fun audioProject(clip: AudioClip) = StudioProject(
        clips = mutableListOf(
            VideoClip(
                uri = "file:///v.mp4", name = "v",
                sourceDurationMs = 6000, hasAudio = true,
                width = 640, height = 360, fps = 30f
            )
        ),
        audioClips = mutableListOf(clip)
    )

    @Test fun rightEdgeDragClampsToMinimumKeepingLeftFixed() {
        // كتلة 1000..3000 بلا رأس مصدر يساراً: سحب اليمين إلى
        // 1100 كان يُرفض (حد بداية 900 < 1000) فيتجمد السحب
        val clip = AudioClip(
            uri = "file:///m.mp3", name = "موسيقى",
            sourceDurationMs = 2000, startMs = 1000
        )
        val p = audioProject(clip)
        assertTrue(ProjectOps.trimAudio(p, clip.id, 1000, 1100))
        assertEquals(1000L, clip.startMs)
        assertEquals(ProjectOps.MIN_CLIP_MS, clip.durationMs)
        assertEquals(0L, clip.trimStartMs)
        assertEquals(ProjectOps.MIN_CLIP_MS, clip.trimEndMs)
        // مع رأس مصدر يساراً لا تنزاح الحافة اليسرى تعويضاً
        val clip2 = AudioClip(
            uri = "file:///m.mp3", name = "موسيقى",
            sourceDurationMs = 4000, startMs = 1000,
            trimStartMs = 1000, trimEndMs = 3000
        )
        val p2 = audioProject(clip2)
        assertTrue(ProjectOps.trimAudio(p2, clip2.id, 1000, 900))
        assertEquals(1000L, clip2.startMs)
        assertEquals(1000L, clip2.trimStartMs)
        assertEquals(ProjectOps.MIN_CLIP_MS, clip2.durationMs)
        // بقية قصيرة طلب نموّها لا يبلغ الحد يبقى مرفوضاً بلا تغيير
        val clip3 = AudioClip(
            uri = "file:///m.mp3", name = "بقية",
            sourceDurationMs = 1000, startMs = 0, trimEndMs = 50
        )
        val p3 = audioProject(clip3)
        assertFalse(ProjectOps.trimAudio(p3, clip3.id, 0, 100))
        assertEquals(0L, clip3.startMs)
        assertEquals(50L, clip3.durationMs)
    }
}
