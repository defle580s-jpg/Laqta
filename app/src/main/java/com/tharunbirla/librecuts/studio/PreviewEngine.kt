@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package com.tharunbirla.librecuts.studio

import android.content.Context
import android.media.audiofx.LoudnessEnhancer
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import kotlin.math.abs
import kotlin.math.log10

/**
 * محرك معاينة الاستديو على Media3 ExoPlayer (1.6 مقاطع متعددة):
 * ساعة مشروع موحّدة هي المرجع (زمن المشروع يتقدم 1:1 مع الزمن الحقيقي
 * مهما كانت سرعة المقطع)، والمشغّل الرئيسي playlist بكل مقاطع الفيديو
 * والتجميد مقصوصة مسبقاً (تجهيز مسبق للانتقالات بلا تقطيع قدر الإمكان)
 * يتبع الساعة: سرعة لحظية من المنحنى بـPlaybackParameters مع حفظ النغمة،
 * وتصحيح انحراف عند تجاوزه 450ms فقط.
 * الصورة: تعرضها الواجهة والمشغّل متوقف. التجميد: إطار ثابت من المشغّل.
 * العكس: ExoPlayer لا يعكس، فالمعاينة خطوية بالبحث كل 50ms وصامتة
 * (مُعلن في الواجهة) بينما التصدير يعكس صورة وصوتاً فعلاً.
 * مشغّل صوت لكل كتلة موسيقى متزامن مع الساعة (مستوى/تلاشي/كي فريم/
 * ducking)، ورفع فوق 100% بـLoudnessEnhancer أفضل جهد.
 * التراكب (1.9): مشغّل Media3 لكل فيديو PiP متزامن مع ساعة
 * المشروع (تجهيز مسبق قبل بدايته، تصحيح انحراف، مستوى/كتم،
 * شييدر كروما/قناع/قصّ)، وتجميد الساعة أثناء تخزينه المؤقت
 * داخل نافذته حتى لا يسبق الصورةَ الرئيسية أو يتأخر عنها.
 * الانتقالات (1.8، نموذج تداخل): مشغّل ثانٍ للواردة يعمل مع
 * الرئيسي أثناء نافذة الانتقال (يُجهّز مسبقاً قبلها)، ولكل طبقة
 * لونها وكسبها (تلاشٍ صوتي متقاطع أو قطع عند المنتصف)، وبعد
 * النافذة ينتقل الرئيسي للواردة عند إزاحتها الصحيحة وتبقى طبقة
 * الواردة ظاهرة حتى يجهز الرئيسي فلا وميض. وضع الطبقات البصري
 * تحسبه الواجهة من TransitionMath.poseAt نفسها.
 */
class PreviewEngine(
    private val context: Context,
    private val onTick: (positionMs: Long, playing: Boolean) -> Unit,
    private val onError: (String) -> Unit,
    private val onColorPreviewUnavailable: () -> Unit = {},
    private val onColorPreviewSimplified: () -> Unit = {},
    private val onOverlayPreviewUnavailable: () -> Unit = {}
) {
    val mainPlayer: ExoPlayer = ExoPlayer.Builder(context).build()

    /** مشغّل الواردة أثناء نافذة الانتقال (طبقة فوق الرئيسي). */
    val transitionPlayer: ExoPlayer = ExoPlayer.Builder(context).build()

    private class AudioVoice(val player: ExoPlayer) {
        var enhancer: LoudnessEnhancer? = null
        var preparedFor: String = ""
        var errorReportedFor: String = ""
    }

    private val voices = mutableMapOf<String, AudioVoice>()

    /** مشغّل فيديو PiP واحد مع شييدر كروما/قناعه ورفع صوته. */
    private class OverlayVoice(val player: ExoPlayer) {
        var enhancer: LoudnessEnhancer? = null
        var preparedFor: String = ""
        val effect = OverlayPreviewEffect()
        var effectsActive = false
        var appliedParams: OverlayPreviewEffect.Params? = null
        var lastEffectSeekAt = 0L
        var effectRedrawPending = false
        var errorReported = false
    }

    private val overlayVoices = mutableMapOf<String, OverlayVoice>()
    private var overlayEffectsBroken = false
    private var overlayBufferingSince = 0L

    /** مشغّل PiP لكتلة لربطه بـTextureView في الواجهة. */
    fun overlayPlayer(overlayId: String): ExoPlayer? =
        overlayVoices[overlayId]?.player
    private var mainEnhancer: LoudnessEnhancer? = null
    private var transitionEnhancer: LoudnessEnhancer? = null
    private val handler = Handler(Looper.getMainLooper())

    var project: StudioProject? = null
        private set
    var loop: Boolean = false

    /**
     * كتلة صوت مكتومة مؤقتاً في المعاينة فقط: إعادة تسجيل
     * تعليق كانت تُسمع الأخذة القديمة أثناء تسجيل الجديدة.
     */
    var mutedAudioId: String? = null
        set(value) {
            field = value
            if (project != null) syncVoices(force = true)
        }

    private var posMs = 0L
    private var playing = false
    private var lastTickAt = 0L
    private var released = false

    /** رقم عنصر playlist لكل مقطع (-1 للصورة) والعكس. */
    private var itemByClip: List<Int> = emptyList()
    private var clipByItem: List<Int> = emptyList()
    private var configuredClip = -2
    private var appliedSpeed = 1f
    private var stalled = false

    // حالة الانتقال: نافذة نشطة، ومقطع محمّل في مشغّل الواردة،
    // وتسليم بعد النافذة حتى يجهز الرئيسي على الواردة
    var activeWindow: TransitionMath.Window? = null
        private set
    private var transitionClipIndex = -1
    private var appliedTransitionSpeed = -1f
    var handoffClipIndex = -1
        private set
    var handoffType: String? = null
        private set
    private var handoffUntilMs = 0L
    /** آخر نبضة ساعة (لاستيفاء وضع الطبقات بين النبضات في الواجهة). */
    var lastTickUptimeMs = 0L
        private set
    val isStalled: Boolean get() = stalled

    // معاينة لونية GL (1.7): تأثير واحد بقيم متطايرة تُقرأ كل إطار،
    // يُفعّل فقط حين للمقطع الحالي أثر لوني/مكاني فعلي
    private val colorEffect = ColorPreviewEffect()
    private val transitionColorEffect = ColorPreviewEffect()
    private var colorEffectsActive = false
    private var transitionColorActive = false
    private var appliedTransitionColorEff: ColorMath.Effective? = null
    // 7.2.3: حالة بسيط/مكسور لكل مشغّل على حدة. كانت
    // مشتركة: فشل شييدر الواردة يفرض البسيط على الرئيسي
    // (ويعيد إنشاء برنامجه) وفشل البسيط عند أحدهما يقتل
    // فلاتر الاثنين كل الجلسة. «مكسور» فقط بعد فشل
    // البسيط في المشغّل نفسه.
    private var mainColorBroken = false
    private var transitionColorBroken = false
    private var mainColorSimple = false
    private var transitionColorSimple = false
    // 7.2.3: HDR يعطّل اللون لمحتواه فقط (معرّف المقطع)،
    // ويُصفّر عند تبديل المقطع أو إعادة التحميل، لا فشل
    // GL دائم يقتل فلاتر الجلسة كلها
    private var mainHdrClipId: String? = null
    private var transitionHdrClipId: String? = null
    // تنقّل الشريط (scrub) 7.2.3: ساعة المشروع تقف أثناء
    // السحب وتستأنف إن كانت تعمل، ومعاملات بحث مخففة
    private var scrubbing = false
    private var scrubWasPlaying = false
    // القيم الفعّالة المطبقة فعلاً (مقارنة دقيقة: توقيع مقرّب
    // لثلاث خانات كان يبتلع عبور الهوية الصغير فتبقى التأثيرات
    // مفعّلة/معطّلة على غير حال المقطع)
    private var appliedColorEff: ColorMath.Effective? = null
    // معاملات إطار مطبقة فعلاً (2.1): تغيّر نسبة الإخراج
    // يستلزم إعادة ضبط التأثيرات حتى يُعاد configure بحجم جديد
    private var appliedFrameParams: FrameMath.PreviewParams? = null
    private var appliedTransitionFrameParams: FrameMath.PreviewParams? = null
    // توقيع حركة مطبق (2.3): تغيّره وحده يستلزم تحديث
    // الشييدر وإعادة رسم إطار متوقف ولو لم يتغير اللون/الإطار
    private var appliedMotionSig: String? = null
    private var appliedTransitionMotionSig: String? = null
    // تفعيل الحركة يغيّر حجم إخراج GL المسقوف (configure):
    // بلا إعادة ضبط التأثيرات عند تبدّله يبقى الحجم القديم
    private var appliedMotionActive = false
    // 7.2.1: مفتاح أطلس LUT المطبق، فلا بحث/مزامنة كل نبضة.
    // 7.2.3: المفتاح معرّف الفلتر فقط (القوة uniform في
    // الشييدر) والقوة المطبقة تُتتبع وحدها لإعادة الرسم
    private var appliedLutKey: String? = null
    private var appliedLutStrength: Float? = null
    private var appliedTransitionLutStrength: Float? = null
    private val motionSigCache =
        java.util.IdentityHashMap<ColorPreviewEffect, String>()
    private var appliedTransitionLutKey: String? = null
    private var appliedTransitionMotionActive = false

    /**
     * مزامنة حالة حركة تأثير GL مع مقطع ومرساة ساعة المشروع.
     * تُستدعى كل نبضة فتُصحّح المرساة، والشييدر يستقرئ بينها.
     * الصورة تعالجها الواجهة فلا حركة على المشغّل خلفها.
     */
    private fun updateMotion(
        effect: ColorPreviewEffect, p: StudioProject,
        clip: VideoClip?, clipIndex: Int
    ): String {
        val usable = clip?.takeIf { !it.isImage }
        val sig = (usable?.id ?: "-") + "|" +
            (usable?.let { MotionMath.signature(it) } ?: "none")
        // 7.2.1: نسخ عميق كل نبضة (33ms) كان تخصيصاً دائماً؛
        // النسخة تُجدَّد عند تغيّر التوقيع فقط والمرساة وحدها
        // تُحدَّث كل نبضة
        if (effect.motionClip?.id != usable?.id ||
            motionSigCache[effect] != sig
        ) {
            motionSigCache[effect] = sig
            effect.motionClip = usable?.copy(
                motion = usable.motion?.deepCopy(),
                speedPoints = usable.speedPoints.map { it.copy() }
                    .toMutableList()
            )
        }
        effect.motionClipStartMs = if (clipIndex >= 0) {
            p.clipStartMs(clipIndex)
        } else 0L
        effect.anchorPosMs = posMs
        effect.anchorUptimeMs = android.os.SystemClock.uptimeMillis()
        effect.anchorPlaying = playing && !stalled
        effect.poseBgColor = if (usable == null) {
            0xFF000000.toInt()
        } else {
            MotionMath.poseBgColor(p, usable)
        }
        return sig
    }
    private var lastColorRedrawAt = 0L
    private var redrawDeltaMs = 1L
    private val colorRedrawRunnable = Runnable { redrawPausedFrame() }

    val isPlaying: Boolean get() = playing
    val positionMs: Long get() = posMs

    private val ticker = object : Runnable {
        override fun run() {
            if (released) return
            tick()
            handler.postDelayed(this, 33L)
        }
    }

    /**
     * 7.2.3: معالجة خطأ معالج إطارات لمشغّل واحد فقط
     * (رئيسي أو واردة): HDR يعطّل لون هذا المحتوى فقط،
     * وأول فشل GL يجرّب البسيط في هذا المشغّل وحده،
     * و«مكسور» فقط إن فشل البسيط نفسه هنا. المشغّل الآخر
     * لا يُلمس: لا فرض بسيط متقاطع ولا قتل فلاتر الجلسة.
     * يعيد true إن عولج كخطأ لون.
     */
    private fun handleColorFrameError(isMain: Boolean): Boolean {
        val effect = if (isMain) colorEffect else transitionColorEffect
        val active = if (isMain) colorEffectsActive
            else transitionColorActive
        if (!active) return false
        val player = if (isMain) mainPlayer else transitionPlayer
        val clipId = if (isMain) {
            project?.clips?.getOrNull(configuredClip)?.id
                ?: project?.let { currentClip(it)?.id }
        } else {
            project?.clips?.getOrNull(transitionClipIndex)?.id
        }
        fun clearApplied() {
            if (isMain) {
                appliedColorEff = null
                appliedFrameParams = null
                appliedLutKey = null
                appliedLutStrength = null
            } else {
                appliedTransitionColorEff = null
                appliedTransitionFrameParams = null
                appliedTransitionLutKey = null
                appliedTransitionLutStrength = null
            }
        }
        if (effect.hdrRejected) {
            // HDR: عطّل لهذا المحتوى فقط واعرض الأصل؛
            // يُصفّر عند تبديل المقطع/التحميل فيعود اللون
            effect.hdrRejected = false
            if (isMain) {
                mainHdrClipId = clipId
                colorEffectsActive = false
            } else {
                transitionHdrClipId = clipId
                transitionColorActive = false
            }
            clearApplied()
            try { player.setVideoEffects(emptyList()) }
            catch (e: Exception) { }
            player.prepare()
            lastTickAt = System.currentTimeMillis()
            if (isMain) configureForPosition(force = true)
            return true
        }
        val broken = if (isMain) mainColorBroken
            else transitionColorBroken
        if (broken) return false
        val simple = if (isMain) mainColorSimple
            else transitionColorSimple
        if (!simple) {
            // أول فشل GL في هذا المشغّل: البسيط له وحده،
            // إعادة إنشاء برنامجه وتصفير مفاتيحه وإعادة
            // رسمه؛ الآخر يبقى على شييدره الكامل
            if (isMain) mainColorSimple = true
            else transitionColorSimple = true
            effect.simpleMode = true
            clearApplied()
            try {
                player.setVideoEffects(emptyList())
                player.setVideoEffects(listOf(effect))
            } catch (e: Exception) { }
            player.prepare()
            lastTickAt = System.currentTimeMillis()
            if (isMain) {
                configureForPosition(force = true)
                refreshColor(force = true)
            } else {
                project?.let { refreshTransitionColor(it) }
                if (!playing) redrawTransitionPausedFrame()
            }
            onColorPreviewSimplified()
            return true
        }
        // فشل البسيط نفسه في هذا المشغّل: مكسور له وحده
        if (isMain) {
            mainColorBroken = true
            colorEffectsActive = false
        } else {
            transitionColorBroken = true
            transitionColorActive = false
        }
        clearApplied()
        try { player.setVideoEffects(emptyList()) }
        catch (e: Exception) { }
        player.prepare()
        lastTickAt = System.currentTimeMillis()
        if (isMain) configureForPosition(force = true)
        onColorPreviewUnavailable()
        return true
    }

    private fun isFrameProcessorError(
        error: PlaybackException
    ): Boolean =
        error.errorCode ==
            PlaybackException.ERROR_CODE_VIDEO_FRAME_PROCESSING_FAILED ||
            error.errorCode ==
            PlaybackException.ERROR_CODE_VIDEO_FRAME_PROCESSOR_INIT_FAILED

    init {
        mainPlayer.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                // أخطاء معالج الإطارات فقط تعني فشل GL/HDR: كان أي
                // خطأ (ملف مفقود/ترميز) أثناء تفعيل اللون يُنسب
                // للمعاينة اللونية فيعطّلها للجلسة ويعيد التجهيز
                // وينبّه كذباً بدل إظهار خطأ المصدر الحقيقي
                if (isFrameProcessorError(error) &&
                    handleColorFrameError(isMain = true)
                ) return
                // بلا إيقاف كانت ساعة المشروع تكمل صامتة والمشغّل
                // الميت يُستدعى play() كل نبضة بلا أثر
                playing = false
                pauseVoices()
                pauseOverlays()
                onTick(posMs, false)
                onError("تعذّرت معاينة المقطع: ${error.errorCodeName}")
            }
        })
        transitionPlayer.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                if (isFrameProcessorError(error) &&
                    handleColorFrameError(isMain = false)
                ) return
                // خطأ واردة: أوقف طبقتها فقط؛ الرئيسي سيواجه المقطع
                // نفسه عند التسليم ويُظهر الخطأ الحقيقي إن بقي
                if (transitionPlayer.isPlaying) transitionPlayer.pause()
            }
        })
        handler.post(ticker)
    }

    /** تحميل مشروع (أو إعادة تحميل بعد تعديل بنيوي) مع الحفاظ على الموضع والتشغيل. */
    fun load(project: StudioProject, keepPositionMs: Long = 0L) {
        this.project = project
        // أصوات مشروع/مسودة سابقة أو موسيقى حُذفت بالتراجع: بلا تقليم
        // هنا كانت تستمر بالعزف شبحياً لأن syncVoices لا يلمسها
        val aliveVoices = project.audioClips.map { it.id }.toSet()
        voices.keys.filter { it !in aliveVoices }.forEach { id ->
            voices.remove(id)?.let { releaseVoice(it) }
        }
        val aliveOverlays = project.overlayItems.map { it.id }.toSet()
        overlayVoices.keys.filter { it !in aliveOverlays }.forEach { id ->
            overlayVoices.remove(id)?.let { releaseOverlayVoice(it) }
        }
        val items = mutableListOf<MediaItem>()
        val byClip = mutableListOf<Int>()
        val byItem = mutableListOf<Int>()
        project.clips.forEachIndexed { index, clip ->
            if (clip.isImage) {
                byClip += -1
            } else {
                byClip += items.size
                byItem += index
                val clipping = MediaItem.ClippingConfiguration.Builder()
                if (ClipMath.isFreeze(clip)) {
                    clipping.setStartPositionMs(clip.trimStartMs)
                    clipping.setEndPositionMs(clip.trimStartMs + 120L)
                } else {
                    clipping.setStartPositionMs(clip.trimStartMs)
                    val end = clip.trimStartMs + ClipMath.sourceLenMs(clip)
                    if (end > clip.trimStartMs) clipping.setEndPositionMs(end)
                }
                items += MediaItem.Builder()
                    .setUri(Uri.parse(clip.uri))
                    .setClippingConfiguration(clipping.build())
                    .build()
            }
        }
        itemByClip = byClip
        clipByItem = byItem
        configuredClip = -2
        appliedSpeed = -1f
        activeWindow = null
        handoffClipIndex = -1
        handoffType = null
        transitionClipIndex = -1
        appliedTransitionSpeed = -1f
        appliedTransitionColorEff = null
        appliedTransitionFrameParams = null
        appliedMotionSig = null
        appliedTransitionMotionSig = null
        appliedMotionActive = false
        appliedTransitionMotionActive = false
        // 7.2.3: تعطيل HDR لمحتوى سابق يُصفّر عند التحميل
        mainHdrClipId = null
        transitionHdrClipId = null
        colorEffect.hdrRejected = false
        transitionColorEffect.hdrRejected = false
        appliedLutStrength = null
        appliedTransitionLutStrength = null
        transitionPlayer.stop()
        transitionPlayer.clearMediaItems()
        if (items.isEmpty()) {
            mainPlayer.stop()
            mainPlayer.clearMediaItems()
        } else {
            mainPlayer.setMediaItems(items)
            mainPlayer.prepare()
        }
        posMs = keepPositionMs.coerceIn(0L, maxOf(0L, project.durationMs))
        handler.removeCallbacks(colorRedrawRunnable)
        configureForPosition(force = true)
        // تأثيرات الفيديو على مستوى المشغّل وتبقى عبر تبديل
        // الوسائط، فلا إعادة ضبط قسرية تخنق كل تعديل بنيوي
        refreshColor()
        syncVoices(force = true)
        syncOverlays(force = true)
        // كسب مشروع سابق كان يبقى على المشغّلين حتى أول نبضة
        applyOriginalGain(project)
        onTick(posMs, playing)
    }

    /**
     * مزامنة لون المعاينة مع المقطع عند رأس التشغيل (ذيل ما بعد
     * المقاطع يأخذ لون آخر مقطع كإطاره المجمّد في التصدير، والصورة
     * تعالجها الواجهة فالمشغّل بلا تأثير خلفها). تبديل قائمة
     * التأثيرات عند عبور الهوية فقط؛ تغيّر القيم وحده يمر عبر
     * القيم المتطايرة في الشييدر بلا إعادة تجهيز ولا تقطيع.
     */
    fun refreshColor(force: Boolean = false) {
        val p = project ?: return
        val clip = when {
            p.clips.isEmpty() -> null
            posMs >= p.mainDurationMs -> p.clips.lastOrNull()
            else -> currentClip(p)
        }
        // 7.2.3: تبديل المقطع يصفّر تعطيل HDR السابق
        if (mainHdrClipId != null && mainHdrClipId != clip?.id) {
            mainHdrClipId = null
        }
        // لون/إطار الواردة يُزامن دائماً حتى لو الرئيسي
        // مكسور/HDR: حالة كل مشغّل مستقلة (7.2.3)
        refreshTransitionColor(p)
        if (mainColorBroken) return
        if (mainHdrClipId != null && mainHdrClipId == clip?.id) {
            return
        }
        val eff = if (clip == null || clip.isImage) {
            ColorMath.Effective()
        } else {
            ColorMath.effective(clip.color)
        }
        // إطار المقطع داخل إطار المشروع (2.1) بنفس التأثير:
        // الصورة تعالجها الواجهة بلوحة مؤطرة فالمشغّل خلفها
        // بلا إطار، وذيل ما بعد المقاطع يأخذ إطار آخر مقطع
        // كإطاره المجمّد في التصدير
        val frameParams = if (clip == null || clip.isImage) {
            FrameMath.PreviewParams()
        } else {
            FrameMath.previewParams(p, clip)
        }
        val clipIndex = clip?.let { c ->
            p.clips.indexOfFirst { it.id == c.id }
        } ?: -1
        val motionSig = updateMotion(colorEffect, p, clip, clipIndex)
        val motionChanged = motionSig != appliedMotionSig
        appliedMotionSig = motionSig
        val aspectChanged = appliedFrameParams?.let {
            it.outW * frameParams.outH != frameParams.outW * it.outH ||
                it.active != frameParams.active
        } ?: false
        // فلتر LUT ‏7.2: أطلس بقوة كاملة من نفس جدول .cube
        // (تحميل كسول)؛ القوة uniform فلا أطلس لكل خطوة (7.2.3)
        val lutKey = if (clip == null || clip.isImage) null
            else clip.color?.lutId
        val lutStrength = if (clip == null || clip.isImage) 1f
            else (clip.color?.lutStrength ?: 1f)
                .takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 1f
        val lutChanged = lutKey != appliedLutKey
        val strengthChanged = lutStrength != appliedLutStrength
        val lutBmp = if (!lutChanged) colorEffect.lutBitmap else
            lutKey?.let { id -> LutCatalog.atlasBitmap(context, id) }
        if (lutChanged) appliedLutKey = lutKey
        if (!force && eff == appliedColorEff &&
            frameParams == appliedFrameParams && !motionChanged &&
            !lutChanged && !strengthChanged
        ) return
        appliedColorEff = eff
        appliedFrameParams = frameParams
        appliedLutStrength = lutStrength
        colorEffect.effective = eff
        colorEffect.lutBitmap = lutBmp
        colorEffect.lutStrength = lutStrength
        colorEffect.frameParams = frameParams
        val shouldBeActive = !eff.isIdentity || lutBmp != null ||
            frameParams.active || colorEffect.motionActive
        val motionToggled =
            colorEffect.motionActive != appliedMotionActive
        appliedMotionActive = colorEffect.motionActive
        if (force || aspectChanged || motionToggled || lutChanged ||
            shouldBeActive != colorEffectsActive
        ) {
            if (!applyColorEffects(isMain = true, shouldBeActive)) {
                return
            }
        }
        // متوقفاً لا تمر إطارات جديدة فلا يقرأ الشييدر القيم
        // المتطايرة: سحب منزلق على فيديو متوقف كان بلا أي أثر
        // مرئي حتى التشغيل. بحث بإزاحة 1ms يعيد فك الإطار
        // ورسمه بالقيم الجديدة (مخنوق حتى لا يختنق فك الترميز)
        if (clip != null && !clip.isImage &&
            (!playing || ClipMath.isFreeze(clip))
        ) {
            schedulePausedRedraw()
        }
    }

    /**
     * ضبط قائمة تأثيرات مشغّل واحد (7.2.3): استثناء فوري
     * قبل البسيط يجرّب البسيط في هذا المشغّل وحده ويعيد
     * المحاولة، و«مكسور» فقط إن فشل البسيط نفسه هنا.
     */
    private fun applyColorEffects(
        isMain: Boolean, shouldBeActive: Boolean
    ): Boolean {
        val player = if (isMain) mainPlayer else transitionPlayer
        val effect = if (isMain) colorEffect
            else transitionColorEffect
        fun setActive(active: Boolean) {
            if (isMain) colorEffectsActive = active
            else transitionColorActive = active
        }
        setActive(shouldBeActive)
        return try {
            player.setVideoEffects(
                if (shouldBeActive) listOf(effect) else emptyList()
            )
            true
        } catch (e: Exception) {
            val simple = if (isMain) mainColorSimple
                else transitionColorSimple
            if (!simple && shouldBeActive) {
                if (isMain) mainColorSimple = true
                else transitionColorSimple = true
                effect.simpleMode = true
                try {
                    player.setVideoEffects(emptyList())
                    player.setVideoEffects(listOf(effect))
                    onColorPreviewSimplified()
                    return true
                } catch (ignored: Exception) { }
            }
            if (isMain) {
                mainColorBroken = true
                appliedColorEff = null
                appliedFrameParams = null
            } else {
                transitionColorBroken = true
                appliedTransitionColorEff = null
                appliedTransitionFrameParams = null
            }
            setActive(false)
            try { player.setVideoEffects(emptyList()) }
            catch (ignored: Exception) { }
            onColorPreviewUnavailable()
            false
        }
    }

    /**
     * تحديث بعد تعديل إطار/نسبة مشروع (2.1): قيم الشييدر
     * متطايرة فتكفي المزامنة، وتغيّر النسبة يعيد ضبط
     * التأثيرات داخل [refreshColor] لحجم إخراج جديد.
     */
    fun refreshFrame() = refreshColor()

    /** تحديث بعد تعديل حركة/مؤثر/كي فريم (2.3). */
    fun refreshMotion() = refreshColor()

    /** لون وإطار طبقة الواردة: تأثير GL مستقل بقيم مقطعها. */
    private fun refreshTransitionColor(p: StudioProject) {
        val clip = p.clips.getOrNull(transitionClipIndex)
        // 7.2.3: تبديل واردة يصفّر تعطيل HDR السابق
        if (transitionHdrClipId != null &&
            transitionHdrClipId != clip?.id
        ) {
            transitionHdrClipId = null
        }
        if (transitionColorBroken) return
        if (transitionHdrClipId != null &&
            transitionHdrClipId == clip?.id
        ) return
        val eff = if (clip == null || clip.isImage) {
            ColorMath.Effective()
        } else {
            ColorMath.effective(clip.color)
        }
        val frameParams = if (clip == null || clip.isImage) {
            FrameMath.PreviewParams()
        } else {
            FrameMath.previewParams(p, clip)
        }
        val motionSig = updateMotion(
            transitionColorEffect, p, clip, transitionClipIndex
        )
        val motionChanged = motionSig != appliedTransitionMotionSig
        appliedTransitionMotionSig = motionSig
        val tLutKey = if (clip == null || clip.isImage) null
            else clip.color?.lutId
        val tStrength = if (clip == null || clip.isImage) 1f
            else (clip.color?.lutStrength ?: 1f)
                .takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 1f
        val tLutChanged = tLutKey != appliedTransitionLutKey
        val tStrengthChanged =
            tStrength != appliedTransitionLutStrength
        if (eff == appliedTransitionColorEff &&
            frameParams == appliedTransitionFrameParams &&
            !motionChanged && !tLutChanged && !tStrengthChanged
        ) return
        appliedTransitionLutKey = tLutKey
        appliedTransitionLutStrength = tStrength
        val aspectChanged = appliedTransitionFrameParams?.let {
            it.outW * frameParams.outH != frameParams.outW * it.outH ||
                it.active != frameParams.active
        } ?: false
        appliedTransitionColorEff = eff
        appliedTransitionFrameParams = frameParams
        transitionColorEffect.effective = eff
        transitionColorEffect.lutBitmap =
            tLutKey?.let { id -> LutCatalog.atlasBitmap(context, id) }
        transitionColorEffect.lutStrength = tStrength
        transitionColorEffect.frameParams = frameParams
        val shouldBeActive = !eff.isIdentity || frameParams.active ||
            transitionColorEffect.motionActive ||
            transitionColorEffect.lutBitmap != null
        val motionToggled = transitionColorEffect.motionActive !=
            appliedTransitionMotionActive
        appliedTransitionMotionActive =
            transitionColorEffect.motionActive
        if (aspectChanged || motionToggled || tLutChanged ||
            shouldBeActive != transitionColorActive) {
            applyColorEffects(isMain = false, shouldBeActive)
        }
        // 7.2.3: واردة متوقفة داخل نافذة/تسليم لا تمر عليها
        // إطارات فلا يظهر تغيّر فلترها حتى التشغيل: إعادة
        // رسمها بحثاً ±1ms كالرئيسي
        if (clip != null && !clip.isImage &&
            (!playing || ClipMath.isFreeze(clip)) &&
            transitionColorActive &&
            (activeWindow != null || handoffClipIndex >= 0)
        ) {
            schedulePausedRedraw()
        }
    }

    /**
     * تحديث بعد تعديل انتقال بلا إعادة تحميل. [seekPreview]=false
     * أثناء سحب منزلق المدة/تبديل النوع: تحديث النافذة والطبقة
     * فقط بلا بحث قسري يخنق المعاينة، والانحراف يُصحح في المتابعة.
     */
    fun refreshTransition(seekPreview: Boolean = true) {
        val p = project ?: return
        handoffClipIndex = -1
        handoffType = null
        if (posMs > p.durationMs) posMs = p.durationMs
        activeWindow = TransitionMath.windowAt(p, posMs)
        // سحب مدة يحرّك النافذة عن رأس التشغيل: المقطع الحالي
        // قد يتبدل دون بحث فتبقى صورة الصادرة معروضة في زمن
        // صار للواردة (متوقفاً خصوصاً). إعادة ضبط عند تبدّل
        // المقطع فقط، لا مع كل خطوة منزلق
        val located = if (posMs >= p.mainDurationMs) -1
            else p.locateMain(posMs)?.first ?: -1
        if (seekPreview || located != configuredClip) {
            configureForPosition(force = true)
        } else {
            syncTransitionPlayer(p, force = false)
            applyOriginalGain(p)
        }
        refreshColor()
        syncVoices(force = true)
        applyOriginalGain(p)
        onTick(posMs, playing)
    }

    /** إعادة رسم إطار متوقف بعد تغيّر لون، بخنق 120ms مع ذيل أخير. */
    private fun schedulePausedRedraw() {
        val now = System.currentTimeMillis()
        val elapsed = now - lastColorRedrawAt
        if (elapsed >= 120L) {
            handler.removeCallbacks(colorRedrawRunnable)
            redrawPausedFrame()
        } else {
            handler.removeCallbacks(colorRedrawRunnable)
            handler.postDelayed(colorRedrawRunnable, 120L - elapsed)
        }
    }

    private var transitionRedrawDeltaMs = 1L

    /**
     * هدف بحث إعادة رسم بإزاحة غير صفرية دائماً (7.2.3):
     * عند 0 كانت إزاحة -1 تُقصّ إلى 0 فيبحث لنفس الموضع
     * تماماً ولا يعيد بعض الأجهزة فك الإطار. متناوبة ±1
     * وإن ساوت الهدف الموضع الحالي فالهدف +1.
     */
    private fun redrawSeekTarget(
        currentMs: Long, deltaMs: Long
    ): Long = StudioNav.redrawSeekTarget(currentMs, deltaMs)

    private fun redrawPausedFrame(force: Boolean = false) {
        // تجميد أثناء التشغيل (7.2.3): المشغّل واقف على
        // إطار فلا إطارات تحمل قيم شييدر جديدة؛ إعادة
        // الرسم مسموحة أثناء التشغيل لهذا وحده
        val freezePlaying = playing && project?.let { p ->
            currentClip(p)?.let { ClipMath.isFreeze(it) } == true
        } == true
        if (released || (playing && !force && !freezePlaying)) {
            return
        }
        lastColorRedrawAt = System.currentTimeMillis()
        if (!mainColorBroken && mainPlayer.mediaItemCount > 0 &&
            mainPlayer.playbackState != Player.STATE_IDLE
        ) {
            try {
                redrawDeltaMs = if (redrawDeltaMs > 0L) -1L else 1L
                mainPlayer.seekTo(
                    mainPlayer.currentMediaItemIndex,
                    redrawSeekTarget(
                        mainPlayer.currentPosition, redrawDeltaMs
                    )
                )
            } catch (e: Exception) {
                // إعادة رسم تجميلية: فشلها لا يعطّل المعاينة
            }
        }
        // الواردة المتوقفة تُرسم مع الرئيسي (7.2.3)
        redrawTransitionPausedFrame(force)
    }

    /** إعادة رسم واردة متوقفة داخل نافذة/تسليم بحثاً ±1ms. */
    private fun redrawTransitionPausedFrame(
        force: Boolean = false
    ) {
        val incomingFreeze = playing && project?.let { p ->
            val idx = activeWindow?.let { it.index + 1 }
                ?: handoffClipIndex
            p.clips.getOrNull(idx)?.let {
                ClipMath.isFreeze(it)
            } == true
        } == true
        if (released || (playing && !force && !incomingFreeze)) {
            return
        }
        if (transitionColorBroken) return
        if (activeWindow == null && handoffClipIndex < 0 &&
            !force
        ) return
        if (transitionPlayer.mediaItemCount == 0) return
        if (transitionPlayer.playbackState == Player.STATE_IDLE) {
            return
        }
        try {
            transitionRedrawDeltaMs =
                if (transitionRedrawDeltaMs > 0L) -1L else 1L
            transitionPlayer.seekTo(
                redrawSeekTarget(
                    transitionPlayer.currentPosition,
                    transitionRedrawDeltaMs
                )
            )
        } catch (e: Exception) { }
    }

    /** تحديث خفيف بعد تعديل صوتي فقط (لا يعيد تحميل الفيديو). */
    fun refreshAudio() {
        val p = project ?: return
        val alive = p.audioClips.map { it.id }.toSet()
        voices.keys.filter { it !in alive }.forEach { id ->
            voices.remove(id)?.let { releaseVoice(it) }
        }
        syncVoices(force = true)
        // كتم/مستوى الأصلي يطبق فوراً لا عند نبضة تالية (2.0)
        applyOriginalGain(p)
    }

    fun play() {
        val p = project ?: return
        if (p.clips.isEmpty()) return
        if (posMs >= p.durationMs) posMs = 0L
        if (mainPlayer.playerError != null) mainPlayer.prepare()
        playing = true
        handler.removeCallbacks(colorRedrawRunnable)
        lastTickAt = System.currentTimeMillis()
        configureForPosition(force = true)
        syncVoices(force = true)
        syncOverlays(force = true)
        onTick(posMs, true)
    }

    fun pause() {
        // إيقاف صريح أثناء scrub يلغي الاستئناف التلقائي
        scrubWasPlaying = false
        playing = false
        if (mainPlayer.isPlaying) mainPlayer.pause()
        if (transitionPlayer.isPlaying) transitionPlayer.pause()
        pauseVoices()
        pauseOverlays()
        onTick(posMs, false)
    }

    fun toggle() = if (playing) pause() else play()

    fun seekTo(ms: Long) {
        val p = project ?: return
        posMs = ms.coerceIn(0L, maxOf(0L, p.durationMs))
        configureForPosition(force = true)
        syncVoices(force = true)
        syncOverlays(force = true)
        applyOriginalGain(p)
        onTick(posMs, playing)
    }

    /**
     * بدء تنقّل الشريط (scrub) ‏7.2.3: ساعة المشروع تقف
     * (كانت تكمل أثناء السحب فيقاتل البحثُ التشغيلَ)،
     * والمشغلات تُوقف، ومعاملات البحث تُخفف لأقرب إطار
     * مفتاحي حتى يلحق فك الترميز بالإصبع.
     */
    fun beginScrub() {
        if (scrubbing) return
        scrubbing = true
        scrubWasPlaying = playing
        playing = false
        if (mainPlayer.isPlaying) mainPlayer.pause()
        if (transitionPlayer.isPlaying) transitionPlayer.pause()
        pauseVoices()
        pauseOverlays()
        try {
            mainPlayer.setSeekParameters(SeekParameters.CLOSEST_SYNC)
            transitionPlayer.setSeekParameters(
                SeekParameters.CLOSEST_SYNC
            )
        } catch (e: Exception) { }
        lastTickAt = System.currentTimeMillis()
        onTick(posMs, false)
    }

    /**
     * إنهاء scrub: بحث أخير فوري دقيق عند [finalMs] إن
     * وُجد، واستئناف إن كان يعمل قبل السحب.
     */
    fun endScrub(finalMs: Long? = null) {
        if (!scrubbing) {
            if (finalMs != null) seekTo(finalMs)
            return
        }
        scrubbing = false
        try {
            mainPlayer.setSeekParameters(SeekParameters.DEFAULT)
            transitionPlayer.setSeekParameters(
                SeekParameters.DEFAULT
            )
        } catch (e: Exception) { }
        if (finalMs != null) seekTo(finalMs)
        val resume = scrubWasPlaying
        scrubWasPlaying = false
        if (resume) play() else onTick(posMs, false)
    }

    val isScrubbing: Boolean get() = scrubbing

    /** إعادة مزامنة إطار المعاينة مع الموضع الحالي (بعد تغيير سرعة/منحنى بلا إعادة تحميل). */
    fun refreshPosition() {
        configureForPosition(force = true)
        syncVoices(force = true)
        syncOverlays(force = true)
        onTick(posMs, playing)
    }

    /** تحديث بعد تعديل تراكب فقط (لا يعيد تحميل الرئيسي). */
    fun refreshOverlays() {
        val p = project ?: return
        val alive = p.overlayItems.map { it.id }.toSet()
        overlayVoices.keys.filter { it !in alive }.forEach { id ->
            overlayVoices.remove(id)?.let { releaseOverlayVoice(it) }
        }
        syncOverlays(force = true)
    }

    fun release() {
        released = true
        playing = false
        handler.removeCallbacks(ticker)
        handler.removeCallbacks(colorRedrawRunnable)
        voices.values.forEach { releaseVoice(it) }
        voices.clear()
        overlayVoices.values.forEach { releaseOverlayVoice(it) }
        overlayVoices.clear()
        try { mainEnhancer?.release() } catch (e: Exception) { }
        try { transitionEnhancer?.release() } catch (e: Exception) { }
        mainPlayer.release()
        transitionPlayer.release()
    }

    // ---------- داخلي ----------

    private fun tick() {
        val p = project ?: return
        if (scrubbing) {
            // الساعة واقفة أثناء السحب؛ البحثات المخنوقة
            // وحدها تحرّك الموضع (7.2.3)
            lastTickAt = System.currentTimeMillis()
            lastTickUptimeMs = android.os.SystemClock.uptimeMillis()
            return
        }
        if (playing) {
            val now = System.currentTimeMillis()
            val elapsed = if (lastTickAt > 0L) now - lastTickAt else 0L
            lastTickAt = now
            // تجميد مؤقت للساعة أثناء تخزين المشغّل المؤقت داخل مقطع عادي
            // حتى لا تسبق الساعة الصورةَ والصوت
            val windowNow = TransitionMath.windowAt(p, posMs)
            val incomingClip = windowNow?.let { p.clips.getOrNull(it.index + 1) }
            val buffering = (mainPlayer.playbackState == Player.STATE_BUFFERING &&
                currentClip(p)?.let { !it.isImage && !ClipMath.isFreeze(it) && !it.reversed } == true) ||
                (windowNow != null && incomingClip != null &&
                    !incomingClip.isImage && !ClipMath.isFreeze(incomingClip) &&
                    !incomingClip.reversed &&
                    transitionPlayer.playbackState == Player.STATE_BUFFERING)
            // فيديو PiP نشط يخزّن مؤقتاً: جمّد الساعة معه حتى
            // لا تنفصل طبقته عن الرئيسي ثم تقفز بحثاً
            val overlayBufferingRaw = p.overlayItems.any { item ->
                if (item.kind != "video") return@any false
                val offset = posMs - item.startMs
                if (offset !in 0 until item.durationMs) return@any false
                val voice = overlayVoices[item.id] ?: return@any false
                voice.preparedFor == item.uri &&
                    voice.player.playbackState == Player.STATE_BUFFERING
            }
            // مهلة: PiP عالق في التخزين المؤقت (مصدر تالف/بطيء)
            // كان يجمّد المشروع كله للأبد. بعد 10ث تكمل الساعة
            // ويلحق PiP بتصحيح الانحراف عند جاهزيته
            if (overlayBufferingRaw) {
                if (overlayBufferingSince == 0L) {
                    overlayBufferingSince = now
                }
            } else {
                overlayBufferingSince = 0L
            }
            val overlayBuffering = overlayBufferingRaw &&
                now - overlayBufferingSince < 10_000L
            stalled = buffering || overlayBuffering
            if (buffering || overlayBuffering) {
                // الساعة مجمدة أثناء التخزين المؤقت: ترك الطبقة
                // الأخرى تعمل كان يقدّمها عن الساعة ثم يصححها
                // بحثاً قافزاً. أوقف الكل ويستأنف follow/sync
                // عند الجاهزية
                if (mainPlayer.isPlaying) mainPlayer.pause()
                if (transitionPlayer.isPlaying) transitionPlayer.pause()
                pauseVoices()
                pauseOverlays()
            }
            if (!buffering && !overlayBuffering && elapsed in 1..500L) {
                posMs += elapsed
            }
            if (posMs >= p.durationMs) {
                if (loop && p.durationMs > 0L) {
                    posMs = 0L
                    configureForPosition(force = true)
                    syncVoices(force = true)
                    syncOverlays(force = true)
                } else {
                    posMs = p.durationMs
                    playing = false
                    if (mainPlayer.isPlaying) mainPlayer.pause()
                    pauseVoices()
                    pauseOverlays()
                }
            }
        }
        lastTickUptimeMs = android.os.SystemClock.uptimeMillis()
        updateWindowState(p)
        followPosition(p)
        syncTransitionPlayer(p, force = false)
        refreshColor()
        // تجميد إطار بحركة/مؤثر: المشغّل متوقف على الإطار فلا
        // إطارات جديدة تحمل الوضع المتقدم؛ بحث لنفس الموضع كل
        // نبضة يعيد رسمه بالوضع الحالي
        if (playing && !stalled) {
            val cur = currentClip(p)
            if (cur != null && ClipMath.isFreeze(cur) &&
                MotionMath.isActive(cur)
            ) {
                // يعيد رسم الواردة معه أيضاً
                redrawPausedFrame(force = true)
            } else {
                // واردة تجميد بحركة داخل نافذة: إطارها ثابت
                // فلا وضع متقدم بلا إعادة رسم (7.2.3)
                val incoming = activeWindow?.let {
                    p.clips.getOrNull(it.index + 1)
                } ?: p.clips.getOrNull(handoffClipIndex)
                if (incoming != null &&
                    ClipMath.isFreeze(incoming) &&
                    MotionMath.isActive(incoming)
                ) {
                    redrawTransitionPausedFrame(force = true)
                }
            }
        }
        if (playing) syncVoices(force = false)
        syncOverlays(force = false)
        applyOriginalGain(p)
        onTick(posMs, playing)
    }

    private fun currentClip(p: StudioProject): VideoClip? {
        if (posMs >= p.mainDurationMs) return null
        val loc = p.locateMain(posMs) ?: return null
        return p.clips.getOrNull(loc.first)
    }

    /** ضبط المشغّل على المقطع الحالي عند تغيّره أو بالقوة (بحث/تحميل). */
    private fun configureForPosition(force: Boolean, allowAlreadyThere: Boolean = false) {
        val p = project ?: return
        activeWindow = TransitionMath.windowAt(p, posMs)
        if (posMs >= p.mainDurationMs || p.clips.isEmpty()) {
            // ذيل نص/موسيقى بعد المقاطع: آخر إطار يبقى معروضاً.
            // مع انتقال أخير كان الرئيسي متوقفاً عند نهاية
            // الصادرة (pauseAtEnd) فيظهر إطارها لا إطار آخر
            // مقطع بعد انتهاء التسليم: ابحث لنهاية الأخير
            if (mainPlayer.isPlaying) mainPlayer.pause()
            if (configuredClip != -1) {
                val lastIndex = p.clips.lastIndex
                val last = p.clips.getOrNull(lastIndex)
                val item = itemByClip.getOrNull(lastIndex) ?: -1
                if (last != null && !last.isImage && item >= 0 &&
                    mainPlayer.currentMediaItemIndex != item
                ) {
                    val endOffset = when {
                        ClipMath.isFreeze(last) -> 0L
                        last.reversed -> 0L
                        else -> (ClipMath.projectToSourceMs(
                            last, last.durationMs.toDouble()
                        ).toLong() - 40L).coerceAtLeast(0L)
                    }
                    mainPlayer.seekTo(item, endOffset.coerceAtLeast(0L))
                }
            }
            configuredClip = -1
            syncTransitionPlayer(p, force = true)
            return
        }
        val loc = p.locateMain(posMs) ?: return
        val index = loc.first
        if (!force && index == configuredClip) return
        configuredClip = index
        val clip = p.clips[index]
        val item = itemByClip.getOrNull(index) ?: -1
        // انتقال بعد هذا المقطع: لا تدع قائمة التشغيل تقفز للواردة
        // عند نهايته، فالواردة معروضة بطبقتها والساعة تسلّم الرئيسي
        // إليها عند إزاحتها الصحيحة بعد النافذة
        try {
            mainPlayer.pauseAtEndOfMediaItems =
                TransitionMath.effectiveDurationMs(p, index) > 0L
        } catch (e: Exception) { }
        if (clip.isImage || item < 0) {
            if (mainPlayer.isPlaying) mainPlayer.pause()
            syncTransitionPlayer(p, force = true)
            return
        }
        val sourceOffset = when {
            ClipMath.isFreeze(clip) -> 0L
            clip.reversed -> {
                val d = ClipMath.projectToSourceMs(clip, loc.second.toDouble()).toLong()
                (ClipMath.sourceLenMs(clip) - d).coerceAtLeast(0L)
            }
            else -> ClipMath.projectToSourceMs(clip, loc.second.toDouble()).toLong()
        }
        // انتقال playlist الطبيعي: المشغّل قد يكون على هذا العنصر
        // أصلاً بموضع صحيح، وبحث قسري عند كل حد مقطع كان يسبب
        // BUFFERING وتجميد ساعة/موسيقى عند كل انتقال
        val alreadyThere = allowAlreadyThere && playing &&
            !clip.reversed && !ClipMath.isFreeze(clip) &&
            mainPlayer.currentMediaItemIndex == item &&
            mainPlayer.playbackState != Player.STATE_IDLE &&
            mainPlayer.playbackState != Player.STATE_ENDED &&
            abs(mainPlayer.currentPosition - sourceOffset) <= 450L
        if (!alreadyThere) {
            mainPlayer.seekTo(item, sourceOffset.coerceAtLeast(0L))
        }
        if (clip.isImage || ClipMath.isFreeze(clip) || clip.reversed || !playing) {
            if (mainPlayer.isPlaying) mainPlayer.pause()
        } else {
            applySpeed(clip, loc.second)
            mainPlayer.play()
        }
        syncTransitionPlayer(p, force = true)
    }

    /** متابعة مستمرة داخل المقطع: سرعة منحنى، عكس خطوي، تصحيح انحراف. */
    private fun followPosition(p: StudioProject) {
        if (posMs >= p.mainDurationMs || p.clips.isEmpty()) {
            if (configuredClip != -1) configureForPosition(force = true)
            return
        }
        val loc = p.locateMain(posMs) ?: return
        if (loc.first != configuredClip) {
            configureForPosition(force = true, allowAlreadyThere = true)
            return
        }
        val clip = p.clips[loc.first]
        if (clip.isImage || ClipMath.isFreeze(clip)) return
        val item = itemByClip.getOrNull(loc.first) ?: -1
        if (item < 0) return
        if (clip.reversed) {
            // معاينة عكس خطوية صامتة: بحث كل نبضة لإطار المصدر الصحيح
            if (playing) {
                val d = ClipMath.projectToSourceMs(clip, loc.second.toDouble()).toLong()
                val sourceOffset = (ClipMath.sourceLenMs(clip) - d).coerceAtLeast(0L)
                mainPlayer.seekTo(item, sourceOffset)
            }
            return
        }
        if (!playing) return
        if (mainPlayer.playbackState == Player.STATE_ENDED) {
            // انتهت قائمة المشغّل قبل ساعة المشروع (انحراف): أعد الضبط
            configureForPosition(force = true)
            return
        }
        applySpeed(clip, loc.second)
        if (!mainPlayer.isPlaying &&
            mainPlayer.playbackState != Player.STATE_BUFFERING
        ) {
            mainPlayer.play()
        }
        // انحراف المشغّل عن ساعة المشروع (تخزين/انتقال): صحّح عند حدّ واضح
        val playerItem = mainPlayer.currentMediaItemIndex
        val playerClip = clipByItem.getOrNull(playerItem)
        if (playerClip == loc.first) {
            val playerOffset = ClipMath.sourceToProjectMs(
                clip, mainPlayer.currentPosition.coerceAtLeast(0L).toDouble()
            ).toLong()
            if (abs(playerOffset - loc.second) > 450L &&
                mainPlayer.playbackState == Player.STATE_READY
            ) {
                val d = ClipMath.projectToSourceMs(clip, loc.second.toDouble()).toLong()
                mainPlayer.seekTo(item, d.coerceAtLeast(0L))
            }
        } else if (mainPlayer.playbackState == Player.STATE_READY) {
            // المشغّل سبق الساعة لعنصر تالٍ قرب حد المقطع: لا تسحبه
            // عودة، الساعة تعبر الحد بعد أقل من 450ms وتلحق به
            val remaining = clip.durationMs - loc.second
            if (!(playerClip == loc.first + 1 && remaining <= 450L)) {
                configureForPosition(force = true)
            }
        }
    }

    private fun applySpeed(clip: VideoClip, offsetMs: Long) {
        val speed = ClipMath.speedAtProjectOffset(clip, offsetMs)
        if (abs(speed - appliedSpeed) > 0.01f) {
            appliedSpeed = speed
            // نغمة ثابتة 1: atempo المعاينة المقابل (حفظ نغمة كالتصدير)
            mainPlayer.playbackParameters = PlaybackParameters(speed, 1f)
        }
    }

    private fun applyOriginalGain(p: StudioProject) {
        val gains = TransitionMath.originalGainsAt(p, posMs)
        var mainGain = gains.first.second
        var transitionGain = gains.second.second
        if (handoffClipIndex >= 0 && activeWindow == null) {
            // أثناء التسليم الواردة ما زالت بصوت طبقتها حتى يجهز
            // الرئيسي عليها، وإلا صمت قصير أو صوت مزدوج
            transitionGain = mainGain
            mainGain = 0f
        }
        mainPlayer.volume = minOf(mainGain, 1f)
        mainEnhancer = applyBoost(mainPlayer.audioSessionId, mainGain, mainEnhancer)
        transitionPlayer.volume = minOf(transitionGain, 1f)
        transitionEnhancer = applyBoost(
            transitionPlayer.audioSessionId, transitionGain, transitionEnhancer
        )
    }

    /** تتبع دخول/خروج نافذة الانتقال وبدء التسليم بعدها. */
    private fun updateWindowState(p: StudioProject) {
        val previous = activeWindow
        val now = TransitionMath.windowAt(p, posMs)
        activeWindow = now
        if (previous != null && now == null &&
            posMs >= previous.endMs && posMs < previous.endMs + 1200L &&
            previous.index + 1 < p.clips.size
        ) {
            handoffClipIndex = previous.index + 1
            handoffType = previous.type
            handoffUntilMs = previous.endMs + 1500L
        }
        if (handoffClipIndex >= 0) {
            val clip = p.clips.getOrNull(handoffClipIndex)
            val item = itemByClip.getOrNull(handoffClipIndex) ?: -1
            val mainReady = when {
                clip == null -> true
                clip.isImage -> true
                // واردة استُهلكت كلها في النافذة (أو ذيل بعد
                // نهاية المقاطع): لا تسليم لها، والرئيسي على
                // المقطع التالي/آخر إطار. بلا هذا كانت طبقتها
                // المنتهية تحجب التالي وتكتم صوته حتى 1.5ث
                posMs >= p.clipStartMs(handoffClipIndex) +
                    clip.durationMs -> true
                posMs >= handoffUntilMs -> true
                item < 0 -> true
                mainPlayer.currentMediaItemIndex != item -> false
                mainPlayer.playbackState != Player.STATE_READY -> false
                else -> {
                    val expected = posMs - p.clipStartMs(handoffClipIndex)
                    val playerOffset = if (ClipMath.isFreeze(clip)) {
                        expected
                    } else {
                        ClipMath.sourceToProjectMs(
                            clip,
                            mainPlayer.currentPosition.coerceAtLeast(0L).toDouble()
                        ).toLong()
                    }
                    kotlin.math.abs(playerOffset - expected) <= 450L
                }
            }
            if (mainReady) {
                handoffClipIndex = -1
                handoffType = null
                if (transitionPlayer.isPlaying) transitionPlayer.pause()
            }
        }
    }

    /**
     * مزامنة مشغّل الواردة: تجهيز مسبق قبل النافذة، تشغيل متزامن
     * داخلها (سرعة/منحنى/عكس خطوي/تجميد/صورة بلا مشغّل)،
     * واستمرار أثناء التسليم حتى يجهز الرئيسي.
     */
    private fun syncTransitionPlayer(p: StudioProject, force: Boolean) {
        val window = activeWindow
        // تجهيز مسبق: أقرب نافذة قادمة خلال ثانيتين
        var targetIndex = -1
        var targetOffsetMs = 0L
        var inWindow = false
        if (window != null) {
            targetIndex = window.index + 1
            targetOffsetMs = posMs - window.startMs
            inWindow = true
        } else if (handoffClipIndex >= 0) {
            targetIndex = handoffClipIndex
            targetOffsetMs = posMs - p.clipStartMs(handoffClipIndex)
            inWindow = true
        } else {
            val eff = TransitionMath.effectiveDurations(p)
            val starts = TransitionMath.clipStartsMs(p)
            for (i in eff.indices) {
                if (eff[i] <= 0L) continue
                val start = starts[i + 1]
                if (start in posMs..posMs + 2000L) {
                    targetIndex = i + 1
                    targetOffsetMs = 0L
                    break
                }
            }
        }
        if (targetIndex < 0 || targetIndex >= p.clips.size) {
            if (transitionPlayer.isPlaying) transitionPlayer.pause()
            return
        }
        val clip = p.clips[targetIndex]
        if (clip.isImage) {
            if (transitionPlayer.isPlaying) transitionPlayer.pause()
            transitionClipIndex = targetIndex
            return
        }
        if (transitionClipIndex != targetIndex) {
            transitionClipIndex = targetIndex
            appliedTransitionSpeed = -1f
            appliedTransitionColorEff = null
            val clipping = MediaItem.ClippingConfiguration.Builder()
            if (ClipMath.isFreeze(clip)) {
                clipping.setStartPositionMs(clip.trimStartMs)
                clipping.setEndPositionMs(clip.trimStartMs + 120L)
            } else {
                clipping.setStartPositionMs(clip.trimStartMs)
                val end = clip.trimStartMs + ClipMath.sourceLenMs(clip)
                if (end > clip.trimStartMs) clipping.setEndPositionMs(end)
            }
            transitionPlayer.setMediaItem(
                MediaItem.Builder()
                    .setUri(android.net.Uri.parse(clip.uri))
                    .setClippingConfiguration(clipping.build())
                    .build()
            )
            transitionPlayer.prepare()
            refreshTransitionColor(p)
        }
        val sourceOffset = when {
            ClipMath.isFreeze(clip) -> 0L
            clip.reversed -> {
                val d = ClipMath.projectToSourceMs(
                    clip, targetOffsetMs.toDouble()
                ).toLong()
                (ClipMath.sourceLenMs(clip) - d).coerceAtLeast(0L)
            }
            else -> ClipMath.projectToSourceMs(
                clip, targetOffsetMs.toDouble()
            ).toLong()
        }
        val drift = kotlin.math.abs(
            transitionPlayer.currentPosition - sourceOffset
        )
        if (force || clip.reversed && playing && inWindow || drift > 450L) {
            if (transitionPlayer.playbackState != Player.STATE_IDLE) {
                transitionPlayer.seekTo(sourceOffset.coerceAtLeast(0L))
            }
        }
        if (!inWindow || !playing || ClipMath.isFreeze(clip) || clip.reversed) {
            if (transitionPlayer.isPlaying) transitionPlayer.pause()
        } else {
            val speed = ClipMath.speedAtProjectOffset(clip, targetOffsetMs)
            if (kotlin.math.abs(speed - appliedTransitionSpeed) > 0.01f) {
                appliedTransitionSpeed = speed
                transitionPlayer.playbackParameters =
                    PlaybackParameters(speed, 1f)
            }
            if (!transitionPlayer.isPlaying &&
                transitionPlayer.playbackState != Player.STATE_BUFFERING
            ) {
                transitionPlayer.play()
            }
        }
    }

    private fun syncVoices(force: Boolean) {
        if (stalled && !force) return
        val p = project ?: return
        // سقف مشغلات مجهّزة كالتراكب: كل كتلة صوت كانت
        // ExoPlayer مجهّزاً ولو بعد ساعة، فعشرات الأخذات
        // تستنزف فكّاكات الجهاز. المرشحة: داخل النافذة أو
        // تبدأ خلال 2.5ث، النشطة أولاً ثم الأقرب بدءاً،
        // بسقف 8 (التصدير يخلط الكل دائماً)
        val candidates = p.audioClips.filter { clip ->
            posMs in clip.startMs - 2500L..clip.endMs
        }.sortedWith(
            compareByDescending<AudioClip> {
                posMs in it.startMs..it.endMs
            }.thenBy { it.startMs }
        ).take(8)
        val candidateIds = candidates.map { it.id }.toSet()
        voices.keys.filter { it !in candidateIds }.forEach { id ->
            voices.remove(id)?.let { releaseVoice(it) }
        }
        for (clip in candidates) {
            val voice = voices.getOrPut(clip.id) {
                val player = ExoPlayer.Builder(context).build()
                val holder = AudioVoice(player)
                player.addListener(object : Player.Listener {
                    override fun onPlayerError(error: PlaybackException) {
                        if (player.isPlaying) player.pause()
                        // خطأ مصدر الموسيقى/التعليق كان صامتاً
                        // (2.6): كتلة بلا صوت بلا أي إشارة
                        // فيظن المستخدم أن المستوى/الكتم السبب،
                        // والتصدير يفشل لاحقاً. تنبيه مرة لكل
                        // مصدر كفيديو التراكب
                        if (holder.errorReportedFor != holder.preparedFor) {
                            holder.errorReportedFor = holder.preparedFor
                            onError(
                                "تعذّرت معاينة كتلة صوت: " +
                                    error.errorCodeName +
                                    " — تحقق من ملفها أو استبدلها"
                            )
                        }
                    }
                })
                holder
            }
            // بلا قص في المشغّل: القص يُحاكى بالموضع/الإيقاف حتى لا يعاد
            // تجهيز المشغّل مع كل حركة سحب لحواف الكتلة.
            if (voice.preparedFor != clip.uri) {
                voice.preparedFor = clip.uri
                voice.player.setMediaItem(MediaItem.fromUri(Uri.parse(clip.uri)))
                voice.player.prepare()
            }
            val offset = posMs - clip.startMs
            val inside = offset in 0..clip.durationMs
            if (!inside || !playing) {
                if (voice.player.isPlaying) voice.player.pause()
                if (force && inside &&
                    abs(voice.player.currentPosition - (clip.trimStartMs + offset)) > 50L
                ) {
                    voice.player.seekTo(clip.trimStartMs + offset)
                }
                continue
            }
            val expected = clip.trimStartMs + offset
            val drift = abs(voice.player.currentPosition - expected)
            if (drift > 300L) voice.player.seekTo(expected)
            if (!voice.player.isPlaying) voice.player.play()
            val gain = if (clip.id == mutedAudioId) 0f
                else AudioMath.audioGainAt(clip, posMs)
            voice.player.volume = minOf(gain, 1f)
            voice.enhancer = applyBoost(voice.player.audioSessionId, gain, voice.enhancer)
        }
    }

    /**
     * مزامنة مشغلات PiP مع ساعة المشروع: تجهيز مسبق قبل
     * البداية بثانيتين ونصف، تشغيل متزامن داخل النافذة مع
     * تصحيح انحراف >300ms، مستوى/كتم/رفع فوق 100% أفضل
     * جهد، وشييدر كروما/قناع بقيم متطايرة. سقف ستة مشغلات
     * مجهّزة (النشطة ثم الأقرب بدءاً) حتى لا تستنزف كتل
     * كثيرة فكّاكات الجهاز؛ البعيدة تُحرّر وتُجهّز عند قربها.
     */
    private fun syncOverlays(force: Boolean) {
        if (released) return
        val p = project ?: return
        val videos = p.overlayItems.filter { it.kind == "video" }
        // كتلة تبدّل نوعها من فيديو (تراجع/استبدال) أو حُذفت:
        // مشغّلها كان يكمل صوتاً شبحياً لأن التقليم بالمعرّف
        // وحده لا يراها، والعودة المبكرة عند غياب الفيديوهات
        // كانت تتركه يعمل للأبد
        val videoIds = videos.map { it.id }.toSet()
        overlayVoices.keys.filter { it !in videoIds }.forEach { id ->
            overlayVoices.remove(id)?.let { releaseOverlayVoice(it) }
        }
        if (videos.isEmpty()) return
        val layerIndex = p.overlayItems.withIndex()
            .associate { it.value.id to it.index }
        val candidates = videos.filter { item ->
            posMs in item.startMs - 2500L until item.endMs
        }.sortedWith(
            compareByDescending<OverlayItem> {
                posMs in it.startMs until it.endMs
            }.thenByDescending {
                // النشطة: الطبقة العليا أولى بالمشغّل من السفلى
                if (posMs in it.startMs until it.endMs) {
                    layerIndex[it.id] ?: 0
                } else 0
            }.thenBy { it.startMs }
        ).take(6).map { it.id }.toSet()
        // سقف ستة مجهّزة فعلاً: البحث المتكرر كان يراكم
        // مشغلات متوقفة فوق السقف محتفظة بفكّاكاتها
        val neededNew = candidates.count { it !in overlayVoices }
        if (overlayVoices.size + neededNew > 6) {
            val excess = overlayVoices.keys
                .filter { it !in candidates }
                .sortedByDescending { id ->
                    val item = videos.firstOrNull { it.id == id }
                    if (item == null) Long.MAX_VALUE
                    else maxOf(
                        item.startMs - posMs, posMs - item.endMs
                    )
                }
            var toRelease = overlayVoices.size + neededNew - 6
            for (id in excess) {
                if (toRelease <= 0) break
                overlayVoices.remove(id)
                    ?.let { releaseOverlayVoice(it) }
                toRelease--
            }
        }
        for (item in videos) {
            if (item.id !in candidates) {
                val voice = overlayVoices[item.id]
                if (voice != null) {
                    if (voice.player.isPlaying) voice.player.pause()
                    // بعيدة جداً عن رأس التشغيل: حرّر فكّاكها
                    if (item.startMs > posMs + 15000L ||
                        item.endMs < posMs - 15000L
                    ) {
                        overlayVoices.remove(item.id)
                            ?.let { releaseOverlayVoice(it) }
                    }
                }
                continue
            }
            val voice = overlayVoices.getOrPut(item.id) {
                val player = ExoPlayer.Builder(context).build()
                val holder = OverlayVoice(player)
                player.addListener(object : Player.Listener {
                    override fun onPlayerError(error: PlaybackException) {
                        val frameProcessorError =
                            error.errorCode ==
                                PlaybackException
                                    .ERROR_CODE_VIDEO_FRAME_PROCESSING_FAILED ||
                                error.errorCode ==
                                PlaybackException
                                    .ERROR_CODE_VIDEO_FRAME_PROCESSOR_INIT_FAILED
                        if (frameProcessorError && holder.effectsActive &&
                            !overlayEffectsBroken
                        ) {
                            // فشل GL: عطّل معاينة الكروما/القناع
                            // للجلسة واعرض PiP كما هو (التصدير
                            // يطبّق دائماً) بدل قتل المعاينة
                            overlayEffectsBroken = true
                            overlayVoices.values.forEach { v ->
                                v.effectsActive = false
                                v.appliedParams = null
                                try {
                                    v.player.setVideoEffects(emptyList())
                                } catch (e: Exception) { }
                            }
                            try { player.prepare() } catch (e: Exception) { }
                            onOverlayPreviewUnavailable()
                            return
                        }
                        if (player.isPlaying) player.pause()
                        // خطأ مصدر PiP كان صامتاً: طبقة فارغة بلا
                        // أي إشارة، والتصدير سيفشل لاحقاً بلا سبب
                        // مفهوم. تنبيه مرة واحدة لكل مشغّل
                        if (!holder.errorReported) {
                            holder.errorReported = true
                            onError(
                                "تعذّرت معاينة فيديو التراكب: " +
                                    error.errorCodeName
                            )
                        }
                    }
                })
                holder
            }
            if (voice.preparedFor != item.uri) {
                voice.preparedFor = item.uri
                voice.player.setMediaItem(
                    MediaItem.fromUri(Uri.parse(item.uri))
                )
                voice.player.prepare()
            }
            // شييدر كروما/قناع: تبديل القائمة عند عبور الهوية
            // فقط، والقيم نفسها متطايرة تُقرأ كل إطار
            val params = OverlayPreviewEffect.paramsOf(item)
            if (params != voice.appliedParams) {
                voice.appliedParams = params
                voice.effect.params = params
                val shouldBeActive = !params.isIdentity &&
                    !overlayEffectsBroken
                if (shouldBeActive != voice.effectsActive) {
                    voice.effectsActive = shouldBeActive
                    try {
                        voice.player.setVideoEffects(
                            if (shouldBeActive) listOf(voice.effect)
                            else emptyList()
                        )
                    } catch (e: Exception) {
                        overlayEffectsBroken = true
                        voice.effectsActive = false
                        try {
                            voice.player.setVideoEffects(emptyList())
                        } catch (ignored: Exception) { }
                        onOverlayPreviewUnavailable()
                    }
                }
                if (!playing && voice.effectsActive) {
                    voice.effectRedrawPending = true
                }
            }
            // متوقفاً لا تمر إطارات فلا يقرأ الشييدر القيم
            // الجديدة: بحث لنفس الموضع يعيد رسم الإطار، مخنوقاً
            // حتى لا يختنق فك الترميز مع كل خطوة منزلق، مع
            // ذيل أخير يرسم القيمة النهائية
            if (voice.effectRedrawPending && !playing &&
                voice.effectsActive &&
                voice.player.playbackState != Player.STATE_IDLE
            ) {
                val nowMs = System.currentTimeMillis()
                if (nowMs - voice.lastEffectSeekAt >= 120L) {
                    voice.lastEffectSeekAt = nowMs
                    voice.effectRedrawPending = false
                    try {
                        voice.player.seekTo(voice.player.currentPosition)
                    } catch (e: Exception) { }
                }
            }
            val offset = posMs - item.startMs
            val inside = offset in 0 until item.durationMs
            val expected = item.trimStartMs + offset.coerceAtLeast(0L)
            if (!inside || !playing || stalled) {
                if (voice.player.isPlaying) voice.player.pause()
                // تجهيز مسبق: ابحث لبداية القص قبل الدخول حتى
                // لا يبدأ PiP من صفر مصدره ثم يقفز
                val seekTarget = if (inside) expected
                    else item.trimStartMs
                if ((force || offset < 0L) &&
                    abs(voice.player.currentPosition - seekTarget) > 50L &&
                    voice.player.playbackState != Player.STATE_IDLE &&
                    voice.player.playbackState != Player.STATE_BUFFERING &&
                    voice.player.playbackState != Player.STATE_ENDED
                ) {
                    voice.player.seekTo(seekTarget)
                }
                continue
            }
            if (voice.player.playbackState == Player.STATE_ENDED) {
                // مصدر أقصر من الكتلة: آخر إطار يبقى كما في
                // التصدير. play() هنا كان يعيد PiP من أوله
                // بصوت وصورة في حلقة قافزة حتى نهاية الكتلة
                continue
            }
            if (abs(voice.player.currentPosition - expected) > 300L &&
                voice.player.playbackState == Player.STATE_READY
            ) {
                voice.player.seekTo(expected)
            }
            if (!voice.player.isPlaying &&
                voice.player.playbackState != Player.STATE_BUFFERING
            ) {
                voice.player.play()
            }
            val gain = if (item.muted || !item.hasAudio) 0f else item.volume
            voice.player.volume = minOf(gain, 1f)
            voice.enhancer = applyBoost(
                voice.player.audioSessionId, gain, voice.enhancer
            )
        }
    }

    private fun pauseOverlays() {
        overlayVoices.values.forEach {
            if (it.player.isPlaying) it.player.pause()
        }
    }

    private fun releaseOverlayVoice(voice: OverlayVoice) {
        try { voice.enhancer?.release() } catch (e: Exception) { }
        voice.player.release()
    }

    private fun pauseVoices() {
        voices.values.forEach { if (it.player.isPlaying) it.player.pause() }
    }

    private fun releaseVoice(voice: AudioVoice) {
        try { voice.enhancer?.release() } catch (e: Exception) { }
        voice.player.release()
    }

    /** رفع فوق 100% عبر LoudnessEnhancer (أفضل جهد؛ الفشل صامت وآمن). */
    private fun applyBoost(
        sessionId: Int, gain: Float, existing: LoudnessEnhancer?
    ): LoudnessEnhancer? {
        if (sessionId == C.AUDIO_SESSION_ID_UNSET || sessionId == 0) return existing
        return try {
            val enhancer = existing ?: LoudnessEnhancer(sessionId).apply { enabled = true }
            val boostMb = if (gain > 1f) {
                (2000.0 * log10(gain.toDouble())).toInt().coerceIn(0, 900)
            } else 0
            if (enhancer.targetGain.toInt() != boostMb) enhancer.setTargetGain(boostMb)
            enhancer
        } catch (e: Exception) {
            existing
        }
    }
}
