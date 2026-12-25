plugins {
    id("com.android.application") version "8.7.3"
    id("org.jetbrains.kotlin.android") version "2.0.21"
}
android {
    namespace = "com.codone.genta"
    compileSdk = 35
    defaultConfig { applicationId = "com.codone.genta"; minSdk = 30; targetSdk = 35; versionCode = 6; versionName = "0.6" }
    sourceSets["main"].apply { manifest.srcFile("AndroidManifest.xml"); java.setSrcDirs(listOf("src")); res.setSrcDirs(listOf("res")) }
    sourceSets["test"].java.setSrcDirs(listOf("test"))
    // A fixed, public DEBUG key so each new debug APK installs over the last one. Never use it for a store release.
    signingConfigs { getByName("debug") { storeFile = file("debug.keystore"); storePassword = "android"; keyAlias = "androiddebugkey"; keyPassword = "android" } }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
}
dependencies { testImplementation("junit:junit:4.13.2"); testImplementation("org.json:json:20240303") }
