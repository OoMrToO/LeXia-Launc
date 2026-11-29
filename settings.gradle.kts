pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositories {
        google()
        // Maven Central through Google's mirror first: Central answers CI with 429 (Too Many
        // Requests) now and then (29 Kasım: a Robolectric jar), and the build fails for nothing.
        maven { url = uri("https://maven-central.storage-download.googleapis.com/maven2") }
        mavenCentral()
    }
}
rootProject.name = "LeXia"
include(":app")
include(":nuvio")
