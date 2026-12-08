import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "app.pokescale.scanner"
    compileSdk = 35

    // Auto-incrementing UTC 10-second timestamp (~179,645,000 in 2026; max 2,147,483,647 in year 2650).
    // Guarantees EVERY build — even across brand-new GitHub repos where run_number resets to 1 — has a
    // strictly higher versionCode so Android Package Installer & Google Play always offer an in-place update.
    val autoVersionCode = System.getenv("POKE_VERSION_CODE")?.toIntOrNull()
        ?: ((System.currentTimeMillis() / 10_000L).toInt())
    val safeGithubRepo = (
        System.getenv("POKE_GITHUB_REPO")?.takeIf { it.isNotBlank() }
            ?: "sportsfan986/PokeShowcaseScanner"
        )
        .trim()
        .replace(Regex("[^A-Za-z0-9_./-]"), "")
    val safeAndroidDriveClientId = (
        System.getenv("POKE_ANDROID_DRIVE_CLIENT_ID")?.takeIf { it.isNotBlank() }
            ?: "236324788978-uhd0gdang6li7j6533lefo2kb0li6ncm.apps.googleusercontent.com"
        )
        .trim()
        .replace(Regex("[^A-Za-z0-9_.-]"), "")

    // AdMob App ID & Banner Unit ID for the Google Play flavor (defaults to Google's official safe test IDs
    // until POKE_ADMOB_APP_ID and POKE_ADMOB_BANNER_UNIT_ID repository secrets are configured).
    val safeAdmobAppId = (
        System.getenv("POKE_ADMOB_APP_ID")?.takeIf { it.isNotBlank() }
            ?: "ca-app-pub-3940256099942544~3347511713"
        )
        .trim()
        .replace(Regex("[^A-Za-z0-9_~/-]"), "")
    val safeAdmobBannerUnitId = (
        System.getenv("POKE_ADMOB_BANNER_UNIT_ID")?.takeIf { it.isNotBlank() }
            ?: "ca-app-pub-3940256099942544/9214589741"
        )
        .trim()
        .replace(Regex("[^A-Za-z0-9_~/-]"), "")
    val safePlayRemoveAdsProductId = (
        System.getenv("POKE_PLAY_REMOVE_ADS_SKU")?.takeIf { it.isNotBlank() }
            ?: "remove_ads_pro"
        )
        .trim()
        .replace(Regex("[^A-Za-z0-9_.-]"), "")

    defaultConfig {
        applicationId = "app.pokescale.scanner"
        minSdk = 26
        targetSdk = 35
        versionCode = autoVersionCode
        versionName = "1.3.2"
        resValue("string", "default_github_repo", safeGithubRepo)
        resValue("string", "default_drive_android_client_id", safeAndroidDriveClientId)
    }

    flavorDimensions += "distribution"
    productFlavors {
        create("github") {
            dimension = "distribution"
        }
        create("play") {
            dimension = "distribution"
            manifestPlaceholders["admobAppId"] = safeAdmobAppId
            resValue("string", "admob_banner_unit_id", safeAdmobBannerUnitId)
            resValue("string", "play_remove_ads_product_id", safePlayRemoveAdsProductId)
        }
    }

    val releaseKeystoreFile = file("pokescale-release.keystore")
    val keystoreGeneratorScript = rootProject.projectDir.resolve("scripts/generate_deterministic_keystore.py")
    if (!releaseKeystoreFile.exists() && keystoreGeneratorScript.exists()) {
        val pythonCandidates = listOf(
            listOf("python3", keystoreGeneratorScript.absolutePath, releaseKeystoreFile.absolutePath),
            listOf("python", keystoreGeneratorScript.absolutePath, releaseKeystoreFile.absolutePath),
            listOf("py", "-3", keystoreGeneratorScript.absolutePath, releaseKeystoreFile.absolutePath)
        )
        var generated = false
        for (cmd in pythonCandidates) {
            try {
                val proc = ProcessBuilder(cmd).inheritIO().start()
                if (proc.waitFor() == 0 && releaseKeystoreFile.exists()) {
                    generated = true
                    break
                }
            } catch (_: Exception) {
                // Try next Python launcher on Windows / macOS / Linux
            }
        }
        if (!generated) {
            logger.warn("PokeScale: Could not auto-generate deterministic keystore via python3/python/openssl; release signing requires pokescale-release.keystore.")
        }
    }

    val localKeystoreProps = Properties().apply {
        val propsFile = rootProject.file("keystore.properties")
        if (propsFile.exists()) {
            propsFile.inputStream().use { load(it) }
        }
    }
    val resolvedStorePassword = localKeystoreProps.getProperty("storePassword")?.takeIf { it.isNotBlank() }
        ?: System.getenv("POKE_KEYSTORE_PASSWORD")?.takeIf { it.isNotBlank() }
        ?: "pokescale123"
    val resolvedKeyAlias = localKeystoreProps.getProperty("keyAlias")?.takeIf { it.isNotBlank() }
        ?: System.getenv("POKE_KEY_ALIAS")?.takeIf { it.isNotBlank() }
        ?: "pokescale"
    val resolvedKeyPassword = localKeystoreProps.getProperty("keyPassword")?.takeIf { it.isNotBlank() }
        ?: System.getenv("POKE_KEY_PASSWORD")?.takeIf { it.isNotBlank() }
        ?: resolvedStorePassword

    signingConfigs {
        create("release") {
            storeFile = releaseKeystoreFile
            storeType = "PKCS12"
            storePassword = resolvedStorePassword
            keyAlias = resolvedKeyAlias
            keyPassword = resolvedKeyPassword
            enableV1Signing = true
            enableV2Signing = true
            enableV3Signing = true
        }
    }

    buildTypes {
        getByName("debug") {
            // Use the same deterministic certificate locally when available so USB ADB installs
            // update in-place over GitHub Release APKs and match Google Cloud OAuth SHA-1!
            if (releaseKeystoreFile.exists()) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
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

    // Google Play flavor ONLY (keeps the GitHub release APK 100% free of ad & billing SDKs)
    "playImplementation"("com.google.android.gms:play-services-ads:23.3.0")
    "playImplementation"("com.android.billingclient:billing-ktx:7.0.0")
    "playImplementation"("com.google.android.ump:user-messaging-platform:3.1.0")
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


