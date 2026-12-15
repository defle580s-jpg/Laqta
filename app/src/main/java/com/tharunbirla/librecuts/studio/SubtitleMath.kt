package com.tharunbirla.librecuts.studio

import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import kotlin.math.max

/**
 * حسابات الترجمة النقية (2.2، بلا أندرويد): تحليل SRT/VTT
 * بترميزات شائعة، تصدير SRT، إزاحة مزامنة شاملة، حارات
 * الأسطر المتداخلة، موضع الصندوق، والأنماط الجاهزة.
 * الترجمة يدوية/مستوردة فقط — لا تفريغ ولا ترجمة تلقائية.
 */
object SubtitleMath {

    // 1ms فقط: ملفات مصممة على أسطر 0.10/0.11ث متتالية
    // (174 سطراً عند محمد) كان حدّ 200ms يمدّ كل سطر فوق
    // التالي فيتكدس صفوفاً متراكبة. التوقيت كما في الملف
    // بالملي ثانية بلا تقريب ولا تمديد
    const val MIN_CUE_MS = 1L
    const val MAX_CUES = 1000
    const val MAX_CUE_CHARS = 500
    // سقف الخط الزمني نفسه في StudioModel: تجاوزه كان يجعل
    // normalize يقصّ البدايات عند ساعة فيتكدس كل ما بعدها
    const val MAX_CUE_END_MS = 3_600_000L + MIN_CUE_MS

    /** قصّ نص بسقف دون شطر زوج بديل (إيموجي) في المنتصف. */
    fun safeTake(text: String, maxChars: Int): String {
        if (text.length <= maxChars) return text
        var end = maxChars
        if (end > 0 && text[end - 1].isHighSurrogate()) end--
        return text.substring(0, end)
    }

    /** نتيجة تحليل ملف ترجمة: سطور صالحة وما تُخطّي/أُصلح بصدق. */
    data class ParseResult(
        val cues: List<SubtitleCue>,
        val skipped: Int,
        val repaired: Int,
        val truncated: Int
    )

    data class Preset(
        val id: String,
        val name: String,
        val style: SubtitleStyle
    )

    val PRESETS: List<Preset> = listOf(
        Preset(
            "classic", "كلاسيكي",
            SubtitleStyle(
                presetId = "classic", sizeFrac = 0.045f,
                textColor = 0xFFFFFFFF.toInt(),
                outlineColor = 0xFF000000.toInt(),
                outlineWidthFrac = 0.14f,
                bgColor = 0xFF000000.toInt(), bgAlpha = 0.55f,
                position = "bottom"
            )
        ),
        Preset(
            "bold_yellow", "أصفر عريض",
            SubtitleStyle(
                presetId = "bold_yellow", sizeFrac = 0.052f,
                textColor = 0xFFFFEB3B.toInt(),
                outlineColor = 0xFF000000.toInt(),
                outlineWidthFrac = 0.18f,
                bgColor = 0, bgAlpha = 0f,
                position = "bottom"
            )
        ),
        Preset(
            "clean_white", "أبيض نظيف",
            SubtitleStyle(
                presetId = "clean_white", sizeFrac = 0.042f,
                textColor = 0xFFFFFFFF.toInt(),
                outlineColor = 0xFF000000.toInt(),
                outlineWidthFrac = 0.10f,
                bgColor = 0, bgAlpha = 0f,
                position = "bottom"
            )
        ),
        Preset(
            "dark_box", "صندوق داكن",
            SubtitleStyle(
                presetId = "dark_box", sizeFrac = 0.046f,
                textColor = 0xFFFFFFFF.toInt(),
                outlineColor = 0,
                outlineWidthFrac = 0f,
                bgColor = 0xFF000000.toInt(), bgAlpha = 0.78f,
                position = "bottom"
            )
        ),
        Preset(
            "orange", "برتقالي لقطة",
            SubtitleStyle(
                presetId = "orange", sizeFrac = 0.048f,
                textColor = 0xFFFF7A1A.toInt(),
                outlineColor = 0xFF000000.toInt(),
                outlineWidthFrac = 0.14f,
                bgColor = 0xFF000000.toInt(), bgAlpha = 0.45f,
                position = "bottom"
            )
        ),
        Preset(
            "large_center", "كبير وسط",
            SubtitleStyle(
                presetId = "large_center", sizeFrac = 0.065f,
                textColor = 0xFFFFFFFF.toInt(),
                outlineColor = 0xFF000000.toInt(),
                outlineWidthFrac = 0.16f,
                bgColor = 0xFF000000.toInt(), bgAlpha = 0.40f,
                position = "center"
            )
        ),
        Preset(
            "small_top", "صغير أعلى",
            SubtitleStyle(
                presetId = "small_top", sizeFrac = 0.036f,
                textColor = 0xFFFFFFFF.toInt(),
                outlineColor = 0xFF000000.toInt(),
                outlineWidthFrac = 0.12f,
                bgColor = 0xFF000000.toInt(), bgAlpha = 0.50f,
                position = "top"
            )
        )
    )

    fun presetById(id: String?): Preset? = PRESETS.firstOrNull { it.id == id }

    /** نسخة مستقلة من نمط جاهز (لا مشاركة كائن مع القائمة). */
    fun styleForPreset(id: String): SubtitleStyle =
        (presetById(id) ?: PRESETS.first()).style.copy()

    // ---------- الترميز ----------
    /**
     * فكّ بايتات ملف ترجمة: BOM لـUTF-8/UTF-16، ثم UTF-8
     * صارم، وعند فشله windows-1256 (عربي شائع في ملفات SRT
     * قديمة) — لا أحرف استبدال صامتة تبتلع النص العربي.
     */
    fun decode(bytes: ByteArray): String {
        // UTF-32 بعلامته قبل UTF-16: علامة LE تبدأ كعلامة
        // UTF-16LE فكانت تترك NUL بين كل حرفين
        if (bytes.size >= 4 &&
            bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte() &&
            bytes[2] == 0.toByte() && bytes[3] == 0.toByte()
        ) {
            return String(bytes, 4, bytes.size - 4, Charset.forName("UTF-32LE"))
        }
        if (bytes.size >= 4 &&
            bytes[0] == 0.toByte() && bytes[1] == 0.toByte() &&
            bytes[2] == 0xFE.toByte() && bytes[3] == 0xFF.toByte()
        ) {
            return String(bytes, 4, bytes.size - 4, Charset.forName("UTF-32BE"))
        }
        if (bytes.size >= 3 &&
            bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() &&
            bytes[2] == 0xBF.toByte()
        ) {
            return String(bytes, 3, bytes.size - 3, Charsets.UTF_8)
        }
        if (bytes.size >= 2 &&
            bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()
        ) {
            return String(bytes, 2, bytes.size - 2, Charsets.UTF_16LE)
        }
        if (bytes.size >= 2 &&
            bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()
        ) {
            return String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE)
        }
        // UTF-16 بلا علامة (ملفات SRT قديمة من ويندوز): بايتات
        // ASCII مع NUL في مواضع ثابتة، وUTF-8 الصارم يقبلها
        // فيضيع كل سطر بدل فشل الترميز
        if (bytes.size >= 8) {
            var nulOdd = 0
            var nulEven = 0
            var pairs = 0
            var i = 0
            while (i + 1 < bytes.size && pairs < 200) {
                if (bytes[i] == 0.toByte()) nulEven++
                if (bytes[i + 1] == 0.toByte()) nulOdd++
                i += 2
                pairs++
            }
            if (pairs > 0 && nulOdd > pairs * 3 / 4 && nulEven == 0) {
                return String(bytes, Charsets.UTF_16LE)
            }
            if (pairs > 0 && nulEven > pairs * 3 / 4 && nulOdd == 0) {
                return String(bytes, Charsets.UTF_16BE)
            }
        }
        val strictUtf8 = Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        return try {
            strictUtf8.decode(ByteBuffer.wrap(bytes)).toString()
        } catch (e: Exception) {
            try {
                String(bytes, Charset.forName("windows-1256"))
            } catch (e2: Exception) {
                String(bytes, Charsets.ISO_8859_1)
            }
        }
    }

    // ---------- التحليل ----------
    private val TIMING = Regex(
        """(\d{1,3}):(\d{2}):(\d{2})[,.](\d{1,3})\s*-->\s*""" +
            """(\d{1,3}):(\d{2}):(\d{2})[,.](\d{1,3})"""
    )
    private val TIMING_SHORT = Regex(
        """(\d{1,3}):(\d{2})[,.](\d{1,3})\s*-->\s*""" +
            """(\d{1,3}):(\d{2})[,.](\d{1,3})"""
    )

    /** زمن SRT/VTT واحد بالملي: hh:mm:ss,mmm أو mm:ss.mmm. */
    fun parseTimestamp(text: String): Long? {
        val t = text.trim()
        Regex("""(\d{1,3}):(\d{2}):(\d{2})[,.](\d{1,3})""")
            .matchEntire(t)?.let { m ->
                val (h, min, s, ms) = m.destructured
                return stampMs(h.toLong(), min.toLong(), s.toLong(), ms)
            }
        Regex("""(\d{1,3}):(\d{2})[,.](\d{1,3})""")
            .matchEntire(t)?.let { m ->
                val (min, s, ms) = m.destructured
                // صيغة mm:ss قد تتجاوز دقائقها 59 في ملفات طويلة
                return stampMs(0L, min.toLong(), s.toLong(), ms, true)
            }
        return null
    }

    private fun stampMs(
        h: Long, m: Long, s: Long, msPart: String,
        largeMinutes: Boolean = false
    ): Long? {
        if ((!largeMinutes && m > 59L) || s > 59L) return null
        val ms = msPart.padEnd(3, '0').take(3).toLong()
        return ((h * 60L + m) * 60L + s) * 1000L + ms
    }

    fun formatTimestamp(ms: Long): String {
        val total = max(0L, ms)
        val h = total / 3_600_000L
        val m = (total % 3_600_000L) / 60_000L
        val s = (total % 60_000L) / 1000L
        val milli = total % 1000L
        return "%02d:%02d:%02d,%03d".format(h, m, s, milli)
    }

    /**
     * تحليل SRT أو VTT (يُكتشف من ترويسة WEBVTT أو من شكل
     * الأسطر): كتل مفصولة بسطر فارغ، رقم/معرّف اختياري، سطر
     * توقيت، ثم النص. كتل NOTE/STYLE/REGION في VTT تُتخطى،
     * وإعدادات VTT بعد زمن النهاية تُتجاهل، ووسوم التنسيق
     * ‏<i>/<font> وأقواس ASS ‏{\...} تُنزع ويبقى النص.
     * كتلة تالفة (بلا توقيت/بلا نص) تُتخطى وتُعدّ، ونهاية
     * قبل البداية تُصلح لثانية واحدة وتُعدّ — لا انهيار ولا
     * اختفاء صامت. المتداخلة تبقى كما هي.
     */
    fun parse(content: String): ParseResult {
        val normalized = content
            .removePrefix("\uFEFF")
            .replace("\r\n", "\n").replace('\r', '\n')
        val blocks = normalized.split(Regex("\n[ \t]*\n"))
        val cues = mutableListOf<SubtitleCue>()
        var skipped = 0
        var repaired = 0
        for (block in blocks) {
            var lines = block.lines().map { it.trim() }
                .filter { it.isNotEmpty() }
            if (lines.isEmpty()) continue
            val first = lines.first()
            // ترويسة WEBVTT قد تلتصق بأول سطر بلا سطر فارغ
            // (ومعها بيانات وصفية): إسقاط سطرها فقط ومتابعة
            // الكتلة، لا إسقاط أول سطر ترجمة معها
            val hadHeader = first.startsWith("WEBVTT")
            if (hadHeader) {
                lines = lines.drop(1)
                if (lines.isEmpty()) continue
            } else if (first == "NOTE" ||
                first.startsWith("NOTE ") || first.startsWith("NOTE\t") ||
                first == "STYLE" || first == "REGION"
            ) {
                // تعليق/نمط VTT: ليست سطر ترجمة ولا تُعدّ تالفة
                continue
            }
            val timingIndex = lines.indexOfFirst {
                TIMING.containsMatchIn(it) || TIMING_SHORT.containsMatchIn(it)
            }
            if (timingIndex < 0) {
                // كتلة الترويسة وحدها (بيانات وصفية) ليست تالفة
                if (!hadHeader) skipped++
                continue
            }
            val timingLine = lines[timingIndex]
            val times = parseTimingLine(timingLine)
            if (times == null) {
                skipped++
                continue
            }
            var (start, end) = times
            val rawText = lines.drop(timingIndex + 1)
                .joinToString("\n")
            val text = cleanText(rawText)
            if (text.isBlank()) {
                skipped++
                continue
            }
            if (end <= start) {
                // تالف فعلاً (نهاية قبل البداية): أقصر إصلاح
                // ممكن بدل ثانية كاملة تبتلع الأسطر التالية
                end = start + MIN_CUE_MS
                repaired++
            }
            cues += SubtitleCue(
                startMs = start,
                endMs = end,
                text = safeTake(text, MAX_CUE_CHARS)
            )
        }
        cues.sortWith(compareBy({ it.startMs }, { it.endMs }))
        val truncated = max(0, cues.size - MAX_CUES)
        return ParseResult(
            cues = cues.take(MAX_CUES),
            skipped = skipped,
            repaired = repaired,
            truncated = truncated
        )
    }

    private fun parseTimingLine(line: String): Pair<Long, Long>? {
        TIMING.find(line)?.let { m ->
            val g = m.groupValues
            val start = stampMs(
                g[1].toLong(), g[2].toLong(), g[3].toLong(), g[4]
            ) ?: return null
            val end = stampMs(
                g[5].toLong(), g[6].toLong(), g[7].toLong(), g[8]
            ) ?: return null
            return start to end
        }
        TIMING_SHORT.find(line)?.let { m ->
            val g = m.groupValues
            val start = stampMs(0L, g[1].toLong(), g[2].toLong(), g[3], true)
                ?: return null
            val end = stampMs(0L, g[4].toLong(), g[5].toLong(), g[6], true)
                ?: return null
            return start to end
        }
        return null
    }

    /** نزع وسوم التنسيق وكشف الكيانات الشائعة، مع إبقاء الأسطر. */
    fun cleanText(raw: String): String {
        var text = raw
            .replace(Regex("""\{\\[^}]*\}"""), "")
            // فواصل ASS الصريحة وفاصل <br> أسطر عرض لا تُبتلع
            .replace("\\N", "\n").replace("\\n", "\n")
            .replace("\\h", " ")
            .replace(Regex("""(?i)<br\s*/?>"""), "\n")
            // وسوم تنسيق معروفة ووسوم توقيت VTT فقط: نزع كل
            // <...> كان يبتلع نصاً مثل «5 < 6 و 7 > 4»
            .replace(
                Regex(
                    """(?i)</?(?:i|b|u|s|font|span|div|p|v|c|ruby|rt|lang|""" +
                        """em|strong|small|sub|sup)(?:\s[^>]*)?>"""
                ), ""
            )
            .replace(Regex("""<\d{1,3}:\d{2}(?::\d{2})?[,.]\d{1,3}>"""), "")
        // كيانات رقمية عشرية/ست عشرية (عربية غالباً في VTT)
        text = Regex("""&#(\d{1,7});""").replace(text) { m ->
            val code = m.groupValues[1].toIntOrNull()
            if (code != null && code in 1..0x10FFFF) {
                String(Character.toChars(code))
            } else m.value
        }
        text = Regex("""&#[xX]([0-9a-fA-F]{1,6});""").replace(text) { m ->
            val code = m.groupValues[1].toIntOrNull(16)
            if (code != null && code in 1..0x10FFFF) {
                String(Character.toChars(code))
            } else m.value
        }
        text = text
            .replace("&nbsp;", " ")
            .replace("&lrm;", "\u200E")
            .replace("&rlm;", "\u200F")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&apos;", "'")
            .replace("&amp;", "&")
        text = text.lines().joinToString("\n") { it.trim() }
        return text.trim()
    }

    // ---------- تصدير SRT ----------
    /** SRT مرقّم من جديد مرتباً زمنياً؛ الفارغ يُستبعد. */
    fun toSrt(cues: List<SubtitleCue>): String {
        val sorted = cues.filter { it.text.isNotBlank() }
            .sortedWith(compareBy({ it.startMs }, { it.endMs }))
        val sb = StringBuilder()
        sorted.forEachIndexed { index, cue ->
            if (index > 0) sb.append('\n')
            sb.append(index + 1).append('\n')
            sb.append(formatTimestamp(cue.startMs))
                .append(" --> ")
                .append(formatTimestamp(max(cue.endMs, cue.startMs + MIN_CUE_MS)))
                .append('\n')
            // سطر فارغ داخل النص كان يفصل الكتلة عند إعادة
            // الاستيراد فيضيع بقية السطر: يُطوى لأسطر متصلة
            sb.append(
                cue.text.lines().map { it.trim() }
                    .filter { it.isNotEmpty() }.joinToString("\n")
            ).append('\n')
        }
        return sb.toString()
    }

    // ---------- العمليات ----------
    /** سطر جديد عند رأس التشغيل: ثانيتان أو حتى نهاية المشروع. */
    fun newCueAt(playheadMs: Long, projectDurationMs: Long): SubtitleCue {
        val start = max(0L, playheadMs)
            .coerceAtMost(MAX_CUE_END_MS - MIN_CUE_MS)
        var end = start + 2000L
        if (projectDurationMs > start + MIN_CUE_MS) {
            end = minOf(end, projectDurationMs)
        }
        if (end < start + MIN_CUE_MS) end = start + MIN_CUE_MS
        end = end.coerceAtMost(MAX_CUE_END_MS)
        return SubtitleCue(startMs = start, endMs = end, text = "")
    }

    /**
     * إزاحة مزامنة شاملة: كل السطور غير المقفلة تتحرك بنفس
     * المقدار، مقصوصاً حتى لا يسبق أبكر سطر الصفر. يعيد
     * المقدار المطبق فعلياً (قد يكون أقل من المطلوب أو صفراً).
     */
    fun shiftAll(cues: List<SubtitleCue>, deltaMs: Long): Long {
        val movable = cues.filter { !it.locked }
        if (movable.isEmpty() || deltaMs == 0L) return 0L
        val earliest = movable.minOf { it.startMs }
        val latestEnd = movable.maxOf { it.endMs }
        // سقف علوي أيضاً: إزاحة بعد ساعة كانت تتكدس عند قصّ
        // normalize وتتشوه مدد السطور وتباعدها
        val applied = deltaMs.coerceIn(
            -earliest, max(0L, MAX_CUE_END_MS - latestEnd)
        )
        if (applied == 0L) return 0L
        movable.forEach {
            it.startMs += applied
            it.endMs += applied
        }
        return applied
    }

    /** نقل سطر بلا تغيير مدته، مقصوصاً عند الصفر وسقف الخط. */
    fun moveCue(cue: SubtitleCue, newStartMs: Long): Boolean {
        if (cue.locked) return false
        val duration = max(MIN_CUE_MS, cue.durationMs)
        val start = newStartMs.coerceIn(
            0L, max(0L, MAX_CUE_END_MS - duration)
        )
        cue.startMs = start
        cue.endMs = start + duration
        return true
    }

    /**
     * قصّ حافتي سطر بسحب: الحافة المتحركة وحدها تُقصّ عند
     * الأخرى (كقصّ النص) — سحب اليسرى بعد اليمنى كان يمدّ
     * النهاية يميناً بدل وقوف البداية عند حدّ أدنى للمدة.
     */
    fun trimCue(cue: SubtitleCue, newStartMs: Long, newEndMs: Long): Boolean {
        if (cue.locked) return false
        var start = max(0L, newStartMs)
        var end = newEndMs.coerceAtMost(MAX_CUE_END_MS)
        if (newEndMs == cue.endMs && newStartMs != cue.startMs) {
            start = minOf(start, cue.endMs - MIN_CUE_MS).coerceAtLeast(0L)
            end = cue.endMs
        } else {
            start = start.coerceAtMost(MAX_CUE_END_MS - MIN_CUE_MS)
            end = max(start + MIN_CUE_MS, end)
                .coerceAtMost(MAX_CUE_END_MS)
            if (end - start < MIN_CUE_MS) start = end - MIN_CUE_MS
        }
        cue.startMs = start
        cue.endMs = end
        return true
    }

    /**
     * تعيين بداية/نهاية دقيقتين من حقول اللوحة. نهاية لا
     * تتجاوز البداية خطأ إدخال يُرفض (false) بدل إصلاح
     * صامت يغيّر ما كتبه المستخدم؛ مدة أقصر من الحد تُمدّ.
     */
    fun setTimes(cue: SubtitleCue, startMs: Long, endMs: Long): Boolean {
        if (cue.locked) return false
        if (endMs <= startMs) return false
        val start = startMs.coerceIn(0L, MAX_CUE_END_MS - MIN_CUE_MS)
        var end = endMs.coerceAtMost(MAX_CUE_END_MS)
        if (end < start + MIN_CUE_MS) end = start + MIN_CUE_MS
        cue.startMs = start
        cue.endMs = end
        return true
    }

    /** تكرار سطر مباشرة بعد نهايته بنفس المدة والنص. */
    fun duplicateCue(
        project: StudioProject, cueId: String
    ): SubtitleCue? {
        val cue = project.subtitleById(cueId) ?: return null
        if (cue.locked) return null
        if (project.subtitleCues.size >= MAX_CUES) return null
        if (cue.endMs + cue.durationMs > MAX_CUE_END_MS) return null
        val copy = cue.copy(
            id = newId(),
            startMs = cue.endMs,
            endMs = cue.endMs + cue.durationMs,
            locked = false
        )
        project.subtitleCues.add(copy)
        project.normalize()
        return copy
    }

    /**
     * السطر الظاهر عند لحظة: واحد فقط أبداً. إن تداخل سطران
     * فعلاً في الملف فالأحدث بداية يفوز (وعند تساوي البداية
     * الأخير ترتيباً) بدل تكديس صفوف فوق بعضها.
     */
    fun activeAt(cues: List<SubtitleCue>, timeMs: Long): List<SubtitleCue> {
        val winner = cues.withIndex()
            .filter {
                timeMs >= it.value.startMs &&
                    timeMs < it.value.endMs &&
                    it.value.text.isNotBlank()
            }
            .maxWithOrNull(
                compareBy({ it.value.startMs }, { it.index })
            )?.value
        return if (winner == null) emptyList() else listOf(winner)
    }

    /**
     * نوافذ ظهور التصدير: نهاية كل سطر مقصوصة عند بداية
     * السطر التالي الأحدث إن تداخلا، وسطر يبدأ مع آخر في
     * اللحظة نفسها يخسر للأخير فتكون نافذته فارغة وتُستبعد.
     * بلا تداخل النوافذ هي توقيتات الملف حرفياً.
     */
    fun visibleWindows(
        cues: List<SubtitleCue>
    ): List<Pair<SubtitleCue, Long>> {
        val sorted = cues.withIndex()
            .filter { it.value.text.isNotBlank() }
            .sortedWith(
                compareBy({ it.value.startMs }, { it.index })
            )
        return sorted.mapIndexed { i, indexed ->
            val cue = indexed.value
            val nextStart = sorted.getOrNull(i + 1)?.value?.startMs
            val effectiveEnd = if (nextStart == null) {
                cue.endMs
            } else {
                minOf(cue.endMs, nextStart)
            }
            cue to effectiveEnd
        }.filter { (cue, end) -> end > cue.startMs }
    }

    /**
     * حارات التكديس للمتداخلة: تلوين فترات مرتب زمنياً بأقرب
     * حارة تنتهي (كومة صغرى، O(n log n) — المسح الخطي كان
     * O(n²) مع ألف سطر متداخل في كل إطار معاينة). نفس
     * التوزيع في المعاينة والتصدير حتى لا يغطي سطران
     * متداخلان بعضهما في أحدهما فقط.
     */
    fun lanes(
        cues: List<SubtitleCue>, includeBlank: Boolean = false
    ): Map<String, Int> {
        val sorted = cues
            .filter { includeBlank || it.text.isNotBlank() }
            .sortedWith(compareBy({ it.startMs }, { it.endMs }))
        val result = mutableMapOf<String, Int>()
        // (نهاية الحارة، رقمها): الأبكر نهايةً أولاً، والتعادل
        // بالأصغر رقماً حتى يكون التوزيع حتمياً
        val busy = java.util.PriorityQueue<Pair<Long, Int>>(
            compareBy({ it.first }, { it.second })
        )
        val free = java.util.PriorityQueue<Int>()
        var nextLane = 0
        for (cue in sorted) {
            while (busy.isNotEmpty() && busy.peek().first <= cue.startMs) {
                free.add(busy.poll().second)
            }
            val lane = if (free.isNotEmpty()) free.poll() else nextLane++
            busy.add(cue.endMs to lane)
            result[cue.id] = lane
        }
        return result
    }

    /**
     * إزاحة تكديس سطر فوق الحارات الأدنى المتداخلة معه
     * زمنياً: مجموع (أطول صندوق في كل حارة أدنى متداخلة +
     * فجوة). بلا هذا كانت حارة قصيرة فوق سطر طويل بثلاثة
     * أسطر تُرسم فوقه وتغطيه، لأن الإزاحة كانت تُحسب من
     * ارتفاع السطر نفسه مضروباً برقم حارته.
     * [heightsById] ارتفاع صندوق كل سطر بوحدة الإطار نفسه.
     */
    fun stackedOffset(
        cue: SubtitleCue,
        cues: List<SubtitleCue>,
        laneById: Map<String, Int>,
        heightsById: Map<String, Float>,
        gap: Float
    ): Float {
        val myLane = laneById[cue.id] ?: 0
        if (myLane <= 0) return 0f
        val tallest = FloatArray(myLane)
        for (other in cues) {
            if (other.id == cue.id || other.text.isBlank()) continue
            val lane = laneById[other.id] ?: continue
            if (lane >= myLane) continue
            if (other.startMs >= cue.endMs || cue.startMs >= other.endMs) {
                continue
            }
            val h = heightsById[other.id] ?: continue
            if (h > tallest[lane]) tallest[lane] = h
        }
        var offset = 0f
        for (h in tallest) if (h > 0f) offset += h + gap
        return offset
    }

    /**
     * أعلى صندوق سطر داخل إطار ارتفاعه [frameH]: أسفل بهامش
     * 4% والحارات الأعلى فوقه، أعلى بهامش 4% والحارات تحته،
     * وسط متمركز والحارات فوقه. [offsetBelow] إزاحة التكديس
     * من [stackedOffset]؛ غيابها يفترض صناديق بارتفاع هذا
     * السطر نفسه (توافق النداءات القديمة). نفس الصيغة
     * معاينة وتصديراً فيتطابق الموضع نسبياً.
     */
    fun boxTop(
        position: String, frameH: Float, boxH: Float, lane: Int,
        offsetBelow: Float = -1f
    ): Float {
        val margin = frameH * 0.04f
        val gap = frameH * 0.012f
        val offset = if (offsetBelow >= 0f) offsetBelow
            else lane * (boxH + gap)
        val top = when (position) {
            "top" -> margin + offset
            "center" -> (frameH - boxH) / 2f - offset
            else -> frameH - margin - boxH - offset
        }
        return top.coerceIn(0f, max(0f, frameH - boxH))
    }
}
