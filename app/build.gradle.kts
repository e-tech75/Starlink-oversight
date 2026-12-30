import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

// Byggenummeret settes av GitHub Actions. Appen sammenligner det med siste Release for å finne oppdateringer.
val build = System.getenv("VERSION_CODE")?.toIntOrNull() ?: 1

// Signeringsnøkkelen ligger utenfor repoet. Uten den brukes den vanlige debug-nøkkelen.
val signing = Properties().apply { rootProject.file("keystore.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) } }

android {
    namespace = "no.oversight.starlink"
    compileSdk = 35
    defaultConfig {
        applicationId = "no.oversight.starlink"
        minSdk = 26
        targetSdk = 35
        versionCode = build
        versionName = "0.2.$build"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    signingConfigs {
        if (!signing.isEmpty) create("own") {
            storeFile = rootProject.file(signing.getProperty("storeFile"))
            storePassword = signing.getProperty("storePassword")
            keyAlias = signing.getProperty("keyAlias")
            keyPassword = signing.getProperty("storePassword")
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("own") ?: signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
}

// Skjermene, målingen og databasen er felles med iOS. Det som er bundet til Android, ligger i src/main.
android.sourceSets["main"].kotlin.srcDir("src/shared/kotlin")

// Lisensen til tredjepart skal følge med hver kopi av appen. Den legges i APK-en som assets/NOTICE.md.
val notice = tasks.register<Sync>("notice") {
    from(rootProject.file("NOTICE.md"))
    into(layout.buildDirectory.dir("generated/notice"))
}
android.sourceSets["main"].assets.srcDir(layout.buildDirectory.dir("generated/notice"))
tasks.named("preBuild") { dependsOn(notice) }

kotlin { compilerOptions { jvmTarget = JvmTarget.JVM_17 } }

dependencies {
    implementation(project(":core"))
    implementation(libs.coroutines.android)
    implementation(platform("androidx.compose:compose-bom:2025.05.01"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("dev.chrisbanes.haze:haze:1.6.0")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.core:core-ktx:1.16.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.0")

    androidTestImplementation(platform("androidx.compose:compose-bom:2025.05.01"))
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.uiautomator:uiautomator:2.3.0")
}
