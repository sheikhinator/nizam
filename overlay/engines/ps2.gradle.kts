// PS2 mode: PSX2 (PCSX2 for ARM64) as a library module of PSP 2.0.
// Native code (libemucore.so) and assets come from the matching PSX2 release APK.
plugins {
	id("com.android.library")
	id("org.jetbrains.kotlin.plugin.compose")
}

android {
	namespace = "com.izzy2lost.psx2"
	compileSdk = 37
	defaultConfig {
		minSdk = 33
		consumerProguardFiles("consumer-rules.pro")
		ndk { abiFilters.add("arm64-v8a") }
		buildConfigField("String", "APPLICATION_ID", "\"com.sheikh.psp2\"")
	}
	buildFeatures {
		buildConfig = true
		compose = true
	}
	compileOptions {
		sourceCompatibility = JavaVersion.VERSION_21
		targetCompatibility = JavaVersion.VERSION_21
		isCoreLibraryDesugaringEnabled = true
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
	coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.0.4")
	implementation("androidx.appcompat:appcompat:1.7.1")
	implementation("com.google.android.material:material:1.14.0")
	implementation("androidx.constraintlayout:constraintlayout:2.2.1")
	implementation("androidx.documentfile:documentfile:1.1.0")
	implementation("androidx.recyclerview:recyclerview:1.4.0")
	implementation("androidx.viewpager2:viewpager2:1.1.0")
	implementation("androidx.activity:activity:1.13.0")
	implementation("androidx.core:core-ktx:1.19.0")
	implementation("androidx.work:work-runtime:2.11.2")
	implementation("com.github.bumptech.glide:glide:4.16.0")
	annotationProcessor("com.github.bumptech.glide:compiler:4.16.0")
	implementation(platform("androidx.compose:compose-bom:2026.09.00"))
	implementation("androidx.compose.material3:material3")
	implementation("androidx.compose.ui:ui-tooling-preview")
}
