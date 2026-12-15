package com.tharunbirla.librecuts.studio

import com.tharunbirla.librecuts.GeneratedAudio
import java.io.File
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * حسابات الفلاتر والألوان (1.7) — صيغة واحدة مشتركة بين المعاينة
 * والتصدير: المعاينة تنفّذها في شييدر GL ([ColorPreviewEffect])،
 * والتصدير يولّد منها جدول LUT ثلاثي الأبعاد .cube يطبّقه FFmpeg
 * بـlut3d، فتتطابق النتيجتان حسابياً (الجدول عيّنة 33³ من الصيغة
 * نفسها باستيفاء ثلاثي الخطية). الحدة/التمويه مكانيان لا يدخلان
 * الجدول: معاينة بتقريب جيران وتصدير بـunsharp/boxblur — تقريب
 * مُعلن في الواجهة وREADME.
 *
 * كل القيم -1..1 (منزلقات -100..100) عدا القوة/الحدة/التمويه/البهتان
 * 0..1. الفلتر الجاهز دلتا تُضرب بقوته ثم تُجمع فوقها التعديلات.
 */
object ColorMath {

    /** إعدادات لون مقطع كما تُحفظ في المسودة. */
    // (النوع نفسه في StudioModel: ColorGrade)

    /** فلتر جاهز: دلتا لونية بأسماء وصفية صادقة، بلا تسميات مضللة. */
    data class Preset(
        val id: String,
        val name: String,
        val brightness: Float = 0f,
        val contrast: Float = 0f,
        val saturation: Float = 0f,
        val temperature: Float = 0f,
        val tint: Float = 0f,
        val shadows: Float = 0f,
        val highlights: Float = 0f,
        val fade: Float = 0f,
        val hueDeg: Float = 0f,
        // تلوين منفصل للظلال/الإضاءات (إزاحات RGB صغيرة)
        val shadowR: Float = 0f, val shadowG: Float = 0f, val shadowB: Float = 0f,
        val highlightR: Float = 0f, val highlightG: Float = 0f,
        val highlightB: Float = 0f,
        val category: String = "أساسي",
        val hint: String = ""
    ) {
        // نص البحث مطبّع مرة عند بناء الكتالوج (5.4): البحث كان
        // يعيد تطبيع اسم/تصنيف/وصف كل فلتر مع كل حرف
        val searchText: String =
            GeneratedAudio.normalizeArabic("$name $category $hint")
    }

    /** تصنيفات مكتبة الفلاتر (3.6) بترتيب العرض. */
    val CATEGORIES: List<String> = listOf(
        "أساسي", "دافئ", "بارد", "سينمائي",
        "أبيض وأسود", "زاهي", "هادئ"
    )

    /**
     * 134 فلتراً متميزاً حسابياً (48 حتى 3.6 + 16 في 4.2 + 14 في 4.8
     * + 14 في 5.4 + 21 في 6.0 + 21 في 6.6، ثلاثة لكل تصنيف فُحصت بسكربت مطابق
     * للصيغة قبل الكتابة وبصمة كل جديد فوق 0.05 من أقرب موجود)
     * (يفرضه اختبار
     * بصمة: أدنى مسافة
     * RMS بين أي فلترين على شبكة ألوان 5³ فوق حدّ واضح، فلا
     * إعادة تسمية ولا شبه مكرر). معرفات وقيم ما قبل 3.6 كما هي
     * حتى تفتح المسودات القديمة بنفس النتيجة.
     */
    val PRESETS: List<Preset> = listOf(
        // ---- أساسي ----
        Preset("none", "طبيعي", category = "أساسي",
            hint = "بلا فلتر — ألوان المقطع كما هي"),
        Preset("bright_clean", "مشرق نظيف", brightness = 0.10f,
            contrast = 0.08f, saturation = 0.08f, shadows = 0.08f,
            highlights = -0.05f, category = "أساسي",
            hint = "سطوع خفيف وظلال مفتوحة بلا تغيير لون"),
        Preset("clarity", "وضوح", contrast = 0.30f,
            saturation = 0.15f, shadows = -0.05f, highlights = 0.05f,
            category = "أساسي", hint = "تباين وتشبع معتدلان لصورة أوضح"),
        Preset("balanced_light", "إضاءة متوازنة", brightness = 0.05f,
            contrast = -0.05f, saturation = 0.05f, shadows = 0.40f,
            highlights = -0.40f, category = "أساسي",
            hint = "ظلال مفتوحة بقوة وإضاءات مهدّأة بقوة"),
        Preset("deep_black", "أسود عميق", brightness = -0.05f,
            contrast = 0.25f, saturation = 0.10f, shadows = -0.50f,
            highlights = 0.05f, category = "أساسي",
            hint = "ظلال غائرة جداً بلا نزع ألوان"),
        Preset("flat_light", "إضاءة مسطحة", contrast = -0.55f,
            saturation = -0.10f, shadows = 0.50f, highlights = -0.50f,
            category = "أساسي",
            hint = "تباين منخفض جداً وظلال مفتوحة وإضاءات مهدّأة"),
        Preset("punch_contrast", "تباين نقي", contrast = 0.55f,
            saturation = 0.05f, shadows = -0.35f, highlights = 0.25f,
            category = "أساسي",
            hint = "تباين عالٍ بلا تغيير لون أو تشبع يذكر"),
        Preset("high_key", "إضاءة عالية", brightness = 0.22f,
            contrast = -0.35f, saturation = -0.05f, shadows = 0.35f,
            highlights = 0.25f, fade = 0.15f, category = "أساسي",
            hint = "سطوع عالٍ وتباين منخفض وظلال مفتوحة ببهتان خفيف"),
        Preset("soft_saturated", "ناعم مشبع", contrast = -0.45f,
            saturation = 0.45f, shadows = 0.30f, highlights = -0.30f,
            category = "أساسي",
            hint = "تباين منخفض جداً مع تشبع قوي وظلال مفتوحة"),
        Preset("dark_pure", "داكن نقي", brightness = -0.32f,
            contrast = 0.10f, shadows = -0.20f, highlights = -0.30f,
            category = "أساسي",
            hint = "سطوع منخفض جداً وإضاءات مهدّأة بلا تغيير لون"),
        Preset("max_bright", "سطوع أقصى", brightness = 0.45f,
            contrast = -0.10f, saturation = -0.20f, highlights = 0.10f,
            fade = 0.10f, category = "أساسي",
            hint = "أقصى سطوع بتشبع أقل وبهتان خفيف"),
        Preset("ultra_flat", "تباين منخفض أقصى", brightness = 0.05f,
            contrast = -0.90f, saturation = 0.30f, shadows = 0.20f,
            highlights = -0.20f, category = "أساسي",
            hint = "تباين شبه معدوم مع تشبع معتدل"),
        Preset("shadows_max_lift", "ظلال مفتوحة أقصى",
            brightness = -0.10f, contrast = 0.10f, saturation = 0.10f,
            shadows = 1f, highlights = -0.20f, category = "أساسي",
            hint = "رفع ظلال كامل بلا تغيير لون"),
        Preset("highlights_max_tame", "إضاءات مهدأة أقصى",
            brightness = 0.15f, contrast = 0.20f, saturation = -0.10f,
            shadows = -0.20f, highlights = -1f, category = "أساسي",
            hint = "تهدئة إضاءات كاملة بلا تغيير لون"),
        Preset("contrast_absolute", "تباين مطلق", contrast = 1f,
            saturation = -0.20f, shadows = -0.40f, highlights = 0.40f,
            category = "أساسي",
            hint = "أقصى تباين بظلال غائرة وإضاءات صارخة"),
        // ---- دافئ ----
        Preset("warm", "دافئ", brightness = 0.03f, saturation = 0.12f,
            temperature = 0.55f, highlights = 0.05f,
            category = "دافئ", hint = "حرارة لطيفة كضوء عصر"),
        Preset(
            "sunset", "غروب", brightness = -0.02f, saturation = 0.35f,
            temperature = 0.80f, tint = 0.25f, highlights = 0.10f,
            shadowR = 0.030f, shadowG = -0.010f, shadowB = -0.030f,
            highlightR = 0.050f, highlightG = 0.010f, highlightB = -0.040f,
            category = "دافئ", hint = "برتقالي ووردي قويان كآخر النهار"
        ),
        Preset(
            "sepia", "بني دافئ", contrast = 0.05f, saturation = -0.85f,
            temperature = 0.65f, tint = 0.15f, fade = 0.15f,
            shadowR = 0.060f, shadowG = 0.030f, shadowB = -0.050f,
            highlightR = 0.050f, highlightG = 0.020f, highlightB = -0.040f,
            category = "دافئ", hint = "ألوان شبه منزوعة بصبغة بنية"
        ),
        Preset(
            "golden", "ذهبي", contrast = 0f, saturation = 0.42f,
            temperature = 0.40f, tint = 0.12f, shadows = -0.05f,
            highlights = 0.20f,
            shadowR = 0.020f, highlightR = 0.050f, highlightB = -0.040f,
            category = "دافئ", hint = "تشبع وإضاءات ذهبية مشرقة"
        ),
        Preset("amber", "كهرماني", contrast = 0.10f,
            saturation = 0.10f, temperature = 0.90f, fade = 0.10f,
            category = "دافئ", hint = "حرارة قصوى ببهتان خفيف"),
        Preset("peach", "خوخي", brightness = 0.08f,
            saturation = 0.05f, temperature = 0.35f, tint = 0.35f,
            shadows = 0.10f, category = "دافئ",
            hint = "وردي دافئ ناعم وظلال مفتوحة"),
        Preset(
            "desert", "صحراوي", contrast = 0.20f, saturation = -0.10f,
            temperature = 0.60f, tint = -0.05f, highlights = 0.15f,
            shadowR = 0.030f, shadowB = -0.030f,
            category = "دافئ", hint = "رمل جاف: حرارة وتباين وتشبع أقل"
        ),
        Preset(
            "candle", "ضوء شمعة", brightness = -0.12f, contrast = 0.15f,
            saturation = 0.20f, temperature = 0.70f, shadows = -0.15f,
            highlightR = 0.050f, highlightB = -0.040f,
            category = "دافئ", hint = "أدكن وأدفأ كإضاءة داخلية خافتة"
        ),
        Preset("rose_sunset", "غروب وردي", saturation = 0.45f,
            temperature = 0.50f, tint = 0.50f, highlights = 0.10f,
            hueDeg = 25f, category = "دافئ",
            hint = "وردي مشبع بدوران لوني نحو الأحمر"),
        Preset(
            "copper", "نحاسي", contrast = 0.30f, saturation = -0.30f,
            temperature = 0.75f, hueDeg = -20f,
            shadowR = 0.040f, shadowB = -0.040f,
            category = "دافئ", hint = "حرارة معدنية خافتة التشبع"
        ),
        Preset("burnt_orange", "برتقالي محروق", contrast = 0.25f,
            saturation = 0.55f, temperature = 1f, tint = 0.10f,
            hueDeg = -25f, category = "دافئ",
            hint = "حرارة قصوى بدوران لوني نحو البرتقالي العميق"),
        Preset("brick_red", "أحمر قرميدي", contrast = 0.20f,
            saturation = 0.50f, temperature = 0.70f, tint = 0.55f,
            hueDeg = 55f, category = "دافئ",
            hint = "دوران لوني كبير نحو الأحمر الدافئ المشبع"),
        Preset("deep_sunset_red", "أحمر غروب عميق",
            brightness = -0.08f, contrast = 0.35f, saturation = 0.60f,
            temperature = 0.85f, tint = 0.65f, hueDeg = 70f,
            category = "دافئ",
            hint = "حرارة وصبغة وردية قصوى بدوران لوني كبير نحو الأحمر"),
        Preset(
            "honey", "عسلي", brightness = 0.05f, contrast = 0.10f,
            saturation = 0.25f, temperature = 0.55f, tint = -0.25f,
            hueDeg = -30f, highlightR = 0.040f, highlightB = -0.030f,
            category = "دافئ",
            hint = "دفء ذهبي مخضرّ قليلاً بإضاءات دافئة"
        ),
        Preset("warm_yellow", "أصفر دافئ", contrast = 0.15f,
            saturation = 0.40f, temperature = 0.90f, tint = -0.80f,
            hueDeg = -40f, category = "دافئ",
            hint = "حرارة وصبغة خضراء قصوى بدوران لوني نحو الأصفر"),
        Preset("fire_red", "أحمر ناري", contrast = 0.30f,
            saturation = 0.70f, temperature = 0.60f, tint = 0.80f,
            hueDeg = 100f, category = "دافئ",
            hint = "دوران لوني كبير جداً نحو الأحمر المشبع الدافئ"),
        Preset("warm_pink_max", "وردي دافئ أقصى", brightness = 0.10f,
            contrast = 0.10f, saturation = 0.50f, temperature = 1f,
            tint = 1f, hueDeg = 80f, category = "دافئ",
            hint = "حرارة وصبغة وردية قصوى بدوران لوني كبير"),
        Preset("warm_lime", "أصفر مخضر دافئ", contrast = 0.20f,
            saturation = 0.65f, temperature = 1f, tint = -1f,
            hueDeg = -70f, category = "دافئ",
            hint = "حرارة وصبغة خضراء قصوى بدوران لوني كبير نحو الأصفر المخضر"),
        Preset("warm_magenta_fire", "وردي ناري دافئ",
            brightness = 0.20f, contrast = -0.20f, saturation = 0.50f,
            temperature = 1f, tint = 1f, shadows = 0.30f, fade = 0.20f,
            hueDeg = 120f, category = "دافئ",
            hint = "حرارة وصبغة وردية قصوى بدوران ثلث دورة فاتح باهت"),
        Preset(
            "antique_brown_dark", "بني عتيق داكن", brightness = -0.20f,
            contrast = 0.40f, saturation = -1f, temperature = 1f,
            tint = 0.60f, fade = 0.50f,
            shadowR = 0.12f, shadowG = 0.04f, shadowB = -0.08f,
            highlightR = 0.10f, highlightB = -0.08f,
            category = "دافئ",
            hint = "رمادي بني داكن ببهتان وتلوين دافئ في الظل والنور"
        ),
        // ---- بارد ----
        Preset("cool", "بارد", contrast = 0.05f, saturation = 0.05f,
            temperature = -0.55f, tint = -0.08f,
            category = "بارد", hint = "زرقة لطيفة كظل نهار"),
        Preset(
            "night", "ليل", brightness = -0.28f, contrast = 0.30f,
            saturation = -0.15f, temperature = -0.45f, shadows = -0.20f,
            shadowR = -0.020f, shadowB = 0.050f,
            category = "بارد", hint = "أدكن وأبرد بظلال زرقاء"
        ),
        Preset("ice", "جليدي", brightness = 0.08f,
            saturation = -0.15f, temperature = -0.70f,
            highlights = 0.10f, category = "بارد",
            hint = "برودة قوية فاتحة كثلج"),
        Preset("ocean", "محيطي", saturation = 0.30f,
            temperature = -0.40f, tint = -0.35f, hueDeg = -12f,
            category = "بارد", hint = "أزرق مخضرّ مشبع كبحر"),
        Preset("mint", "نعناعي", brightness = 0.06f,
            saturation = 0.10f, temperature = -0.25f, tint = -0.45f,
            category = "بارد", hint = "خضرة فاتحة منعشة"),
        Preset("steel", "فولاذي", contrast = 0.35f,
            saturation = -0.45f, temperature = -0.35f,
            category = "بارد", hint = "رمادي مزرقّ صلب قليل التشبع"),
        Preset("dawn_blue", "فجر أزرق", brightness = 0.05f,
            temperature = -0.50f, tint = 0.20f, shadows = 0.08f,
            fade = 0.20f, category = "بارد",
            hint = "زرقة وردية باهتة كأول الصباح"),
        Preset("violet_night", "بنفسجي ليلي", brightness = -0.15f,
            contrast = 0.20f, saturation = 0.20f, temperature = -0.40f,
            tint = 0.45f, hueDeg = 35f, category = "بارد",
            hint = "ليل بنفسجي بدوران لوني كبير"),
        Preset("forest_cool", "غابي بارد", brightness = -0.10f,
            contrast = 0.20f, saturation = 0.25f, tint = -0.50f,
            hueDeg = -30f, category = "بارد",
            hint = "خضرة غامقة مدفوعة نحو الأزرق المخضرّ"),
        Preset("polar_deep", "أزرق قطبي عميق", brightness = -0.08f,
            contrast = 0.40f, saturation = 0.20f, temperature = -1f,
            tint = -0.20f, shadows = -0.30f, category = "بارد",
            hint = "برودة قصوى داكنة بظلال غائرة"),
        Preset("emerald_cool", "زمردي بارد", contrast = 0.15f,
            saturation = 0.45f, tint = -0.70f, hueDeg = -50f,
            category = "بارد",
            hint = "دوران لوني كبير نحو الأخضر الزمردي المشبع"),
        Preset(
            "midnight_blue", "أزرق منتصف الليل", brightness = -0.22f,
            contrast = 0.50f, saturation = 0.35f, temperature = -0.85f,
            tint = 0.25f, hueDeg = 20f, shadowB = 0.090f,
            category = "بارد",
            hint = "ظلام أزرق مشبع بظلال زرقاء قوية ودوران لوني"
        ),
        Preset("cold_turquoise", "فيروزي بارد", contrast = 0.20f,
            saturation = 0.50f, temperature = -0.60f, tint = -0.65f,
            hueDeg = -70f, category = "بارد",
            hint = "برودة وصبغة خضراء قصوى بدوران لوني كبير"),
        Preset("ice_green", "أخضر جليدي", brightness = 0.10f,
            contrast = 0.10f, saturation = 0.30f, temperature = -1f,
            tint = -1f, hueDeg = -30f, category = "بارد",
            hint = "برودة وصبغة خضراء قصوى فاتحة بدوران لوني"),
        Preset("pale_violet_cool", "بنفسجي بارد فاتح",
            brightness = 0.15f, saturation = 0.20f,
            temperature = -0.60f, tint = 0.80f, hueDeg = 50f,
            fade = 0.20f, category = "بارد",
            hint = "بنفسجي فاتح باهت بدوران لوني كبير"),
        Preset("sky_saturated", "سماوي مشبع", contrast = 0.20f,
            saturation = 0.60f, temperature = -0.80f, tint = -0.20f,
            shadows = -0.20f, hueDeg = -90f, category = "بارد",
            hint = "برودة قوية بدوران لوني ربع دورة نحو السماوي"),
        Preset("cold_violet_pop", "بنفسجي بارد صارخ",
            contrast = 0.25f, saturation = 0.75f, temperature = -1f,
            tint = 1f, hueDeg = 90f, category = "بارد",
            hint = "برودة وصبغة وردية قصوى بدوران ربع دورة نحو البنفسجي"),
        Preset("polar_teal_pop", "فيروزي قطبي صارخ",
            brightness = -0.10f, contrast = 0.30f, saturation = 0.75f,
            temperature = -1f, tint = -1f, hueDeg = -90f,
            category = "بارد",
            hint = "برودة وصبغة خضراء قصوى بدوران ربع دورة معاكس نحو الفيروزي"),
        Preset("snow_blue_faded", "ثلج أزرق باهت",
            brightness = 0.25f, contrast = -0.30f, saturation = -0.40f,
            temperature = -1f, tint = -0.30f, shadows = 0.30f,
            fade = 0.40f, category = "بارد",
            hint = "برودة قصوى فاتحة باهتة وظلال مفتوحة كثلج"),
        // ---- سينمائي ----
        Preset(
            "cinematic", "سينمائي", contrast = 0.38f, saturation = -0.28f,
            shadows = -0.12f, highlights = 0.08f, fade = 0.08f,
            shadowR = -0.030f, shadowG = 0.020f, shadowB = 0.045f,
            highlightR = 0.040f, highlightG = 0.015f, highlightB = -0.020f,
            category = "سينمائي",
            hint = "ظلال مخضرّة مزرقّة وإضاءات دافئة"
        ),
        Preset("drama", "درامي", brightness = -0.06f, contrast = 0.55f,
            saturation = -0.40f, shadows = -0.25f, highlights = 0.12f,
            fade = 0.05f, category = "سينمائي",
            hint = "تباين عالٍ وظلال عميقة"),
        Preset(
            "teal_orange", "ظل أزرق ونور دافئ", contrast = 0.30f,
            saturation = -0.10f, shadows = -0.08f,
            shadowR = -0.040f, shadowG = 0.030f, shadowB = 0.090f,
            highlightR = 0.070f, highlightG = 0.020f, highlightB = -0.050f,
            category = "سينمائي",
            hint = "تلوين منفصل قوي: ظلال زرقاء وإضاءات برتقالية"
        ),
        Preset("noir", "فيلم قاتم", brightness = -0.10f,
            contrast = 0.65f, saturation = -0.60f, shadows = -0.30f,
            fade = 0.12f, category = "سينمائي",
            hint = "قريب من الأبيض والأسود بتباين حاد"),
        Preset(
            "western", "غربي", contrast = 0.30f, saturation = -0.20f,
            temperature = 0.40f, fade = 0.25f,
            shadowR = 0.040f, shadowB = -0.030f,
            category = "سينمائي", hint = "حرارة وبهتان كفيلم قديم ملوّن"
        ),
        Preset(
            "emerald_film", "زمردي سينمائي", contrast = 0.35f,
            saturation = -0.15f, tint = -0.40f,
            shadowG = 0.050f, shadowB = 0.020f, highlightG = 0.020f,
            category = "سينمائي", hint = "خضرة عميقة في الظلال والصبغة"
        ),
        Preset("muted_film", "فيلم خافت", contrast = 0.15f,
            saturation = -0.50f, temperature = -0.15f, fade = 0.30f,
            category = "سينمائي", hint = "تشبع منخفض وبهتان بارد"),
        Preset(
            "yellow_green_film", "أخضر مصفرّ", contrast = 0.40f,
            saturation = -0.20f, hueDeg = -35f,
            shadowG = 0.040f, highlightR = 0.030f, highlightG = 0.030f,
            category = "سينمائي",
            hint = "دوران لوني أخضر مصفرّ كأفلام قديمة"
        ),
        Preset(
            "dark_blue_film", "أزرق داكن", brightness = -0.20f,
            contrast = 0.45f, saturation = -0.10f, temperature = -0.70f,
            shadowB = 0.080f, highlightB = 0.030f,
            category = "سينمائي", hint = "ظلام أزرق عميق بتباين عالٍ"
        ),
        Preset(
            "night_green_film", "أخضر ليلي سينمائي",
            brightness = -0.18f, contrast = 0.50f, saturation = -0.35f,
            tint = -0.30f, shadowG = 0.090f, shadowB = 0.040f,
            highlightG = 0.020f, category = "سينمائي",
            hint = "ظلام بتلوين أخضر قوي في الظلال"
        ),
        Preset(
            "violet_film", "بنفسجي سينمائي", contrast = 0.40f,
            saturation = -0.25f, tint = 0.40f, hueDeg = 30f,
            shadowR = 0.050f, shadowB = 0.090f,
            highlightR = 0.030f, highlightB = 0.020f,
            category = "سينمائي",
            hint = "تلوين بنفسجي في الظل والنور بدوران لوني"
        ),
        Preset(
            "red_film", "أحمر سينمائي", contrast = 0.45f,
            saturation = -0.20f, tint = 0.30f, hueDeg = 40f,
            shadowR = 0.090f, shadowB = 0.030f, highlightR = 0.040f,
            category = "سينمائي",
            hint = "تلوين أحمر قوي في الظلال بدوران لوني وتباين عالٍ"
        ),
        Preset(
            "warm_shadow_cool_light", "ظل دافئ ونور بارد",
            contrast = 0.50f, saturation = -0.35f, temperature = -0.10f,
            fade = 0.15f, shadowR = 0.100f, shadowG = 0.020f,
            shadowB = -0.060f, highlightR = -0.040f,
            highlightG = 0.020f, highlightB = 0.110f,
            category = "سينمائي",
            hint = "تلوين منفصل معكوس: ظلال دافئة وإضاءات زرقاء"
        ),
        Preset(
            "green_magenta_film", "ظل أخضر ونور وردي",
            contrast = 0.50f, saturation = -0.40f,
            shadowG = 0.12f, shadowB = -0.04f,
            highlightR = 0.12f, highlightB = 0.12f,
            category = "سينمائي",
            hint = "تلوين منفصل أقصى: ظلال خضراء وإضاءات وردية"
        ),
        Preset(
            "yellow_film", "أصفر سينمائي", contrast = 0.45f,
            saturation = -0.30f, hueDeg = -20f, fade = 0.10f,
            shadowR = 0.08f, shadowG = 0.08f,
            highlightR = 0.10f, highlightG = 0.07f,
            category = "سينمائي",
            hint = "تلوين أصفر في الظل والنور بتباين عالٍ"
        ),
        Preset(
            "deep_teal_film", "فيروزي سينمائي عميق",
            contrast = 0.55f, saturation = -0.20f,
            temperature = -0.50f, tint = -0.50f,
            shadowG = 0.10f, shadowB = 0.12f,
            highlightG = 0.05f, highlightB = 0.08f,
            category = "سينمائي",
            hint = "تلوين فيروزي قوي في الظل والنور وبرودة"
        ),
        Preset(
            "blue_shadow_green_light", "ظل أزرق ونور أخضر",
            contrast = 0.30f, saturation = -0.10f, temperature = -0.60f,
            tint = -0.60f, hueDeg = -40f,
            shadowG = 0.04f, shadowB = 0.12f, highlightG = 0.12f,
            category = "سينمائي",
            hint = "تلوين منفصل: ظلال زرقاء وإضاءات خضراء ببرودة ودوران لوني"
        ),
        Preset(
            "magenta_shadow_yellow_light", "ظل وردي ونور أصفر",
            brightness = -0.10f, contrast = 0.80f, saturation = -0.70f,
            fade = 0.25f, hueDeg = 30f,
            shadowR = 0.12f, shadowB = 0.12f,
            highlightR = 0.12f, highlightG = 0.12f,
            category = "سينمائي",
            hint = "تلوين منفصل أقصى: ظلال وردية وإضاءات صفراء بتباين حاد"
        ),
        Preset(
            "yellow_shadow_cyan_light", "ظل أصفر ونور فيروزي",
            brightness = -0.25f, contrast = 0.65f, saturation = -0.50f,
            shadows = -0.60f, highlights = 0.60f,
            shadowR = 0.12f, shadowG = 0.12f,
            highlightG = 0.12f, highlightB = 0.12f,
            category = "سينمائي",
            hint = "تلوين منفصل أقصى: ظلال صفراء غائرة وإضاءات فيروزية صارخة"
        ),
        // ---- أبيض وأسود ----
        Preset("mono", "أبيض وأسود", contrast = 0.18f, saturation = -1f,
            shadows = -0.05f, category = "أبيض وأسود",
            hint = "رمادي متوازن بتباين معتدل"),
        Preset("mono_soft", "رمادي ناعم", brightness = 0.02f,
            contrast = -0.28f, saturation = -1f, shadows = 0.12f,
            fade = 0.15f, category = "أبيض وأسود",
            hint = "تباين منخفض وظلال مفتوحة"),
        Preset("mono_hard", "تباين حاد", contrast = 0.70f,
            saturation = -1f, shadows = -0.20f, highlights = 0.15f,
            category = "أبيض وأسود", hint = "أسود عميق وأبيض صارخ"),
        Preset("silver", "فضي", brightness = 0.10f, contrast = 0.25f,
            saturation = -1f, shadows = 0.05f, highlights = 0.20f,
            category = "أبيض وأسود", hint = "رمادي فاتح لامع الإضاءات"),
        Preset("charcoal", "فحمي", brightness = -0.15f,
            contrast = 0.45f, saturation = -1f, shadows = -0.25f,
            category = "أبيض وأسود", hint = "رمادي داكن ثقيل"),
        Preset("newspaper", "صحيفة", brightness = 0.12f,
            contrast = 0.20f, saturation = -1f, highlights = 0.10f,
            fade = 0.60f, category = "أبيض وأسود",
            hint = "بهتان قوي كحبر على ورق"),
        Preset(
            "warm_mono", "رمادي دافئ", brightness = -0.05f,
            contrast = 0.35f, saturation = -1f, temperature = 1f,
            tint = 0.35f, shadowR = 0.060f, shadowB = -0.050f,
            highlightR = 0.050f, highlightB = -0.040f,
            category = "أبيض وأسود",
            hint = "رمادي بصبغة دافئة في الظل والنور"
        ),
        Preset("cool_mono", "رمادي بارد", contrast = 0.30f,
            saturation = -1f, temperature = -0.85f, shadows = -0.10f,
            category = "أبيض وأسود", hint = "رمادي بصبغة زرقاء باردة"),
        Preset(
            "green_mono", "رمادي أخضر", contrast = 0.30f,
            saturation = -1f, temperature = -0.30f, tint = -1f,
            shadowG = 0.060f, highlightG = 0.040f,
            category = "أبيض وأسود",
            hint = "رمادي بصبغة خضراء قصوى في الظل والنور"
        ),
        Preset(
            "rose_mono", "رمادي وردي", contrast = 0.25f,
            saturation = -1f, temperature = 0.30f, tint = 1f,
            shadowR = 0.050f, shadowB = 0.020f, highlightR = 0.040f,
            category = "أبيض وأسود",
            hint = "رمادي بصبغة وردية قصوى في الظل والنور"
        ),
        Preset(
            "deep_blue_mono", "رمادي أزرق عميق", brightness = -0.12f,
            contrast = 0.55f, saturation = -1f, temperature = -1f,
            tint = -0.40f, shadowB = 0.080f, highlightB = 0.050f,
            category = "أبيض وأسود",
            hint = "رمادي داكن ببرودة قصوى وصبغة زرقاء في الظل والنور"
        ),
        Preset(
            "violet_mono", "رمادي بنفسجي", brightness = -0.18f,
            contrast = 0.60f, saturation = -1f, temperature = -0.50f,
            tint = 1f, fade = 0.20f, shadowR = 0.090f,
            shadowB = 0.110f, highlightR = 0.050f, highlightB = 0.070f,
            category = "أبيض وأسود",
            hint = "رمادي داكن بصبغة بنفسجية قصوى في الظل والنور"
        ),
        Preset(
            "yellow_mono", "رمادي أصفر", brightness = 0.15f,
            contrast = -0.20f, saturation = -1f, temperature = 1f,
            tint = -1f, shadows = 0.30f, fade = 0.40f,
            shadowR = 0.12f, shadowG = 0.12f,
            highlightR = 0.10f, highlightG = 0.10f,
            category = "أبيض وأسود",
            hint = "رمادي فاتح بصبغة صفراء قصوى في الظل والنور"
        ),
        Preset("white_mono", "رمادي أبيض", brightness = 0.35f,
            contrast = -0.50f, saturation = -1f, shadows = 0.40f,
            highlights = 0.40f, fade = 0.30f,
            category = "أبيض وأسود",
            hint = "رمادي أبيض فاتح جداً بتباين منخفض"),
        Preset("black_mono", "رمادي أسود", brightness = -0.40f,
            contrast = 0.30f, saturation = -1f, shadows = -0.50f,
            highlights = -0.40f, category = "أبيض وأسود",
            hint = "رمادي أسود داكن جداً بظلال وإضاءات غائرة"),
        Preset(
            "cyan_mono", "رمادي فيروزي", brightness = 0.15f,
            contrast = -0.30f, saturation = -1f, temperature = -1f,
            tint = -1f, shadows = 0.40f, fade = 0.35f,
            shadowG = 0.04f, shadowB = 0.12f,
            highlightG = 0.04f, highlightB = 0.12f,
            category = "أبيض وأسود",
            hint = "رمادي فاتح باهت بصبغة فيروزية قصوى في الظل والنور"
        ),
        Preset(
            "orange_mono", "رمادي برتقالي", brightness = 0.15f,
            contrast = -0.10f, saturation = -1f, temperature = 1f,
            tint = -0.40f, fade = 0.50f,
            shadowR = 0.12f, shadowG = 0.05f,
            highlightR = 0.12f, highlightG = 0.05f,
            category = "أبيض وأسود",
            hint = "رمادي فاتح ببهتان قوي وصبغة برتقالية في الظل والنور"
        ),
        Preset(
            "lime_mono_dark", "رمادي ليموني داكن", brightness = -0.05f,
            contrast = 0.85f, saturation = -1f, temperature = 0.80f,
            tint = -1f, shadows = -0.60f, highlights = 0.50f,
            shadowR = 0.06f, shadowG = 0.12f,
            highlightR = 0.04f, highlightG = 0.10f,
            category = "أبيض وأسود",
            hint = "رمادي حاد التباين بصبغة ليمونية قصوى في الظل والنور"
        ),
        // ---- زاهي ----
        Preset("vivid", "حيوي", brightness = 0.02f, contrast = 0.22f,
            saturation = 0.55f, shadows = 0.05f, highlights = 0.05f,
            category = "زاهي", hint = "تشبع وتباين نشطان"),
        Preset("nature", "طبيعة", contrast = 0.15f, saturation = 0.40f,
            tint = -0.30f, hueDeg = -8f, category = "زاهي",
            hint = "خضرة أقوى بصبغة ودوران لوني"),
        Preset("pop", "ألوان صارخة", contrast = 0.30f,
            saturation = 0.85f, category = "زاهي",
            hint = "تشبع أقصى تقريباً بلا تغيير صبغة"),
        Preset("tropical", "استوائي", saturation = 0.60f,
            temperature = 0.20f, tint = -0.20f, hueDeg = -15f,
            category = "زاهي", hint = "دافئ مخضرّ بدوران لوني واضح"),
        Preset("candy", "حلوى", brightness = 0.08f, saturation = 0.70f,
            tint = 0.30f, hueDeg = 10f, category = "زاهي",
            hint = "وردي مشبع فاتح"),
        Preset("glow_colors", "توهج ألوان", contrast = 0.45f,
            saturation = 0.90f, shadows = -0.15f, hueDeg = 20f,
            category = "زاهي",
            hint = "تشبع وتباين ودوران لوني كبير"),
        Preset("autumn", "خريفي", contrast = 0.10f, saturation = 0.45f,
            temperature = 0.50f, hueDeg = -18f, category = "زاهي",
            hint = "دفء يدفع الخضرة نحو البرتقالي"),
        Preset("spring", "ربيعي", brightness = 0.10f,
            saturation = 0.35f, tint = -0.15f, hueDeg = 8f,
            category = "زاهي", hint = "فاتح منعش بدوران لوني خفيف"),
        Preset("neon_pink", "وردي صارخ", contrast = 0.25f,
            saturation = 0.80f, tint = 0.40f, hueDeg = 45f,
            category = "زاهي", hint = "دوران لوني أقصى نحو الوردي المشبع"),
        Preset("electric_blue", "أزرق كهربائي", contrast = 0.30f,
            saturation = 0.70f, temperature = -0.30f, hueDeg = -45f,
            category = "زاهي", hint = "دوران لوني أقصى نحو الأزرق المشبع"),
        Preset("lemon", "ليموني", brightness = 0.08f, contrast = 0.15f,
            saturation = 0.65f, tint = -0.35f, hueDeg = -35f,
            category = "زاهي", hint = "أصفر مخضرّ مشبع فاتح"),
        Preset("purple_pop", "أرجواني صارخ", contrast = 0.30f,
            saturation = 0.85f, tint = 0.50f, hueDeg = 60f,
            category = "زاهي",
            hint = "دوران لوني أقصى نحو الأرجواني المشبع"),
        Preset("neon_green", "أخضر صارخ", brightness = 0.05f,
            contrast = 0.35f, saturation = 0.90f, tint = -0.50f,
            hueDeg = -60f, category = "زاهي",
            hint = "دوران لوني أقصى نحو الأخضر المشبع الفاتح"),
        Preset("reverse_hue_turn", "دوران ألوان معاكس",
            contrast = 0.25f, saturation = 0.55f, hueDeg = -90f,
            category = "زاهي",
            hint = "دوران لوني ربع دورة بالاتجاه المعاكس مع تشبع قوي"),
        Preset("strong_hue_turn", "دوران ألوان قوي",
            contrast = 0.25f, saturation = 0.55f, hueDeg = 90f,
            category = "زاهي",
            hint = "دوران لوني ربع دورة مع تشبع قوي"),
        Preset("hue_third_turn", "دوران ثلث دورة",
            contrast = 0.30f, saturation = 0.60f, hueDeg = 120f,
            category = "زاهي",
            hint = "دوران لوني ثلث دورة كامل مع تشبع قوي"),
        Preset("hue_third_reverse", "دوران ثلث معاكس",
            contrast = 0.30f, saturation = 0.60f, hueDeg = -120f,
            category = "زاهي",
            hint = "دوران لوني ثلث دورة بالاتجاه المعاكس مع تشبع قوي"),
        Preset("dark_saturated", "مشبع داكن", brightness = -0.20f,
            contrast = 0.60f, saturation = 1f, shadows = -0.40f,
            highlights = 0.20f, hueDeg = -15f, category = "زاهي",
            hint = "تشبع أقصى داكن بتباين عالٍ وظلال غائرة"),
        Preset("hue_third_fire", "دوران ثلث ناري",
            brightness = -0.15f, contrast = 0.60f, saturation = 1f,
            temperature = 1f, tint = 1f, hueDeg = 120f,
            category = "زاهي",
            hint = "دوران ثلث دورة بتشبع أقصى وحرارة وصبغة وردية قصوى"),
        Preset("hue_third_polar", "دوران ثلث قطبي",
            brightness = -0.10f, contrast = 0.60f, saturation = 1f,
            temperature = -1f, tint = -1f, hueDeg = -120f,
            category = "زاهي",
            hint = "دوران ثلث معاكس بتشبع أقصى وبرودة وصبغة خضراء قصوى"),
        Preset("saturation_super", "تشبع فائق", brightness = -0.15f,
            contrast = 0.70f, saturation = 1.2f, temperature = 0.40f,
            tint = 0.40f, shadows = -0.40f, highlights = 0.10f,
            hueDeg = 15f, category = "زاهي",
            hint = "تشبع فوق الأقصى المعتاد بتباين عالٍ ودفء وردي"),
        // ---- هادئ ----
        Preset("faded", "باهت", brightness = 0.05f, contrast = -0.18f,
            saturation = -0.35f, fade = 0.75f, category = "هادئ",
            hint = "بهتان قوي يرفع الأسود ويخفض الأبيض"),
        Preset(
            "vintage", "قديم", contrast = -0.08f, saturation = -0.30f,
            temperature = 0.30f, tint = 0.08f, fade = 0.45f,
            shadowR = 0.030f, shadowG = 0.015f, shadowB = -0.020f,
            category = "هادئ", hint = "دفء وبهتان كصورة عائلية قديمة"
        ),
        Preset("portrait", "بشرة ناعمة", brightness = 0.08f, contrast = -0.15f,
            saturation = -0.08f, temperature = 0.15f,
            shadows = 0.12f, highlights = -0.12f, category = "هادئ",
            hint = "تباين أقل وظلال مفتوحة وإضاءات مهدّأة"),
        Preset("pastel", "باستيل هادئ", brightness = 0.12f, contrast = -0.25f,
            saturation = -0.20f, shadows = 0.10f, highlights = 0.10f,
            fade = 0.35f, category = "هادئ",
            hint = "فاتح منخفض التباين والتشبع"),
        Preset("mist", "ضبابي", brightness = 0.18f, contrast = -0.45f,
            saturation = -0.35f, temperature = -0.15f, fade = 0.65f,
            category = "هادئ", hint = "بهتان بارد شديد كضباب"),
        Preset("cream", "كريمي", brightness = 0.08f,
            saturation = -0.25f, temperature = 0.25f,
            highlights = 0.10f, fade = 0.30f, category = "هادئ",
            hint = "دفء فاتح ببهتان معتدل"),
        Preset("sage", "مريمية", brightness = 0.05f,
            saturation = -0.30f, tint = -0.25f, fade = 0.20f,
            hueDeg = -10f, category = "هادئ",
            hint = "خضرة رمادية خافتة"),
        Preset("lavender", "لافندر", brightness = 0.08f,
            saturation = -0.15f, temperature = -0.30f, tint = 0.30f,
            fade = 0.25f, category = "هادئ",
            hint = "بنفسجي فاتح باهت"),
        Preset("morning", "صباح هادئ", brightness = 0.12f,
            contrast = -0.10f, saturation = 0.05f, temperature = 0.20f,
            shadows = 0.15f, category = "هادئ",
            hint = "إشراق دافئ وظلال مفتوحة بلا بهتان"),
        Preset("pale_rose", "وردي باهت", brightness = 0.10f,
            saturation = -0.25f, tint = 0.45f, fade = 0.50f,
            category = "هادئ", hint = "وردي فاتح ببهتان قوي"),
        Preset("pale_blue", "أزرق باهت", brightness = 0.08f,
            saturation = -0.30f, temperature = -0.45f, fade = 0.55f,
            category = "هادئ", hint = "أزرق فاتح ببهتان قوي"),
        Preset("sandy_calm", "رملي هادئ", brightness = 0.02f,
            contrast = -0.35f, saturation = -0.15f, temperature = 0.60f,
            hueDeg = 20f, fade = 0.55f, category = "هادئ",
            hint = "رمل دافئ منخفض التباين ببهتان"),
        Preset("pale_green_calm", "أخضر باهت هادئ", brightness = 0.10f,
            contrast = -0.20f, saturation = -0.45f, tint = -0.55f,
            fade = 0.60f, hueDeg = -20f, category = "هادئ",
            hint = "خضرة فاتحة ببهتان قوي وتشبع منخفض"),
        Preset("deep_lavender_calm", "بنفسجي باهت عميق",
            brightness = -0.05f, saturation = -0.20f,
            temperature = -0.50f, tint = 0.65f, fade = 0.45f,
            hueDeg = 25f, category = "هادئ",
            hint = "بنفسجي أعمق ببهتان وصبغة وردية قوية"),
        Preset("deep_sage_calm", "أخضر رمادي عميق",
            brightness = -0.18f, contrast = -0.30f, saturation = -0.70f,
            tint = -0.60f, fade = 0.65f, hueDeg = -50f,
            category = "هادئ",
            hint = "خضرة رمادية داكنة ببهتان قوي ودوران لوني كبير"),
        Preset("dark_rose_calm", "وردي رمادي داكن",
            brightness = -0.08f, contrast = -0.25f, saturation = -0.40f,
            temperature = 0.20f, tint = 0.70f, fade = 0.55f,
            hueDeg = 30f, category = "هادئ",
            hint = "وردي داكن خافت ببهتان قوي وصبغة وردية"),
        Preset("max_fade_green", "بهتان أخضر أقصى",
            brightness = 0.05f, contrast = -0.50f,
            saturation = -0.70f, tint = -0.80f, fade = 1f,
            hueDeg = -60f, category = "هادئ",
            hint = "بهتان كامل بصبغة خضراء ودوران لوني كبير"),
        Preset("dark_blue_calm", "أزرق داكن باهت",
            brightness = -0.30f, contrast = -0.40f,
            saturation = -0.60f, temperature = -0.70f, fade = 0.80f,
            hueDeg = 20f, category = "هادئ",
            hint = "زرقة داكنة خافتة ببهتان قوي وتباين منخفض"),
        Preset("deep_rose_calm", "وردي باهت أقصى",
            brightness = -0.10f, contrast = -0.10f,
            saturation = -0.30f, temperature = 0.90f, tint = 1f,
            fade = 0.90f, hueDeg = 70f, category = "هادئ",
            hint = "بهتان شبه كامل بحرارة وصبغة وردية قصوى"),
        Preset("violet_fade_full", "بهتان بنفسجي كامل",
            brightness = 0.10f, contrast = -0.40f, saturation = -0.50f,
            temperature = -1f, tint = 1f, fade = 1f, hueDeg = 90f,
            category = "هادئ",
            hint = "بهتان كامل ببرودة وصبغة وردية قصوى ودوران ربع دورة"),
        Preset("yellow_fade_max", "بهتان أصفر أقصى",
            brightness = 0.25f, contrast = -0.90f, saturation = -0.20f,
            temperature = 1f, tint = -1f, shadows = 0.60f, fade = 0.85f,
            hueDeg = -90f, category = "هادئ",
            hint = "بهتان شبه كامل فاتح بحرارة وصبغة خضراء قصوى ودوران معاكس"),
        Preset("night_faded_deep", "ليل باهت عميق",
            brightness = -0.35f, contrast = -0.70f, saturation = -0.80f,
            temperature = -0.90f, tint = 0.30f, fade = 0.95f,
            hueDeg = -30f, category = "هادئ",
            hint = "ظلام بارد خافت ببهتان شبه كامل وتباين منخفض جداً")
    )

    /** عدّ كل تصنيف محفوظ مرة (5.4) لا مسح للكتالوج مع كل بناء لوحة. */
    val CATEGORY_COUNTS: Map<String, Int> =
        CATEGORIES.associateWith { cat -> PRESETS.count { it.category == cat } }

    /** بحث بالاسم/التصنيف/الوصف (عربي متسامح) + تصنيف مختار. */
    fun filter(category: String?, query: String): List<Preset> {
        // الاستعلام يُطبَّع ويُقسَّم مرة واحدة ونص كل فلتر جاهز
        // (5.4: كان كل حرف بحث يعيد تطبيع أسماء الفلاتر ووصفها)
        val words = GeneratedAudio.normalizeArabic(query)
            .split(' ').filter { it.isNotEmpty() }
        return PRESETS.filter { p ->
            (category == null || p.category == category) &&
                words.all { it in p.searchText }
        }
    }

    // بحث بالمعرف خريطة لا مسح خطي (6.0): effective تُستدعى
    // مع كل إطار معاينة وشارة خط زمني، والكتالوج صار 134
    private val PRESET_BY_ID: Map<String, Preset> =
        PRESETS.associateBy { it.id }

    fun presetById(id: String?): Preset =
        PRESET_BY_ID[id] ?: PRESETS[0]

    /** القيم الفعّالة بعد ضرب الفلتر بقوته وجمع التعديلات وقصّ الحدود. */
    data class Effective(
        val brightness: Float = 0f,
        val contrast: Float = 0f,
        val saturation: Float = 0f,
        val temperature: Float = 0f,
        val tint: Float = 0f,
        val shadows: Float = 0f,
        val highlights: Float = 0f,
        val fade: Float = 0f,
        val hueDeg: Float = 0f,
        val shadowR: Float = 0f, val shadowG: Float = 0f, val shadowB: Float = 0f,
        val highlightR: Float = 0f, val highlightG: Float = 0f,
        val highlightB: Float = 0f,
        val sharpness: Float = 0f, // 0..1
        val blur: Float = 0f       // 0..1
    ) {
        /** لا أثر لونياً (الحدة/التمويه وحدهما أثر مكاني لا لوني). */
        val isColorIdentity: Boolean
            get() = listOf(
                brightness, contrast, saturation, temperature, tint,
                shadows, highlights, fade, hueDeg / 60f,
                shadowR, shadowG, shadowB, highlightR, highlightG, highlightB
            ).all { abs(it) < 0.001f }

        val isIdentity: Boolean
            get() = isColorIdentity && sharpness < 0.001f && blur < 0.001f

        private fun sigOf(values: List<Float>): String =
            values.joinToString(",") {
                // -0.0 (حقل سالب × قوة صفر) كان يطبع «-0.000»
                // فتختلف بصمة نفس الأثر الفعلي
                String.format(
                    Locale.US, "%.3f", if (abs(it) < 0.0005f) 0f else it
                )
            }

        /** مفتاح مقارنة/تخزين مؤقت كامل (تقريب 3 خانات). */
        fun signature(): String = sigOf(listOf(
            brightness, contrast, saturation, temperature, tint, shadows,
            highlights, fade, hueDeg, shadowR, shadowG, shadowB,
            highlightR, highlightG, highlightB, sharpness, blur
        ))

        /**
         * مفتاح لوني فقط لجداول LUT التصدير: cubeText لا يستعمل
         * الحدة/التمويه، فمقاطع بنفس الدرجة وحدة مختلفة كانت
         * تولّد جدولاً مكرراً لكل قيمة حدة.
         */
        fun colorSignature(): String = sigOf(listOf(
            brightness, contrast, saturation, temperature, tint, shadows,
            highlights, fade, hueDeg, shadowR, shadowG, shadowB,
            highlightR, highlightG, highlightB
        ))
    }

    fun effective(grade: ColorGrade?): Effective {
        if (grade == null) return Effective()
        val p = presetById(grade.presetId)
        // دفاع أخير: coerceIn لا يطهر NaN (مقارناته كلها خاطئة فيمرّ
        // كما هو) فكان NaN غير مطبّع يصل شييدر GL وجدول .cube
        // («NaN» نصاً فينهار lut3d) إن استُدعيت الصيغة قبل normalize
        fun finite(v: Float, fallback: Float = 0f): Float =
            if (v.isFinite()) v else fallback
        val s = finite(grade.presetStrength, 1f).coerceIn(0f, 1f)
        fun mix(preset: Float, adjust: Float): Float =
            (preset * s + finite(adjust)).coerceIn(-1f, 1f)
        return Effective(
            brightness = mix(p.brightness, grade.brightness),
            contrast = mix(p.contrast, grade.contrast),
            saturation = (p.saturation * s + finite(grade.saturation))
                .coerceIn(-1f, 1.2f),
            temperature = mix(p.temperature, grade.temperature),
            tint = mix(p.tint, grade.tint),
            shadows = mix(p.shadows, grade.shadows),
            highlights = mix(p.highlights, grade.highlights),
            fade = (p.fade * s + finite(grade.fade)).coerceIn(0f, 1f),
            hueDeg = (p.hueDeg * s + finite(grade.hueDeg))
                .coerceIn(-120f, 120f),
            shadowR = (p.shadowR * s).coerceIn(-0.12f, 0.12f),
            shadowG = (p.shadowG * s).coerceIn(-0.12f, 0.12f),
            shadowB = (p.shadowB * s).coerceIn(-0.12f, 0.12f),
            highlightR = (p.highlightR * s).coerceIn(-0.12f, 0.12f),
            highlightG = (p.highlightG * s).coerceIn(-0.12f, 0.12f),
            highlightB = (p.highlightB * s).coerceIn(-0.12f, 0.12f),
            sharpness = finite(grade.sharpness).coerceIn(0f, 1f),
            blur = finite(grade.blur).coerceIn(0f, 1f)
        )
    }

    fun isIdentity(grade: ColorGrade?): Boolean = effective(grade).isIdentity

    /**
     * الصيغة نفسها: مدخل RGB ‏0..1 ومخرج مقصوص 0..1.
     * الترتيب: حرارة/صبغة ← سطوع ← تباين ← ظلال/إضاءات ← تشبع ←
     * دوران صبغة لونية ← تلوين منفصل ← بهتان. شييدر المعاينة ينسخها.
     */
    fun apply(eff: Effective, rIn: Float, gIn: Float, bIn: Float): FloatArray {
        var r = rIn
        var g = gIn
        var b = bIn
        // حرارة: + أدفأ (أحمر أعلى/أزرق أخفض)؛ صبغة: + وردي، - أخضر
        r *= 1f + 0.25f * eff.temperature + 0.12f * eff.tint
        g *= 1f - 0.18f * eff.tint
        b *= 1f - 0.25f * eff.temperature + 0.12f * eff.tint
        // سطوع ثم تباين حول المنتصف
        val bright = eff.brightness * 0.35f
        r += bright; g += bright; b += bright
        val contrastFactor = 1f + eff.contrast * 0.9f
        r = (r - 0.5f) * contrastFactor + 0.5f
        g = (g - 0.5f) * contrastFactor + 0.5f
        b = (b - 0.5f) * contrastFactor + 0.5f
        // ظلال/إضاءات بوزن لمعان تربيعي
        var y = luma(r, g, b)
        val shadowW = (1f - y) * (1f - y)
        val highlightW = y * y
        val lift = eff.shadows * 0.35f * shadowW +
            eff.highlights * 0.35f * highlightW
        r += lift; g += lift; b += lift
        // تشبع حول اللمعان
        y = luma(r, g, b)
        val satFactor = 1f + eff.saturation
        r = y + (r - y) * satFactor
        g = y + (g - y) * satFactor
        b = y + (b - y) * satFactor
        // دوران الصبغة اللونية (مصفوفة hue-rotate القياسية)
        if (abs(eff.hueDeg) > 0.01f) {
            val rad = Math.toRadians(eff.hueDeg.toDouble())
            val c = cos(rad).toFloat()
            val s = sin(rad).toFloat()
            val nr = r * (0.213f + c * 0.787f - s * 0.213f) +
                g * (0.715f - c * 0.715f - s * 0.715f) +
                b * (0.072f - c * 0.072f + s * 0.928f)
            val ng = r * (0.213f - c * 0.213f + s * 0.143f) +
                g * (0.715f + c * 0.285f + s * 0.140f) +
                b * (0.072f - c * 0.072f - s * 0.283f)
            val nb = r * (0.213f - c * 0.213f - s * 0.787f) +
                g * (0.715f - c * 0.715f + s * 0.715f) +
                b * (0.072f + c * 0.928f + s * 0.072f)
            r = nr; g = ng; b = nb
        }
        // تلوين منفصل للظلال والإضاءات
        y = luma(r, g, b)
        val sw = (1f - y) * (1f - y)
        val hw = y * y
        r += eff.shadowR * sw + eff.highlightR * hw
        g += eff.shadowG * sw + eff.highlightG * hw
        b += eff.shadowB * sw + eff.highlightB * hw
        // بهتان: رفع الأسود وخفض الأبيض
        val fadeScale = 1f - eff.fade * 0.45f
        val fadeLift = eff.fade * 0.18f
        r = r * fadeScale + fadeLift
        g = g * fadeScale + fadeLift
        b = b * fadeScale + fadeLift
        fun clamp01(v: Float): Float =
            if (v.isFinite()) v.coerceIn(0f, 1f) else 0f
        return floatArrayOf(clamp01(r), clamp01(g), clamp01(b))
    }

    fun luma(r: Float, g: Float, b: Float): Float =
        0.2126f * r + 0.7152f * g + 0.0722f * b

    /**
     * جدول .cube من الصيغة نفسها (أحمر أسرع تغيراً كما تقتضي الصيغة).
     * 33³ توازن دقة/حجم؛ الاستيفاء في lut3d ثلاثي الخطية افتراضياً
     * ونطلب tetrahedral لأقرب مطابقة.
     */
    fun cubeText(eff: Effective, size: Int = 33): String {
        // حجم 1 كان قسمة على صفر (NaN في الجدول) وحجم ضخم تخصيصاً
        // ينفجر؛ الاستعمال الفعلي 33 والاختبار 5
        val size = size.coerceIn(2, 64)
        val sb = StringBuilder(size * size * size * 24)
        sb.append("TITLE \"Laqta\"\n")
        sb.append("LUT_3D_SIZE ").append(size).append('\n')
        sb.append("DOMAIN_MIN 0.0 0.0 0.0\nDOMAIN_MAX 1.0 1.0 1.0\n")
        val denom = (size - 1).toFloat()
        for (bi in 0 until size) {
            for (gi in 0 until size) {
                for (ri in 0 until size) {
                    val out = apply(eff, ri / denom, gi / denom, bi / denom)
                    sb.append(String.format(
                        Locale.US, "%.6f %.6f %.6f\n", out[0], out[1], out[2]
                    ))
                }
            }
        }
        return sb.toString()
    }

    /**
     * سلسلة FFmpeg تقريبية بديلة إن تعذّرت كتابة ملف LUT (eq/hue/
     * colorbalance). ليست مطابقة للصيغة — الظلال/الإضاءات والتلوين
     * المنفصل تقريبيان والبهتان يُطوى في السطوع/التباين.
     */
    fun ffmpegApproxChain(eff: Effective): String {
        if (eff.isColorIdentity) return ""
        fun f(v: Float) = String.format(Locale.US, "%.4f", v)
        val parts = mutableListOf<String>()
        val rs = (eff.shadowR * 4f + eff.temperature * 0.15f).coerceIn(-1f, 1f)
        val gs = (eff.shadowG * 4f - eff.tint * 0.15f).coerceIn(-1f, 1f)
        val bs = (eff.shadowB * 4f - eff.temperature * 0.15f).coerceIn(-1f, 1f)
        val rh = (eff.highlightR * 4f + eff.temperature * 0.10f).coerceIn(-1f, 1f)
        val gh = (eff.highlightG * 4f - eff.tint * 0.10f).coerceIn(-1f, 1f)
        val bh = (eff.highlightB * 4f - eff.temperature * 0.10f).coerceIn(-1f, 1f)
        if (listOf(rs, gs, bs, rh, gh, bh).any { abs(it) > 0.005f }) {
            parts += "colorbalance=rs=${f(rs)}:gs=${f(gs)}:bs=${f(bs)}" +
                ":rh=${f(rh)}:gh=${f(gh)}:bh=${f(bh)}"
        }
        val brightness = (eff.brightness * 0.35f + eff.fade * 0.10f +
            eff.shadows * 0.08f + eff.highlights * 0.08f).coerceIn(-1f, 1f)
        val contrast = ((1f + eff.contrast * 0.9f) * (1f - eff.fade * 0.40f))
            .coerceIn(0.1f, 2.5f)
        val saturation = (1f + eff.saturation).coerceIn(0f, 3f)
        parts += "eq=brightness=${f(brightness)}:contrast=${f(contrast)}" +
            ":saturation=${f(saturation)}"
        if (abs(eff.hueDeg) > 0.5f) parts += "hue=h=${f(eff.hueDeg)}"
        return parts.joinToString(",")
    }

    /**
     * سلسلة حدة/تمويه للتصدير. نصف قطر التمويه يتناسب مع ارتفاع
     * المصدر حتى يبدو الأثر نفسه بأي دقة، ومقصوص بأصغر بعد.
     */
    fun spatialChain(eff: Effective, srcWidth: Int, srcHeight: Int): String {
        val parts = mutableListOf<String>()
        if (eff.blur > 0.001f) {
            val h = max(2, srcHeight)
            // boxblur يرفض نصف قطر >= نصف بعد مستواه: مستوى الكروما
            // في yuv420p نصف الأبعاد، فكان radius نفسه للكروما ينهار
            // التصدير كله لمقطع ضيق (16x1080) أو صغير (4x4) بتمويه
            // وحده بلا LUT. نصف قطر الكروما نصف اللمعان (نفس الأثر
            // البصري على مستواه الأصغر) ولكلٍّ سقفه؛ إن لم يتسع
            // الإطار أصلاً يُتخطى التمويه بدل إفشال التصدير
            val minDim = min(srcWidth, srcHeight)
            val lumaCap = minDim / 2 - 1
            if (lumaCap >= 1) {
                val radius = (eff.blur * h / 180f).roundToInt()
                    .coerceIn(1, min(16, lumaCap))
                val chromaCap = max(0, minDim / 4 - 1)
                val chromaRadius = min(radius / 2, chromaCap)
                parts += "boxblur=luma_radius=$radius:luma_power=2" +
                    ":chroma_radius=$chromaRadius:chroma_power=2"
            }
        }
        if (eff.sharpness > 0.001f) {
            val amount = (eff.sharpness * 2.2f).coerceIn(0f, 3f)
            val m = if (min(srcWidth, srcHeight) >= 64) 5 else 3
            parts += String.format(
                Locale.US,
                "unsharp=lx=%d:ly=%d:la=%.3f:cx=%d:cy=%d:ca=%.3f",
                m, m, amount, m, m, amount * 0.5f
            )
        }
        return parts.joinToString(",")
    }

    /**
     * تطبيق الصيغة + تقريب الجيران على بكسلات ARGB (معاينة الصورة).
     * يعيد مصفوفة جديدة ولا يمس الأصل.
     */
    fun applyToPixels(
        pixels: IntArray, width: Int, height: Int, eff: Effective
    ): IntArray {
        // أبعاد لا تطابق المصفوفة (أو فيض width*height) كانت انهيار
        // فهرس؛ الأصل بلا لون أهون من سقوط المعاينة
        if (eff.isIdentity || width <= 0 || height <= 0 ||
            pixels.size.toLong() < width.toLong() * height.toLong()
        ) return pixels.copyOf()
        fun channel(pixel: Int, shift: Int): Float =
            ((pixel shr shift) and 0xFF) / 255f
        fun pack(alpha: Int, r: Float, g: Float, b: Float): Int = alpha or
            ((r * 255f).roundToInt().coerceIn(0, 255) shl 16) or
            ((g * 255f).roundToInt().coerceIn(0, 255) shl 8) or
            (b * 255f).roundToInt().coerceIn(0, 255)
        // اللون أولاً ثم الحدة/التمويه على الناتج، كترتيب التصدير
        // (lut3d ثم boxblur/unsharp): كان المكاني قبل اللون في
        // المعاينة فتضخّم/تُقصّ حواف الحدة بالتباين والتشبع خلافاً
        // للتصدير، خصوصاً بتعديلات متطرفة مجتمعة
        val graded = IntArray(width * height)
        for (i in graded.indices) {
            val center = pixels[i]
            val out = apply(
                eff, channel(center, 16), channel(center, 8), channel(center, 0)
            )
            graded[i] = pack(
                center and 0xFF000000.toInt(), out[0], out[1], out[2]
            )
        }
        if (eff.blur <= 0.001f && eff.sharpness <= 0.001f) return graded
        val blurStep = if (eff.blur > 0.001f) {
            (eff.blur * height / 180f).roundToInt().coerceIn(1, 16)
        } else 1
        val out = IntArray(graded.size)
        for (y in 0 until height) {
            for (x in 0 until width) {
                val i = y * width + x
                val center = graded[i]
                var r = channel(center, 16)
                var g = channel(center, 8)
                var b = channel(center, 0)
                // متوسط أربعة جيران ملوّنين: تمويه بالمزج وحدة بفرق المركز
                val xl = max(0, x - blurStep); val xr = min(width - 1, x + blurStep)
                val yu = max(0, y - blurStep); val yd = min(height - 1, y + blurStep)
                val n1 = graded[y * width + xl]; val n2 = graded[y * width + xr]
                val n3 = graded[yu * width + x]; val n4 = graded[yd * width + x]
                val avgR = (channel(n1, 16) + channel(n2, 16) +
                    channel(n3, 16) + channel(n4, 16)) / 4f
                val avgG = (channel(n1, 8) + channel(n2, 8) +
                    channel(n3, 8) + channel(n4, 8)) / 4f
                val avgB = (channel(n1, 0) + channel(n2, 0) +
                    channel(n3, 0) + channel(n4, 0)) / 4f
                if (eff.blur > 0.001f) {
                    val mix = eff.blur * 0.85f
                    r += (avgR - r) * mix
                    g += (avgG - g) * mix
                    b += (avgB - b) * mix
                }
                if (eff.sharpness > 0.001f) {
                    val k = eff.sharpness * 1.6f
                    r += (r - avgR) * k
                    g += (g - avgG) * k
                    b += (b - avgB) * k
                }
                out[i] = pack(center and 0xFF000000.toInt(), r, g, b)
            }
        }
        return out
    }

    /**
     * كتابة جدول .cube لكل إعدادات مميزة في [dir] (المكررات تتشارك
     * ملفاً). يعيد مساراً أو null لكل عنصر في [effectives] بالترتيب:
     * null = هوية لونية أو فشل كتابة هذا الجدول وحده فيسقط مقطعه
     * لتقريب eq/hue — كان فشل جدول واحد (قرص ممتلئ منتصف الكتابة)
     * يُسقط جداول كل المقاطع للتقريب رغم نجاح كتابتها. أسماء
     * الملفات بفهرس أول ظهور فلا تصادم داخل المجلد، و[shouldContinue]
     * يوقف الكتابة عند إلغاء التصدير بدل توليد جداول كثيرة عبثاً.
     */
    fun writeLuts(
        effectives: List<Effective>,
        dir: File,
        shouldContinue: () -> Boolean = { true }
    ): List<String?> {
        val bySignature = mutableMapOf<String, String?>()
        return effectives.map { eff ->
            if (eff.isColorIdentity) {
                null
            } else {
                val signature = eff.colorSignature()
                if (signature in bySignature) {
                    bySignature[signature]
                } else {
                    val path = try {
                        if (!shouldContinue()) {
                            null
                        } else {
                            dir.mkdirs()
                            val file = File(dir, "lut_${bySignature.size}.cube")
                            file.writeText(cubeText(eff))
                            if (file.isFile && file.length() > 0L) {
                                file.absolutePath
                            } else null
                        }
                    } catch (e: Exception) {
                        null
                    }
                    bySignature[signature] = path
                    path
                }
            }
        }
    }
    // ---- مكتبة «مظهري» الشخصية (4.2) ----

    /** مظهر محفوظ: إعدادات لون كاملة (فلتر+قوة+تعديلات+حدة/تمويه). */
    data class SavedLook(val name: String, val grade: ColorGrade)

    const val MAX_SAVED_LOOKS = 36

    /** بصمة إعدادات لمنع حفظ المظهر نفسه مرتين. */
    fun gradeSignature(grade: ColorGrade): String {
        fun f(v: Float) = String.format(
            Locale.US, "%.3f",
            // -0.000 كانت هوية مختلفة لنفس القيمة الصفرية (6.6)
            if (v.isFinite() && abs(v) >= 0.0005f) v else 0f
        )
        return listOf(
            grade.presetId, f(grade.presetStrength), f(grade.brightness),
            f(grade.contrast), f(grade.saturation), f(grade.temperature),
            f(grade.tint), f(grade.shadows), f(grade.highlights),
            f(grade.fade), f(grade.hueDeg), f(grade.sharpness),
            f(grade.blur)
        ).joinToString("|")
    }

    /**
     * بصمة الأثر الفعلي (4.8): إعدادات مختلفة الشكل بنفس النتيجة
     * (قوة «طبيعي» أياً كانت، أو فلتر بقوة صفر) كانت تُحفظ مظهرين
     * مكررين فعلاً لأن بصمة الإعدادات تختلف — منع التكرار والمطابقة
     * بهذه، وبصمة الإعدادات تبقى هوية الحذف والتخزين.
     */
    fun effectiveSignature(grade: ColorGrade): String =
        effective(grade).signature()

    /** اسم مظهر صالح: مقصوص، بلا فواصل تخزين، حتى 40 حرفاً. */
    fun cleanLookName(raw: String): String = raw
        .replace('|', ' ').replace('\n', ' ').replace('\r', ' ')
        .trim().take(40).trim()

    /**
     * إعادة تسمية مظهر (4.8): يعيد القائمة الجديدة أو null إن
     * الاسم فارغاً أو مستعملاً لمظهر آخر (بمقارنة بحث متسامحة
     * فلا «غروبي» و«غروبى» مظهرين يلتبسان) أو المظهر غير موجود.
     * الهوية بالاسم+بصمة الإعدادات كما الحذف.
     */
    fun renameLook(
        looks: List<SavedLook>, target: SavedLook, rawName: String
    ): List<SavedLook>? {
        val name = cleanLookName(rawName)
        if (name.isEmpty()) return null
        val index = looks.indexOfFirst {
            it.name == target.name &&
                gradeSignature(it.grade) == gradeSignature(target.grade)
        }
        if (index < 0) return null
        if (name == looks[index].name) return looks
        val taken = looks.withIndex().any { (i, look) ->
            i != index &&
                GeneratedAudio.normalizeArabic(look.name) ==
                GeneratedAudio.normalizeArabic(name)
        }
        if (taken) return null
        return looks.mapIndexed { i, look ->
            if (i == index) look.copy(name = name) else look
        }
    }

    /** أول اسم «مظهري N» غير مستعمل. */
    fun nextLookName(existing: Collection<String>): String {
        var n = 1
        while ("مظهري $n" in existing) n++
        return "مظهري $n"
    }

    /** سطر تخزين واحد لكل مظهر (الاسم بلا فواصل السطر). */
    fun encodeLook(look: SavedLook): String =
        look.name.replace('|', ' ').replace('\n', ' ') + "|" +
            gradeSignature(look.grade)

    /**
     * فك سطر محفوظ بتسامح: سطر تالف/ناقص = null يُتخطى، وقيم
     * خارج الحدود تُقصّ، وفلتر غير معروف (من إصدار أحدث) يصير
     * «طبيعي» وتبقى التعديلات — لا انهيار ولا مظهر زائف.
     */
    fun decodeLook(line: String): SavedLook? {
        val parts = line.split("|")
        if (parts.size != 14) return null
        val name = parts[0].trim()
        if (name.isEmpty()) return null
        val nums = parts.drop(2).map { it.toFloatOrNull() ?: return null }
        fun c(v: Float, lo: Float, hi: Float) =
            if (v.isFinite()) v.coerceIn(lo, hi) else 0f
        // خريطة المعرفات لا مسح الكتالوج لكل سطر محفوظ (6.6)
        val presetId = parts[1].takeIf { id ->
            presetById(id).id == id
        } ?: "none"
        return SavedLook(
            name,
            ColorGrade(
                presetId = presetId,
                presetStrength = c(nums[0], 0f, 1f),
                brightness = c(nums[1], -1f, 1f),
                contrast = c(nums[2], -1f, 1f),
                saturation = c(nums[3], -1f, 1f),
                temperature = c(nums[4], -1f, 1f),
                tint = c(nums[5], -1f, 1f),
                shadows = c(nums[6], -1f, 1f),
                highlights = c(nums[7], -1f, 1f),
                fade = c(nums[8], 0f, 1f),
                hueDeg = c(nums[9], -60f, 60f),
                sharpness = c(nums[10], 0f, 1f),
                blur = c(nums[11], 0f, 1f)
            )
        )
    }

}

/** عمليات تطبيق/نسخ إعدادات اللون النقية (تحترم القفل). */
object ColorOps {

    /** نسخة مستقلة من إعدادات مقطع (أو افتراضية إن لا إعدادات). */
    fun gradeOf(clip: VideoClip): ColorGrade = clip.color?.copy() ?: ColorGrade()

    /**
     * تطبيق [grade] على مقاطع [targetIds] غير المقفلة. يعيد عدد
     * المقاطع التي تغيّرت فعلاً (المقفلة تُتخطى ولا تُعدّ).
     */
    fun applyTo(
        project: StudioProject, grade: ColorGrade, targetIds: Collection<String>
    ): Int {
        var changed = 0
        val targets = targetIds.toSet()
        project.clips.forEach { clip ->
            // مقطع عليه الإعدادات نفسها أصلاً (أو بلا لون والإعدادات
            // افتراضية) لا يتغير فعلاً: كان يُعدّ «طُبّق عليه» زوراً
            // في رسالة اللصق/إعادة التعيين/التطبيق على الكل
            if (clip.id in targets && !clip.locked &&
                (clip.color ?: ColorGrade()) != grade
            ) {
                clip.color = grade.copy()
                changed++
            }
        }
        if (changed > 0) project.normalize()
        return changed
    }

    /** تطبيق إعدادات المقطع المصدر على كل المقاطع غير المقفلة. */
    fun applyToAll(project: StudioProject, sourceClipId: String): Int {
        val source = project.clipById(sourceClipId) ?: return 0
        return applyTo(project, gradeOf(source), project.clips.map { it.id })
    }

    /** تصفير إعدادات مقاطع غير مقفلة (طبيعي بلا تعديلات). */
    fun reset(project: StudioProject, targetIds: Collection<String>): Int =
        applyTo(project, ColorGrade(), targetIds)
}
