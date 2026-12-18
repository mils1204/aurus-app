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
        versionCode = 1          // subir en cada APK nueva (y "apk.version" en config.json)
        versionName = "1.0"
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
        }
        debug {
            signingConfig = signingConfigs.getByName("aurus")
        }
    }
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
