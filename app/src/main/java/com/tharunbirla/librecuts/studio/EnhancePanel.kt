package com.tharunbirla.librecuts.studio

import android.content.Context
import android.graphics.Color
import android.view.View
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import com.tharunbirla.librecuts.R
import kotlin.math.roundToInt

/**
 * لوحة تحسين المقطع (2.4): تثبيت اهتزاز vidstab بمرحلتين،
 * إزالة ضوضاء صورة hqdn3d/nlmeans، حدة unsharp، إصلاح
 * إضاءة histeq خفيف، إزالة ضوضاء صوت afftdn، وتطبيع مستوى
 * dynaudnorm/loudnorm — كلها بقوة ونطاق محدد/كل وإعادة
 * تعيين وقفل محترم. تُطبق في التصدير فقط ومعلنة كذلك، مع
 * زر معاينة نتيجة قصيرة مرسومة بنفس سلسلة التصدير.
 * ترويسة ثابتة وإغلاق 48dp كقواعد تنقّل 2.0.
 */
class EnhancePanel(private val context: Context, private val host: Host) {

    interface Host {
        fun currentProject(): StudioProject
        fun beginEdit()
        /** تغيّر التحسين: شارة وحفظ (لا معاينة حية له). */
        fun changedEnhance()
        fun endEdit()
        fun toast(message: String)
        fun closePanel()
        fun refreshEnhancePanel()
        fun selectEnhanceClip(clip: VideoClip)
        /** رسم معاينة نتيجة حتى 3 ثوانٍ بنفس سلسلة التصدير. */
        fun previewEnhanceResult(clip: VideoClip)
    }

    private var scopeAll = false

    private fun dp(v: Int) = StudioUi.dp(context, v)

    private fun sectionTitle(text: String): View =
        StudioUi.tv(context, text, 14f, StudioUi.ORANGE, bold = true)
            .apply { setPadding(dp(4), dp(12), dp(4), dp(2)) }

    private fun note(text: String): View =
        StudioUi.tv(context, text, 12f, StudioUi.MUTED)
            .apply { setPadding(dp(4), dp(2), dp(4), dp(4)) }

    private fun choicePill(
        label: String, selected: Boolean, onClick: () -> Unit
    ): View = StudioUi.pill(
        context, label,
        bg = if (selected) StudioUi.ORANGE else StudioUi.CARD2,
        color = if (selected) Color.WHITE else StudioUi.TEXT,
        onClick = onClick
    )

    private fun scrollRow(row: LinearLayout): HorizontalScrollView =
        HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            addView(row)
        }

    fun enhancePanel(clip: VideoClip): View {
        val project = host.currentProject()
        val index = project.clips.indexOfFirst { it.id == clip.id }
        val displayClip = if (scopeAll && clip.locked) {
            project.clips.firstOrNull { !it.locked } ?: clip
        } else clip
        val e = EnhanceMath.enhanceOf(displayClip)
        val editable = EnhanceOps.editableCount(
            project, clip, scopeAll
        ) > 0
        val lockedCount = project.clips.count { it.locked }
        val isStill = clip.isImage || ClipMath.isFreeze(clip)
        val noAudio = isStill || !clip.hasAudio
        // نطاق الكل المختلط: منزلق التثبيت/الصوت يعمل إن وُجد
        // مقطع مؤهل غير مقفل ولو كان المحدد صورة/بلا صوت
        val scopeClips = if (scopeAll) project.clips
            else listOf(clip)
        val stabilizeEditable = editable && scopeClips.any {
            !it.locked && !it.isImage && !ClipMath.isFreeze(it)
        }
        val audioEditable = editable && scopeClips.any {
            !it.locked && !it.isImage && !ClipMath.isFreeze(it) &&
                it.hasAudio
        }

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
                "تحسين • مقطع ${index + 1} من ${project.clips.size}",
                16f, StudioUi.TEXT, bold = true
            ).apply { maxLines = 1 }
        )
        texts.addView(
            StudioUi.tv(
                context, "$kind • ${clip.name}",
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
                    "المقطع مقفل — افتح القفل من الشريط السياقي للتعديل.",
                    13f, StudioUi.YELLOW, bold = true
                ).apply { setPadding(dp(4), dp(8), dp(4), dp(2)) }
            )
        }

        val scopeRow = StudioUi.row(context).apply {
            setPadding(0, dp(8), 0, 0)
        }
        scopeRow.addView(choicePill("المحدد فقط", !scopeAll) {
            scopeAll = false
            host.refreshEnhancePanel()
        })
        scopeRow.addView(choicePill("كل المقاطع", scopeAll) {
            scopeAll = true
            host.refreshEnhancePanel()
        })
        if (project.clips.size > 1) {
            scopeRow.addView(StudioUi.pill(context, "السابق") {
                val prev = project.clips.getOrNull(index - 1)
                    ?: project.clips.last()
                host.selectEnhanceClip(prev)
            })
            scopeRow.addView(StudioUi.pill(context, "التالي") {
                val next = project.clips.getOrNull(index + 1)
                    ?: project.clips.first()
                host.selectEnhanceClip(next)
            })
        }
        column.addView(scrollRow(scopeRow))
        if (scopeAll) {
            column.addView(note(
                "التحسين يطبّق على كل المقاطع غير المقفلة" +
                    if (lockedCount > 0) {
                        " ($lockedCount مقفل يُتخطى)."
                    } else "."
            ))
        }
        column.addView(note(
            "كل أدوات هذه اللوحة تُطبق في التصدير فقط — " +
                "المعاينة الحية لا تظهرها. زر «معاينة النتيجة» " +
                "يرسم حتى 3 ثوانٍ من بداية المقطع بنفس سلسلة " +
                "التصدير لتراها وتسمعها قبل التصدير الكامل."
        ))
        column.addView(StudioUi.pill(context, "معاينة النتيجة (3 ثوانٍ)") {
            host.previewEnhanceResult(clip)
        })

        fun lockedToast(): Boolean {
            if (editable) return false
            host.toast("المقطع مقفل — افتح القفل أولاً")
            return true
        }

        fun slider(
            label: String, value: Float, enabled: Boolean,
            refreshOnStop: Boolean = false,
            setter: ClipEnhance.(Float) -> Unit
        ): View = StudioUi.sliderRow(
            context, label, max = 100,
            value = (value * 100).roundToInt(),
            format = { if (it == 0) "مطفأ" else "$it%" },
            onStart = { host.beginEdit() },
            onChange = { v ->
                EnhanceOps.targets(project, clip, scopeAll)
                    .forEach { it.setter(v / 100f) }
                host.changedEnhance()
            },
            onStop = {
                host.endEdit()
                // ملاحظات القوة (تكبير التثبيت/هدف LUFS) تتحدث
                if (refreshOnStop) host.refreshEnhancePanel()
            },
            enabled = enabled
        ).root

        // ---------- تثبيت الاهتزاز ----------
        column.addView(sectionTitle("تثبيت الاهتزاز"))
        column.addView(slider(
            "قوة التثبيت", e.stabilize, stabilizeEditable,
            refreshOnStop = true
        ) { v -> stabilize = v })
        column.addView(note(
            if (isStill) {
                "لا تثبيت لصورة أو تجميد إطار — لا اهتزاز فيهما."
            } else {
                "طريقة vidstab بمرحلتين عند التصدير (تحليل ثم " +
                    "تصحيح)، فالتصدير أبطأ. يخفي الحواف الفارغة " +
                    "بتكبير تلقائي + تكبير إضافي " +
                    "${EnhanceMath.extraZoomPct(e.stabilize)}% " +
                    "عند القوة الحالية، فتُقصّ حواف الصورة " +
                    "بمقدار يزيد مع الاهتزاز. إن تعذّر التحليل " +
                    "يُستخدم بديل deshake الأبسط ويُعلن في " +
                    "نتيجة التصدير، وقد تظهر حواف سوداء."
            }
        ))

        // ---------- ضوضاء الصورة والحدة والإضاءة ----------
        column.addView(sectionTitle("صورة أنظف وأوضح"))
        val denoiseRow = StudioUi.row(context)
        denoiseRow.addView(choicePill(
            "hqdn3d سريع", e.denoiseMode == "hqdn3d"
        ) {
            if (lockedToast()) return@choicePill
            host.beginEdit()
            EnhanceOps.targets(project, clip, scopeAll)
                .forEach { it.denoiseMode = "hqdn3d" }
            host.changedEnhance()
            host.endEdit()
            host.refreshEnhancePanel()
        })
        denoiseRow.addView(choicePill(
            "nlmeans أدق وأبطأ", e.denoiseMode == "nlmeans"
        ) {
            if (lockedToast()) return@choicePill
            host.beginEdit()
            EnhanceOps.targets(project, clip, scopeAll)
                .forEach { it.denoiseMode = "nlmeans" }
            host.changedEnhance()
            host.endEdit()
            host.refreshEnhancePanel()
        })
        column.addView(scrollRow(denoiseRow))
        column.addView(slider(
            "إزالة ضوضاء الصورة", e.denoise, editable
        ) { v -> denoise = v })
        column.addView(note(
            "hqdn3d سريع ومتوازن؛ nlmeans يحفظ التفاصيل أكثر " +
                "لكنه أبطأ كثيراً في التصدير خصوصاً على دقة " +
                "عالية. القوة العالية قد تليّن التفاصيل الدقيقة."
        ))
        column.addView(slider(
            "حدة", e.sharpen, editable
        ) { v -> sharpen = v })
        column.addView(note(
            "حدة unsharp بعد التصغير لأبعاد التصدير؛ القوة " +
                "العالية قد تصنع هالات حول الحواف."
        ))
        column.addView(slider(
            "إصلاح إضاءة", e.lightFix, editable
        ) { v -> lightFix = v })
        column.addView(note(
            "موازنة سطوع عامة خفيفة (histeq بسقف قوة منخفض) " +
                "تفتح الظلال وتخفف الاحتراق، مختلفة عن منزلقات " +
                "السطوع والتباين اليدوية في الفلاتر وقد تجمع " +
                "معها. على لقطات متغيرة الإضاءة قد يلاحظ " +
                "تغيّر السطوع بين الإطارات."
        ))

        // ---------- صوت المقطع ----------
        column.addView(sectionTitle("صوت المقطع"))
        column.addView(slider(
            "إزالة ضوضاء الصوت", e.audioDenoise,
            audioEditable
        ) { v -> audioDenoise = v })
        column.addView(note(
            if (noAudio) {
                "لا صوت أصلي في هذا المقطع."
            } else {
                "مرشح afftdn على صوت هذا المقطع وحده" +
                    if (project.denoiseOriginal) {
                        "، وإزالة ضوضاء الصوت الأصلي العامة " +
                            "مفعّلة أيضاً فيجتمعان — أوقف إحداهما " +
                            "إن صار الصوت معدنياً."
                    } else "."
            }
        ))
        val loudRow = StudioUi.row(context)
        listOf(
            "none" to "بلا تطبيع",
            "dynaudnorm" to "dynaudnorm ديناميكي",
            "loudnorm" to "loudnorm قياسي"
        ).forEach { (id, label) ->
            loudRow.addView(choicePill(label, e.loudnessMode == id) {
                if (lockedToast()) return@choicePill
                if (e.loudnessMode == id) return@choicePill
                host.beginEdit()
                EnhanceOps.targets(project, clip, scopeAll)
                    .forEach { it.loudnessMode = id }
                host.changedEnhance()
                host.endEdit()
                host.refreshEnhancePanel()
            })
        }
        column.addView(scrollRow(loudRow))
        column.addView(slider(
            "قوة التطبيع", e.loudness,
            audioEditable && e.loudnessMode != "none",
            refreshOnStop = true
        ) { v -> loudness = v })
        column.addView(note(
            when (e.loudnessMode) {
                "dynaudnorm" ->
                    "يرفع الأجزاء الخافتة ويخفض العالية لحظياً " +
                        "بلا قياس مسبق؛ القوة ترفع سقف الخرج " +
                        "وحدّ الرفع. قد يرفع ضوضاء الخلفية في " +
                        "الصمت."
                "loudnorm" ->
                    "تطبيع قياسي بمرور واحد نحو هدف " +
                        "${EnhanceMath.loudnormTarget(e.loudness)}" +
                        " LUFS عند القوة الحالية وسقف قمم " +
                        "-1.5dB؛ بلا قياس مسبق فالنتيجة تقريبية، " +
                        "وعلى مقطع قصير جداً قد لا يستقر."
                else ->
                    "dynaudnorm ديناميكي لحظي أخف، وloudnorm " +
                        "قياسي بمرور واحد نحو هدف LUFS تختاره " +
                        "القوة. التطبيع قبل مستوى المقطع وخفض " +
                        "الموسيقى، فلا يلغي تحكمك بهما."
            }
        ))

        // تطبيق/إعادة تعيين
        val actionRow = StudioUi.row(context)
        actionRow.addView(StudioUi.pill(context, "تطبيق على الكل") {
            val source = if (scopeAll) displayClip else clip
            if (source.locked) {
                host.toast("المقطع مقفل — افتح القفل أولاً")
                return@pill
            }
            host.beginEdit()
            val count = EnhanceOps.applyToAll(project, source.id)
            host.changedEnhance()
            host.endEdit()
            host.toast(
                if (count > 0) "طُبّق التحسين على $count مقطعاً"
                else "كل المقاطع مطابقة أصلاً أو مقفلة"
            )
            host.refreshEnhancePanel()
        })
        actionRow.addView(StudioUi.pill(context, "إعادة تعيين") {
            if (lockedToast()) return@pill
            host.beginEdit()
            val count = EnhanceOps.reset(project, clip, scopeAll)
            host.changedEnhance()
            host.endEdit()
            host.toast(
                if (count > 0) "أُعيد تعيين التحسين"
                else "لا شيء لإعادة تعيينه"
            )
            host.refreshEnhancePanel()
        })
        column.addView(scrollRow(actionRow))

        return StudioUi.panelRoot(context, header, scroll, 290)
    }
}
