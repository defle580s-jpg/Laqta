package com.tharunbirla.librecuts.studio

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.PointF
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * طبقة النصوص فوق معاينة الفيديو: رسم كل كتلة بوضعها عند رأس التشغيل
 * (نفس TextRenderer/TextMath للتصدير)، تحديد باللمس، سحب للموضع،
 * قرص بإصبعين للحجم والتدوير، ومقبض زاوية للحجم+الدوران بإصبع واحد.
 * أثناء التحرير فقط: حد أدنى للرؤية 15% وإطار تحديد، وعند شفافية 0
 * إطار متقطع وتحذير — خارج التحرير المعاينة تطابق التصدير تماماً.
 */
class TextOverlayView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {

    interface Listener {
        fun onSelectText(id: String?)
        fun onGestureStart(item: TextItem)
        /** إيماءة تراكمية من بدايتها: إزاحة كسور، نسبة حجم، دلتا دوران. */
        fun onGesture(item: TextItem, dxFrac: Float, dyFrac: Float, scaleRatio: Float, rotDeltaDeg: Float)
        fun onGestureEnd(item: TextItem)
        fun onLockedTouch(item: TextItem)
        /** نقر بلا سحب على كتلة: فتح لوحتها هنا لا عند ACTION_DOWN،
            لأن فتح اللوحة يصغّر المعاينة فيقفز النص أثناء السحب الأول */
        fun onTapText(item: TextItem)
    }

    var listener: Listener? = null
    /**
     * لمس يصيب تراكباً أسفل طبقة النص (1.9): يُمرر إليه بدل
     * ابتلاعه هنا، فالنص فوق التراكب رسماً لكن لمس كلٍّ يصل
     * لصاحبه. يُفحص فقط عند عدم إصابة أي نص/مقبض.
     */
    var passThroughHit: ((Float, Float) -> Boolean)? = null
    var project: StudioProject? = null
        set(value) { field = value; invalidate() }
    var timeMs: Long = 0L
        set(value) { if (field != value) { field = value; invalidate() } }
    var selectedId: String? = null
        set(value) { field = value; invalidate() }
    /** لوحة تحرير النص مفتوحة (تفعيل مساعدات التحرير فقط). */
    var editing: Boolean = false
        set(value) { field = value; invalidate() }

    private val density = resources.displayMetrics.density
    private fun dp(v: Float) = v * density

    private fun frameRect(): TextMath.FitRect {
        val (ow, oh) = project?.let { ExportCommand.outputSize(it) } ?: (16 to 9)
        return TextMath.fitRect(width.toFloat(), height.toFloat(), ow, oh)
    }

    /** وضع العرض لكتلة: فعلي عند رأس التشغيل، أو شبح تحرير إن كان المحدد خارج زمنه. */
    private fun displayPose(item: TextItem): Pair<TextMath.Pose, Boolean>? {
        TextMath.poseAt(item, timeMs)?.let { return it to false }
        if (editing && item.id == selectedId) {
            val clamped = timeMs.coerceIn(item.startMs, maxOf(item.startMs, item.endMs - 1))
            val pose = TextMath.poseAt(item, clamped)
                ?: TextMath.basePoseAt(item, 0L)
            return pose to true
        }
        return null
    }

    private val framePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1.8f)
        color = StudioUi.ORANGE
    }
    private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = StudioUi.ORANGE
    }
    private val handleInnerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.WHITE
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = dp(12f)
        textAlign = Paint.Align.CENTER
    }
    private val labelBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xCCB3261E.toInt()
        style = Paint.Style.FILL
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val p = project ?: return
        if (p.textItems.isEmpty() || width == 0) return
        val rect = frameRect()
        for (item in p.textItems) {
            val (pose, ghost) = displayPose(item) ?: continue
            val isSelected = item.id == selectedId
            var displayOpacity = pose.opacity
            if (editing && isSelected && displayOpacity < EDIT_MIN_OPACITY) {
                displayOpacity = EDIT_MIN_OPACITY
            }
            if (ghost) displayOpacity *= 0.4f
            val cx = TextMath.fracToPxX(rect, pose.xFrac)
            val cy = TextMath.fracToPxY(rect, pose.yFrac)
            val baseFontPx = item.sizeFrac * rect.height
            TextRenderer.draw(context, canvas, item, cx, cy, baseFontPx, pose, displayOpacity)
            if (isSelected && editing) {
                drawSelection(canvas, item, pose, rect, ghost)
            }
        }
    }

    private fun corners(
        item: TextItem, pose: TextMath.Pose, rect: TextMath.FitRect
    ): List<PointF> {
        val fontPx = item.sizeFrac * rect.height * pose.scale
        val block = TextRenderer.measure(context, item, fontPx)
        val hw = block.width / 2f + dp(6f)
        val hh = block.height / 2f + dp(6f)
        val cx = TextMath.fracToPxX(rect, pose.xFrac)
        val cy = TextMath.fracToPxY(rect, pose.yFrac)
        val rad = Math.toRadians(pose.rotationDeg.toDouble())
        val c = cos(rad).toFloat()
        val s = sin(rad).toFloat()
        return listOf(-hw to -hh, hw to -hh, hw to hh, -hw to hh).map { (dx, dy) ->
            PointF(cx + dx * c - dy * s, cy + dx * s + dy * c)
        }
    }

    private fun drawSelection(
        canvas: Canvas, item: TextItem, pose: TextMath.Pose,
        rect: TextMath.FitRect, ghost: Boolean
    ) {
        val pts = corners(item, pose, rect)
        framePaint.pathEffect = if (pose.opacity <= 0.001f || ghost) {
            DashPathEffect(floatArrayOf(dp(7f), dp(5f)), 0f)
        } else null
        framePaint.color = if (pose.opacity <= 0.001f) StudioUi.DANGER else StudioUi.ORANGE
        for (i in pts.indices) {
            val a = pts[i]
            val b = pts[(i + 1) % pts.size]
            canvas.drawLine(a.x, a.y, b.x, b.y, framePaint)
        }
        framePaint.pathEffect = null
        for (pt in pts) {
            canvas.drawCircle(pt.x, pt.y, dp(9f), handlePaint)
            canvas.drawCircle(pt.x, pt.y, dp(3.5f), handleInnerPaint)
        }
        val warning = when {
            pose.opacity <= 0.001f -> "شفافية 0% — لن يظهر في التصدير"
            ghost -> "خارج زمن النص"
            else -> null
        }
        if (warning != null) {
            val cx = TextMath.fracToPxX(rect, pose.xFrac)
            val topY = pts.minOf { it.y } - dp(10f)
            val textW = labelPaint.measureText(warning)
            canvas.drawRoundRect(
                cx - textW / 2 - dp(8f), topY - dp(18f),
                cx + textW / 2 + dp(8f), topY + dp(4f),
                dp(8f), dp(8f), labelBgPaint
            )
            canvas.drawText(warning, cx, topY - dp(4f), labelPaint)
        }
    }

    // ---------- اللمس ----------
    private enum class Mode { NONE, MOVE, HANDLE, PINCH }
    private var mode = Mode.NONE
    private var activeItem: TextItem? = null
    private var tappedItem: TextItem? = null
    private var downX = 0f
    private var downY = 0f
    private var moved = false
    private var gestureStarted = false
    private var startCenter = PointF()
    private var startDist = 1f
    private var startAngle = 0f
    private var pinchStartDist = 1f
    private var pinchStartAngle = 0f
    private var pinchStartCenter = PointF()

    private fun hitItem(x: Float, y: Float): TextItem? {
        val p = project ?: return null
        val rect = frameRect()
        for (item in p.textItems.asReversed()) {
            val (pose, _) = displayPose(item) ?: continue
            val cx = TextMath.fracToPxX(rect, pose.xFrac)
            val cy = TextMath.fracToPxY(rect, pose.yFrac)
            // حوّل النقطة إلى إحداثيات النص المحلية (عكس الدوران)
            val rad = Math.toRadians(-pose.rotationDeg.toDouble())
            val dx = x - cx
            val dy = y - cy
            val lx = dx * cos(rad).toFloat() - dy * sin(rad).toFloat()
            val ly = dx * sin(rad).toFloat() + dy * cos(rad).toFloat()
            val fontPx = item.sizeFrac * rect.height * pose.scale
            val block = TextRenderer.measure(context, item, fontPx)
            val pad = dp(14f)
            if (abs(lx) <= block.width / 2f + pad && abs(ly) <= block.height / 2f + pad) {
                return item
            }
        }
        return null
    }

    private fun hitHandle(x: Float, y: Float): Boolean {
        val p = project ?: return false
        val item = p.textById(selectedId) ?: return false
        if (!editing) return false
        val (pose, _) = displayPose(item) ?: return false
        val rect = frameRect()
        return corners(item, pose, rect).any { hypot(x - it.x, y - it.y) < dp(26f) }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val p = project ?: return false
        if (p.textItems.isEmpty()) return false
        val rect = frameRect()
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                downX = event.x; downY = event.y
                moved = false; gestureStarted = false
                tappedItem = null
                val selected = p.textById(selectedId)
                when {
                    selected != null && hitHandle(event.x, event.y) -> {
                        if (selected.locked) {
                            listener?.onLockedTouch(selected)
                            mode = Mode.NONE
                        } else {
                            mode = Mode.HANDLE
                            activeItem = selected
                            val (pose, _) = displayPose(selected)!!
                            startCenter = PointF(
                                TextMath.fracToPxX(rect, pose.xFrac),
                                TextMath.fracToPxY(rect, pose.yFrac)
                            )
                            startDist = maxOf(1f, hypot(event.x - startCenter.x, event.y - startCenter.y))
                            startAngle = angleDeg(event.x - startCenter.x, event.y - startCenter.y)
                        }
                    }
                    else -> {
                        val hit = hitItem(event.x, event.y)
                        if (hit == null &&
                            passThroughHit?.invoke(event.x, event.y) == true
                        ) {
                            return false
                        }
                        if (hit != null) {
                            tappedItem = hit
                            if (hit.id != selectedId) listener?.onSelectText(hit.id)
                            if (hit.locked) {
                                listener?.onLockedTouch(hit)
                                mode = Mode.NONE
                                activeItem = null
                            } else {
                                mode = Mode.MOVE
                                activeItem = hit
                            }
                        } else {
                            mode = Mode.NONE
                            activeItem = null
                        }
                    }
                }
                return true
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                val item = activeItem ?: p.textById(selectedId)
                if (item != null && !item.locked && event.pointerCount >= 2) {
                    // إن بدأت إيماءة بإصبع واحد، اختمها وابدأ القرص من الوضع الحالي
                    // حتى لا يقفز النص بمقدار حركة الإصبع الأول
                    if (gestureStarted) {
                        listener?.onGestureEnd(item)
                        gestureStarted = false
                    }
                    if (item.id != selectedId) listener?.onSelectText(item.id)
                    mode = Mode.PINCH
                    activeItem = item
                    val (x0, y0) = pointer(event, 0)
                    val (x1, y1) = pointer(event, 1)
                    pinchStartDist = maxOf(1f, hypot(x1 - x0, y1 - y0))
                    pinchStartAngle = angleDeg(x1 - x0, y1 - y0)
                    pinchStartCenter = PointF((x0 + x1) / 2f, (y0 + y1) / 2f)
                    moved = true
                    ensureGestureStarted(item)
                }
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val item = activeItem ?: return true
                if (!moved && hypot(event.x - downX, event.y - downY) > dp(5f)) {
                    moved = true
                }
                if (!moved && mode != Mode.PINCH) return true
                ensureGestureStarted(item)
                when (mode) {
                    Mode.MOVE -> {
                        val dxFrac = (event.x - downX) / maxOf(1f, rect.width)
                        val dyFrac = (event.y - downY) / maxOf(1f, rect.height)
                        listener?.onGesture(item, dxFrac, dyFrac, 1f, 0f)
                    }
                    Mode.HANDLE -> {
                        val dist = maxOf(1f, hypot(event.x - startCenter.x, event.y - startCenter.y))
                        val angle = angleDeg(event.x - startCenter.x, event.y - startCenter.y)
                        listener?.onGesture(
                            item, 0f, 0f,
                            (dist / startDist).coerceIn(0.1f, 6f),
                            angleDelta(angle, startAngle)
                        )
                    }
                    Mode.PINCH -> {
                        if (event.pointerCount >= 2) {
                            val (x0, y0) = pointer(event, 0)
                            val (x1, y1) = pointer(event, 1)
                            val dist = maxOf(1f, hypot(x1 - x0, y1 - y0))
                            val angle = angleDeg(x1 - x0, y1 - y0)
                            val center = PointF((x0 + x1) / 2f, (y0 + y1) / 2f)
                            listener?.onGesture(
                                item,
                                (center.x - pinchStartCenter.x) / maxOf(1f, rect.width),
                                (center.y - pinchStartCenter.y) / maxOf(1f, rect.height),
                                (dist / pinchStartDist).coerceIn(0.1f, 6f),
                                angleDelta(angle, pinchStartAngle)
                            )
                        }
                    }
                    Mode.NONE -> { }
                }
                return true
            }
            MotionEvent.ACTION_POINTER_UP -> {
                // انتهاء القرص: أنهِ الإيماءة حتى لا يقفز السحب بإصبع واحد
                finishGesture()
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (!moved && event.actionMasked == MotionEvent.ACTION_UP) {
                    val tapped = tappedItem
                    if (tapped != null && !tapped.locked) {
                        listener?.onTapText(tapped)
                    } else if (mode == Mode.NONE && tapped == null) {
                        // نقر مساحة فارغة: إلغاء التحديد (النص أو
                        // التراكب المحدد أسفله، يقرره المضيف)
                        listener?.onSelectText(null)
                    }
                }
                tappedItem = null
                finishGesture()
                return true
            }
        }
        return true
    }

    private fun ensureGestureStarted(item: TextItem) {
        if (!gestureStarted) {
            gestureStarted = true
            listener?.onGestureStart(item)
        }
    }

    private fun finishGesture() {
        val item = activeItem
        if (gestureStarted && item != null) listener?.onGestureEnd(item)
        gestureStarted = false
        mode = Mode.NONE
        activeItem = null
        moved = false
    }

    private fun pointer(event: MotionEvent, index: Int): Pair<Float, Float> =
        event.getX(index) to event.getY(index)

    private fun angleDeg(dx: Float, dy: Float): Float =
        Math.toDegrees(atan2(dy.toDouble(), dx.toDouble())).toFloat()

    private fun angleDelta(angle: Float, start: Float): Float {
        var d = angle - start
        while (d > 180f) d -= 360f
        while (d < -180f) d += 360f
        return d
    }

    companion object {
        const val EDIT_MIN_OPACITY = 0.15f
    }
}
