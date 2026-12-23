package live.mehiz.mpvkt.ui.home

import android.content.Context
import android.util.Log
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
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

private const val YTDLP_PREFS = "ytdlp"
private const val YTDLP_LAST_UPDATE = "last_update"
private const val YTDLP_UPDATE_INTERVAL_MS = 7L * 24 * 60 * 60 * 1000

// Format fallback chain: separate best video+audio up to 1080p (mpv plays
// the audio as an external track, no ffmpeg merge needed), then combined
// formats, then anything. YouTube's SABR forcing often removes combined
// web formats, so never hard-fail on one selector.
private val FORMAT_CHAIN = listOf(
  "bv*[height<=1080]+ba/b[height<=1080][vcodec!=none][acodec!=none]/b[vcodec!=none][acodec!=none]/b",
  "b[height<=1080]/best[height<=1080]/b/best",
  "best",
)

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
  // Keep yt-dlp current: the bundled copy ages out (YouTube breaks old
  // extractors, e.g. SABR). Update from the nightly channel at most
  // weekly; a failed update keeps the existing binary.
  val prefs = context.getSharedPreferences(YTDLP_PREFS, Context.MODE_PRIVATE)
  val last = prefs.getLong(YTDLP_LAST_UPDATE, 0L)
  if (System.currentTimeMillis() - last > YTDLP_UPDATE_INTERVAL_MS) {
    try {
      val status = YoutubeDL.getInstance()
        .updateYoutubeDL(context.applicationContext, YoutubeDL.UpdateChannel.NIGHTLY)
      Log.i("mpvKt", "yt-dlp update: $status")
      prefs.edit().putLong(YTDLP_LAST_UPDATE, System.currentTimeMillis()).apply()
    } catch (t: Throwable) {
      Log.w("mpvKt", "yt-dlp update failed, keeping bundled version", t)
    }
  }
}

/**
 * Resolve a page link to a playable stream with the bundled yt-dlp
 * (auto-updated weekly from nightly; no FFmpeg needed for extraction).
 */
internal fun resolveWithYtDlp(context: Context, url: String): ResolvedStream {
  ensureYtDlp(context)
  var lastError: Throwable? = null
  for (formatSelector in FORMAT_CHAIN) {
    try {
      val request = YoutubeDLRequest(url)
        .addOption("--no-playlist")
        .addOption("--no-warnings")
        // Avoid the web client YouTube forces SABR streaming on.
        .addOption("--extractor-args", "youtube:player_client=android,ios,tv,web_safari")
        .addOption("-f", formatSelector)
      val info = YoutubeDL.getInstance().getInfo(request)
      val requested = info.requestedFormats.orEmpty().filter { !it.url.isNullOrBlank() }
      val video = requested.firstOrNull { it.vcodec != null && it.vcodec != "none" }
        ?: requested.firstOrNull()
      val audio = requested.firstOrNull {
        it !== video && (it.vcodec == null || it.vcodec == "none") &&
          it.acodec != null && it.acodec != "none"
      }
      val fallback = info.formats?.filter { !it.url.isNullOrBlank() }
        ?.maxWithOrNull(compareBy({ it.height }, { it.tbr }))
      val streamUrl = video?.url ?: fallback?.url ?: info.url ?: info.manifestUrl
        ?: throw IllegalStateException("yt-dlp returned no stream URL")
      val headers = video?.httpHeaders ?: fallback?.httpHeaders ?: info.httpHeaders ?: emptyMap()
      return ResolvedStream(streamUrl, info.title, headers, audio?.url)
    } catch (t: Throwable) {
      Log.w("mpvKt", "yt-dlp format '$formatSelector' failed for $url", t)
      lastError = t
    }
  }
  throw IllegalStateException(cleanYtDlpError(lastError?.message), lastError)
}
