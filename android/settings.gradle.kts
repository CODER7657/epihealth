pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode = RepositoriesMode.FAIL_ON_PROJECT_REPOS
    repositories {
        google()
        mavenCentral()
        // Only for reading labels. Their checksums stand in gradle/verification-metadata.xml.
        exclusiveContent {
            forRepository { maven("https://jitpack.io") }
            filter { includeModule("cz.adaptech.tesseract4android", "tesseract4android") }
        }
        exclusiveContent {
            forRepository {
                ivy("https://github.com/tesseract-ocr") {
                    patternLayout { artifact("[module]/raw/[revision]/[classifier].[ext]") }
                    metadataSources { artifact() }
                }
            }
            filter { includeModule("tesseract-ocr", "tessdata_fast") }
        }
    }
}
rootProject.name = "epihealth-android"
include(":core", ":app", ":benchmark")
