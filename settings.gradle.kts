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
        // libadb-android (debugowanie bezprzewodowe dla nagrywania rozmów)
        maven { url = uri("https://jitpack.io") }
    }
}
rootProject.name = "PixelWidget"
include(":app")
