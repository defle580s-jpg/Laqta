package com.tharunbirla.librecuts.studio

import android.content.Context
import com.google.gson.Gson
import com.google.gson.GsonBuilder
import java.io.File

/** حفظ/فتح مسودات الاستديو JSON داخل filesDir/studio_drafts. */
object DraftStore {
    private val gson: Gson = GsonBuilder().create()

    // ترتيب لقطات الحفظ ومنع بعث المحذوفة (مراجعة معمارية):
    // كل لقطة تحجز مراجعة لحظة إنشائها (لا لحظة وصولها للقرص)،
    // فحفظ تلقائي قديم في الطابور لا يكتب فوق لقطة أحدث كتبها
    // حوار المسودات، والحذف يضع شاهداً عند آخر مراجعة محجوزة
    // فلا تُحيي كتابة سابقة للحذفِ المسودةَ. لقطة تُنشأ بعد
    // الحذف (تعديل جديد مقصود) مراجعتها أعلى فتُقبل وتمسح الشاهد.
    private val claimedRevision = HashMap<String, Long>()
    private val writtenRevision = HashMap<String, Long>()
    private val deletedAtRevision = HashMap<String, Long>()

    /** حجز مراجعة لقطة لحظة إنشائها؛ مرّرها إلى [saveJson]. */
    @Synchronized
    fun claimRevision(id: String): Long {
        val safe = safeId(id)
        val next = (claimedRevision[safe] ?: 0L) + 1L
        claimedRevision[safe] = next
        return next
    }

    private fun dir(context: Context): File =
        File(context.filesDir, "studio_drafts").apply { if (!exists()) mkdirs() }

    fun toJson(project: StudioProject): String = gson.toJson(project)

    fun fromJson(json: String): StudioProject? = try {
        gson.fromJson(json, StudioProject::class.java)?.apply {
            // Gson قد يترك قوائم null من مسودات قديمة/ناقصة
            if (clips == null) clips = mutableListOf()
            if (audioClips == null) audioClips = mutableListOf()
            if (textItems == null) textItems = mutableListOf()
            if (overlayItems == null) overlayItems = mutableListOf()
            // عناصر null داخل القوائم وقوائم كي فريم null يعالجها normalize
            // (التكرار هنا قبلها كان ينهار على عنصر null فيُسقط المسودة كلها)
            normalize()
        }
    } catch (e: Exception) {
        null
    }

    fun save(context: Context, project: StudioProject): Boolean {
        // إعادة تسمية/نسخ مسودة حُذفت بعد قراءتها لا تُحييها:
        // الحفظ الداخلي بلا لقطة محجوزة قبل الحذف يُرفض مع الشاهد
        // الفحص والحجز تحت نفس القفل: حذف بينهما كان يجعل
        // الحجز أعلى من الشاهد فيُحيي المسودة رغم الحذف
        val revision = synchronized(this) {
            if (deletedAtRevision.containsKey(safeId(project.id))) {
                return false
            }
            claimRevision(project.id)
        }
        project.updatedAt = System.currentTimeMillis()
        return saveJson(context, project.id, toJson(project), revision)
    }

    /**
     * كتابة JSON جاهز (لقطة من الخيط الرئيسي) بأمان من خيط خلفي.
     * ملف مؤقت فريد لكل كتابة + rename ذري بلا حذف مسبق: حفظان متزامنان
     * (مؤجل + onPause) كانا يتشاركان نفس tmp ويحذفان الوجهة قبل rename
     * فيضيع أو يتلف أحدث حفظ. synchronized يرتب الكتابات داخل العملية.
     */
    fun exists(context: Context, id: String): Boolean =
        File(dir(context), "${safeId(id)}.json").isFile

    private fun safeId(id: String): String =
        id.filter { it.isLetterOrDigit() || it == '-' || it == '_' }
            .ifEmpty { newId() }

    /**
     * [revision] من [claimRevision] لحظة إنشاء اللقطة. لقطة أقدم
     * من آخر مكتوبة ناجحة تُتخطى وتعيد true (الأحدث محفوظة
     * أصلاً)، ولقطة سابقة لحذف المسودة تُرفض بـfalse.
     */
    @Synchronized
    fun saveJson(
        context: Context, id: String, json: String,
        revision: Long = claimRevision(id)
    ): Boolean = saveJsonInDir(dir(context), id, json, revision)

    /**
     * قلب [saveJson] بلا Context ليُختبر فشل الالتزام بعد كتابة
     * المؤقت (CodeRabbit ج3): [commit] ينقل المؤقت للوجهة،
     * وfalse/استثناء منه فشلٌ يبقي الشاهد ولا يحدّث المكتوبة.
     */
    @Synchronized
    internal fun saveJsonInDir(
        dir: File, id: String, json: String, revision: Long,
        commit: (tmp: File, dest: File) -> Boolean = { tmp, dest ->
            // بعض أنظمة الملفات لا تستبدل بالrename: انسخ ثم احذف
            if (tmp.renameTo(dest)) true
            else { tmp.copyTo(dest, overwrite = true); tmp.delete(); true }
        }
    ): Boolean {
        val safeId = safeId(id)
        val tombstone = deletedAtRevision[safeId]
        if (tombstone != null && revision <= tombstone) return false
        // الشاهد يبقى أثناء الكتابة وعند فشلها (CodeRabbit ج2):
        // إزالته قبل نجاحها كانت تفتح الباب لحفظ أقدم في الطابور
        // (مراجعته <= الشاهد لكنه يصل بعد فشل الأحدث) فيُحيي
        // المحذوفة. يُزال فقط بعد نجاح الكتابة أدناه.
        if (revision < (writtenRevision[safeId] ?: 0L)) return true
        val tmp = File(dir, "$safeId.${System.nanoTime()}.tmp")
        return try {
            tmp.writeText(json)
            if (!commit(tmp, File(dir, "$safeId.json"))) {
                tmp.delete()
                return false
            }
            writtenRevision[safeId] = revision
            deletedAtRevision.remove(safeId)
            true
        } catch (e: Exception) {
            tmp.delete()
            false
        }
    }

    fun load(context: Context, id: String): StudioProject? {
        val f = File(dir(context), "${safeId(id)}.json")
        if (!f.isFile || f.length() > MAX_DRAFT_BYTES) return null
        return try { fromJson(f.readText()) } catch (e: Exception) { null }
    }

    // مسودة حقيقية بأقصى السقوف بضعة MB؛ ملف أضخم تالف/
    // مصنوع وقراءته كاملة في list() كانت تنهار بالذاكرة
    // قبل أن يصل normalize أصلاً (2.6)
    private const val MAX_DRAFT_BYTES = 16L * 1024 * 1024

    /** كل المسودات، الأحدث أولاً. التالفة تُتخطى. */
    fun list(context: Context): List<StudioProject> =
        (dir(context).listFiles { f -> f.name.endsWith(".json") } ?: emptyArray())
            .filter { it.length() <= MAX_DRAFT_BYTES }
            .mapNotNull { f -> try { fromJson(f.readText()) } catch (e: Exception) { null } }
            .sortedByDescending { it.updatedAt }

    /** عدّ سريع للرئيسية بلا تحليل JSON كل المسودات (3.8). */
    fun count(context: Context): Int =
        (dir(context).listFiles { f -> f.name.endsWith(".json") }
            ?: emptyArray())
            .count { it.length() in 1..MAX_DRAFT_BYTES }

    /**
     * حذف نهائي: الشاهد عند آخر مراجعة محجوزة يمنع أي حفظ في
     * الطابور أُنشئ قبل الحذف من إعادة إنشاء الملف بعده.
     * true إن غاب الملف بعد المحاولة فعلاً.
     */
    fun delete(context: Context, id: String): Boolean =
        deleteInDir(dir(context), id)

    /** قلب [delete] بلا Context للاختبار (CodeRabbit ج3). */
    @Synchronized
    internal fun deleteInDir(dir: File, id: String): Boolean {
        val safe = safeId(id)
        deletedAtRevision[safe] = claimedRevision[safe] ?: 0L
        val dest = File(dir, "$safe.json")
        dest.delete()
        return !dest.exists()
    }

    /** إعادة تسمية مسودة محفوظة؛ false إن غابت أو الاسم فارغ. */
    fun rename(context: Context, id: String, rawName: String): Boolean {
        val name = DraftOps.validName(rawName) ?: return false
        val project = load(context, id) ?: return false
        project.name = name
        return save(context, project)
    }

    /**
     * نسخ مسودة محفوظة نسخة معزولة (DraftOps.duplicate) وحفظها
     * مسودة مستقلة؛ يعيد النسخة أو null إن غاب الأصل/فشل الحفظ.
     */
    fun duplicate(context: Context, id: String): StudioProject? {
        val source = load(context, id) ?: return null
        val copy = DraftOps.duplicate(source, System.currentTimeMillis())
        return if (save(context, copy)) copy else null
    }
}

/**
 * قوالب شخصية (2.5) JSON داخل filesDir/studio_templates، منفصلة
 * تماماً عن المسودات فلا تختلط بها ولا تظهر بينها.
 */
object TemplateStore {
    private val gson: Gson = GsonBuilder().create()

    private fun dir(context: Context): File =
        File(context.filesDir, "studio_templates")
            .apply { if (!exists()) mkdirs() }

    private fun safeId(id: String): String =
        id.filter { it.isLetterOrDigit() || it == '-' || it == '_' }
            .ifEmpty { newId() }

    @Synchronized
    fun save(context: Context, template: StudioTemplate): Boolean {
        template.normalizeTemplate()
        val safeId = safeId(template.id)
        template.id = safeId
        val tmp = File(dir(context), "$safeId.${System.nanoTime()}.tmp")
        return try {
            tmp.writeText(gson.toJson(template))
            val dest = File(dir(context), "$safeId.json")
            if (!tmp.renameTo(dest)) {
                tmp.copyTo(dest, overwrite = true)
                tmp.delete()
            }
            true
        } catch (e: Exception) {
            tmp.delete()
            false
        }
    }

    /** كل القوالب الشخصية، الأحدث أولاً. التالفة تُتخطى. */
    fun list(context: Context): List<StudioTemplate> =
        (dir(context).listFiles { f -> f.name.endsWith(".json") }
            ?: emptyArray())
            .filter { it.length() <= 1024L * 1024 }
            .mapNotNull { f ->
                try {
                    gson.fromJson(
                        f.readText(), StudioTemplate::class.java
                    )?.apply {
                        personal = true
                        normalizeTemplate()
                    }
                } catch (e: Exception) {
                    null
                }
            }
            .sortedByDescending { it.createdAt }

    /**
     * حذف نهائي: الشاهد عند آخر مراجعة محجوزة يمنع أي حفظ في
     * الطابور أُنشئ قبل الحذف من إعادة إنشاء الملف بعده.
     * true إن غاب الملف بعد المحاولة فعلاً.
     */
    @Synchronized
    fun delete(context: Context, id: String): Boolean {
        val safe = safeId(id)
        val dest = File(dir(context), "$safe.json")
        dest.delete()
        return !dest.exists()
    }
}
