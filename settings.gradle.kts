pluginManagement {
    repositories {
        mavenCentral()
        google {
            content { includeGroupByRegex("(com\\.android|com\\.google|androidx).*") }
        }
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        mavenCentral()
        google {
            content { includeGroupByRegex("(com\\.android|com\\.google|androidx).*") }
        }
    }
}

rootProject.name = "OpenPlay"

// :core is plain Kotlin (game logic, physics, rendering through a GL facade, sound synthesis) and
// builds and tests anywhere. :app is the Android shell (camera, ML Kit pose, GL surface, casting).
// CORE_ONLY=1 skips the Android app, for machines without the Android SDK / Google Maven.
include(":core")
if (System.getenv("CORE_ONLY") == null) include(":app")
