package com.tharunbirla.librecuts.studio

import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * إعدادات تصدير 2.0 (نقية، قابلة لاختبار وحدة): دقة ومعدل إطارات
 * بسقف صادق حسب المصدر (لا تكبير وهمي فوق ما صُوّر)، جودة جاهزة
 * أو يدوية (CRF أو معدل بت)، صوت فقط M4A/MP3، غلاف، واسم ملف.
 * نسبة الإخراج تتبع إطار المشروع (أول مقطع معروف الأبعاد) دائماً.
 * تُحفظ آخر إعدادات في SharedPreferences (ExportPanel).
 */
data class ExportSettings(
    var mode: String = "video",          // video | audio
    var resolution: String = "original", // original | 2160 | 1080 | 720 | 480 (الضلع القصير)
    var fpsChoice: Int = 0,              // 0 = أصلي، وإلا 24/25/30/50/60
    var quality: String = "high",        // high | medium | low | manual
    var manualUseBitrate: Boolean = false,
    var crf: Int = 20,                   // 12..35 عند اليدوي بـCRF
    var videoBitrateKbps: Int = 8000,    // عند اليدوي بمعدل بت
    var audioFormat: String = "m4a",     // m4a | mp3 (الصوت فقط)
    var audioBitrateKbps: Int = 192,     // 64/96/128/192/256/320 (الصوت فقط)
    var fileName: String = "",           // فارغ = اسم تلقائي من المشروع
    var coverEnabled: Boolean = false,
    var coverMs: Long = 0L               // زمن إطار الغلاف على الخط الزمني
) {
    fun normalized(): ExportSettings = copy(
        mode = if (mode == "audio") "audio" else "video",
        resolution = if (resolution in RESOLUTIONS) resolution else "original",
        fpsChoice = if (fpsChoice in FPS_CHOICES) fpsChoice else 0,
        quality = if (quality in QUALITIES) quality else "high",
        crf = crf.coerceIn(12, 35),
        videoBitrateKbps = videoBitrateKbps.coerceIn(300, 60000),
        audioFormat = if (audioFormat == "mp3") "mp3" else "m4a",
        audioBitrateKbps = audioBitrateKbps.coerceIn(64, 320),
        fileName = fileName.take(120),
        coverMs = coverMs.coerceAtLeast(0L)
    )

    companion object {
        val RESOLUTIONS = listOf("original", "2160", "1080", "720", "480")
        val FPS_CHOICES = listOf(0, 24, 25, 30, 50, 60)
        val QUALITIES = listOf("high", "medium", "low", "manual")
        val AUDIO_BITRATES = listOf(64, 96, 128, 192, 256, 320)
    }
}

object ExportMath {

    /** نتيجة حلّ الإعدادات على مشروع بعينه: ما سيخرج فعلاً. */
    data class Resolved(
        val width: Int,
        val height: Int,
        val fps: Int,
        val crf: Int,               // -1 عند معدل بت يدوي
        val videoBitrateKbps: Int,  // 0 عند CRF
        val audioBitrateKbps: Int,
        val sourceShortSide: Int,   // ضلع إطار المشروع القصير (سقف الدقة)
        val resolutionCapped: Boolean, // طلب أعلى من المصدر فبقي على المصدر
        val sourceFpsCap: Int,      // سقف الإطارات من المصدر
        val fpsKnown: Boolean,      // false = افتراض 30 معلن (فحص بلا fps)
        val fpsCapped: Boolean      // طلب أعلى من سقف المصدر
    )

    /** CRF ومعدل صوت كل جودة جاهزة. */
    fun qualityPreset(quality: String): Pair<Int, Int> = when (quality) {
        "medium" -> 23 to 128
        "low" -> 28 to 96
        else -> 18 to 192 // high
    }

    fun resolve(project: StudioProject, raw: ExportSettings): Resolved {
        val s = raw.normalized()
        val (baseW, baseH) = ExportCommand.outputSize(project)
        val short = minOf(baseW, baseH)
        val targetShort = when (s.resolution) {
            "2160" -> 2160
            "1080" -> 1080
            "720" -> 720
            "480" -> 480
            else -> short
        }
        // سقف صادق: لا تكبير فوق إطار المصدر أبداً
        val effShort = minOf(targetShort, short)
        val scale = effShort.toDouble() / short
        val w = even((baseW * scale).roundToInt())
        val h = even((baseH * scale).roundToInt())

        // سقف الإطارات: أعلى fps معروف بين مقاطع الفيديو الحية.
        // صور فقط: الحركة (نص/تراكب/انتقال) تولّد إطارات حقيقية
        // حتى 60. بلا fps معروف: افتراض 30 معلن لا ادعاء 60
        val knownFps = project.clips
            .filter { !it.isImage && !ClipMath.isFreeze(it) && it.fps > 0f }
            .maxOfOrNull { it.fps }
        val allImages = project.clips.isNotEmpty() &&
            project.clips.all { it.isImage || ClipMath.isFreeze(it) }
        val fpsCap = when {
            knownFps != null -> knownFps.roundToInt().coerceIn(1, 60)
            allImages -> 60
            else -> 30
        }
        val fps = if (s.fpsChoice == 0) fpsCap else minOf(s.fpsChoice, fpsCap)

        val (presetCrf, presetAudio) = qualityPreset(s.quality)
        val manual = s.quality == "manual"
        val crf = when {
            manual && s.manualUseBitrate -> -1
            manual -> s.crf
            else -> presetCrf
        }
        val videoKbps = if (manual && s.manualUseBitrate) {
            s.videoBitrateKbps
        } else 0
        val audioKbps = if (s.mode == "audio") {
            s.audioBitrateKbps
        } else if (manual) {
            192
        } else {
            presetAudio
        }
        return Resolved(
            width = w, height = h, fps = max(1, fps),
            crf = crf, videoBitrateKbps = videoKbps,
            audioBitrateKbps = audioKbps,
            sourceShortSide = short,
            resolutionCapped = targetShort > short,
            sourceFpsCap = fpsCap,
            fpsKnown = knownFps != null || allImages,
            fpsCapped = s.fpsChoice > fpsCap
        )
    }

    /**
     * حجم تقديري قبل البدء من المدة والمعدلات. معدل بت يدوي وصوت
     * فقط: حساب مباشر دقيق تقريباً. CRF: نموذج بت/بكسل/إطار
     * (0.15 عند CRF20 ويتضاعف/يتناقص كل 6 درجات) — تقدير معلن
     * يتأثر بمحتوى المشهد، لا وعد بحجم نهائي.
     */
    fun estimateBytes(
        project: StudioProject, raw: ExportSettings
    ): Long {
        val s = raw.normalized()
        val r = resolve(project, s)
        val durationSec = max(1L, project.durationMs) / 1000.0
        val audioBytes = r.audioBitrateKbps * 1000.0 / 8.0 * durationSec
        if (s.mode == "audio") {
            return (audioBytes * 1.02 + 4096).toLong()
        }
        val videoKbps = if (r.videoBitrateKbps > 0) {
            r.videoBitrateKbps.toDouble()
        } else {
            val bpp = 0.15 * 2.0.pow((20 - r.crf) / 6.0)
            r.width.toDouble() * r.height * r.fps * bpp / 1000.0
        }
        val videoBytes = videoKbps * 1000.0 / 8.0 * durationSec
        // هامش حاوية/غلاف مضمّن تقريبي
        val coverBytes = if (s.coverEnabled) 300_000.0 else 0.0
        return ((videoBytes + audioBytes) * 1.02 + coverBytes + 8192).toLong()
    }

    /** معدل الفيديو التقديري kbps لعرضه في اللوحة (CRF نموذجي). */
    fun estimatedVideoKbps(project: StudioProject, raw: ExportSettings): Int {
        val r = resolve(project, raw)
        if (r.videoBitrateKbps > 0) return r.videoBitrateKbps
        val bpp = 0.15 * 2.0.pow((20 - r.crf) / 6.0)
        return (r.width.toDouble() * r.height * r.fps * bpp / 1000.0)
            .roundToInt().coerceAtLeast(50)
    }

    /** اسم ملف آمن: بلا امتداد ولا محارف ممنوعة ولا فراغات طرفية. */
    fun sanitizeFileName(name: String, fallback: String): String {
        var clean = name.trim()
            .replace(Regex("\\.(mp4|m4a|mp3|jpg|jpeg|png)$", RegexOption.IGNORE_CASE), "")
            .replace(Regex("[\\\\/:*?\"<>|\\u0000-\\u001F]"), "_")
            .replace(Regex("\\s+"), " ")
            .trim('.', ' ')
            .take(80)
            .trim('.', ' ')
        if (clean.isEmpty()) {
            clean = fallback.trim()
                .replace(Regex("[\\\\/:*?\"<>|\\u0000-\\u001F]"), "_")
                .trim('.', ' ').take(80).trim('.', ' ')
        }
        return clean.ifEmpty { "Laqta" }
    }

    /** زمن غلاف صالح داخل المشروع (قبل آخر إطار بقليل). */
    fun clampCoverMs(project: StudioProject, coverMs: Long): Long {
        val dur = max(1L, project.durationMs)
        return coverMs.coerceIn(0L, max(0L, dur - 100L))
    }

    fun formatBytes(bytes: Long): String = when {
        bytes < 1024 -> "$bytes بايت"
        bytes < 1024 * 1024 -> String.format("%.0f كيلوبايت", bytes / 1024.0)
        bytes < 1024L * 1024 * 1024 ->
            String.format("%.1f ميغابايت", bytes / (1024.0 * 1024))
        else -> String.format("%.2f غيغابايت", bytes / (1024.0 * 1024 * 1024))
    }

    fun formatClock(ms: Long): String {
        val totalSec = max(0L, ms) / 1000
        val h = totalSec / 3600
        val m = (totalSec % 3600) / 60
        val sec = totalSec % 60
        return if (h > 0) String.format("%d:%02d:%02d", h, m, sec)
        else String.format("%d:%02d", m, sec)
    }

    // أقرب بعد زوجي (853 ← 854 لا 852) حتى لا تنحرف النسبة
    private fun even(v: Int): Int = max(2, (v + 1) / 2 * 2)
}
