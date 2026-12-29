package live.mehiz.mpvkt.ui.player.controls.components.sheets

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.collections.immutable.ImmutableList
import live.mehiz.mpvkt.presentation.components.PlayerSheet
import live.mehiz.mpvkt.ui.player.TrackNode
import live.mehiz.mpvkt.ui.theme.spacing

/**
 * In-player quality control.
 * - Page links (YouTube etc.): [heights] re-resolve the same source.
 * - HLS/DASH with several video tracks: [videoTracks] switch mpv's vid.
 * - Local files / single-encode streams: fixed, shown honestly.
 */
@Composable
fun QualitySheet(
  currentHeight: Int?,
  heights: List<Int>,
  videoTracks: ImmutableList<TrackNode>,
  isNetworkSource: Boolean,
  switching: Boolean,
  onSelectHeight: (Int) -> Unit,
  onSelectVideoTrack: (TrackNode) -> Unit,
  onDismissRequest: () -> Unit,
  modifier: Modifier = Modifier,
) {
  PlayerSheet(onDismissRequest) {
    Column(modifier.padding(vertical = MaterialTheme.spacing.smaller)) {
      Text(
        "Quality",
        style = MaterialTheme.typography.titleMedium,
        modifier = Modifier.padding(
          horizontal = MaterialTheme.spacing.medium,
          vertical = MaterialTheme.spacing.smaller,
        ),
      )
      when {
        switching -> Text(
          "Switching quality…",
          modifier = Modifier.padding(MaterialTheme.spacing.medium),
        )
        heights.isNotEmpty() -> {
          // Scrollable and height-capped: in landscape the full list is
          // taller than the screen, and a plain Column overlapped rows.
          LazyColumn(
            modifier = Modifier.heightIn(
              max = (LocalConfiguration.current.screenHeightDp * 0.7f).dp,
            ),
          ) {
            items(heights.sortedDescending()) { height ->
              val selected = currentHeight != null &&
                height == heights.filter { it <= currentHeight }.maxOrNull()
              QualityRow(
                label = "${height}p",
                selected = selected,
                onClick = { onSelectHeight(height) },
              )
            }
          }
        }
        videoTracks.size > 1 -> {
          LazyColumn(
            modifier = Modifier.heightIn(
              max = (LocalConfiguration.current.screenHeightDp * 0.7f).dp,
            ),
          ) {
            items(videoTracks) { track ->
              val w = track.demuxW ?: 0
              val h = track.demuxH ?: 0
              val label = buildString {
                if (w > 0 && h > 0) append("${minOf(w, h)}p ($w×$h)")
                else append("Video track ${track.id}")
                track.codec?.let { append(" · $it") }
                (track.hlsBitrate ?: track.demuxBitrate)?.takeIf { it > 0 }?.let {
                  append(" · ${it / 1000} kbps")
                }
              }
              QualityRow(
                label = label,
                selected = track.isSelected,
                onClick = { onSelectVideoTrack(track) },
              )
            }
          }
        }
        else -> Text(
          if (isNetworkSource) {
            "Quality is fixed for this stream" +
              (currentHeight?.let { " (${it}p)" } ?: "") + "."
          } else {
            "Quality is fixed for local files" +
              (currentHeight?.let { " (${it}p)" } ?: "") +
              " — the file has a single encode."
          },
          modifier = Modifier.padding(MaterialTheme.spacing.medium),
        )
      }
    }
  }
}

@Composable
private fun QualityRow(label: String, selected: Boolean, onClick: () -> Unit) {
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .clickable(onClick = onClick)
      .padding(start = MaterialTheme.spacing.smaller, end = MaterialTheme.spacing.medium),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    RadioButton(selected, onClick)
    Text(
      label,
      fontWeight = if (selected) FontWeight.ExtraBold else FontWeight.Normal,
      fontStyle = if (selected) FontStyle.Italic else FontStyle.Normal,
    )
  }
}
