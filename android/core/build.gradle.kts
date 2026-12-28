import java.time.Duration

plugins {
    alias(libs.plugins.kotlin.jvm)
}

kotlin {
    compilerOptions {
        jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17
        allWarningsAsErrors = true
    }
}

java {
    targetCompatibility = JavaVersion.VERSION_17
    sourceCompatibility = JavaVersion.VERSION_17
}

dependencies {
    implementation(libs.serialization.json)
    testImplementation(libs.junit)
}

tasks.test {
    timeout = Duration.ofMinutes(5) // a test that hangs fails
    inputs.files("../../web/src/zone-check-cases.json", "../../web/src/area-cases.json", "../server-days.json")
    inputs.file("../server-zones.json")
}
