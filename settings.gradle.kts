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

rootProject.name = "DoAgent"
include(":app")

// Shared design library (git submodule, private repo whileAI/do-design).
// Design changes are made once there and picked up here via composite build.
includeBuild("do-design")
