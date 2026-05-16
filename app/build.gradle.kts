import java.util.Properties

val localProps = Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.exists()) {
        f.inputStream().use { load(it) }
    }
}

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
}

fun configValue(name: String, defaultValue: String = ""): String {
    return (project.findProperty(name) as String?)
        ?: localProps.getProperty(name)
        ?: providers.environmentVariable(name).orNull
        ?: defaultValue
}

fun String.asBuildConfigString(): String {
    return "\"" + replace("\\", "\\\\").replace("\"", "\\\"") + "\""
}

val yandexMapkitKey = configValue("YANDEX_MAPKIT_KEY").trim()
val yandexGeocoderKey = configValue("YANDEX_GEOCODER_KEY").trim()
val backendBaseUrl = configValue("BACKEND_BASE_URL", "http://10.0.2.2:8080").trim()
val offlineAlertSigningSecret = configValue(
    "OFFLINE_ALERT_SIGNING_SECRET",
    "mash-emergency-debug-offline-signing-secret-change-before-release"
).trim()

android {
    namespace = "com.example.MashEmergency"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.example.MashEmergency"
        minSdk = 29
        targetSdk = 36
        versionCode = 1
        versionName = "1.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        buildConfigField("String", "YANDEX_GEOCODER_KEY", yandexGeocoderKey.asBuildConfigString())
        buildConfigField("String", "YANDEX_MAPKIT_KEY", yandexMapkitKey.asBuildConfigString())
        buildConfigField("String", "BACKEND_BASE_URL", backendBaseUrl.asBuildConfigString())
        buildConfigField("String", "OFFLINE_ALERT_SIGNING_SECRET", offlineAlertSigningSecret.asBuildConfigString())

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
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    kotlinOptions {
        jvmTarget = "11"
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
}

dependencies {
    implementation("androidx.room:room-runtime:2.6.1")
    ksp("androidx.room:room-compiler:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    implementation("com.google.android.gms:play-services-location:21.3.0")
    implementation("com.yandex.android:maps.mobile:4.6.1-full")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.google.android.gms:play-services-location:21.3.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.compose.ui:ui:1.7.4")
    implementation("androidx.compose.material3:material3:1.3.0")
    implementation("androidx.navigation:navigation-compose:2.8.3")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.6")
    implementation("androidx.datastore:datastore-preferences:1.1.1")
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.camera.core)
    implementation(libs.androidx.compose.remote.creation.compose)
    implementation(libs.androidx.ui)
    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    debugImplementation(libs.androidx.compose.ui.tooling)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}
