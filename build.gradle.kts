// Top-level build file where you can add configuration options common to all sub-projects/modules.
plugins {
  alias(libs.plugins.android.application) apply false
  alias(libs.plugins.kotlin.android) apply false
}

// Temporary CI diagnostic: surface the failure cause as a run annotation.
gradle.buildFinished {
  var failure: Throwable? = this.failure
  while (failure != null) {
    println("::error title=CI diag::" + (failure.message ?: failure.toString()).replace("\n", " | ").take(900))
    failure = failure.cause
  }
}
