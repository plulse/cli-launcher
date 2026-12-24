import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// VERSION holds the name (1.0.0). BUILD holds the number Android compares: it only ever goes up,
// even when an old version is rebuilt, because Android refuses to install a lower one.
val name = rootProject.file("VERSION").readText().trim()
val code = (findProperty("buildNumber") as String?)?.toInt() ?: rootProject.file("BUILD").readText().trim().toInt()
val signing = Properties().apply {
    val f = rootProject.file("signing.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

android {
    namespace = "local.clilauncher"
    compileSdk = 36
    buildToolsVersion = "36.0.0"
    defaultConfig {
        applicationId = "local.clilauncher"
        minSdk = 33
        targetSdk = 36
        versionCode = code
        versionName = name
    }
    buildFeatures { buildConfig = true; aidl = true }
    signingConfigs {
        if (signing.isNotEmpty()) create("release") {
            storeFile = rootProject.file(signing.getProperty("file"))
            storePassword = signing.getProperty("password")
            keyAlias = signing.getProperty("alias")
            keyPassword = signing.getProperty("password")
        }
    }
    // Play Protect blocks a downloaded APK that asks for notification access, so there are two editions.
    // They share one app id and key, so either can be installed over the other.
    flavorDimensions += "edition"
    productFlavors {
        create("full") { dimension = "edition"; buildConfigField("boolean", "NOTES", "true") }
        create("basic") { dimension = "edition"; buildConfigField("boolean", "NOTES", "false") }
    }
    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("release")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    testOptions { unitTests { isIncludeAndroidResources = true; all { it.maxParallelForks = 3 } } }
}

kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

dependencies {
    implementation("dev.rikka.shizuku:api:13.1.5") // wifi, bluetooth, data and kill
    implementation("dev.rikka.shizuku:provider:13.1.5")
    implementation("androidx.window:window-java:1.5.1") // tells us about the fold
    implementation("androidx.core:core:1.17.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.18.1")
}

tasks.withType<Test> {
    maxHeapSize = "3g"
    // Lets the test library come from a mirror: -ProbolectricRepo=<url>
    (findProperty("robolectricRepo") as String?)?.let { systemProperty("robolectric.dependency.repo.url", it) }
}
