import java.util.Properties

plugins {
    id("com.android.application")
}

// Release signing comes from keystore.properties (local) or environment variables (CI).
// Without either, release builds are produced unsigned.
val signing = Properties().apply {
    val file = rootProject.file("keystore.properties")
    if (file.exists()) file.inputStream().use { load(it) }
}
fun signingValue(key: String, env: String): String? =
    signing.getProperty(key) ?: providers.environmentVariable(env).orNull

android {
    namespace = "io.github.pishone.vandiledger"
    compileSdk = 36

    defaultConfig {
        applicationId = "io.github.pishone.vandiledger"
        minSdk = 26
        targetSdk = 36
        versionCode = 2
        versionName = "1.1.0"
    }

    val storePath = signingValue("storeFile", "VL_KEYSTORE_FILE")
    if (storePath != null) {
        signingConfigs.create("release") {
            storeFile = file(storePath)
            storePassword = signingValue("storePassword", "VL_KEYSTORE_PASSWORD")
            keyAlias = signingValue("keyAlias", "VL_KEY_ALIAS")
            keyPassword = signingValue("keyPassword", "VL_KEYSTORE_PASSWORD")
        }
    }

    buildTypes {
        debug {
            // Lets a test build sit next to the real app without touching its data.
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            signingConfig = signingConfigs.findByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    lint {
        // English-only personal app: UI text lives next to the code that shows it.
        disable += setOf("SetTextI18n", "HardcodedText", "OldTargetApi", "GradleDependency", "AndroidGradlePluginVersion")
        warningsAsErrors = true
    }
}

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(21)
    }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20250517")
}
