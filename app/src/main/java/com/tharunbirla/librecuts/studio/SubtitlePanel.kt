package com.tharunbirla.librecuts.studio

import android.content.Context
import android.graphics.Color
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.tharunbirla.librecuts.R
import java.util.Locale

/**
 * لوحة الترجمة والتعليق الصوتي (2.2): استيراد SRT/VTT،
 * سطور يدوية وتحريرها (نص/بداية/نهاية)، مزامنة إزاحة
 * شاملة، أنماط جاهزة وموضع وحجم وألوان بمعاينة حية،
 * تصدير SRT، وتسجيل تعليق صوتي عند رأس التشغيل.
 * الترجمة يدوية/مستوردة فقط — لا تفريغ ولا ترجمة تلقائية،
 * وتقول اللوحة ذلك صراحة.
 */
class SubtitlePanel(private val context: Context, private val host: Host) {

    interface Host {
        fun currentProject(): StudioProject
        fun playheadMs(): Long
        fun beginEdit()
        fun changed(structural: Boolean)
        fun endEdit()
        fun toast(message: String)
        fun closePanel()
        fun seekTo(ms: Long)
        fun importSubtitles()
        fun exportSubtitles()
        fun addSubtitleCue()
        fun selectSubtitle(cue: SubtitleCue, seek: Boolean)
        fun duplicateSubtitle(cue: SubtitleCue)
        fun deleteSubtitle(cue: SubtitleCue)
        fun toggleLockSubtitle(cue: SubtitleCue)
        fun recordVoiceover()
        fun refreshSubtitlePanel()
    }

    private fun dp(v: Int) = StudioUi.dp(context, v)

    private val palette = listOf(
        0xFFFFFFFF.toInt(), 0xFF000000.toInt(), 0xFFFFEB3B.toInt(),
        0xFFFF7A1A.toInt(), 0xFFE5484D.toInt(), 0xFFEC4899.toInt(),
        0xFF8B5CF6.toInt(), 0xFF3B82F6.toInt(), 0xFF06B6D4.toInt(),
        0xFF22C55E.toInt(), 0xFFF59E0B.toInt(), 0xFF9CA3AF.toInt()
    )

    fun subtitlePanel(selected: SubtitleCue?): View {
        val project = host.currentProject()
        val style = project.subtitleStyle ?: SubtitleStyle()
            .also { project.subtitleStyle = it }
        val column = StudioUi.column(context).apply {
            setPadding(dp(14), dp(8), dp(14), dp(16))
        }
        val scroll = ScrollView(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(290)
            )
            addView(column)
        }
        val headerView = header(project.subtitleCues.size)

        column.addView(hint(
            "الترجمة تُكتب يدوياً أو تُستورد من ملف SRT/VTT — " +
                "لا تفريغ صوتي ولا ترجمة تلقائية في لقطة."
        ))
        addActions(column, project)
        addVoiceover(column)
        if (selected != null) addCueEditor(column, project, selected)
        addCueList(column, project, selected)
        if (project.subtitleCues.isNotEmpty()) addSync(column, project)
        addStyle(column, project, style)
        return StudioUi.panelRoot(context, headerView, scroll, 290)
    }

    private fun header(count: Int): View {
        val row = StudioUi.row(context)
        val texts = StudioUi.column(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
            )
        }
        texts.addView(
            StudioUi.tv(
                context, "الترجمة والتعليق الصوتي", 16f,
                StudioUi.TEXT, bold = true
            )
        )
        texts.addView(
            StudioUi.tv(
                context,
                if (count == 0) "لا سطور بعد"
                else "$count سطر ترجمة على مسار الترجمة",
                12f, StudioUi.MUTED
            )
        )
        row.addView(texts)
        row.addView(
            StudioUi.iconButton(
                context, R.drawable.ic_close_24,
                "إغلاق اللوحة والعودة للتحرير", 48
            ) { host.closePanel() }
        )
        return row
    }

    private fun sectionTitle(text: String): View =
        StudioUi.tv(context, text, 14f, StudioUi.ORANGE, bold = true)
            .apply { setPadding(dp(4), dp(14), dp(4), dp(6)) }

    private fun hint(text: String): View =
        StudioUi.tv(context, text, 12f, StudioUi.MUTED)
            .apply { setPadding(dp(4), dp(2), dp(4), dp(6)) }

    private fun chipRow(): Pair<HorizontalScrollView, LinearLayout> {
        val row = StudioUi.row(context)
        val scroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            addView(row)
        }
        return scroll to row
    }

    private fun chip(
        row: LinearLayout, label: String, selected: Boolean,
        onClick: () -> Unit
    ) {
        row.addView(
            StudioUi.tv(
                context, label, 13f,
                if (selected) Color.WHITE else StudioUi.TEXT, bold = true
            ).apply {
                gravity = Gravity.CENTER
                minimumHeight = dp(48)
                setPadding(dp(14), dp(10), dp(14), dp(10))
                background = StudioUi.rounded(
                    if (selected) StudioUi.ORANGE else StudioUi.CARD2,
                    999, context
                )
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { marginStart = dp(6) }
                isClickable = true
                isFocusable = true
                setOnClickListener { onClick() }
            }
        )
    }

    // ---------- إجراءات ----------
    private fun addActions(column: LinearLayout, project: StudioProject) {
        val (scroll, row) = chipRow()
        chip(row, "استيراد SRT/VTT", false) { host.importSubtitles() }
        chip(row, "＋ سطر عند رأس التشغيل", false) { host.addSubtitleCue() }
        if (project.subtitleCues.isNotEmpty()) {
            chip(row, "تصدير SRT", false) { host.exportSubtitles() }
        }
        column.addView(scroll)
        if (project.subtitleCues.isNotEmpty()) {
            column.addView(hint(
                "الاستيراد يضيف السطور الجديدة إلى الحالية ولا يستبدلها."
            ))
        }
    }

    private fun addVoiceover(column: LinearLayout) {
        column.addView(sectionTitle("التعليق الصوتي"))
        column.addView(hint(
            "يُسجَّل من الميكروفون عند رأس التشغيل بعد عدّ تنازلي، " +
                "ويُحفظ في «خاصتك» ويظهر كتلة صوت قابلة للقص والتقسيم " +
                "والمستوى والتلاشي كالموسيقى."
        ))
        val (scroll, row) = chipRow()
        chip(row, "🎙 تسجيل تعليق صوتي", true) { host.recordVoiceover() }
        column.addView(scroll)
    }

    // ---------- تحرير سطر ----------
    private fun addCueEditor(
        column: LinearLayout, project: StudioProject, cue: SubtitleCue
    ) {
        column.addView(sectionTitle("تحرير السطر المحدد"))
        if (cue.locked) {
            column.addView(
                StudioUi.tv(
                    context, "السطر مقفل — افتح القفل للتحرير.",
                    13f, StudioUi.YELLOW
                ).apply { setPadding(dp(4), 0, dp(4), dp(6)) }
            )
        }
        val edit = EditText(context).apply {
            setText(cue.text)
            hint = "اكتب سطر الترجمة… (سطرا عرض أو أكثر عند الحاجة)"
            setHintTextColor(StudioUi.MUTED)
            setTextColor(StudioUi.TEXT)
            textSize = 16f
            typeface = TextFonts.typeface(context, "cairo_bold")
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            gravity = Gravity.START or Gravity.TOP
            minLines = 2
            maxLines = 4
            background = StudioUi.rounded(StudioUi.CARD, 12, context)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            isEnabled = !cue.locked
            filters = arrayOf(
                android.text.InputFilter.LengthFilter(
                    SubtitleMath.MAX_CUE_CHARS
                )
            )
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(
                    s: CharSequence?, a: Int, b: Int, c: Int
                ) = host.beginEdit()

                override fun onTextChanged(
                    s: CharSequence?, a: Int, b: Int, c: Int
                ) { }

                override fun afterTextChanged(s: Editable?) {
                    val newText = s?.toString().orEmpty()
                        .take(SubtitleMath.MAX_CUE_CHARS)
                    if (newText != cue.text) {
                        cue.text = newText
                        host.changed(false)
                    }
                }
            })
            setOnFocusChangeListener { _, hasFocus ->
                if (!hasFocus) host.endEdit()
            }
        }
        column.addView(edit)

        // بداية/نهاية بالثواني + ضبط من رأس التشغيل
        val timesRow = StudioUi.row(context).apply {
            setPadding(0, dp(8), 0, 0)
        }
        val startField = timeField(cue.startMs, cue.locked)
        val endField = timeField(cue.endMs, cue.locked)
        timesRow.addView(labeledField("البداية (ث)", startField))
        timesRow.addView(labeledField("النهاية (ث)", endField))
        timesRow.addView(
            StudioUi.pill(context, "تطبيق", bg = StudioUi.ORANGE) {
                if (cue.locked) {
                    host.toast("السطر مقفل — افتح القفل أولاً")
                    return@pill
                }
                val start = parseSeconds(startField.text.toString())
                val end = parseSeconds(endField.text.toString())
                if (start == null || end == null) {
                    host.toast("اكتب زمناً بالثواني مثل 12.5")
                    return@pill
                }
                if (end <= start) {
                    host.toast("النهاية يجب أن تكون بعد البداية")
                    return@pill
                }
                host.beginEdit()
                SubtitleMath.setTimes(cue, start, end)
                host.changed(true)
                host.endEdit()
                host.seekTo(cue.startMs)
                host.refreshSubtitlePanel()
            }
        )
        column.addView(timesRow)
        val (scroll, row) = chipRow()
        chip(row, "البداية = رأس التشغيل", false) {
            if (cue.locked) {
                host.toast("السطر مقفل — افتح القفل أولاً")
                return@chip
            }
            host.beginEdit()
            val duration = cue.durationMs
            SubtitleMath.moveCue(cue, host.playheadMs())
            cue.endMs = cue.startMs + duration
            host.changed(true)
            host.endEdit()
            host.refreshSubtitlePanel()
        }
        chip(row, "النهاية = رأس التشغيل", false) {
            if (cue.locked) {
                host.toast("السطر مقفل — افتح القفل أولاً")
                return@chip
            }
            if (host.playheadMs() <= cue.startMs) {
                host.toast("حرّك رأس التشغيل بعد بداية السطر أولاً")
                return@chip
            }
            host.beginEdit()
            SubtitleMath.trimCue(cue, cue.startMs, host.playheadMs())
            host.changed(true)
            host.endEdit()
            host.refreshSubtitlePanel()
        }
        chip(row, "معاينة السطر", false) {
            host.seekTo(cue.startMs)
        }
        column.addView(scroll)

        val (scroll2, row2) = chipRow()
        chip(row2, "تكرار", false) { host.duplicateSubtitle(cue) }
        chip(row2, if (cue.locked) "فتح القفل" else "قفل", cue.locked) {
            host.toggleLockSubtitle(cue)
        }
        chip(row2, "حذف السطر", false) { host.deleteSubtitle(cue) }
        val sorted = project.subtitleCues
            .sortedWith(compareBy({ it.startMs }, { it.endMs }))
        val index = sorted.indexOfFirst { it.id == cue.id }
        if (index > 0) {
            chip(row2, "السابق", false) {
                host.selectSubtitle(sorted[index - 1], seek = true)
            }
        }
        if (index >= 0 && index < sorted.lastIndex) {
            chip(row2, "التالي", false) {
                host.selectSubtitle(sorted[index + 1], seek = true)
            }
        }
        column.addView(scroll2)
    }

    private fun timeField(ms: Long, locked: Boolean): EditText =
        EditText(context).apply {
            setText(String.format(Locale.US, "%.3f", ms / 1000.0))
            setTextColor(StudioUi.TEXT)
            textSize = 14f
            inputType = InputType.TYPE_CLASS_NUMBER or
                InputType.TYPE_NUMBER_FLAG_DECIMAL
            textDirection = View.TEXT_DIRECTION_LTR
            gravity = Gravity.CENTER
            minHeight = dp(48)
            background = StudioUi.rounded(StudioUi.CARD, 12, context)
            setPadding(dp(8), dp(8), dp(8), dp(8))
            isEnabled = !locked
        }

    private fun labeledField(label: String, field: EditText): View {
        val box = StudioUi.column(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
            ).apply { marginEnd = dp(6) }
        }
        box.addView(
            StudioUi.tv(context, label, 12f, StudioUi.MUTED)
                .apply { setPadding(dp(4), 0, dp(4), dp(4)) }
        )
        box.addView(field)
        return box
    }

    private fun parseSeconds(text: String): Long? {
        val value = text.trim().replace(',', '.').toDoubleOrNull()
            ?: return null
        // رقم ضخم ملصوق كان يفيض/يمدّ المشروع لساعات:
        // سقف الخط الزمني نفسه (ساعة)
        if (!value.isFinite() || value < 0.0 ||
            value > SubtitleMath.MAX_CUE_END_MS / 1000.0
        ) return null
        return (value * 1000.0).toLong()
    }

    // ---------- قائمة السطور ----------
    private fun addCueList(
        column: LinearLayout, project: StudioProject,
        selected: SubtitleCue?
    ) {
        val cues = project.subtitleCues
            .sortedWith(compareBy({ it.startMs }, { it.endMs }))
        if (cues.isEmpty()) {
            column.addView(hint(
                "استورد ملف ترجمة أو أضف سطراً يدوياً عند رأس التشغيل. " +
                    "السطور المتداخلة مسموحة وتظهر مكدّسة في المعاينة والتصدير."
            ))
            return
        }
        column.addView(sectionTitle("السطور (${cues.size})"))
        // نافذة حول المحدد/رأس التشغيل: قائمة بألف سطر كانت
        // تبني ألف صف في كل فتح لوحة
        val focusIndex = when {
            selected != null ->
                cues.indexOfFirst { it.id == selected.id }
            else -> cues.indexOfLast { it.startMs <= host.playheadMs() }
        }.coerceAtLeast(0)
        val from = (focusIndex - 12).coerceAtLeast(0)
        val window = cues.drop(from).take(30)
        if (from > 0 || from + window.size < cues.size) {
            column.addView(hint(
                "تظهر السطور ${from + 1}–${from + window.size} من " +
                    "${cues.size} حول موضعك — حرّك رأس التشغيل أو " +
                    "اختر سطراً من الخط الزمني للبقية."
            ))
        }
        for (cue in window) {
            val isSelected = cue.id == selected?.id
            val row = StudioUi.row(context).apply {
                minimumHeight = dp(48)
                setPadding(dp(10), dp(6), dp(10), dp(6))
                background = StudioUi.rounded(
                    if (isSelected) StudioUi.CARD2 else StudioUi.CARD,
                    12, context
                )
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(6) }
                isClickable = true
                isFocusable = true
                setOnClickListener { host.selectSubtitle(cue, seek = true) }
            }
            row.addView(
                StudioUi.tv(
                    context,
                    AudioMath.formatTime(cue.startMs) + " ← " +
                        AudioMath.formatTime(cue.endMs),
                    12f, StudioUi.ORANGE, bold = true
                ).apply {
                    textDirection = View.TEXT_DIRECTION_LTR
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { marginEnd = dp(10) }
                }
            )
            row.addView(
                StudioUi.tv(
                    context,
                    (if (cue.locked) "🔒 " else "") +
                        cue.text.replace("\n", " ⏎ ")
                            .ifBlank { "(سطر فارغ)" },
                    13f, StudioUi.TEXT
                ).apply {
                    maxLines = 2
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    layoutParams = LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
                    )
                }
            )
            column.addView(row)
        }
    }

    // ---------- المزامنة ----------
    private fun addSync(column: LinearLayout, project: StudioProject) {
        column.addView(sectionTitle("مزامنة كل السطور"))
        column.addView(hint(
            "إزاحة شاملة لكل السطور غير المقفلة دفعة واحدة " +
                "(لا يسبق أبكر سطر بداية الفيديو)."
        ))
        val (scroll, row) = chipRow()
        for ((label, delta) in listOf(
            "-1 ث" to -1000L, "-0.1 ث" to -100L,
            "+0.1 ث" to 100L, "+1 ث" to 1000L
        )) {
            chip(row, label, false) {
                host.beginEdit()
                val applied = SubtitleMath.shiftAll(
                    project.subtitleCues, delta
                )
                if (applied == 0L) {
                    host.endEdit()
                    host.toast(
                        "لا إزاحة ممكنة — عند حدّ البداية/النهاية أو الكل مقفل"
                    )
                } else {
                    host.changed(true)
                    host.endEdit()
                    host.toast(
                        "أُزيحت الترجمة " +
                            String.format(Locale.US, "%+.1f", applied / 1000f) +
                            " ث"
                    )
                    host.refreshSubtitlePanel()
                }
            }
        }
        column.addView(scroll)
    }

    // ---------- النمط ----------
    private fun addStyle(
        column: LinearLayout, project: StudioProject,
        style: SubtitleStyle
    ) {
        column.addView(sectionTitle("نمط الترجمة"))
        val (presetScroll, presetRow) = chipRow()
        for (preset in SubtitleMath.PRESETS) {
            chip(presetRow, preset.name, style.presetId == preset.id) {
                host.beginEdit()
                project.subtitleStyle =
                    SubtitleMath.styleForPreset(preset.id)
                host.changed(false)
                host.endEdit()
                host.refreshSubtitlePanel()
            }
        }
        column.addView(presetScroll)

        val (posScroll, posRow) = chipRow()
        for ((id, label) in listOf(
            "bottom" to "أسفل", "center" to "وسط", "top" to "أعلى"
        )) {
            chip(posRow, label, style.position == id) {
                host.beginEdit()
                style.position = id
                style.presetId = "custom"
                host.changed(false)
                host.endEdit()
                host.refreshSubtitlePanel()
            }
        }
        column.addView(posScroll)

        column.addView(
            StudioUi.sliderRow(
                context, "حجم الخط", 80,
                ((style.sizeFrac - 0.02f) * 1000).toInt(),
                format = {
                    String.format(Locale.US, "%.1f%%", (it + 20) / 10f)
                },
                onStart = { host.beginEdit() },
                onChange = {
                    style.sizeFrac = 0.02f + it / 1000f
                    style.presetId = "custom"
                    host.changed(false)
                },
                onStop = { host.endEdit() }
            ).root
        )
        column.addView(
            StudioUi.sliderRow(
                context, "سماكة الحدّ", 40,
                (style.outlineWidthFrac * 100).toInt(),
                format = { "$it%" },
                onStart = { host.beginEdit() },
                onChange = {
                    style.outlineWidthFrac = it / 100f
                    style.presetId = "custom"
                    host.changed(false)
                },
                onStop = { host.endEdit() }
            ).root
        )
        column.addView(
            StudioUi.sliderRow(
                context, "شفافية الخلفية", 100,
                (style.bgAlpha * 100).toInt(),
                format = { "$it%" },
                onStart = { host.beginEdit() },
                onChange = {
                    style.bgAlpha = it / 100f
                    if (it > 0 && style.bgColor == 0) {
                        style.bgColor = 0xFF000000.toInt()
                    }
                    style.presetId = "custom"
                    host.changed(false)
                },
                onStop = { host.endEdit() }
            ).root
        )

        column.addView(sectionTitle("لون النص"))
        column.addView(colorRow(style.textColor, allowNone = false) { color ->
            style.textColor = color
        })
        column.addView(sectionTitle("لون الحدّ"))
        column.addView(colorRow(style.outlineColor, allowNone = true) { color ->
            style.outlineColor = color
            if (color != 0 && style.outlineWidthFrac <= 0f) {
                style.outlineWidthFrac = 0.14f
            }
        })
        column.addView(sectionTitle("لون الخلفية"))
        column.addView(colorRow(style.bgColor, allowNone = true) { color ->
            style.bgColor = color
            if (color != 0 && style.bgAlpha <= 0.01f) style.bgAlpha = 0.55f
        })
        column.addView(hint(
            "المعاينة الحية بنفس رسم التصدير تماماً (تشكيل عربي سليم)."
        ))
    }

    private fun colorRow(
        current: Int, allowNone: Boolean, apply: (Int) -> Unit
    ): View {
        val (scroll, row) = chipRow()
        if (allowNone) {
            chip(row, "بلا", current == 0) {
                host.beginEdit()
                apply(0)
                markCustom()
                host.changed(false)
                host.endEdit()
                host.refreshSubtitlePanel()
            }
        }
        for (color in palette) {
            val swatch = TextView(context).apply {
                text = if (color == current) "✓" else ""
                gravity = Gravity.CENTER
                textSize = 15f
                setTextColor(
                    if (color == 0xFFFFFFFF.toInt() ||
                        color == 0xFFFFEB3B.toInt()
                    ) Color.BLACK else Color.WHITE
                )
                background = android.graphics.drawable.GradientDrawable()
                    .apply {
                        shape =
                            android.graphics.drawable.GradientDrawable.OVAL
                        setColor(color)
                        setStroke(
                            dp(2),
                            if (color == current) StudioUi.ORANGE
                            else StudioUi.CARD2
                        )
                    }
                layoutParams = LinearLayout.LayoutParams(dp(48), dp(48))
                    .apply { marginStart = dp(6) }
                isClickable = true
                isFocusable = true
                contentDescription = "لون"
                setOnClickListener {
                    host.beginEdit()
                    apply(color)
                    markCustom()
                    host.changed(false)
                    host.endEdit()
                    host.refreshSubtitlePanel()
                }
            }
            row.addView(swatch)
        }
        return scroll
    }

    private fun markCustom() {
        host.currentProject().subtitleStyle?.presetId = "custom"
    }
}
