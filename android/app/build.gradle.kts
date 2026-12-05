plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "app.pokescale.scanner"
    compileSdk = 34

    defaultConfig {
        applicationId = "app.pokescale.scanner"
        minSdk = 26
        targetSdk = 34
        versionCode = 2
        versionName = "1.1.0"
    }

    val releaseKeystoreFile = file("pokescale-release.keystore")

    signingConfigs {
        if (releaseKeystoreFile.exists()) {
            create("release") {
                storeFile = releaseKeystoreFile
                storePassword = System.getenv("POKE_KEYSTORE_PASSWORD") ?: "pokescale123"
                keyAlias = System.getenv("POKE_KEY_ALIAS") ?: "pokescale"
                keyPassword = System.getenv("POKE_KEY_PASSWORD") ?: "pokescale123"
            }
        }
    }

    buildTypes {
        getByName("release") {
            isMinifyEnabled = false
            signingConfig = if (releaseKeystoreFile.exists()) {
                signingConfigs.getByName("release")
            } else {
                signingConfigs.getByName("debug")
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    lint {
        checkReleaseBuilds = false
        abortOnError = false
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
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.activity:activity-ktx:1.9.1")

    // 100% On-Device Offline OCR (Google ML Kit Bundled Latin Text Recognizer — zero cloud/LLM API calls)
    implementation("com.google.mlkit:text-recognition:16.0.1")

    // Coroutines for non-blocking frame analysis
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
}

// Automatically bundle /src/data/speciesSeed.json into Android assets when building from the hybrid repo
val syncSpeciesSeedAsset by tasks.registering {
    val repoSeed = rootProject.projectDir.resolve("../src/data/speciesSeed.json")
    val targetAssetDir = projectDir.resolve("src/main/assets")
    val targetSeed = targetAssetDir.resolve("speciesSeed.json")
    onlyIf { repoSeed.exists() && !targetSeed.exists() }
    doLast {
        targetAssetDir.mkdirs()
        repoSeed.copyTo(targetSeed, overwrite = true)
    }
}

tasks.matching { it.name == "preBuild" }.configureEach {
    dependsOn(syncSpeciesSeedAsset)
}


