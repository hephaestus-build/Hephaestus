pluginManagement {
    repositories {
        // Shared GitHub runner addresses get 429 from Maven Central in a busy merge queue.
        // Google's Central mirror serves the same files, verification-metadata.xml checks each
        // one, and a file that the mirror lacks still comes from Central.
        maven("https://maven-central.storage-download.googleapis.com/maven2/") {
            name = "MavenCentralMirror"
            content { excludeModuleByRegex(".*", ".*\\.gradle\\.plugin") }
        }
        mavenCentral {
            // Plugin markers retain the verified metadata published by the Plugin Portal.
            content { excludeModuleByRegex(".*", ".*\\.gradle\\.plugin") }
        }
        gradlePluginPortal()
    }
}

rootProject.name = "hephaestus-server"

include("generated-clients", "application")

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        // The mirror that pluginManagement names, for the same reason.
        maven("https://maven-central.storage-download.googleapis.com/maven2/") {
            name = "MavenCentralMirror"
        }
        mavenCentral()
    }
}
