package live.mehiz.mpvkt.subs

/**
 * Turns a playing file's name into a searchable title, and pulls a season and episode out of it.
 * The same cleaning the VidHub mpv build uses, so both apps search Wyzie the same way.
 */
object SubtitleNameParser {

  private val NOISE = Regex(
    "(?i)\\b(2160p|1080p|720p|480p|4k|uhd|x264|x265|h\\.?264|h\\.?265|hevc|av1|bluray|blu-ray|" +
      "brrip|bdrip|webrip|web-dl|webdl|web|hdrip|dvdrip|hdtv|aac|ac3|eac3|dts|atmos|10bit|hdr|" +
      "remux|proper|repack|extended|unrated|yify|yts|rarbg)\\b.*$",
  )
  private val EXTENSIONS = setOf("mkv", "mp4", "m4v", "webm", "avi", "mov", "ts", "m2ts", "flv", "wmv", "3gp", "mpg", "mpeg")
  private val SERIES = Regex("""[Ss](\d{1,2})[ ._-]?[Ee](\d{1,3})""")
  private val CROSS = Regex("""(\d{1,2})x(\d{2,3})""")

  /** "Movie.Name.2019.1080p.BluRay.x264.mkv" becomes "Movie Name 2019". */
  fun searchQueryFrom(fileName: String): String {
    val full = baseName(fileName)
    // only cut a real file extension, so "Dr. Strange" stays whole
    val base = if (full.substringAfterLast('.', "").lowercase() in EXTENSIONS) full.substringBeforeLast('.') else full
    var cleaned = base.replace(Regex("""\[[^\]]*]"""), " ").replace('_', ' ')
    cleaned = NOISE.replace(cleaned, " ")
    // season and episode are searched separately, see seasonEpisode
    cleaned = SERIES.replace(cleaned, " ")
    cleaned = cleaned
      .replace('.', ' ')
      .replace(Regex("""[()\-]"""), " ")
      .replace(Regex("""\s+"""), " ")
      .trim()
    return cleaned.ifBlank { base }
  }

  /** Season and episode from names like "Show.S02E05" or "Show 2x05". */
  fun seasonEpisode(fileName: String): Pair<Int, Int>? {
    val name = baseName(fileName)
    val match = SERIES.find(name) ?: CROSS.find(name) ?: return null
    val season = match.groupValues[1].toIntOrNull() ?: return null
    val episode = match.groupValues[2].toIntOrNull() ?: return null
    return season to episode
  }

  private fun baseName(fileName: String): String =
    fileName.trim().substringAfterLast('/').substringAfterLast('\\')
}
