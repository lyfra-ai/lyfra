import java.util.Properties

/**
 * Release signing key, never in the repo. In order: -PsigningProps=<file>, then the SIGNING_* environment
 * variables (CI), then ~/.lyfra/signing.properties. Without any of them contributors get the debug key,
 * unless -PrequireReleaseKey=true (public releases), which fails the build instead.
 */
val signingProps = Properties().apply {
    val f = (project.findProperty("signingProps") as String?)?.let(::File)
        ?: File(System.getProperty("user.home"), ".lyfra/signing.properties")
    val env = System.getenv()
    if (env["SIGNING_STORE_FILE"] != null && project.findProperty("signingProps") == null) {
        setProperty("storeFile", env["SIGNING_STORE_FILE"]); setProperty("storePassword", env["SIGNING_STORE_PASSWORD"] ?: "")
        setProperty("keyAlias", env["SIGNING_KEY_ALIAS"] ?: ""); setProperty("keyPassword", env["SIGNING_KEY_PASSWORD"] ?: env["SIGNING_STORE_PASSWORD"] ?: "")
    } else if (f.exists()) f.inputStream().use { load(it) }
}
if (project.findProperty("requireReleaseKey") == "true" && signingProps.getProperty("storeFile") == null) {
    throw GradleException("requireReleaseKey: no release signing key configured (SIGNING_* env vars or -PsigningProps)")
}

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
}

android {
    namespace = "app.lyfra"
    compileSdk = 36

    defaultConfig {
        applicationId = "app.lyfra"
        minSdk = 29
        targetSdk = 35
        // Release builds pass both (0.5.3 -> 5003, see tools/release.sh); the self-updater compares the code.
        versionCode = (project.findProperty("versionCode") as String?)?.toInt() ?: 1
        versionName = (project.findProperty("versionName") as String?) ?: "0.0.0-dev"
        // Phones are arm64; other ABIs only add ~14 MB of SQLCipher libraries.
        ndk { abiFilters += listOf("arm64-v8a") }
        // Where the Feedback page sends to. Only when set on purpose (-PfeedbackUrl or the FEEDBACK_URL env var):
        // no relay address is ever built into the app by default. Empty = feedback goes to the relay the
        // person set up themselves.
        val feedbackUrl = (project.findProperty("feedbackUrl") as String?) ?: System.getenv("FEEDBACK_URL") ?: ""
        buildConfigField("String", "FEEDBACK_URL", "\"${feedbackUrl.trimEnd('/')}\"")
        // The free 2-week trial relay offered next to "your own relay". Only when set on purpose (-PtrialUrl or the
        // TRIAL_URL env var); empty = the app never mentions a trial and knows no relay but the one the person types.
        val trialUrl = (project.findProperty("trialUrl") as String?) ?: System.getenv("TRIAL_URL") ?: ""
        require(trialUrl.isEmpty() || trialUrl.startsWith("https://")) { "trialUrl must be https" }
        buildConfigField("String", "TRIAL_URL", "\"${trialUrl.trimEnd('/')}\"")
        // Public builds update from this repository's GitHub Releases (owner/name; set by the release workflow).
        // Empty in your own builds, which update from your relay only.
        val updateRepo = (project.findProperty("updateRepo") as String?) ?: System.getenv("UPDATE_REPO") ?: ""
        require(updateRepo.isEmpty() || Regex("^[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+$").matches(updateRepo)) { "bad updateRepo: $updateRepo" }
        buildConfigField("String", "UPDATE_REPO", "\"$updateRepo\"")
    }

    signingConfigs {
        if (signingProps.getProperty("storeFile") != null) create("release") {
            storeFile = File(signingProps.getProperty("storeFile"))
            storePassword = signingProps.getProperty("storePassword")
            keyAlias = signingProps.getProperty("keyAlias")
            keyPassword = signingProps.getProperty("keyPassword")
        }
    }

    buildTypes {
        release {
            // R8 shrinks the APK from ~55 MB to a few MB (and it starts faster).
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Your own key when ~/.lyfra/signing.properties exists (needed for self-updates); else the debug key.
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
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
}

dependencies {
    implementation(project(":core:model"))
    implementation(project(":core:data"))
    implementation(project(":collectors:battery"))
    implementation(project(":collectors:sms"))
    implementation(project(":collectors:notifications"))
    implementation(project(":collectors:usage"))
    implementation(project(":collectors:calendar"))
    implementation(project(":collectors:health"))
    implementation(project(":collectors:location"))
    implementation(project(":rules"))
    implementation(project(":insights"))

    implementation(libs.androidx.security.crypto)
    implementation("com.google.zxing:core:3.5.3") // QR code for the connector URL (encoding only, offline)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.service)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.core)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.okhttp)
    implementation(libs.sqlcipher.android)
    implementation(libs.androidx.glance.appwidget)
    implementation(libs.androidx.glance.material3)
    implementation(libs.kotlinx.coroutines.android)

    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    implementation(libs.androidx.hilt.work)
    implementation(libs.androidx.hilt.navigation.compose)
    ksp(libs.androidx.hilt.compiler)

    testImplementation(libs.junit)
    testImplementation("org.json:json:20240303") // real org.json for JVM tests (Android's is a stub there)
    debugImplementation(libs.androidx.compose.ui.tooling)
}
