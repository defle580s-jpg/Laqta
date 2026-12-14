package com.tharunbirla.librecuts.studio

import kotlin.math.abs
import kotlin.math.max

/**
 * عمليات تعديل نقية على كتل التراكب (إضافة/تقسيم/تكرار/قص
 * حواف/كي فريم/تحرير وضع/ترتيب طبقات) — قابلة لاختبار وحدة.
 * التراجع مسؤولية الواجهة (لقطات JSON). قفل الكتلة يمنع كل
 * تعديل بنيوي/وضعي هنا وفي الواجهة معاً.
 */
object OverlayOps {

    /** موضع/مدة إضافة عند رأس التشغيل دون تمديد ذيل المشروع عبثاً. */
    fun placement(
        atMs: Long, projectDurationMs: Long, wantedMs: Long
    ): Pair<Long, Long> {
        var start = max(0L, atMs)
        var duration = wantedMs.coerceAtLeast(OverlayMath.MIN_OVERLAY_MS)
        val remaining = projectDurationMs - start
        if (remaining < 1000L && projectDurationMs > duration) {
            // عند نهاية المشروع: ضع الكتلة منتهية عند النهاية
            start = max(0L, projectDurationMs - duration)
        } else if (remaining >= 1000L) {
            duration = minOf(duration, remaining)
        } else if (projectDurationMs in 1..duration) {
            start = 0L
            duration = projectDurationMs
        }
        return start to duration.coerceAtLeast(OverlayMath.MIN_OVERLAY_MS)
    }

    fun newSticker(
        stickerId: String, atMs: Long, projectDurationMs: Long
    ): OverlayItem {
        val def = OverlayMath.stickerById(stickerId)
            ?: OverlayMath.STICKERS.first()
        val (start, duration) = placement(atMs, projectDurationMs, 3000L)
        return OverlayItem(
            name = def.name,
            kind = "sticker",
            stickerId = def.id,
            startMs = start,
            durationMs = duration,
            xFrac = 0.5f,
            yFrac = 0.5f,
            // ملصق عريض يبدأ أضيق نسبياً حتى لا يبتلع الإطار
            scaleFrac = when {
                def.aspect > 1.6f -> 0.45f
                def.aspect < 0.8f -> 0.32f * def.aspect / 0.8f
                else -> 0.32f
            }
        )
    }

    /** كتلة ملصق متحرك Lottie ‏7.2 عند رأس التشغيل. */
    fun newLottie(
        lottieId: String, atMs: Long, projectDurationMs: Long
    ): OverlayItem {
        val def = LottieCatalog.byId(lottieId)
            ?: LottieCatalog.ITEMS.first()
        val (start, duration) = placement(atMs, projectDurationMs, 3000L)
        return OverlayItem(
            name = def.name,
            kind = "lottie",
            stickerId = def.id,
            startMs = start,
            durationMs = duration,
            xFrac = 0.5f, yFrac = 0.5f,
            scaleFrac = 0.32f,
            width = def.width, height = def.height
        )
    }

    /** كتلة وسائط (صورة/GIF/فيديو) من فحص الجهاز. */
    fun newMedia(
        kind: String,
        uri: String,
        name: String,
        width: Int,
        height: Int,
        sourceDurationMs: Long,
        hasAudio: Boolean,
        atMs: Long,
        projectDurationMs: Long
    ): OverlayItem {
        val wanted = when (kind) {
            "video", "gif" ->
                if (sourceDurationMs > 0L) sourceDurationMs else 3000L
            else -> 3000L
        }
        val (start, duration) = placement(atMs, projectDurationMs, wanted)
        return OverlayItem(
            uri = uri,
            name = name.ifEmpty {
                when (kind) {
                    "video" -> "فيديو تراكب"
                    "gif" -> "صورة متحركة"
                    else -> "صورة تراكب"
                }
            },
            kind = kind,
            startMs = start,
            durationMs = duration,
            xFrac = 0.72f,
            yFrac = 0.28f,
            // عمودي بعرض 38% يفيض طوله عن الإطار الأفقي
            scaleFrac = if (height > width && width > 0) 0.22f else 0.38f,
            width = width,
            height = height,
            sourceDurationMs = sourceDurationMs,
            hasAudio = hasAudio && kind == "video"
        )
    }

    /**
     * تقسيم كتلة عند زمن خط زمني داخلها. الكي فريم تُوزع وتُزرع
     * نقطة عند القطع بقيمتها المستوفاة حتى لا يقفز الوضع؛ حركة
     * الدخول تبقى لليسار والخروج لليمين؛ ومصدر الفيديو/GIF
     * الأيمن يبدأ من موضع القطع في المصدر فلا يعيد من أوله.
     */
    fun splitOverlay(
        project: StudioProject, overlayId: String, atMs: Long
    ): OverlayItem? {
        val item = project.overlayById(overlayId) ?: return null
        if (item.locked) return null
        val offset = atMs - item.startMs
        if (offset < OverlayMath.MIN_OVERLAY_MS ||
            offset > item.durationMs - OverlayMath.MIN_OVERLAY_MS
        ) return null

        val poseAtCut = OverlayMath.basePoseAt(item, offset)
        // تقسيم داخل حركة دخول/خروج: الوضع المعروض عند القطع
        // يشمل الحركة (تلاشٍ جزئي مثلاً) بينما basePoseAt لا،
        // وترك الحركة على طرف مع زرع وضع كامل يضاعف أثرها.
        // الحل: خبز الحركة عيّنات وضع كامل في كي فريم الطرفين
        // وإلغاء الحركة عليهما، فلا قفزة عند القطع
        val animInMs = OverlayMath.effectiveAnimInMs(item)
        val animOutMs = OverlayMath.effectiveAnimOutMs(item)
        val animActive =
            (item.animIn != "none" && offset < animInMs) ||
                (item.animOut != "none" &&
                    item.durationMs - offset < animOutMs)
        val originalDuration = item.durationMs
        fun fullPoseAt(off: Long): OverlayMath.Pose =
            OverlayMath.poseAt(
                item, item.startMs + off.coerceIn(0L, originalDuration - 1)
            ) ?: OverlayMath.basePoseAt(item, off)
        val right = item.copy(
            id = newId(),
            startMs = atMs,
            durationMs = item.durationMs - offset,
            animIn = "none",
            trimStartMs = if (item.kind == "video" || item.kind == "gif") {
                item.trimStartMs + offset
            } else item.trimStartMs,
            keyframes = item.keyframes
                .filter { it.offsetMs > offset }
                .map { it.copy(offsetMs = it.offsetMs - offset) }
                .toMutableList()
        )
        if (animActive) {
            val leftOffsets = sortedSetOf(0L, offset / 2, offset)
            item.keyframes.forEach {
                if (it.offsetMs < offset) leftOffsets += it.offsetMs
            }
            if (animInMs in 1 until offset) leftOffsets += animInMs
            val outStart = originalDuration - animOutMs
            if (outStart in 1 until offset) leftOffsets += outStart
            val rightOffsets = sortedSetOf(
                0L, right.durationMs / 2, right.durationMs
            )
            item.keyframes.forEach {
                if (it.offsetMs > offset) {
                    rightOffsets += it.offsetMs - offset
                }
            }
            if (animInMs - offset in 1 until right.durationMs) {
                rightOffsets += animInMs - offset
            }
            if (outStart - offset in 1 until right.durationMs) {
                rightOffsets += outStart - offset
            }
            right.keyframes = rightOffsets.map { off ->
                keyframeOf(off, fullPoseAt(offset + off))
            }.toMutableList()
            right.animOut = "none"
            item.keyframes = leftOffsets.map { off ->
                keyframeOf(off, fullPoseAt(off))
            }.toMutableList()
            item.animIn = "none"
        } else {
            if (item.keyframes.isNotEmpty()) {
                right.keyframes.add(0, keyframeOf(0L, poseAtCut))
            }
            item.keyframes = item.keyframes
                .filter { it.offsetMs < offset }.toMutableList()
            if (right.keyframes.isNotEmpty()) {
                item.keyframes.add(keyframeOf(offset, poseAtCut))
            }
        }
        item.durationMs = offset
        item.animOut = "none"
        val idx = project.overlayItems.indexOf(item)
        project.overlayItems.add(idx + 1, right)
        project.normalize()
        return right
    }

    /** تكرار كتلة مباشرة بعد نهايتها (نسخة عميقة، بلا قفل). */
    fun duplicateOverlay(
        project: StudioProject, overlayId: String
    ): OverlayItem? {
        val item = project.overlayById(overlayId) ?: return null
        if (item.locked) return null
        val copy = item.copy(
            id = newId(),
            startMs = item.endMs,
            locked = false,
            keyframes = item.keyframes.map { it.copy() }.toMutableList()
        )
        project.overlayItems.add(copy)
        project.normalize()
        return copy
    }

    /**
     * قص حواف كتلة بسحب: بداية/نهاية خط زمني جديدتان. قصّ الحافة
     * اليسرى لفيديو/GIF يحرّك بداية المصدر بنفس المقدار (المحتوى
     * يبقى ثابتاً على الخط الزمني)، ولا يتجاوز حدود المصدر:
     * لا تمديد قبل أول المصدر ولا بعد نهايته. الكي فريم تتحرك
     * مع البداية وتُزرع نقاط حدود حتى لا يقفز الوضع.
     */
    fun trimOverlay(
        project: StudioProject, overlayId: String,
        newStartMs: Long, newEndMs: Long
    ): Boolean {
        val item = project.overlayById(overlayId) ?: return false
        if (item.locked) return false
        val timed = (item.kind == "video" || item.kind == "gif") &&
            item.sourceDurationMs > 0L
        var start = max(0L, newStartMs)
        var end = newEndMs
        if (newEndMs == item.endMs && newStartMs != item.startMs) {
            // سحب الحافة اليسرى فقط
            start = minOf(start, item.endMs - OverlayMath.MIN_OVERLAY_MS)
                .coerceAtLeast(0L)
            if (timed) {
                // لا رجوع قبل بداية المصدر
                start = max(start, item.startMs - item.trimStartMs)
            }
            end = item.endMs
        } else {
            // سحب الحافة اليمنى (أو الحافتين من منزلق المدة)
            end = max(start + OverlayMath.MIN_OVERLAY_MS, newEndMs)
            if (timed) {
                // حدّ المصدر حتى لو تحركت الحافتان معاً: بداية
                // المصدر الجديدة trimStart+deltaStart
                val delta = start - item.startMs
                end = minOf(
                    end,
                    start + (item.sourceDurationMs -
                        item.trimStartMs - delta)
                )
                end = max(start + OverlayMath.MIN_OVERLAY_MS, end)
            }
        }
        val deltaStart = start - item.startMs
        val oldDuration = item.durationMs
        val newDuration = end - start
        val hadKeyframes = item.keyframes.isNotEmpty()
        val leftPose = if (hadKeyframes && deltaStart > 0L) {
            OverlayMath.basePoseAt(item, deltaStart)
        } else null
        val rightCutOffset = deltaStart + newDuration
        val rightPose = if (hadKeyframes && rightCutOffset < oldDuration) {
            OverlayMath.basePoseAt(item, rightCutOffset)
        } else null
        if (timed && deltaStart != 0L) {
            item.trimStartMs = (item.trimStartMs + deltaStart)
                .coerceIn(0L, max(0L, item.sourceDurationMs - 1L))
        }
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

    /** تغيير مدة الكتلة من منزلق مع الحفاظ على وضع حدّ القص. */
    fun setDuration(item: OverlayItem, newDurationMs: Long) {
        if (item.locked) return
        var target = newDurationMs.coerceIn(
            OverlayMath.MIN_OVERLAY_MS, 600_000L
        )
        if ((item.kind == "video" || item.kind == "gif") &&
            item.sourceDurationMs > 0L
        ) {
            target = minOf(
                target,
                max(
                    OverlayMath.MIN_OVERLAY_MS,
                    item.sourceDurationMs - item.trimStartMs
                )
            )
        }
        val rightPose = if (item.keyframes.isNotEmpty() &&
            target < item.durationMs
        ) {
            OverlayMath.basePoseAt(item, target)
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

    fun moveOverlay(
        project: StudioProject, overlayId: String, newStartMs: Long
    ): Boolean {
        val item = project.overlayById(overlayId) ?: return false
        if (item.locked) return false
        item.startMs = max(0L, newStartMs)
        project.normalize()
        return true
    }

    /** نقل طبقة للأمام/الخلف في ترتيب الرسم (الأخير فوق). */
    fun reorderOverlay(
        project: StudioProject, overlayId: String, forward: Boolean
    ): Boolean {
        val index = project.overlayItems.indexOfFirst { it.id == overlayId }
        if (index < 0) return false
        val item = project.overlayItems[index]
        if (item.locked) return false
        val target = if (forward) index + 1 else index - 1
        if (target !in project.overlayItems.indices) return false
        project.overlayItems.removeAt(index)
        project.overlayItems.add(target, item)
        return true
    }

    fun keyframeOf(offsetMs: Long, pose: OverlayMath.Pose): OverlayKeyframe =
        OverlayKeyframe(
            offsetMs = offsetMs,
            xFrac = pose.xFrac,
            yFrac = pose.yFrac,
            scale = pose.scale,
            rotationDeg = pose.rotationDeg,
            opacity = pose.opacity
        )

    /** إضافة/تحديث كي فريم عند إزاحة (تندمج مع الأقرب ضمن 60ms). */
    fun upsertKeyframe(
        item: OverlayItem, offsetMs: Long, pose: OverlayMath.Pose
    ): OverlayKeyframe {
        val off = offsetMs.coerceIn(0L, item.durationMs)
        val clampedPose = OverlayMath.Pose(
            pose.xFrac.coerceIn(-0.5f, 1.5f),
            pose.yFrac.coerceIn(-0.5f, 1.5f),
            pose.scale.coerceIn(0.01f, 5f),
            pose.rotationDeg.coerceIn(-360f, 360f),
            pose.opacity.coerceIn(0f, 1f)
        )
        val existing = item.keyframes
            .filter { abs(it.offsetMs - off) < 60L }
            .minByOrNull { abs(it.offsetMs - off) }
        val kf = if (existing != null) {
            existing.offsetMs = off
            existing.xFrac = clampedPose.xFrac
            existing.yFrac = clampedPose.yFrac
            existing.scale = clampedPose.scale
            existing.rotationDeg = clampedPose.rotationDeg
            existing.opacity = clampedPose.opacity
            existing
        } else {
            keyframeOf(off, clampedPose).also { item.keyframes.add(it) }
        }
        item.keyframes = item.keyframes
            .filter { it === kf || it.offsetMs != kf.offsetMs }
            .sortedBy { it.offsetMs }.toMutableList()
        return kf
    }

    /** حذف أقرب كي فريم لإزاحة ضمن سماحية؛ يعيد true إن حُذف. */
    fun removeKeyframeNear(
        item: OverlayItem, offsetMs: Long, toleranceMs: Long = 400L
    ): Boolean {
        if (item.locked) return false
        val nearest = item.keyframes.minByOrNull { abs(it.offsetMs - offsetMs) }
            ?: return false
        if (abs(nearest.offsetMs - offsetMs) > toleranceMs) return false
        item.keyframes.remove(nearest)
        return true
    }

    /**
     * تحرير قنوات وضع عند إزاحة داخل الكتلة: بوجود كي فريم تُكتب
     * القيم في نقطة عند تلك الإزاحة (كي فريم تلقائي) حتى يظهر
     * الأثر؛ وإلا تُعدّل قيم الكتلة الأساسية. [scale] معامل حجم
     * مطلق؛ بلا كي فريم يُطوى في scaleFrac نسبةً إلى
     * [referenceScaleFrac] (حجم بداية الإيماءة) إن مُرر.
     */
    fun applyPoseEdit(
        item: OverlayItem,
        offsetMs: Long,
        xFrac: Float? = null,
        yFrac: Float? = null,
        scale: Float? = null,
        rotationDeg: Float? = null,
        opacity: Float? = null,
        referenceScaleFrac: Float? = null
    ) {
        if (item.locked) return
        if (item.keyframes.isNotEmpty()) {
            val off = offsetMs.coerceIn(0L, item.durationMs)
            val current = OverlayMath.basePoseAt(item, off)
            upsertKeyframe(
                item, off,
                OverlayMath.Pose(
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
                val base = referenceScaleFrac ?: item.scaleFrac
                item.scaleFrac = (base * scale).coerceIn(0.02f, 2f)
            }
            if (rotationDeg != null) {
                item.rotationDeg = rotationDeg.coerceIn(-360f, 360f)
            }
            if (opacity != null) item.opacity = opacity.coerceIn(0f, 1f)
        }
    }

    /** ضبط الحجم الفعّال (عرض كسراً من الإخراج) عند إزاحة. */
    fun setEffectiveScaleFrac(
        item: OverlayItem, offsetMs: Long, targetScaleFrac: Float
    ) {
        if (item.locked) return
        val target = targetScaleFrac.coerceIn(0.02f, 2f)
        if (item.keyframes.isNotEmpty()) {
            var scale = target / item.scaleFrac
            if (scale > 5f) {
                // أساس صغير جداً: ارفع scaleFrac واخفض كل
                // معاملات الكي فريم بنفس النسبة حتى تبقى
                // أوضاعها الفعّالة كما هي ويصل الهدف فعلاً
                // بدل قصّ المعامل عند 5 فيقفز المنزلق راجعاً
                val newBase = (target / 5f).coerceIn(0.02f, 2f)
                val ratio = item.scaleFrac / newBase
                item.keyframes.forEach { it.scale *= ratio }
                item.scaleFrac = newBase
                scale = target / item.scaleFrac
            }
            applyPoseEdit(
                item, offsetMs.coerceIn(0L, item.durationMs),
                scale = scale.coerceIn(0.01f, 5f)
            )
        } else {
            item.scaleFrac = target
        }
    }
}
