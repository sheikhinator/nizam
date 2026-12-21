// Vita mode: Vita3K's Android front end as a library module of PSP 2.0.
// Native code (libVita3K.so) and assets come from the matching Vita3K release APK.
plugins {
	id("com.android.library")
	id("org.jetbrains.kotlin.plugin.compose")
}

android {
	namespace = "org.vita3k.emulator"
	compileSdk = 37
	defaultConfig {
		minSdk = 33
		consumerProguardFiles("consumer-rules.pro")
		ndk { abiFilters.add("arm64-v8a") }
	}
	buildFeatures {
		buildConfig = true
		compose = true
	}
	compileOptions {
		sourceCompatibility = JavaVersion.VERSION_17
		targetCompatibility = JavaVersion.VERSION_17
	}
	sourceSets {
		getByName("main") {
			assets.directories.add("apkassets")
		}
	}
	buildTypes {
		create("optimized") { matchingFallbacks.add("release") }
	}
	lint {
		abortOnError = false
		checkReleaseBuilds = false
	}
}

dependencies {
	implementation("androidx.appcompat:appcompat:1.7.1")
	implementation("androidx.core:core:1.15.0")
	implementation("androidx.core:core-google-shortcuts:1.1.0")
	implementation("com.google.android.material:material:1.14.0")
	implementation("androidx.constraintlayout:constraintlayout:2.2.1")
	implementation("com.getkeepsafe.relinker:relinker:1.4.5")
	implementation(platform("androidx.compose:compose-bom:2026.06.01"))
	implementation("androidx.compose.ui:ui")
	implementation("androidx.compose.material3:material3")
	implementation("androidx.compose.material:material-icons-extended")
	implementation("androidx.compose.ui:ui-tooling-preview")
	implementation("androidx.activity:activity-compose:1.13.0")
	implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.11.0")
	implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.0")
	implementation("androidx.navigation:navigation-compose:2.8.5")
	implementation("io.coil-kt:coil-compose:2.7.0")
	implementation("androidx.documentfile:documentfile:1.1.0")
}
