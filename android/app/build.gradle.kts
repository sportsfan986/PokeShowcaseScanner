plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "app.pokescale.scanner"
    compileSdk = 34

    // Auto-incrementing UTC 10-second timestamp (~179,645,000 in 2026; max 2,147,483,647 in year 2650).
    // Guarantees EVERY build — even across brand-new GitHub repos where run_number resets to 1 — has a
    // strictly higher versionCode so Android Package Installer always offers an in-place "Update".
    val autoVersionCode = System.getenv("POKE_VERSION_CODE")?.toIntOrNull()
        ?: ((System.currentTimeMillis() / 10_000L).toInt())
    val safeGithubRepo = (System.getenv("POKE_GITHUB_REPO") ?: "")
        .trim()
        .replace(Regex("[^A-Za-z0-9_./-]"), "")
    val safeAndroidDriveClientId = (
        System.getenv("POKE_ANDROID_DRIVE_CLIENT_ID")?.takeIf { it.isNotBlank() }
            ?: "236324788978-uhd0gdang6li7j6533lefo2kb0li6ncm.apps.googleusercontent.com"
        )
        .trim()
        .replace(Regex("[^A-Za-z0-9_.-]"), "")

    defaultConfig {
        applicationId = "app.pokescale.scanner"
        minSdk = 26
        targetSdk = 34
        versionCode = autoVersionCode
        versionName = "1.2.19"
        resValue("string", "default_github_repo", safeGithubRepo)
        resValue("string", "default_drive_android_client_id", safeAndroidDriveClientId)
    }

    val releaseKeystoreFile = file("pokescale-release.keystore")
    val keystoreGeneratorScript = rootProject.projectDir.resolve("scripts/generate_deterministic_keystore.py")
    if (!releaseKeystoreFile.exists() && keystoreGeneratorScript.exists()) {
        val proc = ProcessBuilder(
            "python3",
            keystoreGeneratorScript.absolutePath,
            releaseKeystoreFile.absolutePath
        ).inheritIO().start()
        val exitCode = proc.waitFor()
        check(exitCode == 0) {
            "Failed to generate deterministic release keystore (exit $exitCode)"
        }
    }

    signingConfigs {
        create("release") {
            storeFile = releaseKeystoreFile
            storeType = "PKCS12"
            storePassword = System.getenv("POKE_KEYSTORE_PASSWORD") ?: "pokescale123"
            keyAlias = System.getenv("POKE_KEY_ALIAS") ?: "pokescale"
            keyPassword = System.getenv("POKE_KEY_PASSWORD") ?: "pokescale123"
            enableV1Signing = true
            enableV2Signing = true
            enableV3Signing = true
        }
    }

    buildTypes {
        getByName("release") {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("release")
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

    // Native in-app Google Drive bottom-sheet authorization (Identity.getAuthorizationClient, drive.file scope only)
    implementation("com.google.android.gms:play-services-auth:21.2.0")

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
    onlyIf { repoSeed.exists() }
    doLast {
        targetAssetDir.mkdirs()
        repoSeed.copyTo(targetSeed, overwrite = true)
    }
}

tasks.matching { it.name == "preBuild" }.configureEach {
    dependsOn(syncSpeciesSeedAsset)
}


