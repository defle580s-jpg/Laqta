package com.tharunbirla.librecuts.utils

import android.app.Activity
import android.content.Context
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View

/**
 * حالة الاهتزاز مخزنة (3.8): كانت تُقرأ من SharedPreferences
 * مع كل لمسة وكل تيك سحب/تمرير — عبء متكرر في أحرّ مسارات
 * الحركة. تُقرأ مرة وتُحدَّث عند تغيّر الإعداد نفسه.
 */
private object HapticCache {
    @Volatile var enabled: Boolean? = null
    // مرجع قوي للمستمع (6.8): النظام يحتفظ بمستمعي
    // التفضيلات بمرجع ضعيف، فالمستمع المجهول كان قد
    // يُجمع بالقمامة فيتوقف إعداد الاهتزاز عن الأثر
    // حتى إعادة تشغيل التطبيق — إعداد بلا أثر.
    var listener:
        android.content.SharedPreferences
            .OnSharedPreferenceChangeListener? = null
}

fun View.isHapticFeedbackEnabled(): Boolean {
    HapticCache.enabled?.let { return it }
    synchronized(HapticCache) {
        HapticCache.enabled?.let { return it }
        val prefs = context.applicationContext
            .getSharedPreferences("librecuts_prefs", Context.MODE_PRIVATE)
        val value = prefs.getBoolean("haptic_feedback", true)
        if (HapticCache.listener == null) {
            val listener =
                android.content.SharedPreferences
                    .OnSharedPreferenceChangeListener { p, key ->
                        if (key == "haptic_feedback") {
                            HapticCache.enabled =
                                p.getBoolean("haptic_feedback", true)
                        }
                    }
            HapticCache.listener = listener
            prefs.registerOnSharedPreferenceChangeListener(listener)
        }
        HapticCache.enabled = value
        return value
    }
}

/**
 * Performs haptic feedback only if enabled in user settings.
 */
fun View.performAppHapticFeedback(
    feedbackConstant: Int,
    flags: Int = HapticFeedbackConstants.FLAG_IGNORE_GLOBAL_SETTING
): Boolean {
    return if (isHapticFeedbackEnabled()) {
        this.performHapticFeedback(feedbackConstant, flags)
    } else {
        false
    }
}

/**
 * Adds a bounce scale animation and haptic feedback to a view on touch.
 */
fun View.setBounceClickListener(onClick: () -> Unit) {
    // نقر حقيقي مسجل (3.8): اللمس وحده كان يجعل بطاقات
    // الرئيسية وإعدادات «المزيد» صامتة لقارئ الشاشة/لوحة
    // المفاتيح لأن performClick لا يجد مستمعاً
    this.setOnClickListener { onClick() }
    this.setOnTouchListener { v, event ->
        // داخل الحدود؟ (5.0) الخروج بالإصبع يعيد الحجم فوراً
        // ويلغي النقر والاهتزاز، وحالة pressed تُفعَّل فتظهر
        // موجة اللمس التي كان استهلاك اللمس يحجبها
        val inside = event.x >= 0 && event.x <= v.width &&
            event.y >= 0 && event.y <= v.height
        when (event.action) {
            MotionEvent.ACTION_DOWN -> {
                v.isPressed = true
                v.animate().cancel()
                v.animate().scaleX(0.92f).scaleY(0.92f).setDuration(100).start()
            }
            MotionEvent.ACTION_MOVE -> {
                if (!inside && v.isPressed) {
                    v.isPressed = false
                    v.animate().cancel()
                    v.animate().scaleX(1f).scaleY(1f).setDuration(100).start()
                }
            }
            MotionEvent.ACTION_UP -> {
                val wasPressed = v.isPressed
                v.isPressed = false
                v.animate().cancel()
                v.animate().scaleX(1f).scaleY(1f).setDuration(100).start()
                if (inside && wasPressed) {
                    if (v.isHapticFeedbackEnabled()) {
                        v.performHapticFeedback(
                            HapticFeedbackConstants.VIRTUAL_KEY,
                            HapticFeedbackConstants.FLAG_IGNORE_GLOBAL_SETTING
                        )
                    }
                    v.performClick()
                }
            }
            MotionEvent.ACTION_CANCEL -> {
                v.isPressed = false
                v.animate().cancel()
                v.animate().scaleX(1f).scaleY(1f).setDuration(100).start()
            }
        }
        true
    }
}

/**
 * إعداد «محرر ملء الشاشة» من «المزيد» (5.0): كان يُطبَّق في
 * استديو الفيديو وحده رغم أن وصفه «أثناء التحرير» عاماً،
 * فصار مساعداً واحداً للمحررات الثلاثة والمسح من الحافة
 * يُظهر الشريطين مؤقتاً.
 */
fun Activity.applyFullscreenEditorSetting() {
    if (!getSharedPreferences("librecuts_prefs", Context.MODE_PRIVATE)
            .getBoolean("fullscreen_editor", false)
    ) return
    val controller = androidx.core.view.WindowCompat
        .getInsetsController(window, window.decorView)
    controller.systemBarsBehavior =
        androidx.core.view.WindowInsetsControllerCompat
            .BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
    controller.hide(
        androidx.core.view.WindowInsetsCompat.Type.systemBars()
    )
}

/**
 * Standardized light haptic feedback for continuous scrubbing or dragging.
 */
fun View.performHapticLight() {
    if (isHapticFeedbackEnabled()) {
        this.performHapticFeedback(
            HapticFeedbackConstants.CLOCK_TICK,
            HapticFeedbackConstants.FLAG_IGNORE_GLOBAL_SETTING
        )
    }
}

/**
 * Standardized haptic feedback for selection or important clicks.
 */
fun View.performHapticClick() {
    if (isHapticFeedbackEnabled()) {
        this.performHapticFeedback(
            HapticFeedbackConstants.VIRTUAL_KEY,
            HapticFeedbackConstants.FLAG_IGNORE_GLOBAL_SETTING
        )
    }
}

