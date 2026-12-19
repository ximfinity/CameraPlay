plugins {
    id("org.jetbrains.kotlin.jvm")
}

// Platform-independent OpenPlay: the frame loop, games, 3D projection, ball physics, swing
// detection from body pose, sound synthesis, and a GL facade the Android app backs with GLES 3.0.
kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

dependencies {
    testImplementation("junit:junit:4.13.2")
}

// Render test frames: ./gradlew :core:test -Drender.out=/abs/dir writes GL command logs there.
tasks.withType<Test>().configureEach {
    // Tests compile and record the app's shaders, so they rerun when a shader changes.
    inputs.dir(rootProject.file("app/src/main/assets/shaders"))
    System.getProperty("render.out")?.let { systemProperty("render.out", it) }
}
