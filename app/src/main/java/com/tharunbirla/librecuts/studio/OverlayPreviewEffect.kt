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
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/**
 * معاينة كروما/قناع فيديو PiP عبر Media3 video effects:
 * شييدر GL ينفّذ صيغ OverlayMath نفسها (مسافة RGB للكروما،
 * وألفا قناع مستطيل/دائرة/خطي بتمويه حافة) فيكتب الألفا،
 * وTextureView الشفاف يركّبها فوق الرئيسي. القيم تُحدّث في
 * [params] أثناء سحب المنزلقات وتُقرأ كل إطار بلا إعادة
 * تجهيز. بلا كروما/قناع يزيل المحرك التأثير كلياً؛ وإن فشل
 * خط أنابيب GL على الجهاز يعطّله للجلسة مع تنبيه ويبقى
 * التصدير مطبّقاً دائماً (colorkey/geq).
 * ملحوظة إحداثيات: vTexSamplingCoord أصلها أسفل-يسار في GL،
 * فتُقلب v حتى يطابق القناعُ الخطي اتجاهَ التصدير والمعاينة.
 */
class OverlayPreviewEffect : GlEffect {

    data class Params(
        val chromaEnabled: Boolean = false,
        val chromaR: Float = 0f,
        val chromaG: Float = 0.78f,
        val chromaB: Float = 0.33f,
        val chromaSimilarity: Float = 0.2f,
        val chromaBlend: Float = 0.125f,
        val maskType: Int = 0, // 0 none | 1 rect | 2 circle | 3 linear
        val maskHalf: Float = 0.5f,
        val maskFeather: Float = 0.1f,
        val maskCos: Float = 1f,
        val maskSin: Float = 0f,
        val maskPos: Float = 0.5f,
        // قصّ التراكب: منطقة المصدر المعروضة (u0,v0,u1,v1)
        val cropU0: Float = 0f,
        val cropV0: Float = 0f,
        val cropU1: Float = 1f,
        val cropV1: Float = 1f
    ) {
        // القصّ وحده لا يحتاج شييدراً: تحويل TextureView يقصّ،
        // والشييدر يحتاج مستطيل القصّ فقط لحساب إحداثيات
        // القناع داخل المنطقة المعروضة
        val isIdentity: Boolean
            get() = !chromaEnabled && maskType == 0
    }

    @Volatile
    var params: Params = Params()

    override fun toGlShaderProgram(
        context: Context, useHdr: Boolean
    ): GlShaderProgram {
        if (useHdr) {
            throw VideoFrameProcessingException(
                "معاينة الكروما/القناع غير متاحة لمحتوى HDR"
            )
        }
        return try {
            OverlayShaderProgram(this)
        } catch (e: Exception) {
            throw VideoFrameProcessingException(e)
        }
    }

    override fun isNoOp(inputWidth: Int, inputHeight: Int): Boolean =
        params.isIdentity

    private class OverlayShaderProgram(
        private val effect: OverlayPreviewEffect
    ) : BaseGlShaderProgram(false, 1) {

        private val glProgram = GlProgram(VERTEX_SHADER, FRAGMENT_SHADER)
        private var inputWidth = 1
        private var inputHeight = 1

        override fun configure(inputWidth: Int, inputHeight: Int): Size {
            this.inputWidth = max(1, inputWidth)
            this.inputHeight = max(1, inputHeight)
            // سقف مخرج GL: PiP ‏4K صغير على الشاشة كان يمرّ
            // بشييدر على دقته الكاملة كل إطار
            val cap = 1920f
            val scale = minOf(
                1f, cap / max(this.inputWidth, this.inputHeight)
            )
            return Size(
                max(2, (this.inputWidth * scale).toInt()),
                max(2, (this.inputHeight * scale).toInt())
            )
        }

        override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
            val p = effect.params
            try {
                glProgram.use()
                glProgram.setSamplerTexIdUniform("uTexSampler", inputTexId, 0)
                glProgram.setBufferAttribute(
                    "aFramePosition", GlUtil.getNormalizedCoordinateBounds(), 4
                )
                val identity = GlUtil.create4x4IdentityMatrix()
                glProgram.setFloatsUniform("uTransformationMatrix", identity)
                glProgram.setFloatsUniform("uTexTransformationMatrix", identity)
                glProgram.setFloatsUniform(
                    "uChromaColor",
                    floatArrayOf(p.chromaR, p.chromaG, p.chromaB)
                )
                glProgram.setFloatUniform(
                    "uChromaEnabled", if (p.chromaEnabled) 1f else 0f
                )
                glProgram.setFloatUniform("uSimilarity", p.chromaSimilarity)
                glProgram.setFloatUniform("uBlend", p.chromaBlend)
                glProgram.setFloatUniform("uMaskType", p.maskType.toFloat())
                glProgram.setFloatUniform("uMaskHalf", p.maskHalf)
                glProgram.setFloatUniform("uMaskFeather", p.maskFeather)
                glProgram.setFloatsUniform(
                    "uMaskDir", floatArrayOf(p.maskCos, p.maskSin)
                )
                glProgram.setFloatUniform("uMaskPos", p.maskPos)
                glProgram.setFloatsUniform(
                    "uCropRect",
                    floatArrayOf(p.cropU0, p.cropV0, p.cropU1, p.cropV1)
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
                glProgram.delete()
            } catch (e: Exception) {
                throw VideoFrameProcessingException(e)
            } finally {
                super.release()
            }
        }
    }

    companion object {
        /** بارامترات شييدر من كتلة تراكب (نفس خرائط OverlayMath). */
        fun paramsOf(item: OverlayItem): Params {
            val rad = Math.toRadians(item.maskAngleDeg.toDouble())
            return Params(
                chromaEnabled = item.chromaEnabled,
                chromaR = ((item.chromaColor shr 16) and 0xFF) / 255f,
                chromaG = ((item.chromaColor shr 8) and 0xFF) / 255f,
                chromaB = (item.chromaColor and 0xFF) / 255f,
                chromaSimilarity =
                    OverlayMath.chromaSimilarity(item.chromaTolerance)
                        .toFloat(),
                chromaBlend =
                    OverlayMath.chromaBlend(item.chromaSoftness).toFloat(),
                maskType = when (item.maskType) {
                    "rect" -> 1
                    "circle" -> 2
                    "linear" -> 3
                    else -> 0
                },
                maskHalf = item.maskSize / 2f,
                maskFeather = item.maskFeather,
                maskCos = cos(rad).toFloat(),
                maskSin = sin(rad).toFloat(),
                maskPos = item.maskPos,
                cropU0 = item.cropLeft,
                cropV0 = item.cropTop,
                cropU1 = 1f - item.cropRight,
                cropV1 = 1f - item.cropBottom
            )
        }

        private const val VERTEX_SHADER = """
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

        // نسخة GLSL من OverlayMath.chromaAlpha/maskAlphaAt.
        // v تُقلب لأن أصل إحداثيات GL أسفل-يسار والقناع
        // الخطي/القصّ معرّفان من أعلى-يسار كالتصدير
        private const val FRAGMENT_SHADER = """
            #version 100
            precision mediump float;
            uniform sampler2D uTexSampler;
            uniform vec3 uChromaColor;
            uniform float uChromaEnabled;
            uniform float uSimilarity;
            uniform float uBlend;
            uniform float uMaskType;
            uniform float uMaskHalf;
            uniform float uMaskFeather;
            uniform vec2 uMaskDir;
            uniform float uMaskPos;
            uniform vec4 uCropRect;
            varying vec2 vTexSamplingCoord;

            float ramp(float signedDist) {
              if (uMaskFeather <= 0.001) {
                return signedDist >= 0.0 ? 1.0 : 0.0;
              }
              return clamp(0.5 + signedDist / (2.0 * uMaskFeather), 0.0, 1.0);
            }

            void main() {
              vec2 srcUv = vec2(vTexSamplingCoord.x,
                                1.0 - vTexSamplingCoord.y);
              vec4 color = texture2D(uTexSampler, vTexSamplingCoord);
              vec2 uv = (srcUv - uCropRect.xy)
                / max(uCropRect.zw - uCropRect.xy, vec2(0.001));
              float alpha = color.a;
              if (uChromaEnabled > 0.5) {
                float dist = distance(color.rgb, uChromaColor)
                  / 1.7320508;
                float factor;
                if (dist <= uSimilarity) {
                  factor = 0.0;
                } else if (uBlend <= 0.001) {
                  factor = 1.0;
                } else {
                  factor = clamp((dist - uSimilarity) / uBlend, 0.0, 1.0);
                }
                alpha *= factor;
              }
              if (uMaskType > 0.5 && uMaskType < 1.5) {
                float dist = max(abs(uv.x - 0.5), abs(uv.y - 0.5))
                  / uMaskHalf;
                alpha *= ramp(1.0 - dist);
              } else if (uMaskType > 1.5 && uMaskType < 2.5) {
                vec2 d = (uv - vec2(0.5)) / uMaskHalf;
                alpha *= ramp(1.0 - length(d));
              } else if (uMaskType > 2.5) {
                float d = dot(uv - vec2(0.5), uMaskDir) + 0.5;
                alpha *= ramp(uMaskPos - d);
              }
              // سطح أندرويد مضروب الألفا مسبقاً: لون مستقيم
              // مع ألفا جزئية كان يفتّح حواف الكروما/القناع
              gl_FragColor = vec4(color.rgb * alpha, alpha);
            }
        """
    }
}
