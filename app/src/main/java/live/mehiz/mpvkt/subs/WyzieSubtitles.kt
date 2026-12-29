package live.mehiz.mpvkt.subs

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import live.mehiz.mpvkt.preferences.SubtitlesPreferences
import live.mehiz.mpvkt.ui.player.manager.TracksState
import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

/**
 * Downloads subtitles from Wyzie Subs and hands them to mpv.
 *
 * The file lands in the app's own subtitle folder (files/subtitles) and is loaded and selected
 * straight away, so it shows up in the player's subtitle track list like any other track.
 */
class WyzieSubtitles(
  private val context: Context,
  private val preferences: SubtitlesPreferences,
  private val tracks: TracksState,
  json: Json,
) {
  private val client = WyzieClient(json)

  val keyConfigured: Boolean
    get() = preferences.wyzieKey.get().isNotBlank()

  fun currentKey(): String = preferences.wyzieKey.get()

  fun saveKey(key: String) {
    preferences.wyzieKey.set(key.trim())
  }

  fun suggestedQuery(mediaTitle: String): String = SubtitleNameParser.searchQueryFrom(mediaTitle)

  fun seasonEpisode(mediaTitle: String): Pair<Int, Int>? = SubtitleNameParser.seasonEpisode(mediaTitle)

  suspend fun searchTitles(query: String): List<TitleHit> = client.searchTitles(query)

  suspend fun searchSubtitles(
    hit: TitleHit,
    season: Int?,
    episode: Int?,
    mediaTitle: String,
  ): List<WyzieSub> {
    val key = preferences.wyzieKey.get().trim()
    if (key.isBlank()) throw SubtitleException("Add your free Wyzie key first.")
    return client.search(
      imdbId = hit.imdbId,
      season = season,
      episode = episode,
      languages = languages(),
      fileName = mediaTitle.substringAfterLast('/').substringAfterLast('\\'),
      key = key,
    )
  }

  suspend fun downloadAndLoad(sub: WyzieSub, mediaTitle: String): File = withContext(Dispatchers.IO) {
    val bytes = client.download(sub)
    val directory = File(context.filesDir, SUBTITLE_DIRECTORY).apply { mkdirs() }
    val file = File(directory, fileNameFor(sub, mediaTitle))
    file.writeText(bytes.toUtf8Text(), Charsets.UTF_8)
    tracks.addSubtitleFile(file.absolutePath)
    file
  }

  private fun languages(): String {
    // mpv slang values are often ISO 639-2 ("eng,hin"); Wyzie wants
    // ISO 639-1 / BCP 47 ("en,hi") and rejects the rest.
    val preferred = preferences.preferredLanguages.get()
      .split(',')
      .map { it.trim().lowercase() }
      .filter { it.isNotBlank() }
      .map { code ->
        val base = code.substringBefore('-')
        val normalized = if (base.length == 3) {
          runCatching { java.util.Locale.Builder().setLanguage(base).build().language }
            .getOrDefault(base)
        } else {
          base
        }
        if (code.contains('-')) normalized + code.substring(base.length) else normalized
      }
      .filter { it.length in 2..3 }
      .distinct()
    return preferred.joinToString(",").ifBlank { "en" }
  }

  private fun fileNameFor(sub: WyzieSub, mediaTitle: String): String {
    val base = SubtitleNameParser.searchQueryFrom(mediaTitle)
      .ifBlank { "subtitle" }
      .replace(Regex("""[^A-Za-z0-9 ]"""), "")
      .trim()
      .replace(' ', '_')
      .ifBlank { "subtitle" }
    val language = sub.language.ifBlank { "und" }.replace(Regex("""[^A-Za-z-]"""), "")
    val id = sub.id.ifBlank { sub.url.hashCode().toString() }
      .replace(Regex("""[^A-Za-z0-9]"""), "")
      .take(24)
    val format = sub.format.ifBlank { "srt" }.lowercase()
      .replace(Regex("""[^a-z0-9]"""), "")
      .ifBlank { "srt" }
    return "$base-$language-$id.$format"
  }

  companion object {
    private const val SUBTITLE_DIRECTORY = "subtitles"
  }
}

/** Decodes subtitle bytes as UTF-8, falling back to Windows-1252 for old files. */
fun ByteArray.toUtf8Text(): String {
  val decoder = Charsets.UTF_8.newDecoder()
    .onMalformedInput(CodingErrorAction.REPORT)
    .onUnmappableCharacter(CodingErrorAction.REPORT)
  return try {
    decoder.decode(ByteBuffer.wrap(this)).toString().removePrefix("\uFEFF")
  } catch (e: CharacterCodingException) {
    String(this, Charset.forName("windows-1252"))
  }
}
