package com.tharunbirla.librecuts.customviews

import java.util.Locale

/**
 * منطق منتقي وسائط الرئيسية النقي (5.6) — قابل للاختبار.
 * الأذونات كانت تُطلب كلها (فيديو+صور+صوت) ولو تبويب الصوت
 * مخفياً، و«أي إذن ممنوح» كان يكفي فتظهر قائمة فارغة بلا
 * زر منح إن مُنح نوع آخر غير المعروض.
 */
object MediaPickerLogic {
    enum class Kind { VIDEO, IMAGE, AUDIO }

    // أسماء أذونات أندرويد حرفياً (بلا اعتماد على SDK في الاختبار)
    const val PERM_VIDEO = "android.permission.READ_MEDIA_VIDEO"
    const val PERM_IMAGES = "android.permission.READ_MEDIA_IMAGES"
    const val PERM_AUDIO = "android.permission.READ_MEDIA_AUDIO"
    const val PERM_USER_SELECTED =
        "android.permission.READ_MEDIA_VISUAL_USER_SELECTED"
    const val PERM_LEGACY = "android.permission.READ_EXTERNAL_STORAGE"

    /** الأنواع الظاهرة فعلاً في المنتقي. */
    fun visibleKinds(
        showCategoryTabs: Boolean,
        showAudioTab: Boolean,
        initial: Kind
    ): Set<Kind> = if (!showCategoryTabs) setOf(initial)
    else buildSet {
        add(Kind.VIDEO); add(Kind.IMAGE)
        if (showAudioTab) add(Kind.AUDIO)
    }

    /** أذونات تُطلب: للأنواع الظاهرة فقط، لا صوت بلا تبويب صوت. */
    fun permissionsToRequest(sdk: Int, visible: Set<Kind>): List<String> {
        if (sdk < 33) return listOf(PERM_LEGACY)
        return buildList {
            if (Kind.VIDEO in visible) add(PERM_VIDEO)
            if (Kind.IMAGE in visible) add(PERM_IMAGES)
            if (Kind.AUDIO in visible) add(PERM_AUDIO)
            if (sdk >= 34 &&
                (Kind.VIDEO in visible || Kind.IMAGE in visible)
            ) add(PERM_USER_SELECTED)
        }
    }

    /** هل إذن النوع المعروض نفسه ممنوح؟ (لا أي إذن آخر) */
    fun hasPermissionFor(sdk: Int, kind: Kind, granted: Set<String>): Boolean {
        if (sdk < 33) return PERM_LEGACY in granted
        return when (kind) {
            Kind.VIDEO -> PERM_VIDEO in granted ||
                PERM_USER_SELECTED in granted
            Kind.IMAGE -> PERM_IMAGES in granted ||
                PERM_USER_SELECTED in granted
            Kind.AUDIO -> PERM_AUDIO in granted
        }
    }

    /** مدة بصيغة صادقة فوق الساعة (كانت 75:00 لفيديو طويل). */
    fun formatDuration(durationMs: Long): String {
        val total = (durationMs.coerceAtLeast(0L)) / 1000
        val h = total / 3600
        val m = (total % 3600) / 60
        val s = total % 60
        return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s)
        else String.format(Locale.US, "%02d:%02d", m, s)
    }

    /**
     * نوع التبويب من الشرائح المختارة (6.2): إلغاء اختيار
     * الشريحة الحالية (نقرها مجدداً) كان يسقط للفيديو بلا
     * شريحة مختارة أصلاً — لا اختيار = ابقَ على الحالي.
     */
    fun kindForChecked(
        video: Boolean, image: Boolean, audio: Boolean
    ): Kind? = when {
        video -> Kind.VIDEO
        image -> Kind.IMAGE
        audio -> Kind.AUDIO
        else -> null
    }

    /** ألبوم مستعاد بعد إعادة إنشاء: يبقى إن وُجد فعلاً وإلا الكل. */
    fun restoredAlbum(saved: String?, available: Set<String>): String =
        if (saved != null && saved != "All" && saved in available) saved
        else "All"

    /**
     * هل تغيّر الألبوم فعلاً؟ (6.8) إعادة اختيار الألبوم
     * الحالي من القائمة كانت تعيد رسم الشبكة كلها وتصفّر
     * موضع تمريرها بلا أي تغيير.
     */
    fun albumChanged(current: String, chosen: String): Boolean =
        current != chosen

    /** مفتاح مصغرة لا يتصادم بين فيديو وصورة بنفس الرقم. */
    fun thumbKey(kind: Kind, uri: String): String = "${kind.name}:$uri"
}
