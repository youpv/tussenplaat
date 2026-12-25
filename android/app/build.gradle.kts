import java.util.Properties

plugins {
    id("com.android.application") version "9.5.3"
}

// The release key lives outside the repository. Without it a release build
// stays unsigned and everything else works as usual.
val signing = file(providers.environmentVariable("TUSSENPLAAT_SIGNING").orNull
    ?: "${System.getProperty("user.home")}/.config/tussenplaat/signing.properties")

android {
    namespace = "nl.youp.radio"
    compileSdk = 37
    ndkVersion = "27.1.12297006"
    defaultConfig {
        // Published. A different id is a different app to Android.
        applicationId = "dev.youp.tussenplaat"
        minSdk = 28
        targetSdk = 37
        versionCode = 15
        versionName = "0.10.1"
        ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
    }
    buildFeatures.buildConfig = true
    if (signing.isFile) signingConfigs.create("release") {
        val values = Properties().apply { signing.inputStream().use(::load) }
        storeFile = file(values.getProperty("storeFile"))
        storePassword = values.getProperty("storePassword")
        keyAlias = values.getProperty("keyAlias")
        keyPassword = values.getProperty("keyPassword")
    }
    buildTypes {
        // A development build sits next to the released app.
        debug { applicationIdSuffix = ".debug" }
        release { signingConfig = signingConfigs.findByName("release") }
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
