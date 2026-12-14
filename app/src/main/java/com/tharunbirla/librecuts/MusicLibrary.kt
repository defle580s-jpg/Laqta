package com.tharunbirla.librecuts

import android.Manifest
import android.app.Activity
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.media.AudioAttributes
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.MimeTypeMap
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import kotlin.math.max

/**
 * مكتبة الموسيقى والمؤثرات الصوتية في لقطة.
 *
 * - [MusicLibraryStore]: تخزين دائم داخل التطبيق (filesDir/music_library + index.json)
 *   للأصوات المستخرجة/المستوردة/المولّدة، حتى لا يعيد المستخدم استيرادها كل مرة.
 * - [MusicInsertSheet]: ورقة «إدراج» (تسجيل / مؤثرات وموسيقى مولّدة / موسيقى)
 *   وورقة المكتبة بتبويبات (موسيقى | مفضلة | خاصتك) وبحث وفرز، وشاشة
 *   الكتالوج المولّد المصنّف ([GeneratedAudio]) بتوليد كسول عند الطلب.
 *
 * كل الواجهات تُبنى برمجياً (Views) باتجاه RTL وبألوان لقطة الداكنة/البرتقالية.
 */

/** عنصر صوتي قابل للإدراج. [source]: device/extracted/import/record/effect/generated_music/library. */
data class MusicPick(
    val uri: Uri,
    val name: String,
    val durationMs: Long,
    val source: String
)

/**
 * كتابة علامات الحذف المؤجل ذرياً (CodeRabbit ج3): كانت
 * writeText تقصّ الملف الحي قبل جاهزية البديل، فانقطاع
 * أثناءها يفقد علامات سابقة وتصبح ملفاتها غير مؤهلة
 * للتنظيف/قابلة للتبنّي. مؤقت + sync + rename كما في
 * writeIndex، ولا يُمسّ الحي إلا بعد نجاح المؤقت.
 */
internal object DeletedMarkerFile {
    fun read(dir: File, name: String): MutableMap<String, Long> = try {
        val map = mutableMapOf<String, Long>()
        File(dir, name).takeIf { it.isFile }
            ?.readLines()?.forEach { line ->
                val parts = line.trim().split('\t')
                val fileName = parts.firstOrNull().orEmpty()
                if (fileName.isNotEmpty()) {
                    map[fileName] =
                        parts.getOrNull(1)?.toLongOrNull() ?: 0L
                }
            }
        map
    } catch (e: Exception) {
        mutableMapOf()
    }

    fun write(dir: File, name: String, deleted: Map<String, Long>): Boolean {
        val live = File(dir, name)
        val tmp = File(dir, "$name.tmp")
        return try {
            if (deleted.isEmpty()) {
                tmp.delete()
                !live.exists() || live.delete()
            } else {
                FileOutputStream(tmp).use { out ->
                    out.write(
                        deleted.entries.joinToString("\n") {
                            "${it.key}\t${it.value}"
                        }.toByteArray(Charsets.UTF_8)
                    )
                    out.flush()
                    out.fd.sync()
                }
                if (tmp.renameTo(live)) true
                else { tmp.delete(); false }
            }
        } catch (e: Exception) {
            tmp.delete()
            false
        }
    }
}

/**
 * حالة استرداد حذف مكتبة (ج4): علامة معلّقة (-1) ثم سجل
 * التزام منفصل قبل إزالة الفهرس، يُتراجع عنه إن فشلت.
 * إعادة بناء فهرس تالف تستبعد الملتزم (في السجل، أو علامة
 * مختومة/قديمة >= 0) وتحتفظ بمن فشلت إزالة فهرسه فبقي
 * معلّقاً بلا التزام — كان يُستبعد كأنه حُذف فعلاً فيضيع.
 */
internal object DeletedRecovery {
    const val PENDING = -1L

    fun isPending(marker: Long?): Boolean = marker == PENDING

    fun excludedFromRebuild(marker: Long?, committed: Boolean): Boolean =
        committed || (marker != null && marker >= 0L)
}

/**
 * مخزن الأصوات الخاصة بالمستخدم داخل التطبيق.
 * الملفات تُنسخ إلى filesDir/music_library بأسماء آمنة فريدة، والبيانات الوصفية
 * (الاسم المعروض، المدة، المصدر، وقت الإضافة) تُحفظ في index.json داخل نفس المجلد.
 */
object MusicLibraryStore {

    private const val DIR_NAME = "music_library"
    private const val INDEX_NAME = "index.json"
    // أسماء محذوفة من المكتبة وبقي ملفها مؤجلاً (الاسم + وقت
    // الحذف): لا تُتبنّى مجدداً إن تلف الفهرس وأُعيد بناؤه
    private const val DELETED_NAME = ".deleted_names"
    // سجل التزام الحذف (ج4): يُكتب قبل إزالة الفهرس
    // ويُتراجع عنه عند فشلها، فيميّز الاسترداد ملتزماً
    // من معلّق فشلت إزالته
    private const val COMMIT_NAME = ".deleted_commit"
    // مهلة قبل الحذف الفعلي لملف محذوف من المكتبة: مرجع
    // مشروع مفتوح لم يُحفظ بعد أو لقطة تراجع لا يظهران في
    // JSON المسودات، فالحذف الفوري كان يدمّر بايتات قد
    // يعود مرجعها عند حفظ/تراجع لاحق. بعد المهلة وبلا مرجع
    // مسودة يُحذف فعلاً في list. حدّ صريح: تراجع/تحرير
    // مفتوح بلا أي حفظ لأكثر من المهلة غير محمي، والملف
    // يشغل مساحته طوالها
    private const val DELETED_GRACE_MS = 30L * 24 * 60 * 60 * 1000
    private val lock = Any()

    private data class Entry(
        val fileName: String,
        var name: String,
        var durationMs: Long,
        var source: String,
        var addedAt: Long
    )

    private fun dir(context: Context): File =
        File(context.filesDir, DIR_NAME).apply { if (!exists()) mkdirs() }

    /**
     * ينسخ [srcFile] إلى مكتبة التطبيق ويعيده كـ [MusicPick] بـ uri ملف داخلي،
     * أو null عند فشل النسخ/غياب الملف.
     */
    fun addFile(context: Context, srcFile: File, displayName: String, source: String): MusicPick? {
        if (!srcFile.isFile || srcFile.length() <= 0L) return null
        val ext = sanitizeExt(srcFile.extension) ?: "m4a"
        return synchronized(lock) {
            val dest = uniqueFile(dir(context), ext)
            try {
                srcFile.inputStream().use { input ->
                    dest.outputStream().use { output -> input.copyTo(output) }
                }
            } catch (e: Exception) {
                dest.delete()
                return@synchronized null
            }
            if (dest.length() <= 0L) {
                dest.delete()
                return@synchronized null
            }
            register(context, dest, displayName, source)
        }
    }

    /**
     * ينسخ محتوى [uri] (من منتقي ملفات مثلاً) إلى مكتبة التطبيق.
     * الامتداد يُستنتج من نوع MIME أو من [displayName].
     */
    fun addUri(context: Context, uri: Uri, displayName: String, source: String): MusicPick? {
        val mime = try {
            context.contentResolver.getType(uri)
        } catch (e: Exception) {
            null
        }
        val ext = sanitizeExt(
            mime?.let { MimeTypeMap.getSingleton().getExtensionFromMimeType(it) }
        ) ?: sanitizeExt(displayName.substringAfterLast('.', "")) ?: "m4a"
        return synchronized(lock) {
            val dest = uniqueFile(dir(context), ext)
            try {
                val input = context.contentResolver.openInputStream(uri)
                    ?: return@synchronized null
                input.use { stream ->
                    dest.outputStream().use { output -> stream.copyTo(output) }
                }
            } catch (e: Exception) {
                dest.delete()
                return@synchronized null
            }
            if (dest.length() <= 0L) {
                dest.delete()
                return@synchronized null
            }
            register(context, dest, displayName, source)
        }
    }

    /** كل عناصر المكتبة، الأحدث أولاً. الملفات المحذوفة من القرص تُنظَّف من الفهرس. */
    fun list(context: Context): List<MusicPick> = synchronized(lock) {
        val d = dir(context)
        val entries = readIndex(d)
        val alive = entries.filter { File(d, it.fileName).isFile }
        if (alive.size != entries.size) writeIndex(d, alive)
        pruneDeleted(context, d, alive.mapTo(HashSet()) { it.fileName })
        alive.sortedByDescending { it.addedAt }.map { it.toPick(d) }
    }

    /**
     * ملفات حُذفت من المكتبة وبقيت مؤجلة: يُحذف الملف فعلاً
     * هنا فقط إن انقضت مهلة [DELETED_GRACE_MS] وزال مرجع
     * المسودة (حُذفت/أُزيل الصوت منها). علامة قديمة بلا وقت
     * تُختم الآن فتبدأ مهلتها من أول رؤية بعد الترقية.
     */
    private fun pruneDeleted(context: Context, d: File, indexed: Set<String>) {
        val deleted = readDeleted(d)
        if (deleted.isEmpty()) return
        val now = System.currentTimeMillis()
        var changed = false
        for (name in deleted.keys.toList()) {
            // معلّقة (-1، ج4) أو قديمة بلا وقت (0): ما دامت
            // مفهرسة فإزالتها لم تلتزم، فلا تبدأ مهلة ولا
            // تُنظَّف. غير المفهرسة خرجت فعلاً (أو قديمة):
            // تُختم ويُكتب التزامها فيُستبعد عند أي إعادة بناء
            if ((deleted[name] ?: 0L) <= 0L && name !in indexed) {
                deleted[name] = now; changed = true
                commitDeleted(d, name, now)
            }
        }
        val candidates = deleted.entries
            .filter { it.key !in indexed && now - it.value >= DELETED_GRACE_MS }
            .map { it.key }
        if (candidates.isNotEmpty()) {
            val referenced = draftReferencedNames(context, candidates.toSet())
            for (name in candidates) {
                if (name in referenced) continue
                val f = File(d, name)
                if (!f.exists() || f.delete()) {
                    deleted.remove(name); changed = true
                    // الملف زال فعلاً: التزامه لا يعود لازماً
                    val committed = readCommitted(d)
                    if (committed.remove(name) != null) {
                        DeletedMarkerFile.write(d, COMMIT_NAME, committed)
                    }
                }
            }
        }
        if (changed) writeDeleted(d, deleted)
    }

    /**
     * يحذف العنصر من مكتبة التطبيق: يخرج من الفهرس فوراً،
     * لكن ملفه لا يُحذف فوراً أبداً — يبقى مؤجلاً بعلامة
     * وقت ويُنظَّف في [list] بعد [DELETED_GRACE_MS] وبلا
     * مرجع مسودة. فحص المسودات وحده لا يحمي تحريراً مفتوحاً
     * لم يُحفظ بعد ولا لقطة تراجع، والتأجيل يحميهما طوال
     * المهلة. يعيد true إن خرج العنصر (أو كان غائباً أصلاً)،
     * وfalse إن فشل التزام الفهرس/علامة التأجيل فيعيد
     * المستدعي المحاولة دون أن يمسّ مفضلة أو حالة أخرى.
     */
    fun delete(context: Context, pick: MusicPick): Boolean = synchronized(lock) {
        val d = dir(context)
        val file = fileInLibrary(d, pick.uri) ?: return@synchronized false
        val entries = readIndex(d)
        val wasIndexed = entries.any { it.fileName == file.name }
        entries.removeAll { it.fileName == file.name }
        if (!file.exists()) {
            // غائب أصلاً: إزالة الفهرس ثم تنظيف علامة يتيمة،
            // وفشل أي التزام يُعلن ليُعاد لا نجاحاً كاذباً
            if (wasIndexed && !writeIndex(d, entries)) {
                return@synchronized false
            }
            val deleted = readDeleted(d)
            if (deleted.remove(file.name) != null &&
                !writeDeleted(d, deleted)
            ) return@synchronized false
            val committed = readCommitted(d)
            if (committed.remove(file.name) != null &&
                !DeletedMarkerFile.write(d, COMMIT_NAME, committed)
            ) return@synchronized false
            return@synchronized true
        }
        // العلامة قبل إزالة الفهرس (ج3) ومعلّقة صراحة
        // (-1، ج4) فلا تبدأ المهلة ولا يُنظَّف ما دام
        // مفهرساً، والاسترداد يعرف أنها لم تلتزم بعد
        val deleted = readDeleted(d)
        if (!DeletedRecovery.isPending(deleted[file.name])) {
            deleted[file.name] = DeletedRecovery.PENDING
            if (!writeDeleted(d, deleted)) return@synchronized false
        }
        // سجل الالتزام قبل إزالة الفهرس (ج4): انقطاع بعده
        // وقبل الإزالة/الختم يبقي الحذف ملتزماً في الاسترداد
        // فلا يُبعث، وفشل إزالة معروف يُتراجع عنه أدناه
        val now = System.currentTimeMillis()
        if (!commitDeleted(d, file.name, now)) {
            return@synchronized false
        }
        if (wasIndexed && !writeIndex(d, entries)) {
            // فشلت الإزالة وبقي مفهرساً: تراجع عن الالتزام
            // فيحتفظ به الاسترداد كعنصر حي، وأعلن الفشل
            // لتُعاد المحاولة من علامة معلّقة نظيفة
            val committed = readCommitted(d)
            if (committed.remove(file.name) != null) {
                DeletedMarkerFile.write(d, COMMIT_NAME, committed)
            }
            return@synchronized false
        }
        // خرج من الفهرس فعلاً والتزامه مسجل: الختم يبدأ
        // مهلة الحذف. فشله يُعلن ليُعاد (المحاولة التالية
        // تكمل: غير مفهرس وملتزم أصلاً) فلا تُمسّ المفضلة
        // قبل نجاح الحذف كاملاً
        deleted[file.name] = now
        writeDeleted(d, deleted)
    }

    /**
     * من [names] ما تشير إليه مسودة محفوظة (filesDir/studio_drafts
     * ‏JSON يحمل uri الملف واسمه الفريد). مسودة ضخمة/غير مقروءة
     * تُعامل كمرجع لكل الأسماء: الإبقاء أأمن من كسر مشروع.
     */
    private fun draftReferencedNames(
        context: Context, names: Set<String>
    ): Set<String> {
        if (names.isEmpty()) return emptySet()
        val drafts = File(context.filesDir, "studio_drafts")
        val files = drafts.listFiles { f ->
            f.isFile && f.name.endsWith(".json")
        } ?: return emptySet()
        val found = mutableSetOf<String>()
        for (f in files) {
            val text = try {
                if (f.length() > 16L * 1024 * 1024) return names
                f.readText()
            } catch (e: Exception) {
                return names
            }
            for (name in names) if (name in text) found.add(name)
            if (found.size == names.size) break
        }
        return found
    }

    /**
     * علامات المؤجلة: اسم الملف ← وقت حذفه، أو
     * [DeletedRecovery.PENDING] لمعلّق لم تلتزم إزالته،
     * أو 0 لعلامة قديمة بلا وقت.
     */
    private fun readDeleted(d: File): MutableMap<String, Long> =
        DeletedMarkerFile.read(d, DELETED_NAME)

    /** سجل التزام الحذف: اسم الملف ← وقت التزام إزالته من الفهرس. */
    private fun readCommitted(d: File): MutableMap<String, Long> =
        DeletedMarkerFile.read(d, COMMIT_NAME)

    /** يكتب التزام حذف [name] ذرياً مع بقية الملتزمات؛ true إن التزم. */
    private fun commitDeleted(d: File, name: String, at: Long): Boolean {
        val committed = readCommitted(d)
        if (committed[name] == at) return true
        committed[name] = at
        return DeletedMarkerFile.write(d, COMMIT_NAME, committed)
    }

    /** true إن التزمت العلامات فعلاً ذرياً؛ فشلها يُفشل الحذف ليُعاد. */
    private fun writeDeleted(d: File, deleted: Map<String, Long>): Boolean =
        DeletedMarkerFile.write(d, DELETED_NAME, deleted)

    /** يغيّر الاسم المعروض فقط (اسم الملف على القرص ثابت). */
    fun rename(context: Context, pick: MusicPick, newName: String): Boolean {
        val clean = newName.trim()
        if (clean.isEmpty()) return false
        return synchronized(lock) {
            val d = dir(context)
            val file = fileInLibrary(d, pick.uri) ?: return@synchronized false
            if (!file.isFile) return@synchronized false
            val entries = readIndex(d)
            val entry = entries.firstOrNull { it.fileName == file.name }
            if (entry != null) {
                entry.name = clean
            } else {
                // ملف موجود بلا فهرس: نتبنّاه بالاسم الجديد.
                entries.add(
                    Entry(file.name, clean, durationOf(file), pick.source, file.lastModified())
                )
            }
            // نجاح معلن فقط إن التزم الفهرس فعلاً
            writeIndex(d, entries)
        }
    }

    // ---------- داخلي ----------

    private fun Entry.toPick(d: File): MusicPick =
        MusicPick(Uri.fromFile(File(d, fileName)), name, durationMs, source)

    /**
     * تسجيل النسخة في الفهرس. null إن فشل التزام الفهرس:
     * تُحذف النسخة اليتيمة ويبقى المصدر عند المتصل لإعادة
     * المحاولة، بدل إعلان «حُفظ في مكتبتك» لعنصر لن يظهر.
     */
    private fun register(
        context: Context, dest: File, displayName: String, source: String
    ): MusicPick? {
        val d = dir(context)
        var cleanName = displayName.trim().ifEmpty { dest.nameWithoutExtension }
        // اسم معروض بلا امتداد ملف (مثل «أغنية.mp3» تصبح «أغنية»).
        if (cleanName.endsWith(".${dest.extension}", ignoreCase = true)) {
            cleanName = cleanName.dropLast(dest.extension.length + 1).trim()
                .ifEmpty { dest.nameWithoutExtension }
        }
        val entry = Entry(dest.name, cleanName, durationOf(dest), source, System.currentTimeMillis())
        val entries = readIndex(d)
        entries.removeAll { it.fileName == dest.name }
        entries.add(entry)
        if (!writeIndex(d, entries)) {
            dest.delete()
            return null
        }
        return entry.toPick(d)
    }

    /** يعيد ملف الـ uri إن كان داخل مجلد المكتبة فعلاً، وإلا null (حماية من حذف خارجي). */
    private fun fileInLibrary(d: File, uri: Uri): File? {
        val path = uri.path ?: return null
        val file = File(path)
        return try {
            if (file.canonicalFile.parentFile == d.canonicalFile) file else null
        } catch (e: Exception) {
            null
        }
    }

    private fun uniqueFile(d: File, ext: String): File {
        var candidate: File
        do {
            val stamp = System.currentTimeMillis()
            val salt = (1000..9999).random()
            candidate = File(d, "m_${stamp}_$salt.$ext")
        } while (candidate.exists())
        return candidate
    }

    private fun sanitizeExt(raw: String?): String? {
        val clean = raw?.lowercase(Locale.US)?.filter { it.isLetterOrDigit() }.orEmpty()
        return if (clean.length in 1..5) clean else null
    }

    /** مدة ملف صوتي بالملي ثانية، أو 0 إن تعذّر قراءتها. */
    private fun durationOf(file: File): Long {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L
        } catch (e: Exception) {
            0L
        } finally {
            try {
                retriever.release()
            } catch (e: Exception) {
                // تجاهل
            }
        }
    }

    private fun readIndex(d: File): MutableList<Entry> {
        val indexFile = File(d, INDEX_NAME)
        if (indexFile.isFile) {
            try {
                val array = JSONArray(indexFile.readText())
                val entries = mutableListOf<Entry>()
                for (i in 0 until array.length()) {
                    val obj = array.optJSONObject(i) ?: continue
                    val fileName = obj.optString("file")
                    if (fileName.isEmpty() || fileName == INDEX_NAME) continue
                    entries.add(
                        Entry(
                            fileName = fileName,
                            name = obj.optString("name").ifEmpty { File(fileName).nameWithoutExtension },
                            durationMs = obj.optLong("durationMs", 0L).coerceAtLeast(0L),
                            source = obj.optString("source").ifEmpty { "library" },
                            addedAt = obj.optLong("addedAt", 0L)
                        )
                    )
                }
                return entries
            } catch (e: Exception) {
                // فهرس تالف: نعيد بناءه من الملفات الموجودة أدناه.
            }
        }
        // لا فهرس (أو تالف): تبنّي الملفات الصوتية الموجودة في المجلد.
        val rebuilt = mutableListOf<Entry>()
        val deleted = readDeleted(d)
        val committed = readCommitted(d)
        d.listFiles()?.forEach { file ->
            if (file.isFile && file.name != INDEX_NAME &&
                !file.name.startsWith(".") &&
                !file.name.endsWith(".tmp") &&
                // ملتزم يُستبعد، ومعلّق فشلت إزالة فهرسه
                // يُحتفظ به (ج4) لا يُعامل كمحذوف
                !DeletedRecovery.excludedFromRebuild(
                    deleted[file.name], file.name in committed
                ) && file.length() > 0L
            ) {
                rebuilt.add(
                    Entry(
                        fileName = file.name,
                        name = file.nameWithoutExtension,
                        durationMs = durationOf(file),
                        source = "library",
                        addedAt = file.lastModified()
                    )
                )
            }
        }
        if (rebuilt.isNotEmpty()) writeIndex(d, rebuilt)
        return rebuilt
    }

    /**
     * كتابة الفهرس ذرياً (مؤقت + rename فوق القديم) مع إعادة
     * نتيجة الالتزام: فشلها كان صامتاً فيُعلن حفظ/إعادة تسمية
     * لم يحدثا ويختفي العنصر من القائمة التالية.
     */
    private fun writeIndex(d: File, entries: List<Entry>): Boolean {
        val tmp = File(d, "$INDEX_NAME.tmp")
        return try {
            val array = JSONArray()
            entries.forEach { entry ->
                array.put(
                    JSONObject()
                        .put("file", entry.fileName)
                        .put("name", entry.name)
                        .put("durationMs", entry.durationMs)
                        .put("source", entry.source)
                        .put("addedAt", entry.addedAt)
                )
            }
            FileOutputStream(tmp).use { out ->
                out.write(array.toString().toByteArray(Charsets.UTF_8))
                out.flush()
                out.fd.sync()
            }
            if (tmp.renameTo(File(d, INDEX_NAME))) {
                true
            } else {
                tmp.delete()
                false
            }
        } catch (e: Exception) {
            tmp.delete()
            false
        }
    }
}

/**
 * المفضلة الدائمة (من الجهاز والمكتبة والمؤثرات) في SharedPreferences
 * كمفاتيح uri+name+durationMs+source.
 */
private object MusicFavoritesStore {

    private const val PREFS = "laqta_music_favorites"
    private const val KEY = "items_json"

    fun list(context: Context): List<MusicPick> {
        val items = read(context)
        // تنظيف عناصر مكتبة حُذفت ملفاتها من القرص.
        val alive = items.filter { pick ->
            val path = pick.uri.path
            pick.uri.scheme != "file" || (path != null && File(path).isFile)
        }
        if (alive.size != items.size) write(context, alive)
        return alive
    }

    fun isFavorite(context: Context, uri: Uri): Boolean =
        read(context).any { it.uri.toString() == uri.toString() }

    /** يبدّل حالة النجمة ويعيد الحالة الجديدة (true = صار مفضلاً). */
    fun toggle(context: Context, pick: MusicPick): Boolean {
        val items = read(context).toMutableList()
        val key = pick.uri.toString()
        val existing = items.indexOfFirst { it.uri.toString() == key }
        return if (existing >= 0) {
            items.removeAt(existing)
            write(context, items)
            false
        } else {
            items.add(0, pick)
            write(context, items)
            true
        }
    }

    fun remove(context: Context, uri: Uri) {
        val items = read(context).filter { it.uri.toString() != uri.toString() }
        write(context, items)
    }

    fun updateName(context: Context, uri: Uri, newName: String) {
        val items = read(context).map {
            if (it.uri.toString() == uri.toString()) it.copy(name = newName) else it
        }
        write(context, items)
    }

    private fun read(context: Context): List<MusicPick> {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY, null) ?: return emptyList()
        return try {
            val array = JSONArray(raw)
            val items = mutableListOf<MusicPick>()
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                val uriString = obj.optString("uri")
                if (uriString.isEmpty()) continue
                items.add(
                    MusicPick(
                        uri = Uri.parse(uriString),
                        name = obj.optString("name").ifEmpty { "صوت" },
                        durationMs = obj.optLong("durationMs", 0L).coerceAtLeast(0L),
                        source = obj.optString("source").ifEmpty { "library" }
                    )
                )
            }
            items
        } catch (e: Exception) {
            emptyList()
        }
    }

    private fun write(context: Context, items: List<MusicPick>) {
        try {
            val array = JSONArray()
            items.forEach { pick ->
                array.put(
                    JSONObject()
                        .put("uri", pick.uri.toString())
                        .put("name", pick.name)
                        .put("durationMs", pick.durationMs)
                        .put("source", pick.source)
                )
            }
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putString(KEY, array.toString()).apply()
        } catch (e: Exception) {
            // تجاهل: المفضلة ليست حرجة بما يكفي لإسقاط الواجهة.
        }
    }
}

/**
 * أوراق إدراج الصوت: «إدراج» ثم مكتبة الموسيقى (موسيقى | مفضلة | خاصتك) والمؤثرات.
 *
 * الاستدعاء من المحرر:
 * ```
 * val sheet = MusicInsertSheet(activity, onRecord = {...}, onInsert = { pick -> ... },
 *     onExtractFromVideo = {...}, onImportFiles = {...})
 * sheet.showInsertSheet()
 * ```
 * عند اختيار أي عنصر تُغلق الورقة أولاً ثم يُستدعى [onInsert].
 * إذن الصوتيات يُطلب برمز 913؛ بعد منحه يعيد المستخدم فتح الورقة أو يضغط «تحديث».
 */
class MusicInsertSheet(
    private val activity: Activity,
    private val onRecord: () -> Unit,
    private val onInsert: (MusicPick) -> Unit,
    private val onExtractFromVideo: () -> Unit,
    private val onImportFiles: () -> Unit,
    private val onDismissed: () -> Unit = {}
) {

    private companion object {
        const val COLOR_BG = 0xFF17171C.toInt()
        const val COLOR_CARD = 0xFF23232B.toInt()
        const val COLOR_CARD2 = 0xFF2B2B34.toInt()
        const val COLOR_ORANGE = 0xFFFF7A1A.toInt()
        const val COLOR_ORANGE_SOFT = 0x2EFF7A1A
        const val COLOR_TEXT = 0xFFF5F2EE.toInt()
        const val COLOR_MUTED = 0xFFA7A3AD.toInt()
        const val COLOR_DANGER = 0xFFE5484D.toInt()
        const val PERMISSION_REQUEST_CODE = 913
        const val MAX_DEVICE_READ = 500
        const val MAX_DEVICE_SHOWN = 200
    }

    private data class DeviceSong(val pick: MusicPick, val artist: String) {
        // نص البحث مطبّعاً مرة عند التحميل لا مع كل حرف (6.4)
        val searchText: String =
            GeneratedAudio.normalizeArabic("${pick.name} $artist")
    }

    private val mainHandler = Handler(Looper.getMainLooper())

    private var mainDialog: BottomSheetDialog? = null

    // مشغّل معاينة واحد فقط، يُحرَّر عند إغلاق الورقة الرئيسية أو تبديل العنصر.
    private var player: MediaPlayer? = null
    private var playingKey: String? = null
    private var playerPaused = false
    private var playerPreparing = false
    private val playIcons = mutableMapOf<String, ImageView>()

    private var deviceSongs: List<DeviceSong>? = null
    private var deviceLoading = false
    private var libraryItems: List<MusicPick>? = null
    private var libraryLoading = false
    // آخر ملف معروف لكل عنصر مولّد (محفوظ أو مخزّن مؤقتاً) لمعاينة فورية،
    // ورمز جيل يلغي نتيجة توليد تأخرت بعد نقر عنصر آخر/إغلاق الورقة.
    private val generatedPicks = mutableMapOf<String, MusicPick>()
    private var generationToken = 0
    // مفضلة المولّدة تُقرأ مرة عند فتح الورقة لا مع كل بحث/رسم (4.6)
    private var generatedFavorites: Set<String> = emptySet()
    // صفوف المولّدة تُبنى مرة وتُعاد (بحث/تصنيف = إعادة ترتيب فقط) (4.6)
    private val generatedRows = mutableMapOf<String, View>()
    private val generatedStars = mutableMapOf<String, ImageView>()
    private val generatedPlayIcons = mutableMapOf<String, ImageView>()
    private val generatedHeaders = mutableMapOf<String, View>()
    // عناصر معروف أنها محفوظة في «خاصتك» (لا ملف معاينة مؤقت) (4.6)
    private val savedGeneratedIds = mutableSetOf<String>()
    // نقرات نجمة متكررة أثناء تجهيز الملف لا تقلب المفضلة مرتين (5.2)
    private val favoriteBusyIds = mutableSetOf<String>()
    // صف تصفية «خاصتك» يُعاد استخدامه فلا يقفز تمريره عند كل اختيار (5.2)
    private var yoursFilterRow: View? = null
    // تنقّل داخلي بين أوراق الإدراج/المكتبة/المؤثرات ليس إغلاقاً:
    // إغلاق الورقة القديمة كان يستدعي onDismissed فيصفّر حارس الفتح
    // عند المستدعي والورقة الجديدة مفتوحة أصلاً (عيب 6.4)
    private var replacingSheet = false
    // المفضلة تُقرأ من القرص مرة وتُبطل عند أي تغيير، لا مع كل رسم
    // بحث/فرز/تبويب (6.4: كانت قراءة ملف وJSON مع كل حرف)
    private var favoritesCache: List<MusicPick>? = null

    private fun dismissForReplace() {
        replacingSheet = true
        mainDialog?.dismiss()
        replacingSheet = false
    }

    private fun cachedFavorites(): List<MusicPick> =
        favoritesCache ?: MusicFavoritesStore.list(activity)
            .also { favoritesCache = it }

    // ---------- الواجهات العامة ----------

    /** ورقة «إدراج» بثلاث بطاقات كبيرة: تسجيل / مؤثرات صوتية / موسيقى. */
    fun showInsertSheet() {
        if (!activityAlive()) return
        stopPlayer()
        dismissForReplace()

        val root = verticalRoot()
        root.addView(headerRow("إدراج") { mainDialog?.dismiss() })
        root.addView(
            tv("يُدرج الصوت عند رأس التشغيل — انقر أي صوت لمعاينته و+ لإدراجه", 13f, COLOR_MUTED, bold = false).apply {
                setPadding(0, dp(2), 0, dp(16))
            }
        )

        val cardsRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        cardsRow.addView(
            bigCard(R.drawable.ic_mic_24, "تسجيل", "سجّل صوتك الآن") {
                mainDialog?.dismiss()
                onRecord()
            }
        )
        cardsRow.addView(
            bigCard(
                R.drawable.ic_bolt_24, "مؤثرات وموسيقى",
                "${GeneratedAudio.items.size} صوتاً مولّداً داخل التطبيق"
            ) {
                showEffects()
            }
        )
        cardsRow.addView(
            bigCard(R.drawable.ic_audio_24, "مكتبتي", "جهازك ومفضلتك وخاصتك") {
                showLibrary(0)
            }
        )
        clearLastCardMargin(cardsRow)
        root.addView(cardsRow)

        val dialog = makeMainSheet()
        dialog.setContentView(root)
        mainDialog = dialog
        dialog.show()
    }

    /** ورقة المكتبة الكبيرة بتبويبات: 0 موسيقى (الجهاز) | 1 مفضلة | 2 خاصتك. */
    fun showLibrary(initialTab: Int) {
        if (!activityAlive()) return
        stopPlayer()
        dismissForReplace()
        libraryItems = null // «خاصتك» قد تكون تغيّرت (استخراج/استيراد) منذ آخر فتح.

        var tab = initialTab.coerceIn(0, 2)
        var query = ""
        var sort = AudioSort.DEFAULT
        var yoursFilter: String? = null

        val root = verticalRoot()
        root.addView(headerRow("مكتبتي", onBack = { showInsertSheet() }) { mainDialog?.dismiss() })
        root.addView(
            tv("انقر أي صوت لمعاينته، و+ لإدراجه عند رأس التشغيل", 13f, COLOR_MUTED, bold = false)
                .apply { setPadding(0, dp(2), 0, 0) }
        )

        val search = searchField("ابحث عن أغنية أو صوت…")
        root.addView(search)

        val tabsRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(0, dp(12), 0, dp(12))
        }
        val tabViews = mutableListOf<TextView>()
        val content = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(0, dp(2), 0, dp(24))
        }
        val scroll = ScrollView(activity).apply {
            isFillViewport = true
            addView(
                content,
                ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            )
        }

        fun refreshTabs() {
            tabViews.forEachIndexed { index, view ->
                val selected = index == tab
                view.background = rounded(if (selected) COLOR_ORANGE else COLOR_CARD, 999)
                view.setTextColor(if (selected) Color.WHITE else COLOR_MUTED)
            }
        }

        fun render() {
            playIcons.clear()
            content.removeAllViews()
            when (tab) {
                0 -> renderDeviceTab(content, query, sort) { render() }
                1 -> renderFavoritesTab(content, query, sort) { render() }
                else -> renderYoursTab(
                    content, query, sort, yoursFilter,
                    onFilter = {
                        if (yoursFilter != it) { yoursFilter = it; render() }
                    }
                ) { render() }
            }
        }

        listOf("الجهاز", "مفضلة", "خاصتك").forEachIndexed { index, label ->
            val tabView = tv(label, 14f, COLOR_MUTED, bold = true).apply {
                gravity = Gravity.CENTER
                minimumHeight = dp(48)
                setPadding(dp(8), dp(10), dp(8), dp(10))
                layoutParams = LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
                ).apply {
                    marginStart = if (index == 0) 0 else dp(8)
                }
                setOnClickListener {
                    if (tab != index) {
                        tab = index
                        refreshTabs()
                        render()
                    }
                }
            }
            tabViews.add(tabView)
            tabsRow.addView(tabView)
        }
        root.addView(tabsRow)
        // فرز واحد لكل التبويبات: الافتراضي (الأحدث) أو الاسم أو المدة
        val sortLabels = listOf(
            AudioSort.DEFAULT to "الأحدث", AudioSort.NAME to "الاسم",
            AudioSort.SHORTEST to "الأقصر", AudioSort.LONGEST to "الأطول"
        )
        lateinit var sortRow: View
        fun refreshSort() {
            // تحديث الشرائح في مكانها: إعادة بنائها كانت تصفّر تمريرها (5.2)
            updateChipRow(
                sortRow, sortLabels.indexOfFirst { it.first == sort }
            )
        }
        sortRow = chipRow(sortLabels.map { it.second }, 0) { index ->
            if (sort == sortLabels[index].first) return@chipRow
            sort = sortLabels[index].first
            refreshSort()
            render()
        }
        root.addView(sortRow)
        root.addView(
            scroll,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        )

        val searchRunnable = Runnable {
            query = search.text?.toString()?.trim().orEmpty()
            render()
        }
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                mainHandler.removeCallbacks(searchRunnable)
                mainHandler.postDelayed(searchRunnable, 180)
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        refreshTabs()
        render()

        val dialog = makeMainSheet(onBack = { showInsertSheet() })
        val height = (activity.resources.displayMetrics.heightPixels * 0.92f).toInt()
        dialog.setContentView(
            root,
            ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, height)
        )
        mainDialog = dialog
        dialog.show()
        expandSheet(dialog, 0.08f)
    }

    /**
     * كتالوج المؤثرات والموسيقى المولّدة داخل التطبيق: بحث وتصنيفات،
     * نقر = معاينة فورية (توليد كسول عند أول نقر فقط)، + = إدراج عند
     * رأس التشغيل وحفظ في «خاصتك» لاستخدامه لاحقاً بلا إعادة توليد.
     */
    fun showEffects() {
        if (!activityAlive()) return
        stopPlayer()
        dismissForReplace()

        var query = ""
        var category: String? = null
        val root = verticalRoot()
        root.addView(headerRow("مؤثرات وموسيقى مولّدة", onBack = { showInsertSheet() }) { mainDialog?.dismiss() })
        root.addView(
            tv(
                "كلها تُركَّب من نغمات وإيقاع داخل التطبيق — لا أغانٍ جاهزة. " +
                    "انقر للمعاينة، و+ للإدراج عند رأس التشغيل والحفظ في «خاصتك»",
                13f, COLOR_MUTED, bold = false
            ).apply { setPadding(0, dp(2), 0, 0) }
        )
        val search = searchField("ابحث عن مؤثر أو مقطع…")
        root.addView(search)

        val content = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(0, dp(10), 0, dp(24))
        }
        val scroll = ScrollView(activity).apply {
            isFillViewport = true
            addView(
                content,
                ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            )
        }

        var lastShownKey: Pair<String?, List<String>>? = null
        fun render() {
            val found = GeneratedAudio.search(query, category)
            val shownKey = category to found.map { it.id }
            if (shownKey == lastShownKey) {
                // نفس المجموعة الظاهرة (حرف بحث بنفس النتيجة أو تحديث
                // نجوم بعد تحميل المحفوظ): حدّث النجوم والأيقونات فقط
                // بلا فكّ وتركيب حتى 156 صفاً (7.0)
                playIcons.clear()
                found.forEach { generatedRow(it) }
                refreshPlayIcons()
                return
            }
            lastShownKey = shownKey
            playIcons.clear()
            content.removeAllViews()
            if (found.isEmpty()) {
                content.addView(emptyText("لا أصوات مطابقة لبحثك"))
                return
            }
            // عناوين تصنيفات عند عرض الكل حتى تُفهم المكتبة بنظرة واحدة
            var lastCategory: String? = null
            found.forEach { item ->
                if (category == null && item.category != lastCategory) {
                    lastCategory = item.category
                    val header = generatedHeaders.getOrPut(item.category) {
                        sectionHeader(item.category)
                    }
                    // صف/عنوان معاد استخدامه قد يبقى معلّقاً بمحتوى
                    // ورقة مؤثرات سابقة عند الرجوع إليها من ورقة
                    // الإدراج: فصله أولاً وإلا انهار addView (7.0)
                    (header.parent as? ViewGroup)?.removeView(header)
                    content.addView(header)
                }
                val row = generatedRow(item)
                (row.parent as? ViewGroup)?.removeView(row)
                content.addView(row)
            }
            refreshPlayIcons()
        }

        // شرائح بعدّها كالفلاتر/الانتقالات: حجم كل تصنيف بنظرة (4.0)
        val categoryLabels = listOf("الكل ${GeneratedAudio.items.size}") +
            GeneratedAudio.categories.map { cat ->
                "$cat ${GeneratedAudio.CATEGORY_COUNTS[cat] ?: 0}"
            }
        lateinit var categoryRow: View
        fun refreshCategories() {
            val selected = if (category == null) 0
                else GeneratedAudio.categories.indexOf(category) + 1
            updateChipRow(categoryRow, selected)
        }
        categoryRow = chipRow(categoryLabels, 0) { index ->
            val picked = if (index == 0) null
                else GeneratedAudio.categories[index - 1]
            if (category == picked) return@chipRow
            category = picked
            refreshCategories()
            render()
        }
        root.addView(categoryRow)
        root.addView(
            scroll,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        )

        val searchRunnable = Runnable {
            query = search.text?.toString()?.trim().orEmpty()
            render()
        }
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                mainHandler.removeCallbacks(searchRunnable)
                mainHandler.postDelayed(searchRunnable, 180)
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        generatedFavorites = cachedFavorites()
            .map { it.uri.toString() }.toSet()
        render()
        // تحميل المحفوظ في «خاصتك» مرة واحدة بالخلفية: معاينة فورية
        // ونجمة مفضلة صادقة منذ الفتح بدل التخمين (4.0)
        Thread {
            val saved = GeneratedAudioStore.savedPicks(activity)
            if (saved.isNotEmpty()) {
                mainHandler.post {
                    if (activityAlive() && mainDialog?.isShowing == true) {
                        // إن كنت تعاين نسخة مؤقتة أصلاً، انقل هوية التشغيل
                        // للمحفوظة حتى لا يبدأ النقر التالي من الصفر بدل
                        // الإيقاف المؤقت وأيقونته تضيع (عيب 5.2)
                        for ((id, pick) in saved) {
                            val oldKey = generatedPicks[id]?.uri?.toString()
                            if (oldKey != null && oldKey == playingKey &&
                                oldKey != pick.uri.toString()
                            ) {
                                playingKey = pick.uri.toString()
                                playIcons.remove(oldKey)?.let {
                                    playIcons[pick.uri.toString()] = it
                                }
                            }
                        }
                        generatedPicks.putAll(saved)
                        savedGeneratedIds.addAll(saved.keys)
                        // إعادة الرسم لتحديث النجوم لا تقفز بالتمرير للأعلى
                        val scrollY = scroll.scrollY
                        render()
                        scroll.post { scroll.scrollTo(0, scrollY) }
                    }
                }
            }
        }.start()

        val dialog = makeMainSheet(onBack = { showInsertSheet() })
        val height = (activity.resources.displayMetrics.heightPixels * 0.92f).toInt()
        dialog.setContentView(
            root,
            ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, height)
        )
        mainDialog = dialog
        dialog.show()
        expandSheet(dialog, 0.08f)
    }

    // ---------- تبويبات المكتبة ----------

    private fun renderDeviceTab(content: LinearLayout, query: String, sort: AudioSort, rerender: () -> Unit) {
        if (!hasAudioPermission()) {
            val card = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                layoutDirection = View.LAYOUT_DIRECTION_RTL
                background = rounded(COLOR_CARD, 18)
                setPadding(dp(18), dp(18), dp(18), dp(18))
            }
            card.addView(tv("أغاني الجهاز", 16f, COLOR_TEXT, bold = true))
            card.addView(
                tv(
                    "للوصول إلى الأغاني والصوتيات الموجودة على جهازك، امنح لقطة إذن الوصول إلى الصوتيات.",
                    13f, COLOR_MUTED, bold = false
                ).apply { setPadding(0, dp(6), 0, dp(14)) }
            )
            card.addView(
                pillButton("منح إذن الوصول إلى الصوتيات", COLOR_ORANGE, Color.WHITE) {
                    ActivityCompat.requestPermissions(
                        activity,
                        arrayOf(audioPermission()),
                        PERMISSION_REQUEST_CODE
                    )
                    toast("بعد منح الإذن اضغط «تحديث»")
                }
            )
            card.addView(
                pillButton("تحديث", COLOR_CARD2, COLOR_TEXT) {
                    deviceSongs = null
                    rerender()
                }.apply {
                    (layoutParams as LinearLayout.LayoutParams).topMargin = dp(10)
                }
            )
            content.addView(card)
            return
        }

        val songs = deviceSongs
        if (songs == null) {
            content.addView(emptyText("جارٍ تحميل أغاني الجهاز…"))
            loadDeviceSongs { rerender() }
            return
        }
        val words = GeneratedAudio.queryWords(query)
        val filtered = GeneratedAudio.sorted(
            songs.filter { GeneratedAudio.matchesWords(it.searchText, words) },
            sort, { it.pick.name }, { it.pick.durationMs }
        )
        if (filtered.isEmpty()) {
            content.addView(
                emptyText(
                    if (query.isEmpty()) "لا أغاني على الجهاز بعد"
                    else "لا نتائج مطابقة لبحثك"
                )
            )
            return
        }
        val favoriteUris = cachedFavorites()
            .map { it.uri.toString() }.toSet()
        filtered.take(MAX_DEVICE_SHOWN).forEach { song ->
            content.addView(
                musicRow(
                    song.pick, song.artist, showEditDelete = false,
                    isFavorite = song.pick.uri.toString() in favoriteUris
                ) {}
            )
        }
        if (filtered.size > MAX_DEVICE_SHOWN) {
            content.addView(
                emptyText("يُعرض أول $MAX_DEVICE_SHOWN من ${filtered.size} — ابحث للتصفية")
            )
        }
        refreshPlayIcons()
    }

    private fun renderFavoritesTab(content: LinearLayout, query: String, sort: AudioSort, rerender: () -> Unit) {
        val words = GeneratedAudio.queryWords(query)
        val favorites = GeneratedAudio.sorted(
            cachedFavorites().filter {
                GeneratedAudio.matchesWords(
                    GeneratedAudio.normalizeArabic(
                        "${it.name} ${sourceLabel(it.source)}"
                    ), words
                )
            },
            sort, { it.name }, { it.durationMs }
        )
        if (favorites.isEmpty()) {
            content.addView(
                emptyText(
                    if (query.isEmpty()) "لا مفضلة بعد — اضغط النجمة بجانب أي صوت لحفظه هنا"
                    else "لا مفضلة مطابقة لبحثك"
                )
            )
            return
        }
        favorites.forEach { pick ->
            content.addView(
                musicRow(
                    pick, sourceLabel(pick.source), showEditDelete = false,
                    isFavorite = true
                ) { rerender() }
            )
        }
        refreshPlayIcons()
    }

    private fun renderYoursTab(
        content: LinearLayout, query: String, sort: AudioSort,
        filter: String?, onFilter: (String?) -> Unit, rerender: () -> Unit
    ) {
        val actionsRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        actionsRow.addView(
            actionCard(
                R.drawable.ic_audio_extract_24,
                "استخراج من فيديو",
                "خذ صوت أي فيديو واحفظه هنا"
            ) {
                mainDialog?.dismiss()
                onExtractFromVideo()
            }
        )
        actionsRow.addView(
            actionCard(
                R.drawable.ic_folder_24,
                "تطبيق الملفات",
                "استورد صوتاً من ملفاتك"
            ) {
                mainDialog?.dismiss()
                onImportFiles()
            }
        )
        clearLastCardMargin(actionsRow)
        content.addView(actionsRow)
        content.addView(
            tv("أصواتك المحفوظة داخل التطبيق", 14f, COLOR_MUTED, bold = true)
                .apply { setPadding(0, dp(16), 0, dp(10)) }
        )

        val items = libraryItems
        if (items == null) {
            content.addView(emptyText("جارٍ تحميل مكتبتك…"))
            loadLibrary { rerender() }
            return
        }
        // تصفية بالمصدر حتى لا تغرق المولّدة/المستخرجة بعضها
        val filters = listOf<Pair<String?, String>>(
            null to "الكل", "extracted" to "مستخرج", "import" to "مستورد",
            "record" to "تسجيل", "generated" to "مولّد"
        )
        val filterRow = yoursFilterRow?.also { row ->
            (row.parent as? ViewGroup)?.removeView(row)
            updateChipRow(
                row, filters.indexOfFirst { it.first == filter }
            ) { index -> onFilter(filters[index].first) }
        } ?: chipRow(
            filters.map { it.second },
            filters.indexOfFirst { it.first == filter }
        ) { index -> onFilter(filters[index].first) }
            .also { yoursFilterRow = it }
        content.addView(filterRow)
        val words = GeneratedAudio.queryWords(query)
        val filtered = GeneratedAudio.sorted(
            items.filter { pick ->
                GeneratedAudio.matchesWords(
                    GeneratedAudio.normalizeArabic(
                        "${pick.name} ${sourceLabel(pick.source)}"
                    ), words
                ) &&
                    when (filter) {
                        null -> true
                        "generated" -> pick.source == "effect" ||
                            pick.source == "generated_music"
                        else -> pick.source == filter
                    }
            }, sort, { it.name }, { it.durationMs }
        )
        if (filtered.isEmpty()) {
            content.addView(
                emptyText(
                    if (query.isEmpty() && filter == null)
                        "مكتبتك فارغة — استخرج صوتاً من فيديو أو استورده من ملفاتك وسيبقى محفوظاً هنا"
                    else "لا أصوات مطابقة"
                )
            )
            return
        }
        val favoriteUris = cachedFavorites()
            .map { it.uri.toString() }.toSet()
        filtered.forEach { pick ->
            content.addView(
                musicRow(
                    pick,
                    sourceLabel(pick.source),
                    showEditDelete = true,
                    isFavorite = pick.uri.toString() in favoriteUris,
                    onLibraryChanged = {
                        libraryItems = MusicLibraryStore.list(activity)
                        rerender()
                    }
                ) {}
            )
        }
        refreshPlayIcons()
    }

    private fun sourceLabel(source: String): String = when (source) {
        "device" -> "من الجهاز"
        "effect" -> "مؤثر مولّد داخل التطبيق"
        "generated_music" -> "مقطع موسيقي مولّد داخل التطبيق"
        "extracted" -> "مستخرج من فيديو"
        "import" -> "مستورد من ملفاتك"
        "record" -> "تسجيل صوتي"
        else -> "من مكتبتك"
    }

    // ---------- صف عنصر صوتي ----------

    /**
     * صف عنصر: نقر الصف = معاينة فورية (لا إدراج بالخطأ كما كان)،
     * وزر + = إدراج عند رأس التشغيل، والنجمة = مفضلة.
     * [isFavorite] يأتي من مجموعة تُقرأ مرة واحدة لكل رسم — قراءة
     * المفضلة من التخزين لكل صف كانت مئات مرات في قائمة الجهاز.
     */
    private fun musicRow(
        pick: MusicPick,
        subtitle: String,
        showEditDelete: Boolean,
        isFavorite: Boolean,
        onLibraryChanged: (() -> Unit)? = null,
        onStarChanged: () -> Unit
    ): View {
        val row = audioRowShell(
            title = pick.name, subtitle = subtitle,
            durationMs = pick.durationMs,
            playKey = pick.uri.toString(),
            onTap = { togglePlay(pick) }
        )
        if (showEditDelete) {
            row.addView(
                iconView(R.drawable.ic_edit_24, COLOR_MUTED, COLOR_CARD2, 48, 12, 10).apply {
                    contentDescription = "إعادة تسمية"
                    (layoutParams as LinearLayout.LayoutParams).marginStart = dp(2)
                    setOnClickListener {
                        showRenameSheet(pick) { onLibraryChanged?.invoke() }
                    }
                }
            )
            row.addView(
                iconView(R.drawable.ic_delete_24, COLOR_MUTED, COLOR_CARD2, 48, 12, 10).apply {
                    contentDescription = "حذف"
                    (layoutParams as LinearLayout.LayoutParams).marginStart = dp(4)
                    setOnClickListener {
                        showDeleteSheet(pick) { onLibraryChanged?.invoke() }
                    }
                }
            )
        }
        row.addView(
            iconView(
                R.drawable.ic_star_24,
                if (isFavorite) COLOR_ORANGE else COLOR_MUTED,
                Color.TRANSPARENT, 48, 12, 10
            ).apply {
                contentDescription = "مفضلة"
                (layoutParams as LinearLayout.LayoutParams).marginStart = dp(2)
                setOnClickListener {
                    val nowFavorite = MusicFavoritesStore.toggle(activity, pick)
                    favoritesCache = null
                    imageTintList = ColorStateList.valueOf(
                        if (nowFavorite) COLOR_ORANGE else COLOR_MUTED
                    )
                    toast(if (nowFavorite) "أُضيف إلى المفضلة" else "أُزيل من المفضلة")
                    onStarChanged()
                }
            }
        )
        row.addView(insertButton { insert(pick) })
        return row
    }

    /**
     * صف عنصر مولّد: نقر = معاينة (توليد كسول)، نجمة = مفضلة،
     * + = حفظ في خاصتك وإدراج عند رأس التشغيل.
     * النجمة كانت غائبة رغم أن المفضلة «من المؤثرات» معلنة، فلا
     * يُفضَّل مولّد إلا بعد إدراجه والبحث عنه في «خاصتك» (عيب 4.0).
     */
    private fun generatedRow(item: GeneratedItem): View {
        val known = generatedPicks[item.id]
        generatedRows[item.id]?.let { cached ->
            // إعادة استخدام: حدّث النجمة ومفتاح أيقونة التشغيل فقط
            generatedStars[item.id]?.imageTintList = ColorStateList.valueOf(
                if (known != null &&
                    known.uri.toString() in generatedFavorites
                ) COLOR_ORANGE else COLOR_MUTED
            )
            generatedPlayIcons[item.id]?.let { icon ->
                playIcons[known?.uri?.toString() ?: "gen:${item.id}"] = icon
            }
            return cached
        }
        val row = audioRowShell(
            title = item.name,
            subtitle = if (item.isMusic)
                "موسيقى تُركَّب من نغمات وإيقاع داخل التطبيق"
            else "${item.category} • مولّد داخل التطبيق",
            durationMs = item.durationMs,
            playKey = known?.uri?.toString() ?: "gen:${item.id}",
            onTap = { previewGenerated(item) }
        )
        val star = iconView(
            R.drawable.ic_star_24,
            if (known != null &&
                known.uri.toString() in generatedFavorites
            ) COLOR_ORANGE else COLOR_MUTED,
            Color.TRANSPARENT, 48, 12, 10
        ).apply {
            contentDescription = "مفضلة"
            (layoutParams as LinearLayout.LayoutParams).marginStart = dp(2)
            setOnClickListener { toggleGeneratedFavorite(item, this) }
        }
        row.addView(star)
        row.addView(insertButton { insertGenerated(item) })
        generatedRows[item.id] = row
        generatedStars[item.id] = star
        playIcons[known?.uri?.toString() ?: "gen:${item.id}"]?.let {
            generatedPlayIcons[item.id] = it
        }
        return row
    }

    /** تفضيل مولّد: يُحفظ في «خاصتك» أولاً (ملف دائم لا ذاكرة مؤقتة) ثم يُفضَّل. */
    private fun toggleGeneratedFavorite(item: GeneratedItem, star: ImageView) {
        if (!favoriteBusyIds.add(item.id)) return
        Thread {
            val pick = GeneratedAudioStore.savedPick(activity, item)
            mainHandler.post {
                favoriteBusyIds.remove(item.id)
                // أُغلقت الورقة أثناء التجهيز: لا قلب مفضلة ولا تنبيه متأخر
                if (!activityAlive() || mainDialog?.isShowing != true) {
                    return@post
                }
                if (pick == null) {
                    toast("تعذّر تجهيز هذا الصوت")
                    return@post
                }
                generatedPicks[item.id] = pick
                savedGeneratedIds.add(item.id)
                val nowFavorite = MusicFavoritesStore.toggle(activity, pick)
                favoritesCache = null
                generatedFavorites = if (nowFavorite) {
                    generatedFavorites + pick.uri.toString()
                } else {
                    generatedFavorites - pick.uri.toString()
                }
                star.imageTintList = ColorStateList.valueOf(
                    if (nowFavorite) COLOR_ORANGE else COLOR_MUTED
                )
                toast(if (nowFavorite) "أُضيف إلى المفضلة" else "أُزيل من المفضلة")
            }
        }.start()
    }

    /** هيكل صف موحّد: زر تشغيل/إيقاف، اسم ووصف، مدة صادقة حتى لأجزاء الثانية. */
    private fun audioRowShell(
        title: String, subtitle: String, durationMs: Long, playKey: String,
        onTap: () -> Unit
    ): LinearLayout {
        val row = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            gravity = Gravity.CENTER_VERTICAL
            background = rounded(COLOR_CARD, 16)
            setPadding(dp(10), dp(10), dp(10), dp(10))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
            isClickable = true
            isFocusable = true
            contentDescription = "$title — انقر للمعاينة"
            setOnClickListener { onTap() }
        }
        val play = iconView(R.drawable.ic_play_24, Color.WHITE, COLOR_ORANGE, 48, 12, 999).apply {
            contentDescription = "معاينة"
            setOnClickListener { onTap() }
        }
        playIcons[playKey] = play
        row.addView(play)

        val texts = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            layoutParams = LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
            ).apply {
                marginStart = dp(10)
                marginEnd = dp(8)
            }
        }
        texts.addView(tv(title, 15f, COLOR_TEXT, bold = true).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        if (subtitle.isNotEmpty()) {
            texts.addView(tv(subtitle, 12f, COLOR_MUTED, bold = false).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, dp(2), 0, 0)
            })
        }
        row.addView(texts)
        row.addView(tv(formatDuration(durationMs), 12f, COLOR_MUTED, bold = false).apply {
            textDirection = View.TEXT_DIRECTION_LTR
            setPadding(dp(4), 0, dp(4), 0)
        })
        return row
    }

    private fun insertButton(onClick: () -> Unit): ImageView =
        iconView(R.drawable.ic_add_24, COLOR_ORANGE, COLOR_ORANGE_SOFT, 48, 12, 999).apply {
            contentDescription = "إدراج عند رأس التشغيل"
            (layoutParams as LinearLayout.LayoutParams).marginStart = dp(4)
            setOnClickListener { onClick() }
        }

    private fun insert(pick: MusicPick) {
        generationToken++
        mainDialog?.dismiss()
        onInsert(pick)
    }

    /** معاينة مولّد: يُولَّد مرة واحدة في الخلفية ثم يُسمع فوراً. */
    private fun previewGenerated(item: GeneratedItem) {
        val known = generatedPicks[item.id]
        if (known != null && known.uri.path?.let { File(it).isFile } == true) {
            // معروف وموجود: تشغيل/إيقاف فوري بلا خيط ولا قراءة فهرس من القرص
            // (كان كل نقر يعيد قراءة مكتبة «خاصتك» كاملة حتى للمسموع قبلاً)
            generationToken++
            togglePlay(known)
            return
        }
        if (known != null) {
            generatedPicks.remove(item.id)
            savedGeneratedIds.remove(item.id)
        }
        val token = ++generationToken
        if (known == null) toast("جارٍ توليد «${item.name}»…")
        Thread {
            val pick = GeneratedAudioStore.previewPick(activity, item)
            mainHandler.post {
                if (token != generationToken || mainDialog?.isShowing != true) {
                    return@post
                }
                if (pick == null) {
                    toast("تعذّر توليد هذا الصوت")
                } else {
                    generatedPicks[item.id] = pick
                    // مفتاح أيقونة الصف كان gen:id قبل معرفة الملف
                    playIcons.remove("gen:${item.id}")?.let {
                        playIcons[pick.uri.toString()] = it
                    }
                    togglePlay(pick)
                }
            }
        }.start()
    }

    /** إدراج مولّد: يُحفظ في «خاصتك» أولاً (مرة واحدة) ثم يُدرج عند رأس التشغيل. */
    private fun insertGenerated(item: GeneratedItem) {
        val known = generatedPicks[item.id]
        if (known != null && item.id in savedGeneratedIds &&
            known.uri.path?.let { File(it).isFile } == true
        ) {
            insert(known) // محفوظ أصلاً: إدراج فوري بلا توليد ولا انتظار
            return
        }
        val token = ++generationToken
        toast("جارٍ تجهيز «${item.name}»…")
        Thread {
            val pick = GeneratedAudioStore.savedPick(activity, item)
            mainHandler.post {
                if (token != generationToken || mainDialog?.isShowing != true) {
                    return@post
                }
                if (pick == null) {
                    toast("تعذّر تجهيز هذا الصوت")
                } else {
                    generatedPicks[item.id] = pick
                    savedGeneratedIds.add(item.id)
                    insert(pick)
                }
            }
        }.start()
    }


    // ---------- حوارات صغيرة: إعادة تسمية / حذف ----------

    private fun showRenameSheet(pick: MusicPick, onDone: () -> Unit) {
        if (!activityAlive()) return
        val dialog = BottomSheetDialog(activity)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        val root = verticalRoot()
        root.addView(tv("إعادة تسمية", 17f, COLOR_TEXT, bold = true))
        val input = searchField("اسم الصوت").apply {
            setText(pick.name)
            setSelection(text.length)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(14) }
        }
        root.addView(input)
        root.addView(
            buttonsRow(
                primaryText = "حفظ",
                primaryColor = COLOR_ORANGE,
                onPrimary = {
                    val newName = input.text?.toString()?.trim().orEmpty()
                    if (newName.isEmpty()) {
                        toast("اكتب اسماً أولاً")
                    } else if (MusicLibraryStore.rename(activity, pick, newName)) {
                        MusicFavoritesStore.updateName(activity, pick.uri, newName)
                        favoritesCache = null
                        for ((id, known) in generatedPicks) {
                            if (known.uri == pick.uri) {
                                generatedPicks[id] = known.copy(name = newName)
                            }
                        }
                        dialog.dismiss()
                        onDone()
                    } else {
                        toast("تعذّرت إعادة التسمية")
                    }
                },
                onCancel = { dialog.dismiss() }
            )
        )
        dialog.setContentView(root)
        dialog.show()
    }

    private fun showDeleteSheet(pick: MusicPick, onDone: () -> Unit) {
        if (!activityAlive()) return
        val dialog = BottomSheetDialog(activity)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        val root = verticalRoot()
        root.addView(tv("حذف الصوت؟", 17f, COLOR_TEXT, bold = true))
        root.addView(
            tv(
                "سيُحذف «${pick.name}» من مكتبة التطبيق نهائياً.",
                13f, COLOR_MUTED, bold = false
            ).apply { setPadding(0, dp(6), 0, 0) }
        )
        root.addView(
            buttonsRow(
                primaryText = "حذف",
                primaryColor = COLOR_DANGER,
                onPrimary = {
                    val deleted = MusicLibraryStore.delete(activity, pick)
                    if (!deleted) {
                        // فشل قابل لإعادة المحاولة: الورقة تبقى
                        // والمفضلة وحالة المولّد لا تُمسّ، وإلا
                        // ضاعت نجمة عنصر ما زال في المكتبة
                        toast("تعذّر الحذف، حاول مجدداً")
                    } else {
                        if (playingKey == pick.uri.toString()) {
                            stopPlayer()
                            refreshPlayIcons()
                        }
                        MusicFavoritesStore.remove(activity, pick.uri)
                        favoritesCache = null
                        // عيب 7.0: حذف مولّد محفوظ من «خاصتك» كان يترك
                        // نجمته برتقالية في المؤثرات، ونقرها يُحيي المحذوف
                        // ويعيد تفضيله بدل إلغائه — طهّر هويته المحفوظة
                        val goneIds = generatedPicks.filterValues {
                            it.uri == pick.uri
                        }.keys
                        goneIds.forEach {
                            generatedPicks.remove(it)
                            savedGeneratedIds.remove(it)
                        }
                        generatedFavorites = generatedFavorites - pick.uri.toString()
                        dialog.dismiss()
                        toast("حُذف من مكتبتك")
                        onDone()
                    }
                },
                onCancel = { dialog.dismiss() }
            )
        )
        dialog.setContentView(root)
        dialog.show()
    }

    private fun buttonsRow(
        primaryText: String,
        primaryColor: Int,
        onPrimary: () -> Unit,
        onCancel: () -> Unit
    ): View {
        val row = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(16) }
        }
        row.addView(pillButton(primaryText, primaryColor, Color.WHITE, onPrimary).apply {
            layoutParams = LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
            )
        })
        row.addView(pillButton("إلغاء", COLOR_CARD2, COLOR_TEXT, onCancel).apply {
            layoutParams = LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
            ).apply { marginStart = dp(10) }
        })
        return row
    }

    // ---------- مشغّل المعاينة ----------

    private fun togglePlay(pick: MusicPick) {
        val key = pick.uri.toString()
        val current = player
        if (key == playingKey && current != null) {
            playerPaused = !playerPaused
            if (!playerPreparing) {
                try {
                    if (playerPaused) current.pause() else current.start()
                } catch (e: Exception) {
                    stopPlayer()
                    toast("تعذّرت المعاينة")
                }
            }
            refreshPlayIcons()
            return
        }

        stopPlayer()
        try {
            val mp = MediaPlayer()
            mp.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            mp.setDataSource(activity, pick.uri)
            mp.setOnPreparedListener {
                if (player === it) {
                    playerPreparing = false
                    if (!playerPaused) {
                        try {
                            it.start()
                        } catch (e: Exception) {
                            stopPlayer()
                            toast("تعذّرت المعاينة")
                        }
                    }
                    refreshPlayIcons()
                }
            }
            mp.setOnCompletionListener {
                if (player === it) {
                    stopPlayer()
                    refreshPlayIcons()
                }
            }
            mp.setOnErrorListener { _, _, _ ->
                if (player === mp) {
                    stopPlayer()
                    refreshPlayIcons()
                    toast("تعذّرت معاينة هذا الصوت")
                }
                true
            }
            player = mp
            playingKey = key
            playerPaused = false
            playerPreparing = true
            mp.prepareAsync()
            refreshPlayIcons()
        } catch (e: Exception) {
            stopPlayer()
            refreshPlayIcons()
            toast("تعذّرت معاينة هذا الصوت")
        }
    }

    private fun stopPlayer() {
        try {
            player?.release()
        } catch (e: Exception) {
            // تجاهل
        }
        player = null
        playingKey = null
        playerPaused = false
        playerPreparing = false
    }

    private fun refreshPlayIcons() {
        playIcons.forEach { (key, icon) ->
            val playing = key == playingKey && !playerPaused
            icon.setImageResource(if (playing) R.drawable.ic_pause_24 else R.drawable.ic_play_24)
            icon.contentDescription = if (playing) "إيقاف مؤقت" else "معاينة"
        }
    }

    // ---------- تحميل البيانات (خيوط خلفية) ----------

    private fun loadDeviceSongs(onDone: () -> Unit) {
        if (deviceLoading) return
        deviceLoading = true
        Thread {
            val songs = queryDeviceSongs()
            mainHandler.post {
                deviceSongs = songs
                deviceLoading = false
                if (activityAlive() && mainDialog?.isShowing == true) onDone()
            }
        }.start()
    }

    private fun queryDeviceSongs(): List<DeviceSong> {
        val result = mutableListOf<DeviceSong>()
        try {
            val projection = arrayOf(
                MediaStore.Audio.Media._ID,
                MediaStore.Audio.Media.TITLE,
                MediaStore.Audio.Media.ARTIST,
                MediaStore.Audio.Media.DURATION
            )
            activity.contentResolver.query(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                projection,
                "${MediaStore.Audio.Media.IS_MUSIC} != 0",
                null,
                "${MediaStore.Audio.Media.DATE_ADDED} DESC"
            )?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
                val titleCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
                val artistCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
                val durationCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
                while (cursor.moveToNext() && result.size < MAX_DEVICE_READ) {
                    val id = cursor.getLong(idCol)
                    val title = cursor.getString(titleCol)?.trim()
                        .takeUnless { it.isNullOrEmpty() } ?: "بدون عنوان"
                    val artist = cursor.getString(artistCol)?.trim()
                        .takeUnless { it.isNullOrEmpty() || it == "<unknown>" }
                        ?: "فنان غير معروف"
                    val duration = cursor.getLong(durationCol).coerceAtLeast(0L)
                    val uri = ContentUris.withAppendedId(
                        MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id
                    )
                    result.add(DeviceSong(MusicPick(uri, title, duration, "device"), artist))
                }
            }
        } catch (e: Exception) {
            // إذن مفقود أو MediaStore غير متاح: قائمة فارغة بدل الانهيار.
        }
        return result
    }

    private fun loadLibrary(onDone: () -> Unit) {
        if (libraryLoading) return
        libraryLoading = true
        Thread {
            val items = MusicLibraryStore.list(activity)
            mainHandler.post {
                libraryItems = items
                libraryLoading = false
                if (activityAlive() && mainDialog?.isShowing == true) onDone()
            }
        }.start()
    }

    // ---------- إذن الصوتيات ----------

    private fun audioPermission(): String =
        if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO
        else Manifest.permission.READ_EXTERNAL_STORAGE

    private fun hasAudioPermission(): Boolean =
        ContextCompat.checkSelfPermission(activity, audioPermission()) ==
            PackageManager.PERMISSION_GRANTED

    // ---------- مكوّنات واجهة صغيرة ----------

    private fun activityAlive(): Boolean = !activity.isFinishing && !activity.isDestroyed

    private fun makeMainSheet(
        onBack: (() -> Unit)? = null
    ): BottomSheetDialog {
        val dialog = BottomSheetDialog(activity)
        if (onBack != null) {
            // رجوع النظام من المكتبة/المؤثرات يعود لورقة الإدراج
            // كزر «رجوع» الظاهر، لا يخرج للتحرير مباشرة
            dialog.onBackPressedDispatcher.addCallback(
                dialog,
                object : androidx.activity.OnBackPressedCallback(true) {
                    override fun handleOnBackPressed() = onBack()
                }
            )
        }
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        dialog.window?.setSoftInputMode(
            WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
        )
        dialog.setOnDismissListener {
            generationToken++
            stopPlayer()
            playIcons.clear()
            if (mainDialog === dialog) {
                mainDialog = null
                if (!replacingSheet) onDismissed()
            }
        }
        return dialog
    }

    private fun expandSheet(dialog: BottomSheetDialog, topFraction: Float) {
        try {
            val behavior = dialog.behavior
            behavior.isFitToContents = false
            behavior.skipCollapsed = true
            behavior.expandedOffset =
                (activity.resources.displayMetrics.heightPixels * topFraction).toInt()
            behavior.state = BottomSheetBehavior.STATE_EXPANDED
        } catch (e: Exception) {
            // الورقة تعمل حتى لو تعذّر ضبط سلوك التوسيع.
        }
    }

    private fun verticalRoot(): LinearLayout = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        layoutDirection = View.LAYOUT_DIRECTION_RTL
        background = GradientDrawable().apply {
            setColor(COLOR_BG)
            cornerRadii = floatArrayOf(
                dp(24).toFloat(), dp(24).toFloat(),
                dp(24).toFloat(), dp(24).toFloat(),
                0f, 0f, 0f, 0f
            )
        }
        setPadding(dp(18), dp(14), dp(18), dp(20))
    }

    private fun headerRow(
        title: String, onBack: (() -> Unit)? = null, onClose: () -> Unit
    ): View {
        val row = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            gravity = Gravity.CENTER_VERTICAL
        }
        if (onBack != null) {
            // رجوع واضح لورقة الإدراج بدل الخروج للتحرير مباشرة (2.0)
            row.addView(
                tv("رجوع", 14f, COLOR_TEXT, bold = true).apply {
                    gravity = Gravity.CENTER
                    minimumHeight = dp(48)
                    background = rounded(COLOR_CARD, 999)
                    setPadding(dp(16), dp(13), dp(16), dp(13))
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { marginEnd = dp(10) }
                    isClickable = true
                    setOnClickListener { onBack() }
                }
            )
        }
        row.addView(tv(title, 20f, COLOR_TEXT, bold = true).apply {
            layoutParams = LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
            )
        })
        row.addView(
            iconView(R.drawable.ic_close_24, COLOR_MUTED, COLOR_CARD, 48, 12, 999).apply {
                contentDescription = "إغلاق"
                setOnClickListener { onClose() }
            }
        )
        return row
    }

    /** بطاقة كبيرة في ورقة الإدراج (أيقونة في دائرة برتقالية خفيفة + اسم + وصف). */
    private fun bigCard(iconRes: Int, label: String, desc: String, onClick: () -> Unit): View {
        val card = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            gravity = Gravity.CENTER_HORIZONTAL
            background = rounded(COLOR_CARD, 20)
            setPadding(dp(10), dp(20), dp(10), dp(18))
            layoutParams = LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
            ).apply { marginEnd = dp(10) }
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
        }
        card.addView(iconView(iconRes, COLOR_ORANGE, COLOR_ORANGE_SOFT, 64, 17, 999))
        card.addView(tv(label, 15f, COLOR_TEXT, bold = true).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(12), 0, 0)
        })
        card.addView(tv(desc, 12f, COLOR_MUTED, bold = false).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(4), 0, 0)
        })
        return card
    }

    /** بطاقة إجراء في «خاصتك» (استخراج من فيديو / تطبيق الملفات). */
    private fun actionCard(iconRes: Int, label: String, desc: String, onClick: () -> Unit): View {
        val card = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            background = rounded(COLOR_CARD, 18)
            setPadding(dp(14), dp(16), dp(14), dp(16))
            layoutParams = LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
            ).apply { marginEnd = dp(10) }
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
        }
        card.addView(iconView(iconRes, COLOR_ORANGE, COLOR_ORANGE_SOFT, 46, 12, 14))
        card.addView(tv(label, 15f, COLOR_TEXT, bold = true).apply {
            setPadding(0, dp(10), 0, 0)
        })
        card.addView(tv(desc, 12f, COLOR_MUTED, bold = false).apply {
            setPadding(0, dp(3), 0, 0)
        })
        return card
    }

    /** آخر بطاقة في الصف لا تحتاج هامشاً جانبياً (حتى تتساوى الحواف في RTL). */
    private fun clearLastCardMargin(row: LinearLayout) {
        val last = row.getChildAt(row.childCount - 1) ?: return
        (last.layoutParams as? LinearLayout.LayoutParams)?.marginEnd = 0
    }

    private fun searchField(hint: String): EditText = EditText(activity).apply {
        this.hint = hint
        setHintTextColor(COLOR_MUTED)
        setTextColor(COLOR_TEXT)
        textSize = 14f
        isSingleLine = true
        inputType = InputType.TYPE_CLASS_TEXT
        layoutDirection = View.LAYOUT_DIRECTION_RTL
        gravity = Gravity.START or Gravity.CENTER_VERTICAL
        background = rounded(COLOR_CARD, 14)
        minimumHeight = dp(48)
        setPadding(dp(14), dp(12), dp(14), dp(12))
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(12) }
    }

    private class ChipRowState(
        val chips: List<TextView>,
        var selected: Int,
        var onPick: (Int) -> Unit
    )

    /** صف شرائح أفقية قابل للتمرير (تصنيفات/فرز/تصفية) بهدف لمس 48dp. */
    private fun chipRow(
        labels: List<String>, selected: Int, onPick: (Int) -> Unit
    ): View {
        val row = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(0, dp(10), 0, dp(2))
        }
        val chips = mutableListOf<TextView>()
        lateinit var state: ChipRowState
        labels.forEachIndexed { index, label ->
            val isSelected = index == selected
            val chip = tv(
                label, 13f,
                if (isSelected) Color.WHITE else COLOR_MUTED, bold = true
            ).apply {
                gravity = Gravity.CENTER
                minimumHeight = dp(48)
                background = rounded(
                    if (isSelected) COLOR_ORANGE else COLOR_CARD, 999
                )
                setPadding(dp(16), dp(12), dp(16), dp(12))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply {
                    marginEnd = if (index == labels.lastIndex) 0 else dp(8)
                }
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    if (index != state.selected) state.onPick(index)
                }
            }
            chips.add(chip)
            row.addView(chip)
        }
        state = ChipRowState(chips, selected, onPick)
        return HorizontalScrollView(activity).apply {
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            isHorizontalScrollBarEnabled = false
            tag = state
            addView(row)
        }
    }

    /**
     * تحديث اختيار الشرائح في مكانها (5.2): إعادة بناء الصف كانت
     * تصفّر تمريره الأفقي فيقفز بعيداً عن الشريحة التي نقرتها،
     * وتعيد بناء كل الخلفيات مع كل نقرة.
     */
    private fun updateChipRow(
        view: View, selected: Int, onPick: ((Int) -> Unit)? = null
    ) {
        val state = view.tag as? ChipRowState ?: return
        if (onPick != null) state.onPick = onPick
        if (state.selected == selected) return
        state.chips.getOrNull(state.selected)?.apply {
            background = rounded(COLOR_CARD, 999)
            setTextColor(COLOR_MUTED)
        }
        state.chips.getOrNull(selected)?.apply {
            background = rounded(COLOR_ORANGE, 999)
            setTextColor(Color.WHITE)
        }
        state.selected = selected
    }

    private fun sectionHeader(title: String): View =
        tv(title, 14f, COLOR_ORANGE, bold = true).apply {
            setPadding(0, dp(14), 0, dp(8))
        }

    private fun pillButton(
        text: String,
        bgColor: Int,
        textColor: Int,
        onClick: () -> Unit
    ): TextView = tv(text, 14f, textColor, bold = true).apply {
        gravity = Gravity.CENTER
        minimumHeight = dp(48)
        background = rounded(bgColor, 14)
        setPadding(dp(16), dp(13), dp(16), dp(13))
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        isClickable = true
        isFocusable = true
        setOnClickListener { onClick() }
    }

    private fun emptyText(text: String): TextView =
        tv(text, 13f, COLOR_MUTED, bold = false).apply {
            gravity = Gravity.CENTER
            setPadding(dp(16), dp(36), dp(16), dp(36))
        }

    private fun tv(text: String, sizeSp: Float, color: Int, bold: Boolean): TextView =
        TextView(activity).apply {
            this.text = text
            textSize = sizeSp
            setTextColor(color)
            if (bold) typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }

    private fun iconView(
        iconRes: Int,
        tint: Int,
        bgColor: Int,
        sizeDp: Int,
        padDp: Int,
        radiusDp: Int
    ): ImageView = ImageView(activity).apply {
        setImageResource(iconRes)
        imageTintList = ColorStateList.valueOf(tint)
        if (bgColor != Color.TRANSPARENT) background = rounded(bgColor, radiusDp)
        setPadding(dp(padDp), dp(padDp), dp(padDp), dp(padDp))
        layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp))
        isClickable = true
        isFocusable = true
    }

    private fun rounded(color: Int, radiusDp: Int): GradientDrawable =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(radiusDp).toFloat()
        }

    private fun dp(value: Int): Int =
        (value * activity.resources.displayMetrics.density + 0.5f).toInt()

    private fun toast(message: String) {
        if (activityAlive()) Toast.makeText(activity, message, Toast.LENGTH_SHORT).show()
    }

    /**
     * مدة بأرقام لاتينية: أقل من 10 ثوانٍ بعُشر ثانية (نقرة 0.12ث كانت
     * تظهر «0:00» مضللة)، ثم m:ss أو h:mm:ss.
     */
    private fun formatDuration(durationMs: Long): String {
        val ms = max(0L, durationMs)
        if (ms < 10_000L) {
            return String.format(Locale.US, "%.1f ث", ms / 1000.0)
        }
        val totalSeconds = ms / 1000
        val hours = totalSeconds / 3600
        val minutes = (totalSeconds % 3600) / 60
        val seconds = totalSeconds % 60
        return if (hours > 0) {
            String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(Locale.US, "%d:%02d", minutes, seconds)
        }
    }
}

/**
 * توليد كسول لكتالوج [GeneratedAudio]: المعاينة تولّد ملف WAV في
 * ذاكرة التطبيق المؤقتة مرة واحدة، والإدراج يحفظه في «خاصتك» عبر
 * [MusicLibraryStore] مرة واحدة ثم يعيد استخدام المحفوظ. لا توليد
 * جماعي مقدماً ولا ملفات لعناصر لم تُستخدم (عيب ما قبل 3.4).
 * يعمل على خيط خلفي فقط.
 */
private object GeneratedAudioStore {

    private const val SAMPLE_RATE = 44100
    private const val CACHE_VERSION = 1
    private val lock = Any()

    /** ملف معاينة: المحفوظ في خاصتك إن وجد، وإلا توليد مؤقت. */
    fun previewPick(context: Context, item: GeneratedItem): MusicPick? =
        synchronized(lock) {
            savedExisting(context, item) ?: cacheFile(context, item)?.let { file ->
                MusicPick(Uri.fromFile(file), item.name, item.durationMs, item.source)
            }
        }

    /** ملف محفوظ في «خاصتك» جاهز للإدراج والتصدير، يُولَّد عند أول مرة فقط. */
    fun savedPick(context: Context, item: GeneratedItem): MusicPick? =
        synchronized(lock) {
            savedExisting(context, item) ?: cacheFile(context, item)?.let { file ->
                MusicLibraryStore.addFile(context, file, item.name, item.source)
            }
        }

    /**
     * كل المحفوظ السليم من الكتالوج دفعة واحدة بقراءة فهرس واحدة،
     * بدل فحص كل عنصر على حدة عند فتح الورقة (4.0). خيط خلفي فقط.
     */
    fun savedPicks(context: Context): Map<String, MusicPick> =
        synchronized(lock) {
            val byKey = MusicLibraryStore.list(context)
                .associateBy { it.name to it.source }
            GeneratedAudio.items.mapNotNull { item ->
                val found = byKey[item.name to item.source]
                    ?: return@mapNotNull null
                val file = found.uri.path?.let { File(it) }
                    ?: return@mapNotNull null
                val expectedBytes =
                    44L + item.durationMs * SAMPLE_RATE / 1000L * 2L
                val ok = file.isFile &&
                    file.length() > expectedBytes * 3 / 4 &&
                    found.durationMs > item.durationMs * 3 / 4
                if (ok) item.id to found else null
            }.toMap()
        }

    /**
     * نسخة محفوظة سليمة بنفس الاسم والمصدر (تشمل مؤثرات ما قبل 3.4)،
     * مع فحص حجم/مدة حتى لا يُعاد استخدام ملف ناقص للأبد كما كان.
     */
    private fun savedExisting(context: Context, item: GeneratedItem): MusicPick? {
        val found = MusicLibraryStore.list(context).firstOrNull {
            it.name == item.name && it.source == item.source
        } ?: return null
        val file = found.uri.path?.let { File(it) } ?: return null
        val expectedBytes = 44L + item.durationMs * SAMPLE_RATE / 1000L * 2L
        val sizeOk = file.isFile && file.length() > expectedBytes * 3 / 4
        val durationOk = found.durationMs > item.durationMs * 3 / 4
        return if (sizeOk && durationOk) found else null
    }

    /** ملف WAV مؤقت بحجم متوقع بالضبط؛ الناقص/التالف يُعاد توليده. */
    private fun cacheFile(context: Context, item: GeneratedItem): File? {
        val dir = File(context.cacheDir, "generated_audio").apply {
            if (!exists()) mkdirs()
        }
        val file = File(dir, "${item.id}_v$CACHE_VERSION.wav")
        val samples = (item.seconds * SAMPLE_RATE).toInt()
        val expected = 44L + samples * 2L
        if (file.isFile && file.length() == expected) return file
        val temp = File(dir, "${item.id}_v$CACHE_VERSION.tmp")
        return try {
            writeWav(temp, GeneratedAudio.renderSamples(item, SAMPLE_RATE))
            if (temp.length() != expected) {
                temp.delete()
                null
            } else {
                file.delete()
                if (temp.renameTo(file)) file else {
                    temp.copyTo(file, overwrite = true)
                    temp.delete()
                    file
                }
            }
        } catch (e: Exception) {
            temp.delete()
            null
        }
    }

    private fun writeWav(file: File, samples: ShortArray) {
        val dataSize = samples.size * 2
        FileOutputStream(file).use { out ->
            fun writeIntLE(value: Int) {
                out.write(value and 0xFF)
                out.write((value shr 8) and 0xFF)
                out.write((value shr 16) and 0xFF)
                out.write((value shr 24) and 0xFF)
            }
            fun writeShortLE(value: Int) {
                out.write(value and 0xFF)
                out.write((value shr 8) and 0xFF)
            }
            out.write("RIFF".toByteArray(Charsets.US_ASCII))
            writeIntLE(36 + dataSize)
            out.write("WAVE".toByteArray(Charsets.US_ASCII))
            out.write("fmt ".toByteArray(Charsets.US_ASCII))
            writeIntLE(16) // حجم مقطع fmt
            writeShortLE(1) // PCM
            writeShortLE(1) // قناة واحدة
            writeIntLE(SAMPLE_RATE)
            writeIntLE(SAMPLE_RATE * 2) // معدل البايتات
            writeShortLE(2) // محاذاة الإطار
            writeShortLE(16) // بت لكل عينة
            out.write("data".toByteArray(Charsets.US_ASCII))
            writeIntLE(dataSize)
            val buffer = ByteArray(8192)
            var pos = 0
            for (sample in samples) {
                val v = sample.toInt()
                buffer[pos++] = (v and 0xFF).toByte()
                buffer[pos++] = ((v shr 8) and 0xFF).toByte()
                if (pos == buffer.size) {
                    out.write(buffer)
                    pos = 0
                }
            }
            if (pos > 0) out.write(buffer, 0, pos)
        }
    }
}
