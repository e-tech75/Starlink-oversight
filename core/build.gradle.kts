import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins { alias(libs.plugins.kotlin.jvm) }

kotlin { compilerOptions { jvmTarget = JvmTarget.JVM_17 } }
java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

// Delt kode ligger i src/shared, og bygges også av :ios. Det som er bundet til Java, ligger i src/main.
kotlin.sourceSets["main"].kotlin.srcDir("src/shared/kotlin")

dependencies {
    api(libs.okhttp)
    testImplementation(kotlin("test"))
    testImplementation(libs.mockwebserver)
}

tasks.test { useJUnitPlatform() }

tasks.register<JavaExec>("fakeDish") {
    description = "Starter en falsk antenne på 192.168.100.1:9200, til emulatortesten."
    classpath = sourceSets["test"].runtimeClasspath
    mainClass = "no.oversight.starlink.core.FakeDishKt"
    args(providers.gradleProperty("downFile").getOrElse("/tmp/dish-down"))
}
