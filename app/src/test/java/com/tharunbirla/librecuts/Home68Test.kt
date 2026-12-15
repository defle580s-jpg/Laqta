package com.tharunbirla.librecuts

import com.tharunbirla.librecuts.customviews.MediaPickerLogic
import com.tharunbirla.librecuts.utils.HomeLogic
import com.tharunbirla.librecuts.utils.ShareRouting
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 6.8: الرئيسية/المزيد — لا إعادة اختيار عبثية وفحص مشاركة محدود. */
class Home68Test {

    @Test fun sameAlbumReselectIsNoOp() {
        assertFalse(MediaPickerLogic.albumChanged("All", "All"))
        assertFalse(MediaPickerLogic.albumChanged("Camera", "Camera"))
        assertTrue(MediaPickerLogic.albumChanged("All", "Camera"))
        assertTrue(MediaPickerLogic.albumChanged("Camera", "All"))
    }

    @Test fun sameFolderReselectIsNoOp() {
        val uri = "content://tree/primary%3AMovies"
        assertFalse(HomeLogic.folderChanged(uri, uri))
        assertTrue(HomeLogic.folderChanged(null, uri))
        assertTrue(
            HomeLogic.folderChanged(
                uri, "content://tree/primary%3ADownload"
            )
        )
    }

    @Test fun shareScanStopsAtCaps() {
        // دون السقفين: أكمل الفحص
        assertFalse(ShareRouting.scanEnough(0, 0))
        assertFalse(
            ShareRouting.scanEnough(
                ShareRouting.MAX_SHARED,
                ShareRouting.MAX_SCANNED - 1
            )
        )
        // وسائط فوق سقف القبول بعنصر: يكفي لإعلان القصّ
        assertTrue(
            ShareRouting.scanEnough(ShareRouting.MAX_SHARED + 1, 101)
        )
        // فحص بلغ حدّه ولو وسائط قليلة: لا تجميد للفتح
        assertTrue(
            ShareRouting.scanEnough(3, ShareRouting.MAX_SCANNED)
        )
        assertEquals(100, ShareRouting.MAX_SHARED)
    }

    @Test fun shareDestinationUnchanged() {
        assertEquals(
            ShareRouting.Destination.PHOTO_EDITOR,
            ShareRouting.destination(listOf("image/jpeg"))
        )
        assertEquals(
            ShareRouting.Destination.STUDIO,
            ShareRouting.destination(
                listOf("image/jpeg", "video/mp4")
            )
        )
        assertEquals(
            ShareRouting.Destination.NONE,
            ShareRouting.destination(listOf("text/plain", null))
        )
    }
}
