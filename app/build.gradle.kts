import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

val signingFile = providers.environmentVariable("HOME")
    .orElse(providers.systemProperty("user.home"))
    .map { File(it, ".config/sliver/signing.properties") }
    .get()
val releaseCredentials = if (signingFile.isFile) {
    Properties().apply { signingFile.inputStream().use { load(it) } }
} else null

android {
    namespace = "app.sliver.launcher"
    compileSdk { version = release(37) }
    buildToolsVersion = "37.0.0"

    defaultConfig {
        applicationId = "app.sliver.launcher"
        minSdk = 28
        targetSdk = 37
        versionCode = 11
        versionName = "0.3.5"
    }

    androidResources {
        generateLocaleConfig = true
        localeFilters += listOf("en", "ro")
    }
    packaging {
        resources {
            // kotlin-reflect is not a dependency and nothing reads the builtins data at runtime.
            excludes += "**/*.kotlin_builtins"
            // Six byte-identical copies of the Apache-2.0 text; keep one (annotation) shipped.
            excludes += "META-INF/androidx/collection/collection-ktx/LICENSE.txt"
            excludes += "META-INF/androidx/collection/collection/LICENSE.txt"
            excludes += "META-INF/androidx/datastore/datastore-core-okio/LICENSE.txt"
            excludes += "META-INF/androidx/lifecycle/lifecycle-common-java8/LICENSE.txt"
            excludes += "META-INF/androidx/lifecycle/lifecycle-common/LICENSE.txt"
        }
    }
    buildFeatures { compose = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }
    testOptions { unitTests.isIncludeAndroidResources = true }

    val releaseSigning = releaseCredentials?.let { credentials ->
        fun required(key: String) = requireNotNull(credentials.getProperty(key)?.takeIf(String::isNotBlank)) {
            "Release signing configuration is missing '$key'."
        }
        signingConfigs.create("release") {
            storeFile = signingFile.parentFile.resolve(required("storeFile"))
            storePassword = required("storePassword")
            keyAlias = required("keyAlias")
            keyPassword = required("keyPassword")
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            signingConfig = releaseSigning
        }
    }
}

tasks.withType<Test>().configureEach {
    maxHeapSize = "1g"
    systemProperty("robolectric.dependency.repo.url", "https://repo.maven.apache.org/maven2")
}

dependencies {
    implementation(project(":core"))
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.material3)
    implementation(libs.activity.compose)
    implementation(libs.androidx.core)
    implementation(libs.lifecycle.runtime)
    implementation(libs.lifecycle.compose)
    implementation(libs.datastore)
    implementation(libs.biometric)
    implementation(libs.coroutines.android)
    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.compose.ui.test.junit4)
    // Older Espresso calls InputManager.getInstance, which SDK 37 no longer has.
    testImplementation(libs.espresso.core)
    debugImplementation(libs.compose.ui.test.manifest)
}
