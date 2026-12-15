package com.tharunbirla.librecuts.studio

import kotlin.math.abs
import kotlin.math.max

/**
 * عمليات تعديل نقية على كتل النص (تقسيم/تكرار/قص/كي فريم/تحرير وضع) —
 * قابلة لاختبار وحدة. التراجع مسؤولية الواجهة (لقطات JSON).
 */
object TextOps {

    const val MIN_TEXT_MS = 200L

    fun newText(atMs: Long, projectDurationMs: Long): TextItem {
        var start = max(0L, atMs)
        var duration = 3000L
        val remaining = projectDurationMs - start
        if (remaining < 1000L && projectDurationMs > 3000L) {
            // عند نهاية المشروع أو بعدها: ضع الكتلة منتهية عند النهاية
            // بدل تمديد المشروع بذيل إطار مجمّد بعد آخر مقطع
            start = max(0L, projectDurationMs - 3000L)
        } else if (remaining >= 1000L) {
            duration = minOf(3000L, remaining)
        } else if (projectDurationMs in 1..3000L) {
            // مشروع قصير ورأس التشغيل عند/بعد نهايته: داخل المشروع كله
            start = 0L
            duration = projectDurationMs
        }
        return TextItem(
            text = "نص جديد",
            startMs = start,
            durationMs = duration,
            xFrac = 0.5f,
            yFrac = 0.78f,
            sizeFrac = 0.055f
        )
    }

    /**
     * تقسيم كتلة نص عند زمن خط زمني داخلها. الكي فريم تُوزع وتُزرع نقطة عند
     * القطع بقيمتها المستوفاة حتى لا يقفز الوضع؛ حركة الدخول تبقى لليسار
     * وحركة الخروج لليمين.
     */
    fun splitText(project: StudioProject, textId: String, atMs: Long): TextItem? {
        val item = project.textById(textId) ?: return null
        if (item.locked) return null
        val offset = atMs - item.startMs
        if (offset < MIN_TEXT_MS || offset > item.durationMs - MIN_TEXT_MS) return null

        val poseAtCut = TextMath.basePoseAt(item, offset)
        val right = item.copy(
            id = newId(),
            startMs = atMs,
            durationMs = item.durationMs - offset,
            animIn = "none",
            keyframes = item.keyframes
                .filter { it.offsetMs > offset }
                .map { it.copy(offsetMs = it.offsetMs - offset) }
                .toMutableList()
        )
        if (item.keyframes.isNotEmpty()) {
            right.keyframes.add(0, keyframeOf(0L, poseAtCut))
        }
        item.durationMs = offset
        item.animOut = "none"
        item.keyframes = item.keyframes.filter { it.offsetMs < offset }.toMutableList()
        if (right.keyframes.isNotEmpty()) {
            item.keyframes.add(keyframeOf(offset, poseAtCut))
        }
        val idx = project.textItems.indexOf(item)
        project.textItems.add(idx + 1, right)
        project.normalize()
        return right
    }

    /** تكرار كتلة نص مباشرة بعد نهايتها (نسخة عميقة للكي فريم، بلا قفل). */
    fun duplicateText(project: StudioProject, textId: String): TextItem? {
        val item = project.textById(textId) ?: return null
        if (item.locked) return null
        val copy = item.copy(
            id = newId(),
            startMs = item.endMs,
            locked = false,
            keyframes = item.keyframes.map { it.copy() }.toMutableList()
        )
        project.textItems.add(copy)
        project.normalize()
        return copy
    }

    /** قص حواف كتلة نص بسحب: بداية/نهاية خط زمني جديدتان. الكي فريم تتحرك مع البداية. */
    fun trimText(
        project: StudioProject, textId: String,
        newStartMs: Long, newEndMs: Long
    ): Boolean {
        val item = project.textById(textId) ?: return false
        if (item.locked) return false
        // قصّ الحافة المتحركة فقط: لا تتجاوز الحافة الأخرى ولا تمدّها
        var start = max(0L, newStartMs)
        var end = newEndMs
        if (newEndMs == item.endMs && newStartMs != item.startMs) {
            start = minOf(start, item.endMs - MIN_TEXT_MS).coerceAtLeast(0L)
            end = item.endMs
        } else {
            end = max(start + MIN_TEXT_MS, newEndMs)
        }
        val deltaStart = start - item.startMs
        val oldDuration = item.durationMs
        val newDuration = end - start
        val hadKeyframes = item.keyframes.isNotEmpty()
        // وضعا حدّي القص قبل التعديل: زرعهما كي فريم يمنع قفز الوضع عندما
        // يبتلع القص نقاطاً أو يقطع استيفاءً (كان النص يقفز لقيمه الأساسية)
        val leftPose = if (hadKeyframes && deltaStart > 0L) {
            TextMath.basePoseAt(item, deltaStart)
        } else null
        val rightCutOffset = deltaStart + newDuration
        val rightPose = if (hadKeyframes && rightCutOffset < oldDuration) {
            TextMath.basePoseAt(item, rightCutOffset)
        } else null
        item.startMs = start
        item.durationMs = newDuration
        if (hadKeyframes) {
            item.keyframes = item.keyframes
                .map { it.copy(offsetMs = it.offsetMs - deltaStart) }
                .filter { it.offsetMs in 0..item.durationMs }
                .toMutableList()
            if (leftPose != null) {
                item.keyframes.removeAll { it.offsetMs == 0L }
                item.keyframes.add(0, keyframeOf(0L, leftPose))
            }
            if (rightPose != null) {
                item.keyframes.removeAll { it.offsetMs == item.durationMs }
                item.keyframes.add(keyframeOf(item.durationMs, rightPose))
            }
            item.keyframes.sortBy { it.offsetMs }
        }
        project.normalize()
        return true
    }

    /**
     * تغيير مدة الكتلة من منزلق اللوحة مع الحفاظ على الوضع عند حد القص:
     * تقصير يبتلع كي فريم يزرع نقطة عند النهاية الجديدة بدل قفز الوضع.
     */
    fun setDuration(item: TextItem, newDurationMs: Long) {
        val target = newDurationMs.coerceIn(MIN_TEXT_MS, 600_000L)
        val rightPose = if (item.keyframes.isNotEmpty() && target < item.durationMs) {
            TextMath.basePoseAt(item, target)
        } else null
        item.durationMs = target
        if (item.keyframes.isNotEmpty()) {
            item.keyframes = item.keyframes
                .filter { it.offsetMs <= target }.toMutableList()
            if (rightPose != null) {
                item.keyframes.removeAll { it.offsetMs == target }
                item.keyframes.add(keyframeOf(target, rightPose))
                item.keyframes.sortBy { it.offsetMs }
            }
        }
    }

    /**
     * تثبيت إزاحة كي فريم أثناء سحبها على الخط الزمني بين جارتيها.
     * إن كانت الجارتان أقرب من ضعف الهامش (نقاط متجاورة) تبقى النقطة
     * مكانها بدل عبور جارتها وكسر ترتيب الفهارس أثناء السحب.
     */
    fun clampKeyframeOffset(
        offsetsMs: List<Long>, index: Int, desiredMs: Long,
        durationMs: Long, marginMs: Long = 50L
    ): Long {
        val current = offsetsMs.getOrNull(index) ?: return desiredMs
        val low = max(0L, (offsetsMs.getOrNull(index - 1) ?: -marginMs) + marginMs)
        val high = minOf(durationMs, (offsetsMs.getOrNull(index + 1) ?: (durationMs + marginMs)) - marginMs)
        if (low > high) return current
        return desiredMs.coerceIn(low, high)
    }

    fun moveText(project: StudioProject, textId: String, newStartMs: Long): Boolean {
        val item = project.textById(textId) ?: return false
        if (item.locked) return false
        item.startMs = max(0L, newStartMs)
        project.normalize()
        return true
    }

    fun keyframeOf(offsetMs: Long, pose: TextMath.Pose): TextKeyframe = TextKeyframe(
        offsetMs = offsetMs,
        xFrac = pose.xFrac,
        yFrac = pose.yFrac,
        scale = pose.scale,
        rotationDeg = pose.rotationDeg,
        opacity = pose.opacity
    )

    /** إضافة/تحديث كي فريم عند إزاحة (تندمج مع نقطة قريبة ضمن 60ms). */
    fun upsertKeyframe(item: TextItem, offsetMs: Long, pose: TextMath.Pose): TextKeyframe {
        val off = offsetMs.coerceIn(0L, item.durationMs)
        // الأقرب لا الأولى: نقطة عند الإزاحة نفسها يجب أن تُحدَّث هي،
        // لا أن تُسحب جارة قريبة فوقها فتتكرر الإزاحة وتضيع النقطتان
        val existing = item.keyframes
            .filter { abs(it.offsetMs - off) < 60L }
            .minByOrNull { abs(it.offsetMs - off) }
        val kf = if (existing != null) {
            existing.offsetMs = off
            existing.xFrac = pose.xFrac
            existing.yFrac = pose.yFrac
            existing.scale = pose.scale
            existing.rotationDeg = pose.rotationDeg
            existing.opacity = pose.opacity
            existing
        } else {
            keyframeOf(off, pose).also { item.keyframes.add(it) }
        }
        // لا إزاحات مكررة أبداً (normalize كان سيحذف إحداها صامتاً)
        item.keyframes = item.keyframes
            .filter { it === kf || it.offsetMs != kf.offsetMs }
            .sortedBy { it.offsetMs }.toMutableList()
        return kf
    }

    /** حذف أقرب كي فريم لإزاحة ضمن سماحية؛ يعيد true إن حُذف. */
    fun removeKeyframeNear(item: TextItem, offsetMs: Long, toleranceMs: Long = 400L): Boolean {
        val nearest = item.keyframes.minByOrNull { abs(it.offsetMs - offsetMs) }
            ?: return false
        if (abs(nearest.offsetMs - offsetMs) > toleranceMs) return false
        item.keyframes.remove(nearest)
        return true
    }

    /**
     * تحرير قنوات وضع عند إزاحة [offsetMs] داخل الكتلة (رأس التشغيل عادة):
     * إن وُجدت كي فريم تُكتب القيم في نقطة عند تلك الإزاحة (كي فريم تلقائي)
     * حتى يظهر أثر التحرير فعلاً؛ وإلا تُعدّل قيم الكتلة الأساسية.
     * [scale] معامل حجم مطلق؛ بلا كي فريم يُطوى في sizeFrac نسبةً إلى
     * [referenceSizeFrac] (حجم بداية الإيماءة) إن مُرر.
     */
    fun applyPoseEdit(
        item: TextItem,
        offsetMs: Long,
        xFrac: Float? = null,
        yFrac: Float? = null,
        scale: Float? = null,
        rotationDeg: Float? = null,
        opacity: Float? = null,
        referenceSizeFrac: Float? = null
    ) {
        if (item.keyframes.isNotEmpty()) {
            // رأس التشغيل خارج الكتلة: اكتب في نقطة الحافة الأقرب بدل
            // قيم أساسية لا تظهر أبداً بوجود كي فريم (منزلقات ميتة)
            val off = offsetMs.coerceIn(0L, item.durationMs)
            val current = TextMath.basePoseAt(item, off)
            upsertKeyframe(
                item, off,
                TextMath.Pose(
                    xFrac ?: current.xFrac,
                    yFrac ?: current.yFrac,
                    scale ?: current.scale,
                    rotationDeg ?: current.rotationDeg,
                    opacity ?: current.opacity
                )
            )
        } else {
            if (xFrac != null) item.xFrac = xFrac.coerceIn(-0.5f, 1.5f)
            if (yFrac != null) item.yFrac = yFrac.coerceIn(-0.5f, 1.5f)
            if (scale != null) {
                val base = referenceSizeFrac ?: item.sizeFrac
                item.sizeFrac = (base * scale).coerceIn(0.01f, 0.35f)
            }
            if (rotationDeg != null) item.rotationDeg = rotationDeg.coerceIn(-360f, 360f)
            if (opacity != null) item.opacity = opacity.coerceIn(0f, 1f)
        }
    }

    /** ضبط الحجم الفعّال (كسر ارتفاع) عند إزاحة، مع احترام الكي فريم. */
    fun setEffectiveSize(item: TextItem, offsetMs: Long, targetSizeFrac: Float) {
        val target = targetSizeFrac.coerceIn(0.01f, 0.35f)
        if (item.keyframes.isNotEmpty()) {
            val scale = (target / item.sizeFrac).coerceIn(0.1f, 5f)
            applyPoseEdit(item, offsetMs.coerceIn(0L, item.durationMs), scale = scale)
        } else {
            item.sizeFrac = target
        }
    }
}
