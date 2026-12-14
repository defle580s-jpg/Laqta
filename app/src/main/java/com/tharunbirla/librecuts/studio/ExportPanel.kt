package com.tharunbirla.librecuts.studio

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * لوحة تصدير 2.0: نوع (فيديو/صوت فقط)، دقة ومعدل إطارات بسقف
 * المصدر المعلن، جودة جاهزة أو يدوية CRF/معدل بت، صيغة صوت
 * ومعدله، اسم ملف، غلاف بإطار مختار ومعاينة، وحجم تقديري قبل
 * البدء. آخر إعدادات محفوظة (بلا اسم الملف وزمن الغلاف).
 */
class ExportPanel(
    private val context: Context,
    private val project: StudioProject,
    initial: ExportSettings,
    private val host: Host
) {
    interface Host {
        fun onExport(settings: ExportSettings)
        fun currentPositionMs(): Long
        /** صورة مصغرة لإطار المشروع عند [coverMs] (تقريبية: بلا نص/تراكب). */
        fun coverThumb(coverMs: Long, callback: (Bitmap?) -> Unit)
    }

    private val settings = initial.normalized().apply {
        coverMs = ExportMath.clampCoverMs(
            project, if (coverMs > 0L) coverMs else project.coverMs
        )
    }
    private lateinit var content: LinearLayout
    private var summaryView: TextView? = null
    private var coverImage: ImageView? = null
    private var coverGen = 0

    private fun dp(v: Int) = StudioUi.dp(context, v)

    fun view(): View {
        content = StudioUi.column(context).apply {
            setPadding(dp(18), dp(6), dp(18), dp(14))
        }
        rebuild()
        return ScrollView(context).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            addView(content)
        }
    }

    private fun rebuild() {
        content.removeAllViews()
        summaryView = null
        coverImage = null
        val s = settings

        content.addView(section("نوع التصدير"))
        content.addView(chipRow(listOf(
            chip("فيديو", s.mode == "video") { s.mode = "video"; rebuild() },
            chip("صوت فقط", s.mode == "audio") { s.mode = "audio"; rebuild() }
        )))

        if (s.mode == "video") {
            content.addView(section("الدقة (الضلع القصير، بنسبة المشروع)"))
            content.addView(chipRow(
                listOf(
                    "original" to "أصلية", "2160" to "4K ‏2160",
                    "1080" to "1080", "720" to "720", "480" to "480"
                ).map { (id, label) ->
                    chip(label, s.resolution == id) {
                        s.resolution = id; rebuild()
                    }
                }
            ))
            content.addView(section("معدل الإطارات"))
            content.addView(chipRow(
                ExportSettings.FPS_CHOICES.map { fps ->
                    chip(
                        if (fps == 0) "أصلي" else fps.toString(),
                        s.fpsChoice == fps
                    ) { s.fpsChoice = fps; rebuild() }
                }
            ))
            content.addView(section("الجودة"))
            content.addView(chipRow(listOf(
                chip("عالية", s.quality == "high") {
                    s.quality = "high"; rebuild()
                },
                chip("متوسطة", s.quality == "medium") {
                    s.quality = "medium"; rebuild()
                },
                chip("منخفضة", s.quality == "low") {
                    s.quality = "low"; rebuild()
                },
                chip("يدوية", s.quality == "manual") {
                    s.quality = "manual"; rebuild()
                }
            )))
            if (s.quality == "manual") {
                content.addView(chipRow(listOf(
                    chip("CRF", !s.manualUseBitrate) {
                        s.manualUseBitrate = false; rebuild()
                    },
                    chip("معدل بت", s.manualUseBitrate) {
                        s.manualUseBitrate = true; rebuild()
                    }
                )))
                if (s.manualUseBitrate) {
                    // منزلق لوغاريتمي تقريبي: 0..100 ← 500..40000 kbps
                    val pos = bitrateToPos(s.videoBitrateKbps)
                    content.addView(StudioUi.sliderRow(
                        context, "معدل بت الفيديو", 100, pos,
                        { "${posToBitrate(it)} kbps" },
                        {}, { p ->
                            s.videoBitrateKbps = posToBitrate(p)
                            refreshSummary()
                        }, {}
                    ).root)
                    content.addView(note(
                        "معدل ثابت تقريباً: الحجم التقديري دقيق، " +
                            "والجودة تتغير مع حركة المشهد."
                    ))
                } else {
                    content.addView(StudioUi.sliderRow(
                        context, "CRF (أقل = جودة أعلى وحجم أكبر)",
                        23, s.crf - 12,
                        { (it + 12).toString() },
                        {}, { p -> s.crf = p + 12; refreshSummary() }, {}
                    ).root)
                    content.addView(note(
                        "CRF جودة ثابتة: الحجم التقديري تقريبي " +
                            "ويتأثر بمحتوى المشهد وحركته."
                    ))
                }
            }
        } else {
            content.addView(section("صيغة الصوت"))
            content.addView(chipRow(listOf(
                chip("M4A", s.audioFormat == "m4a") {
                    s.audioFormat = "m4a"; rebuild()
                },
                chip("MP3", s.audioFormat == "mp3") {
                    s.audioFormat = "mp3"; rebuild()
                }
            )))
            content.addView(section("جودة الصوت (kbps)"))
            content.addView(chipRow(
                ExportSettings.AUDIO_BITRATES.map { kbps ->
                    chip(kbps.toString(), s.audioBitrateKbps == kbps) {
                        s.audioBitrateKbps = kbps; rebuild()
                    }
                }
            ))
            content.addView(note(
                "الصوت فقط يضم كل ما يُسمع في المشروع: صوت المقاطع " +
                    "بقصه وسرعته وانتقالاته، والموسيقى، وصوت PiP — " +
                    "ويُحفظ في " + com.tharunbirla.librecuts.utils
                        .ExportFolders.label(
                            context,
                            com.tharunbirla.librecuts.utils
                                .ExportFolders.KEY_AUDIO,
                            "Music/Laqta"
                        ) + "."
            ))
        }

        content.addView(section("اسم الملف"))
        val nameField = EditText(context).apply {
            setText(s.fileName)
            hint = "تلقائي من اسم المشروع إن تُرك فارغاً"
            setTextColor(StudioUi.TEXT)
            setHintTextColor(StudioUi.MUTED)
            textSize = 15f
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            background = StudioUi.rounded(StudioUi.CARD, 12, context)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(
                    t: CharSequence?, a: Int, b: Int, c: Int
                ) { }
                override fun onTextChanged(
                    t: CharSequence?, a: Int, b: Int, c: Int
                ) { }
                override fun afterTextChanged(t: Editable?) {
                    s.fileName = t?.toString() ?: ""
                    refreshSummary()
                }
            })
        }
        content.addView(nameField)

        if (s.mode == "video") {
            content.addView(section("غلاف الفيديو"))
            content.addView(chipRow(listOf(
                chip("بلا غلاف", !s.coverEnabled) {
                    s.coverEnabled = false; rebuild()
                },
                chip("إطار غلاف", s.coverEnabled) {
                    s.coverEnabled = true; rebuild()
                }
            )))
            if (s.coverEnabled) {
                val img = ImageView(context).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, dp(150)
                    ).apply { topMargin = dp(8) }
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    background = StudioUi.rounded(StudioUi.CARD, 12, context)
                }
                coverImage = img
                content.addView(img)
                val maxCover = ExportMath.clampCoverMs(
                    project, Long.MAX_VALUE
                ).coerceAtLeast(1L)
                val coverSlider = StudioUi.sliderRow(
                    context, "زمن إطار الغلاف", 1000,
                    (s.coverMs * 1000L / maxCover).toInt(),
                    { ExportMath.formatClock(it * maxCover / 1000L) },
                    {},
                    { p ->
                        s.coverMs = p * maxCover / 1000L
                        refreshSummary()
                    },
                    { requestCoverThumb() }
                )
                content.addView(coverSlider.root)
                content.addView(chipRow(listOf(
                    chip("استخدم موضع التشغيل الحالي", false) {
                        s.coverMs = ExportMath.clampCoverMs(
                            project, host.currentPositionMs()
                        )
                        rebuild()
                    }
                )))
                content.addView(note(
                    "الغلاف يُؤخذ من الفيديو المصدَّر نفسه (بالنص " +
                        "والتراكب كما ظهرا)، يُحفظ صورة في Pictures/Laqta " +
                        "ويُضمَّن داخل ملف الفيديو إن أمكن. المعاينة " +
                        "أعلاه تقريبية من المقطع الرئيسي وحده."
                ))
                requestCoverThumb()
            }
        }

        val summary = StudioUi.tv(context, "", 13f, StudioUi.TEXT)
            .apply {
                setPadding(dp(14), dp(12), dp(14), dp(12))
                background = StudioUi.rounded(StudioUi.CARD, 14, context)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(14) }
            }
        summaryView = summary
        content.addView(summary)
        refreshSummary()

        val exportBtn = StudioUi.tv(
            context,
            if (s.mode == "audio") "تصدير الصوت" else "تصدير الفيديو",
            16f, Color.WHITE, bold = true
        ).apply {
            gravity = Gravity.CENTER
            background = StudioUi.rounded(StudioUi.ORANGE, 16, context)
            setPadding(dp(16), dp(15), dp(16), dp(15))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(14) }
            isClickable = true
            isFocusable = true
            setOnClickListener {
                savePrefs(context, settings)
                host.onExport(settings.normalized())
            }
        }
        content.addView(exportBtn)
        content.addView(note(
            "تُحفظ هذه الإعدادات للتصدير التالي. يُفحص توفر مساحة " +
                "التخزين قبل البدء، ولا يبقى ملف ناقص عند الإلغاء."
        ))
    }

    private fun refreshSummary() {
        val view = summaryView ?: return
        val s = settings
        val r = ExportMath.resolve(project, s)
        val estimate = ExportMath.estimateBytes(project, s)
        val duration = ExportMath.formatClock(project.durationMs)
        val lines = mutableListOf<String>()
        if (s.mode == "audio") {
            lines += "صوت فقط ${s.audioFormat.uppercase()} • " +
                "${s.audioBitrateKbps} kbps • 44.1kHz ستيريو"
        } else {
            val qualityText = when {
                r.videoBitrateKbps > 0 ->
                    "معدل بت ${r.videoBitrateKbps} kbps"
                s.quality == "manual" -> "CRF ${r.crf} يدوي"
                else -> "جودة ${qualityLabel(s.quality)} (CRF ${r.crf})"
            }
            lines += "فيديو ${r.width}×${r.height} • ${r.fps} إطار/ث • " +
                "$qualityText • صوت ${r.audioBitrateKbps} kbps"
            if (r.resolutionCapped) {
                lines += "الدقة محدودة بالمصدر (${r.sourceShortSide} " +
                    "للضلع القصير): لا تكبير فوق ما صُوّر."
            }
            if (r.fpsCapped) {
                lines += "الإطارات محدودة بالمصدر (${r.sourceFpsCap}/ث): " +
                    "لا إطارات مخترعة فوق ما صُوّر."
            } else if (!r.fpsKnown && s.fpsChoice == 0) {
                lines += "معدل إطارات المصدر غير معروف من الفحص — " +
                    "يُصدَّر 30/ث."
            }
            if (s.coverEnabled) {
                lines += "غلاف عند ${ExportMath.formatClock(s.coverMs)} " +
                    "+ صورة منفصلة في Pictures/Laqta."
            }
        }
        lines += "المدة $duration • الحجم التقديري نحو " +
            ExportMath.formatBytes(estimate) +
            if (s.mode == "video" && r.videoBitrateKbps == 0) {
                " (تقريبي مع CRF)"
            } else ""
        val name = if (s.fileName.isNotBlank()) {
            ExportMath.sanitizeFileName(s.fileName, "Laqta")
        } else {
            "تلقائي من اسم المشروع"
        }
        val ext = when {
            s.mode == "audio" -> s.audioFormat
            else -> "mp4"
        }
        val folder = com.tharunbirla.librecuts.utils.ExportFolders.label(
            context,
            if (s.mode == "audio") {
                com.tharunbirla.librecuts.utils.ExportFolders.KEY_AUDIO
            } else {
                com.tharunbirla.librecuts.utils.ExportFolders.KEY_VIDEO
            },
            if (s.mode == "audio") "Music/Laqta" else "Movies/Laqta"
        )
        lines += "يُحفظ في $folder باسم: $name.$ext"
        view.text = lines.joinToString("\n")
    }

    private fun requestCoverThumb() {
        val img = coverImage ?: return
        val gen = ++coverGen
        host.coverThumb(settings.coverMs) { bitmap ->
            if (gen == coverGen && coverImage === img) {
                img.setImageBitmap(bitmap)
            }
        }
    }

    private fun section(text: String): View =
        StudioUi.tv(context, text, 14f, StudioUi.TEXT, bold = true)
            .apply { setPadding(dp(2), dp(14), dp(2), dp(6)) }

    private fun note(text: String): View =
        StudioUi.tv(context, text, 12f, StudioUi.MUTED)
            .apply { setPadding(dp(2), dp(6), dp(2), dp(2)) }

    private fun chip(
        label: String, selected: Boolean, onClick: () -> Unit
    ): View = StudioUi.pill(
        context, label,
        bg = if (selected) StudioUi.ORANGE else StudioUi.CARD2,
        color = if (selected) Color.WHITE else StudioUi.TEXT
    ) { onClick() }

    private fun chipRow(chips: List<View>): View {
        val row = StudioUi.row(context)
        chips.forEach { row.addView(it) }
        return HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            addView(row)
        }
    }

    private fun qualityLabel(quality: String): String = when (quality) {
        "medium" -> "متوسطة"
        "low" -> "منخفضة"
        else -> "عالية"
    }

    private fun posToBitrate(pos: Int): Int {
        // 500 * (80)^(pos/100): من 500 إلى 40000 kbps
        val v = 500.0 * Math.pow(80.0, pos.coerceIn(0, 100) / 100.0)
        return (v / 100).toInt() * 100
    }

    private fun bitrateToPos(kbps: Int): Int {
        val ratio = (kbps.coerceIn(500, 40000) / 500.0)
        return (Math.log(ratio) / Math.log(80.0) * 100)
            .toInt().coerceIn(0, 100)
    }

    companion object {
        private const val PREFS = "laqta_export"

        /** آخر إعدادات تصدير محفوظة (اسم الملف والغلاف لا يُحفظان). */
        fun loadPrefs(context: Context): ExportSettings {
            val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            return ExportSettings(
                mode = p.getString("mode", "video") ?: "video",
                resolution = p.getString("resolution", "original")
                    ?: "original",
                fpsChoice = p.getInt("fpsChoice", 0),
                quality = p.getString("quality", "high") ?: "high",
                manualUseBitrate = p.getBoolean("manualUseBitrate", false),
                crf = p.getInt("crf", 20),
                videoBitrateKbps = p.getInt("videoBitrateKbps", 8000),
                audioFormat = p.getString("audioFormat", "m4a") ?: "m4a",
                audioBitrateKbps = p.getInt("audioBitrateKbps", 192),
                coverEnabled = p.getBoolean("coverEnabled", false)
            ).normalized()
        }

        fun savePrefs(context: Context, s: ExportSettings) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit()
                .putString("mode", s.mode)
                .putString("resolution", s.resolution)
                .putInt("fpsChoice", s.fpsChoice)
                .putString("quality", s.quality)
                .putBoolean("manualUseBitrate", s.manualUseBitrate)
                .putInt("crf", s.crf)
                .putInt("videoBitrateKbps", s.videoBitrateKbps)
                .putString("audioFormat", s.audioFormat)
                .putInt("audioBitrateKbps", s.audioBitrateKbps)
                .putBoolean("coverEnabled", s.coverEnabled)
                .apply()
        }
    }
}
