plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
android {
    namespace = "com.pocketbudget"
    compileSdk = 34
    // One permanent signing key, so every new build installs as an UPDATE and keeps your data
    lint {
        checkReleaseBuilds = false
        abortOnError = false
    }
    val pbKey = file("pocketbudget.jks")
    signingConfigs {
        if (pbKey.exists()) {
            create("pb") {
                storeFile = pbKey
                storeType = "pkcs12"
                storePassword = "pocketbudget"
                keyAlias = "pocketbudget"
                keyPassword = "pocketbudget"
            }
        }
    }
    buildTypes {
        getByName("debug") {
            if (pbKey.exists()) signingConfig = signingConfigs.getByName("pb")
        }
        getByName("release") {
            isMinifyEnabled = false
            signingConfig = if (pbKey.exists()) signingConfigs.getByName("pb") else signingConfigs.getByName("debug")
        }
    }
    defaultConfig {
        applicationId = "com.pocketbudget.tracker"
        minSdk = 26
        targetSdk = 34
        versionCode = (System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 1)
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
        versionName = "1." + (System.getenv("GITHUB_RUN_NUMBER") ?: "0")
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    // Reads text from screenshots on the phone itself
    implementation("com.google.mlkit:text-recognition:16.0.0")
}
