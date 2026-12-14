package com.tharunbirla.librecuts.studio

import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File

/**
 * جولة CodeRabbit الثالثة (نطاق StudioActivity/TimelineView):
 * حرّاس مصدر لإصلاحات واجهة/دورة حياة لا تُختبر على JVM.
 * غياب المصدر فشل صريح لا تخطٍّ صامت.
 */
class StudioCodeRabbitRound3StudioTest {

    private fun source(rel: String): String {
        val roots = listOf(
            File("app/src/main/java"), File("../app/src/main/java"),
            File("src/main/java")
        )
        val file = roots.map { File(it, rel) }
            .firstOrNull { it.isFile }
        if (file == null) {
            fail("missing $rel under roots $roots")
        }
        return file!!.readText()
    }

    private fun studio(): String = source(
        "com/tharunbirla/librecuts/studio/StudioActivity.kt"
    )

    @Test fun probedClipCarriesGrantCountedAfterInsert() {
        val text = studio()
        val add = text.substringAfter("private fun addClipsFromUris")
            .substringBefore("private fun replaceClipFromUri")
        assertTrue(add.contains("clipFromUri(uri) to temporaryGrant"))
        val insertBranch = add.substringAfter(
            "if (project.clips.size > before)"
        ).substringBefore("val rejected")
        assertTrue(insertBranch.contains("if (temporaryGrant) nonDurable++"))
        assertTrue(!add.contains("if (!takePersistable(uri)) nonDurable++"))
    }

    @Test fun exportWarningDoesNotClaimRotationCancels() {
        val text = studio()
        assertTrue(!text.contains("تدوير الشاشة يلغي التصدير"))
        assertTrue(text.contains("إعادة إنشاء النشاط تلغي التصدير"))
        assertTrue(text.contains("زر «إلغاء التصدير»"))
    }

    @Test fun splitFreezeUseResultCapacityOnly() {
        val text = studio()
        assertTrue(text.contains("ClipOps.splitClipResult("))
        assertTrue(text.contains("ClipOps.freezeAtResult("))
        assertTrue(!text.contains("ClipOps.splitClip(project"))
        assertTrue(!text.contains("ClipOps.freezeAt(project"))
        val split = text.substringAfter("\"split\" ->")
            .substringBefore("\"duplicate\" ->")
        assertTrue(split.contains("splitResult is ClipOpResult.CapacityFull"))
        assertTrue(split.contains("حرّك رأس التشغيل داخل المقطع"))
        val freeze = text.substringAfter("\"freeze\" ->")
            .substringBefore("\"lock\" ->")
        assertTrue(freeze.contains("freezeResult.neededSlots == 2"))
        assertTrue(freeze.contains("freezeResult.availableSlots == 1"))
        assertTrue(freeze.contains("لا تجميد داخل نافذة انتقال"))
    }

    @Test fun failedTakePersistedIndependentOfDialog() {
        val text = studio()
        val register = text.substringAfter(
            "private fun registerRecording("
        ).substringBefore("private fun insertVoiceover")
        val persistAt = register.indexOf("persistPendingTake(")
        val addAt = register.indexOf("MusicLibraryStore.addFile(")
        assertTrue(persistAt >= 0 && addAt > persistAt)
        assertTrue(
            register.contains(
                "if (pick != null) clearPendingTake(persisted)"
            )
        )
        assertTrue(text.contains("\"pending_voice_takes\""))
        assertTrue(text.contains("targetProjectId="))
        assertTrue(text.contains("replaceId="))
        assertTrue(
            text.contains("handler.postDelayed({ offerPendingTakes() }")
        )
        assertTrue(text.contains("discardPendingTake(take)"))
        assertTrue(text.contains(".setNeutralButton(\"لاحقاً\", null)"))
        assertTrue(text.contains("project.id != persisted.targetProjectId"))
        assertTrue(!register.contains("project !== targetProject"))
    }

    @Test fun switchSaveRechecksEditsAndBlocksCompeting() {
        val text = studio()
        val save = text.substringAfter("private fun saveCurrentThen")
            .substringBefore("// ---------- بناء الواجهة")
        assertTrue(save.contains("if (switchSaveInFlight)"))
        assertTrue(save.contains("pendingSwitch = onSaved"))
        assertTrue(
            save.contains("DraftStore.toJson(project) != snapshotJson")
        )
        assertTrue(save.contains("attemptSaveCurrentThen()"))
        assertTrue(save.contains("transactionStartJson != null"))
    }

    @Test fun draftsListBlockedWhileDeletePending() {
        val text = studio()
        val list = text.substringAfter("private fun showDraftsDialog()")
            .substringBefore("private fun showDraftsList")
        val blockAt = list.indexOf("deletingDraftId != null")
        val claimAt = list.indexOf("DraftStore.claimRevision")
        assertTrue(blockAt >= 0 && claimAt > blockAt)
        val delete = text.substringAfter(
            "private fun confirmDeleteDraft"
        ).substringBefore("private fun renameProject")
        assertTrue(delete.contains("deletingDraftId = draft.id"))
        val clearAt = delete.indexOf("deletingDraftId = null")
        val reopenAt = delete.lastIndexOf("showDraftsDialog()")
        assertTrue(clearAt >= 0 && reopenAt > clearAt)
    }

    @Test fun scrubThresholdKeepsPlayheadAndDisplacement() {
        val text = source(
            "com/tharunbirla/librecuts/studio/TimelineView.kt"
        )
        val move = text.substringAfter("MotionEvent.ACTION_MOVE")
        val threshold = move.substringBefore("if (!moved) return true")
        assertTrue(threshold.contains("scrubStartMs = playheadMs"))
        assertTrue(threshold.contains("scrubStartX = downX"))
        assertTrue(!threshold.contains("scrubStartX = event.x"))
        val pointerUp = text.substringAfter("ACTION_POINTER_UP")
            .substringBefore("scaleDetector.onTouchEvent")
        assertTrue(pointerUp.contains("scrubStartX = event.getX(i)"))
        assertTrue(pointerUp.contains("scrubStartMs = playheadMs"))
    }
}
