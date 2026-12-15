package com.tharunbirla.librecuts

import android.Manifest
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.tharunbirla.librecuts.studio.TextFonts
import com.tharunbirla.librecuts.utils.applyFullscreenEditorSetting
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Standalone photo editor (Laqta). All tools are parametric layers over a
 * working bitmap capped at [LaqtaPhoto.MAX_DIM] px; export re-renders every
 * layer (filter/adjustments, frame, drawing, stickers, text) at full size,
 * so what is previewed is exactly what is saved.
 */
class PhotoEditorActivity : AppCompatActivity() {

    // ---------- state model ----------
    data class Adj(
        var brightness: Int = 0, var contrast: Int = 0, var saturation: Int = 0,
        var temperature: Int = 0, var shadows: Int = 0, var highlights: Int = 0
    )

    data class TextItem(
        var text: String, var x: Float, var y: Float, var sizeFrac: Float, var color: Int,
        var fontId: String = "cairo_bold", var outlineColor: Int = 0,
        var outlineFrac: Float = 0f, var bgColor: Int = 0,
        var shadow: Boolean = true, var skew: Float = 0f
    )
    data class StickerItem(var shape: Int, var x: Float, var y: Float, var sizeFrac: Float, var color: Int)
    class Stroke(val points: MutableList<FloatArray>, var color: Int, var widthFrac: Float)

    private class Snapshot(
        val base: Bitmap?, val adj: Adj, val filterIdx: Int, val sharpness: Int,
        val texts: List<TextItem>, val stickers: List<StickerItem>, val strokes: List<Stroke>,
        val frameColor: Int, val frameWidthFrac: Float, val frameStyleIdx: Int,
        val canvasAspect: Float, val bgMode: Int, val bgColor: Int
    )

    private var base: Bitmap? = null
    private var sharpBase: Bitmap? = null // convolution result when sharpness != 0
    private var adj = Adj()
    private var filterIdx = 0
    private var sharpness = 0
    private val texts = mutableListOf<TextItem>()
    private val stickers = mutableListOf<StickerItem>()
    private val strokes = mutableListOf<Stroke>()
    private var frameColor = 0 // 0 = no color chosen yet
    private var frameStyleIdx = 0 // PhotoLibrary.frames index; 0 = none
    private var frameWidthFrac = 0.02f
    private var canvasAspect = 0f // 0 = follow photo
    private var bgMode = 0 // 0 blurred photo, 1 solid color
    private var bgColor = Color.BLACK

    private val undoStack = ArrayDeque<Snapshot>()
    private val redoStack = ArrayDeque<Snapshot>()
    private var pendingSliderSnapshot: Snapshot? = null
    private var saving = false
    // بطاقات مكتبات تُبنى مرة وتُعاد (4.9): بحث/تصنيف إعادة ترتيب فقط
    private val cardCaches = mutableMapOf<String, MutableList<View?>>()
    private val rowPools = mutableMapOf<String, MutableList<LinearLayout>>()
    private var textSample = "لقطة"
    private var filterHintView: TextView? = null
    // آخر لون/سماكة/عينة رُسمت بها بطاقات المكتبة (5.5): البحث لا
    // يعيد رسم معاينات لم يتغير ما تعرضه
    private var cardFrameColor = Int.MIN_VALUE
    private var cardFrameWidth = -1f
    private var cardStickerColor = Int.MIN_VALUE
    private var cardTextSample: String? = null
    private var frameHintView: TextView? = null

    private enum class Mode { NONE, DRAW, MOVE, CROP }
    private var mode = Mode.NONE
    private var currentTool = ""
    private var showOriginal = false
    private var previewRotation = 0f

    // crop
    private var cropRatio = 0f // 0 = free (whole photo)
    private var cropOffsetX = 0f // -1..1
    private var cropOffsetY = 0f

    // tool defaults / selection
    private var textColor = Color.WHITE
    private var textFontId = "cairo_bold"
    private var textOutlineColor = 0
    private var textOutlineFrac = 0f
    private var textBgColor = 0
    private var textShadow = true
    private var textSkew = 0f
    // مكتبات 3.7: بحث/تصنيف يبقيان عند إعادة بناء اللوحة
    private var filterQuery = ""; private var filterCat: String? = null
    private var stickerQuery = ""; private var stickerCat: String? = null
    private var frameQuery = ""; private var frameCat: String? = null
    private var textStyleQuery = ""; private var textStyleCat: String? = null
    private val filterThumbs = mutableMapOf<Int, Bitmap>()
    private var thumbBase: Bitmap? = null
    private var thumbPixels: IntArray? = null
    private var matrixCacheKey = ""
    private var matrixCache: ColorMatrix? = null
    private var dragUndoPushed = false
    private var textDraft = ""
    private var textSizeFrac = 0.09f
    private var stickerShape = 0
    private var stickerColor = LaqtaPhoto.ORANGE
    private var stickerSizeFrac = 0.16f
    private var brushColor = LaqtaPhoto.ORANGE
    private var brushWidthFrac = 0.012f
    private var selectedText = -1
    private var selectedSticker = -1
    private var currentStroke: Stroke? = null
    private var dragTarget: Any? = null
    private var lastTouchX = 0f
    private var lastTouchY = 0f

    private val executor = Executors.newSingleThreadExecutor()
    private var blurCache: Bitmap? = null
    private var blurCacheKey = ""

    private lateinit var preview: PhotoCanvasView
    private lateinit var panel: LinearLayout
    private lateinit var panelScroll: ScrollView
    private lateinit var toolTitle: TextView
    private lateinit var emptyState: LinearLayout
    private lateinit var toolBar: LinearLayout
    private lateinit var undoBtn: Button
    private lateinit var redoBtn: Button
    private lateinit var cairo: Typeface

    private val pickPhoto = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) loadPhoto(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        applyFullscreenEditorSetting()
        cairo = LaqtaPhoto.cairo(this)
        buildUi()
        val incoming: Uri? = intent?.data
            ?: (intent?.getParcelableExtra<Uri>("PHOTO_URI"))
            ?: (intent?.getParcelableExtra<Uri>(Intent.EXTRA_STREAM))
        // المنتقي التلقائي عند الإنشاء الطازج فقط (5.0):
        // إعادة الإنشاء كانت تعيد فتحه فوق المحرر
        if (incoming != null) loadPhoto(incoming)
        else if (savedInstanceState == null) pickPhoto.launch("image/*")
    }

    override fun onDestroy() {
        executor.shutdownNow()
        super.onDestroy()
    }

    // ---------- UI skeleton ----------
    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(LaqtaPhoto.BG)
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        // top bar
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(10), dp(8), dp(6))
        }
        top.addView(topButton("رجوع") { finish() })
        top.addView(TextView(this).apply {
            text = "محرر الصورة"
            textSize = 18f; setTextColor(LaqtaPhoto.CREAM); typeface = bold(cairo)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            gravity = Gravity.CENTER
        })
        val beforeBtn = topButton("قبل/بعد") {}
        beforeBtn.setOnTouchListener { _, ev ->
            showOriginal = ev.action == MotionEvent.ACTION_DOWN
            if (ev.action == MotionEvent.ACTION_UP || ev.action == MotionEvent.ACTION_CANCEL) {
                showOriginal = false
            }
            preview.invalidate()
            true
        }
        top.addView(beforeBtn)
        top.addView(Button(this).apply {
            text = "حفظ"; isAllCaps = false; textSize = 14f; typeface = bold(cairo)
            setTextColor(Color.WHITE)
            background = LaqtaPhoto.roundedBg(LaqtaPhoto.ORANGE_DARK, 20, this@PhotoEditorActivity)
            minHeight = 0; minimumHeight = 0
            setPadding(dp(18), dp(8), dp(18), dp(8))
            setOnClickListener { showSaveDialog() }
        })
        root.addView(top)

        // preview + empty state
        val frame = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
            )
        }
        preview = PhotoCanvasView()
        frame.addView(preview, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        emptyState = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(32), dp(32), dp(32), dp(32))
        }
        emptyState.addView(LaqtaPhoto.label(this, "حرّر صورتك بأدوات كاملة على جهازك", 17f, LaqtaPhoto.CREAM, true).apply {
            gravity = Gravity.CENTER
        })
        emptyState.addView(LaqtaPhoto.label(
            this, "نعمل على نسخة بحد أقصى ${LaqtaPhoto.MAX_DIM} بكسل لحماية الذاكرة، وتبقى صورتك الأصلية كما هي.",
            13f, LaqtaPhoto.MUTED
        ).apply { gravity = Gravity.CENTER; setPadding(0, dp(8), 0, dp(18)) })
        emptyState.addView(Button(this).apply {
            text = "اختيار صورة"; isAllCaps = false; textSize = 16f; typeface = bold(cairo)
            setTextColor(Color.WHITE)
            background = LaqtaPhoto.roundedBg(LaqtaPhoto.ORANGE_DARK, 24, this@PhotoEditorActivity)
            setPadding(dp(28), dp(12), dp(28), dp(12))
            setOnClickListener { pickPhoto.launch("image/*") }
        })
        frame.addView(emptyState, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        root.addView(frame)

        // tool panel (scrollable, rebuilt per tool)
        panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(LaqtaPhoto.SURFACE)
            setPadding(dp(14), dp(8), dp(14), dp(10))
        }
        val panelHead = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(LaqtaPhoto.SURFACE)
            setPadding(dp(14), dp(6), dp(10), dp(0))
        }
        toolTitle = LaqtaPhoto.label(this, "", 15f, LaqtaPhoto.CREAM, true).apply {
            layoutParams = LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        panelHead.addView(toolTitle)
        undoBtn = topButton("تراجع") { undo() }
        redoBtn = topButton("إعادة") { redo() }
        panelHead.addView(undoBtn); panelHead.addView(redoBtn)
        root.addView(panelHead)
        panelScroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(268))
            isFillViewport = true
        }
        panelScroll.addView(panel)
        root.addView(panelScroll)

        // bottom tool bar
        // كل الأدوات ظاهرة في شبكة 5×2 — لا تمرير أفقي يخفي أدوات
        toolBar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(LaqtaPhoto.SURFACE)
            setPadding(dp(8), dp(4), dp(8), dp(10))
        }
        root.addView(toolBar)

        setContentView(root)
        refreshToolBar()
        showPanel("filters")
        updateEmptyState()
    }

    private fun dp(v: Int) = LaqtaPhoto.dp(this, v)
    private fun bold(tf: Typeface): Typeface = Typeface.create(tf, Typeface.BOLD)

    private fun topButton(label: String, onClick: () -> Unit): Button = Button(this).apply {
        text = label; isAllCaps = false; textSize = 13f; typeface = cairo
        setTextColor(LaqtaPhoto.CREAM)
        background = LaqtaPhoto.roundedBg(LaqtaPhoto.SURFACE2, 18, this@PhotoEditorActivity)
        minHeight = 0; minimumHeight = 0
        setPadding(dp(12), dp(7), dp(12), dp(7))
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { marginEnd = dp(6) }
        setOnClickListener { onClick() }
    }

    private val tools = listOf(
        "crop" to "قص", "rotate" to "تدوير", "filters" to "فلاتر", "adjust" to "تعديل",
        "text" to "نص", "stickers" to "ملصقات", "draw" to "رسم", "frame" to "إطار",
        "background" to "خلفية", "photo" to "صورة أخرى"
    )

    private val toolButtons = mutableListOf<Button>()
    private var shownTool = "\u0000"

    /** شريط الأدوات يُبنى مرة ويُلوَّن المتغير فقط (6.1): كان يُبنى
     *  بعشرة أزرار مع كل فتح لوحة ولو لنفس الأداة. */
    private fun refreshToolBar() {
        if (toolButtons.isEmpty()) {
            for (rowTools in tools.chunked(5)) {
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                }
                for ((id, label) in rowTools) {
                    val btn = Button(this).apply {
                        text = label; isAllCaps = false; textSize = 13f
                        typeface = cairo
                        setTextColor(LaqtaPhoto.CREAM)
                        background = LaqtaPhoto.roundedBg(
                            LaqtaPhoto.SURFACE2, 16, this@PhotoEditorActivity)
                        minHeight = 0; minimumHeight = 0
                        setPadding(dp(2), dp(8), dp(2), dp(8))
                        layoutParams = LinearLayout.LayoutParams(
                            0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
                        ).apply {
                            marginEnd = dp(6); topMargin = dp(3)
                            bottomMargin = dp(3)
                        }
                        setOnClickListener {
                            if (id == "photo") pickPhoto.launch("image/*")
                            else if (id != currentTool) showPanel(id)
                        }
                    }
                    toolButtons.add(btn); row.addView(btn)
                }
                toolBar.addView(row)
            }
            shownTool = "\u0000"
        }
        if (shownTool == currentTool) return
        tools.forEachIndexed { i, (id, _) ->
            if (id != shownTool && id != currentTool) return@forEachIndexed
            val sel = id == currentTool
            toolButtons[i].setTextColor(
                if (sel) Color.WHITE else LaqtaPhoto.CREAM)
            toolButtons[i].background = LaqtaPhoto.roundedBg(
                if (sel) LaqtaPhoto.ORANGE_DARK else LaqtaPhoto.SURFACE2,
                16, this)
        }
        shownTool = currentTool
    }

    private fun updateEmptyState() {
        emptyState.visibility = if (base == null) View.VISIBLE else View.GONE
        preview.visibility = if (base == null) View.INVISIBLE else View.VISIBLE
        undoBtn.isEnabled = undoStack.isNotEmpty()
        redoBtn.isEnabled = redoStack.isNotEmpty()
        undoBtn.alpha = if (undoBtn.isEnabled) 1f else 0.4f
        redoBtn.alpha = if (redoBtn.isEnabled) 1f else 0.4f
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_LONG).show()

    // ---------- loading ----------
    private fun loadPhoto(uri: Uri) {
        toast("جارٍ تحميل الصورة…")
        executor.execute {
            val bmp = LaqtaPhoto.loadBitmap(this, uri)
            runOnUiThread {
                if (bmp == null) {
                    toast("تعذّر فتح هذه الصورة، جرّب صورة أخرى.")
                    return@runOnUiThread
                }
                val replaced = (undoStack.mapNotNull { it.base } +
                    redoStack.mapNotNull { it.base } + listOfNotNull(base, sharpBase, blurCache))
                    .distinct().filter { it !== bmp }
                base = bmp
                sharpBase = null; sharpness = 0
                adj = Adj(); filterIdx = 0
                texts.clear(); stickers.clear(); strokes.clear()
                frameColor = 0; frameStyleIdx = 0; canvasAspect = 0f
                // صورة جديدة تبدأ نظيفة: لا بحث/تصنيف مكتبة قديم يفلتر
                // خفياً، ولا خلفية/قص/مسودة نص من الصورة السابقة
                filterQuery = ""; filterCat = null
                stickerQuery = ""; stickerCat = null
                frameQuery = ""; frameCat = null
                textStyleQuery = ""; textStyleCat = null
                bgMode = 0; bgColor = Color.BLACK
                cropRatio = 0f; cropOffsetX = 0f; cropOffsetY = 0f
                textDraft = ""
                filterThumbs.values.forEach { if (!it.isRecycled) it.recycle() }
                filterThumbs.clear(); thumbBase = null; thumbPixels = null
                cardCaches.clear(); rowPools.clear()
                undoStack.clear(); redoStack.clear()
                selectedText = -1; selectedSticker = -1
                blurCache = null; blurCacheKey = ""
                replaced.forEach { if (!it.isRecycled) it.recycle() }
                updateEmptyState()
                showPanel(currentTool.ifEmpty { "filters" })
                preview.invalidate()
            }
        }
    }

    // ---------- undo / redo ----------
    private fun snapshot() = Snapshot(
        base, adj.copy(), filterIdx, sharpness,
        texts.map { it.copy() }, stickers.map { it.copy() },
        strokes.map { Stroke(it.points.map { p -> p.copyOf() }.toMutableList(), it.color, it.widthFrac) },
        frameColor, frameWidthFrac, frameStyleIdx, canvasAspect, bgMode, bgColor
    )

    private fun pushUndo() = pushUndoSnapshot(snapshot())

    private fun pushUndoSnapshot(snap: Snapshot) {
        undoStack.addLast(snap)
        while (undoStack.size > 10) undoStack.removeFirst()
        redoStack.clear()
        updateEmptyState()
    }

    /**
     * معاملة منزلق كسولة (4.9): تُلتقط لقطة ما قبل السحب ولا تُدفع
     * للتراجع (ولا تمسح الإعادة) إلا إن انتهى السحب بقيمة مختلفة
     * فعلاً — لمس المنزلق والعودة لنفس القيمة لا يصنع خطوة فارغة.
     */
    private fun sliderPush() {
        if (pendingSliderSnapshot == null) pendingSliderSnapshot = snapshot()
    }

    private fun finishSliderEdit() {
        val pending = pendingSliderSnapshot ?: return
        pendingSliderSnapshot = null
        if (!snapshotEquals(pending, snapshot())) pushUndoSnapshot(pending)
    }

    private fun snapshotEquals(a: Snapshot, b: Snapshot): Boolean =
        a.base === b.base && a.adj == b.adj && a.filterIdx == b.filterIdx &&
            a.sharpness == b.sharpness && a.texts == b.texts &&
            a.stickers == b.stickers &&
            a.frameColor == b.frameColor &&
            a.frameWidthFrac == b.frameWidthFrac &&
            a.frameStyleIdx == b.frameStyleIdx &&
            a.canvasAspect == b.canvasAspect && a.bgMode == b.bgMode &&
            a.bgColor == b.bgColor && a.strokes.size == b.strokes.size &&
            a.strokes.indices.all { i ->
                val x = a.strokes[i]; val y = b.strokes[i]
                x.color == y.color && x.widthFrac == y.widthFrac &&
                    x.points.size == y.points.size &&
                    x.points.indices.all { j ->
                        x.points[j].contentEquals(y.points[j])
                    }
            }

    private fun applySnapshot(s: Snapshot) {
        val baseChanged = s.base !== base
        base = s.base; adj = s.adj.copy(); filterIdx = s.filterIdx; sharpness = s.sharpness
        texts.clear(); texts.addAll(s.texts.map { it.copy() })
        stickers.clear(); stickers.addAll(s.stickers.map { it.copy() })
        strokes.clear(); strokes.addAll(s.strokes.map {
            Stroke(it.points.map { p -> p.copyOf() }.toMutableList(), it.color, it.widthFrac)
        })
        frameColor = s.frameColor; frameWidthFrac = s.frameWidthFrac
        frameStyleIdx = s.frameStyleIdx
        canvasAspect = s.canvasAspect; bgMode = s.bgMode; bgColor = s.bgColor
        selectedText = -1; selectedSticker = -1
        if (baseChanged) { sharpBase = null; blurCacheKey = "" }
        recomputeSharp() // also clears sharpBase when restored sharpness is 0
        updateEmptyState()
        showPanel(currentTool)
        preview.invalidate()
    }

    private fun undo() {
        if (undoStack.isEmpty()) return
        redoStack.addLast(snapshot())
        applySnapshot(undoStack.removeLast())
    }

    private fun redo() {
        if (redoStack.isEmpty()) return
        undoStack.addLast(snapshot())
        applySnapshot(redoStack.removeLast())
    }

    // ---------- panels ----------
    private fun chipRow(items: List<Pair<String, Boolean>>, onPick: (Int) -> Unit): View {
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        items.forEachIndexed { i, (label, sel) ->
            row.addView(LaqtaPhoto.chip(this, label, sel) { onPick(i) })
        }
        val scroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        scroll.addView(row)
        return scroll
    }

    private fun colorRow(selected: Int, onPick: (Int) -> Unit): View {
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for (c in LaqtaPhoto.PALETTE) {
            row.addView(LaqtaPhoto.swatch(this, c, c == selected) { onPick(c) })
        }
        val scroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        scroll.addView(row)
        return scroll
    }

    private fun hint(text: String): TextView =
        LaqtaPhoto.label(this, text, 12.5f, LaqtaPhoto.MUTED).apply {
            setPadding(0, dp(4), 0, dp(4))
        }

    private fun sectionLabel(text: String): View =
        LaqtaPhoto.label(this, text, 14f, LaqtaPhoto.CREAM, true).apply {
            setPadding(0, dp(10), 0, dp(2))
        }

    /**
     * قسم مكتبة: بحث + شرائح تصنيف بعدّها + نتائج. البحث لا يُعاد
     * بناؤه أثناء الكتابة فلا يضيع التركيز؛ النتائج وحدها تتحدث.
     */
    private fun librarySection(
        categories: List<String>, countOf: (String?) -> Int,
        getQuery: () -> String, setQuery: (String) -> Unit,
        getCat: () -> String?, setCat: (String?) -> Unit,
        buildResults: (LinearLayout) -> Unit
    ) {
        val search = EditText(this).apply {
            hint = "بحث بالاسم أو الوصف…"
            isSingleLine = true
            setTextColor(LaqtaPhoto.CREAM); setHintTextColor(LaqtaPhoto.MUTED)
            typeface = cairo; textSize = 14f
            background = LaqtaPhoto.roundedBg(LaqtaPhoto.SURFACE2, 14, this@PhotoEditorActivity)
            setPadding(dp(14), dp(9), dp(14), dp(9))
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setText(getQuery()); setSelection(getQuery().length)
        }
        panel.addView(search)
        val results = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        // شرائح التصنيف تُبنى مرة وتُلوَّن في مكانها (4.9): لا إعادة
        // بناء مع كل نقرة، وموضع تمريرها الأفقي يبقى
        val chipButtons = mutableListOf<Button>()
        fun refreshChips() {
            chipButtons.forEachIndexed { i, btn ->
                val sel = if (i == 0) getCat() == null
                    else getCat() == categories[i - 1]
                if (btn.tag == sel) return@forEachIndexed
                btn.tag = sel
                btn.setTextColor(if (sel) Color.WHITE else LaqtaPhoto.CREAM)
                btn.background = LaqtaPhoto.roundedBg(
                    if (sel) LaqtaPhoto.ORANGE_DARK else LaqtaPhoto.SURFACE2,
                    20, this)
            }
        }
        val chipRowLayout = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        val labels = listOf("الكل (${countOf(null)})") +
            categories.map { "$it (${countOf(it)})" }
        labels.forEachIndexed { i, label ->
            val btn = LaqtaPhoto.chip(this, label, false) {
                val cat = if (i == 0) null else categories[i - 1]
                if (cat != getCat()) {
                    setCat(cat); refreshChips()
                    results.removeAllViews(); buildResults(results)
                }
            }
            chipButtons.add(btn); chipRowLayout.addView(btn)
        }
        refreshChips()
        panel.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(chipRowLayout)
        })
        panel.addView(results)
        fun refresh() {
            results.removeAllViews(); buildResults(results)
        }
        search.addTextChangedListener(object : android.text.TextWatcher {
            override fun afterTextChanged(s: android.text.Editable?) {
                setQuery(s?.toString() ?: "")
                results.removeAllViews(); buildResults(results)
            }
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        })
        refresh()
    }

    /**
     * شبكة بطاقات معاد استخدامها (4.9): البطاقة تُبنى مرة لكل عنصر
     * مكتبة وصفوفها من تجمع؛ البحث والتصنيف إعادة ترتيب وتحديث
     * تحديد/معاينة فقط، بلا إنشاء Views مع كل حرف.
     */
    private fun cardGridCached(
        container: LinearLayout, key: String, total: Int,
        shown: List<Int>, cols: Int,
        make: (Int) -> View, update: (Int, View) -> Unit
    ) {
        val cache = cardCaches.getOrPut(key) {
            MutableList<View?>(total) { null }
        }
        while (cache.size < total) cache.add(null)
        val rows = rowPools.getOrPut(key) { mutableListOf() }
        var rowIdx = 0
        var i = 0
        while (i < shown.size) {
            val row = if (rowIdx < rows.size) rows[rowIdx].apply {
                removeAllViews()
            } else LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
            }.also { rows.add(it) }
            rowIdx++
            for (c in 0 until cols) {
                if (i < shown.size) {
                    val idx = shown[i++]
                    val card = cache[idx] ?: make(idx).also { cache[idx] = it }
                    (card.parent as? android.view.ViewGroup)?.removeView(card)
                    update(idx, card)
                    row.addView(card)
                } else row.addView(View(this).apply {
                    layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
                })
            }
            container.addView(row)
        }
        if (shown.isEmpty()) {
            container.addView(hint("لا نتائج — جرّب كلمة أخرى أو تصنيف «الكل»."))
        }
    }

    /** تحديث مظهر بطاقة مكتبة في مكانها (تحديد/إلغاء). */
    private fun updateLibraryCard(card: View, selected: Boolean) {
        // 5.5: كان كل حرف بحث يعيد إنشاء خلفية وخط لكل بطاقة ظاهرة
        // حتى لو تحديدها لم يتغير
        if (card.tag == selected) return
        card.tag = selected
        card.background = LaqtaPhoto.roundedBg(
            LaqtaPhoto.SURFACE2, 14, this,
            if (selected) LaqtaPhoto.ORANGE else 0)
        val label = (card as? LinearLayout)?.getChildAt(1) as? TextView
        label?.setTextColor(
            if (selected) LaqtaPhoto.ORANGE else LaqtaPhoto.CREAM)
        label?.typeface = if (selected) bold(cairo) else cairo
    }

    private fun libraryCard(
        label: String, selected: Boolean, preview: View, onClick: () -> Unit
    ): View = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        tag = selected
        background = LaqtaPhoto.roundedBg(
            LaqtaPhoto.SURFACE2, 14, this@PhotoEditorActivity,
            if (selected) LaqtaPhoto.ORANGE else 0)
        setPadding(dp(6), dp(6), dp(6), dp(4))
        layoutParams = LinearLayout.LayoutParams(
            0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
        ).apply { marginEnd = dp(6); topMargin = dp(3); bottomMargin = dp(3) }
        preview.layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(50))
        addView(preview)
        addView(LaqtaPhoto.label(this@PhotoEditorActivity, label, 12f,
            if (selected) LaqtaPhoto.ORANGE else LaqtaPhoto.CREAM, selected).apply {
            gravity = Gravity.CENTER; maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(0, dp(3), 0, 0)
        })
        setOnClickListener { onClick() }
    }

    private fun showPanel(tool: String) {
        // إعادة بناء نفس اللوحة (اختيار لون/نمط…) لا تقفز بالتمرير
        // للأعلى؛ الانتقال لأداة أخرى يبدأ من الأعلى (4.9)
        val keepScroll = if (tool == currentTool) panelScroll.scrollY else 0
        currentTool = tool
        mode = when (tool) {
            "draw" -> Mode.DRAW
            "text", "stickers" -> Mode.MOVE
            "crop" -> Mode.CROP
            else -> Mode.NONE
        }
        if (tool != "rotate") previewRotation = 0f
        toolTitle.text = tools.firstOrNull { it.first == tool }?.second ?: ""
        panelScroll.layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            dp(if (tool in listOf("filters", "text", "stickers", "frame")) 268 else 204))
        refreshToolBar()
        panel.removeAllViews()
        when (tool) {
            "crop" -> buildCropPanel()
            "rotate" -> buildRotatePanel()
            "filters" -> buildFiltersPanel()
            "adjust" -> buildAdjustPanel()
            "text" -> buildTextPanel()
            "stickers" -> buildStickersPanel()
            "draw" -> buildDrawPanel()
            "frame" -> buildFramePanel()
            "background" -> buildBackgroundPanel()
        }
        panelScroll.post { panelScroll.scrollTo(0, keepScroll) }
        preview.invalidate()
    }

    private val cropRatios = listOf(
        "حر (كاملة)" to 0f, "1:1" to 1f, "4:5" to 0.8f, "3:4" to 0.75f,
        "9:16" to 0.5625f, "16:9" to 16f / 9f
    )

    private fun buildCropPanel() {
        panel.addView(hint("اختر نسبة، اسحب الصورة لإزاحة منطقة القص، ثم طبّق. أو اجعلها إطاراً بخلفية دون قص."))
        panel.addView(chipRow(cropRatios.map { it.first to (it.second == cropRatio) }) { i ->
            cropRatio = cropRatios[i].second
            cropOffsetX = 0f; cropOffsetY = 0f
            showPanel("crop")
        })
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(LaqtaPhoto.chip(this, "تطبيق القص", true) { applyCrop() })
        row.addView(LaqtaPhoto.chip(this, "إطار بنسبة مع خلفية", false) {
            if (cropRatio <= 0f) { toast("اختر نسبة أولاً (غير الحر)."); return@chip }
            if (canvasAspect == cropRatio) {
                toast("الصورة داخل إطار بهذه النسبة أصلاً."); return@chip
            }
            pushUndo(); canvasAspect = cropRatio; preview.invalidate()
            toast("صارت الصورة داخل إطار بهذه النسبة؛ غيّر الخلفية من أداة «خلفية».")
        })
        panel.addView(row)
    }

    private fun buildRotatePanel() {
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(LaqtaPhoto.chip(this, "تدوير 90°", false) { rotate90() })
        row.addView(LaqtaPhoto.chip(this, "قلب أفقي", false) { flip(horizontal = true) })
        row.addView(LaqtaPhoto.chip(this, "قلب عمودي", false) { flip(horizontal = false) })
        val scroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        scroll.addView(row); panel.addView(scroll)
        panel.addView(LaqtaPhoto.sliderRow(this, "استقامة (درجة)", -15, 15, 0, "°",
            onChange = { previewRotation = it.toFloat(); preview.invalidate() },
            onRelease = { /* applied via button */ }
        ))
        panel.addView(LaqtaPhoto.chip(this, "تطبيق الاستقامة", true) { applyStraighten() })
    }

    private fun buildFiltersPanel() {
        panel.addView(hint(
            "بطاقة كل فلتر معاينة حقيقية على صورتك نفسها؛ النقر يطبّق فوراً ويُحفظ كما يُرى."))
        librarySection(
            PhotoLibrary.FILTER_CATEGORIES,
            { cat -> if (cat == null) PhotoLibrary.filters.size
                else PhotoLibrary.FILTER_COUNTS[cat] ?: 0 },
            { filterQuery }, { filterQuery = it },
            { filterCat }, { filterCat = it }
        ) { results ->
            val shown = PhotoLibrary.searchIndices(
                PhotoLibrary.filters, filterQuery, filterCat,
                { it.category }, { it.searchText })
            cardGridCached(results, "filters", PhotoLibrary.filters.size,
                shown, 4,
                make = { idx ->
                    libraryCard(PhotoLibrary.filters[idx].name,
                        idx == filterIdx,
                        ImageView(this).apply {
                            scaleType = ImageView.ScaleType.CENTER_CROP
                            setImageBitmap(filterThumbnail(idx))
                        }) {
                        if (idx != filterIdx) {
                            pushUndo(); filterIdx = idx
                            // تحديث في المكان: لا إعادة بناء لوحة ولا
                            // فقدان بحث/تركيز/تمرير (4.9)
                            cardCaches["filters"]?.forEachIndexed { j, card ->
                                if (card != null) {
                                    updateLibraryCard(card, j == filterIdx)
                                }
                            }
                            val cur = PhotoLibrary.filters[filterIdx]
                            filterHintView?.text =
                                "المختار: ${cur.name} — ${cur.desc}"
                            preview.invalidate()
                        }
                    }
                },
                update = { idx, card ->
                    updateLibraryCard(card, idx == filterIdx)
                    // المصغرة من الصورة الحالية دائماً (قد تُستبدل القاعدة)،
                    // ولا تُعاد إن كانت هي نفسها المعروضة (5.5)
                    val iv = (card as LinearLayout).getChildAt(0) as ImageView
                    val bmp = filterThumbnail(idx)
                    if ((iv.drawable as? android.graphics.drawable
                            .BitmapDrawable)?.bitmap !== bmp) {
                        iv.setImageBitmap(bmp)
                    }
                })
            val cur = PhotoLibrary.filters[filterIdx]
            filterHintView = hint("المختار: ${cur.name} — ${cur.desc}")
            results.addView(filterHintView)
        }
    }

    /** مصغرة فلتر من صورتك الحالية (96×72، مخزنة؛ تُبطل عند تغير الصورة). */
    private fun filterThumbnail(idx: Int): Bitmap {
        if (thumbBase !== base) {
            thumbBase = base; thumbPixels = null
            filterThumbs.values.forEach { if (!it.isRecycled) it.recycle() }
            filterThumbs.clear()
        }
        return filterThumbs.getOrPut(idx) {
            val px = thumbPixels ?: makeThumbPixels().also { thumbPixels = it }
            val graded = PhotoLibrary.applyMatrix(
                px, PhotoLibrary.filters[idx].matrix)
            Bitmap.createBitmap(graded, 96, 72, Bitmap.Config.ARGB_8888)
        }
    }

    private fun makeThumbPixels(): IntArray {
        val b = base
        if (b == null) {
            // مشهد تجريبي مرسوم داخل التطبيق قبل اختيار صورة
            val px = IntArray(96 * 72)
            for (y in 0 until 72) for (x in 0 until 96) {
                val fx = x / 96f; val fy = y / 72f
                px[y * 96 + x] = when {
                    fy > 0.88f -> intArrayOf(
                        0xFFDC3C32.toInt(), 0xFFF0A028.toInt(), 0xFFF0DC50.toInt(),
                        0xFF46B45A.toInt(), 0xFF325ADC.toInt(), 0xFF9650C8.toInt()
                    )[(fx * 6).toInt().coerceIn(0, 5)]
                    (fx - 0.72f) * (fx - 0.72f) + (fy - 0.3f) * (fy - 0.3f) < 0.012f ->
                        0xFFFFD65A.toInt()
                    fy >= 0.72f -> (0xFF shl 24) or (60 shl 16) or (150 shl 8) or 70
                    else -> (0xFF shl 24) or ((90 + fy * 60).toInt() shl 16) or
                        ((150 - fy * 30).toInt() shl 8) or 220
                }
            }
            return px
        }
        val scale = max(96f / b.width, 72f / b.height)
        val sw = max(96, (b.width * scale).toInt())
        val sh = max(72, (b.height * scale).toInt())
        val scaled = Bitmap.createScaledBitmap(b, sw, sh, true)
        val crop = Bitmap.createBitmap(
            scaled, (sw - 96) / 2, (sh - 72) / 2, 96, 72)
        val px = IntArray(96 * 72)
        crop.getPixels(px, 0, 96, 0, 0, 96, 72)
        if (crop !== scaled) crop.recycle()
        if (scaled !== b) scaled.recycle()
        return px
    }

    private fun buildAdjustPanel() {
        fun adjSlider(title: String, get: () -> Int, set: (Int) -> Unit) =
            LaqtaPhoto.sliderRow(this, title, -100, 100, get(), "%",
                onChange = { sliderPush(); set(it); preview.invalidate() },
                onRelease = { finishSliderEdit() })
        panel.addView(adjSlider("السطوع", { adj.brightness }) { adj.brightness = it })
        panel.addView(adjSlider("التباين", { adj.contrast }) { adj.contrast = it })
        panel.addView(adjSlider("التشبع", { adj.saturation }) { adj.saturation = it })
        panel.addView(adjSlider("الحرارة (بارد ↔ دافئ)", { adj.temperature }) { adj.temperature = it })
        panel.addView(adjSlider("الظلال", { adj.shadows }) { adj.shadows = it })
        panel.addView(adjSlider("الإضاءات", { adj.highlights }) { adj.highlights = it })
        panel.addView(LaqtaPhoto.sliderRow(this, "الحدة", -100, 100, sharpness, "%",
            onChange = { sliderPush(); sharpness = it },
            onRelease = { finishSliderEdit(); recomputeSharp() }
        ))
        panel.addView(hint("الحدة تُطبق عند رفع إصبعك عن المنزلق."))
        panel.addView(LaqtaPhoto.chip(this, "تصفير التعديلات", false) {
            if (adj == Adj() && sharpness == 0) return@chip
            pushUndo(); adj = Adj(); sharpness = 0; sharpBase = null
            showPanel("adjust")
        })
    }

    private fun buildTextPanel() {
        val input = EditText(this).apply {
            hint = "اكتب نصك هنا…"
            setTextColor(LaqtaPhoto.CREAM)
            setHintTextColor(LaqtaPhoto.MUTED)
            typeface = cairo
            background = LaqtaPhoto.roundedBg(LaqtaPhoto.SURFACE2, 14, this@PhotoEditorActivity)
            setPadding(dp(14), dp(10), dp(14), dp(10))
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            textDirection = View.TEXT_DIRECTION_RTL
            setText(textDraft)
            setSelection(textDraft.length)
            addTextChangedListener(object : android.text.TextWatcher {
                override fun afterTextChanged(s: android.text.Editable?) {
                    textDraft = s?.toString() ?: ""
                    // عينة بطاقات الأنماط تتبع الكتابة فوراً (4.9):
                    // كانت تبقى من النص القديم حتى إعادة فتح اللوحة
                    textSample = textDraft.trim().ifEmpty {
                        texts.getOrNull(selectedText)?.text ?: "لقطة"
                    }
                    cardTextSample = textSample
                    cardCaches["textStyles"]?.forEach { card ->
                        (card as? LinearLayout)?.getChildAt(0)?.invalidate()
                    }
                }
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            })
        }
        panel.addView(input)
        panel.addView(sectionLabel("أنماط جاهزة"))
        panel.addView(hint(
            "النقر يطبّق على النص المحدد، أو يجهّز النمط لنصك التالي. " +
                "بطاقة النمط مرسومة بنفس محرك الحفظ."))
        librarySection(
            PhotoLibrary.TEXT_CATEGORIES,
            { cat -> if (cat == null) PhotoLibrary.textStyles.size
                else PhotoLibrary.TEXT_COUNTS[cat] ?: 0 },
            { textStyleQuery }, { textStyleQuery = it },
            { textStyleCat }, { textStyleCat = it }
        ) { results ->
            val shown = PhotoLibrary.searchIndices(
                PhotoLibrary.textStyles, textStyleQuery, textStyleCat,
                { it.category }, { it.searchText })
            textSample = textDraft.trim().ifEmpty {
                texts.getOrNull(selectedText)?.text ?: "لقطة"
            }
            val sampleStale = cardTextSample != textSample
            cardTextSample = textSample
            cardGridCached(results, "textStyles",
                PhotoLibrary.textStyles.size, shown, 3,
                make = { idx ->
                    val st = PhotoLibrary.textStyles[idx]
                    libraryCard(st.name, false, textStylePreview(st)) {
                        applyTextStyle(st)
                    }
                },
                update = { idx, card ->
                    val st = PhotoLibrary.textStyles[idx]
                    val sel = texts.getOrNull(selectedText)
                    val selected = if (sel != null) styleMatches(st, sel)
                        else st.fontId == textFontId && st.color == textColor &&
                            st.bgColor == textBgColor &&
                            st.outlineColor == textOutlineColor &&
                            st.outlineFrac == textOutlineFrac &&
                            st.sizeFrac == textSizeFrac &&
                            st.shadow == textShadow && st.skew == textSkew
                    updateLibraryCard(card, selected)
                    if (sampleStale) {
                        (card as LinearLayout).getChildAt(0).invalidate()
                    }
                })
        }
        panel.addView(sectionLabel("الخط"))
        val fontChoices = TextFonts.choices.filter {
            it.id in listOf("cairo_bold", "cairo", "cairo_italic",
                "tajawal_bold", "tajawal", "almarai_bold", "almarai",
                "serif_bold", "serif_italic", "system_bold",
                "monospace_bold", "roboto_bold")
        }
        panel.addView(chipRow(fontChoices.map { it.label to (it.id == textFontId) }) { i ->
            val id = fontChoices[i].id
            // بلا نص محدد كان نقر الخط الحالي يعيد بناء اللوحة (6.1)
            if (id == textFontId &&
                (selectedText !in texts.indices ||
                    texts[selectedText].fontId == id)) {
                return@chipRow
            }
            textFontId = id
            if (selectedText in texts.indices) {
                pushUndo(); texts[selectedText].fontId = id
            }
            showPanel("text"); preview.invalidate()
        })
        panel.addView(hint(
            "Cairo وTajawal وAlmarai وRoboto مدمجة بتراخيصها، " +
                "والباقي خطوط نظام أندرويد."))
        panel.addView(sectionLabel("اللون والحجم"))
        panel.addView(colorRow(textColor) { c ->
            if (c == textColor &&
                (selectedText !in texts.indices ||
                    texts[selectedText].color == c)) return@colorRow
            textColor = c
            if (selectedText in texts.indices) { pushUndo(); texts[selectedText].color = c }
            showPanel("text"); preview.invalidate()
        })
        panel.addView(LaqtaPhoto.sliderRow(this, "حجم النص", 3, 30,
            (textSizeFrac * 100).toInt(), "%",
            onChange = { v ->
                if (selectedText in texts.indices) sliderPush()
                textSizeFrac = v / 100f
                if (selectedText in texts.indices) texts[selectedText].sizeFrac = textSizeFrac
                preview.invalidate()
            },
            onRelease = { finishSliderEdit() }
        ))
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(LaqtaPhoto.chip(this, "إضافة النص", true) {
            val t = input.text.toString().trim()
            if (base == null) { toast("اختر صورة أولاً."); return@chip }
            if (t.isEmpty()) { toast("اكتب نصاً أولاً."); return@chip }
            pushUndo()
            texts.add(TextItem(
                t, 0.5f, 0.5f, textSizeFrac, textColor, textFontId,
                textOutlineColor, textOutlineFrac, textBgColor, textShadow, textSkew))
            selectedText = texts.lastIndex; selectedSticker = -1
            input.text.clear()
            textDraft = ""
            preview.invalidate()
            toast("أُضيف النص — اسحبه على الصورة لتحريكه.")
        })
        row.addView(LaqtaPhoto.chip(this, "حذف المحدد", false) {
            if (selectedText in texts.indices) {
                pushUndo(); texts.removeAt(selectedText); selectedText = -1
                preview.invalidate()
            } else toast("المس نصاً على الصورة لتحديده أولاً.")
        })
        panel.addView(row)
    }

    private fun styleMatches(
        st: PhotoLibrary.PhotoTextStyle, t: TextItem
    ): Boolean = st.fontId == t.fontId && st.color == t.color &&
        st.outlineColor == t.outlineColor && st.bgColor == t.bgColor &&
        st.shadow == t.shadow && st.skew == t.skew &&
        st.sizeFrac == t.sizeFrac && st.outlineFrac == t.outlineFrac

    private fun applyTextStyle(st: PhotoLibrary.PhotoTextStyle) {
        // نمط مطبق أصلاً (محدداً وافتراضياً): لا إعادة بناء لوحة (6.1)
        val cur = texts.getOrNull(selectedText)
        if ((cur == null || styleMatches(st, cur)) &&
            st.fontId == textFontId && st.color == textColor &&
            st.outlineColor == textOutlineColor &&
            st.outlineFrac == textOutlineFrac && st.bgColor == textBgColor &&
            st.shadow == textShadow && st.skew == textSkew &&
            st.sizeFrac == textSizeFrac) return
        textFontId = st.fontId; textColor = st.color
        textOutlineColor = st.outlineColor; textOutlineFrac = st.outlineFrac
        textBgColor = st.bgColor; textShadow = st.shadow; textSkew = st.skew
        textSizeFrac = st.sizeFrac
        val sel = texts.getOrNull(selectedText)
        if (sel != null && !styleMatches(st, sel)) {
            pushUndo()
            sel.fontId = st.fontId; sel.color = st.color
            sel.outlineColor = st.outlineColor; sel.outlineFrac = st.outlineFrac
            sel.bgColor = st.bgColor; sel.shadow = st.shadow; sel.skew = st.skew
            sel.sizeFrac = st.sizeFrac
        }
        showPanel("text"); preview.invalidate()
    }

    private fun textStylePreview(
        st: PhotoLibrary.PhotoTextStyle
    ): View = object : View(this@PhotoEditorActivity) {
        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            canvas.drawColor(Color.parseColor("#3A2E22"))
            val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = st.color
                textSize = dp(17).toFloat()
                typeface = TextFonts.typeface(this@PhotoEditorActivity, st.fontId)
                textAlign = Paint.Align.CENTER
                textSkewX = st.skew
            }
            val line = textSample.lineSequence().firstOrNull() ?: "لقطة"
            val w = tp.measureText(line)
            val cx = width / 2f; val cy = height / 2f
            if (st.bgColor != 0) {
                val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = st.bgColor }
                canvas.drawRoundRect(
                    RectF(cx - w / 2 - dp(8), cy - dp(15),
                        cx + w / 2 + dp(8), cy + dp(15)),
                    dp(9).toFloat(), dp(9).toFloat(), bg)
            }
            if (st.outlineColor != 0 && st.outlineFrac > 0f) {
                val op = Paint(tp).apply {
                    color = st.outlineColor; style = Paint.Style.STROKE
                    strokeWidth = tp.textSize * st.outlineFrac * 2f
                    strokeJoin = Paint.Join.ROUND
                }
                canvas.drawText(line, cx, cy + tp.textSize * 0.35f, op)
            }
            if (st.shadow) tp.setShadowLayer(
                tp.textSize * 0.06f, 0f, tp.textSize * 0.03f,
                Color.argb(160, 0, 0, 0))
            canvas.drawText(line, cx, cy + tp.textSize * 0.35f, tp)
        }
    }

    private fun buildStickersPanel() {
        panel.addView(hint(
            "ملصقات مرسومة داخل التطبيق؛ النقر على بطاقة يضيفها فوراً " +
                "لمنتصف الصورة، ثم اسحبها وغيّر لونها وحجمها."))
        librarySection(
            PhotoLibrary.STICKER_CATEGORIES,
            { cat -> if (cat == null) PhotoLibrary.stickers.size
                else PhotoLibrary.STICKER_COUNTS[cat] ?: 0 },
            { stickerQuery }, { stickerQuery = it },
            { stickerCat }, { stickerCat = it }
        ) { results ->
            val shown = PhotoLibrary.searchIndices(
                PhotoLibrary.stickers, stickerQuery, stickerCat,
                { it.category }, { it.searchText })
            val stickerStale = cardStickerColor != stickerColor
            cardStickerColor = stickerColor
            cardGridCached(results, "stickers", PhotoLibrary.stickers.size,
                shown, 5,
                make = { shape ->
                    libraryCard(PhotoLibrary.stickers[shape].name,
                        shape == stickerShape,
                        object : View(this@PhotoEditorActivity) {
                            override fun onDraw(canvas: Canvas) {
                                super.onDraw(canvas)
                                drawShape(canvas, shape, width / 2f,
                                    height / 2f,
                                    min(width, height) * 0.72f, stickerColor)
                            }
                        }) {
                        if (base == null) {
                            toast("اختر صورة أولاً."); return@libraryCard
                        }
                        stickerShape = shape
                        pushUndo()
                        stickers.add(StickerItem(
                            shape, 0.5f, 0.5f, stickerSizeFrac, stickerColor))
                        selectedSticker = stickers.lastIndex; selectedText = -1
                        cardCaches["stickers"]?.forEachIndexed { j, card ->
                            if (card != null) {
                                updateLibraryCard(card, j == stickerShape)
                            }
                        }
                        preview.invalidate()
                    }
                },
                update = { shape, card ->
                    updateLibraryCard(card, shape == stickerShape)
                    if (stickerStale) {
                        (card as LinearLayout).getChildAt(0).invalidate()
                    }
                })
        }
        panel.addView(sectionLabel("لون وحجم المحدد"))
        panel.addView(colorRow(stickerColor) { c ->
            if (c == stickerColor &&
                (selectedSticker !in stickers.indices ||
                    stickers[selectedSticker].color == c)) return@colorRow
            stickerColor = c
            if (selectedSticker in stickers.indices) {
                pushUndo(); stickers[selectedSticker].color = c
            }
            showPanel("stickers"); preview.invalidate()
        })
        panel.addView(LaqtaPhoto.sliderRow(this, "حجم الملصق", 4, 50,
            (stickerSizeFrac * 100).toInt(), "%",
            onChange = { v ->
                if (selectedSticker in stickers.indices) sliderPush()
                stickerSizeFrac = v / 100f
                if (selectedSticker in stickers.indices) {
                    stickers[selectedSticker].sizeFrac = stickerSizeFrac
                }
                preview.invalidate()
            },
            onRelease = { finishSliderEdit() }
        ))
        panel.addView(LaqtaPhoto.chip(this, "حذف المحدد", false) {
            if (selectedSticker in stickers.indices) {
                pushUndo(); stickers.removeAt(selectedSticker); selectedSticker = -1
                preview.invalidate()
            } else toast("المس ملصقاً على الصورة لتحديده أولاً.")
        })
    }

    private fun buildDrawPanel() {
        panel.addView(hint("ارسم أو وقّع بإصبعك فوق الصورة."))
        panel.addView(colorRow(brushColor) { c -> brushColor = c; showPanel("draw") })
        panel.addView(LaqtaPhoto.sliderRow(this, "حجم الفرشاة", 2, 60,
            (brushWidthFrac * 1000).toInt(), "",
            onChange = { brushWidthFrac = it / 1000f },
            onRelease = { finishSliderEdit() }
        ))
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(LaqtaPhoto.chip(this, "حذف آخر خط", false) {
            if (strokes.isNotEmpty()) { pushUndo(); strokes.removeAt(strokes.lastIndex); preview.invalidate() }
        })
        row.addView(LaqtaPhoto.chip(this, "مسح كل الرسم", false) {
            if (strokes.isNotEmpty()) { pushUndo(); strokes.clear(); preview.invalidate() }
        })
        panel.addView(row)
    }

    private fun buildFramePanel() {
        panel.addView(hint(
            "بطاقة كل إطار مرسومة بنفس رسم الحفظ ولونك الحالي؛ النقر يطبّق فوراً."))
        librarySection(
            PhotoLibrary.FRAME_CATEGORIES,
            { cat -> if (cat == null) PhotoLibrary.frames.size
                else PhotoLibrary.FRAME_COUNTS[cat] ?: 0 },
            { frameQuery }, { frameQuery = it },
            { frameCat }, { frameCat = it }
        ) { results ->
            val shown = PhotoLibrary.searchIndices(
                PhotoLibrary.frames, frameQuery, frameCat,
                { it.category }, { it.searchText })
            val frameStale = cardFrameColor != frameColor ||
                cardFrameWidth != frameWidthFrac
            cardFrameColor = frameColor; cardFrameWidth = frameWidthFrac
            cardGridCached(results, "frames", PhotoLibrary.frames.size,
                shown, 4,
                make = { idx ->
                    val f = PhotoLibrary.frames[idx]
                    libraryCard(f.name, idx == frameStyleIdx,
                        object : View(this@PhotoEditorActivity) {
                            override fun onDraw(canvas: Canvas) {
                                super.onDraw(canvas)
                                canvas.drawColor(Color.parseColor("#8A6F55"))
                                canvas.drawCircle(width * 0.72f,
                                    height * 0.32f,
                                    min(width, height) * 0.16f,
                                    Paint(Paint.ANTI_ALIAS_FLAG).apply {
                                        color = Color.parseColor("#F5C86B")
                                    })
                                if (f.kind != PhotoLibrary.FrameKind.NONE) {
                                    // اللون والسماكة الحاليان عند الرسم
                                    drawFrame(canvas, width.toFloat(),
                                        height.toFloat(), f.kind,
                                        if (frameColor != 0) frameColor
                                        else Color.WHITE, frameWidthFrac)
                                }
                            }
                        }) {
                        if (idx != frameStyleIdx) {
                            pushUndo()
                            frameStyleIdx = idx
                            if (f.kind != PhotoLibrary.FrameKind.NONE &&
                                frameColor == 0) {
                                frameColor = Color.WHITE
                            }
                            // معاينة البطاقة لا تعتمد على التحديد، فلا
                            // إعادة رسم لها مع كل نقرة (5.5)
                            cardCaches["frames"]?.forEachIndexed { j, card ->
                                if (card != null) {
                                    updateLibraryCard(card, j == frameStyleIdx)
                                }
                            }
                            val cur = PhotoLibrary.frames[frameStyleIdx]
                            frameHintView?.text =
                                "المختار: ${cur.name} — ${cur.desc}"
                            preview.invalidate()
                        }
                    }
                },
                update = { idx, card ->
                    updateLibraryCard(card, idx == frameStyleIdx)
                    if (frameStale) {
                        (card as LinearLayout).getChildAt(0).invalidate()
                    }
                })
            val cur = PhotoLibrary.frames[frameStyleIdx]
            frameHintView = hint("المختار: ${cur.name} — ${cur.desc}")
            results.addView(frameHintView)
        }
        panel.addView(sectionLabel("اللون والسماكة"))
        panel.addView(colorRow(frameColor) { c ->
            if (c == frameColor &&
                frameStyleIdx != 0) return@colorRow
            pushUndo(); frameColor = c
            if (frameStyleIdx == 0) {
                frameStyleIdx = PhotoLibrary.frames.indexOfFirst {
                    it.kind == PhotoLibrary.FrameKind.DOUBLE
                }
            }
            showPanel("frame"); preview.invalidate()
        })
        panel.addView(LaqtaPhoto.sliderRow(this, "سماكة الإطار", 1, 10,
            (frameWidthFrac * 100).toInt().coerceAtLeast(1), "%",
            onChange = { v ->
                if (frameStyleIdx != 0) sliderPush()
                frameWidthFrac = v / 100f; preview.invalidate()
                cardFrameWidth = frameWidthFrac
                cardCaches["frames"]?.forEach { card ->
                    (card as? LinearLayout)?.getChildAt(0)?.invalidate()
                }
            },
            onRelease = { finishSliderEdit() }
        ))
    }

    private fun buildBackgroundPanel() {
        panel.addView(hint("نسبة الإطار النهائي والخلفية حول الصورة (دون قصها)."))
        val ratios = listOf(
            "مثل الصورة" to 0f, "1:1" to 1f, "4:5" to 0.8f, "3:4" to 0.75f,
            "9:16" to 0.5625f, "16:9" to 16f / 9f
        )
        panel.addView(chipRow(ratios.map { it.first to (it.second == canvasAspect) }) { i ->
            if (ratios[i].second == canvasAspect) return@chipRow
            pushUndo(); canvasAspect = ratios[i].second; showPanel("background")
        })
        panel.addView(chipRow(listOf(
            "خلفية مموّهة من الصورة" to (bgMode == 0),
            "خلفية لون" to (bgMode == 1)
        )) { i ->
            if (i == bgMode) return@chipRow
            pushUndo(); bgMode = i; showPanel("background")
        })
        if (bgMode == 1) {
            panel.addView(colorRow(bgColor) { c ->
                if (c == bgColor) return@colorRow
                pushUndo(); bgColor = c; showPanel("background")
            })
        }
    }

    // ---------- destructive ops (with overlay remapping) ----------
    private fun remapOverlays(fn: (Float, Float) -> FloatArray) {
        for (t in texts) { val p = fn(t.x, t.y); t.x = p[0]; t.y = p[1] }
        for (s in stickers) { val p = fn(s.x, s.y); s.x = p[0]; s.y = p[1] }
        for (st in strokes) {
            for (i in st.points.indices) st.points[i] = fn(st.points[i][0], st.points[i][1])
        }
    }

    private fun replaceBase(newBmp: Bitmap) {
        base = newBmp
        sharpBase = null
        blurCacheKey = ""
        recomputeSharp()
        preview.invalidate()
    }

    private fun rotate90() {
        val b = base ?: return toast("اختر صورة أولاً.")
        pushUndo()
        val m = Matrix().apply { postRotate(90f) }
        val out = Bitmap.createBitmap(b, 0, 0, b.width, b.height, m, true)
        remapOverlays { x, y -> floatArrayOf(1f - y, x) }
        replaceBase(out)
    }

    private fun flip(horizontal: Boolean) {
        val b = base ?: return toast("اختر صورة أولاً.")
        pushUndo()
        val m = Matrix().apply { postScale(if (horizontal) -1f else 1f, if (horizontal) 1f else -1f) }
        val out = Bitmap.createBitmap(b, 0, 0, b.width, b.height, m, true)
        if (horizontal) remapOverlays { x, y -> floatArrayOf(1f - x, y) }
        else remapOverlays { x, y -> floatArrayOf(x, 1f - y) }
        replaceBase(out)
    }

    private fun applyStraighten() {
        val b = base ?: return toast("اختر صورة أولاً.")
        if (previewRotation == 0f) { toast("حرّك منزلق الاستقامة أولاً."); return }
        pushUndo()
        val rad = Math.toRadians(previewRotation.toDouble())
        val cos = abs(Math.cos(rad)); val sin = abs(Math.sin(rad))
        val nw = (b.width * cos + b.height * sin).toInt().coerceAtLeast(1)
        val nh = (b.width * sin + b.height * cos).toInt().coerceAtLeast(1)
        val out = Bitmap.createBitmap(nw, nh, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(if (bgMode == 1) bgColor else Color.BLACK)
        canvas.translate(nw / 2f, nh / 2f)
        canvas.rotate(previewRotation)
        canvas.drawBitmap(b, -b.width / 2f, -b.height / 2f, Paint(Paint.FILTER_BITMAP_FLAG))
        previewRotation = 0f
        // Overlays stay approximately in place (angle is small by design).
        replaceBase(out)
        showPanel("rotate")
    }

    /** Crop window in base pixels for current ratio/offset, or null for free. */
    private fun cropWindow(b: Bitmap): RectF? {
        if (cropRatio <= 0f) return null
        val baseRatio = b.width.toFloat() / b.height
        val cw: Float; val ch: Float
        if (cropRatio > baseRatio) { cw = b.width.toFloat(); ch = cw / cropRatio }
        else { ch = b.height.toFloat(); cw = ch * cropRatio }
        val maxOffX = (b.width - cw) / 2f
        val maxOffY = (b.height - ch) / 2f
        val left = (b.width - cw) / 2f + cropOffsetX * maxOffX
        val top = (b.height - ch) / 2f + cropOffsetY * maxOffY
        return RectF(left, top, left + cw, top + ch)
    }

    private fun applyCrop() {
        val b = base ?: return toast("اختر صورة أولاً.")
        val win = cropWindow(b) ?: run { toast("اختر نسبة قص أولاً (غير الحر)."); return }
        if (win.width() >= b.width * 0.995f && win.height() >= b.height * 0.995f) {
            toast("الصورة على هذه النسبة أصلاً — لا قص يلزم."); return
        }
        pushUndo()
        val left = win.left.toInt().coerceIn(0, b.width - 1)
        val top = win.top.toInt().coerceIn(0, b.height - 1)
        val w = win.width().toInt().coerceIn(1, b.width - left)
        val h = win.height().toInt().coerceIn(1, b.height - top)
        val out = Bitmap.createBitmap(b, left, top, w, h)
        remapOverlays { x, y ->
            floatArrayOf((x * b.width - left) / w, (y * b.height - top) / h)
        }
        texts.removeAll { it.x !in -0.05f..1.05f || it.y !in -0.05f..1.05f }
        stickers.removeAll { it.x !in -0.05f..1.05f || it.y !in -0.05f..1.05f }
        selectedText = -1; selectedSticker = -1
        canvasAspect = 0f
        cropOffsetX = 0f; cropOffsetY = 0f
        replaceBase(out)
        toast("تم القص.")
    }

    // ---------- sharpness (real convolution, applied on slider release) ----------
    private fun recomputeSharp() {
        val b = base ?: return
        if (sharpness == 0) { sharpBase = null; preview.invalidate(); return }
        val amount = sharpness
        executor.execute {
            val result = try {
                if (amount > 0) sharpen(b, amount / 100f * 0.9f)
                else soften(b, -amount / 100f)
            } catch (e: Exception) { null } catch (e: OutOfMemoryError) { null }
            runOnUiThread {
                if (base === b && sharpness == amount) {
                    sharpBase = result
                    preview.invalidate()
                }
            }
        }
    }

    private fun sharpen(src: Bitmap, k: Float): Bitmap {
        val w = src.width; val h = src.height
        val px = IntArray(w * h)
        src.getPixels(px, 0, w, 0, 0, w, h)
        val out = px.copyOf()
        val center = 1f + 4f * k
        for (y in 1 until h - 1) {
            var i = y * w + 1
            for (x in 1 until w - 1) {
                val c = px[i]
                var r = ((c shr 16) and 0xFF) * center
                var g = ((c shr 8) and 0xFF) * center
                var bl = (c and 0xFF) * center
                var p = px[i - 1]
                r -= ((p shr 16) and 0xFF) * k; g -= ((p shr 8) and 0xFF) * k; bl -= (p and 0xFF) * k
                p = px[i + 1]
                r -= ((p shr 16) and 0xFF) * k; g -= ((p shr 8) and 0xFF) * k; bl -= (p and 0xFF) * k
                p = px[i - w]
                r -= ((p shr 16) and 0xFF) * k; g -= ((p shr 8) and 0xFF) * k; bl -= (p and 0xFF) * k
                p = px[i + w]
                r -= ((p shr 16) and 0xFF) * k; g -= ((p shr 8) and 0xFF) * k; bl -= (p and 0xFF) * k
                out[i] = (c and (0xFF shl 24)) or
                    (r.toInt().coerceIn(0, 255) shl 16) or
                    (g.toInt().coerceIn(0, 255) shl 8) or
                    bl.toInt().coerceIn(0, 255)
                i++
            }
        }
        return Bitmap.createBitmap(out, w, h, Bitmap.Config.ARGB_8888)
    }

    private fun soften(src: Bitmap, amount: Float): Bitmap {
        val small = Bitmap.createScaledBitmap(
            src, max(8, src.width / 6), max(8, src.height / 6), true)
        val blurred = Bitmap.createScaledBitmap(small, src.width, src.height, true)
        small.recycle()
        val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawBitmap(src, 0f, 0f, null)
        canvas.drawBitmap(blurred, 0f, 0f,
            Paint().apply { alpha = (amount * 200).toInt().coerceIn(0, 220) })
        blurred.recycle()
        return out
    }

    // ---------- color ----------
    private fun adjustmentMatrix(): ColorMatrix {
        val sat = ColorMatrix().apply { setSaturation(1f + adj.saturation / 100f) }
        val a = sat.array
        val contrast = 1f + adj.contrast / 100f
        val tempR = 1f + adj.temperature / 300f
        val tempB = 1f - adj.temperature / 300f
        val shadowScale = 1f - adj.shadows / 400f
        val hiScale = 1f + adj.highlights / 300f
        val offset = adj.brightness * 1.2f + (1f - contrast) * 127.5f +
            adj.shadows * 0.55f - adj.highlights * 0.18f
        val scales = floatArrayOf(
            contrast * tempR * shadowScale * hiScale,
            contrast * shadowScale * hiScale,
            contrast * tempB * shadowScale * hiScale
        )
        for (row in 0..2) {
            for (col in 0..3) a[row * 5 + col] *= scales[row]
            a[row * 5 + 4] = a[row * 5 + 4] * scales[row] + offset
        }
        return sat
    }

    private fun combinedMatrix(): ColorMatrix {
        val key = "$filterIdx|${adj.brightness}|${adj.contrast}|" +
            "${adj.saturation}|${adj.temperature}|${adj.shadows}|${adj.highlights}"
        matrixCache?.let { if (matrixCacheKey == key) return it }
        val filter = ColorMatrix(
            PhotoLibrary.filters[filterIdx].matrix.copyOf())
        val result = ColorMatrix()
        result.setConcat(filter, adjustmentMatrix())
        matrixCacheKey = key; matrixCache = result
        return result
    }

    // ---------- geometry + rendering (single source for preview & export) ----------
    private fun canvasSize(b: Bitmap): IntArray {
        if (canvasAspect <= 0f) return intArrayOf(b.width, b.height)
        val longest = max(b.width, b.height)
        return if (canvasAspect >= 1f) {
            intArrayOf(longest, max(1, (longest / canvasAspect).toInt()))
        } else {
            intArrayOf(max(1, (longest * canvasAspect).toInt()), longest)
        }
    }

    private fun imageRect(b: Bitmap, cw: Float, ch: Float): RectF {
        val scale = min(cw / b.width, ch / b.height)
        val w = b.width * scale; val h = b.height * scale
        return RectF((cw - w) / 2f, (ch - h) / 2f, (cw + w) / 2f, (ch + h) / 2f)
    }

    private fun blurredBackground(b: Bitmap, w: Int, h: Int): Bitmap {
        val key = "${System.identityHashCode(b)}_${w}x$h"
        val cached = blurCache
        if (cached != null && blurCacheKey == key && !cached.isRecycled) return cached
        val made = LaqtaPhoto.blurredCopy(b, w, h)
        if (cached != null && cached !== made && !cached.isRecycled) cached.recycle()
        blurCache = made; blurCacheKey = key
        return made
    }

    /**
     * Draws the whole scene into [canvas] sized [cw]x[ch] (canvas pixels).
     * Overlay coordinates are normalized to the image rect, so the same code
     * renders the on-screen preview and the exported file identically.
     */
    private fun drawScene(canvas: Canvas, cw: Float, ch: Float, forExport: Boolean) {
        val b = base ?: return
        val rect = imageRect(b, cw, ch)
        if (showOriginal && !forExport) {
            canvas.drawColor(Color.BLACK)
            canvas.drawBitmap(b, null, rect, Paint(Paint.FILTER_BITMAP_FLAG))
            return
        }
        // background (letterbox)
        if (rect.width() < cw - 1 || rect.height() < ch - 1) {
            if (bgMode == 0) {
                val blur = blurredBackground(b, cw.toInt().coerceAtLeast(1), ch.toInt().coerceAtLeast(1))
                canvas.drawBitmap(blur, null, RectF(0f, 0f, cw, ch), Paint(Paint.FILTER_BITMAP_FLAG))
            } else {
                canvas.drawColor(bgColor)
            }
        } else {
            canvas.drawColor(Color.BLACK)
        }
        // photo with filter + adjustments
        val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG).apply {
            colorFilter = ColorMatrixColorFilter(combinedMatrix())
        }
        val source = sharpBase ?: b
        if (previewRotation != 0f && !forExport) {
            canvas.save()
            canvas.rotate(previewRotation, rect.centerX(), rect.centerY())
            canvas.drawBitmap(source, null, rect, paint)
            canvas.restore()
        } else {
            canvas.drawBitmap(source, null, rect, paint)
        }
        val unit = rect.width()
        // drawing strokes
        for (stroke in strokes) {
            if (stroke.points.size == 1) {
                val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = stroke.color }
                canvas.drawCircle(
                    rect.left + stroke.points[0][0] * rect.width(),
                    rect.top + stroke.points[0][1] * rect.height(),
                    max(1f, stroke.widthFrac * unit) / 2f, dot)
                continue
            }
            if (stroke.points.size < 2) continue
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = stroke.color
                style = Paint.Style.STROKE
                strokeWidth = max(1f, stroke.widthFrac * unit)
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
            }
            val path = Path()
            path.moveTo(rect.left + stroke.points[0][0] * rect.width(),
                rect.top + stroke.points[0][1] * rect.height())
            for (pt in stroke.points.drop(1)) {
                path.lineTo(rect.left + pt[0] * rect.width(), rect.top + pt[1] * rect.height())
            }
            canvas.drawPath(path, p)
        }
        // stickers
        stickers.forEachIndexed { i, s ->
            drawShape(canvas, s.shape,
                rect.left + s.x * rect.width(), rect.top + s.y * rect.height(),
                s.sizeFrac * unit, s.color)
            if (!forExport && i == selectedSticker) {
                drawSelection(canvas, rect.left + s.x * rect.width(),
                    rect.top + s.y * rect.height(), s.sizeFrac * unit * 0.62f)
            }
        }
        // texts (نفس رسم بطاقات الأنماط: خط/حد/خلفية/ظل/ميلان)
        texts.forEachIndexed { i, t ->
            val cx = rect.left + t.x * rect.width()
            val cy = rect.top + t.y * rect.height()
            val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = t.color
                textSize = max(6f, t.sizeFrac * unit)
                typeface = TextFonts.typeface(this@PhotoEditorActivity, t.fontId)
                textAlign = Paint.Align.CENTER
                textSkewX = t.skew
            }
            val lines = t.text.split("\n")
            val lineH = tp.textSize * 1.25f
            val textW = lines.maxOfOrNull { tp.measureText(it) } ?: 0f
            if (t.bgColor != 0) {
                val padX = tp.textSize * 0.45f; val padY = tp.textSize * 0.28f
                val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = t.bgColor }
                canvas.drawRoundRect(
                    RectF(cx - textW / 2 - padX,
                        cy - lineH * lines.size / 2f - padY,
                        cx + textW / 2 + padX,
                        cy + lineH * lines.size / 2f + padY),
                    tp.textSize * 0.32f, tp.textSize * 0.32f, bg)
            }
            if (t.shadow) tp.setShadowLayer(
                tp.textSize * 0.06f, 0f, tp.textSize * 0.03f,
                Color.argb(160, 0, 0, 0))
            lines.forEachIndexed { li, line ->
                val y = cy + (li - (lines.size - 1) / 2f) * lineH +
                    tp.textSize * 0.35f
                if (t.outlineColor != 0 && t.outlineFrac > 0f) {
                    val op = Paint(tp).apply {
                        color = t.outlineColor; style = Paint.Style.STROKE
                        strokeWidth = tp.textSize * t.outlineFrac * 2f
                        strokeJoin = Paint.Join.ROUND
                        clearShadowLayer()
                    }
                    canvas.drawText(line, cx, y, op)
                }
                canvas.drawText(line, cx, y, tp)
            }
            if (!forExport && i == selectedText) {
                drawSelection(canvas, cx, cy, max(textW, lineH) * 0.58f)
            }
        }
        // frame
        val frameKind = PhotoLibrary.frames[frameStyleIdx].kind
        if (frameKind != PhotoLibrary.FrameKind.NONE && frameColor != 0) {
            drawFrame(canvas, cw, ch, frameKind, frameColor, frameWidthFrac)
        }
        // crop overlay (preview only)
        if (!forExport && mode == Mode.CROP) {
            val win = cropWindow(b)
            if (win != null) {
                val sx = rect.width() / b.width; val sy = rect.height() / b.height
                val cr = RectF(rect.left + win.left * sx, rect.top + win.top * sy,
                    rect.left + win.right * sx, rect.top + win.bottom * sy)
                val dim = Paint().apply { color = Color.argb(150, 0, 0, 0) }
                canvas.drawRect(RectF(0f, 0f, cw, cr.top), dim)
                canvas.drawRect(RectF(0f, cr.bottom, cw, ch), dim)
                canvas.drawRect(RectF(0f, cr.top, cr.left, cr.bottom), dim)
                canvas.drawRect(RectF(cr.right, cr.top, cw, cr.bottom), dim)
                val border = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = LaqtaPhoto.ORANGE; style = Paint.Style.STROKE
                    strokeWidth = max(2f, cw * 0.004f)
                }
                canvas.drawRect(cr, border)
                val grid = Paint().apply {
                    color = Color.argb(120, 255, 255, 255); style = Paint.Style.STROKE
                    strokeWidth = max(1f, cw * 0.0015f)
                }
                for (i in 1..2) {
                    val gx = cr.left + cr.width() * i / 3f
                    val gy = cr.top + cr.height() * i / 3f
                    canvas.drawLine(gx, cr.top, gx, cr.bottom, grid)
                    canvas.drawLine(cr.left, gy, cr.right, gy, grid)
                }
            }
        }
    }

    private fun contrastColor(color: Int): Int {
        val lum = (0.299f * Color.red(color) + 0.587f * Color.green(color) +
            0.114f * Color.blue(color)) / 255f
        return if (lum > 0.6f) Color.BLACK else Color.WHITE
    }

    /**
     * رسم إطار مكتبة 3.7 — واحد لبطاقة المعاينة والمعاينة الكبيرة
     * والحفظ، فالإطار المحفوظ هو المرئي تماماً.
     */
    private fun drawFrame(
        canvas: Canvas, cw: Float, ch: Float,
        kind: PhotoLibrary.FrameKind, color: Int, widthFrac: Float
    ) {
        val minDim = min(cw, ch)
        val fw = max(2f, widthFrac * minDim)
        fun stroke(width: Float, alpha: Int = 255): Paint =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                this.color = color; style = Paint.Style.STROKE
                strokeWidth = width; this.alpha = alpha
            }
        fun fill(alpha: Int = 255): Paint =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                this.color = color; style = Paint.Style.FILL; this.alpha = alpha
            }
        fun rectStroke(inset: Float, width: Float, alpha: Int = 255) {
            canvas.drawRect(
                RectF(inset, inset, cw - inset, ch - inset),
                stroke(width, alpha))
        }
        fun corners(inset: Float, len: Float, width: Float, alpha: Int = 255) {
            val p = stroke(width, alpha).apply {
                strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
            }
            val path = Path()
            // أربع زوايا على شكل L
            path.moveTo(inset + len, inset); path.lineTo(inset, inset)
            path.lineTo(inset, inset + len)
            path.moveTo(cw - inset - len, inset); path.lineTo(cw - inset, inset)
            path.lineTo(cw - inset, inset + len)
            path.moveTo(inset + len, ch - inset); path.lineTo(inset, ch - inset)
            path.lineTo(inset, ch - inset - len)
            path.moveTo(cw - inset - len, ch - inset)
            path.lineTo(cw - inset, ch - inset)
            path.lineTo(cw - inset, ch - inset - len)
            canvas.drawPath(path, p)
        }
        when (kind) {
            PhotoLibrary.FrameKind.NONE -> Unit
            PhotoLibrary.FrameKind.SINGLE -> rectStroke(fw / 2, fw)
            PhotoLibrary.FrameKind.DOUBLE -> {
                rectStroke(fw / 2, fw)
                rectStroke(fw * 1.7f, max(1f, fw * 0.18f), 170)
            }
            PhotoLibrary.FrameKind.TRIPLE -> {
                rectStroke(fw / 2, fw)
                rectStroke(fw * 1.6f, max(1f, fw * 0.35f), 210)
                rectStroke(fw * 2.5f, max(1f, fw * 0.2f), 160)
            }
            PhotoLibrary.FrameKind.INNER ->
                rectStroke(fw * 2.2f, max(1.5f, fw * 0.5f))
            PhotoLibrary.FrameKind.ROUNDED -> canvas.drawRoundRect(
                RectF(fw / 2, fw / 2, cw - fw / 2, ch - fw / 2),
                minDim * 0.06f, minDim * 0.06f, stroke(fw))
            PhotoLibrary.FrameKind.ROUNDED_DOUBLE -> {
                canvas.drawRoundRect(
                    RectF(fw / 2, fw / 2, cw - fw / 2, ch - fw / 2),
                    minDim * 0.06f, minDim * 0.06f, stroke(fw))
                canvas.drawRoundRect(
                    RectF(fw * 1.7f, fw * 1.7f, cw - fw * 1.7f, ch - fw * 1.7f),
                    minDim * 0.045f, minDim * 0.045f,
                    stroke(max(1f, fw * 0.2f), 180))
            }
            PhotoLibrary.FrameKind.DASHED -> {
                val p = stroke(fw).apply {
                    pathEffect = android.graphics.DashPathEffect(
                        floatArrayOf(fw * 2.4f, fw * 1.5f), 0f)
                }
                canvas.drawRect(RectF(fw / 2, fw / 2, cw - fw / 2, ch - fw / 2), p)
            }
            PhotoLibrary.FrameKind.DOTTED -> {
                val p = stroke(fw * 1.15f).apply {
                    strokeCap = Paint.Cap.ROUND
                    pathEffect = android.graphics.DashPathEffect(
                        floatArrayOf(0.1f, fw * 2.1f), 0f)
                }
                canvas.drawRect(RectF(fw / 2, fw / 2, cw - fw / 2, ch - fw / 2), p)
            }
            PhotoLibrary.FrameKind.CORNERS ->
                corners(fw, minDim * 0.16f, fw)
            PhotoLibrary.FrameKind.CORNERS_DOUBLE -> {
                corners(fw, minDim * 0.16f, fw)
                corners(fw * 2.6f, minDim * 0.11f, max(1f, fw * 0.45f), 190)
            }
            PhotoLibrary.FrameKind.CROSS_CORNERS -> {
                corners(fw, minDim * 0.15f, fw)
                val p = stroke(max(1.5f, fw * 0.55f)).apply {
                    strokeCap = Paint.Cap.ROUND
                }
                val a = fw * 2.2f; val b = fw * 4.6f
                canvas.drawLine(a, a, b, b, p)
                canvas.drawLine(cw - a, a, cw - b, b, p)
                canvas.drawLine(a, ch - a, b, ch - b, p)
                canvas.drawLine(cw - a, ch - a, cw - b, ch - b, p)
            }
            PhotoLibrary.FrameKind.STAR_CORNERS,
            PhotoLibrary.FrameKind.HEART_CORNERS,
            PhotoLibrary.FrameKind.DIAMOND_CORNERS,
            PhotoLibrary.FrameKind.CIRCLE_CORNERS,
            PhotoLibrary.FrameKind.SPARKLE_CORNERS,
            PhotoLibrary.FrameKind.BOLT_CORNERS,
            PhotoLibrary.FrameKind.LEAF_CORNERS,
            PhotoLibrary.FrameKind.MOON_CORNERS -> {
                val shape = when (kind) {
                    PhotoLibrary.FrameKind.STAR_CORNERS -> 1
                    PhotoLibrary.FrameKind.DIAMOND_CORNERS -> 8
                    PhotoLibrary.FrameKind.CIRCLE_CORNERS -> 3
                    PhotoLibrary.FrameKind.SPARKLE_CORNERS -> 6
                    PhotoLibrary.FrameKind.MOON_CORNERS -> 12
                    PhotoLibrary.FrameKind.BOLT_CORNERS -> 16
                    PhotoLibrary.FrameKind.LEAF_CORNERS -> 18
                    else -> 0
                }
                val inset = minDim * 0.075f
                val size = max(minDim * 0.09f, fw * 3.2f)
                drawShape(canvas, shape, inset, inset, size, color)
                drawShape(canvas, shape, cw - inset, inset, size, color)
                drawShape(canvas, shape, inset, ch - inset, size, color)
                drawShape(canvas, shape, cw - inset, ch - inset, size, color)
            }
            PhotoLibrary.FrameKind.SHADOW_INNER -> {
                val step = fw * 0.95f
                for (i in 0..7) {
                    val alpha = (150 - i * 19).coerceAtLeast(0)
                    if (alpha == 0) break
                    rectStroke(step * (i + 0.5f), step * 1.25f, alpha)
                }
            }
            PhotoLibrary.FrameKind.CHAMFER -> {
                val cut = minDim * 0.085f; val inset = fw / 2
                val path = Path().apply {
                    moveTo(inset + cut, inset)
                    lineTo(cw - inset - cut, inset); lineTo(cw - inset, inset + cut)
                    lineTo(cw - inset, ch - inset - cut)
                    lineTo(cw - inset - cut, ch - inset)
                    lineTo(inset + cut, ch - inset); lineTo(inset, ch - inset - cut)
                    lineTo(inset, inset + cut); close()
                }
                canvas.drawPath(path, stroke(fw))
            }
            PhotoLibrary.FrameKind.POLAROID -> {
                val band = minDim * 0.035f + fw * 0.6f
                val bottom = minDim * 0.14f + fw
                val f = fill()
                canvas.drawRect(RectF(0f, 0f, cw, band), f)
                canvas.drawRect(RectF(0f, ch - bottom, cw, ch), f)
                canvas.drawRect(RectF(0f, 0f, band, ch), f)
                canvas.drawRect(RectF(cw - band, 0f, cw, ch), f)
            }
            PhotoLibrary.FrameKind.FILM -> {
                val band = minDim * 0.075f + fw * 0.5f
                val f = fill()
                canvas.drawRect(RectF(0f, 0f, band, ch), f)
                canvas.drawRect(RectF(cw - band, 0f, cw, ch), f)
                val hole = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    this.color = contrastColor(color)
                }
                val hw = band * 0.52f; val hh = hw * 0.72f
                var y = hh
                while (y + hh < ch) {
                    canvas.drawRoundRect(
                        RectF((band - hw) / 2, y, (band + hw) / 2, y + hh),
                        hh * 0.3f, hh * 0.3f, hole)
                    canvas.drawRoundRect(
                        RectF(cw - (band + hw) / 2, y, cw - (band - hw) / 2, y + hh),
                        hh * 0.3f, hh * 0.3f, hole)
                    y += hh * 2.1f
                }
            }
            PhotoLibrary.FrameKind.BOTTOM_BAND -> {
                val band = minDim * 0.12f + fw
                canvas.drawRect(RectF(0f, ch - band, cw, ch), fill())
                rectStroke(max(1f, fw * 0.4f), max(1.5f, fw * 0.4f), 220)
            }
            // — إطارات 4.3 —
            PhotoLibrary.FrameKind.ARCH -> {
                // قوس نصف دائري أعلى ثم جوانب مستقيمة لقاعدة الصورة
                val inset = fw / 2
                val radius = minDim / 2f - inset
                val cx = cw / 2f
                val path = Path().apply {
                    moveTo(cx - radius, ch - inset)
                    lineTo(cx - radius, inset + radius)
                    arcTo(RectF(cx - radius, inset, cx + radius,
                        inset + radius * 2), 180f, 180f, false)
                    lineTo(cx + radius, ch - inset)
                    lineTo(cx - radius, ch - inset)
                }
                canvas.drawPath(path, stroke(fw))
            }
            PhotoLibrary.FrameKind.OVAL -> canvas.drawOval(
                RectF(fw, fw, cw - fw, ch - fw), stroke(fw))
            PhotoLibrary.FrameKind.WAVE, PhotoLibrary.FrameKind.ZIGZAG -> {
                // حد مغلق حول الصورة: موجة جيبية أو أسنان مثلثة
                val inset = fw * 1.6f
                val amp = fw * 0.9f
                val step = max(6f, minDim * 0.045f)
                val path = Path()
                var first = true
                fun point(x: Float, y: Float) {
                    if (first) { path.moveTo(x, y); first = false }
                    else path.lineTo(x, y)
                }
                fun edge(x0: Float, y0: Float, x1: Float, y1: Float) {
                    val len = sqrt((x1 - x0) * (x1 - x0) + (y1 - y0) * (y1 - y0))
                    val n = max(2, (len / step).toInt())
                    val nx = -(y1 - y0) / len; val ny = (x1 - x0) / len
                    for (i in 0..n) {
                        val t = i.toFloat() / n
                        val off = if (kind == PhotoLibrary.FrameKind.WAVE) {
                            amp * kotlin.math.sin(t * len / step * Math.PI).toFloat()
                        } else if (i % 2 == 0) -amp else amp
                        point(x0 + (x1 - x0) * t + nx * off,
                            y0 + (y1 - y0) * t + ny * off)
                    }
                }
                edge(inset, inset, cw - inset, inset)
                edge(cw - inset, inset, cw - inset, ch - inset)
                edge(cw - inset, ch - inset, inset, ch - inset)
                edge(inset, ch - inset, inset, inset)
                path.close()
                canvas.drawPath(path, stroke(max(1.5f, fw * 0.7f)).apply {
                    strokeJoin = Paint.Join.ROUND; strokeCap = Paint.Cap.ROUND
                })
            }
            PhotoLibrary.FrameKind.TOP_BAND -> {
                val band = minDim * 0.12f + fw
                canvas.drawRect(RectF(0f, 0f, cw, band), fill())
                rectStroke(max(1f, fw * 0.4f), max(1.5f, fw * 0.4f), 220)
            }
            PhotoLibrary.FrameKind.SIDE_BANDS -> {
                val band = minDim * 0.09f + fw * 0.6f
                val f = fill()
                canvas.drawRect(RectF(0f, 0f, band, ch), f)
                canvas.drawRect(RectF(cw - band, 0f, cw, ch), f)
                rectStroke(max(1f, fw * 0.4f), max(1.5f, fw * 0.4f), 220)
            }
            // — إطارات 4.9 —
            PhotoLibrary.FrameKind.HALF_FRAME -> {
                val band = fw * 1.6f
                val f = fill()
                canvas.drawRect(RectF(0f, ch - band, cw, ch), f)
                canvas.drawRect(RectF(0f, 0f, band, ch), f)
            }
            PhotoLibrary.FrameKind.BUBBLE_EDGE -> {
                val f = fill()
                val rad = max(3f, fw * 0.85f)
                val step = rad * 2.6f
                var x = step / 2f
                while (x < cw) {
                    canvas.drawCircle(x, rad, rad, f)
                    canvas.drawCircle(x, ch - rad, rad, f)
                    x += step
                }
                var y = step / 2f + step
                while (y < ch - step / 2f) {
                    canvas.drawCircle(rad, y, rad, f)
                    canvas.drawCircle(cw - rad, y, rad, f)
                    y += step
                }
            }
            PhotoLibrary.FrameKind.TAPE_CORNERS -> {
                val f = fill(200)
                val len = minDim * 0.24f; val wid = minDim * 0.07f + fw * 0.4f
                val spots = listOf(
                    Triple(0f, 0f, 45f), Triple(cw, 0f, -45f),
                    Triple(0f, ch, -45f), Triple(cw, ch, 45f)
                )
                for ((tx, ty, deg) in spots) {
                    canvas.save()
                    canvas.translate(tx, ty)
                    canvas.rotate(deg)
                    canvas.drawRect(RectF(-len / 2, -wid / 2, len / 2, wid / 2), f)
                    canvas.restore()
                }
            }
            PhotoLibrary.FrameKind.TOP_BOTTOM_BANDS -> {
                val band = minDim * 0.09f + fw * 0.6f
                val f = fill()
                canvas.drawRect(RectF(0f, 0f, cw, band), f)
                canvas.drawRect(RectF(0f, ch - band, cw, ch), f)
                rectStroke(max(1f, fw * 0.4f), max(1.5f, fw * 0.4f), 220)
            }
            // — إطارات 5.5 —
            PhotoLibrary.FrameKind.BOTTOM_LINE -> {
                val band = fw * 1.6f
                canvas.drawRect(RectF(0f, ch - band, cw, ch), fill())
            }
            PhotoLibrary.FrameKind.SIDE_LINES -> {
                val band = fw * 1.2f
                val f = fill()
                canvas.drawRect(RectF(0f, 0f, band, ch), f)
                canvas.drawRect(RectF(cw - band, 0f, cw, ch), f)
            }
            PhotoLibrary.FrameKind.HEART_EDGE -> {
                val size = max(minDim * 0.055f, fw * 2.2f)
                val step = size * 1.7f
                var x = step / 2f
                while (x < cw) {
                    drawShape(canvas, 0, x, size / 2f, size, color)
                    drawShape(canvas, 0, x, ch - size / 2f, size, color)
                    x += step
                }
                var y = step / 2f + step
                while (y < ch - step / 2f) {
                    drawShape(canvas, 0, size / 2f, y, size, color)
                    drawShape(canvas, 0, cw - size / 2f, y, size, color)
                    y += step
                }
            }
            PhotoLibrary.FrameKind.POLAROID_TOP -> {
                val band = minDim * 0.035f + fw * 0.6f
                val top = minDim * 0.14f + fw
                val f = fill()
                canvas.drawRect(RectF(0f, 0f, cw, top), f)
                canvas.drawRect(RectF(0f, ch - band, cw, ch), f)
                canvas.drawRect(RectF(0f, 0f, band, ch), f)
                canvas.drawRect(RectF(cw - band, 0f, cw, ch), f)
            }
            // — إطارات 6.1 —
            PhotoLibrary.FrameKind.INNER_DOUBLE -> {
                rectStroke(minDim * 0.06f, max(1.5f, fw * 0.55f))
                rectStroke(minDim * 0.105f, max(1f, fw * 0.35f), 190)
            }
            PhotoLibrary.FrameKind.DIAG_CORNERS -> {
                // قوسا L متقابلان: أعلى يميناً وأسفل يساراً فقط
                val inset = fw; val len = minDim * 0.2f
                val p = stroke(fw).apply {
                    strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
                }
                val path = Path()
                path.moveTo(cw - inset - len, inset)
                path.lineTo(cw - inset, inset)
                path.lineTo(cw - inset, inset + len)
                path.moveTo(inset + len, ch - inset)
                path.lineTo(inset, ch - inset)
                path.lineTo(inset, ch - inset - len)
                canvas.drawPath(path, p)
            }
            PhotoLibrary.FrameKind.STAR_EDGE -> {
                val size = max(minDim * 0.055f, fw * 2.2f)
                val step = size * 1.7f
                var x = step / 2f
                while (x < cw) {
                    drawShape(canvas, 1, x, size / 2f, size, color)
                    drawShape(canvas, 1, x, ch - size / 2f, size, color)
                    x += step
                }
                var y = step / 2f + step
                while (y < ch - step / 2f) {
                    drawShape(canvas, 1, size / 2f, y, size, color)
                    drawShape(canvas, 1, cw - size / 2f, y, size, color)
                    y += step
                }
            }
            PhotoLibrary.FrameKind.GALLERY -> {
                val band = minDim * 0.07f + fw * 0.8f
                val f = fill()
                canvas.drawRect(RectF(0f, 0f, cw, band), f)
                canvas.drawRect(RectF(0f, ch - band, cw, ch), f)
                canvas.drawRect(RectF(0f, 0f, band, ch), f)
                canvas.drawRect(RectF(cw - band, 0f, cw, ch), f)
                rectStroke(band, max(1.5f, fw * 0.4f), 200)
            }
            PhotoLibrary.FrameKind.POLAROID_SIDE -> {
                val band = minDim * 0.035f + fw * 0.6f
                val side = minDim * 0.14f + fw
                val f = fill()
                canvas.drawRect(RectF(cw - side, 0f, cw, ch), f)
                canvas.drawRect(RectF(0f, 0f, band, ch), f)
                canvas.drawRect(RectF(0f, 0f, cw, band), f)
                canvas.drawRect(RectF(0f, ch - band, cw, ch), f)
            }
            // — إطارات 6.7 —
            PhotoLibrary.FrameKind.OFFSET -> canvas.drawRect(
                RectF(fw, fw, cw - minDim * 0.09f, ch - minDim * 0.09f),
                stroke(fw))
            PhotoLibrary.FrameKind.ROUNDED_CORNERS -> {
                val inset = fw; val rad = minDim * 0.14f
                val p = stroke(fw).apply { strokeCap = Paint.Cap.ROUND }
                canvas.drawArc(RectF(inset, inset, inset + rad * 2, inset + rad * 2),
                    180f, 90f, false, p)
                canvas.drawArc(RectF(cw - inset - rad * 2, inset, cw - inset, inset + rad * 2),
                    270f, 90f, false, p)
                canvas.drawArc(RectF(cw - inset - rad * 2, ch - inset - rad * 2, cw - inset, ch - inset),
                    0f, 90f, false, p)
                canvas.drawArc(RectF(inset, ch - inset - rad * 2, inset + rad * 2, ch - inset),
                    90f, 90f, false, p)
            }
            PhotoLibrary.FrameKind.DIAMOND_EDGE -> {
                val size = max(minDim * 0.055f, fw * 2.2f)
                val step = size * 1.7f
                var x = step / 2f
                while (x < cw) {
                    drawShape(canvas, 8, x, size / 2f, size, color)
                    drawShape(canvas, 8, x, ch - size / 2f, size, color)
                    x += step
                }
                var y = step / 2f + step
                while (y < ch - step / 2f) {
                    drawShape(canvas, 8, size / 2f, y, size, color)
                    drawShape(canvas, 8, cw - size / 2f, y, size, color)
                    y += step
                }
            }
            PhotoLibrary.FrameKind.FILM_HORIZONTAL -> {
                val band = minDim * 0.075f + fw * 0.5f
                val f = fill()
                canvas.drawRect(RectF(0f, 0f, cw, band), f)
                canvas.drawRect(RectF(0f, ch - band, cw, ch), f)
                val hole = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    this.color = contrastColor(color)
                }
                val hh = band * 0.52f; val hw = hh * 0.72f
                var x = hw
                while (x + hw < cw) {
                    canvas.drawRoundRect(
                        RectF(x, (band - hh) / 2, x + hw, (band + hh) / 2),
                        hh * 0.3f, hh * 0.3f, hole)
                    canvas.drawRoundRect(
                        RectF(x, ch - (band + hh) / 2, x + hw, ch - (band - hh) / 2),
                        hh * 0.3f, hh * 0.3f, hole)
                    x += hw * 2.1f
                }
            }
            PhotoLibrary.FrameKind.BOTTOM_DOUBLE_BAND -> {
                val band = minDim * 0.09f + fw * 0.6f
                val f = fill()
                canvas.drawRect(RectF(0f, ch - band, cw, ch), f)
                canvas.drawRect(RectF(0f, ch - band - minDim * 0.035f - fw * 0.5f,
                    cw, ch - band - minDim * 0.035f), f)
                rectStroke(max(1f, fw * 0.4f), max(1.5f, fw * 0.4f), 220)
            }
        }
    }

    private fun drawSelection(canvas: Canvas, cx: Float, cy: Float, half: Float) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = LaqtaPhoto.ORANGE; style = Paint.Style.STROKE
            strokeWidth = max(2f, half * 0.05f)
            pathEffect = android.graphics.DashPathEffect(floatArrayOf(half * 0.18f, half * 0.12f), 0f)
        }
        canvas.drawRect(RectF(cx - half, cy - half, cx + half, cy + half), p)
    }

    private fun drawShape(canvas: Canvas, shape: Int, cx: Float, cy: Float, size: Float, color: Int) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color; style = Paint.Style.FILL }
        val r = size / 2f
        val path = Path()
        when (shape) {
            0 -> { // heart
                path.moveTo(cx, cy + r * 0.85f)
                path.cubicTo(cx - r * 1.25f, cy - r * 0.1f, cx - r * 0.7f, cy - r * 1.05f, cx, cy - r * 0.35f)
                path.cubicTo(cx + r * 0.7f, cy - r * 1.05f, cx + r * 1.25f, cy - r * 0.1f, cx, cy + r * 0.85f)
                canvas.drawPath(path, p)
            }
            1 -> { // star
                for (i in 0 until 10) {
                    val ang = Math.toRadians(-90.0 + i * 36.0)
                    val rad = if (i % 2 == 0) r else r * 0.45f
                    val x = cx + (Math.cos(ang) * rad).toFloat()
                    val y = cy + (Math.sin(ang) * rad).toFloat()
                    if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                path.close(); canvas.drawPath(path, p)
            }
            2 -> { // arrow (points left in RTL, toward reading start)
                path.moveTo(cx - r, cy)
                path.lineTo(cx - r * 0.1f, cy - r * 0.55f)
                path.lineTo(cx - r * 0.1f, cy - r * 0.22f)
                path.lineTo(cx + r, cy - r * 0.22f)
                path.lineTo(cx + r, cy + r * 0.22f)
                path.lineTo(cx - r * 0.1f, cy + r * 0.22f)
                path.lineTo(cx - r * 0.1f, cy + r * 0.55f)
                path.close(); canvas.drawPath(path, p)
            }
            3 -> canvas.drawCircle(cx, cy, r * 0.85f, p)
            4 -> canvas.drawRoundRect(RectF(cx - r * 0.85f, cy - r * 0.85f, cx + r * 0.85f, cy + r * 0.85f),
                r * 0.25f, r * 0.25f, p)
            5 -> { // triangle
                path.moveTo(cx, cy - r * 0.9f)
                path.lineTo(cx + r * 0.9f, cy + r * 0.75f)
                path.lineTo(cx - r * 0.9f, cy + r * 0.75f)
                path.close(); canvas.drawPath(path, p)
            }
            6 -> { // sparkle (4-point)
                path.moveTo(cx, cy - r)
                path.quadTo(cx, cy, cx + r, cy)
                path.quadTo(cx, cy, cx, cy + r)
                path.quadTo(cx, cy, cx - r, cy)
                path.quadTo(cx, cy, cx, cy - r)
                canvas.drawPath(path, p)
            }
            7 -> { // check
                val sp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    this.color = color; style = Paint.Style.STROKE
                    strokeWidth = r * 0.34f; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
                }
                path.moveTo(cx - r * 0.8f, cy + r * 0.05f)
                path.lineTo(cx - r * 0.2f, cy + r * 0.7f)
                path.lineTo(cx + r * 0.85f, cy - r * 0.7f)
                canvas.drawPath(path, sp)
            }
            // — ملصقات 3.7 المرسومة (ترتيب PhotoLibrary.stickers) —
            8, 9, 10 -> { // معين/سداسي/خماسي
                val sides = when (shape) { 8 -> 4; 9 -> 6; else -> 5 }
                for (i in 0 until sides) {
                    val ang = Math.toRadians(-90.0 + i * 360.0 / sides)
                    val x = cx + (Math.cos(ang) * r * 0.92f).toFloat()
                    val y = cy + (Math.sin(ang) * r * 0.92f).toFloat()
                    if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                path.close(); canvas.drawPath(path, p)
            }
            11 -> { // حلقة
                val sp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    this.color = color; style = Paint.Style.STROKE
                    strokeWidth = r * 0.38f
                }
                canvas.drawCircle(cx, cy, r * 0.72f, sp)
            }
            12 -> { // هلال بطرح دائرة مزاحة
                val outer = Path().apply {
                    addCircle(cx, cy, r * 0.9f, Path.Direction.CW)
                }
                val inner = Path().apply {
                    addCircle(cx + r * 0.42f, cy - r * 0.28f, r * 0.78f,
                        Path.Direction.CW)
                }
                outer.op(inner, Path.Op.DIFFERENCE)
                canvas.drawPath(outer, p)
            }
            13 -> { // شمس
                val sp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    this.color = color; style = Paint.Style.STROKE
                    strokeWidth = r * 0.16f; strokeCap = Paint.Cap.ROUND
                }
                for (i in 0 until 8) {
                    val ang = Math.toRadians(i * 45.0)
                    canvas.drawLine(
                        cx + (Math.cos(ang) * r * 0.62f).toFloat(),
                        cy + (Math.sin(ang) * r * 0.62f).toFloat(),
                        cx + (Math.cos(ang) * r * 0.98f).toFloat(),
                        cy + (Math.sin(ang) * r * 0.98f).toFloat(), sp)
                }
                canvas.drawCircle(cx, cy, r * 0.48f, p)
            }
            14 -> { // سحابة
                canvas.drawCircle(cx - r * 0.42f, cy + r * 0.18f, r * 0.42f, p)
                canvas.drawCircle(cx + r * 0.05f, cy - r * 0.18f, r * 0.55f, p)
                canvas.drawCircle(cx + r * 0.48f, cy + r * 0.20f, r * 0.40f, p)
                canvas.drawRect(RectF(cx - r * 0.82f, cy + r * 0.05f,
                    cx + r * 0.86f, cy + r * 0.58f), p)
            }
            15 -> { // قطرة
                path.moveTo(cx, cy - r)
                path.cubicTo(cx + r * 0.72f, cy - r * 0.05f,
                    cx + r * 0.78f, cy + r * 0.55f, cx, cy + r * 0.88f)
                path.cubicTo(cx - r * 0.78f, cy + r * 0.55f,
                    cx - r * 0.72f, cy - r * 0.05f, cx, cy - r)
                canvas.drawPath(path, p)
            }
            16 -> { // برق
                path.moveTo(cx + r * 0.28f, cy - r)
                path.lineTo(cx - r * 0.52f, cy + r * 0.22f)
                path.lineTo(cx - r * 0.02f, cy + r * 0.22f)
                path.lineTo(cx - r * 0.30f, cy + r)
                path.lineTo(cx + r * 0.55f, cy - r * 0.24f)
                path.lineTo(cx + r * 0.04f, cy - r * 0.24f)
                path.close(); canvas.drawPath(path, p)
            }
            17 -> { // زهرة: بتلات حول مركز متباين
                for (i in 0 until 6) {
                    val ang = Math.toRadians(i * 60.0)
                    canvas.drawCircle(
                        cx + (Math.cos(ang) * r * 0.52f).toFloat(),
                        cy + (Math.sin(ang) * r * 0.52f).toFloat(),
                        r * 0.42f, p)
                }
                canvas.drawCircle(cx, cy, r * 0.34f,
                    Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        this.color = contrastColor(color)
                    })
            }
            18 -> { // ورقة
                path.moveTo(cx - r * 0.75f, cy + r * 0.75f)
                path.cubicTo(cx - r * 0.8f, cy - r * 0.55f,
                    cx + r * 0.1f, cy - r * 0.9f, cx + r * 0.85f, cy - r * 0.85f)
                path.cubicTo(cx + r * 0.8f, cy + r * 0.45f,
                    cx - r * 0.05f, cy + r * 0.85f, cx - r * 0.75f, cy + r * 0.75f)
                canvas.drawPath(path, p)
                val vein = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    this.color = contrastColor(color); style = Paint.Style.STROKE
                    strokeWidth = r * 0.09f; strokeCap = Paint.Cap.ROUND
                }
                canvas.drawLine(cx - r * 0.68f, cy + r * 0.68f,
                    cx + r * 0.72f, cy - r * 0.72f, vein)
            }
            19 -> { // جبل
                path.moveTo(cx - r, cy + r * 0.8f)
                path.lineTo(cx - r * 0.25f, cy - r * 0.55f)
                path.lineTo(cx + r * 0.18f, cy + r * 0.05f)
                path.lineTo(cx + r * 0.48f, cy - r * 0.85f)
                path.lineTo(cx + r, cy + r * 0.8f)
                path.close(); canvas.drawPath(path, p)
            }
            20 -> { // موجة
                val sp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    this.color = color; style = Paint.Style.STROKE
                    strokeWidth = r * 0.22f; strokeCap = Paint.Cap.ROUND
                }
                for (row in 0..1) {
                    val yy = cy + (row - 0.5f) * r * 0.72f
                    val wave = Path().apply {
                        moveTo(cx - r * 0.95f, yy)
                        cubicTo(cx - r * 0.55f, yy - r * 0.5f,
                            cx - r * 0.2f, yy + r * 0.5f, cx + r * 0.15f, yy)
                        cubicTo(cx + r * 0.5f, yy - r * 0.5f,
                            cx + r * 0.7f, yy + r * 0.35f, cx + r * 0.95f, yy)
                    }
                    canvas.drawPath(wave, sp)
                }
            }
            21, 22 -> { // ابتسامة/غمزة
                canvas.drawCircle(cx, cy, r * 0.92f, p)
                val feat = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    this.color = contrastColor(color); style = Paint.Style.STROKE
                    strokeWidth = r * 0.13f; strokeCap = Paint.Cap.ROUND
                }
                val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    this.color = contrastColor(color)
                }
                if (shape == 21) {
                    canvas.drawCircle(cx - r * 0.34f, cy - r * 0.25f, r * 0.11f, dot)
                } else {
                    canvas.drawLine(cx - r * 0.48f, cy - r * 0.25f,
                        cx - r * 0.20f, cy - r * 0.25f, feat)
                }
                canvas.drawCircle(cx + r * 0.34f, cy - r * 0.25f, r * 0.11f, dot)
                canvas.drawArc(RectF(cx - r * 0.48f, cy - r * 0.28f,
                    cx + r * 0.48f, cy + r * 0.62f), 15f, 150f, false, feat)
            }
            23 -> { // تاج
                path.moveTo(cx - r * 0.9f, cy + r * 0.72f)
                path.lineTo(cx - r * 0.95f, cy - r * 0.45f)
                path.lineTo(cx - r * 0.38f, cy + r * 0.02f)
                path.lineTo(cx, cy - r * 0.78f)
                path.lineTo(cx + r * 0.38f, cy + r * 0.02f)
                path.lineTo(cx + r * 0.95f, cy - r * 0.45f)
                path.lineTo(cx + r * 0.9f, cy + r * 0.72f)
                path.close(); canvas.drawPath(path, p)
                canvas.drawCircle(cx - r * 0.95f, cy - r * 0.58f, r * 0.14f, p)
                canvas.drawCircle(cx, cy - r * 0.92f, r * 0.15f, p)
                canvas.drawCircle(cx + r * 0.95f, cy - r * 0.58f, r * 0.14f, p)
            }
            24 -> { // بالون
                canvas.drawOval(RectF(cx - r * 0.68f, cy - r,
                    cx + r * 0.68f, cy + r * 0.42f), p)
                path.moveTo(cx - r * 0.14f, cy + r * 0.55f)
                path.lineTo(cx + r * 0.14f, cy + r * 0.55f)
                path.lineTo(cx, cy + r * 0.38f); path.close()
                canvas.drawPath(path, p)
                val string = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    this.color = color; style = Paint.Style.STROKE
                    strokeWidth = r * 0.08f; strokeCap = Paint.Cap.ROUND
                }
                val curve = Path().apply {
                    moveTo(cx, cy + r * 0.55f)
                    cubicTo(cx - r * 0.3f, cy + r * 0.75f,
                        cx + r * 0.3f, cy + r * 0.85f, cx, cy + r)
                }
                canvas.drawPath(curve, string)
            }
            25 -> { // هدية
                canvas.drawRect(RectF(cx - r * 0.78f, cy - r * 0.05f,
                    cx + r * 0.78f, cy + r * 0.85f), p)
                canvas.drawRect(RectF(cx - r * 0.9f, cy - r * 0.42f,
                    cx + r * 0.9f, cy - r * 0.02f), p)
                val ribbon = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    this.color = contrastColor(color)
                }
                canvas.drawRect(RectF(cx - r * 0.13f, cy - r * 0.42f,
                    cx + r * 0.13f, cy + r * 0.85f), ribbon)
                val bow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    this.color = color; style = Paint.Style.STROKE
                    strokeWidth = r * 0.13f
                }
                canvas.drawCircle(cx - r * 0.3f, cy - r * 0.68f, r * 0.26f, bow)
                canvas.drawCircle(cx + r * 0.3f, cy - r * 0.68f, r * 0.26f, bow)
            }
            26 -> { // فقاعة كلام
                canvas.drawRoundRect(RectF(cx - r * 0.95f, cy - r * 0.75f,
                    cx + r * 0.95f, cy + r * 0.45f), r * 0.32f, r * 0.32f, p)
                path.moveTo(cx - r * 0.35f, cy + r * 0.42f)
                path.lineTo(cx - r * 0.55f, cy + r * 0.92f)
                path.lineTo(cx + r * 0.12f, cy + r * 0.42f); path.close()
                canvas.drawPath(path, p)
                val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    this.color = contrastColor(color)
                }
                for (i in -1..1) {
                    canvas.drawCircle(cx + i * r * 0.42f, cy - r * 0.15f,
                        r * 0.12f, dot)
                }
            }
            27 -> { // تعجب
                path.moveTo(cx - r * 0.2f, cy - r * 0.95f)
                path.lineTo(cx + r * 0.2f, cy - r * 0.95f)
                path.lineTo(cx + r * 0.12f, cy + r * 0.32f)
                path.lineTo(cx - r * 0.12f, cy + r * 0.32f)
                path.close(); canvas.drawPath(path, p)
                canvas.drawCircle(cx, cy + r * 0.72f, r * 0.2f, p)
            }
            28 -> { // استفهام مرسوم بخط Cairo
                val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    this.color = color; textSize = r * 1.9f
                    typeface = bold(cairo); textAlign = Paint.Align.CENTER
                }
                canvas.drawText("؟", cx, cy + r * 0.68f, tp)
            }
            29 -> { // خطأ
                val sp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    this.color = color; style = Paint.Style.STROKE
                    strokeWidth = r * 0.34f; strokeCap = Paint.Cap.ROUND
                }
                canvas.drawLine(cx - r * 0.68f, cy - r * 0.68f,
                    cx + r * 0.68f, cy + r * 0.68f, sp)
                canvas.drawLine(cx + r * 0.68f, cy - r * 0.68f,
                    cx - r * 0.68f, cy + r * 0.68f, sp)
            }
            30 -> { // نغمة موسيقى
                canvas.drawOval(RectF(cx - r * 0.72f, cy + r * 0.3f,
                    cx - r * 0.05f, cy + r * 0.88f), p)
                canvas.drawRect(RectF(cx - r * 0.18f, cy - r * 0.85f,
                    cx - r * 0.02f, cy + r * 0.62f), p)
                path.moveTo(cx - r * 0.02f, cy - r * 0.85f)
                path.cubicTo(cx + r * 0.55f, cy - r * 0.7f,
                    cx + r * 0.6f, cy - r * 0.25f, cx + r * 0.28f, cy - r * 0.05f)
                path.cubicTo(cx + r * 0.42f, cy - r * 0.38f,
                    cx + r * 0.25f, cy - r * 0.52f, cx - r * 0.02f, cy - r * 0.55f)
                path.close(); canvas.drawPath(path, p)
            }
            31 -> { // كاميرا
                canvas.drawRoundRect(RectF(cx - r * 0.95f, cy - r * 0.55f,
                    cx + r * 0.95f, cy + r * 0.78f), r * 0.2f, r * 0.2f, p)
                canvas.drawRect(RectF(cx - r * 0.32f, cy - r * 0.82f,
                    cx + r * 0.32f, cy - r * 0.5f), p)
                val lens = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    this.color = contrastColor(color)
                }
                canvas.drawCircle(cx, cy + r * 0.12f, r * 0.42f, lens)
                canvas.drawCircle(cx, cy + r * 0.12f, r * 0.24f, p)
            }
            32 -> { // قوس قزح: أقواس بلونك بتدرج شفافية
                for (i in 0..2) {
                    val sp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        this.color = color; style = Paint.Style.STROKE
                        strokeWidth = r * 0.27f; strokeCap = Paint.Cap.ROUND
                        alpha = 255 - i * 75
                    }
                    val rad = r * (0.92f - i * 0.29f)
                    canvas.drawArc(RectF(cx - rad, cy - rad * 0.72f,
                        cx + rad, cy + rad * 1.28f), 180f, 180f, false, sp)
                }
            }
            33 -> { // زائد
                val t = r * 0.34f
                path.moveTo(cx - t, cy - r * 0.92f); path.lineTo(cx + t, cy - r * 0.92f)
                path.lineTo(cx + t, cy - t); path.lineTo(cx + r * 0.92f, cy - t)
                path.lineTo(cx + r * 0.92f, cy + t); path.lineTo(cx + t, cy + t)
                path.lineTo(cx + t, cy + r * 0.92f); path.lineTo(cx - t, cy + r * 0.92f)
                path.lineTo(cx - t, cy + t); path.lineTo(cx - r * 0.92f, cy + t)
                path.lineTo(cx - r * 0.92f, cy - t); path.lineTo(cx - t, cy - t)
                path.close(); canvas.drawPath(path, p)
            }
            // — ملصقات 4.3 —
            34 -> { // ثماني
                for (i in 0 until 8) {
                    val ang = Math.toRadians(22.5 + i * 45.0)
                    val x = cx + (Math.cos(ang) * r * 0.95f).toFloat()
                    val y = cy + (Math.sin(ang) * r * 0.95f).toFloat()
                    if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                path.close(); canvas.drawPath(path, p)
            }
            35 -> { // هلال ونجمة
                val outer = Path().apply {
                    addCircle(cx - r * 0.18f, cy, r * 0.88f, Path.Direction.CW)
                }
                val inner = Path().apply {
                    addCircle(cx + r * 0.22f, cy - r * 0.26f, r * 0.74f,
                        Path.Direction.CW)
                }
                outer.op(inner, Path.Op.DIFFERENCE)
                canvas.drawPath(outer, p)
                val sx = cx + r * 0.55f; val sy = cy - r * 0.45f
                val star = Path()
                for (i in 0 until 10) {
                    val ang = Math.toRadians(-90.0 + i * 36.0)
                    val rad = if (i % 2 == 0) r * 0.34f else r * 0.15f
                    val x = sx + (Math.cos(ang) * rad).toFloat()
                    val y = sy + (Math.sin(ang) * rad).toFloat()
                    if (i == 0) star.moveTo(x, y) else star.lineTo(x, y)
                }
                star.close(); canvas.drawPath(star, p)
            }
            36 -> { // موقع
                path.moveTo(cx, cy + r)
                path.cubicTo(cx - r * 0.85f, cy + r * 0.25f,
                    cx - r * 0.72f, cy - r * 0.85f, cx, cy - r * 0.92f)
                path.cubicTo(cx + r * 0.72f, cy - r * 0.85f,
                    cx + r * 0.85f, cy + r * 0.25f, cx, cy + r)
                canvas.drawPath(path, p)
                canvas.drawCircle(cx, cy - r * 0.28f, r * 0.34f,
                    Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        this.color = contrastColor(color)
                    })
            }
            37 -> { // شجرة
                canvas.drawRect(RectF(cx - r * 0.14f, cy + r * 0.25f,
                    cx + r * 0.14f, cy + r * 0.95f), p)
                canvas.drawCircle(cx, cy - r * 0.42f, r * 0.58f, p)
                canvas.drawCircle(cx - r * 0.48f, cy - r * 0.05f, r * 0.42f, p)
                canvas.drawCircle(cx + r * 0.48f, cy - r * 0.05f, r * 0.42f, p)
            }
            38 -> { // تفاحة
                canvas.drawCircle(cx - r * 0.36f, cy + r * 0.18f, r * 0.52f, p)
                canvas.drawCircle(cx + r * 0.36f, cy + r * 0.18f, r * 0.52f, p)
                canvas.drawRect(RectF(cx - r * 0.72f, cy - r * 0.05f,
                    cx + r * 0.72f, cy + r * 0.55f), p)
                val stem = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    this.color = color; style = Paint.Style.STROKE
                    strokeWidth = r * 0.14f; strokeCap = Paint.Cap.ROUND
                }
                val curve = Path().apply {
                    moveTo(cx, cy - r * 0.28f)
                    quadTo(cx + r * 0.05f, cy - r * 0.68f,
                        cx + r * 0.28f, cy - r * 0.88f)
                }
                canvas.drawPath(curve, stem)
                canvas.drawOval(RectF(cx + r * 0.12f, cy - r * 0.95f,
                    cx + r * 0.72f, cy - r * 0.55f), p)
            }
            39 -> { // فراشة
                canvas.drawOval(RectF(cx - r * 0.98f, cy - r * 0.85f,
                    cx - r * 0.08f, cy - r * 0.05f), p)
                canvas.drawOval(RectF(cx + r * 0.08f, cy - r * 0.85f,
                    cx + r * 0.98f, cy - r * 0.05f), p)
                canvas.drawOval(RectF(cx - r * 0.82f, cy + r * 0.02f,
                    cx - r * 0.08f, cy + r * 0.72f), p)
                canvas.drawOval(RectF(cx + r * 0.08f, cy + r * 0.02f,
                    cx + r * 0.82f, cy + r * 0.72f), p)
                canvas.drawRoundRect(RectF(cx - r * 0.13f, cy - r * 0.62f,
                    cx + r * 0.13f, cy + r * 0.82f), r * 0.13f, r * 0.13f,
                    Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        this.color = contrastColor(color)
                    })
                val ant = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    this.color = color; style = Paint.Style.STROKE
                    strokeWidth = r * 0.09f; strokeCap = Paint.Cap.ROUND
                }
                canvas.drawLine(cx - r * 0.08f, cy - r * 0.6f,
                    cx - r * 0.45f, cy - r * 0.98f, ant)
                canvas.drawLine(cx + r * 0.08f, cy - r * 0.6f,
                    cx + r * 0.45f, cy - r * 0.98f, ant)
            }
            40 -> { // ساعة
                canvas.drawCircle(cx, cy, r * 0.92f, p)
                val face = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    this.color = contrastColor(color)
                }
                canvas.drawCircle(cx, cy, r * 0.74f, face)
                val hands = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    this.color = color; style = Paint.Style.STROKE
                    strokeWidth = r * 0.13f; strokeCap = Paint.Cap.ROUND
                }
                canvas.drawLine(cx, cy, cx, cy - r * 0.55f, hands)
                canvas.drawLine(cx, cy, cx + r * 0.42f, cy + r * 0.18f, hands)
                canvas.drawCircle(cx, cy, r * 0.1f, p)
            }
            41 -> { // جرس
                path.moveTo(cx - r * 0.72f, cy + r * 0.55f)
                path.cubicTo(cx - r * 0.55f, cy - r * 0.1f,
                    cx - r * 0.5f, cy - r * 0.72f, cx, cy - r * 0.78f)
                path.cubicTo(cx + r * 0.5f, cy - r * 0.72f,
                    cx + r * 0.55f, cy - r * 0.1f, cx + r * 0.72f, cy + r * 0.55f)
                path.close(); canvas.drawPath(path, p)
                canvas.drawRoundRect(RectF(cx - r * 0.85f, cy + r * 0.5f,
                    cx + r * 0.85f, cy + r * 0.72f), r * 0.11f, r * 0.11f, p)
                canvas.drawCircle(cx, cy + r * 0.88f, r * 0.17f, p)
                canvas.drawCircle(cx, cy - r * 0.9f, r * 0.14f, p)
            }
            42 -> { // مصباح
                canvas.drawCircle(cx, cy - r * 0.18f, r * 0.68f, p)
                canvas.drawRect(RectF(cx - r * 0.3f, cy + r * 0.38f,
                    cx + r * 0.3f, cy + r * 0.62f), p)
                canvas.drawRoundRect(RectF(cx - r * 0.24f, cy + r * 0.68f,
                    cx + r * 0.24f, cy + r * 0.9f), r * 0.1f, r * 0.1f, p)
                val rays = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    this.color = color; style = Paint.Style.STROKE
                    strokeWidth = r * 0.11f; strokeCap = Paint.Cap.ROUND
                }
                for (i in 0 until 5) {
                    val ang = Math.toRadians(-160.0 + i * 35.0)
                    canvas.drawLine(
                        cx + (Math.cos(ang) * r * 0.82f).toFloat(),
                        cy - r * 0.18f + (Math.sin(ang) * r * 0.82f).toFloat(),
                        cx + (Math.cos(ang) * r * 1.0f).toFloat(),
                        cy - r * 0.18f + (Math.sin(ang) * r * 1.0f).toFloat(), rays)
                }
            }
            43 -> { // مظلة
                path.moveTo(cx - r * 0.98f, cy + r * 0.08f)
                path.arcTo(RectF(cx - r * 0.98f, cy - r * 0.92f,
                    cx + r * 0.98f, cy + r * 1.04f), 180f, 180f, false)
                // حافة مموّجة بثلاثة أقواس صغيرة
                for (i in 0 until 3) {
                    val x0 = cx + r * (0.98f - i * 0.653f)
                    path.arcTo(RectF(x0 - r * 0.653f, cy - r * 0.14f,
                        x0, cy + r * 0.3f), 0f, 180f, false)
                }
                path.close(); canvas.drawPath(path, p)
                val handle = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    this.color = color; style = Paint.Style.STROKE
                    strokeWidth = r * 0.13f; strokeCap = Paint.Cap.ROUND
                }
                val curve = Path().apply {
                    moveTo(cx, cy - r * 0.92f)
                    lineTo(cx, cy + r * 0.72f)
                    arcTo(RectF(cx - r * 0.42f, cy + r * 0.42f,
                        cx, cy + r * 0.98f), 0f, 180f, false)
                }
                canvas.drawPath(curve, handle)
            }
            // — ملصقات 4.9 —
            44 -> { // نجمة سداسية: مثلثان متقابلان
                for (flip in 0..1) {
                    val tri = Path()
                    for (i in 0 until 3) {
                        val ang = Math.toRadians(
                            (if (flip == 0) -90.0 else 90.0) + i * 120.0)
                        val x = cx + (Math.cos(ang) * r * 0.95f).toFloat()
                        val y = cy + (Math.sin(ang) * r * 0.95f).toFloat()
                        if (i == 0) tri.moveTo(x, y) else tri.lineTo(x, y)
                    }
                    tri.close()
                    canvas.drawPath(tri, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        this.color = color; style = Paint.Style.STROKE
                        strokeWidth = r * 0.17f; strokeJoin = Paint.Join.ROUND
                    })
                }
            }
            45 -> { // قلب في دائرة
                val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    this.color = color; style = Paint.Style.STROKE
                    strokeWidth = r * 0.17f
                }
                canvas.drawCircle(cx, cy, r * 0.9f, ring)
                drawShape(canvas, 0, cx, cy + r * 0.06f, size * 0.62f, color)
            }
            46 -> { // سمكة
                path.moveTo(cx - r * 0.95f, cy)
                path.cubicTo(cx - r * 0.35f, cy - r * 0.75f,
                    cx + r * 0.35f, cy - r * 0.7f, cx + r * 0.55f, cy)
                path.cubicTo(cx + r * 0.35f, cy + r * 0.7f,
                    cx - r * 0.35f, cy + r * 0.75f, cx - r * 0.95f, cy)
                canvas.drawPath(path, p)
                val tail = Path().apply {
                    moveTo(cx + r * 0.5f, cy)
                    lineTo(cx + r * 0.98f, cy - r * 0.62f)
                    lineTo(cx + r * 0.98f, cy + r * 0.62f)
                    close()
                }
                canvas.drawPath(tail, p)
                canvas.drawCircle(cx - r * 0.58f, cy - r * 0.14f, r * 0.12f,
                    Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        this.color = contrastColor(color)
                    })
            }
            47 -> { // غيمة مطر
                canvas.drawCircle(cx - r * 0.42f, cy - r * 0.28f, r * 0.42f, p)
                canvas.drawCircle(cx + r * 0.05f, cy - r * 0.55f, r * 0.55f, p)
                canvas.drawCircle(cx + r * 0.48f, cy - r * 0.26f, r * 0.4f, p)
                canvas.drawRect(RectF(cx - r * 0.82f, cy - r * 0.42f,
                    cx + r * 0.86f, cy + r * 0.12f), p)
                val rain = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    this.color = color; style = Paint.Style.STROKE
                    strokeWidth = r * 0.14f; strokeCap = Paint.Cap.ROUND
                }
                for (i in -1..1) {
                    canvas.drawLine(cx + i * r * 0.45f, cy + r * 0.35f,
                        cx + i * r * 0.45f - r * 0.14f, cy + r * 0.82f, rain)
                }
            }
            48 -> { // قفل
                val shackle = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    this.color = color; style = Paint.Style.STROKE
                    strokeWidth = r * 0.2f; strokeCap = Paint.Cap.ROUND
                }
                canvas.drawArc(RectF(cx - r * 0.48f, cy - r * 0.95f,
                    cx + r * 0.48f, cy + r * 0.1f), 180f, 180f, false, shackle)
                canvas.drawRoundRect(RectF(cx - r * 0.72f, cy - r * 0.12f,
                    cx + r * 0.72f, cy + r * 0.88f), r * 0.18f, r * 0.18f, p)
                canvas.drawCircle(cx, cy + r * 0.3f, r * 0.17f,
                    Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        this.color = contrastColor(color)
                    })
            }
            49 -> { // مفتاح
                val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    this.color = color; style = Paint.Style.STROKE
                    strokeWidth = r * 0.2f
                }
                canvas.drawCircle(cx - r * 0.48f, cy - r * 0.42f, r * 0.42f, ring)
                val shaft = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    this.color = color; style = Paint.Style.STROKE
                    strokeWidth = r * 0.2f; strokeCap = Paint.Cap.ROUND
                }
                canvas.drawLine(cx - r * 0.18f, cy - r * 0.12f,
                    cx + r * 0.78f, cy + r * 0.78f, shaft)
                canvas.drawLine(cx + r * 0.42f, cy + r * 0.42f,
                    cx + r * 0.78f, cy + r * 0.2f, shaft)
                canvas.drawLine(cx + r * 0.66f, cy + r * 0.66f,
                    cx + r * 0.98f, cy + r * 0.44f, shaft)
            }
            50 -> { // منزل
                path.moveTo(cx, cy - r * 0.92f)
                path.lineTo(cx + r * 0.95f, cy - r * 0.05f)
                path.lineTo(cx + r * 0.72f, cy - r * 0.05f)
                path.lineTo(cx + r * 0.72f, cy + r * 0.88f)
                path.lineTo(cx - r * 0.72f, cy + r * 0.88f)
                path.lineTo(cx - r * 0.72f, cy - r * 0.05f)
                path.lineTo(cx - r * 0.95f, cy - r * 0.05f)
                path.close(); canvas.drawPath(path, p)
                canvas.drawRoundRect(RectF(cx - r * 0.2f, cy + r * 0.22f,
                    cx + r * 0.2f, cy + r * 0.88f), r * 0.16f, r * 0.16f,
                    Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        this.color = contrastColor(color)
                    })
            }
            51 -> { // صاروخ
                path.moveTo(cx, cy - r)
                path.cubicTo(cx + r * 0.55f, cy - r * 0.45f,
                    cx + r * 0.5f, cy + r * 0.25f, cx + r * 0.34f, cy + r * 0.55f)
                path.lineTo(cx - r * 0.34f, cy + r * 0.55f)
                path.cubicTo(cx - r * 0.5f, cy + r * 0.25f,
                    cx - r * 0.55f, cy - r * 0.45f, cx, cy - r)
                canvas.drawPath(path, p)
                val finL = Path().apply {
                    moveTo(cx - r * 0.36f, cy + r * 0.1f)
                    lineTo(cx - r * 0.85f, cy + r * 0.78f)
                    lineTo(cx - r * 0.34f, cy + r * 0.62f); close()
                }
                val finR = Path().apply {
                    moveTo(cx + r * 0.36f, cy + r * 0.1f)
                    lineTo(cx + r * 0.85f, cy + r * 0.78f)
                    lineTo(cx + r * 0.34f, cy + r * 0.62f); close()
                }
                canvas.drawPath(finL, p); canvas.drawPath(finR, p)
                canvas.drawCircle(cx, cy - r * 0.28f, r * 0.22f,
                    Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        this.color = contrastColor(color)
                    })
                val flame = Path().apply {
                    moveTo(cx - r * 0.22f, cy + r * 0.62f)
                    quadTo(cx, cy + r * 1.05f, cx + r * 0.22f, cy + r * 0.62f)
                    close()
                }
                canvas.drawPath(flame, p)
            }
            52 -> { // كوب قهوة
                path.moveTo(cx - r * 0.72f, cy - r * 0.35f)
                path.lineTo(cx + r * 0.52f, cy - r * 0.35f)
                path.lineTo(cx + r * 0.4f, cy + r * 0.82f)
                path.lineTo(cx - r * 0.6f, cy + r * 0.82f)
                path.close(); canvas.drawPath(path, p)
                val handle = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    this.color = color; style = Paint.Style.STROKE
                    strokeWidth = r * 0.16f
                }
                canvas.drawArc(RectF(cx + r * 0.38f, cy - r * 0.18f,
                    cx + r * 0.98f, cy + r * 0.48f), -70f, 140f, false, handle)
                val steam = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    this.color = color; style = Paint.Style.STROKE
                    strokeWidth = r * 0.12f; strokeCap = Paint.Cap.ROUND
                }
                for (i in -1..0) {
                    val sx = cx + i * r * 0.42f - r * 0.05f
                    val curve = Path().apply {
                        moveTo(sx, cy - r * 0.55f)
                        cubicTo(sx - r * 0.18f, cy - r * 0.72f,
                            sx + r * 0.18f, cy - r * 0.82f, sx, cy - r)
                    }
                    canvas.drawPath(curve, steam)
                }
            }
            53 -> { // نظارة
                val sp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    this.color = color; style = Paint.Style.STROKE
                    strokeWidth = r * 0.15f; strokeCap = Paint.Cap.ROUND
                }
                canvas.drawRoundRect(RectF(cx - r * 0.95f, cy - r * 0.42f,
                    cx - r * 0.12f, cy + r * 0.42f), r * 0.3f, r * 0.3f, sp)
                canvas.drawRoundRect(RectF(cx + r * 0.12f, cy - r * 0.42f,
                    cx + r * 0.95f, cy + r * 0.42f), r * 0.3f, r * 0.3f, sp)
                canvas.drawLine(cx - r * 0.12f, cy - r * 0.18f,
                    cx + r * 0.12f, cy - r * 0.18f, sp)
                canvas.drawLine(cx - r * 0.95f, cy - r * 0.3f,
                    cx - r * 0.95f, cy - r * 0.62f, sp)
                canvas.drawLine(cx + r * 0.95f, cy - r * 0.3f,
                    cx + r * 0.95f, cy - r * 0.62f, sp)
            }
            // — ملصقات 5.5 —
            54 -> { // نجمة ثمانية
                for (i in 0 until 16) {
                    val ang = Math.toRadians(-90.0 + i * 22.5)
                    val rad = if (i % 2 == 0) r * 0.98f else r * 0.55f
                    val x = cx + (Math.cos(ang) * rad).toFloat()
                    val y = cy + (Math.sin(ang) * rad).toFloat()
                    if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                path.close(); canvas.drawPath(path, p)
            }
            55 -> { // ماسة
                path.moveTo(cx - r * 0.85f, cy - r * 0.45f)
                path.lineTo(cx - r * 0.4f, cy - r * 0.85f)
                path.lineTo(cx + r * 0.4f, cy - r * 0.85f)
                path.lineTo(cx + r * 0.85f, cy - r * 0.45f)
                path.lineTo(cx, cy + r * 0.95f)
                path.close(); canvas.drawPath(path, p)
                val facet = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    this.color = contrastColor(color); style = Paint.Style.STROKE
                    strokeWidth = r * 0.09f; strokeCap = Paint.Cap.ROUND
                }
                canvas.drawLine(cx - r * 0.85f, cy - r * 0.45f,
                    cx + r * 0.85f, cy - r * 0.45f, facet)
                canvas.drawLine(cx - r * 0.4f, cy - r * 0.85f, cx, cy + r * 0.95f, facet)
                canvas.drawLine(cx + r * 0.4f, cy - r * 0.85f, cx, cy + r * 0.95f, facet)
            }
            56 -> { // صنوبر
                canvas.drawRect(RectF(cx - r * 0.13f, cy + r * 0.55f,
                    cx + r * 0.13f, cy + r * 0.95f), p)
                for (i in 0..2) {
                    val top = cy - r * (0.95f - i * 0.42f)
                    val half = r * (0.38f + i * 0.26f)
                    val tri = Path().apply {
                        moveTo(cx, top)
                        lineTo(cx + half, top + r * 0.62f)
                        lineTo(cx - half, top + r * 0.62f)
                        close()
                    }
                    canvas.drawPath(tri, p)
                }
            }
            57 -> { // نخلة
                val trunk = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    this.color = color; style = Paint.Style.STROKE
                    strokeWidth = r * 0.18f; strokeCap = Paint.Cap.ROUND
                }
                val curve = Path().apply {
                    moveTo(cx - r * 0.25f, cy + r * 0.95f)
                    quadTo(cx - r * 0.05f, cy + r * 0.2f, cx + r * 0.12f, cy - r * 0.45f)
                }
                canvas.drawPath(curve, trunk)
                val frond = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    this.color = color; style = Paint.Style.STROKE
                    strokeWidth = r * 0.14f; strokeCap = Paint.Cap.ROUND
                }
                val tx = cx + r * 0.12f; val ty = cy - r * 0.45f
                for (deg in listOf(-165.0, -120.0, -75.0, -30.0, 5.0)) {
                    val ang = Math.toRadians(deg)
                    val ex = tx + (Math.cos(ang) * r * 0.85f).toFloat()
                    val ey = ty + (Math.sin(ang) * r * 0.85f).toFloat() + r * 0.35f
                    val leaf = Path().apply {
                        moveTo(tx, ty)
                        quadTo(tx + (Math.cos(ang) * r * 0.55f).toFloat(),
                            ty + (Math.sin(ang) * r * 0.62f).toFloat(), ex, ey)
                    }
                    canvas.drawPath(leaf, frond)
                }
                canvas.drawCircle(tx - r * 0.14f, ty + r * 0.16f, r * 0.15f, p)
                canvas.drawCircle(tx + r * 0.16f, ty + r * 0.18f, r * 0.15f, p)
            }
            58 -> { // توليب
                val stem = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    this.color = color; style = Paint.Style.STROKE
                    strokeWidth = r * 0.13f; strokeCap = Paint.Cap.ROUND
                }
                canvas.drawLine(cx, cy + r * 0.1f, cx, cy + r * 0.95f, stem)
                val leaf = Path().apply {
                    moveTo(cx, cy + r * 0.7f)
                    quadTo(cx - r * 0.75f, cy + r * 0.55f, cx - r * 0.8f, cy)
                    quadTo(cx - r * 0.3f, cy + r * 0.35f, cx, cy + r * 0.7f)
                }
                canvas.drawPath(leaf, p)
                path.moveTo(cx - r * 0.55f, cy - r * 0.85f)
                path.lineTo(cx - r * 0.28f, cy - r * 0.5f)
                path.lineTo(cx, cy - r * 0.9f)
                path.lineTo(cx + r * 0.28f, cy - r * 0.5f)
                path.lineTo(cx + r * 0.55f, cy - r * 0.85f)
                path.cubicTo(cx + r * 0.6f, cy - r * 0.05f,
                    cx + r * 0.35f, cy + r * 0.18f, cx, cy + r * 0.18f)
                path.cubicTo(cx - r * 0.35f, cy + r * 0.18f,
                    cx - r * 0.6f, cy - r * 0.05f, cx - r * 0.55f, cy - r * 0.85f)
                canvas.drawPath(path, p)
            }
            59 -> { // درع
                path.moveTo(cx, cy - r * 0.95f)
                path.lineTo(cx + r * 0.8f, cy - r * 0.65f)
                path.cubicTo(cx + r * 0.8f, cy + r * 0.35f,
                    cx + r * 0.45f, cy + r * 0.75f, cx, cy + r * 0.98f)
                path.cubicTo(cx - r * 0.45f, cy + r * 0.75f,
                    cx - r * 0.8f, cy + r * 0.35f, cx - r * 0.8f, cy - r * 0.65f)
                path.close(); canvas.drawPath(path, p)
                val check = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    this.color = contrastColor(color); style = Paint.Style.STROKE
                    strokeWidth = r * 0.18f; strokeCap = Paint.Cap.ROUND
                    strokeJoin = Paint.Join.ROUND
                }
                val tick = Path().apply {
                    moveTo(cx - r * 0.42f, cy - r * 0.02f)
                    lineTo(cx - r * 0.12f, cy + r * 0.32f)
                    lineTo(cx + r * 0.48f, cy - r * 0.38f)
                }
                canvas.drawPath(tick, check)
            }
            60 -> { // سهم دائري
                val arc = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    this.color = color; style = Paint.Style.STROKE
                    strokeWidth = r * 0.24f; strokeCap = Paint.Cap.ROUND
                }
                canvas.drawArc(RectF(cx - r * 0.72f, cy - r * 0.72f,
                    cx + r * 0.72f, cy + r * 0.72f), -60f, 290f, false, arc)
                path.moveTo(cx + r * 0.95f, cy - r * 0.72f)
                path.lineTo(cx + r * 0.28f, cy - r * 0.78f)
                path.lineTo(cx + r * 0.62f, cy - r * 0.18f)
                path.close(); canvas.drawPath(path, p)
            }
            61 -> { // طائرة ورقية
                path.moveTo(cx, cy - r * 0.95f)
                path.lineTo(cx + r * 0.75f, cy - r * 0.1f)
                path.lineTo(cx, cy + r * 0.65f)
                path.lineTo(cx - r * 0.75f, cy - r * 0.1f)
                path.close(); canvas.drawPath(path, p)
                val cross = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    this.color = contrastColor(color); style = Paint.Style.STROKE
                    strokeWidth = r * 0.09f
                }
                canvas.drawLine(cx, cy - r * 0.95f, cx, cy + r * 0.65f, cross)
                canvas.drawLine(cx - r * 0.75f, cy - r * 0.1f,
                    cx + r * 0.75f, cy - r * 0.1f, cross)
                val tail = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    this.color = color; style = Paint.Style.STROKE
                    strokeWidth = r * 0.1f; strokeCap = Paint.Cap.ROUND
                }
                val curve = Path().apply {
                    moveTo(cx, cy + r * 0.65f)
                    cubicTo(cx - r * 0.4f, cy + r * 0.8f,
                        cx + r * 0.35f, cy + r * 0.85f, cx - r * 0.1f, cy + r)
                }
                canvas.drawPath(curve, tail)
            }
            62 -> { // قبعة
                canvas.drawOval(RectF(cx - r * 0.98f, cy + r * 0.28f,
                    cx + r * 0.98f, cy + r * 0.72f), p)
                path.moveTo(cx - r * 0.58f, cy + r * 0.45f)
                path.cubicTo(cx - r * 0.55f, cy - r * 0.55f,
                    cx - r * 0.3f, cy - r * 0.85f, cx, cy - r * 0.85f)
                path.cubicTo(cx + r * 0.3f, cy - r * 0.85f,
                    cx + r * 0.55f, cy - r * 0.55f, cx + r * 0.58f, cy + r * 0.45f)
                path.close(); canvas.drawPath(path, p)
                val band = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    this.color = contrastColor(color)
                }
                canvas.drawRect(RectF(cx - r * 0.58f, cy + r * 0.18f,
                    cx + r * 0.58f, cy + r * 0.42f), band)
            }
            63 -> { // ميدالية
                val ribbonL = Path().apply {
                    moveTo(cx - r * 0.45f, cy - r * 0.95f)
                    lineTo(cx - r * 0.05f, cy - r * 0.95f)
                    lineTo(cx - r * 0.22f, cy - r * 0.2f)
                    lineTo(cx - r * 0.58f, cy - r * 0.2f)
                    close()
                }
                val ribbonR = Path().apply {
                    moveTo(cx + r * 0.05f, cy - r * 0.95f)
                    lineTo(cx + r * 0.45f, cy - r * 0.95f)
                    lineTo(cx + r * 0.58f, cy - r * 0.2f)
                    lineTo(cx + r * 0.22f, cy - r * 0.2f)
                    close()
                }
                canvas.drawPath(ribbonL, p); canvas.drawPath(ribbonR, p)
                canvas.drawCircle(cx, cy + r * 0.38f, r * 0.58f, p)
                drawShape(canvas, 1, cx, cy + r * 0.38f, size * 0.52f,
                    contrastColor(color))
            }
            // — ملصقات 6.1 —
            64 -> { // شبه منحرف
                path.moveTo(cx - r * 0.45f, cy - r * 0.7f)
                path.lineTo(cx + r * 0.45f, cy - r * 0.7f)
                path.lineTo(cx + r * 0.95f, cy + r * 0.7f)
                path.lineTo(cx - r * 0.95f, cy + r * 0.7f)
                path.close(); canvas.drawPath(path, p)
            }
            65 -> canvas.drawOval(RectF(cx - r * 0.95f, cy - r * 0.62f,
                cx + r * 0.95f, cy + r * 0.62f), p) // بيضاوي
            66 -> { // بركان
                path.moveTo(cx - r, cy + r * 0.85f)
                path.lineTo(cx - r * 0.28f, cy - r * 0.35f)
                path.lineTo(cx + r * 0.28f, cy - r * 0.35f)
                path.lineTo(cx + r, cy + r * 0.85f)
                path.close(); canvas.drawPath(path, p)
                val lava = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    this.color = contrastColor(color); style = Paint.Style.STROKE
                    strokeWidth = r * 0.16f; strokeCap = Paint.Cap.ROUND
                }
                val flow = Path().apply {
                    moveTo(cx, cy - r * 0.35f)
                    cubicTo(cx - r * 0.3f, cy, cx + r * 0.25f, cy + r * 0.3f,
                        cx - r * 0.05f, cy + r * 0.8f)
                }
                canvas.drawPath(flow, lava)
                canvas.drawCircle(cx - r * 0.3f, cy - r * 0.72f, r * 0.2f, p)
                canvas.drawCircle(cx + r * 0.18f, cy - r * 0.85f, r * 0.26f, p)
                canvas.drawCircle(cx + r * 0.58f, cy - r * 0.66f, r * 0.17f, p)
            }
            67 -> { // ندفة ثلج: ستة أذرع بفروع
                val sp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    this.color = color; style = Paint.Style.STROKE
                    strokeWidth = r * 0.14f; strokeCap = Paint.Cap.ROUND
                }
                for (i in 0 until 6) {
                    val ang = Math.toRadians(i * 60.0 - 90.0)
                    val ex = cx + (Math.cos(ang) * r * 0.95f).toFloat()
                    val ey = cy + (Math.sin(ang) * r * 0.95f).toFloat()
                    canvas.drawLine(cx, cy, ex, ey, sp)
                    val mx = cx + (Math.cos(ang) * r * 0.58f).toFloat()
                    val my = cy + (Math.sin(ang) * r * 0.58f).toFloat()
                    for (d in listOf(-38.0, 38.0)) {
                        val ba = ang + Math.toRadians(d)
                        canvas.drawLine(mx, my,
                            mx + (Math.cos(ba) * r * 0.34f).toFloat(),
                            my + (Math.sin(ba) * r * 0.34f).toFloat(), sp)
                    }
                }
            }
            68 -> { // فطر
                canvas.drawArc(RectF(cx - r * 0.92f, cy - r * 0.85f,
                    cx + r * 0.92f, cy + r * 0.35f), 180f, 180f, true, p)
                val stem = Path().apply {
                    moveTo(cx - r * 0.3f, cy - r * 0.1f)
                    lineTo(cx + r * 0.3f, cy - r * 0.1f)
                    lineTo(cx + r * 0.42f, cy + r * 0.85f)
                    lineTo(cx - r * 0.42f, cy + r * 0.85f)
                    close()
                }
                canvas.drawPath(stem, p)
                val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    this.color = contrastColor(color)
                }
                canvas.drawCircle(cx - r * 0.42f, cy - r * 0.42f, r * 0.15f, dot)
                canvas.drawCircle(cx + r * 0.3f, cy - r * 0.58f, r * 0.18f, dot)
                canvas.drawCircle(cx + r * 0.58f, cy - r * 0.25f, r * 0.11f, dot)
            }
            69 -> { // تنبيه: مثلث بعلامة تعجب متباينة
                path.moveTo(cx, cy - r * 0.92f)
                path.lineTo(cx + r * 0.95f, cy + r * 0.78f)
                path.lineTo(cx - r * 0.95f, cy + r * 0.78f)
                path.close(); canvas.drawPath(path, p)
                val mark = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    this.color = contrastColor(color); style = Paint.Style.STROKE
                    strokeWidth = r * 0.2f; strokeCap = Paint.Cap.ROUND
                }
                canvas.drawLine(cx, cy - r * 0.32f, cx, cy + r * 0.3f, mark)
                canvas.drawCircle(cx, cy + r * 0.58f, r * 0.11f,
                    Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        this.color = contrastColor(color)
                    })
            }
            70 -> { // نسبة مئوية: دائرتان وخط مائل
                val sp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    this.color = color; style = Paint.Style.STROKE
                    strokeWidth = r * 0.2f; strokeCap = Paint.Cap.ROUND
                }
                canvas.drawCircle(cx - r * 0.48f, cy - r * 0.48f, r * 0.34f, sp)
                canvas.drawCircle(cx + r * 0.48f, cy + r * 0.48f, r * 0.34f, sp)
                canvas.drawLine(cx + r * 0.62f, cy - r * 0.9f,
                    cx - r * 0.62f, cy + r * 0.9f, sp)
            }
            71 -> { // كعكة بطبقتين وشمعة
                canvas.drawRoundRect(RectF(cx - r * 0.9f, cy + r * 0.12f,
                    cx + r * 0.9f, cy + r * 0.85f), r * 0.14f, r * 0.14f, p)
                canvas.drawRoundRect(RectF(cx - r * 0.62f, cy - r * 0.42f,
                    cx + r * 0.62f, cy + r * 0.16f), r * 0.14f, r * 0.14f, p)
                val icing = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    this.color = contrastColor(color)
                }
                for (i in -2..2) {
                    canvas.drawCircle(cx + i * r * 0.36f, cy + r * 0.14f,
                        r * 0.13f, icing)
                }
                canvas.drawRect(RectF(cx - r * 0.07f, cy - r * 0.78f,
                    cx + r * 0.07f, cy - r * 0.4f), p)
                canvas.drawOval(RectF(cx - r * 0.14f, cy - r * 1.02f,
                    cx + r * 0.14f, cy - r * 0.76f), p)
            }
            72 -> { // سماعات
                val band = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    this.color = color; style = Paint.Style.STROKE
                    strokeWidth = r * 0.2f; strokeCap = Paint.Cap.ROUND
                }
                canvas.drawArc(RectF(cx - r * 0.78f, cy - r * 0.82f,
                    cx + r * 0.78f, cy + r * 0.62f), 180f, 180f, false, band)
                canvas.drawRoundRect(RectF(cx - r * 0.98f, cy - r * 0.18f,
                    cx - r * 0.56f, cy + r * 0.72f), r * 0.2f, r * 0.2f, p)
                canvas.drawRoundRect(RectF(cx + r * 0.56f, cy - r * 0.18f,
                    cx + r * 0.98f, cy + r * 0.72f), r * 0.2f, r * 0.2f, p)
            }
            73 -> { // كرة بخياطة
                canvas.drawCircle(cx, cy, r * 0.92f, p)
                val seam = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    this.color = contrastColor(color); style = Paint.Style.STROKE
                    strokeWidth = r * 0.11f; strokeCap = Paint.Cap.ROUND
                }
                canvas.drawArc(RectF(cx - r * 0.92f, cy - r * 1.5f,
                    cx + r * 0.92f, cy - r * 0.18f), 25f, 130f, false, seam)
                canvas.drawArc(RectF(cx - r * 0.92f, cy + r * 0.18f,
                    cx + r * 0.92f, cy + r * 1.5f), 205f, 130f, false, seam)
                canvas.drawLine(cx - r * 0.92f, cy, cx + r * 0.92f, cy, seam)
            }
            // — ملصقات 6.7 —
            74 -> { // سباعي
                for (i in 0 until 7) {
                    val ang = Math.toRadians(-90.0 + i * 360.0 / 7)
                    val x = cx + (Math.cos(ang) * r * 0.95f).toFloat()
                    val y = cy + (Math.sin(ang) * r * 0.95f).toFloat()
                    if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                path.close(); canvas.drawPath(path, p)
            }
            75 -> { // نصف دائرة بقاعدة
                canvas.drawArc(RectF(cx - r * 0.95f, cy - r * 0.8f,
                    cx + r * 0.95f, cy + r * 0.8f), 180f, 180f, true, p)
                canvas.drawRect(RectF(cx - r * 0.95f, cy,
                    cx + r * 0.95f, cy + r * 0.18f), p)
            }
            76 -> { // عصفور
                canvas.drawOval(RectF(cx - r * 0.85f, cy - r * 0.25f,
                    cx + r * 0.55f, cy + r * 0.65f), p)
                canvas.drawCircle(cx + r * 0.52f, cy - r * 0.42f, r * 0.38f, p)
                val beak = Path().apply {
                    moveTo(cx + r * 0.82f, cy - r * 0.5f)
                    lineTo(cx + r * 1.05f, cy - r * 0.32f)
                    lineTo(cx + r * 0.8f, cy - r * 0.2f); close()
                }
                canvas.drawPath(beak, p)
                val tail = Path().apply {
                    moveTo(cx - r * 0.7f, cy + r * 0.1f)
                    lineTo(cx - r * 1.05f, cy - r * 0.35f)
                    lineTo(cx - r * 0.95f, cy + r * 0.45f); close()
                }
                canvas.drawPath(tail, p)
                canvas.drawOval(RectF(cx - r * 0.55f, cy - r * 0.05f,
                    cx + r * 0.25f, cy + r * 0.5f),
                    Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        this.color = contrastColor(color); alpha = 160
                    })
                canvas.drawCircle(cx + r * 0.62f, cy - r * 0.5f, r * 0.09f,
                    Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        this.color = contrastColor(color)
                    })
                val legs = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    this.color = color; style = Paint.Style.STROKE
                    strokeWidth = r * 0.09f; strokeCap = Paint.Cap.ROUND
                }
                canvas.drawLine(cx - r * 0.15f, cy + r * 0.62f,
                    cx - r * 0.15f, cy + r * 0.95f, legs)
                canvas.drawLine(cx + r * 0.2f, cy + r * 0.62f,
                    cx + r * 0.2f, cy + r * 0.95f, legs)
            }
            77 -> { // عباد الشمس
                val stem = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    this.color = color; style = Paint.Style.STROKE
                    strokeWidth = r * 0.13f; strokeCap = Paint.Cap.ROUND
                }
                canvas.drawLine(cx, cy + r * 0.15f, cx, cy + r * 0.98f, stem)
                val leaf = Path().apply {
                    moveTo(cx, cy + r * 0.72f)
                    quadTo(cx + r * 0.7f, cy + r * 0.55f, cx + r * 0.78f, cy + r * 0.15f)
                    quadTo(cx + r * 0.3f, cy + r * 0.38f, cx, cy + r * 0.72f)
                }
                canvas.drawPath(leaf, p)
                for (i in 0 until 12) {
                    val ang = Math.toRadians(i * 30.0)
                    canvas.drawCircle(
                        cx + (Math.cos(ang) * r * 0.58f).toFloat(),
                        cy - r * 0.3f + (Math.sin(ang) * r * 0.58f).toFloat(),
                        r * 0.27f, p)
                }
                canvas.drawCircle(cx, cy - r * 0.3f, r * 0.4f,
                    Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        this.color = contrastColor(color)
                    })
            }
            78 -> { // بوصلة
                val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    this.color = color; style = Paint.Style.STROKE
                    strokeWidth = r * 0.16f
                }
                canvas.drawCircle(cx, cy, r * 0.9f, ring)
                path.moveTo(cx, cy - r * 0.78f)
                path.lineTo(cx + r * 0.2f, cy); path.lineTo(cx, cy + r * 0.78f)
                path.lineTo(cx - r * 0.2f, cy); path.close()
                canvas.drawPath(path, p)
                val side = Path().apply {
                    moveTo(cx - r * 0.78f, cy); lineTo(cx, cy - r * 0.2f)
                    lineTo(cx + r * 0.78f, cy); lineTo(cx, cy + r * 0.2f); close()
                }
                canvas.drawPath(side, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    this.color = color; alpha = 130
                })
                canvas.drawCircle(cx, cy, r * 0.13f,
                    Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        this.color = contrastColor(color)
                    })
            }
            79 -> { // هاتف
                canvas.drawRoundRect(RectF(cx - r * 0.52f, cy - r * 0.95f,
                    cx + r * 0.52f, cy + r * 0.95f), r * 0.18f, r * 0.18f, p)
                canvas.drawRoundRect(RectF(cx - r * 0.4f, cy - r * 0.68f,
                    cx + r * 0.4f, cy + r * 0.58f), r * 0.08f, r * 0.08f,
                    Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        this.color = contrastColor(color)
                    })
                canvas.drawCircle(cx, cy + r * 0.78f, r * 0.09f,
                    Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        this.color = contrastColor(color)
                    })
            }
            80 -> { // ساعة رملية
                canvas.drawRoundRect(RectF(cx - r * 0.72f, cy - r * 0.98f,
                    cx + r * 0.72f, cy - r * 0.8f), r * 0.08f, r * 0.08f, p)
                canvas.drawRoundRect(RectF(cx - r * 0.72f, cy + r * 0.8f,
                    cx + r * 0.72f, cy + r * 0.98f), r * 0.08f, r * 0.08f, p)
                val glass = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    this.color = color; style = Paint.Style.STROKE
                    strokeWidth = r * 0.13f; strokeJoin = Paint.Join.ROUND
                }
                val top = Path().apply {
                    moveTo(cx - r * 0.58f, cy - r * 0.8f)
                    lineTo(cx + r * 0.58f, cy - r * 0.8f)
                    lineTo(cx, cy); close()
                }
                val bottom = Path().apply {
                    moveTo(cx - r * 0.58f, cy + r * 0.8f)
                    lineTo(cx + r * 0.58f, cy + r * 0.8f)
                    lineTo(cx, cy); close()
                }
                canvas.drawPath(top, glass); canvas.drawPath(bottom, glass)
                val sand = Path().apply {
                    moveTo(cx - r * 0.42f, cy + r * 0.8f)
                    lineTo(cx + r * 0.42f, cy + r * 0.8f)
                    lineTo(cx, cy + r * 0.28f); close()
                }
                canvas.drawPath(sand, p)
            }
            81 -> { // غيتار
                canvas.save()
                canvas.rotate(-35f, cx, cy)
                canvas.drawCircle(cx - r * 0.25f, cy + r * 0.42f, r * 0.52f, p)
                canvas.drawCircle(cx - r * 0.05f, cy + r * 0.05f, r * 0.4f, p)
                canvas.drawRect(RectF(cx - r * 0.11f, cy - r * 1.05f,
                    cx + r * 0.11f, cy - r * 0.05f), p)
                canvas.drawRoundRect(RectF(cx - r * 0.17f, cy - r * 1.18f,
                    cx + r * 0.17f, cy - r * 0.92f), r * 0.08f, r * 0.08f, p)
                canvas.drawCircle(cx - r * 0.12f, cy + r * 0.22f, r * 0.2f,
                    Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        this.color = contrastColor(color)
                    })
                canvas.restore()
            }
            82 -> { // كتاب
                canvas.drawRoundRect(RectF(cx - r * 0.78f, cy - r * 0.92f,
                    cx + r * 0.78f, cy + r * 0.92f), r * 0.12f, r * 0.12f, p)
                canvas.drawRoundRect(RectF(cx - r * 0.58f, cy - r * 0.92f,
                    cx + r * 0.78f, cy + r * 0.92f), r * 0.12f, r * 0.12f,
                    Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        this.color = contrastColor(color); alpha = 170
                    })
                val lines = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    this.color = color; style = Paint.Style.STROKE
                    strokeWidth = r * 0.1f; strokeCap = Paint.Cap.ROUND
                }
                for (i in 0..2) {
                    val yy = cy - r * 0.45f + i * r * 0.42f
                    canvas.drawLine(cx - r * 0.32f, yy, cx + r * 0.52f, yy, lines)
                }
            }
            83 -> { // قلم رصاص
                canvas.save()
                canvas.rotate(35f, cx, cy)
                canvas.drawRect(RectF(cx - r * 0.24f, cy - r * 0.95f,
                    cx + r * 0.24f, cy + r * 0.45f), p)
                canvas.drawRect(RectF(cx - r * 0.24f, cy - r * 0.95f,
                    cx + r * 0.24f, cy - r * 0.68f),
                    Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        this.color = contrastColor(color)
                    })
                val tip = Path().apply {
                    moveTo(cx - r * 0.24f, cy + r * 0.45f)
                    lineTo(cx + r * 0.24f, cy + r * 0.45f)
                    lineTo(cx, cy + r * 1.0f); close()
                }
                canvas.drawPath(tip, p)
                val lead = Path().apply {
                    moveTo(cx - r * 0.1f, cy + r * 0.78f)
                    lineTo(cx + r * 0.1f, cy + r * 0.78f)
                    lineTo(cx, cy + r * 1.0f); close()
                }
                canvas.drawPath(lead,
                    Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        this.color = contrastColor(color)
                    })
                canvas.restore()
            }
            else -> canvas.drawCircle(cx, cy, r * 0.85f, p)
        }
    }

    private fun renderExport(): Bitmap? {
        val b = base ?: return null
        val (cw, ch) = canvasSize(b)
        val out = Bitmap.createBitmap(cw, ch, Bitmap.Config.ARGB_8888)
        drawScene(Canvas(out), cw.toFloat(), ch.toFloat(), forExport = true)
        return out
    }

    // ---------- save ----------
    private fun showSaveDialog() {
        if (base == null) { toast("اختر صورة أولاً."); return }
        if (saving) { toast("جارٍ الحفظ…"); return }
        var format = "jpg"
        var quality = 92
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(4))
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        container.addView(LaqtaPhoto.label(this,
            "تُحفظ في " + com.tharunbirla.librecuts.utils.ExportFolders.label(
                    this, com.tharunbirla.librecuts.utils.ExportFolders.KEY_SNAPSHOT, "Pictures/Laqta") + "، بحد أقصى ${LaqtaPhoto.MAX_DIM} بكسل.",
            13f, LaqtaPhoto.MUTED))
        val formatRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        lateinit var refreshFormat: () -> Unit
        refreshFormat = {
            formatRow.removeAllViews()
            formatRow.addView(LaqtaPhoto.chip(this, "JPG", format == "jpg") {
                if (format != "jpg") { format = "jpg"; refreshFormat() }
            })
            formatRow.addView(LaqtaPhoto.chip(this, "PNG", format == "png") {
                if (format != "png") { format = "png"; refreshFormat() }
            })
        }
        refreshFormat()
        container.addView(formatRow)
        container.addView(LaqtaPhoto.sliderRow(this, "جودة JPG", 40, 100, quality, "%",
            onChange = { quality = it }))
        AlertDialog.Builder(this)
            .setTitle("حفظ الصورة")
            .setView(container)
            .setPositiveButton("حفظ") { _, _ -> savePhoto(format, quality) }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private var pendingSave: Pair<String, Int>? = null

    private fun savePhoto(format: String, quality: Int) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.WRITE_EXTERNAL_STORAGE)
            != PackageManager.PERMISSION_GRANTED
        ) {
            pendingSave = format to quality
            requestPermissions(arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE), 77)
            return
        }
        if (saving) { toast("جارٍ الحفظ…"); return }
        // الرسم الآن على خيط الواجهة من الحالة كما تُرى (4.9): كان
        // يُرسم في الخلفية فيقرأ نصوصاً/ملصقات قد تتغير أثناء الحفظ؛
        // الضغط والكتابة وحدهما في الخلفية
        val bmp = try { renderExport() } catch (e: OutOfMemoryError) { null }
        if (bmp == null) { toast("تعذّر الحفظ، حاول مرة أخرى."); return }
        saving = true
        toast("جارٍ الحفظ…")
        executor.execute {
            val name = LaqtaPhoto.saveToGallery(this, bmp, format, quality, "Laqta")
            if (bmp !== base) bmp.recycle()
            runOnUiThread {
                saving = false
                if (name != null) toast("حُفظت صورتك في " + com.tharunbirla.librecuts.utils.ExportFolders.label(
                    this, com.tharunbirla.librecuts.utils.ExportFolders.KEY_SNAPSHOT, "Pictures/Laqta") + " باسم $name")
                else toast("تعذّر الحفظ، حاول مرة أخرى.")
            }
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int, permissions: Array<out String>, grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 77) {
            val pending = pendingSave; pendingSave = null
            if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED && pending != null) {
                savePhoto(pending.first, pending.second)
            } else {
                toast("نحتاج إذن الحفظ على هذا الإصدار من أندرويد لحفظ الصورة.")
            }
        }
    }

    // ---------- preview view ----------
    inner class PhotoCanvasView : View(this@PhotoEditorActivity) {
        init { setBackgroundColor(Color.parseColor("#0B0906")) }

        private fun viewGeometry(): FloatArray? {
            val b = base ?: return null
            val (cw, ch) = canvasSize(b)
            val scale = min(width.toFloat() / cw, height.toFloat() / ch)
            val dw = cw * scale; val dh = ch * scale
            return floatArrayOf((width - dw) / 2f, (height - dh) / 2f, dw, dh)
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val b = base ?: return
            val g = viewGeometry() ?: return
            val (cw, ch) = canvasSize(b)
            canvas.save()
            canvas.translate(g[0], g[1])
            canvas.scale(g[2] / cw, g[3] / ch)
            canvas.clipRect(0f, 0f, cw.toFloat(), ch.toFloat())
            drawScene(canvas, cw.toFloat(), ch.toFloat(), forExport = false)
            canvas.restore()
        }

        /** Touch point in image-rect normalized coordinates, or null. */
        private fun toImageCoords(ev: MotionEvent): FloatArray? {
            val b = base ?: return null
            val g = viewGeometry() ?: return null
            val (cw, ch) = canvasSize(b)
            val rect = imageRect(b, cw.toFloat(), ch.toFloat())
            val cx = (ev.x - g[0]) / g[2] * cw
            val cy = (ev.y - g[1]) / g[3] * ch
            return floatArrayOf((cx - rect.left) / rect.width(), (cy - rect.top) / rect.height())
        }

        override fun onTouchEvent(ev: MotionEvent): Boolean {
            val p = toImageCoords(ev) ?: return false
            when (mode) {
                Mode.DRAW -> {
                    val x = p[0].coerceIn(0f, 1f); val y = p[1].coerceIn(0f, 1f)
                    when (ev.actionMasked) {
                        MotionEvent.ACTION_DOWN -> {
                            pushUndo()
                            currentStroke = Stroke(
                                mutableListOf(floatArrayOf(x, y)), brushColor, brushWidthFrac)
                            strokes.add(currentStroke!!)
                            parent?.requestDisallowInterceptTouchEvent(true)
                        }
                        MotionEvent.ACTION_MOVE -> {
                            // تخفيف نقاط الرسم (6.1): نقطة كل حدث لمس
                            // كانت آلاف النقاط تُرسم وتُنسخ مع كل إطار/تراجع
                            val pts = currentStroke?.points
                            val last = pts?.lastOrNull()
                            if (pts != null && (last == null ||
                                    kotlin.math.abs(x - last[0]) > 0.0012f ||
                                    kotlin.math.abs(y - last[1]) > 0.0012f)) {
                                pts.add(floatArrayOf(x, y))
                            }
                        }
                        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> currentStroke = null
                    }
                    invalidate(); return true
                }
                Mode.MOVE -> {
                    when (ev.actionMasked) {
                        MotionEvent.ACTION_DOWN -> {
                            dragTarget = pickOverlay(p[0], p[1])
                            dragUndoPushed = false
                            lastTouchX = p[0]; lastTouchY = p[1]
                            if (dragTarget != null) {
                                parent?.requestDisallowInterceptTouchEvent(true)
                            }
                            invalidate()
                        }
                        MotionEvent.ACTION_MOVE -> {
                            val dx = p[0] - lastTouchX; val dy = p[1] - lastTouchY
                            if (dragTarget != null && !dragUndoPushed &&
                                (dx != 0f || dy != 0f)) {
                                pushUndo(); dragUndoPushed = true
                            }
                            lastTouchX = p[0]; lastTouchY = p[1]
                            // لا يُسحب العنصر خارج الصورة فيضيع (6.1)
                            when (val t = dragTarget) {
                                is TextItem -> {
                                    t.x = (t.x + dx).coerceIn(-0.05f, 1.05f)
                                    t.y = (t.y + dy).coerceIn(-0.05f, 1.05f)
                                }
                                is StickerItem -> {
                                    t.x = (t.x + dx).coerceIn(-0.05f, 1.05f)
                                    t.y = (t.y + dy).coerceIn(-0.05f, 1.05f)
                                }
                            }
                            invalidate()
                        }
                        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> dragTarget = null
                    }
                    return true
                }
                Mode.CROP -> {
                    when (ev.actionMasked) {
                        MotionEvent.ACTION_DOWN -> {
                            lastTouchX = p[0]; lastTouchY = p[1]
                            parent?.requestDisallowInterceptTouchEvent(true)
                        }
                        MotionEvent.ACTION_MOVE -> {
                            // Dragging the photo moves the crop window the other way.
                            cropOffsetX = (cropOffsetX - (p[0] - lastTouchX) * 2f).coerceIn(-1f, 1f)
                            cropOffsetY = (cropOffsetY - (p[1] - lastTouchY) * 2f).coerceIn(-1f, 1f)
                            lastTouchX = p[0]; lastTouchY = p[1]
                            invalidate()
                        }
                    }
                    return true
                }
                Mode.NONE -> return false
            }
        }

        private fun pickOverlay(x: Float, y: Float): Any? {
            var best: Any? = null
            var bestDist = 0.22f
            texts.forEachIndexed { i, t ->
                val d = sqrt((t.x - x) * (t.x - x) + (t.y - y) * (t.y - y))
                if (d < bestDist) { bestDist = d; best = t; selectedText = i; selectedSticker = -1 }
            }
            stickers.forEachIndexed { i, s ->
                val d = sqrt((s.x - x) * (s.x - x) + (s.y - y) * (s.y - y))
                if (d < bestDist) { bestDist = d; best = s; selectedSticker = i; selectedText = -1 }
            }
            if (best == null) { selectedText = -1; selectedSticker = -1 }
            return best
        }
    }

}
