// Google's copy of Maven Central comes first, because Maven Central itself often turns GitHub's machines away (error 429).
pluginManagement { repositories { google(); maven("https://maven-central.storage-download.googleapis.com/maven2"); mavenCentral(); gradlePluginPortal() } }
dependencyResolutionManagement { repositories { google(); maven("https://maven-central.storage-download.googleapis.com/maven2"); mavenCentral() } }
rootProject.name = "cli-launcher"
include(":app")

// Only for the test on a virtual phone: a pretend Pebble app.
include(":pebble")
project(":pebble").projectDir = file("phone/pebble")
