pluginManagement {
    repositories { google(); mavenCentral(); gradlePluginPortal() }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        maven("https://jitpack.io") {
            content { includeModule("cz.adaptech.tesseract4android", "tesseract4android") }
            metadataSources { artifact() }
        }
    }
}
rootProject.name = "Balance"
include(":app", ":domain", ":storage")
