package live.mehiz.mpvkt.ui.home

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import live.mehiz.mpvkt.R
import live.mehiz.mpvkt.ui.player.audioExtensions
import live.mehiz.mpvkt.ui.player.videoExtensions
import live.mehiz.mpvkt.ui.theme.spacing
import java.lang.Long.signum
import java.text.StringCharacterIterator
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.abs

internal data class MediaLibraryItem(
  val uri: Uri,
  val name: String,
  val size: Long,
  val dateModified: Long,
  val duration: Long?,
  val isVideo: Boolean,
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
    arrayOf(Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.READ_MEDIA_AUDIO)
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
    if (!hasMediaPermission(context)) {
      state = MediaLibraryState.NoPermission
      return@LaunchedEffect
    }
    state = MediaLibraryState.Loading
    state = try {
      val items = withContext(Dispatchers.IO) { queryMediaLibrary(context) }
      if (items.isEmpty()) MediaLibraryState.Empty else MediaLibraryState.Loaded(items)
    } catch (_: Exception) {
      MediaLibraryState.Error
    }
  }

  Box(modifier = modifier.fillMaxSize()) {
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
      is MediaLibraryState.Loaded -> LazyColumn(modifier = Modifier.fillMaxSize()) {
        itemsIndexed(current.items, key = { _, item -> item.uri.toString() }) { index, item ->
          MediaLibraryListing(
            item = item,
            modifier = Modifier.background(
              if (index % 2 == 1) {
                MaterialTheme.colorScheme.surfaceContainerLow
              } else {
                MaterialTheme.colorScheme.surfaceContainerHigh
              },
            ),
            onClick = { HomeScreen.playFile(item.uri.toString(), context) },
          )
        }
      }
    }
  }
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

// Same row as the file picker's FileListing: same icon, typography, spacing and metadata.
@Composable
private fun MediaLibraryListing(
  item: MediaLibraryItem,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val time = remember(item.dateModified) {
    Instant.ofEpochSecond(item.dateModified).atZone(ZoneId.systemDefault())
      .format(DateTimeFormatter.ofPattern("dd/MM/yyyy - HH:mm:ss"))
  }
  val size = remember(item.size) { item.size.asHumanReadableByteCountBin() }
  Row(
    modifier = modifier
      .clickable(onClick = onClick)
      .fillMaxWidth()
      .heightIn(min = 64.dp)
      .padding(vertical = MaterialTheme.spacing.smaller, horizontal = MaterialTheme.spacing.medium),
    horizontalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.smaller),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Icon(
      imageVector = mediaIcon(item),
      contentDescription = null,
    )
    Column {
      Text(
        text = item.name,
        color = MaterialTheme.colorScheme.onSurface,
        style = MaterialTheme.typography.bodyLarge,
      )
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Text(
          text = time,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          style = MaterialTheme.typography.bodyMedium,
        )
        Text(
          text = size,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          style = MaterialTheme.typography.bodyMedium,
        )
      }
    }
  }
}

private fun mediaIcon(item: MediaLibraryItem): ImageVector {
  val extension = item.name.substringAfterLast('.').lowercase()
  return when {
    extension in videoExtensions || item.isVideo -> Icons.Filled.Movie
    extension in audioExtensions -> Icons.Filled.Audiotrack
    else -> Icons.AutoMirrored.Filled.InsertDriveFile
  }
}

internal fun queryMediaLibrary(context: Context): List<MediaLibraryItem> {
  val items = mutableListOf<MediaLibraryItem>()
  items += queryCollection(context, MediaStore.Video.Media.EXTERNAL_CONTENT_URI, isVideo = true)
  items += queryCollection(context, MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, isVideo = false)
  return items.sortedByDescending { it.dateModified }
}

private fun queryCollection(context: Context, collection: Uri, isVideo: Boolean): List<MediaLibraryItem> {
  val projection = mutableListOf(
    MediaStore.MediaColumns._ID,
    MediaStore.MediaColumns.DISPLAY_NAME,
    MediaStore.MediaColumns.SIZE,
    MediaStore.MediaColumns.DATE_MODIFIED,
  )
  if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
    projection += MediaStore.MediaColumns.DURATION
  }
  val items = mutableListOf<MediaLibraryItem>()
  context.contentResolver.query(
    collection,
    projection.toTypedArray(),
    null,
    null,
    "${MediaStore.MediaColumns.DATE_MODIFIED} DESC",
  )?.use { cursor ->
    val idColumn = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
    val nameColumn = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
    val sizeColumn = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.SIZE)
    val dateColumn = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_MODIFIED)
    val durationColumn = cursor.getColumnIndex(MediaStore.MediaColumns.DURATION)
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
        isVideo = isVideo,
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
