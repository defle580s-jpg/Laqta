package com.tharunbirla.librecuts.studio

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import java.io.File
import java.io.FileOutputStream
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * رسم الملصقات المدمجة (أشكال/أسهم/قلوب/نجوم/فقاعات/إطارات)
 * بأندرويد Canvas — نفس الرسم لصورة المعاينة وPNG التصدير،
 * بلون تعبئة وحدّ اختياري قابلين للتغيير من اللوحة.
 * ومعالجة صورة تراكب للمعاينة: قصّ ثم كروما ثم قناع على
 * البكسلات بصيغ OverlayMath نفسها التي يولّد منها التصدير
 * فلاتر crop/colorkey/geq.
 */
object StickerRenderer {

    /** رسم ملصق داخل مستطيل (0,0)-(w,h) على [canvas]. */
    fun draw(canvas: Canvas, item: OverlayItem, w: Float, h: Float) {
        val pad = min(w, h) * 0.04f
        val rect = RectF(pad, pad, w - pad, h - pad)
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = item.color
        }
        val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = if (item.strokeColor != 0) item.strokeColor
                else item.color
            strokeWidth = max(2f, min(w, h) * 0.055f)
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        val hasStroke = item.strokeColor != 0
        fun shape(path: Path) {
            canvas.drawPath(path, fill)
            if (hasStroke) canvas.drawPath(path, stroke)
        }
        fun lineShape(path: Path) {
            // أشكال خطية بطبيعتها: لون التعبئة هو لون الخط
            val p = Paint(stroke).apply { color = item.color }
            canvas.drawPath(path, p)
            if (hasStroke) {
                val under = Paint(stroke).apply {
                    strokeWidth = stroke.strokeWidth * 1.9f
                }
                canvas.drawPath(path, under)
                canvas.drawPath(path, p)
            }
        }
        val cx = rect.centerX()
        val cy = rect.centerY()
        val rw = rect.width()
        val rh = rect.height()
        when (item.stickerId) {
            "circle" -> shape(Path().apply {
                addOval(rect, Path.Direction.CW)
            })
            "ring" -> {
                val p = Paint(stroke).apply {
                    color = item.color
                    strokeWidth = min(rw, rh) * 0.16f
                }
                val inset = p.strokeWidth / 2f
                canvas.drawOval(
                    RectF(
                        rect.left + inset, rect.top + inset,
                        rect.right - inset, rect.bottom - inset
                    ), p
                )
            }
            "square" -> shape(Path().apply { addRect(rect, Path.Direction.CW) })
            "rounded_square" -> shape(Path().apply {
                addRoundRect(rect, rw * 0.18f, rh * 0.18f, Path.Direction.CW)
            })
            "triangle" -> shape(polygon(
                listOf(cx to rect.top, rect.right to rect.bottom,
                    rect.left to rect.bottom)
            ))
            "diamond" -> shape(polygon(
                listOf(cx to rect.top, rect.right to cy,
                    cx to rect.bottom, rect.left to cy)
            ))
            "pentagon" -> shape(regularPolygon(cx, cy, min(rw, rh) / 2f, 5))
            "hexagon" -> shape(regularPolygon(cx, cy, min(rw, rh) / 2f, 6))
            "half_circle" -> shape(Path().apply {
                addArc(
                    RectF(rect.left, rect.top, rect.right,
                        rect.top + rh * 2f),
                    180f, 180f
                )
                close()
            })
            "arrow_right" -> shape(arrowPath(rect, 0f))
            "arrow_left" -> shape(arrowPath(rect, 180f))
            "arrow_up" -> shape(arrowPath(rect, -90f))
            "arrow_down" -> shape(arrowPath(rect, 90f))
            "arrow_curve" -> {
                val p = Paint(stroke).apply {
                    color = item.color
                    strokeWidth = min(rw, rh) * 0.13f
                }
                val arc = Path().apply {
                    addArc(
                        RectF(
                            rect.left + rw * 0.12f, rect.top + rh * 0.12f,
                            rect.right - rw * 0.12f,
                            rect.bottom - rh * 0.12f
                        ),
                        120f, 240f
                    )
                }
                canvas.drawPath(arc, p)
                // رأس السهم عند نهاية القوس (زاوية 0: أقصى اليمين)
                val hx = cx + rw * 0.38f
                val hy = cy
                shape(polygon(listOf(
                    hx + rw * 0.14f to hy,
                    hx - rw * 0.10f to hy - rh * 0.16f,
                    hx - rw * 0.10f to hy + rh * 0.16f
                )))
            }
            "chevron" -> lineShape(Path().apply {
                moveTo(rect.left + rw * 0.15f, rect.top + rh * 0.12f)
                lineTo(cx + rw * 0.28f, cy)
                lineTo(rect.left + rw * 0.15f, rect.bottom - rh * 0.12f)
            })
            "heart" -> shape(heartPath(rect))
            "heart_outline" -> {
                val p = Paint(stroke).apply {
                    color = item.color
                    strokeWidth = min(rw, rh) * 0.09f
                }
                canvas.drawPath(heartPath(rect), p)
            }
            "star" -> shape(starPath(cx, cy, min(rw, rh) / 2f, 5, 0.48f))
            "sparkle" -> shape(starPath(cx, cy, min(rw, rh) / 2f, 4, 0.22f))
            "moon" -> {
                // هلال: دائرة مفرّغة بدائرة مزاحة (even-odd)
                val path = Path().apply {
                    fillType = Path.FillType.EVEN_ODD
                    addOval(rect, Path.Direction.CW)
                    addOval(
                        RectF(
                            rect.left + rw * 0.34f, rect.top - rh * 0.06f,
                            rect.right + rw * 0.34f, rect.bottom - rh * 0.06f
                        ),
                        Path.Direction.CW
                    )
                }
                shape(path)
            }
            "sun" -> {
                shape(Path().apply {
                    addOval(
                        RectF(
                            cx - rw * 0.26f, cy - rh * 0.26f,
                            cx + rw * 0.26f, cy + rh * 0.26f
                        ),
                        Path.Direction.CW
                    )
                })
                val p = Paint(stroke).apply {
                    color = item.color
                    strokeWidth = min(rw, rh) * 0.07f
                }
                for (i in 0 until 8) {
                    val rad = Math.toRadians(i * 45.0)
                    val c = cos(rad).toFloat()
                    val s = sin(rad).toFloat()
                    canvas.drawLine(
                        cx + c * rw * 0.34f, cy + s * rh * 0.34f,
                        cx + c * rw * 0.48f, cy + s * rh * 0.48f, p
                    )
                }
            }
            "flower" -> {
                for (i in 0 until 6) {
                    val rad = Math.toRadians(i * 60.0)
                    val px = cx + cos(rad).toFloat() * rw * 0.27f
                    val py = cy + sin(rad).toFloat() * rh * 0.27f
                    shape(Path().apply {
                        addOval(
                            RectF(
                                px - rw * 0.21f, py - rh * 0.21f,
                                px + rw * 0.21f, py + rh * 0.21f
                            ),
                            Path.Direction.CW
                        )
                    })
                }
                val centerPaint = Paint(fill).apply {
                    color = if (item.strokeColor != 0) item.strokeColor
                        else 0xFFFFC24D.toInt()
                }
                canvas.drawCircle(cx, cy, min(rw, rh) * 0.16f, centerPaint)
            }
            "speech_rect" -> {
                val body = RectF(
                    rect.left, rect.top, rect.right, rect.top + rh * 0.78f
                )
                shape(Path().apply {
                    addRoundRect(
                        body, rw * 0.10f, rh * 0.14f, Path.Direction.CW
                    )
                    moveTo(rect.left + rw * 0.22f, body.bottom - 1f)
                    lineTo(rect.left + rw * 0.22f, rect.bottom)
                    lineTo(rect.left + rw * 0.46f, body.bottom - 1f)
                    close()
                })
            }
            "speech_oval" -> {
                val body = RectF(
                    rect.left, rect.top, rect.right, rect.top + rh * 0.80f
                )
                shape(Path().apply {
                    addOval(body, Path.Direction.CW)
                    moveTo(rect.left + rw * 0.26f, body.bottom - rh * 0.10f)
                    lineTo(rect.left + rw * 0.20f, rect.bottom)
                    lineTo(rect.left + rw * 0.48f, body.bottom - rh * 0.04f)
                    close()
                })
            }
            "thought" -> {
                val body = RectF(
                    rect.left + rw * 0.08f, rect.top,
                    rect.right, rect.top + rh * 0.72f
                )
                shape(Path().apply {
                    addOval(body, Path.Direction.CW)
                })
                canvas.drawCircle(
                    rect.left + rw * 0.24f, rect.top + rh * 0.82f,
                    min(rw, rh) * 0.09f, fill
                )
                canvas.drawCircle(
                    rect.left + rw * 0.12f, rect.top + rh * 0.95f,
                    min(rw, rh) * 0.055f, fill
                )
            }
            "burst" -> shape(starPath(cx, cy, min(rw, rh) / 2f, 12, 0.72f))
            "frame_rect" -> {
                val p = Paint(stroke).apply {
                    color = item.color
                    strokeWidth = min(rw, rh) * 0.07f
                }
                val inset = p.strokeWidth / 2f
                canvas.drawRect(
                    RectF(
                        rect.left + inset, rect.top + inset,
                        rect.right - inset, rect.bottom - inset
                    ), p
                )
            }
            "frame_circle" -> {
                val p = Paint(stroke).apply {
                    color = item.color
                    strokeWidth = min(rw, rh) * 0.07f
                }
                val inset = p.strokeWidth / 2f
                canvas.drawOval(
                    RectF(
                        rect.left + inset, rect.top + inset,
                        rect.right - inset, rect.bottom - inset
                    ), p
                )
            }
            "frame_corners" -> {
                val p = Paint(stroke).apply {
                    color = item.color
                    strokeWidth = min(rw, rh) * 0.08f
                    strokeCap = Paint.Cap.SQUARE
                }
                val lenX = rw * 0.26f
                val lenY = rh * 0.26f
                val corners = listOf(
                    Triple(rect.left, rect.top, 1f to 1f),
                    Triple(rect.right, rect.top, -1f to 1f),
                    Triple(rect.right, rect.bottom, -1f to -1f),
                    Triple(rect.left, rect.bottom, 1f to -1f)
                )
                for ((x, y, dir) in corners) {
                    canvas.drawLine(x, y, x + dir.first * lenX, y, p)
                    canvas.drawLine(x, y, x, y + dir.second * lenY, p)
                }
            }
            "ribbon" -> shape(polygon(listOf(
                rect.left to rect.top + rh * 0.18f,
                rect.right to rect.top + rh * 0.18f,
                rect.right - rw * 0.10f to cy,
                rect.right to rect.bottom - rh * 0.18f,
                rect.left to rect.bottom - rh * 0.18f,
                rect.left + rw * 0.10f to cy
            )))
            "line" -> {
                val p = Paint(stroke).apply {
                    color = item.color
                    strokeWidth = rh * 0.55f
                }
                canvas.drawLine(rect.left, cy, rect.right, cy, p)
            }
            "zigzag" -> lineShape(Path().apply {
                val steps = 6
                for (i in 0..steps) {
                    val x = rect.left + rw * i / steps
                    val y = if (i % 2 == 0) {
                        rect.top + rh * 0.22f
                    } else {
                        rect.bottom - rh * 0.22f
                    }
                    if (i == 0) moveTo(x, y) else lineTo(x, y)
                }
            })
            "check" -> lineShape(Path().apply {
                moveTo(rect.left + rw * 0.10f, cy + rh * 0.02f)
                lineTo(cx - rw * 0.08f, rect.bottom - rh * 0.14f)
                lineTo(rect.right - rw * 0.06f, rect.top + rh * 0.12f)
            })
            "cross" -> lineShape(Path().apply {
                moveTo(rect.left + rw * 0.16f, rect.top + rh * 0.16f)
                lineTo(rect.right - rw * 0.16f, rect.bottom - rh * 0.16f)
                moveTo(rect.right - rw * 0.16f, rect.top + rh * 0.16f)
                lineTo(rect.left + rw * 0.16f, rect.bottom - rh * 0.16f)
            })
            "plus" -> lineShape(Path().apply {
                moveTo(cx, rect.top + rh * 0.10f)
                lineTo(cx, rect.bottom - rh * 0.10f)
                moveTo(rect.left + rw * 0.10f, cy)
                lineTo(rect.right - rw * 0.10f, cy)
            })
            "exclaim" -> {
                shape(Path().apply {
                    addRoundRect(
                        RectF(
                            cx - rw * 0.20f, rect.top,
                            cx + rw * 0.20f, rect.top + rh * 0.68f
                        ),
                        rw * 0.18f, rh * 0.10f, Path.Direction.CW
                    )
                })
                canvas.drawCircle(cx, rect.bottom - rh * 0.12f, rw * 0.20f, fill)
            }
            "question" -> {
                val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = item.color
                    textAlign = Paint.Align.CENTER
                    textSize = rh * 0.92f
                    typeface = android.graphics.Typeface.DEFAULT_BOLD
                }
                val fm = textPaint.fontMetrics
                canvas.drawText(
                    "؟", cx, cy - (fm.ascent + fm.descent) / 2f, textPaint
                )
            }
            else -> shape(Path().apply { addOval(rect, Path.Direction.CW) })
        }
    }

    private fun polygon(points: List<Pair<Float, Float>>): Path =
        Path().apply {
            points.forEachIndexed { i, (x, y) ->
                if (i == 0) moveTo(x, y) else lineTo(x, y)
            }
            close()
        }

    private fun regularPolygon(
        cx: Float, cy: Float, radius: Float, sides: Int
    ): Path = Path().apply {
        for (i in 0 until sides) {
            val rad = Math.toRadians(-90.0 + i * 360.0 / sides)
            val x = cx + cos(rad).toFloat() * radius
            val y = cy + sin(rad).toFloat() * radius
            if (i == 0) moveTo(x, y) else lineTo(x, y)
        }
        close()
    }

    private fun starPath(
        cx: Float, cy: Float, radius: Float, points: Int, innerFrac: Float
    ): Path = Path().apply {
        val total = points * 2
        for (i in 0 until total) {
            val r = if (i % 2 == 0) radius else radius * innerFrac
            val rad = Math.toRadians(-90.0 + i * 180.0 / points)
            val x = cx + cos(rad).toFloat() * r
            val y = cy + sin(rad).toFloat() * r
            if (i == 0) moveTo(x, y) else lineTo(x, y)
        }
        close()
    }

    private fun heartPath(rect: RectF): Path {
        val w = rect.width()
        val h = rect.height()
        val cx = rect.centerX()
        return Path().apply {
            moveTo(cx, rect.top + h * 0.30f)
            cubicTo(
                rect.left + w * 0.08f, rect.top - h * 0.04f,
                rect.left - w * 0.04f, rect.top + h * 0.42f,
                cx, rect.bottom
            )
            cubicTo(
                rect.right + w * 0.04f, rect.top + h * 0.42f,
                rect.right - w * 0.08f, rect.top - h * 0.04f,
                cx, rect.top + h * 0.30f
            )
            close()
        }
    }

    /** سهم يمين ثم تدوير حول المركز بزاوية [angleDeg]. */
    private fun arrowPath(rect: RectF, angleDeg: Float): Path {
        // يُرسم في صندوق معياري أفقي ثم يُدوّر ويُقاس على المستطيل
        val horizontal = angleDeg == 0f || angleDeg == 180f
        val w = if (horizontal) rect.width() else rect.height()
        val h = if (horizontal) rect.height() else rect.width()
        val pts = listOf(
            0f to 0.36f, 0.58f to 0.36f, 0.58f to 0.10f,
            1f to 0.5f, 0.58f to 0.90f, 0.58f to 0.64f, 0f to 0.64f
        )
        val cx = rect.centerX()
        val cy = rect.centerY()
        val rad = Math.toRadians(angleDeg.toDouble())
        val c = cos(rad).toFloat()
        val s = sin(rad).toFloat()
        return Path().apply {
            pts.forEachIndexed { i, (u, v) ->
                val lx = (u - 0.5f) * w
                val ly = (v - 0.5f) * h
                val x = cx + lx * c - ly * s
                val y = cy + lx * s + ly * c
                if (i == 0) moveTo(x, y) else lineTo(x, y)
            }
            close()
        }
    }

    /** صورة ملصق شفافة بأبعاد معطاة (معاينة/تصدير). */
    fun renderBitmap(item: OverlayItem, widthPx: Int, heightPx: Int): Bitmap {
        val bmp = Bitmap.createBitmap(
            max(2, widthPx), max(2, heightPx), Bitmap.Config.ARGB_8888
        )
        draw(Canvas(bmp), item, bmp.width.toFloat(), bmp.height.toFloat())
        return bmp
    }

    data class RenderedSticker(
        val file: File,
        val width: Int,
        val height: Int
    )

    /**
     * رسم ملصق PNG للتصدير بعرض متناسب مع حجمه في الإخراج
     * وأكبر تكبير كي فريم، بسقف 2048px حتى لا تنهار الذاكرة.
     */
    fun renderForExport(
        item: OverlayItem, outW: Int, outH: Int, file: File
    ): RenderedSticker {
        val (targetW, targetH) = OverlayMath.displaySizePx(
            item, outW, outH, OverlayMath.maxScale(item)
        )
        // القصّ يُطبق في FFmpeg على الصورة الكاملة، فالعرض
        // المرسوم يقابل العرض قبل القصّ
        val keptW = (1f - item.cropLeft - item.cropRight)
            .coerceAtLeast(0.05f)
        val keptH = (1f - item.cropTop - item.cropBottom)
            .coerceAtLeast(0.05f)
        var w = (targetW / keptW).toInt().coerceIn(16, 2048)
        var h = (targetH / keptH).toInt().coerceIn(16, 2048)
        // حافظ على نسبة الشكل إن قصّ السقف أحد البعدين
        val aspect = OverlayMath.sourceAspect(item)
        if (w / aspect > 2048f) {
            h = 2048
            w = (h * aspect).toInt().coerceIn(16, 2048)
        } else {
            h = (w / aspect).toInt().coerceIn(16, 2048)
        }
        val bmp = renderBitmap(item, w, h)
        file.parentFile?.mkdirs()
        FileOutputStream(file).use { out ->
            bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
        bmp.recycle()
        return RenderedSticker(file, w, h)
    }

    /**
     * معالجة صورة معاينة: قصّ التراكب ثم كروما ثم قناع، بصيغ
     * OverlayMath. يعيد الأصل نفسه إن لا أثر. [maxDim] سقف
     * أبعاد المعالجة حتى لا تختنق الواجهة بصورة ضخمة.
     */
    fun processForPreview(
        source: Bitmap, item: OverlayItem, maxDim: Int = 1024
    ): Bitmap {
        val needsCrop = OverlayMath.hasCrop(item)
        val needsChroma = item.chromaEnabled
        val needsMask = item.maskType != "none"
        if (!needsCrop && !needsChroma && !needsMask) return source
        var bmp = source
        if (max(bmp.width, bmp.height) > maxDim) {
            val scale = maxDim.toFloat() / max(bmp.width, bmp.height)
            bmp = Bitmap.createScaledBitmap(
                bmp,
                max(2, (bmp.width * scale).toInt()),
                max(2, (bmp.height * scale).toInt()),
                true
            )
        }
        if (needsCrop) {
            // صورة بعرض/ارتفاع 1px (نسبة متطرفة بعد العيّنة):
            // مجال coerceIn فارغ كان يرمي استثناء
            val x = (bmp.width * item.cropLeft).toInt()
                .coerceIn(0, max(0, bmp.width - 1))
            val y = (bmp.height * item.cropTop).toInt()
                .coerceIn(0, max(0, bmp.height - 1))
            val w = (bmp.width *
                (1f - item.cropLeft - item.cropRight)).toInt()
                .coerceIn(1, bmp.width - x)
            val h = (bmp.height *
                (1f - item.cropTop - item.cropBottom)).toInt()
                .coerceIn(1, bmp.height - y)
            bmp = Bitmap.createBitmap(bmp, x, y, w, h)
        }
        if (!needsChroma && !needsMask) return bmp
        val w = bmp.width
        val h = bmp.height
        val pixels = IntArray(w * h)
        bmp.getPixels(pixels, 0, w, 0, 0, w, h)
        for (py in 0 until h) {
            val v = (py + 0.5f) / h
            for (px in 0 until w) {
                val idx = py * w + px
                val argb = pixels[idx]
                var alpha = (argb ushr 24) and 0xFF
                if (alpha == 0) continue
                if (needsChroma) {
                    val factor = OverlayMath.chromaAlpha(
                        (argb shr 16) and 0xFF,
                        (argb shr 8) and 0xFF,
                        argb and 0xFF,
                        item
                    )
                    alpha = (alpha * factor).toInt()
                }
                if (needsMask && alpha > 0) {
                    val u = (px + 0.5f) / w
                    alpha = (alpha * OverlayMath.maskAlphaAt(item, u, v))
                        .toInt()
                }
                pixels[idx] = (alpha shl 24) or (argb and 0x00FFFFFF)
            }
        }
        return Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
    }

    /** توقيع معالجة صورة: يتغير فقط بما يغيّر البكسلات فعلاً. */
    fun processSignature(item: OverlayItem): String = listOf(
        item.kind, item.uri, item.stickerId, item.color, item.strokeColor,
        item.cropLeft, item.cropTop, item.cropRight, item.cropBottom,
        item.maskType, item.maskSize, item.maskFeather,
        item.maskAngleDeg, item.maskPos,
        item.chromaEnabled, item.chromaColor,
        item.chromaTolerance, item.chromaSoftness
    ).joinToString("|")
}
