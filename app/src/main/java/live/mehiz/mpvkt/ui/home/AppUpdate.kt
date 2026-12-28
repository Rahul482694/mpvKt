package live.mehiz.mpvkt.ui.home

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Log
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import live.mehiz.mpvkt.BuildConfig
import org.json.JSONObject

internal data class AppRelease(
  val version: String,
  val notes: String,
  val apkUrl: String,
  val apkName: String,
)

private const val UPDATE_PREFS = "app_update"
private const val KEY_LAST_CHECK = "last_check"
private const val KEY_DISMISSED = "dismissed_version"
private const val CHECK_INTERVAL_MS = 24L * 60 * 60 * 1000

private fun versionParts(v: String): List<Int> =
  v.trim().removePrefix("v").substringBefore("-").split(".")
    .map { it.filter(Char::isDigit).toIntOrNull() ?: 0 }

internal fun isNewerVersion(candidate: String, current: String): Boolean {
  val a = versionParts(candidate)
  val b = versionParts(current)
  for (i in 0 until maxOf(a.size, b.size)) {
    val x = a.getOrElse(i) { 0 }
    val y = b.getOrElse(i) { 0 }
    if (x != y) return x > y
  }
  return false
}

/**
 * Checks Rahul's GitHub releases for a newer mpvKt. Throttled to once a
 * day unless [force] (manual check). Returns null when up to date,
 * throttled, dismissed for that version, or on any network error.
 */
internal suspend fun checkForAppUpdate(
  context: Context,
  force: Boolean = false,
): AppRelease? = withContext(Dispatchers.IO) {
  val prefs = context.getSharedPreferences(UPDATE_PREFS, Context.MODE_PRIVATE)
  val now = System.currentTimeMillis()
  if (!force && now - prefs.getLong(KEY_LAST_CHECK, 0L) < CHECK_INTERVAL_MS) {
    return@withContext null
  }
  try {
    val conn = URL(
      "https://api.github.com/repos/Rahul482694/mpvKt/releases/latest",
    ).openConnection() as HttpURLConnection
    conn.connectTimeout = 15_000
    conn.readTimeout = 15_000
    conn.setRequestProperty("Accept", "application/vnd.github+json")
    conn.setRequestProperty("User-Agent", "mpvKt/${BuildConfig.VERSION_NAME}")
    if (conn.responseCode != 200) return@withContext null
    val json = JSONObject(conn.inputStream.bufferedReader().readText())
    prefs.edit().putLong(KEY_LAST_CHECK, now).apply()
    val version = json.optString("tag_name").removePrefix("v")
    if (version.isBlank() || !isNewerVersion(version, BuildConfig.VERSION_NAME)) {
      return@withContext null
    }
    if (!force && prefs.getString(KEY_DISMISSED, null) == version) {
      return@withContext null
    }
    val abi = Build.SUPPORTED_ABIS.firstOrNull {
      it == "arm64-v8a" || it == "armeabi-v7a"
    } ?: "arm64-v8a"
    val assets = json.optJSONArray("assets") ?: return@withContext null
    var apkUrl: String? = null
    var apkName: String? = null
    for (i in 0 until assets.length()) {
      val asset = assets.getJSONObject(i)
      val name = asset.optString("name")
      if (name.endsWith(".apk") && name.contains(abi) && !name.contains("debug")) {
        apkUrl = asset.optString("browser_download_url")
        apkName = name
        break
      }
    }
    if (apkUrl.isNullOrBlank() || apkName.isNullOrBlank()) return@withContext null
    AppRelease(
      version = version,
      notes = json.optString("body").trim().take(1200),
      apkUrl = apkUrl,
      apkName = apkName,
    )
  } catch (t: Throwable) {
    Log.w("mpvKt", "update check failed", t)
    null
  }
}

internal fun dismissAppUpdate(context: Context, version: String) {
  context.getSharedPreferences(UPDATE_PREFS, Context.MODE_PRIVATE)
    .edit().putString(KEY_DISMISSED, version).apply()
}

private suspend fun downloadApk(
  context: Context,
  release: AppRelease,
  onProgress: (Int) -> Unit,
): File = withContext(Dispatchers.IO) {
  val dir = File(context.cacheDir, "updates").apply { mkdirs() }
  val file = File(dir, release.apkName)
  val conn = URL(release.apkUrl).openConnection() as HttpURLConnection
  conn.connectTimeout = 20_000
  conn.readTimeout = 30_000
  conn.instanceFollowRedirects = true
  conn.setRequestProperty("User-Agent", "mpvKt/${BuildConfig.VERSION_NAME}")
  if (conn.responseCode != HttpURLConnection.HTTP_OK) error("server returned ${conn.responseCode}")
  val total = conn.contentLengthLong
  conn.inputStream.use { input ->
    file.outputStream().use { output ->
      val buffer = ByteArray(64 * 1024)
      var done = 0L
      while (true) {
        val read = input.read(buffer)
        if (read < 0) break
        output.write(buffer, 0, read)
        done += read
        if (total > 0) onProgress((done * 100 / total).toInt())
      }
    }
  }
  file
}

private fun launchInstaller(context: Context, file: File): String? {
  if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
    !context.packageManager.canRequestPackageInstalls()
  ) {
    context.startActivity(
      Intent(
        Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
        Uri.parse("package:${context.packageName}"),
      ),
    )
    return "Allow installing apps from mpvKt, then tap Install again."
  }
  val uri = FileProvider.getUriForFile(
    context,
    "${context.packageName}.provider",
    file,
  )
  context.startActivity(
    Intent(Intent.ACTION_VIEW).apply {
      setDataAndType(uri, "application/vnd.android.package-archive")
      addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
      addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    },
  )
  return null
}

@Composable
internal fun AppUpdateDialog(release: AppRelease, onDismiss: () -> Unit) {
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  var downloading by remember { mutableStateOf(false) }
  var progress by remember { mutableStateOf(0) }
  var error by remember { mutableStateOf<String?>(null) }
  AlertDialog(
    onDismissRequest = { if (!downloading) onDismiss() },
    title = { Text("Update available: v${release.version}") },
    text = {
      Column {
        Text(
          release.notes.ifBlank { "A new version of mpvKt is available." },
          modifier = Modifier
            .heightIn(max = 300.dp)
            .verticalScroll(rememberScrollState()),
        )
        if (downloading) {
          Text("Downloading ${release.apkName}… $progress%")
          LinearProgressIndicator(progress = { progress / 100f })
        }
        error?.let { Text(it) }
      }
    },
    confirmButton = {
      TextButton(
        enabled = !downloading,
        onClick = {
          downloading = true
          error = null
          scope.launch {
            try {
              val file = downloadApk(context, release) { progress = it }
              error = launchInstaller(context, file)
              if (error == null) onDismiss()
            } catch (t: Throwable) {
              error = "Download failed: ${t.message ?: t.javaClass.simpleName}"
            } finally {
              downloading = false
            }
          }
        },
      ) { Text("Install") }
    },
    dismissButton = {
      TextButton(
        enabled = !downloading,
        onClick = {
          dismissAppUpdate(context, release.version)
          onDismiss()
        },
      ) { Text("Later") }
    },
  )
}
