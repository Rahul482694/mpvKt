package live.mehiz.mpvkt.ui.player.controls.components.sheets

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.collections.immutable.ImmutableList
import live.mehiz.mpvkt.R
import live.mehiz.mpvkt.presentation.components.PlayerSheet
import live.mehiz.mpvkt.ui.player.TrackNode
import live.mehiz.mpvkt.ui.theme.spacing

@Composable
fun <T> GenericTracksSheet(
  tracks: ImmutableList<T>,
  onDismissRequest: () -> Unit,
  modifier: Modifier = Modifier,
  header: @Composable () -> Unit = {},
  track: @Composable (T) -> Unit = {},
  footer: @Composable () -> Unit = {},
) {
  PlayerSheet(onDismissRequest) {
    Column(modifier) {
      header()
      LazyColumn {
        items(tracks) {
          track(it)
        }
        item {
          footer()
        }
      }
    }
  }
}

@Composable
fun AddTrackRow(
  title: String,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  actions: @Composable RowScope.() -> Unit = {},
) {
  Row(
    modifier = modifier
      .fillMaxWidth()
      .clickable(onClick = onClick)
      .height(48.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.smaller),
  ) {
    Row(
      modifier = Modifier
        .clickable(onClick = onClick)
        .fillMaxHeight()
        .weight(1f)
        .padding(start = MaterialTheme.spacing.medium),
      horizontalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.smaller),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Icon(
        Icons.Default.Add,
        null,
        modifier = Modifier.size(32.dp),
      )
      Text(title)
    }
    actions()
  }
}

/**
 * mpv sometimes reports a network track's title as the raw stream URL
 * (e.g. a googlevideo query string: "webm&rqh=1&gir=yes&clen=...&sig=...").
 * That pile of text is not a title; treat it as no title so the row falls
 * back to a clean "Audio #1 (eng) · opus · stereo · 48 kHz" label.
 * Human-readable titles are kept as-is.
 */
private fun cleanTrackTitle(raw: String?): String? {
  val title = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
  val urlLike = title.contains("://") ||
    title.contains("googlevideo", ignoreCase = true) ||
    (title.contains('&') && title.contains('=')) ||
    title.contains("%3", ignoreCase = true)
  val noSpacesBlob = !title.contains(' ') && title.length > 40
  return if (urlLike || noSpacesBlob || title.length > 80) null else title
}

/**
 * Clean row name only: the track's own title ("Hindi (auto-dubbed)",
 * "English (auto-generated)"), else the language's display name ("English",
 * "Japanese"), else a plain "Audio"/"Subtitle". The track/selection number
 * is shown separately at the far end of the row, never inside the name.
 */
@Composable
fun getTrackTitle(track: TrackNode): String {
  val title = cleanTrackTitle(track.title)
  val name = title ?: languageDisplayName(track.lang) ?: stringResource(
    if (track.isAudio) {
      R.string.player_sheets_track_name_audio
    } else {
      R.string.player_sheets_track_name_subtitle
    },
  )
  // Audio keeps codec detail so same-language tracks can be told apart;
  // subtitle rows stay a clean name only.
  return if (track.isAudio && title == null) name + trackDetail(track) else name
}

/** "en"/"eng"/"pt-BR" -> "English"/"Portuguese (Brazil)"; null if unknown. */
private fun languageDisplayName(lang: String?): String? {
  val tag = lang?.trim()?.takeIf { it.isNotEmpty() && it != "und" } ?: return null
  val locale = java.util.Locale.forLanguageTag(tag)
  val name = locale.getDisplayLanguage(java.util.Locale.ENGLISH)
  if (name.isBlank() || name.equals(tag, ignoreCase = true)) return null
  val country = locale.getDisplayCountry(java.util.Locale.ENGLISH)
  return if (country.isNotBlank() && tag.contains('-')) "$name ($country)" else name
}

/** Codec / channels / sample rate, so same-language tracks differ. */
private fun trackDetail(track: TrackNode): String {
  val parts = listOfNotNull(
    track.codec?.takeIf { it.isNotBlank() },
    track.demuxChannels?.takeIf { it.isNotBlank() }
      ?: track.demuxChannelCount?.takeIf { it > 0 }?.let { "$it ch" },
    track.demuxSampleRate?.takeIf { it > 0 }?.let { "${it / 1000} kHz" },
  )
  return if (parts.isEmpty()) "" else " · " + parts.joinToString(" · ")
}
