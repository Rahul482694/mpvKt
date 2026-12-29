package live.mehiz.mpvkt.ui.home

import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import com.github.k1rakishou.fsaf.FileManager
import `is`.xyz.mpv.Utils.PROTOCOLS
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import live.mehiz.mpvkt.R
import live.mehiz.mpvkt.presentation.Screen
import live.mehiz.mpvkt.ui.player.PlayerActivity
import live.mehiz.mpvkt.ui.preferences.PreferencesScreen
import live.mehiz.mpvkt.ui.utils.LocalBackStack

@Serializable
object HomeScreen : Screen {
  @OptIn(ExperimentalMaterial3Api::class)
  @Composable
  override fun Content() {
    val context = LocalContext.current
    val backstack = LocalBackStack.current
    val scope = rememberCoroutineScope()
    var showUrlDialog by remember { mutableStateOf(false) }
    var resolving by remember { mutableStateOf(false) }
    var resolveStatus by remember { mutableStateOf("") }
    var resolveElapsed by remember { mutableStateOf(0) }
    val resolver = remember { YtDlpResolver() }
    var resolveJob by remember { mutableStateOf<Job?>(null) }
    var resolveError by remember { mutableStateOf<String?>(null) }
    var errorDetails by remember { mutableStateOf<String?>(null) }
    var savedLinks by remember { mutableStateOf<List<SavedLink>>(emptyList()) }
    var appUpdate by remember { mutableStateOf<AppRelease?>(null) }
    LaunchedEffect(Unit) { appUpdate = checkForAppUpdate(context); prewarmYtDlp(context) }

    // Open a network link: save it, resolve page links with yt-dlp, resume
    // where he left off. Direct media links play without yt-dlp.
    fun openNetworkLink(rawUrl: String, ytdlp: Boolean) {
      val url = firstLink(rawUrl) ?: rawUrl.trim()
      if (url.isEmpty() || resolving) return
      resolving = true
      resolveError = null
      errorDetails = null
      resolveStatus = if (ytdlp) context.getString(R.string.home_resolving_ytdlp) else ""
      resolveElapsed = 0
      resolveJob = scope.launch {
        val ticker = launch {
          while (true) {
            delay(1000)
            resolveElapsed += 1
          }
        }
        try {
          val resumeSeconds = NetworkHistory.get(context, url)?.positionSeconds ?: 0
          NetworkHistory.recordOpened(context, url, null, ytdlp)
          val resolved = if (!ytdlp) {
            ResolvedStream(url, null, emptyMap())
          } else {
            resolver.resolve(context, url) { resolveStatus = it }
          }
          NetworkHistory.recordOpened(context, url, resolved.title, ytdlp)
          showUrlDialog = false
          context.startActivity(playerIntent(context, url, resolved, resumeSeconds))
        } catch (e: CancellationException) {
          // User cancelled: process already destroyed, dialog stays open.
          resolveError = null
        } catch (e: Throwable) { // yt-dlp init can throw Error (e.g. ExceptionInInitializerError), not just Exception
          errorDetails = (e as? ResolveException)?.details ?: e.stackTraceToString().take(2000)
          resolveError = e.message?.takeIf { it.isNotBlank() }
            ?: context.getString(R.string.home_resolve_failed)
        } finally {
          ticker.cancel()
          resolving = false
          resolveJob = null
          savedLinks = NetworkHistory.list(context)
        }
      }
    }

    val documentPicker = rememberLauncherForActivityResult(
      ActivityResultContracts.OpenDocument(),
    ) {
      if (it == null) return@rememberLauncherForActivityResult
      playFile(it.toString(), context)
    }
    val fileManager = FileManager(context)
    val directoryPicker = rememberLauncherForActivityResult(
      ActivityResultContracts.OpenDocumentTree(),
    ) {
      if (it == null) return@rememberLauncherForActivityResult
      backstack.add(FilePickerScreen(fileManager.fromUri(it)!!.getFullPath()))
    }

    Scaffold(
      topBar = {
        TopAppBar(
          title = { Text(text = stringResource(id = R.string.app_name)) },
          actions = {
            IconButton(onClick = { documentPicker.launch(arrayOf("*/*")) }) {
              Icon(
                Icons.Default.FileOpen,
                contentDescription = stringResource(R.string.home_pick_file),
              )
            }
            IconButton(onClick = { directoryPicker.launch(null) }) {
              Icon(
                Icons.Default.FolderOpen,
                contentDescription = stringResource(R.string.home_open_file_picker),
              )
            }
            IconButton(onClick = { backstack.add(PreferencesScreen) }) {
              Icon(Icons.Default.Settings, contentDescription = null)
            }
          },
          navigationIcon = {
            Image(
              painter = painterResource(id = R.drawable.ic_launcher_foreground),
              contentDescription = "app_logo",
            )
          },
        )
      },
      floatingActionButton = {
        // Direct internet stream entry, tucked in the bottom corner.
        FloatingActionButton(
          onClick = {
            savedLinks = NetworkHistory.list(context)
            resolveError = null
            showUrlDialog = true
          },
        ) {
          Icon(
            Icons.Default.Link,
            contentDescription = stringResource(R.string.home_open_url),
          )
        }
      },
    ) { padding ->
      // All video files, flat, directly on the home screen.
      MediaLibrary(modifier = Modifier.padding(padding))
    }

    appUpdate?.let { release ->
      AppUpdateDialog(release) { appUpdate = null }
    }
    if (showUrlDialog) {
      // If a link was copied, pre-fill it so he just taps Open.
      val clipboardText = remember {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        clipboardLink(clipboard?.primaryClip?.takeIf { it.itemCount > 0 }
          ?.getItemAt(0)?.coerceToText(context)?.toString())
      }
      val uri = rememberTextFieldState(initialText = clipboardText ?: "")
      // An empty box is neutral: only flag a protocol problem once something is typed.
      val urlText = uri.text.toString()
      val isUrlValid = urlText.isBlank() || isURLValid(urlText)
      // picked automatically for known video sites until he taps one himself
      var chosenMode by remember { mutableStateOf<Boolean?>(null) }
      val useYtDlp = chosenMode ?: needsYtDlp(firstLink(urlText) ?: urlText.trim())
      AlertDialog(
        onDismissRequest = { if (resolving) { resolver.cancel(); resolveJob?.cancel() } else showUrlDialog = false },
        title = { Text(stringResource(R.string.home_open_url)) },
        text = {
          Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
              state = uri,
              label = { Text(stringResource(R.string.home_url_input_label)) },
              supportingText = {
                Text(
                  when {
                    resolveError != null -> resolveError!!
                    !isUrlValid -> stringResource(R.string.home_invalid_protocol)
                    else -> ""
                  },
                )
              },
              trailingIcon = {
                if (!isUrlValid) Icon(Icons.Filled.Info, null)
              },
              isError = !isUrlValid || resolveError != null,
              lineLimits = TextFieldLineLimits.SingleLine,
              enabled = !resolving,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
              listOf(false to "Direct link", true to "yt-dlp").forEach { (value, label) ->
                Row(
                  modifier = Modifier
                    .clickable(enabled = !resolving) { chosenMode = value }
                    .padding(end = 16.dp),
                  verticalAlignment = Alignment.CenterVertically,
                ) {
                  RadioButton(selected = useYtDlp == value, onClick = { chosenMode = value }, enabled = !resolving)
                  Text(label)
                }
              }
            }
            val details = errorDetails
            if (details != null && resolveError != null) {
              TextButton(
                onClick = {
                  val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                  clipboard.setPrimaryClip(android.content.ClipData.newPlainText("mpvKt error", details))
                },
              ) { Text("Copy full error") }
            }
            if (resolving && resolveStatus.isNotEmpty()) {
              Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
              ) {
                CircularProgressIndicator(modifier = Modifier.size(20.dp))
                Text("$resolveStatus ${resolveElapsed}s")
              }
            }
            if (savedLinks.isNotEmpty()) {
              Text(
                text = stringResource(R.string.home_recent_links),
                style = MaterialTheme.typography.titleSmall,
              )
              LazyColumn(modifier = Modifier.heightIn(max = 240.dp)) {
                items(savedLinks, key = { it.url }) { link ->
                  Row(
                    modifier = Modifier
                      .fillMaxWidth()
                      .clickable(enabled = !resolving) { openNetworkLink(link.url, link.ytdlp) }
                      .padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                  ) {
                    Column(modifier = Modifier.weight(1f)) {
                      Text(
                        text = link.title ?: link.url,
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                      )
                      val detail = when {
                        link.positionSeconds > 0 -> stringResource(
                          R.string.home_resume_at,
                          formatClock(link.positionSeconds),
                        )
                        link.watched -> stringResource(R.string.home_media_watched)
                        else -> link.url
                      }
                      Text(
                        text = detail,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                      )
                    }
                    if (link.watched && link.positionSeconds == 0) {
                      Icon(
                        Icons.Filled.Check,
                        contentDescription = stringResource(R.string.home_media_watched),
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp),
                      )
                    }
                    IconButton(
                      onClick = {
                        NetworkHistory.remove(context, link.url)
                        savedLinks = NetworkHistory.list(context)
                      },
                    ) {
                      Icon(
                        Icons.Filled.Delete,
                        contentDescription = stringResource(R.string.home_delete_link),
                        modifier = Modifier.size(18.dp),
                      )
                    }
                  }
                }
              }
            }
          }
        },
        confirmButton = {
          TextButton(
            onClick = { openNetworkLink(uri.text.toString(), useYtDlp) },
            enabled = uri.text.isNotBlank() && isUrlValid && !resolving,
          ) {
            Text(stringResource(R.string.home_open_url))
          }
        },
        dismissButton = {
          TextButton(onClick = {
            if (resolving) {
              resolver.cancel()
              resolveJob?.cancel()
            } else {
              showUrlDialog = false
            }
          }) {
            Text(stringResource(R.string.generic_cancel))
          }
        },
      )
    }
  }

  private fun formatClock(totalSeconds: Int): String {
    val hours = totalSeconds / 3600
    val minutes = (totalSeconds % 3600) / 60
    val seconds = totalSeconds % 60
    return if (hours > 0) {
      String.format(java.util.Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
    } else {
      String.format(java.util.Locale.US, "%d:%02d", minutes, seconds)
    }
  }

  // Basically a copy of:
  // https://github.com/mpv-android/mpv-android/blob/32cbff3cedea73b4616b34542cb95bf1d00504cc/app/src/main/java/is/xyz/mpv/Utils.kt#L406
  private fun isURLValid(url: String): Boolean {
    val uri = url.toUri()
    return uri.isHierarchical && !uri.isRelative &&
      !(uri.host.isNullOrBlank() && uri.path.isNullOrBlank()) &&
      PROTOCOLS.contains(uri.scheme)
  }

  fun playFile(filepath: String, context: Context) {
    val i = Intent(Intent.ACTION_VIEW, filepath.toUri())
    i.setClass(context, PlayerActivity::class.java)
    context.startActivity(i)
  }

  const val EXTRA_ORIGINAL_URL = "mpvkt_original_url"
  const val EXTRA_AUDIO_URL = "mpvkt_audio_url"
  const val EXTRA_AUDIO_URLS = "mpvkt_audio_urls"
  const val EXTRA_AUDIO_TITLES = "mpvkt_audio_titles"
  const val EXTRA_AUDIO_LANGS = "mpvkt_audio_langs"
  const val EXTRA_PREFERRED_AUDIO_LANG = "mpvkt_preferred_audio_lang"
  const val EXTRA_PREFERRED_AUDIO_TITLE = "mpvkt_preferred_audio_title"
  const val EXTRA_CAPTION_URLS = "mpvkt_caption_urls"
  const val EXTRA_CAPTION_TITLES = "mpvkt_caption_titles"
  const val EXTRA_CAPTION_LANGS = "mpvkt_caption_langs"
  const val EXTRA_QUALITY_HEIGHT = "mpvkt_quality_height"
  const val EXTRA_AVAILABLE_HEIGHTS = "mpvkt_available_heights"
  const val EXTRA_START_PAUSED = "mpvkt_start_paused"
}
