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
 * A post page is a SvelteKit app that hydrates from a JS payload embedded in a
 * <script> tag. That payload carries the full post object — including the clean,
 * full-size CDN URLs — so we locate the object for *this* post (keyed by its
 * post hash) and read the media fields off it, falling back to the Open Graph /
 * JSON-LD tags if the payload shape ever changes.
 *
 * Two things make the naive "just read og:image" approach fail today:
 *   - sharechat.com 301-redirects mobile User-Agents to an `intent://` deep link
 *     that opens the native app, so the page never loads. [UA] must therefore
 *     stay a *desktop* browser string.
 *   - og:image now points at a pre-scaled preview (`?w=360`), not the original,
 *     so it is only good enough for a thumbnail.
 * ========================================================================== */

/** Desktop UA on purpose — a mobile UA gets redirected to an `intent://` app link. */
private const val UA =
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) " +
        "Chrome/126.0.0.0 Safari/537.36"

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

/** A fetched page plus the URL it actually came from (after redirects). */
private data class PageFetch(val body: String, val finalUrl: String)

/** Error categories — mapped to a localized message in the UI layer. */
enum class DlError { PRIVATE, NOT_FOUND, OFFLINE, TIMEOUT, GENERIC, NOT_A_LINK }

object ShareChat {
    private val BRANDING = Regex("/tools/[^/]*_sc\\.webp", RegexOption.IGNORE_CASE)

    /** Payload media fields, best (clean + full size) variant first. */
    private val VIDEO_KEYS = listOf("compressedVideoUrl", "attributedVideoUrl")
    private val IMAGE_KEYS =
        listOf("compressedImageUrl", "webpCompressedImageUrl", "attributedImageUrl")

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

    /**
     * Resolve a redirect `Location` into something worth fetching, or null if it
     * is a dead end. Mobile clients get an `intent://` URL that wraps the real
     * post path — unwrap it rather than giving up. App-store and app-scheme
     * targets can't be followed at all.
     */
    fun resolveRedirect(base: String, location: String): String? {
        val loc = location.trim()
        if (loc.startsWith("intent://", ignoreCase = true)) {
            val path = loc.removePrefix("intent://").substringBefore('#')
            return if (path.isNotBlank()) "https://$path" else null
        }
        if (loc.startsWith("market://", ignoreCase = true) ||
            loc.startsWith("sharechat://", ignoreCase = true)
        ) return null
        return runCatching { URL(URL(base), loc).toString() }.getOrNull()
    }

    // ---- embedded hydration payload ---------------------------------------

    /** Bounds of the <script> body containing [idx], so brace scanning sees only JS. */
    private fun scriptBounds(html: String, idx: Int): Pair<Int, Int>? {
        val open = html.lastIndexOf("<script", idx, ignoreCase = true)
        if (open < 0) return null
        val bodyStart = html.indexOf('>', open)
        if (bodyStart < 0 || bodyStart > idx) return null
        val end = html.indexOf("</script>", idx, ignoreCase = true)
        if (end < 0) return null
        return (bodyStart + 1) to end
    }

    /**
     * Innermost `{…}` in `s[from, to)` that contains [idx].
     * String-aware: post captions legitimately contain braces (`{[{173229}]}`),
     * so quoted spans are skipped. The innermost object closes first, so the
     * first `}` that pops a start position spanning [idx] is the one we want.
     */
    private fun enclosingObject(s: String, from: Int, to: Int, idx: Int): String? {
        val stack = ArrayDeque<Int>()
        var i = from
        while (i < to) {
            when (val c = s[i]) {
                '"', '\'' -> {
                    i++
                    while (i < to) {
                        if (s[i] == '\\') { i += 2; continue }
                        if (s[i] == c) break
                        i++
                    }
                }
                '{' -> stack.addLast(i)
                '}' -> {
                    val startIdx = stack.removeLastOrNull()
                    if (startIdx != null && startIdx <= idx && idx <= i) {
                        return s.substring(startIdx, i + 1)
                    }
                }
            }
            i++
        }
        return null
    }

    /** Read `key:"…"` out of a JS object literal (keys are unquoted in the payload). */
    private fun jsString(obj: String, key: String): String? {
        val re = Regex("[{,\\[]\\s*" + Regex.escape(key) + "\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"")
        return re.find(obj)?.groupValues?.get(1)
            ?.replace("\\/", "/")
            ?.replace("\\\"", "\"")
    }

    /** Media for [postId] straight from the hydration payload, or null. */
    private fun fromPayload(html: String, postId: String): Pair<String, MediaType>? {
        val anchor = html.indexOf("ph:\"$postId\"")
        if (anchor < 0) return null
        val (from, to) = scriptBounds(html, anchor) ?: return null
        val obj = enclosingObject(html, from, to, anchor) ?: return null
        for (k in VIDEO_KEYS) {
            jsString(obj, k)?.let { if (it.startsWith("http")) return it to MediaType.VIDEO }
        }
        for (k in IMAGE_KEYS) {
            jsString(obj, k)?.let { if (it.startsWith("http")) return it to MediaType.IMAGE }
        }
        return null
    }

    // ---- Open Graph / JSON-LD fallback ------------------------------------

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

    /** First og:image that isn't the branding watermark. */
    private fun bestImage(html: String): String? {
        val imgs = metaAll("og:image", html)
        return imgs.firstOrNull { !BRANDING.containsMatchIn(it) } ?: imgs.firstOrNull()
    }

    /** Poster/thumbnail for the post — small by design, it only feeds the preview. */
    fun poster(html: String): String? = bestImage(html)

    /** Drop the CDN's `w=<px>` cap so we get the original instead of a preview. */
    private fun fullSize(url: String): String =
        url.replace(Regex("([?&])w=\\d+(&|$)")) { m ->
            if (m.groupValues[2] == "&") m.groupValues[1] else ""
        }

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

    private fun fromOpenGraph(html: String): Pair<String, MediaType>? {
        for (prop in listOf("og:video:secure_url", "og:video:url", "og:video")) {
            meta(prop, html)?.let { return it to MediaType.VIDEO }
        }
        meta("og:audio", html)?.let { return it to MediaType.AUDIO }
        fromJsonLd(html)?.let {
            if (Regex("\\.(mp4|webm|mp3|m4a)").containsMatchIn(it)) {
                val t = if (it.contains(".mp3") || it.contains(".m4a")) MediaType.AUDIO else MediaType.VIDEO
                return fullSize(it) to t
            }
        }
        bestImage(html)?.let { return fullSize(it) to MediaType.IMAGE }
        return null
    }

    /**
     * Media URL + type for the post, or null if it exposes none publicly.
     * Prefers the hydration payload (clean, full size); falls back to the tags.
     */
    fun extract(html: String, postId: String? = null): Pair<String, MediaType>? =
        postId?.let { fromPayload(html, it) } ?: fromOpenGraph(html)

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
                    val page = httpGet(url)
                    // Post id comes from the *final* URL: share links redirect.
                    val postId = ShareChat.postId(page.finalUrl)
                    val (mediaUrl, type) = ShareChat.extract(page.body, postId)
                        ?: error("No media found in this post.")
                    val size = probeSize(mediaUrl)
                    // og:image is the poster frame for video and a preview for image posts.
                    val thumbUrl = ShareChat.poster(page.body) ?: mediaUrl
                    val thumb = downloadBitmap(thumbUrl)
                    DetectedMedia(mediaUrl, type, size, postId, thumb)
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

    /**
     * Fetch a post page, following redirects ourselves so we can (a) keep the
     * final URL — share links redirect, and the post id lives in the path — and
     * (b) unwrap the `intent://` app link ShareChat serves to some clients.
     */
    private fun httpGet(link: String, maxHops: Int = 6): PageFetch {
        var current = link
        repeat(maxHops) {
            val conn = (URL(current).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                setRequestProperty("User-Agent", UA)
                setRequestProperty("Accept", "text/html,application/xhtml+xml,*/*;q=0.8")
                setRequestProperty("Accept-Language", "en-US,en;q=0.9")
                connectTimeout = 20000
                readTimeout = 30000
                instanceFollowRedirects = false
            }
            if (conn.responseCode in 300..399) {
                val location = conn.getHeaderField("Location")
                conn.disconnect()
                val next = location?.let { ShareChat.resolveRedirect(current, it) }
                    ?: error("No media found in this post.")
                if (next == current) error("Redirect loop.")
                current = next
            } else {
                conn.inputStream.use {
                    return PageFetch(it.readBytes().toString(Charsets.UTF_8), current)
                }
            }
        }
        error("Too many redirects.")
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
                Environment.DIRECTORY_MOVIES + "/Sharechat Downloads", mimeFor(ext, "video/mp4"),
            )
            MediaType.AUDIO -> Triple(
                MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
                Environment.DIRECTORY_MUSIC + "/Sharechat Downloads", mimeFor(ext, "audio/mpeg"),
            )
            MediaType.IMAGE -> Triple(
                MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
                Environment.DIRECTORY_PICTURES + "/Sharechat Downloads", mimeFor(ext, "image/jpeg"),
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

    /** MediaStore needs a MIME that matches the bytes we actually wrote. */
    private fun mimeFor(ext: String, fallback: String): String = when (ext.lowercase()) {
        ".jpg", ".jpeg" -> "image/jpeg"
        ".png" -> "image/png"
        ".webp" -> "image/webp"
        ".gif" -> "image/gif"
        ".mp4" -> "video/mp4"
        ".webm" -> "video/webm"
        ".mp3" -> "audio/mpeg"
        ".m4a" -> "audio/mp4"
        else -> fallback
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
