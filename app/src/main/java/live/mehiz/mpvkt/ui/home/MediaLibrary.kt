package live.mehiz.mpvkt.ui.home

import android.Manifest
import android.app.RecoverableSecurityException
import android.content.ContentUris
import android.content.ContentValues
import android.content.Intent
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Size
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items as listItems
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.ViewList
import androidx.compose.material.icons.filled.ViewModule
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import live.mehiz.mpvkt.App
import live.mehiz.mpvkt.R
import live.mehiz.mpvkt.database.entities.PlaybackStateEntity
import live.mehiz.mpvkt.ui.theme.spacing
import java.io.File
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
  val mimeType: String? = null,
  val path: String? = null,
  // Real file on storage, when MediaStore tells us where it is. Delete and
  // rename act on this file and verify it, not only on the MediaStore row.
  val filePath: String? = null,
  val ownerPackage: String? = null,
)

private enum class HomeLayout { Grid, List }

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
  val scope = rememberCoroutineScope()
  var layout by remember {
    mutableStateOf(
      if (context.getSharedPreferences("home", Context.MODE_PRIVATE)
          .getString("layout", "grid") == "list"
      ) HomeLayout.List else HomeLayout.Grid,
    )
  }
  var menuItem by remember { mutableStateOf<MediaLibraryItem?>(null) }
  var infoItem by remember { mutableStateOf<MediaLibraryItem?>(null) }
  var deleteItem by remember { mutableStateOf<MediaLibraryItem?>(null) }
  var renameItem by remember { mutableStateOf<MediaLibraryItem?>(null) }
  var renameText by remember { mutableStateOf("") }
  var pendingRename by remember { mutableStateOf<Pair<MediaLibraryItem, String>?>(null) }
  // Stable holder (not a delegated var) so the activity-result callback
  // always reads the item that was pending when consent was launched.
  val pendingDelete = remember { mutableStateOf<MediaLibraryItem?>(null) }

  // True only when BOTH the MediaStore entry and the real file are gone.
  // An error while checking means "not verified gone", never success:
  // on Android 10 deleting the MediaStore row can leave the file behind.
  fun isGone(item: MediaLibraryItem): Boolean {
    val file = item.filePath?.let { File(it) }
    if (file != null && file.exists()) return false
    return try {
      context.contentResolver.query(
        item.uri, arrayOf(MediaStore.MediaColumns._ID), null, null, null,
      )?.use { !it.moveToFirst() } ?: false
    } catch (_: Exception) {
      false
    }
  }

  fun toast(text: String) {
    android.widget.Toast.makeText(context, text, android.widget.Toast.LENGTH_SHORT).show()
  }

  fun afterDelete(item: MediaLibraryItem) {
    scope.launch {
      // MediaStore can lag a moment behind the consent result.
      val gone = withContext(Dispatchers.IO) {
        var tries = 0
        while (!isGone(item) && tries < 5) {
          kotlinx.coroutines.delay(300)
          tries++
        }
        isGone(item)
      }
      if (gone) {
        withContext(Dispatchers.IO) {
          App.graph.playbackStateRepository.deleteByTitle(item.name)
          // Clear any saved link pointing at this file too.
          NetworkHistory.list(context)
            .filter { it.url == item.uri.toString() || it.title == item.name }
            .forEach { NetworkHistory.remove(context, it.url) }
        }
        toast("Permanently deleted, ${item.size.asHumanReadableByteCountBin()} freed")
      } else {
        toast("Not deleted: file is still in storage")
      }
      refreshKey++
    }
  }

  fun setPosition(item: MediaLibraryItem, seconds: Int?, after: () -> Unit = {}) {
    scope.launch {
      withContext(Dispatchers.IO) {
        val repo = App.graph.playbackStateRepository
        if (seconds == null) {
          repo.deleteByTitle(item.name)
        } else {
          val old = repo.getVideoDataByTitle(item.name)
          repo.upsert(
            old?.copy(lastPosition = seconds) ?: PlaybackStateEntity(
              mediaTitle = item.name, lastPosition = seconds, playbackSpeed = 1.0,
              sid = -1, subDelay = 0, subSpeed = 1.0, secondarySid = -1,
              secondarySubDelay = 0, aid = -1, audioDelay = 0,
            ),
          )
        }
      }
      refreshKey++
      after()
    }
  }

  // Broad access granted once, like VLC: after this, Delete needs only
  // the app's own confirmation and no per-file Android dialog.
  fun hasBroadAccess(): Boolean = when {
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
      MediaStore.canManageMedia(context)
    Build.VERSION.SDK_INT == Build.VERSION_CODES.R ->
      Environment.isExternalStorageManager()
    // Android 10: WRITE_EXTERNAL_STORAGE does NOT bypass the per-file
    // consent dialog for other apps' media under scoped storage (and
    // asking for it first only adds a second dialog), so it never
    // counts as broad access here.
    Build.VERSION.SDK_INT == Build.VERSION_CODES.Q -> false
    else -> true
  }

  // True when Android will show its own consent dialog for this file, so
  // the app must not ask a second time before it.
  fun needsSystemConsent(item: MediaLibraryItem): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return false
    if (hasBroadAccess()) return false
    if (item.ownerPackage != null && item.ownerPackage == context.packageName) return false
    return true
  }

  /**
   * Deletes the MediaStore row, then the real file if it remains.
   * RecoverableSecurityException is NOT swallowed: it carries Android
   * 10's consent intent, and hiding it (the v1.1.9 bug) meant the row
   * could be deleted while the file stayed, orphaning it with no way
   * to ask consent afterwards.
   */
  fun deleteFileAndRow(item: MediaLibraryItem) {
    try {
      context.contentResolver.delete(item.uri, null, null)
    } catch (e: RecoverableSecurityException) {
      throw e
    } catch (_: Exception) {
      // Already deleted by the system, or still denied; verified later.
    }
    item.filePath?.let { path ->
      try {
        val file = File(path)
        if (file.exists()) file.delete()
      } catch (_: Exception) {
      }
    }
  }

  suspend fun migratePlaybackState(oldName: String, newName: String) {
    if (oldName == newName) return
    withContext(Dispatchers.IO) {
      val repo = App.graph.playbackStateRepository
      val old = repo.getVideoDataByTitle(oldName)
      if (old != null) {
        repo.upsert(old.copy(mediaTitle = newName))
        repo.deleteByTitle(oldName)
      }
    }
  }

  var doDelete: (MediaLibraryItem) -> Unit = {}

  val deleteLauncher = rememberLauncherForActivityResult(
    ActivityResultContracts.StartIntentSenderForResult(),
  ) { result ->
    val item = pendingDelete.value
    pendingDelete.value = null
    if (item != null) {
      if (result.resultCode == android.app.Activity.RESULT_OK) {
        // Android 10 consent only GRANTS write permission; it deletes
        // nothing. Android 11+ createDeleteRequest deletes itself.
        // Either way finish the job here: real file + row, then verify
        // both are gone before claiming anything was freed.
        scope.launch {
          withContext(Dispatchers.IO) {
            try {
              deleteFileAndRow(item)
            } catch (_: Exception) {
              // Verified honestly by afterDelete below.
            }
          }
          afterDelete(item)
        }
      } else {
        toast("Delete cancelled: file kept in storage")
        refreshKey++
      }
    } else {
      refreshKey++
    }
  }
  val writeLauncher = rememberLauncherForActivityResult(
    ActivityResultContracts.StartIntentSenderForResult(),
  ) { result ->
    val pending = pendingRename
    pendingRename = null
    if (result.resultCode == android.app.Activity.RESULT_OK && pending != null) {
      scope.launch {
        val ok = withContext(Dispatchers.IO) {
          renameFile(context, pending.first, pending.second)
        }
        if (ok) migratePlaybackState(pending.first.name, pending.second)
        toast(if (ok) "Renamed" else "Rename failed")
        refreshKey++
      }
    } else if (pending != null) {
      toast("Rename cancelled")
      refreshKey++
    }
  }
  fun launchSystemDelete(item: MediaLibraryItem): Boolean {
    val sender = try {
      when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.R ->
          MediaStore.createDeleteRequest(
            context.contentResolver, listOf(item.uri),
          ).intentSender
        else -> null
      }
    } catch (_: Exception) {
      null
    } ?: return false
    pendingDelete.value = item
    deleteLauncher.launch(IntentSenderRequest.Builder(sender).build())
    return true
  }

  doDelete = delete@{ item ->
    // Consent FIRST, exactly one confirmation, nothing attempted (and
    // no toast) before the user answers it. The v1.1.9 flow tried to
    // delete first, swallowed Android 10's RecoverableSecurityException,
    // could delete the MediaStore row while the file stayed, reported
    // "Not deleted" and only then showed the Allow dialog.
    if (needsSystemConsent(item)) {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        // Android 11+: createDeleteRequest is the single confirmation;
        // its callback finishes and verifies. No prior delete attempt.
        if (!launchSystemDelete(item)) {
          toast("Delete failed: file is still in storage")
          refreshKey++
        }
        return@delete
      }
      // Android 10: the only way to get the consent intent is to attempt
      // the MediaStore delete and catch RecoverableSecurityException.
      // Attempt ONLY that (never File.delete first): on denial nothing
      // has changed; on Allow the callback deletes file + row.
      scope.launch {
        val sender = withContext(Dispatchers.IO) {
          try {
            context.contentResolver.delete(item.uri, null, null)
            null
          } catch (e: RecoverableSecurityException) {
            e.userAction.actionIntent.intentSender
          } catch (_: Exception) {
            null
          }
        }
        if (sender != null) {
          pendingDelete.value = item
          deleteLauncher.launch(IntentSenderRequest.Builder(sender).build())
        } else {
          // No consent needed after all: clean up any remaining file,
          // then verify before reporting.
          withContext(Dispatchers.IO) {
            try {
              deleteFileAndRow(item)
            } catch (_: Exception) {
            }
          }
          afterDelete(item)
        }
      }
      return@delete
    }
    // No system consent will appear (own file, broad access, or old
    // Android): the app dialog was the single confirmation. Delete,
    // and if Android still refuses, fall back to its consent dialog
    // instead of an error toast.
    scope.launch {
      var sender: android.content.IntentSender? = null
      val gone = withContext(Dispatchers.IO) {
        try {
          deleteFileAndRow(item)
        } catch (e: RecoverableSecurityException) {
          sender = e.userAction.actionIntent.intentSender
        } catch (_: Exception) {
        }
        isGone(item)
      }
      when {
        gone -> afterDelete(item)
        sender != null -> {
          pendingDelete.value = item
          deleteLauncher.launch(IntentSenderRequest.Builder(sender!!).build())
        }
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
          launchSystemDelete(item) -> Unit
        else -> afterDelete(item)
      }
    }
  }

  fun doRename(item: MediaLibraryItem, newName: String) {
    scope.launch {
      val ok = withContext(Dispatchers.IO) { renameFile(context, item, newName) }
      if (ok) {
        migratePlaybackState(item.name, newName)
        toast("Renamed")
        refreshKey++
      } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        pendingRename = item to newName
        val sender = MediaStore.createWriteRequest(
          context.contentResolver, listOf(item.uri),
        ).intentSender
        writeLauncher.launch(IntentSenderRequest.Builder(sender).build())
      } else if (Build.VERSION.SDK_INT == Build.VERSION_CODES.Q) {
        val sender = withContext(Dispatchers.IO) {
          try {
            val values = ContentValues().apply {
              put(MediaStore.MediaColumns.DISPLAY_NAME, newName)
            }
            context.contentResolver.update(item.uri, values, null, null)
            null
          } catch (e: RecoverableSecurityException) {
            e.userAction.actionIntent.intentSender
          } catch (_: Exception) {
            null
          }
        }
        if (sender != null) {
          pendingRename = item to newName
          writeLauncher.launch(IntentSenderRequest.Builder(sender).build())
        } else {
          toast("Rename failed")
          refreshKey++
        }
      } else {
        toast("Rename failed")
        refreshKey++
      }
    }
  }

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
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
    ) {
    OutlinedTextField(
      value = query,
      onValueChange = { query = it },
      placeholder = { Text(stringResource(R.string.home_search_videos)) },
      leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
      singleLine = true,
      shape = RoundedCornerShape(50),
      modifier = Modifier
        .weight(1f)
        .padding(start = MaterialTheme.spacing.medium, top = MaterialTheme.spacing.smaller, bottom = MaterialTheme.spacing.smaller),
    )
    IconButton(onClick = {
      layout = if (layout == HomeLayout.Grid) HomeLayout.List else HomeLayout.Grid
      context.getSharedPreferences("home", Context.MODE_PRIVATE).edit()
        .putString("layout", if (layout == HomeLayout.List) "list" else "grid").apply()
    }) {
      Icon(
        imageVector = if (layout == HomeLayout.Grid) {
          Icons.Filled.ViewList
        } else {
          Icons.Filled.ViewModule
        },
        contentDescription = if (layout == HomeLayout.Grid) {
          "Switch to list view"
        } else {
          "Switch to grid view"
        },
      )
    }
    }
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
            if (layout == HomeLayout.Grid) {
              LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                  start = MaterialTheme.spacing.medium,
                  end = MaterialTheme.spacing.medium,
                  top = MaterialTheme.spacing.smaller,
                  bottom = 96.dp,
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
                    onLongClick = { menuItem = item },
                  )
                }
              }
            } else {
              LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                  start = MaterialTheme.spacing.medium,
                  end = MaterialTheme.spacing.medium,
                  top = MaterialTheme.spacing.smaller,
                  bottom = 96.dp,
                ),
                verticalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.smaller),
              ) {
                listItems(filtered, key = { it.uri.toString() }) { item ->
                  MediaLibraryRow(
                    item = item,
                    watched = isWatched(item, playbackPositions),
                    progress = progressFraction(item, playbackPositions),
                    onClick = { HomeScreen.playFile(item.uri.toString(), context) },
                    onLongClick = { menuItem = item },
                  )
                }
              }
            }
          }
        }
      }
    }
  }

  // Long-press menu (no three-dot buttons anywhere).
  menuItem?.let { item ->
    val watched = isWatched(item, playbackPositions)
    val progress = progressFraction(item, playbackPositions)
    AlertDialog(
      onDismissRequest = { menuItem = null },
      title = { Text(item.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
      text = {
        Column {
          MenuOption("Play") {
            menuItem = null
            HomeScreen.playFile(item.uri.toString(), context)
          }
          if (progress != null || watched) {
            MenuOption("Play from start") {
              menuItem = null
              setPosition(item, 1) { HomeScreen.playFile(item.uri.toString(), context) }
            }
          }
          MenuOption(if (watched) "Mark as unwatched" else "Mark as watched") {
            menuItem = null
            setPosition(item, if (watched) null else 0)
          }
          MenuOption("File info") { menuItem = null; infoItem = item }
          MenuOption("Share") {
            menuItem = null
            val intent = Intent(Intent.ACTION_SEND).apply {
              type = item.mimeType ?: "video/*"
              putExtra(Intent.EXTRA_STREAM, item.uri)
              clipData = android.content.ClipData.newUri(
                context.contentResolver, item.name, item.uri,
              )
              addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(Intent.createChooser(intent, item.name))
          }
          MenuOption("Rename") {
            menuItem = null
            renameText = item.name
            renameItem = item
          }
          MenuOption("Delete") {
            menuItem = null
            // One confirmation only: when Android will show its own
            // consent dialog, go straight there; otherwise the app's
            // dialog below is the only one.
            if (needsSystemConsent(item)) doDelete(item) else deleteItem = item
          }
          if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && !hasBroadAccess()) {
            MenuOption("Stop Android asking to delete") {
              menuItem = null
              val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                Intent(
                  android.provider.Settings.ACTION_REQUEST_MANAGE_MEDIA,
                  Uri.parse("package:${context.packageName}"),
                )
              } else {
                Intent(
                  android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                  Uri.parse("package:${context.packageName}"),
                )
              }
              try {
                context.startActivity(intent)
              } catch (_: Exception) {
                toast("Open Settings > Apps > mpvKt to allow it")
              }
            }
          }
        }
      },
      confirmButton = {},
      dismissButton = {
        TextButton(onClick = { menuItem = null }) { Text("Cancel") }
      },
    )
  }
  infoItem?.let { item ->
    AlertDialog(
      onDismissRequest = { infoItem = null },
      title = { Text("File info") },
      text = {
        Text(
          listOfNotNull(
            "Name: ${item.name}",
            (item.filePath ?: item.path)?.let { "Path: $it" },
            "Size: ${item.size.asHumanReadableByteCountBin()}",
            if (item.width > 0 && item.height > 0) {
              "Resolution: ${item.width} x ${item.height}"
            } else {
              null
            },
            item.duration?.takeIf { it > 0 }?.let { "Duration: ${formatDuration(it)}" },
            item.mimeType?.let { "Format: $it" },
          ).joinToString("\n"),
        )
      },
      confirmButton = {
        TextButton(onClick = { infoItem = null }) { Text("OK") }
      },
    )
  }
  deleteItem?.let { item ->
    AlertDialog(
      onDismissRequest = { deleteItem = null },
      title = { Text("Permanently delete?") },
      text = {
        Text(
          "Permanently delete ${item.name} from storage? " +
            "This frees ${item.size.asHumanReadableByteCountBin()}, does not go to any " +
            "recycle bin, and cannot be undone.",
        )
      },
      confirmButton = {
        TextButton(onClick = { deleteItem = null; doDelete(item) }) { Text("Delete") }
      },
      dismissButton = {
        TextButton(onClick = { deleteItem = null }) { Text("Cancel") }
      },
    )
  }
  renameItem?.let { item ->
    AlertDialog(
      onDismissRequest = { renameItem = null },
      title = { Text("Rename") },
      text = {
        OutlinedTextField(
          value = renameText,
          onValueChange = { renameText = it },
          singleLine = true,
        )
      },
      confirmButton = {
        TextButton(
          onClick = {
            renameItem = null
            if (renameText.isNotBlank() && renameText != item.name) {
              doRename(item, renameText.trim())
            }
          },
        ) { Text("Rename") }
      },
      dismissButton = {
        TextButton(onClick = { renameItem = null }) { Text("Cancel") }
      },
    )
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


@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MenuOption(text: String, onClick: () -> Unit) {
  Text(
    text = text,
    style = MaterialTheme.typography.bodyLarge,
    color = MaterialTheme.colorScheme.onSurface,
    modifier = Modifier
      .fillMaxWidth()
      .combinedClickable(onClick = onClick)
      .padding(vertical = 12.dp),
  )
}

/**
 * Renames the real file when its path is known and verifies the new file
 * exists and the old one is gone; only then updates MediaStore. Falls
 * back to a MediaStore display-name update (verified by reading it back)
 * when the path is unknown or not writable yet (consent flow retries).
 */
private fun renameFile(context: Context, item: MediaLibraryItem, rawNewName: String): Boolean {
  val cleaned = rawNewName.trim().replace("/", "_").replace("\\", "_")
  if (cleaned.isBlank()) return false
  val oldExt = item.name.substringAfterLast('.', "")
  val newName = if (cleaned.contains('.') || oldExt.isBlank()) cleaned else "$cleaned.$oldExt"
  val oldFile = item.filePath?.let { File(it) }
  if (oldFile != null && oldFile.exists()) {
    val newFile = File(oldFile.parentFile, newName)
    if (newFile.exists() && newFile.absolutePath != oldFile.absolutePath) return false
    val renamed = try {
      oldFile.renameTo(newFile)
    } catch (_: Exception) {
      false
    }
    if (renamed && newFile.exists() && !oldFile.exists()) {
      // Point MediaStore at the renamed file and rescan it.
      try {
        val values = ContentValues().apply {
          put(MediaStore.MediaColumns.DISPLAY_NAME, newName)
        }
        context.contentResolver.update(item.uri, values, null, null)
      } catch (_: Exception) {
      }
      android.media.MediaScannerConnection.scanFile(
        context, arrayOf(newFile.absolutePath), null, null,
      )
      return true
    }
    // Real rename failed (permission): let the consent flow retry, do
    // not pretend a display-name-only change renamed the file.
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) return false
  }
  return try {
    val values = ContentValues().apply {
      put(MediaStore.MediaColumns.DISPLAY_NAME, newName)
    }
    if (context.contentResolver.update(item.uri, values, null, null) <= 0) {
      false
    } else {
      // Verify the name really changed before claiming success.
      context.contentResolver.query(
        item.uri, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME), null, null, null,
      )?.use { cursor ->
        cursor.moveToFirst() && cursor.getString(0) == newName
      } ?: false
    }
  } catch (_: Exception) {
    false
  }
}

// Plain thin progress bar. Material3 LinearProgressIndicator draws a
// stop-indicator dot at the end of the track, which Rahul did not want.
@Composable
private fun PlainProgressBar(progress: Float, modifier: Modifier = Modifier) {
  Box(
    modifier = modifier
      .fillMaxWidth()
      .height(3.dp)
      .clip(RoundedCornerShape(2.dp))
      .background(MaterialTheme.colorScheme.surfaceContainerHigh),
  ) {
    Box(
      modifier = Modifier
        .fillMaxWidth(progress.coerceIn(0f, 1f))
        .height(3.dp)
        .background(MaterialTheme.colorScheme.primary),
    )
  }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MediaLibraryRow(
  item: MediaLibraryItem,
  watched: Boolean,
  progress: Float?,
  onClick: () -> Unit,
  onLongClick: () -> Unit,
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
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(12.dp))
      .combinedClickable(onClick = onClick, onLongClick = onLongClick)
      .padding(vertical = 4.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Box(
      modifier = Modifier
        .width(128.dp)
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
          modifier = Modifier.size(32.dp),
        )
      }
      if (watched) {
        Box(
          modifier = Modifier
            .align(Alignment.TopStart)
            .padding(4.dp)
            .size(20.dp)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.primary),
          contentAlignment = Alignment.Center,
        ) {
          Icon(
            imageVector = Icons.Filled.Check,
            contentDescription = stringResource(R.string.home_media_watched),
            tint = MaterialTheme.colorScheme.onPrimary,
            modifier = Modifier.size(13.dp),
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
            .padding(4.dp)
            .clip(RoundedCornerShape(4.dp))
            .background(Color.Black.copy(alpha = 0.65f))
            .padding(horizontal = 4.dp, vertical = 1.dp),
        )
      }
    }
    Column(
      modifier = Modifier
        .weight(1f)
        .padding(start = MaterialTheme.spacing.smaller),
    ) {
      Text(
        text = item.name,
        color = MaterialTheme.colorScheme.onSurface,
        style = MaterialTheme.typography.bodyMedium,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
      )
      if (progress != null) {
        PlainProgressBar(progress, modifier = Modifier.padding(top = 4.dp))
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

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MediaLibraryCard(
  item: MediaLibraryItem,
  watched: Boolean,
  progress: Float?,
  onClick: () -> Unit,
  onLongClick: () -> Unit,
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
      .combinedClickable(onClick = onClick, onLongClick = onLongClick),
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
      PlainProgressBar(progress, modifier = Modifier.padding(top = 4.dp))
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
  // de-duplicate by real path (or MediaStore id) so the same file does not
  // show twice, while a second copy with the same name+size still shows.
  val items = queryCollection(context, MediaStore.Video.Media.EXTERNAL_CONTENT_URI).toMutableList()
  fun keyOf(item: MediaLibraryItem) =
    item.filePath ?: item.uri.lastPathSegment?.let { "id:$it" } ?: item.uri.toString()
  val seen = items.mapTo(mutableSetOf()) { keyOf(it) }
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
  items += extra.filter { seen.add(keyOf(it)) }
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
  projection += MediaStore.MediaColumns.MIME_TYPE
  if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
    projection += MediaStore.MediaColumns.RELATIVE_PATH
  }
  // Real path + owner: delete/rename act on the file itself and know
  // whether Android will ask for consent. DATA is deprecated but still
  // returned for media; RELATIVE_PATH is the fallback below.
  projection += MediaStore.MediaColumns.DATA
  if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
    projection += MediaStore.MediaColumns.OWNER_PACKAGE_NAME
  }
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
    val mimeColumn = cursor.getColumnIndex(MediaStore.MediaColumns.MIME_TYPE)
    val pathColumn = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
      cursor.getColumnIndex(MediaStore.MediaColumns.RELATIVE_PATH)
    } else {
      -1
    }
    val dataColumn = cursor.getColumnIndex(MediaStore.MediaColumns.DATA)
    val ownerColumn = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
      cursor.getColumnIndex(MediaStore.MediaColumns.OWNER_PACKAGE_NAME)
    } else {
      -1
    }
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
        mimeType = if (mimeColumn >= 0) cursor.getString(mimeColumn) else null,
        path = if (pathColumn >= 0) cursor.getString(pathColumn) else null,
        filePath = run {
          val data = if (dataColumn >= 0 && !cursor.isNull(dataColumn)) {
            cursor.getString(dataColumn)?.takeIf { it.isNotBlank() }
          } else {
            null
          }
          val relative = if (pathColumn >= 0) cursor.getString(pathColumn) else null
          data ?: relative?.takeIf { it.isNotBlank() }?.let {
            // Primary volume only; SD-card files keep their DATA path above.
            File(
              Environment.getExternalStorageDirectory(),
              it.trim('/') + "/" + name,
            ).absolutePath
          }
        },
        ownerPackage = if (ownerColumn >= 0 && !cursor.isNull(ownerColumn)) {
          cursor.getString(ownerColumn)
        } else {
          null
        },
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
