import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

val localProps = Properties().apply {
    rootProject.file("local.properties").takeIf { it.exists() }?.inputStream()?.use(::load)
}
val keystore: String? = localProps.getProperty("signing.storeFile")

android {
    namespace = "com.tapprentice"
    compileSdk = libs.versions.compileSdk.get().toInt()

    defaultConfig {
        applicationId = "com.likhith.tapprentice"
        minSdk = libs.versions.minSdk.get().toInt()
        targetSdk = libs.versions.targetSdk.get().toInt()
        versionCode = 1
        versionName = "0.1.0"
        ndk { abiFilters += "arm64-v8a" }
    }

    // A release APK needs signing.storeFile, storePassword, keyAlias and keyPassword in local.properties.
    if (keystore != null) signingConfigs.create("release") {
        storeFile = rootProject.file(keystore)
        storePassword = localProps.getProperty("signing.storePassword")
        keyAlias = localProps.getProperty("signing.keyAlias")
        keyPassword = localProps.getProperty("signing.keyPassword")
    }
    buildTypes {
        release { if (keystore != null) signingConfig = signingConfigs.getByName("release") }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }
    buildFeatures { compose = true }
    packaging {
        resources { excludes += "/META-INF/{AL2.0,LGPL2.1}" }
        jniLibs { useLegacyPackaging = true }
    }
}

dependencies {
    implementation(project(":shared"))
    implementation(libs.androidx.core)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.savedstate)
    implementation(libs.material.icons)
    implementation(libs.coroutines.android)
    implementation(libs.ktor.okhttp)
    implementation(libs.sherpa.onnx)
}
