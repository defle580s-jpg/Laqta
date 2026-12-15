package com.tharunbirla.librecuts.studio

/**
 * عمليات تحسين المقطع النقية (2.4): نطاق محدد/كل، تطبيق
 * على الكل، إعادة تعيين. القفل يُحترم دائماً، والتراجع
 * مسؤولية الواجهة (لقطات JSON تشمل التحسين كما هو).
 */
object EnhanceOps {

    /** تحسين كل هدف قابل للكتابة (يُنشأ عند أول تعديل فقط). */
    fun targets(
        project: StudioProject, selected: VideoClip, scopeAll: Boolean
    ): List<ClipEnhance> {
        val scope = if (scopeAll) project.clips else listOf(selected)
        return scope.filter { !it.locked }.map { clip ->
            clip.enhance ?: ClipEnhance().also { clip.enhance = it }
        }
    }

    fun editableCount(
        project: StudioProject, selected: VideoClip, scopeAll: Boolean
    ): Int {
        val scope = if (scopeAll) project.clips else listOf(selected)
        return scope.count { !it.locked }
    }

    /**
     * تطبيق تحسين المقطع المصدر على كل غير المقفل.
     * يعيد عدد المتغيرة فعلاً فقط.
     */
    fun applyToAll(
        project: StudioProject, sourceClipId: String
    ): Int {
        val source = project.clipById(sourceClipId) ?: return 0
        val se = EnhanceMath.enhanceOf(source)
        var changed = 0
        project.clips.forEach { clip ->
            if (clip.locked) return@forEach
            if (EnhanceMath.enhanceOf(clip) == se) return@forEach
            clip.enhance = se.copy()
            changed++
        }
        if (changed > 0) project.normalize()
        return changed
    }

    /** إعادة تعيين تحسين مقاطع النطاق غير المقفلة. */
    fun reset(
        project: StudioProject, selected: VideoClip, scopeAll: Boolean
    ): Int {
        val scope = if (scopeAll) project.clips else listOf(selected)
        var changed = 0
        scope.forEach { clip ->
            if (clip.locked) return@forEach
            if (clip.enhance == null) return@forEach
            clip.enhance = null
            changed++
        }
        return changed
    }
}
