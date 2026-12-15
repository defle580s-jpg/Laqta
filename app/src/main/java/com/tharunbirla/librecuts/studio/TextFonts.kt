package com.tharunbirla.librecuts.studio

import android.content.Context
import android.graphics.Typeface

/**
 * خطوط النص المتاحة: Cairo وTajawal وAlmarai وRoboto المدمجة في التطبيق (assets/fonts،
 * تراخيصهما في FONT-LICENSE.txt) وخطوط نظام أندرويد. الحروف العربية في
 * الخطوط غير Cairo تأتي من خط النظام الاحتياطي (fallback) كما يعرضها الجهاز.
 */
object TextFonts {

    data class FontChoice(val id: String, val label: String)

    // أوزان وميلان مصنوع من الخطوط نفسها (لا ملفات خطوط جديدة مدّعاة)
    val choices = listOf(
        FontChoice("cairo", "Cairo"),
        FontChoice("cairo_bold", "Cairo عريض"),
        FontChoice("cairo_italic", "Cairo مائل"),
        FontChoice("tajawal", "Tajawal"),
        FontChoice("tajawal_bold", "Tajawal عريض"),
        FontChoice("almarai", "Almarai"),
        FontChoice("almarai_bold", "Almarai عريض"),
        FontChoice("system", "نظامي"),
        FontChoice("system_bold", "نظامي عريض"),
        FontChoice("system_italic", "نظامي مائل"),
        FontChoice("serif", "Serif نظامي"),
        FontChoice("serif_bold", "Serif عريض"),
        FontChoice("serif_italic", "Serif مائل"),
        FontChoice("monospace", "أحادي المسافة"),
        FontChoice("monospace_bold", "أحادي عريض"),
        FontChoice("roboto", "Roboto"),
        FontChoice("roboto_bold", "Roboto عريض"),
        FontChoice("roboto_italic", "Roboto مائل")
    )

    private val cache = mutableMapOf<String, Typeface>()

    fun typeface(context: Context, fontId: String): Typeface =
        cache.getOrPut(fontId) { load(context, fontId) }

    private fun load(context: Context, fontId: String): Typeface = try {
        when (fontId) {
            "cairo" -> Typeface.createFromAsset(context.assets, "fonts/Cairo.ttf")
            "cairo_bold" -> Typeface.create(
                Typeface.createFromAsset(context.assets, "fonts/Cairo.ttf"), Typeface.BOLD
            )
            "cairo_italic" -> Typeface.create(
                Typeface.createFromAsset(context.assets, "fonts/Cairo.ttf"), Typeface.ITALIC
            )
            "tajawal" -> Typeface.createFromAsset(
                context.assets, "fonts/Tajawal-Regular.ttf")
            "tajawal_bold" -> Typeface.create(
                Typeface.createFromAsset(
                    context.assets, "fonts/Tajawal-Regular.ttf"),
                Typeface.BOLD
            )
            "almarai" -> Typeface.createFromAsset(
                context.assets, "fonts/Almarai-Regular.ttf")
            "almarai_bold" -> Typeface.create(
                Typeface.createFromAsset(
                    context.assets, "fonts/Almarai-Regular.ttf"),
                Typeface.BOLD
            )
            "system_bold" -> Typeface.DEFAULT_BOLD
            "system_italic" -> Typeface.create(Typeface.DEFAULT, Typeface.ITALIC)
            "serif" -> Typeface.SERIF
            "serif_bold" -> Typeface.create(Typeface.SERIF, Typeface.BOLD)
            "serif_italic" -> Typeface.create(Typeface.SERIF, Typeface.ITALIC)
            "monospace" -> Typeface.MONOSPACE
            "monospace_bold" -> Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            "roboto" -> Typeface.createFromAsset(context.assets, "fonts/Roboto-Regular.ttf")
            "roboto_bold" -> Typeface.create(
                Typeface.createFromAsset(context.assets, "fonts/Roboto-Regular.ttf"),
                Typeface.BOLD
            )
            "roboto_italic" -> Typeface.create(
                Typeface.createFromAsset(context.assets, "fonts/Roboto-Regular.ttf"),
                Typeface.ITALIC
            )
            else -> Typeface.DEFAULT
        }
    } catch (e: Exception) {
        Typeface.DEFAULT
    }
}
