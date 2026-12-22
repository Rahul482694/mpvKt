pluginManagement {
  repositories {
    google {
      content {
        includeGroupByRegex("com\\.android.*")
        includeGroupByRegex("com\\.google.*")
        includeGroupByRegex("androidx.*")
      }
    }
    mavenCentral()
    gradlePluginPortal()
  }
}
dependencyResolutionManagement {
  repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
  repositories {
    google()
    maven(url = "https://www.jitpack.io")
    mavenCentral()
  }
}

rootProject.name = "mpvKt"
include(":app")

// CI runners no longer preinstall the android-37 platform and the workflow's
// sdkmanager package name is stale, so fetch the platform here if it is
// missing. No-op on machines that already have it.
run {
  val sdkDir = System.getenv("ANDROID_HOME") ?: System.getenv("ANDROID_SDK_ROOT")
  if (sdkDir != null) {
    val platformDir = java.io.File(sdkDir, "platforms/android-37")
    if (!java.io.File(platformDir, "android.jar").exists()) {
      try {
        val zipFile = java.io.File.createTempFile("platform-37", ".zip")
        java.net.URI("https://dl.google.com/android/repository/platform-37.0_r02.zip")
          .toURL().openStream().use { input ->
            zipFile.outputStream().use { output -> input.copyTo(output) }
          }
        val extractDir = java.io.File.createTempFile("platform-37", "").apply {
          delete(); mkdirs()
        }
        java.util.zip.ZipInputStream(zipFile.inputStream()).use { zip ->
          var entry = zip.nextEntry
          while (entry != null) {
            val target = java.io.File(extractDir, entry.name)
            if (entry.isDirectory) {
              target.mkdirs()
            } else {
              target.parentFile?.mkdirs()
              target.outputStream().use { output -> zip.copyTo(output) }
            }
            entry = zip.nextEntry
          }
        }
        val inner = extractDir.listFiles()?.firstOrNull { it.isDirectory }
        if (inner != null) {
          platformDir.parentFile?.mkdirs()
          if (!inner.renameTo(platformDir)) {
            inner.copyRecursively(platformDir, overwrite = true)
          }
        }
        println("Installed android-37 platform into $platformDir")
      } catch (e: Exception) {
        println("Could not install android-37 platform: ${e.message}")
      }
    }
  }
}
run {
  val sdkDir = System.getenv("ANDROID_HOME") ?: System.getenv("ANDROID_SDK_ROOT")
  val platforms = sdkDir?.let { java.io.File(it, "platforms").list()?.joinToString(",") }
  println("::warning title=CI sdk::ANDROID_HOME=$sdkDir platforms=$platforms")
}
