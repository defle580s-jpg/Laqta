package com.tharunbirla.librecuts.studio

import android.content.Context
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import com.tharunbirla.librecuts.R

/**
 * لوحات تحرير الصوت: كتلة موسيقى محددة، والصوت الأصلي.
 * اللوحة تعرض وتحرّك قيم المشروع عبر [Host] (التراجع/المعاينة/الحفظ عند المضيف).
 */
class MusicPanel(private val context: Context, private val host: Host) {

    interface Host {
        fun currentProject(): StudioProject
        fun playheadMs(): Long
        fun beginEdit()
        fun changed(structural: Boolean = false)
        fun endEdit()
        fun toast(message: String)
        fun detectBeats(clip: AudioClip)
        fun closePanel()
        fun reRecordVoice(clip: AudioClip)
    }

    private fun dp(v: Int) = StudioUi.dp(context, v)

    private fun scrollColumn(): Pair<ScrollView, LinearLayout> {
        val column = StudioUi.column(context).apply {
            setPadding(dp(14), dp(8), dp(14), dp(16))
        }
        val scroll = ScrollView(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(270)
            )
            addView(column)
        }
        return scroll to column
    }

    private fun header(title: String, subtitle: String): View {
        val row = StudioUi.row(context)
        val texts = StudioUi.column(context).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        texts.addView(StudioUi.tv(context, title, 16f, StudioUi.TEXT, bold = true).apply {
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        })
        texts.addView(StudioUi.tv(context, subtitle, 12f, StudioUi.MUTED))
        row.addView(texts)
        row.addView(
            StudioUi.iconButton(context, R.drawable.ic_close_24, "إغلاق اللوحة والعودة للتحرير", 48) {
                host.closePanel()
            }
        )
        return row
    }

    /** لوحة كتلة موسيقى: مستوى/كتم/تلاشي/كي فريم/بيتات/ضوضاء/حذف جزء. */
    fun audioPanel(clip: AudioClip): View {
        val (scroll, column) = scrollColumn()
        val headerView = header(
            clip.name,
            (if (clip.isVoice) "تعليق صوتي" else "موسيقى") +
                " • ${AudioMath.formatTime(clip.durationMs)}" +
                " • تبدأ ${AudioMath.formatTime(clip.startMs)}"
        )

        // كتلة مقفلة: اللوحة للعرض فقط (5.8: كانت كل منزلقاتها
        // وأزرارها تحرّر المقفل رغم حراسة القفل في بقية المسارات)
        val editable = !clip.locked
        fun lockedToast(): Boolean {
            if (editable) return false
            host.toast("الكتلة مقفلة — افتح القفل أولاً")
            return true
        }
        if (!editable) {
            column.addView(
                StudioUi.tv(
                    context,
                    "🔒 الكتلة مقفلة — افتح قفلها من الشريط السياقي للتحرير.",
                    13f, StudioUi.YELLOW, bold = true
                ).apply { setPadding(dp(4), dp(6), dp(4), dp(6)) }
            )
        }

        // مستوى 0-200% + كتم
        val volRow = StudioUi.sliderRow(
            context, "مستوى الصوت", 200, (clip.volume * 100).toInt(),
            format = { "$it%" },
            onStart = { host.beginEdit() },
            onChange = {
                clip.volume = it / 100f
                if (it > 0) clip.muted = false
                host.changed()
            },
            onStop = { host.endEdit() },
            enabled = editable
        )
        column.addView(volRow.root)
        if (clip.keyframes.isNotEmpty()) {
            column.addView(
                StudioUi.tv(
                    context,
                    "توجد نقاط كي فريم: المستوى الفعلي يتبع النقاط (اسحبها على الكتلة).",
                    12f, StudioUi.YELLOW
                ).apply { setPadding(dp(4), 0, dp(4), dp(4)) }
            )
        }
        val muteRow = StudioUi.row(context).apply { setPadding(0, dp(2), 0, dp(6)) }
        muteRow.addView(
            StudioUi.pill(
                context, if (clip.muted) "إلغاء الكتم" else "كتم",
                bg = if (clip.muted) StudioUi.DANGER else StudioUi.CARD2
            ) {
                if (lockedToast()) return@pill
                host.beginEdit()
                clip.muted = !clip.muted
                host.changed()
                host.endEdit()
                refreshAudio(clip)
            }
        )
        muteRow.addView(
            StudioUi.pill(context, "إعادة المستوى 100%") {
                if (lockedToast()) return@pill
                host.beginEdit()
                clip.volume = 1f
                clip.muted = false
                host.changed()
                host.endEdit()
                refreshAudio(clip)
            }
        )
        column.addView(muteRow)

        if (clip.isVoice) {
            column.addView(sectionTitle("التعليق الصوتي"))
            val voiceRow = StudioUi.row(context)
            voiceRow.addView(
                StudioUi.pill(
                    context,
                    if (clip.duckClip) {
                        "خفض صوت المقطع أثناء التعليق ✓"
                    } else "خفض صوت المقطع أثناء التعليق",
                    bg = if (clip.duckClip) StudioUi.GREEN else StudioUi.CARD2
                ) {
                    if (clip.locked) {
                        host.toast("الكتلة مقفلة — افتح القفل أولاً")
                        return@pill
                    }
                    host.beginEdit()
                    clip.duckClip = !clip.duckClip
                    host.changed(); host.endEdit(); refreshAudio(clip)
                }
            )
            voiceRow.addView(
                StudioUi.pill(context, "🎙 إعادة التسجيل") {
                    host.reRecordVoice(clip)
                }
            )
            column.addView(voiceRow)
            if (clip.duckClip) {
                column.addView(
                    StudioUi.sliderRow(
                        context, "مقدار خفض المقطع", 100,
                        (clip.duckClipAmount * 100).toInt(),
                        format = { "$it%" },
                        onStart = { host.beginEdit() },
                        onChange = {
                            clip.duckClipAmount = it / 100f
                            host.changed()
                        },
                        onStop = { host.endEdit() },
            enabled = editable
                    ).root
                )
                column.addView(
                    StudioUi.tv(
                        context,
                        "يُخفض الصوت الأصلي للمقاطع بمنحدر ناعم أثناء " +
                            "التعليق فقط، في المعاينة والتصدير.",
                        12f, StudioUi.MUTED
                    ).apply { setPadding(dp(4), 0, dp(4), dp(4)) }
                )
            }
        }

        // تلاشي دخول/خروج 0-5 ثوانٍ
        column.addView(
            StudioUi.sliderRow(
                context, "تلاشي الدخول", 50, (clip.fadeInMs / 100).toInt(),
                format = { String.format(java.util.Locale.US, "%.1f ث", it / 10f) },
                onStart = { host.beginEdit() },
                onChange = { clip.fadeInMs = it * 100L; host.changed() },
                onStop = { host.endEdit() },
            enabled = editable
            ).root
        )
        column.addView(
            StudioUi.sliderRow(
                context, "تلاشي الخروج", 50, (clip.fadeOutMs / 100).toInt(),
                format = { String.format(java.util.Locale.US, "%.1f ث", it / 10f) },
                onStart = { host.beginEdit() },
                onChange = { clip.fadeOutMs = it * 100L; host.changed() },
                onStop = { host.endEdit() },
            enabled = editable
            ).root
        )

        // كي فريم
        column.addView(sectionTitle("كي فريم الصوت"))
        column.addView(
            StudioUi.tv(
                context,
                "حرّك رأس التشغيل داخل الكتلة ثم أضف نقطة، واسحب النقطة على الكتلة زمناً ومستوى.",
                12f, StudioUi.MUTED
            ).apply { setPadding(dp(4), 0, dp(4), dp(8)) }
        )
        val kfRow = StudioUi.row(context)
        kfRow.addView(StudioUi.pill(context, "◆ إضافة عند رأس التشغيل", bg = StudioUi.ORANGE) {
            if (lockedToast()) return@pill
            val offset = host.playheadMs() - clip.startMs
            if (offset !in 0..clip.durationMs) {
                host.toast("حرّك رأس التشغيل داخل الكتلة أولاً")
            } else {
                host.beginEdit()
                val current = AudioMath.keyframeVolume(clip.keyframes, offset, clip.volume)
                ProjectOps.upsertKeyframe(clip, offset, current)
                host.changed()
                host.endEdit()
                host.toast("أُضيفت نقطة كي فريم — اسحبها على الكتلة لرفع/خفض المستوى")
                refreshAudio(clip)
            }
        })
        kfRow.addView(StudioUi.pill(context, "حذف الأقرب") {
            if (lockedToast()) return@pill
            val offset = host.playheadMs() - clip.startMs
            host.beginEdit()
            if (ProjectOps.removeKeyframeNear(clip, offset)) {
                host.changed(); host.endEdit(); refreshAudio(clip)
            } else {
                host.endEdit()
                host.toast("لا نقطة قريبة من رأس التشغيل")
            }
        })
        if (clip.keyframes.isNotEmpty()) {
            kfRow.addView(StudioUi.pill(context, "مسح الكل (${clip.keyframes.size})") {
                if (lockedToast()) return@pill
                host.beginEdit()
                clip.keyframes.clear()
                host.changed(); host.endEdit(); refreshAudio(clip)
            })
        }
        column.addView(kfRow)

        // بيتات (للموسيقى فقط: لا معنى لها في تعليق صوتي)
        if (!clip.isVoice) {
        column.addView(sectionTitle("البيتات"))
        column.addView(
            StudioUi.tv(
                context,
                "الكشف التلقائي تقريب بطاقة الصوت (قد يخطئ) — عدّله يدوياً. تظهر العلامات على المسطرة والكتلة وتُستخدم للمغنطة.",
                12f, StudioUi.MUTED
            ).apply { setPadding(dp(4), 0, dp(4), dp(8)) }
        )
        val beatRow = StudioUi.row(context)
        beatRow.addView(StudioUi.pill(context, "كشف تقريبي", bg = StudioUi.ORANGE) {
            if (lockedToast()) return@pill
            host.detectBeats(clip)
        })
        beatRow.addView(StudioUi.pill(context, "إضافة يدوية") {
            if (lockedToast()) return@pill
            val offset = host.playheadMs() - clip.startMs
            if (offset !in 0..clip.durationMs) {
                host.toast("حرّك رأس التشغيل داخل الكتلة أولاً")
            } else {
                host.beginEdit()
                if (offset !in clip.beatsMs) clip.beatsMs.add(offset)
                clip.beatsMs.sort()
                host.changed(); host.endEdit(); refreshAudio(clip)
            }
        })
        beatRow.addView(StudioUi.pill(context, "حذف الأقرب") {
            if (lockedToast()) return@pill
            val offset = host.playheadMs() - clip.startMs
            val nearest = clip.beatsMs.minByOrNull { kotlin.math.abs(it - offset) }
            if (nearest == null || kotlin.math.abs(nearest - offset) > 500L) {
                host.toast("لا بيت قريب من رأس التشغيل")
            } else {
                host.beginEdit()
                clip.beatsMs.remove(nearest)
                host.changed(); host.endEdit(); refreshAudio(clip)
            }
        })
        if (clip.beatsMs.isNotEmpty()) {
            beatRow.addView(StudioUi.pill(context, "مسح (${clip.beatsMs.size})") {
                if (lockedToast()) return@pill
                host.beginEdit()
                clip.beatsMs.clear()
                host.changed(); host.endEdit(); refreshAudio(clip)
            })
        }
        column.addView(beatRow)
        }

        // إزالة ضوضاء
        column.addView(sectionTitle("إزالة الضوضاء"))
        val noiseRow = StudioUi.row(context)
        noiseRow.addView(
            StudioUi.pill(
                context, if (clip.denoise) "مفعّلة ✓" else "تفعيل (afftdn)",
                bg = if (clip.denoise) StudioUi.GREEN else StudioUi.CARD2
            ) {
                if (lockedToast()) return@pill
                host.beginEdit()
                clip.denoise = !clip.denoise
                host.changed(); host.endEdit(); refreshAudio(clip)
            }
        )
        column.addView(noiseRow)
        if (clip.denoise) {
            column.addView(
                StudioUi.sliderRow(
                    context, "قوة إزالة الضوضاء", 29, clip.denoiseStrength - 1,
                    format = { "${it + 1}" },
                    onStart = { host.beginEdit() },
                    onChange = { clip.denoiseStrength = it + 1; host.changed() },
                    onStop = { host.endEdit() },
            enabled = editable
                ).root
            )
            column.addView(
                StudioUi.tv(
                    context,
                    "تُطبق في التصدير (مرشح afftdn). المعاينة لا تطبقها مباشرة.",
                    12f, StudioUi.MUTED
                ).apply { setPadding(dp(4), 0, dp(4), dp(4)) }
            )
        }

        // حذف جزء
        column.addView(sectionTitle("حذف جزء من الكتلة"))
        column.addView(
            StudioUi.tv(
                context,
                "ضع رأس التشغيل عند بداية الجزء واضغط «تحديد البداية»، ثم حرّكه لنهايته واضغط «حذف حتى رأس التشغيل».",
                12f, StudioUi.MUTED
            ).apply { setPadding(dp(4), 0, dp(4), dp(8)) }
        )
        val rangeRow = StudioUi.row(context)
        val rangeLabel = StudioUi.tv(
            context,
            deleteRangeStartMs?.let { "البداية: ${AudioMath.formatTime(it)}" } ?: "لم تُحدد بداية",
            13f, StudioUi.YELLOW, bold = true
        ).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            gravity = Gravity.CENTER_VERTICAL
        }
        rangeRow.addView(rangeLabel)
        rangeRow.addView(StudioUi.pill(context, "تحديد البداية") {
            if (lockedToast()) return@pill
            val pos = host.playheadMs()
            if (pos !in clip.startMs..clip.endMs) {
                host.toast("حرّك رأس التشغيل داخل الكتلة أولاً")
            } else {
                deleteRangeStartMs = pos
                rangeLabel.text = "البداية: ${AudioMath.formatTime(pos)}"
            }
        })
        rangeRow.addView(StudioUi.pill(context, "حذف حتى رأس التشغيل", bg = StudioUi.DANGER) {
            if (lockedToast()) return@pill
            val from = deleteRangeStartMs
            val to = host.playheadMs()
            if (from == null) {
                host.toast("حدّد بداية الجزء أولاً")
            } else if (kotlin.math.abs(to - from) < 100L) {
                host.toast("الجزء قصير جداً")
            } else {
                host.beginEdit()
                val ok = ProjectOps.deleteAudioRange(
                    host.currentProject(), clip.id, minOf(from, to), maxOf(from, to)
                )
                if (ok) {
                    deleteRangeStartMs = null
                    host.changed(structural = true)
                    host.endEdit()
                    host.toast("حُذف الجزء")
                    host.closePanel()
                } else {
                    host.endEdit()
                    host.toast("تعذّر حذف الجزء (الكتلة مقفلة؟)")
                }
            }
        })
        column.addView(rangeRow)
        return StudioUi.panelRoot(context, headerView, scroll, 270)
    }

    private var deleteRangeStartMs: Long? = null
    private var refreshCallback: ((AudioClip) -> Unit)? = null
    fun onRefreshAudio(callback: (AudioClip) -> Unit) { refreshCallback = callback }
    private fun refreshAudio(clip: AudioClip) { refreshCallback?.invoke(clip) }

    private fun sectionTitle(text: String): View =
        StudioUi.tv(context, text, 14f, StudioUi.ORANGE, bold = true).apply {
            setPadding(dp(4), dp(14), dp(4), dp(6))
        }

    /** لوحة الصوت الأصلي: مستوى/كتم/ducking/ضوضاء. */
    fun originalPanel(): View {
        val project = host.currentProject()
        val (scroll, column) = scrollColumn()
        val headerView = header("الصوت الأصلي", "صوت المقاطع الرئيسية وخفضه تحت الموسيقى")
        column.addView(
            StudioUi.sliderRow(
                context, "مستوى الصوت الأصلي", 200,
                (project.originalVolume * 100).toInt(),
                format = { "$it%" },
                onStart = { host.beginEdit() },
                onChange = {
                    project.originalVolume = it / 100f
                    if (it > 0) project.originalMuted = false
                    host.changed()
                },
                onStop = { host.endEdit() }
            ).root
        )
        val muteRow = StudioUi.row(context).apply { setPadding(0, dp(2), 0, dp(6)) }
        muteRow.addView(
            StudioUi.pill(
                context, if (project.originalMuted) "إلغاء الكتم" else "كتم الأصلي",
                bg = if (project.originalMuted) StudioUi.DANGER else StudioUi.CARD2
            ) {
                host.beginEdit()
                project.originalMuted = !project.originalMuted
                host.changed(); host.endEdit()
                refreshOriginal()
            }
        )
        column.addView(muteRow)

        column.addView(sectionTitle("الخفض تحت الموسيقى (Ducking)"))
        column.addView(
            StudioUi.tv(
                context,
                "يُخفض الصوت الأصلي تلقائياً أثناء تشغيل الموسيقى، بمنحدر ناعم، في المعاينة والتصدير. خفضه أثناء التعليق الصوتي من لوحة كتلة التعليق نفسها.",
                12f, StudioUi.MUTED
            ).apply { setPadding(dp(4), 0, dp(4), dp(4)) }
        )
        column.addView(
            StudioUi.sliderRow(
                context, "مقدار الخفض", 100, (project.duckAmount * 100).toInt(),
                format = { "$it%" },
                onStart = { host.beginEdit() },
                onChange = { project.duckAmount = it / 100f; host.changed() },
                onStop = { host.endEdit() }
            ).root
        )

        column.addView(sectionTitle("إزالة ضوضاء الأصلي"))
        val noiseRow = StudioUi.row(context)
        noiseRow.addView(
            StudioUi.pill(
                context, if (project.denoiseOriginal) "مفعّلة ✓" else "تفعيل (afftdn)",
                bg = if (project.denoiseOriginal) StudioUi.GREEN else StudioUi.CARD2
            ) {
                host.beginEdit()
                project.denoiseOriginal = !project.denoiseOriginal
                host.changed(); host.endEdit(); refreshOriginal()
            }
        )
        column.addView(noiseRow)
        if (project.denoiseOriginal) {
            column.addView(
                StudioUi.sliderRow(
                    context, "قوة إزالة الضوضاء", 29,
                    project.denoiseOriginalStrength - 1,
                    format = { "${it + 1}" },
                    onStart = { host.beginEdit() },
                    onChange = {
                        project.denoiseOriginalStrength = it + 1
                        host.changed()
                    },
                    onStop = { host.endEdit() }
                ).root
            )
            column.addView(
                StudioUi.tv(
                    context, "تُطبق في التصدير. المعاينة لا تطبقها مباشرة.",
                    12f, StudioUi.MUTED
                ).apply { setPadding(dp(4), 0, dp(4), dp(4)) }
            )
        }
        return StudioUi.panelRoot(context, headerView, scroll, 270)
    }

    private var refreshOriginalCallback: (() -> Unit)? = null
    fun onRefreshOriginal(callback: () -> Unit) { refreshOriginalCallback = callback }
    private fun refreshOriginal() { refreshOriginalCallback?.invoke() }
}
