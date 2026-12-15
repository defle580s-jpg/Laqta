package com.tharunbirla.librecuts.studio

import android.content.Context
import android.graphics.Bitmap
import java.io.File
import kotlin.math.roundToInt

/**
 * فلاتر LUT احترافية (7.2 مرحلة إثبات): 20 ملف .cube حقيقياً
 * (حجم 33) في assets/luts، من مستودعات GitHub برخص موثقة
 * لكل ملف في source/url (CC BY/CC0/MIT) — لا توليد.
 * المعاينة والتصدير من الجدول نفسه: المعاينة ترفع الجدول
 * (ممزوجاً بقوته مع الهوية) أطلساً لشييدر GL، والتصدير يكتب
 * الجدول الممزوج نفسه ملف .cube ويطبّقه lut3d. التحميل كسول:
 * جدول واحد فقط في الذاكرة (33³×3 قيم ≈ 0.43MB float) فلا
 * خطر ذاكرة؛ قياس تحميل العشرين كلها موثق في تقرير المرحلة.
 */
object LutCatalog {

    data class LutDef(
        val id: String, val name: String, val file: String,
        val source: String, val url: String
    )

    val ITEMS: List<LutDef> = listOf(
        LutDef("slay_amber", "slay Amber (دافئ)", "01-slay_amber.lutbin", "CC BY 4.0 — slaycamera/luts", "https://raw.githubusercontent.com/slaycamera/luts/main/luts/slay-01-amber.cube"),
        LutDef("slay_fade", "slay Fade (باهت)", "02-slay_fade.lutbin", "CC BY 4.0 — slaycamera/luts", "https://raw.githubusercontent.com/slaycamera/luts/main/luts/slay-02-fade.cube"),
        LutDef("slay_neon", "slay Neon (ليلي)", "03-slay_neon.lutbin", "CC BY 4.0 — slaycamera/luts", "https://raw.githubusercontent.com/slaycamera/luts/main/luts/slay-03-neon.cube"),
        LutDef("slay_film", "slay Film (سينمائي)", "04-slay_film.lutbin", "CC BY 4.0 — slaycamera/luts", "https://raw.githubusercontent.com/slaycamera/luts/main/luts/slay-04-film.cube"),
        LutDef("slay_portrait", "slay Portrait (بورتريه)", "05-slay_portrait.lutbin", "CC BY 4.0 — slaycamera/luts", "https://raw.githubusercontent.com/slaycamera/luts/main/luts/slay-05-portrait.cube"),
        LutDef("coastal_mist", "Coastal Mist (بارد)", "06-coastal_mist.lutbin", "CC0-1.0 — joancomadran/lightframes", "https://raw.githubusercontent.com/joancomadran/lightframes/main/public/downloads/free-presets-pack/coastal-mist/coastal-mist.cube"),
        LutDef("ember_portrait", "Ember Portrait (دافئ)", "07-ember_portrait.lutbin", "CC0-1.0 — joancomadran/lightframes", "https://raw.githubusercontent.com/joancomadran/lightframes/main/public/downloads/free-presets-pack/ember-portrait/ember-portrait.cube"),
        LutDef("ink_stone", "Ink Stone (حبري)", "08-ink_stone.lutbin", "CC0-1.0 — joancomadran/lightframes", "https://raw.githubusercontent.com/joancomadran/lightframes/main/public/downloads/free-presets-pack/ink-stone/ink-stone.cube"),
        LutDef("midnight_city", "Midnight City (ليلي)", "09-midnight_city.lutbin", "CC0-1.0 — joancomadran/lightframes", "https://raw.githubusercontent.com/joancomadran/lightframes/main/public/downloads/free-presets-pack/midnight-city/midnight-city.cube"),
        LutDef("toasty", "TOASTY (دافئ فيلم)", "10-toasty.lutbin", "MIT — joinfiber/derby-film", "https://raw.githubusercontent.com/joinfiber/derby-film/main/looks/TOASTY.cube"),
        LutDef("chilly", "CHILLY (بارد)", "11-chilly.lutbin", "MIT — joinfiber/derby-film", "https://raw.githubusercontent.com/joinfiber/derby-film/main/looks/CHILLY.cube"),
        LutDef("moonlit", "MOONLIT (أزرق ليلي)", "12-moonlit.lutbin", "MIT — joinfiber/derby-film", "https://raw.githubusercontent.com/joinfiber/derby-film/main/looks/MOONLIT.cube"),
        LutDef("golden_hour_glow", "Golden Hour Glow (ذهبي)", "13-golden_hour_glow.lutbin", "CC0-1.0 — joancomadran/lightframes", "https://raw.githubusercontent.com/joancomadran/lightframes/main/public/downloads/free-presets-pack/golden-hour-glow/golden-hour-glow.cube"),
        LutDef("seine_1900", "Seine 1900 (عتيق)", "14-seine_1900.lutbin", "MIT — kamtorocks/free-photo-cube-luts", "https://raw.githubusercontent.com/kamtorocks/free-photo-cube-luts/main/luts/Seine-1900.cube"),
        LutDef("mattegrain", "Mattegrain True Camera", "15-mattegrain.lutbin", "CC BY 4.0 — jimuaichen-art/mattegrain-free-lut", "https://raw.githubusercontent.com/jimuaichen-art/mattegrain-free-lut/main/mattegrain-true-camera.cube"),
        LutDef("noir_k", "Noir-K (أبيض وأسود)", "16-noir_k.lutbin", "CC BY 4.0 — monoproxy/m-mode-luts", "https://raw.githubusercontent.com/monoproxy/m-mode-luts/main/luts/original/NOIR-K-SRGB.cube"),
        LutDef("teal_o", "Teal-O", "17-teal_o.lutbin", "CC BY 4.0 — monoproxy/m-mode-luts", "https://raw.githubusercontent.com/monoproxy/m-mode-luts/main/luts/original/TEAL-O-SRGB.cube"),
        LutDef("gold_h", "Gold-H (ذهبي)", "18-gold_h.lutbin", "CC BY 4.0 — monoproxy/m-mode-luts", "https://raw.githubusercontent.com/monoproxy/m-mode-luts/main/luts/original/GOLD-H-SRGB.cube"),
        LutDef("film_bw", "أبيض وأسود فيلم (GlassMeter)", "19-film_bw.lutbin", "CC BY 4.0 — TrondW/glassmeter-film-looks", "https://raw.githubusercontent.com/TrondW/glassmeter-film-looks/main/luts/cube-srgb-33/ilford-hp5-400-v2.cube"),
        LutDef("blush", "BLUSH (وردي)", "20-blush.lutbin", "MIT — joinfiber/derby-film", "https://raw.githubusercontent.com/joinfiber/derby-film/main/looks/BLUSH.cube")
    )

    fun byId(id: String?): LutDef? = ITEMS.firstOrNull { it.id == id }

    const val SIZE = 33

    // 7.2.1 تخفيف: الأصول ثنائية 8-بت (107811 بايت/فلتر بدل
    // ~1MB نص .cube؛ القيم الأصلية كلها 0..1 والأطلس 8-بت
    // أصلاً فلا خسارة مرئية). كاشات منفصلة محدودة: جداول
    // (3) وأطالس (4) ومصغرات بطاقات (20 صغيرة) — قبلها كان
    // مفتاح واحد مشترك يطرد الجدول عند كل أطلس والعكس، فتُعاد
    // قراءة وتحليل ~1MB نص على الخيط الرئيسي باستمرار، وكل
    // إعادة بناء لوحة تحلّل 20 ملفاً (20MB) من جديد.
    private val tableCache = object :
        LinkedHashMap<String, FloatArray>(4, 0.75f, true) {
        override fun removeEldestEntry(
            eldest: MutableMap.MutableEntry<String, FloatArray>
        ) = size > 3
    }
    private val atlasCache = object :
        LinkedHashMap<String, Bitmap>(5, 0.75f, true) {
        override fun removeEldestEntry(
            eldest: MutableMap.MutableEntry<String, Bitmap>
        ) = size > 4
    }
    private val thumbCache = HashMap<String, Bitmap>()

    /** جدول خام (33³×3) من أصل ثنائي، أو null عند أي فشل. */
    fun table(context: Context, id: String): FloatArray? {
        val def = byId(id) ?: return null
        synchronized(this) {
            tableCache[id]?.let { return it }
            val table = try {
                val bytes = context.assets.open("luts/${def.file}")
                    .use { it.readBytes() }
                decodeBinary(bytes)
            } catch (e: Exception) {
                null
            } ?: return null
            tableCache[id] = table
            return table
        }
    }

    /** فك أصل ثنائي 8-بت إلى جدول (نقي، قابل لاختبار وحدة). */
    fun decodeBinary(bytes: ByteArray): FloatArray? {
        if (bytes.size != SIZE * SIZE * SIZE * 3) return null
        val out = FloatArray(bytes.size)
        for (i in bytes.indices) {
            out[i] = (bytes[i].toInt() and 0xFF) / 255f
        }
        return out
    }

    /** مصغرة بطاقة مخزنة: تُحسب مرة واحدة في عمر العملية. */
    fun thumbnail(
        context: Context, id: String, base: IntArray,
        w: Int, h: Int
    ): Bitmap {
        synchronized(this) {
            thumbCache[id]?.let { return it }
            val table = table(context, id)
            val out = IntArray(base.size)
            if (table == null) {
                base.copyInto(out)
            } else {
                for (i in base.indices) {
                    val px = base[i]
                    val c = sample(
                        table,
                        ((px ushr 16) and 0xFF) / 255f,
                        ((px ushr 8) and 0xFF) / 255f,
                        (px and 0xFF) / 255f
                    )
                    out[i] = (0xFF shl 24) or
                        ((c[0] * 255f).roundToInt()
                            .coerceIn(0, 255) shl 16) or
                        ((c[1] * 255f).roundToInt()
                            .coerceIn(0, 255) shl 8) or
                        (c[2] * 255f).roundToInt().coerceIn(0, 255)
                }
            }
            val bmp = Bitmap.createBitmap(
                out, w, h, Bitmap.Config.ARGB_8888)
            thumbCache[id] = bmp
            return bmp
        }
    }

    /** تحليل نص .cube (نقي، قابل لاختبار وحدة). */
    fun parseCube(text: String): FloatArray? {
        var size = 0
        val values = ArrayList<Float>(SIZE * SIZE * SIZE * 3)
        for (line in text.lineSequence()) {
            val t = line.trim()
            if (t.isEmpty() || t.startsWith("#")) continue
            if (t.startsWith("LUT_3D_SIZE")) {
                size = t.substringAfterLast(' ').trim().toIntOrNull() ?: 0
                continue
            }
            if (t[0].isLetter()) continue
            val parts = t.split(Regex("\\s+"))
            if (parts.size < 3) continue
            val r = parts[0].toFloatOrNull() ?: continue
            val g = parts[1].toFloatOrNull() ?: continue
            val b = parts[2].toFloatOrNull() ?: continue
            values.add(r); values.add(g); values.add(b)
        }
        if (size != SIZE || values.size != SIZE * SIZE * SIZE * 3) {
            return null
        }
        return values.toFloatArray()
    }

    /**
     * مزج الجدول مع الهوية بقوة [strength] (نقي): القوة تُخبز
     * في الجدول نفسه معاينةً وتصديراً فلا اختلاف بينهما.
     */
    fun mixed(table: FloatArray, strength: Float): FloatArray {
        val s = strength.coerceIn(0f, 1f)
        if (s >= 0.999f) return table
        val out = FloatArray(table.size)
        val n = SIZE - 1
        var i = 0
        for (b in 0..n) for (g in 0..n) for (r in 0..n) {
            out[i] = r / n.toFloat() + (table[i] - r / n.toFloat()) * s
            out[i + 1] = g / n.toFloat() +
                (table[i + 1] - g / n.toFloat()) * s
            out[i + 2] = b / n.toFloat() +
                (table[i + 2] - b / n.toFloat()) * s
            i += 3
        }
        return out
    }

    /**
     * أطلس معاينة 1089×33 (شرائح أزرق متجاورة) للشييدر،
     * بقوة كاملة دائماً (7.2.3): القوة uniform في الشييدر
     * يُمزج به الناتج مع الأصل، فلا أطلس جديد مع كل خطوة
     * منزلق ولا مفتاح قوة في الكاش. التصدير/الصورة الثابتة
     * يبقيان على الجدول الممزوج نفسه حسابياً.
     */
    fun atlasBitmap(context: Context, id: String): Bitmap? {
        val table = table(context, id) ?: return null
        val key = id
        synchronized(this) {
            atlasCache[key]?.let { return it }
            val mixedTable = table
            val w = SIZE * SIZE
            val pixels = IntArray(w * SIZE)
            var i = 0
            for (b in 0 until SIZE) for (g in 0 until SIZE) {
                for (r in 0 until SIZE) {
                    val x = b * SIZE + r
                    val rr = (mixedTable[i] * 255f).roundToInt()
                        .coerceIn(0, 255)
                    val gg = (mixedTable[i + 1] * 255f).roundToInt()
                        .coerceIn(0, 255)
                    val bb = (mixedTable[i + 2] * 255f).roundToInt()
                        .coerceIn(0, 255)
                    pixels[g * w + x] =
                        (0xFF shl 24) or (rr shl 16) or (gg shl 8) or bb
                    i += 3
                }
            }
            val bmp = Bitmap.createBitmap(pixels, w, SIZE,
                Bitmap.Config.ARGB_8888)
            atlasCache[key] = bmp
            return bmp
        }
    }

    /** كتابة الجدول الممزوج .cube للتصدير (lut3d) وإعادة مساره. */
    fun writeMixedCube(
        context: Context, id: String, strength: Float, dir: File
    ): String? {
        val table = table(context, id) ?: return null
        return try {
            dir.mkdirs()
            val file = File(
                dir, "asset_lut_${id}_${(strength * 100).roundToInt()}.cube"
            )
            if (!file.isFile || file.length() == 0L) {
                val m = mixed(table, strength)
                val sb = StringBuilder(m.size * 8)
                sb.append("TITLE \"Laqta $id\"\nLUT_3D_SIZE $SIZE\n")
                var i = 0
                while (i < m.size) {
                    sb.append(String.format(
                        java.util.Locale.US, "%.6f %.6f %.6f\n",
                        m[i], m[i + 1], m[i + 2]
                    ))
                    i += 3
                }
                file.writeText(sb.toString())
            }
            file.absolutePath
        } catch (e: Exception) {
            null
        }
    }

    /** تطبيق الجدول الممزوج على بكسلات (معاينة صورة ثابتة). */
    fun applyToPixels(
        context: Context, id: String, strength: Float,
        pixels: IntArray
    ): IntArray {
        val table = table(context, id) ?: return pixels
        val m = mixed(table, strength)
        val out = IntArray(pixels.size)
        for (i in pixels.indices) {
            val px = pixels[i]
            val c = sample(
                m,
                ((px ushr 16) and 0xFF) / 255f,
                ((px ushr 8) and 0xFF) / 255f,
                (px and 0xFF) / 255f
            )
            out[i] = (px and (0xFF shl 24)) or
                ((c[0] * 255f).roundToInt().coerceIn(0, 255) shl 16) or
                ((c[1] * 255f).roundToInt().coerceIn(0, 255) shl 8) or
                (c[2] * 255f).roundToInt().coerceIn(0, 255)
        }
        return out
    }

    /** عيّنة جدول عند لون (استيفاء ثلاثي، نقي لاختبار الوحدة). */
    fun sample(
        table: FloatArray, r: Float, g: Float, b: Float
    ): FloatArray {
        val n = SIZE - 1
        fun axis(v: Float): Pair<Int, Float> {
            val x = v.coerceIn(0f, 1f) * n
            val i = x.toInt().coerceAtMost(n - 1)
            return i to (x - i)
        }
        val (ri, rf) = axis(r)
        val (gi, gf) = axis(g)
        val (bi, bf) = axis(b)
        fun at(rr: Int, gg: Int, bb: Int, ch: Int): Float =
            table[((bb * SIZE + gg) * SIZE + rr) * 3 + ch]
        val out = FloatArray(3)
        for (ch in 0..2) {
            val c00 = at(ri, gi, bi, ch) * (1 - rf) +
                at(ri + 1, gi, bi, ch) * rf
            val c10 = at(ri, gi + 1, bi, ch) * (1 - rf) +
                at(ri + 1, gi + 1, bi, ch) * rf
            val c01 = at(ri, gi, bi + 1, ch) * (1 - rf) +
                at(ri + 1, gi, bi + 1, ch) * rf
            val c11 = at(ri, gi + 1, bi + 1, ch) * (1 - rf) +
                at(ri + 1, gi + 1, bi + 1, ch) * rf
            out[ch] = (c00 * (1 - gf) + c10 * gf) * (1 - bf) +
                (c01 * (1 - gf) + c11 * gf) * bf
        }
        return out
    }
}
