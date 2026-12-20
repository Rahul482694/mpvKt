package live.mehiz.mpvkt.subs

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

class SubtitleException(message: String) : Exception(message)

/** A movie or series found by title. Wyzie searches by IMDb id, so the title is looked up first. */
data class TitleHit(
  val imdbId: String,
  val name: String,
  val year: String?,
  val isSeries: Boolean,
  val poster: String?,
)

data class WyzieSub(
  val id: String,
  val url: String,
  val language: String,
  val display: String,
  val format: String,
  val release: String,
  val fileName: String,
  val downloads: Int,
  val hearingImpaired: Boolean,
  val source: String,
)

/**
 * Subtitle search through Wyzie Subs (sub.wyzie.io), the same flow the VidHub mpv build uses.
 *
 * Wyzie needs an IMDb or TMDB id, so a title is first resolved with Stremio's public Cinemeta
 * catalog. The key is a free personal key from sub.wyzie.io/redeem (1,000 requests a day) kept in
 * the app's subtitle preferences.
 */
class WyzieClient(private val json: Json) {

  companion object {
    private const val BASE = "https://sub.wyzie.io"
    private const val CINEMETA = "https://v3-cinemeta.strem.io/catalog"
    private const val USER_AGENT = "mpvKt/1.0 (Android) WyzieSubs"
    private const val CONNECT_TIMEOUT_MS = 15_000
    private const val READ_TIMEOUT_MS = 30_000
    private const val MAX_REDIRECTS = 5
  }

  /** Movies and series matching [query]. An empty list means nothing matched. */
  suspend fun searchTitles(query: String): List<TitleHit> = withContext(Dispatchers.IO) {
    val trimmed = query.trim()
    if (trimmed.isBlank()) throw SubtitleException("Type a title to search for.")
    val encoded = urlEncode(trimmed)
    val movies = runCatching { catalog("movie", encoded) }.getOrDefault(emptyList())
    val series = runCatching { catalog("series", encoded) }.getOrDefault(emptyList())
    (movies + series).distinctBy { it.imdbId }
  }

  suspend fun search(
    imdbId: String,
    season: Int?,
    episode: Int?,
    languages: String,
    fileName: String?,
    key: String,
  ): List<WyzieSub> = withContext(Dispatchers.IO) {
    if (key.isBlank()) throw SubtitleException("Add your free Wyzie key first.")
    val query = buildList {
      add("id=" + urlEncode(imdbId))
      if (season != null && episode != null) {
        add("season=$season")
        add("episode=$episode")
      }
      languages.replace(" ", "").lowercase().takeIf { it.isNotBlank() }?.let { add("language=" + urlEncode(it)) }
      fileName?.takeIf { it.isNotBlank() }?.let { add("fileName=" + urlEncode(it)) }
      add("key=" + urlEncode(key))
    }
    val text = fetch("$BASE/search?" + query.joinToString("&")).decodeToString().trim()
    parseSubs(text)
  }

  suspend fun download(sub: WyzieSub): ByteArray = withContext(Dispatchers.IO) {
    if (sub.url.isBlank()) throw SubtitleException("That subtitle has no download link.")
    val bytes = fetch(sub.url)
    if (bytes.isEmpty()) throw SubtitleException("The subtitle file came back empty.")
    bytes
  }

  private fun catalog(type: String, encodedQuery: String): List<TitleHit> {
    val body = fetch("$CINEMETA/$type/top/search=$encodedQuery.json").decodeToString()
    val metas = runCatching {
      (json.parseToJsonElement(body) as? JsonObject)?.get("metas") as? JsonArray
    }.getOrNull() ?: return emptyList()
    return buildList {
      for (element in metas) {
        val meta = element as? JsonObject ?: continue
        val id = meta.string("imdb_id").ifBlank { meta.string("id") }
        if (!id.startsWith("tt")) continue
        add(
          TitleHit(
            imdbId = id,
            name = meta.string("name").ifBlank { "Unknown" },
            year = meta.string("releaseInfo").ifBlank { null },
            isSeries = type == "series",
            poster = meta.string("poster").ifBlank { null },
          ),
        )
      }
    }
  }

  private fun parseSubs(text: String): List<WyzieSub> {
    if (text.isBlank()) return emptyList()
    val array = runCatching {
      when (val root = json.parseToJsonElement(text)) {
        is JsonArray -> root
        is JsonObject -> (root["results"] ?: root["data"] ?: root["subtitles"]) as? JsonArray
        else -> null
      }
    }.getOrNull() ?: throw SubtitleException("The subtitle server sent something unexpected.")
    return buildList {
      for (element in array) {
        val sub = element as? JsonObject ?: continue
        val url = sub.string("url")
        if (url.isBlank()) continue
        add(
          WyzieSub(
            id = sub.string("id"),
            url = url,
            language = sub.string("language"),
            display = sub.string("display"),
            format = sub.string("format").ifBlank { "srt" },
            release = sub.string("release"),
            fileName = sub.string("fileName"),
            downloads = sub.int("downloadCount"),
            hearingImpaired = sub.bool("isHearingImpaired"),
            source = sub.string("source"),
          ),
        )
      }
    }
  }

  private fun fetch(url: String): ByteArray {
    var current = url
    for (attempt in 0..MAX_REDIRECTS) {
      val connection = open(current)
      try {
        val code = connection.responseCode
        if (code in 300..399) {
          val location = connection.getHeaderField("Location")
          if (location.isNullOrBlank()) throw SubtitleException("The subtitle server redirected nowhere.")
          current = if (location.startsWith("http")) location else URL(URL(current), location).toString()
        } else if (code in 200..299) {
          return connection.inputStream.use { it.readBytes() }
        } else {
          throw SubtitleException(describe(code))
        }
      } catch (e: IOException) {
        throw SubtitleException("Couldn't reach the subtitle server. Check your connection.")
      } finally {
        connection.disconnect()
      }
    }
    throw SubtitleException("Too many redirects from the subtitle server.")
  }

  private fun open(url: String): HttpURLConnection = try {
    (URL(url).openConnection() as HttpURLConnection).apply {
      connectTimeout = CONNECT_TIMEOUT_MS
      readTimeout = READ_TIMEOUT_MS
      instanceFollowRedirects = false
      setRequestProperty("User-Agent", USER_AGENT)
      setRequestProperty("Accept", "application/json, text/plain, */*")
    }
  } catch (e: IOException) {
    throw SubtitleException("That subtitle link looks broken.")
  }

  private fun describe(code: Int): String = when (code) {
    401 -> "Wyzie rejected the key. Check it in Settings."
    402 -> "Your Wyzie request balance is empty."
    403 -> "Wyzie refused this key for this request."
    429 -> "Daily Wyzie limit reached (1,000 requests on a free key). Try again after midnight UTC."
    in 500..599 -> "The subtitle server is having trouble ($code). Try again in a bit."
    else -> "Subtitle server error $code."
  }

  private fun urlEncode(value: String): String = URLEncoder.encode(value, "UTF-8").replace("+", "%20")

  private fun JsonObject.string(key: String): String =
    (this[key] as? JsonPrimitive)?.contentOrNull.orEmpty()

  private fun JsonObject.int(key: String): Int =
    (this[key] as? JsonPrimitive)?.intOrNull ?: 0

  private fun JsonObject.bool(key: String): Boolean =
    (this[key] as? JsonPrimitive)?.booleanOrNull ?: false
}
