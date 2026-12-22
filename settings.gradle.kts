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
