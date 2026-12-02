plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.kapt")
}

android {
    namespace = "io.noetone.radio"
    compileSdk = 35

    defaultConfig {
        applicationId = "io.noetone.radio"
        minSdk = 29
        targetSdk = 35
        versionCode = 7
        versionName = "0.1.6-dev"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildFeatures { compose = true }
    sourceSets.named("main") {
        assets.srcDir(rootProject.file("protocol"))
        providers.gradleProperty("studioAssetsDir").orNull?.let { path ->
            val directory = rootProject.file(path)
            require(directory.resolve("studio/index.html").isFile) {
                "studioAssetsDir must contain studio/index.html"
            }
            assets.srcDir(directory)
        }
    }
    sourceSets.named("debug") {
        providers.gradleProperty("kokoroAssetsDir").orNull?.let { path ->
            val directory = rootProject.file(path)
            require(directory.resolve("kokoro/kokoro_int8_fp16.litertlm").isFile) {
                "kokoroAssetsDir must contain kokoro/kokoro_int8_fp16.litertlm"
            }
            assets.srcDir(directory)
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

kapt {
    arguments { arg("room.schemaLocation", layout.projectDirectory.dir("schemas").asFile.absolutePath) }
}

dependencies {
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.appcompat:appcompat:1.7.1")
    implementation("androidx.compose.material3:material3:1.3.1")
    implementation("androidx.compose.material:material-icons-core:1.7.5")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.8.7")
    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    kapt("androidx.room:room-compiler:2.6.1")
    implementation("androidx.media3:media3-session:1.5.1")
    implementation("androidx.media3:media3-exoplayer:1.5.1")
    implementation("com.google.mediapipe:tasks-audio:1.2.3")
    implementation("org.nanohttpd:nanohttpd:2.3.1")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    testImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
}
