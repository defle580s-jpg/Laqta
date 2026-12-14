package com.tharunbirla.librecuts.studio

import android.content.Context
import android.graphics.Color
import android.media.MediaRecorder
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import com.tharunbirla.librecuts.R
import java.io.File
import kotlin.math.sqrt

/**
 * لوحة تسجيل التعليق الصوتي (2.2): عدّ تنازلي 3-2-1،
 * تسجيل من الميكروفون عند رأس التشغيل (مع تشغيل الفيديو
 * اختيارياً أثناء التسجيل)، مستوى إدخال حي، وإيقاف/إلغاء
 * واضحان. لوحة لا حوار حتى تبقى المعاينة ظاهرة، ورجوع
 * النظام يلغي التسجيل عبر المضيف. الحفظ في «خاصتك»
 * وإدراج كتلة التعليق عند المضيف.
 */
class VoiceRecordPanel(
    private val context: Context,
    private val callbacks: Callbacks
) {
    interface Callbacks {
        fun onStartPlayback(atMs: Long)
        fun onStopPlayback()
        fun onRecorded(file: File, durationMs: Long, atMs: Long)
        fun onCancelled()
        fun toast(message: String)
    }

    private fun dp(v: Int) = StudioUi.dp(context, v)
    private val handler = Handler(Looper.getMainLooper())

    private var recorder: MediaRecorder? = null
    private var outFile: File? = null
    private var startedAt = 0L
    private var atMs = 0L
    private var playWhileRecording = true
    private var playbackStarted = false
    private var state = "idle" // idle | countdown | recording | done

    private lateinit var statusView: android.widget.TextView
    private lateinit var timerView: android.widget.TextView
    private lateinit var levelBar: ProgressBar
    private lateinit var levelLabel: android.widget.TextView
    private lateinit var actionRow: LinearLayout
    private var toggleView: android.widget.TextView? = null

    val isActive: Boolean get() = state == "countdown" || state == "recording"

    fun view(atMs: Long, replaceName: String?): View {
        // إعادة فتح اللوحة أثناء عدّ/تسجيل سابق كانت تترك
        // الميكروفون يعمل بلا واجهة وملفاً مؤقتاً يتيماً
        if (isActive || recorder != null) releaseSilently()
        handler.removeCallbacksAndMessages(null)
        playbackStarted = false
        this.atMs = atMs
        state = "idle"
        val column = StudioUi.column(context).apply {
            setPadding(dp(14), dp(8), dp(14), dp(16))
            gravity = Gravity.CENTER_HORIZONTAL
        }
        val scroll = ScrollView(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(270)
            )
            addView(column)
        }
        val headerRow = StudioUi.row(context)
        val texts = StudioUi.column(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
            )
        }
        texts.addView(
            StudioUi.tv(
                context,
                if (replaceName != null) "إعادة تسجيل التعليق"
                else "تعليق صوتي",
                16f, StudioUi.TEXT, bold = true
            )
        )
        texts.addView(
            StudioUi.tv(
                context,
                "يبدأ عند ${AudioMath.formatTime(atMs)} على الخط الزمني" +
                    if (replaceName != null) {
                        " ويستبدل «$replaceName» مع الحفاظ على مستواه وتلاشيه"
                    } else "",
                12f, StudioUi.MUTED
            )
        )
        headerRow.addView(texts)
        headerRow.addView(
            StudioUi.iconButton(
                context, R.drawable.ic_close_24,
                "إلغاء التسجيل والعودة للتحرير", 48
            ) { cancel() }
        )

        timerView = StudioUi.tv(
            context, "0:00.0", 34f, StudioUi.ORANGE, bold = true
        ).apply {
            gravity = Gravity.CENTER
            textDirection = View.TEXT_DIRECTION_LTR
            setPadding(0, dp(6), 0, dp(2))
        }
        column.addView(timerView)
        statusView = StudioUi.tv(
            context,
            "اضغط بدء التسجيل — عدّ تنازلي ثم يبدأ الميكروفون",
            14f, StudioUi.MUTED
        ).apply { gravity = Gravity.CENTER }
        column.addView(statusView)

        levelLabel = StudioUi.tv(
            context, "مستوى الميكروفون", 12f, StudioUi.MUTED
        ).apply { setPadding(dp(4), dp(14), dp(4), dp(4)) }
        column.addView(levelLabel)
        levelBar = ProgressBar(
            context, null, android.R.attr.progressBarStyleHorizontal
        ).apply {
            max = 100
            progress = 0
            progressTintList =
                android.content.res.ColorStateList.valueOf(StudioUi.GREEN)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(14)
            )
        }
        column.addView(levelBar)
        column.addView(
            StudioUi.tv(
                context,
                "تكلّم وقارن المستوى: الأخضر المتحرك يعني أن الصوت يصل. " +
                    "سماعات الرأس تمنع تسرّب صوت الفيديو إلى التسجيل.",
                12f, StudioUi.MUTED
            ).apply { setPadding(dp(4), dp(6), dp(4), dp(10)) }
        )

        val toggleRow = StudioUi.row(context).apply {
            gravity = Gravity.CENTER
        }
        val toggle = StudioUi.pill(
            context,
            if (playWhileRecording) {
                "تشغيل الفيديو أثناء التسجيل ✓"
            } else "تشغيل الفيديو أثناء التسجيل"
        ) { }
        toggle.setOnClickListener {
            if (state == "idle") {
                playWhileRecording = !playWhileRecording
                toggle.text = if (playWhileRecording) {
                    "تشغيل الفيديو أثناء التسجيل ✓"
                } else "تشغيل الفيديو أثناء التسجيل"
            }
        }
        toggleView = toggle
        toggleRow.addView(toggle)
        column.addView(toggleRow)

        actionRow = StudioUi.row(context).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(14), 0, 0)
        }
        column.addView(actionRow)
        rebuildActions()
        return StudioUi.panelRoot(context, headerRow, scroll, 270)
    }

    private fun rebuildActions() {
        if (!::actionRow.isInitialized) return
        // مفتاح التشغيل أثناء التسجيل لا يفعل شيئاً: يُبهت
        // بدل أن يبدو زراً ميتاً بلا تفسير
        toggleView?.alpha = if (state == "idle") 1f else 0.4f
        actionRow.removeAllViews()
        when (state) {
            "idle" -> {
                actionRow.addView(
                    StudioUi.pill(
                        context, "🎙 بدء التسجيل",
                        bg = StudioUi.ORANGE, color = Color.WHITE
                    ) { startCountdown() }
                )
                actionRow.addView(
                    StudioUi.pill(context, "إلغاء") { cancel() }
                )
            }
            "countdown" -> {
                actionRow.addView(
                    StudioUi.pill(context, "إلغاء العدّ") { cancel() }
                )
            }
            "recording" -> {
                actionRow.addView(
                    StudioUi.pill(
                        context, "⏹ إيقاف وإضافة",
                        bg = StudioUi.ORANGE, color = Color.WHITE
                    ) { stopAndDeliver() }
                )
                actionRow.addView(
                    StudioUi.pill(context, "إلغاء وحذف") { cancel() }
                )
            }
        }
    }

    private fun startCountdown() {
        if (state != "idle") return
        state = "countdown"
        rebuildActions()
        var remaining = 3
        statusView.text = "استعد… $remaining"
        timerView.text = remaining.toString()
        val step = object : Runnable {
            override fun run() {
                if (state != "countdown") return
                remaining--
                if (remaining > 0) {
                    statusView.text = "استعد… $remaining"
                    timerView.text = remaining.toString()
                    handler.postDelayed(this, 750L)
                } else {
                    beginRecording()
                }
            }
        }
        handler.postDelayed(step, 750L)
    }

    private fun beginRecording() {
        val file = File(
            context.cacheDir, "voice_${System.nanoTime()}.m4a"
        )
        outFile = file
        var rec: MediaRecorder? = null
        try {
            @Suppress("DEPRECATION")
            rec = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                MediaRecorder(context)
            } else {
                MediaRecorder()
            }
            rec!!.apply {
                setAudioSource(MediaRecorder.AudioSource.MIC)
                setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                setAudioSamplingRate(44100)
                setAudioEncodingBitRate(192000)
                setAudioChannels(1)
                setOutputFile(file.absolutePath)
                prepare()
                start()
            }
            recorder = rec
        } catch (e: Exception) {
            // مسجّل فشل بدؤه بعد prepare يُحرّر ولا يُترك ممسكاً
            // بالميكروفون/الملف حتى قتل العملية
            try { rec?.release() } catch (e2: Exception) { }
            recorder = null
            outFile = null
            file.delete()
            state = "idle"
            statusView.text = "تعذّر بدء التسجيل — تحقق من إذن الميكروفون"
            timerView.text = "0:00.0"
            rebuildActions()
            callbacks.toast("تعذّر بدء التسجيل من الميكروفون")
            return
        }
        state = "recording"
        startedAt = System.currentTimeMillis()
        statusView.text = "جارٍ التسجيل… تكلّم الآن"
        rebuildActions()
        if (playWhileRecording) {
            playbackStarted = true
            callbacks.onStartPlayback(atMs)
        }
        handler.post(tickRunnable)
    }

    private val tickRunnable = object : Runnable {
        override fun run() {
            if (state != "recording") return
            val elapsed = System.currentTimeMillis() - startedAt
            timerView.text = AudioMath.formatTime(elapsed)
            val amp = try {
                recorder?.maxAmplitude ?: 0
            } catch (e: Exception) {
                0
            }
            val level = (sqrt(amp / 32767.0) * 100).toInt()
                .coerceIn(0, 100)
            levelBar.progress = level
            levelBar.progressTintList =
                android.content.res.ColorStateList.valueOf(
                    if (level > 92) StudioUi.DANGER else StudioUi.GREEN
                )
            levelLabel.text = when {
                level > 92 -> "مستوى الميكروفون — عالٍ جداً، ابتعد قليلاً"
                level > 8 -> "مستوى الميكروفون — الصوت يصل ✓"
                else -> "مستوى الميكروفون — لا صوت بعد"
            }
            if (elapsed >= MAX_RECORD_MS) {
                callbacks.toast("وصل التسجيل للحد الأقصى وأُوقف")
                stopAndDeliver()
                return
            }
            handler.postDelayed(this, 100L)
        }
    }

    private var lastStopFailed = false

    private fun stopRecorder(deleteFile: Boolean): Pair<File?, Long> {
        val duration = if (startedAt > 0L) {
            System.currentTimeMillis() - startedAt
        } else 0L
        startedAt = 0L
        // stop() يرمي عندما لا بيانات صالحة وصلت: تجاهله كان
        // يسلّم ملفاً تالفاً كأنه تعليق ناجح
        lastStopFailed = false
        try {
            recorder?.stop()
        } catch (e: Exception) {
            lastStopFailed = recorder != null
        }
        recorder?.release()
        recorder = null
        val file = outFile
        outFile = null
        if (deleteFile) file?.delete()
        return file to duration
    }

    private fun stopAndDeliver() {
        if (state != "recording") return
        state = "done"
        handler.removeCallbacks(tickRunnable)
        if (playbackStarted) {
            playbackStarted = false
            callbacks.onStopPlayback()
        }
        val (file, duration) = stopRecorder(deleteFile = false)
        if (file == null || duration < 400L || lastStopFailed ||
            !file.isFile || file.length() == 0L
        ) {
            file?.delete()
            callbacks.toast(
                if (lastStopFailed) {
                    "تعذّر إنهاء التسجيل — لم يُضف، حاول مجدداً"
                } else "التسجيل قصير جداً — لم يُضف"
            )
            callbacks.onCancelled()
            return
        }
        callbacks.onRecorded(file, duration, atMs)
    }

    /** إلغاء من أي حالة: إيقاف الميكروفون وحذف الملف المؤقت. */
    fun cancel() {
        if (state == "done") return
        state = "done"
        handler.removeCallbacksAndMessages(null)
        // إلغاء العدّ قبل بدء التشغيل لا يوقف تشغيلاً لم يبدأ
        if (playbackStarted) {
            playbackStarted = false
            callbacks.onStopPlayback()
        }
        stopRecorder(deleteFile = true)
        callbacks.onCancelled()
    }

    /** إيقاف صامت عند إغلاق النشاط/إيقافه بلا أي ردّ نداء. */
    fun releaseSilently() {
        playbackStarted = false
        state = "done"
        handler.removeCallbacksAndMessages(null)
        stopRecorder(deleteFile = true)
    }

    companion object {
        private const val MAX_RECORD_MS = 15L * 60L * 1000L
    }
}
