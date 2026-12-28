import java.io.FileInputStream
import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Release signing is driven by a keystore.properties file or environment
// variables, both for a build on your own computer: the workflows set
// neither, and a job of its own signs what they build (sign-android.yml).
// When neither is present, the release build falls back to the debug key so
// the normal sideload APK build keeps working without any secrets.
val keystorePropsFile = rootProject.file("keystore.properties")
val keystoreProps = Properties().apply {
    if (keystorePropsFile.exists()) load(FileInputStream(keystorePropsFile))
}

fun signingValue(propKey: String, envKey: String): String? =
    keystoreProps.getProperty(propKey) ?: System.getenv(envKey)

val releaseStoreFilePath = signingValue("storeFile", "MEETILY_KEYSTORE_FILE")
val hasReleaseKeystore = releaseStoreFilePath != null &&
    rootProject.file(releaseStoreFilePath).exists()

// The processor types Recap's engines are built for: phones are arm64-v8a,
// emulators x86_64.
val engineAbis = listOf("arm64-v8a", "x86_64")

// Whether this run builds the Play bundle: the release workflow says so with
// -PuncompressedNativeLibs, `gradlew bundleRelease` and Android Studio by the
// task they run. Three settings below differ between the bundle and the
// sideload APKs, so each gets a Gradle run of its own (release-android.yml).
val playBundle = project.hasProperty("uncompressedNativeLibs") ||
    gradle.startParameter.taskNames.any { it.substringAfterLast(':').startsWith("bundle") }

android {
    namespace = "com.meetily.mobile"
    compileSdk = 36
    ndkVersion = "27.0.12077973"

    defaultConfig {
        applicationId = "com.recap.mobile"
        minSdk = 26
        // Android 16 at 36: edge-to-edge can no longer be opted out of,
        // predictive back is on (back goes only through
        // OnBackPressedDispatcher here), and screenOrientation is ignored on
        // displays 600dp and wider (see RecordingStartStage).
        targetSdk = 36
        versionCode = 122
        versionName = "3.25.0-beta3"
        // The commit a CI build is made from, named after the version in crash,
        // bug and AI reports (diag/BuildStamp.kt): two builds can carry the
        // same version. Empty without GITHUB_SHA, as in a local build.
        resValue(
            "string",
            "build_commit",
            System.getenv("GITHUB_SHA")
                ?.takeIf { it.matches(Regex("[0-9a-fA-F]{40}")) }?.take(7).orEmpty()
        )

        // The sideload APKs take their processor types from splits.abi below,
        // beside which AGP allows no ndk.abiFilters. The Play bundle is built
        // without splits and names them here. That also leaves out the 32-bit
        // libraries ML Kit brings: with those in the bundle, Play would offer
        // Recap to 32-bit phones, which it has no engine for.
        if (playBundle) {
            ndk {
                abiFilters += engineAbis
            }
        }
        externalNativeBuild {
            cmake {
                arguments += listOf("-DCMAKE_BUILD_TYPE=Release")
                // CI: a pre-fetched, MD5-checked KleidiAI tree (see the workflows).
                // Without the property, ggml downloads it itself (URL + MD5 pinned).
                (project.findProperty("kleidiaiSourceDir") as String?)?.let {
                    arguments += "-DFETCHCONTENT_SOURCE_DIR_KLEIDIAI=$it"
                }
                // Only the JNI library (whisper.cpp, llama.cpp and their one
                // ggml), as :native-v82 does for its build. The fetched
                // projects define targets this app never links (whisper.cpp's
                // `parakeet` library, llama.cpp's vendor libraries); naming
                // ours keeps them out of the build.
                targets += listOf("meetily_native")
            }
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    // The onnxruntime + sherpa-onnx native libs are large (~24 MB/ABI), so a
    // universal APK balloons past sideload-friendly sizes. Ship one APK per
    // ABI instead (phones = arm64-v8a, emulators = x86_64) and compress the
    // native libs inside the APK. Play releases use the AAB, which Play splits
    // by ABI itself, and which AGP cannot build beside these splits: with
    // resource shrinking on, 8.9 and later stop at "Sequence contains more
    // than one matching element" (issuetracker 402800800, closed as intended).
    splits {
        abi {
            isEnable = !playBundle
            reset()
            include(*engineAbis.toTypedArray())
            isUniversalApk = false
        }
    }

    packaging {
        jniLibs {
            // Compressed native libs keep the sideload APK small, at the cost
            // of extracting them to disk at install: a compressed AND an
            // extracted copy for the life of the install. In the AAB that buys
            // nothing (Play compresses the download anyway), so the Play
            // bundle keeps them uncompressed and loads them straight from the
            // APK. Every .so here is linked for 16 KB pages, which that path
            // requires on Android 15.
            useLegacyPackaging = !playBundle
            // The sherpa-onnx tarball also carries its C and C++ API
            // libraries (~4.8 MB per ABI). Only its JNI library and
            // onnxruntime are ever loaded; fetch_sherpa_libs.sh no longer
            // copies the others, and this drops them from jniLibs folders
            // filled by an older copy of the script.
            excludes += setOf(
                "**/libsherpa-onnx-c-api.so",
                "**/libsherpa-onnx-cxx-api.so"
            )
        }
    }

    signingConfigs {
        if (hasReleaseKeystore) {
            create("release") {
                storeFile = rootProject.file(releaseStoreFilePath!!)
                storePassword = signingValue("storePassword", "MEETILY_KEYSTORE_PASSWORD")
                keyAlias = signingValue("keyAlias", "MEETILY_KEY_ALIAS")
                keyPassword = signingValue("keyPassword", "MEETILY_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            // R8 shrinks and optimises the dex (appcompat, material and the
            // ML Kit / play-services classes otherwise ship whole). Names are
            // kept (-dontobfuscate in proguard-rules.pro) so CrashLog stack
            // traces stay readable without a mapping file; the JNI-facing
            // keep rules are there too.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            // Pack native symbol tables into the AAB so Play's Android
            // Vitals can symbolicate crashes in the whisper/llama/sherpa
            // .so files instead of showing raw addresses.
            ndk {
                debugSymbolLevel = "SYMBOL_TABLE"
            }
            // Use the real upload key when a keystore is configured (release
            // workflow); otherwise fall back to the debug key so the normal
            // sideload APK build stays green without any secrets.
            signingConfig = if (hasReleaseKeystore) {
                signingConfigs.getByName("release")
            } else {
                signingConfigs.getByName("debug")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    // Per-app language (Android 13+) comes from the hand-written
    // res/xml/locale_config.xml, not from androidResources.generateLocaleConfig.
    // From AGP 8.8 the generated list carries android:defaultLocale (read from
    // res/resources.properties), and that attribute crashes Android 15 and
    // some Android 16 builds at every activity launch for a user whose system
    // languages are all ones the app lacks (issuetracker b/399131926; AGP
    // only stops writing it in 9.0.0-beta04). LocaleConfigTest keeps the
    // generation off until then. A translation adds its <locale> to that file
    // along with its values-xx folder, and its qualifier to localeFilters.
    androidResources {
        // The languages the app is written in, and no others. AndroidX,
        // Material and the Play services libraries bring their own few texts
        // in about 90 languages: over 1 MB of resource table, for a screen
        // reader or a dialog that switched language inside an English app.
        // A translation adds its values-xx qualifier (LocaleConfigTest).
        localeFilters += listOf("en")
    }
}

dependencies {
    // 1.17 is the newest core built against compileSdk 36 (1.18 moved to
    // 36.1, which needs AGP 8.13). It needs Kotlin Gradle Plugin 2.0+.
    implementation("androidx.core:core-ktx:1.17.0")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.constraintlayout:constraintlayout:2.1.4")
    implementation("androidx.recyclerview:recyclerview:1.3.2")
    implementation("androidx.biometric:biometric:1.1.0")
    // Hands the Baseline Profile (src/main/baseline-prof.txt, merged with the
    // AndroidX libraries' own) to ART on the first run of a sideloaded
    // install, which ART then compiles at its next background optimisation;
    // Play installs it with the app itself. AndroidX brings 1.3.1 transitively,
    // which does not install profiles on Android 15 (API 35) and later; 1.4.0
    // added that. Its manifest entries (an androidx.startup initializer, and
    // a receiver guarded by the DUMP permission, so adb can reach it and
    // other apps cannot) merge in on their own.
    implementation("androidx.profileinstaller:profileinstaller:1.4.1")
    // Bundled on-device Latin OCR for whiteboard/photo text. Photos stay on
    // the phone, but ML Kit sends Google diagnostics (see PhotoOcr and the
    // privacy policy).
    implementation("com.google.mlkit:text-recognition:16.0.1")
    // The armv8.2-a+dotprod+fp16 build of the JNI library
    // (libmeetily_native_v82.so), chosen at runtime by NativeEngines. Native
    // code only.
    implementation(project(":native-v82"))

    testImplementation("junit:junit:4.13.2")
    // Android's own org.json code for JVM unit tests: the android.jar
    // mockable stubs throw "Stub!" for JSONObject/JSONArray otherwise, and
    // the library published as org.json:json reads and refuses other text
    // than a phone does (JsonLibraryTest).
    testImplementation("com.vaadin.external.google:android-json:0.0.20131108.vaadin1")
}
