plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val buildNumber = (findProperty("orbit.build") as String?)?.toIntOrNull() ?: 1

android {
    namespace = "com.sheikh.orbit"
    compileSdk = 34
    ndkVersion = (findProperty("orbit.ndk") as String?) ?: "27.3.13750724"

    defaultConfig {
        applicationId = "com.sheikh.orbit"
        minSdk = 26
        targetSdk = 34
        versionCode = buildNumber
        versionName = "0.1.$buildNumber"
        ndk { abiFilters += ((findProperty("orbit.abis") as String?) ?: "arm64-v8a").split(",") }
        externalNativeBuild { cmake { arguments += listOf("-DANDROID_STL=c++_static") } }
    }

    signingConfigs {
        create("orbit") {
            storeFile = rootProject.file("orbit.keystore")
            storePassword = "orbit-personal"
            keyAlias = "orbit"
            keyPassword = "orbit-personal"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("orbit")
        }
        debug { signingConfig = signingConfigs.getByName("orbit") }
    }

    externalNativeBuild { cmake { path = file("src/main/cpp/CMakeLists.txt") } }

    // The PPSSPP core is opened by its path, so keep native libraries as real files.
    packaging { jniLibs { useLegacyPackaging = true } }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}
