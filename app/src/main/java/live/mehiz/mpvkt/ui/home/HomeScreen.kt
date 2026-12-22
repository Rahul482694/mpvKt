package live.mehiz.mpvkt.ui.home

import android.content.Context
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.core.net.toUri
import com.github.k1rakishou.fsaf.FileManager
import `is`.xyz.mpv.Utils.PROTOCOLS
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
    var showUrlDialog by remember { mutableStateOf(false) }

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
        FloatingActionButton(onClick = { showUrlDialog = true }) {
          Icon(
            Icons.Default.Link,
            contentDescription = stringResource(R.string.home_open_url),
          )
        }
      },
    ) { padding ->
      // All media files, flat, directly on the home screen.
      MediaLibrary(modifier = Modifier.padding(padding))
    }

    if (showUrlDialog) {
      val uri = rememberTextFieldState()
      // An empty box is neutral: only flag a protocol problem once something is typed.
      val urlText = uri.text.toString()
      val isUrlValid = urlText.isBlank() || isURLValid(urlText)
      AlertDialog(
        onDismissRequest = { showUrlDialog = false },
        title = { Text(stringResource(R.string.home_open_url)) },
        text = {
          OutlinedTextField(
            state = uri,
            label = { Text(stringResource(R.string.home_url_input_label)) },
            supportingText = {
              Text(if (isUrlValid) "" else stringResource(R.string.home_invalid_protocol))
            },
            trailingIcon = {
              if (!isUrlValid) Icon(Icons.Filled.Info, null)
            },
            isError = !isUrlValid,
            lineLimits = TextFieldLineLimits.SingleLine,
          )
        },
        confirmButton = {
          TextButton(
            onClick = {
              showUrlDialog = false
              playFile(uri.text.toString(), context)
            },
            enabled = uri.text.isNotBlank() && isUrlValid,
          ) {
            Text(stringResource(R.string.home_open_url))
          }
        },
        dismissButton = {
          TextButton(onClick = { showUrlDialog = false }) {
            Text(stringResource(R.string.generic_cancel))
          }
        },
      )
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
}
