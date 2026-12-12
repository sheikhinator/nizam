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
        // LibretroDroid (Atlas Arcade's emulator front-end) publishes only here, not to Maven Central
        maven { url = uri("https://jitpack.io") }
        // GeckoView (the Firefox engine behind Atlas's own hidden browser) publishes only here
        maven {
            url = uri("https://maven.mozilla.org/maven2/")
            content { includeGroupByRegex("org\\.mozilla.*") }
        }
    }
}

rootProject.name = "Nizam"
include(":app")
