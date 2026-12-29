package live.mehiz.mpvkt.ui.player.controls

import androidx.compose.foundation.layout.Row
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.Bookmarks
import androidx.compose.material.icons.filled.HighQuality
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import live.mehiz.mpvkt.ui.player.Decoder
import live.mehiz.mpvkt.ui.player.controls.components.ControlsButton

@Composable
fun TopRightPlayerControls(
  // decoder
  decoder: Decoder,
  onDecoderClick: () -> Unit,
  onDecoderLongClick: () -> Unit,
  // chapters
  isChaptersVisible: Boolean,
  onChaptersClick: () -> Unit,
  // subtitles
  onSubtitlesClick: () -> Unit,
  onSubtitlesLongClick: () -> Unit,
  // audio
  onAudioClick: () -> Unit,
  onAudioLongClick: () -> Unit,
  // quality: only for yt-dlp-resolved streams with selectable heights.
  // Local files and direct links behave like local media: no button.
  isQualityVisible: Boolean = false,
  onQualityClick: () -> Unit = {},
  // more
  onMoreClick: () -> Unit,
  onMoreLongClick: () -> Unit,

  modifier: Modifier = Modifier,
) {
  Row(
    modifier,
    verticalAlignment = Alignment.CenterVertically,
  ) {
    ControlsButton(
      decoder.title,
      onClick = onDecoderClick,
      onLongClick = onDecoderLongClick,
    )
    if (isChaptersVisible) {
      ControlsButton(
        Icons.Default.Bookmarks,
        title = "Chapters",
        onClick = onChaptersClick,
      )
    }
    ControlsButton(
      Icons.Default.Subtitles,
      title = "Subtitles",
      onClick = onSubtitlesClick,
      onLongClick = onSubtitlesLongClick,
    )
    ControlsButton(
      Icons.Default.Audiotrack,
      title = "Audio track",
      onClick = onAudioClick,
      onLongClick = onAudioLongClick,
    )
    if (isQualityVisible) {
      ControlsButton(
        Icons.Default.HighQuality,
        title = "Video quality",
        onClick = onQualityClick,
      )
    }
    ControlsButton(
      Icons.Default.MoreVert,
      title = "More",
      onClick = onMoreClick,
      onLongClick = onMoreLongClick,
    )
  }
}
