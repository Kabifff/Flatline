plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}
// Optional: the address of the leaderboard server. See README.
val leaderboard = providers.gradleProperty("leaderboardUrl").getOrElse("")
android {
    namespace = "app.flatline"
    compileSdk = 36
    ndkVersion = "28.2.13676358"
    defaultConfig {
        applicationId = "app.flatline"
        minSdk = 30
        targetSdk = 36
        versionCode = 7
        versionName = "0.6.0"
        buildConfigField("String", "LEADERBOARD_URL", "\"${leaderboard.trimEnd('/')}\"")
        ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
        externalNativeBuild { cmake { arguments += "-DANDROID_STL=c++_static" } }
    }
    externalNativeBuild { cmake { path = file("src/main/cpp/CMakeLists.txt"); version = "3.31.6" } }
    // The release key comes from the environment, so it is never in the repository. See README, "Releasing".
    val keystore = providers.environmentVariable("FLATLINE_KEYSTORE_FILE").orNull
    signingConfigs { if (keystore != null) create("release") {
        storeFile = file(keystore)
        storePassword = providers.environmentVariable("FLATLINE_KEYSTORE_PASSWORD").orNull
        keyAlias = providers.environmentVariable("FLATLINE_KEY_ALIAS").orNull
        keyPassword = providers.environmentVariable("FLATLINE_KEY_PASSWORD").orNull
    } }
    buildTypes { release {
        isMinifyEnabled = false
        // Without the release key, builds use your own debug key so that they can still be installed.
        signingConfig = signingConfigs.getByName(if (keystore != null) "release" else "debug")
    } }
    // Leaves out Google's encrypted dependency list, which nobody but Google can read.
    dependenciesInfo { includeInApk = false; includeInBundle = false }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    buildFeatures { compose = true; buildConfig = true }
}
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }
dependencies {
    implementation("com.google.zxing:core:3.5.3")
    implementation(platform("androidx.compose:compose-bom:2025.10.00"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.11.0")
    implementation("androidx.core:core-ktx:1.17.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20250517")
}
