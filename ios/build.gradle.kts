plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.compose.ios)
}

kotlin {
    listOf(iosArm64(), iosSimulatorArm64()).forEach { t ->
        t.binaries.framework {
            baseName = "OversightKit"
            isStatic = true
        }
        t.binaries.all { linkerOpts("-lsqlite3") }
    }
    compilerOptions { optIn.addAll("kotlinx.cinterop.ExperimentalForeignApi", "kotlinx.cinterop.BetaInteropApi") }
    sourceSets {
        // De samme filene som Android-appen bygges av.
        iosMain {
            kotlin.srcDirs("../core/src/shared/kotlin", "../app/src/shared/kotlin")
            dependencies {
                implementation(libs.coroutines.core)
                implementation(compose.runtime)
                implementation(compose.foundation)
                implementation(compose.material3)
                implementation(compose.ui)
                implementation(compose.materialIconsExtended)
                implementation("dev.chrisbanes.haze:haze:1.6.0")
                implementation("org.jetbrains.androidx.lifecycle:lifecycle-runtime-compose:2.9.1")
                implementation("androidx.sqlite:sqlite-framework:2.5.1")
            }
        }
        iosTest.dependencies { implementation(kotlin("test")) }
    }
}

// En simulator som er slått på, stoler på de vanlige sertifikatene. Det gjør ikke den Gradle ellers lager for hver kjøring.
providers.gradleProperty("simulator").orNull?.let { id ->
    tasks.withType<org.jetbrains.kotlin.gradle.targets.native.tasks.KotlinNativeSimulatorTest>().configureEach { standalone = false; device = id }
}

tasks.withType<AbstractTestTask>().configureEach { testLogging { exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL } }
