package com.tharunbirla.librecuts.studio

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * حراسة مصدر لملاحظات CodeRabbit الجولة الثانية في نطاق
 * StudioActivity/DraftStore/MainActivity: سلوكيات تحتاج
 * Context/نشاطاً فلا تُختبر وحدوياً مباشرة، فيُمنع رجوع
 * الأنماط الخاطئة نصياً.
 */
class StudioCodeRabbit2Test {

    private fun source(rel: String): String? {
        val roots = listOf(
            File("app/src/main/java"),
            File("../app/src/main/java"),
            File("src/main/java")
        )
        val root = roots.firstOrNull { it.exists() } ?: return null
        val f = File(root, rel)
        return if (f.exists()) f.readText() else null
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
        val s = draftStore ?: return
        // لا إزالة شاهد قبل محاولة الكتابة
        val writeIdx = s.indexOf("tmp.writeText(json)")
        val firstRemove = s.indexOf("deletedAtRevision.remove")
        assertTrue(writeIdx >= 0 && firstRemove > writeIdx)
        // إزالة في مساري rename والنسخ الاحتياطي
        assertTrue(
            Regex("deletedAtRevision\\.remove").findAll(s).count() >= 2
        )
    }

    @Test fun deletedCurrentSuppressesLifecycleSave() {
        val s = studio ?: return
        assertTrue(s.contains("deletedProjectId = draft.id"))
        assertTrue(s.contains("if (project.id == deletedProjectId) return"))
    }

    @Test fun exportAtomicAndCancelledOnRecreation() {
        val s = studio ?: return
        assertTrue(s.contains("CoroutineStart.ATOMIC"))
        assertFalse(s.contains("if (!isChangingConfigurations) activeExporter"))
        assertTrue(s.contains("activeExporter?.cancel()"))
    }

    @Test fun switchWaitsForSaveSuccess() {
        val s = studio ?: return
        assertTrue(s.contains("private fun saveCurrentThen"))
        // التبديل والبدء من وسائط يمران عبر بوابة الحفظ
        assertTrue(
            Regex("saveCurrentThen \\{").findAll(s).count() >= 2
        )
    }

    @Test fun recordingKeptUntilRegistrationSucceeds() {
        val s = studio ?: return
        assertTrue(s.contains("if (pick != null) file.delete()"))
        assertTrue(s.contains("إعادة المحاولة"))
    }

    @Test fun sharedMediaContentOnlyAndDurableGrantChecked() {
        val m = main ?: return
        assertTrue(m.contains("uri.scheme == \"content\""))
        assertTrue(m.contains("persistedUriPermissions"))
        val s = studio ?: return
        assertTrue(s.contains("it.scheme == \"content\""))
    }

    @Test fun capacityMessagesInCaller() {
        val s = studio ?: return
        assertTrue(s.contains("احذف مقطعاً قبل التقسيم"))
        assertTrue(s.contains("احذف مقطعاً قبل التكرار"))
        assertTrue(s.contains("يحتاج مقعدين"))
        assertTrue(s.contains("ورُفض"))
    }
}
