import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    kotlin("multiplatform")
    kotlin("plugin.serialization")
}

kotlin {
    jvm { compilerOptions { jvmTarget.set(JvmTarget.JVM_17) } }
    listOf(iosX64(), iosArm64(), iosSimulatorArm64()).forEach { target ->
        target.binaries.all { linkerOpts("-lsqlite3") }
    }

    sourceSets {
        commonMain.dependencies {
            implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.8.1")
            // Runtime driver interface only: no SQLDelight Gradle plugin is needed.
            api("app.cash.sqldelight:runtime:2.1.0")
        }
        commonTest.dependencies { implementation(kotlin("test")) }
        jvmTest.dependencies { implementation("app.cash.sqldelight:sqlite-driver:2.1.0") }
        iosMain.dependencies { implementation("app.cash.sqldelight:native-driver:2.1.0") }
    }
}

tasks.withType<org.gradle.api.tasks.testing.Test>().configureEach {
    // The real-data tests read the catalogue produced by tools/build-catalog.sh.
    val catalog = layout.projectDirectory.file("datasets/dist/nutrition-core.db").asFile
    inputs.files(catalog, layout.projectDirectory.dir("fixtures")).withPropertyName("nutritionData")
    systemProperty("nutrition.root", layout.projectDirectory.asFile.path)
    testLogging { events("failed", "skipped"); showStandardStreams = true }
}

tasks.withType<org.jetbrains.kotlin.gradle.targets.native.tasks.KotlinNativeSimulatorTest>().configureEach {
    val catalog = layout.projectDirectory.file("datasets/dist/nutrition-core.db").asFile
    inputs.files(catalog).withPropertyName("nutritionData")
    environment("SIMCTL_CHILD_NUTRITION_DB", catalog.path)
}
