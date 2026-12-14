package com.tharunbirla.librecuts.customviews

import android.content.ContentUris
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.util.Size
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.widget.PopupMenu
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.tharunbirla.librecuts.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import kotlinx.coroutines.Job

class MediaPickerBottomSheet : BottomSheetDialogFragment() {

    enum class MediaType { VIDEO, IMAGE, AUDIO }

    data class MediaModel(
        val id: Long,
        val uri: Uri,
        val displayName: String,
        val durationMs: Long,
        val type: MediaType,
        val dateAdded: Long,
        val bucketName: String = "All",
        val artist: String = "فنان غير معروف",
        val localFile: File? = null
    )

    var initialMediaType: MediaType = MediaType.VIDEO
    var showCategoryTabs: Boolean = false
    var showAudioTab: Boolean = true

    companion object {
        private const val ARG_INITIAL = "initial_type"
        private const val ARG_TABS = "show_tabs"
        private const val ARG_AUDIO_TAB = "show_audio_tab"
        private const val STATE_TYPE = "current_type"
        private const val STATE_ALBUM = "selected_album"
        private const val MAX_FALLBACK_CANDIDATES = 5000
        private const val MAX_FALLBACK_ITEMS = 300
        private val VIDEO_EXTS =
            setOf("mp4", "mkv", "mov", "avi", "3gp", "webm")
        private val IMAGE_EXTS =
            setOf("jpg", "jpeg", "png", "webp", "gif", "bmp")
        private val AUDIO_EXTS =
            setOf("mp3", "wav", "m4a", "aac", "ogg", "flac")

        /**
         * إعداد المنتقي في arguments (6.2): كان في حقول عادية
         * فإعادة إنشاء الورقة (تدوير/قتل عملية) تصفّره
         * وتصفّر المستمعين، فيصير نقر أي عنصر إغلاقاً صامتاً
         * بلا فتح شيء. المستمعان يعيد ربطهما المستدعي.
         */
        fun newInstance(
            initial: MediaType, showTabs: Boolean, showAudio: Boolean
        ) = MediaPickerBottomSheet().apply {
            arguments = Bundle().apply {
                putString(ARG_INITIAL, initial.name)
                putBoolean(ARG_TABS, showTabs)
                putBoolean(ARG_AUDIO_TAB, showAudio)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        arguments?.let { args ->
            initialMediaType = try {
                MediaType.valueOf(
                    args.getString(ARG_INITIAL) ?: MediaType.VIDEO.name
                )
            } catch (e: Exception) { MediaType.VIDEO }
            showCategoryTabs = args.getBoolean(ARG_TABS)
            showAudioTab = args.getBoolean(ARG_AUDIO_TAB, true)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(STATE_TYPE, currentMediaType.name)
        outState.putString(STATE_ALBUM, selectedAlbum)
    }
    var onMediaSelectedListener: ((Uri) -> Unit)? = null
    var onBrowseSystemFoldersRequested: (() -> Unit)? = null

    private lateinit var rvMediaGrid: RecyclerView
    private lateinit var pbLoading: ProgressBar
    private lateinit var layoutEmptyContainer: View
    private lateinit var tvEmptyState: TextView
    private lateinit var btnGrantPermission: View
    private lateinit var btnSystemPickerFallback: View
    private lateinit var layoutTabsContainer: View
    private lateinit var chipGroupFilter: ChipGroup
    private lateinit var chipVideos: Chip
    private lateinit var chipImages: Chip
    private lateinit var chipAudio: Chip
    private lateinit var btnAlbumDropdown: View
    private lateinit var tvSelectedAlbumName: TextView

    private val allFetchedItems = mutableListOf<MediaModel>()
    // مرجع لقائمة قائمة (الكل أو ألبوم) لا نسخة منها (6.2):
    // التصفية كانت تنسخ كل العناصر مع كل تبديل ألبوم/تحميل
    private var displayedItems: List<MediaModel> = allFetchedItems
    private val albumBuckets = mutableMapOf<String, MutableList<MediaModel>>()
    // أسماء الألبومات مرتبة مرة عند التحميل لا مع كل فتح قائمة
    private var sortedBucketNames: List<String> = emptyList()
    private var selectedAlbum: String = "All"
    private var currentMediaType: MediaType = MediaType.VIDEO
    private var adapter: MediaAdapter? = null
    // حارس سباق التحميل (5.6): تبديل التبويب بسرعة كان يترك
    // استعلام النوع السابق الأبطأ يكتب فوق نتائج النوع الحالي
    private var loadGeneration = 0
    // مهمة التحميل الحالية (6.8): تبديل التبويب بسرعة كان
    // يترك استعلامات الأنواع السابقة تعمل كلها بالتوازي
    // وتتنافس على القرص رغم إهمال نتائجها
    private var loadJob: Job? = null
    // ذاكرة مصغرات صغيرة (5.6): التمرير ذهاباً وإياباً كان
    // يعيد تحميل كل مصغرة من MediaStore مع كل ربط
    private val thumbCache = object :
        android.util.LruCache<String, Bitmap>(8 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        if (view == null) return@registerForActivityResult
        // إذن النوع المعروض نفسه (5.6): منح الصور وحده لا
        // يجعل تبويب الفيديو يعمل، وكان يخفي زر المنح فوق
        // قائمة فارغة بلا تفسير
        if (hasRequiredPermissions()) {
            btnGrantPermission.visibility = View.GONE
            loadMedia(currentMediaType)
        } else {
            pbLoading.visibility = View.GONE
            layoutEmptyContainer.visibility = View.VISIBLE
            tvEmptyState.text = "تم رفض الإذن. امنح الوصول أو تصفح المجلدات."
            btnGrantPermission.visibility = View.VISIBLE
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View? {
        return inflater.inflate(R.layout.bottom_sheet_media_picker, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        view.findViewById<View>(R.id.btnCloseSheet)?.setOnClickListener {
            dismiss()
        }

        rvMediaGrid = view.findViewById(R.id.rvMediaGrid)
        pbLoading = view.findViewById(R.id.pbLoading)
        layoutEmptyContainer = view.findViewById(R.id.layoutEmptyContainer)
        tvEmptyState = view.findViewById(R.id.tvEmptyState)
        btnGrantPermission = view.findViewById(R.id.btnGrantPermission)
        btnSystemPickerFallback = view.findViewById(R.id.btnSystemPickerFallback)
        layoutTabsContainer = view.findViewById(R.id.layoutTabsContainer)
        chipGroupFilter = view.findViewById(R.id.chipGroupFilter)
        chipVideos = view.findViewById(R.id.chipVideos)
        chipImages = view.findViewById(R.id.chipImages)
        chipAudio = view.findViewById(R.id.chipAudio)
        btnAlbumDropdown = view.findViewById(R.id.btnAlbumDropdown)
        tvSelectedAlbumName = view.findViewById(R.id.tvSelectedAlbumName)

        layoutTabsContainer.visibility = if (showCategoryTabs) View.VISIBLE else View.GONE
        chipAudio.visibility = if (showAudioTab) View.VISIBLE else View.GONE

        // النوع/الألبوم الحاليان ينجوان من إعادة الإنشاء (6.2)
        currentMediaType = savedInstanceState
            ?.getString(STATE_TYPE)?.let {
                try { MediaType.valueOf(it) } catch (e: Exception) { null }
            } ?: initialMediaType
        if (!showAudioTab && currentMediaType == MediaType.AUDIO) {
            currentMediaType = initialMediaType
        }
        selectedAlbum =
            savedInstanceState?.getString(STATE_ALBUM) ?: "All"
        updateLayoutManagerForType(currentMediaType)

        adapter = MediaAdapter { selectedItem ->
            onMediaSelectedListener?.invoke(selectedItem.uri)
            dismiss()
        }
        rvMediaGrid.adapter = adapter

        btnGrantPermission.setOnClickListener {
            requestStoragePermissions()
        }

        btnSystemPickerFallback.setOnClickListener {
            dismiss()
            onBrowseSystemFoldersRequested?.invoke()
        }

        when (currentMediaType) {
            MediaType.VIDEO -> chipVideos.isChecked = true
            MediaType.IMAGE -> chipImages.isChecked = true
            MediaType.AUDIO -> chipAudio.isChecked = true
        }

        btnAlbumDropdown.setOnClickListener {
            showAlbumPopupMenu(it)
        }

        if (showCategoryTabs) {
            chipGroupFilter.setOnCheckedStateChangeListener { _, checkedIds ->
                // نقر الشريحة الحالية لا يلغيها ولا يقفز للفيديو (6.2)
                val kind = MediaPickerLogic.kindForChecked(
                    R.id.chipVideos in checkedIds,
                    R.id.chipImages in checkedIds,
                    R.id.chipAudio in checkedIds
                ) ?: return@setOnCheckedStateChangeListener
                val type = when (kind) {
                    MediaPickerLogic.Kind.VIDEO -> MediaType.VIDEO
                    MediaPickerLogic.Kind.IMAGE -> MediaType.IMAGE
                    MediaPickerLogic.Kind.AUDIO -> MediaType.AUDIO
                }
                if (type == currentMediaType) {
                    return@setOnCheckedStateChangeListener
                }
                currentMediaType = type

                updateLayoutManagerForType(currentMediaType)

                selectedAlbum = "All"
                tvSelectedAlbumName.text = getDefaultAlbumTitle(currentMediaType)
                checkPermissionsAndLoadMedia()
            }
        }

        tvSelectedAlbumName.text = if (selectedAlbum == "All") {
            getDefaultAlbumTitle(currentMediaType)
        } else selectedAlbum
        checkPermissionsAndLoadMedia()
    }

    private fun updateLayoutManagerForType(type: MediaType) {
        rvMediaGrid.layoutManager = if (type == MediaType.AUDIO) {
            GridLayoutManager(requireContext(), 1)
        } else {
            GridLayoutManager(requireContext(), 3)
        }
    }

    override fun onDestroyView() {
        loadJob?.cancel()
        loadJob = null
        if (::rvMediaGrid.isInitialized) {
            rvMediaGrid.adapter = null
        }
        adapter = null
        super.onDestroyView()
    }

    override fun onStart() {
        super.onStart()
        val dialog = dialog as? BottomSheetDialog
        dialog?.behavior?.state = BottomSheetBehavior.STATE_EXPANDED
        dialog?.behavior?.skipCollapsed = true
    }

    private fun checkPermissionsAndLoadMedia() {
        if (hasRequiredPermissions()) {
            btnGrantPermission.visibility = View.GONE
            loadMedia(currentMediaType)
        } else {
            requestStoragePermissions()
        }
    }

    private fun kindOf(type: MediaType) = when (type) {
        MediaType.VIDEO -> MediaPickerLogic.Kind.VIDEO
        MediaType.IMAGE -> MediaPickerLogic.Kind.IMAGE
        MediaType.AUDIO -> MediaPickerLogic.Kind.AUDIO
    }

    private fun hasRequiredPermissions(): Boolean {
        val context = context ?: return false
        val candidates = MediaPickerLogic.permissionsToRequest(
            Build.VERSION.SDK_INT,
            MediaPickerLogic.visibleKinds(
                showCategoryTabs, showAudioTab, kindOf(initialMediaType)
            ) + kindOf(currentMediaType)
        )
        val granted = candidates.filter {
            ContextCompat.checkSelfPermission(context, it) ==
                PackageManager.PERMISSION_GRANTED
        }.toSet()
        return MediaPickerLogic.hasPermissionFor(
            Build.VERSION.SDK_INT, kindOf(currentMediaType), granted
        )
    }

    private fun requestStoragePermissions() {
        // للأنواع الظاهرة فقط (5.6): الرئيسية بلا تبويب صوت
        // فلا يُطلب إذن الصوت أصلاً
        val permissions = MediaPickerLogic.permissionsToRequest(
            Build.VERSION.SDK_INT,
            MediaPickerLogic.visibleKinds(
                showCategoryTabs, showAudioTab, kindOf(initialMediaType)
            )
        )
        permissionLauncher.launch(permissions.toTypedArray())
    }

    private fun getDefaultAlbumTitle(type: MediaType): String {
        return when (type) {
            MediaType.VIDEO -> "كل الفيديوهات"
            MediaType.IMAGE -> "كل الصور"
            MediaType.AUDIO -> "كل الصوتيات"
        }
    }

    private fun showAlbumPopupMenu(anchorView: View) {
        val popup = PopupMenu(requireContext(), anchorView)
        popup.menu.add(0, 0, 0, getDefaultAlbumTitle(currentMediaType))

        val bucketNames = sortedBucketNames
        bucketNames.forEachIndexed { index, bucketName ->
            val count = albumBuckets[bucketName]?.size ?: 0
            popup.menu.add(1, index + 1, index + 1, "$bucketName ($count)")
        }

        popup.setOnMenuItemClickListener { menuItem ->
            val chosen = if (menuItem.itemId == 0) "All"
                else bucketNames.getOrNull(menuItem.itemId - 1)
            // الألبوم الحالي نفسه: بلا إعادة رسم الشبكة
            // وتصفير تمريرها (6.8)
            if (chosen != null && MediaPickerLogic
                    .albumChanged(selectedAlbum, chosen)
            ) {
                selectedAlbum = chosen
                tvSelectedAlbumName.text = if (chosen == "All") {
                    getDefaultAlbumTitle(currentMediaType)
                } else chosen
                filterDisplayedItemsByAlbum(chosen)
            }
            true
        }
        popup.show()
    }

    private fun filterDisplayedItemsByAlbum(album: String) {
        displayedItems = if (album == "All") allFetchedItems
            else albumBuckets[album] ?: emptyList()
        adapter?.notifyDataSetChanged()

        if (displayedItems.isEmpty()) {
            layoutEmptyContainer.visibility = View.VISIBLE
            tvEmptyState.text = "لا توجد ملفات وسائط."
        } else {
            layoutEmptyContainer.visibility = View.GONE
        }
    }

    private fun loadMedia(type: MediaType) {
        loadJob?.cancel()
        val generation = ++loadGeneration
        pbLoading.visibility = View.VISIBLE
        layoutEmptyContainer.visibility = View.GONE
        allFetchedItems.clear()
        displayedItems = allFetchedItems
        albumBuckets.clear()
        sortedBucketNames = emptyList()
        adapter?.notifyDataSetChanged()

        loadJob = viewLifecycleOwner.lifecycleScope
            .launch(Dispatchers.IO) {
            val items = queryMediaStoreMedia(type) {
                generation != loadGeneration
            }
            withContext(Dispatchers.Main) {
                // نتيجة استعلام تجاوزه تبديل تبويب أحدث تُهمل
                if (generation != loadGeneration) return@withContext
                pbLoading.visibility = View.GONE
                allFetchedItems.addAll(items)

                for (item in items) {
                    val bucket = item.bucketName
                    val bucketList = albumBuckets.getOrPut(bucket) { mutableListOf() }
                    bucketList.add(item)
                }
                sortedBucketNames = albumBuckets.keys.sorted()
                // ألبوم مستعاد اختفى (حُذفت ملفاته) يعود للكل
                // بدل قائمة فارغة بعنوان ألبوم غير موجود (6.2)
                val restored = MediaPickerLogic.restoredAlbum(
                    selectedAlbum, albumBuckets.keys
                )
                if (restored != selectedAlbum) {
                    selectedAlbum = restored
                    tvSelectedAlbumName.text =
                        getDefaultAlbumTitle(currentMediaType)
                }
                filterDisplayedItemsByAlbum(selectedAlbum)
            }
        }
    }

    private fun queryMediaStoreMedia(
        type: MediaType, isStale: () -> Boolean = { false }
    ): List<MediaModel> {
        val context = context ?: return emptyList()
        val result = mutableListOf<MediaModel>()
        val contentResolver = context.contentResolver

        val (contentUri, projection) = when (type) {
            MediaType.VIDEO -> Pair(
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                arrayOf(
                    MediaStore.Video.Media._ID,
                    MediaStore.Video.Media.DISPLAY_NAME,
                    MediaStore.Video.Media.DURATION,
                    MediaStore.Video.Media.DATE_ADDED,
                    MediaStore.Video.Media.BUCKET_DISPLAY_NAME
                )
            )
            MediaType.IMAGE -> Pair(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                arrayOf(
                    MediaStore.Images.Media._ID,
                    MediaStore.Images.Media.DISPLAY_NAME,
                    MediaStore.Images.Media.DATE_ADDED,
                    MediaStore.Images.Media.BUCKET_DISPLAY_NAME
                )
            )
            MediaType.AUDIO -> Pair(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                arrayOf(
                    MediaStore.Audio.Media._ID,
                    MediaStore.Audio.Media.DISPLAY_NAME,
                    MediaStore.Audio.Media.DURATION,
                    MediaStore.Audio.Media.DATE_ADDED,
                    MediaStore.Audio.Media.ALBUM,
                    MediaStore.Audio.Media.ARTIST
                )
            )
        }

        try {
            contentResolver.query(contentUri, projection, null, null, "${MediaStore.MediaColumns.DATE_ADDED} DESC")?.use { cursor ->
                val idColumn = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
                val nameColumn = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
                val dateColumn = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_ADDED)
                val durationColumn = if (type != MediaType.IMAGE) cursor.getColumnIndex(MediaStore.MediaColumns.DURATION) else -1
                val bucketColumn = if (type != MediaType.AUDIO) cursor.getColumnIndex(MediaStore.Video.Media.BUCKET_DISPLAY_NAME) else cursor.getColumnIndex(MediaStore.Audio.Media.ALBUM)
                val artistColumn = if (type == MediaType.AUDIO) cursor.getColumnIndex(MediaStore.Audio.Media.ARTIST) else -1

                var rows = 0
                while (cursor.moveToNext()) {
                    // استعلام تجاوزه تبديل أحدث يتوقف فعلاً
                    // لا يكمل مسح المكتبة كلها (6.8)
                    if (++rows % 256 == 0 && isStale()) {
                        return result
                    }
                    val id = cursor.getLong(idColumn)
                    val name = cursor.getString(nameColumn) ?: "Media"
                    val dateAdded = cursor.getLong(dateColumn)
                    val duration = if (durationColumn != -1 && !cursor.isNull(durationColumn)) cursor.getLong(durationColumn) else 0L
                    val bucketName = if (bucketColumn != -1 && !cursor.isNull(bucketColumn)) cursor.getString(bucketColumn) ?: "كل الصوتيات" else "All"
                    val artistName = if (artistColumn != -1 && !cursor.isNull(artistColumn)) cursor.getString(artistColumn) ?: "فنان غير معروف" else "فنان غير معروف"
                    val uri = ContentUris.withAppendedId(contentUri, id)

                    result.add(
                        MediaModel(
                            id = id,
                            uri = uri,
                            displayName = name,
                            durationMs = duration,
                            type = type,
                            dateAdded = dateAdded,
                            bucketName = bucketName,
                            artist = artistName
                        )
                    )
                }
            }
        } catch (e: Exception) {
            android.util.Log.e("MediaPicker", "Error querying MediaStore for $type", e)
        }

        if (result.isEmpty() && !isStale()) {
            scanPublicFolderFallback(type, result, isStale)
        }

        return result
    }

    /**
     * فحص مجلدات عامة عند فراغ MediaStore فقط، بسقف صريح
     * (6.2): كان يستخرج مدة كل ملف بمسترجع وسائط بلا حد
     * فيعلق مؤشر التحميل دقائق في مجلد تنزيلات مزدحم.
     * تُجمع الأسماء أولاً (رخيص)، الأحدث أولاً، وتُستخرج
     * مدة أول 300 فقط؛ الباقي متاح بمنتقي النظام.
     */
    private fun scanPublicFolderFallback(
        type: MediaType, result: MutableList<MediaModel>,
        isStale: () -> Boolean = { false }
    ) {
        try {
            val targetDirs = listOf(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC),
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DCIM),
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES),
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES)
            )
            val candidates = mutableListOf<Pair<File, String>>()
            for (dir in targetDirs) {
                if (dir.exists() && dir.isDirectory) {
                    scanDirFiles(dir, type, candidates, maxDepth = 2)
                }
                if (candidates.size >= MAX_FALLBACK_CANDIDATES) break
            }
            candidates.sortByDescending { it.first.lastModified() }
            for ((file, bucket) in candidates.take(MAX_FALLBACK_ITEMS)) {
                if (isStale()) return
                result.add(
                    MediaModel(
                        id = file.hashCode().toLong(),
                        uri = Uri.fromFile(file),
                        displayName = file.name,
                        durationMs = if (type == MediaType.IMAGE) 0L
                            else extractMediaDuration(file),
                        type = type,
                        dateAdded = file.lastModified() / 1000,
                        bucketName = bucket,
                        localFile = file
                    )
                )
            }
        } catch (e: Exception) {
            android.util.Log.e("MediaPicker", "Error in public folder fallback scan", e)
        }
    }

    private fun scanDirFiles(
        dir: File, type: MediaType,
        result: MutableList<Pair<File, String>>, maxDepth: Int
    ) {
        if (maxDepth <= 0 ||
            result.size >= MAX_FALLBACK_CANDIDATES
        ) return
        val files = try { dir.listFiles() } catch (e: Exception) { null } ?: return
        for (file in files) {
            if (result.size >= MAX_FALLBACK_CANDIDATES) return
            if (file.name.startsWith(".")) continue
            if (file.isDirectory) {
                scanDirFiles(file, type, result, maxDepth - 1)
            } else {
                val ext = file.extension.lowercase(Locale.getDefault())
                val matches = when (type) {
                    MediaType.VIDEO -> ext in VIDEO_EXTS
                    MediaType.IMAGE -> ext in IMAGE_EXTS
                    MediaType.AUDIO -> ext in AUDIO_EXTS
                }
                if (matches) result.add(file to dir.name)
            }
        }
    }

    private fun extractMediaDuration(file: File): Long {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            retriever.extractMetadata(
                MediaMetadataRetriever.METADATA_KEY_DURATION
            )?.toLongOrNull() ?: 0L
        } catch (e: Exception) {
            0L
        } finally {
            try { retriever.release() } catch (_: Exception) { }
        }
    }

    private inner class MediaAdapter(
        private val onItemClick: (MediaModel) -> Unit
    ) : RecyclerView.Adapter<MediaViewHolder>() {
        private val items: List<MediaModel> get() = displayedItems

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): MediaViewHolder {
            val view = LayoutInflater.from(parent.context).inflate(R.layout.item_media_picker_thumbnail, parent, false)
            return MediaViewHolder(view)
        }

        override fun onBindViewHolder(holder: MediaViewHolder, position: Int) {
            val item = items[position]
            holder.bind(item, onItemClick)
        }

        override fun getItemCount(): Int = items.size

        override fun onViewRecycled(holder: MediaViewHolder) {
            holder.cancelLoad()
            super.onViewRecycled(holder)
        }
    }

    private inner class MediaViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        val layoutGridContainer: View = itemView.findViewById(R.id.layoutGridContainer)
        val ivThumbnail: ImageView = itemView.findViewById(R.id.ivThumbnail)
        val tvDuration: TextView = itemView.findViewById(R.id.tvDuration)

        val layoutAudioContainer: View = itemView.findViewById(R.id.layoutAudioContainer)
        val ivAudioCover: com.google.android.material.imageview.ShapeableImageView = itemView.findViewById(R.id.ivAudioCover)
        val tvAudioTitle: TextView = itemView.findViewById(R.id.tvAudioTitle)
        val tvAudioSubTitle: TextView = itemView.findViewById(R.id.tvAudioSubTitle)
        val tvAudioDuration: TextView = itemView.findViewById(R.id.tvAudioDuration)

        private var loadJob: Job? = null

        fun cancelLoad() {
            loadJob?.cancel()
            loadJob = null
        }

        fun bind(item: MediaModel, onItemClick: (MediaModel) -> Unit) {
            // إلغاء تحميل الربط السابق (5.6): التمرير السريع
            // كان يكدّس مئات تحميلات مصغرات لعناصر غادرت الشاشة،
            // والوسم بالرابط لا الرقم فلا تصادم فيديو/صورة
            cancelLoad()
            val key = MediaPickerLogic.thumbKey(kindOf(item.type), item.uri.toString())
            itemView.tag = key

            if (item.type == MediaType.AUDIO) {
                layoutGridContainer.visibility = View.GONE
                layoutAudioContainer.visibility = View.VISIBLE

                tvAudioTitle.text = item.displayName
                val subText = if (item.artist.isNotBlank() && item.artist != "<unknown>") item.artist else item.bucketName
                tvAudioSubTitle.text = subText
                tvAudioDuration.text = formatDuration(item.durationMs)

                val cachedArt = thumbCache.get(key)
                if (cachedArt != null) {
                    ivAudioCover.setImageBitmap(cachedArt)
                    ivAudioCover.setPadding(0, 0, 0, 0)
                    ivAudioCover.clearColorFilter()
                } else {
                    // غلاف العنصر السابق لا يبقى على صف
                    // معاد استخدامه أثناء التحميل (6.8)
                    showAudioPlaceholder()
                    loadJob = viewLifecycleOwner.lifecycleScope
                        .launch(Dispatchers.IO) {
                    val albumArt = loadAudioAlbumArt(item)
                    if (albumArt != null) thumbCache.put(key, albumArt)
                    withContext(Dispatchers.Main) {
                        if (itemView.tag == key) {
                            if (albumArt != null) {
                                ivAudioCover.setImageBitmap(albumArt)
                                ivAudioCover.setPadding(0, 0, 0, 0)
                                ivAudioCover.clearColorFilter()
                            } else {
                                showAudioPlaceholder()
                            }
                        }
                    }
                    }
                }
            } else {
                layoutGridContainer.visibility = View.VISIBLE
                layoutAudioContainer.visibility = View.GONE

                ivThumbnail.setImageBitmap(null)

                if (item.type == MediaType.VIDEO) {
                    tvDuration.visibility = View.VISIBLE
                    tvDuration.text = formatDuration(item.durationMs)
                } else {
                    tvDuration.visibility = View.GONE
                }

                val cached = thumbCache.get(key)
                if (cached != null) {
                    ivThumbnail.setImageBitmap(cached)
                } else loadJob = viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
                    val bitmap = loadThumbnail(item)
                    if (bitmap != null) thumbCache.put(key, bitmap)
                    withContext(Dispatchers.Main) {
                        if (itemView.tag == key) {
                            if (bitmap != null) {
                                ivThumbnail.setImageBitmap(bitmap)
                            } else {
                                val placeholder = if (item.type == MediaType.VIDEO) R.drawable.ic_play_24 else R.drawable.ic_image_24
                                ivThumbnail.setImageResource(placeholder)
                            }
                        }
                    }
                }
            }

            itemView.setOnClickListener {
                onItemClick(item)
            }
        }

        private fun showAudioPlaceholder() {
            ivAudioCover.setImageResource(R.drawable.ic_audio_24)
            val density =
                itemView.context.resources.displayMetrics.density
            val pad = (10 * density).toInt()
            ivAudioCover.setPadding(pad, pad, pad, pad)
            ivAudioCover.setColorFilter(
                android.graphics.Color.WHITE
            )
        }

        private fun loadAudioAlbumArt(item: MediaModel): Bitmap? {
            val context = itemView.context ?: return null
            val retriever = MediaMetadataRetriever()
            return try {
                if (item.localFile != null) {
                    retriever.setDataSource(item.localFile.absolutePath)
                } else {
                    retriever.setDataSource(context, item.uri)
                }
                val artBytes = retriever.embeddedPicture
                if (artBytes != null) {
                    // غلاف مضمّن قد يكون بميغابايتات: يُفكّ
                    // مصغراً لحد العرض لا بحجمه الكامل (5.6)
                    val bounds = BitmapFactory.Options()
                        .apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeByteArray(
                        artBytes, 0, artBytes.size, bounds
                    )
                    var sample = 1
                    while (bounds.outWidth / (sample * 2) >= 300 &&
                        bounds.outHeight / (sample * 2) >= 300
                    ) sample *= 2
                    BitmapFactory.decodeByteArray(
                        artBytes, 0, artBytes.size,
                        BitmapFactory.Options().apply { inSampleSize = sample }
                    )
                } else null
            } catch (e: Exception) {
                null
            } finally {
                // تحرير حتى عند فشل القراءة (6.8): كان
                // يسرّب المسترجع الأصلي مع كل غلاف تالف
                try { retriever.release() } catch (_: Exception) { }
            }
        }

        private fun loadThumbnail(item: MediaModel): Bitmap? {
            val context = itemView.context ?: return null
            return try {
                if (item.localFile != null) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        context.contentResolver.loadThumbnail(item.uri, Size(300, 300), null)
                    } else {
                        val retriever = MediaMetadataRetriever()
                        try {
                            retriever.setDataSource(
                                item.localFile.absolutePath
                            )
                            retriever.frameAtTime
                        } finally {
                            try { retriever.release() }
                            catch (_: Exception) { }
                        }
                    }
                } else {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        context.contentResolver.loadThumbnail(item.uri, Size(300, 300), null)
                    } else {
                        @Suppress("DEPRECATION")
                        if (item.type == MediaType.VIDEO) {
                            val id = ContentUris.parseId(item.uri)
                            MediaStore.Video.Thumbnails.getThumbnail(context.contentResolver, id, MediaStore.Video.Thumbnails.MINI_KIND, null)
                        } else {
                            val id = ContentUris.parseId(item.uri)
                            MediaStore.Images.Thumbnails.getThumbnail(context.contentResolver, id, MediaStore.Images.Thumbnails.MINI_KIND, null)
                        }
                    }
                }
            } catch (e: Exception) {
                null
            }
        }

        private fun formatDuration(durationMs: Long): String =
            MediaPickerLogic.formatDuration(durationMs)
    }
}
