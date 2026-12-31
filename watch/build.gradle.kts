plugins { id("com.android.application") }

android {
    namespace = "app.flatline.watch"
    compileSdk = 36
    sourceSets.getByName("main").assets.srcDir("../app/src/main/assets/licenses")
    defaultConfig {
        applicationId = "app.flatline.watch"
        minSdk = 30
        targetSdk = 36
        versionCode = 6
        versionName = "0.5.0"
    }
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
}
