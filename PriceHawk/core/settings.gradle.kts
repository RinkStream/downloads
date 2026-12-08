// The core is its own Gradle build so the pricing engine can be compiled and
// unit-tested with only Maven Central (no Android SDK). The app includes it
// with includeBuild("core").
pluginManagement {
    repositories {
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositories {
        mavenCentral()
    }
}
rootProject.name = "core"
