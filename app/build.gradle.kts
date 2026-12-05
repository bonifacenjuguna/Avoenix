import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Sign-in credentials are read from local.properties (git-ignored), an environment variable, or gradle.properties.
// Nothing secret lives in source. A blank value simply means "that provider is not set up in this build".
// See docs/ACCOUNTS.md.
val localProps = Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
fun credential(key: String): String =
    (localProps.getProperty(key) ?: System.getenv(key) ?: providers.gradleProperty(key).orNull ?: "").trim().filter { it.isLetterOrDigit() || it in "-_.:" }

android {
    namespace = "com.avoenix.app"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.avoenix.app"
        minSdk = 26
        targetSdk = 34
        versionCode = 4
        versionName = "0.0.3"

        val googleWebClientId = credential("GOOGLE_WEB_CLIENT_ID")
        buildConfigField("String", "GOOGLE_WEB_CLIENT_ID", "\"$googleWebClientId\"")
    }

    // Release signing credentials are loaded from the user's SavahVault data directory.
    // Gradle still performs ordinary Android APK/AAB signing; SavahVault only supplies the
    // existing keystore path and credentials. Gradle properties remain as a compatibility fallback.
    signingConfigs {
        create("release") {
            val vaultSigningFile = rootProject.file(
                "${System.getProperty("user.home")}/SavahVault/Applications/Avoenix/Signing/signing.properties"
            )
            val vaultSigning = Properties().apply {
                if (vaultSigningFile.isFile) {
                    vaultSigningFile.inputStream().use { load(it) }
                }
            }

            val storeFilePath = vaultSigning.getProperty("AVOENIX_STORE_FILE")
                ?: providers.gradleProperty("AVOENIX_STORE_FILE").orNull
            val storePass = vaultSigning.getProperty("AVOENIX_STORE_PASSWORD")
                ?: providers.gradleProperty("AVOENIX_STORE_PASSWORD").orNull
            val alias = vaultSigning.getProperty("AVOENIX_KEY_ALIAS")
                ?: providers.gradleProperty("AVOENIX_KEY_ALIAS").orNull
            val keyPass = vaultSigning.getProperty("AVOENIX_KEY_PASSWORD")
                ?: providers.gradleProperty("AVOENIX_KEY_PASSWORD").orNull

            if (storeFilePath != null && storePass != null && alias != null && keyPass != null) {
                storeFile = rootProject.file(storeFilePath)
                storePassword = storePass
                keyAlias = alias
                keyPassword = keyPass
            }
        }
    }

    buildTypes {
        release {
            signingConfig = signingConfigs.getByName("release")
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true; buildConfig = true }
}

// ---- Terms, policies and licences ------------------------------------------------------------------------------
// The repo's /legal folder is the single source of truth. This copies it into the app's assets on every build,
// so the offline documents are always the same files the website is built from (see legal/README.md).
//   legal/app/*.md   -> assets/legal/   (offline, in the app)
//   legal/config.json-> assets/legal/   (site address, owner, contact)
//   legal/web/*.md   -> assets/legal/online.json (titles only; the app opens the website for these)
val legalAssets = layout.buildDirectory.dir("generated/legalAssets")
val syncLegalAssets = tasks.register<Sync>("syncLegalAssets") {
    val legalApp = rootProject.file("legal/app")
    val legalConfig = rootProject.file("legal/config.json")
    val legalWeb = rootProject.file("legal/web")
    val outDir = legalAssets.get().asFile
    inputs.dir(legalWeb)
    from(legalApp) { include("*.md"); into("legal") }
    from(legalConfig) { into("legal") }
    into(outDir)
    doLast {
        fun field(text: String, key: String) = Regex("(?m)^$key:\\s*(.*)$").find(text)?.groupValues?.get(1)?.trim().orEmpty()
        fun js(s: String) = "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
        val entries = (legalWeb.listFiles { f -> f.extension == "md" } ?: emptyArray()).sortedBy { it.name }.map { f ->
            val t = f.readText().replace("\r\n", "\n")
            "{\"slug\":${js(f.nameWithoutExtension)},\"title\":${js(field(t, "title"))},\"summary\":${js(field(t, "summary"))}," +
                "\"group\":${js(field(t, "group"))},\"order\":${field(t, "order").toIntOrNull() ?: 99}," +
                "\"version\":${js(field(t, "version"))},\"updated\":${js(field(t, "updated"))}}"
        }
        File(outDir, "legal").apply { mkdirs() }
        File(outDir, "legal/online.json").writeText(entries.joinToString(",", "[", "]"))
    }
}
android { sourceSets.getByName("main").assets.srcDir(legalAssets.get().asFile) }
// legalAssets is registered as an assets source directory, so every task that reads it must run after syncLegalAssets.
// Gradle only infers that for tasks wired to the sync task's outputs; the asset merge/package tasks and every lint
// task (including generate<Variant>LintVitalReportModel, which failed assembleRelease) read the plain folder, so the
// dependency is declared explicitly. Lint stays fully enabled: this only orders it after the sync.
tasks.configureEach {
    if (name != "syncLegalAssets" && (name.endsWith("Assets") || name.contains("lint", ignoreCase = true))) {
        dependsOn(syncLegalAssets)
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.09.00")
    implementation(composeBom)
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.core:core-splashscreen:1.0.1")
    implementation("androidx.activity:activity-compose:1.9.2")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.6")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.6")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.work:work-runtime-ktx:2.9.1")
    // v0.0.3: the system fingerprint / face / screen-lock prompt, and on-device text recognition for "Read screen text".
    implementation("androidx.biometric:biometric:1.1.0")
    implementation("androidx.fragment:fragment-ktx:1.8.3")
    implementation("com.google.mlkit:text-recognition:16.0.1")
    // Accounts: Google through Credential Manager.
    implementation("androidx.credentials:credentials:1.3.0")
    implementation("androidx.credentials:credentials-play-services-auth:1.3.0")
    implementation("com.google.android.libraries.identity.googleid:googleid:1.1.1")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    debugImplementation("androidx.compose.ui:ui-tooling")
}
