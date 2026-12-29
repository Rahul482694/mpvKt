package live.mehiz.mpvkt.ui.home

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import java.io.File
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import live.mehiz.mpvkt.ui.player.PlayerActivity
import org.json.JSONArray
import org.json.JSONObject

/** A network-stream link Rahul opened before, with where he left off. */
internal data class SavedLink(
  val url: String,
  val title: String?,
  val lastOpened: Long,
  val positionSeconds: Int,
  val durationSeconds: Int,
  val watched: Boolean,
  // how he chose to open it: through yt-dlp or as a direct link
  val ytdlp: Boolean = false,
)

/**
 * Saved network-stream links, kept in SharedPreferences as JSON. Playback
 * position itself also lives in the player's Room playback state, keyed by
 * the original page URL, so resume survives even if this list is cleared.
 */
internal object NetworkHistory {
  private const val PREFS = "network_history"
  private const val KEY = "links"
  private const val MAX = 50

  fun list(context: Context): List<SavedLink> {
    val raw = prefs(context).getString(KEY, null) ?: return emptyList()
    return try {
      val array = JSONArray(raw)
      (0 until array.length()).map { i ->
        val o = array.getJSONObject(i)
        SavedLink(
          url = o.getString("url"),
          title = o.optString("title").ifBlank { null },
          lastOpened = o.optLong("lastOpened"),
          positionSeconds = o.optInt("position"),
          durationSeconds = o.optInt("duration"),
          watched = o.optBoolean("watched"),
          ytdlp = o.optBoolean("ytdlp"),
        )
      }.sortedByDescending { it.lastOpened }
    } catch (_: Exception) {
      emptyList()
    }
  }

  fun get(context: Context, url: String): SavedLink? = list(context).firstOrNull { it.url == url }

  fun recordOpened(context: Context, url: String, title: String?, ytdlp: Boolean) {
    val existing = get(context, url)
    val entry = SavedLink(
      url = url,
      title = title ?: existing?.title,
      lastOpened = System.currentTimeMillis(),
      positionSeconds = existing?.positionSeconds ?: 0,
      durationSeconds = existing?.durationSeconds ?: 0,
      watched = existing?.watched ?: false,
      ytdlp = ytdlp,
    )
    save(context, (listOf(entry) + list(context).filter { it.url != url }).take(MAX))
  }

  fun updateProgress(context: Context, url: String, positionSeconds: Int, durationSeconds: Int) {
    val existing = get(context, url) ?: return
    val finished = durationSeconds > 0 && positionSeconds >= durationSeconds - 1
    val entry = existing.copy(
      positionSeconds = if (finished) 0 else positionSeconds,
      durationSeconds = if (durationSeconds > 0) durationSeconds else existing.durationSeconds,
      watched = finished || existing.watched,
    )
    save(context, list(context).map { if (it.url == url) entry else it })
  }

  fun remove(context: Context, url: String) {
    save(context, list(context).filter { it.url != url })
  }

  private fun save(context: Context, links: List<SavedLink>) {
    val array = JSONArray()
    links.forEach { link ->
      array.put(
        JSONObject()
          .put("url", link.url)
          .put("title", link.title ?: "")
          .put("lastOpened", link.lastOpened)
          .put("position", link.positionSeconds)
          .put("duration", link.durationSeconds)
          .put("watched", link.watched)
          .put("ytdlp", link.ytdlp),
      )
    }
    prefs(context).edit().putString(KEY, array.toString()).apply()
  }

  private fun prefs(context: Context) =
    context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}

/**
 * One caption or audio track handed to the player. [title] is the clean row
 * label shown in the sheet, e.g. "English (auto-generated)" or "Hindi" —
 * never a URL or stream parameters.
 */
internal data class CaptionTrack(
  val url: String,
  val title: String,
  val language: String,
)

internal data class ResolvedStream(
  val streamUrl: String,
  val title: String?,
  val headers: Map<String, String>,
  // Separate audio stream (yt-dlp bv+ba) handed to mpv as an audio track.
  val audioUrl: String? = null,
  // Caption tracks; added to the player without being switched on.
  val subtitles: List<CaptionTrack> = emptyList(),
  // Every audio language the source offers (original first, then dubs);
  // the first is the one that starts playing.
  val audioTracks: List<CaptionTrack> = emptyList(),
  // Actual height of the chosen video stream, when the extractor knows it.
  val height: Int? = null,
  // Heights the source offers, for the in-player quality sheet.
  val availableHeights: List<Int> = emptyList(),
)

private val DIRECT_EXTENSIONS = setOf(
  "mp4", "mkv", "webm", "avi", "mov", "m4v", "mpg", "mpeg", "ts", "m2ts",
  "flv", "wmv", "3gp", "ogv", "m3u8", "mpd", "mp3", "m4a", "flac", "opus",
)

/** Direct media links play as-is; page links (YouTube etc.) go to yt-dlp. */
internal fun isDirectMediaUrl(url: String): Boolean {
  val lower = url.lowercase()
  if (lower.startsWith("rtsp://") || lower.startsWith("rtmp://")) return true
  val path = lower.substringBefore('?').substringBefore('#')
  val extension = path.substringAfterLast('.', "")
  return extension in DIRECT_EXTENSIONS
}

// Sites whose links are web pages, not video files.
private val PAGE_HOSTS = listOf(
  "youtube.com", "youtu.be", "youtube-nocookie.com", "instagram.com", "x.com", "twitter.com",
  "facebook.com", "fb.watch", "tiktok.com", "vimeo.com", "dailymotion.com", "dai.ly",
  "reddit.com", "redd.it", "twitch.tv", "soundcloud.com", "streamable.com", "bilibili.com",
  "pinterest.com", "pin.it", "linkedin.com", "snapchat.com",
)

/** True for known video sites. Every other link goes straight to mpv, as in the original mpvKt. */
internal fun needsYtDlp(url: String): Boolean {
  val lower = url.lowercase()
  if (!lower.startsWith("http://") && !lower.startsWith("https://")) return false
  if (isDirectMediaUrl(url)) return false
  val host = lower.substringAfter("://").substringBefore('/').substringBefore('?')
    .substringAfterLast('@').substringBefore(':')
  return PAGE_HOSTS.any { host == it || host.endsWith(".$it") }
}

/** First http(s) link inside shared text such as "Look at this https://…". */
internal fun firstLink(text: String?): String? =
  text?.let { Regex("""https?://\S+""").find(it)?.value?.trimEnd('.', ',', ')', ']', '"', '\'') }

/** True when the clipboard text is a single http(s) link worth pre-filling. */
internal fun clipboardLink(text: String?): String? {
  val trimmed = text?.trim() ?: return null
  if (trimmed.isEmpty() || trimmed.any { it.isWhitespace() }) return null
  return if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) trimmed else null
}

private var ytdlpInitialised = false

internal const val YTDLP_PREFS = "ytdlp"
private const val YTDLP_LAST_UPDATE = "last_update"
private const val YTDLP_LAST_ATTEMPT = "last_update_attempt"
internal const val YTDLP_MAX_HEIGHT = "max_height"
internal const val YTDLP_CHANNEL = "channel"
internal const val YTDLP_AUTO_UPDATE = "auto_update_weekly"
internal const val BACKGROUND_CACHE = "background_cache"
internal const val BACKGROUND_CACHE_MB = "background_cache_mb"

internal fun backgroundCacheEnabled(context: Context): Boolean =
  context.getSharedPreferences(YTDLP_PREFS, Context.MODE_PRIVATE)
    .getBoolean(BACKGROUND_CACHE, true)

internal fun backgroundCacheMb(context: Context): Int =
  context.getSharedPreferences(YTDLP_PREFS, Context.MODE_PRIVATE)
    .getInt(BACKGROUND_CACHE_MB, 512)
private const val YTDLP_UPDATE_INTERVAL_MS = 7L * 24 * 60 * 60 * 1000
private const val YTDLP_RETRY_UPDATE_MS = 6L * 60 * 60 * 1000

// Updating replaces yt-dlp's files, so it must never overlap a resolve.
private val ytdlpMutex = Mutex()

internal fun cookiesFile(context: Context) = File(context.noBackupFilesDir, "ytdlp-cookies.txt")

internal fun maxHeight(context: Context): Int =
  context.getSharedPreferences(YTDLP_PREFS, Context.MODE_PRIVATE).getInt(YTDLP_MAX_HEIGHT, 1080)

internal fun setMaxHeight(context: Context, height: Int) {
  context.getSharedPreferences(YTDLP_PREFS, Context.MODE_PRIVATE)
    .edit().putInt(YTDLP_MAX_HEIGHT, height).apply()
}

private const val NATIVE_TIMEOUT_MS = 25_000L
private const val YTDLP_TIMEOUT_MS = 90_000L

/** [details] is the full text for a bug report; [message] is the short one. */
internal class ResolveException(message: String, val details: String) : Exception(message)

private class ResolveTimeoutException : Exception("Timed out. Check your connection and retry.")

// Short, clean user-facing error: drop WARNING lines (old version,
// ffmpeg-location, SABR notices) and keep only the ERROR line.
internal fun cleanYtDlpError(raw: String?): String {
  val lines = raw.orEmpty().lines().map { it.trim() }.filter { it.isNotEmpty() }
  val error = lines.lastOrNull { it.startsWith("ERROR") }
    ?: lines.lastOrNull { !it.startsWith("WARNING") }
    ?: return "yt-dlp could not resolve this link."
  val cleaned = error.removePrefix("ERROR:").trim()
    .substringBefore(" Use --list-formats")
    .substringBefore(" Use -F")
  val short = if (cleaned.length > 180) cleaned.take(177) + "..." else cleaned
  val needsLogin = listOf("log in", "login", "cookies", "sign in", "private", "age")
    .any { Regex("\\b$it\\b", RegexOption.IGNORE_CASE).containsMatchIn(cleaned) }
  return if (needsLogin) "$short\nIf this needs an account, add a cookies file in Settings > yt-dlp." else short
}

private fun ensureYtDlp(context: Context) {
  synchronized(NetworkHistory) {
    if (!ytdlpInitialised) {
      try {
        YoutubeDL.getInstance().init(context.applicationContext)
      } catch (t: Throwable) {
        throw IllegalStateException("yt-dlp failed to start: ${t.message ?: t.javaClass.simpleName}", t)
      }
      ytdlpInitialised = true
    }
  }
}

// Weekly update in the background. Only a successful update counts; a failed
// one is tried again after a few hours.
private suspend fun updateIfStale(context: Context) {
  val prefs = context.getSharedPreferences(YTDLP_PREFS, Context.MODE_PRIVATE)
  if (!prefs.getBoolean(YTDLP_AUTO_UPDATE, true)) return
  ytdlpMutex.withLock {
    val now = System.currentTimeMillis()
    if (now - prefs.getLong(YTDLP_LAST_UPDATE, 0L) <= YTDLP_UPDATE_INTERVAL_MS) return@withLock
    if (now - prefs.getLong(YTDLP_LAST_ATTEMPT, 0L) <= YTDLP_RETRY_UPDATE_MS) return@withLock
    prefs.edit().putLong(YTDLP_LAST_ATTEMPT, now).apply()
    updateNow(context)
  }
}

/** Callers must hold [ytdlpMutex]. */
private fun updateNow(context: Context): YoutubeDL.UpdateStatus? {
  val status = YoutubeDL.getInstance()
    .updateYoutubeDL(context.applicationContext, ytDlpChannel(context))
  context.getSharedPreferences(YTDLP_PREFS, Context.MODE_PRIVATE)
    .edit().putLong(YTDLP_LAST_UPDATE, System.currentTimeMillis()).apply()
  Log.i("mpvKt", "yt-dlp update: $status")
  return status
}

private fun scheduleYtDlpUpdate(context: Context) {
  val app = context.applicationContext
  CoroutineScope(Dispatchers.IO).launch {
    try {
      ensureYtDlp(app)
      updateIfStale(app)
    } catch (t: Throwable) {
      Log.w("mpvKt", "yt-dlp background update failed, keeping existing version", t)
    }
  }
}

// Re-opening a recent link is instant while its stream address is still valid.
private const val RESOLVE_CACHE_KEY = "resolve_cache_v3"
private const val RESOLVE_CACHE_TTL_MS = 4L * 60 * 60 * 1000

private fun cacheKey(height: Int, url: String) = "$height|$url"

/** Signed addresses (YouTube) carry their own expiry time in seconds. */
private fun expiryOf(streamUrl: String, now: Long): Long {
  val signed = Regex("""[?&/]expire[=/](\d{10})""").find(streamUrl)?.groupValues?.get(1)?.toLongOrNull()
  val limit = now + RESOLVE_CACHE_TTL_MS
  return if (signed == null) limit else minOf(limit, signed * 1000 - 60_000)
}

private fun readCache(context: Context): JSONObject = try {
  val raw = context.getSharedPreferences(YTDLP_PREFS, Context.MODE_PRIVATE)
    .getString(RESOLVE_CACHE_KEY, null)
  if (raw == null) JSONObject() else JSONObject(raw)
} catch (_: Exception) {
  JSONObject()
}

private fun writeCache(context: Context, all: JSONObject) {
  context.getSharedPreferences(YTDLP_PREFS, Context.MODE_PRIVATE)
    .edit().putString(RESOLVE_CACHE_KEY, all.toString()).apply()
}

private fun cachedStream(context: Context, url: String, height: Int): ResolvedStream? = try {
  val entry = readCache(context).optJSONObject(cacheKey(height, url))
  if (entry == null || System.currentTimeMillis() >= entry.optLong("expires")) {
    null
  } else {
    val headers = entry.optJSONObject("headers")?.let { h ->
      h.keys().asSequence().associateWith { h.optString(it) }
    } ?: emptyMap()
    val subs = entry.optJSONArray("subs")?.let { a ->
      (0 until a.length()).mapNotNull { i ->
        // current form is an object; a bare string is a pre-1.1.10 entry
        a.optJSONObject(i)?.let { o ->
          o.optString("url").takeIf { it.isNotBlank() }?.let {
            CaptionTrack(it, o.optString("title"), o.optString("lang"))
          }
        } ?: a.optString(i).takeIf { it.isNotBlank() }?.let { CaptionTrack(it, "", "") }
      }
    }
    val audios = entry.optJSONArray("audios")?.let { a ->
      (0 until a.length()).mapNotNull { i ->
        a.optJSONObject(i)?.let { o ->
          o.optString("url").takeIf { it.isNotBlank() }?.let {
            CaptionTrack(it, o.optString("title"), o.optString("lang"))
          }
        }
      }
    }
    ResolvedStream(
      entry.getString("stream"),
      entry.optString("title").ifBlank { null },
      headers,
      entry.optString("audio").ifBlank { null },
      subs ?: emptyList(),
      audios ?: emptyList(),
      entry.optInt("height").takeIf { it > 0 },
      entry.optJSONArray("heights")?.let { a -> (0 until a.length()).map { a.getInt(it) } }
        ?: emptyList(),
    )
  }
} catch (_: Exception) {
  null
}

private fun cacheStream(context: Context, url: String, height: Int, resolved: ResolvedStream) {
  try {
    val all = readCache(context)
    val now = System.currentTimeMillis()
    all.keys().asSequence().toList().forEach { key ->
      if (now >= (all.optJSONObject(key)?.optLong("expires") ?: 0L)) all.remove(key)
    }
    all.put(
      cacheKey(height, url),
      JSONObject()
        .put("expires", expiryOf(resolved.streamUrl, now))
        .put("stream", resolved.streamUrl)
        .put("title", resolved.title ?: "")
        .put("audio", resolved.audioUrl ?: "")
      .put(
        "audios",
        JSONArray().apply {
          resolved.audioTracks.forEach { track ->
            put(
              JSONObject()
                .put("url", track.url)
                .put("title", track.title)
                .put("lang", track.language),
            )
          }
        },
      )
        .put(
        "subs",
        JSONArray().apply {
          resolved.subtitles.forEach { track ->
            put(
              JSONObject()
                .put("url", track.url)
                .put("title", track.title)
                .put("lang", track.language),
            )
          }
        },
      )
        .put("headers", JSONObject(resolved.headers))
        .put("height", resolved.height ?: 0)
        .put("heights", JSONArray(resolved.availableHeights)),
    )
    writeCache(context, all)
  } catch (_: Exception) {
    // Cache is best-effort only.
  }
}

/** Forget a link's stream address, e.g. after it failed to play. */
internal fun forgetStream(context: Context, url: String) {
  val all = readCache(context)
  all.keys().asSequence().toList()
    .filter { it.substringAfter('|') == url }
    .forEach { all.remove(it) }
  writeCache(context, all)
}

internal fun clearStreamCache(context: Context) = writeCache(context, JSONObject())

/** Warm up on app start: unpack Python once and update yt-dlp if it is old. */
internal fun prewarmYtDlp(context: Context) = scheduleYtDlpUpdate(context)

internal fun ytDlpChannel(context: Context): YoutubeDL.UpdateChannel {
  val name = context.getSharedPreferences(YTDLP_PREFS, Context.MODE_PRIVATE)
    .getString(YTDLP_CHANNEL, "NIGHTLY")
  return if (name == "STABLE") YoutubeDL.UpdateChannel.STABLE
  else YoutubeDL.UpdateChannel.NIGHTLY
}

/** Current yt-dlp version via --version (local, fast). Null if unknown. */
internal fun ytDlpVersion(context: Context): String? = try {
  ensureYtDlp(context)
  val request = YoutubeDLRequest(listOf<String>()).addOption("--version")
  YoutubeDL.getInstance().execute(request, "mpvkt-version-${UUID.randomUUID()}") { _, _, _ -> }
    .out.trim().lines().lastOrNull()?.trim()?.takeIf { it.isNotBlank() }
} catch (t: Throwable) {
  Log.w("mpvKt", "yt-dlp version check failed", t)
  null
}

/** Manual full update from Settings; returns result text for the user. */
internal suspend fun ytDlpUpdateNow(context: Context): String {
  ensureYtDlp(context)
  val channel = ytDlpChannel(context)
  val channelName = if (channel == YoutubeDL.UpdateChannel.STABLE) "stable" else "nightly"
  val status = ytdlpMutex.withLock { updateNow(context) }
  clearStreamCache(context)
  val version = ytDlpVersion(context)
  return when (status) {
    YoutubeDL.UpdateStatus.DONE ->
      "Updated to ${version ?: "latest"} (${channelName})"
    YoutubeDL.UpdateStatus.ALREADY_UP_TO_DATE ->
      "Already latest${version?.let { ": $it" } ?: ""} (${channelName})"
    else -> "Update finished${version?.let { ": $it" } ?: ""} (${channelName})"
  }
}

/**
 * Resolves page links with a time limit per attempt and a killable process:
 * [cancel] (user tap) or a timeout destroys the yt-dlp process.
 */
internal class YtDlpResolver {
  @Volatile private var processId: String? = null

  fun cancel() {
    processId?.let(::destroy)
  }

  private fun destroy(id: String) {
    try {
      YoutubeDL.getInstance().destroyProcessById(id)
    } catch (t: Throwable) {
      Log.w("mpvKt", "yt-dlp destroyProcessById failed", t)
    }
  }

  suspend fun resolve(
    context: Context,
    url: String,
    maxHeightOverride: Int? = null,
    onStatus: (String) -> Unit = {},
  ): ResolvedStream {
    val height = maxHeightOverride ?: maxHeight(context)
    cachedStream(context, url, height)?.let { return it }

    var nativeError: Throwable? = null
    if (YouTubeExtractor.handles(url)) {
      onStatus("Loading from YouTube…")
      val result = resolveNative(url, height)
      result.getOrNull()?.let {
        cacheStream(context, url, height, it)
        return it
      }
      nativeError = result.exceptionOrNull()
      Log.w("mpvKt", "YouTube extractor failed, trying yt-dlp", nativeError)
    }

    onStatus("Starting yt-dlp…")
    withContext(Dispatchers.IO) { ensureYtDlp(context) }
    var failure = ytdlpAttempt(context, url, height, onStatus)
    failure.getOrNull()?.let { return it }

    // An old extractor is the usual cause, so update once and try again.
    val prefs = context.getSharedPreferences(YTDLP_PREFS, Context.MODE_PRIVATE)
    if (System.currentTimeMillis() - prefs.getLong(YTDLP_LAST_UPDATE, 0L) > 24L * 60 * 60 * 1000) {
      onStatus("Updating yt-dlp, then retrying…")
      val updated = ytdlpMutex.withLock {
        withContext(Dispatchers.IO) { runCatching { updateNow(context) } }
      }
      if (updated.getOrNull() == YoutubeDL.UpdateStatus.DONE) {
        failure = ytdlpAttempt(context, url, height, onStatus)
        failure.getOrNull()?.let { return it }
      }
    }
    val error = failure.exceptionOrNull()
    val message = if (error is ResolveTimeoutException) error.message!! else cleanYtDlpError(error?.message)
    val details = listOfNotNull(
      "Link: $url",
      nativeError?.let { "YouTube extractor: ${it.javaClass.simpleName}: ${it.message}" },
      "yt-dlp: ${error?.message}",
    ).joinToString("\n")
    throw ResolveException(message, details)
  }

  private suspend fun resolveNative(url: String, maxHeight: Int): Result<ResolvedStream> {
    // Its own scope, so that cancel and the timeout do not wait for a slow socket.
    val job = CoroutineScope(Dispatchers.IO).async { runCatching { YouTubeExtractor.resolve(url, maxHeight) } }
    return withTimeoutOrNull(NATIVE_TIMEOUT_MS) { job.await() } ?: Result.failure(ResolveTimeoutException())
  }

  private suspend fun ytdlpAttempt(
    context: Context,
    url: String,
    height: Int,
    onStatus: (String) -> Unit,
  ): Result<ResolvedStream> {
    if (ytdlpMutex.isLocked) onStatus("Waiting for the yt-dlp update…")
    val result = ytdlpMutex.withLock {
      onStatus("Resolving with yt-dlp…")
      runAttempt(context, url, height)
    }
    result.getOrNull()?.let { cacheStream(context, url, height, it) }
    result.exceptionOrNull()?.let { Log.w("mpvKt", "yt-dlp failed for $url", it) }
    return result
  }

  private suspend fun runAttempt(
    context: Context,
    url: String,
    height: Int,
  ): Result<ResolvedStream> = coroutineScope {
    val id = "mpvkt-${UUID.randomUUID()}"
    processId = id
    // runCatching inside: a killed process must not crash the parent scope.
    val job = async(Dispatchers.IO) { runCatching { execute(context, url, id, height) } }
    try {
      withTimeoutOrNull(YTDLP_TIMEOUT_MS) { job.await() }
        ?: Result.failure(ResolveTimeoutException())
    } finally {
      // Timed out or cancelled. Repeat in case the process had not started yet.
      withContext(NonCancellable) {
        while (!job.isCompleted) {
          destroy(id)
          delay(200)
        }
      }
      if (processId == id) processId = null
    }
  }

  private fun execute(context: Context, url: String, id: String, height: Int): ResolvedStream {
    val request = YoutubeDLRequest(url)
      .addOption("--no-playlist")
      .addOption("--playlist-items", "1:5")
      .addOption("--no-warnings")
      .addOption("--socket-timeout", "15")
      .addOption("--retries", "2")
      .addOption("-f", "bv+ba/b/bv")
      // "res" is the shorter side, so vertical videos are handled too.
      // H.264 is preferred because older phones decode it in hardware.
      .addOption("-S", "res:$height,vcodec:h264")
      .addOption("--dump-single-json")
      // the library disables the cache unless given one; without it YouTube's
      // player script is solved again on every single video
      .addOption("--cache-dir", File(context.cacheDir, "yt-dlp").absolutePath)
    cookiesFile(context).takeIf { it.exists() }?.let { request.addOption("--cookies", it.absolutePath) }
    val response = YoutubeDL.getInstance().execute(request, id) { _, _, _ -> }
    return parseResolved(response.out)
  }

  private fun parseResolved(json: String): ResolvedStream {
    var info = JSONObject(json.trim().lines().last { it.trim().startsWith("{") })
    // Posts with several videos (X, Instagram) come back as a list: play the first video.
    info.optJSONArray("entries")?.let { entries ->
      info = (0 until entries.length()).mapNotNull { entries.optJSONObject(it) }
        .firstOrNull { it.has("formats") || it.has("url") || it.has("requested_formats") }
        ?: throw IllegalStateException("No video found in this post")
    }
    fun formats(key: String): List<JSONObject> {
      val array = info.optJSONArray(key) ?: return emptyList()
      return (0 until array.length()).map { array.getJSONObject(it) }
        .filter { it.optString("url").isNotBlank() }
    }
    fun has(obj: JSONObject, codec: String) =
      !obj.isNull(codec) && obj.optString(codec).let { it.isNotBlank() && it != "none" }

    val requested = formats("requested_formats")
    val video = requested.firstOrNull { has(it, "vcodec") } ?: requested.firstOrNull()
    val audio = requested.firstOrNull { it !== video && has(it, "acodec") }
    val chosen = video
      ?: info.takeIf { it.optString("url").isNotBlank() }
      ?: formats("formats").lastOrNull()
      ?: throw IllegalStateException("yt-dlp returned no stream URL")

    val headers = LinkedHashMap<String, String>()
    (chosen.optJSONObject("http_headers") ?: info.optJSONObject("http_headers"))?.let { h ->
      h.keys().forEach { headers[it] = h.optString(it) }
    }
    cookieHeader(chosen.optString("cookies").ifBlank { info.optString("cookies") })
      ?.let { headers["Cookie"] = it }

    fun streamHeight(obj: JSONObject): Int? {
      val w = obj.optInt("width")
      val h = obj.optInt("height")
      return when {
        w > 0 && h > 0 -> minOf(w, h)
        h > 0 -> h
        else -> null
      }
    }
    val heights = formats("formats")
      .filter { has(it, "vcodec") }
      .mapNotNull(::streamHeight)
      .distinct()
      .sorted()
    return ResolvedStream(
      chosen.optString("url"),
      info.optString("title").takeIf { it.isNotBlank() },
      headers,
      audio?.optString("url"),
      captionTracks(info),
      audioTracks(info, audio),
      streamHeight(chosen),
      heights,
    )
  }

  /** yt-dlp's "a=1; Domain=.x.com; Path=/; b=2" reduced to "a=1; b=2". */
  private fun cookieHeader(raw: String): String? {
    val attributes = setOf("domain", "path", "expires", "max-age", "secure", "httponly", "samesite", "version")
    return raw.split(';')
      .map { it.trim() }
      .filter { it.contains('=') && it.substringBefore('=').lowercase() !in attributes }
      .joinToString("; ")
      .ifBlank { null }
  }

  /**
   * Every audio track yt-dlp found, exactly like YouTube's own menu:
   * original, officially dubbed, auto-dubbed (AI) and descriptive — none
   * filtered out. Best bitrate per language and kind (an official Hindi dub
   * and an auto-dubbed Hindi track are separate rows), original first.
   * Clean labels only: "English (original)", "Hindi", "Hindi (auto-dubbed)".
   * yt-dlp has no structured auto-dub flag; it shows in format_note, which
   * carries YouTube's track display name (e.g. "Hindi (auto-dubbed)").
   */
  private fun audioTracks(info: JSONObject, chosen: JSONObject?): List<CaptionTrack> {
    val formats = info.optJSONArray("formats") ?: return emptyList()
    val audioOnly = (0 until formats.length()).mapNotNull { formats.optJSONObject(it) }
      .filter {
        it.optString("url").isNotBlank() &&
          it.optString("acodec").let { codec -> codec.isNotBlank() && codec != "none" } &&
          it.optString("vcodec").let { codec -> codec.isBlank() || codec == "none" }
      }
    if (audioOnly.size <= 1) return emptyList()
    fun languageOf(format: JSONObject) =
      format.optString("language").substringBefore('-').lowercase()
    fun isOriginal(format: JSONObject) =
      format.optString("format_note").contains("original", ignoreCase = true)
    fun kindOf(format: JSONObject): String {
      val note = format.optString("format_note").lowercase()
      return when {
        "original" in note -> "original"
        "descriptive" in note -> "descriptive"
        "auto-dubbed" in note || "auto dubbed" in note || "dubbed-auto" in note ->
          "auto-dubbed"
        else -> "dubbed"
      }
    }
    val byLanguage = audioOnly
      .filter { languageOf(it).isNotEmpty() }
      .groupBy { languageOf(it) to kindOf(it) }
      .values
      .map { group -> group.maxByOrNull { it.optDouble("abr") }!! }
    if (byLanguage.size <= 1) return emptyList()
    val tracks = byLanguage.map { format ->
      val language = languageOf(format)
      val name = Locale.forLanguageTag(language).getDisplayLanguage(Locale.ENGLISH)
        .ifEmpty { language }
      val suffix = when (kindOf(format)) {
        "original" -> " (original)"
        "descriptive" -> " (descriptive)"
        "auto-dubbed" -> " (auto-dubbed)"
        else -> ""
      }
      CaptionTrack(format.optString("url"), name + suffix, language) to isOriginal(format)
    }
    // Original first (it is what starts playing), then the rest by name.
    return tracks.sortedWith(
      compareByDescending<Pair<CaptionTrack, Boolean>> { it.second }
        .thenBy { it.first.title },
    ).map { it.first }
  }

  /**
   * Caption tracks in English, Hindi or the phone's language: uploader-made
   * first, then YouTube's auto-generated track, then its auto-translations.
   * Row labels stay clean ("English", "Hindi (auto-translated)") — the name
   * yt-dlp reports, never the caption URL.
   */
  private fun captionTracks(info: JSONObject): List<CaptionTrack> {
    val wanted = listOf(Locale.getDefault().language, "en", "hi").distinct()
    val result = mutableListOf<CaptionTrack>()

    fun pick(source: JSONObject?, language: String, suffix: String): CaptionTrack? {
      if (source == null) return null
      val key = source.keys().asSequence()
        .firstOrNull { it == language || it.startsWith("$language-") } ?: return null
      val tracks = source.optJSONArray(key) ?: return null
      val track = (0 until tracks.length()).mapNotNull { tracks.optJSONObject(it) }
        .firstOrNull { it.optString("ext") in setOf("vtt", "srt", "ass") } ?: return null
      val url = track.optString("url").takeIf { it.isNotBlank() } ?: return null
      val base = track.optString("name").substringBefore(" (").trim()
        .ifBlank { Locale.forLanguageTag(language).getDisplayLanguage(Locale.ENGLISH) }
        .ifBlank { language }
      return CaptionTrack(url, base + suffix, language)
    }

    val manual = info.optJSONObject("subtitles")
    wanted.forEach { language -> pick(manual, language, "")?.let(result::add) }

    // yt-dlp lists YouTube's speech-recognition track under "<lang>-orig" and
    // its auto-translations under each target language in automatic_captions.
    val automatic = info.optJSONObject("automatic_captions")
    if (automatic != null) {
      val originalKey = automatic.keys().asSequence().firstOrNull { it.endsWith("-orig") }
      val originalLanguage = originalKey?.removeSuffix("-orig")
      if (originalLanguage != null && result.none { it.language == originalLanguage }) {
        pick(automatic, originalKey, " (auto-generated)")?.let {
          result.add(it.copy(language = originalLanguage))
        }
      }
      wanted.forEach { language ->
        if (language != originalLanguage && result.none { it.language == language }) {
          pick(automatic, language, " (auto-translated)")?.let(result::add)
        }
      }
    }
    return result.distinctBy { it.url }
  }
}

/** The intent that plays [resolved] while remembering the page link it came from. */
internal fun playerIntent(
  context: Context,
  originalUrl: String,
  resolved: ResolvedStream,
  resumeSeconds: Int,
  preferredAudioLanguage: String? = null,
  preferredAudioTitle: String? = null,
): Intent {
  val intent = Intent(Intent.ACTION_VIEW, Uri.parse(resolved.streamUrl))
  intent.setClass(context, PlayerActivity::class.java)
  intent.putExtra(HomeScreen.EXTRA_ORIGINAL_URL, originalUrl)
  resolved.title?.let { intent.putExtra("title", it) }
  resolved.audioUrl?.let { intent.putExtra(HomeScreen.EXTRA_AUDIO_URL, it) }
  if (resolved.audioTracks.isNotEmpty()) {
    intent.putExtra(
      HomeScreen.EXTRA_AUDIO_URLS,
      resolved.audioTracks.map { it.url }.toTypedArray(),
    )
    intent.putExtra(
      HomeScreen.EXTRA_AUDIO_TITLES,
      resolved.audioTracks.map { it.title }.toTypedArray(),
    )
    intent.putExtra(
      HomeScreen.EXTRA_AUDIO_LANGS,
      resolved.audioTracks.map { it.language }.toTypedArray(),
    )
    preferredAudioLanguage?.takeIf { it.isNotBlank() }?.let {
      intent.putExtra(HomeScreen.EXTRA_PREFERRED_AUDIO_LANG, it)
    }
    // Title too, so a quality switch restores the exact track (official dub
    // vs auto-dubbed in the same language), not just the language.
    preferredAudioTitle?.takeIf { it.isNotBlank() }?.let {
      intent.putExtra(HomeScreen.EXTRA_PREFERRED_AUDIO_TITLE, it)
    }
  }
  if (resolved.subtitles.isNotEmpty()) {
    intent.putExtra(
      HomeScreen.EXTRA_CAPTION_URLS,
      resolved.subtitles.map { it.url }.toTypedArray(),
    )
    intent.putExtra(
      HomeScreen.EXTRA_CAPTION_TITLES,
      resolved.subtitles.map { it.title }.toTypedArray(),
    )
    intent.putExtra(
      HomeScreen.EXTRA_CAPTION_LANGS,
      resolved.subtitles.map { it.language }.toTypedArray(),
    )
  }
  resolved.height?.let { intent.putExtra(HomeScreen.EXTRA_QUALITY_HEIGHT, it) }
  if (resolved.availableHeights.isNotEmpty()) {
    intent.putExtra(
      HomeScreen.EXTRA_AVAILABLE_HEIGHTS,
      resolved.availableHeights.toIntArray(),
    )
  }
  if (resumeSeconds > 0) intent.putExtra("position", resumeSeconds * 1000)
  if (resolved.headers.isNotEmpty()) {
    // Flat [name, value, name, value, ...] array.
    intent.putExtra("headers", resolved.headers.flatMap { listOf(it.key, it.value) }.toTypedArray())
  }
  return intent
}
