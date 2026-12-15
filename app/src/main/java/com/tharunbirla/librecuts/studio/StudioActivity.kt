package com.tharunbirla.librecuts.studio

import android.Manifest
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.media3.ui.PlayerView
import com.antonkarpenko.ffmpegkit.FFmpegKit
import com.antonkarpenko.ffmpegkit.FFmpegKitConfig
import com.antonkarpenko.ffmpegkit.ReturnCode
import com.tharunbirla.librecuts.MusicInsertSheet
import com.tharunbirla.librecuts.MusicLibraryStore
import com.tharunbirla.librecuts.MusicPick
import com.tharunbirla.librecuts.R
import com.tharunbirla.librecuts.utils.AudioAnalyzer
import com.tharunbirla.librecuts.utils.applyFullscreenEditorSetting
import com.tharunbirla.librecuts.utils.AudioWaveformExtractor
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * استديو فيديو لقطة الجديد (1.4 موسيقى، 1.5 نص، 1.6 قص ومقاطع،
 * 1.7 فلاتر، 1.8 انتقالات، 1.9 ملصقات وتراكب PiP، 2.0 تصدير،
 * 2.1 حجم الصورة والإطار والخلفية والقص والتدوير، 2.2 ترجمة
 * وتعليق صوتي، 2.3 مؤثرات وحركة كاميرا وكي فريم مقطع).
 * معاينة فوقها طبقة تراكب لمسية ثم طبقة نص، نقل واضح فيه كي
 * فريم، خط زمني بمسارات ومقاطع رئيسية متعددة وعلامات انتقال
 * بينها، شريط سياقي عائم، وشريط أدوات سفلي.
 */
class StudioActivity :
    AppCompatActivity(), MusicPanel.Host, TextPanel.Host, ClipPanel.Host,
    ColorPanel.Host, TransitionPanel.Host, OverlayPanel.Host,
    FramePanel.Host, SubtitlePanel.Host, MotionPanel.Host,
    EnhancePanel.Host {

    companion object {
        const val EXTRA_VIDEO_URI = "VIDEO_URI"
        const val EXTRA_VIDEO_URIS = "VIDEO_URIS"
        const val EXTRA_DRAFT_ID = "DRAFT_ID"
        const val EXTRA_OPEN_DRAFTS = "OPEN_DRAFTS"
        const val EXTRA_OPEN_TEMPLATES = "OPEN_TEMPLATES"
        private const val REQ_RECORD = 914
        // حارس على مستوى العملية: إلغاء تصدير ما زال يفرّغ
        // عمله خلفياً يمنع تصديراً ثانياً متزامناً من نشاط جديد
        @Volatile private var exportRunning = false
    }

    private lateinit var project: StudioProject
    private lateinit var engine: PreviewEngine
    private lateinit var timeline: TimelineView
    private lateinit var gutter: LinearLayout
    private lateinit var contextualScroll: android.widget.HorizontalScrollView
    private lateinit var contextualBar: LinearLayout
    private lateinit var panelContainer: FrameLayout
    private lateinit var bottomBar: View
    private lateinit var timeLabel: TextView
    private lateinit var playButton: ImageView
    private lateinit var loopButton: ImageView
    private lateinit var muteButton: ImageView
    private lateinit var titleView: TextView
    private lateinit var previewImage: ImageView
    // خلفية وضع صورة 2.3: مستطيل الإطار بلون خلفية الوضع
    // (أبيض/لون إطار) وخارجه أسود، تحت الصورة المتحولة
    private lateinit var poseBgView: View
    private var poseBgKey: String? = null
    private lateinit var mainPlayerView: PlayerView
    private lateinit var transitionPlayerView: PlayerView
    private lateinit var transitionImage: ImageView
    private lateinit var transitionShade: View
    private lateinit var emptyPreview: LinearLayout
    private lateinit var musicPanel: MusicPanel
    private lateinit var textPanel: TextPanel
    private lateinit var clipPanel: ClipPanel
    private lateinit var colorPanel: ColorPanel
    private lateinit var framePanel: FramePanel
    private lateinit var motionPanel: MotionPanel
    private lateinit var enhancePanel: EnhancePanel
    private lateinit var transitionPanel: TransitionPanel
    private lateinit var overlayPanel: OverlayPanel
    private lateinit var textOverlay: TextOverlayView
    private lateinit var overlayPreview: OverlayPreviewView
    private lateinit var subtitlePanel: SubtitlePanel
    private lateinit var subtitlePreview: SubtitlePreviewView
    private lateinit var voiceRecordPanel: VoiceRecordPanel

    private var selectedKind = "none"
    private var selectedId: String? = null
    private var panelMode: String? = null // audio | original | text | clip | color | frame | motion | enhance | transition | overlay | overlayAdd | subtitle | record
    private var panelItemId: String? = null
    private var replaceTargetId: String? = null
    private var pendingAddAfterId: String? = null // null = في النهاية
    private var pendingReplaceClipId: String? = null
    private var clipDragDirty = false
    private var shownImageUri: String? = null
    // معاينة صورة ملوّنة (1.7): الأصل المحمّل وتوقيع اللون المعروض
    private var shownImageBitmap: android.graphics.Bitmap? = null
    private var shownImageGradeSig: String? = null
    private var pendingImageGradeSig: String? = null
    private var imageGradeGeneration = 0
    private var imageGradeRunnable: Runnable? = null
    private val imageGradeLock = Any()
    // صورة الواردة في الانتقال: أصل محمّل مسبقاً ونسخة ملوّنة
    private var shownTransitionUri: String? = null
    private var shownTransitionBitmap: android.graphics.Bitmap? = null
    private var shownTransitionSig: String? = null
    // لوحة مؤطرة مخبوزة الأساس (لون+إطار بلا زمن مؤثر):
    // مؤثر صورة متحرك يعيد الخبز كل 100ms وكان يعيد حساب
    // اللون والإطار كاملين مع كل نبضة زمنية
    private var framedImageKey: String? = null
    private var framedImageBitmap: android.graphics.Bitmap? = null
    private var framedTransitionKey: String? = null
    private var framedTransitionBitmap: android.graphics.Bitmap? = null
    private var pendingTransitionSig: String? = null
    private var transitionImageGeneration = 0
    private var previewUntilMs = 0L
    private var lastSeekAt = 0L
    private var pendingSeekMs = -1L
    private var seekFlushScheduled = false
    // 7.2.3: بحث مخنوق قابل إلغاء فعلياً (مرجع Runnable)
    // وقصّ يتبع حافته ببحث مخنوق مع ذيل أخير
    private val seekFlushRunnable = Runnable {
        seekFlushScheduled = false
        val target = pendingSeekMs
        if (target >= 0L) {
            pendingSeekMs = -1L
            lastSeekAt = System.currentTimeMillis()
            engine.seekTo(target)
        }
    }
    private var pendingTrimSeekMs = -1L
    private var lastTrimSeekAt = 0L
    private var trimSeekScheduled = false
    private val trimSeekRunnable = Runnable {
        trimSeekScheduled = false
        val target = pendingTrimSeekMs
        if (target >= 0L) {
            pendingTrimSeekMs = -1L
            lastTrimSeekAt = System.currentTimeMillis()
            engine.seekTo(target)
        }
    }

    /** إلغاء أي بحث مخنوق معلّق (scrub/قص) فوراً. */
    private fun cancelPendingSeeks() {
        pendingSeekMs = -1L
        seekFlushScheduled = false
        handler.removeCallbacks(seekFlushRunnable)
        pendingTrimSeekMs = -1L
        trimSeekScheduled = false
        handler.removeCallbacks(trimSeekRunnable)
    }

    /**
     * بحث مباشر (7.2.3): يلغي البحث المخنوق المعلّق حتى
     * لا يصل بعده فيعيد رأس التشغيل لموضع سحب قديم.
     */
    private fun directSeek(ms: Long) {
        cancelPendingSeeks()
        engine.seekTo(ms)
    }

    /**
     * قصّ يتبع الحافة (7.2.3): بحث مخنوق 90ms لزمن حافة
     * القص أثناء السحب مع ذيل أخير، فيرى المستخدم إطار
     * الحافة وهو يقصّ بدل إطار بعيد عنها.
     */
    private fun scheduleTrimSeek(edgeMs: Long) {
        val target = edgeMs.coerceIn(
            0L, maxOf(0L, project.durationMs)
        )
        val now = System.currentTimeMillis()
        pendingTrimSeekMs = target
        if (now - lastTrimSeekAt >= 90L) {
            handler.removeCallbacks(trimSeekRunnable)
            trimSeekScheduled = false
            pendingTrimSeekMs = -1L
            lastTrimSeekAt = now
            engine.seekTo(target)
        } else if (!trimSeekScheduled) {
            trimSeekScheduled = true
            handler.postDelayed(
                trimSeekRunnable, 90L - (now - lastTrimSeekAt)
            )
        }
    }
    private var lastDragAudioSyncAt = 0L
    private var transitionFrameLoopRunning = false
    // ذاكرات وضع الانتقال (5.9): يُطبَّق كل 16ms أثناء
    // النافذة فلا مستطيل إطار/لون حجاب/أثر تمويه جديد
    // مع كل إطار إن لم يتغير فعلاً
    private var poseRectKey: Long = -1L
    private var poseRect: TextMath.FitRect? = null
    private val poseClipRect = android.graphics.Rect()
    private val shadeClipRect = android.graphics.Rect()
    private var shadeColorCache: Int = 0
    private var blurRadiusCache: Int = -1
    private var blurEffectCache:
        android.graphics.RenderEffect? = null

    private fun poseFrameRect(view: View): TextMath.FitRect {
        val (ow, oh) = FrameMath.outputSize(project)
        val key = (view.width.toLong() shl 48) or
            (view.height.toLong() shl 32) or
            (ow.toLong() shl 16) or oh.toLong()
        val cached = poseRect
        if (cached != null && poseRectKey == key) return cached
        val rect = TextMath.fitRect(
            view.width.toFloat(), view.height.toFloat(), ow, oh
        )
        poseRectKey = key
        poseRect = rect
        return rect
    }
    private val transitionOutlineProvider =
        object : android.view.ViewOutlineProvider() {
            var circleFrac: Float? = null
            // شكل قصّ الواردة (3.5): نفس هندسة قناع geq في التصدير
            var shapeKind: String? = null
            var shapeFrac: Float = 0f
            // مستطيل إطار الإخراج داخل منطقة المعاينة (2.1):
            // الشكل على الإطار لا على المنطقة كلها
            var frameRect: TextMath.FitRect? = null
            override fun getOutline(
                view: View, outline: android.graphics.Outline
            ) {
                val rect = frameRect
                val rw = rect?.width ?: view.width.toFloat()
                val rh = rect?.height ?: view.height.toFloat()
                val left = rect?.left ?: 0f
                val top = rect?.top ?: 0f
                if (view.width == 0 || view.height == 0 || rw <= 0f) {
                    outline.setRect(0, 0, view.width, view.height)
                    return
                }
                val kind = shapeKind
                if (kind != null) {
                    val f = shapeFrac.coerceIn(0f, 1f)
                    val cx = left + rw / 2f
                    val cy = top + rh / 2f
                    when (kind) {
                        "ellipse" -> {
                            val a = f * rw / 1.4142135f
                            val b = f * rh / 1.4142135f
                            outline.setOval(
                                (cx - a).toInt(), (cy - b).toInt(),
                                (cx + a).toInt(), (cy + b).toInt()
                            )
                        }
                        "circle_tl", "circle_br",
                        "circle_tr", "circle_bl" -> {
                            val ccx = if (kind == "circle_tl" ||
                                kind == "circle_bl"
                            ) left else left + rw
                            val ccy = if (kind == "circle_tl" ||
                                kind == "circle_tr"
                            ) top else top + rh
                            val r = f * kotlin.math.hypot(
                                rw.toDouble(), rh.toDouble()
                            ).toFloat()
                            outline.setOval(
                                (ccx - r).toInt(), (ccy - r).toInt(),
                                (ccx + r).toInt(), (ccy + r).toInt()
                            )
                        }
                        "circle_left", "circle_right" -> {
                            val r = f * kotlin.math.hypot(
                                (rw / 2f).toDouble(),
                                rh.toDouble()
                            ).toFloat()
                            val ccx = if (kind == "circle_left") {
                                left
                            } else left + rw
                            outline.setOval(
                                (ccx - r).toInt(),
                                (cy - r).toInt(),
                                (ccx + r).toInt(),
                                (cy + r).toInt()
                            )
                        }
                        "circle_bottom", "circle_top" -> {
                            // من منتصف الأسفل/الأعلى، ونصف
                            // القطر عند النهاية بعد أبعد زاوية
                            // مقابلة بالضبط كقناع التصدير
                            val r = f * kotlin.math.hypot(
                                (rw / 2f).toDouble(),
                                rh.toDouble()
                            ).toFloat()
                            val ccy = if (kind == "circle_top") {
                                top
                            } else top + rh
                            outline.setOval(
                                (cx - r).toInt(),
                                (ccy - r).toInt(),
                                (cx + r).toInt(),
                                (ccy + r).toInt()
                            )
                        }
                        else -> {
                            // diamond | diag_wipe | triangle |
                            // hexagon | diag_wipe_rev | pentagon |
                            // diag_curtain: مضلع محدب
                            // بنفس هندسة قناع geq في التصدير
                            val path = android.graphics.Path()
                            if (kind == "triangle") {
                                // |dx|/(W/2)+(H-Y)/H <= 2f
                                val baseHalf = minOf(
                                    rw / 2f, f * rw
                                )
                                val apexY = top + rh -
                                    2f * f * rh
                                if (f <= 0.5f) {
                                    path.moveTo(cx, apexY)
                                    path.lineTo(
                                        cx + baseHalf, top + rh
                                    )
                                    path.lineTo(
                                        cx - baseHalf, top + rh
                                    )
                                } else {
                                    // تقاطع المثلث (قمته فوق
                                    // الإطار) مع الإطار: شبه
                                    // منحرف علوي + كامل الأسفل
                                    val topHalf =
                                        (f - 0.5f) * rw
                                    val sideY = top + rh -
                                        (2f * f - 1f) * rh
                                    path.moveTo(cx - topHalf, top)
                                    path.lineTo(cx + topHalf, top)
                                    path.lineTo(left + rw, sideY)
                                    path.lineTo(left + rw, top + rh)
                                    path.lineTo(left, top + rh)
                                    path.lineTo(left, sideY)
                                }
                            } else if (kind == "hexagon") {
                                // 5.3: الرؤوس كانت بزاوية/حجم
                                // لا يطابقان قناع التصدير ولا
                                // تغطي الزوايا عند النهاية.
                                // الآن رؤوس بزوايا 30+60k ونصف
                                // قطر 1.577f (حدّ قناع 1.366f)
                                for (k in 0 until 6) {
                                    val ang = Math.PI / 6.0 +
                                        Math.PI / 3.0 * k
                                    val vx = cx + (1.57735f * f *
                                        rw / 2f *
                                        kotlin.math.cos(ang)).toFloat()
                                    val vy = cy + (1.57735f * f *
                                        rh / 2f *
                                        kotlin.math.sin(ang)).toFloat()
                                    if (k == 0) path.moveTo(vx, vy)
                                    else path.lineTo(vx, vy)
                                }
                            } else if (kind == "pentagon") {
                                // خماسي قمته لأعلى بنصف قطر
                                // 1.7265f: حدّ قناع التصدير
                                // 1.3968f يغطي الزوايا عند 1
                                for (k in 0 until 5) {
                                    val ang = -Math.PI / 2.0 +
                                        2.0 * Math.PI / 5.0 * k
                                    val vx = cx + (1.7265f * f *
                                        rw / 2f *
                                        kotlin.math.cos(ang)).toFloat()
                                    val vy = cy + (1.7265f * f *
                                        rh / 2f *
                                        kotlin.math.sin(ang)).toFloat()
                                    if (k == 0) path.moveTo(vx, vy)
                                    else path.lineTo(vx, vy)
                                }
                            } else if (kind == "octagon") {
                                // رؤوس بزوايا 22.5+45k ونصف
                                // قطر 1.531f (حدّ قناع 1.4142f
                                // يغطي الزوايا عند النهاية)
                                for (k in 0 until 8) {
                                    val ang = Math.PI / 8.0 +
                                        Math.PI / 4.0 * k
                                    val vx = cx + (1.531f * f *
                                        rw / 2f *
                                        kotlin.math.cos(ang)).toFloat()
                                    val vy = cy + (1.531f * f *
                                        rh / 2f *
                                        kotlin.math.sin(ang)).toFloat()
                                    if (k == 0) path.moveTo(vx, vy)
                                    else path.lineTo(vx, vy)
                                }
                            } else if (kind == "triangle_down") {
                                // |dx| + Y/H <= 2f: مرآة المثلث
                                val baseHalf = minOf(
                                    rw / 2f, f * rw
                                )
                                val apexY = top + 2f * f * rh
                                if (f <= 0.5f) {
                                    path.moveTo(cx, apexY)
                                    path.lineTo(
                                        cx + baseHalf, top
                                    )
                                    path.lineTo(
                                        cx - baseHalf, top
                                    )
                                } else {
                                    val botHalf =
                                        (f - 0.5f) * rw
                                    val sideY = top +
                                        (2f * f - 1f) * rh
                                    path.moveTo(
                                        cx - botHalf, top + rh
                                    )
                                    path.lineTo(
                                        cx + botHalf, top + rh
                                    )
                                    path.lineTo(
                                        left + rw, sideY
                                    )
                                    path.lineTo(left + rw, top)
                                    path.lineTo(left, top)
                                    path.lineTo(left, sideY)
                                }
                            } else if (kind ==
                                "diag_curtain_rev"
                            ) {
                                // شريط |y-x| <= f: سداسي رؤوسه
                                // على الحواف، وعند f=1 الإطار
                                path.moveTo(left, top)
                                path.lineTo(left + f * rw, top)
                                path.lineTo(
                                    left + rw, top + (1f - f) * rh
                                )
                                path.lineTo(left + rw, top + rh)
                                path.lineTo(
                                    left + (1f - f) * rw, top + rh
                                )
                                path.lineTo(left, top + f * rh)
                            } else if (kind == "diag_curtain") {
                                // شريط |x+y-1| <= f داخل الإطار:
                                // سداسي رؤوسه على الحواف، وعند
                                // f=1 هو الإطار كاملاً
                                path.moveTo(
                                    left + (1f - f) * rw, top
                                )
                                path.lineTo(left + rw, top)
                                path.lineTo(
                                    left + rw, top + f * rh
                                )
                                path.lineTo(
                                    left + f * rw, top + rh
                                )
                                path.lineTo(left, top + rh)
                                path.lineTo(
                                    left, top + (1f - f) * rh
                                )
                            } else if (kind == "diag_wipe_rev") {
                                if (f <= 0.5f) {
                                    path.moveTo(left + rw, top)
                                    path.lineTo(
                                        left + rw - 2f * f * rw, top
                                    )
                                    path.lineTo(
                                        left + rw, top + 2f * f * rh
                                    )
                                } else {
                                    val k = 2f * f - 1f
                                    path.moveTo(left, top)
                                    path.lineTo(left + rw, top)
                                    path.lineTo(left + rw, top + rh)
                                    path.lineTo(
                                        left + rw - k * rw, top + rh
                                    )
                                    path.lineTo(left, top + k * rh)
                                }
                            } else if (kind == "diamond") {
                                path.moveTo(cx, cy - f * rh)
                                path.lineTo(cx + f * rw, cy)
                                path.lineTo(cx, cy + f * rh)
                                path.lineTo(cx - f * rw, cy)
                            } else if (f <= 0.5f) {
                                path.moveTo(left, top)
                                path.lineTo(left + 2f * f * rw, top)
                                path.lineTo(left, top + 2f * f * rh)
                            } else {
                                val k = 2f * f - 1f
                                path.moveTo(left, top)
                                path.lineTo(left + rw, top)
                                path.lineTo(left + rw, top + k * rh)
                                path.lineTo(left + k * rw, top + rh)
                                path.lineTo(left, top + rh)
                            }
                            path.close()
                            if (Build.VERSION.SDK_INT >=
                                Build.VERSION_CODES.R
                            ) {
                                outline.setPath(path)
                            } else {
                                @Suppress("DEPRECATION")
                                outline.setConvexPath(path)
                            }
                        }
                    }
                    return
                }
                val frac = circleFrac
                if (frac == null) {
                    outline.setRect(0, 0, view.width, view.height)
                } else {
                    val r = frac * kotlin.math.hypot(
                        rw.toDouble(), rh.toDouble()
                    ).toFloat() / 2f
                    val cx = left + rw / 2f
                    val cy = top + rh / 2f
                    outline.setOval(
                        (cx - r).toInt(), (cy - r).toInt(),
                        (cx + r).toInt(), (cy + r).toInt()
                    )
                }
            }
        }
    private var pendingRecord = false
    private var pendingRecordAtMs = 0L
    private var pendingReRecordId: String? = null
    private var lastGutterRows = -1
    private var activeExporter: ExportEngine? = null
    // مسودة حالية قيد الحذف (CodeRabbit ج2): تُعلَّم على الرئيسي
    // قبل بدء الحذف فيكتم saveDraftNow حفظ دورة الحياة عنها
    // حتى يُركَّب مشروع بديل، فلا يُحييها onPause أثناء الحذف
    private var deletedProjectId: String? = null
    // حذف مسودة جارٍ (حالية أو غيرها، CodeRabbit ج3): قائمة
    // المسودات محظورة حتى يستقر فلا يُحجز حفظ جديد يُحييها
    private var deletingDraftId: String? = null
    // تبديل مشروع بانتظار حفظ الحالي (CodeRabbit ج3): تبديل
    // منافس يستبدل وجهة الانتظار ولا يبدأ حفظاً موازياً،
    // والتعديلات أثناء الحفظ تُعاد لقطتها قبل التبديل
    private var switchSaveInFlight = false
    private var pendingSwitch: (() -> Unit)? = null
    // وجهة مسودة معلقة تُعاد قراءتها بالمعرّف لحظة التبديل
    // فلا يُحيي حذفٌ أثناء الحفظ مسودة محذوفة (ج4)، والمغادر
    // ولقطته الملتزمة فعلاً لتتبع تعديل أثناء الانتظار
    private var pendingSwitchDraftId: String? = null
    private var pendingSwitchDraftInstall:
        ((StudioProject) -> Unit)? = null
    private var switchOutgoingId: String? = null
    private var committedSwitchJson: String? = null
    // جيل الانتظار: ردّ حفظ/قراءة من انتظار ملغي لا
    // يتداخل مع تبديل جديد بدأ بعد إيقاف/استئناف
    private var switchGeneration = 0
    // أخذة تسجيل فشل تسجيلها بالمكتبة: ملفها ومعلومات إعادة
    // محاولتها محفوظة على القرص مستقلة عن أي حوار (ج3)
    private data class PendingTake(
        val id: String, val file: File, val durationMs: Long,
        val atMs: Long, val replaceId: String?,
        val targetProjectId: String
    )
    private val pendingTakeInFlight = mutableSetOf<String>()
    private var pendingTakeDialogOpen = false
    // حرّاس تكديس: نقر مزدوج سريع كان يفتح حوارين/ورقتين فوق بعض
    private var dialogOpen = false
    private var dialogSeq = 0
    private var musicSheetOpen = false
    private var lastPlayingIcon: Boolean? = null
    private var lastTimeTenth = -1L
    private var lastTimeDuration = -1L

    private val undoStack = ArrayDeque<String>()
    private val redoStack = ArrayDeque<String>()
    private var transactionStartJson: String? = null
    // نسخة مكدس الإعادة عند بدء المعاملة (5.4): سحب منزلق
    // والعودة لقيمته كان endEdit يسحب خطوة التراجع الفارغة
    // لكن الإعادة التي مسحها beginEdit ذهبت بلا رجعة
    private var transactionRedoBackup: List<String>? = null
    private var transactionTrimmedUndo: String? = null

    private val handler = Handler(Looper.getMainLooper())
    private var saveRunnable: Runnable? = null
    // حفظ المسودات بخيط واحد مرتب: حفظان على IO المتوازي قد يصلان معكوسين
    // فيكتب الأقدم فوق الأحدث
    private val saveDispatcher = java.util.concurrent.Executors
        .newSingleThreadExecutor().asCoroutineDispatcher()
    private val waveforms = mutableMapOf<String, FloatArray>()
    // صور مصغرة/موجات المقاطع الرئيسية: معرّف -> (uri، بيانات) حتى
    // يُبطل الاستبدالُ ذاكرةَ المقطع القديمة
    private val clipThumbsCache =
        mutableMapOf<String, Pair<String, List<android.graphics.Bitmap>>>()
    private val clipWaveCache = mutableMapOf<String, Pair<String, FloatArray>>()
    private val mediaInFlight = mutableSetOf<String>()

    // ---------- منتقيات ----------
    private val pickVideoLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) {
                takePersistable(uri)
                startProjectFromUri(uri)
            }
        }
    private val extractVideoLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) extractAudioFromVideo(uri, insertAfter = true)
        }
    private val importAudioLauncher =
        registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
            if (uris.isNotEmpty()) importAudioFiles(uris)
        }
    private val addClipsLauncher =
        registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
            val afterId = pendingAddAfterId
            pendingAddAfterId = null
            if (uris.isNotEmpty()) addClipsFromUris(uris, afterId)
        }
    private val replaceClipLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            val clipId = pendingReplaceClipId
            pendingReplaceClipId = null
            if (uri != null && clipId != null) {
                takePersistable(uri)
                replaceClipFromUri(uri, clipId)
            }
        }

    private val pickOverlayImageLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) {
                takePersistable(uri)
                addOverlayMediaFromUri(uri, "image")
            }
        }
    private val pickOverlayVideoLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) {
                takePersistable(uri)
                addOverlayMediaFromUri(uri, "video")
            }
        }
    private val pickOverlayGifLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) {
                takePersistable(uri)
                addOverlayMediaFromUri(uri, "gif")
            }
        }

    private val importSubtitleLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) importSubtitlesFromUri(uri)
        }
    private val exportSubtitleLauncher =
        registerForActivityResult(
            ActivityResultContracts.CreateDocument("text/plain")
        ) { uri ->
            if (uri != null) writeSubtitlesToUri(uri)
        }

    /** true إن ثبت منح دائم فعلاً (تحقق لا مجرد محاولة). */
    private fun takePersistable(uri: Uri): Boolean {
        try {
            contentResolver.takePersistableUriPermission(
                uri, Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        } catch (e: Exception) { }
        if (uri.authority == "media" ||
            uri.authority?.startsWith(packageName) == true
        ) return true
        return try {
            contentResolver.persistedUriPermissions.any {
                it.uri == uri && it.isReadPermission
            }
        } catch (e: Exception) { false }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // «محرر ملء الشاشة» من المزيد: مساعد واحد للمحررات
        // الثلاثة (5.0)، والمسح من الحافة يُظهر الشريطين
        applyFullscreenEditorSetting()
        window.statusBarColor = StudioUi.BG
        window.navigationBarColor = StudioUi.BG
        musicPanel = MusicPanel(this, this)
        musicPanel.onRefreshAudio { clip -> showAudioPanel(clip) }
        musicPanel.onRefreshOriginal { showOriginalPanel() }
        textPanel = TextPanel(this, this)
        clipPanel = ClipPanel(this, this)
        colorPanel = ColorPanel(this, this)
        framePanel = FramePanel(this, this)
        motionPanel = MotionPanel(this, this)
        enhancePanel = EnhancePanel(this, this)
        transitionPanel = TransitionPanel(this, this)
        overlayPanel = OverlayPanel(this, this)
        subtitlePanel = SubtitlePanel(this, this)
        voiceRecordPanel = VoiceRecordPanel(this, voiceRecordCallbacks)
        // ملفات مؤقتة يتيمة من قتل العملية أثناء تسجيل/تصدير
        // (2.6: كان التسجيل وحده يُنظَّف، فمجلدات رسم النص/
        // الترجمة/التراكب وملف التصدير المؤقت تتراكم بمئات
        // الميغابايت بعد كل قتل أثناء تصدير). حدّ ساعة حتى
        // لا يمسّ تصديراً جارياً عند إعادة إنشاء النشاط
        try {
            val cutoff = System.currentTimeMillis() - 3_600_000L
            val prefixes = listOf(
                "voice_", "laqta_export_", "laqta_cover_",
                "laqta_embed_", "laqta_audio_", "text_renders_",
                "subtitle_renders_", "overlay_renders_",
                "color_luts_", "stabilize_", "enhance_preview_",
                "extract_", "extract_clip_"
            )
            cacheDir.listFiles { f ->
                f.lastModified() < cutoff &&
                    prefixes.any { f.name.startsWith(it) }
            }?.forEach { f ->
                if (f.isDirectory) f.deleteRecursively() else f.delete()
            }
        } catch (e: Exception) { }

        project = initialProject()
        buildUi()
        engine = PreviewEngine(
            this,
            onTick = { pos, playing -> onEngineTick(pos, playing) },
            onError = { message -> toast(message) },
            onColorPreviewUnavailable = {
                toast("معاينة الفلاتر والإطار والحركة والمؤثرات غير متاحة على هذا الجهاز — التصدير يطبّقها دائماً")
            },
            onColorPreviewSimplified = {
                toast("معاينة الفلاتر بوضع بسيط على هذا الجهاز — الإطار والحركة في التصدير دائماً")
            },
            onOverlayPreviewUnavailable = {
                toast("معاينة كروما/قناع PiP غير متاحة على هذا الجهاز — التصدير يطبّقهما دائماً")
            }
        )
        loadProjectIntoUi(keepPositionMs = 0L)
        // أخذات تسجيل معلقة من جلسة/إعادة إنشاء سابقة (ج3):
        // تُعرض للإعادة أو الحذف الصريح، وتبقى إن أُجّلت
        handler.postDelayed({ offerPendingTakes() }, 600L)
        // زر رجوع النظام: كان بلا معالج فيخرج من الاستديو كله
        // ولوحة مفتوحة فيضيع المستخدم. الآن: إغلاق اللوحة، ثم
        // إلغاء التحديد، ثم الخروج (StudioNav)
        onBackPressedDispatcher.addCallback(
            this,
            object : androidx.activity.OnBackPressedCallback(true) {
                override fun handleOnBackPressed() = handleBack()
            }
        )
        // حوار المسودات/القوالب عند الإنشاء الطازج فقط (5.0):
        // إعادة الإنشاء كانت تعيد فتحه فوق المشروع الجاري
        if (savedInstanceState == null) {
            if (intent.getBooleanExtra(EXTRA_OPEN_DRAFTS, false)) {
                handler.post { showDraftsDialog() }
            } else if (intent.getBooleanExtra(EXTRA_OPEN_TEMPLATES, false)) {
                handler.post { showTemplatesDialog() }
            }
        }
    }

    private fun initialProject(): StudioProject {
        val draftId = intent.getStringExtra(EXTRA_DRAFT_ID)
        if (draftId != null) {
            DraftStore.load(this, draftId)?.let { return it }
        }
        // مشاركة متعددة (5.6): كل العناصر مقاطع بترتيبها
        @Suppress("DEPRECATION")
        // من مرسل خارجي: content فقط — file:// لا يُفحص
        // بمساره المحلي بهوية لقطة (CodeRabbit ج2)
        val sharedUris = intent
            .getParcelableArrayListExtra<android.os.Parcelable>(
                EXTRA_VIDEO_URIS
            )?.filterIsInstance<Uri>()
            ?.filter { it.scheme == "content" }.orEmpty()
        if (sharedUris.size > 1) return projectFromUris(sharedUris)
        val videoUri: Uri? = (intent.getParcelableExtra(EXTRA_VIDEO_URI)
            ?: intent.data)?.takeIf { it.scheme == "content" }
        if (videoUri != null) return projectFromUri(videoUri)
        return DraftStore.list(this).firstOrNull() ?: StudioProject(name = "مشروع جديد")
    }

    /** بناء مقطع من وسائط مختارة (فيديو أو صورة بمدة عرض افتراضية 5 ثوانٍ). */
    private fun clipFromUri(uri: Uri): VideoClip {
        val image = MediaProbe.isImage(this, uri)
        val info = MediaProbe.probe(this, uri)
        val duration = when {
            image -> 5000L
            info.durationMs > 0 -> info.durationMs
            else -> 10000L
        }
        return VideoClip(
            uri = uri.toString(),
            name = info.name.ifEmpty { if (image) "صورة" else "مقطع" },
            sourceDurationMs = duration,
            isImage = image,
            hasAudio = info.hasAudio && !image,
            width = info.width,
            height = info.height,
            fps = info.fps
        )
    }

    private fun projectFromUri(uri: Uri): StudioProject {
        val clip = clipFromUri(uri)
        return StudioProject(
            name = clip.name.ifEmpty { "مشروع لقطة" },
            clips = mutableListOf(clip)
        )
    }

    private fun projectFromUris(uris: List<Uri>): StudioProject {
        val clips = uris.map { clipFromUri(it) }.toMutableList()
        return StudioProject(
            name = clips.firstOrNull()?.name
                ?.ifEmpty { "مشروع لقطة" } ?: "مشروع لقطة",
            clips = clips
        )
    }

    private fun startProjectFromUri(uri: Uri) {
        val fresh = projectFromUri(uri)
        // لا تبديل قبل نجاح حفظ الحالي (CodeRabbit ج2 معماري):
        // حفظ فاشل ثم تبديل كان يفقد أحدث التعديلات نهائياً
        saveCurrentThen {
            project = fresh
            if (deletedProjectId != fresh.id) deletedProjectId = null
            undoStack.clear(); redoStack.clear()
            selectedKind = "none"; selectedId = null
            closePanel()
            loadProjectIntoUi(0L)
            saveDraftNow()
        }
    }

    /**
     * حفظ الحالي وانتظار نتيجته قبل أي تبديل مشروع: عند
     * الفشل يبقى المشروع الحي كما هو (لا فقد تعديلات) مع
     * تنبيه، والمستخدم يعيد المحاولة. مشروع محذوف/فارغ غير
     * محفوظ لا شيء يُحفظ عنه فيمرّ فوراً.
     */
    private fun saveCurrentThen(onSaved: () -> Unit) {
        // تبديل منافس أثناء حفظ جارٍ: أحدث وجهة تنتظر نفس
        // الحفظ بدل سباق تبديلين على لقطة قديمة (ج3)
        if (switchSaveInFlight) {
            pendingSwitch = onSaved
            pendingSwitchDraftId = null
            pendingSwitchDraftInstall = null
            return
        }
        if (!::project.isInitialized ||
            project.id == deletedProjectId
        ) {
            onSaved()
            return
        }
        val empty = project.clips.isEmpty() &&
            project.audioClips.isEmpty() &&
            project.textItems.isEmpty() &&
            project.overlayItems.isEmpty() &&
            project.subtitleCues.isEmpty()
        if (empty && !DraftStore.exists(this, project.id)) {
            onSaved()
            return
        }
        switchSaveInFlight = true
        switchGeneration++
        pendingSwitch = onSaved
        pendingSwitchDraftId = null
        pendingSwitchDraftInstall = null
        switchOutgoingId = project.id
        committedSwitchJson = null
        attemptSaveCurrentThen()
    }

    /**
     * تبديل لمسودة محفوظة: كـ[saveCurrentThen] لكن الوجهة لا
     * تُركَّب من لقطة القائمة؛ تُعاد قراءتها بالمعرّف بعد التزام
     * حفظ المغادر، فإن حُذفت أثناء الانتظار توقف التبديل وبقيت
     * محذوفة بدل إحيائها بحفظ جديد (ج4). حتى المغادر الفارغ
     * يمرّ بالتحقق نفسه.
     */
    private fun saveCurrentThenDraft(
        draftId: String, install: (StudioProject) -> Unit
    ) {
        if (switchSaveInFlight) {
            pendingSwitch = null
            pendingSwitchDraftId = draftId
            pendingSwitchDraftInstall = install
            return
        }
        if (!::project.isInitialized) return
        switchSaveInFlight = true
        switchGeneration++
        pendingSwitch = null
        pendingSwitchDraftId = draftId
        pendingSwitchDraftInstall = install
        switchOutgoingId = project.id
        committedSwitchJson = null
        attemptSaveCurrentThen()
    }

    private fun cancelSwitchState() {
        switchGeneration++
        switchSaveInFlight = false
        pendingSwitch = null
        pendingSwitchDraftId = null
        pendingSwitchDraftInstall = null
        switchOutgoingId = null
        committedSwitchJson = null
    }

    /**
     * محاولة حفظ واحدة للتبديل المنتظر: الكتابة مسلسلة على
     * خيط الحفظ الواحد خلف أي حفظ تلقائي سابق، والحفظ الوسيط
     * للمغادر محظور أثناء الانتظار (انظر saveDraftNow) فلا
     * تحجز مراجعة أعلى تجعل الحفظ الأخير يُتخطى بنجاح كاذب
     * وتبقى نسخة وسيطة على القرص (ج4). نجاح الكتابة وحده لا
     * يكفي — إن عُدّل المغادر أثناءها (أو معاملة سحب مفتوحة)
     * تُحفظ أحدث لقطة ويُعاد التحقق، ولا يمرّ التبديل إلا
     * واللقطة الحالية هي الملتزمة فعلاً. فشل كتابة حقيقي
     * يحظر التبديل. تبدّل المشروع/حُذف بمسار آخر يلغي الانتظار.
     */
    private fun attemptSaveCurrentThen(finalPass: Boolean = false) {
        if (!switchSaveInFlight || isDestroyed) return
        if (project.id == deletedProjectId ||
            project.id != switchOutgoingId
        ) {
            cancelSwitchState()
            return
        }
        saveRunnable?.let { handler.removeCallbacks(it) }
        val empty = project.clips.isEmpty() &&
            project.audioClips.isEmpty() &&
            project.textItems.isEmpty() &&
            project.overlayItems.isEmpty() &&
            project.subtitleCues.isEmpty()
        if (empty && !DraftStore.exists(this, project.id)) {
            // لا شيء يُلتزم عنه، لكن تعديلاً أثناء إعادة قراءة
            // الوجهة يجب أن يُكتشف بمقارنة هذه اللقطة
            committedSwitchJson = DraftStore.toJson(project)
            finishSwitch()
            return
        }
        val snapshotJson = DraftStore.toJson(project)
        val snapshotId = project.id
        val generation = switchGeneration
        val snapshotRevision = DraftStore.claimRevision(snapshotId)
        // نطاق مستقل على خيط الحفظ: إلغاء دورة الحياة كان
        // يلغي الكتابة الملتزمة عند إعادة الإنشاء
        kotlinx.coroutines.CoroutineScope(saveDispatcher).launch {
            val ok = DraftStore.saveJson(
                this@StudioActivity, snapshotId, snapshotJson,
                snapshotRevision
            )
            handler.post {
                if (!switchSaveInFlight || isDestroyed ||
                    generation != switchGeneration
                ) {
                    return@post
                }
                if (isFinishing) {
                    cancelSwitchState()
                    return@post
                }
                if (!ok) {
                    val outgoing = switchOutgoingId
                    cancelSwitchState()
                    toast(
                        "تعذّر حفظ المسودة الحالية — لم يُبدَّل " +
                            "المشروع حتى لا تضيع تعديلاتك، حاول مجدداً"
                    )
                    // تعديلات أثناء الانتظار كانت محظورة عن
                    // الحفظ التلقائي: احفظها الآن بعد رفع الحظر
                    if (project.id == outgoing) saveDraftNow()
                    return@post
                }
                if (project.id != snapshotId ||
                    project.id == deletedProjectId
                ) {
                    cancelSwitchState()
                    return@post
                }
                if (transactionStartJson != null) {
                    // سحب جارٍ: انتظر استقراره ثم احفظ نتيجته
                    handler.postDelayed(
                        {
                            if (generation ==
                                switchGeneration
                            ) {
                                attemptSaveCurrentThen(finalPass)
                            }
                        }, 150L
                    )
                    return@post
                }
                if (DraftStore.toJson(project) != snapshotJson) {
                    attemptSaveCurrentThen()
                    return@post
                }
                committedSwitchJson = snapshotJson
                if (!finalPass) {
                    // حفظ أخير بمراجعة جديدة يثبّت اللقطة
                    // الحالية فوق أي وسيط سابق للانتظار
                    attemptSaveCurrentThen(finalPass = true)
                    return@post
                }
                finishSwitch()
            }
        }
    }

    /**
     * إتمام التبديل بعد التزام لقطة المغادر: وجهة عادية
     * تُركَّب فوراً، ووجهة مسودة تُعاد قراءتها بالمعرّف الآن
     * (ج4) — غيابها/حذفها يوقف التبديل فلا تُحيا، وتعديل
     * المغادر أثناء القراءة يعيد الحفظ والتحقق من جديد،
     * ووجهة منافسة حلّت محلها أثناء القراءة تُخدم بدلها.
     */
    private fun finishSwitch() {
        val draftId = pendingSwitchDraftId
        val install = pendingSwitchDraftInstall
        if (draftId == null || install == null) {
            val onSaved = pendingSwitch
            cancelSwitchState()
            saveRunnable?.let { handler.removeCallbacks(it) }
            onSaved?.invoke()
            return
        }
        val generation = switchGeneration
        lifecycleScope.launch(Dispatchers.IO) {
            val loaded = try {
                DraftStore.load(this@StudioActivity, draftId)
            } catch (e: Exception) {
                null
            }
            withContext(Dispatchers.Main) {
                if (!switchSaveInFlight || isDestroyed ||
                    generation != switchGeneration
                ) {
                    return@withContext
                }
                if (project.id != switchOutgoingId ||
                    project.id == deletedProjectId
                ) {
                    cancelSwitchState()
                    return@withContext
                }
                if (pendingSwitchDraftId != draftId ||
                    pendingSwitchDraftInstall !== install ||
                    transactionStartJson != null ||
                    DraftStore.toJson(project) !=
                    committedSwitchJson
                ) {
                    attemptSaveCurrentThen()
                    return@withContext
                }
                if (loaded == null || loaded.id != draftId ||
                    draftId == deletingDraftId ||
                    draftId == deletedProjectId
                ) {
                    val outgoing = switchOutgoingId
                    cancelSwitchState()
                    toast(
                        "حُذفت هذه المسودة أثناء الحفظ — " +
                            "لم يُبدَّل المشروع وبقيت محذوفة"
                    )
                    if (project.id == outgoing) saveDraftNow()
                    return@withContext
                }
                cancelSwitchState()
                saveRunnable?.let { handler.removeCallbacks(it) }
                install(loaded)
            }
        }
    }

    // ---------- بناء الواجهة ----------
    private fun dp(v: Int) = StudioUi.dp(this, v)

    /** رجوع واحد لكل الطرق: زر النظام وزر الأعلى نفس السلوك. */
    private fun handleBack() {
        when (StudioNav.backAction(panelMode != null, selectedKind)) {
            StudioNav.BackAction.CLOSE_PANEL -> closePanel()
            StudioNav.BackAction.CLEAR_SELECTION -> select("none", null)
            StudioNav.BackAction.EXIT -> {
                saveDraftNow()
                finish()
            }
        }
    }

    /** مقطع رأس التشغيل (آخر مقطع عند الذيل بعده). */
    private fun clipAtPlayhead(): VideoClip? {
        if (!::engine.isInitialized || !::project.isInitialized) return null
        val pos = engine.positionMs
        if (pos >= project.mainDurationMs) return project.clips.lastOrNull()
        return project.locateMain(pos)?.let { project.clips.getOrNull(it.first) }
    }

    /**
     * كتم مقطع رأس التشغيل فوراً من صف النقل. كان يكتم المشروع
     * كله فيبقى المقطع التالي مكتوماً بلا تفسير، وحالة الزر لا
     * تعكس كتم مقطع من لوحة القص. الآن لكل مقطع حالته، والكتم
     * العام من لوحة الصوت الأصلي يظهر ويُرفع من هنا أولاً.
     */
    private fun toggleOriginalMute() {
        val clip = clipAtPlayhead()
        when (StudioNav.muteAction(
            hasClip = clip != null,
            hasAudio = clip?.hasAudio == true && clip?.isImage == false,
            locked = clip?.locked == true,
            globalMuted = project.originalMuted,
            clipMuted = clip?.muted == true
        )) {
            StudioNav.MuteAction.NO_CLIP ->
                toast("أضف فيديو أو صورة أولاً")
            StudioNav.MuteAction.NO_AUDIO ->
                toast("لا صوت أصلي في هذا المقطع")
            StudioNav.MuteAction.LOCKED ->
                toast("المقطع مقفل — افتح القفل أولاً")
            StudioNav.MuteAction.UNMUTE_GLOBAL -> {
                beginEdit()
                project.originalMuted = false
                changed()
                endEdit()
                toast("عاد الصوت الأصلي لكل المقاطع")
                if (panelMode == "original") showOriginalPanel()
            }
            StudioNav.MuteAction.UNMUTE_CLIP,
            StudioNav.MuteAction.MUTE_CLIP -> {
                if (clip == null) return
                beginEdit()
                clip.muted = !clip.muted
                changed()
                endEdit()
                toast(
                    if (clip.muted) "كُتم صوت هذا المقطع فقط"
                    else "عاد صوت هذا المقطع"
                )
                if (panelMode == "clip" && panelItemId == clip.id) {
                    refreshClipPanel()
                }
            }
        }
        updateMuteButton(force = true)
    }

    private var lastMuteKey: String? = null

    private fun updateMuteButton(force: Boolean = false) {
        if (!::muteButton.isInitialized || !::project.isInitialized) return
        val clip = clipAtPlayhead()
        val hasAudio = clip?.hasAudio == true && clip?.isImage == false
        val muted = hasAudio && (project.originalMuted || clip?.muted == true)
        val key = "${clip?.id}|${project.originalMuted}|${clip?.muted}|$hasAudio"
        if (!force && lastMuteKey == key) return
        lastMuteKey = key
        muteButton.setImageResource(
            if (muted) R.drawable.ic_volume_off_24
            else R.drawable.ic_volume_up_24
        )
        muteButton.imageTintList =
            android.content.res.ColorStateList.valueOf(
                when {
                    muted -> StudioUi.DANGER
                    !hasAudio -> StudioUi.MUTED
                    else -> StudioUi.TEXT
                }
            )
        muteButton.background = StudioUi.rounded(
            if (muted) 0xFF3A2226.toInt() else StudioUi.CARD, 12, this
        )
        muteButton.alpha = if (hasAudio) 1f else 0.45f
        muteButton.contentDescription = when {
            clip == null -> "كتم صوت المقطع"
            !hasAudio -> "لا صوت أصلي في هذا المقطع"
            project.originalMuted ->
                "الصوت الأصلي مكتوم لكل المقاطع — اضغط لإلغاء الكتم"
            clip.muted -> "صوت هذا المقطع مكتوم — اضغط لإلغاء الكتم"
            else -> "كتم صوت هذا المقطع فقط"
        }
    }

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(StudioUi.BG)
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        root.addView(buildTopBar())

        // المعاينة
        val previewFrame = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            // حد أدنى: اللوحة+الخط الزمني كانا يسحقان المعاينة
            // لصفر على شاشة هاتف فتبدو الواجهة مكسورة
            minimumHeight = dp(150)
            // ارتفاع على نسبة الفيديو تقريباً (2.7): وزن حر كان
            // يترك فراغاً أسود كبيراً فوق/حول المعاينة
            val dm = resources.displayMetrics
            val previewH = minOf(
                (dm.widthPixels * 9f / 16f).toInt(),
                (dm.heightPixels * 0.34f).toInt()
            ).coerceAtLeast(dp(150))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, previewH
            )
        }
        // TextureView كطبقة الواردة: تحويلات وضع الانتقال
        // (دفع/تمويه/حجم الصادرة) على SurfaceView الافتراضي
        // لا تطال سطح الفيديو بثقة فيبدو الدفع انزلاقاً فقط.
        // خلفية سوداء: هوامش FIT للواردة/الصادرة سوداء كما
        // إطار التصدير المعبّأ، لا شفافة تُظهر ما تحتها
        val playerView = (layoutInflater.inflate(
            R.layout.studio_transition_player, previewFrame, false
        ) as PlayerView).apply {
            setBackgroundColor(Color.BLACK)
        }
        mainPlayerView = playerView
        previewFrame.addView(playerView)
        poseBgView = View(this).apply {
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        previewFrame.addView(poseBgView)
        previewImage = ImageView(this).apply {
            // خلفية سوداء: هوامش FIT_CENTER كانت تُظهر آخر إطار
            // فيديو متوقف خلف الصورة
            setBackgroundColor(Color.BLACK)
            scaleType = ImageView.ScaleType.FIT_CENTER
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        previewFrame.addView(previewImage)
        // طبقة الواردة في الانتقال (فيديو TextureView أو صورة)
        // فوق الصادرة وتحت حجاب الأسود/الأبيض والنص
        transitionPlayerView = layoutInflater.inflate(
            R.layout.studio_transition_player, previewFrame, false
        ) as PlayerView
        transitionPlayerView.visibility = View.GONE
        transitionPlayerView.setBackgroundColor(Color.BLACK)
        previewFrame.addView(transitionPlayerView)
        transitionImage = ImageView(this).apply {
            setBackgroundColor(Color.BLACK)
            scaleType = ImageView.ScaleType.FIT_CENTER
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        previewFrame.addView(transitionImage)
        transitionShade = View(this).apply {
            setBackgroundColor(Color.BLACK)
            alpha = 0f
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        previewFrame.addView(transitionShade)
        // طبقة التراكب فوق الانتقال وتحت النص (كالتصدير)
        overlayPreview = OverlayPreviewView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
            )
            listener = overlayPreviewListener
        }
        previewFrame.addView(overlayPreview)
        textOverlay = TextOverlayView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
            )
            listener = textOverlayListener
            // لمس يصيب تراكباً أسفل النص يُمرر إليه
            passThroughHit = { x, y ->
                ::overlayPreview.isInitialized &&
                    overlayPreview.hitTestOverlay(x, y)
            }
        }
        previewFrame.addView(textOverlay)
        // طبقة الترجمة فوق النص (كالتصدير)، بلا لمس
        subtitlePreview = SubtitlePreviewView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        previewFrame.addView(subtitlePreview)
        emptyPreview = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        emptyPreview.addView(
            StudioUi.tv(this, "استديو لقطة", 22f, StudioUi.TEXT, bold = true)
                .apply { gravity = Gravity.CENTER }
        )
        emptyPreview.addView(
            StudioUi.tv(this, "اختر فيديو أو صورة لبدء مشروع جديد", 14f, StudioUi.MUTED)
                .apply {
                    gravity = Gravity.CENTER
                    setPadding(0, dp(8), 0, dp(16))
                }
        )
        emptyPreview.addView(
            StudioUi.pill(
                this, "اختيار فيديو أو صورة", bg = StudioUi.ORANGE, color = Color.WHITE
            ) {
                pendingAddAfterId = null
                addClipsLauncher.launch(arrayOf("video/*", "image/*"))
            }
        )
        previewFrame.addView(emptyPreview)
        timeLabel = StudioUi.tv(this, "0:00.0 / 0:00.0", 13f, StudioUi.TEXT, bold = true)
            .apply {
                textDirection = View.TEXT_DIRECTION_LTR
                background = StudioUi.rounded(0xCC1B1B23.toInt(), 999, this@StudioActivity)
                setPadding(dp(12), dp(6), dp(12), dp(6))
                isClickable = false
                isFocusable = false
                layoutParams = FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.BOTTOM or Gravity.START
                ).apply { setMargins(dp(10), 0, dp(10), dp(10)) }
            }
        previewFrame.addView(timeLabel)
        root.addView(previewFrame)
        // يُربط المشغّل بعد إنشاء المحرك
        handler.post {
            playerView.player = engine.mainPlayer
            transitionPlayerView.player = engine.transitionPlayer
            overlayPreview.playerProvider = { id -> engine.overlayPlayer(id) }
        }

        root.addView(buildTransport())

        contextualBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(6), dp(2), dp(6), dp(2))
        }
        contextualScroll = android.widget.HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            background = StudioUi.rounded(StudioUi.CARD, 16, this@StudioActivity)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(dp(10), dp(4), dp(10), dp(4)) }
            visibility = View.GONE
            addView(contextualBar)
        }
        root.addView(contextualScroll)

        // الخط الزمني يملأ ما تبقى، وأيقونات الإضافة ثابتة
        // على الطرف فوقه بخلفية نصف شفافة (2.7 كـVN): لا
        // تتحرك مع تمرير الشريط ولا تأكل عرضه
        val timelineRow = FrameLayout(this).apply {
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            setBackgroundColor(StudioUi.BG)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
            )
        }
        timeline = TimelineView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            listener = timelineListener
        }
        gutter = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = FrameLayout.LayoutParams(
                dp(52), ViewGroup.LayoutParams.WRAP_CONTENT,
                android.view.Gravity.LEFT or android.view.Gravity.TOP
            )
        }
        timelineRow.addView(timeline)
        timelineRow.addView(gutter)
        root.addView(timelineRow)

        panelContainer = FrameLayout(this).apply {
            setBackgroundColor(StudioUi.PANEL)
            visibility = View.GONE
        }
        root.addView(panelContainer)
        bottomBar = buildBottomBar()
        root.addView(bottomBar)

        setContentView(root)
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val nav = insets.getInsets(
                androidx.core.view.WindowInsetsCompat.Type.navigationBars()
            )
            v.setPadding(0, 0, 0, nav.bottom)
            insets
        }
    }

    private fun buildTopBar(): View {
        val bar = StudioUi.row(this).apply {
            setBackgroundColor(StudioUi.PANEL)
            setPadding(dp(8), dp(6), dp(8), dp(6))
        }
        bar.addView(
            StudioUi.iconButton(
                this, R.drawable.ic_back_24,
                "رجوع (يغلق اللوحة أولاً)", 48, bg = StudioUi.CARD
            ) {
                handleBack()
            }
        )
        titleView = StudioUi.tv(this, "", 15f, StudioUi.TEXT, bold = true).apply {
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            minimumHeight = dp(48)
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), 0, dp(6), 0)
            setOnClickListener { renameProject() }
        }
        bar.addView(titleView)
        bar.addView(
            StudioUi.iconButton(this, R.drawable.ic_undo_24, "تراجع", 48, bg = StudioUi.CARD) {
                if (!blockWhileRecording()) undo()
            }
        )
        bar.addView(StudioUi.spacer(this, 6))
        bar.addView(
            StudioUi.iconButton(this, R.drawable.ic_redo_24, "إعادة", 48, bg = StudioUi.CARD) {
                if (!blockWhileRecording()) redo()
            }
        )
        bar.addView(StudioUi.spacer(this, 6))
        bar.addView(
            StudioUi.iconButton(this, R.drawable.ic_folder_24, "المسودات", 48, bg = StudioUi.CARD) {
                if (!blockWhileRecording()) showDraftsDialog()
            }
        )
        bar.addView(StudioUi.spacer(this, 6))
        bar.addView(
            StudioUi.pill(this, "تصدير", bg = StudioUi.ORANGE, color = Color.WHITE) {
                if (!blockWhileRecording()) startExport()
            }
        )
        return bar
    }

    private fun buildTransport(): View {
        // نقل مبسط واضح (2.0): وقت، كتم، ‎-1ث، تشغيل، ‎+1ث، تكرار.
        // أهداف لمس 48dp+ وتسميات مقروءة؛ الكي فريم في لوحات
        // الأدوات والشريط السياقي، وملاءمة الخط الزمني في عموده
        // الوقت فوق المعاينة لا في هذا الصف: كان يتبقى له ~40dp
        // على هاتف 360 فيلتف ويزحم أزرار النقل كلها
        val bar = StudioUi.row(this).apply {
            setBackgroundColor(StudioUi.PANEL)
            setPadding(dp(10), dp(6), dp(10), dp(6))
            gravity = Gravity.CENTER
        }
        muteButton = StudioUi.iconButton(
            this, R.drawable.ic_volume_up_24, "كتم صوت المقطع الرئيسي", 48
        ) { toggleOriginalMute() }
        bar.addView(muteButton)
        bar.addView(StudioUi.spacer(this, 6))
        bar.addView(
            StudioUi.pill(this, "-1 ث") {
                directSeek(
                    StudioNav.stepTarget(
                        engine.positionMs, -1000L, project.durationMs
                    )
                )
            }
        )
        bar.addView(StudioUi.spacer(this, 6))
        playButton = StudioUi.iconButton(
            this, R.drawable.ic_play_24, "تشغيل/إيقاف", 56,
            tint = Color.WHITE, bg = StudioUi.ORANGE
        ) {
            previewUntilMs = 0L
            engine.toggle()
        }
        bar.addView(playButton)
        bar.addView(StudioUi.spacer(this, 6))
        bar.addView(
            StudioUi.pill(this, "+1 ث") {
                directSeek(
                    StudioNav.stepTarget(
                        engine.positionMs, 1000L, project.durationMs
                    )
                )
            }
        )
        bar.addView(StudioUi.spacer(this, 6))
        loopButton = StudioUi.iconButton(this, R.drawable.ic_loop_24, "تكرار", 48) {
            engine.loop = !engine.loop
            loopButton.imageTintList = android.content.res.ColorStateList.valueOf(
                if (engine.loop) StudioUi.ORANGE else StudioUi.TEXT
            )
            toast(if (engine.loop) "التكرار مفعّل" else "التكرار متوقف")
        }
        bar.addView(loopButton)
        return bar
    }

    private fun buildBottomBar(): View {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setBackgroundColor(StudioUi.PANEL)
            setPadding(dp(4), dp(2), dp(4), dp(6))
        }
        bar.addView(
            StudioUi.toolButton(this, R.drawable.ic_music_note_24, "موسيقى", tint = StudioUi.ORANGE) {
                openMusicSheet()
            }
        )
        bar.addView(
            StudioUi.toolButton(this, R.drawable.ic_text_24, "نص", tint = StudioUi.ORANGE) {
                addText()
            }
        )
        bar.addView(
            StudioUi.toolButton(this, R.drawable.ic_trim_24, "قص", tint = StudioUi.ORANGE) {
                openClipTool()
            }
        )
        bar.addView(
            StudioUi.toolButton(this, R.drawable.ic_color_lens_24, "فلاتر", tint = StudioUi.ORANGE) {
                openColorTool()
            }
        )
        bar.addView(
            StudioUi.toolButton(this, R.drawable.ic_canvas_24, "الإطار", tint = StudioUi.ORANGE) {
                openFrameTool()
            }
        )
        bar.addView(
            StudioUi.toolButton(this, R.drawable.ic_bolt_24, "حركة", tint = StudioUi.ORANGE) {
                openMotionTool()
            }
        )
        bar.addView(
            StudioUi.toolButton(this, R.drawable.ic_tune_24, "تحسين", tint = StudioUi.ORANGE) {
                openEnhanceTool()
            }
        )
        bar.addView(
            StudioUi.toolButton(this, R.drawable.ic_swap_24, "انتقال", tint = StudioUi.ORANGE) {
                openTransitionTool()
            }
        )
        bar.addView(
            StudioUi.toolButton(this, R.drawable.ic_layers_24, "ملصقات", tint = StudioUi.ORANGE) {
                openOverlayTool()
            }
        )
        bar.addView(
            StudioUi.toolButton(
                this, R.drawable.ic_subtitles_24, "ترجمة",
                tint = StudioUi.ORANGE
            ) {
                openSubtitleTool()
            }
        )
        // التصدير في الشريط العلوي فقط: تكراره هنا كان يضيّق
        // الأدوات ويقصّ تسمياتها على هاتف صغير
        // عشر أدوات في شريط ثابت (2.6): على هاتف ضيق/خط كبير
        // كانت التسميات تُقصّ («موسي…»). كل زر بعرض أدنى
        // مريح والشريط يُسحب أفقياً، يبدأ من أول أداة يميناً
        for (i in 0 until bar.childCount) {
            bar.getChildAt(i).layoutParams =
                LinearLayout.LayoutParams(
                    dp(62), ViewGroup.LayoutParams.WRAP_CONTENT
                )
        }
        val scroll = android.widget.HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setBackgroundColor(StudioUi.PANEL)
            addView(bar)
        }
        scroll.post { scroll.fullScroll(View.FOCUS_RIGHT) }
        return scroll
    }

    /**
     * عمود + بأربعة أزرار فقط (2.3.1): تراكب/ملصقات،
     * نص/ترجمة، موسيقى/تعليق، الرئيسي. ارتفاع كل زر =
     * ارتفاع مجموعته (رفيعاً 14dp أو موسعاً) فلا صفوف فارغة.
     */
    private fun rebuildGutter(
        overlayHdp: Int, textHdp: Int, audioHdp: Int, mainHdp: Int
    ) {
        gutter.removeAllViews()
        // أيقونة مفهومة + علامة + صغيرة، خلفية 50% شفافية،
        // ثابتة على الطرف مهما تمرّر الشريط (2.7)
        fun gutterButton(
            heightDp: Int, topMarginDp: Int, iconRes: Int,
            desc: String, plus: Boolean = true, onClick: () -> Unit
        ): View {
            val cell = FrameLayout(this).apply {
                background = StudioUi.rounded(0x8023232D.toInt(), 10, this@StudioActivity)
                contentDescription = desc
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(heightDp)
                ).apply { setMargins(dp(4), dp(topMarginDp), dp(4), 0) }
                isClickable = true
                isFocusable = true
                setOnClickListener { onClick() }
            }
            cell.addView(android.widget.ImageView(this).apply {
                setImageResource(iconRes)
                imageTintList = android.content.res.ColorStateList
                    .valueOf(StudioUi.TEXT)
                layoutParams = FrameLayout.LayoutParams(dp(22), dp(22),
                    android.view.Gravity.CENTER)
            })
            if (plus) {
                cell.addView(StudioUi.tv(
                    this, "+", 15f, StudioUi.ORANGE, bold = true
                ).apply {
                    layoutParams = FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        android.view.Gravity.BOTTOM or
                            android.view.Gravity.END
                    )
                    setPadding(0, 0, dp(3), 0)
                })
            }
            return cell
        }
        gutter.addView(
            gutterButton(36, 0, R.drawable.ic_zoom_in_24,
                "ملاءمة الخط الزمني", plus = false) {
                timeline.fitZoom()
            }
        )
        if (overlayHdp > 0) {
            gutter.addView(
                gutterButton(overlayHdp - 4, 4, R.drawable.ic_layers_24,
                    "إضافة تراكب أو ملصق") {
                    timeline.expandGroup("overlay")
                    openOverlayAdd()
                }
            )
        }
        if (textHdp > 0) {
            gutter.addView(
                gutterButton(textHdp - 4, 4, R.drawable.ic_text_24,
                    "إضافة نص أو ترجمة") {
                    timeline.expandGroup("text")
                    if (project.subtitleCues.isNotEmpty()) {
                        openSubtitleTool()
                    } else {
                        addText()
                    }
                }
            )
        }
        if (audioHdp > 0) {
            gutter.addView(
                gutterButton(audioHdp - 4, 4,
                    R.drawable.ic_music_note_24,
                    "إضافة موسيقى أو تعليق صوتي") {
                    timeline.expandGroup("audio")
                    openMusicSheet()
                }
            )
        }
        // الرئيسي: إضافة فيديو، وتحته صوت/كتم على موجته
        gutter.addView(gutterButton(mainHdp - 28, 4,
            R.drawable.ic_film_24, "إضافة فيديو أو صورة") {
            if (!blockWhileRecording()) {
                pendingAddAfterId = null
                addClipsLauncher.launch(arrayOf("video/*", "image/*"))
            }
        })
        gutter.addView(gutterButton(24, 0,
            R.drawable.ic_volume_up_24,
            "كتم أو تشغيل صوت المقطع الرئيسي", plus = false) {
            toggleOriginalMute()
        })
    }

    /**
     * مزامنة تايملاين بعد تعديل (7.2.3 مسار إيماءة خفيف):
     * أثناء سحب كتلة تحديث خفيف فقط (إبطال رسم) بلا
     * normalize ولا مسح كاشات صفوف ولا requestLayout مع
     * كل حركة — العمليات نفسها تحفظ الحدود، وnormalize
     * الكامل مرة عند endEdit. خارج السحب/بنيوي: كامل.
     * setter المشروع وحده يكفي (كان يتبعه refresh مكرر).
     */
    private fun syncTimelineAfterChange(structural: Boolean) {
        if (transactionStartJson != null && !structural) {
            timeline.refreshLight()
        } else {
            project.normalize()
            timeline.project = project
        }
    }

    // ---------- تحميل/مزامنة ----------
    private fun loadProjectIntoUi(keepPositionMs: Long) {
        previewUntilMs = 0L
        titleView.text = project.name
        timeline.project = project
        timeline.select(selectedKind, selectedId)
        timeline.fitZoom()
        emptyPreview.visibility =
            if (project.clips.isEmpty()) View.VISIBLE else View.GONE
        shownImageUri = null
        engine.load(project, keepPositionMs)
        updatePreviewImage(keepPositionMs)
        syncTextOverlay(keepPositionMs)
        syncOverlayPreview(keepPositionMs)
        syncSubtitlePreview(keepPositionMs)
        refreshContextualBar()
        loadWaveformsAndThumbs()
        onEngineTick(keepPositionMs, engine.isPlaying)
    }

    /** إظهار صورة المقطع الحالي إن كان صورة (وإخفاؤها للفيديو/التجميد). */
    private fun updatePreviewImage(posMs: Long) {
        if (!::previewImage.isInitialized) return
        val clip = if (posMs >= project.mainDurationMs) {
            project.clips.lastOrNull()
        } else {
            project.locateMain(posMs)?.let { project.clips.getOrNull(it.first) }
        }
        if (clip == null || !clip.isImage) {
            previewImage.visibility = View.GONE
            shownImageUri = null
            shownImageBitmap = null
            shownImageGradeSig = null
            // إلغاء حساب لون معلّق/جارٍ: نتيجته كانت تصل بعد
            // الإخفاء فتكتب توقيعاً معروضاً لا يطابق ما سيظهر
            pendingImageGradeSig = null
            imageGradeGeneration++
            imageGradeRunnable?.let { handler.removeCallbacks(it) }
            imageGradeRunnable = null
            return
        }
        previewImage.visibility = View.VISIBLE
        if (shownImageUri != clip.uri) {
            shownImageUri = clip.uri
            shownImageBitmap = null
            shownImageGradeSig = null
            val uri = clip.uri
            lifecycleScope.launch(Dispatchers.IO) {
                val bmp = MediaProbe.imageBitmapSampled(
                    this@StudioActivity, Uri.parse(uri)
                )
                withContext(Dispatchers.Main) {
                    if (shownImageUri == uri) {
                        shownImageBitmap = bmp
                        renderGradedImage(clip)
                    }
                }
            }
        } else {
            renderGradedImage(clip)
        }
    }

    /**
     * صورة الواردة في الانتقال: تُحمّل مسبقاً قبل النافذة وتُعرض
     * بلونها أثناءها/أثناء التسليم فقط، كطبقة فوق الصادرة.
     */
    private fun updateTransitionImage(posMs: Long) {
        if (!::transitionImage.isInitialized) return
        val window = TransitionMath.windowAt(project, posMs)
        val activeIndex = window?.let { it.index + 1 }
            ?: engine.handoffClipIndex.takeIf { it >= 0 }
        // تحميل مسبق لأقرب واردة صورة خلال 2.5ث، حتى أثناء
        // نافذة واردتها فيديو (نوافذ متجاورة): كان التحميل
        // ينتظر بدء نافذة الصورة فتظهر متأخرة أو بصورة سابقة
        var preloadIndex = activeIndex
        val activeIsImage = activeIndex
            ?.let { project.clips.getOrNull(it)?.isImage } == true
        if (!activeIsImage) {
            val eff = TransitionMath.effectiveDurations(project)
            val starts = TransitionMath.clipStartsMs(project)
            for (i in eff.indices) {
                if (eff[i] <= 0L) continue
                if (!project.clips[i + 1].isImage) continue
                val start = starts[i + 1]
                if (start in posMs..posMs + 2500L) {
                    preloadIndex = i + 1
                    break
                }
            }
        }
        val clip = preloadIndex?.let { project.clips.getOrNull(it) }
        if (clip == null || !clip.isImage) {
            transitionImage.visibility = View.GONE
            return
        }
        transitionImage.visibility =
            if (activeIndex != null) View.VISIBLE else View.GONE
        val eff = ColorMath.effective(clip.color)
        val motionOffset = preloadIndex?.let {
            (posMs - project.clipStartMs(it))
                .coerceIn(0L, clip.durationMs)
        } ?: 0L
        val signature = clip.uri + "|" + eff.signature() + "|" + (clip.color?.lutId ?: "") + (clip.color?.lutStrength ?: 1f) + "|" +
            FrameMath.signature(project, clip) + "|" +
            MotionPreview.bakeSignature(clip, motionOffset)
        if (shownTransitionUri == clip.uri &&
            (shownTransitionSig == signature ||
                pendingTransitionSig == signature)
        ) return
        pendingTransitionSig = signature
        if (shownTransitionUri != clip.uri) {
            shownTransitionUri = clip.uri
            shownTransitionBitmap = null
            shownTransitionSig = null
            // صورة واردة سابقة كانت تبقى معروضة حتى يصل
            // التحميل الجديد (أو للأبد إن فشل)
            transitionImage.setImageBitmap(null)
        }
        val generation = ++transitionImageGeneration
        val uri = clip.uri
        lifecycleScope.launch(Dispatchers.IO) {
            val original = shownTransitionBitmap
                ?: MediaProbe.imageBitmapSampled(
                    this@StudioActivity, Uri.parse(uri)
                )
            val graded = if (original == null) {
                null
            } else try {
                val baseKey0 = clip.uri + "|" + eff.signature() + "|" + (clip.color?.lutId ?: "") + (clip.color?.lutStrength ?: 1f) +
                    "|" + FrameMath.signature(project, clip)
                if (framedTransitionKey == baseKey0 &&
                    framedTransitionBitmap != null
                ) {
                    MotionPreview.renderEffect(
                        framedTransitionBitmap!!, clip, motionOffset
                    )
                } else {
                val colored = if (eff.isIdentity &&
                    clip.color?.lutId == null) {
                    original
                } else {
                    val w = original.width
                    val h = original.height
                    val pixels = IntArray(w * h)
                    original.getPixels(pixels, 0, w, 0, 0, w, h)
                    val lutPixels = clip.color?.lutId?.let { id ->
                        LutCatalog.applyToPixels(
                            this@StudioActivity, id,
                            clip.color?.lutStrength ?: 1f, pixels)
                    } ?: pixels
                    android.graphics.Bitmap.createBitmap(
                        ColorMath.applyToPixels(lutPixels, w, h, eff),
                        w, h, android.graphics.Bitmap.Config.ARGB_8888
                    )
                }
                // إطار ومؤثر الصورة الواردة كما في التصدير،
                // واللوحة المؤطرة مخزنة بلا زمن المؤثر
                val baseKey = clip.uri + "|" + eff.signature() + "|" + (clip.color?.lutId ?: "") + (clip.color?.lutStrength ?: 1f) +
                    "|" + FrameMath.signature(project, clip)
                val framed = if (framedTransitionKey == baseKey) {
                    framedTransitionBitmap
                } else null
                val base = framed ?: FramePreview.render(
                    colored, project, clip
                ).also {
                    framedTransitionKey = baseKey
                    framedTransitionBitmap = it
                }
                MotionPreview.renderEffect(base, clip, motionOffset)
                }
            } catch (e: Exception) {
                original
            }
            withContext(Dispatchers.Main) {
                if (generation == transitionImageGeneration &&
                    shownTransitionUri == uri
                ) {
                    shownTransitionBitmap = original
                    shownTransitionSig = signature
                    pendingTransitionSig = null
                    transitionImage.setImageBitmap(graded)
                }
            }
        }
    }

    /**
     * وضع طبقات الانتقال عند زمن ما (1.8): نفس TransitionMath.poseAt
     * الذي تولّد تعبيراته تصديرَ FFmpeg. خارج النافذة تُصفّر كل
     * التحويلات وتختفي طبقة الواردة والحجاب.
     */
    private fun applyTransitionPose(posMs: Long) {
        if (!::transitionPlayerView.isInitialized) return
        val window = TransitionMath.windowAt(project, posMs)
        val type: String
        val u: Double
        val incomingIndex: Int
        when {
            window != null -> {
                type = window.type
                u = window.u
                incomingIndex = window.index + 1
            }
            engine.handoffClipIndex >= 0 && engine.handoffType != null -> {
                type = engine.handoffType!!
                u = 1.0
                incomingIndex = engine.handoffClipIndex
            }
            else -> {
                resetLayerPose(mainPlayerView)
                resetLayerPose(previewImage)
                applyImageMotionPose(posMs)
                transitionPlayerView.visibility = View.GONE
                transitionImage.visibility = View.GONE
                transitionShade.visibility = View.GONE
                return
            }
        }
        val pose = TransitionMath.poseAt(
            type, u, window?.easing
        )
        if (::poseBgView.isInitialized) {
            poseBgView.visibility = View.GONE
            poseBgKey = null
        }
        applyLayerPose(mainPlayerView, pose.outgoing)
        applyLayerPose(previewImage, pose.outgoing)
        // وضع حركة الصادرة/الواردة الصورة يُركّب فوق وضع
        // الانتقال تقريبياً في المعاينة (التصدير يخبزه في
        // المقطع قبل تركيب الانتقال تماماً)
        project.clips.getOrNull(window?.index ?: incomingIndex)
            ?.takeIf { it.isImage }
            ?.let { outgoing ->
                val idx = project.clips.indexOfFirst {
                    it.id == outgoing.id
                }
                composeImageMotion(
                    previewImage, outgoing,
                    posMs - project.clipStartMs(idx)
                )
            }
        val incoming = project.clips.getOrNull(incomingIndex)
        val incomingIsImage = incoming?.isImage == true
        transitionPlayerView.visibility =
            if (incomingIsImage) View.GONE else View.VISIBLE
        transitionImage.visibility =
            if (incomingIsImage) View.VISIBLE else View.GONE
        applyLayerPose(transitionPlayerView, pose.incoming)
        applyLayerPose(transitionImage, pose.incoming)
        incoming?.takeIf { it.isImage }?.let {
            composeImageMotion(
                transitionImage, it,
                posMs - project.clipStartMs(incomingIndex)
            )
        }
        if (pose.shadeAlpha > 0.001f) {
            transitionShade.visibility = View.VISIBLE
            val shadeColor = when {
                pose.shadeWhite -> Color.WHITE
                pose.shadeGray -> 0xFF808080.toInt()
                // كهرماني (255,176,64) كتصدير geq حرفياً
                pose.shadeAmber -> 0xFFFFB040.toInt()
                // فيروزي (0,150,160) كتصدير geq حرفياً
                pose.shadeTeal -> 0xFF0096A0.toInt()
                // قرمزي (180,20,40) كتصدير geq حرفياً
                pose.shadeCrimson -> 0xFFB41428.toInt()
                else -> Color.BLACK
            }
            if (shadeColorCache != shadeColor) {
                shadeColorCache = shadeColor
                transitionShade.setBackgroundColor(shadeColor)
            }
            transitionShade.alpha = pose.shadeAlpha
            // الحجاب على مستطيل الإطار فقط: أبيضه كان يبيّض
            // هوامش منطقة المعاينة خارج الإطار أيضاً
            val rect = poseFrameRect(transitionShade)
            shadeClipRect.set(
                rect.left.toInt(), rect.top.toInt(),
                (rect.left + rect.width).toInt(),
                (rect.top + rect.height).toInt()
            )
            transitionShade.clipBounds = shadeClipRect
        } else {
            transitionShade.visibility = View.GONE
            transitionShade.clipBounds = null
        }
    }

    /**
     * وضع حركة مقطع الصورة الحالي على عرضها (2.3): تحويل عرض
     * حي بنفس حساب MotionMath، والمؤثر مخبوز على اللوحة.
     */
    private fun applyImageMotionPose(posMs: Long) {
        if (!::previewImage.isInitialized) return
        val clip = if (posMs >= project.mainDurationMs) {
            project.clips.lastOrNull()
        } else {
            project.locateMain(posMs)?.let {
                project.clips.getOrNull(it.first)
            }
        }
        if (clip == null || !clip.isImage ||
            !MotionMath.isActive(clip)
        ) {
            previewImage.alpha = 1f
            previewImage.translationX = 0f
            previewImage.translationY = 0f
            previewImage.scaleX = 1f
            previewImage.scaleY = 1f
            previewImage.rotation = 0f
            previewImage.setBackgroundColor(Color.BLACK)
            if (::poseBgView.isInitialized) {
                poseBgView.visibility = View.GONE
                poseBgKey = null
            }
            return
        }
        val index = project.clips.indexOfFirst { it.id == clip.id }
        val offset = (posMs - project.clipStartMs(index))
            .coerceIn(0L, clip.durationMs)
        val pose = MotionMath.poseAt(clip, offset)
        val (ow, oh) = FrameMath.outputSize(project)
        val rect = TextMath.fitRect(
            previewImage.width.toFloat(),
            previewImage.height.toFloat(), ow, oh
        )
        previewImage.translationX = (pose.xFrac - 0.5f) * rect.width
        previewImage.translationY = (pose.yFrac - 0.5f) * rect.height
        previewImage.scaleX = pose.scale
        previewImage.scaleY = pose.scale
        previewImage.rotation = pose.rotationDeg
        previewImage.alpha = pose.opacity
        // الشفافية/التصغير يكشفان خلفية الوضع (لون إطار صلب
        // أو أسود) كما في التصدير وشييدر الفيديو، لا أسود
        // منطقة المعاينة دائماً. خلفية العرض شفافة حتى لا
        // تتحول هوامش FIT السوداء مع الوضع فوق الخلفية
        previewImage.setBackgroundColor(Color.TRANSPARENT)
        if (::poseBgView.isInitialized &&
            previewImage.width > 0 && previewImage.height > 0
        ) {
            val bg = MotionMath.poseBgColor(project, clip)
            val key = "$bg|${rect.left}|${rect.top}|" +
                "${rect.width}|${rect.height}|" +
                "${previewImage.width}|${previewImage.height}"
            if (key != poseBgKey) {
                poseBgKey = key
                val inset = android.graphics.drawable.InsetDrawable(
                    android.graphics.drawable.ColorDrawable(bg),
                    rect.left.toInt().coerceAtLeast(0),
                    rect.top.toInt().coerceAtLeast(0),
                    (previewImage.width - rect.left - rect.width)
                        .toInt().coerceAtLeast(0),
                    (previewImage.height - rect.top - rect.height)
                        .toInt().coerceAtLeast(0)
                )
                poseBgView.background =
                    android.graphics.drawable.LayerDrawable(
                        arrayOf(
                            android.graphics.drawable
                                .ColorDrawable(Color.BLACK),
                            inset
                        )
                    )
            }
            poseBgView.visibility = View.VISIBLE
        }
    }

    /** تركيب وضع حركة صورة فوق تحويل انتقال مطبق أصلاً. */
    private fun composeImageMotion(
        view: View, clip: VideoClip, offsetMs: Long
    ) {
        if (!MotionMath.isActive(clip)) return
        val pose = MotionMath.poseAt(
            clip, offsetMs.coerceIn(0L, clip.durationMs)
        )
        val rect = poseFrameRect(view)
        view.translationX += (pose.xFrac - 0.5f) * rect.width *
            view.scaleX
        view.translationY += (pose.yFrac - 0.5f) * rect.height *
            view.scaleY
        view.scaleX *= pose.scale
        view.scaleY *= pose.scale
        view.rotation += pose.rotationDeg
        view.alpha *= pose.opacity
    }

    private fun applyLayerPose(view: View, pose: TransitionMath.LayerPose) {
        view.alpha = pose.alpha
        if (view.width <= 0) return
        // كسور الوضع من إطار الإخراج (تصديراً)، فتُقاس على
        // مستطيله الملائم داخل منطقة المعاينة لا عليها كلها:
        // نسبة 9:16 في منطقة عريضة كانت تنزلق/تُمسح بضعف
        // المسافة الصحيحة. مركز المستطيل مركز المنطقة فمحور
        // التكبير/الدوران الافتراضي يبقى صحيحاً
        // مستطيل الإطار المخزّن (6.5): كان يُحسب ويُخصَّص
        // من جديد في كل استدعاء (أربع طبقات مع كل إطار)
        val rect = poseFrameRect(view)
        view.translationX = pose.txFrac * rect.width
        view.translationY = pose.tyFrac * rect.height
        view.scaleX = pose.scale * pose.scaleX
        view.scaleY = pose.scale * pose.scaleY
        view.rotation = pose.rotationDeg
        view.clipBounds = pose.clipFrac?.let { c ->
            poseClipRect.set(
                (rect.left + c[0] * rect.width).toInt(),
                (rect.top + c[1] * rect.height).toInt(),
                (rect.left + c[2] * rect.width).toInt(),
                (rect.top + c[3] * rect.height).toInt()
            )
            poseClipRect
        }
        if (pose.circleFrac != null || pose.shapeKind != null) {
            transitionOutlineProvider.circleFrac = pose.circleFrac
            transitionOutlineProvider.shapeKind = pose.shapeKind
            transitionOutlineProvider.shapeFrac = pose.shapeFrac
            transitionOutlineProvider.frameRect = rect
            view.outlineProvider = transitionOutlineProvider
            view.clipToOutline = true
            view.invalidateOutline()
        } else {
            view.clipToOutline = false
        }
        // تمويه معاينة: RenderEffect من API 31، وقبله تقريب
        // بالحجم والتلاشي في الوضع نفسه (التصدير تمويه حقيقي)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            // أثر التمويه كان يُنشأ من جديد كل إطار ولو
            // بنفس نصف القطر تقريباً: يُخزَّن بمفتاح بكسل
            if (pose.blurFrac > 0.01f) {
                val radiusPx = (pose.blurFrac * dp(18))
                    .toInt().coerceAtLeast(1)
                if (blurRadiusCache != radiusPx ||
                    blurEffectCache == null
                ) {
                    blurRadiusCache = radiusPx
                    blurEffectCache = android.graphics
                        .RenderEffect.createBlurEffect(
                            radiusPx.toFloat(),
                            radiusPx.toFloat(),
                            android.graphics.Shader
                                .TileMode.CLAMP
                        )
                }
                view.setRenderEffect(blurEffectCache)
            } else {
                view.setRenderEffect(null)
            }
        }
    }

    private fun resetLayerPose(view: View) {
        view.alpha = 1f
        view.translationX = 0f
        view.translationY = 0f
        view.scaleX = 1f
        view.scaleY = 1f
        view.rotation = 0f
        view.clipBounds = null
        view.clipToOutline = false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            view.setRenderEffect(null)
        }
    }

    /** حلقة إطارات لوضع الانتقال بين نبضات المحرك (50ms). */
    private val transitionFrameRunnable = object : Runnable {
        override fun run() {
            if (!::engine.isInitialized) {
                transitionFrameLoopRunning = false
                return
            }
            val pos = interpolatedPositionMs()
            applyTransitionPose(pos)
            // متوقفاً داخل نافذة الوضع ثابت وتطبّقه نبضات
            // المحرك: إبقاء الحلقة كان دوراناً 16ms بلا نهاية
            val active = engine.isPlaying
            if (active) {
                handler.postDelayed(this, 16L)
            } else {
                transitionFrameLoopRunning = false
            }
        }
    }

    private fun interpolatedPositionMs(): Long {
        if (!engine.isPlaying || engine.isStalled) return engine.positionMs
        val elapsed = android.os.SystemClock.uptimeMillis() -
            engine.lastTickUptimeMs
        return engine.positionMs + elapsed.coerceIn(0L, 120L)
    }

    private fun ensureTransitionFrameLoop() {
        if (!transitionFrameLoopRunning) {
            transitionFrameLoopRunning = true
            handler.post(transitionFrameRunnable)
        }
    }

    /**
     * عرض صورة المقطع بلونها (1.7): نفس صيغة ColorMath على البكسلات.
     * أثناء سحب منزلق تُخنق إعادة الحساب 70ms وتُهمل النتائج القديمة
     * بجيل متزايد حتى لا تعلق الواجهة ولا يقفز لون سابق فوق الحالي.
     */
    private fun renderGradedImage(clip: VideoClip) {
        val original = shownImageBitmap ?: return
        val eff = ColorMath.effective(clip.color)
        val clipIndex = project.clips.indexOfFirst { it.id == clip.id }
        val motionOffset = if (clipIndex >= 0) {
            (engine.positionMs - project.clipStartMs(clipIndex))
                .coerceIn(0L, clip.durationMs)
        } else 0L
        val signature = clip.uri + "|" + eff.signature() + "|" + (clip.color?.lutId ?: "") + (clip.color?.lutStrength ?: 1f) + "|" +
            FrameMath.signature(project, clip) + "|" +
            MotionPreview.bakeSignature(clip, motionOffset)
        // نبضات المحرك كل 50ms تستدعي هذا: بلا تذكّر المعلّق كان
        // الخنق 70ms يتأجل للأبد أثناء التشغيل ولا يتحدث اللون
        if (signature == shownImageGradeSig ||
            signature == pendingImageGradeSig
        ) return
        pendingImageGradeSig = signature
        if (eff.isIdentity && clip.color?.lutId == null) {
            // سحب عائد للهوية أثناء حساب معلّق/جارٍ: بلا إلغاء
            // كانت النتيجة القديمة تصل فوق الأصل فيومض لون سابق
            pendingImageGradeSig = null
            imageGradeGeneration++
            imageGradeRunnable?.let { handler.removeCallbacks(it) }
            imageGradeRunnable = null
            shownImageGradeSig = signature
            // بلا لون لكن بإطار/مؤثر: لوحة مؤطرة فوراً
            // (2.1/2.3) مخزنة بلا زمن المؤثر المتحرك
            val baseKey = clip.uri + "|" + eff.signature() + "|" + (clip.color?.lutId ?: "") + (clip.color?.lutStrength ?: 1f) +
                "|" + FrameMath.signature(project, clip)
            val framed = synchronized(imageGradeLock) {
                if (framedImageKey == baseKey) {
                    framedImageBitmap
                } else {
                    FramePreview.render(original, project, clip)
                        .also {
                            framedImageKey = baseKey
                            framedImageBitmap = it
                        }
                }
            }
            previewImage.setImageBitmap(
                MotionPreview.renderEffect(
                    framed ?: original, clip, motionOffset
                )
            )
            return
        }
        imageGradeRunnable?.let { handler.removeCallbacks(it) }
        val generation = ++imageGradeGeneration
        val runnable = Runnable {
            lifecycleScope.launch(Dispatchers.Default) {
                // حسابات متزامنة على صورة 1920px كانت مصفوفات
                // وBitmaps متوازية بذروة ذاكرة؛ القفل يسلّسها
                // والمتجاوَز يُتخطى عند دوره بلا هدر
                val bmp = synchronized(imageGradeLock) {
                    if (generation != imageGradeGeneration) {
                        null
                    } else try {
                        val baseKey = clip.uri + "|" +
                            eff.signature() + "|" + (clip.color?.lutId ?: "") + (clip.color?.lutStrength ?: 1f) + "|" +
                            FrameMath.signature(project, clip)
                        val framed = if (
                            framedImageKey == baseKey
                        ) {
                            framedImageBitmap
                        } else {
                            val w = original.width
                            val h = original.height
                            val pixels = IntArray(w * h)
                            original.getPixels(
                                pixels, 0, w, 0, 0, w, h
                            )
                            val lutPixels = clip.color?.lutId
                                ?.let { id ->
                                    LutCatalog.applyToPixels(
                                        this@StudioActivity, id,
                                        clip.color?.lutStrength ?: 1f,
                                        pixels)
                                } ?: pixels
                            val graded = ColorMath.applyToPixels(
                                lutPixels, w, h, eff
                            )
                            val colored = android.graphics.Bitmap
                                .createBitmap(
                                    graded, w, h,
                                    android.graphics.Bitmap.Config
                                        .ARGB_8888
                                )
                            FramePreview.render(
                                colored, project, clip
                            ).also {
                                framedImageKey = baseKey
                                framedImageBitmap = it
                            }
                        }
                        MotionPreview.renderEffect(
                            framed ?: original, clip, motionOffset
                        )
                    } catch (e: Exception) {
                        null
                    }
                }
                if (bmp == null) {
                    // فشل/تجاوز: حرّر المعلّق حتى تعيد النبضة
                    // التالية المحاولة بدل تعليق اللون للأبد
                    withContext(Dispatchers.Main) {
                        if (generation == imageGradeGeneration &&
                            pendingImageGradeSig == signature
                        ) pendingImageGradeSig = null
                    }
                    return@launch
                }
                withContext(Dispatchers.Main) {
                    if (generation == imageGradeGeneration &&
                        shownImageUri == clip.uri
                    ) {
                        shownImageGradeSig = signature
                        pendingImageGradeSig = null
                        previewImage.setImageBitmap(bmp)
                    }
                }
            }
        }
        imageGradeRunnable = runnable
        handler.postDelayed(runnable, 70L)
    }

    private fun loadWaveformsAndThumbs() {
        // إبطال ذاكرة مقاطع حُذفت
        val alive = project.clips.map { it.id }.toSet()
        clipThumbsCache.keys.retainAll(alive)
        clipWaveCache.keys.retainAll(alive)
        publishClipMedia()
        project.clips.forEach { clip ->
            // مفتاح جارٍ: إعادة تحميل أثناء الاستخراج كانت تطلق
            // جلسات FFmpeg/مسترجعات مكررة لنفس المقطع
            val thumbKey = "thumb:${clip.id}:${clip.uri}"
            if (clipThumbsCache[clip.id]?.first != clip.uri &&
                mediaInFlight.add(thumbKey)
            ) {
                lifecycleScope.launch(Dispatchers.IO) {
                    val thumbs = if (clip.isImage) {
                        listOfNotNull(
                            MediaProbe.imageBitmapSampled(
                                this@StudioActivity, Uri.parse(clip.uri), 320
                            )
                        )
                    } else {
                        MediaProbe.thumbnails(
                            this@StudioActivity, Uri.parse(clip.uri),
                            clip.sourceDurationMs, count = 10, heightPx = 96
                        )
                    }
                    withContext(Dispatchers.Main) {
                        mediaInFlight.remove(thumbKey)
                        if (project.clipById(clip.id)?.uri == clip.uri) {
                            clipThumbsCache[clip.id] = clip.uri to thumbs
                            publishClipMedia()
                        }
                    }
                }
            }
            val waveKey = "wave:${clip.id}:${clip.uri}"
            if (clip.hasAudio && !clip.isImage &&
                clipWaveCache[clip.id]?.first != clip.uri &&
                mediaInFlight.add(waveKey)
            ) {
                lifecycleScope.launch(Dispatchers.IO) {
                    val input = resolveFfmpegInput(clip.uri)
                    val peaks = AudioWaveformExtractor.extractWaveformFromInput(
                        this@StudioActivity, input, "clip:${clip.uri}", 800
                    )
                    withContext(Dispatchers.Main) {
                        mediaInFlight.remove(waveKey)
                        if (peaks != null &&
                            project.clipById(clip.id)?.uri == clip.uri
                        ) {
                            clipWaveCache[clip.id] = clip.uri to peaks
                            publishClipMedia()
                        }
                    }
                }
            }
        }
        project.audioClips.forEach { loadAudioWaveform(it) }
    }

    private fun publishClipMedia() {
        timeline.clipThumbnails = clipThumbsCache.mapValues { it.value.second }
        timeline.clipWaveforms = clipWaveCache.mapValues { it.value.second }
        timeline.invalidate()
    }

    private fun loadAudioWaveform(clip: AudioClip) {
        if (waveforms.containsKey(clip.id)) {
            timeline.audioWaveforms = waveforms
            return
        }
        val key = "audioWave:${clip.id}:${clip.uri}"
        if (!mediaInFlight.add(key)) return
        lifecycleScope.launch(Dispatchers.IO) {
            val input = resolveFfmpegInput(clip.uri)
            val peaks = AudioWaveformExtractor.extractWaveformFromInput(
                this@StudioActivity, input, "audio:${clip.uri}", 800
            )
            withContext(Dispatchers.Main) {
                mediaInFlight.remove(key)
                if (peaks != null) {
                    waveforms[clip.id] = peaks
                    timeline.audioWaveforms = waveforms
                    timeline.invalidate()
                }
            }
        }
    }

    private fun resolveFfmpegInput(uriString: String): String {
        val uri = Uri.parse(uriString)
        return if (uri.scheme == "file") uri.path ?: uriString
        else FFmpegKitConfig.getSafParameterForRead(this, uri)
    }

    private fun syncTextOverlay(posMs: Long) {
        if (!::textOverlay.isInitialized) return
        if (project.textItems.isEmpty() && panelMode != "text") {
            if (textOverlay.visibility != View.GONE) {
                textOverlay.visibility = View.GONE
            }
            return
        }
        if (textOverlay.visibility != View.VISIBLE) {
            textOverlay.visibility = View.VISIBLE
        }
        textOverlay.project = project
        textOverlay.selectedId = if (selectedKind == "text") selectedId else null
        textOverlay.editing = panelMode == "text"
        textOverlay.timeMs = posMs
        textOverlay.invalidate()
    }

    private fun syncSubtitlePreview(posMs: Long) {
        if (!::subtitlePreview.isInitialized) return
        if (project.subtitleCues.isEmpty() && panelMode != "subtitle") {
            if (subtitlePreview.visibility != View.GONE) {
                subtitlePreview.visibility = View.GONE
            }
            return
        }
        if (subtitlePreview.visibility != View.VISIBLE) {
            subtitlePreview.visibility = View.VISIBLE
        }
        subtitlePreview.project = project
        subtitlePreview.selectedId =
            if (selectedKind == "subtitle") selectedId else null
        subtitlePreview.editing = panelMode == "subtitle"
        subtitlePreview.timeMs = posMs
        subtitlePreview.invalidate()
    }

    private fun syncOverlayPreview(posMs: Long) {
        if (!::overlayPreview.isInitialized) return
        overlayPreview.update(
            project, posMs,
            playing = ::engine.isInitialized && engine.isPlaying &&
                !engine.isStalled,
            selectedId = if (selectedKind == "overlay") selectedId else null,
            editing = panelMode == "overlay"
        )
    }

    private fun onEngineTick(posMs: Long, playing: Boolean) {
        updateMuteButton()
        if (!::timeline.isInitialized) return
        if (previewUntilMs > 0L && posMs >= previewUntilMs) {
            previewUntilMs = 0L
            engine.pause()
            return
        }
        timeline.playheadMs = posMs
        updatePreviewImage(posMs)
        updateTransitionImage(posMs)
        applyTransitionPose(posMs)
        if (playing) ensureTransitionFrameLoop()
        if (::textOverlay.isInitialized) textOverlay.timeMs = posMs
        syncOverlayPreview(posMs)
        syncSubtitlePreview(posMs)
        // نص الوقت بعُشر ثانية: تحديثه مع كل نبضة كان إعادة
        // قياس/رسم بلا تغير مرئي (3.1)
        val tenth = posMs / 100L
        if (tenth != lastTimeTenth ||
            project.durationMs != lastTimeDuration
        ) {
            lastTimeTenth = tenth
            lastTimeDuration = project.durationMs
            timeLabel.text =
                "${AudioMath.formatTime(posMs)} / ${AudioMath.formatTime(project.durationMs)}"
        }
        if (lastPlayingIcon != playing) {
            lastPlayingIcon = playing
            playButton.setImageResource(
                if (playing) R.drawable.ic_pause_24 else R.drawable.ic_play_24
            )
        }
    }

    // ---------- التحديد والشريط السياقي ----------
    private fun select(kind: String, id: String?) {
        selectedKind = kind
        selectedId = id
        timeline.select(kind, id)
        refreshContextualBar()
        if (panelMode == "audio" && kind != "audio") closePanel()
        if (panelMode == "text" && kind != "text") closePanel()
        if (panelMode == "clip" && kind != "main") closePanel()
        if (panelMode == "color" && kind != "main") closePanel()
        if (panelMode == "frame" && kind != "main") closePanel()
        if (panelMode == "motion" && kind != "main") closePanel()
        if (panelMode == "enhance" && kind != "main") closePanel()
        if (panelMode == "transition" && kind != "transition") closePanel()
        if (panelMode == "overlay" && kind != "overlay") closePanel()
        if (panelMode == "subtitle" && kind != "subtitle" &&
            kind != "none"
        ) closePanel()
        // إدراج موسيقى من عمود المسارات ولوحة الأصلي/إضافة التراكب
        // مفتوحة كان يترك لوحة قديمة فوق تحديد صوتي جديد
        if ((panelMode == "original" || panelMode == "overlayAdd") &&
            kind == "audio"
        ) closePanel()
        // تبديل التحديد أثناء فتح لوحة ينقل اللوحة للكتلة الجديدة
        if (panelMode == "audio" && kind == "audio" && id != panelItemId) {
            project.audioById(id)?.let { showAudioPanel(it) }
        }
        if (panelMode == "text" && kind == "text" && id != panelItemId) {
            project.textById(id)?.let { showTextPanel(it) }
        }
        if (panelMode == "clip" && kind == "main" && id != panelItemId) {
            project.clipById(id)?.let { showClipPanel(it) }
        }
        if (panelMode == "color" && kind == "main" && id != panelItemId) {
            project.clipById(id)?.let { showColorPanel(it) }
        }
        if (panelMode == "frame" && kind == "main" && id != panelItemId) {
            project.clipById(id)?.let { showFramePanel(it) }
        }
        if (panelMode == "motion" && kind == "main" && id != panelItemId) {
            project.clipById(id)?.let { showMotionPanel(it) }
        }
        if (panelMode == "enhance" && kind == "main" && id != panelItemId) {
            project.clipById(id)?.let { showEnhancePanel(it) }
        }
        if (panelMode == "overlay" && kind == "overlay" && id != panelItemId) {
            project.overlayById(id)?.let { showOverlayPanel(it) }
        }
        if (panelMode == "overlayAdd" && kind == "overlay") {
            project.overlayById(id)?.let { showOverlayPanel(it) }
        }
        if (panelMode == "subtitle" && kind == "subtitle" &&
            id != panelItemId
        ) {
            showSubtitlePanel(project.subtitleById(id))
        }
        // نقر علامة انتقال يفتح لوحتها مباشرة
        if (kind == "transition" && id != null &&
            (panelMode != "transition" || panelItemId != id)
        ) {
            project.clipById(id)?.let {
                showTransitionPanel(it, seekToWindow = true)
            }
        }
        syncTextOverlay(engine.positionMs)
        syncOverlayPreview(engine.positionMs)
        syncSubtitlePreview(engine.positionMs)
    }

    private fun refreshContextualBar() {
        if (panelMode != null) {
            contextualScroll.visibility = View.GONE
            return
        }
        contextualBar.removeAllViews()
        when (selectedKind) {
            "audio" -> {
                val clip = project.audioById(selectedId)
                if (clip == null) {
                    contextualScroll.visibility = View.GONE
                    return
                }
                contextualScroll.visibility = View.VISIBLE
                contextualBar.addView(contextTool(R.drawable.ic_cut_24, "تقسيم") {
                    splitSelectedAudio()
                })
                contextualBar.addView(contextTool(R.drawable.ic_copy_24, "تكرار") {
                    if (clip.locked) {
                        toast("الكتلة مقفلة — افتح القفل أولاً")
                        return@contextTool
                    }
                    beginEdit()
                    val copy = ProjectOps.duplicateAudio(project, clip.id)
                    if (copy != null) {
                        changed(structural = true)
                        loadAudioWaveform(copy)
                        select("audio", copy.id)
                    }
                    endEdit()
                })
                contextualBar.addView(contextTool(R.drawable.ic_delete_24, "حذف") {
                    if (clip.locked) {
                        toast("الكتلة مقفلة — افتح القفل أولاً")
                    } else {
                        beginEdit()
                        project.audioClips.remove(clip)
                        waveforms.remove(clip.id)
                        changed(structural = true)
                        endEdit()
                        select("none", null)
                        closePanel()
                    }
                })
                contextualBar.addView(
                    contextTool(
                        if (clip.locked) R.drawable.ic_lock_24 else R.drawable.ic_lock_open_24,
                        if (clip.locked) "مقفل" else "قفل"
                    ) {
                        beginEdit()
                        clip.locked = !clip.locked
                        changed()
                        endEdit()
                        refreshContextualBar()
                    }
                )
                contextualBar.addView(contextTool(R.drawable.ic_replace_24, "استبدال") {
                    openMusicSheet(replaceId = clip.id)
                })
                contextualBar.addView(contextTool(R.drawable.ic_keyframe_main, "كي فريم") {
                    showAudioPanel(clip)
                    addKeyframeAtPlayhead()
                })
                if (clip.isVoice) {
                    contextualBar.addView(
                        contextTool(R.drawable.ic_mic_24, "إعادة تسجيل") {
                            reRecordVoice(clip)
                        }
                    )
                } else {
                    contextualBar.addView(
                        contextTool(R.drawable.ic_beats_24, "بيتات") {
                            showAudioPanel(clip)
                        }
                    )
                }
                contextualBar.addView(contextTool(R.drawable.ic_tune_24, "خيارات") {
                    showAudioPanel(clip)
                })
            }
            "text" -> {
                val item = project.textById(selectedId)
                if (item == null) {
                    contextualScroll.visibility = View.GONE
                    return
                }
                contextualScroll.visibility = View.VISIBLE
                contextualBar.addView(contextTool(R.drawable.ic_edit_24, "تحرير") {
                    showTextPanel(item, focusEditor = true)
                })
                contextualBar.addView(contextTool(R.drawable.ic_cut_24, "تقسيم") {
                    splitText(item)
                })
                contextualBar.addView(contextTool(R.drawable.ic_copy_24, "تكرار") {
                    duplicateText(item)
                })
                contextualBar.addView(contextTool(R.drawable.ic_delete_24, "حذف") {
                    deleteText(item)
                })
                contextualBar.addView(
                    contextTool(
                        if (item.locked) R.drawable.ic_lock_24 else R.drawable.ic_lock_open_24,
                        if (item.locked) "مقفل" else "قفل"
                    ) { toggleLockText(item) }
                )
                contextualBar.addView(contextTool(R.drawable.ic_keyframe_main, "كي فريم") {
                    showTextPanel(item)
                    addTextKeyframe(item)
                })
                contextualBar.addView(contextTool(R.drawable.ic_tune_24, "خيارات") {
                    showTextPanel(item)
                })
            }
            "overlay" -> {
                val item = project.overlayById(selectedId)
                if (item == null) {
                    contextualScroll.visibility = View.GONE
                    return
                }
                contextualScroll.visibility = View.VISIBLE
                contextualBar.addView(contextTool(R.drawable.ic_edit_24, "تحرير") {
                    showOverlayPanel(item)
                })
                contextualBar.addView(contextTool(R.drawable.ic_cut_24, "تقسيم") {
                    splitOverlay(item)
                })
                contextualBar.addView(contextTool(R.drawable.ic_copy_24, "تكرار") {
                    duplicateOverlay(item)
                })
                contextualBar.addView(contextTool(R.drawable.ic_delete_24, "حذف") {
                    deleteOverlay(item)
                })
                contextualBar.addView(
                    contextTool(
                        if (item.locked) R.drawable.ic_lock_24
                        else R.drawable.ic_lock_open_24,
                        if (item.locked) "مقفل" else "قفل"
                    ) { toggleLockOverlay(item) }
                )
                contextualBar.addView(contextTool(R.drawable.ic_keyframe_main, "كي فريم") {
                    showOverlayPanel(item)
                    addOverlayKeyframe(item)
                })
                contextualBar.addView(contextTool(R.drawable.ic_add_24, "تراكب آخر") {
                    openOverlayAdd()
                })
                contextualBar.addView(contextTool(R.drawable.ic_tune_24, "خيارات") {
                    showOverlayPanel(item)
                })
            }
            "subtitle" -> {
                val cue = project.subtitleById(selectedId)
                if (cue == null) {
                    contextualScroll.visibility = View.GONE
                    return
                }
                contextualScroll.visibility = View.VISIBLE
                contextualBar.addView(
                    contextTool(R.drawable.ic_edit_24, "تحرير") {
                        showSubtitlePanel(cue)
                    }
                )
                contextualBar.addView(
                    contextTool(R.drawable.ic_copy_24, "تكرار") {
                        duplicateSubtitle(cue)
                    }
                )
                contextualBar.addView(
                    contextTool(R.drawable.ic_delete_24, "حذف") {
                        deleteSubtitle(cue)
                    }
                )
                contextualBar.addView(
                    contextTool(
                        if (cue.locked) R.drawable.ic_lock_24
                        else R.drawable.ic_lock_open_24,
                        if (cue.locked) "مقفل" else "قفل"
                    ) { toggleLockSubtitle(cue) }
                )
                contextualBar.addView(
                    contextTool(R.drawable.ic_add_24, "سطر جديد") {
                        addSubtitleCue()
                    }
                )
                contextualBar.addView(
                    contextTool(R.drawable.ic_mic_24, "تعليق صوتي") {
                        recordVoiceover()
                    }
                )
                contextualBar.addView(
                    contextTool(R.drawable.ic_tune_24, "خيارات") {
                        showSubtitlePanel(cue)
                    }
                )
            }
            "main" -> {
                val clip = project.clipById(selectedId)
                if (clip == null) {
                    contextualScroll.visibility = View.GONE
                    return
                }
                contextualScroll.visibility = View.VISIBLE
                contextualBar.addView(contextTool(R.drawable.ic_trim_24, "قص وسرعة") {
                    showClipPanel(clip)
                })
                contextualBar.addView(contextTool(R.drawable.ic_color_lens_24, "فلاتر") {
                    showColorPanel(clip)
                })
                contextualBar.addView(contextTool(R.drawable.ic_canvas_24, "الإطار") {
                    showFramePanel(clip)
                })
                contextualBar.addView(contextTool(R.drawable.ic_bolt_24, "حركة ومؤثرات") {
                    showMotionPanel(clip)
                })
                contextualBar.addView(contextTool(R.drawable.ic_tune_24, "تحسين") {
                    showEnhancePanel(clip)
                })
                contextualBar.addView(contextTool(R.drawable.ic_swap_24, "انتقال") {
                    openTransitionForClip(clip)
                })
                contextualBar.addView(contextTool(R.drawable.ic_cut_24, "تقسيم") {
                    clipAction("split", clip)
                })
                contextualBar.addView(contextTool(R.drawable.ic_copy_24, "تكرار") {
                    clipAction("duplicate", clip)
                })
                contextualBar.addView(contextTool(R.drawable.ic_delete_24, "حذف") {
                    clipAction("delete", clip)
                })
                contextualBar.addView(contextTool(R.drawable.ic_add_24, "إضافة بعده") {
                    clipAction("addAfter", clip)
                })
                contextualBar.addView(contextTool(R.drawable.ic_replace_24, "استبدال") {
                    clipAction("replace", clip)
                })
                contextualBar.addView(
                    contextTool(
                        if (clip.locked) R.drawable.ic_lock_24
                        else R.drawable.ic_lock_open_24,
                        if (clip.locked) "مقفل" else "قفل"
                    ) { clipAction("lock", clip) }
                )
                contextualBar.addView(contextTool(R.drawable.ic_volume_up_24, "الصوت الأصلي") {
                    showOriginalPanel()
                })
            }
            "transition" -> {
                val clip = project.clipById(selectedId)
                val index = project.clips.indexOfFirst { it.id == selectedId }
                if (clip == null || index < 0 ||
                    index >= project.clips.lastIndex
                ) {
                    contextualScroll.visibility = View.GONE
                    return
                }
                contextualScroll.visibility = View.VISIBLE
                contextualBar.addView(contextTool(R.drawable.ic_swap_24, "تحرير الانتقال") {
                    showTransitionPanel(clip, seekToWindow = true)
                })
                contextualBar.addView(contextTool(R.drawable.ic_preview_24, "معاينة") {
                    if (clip.transitionAfter == null) {
                        toast("اختر نوع انتقال أولاً للمعاينة")
                        showTransitionPanel(clip, seekToWindow = true)
                    } else {
                        previewTransition(index)
                    }
                })
                contextualBar.addView(contextTool(R.drawable.ic_delete_24, "إزالة الانتقال") {
                    val right = project.clips.getOrNull(index + 1)
                    if (clip.locked || right?.locked == true) {
                        toast("المقطع مقفل — افتح القفل أولاً")
                    } else if (clip.transitionAfter == null) {
                        toast("لا انتقال على هذا الحدّ")
                    } else {
                        beginEdit()
                        clip.transitionAfter = null
                        changedTransition(seekPreview = true)
                        endEdit()
                        refreshContextualBar()
                        refreshTransitionPanel()
                    }
                })
            }
            else -> contextualScroll.visibility = View.GONE
        }
    }

    private fun contextTool(iconRes: Int, label: String, onClick: () -> Unit): View =
        StudioUi.toolButton(this, iconRes, label, onClick = onClick).apply {
            // عرض ثابت داخل الشريط القابل للتمرير بدل وزن ينهار لصفر
            layoutParams = LinearLayout.LayoutParams(
                dp(72), ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }

    private fun splitSelectedAudio() {
        val clip = project.audioById(selectedId) ?: return
        if (clip.locked) {
            toast("الكتلة مقفلة — افتح القفل أولاً")
            return
        }
        beginEdit()
        val right = ProjectOps.splitAudio(project, clip.id, engine.positionMs)
        if (right == null) {
            toast("حرّك رأس التشغيل داخل الكتلة (بعيداً عن الحواف) للتقسيم")
        } else {
            changed(structural = true)
            waveforms[right.id] = waveforms[clip.id] ?: FloatArray(0)
            timeline.audioWaveforms = waveforms
            select("audio", right.id)
            toast("قُسّمت الكتلة عند رأس التشغيل")
        }
        endEdit()
    }

    private fun addKeyframeAtPlayhead() {
        if (selectedKind == "main") {
            val clip = project.clipById(selectedId)
            if (clip != null) {
                if (panelMode != "motion") showMotionPanel(clip)
                val index = project.clips.indexOfFirst { it.id == clip.id }
                val offset = engine.positionMs -
                    project.clipStartMs(index)
                if (clip.locked) {
                    toast("المقطع مقفل — افتح القفل أولاً")
                } else if (offset !in 0..clip.durationMs) {
                    toast("حرّك رأس التشغيل داخل المقطع أولاً")
                } else {
                    beginEdit()
                    MotionOps.upsertKeyframe(clip, offset)
                    changedMotion()
                    endEdit()
                    toast("أُضيفت نقطة كي فريم ◆ — اسحبها على المقطع")
                    refreshMotionPanel()
                }
                return
            }
        }
        if (selectedKind == "overlay") {
            val item = project.overlayById(selectedId)
            if (item != null) {
                if (panelMode != "overlay") showOverlayPanel(item)
                addOverlayKeyframe(item)
                return
            }
        }
        if (selectedKind == "text") {
            val item = project.textById(selectedId)
            if (item != null) {
                if (panelMode != "text") showTextPanel(item)
                addTextKeyframe(item)
                return
            }
        }
        val clip = project.audioById(selectedId)
        if (selectedKind != "audio" || clip == null) {
            toast("حدّد مقطعاً أو كتلة موسيقى أو نص أو تراكب أولاً لإضافة كي فريم")
            return
        }
        if (clip.locked) {
            toast("الكتلة مقفلة — افتح القفل أولاً")
            return
        }
        val offset = engine.positionMs - clip.startMs
        if (offset !in 0..clip.durationMs) {
            toast("حرّك رأس التشغيل داخل كتلة الموسيقى أولاً")
            return
        }
        beginEdit()
        val current = AudioMath.keyframeVolume(clip.keyframes, offset, clip.volume)
        ProjectOps.upsertKeyframe(clip, offset, current)
        changed()
        endEdit()
        toast("أُضيفت نقطة كي فريم — اسحبها على الكتلة لرفع/خفض المستوى")
        if (panelMode == "audio") showAudioPanel(clip)
    }

    // ---------- اللوحات ----------

    /**
     * عرض لوحة واحدة فقط دائماً: تستبدل أي لوحة سابقة، ارتفاعها
     * متكيف مع الشاشة حتى لا تسحق المعاينة، وإعادة بنائها لنفس
     * الكتلة تحفظ موضع تمريرها فلا يقفز المستخدم للأعلى كل نقرة.
     */
    /** تسجيل/عدّ جارٍ: لا مسار يسرق الواجهة منه فيبقى الميكروفون يتيماً. */
    private fun recordingActive(): Boolean =
        ::voiceRecordPanel.isInitialized && voiceRecordPanel.isActive

    private fun blockWhileRecording(): Boolean {
        if (!recordingActive()) return false
        toast("جارٍ التسجيل — أوقفه أو ألغه من لوحته أولاً")
        return true
    }

    private fun setPanelView(
        mode: String, itemId: String?, view: View, preferredDp: Int
    ) {
        // أي لوحة أخرى (علامة انتقال على الخط المضغوط مثلاً)
        // كانت تستبدل لوحة التسجيل فيعمل الميكروفون بلا واجهة
        // حتى حدّ 15 دقيقة ثم يُدرج تعليقاً مفاجئاً
        if (mode != "record" && panelMode == "record" &&
            recordingActive()
        ) {
            toast("جارٍ التسجيل — أوقفه أو ألغه من لوحته أولاً")
            return
        }
        val samePanel = panelMode == mode && panelItemId == itemId
        val oldScroll = if (samePanel) {
            findPanelScroll(panelContainer.getChildAt(0))?.scrollY ?: 0
        } else 0
        panelMode = mode
        panelItemId = itemId
        val screenDp = (resources.displayMetrics.heightPixels /
            resources.displayMetrics.density).toInt()
        view.layoutParams = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            dp(StudioNav.panelHeightDp(screenDp, preferredDp))
        )
        panelContainer.removeAllViews()
        panelContainer.addView(view)
        panelContainer.visibility = View.VISIBLE
        bottomBar.visibility = View.GONE
        contextualScroll.visibility = View.GONE
        timeline.compactMainOnly = true
        if (oldScroll > 0) {
            val scroll = findPanelScroll(view)
            scroll?.post { scroll.scrollTo(0, oldScroll) }
        }
    }

    private fun findPanelScroll(view: View?): android.widget.ScrollView? {
        if (view is android.widget.ScrollView) return view
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                findPanelScroll(view.getChildAt(i))?.let { return it }
            }
        }
        return null
    }

    private fun hideKeyboard() {
        val imm = getSystemService(
            android.content.Context.INPUT_METHOD_SERVICE
        ) as? android.view.inputmethod.InputMethodManager
        imm?.hideSoftInputFromWindow(
            currentFocus?.windowToken ?: window.decorView.windowToken, 0
        )
        currentFocus?.clearFocus()
    }

    private fun showAudioPanel(clip: AudioClip) {
        // رأس التشغيل خارج الكتلة = تعديلات مستوى/تلاشٍ لا تُسمع
        // فتبدو ميتة (2.8): انتقل لبدايتها كما باقي اللوحات
        val pos = engine.positionMs
        if (pos < clip.startMs || pos >= clip.endMs) {
            directSeek(clip.startMs + minOf(10L, clip.durationMs / 2))
        }
        setPanelView("audio", clip.id, musicPanel.audioPanel(clip), 270)
    }

    private fun showOriginalPanel() {
        setPanelView("original", null, musicPanel.originalPanel(), 270)
    }

    private fun showTextPanel(
        item: TextItem, focusEditor: Boolean = false, seekIfOutside: Boolean = true
    ) {
        // إن كان رأس التشغيل خارج الكتلة انتقل لبدايتها حتى يُرى النص أثناء التحرير
        val pos = engine.positionMs
        if (seekIfOutside && (pos < item.startMs || pos >= item.endMs)) {
            directSeek(item.startMs + minOf(10L, item.durationMs / 2))
        }
        setPanelView("text", item.id, textPanel.textPanel(item), 280)
        syncTextOverlay(engine.positionMs)
        if (focusEditor) handler.post { textPanel.focusEditor() }
    }

    /**
     * بحث لعرض مقطع مختار بفلتره (7.2.3): واردة بانتقال
     * سابق يُبحث لما بعد نافذة الانتقال أو منتصفها، لا
     * لبدايتها داخل النافذة ممزوجة بالصادرة.
     */
    private fun seekToVisibleClip(index: Int, clip: VideoClip) {
        val incoming = if (index > 0) {
            TransitionMath.effectiveDurationMs(project, index - 1)
        } else 0L
        StudioNav.visibleClipSeekMs(
            project.clipStartMs(index), clip.durationMs,
            incoming, engine.positionMs
        )?.let { directSeek(it) }
    }

    // ---------- لوحة القص والمقاطع (ClipPanel.Host) ----------
    private fun showClipPanel(clip: VideoClip, seekIfOutside: Boolean = true) {
        val index = project.clips.indexOfFirst { it.id == clip.id }
        if (seekIfOutside && index >= 0) {
            seekToVisibleClip(index, clip)
        }
        setPanelView("clip", clip.id, clipPanel.clipPanel(clip), 280)
    }

    override fun pausePreview() {
        if (::engine.isInitialized) engine.pause()
    }

    override fun refreshClipPanel() {
        if (panelMode != "clip") return
        val clip = project.clipById(panelItemId)
        if (clip == null) closePanel() else showClipPanel(clip, seekIfOutside = false)
    }

    override fun changedClips(reload: Boolean, resyncPreview: Boolean) {
        // تعديل بنيوي يحرّك التوقيت: موعد إيقاف معاينة انتقال
        // سابق كان يوقف تشغيلاً لاحقاً في موضع لا علاقة له
        previewUntilMs = 0L
        syncTimelineAfterChange(structural = reload)
        emptyPreview.visibility =
            if (project.clips.isEmpty()) View.VISIBLE else View.GONE
        if (engine.positionMs > project.durationMs) {
            directSeek(project.durationMs)
        }
        if (reload) {
            engine.load(project, engine.positionMs)
            loadWaveformsAndThumbs()
        } else if (resyncPreview) {
            engine.refreshPosition()
        }
        updatePreviewImage(engine.positionMs)
        updateTransitionImage(engine.positionMs)
        applyTransitionPose(engine.positionMs)
        syncTextOverlay(engine.positionMs)
        syncOverlayPreview(engine.positionMs)
        scheduleSave()
    }

    private fun openClipTool() {
        if (project.clips.isEmpty()) {
            pendingAddAfterId = null
            addClipsLauncher.launch(arrayOf("video/*", "image/*"))
            return
        }
        val atPlayhead = project.locateMain(engine.positionMs)
            ?.let { project.clips.getOrNull(it.first) }
        val clip = project.clipById(selectedId)?.takeIf { selectedKind == "main" }
            ?: atPlayhead ?: project.clips.first()
        select("main", clip.id)
        showClipPanel(clip)
    }

    // ---------- لوحة الفلاتر والألوان (ColorPanel.Host) ----------
    private fun showColorPanel(clip: VideoClip, seekIfOutside: Boolean = true) {
        val index = project.clips.indexOfFirst { it.id == clip.id }
        if (seekIfOutside && index >= 0) {
            seekToVisibleClip(index, clip)
        }
        setPanelView("color", clip.id, colorPanel.colorPanel(clip), 290)
    }

    private fun openColorTool() {
        if (project.clips.isEmpty()) {
            pendingAddAfterId = null
            addClipsLauncher.launch(arrayOf("video/*", "image/*"))
            return
        }
        val atPlayhead = project.locateMain(engine.positionMs)
            ?.let { project.clips.getOrNull(it.first) }
        val clip = project.clipById(selectedId)?.takeIf { selectedKind == "main" }
            ?: atPlayhead ?: project.clips.first()
        select("main", clip.id)
        showColorPanel(clip)
    }

    override fun refreshColorPanel() {
        if (panelMode != "color") return
        val clip = project.clipById(panelItemId)
        if (clip == null) closePanel() else showColorPanel(clip, seekIfOutside = false)
    }

    override fun selectColorClip(clip: VideoClip) {
        select("main", clip.id)
        showColorPanel(clip)
    }

    override fun changedColor() {
        project.normalize()
        timeline.project = project
        engine.refreshColor()
        updatePreviewImage(engine.positionMs)
        scheduleSave()
    }

    // ---------- لوحة حجم الصورة والإطار (FramePanel.Host) ----------
    private fun showFramePanel(clip: VideoClip, seekIfOutside: Boolean = true) {
        val index = project.clips.indexOfFirst { it.id == clip.id }
        if (seekIfOutside && index >= 0) {
            seekToVisibleClip(index, clip)
        }
        setPanelView("frame", clip.id, framePanel.framePanel(clip), 290)
    }

    private fun openFrameTool() {
        if (project.clips.isEmpty()) {
            pendingAddAfterId = null
            addClipsLauncher.launch(arrayOf("video/*", "image/*"))
            return
        }
        val atPlayhead = project.locateMain(engine.positionMs)
            ?.let { project.clips.getOrNull(it.first) }
        val clip = project.clipById(selectedId)?.takeIf { selectedKind == "main" }
            ?: atPlayhead ?: project.clips.first()
        select("main", clip.id)
        showFramePanel(clip)
    }

    override fun refreshFramePanel() {
        if (panelMode != "frame") return
        val clip = project.clipById(panelItemId)
        if (clip == null) closePanel() else showFramePanel(clip, seekIfOutside = false)
    }

    override fun selectFrameClip(clip: VideoClip) {
        select("main", clip.id)
        showFramePanel(clip)
    }

    override fun changedFrame() {
        project.normalize()
        timeline.project = project
        // نسبة/إطار: شييدر المعاينة وصورة المقطع وطبقات
        // النص/التراكب (مستطيل إطارها من outputSize) فوراً
        engine.refreshFrame()
        updatePreviewImage(engine.positionMs)
        updateTransitionImage(engine.positionMs)
        syncTextOverlay(engine.positionMs)
        syncOverlayPreview(engine.positionMs)
        scheduleSave()
    }

    // ---------- لوحة الحركة والمؤثرات (MotionPanel.Host) ----------
    private fun showMotionPanel(clip: VideoClip, seekIfOutside: Boolean = true) {
        val index = project.clips.indexOfFirst { it.id == clip.id }
        if (seekIfOutside && index >= 0) {
            seekToVisibleClip(index, clip)
        }
        setPanelView("motion", clip.id, motionPanel.motionPanel(clip), 290)
    }

    private fun openMotionTool() {
        if (project.clips.isEmpty()) {
            pendingAddAfterId = null
            addClipsLauncher.launch(arrayOf("video/*", "image/*"))
            return
        }
        val atPlayhead = project.locateMain(engine.positionMs)
            ?.let { project.clips.getOrNull(it.first) }
        val clip = project.clipById(selectedId)?.takeIf { selectedKind == "main" }
            ?: atPlayhead ?: project.clips.first()
        select("main", clip.id)
        showMotionPanel(clip)
    }

    override fun refreshMotionPanel() {
        if (panelMode != "motion") return
        val clip = project.clipById(panelItemId)
        if (clip == null) closePanel()
        else showMotionPanel(clip, seekIfOutside = false)
    }

    override fun selectMotionClip(clip: VideoClip) {
        select("main", clip.id)
        showMotionPanel(clip)
    }

    override fun changedMotion() {
        syncTimelineAfterChange(structural = false)
        engine.refreshMotion()
        updatePreviewImage(engine.positionMs)
        updateTransitionImage(engine.positionMs)
        applyImageMotionPose(engine.positionMs)
        scheduleSave()
    }

    override fun previewClip(clip: VideoClip) {
        val index = project.clips.indexOfFirst { it.id == clip.id }
        if (index < 0) return
        val start = project.clipStartMs(index)
        previewUntilMs = start + clip.durationMs
        directSeek(start)
        if (!engine.isPlaying) engine.play()
    }

// ---------- لوحة التحسين (EnhancePanel.Host) 2.4 ----------

    private fun showEnhancePanel(
        clip: VideoClip, seekIfOutside: Boolean = true
    ) {
        val index = project.clips.indexOfFirst { it.id == clip.id }
        if (seekIfOutside && index >= 0) {
            seekToVisibleClip(index, clip)
        }
        setPanelView(
            "enhance", clip.id, enhancePanel.enhancePanel(clip), 290
        )
    }

    private fun openEnhanceTool() {
        if (project.clips.isEmpty()) {
            pendingAddAfterId = null
            addClipsLauncher.launch(arrayOf("video/*", "image/*"))
            return
        }
        val atPlayhead = project.locateMain(engine.positionMs)
            ?.let { project.clips.getOrNull(it.first) }
        val clip = project.clipById(selectedId)
            ?.takeIf { selectedKind == "main" }
            ?: atPlayhead ?: project.clips.first()
        select("main", clip.id)
        showEnhancePanel(clip)
    }

    override fun refreshEnhancePanel() {
        if (panelMode != "enhance") return
        val clip = project.clipById(panelItemId)
        if (clip == null) closePanel()
        else showEnhancePanel(clip, seekIfOutside = false)
    }

    override fun selectEnhanceClip(clip: VideoClip) {
        select("main", clip.id)
        showEnhancePanel(clip)
    }

    override fun changedEnhance() {
        project.normalize()
        timeline.project = project
        scheduleSave()
    }

    private var enhancePreviewBusy = false

    /**
     * معاينة نتيجة التحسين: رسم حتى 3 ثوانٍ من بداية المقطع
     * بنفس سلسلة التصدير (تحليل vidstab إن لزم، إطار ولون
     * وحركة المقطع، دقة معاينة حتى 720) وتشغيلها في حوار.
     * الملف مؤقت يُحذف عند إغلاق الحوار.
     */
    override fun previewEnhanceResult(clip: VideoClip) {
        if (enhancePreviewBusy) {
            toast("معاينة النتيجة جارية — انتظر قليلاً")
            return
        }
        enhancePreviewBusy = true
        engine.pause()
        toast("جارٍ رسم معاينة النتيجة…")
        val previewClip = EnhanceMath.previewClip(clip)
        val previewProject = StudioProject(
            name = "معاينة تحسين",
            clips = mutableListOf(previewClip),
            originalVolume = project.originalVolume,
            originalMuted = project.originalMuted,
            denoiseOriginal = project.denoiseOriginal,
            denoiseOriginalStrength =
                project.denoiseOriginalStrength,
            aspect = project.aspect
        )
        previewProject.normalize()
        lifecycleScope.launch(Dispatchers.IO) {
            val dir = File(
                cacheDir, "enhance_preview_${System.nanoTime()}"
            )
            dir.mkdirs()
            val out = File(dir, "preview.mp4")
            var fallbackNote: String? = null
            val ok = try {
                val input = resolveFfmpegInput(clip.uri)
                var stabilizePath: String? = null
                if (EnhanceMath.needsStabilize(previewClip)) {
                    val transforms = File(dir, "transforms.trf")
                    val detect = FFmpegKit.executeWithArguments(
                        EnhanceMath.detectArgs(
                            previewClip, input,
                            transforms.absolutePath
                        ).drop(1).toTypedArray()
                    )
                    if (ReturnCode.isSuccess(detect.returnCode) &&
                        transforms.isFile && transforms.length() > 0L
                    ) {
                        stabilizePath = transforms.absolutePath
                    } else {
                        fallbackNote =
                            "تعذّر تحليل vidstab فاستُخدم deshake"
                    }
                }
                val luts = ColorMath.writeLuts(
                    listOf(ColorMath.effective(previewClip.color)),
                    File(dir, "luts")
                )
                val args = ExportCommand.build(
                    previewProject, listOf(input), emptyList(),
                    out.absolutePath,
                    settings = ExportSettings(
                        resolution = "720", quality = "medium"
                    ),
                    colorLutPaths = luts,
                    stabilizePaths = listOf(stabilizePath)
                )
                val session = FFmpegKit.executeWithArguments(
                    args.drop(1).toTypedArray()
                )
                ReturnCode.isSuccess(session.returnCode) &&
                    out.isFile && out.length() > 0L
            } catch (e: Exception) {
                false
            }
            withContext(Dispatchers.Main) {
                enhancePreviewBusy = false
                if (isFinishing || isDestroyed) {
                    dir.deleteRecursively()
                    return@withContext
                }
                if (!ok) {
                    dir.deleteRecursively()
                    toast("تعذّر رسم معاينة النتيجة")
                    return@withContext
                }
                val video = android.widget.VideoView(this@StudioActivity)
                    .apply {
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            dp(320)
                        )
                        setVideoPath(out.absolutePath)
                        setOnPreparedListener { mp ->
                            mp.isLooping = true
                            start()
                        }
                    }
                AlertDialog.Builder(this@StudioActivity)
                    .setTitle(
                        "نتيجة التحسين — حتى 3 ثوانٍ، دقة معاينة 720" +
                            (fallbackNote?.let { " ($it)" } ?: "")
                    )
                    .setView(video)
                    .setPositiveButton("إغلاق", null)
                    .setOnDismissListener {
                        video.stopPlayback()
                        dir.deleteRecursively()
                    }
                    .show()
            }
        }
    }

    // ---------- لوحة الانتقالات (TransitionPanel.Host) ----------
    private fun showTransitionPanel(
        leftClip: VideoClip, seekToWindow: Boolean = false
    ) {
        // 7.2.3: فتح اللوحة/التنقل بين الحدود يحرّك المؤشر
        // لمنتصف النافذة إن كان خارجها، فيُرى الانتقال وهو
        // يُعدّل بدل إطار بعيد عنه. التحديث وحده لا يبحث.
        if (seekToWindow) {
            val index = project.clips.indexOfFirst {
                it.id == leftClip.id
            }
            if (index >= 0 && index < project.clips.lastIndex) {
                StudioNav.transitionWindowSeekMs(
                    project.clipStartMs(index + 1),
                    TransitionMath.effectiveDurationMs(project, index),
                    engine.positionMs
                )?.let { directSeek(it) }
            }
        }
        setPanelView("transition", leftClip.id, transitionPanel.transitionPanel(leftClip), 290)
    }

    override fun refreshTransitionPanel() {
        if (panelMode != "transition") return
        val clip = project.clipById(panelItemId)
        val index = project.clips.indexOfFirst { it.id == panelItemId }
        if (clip == null || index >= project.clips.lastIndex) {
            closePanel()
        } else {
            showTransitionPanel(clip)
        }
    }

    override fun selectTransition(leftClip: VideoClip) {
        // select تفتح اللوحة بنفسها عند تحديد انتقال
        select("transition", leftClip.id)
        if (panelMode != "transition" || panelItemId != leftClip.id) {
            showTransitionPanel(leftClip, seekToWindow = true)
        }
    }

    override fun changedTransition(seekPreview: Boolean) {
        project.normalize()
        timeline.project = project
        engine.refreshTransition(seekPreview)
        updatePreviewImage(engine.positionMs)
        updateTransitionImage(engine.positionMs)
        applyTransitionPose(engine.positionMs)
        scheduleSave()
    }

    override fun previewTransition(index: Int) {
        val eff = TransitionMath.effectiveDurationMs(project, index)
        if (eff <= 0L) {
            toast("لا انتقال فعّال على هذا الحدّ — المقاطع قصيرة جداً")
            return
        }
        val start = project.clipStartMs(index + 1)
        previewUntilMs = start + eff + 700L
        directSeek(maxOf(0L, start - 700L))
        engine.play()
        ensureTransitionFrameLoop()
    }

    /** فتح انتقال حدّ مقطع (الذي بعده، أو الذي قبله إن كان أخيراً). */
    private fun openTransitionForClip(clip: VideoClip) {
        val index = project.clips.indexOfFirst { it.id == clip.id }
        if (index < 0) return
        if (project.clips.size < 2) {
            toast("أضف مقطعاً ثانياً أولاً — الانتقال بين مقطعين")
            pendingAddAfterId = clip.id
            addClipsLauncher.launch(arrayOf("video/*", "image/*"))
            return
        }
        val leftIndex = if (index < project.clips.lastIndex) index
            else index - 1
        selectTransition(project.clips[leftIndex])
    }

    private fun openTransitionTool() {
        if (project.clips.size < 2) {
            toast("أضف مقطعاً ثانياً أولاً — الانتقال بين مقطعين")
            pendingAddAfterId = null
            addClipsLauncher.launch(arrayOf("video/*", "image/*"))
            return
        }
        val selected = project.clipById(selectedId)
        if (selectedKind == "transition" && selected != null) {
            selectTransition(selected)
            return
        }
        if (selectedKind == "main" && selected != null) {
            openTransitionForClip(selected)
            return
        }
        val atPlayhead = project.locateMain(engine.positionMs)
            ?.first?.coerceAtMost(project.clips.size - 2) ?: 0
        selectTransition(project.clips[atPlayhead])
    }

    override fun clipAction(action: String, clip: VideoClip) {
        val current = project.clipById(clip.id) ?: return
        when (action) {
            "split" -> {
                if (current.locked) {
                    toast("المقطع مقفل — افتح القفل أولاً")
                    return
                }
                beginEdit()
                // النتيجة المميزة مباشرة (ج3): رسالة السعة
                // فقط عند CapacityFull، والموضع عند الرفض
                val splitResult = ClipOps.splitClipResult(
                    project, current.id, engine.positionMs
                )
                val right =
                    (splitResult as? ClipOpResult.Success)?.clip
                if (right == null) {
                    val window = TransitionMath.windowAt(
                        project, engine.positionMs
                    )
                    toast(
                        if (splitResult is ClipOpResult.CapacityFull) {
                            "بلغت حد المقاطع " +
                                "(${StudioProject.MAX_CLIPS}) — " +
                                "احذف مقطعاً قبل التقسيم"
                        } else if (window != null &&
                            engine.positionMs > window.startMs
                        ) {
                            "لا تقسيم داخل نافذة انتقال — حرّك رأس التشغيل خارجها"
                        } else {
                            "حرّك رأس التشغيل داخل المقطع (بعيداً عن الحواف) للتقسيم"
                        }
                    )
                } else {
                    changedClips(reload = true, resyncPreview = false)
                    select("main", right.id)
                    if (panelMode == "clip") showClipPanel(right, seekIfOutside = false)
                    if (panelMode == "color") showColorPanel(right, seekIfOutside = false)
                    toast("قُسّم المقطع عند رأس التشغيل")
                }
                endEdit()
            }
            "duplicate" -> {
                if (current.locked) {
                    toast("المقطع مقفل — افتح القفل أولاً")
                    return
                }
                beginEdit()
                val atCapacity =
                    project.clips.size >= StudioProject.MAX_CLIPS
                val copy = ClipOps.duplicateClip(project, current.id)
                if (copy != null) {
                    changedClips(reload = true, resyncPreview = false)
                    select("main", copy.id)
                    if (panelMode == "clip") showClipPanel(copy, seekIfOutside = false)
                    toast("كُرّر المقطع بعده مباشرة")
                } else {
                    toast(
                        if (atCapacity) {
                            "بلغت حد المقاطع " +
                                "(${StudioProject.MAX_CLIPS}) — " +
                                "احذف مقطعاً قبل التكرار"
                        } else {
                            "تعذّر تكرار المقطع"
                        }
                    )
                }
                endEdit()
            }
            "delete" -> {
                if (current.locked) {
                    toast("المقطع مقفل — افتح القفل أولاً")
                    return
                }
                beginEdit()
                ClipOps.deleteClip(project, current.id)
                changedClips(reload = true, resyncPreview = false)
                endEdit()
                select("none", null)
                closePanel()
                toast("حُذف المقطع")
            }
            "replace" -> {
                if (current.locked) {
                    toast("المقطع مقفل — افتح القفل أولاً")
                    return
                }
                pendingReplaceClipId = current.id
                replaceClipLauncher.launch(arrayOf("video/*", "image/*"))
            }
            "addAfter" -> {
                pendingAddAfterId = current.id
                addClipsLauncher.launch(arrayOf("video/*", "image/*"))
            }
            "addEnd" -> {
                pendingAddAfterId = null
                addClipsLauncher.launch(arrayOf("video/*", "image/*"))
            }
            "freeze" -> {
                if (current.locked || current.isImage || ClipMath.isFreeze(current)) {
                    toast("التجميد لمقطع فيديو غير مقفل")
                    return
                }
                val index = project.clips.indexOfFirst { it.id == current.id }
                val start = project.clipStartMs(index)
                val pos = engine.positionMs
                if (pos < start || pos >= start + current.durationMs) {
                    directSeek(start + minOf(10L, current.durationMs / 2))
                    toast("حرّك رأس التشغيل للإطار المطلوب داخل المقطع ثم اضغط التجميد")
                    return
                }
                beginEdit()
                // النتيجة المميزة مباشرة (ج3): خانات مطلوبة/
                // متاحة من CapacityFull وحدها، لا حساب مستدعٍ
                // قد ينسب رفض موضع/انتقال للسعة
                val freezeResult =
                    ClipOps.freezeAtResult(project, current.id, pos)
                val freeze =
                    (freezeResult as? ClipOpResult.Success)?.clip
                if (freeze == null) {
                    toast(
                        when {
                            freezeResult is ClipOpResult.CapacityFull &&
                                freezeResult.neededSlots == 2 &&
                                freezeResult.availableSlots == 1 ->
                                "تجميد وسط المقطع يحتاج مقعدين " +
                                    "شاغرين ولم يبقَ إلا واحد — " +
                                    "احذف مقطعاً أو جمّد عند حافة"
                            freezeResult is ClipOpResult.CapacityFull ->
                                "بلغت حد المقاطع " +
                                    "(${StudioProject.MAX_CLIPS}) — " +
                                    "احذف مقطعاً قبل التجميد"
                            else ->
                                "لا تجميد داخل نافذة انتقال — " +
                                    "حرّك رأس التشغيل خارجها"
                        }
                    )
                }
                if (freeze != null) {
                    changedClips(reload = true, resyncPreview = false)
                    select("main", freeze.id)
                    showClipPanel(freeze, seekIfOutside = false)
                    toast("أُدخل تجميد إطار — عدّل مدته من المنزلق")
                }
                endEdit()
            }
            "lock" -> {
                beginEdit()
                current.locked = !current.locked
                changedClips(reload = false, resyncPreview = false)
                endEdit()
                refreshContextualBar()
                refreshClipPanel()
                // لوحة ألوان مفتوحة على المقطع نفسه كانت تبقى
                // بمنزلقات مفعّلة بلا أثر بعد القفل (ومعطّلة بعد
                // الفتح) لأنها لم تُحدّث مع تبديل القفل
                refreshColorPanel()
                refreshFramePanel()
                refreshMotionPanel()
                refreshEnhancePanel()
                refreshTransitionPanel()
                toast(if (current.locked) "قُفل المقطع" else "فُتح قفل المقطع")
            }
            "moveEarlier", "moveLater" -> {
                if (current.locked) {
                    toast("المقطع مقفل — افتح القفل أولاً")
                    return
                }
                val index = project.clips.indexOfFirst { it.id == current.id }
                val target = if (action == "moveEarlier") index - 1 else index + 1
                if (index < 0 || target !in project.clips.indices) {
                    toast(
                        if (action == "moveEarlier") "هذا أول مقطع"
                        else "هذا آخر مقطع"
                    )
                    return
                }
                beginEdit()
                if (ClipOps.moveClip(project, current.id, target)) {
                    changedClips(reload = true, resyncPreview = false)
                    select("main", current.id)
                    if (panelMode == "clip") {
                        showClipPanel(current, seekIfOutside = false)
                    }
                    toast("نُقل المقطع")
                }
                endEdit()
            }
            "originalAudio" -> showOriginalPanel()
            "extractAudio" -> extractClipAudio(current)
        }
    }

    /** إضافة مقاطع فيديو/صور مختارة بعد مقطع أو في النهاية بالترتيب. */
    private fun addClipsFromUris(uris: List<Uri>, afterId: String?) {
        engine.pause()
        val wasEmpty = project.clips.isEmpty()
        toast("جارٍ إضافة المقاطع…")
        lifecycleScope.launch(Dispatchers.IO) {
            // كل مقطع مفحوص يحمل نتيجة منحه (ج3): العدّ
            // بعد إدراج ناجح فقط فلا يُحذّر عن مرفوض بسقف
            val probed = uris.map { uri ->
                val temporaryGrant = !takePersistable(uri)
                clipFromUri(uri) to temporaryGrant
            }
            withContext(Dispatchers.Main) {
                if (probed.isEmpty()) {
                    toast("تعذّرت إضافة الوسائط")
                    return@withContext
                }
                beginEdit()
                var after = afterId
                // عدّ الناجح فقط بفحص العدد قبل/بعد في
                // المستدعي (CodeRabbit ج2): المرفوض بسقف
                // المقاطع لا يُختار ولا يُحسب مضافاً
                var lastInserted: VideoClip? = null
                var inserted = 0
                var nonDurable = 0
                probed.forEach { (clip, temporaryGrant) ->
                    val before = project.clips.size
                    ClipOps.addClip(project, clip, after)
                    if (project.clips.size > before) {
                        inserted++
                        if (temporaryGrant) nonDurable++
                        lastInserted = clip
                        after = clip.id
                    }
                }
                val rejected = probed.size - inserted
                if (inserted > 0) {
                    changedClips(reload = true, resyncPreview = false)
                }
                endEdit()
                if (wasEmpty && inserted > 0) directSeek(0L)
                lastInserted?.let { select("main", it.id) }
                toast(
                    when {
                        inserted == 0 ->
                            "لم يُضف شيء — بلغت حد المقاطع " +
                                "(${StudioProject.MAX_CLIPS})"
                        rejected > 0 ->
                            "أُضيف $inserted مقطع ورُفض $rejected " +
                                "لبلوغ حد المقاطع " +
                                "(${StudioProject.MAX_CLIPS})"
                        inserted == 1 ->
                            "أُضيف المقطع «${probed.first().first.name}»"
                        else -> "أُضيف $inserted مقاطع"
                    }
                )
                if (nonDurable > 0 && inserted > 0) {
                    toast(
                        "تنبيه: $nonDurable ملفات بمنح مؤقت — " +
                            "قد لا تُفتح المسودة كاملة لاحقاً"
                    )
                }
            }
        }
    }

    /** استبدال وسائط مقطع مع الحفاظ على القص والسرعة قدر الإمكان. */
    private fun replaceClipFromUri(uri: Uri, clipId: String) {
        engine.pause()
        lifecycleScope.launch(Dispatchers.IO) {
            val replacement = clipFromUri(uri)
            withContext(Dispatchers.Main) {
                val clip = project.clipById(clipId) ?: return@withContext
                if (clip.locked) {
                    toast("المقطع مقفل — افتح القفل أولاً")
                    return@withContext
                }
                beginEdit()
                val ok = ClipOps.replaceClip(project, clipId, replacement)
                if (ok) {
                    clipThumbsCache.remove(clipId)
                    clipWaveCache.remove(clipId)
                    shownImageUri = null
                    changedClips(reload = true, resyncPreview = false)
                    select("main", clipId)
                    refreshClipPanel()
                    refreshColorPanel()
                    refreshFramePanel()
                    refreshMotionPanel()
                    refreshEnhancePanel()
                    toast("استُبدل المقطع مع الحفاظ على القص والسرعة قدر الإمكان")
                }
                endEdit()
            }
        }
    }

    override fun closePanel() {
        // إغلاق لوحة التسجيل (رجوع/زر إغلاق) يلغي التسجيل
        // الجاري ويحذف ملفه بدل تركه يعمل بلا واجهة
        if (panelMode == "record" &&
            ::voiceRecordPanel.isInitialized &&
            voiceRecordPanel.isActive
        ) {
            voiceRecordPanel.cancel()
            return
        }
        hideKeyboard()
        if (panelMode == "record") pendingReRecordId = null
        panelMode = null
        panelItemId = null
        panelContainer.visibility = View.GONE
        panelContainer.removeAllViews()
        if (::bottomBar.isInitialized) bottomBar.visibility = View.VISIBLE
        // عودة واضحة للتحرير: الشريط السفلي والسياقي (إن وُجد تحديد)
        if (::timeline.isInitialized) timeline.compactMainOnly = false
        if (::contextualBar.isInitialized && ::project.isInitialized) {
            refreshContextualBar()
        }
        if (::engine.isInitialized) {
            syncTextOverlay(engine.positionMs)
            syncOverlayPreview(engine.positionMs)
            syncSubtitlePreview(engine.positionMs)
        }
    }

    // ---------- MusicPanel.Host ----------
    override fun currentProject(): StudioProject = project
    override fun playheadMs(): Long = engine.positionMs
    override fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    override fun detectBeats(clip: AudioClip) {
        if (clip.locked) {
            toast("الكتلة مقفلة — افتح القفل أولاً")
            return
        }
        toast("جارٍ كشف البيتات تقريبياً…")
        AudioAnalyzer.detectBeats(this, Uri.parse(clip.uri)) { sourceBeats ->
            handler.post {
                val relative = sourceBeats
                    .map { it - clip.trimStartMs }
                    .filter { it in 0..clip.durationMs }
                if (clip.locked) {
                    // قُفلت أثناء الكشف: لا كتابة فوق قفلها
                    toast("الكتلة مقفلة — لم تُكتب البيتات")
                } else if (relative.isEmpty()) {
                    toast("لم تُكتشف بيتات واضحة — أضفها يدوياً")
                } else {
                    beginEdit()
                    clip.beatsMs = relative.distinct().sorted().toMutableList()
                    changed()
                    endEdit()
                    toast("وُجد ${relative.size} بيتاً تقريبياً — راجعها وعدّلها يدوياً")
                    if (panelMode == "audio") showAudioPanel(clip)
                }
            }
        }
    }

    // ---------- التراجع/الحفظ ----------
    override fun beginEdit() {
        if (transactionStartJson != null) return
        val json = DraftStore.toJson(project)
        transactionStartJson = json
        transactionRedoBackup = redoStack.toList()
        undoStack.addLast(json)
        transactionTrimmedUndo =
            if (undoStack.size > 60) undoStack.removeFirst() else null
        redoStack.clear()
    }

    override fun changed(structural: Boolean) {
        syncTimelineAfterChange(structural)
        // أثناء سحب كتلة تصل changed مع كل حركة إصبع: مزامنة
        // الأصوات القسرية وحفظ المسودة كل مرة تقطّع السحب
        // (2.9)، فتُخنق 100ms أثناء المعاملة وتُستكمل عند
        // endEdit، والمرئي (نص/تراكب/ترجمة) يبقى فورياً
        val dragging = transactionStartJson != null
        val now = System.currentTimeMillis()
        if (!dragging || now - lastDragAudioSyncAt >= 100L) {
            lastDragAudioSyncAt = now
            engine.refreshAudio()
        }
        syncTextOverlay(engine.positionMs)
        syncOverlayPreview(engine.positionMs)
        syncSubtitlePreview(engine.positionMs)
        if (!dragging) scheduleSave()
    }

    override fun endEdit() {
        val start = transactionStartJson
        transactionStartJson = null
        val redoBackup = transactionRedoBackup
        transactionRedoBackup = null
        val trimmedUndo = transactionTrimmedUndo
        transactionTrimmedUndo = null
        if (start != null) {
            // normalize الكامل مرة عند نهاية الإيماءة
            // بدل كل حركة (7.2.3)، وتايملاين كامل بصفوفه
            project.normalize()
            timeline.project = project
            engine.refreshAudio()
        }
        if (start != null && start == DraftStore.toJson(project)) {
            // لا تغيير فعلي: اسحب لقطة التراجع وأعد مكدس
            // الإعادة وأقدم خطوة تراجع قُصّت عند البدء (5.4)
            if (undoStack.isNotEmpty() && undoStack.last() == start) {
                undoStack.removeLast()
            }
            if (trimmedUndo != null) undoStack.addFirst(trimmedUndo)
            if (redoBackup != null && redoStack.isEmpty()) {
                redoStack.addAll(redoBackup)
            }
        }
        scheduleSave()
    }

    private fun undo() {
        if (undoStack.isEmpty()) {
            toast("لا شيء للتراجع عنه")
            return
        }
        redoStack.addLast(DraftStore.toJson(project))
        val restored = DraftStore.fromJson(undoStack.removeLast()) ?: return
        project = restored
        afterRestore()
    }

    private fun redo() {
        if (redoStack.isEmpty()) {
            toast("لا شيء لإعادته")
            return
        }
        undoStack.addLast(DraftStore.toJson(project))
        val restored = DraftStore.fromJson(redoStack.removeLast()) ?: return
        project = restored
        afterRestore()
    }

    private fun afterRestore() {
        previewUntilMs = 0L
        val pos = engine.positionMs
        if (selectedKind == "audio" && project.audioById(selectedId) == null) {
            selectedKind = "none"; selectedId = null
            closePanel()
        }
        if (selectedKind == "text" && project.textById(selectedId) == null) {
            selectedKind = "none"; selectedId = null
            closePanel()
        }
        if (selectedKind == "main" && project.clipById(selectedId) == null) {
            selectedKind = "none"; selectedId = null
            closePanel()
        }
        if (selectedKind == "transition") {
            val idx = project.clips.indexOfFirst { it.id == selectedId }
            if (idx < 0 || idx >= project.clips.lastIndex) {
                selectedKind = "none"; selectedId = null
                closePanel()
            }
        }
        if (selectedKind == "overlay" &&
            project.overlayById(selectedId) == null
        ) {
            selectedKind = "none"; selectedId = null
            closePanel()
        }
        if (selectedKind == "subtitle" &&
            project.subtitleById(selectedId) == null
        ) {
            selectedKind = "none"; selectedId = null
            if (panelMode == "subtitle") showSubtitlePanel(null)
        }
        titleView.text = project.name
        timeline.project = project
        timeline.select(selectedKind, selectedId)
        engine.load(project, pos)
        emptyPreview.visibility =
            if (project.clips.isEmpty()) View.VISIBLE else View.GONE
        shownImageUri = null
        updatePreviewImage(engine.positionMs)
        loadWaveformsAndThumbs()
        refreshContextualBar()
        if (panelMode == "audio") {
            project.audioById(selectedId)?.let { showAudioPanel(it) }
        } else if (panelMode == "original") {
            showOriginalPanel()
        } else if (panelMode == "text") {
            project.textById(selectedId)?.let { showTextPanel(it, seekIfOutside = false) }
        } else if (panelMode == "clip") {
            project.clipById(selectedId)?.let { showClipPanel(it) }
        } else if (panelMode == "color") {
            project.clipById(selectedId)?.let { showColorPanel(it) }
        } else if (panelMode == "frame") {
            project.clipById(selectedId)?.let { showFramePanel(it) }
        } else if (panelMode == "motion") {
            project.clipById(selectedId)?.let { showMotionPanel(it) }
        } else if (panelMode == "enhance") {
            project.clipById(selectedId)?.let { showEnhancePanel(it) }
        } else if (panelMode == "transition") {
            project.clipById(selectedId)?.let { showTransitionPanel(it) }
        } else if (panelMode == "overlay") {
            project.overlayById(selectedId)
                ?.let { showOverlayPanel(it) }
        } else if (panelMode == "overlayAdd") {
            showOverlayAddPanel()
        } else if (panelMode == "subtitle") {
            showSubtitlePanel(project.subtitleById(selectedId))
        }
        syncTextOverlay(pos)
        syncOverlayPreview(pos)
        syncSubtitlePreview(pos)
        scheduleSave()
    }

    private fun scheduleSave() {
        saveRunnable?.let { handler.removeCallbacks(it) }
        val runnable = Runnable { saveDraftNow() }
        saveRunnable = runnable
        handler.postDelayed(runnable, 800L)
    }

    private fun saveDraftNow() {
        if (!::project.isInitialized) return
        // الحالية قيد الحذف: كتم حفظ دورة الحياة عنها حتى
        // يُركَّب البديل (CodeRabbit ج2)
        if (project.id == deletedProjectId) return
        // تبديل منتظر حفظ المغادر (ج4): حفظ وسيط هنا يحجز
        // مراجعة أعلى من الحفظ الأخير فيُتخطى الأخير بنجاح
        // كاذب وتبقى نسخة وسيطة (تعديل ثم تراجع) على القرص.
        // حلقة التبديل تلتقط أحدث لقطة وتعيد حتى تلتزم،
        // وفشلها/إلغاؤها يعيد الحفظ. المغادرة النهائية مستثناة
        if (switchSaveInFlight &&
            project.id == switchOutgoingId && !isFinishing
        ) return
        // مشروع فارغ جديد لا يُحفظ، لكن حذف آخر مقطع من مسودة
        // محفوظة يجب أن يُحفظ وإلا بُعث المقطع عند إعادة الفتح
        if (project.clips.isEmpty() && project.audioClips.isEmpty() &&
            project.textItems.isEmpty() && project.overlayItems.isEmpty() &&
            project.subtitleCues.isEmpty() &&
            !DraftStore.exists(this, project.id)
        ) return
        val snapshotJson = DraftStore.toJson(project)
        val snapshotId = project.id
        // مراجعة تُحجز مع اللقطة: حفظ قديم في الطابور لا يكتب
        // فوق أحدث منه ولا يُحيي مسودة حُذفت بعده
        val snapshotRevision = DraftStore.claimRevision(snapshotId)
        // نطاق مستقل لا lifecycleScope: إغلاق النشاط كان يلغي حفظاً
        // أخيراً في الطابور (onPause ثم onDestroy وإغلاق الموزّع)
        kotlinx.coroutines.CoroutineScope(saveDispatcher).launch {
            DraftStore.saveJson(
                this@StudioActivity, snapshotId, snapshotJson,
                snapshotRevision
            )
        }
    }

    // ---------- النص: إضافة/إجراءات/كي فريم (TextPanel.Host) ----------
    /** معاينة فورية لحركة نص مختارة (3.3): من بدايتها أو قبل خروجها بقليل. */
    override fun previewTextAnim(item: TextItem, entering: Boolean) {
        if (entering) {
            val animMs = TextMath.effectiveAnimInMs(item)
            previewUntilMs = item.startMs + animMs + 400L
            directSeek(item.startMs)
        } else {
            val animMs = TextMath.effectiveAnimOutMs(item)
            val from = maxOf(item.startMs, item.endMs - animMs - 300L)
            previewUntilMs = item.endMs + 200L
            directSeek(from)
        }
        engine.play()
    }

    override fun seekTo(ms: Long) {
        directSeek(ms)
        if (panelMode == "text") textPanel.syncPoseSliders()
        if (panelMode == "overlay") overlayPanel.syncPoseSliders()
        if (panelMode == "motion") motionPanel.syncPoseSliders()
    }

    private fun addText() {
        if (project.clips.isEmpty()) {
            toast("أضف فيديو أو صورة أولاً")
            return
        }
        // عند السقف normalize يُسقط الجديد (الأخير زمنياً) فيفتح
        // المحرر على عنصر منفصل لا يُحفظ: ارفض قبل الإضافة
        if (project.textItems.size >= StudioProject.MAX_TEXT_ITEMS) {
            toast(
                "بلغت حد النصوص (${StudioProject.MAX_TEXT_ITEMS}) — " +
                    "احذف كتلة نص أولاً"
            )
            return
        }
        engine.pause()
        beginEdit()
        val item = TextOps.newText(engine.positionMs, project.durationMs)
        project.textItems.add(item)
        changed(structural = true)
        endEdit()
        if (project.textById(item.id) == null) {
            toast("تعذّرت إضافة النص — بلغت حد النصوص")
            return
        }
        select("text", item.id)
        showTextPanel(item, focusEditor = true)
        toast("أُضيف نص عند رأس التشغيل — اكتبه وحرّكه على المعاينة")
    }

    override fun splitText(item: TextItem) {
        if (item.locked) {
            toast("الكتلة مقفلة — افتح القفل أولاً")
            return
        }
        beginEdit()
        val right = TextOps.splitText(project, item.id, engine.positionMs)
        if (right == null) {
            toast("حرّك رأس التشغيل داخل كتلة النص (بعيداً عن الحواف) للتقسيم")
        } else {
            changed(structural = true)
            select("text", right.id)
            toast("قُسّمت كتلة النص عند رأس التشغيل")
        }
        endEdit()
    }

    override fun duplicateText(item: TextItem) {
        if (item.locked) {
            toast("الكتلة مقفلة — افتح القفل أولاً")
            return
        }
        beginEdit()
        val copy = TextOps.duplicateText(project, item.id)
        if (copy != null) {
            changed(structural = true)
            select("text", copy.id)
            toast("كُرّرت كتلة النص بعد نهايتها")
        }
        endEdit()
    }

    override fun deleteText(item: TextItem) {
        if (item.locked) {
            toast("الكتلة مقفلة — افتح القفل أولاً")
            return
        }
        beginEdit()
        project.textItems.remove(item)
        changed(structural = true)
        endEdit()
        select("none", null)
        closePanel()
        toast("حُذف النص")
    }

    override fun toggleLockText(item: TextItem) {
        beginEdit()
        item.locked = !item.locked
        changed()
        endEdit()
        refreshContextualBar()
        // بلا قفز برأس التشغيل: القفل لا يستدعي الانتقال لزمن الكتلة
        if (panelMode == "text") showTextPanel(item, seekIfOutside = false)
        toast(if (item.locked) "قُفلت كتلة النص" else "فُتح قفل كتلة النص")
    }

    override fun addTextKeyframe(item: TextItem) {
        if (item.locked) {
            toast("الكتلة مقفلة — افتح القفل أولاً")
            return
        }
        val offset = engine.positionMs - item.startMs
        if (offset !in 0..item.durationMs) {
            toast("حرّك رأس التشغيل داخل كتلة النص أولاً")
            return
        }
        beginEdit()
        val pose = TextMath.basePoseAt(item, offset)
        TextOps.upsertKeyframe(item, offset, pose)
        changed()
        endEdit()
        if (panelMode == "text") {
            textPanel.refreshKeyframes()
            textPanel.syncPoseSliders()
        }
        toast("أُضيفت نقطة كي فريم ◆ — حرّك رأس التشغيل وغيّر الوضع لصنع الحركة")
    }

    // إيماءات لمس النص على المعاينة: لقطة وضع البداية ثم تطبيق تراكمي
    private var gestureStartPose: TextMath.Pose? = null
    private var gestureStartSizeFrac: Float = 0f
    private var gestureOffsetMs: Long = 0L

    private val textOverlayListener = object : TextOverlayView.Listener {
        override fun onSelectText(id: String?) {
            if (id == null) {
                select("none", null)
                if (panelMode == "text") closePanel()
            } else {
                // تحديد فقط عند اللمس: فتح اللوحة ينتظر النقر (onTapText)
                // حتى لا تصغّر المعاينة ويقفز النص أثناء سحبه الأول
                select("text", id)
            }
        }

        override fun onGestureStart(item: TextItem) {
            // سحب نص أثناء تسجيل كان يوقف تشغيل المرافقة
            // ويفكّ تزامن التعليق عن الفيديو
            if (blockWhileRecording()) return
            engine.pause()
            beginEdit()
            gestureOffsetMs = (engine.positionMs - item.startMs)
                .coerceIn(0L, item.durationMs)
            gestureStartPose = TextMath.basePoseAt(item, gestureOffsetMs)
            gestureStartSizeFrac = item.sizeFrac
        }

        override fun onGesture(
            item: TextItem, dxFrac: Float, dyFrac: Float,
            scaleRatio: Float, rotDeltaDeg: Float
        ) {
            val start = gestureStartPose ?: return
            TextOps.applyPoseEdit(
                item, gestureOffsetMs,
                xFrac = start.xFrac + dxFrac,
                yFrac = start.yFrac + dyFrac,
                scale = (start.scale * scaleRatio).coerceIn(0.1f, 5f),
                rotationDeg = start.rotationDeg + rotDeltaDeg,
                referenceSizeFrac = gestureStartSizeFrac
            )
            changed()
            if (panelMode == "text") textPanel.syncPoseSliders()
        }

        override fun onGestureEnd(item: TextItem) {
            endEdit()
            gestureStartPose = null
            if (panelMode == "text") {
                textPanel.refreshKeyframes()
                textPanel.syncPoseSliders()
            }
            refreshTransitionPanel()
        }

        override fun onLockedTouch(item: TextItem) {
            toast("كتلة النص مقفلة — افتح القفل لتحريكها")
        }

        override fun onTapText(item: TextItem) {
            if (panelMode != "text" || panelItemId != item.id) showTextPanel(item)
        }
    }

    // ---------- التراكب: إضافة/إجراءات/كي فريم (OverlayPanel.Host) ----------
    private fun openOverlayTool() {
        if (project.clips.isEmpty()) {
            toast("أضف فيديو أو صورة أولاً")
            return
        }
        val selected = project.overlayById(selectedId)
        if (selectedKind == "overlay" && selected != null) {
            showOverlayPanel(selected)
        } else {
            openOverlayAdd()
        }
    }

    private fun openOverlayAdd() {
        if (project.clips.isEmpty()) {
            toast("أضف فيديو أو صورة أولاً")
            return
        }
        engine.pause()
        showOverlayAddPanel()
    }

    override fun showOverlayAddPanel() {
        setPanelView("overlayAdd", null, overlayPanel.addPanel(), 290)
        syncOverlayPreview(engine.positionMs)
    }

    private fun showOverlayPanel(
        item: OverlayItem, seekIfOutside: Boolean = true
    ) {
        val pos = engine.positionMs
        if (seekIfOutside && (pos < item.startMs || pos >= item.endMs)) {
            directSeek(item.startMs + minOf(10L, item.durationMs / 2))
        }
        setPanelView("overlay", item.id, overlayPanel.overlayPanel(item), 290)
        syncOverlayPreview(engine.positionMs)
    }

    override fun refreshOverlayPanel() {
        if (panelMode != "overlay") return
        val item = project.overlayById(panelItemId)
        if (item == null) closePanel()
        else showOverlayPanel(item, seekIfOutside = false)
    }

    override fun changedOverlay(structural: Boolean) {
        syncTimelineAfterChange(structural)
        engine.refreshOverlays()
        syncOverlayPreview(engine.positionMs)
        scheduleSave()
    }

    override fun addSticker(stickerId: String) {
        if (project.clips.isEmpty()) {
            toast("أضف فيديو أو صورة أولاً")
            return
        }
        engine.pause()
        beginEdit()
        val item = OverlayOps.newSticker(
            stickerId, engine.positionMs, project.durationMs
        )
        project.overlayItems.add(item)
        changedOverlay(structural = true)
        endEdit()
        select("overlay", item.id)
        showOverlayPanel(item, seekIfOutside = false)
        toast("أُضيف ملصق «${item.name}» — اسحبه على المعاينة")
    }

    override fun addLottie(lottieId: String) {
        if (project.clips.isEmpty()) {
            toast("أضف فيديو أو صورة أولاً")
            return
        }
        engine.pause()
        beginEdit()
        val item = OverlayOps.newLottie(
            lottieId, engine.positionMs, project.durationMs
        )
        project.overlayItems.add(item)
        changedOverlay(structural = true)
        endEdit()
        select("overlay", item.id)
        showOverlayPanel(item, seekIfOutside = false)
        toast("أُضيف ملصق متحرك «${item.name}» — اسحبه على المعاينة")
    }

    override fun pickOverlayMedia(kind: String) {
        if (project.clips.isEmpty()) {
            toast("أضف فيديو أو صورة أولاً")
            return
        }
        engine.pause()
        when (kind) {
            "video" -> pickOverlayVideoLauncher.launch(arrayOf("video/*"))
            "gif" -> pickOverlayGifLauncher.launch(arrayOf("image/gif"))
            else -> pickOverlayImageLauncher.launch(arrayOf("image/*"))
        }
    }

    /** إضافة صورة/GIF/فيديو PiP من الجهاز عند رأس التشغيل. */
    private fun addOverlayMediaFromUri(uri: Uri, requestedKind: String) {
        toast("جارٍ إضافة التراكب…")
        val projectIdAtPick = project.id
        lifecycleScope.launch(Dispatchers.IO) {
            val kind = when {
                requestedKind == "video" -> "video"
                MediaProbe.isGif(this@StudioActivity, uri) -> "gif"
                else -> "image"
            }
            val info = MediaProbe.probe(this@StudioActivity, uri)
            withContext(Dispatchers.Main) {
                // تبدّلت المسودة أثناء الفحص: لا تُضف لمشروع آخر
                if (project.id != projectIdAtPick) return@withContext
                if (kind == "video" &&
                    (info.durationMs <= 0L || !info.hasVideo)
                ) {
                    toast("تعذّرت قراءة الفيديو أو لا مسار صورة فيه")
                    return@withContext
                }
                if (kind == "gif" && info.width <= 0) {
                    toast("تعذّرت قراءة الصورة المتحركة")
                    return@withContext
                }
                if (kind == "image" &&
                    (info.width <= 0 || info.height <= 0)
                ) {
                    toast("تعذّرت قراءة الصورة")
                    return@withContext
                }
                beginEdit()
                val item = OverlayOps.newMedia(
                    kind = kind,
                    uri = uri.toString(),
                    name = info.name,
                    width = info.width,
                    height = info.height,
                    sourceDurationMs = info.durationMs,
                    hasAudio = info.hasAudio,
                    atMs = engine.positionMs,
                    projectDurationMs = project.durationMs
                )
                project.overlayItems.add(item)
                changedOverlay(structural = true)
                endEdit()
                select("overlay", item.id)
                showOverlayPanel(item, seekIfOutside = false)
                toast(
                    when (kind) {
                        "video" -> "أُضيف فيديو صورة داخل صورة بصوته"
                        "gif" -> "أُضيفت صورة متحركة GIF"
                        else -> "أُضيفت صورة تراكب"
                    }
                )
            }
        }
    }

    override fun splitOverlay(item: OverlayItem) {
        if (item.locked) {
            toast("الكتلة مقفلة — افتح القفل أولاً")
            return
        }
        beginEdit()
        val right = OverlayOps.splitOverlay(
            project, item.id, engine.positionMs
        )
        if (right == null) {
            toast("حرّك رأس التشغيل داخل كتلة التراكب (بعيداً عن الحواف) للتقسيم")
        } else {
            changedOverlay(structural = true)
            select("overlay", right.id)
            if (panelMode == "overlay") {
                showOverlayPanel(right, seekIfOutside = false)
            }
            toast("قُسّمت كتلة التراكب عند رأس التشغيل")
        }
        endEdit()
    }

    override fun duplicateOverlay(item: OverlayItem) {
        if (item.locked) {
            toast("الكتلة مقفلة — افتح القفل أولاً")
            return
        }
        beginEdit()
        val copy = OverlayOps.duplicateOverlay(project, item.id)
        if (copy != null) {
            changedOverlay(structural = true)
            select("overlay", copy.id)
            if (panelMode == "overlay") {
                showOverlayPanel(copy, seekIfOutside = false)
            }
            toast("كُرّرت كتلة التراكب بعد نهايتها")
        }
        endEdit()
    }

    override fun deleteOverlay(item: OverlayItem) {
        if (item.locked) {
            toast("الكتلة مقفلة — افتح القفل أولاً")
            return
        }
        beginEdit()
        project.overlayItems.remove(item)
        changedOverlay(structural = true)
        endEdit()
        select("none", null)
        closePanel()
        toast("حُذف التراكب")
    }

    override fun toggleLockOverlay(item: OverlayItem) {
        beginEdit()
        item.locked = !item.locked
        changedOverlay()
        endEdit()
        refreshContextualBar()
        if (panelMode == "overlay") {
            showOverlayPanel(item, seekIfOutside = false)
        }
        toast(if (item.locked) "قُفلت كتلة التراكب" else "فُتح قفل كتلة التراكب")
    }

    override fun reorderOverlay(item: OverlayItem, forward: Boolean) {
        if (item.locked) {
            toast("الكتلة مقفلة — افتح القفل أولاً")
            return
        }
        beginEdit()
        val moved = OverlayOps.reorderOverlay(project, item.id, forward)
        if (moved) {
            changedOverlay(structural = true)
            toast(if (forward) "نُقلت الطبقة للأمام" else "نُقلت الطبقة للخلف")
        } else {
            toast(if (forward) "هذه الطبقة في المقدمة أصلاً" else "هذه الطبقة في الخلف أصلاً")
        }
        endEdit()
    }

    override fun addOverlayKeyframe(item: OverlayItem) {
        if (item.locked) {
            toast("الكتلة مقفلة — افتح القفل أولاً")
            return
        }
        val offset = engine.positionMs - item.startMs
        if (offset !in 0..item.durationMs) {
            toast("حرّك رأس التشغيل داخل كتلة التراكب أولاً")
            return
        }
        beginEdit()
        val pose = OverlayMath.basePoseAt(item, offset)
        OverlayOps.upsertKeyframe(item, offset, pose)
        changedOverlay()
        endEdit()
        if (panelMode == "overlay") {
            overlayPanel.refreshKeyframes()
            overlayPanel.syncPoseSliders()
        }
        toast("أُضيفت نقطة كي فريم ◆ — حرّك رأس التشغيل وغيّر الوضع لصنع الحركة")
    }

    // إيماءات لمس التراكب على المعاينة
    private var overlayGestureStartPose: OverlayMath.Pose? = null
    private var overlayGestureStartScaleFrac: Float = 0f
    private var overlayGestureOffsetMs: Long = 0L

    private val overlayPreviewListener =
        object : OverlayPreviewView.Listener {
            override fun onSelectOverlay(id: String?) {
                if (id == null) {
                    select("none", null)
                    if (panelMode == "overlay") closePanel()
                } else {
                    select("overlay", id)
                }
            }

            override fun onGestureStart(item: OverlayItem) {
                if (blockWhileRecording()) return
                engine.pause()
                beginEdit()
                overlayGestureOffsetMs = (engine.positionMs - item.startMs)
                    .coerceIn(0L, item.durationMs)
                overlayGestureStartPose = OverlayMath.basePoseAt(
                    item, overlayGestureOffsetMs
                )
                overlayGestureStartScaleFrac = item.scaleFrac
            }

            override fun onGesture(
                item: OverlayItem, dxFrac: Float, dyFrac: Float,
                scaleRatio: Float, rotDeltaDeg: Float
            ) {
                val start = overlayGestureStartPose ?: return
                OverlayOps.applyPoseEdit(
                    item, overlayGestureOffsetMs,
                    xFrac = start.xFrac + dxFrac,
                    yFrac = start.yFrac + dyFrac,
                    scale = (start.scale * scaleRatio).coerceIn(0.01f, 5f),
                    rotationDeg = start.rotationDeg + rotDeltaDeg,
                    referenceScaleFrac = overlayGestureStartScaleFrac
                )
                changedOverlay()
                if (panelMode == "overlay") {
                    overlayPanel.syncPoseSliders()
                }
            }

            override fun onGestureEnd(item: OverlayItem) {
                endEdit()
                overlayGestureStartPose = null
                if (panelMode == "overlay") {
                    overlayPanel.refreshKeyframes()
                    overlayPanel.syncPoseSliders()
                }
            }

            override fun onLockedTouch(item: OverlayItem) {
                toast("كتلة التراكب مقفلة — افتح القفل لتحريكها")
            }

            override fun onTapOverlay(item: OverlayItem) {
                if (panelMode != "overlay" || panelItemId != item.id) {
                    showOverlayPanel(item)
                }
            }
        }

    // ---------- الموسيقى: إدراج/استبدال/تسجيل/استخراج/استيراد ----------
    private fun openMusicSheet(replaceId: String? = null) {
        if (musicSheetOpen) return
        replaceTargetId = replaceId
        if (project.clips.isEmpty()) {
            toast("أضف فيديو أو صورة أولاً")
            return
        }
        engine.pause()
        val sheet = MusicInsertSheet(
            activity = this,
            onRecord = { startRecordingFlow() },
            onInsert = { pick -> onMusicPicked(pick) },
            onExtractFromVideo = {
                extractVideoLauncher.launch(arrayOf("video/*"))
            },
            onImportFiles = {
                importAudioLauncher.launch(arrayOf("audio/*"))
            },
            onDismissed = { musicSheetOpen = false }
        )
        musicSheetOpen = true
        sheet.showInsertSheet()
    }

    private fun onMusicPicked(pick: MusicPick) {
        val targetId = replaceTargetId
        replaceTargetId = null
        val targetProject = project
        lifecycleScope.launch(Dispatchers.IO) {
            val info = MediaProbe.probe(this@StudioActivity, pick.uri)
            val duration = when {
                pick.durationMs > 0 -> pick.durationMs
                info.durationMs > 0 -> info.durationMs
                else -> 0L
            }
            withContext(Dispatchers.Main) {
                if (project !== targetProject) {
                    toast("تبدّل المشروع — لم يُضف الصوت")
                    return@withContext
                }
                if (duration <= 0L) {
                    toast("تعذّرت قراءة مدة الصوت")
                    return@withContext
                }
                if (targetId != null) {
                    val clip = project.audioById(targetId)
                    if (clip == null || clip.locked) {
                        // استبدال كتلة حُذفت/قُفلت أثناء القراءة
                        // كان يدرج كتلة جديدة بدل احترام الحذف/القفل
                        toast(
                            if (clip == null) "حُذفت الكتلة — لم يُستبدل شيء"
                            else "الكتلة مقفلة — افتح القفل أولاً"
                        )
                        return@withContext
                    }
                    if (clip != null) {
                        beginEdit()
                        clip.uri = pick.uri.toString()
                        clip.name = pick.name
                        clip.source = pick.source
                        // استبدال تعليق بموسيقى (أو العكس) يبدّل
                        // النوع بصدق بدل بقاء خفض تعليق على أغنية
                        clip.kind = if (pick.source == "record") {
                            "voice"
                        } else "music"
                        if (!clip.isVoice) clip.duckClip = false
                        clip.sourceDurationMs = duration
                        clip.trimStartMs = 0L
                        clip.trimEndMs = 0L
                        clip.keyframes = clip.keyframes
                            .filter { it.offsetMs <= clip.durationMs }.toMutableList()
                        clip.beatsMs = clip.beatsMs
                            .filter { it <= clip.durationMs }.toMutableList()
                        waveforms.remove(clip.id)
                        changed(structural = true)
                        endEdit()
                        loadAudioWaveform(clip)
                        select("audio", clip.id)
                        toast("استُبدلت الموسيقى")
                        return@withContext
                    }
                }
                insertMusic(pick, duration, engine.positionMs)
            }
        }
    }

    private fun insertMusic(pick: MusicPick, durationMs: Long, atMs: Long): AudioClip {
        beginEdit()
        // تعليق محفوظ في «خاصتك» يُدرج تعليقاً لا موسيقى:
        // نوعه وخفضه كالتسجيل الطازج، لا خفض موسيقى عام
        val isVoice = pick.source == "record"
        val clip = AudioClip(
            uri = pick.uri.toString(),
            name = pick.name,
            source = pick.source,
            sourceDurationMs = durationMs,
            startMs = maxOf(0L, atMs),
            kind = if (isVoice) "voice" else "music",
            duckClip = isVoice,
            duckClipAmount = 0.7f
        )
        project.audioClips.add(clip)
        changed(structural = true)
        endEdit()
        loadAudioWaveform(clip)
        select("audio", clip.id)
        toast("أُضيفت «${pick.name}» عند رأس التشغيل")
        return clip
    }

    private fun importAudioFiles(uris: List<Uri>) {
        toast("جارٍ استيراد الصوت إلى «خاصتك»…")
        lifecycleScope.launch(Dispatchers.IO) {
            var atMs = engine.positionMs
            var added = 0
            for (uri in uris) {
                takePersistable(uri)
                val name = MediaProbe.displayName(this@StudioActivity, uri)
                val stored = MusicLibraryStore.addUri(
                    this@StudioActivity, uri, name, "import"
                ) ?: continue
                val duration = stored.durationMs.takeIf { it > 0 }
                    ?: MediaProbe.probe(this@StudioActivity, stored.uri).durationMs
                if (duration <= 0L) continue
                withContext(Dispatchers.Main) {
                    insertMusic(stored, duration, atMs)
                    atMs += duration
                    added++
                }
            }
            withContext(Dispatchers.Main) {
                if (added == 0) toast("تعذّر استيراد الصوت")
                else toast("استُورد $added صوتاً وحُفظ في «خاصتك»")
            }
        }
    }

    private fun extractAudioFromVideo(uri: Uri, insertAfter: Boolean) {
        toast("جارٍ استخراج الصوت من الفيديو…")
        lifecycleScope.launch(Dispatchers.IO) {
            val name = MediaProbe.displayName(this@StudioActivity, uri)
            val pick = extractToLibrary(uri, name, "extracted")
            withContext(Dispatchers.Main) {
                if (pick == null) {
                    toast("تعذّر الاستخراج — ربما لا صوت في هذا الفيديو")
                } else if (insertAfter) {
                    val duration = pick.durationMs
                    if (duration > 0) insertMusic(pick, duration, engine.positionMs)
                    toast("حُفظ الصوت المستخرج في «خاصتك»")
                } else {
                    toast("حُفظ الصوت في «خاصتك»")
                }
            }
        }
    }

    /** استخراج صوت المقطع المحدد بقصه وسرعته وعكسه إلى «خاصتك». */
    private fun extractClipAudio(clip: VideoClip) {
        if (clip.isImage || ClipMath.isFreeze(clip) || !clip.hasAudio) {
            toast("لا صوت أصلي في هذا المقطع")
            return
        }
        toast("جارٍ استخراج صوت المقطع…")
        lifecycleScope.launch(Dispatchers.IO) {
            val temp = File(cacheDir, "extract_clip_${System.nanoTime()}.m4a")
            val pick = try {
                val input = resolveFfmpegInput(clip.uri)
                val filters = ExportCommand.clipAudioFilters(
                    clip, 0, "a", applyVolume = false
                ).joinToString(";")
                val session = FFmpegKit.executeWithArguments(
                    arrayOf(
                        "-y", "-i", input,
                        "-filter_complex", filters,
                        "-map", "[a]",
                        "-c:a", "aac", "-b:a", "192k", "-ar", "44100", "-ac", "2",
                        temp.absolutePath
                    )
                )
                if (!ReturnCode.isSuccess(session.returnCode) ||
                    !temp.isFile || temp.length() == 0L
                ) null else MusicLibraryStore.addFile(
                    this@StudioActivity, temp, clip.name, "extracted"
                )
            } catch (e: Exception) {
                null
            } finally {
                temp.delete()
            }
            withContext(Dispatchers.Main) {
                toast(
                    if (pick != null) {
                        "حُفظ صوت المقطع (بقصه وسرعته) في «خاصتك»"
                    } else "تعذّر استخراج صوت المقطع"
                )
            }
        }
    }

    /** استخراج صوت أي فيديو إلى ملف M4A داخل مكتبة التطبيق. يعمل على IO. */
    private fun extractToLibrary(uri: Uri, name: String, source: String): MusicPick? {
        val temp = File(cacheDir, "extract_${System.nanoTime()}.m4a")
        return try {
            val input = resolveFfmpegInput(uri.toString())
            val session = FFmpegKit.executeWithArguments(
                arrayOf(
                    "-y", "-i", input, "-vn",
                    "-c:a", "aac", "-b:a", "192k", "-ar", "44100", "-ac", "2",
                    temp.absolutePath
                )
            )
            if (!ReturnCode.isSuccess(session.returnCode) || !temp.isFile || temp.length() == 0L) {
                null
            } else {
                MusicLibraryStore.addFile(this, temp, name, source)
            }
        } catch (e: Exception) {
            null
        } finally {
            temp.delete()
        }
    }

    // ---------- الترجمة والتعليق الصوتي (2.2) ----------
    private fun openSubtitleTool() {
        if (project.clips.isEmpty()) {
            toast("أضف فيديو أو صورة أولاً")
            return
        }
        engine.pause()
        val cue = if (selectedKind == "subtitle") {
            project.subtitleById(selectedId)
        } else {
            SubtitleMath.activeAt(project.subtitleCues, engine.positionMs)
                .firstOrNull()
        }
        if (cue != null) {
            selectedKind = "subtitle"
            selectedId = cue.id
            timeline.select(selectedKind, selectedId)
        }
        showSubtitlePanel(cue)
    }

    private fun showSubtitlePanel(cue: SubtitleCue?) {
        // نمط/حجم/لون الترجمة لا يظهر إن كان رأس التشغيل بعيداً
        // عن السطر فتبدو المنزلقات ميتة (2.8)
        if (cue != null) {
            val pos = engine.positionMs
            if (pos < cue.startMs || pos >= cue.endMs) {
                directSeek(cue.startMs + minOf(10L, cue.durationMs / 2))
            }
        }
        setPanelView(
            "subtitle", cue?.id, subtitlePanel.subtitlePanel(cue), 290
        )
        syncSubtitlePreview(engine.positionMs)
    }

    override fun refreshSubtitlePanel() {
        if (panelMode == "subtitle") {
            showSubtitlePanel(project.subtitleById(selectedId))
        }
    }

    override fun importSubtitles() {
        engine.pause()
        importSubtitleLauncher.launch(
            arrayOf("text/*", "application/octet-stream", "*/*")
        )
    }

    private fun importSubtitlesFromUri(uri: Uri) {
        toast("جارٍ قراءة ملف الترجمة…")
        val targetProject = project
        lifecycleScope.launch(Dispatchers.IO) {
            var tooLarge = false
            val result = try {
                // قراءة محدودة: منتقي */* قد يسلّم فيديو بمئات
                // الميغابايت فتنهار الذاكرة بـreadBytes كاملة.
                // ألف سطر × 500 حرف لا يحتاج أكثر من بضعة MB
                val bytes = contentResolver.openInputStream(uri)?.use { input ->
                    val buffer = java.io.ByteArrayOutputStream()
                    val chunk = ByteArray(64 * 1024)
                    var total = 0
                    while (true) {
                        val read = input.read(chunk)
                        if (read < 0) break
                        total += read
                        if (total > 8 * 1024 * 1024) {
                            tooLarge = true
                            break
                        }
                        buffer.write(chunk, 0, read)
                    }
                    if (tooLarge) null else buffer.toByteArray()
                }
                if (bytes == null || bytes.isEmpty()) null
                else SubtitleMath.parse(SubtitleMath.decode(bytes))
            } catch (e: Exception) {
                null
            }
            withContext(Dispatchers.Main) {
                if (project !== targetProject) {
                    toast("تبدّل المشروع أثناء الاستيراد — لم تُضف السطور")
                    return@withContext
                }
                if (tooLarge) {
                    toast("ملف الترجمة أكبر من 8MB — تأكد أنه SRT/VTT")
                    return@withContext
                }
                if (result == null || result.cues.isEmpty()) {
                    toast(
                        "لم يُعثر على سطور ترجمة صالحة في الملف — " +
                            "تأكد أنه SRT أو VTT"
                    )
                    return@withContext
                }
                beginEdit()
                val existing = project.subtitleCues.size
                val room = (SubtitleMath.MAX_CUES - existing)
                    .coerceAtLeast(0)
                val added = result.cues.take(room)
                project.subtitleCues.addAll(added)
                changed(structural = true)
                endEdit()
                val first = added.firstOrNull()
                if (first != null) {
                    selectedKind = "subtitle"
                    selectedId = first.id
                    timeline.select(selectedKind, selectedId)
                    directSeek(first.startMs)
                }
                showSubtitlePanel(first)
                val notes = mutableListOf<String>()
                if (result.skipped > 0) {
                    notes += "تُخطّي ${result.skipped} كتلة تالفة"
                }
                if (result.repaired > 0) {
                    notes += "أُصلح توقيت ${result.repaired} سطر"
                }
                val dropped = result.truncated +
                    (result.cues.size - added.size)
                if (dropped > 0) {
                    notes += "تُرك $dropped سطر فوق حد " +
                        "${SubtitleMath.MAX_CUES}"
                }
                toast(
                    "استُورد ${added.size} سطر ترجمة" +
                        if (notes.isEmpty()) "" else
                            " (" + notes.joinToString("، ") + ")"
                )
            }
        }
    }

    override fun exportSubtitles() {
        if (project.subtitleCues.none { it.text.isNotBlank() }) {
            toast("لا سطور ترجمة لتصديرها")
            return
        }
        val base = project.name.ifBlank { "Laqta" }
            .replace(Regex("[^\\p{L}\\p{N}_-]+"), "-")
            .trim('-').take(80).ifBlank { "Laqta" }
        exportSubtitleLauncher.launch("$base.srt")
    }

    private fun writeSubtitlesToUri(uri: Uri) {
        val srt = SubtitleMath.toSrt(project.subtitleCues)
        lifecycleScope.launch(Dispatchers.IO) {
            val ok = try {
                // مجرى null كان يُعلن نجاحاً كاذباً بلا ملف
                val stream = contentResolver.openOutputStream(uri)
                if (stream == null) false else {
                    stream.use { out ->
                        out.write(srt.toByteArray(Charsets.UTF_8))
                    }
                    true
                }
            } catch (e: Exception) {
                false
            }
            withContext(Dispatchers.Main) {
                toast(
                    if (ok) "حُفظ ملف SRT" else "تعذّر حفظ ملف SRT"
                )
            }
        }
    }

    override fun addSubtitleCue() {
        if (project.clips.isEmpty()) {
            toast("أضف فيديو أو صورة أولاً")
            return
        }
        if (project.subtitleCues.size >= SubtitleMath.MAX_CUES) {
            toast("وصلت الترجمة حد ${SubtitleMath.MAX_CUES} سطر")
            return
        }
        engine.pause()
        beginEdit()
        val cue = SubtitleMath.newCueAt(
            engine.positionMs, project.durationMs
        )
        project.subtitleCues.add(cue)
        changed(structural = true)
        endEdit()
        selectedKind = "subtitle"
        selectedId = cue.id
        timeline.select(selectedKind, selectedId)
        showSubtitlePanel(cue)
        toast("أُضيف سطر ترجمة عند رأس التشغيل — اكتبه في اللوحة")
    }

    override fun selectSubtitle(cue: SubtitleCue, seek: Boolean) {
        selectedKind = "subtitle"
        selectedId = cue.id
        timeline.select(selectedKind, selectedId)
        if (seek) directSeek(cue.startMs)
        showSubtitlePanel(cue)
        refreshContextualBar()
    }

    override fun duplicateSubtitle(cue: SubtitleCue) {
        if (cue.locked) {
            toast("السطر مقفل — افتح القفل أولاً")
            return
        }
        beginEdit()
        val copy = SubtitleMath.duplicateCue(project, cue.id)
        if (copy == null) {
            endEdit()
            toast("تعذّر التكرار — حدّ السطور أو نهاية الخط الزمني")
            return
        }
        changed(structural = true)
        endEdit()
        selectSubtitle(copy, seek = true)
        toast("كُرّر السطر بعد نهايته")
    }

    override fun deleteSubtitle(cue: SubtitleCue) {
        if (cue.locked) {
            toast("السطر مقفل — افتح القفل أولاً")
            return
        }
        beginEdit()
        project.subtitleCues.remove(cue)
        changed(structural = true)
        endEdit()
        selectedKind = "none"
        selectedId = null
        timeline.select(selectedKind, selectedId)
        if (panelMode == "subtitle") {
            showSubtitlePanel(null)
        } else {
            refreshContextualBar()
        }
        toast("حُذف سطر الترجمة")
    }

    override fun toggleLockSubtitle(cue: SubtitleCue) {
        beginEdit()
        cue.locked = !cue.locked
        changed(structural = true)
        endEdit()
        if (panelMode == "subtitle") {
            showSubtitlePanel(cue)
        } else {
            refreshContextualBar()
        }
        toast(if (cue.locked) "قُفل السطر" else "فُتح قفل السطر")
    }

    // ---------- التسجيل / التعليق الصوتي ----------
    override fun recordVoiceover() {
        startRecordingFlow(atMs = engine.positionMs, replaceId = null)
    }

    override fun reRecordVoice(clip: AudioClip) {
        if (clip.locked) {
            toast("الكتلة مقفلة — افتح القفل أولاً")
            return
        }
        startRecordingFlow(atMs = clip.startMs, replaceId = clip.id)
    }

    private fun startRecordingFlow(
        atMs: Long = engine.positionMs, replaceId: String? = null
    ) {
        if (project.clips.isEmpty()) {
            toast("أضف فيديو أو صورة أولاً")
            return
        }
        engine.pause()
        pendingRecordAtMs = atMs
        pendingReRecordId = replaceId
        if (ContextCompat.checkSelfPermission(
                this, Manifest.permission.RECORD_AUDIO
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            pendingRecord = true
            ActivityCompat.requestPermissions(
                this, arrayOf(Manifest.permission.RECORD_AUDIO),
                REQ_RECORD
            )
            return
        }
        showRecordPanel()
    }

    override fun onRequestPermissionsResult(
        requestCode: Int, permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(
            requestCode, permissions, grantResults
        )
        if (requestCode == REQ_RECORD && pendingRecord) {
            pendingRecord = false
            if (grantResults.firstOrNull() ==
                PackageManager.PERMISSION_GRANTED
            ) {
                showRecordPanel()
            } else {
                pendingReRecordId = null
                toast(
                    "لا يمكن التسجيل بلا إذن الميكروفون — فعّله من " +
                        "إعدادات التطبيق ثم حاول مجدداً"
                )
            }
        }
    }

    private fun showRecordPanel() {
        val replace = pendingReRecordId?.let { project.audioById(it) }
        directSeek(pendingRecordAtMs)
        setPanelView(
            "record", pendingReRecordId,
            voiceRecordPanel.view(pendingRecordAtMs, replace?.name),
            270
        )
    }

    private val voiceRecordCallbacks =
        object : VoiceRecordPanel.Callbacks {
            override fun onStartPlayback(atMs: Long) {
                // الأخذة القديمة صامتة أثناء إعادة تسجيلها،
                // وبلا بحث إن كنا عند الموضع أصلاً (بحث لحظة
                // بدء الميكروفون يزحزح التزامن بتخزين مؤقت)
                engine.mutedAudioId = pendingReRecordId
                if (kotlin.math.abs(engine.positionMs - atMs) > 50L) {
                    directSeek(atMs)
                }
                engine.play()
            }

            override fun onStopPlayback() {
                engine.mutedAudioId = null
                engine.pause()
            }

            override fun onRecorded(
                file: File, durationMs: Long, atMs: Long
            ) {
                val replaceId = pendingReRecordId
                pendingReRecordId = null
                val takeId = "take_${System.currentTimeMillis()}_" +
                    System.nanoTime()
                val take = PendingTake(
                    id = takeId,
                    file = File(
                        pendingTakesDir(), "$takeId.m4a"
                    ),
                    durationMs = durationMs, atMs = atMs,
                    replaceId = replaceId,
                    targetProjectId = project.id
                )
                closePanel()
                registerRecording(take, sourceFile = file)
            }

            override fun onCancelled() {
                pendingReRecordId = null
                if (::engine.isInitialized) engine.mutedAudioId = null
                if (panelMode == "record") {
                    // إغلاق مباشر بلا إعادة دخول في منطق الإلغاء
                    panelMode = null
                    panelItemId = null
                    panelContainer.visibility = View.GONE
                    panelContainer.removeAllViews()
                    bottomBar.visibility = View.VISIBLE
                    timeline.compactMainOnly = false
                    refreshContextualBar()
                }
            }

            override fun toast(message: String) =
                this@StudioActivity.toast(message)
        }

    // ---------- أخذات تسجيل معلقة (CodeRabbit ج3) ----------
    // فشل تسجيل المكتبة كان يعلّق الأخذة بحوار فقط: إغلاقه/
    // إعادة إنشاء النشاط يضيّع معلومات الإعادة والملف
    // المؤقت بالكاش قد يُنظَّف. الآن تُنسخ الأخذة لملفات
    // التطبيق مع ملف معلومات (مدة/موضع/استبدال/مشروع هدف)
    // قبل أول محاولة، وتبقى حتى نجاح التسجيل أو حذف صريح.

    private fun pendingTakesDir(): File =
        File(filesDir, "pending_voice_takes")

    private fun pendingTakeMeta(take: PendingTake): File =
        File(pendingTakesDir(), "${take.id}.meta")

    /** نتيجة تثبيت أخذة: الأخذة الفعلية وهل هي قابلة
     * للاسترداد فعلاً (نسخة + معلومات) أم لا (ج4). */
    private data class PendingPersist(
        val take: PendingTake, val durable: Boolean
    )

    /** كتابة معلومات الاسترداد ذرياً: مؤقت ثم rename فوق
     * القديمة، فانقطاع أثناء إعادة المحاولة لا يترك
     * معلومات مقطوعة/غير مكتشفة والقديمة تبقى حتى الالتزام. */
    private fun writePendingTakeMeta(take: PendingTake): Boolean {
        val meta = pendingTakeMeta(take)
        val tmp = File(pendingTakesDir(), "${take.id}.meta.tmp")
        return try {
            pendingTakesDir().mkdirs()
            tmp.writeText(
                "durationMs=${take.durationMs}\n" +
                    "atMs=${take.atMs}\n" +
                    "replaceId=${take.replaceId.orEmpty()}\n" +
                    "targetProjectId=${take.targetProjectId}\n" +
                    "filePath=${take.file.absolutePath}\n"
            )
            if (tmp.renameTo(meta)) {
                true
            } else {
                tmp.delete()
                false
            }
        } catch (e: Exception) {
            try { tmp.delete() } catch (ignored: Exception) { }
            false
        }
    }

    /**
     * نسخ الأخذة وكتابة معلوماتها (IO) بنتيجة صريحة (ج4):
     * الأصل لا يُحذف إلا بعد نسخة كاملة (مؤقت + rename
     * وتحقق طول) ومعلومات ملتزمة ذرياً تشير إليها، فلا
     * نافذة يضيع فيها الصوت أو يبقى بلا معلومات مكتشفة.
     * فشل النسخ يثبّت المعلومات على الأصل نفسه إن أمكن،
     * وفشل المعلومات يعيد durable=false ليُبلَّغ المستخدم
     * بدل وعد «لاحقاً» دائم كاذب.
     */
    private fun persistPendingTake(
        take: PendingTake, sourceFile: File
    ): PendingPersist {
        val dest = File(pendingTakesDir(), "${take.id}.m4a")
        var actual = take.copy(file = dest)
        var copied = sourceFile.absolutePath ==
            dest.absolutePath && dest.isFile &&
            dest.length() > 0L
        if (!copied && sourceFile.isFile &&
            sourceFile.length() > 0L
        ) {
            val tmp = File(
                pendingTakesDir(), "${take.id}.m4a.tmp"
            )
            copied = try {
                pendingTakesDir().mkdirs()
                sourceFile.copyTo(tmp, overwrite = true)
                tmp.length() == sourceFile.length() &&
                    tmp.renameTo(dest)
            } catch (e: Exception) {
                false
            }
            if (!copied) {
                try { tmp.delete() } catch (e: Exception) { }
            }
        }
        if (copied) {
            if (writePendingTakeMeta(actual)) {
                // النسخة والمعلومات قابلتان للاسترداد الآن
                // فقط يُحذف الأصل الخارجي
                if (sourceFile.absolutePath !=
                    dest.absolutePath
                ) {
                    try { sourceFile.delete() }
                    catch (e: Exception) { }
                }
                return PendingPersist(actual, durable = true)
            }
            // معلومات فاشلة: الأصل يبقى مرجع الأخذة ولا
            // يُحذف، والنسخة بلا معلومات تُكتشف بمسح
            // الصوت في readPendingTakes إن ضاع الأصل
            if (sourceFile.isFile) {
                actual = take.copy(file = sourceFile)
            }
            return PendingPersist(actual, durable = false)
        }
        // نسخ فاشل: ثبّت المعلومات على الأصل حتى لا تضيع
        // الأخذة، وإعادة المحاولة تنسخها من جديد
        if (sourceFile.isFile && sourceFile.length() > 0L) {
            actual = take.copy(file = sourceFile)
            return PendingPersist(
                actual, durable = writePendingTakeMeta(actual)
            )
        }
        return PendingPersist(actual, durable = false)
    }

    /** الأخذات المعلقة المحفوظة، الأقدم أولاً. صوت بلا
     * معلومات (انقطاع قبل كتابتها) يُكتشف بمسح المجلد
     * ويُعرض للاسترداد بدل بقائه يتيماً لا تراه الواجهة. */
    private fun readPendingTakes(): List<PendingTake> {
        val metas = try {
            pendingTakesDir().listFiles { f ->
                f.name.endsWith(".meta")
            }?.sortedBy { it.lastModified() }.orEmpty()
        } catch (e: Exception) {
            emptyList()
        }
        val found = metas.mapNotNull { meta ->
            try {
                val values = meta.readLines().mapNotNull { line ->
                    val eq = line.indexOf('=')
                    if (eq <= 0) null
                    else line.substring(0, eq) to
                        line.substring(eq + 1)
                }.toMap()
                val file = values["filePath"]?.let { File(it) }
                if (file == null || !file.isFile ||
                    file.length() <= 0L
                ) {
                    // معلومات بلا صوت: أخذة غير قابلة للاسترداد
                    meta.delete()
                    return@mapNotNull null
                }
                PendingTake(
                    id = meta.name.removeSuffix(".meta"),
                    file = file,
                    durationMs =
                        values["durationMs"]?.toLongOrNull() ?: 0L,
                    atMs = values["atMs"]?.toLongOrNull() ?: 0L,
                    replaceId = values["replaceId"]
                        ?.takeIf { it.isNotEmpty() },
                    targetProjectId =
                        values["targetProjectId"].orEmpty()
                )
            } catch (e: Exception) {
                null
            }
        }
        val known = found.map { it.id }.toSet()
        val orphans = try {
            pendingTakesDir().listFiles { f ->
                f.name.endsWith(".m4a")
            }?.sortedBy { it.lastModified() }.orEmpty()
        } catch (e: Exception) {
            emptyList()
        }.mapNotNull { audio ->
            val id = audio.name.removeSuffix(".m4a")
            if (id in known || !audio.isFile ||
                audio.length() <= 0L ||
                File(pendingTakesDir(), "$id.meta").exists()
            ) {
                null
            } else {
                // بلا معلومات: موضع/هدف مجهولان، لكن الصوت
                // نفسه يُسترد للمكتبة بدل فقدانه
                PendingTake(
                    id = id, file = audio, durationMs = 0L,
                    atMs = 0L, replaceId = null,
                    targetProjectId = ""
                )
            }
        }
        return found + orphans
    }

    private fun clearPendingTake(take: PendingTake) {
        // الصوت أولاً (بما فيه النسخة القانونية والمؤقتات):
        // حذف المعلومات أولاً كان يترك صوتاً يتيماً عند
        // الانقطاع، وبقاء المعلومات عند فشل حذف الصوت
        // يبقيه مكتشفاً لحذف/استرداد لاحق
        val canonical = File(
            pendingTakesDir(), "${take.id}.m4a"
        )
        var audioGone = true
        for (f in listOf(
            take.file, canonical,
            File(pendingTakesDir(), "${take.id}.m4a.tmp"),
            File(pendingTakesDir(), "${take.id}.meta.tmp")
        )) {
            try {
                if (f.exists() && !f.delete()) audioGone = false
            } catch (e: Exception) {
                audioGone = false
            }
        }
        if (audioGone) {
            try { pendingTakeMeta(take).delete() }
            catch (e: Exception) { }
        }
    }

    /** حذف صريح من المستخدم فقط، ثم عرض المعلقة التالية. */
    private fun discardPendingTake(take: PendingTake) {
        clearPendingTake(take)
        toast("حُذف التسجيل المعلّق")
        handler.post { offerPendingTakes() }
    }

    /**
     * عرض أقدم أخذة معلقة عند بدء النشاط/بعد حسم سابقتها:
     * إعادة محاولة، أو حذف صريح، أو تأجيل يبقيها محفوظة
     * لعرض لاحق. حوار آخر مفتوح يؤجل العرض لا الأخذة.
     */
    private fun offerPendingTakes(attempt: Int = 0) {
        if (isFinishing || isDestroyed) return
        if (dialogOpen || pendingTakeDialogOpen) {
            if (attempt < 20) {
                handler.postDelayed(
                    { offerPendingTakes(attempt + 1) }, 500L
                )
            }
            return
        }
        val pending = readPendingTakes()
            .filter { it.id !in pendingTakeInFlight }
        val take = pending.firstOrNull() ?: return
        pendingTakeDialogOpen = true
        val more = if (pending.size > 1) {
            " (ومعها ${pending.size - 1} أخرى معلقة)"
        } else {
            ""
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("تسجيل لم يُحفظ بعد")
            .setMessage(
                "تعليق صوتي عند " +
                    "${AudioMath.formatTime(take.atMs)} محفوظ " +
                    "على الجهاز ولم يدخل «خاصتك» بعد$more — " +
                    "أعد المحاولة أو احذفه صراحة، والتأجيل " +
                    "يبقيه لعرض لاحق."
            )
            .setCancelable(false)
            .setPositiveButton("إعادة المحاولة") { _, _ ->
                registerRecording(take)
            }
            .setNegativeButton("حذف التسجيل") { _, _ ->
                discardPendingTake(take)
            }
            .setNeutralButton("لاحقاً", null)
            .create()
        dialog.setOnDismissListener {
            pendingTakeDialogOpen = false
        }
        dialog.show()
    }

    /**
     * تسجيل أخذة بالمكتبة ثم إدراجها بمشروعها الهدف إن كان
     * ما زال الحالي (بالمعرّف لا بهوية الكائن فتنجو إعادة
     * الإنشاء). الفشل يبقي الملف والمعلومات محفوظة ويعرض
     * إعادة/حذفاً/تأجيلاً؛ النجاح وحده يمسح المعلقة.
     */
    private fun registerRecording(
        take: PendingTake, sourceFile: File? = null
    ) {
        if (!pendingTakeInFlight.add(take.id)) return
        lifecycleScope.launch(Dispatchers.IO) {
            val persistResult = persistPendingTake(
                take, sourceFile ?: take.file
            )
            val persisted = persistResult.take
            val pick = MusicLibraryStore.addFile(
                this@StudioActivity, persisted.file,
                "تعليق صوتي " + AudioMath.formatTime(persisted.atMs),
                "record"
            )
            if (pick != null) clearPendingTake(persisted)
            withContext(Dispatchers.Main) {
                pendingTakeInFlight.remove(persisted.id)
                if (pick == null) {
                    // نشاط يغادر: لا حوار على نشاط ميت؛ الأخذة
                    // القابلة للاسترداد تُعرض عند إعادة الإنشاء
                    if (!isFinishing && !isDestroyed) {
                        pendingTakeDialogOpen = true
                        // وعد «لاحقاً» فقط إن التزمت النسخة
                        // والمعلومات فعلاً (ج4)، وإلا إبلاغ
                        // صريح أن التأجيل قد يفقد التسجيل
                        val durable = persistResult.durable
                        val dialog = AlertDialog.Builder(
                            this@StudioActivity
                        )
                            .setTitle("تعذّر حفظ التسجيل")
                            .setMessage(
                                if (durable) {
                                    "التسجيل محفوظ على الجهاز " +
                                        "ولم يُحذف — أعد المحاولة " +
                                        "لإدخاله في «خاصتك»، أو " +
                                        "أجّله فيبقى معلقاً لعرض لاحق"
                                } else {
                                    "تعذّر تثبيت التسجيل بشكل " +
                                        "قابل للاسترداد على الجهاز " +
                                        "— أعد المحاولة الآن، " +
                                        "فالتأجيل قد يفقده نهائياً"
                                }
                            )
                            .setCancelable(false)
                            .setPositiveButton("إعادة المحاولة") { _, _ ->
                                registerRecording(persisted)
                            }
                            .setNegativeButton("حذف التسجيل") { _, _ ->
                                discardPendingTake(persisted)
                            }
                            .setNeutralButton(
                                if (durable) "لاحقاً"
                                else "لاحقاً (قد يُفقد)",
                                null
                            )
                            .create()
                        dialog.setOnDismissListener {
                            pendingTakeDialogOpen = false
                        }
                        dialog.show()
                    }
                    return@withContext
                }
                // فحص مدة فاشل لا يرمي أخذة صالحة: مدة
                // التسجيل المقاسة بديل صادق
                val effectiveDuration =
                    if (pick.durationMs > 0) pick.durationMs
                    else persisted.durationMs
                if (project.id != persisted.targetProjectId) {
                    toast(
                        "حُفظ التعليق في «خاصتك» — تبدّل " +
                            "المشروع فلم يُدرج فيه"
                    )
                    handler.post { offerPendingTakes() }
                    return@withContext
                }
                val replaceId = persisted.replaceId
                if (replaceId != null) {
                    val clip = project.audioById(replaceId)
                    if (clip == null || clip.locked) {
                        // حُذفت/قُفلت أثناء الحفظ: لا إدراج
                        // كتلة جديدة تعيدها من العدم
                        toast(
                            "حُفظ التعليق في «خاصتك» — الكتلة " +
                                "الأصلية لم تعد متاحة للاستبدال"
                        )
                        handler.post { offerPendingTakes() }
                        return@withContext
                    }
                    beginEdit()
                    clip.uri = pick.uri.toString()
                    clip.name = pick.name
                    clip.source = pick.source
                    clip.kind = "voice"
                    clip.sourceDurationMs = effectiveDuration
                    clip.trimStartMs = 0L
                    clip.trimEndMs = 0L
                    clip.keyframes = clip.keyframes
                        .filter {
                            it.offsetMs <= clip.durationMs
                        }.toMutableList()
                    clip.beatsMs = mutableListOf()
                    waveforms.remove(clip.id)
                    changed(structural = true)
                    endEdit()
                    loadAudioWaveform(clip)
                    select("audio", clip.id)
                    showAudioPanel(clip)
                    toast(
                        "أُعيد التسجيل وحُفظ في «خاصتك» " +
                            "مع الحفاظ على المستوى والتلاشي"
                    )
                    handler.post { offerPendingTakes() }
                    return@withContext
                }
                insertVoiceover(
                    pick, effectiveDuration, persisted.atMs
                )
                handler.post { offerPendingTakes() }
            }
        }
    }

    private fun insertVoiceover(
        pick: MusicPick, durationMs: Long, atMs: Long
    ): AudioClip {
        beginEdit()
        val clip = AudioClip(
            uri = pick.uri.toString(),
            name = pick.name,
            source = pick.source,
            sourceDurationMs = durationMs,
            startMs = maxOf(0L, atMs),
            kind = "voice",
            duckClip = true,
            duckClipAmount = 0.7f
        )
        project.audioClips.add(clip)
        changed(structural = true)
        endEdit()
        loadAudioWaveform(clip)
        select("audio", clip.id)
        showAudioPanel(clip)
        toast(
            "حُفظ التعليق في «خاصتك» وأُضيف عند رأس التشغيل — " +
                "خفض صوت المقطع أثناءه مفعّل ويمكن إيقافه من اللوحة"
        )
        return clip
    }

    // ---------- المسودات والقوالب (2.5) ----------
    // لا زر سفلي جديد: كلها من زر المسودات العلوي أو الرئيسية.
    // حوار واحد في كل مرة، وتبديل المشروع يحفظ الحالي أولاً حتى
    // لا تختلط مسودة بأخرى.

    private fun managedShow(dialog: AlertDialog) {
        val seq = ++dialogSeq
        dialogOpen = true
        dialog.setOnDismissListener {
            if (seq == dialogSeq) dialogOpen = false
        }
        dialog.show()
    }

    /** حفظ قسري حتى لمشروع فارغ جديد حتى يظهر في القائمة. */
    private fun forceSaveProject(p: StudioProject) {
        p.updatedAt = System.currentTimeMillis()
        val json = DraftStore.toJson(p)
        val id = p.id
        val revision = DraftStore.claimRevision(id)
        kotlinx.coroutines.CoroutineScope(saveDispatcher).launch {
            val ok = DraftStore.saveJson(
                this@StudioActivity, id, json, revision
            )
            if (!ok) {
                withContext(Dispatchers.Main) {
                    toast(
                        "تعذّر حفظ المشروع الجديد في المسودات — " +
                            "سيُعاد الحفظ مع أول تعديل"
                    )
                }
            }
        }
    }

    private fun switchToProject(
        p: StudioProject, forceSave: Boolean,
        draftId: String? = null,
        onSwitched: (() -> Unit)? = null
    ) {
        // التبديل بعد التزام حفظ الحالي فقط (CodeRabbit ج2/ج4):
        // تحذير مع فتح القائمة لم يكن إقرار حفظ، ووجهة مسودة
        // تُعاد قراءتها بالمعرّف لحظة التبديل فلا تُحيا محذوفة
        val install: (StudioProject) -> Unit = { loaded ->
            project = loaded
            if (deletedProjectId != loaded.id) {
                deletedProjectId = null
            }
            undoStack.clear(); redoStack.clear()
            selectedKind = "none"; selectedId = null
            closePanel()
            loadProjectIntoUi(0L)
            if (forceSave) {
                forceSaveProject(loaded)
            } else {
                saveDraftNow()
            }
            onSwitched?.invoke()
        }
        if (draftId != null) {
            saveCurrentThenDraft(draftId, install)
        } else {
            saveCurrentThen { install(p) }
        }
    }

    private fun newEmptyProject() {
        switchToProject(
            StudioProject(name = "مشروع جديد"), forceSave = true
        ) {
            toast("مشروع جديد فارغ — أضف فيديو أو صورة من زر +")
        }
    }

    private fun showDraftsDialog() {
        if (blockWhileRecording()) return
        // حذف معلق (ج3): فتح القائمة كان يلقط المشروع
        // المغادر ويحجز مراجعة جديدة أعلى من شاهد الحذف
        // فيُحيي المسودة بعد حذف ملفها. القائمة تنتظر
        // استقرار الحذف، واكتماله يعيد فتحها بنفسه
        if (deletingDraftId != null ||
            project.id == deletedProjectId
        ) {
            toast("جارٍ حذف مسودة — انتظر لحظة")
            return
        }
        // تبديل منتظر (ج4): فتح القائمة أثناءه كان يتيح حذف
        // الوجهة أو تسمية/نسخ المغادر بمراجعة تنافس الحفظ
        // الأخير. الانتظار لحظة كتابة واحدة ثم تُفتح عادياً
        if (switchSaveInFlight) {
            toast("جارٍ حفظ المسودة الحالية للتبديل — انتظر لحظة")
            return
        }
        if (dialogOpen) return
        dialogOpen = true
        // حفظ متزامن قبل القائمة: الحفظ المؤجل على خيطه كان
        // قد لا يصل قبل قراءة المسودات فتظهر نسخة أقدم ويفقد
        // آخر تعديل عند التبديل والعودة
        saveRunnable?.let { handler.removeCallbacks(it) }
        val snapshotJson = DraftStore.toJson(project)
        val snapshotId = project.id
        val snapshotRevision = DraftStore.claimRevision(snapshotId)
        val snapshotEmpty = project.clips.isEmpty() &&
            project.audioClips.isEmpty() && project.textItems.isEmpty() &&
            project.overlayItems.isEmpty() &&
            project.subtitleCues.isEmpty()
        lifecycleScope.launch(Dispatchers.IO) {
            val saved = if (!snapshotEmpty ||
                DraftStore.exists(this@StudioActivity, snapshotId)
            ) {
                DraftStore.saveJson(
                    this@StudioActivity, snapshotId, snapshotJson,
                    snapshotRevision
                )
            } else {
                true
            }
            val drafts = DraftStore.list(this@StudioActivity)
            withContext(Dispatchers.Main) {
                dialogOpen = false
                // فشل الحفظ لا يُخفى: القائمة قد تعرض نسخة
                // أقدم، لكن التبديل نفسه محظور حتى ينجح حفظ
                // الحالي (saveCurrentThen) فلا فقد تعديلات
                if (!saved) {
                    toast(
                        "تعذّر حفظ أحدث تعديل — القائمة قد تعرض " +
                            "نسخة أقدم، ولن يُبدَّل المشروع حتى " +
                            "ينجح الحفظ"
                    )
                }
                showDraftsList(drafts)
            }
        }
    }

    private fun showDraftsList(drafts: List<StudioProject>) {
        val root = StudioUi.column(this).apply {
            setPadding(dp(16), dp(8), dp(16), dp(4))
        }
        val actions = StudioUi.row(this)
        lateinit var dialog: AlertDialog
        actions.addView(StudioUi.pill(
            this, "مشروع جديد فارغ",
            bg = StudioUi.ORANGE, color = Color.WHITE
        ) {
            dialog.dismiss()
            newEmptyProject()
        })
        actions.addView(StudioUi.pill(this, "القوالب") {
            dialog.dismiss()
            showTemplatesDialog()
        })
        root.addView(actions)
        root.addView(StudioUi.tv(
            this,
            "انقر مسودة لفتحها، و⋯ لتسميتها أو نسخها أو حذفها. " +
                "الحفظ تلقائي وكل مشروع مستقل عن غيره.",
            12f, StudioUi.MUTED
        ).apply { setPadding(0, dp(8), 0, dp(4)) })
        if (drafts.isEmpty()) {
            root.addView(StudioUi.tv(
                this, "لا مسودات محفوظة بعد — ابدأ مشروعاً جديداً أو قالباً.",
                14f, StudioUi.TEXT
            ).apply { setPadding(0, dp(12), 0, dp(12)) })
        }
        val listColumn = StudioUi.column(this)
        drafts.forEachIndexed { index, draft ->
            listColumn.addView(draftRow(draft, index) { dialog.dismiss() })
        }
        root.addView(android.widget.ScrollView(this).apply {
            addView(listColumn)
            // سقف ارتفاع حتى لا تدفع قائمة طويلة أزرار الأعلى خارج الشاشة
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                if (drafts.size > 4) dp(420)
                else ViewGroup.LayoutParams.WRAP_CONTENT
            )
        })
        dialog = AlertDialog.Builder(this)
            .setTitle("مسودات الاستديو")
            .setView(root)
            .setNegativeButton("إغلاق", null)
            .create()
        managedShow(dialog)
    }

    private fun draftRow(
        draft: StudioProject, index: Int, closeList: () -> Unit
    ): View {
        val row = StudioUi.row(this).apply {
            background = StudioUi.rounded(StudioUi.CARD, 14, this@StudioActivity)
            setPadding(dp(10), dp(8), dp(10), dp(8))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
            isClickable = true
            setOnClickListener {
                closeList()
                openDraft(draft)
            }
        }
        val thumb = ImageView(this).apply {
            tag = draft.id
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = StudioUi.rounded(StudioUi.CARD2, 10, this@StudioActivity)
            layoutParams = LinearLayout.LayoutParams(dp(64), dp(64))
            contentDescription = "صورة مصغرة لمسودة ${draft.name}"
        }
        row.addView(thumb)
        // مصغرة الغلاف لأول 20 مسودة فقط حتى لا تثقل القائمة
        if (index < 20 && draft.clips.isNotEmpty()) {
            lifecycleScope.launch(Dispatchers.IO) {
                val bitmap = try {
                    coverThumbBitmap(draft, draft.coverMs)
                } catch (e: Exception) {
                    null
                }
                if (bitmap != null) {
                    withContext(Dispatchers.Main) {
                        if (thumb.tag == draft.id) {
                            thumb.setImageBitmap(bitmap)
                        }
                    }
                }
            }
        }
        val date = java.text.SimpleDateFormat(
            "yyyy-MM-dd HH:mm", java.util.Locale.US
        ).format(java.util.Date(draft.updatedAt))
        val texts = StudioUi.column(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
            ).apply { marginStart = dp(12) }
        }
        texts.addView(StudioUi.tv(
            this,
            draft.name + if (draft.id == project.id) " • الحالية" else "",
            15f, StudioUi.TEXT, bold = true
        ).apply {
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        })
        texts.addView(StudioUi.tv(
            this,
            "${AudioMath.formatTime(draft.durationMs)} • " +
                "${draft.clips.size} مقطع • $date",
            12f, StudioUi.MUTED
        ).apply { setPadding(0, dp(3), 0, 0) })
        row.addView(texts)
        row.addView(StudioUi.tv(this, "⋯", 22f, StudioUi.TEXT, bold = true).apply {
            gravity = Gravity.CENTER
            minimumWidth = dp(48)
            minimumHeight = dp(48)
            isClickable = true
            contentDescription = "خيارات مسودة ${draft.name}"
            setOnClickListener {
                closeList()
                showDraftOptions(draft)
            }
        })
        return row
    }

    private fun openDraft(draft: StudioProject) {
        if (draft.id == deletingDraftId) {
            toast("جارٍ حذف هذه المسودة — انتظر لحظة")
            return
        }
        if (draft.id == project.id) {
            toast("هذه مسودتك الحالية")
            return
        }
        switchToProject(
            draft, forceSave = false, draftId = draft.id
        ) {
            toast("فُتحت مسودة «${draft.name}»")
        }
    }

    private fun showDraftOptions(draft: StudioProject) {
        val options = arrayOf(
            "فتح", "إعادة تسمية", "نسخ المشروع", "حذف المسودة"
        )
        val dialog = AlertDialog.Builder(this)
            .setTitle(draft.name)
            .setItems(options) { _, which ->
                when (which) {
                    0 -> openDraft(draft)
                    1 -> renameDraftDialog(draft)
                    2 -> duplicateDraft(draft)
                    3 -> confirmDeleteDraft(draft)
                }
            }
            .setNegativeButton("رجوع") { _, _ -> showDraftsDialog() }
            .create()
        managedShow(dialog)
    }

    private fun renameDraftDialog(
        draft: StudioProject, returnToDrafts: Boolean = true
    ) {
        val input = EditText(this).apply {
            setText(draft.name)
            setSelection(text.length)
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("اسم المسودة")
            .setView(input)
            .setPositiveButton("حفظ") { _, _ ->
                val name = DraftOps.validName(input.text.toString())
                if (name == null) {
                    toast("اكتب اسماً غير فارغ")
                    return@setPositiveButton
                }
                if (draft.id == project.id) {
                    beginEdit()
                    project.name = name
                    titleView.text = name
                    endEdit()
                    toast("سُمّيت المسودة «$name»")
                } else {
                    lifecycleScope.launch(Dispatchers.IO) {
                        val ok = DraftStore.rename(
                            this@StudioActivity, draft.id, name
                        )
                        withContext(Dispatchers.Main) {
                            toast(
                                if (ok) "سُمّيت المسودة «$name»"
                                else "تعذّرت التسمية — ربما حُذفت المسودة"
                            )
                            showDraftsDialog()
                        }
                    }
                }
            }
            .setNegativeButton("إلغاء") { _, _ ->
                if (returnToDrafts) showDraftsDialog()
            }
            .create()
        managedShow(dialog)
    }

    private fun duplicateDraft(draft: StudioProject) {
        // نسخ الحالية يقرأ من القرص: لقطة أحدث تعديل من الخيط
        // الرئيسي أولاً حتى لا تُنسخ نسخة أقدم من القائمة
        val currentJson = if (draft.id == project.id) {
            DraftStore.toJson(project)
        } else {
            null
        }
        val currentRevision = DraftStore.claimRevision(draft.id)
        lifecycleScope.launch(Dispatchers.IO) {
            if (currentJson != null &&
                !DraftStore.saveJson(
                    this@StudioActivity, draft.id, currentJson,
                    currentRevision
                )
            ) {
                // نسخ نسخة أقدم بصمت يضلّل: أوقف وبلّغ
                withContext(Dispatchers.Main) {
                    toast("تعذّر حفظ أحدث تعديل — لم تُنسخ المسودة")
                    showDraftsDialog()
                }
                return@launch
            }
            val copy = DraftStore.duplicate(this@StudioActivity, draft.id)
            withContext(Dispatchers.Main) {
                toast(
                    if (copy != null) {
                        "نُسخ المشروع إلى «${copy.name}» — النسخة مستقلة تماماً"
                    } else {
                        "تعذّر النسخ — ربما حُذفت المسودة"
                    }
                )
                showDraftsDialog()
            }
        }
    }

    private fun confirmDeleteDraft(draft: StudioProject) {
        val dialog = AlertDialog.Builder(this)
            .setTitle("حذف المسودة؟")
            .setMessage(
                "ستُحذف مسودة «${draft.name}» نهائياً من الجهاز. " +
                    "ملفات الفيديو والصور الأصلية لا تُمس."
            )
            .setPositiveButton("حذف") { _, _ ->
                // تعليم الحالية محذوفة على الرئيسي قبل بدء
                // الحذف (CodeRabbit ج2): onPause أثناءه كان
                // يحفظها من جديد فيُحييها رغم الشاهد إن وصل
                // حفظه بعد اكتمال الحذف بمراجعة أحدث
                val deletingCurrent = draft.id == project.id
                // أي حذف معلق يغلق قائمة المسودات حتى يستقر
                // (ج3)، والحالية تُكتم عن حفظ دورة الحياة
                deletingDraftId = draft.id
                if (deletingCurrent) {
                    deletedProjectId = draft.id
                    saveRunnable?.let { handler.removeCallbacks(it) }
                }
                lifecycleScope.launch(Dispatchers.IO) {
                    var ok = false
                    var remaining = emptyList<StudioProject>()
                    try {
                        ok = DraftStore.delete(
                            this@StudioActivity, draft.id
                        )
                        remaining =
                            DraftStore.list(this@StudioActivity)
                    } catch (e: Exception) {
                        ok = false
                    }
                    withContext(Dispatchers.Main) {
                        if (deletingDraftId == draft.id) {
                            deletingDraftId = null
                        }
                        if (!ok) {
                            // فشل الحذف: المشروع حي، ارفع الكتم
                            // واحفظ ما تراكم أثناء المحاولة
                            if (deletingCurrent &&
                                deletedProjectId == draft.id
                            ) {
                                deletedProjectId = null
                                saveDraftNow()
                            }
                            toast("تعذّر الحذف")
                        } else {
                            toast("حُذفت مسودة «${draft.name}»")
                            if (draft.id == project.id) {
                                // الحالية حُذفت: انتقل لأحدث باقية
                                // أو مشروع فارغ، بلا بعث المحذوفة
                                // بحفظ تلقائي لاحق
                                val next = remaining.firstOrNull()
                                if (next != null) {
                                    project = next
                                    deletedProjectId = null
                                    undoStack.clear(); redoStack.clear()
                                    selectedKind = "none"
                                    selectedId = null
                                    closePanel()
                                    loadProjectIntoUi(0L)
                                } else {
                                    project = StudioProject(
                                        name = "مشروع جديد"
                                    )
                                    deletedProjectId = null
                                    undoStack.clear(); redoStack.clear()
                                    selectedKind = "none"
                                    selectedId = null
                                    closePanel()
                                    loadProjectIntoUi(0L)
                                }
                            }
                        }
                        showDraftsDialog()
                    }
                }
            }
            .setNegativeButton("إلغاء") { _, _ -> showDraftsDialog() }
            .create()
        managedShow(dialog)
    }

    private fun renameProject() {
        if (blockWhileRecording()) return
        if (dialogOpen) return
        renameDraftDialog(project, returnToDrafts = false)
    }

    // ---------- القوالب (2.5) ----------

    private fun showTemplatesDialog() {
        if (blockWhileRecording()) return
        if (dialogOpen) return
        dialogOpen = true
        lifecycleScope.launch(Dispatchers.IO) {
            val personal = TemplateStore.list(this@StudioActivity)
            withContext(Dispatchers.Main) {
                dialogOpen = false
                showTemplatesList(personal)
            }
        }
    }

    private fun showTemplatesList(personal: List<StudioTemplate>) {
        val root = StudioUi.column(this).apply {
            setPadding(dp(16), dp(8), dp(16), dp(4))
        }
        lateinit var dialog: AlertDialog
        root.addView(StudioUi.tv(
            this,
            "القالب يطبّق نسبة إطار وفلتراً وانتقالات وحركة " +
                "ونصوصاً قابلة للتعديل على وسائطك أنت — لا محتوى " +
                "جاهزاً فيه. عدّل النصوص النائبة بعد التطبيق.",
            12f, StudioUi.MUTED
        ))
        val listColumn = StudioUi.column(this)
        listColumn.addView(StudioUi.tv(
            this, "قوالب جاهزة", 14f, StudioUi.TEXT, bold = true
        ).apply { setPadding(0, dp(12), 0, 0) })
        TemplateMath.builtins().forEach { template ->
            listColumn.addView(templateRow(template) { dialog.dismiss() })
        }
        listColumn.addView(StudioUi.tv(
            this, "قوالبك الشخصية", 14f, StudioUi.TEXT, bold = true
        ).apply { setPadding(0, dp(14), 0, 0) })
        if (personal.isEmpty()) {
            listColumn.addView(StudioUi.tv(
                this,
                "لا قوالب شخصية بعد — احفظ أسلوب مشروعك الحالي قالباً.",
                12f, StudioUi.MUTED
            ).apply { setPadding(0, dp(6), 0, 0) })
        }
        personal.forEach { template ->
            listColumn.addView(templateRow(template) { dialog.dismiss() })
        }
        root.addView(android.widget.ScrollView(this).apply {
            addView(listColumn)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(440)
            )
        })
        root.addView(StudioUi.pill(
            this, "حفظ المشروع الحالي كقالب",
            bg = StudioUi.ORANGE, color = Color.WHITE
        ) {
            dialog.dismiss()
            saveCurrentAsTemplateDialog()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
        })
        dialog = AlertDialog.Builder(this)
            .setTitle("القوالب")
            .setView(root)
            .setNegativeButton("إغلاق", null)
            .create()
        managedShow(dialog)
    }

    private fun templateRow(
        template: StudioTemplate, closeList: () -> Unit
    ): View {
        val row = StudioUi.row(this).apply {
            background = StudioUi.rounded(StudioUi.CARD, 14, this@StudioActivity)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
            isClickable = true
            setOnClickListener {
                closeList()
                showTemplateOptions(template)
            }
        }
        val texts = StudioUi.column(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
            )
        }
        texts.addView(StudioUi.tv(
            this, template.name, 15f, StudioUi.TEXT, bold = true
        ))
        if (template.desc.isNotBlank()) {
            texts.addView(StudioUi.tv(
                this, template.desc, 12f, StudioUi.MUTED
            ).apply { setPadding(0, dp(3), 0, 0) })
        }
        row.addView(texts)
        if (template.personal) {
            row.addView(StudioUi.tv(
                this, "حذف", 13f, StudioUi.DANGER, bold = true
            ).apply {
                gravity = Gravity.CENTER
                minimumWidth = dp(48)
                minimumHeight = dp(48)
                isClickable = true
                contentDescription = "حذف قالب ${template.name}"
                setOnClickListener {
                    closeList()
                    confirmDeleteTemplate(template)
                }
            })
        }
        return row
    }

    private fun showTemplateOptions(template: StudioTemplate) {
        val dialog = AlertDialog.Builder(this)
            .setTitle(template.name)
            .setMessage(template.desc)
            .setPositiveButton("مشروع جديد بهذا القالب") { _, _ ->
                val p = StudioProject(name = template.name)
                TemplateMath.applyTo(template, p)
                switchToProject(p, forceSave = true) {
                    toast(
                        "مشروع «${template.name}» جاهز — أضف وسائطك " +
                            "وعدّل النصوص النائبة"
                    )
                }
            }
            .setNeutralButton("تطبيق على المشروع الحالي") { _, _ ->
                confirmApplyTemplateToCurrent(template)
            }
            .setNegativeButton("رجوع") { _, _ -> showTemplatesDialog() }
            .create()
        managedShow(dialog)
    }

    private fun confirmApplyTemplateToCurrent(template: StudioTemplate) {
        val dialog = AlertDialog.Builder(this)
            .setTitle("تطبيق «${template.name}» على الحالي؟")
            .setMessage(
                "سيستبدل نسبة الإطار والفلتر والانتقالات وحركة " +
                    "الكاميرا ونصوص المشروع غير المقفلة بأسلوب " +
                    "القالب. المقاطع والنصوص المقفلة لا تُمس، " +
                    "والتراجع يعيد ما كان."
            )
            .setPositiveButton("تطبيق") { _, _ ->
                beginEdit()
                val result = TemplateMath.applyTo(template, project)
                endEdit()
                loadProjectIntoUi(engine.positionMs)
                toast(
                    "طُبّق القالب: ${result.clipsStyled} مقطع، " +
                        "${result.transitionsSet} انتقال، " +
                        "${result.textsAdded} نص" +
                        if (result.lockedSkipped > 0) {
                            " — وتُرك ${result.lockedSkipped} مقفل كما هو"
                        } else {
                            ""
                        }
                )
            }
            .setNegativeButton("إلغاء") { _, _ -> showTemplatesDialog() }
            .create()
        managedShow(dialog)
    }

    private fun saveCurrentAsTemplateDialog() {
        if (project.clips.isEmpty() && project.textItems.isEmpty()) {
            toast("المشروع فارغ — أضف وسائط أو نصوصاً أولاً ثم احفظ قالبه")
            return
        }
        val input = EditText(this).apply {
            setText("${project.name} — قالب")
            setSelection(text.length)
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("حفظ كقالب شخصي")
            .setMessage(
                "يُحفظ أسلوب المشروع (نسبة/فلتر/انتقال/حركة/" +
                    "نصوص/نمط ترجمة) لا وسائطه، لتطبيقه على " +
                    "مشروع جديد لاحقاً."
            )
            .setView(input)
            .setPositiveButton("حفظ القالب") { _, _ ->
                val name = DraftOps.validName(input.text.toString())
                if (name == null) {
                    toast("اكتب اسماً غير فارغ")
                    return@setPositiveButton
                }
                val template = TemplateMath.capture(
                    project, name, System.currentTimeMillis()
                )
                lifecycleScope.launch(Dispatchers.IO) {
                    val ok = TemplateStore.save(
                        this@StudioActivity, template
                    )
                    withContext(Dispatchers.Main) {
                        toast(
                            if (ok) {
                                "حُفظ قالبك «$name» — تجده في القوالب"
                            } else {
                                "تعذّر حفظ القالب"
                            }
                        )
                        showTemplatesDialog()
                    }
                }
            }
            .setNegativeButton("إلغاء") { _, _ -> showTemplatesDialog() }
            .create()
        managedShow(dialog)
    }

    private fun confirmDeleteTemplate(template: StudioTemplate) {
        val dialog = AlertDialog.Builder(this)
            .setTitle("حذف القالب؟")
            .setMessage(
                "سيُحذف قالبك «${template.name}» نهائياً. " +
                    "المشاريع التي طُبّق عليها لا تتأثر."
            )
            .setPositiveButton("حذف") { _, _ ->
                lifecycleScope.launch(Dispatchers.IO) {
                    val ok = TemplateStore.delete(
                        this@StudioActivity, template.id
                    )
                    withContext(Dispatchers.Main) {
                        toast(
                            if (ok) "حُذف قالب «${template.name}»"
                            else "تعذّر حذف القالب"
                        )
                        showTemplatesDialog()
                    }
                }
            }
            .setNegativeButton("إلغاء") { _, _ -> showTemplatesDialog() }
            .create()
        managedShow(dialog)
    }

    // ---------- التصدير (2.0) ----------
    private fun startExport() {
        if (blockWhileRecording()) return
        if (project.clips.isEmpty()) {
            toast("أضف فيديو أو صورة أولاً")
            return
        }
        if (activeExporter != null || exportRunning) {
            toast("جارٍ تصدير أو إلغاؤه — انتظر لحظة")
            return
        }
        if (dialogOpen) return
        dialogOpen = true
        engine.pause()
        saveDraftNow()
        var dialog: AlertDialog? = null
        val panel = ExportPanel(
            this, project, ExportPanel.loadPrefs(this),
            object : ExportPanel.Host {
                override fun onExport(settings: ExportSettings) {
                    dialog?.dismiss()
                    runExport(settings)
                }

                override fun currentPositionMs(): Long = engine.positionMs

                override fun coverThumb(
                    coverMs: Long,
                    callback: (android.graphics.Bitmap?) -> Unit
                ) {
                    val snapshot = project
                    lifecycleScope.launch(Dispatchers.IO) {
                        val bitmap = try {
                            coverThumbBitmap(snapshot, coverMs)
                        } catch (e: Exception) {
                            null
                        }
                        withContext(Dispatchers.Main) { callback(bitmap) }
                    }
                }
            }
        )
        dialog = AlertDialog.Builder(this)
            .setTitle("تصدير")
            .setView(panel.view())
            .setNegativeButton("إغلاق", null)
            .create()
        dialog.setOnDismissListener { dialogOpen = false }
        dialog.show()
    }

    /** مصغرة غلاف تقريبية من المقطع الرئيسي عند زمن المشروع. */
    private fun coverThumbBitmap(
        snapshot: StudioProject, coverMs: Long
    ): android.graphics.Bitmap? {
        val (index, offset) = snapshot.locateMain(coverMs) ?: return null
        val clip = snapshot.clips.getOrNull(index) ?: return null
        val uri = Uri.parse(clip.uri)
        val raw = if (clip.isImage) {
            MediaProbe.imageBitmapSampled(this, uri, 480)
        } else {
            MediaProbe.frameAt(
                this, uri, ClipMath.sourceTimeAt(clip, offset)
            )
        }
        // مؤطرة بنسبة المشروع وإطار المقطع كالغلاف الفعلي (2.1)
        return raw?.let { FramePreview.render(it, snapshot, clip) }
    }

    private fun runExport(settings: ExportSettings) {
        // إلغاء الحوار يغلقه فوراً بينما الإلغاء يعمل خلفياً:
        // تصدير ثانٍ متزامن كان يتصادم ملفاته ومرجعه مع الأول
        if (activeExporter != null || exportRunning) {
            toast("جارٍ تصدير أو إلغاؤه — انتظر لحظة")
            return
        }
        engine.pause()
        if (settings.coverEnabled) {
            project.coverMs = ExportMath.clampCoverMs(
                project, settings.coverMs
            )
        }
        saveDraftNow()
        val exporter = ExportEngine(applicationContext)
        activeExporter = exporter
        exportRunning = true
        val progressBar = ProgressBar(
            this, null, android.R.attr.progressBarStyleHorizontal
        ).apply {
            max = 100
            progress = 0
            isIndeterminate = true
        }
        val status = StudioUi.tv(
            this, "جارٍ تجهيز التصدير…", 14f, StudioUi.TEXT
        )
        val estimate = ExportMath.estimateBytes(project, settings)
        val container = StudioUi.column(this).apply {
            setPadding(dp(20), dp(12), dp(20), dp(4))
            addView(status)
            addView(progressBar)
            addView(
                StudioUi.tv(
                    this@StudioActivity,
                    "ابقَ في الاستديو حتى ينتهي: مغادرته أو " +
                        "إعادة إنشاء النشاط تلغي التصدير، " +
                        "ولإيقافه استخدم زر «إلغاء التصدير». " +
                        "الحجم التقديري نحو ${ExportMath.formatBytes(estimate)}. " +
                        "كل أدوات الاستديو تخرج كما في المعاينة: مقاطع " +
                        "بقصها وسرعتها وفلاترها وانتقالاتها، تراكب ونص " +
                        "بحركتهما، وصوت مخلوط 44.1kHz ستيريو.",
                    12f, StudioUi.MUTED
                ).apply { setPadding(0, dp(8), 0, 0) }
            )
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle(
                if (settings.mode == "audio") "تصدير الصوت"
                else "تصدير الفيديو"
            )
            .setView(container)
            .setNegativeButton("إلغاء التصدير") { _, _ -> exporter.cancel() }
            .setCancelable(false)
            .create()
        dialog.show()
        val snapshot = DraftStore.fromJson(DraftStore.toJson(project))
            ?: project
        // ATOMIC (CodeRabbit ج2): إلغاء دورة الحياة قبل بدء
        // الجسم كان يمنع finally من تصفير exportRunning فيعلق
        // حارس التصدير للأبد؛ الآن الجسم يبدأ حتماً وينظّف
        lifecycleScope.launch(Dispatchers.IO, CoroutineStart.ATOMIC) {
            try {
                val result = try {
                    exporter.export(snapshot, settings) { pct, eta ->
                    handler.post {
                        if (pct < 0) {
                            progressBar.isIndeterminate = true
                            status.text = "جارٍ تجهيز التصدير…"
                        } else {
                            progressBar.isIndeterminate = false
                            progressBar.progress = pct
                            status.text = if (eta > 0L) {
                                "جارٍ التصدير… $pct% • متبقٍّ نحو " +
                                    ExportMath.formatClock(eta * 1000L)
                            } else {
                                "جارٍ التصدير… $pct%"
                            }
                        }
                    }
                    }
                } finally {
                    // يُمسح هنا لا على الرئيسي: تدمير النشاط يلغي
                    // withContext فيبقى الحارس عالقاً للأبد
                    exportRunning = false
                }
                withContext(Dispatchers.Main) {
                    if (activeExporter === exporter) activeExporter = null
                    exportRunning = false
                    dialog.dismiss()
                    if (!isFinishing && !isDestroyed) {
                        showExportDone(result, settings)
                    }
                }
            } catch (e: ExportEngine.ExportCancelled) {
                withContext(Dispatchers.Main) {
                    if (activeExporter === exporter) activeExporter = null
                    exportRunning = false
                    dialog.dismiss()
                    if (!isFinishing && !isDestroyed) {
                        toast("أُلغي التصدير — لم يبقَ ملف ناقص")
                    }
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    if (activeExporter === exporter) activeExporter = null
                    exportRunning = false
                    dialog.dismiss()
                    if (isFinishing || isDestroyed) return@withContext
                    AlertDialog.Builder(this@StudioActivity)
                        .setTitle("تعذّر التصدير")
                        .setMessage(e.message ?: "خطأ غير معروف")
                        .setPositiveButton("حسناً", null)
                        .show()
                }
            }
        }
    }

    private fun showExportDone(
        result: ExportEngine.Result, settings: ExportSettings
    ) {
        val folder = result.savedWhere
        val message = StringBuilder()
        message.append(
            "حُفظ «${result.displayName}» في $folder " +
                "(${ExportMath.formatBytes(result.sizeBytes)})."
        )
        if (result.coverUri != null) {
            message.append(
                "\nصورة الغلاف محفوظة في ${result.coverWhere ?: "Pictures/Laqta"}"
            )
            if (result.coverEmbedded) {
                message.append(" ومضمّنة داخل ملف الفيديو")
            }
            message.append(".")
        }
        result.warning?.let { message.append("\n$it") }
        val builder = AlertDialog.Builder(this)
            .setTitle("تم التصدير ✓")
            .setMessage(message.toString())
            .setPositiveButton("مشاركة") { _, _ ->
                shareUri(result.uri, result.mimeType, "مشاركة الناتج")
            }
            .setNeutralButton("فتح") { _, _ ->
                openUri(result.uri, result.mimeType)
            }
            .setNegativeButton("إغلاق", null)
        builder.show()
    }

    private fun shareUri(uri: Uri, mimeType: String, title: String) {
        val share = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        try {
            startActivity(Intent.createChooser(share, title))
        } catch (e: Exception) {
            toast("تعذّرت المشاركة — الملف محفوظ في المعرض")
        }
    }

    private fun openUri(uri: Uri, mimeType: String) {
        val open = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mimeType)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        try {
            startActivity(open)
        } catch (e: Exception) {
            toast("لا تطبيق لفتح هذا الملف — الملف محفوظ في المعرض")
        }
    }

    // ---------- مستمع الخط الزمني ----------
    private val timelineListener = object : TimelineView.Listener {
        override fun onSeek(ms: Long) {
            previewUntilMs = 0L
            // كل حركة إصبع كانت بحثاً قسرياً كاملاً (إعادة ضبط
            // مشغلات ومزامنة أصوات) فتقطّع الصوت والشريط (2.9):
            // الشريط يتحرك بصرياً فوراً والبحث يُخنق 80ms مع
            // بحث أخير مضمون عند الإفلات في onDragEnd
            val now = System.currentTimeMillis()
            pendingSeekMs = ms
            if (now - lastSeekAt >= 80L) {
                lastSeekAt = now
                pendingSeekMs = -1L
                // بحث فوري بلا إلغاء معلّق scrub نفسه؛
                // الإلغاء عند بحث مباشر خارج السحب
                engine.seekTo(ms)
            } else if (!seekFlushScheduled) {
                seekFlushScheduled = true
                handler.postDelayed(
                    seekFlushRunnable, 80L - (now - lastSeekAt)
                )
            }
        }

        override fun onScrubStart() {
            // ساعة المشروع تقف أثناء السحب (7.2.3)
            engine.beginScrub()
        }

        override fun onScrubEnd() {
            // بحث أخير فوري دقيق عند الإفلات واستئناف إن
            // كان يعمل؛ المعلّق المخنوق يُلغى ولا يصل بعده
            val target = pendingSeekMs
            pendingSeekMs = -1L
            seekFlushScheduled = false
            handler.removeCallbacks(seekFlushRunnable)
            lastSeekAt = System.currentTimeMillis()
            engine.endScrub(if (target >= 0L) target else null)
        }

        override fun onSelect(kind: String, id: String?) {
            select(kind, id)
        }

        override fun onDragStart() {
            beginEdit()
        }

        override fun onAudioMove(id: String, newStartMs: Long) {
            val clip = project.audioById(id) ?: return
            clip.startMs = newStartMs
            changed()
        }

        override fun onAudioTrim(id: String, newStartMs: Long, newEndMs: Long) {
            val before = project.audioById(id)
            val oldStart = before?.startMs
            ProjectOps.trimAudio(project, id, newStartMs, newEndMs)
            changed()
            project.audioById(id)?.let { clip ->
                scheduleTrimSeek(
                    if (clip.startMs != oldStart) clip.startMs
                    else maxOf(clip.startMs, clip.endMs - 1L)
                )
            }
        }

        override fun onKeyframeMove(id: String, index: Int, offsetMs: Long, volume: Float) {
            val clip = project.audioById(id) ?: return
            val kf = clip.keyframes.getOrNull(index) ?: return
            kf.offsetMs = offsetMs
            kf.volume = volume
            clip.keyframes.sortBy { it.offsetMs }
            changed()
        }

        override fun onTextMove(id: String, newStartMs: Long) {
            TextOps.moveText(project, id, newStartMs)
            changed()
        }

        override fun onTextTrim(id: String, newStartMs: Long, newEndMs: Long) {
            val oldStart = project.textById(id)?.startMs
            TextOps.trimText(project, id, newStartMs, newEndMs)
            changed()
            project.textById(id)?.let { item ->
                scheduleTrimSeek(
                    if (item.startMs != oldStart) item.startMs
                    else maxOf(item.startMs, item.endMs - 1L)
                )
            }
        }

        override fun onTextKeyframeMove(id: String, index: Int, offsetMs: Long) {
            val item = project.textById(id) ?: return
            val kf = item.keyframes.getOrNull(index) ?: return
            kf.offsetMs = offsetMs
            item.keyframes.sortBy { it.offsetMs }
            changed()
        }

        override fun onOverlayMove(id: String, newStartMs: Long) {
            OverlayOps.moveOverlay(project, id, newStartMs)
            changedOverlay()
        }

        override fun onOverlayTrim(id: String, newStartMs: Long, newEndMs: Long) {
            val oldStart = project.overlayById(id)?.startMs
            OverlayOps.trimOverlay(project, id, newStartMs, newEndMs)
            changedOverlay()
            project.overlayById(id)?.let { item ->
                scheduleTrimSeek(
                    if (item.startMs != oldStart) item.startMs
                    else maxOf(item.startMs, item.endMs - 1L)
                )
            }
        }

        override fun onOverlayKeyframeMove(id: String, index: Int, offsetMs: Long) {
            val item = project.overlayById(id) ?: return
            val kf = item.keyframes.getOrNull(index) ?: return
            kf.offsetMs = offsetMs
            item.keyframes.sortBy { it.offsetMs }
            changedOverlay()
        }

        override fun onSubtitleMove(id: String, newStartMs: Long) {
            val cue = project.subtitleById(id) ?: return
            SubtitleMath.moveCue(cue, newStartMs)
            changed()
        }

        override fun onSubtitleTrim(
            id: String, newStartMs: Long, newEndMs: Long
        ) {
            val cue = project.subtitleById(id) ?: return
            val oldStart = cue.startMs
            SubtitleMath.trimCue(cue, newStartMs, newEndMs)
            changed()
            scheduleTrimSeek(
                if (cue.startMs != oldStart) cue.startMs
                else maxOf(cue.startMs, cue.endMs - 1L)
            )
        }

        override fun onClipTrim(id: String, leftEdge: Boolean, newDurationMs: Long) {
            engine.pause()
            if (ClipOps.trimToDuration(project, id, leftEdge, newDurationMs)) {
                clipDragDirty = true
                changedClips(reload = false, resyncPreview = false)
                // إطار حافة القص أثناء السحب (7.2.3)
                val index = project.clips.indexOfFirst { it.id == id }
                val clip = project.clips.getOrNull(index)
                if (clip != null) {
                    val start = project.clipStartMs(index)
                    scheduleTrimSeek(
                        if (leftEdge) start
                        else maxOf(start, start + clip.durationMs - 1L)
                    )
                }
            }
        }

        override fun onClipKeyframeMove(
            id: String, index: Int, offsetMs: Long
        ) {
            val clip = project.clipById(id) ?: return
            val kf = clip.motion?.keyframes?.getOrNull(index) ?: return
            kf.offsetMs = offsetMs
            clip.motion?.keyframes?.sortBy { it.offsetMs }
            changedMotion()
        }

        override fun onClipMove(id: String, toIndex: Int) {
            if (ClipOps.moveClip(project, id, toIndex)) {
                clipDragDirty = true
                changedClips(reload = false, resyncPreview = false)
            }
        }

        override fun onDragEnd() {
            // بحث أخير فوري عند إفلات السحب (2.9)
            val target = pendingSeekMs
            if (target >= 0L) {
                pendingSeekMs = -1L
                seekFlushScheduled = false
                handler.removeCallbacks(seekFlushRunnable)
                lastSeekAt = System.currentTimeMillis()
                engine.seekTo(target)
            }
            // وحافة القص الأخيرة فوراً بلا انتظار الخنق
            val trimTarget = pendingTrimSeekMs
            if (trimTarget >= 0L) {
                pendingTrimSeekMs = -1L
                trimSeekScheduled = false
                handler.removeCallbacks(trimSeekRunnable)
                lastTrimSeekAt = System.currentTimeMillis()
                engine.seekTo(trimTarget)
            }
            endEdit()
            if (clipDragDirty) {
                clipDragDirty = false
                // إعادة تحميل المعاينة مرة واحدة بعد قص/ترتيب بالسحب
                changedClips(reload = true, resyncPreview = false)
                refreshContextualBar()
                refreshClipPanel()
            }
            if (panelMode == "audio") {
                project.audioById(selectedId)?.let { showAudioPanel(it) }
            }
            if (panelMode == "text") {
                textPanel.refreshKeyframes()
                textPanel.syncPoseSliders()
            }
            if (panelMode == "overlay") {
                overlayPanel.refreshKeyframes()
                overlayPanel.syncPoseSliders()
            }
            if (panelMode == "subtitle") {
                showSubtitlePanel(project.subtitleById(selectedId))
            }
            if (panelMode == "motion") refreshMotionPanel()
            if (panelMode == "enhance") refreshEnhancePanel()
            refreshTransitionPanel()
        }

        override fun onLayoutRows(
            overlayHdp: Int, textHdp: Int, audioHdp: Int,
            mainHdp: Int
        ) {
            val key = ((overlayHdp * 512 + textHdp) * 512 +
                audioHdp) * 512 + mainHdp
            if (::gutter.isInitialized && key != lastGutterRows) {
                lastGutterRows = key
                handler.post {
                    rebuildGutter(
                        overlayHdp, textHdp, audioHdp, mainHdp
                    )
                }
            }
        }
    }

    // ---------- دورة الحياة ----------
    override fun onPause() {
        super.onPause()
        if (::engine.isInitialized) engine.pause()
        // تسجيل جارٍ والنشاط يغادر الواجهة: إلغاء آمن بدل
        // ميكروفون يعمل في الخلفية بلا واجهة
        if (::voiceRecordPanel.isInitialized &&
            voiceRecordPanel.isActive
        ) {
            voiceRecordPanel.cancel()
        }
        // مغادرة الواجهة أثناء انتظار تبديل: ألغِ الانتظار
        // واحفظ أحدث لقطة بلا حظر، فلا تضيع تعديلات الانتظار
        // إن أُعيد إنشاء النشاط قبل اكتمال الحفظ الأخير (ج4)
        if (switchSaveInFlight) cancelSwitchState()
        saveDraftNow()
    }

    override fun onDestroy() {
        if (::voiceRecordPanel.isInitialized) {
            voiceRecordPanel.releaseSilently()
        }
        // تصدير جارٍ يُلغى عند أي تدمير بما فيه إعادة
        // الإنشاء (CodeRabbit ج2): تركه يعمل بعد التدوير كان
        // يتركه بلا مالك — لا واجهة تلغيه ولا نتيجة تُعرض،
        // وحارس exportRunning وحده لا يكفي مالكاً
        activeExporter?.cancel()
        activeExporter = null
        // حفظ مؤجل/حلقة إطارات بعد الإغلاق: الأول كان يطلق
        // على موزّع مغلق، والثانية تدور على نشاط ميت
        saveRunnable?.let { handler.removeCallbacks(it) }
        handler.removeCallbacks(transitionFrameRunnable)
        transitionFrameLoopRunning = false
        if (::engine.isInitialized) engine.release()
        saveDispatcher.close()
        super.onDestroy()
    }
}
