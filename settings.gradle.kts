pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.PREFER_SETTINGS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "universal-anymex-kotlin"

include(":universal-runtime-core")
include(":upstream-adapter")
include(":universal-runtime-sdk")
include(":upstream-sync")
include(":demo-app")
