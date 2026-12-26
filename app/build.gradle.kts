plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
android {
    namespace = "com.slowfire.audioroutelab"
    compileSdk = 36
    defaultConfig {
        applicationId = "com.slowfire.audioroutelab.smart"
        minSdk = 31
        targetSdk = 36
        versionCode = 6
        versionName = "0.6.0-smart"
        testInstrumentationRunner = "android.test.InstrumentationTestRunner"
    }
    buildFeatures { aidl = true; buildConfig = true }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
    testOptions { unitTests.isReturnDefaultValues = true }
}
dependencies {
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
