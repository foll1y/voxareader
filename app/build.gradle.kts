import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.UUID

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

android {
    namespace = "com.voxareader.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.voxareader.app"
        minSdk = 26
        targetSdk = 35
        versionCode = 10
        versionName = "0.5.1"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a")
        }
    }

    fun signingProp(propName: String, envName: String): String? =
        providers.gradleProperty(propName).orNull?.takeIf { it.isNotBlank() }
            ?: providers.environmentVariable(envName).orNull?.takeIf { it.isNotBlank() }

    val ksPath = signingProp("voxa.keystore.path", "VOXA_KEYSTORE_PATH")
    val ksPassword = signingProp("voxa.keystore.password", "VOXA_KEYSTORE_PASSWORD")
    val keyAliasVal = signingProp("voxa.key.alias", "VOXA_KEY_ALIAS")
    val keyPasswordVal = signingProp("voxa.key.password", "VOXA_KEY_PASSWORD")
    val anySigningPropSet = listOf(ksPath, ksPassword, keyAliasVal, keyPasswordVal).any { !it.isNullOrBlank() }
    val hasReleaseSigning = if (anySigningPropSet) {
        if (ksPath.isNullOrBlank() ||
            ksPassword.isNullOrBlank() ||
            keyAliasVal.isNullOrBlank() ||
            keyPasswordVal.isNullOrBlank() ||
            !file(ksPath).exists()
        ) {
            throw GradleException(
                "Incomplete or invalid release signing configuration: provide all 4 " +
                    "VOXA_KEYSTORE_PATH/PASSWORD/KEY_ALIAS/KEY_PASSWORD values and ensure the keystore file exists."
            )
        }
        true
    } else {
        false
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = file(ksPath!!)
                storePassword = ksPassword
                keyAlias = keyAliasVal
                keyPassword = keyPasswordVal
                enableV1Signing = true
                enableV2Signing = true
                enableV3Signing = true
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = if (hasReleaseSigning) {
                signingConfigs.getByName("release")
            } else {
                null
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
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
        compose = true
        buildConfig = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }

    sourceSets {
        getByName("androidTest").assets.srcDir("$projectDir/schemas")
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

val sherpaOnnxAar = file("libs/sherpa-onnx-2.0.4.aar")
val expectedSherpaOnnxSha256 = "1a0408dd0b315e20c2f7a340476c56e5581e923f44e0dc38e9f7750640905efc"

fun sha256Hex(file: File): String {
    val digest = MessageDigest.getInstance("SHA-256")
    file.inputStream().use { input ->
        val buf = ByteArray(64 * 1024)
        while (true) {
            val read = input.read(buf)
            if (read == -1) break
            digest.update(buf, 0, read)
        }
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
}

val downloadSherpaOnnxAar by tasks.registering {
    inputs.property("expectedSha256", expectedSherpaOnnxSha256)
    outputs.file(sherpaOnnxAar)
    outputs.upToDateWhen {
        sherpaOnnxAar.exists() && sha256Hex(sherpaOnnxAar).equals(expectedSherpaOnnxSha256, ignoreCase = true)
    }
    doLast {
        if (sherpaOnnxAar.exists()) {
            val actual = sha256Hex(sherpaOnnxAar)
            if (!actual.equals(expectedSherpaOnnxSha256, ignoreCase = true)) {
                throw GradleException(
                    "SHA-256 mismatch for ${sherpaOnnxAar.name}: expected $expectedSherpaOnnxSha256, actual $actual. " +
                        "Delete the file and re-run build.",
                )
            }
            logger.lifecycle("Verified ${sherpaOnnxAar.name} SHA-256: $actual")
            return@doLast
        }
        sherpaOnnxAar.parentFile.mkdirs()
        val url = uri("https://github.com/k2-fsa/sherpa-onnx/releases/download/v2.0.4/sherpa-onnx-2.0.4.aar").toURL()
        val tmp = File(sherpaOnnxAar.parentFile, "${sherpaOnnxAar.name}.${UUID.randomUUID()}.tmp")
        try {
            logger.lifecycle("Downloading sherpa-onnx-2.0.4.aar...")
            url.openStream().use { input ->
                tmp.outputStream().use { output -> input.copyTo(output) }
            }
            val actual = sha256Hex(tmp)
            if (!actual.equals(expectedSherpaOnnxSha256, ignoreCase = true)) {
                throw GradleException(
                    "Downloaded ${sherpaOnnxAar.name} SHA-256 mismatch: expected $expectedSherpaOnnxSha256, actual $actual.",
                )
            }
            try {
                Files.move(
                    tmp.toPath(),
                    sherpaOnnxAar.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE,
                )
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(
                    tmp.toPath(),
                    sherpaOnnxAar.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                )
            }
            logger.lifecycle("Downloaded and verified ${sherpaOnnxAar.name} SHA-256: $actual")
        } finally {
            if (tmp.exists()) tmp.delete()
        }
    }
}

tasks.named("preBuild") {
    dependsOn(downloadSherpaOnnxAar)
}

dependencies {
    implementation(files(sherpaOnnxAar) { builtBy(downloadSherpaOnnxAar) })
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.webkit)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    debugImplementation(libs.androidx.compose.ui.tooling)

    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    implementation(libs.androidx.datastore.preferences)

    implementation(libs.androidx.media3.exoplayer)
    implementation(libs.androidx.media3.session)
    implementation(libs.androidx.media3.common)

    implementation(libs.okhttp)
    implementation(libs.jsoup)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.coroutines.guava)
    implementation(libs.commons.compress)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.okhttp.mockwebserver)

    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.room.testing)
    androidTestImplementation(libs.kotlinx.coroutines.test)
}
