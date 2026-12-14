package com.tharunbirla.librecuts

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.view.View
import android.widget.Toast
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import android.os.Parcelable
import android.widget.TextView
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.tharunbirla.librecuts.databinding.ActivityMainBinding
import com.tharunbirla.librecuts.utils.ErrorCode
import com.tharunbirla.librecuts.utils.setBounceClickListener

/**
 * هل يبقى الوصول إلى وسيط بعد انتهاء منح المشاركة المؤقت؟
 * (CodeRabbit ج3) لا إعفاء بالسلطة وحدها: MediaStore لا تُعدّ
 * دائمة إلا بإذن وسائط فعلي ممنوح وقت التشغيل لنوع المجموعة
 * نفسه (إعلان المانيفست أو منح قراءة مؤقت لا يكفيان، و
 * READ_MEDIA_VISUAL_USER_SELECTED يغطي المختار فقط فلا يُعفى
 * به وسيط مشاركة قد لا يكون ضمنه)، وسلطة ببادئة الحزمة لا
 * تُعفى أصلاً بلا منح دائم محفوظ — لا مزوّد خاص بنا يبرّرها.
 * المنح الدائم المحفوظ وحده يكفي لأي سلطة.
 */
internal object DurableMediaAccess {
    /** إذن الوسائط المستقل لمجموعة MediaStore، أو null إن غمض نوعها. */
    fun mediaPermission(sdk: Int, pathSegments: List<String>): String? {
        if (sdk < 33) return "android.permission.READ_EXTERNAL_STORAGE"
        return when {
            "video" in pathSegments ->
                "android.permission.READ_MEDIA_VIDEO"
            "images" in pathSegments ->
                "android.permission.READ_MEDIA_IMAGES"
            "audio" in pathSegments ->
                "android.permission.READ_MEDIA_AUDIO"
            else -> null
        }
    }

    fun isDurable(
        uri: String,
        authority: String?,
        pathSegments: List<String>,
        persistedReadUris: Set<String>,
        sdk: Int,
        grantedPermissions: Set<String>
    ): Boolean =
        uri in persistedReadUris ||
            (authority == "media" &&
                mediaPermission(sdk, pathSegments)
                    ?.let { it in grantedPermissions } == true)
}

/**
 * مطالبة فتح مشاركة معلّقة مرة واحدة (ج4): التصنيف في
 * خيط، وإعادة إنشاء الشاشة أثناءه كانت تُسقط النتيجة
 * (isDestroyed) فتضيع مشاركة فيديوين بلا فتح. المشاركة
 * تُحفظ في حالة الشاشة وتستأنفها النسخة الجديدة، وهذه
 * المطالبة تمنع فتحين إن أكملت النسختان التصنيف معاً:
 * أول مطالبة تفوز والباقي يُسكت.
 */
internal object PendingShareClaim {
    private var nextId = 0L
    private val claimed = mutableSetOf<Long>()

    @Synchronized fun newId(): Long = ++nextId

    /** true لأول مطالبة فقط بهذا المعرف. */
    @Synchronized fun claim(id: Long): Boolean = claimed.add(id)

    @Synchronized fun isClaimed(id: Long): Boolean = id in claimed

    // معرف مستأنف بعد موت عملية: العدّاد يبدأ من صفر
    // فيُرفع فوقه حتى لا تصطدم مشاركة جديدة بمعرفه
    @Synchronized fun reserve(id: Long) {
        if (id > nextId) nextId = id
    }
}

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private var currentTab = 0
    private var appliedTab = -1
    // «المزيد» تُضخَّم عند أول فتح فقط (4.4) فتفتح الرئيسية أخف؛
    // مراجع عناصرها تُحفظ هنا بعد التضخيم وتكون null قبلها
    private var moreRoot: View? = null
    private var tvExportFolder: TextView? = null
    private var tvAudioFolder: TextView? = null
    private var tvSnapshotFolder: TextView? = null
    private var tvLanguage: TextView? = null
    private var tvHaptic: TextView? = null
    private var tvFullscreen: TextView? = null
    private var tvEncoder: TextView? = null
    private var switchHaptic: com.google.android.material.materialswitch.MaterialSwitch? = null
    private var switchFullscreen: com.google.android.material.materialswitch.MaterialSwitch? = null
    // حارس نقر مزدوج (4.4): نقرتان سريعتان كانتا تكدّسان
    // محررين/حوارين فوق بعضهما فيضيع المستخدم بين نسختين
    private var navigating = false
    private var lastSheetAt = 0L
    private var shownDraftCount = -1
    // قائمة اللغات تُبنى مرة لكل لغة واجهة (5.6): فتح الحوار
    // كان يعيد قراءة إعداد locales وتحليل XML كل مرة
    private var cachedLanguages: Pair<String, List<LanguageItem>>? = null
    // مشاركة قيد التصنيف (ج4): تُحفظ في onSaveInstanceState
    // فتستأنفها النسخة الجديدة بعد إعادة إنشاء، وتُصفَّر
    // عند مطالبتها/توجيهها فلا تُفتح مرتين
    private var pendingShareId = 0L
    private var pendingShareUris: List<Uri> = emptyList()
    private var pendingShareType: String? = null

    /**
     * إطلاق شاشة مرة واحدة حتى العودة (onResume يحرّر
     * الحارس). فشل الإطلاق نفسه (6.2) كان يترك الحارس
     * مقفلاً أو ينهار بالتطبيق؛ صار يحرّره وينبّه بصدق.
     */
    private fun launchOnce(block: () -> Unit) {
        if (navigating) return
        navigating = true
        try {
            block()
        } catch (e: Exception) {
            navigating = false
            Log.e("MainActivity", "Launch failed", e)
            showToast("تعذّر فتح الشاشة")
        }
    }

    /** فتح حوار/ورقة: يمنع التكديس بنقرة مزدوجة فقط. */
    private fun sheetOnce(block: () -> Unit) {
        val now = android.os.SystemClock.uptimeMillis()
        if (now - lastSheetAt < 500) return
        lastSheetAt = now
        try {
            block()
        } catch (e: Exception) {
            Log.e("MainActivity", "Sheet failed", e)
        }
    }
    // تصفح النظام متعدد الاختيار (6.8): كان عنصراً واحداً
    // فقط رغم أن الاستديو يقبل مقاطع كثيرة، فيعيد المستخدم
    // الفتح لكل مقطع. السقف نفسه سقف المشاركة ويُعلن قصّه.
    private val selectVideoLauncher =
        registerForActivityResult(
            ActivityResultContracts.OpenMultipleDocuments()
        ) { uris: List<Uri> ->
            if (uris.isNotEmpty()) {
                val routing =
                    com.tharunbirla.librecuts.utils.ShareRouting
                if (uris.size > routing.MAX_SHARED) showToast(
                    "فُتحت أول ${routing.MAX_SHARED} عناصر فقط"
                )
                navigateToEditingScreen(uris.take(routing.MAX_SHARED))
            }
        }

    private val selectFolderLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
            if (uri != null) {
                try {
                    val takeFlags: Int = Intent.FLAG_GRANT_READ_URI_PERMISSION or
                            Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                    contentResolver.takePersistableUriPermission(uri, takeFlags)

                    val prefs = getSharedPreferences("librecuts_prefs", MODE_PRIVATE)
                    // المجلد نفسه مجدداً بلا كتابة إعداد عبثية (6.8)
                    if (!com.tharunbirla.librecuts.utils.HomeLogic
                            .folderChanged(
                                prefs.getString("export_directory_uri", null),
                                uri.toString()
                            )
                    ) return@registerForActivityResult
                    releaseFolderGrant(prefs.getString("export_directory_uri", null), uri, "export_directory_uri")
                    prefs.edit().putString("export_directory_uri", uri.toString()).apply()
                    tvExportFolder?.let { updateExportFolderUI("export_directory_uri", uri, it, R.string.str_default_movies_librecuts) }
                } catch (e: Exception) {
                    Log.e("FolderSelectionError", "Error securing permission for URI", e)
                    showToast(getString(R.string.toast_failed_to_set_export_folder))
                }
            }
        }

    private val selectAudioFolderLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
            if (uri != null) {
                try {
                    val takeFlags: Int = Intent.FLAG_GRANT_READ_URI_PERMISSION or
                            Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                    contentResolver.takePersistableUriPermission(uri, takeFlags)

                    val prefs = getSharedPreferences("librecuts_prefs", MODE_PRIVATE)
                    // المجلد نفسه مجدداً بلا كتابة إعداد عبثية (6.8)
                    if (!com.tharunbirla.librecuts.utils.HomeLogic
                            .folderChanged(
                                prefs.getString("export_audio_directory_uri", null),
                                uri.toString()
                            )
                    ) return@registerForActivityResult
                    releaseFolderGrant(prefs.getString("export_audio_directory_uri", null), uri, "export_audio_directory_uri")
                    prefs.edit().putString("export_audio_directory_uri", uri.toString()).apply()
                    tvAudioFolder?.let { updateExportFolderUI("export_audio_directory_uri", uri, it, R.string.str_default_music_librecuts) }
                } catch (e: Exception) {
                    Log.e("FolderSelectionError", "Error securing permission for URI", e)
                    showToast(getString(R.string.toast_failed_to_set_export_folder))
                }
            }
        }

    private val selectSnapshotFolderLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
            if (uri != null) {
                try {
                    val takeFlags: Int = Intent.FLAG_GRANT_READ_URI_PERMISSION or
                            Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                    contentResolver.takePersistableUriPermission(uri, takeFlags)

                    val prefs = getSharedPreferences("librecuts_prefs", MODE_PRIVATE)
                    // المجلد نفسه مجدداً بلا كتابة إعداد عبثية (6.8)
                    if (!com.tharunbirla.librecuts.utils.HomeLogic
                            .folderChanged(
                                prefs.getString("export_snapshot_directory_uri", null),
                                uri.toString()
                            )
                    ) return@registerForActivityResult
                    releaseFolderGrant(prefs.getString("export_snapshot_directory_uri", null), uri, "export_snapshot_directory_uri")
                    prefs.edit().putString("export_snapshot_directory_uri", uri.toString()).apply()
                    tvSnapshotFolder?.let { updateExportFolderUI("export_snapshot_directory_uri", uri, it, R.string.str_default_pictures_librecuts) }
                } catch (e: Exception) {
                    Log.e("FolderSelectionError", "Error securing permission for URI", e)
                    showToast(getString(R.string.toast_failed_to_set_export_folder))
                }
            }
        }

    /**
     * تحرير إذن SAF الدائم لمجلد لم يعد مستعملاً (5.0): تغيير
     * المجلد أو إعادته للافتراضي كان يترك الإذن القديم محجوزاً
     * للأبد، والأذونات الدائمة محدودة العدد عند النظام. لكن
     * إن كانت وجهة أخرى (فيديو/صوت/لقطات) تشير لنفس المجلد
     * يبقى المنح، وإلا انكسر تصديرها بصمت.
     */
    private fun releaseFolderGrant(
        oldRaw: String?, keep: Uri? = null, changingKey: String
    ) {
        val old = oldRaw?.let { try { Uri.parse(it) } catch (e: Exception) { null } }
            ?: return
        if (old == keep) return
        if (com.tharunbirla.librecuts.utils.ExportFolders
                .isUsedByOtherDestination(this, old, changingKey)
        ) return
        try {
            contentResolver.releasePersistableUriPermission(
                old,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
        } catch (e: Exception) { }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // Laqta is Arabic-first: default to Arabic/RTL unless the
        // user picked a language. A flag remembers the pick, so
        // choosing "system default" (empty locales) sticks instead
        // of being forced back to Arabic on the next launch (3.2).
        val langPrefs = getSharedPreferences("librecuts_prefs", MODE_PRIVATE)
        if (!langPrefs.getBoolean("language_chosen", false)) {
            if (AppCompatDelegate.getApplicationLocales().isEmpty) {
                AppCompatDelegate.setApplicationLocales(
                    LocaleListCompat.forLanguageTags("ar")
                )
            }
            langPrefs.edit().putBoolean("language_chosen", true).apply()
        }
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(binding.root) { v, insets ->
            val nav = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.navigationBars())
            v.setPadding(v.paddingLeft, v.paddingTop, v.paddingRight, nav.bottom)
            insets
        }

        binding.btnImport.setBounceClickListener {
            Log.d("ButtonClick", "Launching video selection.")
            selectVideo()
        }

        binding.btnPhoto.setBounceClickListener {
            launchOnce { startActivity(Intent(this, PhotoEditorActivity::class.java)) }
        }

        binding.btnCollage.setBounceClickListener {
            launchOnce { startActivity(Intent(this, CollageActivity::class.java)) }
        }

        binding.btnTemplates.setBounceClickListener {
            launchOnce {
                startActivity(
                    Intent(this, com.tharunbirla.librecuts.studio.StudioActivity::class.java)
                        .putExtra(com.tharunbirla.librecuts.studio.StudioActivity.EXTRA_OPEN_TEMPLATES, true)
                )
            }
        }

        binding.btnOpenProject.setBounceClickListener {
            // بطاقة المسودات تفتح مسودات استديو الفيديو الجديد
            launchOnce {
                startActivity(
                    Intent(this, com.tharunbirla.librecuts.studio.StudioActivity::class.java)
                        .putExtra(com.tharunbirla.librecuts.studio.StudioActivity.EXTRA_OPEN_DRAFTS, true)
                )
            }
        }

        binding.tabMore.background = inactiveTabBg

        // Setup bottom navigation tab switching
        binding.tabHome.setBounceClickListener {
            switchTab(0)
        }
        
        binding.tabMore.setBounceClickListener {
            switchTab(1)
        }
        // منطقة اللمس نصف الشريط كله (6.8): النقر بجانب
        // حبة التبويب الصغيرة كان لا يفعل شيئاً رغم أنه
        // داخل نصف التبويب بصرياً
        binding.tabHomeArea.setOnClickListener { switchTab(0) }
        binding.tabMoreArea.setOnClickListener { switchTab(1) }
        // استعادة التبويب بعد تدوير/إعادة إنشاء (3.8): كان
        // المستخدم في «المزيد» فيرجع للرئيسية فجأة
        switchTab(savedInstanceState?.getInt("current_tab", 0) ?: 0)
        // رجوع من «المزيد» يعود للرئيسية لا يخرج من التطبيق
        onBackPressedDispatcher.addCallback(
            this,
            object : androidx.activity.OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    if (currentTab != 0) switchTab(0)
                    else {
                        isEnabled = false
                        onBackPressedDispatcher.onBackPressed()
                    }
                }
            }
        )

        // وسائط مشاركة/فتح خارجي: عند الإنشاء الطازج فقط (5.0).
        // إعادة الإنشاء (تدوير/وضع ليلي/قتل عملية) كانت تعيد
        // فتح المحرر نفسه فوق المستخدم كل مرة لأن intent باقٍ.
        if (savedInstanceState == null) handleIntent(intent)
        else resumePendingShare(savedInstanceState)
        // ورقة منتقي نجت من إعادة الإنشاء: مستمعاها كانا
        // لامدا في النسخة القديمة فيضيعان، ونقر عنصر يغلق
        // الورقة بصمت بلا فتح شيء (6.2) — يُعاد ربطهما
        (supportFragmentManager
            .findFragmentByTag("MediaPickerBottomSheet")
            as? com.tharunbirla.librecuts.customviews
                .MediaPickerBottomSheet)?.let { bindPicker(it) }

    }

    /** تضخيم «المزيد» وربط إعداداتها عند أول فتح فقط (4.4). */
    private fun ensureMore() {
        if (moreRoot != null) return
        val root = binding.moreStub.inflate()
        moreRoot = root
        tvExportFolder = root.findViewById(R.id.tvCurrentExportFolder)
        tvAudioFolder = root.findViewById(R.id.tvCurrentAudioExportFolder)
        tvSnapshotFolder = root.findViewById(R.id.tvCurrentSnapshotExportFolder)
        tvLanguage = root.findViewById(R.id.tvCurrentLanguage)
        tvHaptic = root.findViewById(R.id.tvCurrentHapticFeedback)
        tvFullscreen = root.findViewById(R.id.tvCurrentFullscreenEditor)
        tvEncoder = root.findViewById(R.id.tvCurrentDefaultEncoder)
        switchHaptic = root.findViewById(R.id.switchHapticFeedback)
        switchFullscreen = root.findViewById(R.id.switchFullscreenEditor)
        val prefs = getSharedPreferences("librecuts_prefs", MODE_PRIVATE)
        root.findViewById<View>(R.id.btnChangeExportFolder).setBounceClickListener {
            tvExportFolder?.let {
                showFolderDialog("export_directory_uri", selectFolderLauncher, it,
                    R.string.str_default_movies_librecuts)
            }
        }
        root.findViewById<View>(R.id.btnChangeAudioExportFolder).setBounceClickListener {
            tvAudioFolder?.let {
                showFolderDialog("export_audio_directory_uri",
                    selectAudioFolderLauncher, it,
                    R.string.str_default_music_librecuts)
            }
        }
        root.findViewById<View>(R.id.btnChangeSnapshotExportFolder).setBounceClickListener {
            tvSnapshotFolder?.let {
                showFolderDialog("export_snapshot_directory_uri",
                    selectSnapshotFolderLauncher, it,
                    R.string.str_default_pictures_librecuts)
            }
        }
        root.findViewById<View>(R.id.btnChangeLanguage).setBounceClickListener {
            showLanguageDialog()
        }
        root.findViewById<View>(R.id.btnOpenSourceLicenses).setBounceClickListener {
            launchOnce {
                com.mikepenz.aboutlibraries.LibsBuilder()
                    .withActivityTitle(getString(R.string.str_open_source_licenses))
                    .withSearchEnabled(true)
                    .start(this)
            }
        }
        refreshFolderStates()
        updateLanguageUI()
        updateHapticFeedbackUI()
        root.findViewById<View>(R.id.btnToggleHapticFeedback).setBounceClickListener {
            val current = prefs.getBoolean("haptic_feedback", true)
            prefs.edit().putBoolean("haptic_feedback", !current).apply()
            updateHapticFeedbackUI()
        }
        updateFullscreenEditorUI()
        root.findViewById<View>(R.id.btnToggleFullscreenEditor).setBounceClickListener {
            val current = prefs.getBoolean("fullscreen_editor", false)
            prefs.edit().putBoolean("fullscreen_editor", !current).apply()
            updateFullscreenEditorUI()
        }
        updateEncoderUI()
        root.findViewById<View>(R.id.btnChangeDefaultEncoder).setBounceClickListener {
            showEncoderDialog()
        }
        try {
            val pInfo = packageManager.getPackageInfo(packageName, 0)
            root.findViewById<TextView>(R.id.tvAboutVersion).text = "v${pInfo.versionName}"
        } catch (e: Exception) {
            root.findViewById<TextView>(R.id.tvAboutVersion).text = "Laqta"
        }
        // أصل المشروع مفتوح المصدر، مُسمّى بصدق (3.2)
        root.findViewById<View>(R.id.btnOriginGithub).setBounceClickListener {
            openUrl("https://github.com/tharunbirla/LibreCuts")
        }
    }

    private fun updateExportFolderUI(
        prefKey: String, uri: Uri?, textView: TextView,
        defaultStringResId: Int, usable: Boolean? = null
    ) {
        if (uri == null) {
            val def = getString(defaultStringResId)
            if (textView.text?.toString() != def) textView.text = def
            return
        }
        val path = try {
            uri.lastPathSegment?.split(":")?.lastOrNull()
        } catch (e: Exception) { null }
        val name = if (!path.isNullOrEmpty()) path
            else getString(R.string.str_custom_directory)
        // حالة صادقة (3.8): مجلد سُحب إذنه لا يظهر كأنه سليم
        val shown = if (usable ?: com.tharunbirla.librecuts
                .utils.ExportFolders.isCustomUsable(this, prefKey)
        ) name else getString(R.string.str_folder_unavailable, name)
        if (textView.text?.toString() != shown) textView.text = shown
    }

    /** حالات مجلدات «المزيد» — فقط إن ضُخّمت أصلاً (4.4). */
    private fun refreshFolderStates() {
        if (moreRoot == null) return
        val prefs = getSharedPreferences("librecuts_prefs", MODE_PRIVATE)
        // أذونات دائمة تُجلب مرة للمجلدات الثلاثة (6.8)
        // بدل جلبها من النظام مع كل مجلد عند كل عودة
        val usable = com.tharunbirla.librecuts.utils
            .ExportFolders.usableCustomKeys(
                this,
                listOf(
                    "export_directory_uri",
                    "export_audio_directory_uri",
                    "export_snapshot_directory_uri"
                )
            )
        fun folder(key: String, tv: TextView?, def: Int) {
            tv ?: return
            val raw = prefs.getString(key, null)
            updateExportFolderUI(
                key, raw?.let { Uri.parse(it) }, tv, def,
                usable = raw == null || key in usable
            )
        }
        folder("export_directory_uri", tvExportFolder,
            R.string.str_default_movies_librecuts)
        folder("export_audio_directory_uri", tvAudioFolder,
            R.string.str_default_music_librecuts)
        folder("export_snapshot_directory_uri", tvSnapshotFolder,
            R.string.str_default_pictures_librecuts)
    }

    /**
     * تحديث ما يُرى فقط (5.0): عدّ المسودات إن كانت الرئيسية
     * ظاهرة، وحالات المجلدات إن كانت «المزيد» ظاهرة — لا فحص
     * قرص/أذونات لتبويب مخفي عند كل عودة. تبديل التبويب يحدّث
     * ما صار ظاهراً.
     */
    private fun refreshHomeStates() {
        if (!::binding.isInitialized) return
        if (currentTab != 0) { refreshFolderStates(); return }
        val n = com.tharunbirla.librecuts.studio.DraftStore.count(this)
        if (n == shownDraftCount) return
        shownDraftCount = n
        binding.tvDraftsDesc.text = when {
            n == 0 -> getString(R.string.laqta_drafts_desc)
            n == 1 -> getString(R.string.str_drafts_one)
            else -> getString(R.string.str_drafts_many, n)
        }
    }

    override fun onResume() {
        super.onResume()
        navigating = false
        refreshHomeStates()
    }

    private data class LanguageItem(
        val tag: String,
        val displayName: String
    )

    private fun getAvailableLanguages(): List<LanguageItem> {
        val cacheKey = AppCompatDelegate.getApplicationLocales()
            .toLanguageTags() + "|" +
            java.util.Locale.getDefault().toLanguageTag()
        cachedLanguages?.let { if (it.first == cacheKey) return it.second }
        val result = mutableListOf<LanguageItem>()
        result.add(LanguageItem("", getString(R.string.str_system_default)))

        val tags = mutableSetOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            try {
                val localeConfig = android.app.LocaleConfig(this)
                val locales = localeConfig.supportedLocales
                if (locales != null) {
                    for (i in 0 until locales.size()) {
                        val locale = locales.get(i)
                        if (locale != null) {
                            tags.add(locale.toLanguageTag())
                        }
                    }
                }
            } catch (e: Exception) {
                Log.e("MainActivity", "LocaleConfig error", e)
            }
        }

        if (tags.isEmpty()) {
            try {
                val resId = resources.getIdentifier("_generated_res_locale_config", "xml", packageName)
                if (resId != 0) {
                    val parser = resources.getXml(resId)
                    var eventType = parser.eventType
                    while (eventType != org.xmlpull.v1.XmlPullParser.END_DOCUMENT) {
                        if (eventType == org.xmlpull.v1.XmlPullParser.START_TAG && parser.name == "locale") {
                            val name = parser.getAttributeValue("http://schemas.android.com/apk/res/android", "name")
                            if (!name.isNullOrEmpty()) {
                                tags.add(name)
                            }
                        }
                        eventType = parser.next()
                    }
                }
            } catch (e: Exception) {
                Log.e("MainActivity", "XmlParser _generated_res_locale_config error", e)
            }
        }

        if (tags.isEmpty()) {
            // كل اللغات المشحونة فعلاً (5.0): القائمة الاحتياطية
            // القديمة بلا العربية أصلاً، فلو فشل مصدرا الإعداد
            // لما أمكن إعادة اختيار العربية من «المزيد».
            tags.addAll(listOf(
                "ar", "en", "cs", "de", "el", "es", "et", "hi",
                "in", "it", "nl", "pt-BR", "ru", "sk", "ta",
                "tr", "zh-CN"
            ))
        }

        val items = tags.map { tag ->
            val locale = java.util.Locale.forLanguageTag(tag)
            val name = when (tag.lowercase()) {
                "pt-br" -> "Português (Brasil)"
                "zh-cn" -> "中文 (简体)"
                "zh-tw" -> "中文 (繁體)"
                else -> locale.getDisplayName(locale).replaceFirstChar { if (it.isLowerCase()) it.titlecase(locale) else it.toString() }
            }
            LanguageItem(tag, name)
        }.sortedBy { it.displayName.lowercase() }

        result.addAll(items)
        cachedLanguages = cacheKey to result
        return result
    }

    private fun setTextIfChanged(tv: TextView?, value: String) {
        if (tv != null && tv.text?.toString() != value) tv.text = value
    }

    private fun updateLanguageUI() {
        val currentLocales = AppCompatDelegate.getApplicationLocales()
        if (currentLocales.isEmpty) {
            setTextIfChanged(
                tvLanguage, getString(R.string.str_system_default)
            )
        } else {
            val locale = currentLocales.get(0)
            val tag = locale?.toLanguageTag() ?: ""
            val name = when (tag.lowercase()) {
                "pt-br" -> "Português (Brasil)"
                "zh-cn" -> "中文 (简体)"
                "zh-tw" -> "中文 (繁體)"
                else -> locale?.getDisplayName(locale)?.replaceFirstChar { if (it.isLowerCase()) it.titlecase(locale) else it.toString() }
            }
            setTextIfChanged(
                tvLanguage,
                name ?: getString(R.string.str_system_default)
            )
        }
    }

    private fun updateHapticFeedbackUI() {
        val prefs = getSharedPreferences("librecuts_prefs", MODE_PRIVATE)
        val isEnabled = prefs.getBoolean("haptic_feedback", true)
        if (switchHaptic?.isChecked != isEnabled) {
            switchHaptic?.isChecked = isEnabled
        }
        setTextIfChanged(tvHaptic, getString(
            if (isEnabled) R.string.str_haptic_enabled_desc
            else R.string.str_haptic_disabled_desc
        ))
    }

    private fun updateFullscreenEditorUI() {
        val prefs = getSharedPreferences("librecuts_prefs", MODE_PRIVATE)
        val isFullscreen = prefs.getBoolean("fullscreen_editor", false)
        if (switchFullscreen?.isChecked != isFullscreen) {
            switchFullscreen?.isChecked = isFullscreen
        }
        setTextIfChanged(tvFullscreen, getString(
            if (isFullscreen) R.string.str_fullscreen_enabled_desc
            else R.string.str_fullscreen_disabled_desc
        ))
    }

    private fun updateEncoderUI() {
        val prefs = getSharedPreferences("librecuts_prefs", MODE_PRIVATE)
        val defaultEncoder = prefs.getString("default_encoder", "software") ?: "software"
        setTextIfChanged(tvEncoder, getString(
            if (defaultEncoder == "software") {
                R.string.str_encoder_software
            } else R.string.str_encoder_hardware
        ))
    }

    private fun showEncoderDialog() = sheetOnce {
        val prefs = getSharedPreferences("librecuts_prefs", MODE_PRIVATE)
        val currentEncoder = prefs.getString("default_encoder", "software") ?: "software"
        val options = arrayOf(
            getString(R.string.str_encoder_hardware),
            getString(R.string.str_encoder_software)
        )
        val selectedIndex = if (currentEncoder == "software") 1 else 0

        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.str_default_encoder)
            .setMessage(R.string.str_encoder_hardware_desc)
            .setSingleChoiceItems(options, selectedIndex) { dialog, which ->
                val chosenEncoder = if (which == 1) "software" else "hardware"
                // اختيار الحالي نفسه بلا كتابة إعداد بلا أثر (6.2)
                if (com.tharunbirla.librecuts.utils.HomeLogic
                        .encoderChanged(currentEncoder, chosenEncoder)
                ) {
                    prefs.edit()
                        .putString("default_encoder", chosenEncoder)
                        .apply()
                    updateEncoderUI()
                }
                dialog.dismiss()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun showLanguageDialog() = sheetOnce {
        val dialog = BottomSheetDialog(this)
        val view = layoutInflater.inflate(R.layout.language_bottom_sheet_dialog, null)
        dialog.setContentView(view)

        view.findViewById<View>(R.id.btnCloseSheet)?.setBounceClickListener {
            dialog.dismiss()
        }

        val container = view.findViewById<android.widget.LinearLayout>(R.id.layoutLanguageContainer)
        val currentLocales = AppCompatDelegate.getApplicationLocales()
        val currentTag = if (currentLocales.isEmpty) "" else (currentLocales.get(0)?.toLanguageTag() ?: "")

        val availableLanguages = getAvailableLanguages()

        for (item in availableLanguages) {
            val itemView = layoutInflater.inflate(R.layout.item_language_selection, container, false)
            val tvName = itemView.findViewById<TextView>(R.id.tvLanguageName)
            val ivCheck = itemView.findViewById<android.widget.ImageView>(R.id.ivCheckLanguage)

            tvName.text = item.displayName

            val isSelected = if (item.tag.isEmpty()) {
                currentTag.isEmpty()
            } else {
                currentTag.equals(item.tag, ignoreCase = true) ||
                (item.tag.length == 2 && currentTag.startsWith(item.tag, ignoreCase = true))
            }

            ivCheck.visibility = if (isSelected) View.VISIBLE else View.GONE

            itemView.setBounceClickListener {
                // اللغة الحالية نفسها: إغلاق فقط، بلا إعادة
                // إنشاء الرئيسية كلها بلا تغيير (6.2)
                if (com.tharunbirla.librecuts.utils.HomeLogic
                        .isCurrentLanguage(currentTag, item.tag)
                ) {
                    dialog.dismiss()
                    return@setBounceClickListener
                }
                val appLocale = if (item.tag.isEmpty()) {
                    LocaleListCompat.getEmptyLocaleList()
                } else {
                    LocaleListCompat.forLanguageTags(item.tag)
                }
                getSharedPreferences("librecuts_prefs", MODE_PRIVATE)
                    .edit().putBoolean("language_chosen", true).apply()
                AppCompatDelegate.setApplicationLocales(appLocale)
                updateLanguageUI()
                dialog.dismiss()
            }

            container?.addView(itemView)
        }

        dialog.show()
    }

    // مخزنة مرة واحدة: تبديل التبويب لا يخصص شيئاً (خفة الحركة)
    private val activeTabBg by lazy {
        ContextCompat.getDrawable(this, R.drawable.bg_nav_active_pill)
    }
    private val inactiveTabBg by lazy {
        val attrs = intArrayOf(
            android.R.attr.selectableItemBackgroundBorderless
        )
        val ta = obtainStyledAttributes(attrs)
        val bg = ta.getDrawable(0)
        ta.recycle()
        bg
    }
    private val activeTabColor by lazy {
        ContextCompat.getColor(this, R.color.colorPrimary)
    }
    private val inactiveTabColor by lazy {
        ContextCompat.getColor(this, R.color.inactiveTool)
    }

    private fun switchTab(tabIndex: Int) {
        if (tabIndex == appliedTab) return
        val firstApply = appliedTab == -1
        appliedTab = tabIndex
        currentTab = tabIndex
        val home = tabIndex == 0
        if (!home) ensureMore()
        binding.layoutHomeContent.visibility =
            if (home) View.VISIBLE else View.GONE
        moreRoot?.visibility = if (home) View.GONE else View.VISIBLE
        binding.tabHome.isSelected = home
        binding.tabMore.isSelected = !home
        binding.tabHome.background =
            if (home) activeTabBg else inactiveTabBg
        binding.ivHome.setColorFilter(
            if (home) activeTabColor else inactiveTabColor
        )
        binding.tvHomeLabel.setTextColor(
            if (home) activeTabColor else inactiveTabColor
        )
        // أول تطبيق في onCreate يليه onResume المحدّث أصلاً
        if (!firstApply) refreshHomeStates()
        binding.tabMore.background =
            if (home) inactiveTabBg else activeTabBg
        binding.ivMore.setColorFilter(
            if (home) inactiveTabColor else activeTabColor
        )
        binding.tvMoreLabel.setTextColor(
            if (home) inactiveTabColor else activeTabColor
        )
    }

    /** اختيار مجلد تصدير أو إعادته للافتراضي (لم يكن ممكناً). */
    private fun showFolderDialog(
        prefKey: String,
        launcher: ActivityResultLauncher<Uri?>,
        textView: TextView,
        defaultStringResId: Int
    ) = sheetOnce {
        val prefs = getSharedPreferences("librecuts_prefs", MODE_PRIVATE)
        val hasCustom = prefs.getString(prefKey, null) != null
        val options = if (hasCustom) {
            arrayOf(
                getString(R.string.str_choose_folder),
                getString(R.string.str_reset_default_folder)
            )
        } else {
            arrayOf(getString(R.string.str_choose_folder))
        }
        MaterialAlertDialogBuilder(this)
            .setItems(options) { _, which ->
                if (which == 0) {
                    launcher.launch(null)
                } else {
                    releaseFolderGrant(prefs.getString(prefKey, null), changingKey = prefKey)
                    prefs.edit().remove(prefKey).apply()
                    updateExportFolderUI(prefKey, null, textView, defaultStringResId)
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun openUrl(url: String) = launchOnce {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (e: Exception) {
            navigating = false
            showToast("تعذّر فتح الرابط")
        }
    }





    /** مستمعا المنتقي: يُربطان عند الإنشاء وبعد إعادة إنشاء الورقة. */
    private fun bindPicker(
        picker: com.tharunbirla.librecuts.customviews
            .MediaPickerBottomSheet
    ) {
        picker.onMediaSelectedListener = { uri ->
            try {
                val takeFlags = Intent.FLAG_GRANT_READ_URI_PERMISSION
                contentResolver.takePersistableUriPermission(uri, takeFlags)
            } catch (e: Exception) {
                Log.d("VideoSelection", "Could not take persistable permission: ${e.message}")
            }
            navigateToEditingScreen(uri)
        }
        picker.onBrowseSystemFoldersRequested = {
            selectVideoLauncher.launch(arrayOf("video/*", "image/*"))
        }
    }

    private fun selectVideo() = sheetOnce {
        // ورقة مفتوحة أصلاً لا تُكدَّس فوقها ثانية (5.0): حارس
        // 500ms وحده لا يمنع نقرة لاحقة أثناء فتح الورقة
        if (supportFragmentManager.findFragmentByTag("MediaPickerBottomSheet") != null) return@sheetOnce
        Log.d("VideoSelection", "Launching video picker.")
        val picker = com.tharunbirla.librecuts.customviews
            .MediaPickerBottomSheet.newInstance(
                com.tharunbirla.librecuts.customviews
                    .MediaPickerBottomSheet.MediaType.VIDEO,
                showTabs = true, showAudio = false
            )
        bindPicker(picker)
        picker.show(supportFragmentManager, "MediaPickerBottomSheet")
    }


    private fun navigateToEditingScreen(videoUri: Uri) =
        navigateToEditingScreen(listOf(videoUri))

    private fun navigateToEditingScreen(uris: List<Uri>) = launchOnce {
        if (uris.isEmpty()) { navigating = false; return@launchOnce }
        // إذن دائم إن أتاحه المزوّد (مستندات) فتبقى المسودة
        // قابلة للفتح لاحقاً. منح المشاركة المؤقتة ترفض التثبيت:
        // لا صمت بعد اليوم (CodeRabbit ج2) — نتحقق من المنح
        // الدائمة الفعلية ونبلّغ إن بقي عنصر بمنح مؤقت فقط،
        // لأن مسودته قد لا تُفتح بعد انتهاء المنح ولا إعادة
        // الحفظ تستعيد الوصول.
        uris.forEach { uri ->
            try {
                contentResolver.takePersistableUriPermission(
                    uri, Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            } catch (e: Exception) { }
        }
        // تحقق لكل عنصر بعد محاولات التثبيت (ج3): منح دائم
        // محفوظ فعلاً، أو MediaStore بإذن وسائط ممنوح وقت
        // التشغيل لنوعه. لا إعفاء بسلطة MediaStore أو بادئة
        // الحزمة وحدها
        val persistedRead = try {
            contentResolver.persistedUriPermissions
                .filter { it.isReadPermission }
                .mapTo(HashSet()) { it.uri.toString() }
        } catch (e: Exception) { emptySet<String>() }
        val granted = listOf(
            Manifest.permission.READ_MEDIA_VIDEO,
            Manifest.permission.READ_MEDIA_IMAGES,
            Manifest.permission.READ_MEDIA_AUDIO,
            Manifest.permission.READ_EXTERNAL_STORAGE
        ).filter {
            ContextCompat.checkSelfPermission(this, it) ==
                PackageManager.PERMISSION_GRANTED
        }.toSet()
        val nonDurable = uris.count { uri ->
            !DurableMediaAccess.isDurable(
                uri.toString(), uri.authority, uri.pathSegments,
                persistedRead, Build.VERSION.SDK_INT, granted
            )
        }
        if (nonDurable > 0) {
            showToast(
                if (uris.size == 1) {
                    "تنبيه: منح هذا الملف مؤقت — قد لا تُفتح " +
                        "المسودة لاحقاً بعد انتهاء المنح"
                } else {
                    "تنبيه: $nonDurable من ${uris.size} ملفات " +
                        "بمنح مؤقت — قد لا تُفتح المسودة كاملة لاحقاً"
                }
            )
        }
        val intent = Intent(this, com.tharunbirla.librecuts.studio.StudioActivity::class.java).apply {
            putExtra("VIDEO_URI", uris[0])
            if (uris.size > 1) putParcelableArrayListExtra(
                com.tharunbirla.librecuts.studio.StudioActivity
                    .EXTRA_VIDEO_URIS,
                ArrayList(uris)
            )
            data = uris[0]
            // منح القراءة ينتقل عبر ClipData لكل العناصر،
            // لا عبر الإضافات وحدها (5.6)
            // ClipData يدوي: newUri كان يستعلم نوع MIME من
            // مزوّد المرسل على الخيط الرئيسي (ج3)
            clipData = android.content.ClipData(
                android.content.ClipDescription(
                    "laqta-shared", arrayOf("*/*")
                ),
                android.content.ClipData.Item(uris[0])
            ).apply {
                uris.drop(1).forEach {
                    addItem(android.content.ClipData.Item(it))
                }
            }
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(intent)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt("current_tab", currentTab)
        // مشاركة لم تُوجَّه بعد (ج4): حفظها هنا وحده يجعل
        // إعادة الإنشاء أثناء التصنيف تستأنفها بدل إسقاطها.
        // بعد التوجيه تُصفَّر فلا يبقى ما يُعاد فتحه
        if (pendingShareUris.isNotEmpty() &&
            !PendingShareClaim.isClaimed(pendingShareId)
        ) {
            outState.putLong(KEY_SHARE_ID, pendingShareId)
            outState.putStringArrayList(
                KEY_SHARE_URIS,
                ArrayList(pendingShareUris.map { it.toString() })
            )
            outState.putString(KEY_SHARE_TYPE, pendingShareType)
        }
    }

    /**
     * استئناف مشاركة علّقها تصنيف نسخة سابقة (ج4): تُعاد
     * تصنيفاً من جديد في هذه النسخة، والمطالبة تضمن فتحاً
     * واحداً ولو أكمل خيط النسخة القديمة أيضاً.
     */
    private fun resumePendingShare(state: Bundle) {
        val uris = state.getStringArrayList(KEY_SHARE_URIS)
            ?.mapNotNull { runCatching { Uri.parse(it) }.getOrNull() }
            ?.filter { it.scheme == "content" }
            .orEmpty()
        if (uris.isEmpty()) return
        val id = state.getLong(KEY_SHARE_ID, 0L)
        if (id == 0L || PendingShareClaim.isClaimed(id)) return
        PendingShareClaim.reserve(id)
        classifyShare(id, uris, state.getString(KEY_SHARE_TYPE))
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    /**
     * وسائط مشاركة/فتح خارجي (5.6): مفرد ومتعدد، من
     * EXTRA_STREAM أو ClipData أو data، ونوع كل عنصر يُحلّ
     * من مزوّده عند غموض نوع intent (عام/غائب) بدل ابتلاع
     * المشاركة بصمت. صورة واحدة لمحرر الصور، والباقي
     * للاستديو كمقاطع، ولا وسيط صالح = تنبيه صادق.
     */
    private fun handleIntent(intent: Intent?) {
        if (intent == null) return
        val action = intent.action ?: return
        if (action != Intent.ACTION_SEND &&
            action != Intent.ACTION_SEND_MULTIPLE &&
            action != Intent.ACTION_VIEW &&
            action != Intent.ACTION_EDIT
        ) return
        // مجموعة مرتبة لا قائمة (6.8): فحص الاحتواء الخطي
        // مع مشاركة كبيرة كان تربيعياً قبل أي قصّ
        val uriSet = linkedSetOf<Uri>()
        fun add(uri: Uri?) {
            // مشاركة خارجية: content فقط (CodeRabbit ج2).
            // file:// من مرسل كان يُفحص بمساره المحلي بهوية
            // لقطة؛ المنح المشروعة تأتي عبر مزوّد محتوى.
            if (uri != null && uri.scheme == "content") {
                uriSet.add(uri)
            }
        }
        @Suppress("DEPRECATION")
        when (action) {
            Intent.ACTION_SEND ->
                add(intent.getParcelableExtra<Parcelable>(
                    Intent.EXTRA_STREAM) as? Uri)
            Intent.ACTION_SEND_MULTIPLE ->
                intent.getParcelableArrayListExtra<Parcelable>(
                    Intent.EXTRA_STREAM
                )?.forEach { add(it as? Uri) }
            else -> add(intent.data)
        }
        intent.clipData?.let { clip ->
            for (i in 0 until clip.itemCount) add(clip.getItemAt(i).uri)
        }
        // يُستهلك intent مرة واحدة (5.0) فلا يعيد فتح المحرر
        // عند أي إعادة إنشاء لاحقة للرئيسية
        setIntent(Intent())
        classifyShare(
            PendingShareClaim.newId(), uriSet.toList(), intent.type
        )
    }

    /**
     * تصنيف مشاركة في خلفية ثم توجيهها مرة واحدة (ج3/ج4).
     * تُسجَّل معلّقة قبل بدء الخيط فتلتقطها حالة الشاشة
     * عند إعادة إنشاء، وإن انتهت الشاشة فعلاً (finishing)
     * أثناء التصنيف لا يُفتح شيء بعدها ولا تُستأنف.
     */
    private fun classifyShare(
        shareId: Long, uris: List<Uri>, declaredType: String?
    ) {
        pendingShareId = shareId
        // سقف الفحص نفسه: حفظ آلاف الروابط في الحالة بلا
        // فائدة، والزائد عن الفحص يُعلن قصّه كالمعتاد
        pendingShareUris = uris.take(
            com.tharunbirla.librecuts.utils.ShareRouting.MAX_SCANNED + 1
        )
        pendingShareType = declaredType
        val routing = com.tharunbirla.librecuts.utils.ShareRouting
        Thread({
            // فحص محدود (6.8): يتوقف بعد تجاوز سقف القبول
            // أو حد الفحص بدل فحص مشاركة ضخمة كلها
            val typed = mutableListOf<Pair<Uri, String?>>()
            var scanned = 0
            for (uri in uris) {
                if (routing.scanEnough(typed.size, scanned)) break
                scanned++
                val type = if (routing.isMediaType(declaredType) &&
                    uris.size == 1
                ) declaredType else try {
                    contentResolver.getType(uri) ?: declaredType
                } catch (e: Exception) { declaredType }
                if (routing.isMediaType(type)) typed.add(uri to type)
            }
            val truncatedScan = scanned < uris.size
            runOnUiThread {
                // انتهاء فعلي يكتم الفتح (ج4)؛ إعادة إنشاء
                // وحدها لا تكتمه: النسخة الجديدة تستأنف من
                // الحالة المحفوظة، والمطالبة تمنع الفتحين
                if (isFinishing) return@runOnUiThread
                if (isDestroyed) return@runOnUiThread
                if (!PendingShareClaim.claim(shareId)) {
                    return@runOnUiThread
                }
                if (pendingShareId == shareId) {
                    pendingShareUris = emptyList()
                    pendingShareType = null
                }
                routeSharedMedia(typed, truncatedScan)
            }
        }, "laqta-share-classify").start()
    }

    /** توجيه وسائط مشاركة صُنّفت أنواعها (على الخيط الرئيسي). */
    private fun routeSharedMedia(
        typed: List<Pair<Uri, String?>>, truncatedScan: Boolean
    ) {
        val routing = com.tharunbirla.librecuts.utils.ShareRouting
        when (routing.destination(typed.map { it.second })) {
            com.tharunbirla.librecuts.utils.ShareRouting.Destination.NONE ->
                showToast("تعذّر فتح هذا الملف في لقطة")
            com.tharunbirla.librecuts.utils.ShareRouting.Destination.PHOTO_EDITOR -> {
                if (truncatedScan) showToast(
                    "فُتح أول عنصر صالح فقط"
                )
                launchOnce {
                startActivity(
                    Intent(this, PhotoEditorActivity::class.java).apply {
                        data = typed[0].first
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                )
                }
            }
            com.tharunbirla.librecuts.utils.ShareRouting.Destination.STUDIO -> {
                val shared = typed.take(routing.MAX_SHARED)
                    .map { it.first }
                if (typed.size > shared.size || truncatedScan) {
                    showToast(
                        "فُتحت أول ${shared.size} عناصر فقط"
                    )
                }
                navigateToEditingScreen(shared)
            }
        }
    }

    private companion object {
        const val KEY_SHARE_ID = "pending_share_id"
        const val KEY_SHARE_URIS = "pending_share_uris"
        const val KEY_SHARE_TYPE = "pending_share_type"
    }

    private fun showToast(message: String) {
        Log.d("ToastMessage", "Showing toast: $message")
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

}