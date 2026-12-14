package com.tharunbirla.librecuts.studio

import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * بناء أمر FFmpeg للتصدير (نقي، قابل لاختبار وحدة وتجربة على عينات بنظام ffmpeg).
 * المداخل مُحلّلة مسبقاً (مسار ملف أو SAF parameter) وتُمرر كمصفوفة وسائط بلا اقتباس.
 * الصوت: 44.1kHz ستيريو، خلط أصلي (مستوى/كتم/ducking/إزالة ضوضاء) + كل كتل
 * الموسيقى (قص/موضع/مستوى/تلاشي qsin/كي فريم خطي/إزالة ضوضاء) ثم محدّد قمم.
 * النص (1.5): كل كتلة صورة PNG شفافة مرسومة بأندرويد (تشكيل عربي سليم،
 * أضمن من drawtext) بدقة متناسبة مع الإخراج، وتُركّب overlay بتعبيرات
 * موضع/حجم/دوران/شفافية من TextMath — نفس حسابات المعاينة حرفياً.
 * الشفافية المتغيرة عبر geq على ألفا الصورة المقصوصة، والحجم المتغير عبر
 * scale eval=frame، والدوران المتغير عبر rotate؛ الثابت يُخبز في الصورة.
 * اللون (1.7): لكل مقطع جدول LUT ‏.cube مولّد من صيغة ColorMath نفسها
 * التي تنفّذها معاينة GL فيطبّقه lut3d بعد التصغير لملاءمة إطار
 * الإخراج وقبل التعبئة (حتى لا تتلون الهوامش السوداء ولا يعمل
 * lut3d/boxblur على دقة مصدر 8K/صورة ضخمة كاملة)، ثم
 * boxblur/unsharp للتمويه/الحدة.
 * غياب مسار LUT يسقط لسلسلة eq/hue/colorbalance تقريبية معلنة.
 * التراكب (1.9): ملصق PNG مرسوم/صورة/GIF/فيديو PiP يُقصّ
 * (crop) ويُكروما (colorkey) ويُقنّع (geq ألفا بصيغة
 * OverlayMath) ويُحجّم/يُدوّر/يُشفّف بتعبيرات الوضع نفسها،
 * ثم overlay عادي، أو مزج شاشة/ضرب/إضافة بسلسلة
 * blend+alphamerge+overlay حتى تُحترم ألفا التراكب (blend
 * وحده يتجاهلها). صوت PiP يُخلط بمستواه/كتمه. النص فوق
 * التراكب دائماً.
 * التصدير (2.0): [ExportSettings] تحدد الدقة (بسقف المصدر ونسبة
 * المشروع) ومعدل الإطارات (بسقف المصدر) والجودة CRF/معدل بت
 * والصوت فقط والغلاف — الحلّ والحجم التقديري في [ExportMath]،
 * وكل fps في السلاسل من الإعدادات لا 30 ثابتة.
 * الإطار (2.1): نسبة مشروع وملاءمة وخلفية هوامش وقصّ وتدوير\n * وقلب وتقويم لكل مقطع بحساب FrameMath نفسه في المعاينة،\n * والافتراضي القديم يبقى حرفياً لمسودات أقدم.\n * الحركة والمؤثرات (2.3): بعد تأطير المقطع وسرعته (t داخل
 * المقطع على الخط الزمني) مؤثر مرئي ثم وضع كاميرا/كي فريم
 * (scale eval=frame وrotate وألفا geq وoverlay فوق خلفية
 * صلبة) بتعبيرات MotionMath نفسها في معاينة GL. التقريبي
 * المعلن في اللوحة: حبيبات/ضبابية حركة/توهج/خطوط قديمة.
 * الانتقالات (1.8، نموذج تداخل في TransitionMath): كل مقطع يُقطع
 * رأساً/وسطاً/ذيلاً، وقطعة الحدّ تركيب ذيل الصادرة مع رأس الواردة
 * بتعبيرات smoothstep نفسها التي تحسب وضع طبقات المعاينة
 * (overlay/geq/scale/rotate) بدل xfade حتى يتطابق المنحنى الناعم
 * والأنواع كلها (تمويه/دوران لا يعرفهما xfade)؛ والصوت قطع مماثلة
 * بتلاشٍ متقاطع afade qsin أو قطع عند المنتصف. بلا انتقالات يبقى
 * مسار concat الأصلي حرفياً.
 */
object ExportCommand {

    private fun f(v: Double): String = String.format(Locale.US, "%.4f", v)

    /**
     * عامل atempo بدقة عالية (ج4): f بأربع خانات كانت
     * تدوّر سرعة مستعادة 0.99996 إلى 1.0000 فينزاح توقيت
     * الأحداث الداخلية (~120ms عند 50 دقيقة) ولا يصلحه
     * apad/atrim الأخير. ثماني خانات تحفظها كما هي
     */
    internal fun tempoFactor(v: Double): String =
        String.format(Locale.US, "%.8f", v)
    private fun sec(ms: Long): String = f(ms / 1000.0)

    /** نص مرسوم صورةً للتصدير (يرسمه ExportEngine عبر TextRenderer). */
    data class RenderedText(
        val item: TextItem,
        val path: String,
        val pngWidth: Int,
        val pngHeight: Int,
        val supersample: Float,
        val bakedRotation: Boolean,
        val bakedOpacity: Boolean
    )

    /** سطر ترجمة مرسوم صندوق PNG للتصدير (2.2، يرسمه ExportEngine). */
    data class RenderedSubtitle(
        val cue: SubtitleCue,
        val path: String,
        val pngWidth: Int,
        val pngHeight: Int,
        val lane: Int,
        val marginPx: Int,
        // إزاحة تكديس بارتفاعات الحارات الأدنى الفعلية
        // (SubtitleMath.stackedOffset)؛ -1 = افتراض ارتفاع موحد
        val offsetPx: Float = -1f,
        // نهاية الظهور الفعلية (2.3.1): مقصوصة عند بداية
        // السطر التالي عند التداخل فلا يظهر سطران معاً؛
        // -1 = نهاية السطر نفسه كما قبل
        val effectiveEndMs: Long = -1L
    )

    /**
     * مدخل تراكب مُحلّل للتصدير: ملصق PNG مرسوم أو وسائط جهاز.
     * [path] فارغ = لا مدخل (كتلة غير مرئية بلا صوت تُتخطى).
     */
    data class OverlayInput(
        val item: OverlayItem,
        val path: String,
        val srcWidth: Int = 0,
        val srcHeight: Int = 0
    )

    /**
     * أبعاد إطار الإخراج (2.1: نسبة المشروع المختارة أو الأصلية
     * من أول مقطع معروف الأبعاد، زوجية بسقف 3840) — نفسها لرسم
     * النص والتراكب وبناء الأمر، والحساب في [FrameMath].
     */
    fun outputSize(project: StudioProject): Pair<Int, Int> =
        FrameMath.outputSize(project)

    /** أبعاد الإخراج بإعدادات 2.0: نسبة المشروع بسقف دقة المصدر. */
    fun outputSize(
        project: StudioProject, settings: ExportSettings
    ): Pair<Int, Int> {
        val r = ExportMath.resolve(project, settings)
        return r.width to r.height
    }

    /**
     * تعبير مستوى كي فريم خطي متقطع كدالة في t (ثوانٍ داخل الكتلة).
     * بلا نقاط: المستوى الأساسي ثابتاً.
     */
    fun volumeExpression(clip: AudioClip): String {
        val kfs = clip.keyframes.sortedBy { it.offsetMs }
        if (kfs.isEmpty()) return f(clip.volume.toDouble())
        var expr = f(kfs.last().volume.toDouble())
        for (i in kfs.lastIndex - 1 downTo 0) {
            val a = kfs[i]
            val b = kfs[i + 1]
            val ta = a.offsetMs / 1000.0
            val tb = b.offsetMs / 1000.0
            val va = a.volume.toDouble()
            val vb = b.volume.toDouble()
            val lerp = if (tb > ta) {
                "(${f(va)}+(${f(vb)}-${f(va)})*(t-${f(ta)})/${f(tb - ta)})"
            } else f(vb)
            expr = "if(lt(t,${f(tb)}),$lerp,$expr)"
        }
        val first = kfs.first()
        if (first.offsetMs > 0L) {
            expr = "if(lt(t,${sec(first.offsetMs)}),${f(first.volume.toDouble())},$expr)"
        }
        return expr
    }

    /**
     * تعبير خفض الصوت الأصلي: منحدرات ناعمة حول كل كتلة
     * خافضة مسموعة — موسيقى بمقدار المشروع، وتعليق صوتي
     * (2.2) فقط إن فعّل خفض المقطع وبمقداره. أكبر خفض حاضر
     * يفوز، بنفس صيغة AudioMath.duckGainAt في المعاينة.
     */
    fun duckExpression(project: StudioProject): String? {
        if (project.originalMuted) return null
        val ducking = project.audioClips.filter {
            AudioMath.isAudible(it) &&
                AudioMath.duckAmountFor(project, it) > 0f
        }
        if (ducking.isEmpty()) return null
        val ramp = AudioMath.DUCK_RAMP_MS / 1000.0
        val parts = ducking.map { clip ->
            val s = clip.startMs / 1000.0
            val e = clip.endMs / 1000.0
            val amount = AudioMath.duckAmountFor(project, clip)
            "${f(amount.toDouble())}*min(clip((t-${f(s - ramp)})/${f(ramp)},0,1)," +
                "clip((${f(e + ramp)}-t)/${f(ramp)},0,1))"
        }
        // max في FFmpeg ثنائية فقط: max(a,b,c) ينهار التصدير
        // كله مع ثلاث كتل خافضة (موسيقى + تعليقان) — تُطوى
        // متداخلة max(max(a,b),c)
        val reduction = parts.reduce { acc, part -> "max($acc,$part)" }
        return "(1-$reduction)"
    }

    /**
     * @param clipInputs مدخل كل مقطع رئيسي بالترتيب
     * @param audioInputs مدخل كل كتلة صوت بالترتيب (نفس ترتيب project.audioClips)
     * @param outputPath مسار ملف الإخراج
     * @param videoEncoder libx264 عادة؛ بديل عند الفشل
     * @param textRenders صور النصوص المرسومة (الفارغة تُستبعد قبلاً)
     * @param overlayInputs مداخل التراكب بترتيب project.overlayItems
     * (فارغة = بلا تراكب، لتوافق نداءات/اختبارات أقدم)
     */
    fun build(
        project: StudioProject,
        clipInputs: List<String>,
        audioInputs: List<String>,
        outputPath: String,
        videoEncoder: String = "libx264",
        textRenders: List<RenderedText> = emptyList(),
        colorLutPaths: List<String?> = emptyList(),
        overlayInputs: List<OverlayInput> = emptyList(),
        settings: ExportSettings = ExportSettings(),
        subtitleRenders: List<RenderedSubtitle> = emptyList(),
        // 2.4: ملفات تحويلات vidstab لكل مقطع (null = بلا
        // تثبيت أو تعذّر تحليله فيُستخدم deshake معلناً)
        stabilizePaths: List<String?> = emptyList(),
        // 7.2: جداول .cube أصولية ممزوجة القوة لكل مقطع
        assetLutPaths: List<String?> = emptyList()
    ): List<String> {
        require(project.clips.isNotEmpty()) { "لا مقاطع" }
        require(clipInputs.size == project.clips.size) { "مداخل مقاطع ناقصة" }
        require(audioInputs.size == project.audioClips.size) { "مداخل صوت ناقصة" }
        require(
            overlayInputs.isEmpty() ||
                overlayInputs.size == project.overlayItems.size
        ) { "مداخل تراكب ناقصة" }
        val durationMs = max(1L, project.durationMs)
        val resolved = ExportMath.resolve(project, settings)
        val fps = resolved.fps
        val args = mutableListOf("ffmpeg", "-y")
        project.clips.forEachIndexed { i, clip ->
            if (clip.isImage) {
                args += listOf("-loop", "1", "-framerate", fps.toString())
            }
            args += listOf("-i", clipInputs[i])
        }
        audioInputs.forEach { args += listOf("-i", it) }
        // مداخل التراكب: ملصق/صورة حلقة ثابتة، GIF/فيديو بزمنهما.
        // مسار فارغ (غير مرئي بلا صوت) بلا مدخل أصلاً حتى لا
        // يعلّق مدخل حلقي غير مستخدم التصدير
        val overlayInputIndex = arrayOfNulls<Int>(overlayInputs.size)
        var nextInput = project.clips.size + project.audioClips.size
        overlayInputs.forEachIndexed { j, input ->
            if (input.path.isEmpty()) return@forEachIndexed
            if (input.item.kind == "sticker" || input.item.kind == "image") {
                args += listOf("-loop", "1", "-framerate", fps.toString())
            }
            if (input.item.kind == "gif") {
                // المعاينة تكرّر GIF بلا نهاية، وFFmpeg بلا هذا
                // يجمّد آخر إطار إن طالت الكتلة عن مصدرها
                args += listOf("-stream_loop", "-1")
            }
            if (input.item.kind == "lottie") {
                // تسلسل PNG مرندر من Lottie ‏7.2 بحلقة دورة كاملة
                args += listOf(
                    "-stream_loop", "-1",
                    "-framerate", LottieCatalog.EXPORT_FPS.toString()
                )
            }
            args += listOf("-i", input.path)
            overlayInputIndex[j] = nextInput
            nextInput++
        }
        val textInputStart = nextInput
        textRenders.forEach { render ->
            args += listOf("-loop", "1", "-framerate", fps.toString(), "-i", render.path)
        }
        // مداخل الترجمة (2.2) بعد النص: صندوق PNG لكل سطر،
        // يُركّب فوق الكل بنافذته الزمنية وحارته عند التداخل
        val subtitleInputStart = textInputStart + textRenders.size
        subtitleRenders.forEach { render ->
            args += listOf("-loop", "1", "-framerate", fps.toString(), "-i", render.path)
        }

        val filters = mutableListOf<String>()
        val outW = resolved.width
        val outH = resolved.height

        // --- فيديو: قص/سرعة/منحنى/عكس/تجميد كل مقطع وتوحيد الحجم ثم دمج ---
        project.clips.forEachIndexed { i, clip ->
            val lut = colorLutPaths.getOrNull(i)
            filters += "[$i:v]${clipVideoChain(clip, outW, outH, lut, fps, i.toString(), stabilizePaths.getOrNull(i), assetLutPaths.getOrNull(i))}[v$i]"
        }
        val hasOverlayVideo = overlayInputs.any {
            it.path.isNotEmpty() && OverlayMath.maxOpacity(it.item) > 0f
        }
        val baseLabel = if (textRenders.isEmpty() && !hasOverlayVideo &&
            subtitleRenders.isEmpty()
        ) {
            "vout"
        } else "vbase"
        // ذيل بعد نهاية المقاطع (نص/موسيقى أطول): جمّد آخر إطار حتى نهاية المشروع
        val tailMs = durationMs - project.mainDurationMs
        val concatLabel = if (tailMs > 0L) "vcat" else baseLabel
        val effTransitions = TransitionMath.effectiveDurations(project)
        val hasTransitions = effTransitions.any { it > 0L }
        if (hasTransitions) {
            filters += videoSegmentFilters(project, effTransitions, outW, outH, concatLabel, fps)
        } else if (project.clips.size == 1) {
            filters += "[v0]null[$concatLabel]"
        } else {
            val ins = project.clips.indices.joinToString("") { "[v$it]" }
            filters += "${ins}concat=n=${project.clips.size}:v=1:a=0[$concatLabel]"
        }
        if (tailMs > 0L) {
            filters += "[vcat]tpad=stop_mode=clone:stop_duration=${sec(tailMs)}[$baseLabel]"
        }
        var videoPrev = baseLabel
        if (hasOverlayVideo) {
            val overlayOut = if (textRenders.isEmpty() &&
                subtitleRenders.isEmpty()
            ) "vout" else "vov"
            filters += overlayFilters(
                overlayInputs, overlayInputIndex, outW, outH,
                videoPrev, overlayOut, fps
            )
            videoPrev = overlayOut
        }
        if (textRenders.isNotEmpty()) {
            val textOut = if (subtitleRenders.isEmpty()) "vout" else "vtxt"
            filters += textOverlayFilters(
                project, textRenders, videoPrev, textInputStart, fps, textOut
            )
            videoPrev = textOut
        }
        if (subtitleRenders.isNotEmpty()) {
            filters += subtitleOverlayFilters(
                project, subtitleRenders, videoPrev,
                subtitleInputStart, fps, outH
            )
        }

        // --- الصوت: رسم مشترك مع الصوت فقط (audioFilters) ---
        val overlayAudio = overlayInputs.mapIndexedNotNull { j, input ->
            val idx = overlayInputIndex[j] ?: return@mapIndexedNotNull null
            val item = input.item
            if (item.kind != "video" || !item.hasAudio ||
                item.muted || item.volume <= 0.001f
            ) null else Triple(idx, j, item)
        }
        filters += audioFilters(project, durationMs, overlayAudio)

        // جودة 2.0: CRF جاهز/يدوي أو معدل بت يدوي بسقف لحظي.
        // البديل mpeg4 يحتاج q:v أو معدل بت وإلا خرج بمعدل
        // افتراضي ضئيل (200kbps) جودة منهارة
        val encoderArgs = when {
            // MediaCodec لا يعرف CRF: معدل بت صريح دائماً،
            // ويُشتق من CRF عند غياب معدل يدوي (12→20M، 35→2M)
            videoEncoder == "h264_mediacodec" -> {
                val kbps = if (resolved.videoBitrateKbps > 0) {
                    resolved.videoBitrateKbps
                } else {
                    val t = (resolved.crf - 12).coerceIn(0, 23) / 23.0
                    (20000.0 * Math.pow(0.1, t)).toInt()
                        .coerceIn(2000, 20000)
                }
                listOf("-b:v", "${kbps}k")
            }
            videoEncoder == "libx264" && resolved.videoBitrateKbps > 0 ->
                listOf(
                    "-preset", "veryfast",
                    "-b:v", "${resolved.videoBitrateKbps}k",
                    "-maxrate", "${resolved.videoBitrateKbps * 3 / 2}k",
                    "-bufsize", "${resolved.videoBitrateKbps * 2}k"
                )
            videoEncoder == "libx264" ->
                listOf("-preset", "veryfast", "-crf", resolved.crf.toString())
            resolved.videoBitrateKbps > 0 ->
                listOf("-b:v", "${resolved.videoBitrateKbps}k")
            else -> listOf(
                "-q:v",
                (2 + (resolved.crf - 12) * 6 / 23).coerceIn(2, 8).toString()
            )
        }
        args += listOf(
            "-filter_complex", filters.joinToString(";"),
            "-map", "[vout]", "-map", "[aout]",
            "-t", sec(durationMs),
            "-c:v", videoEncoder
        ) + encoderArgs + listOf(
            "-pix_fmt", "yuv420p", "-r", fps.toString(),
            "-c:a", "aac", "-b:a", "${resolved.audioBitrateKbps}k",
            "-ar", "44100", "-ac", "2",
            "-movflags", "+faststart",
            outputPath
        )
        return args
    }


    /**
     * رسم الصوت كاملاً منتهياً بوسم [aout]: أصلي المقاطع (قص/سرعة/
     * عكس/انتقالات/ducking/ضوضاء) + موسيقى + صوت PiP، خلط بمحدّد
     * قمم 44.1kHz ستيريو. مشترك بين تصدير الفيديو والصوت فقط حتى
     * لا يختلف الصوت بينهما. [overlayAudio]: (رقم مدخل، رقم
     * كتلة التراكب، كتلة PiP مسموعة) فقط.
     */
    private fun audioFilters(
        project: StudioProject,
        durationMs: Long,
        overlayAudio: List<Triple<Int, Int, OverlayItem>>
    ): List<String> {
        val filters = mutableListOf<String>()
        val effTransitions = TransitionMath.effectiveDurations(project)
        val hasTransitions = effTransitions.any { it > 0L }
        // --- الصوت الأصلي: لكل مقطع سلسلته (قص/عكس/atempo/مستوى) أو صمت ---
        val origParts = mutableListOf<String>()
        project.clips.forEachIndexed { i, clip ->
            filters += clipAudioFilters(clip, i, "oa$i")
            origParts += "[oa$i]"
        }
        val origChain = StringBuilder()
        if (hasTransitions) {
            // قطع صوت بحدود الانتقالات نفسها: تلاشٍ متقاطع أو قطع
            // عند المنتصف، ومدة المجموع مدة المشروع الرئيسية
            filters += audioSegmentFilters(project, effTransitions, "oacat")
            origChain.append("[oacat]")
        } else if (project.clips.size == 1) {
            origChain.append("[oa0]")
        } else {
            filters += "${origParts.joinToString("")}concat=n=${project.clips.size}:v=0:a=1[oacat]"
            origChain.append("[oacat]")
        }
        // إطالة/قص الأصلي لطول المشروع ثم ضوضاء/مستوى/ducking
        val origFilters = mutableListOf(
            "apad", "atrim=duration=${sec(durationMs)}", "asetpts=PTS-STARTPTS"
        )
        if (project.denoiseOriginal && !project.originalMuted) {
            origFilters += "afftdn=nr=${project.denoiseOriginalStrength}:nf=-25"
        }
        val duck = duckExpression(project)
        val origGain = if (project.originalMuted) "0"
            else if (duck != null) "${f(project.originalVolume.toDouble())}*$duck"
            else f(project.originalVolume.toDouble())
        origFilters += "volume='$origGain':eval=frame"
        filters += "$origChain${origFilters.joinToString(",")}[orig]"

        // --- كتل الموسيقى ---
        val mixLabels = mutableListOf("[orig]")
        project.audioClips.forEachIndexed { j, clip ->
            val inputIndex = project.clips.size + j
            val chain = mutableListOf(
                "atrim=start=${sec(clip.trimStartMs)}:end=${sec(clip.trimStartMs + clip.durationMs)}",
                "asetpts=PTS-STARTPTS",
                "aresample=44100","aformat=sample_fmts=fltp:channel_layouts=stereo"
            )
            if (clip.denoise && !clip.muted) {
                chain += "afftdn=nr=${clip.denoiseStrength}:nf=-25"
            }
            val gainExpr = if (clip.muted) "0" else volumeExpression(clip)
            chain += "volume='$gainExpr':eval=frame"
            if (!clip.muted && clip.fadeInMs > 0L) {
                chain += "afade=t=in:st=0:d=${sec(minOf(clip.fadeInMs, clip.durationMs))}:curve=qsin"
            }
            if (!clip.muted && clip.fadeOutMs > 0L) {
                val fo = minOf(clip.fadeOutMs, clip.durationMs)
                chain += "afade=t=out:st=${sec(max(0L, clip.durationMs - fo))}:d=${sec(fo)}:curve=qsin"
            }
            if (clip.startMs > 0L) chain += "adelay=${clip.startMs}|${clip.startMs}"
            chain += "apad"
            chain += "atrim=duration=${sec(durationMs)}"
            chain += "asetpts=PTS-STARTPTS"
            filters += "[$inputIndex:a]${chain.joinToString(",")}[mus$j]"
            mixLabels += "[mus$j]"
        }

        // --- صوت فيديو PiP: قصّ مصدره ومستواه/كتمه وموضعه ---
        overlayAudio.forEach { (inputIndex, j, item) ->
            val chain = mutableListOf(
                "atrim=start=${sec(item.trimStartMs)}" +
                    ":end=${sec(item.trimStartMs + item.durationMs)}",
                "asetpts=PTS-STARTPTS",
                "aresample=44100",
                "aformat=sample_fmts=fltp:channel_layouts=stereo",
                "volume=${f(item.volume.toDouble())}"
            )
            if (item.startMs > 0L) {
                chain += "adelay=${item.startMs}|${item.startMs}"
            }
            chain += "apad"
            chain += "atrim=duration=${sec(durationMs)}"
            chain += "asetpts=PTS-STARTPTS"
            filters += "[$inputIndex:a]${chain.joinToString(",")}[ova$j]"
            mixLabels += "[ova$j]"
        }

        // --- الخلط النهائي ---
        if (mixLabels.size == 1) {
            filters += "[orig]alimiter=limit=0.95,aresample=44100[aout]"
        } else {
            filters += "${mixLabels.joinToString("")}amix=inputs=${mixLabels.size}:" +
                "duration=first:dropout_transition=0:normalize=0," +
                "alimiter=limit=0.95,aresample=44100[aout]"
        }

        return filters
    }

    /**
     * سلسلة فيديو مقطع واحد حتى إطار موحّد [outW]x[outH] بمعدل
     * [fps] (2.0: من إعدادات التصدير بسقف المصدر): صورة بمدة
     * عرض، تجميد إطار (قص لحظة + tpad clone)، أو قص ثم عكس ثم
     * setpts بتعبير السرعة/المنحنى من ClipMath ثم fps.
     * الإطار (2.1) داخل [frameFilters]: قصّ نسبي وتدوير وقلب
     * وتقويم وملاءمة وخلفية هوامش بنفس حساب [FrameMath] الذي
     * تخدمه المعاينة، واللون بعد التصغير لأبعاد العمل وقبل
     * وضع المحتوى في الإطار حتى لا تتلون الهوامش الصلبة.
     * العكس بعد التوحيد: reverse يخزّن إطارات الجزء كله في
     * الذاكرة، فعكس مقطع طويل ثقيل — حدّ مُعلن في الواجهة.
     * [labelSuffix] يميّز وسوم split الداخلية لخلفية التمويه/
     * التدرج بين المقاطع في الرسم الكامل.
     */
    fun clipVideoChain(
        clip: VideoClip, outW: Int, outH: Int, lutPath: String? = null,
        fps: Int = 30, labelSuffix: String = "x",
        stabilizePath: String? = null, assetLutPath: String? = null
    ): String {
        val frame = frameFilters(
            clip, outW, outH, lutPath, labelSuffix, assetLutPath)
        // تحسين 2.4: تثبيت+ضوضاء صورة على المصدر قبل الإطار،
        // وإضاءة+حدة بعد التصغير. فارغ بلا أثر فتبقى السلسلة
        // القديمة حرفياً لمسودات أقدم
        val pre = EnhanceMath.preFilters(clip, stabilizePath)
        val prePart = if (pre.isEmpty()) "" else "$pre,"
        val post = EnhanceMath.postFilters(clip)
        val postPart = if (post.isEmpty()) "" else "$post,"
        // حركة/مؤثر 2.3 بعد السرعة والقصّ الزمني: t في
        // تعبيراتها إزاحة داخل المقطع على الخط الزمني كما في
        // المعاينة. فارغة بلا أثر فتبقى السلسلة القديمة حرفياً
        val motion = motionFilters(clip, outW, outH, labelSuffix)
        val motionPart = if (motion.isEmpty()) "" else "$motion,"
        return when {
            clip.isImage ->
                "trim=duration=${sec(clip.durationMs)},setpts=PTS-STARTPTS," +
                    "${prePart}$frame,${postPart}fps=$fps,${motionPart}format=yuv420p"
            ClipMath.isFreeze(clip) -> {
                val frameSec = clip.trimStartMs / 1000.0
                // لحظة قصيرة حول الإطار ثم تجميد آخر إطار منها للمدة كلها
                "trim=start=${f(frameSec)}:end=${f(frameSec + 0.12)}," +
                    "setpts=PTS-STARTPTS,$frame,fps=$fps," +
                    "tpad=stop_mode=clone:stop_duration=${sec(clip.durationMs)}," +
                    "trim=duration=${sec(clip.durationMs)},setpts=PTS-STARTPTS," +
                    "${motionPart}format=yuv420p"
            }
            else -> {
                val segStart = clip.trimStartMs
                val segEnd = segStart + ClipMath.sourceLenMs(clip)
                val chain = mutableListOf(
                    "trim=start=${sec(segStart)}:end=${sec(segEnd)}",
                    "setpts=PTS-STARTPTS"
                )
                if (pre.isNotEmpty()) chain += pre
                chain += frame
                if (post.isNotEmpty()) chain += post
                if (clip.reversed) {
                    chain += "reverse"
                    chain += "setpts=PTS-STARTPTS"
                }
                chain += "setpts='(${ClipMath.setptsExpression(clip)})/TB'"
                chain += "fps=$fps"
                chain += "trim=duration=${sec(clip.durationMs)}"
                chain += "setpts=PTS-STARTPTS"
                if (motion.isNotEmpty()) chain += motion
                chain += "format=yuv420p"
                chain.joinToString(",")
            }
        }
    }

    /**
     * سلسلة حركة/مؤثر مقطع (2.3) على إطار مؤلَّف [outW]x[outH]
     * وزمن t داخل المقطع: مؤثر مرئي أولاً ثم وضع كاميرا/كي
     * فريم فوق خلفية صلبة. فارغة بلا أثر فعلي فلا كلفة ولا
     * تغيّر على مسودات أقدم. الوسوم الداخلية فريدة بالمقطع.
     */
    fun motionFilters(
        clip: VideoClip, outW: Int, outH: Int, labelSuffix: String = "x"
    ): String {
        if (!MotionMath.isActive(clip)) return ""
        val parts = mutableListOf<String>()
        val effect = effectFilters(clip, outW, outH, labelSuffix)
        if (effect.isNotEmpty()) parts += effect
        val pose = poseFilters(clip, outW, outH, labelSuffix)
        if (pose.isNotEmpty()) parts += pose
        return parts.joinToString(",")
    }

    /**
     * مؤثر مرئي واحد بقوته. الاهتزاز في الوضع لا هنا، والوميض
     * eq بتعبير MotionMath.flashAmount نفسه، والمرآة/الانقسام/
     * الظل تركيب نسخة بشفافية القوة، والموجة geq بإزاحة
     * الصيغة نفسها، والخطوط geq لمعان، والحبيبات noise
     * وضبابية الحركة tmix والتوهج gblur+screen تقريبات معلنة.
     */
    private fun effectFilters(
        clip: VideoClip, outW: Int, outH: Int, labelSuffix: String
    ): String {
        val m = clip.motion ?: return ""
        val s = m.effectStrength.let {
            if (it.isFinite()) it.coerceIn(0f, 1f) else 0f
        }
        if (s <= 0.001f) return ""
        val a = "moA$labelSuffix"
        val b = "moB$labelSuffix"
        return when (MotionMath.effectById(m.effect).id) {
            "shake" -> ""
            "flash" -> {
                // eq على لمعان محدود المجال يضخّم الإضافة
                // بنحو 255/219 في RGB المعروض: معامل 0.86
                // يجعل قمة الوميض مطابقة لمعاينة الشييدر
                // (قيس ببكسل: brightness=0.4 رفع رمادياً 117
                // لا 102 كما تضيف المعاينة)
                val amp = 0.8 * s * 0.86
                "eq=brightness='${f(amp)}*pow(max(0,sin(${f(4.0 * Math.PI)}*t)),8)':eval=frame"
            }
            "motion_blur" -> {
                // أوزان جانبية بقدر القوة: إطاران بوزن كامل عند
                // قوة 1% كانا ضبابية قوية فجأة بينما المعاينة
                // بالكاد تتحرك. خمسة إطارات بأوزان متدرجة
                // تصغر بسلاسة مع القوة (تقريب معلن أصلاً)
                val side = f(0.5 * s)
                val near = f(1.0 * s)
                "tmix=frames=5:weights='$side $near 1 $near $side'"
            }
            // انحراف noise المقاس ≈0.57×alls، وانحراف معاينة
            // الشييدر 25.8×القوة: alls=45×القوة يطابق القوة
            // فعلاً (كان 10+70×القوة: ضعف المعاينة عند النصف
            // وحبيبات واضحة عند قوة 1%)
            "grain" -> "noise=alls=${max(1, (45 * s).roundToInt())}:allf=t+u"
            "old_lines" -> {
                // خطوط مسح كل 3 صفوف + شريط ساطع ينزل ببطء:
                // صيغة شييدر المعاينة نفسها على اللمعان
                val dark = f(0.55 * s)
                val bandAmp = f(28.0 * s)
                val bandSigma = f(max(2.0, 0.03 * outH))
                "format=yuv444p,geq=lum='lum(X,Y)*(1-$dark*eq(mod(Y,3),0))" +
                    "+$bandAmp*exp(-pow((Y-mod(T*$outH*0.25,$outH))/$bandSigma,2))'" +
                    ":cb='cb(X,Y)':cr='cr(X,Y)',format=yuv420p"
            }
            "glow" -> {
                val sigma = (2.0 + s * 16.0 * outH / 720.0)
                    .coerceIn(2.0, 40.0)
                "split=2[$a][$b];" +
                    "[$b]gblur=sigma=${f(sigma)},format=rgba[moGlow$labelSuffix];" +
                    "[$a]format=rgba[moBase$labelSuffix];" +
                    "[moBase$labelSuffix][moGlow$labelSuffix]" +
                    "blend=all_mode=screen:all_opacity=${f(0.65 * s)}"
            }
            "ghost" -> {
                val shift = MotionMath.ghostShiftPx(clip, outW)
                val alpha = MotionMath.ghostAlpha(clip)
                "split=2[$a][$b];" +
                    "[$b]crop=w=${max(2, outW - shift)}:h=$outH:x=0:y=0," +
                    "format=rgba,pad=$outW:$outH:$shift:0:color=0x00000000," +
                    "colorchannelmixer=aa=${f(alpha.toDouble())}[moGhost$labelSuffix];" +
                    "[$a][moGhost$labelSuffix]overlay=0:0"
            }
            "mirror" -> {
                val half = max(2, outW / 2)
                "split=2[$a][$b];" +
                    "[$b]crop=w=$half:h=$outH:x=0:y=0,hflip,format=rgba," +
                    "pad=$outW:$outH:${outW - half}:0:color=0x00000000," +
                    "colorchannelmixer=aa=${f(s.toDouble())}[moMir$labelSuffix];" +
                    "[$a][moMir$labelSuffix]overlay=0:0"
            }
            "split" -> {
                val half = max(2, outW / 2)
                "split=2[$a][$b];" +
                    "[$b]scale=$half:$outH,split=2[moS1$labelSuffix][moS2$labelSuffix];" +
                    "[moS1$labelSuffix][moS2$labelSuffix]hstack," +
                    "crop=w=$outW:h=$outH:x=0:y=0,format=rgba," +
                    "colorchannelmixer=aa=${f(s.toDouble())}[moSplit$labelSuffix];" +
                    "[$a][moSplit$labelSuffix]overlay=0:0"
            }
            "wave" -> {
                val amp = MotionMath.waveAmpPx(clip, outH)
                val disp = "X+${f(amp)}*sin(Y/24+${f(2.0 * Math.PI)}*T)"
                "format=rgb24,geq=r='r($disp,Y)':g='g($disp,Y)':b='b($disp,Y)'," +
                    "format=yuv420p"
            }
            else -> ""
        }
    }

    /**
     * وضع كاميرا/كي فريم: ألفا (geq عند التغيّر، ثابتة غيره)
     * قبل التحجيم المتغير (درس 1.5: geq بعد scale eval قد
     * ينهار)، ثم scale eval=frame، ثم rotate بلوحة قطرية
     * مسقوفة، ثم overlay بمركز التعبير فوق خلفية صلبة.
     * حجم وسيط مسقوف 4096 لأكبر بعد: تكبير شديد على دقة
     * عالية يتشبع بدل ذاكرة عشرات آلاف البكسلات (مُعلن).
     */
    private fun poseFilters(
        clip: VideoClip, outW: Int, outH: Int, labelSuffix: String
    ): String {
        val m = clip.motion ?: return ""
        val hasPose = m.keyframes.isNotEmpty() ||
            (MotionMath.cameraById(m.camera).id != "none" &&
                m.cameraStrength > 0.001f) ||
            (MotionMath.effectById(m.effect).id == "shake" &&
                m.effectStrength > 0.001f)
        if (!hasPose) return ""
        if (MotionMath.poseIsConstant(clip) &&
            MotionMath.poseAt(clip, 0L).isIdentity
        ) return ""
        val frameEff = FrameMath.effective(clip, outW, outH)
        val bgColor = if (frameEff.bg == "blur" ||
            frameEff.bg == "gradient"
        ) {
            "0x000000"
        } else {
            FrameMath.hexColor(FrameMath.solidColor(frameEff))
        }
        val maxOpacity = MotionMath.maxOpacity(clip)
        if (maxOpacity <= 0.001f) {
            // غير مرئي كلياً: خلفية صلبة فقط بلا تركيب عبثي
            return "drawbox=x=0:y=0:w=iw:h=ih:color=$bgColor:t=fill"
        }
        // سقف وسيط 4096 لأكبر بعد فعلاً: الصيغة السابقة
        // (عرض 4096 وارتفاع متناسب) كانت على عمودي 1080×1920
        // وسيطاً 4096×7281 ولوحة دوران 4096 تقصّ معظم
        // المحتوى. الآن الضلع الطويل وحده يبلغ السقف
        val capScale = 4096.0 / max(outW, outH)
        fun evenCap(v: Double): Int =
            max(2, (v.toInt() / 2) * 2)
        val scaleCapW = evenCap(outW * capScale)
        val scaleCapH = evenCap(outH * capScale)
        // سلسلة المقدمة: ألفا أولاً على الحجم الثابت (درس
        // 1.5)، ثم حجم، ثم دوران عند وجوده فعلاً. الشفافية
        // المتغيرة geq على قناة ألفا وحدها (alphaextract ثم
        // alphamerge): geq rgba بأربعة تعبيرات كان 2.3× أبطأ
        // مقاساً على 1080×1920
        fun fgChain(geometry: List<String>): String {
            val head = mutableListOf("format=rgba")
            if (!MotionMath.opacityVaries(clip) &&
                maxOpacity < 0.999f
            ) {
                head += "colorchannelmixer=aa=" +
                    f(maxOpacity.toDouble())
            }
            val plain = (head + geometry).joinToString(",")
            if (!MotionMath.opacityVaries(clip)) return plain
            // geq زمنه T كبيرة، وlt/clip فيها t حرفية لا تُمس
            val expr = MotionMath.opacityExpression(clip)
                .replace(Regex("\\bt\\b"), "T")
            return "format=rgba,split=2[moRgb$labelSuffix]" +
                "[moAin$labelSuffix];" +
                "[moAin$labelSuffix]alphaextract," +
                "geq=lum='lum(X,Y)*($expr)'[moAlpha$labelSuffix];" +
                "[moRgb$labelSuffix][moAlpha$labelSuffix]alphamerge" +
                if (geometry.isEmpty()) "" else
                    "," + geometry.joinToString(",")
        }
        fun graph(fg: String, overlayX: String, overlayY: String) =
            "split=2[moFg$labelSuffix][moBg$labelSuffix];" +
                "[moBg$labelSuffix]drawbox=x=0:y=0:w=iw:h=ih:" +
                "color=$bgColor:t=fill,format=rgba[moBgF$labelSuffix];" +
                "[moFg$labelSuffix]$fg[moFgF$labelSuffix];" +
                "[moBgF$labelSuffix][moFgF$labelSuffix]" +
                "overlay=x='$overlayX':y='$overlayY'"
        if (MotionMath.geometryIsConstant(clip)) {
            // هندسة ثابتة ولو تغيّرت الشفافية وحدها: حجم
            // ودوران ثابتان بلا eval/لوحة قطرية كل إطار
            val pose = MotionMath.poseAt(clip, 0L)
            val geometry = mutableListOf<String>()
            val w = min(
                scaleCapW, even((outW * pose.scale).roundToInt())
            )
            val h = min(
                scaleCapH, even((outH * pose.scale).roundToInt())
            )
            if (w != outW || h != outH) {
                geometry += "scale=$w:$h:flags=bicubic"
            }
            if (abs(pose.rotationDeg) > 0.01f) {
                val diag = min(
                    4096,
                    kotlin.math.ceil(
                        kotlin.math.hypot(w.toDouble(), h.toDouble())
                    ).toInt()
                )
                geometry += "rotate=" +
                    f(Math.toRadians(pose.rotationDeg.toDouble())) +
                    ":ow=$diag:oh=$diag:c=none"
            }
            val x = (pose.xFrac * outW).roundToInt()
            val y = (pose.yFrac * outH).roundToInt()
            return graph(
                fgChain(geometry),
                "$x-overlay_w/2", "$y-overlay_h/2"
            )
        }
        val geometry = mutableListOf<String>()
        if (MotionMath.scaleIsConstant(clip)) {
            // حجم ثابت (انزلاق/اهتزاز): scale واحد ثابت بدل
            // eval=frame يعيد التحجيم كل إطار
            val scale = MotionMath.poseAt(clip, 0L).scale
            val w = min(
                scaleCapW, even((outW * scale).roundToInt())
            )
            val h = min(
                scaleCapH, even((outH * scale).roundToInt())
            )
            if (w != outW || h != outH) {
                geometry += "scale=$w:$h:flags=bicubic"
            }
        } else {
            val scaleExpr = MotionMath.scaleExpression(clip)
            geometry += "scale=w='max(2,min($scaleCapW," +
                "trunc($outW*($scaleExpr)/2)*2))'" +
                ":h='max(2,min($scaleCapH," +
                "trunc($outH*($scaleExpr)/2)*2))'" +
                ":eval=frame:flags=bicubic"
        }
        if (!MotionMath.rotationIsZero(clip)) {
            // الدوران: لوحة قطرية ثابتة بأقصى حجم مسقوفة
            // 4096، ومركزها مركز المحتوى فيبقى overlay
            // بالمركز. بلا دوران أصلاً (تقريب/انزلاق/اهتزاز)
            // كانت اللوحة القطرية تُرسم كل إطار عبثاً:
            // اهتزاز 1080×1920 كان rotate على 2350² بزاوية صفر
            val maxScale = MotionMath.maxScale(clip)
            val maxW = min(
                scaleCapW.toDouble(), outW * maxScale.toDouble()
            )
            val maxH = min(
                scaleCapH.toDouble(), outH * maxScale.toDouble()
            )
            val diag = min(
                4096,
                max(
                    2,
                    kotlin.math.ceil(
                        kotlin.math.hypot(maxW, maxH)
                    ).toInt()
                )
            )
            geometry += "rotate=a='" +
                MotionMath.rotationRadExpression(clip) +
                "':ow=$diag:oh=$diag:c=none"
        }
        val xExpr = MotionMath.xExpression(clip)
        val yExpr = MotionMath.yExpression(clip)
        return graph(
            fgChain(geometry),
            "($xExpr)*$outW-overlay_w/2",
            "($yExpr)*$outH-overlay_h/2"
        )
    }

    /**
     * جزء الإطار من سلسلة مقطع: من المصدر المقصوص زمنياً إلى
     * إطار [outW]x[outH] جاهز. الافتراضي القديم (احتواء أسود
     * بلا تحويل) يبقى حرفياً كما قبل 2.1: تصغير للملاءمة ثم
     * لون ثم تعبئة سوداء، فلا كلفة ولا تغيّر على مسودات أقدم.
     * خلفية التمويه/التدرج تحتاج فرعين (split بوسوم داخلية)
     * وتركيب overlay، وباقي الحالات سلسلة واحدة.
     */
    fun frameFilters(
        clip: VideoClip, outW: Int, outH: Int, lutPath: String?,
        labelSuffix: String = "x", assetLutPath: String? = null
    ): String {
        val eff = FrameMath.effective(clip, outW, outH)
        val color = clipColorChain(
            clip, outW, outH, lutPath, assetLutPath = assetLutPath)
        if (eff.isDefault) {
            val fit = "scale=$outW:$outH:force_original_aspect_ratio=decrease"
            val pad = "pad=$outW:$outH:(ow-iw)/2:(oh-ih)/2,setsar=1"
            val colorPart = if (color.isEmpty()) "" else "$color,"
            return "$fit,$colorPart$pad"
        }

        // تحويل المصدر: قصّ نسبي ثم تدوير ربعي ثم قلب
        val transform = mutableListOf<String>()
        if (eff.hasCrop) {
            val kw = 1f - eff.cropLeft - eff.cropRight
            val kh = 1f - eff.cropTop - eff.cropBottom
            transform += "crop=w='min(iw,max(2,iw*${f(kw.toDouble())}))'" +
                ":h='min(ih,max(2,ih*${f(kh.toDouble())}))'" +
                ":x='min(iw*${f(eff.cropLeft.toDouble())},iw-out_w)'" +
                ":y='min(ih*${f(eff.cropTop.toDouble())},ih-out_h)'"
        }
        when (eff.rotation90) {
            1 -> transform += "transpose=1" // 90 باتجاه عقارب الساعة
            2 -> {
                transform += "hflip"
                transform += "vflip"
            }
            3 -> transform += "transpose=2" // 270 باتجاه عقارب الساعة
        }
        if (eff.flipH) transform += "hflip"
        if (eff.flipV) transform += "vflip"
        val transformPart =
            if (transform.isEmpty()) "" else transform.joinToString(",") + ","

        // فرع خلفية حين تظهر الهوامش، أو حين يكشف التقويم
        // زوايا داخل مستطيل المحتوى (احتواء مطابق النسبة أو
        // تمدد): زوايا سوداء من rotate كانت تخالف المعاينة
        // التي تُظهر التمويه/التدرج فيها. التعبئة تملأ زواياها
        // بالتكبير التعويضي الكامل فلا فرع لها
        val hasStraighten = kotlin.math.abs(eff.straightenDeg) > 0.01f
        val needsBgBranch = eff.fit != "fill" &&
            (eff.bgVisible || hasStraighten) &&
            (eff.bg == "blur" || eff.bg == "gradient")

        // المحتوى: تحجيم لأبعاد العمل ثم لون ثم تقويم بتكبير تعويضي
        val content = mutableListOf<String>()
        content += "scale=${eff.workW}:${eff.workH}:flags=bicubic"
        if (color.isNotEmpty()) content += color
        if (hasStraighten) {
            val k = eff.straightenScale
            // سقف الوسيط 4096 بتصغير الأساس قبل التكبير لا
            // بتقليص التكبير نفسه: تقليصه كان يترك زوايا سوداء
            // على محتوى كبير (3840) خلاف المعاينة
            val baseScale = minOf(
                1.0, 4096.0 / (k * max(eff.workW, eff.workH))
            )
            val baseW = max(2, even((eff.workW * baseScale).toInt()))
            val baseH = max(2, even((eff.workH * baseScale).toInt()))
            val scaledW = max(2, even((baseW * k).toInt()))
            val scaledH = max(2, even((baseH * k).toInt()))
            if (baseW != eff.workW || baseH != eff.workH) {
                content += "scale=$baseW:$baseH:flags=bicubic"
            }
            content += "scale=$scaledW:$scaledH:flags=bicubic"
            // زوايا التقويم: شفافة فوق فرع الخلفية، وبلون
            // الخلفية الصلبة غيره، لا سوداء دائماً
            val fill = if (needsBgBranch) {
                content += "format=rgba"
                "none"
            } else {
                FrameMath.hexColor(FrameMath.solidColor(eff))
            }
            content += "rotate=${f(Math.toRadians(eff.straightenDeg.toDouble()))}" +
                ":ow=$baseW:oh=$baseH:c=$fill"
            if (baseW != eff.workW || baseH != eff.workH) {
                content += "scale=${eff.workW}:${eff.workH}:flags=bicubic"
            }
        }
        val contentChain = transformPart + content.joinToString(",")

        if (!needsBgBranch) {
            val place = when (eff.fit) {
                "fill" -> {
                    // قصّ المنتصف من أبعاد العمل ثم تكبير للإخراج
                    // إن صُغّرت أبعاد العمل بسقف النسبة المتطرفة.
                    // أبعاد قصّ فردية مسموحة وسيطاً: إلزامها
                    // زوجية كان يمدّ نسبة متطرفة بنحو 2%
                    val cropW = max(
                        2, (eff.workW.toDouble() * outW / eff.contentW)
                            .let { kotlin.math.round(it).toInt() }
                    )
                    val cropH = max(
                        2, (eff.workH.toDouble() * outH / eff.contentH)
                            .let { kotlin.math.round(it).toInt() }
                    )
                    val crop = "crop=w='min(iw,$cropW)':h='min(ih,$cropH)'" +
                        ":x='(iw-out_w)/2':y='(ih-out_h)/2'"
                    if (cropW == outW && cropH == outH) crop
                    else "$crop,scale=$outW:$outH:flags=bicubic"
                }
                "stretch" -> null // أبعاد العمل هي الإخراج نفسه
                else -> "pad=$outW:$outH:${eff.contentX}:${eff.contentY}" +
                    ":color=${FrameMath.hexColor(FrameMath.solidColor(eff))}"
            }
            return if (place == null) "$contentChain,setsar=1"
            else "$contentChain,$place,setsar=1"
        }

        // خلفية من فرع ثانٍ: تمويه من المقطع نفسه (مقصوصاً
        // لنسبة الإطار من المنتصف ومموّهاً ومغمّقاً قليلاً كما
        // في شييدر المعاينة) أو تدرج عمودي من اللون المختار
        // (geq على شريط صغير ثم تكبير ناعم، بلا اعتماد على
        // مصدر gradients الأحدث في FFmpeg الجهاز)
        val cLabel = "frC$labelSuffix"
        val bLabel = "frB$labelSuffix"
        if (eff.bg == "blur") {
            val colorOnly = clipColorChain(
                clip, outW, outH, lutPath, spatial = false,
                assetLutPath = assetLutPath
            )
            val smallW = max(2, even(outW / 8))
            val smallH = max(2, even(outH / 8))
            val radius = (minOf(smallW, smallH) / 6).coerceIn(2, 20)
            val parts = mutableListOf<String>()
            // قصّ لنسبة الإطار أولاً ثم تصغير: scale increase
            // من مصدر شديد النسبة (7680×384 داخل عمودي) كان
            // وسيطاً بعرض عشرات الآلاف ينهار ذاكرةً ووقتاً
            parts += "crop=w='min(iw,max(2,ih*$outW/$outH))'" +
                ":h='min(ih,max(2,iw*$outH/$outW))'" +
                ":x='(iw-out_w)/2':y='(ih-out_h)/2'"
            parts += "scale=$smallW:$smallH"
            // اللون بعد التصغير لا على دقة مصدر 8K كاملة
            if (colorOnly.isNotEmpty()) parts += colorOnly
            parts += "boxblur=luma_radius=$radius:luma_power=2" +
                ":chroma_radius=$radius:chroma_power=2"
            parts += "scale=$outW:$outH:flags=bilinear"
            parts += "colorchannelmixer=rr=0.85:gg=0.85:bb=0.85"
            // التحويل (قصّ/تدوير/قلب) مرة واحدة قبل split لا
            // في كل فرع: transpose على 8K كان يُدفع مرتين
            return "${transformPart}split=2[$cLabel][$bLabel];" +
                "[$cLabel]${content.joinToString(",")}[frContent$labelSuffix];" +
                "[$bLabel]${parts.joinToString(",")}[frBg$labelSuffix];" +
                "[frBg$labelSuffix][frContent$labelSuffix]" +
                "overlay=${eff.contentX}:${eff.contentY},setsar=1"
        }
        val (top, bottom) = FrameMath.gradientColors(eff.bgColor)
        fun ch(argb: Int, shift: Int) = (argb ushr shift) and 0xFF
        fun ramp(shift: Int): String {
            val a = ch(top, shift)
            val b = ch(bottom, shift)
            return "'$a+(${b - a})*Y/63'"
        }
        val bgChain = "scale=16:64,format=rgb24," +
            "geq=r=${ramp(16)}:g=${ramp(8)}:b=${ramp(0)}," +
            "scale=$outW:$outH:flags=bilinear,format=yuv420p"
        return "split=2[$cLabel][$bLabel];" +
            "[$cLabel]$contentChain[frContent$labelSuffix];" +
            "[$bLabel]$bgChain[frBg$labelSuffix];" +
            "[frBg$labelSuffix][frContent$labelSuffix]" +
            "overlay=${eff.contentX}:${eff.contentY},setsar=1"
    }

    /**
     * سلسلة لون مقطع واحد: lut3d بجدول مولّد من صيغة المعاينة نفسها
     * (أو تقريب eq/hue/colorbalance عند غياب الجدول) ثم تمويه/حدة
     * بأبعاد عمل الإطار (حيث يعمل المكاني فعلاً). [spatial]=false
     * لفرع خلفية التمويه: لون بلا حدة/تمويه إضافيين.
     * فارغة إن لا أثر فلا كلفة على المقاطع الطبيعية.
     */
    fun clipColorChain(
        clip: VideoClip, outW: Int, outH: Int, lutPath: String?,
        spatial: Boolean = true, assetLutPath: String? = null
    ): String {
        val eff = ColorMath.effective(clip.color)
        if (eff.isIdentity && assetLutPath.isNullOrEmpty()) return ""
        val parts = mutableListOf<String>()
        // LUT الأصلي أولاً كما في شييدر المعاينة (applyLut ثم grade)
        if (!assetLutPath.isNullOrEmpty()) {
            parts += "lut3d=file='${escapeFilterPath(assetLutPath)}'" +
                ":interp=tetrahedral"
        }
        if (!eff.isColorIdentity) {
            if (!lutPath.isNullOrEmpty()) {
                parts += "lut3d=file='${escapeFilterPath(lutPath)}'" +
                    ":interp=tetrahedral"
            } else {
                val approx = ColorMath.ffmpegApproxChain(eff)
                if (approx.isNotEmpty()) parts += approx
            }
        }
        if (spatial) {
            val frame = FrameMath.effective(clip, outW, outH)
            val spatialChain = ColorMath.spatialChain(
                eff, frame.workW, frame.workH
            )
            if (spatialChain.isNotEmpty()) parts += spatialChain
        }
        return parts.joinToString(",")
    }

    /** هروب مسار داخل قيمة فلتر مقتبسة (نقطتان/اقتباس/شرطة مائلة). */
    private fun escapeFilterPath(path: String): String =
        path.replace("\\", "/").replace("'", "'\\''").replace(":", "\\:")

    /**
     * فلاتر صوت مقطع واحد تنتهي بوسم [outLabel] ومدتها مدة المقطع على
     * الخط الزمني تماماً: صمت للصورة/التجميد/بلا صوت/المكتوم، وإلا قص
     * ثم areverse عند العكس ثم atempo (سلسلة عوامل 0.5..2 تحفظ النغمة
     * حتى 0.1x و5x؛ المنحنى قطع atempo بمتوسط كل قطعة ومدة مطابقة)
     * ثم مستوى المقطع. [applyVolume]=false لاستخراج الصوت الخام المعدّل
     * زمنياً فقط.
     */
    fun clipAudioFilters(
        clip: VideoClip, inputIndex: Int, outLabel: String,
        applyVolume: Boolean = true
    ): List<String> {
        val silent = clip.isImage || ClipMath.isFreeze(clip) || !clip.hasAudio ||
            (applyVolume && clip.muted)
        if (silent) {
            return listOf(
                "anullsrc=channel_layout=stereo:sample_rate=44100," +
                    "atrim=duration=${sec(clip.durationMs)},asetpts=PTS-STARTPTS[$outLabel]"
            )
        }
        val segStart = clip.trimStartMs
        val segEnd = segStart + ClipMath.sourceLenMs(clip)
        val base = mutableListOf(
            "atrim=start=${sec(segStart)}:end=${sec(segEnd)}",
            "asetpts=PTS-STARTPTS",
            "aresample=44100",
            "aformat=sample_fmts=fltp:channel_layouts=stereo"
        )
        if (clip.reversed) base += "areverse"
        val filters = mutableListOf<String>()
        val segments = ClipMath.audioSegments(clip)
        // تحسين صوت 2.4 (afftdn ثم تطبيع) بعد السرعة وقبل
        // مستوى المقطع؛ في استخراج الصوت الخام لا يُطبق
        val enhanceAudio = if (applyVolume) {
            EnhanceMath.audioFilters(clip)
        } else ""
        val enhancePart = if (enhanceAudio.isEmpty()) ""
            else ",$enhanceAudio"
        val volumeFilter = enhancePart +
            if (applyVolume && kotlin.math.abs(clip.volume - 1f) > 0.001f) {
                ",volume=${f(clip.volume.toDouble())}"
            } else ""
        // تثبيت المدة النهائية: atempo تقريب عينات قد يزحف أجزاء ملي
        val finish = ",apad,atrim=duration=${sec(clip.durationMs)},asetpts=PTS-STARTPTS"
        if (segments.size == 1) {
            val chain = base.toMutableList()
            ClipMath.atempoChain(segments[0].third).forEach { factor ->
                chain += "atempo=${tempoFactor(factor)}"
            }
            filters += "[$inputIndex:a]${chain.joinToString(",")}$volumeFilter$finish[$outLabel]"
        } else {
            filters += "[$inputIndex:a]${base.joinToString(",")}," +
                "asplit=${segments.size}" +
                segments.indices.joinToString("") { "[${outLabel}s$it]" }
            val partLabels = mutableListOf<String>()
            segments.forEachIndexed { s, (from, to, avgSpeed) ->
                val chain = mutableListOf(
                    "atrim=start=${sec(from)}:end=${sec(to)}",
                    "asetpts=PTS-STARTPTS"
                )
                ClipMath.atempoChain(avgSpeed).forEach { factor ->
                    chain += "atempo=${tempoFactor(factor)}"
                }
                filters += "[${outLabel}s$s]${chain.joinToString(",")}[${outLabel}p$s]"
                partLabels += "[${outLabel}p$s]"
            }
            filters += "${partLabels.joinToString("")}concat=n=${segments.size}:v=0:a=1" +
                "$volumeFilter$finish[$outLabel]"
        }
        return filters
    }


    /**
     * قطع فيديو بحدود الانتقالات تنتهي بوسم [outLabel]: وسط كل
     * مقطع وقطعة حدّ مركّبة بين كل مقطعين، بترتيب الخط الزمني.
     * مجموع المدد = مدة المشروع الرئيسية (نموذج التداخل).
     */
    private fun videoSegmentFilters(
        project: StudioProject,
        eff: LongArray,
        outW: Int,
        outH: Int,
        outLabel: String,
        fps: Int = 30
    ): List<String> {
        val filters = mutableListOf<String>()
        val segments = mutableListOf<String>()
        // وسوم رأس/ذيل كل مقطع لتركيب الحدود بعد توليد كل القطع
        val headLabels = arrayOfNulls<String>(project.clips.size)
        val tailLabels = arrayOfNulls<String>(project.clips.size)
        project.clips.forEachIndexed { i, clip ->
            val head = if (i > 0) eff[i - 1] else 0L
            val tail = if (i < eff.size) eff[i] else 0L
            val dur = clip.durationMs
            val midDur = dur - head - tail
            // (وسم، بداية، مدة) لكل قطعة مطلوبة من هذا المقطع
            val parts = mutableListOf<Triple<String, Long, Long>>()
            if (head > 0L) parts += Triple("vhead$i", 0L, head)
            if (midDur > 0L) parts += Triple("vmid$i", head, midDur)
            if (tail > 0L) parts += Triple("vtail$i", dur - tail, tail)
            if (parts.size == 1 && parts[0].second == 0L && parts[0].third == dur) {
                // مقطع كامل بلا قطع (لا يحدث مع انتقالات فعّالة إلا
                // نظرياً): الوسم الأصلي نفسه
                if (head > 0L) headLabels[i] = "v$i"
                if (tail > 0L) tailLabels[i] = "v$i"
                if (midDur > 0L) segments += "[v$i]"
            } else {
                val rawLabels = parts.indices.joinToString("") { "[vs${i}_$it]" }
                filters += "[v$i]split=${parts.size}$rawLabels"
                parts.forEachIndexed { k, (label, start, partDur) ->
                    filters += "[vs${i}_$k]trim=start=${sec(start)}" +
                        ":duration=${sec(partDur)},setpts=PTS-STARTPTS[$label]"
                }
                if (head > 0L) headLabels[i] = "vhead$i"
                if (tail > 0L) tailLabels[i] = "vtail$i"
                if (midDur > 0L) segments += "[vmid$i]"
            }
            if (tail > 0L) segments += "[vb$i]"
        }
        // تركيب قطع الحدود بعد وجود كل الرؤوس والذيول
        for (i in eff.indices) {
            val d = eff[i]
            if (d <= 0L) continue
            val left = tailLabels[i] ?: continue
            val right = headLabels[i + 1] ?: continue
            val type = TransitionMath.typeById(
                project.clips[i].transitionAfter?.type
            ).id
            val easing = TransitionMath.easingById(
                project.clips[i].transitionAfter?.easing
            ).id
            filters += transitionVideoFilters(
                type, d, outW, outH, left, right, "vb$i", i, fps,
                easing
            )
        }
        if (segments.size == 1) {
            filters += "${segments[0]}null[$outLabel]"
        } else {
            filters += "${segments.joinToString("")}" +
                "concat=n=${segments.size}:v=1:a=0[$outLabel]"
        }
        return filters
    }

    /**
     * تركيب قطعة حدّ واحدة: ذيل الصادرة [left] مع رأس الواردة
     * [right]، كلاهما بمدة الانتقال، بتعبيرات منحنى السرعة
     * نفسه في TransitionMath.poseAt (4.1: ناعم افتراضياً
     * حرفياً كما قبل). زمن t/T محلي داخل القطعة.
     */
    private fun transitionVideoFilters(
        type: String,
        durationMs: Long,
        outW: Int,
        outH: Int,
        left: String,
        right: String,
        outLabel: String,
        index: Int,
        fps: Int = 30,
        easing: String = "smooth"
    ): List<String> {
        val d = sec(durationMs)
        fun smooth(expr: String): String {
            val u = "min(max($expr,0),1)"
            return when (easing) {
                "linear" -> "($u)"
                "ease_in" -> "(pow($u,3))"
                "ease_out" -> "(1-pow(1-($u),3))"
                "back" -> "(1+2.70158*pow(($u)-1,3)" +
                    "+1.70158*pow(($u)-1,2))"
                "smoother" -> "(pow($u,3)*(($u)*(($u)*6-15)+10))"
                "expo_out" -> "((1-pow(2,-10*($u)))/0.9990234375)"
                "expo_in" -> "((pow(2,10*($u)-10)" +
                    "-0.0009765625)/0.9990234375)"
                "steps" -> "(if(gte($u,1),1,floor(($u)*4)/4))"
                "quad_inout" -> "(if(lt($u,0.5),2*pow($u,2)," +
                    "1-2*pow(1-($u),2)))"
                "elastic_out" -> "(if(gte($u,1),1,1+" +
                    "pow(2,-10*($u))*sin((($u)*10-0.75)" +
                    "*2.0943951)))"
                "sine_inout" -> "((1-cos(PI*($u)))/2)"
                // ارتداد كرة بنفس ثوابت TransitionMath حرفياً
                "bounce_out" -> "(if(gte($u,1),1," +
                    "if(lt($u,0.36363636)," +
                    "7.5625*pow($u,2),if(lt($u,0.72727273)," +
                    "7.5625*pow(($u)-0.54545455,2)+0.75," +
                    "if(lt($u,0.90909091)," +
                    "7.5625*pow(($u)-0.81818182,2)+0.9375," +
                    "7.5625*pow(($u)-0.95454545,2)+0.984375)))))"
                else -> "(3*pow($u,2)-2*pow($u,3))"
            }
        }
        // تقدم مُسهَّل بزمن t (overlay/scale/rotate) وبزمن T (geq)
        val p = smooth("t/$d")
        val pg = smooth("T/$d")
        fun alphaGeq(factor: String): String =
            "geq=r='r(X,Y)':g='g(X,Y)':b='b(X,Y)':a='alpha(X,Y)*($factor)'"
        val top = "vtop$index"
        val base = "vbase$index"
        val finish = "format=yuv420p,setsar=1"
        // انتقالات xfade (7.2): FFmpeg xfade الحقيقي. كل مدخل
        // يُجهَّز fps=30,scale=1280:720 مع الحفاظ على النسبة
        // والحشو (لا تشويه)،settb=AVTB,format=yuv420p ثم xfade
        // offset=0 داخل قطعة الحدّ (مدتها = مدة الانتقال) ثم
        // إعادة تحجيم لإطار المشروع إن اختلف عن 720p. اختُبر
        // التوقيت على 720p+1080p: مدة الناتج = مجموع المدتين
        // ناقص مدة الانتقال.
        TransitionMath.XFADE_NAMES[type]?.let { xf ->
            val prep = "fps=30,scale=1280:720" +
                ":force_original_aspect_ratio=decrease" +
                ",pad=1280:720:(ow-iw)/2:(oh-ih)/2" +
                ",settb=AVTB,format=yuv420p,setsar=1"
            val back = if (outW == 1280 && outH == 720) "" else
                ",scale=$outW:$outH:flags=bicubic"
            return listOf(
                "[$left]$prep[xfl$index]",
                "[$right]$prep[xfr$index]",
                "[xfl$index][xfr$index]xfade=transition=$xf" +
                    ":duration=$d:offset=0$back,$finish[$outLabel]"
            )
        }
        return when (type) {
            "fadeblack", "fadewhite", "fade_gray",
            "fade_amber", "fade_teal", "fade_crimson" -> {
                // نصف أول: الصادرة تخبو للأسود/الأبيض بتركيب geq
                // دقيق (eq يعبث باللمعان فقط ويترك الكروما)
                val q1 = smooth("2*T/$d")
                val shade = if (type == "fadeblack") {
                    "geq=r='r(X,Y)*(1-($q1))':g='g(X,Y)*(1-($q1))'" +
                        ":b='b(X,Y)*(1-($q1))':a='alpha(X,Y)'"
                } else if (type == "fade_amber") {
                    // كهرماني (255,176,64) كحجاب المعاينة حرفياً
                    "geq=r='r(X,Y)+(255-r(X,Y))*($q1)'" +
                        ":g='g(X,Y)+(176-g(X,Y))*($q1)'" +
                        ":b='b(X,Y)+(64-b(X,Y))*($q1)':a='alpha(X,Y)'"
                } else if (type == "fade_teal") {
                    // فيروزي (0,150,160) كحجاب المعاينة حرفياً
                    "geq=r='r(X,Y)+(0-r(X,Y))*($q1)'" +
                        ":g='g(X,Y)+(150-g(X,Y))*($q1)'" +
                        ":b='b(X,Y)+(160-b(X,Y))*($q1)':a='alpha(X,Y)'"
                } else if (type == "fade_crimson") {
                    // قرمزي (180,20,40) كحجاب المعاينة حرفياً
                    "geq=r='r(X,Y)+(180-r(X,Y))*($q1)'" +
                        ":g='g(X,Y)+(20-g(X,Y))*($q1)'" +
                        ":b='b(X,Y)+(40-b(X,Y))*($q1)':a='alpha(X,Y)'"
                } else if (type == "fade_gray") {
                    "geq=r='r(X,Y)+(128-r(X,Y))*($q1)'" +
                        ":g='g(X,Y)+(128-g(X,Y))*($q1)'" +
                        ":b='b(X,Y)+(128-b(X,Y))*($q1)':a='alpha(X,Y)'"
                } else {
                    "geq=r='r(X,Y)+(255-r(X,Y))*($q1)'" +
                        ":g='g(X,Y)+(255-g(X,Y))*($q1)'" +
                        ":b='b(X,Y)+(255-b(X,Y))*($q1)':a='alpha(X,Y)'"
                }
                // نصف ثانٍ: الواردة تظهر فوق الأسود/الأبيض الكامل
                val q2 = smooth("2*T/$d-1")
                listOf(
                    "[$left]format=rgba,$shade[$base]",
                    "[$right]format=rgba,${alphaGeq(q2)}[$top]",
                    "[$base][$top]overlay=0:0,$finish[$outLabel]"
                )
            }
            "slide_left", "slide_right", "slide_up", "slide_down" -> {
                val x = when (type) {
                    "slide_left" -> "$outW*(1-($p))"
                    "slide_right" -> "-$outW*(1-($p))"
                    else -> "0"
                }
                val y = when (type) {
                    "slide_up" -> "$outH*(1-($p))"
                    "slide_down" -> "-$outH*(1-($p))"
                    else -> "0"
                }
                listOf("[$left][$right]overlay=x='$x':y='$y',$finish[$outLabel]")
            }
            "push_left", "push_right", "push_up", "push_down" -> {
                // الطبقتان تتحركان معاً فوق قاعدة سوداء لا تظهر
                // إلا عند تقريب بكسل واحد عند الحافة
                val outX = when (type) {
                    "push_left" -> "-$outW*($p)"
                    "push_right" -> "$outW*($p)"
                    else -> "0"
                }
                val outY = when (type) {
                    "push_up" -> "-$outH*($p)"
                    "push_down" -> "$outH*($p)"
                    else -> "0"
                }
                val inX = when (type) {
                    "push_left" -> "$outW*(1-($p))"
                    "push_right" -> "-$outW*(1-($p))"
                    else -> "0"
                }
                val inY = when (type) {
                    "push_up" -> "$outH*(1-($p))"
                    "push_down" -> "-$outH*(1-($p))"
                    else -> "0"
                }
                listOf(
                    "color=c=black:s=${outW}x$outH:r=$fps:d=$d," +
                        "format=yuv420p,setsar=1[pushbase$index]",
                    "[pushbase$index][$left]overlay=x='$outX':y='$outY'[pushmid$index]",
                    "[pushmid$index][$right]overlay=x='$inX':y='$inY',$finish[$outLabel]"
                )
            }
            "zoom_in", "zoom_out" -> {
                val scaleExpr = if (type == "zoom_in") {
                    "0.6+0.4*($p)"
                } else {
                    "1.4-0.4*($p)"
                }
                // geq قبل scale حتماً (درس النص: geq بعد scale
                // eval=frame ينهار في FFmpeg)
                listOf(
                    "[$right]format=rgba,${alphaGeq(pg)}," +
                        "scale=w='max(2,iw*($scaleExpr))'" +
                        ":h='max(2,ih*($scaleExpr))':eval=frame:flags=bicubic[$top]",
                    "[$left][$top]overlay=x='(main_w-overlay_w)/2'" +
                        ":y='(main_h-overlay_h)/2',$finish[$outLabel]"
                )
            }
            "rotate" -> listOf(
                "[$right]format=rgba,${alphaGeq(pg)}," +
                    "rotate=a='(1-($p))*(-8)*PI/180'" +
                    ":ow=$outW:oh=$outH:c=none[$top]",
                "[$left][$top]overlay=0:0,$finish[$outLabel]"
            )
            "blur", "pixelate" -> {
                // تمويه/تكسير حقيقي بتصغير متدرج ثم تكبير
                // (boxblur لا يقبل نصف قطر متغيراً بالزمن):
                // الصادرة تتموّه/تتكسّر والواردة تنقشع مع
                // تلاشٍ متقاطع. مقياس الوضع (1.08/1.15)
                // يُطبق فعلاً فوق أسود — كان التصدير يخرج
                // بملء الإطار بينما المعاينة مكبّرة (4.7)
                val pixel = type == "pixelate"
                val downFlags = if (pixel) "neighbor" else "area"
                val upFlags = if (pixel) "neighbor" else "bilinear"
                val divisor = if (pixel) 11 else 7
                val zoom = if (pixel) "0.15" else "0.08"
                listOf(
                    "color=c=black:s=${outW}x$outH:r=$fps:d=$d," +
                        "format=yuv420p,setsar=1[pushbase$index]",
                    "[$left]format=rgba," +
                        "scale=w='max(2,iw/(1+$divisor*($p)))'" +
                        ":h='max(2,ih/(1+$divisor*($p)))'" +
                        ":eval=frame:flags=$downFlags," +
                        "scale=$outW:$outH:flags=$upFlags," +
                        "scale=w='max(2,iw*(1+$zoom*($p)))'" +
                        ":h='max(2,ih*(1+$zoom*($p)))'" +
                        ":eval=frame:flags=bicubic[$base]",
                    "[pushbase$index][$base]overlay" +
                        "=x='(main_w-overlay_w)/2'" +
                        ":y='(main_h-overlay_h)/2'[pushmid$index]",
                    "[$right]format=rgba,${alphaGeq(pg)}," +
                        "scale=w='max(2,iw/(1+$divisor*(1-($p))))'" +
                        ":h='max(2,ih/(1+$divisor*(1-($p))))'" +
                        ":eval=frame:flags=$downFlags," +
                        "scale=$outW:$outH:flags=$upFlags," +
                        "scale=w='max(2,iw*(1+$zoom*(1-($p))))'" +
                        ":h='max(2,ih*(1+$zoom*(1-($p))))'" +
                        ":eval=frame:flags=bicubic[$top]",
                    "[pushmid$index][$top]overlay" +
                        "=x='(main_w-overlay_w)/2'" +
                        ":y='(main_h-overlay_h)/2',$finish[$outLabel]"
                )
            }
            "wipe_left", "wipe_right", "wipe_up", "wipe_down",
            "circle", "curtain_h", "curtain_v", "box_open",
            "diamond", "ellipse", "circle_tl", "circle_br",
            "circle_tr", "circle_bl", "diag_wipe",
            "triangle", "hexagon", "diag_wipe_rev",
            "pentagon", "diag_curtain", "circle_bottom",
            "octagon", "circle_top", "diag_curtain_rev",
            "circle_left", "circle_right", "triangle_down" -> {
                // أقنعة geq بنفس هندسة قصّ/شكل المعاينة (3.5)
                val mask = when (type) {
                    "wipe_right" -> "if(lt(X,W*($pg)),1,0)"
                    "wipe_left" -> "if(gte(X,W*(1-($pg))),1,0)"
                    "wipe_down" -> "if(lt(Y,H*($pg)),1,0)"
                    "wipe_up" -> "if(gte(Y,H*(1-($pg))),1,0)"
                    "curtain_h" -> "if(lt(abs(Y-H/2),H*($pg)/2),1,0)"
                    "curtain_v" -> "if(lt(abs(X-W/2),W*($pg)/2),1,0)"
                    "box_open" -> "if(lt(abs(X-W/2),W*($pg)/2)*" +
                        "lt(abs(Y-H/2),H*($pg)/2),1,0)"
                    "diamond" -> "if(lt(abs(X-W/2)/(W/2)+" +
                        "abs(Y-H/2)/(H/2),2*($pg)),1,0)"
                    "ellipse" -> "if(lt(pow((X-W/2)/(W/2),2)+" +
                        "pow((Y-H/2)/(H/2),2),2*pow($pg,2)),1,0)"
                    "circle_tl" -> "if(lt(hypot(X,Y)," +
                        "($pg)*hypot(W,H)),1,0)"
                    "circle_br" -> "if(lt(hypot(X-W,Y-H)," +
                        "($pg)*hypot(W,H)),1,0)"
                    "circle_tr" -> "if(lt(hypot(X-W,Y)," +
                        "($pg)*hypot(W,H)),1,0)"
                    "circle_bl" -> "if(lt(hypot(X,Y-H)," +
                        "($pg)*hypot(W,H)),1,0)"
                    "diag_wipe" -> "if(lt(X/W+Y/H,2*($pg)),1,0)"
                    "diag_wipe_rev" ->
                        "if(lt((W-X)/W+Y/H,2*($pg)),1,0)"
                    // مثلث قاعدته الأسفل وقمته تصعد للوسط
                    // العلوي: |dx|/(W/2) + (H-Y)/H <= 2p
                    "triangle" -> "if(lte(abs(X-W/2)/(W/2)+" +
                        "(H-Y)/H,2*($pg)),1,0)"
                    // سداسي: أكبر إحداثيين مدوّرين <= 1.366p
                    // (5.3: الحدّ كان p فلا يغطي الزوايا عند
                    // النهاية فيقفز المشهد، ورؤوس المعاينة
                    // كانت بهندسة أخرى أصلاً)
                    "hexagon" -> "if(lte(max(abs(X-W/2)/(W/2)," +
                        "max(abs((X-W/2)/(W/2)+1.732*(Y-H/2)/(H/2))/2," +
                        "abs((X-W/2)/(W/2)-1.732*(Y-H/2)/(H/2))/2))," +
                        "1.366*($pg)),1,0)"
                    // خماسي قمته لأعلى: أكبر إسقاط على نواظمه
                    // الخمسة <= 1.3968p فيغطي الزوايا عند 1
                    "pentagon" -> {
                        val dx = "(X-W/2)/(W/2)"
                        val dy = "(Y-H/2)/(H/2)"
                        "if(lte(max(max(max($dx*0.5878-$dy*0.8090," +
                            "$dx*0.9511+$dy*0.3090)," +
                            "max($dy,-$dx*0.9511+$dy*0.3090))," +
                            "-$dx*0.5878-$dy*0.8090)," +
                            "1.3968*($pg)),1,0)"
                    }
                    // شريط قطري من الوسط يتسع للزوايا
                    "diag_curtain" ->
                        "if(lte(abs(X/W+Y/H-1),($pg)),1,0)"
                    // دائرة من منتصف الأسفل، نصف قطرها عند
                    // النهاية بعد أبعد زاوية علوية بالضبط
                    "circle_bottom" -> "if(lt(hypot(X-W/2,Y-H)," +
                        "($pg)*hypot(W/2,H)),1,0)"
                    // ثماني: أكبر إسقاط على نواظمه الأربعة
                    // <= 1.4142p فيغطي الزوايا عند النهاية
                    "octagon" -> {
                        val dx = "(X-W/2)/(W/2)"
                        val dy = "(Y-H/2)/(H/2)"
                        "if(lte(max(max(abs($dx),abs($dy))," +
                            "max(abs($dx+$dy),abs($dx-$dy))" +
                            "/1.4142),1.4142*($pg)),1,0)"
                    }
                    // دائرة من منتصف الأعلى كالسفلية معكوسة
                    "circle_top" -> "if(lt(hypot(X-W/2,Y)," +
                        "($pg)*hypot(W/2,H)),1,0)"
                    // شريط قطري معاكس |Y/H-X/W| <= p
                    "diag_curtain_rev" ->
                        "if(lte(abs(Y/H-X/W),($pg)),1,0)"
                    // دائرتا منتصف اليسار/اليمين: نصف القطر
                    // عند النهاية بعد أبعد زاوية مقابلة
                    "circle_left" -> "if(lt(hypot(X,Y-H/2)," +
                        "($pg)*hypot(W/2,H)),1,0)"
                    "circle_right" -> "if(lt(hypot(X-W,Y-H/2)," +
                        "($pg)*hypot(W/2,H)),1,0)"
                    // مثلث مقلوب قاعدته الأعلى وقمته تهبط
                    // للوسط السفلي: |dx| + Y/H <= 2p
                    "triangle_down" -> "if(lte(abs(X-W/2)/(W/2)+" +
                        "Y/H,2*($pg)),1,0)"
                    else -> "if(lt(hypot(X-W/2,Y-H/2)," +
                        "($pg)*hypot(W,H)/2),1,0)"
                }
                listOf(
                    "[$right]format=rgba,${alphaGeq(mask)}[$top]",
                    "[$left][$top]overlay=0:0,$finish[$outLabel]"
                )
            }
            "rise_fade", "drop_fade" -> {
                val sign = if (type == "rise_fade") "" else "-"
                listOf(
                    "[$right]format=rgba,${alphaGeq(pg)}[$top]",
                    "[$left][$top]overlay=x=0" +
                        ":y='$sign$outH*0.12*(1-($p))',$finish[$outLabel]"
                )
            }
            "slide_diag_tr", "slide_diag_tl",
            "slide_diag_br", "slide_diag_bl" -> {
                val sx = if (type.endsWith("_tr") ||
                    type.endsWith("_br")) "" else "-"
                val sy = if (type.endsWith("_br") ||
                    type.endsWith("_bl")) "" else "-"
                listOf(
                    "[$left][$right]overlay=x='$sx$outW*(1-($p))'" +
                        ":y='$sy$outH*(1-($p))',$finish[$outLabel]"
                )
            }
            "push_diag_ul", "push_diag_ur",
            "push_diag_dl", "push_diag_dr" -> {
                // اتجاه السفر: ul/ur/dl/dr — الصادرة معه والواردة عكسه
                val travelX = if (type.endsWith("ur") ||
                    type.endsWith("dr")) "" else "-"
                val travelY = if (type.endsWith("dl") ||
                    type.endsWith("dr")) "" else "-"
                val inX = if (travelX.isEmpty()) "-" else ""
                val inY = if (travelY.isEmpty()) "-" else ""
                listOf(
                    "color=c=black:s=${outW}x$outH:r=$fps:d=$d," +
                        "format=yuv420p,setsar=1[pushbase$index]",
                    "[pushbase$index][$left]overlay" +
                        "=x='$travelX$outW*($p)':y='$travelY$outH*($p)'" +
                        "[pushmid$index]",
                    "[pushmid$index][$right]overlay" +
                        "=x='$inX$outW*(1-($p))':y='$inY$outH*(1-($p))'" +
                        ",$finish[$outLabel]"
                )
            }
            "zoom_bottom", "zoom_top" -> {
                val sign = if (type == "zoom_bottom") "+" else "-"
                listOf(
                    "[$right]format=rgba,${alphaGeq(pg)}," +
                        "scale=w='max(2,iw*(0.6+0.4*($p)))'" +
                        ":h='max(2,ih*(0.6+0.4*($p)))'" +
                        ":eval=frame:flags=bicubic[$top]",
                    "[$left][$top]overlay=x='(main_w-overlay_w)/2'" +
                        ":y='(main_h-overlay_h)/2" +
                        "$sign$outH*0.25*(1-($p))',$finish[$outLabel]"
                )
            }
            "zoom_rotate_in", "zoom_rotate_out" -> {
                val scaleExpr = if (type == "zoom_rotate_in") {
                    "0.6+0.4*($p)"
                } else {
                    "1.4-0.4*($p)"
                }
                val angle = if (type == "zoom_rotate_in") {
                    "(1-($p))*(-12)*PI/180"
                } else {
                    "(1-($p))*(12)*PI/180"
                }
                listOf(
                    "[$right]format=rgba,${alphaGeq(pg)}," +
                        "scale=w='max(2,iw*($scaleExpr))'" +
                        ":h='max(2,ih*($scaleExpr))'" +
                        ":eval=frame:flags=bicubic," +
                        "rotate=a='$angle':ow=$outW:oh=$outH:c=none[$top]",
                    "[$left][$top]overlay=0:0,$finish[$outLabel]"
                )
            }
            "shrink_out", "expand_out" -> {
                // الصادرة فوق أسود (كما خلفية المعاينة) والواردة
                // تظهر فوقها — نفس ترتيب طبقات المعاينة
                val scaleExpr = if (type == "shrink_out") {
                    "1-0.4*($p)"
                } else {
                    "1+0.4*($p)"
                }
                listOf(
                    "color=c=black:s=${outW}x$outH:r=$fps:d=$d," +
                        "format=yuv420p,setsar=1[pushbase$index]",
                    "[$left]format=rgba,${alphaGeq("1-($pg)")}," +
                        "scale=w='max(2,iw*($scaleExpr))'" +
                        ":h='max(2,ih*($scaleExpr))'" +
                        ":eval=frame:flags=bicubic[$base]",
                    "[pushbase$index][$base]overlay" +
                        "=x='(main_w-overlay_w)/2'" +
                        ":y='(main_h-overlay_h)/2'[pushmid$index]",
                    "[$right]format=rgba,${alphaGeq(pg)}[$top]",
                    "[pushmid$index][$top]overlay=0:0,$finish[$outLabel]"
                )
            }
            "bounce_up", "bounce_side" -> {
                // 1-easeOutBack(p) بثوابت TransitionMath نفسها
                val off = "-(2.70158*pow(($p)-1,3)" +
                    "+1.70158*pow(($p)-1,2))"
                val x = if (type == "bounce_side") {
                    "$outW*($off)"
                } else "0"
                val y = if (type == "bounce_up") {
                    "$outH*($off)"
                } else "0"
                listOf(
                    "[$left][$right]overlay=x='$x':y='$y'," +
                        "$finish[$outLabel]"
                )
            }
            "sway" -> listOf(
                "[$right]format=rgba,${alphaGeq(pg)}," +
                    "scale=w='max(2,iw*(1.06-0.06*($p)))'" +
                    ":h='max(2,ih*(1.06-0.06*($p)))'" +
                    ":eval=frame:flags=bicubic," +
                    "rotate=a='6*(1-($p))*sin(2*PI*t/$d)*PI/180'" +
                    ":ow=$outW:oh=$outH:c=none[$top]",
                "[$left][$top]overlay=0:0,$finish[$outLabel]"
            )
            "shake_in" -> listOf(
                "[$right]format=rgba,${alphaGeq(pg)}," +
                    "scale=w='max(2,iw*(1.04-0.04*($p)))'" +
                    ":h='max(2,ih*(1.04-0.04*($p)))'" +
                    ":eval=frame:flags=bicubic[$top]",
                "[$left][$top]overlay" +
                    "=x='(main_w-overlay_w)/2+" +
                    "$outW*0.03*(1-($p))*sin(4*PI*t/$d)'" +
                    ":y='(main_h-overlay_h)/2',$finish[$outLabel]"
            )
            "slide_zoom" -> listOf(
                "[$right]format=rgba," +
                    "scale=w='max(2,iw*(1.18-0.18*($p)))'" +
                    ":h='max(2,ih*(1.18-0.18*($p)))'" +
                    ":eval=frame:flags=bicubic[$top]",
                "[$left][$top]overlay" +
                    "=x='(main_w-overlay_w)/2+$outW*(1-($p))'" +
                    ":y='(main_h-overlay_h)/2',$finish[$outLabel]"
            )
            "pulse_zoom" -> listOf(
                "[$right]format=rgba,${alphaGeq(pg)}," +
                    "scale=w='max(2,iw*(0.75+0.25*($p)" +
                    "+0.10*sin(($p)*PI)))'" +
                    ":h='max(2,ih*(0.75+0.25*($p)" +
                    "+0.10*sin(($p)*PI)))'" +
                    ":eval=frame:flags=bicubic[$top]",
                "[$left][$top]overlay=x='(main_w-overlay_w)/2'" +
                    ":y='(main_h-overlay_h)/2',$finish[$outLabel]"
            )
            "dolly_through" -> listOf(
                // الصادرة تكبر فوق أسود (خلفية المعاينة) والواردة
                // تظهر فوقها أصغر ثم تستقر — ترتيب طبقات المعاينة
                "color=c=black:s=${outW}x$outH:r=$fps:d=$d," +
                    "format=yuv420p,setsar=1[pushbase$index]",
                "[$left]format=rgba," +
                    "scale=w='max(2,iw*(1+0.5*($p)))'" +
                    ":h='max(2,ih*(1+0.5*($p)))'" +
                    ":eval=frame:flags=bicubic[$base]",
                "[pushbase$index][$base]overlay" +
                    "=x='(main_w-overlay_w)/2'" +
                    ":y='(main_h-overlay_h)/2'[pushmid$index]",
                "[$right]format=rgba,${alphaGeq(pg)}," +
                    "scale=w='max(2,iw*(0.85+0.15*($p)))'" +
                    ":h='max(2,ih*(0.85+0.15*($p)))'" +
                    ":eval=frame:flags=bicubic[$top]",
                "[pushmid$index][$top]overlay" +
                    "=x='(main_w-overlay_w)/2'" +
                    ":y='(main_h-overlay_h)/2',$finish[$outLabel]"
            )
            "spin_in" -> listOf(
                "[$right]format=rgba,${alphaGeq(pg)}," +
                    "scale=w='max(2,iw*(0.5+0.5*($p)))'" +
                    ":h='max(2,ih*(0.5+0.5*($p)))'" +
                    ":eval=frame:flags=bicubic," +
                    "rotate=a='(1-($p))*(-180)*PI/180'" +
                    ":ow=$outW:oh=$outH:c=none[$top]",
                "[$left][$top]overlay=0:0,$finish[$outLabel]"
            )
            "zoom_corner_br" -> listOf(
                "[$right]format=rgba,${alphaGeq(pg)}," +
                    "scale=w='max(2,iw*(0.4+0.6*($p)))'" +
                    ":h='max(2,ih*(0.4+0.6*($p)))'" +
                    ":eval=frame:flags=bicubic[$top]",
                "[$left][$top]overlay=x='(main_w-overlay_w)/2" +
                    "+$outW*0.3*(1-($p))'" +
                    ":y='(main_h-overlay_h)/2" +
                    "+$outH*0.3*(1-($p))',$finish[$outLabel]"
            )
            "squeeze_h", "squeeze_v" -> {
                val wExpr = if (type == "squeeze_h") {
                    "max(2,iw*(0.1+0.9*($p)))"
                } else "iw"
                val hExpr = if (type == "squeeze_v") {
                    "max(2,ih*(0.1+0.9*($p)))"
                } else "ih"
                listOf(
                    "[$right]format=rgba,${alphaGeq(pg)}," +
                        "scale=w='$wExpr':h='$hExpr'" +
                        ":eval=frame:flags=bicubic[$top]",
                    "[$left][$top]overlay" +
                        "=x='(main_w-overlay_w)/2'" +
                        ":y='(main_h-overlay_h)/2'," +
                        "$finish[$outLabel]"
                )
            }
            "bounce_down", "bounce_left" -> {
                // -(1-easeOutBack(p)) بثوابت TransitionMath نفسها
                val off = "(2.70158*pow(($p)-1,3)" +
                    "+1.70158*pow(($p)-1,2))"
                val x = if (type == "bounce_left") {
                    "$outW*($off)"
                } else "0"
                val y = if (type == "bounce_down") {
                    "$outH*($off)"
                } else "0"
                listOf(
                    "[$left][$right]overlay=x='$x':y='$y'," +
                        "$finish[$outLabel]"
                )
            }
            "arc_in" -> listOf(
                "[$right]format=rgba,${alphaGeq(pg)}," +
                    "scale=w='max(2,iw*(0.8+0.2*($p)))'" +
                    ":h='max(2,ih*(0.8+0.2*($p)))'" +
                    ":eval=frame:flags=bicubic[$top]",
                "[$left][$top]overlay=x='(main_w-overlay_w)/2" +
                    "+$outW*0.35*(1-($p))'" +
                    ":y='(main_h-overlay_h)/2" +
                    "-$outH*0.25*sin(($p)*PI)',$finish[$outLabel]"
            )
            "push_shrink" -> listOf(
                "color=c=black:s=${outW}x$outH:r=$fps:d=$d," +
                    "format=yuv420p,setsar=1[pushbase$index]",
                "[$left]format=rgba," +
                    "scale=w='max(2,iw*(1-0.2*($p)))'" +
                    ":h='max(2,ih*(1-0.2*($p)))'" +
                    ":eval=frame:flags=bicubic[$base]",
                "[pushbase$index][$base]overlay" +
                    "=x='(main_w-overlay_w)/2-$outW*($p)'" +
                    ":y='(main_h-overlay_h)/2'[pushmid$index]",
                "[$right]format=rgba," +
                    "scale=w='max(2,iw*(0.9+0.1*($p)))'" +
                    ":h='max(2,ih*(0.9+0.1*($p)))'" +
                    ":eval=frame:flags=bicubic[$top]",
                "[pushmid$index][$top]overlay" +
                    "=x='(main_w-overlay_w)/2+$outW*(1-($p))'" +
                    ":y='(main_h-overlay_h)/2',$finish[$outLabel]"
            )
            "zoom_corner_tl" -> listOf(
                "[$right]format=rgba,${alphaGeq(pg)}," +
                    "scale=w='max(2,iw*(0.4+0.6*($p)))'" +
                    ":h='max(2,ih*(0.4+0.6*($p)))'" +
                    ":eval=frame:flags=bicubic[$top]",
                "[$left][$top]overlay=x='(main_w-overlay_w)/2" +
                    "-$outW*0.3*(1-($p))'" +
                    ":y='(main_h-overlay_h)/2" +
                    "-$outH*0.3*(1-($p))',$finish[$outLabel]"
            )
            "spin_out" -> listOf(
                "color=c=black:s=${outW}x$outH:r=$fps:d=$d," +
                    "format=yuv420p,setsar=1[pushbase$index]",
                // ترتيب طبقات المعاينة: الصادرة تحت،
                // والواردة تظهر فوقها
                "[$left]format=rgba,${alphaGeq("1-($pg)")}," +
                    "scale=w='max(2,iw*(1-0.5*($p)))'" +
                    ":h='max(2,ih*(1-0.5*($p)))'" +
                    ":eval=frame:flags=bicubic," +
                    "rotate=a='180*($p)*PI/180'" +
                    ":ow=$outW:oh=$outH:c=none[$base]",
                "[pushbase$index][$base]overlay=0:0[pushmid$index]",
                "[$right]format=rgba,${alphaGeq(pg)}[$top]",
                "[pushmid$index][$top]overlay=0:0,$finish[$outLabel]"
            )
            "elastic_zoom" -> {
                // 0.6+0.4*easeOutBack(p) بثوابت الوضع نفسها
                val back = "(1+2.70158*pow(($p)-1,3)" +
                    "+1.70158*pow(($p)-1,2))"
                listOf(
                    "[$right]format=rgba,${alphaGeq(pg)}," +
                        "scale=w='max(2,iw*(0.6+0.4*$back))'" +
                        ":h='max(2,ih*(0.6+0.4*$back))'" +
                        ":eval=frame:flags=bicubic[$top]",
                    "[$left][$top]overlay" +
                        "=x='(main_w-overlay_w)/2'" +
                        ":y='(main_h-overlay_h)/2',$finish[$outLabel]"
                )
            }
            "flip_h", "flip_v" -> {
                // انكماش لمحور الوسط وتبديل الطبقة عند
                // المنتصف، بنفس شرط الوضع (p<0.5)
                val squeeze = "abs(1-2*($p))"
                val wExpr = if (type == "flip_h") {
                    "max(2,iw*$squeeze)"
                } else "iw"
                val hExpr = if (type == "flip_v") {
                    "max(2,ih*$squeeze)"
                } else "ih"
                listOf(
                    "color=c=black:s=${outW}x$outH:r=$fps:d=$d," +
                        "format=yuv420p,setsar=1[pushbase$index]",
                    "[$left]format=rgba," +
                        alphaGeq("if(lt($pg,0.5),1,0)") + "," +
                        "scale=w='$wExpr':h='$hExpr'" +
                        ":eval=frame:flags=bicubic[$base]",
                    "[pushbase$index][$base]overlay" +
                        "=x='(main_w-overlay_w)/2'" +
                        ":y='(main_h-overlay_h)/2'[pushmid$index]",
                    "[$right]format=rgba," +
                        alphaGeq("if(lt($pg,0.5),0,1)") + "," +
                        "scale=w='$wExpr':h='$hExpr'" +
                        ":eval=frame:flags=bicubic[$top]",
                    "[pushmid$index][$top]overlay" +
                        "=x='(main_w-overlay_w)/2'" +
                        ":y='(main_h-overlay_h)/2',$finish[$outLabel]"
                )
            }
            "roll_in" -> listOf(
                "[$right]format=rgba," +
                    "rotate=a='-360*(1-($p))*PI/180'" +
                    ":ow=$outW:oh=$outH:c=none[$top]",
                "[$left][$top]overlay=x='$outW*(1-($p))':y=0," +
                    "$finish[$outLabel]"
            )
            "spiral_in" -> listOf(
                "[$right]format=rgba,${alphaGeq(pg)}," +
                    "scale=w='max(2,iw*(0.5+0.5*($p)))'" +
                    ":h='max(2,ih*(0.5+0.5*($p)))'" +
                    ":eval=frame:flags=bicubic," +
                    "rotate=a='-90*(1-($p))*PI/180'" +
                    ":ow=$outW:oh=$outH:c=none[$top]",
                "[$left][$top]overlay" +
                    "=x='$outW*0.35*(1-($p))*sin(2*PI*t/$d)'" +
                    ":y='-$outH*0.35*(1-($p))*cos(2*PI*t/$d)'," +
                    "$finish[$outLabel]"
            )
            "rise_diag_fade" -> listOf(
                "[$right]format=rgba,${alphaGeq(pg)}[$top]",
                "[$left][$top]overlay" +
                    "=x='$outW*0.12*(1-($p))'" +
                    ":y='$outH*0.12*(1-($p))',$finish[$outLabel]"
            )
            "slide_fade_left" -> listOf(
                "[$right]format=rgba,${alphaGeq(pg)}[$top]",
                "[$left][$top]overlay=x='$outW*(1-($p))':y=0," +
                    "$finish[$outLabel]"
            )
            "slide_shrink_in" -> listOf(
                "[$right]format=rgba," +
                    "scale=w='max(2,iw*(0.7+0.3*($p)))'" +
                    ":h='max(2,ih*(0.7+0.3*($p)))'" +
                    ":eval=frame:flags=bicubic[$top]",
                "[$left][$top]overlay" +
                    "=x='(main_w-overlay_w)/2+$outW*(1-($p))'" +
                    ":y='(main_h-overlay_h)/2',$finish[$outLabel]"
            )
            "push_up_shrink" -> listOf(
                "color=c=black:s=${outW}x$outH:r=$fps:d=$d," +
                    "format=yuv420p,setsar=1[pushbase$index]",
                "[$left]format=rgba," +
                    "scale=w='max(2,iw*(1-0.2*($p)))'" +
                    ":h='max(2,ih*(1-0.2*($p)))'" +
                    ":eval=frame:flags=bicubic[$base]",
                "[pushbase$index][$base]overlay" +
                    "=x='(main_w-overlay_w)/2'" +
                    ":y='(main_h-overlay_h)/2-$outH*($p)'" +
                    "[pushmid$index]",
                "[$right]format=rgba," +
                    "scale=w='max(2,iw*(0.9+0.1*($p)))'" +
                    ":h='max(2,ih*(0.9+0.1*($p)))'" +
                    ":eval=frame:flags=bicubic[$top]",
                "[pushmid$index][$top]overlay" +
                    "=x='(main_w-overlay_w)/2'" +
                    ":y='(main_h-overlay_h)/2+$outH*(1-($p))'" +
                    ",$finish[$outLabel]"
            )
            "zoom_corner_tr", "zoom_corner_bl" -> {
                val sx = if (type == "zoom_corner_tr") "+" else "-"
                val sy = if (type == "zoom_corner_tr") "-" else "+"
                listOf(
                    "[$right]format=rgba,${alphaGeq(pg)}," +
                        "scale=w='max(2,iw*(0.4+0.6*($p)))'" +
                        ":h='max(2,ih*(0.4+0.6*($p)))'" +
                        ":eval=frame:flags=bicubic[$top]",
                    "[$left][$top]overlay=x='(main_w-overlay_w)/2" +
                        "$sx$outW*0.3*(1-($p))'" +
                        ":y='(main_h-overlay_h)/2" +
                        "$sy$outH*0.3*(1-($p))',$finish[$outLabel]"
                )
            }
            "zoom_left", "zoom_right" -> {
                val sx = if (type == "zoom_left") "-" else "+"
                listOf(
                    "[$right]format=rgba,${alphaGeq(pg)}," +
                        "scale=w='max(2,iw*(0.6+0.4*($p)))'" +
                        ":h='max(2,ih*(0.6+0.4*($p)))'" +
                        ":eval=frame:flags=bicubic[$top]",
                    "[$left][$top]overlay=x='(main_w-overlay_w)/2" +
                        "$sx$outW*0.25*(1-($p))'" +
                        ":y='(main_h-overlay_h)/2',$finish[$outLabel]"
                )
            }
            "roll_left" -> listOf(
                "[$right]format=rgba," +
                    "rotate=a='360*(1-($p))*PI/180'" +
                    ":ow=$outW:oh=$outH:c=none[$top]",
                "[$left][$top]overlay=x='-$outW*(1-($p))':y=0," +
                    "$finish[$outLabel]"
            )
            "shake_v" -> listOf(
                "[$right]format=rgba,${alphaGeq(pg)}," +
                    "scale=w='max(2,iw*(1.04-0.04*($p)))'" +
                    ":h='max(2,ih*(1.04-0.04*($p)))'" +
                    ":eval=frame:flags=bicubic[$top]",
                "[$left][$top]overlay" +
                    "=x='(main_w-overlay_w)/2'" +
                    ":y='(main_h-overlay_h)/2+" +
                    "$outH*0.03*(1-($p))*sin(4*PI*t/$d)'," +
                    "$finish[$outLabel]"
            )
            "zigzag_in" -> listOf(
                "[$right]format=rgba,${alphaGeq(pg)}," +
                    "scale=w='max(2,iw*(0.9+0.1*($p)))'" +
                    ":h='max(2,ih*(0.9+0.1*($p)))'" +
                    ":eval=frame:flags=bicubic[$top]",
                "[$left][$top]overlay" +
                    "=x='(main_w-overlay_w)/2" +
                    "+$outW*0.35*(1-($p))'" +
                    ":y='(main_h-overlay_h)/2+" +
                    "$outH*0.10*(1-($p))*sin(4*PI*t/$d)'," +
                    "$finish[$outLabel]"
            )
            "drift_fade" -> listOf(
                "[$right]format=rgba,${alphaGeq(pg)}," +
                    "scale=w='max(2,iw*(1.05-0.05*($p)))'" +
                    ":h='max(2,ih*(1.05-0.05*($p)))'" +
                    ":eval=frame:flags=bicubic[$top]",
                "[$left][$top]overlay" +
                    "=x='(main_w-overlay_w)/2" +
                    "+$outW*0.12*(1-($p))'" +
                    ":y='(main_h-overlay_h)/2',$finish[$outLabel]"
            )
            "cross_drift" -> listOf(
                "color=c=black:s=${outW}x$outH:r=$fps:d=$d," +
                    "format=yuv420p,setsar=1[pushbase$index]",
                "[$left]format=rgba,${alphaGeq("1-($pg)")}," +
                    "scale=w='max(2,iw*(1+0.2*($p)))'" +
                    ":h='max(2,ih*(1+0.2*($p)))'" +
                    ":eval=frame:flags=bicubic[$base]",
                "[pushbase$index][$base]overlay" +
                    "=x='(main_w-overlay_w)/2'" +
                    ":y='(main_h-overlay_h)/2-$outH*0.1*($p)'" +
                    "[pushmid$index]",
                "[$right]format=rgba,${alphaGeq(pg)}," +
                    "scale=w='max(2,iw*(0.9+0.1*($p)))'" +
                    ":h='max(2,ih*(0.9+0.1*($p)))'" +
                    ":eval=frame:flags=bicubic[$top]",
                "[pushmid$index][$top]overlay" +
                    "=x='(main_w-overlay_w)/2'" +
                    ":y='(main_h-overlay_h)/2" +
                    "+$outH*0.1*(1-($p))',$finish[$outLabel]"
            )
            "slide_fade_up" -> listOf(
                "[$right]format=rgba,${alphaGeq(pg)}[$top]",
                "[$left][$top]overlay=x=0" +
                    ":y='$outH*(1-($p))',$finish[$outLabel]"
            )
            "push_right_shrink", "push_down_shrink" -> {
                // إكمال دفعات التصغير الأربع الاتجاهات
                val horiz = type == "push_right_shrink"
                val outOff = if (horiz) {
                    "x='(main_w-overlay_w)/2+$outW*($p)'" +
                        ":y='(main_h-overlay_h)/2'"
                } else {
                    "x='(main_w-overlay_w)/2'" +
                        ":y='(main_h-overlay_h)/2+$outH*($p)'"
                }
                val inOff = if (horiz) {
                    "x='(main_w-overlay_w)/2-$outW*(1-($p))'" +
                        ":y='(main_h-overlay_h)/2'"
                } else {
                    "x='(main_w-overlay_w)/2'" +
                        ":y='(main_h-overlay_h)/2" +
                        "-$outH*(1-($p))'"
                }
                listOf(
                    "color=c=black:s=${outW}x$outH:r=$fps:d=$d," +
                        "format=yuv420p,setsar=1[pushbase$index]",
                    "[$left]format=rgba," +
                        "scale=w='max(2,iw*(1-0.2*($p)))'" +
                        ":h='max(2,ih*(1-0.2*($p)))'" +
                        ":eval=frame:flags=bicubic[$base]",
                    "[pushbase$index][$base]overlay=$outOff" +
                        "[pushmid$index]",
                    "[$right]format=rgba," +
                        "scale=w='max(2,iw*(0.9+0.1*($p)))'" +
                        ":h='max(2,ih*(0.9+0.1*($p)))'" +
                        ":eval=frame:flags=bicubic[$top]",
                    "[pushmid$index][$top]overlay=$inOff" +
                        ",$finish[$outLabel]"
                )
            }
            "zoom_tilt" -> listOf(
                "[$right]format=rgba,${alphaGeq(pg)}," +
                    "scale=w='max(2,iw*(0.55+0.45*($p)))'" +
                    ":h='max(2,ih*(0.55+0.45*($p)))'" +
                    ":eval=frame:flags=bicubic," +
                    "rotate=a='18*(1-($p))*PI/180'" +
                    ":ow=$outW:oh=$outH:c=none[$top]",
                "[$left][$top]overlay" +
                    "=x='-$outW*0.15*(1-($p))':y=0," +
                    "$finish[$outLabel]"
            )
            "shrink_spin_out" -> listOf(
                "color=c=black:s=${outW}x$outH:r=$fps:d=$d," +
                    "format=yuv420p,setsar=1[pushbase$index]",
                "[$left]format=rgba,${alphaGeq("1-($pg)")}," +
                    "scale=w='max(2,iw*(1-0.55*($p)))'" +
                    ":h='max(2,ih*(1-0.55*($p)))'" +
                    ":eval=frame:flags=bicubic," +
                    "rotate=a='-120*($p)*PI/180'" +
                    ":ow=$outW:oh=$outH:c=none[$base]",
                "[pushbase$index][$base]overlay=0:0" +
                    "[pushmid$index]",
                "[$right]format=rgba,${alphaGeq(pg)}," +
                    "scale=w='max(2,iw*(0.92+0.08*($p)))'" +
                    ":h='max(2,ih*(0.92+0.08*($p)))'" +
                    ":eval=frame:flags=bicubic[$top]",
                "[pushmid$index][$top]overlay" +
                    "=x='(main_w-overlay_w)/2'" +
                    ":y='(main_h-overlay_h)/2',$finish[$outLabel]"
            )
            "stretch_in" -> listOf(
                "[$right]format=rgba,${alphaGeq(pg)}," +
                    "scale=w='max(2,iw*(1.35-0.35*($p)))'" +
                    ":h='max(2,ih*(0.65+0.35*($p)))'" +
                    ":eval=frame:flags=bicubic[$top]",
                "[$left][$top]overlay" +
                    "=x='(main_w-overlay_w)/2'" +
                    ":y='(main_h-overlay_h)/2',$finish[$outLabel]"
            )
            "pendulum_in" -> listOf(
                "[$right]format=rgba,${alphaGeq(pg)}," +
                    "scale=w='max(2,iw*(0.85+0.15*($p)))'" +
                    ":h='max(2,ih*(0.85+0.15*($p)))'" +
                    ":eval=frame:flags=bicubic," +
                    "rotate=a='22*(1-($p))*sin(2*PI*t/$d)" +
                    "*PI/180':ow=$outW:oh=$outH:c=none[$top]",
                "[$left][$top]overlay" +
                    "=x='$outW*0.2*(1-($p))':y=0," +
                    "$finish[$outLabel]"
            )
            "orbit_in" -> listOf(
                "[$right]format=rgba,${alphaGeq(pg)}," +
                    "scale=w='max(2,iw*(0.55+0.45*($p)))'" +
                    ":h='max(2,ih*(0.55+0.45*($p)))'" +
                    ":eval=frame:flags=bicubic[$top]",
                "[$left][$top]overlay" +
                    "=x='(main_w-overlay_w)/2+" +
                    "$outW*0.4*(1-($p))*sin(2*PI*t/$d)'" +
                    ":y='(main_h-overlay_h)/2-" +
                    "$outH*0.3*(1-($p))*cos(2*PI*t/$d)'," +
                    "$finish[$outLabel]"
            )
            "wave_in" -> listOf(
                "[$right]format=rgba,${alphaGeq(pg)}," +
                    "scale=w='max(2,iw*(1.1-0.1*($p)))'" +
                    ":h='max(2,ih*(1.1-0.1*($p)))'" +
                    ":eval=frame:flags=bicubic[$top]",
                "[$left][$top]overlay" +
                    "=x='(main_w-overlay_w)/2" +
                    "-$outW*0.3*(1-($p))'" +
                    ":y='(main_h-overlay_h)/2+" +
                    "$outH*0.18*(1-($p))*sin(4*PI*t/$d)'," +
                    "$finish[$outLabel]"
            )
            "tilt_settle_fade" -> listOf(
                "[$right]format=rgba,${alphaGeq(pg)}," +
                    "scale=w='max(2,iw*(0.94+0.06*($p)))'" +
                    ":h='max(2,ih*(0.94+0.06*($p)))'" +
                    ":eval=frame:flags=bicubic," +
                    "rotate=a='6*(1-($p))*PI/180'" +
                    ":ow=$outW:oh=$outH:c=none[$top]",
                "[$left][$top]overlay" +
                    "=x='$outW*0.08*(1-($p))':y=0," +
                    "$finish[$outLabel]"
            )
            "cross_zoom" -> listOf(
                "color=c=black:s=${outW}x$outH:r=$fps:d=$d," +
                    "format=yuv420p,setsar=1[pushbase$index]",
                "[$left]format=rgba,${alphaGeq("1-($pg)")}," +
                    "scale=w='max(2,iw*(1+0.3*($p)))'" +
                    ":h='max(2,ih*(1+0.3*($p)))'" +
                    ":eval=frame:flags=bicubic[$base]",
                "[pushbase$index][$base]overlay" +
                    "=x='(main_w-overlay_w)/2'" +
                    ":y='(main_h-overlay_h)/2'[pushmid$index]",
                "[$right]format=rgba,${alphaGeq(pg)}," +
                    "scale=w='max(2,iw*(0.8+0.2*($p)))'" +
                    ":h='max(2,ih*(0.8+0.2*($p)))'" +
                    ":eval=frame:flags=bicubic[$top]",
                "[pushmid$index][$top]overlay" +
                    "=x='(main_w-overlay_w)/2'" +
                    ":y='(main_h-overlay_h)/2',$finish[$outLabel]"
            )
            "slide_fade_right", "slide_fade_down" -> {
                val horiz = type == "slide_fade_right"
                val off = if (horiz) {
                    "x='-$outW*(1-($p))':y=0"
                } else {
                    "x=0:y='-$outH*(1-($p))'"
                }
                listOf(
                    "[$right]format=rgba,${alphaGeq(pg)}[$top]",
                    "[$left][$top]overlay=$off,$finish[$outLabel]"
                )
            }
            "slide_tilt_in" -> listOf(
                "[$right]format=rgba," +
                    "scale=w='max(2,iw*(0.95+0.05*($p)))'" +
                    ":h='max(2,ih*(0.95+0.05*($p)))'" +
                    ":eval=frame:flags=bicubic," +
                    "rotate=a='-8*(1-($p))*PI/180'" +
                    ":ow=$outW:oh=$outH:c=none[$top]",
                "[$left][$top]overlay=x='$outW*(1-($p))':y=0," +
                    "$finish[$outLabel]"
            )
            "twist_squeeze_in" -> listOf(
                "[$right]format=rgba,${alphaGeq(pg)}," +
                    "scale=w='max(2,iw*(0.2+0.8*($p)))'" +
                    ":h='max(2,ih*(1.3-0.3*($p)))'" +
                    ":eval=frame:flags=bicubic," +
                    "rotate=a='14*(1-($p))*PI/180'" +
                    ":ow=$outW:oh=$outH:c=none[$top]",
                "[$left][$top]overlay=0:0,$finish[$outLabel]"
            )
            "expand_spin_out" -> listOf(
                "color=c=black:s=${outW}x$outH:r=$fps:d=$d," +
                    "format=yuv420p,setsar=1[pushbase$index]",
                "[$left]format=rgba,${alphaGeq("1-($pg)")}," +
                    "scale=w='max(2,iw*(1+0.55*($p)))'" +
                    ":h='max(2,ih*(1+0.55*($p)))'" +
                    ":eval=frame:flags=bicubic," +
                    "rotate=a='120*($p)*PI/180'" +
                    ":ow=$outW:oh=$outH:c=none[$base]",
                "[pushbase$index][$base]overlay=0:0" +
                    "[pushmid$index]",
                "[$right]format=rgba,${alphaGeq(pg)}," +
                    "scale=w='max(2,iw*(0.92+0.08*($p)))'" +
                    ":h='max(2,ih*(0.92+0.08*($p)))'" +
                    ":eval=frame:flags=bicubic[$top]",
                "[pushmid$index][$top]overlay" +
                    "=x='(main_w-overlay_w)/2'" +
                    ":y='(main_h-overlay_h)/2',$finish[$outLabel]"
            )
            "counter_rotate" -> listOf(
                "color=c=black:s=${outW}x$outH:r=$fps:d=$d," +
                    "format=yuv420p,setsar=1[pushbase$index]",
                "[$left]format=rgba,${alphaGeq("1-($pg)")}," +
                    "scale=w='max(2,iw*(1-0.15*($p)))'" +
                    ":h='max(2,ih*(1-0.15*($p)))'" +
                    ":eval=frame:flags=bicubic," +
                    "rotate=a='10*($p)*PI/180'" +
                    ":ow=$outW:oh=$outH:c=none[$base]",
                "[pushbase$index][$base]overlay=0:0" +
                    "[pushmid$index]",
                "[$right]format=rgba,${alphaGeq(pg)}," +
                    "scale=w='max(2,iw*(0.9+0.1*($p)))'" +
                    ":h='max(2,ih*(0.9+0.1*($p)))'" +
                    ":eval=frame:flags=bicubic," +
                    "rotate=a='-10*(1-($p))*PI/180'" +
                    ":ow=$outW:oh=$outH:c=none[$top]",
                "[pushmid$index][$top]overlay=0:0," +
                    "$finish[$outLabel]"
            )
            "wave_down_in" -> listOf(
                "[$right]format=rgba,${alphaGeq(pg)}," +
                    "scale=w='max(2,iw*(1.1-0.1*($p)))'" +
                    ":h='max(2,ih*(1.1-0.1*($p)))'" +
                    ":eval=frame:flags=bicubic[$top]",
                "[$left][$top]overlay" +
                    "=x='(main_w-overlay_w)/2+" +
                    "$outW*0.18*(1-($p))*sin(4*PI*t/$d)'" +
                    ":y='(main_h-overlay_h)/2" +
                    "-$outH*0.3*(1-($p))',$finish[$outLabel]"
            )
            "zigzag_down" -> listOf(
                "[$right]format=rgba,${alphaGeq(pg)}," +
                    "scale=w='max(2,iw*(0.9+0.1*($p)))'" +
                    ":h='max(2,ih*(0.9+0.1*($p)))'" +
                    ":eval=frame:flags=bicubic[$top]",
                "[$left][$top]overlay" +
                    "=x='(main_w-overlay_w)/2+" +
                    "$outW*0.10*(1-($p))*sin(4*PI*t/$d)'" +
                    ":y='(main_h-overlay_h)/2" +
                    "-$outH*0.35*(1-($p))',$finish[$outLabel]"
            )
            "shake_circle" -> listOf(
                "[$right]format=rgba,${alphaGeq(pg)}," +
                    "scale=w='max(2,iw*(1.04-0.04*($p)))'" +
                    ":h='max(2,ih*(1.04-0.04*($p)))'" +
                    ":eval=frame:flags=bicubic[$top]",
                "[$left][$top]overlay" +
                    "=x='(main_w-overlay_w)/2+" +
                    "$outW*0.025*(1-($p))*sin(4*PI*t/$d)'" +
                    ":y='(main_h-overlay_h)/2+" +
                    "$outH*0.025*(1-($p))*cos(4*PI*t/$d)'," +
                    "$finish[$outLabel]"
            )
            else -> listOf( // fade
                "[$right]format=rgba,${alphaGeq(pg)}[$top]",
                "[$left][$top]overlay=0:0,$finish[$outLabel]"
            )
        }
    }

    /**
     * قطع صوت أصلي بحدود الانتقالات تنتهي بوسم [outLabel]:
     * وسط كل مقطع وقطعة حدّ (تلاشٍ متقاطع afade qsin للذيل
     * والرأس مخلوطين، أو قطع حاد عند منتصف النافذة).
     * الصامت/الصورة/التجميد قطع صمت تشارك كغيرها فلا ينكسر
     * التلاشي، والموسيقى وducking فوق المجموع كما قبل.
     */
    private fun audioSegmentFilters(
        project: StudioProject,
        eff: LongArray,
        outLabel: String
    ): List<String> {
        val filters = mutableListOf<String>()
        val segments = mutableListOf<String>()
        val headLabels = arrayOfNulls<String>(project.clips.size)
        val tailLabels = arrayOfNulls<String>(project.clips.size)
        project.clips.forEachIndexed { i, clip ->
            val head = if (i > 0) eff[i - 1] else 0L
            val tail = if (i < eff.size) eff[i] else 0L
            val dur = clip.durationMs
            val midDur = dur - head - tail
            val parts = mutableListOf<Triple<String, Long, Long>>()
            if (head > 0L) parts += Triple("ahead$i", 0L, head)
            if (midDur > 0L) parts += Triple("amid$i", head, midDur)
            if (tail > 0L) parts += Triple("atail$i", dur - tail, tail)
            if (parts.size == 1 && parts[0].second == 0L && parts[0].third == dur) {
                if (head > 0L) headLabels[i] = "oa$i"
                if (tail > 0L) tailLabels[i] = "oa$i"
                if (midDur > 0L) segments += "[oa$i]"
            } else {
                val rawLabels = parts.indices.joinToString("") { "[as${i}_$it]" }
                filters += "[oa$i]asplit=${parts.size}$rawLabels"
                parts.forEachIndexed { k, (label, start, partDur) ->
                    filters += "[as${i}_$k]atrim=start=${sec(start)}" +
                        ":duration=${sec(partDur)},asetpts=PTS-STARTPTS[$label]"
                }
                if (head > 0L) headLabels[i] = "ahead$i"
                if (tail > 0L) tailLabels[i] = "atail$i"
                if (midDur > 0L) segments += "[amid$i]"
            }
            if (tail > 0L) segments += "[ab$i]"
        }
        for (i in eff.indices) {
            val d = eff[i]
            if (d <= 0L) continue
            val left = tailLabels[i] ?: continue
            val right = headLabels[i + 1] ?: continue
            val crossfade = project.clips[i].transitionAfter
                ?.audioCrossfade ?: true
            if (crossfade) {
                filters += "[$left]afade=t=out:st=0:d=${sec(d)}:curve=qsin[atailf$i]"
                filters += "[$right]afade=t=in:st=0:d=${sec(d)}:curve=qsin[aheadf$i]"
                filters += "[atailf$i][aheadf$i]amix=inputs=2:duration=first" +
                    ":dropout_transition=0:normalize=0[ab$i]"
            } else {
                val half = d / 2
                filters += "[$left]atrim=duration=${sec(half)}," +
                    "asetpts=PTS-STARTPTS[atailh$i]"
                filters += "[$right]atrim=start=${sec(half)}" +
                    ":duration=${sec(d - half)},asetpts=PTS-STARTPTS[aheadh$i]"
                filters += "[atailh$i][aheadh$i]concat=n=2:v=0:a=1[ab$i]"
            }
        }
        if (segments.size == 1) {
            filters += "${segments[0]}anull[$outLabel]"
        } else {
            filters += "${segments.joinToString("")}" +
                "concat=n=${segments.size}:v=0:a=1[$outLabel]"
        }
        return filters
    }

    /**
     * فلاتر تركيب النصوص فوق [vbase] بالتسلسل حتى [vout].
     * كل صورة تُقصّ على نافذة كتلتها (trim+setpts) حتى لا تعمل الفلاتر
     * الثقيلة خارج زمن النص، وتعبيراتها بنفس صيغ TextMath.poseAt.
     */
    private fun textOverlayFilters(
        project: StudioProject,
        textRenders: List<RenderedText>,
        startLabel: String = "vbase",
        inputStart: Int = project.clips.size + project.audioClips.size,
        fps: Int = 30,
        finalLabel: String = "vout"
    ): List<String> {
        val filters = mutableListOf<String>()
        var prev = startLabel
        textRenders.forEachIndexed { j, render ->
            val item = render.item
            val inputIndex = inputStart + j
            val startSec = item.startMs / 1000.0
            // الصورة المكررة تبدأ من صفر: قصّ طول النافذة فقط ثم أزح PTS.
            // قصّ start..end كان يجعل FFmpeg يفكّ ويرمي كل إطارات ما قبل
            // بداية النص (نص عند الدقيقة العاشرة = 18000 إطار PNG مهدور)
            val chain = mutableListOf(
                "format=rgba",
                "fps=$fps",
                "trim=duration=${sec(item.durationMs)}",
                "setpts=PTS-STARTPTS+${f(startSec)}/TB"
            )
            val scaleVarying = TextMath.isVarying(item, TextMath.Channel.SCALE)
            val constantScale = TextMath.constantValue(item, TextMath.Channel.SCALE)
            val needsScale = scaleVarying ||
                kotlin.math.abs(constantScale / render.supersample - 1f) > 0.01f
            // geq قبل scale حتماً: تجربة عينة أثبتت أن geq بعد scale
            // eval=frame (أبعاد تتغير كل إطار) ينهار في FFmpeg
            // (corrupted double-linked list). كلفته مقصوصة على نافذة الكتلة
            // وحجم صورتها، والنص غير المرئي كلياً يُستبعد قبلاً في ExportEngine
            if (!render.bakedOpacity) {
                // شفافية متغيرة: geq على قناة ألفا؛ N إطار محلي بعد القص
                val opacityExpr = TextMath.channelExpression(
                    item, TextMath.Channel.OPACITY, "(N/$fps+${f(startSec)})"
                )
                chain += "geq=r='r(X,Y)':g='g(X,Y)':b='b(X,Y)':a='alpha(X,Y)*$opacityExpr'"
            }
            if (needsScale) {
                val scaleExpr = TextMath.channelExpression(item, TextMath.Channel.SCALE)
                val factor = "($scaleExpr)/${f(render.supersample.toDouble())}"
                chain += "scale=w='max(2,iw*$factor)':h='max(2,ih*$factor)'" +
                    ":eval=frame:flags=bicubic"
            }
            if (!render.bakedRotation) {
                val rotExpr = TextMath.channelExpression(item, TextMath.Channel.ROTATION)
                val maxFactor = TextMath.maxScale(item) / render.supersample
                val (rotLo, rotHi) = TextMath.rotationRange(item)
                val (ow, oh) = TextMath.rotatedOutputSize(
                    render.pngWidth, render.pngHeight, maxFactor, rotLo, rotHi
                )
                chain += "rotate=a='($rotExpr)*PI/180':ow=$ow:oh=$oh:c=none"
            }
            filters += "[$inputIndex:v]${chain.joinToString(",")}[txt$j]"
            val xExpr = TextMath.channelExpression(item, TextMath.Channel.X)
            val yExpr = TextMath.channelExpression(item, TextMath.Channel.Y)
            val outLabel = if (j == textRenders.lastIndex) finalLabel else "vt$j"
            filters += "[$prev][txt$j]overlay=" +
                "x='($xExpr)*main_w-overlay_w/2':y='($yExpr)*main_h-overlay_h/2':" +
                "enable='gte(t,${sec(item.startMs)})*lt(t,${sec(item.endMs)})'[$outLabel]"
            prev = outLabel
        }
        return filters
    }

    /**
     * فلاتر تركيب الترجمة (2.2) فوق كل شيء حتى [vout]: كل
     * سطر صندوق PNG مرسوم بأندرويد بنفس رسم المعاينة،
     * متمركز أفقياً، وعمودياً بـ[SubtitleMath.boxTop] نفسه
     * (موضع/حارة تداخل)، ومفعّل بنافذته الزمنية فقط. الصورة
     * تُقصّ على نافذة السطر ثم تُزاح PTS كالنص تماماً.
     */
    private fun subtitleOverlayFilters(
        project: StudioProject,
        subtitleRenders: List<RenderedSubtitle>,
        startLabel: String,
        inputStart: Int,
        fps: Int,
        outH: Int
    ): List<String> {
        val style = project.subtitleStyle ?: SubtitleStyle()
        val filters = mutableListOf<String>()
        var prev = startLabel
        subtitleRenders.forEachIndexed { j, render ->
            val cue = render.cue
            val inputIndex = inputStart + j
            val effectiveEnd = if (render.effectiveEndMs > 0L) {
                render.effectiveEndMs
            } else cue.endMs
            val chain = listOf(
                "format=rgba",
                "fps=$fps",
                "trim=duration=${sec(effectiveEnd - cue.startMs)}",
                "setpts=PTS-STARTPTS+${sec(cue.startMs)}/TB"
            )
            filters += "[$inputIndex:v]${chain.joinToString(",")}[sub$j]"
            val boxH = (render.pngHeight - render.marginPx * 2)
                .coerceAtLeast(1).toFloat()
            val top = SubtitleMath.boxTop(
                style.position, outH.toFloat(), boxH, render.lane,
                render.offsetPx
            )
            val y = (top - render.marginPx).toInt()
            val outLabel = if (j == subtitleRenders.lastIndex) {
                "vout"
            } else "vsub$j"
            filters += "[$prev][sub$j]overlay=" +
                "x='(main_w-overlay_w)/2':y=$y:" +
                "enable='gte(t,${sec(cue.startMs)})*lt(t,${sec(effectiveEnd)})'" +
                "[$outLabel]"
            prev = outLabel
        }
        return filters
    }

    /**
     * فلاتر تركيب التراكب فوق [startLabel] بالتسلسل (ترتيب
     * القائمة = ترتيب الطبقات) حتى [outLabel]. كل كتلة تُقصّ
     * على نافذتها الزمنية حتى لا تعمل الفلاتر الثقيلة خارجها،
     * وتعبيرات وضعها من OverlayMath نفسها في المعاينة.
     * ترتيب السلسلة: قصّ مصدر/زمن ← قصّ التراكب (crop) ←
     * تحجيم (ثابت مبكراً، أو تصغير مسبق بسقف ثم eval=frame
     * بعد geq حتماً: geq بعد scale متغير الأبعاد ينهار في
     * FFmpeg — درس النص 1.5) ← كروما colorkey ← قناع/شفافية
     * geq على الألفا ← دوران rotate ← تركيب overlay أو مزج.
     */
    private fun overlayFilters(
        overlayInputs: List<OverlayInput>,
        overlayInputIndex: Array<Int?>,
        outW: Int,
        outH: Int,
        startLabel: String,
        outLabel: String,
        fps: Int = 30
    ): List<String> {
        val filters = mutableListOf<String>()
        var prev = startLabel
        val visible = overlayInputs.indices.filter { j ->
            overlayInputs[j].path.isNotEmpty() &&
                OverlayMath.maxOpacity(overlayInputs[j].item) > 0f
        }
        visible.forEachIndexed { order, j ->
            val input = overlayInputs[j]
            val item = input.item
            val inputIndex = overlayInputIndex[j] ?: return@forEachIndexed
            val startSec = item.startMs / 1000.0
            val chain = mutableListOf<String>()
            when (item.kind) {
                "video", "gif" -> {
                    // قصّ طول النافذة من موضع المصدر ثم إزاحة PTS:
                    // trim ببداية بعيدة كان يفكّ ويرمي إطارات ما قبلها
                    chain += "trim=start=${sec(item.trimStartMs)}" +
                        ":duration=${sec(item.durationMs)}"
                    chain += "setpts=PTS-STARTPTS+${f(startSec)}/TB"
                    chain += "fps=$fps"
                }
                else -> {
                    chain += "fps=$fps"
                    chain += "trim=duration=${sec(item.durationMs)}"
                    chain += "setpts=PTS-STARTPTS+${f(startSec)}/TB"
                }
            }
            if (OverlayMath.hasCrop(item)) {
                val keptW = 1f - item.cropLeft - item.cropRight
                val keptH = 1f - item.cropTop - item.cropBottom
                // x/y مقصوصتان داخل المصدر: قصّ أقصى على مصدر
                // صغير جداً كان x+w يتجاوز العرض فيفشل crop
                chain += "crop=w='max(2,iw*${f(keptW.toDouble())})'" +
                    ":h='max(2,ih*${f(keptH.toDouble())})'" +
                    ":x='min(iw*${f(item.cropLeft.toDouble())}," +
                    "iw-max(2,iw*${f(keptW.toDouble())}))'" +
                    ":y='min(ih*${f(item.cropTop.toDouble())}," +
                    "ih-max(2,ih*${f(keptH.toDouble())}))'"
            }
            val (targetW, targetH) = OverlayMath.displaySizePx(
                item, outW, outH, 1f
            )
            val scaleVarying = OverlayMath.isVarying(
                item, OverlayMath.Channel.SCALE
            )
            val opacityVarying = OverlayMath.isVarying(
                item, OverlayMath.Channel.OPACITY
            )
            val constantOpacity = OverlayMath.constantValue(
                item, OverlayMath.Channel.OPACITY
            )
            // حجم ثابت من كي فريم وحيد/متساوٍ ليس 1 بالضرورة:
            // تجاهله كان يصدّر الكتلة بحجمها الأساسي بينما
            // المعاينة تعرضها مضروبة في معامل الكي فريم.
            // وسقف 4096 لأكبر بعد: قرص حجم أقصى كان scale
            // بعشرات آلاف البكسلات يرفضه FFmpeg أو يقتل الذاكرة
            val constantScale = OverlayMath.constantValue(
                item, OverlayMath.Channel.SCALE
            )
            val capFactor = minOf(
                1f,
                MAX_OVERLAY_DIM / max(targetW, targetH) /
                    max(0.01f, OverlayMath.peakScale(item))
            )
            // تحجيم/تدوير لون مستقيم الألفا ينتج هالة داكنة
            // على الحواف (RGB الشفاف الأسود يتسرّب): اضرب
            // مسبقاً حول الاستيفاء ثم فكّه. فيديو معتم بلا
            // كروما/قناع/شفافية لا يحتاجه فيبقى مساره رخيصاً
            val srcAlpha = item.kind != "video"
            if (srcAlpha) {
                chain += "format=rgba"
                chain += "premultiply=inplace=1"
            }
            if (!scaleVarying) {
                // حجم ثابت: التحجيم قبل الكروما/القناع أرخص
                // (geq/colorkey على أبعاد العرض لا المصدر)
                val fixedW = targetW * constantScale * capFactor
                val fixedH = targetH * constantScale * capFactor
                chain += "scale=${max(2, kotlin.math.round(fixedW).toInt())}" +
                    ":${max(2, kotlin.math.round(fixedH).toInt())}" +
                    ":flags=bicubic"
            } else {
                // تصغير مسبق بسقف أكبر حجم مطلوب حتى لا يعمل
                // geq على دقة مصدر 4K كاملة كل إطار
                val capW = (targetW * OverlayMath.maxScale(item))
                    .toInt().coerceIn(2, 2560)
                val capH = (targetH * OverlayMath.maxScale(item))
                    .toInt().coerceIn(2, 2560)
                val srcW = if (input.srcWidth > 0) input.srcWidth
                    else item.width
                val srcH = if (input.srcHeight > 0) input.srcHeight
                    else item.height
                if (srcW > 0 && srcH > 0) {
                    val keptW = 1f - item.cropLeft - item.cropRight
                    val keptH = 1f - item.cropTop - item.cropBottom
                    val croppedW = srcW * keptW
                    val croppedH = srcH * keptH
                    val factor = minOf(
                        1f, capW / croppedW, capH / croppedH
                    )
                    if (factor < 0.999f) {
                        chain += "scale=${max(2, (croppedW * factor).toInt())}" +
                            ":${max(2, (croppedH * factor).toInt())}" +
                            ":flags=bicubic"
                    }
                } else {
                    chain += "scale=w='min(iw,$capW)':h=-2:flags=bicubic"
                }
            }
            if (srcAlpha) chain += "unpremultiply=inplace=1"
            // التحويل لـrgba بعد القصّ والتحجيم لا قبلهما:
            // فيديو PiP ‏4K كان يُحوّل ويُحجّم RGBA كاملاً كل
            // إطار. colorkey/geq يحتاجان rgba فيأتي قبلها
            chain += "format=rgba"
            if (item.chromaEnabled) {
                chain += "colorkey=color=${OverlayMath.chromaColorHex(item)}" +
                    ":similarity=${f(OverlayMath.chromaSimilarity(item.chromaTolerance))}" +
                    ":blend=${f(OverlayMath.chromaBlend(item.chromaSoftness))}"
            }
            // قناع و/أو شفافية متغيرة في geq واحد على الألفا.
            // N إطار محلي بعد قصّ النافذة، فزمن الخط الزمني
            // = N/fps + بداية الكتلة (كما في النص)
            val maskExpr = OverlayMath.maskGeqExpression(item)
            val opacityExpr = if (opacityVarying) {
                OverlayMath.channelExpression(
                    item, OverlayMath.Channel.OPACITY,
                    "(N/$fps+${f(startSec)})"
                )
            } else null
            if (maskExpr != null || opacityExpr != null) {
                var alpha = "alpha(X,Y)"
                if (maskExpr != null) alpha += "*($maskExpr)"
                if (opacityExpr != null) {
                    alpha += "*$opacityExpr"
                } else if (constantOpacity < 0.999f) {
                    // شفافية ثابتة مع قناع: كانت تُنسى كلياً لأن
                    // geq القناع يحل محل colorchannelmixer
                    alpha += "*${f(constantOpacity.toDouble())}"
                }
                chain += "geq=r='r(X,Y)':g='g(X,Y)':b='b(X,Y)':a='$alpha'"
            } else if (constantOpacity < 0.999f) {
                chain += "colorchannelmixer=aa=${f(constantOpacity.toDouble())}"
            }
            val rotationVaryingEarly = OverlayMath.isVarying(
                item, OverlayMath.Channel.ROTATION
            )
            val constantRotationEarly = OverlayMath.constantValue(
                item, OverlayMath.Channel.ROTATION
            )
            val willRotate = rotationVaryingEarly ||
                abs(constantRotationEarly) > 0.01f
            val stageAlpha = srcAlpha || item.chromaEnabled ||
                maskExpr != null || opacityVarying ||
                constantOpacity < 0.999f
            val premultipliedStage = stageAlpha &&
                (scaleVarying || willRotate)
            if (premultipliedStage) chain += "premultiply=inplace=1"
            if (scaleVarying) {
                val scaleExpr = OverlayMath.channelExpression(
                    item, OverlayMath.Channel.SCALE
                )
                val cappedW = targetW * capFactor
                val cappedH = targetH * capFactor
                chain += "scale=w='max(2,${f(cappedW.toDouble())}*($scaleExpr))'" +
                    ":h='max(2,${f(cappedH.toDouble())}*($scaleExpr))'" +
                    ":eval=frame:flags=bicubic"
            }
            if (willRotate) {
                val rotExpr = OverlayMath.channelExpression(
                    item, OverlayMath.Channel.ROTATION
                )
                val rotations = item.keyframes.map { it.rotationDeg }
                val (ow, oh) = TextMath.rotatedOutputSize(
                    max(2, kotlin.math.round(targetW * capFactor).toInt()),
                    max(2, kotlin.math.round(targetH * capFactor).toInt()),
                    OverlayMath.peakScale(item),
                    rotations.minOrNull() ?: item.rotationDeg,
                    rotations.maxOrNull() ?: item.rotationDeg
                )
                chain += "rotate=a='($rotExpr)*PI/180':ow=$ow:oh=$oh:c=none"
            }
            if (premultipliedStage) {
                chain += "unpremultiply=inplace=1"
            }
            filters += "[$inputIndex:v]${chain.joinToString(",")}[ov$j]"
            val xExpr = OverlayMath.channelExpression(
                item, OverlayMath.Channel.X
            )
            val yExpr = OverlayMath.channelExpression(
                item, OverlayMath.Channel.Y
            )
            val enable = "enable='gte(t,${sec(item.startMs)})" +
                "*lt(t,${sec(item.endMs)})'"
            val next = if (order == visible.lastIndex) outLabel else "vov$j"
            if (item.blendMode == "normal") {
                filters += "[$prev][ov$j]overlay=" +
                    "x='($xExpr)*main_w-overlay_w/2'" +
                    ":y='($yExpr)*main_h-overlay_h/2':$enable[$next]"
            } else {
                // مزج: التراكب فوق لوحة شفافة بإطار الإخراج
                // كاملاً (pad لا يعرف الزمن، فالوضع المتحرك
                // عبر overlay على لوحة)، ثم blend للوضع نفسه
                // وalphamerge بألفا التراكب وoverlay أخير —
                // blend وحده يتجاهل الألفا فيسوّد multiply
                // كل ما خارج التراكب
                filters += "color=c=black@0:s=${outW}x$outH:r=$fps" +
                    ":d=${sec(item.durationMs)},format=rgba," +
                    "setpts=PTS-STARTPTS+${f(startSec)}/TB[ovcanvas$j]"
                // مخرج overlay لون مستقيم الألفا أصلاً:
                // unpremultiply هنا كان يقسم على الألفا مرة
                // ثانية فيشبع قنوات شبه الشفاف (مثبت بفحص
                // بكسل: أخضر 200 بألفا نصف صار 255)
                filters += "[ovcanvas$j][ov$j]overlay=" +
                    "x='($xExpr)*main_w-overlay_w/2'" +
                    ":y='($yExpr)*main_h-overlay_h/2'," +
                    "format=rgba[ovfull$j]"
                filters += "[$prev]split=2[ovbaseA$j][ovbaseB$j]"
                // blend بصيغة yuv يعطي ألواناً مشوهة (مثبت
                // بفحص بكسل): الطرفان rgba حتماً
                filters += "[ovbaseA$j]format=rgba[ovbaseR$j]"
                filters += "[ovfull$j]split=2[ovrgb$j][oval$j]"
                filters += "[oval$j]extractplanes=a,format=gray[ovalpha$j]"
                filters += "[ovrgb$j][ovbaseR$j]blend=" +
                    "all_mode=${item.blendMode}:all_opacity=1," +
                    "format=rgba[ovblend$j]"
                filters += "[ovblend$j][ovalpha$j]alphamerge," +
                    "format=rgba[ovwitha$j]"
                filters += "[ovbaseB$j][ovwitha$j]overlay=0:0:$enable[$next]"
            }
            prev = next
        }
        return filters
    }


    /**
     * أمر صوت فقط (2.0): نفس رسم صوت الفيديو حرفياً (أصلي بقصه
     * وسرعته وانتقالاته وducking + موسيقى + صوت PiP) بلا أي فيديو،
     * M4A ‏(AAC) أو MP3 ‏(libmp3lame) بمعدل الإعدادات، 44.1kHz ستيريو.
     * المداخل: مقاطع ثم موسيقى ثم كتل PiP المسموعة فقط بترتيب
     * [overlayInputs] (مسار فارغ/غير مسموع بلا مدخل).
     */
    fun buildAudioOnly(
        project: StudioProject,
        clipInputs: List<String>,
        audioInputs: List<String>,
        overlayInputs: List<OverlayInput>,
        outputPath: String,
        settings: ExportSettings
    ): List<String> {
        require(project.clips.isNotEmpty()) { "لا مقاطع" }
        require(clipInputs.size == project.clips.size) { "مداخل مقاطع ناقصة" }
        require(audioInputs.size == project.audioClips.size) { "مداخل صوت ناقصة" }
        val s = settings.normalized()
        val durationMs = max(1L, project.durationMs)
        val args = mutableListOf("ffmpeg", "-y")
        clipInputs.forEach { args += listOf("-i", it) }
        audioInputs.forEach { args += listOf("-i", it) }
        val overlayAudio = mutableListOf<Triple<Int, Int, OverlayItem>>()
        var nextInput = project.clips.size + project.audioClips.size
        overlayInputs.forEachIndexed { j, input ->
            val item = input.item
            if (input.path.isEmpty() || item.kind != "video" ||
                !item.hasAudio || item.muted || item.volume <= 0.001f
            ) return@forEachIndexed
            args += listOf("-i", input.path)
            overlayAudio += Triple(nextInput, j, item)
            nextInput++
        }
        val filters = audioFilters(project, durationMs, overlayAudio)
        val codec = if (s.audioFormat == "mp3") "libmp3lame" else "aac"
        args += listOf(
            "-filter_complex", filters.joinToString(";"),
            "-map", "[aout]", "-vn",
            "-t", sec(durationMs),
            "-c:a", codec, "-b:a", "${s.audioBitrateKbps}k",
            "-ar", "44100", "-ac", "2"
        )
        if (s.audioFormat != "mp3") args += listOf("-movflags", "+faststart")
        args += outputPath
        return args
    }

    /**
     * استخراج إطار الغلاف من ملف الفيديو المصدَّر نفسه (بعد كل
     * الأدوات: نص وتراكب وانتقالات كما ظهرت فعلاً) صورة JPEG.
     */
    fun buildCoverExtract(
        videoPath: String, coverMs: Long, outputJpgPath: String
    ): List<String> = listOf(
        "ffmpeg", "-y",
        "-ss", sec(max(0L, coverMs)), "-i", videoPath,
        "-frames:v", "1", "-q:v", "2",
        outputJpgPath
    )

    /**
     * تضمين الغلاف صورةً مرفقة (attached_pic) داخل MP4 بنسخ
     * البثوث بلا إعادة ترميز؛ بعض المشغلات تعرضها مصغرة للملف.
     */
    fun buildCoverEmbed(
        videoPath: String, coverJpgPath: String, outputPath: String
    ): List<String> = listOf(
        "ffmpeg", "-y",
        "-i", videoPath, "-i", coverJpgPath,
        "-map", "0", "-map", "1",
        "-c", "copy", "-c:v:1", "mjpeg",
        "-disposition:v:1", "attached_pic",
        "-movflags", "+faststart",
        outputPath
    )

    /** سقف أكبر بعد لتراكب مُحجّم في التصدير (ذاكرة/حد FFmpeg). */
    private const val MAX_OVERLAY_DIM = 4096f

    private fun even(v: Int): Int = max(2, if (v % 2 == 0) v else v - 1)
}
