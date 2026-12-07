import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.play.publisher)
}

// Release signing comes from keystore.properties (gitignored), so no key or
// password lives in the repo. Without it, release builds are left unsigned.
val keystoreProps = Properties().apply {
    val f = rootProject.file("keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

// The version is the number of commits, so every build from a new commit can
// be uploaded to Play (which refuses a version code it has seen).
val commits: Int = providers.exec {
    commandLine("git", "rev-list", "--count", "HEAD")
    isIgnoreExitValue = true
}.standardOutput.asText.map { it.trim().toIntOrNull() ?: 1 }.getOrElse(1)

android {
    namespace = "com.anishanilkumar.zugbuero"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.anishanilkumar.zugbuero"
        minSdk = 29
        targetSdk = 36
        versionCode = commits
        versionName = "0.1.$commits"
        // Who asks Transitous, as its rules want: the app, its version, and a contact.
        buildConfigField("String", "CONTACT", "\"https://anishanilkumar.com/zugbuero\"")
        // The offline timetable, built weekly by the repo's GitHub Actions job.
        buildConfigField("String", "TIMETABLE_URL", "\"https://github.com/anishanilkumar/zugbuero/releases/download/timetable/bb.sqlite.gz\"")
        buildConfigField("String", "SOURCE_URL", "\"https://github.com/anishanilkumar/zugbuero\"")
        buildConfigField("String", "PRIVACY_URL", "\"https://anishanilkumar.com/zugbuero/privacy/\"")
        buildConfigField("String", "SUPPORT_EMAIL", "\"aneesh.nl@gmail.com\"")
    }

    androidResources {
        // English and German only: the libraries' other translations stay out.
        localeFilters += listOf("en", "de")
    }

    signingConfigs {
        if (keystoreProps.isNotEmpty()) {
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
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfigs.findByName("release")?.let { signingConfig = it }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            all { it.systemProperty("roborazzi.test.record", "true") }
        }
    }
}

// Publishing to Google Play from the terminal (Gradle Play Publisher), as the
// service account play-publisher@play-publishing-517001 (Google Cloud project
// "Play publishing"; in the Play Console it may release to testing tracks and
// edit the store listing, for this app only, never production). Its JSON key is
// outside the repo: `playCredentials` in keystore.properties, else
// $PLAY_CREDENTIALS, else ~/.config/play-publisher/play-publisher.json.
//     ./gradlew publishReleaseBundle            # to internal testing
//     ./gradlew publishReleaseBundle --track alpha   # closed testing
// Release notes: src/main/play/release-notes/<lang>/default.txt. The store
// listing isn't managed from here (no publishListing): it's kept in the Console.
val playCredentials = (keystoreProps.getProperty("playCredentials")
    ?: System.getenv("PLAY_CREDENTIALS")
    ?: "${System.getProperty("user.home")}/.config/play-publisher/play-publisher.json")
play {
    serviceAccountCredentials.set(file(playCredentials))
    track.set("internal")
    defaultToAppBundles.set(true)
    releaseStatus.set(com.github.triplet.gradle.androidpublisher.ReleaseStatus.COMPLETED)
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.work.runtime)
    implementation(libs.maplibre)
    implementation(libs.okhttp)
    implementation(libs.androidx.browser)
    debugImplementation(libs.androidx.compose.ui.tooling)
    testImplementation(libs.junit)
    // Android's org.json is a stub on the JVM; unit tests need the real one.
    testImplementation(libs.json)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.compose.ui.test.junit4)
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}
