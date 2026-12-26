import java.util.Base64
import java.net.URI

plugins {
    alias(libs.plugins.app)
    alias(libs.plugins.android)
    alias(libs.plugins.compose)
}
fun configuration(name: String) = providers.gradleProperty(name)
    .orElse(providers.environmentVariable(name)).orElse("").get().trim()

val endpoint = configuration("SUPABASE_URL").trimEnd('/')
val publicKey = configuration("SUPABASE_PUBLISHABLE_KEY")
require(endpoint.isBlank() == publicKey.isBlank()) { "Укажите обе настройки Supabase или оставьте обе пустыми" }
if (endpoint.isNotEmpty()) {
    require(URI(endpoint).run {
        scheme == "https" && host != null && userInfo == null && query == null && fragment == null && path.isEmpty()
    }) { "Нужен базовый адрес HTTPS" }
    val parts = publicKey.split('.')
    val anon = parts.size == 3 && runCatching {
        groovy.json.JsonSlurper().parse(Base64.getUrlDecoder().decode(parts[1])).let { (it as Map<*, *>)["role"] == "anon" }
    }.getOrDefault(false)
    require(publicKey.matches(Regex("sb_publishable_[A-Za-z0-9_-]+")) ||
        (anon && publicKey.matches(Regex("[A-Za-z0-9_.-]+")))) { "Разрешён только публичный ключ Supabase" }
}

android {
    namespace = "ru.balance"
    compileSdk = 35
    defaultConfig {
        buildConfigField("String", "SUPABASE_URL", "\"$endpoint\"")
        buildConfigField("String", "SUPABASE_PUBLISHABLE_KEY", "\"$publicKey\"")
        resValue("string", "app_label", "Баланс")
        applicationId = "ru.balance"
        minSdk = 26
        targetSdk = 35
        versionCode = 12
        versionName = "1.2"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    buildTypes {
        getByName("debug") {
            if (providers.gradleProperty("balanceDev").orNull == "true") {
                applicationIdSuffix = ".dev"
                resValue("string", "app_label", "Баланс DEV")
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }
    testOptions.unitTests.isIncludeAndroidResources = true
    buildFeatures { compose = true; buildConfig = true }
}
dependencies {
    testImplementation(platform(libs.bom))
    testImplementation(libs.composeTest)
    testImplementation(libs.robolectric)
    testImplementation("androidx.work:work-testing:2.10.0")
    debugImplementation(libs.testManifest)
    implementation(project(":domain"))
    implementation(project(":storage"))
    implementation(platform(libs.bom))
    implementation(libs.activity)
    implementation(libs.biometric)
    implementation(libs.work)
    implementation(libs.material)
    implementation(libs.icons)
    implementation(libs.navigation)
    implementation(libs.lifecycle)
    implementation(libs.viewmodel)
    androidTestImplementation(platform(libs.bom))
    androidTestImplementation(libs.composeTest)
    androidTestImplementation("androidx.test:runner:1.6.2")
}
