import java.io.File
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

val localProperties = Properties().apply {
    val localPropsFile = rootProject.file("local.properties")
    if (localPropsFile.isFile) {
        localPropsFile.inputStream().use { load(it) }
    }
}

fun resolveSigningProp(name: String): String? =
    System.getenv(name)?.takeIf { it.isNotBlank() }
        ?: localProperties.getProperty(name)?.takeIf { it.isNotBlank() }

val releaseKeystorePath = resolveSigningProp("KEYSTORE_PATH")
val releaseKeystorePassword = resolveSigningProp("KEYSTORE_PASSWORD")
val releaseKeyAlias = resolveSigningProp("KEY_ALIAS")
val releaseKeyPassword = resolveSigningProp("KEY_PASSWORD")
val releaseKeystoreFile = releaseKeystorePath?.let { File(it) }
val releaseSigningMissing = buildList {
    if (releaseKeystorePath == null) add("KEYSTORE_PATH")
    if (releaseKeystorePassword == null) add("KEYSTORE_PASSWORD")
    if (releaseKeyAlias == null) add("KEY_ALIAS")
    if (releaseKeyPassword == null) add("KEY_PASSWORD")
}
val releaseKeystoreExists = releaseKeystoreFile?.isFile == true

android {
    namespace = "com.kozo.gitstore"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.kozo.gitstore"
        minSdk = 26
        targetSdk = 35
        versionCode = 3
        versionName = "0.1.1-beta.1"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables {
            useSupportLibrary = true
        }
    }

    signingConfigs {
        create("release") {
            if (releaseSigningMissing.isEmpty() && releaseKeystoreExists) {
                storeFile = releaseKeystoreFile
                storePassword = releaseKeystorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildTypes {
        debug {
            isMinifyEnabled = false
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            signingConfig = signingConfigs.getByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlin {
        compilerOptions {
            jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
    arg("room.incremental", "true")
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.okhttp)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)

    debugImplementation(libs.androidx.compose.ui.tooling)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.okhttp.mockwebserver)
}

val verifyReleaseSigningConfig by tasks.registering {
    group = "verification"
    description = "Fails loudly if release signing credentials or keystore file are missing."
    doLast {
        if (releaseSigningMissing.isNotEmpty()) {
            throw GradleException(
                "Release signing configuration is incomplete. Missing: " +
                    releaseSigningMissing.joinToString(", ") +
                    ". Provide them via environment variables or untracked local.properties. " +
                    "Debug signing fallback is prohibited for release builds."
            )
        }
        if (!releaseKeystoreExists) {
            throw GradleException(
                "Release keystore file not found at KEYSTORE_PATH='$releaseKeystorePath'. " +
                    "Debug signing fallback is prohibited for release builds."
            )
        }
    }
}

val releaseSigningRequiredTasks = setOf(
    "validateSigningRelease",
    "packageRelease",
    "assembleRelease",
    "bundleRelease",
    "signReleaseBundle"
)

tasks.configureEach {
    if (name in releaseSigningRequiredTasks) {
        dependsOn(verifyReleaseSigningConfig)
    }
}
