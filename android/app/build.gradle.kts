import java.nio.ByteBuffer
import java.nio.ByteOrder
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

/** The kinds of processor that the text reader is packed for. */
val phones = listOf("arm64-v8a", "armeabi-v7a")
val emulator = "x86_64"

/** The English data of the text reader, checked and put into the app. It is too large for Git. */
val readerData =
    configurations.create("readerData") {
        isCanBeConsumed = false
        isTransitive = false
    }

abstract class CopyReaderData : DefaultTask() {
    @get:InputFiles
    abstract val data: ConfigurableFileCollection

    @get:OutputDirectory
    abstract val folder: DirectoryProperty

    /**
     * Without the dictionary of English words, which is four fifths of the download. Labels are read just as well.
     * The file is a number of parts, where each one begins or -1, and then the parts.
     */
    @TaskAction
    fun copy() {
        val whole = ByteBuffer.wrap(data.singleFile.readBytes()).order(ByteOrder.LITTLE_ENDIAN)
        val starts = List(whole.getInt()) { whole.getLong().toInt() }
        val parts =
            starts.mapIndexed { index, start ->
                val end = starts.filter { it > start }.minOrNull() ?: whole.capacity()
                if (start < 0 || index == WORDS) null else whole.array().copyOfRange(start, end)
            }
        val small = ByteBuffer.allocate(whole.position() + parts.sumOf { it?.size ?: 0 }).order(ByteOrder.LITTLE_ENDIAN)
        small.putInt(parts.size)
        var next = whole.position()
        for (part in parts) {
            small.putLong(if (part == null) -1L else next.toLong())
            next += part?.size ?: 0
        }
        parts.filterNotNull().forEach(small::put)
        folder
            .file("eng.traineddata")
            .get()
            .asFile
            .writeBytes(small.array())
    }

    private companion object {
        const val WORDS = 19
    }
}

val copyReaderData = tasks.register<CopyReaderData>("copyReaderData") { data.from(readerData) }

androidComponents {
    onVariants { it.sources.assets?.addGeneratedSourceDirectory(copyReaderData, CopyReaderData::folder) }
}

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
            ndk.abiFilters += phones + emulator
        }
        release {
            ndk.abiFilters += phones
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            buildConfigField("String", "API_URL", "\"$releaseUrl\"")
        }
        // Only for measuring on this computer: as fast as a release, but it may use the local server.
        create("benchmark") {
            initWith(getByName("release"))
            applicationIdSuffix = ".benchmark"
            isDebuggable = false
            isProfileable = true
            ndk.abiFilters += emulator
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

    packaging {
        // The reader's libraries are large. Packed, the download is half as big.
        jniLibs.useLegacyPackaging = true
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
        // Three more megabytes for everybody, only to read photos on some laptops. There the numbers can be typed.
        disable += "ChromeOsAbiSupport"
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
    implementation(libs.tesseract)
    readerData(libs.tessdata) {
        artifact {
            name = "tessdata_fast"
            classifier = "eng"
            type = "traineddata"
        }
    }

    debugImplementation(libs.compose.ui.test.manifest)
    "benchmarkImplementation"(libs.profileinstaller)

    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.test.junit)
    testImplementation(libs.compose.ui.test)
    testImplementation(libs.coroutines.test)
    testImplementation(libs.mockwebserver)

    androidTestImplementation(libs.test.runner)
    androidTestImplementation(libs.test.junit)
    androidTestImplementation(libs.coroutines)
}

tasks.withType<Test>().configureEach {
    inputs.files("../server-days.json")
    timeout = Duration.ofMinutes(10) // a test that hangs fails
}
