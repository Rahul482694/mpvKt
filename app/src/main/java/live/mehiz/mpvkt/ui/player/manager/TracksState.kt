package live.mehiz.mpvkt.ui.player.manager

import android.content.Context
import android.net.Uri
import `is`.xyz.mpv.MPV
import `is`.xyz.mpv.MPVNode
import `is`.xyz.mpv.prop
import `is`.xyz.mpv.propFlow
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.Json
import live.mehiz.mpvkt.ui.player.TrackNode
import live.mehiz.mpvkt.ui.player.mapState
import live.mehiz.mpvkt.ui.player.openContentFd
import live.mehiz.mpvkt.ui.player.toObject

class TracksState(private val mpv: MPV, private val context: Context, json: Json, scope: CoroutineScope) {
  private val trackList: StateFlow<List<TrackNode>> = mpv.propFlow<MPVNode>("track-list")
    .mapState(scope, { emptyList() }) { it.toObject<List<TrackNode>>(json) }

  val subtitles: StateFlow<ImmutableList<TrackNode>> =
    trackList.mapState(scope, { persistentListOf() }) { list -> list.filter { it.isSubtitle }.toImmutableList() }
  val audio: StateFlow<ImmutableList<TrackNode>> =
    trackList.mapState(scope, { persistentListOf() }) { list -> list.filter { it.isAudio }.toImmutableList() }
  val video: StateFlow<ImmutableList<TrackNode>> =
    trackList.mapState(scope, { persistentListOf() }) { list ->
      list.filter { it.isVideo && it.image != true }.toImmutableList()
    }

  /** HLS/DASH variant switch: mpv keeps position and other tracks. */
  fun selectVideo(id: Int) {
    mpv.prop("vid", id)
  }

  /**
   * Tap toggles a subtitle in/out. mpv can show two at once (sid +
   * secondary-sid), so: first tap fills the primary slot, tapping a second
   * track fills the secondary slot, tapping a selected track removes it
   * (the secondary is promoted if the primary is removed), and tapping a
   * third track replaces the secondary. id -1 (the Off row) clears both.
   */
  // sid/secondary-sid/aid are string properties in mpv ("no", "auto",
  // or a number): reading them as Int fails with "unsupported format"
  // (seen in Rahul's log) and returns null, breaking slot detection.
  private fun trackId(name: String): Int =
    mpv.getPropertyString(name)?.toIntOrNull() ?: -1

  fun selectSubtitle(id: Int) {
    val sid = trackId("sid")
    val secondarySid = trackId("secondary-sid")
    when {
      id < 0 -> {
        mpv.prop("secondary-sid", false)
        mpv.prop("sid", false)
      }
      id == sid -> {
        if (secondarySid > 0) {
          // Promote the secondary so one subtitle stays on screen.
          mpv.prop("secondary-sid", false)
          mpv.prop("sid", secondarySid)
        } else {
          mpv.prop("sid", false)
        }
      }
      id == secondarySid -> mpv.prop("secondary-sid", false)
      sid <= 0 -> mpv.prop("sid", id)
      else -> mpv.prop("secondary-sid", id)
    }
  }

  /** Long press: show this subtitle together with the first one. */
  fun selectSecondarySubtitle(id: Int) {
    if (id == trackId("secondary-sid")) {
      mpv.prop("secondary-sid", false)
      return
    }
    if (id == trackId("sid")) mpv.prop("sid", false)
    mpv.prop("secondary-sid", id)
  }

  fun toggleAudio(id: Int) {
    if (id == trackId("aid")) mpv.prop("aid", false) else mpv.prop("aid", id)
  }

  fun addSubtitle(uri: Uri) {
    val url = uri.toString()
    val path = if (url.startsWith("content://")) uri.openContentFd(context) ?: url else url
    mpv.command("sub-add", path, "cached")
  }

  /** Loads a subtitle that already sits on disk (a downloaded one) and selects it. */
  fun addSubtitleFile(path: String) {
    mpv.command("sub-add", path, "select")
  }

  fun addAudio(uri: Uri) {
    val url = uri.toString()
    val path = if (url.startsWith("content://")) uri.openContentFd(context) else url
    mpv.command("audio-add", path ?: return, "cached")
  }
}
