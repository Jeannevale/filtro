plugins {
    id("com.android.application")
}

android {
    namespace = "com.vale.filtrotinder"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.vale.filtrotinder"
        minSdk = 26
        targetSdk = 34
        versionCode = 11
        versionName = "11.0"
    }

    // Chiave fissa: ogni nuova versione si installa sopra la vecchia senza perdere i dati.
    signingConfigs {
        create("fissa") {
            storeFile = file("filtro.keystore")
            storePassword = "filtro123"
            keyAlias = "filtro"
            keyPassword = "filtro123"
        }
    }

    buildTypes {
        debug { signingConfig = signingConfigs.getByName("fissa") }
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("fissa")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
