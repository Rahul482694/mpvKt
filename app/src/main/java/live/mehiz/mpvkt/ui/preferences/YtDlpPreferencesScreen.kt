package live.mehiz.mpvkt.ui.preferences

import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.TextButton
import live.mehiz.mpvkt.ui.home.YTDLP_MAX_HEIGHT
import live.mehiz.mpvkt.ui.home.clearStreamCache
import live.mehiz.mpvkt.ui.home.cookiesFile
import live.mehiz.mpvkt.ui.home.maxHeight
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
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
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import live.mehiz.mpvkt.presentation.Screen
import live.mehiz.mpvkt.ui.home.BACKGROUND_CACHE
import live.mehiz.mpvkt.ui.home.BACKGROUND_CACHE_MB
import live.mehiz.mpvkt.ui.home.YTDLP_AUTO_UPDATE
import live.mehiz.mpvkt.ui.home.YTDLP_CHANNEL
import live.mehiz.mpvkt.ui.home.YTDLP_PREFS
import live.mehiz.mpvkt.ui.home.ytDlpUpdateNow
import live.mehiz.mpvkt.ui.home.ytDlpVersion
import live.mehiz.mpvkt.ui.utils.LocalBackStack

@Serializable
object YtDlpPreferencesScreen : Screen {
  @Composable
  override fun Content() {
    val context = LocalContext.current
    val backstack = LocalBackStack.current
    val scope = rememberCoroutineScope()
    val prefs = remember {
      context.getSharedPreferences(YTDLP_PREFS, Context.MODE_PRIVATE)
    }
    var channel by remember {
      mutableStateOf(prefs.getString(YTDLP_CHANNEL, "NIGHTLY") ?: "NIGHTLY")
    }
    var autoUpdate by remember {
      mutableStateOf(prefs.getBoolean(YTDLP_AUTO_UPDATE, true))
    }
    var version by remember { mutableStateOf<String?>(null) }
    var updating by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<String?>(null) }

    var height by remember { mutableStateOf(maxHeight(context)) }
    var backgroundCache by remember {
      mutableStateOf(prefs.getBoolean(BACKGROUND_CACHE, true))
    }
    var backgroundCacheMb by remember {
      mutableStateOf(prefs.getInt(BACKGROUND_CACHE_MB, 512))
    }
    var hasCookies by remember { mutableStateOf(cookiesFile(context).exists()) }
    val cookiePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
      if (uri == null) return@rememberLauncherForActivityResult
      scope.launch {
        result = withContext(Dispatchers.IO) {
          runCatching {
            val text = context.contentResolver.openInputStream(uri)!!.bufferedReader().use { it.readText() }
            require(text.lines().any { it.split('\t').size == 7 }) { "Not a cookies.txt (Netscape format) file" }
            cookiesFile(context).writeText(text)
            clearStreamCache(context)
            "Cookies added"
          }.getOrElse { "Could not add cookies: ${it.message}" }
        }
        hasCookies = cookiesFile(context).exists()
      }
    }

    LaunchedEffect(Unit) {
      version = withContext(Dispatchers.IO) { ytDlpVersion(context) }
    }

    Scaffold(
      topBar = {
        TopAppBar(
          title = { Text("yt-dlp") },
          navigationIcon = {
            IconButton(onClick = backstack::removeLastOrNull) {
              Icon(Icons.AutoMirrored.Outlined.ArrowBack, null)
            }
          },
        )
      },
    ) { padding ->
      Column(
        modifier = Modifier
          .fillMaxSize()
          .verticalScroll(rememberScrollState())
          .padding(padding)
          .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        Text(
          "Current version: ${version ?: "checking…"}",
          style = MaterialTheme.typography.bodyLarge,
        )
        Text("Video quality", style = MaterialTheme.typography.titleSmall)
        Row(
          modifier = Modifier.horizontalScroll(rememberScrollState()),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          listOf(360, 480, 720, 1080, 2160).forEach { value ->
            FilterChip(
              selected = height == value,
              onClick = {
                height = value
                prefs.edit().putInt(YTDLP_MAX_HEIGHT, value).apply()
              },
              label = { Text("${value}p") },
            )
          }
        }
        Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Column(modifier = Modifier.weight(1f)) {
            Text("Background caching")
            Text(
              "Network videos keep fetching ahead on disk while paused " +
                "or in the background, so jumping forward inside the " +
                "cached part (shown at half opacity on the seekbar) is " +
                "instant. Local files are not cached. Applies from the " +
                "next video opened.",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
          Switch(
            checked = backgroundCache,
            onCheckedChange = {
              backgroundCache = it
              prefs.edit().putBoolean(BACKGROUND_CACHE, it).apply()
            },
          )
        }
        if (backgroundCache) {
          Text("Cache size limit", style = MaterialTheme.typography.titleSmall)
          Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            listOf(256, 512, 1024).forEach { value ->
              FilterChip(
                selected = backgroundCacheMb == value,
                onClick = {
                  backgroundCacheMb = value
                  prefs.edit().putInt(BACKGROUND_CACHE_MB, value).apply()
                },
                label = { Text("$value MB") },
              )
            }
          }
        }
        Text("Cookies (Instagram, X, age-restricted videos)", style = MaterialTheme.typography.titleSmall)
        Text(
          "Pick a cookies.txt exported from a browser where you are logged in. " +
            "It stays on this phone. Anyone with the file can use your account, so delete the copy you picked.",
          style = MaterialTheme.typography.bodySmall,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          Button(onClick = { cookiePicker.launch(arrayOf("*/*")) }) {
            Text(if (hasCookies) "Replace cookies" else "Add cookies")
          }
          if (hasCookies) {
            TextButton(
              onClick = {
                cookiesFile(context).delete()
                clearStreamCache(context)
                hasCookies = false
              },
            ) { Text("Remove") }
          }
        }
        Text("Update channel", style = MaterialTheme.typography.titleSmall)
        listOf(
          "NIGHTLY" to "Nightly (newest fixes, recommended for YouTube)",
          "STABLE" to "Stable (normal releases)",
        ).forEach { (value, label) ->
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .clickable {
                channel = value
                prefs.edit().putString(YTDLP_CHANNEL, value).apply()
              }
              .padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            RadioButton(
              selected = channel == value,
              onClick = {
                channel = value
                prefs.edit().putString(YTDLP_CHANNEL, value).apply()
              },
            )
            Text(label)
          }
        }
        Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Column(modifier = Modifier.weight(1f)) {
            Text("Auto-update weekly")
            Text(
              "In the background after a video resolves, using the channel above. Never blocks playback.",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
          Switch(
            checked = autoUpdate,
            onCheckedChange = {
              autoUpdate = it
              prefs.edit().putBoolean(YTDLP_AUTO_UPDATE, it).apply()
            },
          )
        }
        Button(
          onClick = {
            updating = true
            result = null
            scope.launch {
              result = try {
                withContext(Dispatchers.IO) { ytDlpUpdateNow(context) }
              } catch (t: Throwable) {
                "Update failed: ${t.message ?: t.javaClass.simpleName}"
              }
              version = withContext(Dispatchers.IO) { ytDlpVersion(context) }
              updating = false
            }
          },
          enabled = !updating,
        ) {
          if (updating) {
            CircularProgressIndicator(
              modifier = Modifier.size(18.dp),
              strokeWidth = 2.dp,
            )
            Text("  Updating yt-dlp…")
          } else {
            Text("Update yt-dlp now")
          }
        }
        result?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
      }
    }
  }
}
