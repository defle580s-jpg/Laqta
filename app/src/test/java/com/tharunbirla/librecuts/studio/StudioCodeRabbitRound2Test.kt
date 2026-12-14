package com.tharunbirla.librecuts.studio

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * جولة CodeRabbit الثانية (نطاق هذه المجموعة): حرّاس مصدر
 * لإصلاحات لا تُختبر على JVM (Bitmap/View/MediaStore).
 */
class StudioCodeRabbitRound2Test {

    private fun source(rel: String): String {
        val roots = listOf(
            File("app/src/main/java"), File("../app/src/main/java"),
            File("src/main/java")
        )
        val root = roots.firstOrNull { it.exists() } ?: return ""
        return File(root, rel).takeIf { it.exists() }?.readText().orEmpty()
    }

    @Test fun photoBlurNeverRecyclesSourceAndInsertFailureIsNull() {
        val text = source("com/tharunbirla/librecuts/LaqtaPhotoCommon.kt")
        if (text.isEmpty()) return
        // scaling قد يعيد المصدر نفسه: لا تدوير له أبداً
        assertTrue(text.contains("small !== src"))
        assertTrue(!text.contains("if (up !== small) small.recycle()"))
        // فشل insert يعود null لرسالة المستدعي لا انهياراً
        assertTrue(text.contains("catch (e: IllegalArgumentException)"))
    }

    @Test fun libraryDeleteDefersBytesAndFailureKeepsFavoriteState() {
        val text = source("com/tharunbirla/librecuts/MusicLibrary.kt")
        if (text.isEmpty()) return
        // لا حذف فعلي فوري: تأجيل بمهلة يحمي تحريراً مفتوحاً/تراجعاً
        assertTrue(text.contains("DELETED_GRACE_MS"))
        val deleteBody = text.substringAfter("fun delete(context: Context")
            .substringBefore("private fun draftReferencedNames")
        assertTrue(!deleteBody.contains("file.delete()"))
        // التنظيف (مفضلة/مولّد) بعد نجاح الحذف فقط، والفشل يُعاد
        val sheet = text.substringAfter("private fun showDeleteSheet")
            .substringBefore("private fun buttonsRow")
        assertTrue(sheet.contains("تعذّر الحذف، حاول مجدداً"))
        // وجود الطرفين شرط قبل الترتيب: indexOf غائب يعيد
        // -1 فيمرّ الترتيب كذباً (CodeRabbit ج3)
        val guardAt = sheet.indexOf("if (!deleted)")
        val removeAt = sheet.indexOf("MusicFavoritesStore.remove")
        assertTrue(guardAt >= 0 && removeAt >= 0 && guardAt < removeAt)
    }

    @Test fun keyboardSliderRestoresFocusAfterPanelRebuild() {
        val text = source(
            "com/tharunbirla/librecuts/studio/StudioUi.kt"
        )
        if (text.isEmpty()) return
        assertTrue(text.contains("laqta-slider:"))
        assertTrue(text.contains("restoreSliderFocus(bar, progress)"))
        // معاملة التراجع/المزامنة كما هي في المسار غير اللمسي
        assertTrue(text.contains("onStart(); onChange(progress); onStop()"))
    }

    @Test fun rulerBaselineAtThresholdAndPointerUpRebases() {
        val text = source(
            "com/tharunbirla/librecuts/studio/TimelineView.kt"
        )
        if (text.isEmpty()) return
        // خط الأساس عند تجاوز العتبة (داخل انتقال moved)
        val move = text.substringAfter("MotionEvent.ACTION_MOVE")
        val threshold = move.substringBefore("if (!moved) return true")
        assertTrue(threshold.contains("scrubStartMs = playheadMs"))
        // رفع إصبع يعيد التأسيس على الباقي لا على event.x
        val pointerUp = text.substringAfter("ACTION_POINTER_UP")
            .substringBefore("scaleDetector.onTouchEvent")
        assertTrue(pointerUp.contains("event.getX(i)"))
        assertTrue(pointerUp.contains("scrubStartMs = playheadMs"))
    }
}
