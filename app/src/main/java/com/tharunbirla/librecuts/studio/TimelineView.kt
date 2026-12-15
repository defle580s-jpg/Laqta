package com.tharunbirla.librecuts.studio

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * الخط الزمني الجديد: مسارات تراكب/نص/صوت فوق المقطع الرئيسي وموجته،
 * قرص تكبير، تمرير، رأس تشغيل، كتل قابلة تحديد/سحب/قص حواف،
 * وكي فريم صوت قابل سحباً (زمناً ومستوى) على كتلته.
 * الاتجاه الزمني يسار→يمين دائماً ككل برامج المونتاج.
 */
class TimelineView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {

    interface Listener {
        fun onSeek(ms: Long)
        fun onSelect(kind: String, id: String?) // audio | main | none
        fun onDragStart()
        fun onAudioMove(id: String, newStartMs: Long)
        fun onAudioTrim(id: String, newStartMs: Long, newEndMs: Long)
        fun onKeyframeMove(id: String, index: Int, offsetMs: Long, volume: Float)
        fun onTextMove(id: String, newStartMs: Long)
        fun onTextTrim(id: String, newStartMs: Long, newEndMs: Long)
        fun onTextKeyframeMove(id: String, index: Int, offsetMs: Long)
        fun onOverlayMove(id: String, newStartMs: Long)
        fun onOverlayTrim(id: String, newStartMs: Long, newEndMs: Long)
        fun onOverlayKeyframeMove(id: String, index: Int, offsetMs: Long)
        fun onSubtitleMove(id: String, newStartMs: Long)
        fun onSubtitleTrim(id: String, newStartMs: Long, newEndMs: Long)
        /** قص مقطع إلى مدة مطلقة من بداية الإيماءة (لا دلتا متكررة). */
        fun onClipKeyframeMove(id: String, index: Int, offsetMs: Long)
        fun onClipTrim(id: String, leftEdge: Boolean, newDurationMs: Long)
        fun onClipMove(id: String, toIndex: Int)
        fun onDragEnd()
        /** بدء/نهاية تنقّل الشريط فعلياً (بعد عتبة الحركة). */
        fun onScrubStart() {}
        fun onScrubEnd() {}
        /** ارتفاعات مجموعات المسارات الأربع بالـdp لعمود أزرار +. */
        fun onLayoutRows(overlayHdp: Int, textHdp: Int, audioHdp: Int, mainHdp: Int)
    }

    var listener: Listener? = null
    var project: StudioProject? = null
        set(value) {
            // 7.2.3: requestLayout فقط إن تغيّر الارتفاع
            // فعلاً؛ كل حركة إيماءة كانت تطلب قياساً كاملاً
            val oldH = measuredHeight
            field = value
            contentVersion++
            cachedTextRows = null
            cachedAudioRows = null
            cachedOverlayRows = null
            cachedSubtitleRows = null
            if (contentHeight().toInt() != oldH) requestLayout()
            invalidate()
        }
    var playheadMs: Long = 0L
        set(value) {
            if (field == value) return
            field = value
            ensurePlayheadVisible()
            invalidate()
        }
    /**
     * وضع مضغوط عند فتح لوحة أداة (2.0 تبسيط): مسطرة + مسار
     * رئيسي فقط حتى لا تزحم المسارات واللوحة المعاينة معاً.
     * إغلاق اللوحة يعيد كل المسارات.
     */
    var compactMainOnly: Boolean = false
        set(value) {
            if (field == value) return
            val oldH = measuredHeight
            field = value
            if (contentHeight().toInt() != oldH) requestLayout()
            invalidate()
        }
    var selectedKind: String = "none"
    var selectedId: String? = null
    // 7.2.3: نشر موجة/مصغرات جديدة يبطل طبقة الرسم
    // المخزنة فوراً؛ كانت الموجة تصل ولا تظهر حتى يتغير
    // المحتوى لسبب آخر (نفس مرجع الخريطة المتحولة أيضاً)
    var audioWaveforms: Map<String, FloatArray> = emptyMap()
        set(value) {
            field = value
            contentVersion++
            invalidate()
        }
    /** صور مصغرة وموجات لكل مقطع رئيسي بمعرّفه (1.6 مقاطع متعددة). */
    var clipThumbnails: Map<String, List<Bitmap>> = emptyMap()
        set(value) {
            field = value
            contentVersion++
            invalidate()
        }
    var clipWaveforms: Map<String, FloatArray> = emptyMap()
        set(value) {
            field = value
            contentVersion++
            invalidate()
        }

    private val density = resources.displayMetrics.density
    private fun dp(v: Float) = v * density

    var pxPerMs: Float = 0.035f
        private set
    private var scrollPx: Float = 0f
    private var fittedForDuration: Long = -1L

    // أبعاد الصفوف
    // 2.0 تبسيط: مسطرة أكبر هدف لمس للتنقل، وصفوف أخفض حتى
    // لا تزحم المعاينة واللوحة الشاشة
    private val rulerH = dp(36f)
    private val laneH = dp(40f)      // تراكب / نص
    private val audioH = dp(50f)
    private val mainH = dp(76f)
    // أسطر ترجمة رفيعة داخل مسار نص بسماكة عادية (2.7):
    // كل طبقة متداخلة ترتفع فوق سابقتها ويظهر نحو 3 وشوي
    private val cueH = dp(13f)
    private val cueStep = dp(15f)
    private val rowGap = dp(4f)
    // مسار غير محدد ينكمش لخط رفيع في مكانه (2.3.1): أربع
    // مجموعات فقط (تراكب، نص/ترجمة، صوت، رئيسي) والموسعة
    // وحدها بارتفاعها الكامل، والنقر على الرفيع يوسّعه
    private val thinH = dp(14f)
    private var expandedGroup: String = "main"

    // توزيع الصفوف يُحسب مرة ويُخزّن: كان يُفرز من جديد لكل كتلة في كل رسم
    private var cachedTextRows: Map<String, Int>? = null
    private var cachedAudioRows: Map<String, Int>? = null
    private var cachedOverlayRows: Map<String, Int>? = null
    private var cachedSubtitleRows: Map<String, Int>? = null

    private fun textRowMap(p: StudioProject): Map<String, Int> =
        cachedTextRows ?: assignTextRows(p).also { cachedTextRows = it }

    private fun audioRowMap(p: StudioProject): Map<String, Int> =
        cachedAudioRows ?: assignRows(p).also { cachedAudioRows = it }

    private fun overlayRowMap(p: StudioProject): Map<String, Int> =
        cachedOverlayRows ?: assignOverlayRows(p)
            .also { cachedOverlayRows = it }

    private fun subtitleRowMap(p: StudioProject): Map<String, Int> =
        cachedSubtitleRows ?: assignSubtitleRows(p)
            .also { cachedSubtitleRows = it }

    private fun audioRows(): Int {
        val p = project ?: return 1
        return max(1, audioRowMap(p).values.maxOrNull()?.plus(1) ?: 1)
    }

    private fun textRows(): Int {
        val p = project ?: return 1
        return max(1, textRowMap(p).values.maxOrNull()?.plus(1) ?: 1)
    }

    private fun overlayRows(): Int {
        val p = project ?: return 1
        return max(1, overlayRowMap(p).values.maxOrNull()?.plus(1) ?: 1)
    }

    /**
     * مسار الترجمة يظهر فقط عند وجود سطور حتى لا يزدحم الخط،
     * وبسقف 4 صفوف: ملف مستورد بتداخل مرضي (مئات السطور في
     * لحظة واحدة) كان يجعل ارتفاع الخط الزمني آلاف البكسلات.
     * ما فوق الصف الرابع يتكدس بصرياً في الصف الأخير، وحارات
     * العرض في المعاينة/التصدير تبقى كاملة.
     */
    /** طبقات ترجمة متداخلة (2.7): عددها للقص البصري فقط. */
    private fun subtitleRows(): Int {
        val p = project ?: return 0
        if (p.subtitleCues.isEmpty()) return 0
        return (subtitleRowMap(p).values.maxOrNull() ?: 0) + 1
    }

    /** ارتفاع منطقة الترجمة: سماكة عادية، سقف نحو 3.33 طبقة. */
    private fun subtitleAreaH(): Float {
        val rows = subtitleRows()
        if (rows == 0) return 0f
        return maxOf(dp(42f), minOf(rows * cueStep, cueStep * 3.33f))
    }

    /** توزيع كتل النص على صفوف عند التداخل. */
    private fun assignTextRows(p: StudioProject): Map<String, Int> {
        val rowEnds = mutableListOf<Long>()
        val result = mutableMapOf<String, Int>()
        for (item in p.textItems.sortedBy { it.startMs }) {
            var row = rowEnds.indexOfFirst { it <= item.startMs }
            if (row < 0) {
                rowEnds.add(item.endMs)
                row = rowEnds.lastIndex
            } else {
                rowEnds[row] = item.endMs
            }
            result[item.id] = row
        }
        return result
    }

    /** توزيع كتل التراكب على صفوف عند التداخل. */
    private fun assignOverlayRows(p: StudioProject): Map<String, Int> {
        val rowEnds = mutableListOf<Long>()
        val result = mutableMapOf<String, Int>()
        for (item in p.overlayItems.sortedBy { it.startMs }) {
            var row = rowEnds.indexOfFirst { it <= item.startMs }
            if (row < 0) {
                rowEnds.add(item.endMs)
                row = rowEnds.lastIndex
            } else {
                rowEnds[row] = item.endMs
            }
            result[item.id] = row
        }
        return result
    }

    /** توزيع أسطر الترجمة على طبقات عند التداخل الزمني. */
    private fun assignSubtitleRows(p: StudioProject): Map<String, Int> {
        val rowEnds = mutableListOf<Long>()
        val result = mutableMapOf<String, Int>()
        for (cue in p.subtitleCues.sortedBy { it.startMs }) {
            var row = rowEnds.indexOfFirst { it <= cue.startMs }
            if (row < 0) {
                rowEnds.add(cue.endMs)
                row = rowEnds.lastIndex
            } else {
                rowEnds[row] = cue.endMs
            }
            result[cue.id] = row
        }
        return result
    }

    /** توزيع كتل الصوت على صفوف عند التداخل. */
    private fun assignRows(p: StudioProject): Map<String, Int> {
        val rowEnds = mutableListOf<Long>()
        val result = mutableMapOf<String, Int>()
        for (clip in p.audioClips.sortedBy { it.startMs }) {
            var row = rowEnds.indexOfFirst { it <= clip.startMs }
            if (row < 0) {
                rowEnds.add(clip.endMs)
                row = rowEnds.lastIndex
            } else {
                rowEnds[row] = clip.endMs
            }
            result[clip.id] = row
        }
        return result
    }

    private fun overlayTop() = rulerH + rowGap
    private fun overlayGroupH() = if (expandedGroup == "overlay") {
        overlayRows() * (laneH + rowGap)
    } else thinH + rowGap
    private fun textGroupTop() = overlayTop() + overlayGroupH()
    private fun subtitleTop() = textGroupTop()
    // مسار النص/الترجمة بسماكة عادية دائماً (2.7): لا ينحف
    private fun textTop() = textGroupTop() + subtitleAreaH() +
        if (subtitleRows() > 0) rowGap else 0f
    private fun textGroupH() = subtitleAreaH() +
        (if (subtitleRows() > 0) rowGap else 0f) +
        textRows() * (laneH + rowGap)
    private fun audioTop() = textGroupTop() + textGroupH()
    private fun audioGroupH() = if (expandedGroup == "audio") {
        audioRows() * (audioH + rowGap)
    } else thinH + rowGap
    private fun mainTop() = if (compactMainOnly) {
        rulerH + rowGap
    } else {
        audioTop() + audioGroupH()
    }

    /** مجموعة مسار رفيعة عند y أو null (للنقر الموسّع). */
    private fun thinGroupAt(y: Float): String? {
        if (compactMainOnly) return null
        return when {
            expandedGroup != "overlay" &&
                y in overlayTop()..overlayTop() + thinH -> "overlay"
            expandedGroup != "audio" &&
                y in audioTop()..audioTop() + thinH -> "audio"
            else -> null
        }
    }

    fun expandGroup(group: String) {
        if (expandedGroup == group) return
        val oldH = measuredHeight
        expandedGroup = group
        if (contentHeight().toInt() != oldH) requestLayout()
        invalidate()
    }
    private fun contentHeight() = mainTop() + mainH + dp(8f)

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        setMeasuredDimension(w, contentHeight().toInt())
        if (compactMainOnly) {
            listener?.onLayoutRows(0, 0, 0, 80)
        } else {
            listener?.onLayoutRows(
                (overlayGroupH() / density).toInt(),
                (textGroupH() / density).toInt(),
                (audioGroupH() / density).toInt(),
                80
            )
        }
    }

    fun fitZoom() {
        val p = project ?: return
        val dur = max(1000L, p.durationMs)
        if (width > 0) {
            pxPerMs = (width * 0.92f / dur).coerceIn(0.004f, 0.25f)
            centerOnPlayhead()
            fittedForDuration = dur
            invalidate()
        }
    }

    /** رأس التشغيل ثابت في منتصف الشريط (2.3.1 كالمحترفين). */
    private fun centerX(): Float = width / 2f

    private fun centerOnPlayhead() {
        if (width == 0) return
        scrollPx = StudioNav.centerScrollPx(
            playheadMs, pxPerMs, width, dp(12f)
        )
    }

    private fun xFor(ms: Long): Float =
        StudioNav.xForTime(ms, dp(12f), scrollPx, pxPerMs)
    private fun msFor(x: Float): Long = StudioNav.timeForX(
        x, dp(12f), scrollPx, pxPerMs,
        project?.durationMs ?: Long.MAX_VALUE
    )

    /**
     * زمن هدف قصّ بلا سقف نهاية المشروع الحالية: قصّ آخر مقطع/
     * صوت لليمين يجب أن يطيله نحو حدّ مصدره، و[msFor] كان
     * يقصّ الهدف على النهاية الحالية فلا يطول أبداً. عملية
     * القصّ نفسها تفرض حدّ المصدر/المدة. البحث يبقى بـ[msFor].
     */
    private fun msForTrim(x: Float): Long = StudioNav.timeForX(
        x, dp(12f), scrollPx, pxPerMs, Long.MAX_VALUE
    )

    private fun ensurePlayheadVisible() {
        // الخط الزمني يمرّ تحت رأس ثابت بالمنتصف أثناء
        // التشغيل والإيقاف والبحث، لا رأس يزحف على شريط ثابت
        if (width == 0) return
        centerOnPlayhead()
    }

    // ---------- الرسم ----------
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; textSize = dp(11f)
    }
    private val smallPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFB8B4C0.toInt(); textSize = dp(10f)
    }
    private val tmpPath = android.graphics.Path()

    // طبقة رسم مخزنة بعرض 3 أضعاف الشاشة (3.1 خفة): التمرير
    // والتشغيل والبحث يزيحون صورة جاهزة بدل إعادة رسم المسارات
    // والمصغرات والموجات والنصوص مع كل إطار. تُعاد فقط عند تغير
    // المحتوى/التحديد/التكبير أو خروج التمرير عن هامشها.
    private var contentVersion = 0
    private var cacheBitmap: Bitmap? = null
    private var cacheScrollPx = 0f
    private var cacheVersion = -1
    private var cachePxPerMs = 0f
    private var cacheW = 0
    private var cacheH = 0
    private var cacheSelKind = ""
    private var cacheSelId: String? = null
    private var cacheExpanded = ""
    private var cacheCompact = false
    private var cacheThumbs: Any? = null
    private var cacheWaves: Any? = null
    private var cacheAudioWaves: Any? = null
    private var renderingCache = false

    private companion object {
        /** سقف طبقة الرسم المخزنة (ARGB_8888 بعرض ثلاثي). */
        const val MAX_CACHE_BYTES = 32L * 1024L * 1024L
    }
    private val drawW: Int get() = if (renderingCache) width * 3 else width
    private fun hintRightX(): Float =
        if (renderingCache) width * 2 - dp(14f) else width - dp(14f)

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val p = project ?: return
        if (fittedForDuration < 0L && width > 0) fitZoom()
        if (width <= 0 || height <= 0) return
        // سحب كتلة يغيّر المحتوى مع كل حركة: رسم مباشر أرخص
        // من إعادة بناء طبقة بعرض ثلاثي، والقرص كذلك
        val direct = dragMode != DragMode.NONE &&
            dragMode != DragMode.SCROLL && dragMode != DragMode.SCRUB
        if (direct || scaleDetector.isInProgress) {
            drawContent(canvas, p)
        } else {
            drawCached(canvas, p)
        }
        drawPlayhead(canvas)
    }

    private fun drawCached(canvas: Canvas, p: StudioProject) {
        // ميزانية بايت آمنة للطبقة المخزنة: مئة كتلة نص متداخلة
        // ترفع الارتفاع المقاس آلاف الـdp، وتخصيص بعرض ثلاثي
        // لذلك الارتفاع يتجاوز 160MiB فيفشل/ينهار الرسم. فوق
        // الميزانية نرسم مباشرة (المضيف يقصّ على المرئي).
        val cacheBytes = width.toLong() * 3L * height.toLong() * 4L
        if (cacheBytes > MAX_CACHE_BYTES) {
            cacheBitmap?.recycle(); cacheBitmap = null
            drawContent(canvas, p)
            return
        }
        val margin = width * 0.85f
        val valid = cacheBitmap != null &&
            cacheVersion == contentVersion &&
            cachePxPerMs == pxPerMs && cacheW == width &&
            cacheH == height && cacheSelKind == selectedKind &&
            cacheSelId == selectedId &&
            cacheExpanded == expandedGroup &&
            cacheCompact == compactMainOnly &&
            cacheThumbs === clipThumbnails &&
            cacheWaves === clipWaveforms &&
            cacheAudioWaves === audioWaveforms &&
            scrollPx >= cacheScrollPx - margin &&
            scrollPx <= cacheScrollPx + margin
        if (!valid) {
            var bmp = cacheBitmap
            if (bmp == null || bmp.width != width * 3 ||
                bmp.height != height
            ) {
                bmp?.recycle(); cacheBitmap = null
                bmp = try {
                    Bitmap.createBitmap(
                        width * 3, height, Bitmap.Config.ARGB_8888
                    )
                } catch (e: OutOfMemoryError) {
                    // ذاكرة ضيقة رغم الميزانية: رسم مباشر بدل كراش
                    drawContent(canvas, p)
                    return
                }
                cacheBitmap = bmp
            }
            cacheScrollPx = scrollPx
            cacheVersion = contentVersion
            cachePxPerMs = pxPerMs
            cacheW = width; cacheH = height
            cacheSelKind = selectedKind; cacheSelId = selectedId
            cacheExpanded = expandedGroup
            cacheCompact = compactMainOnly
            cacheThumbs = clipThumbnails
            cacheWaves = clipWaveforms
            cacheAudioWaves = audioWaveforms
            val savedScroll = scrollPx
            scrollPx = savedScroll - width
            renderingCache = true
            try {
                drawContent(Canvas(bmp), p)
            } finally {
                renderingCache = false
                scrollPx = savedScroll
            }
        }
        canvas.drawBitmap(
            cacheBitmap!!, cacheScrollPx - scrollPx - width, 0f, null
        )
    }

    private fun drawContent(canvas: Canvas, p: StudioProject) {
        // توازن save/restore مضمون (7.1، كراش LC-500): أي
        // قصّ متبقٍّ من مسار مبكر/استثناء يُستعاد هنا بدل أن
        // يتراكم أو ينقص في الإطار التالي
        val baseCount = canvas.saveCount
        try {
            drawContentInner(canvas, p)
        } finally {
            if (canvas.saveCount > baseCount) {
                canvas.restoreToCount(baseCount)
            }
        }
    }

    private fun drawContentInner(canvas: Canvas, p: StudioProject) {
        canvas.drawColor(0xFF121218.toInt())
        drawRuler(canvas, p)
        if (!compactMainOnly) {
            drawOverlayLanes(canvas, p)
            // النص قبل الترجمة: شريطهما الرفيع واحد وخلفية
            // النص كانت تغطي كتل الترجمة الرفيعة
            drawTextLanes(canvas, p)
            drawSubtitleLanes(canvas, p)
            drawAudioLanes(canvas, p)
        }
        drawMainLane(canvas, p)
        drawClipKeyframes(canvas, p)
        drawTransitionMarkers(canvas, p)
    }

    private fun drawRuler(canvas: Canvas, p: StudioProject) {
        paint.color = 0xFF1B1B23.toInt()
        canvas.drawRect(0f, 0f, drawW.toFloat(), rulerH, paint)
        val stepMs = when {
            pxPerMs > 0.12f -> 1000L
            pxPerMs > 0.04f -> 2000L
            pxPerMs > 0.015f -> 5000L
            else -> 10000L
        }
        // ابدأ من أول علامة مرئية: مشروع ساعات كان يرسم آلاف
        // العلامات خارج الشاشة في كل إطار
        var t = (msFor(0f) / stepMs) * stepMs
        val end = p.durationMs + stepMs
        while (t <= end) {
            val x = xFor(t)
            if (x in -60f..drawW + 60f) {
                paint.color = 0xFF4A4A58.toInt()
                paint.strokeWidth = dp(1f)
                canvas.drawLine(x, rulerH - dp(8f), x, rulerH, paint)
                smallPaint.textAlign = Paint.Align.CENTER
                canvas.drawText(AudioMath.formatTime(t), x, dp(13f), smallPaint)
            }
            t += stepMs
        }
        // علامات البيتات على المسطرة
        paint.color = 0xFFFFC24D.toInt()
        for (clip in p.audioClips) {
            for (beat in clip.beatsMs) {
                val x = xFor(clip.startMs + beat)
                if (x in 0f..drawW.toFloat()) {
                    canvas.drawRect(x - dp(1f), rulerH - dp(5f), x + dp(1f), rulerH, paint)
                }
            }
        }
    }

    private fun overlayBlockRect(item: OverlayItem): RectF {
        val p = project!!
        if (expandedGroup != "overlay") {
            val top = overlayTop()
            return RectF(
                xFor(item.startMs), top + dp(2f),
                xFor(item.endMs), top + thinH - dp(2f)
            )
        }
        val row = overlayRowMap(p)[item.id] ?: 0
        val top = overlayTop() + row * (laneH + rowGap)
        return RectF(xFor(item.startMs), top + dp(3f), xFor(item.endMs), top + laneH - dp(3f))
    }

    private fun drawOverlayLanes(canvas: Canvas, p: StudioProject) {
        if (expandedGroup != "overlay") {
            paint.color = 0xFF191922.toInt()
            paint.style = Paint.Style.FILL
            canvas.drawRoundRect(
                RectF(dp(4f), overlayTop(), drawW - dp(4f),
                    overlayTop() + thinH), dp(6f), dp(6f), paint
            )
        }
        for (r in 0 until if (expandedGroup == "overlay") {
            overlayRows()
        } else 0) {
            val top = overlayTop() + r * (laneH + rowGap)
            paint.color = 0xFF191922.toInt()
            paint.style = Paint.Style.FILL
            canvas.drawRoundRect(
                RectF(dp(4f), top, drawW - dp(4f), top + laneH), dp(8f), dp(8f), paint
            )
            if (p.overlayItems.isEmpty() && r == 0) {
                smallPaint.textAlign = Paint.Align.RIGHT
                canvas.drawText(
                    "تراكب / ملصقات — اضغط + لإضافة", hintRightX(),
                    top + laneH / 2 + dp(4f), smallPaint
                )
            }
        }
        for (item in p.overlayItems) {
            val rect = overlayBlockRect(item)
            if (rect.right < 0 || rect.left > drawW) continue
            val selected = selectedKind == "overlay" && selectedId == item.id
            paint.style = Paint.Style.FILL
            paint.color = when {
                OverlayMath.maxOpacity(item) <= 0f -> 0xFF4A4A52.toInt()
                selected -> 0xFF1F6E7A.toInt()
                else -> 0xFF17505A.toInt()
            }
            canvas.drawRoundRect(rect, dp(8f), dp(8f), paint)
            canvas.save()
            canvas.clipRect(rect)
            for (kf in item.keyframes) {
                val cx = xFor(item.startMs + kf.offsetMs)
                val cy = rect.centerY()
                val r = if (selected) dp(6f) else dp(4.5f)
                val diamond = tmpPath.apply { reset()
                    moveTo(cx, cy - r); lineTo(cx + r, cy); lineTo(cx, cy + r)
                    lineTo(cx - r, cy); close()
                }
                paint.color = 0xFFFFC24D.toInt()
                canvas.drawPath(diamond, paint)
                paint.color = 0xFF121218.toInt()
                canvas.drawCircle(cx, cy, dp(1.8f), paint)
            }
            textPaint.textAlign = Paint.Align.LEFT
            val kindIcon = when (item.kind) {
                "sticker" -> "★"
                "image" -> "🖼"
                "video" -> "🎬"
                "gif" -> "GIF"
                else -> "▦"
            }
            val label = (if (item.locked) "🔒 " else "") + kindIcon + " " +
                item.name + "  " + AudioMath.formatTime(item.durationMs) +
                if (item.kind == "video" && (item.muted || !item.hasAudio)) {
                    "  (بلا صوت)"
                } else ""
            canvas.drawText(label, rect.left + dp(8f), rect.top + dp(15f), textPaint)
            canvas.restore()
            if (selected) {
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = dp(2.5f)
                paint.color = 0xFFFF7A1A.toInt()
                canvas.drawRoundRect(rect, dp(8f), dp(8f), paint)
                paint.style = Paint.Style.FILL
                if (!item.locked) {
                    for (side in 0..1) { val hx = if (side == 0) rect.left else rect.right
                        canvas.drawRoundRect(
                            RectF(
                                hx - dp(5f), rect.centerY() - dp(7f),
                                hx + dp(5f), rect.centerY() + dp(7f)
                            ),
                            dp(4f), dp(4f), paint
                        )
                    }
                }
            }
        }
    }

    private fun subtitleBlockRect(cue: SubtitleCue): RectF {
        val p = project!!
        val row = subtitleRowMap(p)[cue.id] ?: 0
        // الطبقة الأولى في الأسفل وكل متداخلة فوقها (2.7)
        val bottom = subtitleTop() + subtitleAreaH() - row * cueStep
        return RectF(
            xFor(cue.startMs), bottom - cueH,
            xFor(cue.endMs), bottom - dp(2f)
        )
    }

    private fun drawSubtitleLanes(canvas: Canvas, p: StudioProject) {
        if (subtitleRows() == 0) return
        val areaTop = subtitleTop()
        val area = RectF(
            dp(4f), areaTop, drawW - dp(4f), areaTop + subtitleAreaH()
        )
        paint.color = 0xFF191922.toInt()
        paint.style = Paint.Style.FILL
        canvas.drawRoundRect(area, dp(8f), dp(8f), paint)
        // قص بصري داخل المسار: ما فوق نحو 3 وشوي لا يبين
        canvas.save()
        canvas.clipRect(area)
        // المحدد أخيراً: صفوف ما فوق الرابع تتكدس في الصف
        // الأخير فكانت سطور لاحقة تغطي إطار التحديد ومقابضه
        // مروران بلا فرز/تخصيص قائمة مع كل إطار (3.1): غير
        // المحدد أولاً ثم المحدد فوق الكل
        for (pass in 0..1) for (cue in p.subtitleCues) {
            val isSel = selectedKind == "subtitle" && selectedId == cue.id
            if ((pass == 1) != isSel) continue
            val rect = subtitleBlockRect(cue)
            if (rect.right < 0 || rect.left > drawW) continue
            val selected = selectedKind == "subtitle" &&
                selectedId == cue.id
            paint.style = Paint.Style.FILL
            paint.color = when {
                cue.text.isBlank() -> 0xFF4A4A52.toInt()
                selected -> 0xFF8A6D1F.toInt()
                else -> 0xFF6B5518.toInt()
            }
            canvas.drawRoundRect(rect, dp(8f), dp(8f), paint)
            canvas.save()
            canvas.clipRect(rect)
            textPaint.textAlign = Paint.Align.LEFT
            val firstLine = cue.text.lineSequence()
                .firstOrNull()?.trim().orEmpty()
            val label = (if (cue.locked) "🔒 " else "") + "💬 " +
                firstLine.ifEmpty { "سطر فارغ" } +
                "  " + AudioMath.formatTime(cue.durationMs)
            canvas.drawText(
                label, rect.left + dp(6f), rect.top + dp(10.5f), textPaint
            )
            canvas.restore()
            if (selected) {
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = dp(2.5f)
                paint.color = 0xFFFF7A1A.toInt()
                canvas.drawRoundRect(rect, dp(8f), dp(8f), paint)
                paint.style = Paint.Style.FILL
                if (!cue.locked) {
                    for (side in 0..1) { val hx = if (side == 0) rect.left else rect.right
                        canvas.drawRoundRect(
                            RectF(
                                hx - dp(5f), rect.centerY() - dp(12f),
                                hx + dp(5f), rect.centerY() + dp(12f)
                            ),
                            dp(4f), dp(4f), paint
                        )
                    }
                }
            }
        }
        canvas.restore()
    }

    private fun textBlockRect(item: TextItem): RectF {
        val p = project!!
        val row = textRowMap(p)[item.id] ?: 0
        val top = textTop() + row * (laneH + rowGap)
        return RectF(xFor(item.startMs), top + dp(3f), xFor(item.endMs), top + laneH - dp(3f))
    }

    private fun drawTextLanes(canvas: Canvas, p: StudioProject) {
        for (r in 0 until textRows()) {
            val top = textTop() + r * (laneH + rowGap)
            paint.color = 0xFF191922.toInt()
            paint.style = Paint.Style.FILL
            canvas.drawRoundRect(
                RectF(dp(4f), top, drawW - dp(4f), top + laneH), dp(8f), dp(8f), paint
            )
            if (p.textItems.isEmpty() && r == 0) {
                smallPaint.textAlign = Paint.Align.RIGHT
                canvas.drawText(
                    "نص — اضغط + لإضافة", hintRightX(),
                    top + laneH / 2 + dp(4f), smallPaint
                )
            }
        }
        for (item in p.textItems) {
            val rect = textBlockRect(item)
            if (rect.right < 0 || rect.left > drawW) continue
            val selected = selectedKind == "text" && selectedId == item.id
            paint.style = Paint.Style.FILL
            paint.color = when {
                item.text.isBlank() -> 0xFF4A4A52.toInt()
                selected -> 0xFF6B4FA1.toInt()
                else -> 0xFF4E3A78.toInt()
            }
            canvas.drawRoundRect(rect, dp(8f), dp(8f), paint)
            canvas.save()
            canvas.clipRect(rect)
            // علامات كي فريم النص على الكتلة
            for (kf in item.keyframes) {
                val cx = xFor(item.startMs + kf.offsetMs)
                val cy = rect.centerY()
                val r = if (selected) dp(6f) else dp(4.5f)
                val diamond = tmpPath.apply { reset()
                    moveTo(cx, cy - r); lineTo(cx + r, cy); lineTo(cx, cy + r)
                    lineTo(cx - r, cy); close()
                }
                paint.color = 0xFFFFC24D.toInt()
                canvas.drawPath(diamond, paint)
                paint.color = 0xFF121218.toInt()
                canvas.drawCircle(cx, cy, dp(1.8f), paint)
            }
            textPaint.textAlign = Paint.Align.LEFT
            val firstLine = item.text.lineSequence().firstOrNull()?.trim().orEmpty()
            val label = (if (item.locked) "🔒 " else "") +
                firstLine.ifEmpty { "نص فارغ" } +
                "  " + AudioMath.formatTime(item.durationMs)
            canvas.drawText(label, rect.left + dp(8f), rect.top + dp(15f), textPaint)
            canvas.restore()
            if (selected) {
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = dp(2.5f)
                paint.color = 0xFFFF7A1A.toInt()
                canvas.drawRoundRect(rect, dp(8f), dp(8f), paint)
                paint.style = Paint.Style.FILL
                for (side in 0..1) { val hx = if (side == 0) rect.left else rect.right
                    canvas.drawRoundRect(
                        RectF(
                            hx - dp(5f), rect.centerY() - dp(12f),
                            hx + dp(5f), rect.centerY() + dp(12f)
                        ),
                        dp(4f), dp(4f), paint
                    )
                }
            }
        }
    }

    private fun drawAudioLanes(canvas: Canvas, p: StudioProject) {
        val rows = audioRowMap(p)
        if (expandedGroup != "audio") {
            paint.color = 0xFF191922.toInt()
            paint.style = Paint.Style.FILL
            canvas.drawRoundRect(
                RectF(dp(4f), audioTop(), drawW - dp(4f),
                    audioTop() + thinH), dp(6f), dp(6f), paint
            )
        }
        for (r in 0 until if (expandedGroup == "audio") {
            audioRows()
        } else 0) {
            val top = audioTop() + r * (audioH + rowGap)
            paint.color = 0xFF191922.toInt()
            canvas.drawRoundRect(
                RectF(dp(4f), top, drawW - dp(4f), top + audioH), dp(8f), dp(8f), paint
            )
            if (p.audioClips.isEmpty() && r == 0) {
                smallPaint.textAlign = Paint.Align.RIGHT
                canvas.drawText(
                    "موسيقى / تعليق صوتي — اضغط + لإضافة", hintRightX(),
                    top + audioH / 2 + dp(4f), smallPaint
                )
            }
        }
        for (clip in p.audioClips) {
            val row = rows[clip.id] ?: 0
            val top = if (expandedGroup == "audio") {
                audioTop() + row * (audioH + rowGap)
            } else audioTop()
            drawAudioBlock(canvas, clip, top)
        }
    }

    private fun drawAudioBlock(canvas: Canvas, clip: AudioClip, top: Float) {
        val blockH = if (expandedGroup == "audio") audioH else thinH
        val inset = if (expandedGroup == "audio") dp(3f) else dp(2f)
        val rect = RectF(
            xFor(clip.startMs), top + inset,
            xFor(clip.endMs), top + blockH - inset
        )
        if (rect.right < 0 || rect.left > drawW) return
        val selected = selectedKind == "audio" && selectedId == clip.id
        paint.style = Paint.Style.FILL
        paint.color = when {
            clip.muted -> 0xFF4A4A52.toInt()
            clip.isVoice && selected -> 0xFF9A5B13.toInt()
            clip.isVoice -> 0xFF7A4710.toInt()
            selected -> 0xFF2E7D5B.toInt()
            else -> 0xFF245C44.toInt()
        }
        canvas.drawRoundRect(rect, dp(8f), dp(8f), paint)

        canvas.save()
        canvas.clipRect(rect)
        // موجة حقيقية (قمم المصدر مقصوصة على نطاق الكتلة)
        val peaks = audioWaveforms[clip.id]
        if (peaks != null && peaks.isNotEmpty() && clip.sourceDurationMs > 0) {
            paint.color = 0x99FFFFFF.toInt()
            val midY = rect.centerY() + dp(6f)
            val maxAmp = (rect.height() / 2f) - dp(12f)
            val step = dp(3f)
            var x = max(rect.left + dp(2f), 0f)
            while (x < min(rect.right - dp(2f), drawW.toFloat())) {
                val offset = msFor(x) - clip.startMs
                val srcMs = clip.trimStartMs + offset
                val idx = (srcMs.toFloat() / clip.sourceDurationMs * peaks.size)
                    .toInt().coerceIn(0, peaks.lastIndex)
                val amp = max(dp(1f), peaks[idx] * maxAmp)
                canvas.drawRect(x, midY - amp, x + dp(1.6f), midY + amp, paint)
                x += step
            }
        }
        // تظليل التلاشي
        paint.color = 0x55000000
        if (clip.fadeInMs > 0) {
            val fx = xFor(clip.startMs + clip.fadeInMs)
            val path = tmpPath.apply { reset()
                moveTo(rect.left, rect.top); lineTo(fx, rect.top); lineTo(rect.left, rect.bottom)
                close()
            }
            canvas.drawPath(path, paint)
        }
        if (clip.fadeOutMs > 0) {
            val fx = xFor(clip.endMs - clip.fadeOutMs)
            val path = tmpPath.apply { reset()
                moveTo(rect.right, rect.top); lineTo(fx, rect.top); lineTo(rect.right, rect.bottom)
                close()
            }
            canvas.drawPath(path, paint)
        }
        // خط مستوى الكي فريم ونقاطه
        if (clip.keyframes.isNotEmpty()) {
            paint.color = 0xFFFFC24D.toInt()
            paint.strokeWidth = dp(2f)
            paint.style = Paint.Style.STROKE
            val path = tmpPath.apply { reset() }
            val steps = 40
            for (i in 0..steps) {
                val offset = clip.durationMs * i / steps
                val vol = AudioMath.keyframeVolume(clip.keyframes, offset, clip.volume)
                val x = xFor(clip.startMs + offset)
                val y = volumeY(rect, vol)
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            canvas.drawPath(path, paint)
            paint.style = Paint.Style.FILL
            for (kf in clip.keyframes) {
                val cx = xFor(clip.startMs + kf.offsetMs)
                val cy = volumeY(rect, kf.volume)
                val r = if (selected) dp(7f) else dp(5f)
                val diamond = tmpPath.apply { reset()
                    moveTo(cx, cy - r); lineTo(cx + r, cy); lineTo(cx, cy + r); lineTo(cx - r, cy)
                    close()
                }
                paint.color = 0xFFFFC24D.toInt()
                canvas.drawPath(diamond, paint)
                paint.color = 0xFF121218.toInt()
                canvas.drawCircle(cx, cy, dp(2f), paint)
            }
        }
        // بيتات
        paint.color = 0xFFFFC24D.toInt()
        for (beat in clip.beatsMs) {
            val x = xFor(clip.startMs + beat)
            canvas.drawRect(x - dp(1f), rect.top, x + dp(1f), rect.top + dp(9f), paint)
        }
        // الاسم والمدة
        textPaint.textAlign = Paint.Align.LEFT
        val label = (if (clip.locked) "🔒 " else "") +
            (if (clip.isVoice) "🎙 " else "") + clip.name +
            "  " + AudioMath.formatTime(clip.durationMs) +
            if (clip.muted) "  (مكتوم)" else ""
        canvas.drawText(label, rect.left + dp(8f), rect.top + dp(15f), textPaint)
        canvas.restore()

        if (selected) {
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = dp(2.5f)
            paint.color = 0xFFFF7A1A.toInt()
            canvas.drawRoundRect(rect, dp(8f), dp(8f), paint)
            // مقابض قص
            paint.style = Paint.Style.FILL
            for (side in 0..1) { val hx = if (side == 0) rect.left else rect.right
                canvas.drawRoundRect(
                    RectF(hx - dp(5f), rect.centerY() - dp(14f), hx + dp(5f), rect.centerY() + dp(14f)),
                    dp(4f), dp(4f), paint
                )
            }
            paint.style = Paint.Style.FILL
        }
    }

    private fun volumeY(rect: RectF, volume: Float): Float {
        // 0 أسفل الكتلة، 2 أعلاها
        val usable = rect.height() - dp(16f)
        return rect.bottom - dp(6f) - (volume.coerceIn(0f, 2f) / 2f) * usable
    }

    private fun volumeForY(rect: RectF, y: Float): Float {
        val usable = rect.height() - dp(16f)
        return (((rect.bottom - dp(6f) - y) / usable) * 2f).coerceIn(0f, 2f)
    }

    private fun mainClipRect(p: StudioProject, clip: VideoClip): RectF? {
        val index = p.clips.indexOfFirst { it.id == clip.id }
        if (index < 0) return null
        val top = mainTop()
        val start = p.clipStartMs(index)
        return RectF(
            xFor(start), top + dp(3f),
            xFor(start + clip.durationMs), top + mainH - dp(3f)
        )
    }

    private fun drawMainLane(canvas: Canvas, p: StudioProject) {
        val top = mainTop()
        paint.color = 0xFF191922.toInt()
        paint.style = Paint.Style.FILL
        canvas.drawRoundRect(
            RectF(dp(4f), top, drawW - dp(4f), top + mainH), dp(8f), dp(8f), paint
        )
        if (p.clips.isEmpty()) {
            smallPaint.textAlign = Paint.Align.RIGHT
            canvas.drawText(
                "مقاطع — اضغط + لإضافة فيديو أو صورة", hintRightX(),
                top + mainH / 2 + dp(4f), smallPaint
            )
            return
        }
        val starts = TransitionMath.clipStartsMs(p)
        val eff = TransitionMath.effectiveDurations(p)
        var selectedRect: RectF? = null
        var selectedClip: VideoClip? = null
        p.clips.forEachIndexed { clipIndex, clip ->
            // بداية مع خصم تداخل الانتقال السابق: المقاطع تتداخل
            // بصرياً بمقدار مدة الانتقال (نموذج التداخل 1.8)
            val clipStart = starts[clipIndex]
            val rect = RectF(
                xFor(clipStart), top + dp(3f),
                xFor(clipStart + clip.durationMs), top + mainH - dp(3f)
            )
            if (rect.right < 0 || rect.left > drawW) return@forEachIndexed
            val selected = selectedKind == "main" && selectedId == clip.id
            paint.style = Paint.Style.FILL
            paint.color = when {
                ClipMath.isFreeze(clip) -> 0xFF2C3E55.toInt()
                clip.isImage -> 0xFF3A3550.toInt()
                selected -> 0xFF4A4038.toInt()
                else -> 0xFF33333F.toInt()
            }
            canvas.drawRoundRect(rect, dp(8f), dp(8f), paint)
            canvas.save()
            canvas.clipRect(rect)
            // صور مصغرة بحسب موضع المصدر الفعلي (قص/سرعة/عكس)
            val thumbs = clipThumbnails[clip.id].orEmpty()
            if (thumbs.isNotEmpty()) {
                val thumbH = rect.height() - dp(20f)
                // قص الحلقة على المرئي: مقطع طويل جزئياً على الشاشة
                // كان يرسم صوره المصغرة بعرضه الكلي خارج الشاشة
                var x = max(rect.left, 0f)
                while (x < min(rect.right, drawW.toFloat())) {
                    val offset = (msFor(x) - clipStart).coerceIn(0L, clip.durationMs)
                    val frac = when {
                        clip.isImage || ClipMath.isFreeze(clip) -> 0.0
                        else -> {
                            val len = ClipMath.sourceLenMs(clip).toDouble()
                            if (len <= 0.0) 0.0 else {
                                val src = ClipMath.sourceTimeAt(clip, offset)
                                (src - clip.trimStartMs) / len
                            }
                        }
                    }
                    val bmp = thumbs[(frac * thumbs.size).toInt()
                        .coerceIn(0, thumbs.lastIndex)]
                    val thumbW = max(dp(18f), thumbH * bmp.width / max(1, bmp.height))
                    canvas.drawBitmap(
                        bmp, null,
                        RectF(x, rect.top, x + thumbW, rect.top + thumbH), paint
                    )
                    x += thumbW
                }
            }
            // موجة صوت المقطع أسفله بحسب موضع المصدر
            val peaks = clipWaveforms[clip.id]
            if (peaks != null && peaks.isNotEmpty() && !clip.isImage &&
                !ClipMath.isFreeze(clip)
            ) {
                paint.color = if (clip.muted || !clip.hasAudio) {
                    0x664A4A58
                } else 0xAAFFB26B.toInt()
                val baseY = rect.bottom - dp(3f)
                val len = ClipMath.sourceLenMs(clip).toDouble()
                var x = max(rect.left + dp(2f), 0f)
                while (x < min(rect.right - dp(2f), drawW.toFloat())) {
                    val offset = (msFor(x) - clipStart).coerceIn(0L, clip.durationMs)
                    val src = ClipMath.sourceTimeAt(clip, offset)
                    val frac = if (len <= 0.0 || clip.sourceDurationMs <= 0L) 0.0
                        else src.toDouble() / clip.sourceDurationMs
                    val idx = (frac * peaks.size).toInt()
                        .coerceIn(0, peaks.lastIndex)
                    val amp = max(dp(1f), peaks[idx] * dp(14f))
                    canvas.drawRect(x, baseY - amp, x + dp(1.6f), baseY, paint)
                    x += dp(3f)
                }
            }
            // خط منحنى السرعة أسفل المقطع
            if (ClipMath.hasCurve(clip)) {
                paint.color = 0xFFFFC24D.toInt()
                paint.strokeWidth = dp(2f)
                paint.style = Paint.Style.STROKE
                val path = tmpPath.apply { reset() }
                val steps = 32
                for (i in 0..steps) {
                    val u = i.toDouble() / steps
                    val speed = ClipMath.speedAtU(clip, u)
                    val x = rect.left + (rect.width() * u).toFloat()
                    val y = rect.bottom - dp(4f) -
                        ((speed - 0.1f) / 4.9f).coerceIn(0f, 1f) * dp(16f)
                    if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                canvas.drawPath(path, paint)
                paint.style = Paint.Style.FILL
            }
            // الاسم والمدة وشارات الحالة
            textPaint.textAlign = Paint.Align.LEFT
            paint.color = 0x66000000
            canvas.drawRect(rect.left, rect.top, rect.right, rect.top + dp(20f), paint)
            val badges = buildString {
                if (clip.locked) append("🔒 ")
                if (clip.isImage) append("صورة • ")
                if (ClipMath.isFreeze(clip)) append("تجميد • ")
                if (clip.reversed) append("عكس • ")
                if (ClipMath.hasCurve(clip)) append("منحنى سرعة • ")
                else if (!clip.isImage && !ClipMath.isFreeze(clip) &&
                    kotlin.math.abs(clip.speed - 1f) > 0.01f
                ) append(ClipMath.formatSpeed(clip.speed) + " • ")
                if (!ColorMath.isIdentity(clip.color)) {
                    val preset = ColorMath.presetById(clip.color?.presetId)
                    val label = if (preset.id != "none" &&
                        (clip.color?.presetStrength ?: 0f) > 0.01f
                    ) preset.name else "ألوان"
                    append("🎨$label • ")
                }
                if (clip.muted) append("مكتوم • ")
                else if (!clip.hasAudio && !clip.isImage &&
                    !ClipMath.isFreeze(clip)
                ) append("بلا صوت • ")
                if (eff.getOrElse(clipIndex) { 0L } > 0L) {
                    append("⇄ انتقال • ")
                }
                if (EnhanceMath.isActive(clip)) {
                    append("✦تحسين • ")
                }
                if (MotionMath.isActive(clip)) {
                    val mo = clip.motion
                    if (mo != null &&
                        MotionMath.cameraById(mo.camera).id != "none" &&
                        mo.cameraStrength > 0.001f
                    ) {
                        append(
                            "🎥" + MotionMath.cameraById(mo.camera).name +
                                " • "
                        )
                    }
                    if (mo != null &&
                        MotionMath.effectById(mo.effect).id != "none" &&
                        mo.effectStrength > 0.001f
                    ) {
                        append(
                            "✨" + MotionMath.effectById(mo.effect).name +
                                " • "
                        )
                    }
                    val kfCount = mo?.keyframes?.size ?: 0
                    if (kfCount > 0) append("◆$kfCount • ")
                }
            }
            canvas.drawText(
                badges + clip.name + "  " + AudioMath.formatTime(clip.durationMs),
                rect.left + dp(8f), rect.top + dp(15f), textPaint
            )
            canvas.restore()
            if (selected) {
                selectedRect = RectF(rect)
                selectedClip = clip
            }
        }
        // إطار التحديد ومقابض القص بعد كل المقاطع: مقبض يمين
        // الصادرة داخل منطقة التداخل كان يُرسم ثم يغطيه المقطع
        // التالي المرسوم بعده فيختفي المقبض الذي يُسحب
        val selRect = selectedRect
        val selClip = selectedClip
        if (selRect != null && selClip != null) {
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = dp(2.5f)
            paint.color = 0xFFFF7A1A.toInt()
            canvas.drawRoundRect(selRect, dp(8f), dp(8f), paint)
            paint.style = Paint.Style.FILL
            if (!selClip.locked) {
                for (hx in listOf(selRect.left, selRect.right)) {
                    canvas.drawRoundRect(
                        RectF(
                            hx - dp(6f), selRect.centerY() - dp(16f),
                            hx + dp(6f), selRect.centerY() + dp(16f)
                        ),
                        dp(4f), dp(4f), paint
                    )
                }
            }
        }
    }

    /** علامات كي فريم المقاطع ◆ (المحدد أكبر وقابلة للسحب). */
    private fun drawClipKeyframes(canvas: Canvas, p: StudioProject) {
        val top = mainTop()
        val starts = TransitionMath.clipStartsMs(p)
        p.clips.forEachIndexed { clipIndex, clip ->
            val kfs = clip.motion?.keyframes ?: return@forEachIndexed
            if (kfs.isEmpty()) return@forEachIndexed
            val selected = selectedKind == "main" &&
                selectedId == clip.id
            val cy = top + mainH / 2
            for (kf in kfs) {
                val cx = xFor(starts[clipIndex] + kf.offsetMs)
                if (cx < -dp(20f) || cx > drawW + dp(20f)) continue
                val r = if (selected) dp(7f) else dp(5f)
                val path = android.graphics.Path().apply {
                    moveTo(cx, cy - r)
                    lineTo(cx + r, cy)
                    lineTo(cx, cy + r)
                    lineTo(cx - r, cy)
                    close()
                }
                paint.style = Paint.Style.FILL
                paint.color = if (selected) {
                    0xFFFFC24D.toInt()
                } else 0xAAFFC24D.toInt()
                canvas.drawPath(path, paint)
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = dp(1.5f)
                paint.color = 0xFF121218.toInt()
                canvas.drawPath(path, paint)
                paint.style = Paint.Style.FILL
            }
        }
    }

    /** علامات الانتقال بين كل مقطعين فوق المسار الرئيسي. */
    private fun drawTransitionMarkers(canvas: Canvas, p: StudioProject) {
        if (p.clips.size < 2) return
        val top = mainTop()
        val centerY = top + mainH / 2
        val eff = TransitionMath.effectiveDurations(p)
        val starts = TransitionMath.clipStartsMs(p)
        for (i in 0 until p.clips.lastIndex) {
            val d = eff.getOrElse(i) { 0L }
            val startNext = starts[i + 1]
            if (d > 0L) {
                // تظليل منطقة التداخل نفسها
                paint.style = Paint.Style.FILL
                paint.color = 0x33FF7A1A
                canvas.drawRect(
                    xFor(startNext), top + dp(3f),
                    xFor(startNext + d), top + mainH - dp(3f), paint
                )
            }
            val cx = xFor(startNext + d / 2)
            if (cx < -dp(30f) || cx > drawW + dp(30f)) continue
            val selected = selectedKind == "transition" &&
                selectedId == p.clips[i].id
            val hasTransition = p.clips[i].transitionAfter != null
            val radius = if (hasTransition) dp(14f) else dp(11f)
            paint.style = Paint.Style.FILL
            // انتقال موجود لكن فعّالته صفر (مقصوص بجيرانه) لا
            // يبدو كـ«بلا انتقال»: برتقالي باهت وعلامة ⇄
            paint.color = when {
                d > 0L -> StudioUi.ORANGE
                hasTransition -> 0xFF8A5A30.toInt()
                else -> 0xFF3A3A48.toInt()
            }
            canvas.drawCircle(cx, centerY, radius, paint)
            if (selected) {
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = dp(2.5f)
                paint.color = Color.WHITE
                canvas.drawCircle(cx, centerY, radius + dp(2f), paint)
                paint.style = Paint.Style.FILL
            }
            textPaint.textAlign = Paint.Align.CENTER
            textPaint.color = Color.WHITE
            canvas.drawText(
                if (hasTransition) "⇄" else "+",
                cx, centerY + dp(4f), textPaint
            )
            textPaint.color = Color.WHITE
        }
    }

    /** حدّ الانتقال عند نقطة لمس أو -1. */
    private fun transitionMarkerAt(x: Float, y: Float, p: StudioProject): Int {
        if (p.clips.size < 2) return -1
        val centerY = mainTop() + mainH / 2
        if (kotlin.math.abs(y - centerY) > dp(22f)) return -1
        val eff = TransitionMath.effectiveDurations(p)
        val starts = TransitionMath.clipStartsMs(p)
        var best = -1
        var bestDist = dp(16f)
        for (i in 0 until p.clips.lastIndex) {
            val d = eff.getOrElse(i) { 0L }
            val cx = xFor(starts[i + 1] + d / 2)
            val dist = kotlin.math.abs(x - cx)
            if (dist < bestDist) {
                bestDist = dist
                best = i
            }
        }
        return best
    }

    private fun drawPlayhead(canvas: Canvas) {
        val x = centerX()
        paint.color = 0xFFFF7A1A.toInt()
        paint.strokeWidth = dp(3f)
        canvas.drawLine(x, 0f, x, height.toFloat(), paint)
        val handle = android.graphics.Path().apply {
            moveTo(x - dp(11f), 0f); lineTo(x + dp(11f), 0f)
            lineTo(x, dp(16f)); close()
        }
        canvas.drawPath(handle, paint)
    }

    // ---------- اللمس ----------
    private enum class DragMode { NONE, SCROLL, SCRUB, MOVE_AUDIO, TRIM_LEFT, TRIM_RIGHT, KEYFRAME, MOVE_TEXT, TRIM_TEXT_LEFT, TRIM_TEXT_RIGHT, TEXT_KEYFRAME,
        MOVE_OVERLAY, TRIM_OVERLAY_LEFT, TRIM_OVERLAY_RIGHT, OVERLAY_KEYFRAME,
        MOVE_SUBTITLE, TRIM_SUBTITLE_LEFT, TRIM_SUBTITLE_RIGHT,
        TRIM_CLIP_LEFT, TRIM_CLIP_RIGHT, MOVE_CLIP, CLIP_KEYFRAME }
    private var dragMode = DragMode.NONE
    private var dragging = false
    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    // بداية تنقّل الشريط: الهدف الخام من الإزاحة التراكمية
    // منذ اللمس، لا من خطوات مقنّطة يعيد التمركز محوها
    private var scrubStartX = 0f
    private var scrubStartMs = 0L
    private var dragClipId: String? = null
    private var dragKeyframeIndex = -1
    private var dragStartOffsetMs = 0L
    private var dragClipStartMs = 0L
    private var dragClipDurationMs = 0L
    private var dragTransactionStarted = false
    private var scrubActive = false

    private fun endScrubIfActive() {
        if (!scrubActive) return
        scrubActive = false
        listener?.onScrubEnd()
    }
    private var moved = false
    private val dragModes = listOf(
        DragMode.MOVE_AUDIO, DragMode.TRIM_LEFT, DragMode.TRIM_RIGHT, DragMode.KEYFRAME,
        DragMode.MOVE_TEXT, DragMode.TRIM_TEXT_LEFT, DragMode.TRIM_TEXT_RIGHT,
        DragMode.TEXT_KEYFRAME, DragMode.MOVE_OVERLAY,
        DragMode.TRIM_OVERLAY_LEFT, DragMode.TRIM_OVERLAY_RIGHT,
        DragMode.OVERLAY_KEYFRAME, DragMode.MOVE_SUBTITLE,
        DragMode.TRIM_SUBTITLE_LEFT, DragMode.TRIM_SUBTITLE_RIGHT,
        DragMode.TRIM_CLIP_LEFT, DragMode.TRIM_CLIP_RIGHT,
        DragMode.MOVE_CLIP, DragMode.CLIP_KEYFRAME
    )

    private val scaleDetector = ScaleGestureDetector(
        context,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                // قرص حول رأس التشغيل الثابت بالمنتصف
                pxPerMs = (pxPerMs * detector.scaleFactor)
                    .coerceIn(0.002f, 0.6f)
                centerOnPlayhead()
                invalidate()
                return true
            }
        }
    )

    private fun audioBlockRect(clip: AudioClip): RectF {
        val p = project!!
        if (expandedGroup != "audio") {
            val top = audioTop()
            return RectF(
                xFor(clip.startMs), top + dp(2f),
                xFor(clip.endMs), top + thinH - dp(2f)
            )
        }
        val row = audioRowMap(p)[clip.id] ?: 0
        val top = audioTop() + row * (audioH + rowGap)
        return RectF(xFor(clip.startMs), top + dp(3f), xFor(clip.endMs), top + audioH - dp(3f))
    }

    private fun snapThresholdMs(): Long =
        minOf(300L, (dp(10f) / pxPerMs).toLong())

    /**
     * مغنطة تنقّل الشريط: حدود المقاطع والبداية/النهاية فقط.
     * كانت تشمل رأس التشغيل (يتحرك مع كل بحث فيلصق السحب به)
     * والبيتات وحواف كل الكتل فصار السحب البطيء عالقاً/قافزاً.
     */
    private fun snapScrub(ms: Long): Long {
        val p = project ?: return ms
        val points = mutableListOf(0L, p.mainDurationMs)
        val starts = TransitionMath.clipStartsMs(p)
        p.clips.forEachIndexed { index, clip ->
            points += starts[index]
            points += starts[index] + clip.durationMs
        }
        return StudioNav.snapTarget(ms, points, snapThresholdMs())
    }

    private fun snap(ms: Long, excludeId: String? = null): Long {
        val p = project ?: return ms
        // سقف زمني للمغنطة: عند تصغير شديد كانت 10dp تساوي ثوانٍ كاملة
        // فتستحيل الدقة، ونقاط الكتلة المسحوبة نفسها كانت تلصقها بمكانها.
        // أقرب نقطة تُحسب مروراً واحداً بلا قائمة: مع ألف سطر
        // ترجمة كانت قائمة بألفي نقطة تُبنى مع كل حدث حركة سحب
        val threshold = snapThresholdMs()
        var best = ms
        var bestDist = Long.MAX_VALUE
        fun consider(point: Long) {
            val dist = abs(point - ms)
            if (dist < bestDist) {
                bestDist = dist
                best = point
            }
        }
        consider(0L); consider(p.mainDurationMs); consider(playheadMs)
        val starts = TransitionMath.clipStartsMs(p)
        p.clips.forEachIndexed { index, clip ->
            if (clip.id != excludeId) {
                consider(starts[index])
                consider(starts[index] + clip.durationMs)
            }
        }
        p.audioClips.forEach { clip ->
            if (clip.id == excludeId) return@forEach
            consider(clip.startMs); consider(clip.endMs)
            clip.beatsMs.forEach { consider(clip.startMs + it) }
        }
        p.textItems.forEach { item ->
            if (item.id == excludeId) return@forEach
            consider(item.startMs); consider(item.endMs)
        }
        p.overlayItems.forEach { item ->
            if (item.id == excludeId) return@forEach
            consider(item.startMs); consider(item.endMs)
        }
        p.subtitleCues.forEach { cue ->
            if (cue.id == excludeId) return@forEach
            consider(cue.startMs); consider(cue.endMs)
        }
        return if (bestDist <= threshold) best else ms
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_POINTER_UP) {
            // إصبع رُفع وبقي آخر (نهاية قرص غالباً): event.x
            // قد يكون للرافع، والسحب التالي يقرأ إحداثي الباقي
            // كإصبع أول. أعد تأسيس أصل السحب على الباقي ورأس
            // التشغيل الحالي وإلا قفز التنقّل بدلتا الإصبعين
            val lifted = event.actionIndex
            for (i in 0 until event.pointerCount) {
                if (i == lifted) continue
                scrubStartX = event.getX(i)
                scrubStartMs = playheadMs
                downX = event.getX(i); downY = event.getY(i)
                lastX = event.getX(i)
                break
            }
        }
        scaleDetector.onTouchEvent(event)
        if (scaleDetector.isInProgress) {
            // قرص أثناء سحب: إنهاء معاملة التراجع/إعادة التحميل،
            // وإلا بقيت مفتوحة ودمجت التعديل التالي في نفس اللقطة
            if (dragTransactionStarted) {
                dragTransactionStarted = false
                listener?.onDragEnd()
            }
            endScrubIfActive()
            dragMode = DragMode.NONE
            moved = true
            return true
        }
        val p = project ?: return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                downX = event.x; downY = event.y; lastX = event.x
                scrubStartX = event.x; scrubStartMs = playheadMs
                moved = false; dragging = true
                dragMode = hitTest(event.x, event.y, p)
                // لا بحث فوري عند اللمس: السحب يمرّر الشريط
                // تحت الرأس الثابت، والنقر يبحث عند الإفلات
                val dragIndex = p.clips.indexOfFirst { it.id == dragClipId }
                if (dragIndex >= 0) {
                    dragClipStartMs = p.clipStartMs(dragIndex)
                    dragClipDurationMs = p.clips[dragIndex].durationMs
                }
            }
            MotionEvent.ACTION_MOVE -> {
                if (abs(event.x - downX) > dp(6f) || abs(event.y - downY) > dp(6f)) {
                    if (!moved) {
                        moved = true
                        if (dragMode in dragModes) {
                            dragTransactionStarted = true
                            listener?.onDragStart()
                        } else {
                            // أساس الزمن رأس التشغيل الحالي عند
                            // تجاوز العتبة لا عند اللمس: التشغيل
                            // قد يتقدم أثناء تردد الإصبع تحتها،
                            // وخط اللمس كان يعيد البحث للخلف
                            // بقدر ما تقدم. أما أصل الإزاحة فمن
                            // اللمس (downX) حتى لا تُبتلع حركة
                            // العتبة نفسها من أول بحث (ج3)؛
                            // إعادة تأسيس رفع الإصبع بعد قرص
                            // تبقى كما هي أعلاه
                            scrubStartX = downX
                            scrubStartMs = playheadMs
                            // 7.2.3: الساعة تقف أثناء التنقّل
                            scrubActive = true
                            listener?.onScrubStart()
                        }
                    }
                }
                if (!moved) return true
                // سحب بدأ فوق علامة انتقال (NONE) أو كتلة مقفلة:
                // كان منطقة ميتة لا تنقّل ولا تحرير. يتحول لتنقّل
                // زمني، والنقر بلا حركة يبقى يفتح/يحدّد كما كان
                if (dragMode == DragMode.NONE) dragMode = DragMode.SCRUB
                // بعد قرص انتهى scrub وبقي إصبع يتنقّل: أعد بدءه
                if (dragMode == DragMode.SCRUB && !scrubActive) {
                    scrubActive = true
                    listener?.onScrubStart()
                }
                when (dragMode) {
                    DragMode.SCROLL, DragMode.SCRUB -> {
                        // سحب الشريط نفسه: المحتوى يتبع الإصبع
                        // والزمن تحت الرأس الثابت بالمنتصف هو
                        // موضع التشغيل الجديد
                        // هدف خام تراكمي منذ اللمس: خطوات أصغر من
                        // نصف قطر المغنطة كانت تقنّط عودةً للحدّ
                        // وإعادة التمركز تمحوها فيعلق السحب البطيء.
                        // المغنطة للمعروض فقط، والخام لا يُستبدل.
                        val raw = StudioNav.contentDragTargetMs(
                            scrubStartMs, event.x - scrubStartX,
                            pxPerMs, p.durationMs
                        )
                        val target = snapScrub(raw)
                        listener?.onSeek(target)
                        playheadMs = target
                        centerOnPlayhead()
                        invalidate()
                    }
                    DragMode.MOVE_AUDIO -> {
                        val id = dragClipId ?: return true
                        val clip = p.audioById(id) ?: return true
                        if (!clip.locked) {
                            val newStart = snap(max(0L, msFor(event.x) - dragStartOffsetMs), excludeId = id)
                            listener?.onAudioMove(id, newStart)
                        } else {
                            listener?.onSeek(snapScrub(msFor(centerX())))
                        }
                    }
                    DragMode.TRIM_LEFT -> {
                        val id = dragClipId ?: return true
                        val clip = p.audioById(id) ?: return true
                        listener?.onAudioTrim(id, snap(msFor(event.x), excludeId = id), clip.endMs)
                    }
                    DragMode.TRIM_RIGHT -> {
                        val id = dragClipId ?: return true
                        val clip = p.audioById(id) ?: return true
                        listener?.onAudioTrim(id, clip.startMs, snap(msForTrim(event.x), excludeId = id))
                    }
                    DragMode.KEYFRAME -> {
                        val id = dragClipId ?: return true
                        val clip = p.audioById(id) ?: return true
                        val rect = audioBlockRect(clip)
                        val offset = TextOps.clampKeyframeOffset(
                            clip.keyframes.map { it.offsetMs }, dragKeyframeIndex,
                            msFor(event.x) - clip.startMs, clip.durationMs
                        )
                        listener?.onKeyframeMove(
                            id, dragKeyframeIndex, offset, volumeForY(rect, event.y)
                        )
                    }
                    DragMode.MOVE_TEXT -> {
                        val id = dragClipId ?: return true
                        val item = p.textById(id) ?: return true
                        if (!item.locked) {
                            val newStart = snap(max(0L, msFor(event.x) - dragStartOffsetMs), excludeId = id)
                            listener?.onTextMove(id, newStart)
                        } else {
                            listener?.onSeek(snapScrub(msFor(centerX())))
                        }
                    }
                    DragMode.TRIM_TEXT_LEFT -> {
                        val id = dragClipId ?: return true
                        val item = p.textById(id) ?: return true
                        listener?.onTextTrim(id, snap(msFor(event.x), excludeId = id), item.endMs)
                    }
                    DragMode.TRIM_TEXT_RIGHT -> {
                        val id = dragClipId ?: return true
                        val item = p.textById(id) ?: return true
                        listener?.onTextTrim(id, item.startMs, snap(msForTrim(event.x), excludeId = id))
                    }
                    DragMode.TEXT_KEYFRAME -> {
                        val id = dragClipId ?: return true
                        val item = p.textById(id) ?: return true
                        val offset = TextOps.clampKeyframeOffset(
                            item.keyframes.map { it.offsetMs }, dragKeyframeIndex,
                            msFor(event.x) - item.startMs, item.durationMs
                        )
                        listener?.onTextKeyframeMove(id, dragKeyframeIndex, offset)
                    }
                    DragMode.MOVE_OVERLAY -> {
                        val id = dragClipId ?: return true
                        val item = p.overlayById(id) ?: return true
                        if (!item.locked) {
                            val newStart = snap(max(0L, msFor(event.x) - dragStartOffsetMs), excludeId = id)
                            listener?.onOverlayMove(id, newStart)
                        } else {
                            listener?.onSeek(snapScrub(msFor(centerX())))
                        }
                    }
                    DragMode.TRIM_OVERLAY_LEFT -> {
                        val id = dragClipId ?: return true
                        val item = p.overlayById(id) ?: return true
                        listener?.onOverlayTrim(id, snap(msFor(event.x), excludeId = id), item.endMs)
                    }
                    DragMode.TRIM_OVERLAY_RIGHT -> {
                        val id = dragClipId ?: return true
                        val item = p.overlayById(id) ?: return true
                        listener?.onOverlayTrim(id, item.startMs, snap(msForTrim(event.x), excludeId = id))
                    }
                    DragMode.OVERLAY_KEYFRAME -> {
                        val id = dragClipId ?: return true
                        val item = p.overlayById(id) ?: return true
                        val offset = TextOps.clampKeyframeOffset(
                            item.keyframes.map { it.offsetMs }, dragKeyframeIndex,
                            msFor(event.x) - item.startMs, item.durationMs
                        )
                        listener?.onOverlayKeyframeMove(id, dragKeyframeIndex, offset)
                    }
                    DragMode.MOVE_SUBTITLE -> {
                        val id = dragClipId ?: return true
                        val cue = p.subtitleById(id) ?: return true
                        if (!cue.locked) {
                            val newStart = snap(
                                max(0L, msFor(event.x) - dragStartOffsetMs),
                                excludeId = id
                            )
                            listener?.onSubtitleMove(id, newStart)
                        } else {
                            listener?.onSeek(snapScrub(msFor(centerX())))
                        }
                    }
                    DragMode.TRIM_SUBTITLE_LEFT -> {
                        val id = dragClipId ?: return true
                        val cue = p.subtitleById(id) ?: return true
                        listener?.onSubtitleTrim(
                            id, snap(msFor(event.x), excludeId = id),
                            cue.endMs
                        )
                    }
                    DragMode.TRIM_SUBTITLE_RIGHT -> {
                        val id = dragClipId ?: return true
                        val cue = p.subtitleById(id) ?: return true
                        listener?.onSubtitleTrim(
                            id, cue.startMs,
                            snap(msForTrim(event.x), excludeId = id)
                        )
                    }
                    DragMode.TRIM_CLIP_LEFT -> {
                        val id = dragClipId ?: return true
                        // مدة مطلقة من بداية الإيماءة: بداية المقطع لا
                        // تتحرك عند قص يساره فدلتا من البداية الحالية
                        // كانت تتكرر مع كل حركة وتأكل المقطع
                        val target = snap(msFor(event.x), excludeId = id)
                        val desired = dragClipDurationMs -
                            (target - dragClipStartMs)
                        listener?.onClipTrim(id, true, desired)
                    }
                    DragMode.TRIM_CLIP_RIGHT -> {
                        val id = dragClipId ?: return true
                        val target = snap(msForTrim(event.x), excludeId = id)
                        listener?.onClipTrim(
                            id, false, target - dragClipStartMs
                        )
                    }
                    DragMode.CLIP_KEYFRAME -> {
                        val id = dragClipId ?: return true
                        val clip = p.clipById(id) ?: return true
                        val clipIndex = p.clips.indexOfFirst {
                            it.id == id
                        }
                        if (clipIndex < 0) return true
                        val offset = TextOps.clampKeyframeOffset(
                            clip.motion?.keyframes?.map { it.offsetMs }
                                ?: emptyList(),
                            dragKeyframeIndex,
                            msFor(event.x) - p.clipStartMs(clipIndex),
                            clip.durationMs
                        )
                        listener?.onClipKeyframeMove(
                            id, dragKeyframeIndex, offset
                        )
                    }
                    DragMode.MOVE_CLIP -> {
                        val id = dragClipId ?: return true
                        val clip = p.clipById(id) ?: return true
                        if (!clip.locked) {
                            // موضع الإدراج بحسب تجاوز منتصفات المقاطع الأخرى
                            val pointerMs = msFor(event.x)
                            var target = 0
                            val starts = TransitionMath.clipStartsMs(p)
                            p.clips.forEachIndexed { otherIndex, other ->
                                if (other.id == id) return@forEachIndexed
                                val mid = starts[otherIndex] +
                                    other.durationMs / 2
                                if (pointerMs > mid) target++
                            }
                            listener?.onClipMove(id, target)
                        }
                    }
                    DragMode.NONE -> { }
                }
                lastX = event.x
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                // بحث أخير فوري واستئناف عند الإفلات (7.2.3)
                endScrubIfActive()
                if (!moved && event.actionMasked == MotionEvent.ACTION_UP) {
                    handleTap(event.x, event.y, p)
                } else if (dragTransactionStarted) {
                    dragTransactionStarted = false
                    listener?.onDragEnd()
                }
                dragging = false
                dragMode = DragMode.NONE
                dragClipId = null
            }
        }
        return true
    }

    /**
     * كي فريم المقطع الرئيسي المحدد عند نقطة لمس: الأقرب
     * يفوز على مقبض قص عند الحافة (كالنص/التراكب).
     * يعيد وضع السحب أو null.
     */
    private fun clipKeyframeHit(
        x: Float, y: Float, p: StudioProject
    ): DragMode? {
        val sel = p.clipById(selectedId) ?: return null
        if (selectedKind != "main" || sel.locked) return null
        val kfs = sel.motion?.keyframes ?: return null
        if (kfs.isEmpty()) return null
        val rect = mainClipRect(p, sel) ?: return null
        val index = p.clips.indexOfFirst { it.id == sel.id }
        val start = p.clipStartMs(index)
        var bestIndex = -1
        var bestDist = Float.MAX_VALUE
        kfs.forEachIndexed { i, kf ->
            val cx = xFor(start + kf.offsetMs)
            val dx = x - cx
            val dy = y - rect.centerY()
            if (abs(dx) < dp(22f) && abs(dy) < dp(22f)) {
                val dist = dx * dx + dy * dy
                if (dist < bestDist) {
                    bestDist = dist
                    bestIndex = i
                }
            }
        }
        if (bestIndex < 0) return null
        // مقبض قص أقرب بوضوح يفوز حتى لا تُحجب الحافة
        if (y in rect.top..rect.bottom) {
            val trimDist = min(
                abs(x - rect.left), abs(x - rect.right)
            )
            if (trimDist < dp(22f) &&
                trimDist * trimDist < bestDist &&
                (x <= rect.left || x >= rect.right)
            ) return null
        }
        dragClipId = sel.id
        dragKeyframeIndex = bestIndex
        return DragMode.CLIP_KEYFRAME
    }

    private fun hitTest(x: Float, y: Float, p: StudioProject): DragMode {
        if (y < rulerH) return DragMode.SCRUB
        if (compactMainOnly) {
            // مسار رئيسي فقط: حواف قص المحدد وعلامة انتقال،
            // وبقية السحب تنقّل زمني
            val topY = mainTop()
            if (y in topY..topY + mainH) {
                clipKeyframeHit(x, y, p)?.let { return it }
                val sel = p.clipById(selectedId)
                if (selectedKind == "main" && sel != null && !sel.locked) {
                    val rect = mainClipRect(p, sel)
                    if (rect != null && y in rect.top..rect.bottom) {
                        val ld = abs(x - rect.left)
                        val rd = abs(x - rect.right)
                        if (ld < dp(22f) && ld <= rd) {
                            dragClipId = sel.id
                            return DragMode.TRIM_CLIP_LEFT
                        }
                        if (rd < dp(22f)) {
                            dragClipId = sel.id
                            return DragMode.TRIM_CLIP_RIGHT
                        }
                    }
                }
                if (transitionMarkerAt(x, y, p) >= 0) return DragMode.NONE
            }
            return DragMode.SCRUB
        }
        // كي فريم الكتلة المحددة أولاً
        val selected = p.audioById(selectedId)
        if (selectedKind == "audio" && selected != null && !selected.locked) {
            val rect = audioBlockRect(selected)
            selected.keyframes.forEachIndexed { index, kf ->
                val cx = xFor(selected.startMs + kf.offsetMs)
                val cy = volumeY(rect, kf.volume)
                if (abs(x - cx) < dp(22f) && abs(y - cy) < dp(22f)) {
                    dragClipId = selected.id
                    dragKeyframeIndex = index
                    return DragMode.KEYFRAME
                }
            }
            if (y in rect.top..rect.bottom) {
                if (abs(x - rect.left) < dp(20f)) {
                    dragClipId = selected.id; return DragMode.TRIM_LEFT
                }
                if (abs(x - rect.right) < dp(20f)) {
                    dragClipId = selected.id; return DragMode.TRIM_RIGHT
                }
            }
        }
        // كي فريم/حواف كتلة النص المحددة: الأقرب يفوز. كي فريم عند الحافة
        // تماماً كان يحجب مقبض القص كلياً (منطقة لمسه تغطي ارتفاع المسار)
        val selectedText = p.textById(selectedId)
        if (selectedKind == "text" && selectedText != null && !selectedText.locked) {
            val rect = textBlockRect(selectedText)
            var bestKfIndex = -1
            var bestKfDist = Float.MAX_VALUE
            selectedText.keyframes.forEachIndexed { index, kf ->
                val cx = xFor(selectedText.startMs + kf.offsetMs)
                val dx = x - cx
                val dy = y - rect.centerY()
                if (abs(dx) < dp(22f) && abs(dy) < dp(22f)) {
                    val dist = dx * dx + dy * dy
                    if (dist < bestKfDist) {
                        bestKfDist = dist
                        bestKfIndex = index
                    }
                }
            }
            var trimMode: DragMode? = null
            var trimDist = Float.MAX_VALUE
            if (y in rect.top..rect.bottom) {
                val leftDist = abs(x - rect.left)
                val rightDist = abs(x - rect.right)
                if (leftDist < dp(20f) && leftDist <= rightDist) {
                    trimMode = DragMode.TRIM_TEXT_LEFT
                    trimDist = leftDist * leftDist
                } else if (rightDist < dp(20f)) {
                    trimMode = DragMode.TRIM_TEXT_RIGHT
                    trimDist = rightDist * rightDist
                }
            }
            // تعادل عند الحافة: خارج الكتلة قصّ، وداخلها كي فريم
            val kfWins = bestKfIndex >= 0 &&
                (trimMode == null || bestKfDist < trimDist ||
                    (bestKfDist == trimDist && x > rect.left && x < rect.right))
            if (kfWins) {
                dragClipId = selectedText.id
                dragKeyframeIndex = bestKfIndex
                return DragMode.TEXT_KEYFRAME
            }
            if (trimMode != null) {
                dragClipId = selectedText.id
                return trimMode
            }
        }
        // كي فريم/حواف كتلة التراكب المحددة: الأقرب يفوز
        // (كي فريم عند الحافة لا يحجب مقبض القص، كالنص)
        val selectedOverlay = p.overlayById(selectedId)
        if (selectedKind == "overlay" && selectedOverlay != null &&
            !selectedOverlay.locked
        ) {
            val rect = overlayBlockRect(selectedOverlay)
            var bestKfIndex = -1
            var bestKfDist = Float.MAX_VALUE
            selectedOverlay.keyframes.forEachIndexed { index, kf ->
                val cx = xFor(selectedOverlay.startMs + kf.offsetMs)
                val dx = x - cx
                val dy = y - rect.centerY()
                if (abs(dx) < dp(22f) && abs(dy) < dp(22f)) {
                    val dist = dx * dx + dy * dy
                    if (dist < bestKfDist) {
                        bestKfDist = dist
                        bestKfIndex = index
                    }
                }
            }
            var trimMode: DragMode? = null
            var trimDist = Float.MAX_VALUE
            if (y in rect.top..rect.bottom) {
                val leftDist = abs(x - rect.left)
                val rightDist = abs(x - rect.right)
                if (leftDist < dp(20f) && leftDist <= rightDist) {
                    trimMode = DragMode.TRIM_OVERLAY_LEFT
                    trimDist = leftDist * leftDist
                } else if (rightDist < dp(20f)) {
                    trimMode = DragMode.TRIM_OVERLAY_RIGHT
                    trimDist = rightDist * rightDist
                }
            }
            val kfWins = bestKfIndex >= 0 &&
                (trimMode == null || bestKfDist < trimDist ||
                    (bestKfDist == trimDist && x > rect.left && x < rect.right))
            if (kfWins) {
                dragClipId = selectedOverlay.id
                dragKeyframeIndex = bestKfIndex
                return DragMode.OVERLAY_KEYFRAME
            }
            if (trimMode != null) {
                dragClipId = selectedOverlay.id
                return trimMode
            }
        }
        val selectedCue = p.subtitleById(selectedId)
        if (selectedKind == "subtitle" && selectedCue != null &&
            !selectedCue.locked
        ) {
            val rect = subtitleBlockRect(selectedCue)
            if (y in rect.top..rect.bottom) {
                val leftDist = abs(x - rect.left)
                val rightDist = abs(x - rect.right)
                if (leftDist < dp(20f) && leftDist <= rightDist) {
                    dragClipId = selectedCue.id
                    return DragMode.TRIM_SUBTITLE_LEFT
                }
                if (rightDist < dp(20f)) {
                    dragClipId = selectedCue.id
                    return DragMode.TRIM_SUBTITLE_RIGHT
                }
            }
        }
        if (expandedGroup == "overlay") for (item in p.overlayItems) {
            val rect = overlayBlockRect(item)
            if (x in rect.left..rect.right && y in rect.top..rect.bottom) {
                dragClipId = item.id
                dragStartOffsetMs = msFor(x) - item.startMs
                return DragMode.MOVE_OVERLAY
            }
        }
        // الأعلى رسماً أولاً: المتكدسة في الصف الأخير كانت
        // تختار السطر المدفون تحتها لا المرئي فوقها
        for (cue in p.subtitleCues.asReversed()) {
            val rect = subtitleBlockRect(cue)
            if (y >= subtitleTop() &&
                x in rect.left..rect.right && y in rect.top..rect.bottom) {
                dragClipId = cue.id
                dragStartOffsetMs = msFor(x) - cue.startMs
                return DragMode.MOVE_SUBTITLE
            }
        }
        for (item in p.textItems) {
            val rect = textBlockRect(item)
            if (x in rect.left..rect.right && y in rect.top..rect.bottom) {
                dragClipId = item.id
                dragStartOffsetMs = msFor(x) - item.startMs
                return DragMode.MOVE_TEXT
            }
        }
        if (expandedGroup == "audio") for (clip in p.audioClips) {
            val rect = audioBlockRect(clip)
            if (x in rect.left..rect.right && y in rect.top..rect.bottom) {
                dragClipId = clip.id
                dragStartOffsetMs = msFor(x) - clip.startMs
                return DragMode.MOVE_AUDIO
            }
        }
        // المسار الرئيسي: مقابض قص المحدد أولاً (علامة الانتقال
        // كانت تحجب مقبضاً قريباً منها فيستحيل بدء القص من
        // مركز المسار)، ثم العلامة (نقرها يفتح لوحتها في
        // handleTap حتى لو بدأ السحب فوقها)، ثم سحب الجسم
        val mainTopY = mainTop()
        if (y in mainTopY..mainTopY + mainH) {
            clipKeyframeHit(x, y, p)?.let { return it }
            val selectedClip = p.clipById(selectedId)
            if (selectedKind == "main" && selectedClip != null && !selectedClip.locked) {
                val rect = mainClipRect(p, selectedClip)
                if (rect != null && y in rect.top..rect.bottom) {
                    val leftDist = abs(x - rect.left)
                    val rightDist = abs(x - rect.right)
                    if (leftDist < dp(22f) && leftDist <= rightDist) {
                        dragClipId = selectedClip.id
                        return DragMode.TRIM_CLIP_LEFT
                    }
                    if (rightDist < dp(22f)) {
                        dragClipId = selectedClip.id
                        return DragMode.TRIM_CLIP_RIGHT
                    }
                }
            }
            if (transitionMarkerAt(x, y, p) >= 0) return DragMode.NONE
            // 2.0: سحب جسم المقطع الرئيسي تنقّل زمني (كان إعادة
            // ترتيب فبدا الشريط لا يعمل)؛ الترتيب بأزرار لوحة
            // القص «نقل قبل/بعد»، والقص من الحواف كما كان
            return DragMode.SCRUB
        }
        // أي منطقة فارغة: سحبها تنقّل زمني أيضاً لا تمرير صامت
        return DragMode.SCRUB
    }

    /** آخر مقطع يغطي زمناً (الأعلى رسماً داخل تداخل انتقال). */
    private fun topmostClipIndex(p: StudioProject, t: Long): Int {
        val starts = TransitionMath.clipStartsMs(p)
        var result = -1
        for (i in p.clips.indices) {
            if (t >= starts[i] && t < starts[i] + p.clips[i].durationMs) {
                result = i
            }
        }
        return result
    }

    private fun handleTap(x: Float, y: Float, p: StudioProject) {
        if (y < rulerH) {
            listener?.onSeek(snapScrub(msFor(x)))
            return
        }
        // نقر مسار رفيع يوسّعه وتظهر كتله، بلا بحث ولا تحديد
        thinGroupAt(y)?.let {
            expandGroup(it)
            return
        }
        if (compactMainOnly) {
            val topY = mainTop()
            if (y in topY..topY + mainH) {
                val marker = transitionMarkerAt(x, y, p)
                if (marker >= 0) {
                    listener?.onSelect("transition", p.clips[marker].id)
                    return
                }
                val t = msFor(x)
                val idx = topmostClipIndex(p, t)
                if (idx >= 0) {
                    listener?.onSelect("main", p.clips[idx].id)
                    listener?.onSeek(t)
                    return
                }
            }
            listener?.onSeek(snapScrub(msFor(x)))
            return
        }
        for (item in p.overlayItems) {
            val rect = overlayBlockRect(item)
            if (x in rect.left..rect.right && y in rect.top..rect.bottom) {
                listener?.onSelect("overlay", item.id)
                return
            }
        }
        for (cue in p.subtitleCues.asReversed()) {
            val rect = subtitleBlockRect(cue)
            if (y >= subtitleTop() &&
                x in rect.left..rect.right && y in rect.top..rect.bottom) {
                listener?.onSelect("subtitle", cue.id)
                return
            }
        }
        for (item in p.textItems) {
            val rect = textBlockRect(item)
            if (x in rect.left..rect.right && y in rect.top..rect.bottom) {
                listener?.onSelect("text", item.id)
                return
            }
        }
        for (clip in p.audioClips) {
            val rect = audioBlockRect(clip)
            if (x in rect.left..rect.right && y in rect.top..rect.bottom) {
                listener?.onSelect("audio", clip.id)
                return
            }
        }
        val top = mainTop()
        if (y in top..top + mainH) {
            val marker = transitionMarkerAt(x, y, p)
            if (marker >= 0) {
                listener?.onSelect("transition", p.clips[marker].id)
                return
            }
            val t = msFor(x)
            // داخل تداخل انتقال المرسوم فوقُ هو الواردة، فنقرها
            // يختارها هي لا الصادرة (locateMain يعيد الصادرة
            // لزمن التشغيل). مقطع مستهلَك كلياً في نافذة يصير
            // قابلاً للاختيار أخيراً
            val topIndex = topmostClipIndex(p, t)
            val loc = p.locateMain(t)
            val index = if (topIndex >= 0) topIndex else loc?.first
            if (index != null) {
                listener?.onSelect("main", p.clips[index].id)
                listener?.onSeek(t)
                return
            }
        }
        listener?.onSelect("none", null)
    }

    fun select(kind: String, id: String?) {
        val oldH = measuredHeight
        selectedKind = kind
        selectedId = id
        // مجموعة المحدد تتوسع والبقية خطوط رفيعة، وإلغاء
        // التحديد يعيد الرئيسي موسعاً والبقية رفيعة
        expandedGroup = when (kind) {
            "overlay" -> "overlay"
            "text", "subtitle" -> "text"
            "audio" -> "audio"
            else -> "main"
        }
        if (contentHeight().toInt() != oldH) requestLayout()
        invalidate()
    }

    fun refresh() {
        val oldH = measuredHeight
        contentVersion++
        cachedTextRows = null
        cachedAudioRows = null
        cachedOverlayRows = null
        cachedSubtitleRows = null
        if (contentHeight().toInt() != oldH) requestLayout()
        invalidate()
    }

    /**
     * تحديث خفيف أثناء إيماءة (7.2.3): إبطال طبقة الرسم
     * فقط، بلا مسح كاشات الصفوف ولا requestLayout مع كل
     * حركة؛ التحديث الكامل عند نهاية الإيماءة.
     */
    fun refreshLight() {
        contentVersion++
        invalidate()
    }
}
