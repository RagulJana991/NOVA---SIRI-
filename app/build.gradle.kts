plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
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
        versionCode = 3
        versionName = "0.2.1-phase1b1"

        buildConfigField("boolean", "ENABLE_PROFILING_CONTROLS", "false")
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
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
