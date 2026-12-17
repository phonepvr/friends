plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
}

android {
    namespace = "com.phonepvr.friends"
    // Google Play requires new apps and updates to target Android 16 (API 36)
    // since 2026-08-31. Unit tests still run on SDK 35: see
    // src/test/resources/robolectric.properties.
    compileSdk = 36

    defaultConfig {
        applicationId = "com.phonepvr.friends"
        minSdk = 26
        targetSdk = 36

        // ── Release identity (the F-Droid channel) ──────────────────────────
        // F-Droid builds the tagged source with NO environment set, so it ships
        // exactly these literals. They are ALSO what F-Droid's metadata scanner
        // reads to detect new releases (UpdateCheckMode: Tags), so they MUST stay
        // plain literals here — `versionCode = <int>` and `versionName = "<str>"`.
        // Moving them into a variable or a getenv/`?:` expression makes F-Droid's
        // parser report no version and breaks auto-update. Bump BOTH for every
        // F-Droid release, commit, then tag vX.Y.Z matching versionName;
        // versionCode must increase by at least 1 each release and must NEVER go
        // down. It starts at 30000 from 1.1.1 because devices exist that run a CI
        // test build from before dev builds got their own id (versionCode up to
        // 21801), and Android only installs a higher versionCode over an installed
        // one. See RELEASING.md.
        versionCode = 30005
        versionName = "1.1.6"

        // CI experimentation overrides the literals above via env (APP_VERSION_CODE
        // / APP_VERSION_NAME, derived from github.run_number) so every branch build
        // installs as a distinct version on a dev device. These run AFTER the
        // literals, so the literals stay the value F-Droid reads. Such builds are
        // signed with our key and never reach F-Droid.
        System.getenv("APP_VERSION_CODE")?.toIntOrNull()?.let { versionCode = it }
        System.getenv("APP_VERSION_NAME")?.let { versionName = it }
    }

    signingConfigs {
        getByName("debug") {
            // Stable signing uses a keystore supplied by CI secrets so each
            // build installs as an update of the previous one. When secrets
            // are absent (initial bring-up, local dev), fall back to AGP's
            // auto-generated debug key. See SIGNING.md.
            val keystorePath = System.getenv("SIGNING_KEYSTORE_PATH")
            val storePass = System.getenv("SIGNING_STORE_PASSWORD")
            val alias = System.getenv("SIGNING_KEY_ALIAS")
            val keyPass = System.getenv("SIGNING_KEY_PASSWORD")
            if (!keystorePath.isNullOrBlank() &&
                !storePass.isNullOrBlank() &&
                !alias.isNullOrBlank() &&
                !keyPass.isNullOrBlank() &&
                file(keystorePath).exists()
            ) {
                storeFile = file(keystorePath)
                storePassword = storePass
                keyAlias = alias
                keyPassword = keyPass
            }
        }
        create("release") {
            // The release variant signs with the SAME CI keystore as debug. On
            // F-Droid's build servers the SIGNING_* secrets are absent, so no
            // keystore is applied and assembleRelease stays UNSIGNED there — which
            // is exactly what reproducible builds needs: F-Droid builds the same
            // source, byte-compares it to our signed APK (Binaries /
            // AllowedAPKSigningKeys in the fdroiddata recipe), then ships OUR
            // signature. See SIGNING.md / RELEASING.md.
            val keystorePath = System.getenv("SIGNING_KEYSTORE_PATH")
            val storePass = System.getenv("SIGNING_STORE_PASSWORD")
            val alias = System.getenv("SIGNING_KEY_ALIAS")
            val keyPass = System.getenv("SIGNING_KEY_PASSWORD")
            if (!keystorePath.isNullOrBlank() &&
                !storePass.isNullOrBlank() &&
                !alias.isNullOrBlank() &&
                !keyPass.isNullOrBlank() &&
                file(keystorePath).exists()
            ) {
                storeFile = file(keystorePath)
                storePassword = storePass
                keyAlias = alias
                keyPassword = keyPass
            }
        }
    }

    buildTypes {
        getByName("debug") {
            // CI publishes the DEBUG APK to GitHub Releases for on-device testing,
            // with versionCode = run_number * 100. Under the real application id
            // those test builds out-rank every tagged release (versionCode 2, 3, …),
            // so Android refuses to install a release over one ("App not installed")
            // and F-Droid can never update it. A separate id keeps the two apart:
            // test builds install NEXT TO the real app with their own data, and the
            // release (what F-Droid builds) keeps com.phonepvr.friends untouched.
            applicationIdSuffix = ".dev"
        }
        getByName("release") {
            // Sign the release with our key only when the keystore is present
            // (our CI / local release builds). The guard is on the ENV VAR, not on
            // the signing-config object: F-Droid strips signing configs before it
            // builds — it deletes the whole `signingConfigs { }` block AND the
            // `signingConfig = …` line — leaving an empty guard and an UNSIGNED
            // release, which is exactly what its reproducible build needs.
            // Referencing signingConfigs.getByName("release") on any line that
            // SURVIVES the strip would crash F-Droid's build with
            // "SigningConfig with name 'release' not found". minify stays OFF.
            if (!System.getenv("SIGNING_KEYSTORE_PATH").isNullOrBlank()) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }

    // Reproducible builds: omit AGP's dependency-metadata block (a Google-signed,
    // non-reproducible blob) from the APK so F-Droid's build byte-matches ours.
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
        // VERSION_NAME is surfaced in Settings so the user can see which
        // build they're on and tap straight to the releases page.
        buildConfig = true
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
        }
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.activity.compose)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.ui.tooling.preview)
    implementation(libs.androidx.material3)
    implementation(libs.androidx.material.icons.core)
    // Many of the icons referenced from contact / dialer / in-call screens
    // (PersonAdd, Contacts, Cake, CalendarMonth, Business, Notes, etc.) live
    // outside the curated -core set, so the extended catalogue is pulled in.
    implementation(libs.androidx.material.icons.extended)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.hilt.navigation.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.process)
    debugImplementation(libs.androidx.ui.tooling)

    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)

    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.androidx.glance.appwidget)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.biometric)
    implementation(libs.androidx.fragment)
    implementation(libs.coil.compose)
    // Installs the bundled baseline profile on first run and lets the Play
    // Store apply cloud profiles, improving cold-start / first-frame jank.
    // The profile itself is generated separately on a device/emulator via
    // ./gradlew :app:generateBaselineProfile.
    implementation(libs.androidx.profileinstaller)

    testImplementation(libs.junit)
    testImplementation(libs.sqlite.jdbc)
    testImplementation(libs.robolectric)
    // Compose UI tests on the JVM. Test-only, so neither APK changes. The empty
    // activity createComposeRule() launches is registered by each test with
    // Robolectric, rather than shipping ui-test-manifest in debug builds.
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.ui.test.junit4)
}
