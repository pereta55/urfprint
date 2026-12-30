import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Two variants that can be installed side by side:
// - release: published on GitHub, built and signed there by .github/workflows/release.yml, with the
//   key in the RELEASE_* environment variables. Built elsewhere, it's unsigned.
// - local: for the developer's own phone, signed with the key in android/key.properties, if any.
val keyProperties = Properties().apply {
    val file = rootProject.file("key.properties")
    if (file.exists()) file.inputStream().use { load(it) }
}

android {
    namespace = "dev.urfprint.android"
    compileSdk = 35

    defaultConfig {
        applicationId = "dev.urfprint.android"
        minSdk = 24
        targetSdk = 35
        versionCode = 4
        versionName = "0.2.1"
    }

    // Reuse the pure-JVM URF/IPP codec from ../core without a composite build.
    sourceSets {
        getByName("main") {
            java.srcDir(file("../../core/src/main/kotlin"))
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    signingConfigs {
        System.getenv("RELEASE_KEYSTORE")?.let {
            create("release") {
                storeFile = file(it)
                storePassword = System.getenv("RELEASE_PASSWORD")
                keyAlias = System.getenv("RELEASE_KEY_ALIAS")
                keyPassword = System.getenv("RELEASE_PASSWORD")
            }
        }
        if (!keyProperties.isEmpty) {
            create("local") {
                storeFile = file(keyProperties.getProperty("storeFile"))
                storePassword = keyProperties.getProperty("storePassword")
                keyAlias = keyProperties.getProperty("keyAlias")
                keyPassword = keyProperties.getProperty("keyPassword")
            }
        }
    }
    buildTypes {
        release {
            signingConfig = signingConfigs.findByName("release")
            isMinifyEnabled = false
        }
        create("local") {
            initWith(getByName("release"))
            signingConfig = signingConfigs.findByName("local")
            applicationIdSuffix = ".local"
            versionNameSuffix = "-local"
            matchingFallbacks += "release"
        }
    }
}

dependencies {
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
}
