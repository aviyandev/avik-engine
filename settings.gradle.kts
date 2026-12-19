pluginManagement {
    repositories {
        google()
        gradlePluginPortal()
        mavenCentral()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "avik-engine"
include(":avik-core")
include(":avik-physics2d")
include(":avik-input")
include(":avik-render-compose")
include(":avik-fx")
include(":avik-data")
include(":avik-audio")
include(":avik-render-gles")