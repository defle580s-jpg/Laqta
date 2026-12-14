package com.tharunbirla.librecuts.studio

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.util.AttributeSet
import android.view.View

/**
 * طبقة الترجمة فوق المعاينة (2.2، فوق النص كما في التصدير):
 * السطور النشطة عند رأس التشغيل مرسومة بـ[SubtitleRenderer]
 * نفسه وحارات المتداخلة من [SubtitleMath.lanes]. أثناء فتح
 * لوحة الترجمة يظهر السطر المحدد خارج زمنه شبحاً خفيفاً
 * حتى يرى المستخدم النمط وهو يعدّله. بلا لمس: اللمس يصل
 * لطبقتي النص والتراكب تحتها.
 */
class SubtitlePreviewView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {

    var project: StudioProject? = null
        set(value) { field = value; invalidate() }
    var timeMs: Long = 0L
        set(value) { if (field != value) { field = value; invalidate() } }
    var selectedId: String? = null
        set(value) { field = value; invalidate() }
    var editing: Boolean = false
        set(value) { field = value; invalidate() }

    init {
        isClickable = false
        isFocusable = false
    }

    private val framePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f * resources.displayMetrics.density
        color = StudioUi.ORANGE
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val p = project ?: return
        if (p.subtitleCues.isEmpty() || width == 0 || height == 0) return
        val style = p.subtitleStyle ?: SubtitleStyle()
        val (ow, oh) = ExportCommand.outputSize(p)
        val rect = TextMath.fitRect(
            width.toFloat(), height.toFloat(), ow, oh
        )
        // سطر واحد في كل لحظة على حارة واحدة (2.3.1): لا
        // تكديس صفوف ولو تداخل سطران في الملف
        val active = SubtitleMath.activeAt(p.subtitleCues, timeMs)
        for (cue in active) {
            SubtitleRenderer.draw(
                context, canvas, cue, style,
                rect.left, rect.top, rect.width, rect.height,
                0, offsetBelow = 0f
            )
            if (editing && cue.id == selectedId) {
                drawSelection(canvas, cue, style, rect, 0, 0f)
            }
        }
        // شبح السطر المحدد خارج زمنه أثناء التحرير فقط
        if (editing && active.none { it.id == selectedId }) {
            val cue = p.subtitleById(selectedId) ?: return
            if (cue.text.isBlank()) return
            SubtitleRenderer.draw(
                context, canvas, cue, style,
                rect.left, rect.top, rect.width, rect.height,
                0, alpha = 0.45f, offsetBelow = 0f
            )
            drawSelection(canvas, cue, style, rect, 0, 0f)
        }
    }

    /**
     * إزاحة تكديس فوق الحارات الأدنى بارتفاعات صناديقها
     * الفعلية (نفس حساب التصدير): سطر قصير فوق سطر بثلاثة
     * أسطر لا يغطيه.
     */
    private fun offsetFor(
        cue: SubtitleCue, project: StudioProject,
        style: SubtitleStyle, rect: TextMath.FitRect,
        lanes: Map<String, Int>
    ): Float {
        if ((lanes[cue.id] ?: 0) <= 0) return 0f
        val fontSizePx = style.sizeFrac * rect.height
        val heights = mutableMapOf<String, Float>()
        for (other in project.subtitleCues) {
            if (other.id == cue.id || other.text.isBlank()) continue
            if ((lanes[other.id] ?: Int.MAX_VALUE) >=
                (lanes[cue.id] ?: 0)
            ) continue
            if (other.startMs >= cue.endMs ||
                cue.startMs >= other.endMs
            ) continue
            heights[other.id] = SubtitleRenderer.measure(
                context, other, style, fontSizePx, rect.width
            ).height
        }
        return SubtitleMath.stackedOffset(
            cue, project.subtitleCues, lanes, heights,
            rect.height * 0.012f
        )
    }

    private fun drawSelection(
        canvas: Canvas, cue: SubtitleCue, style: SubtitleStyle,
        rect: TextMath.FitRect, lane: Int, offsetBelow: Float = -1f
    ) {
        val fontSizePx = style.sizeFrac * rect.height
        val box = SubtitleRenderer.measure(
            context, cue, style, fontSizePx, rect.width
        )
        val left = rect.left + (rect.width - box.width) / 2f
        val top = rect.top + SubtitleMath.boxTop(
            style.position, rect.height, box.height, lane, offsetBelow
        )
        val pad = 4f * resources.displayMetrics.density
        canvas.drawRoundRect(
            left - pad, top - pad,
            left + box.width + pad, top + box.height + pad,
            pad * 2, pad * 2, framePaint
        )
    }
}
