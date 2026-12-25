import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.ksp)
}

// Release signing is read from <root>/keystore.properties (never committed).
// Keys: storeFile, storePassword, keyAlias, keyPassword.
// Without it a release build FAILS, so a debug-signed "release" can't be produced by accident.
// For local checks of R8/minification pass -PallowDebugSignedRelease (scripts/ci-local.ps1 does).
val keystorePropsFile = rootProject.file("keystore.properties")
val keystoreProps = Properties().apply {
    if (keystorePropsFile.exists()) keystorePropsFile.inputStream().use { load(it) }
}
val hasReleaseKeystore = keystorePropsFile.exists()
val allowDebugSignedRelease = providers.gradleProperty("allowDebugSignedRelease").isPresent

android {
    namespace = "com.w3ir.notepad"
    // Компілюємо проти найновішого SDK; targetSdk — вимога Google Play (API 36).
    compileSdk = 37

    defaultConfig {
        applicationId = "com.w3ir.notepad"
        minSdk = 26
        targetSdk = 36
        versionCode = 27
        versionName = "2.4.8"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    androidResources {
        // Keep only the 7 supported UI locales (strips ~75 unused AppCompat/Biometric translations).
        localeFilters += listOf("en", "uk", "pl", "de", "es", "fr", "b+pt+BR", "pt-rBR")
    }

    dependenciesInfo {
        // Omit Google's encrypted SDK block from APKs (required by F-Droid / IzzyOnDroid);
        // keep it in the Play Store AAB.
        includeInApk = false
        includeInBundle = true
    }

    signingConfigs {
        if (hasReleaseKeystore) {
            create("release") {
                storeFile = rootProject.file(keystoreProps.getProperty("storeFile"))
                storePassword = keystoreProps.getProperty("storePassword")
                keyAlias = keystoreProps.getProperty("keyAlias")
                keyPassword = keystoreProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            signingConfig = when {
                hasReleaseKeystore -> signingConfigs.getByName("release")
                allowDebugSignedRelease -> signingConfigs.getByName("debug") // local checks only
                else -> null // checked below: the build fails with an explanation
            }
        }
        debug {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        viewBinding = true
    }

    lint {
        // local.properties Android Studio пише без екранування; AGP читає його коректно.
        disable += "PropertyEscape"
        abortOnError = true
        warningsAsErrors = false
    }
}

// jvmTarget тут, а не в android.kotlinOptions: KGP 2.4 зробив старий DSL помилкою збірки.
kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

ksp {
    // Room schema history, committed to git, enables migration verification.
    arg("room.schemaLocation", "$projectDir/schemas")
}

// Room schemas are the input of the androidTest migration tests (MigrationTestHelper).
android.sourceSets.getByName("androidTest").assets.directories.add("$projectDir/schemas")

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.recyclerview)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.ktx)
    implementation(libs.androidx.biometric)
    implementation(libs.kotlinx.coroutines.android)

    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    testImplementation(libs.junit)
    // Справжній org.json на JVM (Android-заглушка в локальних тестах кидає винятки)
    testImplementation(libs.json)

    // Instrumented (device/emulator): migrations, Keystore encryption, editor save concurrency
    androidTestImplementation(libs.androidx.test.junit)
    androidTestImplementation(libs.androidx.test.core)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.room.testing)
}

// Fail early and clearly instead of silently producing an unsigned/debug-signed "release".
if (!hasReleaseKeystore && !allowDebugSignedRelease) {
    tasks.matching { it.name in setOf("assembleRelease", "bundleRelease", "packageRelease") }.configureEach {
        doFirst {
            throw GradleException(
                "Release signing is not configured: create keystore.properties (see keystore.properties.example), " +
                    "or pass -PallowDebugSignedRelease for a local, non-publishable build."
            )
        }
    }
}
