buildscript {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
        maven("https://maven.pkg.jetbrains.space/public/p/compose/dev")
    }
    dependencies {
        classpath("org.jetbrains.kotlin:kotlin-gradle-plugin:2.0.20")
        classpath("org.jetbrains.kotlin:kotlin-serialization:2.0.20")
        classpath("com.android.tools.build:gradle:8.5.0")
        classpath("org.jetbrains.compose:compose-gradle-plugin:1.6.10")
    }
}

allprojects {
    group = "com.arch"
    version = "1.0.0-SNAPSHOT"
}

tasks.register("clean", Delete::class) {
    delete(rootProject.buildDir)
}