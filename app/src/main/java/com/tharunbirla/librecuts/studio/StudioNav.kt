package com.tharunbirla.librecuts.studio

/**
 * منطق تنقّل الواجهة المبسطة (2.0) نقياً قابلاً لاختبار وحدة:
 * ماذا يفعل زر رجوع النظام/الأعلى في كل حالة، وتحويل لمس شريط
 * الفيديو إلى زمن، وخطوات ±ثانية بحدود المشروع.
 * القاعدة: لا حالة يضيع فيها المستخدم — الرجوع يغلق اللوحة
 * أولاً، ثم يلغي التحديد، ثم فقط يخرج من الاستديو.
 */
object StudioNav {

    enum class BackAction { CLOSE_PANEL, CLEAR_SELECTION, EXIT }

    fun backAction(panelOpen: Boolean, selectionKind: String): BackAction =
        when {
            panelOpen -> BackAction.CLOSE_PANEL
            selectionKind != "none" -> BackAction.CLEAR_SELECTION
            else -> BackAction.EXIT
        }

    /** زمن بعد خطوة نسبية (مثلاً ±1000ms) مقصوصاً على المشروع. */
    fun stepTarget(currentMs: Long, deltaMs: Long, durationMs: Long): Long =
        (currentMs + deltaMs).coerceIn(0L, maxOf(0L, durationMs))

    /**
     * زمن عند موضع لمس أفقي [xPx] على الخط الزمني: الأصل
     * [originPx] من اليسار، و[scrollPx] إزاحة التمرير،
     * و[pxPerMs] مقياس التكبير. مقصوص على [0, durationMs].
     */
    fun timeForX(
        xPx: Float, originPx: Float, scrollPx: Float,
        pxPerMs: Float, durationMs: Long
    ): Long {
        if (pxPerMs <= 0f) return 0L
        val ms = kotlin.math.round((xPx - originPx + scrollPx) / pxPerMs).toLong()
        return ms.coerceIn(0L, maxOf(0L, durationMs))
    }

    /**
     * مغنطة زمن لنقاط مسموحة فقط. تنقّل الشريط (scrub) يجب ألا
     * يمرّر رأس التشغيل الحالي ولا البيتات كنقاط: الرأس يتحرك
     * مع كل بحث فتلصق المغنطة به ويستحيل السحب البطيء، والبيتات
     * الكثيفة تجعل التنقّل قافزاً. نقاط التنقّل حدود المقاطع فقط.
     */
    fun snapTarget(ms: Long, points: List<Long>, thresholdMs: Long): Long {
        if (thresholdMs < 0L) return ms
        val nearest = points.minByOrNull { kotlin.math.abs(it - ms) }
            ?: return ms
        return if (kotlin.math.abs(nearest - ms) <= thresholdMs) nearest else ms
    }

    /** دلتا تمرير تلقائي عند حافة الشريط أثناء السحب (px). */
    fun edgePanDeltaPx(xPx: Float, widthPx: Int, edgePx: Float, stepPx: Float): Float =
        when {
            widthPx <= 0 -> 0f
            xPx > widthPx - edgePx -> stepPx
            xPx < edgePx -> -stepPx
            else -> 0f
        }

    enum class MuteAction {
        MUTE_CLIP, UNMUTE_CLIP, UNMUTE_GLOBAL, NO_AUDIO, LOCKED, NO_CLIP
    }

    /**
     * زر كتم النقل يخدم مقطع رأس التشغيل لا المشروع كله:
     * كتم مقطع لا يكتم الذي بعده، وحالة الزر تعكس الكتم الفعّال
     * (عام أو مقطع). الكتم العام يُرفع أولاً لأنه يحجب الكل.
     */
    fun muteAction(
        hasClip: Boolean, hasAudio: Boolean, locked: Boolean,
        globalMuted: Boolean, clipMuted: Boolean
    ): MuteAction = when {
        !hasClip -> MuteAction.NO_CLIP
        !hasAudio -> MuteAction.NO_AUDIO
        globalMuted -> MuteAction.UNMUTE_GLOBAL
        locked -> MuteAction.LOCKED
        clipMuted -> MuteAction.UNMUTE_CLIP
        else -> MuteAction.MUTE_CLIP
    }

    /**
     * ارتفاع لوحة أداة لا يسحق المعاينة على شاشة صغيرة: احجز
     * علوياً+نقلاً+خطاً مضغوطاً+معاينة 150dp، ولا تتجاوز
     * المفضّل، وبأرضية تبقي اللوحة قابلة للتمرير والاستعمال.
     */
    fun panelHeightDp(screenHeightDp: Int, preferredDp: Int): Int {
        val reservedDp = 60 + 68 + 114 + 150
        return minOf(preferredDp, screenHeightDp - reservedDp)
            .coerceAtLeast(180)
    }

    /**
     * تمرير يجعل رأس التشغيل ثابتاً في منتصف الشريط
     * (2.3.1): الخط الزمني يمرّ تحته أثناء التشغيل والسحب.
     */
    fun centerScrollPx(
        playheadMs: Long, pxPerMs: Float, widthPx: Int,
        originPx: Float
    ): Float = playheadMs * pxPerMs + originPx - widthPx / 2f

    /**
     * زمن بعد سحب محتوى الشريط بمقدار [dragDeltaPx] (موجب =
     * إصبع لليمين فالمحتوى يميناً والزمن يرجع): الزمن الذي
     * صار تحت الرأس الثابت بالمنتصف.
     */
    fun contentDragTargetMs(
        startPlayheadMs: Long, dragDeltaPx: Float,
        pxPerMs: Float, durationMs: Long
    ): Long {
        if (pxPerMs <= 0f) return startPlayheadMs
        val ms = startPlayheadMs -
            kotlin.math.round(dragDeltaPx / pxPerMs).toLong()
        return ms.coerceIn(0L, maxOf(0L, durationMs))
    }

    /**
     * هدف بحث إعادة رسم إطار متوقف بإزاحة غير صفرية دائماً
     * (7.2.3): عند 0 إزاحة -1 تُقصّ إلى 0 فيبحث لنفس
     * الموضع ولا يعيد بعض الأجهزة فك الإطار.
     */
    fun redrawSeekTarget(currentMs: Long, deltaMs: Long): Long {
        val target = (currentMs + deltaMs).coerceAtLeast(0L)
        return if (target == currentMs) currentMs + 1L else target
    }

    /**
     * زمن بحث لعرض مقطع مختار بفلتره (7.2.3): واردة بانتقال
     * سابق كان البحث لبدايتها+10ms داخل نافذة الانتقال
     * فتظهر ممزوجة بالصادرة ولا يُرى فلترها. الهدف بعد
     * نافذة الانتقال، أو منتصف المقطع إن استهلكته النافذة
     * كلها. null إن كان الموضع الحالي يعرضه فعلاً (داخله
     * وبعد نافذة انتقاله).
     */
    fun visibleClipSeekMs(
        clipStartMs: Long, clipDurationMs: Long,
        incomingTransitionMs: Long, posMs: Long
    ): Long? {
        val dur = clipDurationMs.coerceAtLeast(1L)
        val windowEnd = clipStartMs +
            incomingTransitionMs.coerceIn(0L, dur)
        if (posMs >= windowEnd && posMs < clipStartMs + dur) {
            return null
        }
        return if (windowEnd < clipStartMs + dur) {
            windowEnd + minOf(10L, (clipStartMs + dur - windowEnd) / 2)
        } else {
            clipStartMs + dur / 2
        }
    }

    /**
     * زمن بحث عند فتح لوحة انتقال/التنقل بين الحدود
     * (7.2.3): منتصف النافذة إن كان رأس التشغيل خارجها،
     * وإلا null. بلا انتقال فعّال الهدف حدّ المقطعين نفسه.
     */
    fun transitionWindowSeekMs(
        windowStartMs: Long, windowDurationMs: Long, posMs: Long
    ): Long? {
        val dur = windowDurationMs.coerceAtLeast(0L)
        if (dur == 0L) {
            return if (posMs == windowStartMs) null
                else windowStartMs
        }
        return if (posMs in windowStartMs until windowStartMs + dur) {
            null
        } else {
            windowStartMs + dur / 2
        }
    }

    /** موضع أفقي لزمن — عكس [timeForX] تماماً. */
    fun xForTime(
        ms: Long, originPx: Float, scrollPx: Float, pxPerMs: Float
    ): Float = ms * pxPerMs - scrollPx + originPx
}
