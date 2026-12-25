plugins {
    alias(libs.plugins.library)
    alias(libs.plugins.android)
    alias(libs.plugins.ksp)
    alias(libs.plugins.serialization)
}
android {
    namespace = "ru.balance.storage"
    testOptions.unitTests.isIncludeAndroidResources = true
    compileSdk = 35
    defaultConfig { minSdk = 26 }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }
}
ksp { arg("room.schemaLocation", "$projectDir/schemas") }
dependencies {
    implementation(libs.okhttp)
    testImplementation(libs.mock)
    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    api(project(":domain"))
    implementation(libs.room)
    ksp(libs.compiler)
    implementation(libs.json)
    implementation(libs.preferences)
    implementation(libs.work)
}
