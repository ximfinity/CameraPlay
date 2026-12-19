// Plugins go on the root build classpath so the Kotlin and Android plugins share one class loader.
// The Android Gradle plugin is left out when CORE_ONLY is set (see settings.gradle.kts).
buildscript {
    repositories {
        mavenCentral()
        google {
            content { includeGroupByRegex("(com\\.android|com\\.google|androidx).*") }
        }
    }
    dependencies {
        classpath("org.jetbrains.kotlin:kotlin-gradle-plugin:2.0.21")
        if (System.getenv("CORE_ONLY") == null) classpath("com.android.tools.build:gradle:8.7.3")
    }
}
