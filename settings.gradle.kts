pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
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

rootProject.name = "CaptionStudio"

include(":app")
include(":core:model")
include(":core:designsystem")
include(":feature:home")
include(":feature:video")
include(":feature:live")
include(":feature:models")
include(":data:models")
include(":speech:api")
include(":speech:host")
