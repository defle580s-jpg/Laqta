package com.tharunbirla.librecuts.studio

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import com.tharunbirla.librecuts.R
import kotlin.math.roundToInt

/**
 * لوحة حجم الصورة والإطار (2.1): نسبة إطار المشروع، ملاءمة
 * المقطع داخله، خلفية الهوامش، قصّ نسبي من الجهات الأربع،
 * تدوير 90° وقلب وتقويم ±15°، بنطاق المحدد/الكل وإعادة
 * تعيين. القفل يُحترم دائماً. المعاينة حية (شييدر للفيديو
 * ولوحة مرسومة للصورة) بنفس حساب [FrameMath] في التصدير،
 * وترويسة ثابتة وإغلاق 48dp كقواعد تنقّل 2.0.
 */
class FramePanel(private val context: Context, private val host: Host) {

    interface Host {
        fun currentProject(): StudioProject
        fun beginEdit()
        /** تغيّر إطار/نسبة: تحديث معاينة وحفظ بلا إعادة تحميل مشغّل. */
        fun changedFrame()
        fun endEdit()
        fun toast(message: String)
        fun closePanel()
        fun refreshFramePanel()
        /** نقل التحديد واللوحة لمقطع آخر (السابق/التالي). */
        fun selectFrameClip(clip: VideoClip)
    }

    /** نطاق التعديل: false المحدد فقط، true كل المقاطع غير المقفلة. */
    private var scopeAll = false

    private fun dp(v: Int) = StudioUi.dp(context, v)

    private fun sectionTitle(text: String): View =
        StudioUi.tv(context, text, 14f, StudioUi.ORANGE, bold = true)
            .apply { setPadding(dp(4), dp(12), dp(4), dp(2)) }

    private fun note(text: String): View =
        StudioUi.tv(context, text, 12f, StudioUi.MUTED)
            .apply { setPadding(dp(4), dp(2), dp(4), dp(4)) }

    private fun editableTargets(selected: VideoClip): List<VideoClip> {
        val project = host.currentProject()
        val scope = if (scopeAll) project.clips else listOf(selected)
        return scope.filter { !it.locked }
    }

    /** إطار كل هدف قابل للكتابة (يُنشأ عند أول تعديل فقط). */
    private fun targetFrames(selected: VideoClip): List<ClipFrame> =
        editableTargets(selected).map { clip ->
            clip.frame ?: ClipFrame().also { clip.frame = it }
        }

    fun framePanel(clip: VideoClip): View {
        val project = host.currentProject()
        val index = project.clips.indexOfFirst { it.id == clip.id }
        // نطاق الكل والمحدد مقفل: قيم العرض من أول قابل للتعديل
        val displayClip = if (scopeAll && clip.locked) {
            editableTargets(clip).firstOrNull() ?: clip
        } else clip
        val frame = FrameMath.frameOf(displayClip)
        val editable = editableTargets(clip).isNotEmpty()
        val lockedCount = project.clips.count { it.locked }
        val aspect = FrameMath.aspectById(project.aspect)
        val (outW, outH) = FrameMath.outputSize(project)

        val column = StudioUi.column(context).apply {
            setPadding(dp(14), dp(8), dp(14), dp(16))
        }
        val scroll = android.widget.ScrollView(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(290)
            )
            addView(column)
        }

        val kind = when {
            clip.isImage -> "صورة"
            ClipMath.isFreeze(clip) -> "تجميد إطار"
            else -> "فيديو"
        }
        val header = StudioUi.row(context)
        val texts = StudioUi.column(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
            )
        }
        texts.addView(
            StudioUi.tv(
                context,
                "حجم الصورة والإطار • مقطع ${index + 1} من ${project.clips.size}",
                16f, StudioUi.TEXT, bold = true
            ).apply { maxLines = 1 }
        )
        texts.addView(
            StudioUi.tv(
                context,
                "$kind • ${clip.name} • إطار المشروع ${aspect.label} " +
                    "($outW×$outH)",
                12f, StudioUi.MUTED
            ).apply {
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
            }
        )
        header.addView(texts)
        header.addView(
            StudioUi.iconButton(
                context, R.drawable.ic_close_24,
                "إغلاق اللوحة والعودة للتحرير", 48
            ) { host.closePanel() }
        )

        if (clip.locked && !scopeAll) {
            column.addView(
                StudioUi.tv(
                    context,
                    "المقطع مقفل — افتح القفل من الشريط السياقي للتعديل. " +
                        "نسبة إطار المشروع وحدها يمكن تغييرها.",
                    13f, StudioUi.YELLOW, bold = true
                ).apply { setPadding(dp(4), dp(8), dp(4), dp(2)) }
            )
        }

        // نطاق التطبيق + السابق/التالي
        val scopeRow = StudioUi.row(context).apply {
            setPadding(0, dp(8), 0, 0)
        }
        scopeRow.addView(choicePill("المحدد فقط", !scopeAll) {
            scopeAll = false
            host.refreshFramePanel()
        })
        scopeRow.addView(choicePill("كل المقاطع", scopeAll) {
            scopeAll = true
            host.refreshFramePanel()
        })
        if (project.clips.size > 1) {
            scopeRow.addView(StudioUi.pill(context, "السابق") {
                val prev = project.clips.getOrNull(index - 1)
                    ?: project.clips.last()
                host.selectFrameClip(prev)
            })
            scopeRow.addView(StudioUi.pill(context, "التالي") {
                val next = project.clips.getOrNull(index + 1)
                    ?: project.clips.first()
                host.selectFrameClip(next)
            })
        }
        column.addView(scrollRow(scopeRow))
        if (scopeAll) {
            column.addView(note(
                "تعديلات المقطع تطبّق على كل المقاطع غير المقفلة" +
                    if (lockedCount > 0) " ($lockedCount مقفل يُتخطى)." else "."
            ))
        }

        // نسبة إطار المشروع (للمشروع كله فوراً)
        column.addView(sectionTitle("نسبة إطار المشروع"))
        val aspectRow = StudioUi.row(context)
        FrameMath.ASPECTS.forEach { option ->
            aspectRow.addView(choicePill(option.label, option.id == aspect.id) {
                if (option.id == aspect.id) return@choicePill
                host.beginEdit()
                project.aspect = option.id
                host.changedFrame()
                host.endEdit()
                host.refreshFramePanel()
            })
        }
        column.addView(scrollRow(aspectRow))
        column.addView(note(
            "تتغير المعاينة فوراً، ودقة التصدير تتبع النسبة بسقف " +
                "الضلع القصير للمصدر بلا تكبير وهمي."
        ))

        // ملاءمة المقطع داخل الإطار
        column.addView(sectionTitle("ملاءمة المقطع داخل الإطار"))
        val fitRow = StudioUi.row(context)
        listOf(
            "fill" to "تعبئة (قصّ)",
            "contain" to "احتواء (هوامش)",
            "stretch" to "تمدد"
        ).forEach { (id, label) ->
            fitRow.addView(choicePill(label, frame.fit == id) {
                if (!editable) {
                    host.toast("المقطع مقفل — افتح القفل أولاً")
                    return@choicePill
                }
                host.beginEdit()
                targetFrames(clip).forEach { it.fit = id }
                host.changedFrame()
                host.endEdit()
                host.refreshFramePanel()
            }.apply { alpha = if (editable) 1f else 0.45f })
        }
        column.addView(scrollRow(fitRow))
        column.addView(note(
            "التعبئة تقصّ الزائد من المنتصف، والاحتواء يُظهر " +
                "المقطع كاملاً بهوامش، والتمدد يمدّ الصورة لملء " +
                "الإطار فيشوّه نسبتها — اختره قصداً فقط."
        ))

        // خلفية الهوامش
        column.addView(sectionTitle("خلفية الهوامش"))
        val bgRow = StudioUi.row(context)
        listOf(
            "black" to "أسود",
            "white" to "أبيض",
            "color" to "لون مختار",
            "blur" to "تمويه من المقطع",
            "gradient" to "تدرج"
        ).forEach { (id, label) ->
            bgRow.addView(choicePill(label, frame.bg == id) {
                if (!editable) {
                    host.toast("المقطع مقفل — افتح القفل أولاً")
                    return@choicePill
                }
                host.beginEdit()
                targetFrames(clip).forEach { it.bg = id }
                host.changedFrame()
                host.endEdit()
                host.refreshFramePanel()
            }.apply { alpha = if (editable) 1f else 0.45f })
        }
        column.addView(scrollRow(bgRow))
        if (frame.bg == "color" || frame.bg == "gradient") {
            val swatchRow = StudioUi.row(context).apply {
                setPadding(0, dp(6), 0, 0)
            }
            PALETTE.forEach { color ->
                swatchRow.addView(swatch(color, frame.bgColor == color) {
                    if (!editable) {
                        host.toast("المقطع مقفل — افتح القفل أولاً")
                        return@swatch
                    }
                    host.beginEdit()
                    targetFrames(clip).forEach { it.bgColor = color }
                    host.changedFrame()
                    host.endEdit()
                    host.refreshFramePanel()
                })
            }
            column.addView(scrollRow(swatchRow))
            if (frame.bg == "gradient") {
                column.addView(note(
                    "التدرج من اللون المختار مفتّحاً في الأعلى " +
                        "إلى مغمّق في الأسفل."
                ))
            }
        }
        if (frame.fit != "contain") {
            column.addView(note(
                "الخلفية تظهر مع الاحتواء حين تختلف نسبة المقطع " +
                    "عن نسبة الإطار."
            ))
        }

        // قصّ نسبي من الجهات الأربع
        column.addView(sectionTitle("قصّ المقطع"))
        column.addView(cropSlider(
            clip, "قص من اليمين", frame.cropRight, editable
        ) { fr, v -> fr.cropRight = v })
        column.addView(cropSlider(
            clip, "قص من اليسار", frame.cropLeft, editable
        ) { fr, v -> fr.cropLeft = v })
        column.addView(cropSlider(
            clip, "قص من الأعلى", frame.cropTop, editable
        ) { fr, v -> fr.cropTop = v })
        column.addView(cropSlider(
            clip, "قص من الأسفل", frame.cropBottom, editable
        ) { fr, v -> fr.cropBottom = v })
        column.addView(note(
            "القصّ نسبي من أبعاد المصدر ويُرى حياً. مجموع قصّ " +
                "الجهتين المتقابلتين لا يتجاوز 90% حتى يبقى من " +
                "الصورة ما يُعرض."
        ))

        // تدوير وقلب وتقويم
        column.addView(sectionTitle("تدوير وقلب وتقويم"))
        val rotateRow = StudioUi.row(context)
        rotateRow.addView(
            StudioUi.pill(
                context,
                "تدوير 90° (الآن ${frame.rotation90 * 90}°)"
            ) {
                if (!editable) {
                    host.toast("المقطع مقفل — افتح القفل أولاً")
                    return@pill
                }
                host.beginEdit()
                // نطاق الكل قيمة مطلقة من مقطع العرض كبقية
                // الأدوات، لا زيادة نسبية تبقي الفروق بين المقاطع
                val next = (frame.rotation90 + 1) % 4
                targetFrames(clip).forEach { it.rotation90 = next }
                host.changedFrame()
                host.endEdit()
                host.refreshFramePanel()
            }.apply { alpha = if (editable) 1f else 0.45f }
        )
        rotateRow.addView(choicePill("قلب أفقي", frame.flipH) {
            if (!editable) {
                host.toast("المقطع مقفل — افتح القفل أولاً")
                return@choicePill
            }
            host.beginEdit()
            targetFrames(clip).forEach { it.flipH = !frame.flipH }
            host.changedFrame()
            host.endEdit()
            host.refreshFramePanel()
        }.apply { alpha = if (editable) 1f else 0.45f })
        rotateRow.addView(choicePill("قلب عمودي", frame.flipV) {
            if (!editable) {
                host.toast("المقطع مقفل — افتح القفل أولاً")
                return@choicePill
            }
            host.beginEdit()
            targetFrames(clip).forEach { it.flipV = !frame.flipV }
            host.changedFrame()
            host.endEdit()
            host.refreshFramePanel()
        }.apply { alpha = if (editable) 1f else 0.45f })
        column.addView(scrollRow(rotateRow))
        column.addView(slider(
            clip, "تقويم بزاوية صغيرة",
            value = (frame.straightenDeg * 2).roundToInt(),
            min = -30, max = 30,
            format = { v ->
                val deg = v / 2f
                if (deg > 0) "+$deg°" else "$deg°"
            },
            enabled = editable
        ) { fr, v -> fr.straightenDeg = v / 2f })
        column.addView(note(
            "التقويم يكبّر الصورة قليلاً بقدر الزاوية حتى لا " +
                "تظهر زوايا فارغة عند الحواف."
        ))

        // تطبيق على الكل / إعادة تعيين
        column.addView(sectionTitle("إعدادات"))
        val actionRow = StudioUi.row(context)
        actionRow.addView(StudioUi.pill(context, "تطبيق على الكل") {
            host.beginEdit()
            // من مقطع العرض (أول قابل للتعديل عند قفل المحدد
            // ونطاق الكل) لا من مقفل لا تظهر قيمه في اللوحة
            val changed = FrameOps.applyToAll(project, displayClip.id)
            host.changedFrame()
            host.endEdit()
            host.toast(
                if (changed == 0) {
                    "لا مقاطع قابلة للتعديل — الكل مقفل"
                } else {
                    "طُبّق إطار هذا المقطع على $changed مقطعاً" +
                        if (lockedCount > 0) " (تُخطي $lockedCount مقفل)" else ""
                }
            )
            host.refreshFramePanel()
        })
        actionRow.addView(
            StudioUi.pill(
                context,
                if (scopeAll) "إعادة تعيين الكل" else "إعادة تعيين"
            ) {
                if (!editable) {
                    host.toast("المقطع مقفل — افتح القفل أولاً")
                    return@pill
                }
                host.beginEdit()
                val targets = editableTargets(clip).map { it.id }
                FrameOps.reset(project, targets)
                host.changedFrame()
                host.endEdit()
                host.refreshFramePanel()
            }.apply { alpha = if (editable) 1f else 0.45f }
        )
        column.addView(scrollRow(actionRow))

        column.addView(note(
            "المعاينة بنفس حساب التصدير: النسبة والملاءمة والقصّ " +
                "والتدوير والقلب والتقويم. تمويه الخلفية تقريبي " +
                "نصف القطر بين المعاينة والتصدير. التراجع يشمل " +
                "كل تعديل إطار ونسبة."
        ))
        return StudioUi.panelRoot(context, header, scroll, 290)
    }

    private fun scrollRow(row: LinearLayout): HorizontalScrollView =
        HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            addView(row)
        }

    private fun choicePill(
        label: String, selected: Boolean, onClick: () -> Unit
    ): View = StudioUi.pill(
        context, label,
        bg = if (selected) StudioUi.ORANGE else StudioUi.CARD2,
        color = if (selected) Color.WHITE else StudioUi.TEXT,
        onClick = onClick
    )

    /** عيّنة لون 48dp بحلقة برتقالية عند الاختيار. */
    private fun swatch(color: Int, selected: Boolean, onClick: () -> Unit): View =
        View(context).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(color)
                setStroke(
                    dp(if (selected) 3 else 1),
                    if (selected) StudioUi.ORANGE else StudioUi.MUTED
                )
            }
            layoutParams = LinearLayout.LayoutParams(dp(48), dp(48)).apply {
                marginStart = dp(8)
            }
            isClickable = true
            isFocusable = true
            contentDescription = "لون خلفية"
            setOnClickListener { onClick() }
        }

    private fun cropSlider(
        clip: VideoClip,
        label: String,
        current: Float,
        enabled: Boolean,
        setter: (ClipFrame, Float) -> Unit
    ): View = slider(
        clip, label,
        value = (current * 100).roundToInt(), min = 0, max = 85,
        format = { "$it%" }, enabled = enabled
    ) { fr, v -> setter(fr, v / 100f) }

    private fun slider(
        clip: VideoClip,
        label: String,
        value: Int,
        min: Int,
        max: Int,
        format: (Int) -> String,
        enabled: Boolean,
        setter: (ClipFrame, Int) -> Unit
    ): View {
        val row = StudioUi.sliderRow(
            context, label,
            max = max - min,
            value = value - min,
            format = { format(it + min) },
            onStart = { host.beginEdit() },
            onChange = { progress ->
                targetFrames(clip).forEach { setter(it, progress + min) }
                host.changedFrame()
            },
            onStop = {
                host.endEdit()
                // normalize قد يقلّص قصّ جهتين مجموعهما فوق
                // 90%: بلا تحديث يبقى المنزلق وقيمته على رقم
                // لا يطابق المطبق فعلاً حتى إعادة فتح اللوحة
                host.refreshFramePanel()
            },
            enabled = enabled
        )
        return row.root
    }

    companion object {
        private val PALETTE = listOf(
            0xFF23232D.toInt(), 0xFFFFFFFF.toInt(), 0xFF000000.toInt(),
            0xFFFF7A1A.toInt(), 0xFFE5484D.toInt(), 0xFFFFC24D.toInt(),
            0xFF35C48D.toInt(), 0xFF2E9CCA.toInt(), 0xFF3B5BDB.toInt(),
            0xFF7048E8.toInt(), 0xFFE64980.toInt(), 0xFF8D6E63.toInt()
        )
    }
}
