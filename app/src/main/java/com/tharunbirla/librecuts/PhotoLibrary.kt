package com.tharunbirla.librecuts

/**
 * مكتبات قسم الصور (3.7): فلاتر وإطارات وملصقات مرسومة وأنماط نص،
 * مصنّفة وقابلة للبحث. نقي بلا Android حتى يُختبر: مصفوفات الفلاتر
 * تُطبق بنفسها على المعاينة (ColorMatrix) وعلى مصغرات البطاقات
 * ([applyMatrix]) وعلى الحفظ، فما يُرى هو ما يُحفظ.
 * فلاتر ما قبل 3.7 الاثنا عشر أول القائمة بنفس الترتيب والقيم.
 * لا ملفات خطوط جديدة: أنماط النص تستخدم Cairo/Roboto المدمجين
 * بترخيصهما في assets/fonts/FONT-LICENSE.txt وخطوط نظام أندرويد،
 * والمائل/العريض مصنوع من الخط نفسه كما في استديو الفيديو.
 */
object PhotoLibrary {

    data class PhotoFilter(
        val name: String, val category: String, val desc: String,
        val matrix: FloatArray
    ) {
        /** نص بحث مطبّع مرة واحدة لا مع كل حرف (5.5). */
        val searchText: String by lazy {
            normalizeArabicText("$name $category $desc")
        }
    }

    enum class FrameKind {
        NONE, SINGLE, DOUBLE, TRIPLE, INNER, ROUNDED, ROUNDED_DOUBLE,
        DASHED, DOTTED, CORNERS, CORNERS_DOUBLE, CROSS_CORNERS,
        STAR_CORNERS, HEART_CORNERS, POLAROID, FILM, BOTTOM_BAND,
        SHADOW_INNER, CHAMFER,
        // جديد 4.3
        ARCH, OVAL, WAVE, ZIGZAG, TOP_BAND, SIDE_BANDS,
        // جديد 4.9
        HALF_FRAME, DIAMOND_CORNERS, CIRCLE_CORNERS, BUBBLE_EDGE,
        TAPE_CORNERS, TOP_BOTTOM_BANDS,
        // جديد 5.5
        BOTTOM_LINE, SIDE_LINES, SPARKLE_CORNERS, MOON_CORNERS,
        HEART_EDGE, POLAROID_TOP,
        // جديد 6.1
        INNER_DOUBLE, DIAG_CORNERS, BOLT_CORNERS, STAR_EDGE,
        GALLERY, POLAROID_SIDE,
        // جديد 6.7
        OFFSET, ROUNDED_CORNERS, LEAF_CORNERS, DIAMOND_EDGE,
        FILM_HORIZONTAL, BOTTOM_DOUBLE_BAND
    }

    data class PhotoFrame(
        val name: String, val category: String, val desc: String,
        val kind: FrameKind
    ) {
        val searchText: String by lazy {
            normalizeArabicText("$name $category $desc")
        }
    }

    data class PhotoSticker(val name: String, val category: String) {
        val searchText: String by lazy {
            normalizeArabicText("$name $category")
        }
    }

    data class PhotoTextStyle(
        val name: String, val category: String, val fontId: String,
        val color: Int, val sizeFrac: Float,
        val outlineColor: Int = 0, val outlineFrac: Float = 0f,
        val bgColor: Int = 0, val shadow: Boolean = true,
        val skew: Float = 0f
    ) {
        val searchText: String by lazy {
            normalizeArabicText("$name $category")
        }
    }

    private fun matrix(
        r: FloatArray, g: FloatArray, b: FloatArray
    ): FloatArray = floatArrayOf(
        r[0], r[1], r[2], r[3], r[4],
        g[0], g[1], g[2], g[3], g[4],
        b[0], b[1], b[2], b[3], b[4],
        0f, 0f, 0f, 1f, 0f
    )

    /**
     * فلتر مولّد من معلمات حقيقية: تشبع وتباين وسطوع ومكاسب قنوات
     * وإزاحات صبغة وبهتان (رفع الأسود). كل تركيبة مختلفة فعلاً،
     * ويفرض اختبار البصمة ألا يوجد شبه مكرر.
     */
    private fun graded(
        sat: Float, contrast: Float, bright: Float,
        rGain: Float, gGain: Float, bGain: Float,
        rOff: Float = 0f, gOff: Float = 0f, bOff: Float = 0f,
        fade: Float = 0f
    ): FloatArray {
        val wr = 0.299f; val wg = 0.587f; val wb = 0.114f
        val base = arrayOf(
            floatArrayOf((1 - sat) * wr + sat, (1 - sat) * wg, (1 - sat) * wb),
            floatArrayOf((1 - sat) * wr, (1 - sat) * wg + sat, (1 - sat) * wb),
            floatArrayOf((1 - sat) * wr, (1 - sat) * wg, (1 - sat) * wb + sat)
        )
        val gains = floatArrayOf(rGain, gGain, bGain)
        val offs = floatArrayOf(rOff, gOff, bOff)
        val rows = Array(3) { i ->
            val scale = contrast * gains[i] * (1f - fade)
            val offset = (bright + offs[i] + (1f - contrast) * 127.5f) *
                (1f - fade) + fade * 255f
            floatArrayOf(
                base[i][0] * scale, base[i][1] * scale, base[i][2] * scale,
                0f, offset
            )
        }
        return matrix(rows[0], rows[1], rows[2])
    }

    private val IDENTITY = matrix(
        floatArrayOf(1f, 0f, 0f, 0f, 0f),
        floatArrayOf(0f, 1f, 0f, 0f, 0f),
        floatArrayOf(0f, 0f, 1f, 0f, 0f)
    )

    val FILTER_CATEGORIES = listOf(
        "أساسي", "دافئ", "بارد", "سينمائي", "أبيض وأسود", "زاهي", "هادئ"
    )

    val filters: List<PhotoFilter> = listOf(
        // — ما قبل 3.7 بنفس الترتيب والقيم —
        PhotoFilter("طبيعي", "أساسي", "الصورة كما هي بلا فلتر", IDENTITY),
        PhotoFilter("أبيض وأسود", "أبيض وأسود", "أحادي كلاسيكي متوازن", matrix(
            floatArrayOf(0.299f, 0.587f, 0.114f, 0f, 0f),
            floatArrayOf(0.299f, 0.587f, 0.114f, 0f, 0f),
            floatArrayOf(0.299f, 0.587f, 0.114f, 0f, 0f))),
        PhotoFilter("سيبيا", "دافئ", "بني عتيق كصور الألبوم القديمة", matrix(
            floatArrayOf(0.393f, 0.769f, 0.189f, 0f, 0f),
            floatArrayOf(0.349f, 0.686f, 0.168f, 0f, 0f),
            floatArrayOf(0.272f, 0.534f, 0.131f, 0f, 0f))),
        PhotoFilter("دافئ", "دافئ", "حرارة خفيفة ترفع الأحمر", matrix(
            floatArrayOf(1.12f, 0f, 0f, 0f, 8f),
            floatArrayOf(0f, 1.04f, 0f, 0f, 2f),
            floatArrayOf(0f, 0f, 0.86f, 0f, -6f))),
        PhotoFilter("بارد", "بارد", "برودة خفيفة ترفع الأزرق", matrix(
            floatArrayOf(0.88f, 0f, 0f, 0f, -4f),
            floatArrayOf(0f, 1.0f, 0f, 0f, 0f),
            floatArrayOf(0f, 0f, 1.16f, 0f, 10f))),
        PhotoFilter("حيوي", "زاهي", "تشبع قوي وألوان ناطقة", matrix(
            floatArrayOf(1.28f, -0.14f, -0.14f, 0f, -8f),
            floatArrayOf(-0.14f, 1.28f, -0.14f, 0f, -8f),
            floatArrayOf(-0.14f, -0.14f, 1.28f, 0f, -8f))),
        PhotoFilter("باهت", "هادئ", "أسود مرفوع وتباين منخفض", matrix(
            floatArrayOf(0.82f, 0.10f, 0.08f, 0f, 22f),
            floatArrayOf(0.08f, 0.84f, 0.08f, 0f, 22f),
            floatArrayOf(0.08f, 0.10f, 0.82f, 0f, 26f))),
        PhotoFilter("درامي", "سينمائي", "تباين حاد وظلال عميقة", matrix(
            floatArrayOf(1.32f, 0f, 0f, 0f, -38f),
            floatArrayOf(0f, 1.32f, 0f, 0f, -38f),
            floatArrayOf(0f, 0f, 1.32f, 0f, -38f))),
        PhotoFilter("وردي", "زاهي", "صبغة وردية ناعمة", matrix(
            floatArrayOf(1.10f, 0.06f, 0.10f, 0f, 10f),
            floatArrayOf(0.02f, 0.92f, 0.06f, 0f, 2f),
            floatArrayOf(0.08f, 0.04f, 1.02f, 0f, 12f))),
        PhotoFilter("سينمائي", "سينمائي", "أخضر مزرقّ كأفلام السينما", matrix(
            floatArrayOf(0.94f, 0.08f, -0.02f, 0f, -6f),
            floatArrayOf(0.0f, 1.02f, 0.04f, 0f, -4f),
            floatArrayOf(-0.06f, 0.10f, 1.10f, 0f, 2f))),
        PhotoFilter("ذهبي", "دافئ", "ذهب دافئ يخفت الأزرق", matrix(
            floatArrayOf(1.16f, 0.08f, 0f, 0f, 14f),
            floatArrayOf(0.04f, 1.04f, 0f, 0f, 6f),
            floatArrayOf(0f, 0f, 0.72f, 0f, -10f))),
        PhotoFilter("عتيق", "هادئ", "بهتان دافئ كفيلم قديم", matrix(
            floatArrayOf(0.90f, 0.16f, 0.04f, 0f, 12f),
            floatArrayOf(0.10f, 0.86f, 0.06f, 0f, 10f),
            floatArrayOf(0.04f, 0.10f, 0.72f, 0f, 16f))),
        // — جديد 3.7 —
        PhotoFilter("مشرق", "أساسي", "سطوع ووضوح خفيفان بلا صبغة",
            graded(1.08f, 1.06f, 14f, 1f, 1f, 1f)),
        PhotoFilter("نقي", "أساسي", "تباين نظيف وتشبع هادئ",
            graded(0.94f, 1.14f, 2f, 1.01f, 1.01f, 1.02f)),
        PhotoFilter("غروب", "دافئ", "برتقالي غروب قوي وظلال دافئة",
            graded(1.22f, 1.10f, 4f, 1.20f, 0.98f, 0.72f, 16f, 2f, -14f)),
        PhotoFilter("عسل", "دافئ", "أصفر عسلي ناعم وبهتان خفيف",
            graded(1.05f, 0.98f, 12f, 1.14f, 1.05f, 0.78f, 12f, 6f, -8f, 0.05f)),
        PhotoFilter("قهوة", "دافئ", "بني عميق وتشبع منخفض",
            graded(0.72f, 1.12f, -6f, 1.10f, 0.94f, 0.80f, 6f, 0f, -4f)),
        PhotoFilter("خريف", "دافئ", "أحمر وبرتقالي خريفيان",
            graded(1.30f, 1.05f, 0f, 1.18f, 0.92f, 0.70f, 10f, -4f, -12f)),
        PhotoFilter("ثلج", "بارد", "أبيض بارد مضيء كالثلج",
            graded(0.82f, 1.02f, 22f, 0.92f, 0.99f, 1.14f, -6f, 2f, 16f, 0.04f)),
        PhotoFilter("بحر", "بارد", "أزرق بحري عميق ومشبع",
            graded(1.24f, 1.08f, -2f, 0.82f, 0.98f, 1.22f, -10f, 2f, 12f)),
        PhotoFilter("فجر بارد", "بارد", "زرقة فجر باهتة وورد خفيف",
            graded(0.88f, 0.96f, 16f, 0.96f, 0.98f, 1.12f, 8f, 0f, 14f, 0.08f)),
        PhotoFilter("نعناع", "بارد", "أخضر نعناعي منعش",
            graded(1.10f, 1.0f, 8f, 0.86f, 1.12f, 0.98f, -8f, 10f, 0f)),
        PhotoFilter("ليلي", "سينمائي", "ليل أزرق داكن بتباين عالٍ",
            graded(0.92f, 1.22f, -22f, 0.84f, 0.94f, 1.18f, -12f, -4f, 10f)),
        PhotoFilter("غربي", "سينمائي", "أصفر صحراوي كأفلام الغرب",
            graded(0.86f, 1.16f, -4f, 1.16f, 1.02f, 0.74f, 14f, 6f, -16f)),
        PhotoFilter("فيلم خافت", "سينمائي", "بهتان فيلم وصبغة خضراء خفيفة",
            graded(0.80f, 0.94f, 8f, 0.98f, 1.06f, 0.94f, 0f, 6f, 2f, 0.14f)),
        PhotoFilter("ظل أزرق", "سينمائي", "ظلال زرقاء وإضاءات دافئة",
            graded(1.02f, 1.12f, -2f, 1.06f, 0.98f, 1.10f, 10f, 0f, 14f)),
        PhotoFilter("فحم", "أبيض وأسود", "أحادي داكن بأسود عميق",
            graded(0f, 1.30f, -18f, 1f, 1f, 1f)),
        PhotoFilter("فضي", "أبيض وأسود", "أحادي مضيء بلمعة فضية",
            graded(0f, 1.08f, 20f, 1.02f, 1.02f, 1.06f, 0f, 0f, 6f)),
        PhotoFilter("صحيفة", "أبيض وأسود", "أحادي باهت كورق الجرائد",
            graded(0f, 0.88f, 14f, 1.04f, 1.0f, 0.92f, 8f, 4f, -2f, 0.12f)),
        PhotoFilter("ناعم أحادي", "أبيض وأسود", "أحادي رقيق بتباين منخفض",
            graded(0f, 0.82f, 18f, 1f, 1f, 1f, 0f, 0f, 0f, 0.10f)),
        PhotoFilter("ربيع", "زاهي", "أخضر ربيعي ووردي خفيف",
            graded(1.34f, 1.04f, 8f, 1.04f, 1.14f, 0.92f, 4f, 8f, -4f)),
        PhotoFilter("صيف", "زاهي", "سماء صيفية مشبعة ومشرقة",
            graded(1.38f, 1.10f, 10f, 1.02f, 1.06f, 1.16f, 0f, 4f, 10f)),
        PhotoFilter("حلوى", "زاهي", "ألوان حلوى باستيل مشبعة",
            graded(1.26f, 0.96f, 20f, 1.12f, 0.98f, 1.10f, 14f, 2f, 14f, 0.06f)),
        PhotoFilter("غابة", "زاهي", "أخضر غابة عميق وظلال غنية",
            graded(1.28f, 1.14f, -8f, 0.88f, 1.14f, 0.86f, -8f, 8f, -6f)),
        PhotoFilter("مرجاني", "زاهي", "مرجاني دافئ يبرز البشرة",
            graded(1.18f, 1.02f, 10f, 1.16f, 0.94f, 0.90f, 16f, 0f, 2f)),
        PhotoFilter("ضباب", "هادئ", "ضباب رمادي يخفف كل شيء",
            graded(0.62f, 0.80f, 26f, 1f, 1.01f, 1.04f, 2f, 4f, 8f, 0.18f)),
        PhotoFilter("باستيل", "هادئ", "باستيل ناعم بإضاءة عالية",
            graded(0.84f, 0.88f, 30f, 1.06f, 1.0f, 1.06f, 10f, 4f, 10f, 0.12f)),
        PhotoFilter("كريمي", "هادئ", "كريمي دافئ ناعم للبورتريه",
            graded(0.90f, 0.92f, 24f, 1.08f, 1.02f, 0.90f, 14f, 8f, 0f, 0.10f)),
        PhotoFilter("رملي", "هادئ", "رملي باهت بصبغة ترابية",
            graded(0.70f, 0.96f, 12f, 1.08f, 1.0f, 0.86f, 12f, 6f, -6f, 0.08f)),
        PhotoFilter("لافندر", "هادئ", "بنفسجي لافندر هادئ",
            graded(0.92f, 0.94f, 16f, 1.04f, 0.94f, 1.14f, 10f, -2f, 16f, 0.08f)),
        // — جديد 4.3: تركيبات قصوى متميزة ببصمة شبكة الألوان —
        PhotoFilter("تباين نقي", "أساسي", "تباين وتشبع عاليان بلا صبغة",
            graded(1.12f, 1.24f, -2f, 1f, 1f, 1f)),
        PhotoFilter("إضاءة ناعمة", "أساسي", "إضاءة عالية وتباين لطيف بلا صبغة",
            graded(0.96f, 0.90f, 26f, 1f, 1f, 1f, 0f, 0f, 0f, 0.06f)),
        PhotoFilter("نحاسي دافئ", "دافئ", "نحاس عميق يخفت الأزرق بقوة",
            graded(0.88f, 1.18f, -10f, 1.22f, 0.96f, 0.68f, 18f, 2f, -18f)),
        PhotoFilter("وردي ذهبي", "دافئ", "وردي دافئ بلمعة ذهبية",
            graded(1.14f, 0.94f, 18f, 1.18f, 0.92f, 0.96f, 22f, -2f, 8f, 0.05f)),
        PhotoFilter("أزرق قطبي", "بارد", "أزرق قطبي حاد ومشبع",
            graded(1.06f, 1.16f, 6f, 0.80f, 0.96f, 1.28f, -14f, 0f, 20f)),
        PhotoFilter("زمردي بارد", "بارد", "أخضر زمردي ببرودة خفيفة",
            graded(1.20f, 1.06f, -6f, 0.78f, 1.16f, 1.04f, -12f, 12f, 6f)),
        PhotoFilter("أخضر سينمائي", "سينمائي", "أخضر داكن بتباين سينمائي",
            graded(0.94f, 1.24f, -14f, 0.90f, 1.12f, 0.88f, -8f, 8f, -10f)),
        PhotoFilter("أرجواني ليلي", "سينمائي", "ليل أرجواني بظلال زرقاء",
            graded(1.04f, 1.18f, -18f, 1.08f, 0.84f, 1.22f, 12f, -10f, 18f)),
        PhotoFilter("أحادي حاد", "أبيض وأسود", "أحادي بتباين أقصى وأسود ساحق",
            graded(0f, 1.42f, -26f, 1f, 1f, 1f)),
        PhotoFilter("أحادي دافئ عميق", "أبيض وأسود", "أحادي دافئ عميق كطبعة قديمة",
            graded(0f, 1.18f, -8f, 1.10f, 1.0f, 0.86f, 12f, 4f, -8f)),
        PhotoFilter("نيون", "زاهي", "تشبع نيون صارخ بلا رحمة",
            graded(1.52f, 1.12f, -6f, 1.06f, 1.02f, 1.12f, 0f, 0f, 8f)),
        PhotoFilter("برتقالي صارخ", "زاهي", "برتقالي ناري مشبع بقوة",
            graded(1.42f, 1.06f, 6f, 1.24f, 0.92f, 0.72f, 18f, -4f, -16f)),
        PhotoFilter("وردي هادئ", "هادئ", "وردي باهت مضيء وبهتان واضح",
            graded(0.78f, 0.84f, 34f, 1.10f, 0.94f, 1.04f, 18f, 2f, 10f, 0.16f)),
        PhotoFilter("أزرق ضبابي", "هادئ", "أزرق ضبابي باهت وهادئ",
            graded(0.70f, 0.86f, 28f, 0.92f, 0.98f, 1.12f, -2f, 4f, 18f, 0.16f)),
        // — جديد 4.9: اثنان لكل تصنيف، بصمة كل جديد فوق 0.037 —
        PhotoFilter("وضوح حاد", "أساسي", "تباين أقصى بلا أي صبغة",
            graded(1.05f, 1.32f, -14f, 1f, 1f, 1f)),
        PhotoFilter("تباين منخفض نقي", "أساسي", "تباين لطيف وبهتان بلا صبغة",
            graded(0.86f, 0.78f, 18f, 1f, 1f, 1f, 0f, 0f, 0f, 0.08f)),
        PhotoFilter("قرميدي", "دافئ", "أحمر قرميدي عميق يخفت الأزرق",
            graded(0.96f, 1.14f, -12f, 1.26f, 0.88f, 0.70f, 20f, -6f, -18f)),
        PhotoFilter("كراميل", "دافئ", "كراميل مضيء ناعم للبورتريه",
            graded(1.02f, 0.90f, 22f, 1.20f, 1.02f, 0.74f, 18f, 8f, -12f, 0.08f)),
        PhotoFilter("جليد أخضر", "بارد", "أخضر جليدي حاد ببرودة زرقاء",
            graded(0.94f, 1.20f, 2f, 0.76f, 1.10f, 1.18f, -16f, 10f, 22f)),
        PhotoFilter("بنفسجي بارد فاتح", "بارد", "بنفسجي فاتح مضيء وبهتان خفيف",
            graded(0.90f, 0.92f, 26f, 1.02f, 0.88f, 1.24f, 12f, -8f, 24f, 0.10f)),
        PhotoFilter("زيتوني سينمائي", "سينمائي", "زيتوني داكن بظلال عميقة",
            graded(0.84f, 1.20f, -16f, 1.04f, 1.14f, 0.78f, 4f, 10f, -18f)),
        PhotoFilter("أحمر ليلي", "سينمائي", "ليل أحمر بتباين ساحق",
            graded(1.08f, 1.26f, -24f, 1.28f, 0.78f, 0.92f, 24f, -16f, 4f)),
        PhotoFilter("أحادي زيتوني", "أبيض وأسود", "أحادي بصبغة زيتونية خفيفة",
            graded(0f, 1.12f, -4f, 0.94f, 1.10f, 0.96f, -4f, 10f, 0f)),
        PhotoFilter("أحادي وردي", "أبيض وأسود", "أحادي وردي ناعم ببهتان خفيف",
            graded(0f, 0.96f, 10f, 1.12f, 0.96f, 1.04f, 14f, 0f, 6f, 0.06f)),
        PhotoFilter("أرجواني صارخ", "زاهي", "أرجواني مشبع بقوة قصوى",
            graded(1.44f, 1.08f, -2f, 1.14f, 0.82f, 1.26f, 12f, -12f, 20f)),
        PhotoFilter("أخضر صارخ", "زاهي", "أخضر ناري مشبع بقوة",
            graded(1.48f, 1.04f, 2f, 0.82f, 1.24f, 0.80f, -12f, 16f, -12f)),
        PhotoFilter("أخضر باهت هادئ", "هادئ", "أخضر باهت مضيء وبهتان واضح",
            graded(0.72f, 0.82f, 30f, 0.94f, 1.08f, 0.96f, -2f, 12f, 4f, 0.18f)),
        PhotoFilter("بنفسجي باهت عميق", "هادئ", "بنفسجي باهت أعمق من اللافندر",
            graded(0.80f, 0.90f, 18f, 1.08f, 0.86f, 1.22f, 14f, -6f, 22f, 0.14f)),
        // — جديد 5.5: اثنان لكل تصنيف، بصمة كل جديد فوق 0.05 —
        PhotoFilter("سطوع أقصى نقي", "أساسي", "إضاءة قصوى وبهتان بلا أي صبغة",
            graded(1.0f, 0.84f, 42f, 1f, 1f, 1f, 0f, 0f, 0f, 0.04f)),
        PhotoFilter("تشبع منخفض نقي", "أساسي", "ألوان خافتة جداً بلا أي صبغة",
            graded(0.55f, 1.05f, 0f, 1f, 1f, 1f)),
        PhotoFilter("أحمر ناري دافئ", "دافئ", "أحمر ناري عميق يخفت الأزرق بقوة",
            graded(1.25f, 1.18f, -16f, 1.34f, 0.82f, 0.62f, 26f, -12f, -22f)),
        PhotoFilter("شوكولاتة", "دافئ", "بني شوكولاتة داكن وتشبع منخفض",
            graded(0.62f, 1.08f, -14f, 1.18f, 0.92f, 0.74f, 10f, -2f, -10f)),
        PhotoFilter("أزرق جليدي عميق", "بارد", "أزرق جليدي داكن بتباين حاد",
            graded(1.12f, 1.28f, -20f, 0.72f, 0.92f, 1.36f, -20f, -4f, 28f)),
        PhotoFilter("فيروزي فاتح", "بارد", "فيروزي مضيء ناعم وبهتان خفيف",
            graded(0.98f, 0.88f, 30f, 0.82f, 1.14f, 1.16f, -14f, 16f, 20f, 0.08f)),
        PhotoFilter("بنفسجي سينمائي حاد", "سينمائي", "بنفسجي داكن بتباين ساحق",
            graded(1.18f, 1.32f, -28f, 1.16f, 0.76f, 1.30f, 18f, -18f, 26f)),
        PhotoFilter("ذهبي سينمائي داكن", "سينمائي", "ذهب داكن بظلال عميقة",
            graded(0.92f, 1.28f, -26f, 1.28f, 1.02f, 0.66f, 22f, 4f, -24f)),
        PhotoFilter("أحادي أزرق عميق", "أبيض وأسود", "أحادي أزرق داكن بتباين عالٍ",
            graded(0f, 1.26f, -16f, 0.88f, 0.98f, 1.18f, -10f, 0f, 18f)),
        PhotoFilter("أحادي فضي باهت", "أبيض وأسود", "أحادي فضي مضيء وبهتان واضح",
            graded(0f, 0.74f, 34f, 1.0f, 1.02f, 1.08f, 0f, 4f, 12f, 0.18f)),
        PhotoFilter("فيروزي صارخ", "زاهي", "فيروزي مشبع بقوة قصوى",
            graded(1.50f, 1.10f, 0f, 0.72f, 1.22f, 1.24f, -18f, 14f, 18f)),
        PhotoFilter("وردي صارخ", "زاهي", "وردي ناري مشبع بقوة",
            graded(1.48f, 1.06f, 8f, 1.30f, 0.78f, 1.14f, 24f, -14f, 16f)),
        PhotoFilter("رمادي وردي هادئ", "هادئ", "رمادي وردي مضيء وبهتان واضح",
            graded(0.58f, 0.80f, 36f, 1.08f, 0.96f, 1.02f, 16f, 2f, 8f, 0.20f)),
        PhotoFilter("سماوي باهت هادئ", "هادئ", "سماوي باهت مضيء وبهتان واضح",
            graded(0.64f, 0.84f, 38f, 0.90f, 1.0f, 1.14f, -4f, 6f, 22f, 0.20f)),
        // — جديد 6.1: اثنان لكل تصنيف، بصمة كل جديد فوق 0.05 —
        PhotoFilter("داكن نقي", "أساسي", "إعتام واضح بلا أي صبغة",
            graded(0.95f, 0.92f, -38f, 1f, 1f, 1f)),
        PhotoFilter("تشبع أقصى نقي", "أساسي", "تشبع قصوى بلا أي صبغة",
            graded(1.65f, 1.0f, 0f, 1f, 1f, 1f)),
        PhotoFilter("أصفر دافئ أقصى", "دافئ", "أصفر دافئ يخفت الأزرق بقوة",
            graded(1.15f, 1.02f, 8f, 1.28f, 1.16f, 0.58f, 20f, 14f, -24f)),
        PhotoFilter("بني فاتح دافئ", "دافئ", "بني مضيء ناعم وبهتان خفيف",
            graded(0.80f, 0.90f, 28f, 1.16f, 1.0f, 0.82f, 16f, 6f, -8f, 0.10f)),
        PhotoFilter("أخضر بارد داكن", "بارد", "أخضر داكن ببرودة زرقاء",
            graded(1.10f, 1.20f, -20f, 0.74f, 1.18f, 1.10f, -16f, 14f, 12f)),
        PhotoFilter("سماوي داكن بارد", "بارد", "سماوي داكن بتباين حاد",
            graded(1.05f, 1.24f, -26f, 0.78f, 0.96f, 1.30f, -14f, -2f, 24f)),
        PhotoFilter("أحمر وفيروزي سينمائي", "سينمائي", "أحمر وفيروزي بتباين سينمائي",
            graded(1.20f, 1.18f, -10f, 1.24f, 0.90f, 1.14f, 20f, -8f, 16f)),
        PhotoFilter("أزرق وبرتقالي سينمائي", "سينمائي", "أزرق وبرتقالي كملصقات الأفلام",
            graded(1.12f, 1.22f, -14f, 1.18f, 0.96f, 1.20f, 16f, 0f, 20f)),
        PhotoFilter("أحادي بنفسجي", "أبيض وأسود", "أحادي بصبغة بنفسجية واضحة",
            graded(0f, 1.14f, -6f, 1.08f, 0.92f, 1.16f, 10f, -6f, 18f)),
        PhotoFilter("أحادي أخضر باهت", "أبيض وأسود", "أحادي أخضر مضيء وبهتان واضح",
            graded(0f, 0.80f, 26f, 0.94f, 1.08f, 0.96f, -4f, 12f, 2f, 0.16f)),
        PhotoFilter("أصفر صارخ", "زاهي", "أصفر مشبع بقوة قصوى",
            graded(1.50f, 1.04f, 6f, 1.26f, 1.18f, 0.60f, 20f, 12f, -22f)),
        PhotoFilter("أزرق صارخ", "زاهي", "أزرق مشبع بقوة قصوى",
            graded(1.52f, 1.08f, -4f, 0.74f, 0.92f, 1.34f, -18f, -6f, 24f)),
        PhotoFilter("بيج باهت أقصى", "هادئ", "بيج مضيء وبهتان قصوى",
            graded(0.55f, 0.72f, 44f, 1.14f, 1.04f, 0.88f, 22f, 12f, 0f, 0.30f)),
        PhotoFilter("وردي رمادي داكن", "هادئ", "وردي رمادي أعمق وبهتان خفيف",
            graded(0.70f, 0.95f, 2f, 1.10f, 0.94f, 1.04f, 14f, 0f, 8f, 0.12f)),
        // — جديد 6.7: اثنان لكل تصنيف، بصمة كل جديد فوق 0.05 —
        PhotoFilter("تباين مطلق نقي", "أساسي", "تباين قصوى بلا أي صبغة",
            graded(1.0f, 1.45f, -30f, 1f, 1f, 1f)),
        PhotoFilter("بهتان أقصى نقي", "أساسي", "بهتان قصوى مضيء بلا أي صبغة",
            graded(0.85f, 0.68f, 30f, 1f, 1f, 1f, 0f, 0f, 0f, 0.35f)),
        PhotoFilter("برتقالي دافئ باهت", "دافئ", "برتقالي مضيء ببهتان واضح",
            graded(0.75f, 0.85f, 34f, 1.22f, 1.02f, 0.70f, 20f, 8f, -14f, 0.18f)),
        PhotoFilter("أحمر بني داكن", "دافئ", "أحمر بني عميق بتباين حاد",
            graded(0.95f, 1.28f, -28f, 1.30f, 0.80f, 0.66f, 24f, -14f, -20f)),
        PhotoFilter("أخضر فيروزي بارد", "بارد", "أخضر فيروزي ببرودة زرقاء",
            graded(1.18f, 1.12f, -12f, 0.70f, 1.20f, 1.18f, -18f, 14f, 16f)),
        PhotoFilter("بنفسجي بارد داكن", "بارد", "بنفسجي داكن ببرودة قصوى",
            graded(1.02f, 1.26f, -30f, 1.02f, 0.78f, 1.34f, 10f, -16f, 26f)),
        PhotoFilter("أخضر وذهبي سينمائي", "سينمائي", "أخضر وذهب بظلال عميقة",
            graded(1.16f, 1.20f, -18f, 1.22f, 1.10f, 0.62f, 20f, 10f, -24f)),
        PhotoFilter("وردي وأزرق سينمائي", "سينمائي", "وردي وأزرق بتباين سينمائي",
            graded(1.22f, 1.14f, -8f, 1.28f, 0.84f, 1.28f, 24f, -12f, 24f)),
        PhotoFilter("أحادي برتقالي داكن", "أبيض وأسود", "أحادي برتقالي عميق بتباين عالٍ",
            graded(0f, 1.22f, -18f, 1.18f, 0.94f, 0.72f, 18f, -2f, -16f)),
        PhotoFilter("أحادي سماوي مضيء", "أبيض وأسود", "أحادي سماوي مضيء وبهتان واضح",
            graded(0f, 0.86f, 38f, 0.90f, 1.02f, 1.16f, -8f, 6f, 20f, 0.14f)),
        PhotoFilter("بنفسجي ووردي صارخ", "زاهي", "بنفسجي ووردي مشبعان بقوة قصوى",
            graded(1.56f, 1.10f, 2f, 1.28f, 0.72f, 1.30f, 22f, -18f, 22f)),
        PhotoFilter("ليموني صارخ", "زاهي", "ليموني مشبع بقوة قصوى",
            graded(1.52f, 1.06f, 8f, 1.10f, 1.30f, 0.55f, 10f, 18f, -26f)),
        PhotoFilter("أخضر رمادي هادئ", "هادئ", "أخضر رمادي مضيء وبهتان قصوى",
            graded(0.48f, 0.80f, 32f, 0.96f, 1.08f, 0.94f, 0f, 12f, 2f, 0.28f)),
        PhotoFilter("أزرق رمادي داكن هادئ", "هادئ", "أزرق رمادي أعمق وبهتان خفيف",
            graded(0.60f, 0.98f, -16f, 0.90f, 0.98f, 1.14f, -6f, 0f, 14f, 0.10f))
    )

    /** عدّ تصنيفات محفوظ مرة لا مسح للكتالوج مع كل لوحة (5.5). */
    val FILTER_COUNTS: Map<String, Int> by lazy {
        filters.groupingBy { it.category }.eachCount()
    }

    val FRAME_CATEGORIES = listOf("بسيط", "زوايا", "مزخرف", "كلاسيك")

    val frames: List<PhotoFrame> = listOf(
        PhotoFrame("بدون إطار", "بسيط", "الصورة كاملة بلا حدود", FrameKind.NONE),
        PhotoFrame("بسيط", "بسيط", "خط واحد نظيف حول الصورة", FrameKind.SINGLE),
        PhotoFrame("مزدوج", "بسيط", "خط عريض وخط رفيع داخلي", FrameKind.DOUBLE),
        PhotoFrame("ثلاثي", "بسيط", "ثلاثة خطوط متدرجة للداخل", FrameKind.TRIPLE),
        PhotoFrame("داخلي رفيع", "بسيط", "خط رفيع بعيد عن الحافة", FrameKind.INNER),
        PhotoFrame("مستدير", "بسيط", "زوايا مستديرة ناعمة", FrameKind.ROUNDED),
        PhotoFrame("مستدير مزدوج", "بسيط", "استدارة مع خط داخلي", FrameKind.ROUNDED_DOUBLE),
        PhotoFrame("متقطع", "مزخرف", "شرطات متقطعة حول الصورة", FrameKind.DASHED),
        PhotoFrame("منقط", "مزخرف", "نقاط صغيرة على الحواف", FrameKind.DOTTED),
        PhotoFrame("زوايا", "زوايا", "أقواس زوايا فقط بلا جوانب", FrameKind.CORNERS),
        PhotoFrame("زوايا مزدوجة", "زوايا", "قوسا زاوية متداخلان", FrameKind.CORNERS_DOUBLE),
        PhotoFrame("زوايا متقاطعة", "زوايا", "زوايا مع خط قطري صغير", FrameKind.CROSS_CORNERS),
        PhotoFrame("زوايا نجوم", "زوايا", "نجمة مرسومة في كل زاوية", FrameKind.STAR_CORNERS),
        PhotoFrame("زوايا قلوب", "زوايا", "قلب مرسوم في كل زاوية", FrameKind.HEART_CORNERS),
        PhotoFrame("ظل داخلي", "مزخرف", "تدرج ظل من الحواف للداخل", FrameKind.SHADOW_INNER),
        PhotoFrame("مقصوص الزوايا", "مزخرف", "ثماني الأضلاع بزوايا مقصوصة", FrameKind.CHAMFER),
        PhotoFrame("بولارويد", "كلاسيك", "حافة عريضة أسفل كصور فورية", FrameKind.POLAROID),
        PhotoFrame("شريط فيلم", "كلاسيك", "ثقوب فيلم على الجانبين", FrameKind.FILM),
        PhotoFrame("شريط سفلي", "كلاسيك", "شريط عريض أسفل وخط رفيع حولها", FrameKind.BOTTOM_BAND),
        // — جديد 4.3 —
        PhotoFrame("قوس علوي", "بسيط", "قوس نصف دائري أعلى وخط حولها", FrameKind.ARCH),
        PhotoFrame("بيضاوي", "بسيط", "إطار بيضاوي داخل الصورة", FrameKind.OVAL),
        PhotoFrame("موجي", "مزخرف", "حد موجي حول الصورة كلها", FrameKind.WAVE),
        PhotoFrame("متعرج", "مزخرف", "حد متعرج بأسنان مثلثة", FrameKind.ZIGZAG),
        PhotoFrame("شريط علوي", "كلاسيك", "شريط عريض أعلى وخط رفيع حولها", FrameKind.TOP_BAND),
        PhotoFrame("شريطان جانبيان", "كلاسيك", "شريطان عريضان على الجانبين", FrameKind.SIDE_BANDS),
        // — جديد 4.9 —
        PhotoFrame("زاوية عريضة", "بسيط", "خط عريض أسفل ويساراً فقط", FrameKind.HALF_FRAME),
        PhotoFrame("زوايا معينات", "زوايا", "معين مرسوم في كل زاوية", FrameKind.DIAMOND_CORNERS),
        PhotoFrame("زوايا دوائر", "زوايا", "دائرة مرسومة في كل زاوية", FrameKind.CIRCLE_CORNERS),
        PhotoFrame("حواف فقاعات", "مزخرف", "فقاعات صغيرة على الحواف كلها", FrameKind.BUBBLE_EDGE),
        PhotoFrame("شريط لاصق", "كلاسيك", "قطع شريط لاصق مائلة في الزوايا", FrameKind.TAPE_CORNERS),
        PhotoFrame("شريطان علوي وسفلي", "كلاسيك", "شريطان عريضان أعلى وأسفل", FrameKind.TOP_BOTTOM_BANDS),
        // — جديد 5.5 —
        PhotoFrame("خط سفلي عريض", "بسيط", "خط عريض أسفل الصورة فقط", FrameKind.BOTTOM_LINE),
        PhotoFrame("خطان جانبيان", "بسيط", "خطان عموديان على الجانبين فقط", FrameKind.SIDE_LINES),
        PhotoFrame("زوايا بريق", "زوايا", "بريق مرسوم في كل زاوية", FrameKind.SPARKLE_CORNERS),
        PhotoFrame("زوايا هلال", "زوايا", "هلال مرسوم في كل زاوية", FrameKind.MOON_CORNERS),
        PhotoFrame("قلوب على الحواف", "مزخرف", "قلوب صغيرة على الحواف كلها", FrameKind.HEART_EDGE),
        PhotoFrame("بولارويد علوي", "كلاسيك", "حافة عريضة أعلى كصور فورية مقلوبة", FrameKind.POLAROID_TOP),
        // — جديد 6.1 —
        PhotoFrame("داخلي مزدوج", "بسيط", "خطان رفيعان بعيدان عن الحافة", FrameKind.INNER_DOUBLE),
        PhotoFrame("زاويتان متقابلتان", "زوايا", "قوسا زاوية متقابلان فقط", FrameKind.DIAG_CORNERS),
        PhotoFrame("زوايا برق", "زوايا", "برق مرسوم في كل زاوية", FrameKind.BOLT_CORNERS),
        PhotoFrame("نجوم على الحواف", "مزخرف", "نجوم صغيرة على الحواف كلها", FrameKind.STAR_EDGE),
        PhotoFrame("إطار معرض", "كلاسيك", "حافة عريضة حول الصورة كلها كلوحات المعارض", FrameKind.GALLERY),
        PhotoFrame("بولارويد جانبي", "كلاسيك", "حافة عريضة يميناً كصور فورية جانبية", FrameKind.POLAROID_SIDE),
        // — جديد 6.7 —
        PhotoFrame("إطار مزاح", "بسيط", "مستطيل مزاح عن الحواف بمسافة غير متساوية", FrameKind.OFFSET),
        PhotoFrame("زوايا مستديرة", "زوايا", "أقواس مستديرة في الزوايا فقط", FrameKind.ROUNDED_CORNERS),
        PhotoFrame("زوايا ورقة", "زوايا", "ورقة مرسومة في كل زاوية", FrameKind.LEAF_CORNERS),
        PhotoFrame("معينات على الحواف", "مزخرف", "معينات صغيرة على الحواف كلها", FrameKind.DIAMOND_EDGE),
        PhotoFrame("شريط فيلم أفقي", "كلاسيك", "ثقوب فيلم أعلى وأسفل", FrameKind.FILM_HORIZONTAL),
        PhotoFrame("شريط سفلي مزدوج", "كلاسيك", "شريط سفلي عريض وخط رفيع فوقه", FrameKind.BOTTOM_DOUBLE_BAND)
    )

    val FRAME_COUNTS: Map<String, Int> by lazy {
        frames.groupingBy { it.category }.eachCount()
    }

    val STICKER_CATEGORIES = listOf("أشكال", "طبيعة", "علامات", "مرح")

    /** ترتيب القائمة هو رقم الشكل في رسم المحرر؛ أول ثمانية كما قبل 3.7. */
    val stickers: List<PhotoSticker> = listOf(
        PhotoSticker("قلب", "مرح"),
        PhotoSticker("نجمة", "أشكال"),
        PhotoSticker("سهم", "علامات"),
        PhotoSticker("دائرة", "أشكال"),
        PhotoSticker("مربع", "أشكال"),
        PhotoSticker("مثلث", "أشكال"),
        PhotoSticker("بريق", "علامات"),
        PhotoSticker("صح", "علامات"),
        PhotoSticker("معين", "أشكال"),
        PhotoSticker("سداسي", "أشكال"),
        PhotoSticker("خماسي", "أشكال"),
        PhotoSticker("حلقة", "أشكال"),
        PhotoSticker("هلال", "طبيعة"),
        PhotoSticker("شمس", "طبيعة"),
        PhotoSticker("سحابة", "طبيعة"),
        PhotoSticker("قطرة", "طبيعة"),
        PhotoSticker("برق", "طبيعة"),
        PhotoSticker("زهرة", "طبيعة"),
        PhotoSticker("ورقة", "طبيعة"),
        PhotoSticker("جبل", "طبيعة"),
        PhotoSticker("موجة", "طبيعة"),
        PhotoSticker("ابتسامة", "مرح"),
        PhotoSticker("غمزة", "مرح"),
        PhotoSticker("تاج", "مرح"),
        PhotoSticker("بالون", "مرح"),
        PhotoSticker("هدية", "مرح"),
        PhotoSticker("فقاعة كلام", "مرح"),
        PhotoSticker("تعجب", "علامات"),
        PhotoSticker("استفهام", "علامات"),
        PhotoSticker("خطأ", "علامات"),
        PhotoSticker("نغمة موسيقى", "مرح"),
        PhotoSticker("كاميرا", "مرح"),
        PhotoSticker("قوس قزح", "طبيعة"),
        PhotoSticker("زائد", "علامات"),
        // — جديد 4.3 (الترتيب = رقم الشكل في رسم المحرر) —
        PhotoSticker("ثماني", "أشكال"),
        PhotoSticker("هلال ونجمة", "أشكال"),
        PhotoSticker("موقع", "علامات"),
        PhotoSticker("شجرة", "طبيعة"),
        PhotoSticker("تفاحة", "طبيعة"),
        PhotoSticker("فراشة", "طبيعة"),
        PhotoSticker("ساعة", "مرح"),
        PhotoSticker("جرس", "مرح"),
        PhotoSticker("مصباح", "مرح"),
        PhotoSticker("مظلة", "مرح"),
        // — جديد 4.9 (الترتيب = رقم الشكل في رسم المحرر) —
        PhotoSticker("نجمة سداسية", "أشكال"),
        PhotoSticker("قلب في دائرة", "أشكال"),
        PhotoSticker("سمكة", "طبيعة"),
        PhotoSticker("غيمة مطر", "طبيعة"),
        PhotoSticker("قفل", "علامات"),
        PhotoSticker("مفتاح", "علامات"),
        PhotoSticker("منزل", "علامات"),
        PhotoSticker("صاروخ", "مرح"),
        PhotoSticker("كوب قهوة", "مرح"),
        PhotoSticker("نظارة", "مرح"),
        // — جديد 5.5 (الترتيب = رقم الشكل في رسم المحرر) —
        PhotoSticker("نجمة ثمانية", "أشكال"),
        PhotoSticker("ماسة", "أشكال"),
        PhotoSticker("صنوبر", "طبيعة"),
        PhotoSticker("نخلة", "طبيعة"),
        PhotoSticker("توليب", "طبيعة"),
        PhotoSticker("درع", "علامات"),
        PhotoSticker("سهم دائري", "علامات"),
        PhotoSticker("طائرة ورقية", "مرح"),
        PhotoSticker("قبعة", "مرح"),
        PhotoSticker("ميدالية", "مرح"),
        // — جديد 6.1 (الترتيب = رقم الشكل في رسم المحرر) —
        PhotoSticker("شبه منحرف", "أشكال"),
        PhotoSticker("بيضاوي", "أشكال"),
        PhotoSticker("بركان", "طبيعة"),
        PhotoSticker("ندفة ثلج", "طبيعة"),
        PhotoSticker("فطر", "طبيعة"),
        PhotoSticker("تنبيه", "علامات"),
        PhotoSticker("نسبة مئوية", "علامات"),
        PhotoSticker("كعكة", "مرح"),
        PhotoSticker("سماعات", "مرح"),
        PhotoSticker("كرة", "مرح"),
        // — جديد 6.7 (الترتيب = رقم الشكل في رسم المحرر) —
        PhotoSticker("سباعي", "أشكال"),
        PhotoSticker("نصف دائرة", "أشكال"),
        PhotoSticker("عصفور", "طبيعة"),
        PhotoSticker("عباد الشمس", "طبيعة"),
        PhotoSticker("بوصلة", "علامات"),
        PhotoSticker("هاتف", "علامات"),
        PhotoSticker("ساعة رملية", "علامات"),
        PhotoSticker("غيتار", "مرح"),
        PhotoSticker("كتاب", "مرح"),
        PhotoSticker("قلم رصاص", "مرح")
    )

    val STICKER_COUNTS: Map<String, Int> by lazy {
        stickers.groupingBy { it.category }.eachCount()
    }

    val TEXT_CATEGORIES = listOf("عناوين", "بارز", "هادئ", "ترجمة")

    private fun argb(a: Int, r: Int, g: Int, b: Int): Int =
        (a shl 24) or (r shl 16) or (g shl 8) or b

    val textStyles: List<PhotoTextStyle> = listOf(
        PhotoTextStyle("عنوان أبيض", "عناوين", "cairo_bold",
            argb(255, 255, 255, 255), 0.11f),
        PhotoTextStyle("عنوان برتقالي", "عناوين", "cairo_bold",
            argb(255, 249, 115, 22), 0.11f, argb(255, 60, 25, 0), 0.05f),
        PhotoTextStyle("عنوان عريض", "عناوين", "system_bold",
            argb(255, 255, 247, 237), 0.13f, argb(255, 20, 16, 12), 0.09f),
        PhotoTextStyle("عنوان مائل", "عناوين", "cairo_italic",
            argb(255, 255, 255, 255), 0.10f, shadow = true, skew = -0.18f),
        PhotoTextStyle("عنوان كلاسيكي", "عناوين", "serif_bold",
            argb(255, 254, 243, 199), 0.105f, argb(255, 69, 26, 3), 0.05f),
        PhotoTextStyle("نيون وردي", "بارز", "cairo_bold",
            argb(255, 236, 72, 153), 0.10f, argb(255, 255, 255, 255), 0.10f),
        PhotoTextStyle("أصفر صارخ", "بارز", "system_bold",
            argb(255, 250, 204, 21), 0.105f, argb(255, 0, 0, 0), 0.11f),
        PhotoTextStyle("أحمر إنذار", "بارز", "cairo_bold",
            argb(255, 239, 68, 68), 0.10f, argb(255, 255, 255, 255), 0.08f),
        PhotoTextStyle("أخضر نعناعي", "بارز", "cairo_bold",
            argb(255, 52, 211, 153), 0.095f, argb(255, 2, 44, 34), 0.07f),
        PhotoTextStyle("أزرق سماوي", "بارز", "roboto_bold",
            argb(255, 56, 189, 248), 0.10f, argb(255, 8, 47, 73), 0.08f),
        PhotoTextStyle("هادئ أبيض", "هادئ", "cairo",
            argb(255, 255, 255, 255), 0.07f, shadow = true),
        PhotoTextStyle("هادئ كريمي", "هادئ", "serif",
            argb(255, 255, 251, 235), 0.075f, shadow = true),
        PhotoTextStyle("هادئ رمادي", "هادئ", "system",
            argb(255, 231, 229, 228), 0.07f, shadow = false),
        PhotoTextStyle("هادئ مائل", "هادئ", "serif_italic",
            argb(255, 254, 249, 195), 0.08f, shadow = true, skew = -0.14f),
        PhotoTextStyle("هادئ صغير", "هادئ", "cairo",
            argb(255, 201, 184, 166), 0.055f, shadow = false),
        PhotoTextStyle("ترجمة كلاسيكية", "ترجمة", "cairo_bold",
            argb(255, 255, 255, 255), 0.065f,
            bgColor = argb(170, 0, 0, 0), shadow = false),
        PhotoTextStyle("ترجمة برتقالية", "ترجمة", "cairo_bold",
            argb(255, 255, 255, 255), 0.065f,
            bgColor = argb(210, 234, 88, 12), shadow = false),
        PhotoTextStyle("ترجمة فاتحة", "ترجمة", "cairo_bold",
            argb(255, 28, 25, 23), 0.065f,
            bgColor = argb(215, 255, 247, 237), shadow = false),
        PhotoTextStyle("ترجمة صفراء", "ترجمة", "system_bold",
            argb(255, 254, 240, 138), 0.065f,
            bgColor = argb(180, 0, 0, 0), shadow = false),
        PhotoTextStyle("ترجمة أحادية", "ترجمة", "monospace_bold",
            argb(255, 187, 247, 208), 0.06f,
            bgColor = argb(190, 5, 46, 22), shadow = false),
        // — جديد 4.3 —
        PhotoTextStyle("عنوان ذهبي", "عناوين", "serif_bold",
            argb(255, 245, 197, 66), 0.115f, argb(255, 66, 38, 0), 0.06f),
        PhotoTextStyle("عنوان أخضر", "عناوين", "roboto_bold",
            argb(255, 74, 222, 128), 0.11f, argb(255, 5, 46, 22), 0.07f),
        PhotoTextStyle("بنفسجي صارخ", "بارز", "cairo_bold",
            argb(255, 167, 139, 250), 0.10f, argb(255, 255, 255, 255), 0.09f),
        PhotoTextStyle("ليموني", "بارز", "system_bold",
            argb(255, 190, 242, 100), 0.105f, argb(255, 26, 46, 5), 0.10f),
        PhotoTextStyle("هادئ أزرق", "هادئ", "system",
            argb(255, 191, 219, 254), 0.07f, shadow = false),
        PhotoTextStyle("هادئ وردي", "هادئ", "cairo",
            argb(255, 251, 207, 232), 0.075f, shadow = true),
        PhotoTextStyle("ترجمة زرقاء", "ترجمة", "cairo_bold",
            argb(255, 255, 255, 255), 0.065f,
            bgColor = argb(205, 29, 78, 216), shadow = false),
        PhotoTextStyle("ترجمة ذهبية داكنة", "ترجمة", "serif_bold",
            argb(255, 253, 224, 71), 0.065f,
            bgColor = argb(195, 20, 16, 12), shadow = false),
        // — جديد 4.9: اثنان لكل تصنيف —
        PhotoTextStyle("عنوان سماوي كلاسيكي", "عناوين", "serif_bold",
            argb(255, 125, 211, 252), 0.11f, argb(255, 8, 47, 73), 0.06f),
        PhotoTextStyle("عنوان وردي مائل", "عناوين", "cairo_italic",
            argb(255, 249, 168, 212), 0.115f, argb(255, 80, 7, 36), 0.05f,
            skew = -0.16f),
        PhotoTextStyle("برتقالي ناري", "بارز", "system_bold",
            argb(255, 251, 146, 60), 0.12f, argb(255, 67, 20, 7), 0.10f),
        PhotoTextStyle("أبيض بحد سميك", "بارز", "cairo_bold",
            argb(255, 255, 255, 255), 0.105f, argb(255, 0, 0, 0), 0.14f),
        PhotoTextStyle("هادئ ذهبي مائل", "هادئ", "serif_italic",
            argb(255, 253, 224, 71), 0.08f, shadow = true, skew = -0.12f),
        PhotoTextStyle("هادئ أخضر", "هادئ", "cairo",
            argb(255, 187, 247, 208), 0.072f, shadow = false),
        PhotoTextStyle("ترجمة خضراء", "ترجمة", "cairo_bold",
            argb(255, 255, 255, 255), 0.065f,
            bgColor = argb(205, 21, 101, 52), shadow = false),
        PhotoTextStyle("ترجمة وردية داكنة", "ترجمة", "cairo_bold",
            argb(255, 251, 207, 232), 0.065f,
            bgColor = argb(200, 80, 7, 36), shadow = false),
        // — جديد 5.5: اثنان لكل تصنيف —
        PhotoTextStyle("عنوان فيروزي", "عناوين", "roboto_bold",
            argb(255, 45, 212, 191), 0.11f, argb(255, 19, 78, 94), 0.07f),
        PhotoTextStyle("عنوان أحمر كلاسيكي", "عناوين", "serif_bold",
            argb(255, 248, 113, 113), 0.115f, argb(255, 69, 10, 10), 0.06f),
        PhotoTextStyle("أزرق كهربائي", "بارز", "system_bold",
            argb(255, 59, 130, 246), 0.115f, argb(255, 255, 255, 255), 0.10f),
        PhotoTextStyle("أسود بحد أبيض", "بارز", "cairo_bold",
            argb(255, 12, 10, 9), 0.11f, argb(255, 255, 255, 255), 0.13f),
        PhotoTextStyle("هادئ لافندر", "هادئ", "cairo",
            argb(255, 221, 214, 254), 0.074f, shadow = true),
        PhotoTextStyle("هادئ برتقالي مائل", "هادئ", "serif_italic",
            argb(255, 254, 215, 170), 0.082f, shadow = true, skew = -0.13f),
        PhotoTextStyle("ترجمة بنفسجية", "ترجمة", "cairo_bold",
            argb(255, 255, 255, 255), 0.065f,
            bgColor = argb(205, 109, 40, 217), shadow = false),
        PhotoTextStyle("ترجمة فيروزية داكنة", "ترجمة", "monospace_bold",
            argb(255, 153, 246, 228), 0.062f,
            bgColor = argb(200, 19, 78, 94), shadow = false),
        // — جديد 6.1: اثنان لكل تصنيف —
        PhotoTextStyle("عنوان بني كلاسيكي", "عناوين", "serif_bold",
            argb(255, 254, 243, 199), 0.112f, argb(255, 92, 45, 12), 0.075f),
        PhotoTextStyle("عنوان أبيض مائل عريض", "عناوين", "cairo_italic",
            argb(255, 255, 255, 255), 0.12f, argb(255, 12, 10, 9), 0.07f,
            skew = -0.20f),
        PhotoTextStyle("فيروزي بارز", "بارز", "roboto_bold",
            argb(255, 45, 212, 191), 0.11f, argb(255, 4, 47, 46), 0.11f),
        PhotoTextStyle("أصفر بحد بنفسجي", "بارز", "system_bold",
            argb(255, 250, 204, 21), 0.108f, argb(255, 76, 29, 149), 0.12f),
        PhotoTextStyle("هادئ بني", "هادئ", "serif",
            argb(255, 231, 199, 166), 0.076f, shadow = false),
        PhotoTextStyle("هادئ سماوي مائل", "هادئ", "serif_italic",
            argb(255, 186, 230, 253), 0.084f, shadow = true, skew = -0.15f),
        PhotoTextStyle("ترجمة حمراء", "ترجمة", "cairo_bold",
            argb(255, 255, 255, 255), 0.065f,
            bgColor = argb(205, 185, 28, 28), shadow = false),
        PhotoTextStyle("ترجمة ذهبية فاتحة", "ترجمة", "cairo_bold",
            argb(255, 28, 25, 23), 0.064f,
            bgColor = argb(215, 245, 197, 66), shadow = false),
        // — جديد 6.7: اثنان لكل تصنيف —
        PhotoTextStyle("عنوان قرمزي كلاسيكي", "عناوين", "serif_bold",
            argb(255, 220, 38, 38), 0.118f, argb(255, 69, 10, 10), 0.065f),
        PhotoTextStyle("عنوان أخضر مائل عريض", "عناوين", "cairo_italic",
            argb(255, 74, 222, 128), 0.122f, argb(255, 5, 46, 22), 0.07f,
            skew = -0.19f),
        PhotoTextStyle("برتقالي بحد أزرق", "بارز", "system_bold",
            argb(255, 251, 146, 60), 0.11f, argb(255, 30, 58, 138), 0.12f),
        PhotoTextStyle("وردي بحد أخضر داكن", "بارز", "cairo_bold",
            argb(255, 244, 114, 182), 0.107f, argb(255, 6, 78, 59), 0.115f),
        PhotoTextStyle("هادئ قرمزي", "هادئ", "serif",
            argb(255, 254, 202, 202), 0.078f, shadow = false),
        PhotoTextStyle("هادئ أخضر مائل", "هادئ", "serif_italic",
            argb(255, 167, 243, 208), 0.086f, shadow = true, skew = -0.11f),
        PhotoTextStyle("ترجمة برتقالية داكنة", "ترجمة", "cairo_bold",
            argb(255, 255, 255, 255), 0.066f,
            bgColor = argb(210, 194, 65, 12), shadow = false),
        PhotoTextStyle("ترجمة سماوية فاتحة", "ترجمة", "cairo_bold",
            argb(255, 12, 40, 60), 0.063f,
            bgColor = argb(215, 186, 230, 253), shadow = false)
    )

    val TEXT_COUNTS: Map<String, Int> by lazy {
        textStyles.groupingBy { it.category }.eachCount()
    }

    // ---------- كولاج 4.3: تخطيطات وخلفيات (نقي قابل للاختبار) ----------

    data class CollageLayout(val name: String, val desc: String)

    /** أول خمسة كما قبل 4.3 بنفس الترتيب والهندسة. */
    val collageLayouts: List<CollageLayout> = listOf(
        CollageLayout("شبكة", "خلايا متساوية في صفوف"),
        CollageLayout("أفقي", "أعمدة متساوية جنباً إلى جنب"),
        CollageLayout("عمودي", "صفوف متساوية فوق بعضها"),
        CollageLayout("كبيرة + صغار", "صورة كبيرة يميناً وصغار يساراً"),
        CollageLayout("فسيفساء", "كبيرة أعلى والباقي أسفلها"),
        CollageLayout("أعمدة متفاوتة", "أعمدة بعروض مختلفة متناوبة"),
        CollageLayout("صفوف متفاوتة", "صفوف بارتفاعات مختلفة متناوبة"),
        CollageLayout("كبيرة أسفل", "كبيرة أسفل والباقي فوقها"),
        CollageLayout("شبكة طولية", "خلايا تُملأ عموداً بعد عمود"),
        CollageLayout("كبيرة يسار وشبكة", "كبيرة يساراً وشبكة صغار يميناً"),
        // — جديد 4.9 —
        CollageLayout("صف علوي وشبكة", "صورتان أعلى والباقي شبكة أسفل"),
        CollageLayout("عمود أيمن وشبكة", "عمود عريض يميناً وشبكة يساراً"),
        CollageLayout("شريط وسطي", "كبيرة في الوسط وصغار فوقها وتحتها"),
        CollageLayout("عمودان متفاوتان", "عمود عريض وعمود ضيق مكدّسان"),
        // — جديد 5.5 —
        CollageLayout("صف سفلي وشبكة", "شبكة أعلى وصورتان أسفل"),
        CollageLayout("عمود أيسر وشبكة", "عمود عريض يساراً وشبكة يميناً"),
        CollageLayout("ثلاثة أعمدة متفاوتة", "أعمدة بعروض متناقصة مكدّسة"),
        CollageLayout("ثلاثة صفوف متفاوتة", "صفوف بارتفاعات متناقصة"),
        // — جديد 6.1 —
        CollageLayout("كبيرة وسط وشبكة", "كبيرة في الوسط وصغار مكدّسة على جانبيها"),
        CollageLayout("صفان متفاوتان", "صف علوي أعرض وصف سفلي أضيق"),
        CollageLayout("شريط جانبي وسطي", "شريط عمودي في الوسط وصغار على جانبيه"),
        CollageLayout("زاوية كبيرة وشبكة", "كبيرة أسفل يميناً وصغار فوقها ويسارها"),
        // — جديد 6.7 —
        CollageLayout("كبيرة أعلى يسار وشبكة", "كبيرة أعلى يساراً وصغار يمينها وأسفلها"),
        CollageLayout("صفوف متناوبة العرض", "صفوف تنقسم بعرض متناوب بين صورتين"),
        CollageLayout("أعمدة متناوبة الارتفاع", "أعمدة تنقسم بارتفاع متناوب بين صورتين"),
        CollageLayout("صفان معكوسان", "صف علوي متناقص العرض وسفلي متزايد")
    )

    /**
     * خلايا [count] صورة (2..6) بتخطيط [layout]، إحداثيات نسبية
     * [left, top, right, bottom] في 0..1: بلا تداخل وتغطي اللوحة
     * كاملة، فيرسمها الكولاج معاينةً وحفظاً بنفس الحساب.
     */
    fun collageCells(layout: Int, count: Int): List<FloatArray> {
        if (count <= 0) return emptyList()
        val cells = mutableListOf<FloatArray>()
        fun cell(l: Float, t: Float, r: Float, b: Float) {
            cells.add(floatArrayOf(l, t, r, b))
        }
        fun gridIn(l: Float, t: Float, r: Float, b: Float, n: Int, start: Int) {
            // شبكة داخل مستطيل: الصف الأخير يتمدد ليملأ العرض
            val cols = when (n) { 1 -> 1; 2, 3, 4 -> 2; else -> 3 }
            val rows = (n + cols - 1) / cols
            val ch = (b - t) / rows
            for (i in 0 until n) {
                val row = i / cols; val col = i % cols
                val inRow = minOf(cols, n - row * cols)
                val cw = (r - l) / inRow
                cell(l + col * cw, t + row * ch,
                    l + (col + 1) * cw, t + (row + 1) * ch)
            }
            check(cells.size == start + n)
        }
        when (layout) {
            1 -> for (i in 0 until count) {
                val cw = 1f / count
                cell(i * cw, 0f, (i + 1) * cw, 1f)
            }
            2 -> for (i in 0 until count) {
                val ch = 1f / count
                cell(0f, i * ch, 1f, (i + 1) * ch)
            }
            3 -> {
                if (count == 1) cell(0f, 0f, 1f, 1f) else {
                    val bigW = 0.62f
                    cell(1f - bigW, 0f, 1f, 1f)
                    val smallH = 1f / (count - 1)
                    for (i in 1 until count) {
                        cell(0f, (i - 1) * smallH, 1f - bigW, i * smallH)
                    }
                }
            }
            4 -> {
                if (count <= 2) {
                    val cw = 1f / count
                    for (i in 0 until count) cell(i * cw, 0f, (i + 1) * cw, 1f)
                } else {
                    val topH = 0.58f
                    cell(0f, 0f, 1f, topH)
                    gridIn(0f, topH, 1f, 1f, count - 1, 1)
                }
            }
            5, 6 -> {
                val weights = floatArrayOf(1.9f, 0.6f, 1.3f, 0.6f, 1.6f, 0.7f)
                    .copyOf(count)
                val total = weights.sum()
                var pos = 0f
                for (i in 0 until count) {
                    val next = if (i == count - 1) 1f else pos + weights[i] / total
                    if (layout == 5) cell(pos, 0f, next, 1f)
                    else cell(0f, pos, 1f, next)
                    pos = next
                }
            }
            7 -> {
                if (count == 1) cell(0f, 0f, 1f, 1f) else {
                    val topH = 0.42f
                    cell(0f, topH, 1f, 1f) // الأولى هي الكبيرة أسفل
                    val rest = count - 1
                    if (rest == 1) cell(0f, 0f, 1f, topH)
                    else {
                        // الباقي شبكة فوقها؛ تُبنى بعد الكبيرة بترتيب الصور
                        val before = cells.size
                        gridIn(0f, 0f, 1f, topH, rest, before)
                    }
                }
            }
            8 -> {
                // شبكة طولية: تُملأ عموداً بعد عمود والعمود الأخير يتمدد
                val rows = when (count) { 1 -> 1; 2, 3, 4 -> 2; else -> 3 }
                val cols = (count + rows - 1) / rows
                val cw = 1f / cols
                for (i in 0 until count) {
                    val col = i / rows; val row = i % rows
                    val inCol = minOf(rows, count - col * rows)
                    val ch = 1f / inCol
                    cell(col * cw, row * ch, (col + 1) * cw, (row + 1) * ch)
                }
            }
            9 -> {
                if (count == 1) cell(0f, 0f, 1f, 1f) else {
                    val bigW = 0.55f
                    cell(0f, 0f, bigW, 1f)
                    gridIn(bigW, 0f, 1f, 1f, count - 1, 1)
                }
            }
            10 -> {
                if (count <= 2) {
                    val cw = 1f / count
                    for (i in 0 until count) cell(i * cw, 0f, (i + 1) * cw, 1f)
                } else {
                    val topH = 0.45f
                    cell(0f, 0f, 0.5f, topH); cell(0.5f, 0f, 1f, topH)
                    gridIn(0f, topH, 1f, 1f, count - 2, 2)
                }
            }
            11 -> {
                if (count == 1) cell(0f, 0f, 1f, 1f) else {
                    val colW = 0.42f
                    cell(1f - colW, 0f, 1f, 1f)
                    gridIn(0f, 0f, 1f - colW, 1f, count - 1, 1)
                }
            }
            12 -> {
                if (count <= 2) {
                    val ch = 1f / count
                    for (i in 0 until count) cell(0f, i * ch, 1f, (i + 1) * ch)
                } else {
                    val topH = 0.28f; val midB = 0.72f
                    val rest = count - 1
                    val topN = (rest + 1) / 2; val botN = rest - topN
                    cell(0f, topH, 1f, midB) // الأولى هي الشريط الوسطي
                    for (i in 0 until topN) {
                        val cw = 1f / topN
                        cell(i * cw, 0f, (i + 1) * cw, topH)
                    }
                    for (i in 0 until botN) {
                        val cw = 1f / botN
                        cell(i * cw, midB, (i + 1) * cw, 1f)
                    }
                }
            }
            13 -> {
                if (count == 1) cell(0f, 0f, 1f, 1f) else {
                    val wideW = 0.62f
                    val wideN = (count + 1) / 2; val narrowN = count - wideN
                    for (i in 0 until wideN) {
                        val ch = 1f / wideN
                        cell(0f, i * ch, wideW, (i + 1) * ch)
                    }
                    for (i in 0 until narrowN) {
                        val ch = 1f / narrowN
                        cell(wideW, i * ch, 1f, (i + 1) * ch)
                    }
                }
            }
            14 -> {
                if (count <= 2) {
                    val cw = 1f / count
                    for (i in 0 until count) cell(i * cw, 0f, (i + 1) * cw, 1f)
                } else {
                    val botT = 0.55f
                    gridIn(0f, 0f, 1f, botT, count - 2, 0)
                    cell(0f, botT, 0.5f, 1f); cell(0.5f, botT, 1f, 1f)
                }
            }
            15 -> {
                if (count == 1) cell(0f, 0f, 1f, 1f) else {
                    val colW = 0.42f
                    cell(0f, 0f, colW, 1f)
                    gridIn(colW, 0f, 1f, 1f, count - 1, 1)
                }
            }
            16, 17 -> {
                // ثلاثة أعمدة/صفوف بعروض متناقصة؛ عند صورتين عمودان
                val widths = if (count <= 2) floatArrayOf(0.62f, 0.38f)
                    else floatArrayOf(0.5f, 0.3f, 0.2f)
                val groups = widths.size
                val per = IntArray(groups) { g ->
                    count / groups + if (g < count % groups) 1 else 0
                }
                var pos = 0f; var idx = 0
                for (g in 0 until groups) {
                    val next = if (g == groups - 1) 1f else pos + widths[g]
                    val n = per[g]
                    for (i in 0 until n) {
                        val a = i.toFloat() / n; val b = (i + 1).toFloat() / n
                        if (layout == 16) cell(pos, a, next, b)
                        else cell(a, pos, b, next)
                        idx++
                    }
                    pos = next
                }
                check(idx == count)
            }
            18, 20 -> {
                // كبيرة/شريط في الوسط وصغار مكدّسة على الجانبين؛
                // عند صورتين عمودان متفاوتان (الوسط لا يُغطى بمستطيلين)
                if (count == 1) cell(0f, 0f, 1f, 1f)
                else if (count == 2) {
                    cell(0f, 0f, 0.62f, 1f); cell(0.62f, 0f, 1f, 1f)
                } else {
                    val half = if (layout == 18) 0.23f else 0.14f
                    cell(0.5f - half, 0f, 0.5f + half, 1f)
                    val rest = count - 1
                    val leftN = (rest + 1) / 2; val rightN = rest - leftN
                    for (i in 0 until leftN) {
                        val ch = 1f / leftN
                        cell(0f, i * ch, 0.5f - half, (i + 1) * ch)
                    }
                    for (i in 0 until rightN) {
                        val ch = 1f / rightN
                        cell(0.5f + half, i * ch, 1f, (i + 1) * ch)
                    }
                }
            }
            19 -> {
                if (count == 1) { cell(0f, 0f, 1f, 1f); return cells }
                // صفان بارتفاعين متفاوتين، العلوي يأخذ الصورة الزائدة
                val topH = 0.62f
                val topN = (count + 1) / 2; val botN = count - topN
                for (i in 0 until topN) {
                    val cw = 1f / topN
                    cell(i * cw, 0f, (i + 1) * cw, topH)
                }
                for (i in 0 until botN) {
                    val cw = 1f / botN
                    cell(i * cw, topH, (i + 1) * cw, 1f)
                }
            }
            21 -> {
                if (count <= 2) {
                    val cw = 1f / count
                    for (i in 0 until count) cell(i * cw, 0f, (i + 1) * cw, 1f)
                } else {
                    val split = 0.42f
                    cell(split, split, 1f, 1f) // الأولى هي الكبيرة
                    val rest = count - 1
                    val topN = (rest + 1) / 2; val leftN = rest - topN
                    for (i in 0 until topN) {
                        val cw = 1f / topN
                        cell(i * cw, 0f, (i + 1) * cw, split)
                    }
                    for (i in 0 until leftN) {
                        val ch = (1f - split) / leftN
                        cell(0f, split + i * ch, split, split + (i + 1) * ch)
                    }
                }
            }
            22 -> {
                if (count <= 2) {
                    val cw = 1f / count
                    for (i in 0 until count) cell(i * cw, 0f, (i + 1) * cw, 1f)
                } else {
                    val split = 0.42f
                    cell(0f, 0f, 1f - split, 1f - split) // الأولى هي الكبيرة
                    val rest = count - 1
                    val rightN = (rest + 1) / 2; val botN = rest - rightN
                    for (i in 0 until rightN) {
                        val ch = 1f / rightN
                        cell(1f - split, i * ch, 1f, (i + 1) * ch)
                    }
                    for (i in 0 until botN) {
                        val cw = (1f - split) / botN
                        cell(i * cw, 1f - split, (i + 1) * cw, 1f)
                    }
                }
            }
            23 -> {
                // صفوف من صورتين بعرض متناوب، والأخيرة وحيدة تتمدد
                val rows = (count + 1) / 2
                var idx = 0
                for (row in 0 until rows) {
                    val t = row.toFloat() / rows; val b = (row + 1).toFloat() / rows
                    val n = minOf(2, count - idx)
                    if (n == 1) cell(0f, t, 1f, b) else {
                        val split = if (row % 2 == 0) 0.68f else 0.32f
                        cell(0f, t, split, b); cell(split, t, 1f, b)
                    }
                    idx += n
                }
                check(idx == count)
            }
            24 -> {
                // أعمدة من صورتين بارتفاع متناوب، والأخيرة وحيدة تتمدد
                val cols = (count + 1) / 2
                var idx = 0
                for (col in 0 until cols) {
                    val l = col.toFloat() / cols; val r = (col + 1).toFloat() / cols
                    val n = minOf(2, count - idx)
                    if (n == 1) cell(l, 0f, r, 1f) else {
                        val split = if (col % 2 == 0) 0.68f else 0.32f
                        cell(l, 0f, r, split); cell(l, split, r, 1f)
                    }
                    idx += n
                }
                check(idx == count)
            }
            25 -> {
                if (count == 1) { cell(0f, 0f, 1f, 1f); return cells }
                // صف علوي بعروض متناقصة وسفلي بعروض متزايدة
                val topN = (count + 1) / 2; val botN = count - topN
                var pos = 0f
                val topTotal = (topN * (topN + 1) / 2).toFloat()
                for (i in 0 until topN) {
                    val next = if (i == topN - 1) 1f
                        else pos + (topN - i) / topTotal
                    cell(pos, 0f, next, 0.5f); pos = next
                }
                pos = 0f
                val botTotal = (botN * (botN + 1) / 2).toFloat()
                for (i in 0 until botN) {
                    val next = if (i == botN - 1) 1f
                        else pos + (i + 1) / botTotal
                    cell(pos, 0.5f, next, 1f); pos = next
                }
            }
            else -> gridIn(0f, 0f, 1f, 1f, count, 0)
        }
        return cells
    }

    enum class CollageBgKind { SOLID, GRADIENT, DOTS, STRIPES, CHECKER, DIAGONAL }

    data class CollageBackground(
        val name: String, val kind: CollageBgKind,
        val colorA: Int, val colorB: Int = colorA
    )

    /**
     * خلفيات الكولاج: ألوان اللوحة الاثنا عشر كما قبل 4.3 أولاً
     * (الأبيض افتراضياً)، ثم متدرجات ومزخرفات مرسومة داخل التطبيق.
     */
    val collageBackgrounds: List<CollageBackground> = listOf(
        CollageBackground("أبيض", CollageBgKind.SOLID, argb(255, 255, 255, 255)),
        CollageBackground("أسود", CollageBgKind.SOLID, argb(255, 0, 0, 0)),
        CollageBackground("برتقالي", CollageBgKind.SOLID, argb(255, 249, 115, 22)),
        CollageBackground("أحمر", CollageBgKind.SOLID, argb(255, 239, 68, 68)),
        CollageBackground("كهرماني", CollageBgKind.SOLID, argb(255, 245, 158, 11)),
        CollageBackground("أخضر", CollageBgKind.SOLID, argb(255, 34, 197, 94)),
        CollageBackground("سماوي", CollageBgKind.SOLID, argb(255, 6, 182, 212)),
        CollageBackground("أزرق", CollageBgKind.SOLID, argb(255, 59, 130, 246)),
        CollageBackground("بنفسجي", CollageBgKind.SOLID, argb(255, 139, 92, 246)),
        CollageBackground("وردي", CollageBgKind.SOLID, argb(255, 236, 72, 153)),
        CollageBackground("رمادي", CollageBgKind.SOLID, argb(255, 120, 113, 108)),
        CollageBackground("بني", CollageBgKind.SOLID, argb(255, 124, 45, 18)),
        CollageBackground("غروب متدرج", CollageBgKind.GRADIENT,
            argb(255, 249, 115, 22), argb(255, 190, 24, 93)),
        CollageBackground("بحر متدرج", CollageBgKind.GRADIENT,
            argb(255, 6, 182, 212), argb(255, 30, 64, 175)),
        CollageBackground("غابة متدرجة", CollageBgKind.GRADIENT,
            argb(255, 74, 222, 128), argb(255, 20, 83, 45)),
        CollageBackground("ليل متدرج", CollageBgKind.GRADIENT,
            argb(255, 76, 29, 149), argb(255, 15, 10, 30)),
        CollageBackground("وردي متدرج", CollageBgKind.GRADIENT,
            argb(255, 251, 207, 232), argb(255, 219, 39, 119)),
        CollageBackground("ذهبي متدرج", CollageBgKind.GRADIENT,
            argb(255, 253, 224, 71), argb(255, 180, 83, 9)),
        CollageBackground("سماء متدرجة", CollageBgKind.GRADIENT,
            argb(255, 186, 230, 253), argb(255, 37, 99, 235)),
        CollageBackground("عنبي متدرج", CollageBgKind.GRADIENT,
            argb(255, 192, 132, 252), argb(255, 88, 28, 135)),
        CollageBackground("نقاط كريمية", CollageBgKind.DOTS,
            argb(255, 255, 247, 237), argb(255, 249, 115, 22)),
        CollageBackground("خطوط داكنة", CollageBgKind.STRIPES,
            argb(255, 28, 25, 23), argb(255, 68, 64, 60)),
        CollageBackground("مربعات رمادية", CollageBgKind.CHECKER,
            argb(255, 245, 245, 244), argb(255, 214, 211, 209)),
        CollageBackground("مائل برتقالي", CollageBgKind.DIAGONAL,
            argb(255, 255, 237, 213), argb(255, 251, 146, 60)),
        // — جديد 4.9 —
        CollageBackground("مرجاني متدرج", CollageBgKind.GRADIENT,
            argb(255, 251, 146, 60), argb(255, 225, 29, 72)),
        CollageBackground("فيروزي متدرج", CollageBgKind.GRADIENT,
            argb(255, 45, 212, 191), argb(255, 19, 78, 94)),
        CollageBackground("خوخي متدرج", CollageBgKind.GRADIENT,
            argb(255, 254, 215, 170), argb(255, 244, 114, 182)),
        CollageBackground("فحمي متدرج", CollageBgKind.GRADIENT,
            argb(255, 87, 83, 78), argb(255, 12, 10, 9)),
        CollageBackground("نقاط ليلية", CollageBgKind.DOTS,
            argb(255, 23, 18, 38), argb(255, 250, 204, 21)),
        CollageBackground("خطوط وردية", CollageBgKind.STRIPES,
            argb(255, 253, 242, 248), argb(255, 249, 168, 212)),
        CollageBackground("مربعات خضراء", CollageBgKind.CHECKER,
            argb(255, 240, 253, 244), argb(255, 134, 239, 172)),
        CollageBackground("مائل أزرق", CollageBgKind.DIAGONAL,
            argb(255, 239, 246, 255), argb(255, 96, 165, 250)),
        // — جديد 5.5 —
        CollageBackground("أرجواني وردي متدرج", CollageBgKind.GRADIENT,
            argb(255, 168, 85, 247), argb(255, 236, 72, 153)),
        CollageBackground("فيروزي أخضر متدرج", CollageBgKind.GRADIENT,
            argb(255, 20, 184, 166), argb(255, 22, 101, 52)),
        CollageBackground("أحمر برتقالي متدرج", CollageBgKind.GRADIENT,
            argb(255, 220, 38, 38), argb(255, 249, 115, 22)),
        CollageBackground("أزرق بنفسجي متدرج", CollageBgKind.GRADIENT,
            argb(255, 37, 99, 235), argb(255, 124, 58, 237)),
        CollageBackground("نقاط وردية", CollageBgKind.DOTS,
            argb(255, 253, 242, 248), argb(255, 219, 39, 119)),
        CollageBackground("خطوط خضراء", CollageBgKind.STRIPES,
            argb(255, 240, 253, 244), argb(255, 74, 222, 128)),
        CollageBackground("مربعات زرقاء", CollageBgKind.CHECKER,
            argb(255, 239, 246, 255), argb(255, 147, 197, 253)),
        CollageBackground("مائل وردي", CollageBgKind.DIAGONAL,
            argb(255, 255, 241, 242), argb(255, 244, 114, 182)),
        // — جديد 6.1 —
        CollageBackground("شفق متدرج", CollageBgKind.GRADIENT,
            argb(255, 49, 46, 129), argb(255, 249, 115, 22)),
        CollageBackground("نعناع متدرج", CollageBgKind.GRADIENT,
            argb(255, 167, 243, 208), argb(255, 15, 118, 110)),
        CollageBackground("رمل متدرج", CollageBgKind.GRADIENT,
            argb(255, 254, 243, 199), argb(255, 146, 64, 14)),
        CollageBackground("توت متدرج", CollageBgKind.GRADIENT,
            argb(255, 219, 39, 119), argb(255, 80, 7, 36)),
        CollageBackground("نقاط زرقاء", CollageBgKind.DOTS,
            argb(255, 239, 246, 255), argb(255, 37, 99, 235)),
        CollageBackground("خطوط بنفسجية", CollageBgKind.STRIPES,
            argb(255, 245, 243, 255), argb(255, 167, 139, 250)),
        CollageBackground("مربعات وردية", CollageBgKind.CHECKER,
            argb(255, 253, 242, 248), argb(255, 249, 168, 212)),
        CollageBackground("مائل أخضر", CollageBgKind.DIAGONAL,
            argb(255, 240, 253, 244), argb(255, 34, 197, 94)),
        // — جديد 6.7 —
        CollageBackground("ليموني متدرج", CollageBgKind.GRADIENT,
            argb(255, 190, 242, 100), argb(255, 21, 128, 61)),
        CollageBackground("وردي برتقالي متدرج", CollageBgKind.GRADIENT,
            argb(255, 244, 114, 182), argb(255, 249, 115, 22)),
        CollageBackground("سماوي فيروزي متدرج", CollageBgKind.GRADIENT,
            argb(255, 56, 189, 248), argb(255, 13, 148, 136)),
        CollageBackground("بنفسجي أزرق داكن متدرج", CollageBgKind.GRADIENT,
            argb(255, 124, 58, 237), argb(255, 23, 37, 84)),
        CollageBackground("نقاط خضراء", CollageBgKind.DOTS,
            argb(255, 240, 253, 244), argb(255, 22, 163, 74)),
        CollageBackground("خطوط صفراء", CollageBgKind.STRIPES,
            argb(255, 254, 252, 232), argb(255, 234, 179, 8)),
        CollageBackground("مربعات بنفسجية", CollageBgKind.CHECKER,
            argb(255, 245, 243, 255), argb(255, 196, 181, 253)),
        CollageBackground("مائل أحمر", CollageBgKind.DIAGONAL,
            argb(255, 255, 241, 242), argb(255, 225, 29, 72))
    )

    /** بحث عربي متسامح مشترك (نفس تطبيع مكتبة الموسيقى 3.4). */
    fun <T> search(
        items: List<T>, query: String, category: String?,
        name: (T) -> String, cat: (T) -> String, extra: (T) -> String = { "" }
    ): List<T> {
        // الاستعلام يُطبَّع ويُقسَّم مرة واحدة لا مع كل عنصر (5.5)
        val words = normalizeArabicText(query).split(' ')
            .filter { it.isNotEmpty() }
        return items.filter {
            (category == null || cat(it) == category) &&
                words.all { w ->
                    w in normalizeArabicText("${name(it)} ${cat(it)} ${extra(it)}")
                }
        }
    }

    /**
     * بحث بأرقام العناصر مباشرة على نص مطبّع جاهز (5.5): لا إعادة
     * تطبيع للكتالوج مع كل حرف ولا indexOf تربيعي بعد البحث.
     */
    fun <T> searchIndices(
        items: List<T>, query: String, category: String?,
        cat: (T) -> String, text: (T) -> String
    ): List<Int> {
        val words = normalizeArabicText(query).split(' ')
            .filter { it.isNotEmpty() }
        val out = ArrayList<Int>(items.size)
        for (i in items.indices) {
            val it = items[i]
            if ((category == null || cat(it) == category) &&
                words.all { w -> w in text(it) }) out.add(i)
        }
        return out
    }

    /** تطبيق مصفوفة فلتر على بكسلات ARGB (لمصغرات البطاقات). */
    fun applyMatrix(pixels: IntArray, m: FloatArray): IntArray {
        val out = IntArray(pixels.size)
        for (i in pixels.indices) {
            val p = pixels[i]
            val r = (p shr 16) and 0xFF
            val g = (p shr 8) and 0xFF
            val b = p and 0xFF
            val nr = (m[0] * r + m[1] * g + m[2] * b + m[4])
                .toInt().coerceIn(0, 255)
            val ng = (m[5] * r + m[6] * g + m[7] * b + m[9])
                .toInt().coerceIn(0, 255)
            val nb = (m[10] * r + m[11] * g + m[12] * b + m[14])
                .toInt().coerceIn(0, 255)
            out[i] = (p and (0xFF shl 24)) or (nr shl 16) or (ng shl 8) or nb
        }
        return out
    }
}
