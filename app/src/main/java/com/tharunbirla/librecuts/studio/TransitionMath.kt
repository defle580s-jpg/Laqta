package com.tharunbirla.librecuts.studio

import kotlin.math.PI
import kotlin.math.min
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

/**
 * حسابات الانتقالات النقية (1.8) — نفس الصيغ في المعاينة والتصدير.
 *
 * نموذج التداخل (موثّق ومتسق في الساعة والخط الزمني والتصدير):
 * انتقال مدته d بين مقطعين يعني أن المقطع التالي يبدأ قبل نهاية
 * السابق بمقدار d، فيُعرض ذيل السابق ورأس التالي معاً أثناء نافذة
 * الانتقال، ومدة المشروع الرئيسية = مجموع مدد المقاطع − مجموع
 * مدد الانتقالات الفعّالة. لا انتقال افتراضياً (null).
 *
 * المدة المطلوبة 0.1–2ث، والفعّالة مقصوصة أيضاً على مدتي
 * المقطعين وعلى ألا تتداخل نافذتا انتقالين متجاورين على مقطع
 * أوسط (d السابق + d الحالي ≤ مدة الأوسط)، وبأولوية للانتقال
 * الأسبق عند القص. فعّالة أصغر من إطار 30fps تُعامل كلا انتقال
 * حتى لا يولّد التصدير قطعة بلا إطارات.
 *
 * منحنى التقدم (4.1) يختاره المستخدم لكل حدّ: ناعم smoothstep
 * افتراضياً (سلوك ما قبل 4.1 حرفياً) أو خطي أو بداية/نهاية
 * بطيئة أو ارتداد خفيف يتجاوز الموضع ثم يستقر — نفس الصيغة
 * في المعاينة وتعبيرات FFmpeg، والشفافية مقصوصة 0..1 في
 * الطرفين (تشبّع geq يقابل القص). وتلاشي الصوت
 * المتقاطع بكسبي cos/sin (يقابلان afade curve=qsin في التصدير:
 * qsin في FFmpeg هي sin نفسها لا مربعها، بفحص RMS على عينة).
 */
object TransitionMath {

    const val MIN_DURATION_MS = 100L
    const val MAX_DURATION_MS = 2000L
    /** أصغر مدة فعّالة: إطار واحد عند 30fps تقريباً. */
    const val MIN_EFFECTIVE_MS = 34L

    data class TypeDef(
        val id: String, val name: String,
        val category: String, val hint: String
    ) {
        // نص البحث مطبّع مرة واحدة (5.3): كان كل حرف بحث
        // يعيد تطبيع الاسم والتصنيف والوصف لكل الأنواع
        val searchText: String by lazy {
            normalizeSearch("$name $category $hint")
        }
    }

    /** تصنيفات مكتبة الانتقالات (3.5) بترتيب العرض. */
    val CATEGORIES: List<String> = listOf(
        "أساسية", "انزلاق ودفع", "تكبير ودوران",
        "أشكال ومسح", "حركة", "انتقالات xfade"
    )

    /**
     * الأنواع بأسماء وصفية صادقة (بلا تسميات مضللة): 118 نوعاً
     * متميزاً فعلاً — كل نوع وضع طبقة مختلف عند منتصف التقدم
     * (يفرضه اختبار وحدة) وبنفس الصيغة معاينةً وتصديراً.
     */
    val TYPES: List<TypeDef> = listOf(
        // ---- أساسية ----
        TypeDef("fade", "تلاشي متقاطع", "أساسية", "يذوب المشهدان أحدهما في الآخر"),
        TypeDef("fadeblack", "تلاشي للأسود", "أساسية", "يخبو للأسود ثم يظهر الجديد"),
        TypeDef("fadewhite", "تلاشي للأبيض", "أساسية", "يخبو للأبيض ثم يظهر الجديد"),
        TypeDef("fade_gray", "تلاشي للرمادي", "أساسية", "يخبو للرمادي ثم يظهر الجديد"),
        TypeDef("blur", "تمويه", "أساسية", "يتموّه القديم وينقشع الجديد"),
        TypeDef("rise_fade", "صعود ناعم بتلاشٍ", "أساسية", "يصعد الجديد قليلاً وهو يظهر"),
        TypeDef("drop_fade", "هبوط ناعم بتلاشٍ", "أساسية", "يهبط الجديد قليلاً وهو يظهر"),
        TypeDef("dolly_through", "عبور مكبّر", "أساسية", "يكبر القديم عابراً ويظهر الجديد خلفه"),
        TypeDef("pixelate", "تكسير البكسلات", "أساسية", "يتحلل القديم لمربعات كبيرة وينقشع الجديد"),
        TypeDef("fade_amber", "تلاشي للكهرماني", "أساسية", "يخبو للون كهرماني دافئ ثم يظهر الجديد"),
        TypeDef("rise_diag_fade", "صعود قطري بتلاشٍ", "أساسية", "يصعد الجديد قطرياً قليلاً وهو يظهر"),
        TypeDef("fade_teal", "تلاشي للفيروزي", "أساسية", "يخبو للون فيروزي ثم يظهر الجديد"),
        TypeDef("drift_fade", "انجراف بتلاشٍ", "أساسية", "ينجرف الجديد من اليمين مكبّراً قليلاً وهو يظهر"),
        TypeDef("cross_drift", "عبور متقابل", "أساسية", "يصعد القديم مكبّراً ويخبو ويهبط الجديد لمكانه"),
        TypeDef("fade_crimson", "تلاشي للقرمزي", "أساسية", "يخبو للون قرمزي ثم يظهر الجديد"),
        TypeDef("tilt_settle_fade", "ميلان يستقر بتلاشٍ", "أساسية", "يميل الجديد قليلاً ويستقيم وهو يظهر"),
        TypeDef("cross_zoom", "عبور تكبير متقاطع", "أساسية", "يكبر القديم ويخبو ويكبر الجديد لمكانه"),
        // ---- انزلاق ودفع ----
        TypeDef("slide_left", "انزلاق لليسار", "انزلاق ودفع", "يدخل الجديد من اليمين"),
        TypeDef("slide_right", "انزلاق لليمين", "انزلاق ودفع", "يدخل الجديد من اليسار"),
        TypeDef("slide_up", "انزلاق لأعلى", "انزلاق ودفع", "يدخل الجديد من الأسفل"),
        TypeDef("slide_down", "انزلاق لأسفل", "انزلاق ودفع", "يدخل الجديد من الأعلى"),
        TypeDef("slide_diag_tr", "انزلاق قطري من أعلى اليمين", "انزلاق ودفع", "يدخل الجديد قطرياً من الزاوية"),
        TypeDef("slide_diag_tl", "انزلاق قطري من أعلى اليسار", "انزلاق ودفع", "يدخل الجديد قطرياً من الزاوية"),
        TypeDef("slide_diag_br", "انزلاق قطري من أسفل اليمين", "انزلاق ودفع", "يدخل الجديد قطرياً من الزاوية"),
        TypeDef("slide_diag_bl", "انزلاق قطري من أسفل اليسار", "انزلاق ودفع", "يدخل الجديد قطرياً من الزاوية"),
        TypeDef("push_left", "دفع لليسار", "انزلاق ودفع", "يدفع الجديد القديم لليسار"),
        TypeDef("push_right", "دفع لليمين", "انزلاق ودفع", "يدفع الجديد القديم لليمين"),
        TypeDef("push_up", "دفع لأعلى", "انزلاق ودفع", "يدفع الجديد القديم لأعلى"),
        TypeDef("push_down", "دفع لأسفل", "انزلاق ودفع", "يدفع الجديد القديم لأسفل"),
        TypeDef("push_diag_ul", "دفع قطري لأعلى اليسار", "انزلاق ودفع", "يتحرك المشهدان قطرياً معاً"),
        TypeDef("push_diag_ur", "دفع قطري لأعلى اليمين", "انزلاق ودفع", "يتحرك المشهدان قطرياً معاً"),
        TypeDef("push_diag_dl", "دفع قطري لأسفل اليسار", "انزلاق ودفع", "يتحرك المشهدان قطرياً معاً"),
        TypeDef("push_diag_dr", "دفع قطري لأسفل اليمين", "انزلاق ودفع", "يتحرك المشهدان قطرياً معاً"),
        TypeDef("push_shrink", "دفع مع تصغير", "انزلاق ودفع", "يدفع الجديد القديم مصغّراً لليسار"),
        TypeDef("slide_fade_left", "انزلاق ناعم لليسار", "انزلاق ودفع", "يدخل الجديد من اليمين وهو يظهر تدريجياً"),
        TypeDef("push_up_shrink", "دفع لأعلى مع تصغير", "انزلاق ودفع", "يدفع الجديد القديم مصغّراً لأعلى"),
        TypeDef("slide_shrink_in", "انزلاق مصغّر وارد", "انزلاق ودفع", "ينزلق الجديد من اليمين مصغّراً ثم يكبر لمكانه"),
        TypeDef("slide_fade_up", "انزلاق ناعم لأعلى", "انزلاق ودفع", "يصعد الجديد من الأسفل وهو يظهر تدريجياً"),
        TypeDef("push_right_shrink", "دفع لليمين مع تصغير", "انزلاق ودفع", "يدفع الجديد القديم مصغّراً لليمين"),
        TypeDef("push_down_shrink", "دفع لأسفل مع تصغير", "انزلاق ودفع", "يدفع الجديد القديم مصغّراً لأسفل"),
        TypeDef("slide_fade_right", "انزلاق ناعم لليمين", "انزلاق ودفع", "يدخل الجديد من اليسار وهو يظهر تدريجياً"),
        TypeDef("slide_fade_down", "انزلاق ناعم لأسفل", "انزلاق ودفع", "يهبط الجديد من الأعلى وهو يظهر تدريجياً"),
        TypeDef("slide_tilt_in", "انزلاق مائل وارد", "انزلاق ودفع", "ينزلق الجديد من اليمين مائلاً ثم يستقيم"),
        // ---- تكبير ودوران ----
        TypeDef("zoom_in", "تكبير وارد", "تكبير ودوران", "يكبر الجديد من الوسط وهو يظهر"),
        TypeDef("zoom_out", "تصغير وارد", "تكبير ودوران", "يصغر الجديد إلى مكانه وهو يظهر"),
        TypeDef("zoom_bottom", "تكبير من الأسفل", "تكبير ودوران", "يكبر الجديد صاعداً من الأسفل"),
        TypeDef("zoom_top", "تكبير من الأعلى", "تكبير ودوران", "يكبر الجديد هابطاً من الأعلى"),
        TypeDef("zoom_rotate_in", "تكبير مع دوران", "تكبير ودوران", "يكبر الجديد ويدور حتى يستقر"),
        TypeDef("zoom_rotate_out", "تصغير مع دوران", "تكبير ودوران", "يصغر الجديد ويدور حتى يستقر"),
        TypeDef("rotate", "دوران خفيف", "تكبير ودوران", "يدور الجديد قليلاً وهو يظهر"),
        TypeDef("shrink_out", "انكماش الصادرة", "تكبير ودوران", "ينكمش القديم ويخبو فوق الجديد"),
        TypeDef("expand_out", "توسّع الصادرة بتلاشٍ", "تكبير ودوران", "يتوسع القديم ويخبو فوق الجديد"),
        TypeDef("spin_in", "دوران كامل وارد", "تكبير ودوران", "يدور الجديد دورة كاملة وهو يكبر"),
        TypeDef("zoom_corner_br", "تكبير من أسفل اليمين", "تكبير ودوران", "يكبر الجديد من الزاوية السفلية"),
        TypeDef("squeeze_h", "انضغاط أفقي وارد", "تكبير ودوران", "يتمدد الجديد أفقياً من خط وسطي"),
        TypeDef("squeeze_v", "انضغاط عمودي وارد", "تكبير ودوران", "يتمدد الجديد عمودياً من خط وسطي"),
        TypeDef("zoom_corner_tl", "تكبير من أعلى اليسار", "تكبير ودوران", "يكبر الجديد من الزاوية العلوية"),
        TypeDef("spin_out", "دوران الصادرة", "تكبير ودوران", "يدور القديم مصغّراً ويخبو فوق الجديد"),
        TypeDef("elastic_zoom", "تكبير مرن", "تكبير ودوران", "يكبر الجديد متجاوزاً حجمه ثم يستقر"),
        TypeDef("zoom_corner_tr", "تكبير من أعلى اليمين", "تكبير ودوران", "يكبر الجديد من الزاوية العلوية"),
        TypeDef("zoom_corner_bl", "تكبير من أسفل اليسار", "تكبير ودوران", "يكبر الجديد من الزاوية السفلية"),
        TypeDef("zoom_left", "تكبير من اليسار", "تكبير ودوران", "يكبر الجديد قادماً من اليسار"),
        TypeDef("zoom_right", "تكبير من اليمين", "تكبير ودوران", "يكبر الجديد قادماً من اليمين"),
        TypeDef("zoom_tilt", "تكبير مائل", "تكبير ودوران", "يكبر الجديد مائلاً من اليسار حتى يستقيم"),
        TypeDef("shrink_spin_out", "انكماش دوّار للصادرة", "تكبير ودوران", "ينكمش القديم دائراً ويخبو فوق الجديد"),
        TypeDef("stretch_in", "تمدد وارد", "تكبير ودوران", "يتمدد الجديد أفقياً وينضغط عمودياً ثم يستقر"),
        TypeDef("twist_squeeze_in", "انضغاط ملتوي وارد", "تكبير ودوران", "يتمدد الجديد ملتوياً من خط وسطي ثم يستقر"),
        TypeDef("expand_spin_out", "توسّع دوّار للصادرة", "تكبير ودوران", "يتوسع القديم دائراً ويخبو فوق الجديد"),
        TypeDef("counter_rotate", "دوران متقابل", "تكبير ودوران", "يدور المشهدان باتجاهين متعاكسين ويتبادلان"),
        // ---- أشكال ومسح ----
        TypeDef("wipe_left", "مسح لليسار", "أشكال ومسح", "ينكشف الجديد من اليمين لليسار"),
        TypeDef("wipe_right", "مسح لليمين", "أشكال ومسح", "ينكشف الجديد من اليسار لليمين"),
        TypeDef("wipe_up", "مسح لأعلى", "أشكال ومسح", "ينكشف الجديد من الأسفل لأعلى"),
        TypeDef("wipe_down", "مسح لأسفل", "أشكال ومسح", "ينكشف الجديد من الأعلى لأسفل"),
        TypeDef("diag_wipe", "مسح قطري", "أشكال ومسح", "ينكشف الجديد بخط قطري"),
        TypeDef("curtain_h", "ستارة أفقية من الوسط", "أشكال ومسح", "ينفتح الجديد أفقياً من الوسط"),
        TypeDef("curtain_v", "ستارة عمودية من الوسط", "أشكال ومسح", "ينفتح الجديد عمودياً من الوسط"),
        TypeDef("box_open", "فتحة مستطيلة من الوسط", "أشكال ومسح", "يتوسع مستطيل الجديد من الوسط"),
        TypeDef("circle", "فتحة دائرية", "أشكال ومسح", "تتوسع دائرة الجديد من الوسط"),
        TypeDef("ellipse", "فتحة بيضاوية", "أشكال ومسح", "يتوسع بيضاوي الجديد من الوسط"),
        TypeDef("diamond", "فتحة معيّنة", "أشكال ومسح", "يتوسع معيّن الجديد من الوسط"),
        TypeDef("circle_tl", "فتحة دائرية من أعلى اليسار", "أشكال ومسح", "تتوسع الدائرة من الزاوية"),
        TypeDef("circle_br", "فتحة دائرية من أسفل اليمين", "أشكال ومسح", "تتوسع الدائرة من الزاوية"),
        TypeDef("circle_tr", "فتحة دائرية من أعلى اليمين", "أشكال ومسح", "تتوسع الدائرة من الزاوية"),
        TypeDef("circle_bl", "فتحة دائرية من أسفل اليسار", "أشكال ومسح", "تتوسع الدائرة من الزاوية"),
        TypeDef("triangle", "فتحة مثلثة", "أشكال ومسح", "يتوسع مثلث الجديد من الأسفل"),
        TypeDef("hexagon", "فتحة سداسية", "أشكال ومسح", "يتوسع سداسي الجديد من الوسط"),
        TypeDef("diag_wipe_rev", "مسح قطري معاكس", "أشكال ومسح", "ينكشف الجديد قطرياً من أعلى اليمين"),
        TypeDef("pentagon", "فتحة خماسية", "أشكال ومسح", "يتوسع خماسي الجديد من الوسط"),
        TypeDef("diag_curtain", "ستارة قطرية", "أشكال ومسح", "ينفتح الجديد بشريط قطري من الوسط"),
        TypeDef("circle_bottom", "فتحة دائرية من الأسفل", "أشكال ومسح", "تتوسع الدائرة من منتصف الأسفل"),
        TypeDef("octagon", "فتحة ثمانية", "أشكال ومسح", "يتوسع ثماني الجديد من الوسط"),
        TypeDef("circle_top", "فتحة دائرية من الأعلى", "أشكال ومسح", "تتوسع الدائرة من منتصف الأعلى"),
        TypeDef("diag_curtain_rev", "ستارة قطرية معاكسة", "أشكال ومسح", "ينفتح الجديد بشريط قطري معاكس من الوسط"),
        TypeDef("circle_left", "فتحة دائرية من اليسار", "أشكال ومسح", "تتوسع الدائرة من منتصف اليسار"),
        TypeDef("circle_right", "فتحة دائرية من اليمين", "أشكال ومسح", "تتوسع الدائرة من منتصف اليمين"),
        TypeDef("triangle_down", "فتحة مثلثة مقلوبة", "أشكال ومسح", "يتوسع مثلث الجديد مقلوباً من الأعلى"),
        // ---- حركة ----
        TypeDef("bounce_up", "ارتداد صاعد", "حركة", "يصعد الجديد ويرتد حتى يستقر"),
        TypeDef("bounce_side", "ارتداد من اليمين", "حركة", "يدخل الجديد من اليمين ويرتد"),
        TypeDef("sway", "تأرجح خفيف", "حركة", "يتأرجح الجديد قليلاً وهو يظهر"),
        TypeDef("shake_in", "اهتزاز وارد خفيف", "حركة", "يهتز الجديد أفقياً وهو يظهر"),
        TypeDef("slide_zoom", "انزلاق مع تكبير", "حركة", "ينزلق الجديد مكبّراً ثم يستقر"),
        TypeDef("pulse_zoom", "نبض تكبير", "حركة", "ينبض حجم الجديد وهو يظهر"),
        TypeDef("bounce_down", "ارتداد هابط", "حركة", "يهبط الجديد ويرتد حتى يستقر"),
        TypeDef("bounce_left", "ارتداد من اليسار", "حركة", "يدخل الجديد من اليسار ويرتد"),
        TypeDef("arc_in", "قوس وارد", "حركة", "يدخل الجديد بقوس صاعد وهو يظهر"),
        TypeDef("flip_h", "قلب أفقي", "حركة", "ينقلب المشهد أفقياً للجديد"),
        TypeDef("flip_v", "قلب عمودي", "حركة", "ينقلب المشهد عمودياً للجديد"),
        TypeDef("roll_in", "تدحرج وارد", "حركة", "يتدحرج الجديد من اليمين حتى يستقر"),
        TypeDef("spiral_in", "حلزوني وارد", "حركة", "يدور الجديد حلزونياً وهو يكبر"),
        TypeDef("roll_left", "تدحرج من اليسار", "حركة", "يتدحرج الجديد من اليسار حتى يستقر"),
        TypeDef("shake_v", "اهتزاز عمودي وارد", "حركة", "يهتز الجديد عمودياً وهو يظهر"),
        TypeDef("zigzag_in", "متعرج وارد", "حركة", "يدخل الجديد متعرجاً من اليمين وهو يظهر"),
        TypeDef("pendulum_in", "بندول وارد", "حركة", "يتأرجح الجديد كبندول قادماً من اليمين"),
        TypeDef("orbit_in", "مدار وارد", "حركة", "يدور الجديد حول الوسط وهو يكبر ويظهر"),
        TypeDef("wave_in", "موجة واردة", "حركة", "يدخل الجديد متموّجاً من اليسار مكبّراً قليلاً"),
        TypeDef("wave_down_in", "موجة هابطة واردة", "حركة", "يهبط الجديد متموّجاً من الأعلى مكبّراً قليلاً"),
        TypeDef("zigzag_down", "متعرج هابط", "حركة", "يهبط الجديد متعرجاً من الأعلى وهو يظهر"),
        TypeDef("shake_circle", "اهتزاز دائري وارد", "حركة", "يهتز الجديد دائرياً وهو يظهر"),
        // ---- انتقالات xfade (7.2 مرحلة إثبات): التصدير FFmpeg
        // xfade الحقيقي، والمعاينة تقريبية معلنة في اللوحة ----
        TypeDef("xf_fade", "xfade تلاشي", "انتقالات xfade", "تلاشي متقاطع بمحرك xfade في التصدير"),
        TypeDef("xf_dissolve", "xfade ذوبان", "انتقالات xfade", "ذوبان بكسلات بمحرك xfade في التصدير"),
        TypeDef("xf_wipeleft", "xfade مسح لليسار", "انتقالات xfade", "مسح لليسار بمحرك xfade في التصدير"),
        TypeDef("xf_slideright", "xfade انزلاق لليمين", "انتقالات xfade", "انزلاق لليمين بمحرك xfade في التصدير"),
        TypeDef("xf_circleopen", "xfade فتح دائري", "انتقالات xfade", "فتحة دائرية بمحرك xfade في التصدير"),
        TypeDef("xf_radial", "xfade شعاعي", "انتقالات xfade", "مسح شعاعي بمحرك xfade في التصدير"),
        TypeDef("xf_smoothleft", "xfade ناعم لليسار", "انتقالات xfade", "انزلاق ناعم لليسار بمحرك xfade في التصدير"),
        TypeDef("xf_pixelize", "xfade تكسير", "انتقالات xfade", "تكسير بكسلات بمحرك xfade في التصدير"),
        TypeDef("xf_diagtl", "xfade قطري", "انتقالات xfade", "مسح قطري بمحرك xfade في التصدير"),
        TypeDef("xf_hblur", "xfade تمويه أفقي", "انتقالات xfade", "تمويه أفقي بمحرك xfade في التصدير")
    )

    /** أسماء xfade في FFmpeg لأنواع 7.2 (المعرّف الداخلي ← اسم الفلتر). */
    val XFADE_NAMES: Map<String, String> = mapOf(
        "xf_fade" to "fade", "xf_dissolve" to "dissolve",
        "xf_wipeleft" to "wipeleft", "xf_slideright" to "slideright",
        "xf_circleopen" to "circleopen", "xf_radial" to "radial",
        "xf_smoothleft" to "smoothleft", "xf_pixelize" to "pixelize",
        "xf_diagtl" to "diagtl", "xf_hblur" to "hblur"
    )

    /** عدّ كل تصنيف مرة واحدة للوحات (5.3). */
    val CATEGORY_COUNTS: Map<String, Int> by lazy {
        CATEGORIES.associateWith { cat ->
            TYPES.count { it.category == cat }
        }
    }

    /**
     * تطبيع بحث عربي (4.1): «ستاره» كانت لا تجد «ستارة» و«انزلاق»
     * بهمزة/تشكيل يفشل — توحيد ة/ه وى/ي والهمزات وحذف التشكيل
     * والتطويل في الطرفين قبل المطابقة.
     */
    fun normalizeSearch(text: String): String {
        val sb = StringBuilder(text.length)
        for (c in text.trim().lowercase()) {
            when {
                c in '\u064B'..'\u0652' || c == '\u0640' -> Unit
                c == 'ة' -> sb.append('ه')
                c == 'ى' -> sb.append('ي')
                c == 'أ' || c == 'إ' || c == 'آ' -> sb.append('ا')
                c == 'ؤ' -> sb.append('و')
                c == 'ئ' -> sb.append('ي')
                else -> sb.append(c)
            }
        }
        return sb.toString()
    }

    /**
     * بحث بالاسم/التصنيف/الوصف + تصنيف مختار (null = الكل).
     * متعدد الكلمات (5.3): كل كلمة يجب أن توجد، ف«دوران
     * صادرة» يجد «دوران الصادرة» — والنص مطبّع مسبقاً
     * في TypeDef.searchText فلا عمل لكل حرف إلا المطابقة.
     */
    fun filter(category: String?, query: String): List<TypeDef> {
        val words = normalizeSearch(query).split(' ')
            .filter { it.isNotEmpty() }
        return TYPES.filter { t ->
            (category == null || t.category == category) &&
                words.all { it in t.searchText }
        }
    }

    /** منحنى سرعة انتقال (4.1) بوصف صادق لأثره. */
    data class EasingDef(
        val id: String, val name: String, val hint: String
    )

    val EASINGS: List<EasingDef> = listOf(
        EasingDef("smooth", "ناعم", "بطيء عند الطرفين"),
        EasingDef("linear", "خطي", "سرعة ثابتة"),
        EasingDef("ease_in", "بداية بطيئة", "يتسارع نحو النهاية"),
        EasingDef("ease_out", "نهاية بطيئة", "سريع ثم يستقر بهدوء"),
        EasingDef("back", "ارتداد خفيف", "يتجاوز قليلاً ثم يستقر"),
        EasingDef("smoother", "ناعم جداً", "أبطأ عند الطرفين من الناعم"),
        EasingDef("expo_out", "انطلاق سريع", "يقفز فوراً ثم يهدأ طويلاً"),
        EasingDef("expo_in", "تأخر أسي", "يبقى شبه ثابت ثم ينطلق في النهاية"),
        EasingDef("steps", "خطوات", "يتقدم بأربع قفزات ثابتة"),
        EasingDef("quad_inout", "تربيعي متوازن", "يتسارع للنصف ثم يتباطأ تربيعياً"),
        EasingDef("elastic_out", "مرن متذبذب", "يتجاوز الموضع ويتذبذب حوله حتى يستقر"),
        EasingDef("sine_inout", "جيبي متوازن", "تسارع وتباطؤ جيبيان متناظران"),
        EasingDef("bounce_out", "ارتداد أرضي", "يصل سريعاً ثم يرتد ككرة حتى يستقر")
    )

    // خرائط معرفات (6.5): windowAt وease يُستدعيان مع
    // كل إطار معاينة فكانا يمسحان 118 نوعاً و13 منحنى خطياً
    private val easingByIdMap: Map<String, EasingDef> by lazy {
        EASINGS.associateBy { it.id }
    }

    fun easingById(id: String?): EasingDef =
        easingByIdMap[id] ?: EASINGS[0]

    /**
     * تقدم مُسهَّل عند [u] خطي 0..1 — نفس الصيغة حرفياً في
     * تعبير FFmpeg بالتصدير. back وحده يتجاوز 1 (حتى ~1.1)
     * قبل الاستقرار عند 1، والباقي داخل 0..1 دائماً.
     */
    fun ease(easing: String?, u: Double): Double {
        val x = u.coerceIn(0.0, 1.0)
        return when (easingById(easing).id) {
            "linear" -> x
            "ease_in" -> x * x * x
            "ease_out" -> 1.0 - (1.0 - x) * (1.0 - x) * (1.0 - x)
            "back" -> easeOutBack(x)
            // smootherstep: مشتق صفري حتى الدرجة الثانية
            "smoother" -> x * x * x * (x * (x * 6.0 - 15.0) + 10.0)
            // أسي مطبّع ليصل 1 تماماً عند النهاية
            "expo_out" -> (1.0 - 2.0.pow(-10.0 * x)) / 0.9990234375
            // تأخر أسي مطبّع: 0 عند البداية و1 عند النهاية
            "expo_in" -> (2.0.pow(10.0 * x - 10.0) -
                0.0009765625) / 0.9990234375
            // أربع قفزات ثابتة، والنهاية 1 تماماً
            "steps" -> if (x >= 1.0) 1.0
                else kotlin.math.floor(x * 4.0) / 4.0
            // تربيعي داخل/خارج: أسرع من الناعم عند الربعين
            "quad_inout" -> if (x < 0.5) 2.0 * x * x
                else 1.0 - 2.0 * (1.0 - x) * (1.0 - x)
            // مرن: 0 عند البداية تماماً ويتذبذب حول 1
            // متناقصاً، والنهاية 1 تماماً
            "elastic_out" -> if (x >= 1.0) 1.0 else
                1.0 + 2.0.pow(-10.0 * x) *
                    sin((x * 10.0 - 0.75) * 2.09439510239)
            // جيبي متناظر: أسرع من الناعم عند المنتصف
            "sine_inout" -> (1.0 - cos(PI * x)) / 2.0
            // ارتداد كرة كلاسيكي بنفس ثوابت تعبير التصدير:
            // يبلغ 1 عند ~0.364 ثم يرتد متناقصاً حتى يستقر
            "bounce_out" -> if (x >= 1.0) 1.0 else when {
                x < 0.36363636 -> 7.5625 * x * x
                x < 0.72727273 -> 7.5625 *
                    (x - 0.54545455) * (x - 0.54545455) + 0.75
                x < 0.90909091 -> 7.5625 *
                    (x - 0.81818182) * (x - 0.81818182) + 0.9375
                else -> 7.5625 *
                    (x - 0.95454545) * (x - 0.95454545) + 0.984375
            }
            else -> smoothstep(x)
        }
    }

    private val typeByIdMap: Map<String, TypeDef> by lazy {
        TYPES.associateBy { it.id }
    }

    fun typeById(id: String?): TypeDef =
        typeByIdMap[id] ?: TYPES[0]

    fun isKnownType(id: String?): Boolean =
        id != null && id in typeByIdMap

    /** تقدم ناعم smoothstep: 0 عند 0 و1 عند 1 بميل صفري عند الطرفين. */
    fun smoothstep(u: Double): Double {
        val x = u.coerceIn(0.0, 1.0)
        return x * x * (3.0 - 2.0 * x)
    }

    /**
     * مدد الانتقالات الفعّالة لكل حدّ (حجمها clips.size-1).
     * قصّ متسلسل: كل انتقال يُقصّ على ما تبقّى من مقطعه الأيسر
     * بعد انتقاله السابق، وعلى مدة مقطعه الأيمن كاملة.
     */
    fun effectiveDurations(project: StudioProject): LongArray {
        val n = project.clips.size
        if (n < 2) return LongArray(0)
        val result = LongArray(n - 1)
        var prevEffective = 0L
        for (i in 0 until n - 1) {
            val requested = project.clips[i].transitionAfter
                ?.durationMs?.coerceIn(MIN_DURATION_MS, MAX_DURATION_MS) ?: 0L
            if (requested <= 0L) {
                result[i] = 0L
                prevEffective = 0L
                continue
            }
            val leftRoom = project.clips[i].durationMs - prevEffective
            val rightRoom = project.clips[i + 1].durationMs
            val d = validDuration(requested, leftRoom, rightRoom)
            result[i] = d
            prevEffective = d
        }
        return result
    }

    /**
     * أكبر مدة ≤ [requested] و≤ غرفتي الطرفين بحيث لا تبقى قطعة
     * وسطى موجبة أصغر من إطار 30fps في أي طرف (قطعة فيديو كهذه
     * قد تخرج بلا إطارات في التصدير فينزاح كل ما بعدها).
     * القص المتسلسل القديم كان يصلح بقية اليسار ثم يفسدها عند
     * إصلاح بقية اليمين (مقطعان 100 و120 بطلب 2ث: فعّالة 86
     * تترك وسطاً 14ms). المرشحات هي حدود المناطق الصالحة.
     */
    fun validDuration(requested: Long, leftRoom: Long, rightRoom: Long): Long {
        val cap = min(requested, min(leftRoom, rightRoom))
        if (cap < MIN_EFFECTIVE_MS) return 0L
        val candidates = longArrayOf(
            cap,
            leftRoom - MIN_EFFECTIVE_MS,
            rightRoom - MIN_EFFECTIVE_MS,
            leftRoom,
            rightRoom
        )
        return candidates
            .filter { d ->
                d in MIN_EFFECTIVE_MS..cap &&
                    (leftRoom - d == 0L || leftRoom - d >= MIN_EFFECTIVE_MS) &&
                    (rightRoom - d == 0L || rightRoom - d >= MIN_EFFECTIVE_MS)
            }
            .maxOrNull() ?: 0L
    }

    /** مدة فعّالة لحدّ واحد (بعد مقطع [index]). */
    fun effectiveDurationMs(project: StudioProject, index: Int): Long =
        effectiveDurations(project).getOrElse(index) { 0L }

    /**
     * أقصى مدة يمكن طلبها لحدّ [index] الآن دون قصّ فعلي:
     * مقصوصة على المقطعين وعلى الانتقال السابق الفعّال.
     */
    fun maxDurationMs(project: StudioProject, index: Int): Long {
        if (index !in 0 until project.clips.lastIndex) return 0L
        val eff = effectiveDurations(project)
        val prev = if (index > 0) eff[index - 1] else 0L
        val leftRoom = project.clips[index].durationMs - prev
        // نفس حماية بقية الإطار: أقصى معروض في اللوحة كان قد
        // يعطي فعّالة أصغر منه عند بلوغه
        return validDuration(
            MAX_DURATION_MS, leftRoom, project.clips[index + 1].durationMs
        )
    }

    /** بدايات كل المقاطع بمرور واحد (لا O(n²) عند كل نبضة/رسم). */
    fun clipStartsMs(project: StudioProject): LongArray =
        clipStartsMs(project, effectiveDurations(project))

    private fun clipStartsMs(
        project: StudioProject, eff: LongArray
    ): LongArray {
        val starts = LongArray(project.clips.size)
        var acc = 0L
        for (i in project.clips.indices) {
            starts[i] = acc
            acc += project.clips[i].durationMs
            if (i < eff.size) acc -= eff[i]
        }
        return starts
    }

    /** بداية مقطع على الخط الزمني مع خصم تداخلات الانتقالات قبله. */
    fun clipStartMs(project: StudioProject, index: Int): Long =
        clipStartsMs(project).getOrElse(index) { 0L }

    /** مدة المقاطع الرئيسية بعد خصم التداخلات. */
    fun mainDurationMs(project: StudioProject): Long {
        if (project.clips.isEmpty()) return 0L
        val starts = clipStartsMs(project)
        return starts[project.clips.lastIndex] +
            project.clips.last().durationMs
    }

    /** نافذة انتقال نشطة عند زمن ما. */
    data class Window(
        val index: Int,          // حدّ بعد مقطع index
        val startMs: Long,       // بداية النافذة = بداية المقطع التالي
        val durationMs: Long,
        val type: String,
        val audioCrossfade: Boolean,
        val u: Double,           // تقدم خطي 0..1 داخل النافذة
        val easing: String = "smooth" // منحنى السرعة (4.1)
    ) {
        val endMs: Long get() = startMs + durationMs
        /** تقدم مُسهَّل بمنحنى الحدّ. */
        val p: Double get() = ease(easing, u)
    }

    /** نافذة الانتقال عند [timeMs] أو null خارج كل النوافذ. */
    fun windowAt(project: StudioProject, timeMs: Long): Window? {
        // مرور واحد بلا مصفوفتي مدد/بدايات (5.9): تُستدعى
        // مع كل إطار معاينة (16ms) فكانت تخصص مصفوفتين
        // بحجم المقاطع كل مرة. نفس قصّ effectiveDurations
        // المتسلسل ونفس البدايات حرفياً
        var start = 0L
        var prevEffective = 0L
        for (i in 0 until project.clips.size - 1) {
            val clip = project.clips[i]
            val requested = clip.transitionAfter
                ?.durationMs?.coerceIn(
                    MIN_DURATION_MS, MAX_DURATION_MS
                ) ?: 0L
            val d = if (requested <= 0L) 0L else validDuration(
                requested,
                clip.durationMs - prevEffective,
                project.clips[i + 1].durationMs
            )
            val nextStart = start + clip.durationMs - d
            if (d > 0L && timeMs in nextStart until nextStart + d) {
                val tr = clip.transitionAfter ?: return null
                return Window(
                    index = i,
                    startMs = nextStart,
                    durationMs = d,
                    type = typeById(tr.type).id,
                    audioCrossfade = tr.audioCrossfade,
                    u = (timeMs - nextStart).toDouble() / d,
                    easing = easingById(tr.easing).id
                )
            }
            if (timeMs < nextStart) return null
            start = nextStart
            prevEffective = d
        }
        return null
    }

    /**
     * وضع طبقة (واردة أو صادرة) عند تقدم ناعم [p]:
     * إزاحات كسور من عرض/ارتفاع الإطار، وحجم ودوران وشفافية،
     * وقصّ مستطيل/دائري للواردة في المسح والفتحة.
     * نفس الأرقام تولّد تعبيرات FFmpeg في ExportCommand.
     */
    data class LayerPose(
        val alpha: Float = 1f,
        val txFrac: Float = 0f,
        val tyFrac: Float = 0f,
        val scale: Float = 1f,
        /** مضاعف عرض إضافي (انضغاط أفقي 4.1)، 1 = طبيعي. */
        val scaleX: Float = 1f,
        /** مضاعف ارتفاع إضافي (انضغاط عمودي 4.1)، 1 = طبيعي. */
        val scaleY: Float = 1f,
        val rotationDeg: Float = 0f,
        /** قصّ الواردة: (يسار، أعلى، يمين، أسفل) كسور إطار، null بلا قص. */
        val clipFrac: FloatArray? = null,
        /** نصف قطر دائرة الواردة كسراً من نصف قطر الإطار، null بلا دائرة. */
        val circleFrac: Float? = null,
        /** تمويه تقريبي للمعاينة: نصف قطر بكسل نسبي 0..1 من الأقصى. */
        val blurFrac: Float = 0f,
        /** شكل قصّ الواردة: diamond|ellipse|circle_*|diag_wipe. */
        val shapeKind: String? = null,
        /** تقدم الشكل 0..1 (نفس p في قناع geq بالتصدير). */
        val shapeFrac: Float = 0f
    )

    data class Pose(
        val outgoing: LayerPose,
        val incoming: LayerPose,
        /** حجاب أسود/أبيض فوق الطبقتين (تلاشي للأسود/للأبيض). */
        val shadeAlpha: Float = 0f,
        val shadeWhite: Boolean = false,
        val shadeGray: Boolean = false,
        val shadeAmber: Boolean = false,
        val shadeTeal: Boolean = false,
        val shadeCrimson: Boolean = false
    )

    /**
     * ارتداد ناعم easeOutBack: 0 عند 0 ويتجاوز 1 قليلاً ثم
     * يستقر عند 1 — نفس الثوابت في تعبير overlay بالتصدير.
     */
    fun easeOutBack(p: Double): Double {
        val x = p.coerceIn(0.0, 1.0) - 1.0
        return 1.0 + 2.70158 * x * x * x + 1.70158 * x * x
    }

    /**
     * وضع الطبقتين لنوع [type] عند تقدم خطي [u] بمنحنى [easing]
     * (4.1). الموضع/الحجم/القصّ يتبعان التقدم المُسهَّل كما هو
     * (ارتداد back يتجاوز ثم يستقر)، والشفافية والتمويه
     * مقصوصان 0..1 كتشبّع geq في التصدير تماماً.
     */
    fun poseAt(
        type: String, u: Double, easing: String? = "smooth"
    ): Pose {
        val p = ease(easing, u).toFloat()
        val q = 1f - p
        val a = p.coerceIn(0f, 1f)
        val aq = q.coerceIn(0f, 1f)
        return when (type) {
            "fadeblack", "fadewhite", "fade_gray",
            "fade_amber", "fade_teal", "fade_crimson" -> {
                // النصف الأول: الصادرة تخبو للحجاب؛ الثاني: الحجاب
                // ينقشع عن الواردة (تظهر كاملة تحت حجاب كامل عند المنتصف)
                val first = ease(easing, min(u * 2.0, 1.0))
                    .toFloat().coerceIn(0f, 1f)
                val second = ease(
                    easing, ((u - 0.5) * 2.0).coerceIn(0.0, 1.0)
                ).toFloat().coerceIn(0f, 1f)
                Pose(
                    outgoing = LayerPose(),
                    incoming = LayerPose(alpha = if (u < 0.5) 0f else 1f),
                    shadeAlpha = if (u < 0.5) first else 1f - second,
                    shadeWhite = type == "fadewhite",
                    shadeGray = type == "fade_gray",
                    shadeAmber = type == "fade_amber",
                    shadeTeal = type == "fade_teal",
                    shadeCrimson = type == "fade_crimson"
                )
            }
            "slide_left" -> Pose(LayerPose(), LayerPose(txFrac = q))
            "slide_right" -> Pose(LayerPose(), LayerPose(txFrac = -q))
            "slide_up" -> Pose(LayerPose(), LayerPose(tyFrac = q))
            "slide_down" -> Pose(LayerPose(), LayerPose(tyFrac = -q))
            "push_left" -> Pose(
                LayerPose(txFrac = -p), LayerPose(txFrac = q)
            )
            "push_right" -> Pose(
                LayerPose(txFrac = p), LayerPose(txFrac = -q)
            )
            "push_up" -> Pose(
                LayerPose(tyFrac = -p), LayerPose(tyFrac = q)
            )
            "push_down" -> Pose(
                LayerPose(tyFrac = p), LayerPose(tyFrac = -q)
            )
            "zoom_in" -> Pose(
                LayerPose(),
                LayerPose(alpha = a, scale = 0.6f + 0.4f * p)
            )
            "zoom_out" -> Pose(
                LayerPose(),
                LayerPose(alpha = a, scale = 1.4f - 0.4f * p)
            )
            "rotate" -> Pose(
                LayerPose(),
                LayerPose(alpha = a, rotationDeg = -8f * q)
            )
            "blur" -> Pose(
                LayerPose(scale = 1f + 0.08f * p, blurFrac = a),
                LayerPose(alpha = a, scale = 1.08f - 0.08f * p, blurFrac = aq)
            )
            "wipe_right" -> Pose(
                LayerPose(),
                LayerPose(clipFrac = floatArrayOf(0f, 0f, p, 1f))
            )
            "wipe_left" -> Pose(
                LayerPose(),
                LayerPose(clipFrac = floatArrayOf(q, 0f, 1f, 1f))
            )
            "wipe_down" -> Pose(
                LayerPose(),
                LayerPose(clipFrac = floatArrayOf(0f, 0f, 1f, p))
            )
            "wipe_up" -> Pose(
                LayerPose(),
                LayerPose(clipFrac = floatArrayOf(0f, q, 1f, 1f))
            )
            "circle" -> Pose(
                LayerPose(),
                LayerPose(circleFrac = p)
            )
            "rise_fade" -> Pose(
                LayerPose(), LayerPose(alpha = a, tyFrac = 0.12f * q)
            )
            "drop_fade" -> Pose(
                LayerPose(), LayerPose(alpha = a, tyFrac = -0.12f * q)
            )
            "slide_diag_tr" -> Pose(
                LayerPose(), LayerPose(txFrac = q, tyFrac = -q)
            )
            "slide_diag_tl" -> Pose(
                LayerPose(), LayerPose(txFrac = -q, tyFrac = -q)
            )
            "slide_diag_br" -> Pose(
                LayerPose(), LayerPose(txFrac = q, tyFrac = q)
            )
            "slide_diag_bl" -> Pose(
                LayerPose(), LayerPose(txFrac = -q, tyFrac = q)
            )
            "push_diag_ul" -> Pose(
                LayerPose(txFrac = -p, tyFrac = -p),
                LayerPose(txFrac = q, tyFrac = q)
            )
            "push_diag_ur" -> Pose(
                LayerPose(txFrac = p, tyFrac = -p),
                LayerPose(txFrac = -q, tyFrac = q)
            )
            "push_diag_dl" -> Pose(
                LayerPose(txFrac = -p, tyFrac = p),
                LayerPose(txFrac = q, tyFrac = -q)
            )
            "push_diag_dr" -> Pose(
                LayerPose(txFrac = p, tyFrac = p),
                LayerPose(txFrac = -q, tyFrac = -q)
            )
            "zoom_bottom" -> Pose(
                LayerPose(),
                LayerPose(
                    alpha = a, scale = 0.6f + 0.4f * p,
                    tyFrac = 0.25f * q
                )
            )
            "zoom_top" -> Pose(
                LayerPose(),
                LayerPose(
                    alpha = a, scale = 0.6f + 0.4f * p,
                    tyFrac = -0.25f * q
                )
            )
            "zoom_rotate_in" -> Pose(
                LayerPose(),
                LayerPose(
                    alpha = a, scale = 0.6f + 0.4f * p,
                    rotationDeg = -12f * q
                )
            )
            "zoom_rotate_out" -> Pose(
                LayerPose(),
                LayerPose(
                    alpha = a, scale = 1.4f - 0.4f * p,
                    rotationDeg = 12f * q
                )
            )
            "shrink_out" -> Pose(
                LayerPose(alpha = aq, scale = 1f - 0.4f * p),
                LayerPose(alpha = a)
            )
            "expand_out" -> Pose(
                LayerPose(alpha = aq, scale = 1f + 0.4f * p),
                LayerPose(alpha = a)
            )
            "curtain_h" -> Pose(
                LayerPose(),
                LayerPose(
                    clipFrac = floatArrayOf(
                        0f, 0.5f - 0.5f * p, 1f, 0.5f + 0.5f * p
                    )
                )
            )
            "curtain_v" -> Pose(
                LayerPose(),
                LayerPose(
                    clipFrac = floatArrayOf(
                        0.5f - 0.5f * p, 0f, 0.5f + 0.5f * p, 1f
                    )
                )
            )
            "box_open" -> Pose(
                LayerPose(),
                LayerPose(
                    clipFrac = floatArrayOf(
                        0.5f - 0.5f * p, 0.5f - 0.5f * p,
                        0.5f + 0.5f * p, 0.5f + 0.5f * p
                    )
                )
            )
            "diamond", "ellipse", "circle_tl", "circle_br",
            "circle_tr", "circle_bl", "diag_wipe",
            "triangle", "hexagon", "diag_wipe_rev",
            "pentagon", "diag_curtain", "circle_bottom",
            "octagon", "circle_top", "diag_curtain_rev",
            "circle_left", "circle_right", "triangle_down" -> Pose(
                LayerPose(),
                LayerPose(shapeKind = type, shapeFrac = p)
            )
            "bounce_up" -> Pose(
                LayerPose(),
                LayerPose(tyFrac = (1.0 - easeOutBack(p.toDouble())).toFloat())
            )
            "bounce_side" -> Pose(
                LayerPose(),
                LayerPose(txFrac = (1.0 - easeOutBack(p.toDouble())).toFloat())
            )
            "sway" -> Pose(
                LayerPose(),
                LayerPose(
                    alpha = a, scale = 1.06f - 0.06f * p,
                    rotationDeg = (6.0 * q * sin(u * 2.0 * PI)).toFloat()
                )
            )
            "shake_in" -> Pose(
                LayerPose(),
                LayerPose(
                    alpha = a, scale = 1.04f - 0.04f * p,
                    txFrac = (0.03 * q * sin(u * 4.0 * PI)).toFloat()
                )
            )
            "slide_zoom" -> Pose(
                LayerPose(),
                LayerPose(txFrac = q, scale = 1.18f - 0.18f * p)
            )
            "pulse_zoom" -> Pose(
                LayerPose(),
                LayerPose(
                    alpha = a,
                    scale = (0.75 + 0.25 * p +
                        0.10 * sin(p * PI)).toFloat()
                )
            )
            "dolly_through" -> Pose(
                LayerPose(scale = 1f + 0.5f * p),
                LayerPose(alpha = a, scale = 0.85f + 0.15f * p)
            )
            "spin_in" -> Pose(
                LayerPose(),
                LayerPose(
                    alpha = a, scale = 0.5f + 0.5f * p,
                    rotationDeg = -180f * q
                )
            )
            "zoom_corner_br" -> Pose(
                LayerPose(),
                LayerPose(
                    alpha = a, scale = 0.4f + 0.6f * p,
                    txFrac = 0.3f * q, tyFrac = 0.3f * q
                )
            )
            "squeeze_h" -> Pose(
                LayerPose(),
                LayerPose(alpha = a, scaleX = 0.1f + 0.9f * p)
            )
            "squeeze_v" -> Pose(
                LayerPose(),
                LayerPose(alpha = a, scaleY = 0.1f + 0.9f * p)
            )
            "bounce_down" -> Pose(
                LayerPose(),
                LayerPose(
                    tyFrac = -(1.0 - easeOutBack(p.toDouble()))
                        .toFloat()
                )
            )
            "bounce_left" -> Pose(
                LayerPose(),
                LayerPose(
                    txFrac = -(1.0 - easeOutBack(p.toDouble()))
                        .toFloat()
                )
            )
            "arc_in" -> Pose(
                LayerPose(),
                LayerPose(
                    alpha = a, scale = 0.8f + 0.2f * p,
                    txFrac = 0.35f * q,
                    tyFrac = (-0.25 * sin(p * PI)).toFloat()
                )
            )
            "pixelate" -> Pose(
                LayerPose(scale = 1f + 0.15f * p, blurFrac = a),
                LayerPose(alpha = a, scale = 1.15f - 0.15f * p, blurFrac = aq)
            )
            "push_shrink" -> Pose(
                LayerPose(txFrac = -p, scale = 1f - 0.2f * p),
                LayerPose(txFrac = q, scale = 0.9f + 0.1f * p)
            )
            "zoom_corner_tl" -> Pose(
                LayerPose(),
                LayerPose(
                    alpha = a, scale = 0.4f + 0.6f * p,
                    txFrac = -0.3f * q, tyFrac = -0.3f * q
                )
            )
            "spin_out" -> Pose(
                LayerPose(
                    alpha = aq, scale = 1f - 0.5f * p,
                    rotationDeg = 180f * p
                ),
                LayerPose(alpha = a)
            )
            "elastic_zoom" -> Pose(
                LayerPose(),
                LayerPose(
                    alpha = a,
                    scale = (0.6 + 0.4 * easeOutBack(p.toDouble()))
                        .toFloat()
                )
            )
            "flip_h", "flip_v" -> {
                // قلب بمحور وسطي: الصادرة تنكمش لحافة ثم
                // الواردة تتمدد منها (نفس التبديل عند المنتصف
                // في قناع ألفا التصدير)
                val squeeze = abs(1f - 2f * p)
                val out = LayerPose(
                    alpha = if (p < 0.5f) 1f else 0f,
                    scaleX = if (type == "flip_h") squeeze else 1f,
                    scaleY = if (type == "flip_v") squeeze else 1f
                )
                val inc = LayerPose(
                    alpha = if (p < 0.5f) 0f else 1f,
                    scaleX = if (type == "flip_h") squeeze else 1f,
                    scaleY = if (type == "flip_v") squeeze else 1f
                )
                Pose(out, inc)
            }
            "roll_in" -> Pose(
                LayerPose(),
                LayerPose(txFrac = q, rotationDeg = -360f * q)
            )
            "spiral_in" -> Pose(
                LayerPose(),
                LayerPose(
                    alpha = a, scale = 0.5f + 0.5f * p,
                    rotationDeg = -90f * q,
                    txFrac = (0.35 * q * sin(u * 2.0 * PI)).toFloat(),
                    tyFrac = (-0.35 * q * cos(u * 2.0 * PI)).toFloat()
                )
            )
            "rise_diag_fade" -> Pose(
                LayerPose(),
                LayerPose(
                    alpha = a, txFrac = 0.12f * q,
                    tyFrac = 0.12f * q
                )
            )
            "slide_fade_left" -> Pose(
                LayerPose(), LayerPose(alpha = a, txFrac = q)
            )
            "push_up_shrink" -> Pose(
                LayerPose(tyFrac = -p, scale = 1f - 0.2f * p),
                LayerPose(tyFrac = q, scale = 0.9f + 0.1f * p)
            )
            "slide_shrink_in" -> Pose(
                LayerPose(),
                LayerPose(txFrac = q, scale = 0.7f + 0.3f * p)
            )
            "zoom_corner_tr" -> Pose(
                LayerPose(),
                LayerPose(
                    alpha = a, scale = 0.4f + 0.6f * p,
                    txFrac = 0.3f * q, tyFrac = -0.3f * q
                )
            )
            "zoom_corner_bl" -> Pose(
                LayerPose(),
                LayerPose(
                    alpha = a, scale = 0.4f + 0.6f * p,
                    txFrac = -0.3f * q, tyFrac = 0.3f * q
                )
            )
            "zoom_left" -> Pose(
                LayerPose(),
                LayerPose(
                    alpha = a, scale = 0.6f + 0.4f * p,
                    txFrac = -0.25f * q
                )
            )
            "zoom_right" -> Pose(
                LayerPose(),
                LayerPose(
                    alpha = a, scale = 0.6f + 0.4f * p,
                    txFrac = 0.25f * q
                )
            )
            "roll_left" -> Pose(
                LayerPose(),
                LayerPose(txFrac = -q, rotationDeg = 360f * q)
            )
            "shake_v" -> Pose(
                LayerPose(),
                LayerPose(
                    alpha = a, scale = 1.04f - 0.04f * p,
                    tyFrac = (0.03 * q * sin(u * 4.0 * PI)).toFloat()
                )
            )
            "zigzag_in" -> Pose(
                LayerPose(),
                LayerPose(
                    alpha = a, scale = 0.9f + 0.1f * p,
                    txFrac = 0.35f * q,
                    tyFrac = (0.10 * q * sin(u * 4.0 * PI)).toFloat()
                )
            )
            "drift_fade" -> Pose(
                LayerPose(),
                LayerPose(
                    alpha = a, txFrac = 0.12f * q,
                    scale = 1.05f - 0.05f * p
                )
            )
            "cross_drift" -> Pose(
                LayerPose(
                    alpha = aq, scale = 1f + 0.2f * p,
                    tyFrac = -0.1f * p
                ),
                LayerPose(
                    alpha = a, scale = 0.9f + 0.1f * p,
                    tyFrac = 0.1f * q
                )
            )
            "slide_fade_up" -> Pose(
                LayerPose(), LayerPose(alpha = a, tyFrac = q)
            )
            "push_right_shrink" -> Pose(
                LayerPose(txFrac = p, scale = 1f - 0.2f * p),
                LayerPose(txFrac = -q, scale = 0.9f + 0.1f * p)
            )
            "push_down_shrink" -> Pose(
                LayerPose(tyFrac = p, scale = 1f - 0.2f * p),
                LayerPose(tyFrac = -q, scale = 0.9f + 0.1f * p)
            )
            "zoom_tilt" -> Pose(
                LayerPose(),
                LayerPose(
                    alpha = a, scale = 0.55f + 0.45f * p,
                    rotationDeg = 18f * q, txFrac = -0.15f * q
                )
            )
            "shrink_spin_out" -> Pose(
                LayerPose(
                    alpha = aq, scale = 1f - 0.55f * p,
                    rotationDeg = -120f * p
                ),
                LayerPose(alpha = a, scale = 0.92f + 0.08f * p)
            )
            "stretch_in" -> Pose(
                LayerPose(),
                LayerPose(
                    alpha = a, scaleX = 1.35f - 0.35f * p,
                    scaleY = 0.65f + 0.35f * p
                )
            )
            "pendulum_in" -> Pose(
                LayerPose(),
                LayerPose(
                    alpha = a, scale = 0.85f + 0.15f * p,
                    txFrac = 0.2f * q,
                    rotationDeg = (22.0 * q *
                        sin(u * 2.0 * PI)).toFloat()
                )
            )
            "orbit_in" -> Pose(
                LayerPose(),
                LayerPose(
                    // مقياس/إزاحة لا يطابقان «تكبير من
                    // الأسفل» عند المنتصف (بصمة التمييز)
                    alpha = a, scale = 0.55f + 0.45f * p,
                    txFrac = (0.4 * q * sin(u * 2.0 * PI))
                        .toFloat(),
                    tyFrac = (-0.3 * q * cos(u * 2.0 * PI))
                        .toFloat()
                )
            )
            "wave_in" -> Pose(
                LayerPose(),
                LayerPose(
                    alpha = a, scale = 1.1f - 0.1f * p,
                    txFrac = -0.3f * q,
                    tyFrac = (0.18 * q * sin(u * 4.0 * PI))
                        .toFloat()
                )
            )
            "tilt_settle_fade" -> Pose(
                LayerPose(),
                LayerPose(
                    alpha = a, scale = 0.94f + 0.06f * p,
                    txFrac = 0.08f * q, rotationDeg = 6f * q
                )
            )
            "cross_zoom" -> Pose(
                LayerPose(alpha = aq, scale = 1f + 0.3f * p),
                LayerPose(alpha = a, scale = 0.8f + 0.2f * p)
            )
            "slide_fade_right" -> Pose(
                LayerPose(), LayerPose(alpha = a, txFrac = -q)
            )
            "slide_fade_down" -> Pose(
                LayerPose(), LayerPose(alpha = a, tyFrac = -q)
            )
            "slide_tilt_in" -> Pose(
                LayerPose(),
                LayerPose(
                    txFrac = q, scale = 0.95f + 0.05f * p,
                    rotationDeg = -8f * q
                )
            )
            "twist_squeeze_in" -> Pose(
                LayerPose(),
                LayerPose(
                    alpha = a, scaleX = 0.2f + 0.8f * p,
                    scaleY = 1.3f - 0.3f * p,
                    rotationDeg = 14f * q
                )
            )
            "expand_spin_out" -> Pose(
                LayerPose(
                    alpha = aq, scale = 1f + 0.55f * p,
                    rotationDeg = 120f * p
                ),
                LayerPose(alpha = a, scale = 0.92f + 0.08f * p)
            )
            "counter_rotate" -> Pose(
                LayerPose(
                    alpha = aq, scale = 1f - 0.15f * p,
                    rotationDeg = 10f * p
                ),
                LayerPose(
                    alpha = a, scale = 0.9f + 0.1f * p,
                    rotationDeg = -10f * q
                )
            )
            "wave_down_in" -> Pose(
                LayerPose(),
                LayerPose(
                    alpha = a, scale = 1.1f - 0.1f * p,
                    tyFrac = -0.3f * q,
                    txFrac = (0.18 * q *
                        sin(u * 4.0 * PI)).toFloat()
                )
            )
            "zigzag_down" -> Pose(
                LayerPose(),
                LayerPose(
                    alpha = a, scale = 0.9f + 0.1f * p,
                    tyFrac = -0.35f * q,
                    txFrac = (0.10 * q *
                        sin(u * 4.0 * PI)).toFloat()
                )
            )
            "shake_circle" -> Pose(
                LayerPose(),
                LayerPose(
                    alpha = a, scale = 1.04f - 0.04f * p,
                    txFrac = (0.025 * q *
                        sin(u * 4.0 * PI)).toFloat(),
                    tyFrac = (0.025 * q *
                        cos(u * 4.0 * PI)).toFloat()
                )
            )
            // معاينة تقريبية معلنة لأنواع xfade (التصدير xfade الحقيقي)
            "xf_wipeleft" -> Pose(
                LayerPose(), LayerPose(clipFrac = floatArrayOf(q, 0f, 1f, 1f)))
            "xf_slideright" -> Pose(LayerPose(), LayerPose(txFrac = -q))
            "xf_smoothleft" -> Pose(
                LayerPose(), LayerPose(alpha = a, txFrac = 0.35f * q))
            "xf_circleopen" -> Pose(
                LayerPose(), LayerPose(circleFrac = p))
            "xf_radial" -> Pose(
                LayerPose(),
                LayerPose(circleFrac = p, rotationDeg = 12f * q))
            "xf_pixelize" -> Pose(
                LayerPose(blurFrac = a),
                LayerPose(alpha = a, blurFrac = aq))
            "xf_hblur" -> Pose(
                LayerPose(blurFrac = a, scaleX = 1f + 0.06f * a),
                LayerPose(
                    alpha = a, blurFrac = aq,
                    scaleX = 1f + 0.06f * q))
            "xf_dissolve" -> Pose(
                LayerPose(),
                LayerPose(alpha = a, blurFrac = 0.35f * q))
            "xf_diagtl" -> Pose(
                LayerPose(),
                LayerPose(alpha = a, txFrac = 0.25f * q, tyFrac = 0.25f * q))
            else -> Pose(LayerPose(), LayerPose(alpha = a)) // fade
        }
    }

    /**
     * عاملا كسب الصوت الأصلي للصادرة والواردة داخل نافذة:
     * تلاشٍ متقاطع cos/sin إن فُعّل (مطابق afade qsin في
     * التصدير حرفياً)، وإلا قطع حاد عند المنتصف.
     */
    fun audioFactors(window: Window): Pair<Float, Float> {
        if (!window.audioCrossfade) {
            return if (window.u < 0.5) 1f to 0f else 0f to 1f
        }
        val incoming = sin(window.u * PI / 2.0).toFloat()
        val outgoing = sin((1.0 - window.u) * PI / 2.0).toFloat()
        return outgoing to incoming
    }

    /**
     * كسبا الصوت الأصلي عند [timeMs] في المعاينة:
     * (رقم مقطع المشغّل الرئيسي وكسبه، رقم مقطع الواردة وكسبه أو -1).
     * خارج النافذة الواردة غائبة. العكس صامت في المعاينة فقط
     * (التصدير يعكس الصوت مع التلاشي نفسه)، والصورة/التجميد/
     * بلا صوت/المكتوم صمت — والتلاشي يعمل معها كلها بلا كسر.
     */
    fun originalGainsAt(
        project: StudioProject, timeMs: Long
    ): Pair<Pair<Int, Float>, Pair<Int, Float>> {
        if (project.clips.isEmpty() || project.originalMuted ||
            timeMs >= project.mainDurationMs
        ) return (-1 to 0f) to (-1 to 0f)
        val duck = AudioMath.duckGainAt(project, timeMs)
        val global = project.originalVolume.coerceIn(0f, 2f) * duck
        fun clipGain(index: Int): Float {
            val clip = project.clips[index]
            if (!ClipMath.clipAudible(clip) || clip.reversed) return 0f
            return (clip.volume.coerceIn(0f, 2f) * global).coerceIn(0f, 2f)
        }
        val window = windowAt(project, timeMs)
        if (window != null) {
            val (outFactor, inFactor) = audioFactors(window)
            return (window.index to clipGain(window.index) * outFactor) to
                (window.index + 1 to clipGain(window.index + 1) * inFactor)
        }
        val loc = project.locateMain(timeMs)
            ?: return (-1 to 0f) to (-1 to 0f)
        return (loc.first to clipGain(loc.first)) to (-1 to 0f)
    }
}
