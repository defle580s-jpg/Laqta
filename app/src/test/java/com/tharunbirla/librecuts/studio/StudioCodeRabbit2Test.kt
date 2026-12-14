package com.tharunbirla.librecuts.studio

import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * حراسة مصدر لملاحظات CodeRabbit الجولة الثانية في نطاق
 * StudioActivity/DraftStore/MainActivity: سلوكيات تحتاج
 * Context/نشاطاً فلا تُختبر وحدوياً مباشرة، فيُمنع رجوع
 * الأنماط الخاطئة نصياً.
 */
class StudioCodeRabbit2Test {

    // يبحث الملف في كل الجذور المرشحة ويفشل صراحة إن غاب
    // (CodeRabbit ج3): العودة بـnull كانت تُنجح الاختبارات
    // دون تنفيذ أي تأكيد
    private fun source(rel: String): String {
        val roots = listOf(
            File("app/src/main/java"),
            File("../app/src/main/java"),
            File("src/main/java")
        )
        for (root in roots) {
            val f = File(root, rel)
            if (f.isFile) return f.readText()
        }
        throw AssertionError(
            "لم يُوجد $rel في أي جذر مرشح: " +
                roots.joinToString { it.path }
        )
    }

    private val studio get() = source(
        "com/tharunbirla/librecuts/studio/StudioActivity.kt"
    )
    private val draftStore get() = source(
        "com/tharunbirla/librecuts/studio/DraftStore.kt"
    )
    private val main get() = source(
        "com/tharunbirla/librecuts/MainActivity.kt"
    )

    @Test fun tombstoneRemovedOnlyAfterSuccessfulWrite() {
        val s = draftStore
        // لا إزالة شاهد قبل محاولة الكتابة
        val writeIdx = s.indexOf("tmp.writeText(json)")
        val firstRemove = s.indexOf("deletedAtRevision.remove")
        assertTrue(writeIdx >= 0 && firstRemove > writeIdx)
    }

    @Test fun failedCommitAfterTmpWriteKeepsTombstone() {
        // فشل التزام قابل للتحكم بعد كتابة المؤقت فعلاً
        // (CodeRabbit ج3): الشاهد يبقى ويرفض مراجعة قبل
        // الحذف، وحفظ ناجح لاحق يزيله
        val dir = Files.createTempDirectory("draftstore").toFile()
        try {
            val id = "cr3-${System.nanoTime()}"
            val queuedPreDelete = DraftStore.claimRevision(id)
            assertTrue(DraftStore.deleteInDir(dir, id))
            val postDelete = DraftStore.claimRevision(id)
            var tmpWritten: String? = null
            val failed = DraftStore.saveJsonInDir(
                dir, id, "{\"v\":2}", postDelete
            ) { tmp, _ ->
                tmpWritten = tmp.readText()
                false
            }
            assertFalse(failed)
            assertEquals("{\"v\":2}", tmpWritten)
            assertFalse(File(dir, "$id.json").exists())
            // الشاهد باقٍ: مراجعة قبل الحذف تُرفض ولا تُحيي
            assertFalse(
                DraftStore.saveJsonInDir(
                    dir, id, "{\"v\":1}", queuedPreDelete
                )
            )
            assertFalse(File(dir, "$id.json").exists())
            // حفظ ناجح لاحق يزيل الشاهد: المراجعة القديمة
            // نفسها تصبح تخطياً آمناً (true) لا رفض شاهد
            assertTrue(
                DraftStore.saveJsonInDir(
                    dir, id, "{\"v\":2}", postDelete
                )
            )
            assertEquals(
                "{\"v\":2}", File(dir, "$id.json").readText()
            )
            assertTrue(
                DraftStore.saveJsonInDir(
                    dir, id, "{\"v\":1}", queuedPreDelete
                )
            )
            // الحفظ القديم المتخطى لم يكتب فوق الأحدث (ج4)
            assertEquals(
                "{\"v\":2}", File(dir, "$id.json").readText()
            )
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun deletedCurrentSuppressesLifecycleSave() {
        val s = studio
        assertTrue(s.contains("deletedProjectId = draft.id"))
        assertTrue(s.contains("if (project.id == deletedProjectId) return"))
    }

    @Test fun exportAtomicAndCancelledOnRecreation() {
        val s = studio
        assertTrue(s.contains("CoroutineStart.ATOMIC"))
        assertFalse(s.contains("if (!isChangingConfigurations) activeExporter"))
        assertTrue(s.contains("activeExporter?.cancel()"))
    }

    @Test fun switchWaitsForSaveSuccess() {
        val s = studio
        assertTrue(s.contains("private fun saveCurrentThen"))
        // التبديل والبدء من وسائط يمران عبر بوابة الحفظ
        assertTrue(
            Regex("saveCurrentThen \\{").findAll(s).count() >= 2
        )
    }

    @Test fun switchSerializedAndDestinationReloaded() {
        val s = studio
        // الحفظ الأخير مسلسل على خيط الحفظ، والوسيط محظور،
        // واللقطة الملتزمة متتبعة قبل أي تبديل (ج4)
        assertTrue(
            s.contains(
                "kotlinx.coroutines.CoroutineScope(saveDispatcher)" +
                    ".launch {\n            val ok = DraftStore.saveJson("
            )
        )
        assertTrue(s.contains("project.id == switchOutgoingId && !isFinishing"))
        assertTrue(s.contains("committedSwitchJson = snapshotJson"))
        // الوجهة تُعاد قراءتها بالمعرّف عند التبديل وغيابها
        // يوقف التبديل فلا تُحيا مسودة محذوفة
        assertTrue(s.contains("saveCurrentThenDraft(draftId, install)"))
        assertTrue(
            s.contains(
                "DraftStore.load(this@StudioActivity, draftId)"
            )
        )
        assertTrue(s.contains("loaded == null || loaded.id != draftId"))
        assertTrue(s.contains("draftId = draft.id"))
    }

    @Test fun pendingTakeAtomicExplicitResult() {
        val s = studio
        // معلومات ذرية بمؤقت وrename، ونتيجة صريحة، والأصل
        // لا يُحذف قبل التزام النسخة والمعلومات (ج4)
        assertTrue(s.contains("\${take.id}.meta.tmp"))
        assertTrue(s.contains("tmp.renameTo(meta)"))
        assertTrue(s.contains("private data class PendingPersist("))
        assertTrue(s.contains("durable = false"))
        val persist = s.substringAfter(
            "private fun persistPendingTake("
        ).substringBefore("private fun readPendingTakes()")
        val metaAt = persist.indexOf("writePendingTakeMeta(actual)")
        val deleteAt = persist.indexOf("sourceFile.delete()")
        assertTrue(metaAt >= 0 && deleteAt > metaAt)
        // لا وعد «لاحقاً» دائم عند فشل التثبيت، وصوت بلا
        // معلومات يُكتشف بمسح المجلد
        assertTrue(s.contains("لاحقاً (قد يُفقد)"))
        assertTrue(s.contains("persistResult.durable"))
        assertTrue(s.contains("val orphans = try {"))
    }

    @Test fun recordingKeptUntilRegistrationSucceeds() {
        val s = studio
        assertTrue(s.contains("if (pick != null) clearPendingTake(persisted)"))
        assertTrue(s.contains("إعادة المحاولة"))
    }

    @Test fun sharedMediaContentOnlyAndDurableGrantChecked() {
        val m = main
        assertTrue(m.contains("uri.scheme == \"content\""))
        assertTrue(m.contains("persistedUriPermissions"))
        val s = studio
        assertTrue(s.contains("it.scheme == \"content\""))
    }

    @Test fun capacityMessagesInCaller() {
        val s = studio
        assertTrue(s.contains("احذف مقطعاً قبل التقسيم"))
        assertTrue(s.contains("احذف مقطعاً قبل التكرار"))
        assertTrue(s.contains("يحتاج مقعدين"))
        assertTrue(s.contains("ورُفض"))
    }
}
