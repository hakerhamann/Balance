import java.security.cert.CertificateFactory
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

// Дополнительный каталог содержит только публичный корневой сертификат конкретного VPS.
val ca = configuration("BALANCE_CA")
val trust = layout.buildDirectory.dir("generated/privateTrust/res")
val prepareTrust by tasks.registering {
    inputs.property("host", endpoint)
    if (ca.isNotEmpty()) inputs.file(file(ca))
    outputs.dir(trust)
    doLast {
        val dir = trust.get().asFile
        val raw = dir.resolve("raw/balance_ca.crt")
        val xml = dir.resolve("xml/balance_network.xml")
        xml.parentFile.mkdirs()
        val policy = if (ca.isNotEmpty()) {
            require(endpoint.isNotBlank())
            val cert = file(ca).inputStream().use {
                CertificateFactory.getInstance("X.509").generateCertificate(it)
            }
            raw.parentFile.mkdirs()
            raw.writeBytes(cert.encoded)
            """<domain-config cleartextTrafficPermitted="false"><domain includeSubdomains="false">${URI(endpoint).host}</domain>
                <trust-anchors><certificates src="@raw/balance_ca"/></trust-anchors></domain-config>"""
        } else {
            raw.delete()
            ""
        }
        xml.writeText("""<network-security-config><base-config cleartextTrafficPermitted="false"/>$policy</network-security-config>""")
    }
}
tasks.named("preBuild") { dependsOn(prepareTrust) }

android {
    sourceSets["main"].res.srcDir(trust)
    namespace = "ru.balance"
    compileSdk = 35
    defaultConfig {
        buildConfigField("boolean","DEVICE_LOGIN", (ca.isNotEmpty()).toString())
        buildConfigField("String", "SUPABASE_URL", "\"$endpoint\"")
        buildConfigField("String", "SUPABASE_PUBLISHABLE_KEY", "\"$publicKey\"")
        resValue("string", "app_label", "Баланс")
        applicationId = "ru.balance"
        minSdk = 26
        targetSdk = 35
        versionCode = 16
        versionName = "1.4.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    buildTypes {
        getByName("release") {
            if (providers.gradleProperty("balancePrivate").orNull == "true") {
                require(endpoint.isNotBlank() && ca.isNotBlank())
                applicationIdSuffix = ".dev"
                resValue("string", "app_label", "Баланс DEV")
                signingConfig = signingConfigs.getByName("debug")
            }
        }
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
    implementation("com.tom-roush:pdfbox-android:2.0.27.0")
    implementation("com.github.adaptech-cz.Tesseract4Android:tesseract4android:4.9.0@aar")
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
