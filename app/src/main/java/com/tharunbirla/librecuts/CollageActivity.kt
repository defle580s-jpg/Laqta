package com.tharunbirla.librecuts

import android.Manifest
import com.tharunbirla.librecuts.utils.applyFullscreenEditorSetting
import android.app.AlertDialog
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Shader
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import java.util.concurrent.Executors
import kotlin.math.max
import kotlin.math.min

/**
 * Collage maker (Laqta): 2–6 photos, 26 layouts, gap / corner radius /
 * solid, gradient and patterned backgrounds (PhotoLibrary 4.3), live
 * preview, JPG/PNG export to the chosen snapshot folder.
 * Preview and export share the same rect computation and drawing code.
 */
class CollageActivity : AppCompatActivity() {

    private val photos = mutableListOf<Bitmap>()
    private var layoutIdx = 0 // PhotoLibrary.collageLayouts index
    private var aspect = 1f // canvas w/h
    private var gapFrac = 0.01f
    private var cornerFrac = 0.03f
    private var bgIdx = 0 // PhotoLibrary.collageBackgrounds؛ 0 أبيض كما قبل
    private var busy = false // تحميل/حفظ جارٍ: يمنع سباق تعديل القائمة أثناء الرسم

    private val executor = Executors.newSingleThreadExecutor()
    private lateinit var preview: CollageView
    private lateinit var panel: LinearLayout
    private lateinit var panelScroll: ScrollView
    // مراجع اختيار تُحدَّث في مكانها (4.9) بدل إعادة بناء اللوحة كلها
    private val layoutChips = mutableListOf<Button>()
    private val ratioChips = mutableListOf<Button>()
    private val bgSwatches = mutableListOf<View>()
    private var shownLayout = -1
    private var shownAspect = -1f
    private var shownBg = -1
    private var layoutDescLabel: TextView? = null
    private var bgLabel: TextView? = null
    private var saveDialogOpen = false
    private lateinit var emptyState: LinearLayout
    private lateinit var cairo: Typeface

    private val pickPhotos = registerForActivityResult(
        ActivityResultContracts.GetMultipleContents()
    ) { uris: List<Uri> ->
        if (uris.isEmpty()) return@registerForActivityResult
        loadPhotos(uris)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        applyFullscreenEditorSetting()
        cairo = LaqtaPhoto.cairo(this)
        buildUi()
        // المنتقي التلقائي عند الإنشاء الطازج فقط (5.0)
        if (savedInstanceState == null) pickPhotos.launch("image/*")
    }

    override fun onDestroy() {
        executor.shutdownNow()
        photos.forEach { if (!it.isRecycled) it.recycle() }
        photos.clear()
        super.onDestroy()
    }

    private fun dp(v: Int) = LaqtaPhoto.dp(this, v)
    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_LONG).show()

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(LaqtaPhoto.BG)
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(10), dp(8), dp(6))
        }
        top.addView(topButton("رجوع") { finish() })
        top.addView(TextView(this).apply {
            text = "كولاج الصور"
            textSize = 18f; setTextColor(LaqtaPhoto.CREAM)
            typeface = Typeface.create(cairo, Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            gravity = Gravity.CENTER
        })
        top.addView(Button(this).apply {
            text = "حفظ"; isAllCaps = false; textSize = 14f
            typeface = Typeface.create(cairo, Typeface.BOLD)
            setTextColor(Color.WHITE)
            background = LaqtaPhoto.roundedBg(LaqtaPhoto.ORANGE_DARK, 20, this@CollageActivity)
            minHeight = 0; minimumHeight = 0
            setPadding(dp(18), dp(8), dp(18), dp(8))
            setOnClickListener { showSaveDialog() }
        })
        root.addView(top)

        val frame = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
            setPadding(dp(14), dp(8), dp(14), dp(8))
        }
        preview = CollageView()
        frame.addView(preview, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        emptyState = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(32), dp(32), dp(32), dp(32))
        }
        emptyState.addView(LaqtaPhoto.label(this, "اجمع 2 إلى 6 صور في لوحة واحدة", 17f,
            LaqtaPhoto.CREAM, true).apply { gravity = Gravity.CENTER })
        emptyState.addView(LaqtaPhoto.label(this,
            "اختر صورك ثم بدّل التخطيط والتباعد والزوايا ولون الخلفية، واحفظ النتيجة في " + com.tharunbirla.librecuts.utils.ExportFolders.label(
                    this, com.tharunbirla.librecuts.utils.ExportFolders.KEY_SNAPSHOT, "Pictures/Laqta") + ".",
            13f, LaqtaPhoto.MUTED).apply {
            gravity = Gravity.CENTER; setPadding(0, dp(8), 0, dp(18))
        })
        emptyState.addView(Button(this).apply {
            text = "اختيار الصور"; isAllCaps = false; textSize = 16f
            typeface = Typeface.create(cairo, Typeface.BOLD)
            setTextColor(Color.WHITE)
            background = LaqtaPhoto.roundedBg(LaqtaPhoto.ORANGE_DARK, 24, this@CollageActivity)
            setPadding(dp(28), dp(12), dp(28), dp(12))
            setOnClickListener { pickPhotos.launch("image/*") }
        })
        frame.addView(emptyState, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        root.addView(frame)

        panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(LaqtaPhoto.SURFACE)
            setPadding(dp(14), dp(8), dp(14), dp(14))
        }
        panelScroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(252))
            isFillViewport = true
        }
        panelScroll.addView(panel)
        root.addView(panelScroll)
        setContentView(root)
        buildPanel()
        updateEmptyState()
    }

    private fun topButton(label: String, onClick: () -> Unit): Button = Button(this).apply {
        text = label; isAllCaps = false; textSize = 13f; typeface = cairo
        setTextColor(LaqtaPhoto.CREAM)
        background = LaqtaPhoto.roundedBg(LaqtaPhoto.SURFACE2, 18, this@CollageActivity)
        minHeight = 0; minimumHeight = 0
        setPadding(dp(12), dp(7), dp(12), dp(7))
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { marginEnd = dp(6) }
        setOnClickListener { onClick() }
    }

    private fun updateEmptyState() {
        emptyState.visibility = if (photos.isEmpty()) View.VISIBLE else View.GONE
        preview.visibility = if (photos.isEmpty()) View.INVISIBLE else View.VISIBLE
    }

    /**
     * تلوين شرائح/عينات الاختيار في مكانها بلا إعادة بناء (4.9)،
     * وللمتغير فقط (5.5): كان كل نقر يعيد خلفيات كل الشرائح
     * ويرسم عينات الخلفيات الأربعين كلها ولو تغيّر التخطيط وحده.
     */
    private fun refreshSelection() {
        fun paintChip(btn: Button, sel: Boolean) {
            btn.setTextColor(if (sel) Color.WHITE else LaqtaPhoto.CREAM)
            btn.background = LaqtaPhoto.roundedBg(
                if (sel) LaqtaPhoto.ORANGE_DARK else LaqtaPhoto.SURFACE2, 20, this)
        }
        if (shownLayout != layoutIdx) {
            layoutChips.getOrNull(shownLayout)?.let { paintChip(it, false) }
            layoutChips.getOrNull(layoutIdx)?.let { paintChip(it, true) }
            layoutDescLabel?.text = PhotoLibrary.collageLayouts[layoutIdx].desc
            shownLayout = layoutIdx
        }
        if (shownAspect != aspect) {
            val ratios = listOf(1f, 0.8f, 0.75f, 2f / 3f, 0.5625f, 16f / 9f,
                4f / 3f, 1.5f)
            ratioChips.getOrNull(ratios.indexOf(shownAspect))
                ?.let { paintChip(it, false) }
            ratioChips.getOrNull(ratios.indexOf(aspect))
                ?.let { paintChip(it, true) }
            shownAspect = aspect
        }
        if (shownBg != bgIdx) {
            bgSwatches.getOrNull(shownBg)?.invalidate()
            bgSwatches.getOrNull(bgIdx)?.invalidate()
            bgLabel?.text = "الخلفية (${PhotoLibrary.collageBackgrounds.size}): " +
                PhotoLibrary.collageBackgrounds[bgIdx].name
            shownBg = bgIdx
        }
    }

    private fun buildPanel() {
        // إعادة البناء (تحميل/حذف صورة) لا تقفز بالتمرير للأعلى
        val keepScroll = if (::panelScroll.isInitialized) panelScroll.scrollY else 0
        panel.removeAllViews()
        layoutChips.clear(); ratioChips.clear(); bgSwatches.clear()
        // الشرائح/العينات الجديدة تُبنى بالتحديد الحالي أصلاً
        shownLayout = layoutIdx; shownAspect = aspect; shownBg = bgIdx
        panel.addView(LaqtaPhoto.label(this,
            if (photos.isEmpty()) "الصور: لم تختر بعد" else "الصور: ${photos.size}",
            13.5f, LaqtaPhoto.MUTED))
        val photoRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        photoRow.addView(LaqtaPhoto.chip(this, "اختيار صور جديدة", false) {
            if (busy) toast("انتظر انتهاء التحميل أو الحفظ أولاً.")
            else pickPhotos.launch("image/*")
        })
        photoRow.addView(LaqtaPhoto.chip(this, "حذف آخر صورة", false) {
            if (busy) toast("انتظر انتهاء التحميل أو الحفظ أولاً.")
            else if (photos.size > 2) {
                val removed = photos.removeAt(photos.lastIndex)
                if (!removed.isRecycled) removed.recycle()
                buildPanel(); updateEmptyState(); preview.invalidate()
            } else toast("الكولاج يحتاج صورتين على الأقل.")
        })
        panel.addView(photoRow)

        panel.addView(LaqtaPhoto.label(this,
            "التخطيط (${PhotoLibrary.collageLayouts.size})", 14f, LaqtaPhoto.CREAM, true))
        // صفوف ظاهرة كل التخطيطات بدل تمرير أفقي يخفي نصفها
        for (chunk in PhotoLibrary.collageLayouts.indices.chunked(6)) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            for (i in chunk) {
                val btn = LaqtaPhoto.chip(this,
                    PhotoLibrary.collageLayouts[i].name, i == layoutIdx) {
                    if (i != layoutIdx) {
                        layoutIdx = i; refreshSelection(); preview.invalidate()
                    }
                }
                layoutChips.add(btn); row.addView(btn)
            }
            panel.addView(HorizontalScrollView(this).apply {
                isHorizontalScrollBarEnabled = false
                addView(row)
            })
        }
        layoutDescLabel = LaqtaPhoto.label(this,
            PhotoLibrary.collageLayouts[layoutIdx].desc, 12.5f, LaqtaPhoto.MUTED)
        panel.addView(layoutDescLabel)

        panel.addView(LaqtaPhoto.label(this, "نسبة اللوحة", 14f, LaqtaPhoto.CREAM, true))
        val ratios = listOf("1:1" to 1f, "4:5" to 0.8f, "3:4" to 0.75f,
            "2:3" to 2f / 3f, "9:16" to 0.5625f, "16:9" to 16f / 9f,
            "4:3" to 4f / 3f, "3:2" to 1.5f)
        for (chunk in ratios.indices.chunked(4)) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            for (i in chunk) {
                val btn = LaqtaPhoto.chip(this, ratios[i].first,
                    ratios[i].second == aspect) {
                    if (ratios[i].second != aspect) {
                        aspect = ratios[i].second
                        refreshSelection(); preview.invalidate()
                    }
                }
                ratioChips.add(btn); row.addView(btn)
            }
            panel.addView(row)
        }

        panel.addView(LaqtaPhoto.label(this, "التباعد والزوايا", 14f, LaqtaPhoto.CREAM, true))
        // قيم مفهومة بالنسبة المئوية من أصغر بعد في اللوحة
        panel.addView(LaqtaPhoto.sliderRow(this, "التباعد بين الصور", 0, 10,
            (gapFrac * 100).toInt(), "%",
            onChange = { gapFrac = it / 100f; preview.invalidate() }))
        panel.addView(LaqtaPhoto.sliderRow(this, "استدارة الزوايا", 0, 12,
            (cornerFrac * 100).toInt(), "%",
            onChange = { cornerFrac = it / 100f; preview.invalidate() }))

        bgLabel = LaqtaPhoto.label(this,
            "الخلفية (${PhotoLibrary.collageBackgrounds.size}): " +
                PhotoLibrary.collageBackgrounds[bgIdx].name,
            14f, LaqtaPhoto.CREAM, true)
        panel.addView(bgLabel)
        panel.addView(LaqtaPhoto.label(this,
            "ألوان ومتدرجات ومزخرفات مرسومة داخل التطبيق؛ تظهر فوراً " +
                "وتُحفظ كما تُرى.", 12.5f, LaqtaPhoto.MUTED))
        // شبكة عينات ظاهرة، كل عينة مرسومة بنفس رسم الخلفية في الحفظ
        for (chunk in PhotoLibrary.collageBackgrounds.indices.chunked(8)) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            for (i in chunk) {
                val swatch = object : View(this@CollageActivity) {
                    override fun onDraw(canvas: Canvas) {
                        super.onDraw(canvas)
                        drawBackground(canvas, width.toFloat(), height.toFloat(),
                            PhotoLibrary.collageBackgrounds[i])
                        val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                            color = if (i == bgIdx) LaqtaPhoto.ORANGE
                                else Color.parseColor("#554433")
                            style = Paint.Style.STROKE
                            strokeWidth = dp(if (i == bgIdx) 3 else 1).toFloat()
                        }
                        canvas.drawRect(
                            RectF(ring.strokeWidth / 2, ring.strokeWidth / 2,
                                width - ring.strokeWidth / 2,
                                height - ring.strokeWidth / 2), ring)
                    }
                }.apply {
                    val size = dp(36)
                    layoutParams = LinearLayout.LayoutParams(size, size).apply {
                        marginEnd = dp(7); topMargin = dp(4); bottomMargin = dp(4)
                    }
                    contentDescription = PhotoLibrary.collageBackgrounds[i].name
                    setOnClickListener {
                        if (i != bgIdx) {
                            bgIdx = i; refreshSelection(); preview.invalidate()
                        }
                    }
                }
                bgSwatches.add(swatch); row.addView(swatch)
            }
            panel.addView(row)
        }
        if (::panelScroll.isInitialized) {
            panelScroll.post { panelScroll.scrollTo(0, keepScroll) }
        }
    }

    private fun loadPhotos(uris: List<Uri>) {
        if (busy) { toast("انتظر انتهاء التحميل أو الحفظ أولاً."); return }
        busy = true
        val picked = uris.take(6)
        if (uris.size > 6) toast("أخذنا أول 6 صور فقط — هذا حد الكولاج.")
        toast("جارٍ تحميل الصور…")
        executor.execute {
            // Each photo capped at 1200px: plenty for a cell, kind to memory.
            val loaded = picked.mapNotNull { LaqtaPhoto.loadBitmap(this, it, 1200) }
            runOnUiThread {
                busy = false
                if (loaded.size < 2) {
                    loaded.forEach { if (!it.isRecycled) it.recycle() }
                    toast("الكولاج يحتاج صورتين صالحتين على الأقل.")
                    return@runOnUiThread
                }
                val replaced = photos.toList()
                photos.clear()
                photos.addAll(loaded)
                replaced.forEach { if (!it.isRecycled) it.recycle() }
                buildPanel(); updateEmptyState(); preview.invalidate()
            }
        }
    }

    // ---------- layout geometry (shared by preview + export) ----------
    private fun canvasSize(forAspect: Float = aspect): IntArray {
        val longest = 1800
        return if (forAspect >= 1f) {
            intArrayOf(longest, max(1, (longest / forAspect).toInt()))
        } else intArrayOf(max(1, (longest * forAspect).toInt()), longest)
    }

    private var cellsCacheKey = ""
    private var cellsCache: List<RectF> = emptyList()

    /** Cell rects (before gap inset): هندسة PhotoLibrary النقية نفسها،
     *  محفوظة (6.1) فمنزلقا التباعد/الزوايا لا يعيدان حساب الخلايا
     *  وإنشاء مستطيلاتها مع كل إطار سحب. */
    private fun cellRects(
        count: Int, w: Float, h: Float, layout: Int = layoutIdx
    ): List<RectF> {
        val key = "$layout|$count|${w.toInt()}x${h.toInt()}"
        if (key == cellsCacheKey) return cellsCache
        // نسخة محلية تُعاد (6.7): الحفظ يرسم في الخلفية والمعاينة
        // على خيط الواجهة، فإعادة الحقل نفسه قد تُرجع خلايا تخطيط
        // غيّره المستخدم أثناء الحفظ بدل لقطة الحفظ
        val computed = PhotoLibrary.collageCells(layout, count).map { c ->
            RectF(c[0] * w, c[1] * h, c[2] * w, c[3] * h)
        }
        cellsCache = computed
        cellsCacheKey = key
        return computed
    }

    /** رسم خلفية الكولاج: واحد للعينة والمعاينة والحفظ. */
    private fun drawBackground(
        canvas: Canvas, w: Float, h: Float,
        bg: PhotoLibrary.CollageBackground
    ) {
        when (bg.kind) {
            PhotoLibrary.CollageBgKind.SOLID -> canvas.drawColor(bg.colorA)
            PhotoLibrary.CollageBgKind.GRADIENT -> {
                val paint = Paint().apply {
                    shader = LinearGradient(0f, 0f, w, h,
                        bg.colorA, bg.colorB, Shader.TileMode.CLAMP)
                }
                canvas.drawRect(RectF(0f, 0f, w, h), paint)
            }
            PhotoLibrary.CollageBgKind.DOTS -> {
                canvas.drawColor(bg.colorA)
                val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = bg.colorB }
                val step = max(10f, min(w, h) / 9f)
                var y = step / 2f
                var row = 0
                while (y < h) {
                    var x = step / 2f + if (row % 2 == 0) 0f else step / 2f
                    while (x < w) {
                        canvas.drawCircle(x, y, step * 0.16f, paint)
                        x += step
                    }
                    y += step; row++
                }
            }
            PhotoLibrary.CollageBgKind.STRIPES -> {
                canvas.drawColor(bg.colorA)
                val paint = Paint().apply { color = bg.colorB }
                val step = max(12f, min(w, h) / 8f)
                var y = 0f
                while (y < h) {
                    canvas.drawRect(RectF(0f, y, w, y + step / 2f), paint)
                    y += step
                }
            }
            PhotoLibrary.CollageBgKind.CHECKER -> {
                canvas.drawColor(bg.colorA)
                val paint = Paint().apply { color = bg.colorB }
                val step = max(12f, min(w, h) / 8f)
                var row = 0
                var y = 0f
                while (y < h) {
                    var col = 0
                    var x = 0f
                    while (x < w) {
                        if ((row + col) % 2 == 1) {
                            canvas.drawRect(
                                RectF(x, y, min(w, x + step), min(h, y + step)),
                                paint)
                        }
                        x += step; col++
                    }
                    y += step; row++
                }
            }
            PhotoLibrary.CollageBgKind.DIAGONAL -> {
                canvas.drawColor(bg.colorA)
                val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = bg.colorB; style = Paint.Style.STROKE
                    strokeWidth = max(4f, min(w, h) / 36f)
                }
                val step = max(16f, min(w, h) / 7f)
                var x = -h
                while (x < w) {
                    canvas.drawLine(x, h, x + h, 0f, paint)
                    x += step
                }
            }
        }
    }

    private fun drawCollage(
        canvas: Canvas, w: Float, h: Float, items: List<Bitmap> = photos,
        layout: Int = layoutIdx, bg: Int = bgIdx,
        gapF: Float = gapFrac, cornerF: Float = cornerFrac
    ) {
        drawBackground(canvas, w, h, PhotoLibrary.collageBackgrounds[bg])
        if (items.isEmpty()) return
        val gap = gapF * min(w, h)
        val radius = cornerF * min(w, h)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        val rects = cellRects(items.size, w, h, layout)
        items.forEachIndexed { i, bmp ->
            val cell = rects[i]
            val dst = RectF(
                cell.left + gap / 2f, cell.top + gap / 2f,
                cell.right - gap / 2f, cell.bottom - gap / 2f
            )
            if (dst.width() <= 0 || dst.height() <= 0) return@forEachIndexed
            canvas.save()
            val clip = Path().apply {
                addRoundRect(dst, radius, radius, Path.Direction.CW)
            }
            canvas.clipPath(clip)
            LaqtaPhoto.drawCover(canvas, bmp, dst, paint)
            canvas.restore()
        }
    }

    private fun renderExport(
        items: List<Bitmap>, layout: Int, bg: Int,
        gapF: Float, cornerF: Float, forAspect: Float
    ): Bitmap {
        val (w, h) = canvasSize(forAspect)
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        drawCollage(Canvas(out), w.toFloat(), h.toFloat(), items,
            layout, bg, gapF, cornerF)
        return out
    }

    // ---------- save ----------
    private fun showSaveDialog() {
        if (photos.size < 2) { toast("اختر صورتين على الأقل أولاً."); return }
        if (saveDialogOpen || busy) { toast("انتظر انتهاء التحميل أو الحفظ أولاً."); return }
        saveDialogOpen = true
        var format = "jpg"
        var quality = 92
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(4))
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        container.addView(LaqtaPhoto.label(this,
            "يُحفظ الكولاج في " + com.tharunbirla.librecuts.utils.ExportFolders.label(
                    this, com.tharunbirla.librecuts.utils.ExportFolders.KEY_SNAPSHOT, "Pictures/Laqta") + ".", 13f, LaqtaPhoto.MUTED))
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
            .setTitle("حفظ الكولاج")
            .setView(container)
            .setPositiveButton("حفظ") { _, _ -> saveCollage(format, quality) }
            .setNegativeButton("إلغاء", null)
            .setOnDismissListener { saveDialogOpen = false }
            .show()
    }

    private var pendingSave: Pair<String, Int>? = null

    private fun saveCollage(format: String, quality: Int) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.WRITE_EXTERNAL_STORAGE)
            != PackageManager.PERMISSION_GRANTED
        ) {
            pendingSave = format to quality
            requestPermissions(arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE), 78)
            return
        }
        if (busy) { toast("انتظر انتهاء التحميل أو الحفظ أولاً."); return }
        busy = true
        // لقطة كل إعدادات اللوحة لحظة الحفظ (4.9): تغيير التخطيط أو
        // الخلفية أو التباعد أثناء رسم الخلفية لا يغيّر المحفوظ
        val snapshot = photos.toList()
        val layout = layoutIdx; val bg = bgIdx
        val gapF = gapFrac; val cornerF = cornerFrac; val asp = aspect
        toast("جارٍ الحفظ…")
        executor.execute {
            val bmp = renderExport(snapshot, layout, bg, gapF, cornerF, asp)
            val name = LaqtaPhoto.saveToGallery(this, bmp, format, quality, "Laqta-Collage")
            bmp.recycle()
            runOnUiThread {
                busy = false
                if (name != null) toast("حُفظ الكولاج في " + com.tharunbirla.librecuts.utils.ExportFolders.label(
                    this, com.tharunbirla.librecuts.utils.ExportFolders.KEY_SNAPSHOT, "Pictures/Laqta") + " باسم $name")
                else toast("تعذّر الحفظ، حاول مرة أخرى.")
            }
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int, permissions: Array<out String>, grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 78) {
            val pending = pendingSave; pendingSave = null
            if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED && pending != null) {
                saveCollage(pending.first, pending.second)
            } else {
                toast("نحتاج إذن الحفظ على هذا الإصدار من أندرويد لحفظ الكولاج.")
            }
        }
    }

    inner class CollageView : View(this@CollageActivity) {
        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            if (photos.isEmpty() || width == 0 || height == 0) return
            val (cw, ch) = canvasSize()
            val scale = min(width.toFloat() / cw, height.toFloat() / ch)
            val dw = cw * scale; val dh = ch * scale
            canvas.save()
            canvas.translate((width - dw) / 2f, (height - dh) / 2f)
            canvas.scale(scale, scale)
            drawCollage(canvas, cw.toFloat(), ch.toFloat())
            canvas.restore()
        }
    }
}
