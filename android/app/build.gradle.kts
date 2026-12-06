import java.net.URI
import java.security.MessageDigest
import java.util.Properties
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

// version.properties holds the major.minor people see. CI appends its build number, which is also
// the versionCode, so every published build is newer than the one before it.
val versionProps = Properties().apply { file("../version.properties").inputStream().use { load(it) } }
val buildNumber = (findProperty("legato.build") as String?)?.toIntOrNull() ?: 0

android {
    namespace = "dev.legato.android"
    compileSdk = 36

    defaultConfig {
        applicationId = "dev.legato.android"
        minSdk = 28
        targetSdk = 35
        versionCode = maxOf(buildNumber, 1)
        versionName = "${versionProps.getProperty("version")}.$buildNumber"
        // Where the in-app updater looks for new releases. CI passes the repository it runs in.
        val repo = (findProperty("legato.repo") as String?) ?: "arantesvictorl/legato"
        buildConfigField("String", "UPDATE_REPO", "\"$repo\"")
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    // Android only installs an update signed with the same key as the installed app, so every
    // build, from CI or from a laptop, is signed with the key in keystore/. See keystore/README.md.
    signingConfigs {
        create("legato") {
            storeFile = file("../keystore/legato.keystore")
            storePassword = "legato-android"
            keyAlias = "legato"
            keyPassword = "legato-android"
        }
    }

    // The speech runtime ships native code for four ABIs, about 30 MB each. Filters set in
    // defaultConfig and in a build type add up, so each build type names its own.
    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("legato")
            // x86_64 as well, so a debug build runs on an emulator.
            ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
        }
        release {
            signingConfig = signingConfigs.getByName("legato")
            isMinifyEnabled = false
            ndk { abiFilters += listOf("arm64-v8a") }
        }
    }

    packaging {
        // The AAR also carries its C and C++ bindings. Kotlin only loads the JNI library.
        jniLibs {
            excludes += setOf("**/libsherpa-onnx-c-api.so", "**/libsherpa-onnx-cxx-api.so")
        }
    }

    lint {
        // The release workflow must not stop at a lint finding nobody could see beforehand.
        checkReleaseBuilds = false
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

/** Downloads one file and checks its hash. The result goes into the build cache. */
@CacheableTask
abstract class FetchFile : DefaultTask() {
    @get:Input
    abstract val url: Property<String>

    @get:Input
    abstract val sha256: Property<String>

    @get:OutputFile
    abstract val target: RegularFileProperty

    @TaskAction
    fun fetch() {
        val file = target.get().asFile
        if (file.isFile && digest(file) == sha256.get()) return
        file.parentFile.mkdirs()
        val part = File(file.parentFile, file.name + ".part")
        var failure: Exception? = null
        for (attempt in 1..3) {
            try {
                URI(url.get()).toURL().openStream().use { input ->
                    part.outputStream().use { output -> input.copyTo(output) }
                }
                val found = digest(part)
                if (found != sha256.get()) {
                    throw GradleException("${url.get()} has SHA-256 $found, expected ${sha256.get()}")
                }
                file.delete()
                if (!part.renameTo(file)) throw GradleException("Cannot write ${file.path}")
                return
            } catch (e: Exception) {
                failure = e
                part.delete()
            }
        }
        throw GradleException("Could not download ${url.get()}", failure)
    }

    private fun digest(file: File): String {
        val hash = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(1 shl 16)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                hash.update(buffer, 0, read)
            }
        }
        return hash.digest().joinToString("") { "%02x".format(it) }
    }
}

// sherpa-onnx, which runs the local speech model, publishes its Android library on GitHub
// and not on Maven. It is fetched once into app/libs, which git ignores.
val sherpaOnnxVersion = "2.0.3"
val fetchSherpaOnnx = tasks.register<FetchFile>("fetchSherpaOnnx") {
    url.set(
        "https://github.com/k2-fsa/sherpa-onnx/releases/download/" +
            "v$sherpaOnnxVersion/sherpa-onnx-$sherpaOnnxVersion.aar"
    )
    sha256.set("4c766e2e74c9d33d595338c21fe3b305c73ba45d47e96a235675c33142a2ec50")
    target.set(layout.projectDirectory.file("libs/sherpa-onnx-$sherpaOnnxVersion.aar"))
}
tasks.named("preBuild") { dependsOn(fetchSherpaOnnx) }

dependencies {
    implementation(project(":core"))
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.animation)
    implementation(libs.compose.material3)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.core.ktx)
    // The overlay window brings its own lifecycle and saved-state owners for Compose.
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.savedstate)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.okhttp)
    // Taken from the task's output, so whatever reads the classpath waits for the download.
    implementation(files(fetchSherpaOnnx.flatMap { it.target }))
}
