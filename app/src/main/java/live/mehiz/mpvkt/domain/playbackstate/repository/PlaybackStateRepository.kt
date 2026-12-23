package live.mehiz.mpvkt.domain.playbackstate.repository

import live.mehiz.mpvkt.database.entities.PlaybackStateEntity

interface PlaybackStateRepository {

  suspend fun upsert(playbackState: PlaybackStateEntity)

  suspend fun getVideoDataByTitle(mediaTitle: String): PlaybackStateEntity?

  suspend fun getAllPlaybackStates(): List<PlaybackStateEntity>

  suspend fun deleteByTitle(mediaTitle: String)

  suspend fun clearAllPlaybackStates()
}
