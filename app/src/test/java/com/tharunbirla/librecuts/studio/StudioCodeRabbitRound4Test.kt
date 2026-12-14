package com.tharunbirla.librecuts.studio

import com.tharunbirla.librecuts.DeletedMarkerFile
import com.tharunbirla.librecuts.DeletedRecovery
import com.tharunbirla.librecuts.PendingShareClaim
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import kotlin.math.abs

/**
 * جولة CodeRabbit الرابعة (نطاق هذه المجموعة): مشاركة
 * معلّقة تُستأنف مرة واحدة، استرداد حذف مكتبة يميّز
 * المعلّق من الملتزم، سقف صوت قبل تقسيم/تكرار، دقة
 * atempo، واستبعاد مخازن الصوت الشخصي من النسخ.
 */
class StudioCodeRabbitRound4Test {

    private fun file(rel: String): String {
        val roots = listOf(
            File("app/src/main"), File("../app/src/main"),
            File("src/main")
        )
        for (root in roots) {
            val f = File(root, rel)
            if (f.isFile) return f.readText()
        }
        return ""
    }

    @Test fun pendingShareClaimedOnceAndResumedIdNotReused() {
        val id = PendingShareClaim.newId()
        assertTrue(PendingShareClaim.claim(id))
        // نسخة قديمة وجديدة أكملتا معاً: فتح واحد فقط
        assertFalse(PendingShareClaim.claim(id))
        assertTrue(PendingShareClaim.isClaimed(id))
        // معرف مستأنف بعد موت عملية لا تصطدم به مشاركة جديدة
        PendingShareClaim.reserve(id + 1000)
        assertTrue(PendingShareClaim.newId() > id + 1000)
    }

    @Test fun pendingShareSavedResumedAndFinishingSuppresses() {
        val main = file(
            "java/com/tharunbirla/librecuts/MainActivity.kt"
        )
        assertTrue(main.isNotEmpty())
        // تُحفظ المعلّقة وتُستأنف عند إعادة الإنشاء
        assertTrue(main.contains("KEY_SHARE_URIS"))
        assertTrue(main.contains("resumePendingShare(savedInstanceState)"))
        assertTrue(main.contains("PendingShareClaim.claim(shareId)"))
        // انتهاء فعلي يكتم الفتح قبل أي مطالبة/توجيه
        val callback = main.substringAfter("runOnUiThread {")
        assertTrue(
            callback.indexOf("if (isFinishing)") in
                0 until callback.indexOf("routeSharedMedia")
        )
    }

    @Test fun rebuildRetainsFailedDeletionExcludesCommitted() {
        // معلّق فشلت إزالة فهرسه: يُحتفظ به
        assertFalse(
            DeletedRecovery.excludedFromRebuild(
                DeletedRecovery.PENDING, committed = false
            )
        )
        // ملتزم في سجل الالتزام ولو بقيت علامته معلّقة
        // (تلف الفهرس قبل ختمها): يُستبعد
        assertTrue(
            DeletedRecovery.excludedFromRebuild(
                DeletedRecovery.PENDING, committed = true
            )
        )
        // علامة مختومة/قديمة بلا وقت: ملتزمة تُستبعد
        assertTrue(DeletedRecovery.excludedFromRebuild(123L, false))
        assertTrue(DeletedRecovery.excludedFromRebuild(0L, false))
        // بلا علامة ولا التزام: عنصر عادي يبقى
        assertFalse(DeletedRecovery.excludedFromRebuild(null, false))
    }

    @Test fun commitRecordRoundTripsSeparatelyFromPending() {
        val dir = Files.createTempDirectory("laqta-cr4").toFile()
        try {
            assertTrue(
                DeletedMarkerFile.write(
                    dir, ".deleted_names",
                    mapOf("a.m4a" to DeletedRecovery.PENDING)
                )
            )
            assertTrue(
                DeletedMarkerFile.write(
                    dir, ".deleted_commit", mapOf("b.m4a" to 99L)
                )
            )
            val markers = DeletedMarkerFile.read(dir, ".deleted_names")
            val committed = DeletedMarkerFile.read(dir, ".deleted_commit")
            assertEquals(DeletedRecovery.PENDING, markers["a.m4a"])
            assertFalse("a.m4a" in committed)
            assertEquals(99L, committed["b.m4a"])
        } finally {
            dir.deleteRecursively()
        }
        // ترتيب الحذف: معلّقة، التزام، إزالة فهرس، ختم
        val lib = file("java/com/tharunbirla/librecuts/MusicLibrary.kt")
        val delete = lib.substringAfter("fun delete(context")
            .substringBefore("private fun draftReferencedNames")
        val pendingAt = delete.indexOf(
            "deleted[file.name] = DeletedRecovery.PENDING"
        )
        val commitAt = delete.indexOf("commitDeleted(d, file.name")
        val indexAt = delete.indexOf("writeIndex(d, entries)", commitAt)
        assertTrue(pendingAt in 0 until commitAt)
        assertTrue(commitAt in 0 until indexAt)
    }

    private fun fullProject(): Pair<StudioProject, AudioClip> {
        val first = AudioClip(
            uri = "file:///music.mp3", name = "أغنية",
            sourceDurationMs = 10000, startMs = 1000,
            trimStartMs = 0, trimEndMs = 4000
        )
        val clips = mutableListOf(first)
        // كتل غير مرتبطة تملأ السقف، آخرها زمنياً كان
        // يُسقطه normalize لو أُضيف فوق السقف
        for (i in 1 until StudioProject.MAX_AUDIO_CLIPS) {
            clips += AudioClip(
                uri = "file:///m$i.mp3", name = "صوت $i",
                sourceDurationMs = 10000,
                startMs = 10000L + i * 5000L,
                trimStartMs = 0, trimEndMs = 4000
            )
        }
        val project = StudioProject(
            clips = mutableListOf(
                VideoClip(
                    uri = "file:///v.mp4", sourceDurationMs = 6000,
                    hasAudio = true, width = 640, height = 360
                )
            ),
            audioClips = clips
        )
        return project to first
    }

    @Test fun splitAndDuplicateRejectedAtCapacityUnmutated() {
        val (project, clip) = fullProject()
        val idsBefore = project.audioClips.map { it.id }
        assertNull(ProjectOps.splitAudio(project, clip.id, 3000))
        assertNull(ProjectOps.duplicateAudio(project, clip.id))
        // لا تعديل إطلاقاً: لا قصّ للأصلية ولا إسقاط غير مرتبطة
        assertEquals(idsBefore, project.audioClips.map { it.id })
        assertEquals(4000L, clip.trimEndMs)
        assertEquals(
            StudioProject.MAX_AUDIO_CLIPS, project.audioClips.size
        )
        // دون السقف بخانة واحدة يعمل التقسيم كالمعتاد
        project.audioClips.removeAt(project.audioClips.lastIndex)
        assertTrue(
            ProjectOps.splitAudio(project, clip.id, 3000) != null
        )
        assertEquals(
            StudioProject.MAX_AUDIO_CLIPS, project.audioClips.size
        )
    }

    @Test fun atempoFactorPreservesNearUnitySpeed() {
        val text = ExportCommand.tempoFactor(0.99996f.toDouble())
        assertFalse(text == "1.0000")
        assertTrue(abs(text.toDouble() - 0.99996) < 0.000001)
        // الفرعان (مفرد ومتعدد المقاطع) يستعملان الدقة نفسها
        val src = file(
            "java/com/tharunbirla/librecuts/studio/ExportCommand.kt"
        )
        assertEquals(
            2, src.split("\"atempo=\${tempoFactor(factor)}\"").size - 1
        )
        assertFalse(src.contains("\"atempo=\${f(factor)}\""))
    }

    @Test fun personalAudioStoresExcludedFromBackup() {
        for (rel in listOf(
            "res/xml/backup_rules.xml",
            "res/xml/data_extraction_rules.xml"
        )) {
            val xml = file(rel)
            assertTrue(rel, xml.isNotEmpty())
            assertTrue(
                rel,
                xml.contains(
                    "<exclude domain=\"file\" " +
                        "path=\"music_library/\"/>"
                )
            )
            assertTrue(
                rel,
                xml.contains(
                    "<exclude domain=\"file\" " +
                        "path=\"pending_voice_takes/\"/>"
                )
            )
        }
    }
}
