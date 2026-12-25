plugins {
    alias(libs.plugins.library)
    alias(libs.plugins.android)
    alias(libs.plugins.ksp)
}
android {
    namespace = "ru.balance.storage"
    compileSdk = 35
    defaultConfig { minSdk = 26 }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }
}
ksp { arg("room.schemaLocation", "$projectDir/schemas") }
dependencies {
    testImplementation(libs.junit)
    api(project(":domain"))
    implementation(libs.room)
    ksp(libs.compiler)
    implementation(libs.json)
    implementation(libs.preferences)
    implementation(libs.work)
}
