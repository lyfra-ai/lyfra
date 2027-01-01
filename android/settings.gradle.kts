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

rootProject.name = "Lyfra"
include(":app")
include(":core:model")
include(":core:data")
include(":collectors:battery")
include(":collectors:sms")
include(":collectors:notifications")
include(":collectors:usage")
include(":collectors:calendar")
include(":collectors:health")
include(":rules")
include(":insights")
include(":collectors:location")
