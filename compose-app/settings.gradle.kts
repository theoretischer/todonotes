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
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "TodoNotesCMP"
include(":composeApp")

// Gemeinsamer Look mit hermes-assistant; liegt als eigenes Repo neben diesem.
include(":style")
project(":style").projectDir = file("../../compose-style")
