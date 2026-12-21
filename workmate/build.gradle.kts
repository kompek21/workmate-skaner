plugins {
    id("com.android.application")
}

// WorkMate jako aplikacja na Androida (Trusted Web Activity): pełny Chrome w środku — NFC, aparat, praca offline,
// klawiatura skanera działają jak w przeglądarce; bez paska adresu, z ikoną, do rozsyłania przez Intune.
android {
    namespace = "pl.capchem.workmate.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "pl.capchem.workmate.app"
        minSdk = 26
        targetSdk = 34
        versionCode = 1
        versionName = "1.0"
    }

    signingConfigs {
        create("wm") {
            storeFile = file("../app/wm-skaner.jks")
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

dependencies {
    implementation("com.google.androidbrowserhelper:androidbrowserhelper:2.5.0")
}
