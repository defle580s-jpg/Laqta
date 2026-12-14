package com.tharunbirla.librecuts

import com.tharunbirla.librecuts.customviews.MediaPickerLogic
import com.tharunbirla.librecuts.utils.HomeLogic
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 6.2: الرئيسية/المزيد — منتقي ينجو من إعادة الإنشاء ولا إعادة اختيار عبثية. */
class Home62Test {

    @Test fun chipUncheckKeepsCurrentKind() {
        // نقر الشريحة الحالية مجدداً: لا اختيار = لا قفز للفيديو
        assertNull(MediaPickerLogic.kindForChecked(false, false, false))
        assertEquals(
            MediaPickerLogic.Kind.VIDEO,
            MediaPickerLogic.kindForChecked(true, false, false)
        )
        assertEquals(
            MediaPickerLogic.Kind.IMAGE,
            MediaPickerLogic.kindForChecked(false, true, false)
        )
        assertEquals(
            MediaPickerLogic.Kind.AUDIO,
            MediaPickerLogic.kindForChecked(false, false, true)
        )
    }

    @Test fun restoredAlbumOnlyIfStillExists() {
        val available = setOf("Camera", "Downloads")
        assertEquals(
            "Camera",
            MediaPickerLogic.restoredAlbum("Camera", available)
        )
        // ألبوم اختفى أو لم يُحفظ أصلاً يعود للكل
        assertEquals(
            "All",
            MediaPickerLogic.restoredAlbum("Gone", available)
        )
        assertEquals(
            "All", MediaPickerLogic.restoredAlbum(null, available)
        )
        assertEquals(
            "All", MediaPickerLogic.restoredAlbum("All", available)
        )
    }

    @Test fun currentLanguageReselectIsNoOp() {
        assertTrue(HomeLogic.isCurrentLanguage("ar", "ar"))
        assertTrue(HomeLogic.isCurrentLanguage("", ""))
        assertTrue(HomeLogic.isCurrentLanguage("ar-EG", "ar"))
        assertTrue(HomeLogic.isCurrentLanguage("pt-BR", "pt-BR"))
        assertFalse(HomeLogic.isCurrentLanguage("ar", "en"))
        assertFalse(HomeLogic.isCurrentLanguage("", "ar"))
        assertFalse(HomeLogic.isCurrentLanguage("ar", ""))
        // لغة أخرى تبدأ بنفس الحرفين ليست الحالية
        assertFalse(HomeLogic.isCurrentLanguage("ara", "ar"))
    }

    @Test fun encoderReselectIsNoOp() {
        assertFalse(HomeLogic.encoderChanged("software", "software"))
        assertTrue(HomeLogic.encoderChanged("software", "hardware"))
    }
}
