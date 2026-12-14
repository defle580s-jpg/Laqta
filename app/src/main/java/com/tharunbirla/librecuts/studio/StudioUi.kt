package com.tharunbirla.librecuts.studio

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView

/** ألوان وبنّائات واجهة الاستديو المشتركة (داكن + برتقالي لقطة). */
object StudioUi {
    val BG = 0xFF121218.toInt()
    val PANEL = 0xFF1B1B23.toInt()
    val CARD = 0xFF23232D.toInt()
    val CARD2 = 0xFF2C2C38.toInt()
    val ORANGE = 0xFFFF7A1A.toInt()
    val TEXT = 0xFFF5F2EE.toInt()
    val MUTED = 0xFFA7A3AD.toInt()
    val DANGER = 0xFFE5484D.toInt()
    val GREEN = 0xFF35C48D.toInt()
    val YELLOW = 0xFFFFC24D.toInt()

    fun dp(context: Context, v: Int): Int =
        (v * context.resources.displayMetrics.density).toInt()

    fun rounded(color: Int, radiusDp: Int, context: Context): GradientDrawable =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(context, radiusDp).toFloat()
        }

    fun tv(
        context: Context, text: String, sizeSp: Float, color: Int, bold: Boolean = false
    ): TextView = TextView(context).apply {
        this.text = text
        textSize = sizeSp
        setTextColor(color)
        if (bold) typeface = Typeface.DEFAULT_BOLD
        layoutDirection = View.LAYOUT_DIRECTION_RTL
    }

    /** زر أداة: أيقونة فوق تسمية، بعرض متساوٍ داخل صف. */
    fun toolButton(
        context: Context, iconRes: Int, label: String, enabled: Boolean = true,
        tint: Int = TEXT, onClick: () -> Unit
    ): LinearLayout {
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setPadding(dp(context, 2), dp(context, 6), dp(context, 2), dp(context, 6))
            isClickable = true
            isFocusable = true
            alpha = if (enabled) 1f else 0.45f
            setOnClickListener { onClick() }
        }
        root.addView(ImageView(context).apply {
            setImageResource(iconRes)
            imageTintList = android.content.res.ColorStateList.valueOf(tint)
            layoutParams = LinearLayout.LayoutParams(dp(context, 24), dp(context, 24))
        })
        root.addView(tv(context, label, 11f, if (enabled) TEXT else MUTED).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(context, 3), 0, 0)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            // 8 أدوات على هاتف ضيق/خط نظام كبير: التسمية
            // تصغر قليلاً بدل أن تُقصّ («موسي…»)
            androidx.core.widget.TextViewCompat
                .setAutoSizeTextTypeUniformWithConfiguration(
                    this, 8, 11, 1,
                    android.util.TypedValue.COMPLEX_UNIT_SP
                )
        })
        return root
    }

    /** زر أيقونة دائري/مربع صغير. */
    fun iconButton(
        context: Context, iconRes: Int, desc: String, sizeDp: Int = 40,
        tint: Int = TEXT, bg: Int = CARD, onClick: () -> Unit
    ): ImageView = ImageView(context).apply {
        setImageResource(iconRes)
        contentDescription = desc
        imageTintList = android.content.res.ColorStateList.valueOf(tint)
        background = rounded(bg, 12, context)
        val pad = dp(context, (sizeDp - 22) / 2)
        setPadding(pad, pad, pad, pad)
        layoutParams = LinearLayout.LayoutParams(dp(context, sizeDp), dp(context, sizeDp))
        isClickable = true
        isFocusable = true
        setOnClickListener { onClick() }
    }

    /**
     * صف منزلق مع تسمية وقيمة حية. [onStart] عند بدء السحب (لقطة تراجع)،
     * [onChange] أثناءه، [onStop] عند الانتهاء.
     */
    class SliderRow(
        val root: LinearLayout,
        val seekBar: SeekBar,
        val valueView: TextView
    )

    fun sliderRow(
        context: Context,
        label: String,
        max: Int,
        value: Int,
        format: (Int) -> String,
        onStart: () -> Unit,
        onChange: (Int) -> Unit,
        onStop: () -> Unit,
        enabled: Boolean = true
    ): SliderRow {
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(dp(context, 4), dp(context, 6), dp(context, 4), dp(context, 2))
        }
        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(tv(context, label, 13f, TEXT, bold = true).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        // قيمة أولية فوق الحد كانت تظهر برقم لا يطابق موضع
        // المنزلق ثم تقفز عند أول لمس
        val valueView = tv(
            context, format(value.coerceIn(0, max)), 13f, ORANGE, bold = true
        ).apply {
            textDirection = View.TEXT_DIRECTION_LTR
        }
        header.addView(valueView)
        root.addView(header)
        val seekBar = SeekBar(context).apply {
            isEnabled = enabled
            alpha = if (enabled) 1f else 0.4f
            this.max = max
            progress = value.coerceIn(0, max)
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            progressTintList = android.content.res.ColorStateList.valueOf(ORANGE)
            thumbTintList = android.content.res.ColorStateList.valueOf(ORANGE)
            // هوية المنزلق لاستعادة تركيزه إن أعاد onStop بناء
            // اللوحة (منزلق السرعة مثلاً): النسخة الجديدة تحمل
            // نفس الوسم فتتلقى التركيز للأسهم التالية
            tag = "laqta-slider:$label"
            // أسهم لوحة المفاتيح/إمكانية الوصول تغيّر التقدم بـ
            // fromUser=true دون بدء/إنهاء لمس: بلا معاملة كاملة
            // يضيع التراجع وإعادة مزامنة المعاينة النهائية
            var touchTracking = false
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                    valueView.text = format(progress)
                    if (!fromUser) return
                    if (touchTracking) {
                        onChange(progress)
                    } else {
                        val bar = sb ?: return
                        val hadFocus = bar.isFocused
                        onStart(); onChange(progress); onStop()
                        // onStop قد يستبدل اللوحة كلها فيضيع
                        // التركيز مع المنزلق القديم وتموت الأسهم
                        // التالية: أعده للنسخة المعاد بناؤها
                        if (hadFocus && (!bar.isAttachedToWindow || !bar.isFocused)) {
                            restoreSliderFocus(bar, progress)
                        }
                    }
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {
                    touchTracking = true; onStart()
                }
                override fun onStopTrackingTouch(sb: SeekBar?) {
                    touchTracking = false; onStop()
                }
            })
        }
        root.addView(seekBar)
        return SliderRow(root, seekBar, valueView)
    }

    /**
     * بعد خطوة لوحة مفاتيح أعادت بناء اللوحة: ابحث في نافذة
     * النشاط عن منزلق بنفس الوسم (مفضّلاً نفس الحد والتقدم)
     * وأعد إليه التركيز. مؤجل لما بعد اكتمال إعادة البناء.
     */
    private fun restoreSliderFocus(old: SeekBar, progress: Int) {
        val wantedTag = old.tag ?: return
        val wantedMax = old.max
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            var ctx: Context? = old.context
            while (ctx is ContextWrapper && ctx !is Activity) {
                ctx = ctx.baseContext
            }
            val decor = (ctx as? Activity)?.window?.decorView ?: return@post
            var fallback: SeekBar? = null
            fun walk(view: View): SeekBar? {
                if (view is SeekBar && view.tag == wantedTag && view.isEnabled) {
                    if (view.max == wantedMax && view.progress == progress) {
                        return view
                    }
                    if (fallback == null) fallback = view
                }
                if (view is ViewGroup) {
                    for (i in 0 until view.childCount) {
                        walk(view.getChildAt(i))?.let { return it }
                    }
                }
                return null
            }
            (walk(decor) ?: fallback)?.requestFocus()
        }
    }

    /** زر نصي حبة. */
    fun pill(
        context: Context, text: String, bg: Int = CARD2, color: Int = TEXT,
        onClick: () -> Unit
    ): TextView = tv(context, text, 13f, color, bold = true).apply {
        gravity = Gravity.CENTER
        background = rounded(bg, 999, context)
        minimumHeight = dp(context, 48)
        setPadding(dp(context, 16), dp(context, 13), dp(context, 16), dp(context, 13))
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { marginStart = dp(context, 6) }
        isClickable = true
        isFocusable = true
        setOnClickListener { onClick() }
    }

    /**
     * جذر لوحة أداة: ترويسة ثابتة (فيها زر الإغلاق 48dp) فوق
     * منطقة تمرير. كانت الترويسة داخل التمرير فتختفي عند النزول
     * في اللوحة ويبدو أنه لا عودة للتحرير.
     */
    fun panelRoot(
        context: Context, header: View,
        scroll: android.widget.ScrollView, heightDp: Int
    ): LinearLayout {
        val root = column(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(context, heightDp)
            )
        }
        header.setPadding(dp(context, 14), dp(context, 8), dp(context, 14), dp(context, 4))
        root.addView(header)
        scroll.layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
        )
        root.addView(scroll)
        return root
    }

    fun row(context: Context): LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        layoutDirection = View.LAYOUT_DIRECTION_RTL
        gravity = Gravity.CENTER_VERTICAL
    }

    fun column(context: Context): LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        layoutDirection = View.LAYOUT_DIRECTION_RTL
    }

    fun spacer(context: Context, widthDp: Int): View = View(context).apply {
        layoutParams = LinearLayout.LayoutParams(dp(context, widthDp), 1)
    }
}
