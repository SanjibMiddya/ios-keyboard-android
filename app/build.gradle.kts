import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Releases must always be signed with the SAME key, or Android refuses to update
// ("package conflicts with an existing package"). Before 1.3.0, CI signed with the
// runner's throwaway debug key, so every release had a different signature.
// The key comes from env vars (CI secrets) or a local keystore.properties file;
// with neither, builds fall back to the local debug key (fine for development only).
val keystoreProps = Properties().apply {
    val f = rootProject.file("keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
fun signingValue(env: String, prop: String): String? =
    System.getenv(env)?.takeIf { it.isNotBlank() } ?: keystoreProps.getProperty(prop)?.takeIf { it.isNotBlank() }
val releaseStorePath = signingValue("SIGNING_KEYSTORE_PATH", "storeFile")
val hasReleaseKey = releaseStorePath != null && file(releaseStorePath).exists()

// Two configurations: both runtimes are versions of the same artifact, and a single
// configuration would let Gradle's conflict resolution keep only the newest one.
val robolectricSdk34: Configuration by configurations.creating
val robolectricSdk35: Configuration by configurations.creating
val robolectricJarsDir = layout.buildDirectory.dir("robolectric-jars")
val copyRobolectricJars = tasks.register<Sync>("copyRobolectricJars") {
    from(robolectricSdk34, robolectricSdk35)
    into(robolectricJarsDir)
}

android {
    namespace = "org.iosclone.keyboard"
    compileSdk = 35

    defaultConfig {
        applicationId = "org.iosclone.keyboard"
        minSdk = 26
        targetSdk = 35
        versionCode = 26
        versionName = "1.6.3"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables {
            useSupportLibrary = true
        }
    }

    signingConfigs {
        if (hasReleaseKey) {
            create("release") {
                storeFile = file(releaseStorePath!!)
                storePassword = signingValue("SIGNING_STORE_PASSWORD", "storePassword")
                keyAlias = signingValue("SIGNING_KEY_ALIAS", "keyAlias")
                keyPassword = signingValue("SIGNING_KEY_PASSWORD", "keyPassword")
            }
        }
    }
    val appSigning = if (hasReleaseKey) signingConfigs.getByName("release") else signingConfigs.getByName("debug")

    buildTypes {
        release {
            // R8 + resource shrinking: smaller, faster-loading APK (unused Compose/Material
            // code removed). Drawables looked up by name are kept via res/raw/keep.xml.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            signingConfig = appSigning
        }
        debug {
            applicationIdSuffix = ".debug"
            isDebuggable = true
            signingConfig = appSigning
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
        freeCompilerArgs += listOf(
            "-opt-in=androidx.compose.material3.ExperimentalMaterial3Api",
            "-opt-in=kotlinx.coroutines.ExperimentalCoroutinesApi"
        )
    }

    // Keep the 34 MB emoji font uncompressed so it is memory-mapped instead of being
    // inflated into RAM every time the emoji keyboard opens.
    androidResources {
        noCompress += listOf("ttf")
    }

    // One APK per phone type (64-bit arm64 for almost every phone since 2017, 32-bit
    // armv7 for older ones): each carries only its own native libraries (Vosk, ML Kit),
    // about 9 MB less to download. The in-app updater picks the right one.
    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a")
            isUniversalApk = false
        }
    }

    // Compress native libraries in the APK (Vosk's ~10 MB .so shrinks to ~3 MB download).
    packaging {
        jniLibs { useLegacyPackaging = true }
    }

    buildFeatures {
        buildConfig = true
        compose = true
        viewBinding = true
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
        unitTests.isIncludeAndroidResources = true
        unitTests.all {
            it.systemProperty("robolectric.graphicsMode", "NATIVE")
            it.systemProperty("screenshots.dir", rootProject.file("docs/screenshots").absolutePath)
            // Optional downloads (not in the APK) are read straight from the repo in tests.
            it.systemProperty("packs.dir", rootProject.file("packs").absolutePath)
            for (k in listOf("glide.tune", "glide.report", "ac.report", "ac.tune", "pred.report", "pred.tune", "showcase.dir", "ml.report")) System.getProperty(k)?.let { v -> it.systemProperty(k, v) }
            it.maxHeapSize = "6g"
            // A fresh test JVM every 30 test classes: Robolectric keeps memory across classes,
            // and one JVM for the whole suite ran out of heap near the end.
            it.setForkEvery(30)
            // Robolectric's Android runtime comes from Gradle (cached, retried) instead of
            // being downloaded by Robolectric at test time, which flaked in CI.
            it.dependsOn(copyRobolectricJars)
            it.testLogging {
                events("failed")
                exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
                showCauses = true
            }
            it.doFirst { println("Robolectric jars: " + robolectricJarsDir.get().asFile.listFiles()?.joinToString { f -> f.name }) }
            it.systemProperty("robolectric.offline", "true")
            it.systemProperty("robolectric.dependency.dir", robolectricJarsDir.get().asFile.absolutePath)
        }
    }
}

dependencies {
    // AndroidX Core & Lifecycle
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.recyclerview:recyclerview:1.3.2")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.6")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.6")
    implementation("androidx.activity:activity-compose:1.9.2")

    // Jetpack Compose (iOS Settings clone)
    val composeBom = platform("androidx.compose:compose-bom:2024.09.02")
    implementation(composeBom)
    androidTestImplementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    debugImplementation("androidx.compose.ui:ui-tooling")
    debugImplementation("androidx.compose.ui:ui-test-manifest")

    // Offline dictation: Vosk (Apache 2.0, https://alphacephei.com/vosk)
    implementation("com.alphacephei:vosk-android:0.3.75@aar")
    implementation("net.java.dev.jna:jna:5.18.1@aar")

    // Coroutines
    // On-device translation (Google ML Kit, free; language packs download once, then offline).
    implementation("com.google.mlkit:translate:17.0.3")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.8.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")

    // Preferences & Storage
    implementation("androidx.preference:preference-ktx:1.2.1")

    // Testing
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation(composeBom)
    testImplementation("androidx.compose.ui:ui-test-junit4")
    // Desktop Vosk + JNA (with Linux natives) to test recognition on real audio in unit tests
    testImplementation("com.alphacephei:vosk:0.3.45")
    testImplementation("net.java.dev.jna:jna:5.18.1")
    // Android 14 runtime the tests run on (@Config(sdk = [34])).
    robolectricSdk34("org.robolectric:android-all-instrumented:14-robolectric-10818077-i7")
    // Android 15 runtime: Robolectric loads the app manifest against targetSdk 35.
    robolectricSdk35("org.robolectric:android-all-instrumented:15-robolectric-12650502-i7")
    testImplementation("androidx.test:core:1.6.1")
    testImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.6.1")
}
