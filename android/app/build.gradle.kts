plugins {
    id("com.android.application") version "9.5.3"
}

android {
    namespace = "nl.youp.radio"
    compileSdk = 37
    ndkVersion = "27.1.12297006"
    defaultConfig {
        applicationId = "nl.youp.radio"
        minSdk = 28
        targetSdk = 37
        versionCode = 10
        versionName = "0.8.1"
        ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
    }
    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }
    sourceSets["main"].assets.directories.add("../../assets/music")
    if (providers.gradleProperty("radioReplay").isPresent) {
        sourceSets["test"].kotlin.srcDir("src/replay/kotlin")
    }
    testOptions.unitTests.isIncludeAndroidResources = true
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation("androidx.activity:activity:1.13.1")
    implementation("androidx.media3:media3-session:1.11.1")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.18.1")
}
