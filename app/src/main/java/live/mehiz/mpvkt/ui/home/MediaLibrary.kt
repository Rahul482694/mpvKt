package live.mehiz.mpvkt.ui.home

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.Size
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import live.mehiz.mpvkt.App
import live.mehiz.mpvkt.R
import live.mehiz.mpvkt.ui.theme.spacing
import java.lang.Long.signum
import java.text.StringCharacterIterator
import kotlin.math.abs
import kotlin.math.min

internal data class MediaLibraryItem(
  val uri: Uri,
  val name: String,
  val size: Long,
  val dateModified: Long,
  val duration: Long?,
  val isVideo: Boolean,
  val width: Int = 0,
  val height: Int = 0,
)

private sealed interface MediaLibraryState {
  data object Loading : MediaLibraryState
  data object NoPermission : MediaLibraryState
  data object Empty : MediaLibraryState
  data object Error : MediaLibraryState
  data class Loaded(val items: List<MediaLibraryItem>) : MediaLibraryState
}

private fun requiredPermissions(): Array<String> =
  if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
    arrayOf(Manifest.permission.READ_MEDIA_VIDEO)
  } else {
    arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
  }

private fun hasMediaPermission(context: Context): Boolean {
  val granted = requiredPermissions().any {
    ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
  }
  if (granted) return true
  // Android 14+ partial access: the user picked individual videos instead of all of them.
  return Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
    ContextCompat.checkSelfPermission(
      context,
      Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED,
    ) == PackageManager.PERMISSION_GRANTED
}

@Composable
internal fun MediaLibrary(modifier: Modifier = Modifier) {
  val context = LocalContext.current
  var state by remember { mutableStateOf<MediaLibraryState>(MediaLibraryState.Loading) }
  var refreshKey by remember { mutableIntStateOf(0) }
  var query by remember { mutableStateOf("") }
  // mediaTitle -> lastPosition seconds, from the player's own playback state.
  var playbackPositions by remember { mutableStateOf<Map<String, Int>>(emptyMap()) }

  val permissionLauncher = rememberLauncherForActivityResult(
    ActivityResultContracts.RequestMultiplePermissions(),
  ) {
    refreshKey++
  }

  // Pick up new files and permission changes when coming back to the home screen.
  val lifecycleOwner = context as? ComponentActivity
  DisposableEffect(lifecycleOwner) {
    if (lifecycleOwner == null) return@DisposableEffect onDispose {}
    val observer = LifecycleEventObserver { _, event ->
      if (event == Lifecycle.Event.ON_RESUME) refreshKey++
    }
    lifecycleOwner.lifecycle.addObserver(observer)
    onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
  }

  LaunchedEffect(refreshKey) {
    // Load on IO and again after the library query: on cold start the
    // database may not be ready on first composition, which made the
    // watched tick / progress bar vanish after an app restart even
    // though resume still worked from the same saved state.
    suspend fun loadPositions() {
      playbackPositions = try {
        withContext(Dispatchers.IO) {
          App.graph.playbackStateRepository.getAllPlaybackStates()
            .associate { it.mediaTitle to it.lastPosition }
        }
      } catch (_: Exception) {
        playbackPositions
      }
    }
    loadPositions()
    if (!hasMediaPermission(context)) {
      state = MediaLibraryState.NoPermission
      return@LaunchedEffect
    }
    state = MediaLibraryState.Loading
    state = try {
      val items = withContext(Dispatchers.IO) { queryMediaLibrary(context) }
      loadPositions()
      if (items.isEmpty()) MediaLibraryState.Empty else MediaLibraryState.Loaded(items)
    } catch (_: Exception) {
      MediaLibraryState.Error
    }
  }

  Column(modifier = modifier.fillMaxSize()) {
    OutlinedTextField(
      value = query,
      onValueChange = { query = it },
      placeholder = { Text(stringResource(R.string.home_search_videos)) },
      leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
      singleLine = true,
      shape = RoundedCornerShape(50),
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = MaterialTheme.spacing.medium, vertical = MaterialTheme.spacing.smaller),
    )
    Box(modifier = Modifier.fillMaxSize()) {
      when (val current = state) {
        MediaLibraryState.Loading -> CircularProgressIndicator(
          modifier = Modifier
            .align(Alignment.Center)
            .size(32.dp),
        )
        MediaLibraryState.NoPermission -> Column(
          modifier = Modifier
            .align(Alignment.Center)
            .padding(MaterialTheme.spacing.medium),
          horizontalAlignment = Alignment.CenterHorizontally,
          verticalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.smaller),
        ) {
          Text(
            text = stringResource(R.string.home_media_permission),
            color = MaterialTheme.colorScheme.onSurface,
            style = MaterialTheme.typography.bodyLarge,
            textAlign = TextAlign.Center,
          )
          Button(onClick = { permissionLauncher.launch(requiredPermissions()) }) {
            Text(text = stringResource(R.string.home_media_allow_access))
          }
        }
        MediaLibraryState.Empty -> MediaLibraryMessage(stringResource(R.string.home_media_empty))
        MediaLibraryState.Error -> MediaLibraryMessage(stringResource(R.string.home_media_error))
        is MediaLibraryState.Loaded -> {
          val filtered = remember(current.items, query) {
            if (query.isBlank()) {
              current.items
            } else {
              current.items.filter { it.name.contains(query.trim(), ignoreCase = true) }
            }
          }
          if (filtered.isEmpty()) {
            MediaLibraryMessage(stringResource(R.string.home_media_no_results))
          } else {
            LazyVerticalGrid(
              columns = GridCells.Fixed(2),
              modifier = Modifier.fillMaxSize(),
              contentPadding = PaddingValues(
                start = MaterialTheme.spacing.medium,
                end = MaterialTheme.spacing.medium,
                top = MaterialTheme.spacing.smaller,
                bottom = 96.dp, // keep the last row clear of the stream FAB
              ),
              horizontalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.medium),
              verticalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.medium),
            ) {
              items(filtered, key = { it.uri.toString() }) { item ->
                MediaLibraryCard(
                  item = item,
                  watched = isWatched(item, playbackPositions),
                  progress = progressFraction(item, playbackPositions),
                  onClick = { HomeScreen.playFile(item.uri.toString(), context) },
                )
              }
            }
          }
        }
      }
    }
  }
}

// Watched rule, from the player's saved playback state (keyed by file name):
// a state row exists and either playback finished (the player resets the
// saved position to 0 at the end) or at least 90% was played.
// Fraction watched (0f..1f) for the small progress bar under the title;
// null when never started or already finished (tick shows instead).
private fun progressFraction(item: MediaLibraryItem, positions: Map<String, Int>): Float? {
  val lastPosition = positions[item.name] ?: return null
  val durationMs = item.duration ?: return null
  if (lastPosition <= 0 || durationMs <= 0) return null
  val fraction = (lastPosition * 1000f / durationMs).coerceIn(0f, 1f)
  return fraction.takeIf { it > 0f && it < 0.9f }
}

private fun isWatched(item: MediaLibraryItem, positions: Map<String, Int>): Boolean {
  val lastPosition = positions[item.name] ?: return false
  if (lastPosition == 0) return true
  val durationMs = item.duration ?: return false
  return durationMs > 0 && lastPosition * 1000L >= durationMs * 9 / 10
}

@Composable
private fun MediaLibraryMessage(text: String) {
  Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
    Text(
      text = text,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      style = MaterialTheme.typography.bodyLarge,
      textAlign = TextAlign.Center,
      modifier = Modifier.padding(MaterialTheme.spacing.medium),
    )
  }
}

@Composable
private fun MediaLibraryCard(
  item: MediaLibraryItem,
  watched: Boolean,
  progress: Float?,
  onClick: () -> Unit,
) {
  val context = LocalContext.current
  val thumbnail by produceState<Bitmap?>(initialValue = null, item.uri) {
    value = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
      withContext(Dispatchers.IO) {
        try {
          context.contentResolver.loadThumbnail(item.uri, Size(512, 288), null)
        } catch (_: Exception) {
          null
        }
      }
    } else {
      null
    }
  }
  Column(
    modifier = Modifier
      .clip(RoundedCornerShape(12.dp))
      .clickable(onClick = onClick),
  ) {
    Box(
      modifier = Modifier
        .fillMaxWidth()
        .aspectRatio(16f / 9f)
        .clip(RoundedCornerShape(12.dp))
        .background(MaterialTheme.colorScheme.surfaceContainerHigh),
      contentAlignment = Alignment.Center,
    ) {
      val bitmap = thumbnail
      if (bitmap != null) {
        Image(
          bitmap = bitmap.asImageBitmap(),
          contentDescription = null,
          contentScale = ContentScale.Crop,
          modifier = Modifier.fillMaxSize(),
        )
      } else {
        Icon(
          imageVector = Icons.Filled.Movie,
          contentDescription = null,
          tint = MaterialTheme.colorScheme.primary,
          modifier = Modifier.size(40.dp),
        )
      }
      if (watched) {
        // Tick badge in mpvKt's own accent colour.
        Box(
          modifier = Modifier
            .align(Alignment.TopStart)
            .padding(6.dp)
            .size(24.dp)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.primary),
          contentAlignment = Alignment.Center,
        ) {
          Icon(
            imageVector = Icons.Filled.Check,
            contentDescription = stringResource(R.string.home_media_watched),
            tint = MaterialTheme.colorScheme.onPrimary,
            modifier = Modifier.size(16.dp),
          )
        }
      }
      item.duration?.takeIf { it > 0 }?.let { duration ->
        Text(
          text = formatDuration(duration),
          color = Color.White,
          style = MaterialTheme.typography.labelSmall,
          modifier = Modifier
            .align(Alignment.BottomEnd)
            .padding(6.dp)
            .clip(RoundedCornerShape(4.dp))
            .background(Color.Black.copy(alpha = 0.65f))
            .padding(horizontal = 4.dp, vertical = 1.dp),
        )
      }
    }
    Text(
      text = item.name,
      color = MaterialTheme.colorScheme.onSurface,
      style = MaterialTheme.typography.bodyMedium,
      maxLines = 2,
      overflow = TextOverflow.Ellipsis,
      modifier = Modifier.padding(top = 6.dp),
    )
    if (progress != null) {
      LinearProgressIndicator(
        progress = { progress },
        modifier = Modifier
          .fillMaxWidth()
          .padding(top = 4.dp),
        color = MaterialTheme.colorScheme.primary,
        trackColor = MaterialTheme.colorScheme.surfaceContainerHigh,
      )
    }
    Text(
      text = metadataLine(item),
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      style = MaterialTheme.typography.bodySmall,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
    )
  }
}

private fun metadataLine(item: MediaLibraryItem): String {
  val size = item.size.asHumanReadableByteCountBin()
  val resolution = if (item.width > 0 && item.height > 0) {
    "${min(item.width, item.height)}p"
  } else {
    null
  }
  return if (resolution != null) "$resolution · $size" else size
}

private fun formatDuration(durationMs: Long): String {
  val totalSeconds = durationMs / 1000
  val hours = totalSeconds / 3600
  val minutes = (totalSeconds % 3600) / 60
  val seconds = totalSeconds % 60
  return if (hours > 0) {
    String.format(java.util.Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
  } else {
    String.format(java.util.Locale.US, "%d:%02d", minutes, seconds)
  }
}

internal fun queryMediaLibrary(context: Context): List<MediaLibraryItem> {
  // Video files only, all types MediaStore knows. The Files collection also
  // catches video mime types that never made it into the Video collection;
  // de-duplicate by name + size so nothing shows twice.
  val items = queryCollection(context, MediaStore.Video.Media.EXTERNAL_CONTENT_URI).toMutableList()
  val seen = items.mapTo(mutableSetOf()) { it.name to it.size }
  val extra = try {
    queryCollection(
      context,
      MediaStore.Files.getContentUri("external"),
      selection = "${MediaStore.MediaColumns.MIME_TYPE} LIKE ?",
      selectionArgs = arrayOf("video/%"),
    )
  } catch (_: Exception) {
    emptyList()
  }
  items += extra.filter { seen.add(it.name to it.size) }
  return items.sortedByDescending { it.dateModified }
}

private fun queryCollection(
  context: Context,
  collection: Uri,
  selection: String? = null,
  selectionArgs: Array<String>? = null,
): List<MediaLibraryItem> {
  val projection = mutableListOf(
    MediaStore.MediaColumns._ID,
    MediaStore.MediaColumns.DISPLAY_NAME,
    MediaStore.MediaColumns.SIZE,
    MediaStore.MediaColumns.DATE_MODIFIED,
  )
  if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
    projection += MediaStore.MediaColumns.DURATION
  }
  projection += MediaStore.Video.Media.WIDTH
  projection += MediaStore.Video.Media.HEIGHT
  val items = mutableListOf<MediaLibraryItem>()
  context.contentResolver.query(
    collection,
    projection.toTypedArray(),
    selection,
    selectionArgs,
    "${MediaStore.MediaColumns.DATE_MODIFIED} DESC",
  )?.use { cursor ->
    val idColumn = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
    val nameColumn = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
    val sizeColumn = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.SIZE)
    val dateColumn = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_MODIFIED)
    val durationColumn = cursor.getColumnIndex(MediaStore.MediaColumns.DURATION)
    val widthColumn = cursor.getColumnIndex(MediaStore.Video.Media.WIDTH)
    val heightColumn = cursor.getColumnIndex(MediaStore.Video.Media.HEIGHT)
    while (cursor.moveToNext()) {
      val name = cursor.getString(nameColumn) ?: continue
      items += MediaLibraryItem(
        uri = ContentUris.withAppendedId(collection, cursor.getLong(idColumn)),
        name = name,
        size = cursor.getLong(sizeColumn),
        dateModified = cursor.getLong(dateColumn),
        duration = if (durationColumn >= 0 && !cursor.isNull(durationColumn)) {
          cursor.getLong(durationColumn)
        } else {
          null
        },
        isVideo = true,
        width = if (widthColumn >= 0 && !cursor.isNull(widthColumn)) cursor.getInt(widthColumn) else 0,
        height = if (heightColumn >= 0 && !cursor.isNull(heightColumn)) cursor.getInt(heightColumn) else 0,
      )
    }
  }
  return items
}

private fun Long.asHumanReadableByteCountBin(): String {
  val absB = if (this == Long.MIN_VALUE) Long.MAX_VALUE else abs(this)
  if (absB < 1024) return "$this B"
  var value = absB
  val units = StringCharacterIterator("KMGTPE")
  var i = 40
  while (i >= 0 && absB > 0xfffccccccccccccL shr i) {
    value = value shr 10
    units.next()
    i -= 10
  }
  value *= signum(this)
  return String.format(
    locale = java.util.Locale.US,
    format = "%.1f %ciB",
    value / 1024.0,
    units.current(),
  )
}
