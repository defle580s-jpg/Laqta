package com.tharunbirla.librecuts.studio

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PointF
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.net.Uri
import android.os.Build
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.TextureView
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import androidx.media3.exoplayer.ExoPlayer
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sin

/**
 * طبقة التراكب فوق معاينة الفيديو (تحت النص): ملصقات وصور
 * مرسومة/معالجة على البكسلات (قصّ/كروما/قناع/مزج)، GIF
 * متحرك، وفيديو PiP بـTextureView ومشغّل PreviewEngine
 * المتزامن (كروما/قناع بشييدر GL، قصّ بتحويل الملمس).
 * الوضع من OverlayMath.poseAt نفسه في التصدير، ولمسها:
 * تحديد، سحب موضع، قرص حجم/دوران، ومقبض زاوية.
 * حدود معاينة مُعلنة في اللوحة: مزج فيديو PiP وGIF يظهر
 * عادياً في المعاينة ويُطبق في التصدير، وكروما GIF كذلك،
 * وتوقيت GIF عند السحب/الإيقاف تقريبي.
 */
class OverlayPreviewView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : FrameLayout(context, attrs) {

    interface Listener {
        fun onSelectOverlay(id: String?)
        fun onGestureStart(item: OverlayItem)
        fun onGesture(
            item: OverlayItem, dxFrac: Float, dyFrac: Float,
            scaleRatio: Float, rotDeltaDeg: Float
        )
        fun onGestureEnd(item: OverlayItem)
        fun onLockedTouch(item: OverlayItem)
        fun onTapOverlay(item: OverlayItem)
    }

    var listener: Listener? = null
    /** مشغّل PiP من PreviewEngine لكل كتلة فيديو. */
    var playerProvider: ((String) -> ExoPlayer?)? = null

    private var project: StudioProject? = null
    private var timeMs: Long = 0L
    private var playing: Boolean = false
    private var selectedId: String? = null
    private var editing: Boolean = false

    private val density = resources.displayMetrics.density
    private fun dp(v: Float) = v * density
    private var loader = Executors.newFixedThreadPool(2)

    private class Child(
        val view: View,
        var kind: String,
        var signature: String = "",
        var bitmap: Bitmap? = null,
        var loadingSignature: String? = null,
        var pendingItem: OverlayItem? = null,
        var pendingSignature: String? = null,
        var player: ExoPlayer? = null
    )

    private val children = mutableMapOf<String, Child>()
    private var orderKey: String = ""

    /** عرض صورة بمعالجة مزج (شاشة/ضرب/إضافة) عند الرسم. */
    private class BitmapChildView(context: Context) : View(context) {
        var bitmap: Bitmap? = null
            set(value) { field = value; invalidate() }
        var blendMode: String = "normal"
            set(value) { field = value; invalidate() }
        var label: String = ""
        var drawAlpha: Float = 1f
            set(value) { field = value; invalidate() }
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG or
            Paint.FILTER_BITMAP_FLAG)
        private val placeholderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0x553A3A48
            style = Paint.Style.FILL
        }
        private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textAlign = Paint.Align.CENTER
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val bmp = bitmap
            if (bmp == null || bmp.isRecycled) {
                placeholderPaint.alpha =
                    (drawAlpha.coerceIn(0f, 1f) * 0x55).toInt()
                canvas.drawRect(
                    0f, 0f, width.toFloat(), height.toFloat(),
                    placeholderPaint
                )
                textPaint.textSize = minOf(width, height) * 0.16f
                if (label.isNotEmpty() && width > 40) {
                    canvas.drawText(
                        label, width / 2f, height / 2f, textPaint
                    )
                }
                return
            }
            // مزج W3C (API 29+): PorterDuff MULTIPLY/SCREEN
            // بصيغتهما الخام يخطئان مع ألفا جزئية (نتيجة
            // أغمق/أفتح من تركيب التصدير ألفا×مزج+(1-ألفا)×أساس)
            // وألفا العرض نفسها تدخل في paint لا في View.alpha
            // حتى لا تُعزل الطبقة عن خلفيتها بمجموعة شفافية
            paint.alpha = (drawAlpha.coerceIn(0f, 1f) * 255).toInt()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                paint.blendMode = when (blendMode) {
                    "screen" -> android.graphics.BlendMode.SCREEN
                    "multiply" -> android.graphics.BlendMode.MULTIPLY
                    "addition" -> android.graphics.BlendMode.PLUS
                    else -> null
                }
            } else {
                paint.xfermode = when (blendMode) {
                    "screen" -> PorterDuffXfermode(PorterDuff.Mode.SCREEN)
                    "multiply" ->
                        PorterDuffXfermode(PorterDuff.Mode.MULTIPLY)
                    "addition" -> PorterDuffXfermode(PorterDuff.Mode.ADD)
                    else -> null
                }
            }
            canvas.drawBitmap(
                bmp, null,
                RectF(0f, 0f, width.toFloat(), height.toFloat()), paint
            )
            paint.xfermode = null
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                paint.blendMode = null
            }
            paint.alpha = 255
        }
    }

    private val touchView = TouchFrameView(context).also {
        it.layoutParams = LayoutParams(
            LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT
        )
    }

    init {
        addView(touchView)
        // الأطفال يُرسمون فوق الرئيسي/الانتقال وتحت النص:
        // لا قصّ على حدود الحاوية حتى يظهر تراكب خارج الإطار
        // جزئياً كما في التصدير
        clipChildren = false
        clipToPadding = false
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        // إعادة إرفاق بعد فصل: خيط ميت كان يرمي
        // RejectedExecutionException عند أول تحميل صورة
        if (loader.isShutdown) {
            loader = Executors.newFixedThreadPool(2)
            children.values.forEach {
                it.signature = ""
                it.loadingSignature = null
            }
        }
    }

    override fun onDetachedFromWindow() {
        loader.shutdownNow()
        super.onDetachedFromWindow()
    }

    private fun frameRect(): TextMath.FitRect {
        val (ow, oh) = project?.let { ExportCommand.outputSize(it) }
            ?: (16 to 9)
        return TextMath.fitRect(width.toFloat(), height.toFloat(), ow, oh)
    }

    /** وضع عرض كتلة: فعلي، أو شبح تحرير للمحدد خارج زمنه. */
    private fun displayPose(
        item: OverlayItem
    ): Pair<OverlayMath.Pose, Boolean>? {
        OverlayMath.poseAt(item, timeMs)?.let { return it to false }
        if (editing && item.id == selectedId) {
            val clamped = timeMs.coerceIn(
                item.startMs, max(item.startMs, item.endMs - 1)
            )
            val pose = OverlayMath.poseAt(item, clamped)
                ?: OverlayMath.basePoseAt(item, 0L)
            return pose to true
        }
        return null
    }

    /** صندوق عرض كتلة بالبكسل (مركز/عرض/ارتفاع) عند وضعها. */
    private fun displayBox(
        item: OverlayItem, pose: OverlayMath.Pose, rect: TextMath.FitRect
    ): RectF {
        val (ow, oh) = project?.let { ExportCommand.outputSize(it) }
            ?: (16 to 9)
        val (wPx, hPx) = OverlayMath.displaySizePx(item, ow, oh, pose.scale)
        val scaleX = if (ow > 0) rect.width / ow else 1f
        val w = wPx * scaleX
        val h = hPx * scaleX
        val cx = TextMath.fracToPxX(rect, pose.xFrac)
        val cy = TextMath.fracToPxY(rect, pose.yFrac)
        return RectF(cx - w / 2f, cy - h / 2f, cx + w / 2f, cy + h / 2f)
    }

    /**
     * مزامنة الأطفال مع المشروع والزمن. تُستدعى كل نبضة محرك
     * وكل تعديل؛ التحميل/المعالجة الثقيلة في خيوط خلفية.
     */
    fun update(
        project: StudioProject,
        timeMs: Long,
        playing: Boolean,
        selectedId: String?,
        editing: Boolean
    ) {
        // بلا تراكب: لا فرز ولا بناء مفاتيح مع كل نبضة (3.1)
        if (project.overlayItems.isEmpty() && children.isEmpty()) {
            this.project = project
            this.timeMs = timeMs
            return
        }
        this.project = project
        this.timeMs = timeMs
        this.playing = playing
        this.selectedId = selectedId
        this.editing = editing
        val alive = project.overlayItems.map { it.id }.toSet()
        children.keys.filter { it !in alive }.forEach { id ->
            children.remove(id)?.let { removeView(it.view) }
        }
        // ترتيب الأطفال = ترتيب الطبقات، ولمس/إطار فوق الكل
        val key = project.overlayItems.joinToString(",") { it.id }
        if (key != orderKey) {
            orderKey = key
            project.overlayItems.forEach { item ->
                children[item.id]?.view?.bringToFront()
            }
            touchView.bringToFront()
        }
        val rect = frameRect()
        for (item in project.overlayItems) {
            val child = ensureChild(item)
            val display = displayPose(item)
            if (display == null || width == 0) {
                child.view.visibility = View.GONE
                continue
            }
            val (pose, ghost) = display
            val box = displayBox(item, pose, rect)
            var alpha = pose.opacity
            if (editing && item.id == selectedId && alpha < 0.15f) {
                alpha = 0.15f
            }
            if (ghost) alpha *= 0.4f
            child.view.visibility = View.VISIBLE
            if (item.kind == "video" || item.kind == "gif") {
                child.view.alpha = alpha.coerceIn(0f, 1f)
            } else {
                // ملصق/صورة: الألفا في paint الرسم حتى يعمل
                // المزج ضد ما تحتها لا داخل مجموعة معزولة
                child.view.alpha = 1f
                (child.view as? BitmapChildView)?.drawAlpha =
                    alpha.coerceIn(0f, 1f)
            }
            child.view.rotation = pose.rotationDeg
            val params = child.view.layoutParams as LayoutParams
            val newW = max(2, box.width().toInt())
            val newH = max(2, box.height().toInt())
            if (params.width != newW || params.height != newH ||
                params.leftMargin != box.left.toInt() ||
                params.topMargin != box.top.toInt()
            ) {
                params.width = newW
                params.height = newH
                params.leftMargin = box.left.toInt()
                params.topMargin = box.top.toInt()
                child.view.layoutParams = params
            }
            when (item.kind) {
                "video" -> updateVideoChild(item, child, box, ghost)
                "gif" -> updateGifChild(item, child, box, ghost)
                else -> {
                    (child.view as? BitmapChildView)?.let {
                        it.blendMode = item.blendMode
                        it.label = item.name
                        if (it.bitmap !== child.bitmap) {
                            it.bitmap = child.bitmap
                        }
                    }
                    ensureBitmap(item, child)
                }
            }
        }
        touchView.invalidate()
    }

    private fun ensureChild(item: OverlayItem): Child {
        val existing = children[item.id]
        if (existing != null && existing.kind == item.kind) return existing
        if (existing != null) removeView(existing.view)
        val view: View = when (item.kind) {
            "video" -> TextureView(context).apply {
                isOpaque = false
            }
            "gif" -> ImageView(context).apply {
                scaleType = ImageView.ScaleType.MATRIX
            }
            else -> BitmapChildView(context)
        }
        view.layoutParams = LayoutParams(2, 2).apply {
            gravity = android.view.Gravity.TOP or
                android.view.Gravity.LEFT
        }
        // إدراج قبل طبقة اللمس/الإطار دائماً
        addView(view, indexOfChild(touchView))
        val child = Child(view, item.kind ?: "sticker")
        children[item.id] = child
        orderKey = ""
        return child
    }

    private fun updateVideoChild(
        item: OverlayItem, child: Child, box: RectF, ghost: Boolean
    ) {
        val texture = child.view as TextureView
        val player = playerProvider?.invoke(item.id)
        if (player !== child.player) {
            child.player = player
            if (player != null) {
                player.setVideoTextureView(texture)
            }
        }
        // قصّ التراكب بتحويل الملمس: المنطقة المقصوصة تملأ
        // الصندوق المعروض (الشييدر يعالج الكروما/القناع فقط)
        val keptW = (1f - item.cropLeft - item.cropRight)
            .coerceAtLeast(0.05f)
        val keptH = (1f - item.cropTop - item.cropBottom)
            .coerceAtLeast(0.05f)
        val matrix = Matrix()
        matrix.setScale(1f / keptW, 1f / keptH)
        matrix.postTranslate(
            -item.cropLeft * box.width() / keptW,
            -item.cropTop * box.height() / keptH
        )
        texture.setTransform(matrix)
        if (ghost && !playing && player != null) {
            // شبح تحرير خارج الزمن: إطار عند أقرب حافة
            val clamped = timeMs.coerceIn(
                item.startMs, max(item.startMs, item.endMs - 1)
            )
            val expected = item.trimStartMs + (clamped - item.startMs)
            if (abs(player.currentPosition - expected) > 80L &&
                player.playbackState !=
                androidx.media3.common.Player.STATE_IDLE
            ) {
                try { player.seekTo(expected) } catch (e: Exception) { }
            }
        }
    }

    private fun updateGifChild(
        item: OverlayItem, child: Child, box: RectF, ghost: Boolean
    ) {
        val image = child.view as ImageView
        ensureGif(item, child)
        val drawable = image.drawable ?: return
        val iw = drawable.intrinsicWidth
        val ih = drawable.intrinsicHeight
        if (iw > 0 && ih > 0) {
            val keptW = (1f - item.cropLeft - item.cropRight)
                .coerceAtLeast(0.05f)
            val keptH = (1f - item.cropTop - item.cropBottom)
                .coerceAtLeast(0.05f)
            val scaleX = box.width() / (iw * keptW)
            val scaleY = box.height() / (ih * keptH)
            val matrix = Matrix()
            matrix.setScale(scaleX, scaleY)
            matrix.postTranslate(
                -item.cropLeft * iw * scaleX,
                -item.cropTop * ih * scaleY
            )
            image.imageMatrix = matrix
        }
        // قناع مستطيل/دائرة تقريبي بقصّ مخطط (بلا تمويه حافة
        // في معاينة GIF؛ التصدير دقيق) — مُعلن في اللوحة
        applyMaskOutline(image, item)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val animated = drawable as?
                android.graphics.drawable.AnimatedImageDrawable
            if (animated != null) {
                if (playing && !ghost) {
                    if (!animated.isRunning) animated.start()
                } else if (animated.isRunning) {
                    animated.stop()
                }
            }
        }
    }

    private fun applyMaskOutline(view: View, item: OverlayItem) {
        if (item.maskType != "rect" && item.maskType != "circle") {
            view.clipToOutline = false
            return
        }
        val size = item.maskSize
        val circle = item.maskType == "circle"
        view.outlineProvider = object : android.view.ViewOutlineProvider() {
            override fun getOutline(
                v: View, outline: android.graphics.Outline
            ) {
                val w = v.width
                val h = v.height
                val insetX = (w * (1f - size) / 2f).toInt()
                val insetY = (h * (1f - size) / 2f).toInt()
                if (circle) {
                    outline.setOval(insetX, insetY, w - insetX, h - insetY)
                } else {
                    outline.setRect(insetX, insetY, w - insetX, h - insetY)
                }
            }
        }
        view.clipToOutline = true
        view.invalidateOutline()
    }

    /** تحميل/معالجة صورة ملصق أو صورة جهاز في الخلفية. */
    private fun ensureBitmap(item: OverlayItem, child: Child) {
        // ملصق Lottie: الإطار الحالي من زمن الكتلة (دورة مكررة)
        val lottieFrame = if (item.kind == "lottie") {
            val dur = LottieCatalog.durationMs(context, item.stickerId)
            if (dur > 0) {
                val local = (timeMs - item.startMs)
                    .coerceAtLeast(0L) % dur
                (local * 15 / dur).toInt()
            } else 0
        } else -1
        val signature = StickerRenderer.processSignature(item) +
            "|lf$lottieFrame"
        if (child.signature == signature && child.bitmap != null) return
        if (child.loadingSignature == signature) return
        if (child.loadingSignature != null) {
            // معالجة جارية: احتفظ بأحدث طلب فقط. سحب منزلق
            // كروما/قناع كان يراكم عشرات المعالجات الكاملة
            // في الطابور فتتأخر المعاينة ثواني عن المنزلق
            child.pendingItem = item.copy(keyframes = mutableListOf())
            child.pendingSignature = signature
            return
        }
        startBitmapLoad(item, child, signature)
    }

    private fun startBitmapLoad(
        item: OverlayItem, child: Child, signature: String
    ) {
        child.loadingSignature = signature
        val snapshot = item.copy(keyframes = mutableListOf())
        try {
            loader.execute {
                val bmp = try {
                    val source = if (snapshot.kind == "lottie") {
                        val dur = LottieCatalog.durationMs(
                            context, snapshot.stickerId)
                        val frame = signature.substringAfterLast("|lf")
                            .toIntOrNull() ?: 0
                        val progress = if (dur > 0) {
                            (frame / 15f * 1000f / dur)
                                .coerceIn(0f, 1f)
                        } else 0f
                        LottieCatalog.renderFrame(
                            context, snapshot.stickerId, progress, 384)
                    } else if (snapshot.kind == "sticker") {
                        val aspect = OverlayMath.sourceAspect(snapshot)
                        val w = 512
                        val h = max(16, (w / aspect).toInt()
                            .coerceAtMost(1024))
                        StickerRenderer.renderBitmap(snapshot, w, h)
                    } else {
                        MediaProbe.imageBitmapSampled(
                            context, Uri.parse(snapshot.uri), 1024
                        )
                    }
                    source?.let {
                        StickerRenderer.processForPreview(it, snapshot)
                    }
                } catch (e: Exception) {
                    null
                }
                post {
                    if (children[item.id] !== child) return@post
                    if (child.loadingSignature == signature) {
                        child.loadingSignature = null
                        child.signature = signature
                        child.bitmap = bmp
                        (child.view as? BitmapChildView)?.bitmap = bmp
                    }
                    val pending = child.pendingItem
                    val pendingSig = child.pendingSignature
                    child.pendingItem = null
                    child.pendingSignature = null
                    if (pending != null && pendingSig != null &&
                        pendingSig != child.signature
                    ) {
                        startBitmapLoad(pending, child, pendingSig)
                    }
                }
            }
        } catch (e: Exception) {
            // خيط مغلق أثناء فصل النافذة: لا انهيار
            child.loadingSignature = null
        }
    }

    /** تحميل GIF متحركاً (API 28+) أو إطاراً ثابتاً قبلها. */
    private fun ensureGif(item: OverlayItem, child: Child) {
        val signature = "gif|" + item.uri
        if (child.signature == signature) return
        if (child.loadingSignature == signature) return
        child.loadingSignature = signature
        val uri = item.uri
        try {
        loader.execute {
            var drawable: android.graphics.drawable.Drawable? = null
            var bmp: Bitmap? = null
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    val source = android.graphics.ImageDecoder
                        .createSource(context.contentResolver, Uri.parse(uri))
                    drawable = android.graphics.ImageDecoder
                        .decodeDrawable(source) { decoder, info, _ ->
                            // عيّنة تخفض أكبر بعد لـ1024: GIF ضخم
                            // بعينة 2 ثابتة كان إطارات ذاكرة هائلة
                            var sample = 1
                            var maxDim = maxOf(
                                info.size.width, info.size.height
                            )
                            while (maxDim > 1024) {
                                sample *= 2
                                maxDim /= 2
                            }
                            decoder.setTargetSampleSize(sample)
                        }
                    (drawable as?
                        android.graphics.drawable.AnimatedImageDrawable)
                        ?.repeatCount =
                        android.graphics.drawable.AnimatedImageDrawable
                            .REPEAT_INFINITE
                } else {
                    bmp = MediaProbe.imageBitmapSampled(
                        context, Uri.parse(uri), 1024
                    )
                }
            } catch (e: Exception) {
                bmp = try {
                    MediaProbe.imageBitmapSampled(
                        context, Uri.parse(uri), 1024
                    )
                } catch (ignored: Exception) {
                    null
                }
            }
            post {
                if (children[item.id] === child &&
                    child.loadingSignature == signature
                ) {
                    child.loadingSignature = null
                    child.signature = signature
                    val image = child.view as? ImageView ?: return@post
                    if (drawable != null) {
                        image.setImageDrawable(drawable)
                    } else if (bmp != null) {
                        image.setImageBitmap(bmp)
                    } else {
                        // GIF تالف: صندوق مرئي بدل فراغ صامت
                        image.setImageDrawable(null)
                        image.setBackgroundColor(0x553A3A48)
                        image.contentDescription = "صورة متحركة تالفة"
                    }
                }
            }
        }
        } catch (e: Exception) {
            child.loadingSignature = null
        }
    }

    /** هل يقع لمس على كتلة تراكب/مقبضها؟ (لتمرير لمس النص). */
    fun hitTestOverlay(x: Float, y: Float): Boolean =
        hitItem(x, y) != null || hitHandle(x, y)

    private fun hitItem(x: Float, y: Float): OverlayItem? {
        val p = project ?: return null
        val rect = frameRect()
        for (item in p.overlayItems.asReversed()) {
            val (pose, _) = displayPose(item) ?: continue
            val box = displayBox(item, pose, rect)
            val cx = box.centerX()
            val cy = box.centerY()
            val rad = Math.toRadians(-pose.rotationDeg.toDouble())
            val dx = x - cx
            val dy = y - cy
            val lx = dx * cos(rad).toFloat() - dy * sin(rad).toFloat()
            val ly = dx * sin(rad).toFloat() + dy * cos(rad).toFloat()
            val pad = dp(12f)
            if (abs(lx) <= box.width() / 2f + pad &&
                abs(ly) <= box.height() / 2f + pad
            ) return item
        }
        return null
    }

    private fun corners(
        item: OverlayItem, pose: OverlayMath.Pose, rect: TextMath.FitRect
    ): List<PointF> {
        val box = displayBox(item, pose, rect)
        val hw = box.width() / 2f + dp(4f)
        val hh = box.height() / 2f + dp(4f)
        val cx = box.centerX()
        val cy = box.centerY()
        val rad = Math.toRadians(pose.rotationDeg.toDouble())
        val c = cos(rad).toFloat()
        val s = sin(rad).toFloat()
        return listOf(-hw to -hh, hw to -hh, hw to hh, -hw to hh)
            .map { (dx, dy) ->
                PointF(cx + dx * c - dy * s, cy + dx * s + dy * c)
            }
    }

    private fun hitHandle(x: Float, y: Float): Boolean {
        val p = project ?: return false
        val item = p.overlayById(selectedId) ?: return false
        if (!editing) return false
        val (pose, _) = displayPose(item) ?: return false
        return corners(item, pose, frameRect())
            .any { hypot(x - it.x, y - it.y) < dp(26f) }
    }

    private enum class Mode { NONE, MOVE, HANDLE, PINCH }

    /** طبقة اللمس وإطار التحديد فوق أطفال التراكب. */
    private inner class TouchFrameView(context: Context) : View(context) {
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
            if (!editing) return
            val item = p.overlayById(selectedId) ?: return
            val (pose, ghost) = displayPose(item) ?: return
            val rect = frameRect()
            val pts = corners(item, pose, rect)
            framePaint.pathEffect = if (pose.opacity <= 0.001f || ghost) {
                DashPathEffect(floatArrayOf(dp(7f), dp(5f)), 0f)
            } else null
            framePaint.color = if (pose.opacity <= 0.001f) {
                StudioUi.DANGER
            } else StudioUi.ORANGE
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
                ghost -> "خارج زمن التراكب"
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

        private var mode = Mode.NONE
        private var activeItem: OverlayItem? = null
        private var tappedItem: OverlayItem? = null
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

        override fun onTouchEvent(event: MotionEvent): Boolean {
            val p = project ?: return false
            if (p.overlayItems.isEmpty()) return false
            val rect = frameRect()
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    val selected = p.overlayById(selectedId)
                    when {
                        selected != null && hitHandle(event.x, event.y) -> {
                            parent?.requestDisallowInterceptTouchEvent(true)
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
                                startDist = max(
                                    1f,
                                    hypot(
                                        event.x - startCenter.x,
                                        event.y - startCenter.y
                                    )
                                )
                                startAngle = angleDeg(
                                    event.x - startCenter.x,
                                    event.y - startCenter.y
                                )
                            }
                            downX = event.x; downY = event.y
                            moved = false; gestureStarted = false
                            tappedItem = null
                            return true
                        }
                        else -> {
                            val hit = hitItem(event.x, event.y)
                                ?: return false
                            parent?.requestDisallowInterceptTouchEvent(true)
                            downX = event.x; downY = event.y
                            moved = false; gestureStarted = false
                            tappedItem = hit
                            if (hit.id != selectedId) {
                                listener?.onSelectOverlay(hit.id)
                            }
                            if (hit.locked) {
                                listener?.onLockedTouch(hit)
                                mode = Mode.NONE
                                activeItem = null
                            } else {
                                mode = Mode.MOVE
                                activeItem = hit
                            }
                            return true
                        }
                    }
                }
                MotionEvent.ACTION_POINTER_DOWN -> {
                    val item = activeItem ?: p.overlayById(selectedId)
                    if (item != null && !item.locked &&
                        event.pointerCount >= 2
                    ) {
                        if (gestureStarted) {
                            listener?.onGestureEnd(item)
                            gestureStarted = false
                        }
                        if (item.id != selectedId) {
                            listener?.onSelectOverlay(item.id)
                        }
                        mode = Mode.PINCH
                        activeItem = item
                        val x0 = event.getX(0); val y0 = event.getY(0)
                        val x1 = event.getX(1); val y1 = event.getY(1)
                        pinchStartDist = max(1f, hypot(x1 - x0, y1 - y0))
                        pinchStartAngle = angleDeg(x1 - x0, y1 - y0)
                        pinchStartCenter = PointF(
                            (x0 + x1) / 2f, (y0 + y1) / 2f
                        )
                        moved = true
                        ensureGestureStarted(item)
                    }
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    val item = activeItem ?: return true
                    if (!moved &&
                        hypot(event.x - downX, event.y - downY) > dp(5f)
                    ) moved = true
                    if (!moved && mode != Mode.PINCH) return true
                    ensureGestureStarted(item)
                    when (mode) {
                        Mode.MOVE -> listener?.onGesture(
                            item,
                            (event.x - downX) / max(1f, rect.width),
                            (event.y - downY) / max(1f, rect.height),
                            1f, 0f
                        )
                        Mode.HANDLE -> {
                            val dist = max(
                                1f,
                                hypot(
                                    event.x - startCenter.x,
                                    event.y - startCenter.y
                                )
                            )
                            val angle = angleDeg(
                                event.x - startCenter.x,
                                event.y - startCenter.y
                            )
                            listener?.onGesture(
                                item, 0f, 0f,
                                (dist / startDist).coerceIn(0.1f, 6f),
                                angleDelta(angle, startAngle)
                            )
                        }
                        Mode.PINCH -> {
                            if (event.pointerCount >= 2) {
                                val x0 = event.getX(0)
                                val y0 = event.getY(0)
                                val x1 = event.getX(1)
                                val y1 = event.getY(1)
                                val dist = max(1f, hypot(x1 - x0, y1 - y0))
                                val angle = angleDeg(x1 - x0, y1 - y0)
                                val center = PointF(
                                    (x0 + x1) / 2f, (y0 + y1) / 2f
                                )
                                listener?.onGesture(
                                    item,
                                    (center.x - pinchStartCenter.x) /
                                        max(1f, rect.width),
                                    (center.y - pinchStartCenter.y) /
                                        max(1f, rect.height),
                                    (dist / pinchStartDist)
                                        .coerceIn(0.1f, 6f),
                                    angleDelta(angle, pinchStartAngle)
                                )
                            }
                        }
                        Mode.NONE -> { }
                    }
                    return true
                }
                MotionEvent.ACTION_POINTER_UP -> {
                    finishGesture()
                    return true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (!moved &&
                        event.actionMasked == MotionEvent.ACTION_UP
                    ) {
                        val tapped = tappedItem
                        if (tapped != null && !tapped.locked) {
                            listener?.onTapOverlay(tapped)
                        }
                    }
                    tappedItem = null
                    finishGesture()
                    return true
                }
            }
            return true
        }

        private fun ensureGestureStarted(item: OverlayItem) {
            if (!gestureStarted) {
                gestureStarted = true
                listener?.onGestureStart(item)
            }
        }

        private fun finishGesture() {
            val item = activeItem
            if (gestureStarted && item != null) {
                listener?.onGestureEnd(item)
            }
            gestureStarted = false
            mode = Mode.NONE
            activeItem = null
            moved = false
        }

        private fun angleDeg(dx: Float, dy: Float): Float =
            Math.toDegrees(atan2(dy.toDouble(), dx.toDouble())).toFloat()

        private fun angleDelta(angle: Float, start: Float): Float {
            var d = angle - start
            while (d > 180f) d -= 360f
            while (d < -180f) d += 360f
            return d
        }
    }
}
