package live.mehiz.mpvkt.ui.home

import android.content.Context
import android.util.Log
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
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
        )
      }.sortedByDescending { it.lastOpened }
    } catch (_: Exception) {
      emptyList()
    }
  }

  fun get(context: Context, url: String): SavedLink? = list(context).firstOrNull { it.url == url }

  fun recordOpened(context: Context, url: String, title: String?) {
    val existing = get(context, url)
    val entry = SavedLink(
      url = url,
      title = title ?: existing?.title,
      lastOpened = System.currentTimeMillis(),
      positionSeconds = existing?.positionSeconds ?: 0,
      durationSeconds = existing?.durationSeconds ?: 0,
      watched = existing?.watched ?: false,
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
          .put("watched", link.watched),
      )
    }
    prefs(context).edit().putString(KEY, array.toString()).apply()
  }

  private fun prefs(context: Context) =
    context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}

internal data class ResolvedStream(
  val streamUrl: String,
  val title: String?,
  val headers: Map<String, String>,
  // Separate audio stream (yt-dlp bv+ba) handed to mpv as an audio track.
  val audioUrl: String? = null,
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

/** True when the clipboard text is a single http(s) link worth pre-filling. */
internal fun clipboardLink(text: String?): String? {
  val trimmed = text?.trim() ?: return null
  if (trimmed.isEmpty() || trimmed.any { it.isWhitespace() }) return null
  return if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) trimmed else null
}

private var ytdlpInitialised = false

internal const val YTDLP_PREFS = "ytdlp"
private const val YTDLP_LAST_UPDATE = "last_update"
internal const val YTDLP_CHANNEL = "channel"
internal const val YTDLP_AUTO_UPDATE = "auto_update_weekly"
private const val YTDLP_UPDATE_INTERVAL_MS = 7L * 24 * 60 * 60 * 1000

// Fast path first: yt-dlp's own maintained default client set (in
// Dec 2026 that is tv_samsung/visionos logged-out). Hardcoding
// android,ios broke: those clients now need PO tokens / hit SABR and
// burned the whole budget retrying. player_skip=webpage drops one
// slow webpage fetch. Fallback: android_vr client (no PO token
// needed, unlike android/ios), single muxed format if the default
// set returns nothing. Approach follows how Seal/YTDLnis keep yt-dlp
// updated on launch, NewPipe's VISIONOS-client + URL-cache-until-
// expiry playback, and mpv's own ytdl_hook (bestvideo*+bestaudio/best
// with headers passed through). AVC preferred: the Galaxy A7 decodes
// it in hardware, VP9/AV1 would stutter.
private data class ResolveAttempt(
  val extractorArgs: String?,
  val format: String,
  val label: String,
  val timeoutMs: Long,
)

private val RESOLVE_ATTEMPTS = listOf(
  ResolveAttempt(
    "youtube:player_skip=webpage",
    "bv*[height<=1080][vcodec^=avc]+ba/bv*[height<=1080]+ba/b[height<=1080][vcodec!=none][acodec!=none]/b",
    "Resolving with yt-dlp…",
    25_000,
  ),
  ResolveAttempt(
    "youtube:player_client=android_vr",
    "b[height<=720][vcodec!=none][acodec!=none]/b",
    "Retrying with another format…",
    15_000,
  ),
)

internal const val YTDLP_RESOLVE_TIMEOUT_MS = 40_000L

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
  return if (cleaned.length > 180) cleaned.take(177) + "..." else cleaned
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

private val ytdlpUpdating = AtomicBoolean(false)

// Weekly nightly update, but NEVER in front of playback: it runs in the
// background after a successful resolve (the old code updated before the
// first resolve, which on a slow phone/network looked like a hang).
// Attempt time is recorded first so a failed update is not retried on
// every tap.
private fun scheduleYtDlpUpdate(context: Context) {
  val prefs = context.getSharedPreferences(YTDLP_PREFS, Context.MODE_PRIVATE)
  if (!prefs.getBoolean(YTDLP_AUTO_UPDATE, true)) return
  val last = prefs.getLong(YTDLP_LAST_UPDATE, 0L)
  if (System.currentTimeMillis() - last <= YTDLP_UPDATE_INTERVAL_MS) return
  if (!ytdlpUpdating.compareAndSet(false, true)) return
  prefs.edit().putLong(YTDLP_LAST_UPDATE, System.currentTimeMillis()).apply()
  CoroutineScope(Dispatchers.IO).launch {
    try {
      val status = YoutubeDL.getInstance()
        .updateYoutubeDL(context.applicationContext, ytDlpChannel(context))
      Log.i("mpvKt", "yt-dlp background update: $status")
    } catch (t: Throwable) {
      Log.w("mpvKt", "yt-dlp background update failed, keeping existing version", t)
    } finally {
      ytdlpUpdating.set(false)
    }
  }
}


// Resolved googlevideo URLs stay valid for hours; caching makes
// re-opening a recent link instant instead of re-running yt-dlp.
private const val RESOLVE_CACHE_KEY = "resolve_cache"
private const val RESOLVE_CACHE_TTL_MS = 4L * 60 * 60 * 1000

private fun cachedStream(context: Context, url: String): ResolvedStream? = try {
  val raw = context.getSharedPreferences(YTDLP_PREFS, Context.MODE_PRIVATE)
    .getString(RESOLVE_CACHE_KEY, null)
  val entry = raw?.let { JSONObject(it).optJSONObject(url) }
  if (entry == null ||
    System.currentTimeMillis() - entry.optLong("at") > RESOLVE_CACHE_TTL_MS
  ) {
    null
  } else {
    val headers = entry.optJSONObject("headers")?.let { h ->
      h.keys().asSequence().associateWith { h.optString(it) }
    } ?: emptyMap()
    ResolvedStream(
      entry.getString("stream"),
      entry.optString("title").ifBlank { null },
      headers,
      entry.optString("audio").ifBlank { null },
    )
  }
} catch (_: Exception) {
  null
}

private fun cacheStream(context: Context, url: String, resolved: ResolvedStream) {
  try {
    val prefs = context.getSharedPreferences(YTDLP_PREFS, Context.MODE_PRIVATE)
    val all = prefs.getString(RESOLVE_CACHE_KEY, null)
      ?.let { JSONObject(it) } ?: JSONObject()
    // Drop expired entries so the cache cannot grow unbounded.
    val now = System.currentTimeMillis()
    all.keys().asSequence().toList().forEach { key ->
      if (now - all.optJSONObject(key)?.optLong("at", 0L)!! > RESOLVE_CACHE_TTL_MS) {
        all.remove(key)
      }
    }
    all.put(
      url,
      JSONObject()
        .put("at", now)
        .put("stream", resolved.streamUrl)
        .put("title", resolved.title ?: "")
        .put("audio", resolved.audioUrl ?: "")
        .put("headers", JSONObject(resolved.headers)),
    )
    prefs.edit().putString(RESOLVE_CACHE_KEY, all.toString()).apply()
  } catch (_: Exception) {
    // Cache is best-effort only.
  }
}

/**
 * Warm up on home-screen start, off the playback path: unpack/init the
 * Python runtime once and, if yt-dlp is stale, update it in the
 * background. The bundled yt-dlp in youtubedl-android 0.18.1 is from
 * Nov 2025; without this, the first resolve after install ran an
 * ancient extractor against current YouTube and timed out, and the
 * old update-after-success rule meant a failing resolve never updated.
 */
internal fun prewarmYtDlp(context: Context) {
  CoroutineScope(Dispatchers.IO).launch {
    try {
      ensureYtDlp(context)
      scheduleYtDlpUpdate(context)
    } catch (t: Throwable) {
      Log.w("mpvKt", "yt-dlp prewarm failed", t)
    }
  }
}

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
internal fun ytDlpUpdateNow(context: Context): String {
  ensureYtDlp(context)
  val channel = ytDlpChannel(context)
  val channelName = if (channel == YoutubeDL.UpdateChannel.STABLE) "stable" else "nightly"
  val status = YoutubeDL.getInstance()
    .updateYoutubeDL(context.applicationContext, channel)
  context.getSharedPreferences(YTDLP_PREFS, Context.MODE_PRIVATE)
    .edit().putLong(YTDLP_LAST_UPDATE, System.currentTimeMillis()).apply()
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
 * Resolves page links with a hard total budget and a killable process:
 * [cancel] (user tap or timeout) destroys the yt-dlp process instead of
 * leaving it running behind a stuck spinner.
 */
internal class YtDlpResolver {
  @Volatile private var processId: String? = null

  fun cancel() {
    processId?.let { id ->
      try {
        YoutubeDL.getInstance().destroyProcessById(id)
      } catch (t: Throwable) {
        Log.w("mpvKt", "yt-dlp destroyProcessById failed", t)
      }
    }
  }

  suspend fun resolve(
    context: Context,
    url: String,
    onStatus: (String) -> Unit = {},
  ): ResolvedStream {
    cachedStream(context, url)?.let { return it }
    val deadline = System.currentTimeMillis() + YTDLP_RESOLVE_TIMEOUT_MS
    var lastError: Throwable? = null
    for ((index, attempt) in RESOLVE_ATTEMPTS.withIndex()) {
      val remaining = deadline - System.currentTimeMillis()
      if (remaining <= 5_000) break
      onStatus(attempt.label)
      try {
        val resolved = runAttempt(context, url, attempt, minOf(remaining, attempt.timeoutMs))
        cacheStream(context, url, resolved)
        scheduleYtDlpUpdate(context)
        return resolved
      } catch (e: TimeoutCancellationException) {
        // This attempt hung; kill it (runAttempt already did) and try
        // the next client instead of eating the whole budget.
        Log.w("mpvKt", "yt-dlp attempt ${index + 1} timed out for $url")
        lastError = e
        if (System.currentTimeMillis() >= deadline) break
      } catch (e: CancellationException) {
        throw e
      } catch (t: Throwable) {
        Log.w("mpvKt", "yt-dlp attempt ${index + 1} failed for $url", t)
        lastError = t
        // Only retry when the failure could be format/client related and
        // there is real budget left; network errors fail fast.
        val msg = t.message.orEmpty()
        val retryable = listOf("format", "SABR", "initial data", "Requested")
          .any { msg.contains(it, ignoreCase = true) }
        if (!retryable) break
      }
    }
    // Stale extractor is the usual cause of total failure: if yt-dlp
    // has not been updated in the last day, update it now (shown to
    // the user) and retry the fast attempt once.
    val prefs = context.getSharedPreferences(YTDLP_PREFS, Context.MODE_PRIVATE)
    val lastUpdate = prefs.getLong(YTDLP_LAST_UPDATE, 0L)
    if (System.currentTimeMillis() - lastUpdate > 24L * 60 * 60 * 1000 &&
      ytdlpUpdating.compareAndSet(false, true)
    ) {
      try {
        onStatus("Updating yt-dlp, then retrying…")
        val updated = try {
          kotlinx.coroutines.withContext(Dispatchers.IO) {
            ensureYtDlp(context)
            YoutubeDL.getInstance()
              .updateYoutubeDL(context.applicationContext, ytDlpChannel(context))
          }
          prefs.edit().putLong(YTDLP_LAST_UPDATE, System.currentTimeMillis()).apply()
          true
        } catch (t: Throwable) {
          Log.w("mpvKt", "yt-dlp update before retry failed", t)
          false
        }
        if (updated) {
          val attempt = RESOLVE_ATTEMPTS.first()
          onStatus(attempt.label)
          val resolved = runAttempt(context, url, attempt, attempt.timeoutMs)
          cacheStream(context, url, resolved)
          return resolved
        }
      } catch (e: CancellationException) {
        throw e
      } catch (t: Throwable) {
        lastError = t
      } finally {
        ytdlpUpdating.set(false)
      }
    }
    if (lastError is TimeoutCancellationException) {
      throw IllegalStateException(
        "Timed out — check connection and retry",
        lastError,
      )
    }
    throw IllegalStateException(cleanYtDlpError(lastError?.message), lastError)
  }

  private suspend fun runAttempt(
    context: Context,
    url: String,
    attempt: ResolveAttempt,
    timeoutMs: Long,
  ): ResolvedStream = coroutineScope {
    val id = "mpvkt-${UUID.randomUUID()}"
    processId = id
    val job = async(Dispatchers.IO) {
      ensureYtDlp(context)
      val request = YoutubeDLRequest(url)
        .addOption("--no-playlist")
        .addOption("--no-warnings")
        .addOption("--socket-timeout", "10")
        .addOption("--retries", "1")
        .addOption("--extractor-retries", "0")
        .apply {
          attempt.extractorArgs?.let { addOption("--extractor-args", it) }
        }
        .addOption("-f", attempt.format)
        .addOption("--dump-single-json")
      val response = YoutubeDL.getInstance().execute(request, id) { _, _, _ -> }
      parseResolved(response.out)
    }
    try {
      withTimeout(timeoutMs) { job.await() }
    } catch (e: TimeoutCancellationException) {
      cancel()
      throw e
    } catch (e: CancellationException) {
      cancel()
      throw e
    } finally {
      if (processId == id) processId = null
    }
  }

  private fun parseResolved(json: String): ResolvedStream {
    val info = JSONObject(json.trim().lines().last { it.trim().startsWith("{") })
    fun formats(key: String): List<JSONObject> {
      val array = info.optJSONArray(key) ?: return emptyList()
      return (0 until array.length()).map { array.getJSONObject(it) }
        .filter { it.optString("url").isNotBlank() }
    }
    fun headersOf(obj: JSONObject?): Map<String, String> {
      val headers = obj?.optJSONObject("http_headers") ?: return emptyMap()
      return headers.keys().asSequence().associateWith { headers.optString(it) }
    }
    val requested = formats("requested_formats")
    val video = requested.firstOrNull {
      it.optString("vcodec").let { v -> v.isNotBlank() && v != "none" }
    } ?: requested.firstOrNull()
    val audio = requested.firstOrNull {
      it !== video && it.optString("vcodec").let { v -> v.isBlank() || v == "none" } &&
        it.optString("acodec").let { a -> a.isNotBlank() && a != "none" }
    }
    val fallback = formats("formats").maxWithOrNull(
      compareBy({ it.optInt("height") }, { it.optDouble("tbr", 0.0) }),
    )
    val streamUrl = video?.optString("url")?.takeIf { it.isNotBlank() }
      ?: fallback?.optString("url")?.takeIf { it.isNotBlank() }
      ?: info.optString("url").takeIf { it.isNotBlank() }
      ?: info.optString("manifest_url").takeIf { it.isNotBlank() }
      ?: throw IllegalStateException("yt-dlp returned no stream URL")
    val headers = headersOf(video).ifEmpty { headersOf(fallback) }
      .ifEmpty { headersOf(info) }
    return ResolvedStream(
      streamUrl,
      info.optString("title").takeIf { it.isNotBlank() },
      headers,
      audio?.optString("url")?.takeIf { it.isNotBlank() },
    )
  }
}
