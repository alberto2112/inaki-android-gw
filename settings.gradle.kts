pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "inaki-clients"

include(":core")
include(":shared")
include(":desktop")

// The desktop app also builds on machines without the Android SDK, where :android cannot.
val androidSdk = listOf("ANDROID_HOME", "ANDROID_SDK_ROOT").any { !System.getenv(it).isNullOrBlank() } ||
    file("local.properties").let { it.exists() && it.readLines().any { line -> line.startsWith("sdk.dir=") } }
if (androidSdk) {
    include(":android")
} else {
    logger.lifecycle("No Android SDK (ANDROID_HOME, or sdk.dir in local.properties): :android is left out.")
}
