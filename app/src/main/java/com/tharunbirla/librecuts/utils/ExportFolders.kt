package com.tharunbirla.librecuts.utils

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import java.io.File

/**
 * مجلدات التصدير التي يختارها المستخدم من «المزيد» (SAF tree URI).
 * قبل 3.2 كانت هذه الإعدادات محفوظة ولا يقرأها أحد، فكان الحفظ
 * دائماً في Movies/Music/Pictures/Laqta مهما اختار المستخدم.
 * الآن: إن وُجد مجلد مختار يُحفظ فيه فعلاً، وإلا الافتراضي.
 */
object ExportFolders {
    const val PREFS = "librecuts_prefs"
    const val KEY_VIDEO = "export_directory_uri"
    const val KEY_AUDIO = "export_audio_directory_uri"
    const val KEY_SNAPSHOT = "export_snapshot_directory_uri"

    fun customTreeUri(context: Context, key: String): Uri? {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(key, null) ?: return null
        return try { Uri.parse(raw) } catch (e: Exception) { null }
    }

    /**
     * هل المجلد المختار ما زال قابلاً للكتابة فعلاً؟ إذن SAF
     * الدائم قد يُسحب أو يختفي المجلد/البطاقة، فكانت «المزيد»
     * تعرض اسمه كأنه سليم ولا يكتشف المستخدم إلا عند فشل
     * التصدير (3.8). فحص رخيص من قائمة الأذونات الدائمة فقط.
     */
    fun isCustomUsable(context: Context, key: String): Boolean {
        val uri = customTreeUri(context, key) ?: return true
        return try {
            context.contentResolver.persistedUriPermissions.any {
                it.uri == uri && it.isWritePermission
            }
        } catch (e: Exception) { false }
    }

    /**
     * المجلدات المختارة الصالحة من [keys] دفعة واحدة (6.8):
     * «المزيد» كانت تجلب قائمة الأذونات الدائمة من النظام
     * ثلاث مرات (مرة لكل مجلد) عند كل فتح/عودة، فصارت
     * مرة واحدة. مفتاح بلا مجلد مختار ليس في النتيجة.
     */
    fun usableCustomKeys(
        context: Context, keys: List<String>
    ): Set<String> {
        val chosen = keys.mapNotNull { key ->
            customTreeUri(context, key)?.let { key to it }
        }
        if (chosen.isEmpty()) return emptySet()
        val writable = try {
            context.contentResolver.persistedUriPermissions
                .filter { it.isWritePermission }
                .mapTo(HashSet()) { it.uri }
        } catch (e: Exception) { return emptySet() }
        return chosen.filter { it.second in writable }
            .mapTo(HashSet()) { it.first }
    }

    /**
     * هل وجهة أخرى (فيديو/صوت/لقطات) غير [exceptKey] تشير
     * لنفس [uri]؟ المجلد الواحد قد يخدم وجهتين، وتحرير منح
     * SAF عند تغيير إحداهما كان يكسر الأخرى الصامتة.
     */
    fun isUsedByOtherDestination(
        context: Context, uri: Uri, exceptKey: String
    ): Boolean = listOf(KEY_VIDEO, KEY_AUDIO, KEY_SNAPSHOT)
        .filter { it != exceptKey }
        .any { customTreeUri(context, it) == uri }

    /** اسم المجلد المختار للعرض، أو الافتراضي إن لم يُختر شيء. */
    fun label(context: Context, key: String, defaultLabel: String): String {
        val uri = customTreeUri(context, key) ?: return defaultLabel
        val name = uri.lastPathSegment?.split(":")?.lastOrNull()
        return if (!name.isNullOrEmpty()) name else "المجلد المختار"
    }

    /**
     * نسخ [file] إلى المجلد المختار إن وُجد، مع فحص إلغاء وتأكد
     * من الحجم. يعيد null إن لم يُختر مجلد (ليحفظ المتصل افتراضياً)،
     * ويرمي خطأ عربياً إن اختير مجلد وتعذّر الحفظ فيه — لا حفظ
     * صامت في مكان آخر غير الذي اختاره المستخدم.
     */
    fun saveCopyIfCustom(
        context: Context,
        key: String,
        file: File,
        displayName: String,
        mimeType: String,
        isCancelled: () -> Boolean = { false }
    ): Pair<Uri, Long>? {
        val tree = customTreeUri(context, key) ?: return null
        val resolver = context.contentResolver
        val parentDoc = try {
            DocumentsContract.buildDocumentUriUsingTree(
                tree, DocumentsContract.getTreeDocumentId(tree)
            )
        } catch (e: Exception) {
            throw IllegalStateException(
                "مجلد التصدير المختار لم يعد صالحاً — اختره مجدداً من «المزيد»."
            )
        }
        val uri = try {
            DocumentsContract.createDocument(
                resolver, parentDoc, mimeType, displayName
            )
        } catch (e: Exception) { null }
            ?: throw IllegalStateException(
                "تعذّر إنشاء «$displayName» في مجلد التصدير المختار — " +
                    "تحقق من إذن المجلد ومساحة التخزين، أو أعد المجلد " +
                    "لالافتراضي من «المزيد»."
            )
        try {
            val out = resolver.openOutputStream(uri)
                ?: throw IllegalStateException(
                    "تعذّر فتح مجلد التصدير المختار للحفظ."
                )
            out.use { o ->
                file.inputStream().use { input ->
                    val buffer = ByteArray(256 * 1024)
                    while (true) {
                        if (isCancelled()) {
                            throw IllegalStateException("أُلغي التصدير")
                        }
                        val read = input.read(buffer)
                        if (read < 0) break
                        o.write(buffer, 0, read)
                    }
                    o.flush()
                }
            }
            val expected = file.length()
            val savedSize = try {
                resolver.openFileDescriptor(uri, "r")?.use { it.statSize }
            } catch (e: Exception) { null }
            if (savedSize != null && savedSize >= 0 && savedSize != expected) {
                throw IllegalStateException(
                    "حُفظ الملف ناقصاً في مجلد التصدير المختار — حُذف الناقص."
                )
            }
            return uri to expected
        } catch (e: Exception) {
            try { DocumentsContract.deleteDocument(resolver, uri) }
            catch (_: Exception) { }
            throw e
        }
    }

    /**
     * كتابة بث (صورة مرسومة) إلى المجلد المختار. يعيد اسم الملف
     * عند النجاح، وnull إن لم يُختر مجلد أو تعذّر الحفظ فيه
     * (محرر الصورة يعرض رسالة فشل صادقة عند null).
     */
    fun writeStreamIfCustom(
        context: Context,
        key: String,
        displayName: String,
        mimeType: String,
        write: (java.io.OutputStream) -> Boolean
    ): String? {
        val tree = customTreeUri(context, key) ?: return null
        val resolver = context.contentResolver
        val uri = try {
            val parentDoc = DocumentsContract.buildDocumentUriUsingTree(
                tree, DocumentsContract.getTreeDocumentId(tree)
            )
            DocumentsContract.createDocument(
                resolver, parentDoc, mimeType, displayName
            )
        } catch (e: Exception) { null } ?: return null
        return try {
            val out = resolver.openOutputStream(uri)
                ?: throw IllegalStateException("no stream")
            out.use { if (!write(it)) throw IllegalStateException("write") }
            displayName
        } catch (e: Exception) {
            try { DocumentsContract.deleteDocument(resolver, uri) }
            catch (_: Exception) { }
            null
        }
    }
}
