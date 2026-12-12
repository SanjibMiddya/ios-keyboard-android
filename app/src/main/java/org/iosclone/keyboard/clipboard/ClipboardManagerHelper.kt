package org.iosclone.keyboard.clipboard

import android.Manifest
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.util.Log
import androidx.core.content.ContextCompat
import java.util.concurrent.Executors
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import androidx.core.content.FileProvider
import androidx.core.view.inputmethod.EditorInfoCompat
import androidx.core.view.inputmethod.InputConnectionCompat
import androidx.core.view.inputmethod.InputContentInfoCompat
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest

class ClipboardManagerHelper(private val context: Context) {

    private val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    private val db = ClipboardDatabase(context)

    var onNewClipAvailable: ((String) -> Unit)? = null
    var onNewImageClipAvailable: ((ClipboardEntry) -> Unit)? = null

    /** When false, copies are not saved to the history (quick paste still works). */
    var historyEnabled: () -> Boolean = { true }
    /** When true and Photos permission is granted, recent screenshots/photos appear in clipboard. */
    var screenshotsEnabled: () -> Boolean = { true }

    @Volatile private var ignoreNextClipChange = false
    private var lastProcessedSignature: String? = null
    @Volatile private var lastProcessedMediaSig: String? = null
    private var mediaObserverRegistered = false
    private val mediaExecutor = Executors.newSingleThreadExecutor()

    private val clipListener = ClipboardManager.OnPrimaryClipChangedListener {
        if (ignoreNextClipChange) {
            ignoreNextClipChange = false
            return@OnPrimaryClipChangedListener
        }
        checkCurrentClip()
    }

    private val mediaHandler = Handler(Looper.getMainLooper())
    private val processedMediaSigs = LinkedHashSet<String>()

    private val mediaObserver = object : ContentObserver(mediaHandler) {
        override fun onChange(selfChange: Boolean) {
            scheduleMediaScan()
        }
        override fun onChange(selfChange: Boolean, uri: Uri?) {
            scheduleMediaScan()
        }
    }

    private fun scheduleMediaScan() {
        checkRecentMediaImages(notifyQuickPaste = true)
        // HyperOS/Android 13+ often fires onChange while IS_PENDING=1; retry once write completes.
        mediaHandler.postDelayed({ checkRecentMediaImages(notifyQuickPaste = true) }, 1200L)
    }

    fun hasMediaImagesPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val full = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_MEDIA_IMAGES) == PackageManager.PERMISSION_GRANTED
            val partial = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                ContextCompat.checkSelfPermission(context, "android.permission.READ_MEDIA_VISUAL_USER_SELECTED") == PackageManager.PERMISSION_GRANTED
            } else false
            full || partial
        } else {
            ContextCompat.checkSelfPermission(context, Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
        }
    }

    private fun ensureMediaObserver() {
        if (mediaObserverRegistered || !screenshotsEnabled() || !hasMediaImagesPermission()) return
        try {
            context.contentResolver.registerContentObserver(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                true,
                mediaObserver
            )
            mediaObserverRegistered = true
        } catch (e: Exception) {
            Log.w(TAG, "Could not register MediaStore observer", e)
        }
    }

    fun startListening() {
        clipboard?.addPrimaryClipChangedListener(clipListener)
        checkCurrentClip()
        ensureMediaObserver()
        checkRecentMediaImages()
    }

    fun stopListening() {
        clipboard?.removePrimaryClipChangedListener(clipListener)
        if (mediaObserverRegistered) {
            try {
                context.contentResolver.unregisterContentObserver(mediaObserver)
            } catch (_: Exception) {}
            mediaObserverRegistered = false
        }
    }

    /** Re-reads the system clipboard and checks for recent screenshots/photos when the IME gains focus. */
    fun refreshFromSystem() {
        checkCurrentClip()
        ensureMediaObserver()
        checkRecentMediaImages()
    }

    fun refreshRecentMediaAsync(onDone: (() -> Unit)? = null) {
        ensureMediaObserver()
        checkRecentMediaImages(notifyQuickPaste = false, onDone = onDone)
    }

    private fun checkRecentMediaImages(notifyQuickPaste: Boolean = true, onDone: (() -> Unit)? = null) {
        if (!screenshotsEnabled() || !hasMediaImagesPermission()) {
            onDone?.invoke()
            return
        }
        mediaExecutor.execute {
            try {
                val hasPendingCol = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
                val projection = if (hasPendingCol) {
                    arrayOf(
                        MediaStore.Images.Media._ID,
                        MediaStore.Images.Media.DATE_ADDED,
                        MediaStore.Images.Media.DATE_MODIFIED,
                        MediaStore.Images.Media.MIME_TYPE,
                        MediaStore.Images.Media.IS_PENDING
                    )
                } else {
                    arrayOf(
                        MediaStore.Images.Media._ID,
                        MediaStore.Images.Media.DATE_ADDED,
                        MediaStore.Images.Media.DATE_MODIFIED,
                        MediaStore.Images.Media.MIME_TYPE
                    )
                }
                val sortOrder = "${MediaStore.Images.Media.DATE_MODIFIED} DESC"
                val now = System.currentTimeMillis()
                // Import up to 5 recent screenshots/photos from the last 30 minutes into clipboard history;
                // offer the newest one (< 2 min old) as quick-paste chip.
                val historyWindowMs = 30 * 60_000L
                val candidates = ArrayList<Triple<Uri, String, Pair<Long, String>>>()

                context.contentResolver.query(
                    MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                    projection,
                    null,
                    null,
                    sortOrder
                )?.use { cursor ->
                    var checked = 0
                    while (cursor.moveToNext() && checked < 8) {
                        checked++
                        if (hasPendingCol && cursor.getInt(4) != 0) continue
                        val id = cursor.getLong(0)
                        val addedSec = cursor.getLong(1)
                        val modSec = cursor.getLong(2)
                        val tsMs = maxOf(addedSec, modSec) * 1000L
                        val age = now - tsMs
                        if (age > historyWindowMs || age < -60_000L) continue

                        val mediaSig = "M:$id:$modSec"
                        synchronized(processedMediaSigs) {
                            if (mediaSig in processedMediaSigs) continue
                        }
                        val mime = cursor.getString(3)?.takeIf { it.startsWith("image/") } ?: "image/png"
                        val contentUri = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id)
                        candidates.add(Triple(contentUri, mime, tsMs to mediaSig))
                        if (candidates.size >= 5) break
                    }
                }

                // Process oldest first so the newest image lands at the very top of clipboard history
                for ((idx, item) in candidates.reversed().withIndex()) {
                    val (contentUri, mime, meta) = item
                    val (tsMs, mediaSig) = meta
                    val isNewest = (idx == candidates.size - 1)
                    val isFresh = notifyQuickPaste && isNewest && ((now - tsMs) in -15_000L..OFFER_FOR_MS)
                    val savedFile = cacheImageFromUri(contentUri, mime) ?: continue
                    synchronized(processedMediaSigs) {
                        processedMediaSigs.add(mediaSig)
                        if (processedMediaSigs.size > 100) {
                            processedMediaSigs.iterator().let { it.next(); it.remove() }
                        }
                    }
                    val id = if (historyEnabled()) db.addImageClip(savedFile.absolutePath, mime) else -1L
                    val entry = ClipboardEntry(
                        id = id,
                        text = "Image",
                        timestamp = tsMs,
                        isPinned = false,
                        imagePath = savedFile.absolutePath,
                        mimeType = mime
                    )
                    if (isFresh) onNewImageClipAvailable?.invoke(entry)
                }
            } catch (e: Exception) {
                Log.w(TAG, "Failed scanning recent screenshots/photos", e)
            } finally {
                onDone?.invoke()
            }
        }
    }

    fun getRecentClips(): List<ClipboardEntry> {
        return db.getAllClips()
    }

    fun pinClip(id: Long, isPinned: Boolean) {
        db.setPinned(id, isPinned)
    }

    fun deleteClip(id: Long) {
        db.deleteClip(id)
    }

    fun clearHistory() {
        db.clearAll()
    }

    fun copyToClipboard(text: String, htmlText: String? = null) {
        val clip = if (!htmlText.isNullOrBlank()) {
            ClipData.newHtmlText("Copied Text", text, htmlText)
        } else {
            ClipData.newPlainText("Copied Text", text)
        }
        clipboard?.setPrimaryClip(clip)
    }

    fun copyToClipboardSilently(text: String, htmlText: String? = null) {
        ignoreNextClipChange = true
        try {
            copyToClipboard(text, htmlText)
        } catch (e: Exception) {
            ignoreNextClipChange = false
            Log.e(TAG, "Failed silent clipboard copy", e)
        }
    }

    fun copyImageToClipboard(entry: ClipboardEntry): Boolean {
        val path = entry.imagePath ?: return false
        val file = File(path)
        if (!file.exists()) return false
        return try {
            val authority = "${context.packageName}.fileprovider"
            val uri = FileProvider.getUriForFile(context, authority, file)
            val clip = ClipData.newUri(context.contentResolver, "Copied Image", uri)
            ignoreNextClipChange = true
            clipboard?.setPrimaryClip(clip)
            true
        } catch (e: Exception) {
            ignoreNextClipChange = false
            Log.e(TAG, "Failed to copy image to clipboard", e)
            false
        }
    }

    fun commitImageClip(
        entry: ClipboardEntry,
        inputConnection: InputConnection?,
        editorInfo: EditorInfo?
    ): Boolean {
        if (inputConnection == null || editorInfo == null) return false
        val path = entry.imagePath ?: return false
        val file = File(path)
        if (!file.exists()) return false

        val mime = entry.mimeType ?: guessMimeFromFile(file)
        val supported = EditorInfoCompat.getContentMimeTypes(editorInfo)
        val canCommitDirect = supported.any {
            it.equals(mime, ignoreCase = true) ||
                it.equals("image/*", ignoreCase = true) ||
                it.equals("*/*", ignoreCase = true)
        }

        return try {
            val authority = "${context.packageName}.fileprovider"
            val contentUri: Uri = FileProvider.getUriForFile(context, authority, file)
            if (canCommitDirect) {
                val description = ClipDescription("Clipboard Image", arrayOf(mime))
                val inputContentInfo = InputContentInfoCompat(contentUri, description, null)
                val flags = InputConnectionCompat.INPUT_CONTENT_GRANT_READ_URI_PERMISSION
                if (InputConnectionCompat.commitContent(inputConnection, editorInfo, inputContentInfo, flags, null)) {
                    return true
                }
            }
            // Fallback: put image URI into system clipboard and trigger native paste
            if (copyImageToClipboard(entry)) {
                inputConnection.performContextMenuAction(android.R.id.paste)
            } else {
                false
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to commit image clip", e)
            false
        }
    }

    private fun checkCurrentClip() {
        try {
            val clipData = clipboard?.primaryClip ?: return
            if (clipData.itemCount <= 0) return

            val description = clipboard.primaryClipDescription
            val copiedAt = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                description?.timestamp?.takeIf { it > 0 } else null
            // Support both wall-clock epoch millis (real Android) and elapsed/uptime millis (Robolectric/OEM quirks).
            val nowWall = System.currentTimeMillis()
            val nowElapsed = android.os.SystemClock.elapsedRealtime()
            val nowUptime = android.os.SystemClock.uptimeMillis()
            val isFresh = copiedAt == null ||
                (nowWall - copiedAt) in -5_000L..OFFER_FOR_MS ||
                (nowElapsed - copiedAt) in -5_000L..OFFER_FOR_MS ||
                (nowUptime - copiedAt) in -5_000L..OFFER_FOR_MS

            val item = clipData.getItemAt(0)
            val uri = item?.uri
            val resolverMime = uri?.let { runCatching { context.contentResolver.getType(it) }.getOrNull() }
            if (uri != null && (
                    description?.hasMimeType("image/*") == true ||
                    resolverMime?.startsWith("image/") == true
                )
            ) {
                handleImageClip(uri, resolverMime, description, copiedAt, isFresh)
                return
            }

            if (description?.hasMimeType(ClipDescription.MIMETYPE_TEXT_PLAIN) == true ||
                description?.hasMimeType(ClipDescription.MIMETYPE_TEXT_HTML) == true ||
                item?.text != null
            ) {
                // Do NOT trim: preserve indentation and newlines for code/formatted snippets.
                val text = item?.text?.toString() ?: item?.coerceToText(context)?.toString() ?: return
                val htmlText = item?.htmlText
                if (text.isNotBlank() && text.length <= MAX_CLIP_CHARS) {
                    val sig = "T:${copiedAt ?: 0}:${text.length}:${text.hashCode()}"
                    if (sig == lastProcessedSignature) return
                    lastProcessedSignature = sig

                    if (historyEnabled()) db.addClip(text, htmlText)
                    if (isFresh) onNewClipAvailable?.invoke(text)
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error checking primary clip", e)
        }
    }

    private fun handleImageClip(
        uri: Uri,
        resolverMime: String?,
        description: ClipDescription?,
        copiedAt: Long?,
        isFresh: Boolean
    ) {
        val sig = "I:${copiedAt ?: 0}:$uri"
        if (sig == lastProcessedSignature) return

        val mime = resolverMime?.takeIf { it.startsWith("image/") }
            ?: (0 until (description?.mimeTypeCount ?: 0))
                .map { description!!.getMimeType(it) }
                .firstOrNull { it.startsWith("image/") }
            ?: "image/png"

        val savedFile = cacheImageFromUri(uri, mime) ?: return
        lastProcessedSignature = sig

        val id = if (historyEnabled()) db.addImageClip(savedFile.absolutePath, mime) else -1L
        val entry = ClipboardEntry(
            id = id,
            text = "Image",
            timestamp = System.currentTimeMillis(),
            isPinned = false,
            imagePath = savedFile.absolutePath,
            mimeType = mime
        )
        if (isFresh) onNewImageClipAvailable?.invoke(entry)
    }

    private fun cacheImageFromUri(uri: Uri, mime: String): File? {
        return try {
            val bytes = context.contentResolver.openInputStream(uri)?.use { input ->
                val buffer = ByteArrayOutputStream()
                val chunk = ByteArray(8192)
                var total = 0
                while (true) {
                    val read = input.read(chunk)
                    if (read <= 0) break
                    total += read
                    if (total > MAX_IMAGE_BYTES) return null
                    buffer.write(chunk, 0, read)
                }
                buffer.toByteArray()
            } ?: return null
            if (bytes.isEmpty()) return null

            val hash = MessageDigest.getInstance("SHA-256").digest(bytes)
                .take(8).joinToString("") { "%02x".format(it) }
            val ext = when {
                mime.contains("png", ignoreCase = true) -> "png"
                mime.contains("webp", ignoreCase = true) -> "webp"
                mime.contains("gif", ignoreCase = true) -> "gif"
                else -> "jpg"
            }
            val dir = File(context.filesDir, "clipboard_images")
            if (!dir.exists()) dir.mkdirs()
            val file = File(dir, "img_${hash}.$ext")
            if (!file.exists() || file.length() == 0L) {
                FileOutputStream(file).use { it.write(bytes) }
            }
            file
        } catch (e: Exception) {
            Log.e(TAG, "Failed to cache clipboard image", e)
            null
        }
    }

    private fun guessMimeFromFile(file: File): String = when (file.extension.lowercase()) {
        "png" -> "image/png"
        "webp" -> "image/webp"
        "gif" -> "image/gif"
        else -> "image/jpeg"
    }

    companion object {
        private const val TAG = "ClipboardManagerHelper"
        /** Longest copy kept in the history and offered for pasting. */
        const val MAX_CLIP_CHARS = 200_000
        /** Maximum clipboard image size cached locally (15 MB). */
        const val MAX_IMAGE_BYTES = 15 * 1024 * 1024
        /** How long after copying the bar offers to paste it. */
        const val OFFER_FOR_MS = 120_000L
    }
}
