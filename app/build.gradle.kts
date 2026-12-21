plugins {
    id("com.android.application")
}

android {
    namespace = "pl.capchem.workmate.skaner"
    compileSdk = 35

    defaultConfig {
        applicationId = "pl.capchem.workmate.skaner"
        minSdk = 26
        targetSdk = 34
        versionCode = 10
        versionName = "1.9"
    }

    // Jeden stały klucz dla wszystkich wersji (Android Studio, GitHub Actions) — aktualizacje instalują się na starą wersję.
    // Aplikacja wewnętrzna: trzymaj projekt w prywatnym repozytorium.
    signingConfigs {
        create("wm") {
            storeFile = file("wm-skaner.jks")
            storePassword = "WorkMateSkaner2026"
            keyAlias = "wmskaner"
            keyPassword = "WorkMateSkaner2026"
        }
    }

    buildTypes {
        debug { signingConfig = signingConfigs.getByName("wm") }
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("wm")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
