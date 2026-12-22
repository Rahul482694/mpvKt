package live.mehiz.mpvkt.ui.home

import android.content.Context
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

/**
 * Resolve a page link to a playable stream with the bundled yt-dlp
 * (youtubedl-android: Python + yt-dlp, no FFmpeg needed for extraction).
 * Picks the best combined audio+video format up to 1080p so one URL plays
 * with sound; falls back to the best format yt-dlp reports.
 */
internal fun resolveWithYtDlp(context: Context, url: String): ResolvedStream {
  synchronized(NetworkHistory) {
    if (!ytdlpInitialised) {
      try {
        YoutubeDL.getInstance().init(context.applicationContext)
      } catch (t: Throwable) {
        // Error, not Exception, if a bundled class was stripped by R8.
        throw IllegalStateException("yt-dlp failed to start: ${t.message ?: t.javaClass.simpleName}", t)
      }
      ytdlpInitialised = true
    }
  }
  val request = YoutubeDLRequest(url)
    .addOption("--no-playlist")
    .addOption(
      "-f",
      "best[height<=1080][vcodec!=none][acodec!=none]/best[height<=1080]/best",
    )
  val info = YoutubeDL.getInstance().getInfo(request)
  val format = info.requestedFormats?.firstOrNull { !it.url.isNullOrBlank() }
    ?: info.formats?.filter { !it.url.isNullOrBlank() }
      ?.maxWithOrNull(compareBy({ it.height }, { it.tbr }))
  val streamUrl = format?.url ?: info.url ?: info.manifestUrl
    ?: throw IllegalStateException("yt-dlp returned no stream URL")
  val headers = format?.httpHeaders ?: info.httpHeaders ?: emptyMap()
  return ResolvedStream(streamUrl, info.title, headers)
}
