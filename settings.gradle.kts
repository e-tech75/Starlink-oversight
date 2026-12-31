pluginManagement { repositories { google(); mavenCentral(); gradlePluginPortal() } }
dependencyResolutionManagement { repositories { google(); mavenCentral() } }
rootProject.name = "starlink-oversight"
include(":core")
include(":app")
// iOS-appen bygges bare på Mac (se .github/workflows/ios.yml), så Android-bygget slipper å laste ned verktøyene.
if (providers.gradleProperty("ios").isPresent) include(":ios")
