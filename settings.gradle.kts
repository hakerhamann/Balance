pluginManagement {
    repositories { google(); mavenCentral(); gradlePluginPortal() }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        maven("https://jitpack.io") {
            content { includeModule("com.github.adaptech-cz.Tesseract4Android", "tesseract4android") }
            metadataSources { artifact() }
        }
    }
}
rootProject.name = "Balance"
include(":app", ":domain", ":storage")
