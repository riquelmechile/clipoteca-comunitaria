plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
}
kotlin { jvmToolchain(17) }
dependencies {
    implementation(libs.serialization)
    testImplementation(kotlin("test-junit"))
}
tasks.test { systemProperty("examples", rootProject.projectDir.parentFile.resolve("docs/ejemplos").absolutePath) }
