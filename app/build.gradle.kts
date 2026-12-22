import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Release signing reads keystore.properties at the repo root (git-ignored).
// Without it, release builds come out unsigned. On GitHub, the workflow
// writes it from the repository's secrets (see .github/workflows/build-apk.yml).
val keystoreProps = Properties().apply {
    val f = rootProject.file("keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

android {
    namespace = "io.github.sahilkoditkar.instadm"
    compileSdk = 36

    defaultConfig {
        applicationId = "io.github.sahilkoditkar.instadm"
        minSdk = 26
        targetSdk = 36
        // Minutes since 1970: every build is newer than the last, whether it
        // was built on GitHub or locally, so each one installs as an update.
        versionCode = (System.currentTimeMillis() / 60_000).toInt()
        versionName = "1.0." + (System.getenv("GITHUB_RUN_NUMBER") ?: "local")
    }

    signingConfigs {
        if (keystoreProps.getProperty("storeFile") != null) {
            create("release") {
                storeFile = rootProject.file(keystoreProps.getProperty("storeFile"))
                storePassword = keystoreProps.getProperty("storePassword")
                keyAlias = keystoreProps.getProperty("keyAlias")
                keyPassword = keystoreProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            signingConfig = signingConfigs.findByName("release")
            // Smaller download, less code to load at start. Nothing here is
            // found by name at run time, so the default rules are enough.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
        }
    }

    testOptions {
        // Robolectric draws the real screens in unit tests (see ui/ tests).
        unitTests.isIncludeAndroidResources = true
        unitTests.all {
            it.maxHeapSize = "3g"
            // SHOTS=/some/dir ./gradlew testDebugUnitTest --tests '*ScreensTest' saves them as pictures.
            it.systemProperty("shots", System.getenv("SHOTS") ?: "")
            it.inputs.property("shots", System.getenv("SHOTS") ?: "")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.12.0")
    implementation("androidx.appcompat:appcompat:1.6.1")
    implementation("androidx.activity:activity-ktx:1.8.2")
    implementation("androidx.webkit:webkit:1.8.0")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.14.1")
    // Android's built-in org.json is a stub in local unit tests; use the real one.
    testImplementation("org.json:json:20240303")
}
