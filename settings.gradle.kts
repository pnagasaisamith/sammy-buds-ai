pluginManagement {
    repositories { google(); mavenCentral(); gradlePluginPortal() }
}
dependencyResolutionManagement {
    repositories { google(); mavenCentral() }
}
rootProject.name = "sammy-buds-ai"

include(":shared:t310-protocol", ":shared:audio-dsp")

// The Android app needs an Android SDK (local.properties sdk.dir or ANDROID_HOME).
val props = java.util.Properties().apply { file("local.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) } }
if (props.getProperty("sdk.dir") != null || System.getenv("ANDROID_HOME") != null) {
    include(":apps:android")
}