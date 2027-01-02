import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kmp.library)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
}

kotlin {
    android {
        namespace = "com.tapprentice.shared"
        compileSdk = libs.versions.compileSdk.get().toInt()
        minSdk = libs.versions.minSdk.get().toInt()
        compilerOptions { jvmTarget.set(JvmTarget.JVM_21) }
        // Puts the fonts in the app.
        androidResources.enable = true
        withHostTest {}
    }
    listOf(iosArm64(), iosSimulatorArm64()).forEach {
        it.binaries.framework {
            baseName = "Shared"
            isStatic = true
        }
    }

    sourceSets {
        commonMain.dependencies {
            api(compose.runtime)
            api(compose.foundation)
            api(compose.material3)
            api(compose.ui)
            implementation(compose.components.resources)
            api(libs.coroutines.core)
            api(libs.ktor.core)
            api(libs.serialization.json)
            api(libs.kotlinx.datetime)
            implementation(libs.material.icons)
            implementation(libs.room.runtime)
            implementation(libs.sqlite.bundled)
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.ktor.mock)
        }
        androidMain.dependencies { implementation(libs.androidx.webkit) }
        iosMain.dependencies { implementation(libs.ktor.darwin) }
    }
}

compose.resources { packageOfResClass = "com.tapprentice.resources" }

// Saved so that a later version can be checked against what is on people's phones.
ksp { arg("room.schemaLocation", "$projectDir/schemas") }

dependencies {
    listOf("kspAndroid", "kspIosArm64", "kspIosSimulatorArm64").forEach { add(it, libs.room.compiler) }
}
