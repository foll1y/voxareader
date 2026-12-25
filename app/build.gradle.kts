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
        versionCode = 7
        versionName = "0.3.2"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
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
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

val sherpaOnnxAar = file("libs/sherpa-onnx-2.0.4.aar")
val downloadSherpaOnnxAar by tasks.registering {
    outputs.file(sherpaOnnxAar)
    doLast {
        if (!sherpaOnnxAar.exists() || sherpaOnnxAar.length() < 10_000_000L) {
            sherpaOnnxAar.parentFile.mkdirs()
            val url = uri("https://github.com/k2-fsa/sherpa-onnx/releases/download/v2.0.4/sherpa-onnx-2.0.4.aar").toURL()
            val tmp = File(sherpaOnnxAar.parentFile, "${sherpaOnnxAar.name}.tmp")
            logger.lifecycle("Downloading sherpa-onnx-2.0.4.aar...")
            url.openStream().use { input ->
                tmp.outputStream().use { output -> input.copyTo(output) }
            }
            if (sherpaOnnxAar.exists()) sherpaOnnxAar.delete()
            check(tmp.renameTo(sherpaOnnxAar)) { "Failed to move downloaded sherpa-onnx AAR" }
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
}
