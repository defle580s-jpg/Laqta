package com.tharunbirla.librecuts.studio

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.text.Editable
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
import kotlin.math.roundToInt

/**
 * لوحة تحرير كتلة نص: المحتوى (عربي متعدد الأسطر)، الخط، الحجم، الشفافية،
 * ألوان النص/الحد/الظل/الخلفية، سماكة الحد، المحاذاة، تباعد الأسطر،
 * الموضع/الدوران (مزامنة مع لمس المعاينة)، حركة الدخول/الخروج، والكي فريم.
 * كل تغيير يمر عبر Host (تراجع/معاينة/حفظ).
 */
class TextPanel(private val context: Context, private val host: Host) {

    interface Host {
        fun currentProject(): StudioProject
        fun playheadMs(): Long
        fun beginEdit()
        fun changed(structural: Boolean)
        fun endEdit()
        fun toast(message: String)
        fun closePanel()
        fun seekTo(ms: Long)
        fun splitText(item: TextItem)
        fun duplicateText(item: TextItem)
        fun deleteText(item: TextItem)
        fun toggleLockText(item: TextItem)
        fun addTextKeyframe(item: TextItem)
        /** تشغيل فوري لحركة الدخول/الخروج المختارة حتى تُرى عند الاختيار. */
        fun previewTextAnim(item: TextItem, entering: Boolean)
    }

    private fun dp(v: Int) = StudioUi.dp(context, v)

    private fun changed(structural: Boolean = false) {
        host.changed(structural)
        // حدّ بطاقة النمط المختار كان يبقى برتقالياً بعد أي تعديل
        // يدوي (منزلق/لون/خط) رغم أن النمط لم يعد مطابقاً (6.9)
        refreshPresetSelection()
    }

    /** تحديث حدود البطاقات الظاهرة فقط، بلا إعادة ترتيب الشبكة. */
    private fun refreshPresetSelection() {
        val item = currentItem ?: return
        if (visiblePresetIds.isEmpty()) return
        for (preset in TextStyles.presets) {
            if (preset.id !in visiblePresetIds) continue
            val card = presetCards[preset.id] ?: continue
            val selected = preset.matches(item)
            if (presetCardSelected[preset.id] == selected &&
                card.background != null
            ) continue
            presetCardSelected[preset.id] = selected
            card.background = GradientDrawable().apply {
                cornerRadius = dp(12).toFloat()
                setColor(StudioUi.CARD)
                setStroke(
                    dp(if (selected) 3 else 1),
                    if (selected) StudioUi.ORANGE else StudioUi.CARD2
                )
            }
        }
    }

    private var currentItem: TextItem? = null
    private var colorTarget = "text" // text | stroke | shadow | bg
    private var sizeSlider: StudioUi.SliderRow? = null
    private var opacitySlider: StudioUi.SliderRow? = null
    private var xSlider: StudioUi.SliderRow? = null
    private var ySlider: StudioUi.SliderRow? = null
    private var rotationSlider: StudioUi.SliderRow? = null
    private var durationSlider: StudioUi.SliderRow? = null
    private var opacityWarning: TextView? = null
    private var keyframeRow: LinearLayout? = null
    private var keyframeInfo: TextView? = null
    private var editTextView: EditText? = null
    private var strokeSlider: StudioUi.SliderRow? = null
    private var shadowSlider: StudioUi.SliderRow? = null
    private var lineSpacingSlider: StudioUi.SliderRow? = null
    private var bgAlphaSlider: StudioUi.SliderRow? = null
    private var scaleXSlider: StudioUi.SliderRow? = null
    private var skewSlider: StudioUi.SliderRow? = null
    private var letterSpacingSlider: StudioUi.SliderRow? = null
    private var presetCategory: String? = null
    private var presetQuery = ""
    private var presetItemId: String? = null
    private var presetRow: LinearLayout? = null
    // بطاقات الأنماط تُبنى مرة وتُعاد (4.5): البحث/التصنيف/تطبيق نمط
    // كان يعيد بناء 36 بطاقة ومعايناتها مع كل حرف بحث
    private val presetCards = mutableMapOf<String, LinearLayout>()
    private val presetPreviews = mutableMapOf<String, PresetPreviewView>()
    private var presetSample = ""
    private val chipViews = mutableMapOf<String, TextView>()
    private val swatchViews = mutableMapOf<Int, View>()
    // 5.1 خفة: لا إعادة تلوين/بناء drawable لعنصر لم تتغير حالته،
    // وصفوف شبكة الأنماط والفاصل وحالة الفراغ تُبنى مرة وتُعاد
    private val chipStyled = mutableMapOf<String, Boolean>()
    private val swatchStyled = mutableMapOf<Int, Boolean>()
    private val presetCardSelected = mutableMapOf<String, Boolean>()
    private val presetGridRows = mutableListOf<LinearLayout>()
    private var presetSpacer: View? = null
    private var presetEmptyView: TextView? = null
    private var visiblePresetIds: Set<String> = emptySet()
    private var animInDurationSlider: StudioUi.SliderRow? = null
    private var animOutDurationSlider: StudioUi.SliderRow? = null

    private val palette = listOf(
        0xFFFFFFFF.toInt(), 0xFF000000.toInt(), 0xFFFF7A1A.toInt(), 0xFFE5484D.toInt(),
        0xFFEC4899.toInt(), 0xFF8B5CF6.toInt(), 0xFF3B82F6.toInt(), 0xFF06B6D4.toInt(),
        0xFF22C55E.toInt(), 0xFFF59E0B.toInt(), 0xFFFFEB3B.toInt(), 0xFF78716C.toInt(),
        0xFFFFF7ED.toInt(), 0xFF1E3A8A.toInt(), 0xFF0F766E.toInt(), 0xFFD946EF.toInt(),
        0xFF7C2D12.toInt(), 0xFF9CA3AF.toInt(), 0 // 0 = شفاف/بلا
    )

    private fun offsetOf(item: TextItem): Long =
        (host.playheadMs() - item.startMs).coerceIn(0L, item.durationMs)

    fun focusEditor() {
        editTextView?.let { edit ->
            edit.requestFocus()
            edit.setSelection(edit.text.length)
            val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE)
                as? android.view.inputmethod.InputMethodManager
            imm?.showSoftInput(edit, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
        }
    }

    fun textPanel(item: TextItem): View {
        currentItem = item
        // نص جديد: امسح بحث/تصنيف النص السابق (3.8) — كان
        // البحث القديم يفلتر الصف خفياً وصندوق البحث فارغ،
        // فيظن المستخدم أن الأنماط اختفت (كما أُصلح للفلاتر
        // والانتقالات في 3.5/3.6 وبقي هنا)
        if (presetItemId != item.id) {
            presetItemId = item.id
            presetQuery = ""
            presetCategory = null
            presetCards.clear() // مستمعات البطاقات تلتقط الكتلة القديمة
            presetPreviews.clear()
            presetCardSelected.clear()
            visiblePresetIds = emptySet()
            presetSample = ""
        }
        chipViews.clear()
        swatchViews.clear()
        chipStyled.clear()
        swatchStyled.clear()
        val column = StudioUi.column(context).apply {
            setPadding(dp(14), dp(8), dp(14), dp(16))
        }
        val scroll = ScrollView(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(280)
            )
            addView(column)
        }
        val headerView = header(item)
        if (item.locked) {
            column.addView(
                StudioUi.tv(
                    context,
                    "الكتلة مقفلة — افتح القفل من الشريط فوق الخط الزمني للتحرير.",
                    13f, StudioUi.YELLOW
                ).apply { setPadding(dp(4), dp(4), dp(4), dp(8)) }
            )
        }
        addContentEditor(column, item)
        addPresetSection(column, item)
        addFontSection(column, item)
        addAnimationSection(column, item)
        column.addView(sectionTitle("التنسيق"))
        addSizeOpacitySection(column, item)
        addColorSection(column, item)
        addStyleSection(column, item)
        addPositionSection(column, item)
        addKeyframeSection(column, item)
        addTimingSection(column, item)
        addActionsSection(column, item)
        syncPoseSliders()
        return StudioUi.panelRoot(context, headerView, scroll, 280)
    }

    private fun header(item: TextItem): View {
        val row = StudioUi.row(context)
        val texts = StudioUi.column(context).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        texts.addView(StudioUi.tv(context, "أداة النص", 16f, StudioUi.TEXT, bold = true))
        texts.addView(
            StudioUi.tv(
                context,
                "تبدأ ${AudioMath.formatTime(item.startMs)} • مدتها " +
                    "${AudioMath.formatTime(item.durationMs)} • اسحبها على المعاينة والخط الزمني",
                12f, StudioUi.MUTED
            )
        )
        row.addView(texts)
        row.addView(
            StudioUi.iconButton(context, R.drawable.ic_close_24, "إغلاق اللوحة والعودة للتحرير", 48) {
                host.closePanel()
            }
        )
        return row
    }

    private fun sectionTitle(text: String): View =
        StudioUi.tv(context, text, 14f, StudioUi.ORANGE, bold = true).apply {
            setPadding(dp(4), dp(14), dp(4), dp(6))
        }

    private fun subTitle(text: String): View =
        StudioUi.tv(context, text, 13f, StudioUi.TEXT, bold = true).apply {
            setPadding(dp(4), dp(10), dp(4), dp(2))
        }

    private fun hint(text: String): View =
        StudioUi.tv(context, text, 12f, StudioUi.MUTED).apply {
            setPadding(dp(4), 0, dp(4), dp(8))
        }

    private fun chipRow(): Pair<HorizontalScrollView, LinearLayout> {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        val scroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            addView(row)
        }
        return scroll to row
    }

    /** شريحة اختيار تُحدّث خلفيتها في مكانها (بلا إعادة بناء اللوحة). */
    private fun choiceChip(
        row: LinearLayout, key: String, label: String,
        isSelected: () -> Boolean, weight: Float = 0f, onTap: () -> Unit
    ) {
        val chip = StudioUi.tv(context, label, 13f, StudioUi.TEXT, bold = true).apply {
            gravity = Gravity.CENTER
            minimumHeight = dp(48)
            setPadding(dp(14), dp(8), dp(14), dp(8))
            layoutParams = LinearLayout.LayoutParams(
                if (weight > 0f) 0 else ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, weight
            ).apply { marginEnd = dp(6); topMargin = dp(3); bottomMargin = dp(3) }
            isClickable = true
            isFocusable = true
            setOnClickListener {
                onTap()
                refreshChips()
            }
        }
        chipViews[key] = chip
        chip.setTag(R.id.tag_selected_state, isSelected)
        row.addView(chip)
        styleChip(key, chip, isSelected())
    }

    private fun styleChip(key: String, chip: TextView, selected: Boolean) {
        // كل نقرة شريحة كانت تعيد بناء خلفيات ~70 شريحة و19 لوناً
        if (chipStyled[key] == selected && chip.background != null) return
        chipStyled[key] = selected
        chip.background = StudioUi.rounded(
            if (selected) StudioUi.ORANGE else StudioUi.CARD2, 999, context
        )
        chip.setTextColor(if (selected) Color.WHITE else StudioUi.TEXT)
    }

    private fun refreshChips() {
        for ((key, chip) in chipViews) {
            @Suppress("UNCHECKED_CAST")
            val isSelected = chip.getTag(R.id.tag_selected_state) as? (() -> Boolean)
            if (isSelected != null) styleChip(key, chip, isSelected())
        }
        refreshSwatches()
    }

    // ---------- المحتوى ----------
    private fun addContentEditor(column: LinearLayout, item: TextItem) {
        column.addView(sectionTitle("النص"))
        val edit = EditText(context).apply {
            setText(item.text)
            hint = "اكتب النص هنا… (أسطر متعددة مدعومة)"
            setHintTextColor(StudioUi.MUTED)
            setTextColor(StudioUi.TEXT)
            textSize = 16f
            typeface = TextFonts.typeface(context, item.fontId)
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            gravity = Gravity.START or Gravity.TOP
            minLines = 2
            maxLines = 4
            background = StudioUi.rounded(StudioUi.CARD, 12, context)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            isEnabled = !item.locked
            filters = arrayOf(android.text.InputFilter.LengthFilter(500))
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {
                    host.beginEdit()
                }
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) { }
                override fun afterTextChanged(s: Editable?) {
                    val newText = s?.toString().orEmpty().take(500)
                    if (newText != item.text) {
                        item.text = newText
                        changed()
                        updatePresetSample(item)
                    }
                }
            })
            setOnFocusChangeListener { _, hasFocus ->
                if (!hasFocus) host.endEdit()
            }
        }
        editTextView = edit
        column.addView(edit)
        column.addView(hint("التشكيل العربي سليم في المعاينة والتصدير. النص الفارغ لا يُصدَّر."))
    }

    // ---------- مكتبة الأنماط الجاهزة (3.3) ----------
    private fun addPresetSection(column: LinearLayout, item: TextItem) {
        column.addView(sectionTitle("النمط الجاهز"))
        val search = EditText(context).apply {
            hint = "ابحث عن نمط… (مثال: ترجمة، توهج، عنوان)"
            setText(presetQuery)
            setSelection(text.length)
            setHintTextColor(StudioUi.MUTED)
            setTextColor(StudioUi.TEXT)
            textSize = 14f
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            background = StudioUi.rounded(StudioUi.CARD, 12, context)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            minimumHeight = dp(48)
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    presetQuery = s?.toString().orEmpty()
                    rebuildPresetRow(item)
                }
            })
        }
        column.addView(search)
        val (catScroll, catRow) = chipRow()
        // إعادة نقر التصنيف الحالي كانت تعيد ترتيب كل البطاقات (6.3)
        choiceChip(catRow, "presetCat:all", "الكل",
            isSelected = { presetCategory == null }) {
            if (presetCategory != null) {
                presetCategory = null
                rebuildPresetRow(item)
            }
        }
        for (cat in TextStyles.categories) {
            val count = TextStyles.CATEGORY_COUNTS[cat] ?: 0
            choiceChip(catRow, "presetCat:$cat", "$cat ($count)",
                isSelected = { presetCategory == cat }) {
                if (presetCategory != cat) {
                    presetCategory = cat
                    rebuildPresetRow(item)
                }
            }
        }
        column.addView(catScroll)
        // شبكة عمودين ظاهرة بالتمرير العمودي للوحة: الصف الأفقي كان يخفي
        // أغلب الأنماط بلا مؤشر، وازداد سوءاً مع 36 نمطاً
        val grid = StudioUi.column(context)
        presetRow = grid
        column.addView(grid)
        rebuildPresetRow(item)
        column.addView(hint("النقر يطبّق النمط فوراً على هذا النص كما تراه في البطاقة، وينعكس في التصدير."))
    }

    private fun sampleOf(item: TextItem): String =
        item.text.lineSequence().firstOrNull { it.isNotBlank() }
            ?.take(14) ?: "نصك هنا"

    /** عينة البطاقات تتبع النص أثناء الكتابة (كانت تبقى قديمة حتى إعادة فتح اللوحة). */
    private fun updatePresetSample(item: TextItem) {
        val sample = sampleOf(item)
        if (sample == presetSample) return
        presetSample = sample
        // الظاهرة في الشبكة فقط؛ المخفية بالبحث تأخذ العينة عند
        // ظهورها في rebuildPresetRow فلا تبقى قديمة
        for (id in visiblePresetIds) presetPreviews[id]?.setSample(sample)
    }

    private fun rebuildPresetRow(item: TextItem) {
        val row = presetRow ?: return
        updatePresetSample(item)
        val found = TextStyles.filter(presetCategory, presetQuery)
        val foundIds = found.mapTo(HashSet()) { it.id }
        // مجموعة ظاهرة لم تتغير (حرف بحث إضافي بنفس النتيجة، أو
        // تطبيق نمط): لا فكّ وإعادة تركيب 96 بطاقة، حدود الاختيار فقط
        if (foundIds == visiblePresetIds && row.childCount > 0) {
            refreshPresetSelection()
            return
        }
        row.removeAllViews()
        visiblePresetIds = foundIds
        if (found.isEmpty()) {
            val empty = presetEmptyView ?: StudioUi.tv(
                context, "لا نمط يطابق البحث", 13f, StudioUi.MUTED
            ).apply { setPadding(dp(8), dp(12), dp(8), dp(12)) }
                .also { presetEmptyView = it }
            (empty.parent as? ViewGroup)?.removeView(empty)
            row.addView(empty)
            return
        }
        // صفوف الشبكة تُبنى مرة وتُعاد (البحث كان يبني حتى 30 صفاً
        // و60 خلفية بطاقة مع كل حرف)
        var rowIndex = 0
        for (chunk in found.chunked(2)) {
            val gridRow = presetGridRows.getOrNull(rowIndex)
                ?: StudioUi.row(context).also { presetGridRows += it }
            rowIndex++
            gridRow.removeAllViews()
            (gridRow.parent as? ViewGroup)?.removeView(gridRow)
            row.addView(gridRow)
            for (preset in chunk) {
                val card = presetCards.getOrPut(preset.id) {
                    createPresetCard(item, preset)
                }
                presetPreviews[preset.id]?.setSample(presetSample)
                val selected = preset.matches(item)
                if (presetCardSelected[preset.id] != selected ||
                    card.background == null
                ) {
                    presetCardSelected[preset.id] = selected
                    card.background = GradientDrawable().apply {
                        cornerRadius = dp(12).toFloat()
                        setColor(StudioUi.CARD)
                        setStroke(
                            dp(if (selected) 3 else 1),
                            if (selected) StudioUi.ORANGE else StudioUi.CARD2
                        )
                    }
                }
                gridRow.addView(card)
            }
            if (chunk.size == 1) {
                val spacer = presetSpacer ?: View(context).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
                    )
                }.also { presetSpacer = it }
                (spacer.parent as? ViewGroup)?.removeView(spacer)
                gridRow.addView(spacer)
            }
        }
    }

    private fun createPresetCard(item: TextItem, preset: TextStyles.Preset): LinearLayout {
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
            ).apply { marginEnd = dp(8); topMargin = dp(4); bottomMargin = dp(4) }
            setPadding(dp(6), dp(6), dp(6), dp(6))
            isClickable = true
            isFocusable = true
            contentDescription = "نمط ${preset.name} (${preset.category})"
            setOnClickListener { applyPreset(item, preset) }
        }
        val preview = PresetPreviewView(context, preset, presetSample)
        presetPreviews[preset.id] = preview
        card.addView(preview.apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(58)
            )
        })
        card.addView(StudioUi.tv(context, preset.name, 12f, StudioUi.TEXT, bold = true)
            .apply { gravity = Gravity.CENTER; setPadding(0, dp(4), 0, 0) })
        card.addView(StudioUi.tv(context, preset.category, 11f, StudioUi.MUTED)
            .apply { gravity = Gravity.CENTER })
        return card
    }

    private fun applyPreset(item: TextItem, preset: TextStyles.Preset) {
        if (item.locked) {
            host.toast("الكتلة مقفلة — افتح القفل أولاً")
            return
        }
        if (preset.matches(item)) return // لا خطوة تراجع فارغة
        host.beginEdit()
        preset.applyTo(item)
        changed()
        host.endEdit()
        editTextView?.typeface = TextFonts.typeface(context, item.fontId)
        refreshChips()
        refreshStyleSliders(item)
        syncPoseSliders()
        rebuildPresetRow(item)
    }

    /** مزامنة منزلقات التنسيق بعد تطبيق نمط (قيمها الأولية من قبل التطبيق). */
    private fun refreshStyleSliders(item: TextItem) {
        strokeSlider?.seekBar?.progress = (item.strokeWidthFrac * 100).roundToInt()
        shadowSlider?.seekBar?.progress = (item.shadowBlurFrac * 100).roundToInt()
        lineSpacingSlider?.seekBar?.progress =
            ((item.lineSpacing - 0.8f) * 100).roundToInt()
        bgAlphaSlider?.seekBar?.progress =
            ((item.bgColor ushr 24) * 100f / 255f).roundToInt()
        scaleXSlider?.seekBar?.progress = ((item.textScaleX - 0.7f) * 100).roundToInt()
        skewSlider?.seekBar?.progress = ((item.skewX + 0.3f) * 100).roundToInt()
        letterSpacingSlider?.seekBar?.progress = (item.letterSpacingEm * 100).roundToInt()
    }

    /** معاينة نمط مرسومة بمحرك رسم النص نفسه (حد/ظل/خلفية/ميلان حقيقية). */
    private class PresetPreviewView(
        context: Context,
        private val preset: TextStyles.Preset,
        sample: String
    ) : View(context) {
        private val previewItem = preset.previewItem(sample)

        companion object {
            // وضع ثابت: كان يُخصص مع كل رسم بطاقة أثناء التمرير
            private val CENTER_POSE = TextMath.Pose(0.5f, 0.5f, 1f, 0f, 1f)
        }

        fun setSample(sample: String) {
            if (previewItem.text == sample) return
            previewItem.text = sample
            invalidate()
        }
        override fun onDraw(canvas: android.graphics.Canvas) {
            super.onDraw(canvas)
            val fontPx = (height * preset.sizeFrac * 6f)
                .coerceIn(height * 0.2f, height * 0.55f)
            TextRenderer.draw(
                context, canvas, previewItem,
                width / 2f, height / 2f, fontPx, CENTER_POSE, 1f
            )
        }
    }

    // ---------- الخط ----------
    private fun addFontSection(column: LinearLayout, item: TextItem) {
        column.addView(sectionTitle("الخط"))
        val (scroll, row) = chipRow()
        for (choice in TextFonts.choices) {
            choiceChip(row, "font:${choice.id}", choice.label,
                isSelected = { item.fontId == choice.id }) {
                if (item.locked || item.fontId == choice.id) return@choiceChip
                host.beginEdit()
                item.fontId = choice.id
                editTextView?.typeface = TextFonts.typeface(context, choice.id)
                changed()
                host.endEdit()
            }
        }
        column.addView(scroll)
        column.addView(
            hint("Cairo وRoboto مدمجان في التطبيق؛ باقي الخطوط من النظام وحروفها العربية من خط النظام الاحتياطي. المائل والعريض أوزان من الخط نفسه لا خطوط جديدة.")
        )
    }

    // ---------- الحجم والشفافية ----------
    private fun addSizeOpacitySection(column: LinearLayout, item: TextItem) {
        column.addView(subTitle("الحجم والشفافية"))
        sizeSlider = StudioUi.sliderRow(
            context, "حجم الخط", 340, 45,
            format = { String.format(java.util.Locale.US, "%.1f%%", (it + 10) / 10f) },
            onStart = { host.beginEdit() },
            onChange = { value ->
                if (!item.locked) {
                    TextOps.setEffectiveSize(item, offsetOf(item), (value + 10) / 1000f)
                    changed()
                }
            },
            onStop = { host.endEdit() },
        enabled = !item.locked
        )
        column.addView(sizeSlider!!.root)
        opacitySlider = StudioUi.sliderRow(
            context, "الشفافية", 100, 100,
            format = { "$it%" },
            onStart = { host.beginEdit() },
            onChange = { value ->
                if (!item.locked) {
                    TextOps.applyPoseEdit(item, offsetOf(item), opacity = value / 100f)
                    changed()
                    updateOpacityWarning(value)
                }
            },
            onStop = { host.endEdit() },
        enabled = !item.locked
        )
        column.addView(opacitySlider!!.root)
        opacityWarning = StudioUi.tv(
            context,
            "⚠ الشفافية 0%: النص مخفي في التصدير، ويظهر بحد أدنى أثناء التحرير فقط مع إطار تحديد.",
            12f, StudioUi.DANGER
        ).apply {
            setPadding(dp(4), dp(2), dp(4), dp(4))
            visibility = View.GONE
        }
        column.addView(opacityWarning)
        if (item.keyframes.isNotEmpty()) {
            column.addView(
                hint("توجد كي فريم: الحجم/الشفافية/الموضع تُكتب في نقطة عند رأس التشغيل (كي فريم تلقائي).")
            )
        }
    }

    private fun updateOpacityWarning(percent: Int) {
        opacityWarning?.visibility = if (percent == 0) View.VISIBLE else View.GONE
    }

    // ---------- الألوان ----------
    private fun addColorSection(column: LinearLayout, item: TextItem) {
        column.addView(subTitle("الألوان"))
        val (targetScroll, targetRow) = chipRow()
        val targets = listOf(
            "text" to "لون النص", "stroke" to "الحد",
            "shadow" to "الظل", "bg" to "الخلفية"
        )
        for ((key, label) in targets) {
            choiceChip(targetRow, "target:$key", label,
                isSelected = { colorTarget == key }) {
                colorTarget = key
            }
        }
        column.addView(targetScroll)
        val (swatchScroll, swatchRow) = chipRow()
        for (color in palette) {
            val swatch = TextView(context).apply {
                gravity = Gravity.CENTER
                text = if (color == 0) "✕" else ""
                setTextColor(StudioUi.DANGER)
                textSize = 16f
                layoutParams = LinearLayout.LayoutParams(dp(48), dp(48)).apply {
                    marginEnd = dp(7); topMargin = dp(5); bottomMargin = dp(5)
                }
                isClickable = true
                isFocusable = true
                setOnClickListener { applyColor(item, color) }
            }
            swatchViews[color] = swatch
            swatchRow.addView(swatch)
        }
        column.addView(swatchScroll)
        refreshSwatches()
        column.addView(hint("✕ تعني بلا حد/ظل/خلفية بحسب الهدف المختار."))
        // شفافية الخلفية
        bgAlphaSlider = StudioUi.sliderRow(
                context, "شفافية الخلفية", 100,
                ((item.bgColor ushr 24) * 100f / 255f).roundToInt(),
                format = { "$it%" },
                onStart = { host.beginEdit() },
                onChange = { value ->
                    if (!item.locked) {
                        val rgb = if (item.bgColor == 0) 0x000000 else item.bgColor and 0x00FFFFFF
                        item.bgColor = ((value * 255 / 100) shl 24) or rgb
                        changed()
                        refreshSwatches()
                    }
                },
                onStop = { host.endEdit() },
            enabled = !item.locked
            )
        column.addView(bgAlphaSlider!!.root)
    }

    private fun currentTargetColor(item: TextItem): Int = when (colorTarget) {
        "stroke" -> item.strokeColor
        "shadow" -> if (item.shadowEnabled) item.shadowColor else 0
        "bg" -> if ((item.bgColor ushr 24) == 0) 0 else item.bgColor or 0xFF000000.toInt()
        else -> item.color
    }

    private fun refreshSwatches() {
        val item = currentItem ?: return
        val selected = currentTargetColor(item)
        for ((color, view) in swatchViews) {
            val isSel = color == selected ||
                (color != 0 && (color and 0x00FFFFFF) == (selected and 0x00FFFFFF) &&
                    selected != 0)
            // منزلق شفافية الخلفية كان يعيد بناء 19 خلفية مع كل نبضة
            if (swatchStyled[color] == isSel && view.background != null) continue
            swatchStyled[color] = isSel
            view.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(if (color == 0) StudioUi.CARD2 else color)
                setStroke(
                    dp(if (isSel) 3 else 1),
                    if (isSel) StudioUi.ORANGE else 0xFF555560.toInt()
                )
            }
        }
    }

    private fun applyColor(item: TextItem, color: Int) {
        if (item.locked) {
            host.toast("الكتلة مقفلة — افتح القفل أولاً")
            return
        }
        if (colorTarget == "text" && color == 0) {
            host.toast("لون النص لا يكون شفافاً — استخدم منزلق الشفافية")
            return
        }
        // نقر اللون الحالي نفسه كان يصنع خطوة تراجع فارغة (4.5)
        val already = when (colorTarget) {
            "stroke" -> item.strokeColor == color
            "shadow" -> if (color == 0) !item.shadowEnabled
                else item.shadowEnabled && item.shadowColor == color
            "bg" -> if (color == 0) item.bgColor == 0
                else (item.bgColor ushr 24) > 0 &&
                    (item.bgColor and 0x00FFFFFF) == (color and 0x00FFFFFF)
            else -> item.color == color
        }
        if (already) return
        host.beginEdit()
        when (colorTarget) {
            "stroke" -> item.strokeColor = color
            "shadow" -> {
                if (color == 0) {
                    item.shadowEnabled = false
                } else {
                    item.shadowEnabled = true
                    item.shadowColor = color
                }
            }
            "bg" -> {
                item.bgColor = if (color == 0) 0 else {
                    val alpha = (item.bgColor ushr 24).takeIf { it > 0 } ?: 0xB3
                    (alpha shl 24) or (color and 0x00FFFFFF)
                }
            }
            else -> item.color = color
        }
        changed()
        host.endEdit()
        refreshChips()
    }

    // ---------- حد/ظل/محاذاة/تباعد ----------
    private fun addStyleSection(column: LinearLayout, item: TextItem) {
        column.addView(subTitle("الحد والظل والمحاذاة"))
        strokeSlider = StudioUi.sliderRow(
                context, "سماكة الحد", 40, (item.strokeWidthFrac * 100).roundToInt(),
                format = { "$it%" },
                onStart = { host.beginEdit() },
                onChange = { value ->
                    if (!item.locked) {
                        item.strokeWidthFrac = value / 100f
                        if (value > 0 && item.strokeColor == 0) {
                            item.strokeColor = 0xFF000000.toInt()
                        }
                        changed()
                    }
                },
                onStop = { host.endEdit(); refreshSwatches() },
            enabled = !item.locked
            )
        column.addView(strokeSlider!!.root)
        shadowSlider = StudioUi.sliderRow(
                context, "تمويه الظل", 50, (item.shadowBlurFrac * 100).roundToInt(),
                format = { "$it%" },
                onStart = { host.beginEdit() },
                onChange = { value ->
                    if (!item.locked) {
                        item.shadowBlurFrac = value / 100f
                        if (value > 0) {
                            item.shadowEnabled = true
                            // لون ظل شفاف (مسودة خارجية) كان يفعّل
                            // ظلاً لا يُرى أبداً مهما حُرّك المنزلق
                            if ((item.shadowColor ushr 24) == 0) {
                                item.shadowColor = 0xAA000000.toInt()
                            }
                        }
                        changed()
                    }
                },
                onStop = { host.endEdit(); refreshSwatches() },
            enabled = !item.locked
            )
        column.addView(shadowSlider!!.root)
        val (alignScroll, alignRow) = chipRow()
        val aligns = listOf("right" to "يمين", "center" to "وسط", "left" to "يسار")
        for ((key, label) in aligns) {
            choiceChip(alignRow, "align:$key", label,
                isSelected = { item.align == key }) {
                if (item.locked || item.align == key) return@choiceChip
                host.beginEdit()
                item.align = key
                changed()
                host.endEdit()
            }
        }
        column.addView(alignScroll)
        lineSpacingSlider = StudioUi.sliderRow(
                context, "تباعد الأسطر", 120, ((item.lineSpacing - 0.8f) * 100).roundToInt(),
                format = {
                    String.format(java.util.Locale.US, "%.2f", 0.8f + it / 100f)
                },
                onStart = { host.beginEdit() },
                onChange = { value ->
                    if (!item.locked) {
                        item.lineSpacing = 0.8f + value / 100f
                        changed()
                    }
                },
                onStop = { host.endEdit() },
            enabled = !item.locked
            )
        column.addView(lineSpacingSlider!!.root)
        // عرض الحروف والميلان وتباعد الحروف: تنسيق من الخط نفسه (3.3)
        scaleXSlider = StudioUi.sliderRow(
            context, "عرض الحروف", 60, ((item.textScaleX - 0.7f) * 100).roundToInt(),
            format = { "${it + 70}%" },
            onStart = { host.beginEdit() },
            onChange = { value ->
                if (!item.locked) {
                    item.textScaleX = 0.7f + value / 100f
                    changed()
                }
            },
            onStop = { host.endEdit() },
            enabled = !item.locked
        )
        column.addView(scaleXSlider!!.root)
        skewSlider = StudioUi.sliderRow(
            context, "ميلان الحروف", 60, ((item.skewX + 0.3f) * 100).roundToInt(),
            format = { "${it - 30}" },
            onStart = { host.beginEdit() },
            onChange = { value ->
                if (!item.locked) {
                    item.skewX = value / 100f - 0.3f
                    changed()
                }
            },
            onStop = { host.endEdit() },
            enabled = !item.locked
        )
        column.addView(skewSlider!!.root)
        letterSpacingSlider = StudioUi.sliderRow(
            context, "تباعد الحروف", 30, (item.letterSpacingEm * 100).roundToInt(),
            format = { "$it" },
            onStart = { host.beginEdit() },
            onChange = { value ->
                if (!item.locked) {
                    item.letterSpacingEm = value / 100f
                    changed()
                }
            },
            onStop = { host.endEdit() },
            enabled = !item.locked
        )
        column.addView(letterSpacingSlider!!.root)
        column.addView(hint("تباعد الحروف يعمل على الحروف اللاتينية فقط؛ مع العربية يُلغى تلقائياً حتى لا ينكسر وصل الحروف."))
    }

    // ---------- الموضع والدوران ----------
    private fun addPositionSection(column: LinearLayout, item: TextItem) {
        column.addView(subTitle("الموضع والدوران"))
        column.addView(
            hint("اسحب النص على المعاينة، واقرص بإصبعين أو اسحب مقبض زاوية للحجم والتدوير. المنزلقات تتزامن مع اللمس.")
        )
        xSlider = StudioUi.sliderRow(
            context, "الموضع الأفقي", 200, 100,
            format = { "${it - 50}%" },
            onStart = { host.beginEdit() },
            onChange = { value ->
                if (!item.locked) {
                    TextOps.applyPoseEdit(item, offsetOf(item), xFrac = (value - 50) / 100f)
                    changed()
                }
            },
            onStop = { host.endEdit() },
        enabled = !item.locked
        )
        column.addView(xSlider!!.root)
        ySlider = StudioUi.sliderRow(
            context, "الموضع العمودي", 200, 100,
            format = { "${it - 50}%" },
            onStart = { host.beginEdit() },
            onChange = { value ->
                if (!item.locked) {
                    TextOps.applyPoseEdit(item, offsetOf(item), yFrac = (value - 50) / 100f)
                    changed()
                }
            },
            onStop = { host.endEdit() },
        enabled = !item.locked
        )
        column.addView(ySlider!!.root)
        rotationSlider = StudioUi.sliderRow(
            context, "الدوران", 720, 360,
            format = { "${it - 360}°" },
            onStart = { host.beginEdit() },
            onChange = { value ->
                if (!item.locked) {
                    TextOps.applyPoseEdit(
                        item, offsetOf(item), rotationDeg = (value - 360).toFloat()
                    )
                    changed()
                }
            },
            onStop = { host.endEdit() },
        enabled = !item.locked
        )
        column.addView(rotationSlider!!.root)
        val centerRow = StudioUi.row(context)
        centerRow.addView(StudioUi.pill(context, "توسيط أفقياً") {
            if (!item.locked &&
                kotlin.math.abs(TextMath.basePoseAt(item, offsetOf(item)).xFrac - 0.5f) > 0.001f
            ) {
                host.beginEdit()
                TextOps.applyPoseEdit(item, offsetOf(item), xFrac = 0.5f)
                changed(); host.endEdit(); syncPoseSliders()
            }
        })
        centerRow.addView(StudioUi.pill(context, "تصفير الدوران") {
            if (!item.locked &&
                kotlin.math.abs(TextMath.basePoseAt(item, offsetOf(item)).rotationDeg) > 0.001f
            ) {
                host.beginEdit()
                TextOps.applyPoseEdit(item, offsetOf(item), rotationDeg = 0f)
                changed(); host.endEdit(); syncPoseSliders()
            }
        })
        column.addView(centerRow)
    }

    /** مزامنة منزلقات الوضع مع الوضع الفعلي عند رأس التشغيل (بعد لمس/بحث). */
    fun syncPoseSliders() {
        val item = currentItem ?: return
        val offset = offsetOf(item)
        val pose = TextMath.basePoseAt(item, offset)
        // حجم فعّال فوق سقف المنزلق (تكبير كي فريم): وسّع المدى بدل قصّه
        // فيقفز الحجم نزولاً عند أول لمس للمنزلق
        val sizeProgress = (TextMath.effectiveSizeFrac(item, offset) * 1000 - 10)
            .roundToInt().coerceAtLeast(0)
        sizeSlider?.let { slider ->
            if (sizeProgress > slider.seekBar.max) slider.seekBar.max = sizeProgress
            slider.seekBar.progress = sizeProgress
        }
        val opacityPct = (pose.opacity * 100).roundToInt().coerceIn(0, 100)
        opacitySlider?.seekBar?.progress = opacityPct
        updateOpacityWarning(opacityPct)
        xSlider?.seekBar?.progress = (pose.xFrac * 100 + 50).roundToInt().coerceIn(0, 200)
        ySlider?.seekBar?.progress = (pose.yFrac * 100 + 50).roundToInt().coerceIn(0, 200)
        rotationSlider?.seekBar?.progress =
            (pose.rotationDeg + 360).roundToInt().coerceIn(0, 720)
        val durationProgress = ((item.durationMs - 200) / 100).toInt().coerceAtLeast(0)
        durationSlider?.let { slider ->
            if (durationProgress > slider.seekBar.max) slider.seekBar.max = durationProgress
            slider.seekBar.progress = durationProgress
        }
    }

    // ---------- الحركة ----------
    private fun addAnimationSection(column: LinearLayout, item: TextItem) {
        column.addView(sectionTitle("الحركة"))
        val inOptions = listOf(
            "none" to "بلا", "fade" to "تلاشي", "slide_up" to "من الأسفل",
            "slide_down" to "من الأعلى", "slide_left" to "من اليمين",
            "slide_right" to "من اليسار", "zoom" to "تكبير",
            "pop" to "نبضة", "bounce_drop" to "سقوط مرتد", "spin" to "دوران",
            "rise_fade" to "صعود وتلاشي", "shrink" to "من كبير",
            "swing" to "تأرجح", "shake" to "اهتزاز", "elastic" to "مرن",
            "spiral" to "حلزوني", "drift" to "انجراف قطري",
            "wave" to "موجة", "tilt" to "ميلان منزلق", "punch" to "اندفاع",
            "flip" to "انكماش وعودة", "arc" to "قوس", "roll" to "تدحرج",
            "heartbeat" to "نبض قلب", "zigzag" to "متعرج",
            "orbit" to "مدار", "swoop" to "انقضاض",
            "hang" to "تعليق", "breathe" to "تنفس",
            "stamp" to "ختم", "boomerang" to "عودة قوسية",
            "twirl_drop" to "هبوط دوّار", "fold" to "انبساط",
            "comet" to "مذنّب", "jelly" to "هلامي",
            "tornado" to "إعصار", "whip" to "سوط"
        )
        column.addView(StudioUi.tv(context, "الدخول", 13f, StudioUi.TEXT, bold = true)
            .apply { setPadding(dp(4), dp(2), dp(4), 0) })
        // شبكة 3 أعمدة: الصف الأفقي كان يخفي أغلب الحركات
        for (chunk in inOptions.chunked(3)) {
            val gridRow = StudioUi.row(context)
            for ((key, label) in chunk) {
                choiceChip(gridRow, "animIn:$key", label,
                    isSelected = { item.animIn == key }, weight = 1f) {
                    if (item.locked) return@choiceChip
                    // حركة مختارة أصلاً بمدة صفر (صُفّرت بالمنزلق) كان
                    // نقرها مجدداً لا يصلحها ولا يعاين شيئاً (5.7)
                    if (item.animIn != key ||
                        (key != "none" && item.animInMs == 0L)
                    ) {
                        host.beginEdit()
                        item.animIn = key
                        if (key != "none" && item.animInMs == 0L) {
                            item.animInMs = 500L
                            // المنزلق كان يبقى يعرض 0.0ث والحركة تعمل 0.5ث
                            animInDurationSlider?.seekBar?.progress = 5
                        }
                        changed()
                        host.endEdit()
                    }
                    if (key != "none") host.previewTextAnim(item, entering = true)
                }
            }
            column.addView(gridRow)
        }
        animInDurationSlider = StudioUi.sliderRow(
                context, "مدة الدخول", 50, (item.animInMs / 100f).roundToInt(),
                format = { String.format(java.util.Locale.US, "%.1f ث", it / 10f) },
                onStart = { host.beginEdit() },
                onChange = { value ->
                    if (!item.locked) {
                        item.animInMs = value * 100L
                        changed()
                    }
                },
                onStop = { host.endEdit() },
            enabled = !item.locked
            )
        column.addView(animInDurationSlider!!.root)
        val outOptions = listOf(
            "none" to "بلا", "fade" to "تلاشي", "slide_down" to "إلى الأسفل",
            "slide_up" to "إلى الأعلى", "slide_right" to "إلى اليمين",
            "slide_left" to "إلى اليسار", "zoom" to "تصغير",
            "pop" to "نبضة خروج", "bounce_drop" to "سقوط مرتد", "spin" to "دوران",
            "rise_fade" to "صعود وتلاشي", "shrink" to "إلى كبير",
            "swing" to "تأرجح", "shake" to "اهتزاز", "elastic" to "مرن",
            "spiral" to "حلزوني", "drift" to "انجراف قطري",
            "wave" to "موجة", "tilt" to "ميلان منزلق", "punch" to "اندفاع",
            "flip" to "انكماش وعودة", "arc" to "قوس", "roll" to "تدحرج",
            "heartbeat" to "نبض قلب", "zigzag" to "متعرج",
            "orbit" to "مدار", "swoop" to "انقضاض",
            "hang" to "تعليق", "breathe" to "تنفس",
            "stamp" to "ختم", "boomerang" to "عودة قوسية",
            "twirl_drop" to "هبوط دوّار", "fold" to "انبساط",
            "comet" to "مذنّب", "jelly" to "هلامي",
            "tornado" to "إعصار", "whip" to "سوط"
        )
        column.addView(StudioUi.tv(context, "الخروج", 13f, StudioUi.TEXT, bold = true)
            .apply { setPadding(dp(4), dp(6), dp(4), 0) })
        for (chunk in outOptions.chunked(3)) {
            val gridRow = StudioUi.row(context)
            for ((key, label) in chunk) {
                choiceChip(gridRow, "animOut:$key", label,
                    isSelected = { item.animOut == key }, weight = 1f) {
                    if (item.locked) return@choiceChip
                    if (item.animOut != key ||
                        (key != "none" && item.animOutMs == 0L)
                    ) {
                        host.beginEdit()
                        item.animOut = key
                        if (key != "none" && item.animOutMs == 0L) {
                            item.animOutMs = 500L
                            animOutDurationSlider?.seekBar?.progress = 5
                        }
                        changed()
                        host.endEdit()
                    }
                    if (key != "none") host.previewTextAnim(item, entering = false)
                }
            }
            column.addView(gridRow)
        }
        animOutDurationSlider = StudioUi.sliderRow(
                context, "مدة الخروج", 50, (item.animOutMs / 100f).roundToInt(),
                format = { String.format(java.util.Locale.US, "%.1f ث", it / 10f) },
                onStart = { host.beginEdit() },
                onChange = { value ->
                    if (!item.locked) {
                        item.animOutMs = value * 100L
                        changed()
                    }
                },
                onStop = { host.endEdit() },
            enabled = !item.locked
            )
        column.addView(animOutDurationSlider!!.root)
        column.addView(hint("اختيار أي حركة يشغّلها فوراً في المعاينة، ونفسها تُصدَّر كما تُرى."))
    }

    // ---------- الكي فريم ----------
    private fun addKeyframeSection(column: LinearLayout, item: TextItem) {
        column.addView(sectionTitle("كي فريم النص ◆"))
        keyframeInfo = StudioUi.tv(context, "", 12f, StudioUi.MUTED).apply {
            setPadding(dp(4), 0, dp(4), dp(8))
        }
        column.addView(keyframeInfo)
        val row = StudioUi.row(context)
        row.addView(StudioUi.pill(context, "◆ إضافة/تحديث عند رأس التشغيل", bg = StudioUi.ORANGE) {
            host.addTextKeyframe(item)
            refreshKeyframes()
            syncPoseSliders()
        })
        row.addView(StudioUi.pill(context, "حذف الأقرب") {
            if (item.locked) {
                host.toast("الكتلة مقفلة — افتح القفل أولاً")
            } else {
                host.beginEdit()
                if (TextOps.removeKeyframeNear(item, offsetOf(item))) {
                    changed(); host.endEdit()
                    refreshKeyframes(); syncPoseSliders()
                } else {
                    // فشل الحذف كان يترك معاملة التراجع مفتوحة (6.3):
                    // لقطة عبثية ومكدس إعادة ممسوح وتعديلات لاحقة
                    // تلتصق بلقطتها وحفظ مؤجل
                    host.endEdit()
                    host.toast("لا نقطة قريبة من رأس التشغيل")
                }
            }
        })
        column.addView(row)
        val (scroll, chips) = chipRow()
        keyframeRow = chips
        column.addView(scroll)
        refreshKeyframes()
    }

    fun refreshKeyframes() {
        val item = currentItem ?: return
        val row = keyframeRow ?: return
        row.removeAllViews()
        keyframeInfo?.text = if (item.keyframes.isEmpty()) {
            "حرّك رأس التشغيل داخل الكتلة وأضف نقطة، ثم حرّك الرأس وغيّر الموضع/الحجم/الدوران/الشفافية — تُستوفى الحركة بين النقاط في المعاينة والتصدير. اسحب العلامات ◆ على كتلة الخط الزمني لنقلها زمناً."
        } else {
            "${item.keyframes.size} نقطة — اضغط نقطة للانتقال إليها. التحرير عند رأس التشغيل يكتب في نقطة هناك."
        }
        for (kf in item.keyframes) {
            val chip = StudioUi.pill(
                context,
                "◆ ${AudioMath.formatTime(item.startMs + kf.offsetMs)}",
                bg = StudioUi.CARD2
            ) {
                host.seekTo(item.startMs + kf.offsetMs)
                syncPoseSliders()
            }
            row.addView(chip)
        }
        if (item.keyframes.isNotEmpty()) {
            row.addView(StudioUi.pill(context, "مسح الكل", bg = StudioUi.DANGER) {
                if (item.locked) {
                    host.toast("الكتلة مقفلة — افتح القفل أولاً")
                } else {
                    host.beginEdit()
                    // ثبّت الوضع الحالي عند رأس التشغيل قيماً أساسية قبل المسح
                    val pose = TextMath.basePoseAt(item, offsetOf(item))
                    item.xFrac = pose.xFrac
                    item.yFrac = pose.yFrac
                    item.rotationDeg = pose.rotationDeg
                    item.opacity = pose.opacity
                    item.sizeFrac = (item.sizeFrac * pose.scale).coerceIn(0.01f, 0.35f)
                    item.keyframes.clear()
                    changed(); host.endEdit()
                    refreshKeyframes(); syncPoseSliders()
                }
            })
        }
    }

    // ---------- التوقيت والإجراءات ----------
    private fun addTimingSection(column: LinearLayout, item: TextItem) {
        column.addView(sectionTitle("التوقيت"))
        column.addView(
            hint("اسحب الكتلة على مسار النص لنقلها، واسحب حوافها لقص المدة. البداية ${AudioMath.formatTime(item.startMs)}.")
        )
        // مدى يغطي مدة الكتلة الحالية مهما طالت (قص الخط الزمني قد يمدّها
        // لدقائق): سقف ثابت 20ث كان يقفز بالمدة نزولاً عند أول لمس
        val durationMax = maxOf(198, ((item.durationMs - 200) / 100).toInt())
        durationSlider = StudioUi.sliderRow(
            context, "المدة", durationMax,
            ((item.durationMs - 200) / 100).toInt().coerceIn(0, durationMax),
            format = { String.format(java.util.Locale.US, "%.1f ث", (it * 100 + 200) / 1000f) },
            onStart = { host.beginEdit() },
            onChange = { value ->
                if (!item.locked) {
                    TextOps.setDuration(item, value * 100L + 200L)
                    changed(structural = true)
                }
            },
            onStop = { host.endEdit(); refreshKeyframes() },
            enabled = !item.locked
        )
        column.addView(durationSlider!!.root)
    }

    private fun addActionsSection(column: LinearLayout, item: TextItem) {
        column.addView(sectionTitle("إجراءات"))
        val row = StudioUi.row(context)
        row.addView(StudioUi.pill(context, "تقسيم عند رأس التشغيل") { host.splitText(item) })
        row.addView(StudioUi.pill(context, "تكرار") { host.duplicateText(item) })
        column.addView(row)
        val row2 = StudioUi.row(context).apply { setPadding(0, dp(8), 0, 0) }
        row2.addView(
            StudioUi.pill(
                context, if (item.locked) "فتح القفل" else "قفل",
                bg = if (item.locked) StudioUi.YELLOW else StudioUi.CARD2,
                color = if (item.locked) Color.BLACK else StudioUi.TEXT
            ) { host.toggleLockText(item) }
        )
        row2.addView(StudioUi.pill(context, "حذف النص", bg = StudioUi.DANGER) {
            host.deleteText(item)
        })
        column.addView(row2)
    }
}
