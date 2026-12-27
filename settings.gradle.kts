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
        // Only for the Alata library
        maven("https://jitpack.io") {
            content { includeModule("com.github.kalarina-bit", "alata-android") }
        }
    }
}
rootProject.name = "SkysparkleDNS"
include(":app")
