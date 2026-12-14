package com.tharunbirla.librecuts.studio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * مراجعة معمارية: مراجعات لقطات الحفظ رتيبة لكل مسودة ومستقلة
 * بين المسودات (أساس منع الكتابة القديمة وبعث المحذوفة في
 * DraftStore — الكتابة نفسها تحتاج Context فتُتحقق على الجهاز)،
 * وسقف النصوص الذي يرفض addText عنده قبل فتح المحرر.
 */
class StudioArchReviewTest {

    @Test fun draftRevisionsAreMonotonicPerDraft() {
        val a1 = DraftStore.claimRevision("arch-test-a")
        val a2 = DraftStore.claimRevision("arch-test-a")
        val b1 = DraftStore.claimRevision("arch-test-b")
        assertTrue(a2 > a1)
        assertEquals(1L, b1)
    }

    @Test fun textCapacityNormalizeDropsBeyondCap() {
        val project = StudioProject(
            textItems = (0..StudioProject.MAX_TEXT_ITEMS).map { i ->
                TextItem(id = "t$i", startMs = i * 1000L)
            }.toMutableList()
        )
        project.normalize()
        assertEquals(
            StudioProject.MAX_TEXT_ITEMS, project.textItems.size
        )
        // الأخير زمنياً هو الساقط — لهذا يرفض addText عند السقف
        assertTrue(project.textById("t${StudioProject.MAX_TEXT_ITEMS}") == null)
    }
}
