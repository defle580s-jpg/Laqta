package com.tharunbirla.librecuts

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/**
 * كتالوج الصوتيات المولّدة داخل التطبيق (3.4): مؤثرات مصنّفة ومقاطع
 * موسيقية قصيرة تُركَّب فعلياً من موجات/نغمات/إيقاع وقت الطلب،
 * وتُسمّى بصدق «مولّدة داخل التطبيق» — لا مكتبة أغانٍ ولا ملفات جاهزة.
 *
 * نقي بلا Android حتى يُختبر: التركيب دالة (زمن، رقم عينة) -> قيمة،
 * والتوليد كسول (عند المعاينة/الإدراج فقط) فلا يمتلئ «خاصتك» ولا
 * يتأخر فتح الورقة بتوليد الكل مقدماً كما كان.
 */
class GeneratedItem(
    val id: String,
    val name: String,
    val category: String,
    val seconds: Double,
    /** "effect" للمؤثرات، "generated_music" للمقاطع الموسيقية المولّدة. */
    val source: String,
    /** كلمات بحث إضافية (مرادفات) لا تظهر في الاسم — 4.0. */
    val keywords: String = "",
    val synth: (t: Double, sampleIndex: Int) -> Double
) {
    val durationMs: Long get() = (seconds * 1000).toLong()
    val isMusic: Boolean get() = source == "generated_music"
    /** نص البحث مطبّعاً مرة واحدة عند بناء الكتالوج لا مع كل حرف (5.2). */
    val searchText: String = normalizeArabicText("$name $category $keywords")
}

/** تطبيع عربي متسامح: ة/ه، ي/ى، همزات، تشكيل وتطويل لا تكسر المطابقة. */
private val WHITESPACE_RUN = Regex("\\s+")

internal fun normalizeArabicText(raw: String): String {
    val out = StringBuilder(raw.length)
    for (ch in raw.lowercase()) {
        when (ch) {
            'إ', 'أ', 'آ' -> out.append('ا')
            'ة' -> out.append('ه')
            'ى', 'ئ' -> out.append('ي')
            'ؤ' -> out.append('و')
            'ـ' -> Unit
            in 'ً'..'ٟ', 'ٰ' -> Unit
            else -> out.append(ch)
        }
    }
    return out.toString().trim().replace(WHITESPACE_RUN, " ")
}

enum class AudioSort { DEFAULT, NAME, SHORTEST, LONGEST }

object GeneratedAudio {

    const val CAT_TRANSITION = "انتقال"
    const val CAT_TAP = "نقر ولمس"
    const val CAT_ALERT = "تنبيه"
    const val CAT_NATURE = "طبيعة"
    const val CAT_MOTION = "حركة"
    const val CAT_MUSIC = "موسيقى مولّدة"

    val categories = listOf(
        CAT_TRANSITION, CAT_TAP, CAT_ALERT, CAT_NATURE, CAT_MOTION, CAT_MUSIC
    )

    fun normalizeArabic(raw: String): String = normalizeArabicText(raw)

    /** كل كلمات البحث يجب أن تظهر في الاسم/الوصف بعد التطبيع. */
    fun matches(name: String, extra: String, query: String): Boolean {
        val q = normalizeArabic(query)
        if (q.isEmpty()) return true
        val hay = normalizeArabic("$name $extra")
        return q.split(' ').all { it.isEmpty() || hay.contains(it) }
    }

    /** كلمات استعلام مطبّعة مرة واحدة لبحث قوائم المكتبة كلها (6.4). */
    fun queryWords(query: String): List<String> =
        normalizeArabic(query).split(' ').filter { it.isNotEmpty() }

    /** مطابقة كلمات جاهزة على نص مطبّع جاهز: لا تطبيع لكل عنصر (6.4). */
    fun matchesWords(normalizedHaystack: String, words: List<String>): Boolean =
        words.all { word -> word in normalizedHaystack }

    fun search(query: String, category: String?): List<GeneratedItem> {
        // الاستعلام يُطبَّع ويُقسَّم مرة واحدة، ونص كل عنصر جاهز (5.2:
        // كان كل حرف بحث يعيد تطبيع الكتالوج كله وبناء Regex لكل عنصر)
        val words = queryWords(query)
        return items.filter {
            (category == null || it.category == category) &&
                matchesWords(it.searchText, words)
        }
    }

    /** فرز عام لأي قائمة صوتيات (جهاز/مفضلة/خاصتك) بلا نسخ منطق. */
    fun <T> sorted(
        list: List<T>, sort: AudioSort,
        name: (T) -> String, durationMs: (T) -> Long
    ): List<T> = when (sort) {
        AudioSort.DEFAULT -> list
        // التطبيع مرة لكل عنصر لا مع كل مقارنة فرز (5.2)
        AudioSort.NAME -> list.map { normalizeArabic(name(it)) to it }
            .sortedBy { it.first }.map { it.second }
        AudioSort.SHORTEST -> list.sortedBy { durationMs(it) }
        AudioSort.LONGEST -> list.sortedByDescending { durationMs(it) }
    }

    /**
     * يركّب عينات 16-bit بمعدل [sampleRate] مع تلاشي طرفين 5ms ضد الطقة.
     * الإنتاج 44100، والاختبارات معدلاً أخفض للسرعة بنفس الصيغ.
     */
    fun renderSamples(item: GeneratedItem, sampleRate: Int): ShortArray {
        val total = max(1, (item.seconds * sampleRate).toInt())
        val samples = ShortArray(total)
        for (i in 0 until total) {
            val t = i.toDouble() / sampleRate
            val fade = min(1.0, min(t, item.seconds - t) / 0.005).coerceAtLeast(0.0)
            val value = (item.synth(t, i) * fade).coerceIn(-1.0, 1.0)
            samples[i] = (value * 32767.0 * 0.9).toInt().toShort()
        }
        return samples
    }

    // ---------- أدوات تركيب ----------

    private fun tone(t: Double, freq: Double): Double = sin(2.0 * PI * freq * t)

    /** طور موجة بتردد ينزلق أسياً من [f0] إلى [f1] خلال [duration]. */
    private fun sweepPhase(t: Double, f0: Double, f1: Double, duration: Double): Double {
        val ratio = f1 / f0
        return 2.0 * PI * f0 * duration / ln(ratio) * (ratio.pow(t / duration) - 1.0)
    }

    /** ضوضاء حتمية (نفس النتيجة كل توليد) في المدى -1..1. */
    private fun noise(index: Int, seed: Int): Double {
        var x = index * 374761393 + seed * 668265263
        x = (x xor (x shr 13)) * 1274126177
        x = x xor (x shr 16)
        return (x and 0xFFFF) / 32767.5 - 1.0
    }

    private fun hash01(index: Int, seed: Int): Double = (noise(index, seed) + 1.0) / 2.0

    /** ضوضاء قيمة ناعمة بمعدل تغيّر [rate] هرتز — رياح/موج/رعد بلا مرشحات ثقيلة. */
    private fun valueNoise(t: Double, rate: Double, seed: Int): Double {
        val x = t * rate
        val i = floor(x).toInt()
        val frac = x - i
        val smooth = frac * frac * (3.0 - 2.0 * frac)
        return noise(i, seed) * (1.0 - smooth) + noise(i + 1, seed) * smooth
    }

    private fun smoothNoise(index: Int, seed: Int): Double {
        var sum = 0.0
        for (k in 0..3) sum += noise(max(0, index - k), seed)
        return sum / 4.0
    }

    private fun attack(t: Double, seconds: Double): Double = min(1.0, t / seconds)

    /** نغمة رنانة بتوافقيات متناقصة (جرس/نغمة موسيقية مقطوفة). */
    private fun pluck(local: Double, freq: Double, decay: Double): Double =
        (tone(local, freq) + 0.45 * tone(local, freq * 2) +
            0.18 * tone(local, freq * 3)) * exp(-local / decay)

    private fun effect(
        id: String, name: String, category: String, seconds: Double,
        keywords: String = "",
        synth: (Double, Int) -> Double
    ) = GeneratedItem(id, name, category, seconds, "effect", keywords, synth)

    // ---------- مقاطع موسيقية مولّدة ----------

    private enum class Wave { PLUCK, PAD, BELL }

    private class MusicSpec(
        val bpm: Double,
        val rootHz: Double,
        val scale: IntArray,
        /** جذر وتر كل مازورة (نصف نغمة عن الجذر) ونوعه: true = صغير. */
        val chords: List<Pair<Int, Boolean>>,
        /** درجات سلم لكل ثُمن نغمة (32 = 4 مازورات)، -1 = سكوت. */
        val melody: IntArray,
        val wave: Wave,
        /** 0 بلا طبول، 1 خفيفة، 2 دافعة. */
        val drums: Int,
        val arp: Boolean = false,
        val drone: Boolean = false,
        /** 4.0: مقاطع أطول (8 مازورات) ونغمة سابعة وتصفيق إيقاعي وصدى لحن. */
        val bars: Int = 4,
        val seventh: Boolean = false,
        val snare: Boolean = false,
        val echo: Boolean = false
    ) {
        val seconds: Double get() = bars * 4.0 * 60.0 / bpm
    }

    private fun musicItem(
        id: String, name: String, spec: MusicSpec, keywords: String = ""
    ): GeneratedItem {
        val beat = 60.0 / spec.bpm
        val eighth = beat / 2.0
        val barLen = beat * 4.0
        // 4.6: مصفوفات النغمات تُبنى مرة لا مع كل عينة (نفس الصوت، توليد أسرع)
        val chordMajor = if (spec.seventh) intArrayOf(0, 4, 7, 11)
            else intArrayOf(0, 4, 7)
        val chordMinor = if (spec.seventh) intArrayOf(0, 3, 7, 10)
            else intArrayOf(0, 3, 7)
        val arpMajor = intArrayOf(0, 4, 7, 12)
        val arpMinor = intArrayOf(0, 3, 7, 12)
        fun freq(semitones: Double): Double =
            spec.rootHz * 2.0.pow(semitones / 12.0)
        fun degreeSemi(degree: Int): Int {
            val len = spec.scale.size
            return spec.scale[((degree % len) + len) % len] +
                12 * Math.floorDiv(degree, len)
        }
        val synth: (Double, Int) -> Double = { t, i ->
            val bar = min(spec.bars - 1, (t / barLen).toInt())
            val barT = t - bar * barLen
            val (chordRoot, minor) = spec.chords[bar % spec.chords.size]
            val chordTones = if (minor) chordMinor else chordMajor
            var value = 0.0
            // وسادة الوتر: نافذة ناعمة لكل مازورة فلا طقة عند الحلقة
            val padEnv = sin(PI * min(1.0, barT / barLen)).pow(0.7)
            val padGain = if (spec.wave == Wave.PAD) 0.16 else 0.07
            chordTones.forEachIndexed { idx, toneSemi ->
                val gain = if (idx == 3) padGain * 0.55 else padGain
                value += tone(t, freq((chordRoot + toneSemi).toDouble())) *
                    padEnv * gain
            }
            if (spec.drone) {
                value += tone(t, freq(0.0)) * 0.12 + tone(t, freq(7.0)) * 0.06
            }
            // باس: جذر الوتر في كل نبضة (أو كل ثُمن في الدافع)
            val bassStep = if (spec.drums == 2) eighth else beat
            val bassLocal = t % bassStep
            value += tone(bassLocal, freq((chordRoot - 12).toDouble())) *
                exp(-bassLocal / (bassStep * 0.9)) * 0.34
            // لحن/أربيج: النغمة الحالية وذيل السابقة
            val step = (t / eighth).toInt()
            for (back in 0..if (spec.echo) 3 else 1) {
                val s = step - back
                if (s < 0) continue
                val degree = spec.melody[s % spec.melody.size]
                if (degree < 0) continue
                val local = t - s * eighth
                val semi = if (spec.arp) {
                    val sBar = min(spec.bars - 1, (s * eighth / barLen).toInt())
                    val (cRoot, cMinor) = spec.chords[sBar % spec.chords.size]
                    val tones = if (cMinor) arpMinor else arpMajor
                    cRoot + tones[degree % tones.size] + 12
                } else {
                    degreeSemi(degree) + 12
                }
                val f = freq(semi.toDouble())
                // صدى اللحن: ذيلا الثُمنين التاليين أخفت (4.0)
                val echoGain = when (back) {
                    0, 1 -> 1.0
                    2 -> 0.32
                    else -> 0.16
                }
                value += echoGain * when (spec.wave) {
                    Wave.PLUCK -> pluck(local, f, eighth * 1.6) * 0.30
                    Wave.BELL -> (tone(local, f) + 0.35 * tone(local, f * 2.76)) *
                        exp(-local / (eighth * 2.2)) * 0.30
                    Wave.PAD -> tone(local, f) *
                        min(1.0, local / (eighth * 0.6)) *
                        exp(-local / (eighth * 2.6)) * 0.24
                }
            }
            // طبول مولّدة: دفعة منخفضة على النبضة وهسيس على الثُمن
            if (spec.drums > 0) {
                val kickLocal = t % beat
                val kickPhase = 2.0 * PI *
                    (48.0 * kickLocal + 70.0 * 0.04 * (1.0 - exp(-kickLocal / 0.04)))
                value += sin(kickPhase) * exp(-kickLocal / 0.11) *
                    if (spec.drums == 2) 0.55 else 0.34
                if (spec.snare) {
                    val beatIndex = (t / beat).toInt() % 4
                    if (beatIndex == 1 || beatIndex == 3) {
                        value += ((noise(i, 47) - smoothNoise(i, 47)) * 0.5 +
                            tone(kickLocal, 190.0) * 0.22) *
                            exp(-kickLocal / 0.07)
                    }
                }
                val hatLocal = (t + eighth) % beat
                if (hatLocal < eighth) {
                    value += (noise(i, 41) - noise(max(0, i - 1), 41)) *
                        exp(-hatLocal / 0.03) *
                        if (spec.drums == 2) 0.16 else 0.09
                }
            }
            value * 0.85
        }
        return GeneratedItem(
            id, name, CAT_MUSIC, spec.seconds, "generated_music", keywords, synth
        )
    }

    private val major = intArrayOf(0, 2, 4, 5, 7, 9, 11)
    private val minorScale = intArrayOf(0, 2, 3, 5, 7, 8, 10)
    private val hijaz = intArrayOf(0, 1, 4, 5, 7, 8, 10)
    private val pentatonic = intArrayOf(0, 2, 4, 7, 9)
    private val dorian = intArrayOf(0, 2, 3, 5, 7, 9, 10)
    private val harmonicMinor = intArrayOf(0, 2, 3, 5, 7, 8, 11)
    // 5.8: مقامات جديدة لمقاطع متميزة فعلاً لا إعادة تلوين
    private val phrygian = intArrayOf(0, 1, 3, 5, 7, 8, 10)
    private val lydian = intArrayOf(0, 2, 4, 6, 7, 9, 11)
    private val minorPentatonic = intArrayOf(0, 3, 5, 7, 10)
    // 6.4: مقامات جديدة لمقاطع متميزة فعلاً لا إعادة تلوين
    private val mixolydian = intArrayOf(0, 2, 4, 5, 7, 9, 10)
    private val melodicMinor = intArrayOf(0, 2, 3, 5, 7, 9, 11)
    private val hijazKar = intArrayOf(0, 1, 4, 5, 7, 8, 11)
    // 7.0: مقامات جديدة لمقاطع متميزة فعلاً لا إعادة تلوين
    private val wholeTone = intArrayOf(0, 2, 4, 6, 8, 10)
    private val bluesScale = intArrayOf(0, 3, 5, 6, 7, 10)
    private val hungarianMinor = intArrayOf(0, 2, 3, 6, 7, 8, 11)

    val items: List<GeneratedItem> = listOf(
        // ===== انتقال =====
        effect("whistle_up", "صفير صاعد", CAT_TRANSITION, 0.7) { t, _ ->
            sin(sweepPhase(t, 600.0, 1800.0, 0.7)) * 0.7 *
                attack(t, 0.03) * exp(-max(0.0, t - 0.45) / 0.12)
        },
        effect("whistle_down", "صفير هابط", CAT_TRANSITION, 0.7) { t, _ ->
            sin(sweepPhase(t, 1800.0, 500.0, 0.7)) * 0.7 *
                attack(t, 0.03) * exp(-max(0.0, t - 0.45) / 0.12)
        },
        effect("whoosh_fast", "انزلاق هواء سريع", CAT_TRANSITION, 0.55) { t, i ->
            val env = sin(PI * t / 0.55).pow(1.5)
            (noise(i, 5) - smoothNoise(i, 5)) * env * 0.85 +
                valueNoise(t, 90.0, 6) * env * 0.25
        },
        effect("whoosh_soft", "انزلاق هواء ناعم", CAT_TRANSITION, 1.4) { t, _ ->
            val env = sin(PI * t / 1.4).pow(2.0)
            (valueNoise(t, 260.0, 8) * 0.6 + valueNoise(t, 70.0, 9) * 0.4) *
                env * 0.8
        },
        effect("slide_funny", "انزلاق مرح هابط صاعد", CAT_TRANSITION, 0.9) { t, _ ->
            val phase = if (t < 0.55) {
                sweepPhase(t, 1400.0, 420.0, 0.55)
            } else {
                sweepPhase(0.55, 1400.0, 420.0, 0.55) +
                    sweepPhase(t - 0.55, 420.0, 980.0, 0.35)
            }
            (sin(phase) + 0.25 * sin(phase * 2)) * 0.55 *
                attack(t, 0.02) * exp(-max(0.0, t - 0.72) / 0.09)
        },
        effect("deep_drop", "هبوط عميق", CAT_TRANSITION, 0.65) { t, i ->
            sin(sweepPhase(t, 170.0, 55.0, 0.55)) * 0.85 *
                attack(t, 0.01) * exp(-max(0.0, t - 0.42) / 0.1) +
                noise(i, 44) * exp(-t / 0.006) * 0.2
        },
        effect("transition_two_tone", "نغمتا انتقال", CAT_TRANSITION, 0.8) { t, _ ->
            var v = pluck(t, 659.25, 0.22) * 0.5
            if (t >= 0.28) v += pluck(t - 0.28, 987.77, 0.3) * 0.5
            v
        },
        effect("paper_flip", "قلب ورقة", CAT_TRANSITION, 0.5, "صفحة كتاب ورق") { t, i ->
            // مسحتان هوائيتان قصيرتان كقلب صفحة، لا انزلاق واحد ممتد
            var v = 0.0
            listOf(0.02, 0.24).forEach { start ->
                if (t >= start && t < start + 0.24) {
                    val l = t - start
                    v += (noise(i, 51) - smoothNoise(i, 51)) *
                        sin(PI * l / 0.24).pow(1.5) * 0.8 +
                        valueNoise(t, 700.0, 52) * sin(PI * l / 0.24) * 0.3
                }
            }
            v
        },
        effect("reverse_swoosh", "سحب هواء عكسي", CAT_TRANSITION, 2.15, "عكسي شفط انتقال") { t, i ->
            // يتصاعد حتى قطع مفاجئ عند النهاية (عكس الانزلاق الناعم)
            val env = (t / 2.15).pow(2.2)
            ((noise(i, 53) - smoothNoise(i, 53)) * 0.6 +
                valueNoise(t, 180.0, 54) * 0.3 +
                sin(sweepPhase(t, 700.0, 2400.0, 2.15)) * 0.38) * env
        },
        effect("sparkle_rise", "لمعان صاعد", CAT_TRANSITION, 1.15, "نجوم بريق سحر ظهور") { t, _ ->
            var v = 0.0
            val notes = doubleArrayOf(1568.0, 2093.0, 2637.0, 3136.0, 4186.0)
            notes.forEachIndexed { idx, f ->
                val start = idx * 0.16
                if (t >= start) {
                    val l = t - start
                    v += (tone(l, f) + 0.3 * tone(l, f * 2.02)) *
                        exp(-l / 0.22) * (0.22 + idx * 0.05)
                }
            }
            v
        },
        effect("chord_swell", "وتر متصاعد", CAT_TRANSITION, 1.9, "وتر ظهور تصاعد") { t, _ ->
            // أربع نغمات وتر تدخل متتابعة وتتصاعد ثم تذوب
            var v = 0.0
            for (k in 0..3) {
                val start = k * 0.18
                if (t < start) continue
                val f = when (k) {
                    0 -> 261.63; 1 -> 329.63; 2 -> 392.0; else -> 523.25
                }
                val env = min(1.0, (t - start) / 0.45) *
                    exp(-max(0.0, t - 1.25) / 0.28)
                v += tone(t, f) * env * 0.22
            }
            v
        },
        effect("bass_riser", "صعود باس عميق", CAT_TRANSITION, 1.05, "باس صعود تشويق") { t, _ ->
            val gate = 0.6 + 0.4 * sin(2.0 * PI * (2.5 * t + 6.0 * t * t))
            sin(sweepPhase(t, 55.0, 190.0, 1.05)) * gate * 0.85 *
                attack(t, 0.05) * exp(-max(0.0, t - 0.88) / 0.07)
        },
        effect("glitch_stutter", "تقطيع رقمي", CAT_TRANSITION, 0.85, "خلل رقمي تقطيع") { t, i ->
            // دفعات نغمية قصيرة بفواصل غير منتظمة كعطل رقمي
            val seg = when {
                t < 0.09 -> 0; t in 0.14..0.20 -> 1; t in 0.27..0.42 -> 2
                t in 0.50..0.56 -> 3; t in 0.63..0.80 -> 4; else -> -1
            }
            if (seg < 0) 0.0 else {
                val start = when (seg) {
                    0 -> 0.0; 1 -> 0.14; 2 -> 0.27; 3 -> 0.50; else -> 0.63
                }
                val len = when (seg) {
                    0 -> 0.09; 1 -> 0.06; 2 -> 0.15; 3 -> 0.06; else -> 0.17
                }
                val f = when (seg) {
                    0 -> 880.0; 1 -> 1320.0; 2 -> 660.0; 3 -> 1760.0; else -> 990.0
                }
                val l = t - start
                ((tone(l, f) + 0.4 * tone(l, f * 3)) * 0.5 +
                    noise(i, 70 + seg) * 0.22) * sin(PI * l / len)
            }
        },
        // ===== 5.2: انتقال إضافي =====
        effect("laser_zap", "شعاع ليزر قصير", CAT_TRANSITION, 0.42, "ليزر شعاع خيال") { t, _ ->
            (sin(sweepPhase(t, 2600.0, 650.0, 0.42)) +
                0.35 * sin(sweepPhase(t, 5200.0, 1300.0, 0.42))) *
                0.55 * attack(t, 0.008) * exp(-t / 0.16)
        },
        effect("portal_cross", "بوابة صوتية متقاطعة", CAT_TRANSITION, 1.3, "بوابة خيال انتقال عبور") { t, _ ->
            // نغمتان تتقاطعان: واحدة تصعد وأخرى تهبط فوق طنين منخفض
            val env = sin(PI * t / 1.3).pow(1.2)
            (sin(sweepPhase(t, 300.0, 920.0, 1.3)) * 0.38 +
                sin(sweepPhase(t, 920.0, 300.0, 1.3)) * 0.38 +
                tone(t, 75.0) * 0.3) * env
        },
        effect("water_ripple", "تموّج ماء للانتقال", CAT_TRANSITION, 0.95, "ماء تموج انتقال قطرات") { t, _ ->
            var v = 0.0
            for (k in 0..3) {
                val start = k * 0.22
                if (t in start..start + 0.2) {
                    val l = t - start
                    val f0 = 950.0 - k * 120.0
                    v += sin(sweepPhase(l, f0, f0 * 1.55, 0.16)) *
                        sin(PI * l / 0.2).pow(1.4) * (0.55 - k * 0.07)
                }
            }
            v
        },
        // ===== 5.8: انتقال إضافي =====
        effect("tom_fill", "ضربات طبل انتقالية", CAT_TRANSITION, 0.72, "طبل ضربات انتقال إيقاع") { t, i ->
            var v = 0.0
            for (k in 0..3) {
                val start = k * 0.18
                if (t < start) continue
                val l = t - start
                val f = when (k) { 0 -> 220.0; 1 -> 185.0; 2 -> 155.0; else -> 118.0 }
                v += tone(l, f) * exp(-l / 0.085) * (0.52 + k * 0.09) +
                    noise(i, 120 + k) * exp(-l / 0.005) * 0.28
            }
            v
        },
        effect("bubble_rise", "فقاعات ماء متصاعدة", CAT_TRANSITION, 1.6, "فقاعات ماء صعود انتقال") { t, _ ->
            var v = valueNoise(t, 300.0, 124) * 0.1 * sin(PI * t / 1.6)
            for (k in 0..9) {
                val start = k * 0.15
                if (t in start..start + 0.14) {
                    val l = t - start
                    val f0 = 420.0 + k * 95.0
                    v += sin(sweepPhase(l, f0, f0 * 1.85, 0.11)) *
                        sin(PI * l / 0.14).pow(1.3) * 0.5
                }
            }
            v
        },
        effect("tape_rewind", "إرجاع شريط سريع", CAT_TRANSITION, 2.45, "شريط إرجاع كاسيت سريع") { t, i ->
            // دفعات منفصلة بصمت بينها، كل دفعة تنحدر حدتها من جديد
            // (صيغة متصلة كانت شبه مكررة لسحب الهواء العكسي ببصمتها)
            val seg = (t / 0.35).toInt()
            val l = t - seg * 0.35
            if (l > 0.22) 0.0 else {
                val f0 = 2100.0 - seg * 130.0
                (sin(sweepPhase(l, f0, f0 * 0.45, 0.22)) * 0.42 +
                    (noise(i, 125) - smoothNoise(i, 125)) * 0.3) *
                    sin(PI * l / 0.22).pow(0.8)
            }
        },
        // ===== 6.4: انتقال إضافي =====
        effect("vinyl_scratch", "خدش أسطوانة انتقالية", CAT_TRANSITION, 0.98, "أسطوانة خدش دي جي انتقال") { t, i ->
            // أربع دفعات ذهاباً وإياباً بصمت قصير بينها
            val seg = min(3, (t / 0.245).toInt())
            val l = t - seg * 0.245
            if (l > 0.19) 0.0 else {
                val f0 = if (seg % 2 == 0) 1500.0 else 620.0
                val f1 = if (seg % 2 == 0) 620.0 else 1500.0
                (sin(sweepPhase(l, f0, f1, 0.19)) * 0.4 +
                    (noise(i, 160 + seg) - smoothNoise(i, 160 + seg)) * 0.34) *
                    sin(PI * l / 0.19).pow(0.75)
            }
        },
        effect("harp_gliss", "انزلاق قيثارة صاعد", CAT_TRANSITION, 1.32, "قيثارة انزلاق أوتار صعود") { t, _ ->
            var v = 0.0
            for (k in 0..13) {
                val start = k * 0.072
                if (t < start) continue
                val f = 523.25 * 2.0.pow(k * 2.0 / 12.0)
                v += pluck(t - start, f, 0.34) * (0.2 + k * 0.016)
            }
            v
        },
        effect("pulse_accel", "نبضات إلكترونية متسارعة", CAT_TRANSITION, 1.68, "نبضات تسارع إلكتروني انتقال") { t, _ ->
            var v = 0.0
            for (k in 0..9) {
                // فواصل تنكمش: البدايات تربيعية لا منتظمة
                val start = 1.5 * (k / 10.0) * (k / 10.0) + k * 0.012
                if (t in start..start + 0.09) {
                    val l = t - start
                    v += tone(l, 660.0 + k * 95.0) *
                        sin(PI * l / 0.09).pow(1.2) * 0.62
                }
            }
            v
        },
        // ===== 7.0: انتقال إضافي =====
        effect("spring_boing", "نابض كرتوني يرتد", CAT_TRANSITION, 1.02, "نابض كرتون ارتداد مرح قفزة") { t, _ ->
            // حدة تتأرجح وتخفت كزنبرك يهتز بعد شدّه
            val phase = 2.0 * PI * (150.0 * t +
                95.0 * (1.0 - exp(-t / 0.16)) +
                26.0 * sin(2.0 * PI * 6.5 * t) * exp(-t / 0.42))
            (sin(phase) + 0.3 * sin(phase * 2.0)) * 0.62 *
                attack(t, 0.01) * exp(-t / 0.5) *
                (0.72 + 0.28 * sin(2.0 * PI * 6.5 * t))
        },
        effect("radio_tuning", "بحث محطة راديو", CAT_TRANSITION, 1.54, "راديو محطة بحث تشويش تردد") { t, i ->
            // مقاطع قصيرة: تشويش ونغمة مختلفة كل مرة كتدوير مؤشر الراديو
            val seg = min(6, (t / 0.22).toInt())
            val l = t - seg * 0.22
            if (l > 0.17) 0.0 else {
                val f = when (seg) {
                    0 -> 440.0; 1 -> 880.0; 2 -> 587.0; 3 -> 1175.0
                    4 -> 698.0; 5 -> 988.0; else -> 523.0
                }
                ((noise(i, 300 + seg) - smoothNoise(i, 300 + seg)) * 0.4 +
                    tone(l, f) * 0.34 + tone(l, f * 1.5) * 0.14) *
                    sin(PI * l / 0.17).pow(0.9)
            }
        },
        effect("reverse_cymbal", "صنج معكوس متصاعد", CAT_TRANSITION, 1.86, "صنج معكوس تصاعد ذروة انتقال") { t, i ->
            // موجتا تصاعد معدنّيتان بينهما صمت، والثانية تُقطع عند
            // الذروة (تصاعد واحد أملس كان شبه مكرر لسحب الهواء العكسي)
            val env = if (t < 0.82) (t / 0.82).pow(2.2) * 0.62
                else if (t < 1.04) 0.0
                else ((t - 1.04) / 0.82).pow(2.0)
            ((noise(i, 310) - smoothNoise(i, 310)) * 0.72 +
                tone(t, 5230.0) * 0.1 + tone(t, 7410.0) * 0.07) * env
        },
        // ===== نقر ولمس =====
        effect("click", "نقرة", CAT_TAP, 0.12) { t, i ->
            tone(t, 1600.0) * exp(-t / 0.02) * 0.8 +
                noise(i, 7) * exp(-t / 0.004) * 0.45
        },
        effect("click_double", "نقرة مزدوجة", CAT_TAP, 0.34) { t, i ->
            var v = tone(t, 1500.0) * exp(-t / 0.018) * 0.75 +
                noise(i, 7) * exp(-t / 0.004) * 0.4
            if (t >= 0.16) {
                val l = t - 0.16
                v += tone(l, 1900.0) * exp(-l / 0.018) * 0.75 +
                    noise(i, 12) * exp(-l / 0.004) * 0.4
            }
            v
        },
        effect("wood_tock", "طقة خشبية", CAT_TAP, 0.3) { t, i ->
            (tone(t, 820.0) + 0.5 * tone(t, 1240.0)) * exp(-t / 0.045) * 0.7 +
                noise(i, 13) * exp(-t / 0.003) * 0.3
        },
        effect("button_blip", "زر إلكتروني", CAT_TAP, 0.22) { t, _ ->
            val env = attack(t, 0.005) * exp(-max(0.0, t - 0.1) / 0.035)
            (tone(t, 1046.5) + tone(t, 3139.5) / 3.0) * env * 0.55
        },
        effect("pop", "فرقعة", CAT_TAP, 0.35) { t, i ->
            smoothNoise(i, 11) * exp(-t / 0.07) * 1.1 +
                tone(t, 85.0) * exp(-t / 0.09) * 0.55
        },
        effect("bubble", "فقاعتان صاعدتان", CAT_TAP, 0.55) { t, _ ->
            // فقاعتان قصيرتان منفصلتان لا صفير واحد ممتد
            var v = 0.0
            listOf(0.0 to 480.0, 0.24 to 640.0).forEach { (start, f0) ->
                if (t >= start && t < start + 0.2) {
                    val l = t - start
                    v += sin(sweepPhase(l, f0, f0 * 1.9, 0.16)) * 0.62 *
                        sin(PI * l / 0.2).pow(1.5)
                }
            }
            v
        },
        effect("keyboard", "كتابة لوحة مفاتيح", CAT_TAP, 1.6) { t, i ->
            var v = 0.0
            for (k in 0 until 9) {
                val start = k * 0.17 + hash01(k, 17) * 0.05
                if (t >= start) {
                    val l = t - start
                    v += (tone(l, 1300.0 + hash01(k, 18) * 700.0) *
                        exp(-l / 0.014) * 0.5 +
                        noise(i, 19 + k) * exp(-l / 0.003) * 0.35)
                }
            }
            v
        },
        effect("glass_tap", "نقر زجاجي", CAT_TAP, 1.3, "زجاج كأس رنين") { t, i ->
            // نقرتا زجاج برنين طويل (بصمة واحدة كانت تشبه انزلاق الهواء)
            var v = (tone(t, 1180.0) + 0.45 * tone(t, 1760.0) +
                0.2 * tone(t, 2490.0)) * exp(-t / 0.24) * 0.55 +
                noise(i, 55) * exp(-t / 0.003) * 0.25
            if (t >= 0.52) {
                val l = t - 0.52
                v += (tone(l, 1400.0) + 0.45 * tone(l, 2090.0)) *
                    exp(-l / 0.22) * 0.42 +
                    noise(i, 69) * exp(-l / 0.003) * 0.2
            }
            v
        },
        effect("switch_toggle", "مفتاح تشغيل", CAT_TAP, 0.26, "زر مفتاح كهرباء") { t, i ->
            var v = (tone(t, 420.0) + 0.5 * tone(t, 840.0)) *
                exp(-t / 0.02) * 0.6 + noise(i, 56) * exp(-t / 0.004) * 0.4
            if (t >= 0.14) {
                val l = t - 0.14
                v += (tone(l, 640.0) + 0.5 * tone(l, 1280.0)) *
                    exp(-l / 0.025) * 0.65 +
                    noise(i, 57) * exp(-l / 0.004) * 0.4
            }
            v
        },
        effect("finger_snap", "طقطقة أصابع", CAT_TAP, 0.18, "أصابع طقطقة إيقاع") { t, i ->
            (noise(i, 71) - smoothNoise(i, 71)) * exp(-t / 0.018) * 0.8 +
                tone(t, 1900.0) * exp(-t / 0.012) * 0.5 +
                tone(t, 320.0) * exp(-t / 0.03) * 0.35
        },
        effect("stone_clicks", "نقر حجرتين", CAT_TAP, 0.48, "حجر نقر طبيعي") { t, i ->
            var v = (tone(t, 980.0) + 0.5 * tone(t, 1470.0)) *
                exp(-t / 0.025) * 0.65 + noise(i, 72) * exp(-t / 0.004) * 0.35
            if (t >= 0.27) {
                val l = t - 0.27
                v += (tone(l, 760.0) + 0.5 * tone(l, 1140.0)) *
                    exp(-l / 0.03) * 0.6 + noise(i, 73) * exp(-l / 0.004) * 0.3
            }
            v
        },
        effect("dice_roll", "رمي نرد على طاولة", CAT_TAP, 1.05, "نرد لعب طاولة") { t, i ->
            // طقطقات خشبية غير منتظمة تخفت وتتباعد حتى تستقر
            var v = smoothNoise(i, 85) * exp(-t / 0.5) * 0.12
            for (k in 0..4) {
                val start = when (k) {
                    0 -> 0.0; 1 -> 0.16; 2 -> 0.3; 3 -> 0.52; else -> 0.78
                }
                if (t < start) continue
                val f = when (k) {
                    0 -> 820.0; 1 -> 1050.0; 2 -> 740.0; 3 -> 960.0; else -> 680.0
                }
                val gain = 0.55 - k * 0.07
                val l = t - start
                v += (tone(l, f) + 0.5 * tone(l, f * 1.6)) *
                    exp(-l / 0.035) * gain +
                    noise(i, 86 + k) * exp(-l / 0.005) * 0.3
            }
            v
        },
        // ===== 5.2: نقر إضافي =====
        effect("pen_clicks", "نقرات قلم", CAT_TAP, 0.62, "قلم نقر كتابة") { t, i ->
            var v = 0.0
            for (k in 0..2) {
                val start = k * 0.19
                if (t < start) continue
                val l = t - start
                val f = if (k == 2) 1750.0 else 2250.0
                v += tone(l, f) * exp(-l / 0.013) * 0.6 +
                    noise(i, 93 + k) * exp(-l / 0.004) * 0.45
            }
            v
        },
        effect("water_drop", "قطرة ماء واحدة", CAT_TAP, 0.5, "قطرة ماء تنقيط") { t, i ->
            sin(sweepPhase(t, 620.0, 1280.0, 0.34)) * 0.62 *
                sin(PI * min(1.0, t / 0.42)).pow(1.3) +
                noise(i, 96) * exp(-t / 0.006) * 0.18
        },
        effect("key_turn", "مفتاح يدور في قفل", CAT_TAP, 0.85, "مفتاح قفل باب") { t, i ->
            var v = 0.0
            for (k in 0..2) {
                val start = k * 0.27
                if (t < start) continue
                val l = t - start
                v += (tone(l, 2750.0 + k * 350.0) +
                    0.5 * tone(l, 4150.0 + k * 300.0)) *
                    exp(-l / 0.032) * 0.42 +
                    noise(i, 97 + k) * exp(-l / 0.005) * 0.3
            }
            if (t >= 0.66) {
                val l = t - 0.66
                v += tone(l, 185.0) * exp(-l / 0.05) * 0.65 +
                    noise(i, 100) * exp(-l / 0.006) * 0.35
            }
            v
        },
        // ===== 5.8: نقر إضافي =====
        effect("cork_pop", "فرقعة فلينة زجاجة", CAT_TAP, 0.42, "فلينة زجاجة فرقعة فتح") { t, i ->
            var v = tone(t, 175.0) * exp(-t / 0.03) * 0.9 +
                noise(i, 126) * exp(-t / 0.008) * 0.65
            if (t >= 0.12) {
                val l = t - 0.12
                val env = sin(PI * min(1.0, l / 0.3)).pow(1.5)
                v += ((noise(i, 127) - smoothNoise(i, 127)) * 0.36 +
                    valueNoise(t, 900.0, 128) * 0.2) * env
            }
            v
        },
        effect("mouse_clicks", "نقرات فأرة حاسوب", CAT_TAP, 0.9, "فأرة حاسوب نقر عجلة") { t, i ->
            var v = 0.0
            for (k in 0..3) {
                val start = when (k) { 0 -> 0.0; 1 -> 0.13; 2 -> 0.48; else -> 0.61 }
                if (t < start) continue
                val l = t - start
                v += tone(l, if (k % 2 == 0) 950.0 else 820.0) *
                    exp(-l / 0.015) * 0.62 +
                    noise(i, 129 + k) * exp(-l / 0.004) * 0.38
            }
            for (k in 0..2) {
                val start = 0.74 + k * 0.07
                if (t < start) continue
                v += tone(t - start, 1420.0) * exp(-(t - start) / 0.008) * 0.34
            }
            v
        },
        effect("chalk_taps", "نقر طبشورة على سبورة", CAT_TAP, 1.15, "طبشورة سبورة نقر مدرسة") { t, i ->
            var v = 0.0
            for (k in 0..3) {
                val start = when (k) { 0 -> 0.0; 1 -> 0.24; 2 -> 0.5; else -> 0.78 }
                if (t < start) continue
                val l = t - start
                v += tone(l, 1720.0 + k * 130.0) * exp(-l / 0.02) * 0.55 +
                    (noise(i, 133 + k) - smoothNoise(i, 133 + k)) *
                    exp(-l / 0.012) * 0.4
            }
            if (t in 0.93..1.13) {
                val l = t - 0.93
                v += sin(sweepPhase(l, 2550.0, 3450.0, 0.2)) *
                    sin(PI * l / 0.2) * 0.2
            }
            v
        },
        // ===== 6.4: نقر إضافي =====
        effect("tambourine_shake", "هزّ دفّ صغير", CAT_TAP, 1.22, "دف هز إيقاع أجراس") { t, i ->
            var v = 0.0
            for (k in 0..2) {
                val start = k * 0.42
                if (t < start) continue
                val l = t - start
                val env = sin(PI * min(1.0, l / 0.34)).pow(1.4)
                v += ((noise(i, 170 + k) - smoothNoise(i, 170 + k)) * 0.42 +
                    tone(l, 5230.0 + k * 420.0) * exp(-l / 0.07) * 0.3 +
                    tone(l, 6840.0 - k * 300.0) * exp(-l / 0.05) * 0.22) * env
            }
            v
        },
        effect("typewriter_keys", "آلة كاتبة وجرسها", CAT_TAP, 1.88, "آلة كاتبة مفاتيح جرس كتابة") { t, i ->
            var v = 0.0
            for (k in 0..7) {
                val start = when (k) {
                    0 -> 0.0; 1 -> 0.16; 2 -> 0.29; 3 -> 0.47
                    4 -> 0.6; 5 -> 0.82; 6 -> 0.95; else -> 1.1
                }
                if (t < start) continue
                val l = t - start
                v += tone(l, 240.0 + k * 18.0) * exp(-l / 0.022) * 0.66 +
                    noise(i, 180 + k) * exp(-l / 0.006) * 0.42
            }
            if (t >= 1.26) {
                val l = t - 1.26
                v += (tone(l, 2093.0) + 0.35 * tone(l, 3136.0)) *
                    exp(-l / 0.3) * 0.42
            }
            if (t in 1.42..1.8) {
                val l = t - 1.42
                v += valueNoise(t, 640.0, 189) *
                    sin(PI * l / 0.38).pow(1.3) * 0.34
            }
            v
        },
        effect("domino_fall", "سقوط قطع دومينو", CAT_TAP, 2.08, "دومينو سقوط قطع متتالية") { t, i ->
            var v = 0.0
            for (k in 0..15) {
                // تتسارع القطع وتهبط حدة نقرها كلما تقدّم السقوط
                val start = 1.72 * (k / 16.0).pow(1.35)
                if (t < start) continue
                val l = t - start
                v += tone(l, 1850.0 - k * 68.0) * exp(-l / 0.016) * 0.56 +
                    noise(i, 190 + k) * exp(-l / 0.004) * 0.3
            }
            if (t >= 1.86) {
                val l = t - 1.86
                v += tone(l, 148.0) * exp(-l / 0.07) * 0.66 +
                    smoothNoise(i, 207) * exp(-l / 0.03) * 0.4
            }
            v
        },
        // ===== 7.0: نقر إضافي =====
        effect("triangle_ding", "رنين مثلث موسيقي", CAT_TAP, 1.13, "مثلث موسيقي رنين نقر معدن") { t, _ ->
            var v = 0.0
            for (k in 0..2) {
                val start = when (k) { 0 -> 0.0; 1 -> 0.34; else -> 0.78 }
                if (t < start) continue
                val l = t - start
                v += (tone(l, 1568.0) + 0.55 * tone(l, 2350.0) +
                    0.3 * tone(l, 3951.0)) * exp(-l / 0.2) *
                    when (k) { 0 -> 0.5; 1 -> 0.34; else -> 0.44 }
            }
            v
        },
        effect("bubble_wrap", "فرقعة فقاعات تغليف", CAT_TAP, 1.67, "فقاعات تغليف فرقعة ضغط مرح") { t, i ->
            var v = 0.0
            for (k in 0..8) {
                val start = when (k) {
                    0 -> 0.02; 1 -> 0.19; 2 -> 0.31; 3 -> 0.55; 4 -> 0.72
                    5 -> 0.98; 6 -> 1.13; 7 -> 1.34; else -> 1.5
                }
                if (t in start..start + 0.07) {
                    val l = t - start
                    v += sin(sweepPhase(l, 720.0 - k * 32.0, 170.0, 0.05)) *
                        exp(-l / 0.018) * 0.72 +
                        noise(i, 320 + k) * exp(-l / 0.004) * 0.3
                }
            }
            v
        },
        effect("keys_jangle", "خشخشة مفاتيح معدنية", CAT_TAP, 0.68, "مفاتيح خشخشة معدن سلسلة") { t, i ->
            var v = 0.0
            for (k in 0..2) {
                val start = k * 0.24 + if (k == 1) 0.04 else 0.0
                if (t < start) continue
                val l = t - start
                val f = 3180.0 + k * 863.0
                v += (tone(l, f) + 0.6 * tone(l, f * 1.34) +
                    0.35 * tone(l, f * 1.87)) * exp(-l / 0.018) * 0.46 +
                    (noise(i, 330 + k) - smoothNoise(i, 330 + k)) *
                    exp(-l / 0.01) * 0.38
            }
            v
        },
        // ===== تنبيه =====
        effect("bell_alert", "جرس تنبيه", CAT_ALERT, 1.4) { t, _ ->
            val local = t % 0.7
            (tone(local, 880.0) + 0.5 * tone(local, 1318.0) +
                0.25 * tone(local, 1760.0)) * exp(-local / 0.32) * 0.5
        },
        effect("countdown", "عدّ تنازلي", CAT_ALERT, 2.2) { t, _ ->
            var value = 0.0
            val beeps = listOf(
                Triple(0.0, 1000.0, 0.16), Triple(0.55, 1000.0, 0.16),
                Triple(1.1, 1000.0, 0.16), Triple(1.65, 1568.0, 0.45)
            )
            beeps.forEach { (start, freq, length) ->
                if (t >= start && t < start + length) {
                    val local = t - start
                    val envelope = min(1.0, min(local, length - local) / 0.015)
                        .coerceAtLeast(0.0)
                    value += tone(local, freq) * envelope * 0.65
                }
            }
            value
        },
        effect("success", "نغمة نجاح صاعدة", CAT_ALERT, 1.0) { t, _ ->
            val notes = doubleArrayOf(523.25, 659.25, 783.99, 1046.5)
            var value = 0.0
            notes.forEachIndexed { index, freq ->
                val start = index * 0.16
                if (t >= start) value += pluck(t - start, freq, 0.28) * 0.42
            }
            value
        },
        effect("error_tone", "نغمة خطأ هابطة", CAT_ALERT, 0.75) { t, _ ->
            var v = 0.0
            listOf(0.0 to 392.0, 0.3 to 311.0).forEach { (start, freq) ->
                if (t >= start && t < start + 0.26) {
                    val l = t - start
                    val env = attack(l, 0.01) *
                        min(1.0, (0.26 - l) / 0.03).coerceAtLeast(0.0)
                    v += (tone(l, freq) + 0.3 * tone(l, freq * 3)) * env * 0.5
                }
            }
            v
        },
        effect("doorbell", "جرس باب", CAT_ALERT, 1.6) { t, _ ->
            var v = pluck(t, 659.25, 0.45) * 0.55
            if (t >= 0.55) v += pluck(t - 0.55, 523.25, 0.6) * 0.55
            v
        },
        effect("beep_double", "تنبيه مزدوج", CAT_ALERT, 0.7) { t, _ ->
            var v = 0.0
            listOf(0.0, 0.32).forEach { start ->
                if (t >= start && t < start + 0.18) {
                    val l = t - start
                    val env = min(1.0, min(l, 0.18 - l) / 0.012).coerceAtLeast(0.0)
                    v += tone(l, 1318.5) * env * 0.6
                }
            }
            v
        },
        effect("phone_ring", "رنين هاتف بسيط", CAT_ALERT, 2.4) { t, _ ->
            val burst = (t % 1.2) < 0.8
            if (!burst) 0.0 else {
                val tremolo = if ((t * 20).toInt() % 2 == 0) 1.0 else 0.25
                (tone(t, 1046.5) + tone(t, 1318.5)) * 0.28 * tremolo *
                    attack(t % 1.2, 0.02)
            }
        },
        effect("alarm_soft", "إنذار ناعم متدرج", CAT_ALERT, 1.8) { t, _ ->
            val freq = 740.0 + 260.0 * sin(2.0 * PI * 1.4 * t)
            tone(t, freq) * 0.42 * attack(t, 0.15) *
                exp(-max(0.0, t - 1.45) / 0.16)
        },
        effect("message_chime", "تنبيه رسالة", CAT_ALERT, 0.62, "رسالة إشعار واتساب") { t, _ ->
            var v = 0.0
            listOf(0.0 to 880.0, 0.24 to 1174.7).forEach { (start, f) ->
                if (t >= start && t < start + 0.2) {
                    val l = t - start
                    val env = sin(PI * l / 0.2).pow(1.2)
                    v += (tone(l, f) + 0.25 * tone(l, f * 2)) * env * 0.55
                }
            }
            v
        },
        effect("two_tone_alarm", "صفارة تنبيه متناوبة", CAT_ALERT, 1.7, "إنذار صفارة طوارئ") { t, _ ->
            val f = if ((t / 0.28).toInt() % 2 == 0) 660.0 else 880.0
            val local = t % 0.28
            val env = min(1.0, min(local, 0.28 - local) / 0.02)
                .coerceAtLeast(0.0)
            (tone(t, f) + 0.28 * tone(t, f * 3)) * env * 0.48 *
                attack(t, 0.03) * exp(-max(0.0, t - 1.5) / 0.1)
        },
        effect("warning_chirps", "صفارتا تحذير قصيرتان", CAT_ALERT, 0.5, "تحذير صفارة تنبيه") { t, _ ->
            var v = 0.0
            for (k in 0..1) {
                val start = k * 0.26
                if (t in start..start + 0.18) {
                    val l = t - start
                    v += (sin(sweepPhase(l, 1500.0, 850.0, 0.18)) +
                        0.25 * sin(sweepPhase(l, 3000.0, 1700.0, 0.18))) *
                        sin(PI * l / 0.18) * 0.55
                }
            }
            v
        },
        effect("soft_triple_chime", "رنين هادئ ثلاثي", CAT_ALERT, 1.25, "رنين هادئ إشعار") { t, _ ->
            var v = 0.0
            for (k in 0..2) {
                val start = k * 0.42
                if (t in start..start + 0.36) {
                    val l = t - start
                    val f = when (k) { 0 -> 1046.5; 1 -> 880.0; else -> 739.99 }
                    v += (tone(l, f) + 0.3 * tone(l, f * 2)) *
                        sin(PI * l / 0.36).pow(1.3) * 0.55
                }
            }
            v
        },
        effect("old_alarm_clock", "رنين منبه قديم", CAT_ALERT, 2.05, "منبه قديم استيقاظ") { t, i ->
            // ثلاث دفعات ضربات معدنية سريعة بينها صمت
            val active = t < 0.6 || t in 0.95..1.55 || t >= 1.8
            if (!active) 0.0 else {
                val strike = (t / 0.075).toInt()
                val l = t % 0.075
                val f = if (strike % 2 == 0) 1244.0 else 1479.0
                (tone(l, f) + 0.4 * tone(l, f * 2.7)) *
                    exp(-l / 0.03) * 0.55 +
                    noise(i, 74) * exp(-l / 0.006) * 0.2
            }
        },
        // ===== 5.2: تنبيه إضافي =====
        effect("referee_whistle", "صفرتا حكم", CAT_ALERT, 0.78, "حكم صفارة مباراة رياضة") { t, _ ->
            // صفرتان منفصلتان بصمت بينهما، لا نفخة واحدة ممتدة
            val active = t < 0.28 || t >= 0.44
            if (!active) 0.0 else {
                val l = if (t < 0.28) t else t - 0.44
                val len = if (t < 0.28) 0.28 else 0.34
                val tremolo = 0.68 + 0.32 * sin(2.0 * PI * 27.0 * l)
                tone(l, 2180.0) * tremolo * 0.52 *
                    sin(PI * min(1.0, l / len)).pow(0.6)
            }
        },
        effect("service_bell", "جرس خدمة", CAT_ALERT, 2.3, "جرس خدمة استقبال مكتب") { t, i ->
            (tone(t, 1568.0) + 0.55 * tone(t, 2093.0) +
                0.3 * tone(t, 2637.0) + 0.15 * tone(t, 3520.0)) *
                exp(-t / 0.68) * 0.48 +
                noise(i, 101) * exp(-t / 0.004) * 0.3
        },
        effect("notification_steps", "إشعار ثلاث نغمات متقطعة", CAT_ALERT, 0.72, "إشعار نغمات رسالة") { t, _ ->
            var v = 0.0
            for (k in 0..2) {
                val start = k * 0.2
                if (t in start..start + 0.13) {
                    val l = t - start
                    val f = when (k) { 0 -> 880.0; 1 -> 1174.7; else -> 1568.0 }
                    v += (tone(l, f) + 0.25 * tone(l, f * 2)) *
                        sin(PI * l / 0.13) * 0.55
                }
            }
            v
        },
        // ===== 5.8: تنبيه إضافي =====
        effect("microwave_beeps", "صفارات ميكروويف", CAT_ALERT, 1.05, "ميكروويف مطبخ صفارة انتهاء") { t, _ ->
            var v = tone(t, 118.0) * 0.055 * attack(t, 0.05)
            for (k in 0..2) {
                val start = k * 0.34
                if (t in start..start + 0.24) {
                    val l = t - start
                    val env = min(1.0, min(l, 0.24 - l) / 0.014).coerceAtLeast(0.0)
                    v += (tone(l, 2093.0) + 0.3 * tone(l, 6279.0)) * env * 0.5
                }
            }
            v
        },
        effect("elevator_ding", "رنين مصعد وبابه", CAT_ALERT, 1.95, "مصعد رنين باب وصول") { t, _ ->
            var v = (tone(t, 880.0) + 0.4 * tone(t, 1760.0)) *
                exp(-t / 0.42) * 0.52
            if (t in 0.55..0.95) {
                val l = t - 0.55
                v += valueNoise(t, 520.0, 137) * sin(PI * l / 0.4) * 0.2
            }
            if (t >= 1.05) {
                val l = t - 1.05
                v += (tone(l, 659.25) + 0.4 * tone(l, 1318.5)) *
                    exp(-l / 0.55) * 0.52
            }
            v
        },
        effect("monitor_beeps", "نبضات جهاز مراقبة", CAT_ALERT, 2.9, "مراقبة نبض جهاز طبي") { t, _ ->
            var v = 0.0
            for (k in 0..3) {
                val start = k * 0.72
                if (t in start..start + 0.19) {
                    val l = t - start
                    val f = if (k == 3) 1760.0 else 1568.0
                    v += (tone(l, f) + 0.22 * tone(l, f * 2)) *
                        sin(PI * l / 0.19).pow(0.7) * 0.58
                }
            }
            v
        },
        // ===== 6.4: تنبيه إضافي =====
        effect("washer_done", "رنين غسالة انتهت", CAT_ALERT, 2.28, "غسالة انتهاء رنين مطبخ") { t, _ ->
            var v = 0.0
            for (k in 0..3) {
                val start = k * 0.46
                if (t < start) continue
                val f = when (k) {
                    0 -> 783.99; 1 -> 987.77; 2 -> 1174.66; else -> 1567.98
                }
                val l = t - start
                v += (tone(l, f) + 0.32 * tone(l, f * 2)) *
                    exp(-l / 0.34) * 0.5
            }
            v
        },
        effect("phone_vibrate", "اهتزاز هاتف على طاولة", CAT_ALERT, 1.52, "هاتف اهتزاز طاولة مكالمة") { t, i ->
            val burst = when {
                t < 0.58 -> t
                t in 0.88..1.46 -> t - 0.88
                else -> -1.0
            }
            if (burst < 0.0) 0.0 else {
                val env = sin(PI * burst / 0.58).pow(0.8)
                val am = 0.55 + 0.45 * sin(2.0 * PI * 27.0 * t)
                (tone(t, 92.0) * 0.62 + tone(t, 184.0) * 0.3 +
                    valueNoise(t, 480.0, 210) * 0.22) * am * env
            }
        },
        effect("crossing_bell", "جرس عبور متكرر", CAT_ALERT, 2.68, "جرس عبور سكة تحذير") { t, _ ->
            var v = 0.0
            for (k in 0..6) {
                val start = k * 0.37
                if (t < start) continue
                val f = if (k % 2 == 0) 1244.5 else 932.3
                val l = t - start
                v += (tone(l, f) + 0.42 * tone(l, f * 2.76) +
                    0.18 * tone(l, f * 5.4)) * exp(-l / 0.17) * 0.5
            }
            v
        },
        // ===== 7.0: تنبيه إضافي =====
        effect("kettle_whistle", "صفارة غلاية ماء", CAT_ALERT, 2.52, "غلاية ماء صفارة بخار مطبخ") { t, i ->
            // بخار يتصاعد وصفارة تصعد ثم تهدأ
            val rise = min(1.0, t / 0.85)
            val fall = exp(-max(0.0, t - 2.05) / 0.22)
            val f = 1080.0 + 680.0 * rise + 36.0 * sin(2.0 * PI * 9.0 * t)
            tone(t, f) * 0.42 * rise * fall +
                (noise(i, 340) - smoothNoise(i, 340)) * 0.3 * rise * fall +
                valueNoise(t, 140.0, 341) * 0.16 * rise * fall
        },
        effect("music_box_alert", "تنبيه صندوق موسيقى", CAT_ALERT, 1.36, "صندوق موسيقى تنبيه نغمات لطيف") { t, _ ->
            var v = 0.0
            for (k in 0..5) {
                val start = k * 0.21
                if (t < start) continue
                val f = when (k) {
                    0 -> 1318.5; 1 -> 1568.0; 2 -> 1975.5
                    3 -> 2637.0; 4 -> 1975.5; else -> 1568.0
                }
                val l = t - start
                v += (tone(l, f) + 0.28 * tone(l, f * 3.0)) *
                    exp(-l / 0.17) * 0.52
            }
            v
        },
        effect("school_bell", "جرس مدرسة يرن", CAT_ALERT, 2.12, "جرس مدرسة رنين حصص بداية") { t, i ->
            // دفعتا رنين سريع بينهما صمت قصير
            val inBurst = t < 0.92 || t >= 1.14
            if (!inBurst) 0.0 else {
                val l = t % 0.092
                val f = if ((t / 0.092).toInt() % 2 == 0) 1244.5 else 1864.7
                (tone(l, f) + 0.5 * tone(l, f * 1.5) +
                    noise(i, 350) * 0.18) * exp(-l / 0.045) * 0.62 *
                    exp(-max(0.0, t - 1.92) / 0.08)
            }
        },
        // ===== طبيعة =====
        effect("rain", "مطر خفيف", CAT_NATURE, 3.0) { t, i ->
            val env = attack(t, 0.4) * exp(-max(0.0, t - 2.5) / 0.3)
            ((noise(i, 23) - smoothNoise(i, 23)) * 0.34 +
                valueNoise(t, 900.0, 24) * 0.3 +
                valueNoise(t, 60.0, 25) * 0.22) * env
        },
        effect("wind", "رياح", CAT_NATURE, 3.5) { t, _ ->
            val swell = 0.55 + 0.45 * sin(2.0 * PI * 0.22 * t - 1.2)
            val env = attack(t, 0.6) * exp(-max(0.0, t - 2.9) / 0.35)
            (valueNoise(t, 320.0, 26) * 0.55 + valueNoise(t, 45.0, 27) * 0.5) *
                swell * env * 0.85
        },
        effect("sea_wave", "موج بحر", CAT_NATURE, 4.0) { t, _ ->
            val swell = (0.5 + 0.5 * sin(2.0 * PI * 0.25 * t - PI / 2)).pow(1.6)
            (valueNoise(t, 500.0, 28) * 0.5 + valueNoise(t, 80.0, 29) * 0.45) *
                (0.15 + 0.85 * swell) * attack(t, 0.3) *
                exp(-max(0.0, t - 3.6) / 0.25)
        },
        effect("thunder", "رعد بعيد", CAT_NATURE, 2.8) { t, _ ->
            val env = attack(t, 0.08) * exp(-t / 0.9) +
                0.5 * (if (t > 0.7) exp(-(t - 0.7) / 0.7) else 0.0)
            (valueNoise(t, 55.0, 30) * 0.8 + tone(t, 46.0) * 0.35 *
                (0.6 + 0.4 * valueNoise(t, 3.0, 31))) * env * 0.85
        },
        effect("birds", "عصافير صباح", CAT_NATURE, 2.6) { t, _ ->
            var v = 0.0
            val chirps = listOf(
                Triple(0.1, 2900.0, 3600.0), Triple(0.55, 3400.0, 2700.0),
                Triple(1.05, 3100.0, 3900.0), Triple(1.5, 2600.0, 3300.0),
                Triple(2.0, 3500.0, 2900.0)
            )
            chirps.forEach { (start, f0, f1) ->
                if (t >= start && t < start + 0.32) {
                    val l = t - start
                    val vibrato = 1.0 + 0.04 * sin(2.0 * PI * 28.0 * l)
                    v += sin(sweepPhase(l, f0, f1, 0.32) * vibrato) * 0.34 *
                        sin(PI * l / 0.32)
                }
            }
            v
        },
        effect("campfire", "نار مخيم", CAT_NATURE, 3.0) { t, i ->
            var v = valueNoise(t, 140.0, 32) * 0.16
            val seg = (t / 0.045).toInt()
            for (back in 0..2) {
                val s = seg - back
                if (s < 0 || hash01(s, 33) < 0.62) continue
                val l = t - s * 0.045
                v += noise(i, 34 + s % 7) * exp(-l / 0.012) *
                    (0.25 + hash01(s, 35) * 0.5)
            }
            v * attack(t, 0.25) * exp(-max(0.0, t - 2.65) / 0.22)
        },
        effect("waterfall", "شلال", CAT_NATURE, 3.2, "ماء شلال نهر") { t, i ->
            val swell = 0.8 + 0.2 * sin(2.0 * PI * 0.18 * t)
            val env = attack(t, 0.5) * exp(-max(0.0, t - 2.8) / 0.25)
            ((noise(i, 58) - smoothNoise(i, 58)) * 0.3 +
                valueNoise(t, 240.0, 59) * 0.45 +
                valueNoise(t, 38.0, 60) * 0.55) * swell * env
        },
        effect("crickets", "صراصير ليل", CAT_NATURE, 2.9, "ليل حشرات صرصور") { t, _ ->
            // دفعات نبضات عالية متقطعة بمجموعات، لا رنين متواصل
            val group = (t / 0.72).toInt()
            val inGroup = t % 0.72
            val active = inGroup < 0.42 && group % 2 == 0 || inGroup < 0.3
            if (!active) 0.0 else {
                val pulse = if ((t * 42).toInt() % 2 == 0) 1.0 else 0.12
                tone(t, 4300.0 + group * 140.0) * pulse * 0.34 *
                    attack(t, 0.2) * exp(-max(0.0, t - 2.55) / 0.2)
            }
        },
        effect("stream", "جدول ماء", CAT_NATURE, 3.7, "جدول نهر ماء جار") { t, _ ->
            var v = (valueNoise(t, 420.0, 61) * 0.42 +
                valueNoise(t, 95.0, 62) * 0.4) *
                (0.75 + 0.25 * sin(2.0 * PI * 0.3 * t + 0.8))
            // فقاعات ماء متفرقة فوق الجريان
            listOf(0.4, 1.15, 1.9, 2.7, 3.25).forEachIndexed { idx, start ->
                if (t >= start && t < start + 0.18) {
                    val l = t - start
                    val f0 = 380.0 + idx * 70.0
                    v += sin(sweepPhase(l, f0, f0 * 1.7, 0.14)) *
                        sin(PI * l / 0.18) * 0.3
                }
            }
            v * attack(t, 0.4) * exp(-max(0.0, t - 3.3) / 0.25)
        },
        effect("owl_hoot", "بومة ليلية", CAT_NATURE, 2.4, "بومة ليل طائر") { t, _ ->
            var v = 0.0
            for (k in 0..1) {
                val start = if (k == 0) 0.25 else 1.35
                val len = if (k == 0) 0.45 else 0.6
                if (t in start..start + len) {
                    val l = t - start
                    val f0 = if (k == 0) 392.0 else 370.0
                    val f1 = if (k == 0) 330.0 else 311.0
                    v += sin(sweepPhase(l, f0, f1, len)) *
                        sin(PI * l / len).pow(1.5) * 0.65
                }
            }
            v
        },
        effect("heavy_rain_roof", "مطر غزير على سطح", CAT_NATURE, 3.4, "مطر غزير سطح عاصفة") { t, i ->
            val env = attack(t, 0.35) * exp(-max(0.0, t - 3.0) / 0.22)
            ((noise(i, 75) - smoothNoise(i, 75)) * 0.38 +
                valueNoise(t, 650.0, 76) * 0.35 +
                valueNoise(t, 1400.0, 77) * 0.25 +
                valueNoise(t, 55.0, 78) * 0.5) * env * 0.75
        },
        effect("desert_wind", "رياح صحراوية", CAT_NATURE, 4.4, "صحراء رياح رمال") { t, i ->
            val gust = 0.35 + 0.65 *
                (0.5 + 0.5 * sin(2.0 * PI * 0.32 * t - 1.0)).pow(2.0)
            (valueNoise(t, 240.0, 79) * 0.5 + valueNoise(t, 38.0, 80) * 0.55 +
                (noise(i, 81) - smoothNoise(i, 81)) * 0.12 * gust) *
                gust * attack(t, 0.5) * exp(-max(0.0, t - 3.9) / 0.3) * 0.9
        },
        // ===== 5.2: طبيعة إضافية =====
        effect("frog_croaks", "نقيق ضفادع", CAT_NATURE, 2.3, "ضفدع نقيق بركة ليل") { t, _ ->
            var v = 0.0
            for (k in 0..2) {
                val start = 0.1 + k * 0.72
                if (t in start..start + 0.44) {
                    val l = t - start
                    val pulse = if ((l * 17.0).toInt() % 2 == 0) 1.0 else 0.25
                    v += (sin(sweepPhase(l, 185.0, 125.0, 0.44)) +
                        0.4 * tone(l, 320.0)) * pulse *
                        sin(PI * l / 0.44) * 0.5
                }
            }
            v
        },
        effect("leaves_rustle", "حفيف أوراق شجر", CAT_NATURE, 3.1, "أوراق شجر حفيف غابة") { t, i ->
            // هبّات حادة بينها سكون شبه تام، لا جريان متصل كالمطر
            val gust = 0.03 + 0.97 *
                (0.5 + 0.5 * sin(2.0 * PI * 0.55 * t - 1.0)).pow(6.0)
            (valueNoise(t, 130.0, 103) * 0.55 +
                valueNoise(t, 47.0, 102) * 0.45 +
                smoothNoise(i, 104) * 0.18) * gust *
                attack(t, 0.35) * exp(-max(0.0, t - 2.75) / 0.2)
        },
        effect("seagull_cries", "صرخات طيور بحر", CAT_NATURE, 2.7, "نورس بحر طيور شاطئ") { t, _ ->
            var v = 0.0
            for (k in 0..2) {
                val start = k * 0.88
                if (t in start..start + 0.56) {
                    val l = t - start
                    val f0 = 1480.0 - k * 110.0
                    val tremolo = 0.72 + 0.28 * sin(2.0 * PI * 13.0 * l)
                    v += (sin(sweepPhase(l, f0, f0 * 0.62, 0.56)) +
                        0.3 * sin(sweepPhase(l, f0 * 2, f0 * 1.24, 0.56))) *
                        tremolo * sin(PI * l / 0.56).pow(1.2) * 0.42
                }
            }
            v
        },
        // ===== 5.8: طبيعة إضافية =====
        effect("bee_buzz", "طنين نحلة يقترب ويبتعد", CAT_NATURE, 3.0, "نحلة طنين حشرة حديقة") { t, _ ->
            // مرتان تقترب وتبتعد (قمتان) لا انتفاخ واحد كالمروحية
            val swell = sin(PI * (t % 1.5) / 1.5).pow(1.5)
            val am = 0.68 + 0.32 * sin(2.0 * PI * 13.0 * t)
            (tone(t, 188.0) + 0.5 * tone(t, 376.0) + 0.3 * tone(t, 752.0) +
                0.16 * tone(t, 1128.0)) * am * swell * 0.48 +
                valueNoise(t, 820.0, 138) * swell * 0.09
        },
        effect("wind_chimes", "أجراس رياح في حديقة", CAT_NATURE, 3.8, "أجراس رياح حديقة رنين") { t, _ ->
            var v = valueNoise(t, 190.0, 139) * 0.09 * sin(PI * t / 3.8)
            for (k in 0..6) {
                val start = when (k) {
                    0 -> 0.0; 1 -> 0.55; 2 -> 1.1; 3 -> 1.75
                    4 -> 2.3; 5 -> 2.95; else -> 3.35
                }
                if (t < start) continue
                val f = when (k) {
                    0 -> 1568.0; 1 -> 2093.0; 2 -> 1760.0; 3 -> 2637.0
                    4 -> 1975.5; 5 -> 2349.3; else -> 1568.0
                }
                val l = t - start
                v += (tone(l, f) + 0.3 * tone(l, f * 2.02)) *
                    exp(-l / 0.52) * 0.38
            }
            v
        },
        effect("cave_drips", "قطرات ماء في كهف", CAT_NATURE, 2.5, "كهف قطرات ماء صدى") { t, _ ->
            var v = valueNoise(t, 58.0, 140) * 0.07
            for (k in 0..3) {
                val start = when (k) { 0 -> 0.1; 1 -> 0.75; 2 -> 1.45; else -> 2.05 }
                val f0 = 880.0 + k * 110.0
                for (echo in 0..1) {
                    val s0 = start + echo * 0.19
                    if (t in s0..s0 + 0.2) {
                        val l = t - s0
                        v += sin(sweepPhase(l, f0, f0 * 1.65, 0.15)) *
                            sin(PI * l / 0.2).pow(1.2) *
                            if (echo == 0) 0.58 else 0.24
                    }
                }
            }
            v
        },
        // ===== 6.4: طبيعة إضافية =====
        effect("cicadas_summer", "زيز صيف نهاري", CAT_NATURE, 3.35, "زيز صيف حشرات نهار حر") { t, _ ->
            // ثلاث دفعات نبض عالٍ بصمت بينها، لا مطراً متصلاً
            // ولا طنين نحلة منخفض ولا صراصير ليل (بصمة 6.4)
            val seg = when {
                t < 0.92 -> t / 0.92
                t in 1.18..2.1 -> (t - 1.18) / 0.92
                t >= 2.36 -> (t - 2.36) / 0.99
                else -> -1.0
            }
            if (seg < 0.0) 0.0 else {
                val swell = sin(PI * min(1.0, seg)).pow(1.3)
                val pulse = 0.5 + 0.5 * sin(2.0 * PI * 19.0 * t)
                (tone(t, 4230.0) * 0.36 + tone(t, 5640.0) * 0.22 +
                    valueNoise(t, 1500.0, 215) * 0.16) * pulse * swell
            }
        },
        effect("woodpecker_knocks", "نقر نقّار خشب", CAT_NATURE, 2.58, "نقار خشب شجرة نقر غابة") { t, i ->
            var v = valueNoise(t, 120.0, 216) * 0.05
            for (burst in 0..2) {
                val burstStart = burst * 0.92
                for (k in 0..7) {
                    val start = burstStart + k * 0.062
                    if (t < start) continue
                    val l = t - start
                    v += tone(l, 330.0 - burst * 24.0) *
                        exp(-l / 0.018) * 0.68 +
                        noise(i, 220 + burst * 8 + k) *
                        exp(-l / 0.005) * 0.34
                }
            }
            v
        },
        effect("wire_wind_hum", "ريح تصفر عبر أسلاك", CAT_NATURE, 3.55, "ريح أسلاك صفير هواء") { t, _ ->
            val swell = sin(PI * t / 3.55).pow(1.15)
            val f = 640.0 + 210.0 * sin(2.0 * PI * 0.31 * t) +
                70.0 * sin(2.0 * PI * 0.83 * t)
            (sin(2.0 * PI * f * t) * 0.4 +
                valueNoise(t, 240.0, 245) * 0.2) * swell
        },
        // ===== 7.0: طبيعة إضافية =====
        effect("crows_distant", "نعيق غربان بعيدة", CAT_NATURE, 2.83, "غربان نعيق طيور بعيدة") { t, _ ->
            var v = 0.0
            for (k in 0..3) {
                val start = when (k) {
                    0 -> 0.1; 1 -> 0.78; 2 -> 1.58; else -> 2.24
                }
                if (t in start..start + 0.34) {
                    val l = t - start
                    val flutter = 0.62 + 0.38 * sin(2.0 * PI * 31.0 * l)
                    val phase = sweepPhase(l, 660.0 - k * 35.0, 415.0, 0.34)
                    v += (sin(phase) + 0.55 * sin(phase * 2.0) +
                        0.28 * sin(phase * 3.0)) * 0.4 * flutter *
                        sin(PI * l / 0.34).pow(1.2)
                }
            }
            v
        },
        effect("pebble_waves", "موجات صغيرة على حصى", CAT_NATURE, 3.62, "موجات حصى شاطئ ماء صغير") { t, i ->
            // ثلاث موجات صغيرة تنسحب فوق الحصى بنقرات خفيفة عند القمة
            var v = 0.0
            for (k in 0..2) {
                val start = k * 1.24
                if (t in start..start + 1.18) {
                    val l = t - start
                    val env = sin(PI * l / 1.18).pow(1.6)
                    v += (valueNoise(t, 420.0, 360 + k) * 0.42 +
                        (noise(i, 363 + k) - smoothNoise(i, 363 + k)) * 0.3) *
                        env * when (k) { 0 -> 0.55; 1 -> 1.0; else -> 0.68 }
                    if (l in 0.52..0.86) {
                        v += noise(i, 370 + k) *
                            sin(PI * (l - 0.52) / 0.34) * 0.16
                    }
                }
            }
            v
        },
        effect("ice_crackle", "طقطقة جليد بحيرة", CAT_NATURE, 3.18, "جليد بحيرة طقطقة تشقق شتاء") { t, i ->
            var v = 0.0
            for (k in 0..9) {
                val start = when (k) {
                    0 -> 0.14; 1 -> 0.47; 2 -> 0.83; 3 -> 1.12; 4 -> 1.49
                    5 -> 1.78; 6 -> 2.11; 7 -> 2.4; 8 -> 2.72; else -> 2.95
                }
                if (t >= start) {
                    val l = t - start
                    v += noise(i, 380 + k) * exp(-l / 0.012) *
                        (0.42 + (k % 3) * 0.14) +
                        tone(l, 1180.0 + k * 190.0) * exp(-l / 0.05) * 0.16
                }
            }
            // أنين منخفض مرتين تحت الطقطقة
            for (k in 0..1) {
                val start = 0.62 + k * 1.55
                if (t in start..start + 0.72) {
                    val l = t - start
                    v += sin(sweepPhase(l, 96.0, 58.0, 0.72)) * 0.34 *
                        sin(PI * l / 0.72)
                }
            }
            v
        },
        // ===== حركة =====
        effect("deep_drum", "طبلة عميقة", CAT_MOTION, 0.7) { t, i ->
            val phase = 2.0 * PI * (45.0 * t + 85.0 * 0.08 * (1.0 - exp(-t / 0.08)))
            sin(phase) * exp(-t / 0.18) * 0.95 +
                noise(i, 3) * exp(-t / 0.008) * 0.25
        },
        effect("applause", "تصفيق", CAT_MOTION, 1.1) { t, i ->
            var value = 0.0
            for (clap in 0 until 14) {
                val start = clap * 0.068 + ((clap * 37) % 10) * 0.004
                if (t >= start) {
                    val local = t - start
                    value += (noise(i, 21) - noise(max(0, i - 1), 21)) *
                        exp(-local / 0.028) * 0.32
                }
            }
            value * attack(t, 0.02)
        },
        effect("heartbeat", "نبض قلب", CAT_MOTION, 1.8) { t, _ ->
            var value = 0.0
            listOf(0.0 to 0.95, 0.28 to 0.7, 0.9 to 0.95, 1.18 to 0.7)
                .forEach { (start, strength) ->
                    if (t >= start) {
                        val local = t - start
                        val phase = 2.0 * PI *
                            (42.0 * local + 30.0 * 0.05 * (1.0 - exp(-local / 0.05)))
                        value += sin(phase) * exp(-local / 0.09) * strength
                    }
                }
            value
        },
        effect("footsteps", "خطوات", CAT_MOTION, 2.0) { t, i ->
            var v = 0.0
            for (step in 0 until 5) {
                val start = step * 0.42
                if (t >= start) {
                    val l = t - start
                    val base = if (step % 2 == 0) 72.0 else 64.0
                    v += tone(l, base) * exp(-l / 0.07) * 0.8 +
                        smoothNoise(i, 36) * exp(-l / 0.025) * 0.4
                }
            }
            v
        },
        effect("door_knock", "طرق باب", CAT_MOTION, 1.3) { t, i ->
            var v = 0.0
            listOf(0.0, 0.38, 0.76).forEach { start ->
                if (t >= start) {
                    val l = t - start
                    v += (tone(l, 180.0) + 0.6 * tone(l, 320.0)) *
                        exp(-l / 0.06) * 0.75 +
                        noise(i, 37) * exp(-l / 0.004) * 0.3
                }
            }
            v
        },
        effect("clock_ticks", "دقات ساعة", CAT_MOTION, 2.2) { t, i ->
            var v = 0.0
            for (tick in 0 until 5) {
                val start = tick * 0.5
                if (t >= start) {
                    val l = t - start
                    v += tone(l, if (tick % 2 == 0) 2100.0 else 1700.0) *
                        exp(-l / 0.012) * 0.55 +
                        noise(i, 38) * exp(-l / 0.0025) * 0.3
                }
            }
            v
        },
        effect("coins", "رنين عملات متناثرة", CAT_MOTION, 1.6) { t, _ ->
            // عملات قليلة متباعدة برنين طويل متناقص، لا دفقات منتظمة كالتصفيق
            var v = 0.0
            val drops = listOf(
                Triple(0.0, 3400.0, 0.42), Triple(0.22, 2900.0, 0.38),
                Triple(0.52, 3800.0, 0.32), Triple(0.9, 2600.0, 0.26),
                Triple(1.28, 3200.0, 0.2)
            )
            drops.forEach { (start, f, gain) ->
                if (t >= start) {
                    val l = t - start
                    v += (tone(l, f) + 0.5 * tone(l, f * 1.51) +
                        0.25 * tone(l, f * 2.09)) * exp(-l / 0.16) * gain
                }
            }
            v
        },
        effect("engine_start", "محرك يقلع", CAT_MOTION, 2.0) { t, i ->
            val rpm = 55.0 + 95.0 * min(1.0, t / 1.5).pow(1.4)
            val phase = 2.0 * PI * (55.0 * t +
                95.0 * 1.5 / 2.4 * min(1.0, t / 1.5).pow(2.4) +
                if (t > 1.5) 95.0 * (t - 1.5) else 0.0)
            (sin(phase) + 0.5 * sin(phase * 2) + 0.25 * sin(phase * 3)) *
                0.42 * attack(t, 0.06) * exp(-max(0.0, t - 1.8) / 0.12) +
                valueNoise(t, rpm * 2.0, 42) * 0.18 * attack(t, 0.1)
        },
        effect("deep_boom", "دويّ عميق", CAT_MOTION, 1.4) { t, _ ->
            val phase = 2.0 * PI * (34.0 * t + 66.0 * 0.12 * (1.0 - exp(-t / 0.12)))
            sin(phase) * exp(-t / 0.42) * 0.95 +
                valueNoise(t, 90.0, 43) * exp(-t / 0.3) * 0.5
        },
        effect("camera_shutter", "غالق كاميرا", CAT_MOTION, 0.42, "كاميرا تصوير لقطة") { t, i ->
            var v = noise(i, 63) * exp(-t / 0.006) * 0.7 +
                tone(t, 900.0) * exp(-t / 0.015) * 0.4
            if (t >= 0.17) {
                val l = t - 0.17
                v += noise(i, 64) * exp(-l / 0.008) * 0.8 +
                    tone(l, 620.0) * exp(-l / 0.03) * 0.45
            }
            if (t >= 0.3) {
                val l = t - 0.3
                v += tone(l, 150.0) * exp(-l / 0.05) * 0.55
            }
            v
        },
        effect("zipper", "سحّاب", CAT_MOTION, 1.1, "سحاب ملابس حقيبة") { t, i ->
            // ثلاث سحبات قصيرة بفواصل صامتة، أسنانها تتسارع كل سحبة
            var v = 0.0
            listOf(0.0, 0.4, 0.76).forEachIndexed { idx, start ->
                val length = 0.26 + idx * 0.04
                if (t >= start && t < start + length) {
                    val l = t - start
                    val rate = 30.0 + idx * 22.0 + 40.0 * (l / length)
                    val pulse = if ((l * rate).toInt() % 2 == 0) 1.0 else 0.2
                    v += (noise(i, 65) - smoothNoise(i, 65)) * pulse *
                        sin(PI * l / length).pow(0.7) * 0.8
                }
            }
            v
        },
        effect("bike_bell", "جرس دراجة", CAT_MOTION, 1.15, "دراجة جرس تنبيه") { t, _ ->
            var v = 0.0
            listOf(0.0, 0.22, 0.62).forEach { start ->
                if (t >= start) {
                    val l = t - start
                    v += (tone(l, 1568.0) + 0.5 * tone(l, 2093.0) +
                        0.28 * tone(l, 2637.0)) * exp(-l / 0.16) * 0.5
                }
            }
            v
        },
        effect("splash", "رشقة ماء", CAT_MOTION, 1.25, "ماء رش غطس") { t, i ->
            var v = ((noise(i, 66) - smoothNoise(i, 66)) * 0.55 +
                valueNoise(t, 300.0, 67) * 0.55) * exp(-t / 0.32) *
                attack(t, 0.015)
            // قطرات متأخرة بعد الرشقة
            listOf(0.55, 0.78, 0.98).forEachIndexed { idx, start ->
                if (t >= start && t < start + 0.16) {
                    val l = t - start
                    val f0 = 520.0 + idx * 130.0
                    v += sin(sweepPhase(l, f0, f0 * 1.6, 0.12)) *
                        sin(PI * l / 0.16) * 0.32
                }
            }
            v
        },
        effect("drum_roll", "قرع طبول متسارع", CAT_MOTION, 1.9, "طبول قرع تشويق") { t, i ->
            // ضربات تتقارب حتى ضربة أخيرة قوية
            var v = 0.0
            var start = 0.0
            var gap = 0.24
            var hit = 0
            while (start < 1.55 && hit < 16) {
                if (t >= start) {
                    val l = t - start
                    v += tone(l, 210.0) * exp(-l / 0.045) * 0.5 +
                        (noise(i, 68) - smoothNoise(i, 68)) *
                        exp(-l / 0.02) * 0.35
                }
                start += gap
                gap *= 0.82
                hit++
            }
            if (t >= 1.58) {
                val l = t - 1.58
                val phase = 2.0 * PI *
                    (48.0 * l + 72.0 * 0.06 * (1.0 - exp(-l / 0.06)))
                v += sin(phase) * exp(-l / 0.16) * 0.9
            }
            v
        },
        effect("brake_squeal", "انزلاق فرامل", CAT_MOTION, 0.95, "فرامل سيارة انزلاق") { t, i ->
            if (t < 0.82) {
                val tremolo = 0.75 + 0.25 * sin(2.0 * PI * 18.0 * t)
                sin(sweepPhase(t, 2350.0, 1350.0, 0.82)) * tremolo * 0.5 *
                    attack(t, 0.04) * min(1.0, (0.82 - t) / 0.06).coerceAtLeast(0.0) +
                    (noise(i, 82) - smoothNoise(i, 82)) * 0.12 * attack(t, 0.04)
            } else {
                val l = t - 0.82
                tone(l, 95.0) * exp(-l / 0.06) * 0.7 +
                    noise(i, 83) * exp(-l / 0.01) * 0.3
            }
        },
        effect("hammer_nails", "طرق مطرقة على مسامير", CAT_MOTION, 1.45, "مطرقة مسمار بناء") { t, i ->
            // ضربات تتسارع والأخيرة أقوى وأطول رنيناً
            var v = 0.0
            for (k in 0..4) {
                val start = when (k) {
                    0 -> 0.0; 1 -> 0.42; 2 -> 0.72; 3 -> 0.92; else -> 1.12
                }
                if (t < start) continue
                val l = t - start
                val f = 620.0 + k * 92.0
                val gain = if (k == 4) 0.65 else 0.42
                val decay = if (k == 4) 0.11 else 0.05
                v += (tone(l, f) + 0.5 * tone(l, f * 1.5)) *
                    exp(-l / decay) * gain +
                    tone(l, 140.0) * exp(-l / 0.04) * 0.5 +
                    noise(i, 84 + k) * exp(-l / 0.004) * 0.3
            }
            v
        },
        effect("train_whistle", "صفارة قطار بعيدة", CAT_MOTION, 2.6, "قطار صفارة سفر") { t, _ ->
            var v = 0.0
            for (k in 0..1) {
                val start = if (k == 0) 0.0 else 1.25
                val len = if (k == 0) 0.95 else 1.2
                if (t in start..start + len) {
                    val l = t - start
                    val env = sin(PI * l / len).pow(0.8)
                    v += (tone(l, 311.1) * 0.3 + tone(l, 369.99) * 0.26 +
                        tone(l, 466.16) * 0.18) * env
                }
            }
            v
        },
        // ===== 5.2: حركة إضافية =====
        effect("door_slam", "باب يغلق بقوة", CAT_MOTION, 0.8, "باب إغلاق ضرب") { t, i ->
            var v = sin(2.0 * PI * (46.0 * t +
                58.0 * 0.05 * (1.0 - exp(-t / 0.05)))) *
                exp(-t / 0.16) * 0.9 +
                noise(i, 104) * exp(-t / 0.012) * 0.5
            for (k in 0..2) {
                val start = 0.13 + k * 0.085
                if (t < start) continue
                val l = t - start
                v += tone(l, 540.0 - k * 70.0) * exp(-l / 0.028) *
                    (0.42 - k * 0.1) +
                    noise(i, 105 + k) * exp(-l / 0.005) * 0.28
            }
            v
        },
        effect("bouncing_ball", "كرة ترتد على الأرض", CAT_MOTION, 1.75, "كرة ارتداد لعب") { t, i ->
            var v = 0.0
            val starts = doubleArrayOf(0.0, 0.55, 0.95, 1.25, 1.47, 1.62)
            starts.forEachIndexed { k, start ->
                if (t < start) return@forEachIndexed
                val l = t - start
                val gain = 0.85 - k * 0.12
                v += tone(l, 148.0 + k * 9.0) * exp(-l / 0.055) * gain +
                    smoothNoise(i, 108) * exp(-l / 0.018) * gain * 0.45
            }
            v
        },
        effect("train_pass", "قطار يمر", CAT_MOTION, 3.6, "قطار مرور سكة حديد") { t, i ->
            val swell = sin(PI * t / 3.6).pow(1.5)
            var v = (valueNoise(t, 42.0, 109) * 0.62 +
                valueNoise(t, 150.0, 110) * 0.3) * swell
            val seg = (t / 0.45).toInt()
            for (back in 0..1) {
                val k = seg - back
                if (k < 0) continue
                val l = t - k * 0.45
                v += noise(i, 111) * exp(-l / 0.016) * 0.58 * swell +
                    tone(l, 118.0) * exp(-l / 0.05) * 0.48 * swell
            }
            v * attack(t, 0.25) * exp(-max(0.0, t - 3.3) / 0.18)
        },
        // ===== 5.8: حركة إضافية =====
        effect("cash_register", "صندوق دفع يفتح", CAT_MOTION, 1.0, "صندوق دفع متجر نقود") { t, i ->
            var v = (tone(t, 2093.0) + 0.45 * tone(t, 2637.0)) *
                exp(-t / 0.32) * 0.44
            if (t in 0.18..0.56) {
                val l = t - 0.18
                val ratchet = if ((l * 26.0).toInt() % 2 == 0) 1.0 else 0.35
                v += valueNoise(t, 720.0, 141) * ratchet *
                    sin(PI * l / 0.38) * 0.42 +
                    (noise(i, 142) - smoothNoise(i, 142)) *
                    sin(PI * l / 0.38) * 0.2
            }
            if (t >= 0.56) {
                val l = t - 0.56
                v += tone(l, 112.0) * exp(-l / 0.06) * 0.58
            }
            for (k in 0..2) {
                val start = 0.66 + k * 0.11
                if (t < start) continue
                val l = t - start
                v += (tone(l, 3150.0 - k * 260.0) +
                    0.4 * tone(l, 4700.0 - k * 300.0)) *
                    exp(-l / 0.11) * 0.3
            }
            v
        },
        effect("skateboard_roll", "لوح تزلج يتدحرج ويقفز", CAT_MOTION, 2.35, "لوح تزلج عجلات قفز") { t, i ->
            val rollEnv = attack(t, 0.18) *
                exp(-max(0.0, t - 1.78) / 0.1) *
                if (t < 1.85) 1.0 else 0.0
            var v = (valueNoise(t, 145.0, 143) * 0.52 +
                (noise(i, 144) - smoothNoise(i, 144)) * 0.17) * rollEnv
            for (k in 0..3) {
                val start = 0.35 + k * 0.46
                if (t < start) continue
                v += noise(i, 145 + k) * exp(-(t - start) / 0.014) * 0.42 * rollEnv
            }
            if (t >= 1.88) {
                val l = t - 1.88
                v += tone(l, 165.0) * exp(-l / 0.05) * 0.7 +
                    noise(i, 149) * exp(-l / 0.008) * 0.4
            }
            if (t >= 2.12) {
                val l = t - 2.12
                v += tone(l, 238.0) * exp(-l / 0.07) * 0.72 +
                    smoothNoise(i, 150) * exp(-l / 0.03) * 0.45
            }
            v
        },
        effect("helicopter_pass", "مروحية تمر بعيداً", CAT_MOTION, 3.1, "مروحية هليكوبتر مرور سماء") { t, _ ->
            val swell = sin(PI * t / 3.1).pow(1.35)
            val chop = 0.55 + 0.45 * sin(2.0 * PI * 11.0 * t)
            (valueNoise(t, 92.0, 151) * 0.62 + tone(t, 54.0) * 0.34 +
                valueNoise(t, 340.0, 152) * 0.2) * chop * swell * 0.85
        },
        // ===== 6.4: حركة إضافية =====
        effect("sliding_door", "باب منزلق يفتح", CAT_MOTION, 1.78, "باب منزلق فتح سكة") { t, i ->
            var v = 0.0
            if (t < 1.42) {
                val env = attack(t, 0.22) *
                    exp(-max(0.0, t - 1.18) / 0.12)
                val ratchet = if ((t * 21.0).toInt() % 2 == 0) 1.0 else 0.45
                v += (valueNoise(t, 310.0, 250) * 0.52 +
                    (noise(i, 251) - smoothNoise(i, 251)) * 0.2) *
                    ratchet * env
            }
            if (t >= 1.46) {
                val l = t - 1.46
                v += tone(l, 104.0) * exp(-l / 0.08) * 0.72 +
                    smoothNoise(i, 252) * exp(-l / 0.035) * 0.42
            }
            if (t >= 1.64) {
                val l = t - 1.64
                v += tone(l, 1320.0) * exp(-l / 0.02) * 0.4
            }
            v
        },
        effect("bowling_strike", "كرة بولينغ تصيب القوارير", CAT_MOTION, 2.42, "بولينغ كرة قوارير صالة") { t, i ->
            var v = 0.0
            if (t < 1.52) {
                val grow = 0.25 + 0.75 * (t / 1.52)
                v += (valueNoise(t, 96.0, 253) * 0.6 +
                    tone(t, 58.0) * 0.3) * grow
            } else {
                val l = t - 1.52
                v += noise(i, 254) * exp(-l / 0.05) * 0.66 +
                    tone(l, 132.0) * exp(-l / 0.09) * 0.6
                for (k in 0..8) {
                    val start = 0.04 + k * 0.085
                    if (l < start) continue
                    val ll = l - start
                    v += (tone(ll, 980.0 + k * 190.0) +
                        0.4 * tone(ll, 1750.0 + k * 260.0)) *
                        exp(-ll / 0.14) * 0.3
                }
            }
            v
        },
        effect("hand_saw_wood", "منشار يدوي يقطع خشباً", CAT_MOTION, 2.18, "منشار خشب قطع نجارة") { t, i ->
            // ست ضربات ذهاباً وإياباً بحدة متناوبة وصرير خشب خفيف
            val seg = min(5, (t / 0.363).toInt())
            val l = t - seg * 0.363
            val env = sin(PI * min(1.0, l / 0.33)).pow(1.1)
            val rate = if (seg % 2 == 0) 880.0 else 560.0
            ((noise(i, 260 + seg) - smoothNoise(i, 260 + seg)) * 0.46 +
                valueNoise(t, rate, 267 + seg) * 0.3 +
                tone(t, 196.0 + seg * 14.0) * 0.1) * env
        },
        // ===== 7.0: حركة إضافية =====
        effect("tennis_rally", "كرة تنس ومضرب", CAT_MOTION, 1.92, "تنس كرة مضرب رياضة ضربات") { t, i ->
            var v = 0.0
            for (k in 0..2) {
                val start = k * 0.63
                if (t >= start) {
                    val l = t - start
                    v += sin(sweepPhase(l, 330.0, 92.0, 0.09)) *
                        exp(-l / 0.045) * 0.78 +
                        noise(i, 390 + k) * exp(-l / 0.006) * 0.34
                }
                val bounce = start + 0.32
                if (t >= bounce) {
                    val l = t - bounce
                    v += tone(l, 196.0) * exp(-l / 0.03) * 0.4 +
                        noise(i, 394 + k) * exp(-l / 0.004) * 0.18
                }
            }
            v
        },
        effect("fireworks_launch", "ألعاب نارية تنطلق وتنفجر", CAT_MOTION, 2.74, "ألعاب نارية انفجار احتفال صاروخ") { t, i ->
            var v = 0.0
            if (t < 0.92) {
                v += sin(sweepPhase(t, 780.0, 2100.0, 0.92)) *
                    (0.1 + 0.3 * t / 0.92) +
                    valueNoise(t, 500.0, 400) * 0.08
            }
            if (t >= 0.98) {
                val l = t - 0.98
                v += sin(sweepPhase(l, 120.0, 42.0, 0.5)) *
                    exp(-l / 0.24) * 0.9 +
                    smoothNoise(i, 401) * exp(-l / 0.16) * 0.55
            }
            for (k in 0..13) {
                val start = 1.18 + k * 0.105 + (k % 3) * 0.027
                if (t >= start) {
                    val l = t - start
                    v += noise(i, 410 + k) * exp(-l / 0.014) *
                        (0.5 - k * 0.024)
                }
            }
            v
        },
        effect("vacuum_pass", "مكنسة كهربائية تقترب وتبتعد", CAT_MOTION, 2.62, "مكنسة كهربائية محرك اقتراب بيت") { t, i ->
            // محرك وضوضاء يقتربان ثم يبتعدان مع انخفاض الحدة
            val env = if (t < 1.05) (t / 1.05).pow(1.6)
                else exp(-(t - 1.05) / 0.85)
            val f = 118.0 + 38.0 * sin(PI * min(1.0, t / 2.1))
            (tone(t, f) * 0.34 + tone(t, f * 2.0) * 0.2 +
                tone(t, f * 3.02) * 0.11 +
                (noise(i, 430) - smoothNoise(i, 430)) * 0.42 +
                valueNoise(t, 240.0, 431) * 0.2) * env
        },
        // ===== موسيقى مولّدة (نغمات وإيقاع يُركَّبان داخل التطبيق) =====
        musicItem(
            "music_morning", "نغمات هادئة صباحية (مولّدة)",
            MusicSpec(
                bpm = 84.0, rootHz = 261.63, scale = major,
                chords = listOf(0 to false, 7 to false, 9 to true, 5 to false),
                melody = intArrayOf(
                    4, -1, 6, -1, 7, -1, 6, 4,
                    3, -1, 4, -1, 6, -1, -1, -1,
                    4, -1, 5, -1, 6, -1, 5, 4,
                    2, -1, 3, -1, 4, -1, -1, -1
                ),
                wave = Wave.PLUCK, drums = 0
            )
        ),
        musicItem(
            "music_cheerful", "إيقاع مرح خفيف (مولّد)",
            MusicSpec(
                bpm = 112.0, rootHz = 196.0, scale = major,
                chords = listOf(0 to false, 7 to false, 9 to true, 5 to false),
                melody = intArrayOf(
                    4, 4, 6, 4, 7, -1, 6, 4,
                    3, 3, 4, 3, 6, -1, 4, -1,
                    4, 4, 6, 4, 8, -1, 7, 6,
                    6, 4, 3, 2, 4, -1, -1, -1
                ),
                wave = Wave.PLUCK, drums = 1
            )
        ),
        musicItem(
            "music_night", "أجواء ليلية بطيئة (مولّدة)",
            MusicSpec(
                bpm = 72.0, rootHz = 220.0, scale = minorScale,
                chords = listOf(0 to true, 8 to false, 3 to false, 10 to false),
                melody = intArrayOf(
                    7, -1, -1, 6, -1, -1, 4, -1,
                    5, -1, -1, -1, 4, -1, -1, -1,
                    7, -1, -1, 8, -1, -1, 7, -1,
                    6, -1, 4, -1, -1, -1, -1, -1
                ),
                wave = Wave.PAD, drums = 0
            )
        ),
        musicItem(
            "music_electronic", "نبض إلكتروني هادئ (مولّد)",
            MusicSpec(
                bpm = 100.0, rootHz = 146.83, scale = minorScale,
                chords = listOf(0 to true, 0 to true, 8 to false, 10 to false),
                melody = intArrayOf(
                    7, -1, 7, 9, -1, 7, -1, 6,
                    7, -1, 7, 9, 11, -1, 9, 7,
                    8, -1, 8, 10, -1, 8, -1, 7,
                    6, -1, 7, -1, -1, -1, -1, -1
                ),
                wave = Wave.BELL, drums = 2
            )
        ),
        musicItem(
            "music_kids", "لحن أطفال مرح (مولّد)",
            MusicSpec(
                bpm = 120.0, rootHz = 261.63, scale = major,
                chords = listOf(0 to false, 5 to false, 0 to false, 7 to false),
                melody = intArrayOf(
                    0, 0, 4, 4, 5, 5, 4, -1,
                    3, 3, 2, 2, 1, 1, 0, -1,
                    4, 4, 3, 3, 2, 2, 1, -1,
                    4, 4, 3, 3, 2, 2, 0, -1
                ),
                wave = Wave.BELL, drums = 1
            )
        ),
        musicItem(
            "music_hijaz", "نغمات شرقية حجاز (مولّدة)",
            MusicSpec(
                bpm = 96.0, rootHz = 146.83, scale = hijaz,
                chords = listOf(0 to true, 0 to true, 5 to false, 0 to true),
                melody = intArrayOf(
                    7, -1, 6, 7, 8, -1, 7, 6,
                    5, -1, 4, 5, 6, -1, -1, -1,
                    7, -1, 8, 9, 8, 7, 6, 5,
                    4, 5, 6, -1, 7, -1, -1, -1
                ),
                wave = Wave.PLUCK, drums = 1, drone = true
            )
        ),
        musicItem(
            "music_sport", "طاقة رياضية سريعة (مولّدة)",
            MusicSpec(
                bpm = 132.0, rootHz = 164.81, scale = minorScale,
                chords = listOf(0 to true, 0 to true, 10 to false, 8 to false),
                melody = intArrayOf(
                    7, 7, -1, 7, 10, -1, 9, 7,
                    7, 7, -1, 7, 12, -1, 10, 9,
                    10, 10, -1, 10, 9, -1, 7, 6,
                    7, -1, 7, -1, -1, -1, -1, -1
                ),
                wave = Wave.PLUCK, drums = 2
            )
        ),
        musicItem(
            "music_warm_arp", "أوتار دافئة متتابعة (مولّدة)",
            MusicSpec(
                bpm = 76.0, rootHz = 174.61, scale = major,
                chords = listOf(0 to false, 9 to true, 5 to false, 7 to false),
                melody = intArrayOf(
                    0, 1, 2, 3, 2, 1, 2, 3,
                    0, 1, 2, 3, 2, 1, 2, 1,
                    0, 1, 2, 3, 2, 1, 2, 3,
                    0, 1, 2, 1, 0, -1, -1, -1
                ),
                wave = Wave.PLUCK, drums = 0, arp = true
            )
        ),
        // ===== 4.0: مقاطع أطول (8 مازورات) أغنى: سابعة/سنير/صدى =====
        musicItem(
            "music_piano_calm", "بيانو هادئ طويل (مولّد)",
            MusicSpec(
                bpm = 84.0, rootHz = 261.63, scale = major,
                chords = listOf(
                    0 to false, 7 to false, 9 to true, 5 to false,
                    0 to false, 5 to false, 9 to true, 7 to false
                ),
                melody = intArrayOf(
                    4, -1, 6, -1, 7, -1, 6, -1,
                    5, -1, 4, -1, 3, -1, -1, -1,
                    4, -1, 5, -1, 6, -1, 8, -1,
                    7, -1, 6, -1, 5, -1, -1, -1,
                    4, -1, 6, -1, 7, -1, 9, -1,
                    8, -1, 7, -1, 6, -1, -1, -1,
                    6, -1, 5, -1, 4, -1, 5, -1,
                    4, -1, -1, -1, -1, -1, -1, -1
                ),
                wave = Wave.PLUCK, drums = 0,
                bars = 8, seventh = true, echo = true
            ),
            keywords = "بيانو هادئ دراسة استرخاء طويل"
        ),
        musicItem(
            "music_lofi", "إيقاع هادئ دافئ (مولّد)",
            MusicSpec(
                bpm = 88.0, rootHz = 196.0, scale = dorian,
                chords = listOf(
                    0 to true, 5 to false, 10 to false, 3 to false,
                    0 to true, 5 to false, 8 to false, 10 to false
                ),
                melody = intArrayOf(
                    7, -1, -1, 6, -1, 4, -1, -1,
                    5, -1, -1, 4, -1, 3, -1, -1,
                    4, -1, 6, -1, 7, -1, -1, 6,
                    5, -1, -1, -1, 4, -1, -1, -1,
                    7, -1, -1, 8, -1, 7, -1, 6,
                    5, -1, -1, 6, -1, 4, -1, -1,
                    4, -1, 3, -1, 4, -1, 6, -1,
                    7, -1, -1, -1, -1, -1, -1, -1
                ),
                wave = Wave.PAD, drums = 1,
                bars = 8, seventh = true, snare = true
            ),
            keywords = "استرخاء دافئ هادئ طويل"
        ),
        musicItem(
            "music_cinematic", "أوتار سينمائية متصاعدة (مولّدة)",
            MusicSpec(
                bpm = 92.0, rootHz = 146.83, scale = harmonicMinor,
                chords = listOf(
                    0 to true, 0 to true, 8 to false, 10 to false,
                    0 to true, 5 to true, 8 to false, 7 to false
                ),
                melody = intArrayOf(
                    4, -1, -1, -1, 6, -1, -1, -1,
                    7, -1, -1, 6, 7, -1, -1, -1,
                    8, -1, -1, -1, 7, -1, 6, -1,
                    7, -1, -1, -1, -1, -1, -1, -1,
                    7, -1, 8, -1, 9, -1, 8, -1,
                    7, -1, 6, -1, 7, -1, -1, -1,
                    9, -1, -1, 8, 7, -1, 6, -1,
                    7, -1, -1, -1, -1, -1, -1, -1
                ),
                wave = Wave.PAD, drums = 1,
                bars = 8, seventh = true, snare = true, echo = true
            ),
            keywords = "سينمائي ملحمي أوتار طويل"
        ),
        musicItem(
            "music_folk", "لحن شعبي مرح (مولّد)",
            MusicSpec(
                bpm = 116.0, rootHz = 196.0, scale = pentatonic,
                chords = listOf(
                    0 to false, 7 to false, 0 to false, 5 to false,
                    0 to false, 7 to false, 9 to true, 7 to false
                ),
                melody = intArrayOf(
                    4, 4, 5, 4, 6, -1, 5, 4,
                    3, 3, 4, 3, 5, -1, 4, -1,
                    4, 4, 5, 4, 7, -1, 6, 5,
                    5, 4, 3, 2, 4, -1, -1, -1,
                    4, 4, 5, 4, 6, -1, 5, 4,
                    3, 4, 5, 6, 7, -1, 6, 5,
                    6, 5, 4, 3, 4, 5, 4, 3,
                    4, -1, -1, -1, -1, -1, -1, -1
                ),
                wave = Wave.PLUCK, drums = 1,
                bars = 8, snare = true
            ),
            keywords = "شعبي مرح رقص طويل"
        ),
        musicItem(
            "music_travel", "نغمات سفر خفيفة (مولّدة)",
            MusicSpec(
                bpm = 104.0, rootHz = 220.0, scale = major,
                chords = listOf(
                    0 to false, 9 to true, 5 to false, 7 to false,
                    0 to false, 9 to true, 5 to false, 7 to false
                ),
                melody = intArrayOf(
                    4, -1, 6, 7, -1, 6, 4, -1,
                    5, -1, 4, 3, -1, 4, -1, -1,
                    6, -1, 7, 8, -1, 7, 6, -1,
                    5, -1, 6, -1, 7, -1, -1, -1,
                    4, -1, 6, 7, -1, 9, 7, -1,
                    8, -1, 7, 6, -1, 5, -1, -1,
                    6, -1, 5, 4, 5, -1, 6, -1,
                    4, -1, -1, -1, -1, -1, -1, -1
                ),
                wave = Wave.BELL, drums = 1,
                bars = 8, seventh = true, echo = true
            ),
            keywords = "سفر خفيف صيف طويل"
        ),
        musicItem(
            "music_focus", "تركيز ودراسة (مولّدة)",
            MusicSpec(
                bpm = 96.0, rootHz = 174.61, scale = pentatonic,
                chords = listOf(
                    0 to false, 9 to true, 5 to false, 7 to false,
                    0 to false, 5 to false, 9 to true, 7 to false
                ),
                melody = intArrayOf(
                    0, 1, 2, 3, 2, 1, 2, 3,
                    0, 1, 2, 1, 0, 1, 2, 1,
                    0, 1, 2, 3, 4, 3, 2, 1,
                    0, 1, 2, 1, 0, -1, -1, -1,
                    0, 1, 2, 3, 2, 3, 4, 3,
                    2, 1, 2, 3, 2, 1, 0, 1,
                    0, 1, 2, 3, 2, 1, 2, 1,
                    0, -1, -1, -1, -1, -1, -1, -1
                ),
                wave = Wave.PLUCK, drums = 0, arp = true,
                bars = 8, seventh = true, echo = true
            ),
            keywords = "تركيز دراسة عمل طويل"
        ),
        // ===== 4.6: ثلاثة مقاطع طويلة جديدة =====
        musicItem(
            "music_eastern_long", "لحن شرقي طويل (مولّد)",
            MusicSpec(
                bpm = 100.0, rootHz = 164.81, scale = hijaz,
                chords = listOf(
                    0 to true, 0 to true, 5 to false, 0 to true,
                    8 to false, 5 to false, 0 to true, 0 to true
                ),
                melody = intArrayOf(
                    7, -1, 6, 7, 8, -1, 7, 6,
                    5, -1, 4, 5, 6, -1, -1, -1,
                    7, -1, 8, 9, 8, 7, 6, 5,
                    4, 5, 6, -1, 7, -1, -1, -1,
                    8, -1, 7, 8, 9, -1, 8, 7,
                    6, -1, 5, 6, 7, -1, -1, -1,
                    7, 6, 5, 4, 5, 6, 7, -1,
                    7, -1, -1, -1, -1, -1, -1, -1
                ),
                wave = Wave.PLUCK, drums = 1, drone = true,
                bars = 8, snare = true, echo = true
            ),
            keywords = "شرقي عود حجاز طويل"
        ),
        musicItem(
            "music_celebration", "إيقاع احتفالي (مولّد)",
            MusicSpec(
                bpm = 126.0, rootHz = 196.0, scale = major,
                chords = listOf(
                    0 to false, 7 to false, 9 to true, 5 to false,
                    0 to false, 7 to false, 5 to false, 7 to false
                ),
                melody = intArrayOf(
                    4, 4, 6, 7, 7, -1, 6, 4,
                    6, 6, 7, 8, 7, -1, 6, -1,
                    4, 4, 6, 7, 9, -1, 8, 7,
                    6, 7, 6, 4, 6, -1, -1, -1,
                    7, 7, 8, 9, 9, -1, 8, 7,
                    6, 6, 7, 8, 7, 6, 4, -1,
                    4, 6, 7, 6, 4, 3, 4, -1,
                    4, -1, -1, -1, -1, -1, -1, -1
                ),
                wave = Wave.PLUCK, drums = 2,
                bars = 8, seventh = true, snare = true
            ),
            keywords = "احتفال فرح رقص طاقة"
        ),
        musicItem(
            "music_meditation", "أجواء تأمل عميقة (مولّدة)",
            MusicSpec(
                bpm = 80.0, rootHz = 130.81, scale = dorian,
                chords = listOf(
                    0 to true, 10 to false, 3 to false, 8 to false,
                    0 to true, 10 to false, 8 to false, 10 to false
                ),
                melody = intArrayOf(
                    7, -1, -1, -1, 6, -1, -1, -1,
                    5, -1, -1, -1, 4, -1, -1, -1,
                    6, -1, -1, -1, 7, -1, -1, -1,
                    8, -1, -1, -1, 7, -1, -1, -1,
                    7, -1, -1, 8, -1, -1, 7, -1,
                    6, -1, -1, -1, 5, -1, -1, -1,
                    4, -1, -1, -1, 5, -1, 6, -1,
                    7, -1, -1, -1, -1, -1, -1, -1
                ),
                wave = Wave.PAD, drums = 0, drone = true,
                bars = 8, seventh = true, echo = true
            ),
            keywords = "تأمل هدوء نوم استرخاء طويل"
        ),
        // ===== 5.2: ثلاثة مقاطع طويلة جديدة =====
        musicItem(
            "music_wedding_eastern", "لحن احتفال شرقي طويل (مولّد)",
            MusicSpec(
                bpm = 110.0, rootHz = 196.0, scale = harmonicMinor,
                chords = listOf(
                    0 to true, 8 to false, 10 to false, 7 to false,
                    0 to true, 5 to true, 8 to false, 7 to false
                ),
                melody = intArrayOf(
                    7, 7, -1, 8, 9, -1, 8, 7,
                    6, -1, 7, -1, 8, -1, -1, -1,
                    9, 9, -1, 8, 7, -1, 6, 7,
                    8, -1, 7, -1, -1, -1, -1, -1,
                    7, 7, -1, 8, 10, -1, 9, 8,
                    7, -1, 8, -1, 9, -1, -1, -1,
                    8, 7, 6, 7, 8, -1, 7, -1,
                    7, -1, -1, -1, -1, -1, -1, -1
                ),
                wave = Wave.PLUCK, drums = 2, drone = true,
                bars = 8, snare = true, echo = true
            ),
            keywords = "زفاف احتفال شرقي رقص طويل"
        ),
        musicItem(
            "music_evening_bells", "أجراس مسائية هادئة (مولّدة)",
            MusicSpec(
                bpm = 90.0, rootHz = 220.0, scale = dorian,
                chords = listOf(
                    0 to true, 3 to false, 10 to false, 5 to false,
                    0 to true, 8 to false, 3 to false, 10 to false
                ),
                melody = intArrayOf(
                    7, -1, -1, 9, -1, -1, 8, -1,
                    7, -1, -1, -1, 6, -1, -1, -1,
                    5, -1, -1, 7, -1, -1, 6, -1,
                    4, -1, -1, -1, -1, -1, -1, -1,
                    8, -1, -1, 10, -1, -1, 9, -1,
                    8, -1, -1, -1, 7, -1, -1, -1,
                    6, -1, 7, -1, 8, -1, 7, -1,
                    7, -1, -1, -1, -1, -1, -1, -1
                ),
                wave = Wave.BELL, drums = 0,
                bars = 8, seventh = true, echo = true
            ),
            keywords = "مساء أجراس هدوء ليل طويل"
        ),
        musicItem(
            "music_fast_arp", "أوتار سريعة متتابعة (مولّدة)",
            MusicSpec(
                bpm = 136.0, rootHz = 174.61, scale = pentatonic,
                chords = listOf(
                    0 to false, 7 to false, 9 to true, 5 to false,
                    0 to false, 5 to false, 7 to false, 9 to true
                ),
                melody = intArrayOf(
                    0, 1, 2, 3, 3, 2, 1, 2,
                    0, 1, 2, 3, 2, 3, 2, 1,
                    0, 1, 2, 3, 3, 2, 1, 2,
                    1, 2, 1, 0, -1, -1, -1, -1,
                    0, 1, 2, 3, 3, 2, 3, 2,
                    1, 2, 3, 2, 1, 2, 1, 0,
                    0, 1, 2, 1, 2, 1, 0, -1,
                    0, -1, -1, -1, -1, -1, -1, -1
                ),
                wave = Wave.PLUCK, drums = 2, arp = true,
                bars = 8, snare = true
            ),
            keywords = "سريع طاقة رياضة أوتار طويل"
        ),
        // ===== 5.8: ثلاثة مقاطع طويلة بمقامات جديدة =====
        musicItem(
            "music_kurd_evening", "لحن مسائي كردي (مولّد)",
            MusicSpec(
                bpm = 94.0, rootHz = 164.81, scale = phrygian,
                chords = listOf(
                    0 to true, 1 to false, 8 to false, 10 to true,
                    0 to true, 8 to false, 1 to false, 0 to true
                ),
                melody = intArrayOf(
                    7, -1, 6, 7, -1, -1, 5, -1,
                    4, -1, -1, 5, 6, -1, -1, -1,
                    7, -1, 8, -1, 7, 6, 5, -1,
                    6, -1, -1, -1, 7, -1, -1, -1,
                    8, -1, 7, 8, -1, 9, 8, 7,
                    6, -1, 5, -1, 6, -1, -1, -1,
                    5, 6, 7, -1, 6, 5, 4, -1,
                    7, -1, -1, -1, -1, -1, -1, -1
                ),
                wave = Wave.PAD, drums = 1, drone = true,
                bars = 8, seventh = true, echo = true
            ),
            keywords = "كردي مسائي شرقي هادئ طويل"
        ),
        musicItem(
            "music_lydian_bright", "أوتار مشرقة صاعدة (مولّدة)",
            MusicSpec(
                bpm = 122.0, rootHz = 196.0, scale = lydian,
                chords = listOf(
                    0 to false, 2 to false, 7 to false, 9 to true,
                    0 to false, 7 to false, 2 to false, 7 to false
                ),
                melody = intArrayOf(
                    4, 6, 7, 6, 8, -1, 7, 6,
                    5, 6, 7, -1, 8, 7, 6, -1,
                    4, 6, 7, 9, 8, -1, 7, 6,
                    7, 6, 5, 4, 6, -1, -1, -1,
                    7, 8, 9, 8, 10, -1, 9, 8,
                    7, 6, 7, 8, 7, -1, 6, -1,
                    6, 7, 8, 7, 6, 5, 4, 5,
                    4, -1, -1, -1, -1, -1, -1, -1
                ),
                wave = Wave.PLUCK, drums = 2,
                bars = 8, seventh = true, snare = true
            ),
            keywords = "مشرق صاعد طاقة صباح طويل"
        ),
        musicItem(
            "music_blues_light", "إيقاع بلوزي خفيف (مولّد)",
            MusicSpec(
                bpm = 112.0, rootHz = 146.83, scale = minorPentatonic,
                chords = listOf(
                    0 to true, 0 to true, 5 to true, 0 to true,
                    7 to true, 5 to true, 0 to true, 7 to true
                ),
                melody = intArrayOf(
                    5, -1, 4, 5, -1, 7, -1, 5,
                    4, -1, 3, 4, -1, -1, 5, -1,
                    5, -1, 4, 5, 7, -1, 8, 7,
                    5, -1, 4, -1, -1, -1, -1, -1,
                    7, -1, 8, 7, -1, 5, 4, 5,
                    6, -1, 5, 4, -1, 3, 4, -1,
                    5, 4, 3, 4, 5, -1, 4, -1,
                    5, -1, -1, -1, -1, -1, -1, -1
                ),
                wave = Wave.PLUCK, drums = 2,
                bars = 8, seventh = true, snare = true, echo = true
            ),
            keywords = "بلوز خفيف إيقاع غيتار طويل"
        ),
        // ===== 6.4: ثلاثة مقاطع طويلة بمقامات جديدة =====
        musicItem(
            "music_mixolydian_road", "إيقاع طريق مفتوح (مولّد)",
            MusicSpec(
                bpm = 104.0, rootHz = 174.61, scale = mixolydian,
                chords = listOf(
                    0 to false, 10 to false, 5 to false, 0 to false,
                    7 to true, 10 to false, 5 to false, 0 to false
                ),
                melody = intArrayOf(
                    4, -1, 6, 7, -1, 6, 4, -1,
                    3, -1, 4, -1, 6, -1, -1, -1,
                    4, -1, 6, 7, 8, -1, 7, 6,
                    4, -1, -1, -1, 3, -1, -1, -1,
                    7, -1, 8, 7, 6, -1, 7, -1,
                    6, 4, -1, 4, 6, -1, -1, -1,
                    4, 6, 7, -1, 6, 4, 3, -1,
                    4, -1, -1, -1, -1, -1, -1, -1
                ),
                wave = Wave.PLUCK, drums = 2,
                bars = 8, seventh = true, snare = true
            ),
            keywords = "طريق سفر مفتوح إيقاع طويل"
        ),
        musicItem(
            "music_melodic_night", "لحن ليلي متدفق (مولّد)",
            MusicSpec(
                bpm = 86.0, rootHz = 220.0, scale = melodicMinor,
                chords = listOf(
                    0 to true, 9 to false, 5 to false, 7 to false,
                    0 to true, 8 to false, 5 to true, 0 to true
                ),
                melody = intArrayOf(
                    7, -1, -1, 6, 7, -1, 8, -1,
                    7, -1, 6, -1, 5, -1, -1, -1,
                    6, -1, 7, -1, 8, -1, 9, 8,
                    7, -1, -1, -1, 6, -1, -1, -1,
                    8, -1, 9, 8, 7, -1, 6, 7,
                    5, -1, -1, 6, 5, -1, -1, -1,
                    4, -1, 5, 6, 7, -1, 6, -1,
                    7, -1, -1, -1, -1, -1, -1, -1
                ),
                wave = Wave.PAD, drums = 1,
                bars = 8, seventh = true, echo = true
            ),
            keywords = "ليلي متدفق هادئ طويل"
        ),
        musicItem(
            "music_hijazkar_dance", "رقصة حجاز كار شرقية (مولّدة)",
            MusicSpec(
                bpm = 118.0, rootHz = 146.83, scale = hijazKar,
                chords = listOf(
                    0 to true, 1 to false, 7 to true, 0 to true,
                    8 to false, 1 to false, 7 to false, 0 to true
                ),
                melody = intArrayOf(
                    7, 6, 7, -1, 8, 7, 6, -1,
                    5, -1, 6, 5, 4, -1, -1, -1,
                    7, 6, 7, 8, 9, -1, 8, 7,
                    6, -1, 5, -1, 7, -1, -1, -1,
                    9, 8, 7, 8, 7, 6, 5, 6,
                    7, -1, -1, 6, 7, -1, -1, -1,
                    5, 6, 7, -1, 6, 5, 4, -1,
                    7, -1, -1, -1, -1, -1, -1, -1
                ),
                wave = Wave.PLUCK, drums = 2, drone = true,
                bars = 8, seventh = true, snare = true, echo = true
            ),
            keywords = "حجاز كار رقصة شرقي طويل"
        ),
        // ===== 7.0: ثلاثة مقاطع طويلة بمقامات جديدة =====
        musicItem(
            "music_whole_tone_dream", "حلم نغمات كاملة عائم (مولّد)",
            MusicSpec(
                bpm = 92.0, rootHz = 220.0, scale = wholeTone,
                chords = listOf(
                    0 to false, 4 to false, 8 to false, 2 to false,
                    6 to false, 10 to false, 4 to false, 0 to false
                ),
                melody = intArrayOf(
                    3, -1, -1, 4, -1, 5, -1, -1,
                    4, -1, 3, -1, -1, 2, -1, -1,
                    3, -1, 5, -1, 6, -1, 5, -1,
                    4, -1, -1, -1, 3, -1, -1, -1,
                    5, -1, 6, -1, 7, -1, 6, 5,
                    4, -1, -1, 3, -1, 4, -1, -1,
                    3, 4, 5, -1, 4, -1, 2, -1,
                    3, -1, -1, -1, -1, -1, -1, -1
                ),
                wave = Wave.PAD, drums = 0,
                bars = 8, seventh = true, echo = true
            ),
            keywords = "حلم عائم هادئ نغمات كاملة طويل"
        ),
        musicItem(
            "music_blues_groove", "إيقاع بلوز خفيف (مولّد)",
            MusicSpec(
                bpm = 100.0, rootHz = 164.81, scale = bluesScale,
                chords = listOf(
                    0 to false, 0 to false, 5 to false, 0 to false,
                    7 to false, 5 to false, 0 to false, 7 to false
                ),
                melody = intArrayOf(
                    3, -1, 4, 3, -1, 2, -1, 1,
                    3, -1, -1, 4, 5, -1, 4, 3,
                    2, -1, 3, -1, 1, -1, -1, -1,
                    3, 4, -1, 3, 2, -1, 1, -1,
                    5, -1, 4, 3, 4, -1, 2, -1,
                    3, -1, 2, 1, -1, -1, 2, -1,
                    3, -1, 4, 5, 4, 3, 2, 1,
                    3, -1, -1, -1, -1, -1, -1, -1
                ),
                wave = Wave.PLUCK, drums = 2,
                bars = 8, seventh = true, snare = true
            ),
            keywords = "بلوز إيقاع غيتار خفيف طويل"
        ),
        musicItem(
            "music_hungarian_dance", "رقصة مجرية سريعة (مولّدة)",
            MusicSpec(
                bpm = 126.0, rootHz = 196.0, scale = hungarianMinor,
                chords = listOf(
                    0 to true, 7 to false, 0 to true, 8 to false,
                    3 to false, 7 to false, 0 to true, 7 to false
                ),
                melody = intArrayOf(
                    7, 6, 7, -1, 8, 7, 6, 5,
                    4, -1, 5, 6, 7, -1, -1, -1,
                    7, 6, 7, 8, 9, 8, 7, 6,
                    5, 6, 7, -1, -1, -1, 6, -1,
                    9, 8, 9, -1, 10, 9, 8, 7,
                    6, -1, 7, 8, 7, -1, 6, -1,
                    5, 6, 7, 8, 7, 6, 5, 4,
                    7, -1, -1, -1, -1, -1, -1, -1
                ),
                wave = Wave.PLUCK, drums = 2,
                bars = 8, seventh = true, snare = true, echo = true
            ),
            keywords = "رقصة مجرية سريعة شرقي طويل"
        )
    )

    /** عدّ التصنيفات مرة واحدة لا مسح للكتالوج مع كل فتح ورقة (5.8). */
    val CATEGORY_COUNTS: Map<String, Int> =
        items.groupingBy { it.category }.eachCount()

    private val byIdMap: Map<String, GeneratedItem> =
        items.associateBy { it.id }

    fun byId(id: String): GeneratedItem? = byIdMap[id]
}
