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
        google()      // AndroidX, LiteRT-LM, Room
        mavenCentral() // Kotlin, SQLCipher, Shizuku, coroutines
    }
}

rootProject.name = "BT BIOS"
include(":app")
