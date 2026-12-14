package com.tharunbirla.librecuts.studio

import android.app.AlertDialog
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import com.tharunbirla.librecuts.GeneratedAudio
import com.tharunbirla.librecuts.R
import kotlin.math.roundToInt

/**
 * لوحة الفلاتر والألوان لمقطع رئيسي (3.6، وُسّعت 4.2): تبويبان —
 * «فلاتر» (مكتبة 134 فلتراً مصنفة + «مظهري» المحفوظة شخصياً،
 * مع بحث وشرائح وبطاقات مصغرة
 * وقوة 0–100%) و«تعديلات» (منزلقات بقيم ظاهرة ونسخ/لصق/تطبيق/
 * إعادة تعيين). نطاق (المحدد/الكل) فوق التبويبين. القفل يُحترم
 * دائماً: المقاطع المقفلة لا تتغير وتُتخطى عند التطبيق على الكل.
 * المعاينة حية أثناء التشغيل والسحب ولو متوقفاً (شييدر GL
 * للفيديو/التجميد وبكسلات للصورة) بنفس صيغة جدول LUT التصدير،
 * ومصغرات البطاقات مشهد تجريبي مرسوم داخل التطبيق مطبقة عليه
 * الصيغة نفسها بقوة 100%.
 */
class ColorPanel(private val context: Context, private val host: Host) {

    interface Host {
        fun currentProject(): StudioProject
        fun beginEdit()
        /** تغيّر لون: تحديث معاينة/شارة/حفظ بلا إعادة تحميل مشغّل. */
        fun changedColor()
        fun endEdit()
        fun toast(message: String)
        fun closePanel()
        fun refreshColorPanel()
        /** نقل التحديد واللوحة لمقطع آخر (السابق/التالي). */
        fun selectColorClip(clip: VideoClip)
    }

    /** نطاق التعديل: false المحدد فقط، true كل المقاطع غير المقفلة. */
    private var scopeAll = false

    /** إعدادات منسوخة للصق على مقطع آخر (تبقى ما دامت اللوحة). */
    private var clipboard: ColorGrade? = null

    /** حالة مكتبة الفلاتر: تبقى عند إعادة بناء اللوحة لنفس المقطع. */
    private var tabFilters = true
    private var category: String? = null
    private var query = ""
    private var lastClipId: String? = null

    // موضع تمرير اللوحة لنفس المقطع (4.8): إعادة بنائها عند
    // اختيار فلتر كانت تقفز للأعلى فيضيع مكان المستخدم
    private var savedScrollY: Int = 0
    private var savedScrollClipId: String? = null

    // بطاقات الفلاتر تُبنى مرة وتُعاد (4.8): البحث كان يعيد
    // بناء كل البطاقات بمصغراتها مع كل حرف. النقر بمعالج حالي
    // يُحدَّث مع كل بناء لوحة فلا حالة مقطع قديم
    private class CardViews(
        val box: LinearLayout,
        val title: android.widget.TextView,
        var selected: Boolean? = null,
        var enabled: Boolean? = null
    )
    private val cardCache = mutableMapOf<String, CardViews>()
    private val rowPool = mutableListOf<LinearLayout>()
    private var presetClick: ((ColorMath.Preset) -> Unit)? = null

    // بطاقات «مظهري» تُبنى مرة وتُعاد (5.4): بحث مظهري كان
    // يعيد بناء حتى 36 بطاقة بعناوينها وأزرارها مع كل حرف.
    // النقر بمعالج حالي يُحدَّث مع كل بناء فلا حالة مقطع قديم،
    // والبطاقة تحمل مظهرها الحالي لإعادة التسمية/الحذف
    private class LookCardViews(
        val box: LinearLayout,
        val title: android.widget.TextView,
        var look: ColorMath.SavedLook,
        var selected: Boolean? = null,
        var enabled: Boolean? = null
    )
    private val lookCardCache = mutableMapOf<String, LookCardViews>()
    private var lookClick: ((ColorMath.SavedLook) -> Unit)? = null

    // «مظهري» تُقرأ من التفضيلات مرة واحدة ما دامت اللوحة حية
    // (6.6): كل إعادة بناء (نقر فلتر مثلاً) كانت تقرأ وتفك حتى
    // 36 سطراً من جديد؛ الحفظ/الحذف/إعادة التسمية تحدّث النسخة
    private var looksCache: List<ColorMath.SavedLook>? = null

    private fun dp(v: Int) = StudioUi.dp(context, v)

    private fun sectionTitle(text: String): View =
        StudioUi.tv(context, text, 14f, StudioUi.ORANGE, bold = true)
            .apply { setPadding(dp(4), dp(12), dp(4), dp(2)) }

    private fun note(text: String): View =
        StudioUi.tv(context, text, 12f, StudioUi.MUTED)
            .apply { setPadding(dp(4), dp(2), dp(4), dp(4)) }

    /** مقاطع النطاق الحالي القابلة للتعديل (غير المقفلة). */
    private fun editableTargets(selected: VideoClip): List<VideoClip> {
        val project = host.currentProject()
        val scope = if (scopeAll) project.clips else listOf(selected)
        return scope.filter { !it.locked }
    }

    /** إعدادات كل هدف قابلة للكتابة (تُنشأ عند أول تعديل فقط). */
    private fun targetGrades(selected: VideoClip): List<ColorGrade> =
        editableTargets(selected).map { clip ->
            clip.color ?: ColorGrade().also { clip.color = it }
        }

    fun colorPanel(clip: VideoClip): View {
        val project = host.currentProject()
        val index = project.clips.indexOfFirst { it.id == clip.id }
        // نطاق الكل والمحدد مقفل: قيم العرض من أول مقطع قابل
        // للتعديل لا من المقفل، وإلا أظهرت المنزلقات قيم المقفل
        // وقفزت بكل المقاطع إليها عند أول سحب
        val displayClip = if (scopeAll && clip.locked) {
            editableTargets(clip).firstOrNull() ?: clip
        } else clip
        val grade = displayClip.color ?: ColorGrade()
        val editable = editableTargets(clip).isNotEmpty()
        val lockedCount = project.clips.count { it.locked }

        val looks = loadLooks()
        // بصمة الإعدادات المعروضة والمظهر المطابق مرة واحدة
        // (5.4/6.6): كانت بصمة كل مظهر تُحسب ثلاث مرات في
        // البناء الواحد (فتح التصنيف، الترويسة، بطاقة المختار)
        val gradeSignature = ColorMath.effectiveSignature(grade)
        val matchedLook = looks.firstOrNull {
            ColorMath.effectiveSignature(it.grade) == gradeSignature
        }
        // مقطع جديد: افتح المكتبة على تصنيف فلتره الحالي حتى
        // يظهر المختار فوراً، وامسح بحث المقطع السابق؛ وإن طابق
        // مظهراً محفوظاً افتح على «مظهري» حيث بطاقته المختارة
        if (lastClipId != clip.id) {
            lastClipId = clip.id
            query = ""
            val current = ColorMath.presetById(grade.presetId)
            category = when {
                grade.lutId != null -> LUT_CAT
                matchedLook != null -> MINE
                current.id == "none" -> null
                else -> current.category
            }
        }

        val column = StudioUi.column(context).apply {
            setPadding(dp(14), dp(8), dp(14), dp(16))
        }
        val scroll = android.widget.ScrollView(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(290)
            )
            addView(column)
        }
        if (savedScrollClipId != clip.id) {
            savedScrollClipId = clip.id
            savedScrollY = 0
        }
        scroll.setOnScrollChangeListener { _, _, y, _, _ ->
            savedScrollY = y
        }
        if (savedScrollY > 0) {
            val restoreY = savedScrollY
            scroll.post { scroll.scrollTo(0, restoreY) }
        }

        // الترويسة + التنقل بين المقاطع
        val kind = when {
            clip.isImage -> "صورة"
            ClipMath.isFreeze(clip) -> "تجميد إطار"
            else -> "فيديو"
        }
        val header = StudioUi.row(context)
        val texts = StudioUi.column(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
            )
        }
        texts.addView(
            StudioUi.tv(
                context,
                "فلاتر وألوان • مقطع ${index + 1} من ${project.clips.size}",
                16f, StudioUi.TEXT, bold = true
            ).apply { maxLines = 1 }
        )
        texts.addView(
            StudioUi.tv(
                context,
                "$kind • ${clip.name} • " + (
                    matchedLook?.let { "المظهر: ${it.name}" }
                        ?: "الفلتر: " +
                            ColorMath.presetById(grade.presetId).name
                    ),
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

        if (clip.locked && !scopeAll) {
            column.addView(
                StudioUi.tv(
                    context, "المقطع مقفل — افتح القفل من الشريط السياقي للتعديل.",
                    13f, StudioUi.YELLOW, bold = true
                ).apply { setPadding(dp(4), dp(8), dp(4), dp(2)) }
            )
        }

        // نطاق التطبيق + السابق/التالي
        val scopeRow = StudioUi.row(context).apply {
            setPadding(0, dp(8), 0, 0)
        }
        // إعادة نقر النطاق/التبويب الحالي كانت تعيد بناء اللوحة
        // كلها وتفقد تركيز البحث بلا أي تغيير (6.6)
        scopeRow.addView(scopePill("المحدد فقط", !scopeAll) {
            if (scopeAll) {
                scopeAll = false
                host.refreshColorPanel()
            }
        })
        scopeRow.addView(scopePill("كل المقاطع", scopeAll) {
            if (!scopeAll) {
                scopeAll = true
                host.refreshColorPanel()
            }
        })
        if (project.clips.size > 1) {
            scopeRow.addView(StudioUi.pill(context, "السابق") {
                val prev = project.clips.getOrNull(index - 1)
                    ?: project.clips.last()
                host.selectColorClip(prev)
            })
            scopeRow.addView(StudioUi.pill(context, "التالي") {
                val next = project.clips.getOrNull(index + 1)
                    ?: project.clips.first()
                host.selectColorClip(next)
            })
        }
        column.addView(HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            addView(scopeRow)
        })
        if (scopeAll) {
            column.addView(note(
                "التعديلات تطبّق على كل المقاطع غير المقفلة" +
                    if (lockedCount > 0) " ($lockedCount مقفل يُتخطى)." else "."
            ))
        }

        // تبويبا اللوحة: فلاتر / تعديلات (بدل تمرير واحد طويل
        // تختلط فيه المكتبة بالمنزلقات والإعدادات)
        val tabRow = StudioUi.row(context).apply {
            setPadding(0, dp(8), 0, dp(2))
        }
        tabRow.addView(scopePill(
            "فلاتر (${ColorMath.PRESETS.size})", tabFilters
        ) {
            if (!tabFilters) {
                tabFilters = true
                host.refreshColorPanel()
            }
        })
        tabRow.addView(scopePill("تعديلات", !tabFilters) {
            if (tabFilters) {
                tabFilters = false
                host.refreshColorPanel()
            }
        })
        column.addView(tabRow)

        if (tabFilters) {
            addFiltersTab(column, clip, displayClip, grade, matchedLook, editable, looks)
        } else {
            addAdjustTab(
                column, clip, displayClip, grade, editable, lockedCount
            )
        }
        return StudioUi.panelRoot(context, header, scroll, 290)
    }

    /** تبويب الفلاتر: بحث + شرائح تصنيف + شبكة بطاقات + قوة. */
    private fun addFiltersTab(
        column: LinearLayout, clip: VideoClip, displayClip: VideoClip,
        grade: ColorGrade, matchedLook: ColorMath.SavedLook?,
        editable: Boolean,
        looks: List<ColorMath.SavedLook>
    ) {
        val grid = StudioUi.column(context)
        presetClick = { preset ->
            if (!editable) {
                host.toast("المقطع مقفل — افتح القفل أولاً")
            } else {
                // نقر المختار أصلاً كان يصنع معاملة تمسح
                // الإعادة بلا أي تغيير؛ لا تعديل إن كان كل
                // هدف عليه أصلاً بقوة ظاهرة
                val targets = editableTargets(clip)
                // مقطع بلا إعدادات لون أصلاً هو «طبيعي» فعلاً:
                // كان نقر «طبيعي» عليه يصنع معاملة وخطوة تراجع
                // ويمسح الإعادة بلا أي تغيير مرئي (6.0)
                val already = targets.all { target ->
                    val g = target.color
                    (g?.presetId ?: "none") == preset.id &&
                        (preset.id == "none" ||
                            (g?.presetStrength ?: 0f) >= 0.01f)
                }
                if (!already) {
                    host.beginEdit()
                    targetGrades(clip).forEach { g ->
                        g.lutId = null
                        g.presetId = preset.id
                        // قوة صفر مع فلتر جديد تعني لا أثر: ارفعها
                        if (preset.id != "none" &&
                            g.presetStrength < 0.01f
                        ) {
                            g.presetStrength = 1f
                        }
                    }
                    host.changedColor()
                    host.endEdit()
                    host.refreshColorPanel()
                }
            }
        }
        lookClick = { look ->
            if (!editable) {
                host.toast("المقطع مقفل — افتح القفل أولاً")
            } else {
                // مطبق أصلاً على كل هدف: لا معاملة أصلاً، فـ
                // beginEdit كان يمسح مكدس الإعادة بلا تغيير
                val targets = editableTargets(clip)
                if (targets.all {
                        (it.color ?: ColorGrade()) == look.grade
                    }
                ) {
                    host.toast("«${look.name}» مطبق أصلاً")
                } else {
                    host.beginEdit()
                    ColorOps.applyTo(
                        host.currentProject(), look.grade,
                        targets.map { it.id }
                    )
                    host.changedColor()
                    host.endEdit()
                    host.refreshColorPanel()
                }
            }
        }
        // مفتاح ونص بحث كل مظهر مرة واحدة لبناء اللوحة (6.0/6.6):
        // كان كل حرف بحث يعيد حساب بصمة إعدادات كل مظهر للبحث
        // عن نصه وللمقارنة بالمختار وللبطاقة نفسها
        val lookEntries = looks.map { look ->
            Triple(
                look,
                look.name + "|" + ColorMath.gradeSignature(look.grade),
                GeneratedAudio.normalizeArabic(
                    "${look.name} مظهري محفوظ"
                )
            )
        }
        // بطاقات مظاهر حُذفت/أُعيدت تسميتها لا تتراكم
        lookCardCache.keys.retainAll(lookEntries.map { it.second }.toSet())
        val selectedLookKey = matchedLook?.let {
            it.name + "|" + ColorMath.gradeSignature(it.grade)
        }
        fun rebuildGrid() {
            grid.removeAllViews()
            // «مظهري»: مظاهر المستخدم المحفوظة (بحث بالاسم)
            val cards: List<View> = if (category == MINE) {
                val words = GeneratedAudio.normalizeArabic(query)
                    .split(' ').filter { it.isNotEmpty() }
                val mine = lookEntries.filter { entry ->
                    words.all { it in entry.third }
                }
                if (mine.isEmpty()) {
                    grid.addView(note(
                        if (looks.isEmpty()) {
                            "لا مظاهر محفوظة بعد — اختر فلتراً أو عدّل " +
                                "الألوان ثم «حفظ المظهر الحالي» فيبقى " +
                                "هنا لكل مشاريعك."
                        } else {
                            "لا مظهر محفوظ يطابق البحث."
                        }
                    ))
                    return
                }
                mine.map { entry ->
                    lookCard(
                        entry.first, entry.second,
                        selectedLookKey == entry.second,
                        editable
                    )
                }
            } else if (category == LUT_CAT) {
                val words = GeneratedAudio.normalizeArabic(query)
                    .split(' ').filter { it.isNotEmpty() }
                val found = LutCatalog.ITEMS.filter { def ->
                    words.all {
                        it in GeneratedAudio.normalizeArabic(
                            "${def.name} LUT احترافي")
                    }
                }
                if (found.isEmpty()) {
                    grid.addView(note("لا فلتر LUT يطابق البحث."))
                    return
                }
                found.map { lutCard(clip, it, grade, editable) }
            } else {
                val found = ColorMath.filter(category, query)
                if (found.isEmpty()) {
                    grid.addView(note(
                        "لا فلتر يطابق البحث — جرّب كلمة أخرى أو تصنيفاً آخر."
                    ))
                    return
                }
                found.map { presetCard(clip, it, grade, editable) }
            }
            var i = 0
            var rowIndex = 0
            while (i < cards.size) {
                val row = if (rowIndex < rowPool.size) {
                    rowPool[rowIndex]
                } else {
                    StudioUi.row(context).apply {
                        gravity = Gravity.TOP
                    }.also { rowPool += it }
                }
                rowIndex++
                row.removeAllViews()
                for (j in 0 until 3) {
                    if (i + j < cards.size) {
                        val card = cards[i + j]
                        (card.parent as? ViewGroup)?.removeView(card)
                        row.addView(card)
                    } else {
                        row.addView(View(context).apply {
                            layoutParams = LinearLayout.LayoutParams(
                                0, 1, 1f
                            )
                        })
                    }
                }
                (row.parent as? ViewGroup)?.removeView(row)
                grid.addView(row)
                i += 3
            }
        }

        val search = EditText(context).apply {
            hint = "ابحث عن فلتر… (مثال: غروب، رمادي، بهتان)"
            setText(query)
            setSelection(text.length)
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
        // شرائح التصنيف تُحدَّث في مكانها (4.8): إعادة بناء
        // اللوحة كانت تفقد تركيز البحث وموضع التمرير
        val chipViews =
            mutableListOf<Triple<String?, android.widget.TextView, Boolean?>>()
        fun styleChips() {
            // خلفية الشريحة تُعاد فقط عند تغير حالتها (5.4)
            for (i in chipViews.indices) {
                val (value, view, was) = chipViews[i]
                val selected = category == value
                if (was == selected) continue
                chipViews[i] = Triple(value, view, selected)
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
            chipViews += Triple(value, view, null)
            chipRow.addView(view)
        }
        chip("الكل (${ColorMath.PRESETS.size})", null)
        chip("مظهري (${looks.size})", MINE)
        chip("LUT احترافي (${LutCatalog.ITEMS.size})", LUT_CAT)
        for (cat in ColorMath.CATEGORIES) {
            chip("$cat (${ColorMath.CATEGORY_COUNTS[cat] ?: 0})", cat)
        }
        styleChips()
        column.addView(HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            addView(chipRow)
        })

        column.addView(grid)
        rebuildGrid()

        val current = ColorMath.presetById(grade.presetId)
        if (current.hint.isNotEmpty()) {
            column.addView(note("${current.name}: ${current.hint}"))
        }

        // قوة الفلتر (أو قوة LUT عند اختياره)
        if (grade.lutId != null) {
            column.addView(slider(
                clip, "قوة فلتر LUT",
                value = (grade.lutStrength * 100).roundToInt(),
                min = 0, max = 100,
                format = { "$it%" },
                enabled = editable
            ) { g, v -> g.lutStrength = v / 100f })
            val lutDef = LutCatalog.byId(grade.lutId)
            column.addView(note(
                "فلتر LUT من ملف .cube حقيقي: المعاينة والتصدير " +
                    "من الجدول نفسه (lut3d)." +
                    (lutDef?.let { "\nالمصدر: ${it.name} — ${it.source}\n${it.url}" } ?: "")
            ))
        } else {
            column.addView(slider(
                clip,
                if (grade.presetId == "none") {
                    "قوة الفلتر (اختر فلتراً جاهزاً أولاً)"
                } else "قوة الفلتر",
                value = (grade.presetStrength * 100).roundToInt(),
                min = 0, max = 100,
                format = { "$it%" },
                enabled = editable && grade.presetId != "none"
            ) { g, v -> g.presetStrength = v / 100f })
        }

        val saveRow = StudioUi.row(context).apply {
            setPadding(0, dp(4), 0, 0)
        }
        saveRow.addView(StudioUi.pill(context, "حفظ المظهر الحالي في مظهري") {
            saveCurrentLook(displayClip)
        })
        column.addView(saveRow)

        column.addView(note(
            "مصادر فلاتر LUT الاحترافية (ملفات .cube حقيقية، " +
                "نسبة CC BY): " +
                LutCatalog.ITEMS.joinToString("؛ ") {
                    "${it.name}: ${it.source}"
                }
        ))

        column.addView(note(
            "النقر يطبّق الفلتر ويظهر فوراً في المعاينة ولو " +
                "متوقفاً، بنفس صيغة الألوان في التصدير (جدول " +
                "LUT مولّد منها). مصغرات البطاقات مشهد تجريبي " +
                "مرسوم داخل التطبيق بقوة 100%، لا لقطة من مقطعك. " +
                "التعديلات اليدوية تبقى فوق الفلتر. «مظهري» حتى " +
                "${ColorMath.MAX_SAVED_LOOKS} مظهراً باسم قابل " +
                "لإعادة التسمية من بطاقته."
        ))
    }

    /** بطاقة فلتر LUT ‏7.2: مصغرة من جدول .cube نفسه. */
    private fun lutCard(
        clip: VideoClip, def: LutCatalog.LutDef,
        grade: ColorGrade, editable: Boolean
    ): View {
        val selected = grade.lutId == def.id
        val box = StudioUi.column(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
            ).apply {
                marginStart = dp(3); marginEnd = dp(3)
                topMargin = dp(3); bottomMargin = dp(3)
            }
            setPadding(dp(4), dp(4), dp(4), dp(6))
            isClickable = true
            isFocusable = true
            alpha = if (editable) 1f else 0.45f
            background = GradientDrawable().apply {
                setColor(StudioUi.CARD)
                cornerRadius = dp(12).toFloat()
                if (selected) setStroke(dp(2), StudioUi.ORANGE)
            }
            contentDescription = "فلتر LUT ${def.name}"
            setOnClickListener {
                if (!editable) {
                    host.toast("المقطع مقفل — افتح القفل أولاً")
                } else {
                    host.beginEdit()
                    targetGrades(clip).forEach { g ->
                        g.lutId = def.id
                        g.presetId = "none"
                        if (g.lutStrength < 0.01f) g.lutStrength = 1f
                    }
                    host.changedColor()
                    host.endEdit()
                    host.refreshColorPanel()
                }
            }
            addView(ImageView(context).apply {
                setImageBitmap(lutThumbnail(def))
                scaleType = ImageView.ScaleType.CENTER_CROP
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(46)
                )
            })
            addView(StudioUi.tv(
                context, def.name, 12f,
                if (selected) StudioUi.ORANGE else StudioUi.TEXT,
                bold = true
            ).apply {
                gravity = Gravity.CENTER
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                setPadding(0, dp(4), 0, 0)
            })
        }
        return box
    }

    private fun lutThumbnail(def: LutCatalog.LutDef): Bitmap {
        val base = samplePixels ?: buildSample().also {
            samplePixels = it
        }
        // 7.2.1: مصغرة مخزنة في الكتالوج، لا تحليل/حساب متكرر
        return LutCatalog.thumbnail(
            context, def.id, base, SAMPLE_W, SAMPLE_H)
    }

    /** بطاقة فلتر مخزنة: مصغرة حقيقية بالصيغة نفسها + الاسم. */
    private fun presetCard(
        clip: VideoClip, preset: ColorMath.Preset,
        grade: ColorGrade, editable: Boolean
    ): View {
        val selected = grade.presetId == preset.id
        val views = cardCache.getOrPut(preset.id) {
            val title = StudioUi.tv(
                context, preset.name, 12f, StudioUi.TEXT, bold = true
            ).apply {
                gravity = Gravity.CENTER
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                setPadding(0, dp(4), 0, 0)
            }
            val box = StudioUi.column(context).apply {
                layoutParams = LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
                ).apply {
                    marginStart = dp(3)
                    marginEnd = dp(3)
                    topMargin = dp(3)
                    bottomMargin = dp(3)
                }
                setPadding(dp(4), dp(4), dp(4), dp(6))
                isClickable = true
                isFocusable = true
                contentDescription =
                    "فلتر ${preset.name} — ${preset.hint}"
                setOnClickListener { presetClick?.invoke(preset) }
                addView(ImageView(context).apply {
                    setImageBitmap(thumbnail(preset))
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, dp(46)
                    )
                })
                addView(title)
            }
            CardViews(box, title)
        }
        // تحديث المظهر فقط عند تغيره فعلاً
        if (views.selected != selected) {
            views.selected = selected
            views.box.background = GradientDrawable().apply {
                setColor(StudioUi.CARD)
                cornerRadius = dp(12).toFloat()
                if (selected) setStroke(dp(2), StudioUi.ORANGE)
            }
            views.title.setTextColor(
                if (selected) StudioUi.ORANGE else StudioUi.TEXT
            )
        }
        if (views.enabled != editable) {
            views.enabled = editable
            views.box.alpha = if (editable) 1f else 0.45f
        }
        return views.box
    }

    /** بطاقة مظهر محفوظ مخزنة: مصغرة بإعداداته + تطبيق/حذف. */
    private fun lookCard(
        look: ColorMath.SavedLook, key: String,
        selected: Boolean, editable: Boolean
    ): View {
        val views = lookCardCache.getOrPut(key) {
            val title = StudioUi.tv(
                context, look.name, 12f, StudioUi.TEXT, bold = true
            ).apply {
                gravity = Gravity.CENTER
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                setPadding(0, dp(4), 0, 0)
            }
            // البطاقة تحمل مظهرها الحالي: إعادة التسمية/الحذف
            // تقرأانه منها لا من نسخة قديمة عند البناء
            lateinit var holder: LookCardViews
            val box = StudioUi.column(context).apply {
                layoutParams = LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
                ).apply {
                    marginStart = dp(3)
                    marginEnd = dp(3)
                    topMargin = dp(3)
                    bottomMargin = dp(3)
                }
                setPadding(dp(4), dp(4), dp(4), dp(6))
                isClickable = true
                isFocusable = true
                contentDescription =
                    "مظهر محفوظ ${look.name} — نقر للتطبيق"
                setOnClickListener { lookClick?.invoke(holder.look) }
                addView(ImageView(context).apply {
                    setImageBitmap(thumbnailFor(
                        "look:" + ColorMath.gradeSignature(look.grade),
                        ColorMath.effective(look.grade)
                    ))
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, dp(46)
                    )
                })
                addView(title)
                val actions = StudioUi.row(context).apply {
                    gravity = Gravity.CENTER
                }
                actions.addView(
                    StudioUi.tv(context, "إعادة تسمية", 11f, StudioUi.MUTED)
                        .apply {
                            gravity = Gravity.CENTER
                            minimumHeight = dp(32)
                            isClickable = true
                            isFocusable = true
                            contentDescription =
                                "إعادة تسمية المظهر المحفوظ ${look.name}"
                            setPadding(dp(4), dp(2), dp(4), 0)
                            setOnClickListener {
                                renameLookDialog(holder.look)
                            }
                        }
                )
                actions.addView(
                    StudioUi.tv(context, "حذف", 11f, StudioUi.MUTED).apply {
                        gravity = Gravity.CENTER
                        minimumHeight = dp(32)
                        isClickable = true
                        isFocusable = true
                        contentDescription =
                            "حذف المظهر المحفوظ ${look.name}"
                        setPadding(dp(4), dp(2), dp(4), 0)
                        setOnClickListener {
                            val target = holder.look
                            val kept = loadLooks().filterNot {
                                it.name == target.name &&
                                    ColorMath.gradeSignature(it.grade) ==
                                    ColorMath.gradeSignature(target.grade)
                            }
                            storeLooks(kept)
                            host.toast("حُذف «${target.name}» من مظهري")
                            host.refreshColorPanel()
                        }
                    }
                )
                addView(actions)
            }
            holder = LookCardViews(box, title, look)
            holder
        }
        views.look = look
        // تحديث المظهر فقط عند تغيره فعلاً
        if (views.selected != selected) {
            views.selected = selected
            views.box.background = GradientDrawable().apply {
                setColor(StudioUi.CARD)
                cornerRadius = dp(12).toFloat()
                if (selected) setStroke(dp(2), StudioUi.ORANGE)
            }
            views.title.setTextColor(
                if (selected) StudioUi.ORANGE else StudioUi.TEXT
            )
        }
        if (views.enabled != editable) {
            views.enabled = editable
            views.box.alpha = if (editable) 1f else 0.45f
        }
        return views.box
    }

    /** إعادة تسمية مظهر محفوظ (4.8) بتحقق الاسم في ColorMath. */
    private fun renameLookDialog(look: ColorMath.SavedLook) {
        val input = EditText(context).apply {
            setText(look.name)
            setSelection(text.length)
            hint = "اسم المظهر"
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setSingleLine(true)
        }
        AlertDialog.Builder(context)
            .setTitle("إعادة تسمية «${look.name}»")
            .setView(input)
            .setPositiveButton("حفظ") { _, _ ->
                if (ColorMath.cleanLookName(input.text.toString()) ==
                    look.name
                ) {
                    // الاسم نفسه: كان يُخزَّن ويُعاد بناء اللوحة عبثاً
                    host.toast("الاسم نفسه — لا تغيير")
                    return@setPositiveButton
                }
                val renamed = ColorMath.renameLook(
                    loadLooks(), look, input.text.toString()
                )
                if (renamed == null) {
                    host.toast(
                        "اسم غير صالح أو مستعمل لمظهر آخر — " +
                            "جرّب اسماً آخر"
                    )
                } else {
                    storeLooks(renamed)
                    host.toast(
                        "صار الاسم «${ColorMath.cleanLookName(
                            input.text.toString()
                        )}»"
                    )
                    host.refreshColorPanel()
                }
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    /**
     * حفظ إعدادات المقطع المعروض الحالية (تُقرأ حية لا من نسخة
     * اللوحة: منزلق قد يكون أنشأ الإعدادات بعد بناء اللوحة)
     * كمظهر شخصي دائم لكل المشاريع.
     */
    private fun saveCurrentLook(displayClip: VideoClip) {
        val grade = ColorOps.gradeOf(displayClip)
        if (ColorMath.isIdentity(grade)) {
            host.toast(
                "لا مظهر لحفظه — اختر فلتراً أو عدّل الألوان أولاً"
            )
            return
        }
        val looks = loadLooks()
        // بالأثر الفعلي لا بشكل الإعدادات: قوة «طبيعي» أو فلتر
        // بقوة صفر كانا يحفظان نفس النتيجة مظهرين مكررين
        val signature = ColorMath.effectiveSignature(grade)
        looks.firstOrNull {
            ColorMath.effectiveSignature(it.grade) == signature
        }?.let {
            category = MINE
            tabFilters = true
            host.toast("محفوظ أصلاً باسم «${it.name}»")
            host.refreshColorPanel()
            return
        }
        if (looks.size >= ColorMath.MAX_SAVED_LOOKS) {
            host.toast(
                "مظهري ممتلئة (${ColorMath.MAX_SAVED_LOOKS}) — " +
                    "احذف مظهراً أولاً"
            )
            return
        }
        val name = ColorMath.nextLookName(looks.map { it.name })
        storeLooks(looks + ColorMath.SavedLook(name, grade))
        category = MINE
        tabFilters = true
        host.toast("حُفظ «$name» في مظهري — تجده في كل مشاريعك")
        host.refreshColorPanel()
    }

    private fun loadLooks(): List<ColorMath.SavedLook> =
        looksCache ?: context
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_LOOKS, "")
            .orEmpty()
            .lines()
            .mapNotNull { ColorMath.decodeLook(it) }
            .take(ColorMath.MAX_SAVED_LOOKS)
            .also { looksCache = it }

    private fun storeLooks(looks: List<ColorMath.SavedLook>) {
        looksCache = looks
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(
                KEY_LOOKS,
                looks.joinToString("\n") { ColorMath.encodeLook(it) }
            )
            .apply()
    }

    /** تبويب التعديلات: منزلقات + نسخ/لصق/تطبيق/إعادة تعيين. */
    private fun addAdjustTab(
        column: LinearLayout, clip: VideoClip, displayClip: VideoClip,
        grade: ColorGrade, editable: Boolean, lockedCount: Int
    ) {
        val project = host.currentProject()
        column.addView(sectionTitle("تعديلات فوق الفلتر"))
        column.addView(bipolar(clip, "السطوع", grade.brightness, editable) {
            g, v -> g.brightness = v
        })
        column.addView(bipolar(clip, "التباين", grade.contrast, editable) {
            g, v -> g.contrast = v
        })
        column.addView(bipolar(clip, "التشبع", grade.saturation, editable) {
            g, v -> g.saturation = v
        })
        column.addView(bipolar(
            clip, "الحرارة (دافئ + / بارد −)", grade.temperature, editable
        ) { g, v -> g.temperature = v })
        column.addView(bipolar(
            clip, "الصبغة (وردي + / أخضر −)", grade.tint, editable
        ) { g, v -> g.tint = v })
        column.addView(slider(
            clip, "دوران الألوان",
            value = grade.hueDeg.roundToInt(), min = -60, max = 60,
            format = { if (it > 0) "+$it°" else "$it°" },
            enabled = editable
        ) { g, v -> g.hueDeg = v.toFloat() })
        column.addView(bipolar(clip, "الظلال", grade.shadows, editable) {
            g, v -> g.shadows = v
        })
        column.addView(bipolar(clip, "الإضاءات", grade.highlights, editable) {
            g, v -> g.highlights = v
        })
        column.addView(slider(
            clip, "البهتان",
            value = (grade.fade * 100).roundToInt(), min = 0, max = 100,
            format = { "$it%" }, enabled = editable
        ) { g, v -> g.fade = v / 100f })
        column.addView(slider(
            clip, "الحدة",
            value = (grade.sharpness * 100).roundToInt(), min = 0, max = 100,
            format = { "$it%" }, enabled = editable
        ) { g, v -> g.sharpness = v / 100f })
        column.addView(slider(
            clip, "تمويه خفيف",
            value = (grade.blur * 100).roundToInt(), min = 0, max = 100,
            format = { "$it%" }, enabled = editable
        ) { g, v -> g.blur = v / 100f })

        // نسخ/لصق/تطبيق/إعادة تعيين
        column.addView(sectionTitle("إعدادات"))
        val actionRow = StudioUi.row(context)
        actionRow.addView(StudioUi.pill(context, "حفظ كمظهر") {
            saveCurrentLook(displayClip)
        })
        actionRow.addView(StudioUi.pill(context, "نسخ الإعدادات") {
            // من المقطع المعروض قيمه لا المحدد المقفل عند نطاق الكل
            clipboard = ColorOps.gradeOf(displayClip)
            host.toast("نُسخت إعدادات «${clip.name}» — الصقها على مقطع آخر")
            host.refreshColorPanel()
        })
        actionRow.addView(
            StudioUi.pill(context, if (scopeAll) "لصق على الكل" else "لصق") {
                val copied = clipboard
                if (copied == null) {
                    host.toast("انسخ إعدادات مقطع أولاً")
                    return@pill
                }
                if (!editable) {
                    host.toast("المقطع مقفل — افتح القفل أولاً")
                    return@pill
                }
                // لا هدف يتغير فعلاً: لا معاملة تمسح الإعادة
                val targetClips = editableTargets(clip)
                if (targetClips.all {
                        (it.color ?: ColorGrade()) == copied
                    }
                ) {
                    host.toast("الإعدادات نفسها مطبقة أصلاً")
                    return@pill
                }
                host.beginEdit()
                val changed = ColorOps.applyTo(
                    project, copied, targetClips.map { it.id }
                )
                host.changedColor()
                host.endEdit()
                host.toast(
                    when (changed) {
                        0 -> "الإعدادات نفسها مطبقة أصلاً"
                        1 -> "لُصقت الإعدادات على المقطع"
                        else -> "لُصقت الإعدادات على $changed مقاطع"
                    }
                )
                host.refreshColorPanel()
            }.apply { alpha = if (clipboard != null) 1f else 0.45f }
        )
        actionRow.addView(StudioUi.pill(context, "تطبيق على الكل") {
            val sourceGrade = ColorOps.gradeOf(displayClip)
            val anyChange = project.clips.any {
                !it.locked && (it.color ?: ColorGrade()) != sourceGrade
            }
            if (!anyChange) {
                host.toast(
                    if (project.clips.all { it.locked }) {
                        "لا مقاطع قابلة للتعديل — الكل مقفل"
                    } else {
                        "إعدادات هذا المقطع مطبقة على الكل أصلاً"
                    }
                )
                return@pill
            }
            host.beginEdit()
            val changed = ColorOps.applyTo(
                project, sourceGrade, project.clips.map { it.id }
            )
            host.changedColor()
            host.endEdit()
            host.toast(
                if (changed == 0) {
                    if (project.clips.all { it.locked }) {
                        "لا مقاطع قابلة للتعديل — الكل مقفل"
                    } else {
                        "إعدادات هذا المقطع مطبقة على الكل أصلاً"
                    }
                } else {
                    "طُبّقت إعدادات هذا المقطع على $changed مقطعاً" +
                        if (lockedCount > 0) " (تُخطي $lockedCount مقفل)" else ""
                }
            )
            host.refreshColorPanel()
        })
        actionRow.addView(StudioUi.pill(context, "إعادة تعيين") {
            if (!editable) {
                host.toast("المقطع مقفل — افتح القفل أولاً")
                return@pill
            }
            val targetClips = editableTargets(clip)
            if (targetClips.all {
                    (it.color ?: ColorGrade()) == ColorGrade()
                }
            ) {
                host.toast(
                    "لا شيء لإعادة تعيينه — الإعدادات افتراضية أصلاً"
                )
                return@pill
            }
            host.beginEdit()
            ColorOps.reset(project, targetClips.map { it.id })
            host.changedColor()
            host.endEdit()
            host.refreshColorPanel()
        })
        column.addView(HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            addView(actionRow)
        })

        column.addView(note(
            "المعاينة حية بنفس صيغة الألوان في التصدير (جدول LUT " +
                "مولّد منها). الحدة والتمويه تقريبيان بين المعاينة " +
                "والتصدير. قد يبلغ مجموع الفلتر والتعديل حدّه " +
                "الأقصى فلا يزيد أثر المنزلق بعدها. التراجع يشمل " +
                "كل تعديل لوني."
        ))
    }

    private fun scopePill(
        label: String, selected: Boolean, onClick: () -> Unit
    ): View = StudioUi.pill(
        context, label,
        bg = if (selected) StudioUi.ORANGE else StudioUi.CARD2,
        color = if (selected) Color.WHITE else StudioUi.TEXT,
        onClick = onClick
    )

    /** منزلق ثنائي القطب -100..100 لقيمة -1..1. */
    private fun bipolar(
        clip: VideoClip,
        label: String,
        current: Float,
        enabled: Boolean,
        setter: (ColorGrade, Float) -> Unit
    ): View = slider(
        clip, label,
        value = (current * 100).roundToInt(), min = -100, max = 100,
        format = { if (it > 0) "+$it" else "$it" },
        enabled = enabled
    ) { g, v -> setter(g, v / 100f) }

    private fun slider(
        clip: VideoClip,
        label: String,
        value: Int,
        min: Int,
        max: Int,
        format: (Int) -> String,
        enabled: Boolean,
        setter: (ColorGrade, Int) -> Unit
    ): View {
        // SeekBar يبدأ من صفر: إزاحة للمنزلقات ثنائية القطب.
        // المعاملة كسولة (4.8): لمس المنزلق بلا تحريك كان
        // beginEdit يمسح مكدس الإعادة رغم عدم تغير شيء،
        // فتبدأ عند أول قيمة تختلف عن الابتدائية فعلاً
        var began = false
        val row = StudioUi.sliderRow(
            context, label,
            max = max - min,
            value = value - min,
            format = { format(it + min) },
            onStart = { },
            onChange = { progress ->
                if (!began && progress + min != value) {
                    began = true
                    host.beginEdit()
                }
                if (began) {
                    targetGrades(clip).forEach {
                        setter(it, progress + min)
                    }
                    host.changedColor()
                }
            },
            onStop = { if (began) host.endEdit() },
            enabled = enabled
        )
        return row.root
    }

    companion object {
        private const val MINE = "مظهري"
        private const val LUT_CAT = "LUT احترافي"
        private const val PREFS = "laqta_saved_looks"
        private const val KEY_LOOKS = "looks"

        /**
         * مصغرات البطاقات مخزنة مرة واحدة (134 صورة 96×64 صغيرة،
         * تُحسب كسولاً للظاهر فقط): مشهد تجريبي واحد — سماء
         * وشمس وجبال وأرض وشريط ألوان مرجعي — تطبق عليه صيغة
         * كل فلتر نفسها بقوة 100% عبر [ColorMath.applyToPixels]،
         * فالمصغرة معاينة حسابية حقيقية لا لون تسمية.
         */
        private val thumbnails = mutableMapOf<String, Bitmap>()
        private var samplePixels: IntArray? = null
        private const val SAMPLE_W = 96
        private const val SAMPLE_H = 64

        private fun thumbnail(preset: ColorMath.Preset): Bitmap =
            thumbnailFor(
                preset.id,
                ColorMath.effective(
                    ColorGrade(presetId = preset.id, presetStrength = 1f)
                )
            )

        private fun thumbnailFor(
            key: String, eff: ColorMath.Effective
        ): Bitmap {
            // مظاهر محذوفة لا تتراكم مصغراتها في الذاكرة للأبد؛
            // السقف يتبع الكتالوج+«مظهري» (6.6: 160 الثابت صار
            // أقل من 134 فلتراً+36 مظهراً فكان يمسح مصغرات
            // المظاهر كلها ويعيد حسابها مع كل بطاقة جديدة)
            if (key !in thumbnails && thumbnails.size >=
                ColorMath.PRESETS.size + ColorMath.MAX_SAVED_LOOKS + 8
            ) {
                thumbnails.keys.removeAll { it.startsWith("look:") }
            }
            return thumbnails.getOrPut(key) {
            val base = samplePixels ?: buildSample().also {
                samplePixels = it
            }
            val graded = ColorMath.applyToPixels(
                base, SAMPLE_W, SAMPLE_H, eff
            )
            Bitmap.createBitmap(
                graded, SAMPLE_W, SAMPLE_H, Bitmap.Config.ARGB_8888
            )
            }
        }

        private fun buildSample(): IntArray {
            val px = IntArray(SAMPLE_W * SAMPLE_H)
            fun argb(r: Int, g: Int, b: Int): Int =
                (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            for (y in 0 until SAMPLE_H) {
                for (x in 0 until SAMPLE_W) {
                    val fx = x.toFloat() / SAMPLE_W
                    val fy = y.toFloat() / SAMPLE_H
                    px[y * SAMPLE_W + x] = when {
                        // شريط ألوان مرجعي أسفل المشهد
                        fy > 0.88f -> when ((fx * 6).toInt()) {
                            0 -> argb(220, 60, 50)
                            1 -> argb(240, 160, 40)
                            2 -> argb(240, 220, 80)
                            3 -> argb(70, 180, 90)
                            4 -> argb(50, 110, 220)
                            else -> argb(150, 80, 200)
                        }
                        // شمس
                        (fx - 0.72f) * (fx - 0.72f) +
                            (fy - 0.30f) * (fy - 0.30f) < 0.012f ->
                            argb(255, 214, 90)
                        // جبال
                        fy > 0.62f - kotlin.math.abs(fx - 0.30f) * 0.55f &&
                            fy < 0.72f -> argb(90, 105, 140)
                        fy > 0.66f - kotlin.math.abs(fx - 0.78f) * 0.45f &&
                            fy < 0.72f -> argb(70, 90, 125)
                        // أرض خضراء
                        fy >= 0.72f -> argb(
                            60 + (fy * 60).toInt(), 150, 70
                        )
                        // سماء متدرجة
                        else -> argb(
                            (70 + fy * 120).toInt(),
                            (140 + fy * 80).toInt(),
                            235
                        )
                    }
                }
            }
            return px
        }
    }
}
