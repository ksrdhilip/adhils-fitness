// Standalone build. The host build ignores this file when it does include(":nutrition-engine").
pluginManagement {
    repositories { google(); mavenCentral(); gradlePluginPortal() }
    plugins {
        kotlin("multiplatform") version "2.1.21"
        kotlin("jvm") version "2.1.21"
        kotlin("plugin.serialization") version "2.1.21"
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories { google(); mavenCentral() }
}
rootProject.name = "nutrition-engine"
include(":database-builder")
project(":database-builder").projectDir = file("tools/database-builder")
