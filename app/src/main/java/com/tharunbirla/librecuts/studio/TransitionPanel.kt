package com.tharunbirla.librecuts.studio

import android.content.Context
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.text.Editable
import android.text.TextWatcher
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import com.tharunbirla.librecuts.R
import kotlin.math.roundToInt

/**
 * لوحة الانتقالات (1.8) لحدّ واحد بين مقطعين متتاليين:
 * نوع بأسماء وصفية، مدة 0.1–2ث مقصوصة على المقطعين، تلاشي
 * صوتي متقاطع اختياري، معاينة حية، وإزالة. نموذج تداخل:
 * الانتقال يستهلك نهاية الأول وبداية الثاني ويقصّر مدة
 * المشروع بمقدار مدته — مُعلن في اللوحة نفسها. قفل أي من
 * المقطعين يمنع التعديل.
 */
class TransitionPanel(
    private val context: Context,
    private val host: Host
) {

    interface Host {
        fun currentProject(): StudioProject
        fun beginEdit()
        /** تغيّر انتقال: تحديث معاينة/خط زمني/حفظ بلا إعادة تحميل. */
        fun changedTransition(seekPreview: Boolean = true)
        fun endEdit()
        fun toast(message: String)
        fun closePanel()
        fun refreshTransitionPanel()
        /** نقل التحديد واللوحة لحدّ آخر (السابق/التالي). */
        fun selectTransition(leftClip: VideoClip)
        /** تشغيل معاينة حول نافذة الانتقال ثم إيقاف. */
        fun previewTransition(index: Int)
    }

    // حالة مكتبة الأنواع (3.5): تبقى عند إعادة بناء اللوحة
    // لنفس الحدّ (اختيار/مدة) حتى لا يضيع البحث والتصنيف
    private var category: String? = null
    private var query: String = ""
    private var lastClipId: String? = null
    // موضع تمرير اللوحة لنفس الحدّ: إعادة بنائها عند كل
    // اختيار كانت تقفز للأعلى فيضيع مكان المستخدم بين
    // البطاقات (4.7)
    private var savedScrollY: Int = 0
    private var savedScrollClipId: String? = null

    // بطاقات الأنواع تُبنى مرة وتُعاد (4.7): البحث كان
    // يعيد بناء 62 بطاقة بعناوينها مع كل حرف. النقر يمر
    // بمعالج حالي يُحدَّث مع كل بناء لوحة فلا حالة قديمة
    private class CardViews(
        val box: LinearLayout,
        val title: android.widget.TextView,
        val hint: android.widget.TextView,
        var selected: Boolean? = null,
        var enabled: Boolean? = null
    )
    private val cardCache = mutableMapOf<String, CardViews>()
    private val rowPool = mutableListOf<LinearLayout>()
    private var cardClick: ((String?) -> Unit)? = null
    // نص بحث «بلا انتقال» مطبّع مرة (5.3): كان يُطبَّع مع
    // كل حرف بحث في rebuildGrid
    private val noneSearch: String by lazy {
        TransitionMath.normalizeSearch("بلا انتقال قطع مباشر")
    }

    private fun dp(v: Int) = StudioUi.dp(context, v)

    private fun note(text: String): View =
        StudioUi.tv(context, text, 12f, StudioUi.MUTED)
            .apply { setPadding(dp(4), dp(2), dp(4), dp(4)) }

    fun transitionPanel(leftClip: VideoClip): View {
        val project = host.currentProject()
        val index = project.clips.indexOfFirst { it.id == leftClip.id }
        val rightClip = project.clips.getOrNull(index + 1)
        val column = StudioUi.column(context).apply {
            setPadding(dp(14), dp(8), dp(14), dp(16))
        }
        val scroll = android.widget.ScrollView(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(290)
            )
            addView(column)
        }
        if (savedScrollClipId != leftClip.id) {
            savedScrollClipId = leftClip.id
            savedScrollY = 0
        }
        scroll.setOnScrollChangeListener { _, _, y, _, _ ->
            savedScrollY = y
        }
        if (savedScrollY > 0) {
            val restoreY = savedScrollY
            scroll.post { scroll.scrollTo(0, restoreY) }
        }
        if (index < 0 || rightClip == null) {
            column.addView(note("لا حدّ انتقال هنا — الانتقال بين مقطعين متتاليين."))
            val emptyHeader = StudioUi.row(context)
            emptyHeader.addView(
                StudioUi.tv(context, "الانتقالات", 16f, StudioUi.TEXT, bold = true)
                    .apply {
                        layoutParams = LinearLayout.LayoutParams(
                            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
                        )
                    }
            )
            emptyHeader.addView(
                StudioUi.iconButton(
                    context, R.drawable.ic_close_24,
                    "إغلاق اللوحة والعودة للتحرير", 48
                ) { host.closePanel() }
            )
            return StudioUi.panelRoot(context, emptyHeader, scroll, 290)
        }
        val transition = leftClip.transitionAfter
        val locked = leftClip.locked || rightClip.locked
        val maxMs = TransitionMath.maxDurationMs(project, index)
        val effectiveMs = TransitionMath.effectiveDurationMs(project, index)
        val canAdd = maxMs >= TransitionMath.MIN_EFFECTIVE_MS

        // الترويسة + التنقل بين الحدود
        val header = StudioUi.row(context)
        val texts = StudioUi.column(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
            )
        }
        texts.addView(
            StudioUi.tv(
                context,
                "انتقال • حدّ ${index + 1} من ${project.clips.size - 1}",
                16f, StudioUi.TEXT, bold = true
            ).apply { maxLines = 1 }
        )
        texts.addView(
            StudioUi.tv(
                context,
                "«${leftClip.name}» ⇄ «${rightClip.name}» • " +
                    if (transition == null) "بلا انتقال"
                    else TransitionMath.typeById(transition.type).name +
                        " • ${formatSeconds(effectiveMs)}" +
                        TransitionMath.easingById(transition.easing)
                            .takeIf { it.id != "smooth" }
                            ?.let { " • ${it.name}" }.orEmpty(),
                12f, StudioUi.MUTED
            ).apply {
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
            }
        )
        header.addView(texts)
        header.addView(
            StudioUi.iconButton(context, R.drawable.ic_close_24, "إغلاق اللوحة والعودة للتحرير", 48) {
                host.closePanel()
            }
        )

        if (project.clips.size > 2) {
            val navRow = StudioUi.row(context).apply {
                setPadding(0, dp(8), 0, 0)
            }
            navRow.addView(StudioUi.pill(context, "الحدّ السابق") {
                val prev = if (index > 0) index - 1
                    else project.clips.size - 2
                host.selectTransition(project.clips[prev])
            })
            navRow.addView(StudioUi.pill(context, "الحدّ التالي") {
                val next = if (index < project.clips.size - 2) index + 1
                    else 0
                host.selectTransition(project.clips[next])
            })
            column.addView(navRow)
        }

        if (locked) {
            column.addView(
                StudioUi.tv(
                    context,
                    "أحد المقطعين مقفل — افتح القفل من الشريط السياقي للتعديل.",
                    13f, StudioUi.YELLOW, bold = true
                ).apply { setPadding(dp(4), dp(8), dp(4), dp(2)) }
            )
        }
        if (!canAdd && transition == null) {
            column.addView(note(
                "المقاطع قصيرة جداً لانتقال هنا (يحتاج كل مقطع مدة " +
                    "تكفي نافذة الانتقال دون تداخل مع جيرانه)."
            ))
        }

        // مكتبة الأنواع (3.5): بحث + شرائح تصنيف + بطاقات
        // شبكية بوصف صادق. قبلها صفوف تمرير أفقي بلا مؤشر
        // تخفي أكثر الأنواع عن العين فلا تُكتشف أصلاً.
        if (lastClipId != leftClip.id) {
            lastClipId = leftClip.id
            query = ""
            category = transition?.let {
                TransitionMath.typeById(it.type).category
            }
        }
        val grid = StudioUi.column(context)
        fun selectType(type: TransitionMath.TypeDef?) {
            if (locked) {
                host.toast("المقطع مقفل — افتح القفل أولاً")
                return
            }
            if (type != null && !canAdd && transition == null) {
                host.toast("المقاطع قصيرة جداً لانتقال هنا")
                return
            }
            // إعادة نقر النوع الحالي (أو «بلا» وهو بلا):
            // معاينة فقط بلا معاملة — beginEdit كان يمسح
            // مكدس الإعادة رغم عدم تغير شيء
            if (type?.id == leftClip.transitionAfter?.type) {
                if (type != null) host.previewTransition(index)
                return
            }
            val wasNull = leftClip.transitionAfter == null
            host.beginEdit()
            if (type == null) {
                leftClip.transitionAfter = null
            } else {
                val tr = leftClip.transitionAfter
                    ?: ClipTransition().also {
                        leftClip.transitionAfter = it
                    }
                tr.type = type.id
                tr.durationMs = tr.durationMs.coerceIn(
                    TransitionMath.MIN_DURATION_MS,
                    maxOf(
                        TransitionMath.MIN_DURATION_MS,
                        minOf(TransitionMath.MAX_DURATION_MS, maxMs)
                    )
                )
            }
            host.changedTransition(
                seekPreview = wasNull != (type == null)
            )
            host.endEdit()
            host.refreshTransitionPanel()
            // اختيار نوع يُرى فوراً ولو كان رأس التشغيل بعيداً
            // عن الحدّ (2.7): معاينة حول النافذة ثم إيقاف
            if (type != null) host.previewTransition(index)
        }
        cardClick = { id ->
            selectType(
                id?.let { TransitionMath.typeById(it) }
            )
        }
        fun cardFor(
            id: String?, title: String, hint: String,
            selected: Boolean, enabled: Boolean
        ): View {
            val key = id ?: "none"
            val views = cardCache.getOrPut(key) {
                val titleView = StudioUi.tv(
                    context, title, 13f, StudioUi.TEXT, bold = true
                ).apply { maxLines = 2 }
                val hintView = StudioUi.tv(
                    context, hint, 11f, StudioUi.MUTED
                ).apply { maxLines = 2 }
                val box = StudioUi.column(context).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
                    ).apply {
                        marginStart = dp(3); marginEnd = dp(3)
                        topMargin = dp(3); bottomMargin = dp(3)
                    }
                    setPadding(dp(10), dp(8), dp(10), dp(8))
                    minimumHeight = dp(56)
                    isClickable = true
                    isFocusable = true
                    contentDescription = "$title — $hint"
                    setOnClickListener { cardClick?.invoke(id) }
                    addView(titleView)
                    addView(hintView)
                }
                CardViews(box, titleView, hintView)
            }
            // تحديث المظهر فقط عند تغيره فعلاً
            if (views.selected != selected) {
                views.selected = selected
                views.box.background = android.graphics.drawable
                    .GradientDrawable().apply {
                        cornerRadius = dp(12).toFloat()
                        setColor(
                            if (selected) StudioUi.ORANGE
                            else StudioUi.CARD
                        )
                        setStroke(
                            dp(1),
                            if (selected) StudioUi.ORANGE
                            else StudioUi.CARD2
                        )
                    }
                views.title.setTextColor(
                    if (selected) Color.WHITE else StudioUi.TEXT
                )
                views.hint.setTextColor(
                    if (selected) Color.WHITE else StudioUi.MUTED
                )
            }
            if (views.enabled != enabled) {
                views.enabled = enabled
                views.box.alpha = if (enabled) 1f else 0.45f
            }
            return views.box
        }
        fun rebuildGrid() {
            grid.removeAllViews()
            val found = TransitionMath.filter(category, query)
            val q = TransitionMath.normalizeSearch(query)
            // «قطع» من وصف البطاقة و«بلا» بصيغ إملائية
            // مختلفة كانت لا تُظهر بطاقة «بلا انتقال»
            val showNone = category == null &&
                (q.isEmpty() || q.split(' ')
                    .filter { it.isNotEmpty() }
                    .all { it in noneSearch })
            val items = mutableListOf<View>()
            if (showNone) {
                items += cardFor(
                    null, "بلا انتقال", "قطع مباشر بين المقطعين",
                    selected = transition == null,
                    enabled = !locked
                )
            }
            for (type in found) {
                items += cardFor(
                    type.id, type.name, type.hint,
                    selected = transition?.type == type.id,
                    enabled = !locked &&
                        (canAdd || transition != null)
                )
            }
            if (items.isEmpty()) {
                grid.addView(note("لا انتقال يطابق البحث — جرّب كلمة أخرى أو تصنيفاً آخر."))
                return
            }
            var i = 0
            var rowIndex = 0
            while (i < items.size) {
                val row = if (rowIndex < rowPool.size) {
                    rowPool[rowIndex]
                } else {
                    StudioUi.row(context).also { rowPool += it }
                }
                rowIndex++
                row.removeAllViews()
                for (view in listOfNotNull(
                    items[i], items.getOrNull(i + 1)
                )) {
                    (view.parent as? ViewGroup)?.removeView(view)
                    row.addView(view)
                }
                if (i + 1 >= items.size) {
                    row.addView(View(context).apply {
                        layoutParams = LinearLayout.LayoutParams(
                            0, 1, 1f
                        )
                    })
                }
                grid.addView(row)
                i += 2
            }
        }
        val search = EditText(context).apply {
            hint = "ابحث عن انتقال… (مثال: قطري، ستارة، ارتداد)"
            setText(query)
            setHintTextColor(StudioUi.MUTED)
            setTextColor(StudioUi.TEXT)
            textSize = 14f
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            background = StudioUi.rounded(StudioUi.CARD, 12, context)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            minimumHeight = dp(48)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(
                    s: CharSequence?, a: Int, b: Int, c: Int
                ) { }
                override fun onTextChanged(
                    s: CharSequence?, a: Int, b: Int, c: Int
                ) { }
                override fun afterTextChanged(s: Editable?) {
                    query = s?.toString().orEmpty()
                    rebuildGrid()
                }
            })
        }
        column.addView(search)
        val chipRow = StudioUi.row(context).apply {
            setPadding(0, dp(6), 0, dp(2))
        }
        // شرائح التصنيف تُحدَّث في مكانها (4.7): إعادة بناء
        // اللوحة كلها كانت تفقد تركيز البحث وموضع التمرير
        val chipViews =
            mutableListOf<Pair<String?, android.widget.TextView>>()
        fun styleChips() {
            for ((value, view) in chipViews) {
                val selected = category == value
                view.background = StudioUi.rounded(
                    if (selected) StudioUi.ORANGE else StudioUi.CARD2,
                    999, context
                )
                view.setTextColor(
                    if (selected) Color.WHITE else StudioUi.TEXT
                )
            }
        }
        fun chip(label: String, value: String?) {
            val view = StudioUi.pill(context, label) {
                if (category != value) {
                    category = value
                    styleChips()
                    rebuildGrid()
                }
            }
            chipViews += value to view
            chipRow.addView(view)
        }
        chip("الكل (${TransitionMath.TYPES.size})", null)
        for (cat in TransitionMath.CATEGORIES) {
            // عدّ محفوظ مرة (5.3) لا مسح للأنواع كل بناء
            val count = TransitionMath.CATEGORY_COUNTS[cat] ?: 0
            chip("$cat ($count)", cat)
        }
        styleChips()
        column.addView(HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            addView(chipRow)
        })
        column.addView(grid)
        rebuildGrid()
        column.addView(note(
            "النقر يطبّق الانتقال ويعاينه فوراً حول الحدّ. " +
                "المدة وسرعة الانتقال وتلاشي الصوت أسفل البطاقات."
        ))

        // المدة
        val sliderMax = maxOf(
            TransitionMath.MIN_DURATION_MS.toInt(),
            minOf(TransitionMath.MAX_DURATION_MS, maxMs).toInt()
        )
        val currentMs = (transition?.durationMs
            ?: 500L).coerceIn(
                TransitionMath.MIN_DURATION_MS, sliderMax.toLong()
            ).toInt()
        // معاملة منزلق كسولة (5.3): لمس المنزلق بلا تحريك
        // كان beginEdit عند بدء اللمس يمسح مكدس الإعادة
        // رغم عدم تغير شيء — تبدأ عند أول قيمة مختلفة فعلاً
        var sliderBegun = false
        var sliderStartMs = currentMs.toLong()
        column.addView(
            StudioUi.sliderRow(
                context,
                label = "مدة الانتقال",
                max = sliderMax - TransitionMath.MIN_DURATION_MS.toInt(),
                value = currentMs - TransitionMath.MIN_DURATION_MS.toInt(),
                format = {
                    formatSeconds(
                        it + TransitionMath.MIN_DURATION_MS
                    )
                },
                onStart = {
                    sliderBegun = false
                    sliderStartMs =
                        leftClip.transitionAfter?.durationMs
                            ?: currentMs.toLong()
                },
                onChange = { value ->
                    val tr = leftClip.transitionAfter
                    if (tr != null && !locked) {
                        val newMs = value +
                            TransitionMath.MIN_DURATION_MS
                        if (!sliderBegun &&
                            newMs != sliderStartMs
                        ) {
                            sliderBegun = true
                            host.beginEdit()
                        }
                        if (sliderBegun) {
                            tr.durationMs = newMs
                            host.changedTransition(
                                seekPreview = false
                            )
                        }
                    }
                },
                onStop = {
                    // لمس بلا تحريك (6.5): كان يعيد بناء
                    // اللوحة ويحدّث المحرك والخط الزمني
                    // ويجدول حفظاً رغم عدم تغير شيء
                    if (sliderBegun) {
                        host.changedTransition(
                            seekPreview = true
                        )
                        host.endEdit()
                        host.refreshTransitionPanel()
                    }
                    // تغيير المدة كان بلا معاينة مشغّلة فيُخمّن
                    // أثره — الآن يُعاين فور إفلات المنزلق
                    if (leftClip.transitionAfter != null) {
                        host.previewTransition(index)
                    }
                },
                enabled = !locked && transition != null
            ).root
        )
        if (transition != null && effectiveMs < transition.durationMs) {
            column.addView(note(
                "المدة الفعّالة ${formatSeconds(effectiveMs)} مقصوصة " +
                    "على مدتي المقطعين وانتقالاتهما المجاورة."
            ))
        }
        if (project.clips.getOrNull(index + 1)?.transitionAfter != null) {
            column.addView(note(
                "الأسبق له الأولوية: زيادة مدة هذا الانتقال قد " +
                    "تقصّر انتقال الحدّ التالي على المقطع الأوسط."
            ))
        }

        // سرعة الانتقال (4.1): منحنى تسهيل بنفس الصيغة
        // معاينةً وتصديراً، واختياره يعاين فوراً حول الحدّ
        column.addView(
            StudioUi.tv(
                context, "سرعة الانتقال", 13f, StudioUi.TEXT,
                bold = true
            ).apply { setPadding(dp(4), dp(10), dp(4), dp(2)) }
        )
        val easingRow = StudioUi.row(context)
        val currentEasing = TransitionMath.easingById(
            transition?.easing
        ).id
        for (easing in TransitionMath.EASINGS) {
            val selected = easing.id == currentEasing
            easingRow.addView(
                StudioUi.pill(
                    context, easing.name,
                    bg = if (selected) StudioUi.ORANGE
                    else StudioUi.CARD2,
                    color = if (selected) Color.WHITE
                    else StudioUi.TEXT
                ) {
                    if (locked) {
                        host.toast("المقطع مقفل — افتح القفل أولاً")
                        return@pill
                    }
                    val tr = leftClip.transitionAfter
                    if (tr == null) {
                        host.toast("اختر نوع انتقال أولاً")
                        return@pill
                    }
                    // مسودة قديمة easing=null تعني الناعم:
                    // نقره كان معاملة تراجع بلا تغيير فعلي
                    if (TransitionMath.easingById(tr.easing)
                            .id == easing.id
                    ) {
                        host.previewTransition(index)
                        return@pill
                    }
                    host.beginEdit()
                    tr.easing = easing.id
                    host.changedTransition(seekPreview = false)
                    host.endEdit()
                    host.refreshTransitionPanel()
                    host.previewTransition(index)
                }.apply {
                    alpha = if (!locked && transition != null) {
                        1f
                    } else 0.45f
                    contentDescription =
                        "سرعة الانتقال ${easing.name} — ${easing.hint}"
                }
            )
        }
        column.addView(HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            addView(easingRow)
        })
        column.addView(note(
            TransitionMath.easingById(transition?.easing).hint +
                " — ينطبق على كل الأنواع بنفس الصيغة في " +
                "المعاينة والتصدير."
        ))

        // تلاشي الصوت + معاينة + إزالة
        val actionRow = StudioUi.row(context).apply {
            setPadding(0, dp(8), 0, 0)
            gravity = Gravity.CENTER_VERTICAL
        }
        val crossfadeOn = transition?.audioCrossfade ?: true
        actionRow.addView(
            StudioUi.pill(
                context,
                if (crossfadeOn) "تلاشي الصوت: مفعّل"
                else "تلاشي الصوت: قطع عند المنتصف",
                bg = if (crossfadeOn) StudioUi.ORANGE else StudioUi.CARD2,
                color = if (crossfadeOn) Color.WHITE else StudioUi.TEXT
            ) {
                if (locked) {
                    host.toast("المقطع مقفل — افتح القفل أولاً")
                    return@pill
                }
                val tr = leftClip.transitionAfter
                if (tr == null) {
                    host.toast("اختر نوع انتقال أولاً")
                    return@pill
                }
                host.beginEdit()
                tr.audioCrossfade = !tr.audioCrossfade
                host.changedTransition(seekPreview = false)
                host.endEdit()
                host.refreshTransitionPanel()
                // تبديل تلاشي الصوت كان صامتاً فلا يُعرف أثره
                host.previewTransition(index)
            }.apply {
                alpha = if (!locked && transition != null) 1f else 0.45f
            }
        )
        actionRow.addView(StudioUi.pill(context, "معاينة الانتقال") {
            if (transition == null) {
                host.toast("اختر نوع انتقال أولاً للمعاينة")
            } else {
                host.previewTransition(index)
            }
        })
        if (transition != null) {
            actionRow.addView(
                StudioUi.pill(
                    context, "إزالة",
                    bg = StudioUi.DANGER, color = Color.WHITE
                ) {
                    if (locked) {
                        host.toast("المقطع مقفل — افتح القفل أولاً")
                        return@pill
                    }
                    host.beginEdit()
                    leftClip.transitionAfter = null
                    host.changedTransition()
                    host.endEdit()
                    host.refreshTransitionPanel()
                }
            )
        }
        column.addView(HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            addView(actionRow)
        })

        column.addView(note(
            "الانتقال يتداخل مع نهاية المقطع الأول وبداية الثاني " +
                "فيقصّر مدة المشروع بمقدار مدته. المعاينة والتصدير " +
                "بنفس الصيغ، وتمويه/تكسير المعاينة تقريبيان " +
                "ومعاينة أنواع xfade تقريبية والتصدير xfade الحقيقي، " +
                "والتصدير حقيقي."
        ))
        return StudioUi.panelRoot(context, header, scroll, 290)
    }

    private fun formatSeconds(ms: Long): String {
        // فعّالة 34ms كانت تُعرض «0ث» في الترويسة والتنبيه
        if (ms in 1 until 100L) return "$ms مللي"
        val tenths = (ms / 100.0).roundToInt() / 10.0
        return if (tenths == tenths.toLong().toDouble()) {
            "${tenths.toLong()}ث"
        } else {
            String.format(java.util.Locale.US, "%.1fث", tenths)
        }
    }
}
