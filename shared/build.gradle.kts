plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.kotlinSerialization)
    alias(libs.plugins.composeMultiplatform)
}

kotlin {
    // Desktop targets only - no Android
    val hostOs = System.getProperty("os.name").lowercase()
    val hostArch = System.getProperty("os.arch").lowercase()
    
    // Windows x64
    if (hostOs.contains("windows")) {
        mingwX64("windowsX64") {
            compilations["main"].defaultSourceSet {
                dependencies {
                    implementation(libs.kotlinx.coroutines.core)
                    implementation(libs.kotlinx.serialization.json)
                    implementation(libs.kotlinx.datetime)
                    implementation(libs.ktor.client.core)
                    implementation(libs.ktor.client.cio)
                    implementation(libs.ktor.client.websocket)
                    implementation(libs.ktor.serialization.kotlinx)
                    implementation(libs.okio)
                    implementation(libs.slf4j.api)
                    implementation(libs.logback.classic)
                    implementation(libs.jna)
                    implementation(libs.jnaPlatform)
                }
            }
        }
    }
    
    // macOS x64 + Arm64
    if (hostOs.contains("mac")) {
        macosX64("macosX64") {
            compilations["main"].defaultSourceSet {
                dependencies {
                    implementation(libs.kotlinx.coroutines.core)
                    implementation(libs.kotlinx.serialization.json)
                    implementation(libs.kotlinx.datetime)
                    implementation(libs.ktor.client.core)
                    implementation(libs.ktor.client.cio)
                    implementation(libs.ktor.client.websocket)
                    implementation(libs.ktor.serialization.kotlinx)
                    implementation(libs.okio)
                    implementation(libs.slf4j.api)
                    implementation(libs.logback.classic)
                }
            }
            binaries.framework {
                baseName = "SkydiveShared"
                isStatic = false
                export(project(":shared"))
            }
        }
        
        macosArm64("macosArm64") {
            compilations["main"].defaultSourceSet {
                dependencies {
                    implementation(libs.kotlinx.coroutines.core)
                    implementation(libs.kotlinx.serialization.json)
                    implementation(libs.kotlinx.datetime)
                    implementation(libs.ktor.client.core)
                    implementation(libs.ktor.client.cio)
                    implementation(libs.ktor.client.websocket)
                    implementation(libs.ktor.serialization.kotlinx)
                    implementation(libs.okio)
                    implementation(libs.slf4j.api)
                    implementation(libs.logback.classic)
                }
            }
            binaries.framework {
                baseName = "SkydiveShared"
                isStatic = false
                export(project(":shared"))
            }
        }
    }
    
    // Linux x64 + Arm64
    if (hostOs.contains("linux")) {
        linuxX64("linuxX64") {
            compilations["main"].defaultSourceSet {
                dependencies {
                    implementation(libs.kotlinx.coroutines.core)
                    implementation(libs.kotlinx.serialization.json)
                    implementation(libs.kotlinx.datetime)
                    implementation(libs.ktor.client.core)
                    implementation(libs.ktor.client.cio)
                    implementation(libs.ktor.client.websocket)
                    implementation(libs.ktor.serialization.kotlinx)
                    implementation(libs.okio)
                    implementation(libs.slf4j.api)
                    implementation(libs.logback.classic)
                    implementation(libs.jna)
                    implementation(libs.jnaPlatform)
                }
            }
        }
        
        linuxArm64("linuxArm64") {
            compilations["main"].defaultSourceSet {
                dependencies {
                    implementation(libs.kotlinx.coroutines.core)
                    implementation(libs.kotlinx.serialization.json)
                    implementation(libs.kotlinx.datetime)
                    implementation(libs.ktor.client.core)
                    implementation(libs.ktor.client.cio)
                    implementation(libs.ktor.client.websocket)
                    implementation(libs.ktor.serialization.kotlinx)
                    implementation(libs.okio)
                    implementation(libs.slf4j.api)
                    implementation(libs.logback.classic)
                    implementation(libs.jna)
                    implementation(libs.jnaPlatform)
                }
            }
        }
    }
    
    // JVM fallback for development on any platform
    jvm("desktopJvm") {
        compilations["main"].defaultSourceSet {
            dependencies {
                implementation(libs.kotlinx.coroutines.core)
                implementation(libs.kotlinx.serialization.json)
                implementation(libs.kotlinx.datetime)
                implementation(libs.ktor.client.core)
                implementation(libs.ktor.client.cio)
                implementation(libs.ktor.client.websocket)
                implementation(libs.ktor.serialization.kotlinx)
                implementation(libs.okio)
                implementation(libs.slf4j.api)
                implementation(libs.logback.classic)
                implementation(libs.jna)
                implementation(libs.jnaPlatform)
                implementation(libs.robot)
            }
        }
    }
    
    // Common source sets
    sourceSets {
        val commonMain by getting {
            dependencies {
                implementation(libs.kotlinx.coroutines.core)
                implementation(libs.kotlinx.serialization.json)
                implementation(libs.kotlinx.datetime)
                implementation(libs.ktor.client.core)
                implementation(libs.ktor.client.cio)
                implementation(libs.ktor.client.websocket)
                implementation(libs.ktor.serialization.kotlinx)
                implementation(libs.okio)
                implementation(libs.compose.runtime)
                implementation(libs.compose.foundation)
                implementation(libs.compose.material3)
                implementation(libs.compose.materialIconsExtended)
                implementation(libs.slf4j.api)
                implementation(libs.porcupine)
            }
        }
        
        val commonTest by getting {
            dependencies {
                implementation(libs.kotlinx.coroutines.test)
                implementation(libs.kotlinx.test)
                implementation(libs.compose.uiTest)
                implementation(libs.junit.jupiter)
            }
        }
        
        // Platform-specific source sets
        val windowsMain by creating {
            dependsOn(commonMain)
            dependencies {
                implementation(libs.jna)
                implementation(libs.jnaPlatform)
            }
        }
        
        val macosMain by creating {
            dependsOn(commonMain)
        }
        
        val linuxMain by creating {
            dependsOn(commonMain)
            dependencies {
                implementation(libs.jna)
                implementation(libs.jnaPlatform)
            }
        }
        
        val jvmMain by creating {
            dependsOn(commonMain)
            dependencies {
                implementation(libs.jna)
                implementation(libs.jnaPlatform)
                implementation(libs.robot)
            }
        }
        
        val desktopJvmMain by creating {
            dependsOn(commonMain)
            dependencies {
                implementation(libs.jna)
                implementation(libs.jnaPlatform)
                implementation(libs.robot)
            }
        }
    }
    
    // Configure native targets
    targets.withType<org.jetbrains.kotlin.gradle.plugin.mpp.KotlinNativeTarget> {
        binaries.all {
            freeCompilerArgs.add("-Xopt-in=kotlinx.coroutines.ExperimentalCoroutinesApi")
        }
    }
    
    // Language settings
    sourceSets.all {
        languageSettings {
            optIn("kotlinx.coroutines.ExperimentalCoroutinesApi")
            optIn("kotlinx.serialization.ExperimentalSerializationApi")
            optIn("kotlin.ExperimentalStdlibApi")
        }
    }
}