pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "PriceHawk"
include(":app")
// Pricing engine: a plain Kotlin build (see core/), substituted for com.rinkstream.pricehawk:core.
includeBuild("core")
