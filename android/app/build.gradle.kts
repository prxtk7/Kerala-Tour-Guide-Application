plugins {
    alias(libs.plugins.android.application)
}

// Release API base URL (TECHNICAL_DESIGN §A4.1: release is HTTPS only). The production host is
// not chosen yet, so the default uses the reserved ".invalid" TLD and can never resolve.
// Override with -PkeralaExplorer.releaseApiBaseUrl=https://<host>/api/v1/ or a Gradle property.
val releaseApiBaseUrl: String = providers.gradleProperty("keralaExplorer.releaseApiBaseUrl")
    .getOrElse("https://api.example.invalid/api/v1/")
require(releaseApiBaseUrl.startsWith("https://") && releaseApiBaseUrl.endsWith("/")) {
    "keralaExplorer.releaseApiBaseUrl must use https:// and end with '/'"
}

android {
    namespace = "com.keralaexplorer.app"
    compileSdk = 37
    buildToolsVersion = "36.0.0"

    defaultConfig {
        applicationId = "com.keralaexplorer.app"
        minSdk = 26
        targetSdk = 37
        versionCode = 1
        versionName = "0.1.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        debug {
            // Emulator alias for the host's loopback (TECHNICAL_DESIGN §A4.1). Cleartext to this
            // host is allowed only by the debug source set's network_security_config.xml.
            buildConfigField("String", "API_BASE_URL", "\"http://10.0.2.2:8000/api/v1/\"")
        }
        release {
            isMinifyEnabled = false
            buildConfigField("String", "API_BASE_URL", "\"$releaseApiBaseUrl\"")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        buildConfig = true
        viewBinding = true
    }
}

dependencies {
    implementation(libs.androidx.appcompat)
    implementation(libs.material)
    implementation(libs.androidx.lifecycle.viewmodel)
    implementation(libs.androidx.lifecycle.livedata)
    implementation(libs.androidx.recyclerview)
    // MapLibre Native, OpenGL ES backend (DEVELOPMENT_PLAN Q-07; TECHNICAL_DESIGN §A4).
    implementation(libs.maplibre.android.opengl)
    implementation(libs.retrofit)
    implementation(libs.retrofit.converter.gson)
    implementation(libs.okhttp)

    testImplementation(libs.junit)
    testImplementation(libs.okhttp.mockwebserver)

    // Instrumented tests on the API 37 emulator, including AC-005 (DEVELOPMENT_PLAN Phase 3, M2).
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.okhttp.mockwebserver)
}
