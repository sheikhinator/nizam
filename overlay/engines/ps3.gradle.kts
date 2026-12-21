// PS3 test mode: ARMSX3 (RPCS3 for Android) as a library module of PSP 2.0.
// Native code (libarmsx3-core.so, the JNI glue, ANGLE) and assets come from the
// matching ARMSX3 release APK. Its self-updater and Discord parts are left out.
plugins {
	id("com.android.library")
	id("org.jetbrains.kotlin.plugin.compose")
	id("org.jetbrains.kotlin.plugin.serialization")
}

android {
	namespace = "com.armsx2"
	compileSdk = 37
	defaultConfig {
		minSdk = 33
		consumerProguardFiles("consumer-rules.pro")
		ndk { abiFilters.add("arm64-v8a") }
		buildConfigField("boolean", "STORAGE_ALL_FILES", "true")
		buildConfigField("boolean", "IN_APP_UPDATER", "false")
		buildConfigField("boolean", "NEEDS_DOTPROD", (project.findProperty("psp2.ps3NeedsDotprod") ?: "false").toString())
		buildConfigField("String", "DISCORD_AUTH_SCHEME", "\"\"")
		buildConfigField("String", "VERSION_NAME", "\"@PS3_VERSION_NAME@\"")
		buildConfigField("int", "VERSION_CODE", "@PS3_VERSION_CODE@")
		manifestPlaceholders["discordAuthScheme"] = "discord-psp2-unused"
	}
	buildFeatures {
		buildConfig = true
		compose = true
		viewBinding = true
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
	implementation("androidx.browser:browser:1.8.0")
	implementation("androidx.core:core-ktx:1.19.0")
	implementation("androidx.appcompat:appcompat:1.7.1")
	implementation("com.google.android.material:material:1.14.0")
	implementation("androidx.activity:activity-compose:1.13.0")
	implementation(platform("androidx.compose:compose-bom:2026.06.01"))
	implementation("androidx.compose.material3:material3")
	implementation("br.com.devsrsouza.compose.icons:font-awesome:1.1.1")
	implementation("br.com.devsrsouza.compose.icons:line-awesome:1.1.1")
	implementation("org.jetbrains.kotlin:kotlin-reflect:2.3.10")
	implementation("androidx.compose.ui:ui-tooling-preview:1.11.4")
	implementation("androidx.compose.foundation:foundation:1.11.4")
	implementation("androidx.documentfile:documentfile:1.1.0")
	implementation("io.coil-kt:coil-compose:2.7.0")
	implementation("io.coil-kt:coil-gif:2.7.0")
	implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.11.0")
	implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.0")
	implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
	implementation("io.getstream:stream-webrtc-android:1.3.10")
}
