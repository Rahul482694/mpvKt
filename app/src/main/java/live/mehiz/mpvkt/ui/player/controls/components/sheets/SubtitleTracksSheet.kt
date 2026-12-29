package live.mehiz.mpvkt.ui.player.controls.components.sheets

import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreTime
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import kotlinx.collections.immutable.ImmutableList
import live.mehiz.mpvkt.R
import live.mehiz.mpvkt.ui.player.TrackNode
import live.mehiz.mpvkt.ui.theme.spacing
import me.zhanghai.compose.preference.FooterPreference
import me.zhanghai.compose.preference.ProvidePreferenceLocals

@Composable
fun SubtitlesSheet(
  tracks: ImmutableList<TrackNode>,
  onSelect: (Int) -> Unit,
  onSelectSecondary: (Int) -> Unit,
  onAddSubtitle: () -> Unit,
  onOpenSubtitleDownload: () -> Unit,
  onOpenSubtitleSettings: () -> Unit,
  onOpenSubtitleDelay: () -> Unit,
  onDismissRequest: () -> Unit,
  modifier: Modifier = Modifier,
) {
  GenericTracksSheet(
    tracks,
    onDismissRequest = onDismissRequest,
    header = {
      Column {
        AddTrackRow(
          stringResource(R.string.player_sheets_add_ext_sub),
          onAddSubtitle,
          actions = {
            IconButton(onClick = onOpenSubtitleSettings) {
              Icon(Icons.Default.Palette, null)
            }
            IconButton(onClick = onOpenSubtitleDelay) {
              Icon(Icons.Default.MoreTime, null)
            }
          },
        )
        WyzieDownloadRow(onClick = onOpenSubtitleDownload)
        // Explicit Off: tapping the selected track also switches it off,
        // but an Off row is clearer. -1 selects nothing in selectSubtitle
        // handling below via the current track toggle; use id of the
        // selected track so the existing toggle turns it off.
        val selectedTrack = tracks.firstOrNull { (it.mainSelection ?: -1) >= 0 }
        SubtitleTrackRow(
          title = "Off",
          selected = if (selectedTrack == null) 0 else -1,
          onClick = { selectedTrack?.let { onSelect(it.id) } },
          onLongClick = {},
        )
      }
    },
    track = { track ->
      SubtitleTrackRow(
        title = getTrackTitle(track),
        selected = track.mainSelection?.toInt() ?: -1,
        onClick = { onSelect(track.id) },
        onLongClick = { onSelectSecondary(track.id) },
      )
    },
    footer = {
      ProvidePreferenceLocals {
        FooterPreference(
          summary = {
            Text(stringResource(R.string.player_sheets_subtitles_footer_secondary_sid_no_styles))
          },
        )
      }
    },
    modifier = modifier,
  )
}

@Composable
fun SubtitleTrackRow(
  title: String,
  selected: Int,
  onClick: () -> Unit,
  onLongClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  Row(
    modifier = modifier
      .fillMaxWidth()
      .combinedClickable(onClick = onClick, onLongClick = onLongClick)
      .padding(start = MaterialTheme.spacing.smaller, end = MaterialTheme.spacing.medium),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Checkbox(
      selected > -1,
      onCheckedChange = { _ -> onClick() },
    )
    Text(
      title,
      fontStyle = if (selected > -1) FontStyle.Italic else FontStyle.Normal,
      fontWeight = if (selected > -1) FontWeight.ExtraBold else FontWeight.Normal,
      maxLines = 2,
      overflow = TextOverflow.Ellipsis,
      modifier = Modifier.weight(1f, fill = false),
    )
    Spacer(modifier = Modifier.weight(1f))
    if (selected != -1) {
      Text(
        "#${selected + 1}",
        fontStyle = if (selected > -1) FontStyle.Italic else FontStyle.Normal,
        fontWeight = if (selected > -1) FontWeight.ExtraBold else FontWeight.Normal,
      )
    }
  }
}
