plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

val novaArmVariant = (project.findProperty("novaArmVariant") as? String)
    ?.trim()
    ?.lowercase()
    ?.ifEmpty { "arm0" }
    ?: "arm0"
require(novaArmVariant in setOf("arm0", "arm1", "arm2", "arm3")) {
    "Unsupported novaArmVariant='$novaArmVariant'. Expected one of: arm0, arm1, arm2, arm3."
}

android {
    namespace = "com.nova.assistant"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.nova.assistant"
        minSdk = 28
        targetSdk = 37
        versionCode = 9
        versionName = "0.8.0-phase1d4b"

        ndk {
            // Initial target for physical pilot device (vivo V2538)
            abiFilters += "arm64-v8a"
        }

        externalNativeBuild {
            cmake {
                arguments += listOf(
                    "-DANDROID_STL=c++_shared",
                    "-DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON"
                )
            }
        }

        buildConfigField("boolean", "ENABLE_PROFILING_CONTROLS", "false")
        buildConfigField("String", "NOVA_ARM_VARIANT", "\"arm0\"")
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    ndkVersion = "30.0.16248370"

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "4.4.5"
        }
    }

    buildTypes {
        debug {
            buildConfigField("boolean", "ENABLE_PROFILING_CONTROLS", "true")
        }
        release {
            buildConfigField("boolean", "ENABLE_PROFILING_CONTROLS", "false")
            optimization {
                enable = true
            }
        }
        create("profileable") {
            initWith(getByName("release"))
            isDebuggable = false
            buildConfigField("boolean", "ENABLE_PROFILING_CONTROLS", "true")
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += listOf("release")
            optimization {
                enable = false
            }
        }
        create("profileableR8") {
            initWith(getByName("release"))
            // Only this benchmark build may opt into a non-portable backend.
            externalNativeBuild {
                cmake {
                    arguments += "-DNOVA_ARM_VARIANT=$novaArmVariant"
                }
            }
            buildConfigField("String", "NOVA_ARM_VARIANT", "\"$novaArmVariant\"")
            isDebuggable = false
            buildConfigField("boolean", "ENABLE_PROFILING_CONTROLS", "true")
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += listOf("release")
            optimization {
                enable = true
            }
        }
    }

    sourceSets {
        getByName("profileableR8") {
            manifest.srcFile("src/profileable/AndroidManifest.xml")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)

    debugImplementation(libs.androidx.compose.ui.tooling)
    debugImplementation(libs.androidx.compose.ui.test.manifest)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)

    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
}
