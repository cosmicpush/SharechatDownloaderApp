package com.sharechat.downloader

import android.app.Application
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

/* ============================================================================
 * ShareChat media extraction + download.
 *
 * Ported from the validated Python tool: ShareChat renders Open Graph and
 * JSON-LD tags into every public post page. We fetch the page, pull the direct
 * CDN media URL (preferring og:video, skipping the generic branding image), and
 * stream it into the device Gallery via MediaStore.
 * ========================================================================== */

private const val UA =
    "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) " +
        "Chrome/120.0 Mobile Safari/537.36"

enum class MediaType { VIDEO, IMAGE, AUDIO }

data class DetectedMedia(
    val mediaUrl: String,
    val type: MediaType,
    val sizeBytes: Long,
    val postId: String,
    val thumbnail: ImageBitmap? = null,
)

data class SavedItem(
    val id: Long,
    val type: MediaType,
    val title: String,
    val meta: String,
    val uri: Uri,
    val thumbnail: ImageBitmap? = null,
    val dateAdded: Long = 0,
)

enum class Phase { EMPTY, DETECTING, DETECTED, DOWNLOADING, DONE, ERROR }

/** Error categories — mapped to a localized message in the UI layer. */
enum class DlError { PRIVATE, NOT_FOUND, OFFLINE, TIMEOUT, GENERIC, NOT_A_LINK }

/** Regexes mirror sharechat_dl.py exactly. */
object ShareChat {
    private val BRANDING = Regex("/tools/[^/]*_sc\\.webp", RegexOption.IGNORE_CASE)

    fun looksLikeLink(url: String): Boolean =
        url.contains("sharechat.com", ignoreCase = true) ||
            url.contains("sharechatapp", ignoreCase = true)

    /**
     * Clean up whatever the user pasted or shared into a single, valid URL.
     * Handles surrounding share text ("Check out … https://… via ShareChat"),
     * duplicated schemes ("https://https://…"), and stray whitespace.
     */
    fun normalize(raw: String): String {
        var s = raw.trim()
        // Collapse repeated leading schemes: https://https:// -> https://
        s = s.replace(Regex("^(https?://)+", RegexOption.IGNORE_CASE), "https://")
        // Pull the first sharechat URL out of any surrounding text.
        Regex("https?://\\S*sharechat\\S*", RegexOption.IGNORE_CASE).find(s)?.let {
            return it.value.replace(Regex("^(https?://)+", RegexOption.IGNORE_CASE), "https://")
        }
        return s
    }

    fun postId(url: String): String {
        val path = Uri.parse(url).path?.trim('/') ?: return "sharechat_media"
        val last = path.substringAfterLast('/')
        val cleaned = last.replace(Regex("[^A-Za-z0-9_-]"), "_")
        return cleaned.ifBlank { "sharechat_media" }
    }

    private fun metaAll(prop: String, html: String): List<String> {
        val out = LinkedHashSet<String>()
        val pats = listOf(
            Regex("<meta[^>]+(?:property|name)=[\"']$prop[\"'][^>]+content=[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE),
            Regex("<meta[^>]+content=[\"']([^\"']+)[\"'][^>]+(?:property|name)=[\"']$prop[\"']", RegexOption.IGNORE_CASE),
        )
        for (p in pats) for (m in p.findAll(html)) out.add(unescape(m.groupValues[1]))
        return out.toList()
    }

    private fun meta(prop: String, html: String): String? = metaAll(prop, html).firstOrNull()

    /** First og:image that isn't the branding watermark (see Python _best_image). */
    private fun bestImage(html: String): String? {
        val imgs = metaAll("og:image", html)
        return imgs.firstOrNull { !BRANDING.containsMatchIn(it) } ?: imgs.firstOrNull()
    }

    /** Poster/thumbnail image for the post (the video's poster frame, or the image itself). */
    fun poster(html: String): String? = bestImage(html)

    private fun fromJsonLd(html: String): String? {
        val block = Regex(
            "<script[^>]+type=[\"']application/ld\\+json[\"'][^>]*>(.*?)</script>",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
        )
        for (m in block.findAll(html)) {
            val body = m.groupValues[1]
            val url = Regex("\"contentUrl\"\\s*:\\s*\"([^\"]+)\"").find(body)?.groupValues?.get(1)
            if (url != null && url.startsWith("http")) return url
        }
        return null
    }

    /** Returns media URL + type, or null if the post exposes no public media. */
    fun extract(html: String): Pair<String, MediaType>? {
        for (prop in listOf("og:video:secure_url", "og:video:url", "og:video")) {
            meta(prop, html)?.let { return it to MediaType.VIDEO }
        }
        meta("og:audio", html)?.let { return it to MediaType.AUDIO }
        fromJsonLd(html)?.let {
            if (Regex("\\.(mp4|webm|mp3|m4a)").containsMatchIn(it)) {
                val t = if (it.contains(".mp3") || it.contains(".m4a")) MediaType.AUDIO else MediaType.VIDEO
                return it to t
            }
        }
        bestImage(html)?.let { return it to MediaType.IMAGE }
        return null
    }

    private fun unescape(s: String): String = s
        .replace("&amp;", "&").replace("&quot;", "\"").replace("&#39;", "'")
        .replace("&lt;", "<").replace("&gt;", ">")
}

fun humanSize(bytes: Long): String = when {
    bytes <= 0 -> "—"
    bytes >= 1_048_576 -> String.format(Locale.US, "%.1f MB", bytes / 1_048_576.0)
    else -> String.format(Locale.US, "%.0f KB", bytes / 1024.0)
}

class DownloadViewModel(app: Application) : AndroidViewModel(app) {

    var url by mutableStateOf("")
        private set
    var phase by mutableStateOf(Phase.EMPTY)
        private set
    var progress by mutableStateOf(0f)
        private set
    var detected by mutableStateOf<DetectedMedia?>(null)
        private set
    var error by mutableStateOf<DlError?>(null)
        private set
    var lastSaved by mutableStateOf<SavedItem?>(null)
        private set

    /** Backed by MediaStore, so it reflects every saved file and survives restarts. */
    val library = mutableStateListOf<SavedItem>()

    // ---- Persisted settings -----------------------------------------------
    private val prefs = app.getSharedPreferences("sharechat_settings", Context.MODE_PRIVATE)

    var autoPaste by mutableStateOf(prefs.getBoolean("auto_paste", true))
        private set

    /** Set true when auto-paste fires, so the UI can jump to the Home tab. */
    var jumpToHome by mutableStateOf(false)
        private set

    private var lastAutoPasted: String? = null

    fun updateAutoPaste(value: Boolean) {
        autoPaste = value
        prefs.edit().putBoolean("auto_paste", value).apply()
    }

    // ---- Language ---------------------------------------------------------
    var language by mutableStateOf(prefs.getString("lang", null) ?: defaultLang())
        private set

    private fun defaultLang(): String =
        if (java.util.Locale.getDefault().language == "hi") "hi" else "en"

    fun updateLanguage(code: String) {
        language = code
        prefs.edit().putString("lang", code).apply()
    }

    fun consumeJumpToHome() { jumpToHome = false }

    /**
     * Auto-paste: when enabled and the app is idle, detect a copied ShareChat
     * link on open/resume. Returns true if it kicked off a detection.
     */
    fun maybeAutoPaste(clipboardText: String?): Boolean {
        if (!autoPaste) return false
        if (url.isNotBlank() || phase != Phase.EMPTY) return false
        val text = clipboardText.orEmpty().trim()
        if (text.isBlank() || !ShareChat.looksLikeLink(text)) return false
        if (text == lastAutoPasted) return false   // don't re-paste the same link on every focus
        lastAutoPasted = text
        setUrlAndDetect(text)
        jumpToHome = true
        return true
    }

    init {
        refreshLibrary()
    }

    val isValidLink: Boolean get() = ShareChat.looksLikeLink(url)

    /** Re-read the "Sharechat Downloads" folders from MediaStore into [library]. */
    fun refreshLibrary() {
        viewModelScope.launch {
            val items = withContext(Dispatchers.IO) { queryAllSaved() }
            library.clear()
            library.addAll(items)
        }
    }

    private fun queryAllSaved(): List<SavedItem> {
        val resolver = getApplication<Application>().contentResolver
        val out = mutableListOf<SavedItem>()
        val collections = listOf(
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI to MediaType.VIDEO,
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI to MediaType.IMAGE,
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI to MediaType.AUDIO,
        )
        val projection = arrayOf(
            MediaStore.MediaColumns._ID,
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.DATE_ADDED,
        )
        val selection = "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?"
        val args = arrayOf("%Sharechat Downloads%")
        val sort = "${MediaStore.MediaColumns.DATE_ADDED} DESC"

        for ((collection, type) in collections) {
            runCatching {
                resolver.query(collection, projection, selection, args, sort)?.use { cur ->
                    val idc = cur.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
                    val namec = cur.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
                    val sizec = cur.getColumnIndexOrThrow(MediaStore.MediaColumns.SIZE)
                    val datec = cur.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_ADDED)
                    while (cur.moveToNext()) {
                        val id = cur.getLong(idc)
                        val uri = ContentUris.withAppendedId(collection, id)
                        val name = cur.getString(namec) ?: "media"
                        val size = cur.getLong(sizec)
                        val date = cur.getLong(datec)
                        val thumb = runCatching {
                            resolver.loadThumbnail(uri, Size(512, 512), null).asImageBitmap()
                        }.getOrNull()
                        out.add(
                            SavedItem(
                                id = id,
                                type = type,
                                title = name.substringBeforeLast('.'),
                                meta = humanSize(size),
                                uri = uri,
                                thumbnail = thumb,
                                dateAdded = date,
                            ),
                        )
                    }
                }
            }
        }
        return out.sortedByDescending { it.dateAdded }
    }

    fun onUrlChange(value: String) {
        url = value
        if (value.isBlank()) reset()
        else if (phase == Phase.ERROR || phase == Phase.DETECTED || phase == Phase.DONE) {
            phase = Phase.EMPTY
            detected = null
        }
    }

    fun setUrlAndDetect(value: String) {
        url = ShareChat.normalize(value)
        detect()
    }

    fun reset() {
        phase = Phase.EMPTY
        progress = 0f
        detected = null
        error = null
    }

    /** Fetch the post page and surface the media it contains ("Ready to download"). */
    fun detect() {
        if (!isValidLink) {
            error = DlError.NOT_A_LINK
            phase = Phase.ERROR
            return
        }
        error = null
        phase = Phase.DETECTING
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val html = httpGet(url)
                    val (mediaUrl, type) = ShareChat.extract(html)
                        ?: error("No media found in this post.")
                    val size = probeSize(mediaUrl)
                    // Real poster thumbnail: the image itself, or the video's poster frame.
                    val thumbUrl = if (type == MediaType.IMAGE) mediaUrl else ShareChat.poster(html)
                    val thumb = thumbUrl?.let { downloadBitmap(it) }
                    DetectedMedia(mediaUrl, type, size, ShareChat.postId(url), thumb)
                }
            }
            result.onSuccess {
                detected = it
                phase = Phase.DETECTED
            }.onFailure {
                error = friendlyError(it)
                phase = Phase.ERROR
            }
        }
    }

    /** Stream the detected media into the Gallery via MediaStore, with progress. */
    fun download() {
        val media = detected ?: return
        phase = Phase.DOWNLOADING
        progress = 0f
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { saveToGallery(media) { p -> progress = p } }
            }
            result.onSuccess { saved ->
                progress = 1f
                lastSaved = saved
                refreshLibrary()   // re-read from MediaStore so the list matches disk
                phase = Phase.DONE
            }.onFailure {
                error = friendlyError(it)
                phase = Phase.ERROR
            }
        }
    }

    // ---- networking --------------------------------------------------------

    private fun httpGet(link: String): String {
        val conn = (URL(link).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            setRequestProperty("User-Agent", UA)
            connectTimeout = 20000
            readTimeout = 30000
            instanceFollowRedirects = true
        }
        conn.inputStream.use { return it.readBytes().toString(Charsets.UTF_8) }
    }

    private fun downloadBitmap(imgUrl: String): ImageBitmap? = runCatching {
        val conn = (URL(imgUrl).openConnection() as HttpURLConnection).apply {
            setRequestProperty("User-Agent", UA)
            connectTimeout = 15000
            readTimeout = 20000
            instanceFollowRedirects = true
        }
        conn.inputStream.use { BitmapFactory.decodeStream(it) }?.asImageBitmap()
    }.getOrNull()

    private fun probeSize(mediaUrl: String): Long = runCatching {
        val conn = (URL(mediaUrl).openConnection() as HttpURLConnection).apply {
            requestMethod = "HEAD"
            setRequestProperty("User-Agent", UA)
            connectTimeout = 15000
            readTimeout = 15000
        }
        conn.connect()
        val len = conn.contentLengthLong
        conn.disconnect()
        len
    }.getOrDefault(-1L)

    private fun saveToGallery(media: DetectedMedia, onProgress: (Float) -> Unit): SavedItem {
        val conn = (URL(media.mediaUrl).openConnection() as HttpURLConnection).apply {
            setRequestProperty("User-Agent", UA)
            connectTimeout = 20000
            readTimeout = 60000
            instanceFollowRedirects = true
        }
        conn.connect()
        val total = if (conn.contentLengthLong > 0) conn.contentLengthLong else media.sizeBytes

        val ext = extensionFor(media)
        val fileName = "${media.postId}$ext"
        val resolver = getApplication<Application>().contentResolver

        val (collection, relPath, mime) = when (media.type) {
            MediaType.VIDEO -> Triple(
                MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
                Environment.DIRECTORY_MOVIES + "/Sharechat Downloads", "video/mp4",
            )
            MediaType.AUDIO -> Triple(
                MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
                Environment.DIRECTORY_MUSIC + "/Sharechat Downloads", "audio/mpeg",
            )
            MediaType.IMAGE -> Triple(
                MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
                Environment.DIRECTORY_PICTURES + "/Sharechat Downloads", "image/jpeg",
            )
        }

        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, relPath)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val itemUri = resolver.insert(collection, values)
            ?: error("Couldn't create a Gallery entry.")

        var written = 0L
        resolver.openOutputStream(itemUri).use { out ->
            requireNotNull(out) { "Couldn't open the output file." }
            BufferedInputStream(conn.inputStream).use { input ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    written += n
                    if (total > 0) onProgress((written.toFloat() / total).coerceIn(0f, 1f))
                }
            }
        }
        conn.disconnect()

        values.clear()
        values.put(MediaStore.MediaColumns.IS_PENDING, 0)
        resolver.update(itemUri, values, null, null)

        val meta = humanSize(if (written > 0) written else total)
        return SavedItem(
            id = System.currentTimeMillis(),
            type = media.type,
            title = titleFor(media.postId),
            meta = meta,
            uri = itemUri,
            thumbnail = media.thumbnail,
        )
    }

    private fun extensionFor(media: DetectedMedia): String {
        val pathExt = Uri.parse(media.mediaUrl).path?.substringAfterLast('.', "")?.lowercase()
        if (!pathExt.isNullOrBlank() && pathExt.length in 2..4) return ".$pathExt"
        return when (media.type) {
            MediaType.VIDEO -> ".mp4"; MediaType.AUDIO -> ".mp3"; MediaType.IMAGE -> ".jpg"
        }
    }

    private fun titleFor(postId: String): String =
        "ShareChat post " + postId.take(8)

    private fun friendlyError(t: Throwable): DlError = when {
        t.message?.contains("No media", ignoreCase = true) == true -> DlError.PRIVATE
        t is java.io.FileNotFoundException || t.message?.contains("404") == true -> DlError.NOT_FOUND
        t is java.net.UnknownHostException -> DlError.OFFLINE
        t is java.net.SocketTimeoutException -> DlError.TIMEOUT
        else -> DlError.GENERIC
    }
}
