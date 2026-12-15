package com.tharunbirla.librecuts.studio

import java.util.UUID
import kotlin.math.max

/**
 * نموذج حالة مشروع الاستديو (جديد من صفر، 1.4).
 * هياكل بيانات فقط قابلة للتوسع: مقاطع رئيسية متسلسلة + مسارات صوت/نص/تراكب.
 * كل الأزمنة بالملي ثانية. تُحفظ كمسودة JSON عبر [DraftStore] (Gson).
 */
fun newId(): String = UUID.randomUUID().toString().take(12)

/** نقطة منحنى سرعة: [u] كسر 0..1 من مسافة المصدر باتجاه التشغيل، [speed] 0.1..5. */
data class SpeedPoint(
    var u: Float = 0f,
    var speed: Float = 1f
)

/**
 * مقطع رئيسي (1.6: قص/سرعة/منحنى/عكس/تجميد/مستوى/قفل).
 * صورة: sourceDurationMs مدة عرض اسمية قابلة للتمديد بالقص.
 * تجميد: freezeDurationMs>0 وtrimStartMs زمن الإطار المجمّد في المصدر.
 */
data class VideoClip(
    var id: String = newId(),
    var uri: String = "",
    var name: String = "مقطع",
    var sourceDurationMs: Long = 0L,
    var trimStartMs: Long = 0L,
    var trimEndMs: Long = 0L, // 0 = حتى نهاية المصدر
    var isImage: Boolean = false,
    var hasAudio: Boolean = true,
    var width: Int = 0,
    var height: Int = 0,
    var speed: Float = 1f,                       // 0.1..5 (ثابتة بلا منحنى)
    var speedPoints: MutableList<SpeedPoint> = mutableListOf(),
    var reversed: Boolean = false,
    var freezeDurationMs: Long = 0L,             // >0 = مقطع تجميد إطار
    var volume: Float = 1f,                      // 0..2 مستوى صوت المقطع
    var muted: Boolean = false,
    var locked: Boolean = false,
    var fps: Float = 0f,                         // 0 = غير معروف (لقص ±إطار)
    var color: ColorGrade? = null,               // 1.7: null = بلا فلتر (مسودات أقدم)
    var transitionAfter: ClipTransition? = null, // 1.8: انتقال للذي بعده، null = بلا انتقال
    var frame: ClipFrame? = null,                // 2.1: null = احتواء بهوامش سوداء (مسودات أقدم)
    var motion: ClipMotion? = null,              // 2.3: null = بلا حركة/مؤثر (مسودات أقدم)
    var enhance: ClipEnhance? = null             // 2.4: null = بلا تحسين (مسودات أقدم)
) {
    /** مدة الخط الزمني بعد القص والسرعة والمنحنى والتجميد. */
    val durationMs: Long get() = ClipMath.timelineDurationMs(this)
}

/**
 * إطار مقطع رئيسي داخل إطار المشروع (2.1): ملاءمة (تعبئة قصّ/
 * احتواء بهوامش/تمدد معلن)، خلفية الهوامش (أسود/أبيض/لون مختار/
 * تمويه من المقطع نفسه/تدرج من اللون المختار)، قصّ نسبي من
 * الجهات الأربع (كسور فيزيائية من المصدر)، تدوير ربعي باتجاه
 * عقارب الساعة، قلب أفقي/عمودي، وتقويم بزاوية صغيرة.
 * ترتيب التطبيق معاينة وتصديراً: قصّ ← تدوير ربعي ← قلب ←
 * تقويم ← ملاءمة داخل الإطار. الحساب المشترك في [FrameMath].
 */
data class ClipFrame(
    var fit: String = "contain",      // contain | fill | stretch
    var bg: String = "black",         // black | white | color | blur | gradient
    var bgColor: Int = 0xFF23232D.toInt(),
    var cropLeft: Float = 0f,         // كسور 0..0.85، مجموع الجهتين ≤0.9
    var cropTop: Float = 0f,
    var cropRight: Float = 0f,
    var cropBottom: Float = 0f,
    var rotation90: Int = 0,          // أرباع دورة باتجاه عقارب الساعة 0..3
    var flipH: Boolean = false,
    var flipV: Boolean = false,
    var straightenDeg: Float = 0f     // -15..15
)

/**
 * نقطة كي فريم مقطع رئيسي (2.3): [offsetMs] من بداية المقطع
 * على الخط الزمني، والموضع مركز الإطار المؤلَّف كسوراً من
 * إطار الإخراج، و[scale] مضاعف حجمه، والدوران بالدرجات،
 * والشفافية 0..1 فوق خلفية الإطار الصلبة (أو السوداء).
 */
data class ClipKeyframe(
    var offsetMs: Long = 0L,
    var xFrac: Float = 0.5f,
    var yFrac: Float = 0.5f,
    var scale: Float = 1f,
    var rotationDeg: Float = 0f,
    var opacity: Float = 1f
)

/**
 * حركة كاميرا ومؤثر مرئي وكي فريم مقطع رئيسي (2.3).
 * الكاميرا جاهزة بقوة ومدة (0 = كامل المقطع) وتُركّب فوق
 * وضع الكي فريم اليدوي، والمؤثر واحد بقوة 0..1. الحساب
 * المشترك معاينة/تصديراً في [MotionMath]، ومسودة أقدم بلا
 * الحقل = null = بلا أي أثر كما كانت حرفياً.
 */
data class ClipMotion(
    var camera: String = "none",        // انظر MotionMath.CAMERAS
    var cameraStrength: Float = 0.5f,   // 0..1
    var cameraDurationMs: Long = 0L,    // 0 = كامل المقطع
    var effect: String = "none",        // انظر MotionMath.EFFECTS
    var effectStrength: Float = 0.5f,   // 0..1
    var keyframes: MutableList<ClipKeyframe> = mutableListOf()
) {
    fun deepCopy(): ClipMotion = copy(
        keyframes = keyframes.map { it.copy() }.toMutableList()
    )
}

/**
 * تحسين مقطع رئيسي (2.4): تثبيت اهتزاز وإزالة ضوضاء صورة
 * وحدة وإصلاح إضاءة وإزالة ضوضاء صوت وتطبيع مستوى، كلها
 * بقوة 0..1 (0 = مطفأ) وتُطبق في التصدير فقط (معلنة في
 * اللوحة مع معاينة نتيجة قصيرة). الحساب في [EnhanceMath]،
 * ومسودة أقدم بلا الحقل = null = بلا أي أثر كما كانت.
 */
data class ClipEnhance(
    var stabilize: Float = 0f,        // vidstab مرحلتان، بديل deshake معلن
    var denoise: Float = 0f,          // ضوضاء صورة
    var denoiseMode: String = "hqdn3d", // hqdn3d | nlmeans (أبطأ)
    var sharpen: Float = 0f,          // حدة unsharp
    var lightFix: Float = 0f,         // إصلاح إضاءة histeq خفيف
    var audioDenoise: Float = 0f,     // afftdn لصوت المقطع
    var loudnessMode: String = "none", // none | dynaudnorm | loudnorm
    var loudness: Float = 0.5f        // قوة التطبيع/هدفه
)

/**
 * انتقال بين مقطع والذي بعده (1.8)، مخزّن على المقطع الأيسر.
 * نموذج تداخل: التالي يبدأ قبل نهاية هذا بمقدار [durationMs]
 * فتقصر مدة المشروع بمقدارها (التفاصيل في [TransitionMath]).
 * مسودات 1.7 بلا الحقل = null = بلا انتقال.
 */
data class ClipTransition(
    var type: String = "fade",
    var durationMs: Long = 500L,       // 100..2000، والفعّالة مقصوصة على المقطعين
    var audioCrossfade: Boolean = true, // تلاشي صوتي متقاطع أو قطع عند المنتصف
    // 4.1: منحنى سرعة الانتقال؛ null (مسودة أقدم/مصنوعة) = ناعم
    var easing: String? = "smooth"
)

/**
 * إعدادات فلتر وألوان مقطع (1.7): فلتر جاهز بقوة 0..1 وتعديلات
 * -1..1 (منزلقات -100..100) عدا الحدة/التمويه/البهتان 0..1.
 * الصيغة المشتركة معاينة/تصدير في [ColorMath].
 */
data class ColorGrade(
    var presetId: String = "none",
    var presetStrength: Float = 1f,
    var brightness: Float = 0f,
    var contrast: Float = 0f,
    var saturation: Float = 0f,
    var temperature: Float = 0f,
    var tint: Float = 0f,
    var shadows: Float = 0f,
    var highlights: Float = 0f,
    var sharpness: Float = 0f,
    var blur: Float = 0f,
    var fade: Float = 0f,
    var hueDeg: Float = 0f, // 4.2: دوران ألوان يدوي بالدرجات -60..60
    // 7.2: فلتر LUT من ملف .cube في assets/luts (null = بلا LUT،
    // مسودات أقدم). يُطبق قبل التعديلات معاينةً وتصديراً.
    var lutId: String? = null,
    var lutStrength: Float = 1f // 0..1 مزج مع الأصل
)

/** نقطة كي فريم لصوت: [offsetMs] من بداية كتلة الصوت على الخط الزمني، [volume] 0..2. */
data class VolumeKeyframe(
    var offsetMs: Long = 0L,
    var volume: Float = 1f
)

data class AudioClip(
    var id: String = newId(),
    var uri: String = "",
    var name: String = "موسيقى",
    var source: String = "device", // device | library | effect | record | extracted | import
    var sourceDurationMs: Long = 0L,
    var startMs: Long = 0L,        // موضع البداية على الخط الزمني
    var trimStartMs: Long = 0L,    // قص من بداية المصدر
    var trimEndMs: Long = 0L,      // 0 = حتى نهاية المصدر
    var volume: Float = 1f,        // 0..2 (0-200%)
    var muted: Boolean = false,
    var fadeInMs: Long = 0L,       // 0..5000
    var fadeOutMs: Long = 0L,      // 0..5000
    var keyframes: MutableList<VolumeKeyframe> = mutableListOf(),
    var beatsMs: MutableList<Long> = mutableListOf(), // إزاحات من بداية الكتلة
    var locked: Boolean = false,
    var denoise: Boolean = false,
    var denoiseStrength: Int = 12, // afftdn nr: 1..30 تقريباً
    // 2.2: نوع الكتلة؛ null/غير معروف (مسودة أقدم/مصنوعة) = موسيقى
    var kind: String? = "music",   // music | voice (تعليق صوتي مسجّل)
    // 2.2: خفض صوت المقطع الأصلي أثناء التعليق الصوتي (اختياري)
    var duckClip: Boolean = false,
    var duckClipAmount: Float = 0.7f // 0..1
) {
    val isVoice: Boolean get() = kind == "voice"
    val durationMs: Long
        get() {
            val end = if (trimEndMs > trimStartMs) trimEndMs else sourceDurationMs
            return max(0L, end - trimStartMs)
        }
    val endMs: Long get() = startMs + durationMs
}

/** نقطة كي فريم نص: [offsetMs] من بداية كتلة النص، وكل قنوات الوضع. */
data class TextKeyframe(
    var offsetMs: Long = 0L,
    var xFrac: Float = 0.5f,
    var yFrac: Float = 0.8f,
    var scale: Float = 1f,        // مضاعف لحجم الخط الأساسي
    var rotationDeg: Float = 0f,
    var opacity: Float = 1f       // 0..1
)

/**
 * كتلة نص على مسار النص (1.5). الموضع كسور من إطار الإخراج (مركز كتلة النص)،
 * والحجم كسر من ارتفاع الإطار — نفس الحساب في المعاينة والتصدير.
 * الحركة: animIn/animOut من none|fade|slide_up|slide_down|slide_left|slide_right|zoom
 * (اتجاه السفر؛ الدخول slide_up يعني من الأسفل صاعداً).
 */
data class TextItem(
    var id: String = newId(),
    var text: String = "",
    var startMs: Long = 0L,
    var durationMs: Long = 3000L,
    var xFrac: Float = 0.5f,
    var yFrac: Float = 0.8f,
    var sizeFrac: Float = 0.05f,          // حجم الخط كسراً من ارتفاع الإطار
    var color: Int = 0xFFFFFFFF.toInt(),
    var locked: Boolean = false,
    var fontId: String = "cairo",
    var strokeColor: Int = 0,             // 0 = بلا حد
    var strokeWidthFrac: Float = 0.12f,   // كسر من حجم الخط
    var shadowEnabled: Boolean = false,
    var shadowColor: Int = 0xAA000000.toInt(),
    var shadowBlurFrac: Float = 0.10f,    // كسر من حجم الخط
    var bgColor: Int = 0,                 // ARGB؛ ألفا 0 = بلا خلفية
    var align: String = "center",         // right | center | left (فيزيائي)
    var opacity: Float = 1f,              // 0..1
    var lineSpacing: Float = 1f,          // 0.8..2
    var rotationDeg: Float = 0f,
    var animIn: String = "none",
    var animInMs: Long = 500L,
    var animOut: String = "none",
    var animOutMs: Long = 500L,
    var textScaleX: Float = 1f,           // عرض الحروف 0.7..1.3 (3.3)
    var skewX: Float = 0f,                // ميلان مصنوع -0.3..0.3 (3.3)
    var letterSpacingEm: Float = 0f,      // تباعد حروف 0..0.3em؛ يُلغى مع العربية حتى لا ينكسر التشكيل
    var keyframes: MutableList<TextKeyframe> = mutableListOf()
) { val endMs: Long get() = startMs + durationMs }

/** نقطة كي فريم تراكب: [offsetMs] من بداية الكتلة، وكل قنوات الوضع. */
data class OverlayKeyframe(
    var offsetMs: Long = 0L,
    var xFrac: Float = 0.5f,
    var yFrac: Float = 0.5f,
    var scale: Float = 1f,        // مضاعف لحجم الكتلة الأساسي
    var rotationDeg: Float = 0f,
    var opacity: Float = 1f       // 0..1
)

/**
 * كتلة تراكب على مسار التراكب (1.9): ملصق مرسوم داخل التطبيق،
 * أو صورة/GIF من الجهاز، أو فيديو صورة-داخل-صورة بصوته.
 * الموضع كسور من إطار الإخراج (مركز الكتلة)، و[scaleFrac] عرض
 * الكتلة كسراً من عرض الإخراج، والارتفاع من نسبة أبعاد المصدر
 * بعد القص — نفس الحساب في المعاينة والتصدير (OverlayMath).
 * ترتيب القائمة = ترتيب الطبقات (الأخير فوق)، والنص فوق الكل.
 * الحركة بنفس أسماء حركة النص. مسودات 1.8 بلا الحقول الجديدة:
 * kind=null علامة قدم تُستعاد افتراضياتها في normalize.
 */
data class OverlayItem(
    var id: String = newId(),
    var uri: String = "",               // فارغ للملصق المرسوم
    var name: String = "تراكب",
    var startMs: Long = 0L,
    var durationMs: Long = 3000L,
    var xFrac: Float = 0.5f,
    var yFrac: Float = 0.5f,
    var scaleFrac: Float = 0.4f,        // العرض كسراً من عرض الإخراج
    var rotationDeg: Float = 0f,
    var opacity: Float = 1f,            // 0..1
    var locked: Boolean = false,
    // 1.9
    var kind: String? = "sticker",      // sticker | image | video | gif
    var stickerId: String = "heart",
    var color: Int = 0xFFFF7A1A.toInt(), // لون تعبئة الملصق
    var strokeColor: Int = 0,            // 0 = بلا حد للملصق
    var width: Int = 0,                  // أبعاد المصدر (0 = غير معروف)
    var height: Int = 0,
    var sourceDurationMs: Long = 0L,     // فيديو/GIF
    var trimStartMs: Long = 0L,          // قص بداية مصدر الفيديو/GIF
    var hasAudio: Boolean = false,       // فيديو PiP
    var volume: Float = 1f,              // 0..2 مستوى صوت PiP
    var muted: Boolean = false,
    var cropLeft: Float = 0f,            // قص التراكب نفسه كسور 0..0.9
    var cropTop: Float = 0f,
    var cropRight: Float = 0f,
    var cropBottom: Float = 0f,
    var maskType: String = "none",       // none | rect | circle | linear
    var maskSize: Float = 1f,            // 0.1..1 حجم المستطيل/الدائرة
    var maskFeather: Float = 0.1f,       // 0..0.5 تمويه حافة القناع
    var maskAngleDeg: Float = 0f,        // اتجاه القناع الخطي
    var maskPos: Float = 0.5f,           // 0..1 موضع حد القناع الخطي
    var chromaEnabled: Boolean = false,
    var chromaColor: Int = 0xFF00C853.toInt(),
    var chromaTolerance: Float = 0.35f,  // 0..1
    var chromaSoftness: Float = 0.25f,   // 0..1 تنعيم حافة الكروما
    var blendMode: String = "normal",    // normal | screen | multiply | addition
    var animIn: String = "none",
    var animInMs: Long = 500L,
    var animOut: String = "none",
    var animOutMs: Long = 500L,
    var keyframes: MutableList<OverlayKeyframe> = mutableListOf()
) { val endMs: Long get() = startMs + durationMs }

/**
 * سطر ترجمة على مسار الترجمة (2.2): نص يدوي أو مستورد من
 * SRT/VTT — لا تفريغ ولا ترجمة تلقائية. الأسطر المتداخلة
 * مسموحة وتُرسم مكدّسة بترتيب حارات [SubtitleMath.lanes]
 * في المعاينة والتصدير معاً.
 */
data class SubtitleCue(
    var id: String = newId(),
    var startMs: Long = 0L,
    var endMs: Long = 2000L,
    var text: String = "",
    var locked: Boolean = false
) {
    val durationMs: Long get() = max(0L, endMs - startMs)
}

/**
 * نمط الترجمة الموحّد للمشروع (2.2): حجم كسراً من ارتفاع
 * الإطار، لون نص وحدّ وخلفية، وموضع أسفل/وسط/أعلى. نفس
 * الرسم في المعاينة والتصدير ([SubtitleRenderer]).
 * مسودة أقدم بلا الحقل = null فيُستعاد النمط الافتراضي.
 */
data class SubtitleStyle(
    var presetId: String = "classic",
    var sizeFrac: Float = 0.045f,      // 0.02..0.10 من ارتفاع الإطار
    var textColor: Int = 0xFFFFFFFF.toInt(),
    var outlineColor: Int = 0xFF000000.toInt(), // 0 = بلا حدّ
    var outlineWidthFrac: Float = 0.14f,        // كسر من حجم الخط
    var bgColor: Int = 0xFF000000.toInt(),      // مع bgAlpha؛ 0 = بلا خلفية
    var bgAlpha: Float = 0.55f,                 // 0..1
    var position: String = "bottom"             // bottom | center | top
)

data class StudioProject(
    var id: String = newId(),
    var name: String = "مشروع لقطة",
    var createdAt: Long = System.currentTimeMillis(),
    var updatedAt: Long = System.currentTimeMillis(),
    var clips: MutableList<VideoClip> = mutableListOf(),
    var audioClips: MutableList<AudioClip> = mutableListOf(),
    var textItems: MutableList<TextItem> = mutableListOf(),
    var overlayItems: MutableList<OverlayItem> = mutableListOf(),
    // الصوت الأصلي للمقاطع الرئيسية
    var originalVolume: Float = 1f,     // 0..2
    var originalMuted: Boolean = false,
    var duckAmount: Float = 0.6f,       // 0..1: نسبة خفض الأصلي تحت الموسيقى
    var denoiseOriginal: Boolean = false,
    var denoiseOriginalStrength: Int = 12,
    var coverMs: Long = 0L,
    // 2.1: نسبة إطار المشروع؛ null/غير معروف (مسودة أقدم) = أصلية
    var aspect: String? = "original", // original|9:16|16:9|1:1|4:5|3:4|21:9
    // 2.2: مسار الترجمة ونمطها؛ مسودة أقدم بلا الحقلين =
    // قائمة فارغة ونمط افتراضي (normalize يحرّس null أيضاً)
    var subtitleCues: MutableList<SubtitleCue> = mutableListOf(),
    var subtitleStyle: SubtitleStyle? = SubtitleStyle()
) {
    /** مدة المقاطع الرئيسية بعد خصم تداخلات الانتقالات (1.8). */
    val mainDurationMs: Long get() = TransitionMath.mainDurationMs(this)

    /** مدة المشروع الكلية (أطول مسار). */
    val durationMs: Long
        get() = max(
            mainDurationMs,
            max(
                audioClips.maxOfOrNull { it.endMs } ?: 0L,
                max(
                    textItems.maxOfOrNull { it.endMs } ?: 0L,
                    max(
                        overlayItems.maxOfOrNull { it.endMs } ?: 0L,
                        subtitleCues.maxOfOrNull { it.endMs } ?: 0L
                    )
                )
            )
        )

    /** بداية كل مقطع رئيسي على الخط الزمني (مع خصم تداخل الانتقال قبله). */
    fun clipStartMs(index: Int): Long =
        TransitionMath.clipStartMs(this, index)

    /**
     * (رقم المقطع، الإزاحة داخله) لزمن على الخط الزمني، أو null خارج
     * المقاطع. داخل نافذة انتقال يعود المقطع الصادر (الأيسر) حتى
     * نهايته، والواردة تخدمها طبقة الانتقال في المعاينة.
     */
    fun locateMain(timeMs: Long): Pair<Int, Long>? {
        if (clips.isEmpty()) return null
        if (timeMs >= mainDurationMs) {
            val last = clips.lastIndex
            return last to clips[last].durationMs
        }
        val starts = TransitionMath.clipStartsMs(this)
        for (i in clips.indices) {
            val start = starts[i]
            if (timeMs < start + clips[i].durationMs) {
                return i to (timeMs - start).coerceAtLeast(0L)
            }
        }
        val last = clips.lastIndex
        return last to clips[last].durationMs
    }

    fun clipById(id: String?): VideoClip? = clips.firstOrNull { it.id == id }

    fun audioById(id: String?): AudioClip? = audioClips.firstOrNull { it.id == id }

    fun textById(id: String?): TextItem? = textItems.firstOrNull { it.id == id }

    fun overlayById(id: String?): OverlayItem? =
        overlayItems.firstOrNull { it.id == id }

    fun subtitleById(id: String?): SubtitleCue? =
        subtitleCues.firstOrNull { it.id == id }

    /** تطبيع بعد التحميل/التعديل: حدود آمنة وترتيب كي فريم وبيتات. */
    fun normalize() {
        // مسودات تالفة/مصنوعة يدوياً: عناصر null ومعرفات مكررة وقيم غير منتهية
        // كانت تنهار أو تجعل التحديد/العمليات غامضة أو تعبيرات FFmpeg باطلة
        // معرّف المشروع اسم ملف المسودة: معرّف مصنوع يدوياً فيه ../
        // كان يكتب خارج مجلد المسودات عند الحفظ
        if (id.isNullOrEmpty() || !id.all { it.isLetterOrDigit() || it == '-' || it == '_' }) {
            id = newId()
        }
        if (name == null) name = "مشروع لقطة"
        if (name.length > 200) name = name.take(200)
        // مقطع/صوت بلا uri لا يُعاين ولا يُصدَّر (SAF ينهار): يُسقط
        // بدل إسقاط المشروع كله أو انهيار التصدير برسالة خام
        clips = clips.filterNotNull()
            .filter { !it.uri.isNullOrBlank() }.toMutableList()
        audioClips = audioClips.filterNotNull()
            .filter { !it.uri.isNullOrBlank() }.toMutableList()
        textItems = textItems.filterNotNull().toMutableList()
        overlayItems = overlayItems.filterNotNull().toMutableList()
        // سقف عدد لكل المسارات (2.6): التراكب والترجمة كانا
        // مسقوفين وحدهما، فمسودة مصنوعة بآلاف المقاطع/الصوت/
        // النص كانت آلاف مداخل FFmpeg ومشغلات وصور PNG تنهار
        // بها المعاينة والتصدير. 512 فوق أي مشروع هاتف حقيقي
        if (clips.size > MAX_CLIPS) {
            clips = clips.take(MAX_CLIPS).toMutableList()
        }
        if (audioClips.size > MAX_AUDIO_CLIPS) {
            audioClips = audioClips
                .sortedBy { it.startMs.coerceIn(0L, MAX_TIMELINE_MS) }
                .take(MAX_AUDIO_CLIPS).toMutableList()
        }
        if (textItems.size > MAX_TEXT_ITEMS) {
            textItems = textItems
                .sortedBy { it.startMs.coerceIn(0L, MAX_TIMELINE_MS) }
                .take(MAX_TEXT_ITEMS).toMutableList()
        }
        // ترجمة 2.2: مسودة أقدم بلا الحقل أو null صريح في JSON
        // مصنوع، وعناصر null، وسقف عدد حتى لا تنهار المعاينة/
        // التصدير بآلاف صور PNG من ملف ترجمة ضخم
        if (subtitleCues == null) subtitleCues = mutableListOf()
        subtitleCues = subtitleCues.filterNotNull().toMutableList()
        if (subtitleCues.size > MAX_SUBTITLE_CUES) {
            // ترتيب بالأزمنة المقصوصة: سطور بسالب/ضخم مصنوعة
            // كانت تسبق الصالحة وتدفعها خارج السقف
            subtitleCues = subtitleCues
                .sortedWith(
                    compareBy(
                        { it.startMs.coerceIn(0L, MAX_TIMELINE_MS) },
                        { it.endMs.coerceIn(0L, MAX_TIMELINE_MS) }
                    )
                )
                .take(MAX_SUBTITLE_CUES).toMutableList()
        }
        if (subtitleStyle == null) subtitleStyle = SubtitleStyle()
        dedupeIds(clips.map { it.id }) { i, v -> clips[i].id = v }
        dedupeIds(audioClips.map { it.id }) { i, v -> audioClips[i].id = v }
        dedupeIds(textItems.map { it.id }) { i, v -> textItems[i].id = v }
        dedupeIds(overlayItems.map { it.id }) { i, v -> overlayItems[i].id = v }
        dedupeIds(subtitleCues.map { it.id }) { i, v -> subtitleCues[i].id = v }
        // نسبة إطار 2.1: مسودة أقدم بلا الحقل أو قيمة مصنوعة
        // تعود للأصلية بدل إطار عبثي في المعاينة والتصدير
        if (aspect.isNullOrEmpty() ||
            FrameMath.ASPECTS.none { it.id == aspect }
        ) aspect = "original"
        // غلاف وتواريخ من مسودة مصنوعة (7.1): coverMs سالب/ضخم
        // كان يمر لمصغرة الغلاف، وتاريخ ضخم يشوّه قائمة المسودات
        coverMs = coverMs.coerceIn(0L, MAX_TIMELINE_MS)
        val nowMs = System.currentTimeMillis()
        if (createdAt <= 0L || createdAt > nowMs) createdAt = nowMs
        if (updatedAt <= 0L || updatedAt > nowMs) updatedAt = createdAt
        originalVolume = finiteOr(originalVolume, 1f).coerceIn(0f, 2f)
        duckAmount = finiteOr(duckAmount, 0.6f).coerceIn(0f, 1f)
        denoiseOriginalStrength = denoiseOriginalStrength.coerceIn(1, 30)
        clips.forEach { c ->
            if (c.uri == null) c.uri = ""
            if (c.name.isNullOrEmpty()) c.name = "مقطع"
            if (c.name.length > 200) c.name = c.name.take(200)
            if (c.speedPoints == null) c.speedPoints = mutableListOf()
            c.speedPoints = c.speedPoints.filterNotNull().toMutableList()
            // مسودة 1.5 أو أقدم: حقول 1.6 غائبة فيتركها Gson صفراً/null.
            // speed=0 مستحيل في 1.6 (الحد 0.1) فهو علامة القدم:
            // عندها volume=0 يعني «غير محدد» لا كتماً مقصوداً
            if (c.speed == 0f) {
                c.speed = 1f
                if (c.volume == 0f) c.volume = 1f
            }
            c.speed = finiteOr(c.speed, 1f)
                .coerceIn(ClipMath.MIN_SPEED, ClipMath.MAX_SPEED)
            c.volume = finiteOr(c.volume, 1f).coerceIn(0f, 2f)
            c.fps = finiteOr(c.fps, 0f).coerceIn(0f, 480f)
            c.width = c.width.coerceIn(0, 16384)
            c.height = c.height.coerceIn(0, 16384)
            c.freezeDurationMs = c.freezeDurationMs
                .coerceIn(0L, ClipMath.MAX_FREEZE_MS)
            if (c.isImage) {
                // الصورة مدة عرض فقط: لا سرعة ولا عكس ولا تجميد ولا صوت
                c.speed = 1f
                c.speedPoints = mutableListOf()
                c.reversed = false
                c.freezeDurationMs = 0L
                c.hasAudio = false
                c.sourceDurationMs = c.sourceDurationMs
                    .coerceIn(ClipMath.MIN_CLIP_MS, ClipMath.MAX_IMAGE_MS)
                c.trimStartMs = c.trimStartMs.coerceIn(0L, ClipMath.MAX_IMAGE_MS)
                if (c.trimEndMs in 1..c.trimStartMs) c.trimEndMs = 0L
                if (c.trimEndMs > 0L) {
                    c.trimEndMs = c.trimEndMs.coerceIn(
                        c.trimStartMs + ClipMath.MIN_CLIP_MS,
                        c.trimStartMs + ClipMath.MAX_IMAGE_MS
                    )
                }
            } else {
                // مصدر بمدة صفر (فحص فاشل/مسودة تالفة): حد أدنى حتى لا
                // يكون جزء التصدير trim فارغاً فينهار concat
                c.sourceDurationMs = c.sourceDurationMs
                    .coerceIn(ClipMath.MIN_CLIP_MS, MAX_TIMELINE_MS)
                // جزء مصدر أصغر من MIN_CLIP_MS مشروع (نصف تقسيم بطيء):
                // إجباره على 100 كان يوسّع النصف فوق نقطة القطع
                c.trimStartMs = c.trimStartMs.coerceIn(
                    0L, max(0L, c.sourceDurationMs - 1L)
                )
                if (c.trimEndMs in 1..c.trimStartMs) c.trimEndMs = 0L
                if (c.trimEndMs > 0L) {
                    c.trimEndMs = c.trimEndMs.coerceIn(
                        c.trimStartMs + 1L,
                        max(c.trimStartMs + 1L, c.sourceDurationMs)
                    )
                }
                if (ClipMath.isFreeze(c)) {
                    // إطار التجميد داخل المصدر وبعيد عن نهايته حتى يوجد إطار فعلي
                    c.trimStartMs = c.trimStartMs.coerceIn(
                        0L, max(0L, c.sourceDurationMs - 40L)
                    )
                    c.trimEndMs = 0L
                    c.speed = 1f
                    c.speedPoints = mutableListOf()
                    c.reversed = false
                }
            }
            c.speedPoints.forEach { p ->
                p.u = finiteOr(p.u, 0f).coerceIn(0f, 1f)
                p.speed = finiteOr(p.speed, 1f)
                    .coerceIn(ClipMath.MIN_SPEED, ClipMath.MAX_SPEED)
            }
            c.speedPoints = c.speedPoints.distinctBy { it.u }
                .sortedBy { it.u }.toMutableList()
            if (c.speedPoints.size < 2) c.speedPoints = mutableListOf()
            // سقف نقاط: مسودة بآلاف النقاط كانت تعبير setpts متداخلاً
            // ضخماً وasplit بآلاف الفروع فينهار التصدير. تخفيض عيّنة
            // منتظم يحفظ الطرفين والشكل العام
            if (c.speedPoints.size > MAX_SPEED_POINTS) {
                val pts = c.speedPoints
                c.speedPoints = (0 until MAX_SPEED_POINTS).map { i ->
                    pts[(i.toLong() * pts.lastIndex / (MAX_SPEED_POINTS - 1)).toInt()]
                }.distinctBy { it.u }.toMutableList()
            }
            // لون 1.7: مسودة أقدم بلا الحقل (null = طبيعي)، وقيم
            // تالفة/NaN من مسودة مصنوعة تُقصّ حتى لا تفسد شييدر
            // المعاينة أو جدول LUT التصدير
            c.color?.let { g ->
                if (g.presetId.isNullOrEmpty() ||
                    ColorMath.PRESETS.none { it.id == g.presetId }
                ) g.presetId = "none"
                g.presetStrength = finiteOr(g.presetStrength, 1f)
                    .coerceIn(0f, 1f)
                g.brightness = finiteOr(g.brightness, 0f).coerceIn(-1f, 1f)
                g.contrast = finiteOr(g.contrast, 0f).coerceIn(-1f, 1f)
                g.saturation = finiteOr(g.saturation, 0f).coerceIn(-1f, 1f)
                g.temperature = finiteOr(g.temperature, 0f).coerceIn(-1f, 1f)
                g.tint = finiteOr(g.tint, 0f).coerceIn(-1f, 1f)
                g.shadows = finiteOr(g.shadows, 0f).coerceIn(-1f, 1f)
                g.highlights = finiteOr(g.highlights, 0f).coerceIn(-1f, 1f)
                g.sharpness = finiteOr(g.sharpness, 0f).coerceIn(0f, 1f)
                g.blur = finiteOr(g.blur, 0f).coerceIn(0f, 1f)
                g.fade = finiteOr(g.fade, 0f).coerceIn(0f, 1f)
                g.hueDeg = finiteOr(g.hueDeg, 0f).coerceIn(-60f, 60f)
                // LUT 7.2: معرّف مجهول (مسودة مصنوعة/إصدار آخر)
                // كان يبقى فيُبحث عن أصل غائب كل نبضة ويظهر
                // الفلتر مختاراً بلا أثر؛ وقوة NaN كانت تفسد
                // مفتاح الأطلس والمزج. مجهول -> null وNaN -> 1
                if (LutCatalog.byId(g.lutId) == null) g.lutId = null
                g.lutStrength = finiteOr(g.lutStrength, 1f)
                    .coerceIn(0f, 1f)
            }
            // إطار 2.1: مسودة أقدم بلا الحقل (null = احتواء أسود
            // كما كان)، وقيم تالفة/مصنوعة تُقصّ حتى لا ينهار
            // crop في FFmpeg ولا يتشوه شييدر المعاينة
            c.frame?.let { fr ->
                if (fr.fit.isNullOrEmpty() ||
                    fr.fit !in KNOWN_FITS
                ) fr.fit = "contain"
                if (fr.bg.isNullOrEmpty() ||
                    fr.bg !in KNOWN_BGS
                ) fr.bg = "black"
                if (fr.bgColor == 0) fr.bgColor = 0xFF23232D.toInt()
                fr.bgColor = fr.bgColor or 0xFF000000.toInt()
                fr.cropLeft = finiteOr(fr.cropLeft, 0f).coerceIn(0f, 0.85f)
                fr.cropRight = finiteOr(fr.cropRight, 0f).coerceIn(0f, 0.85f)
                fr.cropTop = finiteOr(fr.cropTop, 0f).coerceIn(0f, 0.85f)
                fr.cropBottom = finiteOr(fr.cropBottom, 0f).coerceIn(0f, 0.85f)
                // قصّ يلتهم البعد كله كان crop بعرض صفر ينهار:
                // المجموع ≤0.9 بتقليص الجهتين بنفس النسبة
                if (fr.cropLeft + fr.cropRight > 0.9f) {
                    val s = 0.9f / (fr.cropLeft + fr.cropRight)
                    fr.cropLeft *= s
                    fr.cropRight *= s
                }
                if (fr.cropTop + fr.cropBottom > 0.9f) {
                    val s = 0.9f / (fr.cropTop + fr.cropBottom)
                    fr.cropTop *= s
                    fr.cropBottom *= s
                }
                fr.rotation90 = ((fr.rotation90 % 4) + 4) % 4
                fr.straightenDeg = finiteOr(fr.straightenDeg, 0f)
                    .coerceIn(-15f, 15f)
            }
            // حركة/مؤثر 2.3: مسودة أقدم بلا الحقل (null = بلا
            // أثر)، وقيم تالفة/مصنوعة تُقصّ حتى لا تنهار
            // تعبيرات FFmpeg ولا يتشوه شييدر المعاينة. كي فريم
            // خارج مدة المقطع تُقصّ لحدودها، وفوق السقف تُخفّض
            // عيّنتها بحفظ الطرفين بدل قصّ الذيل
            c.motion?.let { m ->
                if (m.camera.isNullOrEmpty() ||
                    MotionMath.CAMERAS.none { it.id == m.camera }
                ) m.camera = "none"
                if (m.effect.isNullOrEmpty() ||
                    MotionMath.EFFECTS.none { it.id == m.effect }
                ) m.effect = "none"
                m.cameraStrength = finiteOr(m.cameraStrength, 0.5f)
                    .coerceIn(0f, 1f)
                m.effectStrength = finiteOr(m.effectStrength, 0.5f)
                    .coerceIn(0f, 1f)
                // سقف منزلق اللوحة 10ث (0 = كامل المقطع لأطول)
                m.cameraDurationMs = m.cameraDurationMs
                    .coerceIn(0L, 10_000L)
                if (m.keyframes == null) m.keyframes = mutableListOf()
                m.keyframes = m.keyframes.filterNotNull().toMutableList()
                val dur = c.durationMs
                m.keyframes.forEach { kf ->
                    kf.offsetMs = kf.offsetMs.coerceIn(0L, dur)
                    kf.xFrac = finiteOr(kf.xFrac, 0.5f)
                        .coerceIn(-0.5f, 1.5f)
                    kf.yFrac = finiteOr(kf.yFrac, 0.5f)
                        .coerceIn(-0.5f, 1.5f)
                    kf.scale = finiteOr(kf.scale, 1f)
                        .coerceIn(0.1f, 3f)
                    kf.rotationDeg = finiteOr(kf.rotationDeg, 0f)
                        .coerceIn(-360f, 360f)
                    kf.opacity = finiteOr(kf.opacity, 1f)
                        .coerceIn(0f, 1f)
                }
                m.keyframes = m.keyframes.distinctBy { it.offsetMs }
                    .sortedBy { it.offsetMs }.toMutableList()
                if (m.keyframes.size > MAX_CLIP_KEYFRAMES) {
                    val kfs = m.keyframes
                    m.keyframes = (0 until MAX_CLIP_KEYFRAMES).map { i ->
                        kfs[(i.toLong() * kfs.lastIndex /
                            (MAX_CLIP_KEYFRAMES - 1)).toInt()]
                    }.distinctBy { it.offsetMs }.toMutableList()
                }
                // حركة فارغة كلياً تعود null: سلسلة التصدير
                // الافتراضية تبقى حرفياً كما قبل 2.3
                if (MotionMath.isEmpty(m)) c.motion = null
            }
        }
        clips.forEach { c ->
            // تحسين 2.4: مسودة أقدم بلا الحقل (null = بلا أثر)،
            // وقيم تالفة/مصنوعة تُقصّ حتى لا تنهار فلاتر FFmpeg
            c.enhance?.let { e ->
                e.stabilize = finiteOr(e.stabilize, 0f).coerceIn(0f, 1f)
                e.denoise = finiteOr(e.denoise, 0f).coerceIn(0f, 1f)
                if (e.denoiseMode.isNullOrEmpty() ||
                    e.denoiseMode !in setOf("hqdn3d", "nlmeans")
                ) e.denoiseMode = "hqdn3d"
                e.sharpen = finiteOr(e.sharpen, 0f).coerceIn(0f, 1f)
                e.lightFix = finiteOr(e.lightFix, 0f).coerceIn(0f, 1f)
                e.audioDenoise = finiteOr(e.audioDenoise, 0f)
                    .coerceIn(0f, 1f)
                if (e.loudnessMode.isNullOrEmpty() ||
                    e.loudnessMode !in
                    setOf("none", "dynaudnorm", "loudnorm")
                ) e.loudnessMode = "none"
                e.loudness = finiteOr(e.loudness, 0.5f).coerceIn(0f, 1f)
                // تحسين فارغ كلياً يعود null: سلسلة التصدير
                // الافتراضية تبقى حرفياً كما قبل 2.4
                if (EnhanceMath.isEmpty(e)) c.enhance = null
            }
        }
        clips.forEachIndexed { index, c ->
            // انتقال 1.8: مسودة أقدم بلا الحقل (null = بلا انتقال)،
            // ونوع مجهول/مدة تالفة من مسودة مصنوعة تُقصّ بأمان.
            // انتقال على آخر مقطع معلّق بلا حدّ (حذف/مسودة مصنوعة)
            // كان ينتقل لنهاية المشروع عند الإضافة ولا يعمل أبداً،
            // ومدة صفر/سالبة (حقل غائب في كائن مصنوع) كانت تولّد
            // انتقالاً حقيقياً 100ms من لا شيء: كلاهما يُسقط
            val tr = c.transitionAfter
            if (tr == null || index >= clips.lastIndex ||
                tr.durationMs <= 0L
            ) {
                c.transitionAfter = null
            } else {
                if (!TransitionMath.isKnownType(tr.type)) tr.type = "fade"
                tr.easing = TransitionMath.easingById(tr.easing).id
                tr.durationMs = tr.durationMs.coerceIn(
                    TransitionMath.MIN_DURATION_MS,
                    TransitionMath.MAX_DURATION_MS
                )
            }
        }
        audioClips.forEach { a ->
            if (a.keyframes == null) a.keyframes = mutableListOf()
            if (a.beatsMs == null) a.beatsMs = mutableListOf()
            a.keyframes = a.keyframes.filterNotNull().toMutableList()
            a.beatsMs = a.beatsMs.filterNotNull().toMutableList()
            a.startMs = a.startMs.coerceIn(0L, MAX_TIMELINE_MS)
            a.sourceDurationMs = a.sourceDurationMs.coerceIn(0L, MAX_TIMELINE_MS)
            a.trimStartMs = a.trimStartMs.coerceIn(0L, max(0L, a.sourceDurationMs - 100))
            if (a.trimEndMs in 1..a.trimStartMs) a.trimEndMs = 0L
            // نهاية قصّ بعد نهاية المصدر (مسودة مصنوعة) كانت
            // كتلة تعليق/موسيقى بساعات صمت وخفض وتصدير ممتد:
            // 0 تعني حتى نهاية المصدر أصلاً
            if (a.trimEndMs > a.sourceDurationMs) a.trimEndMs = 0L
            a.volume = finiteOr(a.volume, 1f).coerceIn(0f, 2f)
            a.fadeInMs = a.fadeInMs.coerceIn(0L, 5000L)
            a.fadeOutMs = a.fadeOutMs.coerceIn(0L, 5000L)
            a.denoiseStrength = a.denoiseStrength.coerceIn(1, 30)
            a.keyframes.forEach {
                it.offsetMs = it.offsetMs.coerceIn(0L, a.durationMs)
                it.volume = finiteOr(it.volume, 1f).coerceIn(0f, 2f)
            }
            a.keyframes = a.keyframes.distinctBy { it.offsetMs }
                .sortedBy { it.offsetMs }.toMutableList()
            a.beatsMs = a.beatsMs.filter { it in 0..a.durationMs }
                .distinct().sorted().toMutableList()
            if (!a.name.isNullOrEmpty() && a.name.length > 200) {
                a.name = a.name.take(200)
            }
            // كي فريم/بيتات بلا سقف (2.6): تعبير مستوى متداخل
            // بآلاف الحدود ورسم مغنطة بآلاف النقاط. تخفيض
            // عيّنة منتظم يحفظ الطرفين كالتراكب والمقطع
            if (a.keyframes.size > MAX_AUDIO_KEYFRAMES) {
                val kfs = a.keyframes
                a.keyframes = (0 until MAX_AUDIO_KEYFRAMES).map { i ->
                    kfs[(i.toLong() * kfs.lastIndex /
                        (MAX_AUDIO_KEYFRAMES - 1)).toInt()]
                }.distinctBy { it.offsetMs }.toMutableList()
            }
            if (a.beatsMs.size > MAX_BEATS) {
                val beats = a.beatsMs
                a.beatsMs = (0 until MAX_BEATS).map { i ->
                    beats[(i.toLong() * beats.lastIndex /
                        (MAX_BEATS - 1)).toInt()]
                }.distinct().toMutableList()
            }
            // نوع 2.2: مسودة أقدم/قيمة مصنوعة = موسيقى كما كانت،
            // وخفض المقطع تحت التعليق بقيم آمنة
            if (a.kind.isNullOrEmpty() || a.kind !in KNOWN_AUDIO_KINDS) {
                a.kind = "music"
            }
            a.duckClipAmount = finiteOr(a.duckClipAmount, 0.7f)
                .coerceIn(0f, 1f)
            if (a.name.isNullOrEmpty()) {
                a.name = if (a.isVoice) "تعليق صوتي" else "موسيقى"
            }
        }
        textItems.forEach { t ->
            // مسودة 1.4: الحقول الجديدة غائبة من JSON فيتركها Gson صفراً/null.
            // lineSpacing=0 مستحيل في مسودة 1.5 (الحد الأدنى 0.8) فهو علامة القدم.
            if (t.lineSpacing == 0f) {
                t.lineSpacing = 1f
                t.opacity = 1f
                t.strokeWidthFrac = 0.12f
                t.shadowBlurFrac = 0.10f
                t.shadowColor = 0xAA000000.toInt()
                t.animInMs = 500L
                t.animOutMs = 500L
            }
            if (t.fontId.isNullOrEmpty()) t.fontId = "cairo"
            if (t.align.isNullOrEmpty()) t.align = "center"
            if (t.animIn.isNullOrEmpty()) t.animIn = "none"
            if (t.animOut.isNullOrEmpty()) t.animOut = "none"
            if (t.text == null) t.text = ""
            // نفس حد محرر اللوحة: نص أطول من مسودة خارجية يهدد الرسم/التصدير
            if (t.text.length > MAX_TEXT_CHARS) t.text = t.text.take(MAX_TEXT_CHARS)
            if (t.keyframes == null) t.keyframes = mutableListOf()
            t.keyframes = t.keyframes.filterNotNull().toMutableList()
            if (t.fontId !in KNOWN_FONTS) t.fontId = "cairo"
            if (t.align !in KNOWN_ALIGNS) t.align = "center"
            if (t.animIn !in KNOWN_TEXT_ANIMS) t.animIn = "none"
            if (t.animOut !in KNOWN_TEXT_ANIMS) t.animOut = "none"
            t.startMs = t.startMs.coerceIn(0L, MAX_TIMELINE_MS)
            t.durationMs = t.durationMs.coerceIn(200L, 600_000L)
            t.xFrac = finiteOr(t.xFrac, 0.5f).coerceIn(-0.5f, 1.5f)
            t.yFrac = finiteOr(t.yFrac, 0.8f).coerceIn(-0.5f, 1.5f)
            t.sizeFrac = finiteOr(t.sizeFrac, 0.05f)
            t.sizeFrac = if (t.sizeFrac <= 0f) 0.05f else t.sizeFrac.coerceIn(0.01f, 0.35f)
            // ألفا لون النص ليست قناة شفافية (الشفافية منزلق مستقل):
            // لون بألفا 0 كان نصاً غير مرئي بلا أي مؤشر في اللوحة
            t.color = if (t.color == 0) 0xFFFFFFFF.toInt() else t.color or 0xFF000000.toInt()
            if ((t.strokeColor ushr 24) == 0) t.strokeColor = 0
            if ((t.shadowColor ushr 24) == 0) t.shadowEnabled = false
            t.strokeWidthFrac = finiteOr(t.strokeWidthFrac, 0.12f).coerceIn(0f, 0.4f)
            t.shadowBlurFrac = finiteOr(t.shadowBlurFrac, 0.10f).coerceIn(0f, 0.5f)
            t.opacity = finiteOr(t.opacity, 1f).coerceIn(0f, 1f)
            t.lineSpacing = finiteOr(t.lineSpacing, 1f).coerceIn(0.8f, 2f)
            t.rotationDeg = finiteOr(t.rotationDeg, 0f).coerceIn(-360f, 360f)
            t.animInMs = t.animInMs.coerceIn(0L, 5000L)
            t.animOutMs = t.animOutMs.coerceIn(0L, 5000L)
            // مسودة قبل 3.3: الحقول غائبة فيتركها Gson صفراً؛ صفر عرض حروف مستحيل فهو علامة القدم
            t.textScaleX = if (t.textScaleX == 0f) 1f
                else finiteOr(t.textScaleX, 1f).coerceIn(0.7f, 1.3f)
            t.skewX = finiteOr(t.skewX, 0f).coerceIn(-0.3f, 0.3f)
            t.letterSpacingEm = finiteOr(t.letterSpacingEm, 0f).coerceIn(0f, 0.3f)
            t.keyframes.forEach { kf ->
                kf.offsetMs = kf.offsetMs.coerceIn(0L, t.durationMs)
                kf.xFrac = finiteOr(kf.xFrac, 0.5f).coerceIn(-0.5f, 1.5f)
                kf.yFrac = finiteOr(kf.yFrac, 0.8f).coerceIn(-0.5f, 1.5f)
                kf.scale = finiteOr(kf.scale, 1f).coerceIn(0.1f, 5f)
                kf.rotationDeg = finiteOr(kf.rotationDeg, 0f).coerceIn(-360f, 360f)
                kf.opacity = finiteOr(kf.opacity, 1f).coerceIn(0f, 1f)
            }
            t.keyframes = t.keyframes.distinctBy { it.offsetMs }
                .sortedBy { it.offsetMs }.toMutableList()
            if (t.keyframes.size > MAX_TEXT_KEYFRAMES) {
                val kfs = t.keyframes
                t.keyframes = (0 until MAX_TEXT_KEYFRAMES).map { i ->
                    kfs[(i.toLong() * kfs.lastIndex /
                        (MAX_TEXT_KEYFRAMES - 1)).toInt()]
                }.distinctBy { it.offsetMs }.toMutableList()
            }
        }
        // تراكب بلا uri وليس ملصقاً لا يُعاين ولا يُصدَّر: يُسقط
        // بدل انهيار التصدير (مسودة مصنوعة/ملف حُذف من النموذج)
        overlayItems = overlayItems.filter {
            it.kind == null || it.kind == "sticker" ||
                it.kind == "lottie" || !it.uri.isNullOrBlank()
        }.toMutableList()
        // سقف طبقات: مسودة مصنوعة بآلاف التراكبات كانت آلاف
        // العروض/المشغلات وفلاتر تصدير لا تنتهي
        if (overlayItems.size > MAX_OVERLAY_ITEMS) {
            overlayItems = overlayItems
                .take(MAX_OVERLAY_ITEMS).toMutableList()
        }
        overlayItems.forEach { o ->
            if (o.uri == null) o.uri = ""
            if (o.name.isNullOrEmpty()) o.name = "تراكب"
            if (o.name.length > 200) o.name = o.name.take(200)
            // مسودة 1.8 أو أقدم: حقول 1.9 غائبة. Gson يستخدم
            // منشئ Kotlin بلا وسائط فتأتي الافتراضيات جاهزة
            // وkind="sticker" دائماً؛ علامة القدم الحقيقية أن
            // ملصق 1.9 لا يحمل uri أبداً، فملصق مع uri صورة
            // قديمة، وkind=null صريح في JSON مصنوع. عندها
            // volume=0 وmaskSize=0 تعني «غير محدد» لا قصداً،
            // والتراكب القديم بلا uri يصير ملصق قلب
            if (o.kind == null ||
                (o.kind == "sticker" && o.uri.isNotBlank())
            ) {
                o.kind = if (o.uri.isBlank()) "sticker" else "image"
                o.stickerId = "heart"
                if (o.color == 0) o.color = 0xFFFF7A1A.toInt()
                if (o.volume == 0f) o.volume = 1f
                if (o.maskSize == 0f) o.maskSize = 1f
                if (o.maskPos == 0f) o.maskPos = 0.5f
                if (o.chromaColor == 0) o.chromaColor = 0xFF00C853.toInt()
                if (o.animInMs == 0L) o.animInMs = 500L
                if (o.animOutMs == 0L) o.animOutMs = 500L
            }
            if (o.kind !in KNOWN_OVERLAY_KINDS) {
                o.kind = if (o.uri.isBlank()) "sticker" else "image"
            }
            if (o.kind == "lottie") {
                // ملصق متحرك 7.2: stickerId معرّف ملف Lottie
                if (o.stickerId.isNullOrEmpty() ||
                    LottieCatalog.byId(o.stickerId) == null
                ) o.stickerId = LottieCatalog.ITEMS.first().id
            } else if (o.stickerId.isNullOrEmpty() ||
                OverlayMath.stickerById(o.stickerId) == null
            ) o.stickerId = "heart"
            if (o.color == 0) o.color = 0xFFFF7A1A.toInt()
            o.color = o.color or 0xFF000000.toInt()
            if ((o.strokeColor ushr 24) == 0) o.strokeColor = 0
            else o.strokeColor = o.strokeColor or 0xFF000000.toInt()
            if (o.maskType.isNullOrEmpty() ||
                o.maskType !in KNOWN_MASK_TYPES
            ) o.maskType = "none"
            if (o.blendMode.isNullOrEmpty() ||
                o.blendMode !in KNOWN_BLEND_MODES
            ) o.blendMode = "normal"
            if (o.animIn.isNullOrEmpty() || o.animIn !in KNOWN_ANIMS) {
                o.animIn = "none"
            }
            if (o.animOut.isNullOrEmpty() || o.animOut !in KNOWN_ANIMS) {
                o.animOut = "none"
            }
            if (o.keyframes == null) o.keyframes = mutableListOf()
            o.keyframes = o.keyframes.filterNotNull().toMutableList()
            // بلا تطبيع كان startMs ضخم يفيض endMs ويشوّه مدة المشروع
            o.startMs = o.startMs.coerceIn(0L, MAX_TIMELINE_MS)
            o.durationMs = o.durationMs.coerceIn(200L, 600_000L)
            o.xFrac = finiteOr(o.xFrac, 0.5f).coerceIn(-0.5f, 1.5f)
            o.yFrac = finiteOr(o.yFrac, 0.5f).coerceIn(-0.5f, 1.5f)
            o.scaleFrac = finiteOr(o.scaleFrac, 0.4f)
            o.scaleFrac = if (o.scaleFrac <= 0f) 0.4f
                else o.scaleFrac.coerceIn(0.02f, 2f)
            o.rotationDeg = finiteOr(o.rotationDeg, 0f).coerceIn(-360f, 360f)
            o.opacity = finiteOr(o.opacity, 1f).coerceIn(0f, 1f)
            o.width = o.width.coerceIn(0, 16384)
            o.height = o.height.coerceIn(0, 16384)
            o.sourceDurationMs = o.sourceDurationMs
                .coerceIn(0L, MAX_TIMELINE_MS)
            o.trimStartMs = o.trimStartMs.coerceIn(
                0L, max(0L, o.sourceDurationMs - 1L)
            )
            // كتلة فيديو/GIF أطول من بقية مصدرها: التصدير يقصّ
            // على المصدر فيقصر فعلياً عن النموذج؛ قصّها هنا
            // حتى تتطابق المدة المعروضة والمصدّرة
            if ((o.kind == "video" || o.kind == "gif") &&
                o.sourceDurationMs > 0L
            ) {
                val available = o.sourceDurationMs - o.trimStartMs
                if (available >= 200L && o.durationMs > available) {
                    o.durationMs = available
                }
            }
            o.volume = finiteOr(o.volume, 1f).coerceIn(0f, 2f)
            o.cropLeft = finiteOr(o.cropLeft, 0f).coerceIn(0f, 0.9f)
            o.cropRight = finiteOr(o.cropRight, 0f).coerceIn(0f, 0.9f)
            o.cropTop = finiteOr(o.cropTop, 0f).coerceIn(0f, 0.9f)
            o.cropBottom = finiteOr(o.cropBottom, 0f).coerceIn(0f, 0.9f)
            // قصّ يلتهم العرض/الارتفاع كله كان crop بعرض صفر
            // ينهار في FFmpeg ويختفي في المعاينة
            if (o.cropLeft + o.cropRight > 0.95f) {
                val excess = (o.cropLeft + o.cropRight - 0.95f) / 2f
                o.cropLeft = (o.cropLeft - excess).coerceAtLeast(0f)
                o.cropRight = (o.cropRight - excess).coerceAtLeast(0f)
            }
            if (o.cropTop + o.cropBottom > 0.95f) {
                val excess = (o.cropTop + o.cropBottom - 0.95f) / 2f
                o.cropTop = (o.cropTop - excess).coerceAtLeast(0f)
                o.cropBottom = (o.cropBottom - excess).coerceAtLeast(0f)
            }
            o.maskSize = finiteOr(o.maskSize, 1f).coerceIn(0.1f, 1f)
            o.maskFeather = finiteOr(o.maskFeather, 0.1f).coerceIn(0f, 0.5f)
            o.maskAngleDeg = finiteOr(o.maskAngleDeg, 0f)
                .coerceIn(-180f, 180f)
            o.maskPos = finiteOr(o.maskPos, 0.5f).coerceIn(0f, 1f)
            if (o.chromaColor == 0) o.chromaColor = 0xFF00C853.toInt()
            o.chromaColor = o.chromaColor or 0xFF000000.toInt()
            o.chromaTolerance = finiteOr(o.chromaTolerance, 0.35f)
                .coerceIn(0f, 1f)
            o.chromaSoftness = finiteOr(o.chromaSoftness, 0.25f)
                .coerceIn(0f, 1f)
            o.animInMs = o.animInMs.coerceIn(0L, 5000L)
            o.animOutMs = o.animOutMs.coerceIn(0L, 5000L)
            o.keyframes.forEach { kf ->
                kf.offsetMs = kf.offsetMs.coerceIn(0L, o.durationMs)
                kf.xFrac = finiteOr(kf.xFrac, 0.5f).coerceIn(-0.5f, 1.5f)
                kf.yFrac = finiteOr(kf.yFrac, 0.5f).coerceIn(-0.5f, 1.5f)
                kf.scale = finiteOr(kf.scale, 1f).coerceIn(0.01f, 5f)
                kf.rotationDeg = finiteOr(kf.rotationDeg, 0f)
                    .coerceIn(-360f, 360f)
                kf.opacity = finiteOr(kf.opacity, 1f).coerceIn(0f, 1f)
            }
            o.keyframes = o.keyframes.distinctBy { it.offsetMs }
                .sortedBy { it.offsetMs }.toMutableList()
            if (o.keyframes.size > MAX_OVERLAY_KEYFRAMES) {
                // تخفيض عيّنة منتظم يحفظ الطرفين: قصّ الذيل
                // كان يمحو حركة نهاية الكتلة كلها بصمت
                val kfs = o.keyframes
                o.keyframes = (0 until MAX_OVERLAY_KEYFRAMES).map { i ->
                    kfs[(i.toLong() * kfs.lastIndex /
                        (MAX_OVERLAY_KEYFRAMES - 1)).toInt()]
                }.distinctBy { it.offsetMs }.toMutableList()
            }
        }
        // ترجمة 2.2: أزمنة آمنة ونهاية بعد البداية دائماً (سطر
        // تالف بلا مدة كان يختفي أو يكسر enable في التصدير)،
        // ونص بسقف المحرر، وترتيب زمني ثابت للعرض والحارات
        subtitleCues.forEach { cue ->
            if (cue.text == null) cue.text = ""
            cue.text = cue.text.replace("\r\n", "\n").replace('\r', '\n')
            if (cue.text.length > MAX_TEXT_CHARS) {
                cue.text = SubtitleMath.safeTake(cue.text, MAX_TEXT_CHARS)
            }
            cue.startMs = cue.startMs.coerceIn(0L, MAX_TIMELINE_MS)
            cue.endMs = cue.endMs.coerceIn(
                cue.startMs + SubtitleMath.MIN_CUE_MS,
                MAX_TIMELINE_MS + SubtitleMath.MIN_CUE_MS
            )
        }
        subtitleCues.sortWith(compareBy({ it.startMs }, { it.endMs }))
        // نمط الترجمة: قيم مصنوعة/NaN تُقصّ حتى لا ينهار الرسم
        subtitleStyle?.let { st ->
            if (st.presetId.isNullOrEmpty() ||
                (st.presetId != "custom" &&
                    SubtitleMath.PRESETS.none { it.id == st.presetId })
            ) st.presetId = "classic"
            st.sizeFrac = finiteOr(st.sizeFrac, 0.045f)
            st.sizeFrac = if (st.sizeFrac <= 0f) 0.045f
                else st.sizeFrac.coerceIn(0.02f, 0.10f)
            st.textColor = if (st.textColor == 0) 0xFFFFFFFF.toInt()
                else st.textColor or 0xFF000000.toInt()
            if ((st.outlineColor ushr 24) == 0) st.outlineColor = 0
            else st.outlineColor = st.outlineColor or 0xFF000000.toInt()
            st.outlineWidthFrac = finiteOr(st.outlineWidthFrac, 0.14f)
                .coerceIn(0f, 0.4f)
            if ((st.bgColor ushr 24) == 0) st.bgColor = 0
            else st.bgColor = st.bgColor or 0xFF000000.toInt()
            st.bgAlpha = finiteOr(st.bgAlpha, 0.55f).coerceIn(0f, 1f)
            if (st.position.isNullOrEmpty() ||
                st.position !in KNOWN_SUB_POSITIONS
            ) st.position = "bottom"
        }
    }
    private fun finiteOr(value: Float, fallback: Float): Float =
        if (value.isFinite()) value else fallback

    private fun dedupeIds(ids: List<String?>, assign: (Int, String) -> Unit) {
        val seen = mutableSetOf<String>()
        ids.forEachIndexed { index, id ->
            if (id.isNullOrEmpty() || !seen.add(id)) {
                var fresh = newId()
                while (!seen.add(fresh)) fresh = newId()
                assign(index, fresh)
            }
        }
    }

    companion object {
        const val MAX_TIMELINE_MS = 3_600_000L // ساعة: يمنع فيض endMs وتعبيرات عبثية
        const val MAX_TEXT_CHARS = 500
        const val MAX_SPEED_POINTS = 128
        const val MAX_OVERLAY_KEYFRAMES = 256
        const val MAX_CLIP_KEYFRAMES = 256
        const val MAX_OVERLAY_ITEMS = 256
        const val MAX_SUBTITLE_CUES = 1000
        const val MAX_CLIPS = 512
        const val MAX_AUDIO_CLIPS = 512
        const val MAX_TEXT_ITEMS = 512
        const val MAX_AUDIO_KEYFRAMES = 256
        const val MAX_TEXT_KEYFRAMES = 256
        const val MAX_BEATS = 10000
        private val KNOWN_AUDIO_KINDS = setOf("music", "voice")
        private val KNOWN_SUB_POSITIONS =
            setOf("bottom", "center", "top")
        private val KNOWN_FITS = setOf("contain", "fill", "stretch")
        private val KNOWN_BGS =
            setOf("black", "white", "color", "blur", "gradient")
        private val KNOWN_OVERLAY_KINDS =
            setOf("sticker", "image", "video", "gif", "lottie")
        private val KNOWN_MASK_TYPES =
            setOf("none", "rect", "circle", "linear")
        private val KNOWN_BLEND_MODES =
            setOf("normal", "screen", "multiply", "addition")
        private val KNOWN_FONTS = setOf(
            "cairo", "cairo_bold", "cairo_italic", "tajawal",
            "tajawal_bold", "almarai", "almarai_bold", "system", "system_bold",
            "system_italic", "serif", "serif_bold", "serif_italic",
            "monospace", "monospace_bold", "roboto", "roboto_bold", "roboto_italic"
        )
        private val KNOWN_ALIGNS = setOf("right", "center", "left")
        private val KNOWN_ANIMS = setOf(
            "none", "fade", "slide_up", "slide_down",
            "slide_left", "slide_right", "zoom"
        )

        // حركات نص إضافية (3.3) لا يعرفها التراكب، فلا تُقبل في مسودته
        private val KNOWN_TEXT_ANIMS = KNOWN_ANIMS + setOf(
            "pop", "bounce_drop", "spin", "rise_fade", "shrink",
            "swing", "shake", "elastic", "spiral", "drift",
            "wave", "tilt", "punch", "flip",
            "arc", "roll", "heartbeat", "zigzag",
            "orbit", "swoop", "hang", "breathe",
            "stamp", "boomerang", "twirl_drop", "fold",
            "comet", "jelly", "tornado", "whip"
        )
    }
}
