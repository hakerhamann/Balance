import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.KeyStore
import java.security.MessageDigest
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
    require(runCatching { URI(endpoint).run {
        scheme == "https" && host != null && userInfo == null && query == null && fragment == null && path.isEmpty() && port in -1..65535 && port != 0
    } }.getOrDefault(false)) { "Нужен базовый адрес HTTPS" }
    val parts = publicKey.split('.')
    val anon = parts.size == 3 && runCatching {
        groovy.json.JsonSlurper().parse(Base64.getUrlDecoder().decode(parts[1])).let { (it as Map<*, *>)["role"] == "anon" }
    }.getOrDefault(false)
    require(publicKey.matches(Regex("sb_publishable_[A-Za-z0-9_-]+")) ||
        (anon && publicKey.matches(Regex("[A-Za-z0-9_.-]+")))) { "Разрешён только публичный ключ Supabase" }
}

// Дополнительный каталог содержит только публичный корневой сертификат конкретного VPS.
val ca = configuration("BALANCE_CA")
// Only the installed family application can establish the expected signing identity.
val signingPath = configuration("BALANCE_STORE_FILE")
val signingAlias = configuration("BALANCE_KEY_ALIAS")
val storeSecret = providers.environmentVariable("BALANCE_STORE_PASSWORD").orNull
val keySecret = providers.environmentVariable("BALANCE_KEY_PASSWORD").orNull
val installedCert = configuration("BALANCE_CERT_SHA256").replace(":", "").lowercase()
val devRequested = providers.gradleProperty("balanceDev").orNull == "true"
val caFile = ca.takeIf { it.isNotBlank() }?.let { file(it) }
val signingFile = signingPath.takeIf { it.isNotBlank() }?.let { file(it) }

val verifyFamilyRelease = tasks.register("verifyFamilyRelease") {
    group = "verification"
    doLast {
        check(endpoint.isNotBlank() && publicKey.isNotBlank() && caFile != null) {
            "Семейный Release требует SUPABASE_URL, SUPABASE_PUBLISHABLE_KEY и BALANCE_CA"
        }
        check(!devRequested) { "DEV несовместим с семейным Release" }
        check(runCatching {
            val root = caFile.inputStream().use {
                CertificateFactory.getInstance("X.509").generateCertificate(it) as X509Certificate
            }
            root.checkValidity()
            root.verify(root.publicKey)
            root.basicConstraints >= 0 && (root.keyUsage?.getOrNull(5) != false)
        }.getOrDefault(false)) { "Проверьте срок и подлинность корневого сертификата BALANCE_CA" }
        check(signingFile?.isFile == true && signingAlias.isNotBlank() &&
            !storeSecret.isNullOrEmpty() && !keySecret.isNullOrEmpty() &&
            installedCert.matches(Regex("[a-f0-9]{64}"))) {
            "Требуются прежнее хранилище, псевдоним, пароли и SHA-256 сертификата установленной семейной версии"
        }
        check(runCatching {
            val store = KeyStore.getInstance(signingFile!!, storeSecret.toCharArray())
            val cert = store.getCertificate(signingAlias)
            val actual = MessageDigest.getInstance("SHA-256").digest(cert.encoded)
                .joinToString("") { "%02x".format(it) }
            actual == installedCert && store.getKey(signingAlias, keySecret.toCharArray()) is java.security.PrivateKey
        }.getOrDefault(false)) { "Ключ недоступен или подпись отличается от установленной семейной версии" }
    }
}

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
        versionCode = 20
        versionName = "1.4.4"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    signingConfigs {
        create("family") {
            storeFile = signingFile
            storePassword = storeSecret
            keyAlias = signingAlias
            keyPassword = keySecret
        }
    }
    buildTypes {
        getByName("release") {
            isDebuggable = false
            signingConfig = signingConfigs.getByName("family")
        }
        getByName("debug") {
            if (devRequested) {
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
// Block packaging even when invoking a variant task directly.
tasks.matching { it.name in setOf("preReleaseBuild", "packageRelease", "packageReleaseBundle",
    "signReleaseBundle", "assembleRelease", "bundleRelease") }.configureEach {
    dependsOn(verifyFamilyRelease)
}
dependencies {
    implementation("com.tom-roush:pdfbox-android:2.0.27.0")
    implementation("cz.adaptech.tesseract4android:tesseract4android:4.9.0@aar")
    testImplementation(platform(libs.bom))
    testImplementation(libs.composeTest)
    testImplementation(libs.robolectric)
    testImplementation("androidx.work:work-testing:2.10.0")
    debugImplementation(libs.testManifest)
    implementation(project(":domain"))
    implementation(project(":storage"))
    implementation(platform(libs.bom))
    implementation(libs.activity)
    implementation("androidx.fragment:fragment:1.8.6")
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
