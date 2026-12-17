plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.kotlinSerialization)
}

kotlin {
    jvm()
    
    // Desktop targets
    val hostOs = System.getProperty("os.name").lowercase()
    val hostArch = System.getProperty("os.arch").lowercase()
    
    when {
        hostOs.contains("windows") -> {
            mingwX64("windows") {
                compilations["main"].defaultSourceSet {
                    dependencies {
                        implementation(project(":shared"))
                    }
                }
            }
        }
        hostOs.contains("mac") -> {
            macosX64("macos") {
                compilations["main"].defaultSourceSet {
                    dependencies {
                        implementation(project(":shared"))
                    }
                }
                binaries.framework {
                    baseName = "SkydiveApp"
                    isStatic = false
                }
            }
            macosArm64("macosArm64") {
                compilations["main"].defaultSourceSet {
                    dependencies {
                        implementation(project(":shared"))
                    }
                }
                binaries.framework {
                    baseName = "SkydiveApp"
                    isStatic = false
                }
            }
        }
        hostOs.contains("linux") -> {
            linuxX64("linux") {
                compilations["main"].defaultSourceSet {
                    dependencies {
                        implementation(project(":shared"))
                    }
                }
            }
            linuxArm64("linuxArm64") {
                compilations["main"].defaultSourceSet {
                    dependencies {
                        implementation(project(":shared"))
                    }
                }
            }
        }
        else -> {
            jvm("desktop") {
                compilations["main"].defaultSourceSet {
                    dependencies {
                        implementation(project(":shared"))
                    }
                }
            }
        }
    }
    
    sourceSets {
        val commonMain by getting {
            dependencies {
                implementation(project(":shared"))
                implementation(compose.desktop)
                implementation(compose.material3)
                implementation(compose.materialIconsExtended)
                implementation(libs.kotlinx.coroutines.core)
                implementation(libs.kotlinx.datetime)
                implementation(libs.slf4j.api)
                implementation(libs.logback.classic)
            }
        }
        
        val jvmMain by getting {
            dependencies {
                implementation(libs.jna)
                implementation(libs.jnaPlatform)
            }
        }
    }
}

compose.desktop {
    application {
        mainClass = "com.archai.skydive.ui.MainKt"
        name = "Skydive Replacement"
        nativeDistributions {
            packageTypes = setOf("dmg", "msi", "deb", "rpm", "tar.gz")
        }
    }
}

// JVM target for development
tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompile>().configureEach {
    kotlinOptions {
        freeCompilerArgs = listOf("-Xopt-in=kotlinx.coroutines.ExperimentalCoroutinesApi")
    }
}