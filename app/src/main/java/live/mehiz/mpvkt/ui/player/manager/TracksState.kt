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

  /** Tap: show this subtitle instead of the current one, or switch it off. */
  fun selectSubtitle(id: Int) {
    val sid = mpv.getPropertyInt("sid")
    val secondarySid = mpv.getPropertyInt("secondary-sid")
    when (id) {
      sid -> mpv.prop("sid", false)
      // mpv ignores a track that the other slot still holds, so free it first
      secondarySid -> mpv.prop("secondary-sid", false)
      else -> mpv.prop("sid", id)
    }
  }

  /** Long press: show this subtitle together with the first one. */
  fun selectSecondarySubtitle(id: Int) {
    if (id == mpv.getPropertyInt("secondary-sid")) {
      mpv.prop("secondary-sid", false)
      return
    }
    if (id == mpv.getPropertyInt("sid")) mpv.prop("sid", false)
    mpv.prop("secondary-sid", id)
  }

  fun toggleAudio(id: Int) {
    if (id == mpv.getPropertyInt("aid")) mpv.prop("aid", false) else mpv.prop("aid", id)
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
