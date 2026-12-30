plugins {
    id("com.android.application") // AGP 9 intègre Kotlin
}

// Si la lecture casse, c'est presque toujours cette version qu'il faut monter :
// https://github.com/TeamNewPipe/NewPipeExtractor/releases
val extractorVersion = "v0.27.2"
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
        versionCode = 1
        versionName = "1.0"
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
}
