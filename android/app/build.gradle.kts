import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
}

/* Llave de firma: vive FUERA del repo (TEST REA/AURUS-APP-LLAVES). Sin ella no se puede actualizar la APK. */
val keyProps = Properties().apply {
    val f = file("C:/Users/DANIEL/TEST REA/AURUS-APP-LLAVES/keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

android {
    namespace = "com.aurus.poker"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.aurus.poker"
        minSdk = 26
        targetSdk = 37
        versionCode = 4          // subir en cada APK nueva (y "apk.version" en config.json)
        versionName = "4.0"
    }

    signingConfigs {
        create("aurus") {
            if (keyProps.isNotEmpty()) {
                storeFile = file(keyProps.getProperty("storeFile"))
                storePassword = keyProps.getProperty("storePassword")
                keyAlias = keyProps.getProperty("keyAlias")
                keyPassword = keyProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            signingConfig = signingConfigs.getByName("aurus")
            buildConfigField("String", "DEV_SERVER", "\"\"")
        }
        debug {
            signingConfig = signingConfigs.getByName("aurus")
            /* versión de prueba: usa el servidor de la PC (adb reverse tcp:8093 tcp:8093) */
            buildConfigField("String", "DEV_SERVER", "\"http://localhost:8093/poker/\"")
        }
    }
    buildFeatures { buildConfig = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}

dependencies {
    implementation(libs.androidx.credentials)
    implementation(libs.androidx.credentials.play)
    implementation(libs.googleid)
}
