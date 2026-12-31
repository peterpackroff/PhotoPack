import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}

// The upload key for Google Play comes from the environment (GitHub secrets in android-play.yml); it is never in
// the repository. Without it a release build is simply unsigned, and the debug build is as before.
val uploadKeystore: String? = System.getenv("PHOTOPACK_KEYSTORE_FILE")

android {
    namespace = "io.github.vandmollevej.photopack.android"
    compileSdk = 36
    defaultConfig {
        applicationId = "io.github.vandmollevej.photopack"
        minSdk = 26
        targetSdk = 36
        // Google Play wants a higher number for every upload.
        versionCode = System.getenv("PHOTOPACK_VERSION_CODE")?.toInt() ?: 1
        // Releases get their number from scripts/tag-release.mjs.
        versionName = System.getenv("PHOTOPACK_VERSION") ?: "0.0.0-dev"
    }
    buildTypes {
        getByName("release") {
            // Keeps the bundle small: unused code and resources are left out.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android.txt"), "proguard-rules.pro")
        }
    }
    if (uploadKeystore != null) {
        signingConfigs {
            create("release") {
                storeFile = file(uploadKeystore)
                storeType = "pkcs12"
                storePassword = System.getenv("PHOTOPACK_KEYSTORE_PASSWORD")
                keyAlias = "upload"
                keyPassword = System.getenv("PHOTOPACK_KEYSTORE_PASSWORD")
            }
        }
        buildTypes {
            getByName("release") { signingConfig = signingConfigs.getByName("release") }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation(project(":shared"))
    implementation("androidx.activity:activity-compose:1.10.1")
    // The widgets are drawn by a worker, with the same version as in the shared module.
    implementation("androidx.work:work-runtime-ktx:2.10.5")
}
