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
plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "MOReader"
include(":app")
include(":core")
include(":plugin:theme:default-dark")
include(":plugin:theme:default-light")
include(":plugin:parser:epub-readium")
include(":plugin:renderer:webview")
include(":plugin:parser:fb2")
include(":plugin:catalog:opds")
include(":plugin:storage:sqlite")
include(":plugin:reviews:default")
include(":plugin:bookmarks:default")
include(":plugin:translator:google")
include(":plugin:textaction:copy")
include(":plugin:textaction:translate")
include(":plugin:tutorial:default")
