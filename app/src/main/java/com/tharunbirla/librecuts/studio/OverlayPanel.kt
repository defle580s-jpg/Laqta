package com.tharunbirla.librecuts.studio

import android.content.Context
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.tharunbirla.librecuts.R
import java.util.Locale
import kotlin.math.roundToInt

/**
 * لوحتا التراكب (1.9): إضافة (ملصقات مرسومة بأسماء وصفية
 * وصورة/فيديو PiP/GIF من الجهاز) وتحرير كتلة (لون ملصق،
 * موضع/حجم/دوران/شفافية بقيم ظاهرة متزامنة مع لمس المعاينة،
 * قصّ التراكب، قناع، كروما بوصف صادق، مزج، حركة دخول/خروج،
 * كي فريم، صوت PiP، توقيت وإجراءات). القفل يعطّل التحرير.
 */
class OverlayPanel(
    private val context: Context,
    private val host: Host
) {

    interface Host {
        fun currentProject(): StudioProject
        fun playheadMs(): Long
        fun beginEdit()
        /** تغيّر تراكب: تحديث معاينة/خط زمني/مشغلات PiP/حفظ. */
        fun changedOverlay(structural: Boolean = false)
        fun endEdit()
        fun toast(message: String)
        fun closePanel()
        fun refreshOverlayPanel()
        fun showOverlayAddPanel()
        fun addSticker(stickerId: String)
        fun addLottie(lottieId: String)
        /** image | video | gif */
        fun pickOverlayMedia(kind: String)
        fun splitOverlay(item: OverlayItem)
        fun duplicateOverlay(item: OverlayItem)
        fun deleteOverlay(item: OverlayItem)
        fun toggleLockOverlay(item: OverlayItem)
        fun addOverlayKeyframe(item: OverlayItem)
        fun reorderOverlay(item: OverlayItem, forward: Boolean)
    }

    private fun dp(v: Int) = StudioUi.dp(context, v)

    private var currentItem: OverlayItem? = null
    private var sizeSlider: StudioUi.SliderRow? = null
    private var opacitySlider: StudioUi.SliderRow? = null
    private var xSlider: StudioUi.SliderRow? = null
    private var ySlider: StudioUi.SliderRow? = null
    private var rotationSlider: StudioUi.SliderRow? = null
    private var opacityWarning: TextView? = null
    private var keyframeInfo: TextView? = null
    private var cropSliders: List<StudioUi.SliderRow> = emptyList()

    private val palette = listOf(
        0xFFFF7A1A.toInt(), 0xFFFFC24D.toInt(), 0xFFE5484D.toInt(),
        0xFFFF5C8A.toInt(), 0xFFB388FF.toInt(), 0xFF4D7CFE.toInt(),
        0xFF35C4DC.toInt(), 0xFF35C48D.toInt(), 0xFF00C853.toInt(),
        0xFFFFFFFF.toInt(), 0xFFB8B4C0.toInt(), 0xFF000000.toInt()
    )

    private fun scrollColumn(heightDp: Int = 290):
        Pair<ScrollView, LinearLayout> {
        val column = StudioUi.column(context).apply {
            setPadding(dp(14), dp(8), dp(14), dp(16))
        }
        val scroll = ScrollView(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(heightDp)
            )
            addView(column)
        }
        return scroll to column
    }

    private fun sectionTitle(text: String): View =
        StudioUi.tv(context, text, 14f, StudioUi.ORANGE, bold = true)
            .apply { setPadding(dp(4), dp(14), dp(4), dp(6)) }

    private fun hint(text: String): View =
        StudioUi.tv(context, text, 12f, StudioUi.MUTED)
            .apply { setPadding(dp(4), 0, dp(4), dp(8)) }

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

    private fun chip(
        row: LinearLayout, label: String, selected: Boolean,
        onTap: () -> Unit
    ) {
        row.addView(
            StudioUi.tv(context, label, 13f, StudioUi.TEXT, bold = true)
                .apply {
                    gravity = Gravity.CENTER
                    minimumHeight = dp(48)
                    setPadding(dp(14), dp(13), dp(14), dp(13))
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply {
                        marginEnd = dp(6); topMargin = dp(3)
                        bottomMargin = dp(3)
                    }
                    background = StudioUi.rounded(
                        if (selected) StudioUi.ORANGE else StudioUi.CARD2,
                        999, context
                    )
                    setTextColor(if (selected) Color.WHITE else StudioUi.TEXT)
                    isClickable = true
                    isFocusable = true
                    setOnClickListener { onTap() }
                }
        )
    }

    private fun header(
        title: String, subtitle: String
    ): View {
        val row = StudioUi.row(context)
        val texts = StudioUi.column(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
            )
        }
        texts.addView(
            StudioUi.tv(context, title, 16f, StudioUi.TEXT, bold = true)
        )
        texts.addView(
            StudioUi.tv(context, subtitle, 12f, StudioUi.MUTED).apply {
                maxLines = 2
                ellipsize = android.text.TextUtils.TruncateAt.END
            }
        )
        row.addView(texts)
        row.addView(
            StudioUi.iconButton(context, R.drawable.ic_close_24, "إغلاق اللوحة والعودة للتحرير", 48) {
                host.closePanel()
            }
        )
        return row
    }

    // ---------- لوحة الإضافة ----------
    fun addPanel(): View {
        currentItem = null
        val (scroll, column) = scrollColumn()
        val headerView = header(
            "الملصقات والتراكب",
            "تُضاف عند رأس التشغيل فوق الفيديو وتحت النص"
        )
        column.addView(sectionTitle("من الجهاز"))
        val (mediaScroll, mediaRow) = chipRow()
        chip(mediaRow, "🖼 صورة", false) { host.pickOverlayMedia("image") }
        chip(mediaRow, "🎬 فيديو صورة داخل صورة", false) {
            host.pickOverlayMedia("video")
        }
        chip(mediaRow, "GIF صورة متحركة", false) {
            host.pickOverlayMedia("gif")
        }
        column.addView(mediaScroll)
        column.addView(
            hint(
                "الفيديو يأتي بصوته (مستوى/كتم من لوحته). GIF يعمل " +
                    "متحركاً في المعاينة (أندرويد 9+) والتصدير؛ " +
                    "توقيته عند السحب تقريبي وكرومته/مزجه في " +
                    "التصدير فقط."
            )
        )
        // ملصقات متحركة Lottie ‏7.2 (15، رخص موثقة في الأصول)
        column.addView(sectionTitle("ملصقات متحركة"))
        val (lottieScroll, lottieRow) = chipRow()
        for (def in LottieCatalog.ITEMS) {
            lottieRow.addView(lottieButton(def))
        }
        column.addView(lottieScroll)
        column.addView(hint(
            "ملصقات متحركة تعمل في المعاينة والتصدير وتتكرر " +
                "طول الكتلة."
        ))
        val categories = OverlayMath.STICKERS
            .map { it.category }.distinct()
        for (category in categories) {
            column.addView(sectionTitle(category))
            val (stickerScroll, stickerRow) = chipRow()
            for (def in OverlayMath.STICKERS.filter {
                it.category == category
            }) {
                stickerRow.addView(stickerButton(def))
            }
            column.addView(stickerScroll)
        }
        column.addView(
            hint(
                "الملصقات مرسومة داخل التطبيق ولونها وحدّها " +
                    "قابلان للتغيير بعد الإضافة. كل كتلة تُسحب " +
                    "وتُقصّ حوافها وتُقسّم وتُكرّر وتُقفل على " +
                    "الخط الزمني، وتتحرك باللمس على المعاينة."
            )
        )
        return StudioUi.panelRoot(context, headerView, scroll, 290)
    }

    private fun lottieButton(def: LottieCatalog.LottieDef): View {
        val column = StudioUi.column(context).apply {
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                dp(72), ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = dp(6) }
            background = StudioUi.rounded(StudioUi.CARD, 14, context)
            setPadding(dp(6), dp(8), dp(6), dp(8))
            isClickable = true
            isFocusable = true
            setOnClickListener { host.addLottie(def.id) }
        }
        column.addView(ImageView(context).apply {
            setImageBitmap(
                LottieCatalog.thumbnail(context, def.id)
            )
            layoutParams = LinearLayout.LayoutParams(dp(52), dp(52))
            scaleType = ImageView.ScaleType.FIT_CENTER
        })
        column.addView(
            StudioUi.tv(context, def.name, 11f, StudioUi.TEXT).apply {
                gravity = Gravity.CENTER
                maxLines = 1
                setPadding(0, dp(4), 0, 0)
            }
        )
        return column
    }

    private fun stickerButton(def: OverlayMath.StickerDef): View {
        val column = StudioUi.column(context).apply {
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                dp(72), ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = dp(6) }
            background = StudioUi.rounded(StudioUi.CARD, 14, context)
            setPadding(dp(6), dp(8), dp(6), dp(8))
            isClickable = true
            isFocusable = true
            setOnClickListener { host.addSticker(def.id) }
        }
        val previewItem = OverlayItem(
            kind = "sticker", stickerId = def.id,
            color = StudioUi.ORANGE
        )
        val w = 120
        val h = (w / def.aspect).roundToInt().coerceIn(30, 160)
        column.addView(ImageView(context).apply {
            setImageBitmap(
                StickerRenderer.renderBitmap(previewItem, w, h)
            )
            layoutParams = LinearLayout.LayoutParams(dp(52), dp(52))
            scaleType = ImageView.ScaleType.FIT_CENTER
        })
        column.addView(
            StudioUi.tv(context, def.name, 11f, StudioUi.TEXT).apply {
                gravity = Gravity.CENTER
                maxLines = 1
                setPadding(0, dp(4), 0, 0)
            }
        )
        return column
    }

    // ---------- لوحة التحرير ----------
    fun overlayPanel(item: OverlayItem): View {
        currentItem = item
        val (scroll, column) = scrollColumn()
        val headerView = header(
            "${OverlayMath.kindLabel(item)} • ${item.name}",
            "تبدأ ${AudioMath.formatTime(item.startMs)} • مدتها " +
                "${AudioMath.formatTime(item.durationMs)} • " +
                "اسحبها على المعاينة والخط الزمني"
        )
        if (item.locked) {
            column.addView(
                StudioUi.tv(
                    context,
                    "الكتلة مقفلة — افتح القفل من الشريط فوق الخط الزمني للتحرير.",
                    13f, StudioUi.YELLOW
                ).apply { setPadding(dp(4), dp(4), dp(4), dp(8)) }
            )
        }
        if (item.kind == "sticker") addStickerColorSection(column, item)
        addPoseSection(column, item)
        if (item.kind == "video") addVideoAudioSection(column, item)
        addCropSection(column, item)
        addMaskSection(column, item)
        addChromaSection(column, item)
        addBlendSection(column, item)
        addAnimationSection(column, item)
        addKeyframeSection(column, item)
        addTimingSection(column, item)
        addActionsSection(column, item)
        syncPoseSliders()
        return StudioUi.panelRoot(context, headerView, scroll, 290)
    }

    private fun offsetOf(item: OverlayItem): Long =
        (host.playheadMs() - item.startMs).coerceIn(0L, item.durationMs)

    private fun lockedToast(item: OverlayItem): Boolean {
        if (!item.locked) return false
        host.toast("الكتلة مقفلة — افتح القفل أولاً")
        return true
    }

    private fun slider(
        column: LinearLayout, item: OverlayItem, label: String,
        max: Int, value: Int, format: (Int) -> String,
        onChange: (Int) -> Unit
    ): StudioUi.SliderRow {
        val row = StudioUi.sliderRow(
            context, label, max, value.coerceIn(0, max), format,
            onStart = { host.beginEdit() },
            onChange = { v ->
                if (!item.locked) {
                    onChange(v)
                    host.changedOverlay()
                }
            },
            onStop = { host.endEdit() },
            enabled = !item.locked
        )
        column.addView(row.root)
        return row
    }

    private fun swatchRow(
        column: LinearLayout, item: OverlayItem,
        colors: List<Int>, selectedColor: () -> Int,
        onPick: (Int) -> Unit
    ) {
        val (scroll, row) = chipRow()
        for (color in colors) {
            val selected = selectedColor() == color
            row.addView(TextView(context).apply {
                gravity = Gravity.CENTER
                text = when {
                    color == 0 -> "✕"
                    selected -> "✓"
                    else -> ""
                }
                setTextColor(
                    if (color == 0) StudioUi.DANGER else Color.WHITE
                )
                textSize = 15f
                layoutParams = LinearLayout.LayoutParams(dp(48), dp(48))
                    .apply { marginEnd = dp(6); topMargin = dp(3) }
                background = StudioUi.rounded(
                    if (color == 0) StudioUi.CARD2 else color, 12, context
                )
                if (selected) {
                    background = android.graphics.drawable
                        .GradientDrawable().apply {
                            setColor(if (color == 0) StudioUi.CARD2 else color)
                            cornerRadius = dp(12).toFloat()
                            setStroke(dp(3), StudioUi.ORANGE)
                        }
                }
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    if (lockedToast(item)) return@setOnClickListener
                    host.beginEdit()
                    onPick(color)
                    host.changedOverlay()
                    host.endEdit()
                    host.refreshOverlayPanel()
                }
            })
        }
        column.addView(scroll)
    }

    private fun addStickerColorSection(
        column: LinearLayout, item: OverlayItem
    ) {
        column.addView(sectionTitle("لون الملصق"))
        swatchRow(column, item, palette, { item.color }) {
            item.color = it
        }
        column.addView(sectionTitle("حدّ الملصق (✕ = بلا حد)"))
        swatchRow(column, item, listOf(0) + palette, { item.strokeColor }) {
            item.strokeColor = it
        }
        // تبديل شكل الملصق نفسه دون حذف الكتلة
        column.addView(sectionTitle("الشكل"))
        val (scroll, row) = chipRow()
        for (def in OverlayMath.STICKERS) {
            chip(row, def.name, item.stickerId == def.id) {
                if (lockedToast(item)) return@chip
                host.beginEdit()
                item.stickerId = def.id
                item.name = def.name
                host.changedOverlay()
                host.endEdit()
                host.refreshOverlayPanel()
            }
        }
        column.addView(scroll)
    }

    private fun addPoseSection(column: LinearLayout, item: OverlayItem) {
        column.addView(sectionTitle("الحجم والشفافية والموضع"))
        sizeSlider = slider(
            column, item, "الحجم (عرضاً من الإطار)", 198, 38,
            format = { "${it + 2}%" }
        ) { v ->
            OverlayOps.setEffectiveScaleFrac(
                item, offsetOf(item), (v + 2) / 100f
            )
        }
        opacitySlider = slider(
            column, item, "الشفافية", 100, 100,
            format = { "$it%" }
        ) { v ->
            OverlayOps.applyPoseEdit(
                item, offsetOf(item), opacity = v / 100f
            )
            updateOpacityWarning(v)
        }
        opacityWarning = StudioUi.tv(
            context,
            "⚠ الشفافية 0%: التراكب مخفي في التصدير (صوت الفيديو يبقى)، ويظهر بحد أدنى أثناء التحرير فقط مع إطار تحديد.",
            12f, StudioUi.DANGER
        ).apply {
            setPadding(dp(4), dp(2), dp(4), dp(4))
            visibility = View.GONE
        }
        column.addView(opacityWarning)
        xSlider = slider(
            column, item, "الموضع الأفقي", 200, 100,
            format = { "${it - 50}%" }
        ) { v ->
            OverlayOps.applyPoseEdit(
                item, offsetOf(item), xFrac = (v - 50) / 100f
            )
        }
        ySlider = slider(
            column, item, "الموضع العمودي", 200, 100,
            format = { "${it - 50}%" }
        ) { v ->
            OverlayOps.applyPoseEdit(
                item, offsetOf(item), yFrac = (v - 50) / 100f
            )
        }
        rotationSlider = slider(
            column, item, "الدوران", 720, 360,
            format = { "${it - 360}°" }
        ) { v ->
            OverlayOps.applyPoseEdit(
                item, offsetOf(item), rotationDeg = (v - 360).toFloat()
            )
        }
        if (item.keyframes.isNotEmpty()) {
            column.addView(
                hint(
                    "توجد كي فريم: الحجم/الشفافية/الموضع/الدوران " +
                        "تُكتب في نقطة عند رأس التشغيل (كي فريم تلقائي)."
                )
            )
        }
    }

    private fun updateOpacityWarning(percent: Int) {
        opacityWarning?.visibility =
            if (percent == 0) View.VISIBLE else View.GONE
    }

    /** مزامنة منزلقات الوضع مع رأس التشغيل/لمس المعاينة. */
    fun syncPoseSliders() {
        val item = currentItem ?: return
        val offset = offsetOf(item)
        val pose = OverlayMath.basePoseAt(item, offset)
        val effectiveSize = item.scaleFrac * pose.scale
        // قرص حجم فوق 200% كان المنزلق يقصّ عرضه عند 200
        // وأول لمسة له تقفز بالحجم نزولاً: وسّع مداه ليشمله
        sizeSlider?.seekBar?.let { bar ->
            val needed = (effectiveSize * 100).roundToInt() - 2
            if (needed > bar.max) bar.max = needed
            bar.progress = needed.coerceIn(0, bar.max)
        }
        val opacityPct = (pose.opacity * 100).roundToInt()
        opacitySlider?.seekBar?.progress = opacityPct.coerceIn(0, 100)
        updateOpacityWarning(opacityPct)
        xSlider?.seekBar?.progress =
            ((pose.xFrac * 100).roundToInt() + 50).coerceIn(0, 200)
        ySlider?.seekBar?.progress =
            ((pose.yFrac * 100).roundToInt() + 50).coerceIn(0, 200)
        rotationSlider?.seekBar?.progress =
            (pose.rotationDeg.roundToInt() + 360).coerceIn(0, 720)
    }

    private fun addVideoAudioSection(
        column: LinearLayout, item: OverlayItem
    ) {
        column.addView(sectionTitle("صوت الفيديو"))
        if (!item.hasAudio) {
            column.addView(hint("لا مسار صوتي في هذا الفيديو."))
            return
        }
        slider(
            column, item, "مستوى الصوت", 200,
            (item.volume * 100).roundToInt(),
            format = { "$it%" }
        ) { v -> item.volume = v / 100f }
        val (scroll, row) = chipRow()
        chip(row, if (item.muted) "مكتوم ✓" else "كتم", item.muted) {
            if (lockedToast(item)) return@chip
            host.beginEdit()
            item.muted = !item.muted
            host.changedOverlay()
            host.endEdit()
            host.refreshOverlayPanel()
        }
        column.addView(scroll)
        column.addView(
            hint("رفع المعاينة فوق 100% أفضل جهد حسب الجهاز؛ التصدير يطبّقه دائماً.")
        )
    }

    private fun addCropSection(column: LinearLayout, item: OverlayItem) {
        column.addView(sectionTitle("قصّ التراكب نفسه"))
        // التطبيع يوزّع فائض قصّ جهتين عليهما، فبلا مزامنة
        // تبقى المنزلقات تعرض قيماً غير قيم النموذج الفعلية
        fun syncCrop() {
            val values = listOf(
                item.cropLeft, item.cropRight,
                item.cropTop, item.cropBottom
            )
            cropSliders.forEachIndexed { i, row ->
                row.seekBar.progress =
                    (values[i] * 100).roundToInt().coerceIn(0, 90)
            }
        }
        cropSliders = listOf(
            slider(
                column, item, "قصّ من اليسار", 90,
                (item.cropLeft * 100).roundToInt(), format = { "$it%" }
            ) { v ->
                item.cropLeft = minOf(v / 100f, 0.95f - item.cropRight)
                syncCrop()
            },
            slider(
                column, item, "قصّ من اليمين", 90,
                (item.cropRight * 100).roundToInt(), format = { "$it%" }
            ) { v ->
                item.cropRight = minOf(v / 100f, 0.95f - item.cropLeft)
                syncCrop()
            },
            slider(
                column, item, "قصّ من الأعلى", 90,
                (item.cropTop * 100).roundToInt(), format = { "$it%" }
            ) { v ->
                item.cropTop = minOf(v / 100f, 0.95f - item.cropBottom)
                syncCrop()
            },
            slider(
                column, item, "قصّ من الأسفل", 90,
                (item.cropBottom * 100).roundToInt(), format = { "$it%" }
            ) { v ->
                item.cropBottom = minOf(v / 100f, 0.95f - item.cropTop)
                syncCrop()
            }
        )
        column.addView(
            hint("القصّ نسبي من أبعاد التراكب، ويبقى مجموع جهتين دون ابتلاعه كله.")
        )
    }

    private fun addMaskSection(column: LinearLayout, item: OverlayItem) {
        column.addView(sectionTitle("القناع"))
        val (scroll, row) = chipRow()
        for ((id, label) in OverlayMath.MASK_TYPES) {
            chip(row, label, item.maskType == id) {
                if (lockedToast(item)) return@chip
                host.beginEdit()
                item.maskType = id
                host.changedOverlay()
                host.endEdit()
                host.refreshOverlayPanel()
            }
        }
        column.addView(scroll)
        if (item.maskType == "none") return
        if (item.maskType != "linear") {
            // حجم القناع لا أثر له في الخطي: منزلق ميت يضلّل
            slider(
                column, item, "حجم القناع", 90,
                ((item.maskSize * 100).roundToInt() - 10).coerceIn(0, 90),
                format = { "${it + 10}%" }
            ) { v -> item.maskSize = (v + 10) / 100f }
        }
        slider(
            column, item, "تمويه الحافة", 50,
            (item.maskFeather * 100).roundToInt(), format = { "$it%" }
        ) { v -> item.maskFeather = v / 100f }
        if (item.maskType == "linear") {
            slider(
                column, item, "اتجاه الحدّ الخطي", 360,
                (item.maskAngleDeg.roundToInt() + 180).coerceIn(0, 360),
                format = { "${it - 180}°" }
            ) { v -> item.maskAngleDeg = (v - 180).toFloat() }
            slider(
                column, item, "موضع الحدّ الخطي", 100,
                (item.maskPos * 100).roundToInt(), format = { "$it%" }
            ) { v -> item.maskPos = v / 100f }
        }
        column.addView(
            hint(
                "المستطيل/الدائرة حول مركز الكتلة، والخطي يخفي " +
                    "ما بعد حدّه باتجاهه. تمويه الحافة منحدر ألفا " +
                    "ناعم في المعاينة والتصدير."
            )
        )
    }

    private fun addChromaSection(column: LinearLayout, item: OverlayItem) {
        column.addView(sectionTitle("الكروما (إزالة لون خلفية)"))
        val (scroll, row) = chipRow()
        chip(
            row,
            if (item.chromaEnabled) "الكروما مفعّلة ✓" else "تفعيل الكروما",
            item.chromaEnabled
        ) {
            if (lockedToast(item)) return@chip
            host.beginEdit()
            item.chromaEnabled = !item.chromaEnabled
            host.changedOverlay()
            host.endEdit()
            host.refreshOverlayPanel()
        }
        column.addView(scroll)
        if (!item.chromaEnabled) {
            column.addView(
                hint("تزيل لوناً مفتاحياً واحداً (كخلفية خضراء) وتجعله شفافاً.")
            )
            return
        }
        column.addView(sectionTitle("اللون المفتاحي"))
        val keyColors = listOf(
            0xFF00C853.toInt(), 0xFF00FF00.toInt(), 0xFF2979FF.toInt(),
            0xFF0000FF.toInt(), 0xFFFF00FF.toInt(), 0xFFFF0000.toInt(),
            0xFFFFFFFF.toInt(), 0xFF000000.toInt()
        )
        swatchRow(column, item, keyColors, { item.chromaColor }) {
            item.chromaColor = it
        }
        slider(
            column, item, "التسامح", 100,
            (item.chromaTolerance * 100).roundToInt(), format = { "$it%" }
        ) { v -> item.chromaTolerance = v / 100f }
        slider(
            column, item, "تنعيم الحافة", 100,
            (item.chromaSoftness * 100).roundToInt(), format = { "$it%" }
        ) { v -> item.chromaSoftness = v / 100f }
        column.addView(
            hint(
                "بصدق: إزالة لون واحد بمسافة لونية (colorkey في " +
                    "التصدير) — تعمل جيداً على خلفية موحّدة " +
                    "الإضاءة، وتتأثر بالظلال وانعكاس اللون على " +
                    "الموضوع. معاينتها قريبة من التصدير لا مطابقة " +
                    "بكسل-ببكسل، وكروما GIF في التصدير فقط."
            )
        )
    }

    private fun addBlendSection(column: LinearLayout, item: OverlayItem) {
        column.addView(sectionTitle("المزج مع ما تحتها"))
        val (scroll, row) = chipRow()
        for ((id, label) in OverlayMath.BLEND_MODES) {
            chip(row, label, item.blendMode == id) {
                if (lockedToast(item)) return@chip
                host.beginEdit()
                item.blendMode = id
                host.changedOverlay()
                host.endEdit()
                host.refreshOverlayPanel()
            }
        }
        column.addView(scroll)
        column.addView(
            hint(
                "شاشة تفتّح، ضرب يغمّق، إضافة تجمع الضوء — " +
                    "بألفا التراكب. معاينة المزج كاملة للملصق/" +
                    "الصورة، ولفيديو PiP/GIF تظهر عادية في " +
                    "المعاينة ويُطبق المزج في التصدير."
            )
        )
    }

    private fun addAnimationSection(
        column: LinearLayout, item: OverlayItem
    ) {
        column.addView(sectionTitle("حركة الدخول"))
        val (inScroll, inRow) = chipRow()
        for ((id, label) in OverlayMath.ANIMS) {
            chip(inRow, label, item.animIn == id) {
                if (lockedToast(item)) return@chip
                host.beginEdit()
                item.animIn = id
                host.changedOverlay()
                host.endEdit()
                host.refreshOverlayPanel()
            }
        }
        column.addView(inScroll)
        if (item.animIn != "none") {
            slider(
                column, item, "مدة الدخول", 50,
                (item.animInMs / 100).toInt(),
                format = {
                    String.format(Locale.US, "%.1fث", it / 10f)
                }
            ) { v -> item.animInMs = v * 100L }
        }
        column.addView(sectionTitle("حركة الخروج"))
        val (outScroll, outRow) = chipRow()
        for ((id, label) in OverlayMath.ANIMS) {
            chip(outRow, label, item.animOut == id) {
                if (lockedToast(item)) return@chip
                host.beginEdit()
                item.animOut = id
                host.changedOverlay()
                host.endEdit()
                host.refreshOverlayPanel()
            }
        }
        column.addView(outScroll)
        if (item.animOut != "none") {
            slider(
                column, item, "مدة الخروج", 50,
                (item.animOutMs / 100).toInt(),
                format = {
                    String.format(Locale.US, "%.1fث", it / 10f)
                }
            ) { v -> item.animOutMs = v * 100L }
        }
        column.addView(
            hint("الحركة بتخفيف ناعم، ونفسها في المعاينة والتصدير. شغّل المعاينة لرؤيتها.")
        )
    }

    private fun addKeyframeSection(
        column: LinearLayout, item: OverlayItem
    ) {
        column.addView(sectionTitle("الكي فريم ◆"))
        keyframeInfo = StudioUi.tv(
            context, keyframeText(item), 12f, StudioUi.MUTED
        ).apply { setPadding(dp(4), 0, dp(4), dp(6)) }
        column.addView(keyframeInfo)
        val (scroll, row) = chipRow()
        chip(row, "◆ إضافة عند رأس التشغيل", false) {
            host.addOverlayKeyframe(item)
        }
        chip(row, "حذف أقرب نقطة", false) {
            if (lockedToast(item)) return@chip
            host.beginEdit()
            val removed = OverlayOps.removeKeyframeNear(
                item, offsetOf(item)
            )
            if (removed) {
                host.changedOverlay()
                host.toast("حُذفت نقطة الكي فريم")
            } else {
                host.toast("لا نقطة كي فريم قريبة من رأس التشغيل")
            }
            host.endEdit()
            refreshKeyframes()
        }
        chip(row, "حذف كل النقاط", false) {
            if (lockedToast(item)) return@chip
            if (item.keyframes.isEmpty()) {
                host.toast("لا نقاط كي فريم")
                return@chip
            }
            host.beginEdit()
            item.keyframes = mutableListOf()
            host.changedOverlay()
            host.endEdit()
            host.refreshOverlayPanel()
        }
        column.addView(scroll)
        column.addView(
            hint(
                "حرّك رأس التشغيل وغيّر الموضع/الحجم/الدوران/" +
                    "الشفافية — تُستوفى الحركة بين النقاط في " +
                    "المعاينة والتصدير. اسحب العلامات ◆ على كتلة " +
                    "الخط الزمني لنقلها زمناً."
            )
        )
    }

    private fun keyframeText(item: OverlayItem): String =
        if (item.keyframes.isEmpty()) {
            "لا نقاط بعد — أضف نقطة ثم غيّر الوضع عند زمن آخر."
        } else {
            "${item.keyframes.size} نقطة كي فريم على هذه الكتلة."
        }

    fun refreshKeyframes() {
        val item = currentItem ?: return
        keyframeInfo?.text = keyframeText(item)
    }

    private fun addTimingSection(column: LinearLayout, item: OverlayItem) {
        column.addView(sectionTitle("التوقيت"))
        val timed = (item.kind == "video" || item.kind == "gif") &&
            item.sourceDurationMs > 0L
        val maxMs = if (timed) {
            maxOf(
                OverlayMath.MIN_OVERLAY_MS,
                item.sourceDurationMs - item.trimStartMs
            )
        } else 60_000L
        // مدة أطول من سقف المنزلق (قصّ حواف) كانت أول لمسة
        // تقفز بها نزولاً للسقف
        val maxTenths = maxOf(
            (maxMs / 100).toInt().coerceIn(2, 6000),
            (item.durationMs / 100).toInt()
        )
        slider(
            column, item, "مدة الكتلة", maxTenths,
            (item.durationMs / 100).toInt(),
            format = {
                String.format(Locale.US, "%.1fث", it / 10f)
            }
        ) { v -> OverlayOps.setDuration(item, v * 100L) }
        column.addView(
            hint(
                if (timed) {
                    "مدة الفيديو/GIF لا تتجاوز بقية مصدره بعد " +
                        "قصّ بدايته. اسحب حواف الكتلة على الخط " +
                        "الزمني لقصّها، وجسمها لنقلها."
                } else {
                    "اسحب حواف الكتلة على الخط الزمني لقصّها، وجسمها لنقلها."
                }
            )
        )
    }

    private fun addActionsSection(column: LinearLayout, item: OverlayItem) {
        column.addView(sectionTitle("إجراءات"))
        val (scroll, row) = chipRow()
        chip(row, "تقسيم", false) { host.splitOverlay(item) }
        chip(row, "تكرار", false) { host.duplicateOverlay(item) }
        chip(row, "للأمام ↑", false) { host.reorderOverlay(item, true) }
        chip(row, "للخلف ↓", false) { host.reorderOverlay(item, false) }
        chip(
            row,
            if (item.locked) "فتح القفل" else "قفل",
            item.locked
        ) { host.toggleLockOverlay(item) }
        chip(row, "حذف", false) { host.deleteOverlay(item) }
        chip(row, "+ تراكب آخر", false) { host.showOverlayAddPanel() }
        column.addView(scroll)
        column.addView(
            hint("للأمام/للخلف يبدّلان ترتيب الطبقات؛ النص دائماً فوق التراكب.")
        )
    }
}
