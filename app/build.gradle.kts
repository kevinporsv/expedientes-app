plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.torogozstudio.expedientes"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.torogozstudio.expedientes"
        minSdk = 26
        targetSdk = 35
        versionCode = 7
        versionName = "1.4.0"
        // Enlace de la web (termina en /exec). En GitHub viene de la variable WEB_URL; si está vacío, la app lo pide la primera vez.
        buildConfigField("String", "WEB_URL", "\"" + (System.getenv("WEB_URL") ?: "").trim() + "\"")
        buildConfigField("String", "REPO", "\"" + (System.getenv("GITHUB_REPOSITORY") ?: "kevinporsv/expedientes-app") + "\"")
    }

    // Llave de firma: firma/expedientes.p12 (protegida con contraseña). La contraseña viene de KS_PASS
    // (en GitHub es el secreto KEYSTORE_PASSWORD). Sin ella, el release se firma con la llave de depuración.
    val llave = rootProject.file("firma/expedientes.p12")
    val claveLlave: String? = System.getenv("KS_PASS")
    signingConfigs {
        create("expedientes") {
            if (llave.exists() && !claveLlave.isNullOrEmpty()) {
                storeFile = llave
                storeType = "PKCS12"
                storePassword = claveLlave
                keyAlias = "expedientes"
                keyPassword = claveLlave
            }
        }
    }

    buildTypes {
        release {
            signingConfig = if (llave.exists() && !claveLlave.isNullOrEmpty()) signingConfigs.getByName("expedientes")
                            else signingConfigs.getByName("debug")
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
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
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.activity:activity-ktx:1.9.3")
    implementation("androidx.browser:browser:1.8.0")
    implementation("androidx.biometric:biometric:1.1.0")
    // Trusted Web Activity: la web a pantalla completa, sin barra de direcciones
    implementation("com.google.androidbrowserhelper:androidbrowserhelper:2.5.0")
}
