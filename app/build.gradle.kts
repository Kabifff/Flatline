plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}
// Optional features, both off in a plain build. See README.
val npu = providers.gradleProperty("npu").orNull == "true"
val leaderboard = providers.gradleProperty("leaderboardUrl").getOrElse("")
android {
    namespace = "app.flatline"
    compileSdk = 36
    ndkVersion = "28.2.13676358"
    defaultConfig {
        applicationId = "app.flatline"
        minSdk = 30
        targetSdk = 36
        versionCode = 2
        versionName = "0.2.0"
        buildConfigField("String", "LEADERBOARD_URL", "\"${leaderboard.trimEnd('/')}\"")
        ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
        externalNativeBuild { cmake { arguments += "-DANDROID_STL=c++_static" } }
    }
    externalNativeBuild { cmake { path = file("src/main/cpp/CMakeLists.txt"); version = "3.31.6" } }
    buildTypes { release {
            isMinifyEnabled = false
            // Lets you install release builds directly. Use your own key before publishing.
            signingConfig = signingConfigs.getByName("debug")
        } }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    buildFeatures { compose = true; buildConfig = true }
    sourceSets["main"].run { java.srcDir(if (npu) "src/npu/java" else "src/nonpu/java"); if (npu) assets.srcDir("src/npu/assets") }
    androidResources { noCompress += "tflite" }
    if (npu) packaging { jniLibs {
        useLegacyPackaging = true // the NPU loads its own library from a real file
        // Keep the Hexagon versions in Galaxy S22 to S26; the rest would add 150 MB.
        excludes += listOf("**/libQnnGpu.so", "**/libQnnDsp*.so", "**/libQnnHtpV68*.so", "**/libQnnHtpV85*.so")
    } }
}
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }
dependencies {
    implementation(platform("androidx.compose:compose-bom:2025.10.00"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.11.0")
    implementation("androidx.core:core-ktx:1.17.0")
    if (npu) {
        implementation("com.google.ai.edge.litert:litert:1.4.2")
        implementation("com.qualcomm.qti:qnn-runtime:2.53.0")
        implementation("com.qualcomm.qti:qnn-litert-delegate:2.53.0")
    }
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20250517")
}
