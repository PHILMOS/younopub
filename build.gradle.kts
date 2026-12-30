buildscript {
    dependencies {
        // NewPipeExtractor est compilé avec Kotlin 2.4 : il faut un compilateur au moins aussi récent.
        classpath("org.jetbrains.kotlin:kotlin-gradle-plugin:2.4.21")
    }
}

plugins {
    id("com.android.application") version "9.5.0" apply false
}
