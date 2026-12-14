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
 * لوحة المؤثرات وحركة الكاميرا وكي فريم المقطع (2.3):
 * كاميرا جاهزة بقوة ومدة، مؤثر مرئي وصفي بقوة 0–100% مع
 * ملاحظة صدق لكل مؤثر تقريبي، وكي فريم يدوي (موضع/حجم/
 * دوران/شفافية) عند رأس التشغيل بعلامات قابلة للسحب على
 * المقطع. نطاق المحدد/الكل للكاميرا والمؤثر، والكي فريم
 * للمحدد فقط، وإعادة تعيين، والقفل يُحترم دائماً. ترويسة
 * ثابتة وإغلاق 48dp كقواعد تنقّل 2.0.
 */
class MotionPanel(private val context: Context, private val host: Host) {

    interface Host {
        fun currentProject(): StudioProject
        fun playheadMs(): Long
        fun beginEdit()
        /** تغيّرت حركة/مؤثر/كي فريم: معاينة وشارة وحفظ. */
        fun changedMotion()
        fun endEdit()
        fun toast(message: String)
        fun closePanel()
        fun refreshMotionPanel()
        /** نقل التحديد واللوحة لمقطع آخر (السابق/التالي). */
        fun selectMotionClip(clip: VideoClip)
        /** بحث لزمن مشروع (كي فريم سابق/التالي). */
        fun seekTo(ms: Long)
        /** معاينة المقطع من بدايته حتى نهايته. */
        fun previewClip(clip: VideoClip)
    }

    /** نطاق الكاميرا/المؤثر: false المحدد، true كل غير المقفل. */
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

    fun motionPanel(clip: VideoClip): View {
        val project = host.currentProject()
        val index = project.clips.indexOfFirst { it.id == clip.id }
        val displayClip = if (scopeAll && clip.locked) {
            project.clips.firstOrNull { !it.locked } ?: clip
        } else clip
        val motion = MotionMath.motionOf(displayClip)
        val editable = MotionOps.editableCount(project, clip, scopeAll) > 0
        val lockedCount = project.clips.count { it.locked }
        val clipStart = if (index >= 0) project.clipStartMs(index) else 0L
        val playheadOffset = host.playheadMs() - clipStart
        val playheadInside = playheadOffset in 0..clip.durationMs
        val kfOffset = playheadOffset.coerceIn(0L, clip.durationMs)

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
                "حركة ومؤثرات • مقطع ${index + 1} من ${project.clips.size}",
                16f, StudioUi.TEXT, bold = true
            ).apply { maxLines = 1 }
        )
        texts.addView(
            StudioUi.tv(
                context,
                "$kind • ${clip.name} • " +
                    MotionMath.cameraById(motion.camera).name +
                    " • " + MotionMath.effectById(motion.effect).name,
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

        // النطاق + السابق/التالي + معاينة
        val scopeRow = StudioUi.row(context).apply {
            setPadding(0, dp(8), 0, 0)
        }
        scopeRow.addView(choicePill("المحدد فقط", !scopeAll) {
            scopeAll = false
            host.refreshMotionPanel()
        })
        scopeRow.addView(choicePill("كل المقاطع", scopeAll) {
            scopeAll = true
            host.refreshMotionPanel()
        })
        if (project.clips.size > 1) {
            scopeRow.addView(StudioUi.pill(context, "السابق") {
                val prev = project.clips.getOrNull(index - 1)
                    ?: project.clips.last()
                host.selectMotionClip(prev)
            })
            scopeRow.addView(StudioUi.pill(context, "التالي") {
                val next = project.clips.getOrNull(index + 1)
                    ?: project.clips.first()
                host.selectMotionClip(next)
            })
        }
        scopeRow.addView(StudioUi.pill(context, "معاينة المقطع") {
            host.previewClip(clip)
        })
        column.addView(scrollRow(scopeRow))
        if (scopeAll) {
            column.addView(note(
                "الكاميرا والمؤثر يطبّقان على كل المقاطع غير المقفلة" +
                    if (lockedCount > 0) {
                        " ($lockedCount مقفل يُتخطى)."
                    } else "."
            ))
        }

        fun lockedToast(): Boolean {
            if (editable) return false
            host.toast("المقطع مقفل — افتح القفل أولاً")
            return true
        }

        // ---------- حركة الكاميرا ----------
        column.addView(sectionTitle("حركة الكاميرا"))
        val cameraRow = StudioUi.row(context)
        MotionMath.CAMERAS.forEach { camera ->
            cameraRow.addView(
                choicePill(camera.name, motion.camera == camera.id) {
                    if (lockedToast()) return@choicePill
                    if (motion.camera == camera.id) return@choicePill
                    host.beginEdit()
                    MotionOps.targetMotions(project, clip, scopeAll)
                        .forEach { it.camera = camera.id }
                    host.changedMotion()
                    host.endEdit()
                    host.refreshMotionPanel()
                    // حركة الكاميرا عند بداية المقطع متوقفاً لا
                    // تُرى (2.8): شغّل معاينة المقطع فوراً
                    if (camera.id != "none") host.previewClip(clip)
                }
            )
        }
        column.addView(scrollRow(cameraRow))
        column.addView(sliderRowOf(
            "قوة الحركة", (motion.cameraStrength * 100).roundToInt(),
            0, 100, { "$it%" }, editable
        ) { v ->
            MotionOps.targetMotions(project, clip, scopeAll)
                .forEach { it.cameraStrength = v / 100f }
        })
        column.addView(sliderRowOf(
            "مدة الحركة",
            (motion.cameraDurationMs / 100L).toInt().coerceIn(0, 100),
            0, 100,
            { if (it == 0) "كامل المقطع" else "${it / 10.0} ث" },
            editable
        ) { v ->
            MotionOps.targetMotions(project, clip, scopeAll)
                .forEach { it.cameraDurationMs = v * 100L }
        })
        column.addView(note(
            "الحركة تتقدم بنعومة ثم تثبت على وضعها الأخير إن " +
                "كانت مدتها أقصر من المقطع (حتى 10 ثوانٍ أو " +
                "كامل المقطع)، وتُقصّ على مدة المقطع إن كانت " +
                "أطول منه، وتُركّب فوق وضع الكي فريم."
        ))

        // ---------- المؤثر المرئي ----------
        column.addView(sectionTitle("مؤثر مرئي"))
        val effectRow = StudioUi.row(context)
        MotionMath.EFFECTS.forEach { effect ->
            effectRow.addView(
                choicePill(effect.name, motion.effect == effect.id) {
                    if (lockedToast()) return@choicePill
                    if (motion.effect == effect.id) return@choicePill
                    host.beginEdit()
                    MotionOps.targetMotions(project, clip, scopeAll)
                        .forEach { it.effect = effect.id }
                    host.changedMotion()
                    host.endEdit()
                    host.refreshMotionPanel()
                    if (effect.id != "none") host.previewClip(clip)
                }
            )
        }
        column.addView(scrollRow(effectRow))
        column.addView(sliderRowOf(
            "قوة المؤثر", (motion.effectStrength * 100).roundToInt(),
            0, 100, { "$it%" }, editable
        ) { v ->
            MotionOps.targetMotions(project, clip, scopeAll)
                .forEach { it.effectStrength = v / 100f }
        })
        val effectNote = MotionMath.effectById(motion.effect).note
        if (effectNote.isNotEmpty()) column.addView(note(effectNote))

        // تطبيق/إعادة تعيين
        val actionRow = StudioUi.row(context)
        actionRow.addView(StudioUi.pill(context, "تطبيق على الكل") {
            // نطاق الكل مع محدد مقفل: المصدر مقطع العرض
            // (أول غير مقفل) لا زر ميت رغم وجود قابل للتعديل
            val source = if (scopeAll) displayClip else clip
            if (source.locked) {
                host.toast("المقطع مقفل — افتح القفل أولاً")
                return@pill
            }
            host.beginEdit()
            val count = MotionOps.applyCameraEffectToAll(
                project, source.id
            )
            host.changedMotion()
            host.endEdit()
            host.toast(
                if (count > 0) {
                    "طُبّقت الكاميرا والمؤثر على $count مقطعاً " +
                        "(الكي فريم لا يُنسخ)"
                } else "كل المقاطع مطابقة أصلاً أو مقفلة"
            )
            host.refreshMotionPanel()
        })
        actionRow.addView(StudioUi.pill(context, "إعادة تعيين") {
            if (lockedToast()) return@pill
            host.beginEdit()
            val count = MotionOps.reset(
                project, clip, scopeAll, keyframesToo = false
            )
            host.changedMotion()
            host.endEdit()
            host.toast(
                if (count > 0) "أُعيد تعيين الكاميرا والمؤثر"
                else "لا شيء لإعادة تعيينه"
            )
            host.refreshMotionPanel()
        })
        actionRow.addView(StudioUi.pill(context, "تصفير الكل") {
            if (lockedToast()) return@pill
            host.beginEdit()
            val count = MotionOps.reset(
                project, clip, scopeAll, keyframesToo = true
            )
            host.changedMotion()
            host.endEdit()
            host.toast(
                if (count > 0) "حُذفت الحركة والمؤثر والكي فريم"
                else "لا شيء لتصفيره"
            )
            host.refreshMotionPanel()
        })
        column.addView(scrollRow(actionRow))

        // ---------- كي فريم المقطع ----------
        column.addView(sectionTitle("كي فريم المقطع (المحدد فقط)"))
        val kfCount = clip.motion?.keyframes?.size ?: 0
        column.addView(note(
            if (kfCount == 0) {
                "لا نقاط بعد. حرّك رأس التشغيل داخل المقطع ثم " +
                    "أضف نقطة أو حرّك منزلقات الوضع فتُنشأ عندها."
            } else {
                "$kfCount نقطة ◆ على المقطع — اسحبها على الخط " +
                    "الزمني، والوضع يستوفى خطياً بينها."
            }
        ))
        if (!playheadInside) {
            column.addView(note(
                "رأس التشغيل خارج هذا المقطع: منزلقات الوضع " +
                    "تعمل عند أقرب حافة منه."
            ))
            column.addView(StudioUi.pill(context, "اذهب للمقطع") {
                host.seekTo(clipStart + minOf(10L, clip.durationMs / 2))
                host.refreshMotionPanel()
            })
        }
        val kfRow = StudioUi.row(context)
        kfRow.addView(StudioUi.pill(context, "إضافة عند رأس التشغيل") {
            if (clip.locked) {
                host.toast("المقطع مقفل — افتح القفل أولاً")
                return@pill
            }
            host.beginEdit()
            MotionOps.upsertKeyframe(clip, kfOffset)
            host.changedMotion()
            host.endEdit()
            host.toast("أُضيفت نقطة كي فريم ◆ — اسحبها على المقطع")
            host.refreshMotionPanel()
        })
        kfRow.addView(StudioUi.pill(context, "حذف القريبة") {
            if (clip.locked) {
                host.toast("المقطع مقفل — افتح القفل أولاً")
                return@pill
            }
            host.beginEdit()
            val removed = MotionOps.deleteKeyframeNear(clip, kfOffset)
            host.changedMotion()
            host.endEdit()
            host.toast(
                if (removed) "حُذفت النقطة القريبة"
                else "لا نقطة قريبة من رأس التشغيل"
            )
            host.refreshMotionPanel()
        })
        kfRow.addView(StudioUi.pill(context, "السابقة") {
            val prev = MotionOps.neighborKeyframe(
                clip, kfOffset, forward = false
            )
            if (prev == null) {
                host.toast("لا كي فريم قبل رأس التشغيل")
            } else {
                host.seekTo(clipStart + prev)
                host.refreshMotionPanel()
            }
        })
        kfRow.addView(StudioUi.pill(context, "التالية") {
            val next = MotionOps.neighborKeyframe(
                clip, kfOffset, forward = true
            )
            if (next == null) {
                host.toast("لا كي فريم بعد رأس التشغيل")
            } else {
                host.seekTo(clipStart + next)
                host.refreshMotionPanel()
            }
        })
        if (kfCount > 0) {
            kfRow.addView(StudioUi.pill(context, "حذف كل النقاط") {
                if (clip.locked) {
                    host.toast("المقطع مقفل — افتح القفل أولاً")
                    return@pill
                }
                host.beginEdit()
                MotionOps.clearKeyframes(clip)
                host.changedMotion()
                host.endEdit()
                host.toast("حُذفت كل نقاط الكي فريم")
                host.refreshMotionPanel()
            })
        }
        column.addView(scrollRow(kfRow))

        val pose = MotionMath.keyframePose(clip, kfOffset)
        val poseEditable = !clip.locked
        // إزاحة حية عند كل تعديل: رأس التشغيل قد يتحرك
        // واللوحة مفتوحة فلا تكتب المنزلقات في نقطة قديمة
        fun liveOffset(): Long {
            val idx = project.clips.indexOfFirst { it.id == clip.id }
            if (idx < 0) return kfOffset
            return (host.playheadMs() - project.clipStartMs(idx))
                .coerceIn(0L, clip.durationMs)
        }
        val syncs = mutableListOf<() -> Unit>()
        fun poseSlider(
            label: String, value: Int, min: Int, max: Int,
            format: (Int) -> String,
            valueOf: (MotionMath.Pose) -> Int,
            setter: (ClipKeyframe, Int) -> Unit
        ): View {
            // إزاحة السحب تُلتقط عند بدئه: رأس تشغيل يتحرك
            // أثناء سحب منزلق كان يزرع نقطة كي فريم كل 60ms
            // على طول الطريق بدل تحرير نقطة واحدة
            var dragOffset: Long? = null
            val row = sliderInternal(
                label, value, min, max, format, poseEditable,
                refreshOnStop = true,
                onStartExtra = { dragOffset = liveOffset() }
            ) { v ->
                MotionOps.editPoseChannel(
                    clip, dragOffset ?: liveOffset()
                ) {
                    setter(it, v)
                }
            }
            syncs += {
                val current = valueOf(
                    MotionMath.keyframePose(clip, liveOffset())
                ).coerceIn(min, max)
                row.seekBar.progress = current - min
                row.valueView.text = format(current)
            }
            return row.root
        }
        column.addView(poseSlider(
            "موضع أفقي", (pose.xFrac * 100).roundToInt(),
            -50, 150, { "$it%" },
            { (it.xFrac * 100).roundToInt() }
        ) { kf, v -> kf.xFrac = v / 100f })
        column.addView(poseSlider(
            "موضع عمودي", (pose.yFrac * 100).roundToInt(),
            -50, 150, { "$it%" },
            { (it.yFrac * 100).roundToInt() }
        ) { kf, v -> kf.yFrac = v / 100f })
        column.addView(poseSlider(
            "حجم", (pose.scale * 100).roundToInt(),
            10, 300, { "$it%" },
            { (it.scale * 100).roundToInt() }
        ) { kf, v -> kf.scale = v / 100f })
        column.addView(poseSlider(
            "دوران", pose.rotationDeg.roundToInt(),
            -360, 360, { "$it°" },
            { it.rotationDeg.roundToInt() }
        ) { kf, v -> kf.rotationDeg = v.toFloat() })
        column.addView(poseSlider(
            "شفافية", (pose.opacity * 100).roundToInt(),
            0, 100, { "$it%" },
            { (it.opacity * 100).roundToInt() }
        ) { kf, v -> kf.opacity = v / 100f })
        if (pose.opacity <= 0.001f) {
            column.addView(
                StudioUi.tv(
                    context,
                    "تحذير: الشفافية صفر عند رأس التشغيل — " +
                        "المقطع غير مرئي هناك فوق الخلفية.",
                    13f, StudioUi.YELLOW, bold = true
                ).apply { setPadding(dp(4), dp(4), dp(4), dp(2)) }
            )
        }
        column.addView(note(
            "الوضع يحرّك الإطار المؤلَّف كله فوق خلفية صلبة " +
                "(لون خلفية الإطار إن كانت صلبة وإلا سوداء). " +
                "تقسيم مقطع بحركة كاميرا كاملة يبدأ الحركة من " +
                "جديد في النصف الأيمن، وتكبير شديد على دقة " +
                "عالية قد يُسقّف وسيطه في التصدير. معاينة " +
                "مؤثر الصورة الثابتة مخبوزة تقريبياً، والتصدير " +
                "يطبّق الحركة والمؤثر دائماً ولو تعذّرت معاينة GL."
        ))

        poseSyncActions = syncs
        return StudioUi.panelRoot(context, header, scroll, 290)
    }

    // مزامنة منزلقات الوضع مع رأس التشغيل دون إعادة بناء اللوحة
    private var poseSyncActions: List<() -> Unit> = emptyList()

    fun syncPoseSliders() {
        poseSyncActions.forEach { it() }
    }

    private fun sliderRowOf(
        label: String,
        value: Int,
        min: Int,
        max: Int,
        format: (Int) -> String,
        enabled: Boolean,
        refreshOnStop: Boolean = false,
        setter: (Int) -> Unit
    ): View {
        return sliderInternal(
            label, value, min, max, format, enabled,
            refreshOnStop, setter = setter
        ).root
    }

    private fun sliderInternal(
        label: String,
        value: Int,
        min: Int,
        max: Int,
        format: (Int) -> String,
        enabled: Boolean,
        refreshOnStop: Boolean = false,
        onStartExtra: () -> Unit = {},
        setter: (Int) -> Unit
    ): StudioUi.SliderRow {
        val row = StudioUi.sliderRow(
            context, label,
            max = max - min,
            value = value - min,
            format = { format(it + min) },
            onStart = {
                onStartExtra()
                host.beginEdit()
            },
            onChange = { progress ->
                setter(progress + min)
                host.changedMotion()
            },
            onStop = {
                host.endEdit()
                if (refreshOnStop) host.refreshMotionPanel()
            },
            enabled = enabled
        )
        return row
    }
}
