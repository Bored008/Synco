plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.synco"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.synco"
        minSdk = 29
        targetSdk = 35
        val ciRunNumber = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 1
        versionCode = ciRunNumber
        versionName = "0.1.$ciRunNumber"

        val gitSha = System.getenv("GITHUB_SHA")
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: runCatching {
                providers.exec {
                    commandLine("git", "rev-parse", "HEAD")
                }.standardOutput.asText.get().trim()
            }.getOrDefault("")
        buildConfigField("String", "GIT_SHA", "\"$gitSha\"")
        buildConfigField(
            "String",
            "UPDATE_RELEASE_API_URL",
            "\"https://api.github.com/repos/Bored008/Synco/releases/tags/latest\"",
        )

        externalNativeBuild {
            cmake {
                cppFlags += listOf("-std=c++17", "-O3", "-Wall", "-Wextra")
                arguments += listOf("-DANDROID_STL=c++_shared")
            }
        }

        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64")
        }
    }

    signingConfigs {
        getByName("debug") {
            val ciKeystore = System.getenv("SYNCO_DEBUG_KEYSTORE_PATH")?.let { file(it) }
            if (ciKeystore != null && ciKeystore.exists()) {
                storeFile = ciKeystore
                storePassword = "android"
                keyAlias = "androiddebugkey"
                keyPassword = "android"
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
        buildConfig = true
        prefab = true
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }
}

dependencies {
    implementation(project(":shared"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(compose.material3)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.google.oboe)
    implementation(libs.zxing.core)
    implementation(libs.zxing.android.embedded)
}
