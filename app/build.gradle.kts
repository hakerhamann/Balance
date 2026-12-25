plugins {
    alias(libs.plugins.app)
    alias(libs.plugins.android)
    alias(libs.plugins.compose)
}
android {
    namespace = "ru.balance"
    compileSdk = 35
    defaultConfig {
        applicationId = "ru.balance"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "0.1"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }
    buildFeatures { compose = true }
}
dependencies {
    implementation(project(":domain"))
    implementation(project(":storage"))
    implementation(platform(libs.bom))
    implementation(libs.activity)
    implementation(libs.material)
    implementation(libs.icons)
    implementation(libs.navigation)
    implementation(libs.lifecycle)
    implementation(libs.viewmodel)
    androidTestImplementation(platform(libs.bom))
    androidTestImplementation(libs.composeTest)
    androidTestImplementation("androidx.test:runner:1.6.2")
}
