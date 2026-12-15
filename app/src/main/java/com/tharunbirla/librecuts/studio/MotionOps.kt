package com.tharunbirla.librecuts.studio

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong

/**
 * عمليات حركة/مؤثر/كي فريم المقطع النقية (2.3): تطبيق على
 * محدد/كل، إعادة تعيين، كي فريم إضافة/حذف/تحرير وضع، وتوزيع
 * الكي فريم عند التقسيم والقص وتغيّر المدة. القفل يُحترم
 * دائماً، والتراجع مسؤولية الواجهة (لقطات JSON).
 */
object MotionOps {

    /** حركة كل هدف قابلة للكتابة (تُنشأ عند أول تعديل فقط). */
    fun targetMotions(
        project: StudioProject, selected: VideoClip, scopeAll: Boolean
    ): List<ClipMotion> {
        val scope = if (scopeAll) project.clips else listOf(selected)
        return scope.filter { !it.locked }.map { clip ->
            clip.motion ?: ClipMotion().also { clip.motion = it }
        }
    }

    fun editableCount(
        project: StudioProject, selected: VideoClip, scopeAll: Boolean
    ): Int {
        val scope = if (scopeAll) project.clips else listOf(selected)
        return scope.count { !it.locked }
    }

    /**
     * تطبيق كاميرا+مؤثر المقطع المصدر على كل المقاطع غير
     * المقفلة (الكي فريم اليدوي لا يُنسخ: توقيته خاص بمقطعه).
     * يعيد عدد المتغيرة.
     */
    fun applyCameraEffectToAll(
        project: StudioProject, sourceClipId: String
    ): Int {
        val source = project.clipById(sourceClipId) ?: return 0
        val sm = MotionMath.motionOf(source)
        var changed = 0
        project.clips.forEach { clip ->
            if (clip.locked) return@forEach
            val existing = clip.motion
            // عدّ المتغيرة فعلاً فقط: المصدر نفسه ومطابقوه كانوا
            // يُعدّون فيقول التوست «طُبّقت على N» بلا أي تغيير
            if (existing != null &&
                existing.camera == sm.camera &&
                existing.cameraStrength == sm.cameraStrength &&
                existing.cameraDurationMs == sm.cameraDurationMs &&
                existing.effect == sm.effect &&
                existing.effectStrength == sm.effectStrength
            ) return@forEach
            val m = existing ?: ClipMotion().also { clip.motion = it }
            m.camera = sm.camera
            m.cameraStrength = sm.cameraStrength
            m.cameraDurationMs = sm.cameraDurationMs
            m.effect = sm.effect
            m.effectStrength = sm.effectStrength
            changed++
        }
        if (changed > 0) project.normalize()
        return changed
    }

    /**
     * إعادة تعيين حركة مقاطع النطاق غير المقفلة. [keyframesToo]
     * false يبقي الكي فريم اليدوي ويصفّر الكاميرا والمؤثر فقط.
     */
    fun reset(
        project: StudioProject, selected: VideoClip,
        scopeAll: Boolean, keyframesToo: Boolean = true
    ): Int {
        val scope = if (scopeAll) project.clips else listOf(selected)
        var changed = 0
        scope.forEach { clip ->
            if (clip.locked) return@forEach
            val m = clip.motion ?: return@forEach
            if (keyframesToo) {
                clip.motion = null
                changed++
            } else {
                // إعادة تعيين تعني القيم الافتراضية كلها لا
                // إخفاء الاختيار مع بقاء قوة 90% مضبوطة،
                // وبلا تغيير فعلي لا عدّ ولا توست نجاح وهمي
                if (m.camera == "none" && m.effect == "none" &&
                    m.cameraStrength == 0.5f &&
                    m.effectStrength == 0.5f &&
                    m.cameraDurationMs == 0L
                ) return@forEach
                m.camera = "none"
                m.effect = "none"
                m.cameraStrength = 0.5f
                m.effectStrength = 0.5f
                m.cameraDurationMs = 0L
                changed++
            }
        }
        if (changed > 0) project.normalize()
        return changed
    }

    /**
     * إضافة/تحديث كي فريم عند إزاحة: نقطة قريبة (≤60ms)
     * تُدمج في الأقرب بدل تكديس نقطتين لا تُسحبان منفصلتين
     * (درس مراجعة النص 1.5). الوضع الافتراضي وضع المقطع
     * الحالي عند تلك الإزاحة حتى لا تقفز الصورة عند الإضافة.
     * يعيد إزاحة النقطة الناتجة أو -1 عند القفل.
     */
    fun upsertKeyframe(
        clip: VideoClip, offsetMs: Long,
        pose: MotionMath.Pose? = null
    ): Long {
        if (clip.locked) return -1L
        val m = clip.motion ?: ClipMotion().also { clip.motion = it }
        val offset = offsetMs.coerceIn(0L, clip.durationMs)
        // وضع الكي فريم وحده لا الكامل: الكاميرا/الاهتزاز
        // يُركّبان فوقه في poseAt فتخزين الكامل كان يضاعفهما
        val base = pose ?: MotionMath.keyframePose(clip, offset)
        val nearest = m.keyframes.minByOrNull { abs(it.offsetMs - offset) }
        if (nearest != null && abs(nearest.offsetMs - offset) <= 60L) {
            nearest.xFrac = base.xFrac
            nearest.yFrac = base.yFrac
            nearest.scale = base.scale
            nearest.rotationDeg = base.rotationDeg
            nearest.opacity = base.opacity
            return nearest.offsetMs
        }
        m.keyframes += ClipKeyframe(
            offsetMs = offset,
            xFrac = base.xFrac, yFrac = base.yFrac,
            scale = base.scale, rotationDeg = base.rotationDeg,
            opacity = base.opacity
        )
        m.keyframes.sortBy { it.offsetMs }
        return offset
    }

    /** حذف أقرب كي فريم لإزاحة ضمن 150ms. يعيد true إن حُذف. */
    fun deleteKeyframeNear(clip: VideoClip, offsetMs: Long): Boolean {
        if (clip.locked) return false
        val m = clip.motion ?: return false
        val nearest = m.keyframes.minByOrNull { abs(it.offsetMs - offsetMs) }
            ?: return false
        if (abs(nearest.offsetMs - offsetMs) > 150L) return false
        m.keyframes.remove(nearest)
        return true
    }

    fun clearKeyframes(clip: VideoClip): Boolean {
        if (clip.locked) return false
        val m = clip.motion ?: return false
        if (m.keyframes.isEmpty()) return false
        m.keyframes.clear()
        return true
    }

    /**
     * تحرير قناة وضع واحدة عند إزاحة (منزلقات اللوحة): يكتب
     * في كي فريم عند الإزاحة (يُنشأ بوضع الكي فريم الحالي إن
     * غاب) حتى يظهر أثره فوراً ولا يضيع في قيم أساسية ميتة.
     */
    fun editPoseChannel(
        clip: VideoClip, offsetMs: Long,
        edit: (ClipKeyframe) -> Unit
    ): Boolean {
        if (clip.locked) return false
        val at = upsertKeyframe(clip, offsetMs)
        if (at < 0L) return false
        val kf = clip.motion?.keyframes
            ?.firstOrNull { it.offsetMs == at } ?: return false
        edit(kf)
        kf.xFrac = kf.xFrac.coerceIn(-0.5f, 1.5f)
        kf.yFrac = kf.yFrac.coerceIn(-0.5f, 1.5f)
        kf.scale = kf.scale.coerceIn(0.1f, 3f)
        kf.rotationDeg = kf.rotationDeg.coerceIn(-360f, 360f)
        kf.opacity = kf.opacity.coerceIn(0f, 1f)
        return true
    }

    /**
     * توزيع الكي فريم عند تقسيم مقطع عند إزاحة: اليسار يبقي
     * نقاطه مع نقطة حدود بوضع القطع، والأيمن نقاطه مزاحة مع
     * نقطة بداية بنفس الوضع، فلا قفزة عند القطع. الكاميرا
     * والمؤثر يبقيان في النصفين (مدة الكاميرا تُقصّ على كل
     * نصف إن كانت محددة) — حركة كاميرا كاملة المقطع تبدأ من
     * جديد في النصف الأيمن، حدّ مُعلن في اللوحة/التقدم.
     */
    fun splitMotion(
        left: VideoClip, right: VideoClip, offsetMs: Long
    ) {
        val lm = left.motion ?: return
        val rm = right.motion ?: return
        val cutPose = MotionMath.keyframePose(left, offsetMs)
        val leftKfs = lm.keyframes
            .filter { it.offsetMs < offsetMs }
            .map { it.copy() }.toMutableList()
        val rightKfs = lm.keyframes
            .filter { it.offsetMs > offsetMs }
            .map { it.copy(offsetMs = it.offsetMs - offsetMs) }
            .toMutableList()
        if (lm.keyframes.isNotEmpty()) {
            leftKfs += ClipKeyframe(
                offsetMs = offsetMs, xFrac = cutPose.xFrac,
                yFrac = cutPose.yFrac, scale = cutPose.scale,
                rotationDeg = cutPose.rotationDeg,
                opacity = cutPose.opacity
            )
            rightKfs.add(
                0,
                ClipKeyframe(
                    offsetMs = 0L, xFrac = cutPose.xFrac,
                    yFrac = cutPose.yFrac, scale = cutPose.scale,
                    rotationDeg = cutPose.rotationDeg,
                    opacity = cutPose.opacity
                )
            )
        }
        lm.keyframes = leftKfs
        rm.keyframes = rightKfs
        // مدة كاميرا محددة أطول من نصفٍ كانت تبقى معروضة
        // أطول من المقطع نفسه في اللوحة ولو قُصّت حسابياً
        clampCameraDuration(left)
        clampCameraDuration(right)
    }

    /**
     * تعديل الكي فريم بعد قصّ غيّر بداية المقطع بمقدار
     * [leftShiftMs] على الخط الزمني (موجب = قُصّ من البداية)
     * وصارت مدته [newDurationMs]: النقاط تُزاح، ونقطة حدود
     * بوضع القطع تُزرع عند البداية/النهاية حتى لا يقفز الوضع
     * لما ابتُلع من نقاط. [poseAtShift]/[poseAtEnd] من قبل القص.
     */
    fun adjustForTrim(
        clip: VideoClip, leftShiftMs: Long, newDurationMs: Long,
        poseAtShift: MotionMath.Pose, poseAtEnd: MotionMath.Pose
    ) {
        val m = clip.motion ?: return
        if (m.keyframes.isEmpty()) return
        val kept = m.keyframes
            .map { it.copy(offsetMs = it.offsetMs - leftShiftMs) }
            .filter { it.offsetMs in 0..newDurationMs }
            .toMutableList()
        fun boundary(offset: Long, pose: MotionMath.Pose) {
            // لا نقطة حدود إن كان وضع أقرب باقية هو وضع القطع
            // نفسه: تذبذب قصّ الحافة ذهاباً وإياباً كان يكدّس
            // نقاط حدود ◆ بلا أي أثر مرئي
            val nearest = kept.minByOrNull {
                abs(it.offsetMs - offset)
            }
            val samePose = nearest != null &&
                nearest.xFrac == pose.xFrac &&
                nearest.yFrac == pose.yFrac &&
                nearest.scale == pose.scale &&
                nearest.rotationDeg == pose.rotationDeg &&
                nearest.opacity == pose.opacity
            if (!samePose && kept.none { it.offsetMs == offset }) {
                kept += ClipKeyframe(
                    offsetMs = offset, xFrac = pose.xFrac,
                    yFrac = pose.yFrac, scale = pose.scale,
                    rotationDeg = pose.rotationDeg,
                    opacity = pose.opacity
                )
            }
        }
        if (leftShiftMs > 0L) boundary(0L, poseAtShift)
        // قصّ من اليمين ابتلع نقاطاً بعد النهاية الجديدة
        if (m.keyframes.any { it.offsetMs - leftShiftMs > newDurationMs }) {
            boundary(newDurationMs, poseAtEnd)
        }
        kept.sortBy { it.offsetMs }
        m.keyframes = kept
    }

    /** قياس إزاحات الكي فريم بنسبة مدة جديدة/قديمة (سرعة/استبدال). */
    fun scaleKeyframes(clip: VideoClip, oldDurationMs: Long, newDurationMs: Long) {
        val m = clip.motion ?: return
        if (m.keyframes.isEmpty() || oldDurationMs <= 0L ||
            newDurationMs <= 0L || oldDurationMs == newDurationMs
        ) return
        val ratio = newDurationMs.toDouble() / oldDurationMs
        m.keyframes.forEach {
            it.offsetMs = (it.offsetMs * ratio).roundToLong()
                .coerceIn(0L, newDurationMs)
        }
        // تصادم إزاحات عند سحق المدة (سرعة قصوى/استبدال
        // بأقصر): الأخيرة تفوز حتى يبقى وضع نهاية المقطع،
        // والأولى كانت تبقي وضعاً قديماً عند آخر إطار
        m.keyframes = m.keyframes
            .groupBy { it.offsetMs }
            .values.map { it.last() }
            .sortedBy { it.offsetMs }.toMutableList()
    }

    /** أقرب كي فريم قبل/بعد إزاحة (لأزرار السابق/التالي). */
    fun neighborKeyframe(
        clip: VideoClip, offsetMs: Long, forward: Boolean
    ): Long? {
        val offsets = clip.motion?.keyframes
            ?.map { it.offsetMs }?.sorted() ?: return null
        return if (forward) {
            offsets.firstOrNull { it > offsetMs + 10L }
        } else {
            offsets.lastOrNull { it < offsetMs - 10L }
        }
    }

    /** مدة كاميرا مقصوصة على مدة مقطع بعد تغيّرها (0 تبقى كاملة). */
    fun clampCameraDuration(clip: VideoClip) {
        val m = clip.motion ?: return
        if (m.cameraDurationMs > 0L) {
            m.cameraDurationMs = min(m.cameraDurationMs, max(1L, clip.durationMs))
        }
    }
}
