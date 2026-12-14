package com.tharunbirla.librecuts.studio

import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import com.tharunbirla.librecuts.R
import java.util.Locale
import kotlin.math.ln
import kotlin.math.pow

/**
 * لوحة أداة القص والمقاطع (1.6) لمقطع رئيسي محدد: قص دقيق بمنزلقات
 * و±إطار، سرعة 0.1–5x ومنحنى نقاط، عكس، تجميد، مستوى/كتم، قفل،
 * وإجراءات (تقسيم/تكرار/حذف/استبدال/إضافة). التعديلات عبر [Host]
 * حتى يبقى التراجع/المعاينة/الحفظ عند المضيف.
 */
/**
 * حدّا بقاء المصدر عند قصّ بدايته ونهايته (بهذا الترتيب).
 * الاتجاه بجهة التشغيل لا المصدر: قصّ بداية مصدر مقطع معكوس
 * يقصّ ذيل تشغيله (الباقي رأسه) والعكس؛ بلا عكس تبقى الجهتان.
 * مستخرجة لتُختبر الخريطة نفسها لا نصّها (CodeRabbit ج3).
 */
internal fun trimMinSpans(clip: VideoClip): Pair<Long, Long> =
    ClipMath.minRetainedSourceMs(clip, fromStart = !clip.reversed) to
        ClipMath.minRetainedSourceMs(clip, fromStart = clip.reversed)

class ClipPanel(private val context: Context, private val host: Host) {

    interface Host {
        fun currentProject(): StudioProject
        fun playheadMs(): Long
        fun beginEdit()
        /** تغيّر مقطع: reload=true يعيد تحميل معاينة المقاطع. */
        fun changedClips(reload: Boolean, resyncPreview: Boolean = false)
        fun endEdit()
        fun toast(message: String)
        fun closePanel()
        fun refreshClipPanel()
        /** split|duplicate|delete|replace|addAfter|addEnd|freeze|lock|extractAudio|moveEarlier|moveLater */
        fun clipAction(action: String, clip: VideoClip)
        fun pausePreview()
    }

    private fun dp(v: Int) = StudioUi.dp(context, v)

    private fun sectionTitle(text: String): View =
        StudioUi.tv(context, text, 14f, StudioUi.ORANGE, bold = true)
            .apply { setPadding(dp(4), dp(12), dp(4), dp(2)) }

    private fun note(text: String): View =
        StudioUi.tv(context, text, 12f, StudioUi.MUTED)
            .apply { setPadding(dp(4), dp(2), dp(4), dp(4)) }

    private fun chipRow(
        chips: List<Pair<String, () -> Unit>>, enabled: Boolean = true
    ): View {
        val row = StudioUi.row(context)
        chips.forEach { (label, action) ->
            row.addView(
                StudioUi.pill(context, label) {
                    if (enabled) action()
                    else host.toast("المقطع مقفل — افتح القفل أولاً")
                }.apply { alpha = if (enabled) 1f else 0.45f }
            )
        }
        return HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            addView(row)
        }
    }

    /** صف شرائح بتفعيل مستقل لكل شريحة (قفل يمنع التعديل لا الاستخراج). */
    private fun chipRowEnabled(
        chips: List<Triple<String, Boolean, () -> Unit>>
    ): View {
        val row = StudioUi.row(context)
        chips.forEach { (label, enabled, action) ->
            row.addView(
                StudioUi.pill(context, label) {
                    if (enabled) action()
                    else host.toast("المقطع مقفل — افتح القفل أولاً")
                }.apply { alpha = if (enabled) 1f else 0.45f }
            )
        }
        return HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            addView(row)
        }
    }

    private fun speedToProgress(speed: Float): Int =
        (1000.0 * ln(speed.coerceIn(0.1f, 5f) / 0.1) / ln(50.0)).toInt()
            .coerceIn(0, 1000)

    private fun progressToSpeed(progress: Int): Float =
        (0.1 * 50.0.pow(progress / 1000.0)).toFloat()
            .coerceIn(ClipMath.MIN_SPEED, ClipMath.MAX_SPEED)

    fun clipPanel(clip: VideoClip): View {
        val project = host.currentProject()
        val index = project.clips.indexOfFirst { it.id == clip.id }
        val column = StudioUi.column(context).apply {
            setPadding(dp(14), dp(8), dp(14), dp(16))
        }
        val scroll = android.widget.ScrollView(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(280)
            )
            addView(column)
        }

        // الترويسة
        val kind = when {
            clip.isImage -> "صورة"
            ClipMath.isFreeze(clip) -> "تجميد إطار"
            else -> "فيديو"
        }
        val dims = if (clip.width > 0 && clip.height > 0)
            " • ${clip.width}×${clip.height}" else ""
        val fpsText = if (clip.fps > 0f)
            " • " + String.format(Locale.US, "%.0f", clip.fps) + "fps" else ""
        val header = StudioUi.row(context)
        val texts = StudioUi.column(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
            )
        }
        texts.addView(
            StudioUi.tv(
                context,
                "مقطع ${index + 1} من ${project.clips.size} • ${clip.name}",
                16f, StudioUi.TEXT, bold = true
            ).apply {
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
            }
        )
        texts.addView(
            StudioUi.tv(
                context,
                "$kind • على الخط ${AudioMath.formatTime(clip.durationMs)}" +
                    if (!clip.isImage && !ClipMath.isFreeze(clip)) {
                        " من مصدر ${AudioMath.formatTime(clip.sourceDurationMs)}"
                    } else "",
                12f, StudioUi.MUTED
            ).apply { text = text.toString() + dims + fpsText }
        )
        header.addView(texts)
        header.addView(
            StudioUi.iconButton(context, R.drawable.ic_close_24, "إغلاق اللوحة والعودة للتحرير", 48) {
                host.closePanel()
            }
        )

        if (clip.locked) {
            column.addView(
                StudioUi.tv(
                    context, "المقطع مقفل — افتح القفل من الأسفل للتعديل.",
                    13f, StudioUi.YELLOW, bold = true
                ).apply { setPadding(dp(4), dp(8), dp(4), dp(2)) }
            )
        }
        val editable = !clip.locked

        // إجراءات سريعة
        column.addView(sectionTitle("إجراءات"))
        column.addView(
            chipRow(
                listOf(
                    "تقسيم عند رأس التشغيل" to { host.clipAction("split", clip) },
                    "تكرار" to { host.clipAction("duplicate", clip) },
                    "حذف" to { host.clipAction("delete", clip) },
                    "استبدال" to { host.clipAction("replace", clip) },
                    "إضافة بعده" to { host.clipAction("addAfter", clip) },
                    "نقل قبل السابق" to { host.clipAction("moveEarlier", clip) },
                    "نقل بعد التالي" to { host.clipAction("moveLater", clip) },
                    "إضافة في النهاية" to { host.clipAction("addEnd", clip) },
                    if (clip.locked) "فتح القفل" to { host.clipAction("lock", clip) }
                    else "قفل" to { host.clipAction("lock", clip) }
                )
            )
        )
        column.addView(
            note("اسحب شريط الفيديو للتنقل بين اللحظات، وحواف المقطع المحدد للقص، وزرّا النقل لترتيبه.")
        )

        if (clip.isImage || ClipMath.isFreeze(clip)) {
            // مدة عرض الصورة/التجميد
            column.addView(sectionTitle("مدة العرض"))
            // مدى المنزلق يغطي حد النموذج كله (صورة 120ث/تجميد 60ث
            // وحد أدنى 100ms): مدى 0.2-30ث القديم كان يقفز بمدة
            // أطول/أقصر عند أول لمس
            val maxDurMs = if (clip.isImage) ClipMath.MAX_IMAGE_MS
                else ClipMath.MAX_FREEZE_MS
            val durMax = ((maxDurMs - ClipMath.MIN_CLIP_MS) / 100L).toInt()
            column.addView(
                StudioUi.sliderRow(
                    context, "المدة", durMax,
                    ((clip.durationMs - ClipMath.MIN_CLIP_MS) / 100L)
                        .toInt().coerceIn(0, durMax),
                    format = {
                        String.format(
                            Locale.US, "%.1f ث",
                            (it * 100L + ClipMath.MIN_CLIP_MS) / 1000f
                        )
                    },
                    onStart = { host.beginEdit() },
                    onChange = { progress ->
                        val dur = progress * 100L + ClipMath.MIN_CLIP_MS
                        if (clip.isImage) ClipOps.setImageDuration(clip, dur)
                        else clip.freezeDurationMs = dur
                        host.changedClips(reload = false)
                    },
                    onStop = {
                        host.changedClips(reload = true)
                        host.endEdit()
                        host.refreshClipPanel()
                    },
                    enabled = editable
                ).root
            )
            if (ClipMath.isFreeze(clip)) {
                column.addView(
                    note(
                        "إطار مجمّد من «${clip.name}» عند " +
                            AudioMath.formatTime(clip.trimStartMs) +
                            " من المصدر، بلا صوت."
                    )
                )
            }
            return StudioUi.panelRoot(context, header, scroll, 280)
        }

        // قص دقيق
        column.addView(sectionTitle("القص الدقيق"))
        val sourceMs = clip.sourceDurationMs.coerceAtLeast(ClipMath.MIN_CLIP_MS)
        val trimMax = (sourceMs / 10L).toInt().coerceAtLeast(10)
        var trimStart = clip.trimStartMs
        var trimEnd = clip.trimStartMs + ClipMath.sourceLenMs(clip)
        // أصغر بقاء مصدر يبقي مدة الخط ≥ الحد الزمني بخريطة سرعة
        // الجزء الباقي: فرض 100ms مصدر كان يحبس مقطعاً بطيئاً
        // قصيراً (150ms عند ×0.1) فوق حدّه الزمني بكثير
        // الاتجاه بجهة التشغيل لا بجهة المصدر: قصّ بداية المصدر في
        // مقطع معكوس يقصّ ذيل التشغيل (الباقي رأسه) والعكس، كما
        // في setTrim/trimPlaybackSide؛ بلا عكس تبقى الجهتان كما هما
        val (minSpanFromStart, minSpanFromEnd) = trimMinSpans(clip)
        // لقطة المقطع عند بدء إيماءة القص: كل تحديث يُشتق منها لا
        // من الحالة المعدّلة، فإعادة المنزلق لموضعه الأصلي قبل
        // الإفلات تستعيد الكي فريم التي تجاوزها السحب بدل فقدها
        var trimGestureOriginal: VideoClip? = null
        fun beginTrimGesture() {
            trimGestureOriginal = clip.copy(
                speedPoints = clip.speedPoints.map { it.copy() }
                    .toMutableList(),
                motion = clip.motion?.deepCopy()
            )
        }
        fun applyTrim(reload: Boolean) {
            trimGestureOriginal?.let { original ->
                clip.trimStartMs = original.trimStartMs
                clip.trimEndMs = original.trimEndMs
                clip.speedPoints = original.speedPoints
                    .map { it.copy() }.toMutableList()
                clip.motion = original.motion?.deepCopy()
            }
            ClipOps.setTrim(project, clip.id, trimStart, trimEnd)
            host.changedClips(reload)
        }
        column.addView(
            StudioUi.sliderRow(
                context, "بداية القص", trimMax,
                (trimStart / 10L).toInt().coerceIn(0, trimMax),
                format = { AudioMath.formatTime(it * 10L) },
                onStart = {
                    host.pausePreview(); host.beginEdit(); beginTrimGesture()
                },
                onChange = { progress ->
                    trimStart = minOf(
                        progress * 10L, trimEnd - minSpanFromStart
                    ).coerceAtLeast(0L)
                    applyTrim(reload = false)
                },
                onStop = {
                    applyTrim(reload = true)
                    trimGestureOriginal = null
                    host.endEdit()
                    host.refreshClipPanel()
                },
                enabled = editable
            ).root
        )
        column.addView(
            StudioUi.sliderRow(
                context, "نهاية القص", trimMax,
                (trimEnd / 10L).toInt().coerceIn(0, trimMax),
                format = { AudioMath.formatTime(it * 10L) },
                onStart = {
                    host.pausePreview(); host.beginEdit(); beginTrimGesture()
                },
                onChange = { progress ->
                    trimEnd = maxOf(
                        progress * 10L, trimStart + minSpanFromEnd
                    ).coerceAtMost(sourceMs)
                    applyTrim(reload = false)
                },
                onStop = {
                    applyTrim(reload = true)
                    trimGestureOriginal = null
                    host.endEdit()
                    host.refreshClipPanel()
                },
                enabled = editable
            ).root
        )
        val frameMs = if (clip.fps > 0f) (1000f / clip.fps).toLong()
            .coerceAtLeast(1L) else 33L
        column.addView(
            chipRow(
                listOf(
                    "البداية −إطار" to {
                        host.beginEdit()
                        trimStart = (trimStart - frameMs).coerceAtLeast(0L)
                        applyTrim(reload = true)
                        host.endEdit()
                        host.refreshClipPanel()
                    },
                    "البداية +إطار" to {
                        host.beginEdit()
                        trimStart = minOf(
                            trimStart + frameMs, trimEnd - minSpanFromStart
                        )
                        applyTrim(reload = true)
                        host.endEdit()
                        host.refreshClipPanel()
                    },
                    "النهاية −إطار" to {
                        host.beginEdit()
                        trimEnd = maxOf(
                            trimEnd - frameMs, trimStart + minSpanFromEnd
                        )
                        applyTrim(reload = true)
                        host.endEdit()
                        host.refreshClipPanel()
                    },
                    "النهاية +إطار" to {
                        host.beginEdit()
                        trimEnd = (trimEnd + frameMs).coerceAtMost(sourceMs)
                        applyTrim(reload = true)
                        host.endEdit()
                        host.refreshClipPanel()
                    }
                ),
                enabled = editable
            )
        )
        if (clip.fps <= 0f) {
            column.addView(
                note("معدل إطارات المصدر غير معروف: خطوة الإطار تقريبية (33ms).")
            )
        }

        // السرعة
        column.addView(sectionTitle("السرعة"))
        val curveMode = clip.speedPoints.size >= 2
        if (!curveMode) {
            // كي فريم بداية الإيماءة ومدتها: كل تحديث يعيد توقيتها
            // من الأصل كما يفعل زر السرعة الجاهز عبر ClipOps.setSpeed،
            // لا يتركها عند إزاحتها القديمة داخل مدة أقصر، ولا
            // يركّب القياس على قياس سابق أثناء السحب
            var speedGestureDurationMs = clip.durationMs
            var speedGestureKeyframes: List<ClipKeyframe>? = null
            // مدة الكاميرا الأصلية أيضاً: clampCameraDuration عند
            // سرعة عالية يقصّها على مدة أقصر، وبلا استعادتها قبل
            // كل تحديث لا تعود عند الرجوع لسرعة البداية
            var speedGestureCameraDurationMs =
                clip.motion?.cameraDurationMs ?: 0L
            column.addView(
                StudioUi.sliderRow(
                    context, "سرعة المقطع", 1000, speedToProgress(clip.speed),
                    format = { ClipMath.formatSpeed(progressToSpeed(it)) },
                    onStart = {
                        host.beginEdit()
                        speedGestureDurationMs = clip.durationMs
                        speedGestureKeyframes = clip.motion?.keyframes
                            ?.map { it.copy() }
                        speedGestureCameraDurationMs =
                            clip.motion?.cameraDurationMs ?: 0L
                    },
                    onChange = { progress ->
                        clip.speed = progressToSpeed(progress)
                        val originalKeyframes = speedGestureKeyframes
                        if (originalKeyframes != null) {
                            clip.motion?.keyframes = originalKeyframes
                                .map { it.copy() }.toMutableList()
                            // استعد مدة الكاميرا الأصلية قبل القصّ:
                            // عند ×2 تُقصّ على المدة الأقصر، وعند
                            // الرجوع لسرعة البداية تعود كاملة
                            clip.motion?.cameraDurationMs =
                                speedGestureCameraDurationMs
                            MotionOps.scaleKeyframes(
                                clip, speedGestureDurationMs, clip.durationMs
                            )
                            MotionOps.clampCameraDuration(clip)
                        }
                        host.changedClips(reload = false)
                    },
                    onStop = {
                        // إطار المعاينة عند رأس التشغيل يتبع خريطة
                        // السرعة الجديدة فوراً لا عند التشغيل التالي
                        host.changedClips(reload = false, resyncPreview = true)
                        host.endEdit()
                        host.refreshClipPanel()
                    },
                    enabled = editable
                ).root
            )
            column.addView(
                chipRow(
                    listOf(0.25f, 0.5f, 1f, 2f, 4f).map { preset ->
                        ClipMath.formatSpeed(preset) to {
                            host.beginEdit()
                            ClipOps.setSpeed(project, clip.id, preset)
                            host.changedClips(reload = false, resyncPreview = true)
                            host.endEdit()
                            host.refreshClipPanel()
                        }
                    },
                    enabled = editable
                )
            )
        }
        column.addView(
            StudioUi.tv(context, "منحنى سرعة", 13f, StudioUi.TEXT, bold = true)
                .apply { setPadding(dp(4), dp(8), dp(4), dp(2)) }
        )
        column.addView(
            chipRow(
                ClipOps.CURVE_PRESETS.map { (name, speeds) ->
                    name to {
                        host.beginEdit()
                        ClipOps.setSpeedCurve(
                            project, clip.id, ClipOps.curvePresetPoints(speeds)
                        )
                        host.changedClips(reload = false, resyncPreview = true)
                        host.endEdit()
                        host.refreshClipPanel()
                    }
                } + listOf(
                    "منحنى مخصص" to {
                        host.beginEdit()
                        val base = if (curveMode) {
                            listOf(0f, 0.25f, 0.5f, 0.75f, 1f).map { u ->
                                ClipMath.speedAtU(clip, u.toDouble())
                            }
                        } else List(5) { clip.speed }
                        ClipOps.setSpeedCurve(
                            project, clip.id, ClipOps.curvePresetPoints(base)
                        )
                        host.changedClips(reload = false, resyncPreview = true)
                        host.endEdit()
                        host.refreshClipPanel()
                    }
                ),
                enabled = editable
            )
        )
        column.addView(
            note("نقاط المنحنى عند 0% و25% و50% و75% و100% من المقطع، والسرعة بينها تتغير تدريجياً.")
        )
        if (curveMode) {
            val us = listOf(0f, 0.25f, 0.5f, 0.75f, 1f)
            val speeds = us.map { ClipMath.speedAtU(clip, it.toDouble()) }
                .toMutableList()
            us.forEachIndexed { i, u ->
                column.addView(
                    StudioUi.sliderRow(
                        context,
                        "نقطة ${i + 1} (${(u * 100).toInt()}%)",
                        1000, speedToProgress(speeds[i]),
                        format = { ClipMath.formatSpeed(progressToSpeed(it)) },
                        onStart = { host.beginEdit() },
                        onChange = { progress ->
                            speeds[i] = progressToSpeed(progress)
                            ClipOps.setSpeedCurve(
                                project, clip.id,
                                ClipOps.curvePresetPoints(speeds)
                            )
                            host.changedClips(reload = false)
                        },
                        onStop = {
                            host.changedClips(reload = false, resyncPreview = true)
                            host.endEdit()
                            host.refreshClipPanel()
                        },
                        enabled = editable
                    ).root
                )
            }
            column.addView(
                chipRow(
                    listOf(
                        "إزالة المنحنى (سرعة ثابتة)" to {
                            host.beginEdit()
                            // سرعة متوسطة تحفظ مدة المقطع: سرعة
                            // المنتصف كانت تقفز بالمدة فجأة
                            val avg = if (clip.durationMs > 0L) {
                                (ClipMath.sourceLenMs(clip).toFloat() /
                                    clip.durationMs).coerceIn(
                                        ClipMath.MIN_SPEED, ClipMath.MAX_SPEED
                                    )
                            } else 1f
                            ClipOps.setSpeed(project, clip.id, avg)
                            host.changedClips(reload = false, resyncPreview = true)
                            host.endEdit()
                            host.refreshClipPanel()
                        }
                    ),
                    enabled = editable
                )
            )
        }
        column.addView(
            note(
                "الصوت يتبع السرعة بمعالجة atempo تحفظ النغمة حتى ×0.10 و×5.00؛ " +
                    "عند التطرف قد تقل جودة الصوت."
            )
        )

        // عكس وتجميد
        column.addView(sectionTitle("العكس والتجميد"))
        column.addView(
            chipRow(
                listOf(
                    if (clip.reversed) "إلغاء العكس" to {
                        host.beginEdit()
                        clip.reversed = false
                        host.changedClips(reload = true)
                        host.endEdit()
                        host.refreshClipPanel()
                    } else "عكس المقطع" to {
                        host.beginEdit()
                        clip.reversed = true
                        host.changedClips(reload = true)
                        host.endEdit()
                        host.refreshClipPanel()
                    },
                    "تجميد إطار عند رأس التشغيل" to {
                        host.clipAction("freeze", clip)
                    }
                ),
                enabled = editable
            )
        )
        if (clip.reversed) {
            column.addView(
                note(
                    "المعاينة العكسية خطوية وصامتة (المشغّل لا يعكس)، " +
                        "والتصدير يعكس الصورة والصوت فعلاً. عكس مقطع طويل " +
                        "يستهلك ذاكرة كبيرة عند التصدير — قصّره أولاً إن أمكن."
                )
            )
        }

        // صوت المقطع
        column.addView(sectionTitle("صوت المقطع"))
        if (!clip.hasAudio) {
            column.addView(note("لا صوت أصلي في هذا المقطع."))
        } else {
            column.addView(
                StudioUi.sliderRow(
                    context, "مستوى صوت المقطع", 200,
                    (clip.volume * 100).toInt().coerceIn(0, 200),
                    format = { "$it%" },
                    onStart = { host.beginEdit() },
                    onChange = { progress ->
                        clip.volume = progress / 100f
                        if (progress > 0) clip.muted = false
                        host.changedClips(reload = false)
                    },
                    onStop = { host.endEdit() },
                    enabled = editable
                ).root
            )
            column.addView(
                chipRowEnabled(
                    listOf(
                        Triple(
                            if (clip.muted) "إلغاء الكتم" else "كتم المقطع",
                            editable
                        ) {
                            host.beginEdit()
                            clip.muted = !clip.muted
                            host.changedClips(reload = false)
                            host.endEdit()
                            host.refreshClipPanel()
                        },
                        // غير معدِّلة للمقطع: القفل لا يمنعها
                        Triple("الصوت الأصلي العام والخفض", true) {
                            host.clipAction("originalAudio", clip)
                        },
                        Triple("استخراج صوت المقطع", true) {
                            host.clipAction("extractAudio", clip)
                        }
                    )
                )
            )
        }
        return StudioUi.panelRoot(context, header, scroll, 280)
    }
}
