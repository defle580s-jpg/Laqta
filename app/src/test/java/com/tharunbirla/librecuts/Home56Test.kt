package com.tharunbirla.librecuts

import com.tharunbirla.librecuts.customviews.MediaPickerLogic
import com.tharunbirla.librecuts.utils.ShareRouting
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 5.6: الرئيسية/المزيد — مشاركة خارجية ومنتقي وسائط. */
class Home56Test {

    @Test fun shareRoutingDestinations() {
        assertEquals(
            ShareRouting.Destination.PHOTO_EDITOR,
            ShareRouting.destination(listOf("image/jpeg"))
        )
        assertEquals(
            ShareRouting.Destination.STUDIO,
            ShareRouting.destination(listOf("video/mp4"))
        )
        // متعدد/خليط للاستديو كمقاطع، لا لمحرر الصور
        assertEquals(
            ShareRouting.Destination.STUDIO,
            ShareRouting.destination(listOf("image/png", "image/png"))
        )
        assertEquals(
            ShareRouting.Destination.STUDIO,
            ShareRouting.destination(listOf("image/png", "video/mp4"))
        )
        // لا وسيط صالح: نوع عام/غائب/غير وسيط
        assertEquals(
            ShareRouting.Destination.NONE,
            ShareRouting.destination(listOf("*/*", null, "text/plain"))
        )
        assertEquals(
            ShareRouting.Destination.NONE,
            ShareRouting.destination(emptyList())
        )
        // عناصر غير صالحة وسط صالحة لا تسقط المشاركة
        assertEquals(
            ShareRouting.Destination.PHOTO_EDITOR,
            ShareRouting.destination(listOf("text/plain", "image/webp"))
        )
        assertTrue(ShareRouting.isMediaType("VIDEO/MP4; codecs=x"))
        assertFalse(ShareRouting.isMediaType("application/octet-stream"))
        assertFalse(ShareRouting.isMediaType(null))
    }

    @Test fun pickerPermissionsOnlyVisibleKinds() {
        val home = MediaPickerLogic.visibleKinds(
            showCategoryTabs = true, showAudioTab = false,
            initial = MediaPickerLogic.Kind.VIDEO
        )
        assertEquals(
            setOf(
                MediaPickerLogic.Kind.VIDEO,
                MediaPickerLogic.Kind.IMAGE
            ), home
        )
        val perms = MediaPickerLogic.permissionsToRequest(34, home)
        assertTrue(MediaPickerLogic.PERM_VIDEO in perms)
        assertTrue(MediaPickerLogic.PERM_IMAGES in perms)
        assertTrue(MediaPickerLogic.PERM_USER_SELECTED in perms)
        // لا إذن صوت بلا تبويب صوت
        assertFalse(MediaPickerLogic.PERM_AUDIO in perms)
        // قبل 34 لا إذن اختيار جزئي، وقبل 33 الإذن القديم وحده
        assertFalse(
            MediaPickerLogic.PERM_USER_SELECTED in
                MediaPickerLogic.permissionsToRequest(33, home)
        )
        assertEquals(
            listOf(MediaPickerLogic.PERM_LEGACY),
            MediaPickerLogic.permissionsToRequest(32, home)
        )
        // بلا تبويبات: النوع الابتدائي وحده
        assertEquals(
            setOf(MediaPickerLogic.Kind.AUDIO),
            MediaPickerLogic.visibleKinds(
                false, true, MediaPickerLogic.Kind.AUDIO
            )
        )
    }

    @Test fun pickerPermissionIsPerDisplayedKind() {
        // منح الصور وحده لا يشغّل تبويب الفيديو
        assertFalse(
            MediaPickerLogic.hasPermissionFor(
                34, MediaPickerLogic.Kind.VIDEO,
                setOf(MediaPickerLogic.PERM_IMAGES)
            )
        )
        assertTrue(
            MediaPickerLogic.hasPermissionFor(
                34, MediaPickerLogic.Kind.IMAGE,
                setOf(MediaPickerLogic.PERM_IMAGES)
            )
        )
        // الاختيار الجزئي يكفي للمرئي، لا للصوت
        assertTrue(
            MediaPickerLogic.hasPermissionFor(
                34, MediaPickerLogic.Kind.VIDEO,
                setOf(MediaPickerLogic.PERM_USER_SELECTED)
            )
        )
        assertFalse(
            MediaPickerLogic.hasPermissionFor(
                34, MediaPickerLogic.Kind.AUDIO,
                setOf(MediaPickerLogic.PERM_USER_SELECTED)
            )
        )
        assertTrue(
            MediaPickerLogic.hasPermissionFor(
                32, MediaPickerLogic.Kind.AUDIO,
                setOf(MediaPickerLogic.PERM_LEGACY)
            )
        )
    }

    @Test fun pickerDurationAndThumbKey() {
        assertEquals("00:00", MediaPickerLogic.formatDuration(0))
        assertEquals("01:05", MediaPickerLogic.formatDuration(65_000))
        assertEquals("1:15:00", MediaPickerLogic.formatDuration(4_500_000))
        assertEquals("00:00", MediaPickerLogic.formatDuration(-5))
        // فيديو وصورة بنفس الرابط/الرقم لا يتشاركان مصغرة
        assertFalse(
            MediaPickerLogic.thumbKey(
                MediaPickerLogic.Kind.VIDEO, "content://m/5"
            ) == MediaPickerLogic.thumbKey(
                MediaPickerLogic.Kind.IMAGE, "content://m/5"
            )
        )
    }
}
