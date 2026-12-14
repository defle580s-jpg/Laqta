package com.tharunbirla.librecuts.studio

import kotlin.math.max
import kotlin.math.min

/**
 * نتيجة عملية تُدخل مقاطع جديدة (تقسيم/تكرار/تجميد) بإشارة رفض
 * مميزة: [CapacityFull] وحدها تعني أن سقف المقاطع منع العملية
 * (فيعرض المستدعي رسالة سعة)، و[Rejected] أي سبب آخر (قفل/موضع
 * غير صالح/داخل انتقال) فيعرض رسالته الخاصة بذلك السبب. الدوال
 * القديمة المعيدة VideoClip? تبقى وتشتق منها (null عند أي رفض).
 */
sealed interface ClipOpResult {
    /** نجحت العملية؛ [clip] المقطع المُدخل (نصف/نسخة/تجميد). */
    data class Success(val clip: VideoClip) : ClipOpResult

    /**
     * السعة منعت العملية قبل أي تعديل: تحتاج [neededSlots] خانة
     * (تجميد وسطي خانتين، غيره خانة) والمتاح [availableSlots] فقط.
     */
    data class CapacityFull(
        val neededSlots: Int, val availableSlots: Int
    ) : ClipOpResult

    /** رفض لسبب غير السعة (غير موجود/مقفل/موضع/انتقال/نوع). */
    data object Rejected : ClipOpResult
}

/**
 * عمليات المقاطع الرئيسية النقية (1.6): إضافة/تقسيم/تكرار/حذف/ترتيب/
 * قص حواف/تجميد/استبدال/سرعة ومنحنى. كلها تحترم القفل، والتراجع
 * مسؤولية الواجهة (لقطات JSON تشمل المقاطع كما هي).
 */
object ClipOps {

    private fun copyOf(clip: VideoClip): VideoClip = clip.copy(
        id = newId(),
        speedPoints = clip.speedPoints.map { it.copy() }.toMutableList(),
        // نسخة لون مستقلة: مشاركة الكائن كانت تجعل تعديل فلتر
        // نصفٍ يغيّر النصف الآخر بعد التقسيم/التكرار
        color = clip.color?.copy(),
        // انتقال مستقل أيضاً؛ العمليات تقرر أي نصف/نسخة يرثه
        transitionAfter = clip.transitionAfter?.copy(),
        // إطار مستقل: تعديل قصّ نصفٍ لا يغيّر النصف الآخر
        frame = clip.frame?.copy(),
        // حركة/مؤثر/كي فريم مستقلة أيضاً (2.3)
        motion = clip.motion?.deepCopy(),
        // تحسين مستقل أيضاً (2.4): تعديل نصفٍ لا يغيّر الآخر
        enhance = clip.enhance?.copy()
    )

    /** لقطة حركة قبل قصّ لحساب وضعي الحدود بعده. */
    private fun motionSnapshot(clip: VideoClip): VideoClip =
        clip.copy(motion = clip.motion?.deepCopy())

    private fun adjustMotionAfterTrim(
        clip: VideoClip, snapshot: VideoClip, leftShiftMs: Long
    ) {
        MotionOps.adjustForTrim(
            clip, leftShiftMs, clip.durationMs,
            MotionMath.keyframePose(snapshot, leftShiftMs),
            MotionMath.keyframePose(
                snapshot, leftShiftMs + clip.durationMs
            )
        )
        MotionOps.clampCameraDuration(clip)
    }

    /** هل تتسع القائمة لـ[needed] مقاطع دون أن يُسقط التطبيع موجوداً؟ */
    private fun hasClipSlots(project: StudioProject, needed: Int = 1): Boolean =
        project.clips.size + needed <= StudioProject.MAX_CLIPS

    /** إشارة رفض السعة بعدد الخانات المطلوبة والمتاحة فعلاً. */
    private fun capacityFull(
        project: StudioProject, needed: Int
    ): ClipOpResult.CapacityFull = ClipOpResult.CapacityFull(
        neededSlots = needed,
        availableSlots = max(0, StudioProject.MAX_CLIPS - project.clips.size)
    )

    /**
     * إضافة مقطع بعد [afterId] إن وُجد وإلا في النهاية. يعيد موضعه،
     * أو -1 عند امتلاء السعة (قبل نقل أي انتقال أو إدخال) حتى لا
     * يُسقط التطبيع المقطع الأخير الموجود ويُبلَّغ عن نجاح كاذب؛
     * على المستدعي إظهار فشل السعة، واختيار متعدد الملفات يُفحص
     * كل ملف فيه على حدة فلا يُطرد موجود بأيٍّ منها.
     * انتقال الحدّ الذي انقسم بالإدخال ينتقل للمقطع المُدخل (يبقى
     * على الحدّ المؤدي للمقطع التالي الأصلي) بدل أن يضيع أو يلتصق
     * بحدّ جديد لم يُختر له.
     */
    fun addClip(project: StudioProject, clip: VideoClip, afterId: String? = null): Int {
        if (!hasClipSlots(project)) return -1
        val after = project.clips.indexOfFirst { it.id == afterId }
        val index = if (after >= 0) after + 1 else project.clips.size
        val predecessor = project.clips.getOrNull(index - 1)
        if (predecessor != null && !predecessor.locked) {
            clip.transitionAfter = predecessor.transitionAfter
            predecessor.transitionAfter = null
        } else {
            // سابق مقفل: انتقاله يبقى عليه (يؤدي الآن للمُدخل)
            // بدل مسحه من مقطع مقفل، والمُدخل بلا انتقال بعده
            clip.transitionAfter = null
        }
        project.clips.add(index, clip)
        project.normalize()
        return index
    }

    /**
     * تقسيم مقطع عند زمن مشروع [atMs]. المنحنى يُقسّم عند كسر القطع مع
     * زرع سرعة القطع في الطرفين حتى لا تقفز السرعة، والعكس يبدّل جهتي
     * المصدر، والتجميد/الصورة يقسّمان المدة.
     */
    fun splitClip(project: StudioProject, clipId: String, atMs: Long): VideoClip? =
        (splitClipResult(project, clipId, atMs) as? ClipOpResult.Success)?.clip

    /**
     * كـ[splitClip] لكن الرفض مميز: موضع/انتقال/قفل = [ClipOpResult.Rejected]
     * وسعة ممتلئة وحدها = [ClipOpResult.CapacityFull]، حتى لا يعرض
     * المستدعي رسالة موضع رأس التشغيل حين المنع من السقف. تُفحص
     * صلاحية الموضع قبل السعة فلا تُنسب للسعة عملية مستحيلة أصلاً.
     */
    fun splitClipResult(
        project: StudioProject, clipId: String, atMs: Long
    ): ClipOpResult {
        val index = project.clips.indexOfFirst { it.id == clipId }
        if (index < 0) return ClipOpResult.Rejected
        val clip = project.clips[index]
        if (clip.locked) return ClipOpResult.Rejected
        // تقسيم داخل نافذة انتقال يمسّ هذا المقطع (صادراً أو
        // وارداً) كان يزيح بداية التالي ويطيل المشروع بمقدار
        // ما تبقّى من النافذة لأن النصفين لا انتقال بينهما
        // والفعّالة تُقصّ على النصف الأقصر. عند حافتي النافذة
        // تماماً التوقيت محفوظ فيُسمح، وداخلها يُرفض
        val window = TransitionMath.windowAt(project, atMs)
        if (window != null && atMs > window.startMs &&
            (index == window.index || index == window.index + 1)
        ) return ClipOpResult.Rejected
        val offset = atMs - project.clipStartMs(index)
        if (offset < ClipMath.MIN_CLIP_MS ||
            offset > clip.durationMs - ClipMath.MIN_CLIP_MS
        ) return ClipOpResult.Rejected
        // سعة ممتلئة: التقسيم كان يقصّر الأصل ثم يُسقط التطبيع
        // النصف الأيمن الجديد ويُبلَّغ عن نجاح. ارفض قبل أي تعديل
        if (!hasClipSlots(project)) return capacityFull(project, 1)

        val right = copyOf(clip)
        right.locked = false
        when {
            clip.isImage -> {
                val total = ClipMath.imageDurationMs(clip)
                setImageDuration(clip, offset)
                setImageDuration(right, total - offset)
            }
            ClipMath.isFreeze(clip) -> {
                clip.freezeDurationMs = offset
                right.freezeDurationMs = right.freezeDurationMs - offset
            }
            else -> {
                val len = ClipMath.sourceLenMs(clip)
                if (len < 2L) return ClipOpResult.Rejected
                // حد المصدر 1ms لا MIN_CLIP_MS: مقطع قصير بطيء (150ms عند
                // ×0.1 = 1.5ث على الخط) كان coerceIn(100, 50) ينهار،
                // وقص عند ×0.1 كان يُزاح لمسافة 100ms مصدر بدل موضع رأس
                // التشغيل. حد 100ms حدّ خط زمني، وقد تحقق في offset أعلاه
                val dCut = ClipMath.projectToSourceMs(clip, offset.toDouble())
                    .toLong().coerceIn(1L, len - 1L)
                val uCut = dCut.toDouble() / len
                val (leftPoints, rightPoints) = splitCurve(clip, uCut)
                val segStart = clip.trimStartMs
                val segEnd = segStart + len
                if (clip.reversed) {
                    // التشغيل من segEnd نزولاً: اليسار هو الجزء الأعلى مصدراً
                    clip.trimStartMs = segEnd - dCut
                    clip.trimEndMs = segEnd
                    right.trimStartMs = segStart
                    right.trimEndMs = segEnd - dCut
                } else {
                    clip.trimEndMs = segStart + dCut
                    right.trimStartMs = segStart + dCut
                    right.trimEndMs = segEnd
                }
                clip.speedPoints = leftPoints
                right.speedPoints = rightPoints
            }
        }
        // كي فريم المقطع يتوزع على النصفين بنقطة حدود (2.3)
        MotionOps.splitMotion(clip, right, offset)
        // النصف الأيمن يرث انتقال الحدّ التالي، وبين النصفين لا انتقال
        clip.transitionAfter = null
        project.clips.add(index + 1, right)
        project.normalize()
        return ClipOpResult.Success(right)
    }

    /** تقسيم منحنى عند كسر u إلى منحنيي النصفين (فارغ إن لا منحنى). */
    private fun splitCurve(
        clip: VideoClip, uCut: Double
    ): Pair<MutableList<SpeedPoint>, MutableList<SpeedPoint>> {
        val pts = ClipMath.curvePoints(clip)
        if (pts.isEmpty() || uCut <= 0.0 || uCut >= 1.0) {
            return mutableListOf<SpeedPoint>() to mutableListOf()
        }
        val cutSpeed = ClipMath.speedAtU(clip, uCut)
        val left = pts.filter { it.u < uCut }
            .map { SpeedPoint((it.u / uCut).toFloat(), it.speed) }
            .toMutableList()
        left += SpeedPoint(1f, cutSpeed)
        if (left.none { it.u == 0f }) left.add(0, SpeedPoint(0f, cutSpeed))
        val right = pts.filter { it.u > uCut }
            .map { SpeedPoint(((it.u - uCut) / (1.0 - uCut)).toFloat(), it.speed) }
            .toMutableList()
        right.add(0, SpeedPoint(0f, cutSpeed))
        if (right.none { it.u == 1f }) right += SpeedPoint(1f, cutSpeed)
        return left to right
    }

    /** تكرار مقطع مباشرة بعده (النسخة غير مقفلة). */
    fun duplicateClip(project: StudioProject, clipId: String): VideoClip? =
        (duplicateClipResult(project, clipId) as? ClipOpResult.Success)?.clip

    /**
     * كـ[duplicateClip] لكن رفض السعة مميز [ClipOpResult.CapacityFull]
     * عن القفل/الغياب [ClipOpResult.Rejected]، والأصل وانتقاله لا
     * يُمسّان عند أي رفض.
     */
    fun duplicateClipResult(
        project: StudioProject, clipId: String
    ): ClipOpResult {
        val index = project.clips.indexOfFirst { it.id == clipId }
        if (index < 0) return ClipOpResult.Rejected
        if (project.clips[index].locked) return ClipOpResult.Rejected
        // سعة ممتلئة: النسخة كانت تبقى ويُسقط التطبيع آخر مقطع
        // موجود. ارفض قبل مسح/نقل انتقال الأصل
        if (!hasClipSlots(project)) return capacityFull(project, 1)
        val copy = copyOf(project.clips[index])
        copy.locked = false
        // النسخة ترث انتقال الحدّ التالي، وبين الأصل ونسخته لا انتقال
        project.clips[index].transitionAfter = null
        project.clips.add(index + 1, copy)
        project.normalize()
        return ClipOpResult.Success(copy)
    }

    fun deleteClip(project: StudioProject, clipId: String): Boolean {
        val index = project.clips.indexOfFirst { it.id == clipId }
        if (index < 0) return false
        val clip = project.clips[index]
        if (clip.locked) return false
        project.clips.removeAt(index)
        // حدّ السابق صار يؤدي لمقطع آخر: انتقاله القديم لا يبقى
        // عليه، إلا إن كان السابق مقفلاً فيبقى انتقاله كما هو
        // (القفل يمنع مسح إعداداته من عملية على جاره)
        project.clips.getOrNull(index - 1)
            ?.takeIf { !it.locked }?.transitionAfter = null
        project.normalize()
        return true
    }

    /** نقل مقطع إلى موضع جديد (إعادة ترتيب بالسحب). */
    fun moveClip(project: StudioProject, clipId: String, toIndex: Int): Boolean {
        val from = project.clips.indexOfFirst { it.id == clipId }
        if (from < 0) return false
        val clip = project.clips[from]
        if (clip.locked) return false
        val target = toIndex.coerceIn(0, project.clips.lastIndex)
        if (target == from) return false
        // الحدود الثلاثة المتأثرة (خلف المنقول، والمنقول نفسه،
        // وخلف موضعه الجديد) صارت بين مقاطع أخرى: انتقالاتها
        // القديمة تُمسح بدل أن تظهر على حدود لم تُختر لها
        // جار مقفل يبقى انتقاله عليه بدل مسحه من عملية ترتيب
        project.clips.getOrNull(from - 1)
            ?.takeIf { !it.locked }?.transitionAfter = null
        clip.transitionAfter = null
        project.clips.removeAt(from)
        project.clips.add(target, clip)
        project.clips.getOrNull(target - 1)
            ?.takeIf { !it.locked }?.transitionAfter = null
        project.normalize()
        return true
    }

    /**
     * قص حافة خط زمني بالسحب: [leftEdge] الحافة اليسرى (بداية المقطع)
     * تُسحب إلى زمن مشروع [targetMs]، أو اليمنى (نهايته).
     * دلتا المشروع تُترجم لمسافة مصدر بسرعة الحافة، والمنحنى يُعاد
     * تطبيعه على الجزء الباقي. الصورة/التجميد: تعديل مدة.
     */
    fun trimEdge(
        project: StudioProject, clipId: String, leftEdge: Boolean, targetMs: Long
    ): Boolean {
        val index = project.clips.indexOfFirst { it.id == clipId }
        if (index < 0) return false
        val clip = project.clips[index]
        if (clip.locked) return false
        val start = project.clipStartMs(index)
        val deltaProject = if (leftEdge) targetMs - start
            else targetMs - (start + clip.durationMs)
        if (deltaProject == 0L) return false
        val oldDuration = clip.durationMs
        val snapshot = motionSnapshot(clip)

        when {
            clip.isImage -> {
                val current = ClipMath.imageDurationMs(clip)
                val next = if (leftEdge) current - deltaProject
                    else current + deltaProject
                setImageDuration(clip, next)
            }
            ClipMath.isFreeze(clip) -> {
                val next = if (leftEdge) clip.freezeDurationMs - deltaProject
                    else clip.freezeDurationMs + deltaProject
                clip.freezeDurationMs = next.coerceIn(
                    ClipMath.MIN_CLIP_MS, ClipMath.MAX_FREEZE_MS
                )
            }
            else -> {
                val len = ClipMath.sourceLenMs(clip)
                val edgeSpeed = ClipMath.speedAtU(clip, if (leftEdge) 0.0 else 1.0)
                // موجب = تقصير من هذه الحافة، سالب = تمديد إن توفر مصدر
                val shortenProject = if (leftEdge) deltaProject else -deltaProject
                val shortenSource = (shortenProject * edgeSpeed).toLong()
                // حدّ البقاء زمني داخل trimPlaybackSide (مدة خط لا
                // طول مصدر): إعادة فرض 100ms مصدر هنا كانت تحبس
                // مقطعاً بطيئاً قصيراً فوق حدّه الزمني بكثير
                trimPlaybackSide(clip, fromStart = leftEdge, shortenSourceMs = shortenSource)
                if (len == ClipMath.sourceLenMs(clip) && shortenSource != 0L) {
                    // وصل حد المصدر ولم يتغير شيء
                }
            }
        }
        adjustMotionAfterTrim(
            clip, snapshot,
            if (leftEdge) oldDuration - clip.durationMs else 0L
        )
        project.normalize()
        return true
    }

    /**
     * قص حافة سحباً إلى مدة خط زمني مطلقة [newDurationMs] (من مدة
     * بداية الإيماءة). هذا هو مسار السحب الصحيح: بداية المقطع الرئيسي
     * لا تتحرك عند قص حافته اليسرى (المقاطع متسلسلة بلا فجوات)، فقص
     * بدلتا من البداية الحالية كان يعيد تطبيق نفس الدلتا مع كل حدث
     * حركة عند نفس موضع الإصبع فيأكل المقطع حتى الحد الأدنى. هنا
     * تكرار نفس الهدف بلا أثر (أو تقارب صغير مع المنحنى).
     */
    fun trimToDuration(
        project: StudioProject, clipId: String,
        leftEdge: Boolean, newDurationMs: Long
    ): Boolean {
        val clip = project.clipById(clipId) ?: return false
        if (clip.locked) return false
        val target = newDurationMs.coerceAtLeast(ClipMath.MIN_CLIP_MS)
        val deltaProject = clip.durationMs - target // موجب = تقصير
        if (deltaProject == 0L) return false
        val oldDuration = clip.durationMs
        val snapshot = motionSnapshot(clip)
        when {
            clip.isImage -> setImageDuration(clip, target)
            ClipMath.isFreeze(clip) -> clip.freezeDurationMs = target
                .coerceIn(ClipMath.MIN_CLIP_MS, ClipMath.MAX_FREEZE_MS)
            else -> {
                val edgeSpeed = ClipMath.speedAtU(clip, if (leftEdge) 0.0 else 1.0)
                trimPlaybackSide(
                    clip, fromStart = leftEdge,
                    shortenSourceMs = (deltaProject * edgeSpeed).toLong()
                )
            }
        }
        adjustMotionAfterTrim(
            clip, snapshot,
            if (leftEdge) oldDuration - clip.durationMs else 0L
        )
        project.normalize()
        return true
    }

    /**
     * تقصير/تمديد جهة التشغيل بمقدار مصدر [shortenSourceMs]
     * (سالب = تمديد ضمن حدود المصدر). يراعي العكس والمنحنى.
     */
    private fun trimPlaybackSide(clip: VideoClip, fromStart: Boolean, shortenSourceMs: Long) {
        val lenBefore = ClipMath.sourceLenMs(clip)
        if (lenBefore <= 0L) return
        val segStart = clip.trimStartMs
        val segEnd = segStart + lenBefore
        // حدود التمديد المتاحة من جهة التشغيل المطلوبة
        val extendRoom = when {
            fromStart && !clip.reversed -> segStart
            fromStart && clip.reversed -> clip.sourceDurationMs - segEnd
            !fromStart && !clip.reversed -> clip.sourceDurationMs - segEnd
            else -> segStart
        }
        // أقصى تقصير يبقي مدة الخط ≥ MIN_CLIP_MS بخريطة سرعة الجزء
        // الباقي، لا يبقي MIN_CLIP_MS من المصدر: 150ms عند ×0.1
        // (1500ms خط) تُقصّ إلى 50ms مصدر (500ms خط) ولا تُحبس
        // عند 1000ms خط. وlenBefore الأصغر من الحد لا ينهار به
        // coerceIn لأن الباقي الأدنى لا يتجاوز الطول الحالي
        val minRetained = ClipMath.minRetainedSourceMs(clip, fromStart)
        val shorten = shortenSourceMs.coerceIn(
            -max(0L, extendRoom), max(0L, lenBefore - minRetained)
        )
        if (shorten == 0L) return
        // إعادة تطبيع المنحنى على النطاق الباقي من u
        val frac = shorten.toDouble() / lenBefore
        clip.speedPoints = remapCurve(clip, fromStart, frac)
        when {
            fromStart && !clip.reversed -> clip.trimStartMs = segStart + shorten
            fromStart && clip.reversed -> clip.trimEndMs = segEnd - shorten
            !fromStart && !clip.reversed -> clip.trimEndMs = segEnd - shorten
            else -> clip.trimStartMs = segStart + shorten
        }
        if (clip.trimEndMs >= clip.sourceDurationMs) clip.trimEndMs = 0L
    }

    /** منحنى بعد قص كسر [frac] من جهة البداية/النهاية (سالب = تمديد). */
    private fun remapCurve(
        clip: VideoClip, fromStart: Boolean, frac: Double
    ): MutableList<SpeedPoint> {
        val pts = ClipMath.curvePoints(clip)
        if (pts.isEmpty()) return mutableListOf()
        return if (fromStart) {
            val kept = pts.filter { it.u > frac }
                .map {
                    SpeedPoint(
                        ((it.u - frac) / (1.0 - frac)).toFloat().coerceIn(0f, 1f),
                        it.speed
                    )
                }.toMutableList()
            val edgeSpeed = ClipMath.speedAtU(clip, frac.coerceIn(0.0, 1.0))
            kept.add(0, SpeedPoint(0f, edgeSpeed))
            if (kept.none { it.u == 1f }) kept += SpeedPoint(1f, edgeSpeed)
            kept
        } else {
            val limit = 1.0 - frac
            val kept = pts.filter { it.u < limit }
                .map {
                    SpeedPoint(
                        (it.u / limit).toFloat().coerceIn(0f, 1f), it.speed
                    )
                }.toMutableList()
            val edgeSpeed = ClipMath.speedAtU(clip, limit.coerceIn(0.0, 1.0))
            if (kept.none { it.u == 0f }) kept.add(0, SpeedPoint(0f, edgeSpeed))
            kept += SpeedPoint(1f, edgeSpeed)
            kept
        }
    }

    /**
     * قص دقيق بحدّي مصدر (منزلقات/±إطار في اللوحة). للصورة/التجميد
     * يُفسَّر [newEndMs]-[newStartMs] مدة عرض.
     */
    fun setTrim(
        project: StudioProject, clipId: String, newStartMs: Long, newEndMs: Long
    ): Boolean {
        val clip = project.clipById(clipId) ?: return false
        if (clip.locked) return false
        val snapshot = motionSnapshot(clip)
        var leftShiftMs = 0L
        when {
            clip.isImage -> setImageDuration(clip, newEndMs - newStartMs)
            ClipMath.isFreeze(clip) -> {
                clip.freezeDurationMs = (newEndMs - newStartMs).coerceIn(
                    ClipMath.MIN_CLIP_MS, ClipMath.MAX_FREEZE_MS
                )
            }
            else -> {
                // حدود مصدر بحدّ بقاء زمني لا مصدري: نافذة 50ms عند
                // ×0.1 مدتها 500ms على الخط فصالحة وقابلة للتحرير،
                // وفرض 100ms مصدر كان يحبسها. تُبنى النافذة أولاً
                // بحدّ 1ms ثم تُوسَّع إن نزلت مدتها عن الحد الزمني
                var start = newStartMs.coerceIn(
                    0L, max(0L, clip.sourceDurationMs - 1L)
                )
                var end = newEndMs.coerceIn(
                    start + 1L, max(start + 1L, clip.sourceDurationMs)
                )
                // مدة خط نافذة مرشحة بخريطة سرعتها المعاد تطبيعها،
                // على نسخة حتى لا يتغير المقطع قبل حسم الحدود
                fun candidateDurationMs(s: Long, e: Long): Double {
                    val probe = clip.copy(
                        trimStartMs = s,
                        trimEndMs = if (e >= clip.sourceDurationMs) 0L else e,
                        speedPoints = remappedCurveFor(clip, s, e)
                    )
                    return ClipMath.sourceToProjectMs(
                        probe, (e - s).toDouble()
                    )
                }
                // توسيع النافذة القصيرة زمنياً: الطرف الذي لم يتحرك
                // يثبت ويتراجع المتحرك، وإن تحركا معاً تُوسَّع النهاية
                // ثم البداية. وإن بلغ الطرف المفضّل حدّ المصدر وبقي
                // مصدر في الطرف الآخر يُوسَّع الآخر بدل الدوران على
                // حدّ لا يتحرك ثم اعتماد نافذة دون الحد. كل دورة
                // توسّع الامتداد فعلاً ما دام مصدر باقياً، والتقدير
                // بالتناسب قد يقلّ عند التمدد لمنطقة أسرع فيُعاد
                // القياس على المرشح نفسه قبل أي اعتماد
                val oldStart = clip.trimStartMs
                val oldEnd = oldStart + ClipMath.sourceLenMs(clip)
                var guard = 0
                while (guard++ < 64) {
                    val dur = candidateDurationMs(start, end)
                    if (dur >= ClipMath.MIN_CLIP_MS.toDouble() ||
                        (start <= 0L && end >= clip.sourceDurationMs)
                    ) break
                    val span = (end - start).toDouble()
                    val neededSpan = if (dur > 0.0) {
                        kotlin.math.ceil(
                            span * ClipMath.MIN_CLIP_MS / dur
                        ).toLong()
                    } else ClipMath.MIN_CLIP_MS
                    val deficit = max(1L, neededSpan - (end - start))
                    val preferStart = when {
                        start != oldStart && end == oldEnd -> true
                        end != oldEnd && start == oldStart -> false
                        end < clip.sourceDurationMs -> false
                        else -> true
                    }
                    val beforeStart = start
                    val beforeEnd = end
                    if (preferStart) {
                        start = max(0L, start - deficit)
                        // البداية عند حدّ المصدر: الباقي من النهاية
                        if (start == beforeStart) {
                            end = min(clip.sourceDurationMs, end + deficit)
                        }
                    } else {
                        end = min(clip.sourceDurationMs, end + deficit)
                        // النهاية عند حدّ المصدر: الباقي من البداية
                        if (end == beforeEnd) {
                            start = max(0L, start - deficit)
                        }
                    }
                    if (start == beforeStart && end == beforeEnd) break
                }
                // لا نجاح كاذب: مرشح ما زال دون الحد الزمني (المصدر
                // كله قصير سريع أصلاً) يُرفض والمقطع كما هو، بدل
                // اعتماد نافذة مدتها على الخط دون الحد الأدنى
                if (candidateDurationMs(start, end) <
                    ClipMath.MIN_CLIP_MS.toDouble()
                ) return false
                // إزاحة بداية التشغيل على الخط تُقاس بخريطة سرعة ما
                // قبل القصّ حتماً: قياسها بالمنحنى المعاد تطبيعه على
                // النافذة الجديدة مع حدود قديمة كان يزيح الكي فريم
                // خطأً (منحدر 1×←3× مقصوص من ثانية 5: 2231 بدل 3466)
                val segStart0 = clip.trimStartMs
                val segEnd0 = segStart0 + ClipMath.sourceLenMs(clip)
                val dFrom = if (clip.reversed) {
                    (segEnd0 - end).toDouble()
                } else {
                    (start - segStart0).toDouble()
                }
                leftShiftMs = preTrimShiftMs(clip, dFrom)
                clip.speedPoints = remappedCurveFor(clip, start, end)
                clip.trimStartMs = start
                clip.trimEndMs = if (end >= clip.sourceDurationMs) 0L else end
            }
        }
        adjustMotionAfterTrim(clip, snapshot, leftShiftMs)
        project.normalize()
        return true
    }

    /** منحنى [clip] معاداً تطبيعه على نافذة مصدر [start]..[end] جديدة. */
    private fun remappedCurveFor(
        clip: VideoClip, start: Long, end: Long
    ): MutableList<SpeedPoint> {
        val oldLen = ClipMath.sourceLenMs(clip).toDouble()
        if (oldLen <= 0.0 || !ClipMath.hasCurve(clip)) {
            return clip.speedPoints.map { it.copy() }.toMutableList()
        }
        val segStart = clip.trimStartMs
        val segEnd = segStart + oldLen
        // نطاق التشغيل الجديد داخل إحداثي d القديم
        val dFrom: Double
        val dTo: Double
        if (clip.reversed) {
            dFrom = segEnd - end
            dTo = segEnd - start
        } else {
            dFrom = (start - segStart).toDouble()
            dTo = (end - segStart).toDouble()
        }
        return remapCurveRange(clip, dFrom / oldLen, dTo / oldLen)
    }

    /**
     * زمن خط يقابل مسافة مصدر [dFrom] من بداية تشغيل [clip] بخريطته
     * الحالية (قبل أي قصّ)، مع استقراء بسرعة الحافة خارج النطاق
     * الحالي عند التمديد بدل تثبيته عند الصفر/النهاية.
     */
    private fun preTrimShiftMs(clip: VideoClip, dFrom: Double): Long {
        val len = ClipMath.sourceLenMs(clip).toDouble()
        val shift = when {
            dFrom < 0.0 -> dFrom / ClipMath.speedAtU(clip, 0.0)
            dFrom > len -> ClipMath.sourceToProjectMs(clip, len) +
                (dFrom - len) / ClipMath.speedAtU(clip, 1.0)
            else -> ClipMath.sourceToProjectMs(clip, dFrom)
        }
        return kotlin.math.round(shift).toLong()
    }

    private fun remapCurveRange(
        clip: VideoClip, uFrom: Double, uTo: Double
    ): MutableList<SpeedPoint> {
        val pts = ClipMath.curvePoints(clip)
        if (pts.isEmpty() || uTo <= uFrom) return mutableListOf()
        // نافذة قص جديدة منفصلة كلياً عن القديمة: إعادة التطبيع كانت
        // تسطّح المنحنى لسرعة الحافة، والأصدق إبقاء شكله على النافذة
        if (uTo <= 0.0 || uFrom >= 1.0) return pts.map { it.copy() }.toMutableList()
        val span = uTo - uFrom
        val kept = pts.filter { it.u > uFrom && it.u < uTo }
            .map { SpeedPoint(((it.u - uFrom) / span).toFloat(), it.speed) }
            .toMutableList()
        kept.add(0, SpeedPoint(0f, ClipMath.speedAtU(clip, uFrom.coerceIn(0.0, 1.0))))
        kept += SpeedPoint(1f, ClipMath.speedAtU(clip, uTo.coerceIn(0.0, 1.0)))
        return kept
    }

    fun setImageDuration(clip: VideoClip, durationMs: Long) {
        val dur = durationMs.coerceIn(ClipMath.MIN_CLIP_MS, ClipMath.MAX_IMAGE_MS)
        clip.trimStartMs = 0L
        clip.trimEndMs = 0L
        clip.sourceDurationMs = dur
    }

    /**
     * تجميد إطار عند زمن مشروع [atMs] داخل مقطع فيديو: يقسّم عنده
     * ويُدخل مقطع تجميد بمدة [freezeMs] بين النصفين (أو في الطرف إن
     * كان رأس التشغيل عند حافة). يعيد مقطع التجميد.
     */
    fun freezeAt(
        project: StudioProject, clipId: String, atMs: Long, freezeMs: Long = 2000L
    ): VideoClip? =
        (freezeAtResult(project, clipId, atMs, freezeMs)
            as? ClipOpResult.Success)?.clip

    /**
     * كـ[freezeAt] لكن الرفض مميز: تجميد وسطي يحتاج خانتين فرفضه
     * [ClipOpResult.CapacityFull] بـneededSlots=2 (لا رسالة انتقال)،
     * وتجميد حافة يحتاج خانة فينجح إن بقيت واحدة، وداخل انتقال أو
     * مقفل/صورة/تجميد [ClipOpResult.Rejected].
     */
    fun freezeAtResult(
        project: StudioProject, clipId: String, atMs: Long,
        freezeMs: Long = 2000L
    ): ClipOpResult {
        val index = project.clips.indexOfFirst { it.id == clipId }
        if (index < 0) return ClipOpResult.Rejected
        val clip = project.clips[index]
        if (clip.locked || clip.isImage || ClipMath.isFreeze(clip)) {
            return ClipOpResult.Rejected
        }
        // تجميد داخل نافذة انتقال: التقسيم الداخلي مرفوض أصلاً،
        // وبلا هذا الحارس كان يسقط لفرع الحافة فيُدخل التجميد
        // قبل المقطع كله أو بعده بصمت في موضع غير المطلوب
        val window = TransitionMath.windowAt(project, atMs)
        if (window != null && atMs > window.startMs &&
            (index == window.index || index == window.index + 1)
        ) return ClipOpResult.Rejected
        val offset = (atMs - project.clipStartMs(index))
            .coerceIn(0L, clip.durationMs)
        val canSplit = offset >= ClipMath.MIN_CLIP_MS &&
            offset <= clip.durationMs - ClipMath.MIN_CLIP_MS &&
            ClipMath.sourceLenMs(clip) >= 2L
        // حجز الخانات قبل التقسيم: تجميد داخل مقطع يحتاج خانة
        // للنصف الأيمن وأخرى للتجميد، وبـ511 مقطعاً كان التقسيم
        // يأخذ الأخيرة ثم يُسقط التطبيع النصف الأيمن عند إدخال
        // التجميد مع تأكيد نجاح. تجميد الحافة يحتاج خانة واحدة
        val neededSlots = if (canSplit) 2 else 1
        if (!hasClipSlots(project, neededSlots)) {
            return capacityFull(project, neededSlots)
        }
        val frameSourceMs = ClipMath.sourceTimeAt(clip, offset)
            .coerceIn(0L, max(0L, clip.sourceDurationMs - 40L))
        val freeze = VideoClip(
            uri = clip.uri,
            name = "تجميد • ${clip.name}",
            sourceDurationMs = clip.sourceDurationMs,
            trimStartMs = frameSourceMs,
            isImage = false,
            hasAudio = false,
            width = clip.width,
            height = clip.height,
            freezeDurationMs = freezeMs.coerceIn(
                ClipMath.MIN_CLIP_MS, ClipMath.MAX_FREEZE_MS
            ),
            fps = clip.fps,
            // التجميد يرث فلتر مصدره حتى لا يقفز اللون عند إدخاله
            color = clip.color?.copy(),
            // ويرث إطاره حتى لا يقفز الحجم/القصّ عند إدخاله
            frame = clip.frame?.copy(),
            // ويرث كاميرا/مؤثر مصدره بلا كي فريم (إطار ثابت)
            // ويرث تحسين الصورة (ضوضاء/حدة/إضاءة) بلا تثبيت
            // ولا صوت: إطار ثابت صامت
            enhance = clip.enhance?.copy()?.apply {
                stabilize = 0f
                audioDenoise = 0f
                loudnessMode = "none"
            },
            motion = clip.motion?.deepCopy()?.apply {
                keyframes = mutableListOf()
                // مدة كاميرا المصدر قد تتجاوز مدة التجميد
                if (cameraDurationMs > 0L) {
                    cameraDurationMs = min(
                        cameraDurationMs,
                        max(1L, freezeMs.coerceIn(
                            ClipMath.MIN_CLIP_MS,
                            ClipMath.MAX_FREEZE_MS
                        ))
                    )
                }
            }
        )
        val split = if (canSplit) {
            splitClip(project, clipId, project.clipStartMs(index) + offset)
        } else null
        if (split != null) {
            // بين النصفين والتجميد لا انتقال، والأيمن ورث انتقال
            // الحدّ التالي من التقسيم أصلاً
            freeze.transitionAfter = null
            project.clips.add(index + 1, freeze)
        } else if (offset <= clip.durationMs / 2) {
            // تجميد قبل المقطع: حدّ السابق انقسم فينتقل انتقاله
            // للتجميد (يبقى مؤدياً للمقطع نفسه)
            val predecessor = project.clips.getOrNull(index - 1)
            if (predecessor != null && !predecessor.locked) {
                freeze.transitionAfter = predecessor.transitionAfter
                predecessor.transitionAfter = null
            } else {
                freeze.transitionAfter = null
            }
            project.clips.add(index, freeze)
        } else {
            // تجميد بعد المقطع: انتقال المقطع للتالي ينتقل للتجميد
            freeze.transitionAfter = clip.transitionAfter
            clip.transitionAfter = null
            project.clips.add(index + 1, freeze)
        }
        project.normalize()
        return ClipOpResult.Success(freeze)
    }

    /**
     * استبدال وسائط مقطع مع الحفاظ على القص/السرعة/المنحنى/العكس/المستوى
     * قدر الإمكان: القص يُقصّ على مدة المصدر الجديد، والصورة↔فيديو
     * يحوّل النوع بمدة عرض محفوظة للصورة.
     */
    fun replaceClip(
        project: StudioProject, clipId: String, replacement: VideoClip
    ): Boolean {
        val clip = project.clipById(clipId) ?: return false
        if (clip.locked) return false
        val oldDuration = clip.durationMs
        val oldSourceLen = ClipMath.sourceLenMs(clip)
        clip.uri = replacement.uri
        clip.name = replacement.name
        clip.width = replacement.width
        clip.height = replacement.height
        clip.fps = replacement.fps
        if (replacement.isImage) {
            clip.isImage = true
            clip.hasAudio = false
            clip.freezeDurationMs = 0L
            clip.reversed = false
            clip.speed = 1f
            clip.speedPoints = mutableListOf()
            setImageDuration(clip, oldDuration)
        } else {
            val wasImageOrFreeze = clip.isImage || ClipMath.isFreeze(clip)
            clip.isImage = false
            clip.hasAudio = replacement.hasAudio
            clip.sourceDurationMs = replacement.sourceDurationMs
            if (wasImageOrFreeze) {
                clip.freezeDurationMs = 0L
                clip.trimStartMs = 0L
                clip.trimEndMs = min(
                    oldDuration, replacement.sourceDurationMs
                ).takeIf { it >= ClipMath.MIN_CLIP_MS } ?: 0L
                if (clip.trimEndMs >= clip.sourceDurationMs) clip.trimEndMs = 0L
            } else {
                // قص محفوظ بطوله: إن تجاوز المصدر الأقصر أُزيح النافذة
                // يساراً بدل سحقها لآخر 100ms (قص 8-10ث على مصدر 5ث
                // كان يصير 4.9-5ث وتختفي مدة المقطع تقريباً)
                val newLen = min(oldSourceLen, clip.sourceDurationMs)
                clip.trimStartMs = clip.trimStartMs.coerceIn(
                    0L, max(0L, clip.sourceDurationMs - newLen)
                )
                val end = clip.trimStartMs + newLen
                clip.trimEndMs = if (end >= clip.sourceDurationMs) 0L else end
            }
        }
        // الاستبدال يحفظ الحركة/المؤثر/الكي فريم، وإزاحاته
        // تُقاس على المدة الجديدة إن تغيرت
        MotionOps.scaleKeyframes(clip, oldDuration, clip.durationMs)
        MotionOps.clampCameraDuration(clip)
        project.normalize()
        return true
    }

    /** سرعة ثابتة (تلغي المنحنى). */
    fun setSpeed(project: StudioProject, clipId: String, speed: Float): Boolean {
        val clip = project.clipById(clipId) ?: return false
        if (clip.locked || clip.isImage || ClipMath.isFreeze(clip)) return false
        val oldDuration = clip.durationMs
        clip.speed = speed.coerceIn(ClipMath.MIN_SPEED, ClipMath.MAX_SPEED)
        clip.speedPoints = mutableListOf()
        MotionOps.scaleKeyframes(clip, oldDuration, clip.durationMs)
        MotionOps.clampCameraDuration(clip)
        project.normalize()
        return true
    }

    /** منحنى سرعة من نقاط (u, سرعة)؛ أقل من نقطتين يلغيه. */
    fun setSpeedCurve(
        project: StudioProject, clipId: String, points: List<SpeedPoint>
    ): Boolean {
        val clip = project.clipById(clipId) ?: return false
        if (clip.locked || clip.isImage || ClipMath.isFreeze(clip)) return false
        val oldDuration = clip.durationMs
        clip.speedPoints = points
            .map {
                SpeedPoint(
                    it.u.coerceIn(0f, 1f),
                    it.speed.coerceIn(ClipMath.MIN_SPEED, ClipMath.MAX_SPEED)
                )
            }
            .distinctBy { it.u }.sortedBy { it.u }.toMutableList()
        if (clip.speedPoints.size < 2) clip.speedPoints = mutableListOf()
        MotionOps.scaleKeyframes(clip, oldDuration, clip.durationMs)
        MotionOps.clampCameraDuration(clip)
        project.normalize()
        return true
    }

    /** منحنيات جاهزة: اسم عربي -> نقاط عند u=0/.25/.5/.75/1. */
    val CURVE_PRESETS: List<Pair<String, List<Float>>> = listOf(
        "تصاعد" to listOf(0.3f, 0.6f, 1f, 1.8f, 3f),
        "تباطؤ" to listOf(3f, 1.8f, 1f, 0.6f, 0.3f),
        "بطيء ثم سريع" to listOf(0.25f, 0.4f, 2.5f, 2.5f, 0.5f),
        "سريع ثم بطيء" to listOf(2.5f, 2.5f, 0.3f, 0.3f, 2f),
        "نبضة وسط" to listOf(1f, 1f, 0.2f, 1f, 1f)
    )

    fun curvePresetPoints(speeds: List<Float>): List<SpeedPoint> =
        speeds.mapIndexed { i, s ->
            SpeedPoint(i.toFloat() / max(1, speeds.lastIndex), s)
        }
}
