import java.io.File

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val platformKeyDir = (project.findProperty("platformKeyDir") as String?)
    ?.trim()
    ?.takeIf { it.isNotEmpty() }
    ?.let { File(it) }
    ?: File(rootProject.projectDir.parentFile, "cardesk/platform-key")

val platformJks = File(platformKeyDir, "cardesk-platform.jks")

android {
    namespace = "com.lynkco.carlink"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.lynkco.carlink"
        minSdk = 28
        targetSdk = 28
        versionCode = 22
        versionName = "0.1.12"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        create("platform") {
            if (platformJks.exists()) {
                storeFile = platformJks
                storePassword = "cardesk"
                keyAlias = "cardesk"
                keyPassword = "cardesk"
            }
        }
    }

    buildTypes {
        debug {
            if (platformJks.exists()) {
                signingConfig = signingConfigs.getByName("platform")
            }
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            signingConfig = if (platformJks.exists()) {
                signingConfigs.getByName("platform")
            } else {
                signingConfigs.getByName("debug")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        buildConfig = true
    }

    lint {
        checkReleaseBuilds = false
        abortOnError = false
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.12.0")
    implementation("androidx.appcompat:appcompat:1.6.1")
    implementation("com.google.android.material:material:1.11.0")
    implementation("androidx.constraintlayout:constraintlayout:2.1.4")
    implementation("androidx.media:media:1.6.0")

    testImplementation("junit:junit:4.13.2")
}
