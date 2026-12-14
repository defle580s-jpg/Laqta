package com.tharunbirla.librecuts.studio

/**
 * قوالب جاهزة وشخصية (2.5): وصفة أسلوب فقط — نسبة إطار وفلتر
 * وانتقالات وحركة كاميرا ونصوص عناوين قابلة للتعديل ونمط ترجمة —
 * تُطبّق على وسائط المستخدم نفسه. لا محتوى جاهز ولا ادعاء:
 * النصوص عناصر نائبة يكتب فوقها المستخدم.
 * الحقل null = «لا تلمس» حتى لا يمحو قالبٌ إعداداً لا يعنيه.
 */
data class TemplateText(
    var text: String = "",
    var anchor: String = "start",   // start | end (قبل نهاية المشروع)
    var offsetMs: Long = 0L,
    var durationMs: Long = 3000L,
    var xFrac: Float = 0.5f,
    var yFrac: Float = 0.5f,
    var sizeFrac: Float = 0.055f,
    var color: Int = 0xFFFFFFFF.toInt(),
    var bgColor: Int = 0,
    var animIn: String = "fade",
    var animOut: String = "fade"
)

data class StudioTemplate(
    var id: String = newId(),
    var name: String = "قالب",
    var desc: String = "",
    var personal: Boolean = false,
    var createdAt: Long = System.currentTimeMillis(),
    var aspect: String? = null,
    var filterId: String? = null,        // "none" = إزالة الفلتر
    var filterStrength: Float = 0.8f,
    var transitionType: String? = null,  // "none" = إزالة الانتقالات
    var transitionMs: Long = 500L,
    var camera: String? = null,          // "none" = إيقاف حركة الكاميرا
    var cameraStrength: Float = 0.45f,
    var frameFit: String? = null,        // contain | fill | stretch
    var frameBg: String? = null,         // black | white | color | blur | gradient
    var frameBgColor: Int = 0xFF23232D.toInt(),
    var imageMs: Long = 0L,              // >0: مدة عرض كل صورة (عرض صور)
    var texts: MutableList<TemplateText> = mutableListOf(),
    var subtitleStyle: SubtitleStyle? = null
) {
    /** حراسة قوالب شخصية محمّلة من JSON قديم/مصنوع. */
    fun normalizeTemplate() {
        if (id.isNullOrEmpty() ||
            !id.all { it.isLetterOrDigit() || it == '-' || it == '_' }
        ) id = newId()
        if (name.isNullOrBlank()) name = "قالب"
        if (desc == null) desc = ""
        if (texts == null) texts = mutableListOf()
        texts = texts.filterNotNull()
            .filter { !it.text.isNullOrBlank() }
            .take(TemplateMath.MAX_TEXTS).toMutableList()
        texts.forEach { t ->
            if (t.anchor != "end") t.anchor = "start"
            t.offsetMs = t.offsetMs.coerceIn(0L, 3_600_000L)
            t.durationMs = t.durationMs.coerceIn(200L, 60_000L)
            t.xFrac = finiteFrac(t.xFrac, 0.5f)
            t.yFrac = finiteFrac(t.yFrac, 0.5f)
            t.sizeFrac = if (t.sizeFrac.isFinite()) {
                t.sizeFrac.coerceIn(0.015f, 0.20f)
            } else 0.055f
            if (t.animIn !in TemplateMath.ANIMS) t.animIn = "fade"
            if (t.animOut !in TemplateMath.ANIMS) t.animOut = "fade"
        }
        if (aspect != null && FrameMath.ASPECTS.none { it.id == aspect }) {
            aspect = null
        }
        if (filterId != null && filterId != "none" &&
            ColorMath.PRESETS.none { it.id == filterId }
        ) filterId = null
        if (transitionType != null && transitionType != "none" &&
            !TransitionMath.isKnownType(transitionType)
        ) transitionType = null
        if (camera != null && MotionMath.CAMERAS.none { it.id == camera }) {
            camera = null
        }
        if (frameFit != null && frameFit !in setOf("contain", "fill", "stretch")) {
            frameFit = null
        }
        if (frameBg != null &&
            frameBg !in setOf("black", "white", "color", "blur", "gradient")
        ) frameBg = null
        filterStrength = if (filterStrength.isFinite()) {
            filterStrength.coerceIn(0f, 1f)
        } else 0.8f
        cameraStrength = if (cameraStrength.isFinite()) {
            cameraStrength.coerceIn(0f, 1f)
        } else 0.45f
        transitionMs = transitionMs.coerceIn(100L, 2000L)
        imageMs = imageMs.coerceIn(0L, 60_000L)
    }

    private fun finiteFrac(v: Float, fallback: Float): Float =
        if (v.isFinite()) v.coerceIn(0f, 1f) else fallback
}

object TemplateMath {
    const val MAX_TEXTS = 12
    val ANIMS = setOf(
        "none", "fade", "slide_up", "slide_down",
        "slide_left", "slide_right", "zoom"
    )

    data class ApplyResult(
        val clipsStyled: Int,
        val transitionsSet: Int,
        val textsAdded: Int,
        val lockedSkipped: Int
    )

    /** القوالب الجاهزة بأسماء وصفية صادقة. */
    fun builtins(): List<StudioTemplate> = listOf(
        StudioTemplate(
            id = "builtin-story", name = "قصة عمودية",
            desc = "إطار 9:16 يملأ الشاشة، فلتر حيوي، تقريب هادئ، " +
                "عنوان أعلى ووصف أسفل. عدّل النصوص بعد التطبيق.",
            aspect = "9:16", filterId = "vivid", filterStrength = 0.7f,
            transitionType = "slide_up", transitionMs = 400L,
            camera = "zoom_in", cameraStrength = 0.4f,
            frameFit = "fill", frameBg = "blur",
            texts = mutableListOf(
                TemplateText(
                    "عنوانك هنا", "start", 0L, 3500L,
                    yFrac = 0.14f, sizeFrac = 0.065f,
                    animIn = "slide_down"
                ),
                TemplateText(
                    "اكتب وصفاً قصيراً", "start", 400L, 3500L,
                    yFrac = 0.86f, sizeFrac = 0.042f
                ),
                TemplateText(
                    "تابع للمزيد", "end", 0L, 2500L,
                    yFrac = 0.82f, sizeFrac = 0.05f, animIn = "zoom"
                )
            )
        ),
        StudioTemplate(
            id = "builtin-product", name = "إعلان منتج",
            desc = "إطار 4:5، ألوان حيوية وتقريب نحو المنتج، اسم " +
                "ومزية ونداء أخير. ضع مقاطع منتجك وعدّل النصوص.",
            aspect = "4:5", filterId = "vivid", filterStrength = 0.8f,
            transitionType = "fade", transitionMs = 350L,
            camera = "zoom_in", cameraStrength = 0.6f,
            frameFit = "fill", frameBg = "black",
            texts = mutableListOf(
                TemplateText(
                    "اسم المنتج", "start", 0L, 3000L,
                    yFrac = 0.12f, sizeFrac = 0.07f, animIn = "zoom"
                ),
                TemplateText(
                    "أهم ميزة هنا", "start", 3200L, 3000L,
                    yFrac = 0.84f, sizeFrac = 0.05f,
                    bgColor = 0xAA000000.toInt(), animIn = "slide_up"
                ),
                TemplateText(
                    "اطلبه الآن", "end", 0L, 2500L,
                    yFrac = 0.5f, sizeFrac = 0.075f,
                    bgColor = 0xFFFF7A1A.toInt(), animIn = "zoom"
                )
            )
        ),
        StudioTemplate(
            id = "builtin-cinematic", name = "عنوان سينمائي",
            desc = "إطار عريض 21:9 بهوامش سوداء، فلتر سينمائي، " +
                "انزلاق بطيء وتلاشٍ طويل وعنوان كبير بالوسط.",
            aspect = "21:9", filterId = "cinematic", filterStrength = 0.9f,
            transitionType = "fade", transitionMs = 800L,
            camera = "pan_right", cameraStrength = 0.35f,
            frameFit = "contain", frameBg = "black",
            texts = mutableListOf(
                TemplateText(
                    "عنوان الفيلم", "start", 500L, 4000L,
                    yFrac = 0.5f, sizeFrac = 0.09f
                ),
                TemplateText(
                    "اسمك هنا", "start", 500L, 4000L,
                    yFrac = 0.66f, sizeFrac = 0.038f
                )
            )
        ),
        StudioTemplate(
            id = "builtin-subtitle", name = "ترجمة سفلية",
            desc = "إطار 16:9 ونمط ترجمة واضح أسفل الشاشة. " +
                "اكتب أسطرك أو استورد ملف SRT من أداة الترجمة — " +
                "لا تفريغ تلقائياً هنا.",
            aspect = "16:9", filterId = null,
            transitionType = "fade", transitionMs = 300L,
            camera = "none",
            frameFit = "contain", frameBg = "black",
            texts = mutableListOf(
                TemplateText(
                    "عنوان الحلقة", "start", 0L, 3000L,
                    yFrac = 0.10f, sizeFrac = 0.05f,
                    bgColor = 0x88000000.toInt()
                )
            ),
            subtitleStyle = SubtitleStyle(
                presetId = "classic", sizeFrac = 0.055f,
                bgAlpha = 0.65f, position = "bottom"
            )
        ),
        StudioTemplate(
            id = "builtin-slideshow", name = "عرض صور",
            desc = "إطار مربع 1:1، كل صورة 3 ثوانٍ بتلاشٍ وتقريب " +
                "هادئ وفلتر دافئ. أضف صورك وعدّل العنوانين.",
            aspect = "1:1", filterId = "warm", filterStrength = 0.6f,
            transitionType = "fade", transitionMs = 600L,
            camera = "zoom_in", cameraStrength = 0.5f,
            frameFit = "fill", frameBg = "blur",
            imageMs = 3000L,
            texts = mutableListOf(
                TemplateText(
                    "ذكرياتنا", "start", 0L, 3000L,
                    yFrac = 0.14f, sizeFrac = 0.065f, animIn = "slide_down"
                ),
                TemplateText(
                    "نهاية العرض", "end", 0L, 2500L,
                    yFrac = 0.86f, sizeFrac = 0.05f
                )
            )
        )
    )

    /**
     * تطبيق القالب على مشروع (جديد فارغ أو فيه وسائط المستخدم).
     * المقاطع المقفلة لا تُلمس. نصوص المشروع الحالية تُستبدل
     * بنصوص القالب (الواجهة تؤكد قبل التطبيق على مشروع قائم).
     * مشروع فارغ: نصوص النهاية تُحسب على مدة اسمية 15 ثانية
     * ويعيد المستخدم توقيتها بعد إضافة الوسائط إن لزم.
     */
    fun applyTo(
        template: StudioTemplate, project: StudioProject
    ): ApplyResult {
        template.normalizeTemplate()
        template.aspect?.let { project.aspect = it }
        var styled = 0
        var locked = 0
        project.clips.forEach { clip ->
            if (clip.locked) {
                locked++
                return@forEach
            }
            styled++
            template.filterId?.let { fid ->
                clip.color = if (fid == "none") null else ColorGrade(
                    presetId = fid,
                    presetStrength = template.filterStrength
                )
            }
            if (template.frameFit != null || template.frameBg != null) {
                val frame = clip.frame?.copy() ?: ClipFrame()
                template.frameFit?.let { frame.fit = it }
                template.frameBg?.let {
                    frame.bg = it
                    frame.bgColor = template.frameBgColor
                }
                clip.frame = frame
            }
            template.camera?.let { cam ->
                val motion = clip.motion?.deepCopy() ?: ClipMotion()
                motion.camera = cam
                motion.cameraStrength = template.cameraStrength
                // حركة صارت فارغة تماماً تعود null في normalize
                clip.motion = motion
            }
            if (template.imageMs > 0L && clip.isImage) {
                clip.sourceDurationMs = template.imageMs
                clip.trimStartMs = 0L
                clip.trimEndMs = 0L
            }
        }
        var transitions = 0
        template.transitionType?.let { type ->
            for (i in 0 until project.clips.lastIndex) {
                val clip = project.clips[i]
                if (clip.locked) continue
                clip.transitionAfter = if (type == "none") null
                else ClipTransition(type, template.transitionMs, true)
                transitions++
            }
            // آخر مقطع لا انتقال بعده أبداً
            project.clips.lastOrNull()?.transitionAfter = null
        }
        template.subtitleStyle?.let {
            project.subtitleStyle = it.copy()
        }
        val total = project.mainDurationMs
        val nominal = if (total > 0L) total else 15_000L
        val newTexts = template.texts.map { t ->
            val start = if (t.anchor == "end") {
                (nominal - t.offsetMs - t.durationMs).coerceAtLeast(0L)
            } else {
                t.offsetMs
            }
            TextItem(
                text = t.text,
                startMs = start,
                durationMs = t.durationMs,
                xFrac = t.xFrac, yFrac = t.yFrac,
                sizeFrac = t.sizeFrac,
                color = t.color, bgColor = t.bgColor,
                animIn = t.animIn, animInMs = 500L,
                animOut = t.animOut, animOutMs = 400L
            )
        }
        // نص مقفل يبقى: القالب لا يمحو عملاً مقفلاً عمداً
        val keptLocked = project.textItems.filter { it.locked }
        project.textItems = (keptLocked + newTexts).toMutableList()
        project.normalize()
        return ApplyResult(styled, transitions, newTexts.size, locked)
    }

    /**
     * حفظ أسلوب المشروع الحالي قالباً شخصياً: النسبة وأسلوب أول
     * مقطع (فلتر/إطار/حركة) وأول انتقال ونصوص المشروع بتوقيتها
     * ونمط الترجمة. الوسائط نفسها لا تُحفظ في القالب.
     */
    fun capture(
        project: StudioProject, name: String, nowMs: Long
    ): StudioTemplate {
        val first = project.clips.firstOrNull()
        val transition = project.clips
            .firstOrNull { it.transitionAfter != null }?.transitionAfter
        return StudioTemplate(
            name = name.trim().take(60).ifEmpty { "قالبي" },
            desc = "قالبك الشخصي من مشروع «${project.name}» — " +
                "يطبّق أسلوبه ونصوصه على وسائط مشروع جديد.",
            personal = true,
            createdAt = nowMs,
            aspect = project.aspect,
            filterId = first?.color?.presetId ?: "none",
            filterStrength = first?.color?.presetStrength ?: 0.8f,
            transitionType = transition?.type ?: "none",
            transitionMs = transition?.durationMs ?: 500L,
            camera = first?.motion?.camera ?: "none",
            cameraStrength = first?.motion?.cameraStrength ?: 0.45f,
            frameFit = first?.frame?.fit,
            frameBg = first?.frame?.bg,
            frameBgColor = first?.frame?.bgColor ?: 0xFF23232D.toInt(),
            imageMs = project.clips.firstOrNull { it.isImage }
                ?.durationMs ?: 0L,
            texts = project.textItems.take(MAX_TEXTS).map { t ->
                TemplateText(
                    text = t.text, anchor = "start",
                    offsetMs = t.startMs, durationMs = t.durationMs,
                    xFrac = t.xFrac, yFrac = t.yFrac,
                    sizeFrac = t.sizeFrac, color = t.color,
                    bgColor = t.bgColor,
                    animIn = t.animIn, animOut = t.animOut
                )
            }.toMutableList(),
            subtitleStyle = project.subtitleStyle?.copy()
        ).apply { normalizeTemplate() }
    }
}

/**
 * عمليات مسودات نقية (2.5): نسخ عميق معزول وتسمية مضبوطة،
 * بلا اعتماد على التخزين حتى تُختبر وحدوياً.
 */
object DraftOps {
    /** اسم صالح أو null: قصّ وحدّ طول، والفارغ مرفوض. */
    fun validName(raw: String?): String? =
        raw?.trim()?.take(80)?.ifEmpty { null }

    /**
     * نسخة مشروع مستقلة تماماً: معرّف مشروع ومعرّفات عناصر جديدة
     * ونسخ عميقة لكل بنية متداخلة، فتعديل النسخة لا يلمس الأصل
     * ولا العكس (عزل المسودات). الوسائط تُشارك بالمرجع (uri)
     * كما في أي مسودة — لا تُنسخ ملفات.
     */
    fun duplicate(
        source: StudioProject, nowMs: Long
    ): StudioProject {
        val copy = StudioProject(
            id = newId(),
            name = (source.name.ifBlank { "مشروع لقطة" } + " — نسخة")
                .take(80),
            createdAt = nowMs,
            updatedAt = nowMs,
            clips = source.clips.map { c ->
                c.copy(
                    id = newId(),
                    speedPoints = c.speedPoints.map { it.copy() }
                        .toMutableList(),
                    color = c.color?.copy(),
                    transitionAfter = c.transitionAfter?.copy(),
                    frame = c.frame?.copy(),
                    motion = c.motion?.deepCopy(),
                    enhance = c.enhance?.copy()
                )
            }.toMutableList(),
            audioClips = source.audioClips.map { a ->
                a.copy(
                    id = newId(),
                    keyframes = a.keyframes.map { it.copy() }
                        .toMutableList(),
                    beatsMs = a.beatsMs.toMutableList()
                )
            }.toMutableList(),
            textItems = source.textItems.map { t ->
                t.copy(
                    id = newId(),
                    keyframes = t.keyframes.map { it.copy() }
                        .toMutableList()
                )
            }.toMutableList(),
            overlayItems = source.overlayItems.map { o ->
                o.copy(
                    id = newId(),
                    keyframes = o.keyframes.map { it.copy() }
                        .toMutableList()
                )
            }.toMutableList(),
            originalVolume = source.originalVolume,
            originalMuted = source.originalMuted,
            duckAmount = source.duckAmount,
            denoiseOriginal = source.denoiseOriginal,
            denoiseOriginalStrength = source.denoiseOriginalStrength,
            coverMs = source.coverMs,
            aspect = source.aspect,
            subtitleCues = source.subtitleCues.map {
                it.copy(id = newId())
            }.toMutableList(),
            subtitleStyle = source.subtitleStyle?.copy()
        )
        copy.normalize()
        return copy
    }
}
