plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.test) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.compose) apply false
}

val ktlint: Configuration =
    configurations.create("ktlint") {
        attributes {
            attribute(Category.CATEGORY_ATTRIBUTE, objects.named(Category.LIBRARY))
            attribute(Bundling.BUNDLING_ATTRIBUTE, objects.named(Bundling.EXTERNAL))
            attribute(Usage.USAGE_ATTRIBUTE, objects.named(Usage.JAVA_RUNTIME))
            attribute(
                TargetJvmEnvironment.TARGET_JVM_ENVIRONMENT_ATTRIBUTE,
                objects.named(TargetJvmEnvironment.STANDARD_JVM),
            )
        }
    }

dependencies {
    ktlint(libs.ktlint)
}

tasks.register<JavaExec>("ktlint") {
    group = "verification"
    description = "Checks the Kotlin style."
    classpath = ktlint
    mainClass = "com.pinterest.ktlint.Main"
    if (providers.gradleProperty("fix").isPresent) args("--format")
    args("**/src/**/*.kt", "**/*.gradle.kts", "!**/build/**")
}
