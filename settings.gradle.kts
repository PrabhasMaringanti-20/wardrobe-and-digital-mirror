pluginManagement {
    repositories {
        mavenCentral()
        google()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode = RepositoriesMode.FAIL_ON_PROJECT_REPOS
    repositories {
        mavenCentral()
        google()
    }
}

rootProject.name = "offline-wardrobe"

include(":core") // Pure Kotlin: rules, colours, backup format, planner. No Android needed.
include(":demo") // JVM tool that draws the synthetic demo wardrobe and packs it as a backup.
include(":app")  // Android app: Compose, CameraX, Room.
