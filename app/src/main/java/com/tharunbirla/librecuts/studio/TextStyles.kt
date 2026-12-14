package com.tharunbirla.librecuts.studio

/**
 * مكتبة أنماط نص جاهزة (3.3، توسعت 3.9 إلى 36 و4.5 إلى 48 و5.1 إلى 60 و5.7 إلى 72 و6.3 إلى 84 و6.9 إلى 96): كل نمط تركيبة حقيقية من حقول النص نفسها
 * (خط/لون/حد/ظل/خلفية/حجم/محاذاة/تباعد/عرض حروف/ميلان) تُطبق فوراً على
 * الكتلة المحددة وتظهر في المعاينة والتصدير بنفس الرسم. لا خطوط مدّعاة:
 * Cairo/Roboto المدمجان وخطوط النظام وأوزانها وميلانها المصنوع فقط.
 */
import com.tharunbirla.librecuts.GeneratedAudio

object TextStyles {

    data class Preset(
        val id: String,
        val name: String,
        val category: String,
        val fontId: String,
        val color: Int,
        val strokeColor: Int = 0,
        val strokeWidthFrac: Float = 0.12f,
        val shadowEnabled: Boolean = false,
        val shadowColor: Int = 0xAA000000.toInt(),
        val shadowBlurFrac: Float = 0.10f,
        val bgColor: Int = 0,
        val align: String = "center",
        val sizeFrac: Float = 0.055f,
        val lineSpacing: Float = 1.05f,
        val textScaleX: Float = 1f,
        val skewX: Float = 0f,
        val letterSpacingEm: Float = 0f
    ) {
        fun applyTo(item: TextItem) {
            item.fontId = fontId
            item.color = color
            item.strokeColor = strokeColor
            item.strokeWidthFrac = strokeWidthFrac
            item.shadowEnabled = shadowEnabled
            item.shadowColor = shadowColor
            item.shadowBlurFrac = shadowBlurFrac
            item.bgColor = bgColor
            item.align = align
            item.sizeFrac = sizeFrac
            item.lineSpacing = lineSpacing
            item.textScaleX = textScaleX
            item.skewX = skewX
            item.letterSpacingEm = letterSpacingEm
        }

        fun matches(item: TextItem): Boolean =
            item.fontId == fontId && item.color == color &&
                item.strokeColor == strokeColor &&
                item.strokeWidthFrac == strokeWidthFrac &&
                item.shadowEnabled == shadowEnabled &&
                (!shadowEnabled || (item.shadowColor == shadowColor &&
                    item.shadowBlurFrac == shadowBlurFrac)) &&
                item.bgColor == bgColor && item.align == align &&
                item.sizeFrac == sizeFrac && item.lineSpacing == lineSpacing &&
                item.textScaleX == textScaleX && item.skewX == skewX &&
                item.letterSpacingEm == letterSpacingEm

        // نص البحث مطبّع مرة عند بناء الكتالوج (5.7): البحث كان
        // يعيد تطبيع الاسم والتصنيف والاستعلام لكل نمط مع كل حرف
        val searchText: String =
            GeneratedAudio.normalizeArabic("$name $category")

        /** كتلة مؤقتة لمعاينة النمط بنفس محرك رسم النص. */
        fun previewItem(sample: String): TextItem =
            TextItem(text = sample).also { applyTo(it) }
    }

    val categories = listOf("عناوين", "ترجمة", "بارز", "هادئ")

    private const val W = 0xFFFFFFFF.toInt()
    private const val K = 0xFF000000.toInt()

    val presets: List<Preset> = listOf(
        // ---- عناوين ----
        Preset("title_bold", "عنوان عريض", "عناوين", "cairo_bold", W,
            shadowEnabled = true, shadowBlurFrac = 0.18f, sizeFrac = 0.085f),
        Preset("title_orange", "عنوان برتقالي", "عناوين", "cairo_bold",
            0xFFFF7A1A.toInt(), strokeColor = K, strokeWidthFrac = 0.10f,
            sizeFrac = 0.08f),
        Preset("title_cinema", "عنوان سينمائي", "عناوين", "serif_bold", W,
            shadowEnabled = true, sizeFrac = 0.07f, lineSpacing = 1.2f,
            textScaleX = 1.1f, letterSpacingEm = 0.18f),
        Preset("title_bar", "شريط عنوان", "عناوين", "cairo_bold", W,
            bgColor = 0xFFFF7A1A.toInt(), sizeFrac = 0.06f),
        Preset("title_dark", "عنوان داكن على فاتح", "عناوين", "cairo_bold", K,
            bgColor = 0xE6FFFFFF.toInt(), sizeFrac = 0.075f),
        Preset("title_slant", "عنوان مائل", "عناوين", "cairo_bold", W,
            shadowEnabled = true, shadowBlurFrac = 0.14f, sizeFrac = 0.08f,
            skewX = -0.18f),
        Preset("title_mono", "عنوان آلي", "عناوين", "monospace_bold",
            0xFFA3E635.toInt(), bgColor = 0xE6000000.toInt(), sizeFrac = 0.065f,
            textScaleX = 0.9f, letterSpacingEm = 0.12f),
        Preset("title_classic", "عنوان كلاسيكي مائل", "عناوين", "serif_italic",
            0xFFFFF7ED.toInt(), shadowEnabled = true,
            shadowColor = 0xFF7C2D12.toInt(), shadowBlurFrac = 0.25f,
            sizeFrac = 0.075f, lineSpacing = 1.35f, letterSpacingEm = 0.05f),
        Preset("title_side", "عنوان جانبي أزرق", "عناوين", "system_bold", W,
            bgColor = 0xFF2563EB.toInt(), align = "left", sizeFrac = 0.07f,
            textScaleX = 1.15f),
        Preset("title_forest", "عنوان أخضر داكن", "عناوين", "cairo_bold", W,
            bgColor = 0xFF14532D.toInt(), sizeFrac = 0.072f, textScaleX = 0.95f),
        Preset("title_gold_slant", "عنوان ذهبي مائل", "عناوين", "serif_bold",
            0xFFFDE68A.toInt(), bgColor = 0xE61C1917.toInt(), sizeFrac = 0.078f,
            skewX = -0.12f, letterSpacingEm = 0.06f),
        Preset("title_sky_outline", "عنوان سماوي بحد أبيض", "عناوين", "system_bold",
            0xFF0EA5E9.toInt(), strokeColor = W, strokeWidthFrac = 0.22f,
            shadowEnabled = true, shadowColor = 0xFF0369A1.toInt(),
            shadowBlurFrac = 0.20f, sizeFrac = 0.082f, textScaleX = 1.2f),
        Preset("title_red_dark", "عنوان أحمر داكن", "عناوين", "cairo_bold", W,
            bgColor = 0xFF7F1D1D.toInt(), align = "right", sizeFrac = 0.076f,
            textScaleX = 1.08f),
        Preset("title_teal_outline", "عنوان فيروزي بحد داكن", "عناوين", "cairo_bold",
            0xFF2DD4BF.toInt(), strokeColor = 0xFF042F2E.toInt(),
            strokeWidthFrac = 0.20f, shadowEnabled = true,
            shadowColor = 0xFF0F766E.toInt(), shadowBlurFrac = 0.25f,
            sizeFrac = 0.08f, textScaleX = 0.92f),
        Preset("title_mono_blue", "عنوان آلي أزرق", "عناوين", "monospace_bold", W,
            bgColor = 0xFF1E3A8A.toInt(), align = "left", sizeFrac = 0.068f,
            textScaleX = 0.82f, letterSpacingEm = 0.10f),
        Preset("title_emerald", "عنوان زمردي عريض", "عناوين", "serif_bold",
            0xFFA7F3D0.toInt(), bgColor = 0xFF022C22.toInt(), align = "right",
            sizeFrac = 0.088f, textScaleX = 1.25f, letterSpacingEm = 0.10f),
        Preset("title_magenta_bar", "شريط أرجواني مائل", "عناوين", "system_bold", W,
            bgColor = 0xFFA21CAF.toInt(), align = "left", sizeFrac = 0.062f,
            textScaleX = 0.88f, skewX = -0.22f),
        Preset("title_indigo_outline", "عنوان نيلي بحد", "عناوين", "cairo_bold",
            0xFFC7D2FE.toInt(), strokeColor = 0xFF312E81.toInt(),
            strokeWidthFrac = 0.26f, shadowEnabled = true,
            shadowColor = 0xFF6366F1.toInt(), shadowBlurFrac = 0.32f,
            sizeFrac = 0.084f, lineSpacing = 1.25f),
        Preset("title_crimson_slant", "عنوان قرمزي مائل", "عناوين", "roboto_bold",
            0xFFFFE4E6.toInt(), bgColor = 0xFF881337.toInt(), align = "left",
            sizeFrac = 0.09f, textScaleX = 1.28f, skewX = -0.26f,
            letterSpacingEm = 0.14f),
        Preset("title_ice_outline", "عنوان جليدي بحد", "عناوين", "monospace_bold",
            0xFFECFEFF.toInt(), strokeColor = 0xFF155E75.toInt(),
            strokeWidthFrac = 0.32f, shadowEnabled = true,
            shadowColor = 0xFF22D3EE.toInt(), shadowBlurFrac = 0.48f,
            sizeFrac = 0.066f, textScaleX = 0.78f, letterSpacingEm = 0.22f),
        Preset("title_copper", "عنوان نحاسي كلاسيكي", "عناوين", "serif_italic",
            0xFF7C2D12.toInt(), bgColor = 0xFFFFEDD5.toInt(), align = "right",
            sizeFrac = 0.07f, lineSpacing = 1.45f, textScaleX = 1.18f,
            skewX = 0.16f),
        Preset("title_yellow_blast", "عنوان أصفر صارخ", "عناوين", "system_bold", K,
            bgColor = 0xFFFFE600.toInt(), sizeFrac = 0.095f, textScaleX = 0.8f,
            skewX = -0.15f),
        Preset("title_pink_outline", "عنوان بحد وردي عريض", "عناوين", "cairo_bold", W,
            strokeColor = 0xFFFF2E88.toInt(), strokeWidthFrac = 0.40f,
            shadowEnabled = true, shadowColor = 0xFFFF2E88.toInt(),
            shadowBlurFrac = 0.50f, sizeFrac = 0.09f, textScaleX = 0.72f,
            skewX = 0.28f),
        Preset("title_brown_sky", "عنوان بني على سماوي", "عناوين", "serif_bold",
            0xFF3B1D0F.toInt(), bgColor = 0xFF7DD3FC.toInt(), align = "left",
            sizeFrac = 0.058f, lineSpacing = 1.6f, textScaleX = 1.3f,
            letterSpacingEm = 0.28f),
        // ---- ترجمة ----
        Preset("sub_outline", "ترجمة بحد", "ترجمة", "cairo", W,
            strokeColor = K, strokeWidthFrac = 0.14f, sizeFrac = 0.045f),
        Preset("sub_bar", "ترجمة على شريط", "ترجمة", "cairo", W,
            bgColor = 0xB3000000.toInt(), sizeFrac = 0.042f),
        Preset("sub_yellow", "ترجمة صفراء", "ترجمة", "cairo_bold",
            0xFFFFEB3B.toInt(), strokeColor = K, strokeWidthFrac = 0.12f,
            sizeFrac = 0.045f),
        Preset("sub_small", "ترجمة صغيرة", "ترجمة", "cairo", W,
            bgColor = 0x80000000.toInt(), sizeFrac = 0.036f, lineSpacing = 1.15f),
        Preset("sub_right", "ترجمة لليمين", "ترجمة", "cairo", W,
            strokeColor = K, strokeWidthFrac = 0.12f, align = "right",
            sizeFrac = 0.045f),
        Preset("sub_roboto", "ترجمة Roboto", "ترجمة", "roboto", W,
            bgColor = 0xB3000000.toInt(), sizeFrac = 0.042f,
            letterSpacingEm = 0.02f),
        Preset("sub_terminal", "ترجمة طرفية", "ترجمة", "monospace",
            0xFFA7F3D0.toInt(), bgColor = 0xE6000000.toInt(), sizeFrac = 0.04f,
            letterSpacingEm = 0.04f),
        Preset("sub_brown", "ترجمة دافئة", "ترجمة", "cairo",
            0xFFFFF7ED.toInt(), bgColor = 0xD978350F.toInt(), sizeFrac = 0.044f,
            lineSpacing = 1.3f),
        Preset("sub_blue_outline", "ترجمة بحد أزرق", "ترجمة", "roboto_bold", W,
            strokeColor = 0xFF1D4ED8.toInt(), strokeWidthFrac = 0.20f,
            sizeFrac = 0.047f, textScaleX = 0.92f),
        Preset("sub_purple", "ترجمة بنفسجية", "ترجمة", "cairo", W,
            bgColor = 0xCC4C1D95.toInt(), sizeFrac = 0.043f),
        Preset("sub_amber_outline", "ترجمة كهرمانية بحد", "ترجمة", "cairo_bold",
            0xFFFFB020.toInt(), strokeColor = 0xFF431407.toInt(),
            strokeWidthFrac = 0.18f, sizeFrac = 0.046f, textScaleX = 0.9f),
        Preset("sub_pink_outline", "ترجمة وردية بحد", "ترجمة", "cairo",
            0xFFFBCFE8.toInt(), strokeColor = 0xFF831843.toInt(),
            strokeWidthFrac = 0.16f, sizeFrac = 0.044f, lineSpacing = 1.2f),
        Preset("sub_green_outline", "ترجمة خضراء بحد", "ترجمة", "cairo_bold",
            0xFF86EFAC.toInt(), strokeColor = 0xFF052E16.toInt(),
            strokeWidthFrac = 0.18f, sizeFrac = 0.045f),
        Preset("sub_white_bar", "ترجمة على شريط أبيض", "ترجمة", "roboto", K,
            bgColor = 0xE6FFFFFF.toInt(), sizeFrac = 0.043f, lineSpacing = 1.25f),
        Preset("sub_sky_bar", "ترجمة على شريط سماوي داكن", "ترجمة", "cairo", W,
            bgColor = 0xCC075985.toInt(), align = "right", sizeFrac = 0.044f),
        Preset("sub_cyan_outline", "ترجمة سماوية بحد", "ترجمة", "roboto_bold",
            0xFFA5F3FC.toInt(), strokeColor = 0xFF164E63.toInt(),
            strokeWidthFrac = 0.20f, sizeFrac = 0.046f, textScaleX = 1.08f),
        Preset("sub_orange_bar", "ترجمة على شريط برتقالي", "ترجمة", "cairo", K,
            bgColor = 0xFFF97316.toInt(), align = "right", sizeFrac = 0.044f,
            lineSpacing = 1.2f),
        Preset("sub_lime_dark", "ترجمة ليمونية داكنة", "ترجمة", "monospace",
            0xFFD9F99D.toInt(), bgColor = 0xE61A2E05.toInt(), sizeFrac = 0.041f,
            letterSpacingEm = 0.08f),
        Preset("sub_black_yellow_bar", "ترجمة سوداء على أصفر", "ترجمة",
            "cairo_bold", K, bgColor = 0xFFFDE047.toInt(), sizeFrac = 0.048f,
            textScaleX = 1.12f),
        Preset("sub_teal_outline", "ترجمة مخضرة بحد أبيض", "ترجمة", "system_bold",
            0xFF14B8A6.toInt(), strokeColor = W, strokeWidthFrac = 0.24f,
            shadowEnabled = true, shadowColor = 0xFF042F2E.toInt(),
            shadowBlurFrac = 0.30f, sizeFrac = 0.05f, textScaleX = 0.86f),
        Preset("sub_violet_bar_left", "ترجمة على بنفسجي لليسار", "ترجمة",
            "roboto_italic", 0xFFF5D0FE.toInt(), bgColor = 0xFF581C87.toInt(),
            align = "left", sizeFrac = 0.04f, lineSpacing = 1.4f,
            skewX = -0.10f),
        Preset("sub_white_red", "ترجمة بيضاء على أحمر", "ترجمة", "cairo_bold", W,
            bgColor = 0xFFD90429.toInt(), sizeFrac = 0.052f, textScaleX = 0.78f),
        Preset("sub_phosphor", "ترجمة خضراء فسفورية", "ترجمة", "monospace",
            0xFF00FF41.toInt(), bgColor = 0xFF001A05.toInt(), sizeFrac = 0.05f,
            textScaleX = 1.24f, letterSpacingEm = 0.26f),
        Preset("sub_lilac_outline", "ترجمة ليلكية بحد أسود", "ترجمة",
            "roboto_italic", 0xFFE9D5FF.toInt(), strokeColor = K,
            strokeWidthFrac = 0.30f, sizeFrac = 0.038f, lineSpacing = 1.7f,
            skewX = -0.24f),
        // ---- بارز ----
        Preset("pop_neon_pink", "توهج وردي", "بارز", "cairo_bold",
            0xFFFBCFE8.toInt(), shadowEnabled = true,
            shadowColor = 0xFFEC4899.toInt(), shadowBlurFrac = 0.35f,
            sizeFrac = 0.075f),
        Preset("pop_neon_cyan", "توهج سماوي", "بارز", "cairo_bold",
            0xFFCFFAFE.toInt(), shadowEnabled = true,
            shadowColor = 0xFF06B6D4.toInt(), shadowBlurFrac = 0.35f,
            sizeFrac = 0.075f),
        Preset("pop_sticker", "ملصق أحمر", "بارز", "cairo_bold", W,
            bgColor = 0xFFE5484D.toInt(), sizeFrac = 0.07f, skewX = -0.10f),
        Preset("pop_gold", "ذهبي بحد بني", "بارز", "cairo_bold",
            0xFFF59E0B.toInt(), strokeColor = 0xFF7C2D12.toInt(),
            strokeWidthFrac = 0.16f, shadowEnabled = true, sizeFrac = 0.08f),
        Preset("pop_green", "أخضر مضغوط", "بارز", "cairo_bold",
            0xFF22C55E.toInt(), strokeColor = K, strokeWidthFrac = 0.18f,
            sizeFrac = 0.075f, textScaleX = 0.85f),
        Preset("pop_purple_bar", "شريط بنفسجي", "بارز", "cairo_bold", W,
            bgColor = 0xFF8B5CF6.toInt(), sizeFrac = 0.065f, textScaleX = 1.05f),
        Preset("pop_lime", "ليموني مائل عكسي", "بارز", "cairo_bold", K,
            bgColor = 0xFFA3E635.toInt(), sizeFrac = 0.07f, skewX = 0.12f),
        Preset("pop_orange_outline", "حد برتقالي سميك", "بارز", "cairo_bold", W,
            strokeColor = 0xFFFF7A1A.toInt(), strokeWidthFrac = 0.28f,
            shadowEnabled = true, shadowColor = 0xFFFF7A1A.toInt(),
            shadowBlurFrac = 0.30f, sizeFrac = 0.08f),
        Preset("pop_cyan_tag", "بطاقة سماوية", "بارز", "roboto_bold",
            0xFF082F49.toInt(), bgColor = 0xFF22D3EE.toInt(), sizeFrac = 0.06f,
            textScaleX = 1.1f, letterSpacingEm = 0.08f),
        Preset("pop_electric", "أزرق كهربائي مائل", "بارز", "cairo_bold",
            0xFF60A5FA.toInt(), strokeColor = 0xFF172554.toInt(),
            strokeWidthFrac = 0.24f, shadowEnabled = true,
            shadowColor = 0xFF2563EB.toInt(), shadowBlurFrac = 0.30f,
            sizeFrac = 0.078f, skewX = 0.08f),
        Preset("pop_yellow_tag", "بطاقة صفراء عريضة", "بارز", "roboto_bold", K,
            bgColor = 0xFFFACC15.toInt(), sizeFrac = 0.064f, textScaleX = 1.18f,
            letterSpacingEm = 0.04f),
        Preset("pop_glow_green", "توهج أخضر", "بارز", "cairo_bold",
            0xFFBBF7D0.toInt(), shadowEnabled = true,
            shadowColor = 0xFF16A34A.toInt(), shadowBlurFrac = 0.42f,
            sizeFrac = 0.07f, lineSpacing = 1.2f),
        Preset("pop_glow_purple", "توهج بنفسجي", "بارز", "cairo_bold",
            0xFFF5D0FE.toInt(), shadowEnabled = true,
            shadowColor = 0xFFA855F7.toInt(), shadowBlurFrac = 0.40f,
            sizeFrac = 0.072f, skewX = -0.06f),
        Preset("pop_forest_tag", "بطاقة غابة ذهبية", "بارز", "roboto_bold",
            0xFFFDE68A.toInt(), bgColor = 0xFF166534.toInt(), sizeFrac = 0.066f,
            textScaleX = 1.12f, letterSpacingEm = 0.06f),
        Preset("pop_red_outline", "حد أحمر سميك", "بارز", "cairo_bold", W,
            strokeColor = 0xFFDC2626.toInt(), strokeWidthFrac = 0.30f,
            shadowEnabled = true, shadowColor = 0xFFDC2626.toInt(),
            shadowBlurFrac = 0.28f, sizeFrac = 0.082f, skewX = 0.06f),
        Preset("pop_glow_orange", "توهج برتقالي", "بارز", "cairo_bold",
            0xFFFFEDD5.toInt(), shadowEnabled = true,
            shadowColor = 0xFFF97316.toInt(), shadowBlurFrac = 0.45f,
            sizeFrac = 0.078f, skewX = 0.10f),
        Preset("pop_teal_tag", "بطاقة خضراء مزرقة", "بارز", "cairo_bold", W,
            bgColor = 0xFF0F766E.toInt(), sizeFrac = 0.068f,
            textScaleX = 0.9f, skewX = -0.14f),
        Preset("pop_violet_outline", "حد بنفسجي عريض", "بارز", "cairo_bold", W,
            strokeColor = 0xFF7C3AED.toInt(), strokeWidthFrac = 0.34f,
            shadowEnabled = true, shadowColor = 0xFF7C3AED.toInt(),
            shadowBlurFrac = 0.22f, sizeFrac = 0.086f, textScaleX = 1.15f),
        Preset("pop_glow_lime", "توهج ليموني", "بارز", "cairo_bold",
            0xFFF7FEE7.toInt(), shadowEnabled = true,
            shadowColor = 0xFF84CC16.toInt(), shadowBlurFrac = 0.50f,
            sizeFrac = 0.084f, textScaleX = 1.22f, skewX = 0.18f),
        Preset("pop_magenta_outline", "حد أرجواني صارخ", "بارز", "system_bold",
            0xFF701A75.toInt(), strokeColor = 0xFFF0ABFC.toInt(),
            strokeWidthFrac = 0.36f, shadowEnabled = true,
            shadowColor = 0xFFD946EF.toInt(), shadowBlurFrac = 0.18f,
            sizeFrac = 0.074f, textScaleX = 0.80f, skewX = -0.20f),
        Preset("pop_navy_gold_tag", "بطاقة كحلية ذهبية", "بارز", "serif_bold",
            0xFFFACC15.toInt(), bgColor = 0xFF172554.toInt(), align = "right",
            sizeFrac = 0.072f, lineSpacing = 1.3f, textScaleX = 1.26f,
            letterSpacingEm = 0.16f),
        Preset("pop_hot_pink_bar", "شريط وردي صارخ", "بارز", "cairo_bold", W,
            bgColor = 0xFFFF007F.toInt(), sizeFrac = 0.088f, textScaleX = 0.74f,
            skewX = -0.28f, letterSpacingEm = 0.10f),
        Preset("pop_gold_navy_outline", "حد ذهبي عريض", "بارز", "cairo_bold",
            0xFFFFF3C4.toInt(), strokeColor = 0xFFB8860B.toInt(),
            strokeWidthFrac = 0.38f, shadowEnabled = true,
            shadowColor = 0xFF172554.toInt(), shadowBlurFrac = 0.12f,
            sizeFrac = 0.06f, textScaleX = 1.3f),
        Preset("pop_fire_glow", "توهج أحمر ناري", "بارز", "cairo_bold",
            0xFFFFE5D9.toInt(), shadowEnabled = true,
            shadowColor = 0xFFFF2A00.toInt(), shadowBlurFrac = 0.50f,
            sizeFrac = 0.095f, textScaleX = 0.82f, skewX = 0.24f),
        // ---- هادئ ----
        Preset("calm_soft", "أبيض ناعم", "هادئ", "cairo",
            0xFFE5E7EB.toInt(), sizeFrac = 0.045f, lineSpacing = 1.3f),
        Preset("calm_gray", "رمادي خفيف", "هادئ", "cairo",
            0xFF9CA3AF.toInt(), sizeFrac = 0.04f, lineSpacing = 1.25f),
        Preset("calm_cream", "كريمي Serif", "هادئ", "serif",
            0xFFFFF7ED.toInt(), sizeFrac = 0.05f, lineSpacing = 1.2f),
        Preset("calm_night", "أزرق ليلي", "هادئ", "cairo", W,
            bgColor = 0xCC1E3A8A.toInt(), sizeFrac = 0.045f),
        Preset("calm_teal", "أخضر هادئ", "هادئ", "cairo",
            0xFFD1FAE5.toInt(), bgColor = 0xB30F766E.toInt(), sizeFrac = 0.045f),
        Preset("calm_plain", "بسيط نظامي", "هادئ", "system", W,
            sizeFrac = 0.045f, lineSpacing = 1.15f),
        Preset("calm_italic", "مائل هادئ", "هادئ", "cairo_italic",
            0xFFE0E7FF.toInt(), sizeFrac = 0.048f, lineSpacing = 1.4f),
        Preset("calm_sand", "رملي دافئ", "هادئ", "serif",
            0xFFFDE68A.toInt(), bgColor = 0xB378350F.toInt(), sizeFrac = 0.046f,
            lineSpacing = 1.25f),
        Preset("calm_slate", "رمادي مزرق", "هادئ", "system_italic",
            0xFFCBD5E1.toInt(), bgColor = 0xCC334155.toInt(), sizeFrac = 0.042f,
            letterSpacingEm = 0.03f),
        Preset("calm_rose", "وردي باهت", "هادئ", "cairo",
            0xFFFBCFE8.toInt(), bgColor = 0x994C0519.toInt(), sizeFrac = 0.044f,
            lineSpacing = 1.35f),
        Preset("calm_sky", "سماوي باهت", "هادئ", "system",
            0xFFBAE6FD.toInt(), sizeFrac = 0.043f, lineSpacing = 1.3f,
            letterSpacingEm = 0.05f),
        Preset("calm_brown_slant", "بني مائل هادئ", "هادئ", "serif_italic",
            0xFFD6C7B2.toInt(), sizeFrac = 0.049f, lineSpacing = 1.3f,
            skewX = -0.08f),
        Preset("calm_lavender", "لافندر هادئ", "هادئ", "serif",
            0xFFDDD6FE.toInt(), bgColor = 0x804C1D95.toInt(),
            sizeFrac = 0.044f, lineSpacing = 1.35f),
        Preset("calm_olive", "زيتوني باهت", "هادئ", "system_italic",
            0xFFD9F99D.toInt(), bgColor = 0x803F6212.toInt(),
            sizeFrac = 0.043f, lineSpacing = 1.3f, letterSpacingEm = 0.02f),
        Preset("calm_beige", "بيج كلاسيكي داكن", "هادئ", "serif",
            0xFF44403C.toInt(), bgColor = 0xE6F5F5F4.toInt(), align = "right",
            sizeFrac = 0.047f, lineSpacing = 1.3f),
        Preset("calm_mint", "نعناعي على فاتح", "هادئ", "cairo",
            0xFF065F46.toInt(), bgColor = 0xE6ECFDF5.toInt(), align = "right",
            sizeFrac = 0.045f, lineSpacing = 1.45f),
        Preset("calm_peach", "خوخي مائل هادئ", "هادئ", "serif_italic",
            0xFFFED7AA.toInt(), bgColor = 0x80431107.toInt(),
            sizeFrac = 0.047f, lineSpacing = 1.5f, skewX = -0.05f),
        Preset("calm_steel", "فولاذي هادئ", "هادئ", "roboto_italic",
            0xFFE2E8F0.toInt(), bgColor = 0x99475569.toInt(),
            sizeFrac = 0.041f, lineSpacing = 1.2f, letterSpacingEm = 0.06f),
        Preset("calm_mist", "ضبابي فاتح", "هادئ", "roboto",
            0xFF334155.toInt(), bgColor = 0xD9F1F5F9.toInt(), align = "left",
            sizeFrac = 0.038f, lineSpacing = 1.55f, letterSpacingEm = 0.10f),
        Preset("calm_clay", "طيني هادئ", "هادئ", "cairo_italic",
            0xFFFED7AA.toInt(), bgColor = 0x807C2D12.toInt(),
            sizeFrac = 0.052f, lineSpacing = 1.15f, textScaleX = 0.88f,
            skewX = 0.12f),
        Preset("calm_pine", "صنوبري باهت", "هادئ", "monospace",
            0xFFBBF7D0.toInt(), bgColor = 0x9914532D.toInt(), align = "right",
            sizeFrac = 0.039f, lineSpacing = 1.5f, letterSpacingEm = 0.14f),
        Preset("calm_gray_pale_yellow", "رمادي على أصفر باهت", "هادئ", "system",
            0xFF374151.toInt(), bgColor = 0xFFFEF9C3.toInt(), align = "left",
            sizeFrac = 0.036f, lineSpacing = 1.85f, letterSpacingEm = 0.18f),
        Preset("calm_slate_peri", "أزرق رمادي مائل", "هادئ", "roboto",
            0xFF1E293B.toInt(), bgColor = 0xFFC7D2FE.toInt(), sizeFrac = 0.054f,
            lineSpacing = 1.1f, textScaleX = 1.22f, skewX = 0.18f),
        Preset("calm_olive_cream", "أخضر على كريمي", "هادئ", "serif_italic",
            0xFF3F6212.toInt(), bgColor = 0xFFFFF7ED.toInt(), align = "right",
            sizeFrac = 0.042f, lineSpacing = 1.65f, letterSpacingEm = 0.24f)
    )

    /** عدّ كل تصنيف محفوظ مرة (5.7) لا مسح للكتالوج مع كل بناء لوحة. */
    val CATEGORY_COUNTS: Map<String, Int> =
        categories.associateWith { cat -> presets.count { it.category == cat } }

    /** بحث عربي متسامح (ة/ه، ي/ى، همزات) بالاسم/التصنيف + تصنيف مختار. */
    fun filter(category: String?, query: String): List<Preset> {
        // الاستعلام يُطبَّع ويُقسَّم مرة واحدة ونص كل نمط جاهز
        val words = GeneratedAudio.normalizeArabic(query)
            .split(' ').filter { it.isNotEmpty() }
        return presets.filter { p ->
            (category == null || p.category == category) &&
                words.all { it in p.searchText }
        }
    }
}
