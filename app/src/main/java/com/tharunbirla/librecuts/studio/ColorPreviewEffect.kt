@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package com.tharunbirla.librecuts.studio

import android.content.Context
import android.opengl.GLES20
import androidx.media3.common.VideoFrameProcessingException
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.Size
import androidx.media3.effect.BaseGlShaderProgram
import androidx.media3.effect.GlEffect
import androidx.media3.effect.GlShaderProgram
import kotlin.math.max

/**
 * معاينة لونية حية عبر Media3 video effects: شييدر GL واحد ينفّذ
 * صيغة [ColorMath.apply] نفسها التي يولّد منها التصدير جدول LUT،
 * فتتطابق المعاينة والتصدير حسابياً. القيم تُحدّث في [effective]
 * أثناء سحب المنزلقات وتُقرأ كل إطار بلا إعادة تجهيز المشغّل،
 * فلا تقطيع. عند غياب أي أثر يزيل [PreviewEngine] التأثير كلياً
 * ويعود لمسار العرض المباشر، وإن فشل خط أنابيب GL على الجهاز
 * يعطّله نهائياً للجلسة مع تنبيه (التصدير يطبّق اللون دائماً).
 * الحدة/التمويه تقريب جيران في الشييدر مقابل unsharp/boxblur
 * في التصدير — حدّ مُعلن.
 * الحركة والمؤثرات (2.3): نفس الشييدر يطبّق وضع الكاميرا/
 * الكي فريم (عكس تحويل حول المركز) ومؤثراً مرئياً بصيغ
 * MotionMath نفسها في تعبيرات تصدير FFmpeg، والوضع يُحسب
 * كل إطار من مرساة ساعة المشروع فلا تقطيع ولا إعادة تجهيز.
 * تقريبات معلنة في اللوحة: حبيبات/ضبابية حركة/توهج/خطوط.
 * الإطار (2.1): نفس الشييدر يضع المقطع داخل إطار المشروع
 * بمعاملات [FrameMath.PreviewParams] (ملاءمة وقصّ وتدوير
 * وقلب وتقويم وخلفية هوامش صلبة/تدرج/تمويه حي من المقطع
 * نفسه) وحجم إخراج بنسبة الإطار، فتتغير النسبة فوراً في
 * المعاينة كما في التصدير. نصف قطر تمويه الخلفية تقريبي
 * بين المعاينة والتصدير — حدّ مُعلن.
 */
class ColorPreviewEffect : GlEffect {

    @Volatile
    var effective: ColorMath.Effective = ColorMath.Effective()

    /** أطلس LUT ‏7.2 (1089×33) من نفس جدول .cube التصدير، بقوة كاملة دائماً. */
    @Volatile
    var lutBitmap: android.graphics.Bitmap? = null

    /**
     * قوة LUT ‏7.2.3: uniform في الشييدرين يُمزج به ناتج
     * الجدول مع الأصل، بدل خبز القوة في الأطلس وتوليد
     * أطلس جديد مع كل خطوة منزلق. الأطلس بقوة كاملة ثابت
     * لكل فلتر، والقوة قيمة متطايرة كقيم التدرج.
     */
    @Volatile
    var lutStrength: Float = 1f

    /**
     * 7.2.3: رُفض هذا التأثير لمحتوى HDR في آخر محاولة
     * إنشاء برنامج. المحرك يقرأها عند خطأ معالج الإطارات
     * فيعطّل اللون لهذا المحتوى فقط، لا كفشل GL للجلسة.
     */
    @Volatile
    var hdrRejected: Boolean = false

    /**
     * وضع بسيط (2.7): شييدر تدرّج لوني فقط. الشييدر الكامل
     * (لون+إطار+حركة+مؤثرات مركّبة) قد يفشل تجميعه/تنفيذه
     * على GPU هاتف فكانت الفلاتر تموت كل الجلسة؛ البسيط
     * يُبقي الفلتر مرئياً فوراً والتصدير كامل دائماً.
     */
    @Volatile
    var simpleMode: Boolean = false

    /** معاملات إطار المقطع الحالي داخل إطار المشروع (2.1). */
    @Volatile
    var frameParams: FrameMath.PreviewParams = FrameMath.PreviewParams()

    // حالة حركة 2.3: لقطة مقطع وبدايته على الخط الزمني ومرساة
    // ساعة مشروع (موضع + uptime + تشغيل) يحدّثها المحرك كل
    // نبضة، والشييدر يستقرئ بين النبضات فيتحرك الوضع كل إطار
    @Volatile
    var motionClip: VideoClip? = null
    @Volatile
    var motionClipStartMs: Long = 0L
    @Volatile
    var anchorPosMs: Long = 0L
    @Volatile
    var anchorUptimeMs: Long = 0L
    @Volatile
    var anchorPlaying: Boolean = false
    /** لون خلفية الوضع الصلب (أسود أو خلفية إطار صلبة). */
    @Volatile
    var poseBgColor: Int = 0xFF000000.toInt()

    val motionActive: Boolean
        get() = motionClip?.let { MotionMath.isActive(it) } == true

    override fun toGlShaderProgram(
        context: Context, useHdr: Boolean
    ): GlShaderProgram {
        if (useHdr) {
            // محتوى HDR: لا شييدر SDR فوقه؛ الخطأ يجعل المحرك
            // يعطّل المعاينة اللونية لهذا المحتوى فقط ويعرض
            // الأصل كما هو، وhdrRejected تميّزه عن فشل GL
            hdrRejected = true
            throw VideoFrameProcessingException(
                "المعاينة اللونية غير متاحة لمحتوى HDR"
            )
        }
        hdrRejected = false
        return try {
            ColorShaderProgram(this, simpleMode)
        } catch (e: Exception) {
            // فشل تجميع الشييدر على الجهاز: بنوع خطأ المعالجة حتى
            // يعطّل المحرك المعاينة اللونية وحدها لا المعاينة كلها
            throw VideoFrameProcessingException(e)
        }
    }

    override fun isNoOp(inputWidth: Int, inputHeight: Int): Boolean =
        effective.isIdentity && lutBitmap == null &&
            !frameParams.active && !motionActive

    private class ColorShaderProgram(
        private val effect: ColorPreviewEffect,
        private val simple: Boolean = false
    ) : BaseGlShaderProgram(false, 1) {

        private val glProgram = GlProgram(
            VERTEX_SHADER,
            if (simple) SIMPLE_FRAGMENT_SHADER else FRAGMENT_SHADER
        )
        private var inputWidth = 1
        private var inputHeight = 1
        private var lutTexId = 0
        private var uploadedLut: android.graphics.Bitmap? = null

        private fun ensureLutTexture() {
            val bmp = effect.lutBitmap
            if (bmp === uploadedLut) return
            uploadedLut = bmp
            if (lutTexId != 0) {
                GLES20.glDeleteTextures(1, intArrayOf(lutTexId), 0)
                lutTexId = 0
            }
            if (bmp == null) return
            val ids = IntArray(1)
            GLES20.glGenTextures(1, ids, 0)
            lutTexId = ids[0]
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, lutTexId)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,
                GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,
                GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,
                GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,
                GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
            android.opengl.GLUtils.texImage2D(
                GLES20.GL_TEXTURE_2D, 0, bmp, 0)
        }

        override fun configure(inputWidth: Int, inputHeight: Int): Size {
            this.inputWidth = max(1, inputWidth)
            this.inputHeight = max(1, inputHeight)
            if (simple) return Size(this.inputWidth, this.inputHeight)
            val params = effect.frameParams
            if (!params.active) {
                // حركة/مؤثر فقط على مصدر 4K/8K: إخراج بحجم
                // المصدر كان شييدر مؤثرات (توهج 9 عيّنات
                // مركّبة) على ملايين البكسلات كل إطار. سقف
                // الضلع الطويل 1920 كنسبة الإطار، بلا تغيير
                // نسبة العرض
                if (!effect.motionActive) {
                    return Size(this.inputWidth, this.inputHeight)
                }
                val longSide = max(this.inputWidth, this.inputHeight)
                if (longSide <= 1920) {
                    return Size(this.inputWidth, this.inputHeight)
                }
                val k = 1920f / longSide
                return Size(
                    even((this.inputWidth * k).toInt()),
                    even((this.inputHeight * k).toInt())
                )
            }
            // إخراج بنسبة إطار المشروع: الضلع الأطول من المصدر
            // بسقف 1920 حتى لا تكبر ذاكرة المعالجة بلا فائدة
            // مرئية على شاشة هاتف
            val aspect = params.outW.toFloat() / max(1, params.outH)
            val longSide = max(this.inputWidth, this.inputHeight)
                .coerceIn(320, 1920)
            return if (aspect >= 1f) {
                Size(longSide, even((longSide / aspect).toInt()))
            } else {
                Size(even((longSide * aspect).toInt()), longSide)
            }
        }

        private fun even(v: Int): Int = max(2, (v + 1) / 2 * 2)

        private fun rgb(argb: Int): FloatArray = floatArrayOf(
            ((argb ushr 16) and 0xFF) / 255f,
            ((argb ushr 8) and 0xFF) / 255f,
            (argb and 0xFF) / 255f
        )

        override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
            val eff = effect.effective
            try {
                glProgram.use()
                glProgram.setSamplerTexIdUniform("uTexSampler", inputTexId, 0)
                ensureLutTexture()
                // 7.2.2: LUT في الشييدرين معاً؛ البسيط كان بلا
                // LUT فاختفت فلاتر LUT كلياً على جهاز فشل فيه
                // الشييدر الكامل ودخل الوضع البسيط (OPPO)
                glProgram.setSamplerTexIdUniform(
                    "uLutTex", lutTexId, 1)
                glProgram.setFloatUniform(
                    "uLutOn", if (lutTexId != 0) 1f else 0f)
                glProgram.setFloatUniform(
                    "uLutStrength",
                    effect.lutStrength.takeIf { it.isFinite() }
                        ?.coerceIn(0f, 1f) ?: 1f)
                glProgram.setBufferAttribute(
                    "aFramePosition", GlUtil.getNormalizedCoordinateBounds(), 4
                )
                val identity = GlUtil.create4x4IdentityMatrix()
                glProgram.setFloatsUniform("uTransformationMatrix", identity)
                glProgram.setFloatsUniform("uTexTransformationMatrix", identity)
                if (simple) {
                    glProgram.setFloatUniform("uBrightness", eff.brightness)
                    glProgram.setFloatUniform("uContrast", eff.contrast)
                    glProgram.setFloatUniform("uSaturation", eff.saturation)
                    glProgram.setFloatUniform("uTemperature", eff.temperature)
                    glProgram.setFloatUniform("uTint", eff.tint)
                    glProgram.setFloatUniform("uShadows", eff.shadows)
                    glProgram.setFloatUniform("uHighlights", eff.highlights)
                    glProgram.setFloatUniform("uFade", eff.fade)
                    glProgram.setFloatUniform("uHueDeg", eff.hueDeg)
                    glProgram.setFloatsUniform("uShadowTint",
                        floatArrayOf(eff.shadowR, eff.shadowG, eff.shadowB))
                    glProgram.setFloatsUniform("uHighlightTint",
                        floatArrayOf(eff.highlightR, eff.highlightG, eff.highlightB))
                    glProgram.bindAttributesAndUniforms()
                    GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
                    GlUtil.checkGlError()
                    return
                }
                glProgram.setFloatsUniform(
                    "uTexelSize",
                    floatArrayOf(1f / inputWidth, 1f / inputHeight)
                )
                // نصف قطر التمويه بالبكسل متناسب مع الارتفاع كالتصدير
                // سقف 16 كسقف نصف قطر التصدير: مصدر 8K كان يموّه
                // المعاينة بضعف أثر التصدير نسبياً
                val blurTexels = if (eff.blur > 0.001f) {
                    (eff.blur * inputHeight / 180f).coerceIn(1f, 16f)
                } else 1f
                glProgram.setFloatUniform("uBlurTexels", blurTexels)
                glProgram.setFloatUniform("uBlur", eff.blur)
                glProgram.setFloatUniform("uSharpness", eff.sharpness)
                glProgram.setFloatUniform("uBrightness", eff.brightness)
                glProgram.setFloatUniform("uContrast", eff.contrast)
                glProgram.setFloatUniform("uSaturation", eff.saturation)
                glProgram.setFloatUniform("uTemperature", eff.temperature)
                glProgram.setFloatUniform("uTint", eff.tint)
                glProgram.setFloatUniform("uShadows", eff.shadows)
                glProgram.setFloatUniform("uHighlights", eff.highlights)
                glProgram.setFloatUniform("uFade", eff.fade)
                glProgram.setFloatUniform("uHueDeg", eff.hueDeg)
                glProgram.setFloatsUniform(
                    "uShadowTint",
                    floatArrayOf(eff.shadowR, eff.shadowG, eff.shadowB)
                )
                glProgram.setFloatsUniform(
                    "uHighlightTint",
                    floatArrayOf(eff.highlightR, eff.highlightG, eff.highlightB)
                )
                val fp = effect.frameParams
                glProgram.setFloatsUniform(
                    "uRect",
                    floatArrayOf(fp.rectX, fp.rectY, fp.rectW, fp.rectH)
                )
                glProgram.setFloatsUniform(
                    "uFillRect",
                    floatArrayOf(fp.fillX, fp.fillY, fp.fillW, fp.fillH)
                )
                glProgram.setFloatUniform("uBgMode", fp.bgMode.toFloat())
                glProgram.setFloatsUniform("uSolidColor", rgb(fp.solidColor))
                glProgram.setFloatsUniform("uGradTop", rgb(fp.gradientTop))
                glProgram.setFloatsUniform(
                    "uGradBottom", rgb(fp.gradientBottom)
                )
                glProgram.setFloatsUniform(
                    "uCrop",
                    floatArrayOf(
                        fp.cropLeft, fp.cropTop, fp.cropRight, fp.cropBottom
                    )
                )
                glProgram.setFloatUniform(
                    "uRotation", fp.rotation90.toFloat()
                )
                glProgram.setFloatsUniform(
                    "uFlip",
                    floatArrayOf(
                        if (fp.flipH) 1f else 0f,
                        if (fp.flipV) 1f else 0f
                    )
                )
                glProgram.setFloatsUniform(
                    "uStraighten",
                    floatArrayOf(
                        fp.straightenRad, fp.straightenScale, fp.rectAspect
                    )
                )
                // وضع/مؤثر 2.3 من مرساة ساعة المشروع
                val mClip = effect.motionClip
                val nowUp = android.os.SystemClock.uptimeMillis()
                val posNow = effect.anchorPosMs +
                    if (effect.anchorPlaying) {
                        (nowUp - effect.anchorUptimeMs).coerceAtLeast(0L)
                    } else 0L
                val offsetMs = if (mClip == null) 0L else
                    (posNow - effect.motionClipStartMs)
                        .coerceIn(0L, max(0L, mClip.durationMs))
                val pose = if (mClip == null) {
                    MotionMath.Pose()
                } else {
                    MotionMath.poseAt(mClip, offsetMs)
                }
                glProgram.setFloatsUniform(
                    "uPose",
                    floatArrayOf(
                        pose.xFrac, pose.yFrac, pose.scale,
                        Math.toRadians(pose.rotationDeg.toDouble())
                            .toFloat()
                    )
                )
                glProgram.setFloatUniform("uOpacity", pose.opacity)
                glProgram.setFloatsUniform(
                    "uPoseBg", rgb(effect.poseBgColor)
                )
                val effectId = if (mClip == null) 0 else
                    EFFECT_IDS[MotionMath.effectById(
                        mClip.motion?.effect
                    ).id] ?: 0
                glProgram.setFloatUniform(
                    "uEffectId", effectId.toFloat()
                )
                glProgram.setFloatUniform(
                    "uEffectStrength",
                    mClip?.motion?.effectStrength
                        ?.takeIf { it.isFinite() }
                        ?.coerceIn(0f, 1f) ?: 0f
                )
                glProgram.setFloatUniform(
                    "uTime", offsetMs / 1000f
                )
                glProgram.setFloatUniform(
                    "uFlash",
                    if (mClip == null) 0f
                    else MotionMath.flashAmount(mClip, offsetMs)
                )
                val outW = if (fp.active) fp.outW else inputWidth
                val outH = if (fp.active) fp.outH else inputHeight
                glProgram.setFloatsUniform(
                    "uOutSize",
                    floatArrayOf(
                        max(2, outW).toFloat(), max(2, outH).toFloat()
                    )
                )
                glProgram.bindAttributesAndUniforms()
                GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
                GlUtil.checkGlError()
            } catch (e: Exception) {
                throw VideoFrameProcessingException(e)
            }
        }

        override fun release() {
            try {
                // 7.2.3: نسيج LUT كان يبقى بلا حذف عند تحرير
                // البرنامج (تبديل بسيط/كامل أو إزالة التأثير)
                if (lutTexId != 0) {
                    GLES20.glDeleteTextures(
                        1, intArrayOf(lutTexId), 0)
                    lutTexId = 0
                    uploadedLut = null
                }
                glProgram.delete()
            } catch (e: Exception) {
                throw VideoFrameProcessingException(e)
            } finally {
                // بلا finally كان فشل الحذف يترك موارد القاعدة مسربة
                super.release()
            }
        }
    }

    companion object {
        /** أرقام المؤثرات في الشييدر (ترتيب MotionMath.EFFECTS). */
        val EFFECT_IDS = mapOf(
            "none" to 0, "shake" to 1, "flash" to 2,
            "motion_blur" to 3, "grain" to 4, "old_lines" to 5,
            "glow" to 6, "ghost" to 7, "mirror" to 8,
            "split" to 9, "wave" to 10
        )

        // Vertex قياسي كOverlayPreviewEffect: إحداثيات نسيج
        // 0..1 أصلها أسفل-يسار. (مراجعة 2.1: كود إطار
        // fragment كان ملصقاً هنا فلا يُجمَّع الشييدر أصلاً
        // وتموت معاينة الفلاتر والإطار معاً على الهاتف)
        internal const val VERTEX_SHADER = """
            #version 100
            attribute vec4 aFramePosition;
            uniform mat4 uTransformationMatrix;
            uniform mat4 uTexTransformationMatrix;
            varying vec2 vTexSamplingCoord;
            void main() {
              gl_Position = uTransformationMatrix * aFramePosition;
              vec4 texturePosition = vec4(aFramePosition.x * 0.5 + 0.5,
                                          aFramePosition.y * 0.5 + 0.5, 0.0, 1.0);
              vTexSamplingCoord = (uTexTransformationMatrix * texturePosition).xy;
            }
        """

        // نسخة GLSL من ColorMath.apply حرفياً (نفس الترتيب والثوابت)
        // ثم وضع المقطع داخل إطار المشروع بمعاملات FrameMath:
        // عكس ترتيب التصدير (قلب ثم تدوير ربعي ثم قصّ) وإحداثيات
        // صورة أصلها أعلى-يسار. mediump لأن highp في fragment
        // اختياري في GLES2 وبعض الأجهزة يفشل تجميعه
        internal const val FRAGMENT_SHADER = """
            #version 100
            precision mediump float;
            uniform sampler2D uTexSampler;
            uniform sampler2D uLutTex;
            uniform float uLutOn;
            uniform float uLutStrength;
            uniform vec2 uTexelSize;
            uniform float uBlurTexels;
            uniform float uBlur;
            uniform float uSharpness;
            uniform float uBrightness;
            uniform float uContrast;
            uniform float uSaturation;
            uniform float uTemperature;
            uniform float uTint;
            uniform float uShadows;
            uniform float uHighlights;
            uniform float uFade;
            uniform float uHueDeg;
            uniform vec3 uShadowTint;
            uniform vec3 uHighlightTint;
            uniform vec4 uRect;
            uniform vec4 uFillRect;
            uniform float uBgMode;
            uniform vec3 uSolidColor;
            uniform vec3 uGradTop;
            uniform vec3 uGradBottom;
            uniform vec4 uCrop;
            uniform float uRotation;
            uniform vec2 uFlip;
            uniform vec3 uStraighten;
            uniform vec4 uPose;
            uniform float uOpacity;
            uniform vec3 uPoseBg;
            uniform float uEffectId;
            uniform float uEffectStrength;
            uniform float uTime;
            uniform float uFlash;
            uniform vec2 uOutSize;
            varying vec2 vTexSamplingCoord;

            float luma(vec3 c) {
              return 0.2126 * c.r + 0.7152 * c.g + 0.0722 * c.b;
            }

            // جدول .cube نفسه في التصدير (lut3d): أطلس شرائح
            // أزرق 33، عيّنتان ومزج بين الشريحتين = استيفاء ثلاثي
            vec3 applyLut(vec3 c) {
              if (uLutOn < 0.5) return c;
              float n = 32.0;
              vec3 x = clamp(c, 0.0, 1.0) * n;
              float b0 = floor(x.b);
              float bf = x.b - b0;
              float b1 = min(b0 + 1.0, n);
              vec2 uv0 = vec2(
                (b0 * 33.0 + x.r + 0.5) / 1089.0,
                (x.g + 0.5) / 33.0);
              vec2 uv1 = vec2(
                (b1 * 33.0 + x.r + 0.5) / 1089.0,
                (x.g + 0.5) / 33.0);
              vec3 lut = mix(texture2D(uLutTex, uv0).rgb,
                         texture2D(uLutTex, uv1).rgb, bf);
              return mix(c, lut, uLutStrength);
            }

            vec3 grade(vec3 cIn) {
              vec3 c = applyLut(cIn);
              c.r *= 1.0 + 0.25 * uTemperature + 0.12 * uTint;
              c.g *= 1.0 - 0.18 * uTint;
              c.b *= 1.0 - 0.25 * uTemperature + 0.12 * uTint;
              c += uBrightness * 0.35;
              c = (c - 0.5) * (1.0 + uContrast * 0.9) + 0.5;
              float y = luma(c);
              float lift = uShadows * 0.35 * (1.0 - y) * (1.0 - y)
                         + uHighlights * 0.35 * y * y;
              c += lift;
              y = luma(c);
              c = vec3(y) + (c - vec3(y)) * (1.0 + uSaturation);
              if (abs(uHueDeg) > 0.01) {
                float rad = uHueDeg * 3.14159265 / 180.0;
                float co = cos(rad);
                float si = sin(rad);
                vec3 n;
                n.r = c.r * (0.213 + co * 0.787 - si * 0.213)
                    + c.g * (0.715 - co * 0.715 - si * 0.715)
                    + c.b * (0.072 - co * 0.072 + si * 0.928);
                n.g = c.r * (0.213 - co * 0.213 + si * 0.143)
                    + c.g * (0.715 + co * 0.285 + si * 0.140)
                    + c.b * (0.072 - co * 0.072 - si * 0.283);
                n.b = c.r * (0.213 - co * 0.213 - si * 0.787)
                    + c.g * (0.715 - co * 0.715 + si * 0.715)
                    + c.b * (0.072 + co * 0.928 + si * 0.072);
                c = n;
              }
              y = luma(c);
              c += uShadowTint * (1.0 - y) * (1.0 - y)
                 + uHighlightTint * y * y;
              c = c * (1.0 - uFade * 0.45) + uFade * 0.18;
              return clamp(c, 0.0, 1.0);
            }

            vec2 undoTransform(vec2 local) {
              vec2 q = local;
              if (uFlip.x > 0.5) q.x = 1.0 - q.x;
              if (uFlip.y > 0.5) q.y = 1.0 - q.y;
              vec2 r = q;
              if (uRotation > 2.5) r = vec2(1.0 - q.y, q.x);
              else if (uRotation > 1.5) r = vec2(1.0 - q.x, 1.0 - q.y);
              else if (uRotation > 0.5) r = vec2(q.y, 1.0 - q.x);
              return vec2(
                uCrop.x + r.x * (1.0 - uCrop.x - uCrop.z),
                uCrop.y + r.y * (1.0 - uCrop.y - uCrop.w)
              );
            }

            vec2 toTex(vec2 imageUv) {
              return vec2(imageUv.x, 1.0 - imageUv.y);
            }

            // عيّنة خلفية مموهة بإحداثيات محلية مقصوصة على
            // منطقة القصّ: إزاحات بفضاء المصدر كانت تتسرب
            // لما قصّه المستخدم خارج الصورة عند قصّ شديد
            vec3 sampleBgLocal(vec2 local) {
              vec2 clamped = clamp(local, 0.0, 1.0);
              return grade(texture2D(
                uTexSampler, toTex(undoTransform(clamped))).rgb);
            }

            // الإطار المؤلَّف (لون + إطار 2.1) عند نقطة إخراج p
            vec3 composed(vec2 p) {
              vec2 local = (p - uRect.xy) / uRect.zw;
              // عكس التقويم: تدوير عكسي حول المركز في فضاء
              // متناسب مع أبعاد المستطيل، وقسمة على التكبير
              // التعويضي نفسه في التصدير
              vec2 d = (local - 0.5) * vec2(uStraighten.z, 1.0);
              float co = cos(uStraighten.x);
              float si = sin(uStraighten.x);
              vec2 rd = vec2(
                co * d.x + si * d.y, -si * d.x + co * d.y
              ) / uStraighten.y;
              vec2 local2 = 0.5 + rd / vec2(uStraighten.z, 1.0);
              vec3 c;
              if (local2.x >= 0.0 && local2.x <= 1.0 &&
                  local2.y >= 0.0 && local2.y <= 1.0) {
                vec2 tex = toTex(undoTransform(local2));
                c = grade(texture2D(uTexSampler, tex).rgb);
                if (uBlur > 0.001 || uSharpness > 0.001) {
                  vec2 dd = uTexelSize * uBlurTexels;
                  // جيران داخل منطقة القصّ فقط (y النسيج مقلوب)
                  vec2 lo = vec2(uCrop.x, uCrop.w);
                  vec2 hi = vec2(1.0 - uCrop.z, 1.0 - uCrop.y);
                  vec3 avg = (
                    grade(texture2D(uTexSampler,
                      clamp(tex + vec2(dd.x, 0.0), lo, hi)).rgb) +
                    grade(texture2D(uTexSampler,
                      clamp(tex - vec2(dd.x, 0.0), lo, hi)).rgb) +
                    grade(texture2D(uTexSampler,
                      clamp(tex + vec2(0.0, dd.y), lo, hi)).rgb) +
                    grade(texture2D(uTexSampler,
                      clamp(tex - vec2(0.0, dd.y), lo, hi)).rgb)
                  ) * 0.25;
                  if (uBlur > 0.001) c += (avg - c) * (uBlur * 0.85);
                  if (uSharpness > 0.001) c += (c - avg) * (uSharpness * 1.6);
                }
              } else if (uBgMode > 1.5) {
                c = mix(uGradTop, uGradBottom, clamp(p.y, 0.0, 1.0));
              } else if (uBgMode > 0.5) {
                vec2 fillLocal = (p - uFillRect.xy) / uFillRect.zw;
                float r = 0.04;
                vec3 sum = sampleBgLocal(fillLocal)
                  + sampleBgLocal(fillLocal + vec2(r, 0.0))
                  + sampleBgLocal(fillLocal - vec2(r, 0.0))
                  + sampleBgLocal(fillLocal + vec2(0.0, r))
                  + sampleBgLocal(fillLocal - vec2(0.0, r))
                  + sampleBgLocal(fillLocal + vec2(r, r))
                  + sampleBgLocal(fillLocal + vec2(r, -r))
                  + sampleBgLocal(fillLocal + vec2(-r, r))
                  + sampleBgLocal(fillLocal + vec2(-r, -r));
                c = sum / 9.0 * 0.85;
              } else {
                c = uSolidColor;
              }
              return clamp(c, 0.0, 1.0);
            }

            float hash12(vec2 p) {
              vec3 p3 = fract(vec3(p.xyx) * 0.1031);
              p3 += dot(p3, p3.yzx + 33.33);
              return fract((p3.x + p3.y) * p3.z);
            }

            // مؤثر مرئي 2.3 بصيغ MotionMath/تصدير FFmpeg نفسها
            // (التقريبي منها معلن في اللوحة)
            vec3 effectSample(vec2 q) {
              float s = uEffectStrength;
              if (uEffectId < 0.5 || s < 0.001) return composed(q);
              if (uEffectId < 1.5) {
                // اهتزاز: في الوضع نفسه لا هنا
                return composed(q);
              } else if (uEffectId < 2.5) {
                return clamp(composed(q) + uFlash, 0.0, 1.0);
              } else if (uEffectId < 3.5) {
                // ضبابية حركة تقريبية: عيّنات أفقية متتابعة
                float dx = 0.012 * s;
                vec3 sum = composed(q)
                  + composed(clamp(q + vec2(dx, 0.0), 0.0, 1.0))
                  + composed(clamp(q - vec2(dx, 0.0), 0.0, 1.0))
                  + composed(clamp(q + vec2(dx * 2.0, 0.0), 0.0, 1.0))
                  + composed(clamp(q - vec2(dx * 2.0, 0.0), 0.0, 1.0));
                return sum / 5.0;
              } else if (uEffectId < 4.5) {
                float n = hash12(floor(q * uOutSize)
                  + vec2(fract(uTime * 13.7) * 371.0));
                return clamp(
                  composed(q) + (n - 0.5) * 0.35 * s, 0.0, 1.0);
              } else if (uEffectId < 5.5) {
                vec3 c = composed(q);
                float row = floor(q.y * uOutSize.y);
                float dark = 1.0 - 0.55 * s
                  * step(mod(row, 3.0), 0.5);
                float bandC = fract(uTime * 0.25);
                float band = 0.128 * s * exp(
                  -pow((q.y - bandC) / 0.03, 2.0));
                return clamp(c * dark + band, 0.0, 1.0);
              } else if (uEffectId < 6.5) {
                vec3 c = composed(q);
                float r = 0.008 + 0.02 * s;
                vec2 d = vec2(r * uOutSize.y / uOutSize.x, r);
                vec3 avg = (
                  composed(clamp(q + vec2(d.x, 0.0), 0.0, 1.0)) +
                  composed(clamp(q - vec2(d.x, 0.0), 0.0, 1.0)) +
                  composed(clamp(q + vec2(0.0, d.y), 0.0, 1.0)) +
                  composed(clamp(q - vec2(0.0, d.y), 0.0, 1.0)) +
                  composed(clamp(q + d, 0.0, 1.0)) +
                  composed(clamp(q - d, 0.0, 1.0)) +
                  composed(clamp(q + vec2(d.x, -d.y), 0.0, 1.0)) +
                  composed(clamp(q + vec2(-d.x, d.y), 0.0, 1.0))
                ) / 8.0;
                vec3 screened = 1.0 - (1.0 - c) * (1.0 - avg);
                return mix(c, screened, 0.65 * s);
              } else if (uEffectId < 7.5) {
                vec3 c = composed(q);
                float dx = 0.04 * s;
                if (q.x < dx) return c;
                vec3 ghost = composed(vec2(q.x - dx, q.y));
                return mix(c, ghost, 0.45 * s);
              } else if (uEffectId < 8.5) {
                vec2 q2 = q;
                if (q.x >= 0.5) q2.x = 1.0 - q.x;
                return mix(composed(q), composed(q2), s);
              } else if (uEffectId < 9.5) {
                vec2 q2 = vec2(fract(q.x * 2.0), q.y);
                return mix(composed(q), composed(q2), s);
              } else {
                float amp = 0.033 * s * uOutSize.y / uOutSize.x;
                vec2 q2 = q;
                q2.x += amp * sin(
                  q.y * uOutSize.y / 24.0 + 6.2831853 * uTime);
                return composed(clamp(q2, 0.0, 1.0));
              }
            }

            void main() {
              vec2 p = vec2(
                vTexSamplingCoord.x, 1.0 - vTexSamplingCoord.y
              );
              // عكس وضع الكاميرا/الكي فريم حول مركزه في فضاء
              // متناسب مع نسبة الإخراج
              float aspect = uOutSize.x / uOutSize.y;
              vec2 d = (p - uPose.xy) * vec2(aspect, 1.0);
              float co = cos(uPose.w);
              float si = sin(uPose.w);
              vec2 rd = vec2(
                co * d.x + si * d.y, -si * d.x + co * d.y
              ) / max(uPose.z, 0.01);
              vec2 q = 0.5 + rd / vec2(aspect, 1.0);
              vec3 c;
              if (q.x < 0.0 || q.x > 1.0 || q.y < 0.0 || q.y > 1.0) {
                c = uPoseBg;
              } else {
                c = mix(uPoseBg, effectSample(q), uOpacity);
              }
              gl_FragColor = vec4(clamp(c, 0.0, 1.0), 1.0);
            }
        """
        // تدرّج لوني فقط (2.7): نفس grade بلا إطار/حركة/مؤثر
        internal const val SIMPLE_FRAGMENT_SHADER = """
            #version 100
            precision mediump float;
            uniform sampler2D uTexSampler;
            uniform sampler2D uLutTex;
            uniform float uLutOn;
            uniform float uLutStrength;
            uniform float uBrightness;
            uniform float uContrast;
            uniform float uSaturation;
            uniform float uTemperature;
            uniform float uTint;
            uniform float uShadows;
            uniform float uHighlights;
            uniform float uFade;
            uniform float uHueDeg;
            uniform vec3 uShadowTint;
            uniform vec3 uHighlightTint;
            varying vec2 vTexSamplingCoord;
            float luma(vec3 c) {
              return 0.2126 * c.r + 0.7152 * c.g + 0.0722 * c.b;
            }
            // 7.2.2: نفس applyLut في الشييدر الكامل حرفياً؛
            // غيابه هنا كان سبب اختفاء فلاتر LUT على الجهاز
            vec3 applyLut(vec3 c) {
              if (uLutOn < 0.5) return c;
              float n = 32.0;
              vec3 x = clamp(c, 0.0, 1.0) * n;
              float b0 = floor(x.b);
              float bf = x.b - b0;
              float b1 = min(b0 + 1.0, n);
              vec2 uv0 = vec2(
                (b0 * 33.0 + x.r + 0.5) / 1089.0,
                (x.g + 0.5) / 33.0);
              vec2 uv1 = vec2(
                (b1 * 33.0 + x.r + 0.5) / 1089.0,
                (x.g + 0.5) / 33.0);
              vec3 lut = mix(texture2D(uLutTex, uv0).rgb,
                         texture2D(uLutTex, uv1).rgb, bf);
              return mix(c, lut, uLutStrength);
            }
            void main() {
              vec3 c = applyLut(
                texture2D(uTexSampler, vTexSamplingCoord).rgb);
              c.r *= 1.0 + 0.25 * uTemperature + 0.12 * uTint;
              c.g *= 1.0 - 0.18 * uTint;
              c.b *= 1.0 - 0.25 * uTemperature + 0.12 * uTint;
              c += uBrightness * 0.35;
              c = (c - 0.5) * (1.0 + uContrast * 0.9) + 0.5;
              float y = luma(c);
              c += uShadows * 0.35 * (1.0 - y) * (1.0 - y)
                 + uHighlights * 0.35 * y * y;
              y = luma(c);
              c = vec3(y) + (c - vec3(y)) * (1.0 + uSaturation);
              if (abs(uHueDeg) > 0.01) {
                float rad = uHueDeg * 3.14159265 / 180.0;
                float co = cos(rad);
                float si = sin(rad);
                vec3 n;
                n.r = c.r * (0.213 + co * 0.787 - si * 0.213)
                    + c.g * (0.715 - co * 0.715 - si * 0.715)
                    + c.b * (0.072 - co * 0.072 + si * 0.928);
                n.g = c.r * (0.213 - co * 0.213 + si * 0.143)
                    + c.g * (0.715 + co * 0.285 + si * 0.140)
                    + c.b * (0.072 - co * 0.072 - si * 0.283);
                n.b = c.r * (0.213 - co * 0.213 - si * 0.787)
                    + c.g * (0.715 - co * 0.715 + si * 0.715)
                    + c.b * (0.072 + co * 0.928 + si * 0.072);
                c = n;
              }
              y = luma(c);
              c += uShadowTint * (1.0 - y) * (1.0 - y)
                 + uHighlightTint * y * y;
              c = c * (1.0 - uFade * 0.45) + uFade * 0.18;
              gl_FragColor = vec4(clamp(c, 0.0, 1.0), 1.0);
            }
        """

    }
}
