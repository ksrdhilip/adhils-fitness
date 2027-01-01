import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    kotlin("jvm")
    kotlin("plugin.serialization")
    application
}
kotlin { compilerOptions { jvmTarget.set(JvmTarget.JVM_17) } }
java { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
dependencies {
    implementation(project(":"))
    implementation("app.cash.sqldelight:sqlite-driver:2.1.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.8.1")
}
application { mainClass.set("com.adhils.fitness.nutrition.builder.MainKt") }

/** gradle :database-builder:matchNames -Pnames=/path/to/names.tsv */
tasks.register<JavaExec>("matchNames") {
    mainClass.set("com.adhils.fitness.nutrition.builder.MatchNames")
    classpath = sourceSets.main.get().runtimeClasspath
    args(rootProject.file("datasets/dist/nutrition-core.db").path, providers.gradleProperty("names").getOrElse(""))
}
