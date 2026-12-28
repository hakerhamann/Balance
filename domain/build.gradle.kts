plugins {
    alias(libs.plugins.jvm)
    alias(libs.plugins.serialization)
}
kotlin { jvmToolchain(21) }
dependencies {
    implementation(libs.json)
    testImplementation(libs.junit)
}

sourceSets.main { resources.srcDir("../schemas") }
