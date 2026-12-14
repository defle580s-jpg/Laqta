package com.tharunbirla.librecuts.utils

/**
 * منطق رئيسية/«المزيد» النقي (6.2) — قابل للاختبار.
 * إعادة اختيار القيمة الحالية نفسها في «المزيد» كانت
 * تُنفَّذ كتغيير: اللغة الحالية تعيد إنشاء الرئيسية كلها،
 * والمشفّر الحالي يعيد كتابة الإعداد بلا أي أثر.
 */
object HomeLogic {
    /** هل اللغة المختارة هي الحالية أصلاً؟ (فارغ = افتراضي النظام) */
    fun isCurrentLanguage(currentTag: String, chosenTag: String): Boolean {
        if (chosenTag.isEmpty()) return currentTag.isEmpty()
        if (currentTag.isEmpty()) return false
        return currentTag.equals(chosenTag, ignoreCase = true) ||
            (chosenTag.length == 2 &&
                currentTag.startsWith(chosenTag, ignoreCase = true) &&
                (currentTag.length == 2 || currentTag[2] == '-'))
    }

    /** هل تغيّر المشفّر فعلاً؟ */
    fun encoderChanged(current: String, chosen: String): Boolean =
        current != chosen

    /**
     * هل تغيّر مجلد التصدير فعلاً؟ (6.8) إعادة اختيار المجلد
     * نفسه من منتقي النظام كانت تعيد كتابة الإعداد وفحص
     * الإذن الدائم بلا أي أثر.
     */
    fun folderChanged(currentRaw: String?, chosenRaw: String): Boolean =
        currentRaw != chosenRaw
}
