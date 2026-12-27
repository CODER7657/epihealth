import java.time.Duration

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

/** This computer, seen from the emulator. */
val localServer = "http://10.0.2.2:8010"

/** Set with -PepihealthApiUrl=https://... There is no public server yet, so a release build has none by default. */
val apiUrl: Provider<String> = providers.gradleProperty("epihealthApiUrl")
val releaseUrl: String = apiUrl.orNull?.takeIf { it.startsWith("https://") } ?: "https://epihealth.invalid"

android {
    namespace = "io.github.coder7657.epihealth"
    compileSdk {
        version = release(36) { minorApiLevel = 1 }
    }
    buildToolsVersion = "36.1.0"

    defaultConfig {
        applicationId = "io.github.coder7657.epihealth"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "0.1"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            isPseudoLocalesEnabled = true
            buildConfigField("String", "API_URL", "\"${apiUrl.getOrElse(localServer)}\"")
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            buildConfigField("String", "API_URL", "\"$releaseUrl\"")
        }
        // Only for measuring on this computer: as fast as a release, but it may use the local server.
        create("benchmark") {
            initWith(getByName("release"))
            applicationIdSuffix = ".benchmark"
            isDebuggable = false
            isProfileable = true
            signingConfig = signingConfigs.getByName("debug")
            buildConfigField("String", "API_URL", "\"${apiUrl.getOrElse(localServer)}\"")
        }
    }
    sourceSets {
        getByName("benchmark") {
            manifest.srcFile("src/debug/AndroidManifest.xml")
            res.directories.add("src/debug/res")
        }
    }

    buildFeatures {
        buildConfig = true
        compose = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    lint {
        warningsAsErrors = true
        checkDependencies = true
        // The versions are chosen on purpose: see libs.versions.toml.
        disable += setOf("GradleDependency", "NewerVersionAvailable", "AndroidGradlePluginVersion", "OldTargetApi")
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
    }
}

kotlin {
    compilerOptions {
        jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17
        allWarningsAsErrors = true
    }
}

// Fails early, instead of quietly building an app that can't reach its server.
gradle.taskGraph.whenReady {
    val url = apiUrl.orNull
    if (url != null && !url.startsWith("https://") &&
        allTasks.any { it.path.startsWith(":app:") && "Release" in it.name }
    ) {
        throw GradleException("A release build needs an https address in epihealthApiUrl.")
    }
}

dependencies {
    implementation(project(":core"))
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.material3)
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.viewmodel)
    implementation(libs.lifecycle.runtime)
    implementation(libs.core)
    implementation(libs.coroutines)
    implementation(libs.okhttp)

    debugImplementation(libs.compose.ui.test.manifest)
    "benchmarkImplementation"(libs.profileinstaller)

    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.test.junit)
    testImplementation(libs.compose.ui.test)
    testImplementation(libs.coroutines.test)
    testImplementation(libs.mockwebserver)
}

tasks.withType<Test>().configureEach {
    inputs.files("../server-days.json")
    timeout = Duration.ofMinutes(10) // a test that hangs fails
}
