pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

@Suppress("UnstableApiUsage")
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "Galaxios"
include(":app")
// Galaxios Health: Samsung's health sensors, as a watch app of its own. Samsung lets only its
// partners distribute its SDK, so it is built only where someone downloaded it (health/README.md)
if (file("health/libs/samsung-health-sensor-api.aar").exists()) include(":health")
