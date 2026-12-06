import java.util.Properties
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

// The version lives in version.properties so the release workflow can check it against the tag.
val versionProps = Properties().apply { file("../version.properties").inputStream().use { load(it) } }

android {
    namespace = "dev.legato.android"
    compileSdk = 36

    defaultConfig {
        applicationId = "dev.legato.android"
        minSdk = 28
        targetSdk = 35
        versionCode = versionProps.getProperty("versionCode").toInt()
        versionName = versionProps.getProperty("versionName")
        // Where the in-app updater looks for new releases. CI passes the repository it runs in.
        val repo = (findProperty("legato.repo") as String?) ?: "arantesvictorl/legato"
        buildConfigField("String", "UPDATE_REPO", "\"$repo\"")
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    // Android only installs an update signed with the same key as the installed app, so releases
    // are signed with one private key the release workflow takes from repository secrets.
    // Without it (a local build, CI checks) the release build falls back to the debug key.
    val keystorePath = System.getenv("LEGATO_KEYSTORE_FILE")
    signingConfigs {
        if (keystorePath != null) {
            create("release") {
                storeFile = file(keystorePath)
                storePassword = System.getenv("LEGATO_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("LEGATO_KEY_ALIAS") ?: "legato"
                keyPassword = System.getenv("LEGATO_KEYSTORE_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
            isMinifyEnabled = false
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin { compilerOptions { jvmTarget.set(JvmTarget.JVM_17) } }

dependencies {
    implementation(project(":core"))
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.core.ktx)
}
