import groovy.json.JsonSlurper

plugins {
    id("com.android.application") // AGP 9 intègre Kotlin
}

// Le même fichier est publié avec l'APK : c'est lui que l'application installée consulte.
val version = JsonSlurper().parse(rootProject.file("version.json")) as Map<*, *>

// Android n'installe une mise à jour que si elle a la même signature que la version installée.
val releaseKey = rootProject.file("release.jks")

// Si la lecture casse, c'est presque toujours cette version qu'il faut monter :
// https://github.com/TeamNewPipe/NewPipeExtractor/releases
val extractorVersion = "v0.27.3"
val media3Version = "1.11.2"

kotlin {
    jvmToolchain(21)
}

android {
    namespace = "fr.younopub.tv"
    compileSdk {
        version = release(37) {
            minorApiLevel = 0
        }
    }

    defaultConfig {
        applicationId = "fr.younopub.tv"
        minSdk = 23
        targetSdk = 35
        versionCode = version["versionCode"] as Int
        versionName = version["versionName"] as String
    }

    signingConfigs {
        if (releaseKey.exists()) {
            create("release") {
                storeFile = releaseKey
                // Le secret est le fichier lui-même, jamais envoyé sur GitHub en clair.
                storePassword = "younopub"
                keyAlias = "younopub"
                keyPassword = "younopub"
            }
        }
    }

    buildTypes {
        release {
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }

    buildFeatures {
        buildConfig = true
    }

    compileOptions {
        isCoreLibraryDesugaringEnabled = true
    }

    lint {
        abortOnError = false
    }
}

dependencies {
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs_nio:2.1.5")

    implementation("com.github.TeamNewPipe:NewPipeExtractor:$extractorVersion")
    implementation("androidx.media3:media3-exoplayer:$media3Version")
    implementation("androidx.media3:media3-exoplayer-dash:$media3Version")
    implementation("androidx.media3:media3-exoplayer-hls:$media3Version")
    implementation("androidx.media3:media3-ui:$media3Version")
    implementation("com.google.zxing:core:3.5.4") // QR code
}
