package com.tharunbirla.librecuts.studio

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.provider.MediaStore
import com.antonkarpenko.ffmpegkit.FFmpegKit
import com.antonkarpenko.ffmpegkit.FFmpegKitConfig
import com.antonkarpenko.ffmpegkit.ReturnCode
import com.tharunbirla.librecuts.utils.ExportFolders
import java.io.File

/**
 * تنفيذ التصدير بـFFmpegKit (2.0): فيديو بإعدادات [ExportSettings]
 * أو صوت فقط، تقدم حقيقي بنسبة ووقت متبقٍّ تقريبي، إلغاء آمن بلا
 * ملفات ناقصة، فحص مساحة قبل البدء، حفظ مؤكد الحجم في
 * Movies/Laqta (فيديو) أو Music/Laqta (صوت) أو Pictures/Laqta
 * (غلاف)، وأخطاء عربية بسبب واضح عند الفشل.
 * إعادة محاولة بمشفّر بديل إن غاب libx264 كما قبل.
 */
class ExportEngine(private val context: Context) {

    @Volatile private var sessionId: Long = -1L
    @Volatile private var cancelled = false

    fun cancel() {
        cancelled = true
        if (sessionId > 0) FFmpegKit.cancel(sessionId)
    }

    /** نتيجة تصدير ناجح مؤكد الحفظ. */
    data class Result(
        val uri: Uri,
        val displayName: String,
        val mimeType: String,
        val sizeBytes: Long,
        val coverUri: Uri?,
        val coverEmbedded: Boolean,
        val warning: String?, // تحذير غير قاتل (غلاف تعذّر مثلاً)
        val savedWhere: String, // مجلد الحفظ الفعلي للعرض الصادق
        val coverWhere: String? = null
    )

    private fun resolveInput(uriString: String, what: String): String {
        val uri = Uri.parse(uriString)
        return try {
            if (uri.scheme == "file") {
                val path = uri.path ?: uriString
                if (!File(path).isFile) {
                    throw IllegalStateException(
                        "ملف $what غير موجود على الجهاز — ربما حُذف أو نُقل. " +
                            "استبدله من الاستديو ثم حاول مجدداً."
                    )
                }
                path
            } else {
                FFmpegKitConfig.getSafParameterForRead(context, uri)
            }
        } catch (e: IllegalStateException) {
            throw e
        } catch (e: Exception) {
            throw IllegalStateException(
                "تعذّر الوصول إلى $what — ربما انتهى إذن قراءته. " +
                    "أعد إضافته من الجهاز ثم حاول مجدداً."
            )
        }
    }

    /**
     * يصدّر على خيط الاستدعاء (استدعِه من IO).
     * [onProgress]: نسبة 0..100 ‏(-1 = تجهيز) ووقت متبقٍّ تقريبي
     * بالثواني ‏(-1 = غير معروف بعد)، على خيط FFmpeg.
     */
    fun export(
        project: StudioProject,
        settings: ExportSettings,
        onProgress: (pct: Int, etaSec: Long) -> Unit
    ): Result {
        // لا تصفير cancelled: إلغاء وصل قبل دخول export كان يُمسح
        // فيعمل التصدير كاملاً رغم الإلغاء (درس 1.8). كل تصدير
        // بمثيل ExportEngine جديد أصلاً
        sessionId = -1L
        val s = settings.normalized()
        if (project.clips.isEmpty()) {
            throw IllegalStateException("لا مقاطع في المشروع — أضف فيديو أو صورة أولاً.")
        }
        if (project.durationMs <= 0L) {
            throw IllegalStateException("مدة المشروع صفر — أضف مقطعاً له مدة أولاً.")
        }
        checkStorage(project, s)
        onProgress(-1, -1L)
        return if (s.mode == "audio") {
            exportAudioOnly(project, s, onProgress)
        } else {
            exportVideo(project, s, onProgress)
        }
    }

    /** مساحة كافية لملف مؤقت + نسخة المعرض + هامش، قبل أي عمل. */
    private fun checkStorage(project: StudioProject, s: ExportSettings) {
        val estimate = ExportMath.estimateBytes(project, s)
        // المؤقت في الكاش والنهائي في المعرض على نفس التخزين غالباً:
        // نحتاج ضعف التقدير تقريباً + هامش تجهيز (نص/تراكب/LUT)
        val needed = estimate * 2 + 64L * 1024 * 1024
        val free = try {
            StatFs(context.cacheDir.absolutePath).availableBytes
        } catch (e: Exception) {
            return // تعذّر الفحص: لا نمنع التصدير بلا دليل
        }
        if (free < needed) {
            throw IllegalStateException(
                "مساحة التخزين غير كافية: التصدير يحتاج نحو " +
                    "${ExportMath.formatBytes(needed)} (ملف مؤقت + النسخة النهائية) " +
                    "والمتاح ${ExportMath.formatBytes(free)}. " +
                    "حرّر مساحة أو اختر دقة/جودة أقل ثم حاول مجدداً."
            )
        }
    }

    private fun exportVideo(
        project: StudioProject,
        s: ExportSettings,
        onProgress: (Int, Long) -> Unit
    ): Result {
        val clipInputs = project.clips.map {
            resolveInput(it.uri, "المقطع «${it.name}»")
        }
        val audioInputs = project.audioClips.map {
            resolveInput(it.uri, "الصوت «${it.name}»")
        }
        val overlayDir = File(
            context.cacheDir, "overlay_renders_${System.nanoTime()}"
        )
        val textDir = File(context.cacheDir, "text_renders_${System.nanoTime()}")
        val subtitleDir = File(
            context.cacheDir, "subtitle_renders_${System.nanoTime()}"
        )
        val lutDir = File(context.cacheDir, "color_luts_${System.nanoTime()}")
        val stabilizeDir = File(
            context.cacheDir, "stabilize_${System.nanoTime()}"
        )
        val outFile = File(
            context.cacheDir, "laqta_export_${System.nanoTime()}.mp4"
        )
        val coverFile = File(
            context.cacheDir, "laqta_cover_${System.nanoTime()}.jpg"
        )
        val embedFile = File(
            context.cacheDir, "laqta_embed_${System.nanoTime()}.mp4"
        )
        try {
            val overlayInputs = try {
                renderOverlays(project, s, overlayDir)
            } catch (e: ExportCancelled) {
                throw e
            } catch (e: Exception) {
                throw IllegalStateException(
                    "تعذّر تجهيز التراكب للتصدير: ${e.message}"
                )
            }
            val textRenders = try {
                renderTexts(project, s, textDir)
            } catch (e: ExportCancelled) {
                throw e
            } catch (e: Exception) {
                throw IllegalStateException(
                    "تعذّر رسم النصوص للتصدير: ${e.message}"
                )
            }
            val subtitleRenders = try {
                renderSubtitles(project, s, subtitleDir)
            } catch (e: ExportCancelled) {
                throw e
            } catch (e: Exception) {
                throw IllegalStateException(
                    "تعذّر رسم الترجمة للتصدير: ${e.message}"
                )
            }
            if (cancelled) throw ExportCancelled()
            // جداول LUT من صيغة المعاينة نفسها؛ فشلها يسقط لتقريب
            // eq/hue في ExportCommand لا لفشل التصدير
            val colorLutPaths = ColorMath.writeLuts(
                project.clips.map { ColorMath.effective(it.color) },
                lutDir
            ) { !cancelled }
            // جداول LUT الأصولية 7.2 ممزوجة القوة من نفس ملف
            // .cube الذي تعاينه الواجهة
            val assetLutPaths = project.clips.map { clip ->
                clip.color?.lutId?.let { id ->
                    LutCatalog.writeMixedCube(
                        context, id, clip.color?.lutStrength ?: 1f,
                        lutDir)
                }
            }
            if (cancelled) throw ExportCancelled()

            // تثبيت 2.4: مرحلة تحليل vidstab لكل مقطع مفعّل
            // قبل التصدير؛ تعذّرها لا يفشل التصدير بل يسقط
            // لبديل deshake ويُعلن في تحذير النتيجة
            var stabilizeWarning: String? = null
            val stabilizePaths = project.clips.mapIndexed { i, clip ->
                if (!EnhanceMath.needsStabilize(clip)) {
                    null
                } else {
                    stabilizeDir.mkdirs()
                    val transforms = File(
                        stabilizeDir, "transforms_$i.trf"
                    )
                    val (ok, _) = runFfmpeg(
                        EnhanceMath.detectArgs(
                            clip, clipInputs[i],
                            transforms.absolutePath
                        ), ClipMath.sourceLenMs(clip), null
                    )
                    if (cancelled) throw ExportCancelled()
                    if (ok && transforms.isFile &&
                        transforms.length() > 0L
                    ) {
                        transforms.absolutePath
                    } else {
                        stabilizeWarning =
                            "تعذّر تحليل التثبيت الدقيق (vidstab) " +
                                "لبعض المقاطع فاستُخدم بديل deshake " +
                                "الأبسط، وقد تظهر حواف سوداء."
                        null
                    }
                }
            }

            var lastLog = ""
            var exported = false
            var usedEncoder = ""
            // مشفّر «المزيد»: الأجهزة تُجرَّب أولاً إن اختارها
            // المستخدم، والبديل البرمجي تلقائياً عند أي فشل
            // (قبل 3.2 كان الإعداد محفوظاً ولا يُقرأ أبداً).
            val preferHardware = context.getSharedPreferences(
                ExportFolders.PREFS, Context.MODE_PRIVATE
            ).getString("default_encoder", "software") == "hardware"
            val encoders = if (preferHardware) {
                listOf("h264_mediacodec", "libx264", "mpeg4")
            } else {
                listOf("libx264", "mpeg4")
            }
            for (encoder in encoders) {
                if (cancelled) throw ExportCancelled()
                val args = ExportCommand.build(
                    project, clipInputs, audioInputs, outFile.absolutePath,
                    encoder, textRenders, colorLutPaths, overlayInputs, s,
                    subtitleRenders, stabilizePaths, assetLutPaths
                )
                val (success, log) = runFfmpeg(
                    args, project.durationMs, onProgress
                )
                if (cancelled) throw ExportCancelled()
                if (success && outFile.isFile && outFile.length() > 0L) {
                    exported = true
                    usedEncoder = encoder
                    break
                }
                lastLog = log
                outFile.delete()
            }
            if (!exported) throw IllegalStateException(failureReason(lastLog))

            // الغلاف: إطار من الملف المصدَّر نفسه + تضمين attached_pic
            var warning: String? = stabilizeWarning
            var coverReady = false
            var embedded = false
            var finalFile = outFile
            if (s.coverEnabled) {
                if (cancelled) throw ExportCancelled()
                val coverMs = ExportMath.clampCoverMs(project, s.coverMs)
                val (okCover, _) = runFfmpeg(
                    ExportCommand.buildCoverExtract(
                        outFile.absolutePath, coverMs, coverFile.absolutePath
                    ), 0L, null
                )
                if (cancelled) throw ExportCancelled()
                coverReady = okCover && coverFile.isFile &&
                    coverFile.length() > 0L
                if (!coverReady) {
                    warning = listOfNotNull(
                        warning,
                        "تعذّر استخراج صورة الغلاف — حُفظ الفيديو بدونها."
                    ).joinToString(" ")
                } else {
                    val (okEmbed, _) = runFfmpeg(
                        ExportCommand.buildCoverEmbed(
                            outFile.absolutePath, coverFile.absolutePath,
                            embedFile.absolutePath
                        ), 0L, null
                    )
                    if (cancelled) throw ExportCancelled()
                    if (okEmbed && embedFile.isFile &&
                        embedFile.length() > 0L
                    ) {
                        finalFile = embedFile
                        embedded = true
                    } else {
                        warning = listOfNotNull(
                            warning,
                            "حُفظ الغلاف صورةً منفصلة، لكن تعذّر " +
                                "تضمينه داخل ملف الفيديو على هذا الجهاز."
                        ).joinToString(" ")
                    }
                }
            }

            if (preferHardware && usedEncoder != "h264_mediacodec") {
                warning = listOfNotNull(
                    warning,
                    "تعذّر مشفّر الأجهزة على هذا الجهاز فاستُخدم " +
                        "المشفّر البرمجي (x264) تلقائياً."
                ).joinToString(" ")
            }
            onProgress(100, 0L)
            val baseName = exportBaseName(project, s)
            val saved = ExportFolders.saveCopyIfCustom(
                context, ExportFolders.KEY_VIDEO, finalFile,
                "$baseName.mp4", "video/mp4"
            ) { cancelled } ?: saveToMediaStore(
                finalFile, "$baseName.mp4", "video/mp4",
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                Environment.DIRECTORY_MOVIES + "/Laqta"
            )
            val savedWhere = ExportFolders.label(
                context, ExportFolders.KEY_VIDEO, "Movies/Laqta"
            )
            var coverUri: Uri? = null
            if (coverReady) {
                coverUri = try {
                    (ExportFolders.saveCopyIfCustom(
                        context, ExportFolders.KEY_SNAPSHOT, coverFile,
                        "${baseName}_cover.jpg", "image/jpeg"
                    ) { cancelled } ?: saveToMediaStore(
                        coverFile, "${baseName}_cover.jpg", "image/jpeg",
                        MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                        Environment.DIRECTORY_PICTURES + "/Laqta"
                    )).first
                } catch (e: ExportCancelled) {
                    // الفيديو نُشر فعلاً قبل الغلاف: إلغاء الغلاف
                    // ليس إلغاء تصدير — أعد إيصال الفيديو بتحذير
                    // بدل تقرير إلغاء يدفع لإعادة تصدير مكررة
                    warning = listOfNotNull(
                        warning,
                        "حُفظ الفيديو كاملاً، وأُلغي حفظ صورة " +
                            "الغلاف المنفصلة فقط — لا حاجة لإعادة " +
                            "التصدير."
                    ).joinToString(" ")
                    null
                } catch (e: Exception) {
                    warning = listOfNotNull(
                        warning,
                        "حُفظ الفيديو، لكن تعذّر حفظ صورة الغلاف " +
                            "المنفصلة في مجلد اللقطات."
                    ).joinToString(" ")
                    null
                }
            }
            return Result(
                uri = saved.first,
                displayName = "$baseName.mp4",
                mimeType = "video/mp4",
                sizeBytes = saved.second,
                coverUri = coverUri,
                coverEmbedded = embedded,
                warning = warning,
                savedWhere = savedWhere,
                coverWhere = if (coverUri != null) {
                    ExportFolders.label(
                        context, ExportFolders.KEY_SNAPSHOT,
                        "Pictures/Laqta"
                    )
                } else null
            )
        } finally {
            // لا ملفات ناقصة تبقى عند الإلغاء/الفشل/النجاح
            outFile.delete()
            coverFile.delete()
            embedFile.delete()
            textDir.deleteRecursively()
            subtitleDir.deleteRecursively()
            lutDir.deleteRecursively()
            overlayDir.deleteRecursively()
            stabilizeDir.deleteRecursively()
        }
    }

    private fun exportAudioOnly(
        project: StudioProject,
        s: ExportSettings,
        onProgress: (Int, Long) -> Unit
    ): Result {
        val clipInputs = project.clips.map {
            resolveInput(it.uri, "المقطع «${it.name}»")
        }
        val audioInputs = project.audioClips.map {
            resolveInput(it.uri, "الصوت «${it.name}»")
        }
        // صوت PiP المسموع فقط يحتاج مدخلاً؛ الباقي لا يُرسم ولا يُحلّ
        val overlayInputs = project.overlayItems.map { item ->
            val audible = item.kind == "video" && item.hasAudio &&
                !item.muted && item.volume > 0.001f
            if (audible) {
                ExportCommand.OverlayInput(
                    item, resolveInput(item.uri, "التراكب «${item.name}»"),
                    item.width, item.height
                )
            } else {
                ExportCommand.OverlayInput(item, "")
            }
        }
        val ext = if (s.audioFormat == "mp3") "mp3" else "m4a"
        val mime = if (s.audioFormat == "mp3") "audio/mpeg" else "audio/mp4"
        val outFile = File(
            context.cacheDir, "laqta_audio_${System.nanoTime()}.$ext"
        )
        try {
            if (cancelled) throw ExportCancelled()
            val args = ExportCommand.buildAudioOnly(
                project, clipInputs, audioInputs, overlayInputs,
                outFile.absolutePath, s
            )
            val (success, log) = runFfmpeg(
                args, project.durationMs, onProgress
            )
            if (cancelled) throw ExportCancelled()
            if (!success || !outFile.isFile || outFile.length() == 0L) {
                throw IllegalStateException(
                    if (s.audioFormat == "mp3" &&
                        log.contains("Unknown encoder", ignoreCase = true)
                    ) {
                        "مشفّر MP3 غير متاح في نسخة FFmpeg على هذا الجهاز — " +
                            "اختر M4A وحاول مجدداً."
                    } else {
                        failureReason(log)
                    }
                )
            }
            onProgress(100, 0L)
            val baseName = exportBaseName(project, s)
            val saved = ExportFolders.saveCopyIfCustom(
                context, ExportFolders.KEY_AUDIO, outFile,
                "$baseName.$ext", mime
            ) { cancelled } ?: saveToMediaStore(
                outFile, "$baseName.$ext", mime,
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                Environment.DIRECTORY_MUSIC + "/Laqta"
            )
            return Result(
                uri = saved.first,
                displayName = "$baseName.$ext",
                mimeType = mime,
                sizeBytes = saved.second,
                coverUri = null,
                coverEmbedded = false,
                warning = null,
                savedWhere = ExportFolders.label(
                    context, ExportFolders.KEY_AUDIO, "Music/Laqta"
                )
            )
        } finally {
            outFile.delete()
        }
    }

    /**
     * تشغيل FFmpeg مع تقدم ووقت متبقٍّ. يعيد (نجاح، آخر سجل).
     * [totalMs]=0 لخطوات قصيرة (غلاف) بلا تقدم.
     */
    private fun runFfmpeg(
        args: List<String>,
        totalMs: Long,
        onProgress: ((Int, Long) -> Unit)?
    ): Pair<Boolean, String> {
        val latch = java.util.concurrent.CountDownLatch(1)
        var success = false
        var log = ""
        val startedAt = System.currentTimeMillis()
        var lastPct = -1
        val session = FFmpegKit.executeWithArgumentsAsync(
            args.drop(1).toTypedArray(), // بلا كلمة ffmpeg
            { s ->
                success = ReturnCode.isSuccess(s.returnCode)
                if (!success) log = s.output?.takeLast(1200) ?: ""
                latch.countDown()
            },
            { },
            { stats ->
                if (onProgress != null && totalMs > 0L) {
                    val processed = stats.time.toLong().coerceIn(0L, totalMs)
                    val pct = (processed * 100L / totalMs).toInt()
                        .coerceIn(0, 99)
                    if (pct != lastPct) {
                        lastPct = pct
                        val elapsed = System.currentTimeMillis() - startedAt
                        val eta = if (processed > 500L && elapsed > 1000L) {
                            elapsed * (totalMs - processed) / processed / 1000L
                        } else -1L
                        onProgress(pct, eta)
                    }
                }
            }
        )
        sessionId = session.sessionId
        // إلغاء وصل بين الفحص وتعيين sessionId كان يضيع (درس 1.5)
        if (cancelled) FFmpegKit.cancel(sessionId)
        latch.await()
        sessionId = -1L
        return success to log
    }

    /** سبب فشل عربي واضح من سجل FFmpeg، مع ذيل السجل للتشخيص. */
    private fun failureReason(log: String): String {
        val hint = when {
            log.contains("No space left", ignoreCase = true) ->
                "امتلأت مساحة التخزين أثناء التصدير. حرّر مساحة وحاول مجدداً."
            log.contains("does not contain any stream", ignoreCase = true) ||
                log.contains("Invalid data found", ignoreCase = true) ->
                "أحد ملفات المشروع تالف أو بصيغة غير مدعومة. " +
                    "جرّب استبدال المقطع الأخير المضاف ثم حاول مجدداً."
            log.contains("Permission denied", ignoreCase = true) ||
                log.contains("Operation not permitted", ignoreCase = true) ->
                "انتهى إذن قراءة أحد ملفات المشروع. أعد إضافته من الجهاز."
            log.contains("Unknown encoder", ignoreCase = true) ->
                "المشفّر المطلوب غير متاح على هذا الجهاز."
            log.contains("Cannot allocate memory", ignoreCase = true) ||
                log.contains("Out of memory", ignoreCase = true) ->
                "نفدت ذاكرة الجهاز أثناء التصدير — جرّب دقة أقل " +
                    "(خصوصاً مع عكس مقطع طويل أو تراكب كبير)."
            else ->
                "فشل التصدير. تأكد أن ملفات المشروع ما زالت متاحة ثم حاول مجدداً."
        }
        val tail = log.trim().takeLast(240)
        return if (tail.isEmpty()) hint else "$hint\n$tail"
    }

    private fun exportBaseName(
        project: StudioProject, s: ExportSettings
    ): String {
        if (s.fileName.isNotBlank()) {
            return ExportMath.sanitizeFileName(s.fileName, "Laqta")
        }
        val stamp = System.currentTimeMillis() / 1000
        return ExportMath.sanitizeFileName(
            "Laqta_${project.name}_$stamp", "Laqta_$stamp"
        )
    }

    /** رسم كل كتلة نص غير فارغة صورة PNG شفافة بدقة إخراج الإعدادات. */
    private fun renderTexts(
        project: StudioProject, s: ExportSettings, dir: File
    ): List<ExportCommand.RenderedText> {
        val items = project.textItems.filter {
            it.text.isNotBlank() && TextMath.maxOpacity(it) > 0f
        }
        if (items.isEmpty()) return emptyList()
        val (outW, outH) = ExportCommand.outputSize(project, s)
        dir.mkdirs()
        return items.mapIndexed { index, item ->
            if (cancelled) throw ExportCancelled()
            val rendered = TextRenderer.renderForExport(
                context, item, outW, outH, File(dir, "text_$index.png")
            )
            ExportCommand.RenderedText(
                item = item,
                path = rendered.file.absolutePath,
                pngWidth = rendered.width,
                pngHeight = rendered.height,
                supersample = rendered.supersample,
                bakedRotation = rendered.bakedRotation,
                bakedOpacity = rendered.bakedOpacity
            )
        }
    }

    /** رسم كل سطر ترجمة غير فارغ صندوق PNG بدقة إخراج الإعدادات. */
    private fun renderSubtitles(
        project: StudioProject, s: ExportSettings, dir: File
    ): List<ExportCommand.RenderedSubtitle> {
        // سطر واحد في كل لحظة (2.3.1): نوافذ ظهور مقصوصة
        // عند بداية التالي، وحارة واحدة بلا تكديس
        val windows = SubtitleMath.visibleWindows(
            project.subtitleCues
        )
        val cues = windows.map { it.first }
        if (cues.isEmpty()) return emptyList()
        val style = project.subtitleStyle ?: SubtitleStyle()
        val (outW, outH) = ExportCommand.outputSize(project, s)
        val margin = SubtitleRenderer.exportMarginPx(style, outH)
        dir.mkdirs()
        // نصوص مكررة (شائعة في ملفات مستوردة) تُرسم مرة واحدة
        val byText = mutableMapOf<String, SubtitleRenderer.Rendered>()
        val rendered = cues.mapIndexed { index, cue ->
            if (cancelled) throw ExportCancelled()
            byText.getOrPut(cue.text) {
                SubtitleRenderer.renderForExport(
                    context, cue, style, outW, outH,
                    File(dir, "sub_$index.png")
                )
            }
        }
        return cues.mapIndexed { index, cue ->
            ExportCommand.RenderedSubtitle(
                cue = cue,
                path = rendered[index].file.absolutePath,
                pngWidth = rendered[index].width,
                pngHeight = rendered[index].height,
                lane = 0,
                marginPx = margin,
                offsetPx = 0f,
                effectiveEndMs = windows[index].second
            )
        }
    }

    /** تجهيز مداخل التراكب: رسم الملصقات وحلّ مسارات الوسائط. */
    private fun renderOverlays(
        project: StudioProject, s: ExportSettings, dir: File
    ): List<ExportCommand.OverlayInput> {
        if (project.overlayItems.isEmpty()) return emptyList()
        val (outW, outH) = ExportCommand.outputSize(project, s)
        return project.overlayItems.mapIndexed { index, item ->
            if (cancelled) throw ExportCancelled()
            val audible = item.kind == "video" && item.hasAudio &&
                !item.muted && item.volume > 0.001f
            if (OverlayMath.maxOpacity(item) <= 0f && !audible) {
                return@mapIndexed ExportCommand.OverlayInput(item, "")
            }
            when (item.kind) {
                "sticker" -> {
                    dir.mkdirs()
                    val rendered = StickerRenderer.renderForExport(
                        item, outW, outH, File(dir, "sticker_$index.png")
                    )
                    ExportCommand.OverlayInput(
                        item, rendered.file.absolutePath,
                        rendered.width, rendered.height
                    )
                }
                "image" -> {
                    val prepared = prepareImageOverlay(
                        item, outW, outH, dir, index
                    )
                    prepared ?: ExportCommand.OverlayInput(
                        item, resolveInput(item.uri, "التراكب «${item.name}»"),
                        item.width, item.height
                    )
                }
                "lottie" -> {
                    val rendered = LottieCatalog.renderSequence(
                        context, item, dir, index
                    ) { !cancelled }
                        ?: throw IllegalStateException(
                            "تعذّر رندر الملصق المتحرك «${item.name}» للتصدير"
                        )
                    ExportCommand.OverlayInput(
                        item, rendered.first,
                        rendered.second.first, rendered.second.second
                    )
                }
                else -> ExportCommand.OverlayInput(
                    item, resolveInput(item.uri, "التراكب «${item.name}»"),
                    item.width, item.height
                )
            }
        }
    }

    /**
     * تصغير صورة تراكب لحد أقصى تحتاجه وكتابتها PNG شفافة.
     * null إن تعذّر فكّها بأندرويد فيُستخدم الأصل.
     */
    private fun prepareImageOverlay(
        item: OverlayItem, outW: Int, outH: Int, dir: File, index: Int
    ): ExportCommand.OverlayInput? {
        val (targetW, targetH) = OverlayMath.displaySizePx(
            item, outW, outH, OverlayMath.maxScale(item)
        )
        val keptW = (1f - item.cropLeft - item.cropRight)
            .coerceAtLeast(0.05f)
        val keptH = (1f - item.cropTop - item.cropBottom)
            .coerceAtLeast(0.05f)
        val needed = maxOf(targetW / keptW, targetH / keptH)
        val cap = needed.toInt().coerceIn(64, 2048)
        val sampled = MediaProbe.imageBitmapSampled(
            context, Uri.parse(item.uri), cap
        ) ?: return null
        var bmp = sampled
        val maxDim = maxOf(bmp.width, bmp.height)
        if (maxDim > cap) {
            val scale = cap.toFloat() / maxDim
            bmp = android.graphics.Bitmap.createScaledBitmap(
                bmp,
                maxOf(2, (bmp.width * scale).toInt()),
                maxOf(2, (bmp.height * scale).toInt()),
                true
            )
            if (bmp !== sampled) sampled.recycle()
        }
        dir.mkdirs()
        val file = File(dir, "image_$index.png")
        val ok = try {
            java.io.FileOutputStream(file).use { out ->
                bmp.compress(
                    android.graphics.Bitmap.CompressFormat.PNG, 100, out
                )
            }
        } catch (e: Exception) {
            false
        }
        val w = bmp.width
        val h = bmp.height
        bmp.recycle()
        if (!ok || !file.isFile || file.length() == 0L) return null
        return ExportCommand.OverlayInput(
            item, file.absolutePath, w, h
        )
    }

    /**
     * حفظ مؤكد في MediaStore: نسخ بفحص إلغاء، ثم تحقق أن الحجم
     * المحفوظ يساوي حجم الملف فعلاً؛ أي نقص يحذف الناقص ويرمي
     * خطأ عربياً — لا ملف ناقص يبقى في المعرض.
     */
    private fun saveToMediaStore(
        file: File,
        displayName: String,
        mimeType: String,
        collection: Uri,
        relativePath: String
    ): Pair<Uri, Long> {
        if (cancelled) throw ExportCancelled()
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
            put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
        }
        val uri = resolver.insert(collection, values)
            ?: throw IllegalStateException(
                "تعذّر إنشاء ملف «$displayName» في $relativePath — " +
                    "تحقق من مساحة التخزين وأذونات الوسائط."
            )
        try {
            val out = resolver.openOutputStream(uri)
                ?: throw IllegalStateException(
                    "تعذّر فتح ملف الإخراج في $relativePath للحفظ."
                )
            out.use { o ->
                file.inputStream().use { input ->
                    val buffer = ByteArray(256 * 1024)
                    while (true) {
                        if (cancelled) throw ExportCancelled()
                        val read = input.read(buffer)
                        if (read < 0) break
                        o.write(buffer, 0, read)
                    }
                    o.flush()
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                values.clear()
                values.put(MediaStore.MediaColumns.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
            }
            // تأكيد الحفظ: الحجم في MediaStore يجب أن يطابق الملف
            val expected = file.length()
            val savedSize = querySize(uri)
            if (savedSize != null && savedSize != expected) {
                throw IllegalStateException(
                    "حُفظ الملف ناقصاً (${ExportMath.formatBytes(savedSize)} " +
                        "من ${ExportMath.formatBytes(expected)}) — حُذف الناقص. " +
                        "تحقق من مساحة التخزين وحاول مجدداً."
                )
            }
            return uri to expected
        } catch (e: Exception) {
            try { resolver.delete(uri, null, null) } catch (_: Exception) { }
            throw e
        }
    }

    private fun querySize(uri: Uri): Long? = try {
        context.contentResolver.query(
            uri, arrayOf(MediaStore.MediaColumns.SIZE), null, null, null
        )?.use { cursor ->
            if (cursor.moveToFirst() && !cursor.isNull(0)) {
                cursor.getLong(0)
            } else null
        }
    } catch (e: Exception) {
        null
    }

    class ExportCancelled : Exception("أُلغي التصدير")
}
