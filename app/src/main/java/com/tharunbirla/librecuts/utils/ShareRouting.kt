package com.tharunbirla.librecuts.utils

/**
 * توجيه وسائط المشاركة/الفتح الخارجي (5.6) — منطق نقي قابل
 * للاختبار. قبلها كان نوع intent وحده يقرر: مشاركة بلا نوع
 * أو بنوع عام (نجمي أو octet-stream من مديري ملفات) تُبتلع
 * بصمت فيرى المستخدم الرئيسية بلا تفسير، والمشاركة المتعددة
 * غير مدعومة أصلاً رغم أن الاستديو يقبل مقاطع كثيرة.
 */
object ShareRouting {
    enum class Destination { PHOTO_EDITOR, STUDIO, NONE }

    /** سقف عناصر مشاركة واحدة: فوقه تُقصّ البقية (يُعلن للمستخدم). */
    const val MAX_SHARED = 100

    /**
     * سقف فحص أنواع المشاركة (6.8): حلّ نوع كل عنصر من
     * مزوّده IPC على الخيط الرئيسي عند الفتح، ومشاركة
     * بآلاف العناصر كانت تجمّد الفتح قبل قصّها أصلاً.
     * يكفي تجاوز سقف القبول بعنصر واحد لإعلان القصّ.
     */
    const val MAX_SCANNED = 500

    /** هل يكفي ما فُحص؟ وسائط فوق السقف أو فحص بلغ حدّه. */
    fun scanEnough(mediaFound: Int, scanned: Int): Boolean =
        mediaFound > MAX_SHARED || scanned >= MAX_SCANNED

    fun isMediaType(mime: String?): Boolean {
        val m = mime?.lowercase()?.substringBefore(';')?.trim() ?: return false
        return m.startsWith("image/") || m.startsWith("video/")
    }

    fun isImageType(mime: String?): Boolean =
        mime?.lowercase()?.substringBefore(';')?.trim()
            ?.startsWith("image/") == true

    /**
     * أنواع العناصر الفعلية (بعد حلّ كل عنصر من مزوّده عند
     * غموض نوع intent) -> الوجهة. صورة واحدة لمحرر الصور،
     * وأي شيء آخر فيه وسيط واحد على الأقل للاستديو (فيديو
     * واحد أو خليط/متعدد كمقاطع)، ولا وسيط = لا وجهة.
     */
    fun destination(types: List<String?>): Destination {
        val media = types.filter { isMediaType(it) }
        return when {
            media.isEmpty() -> Destination.NONE
            media.size == 1 && isImageType(media[0]) ->
                Destination.PHOTO_EDITOR
            else -> Destination.STUDIO
        }
    }
}
