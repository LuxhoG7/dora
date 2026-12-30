plugins { id("com.android.application"); id("org.jetbrains.kotlin.android") }
base { archivesName.set("app-mobile-arm64-v8a") }
android {
    namespace = "app.series.mobile"
    compileSdk = 35
    defaultConfig {
        applicationId = "app.series.mobile"
        minSdk = 23
        targetSdk = 34
        versionCode = 1
        versionName = "1.0"
        ndk { abiFilters += listOf("arm64-v8a") }
    }
    // Firma de depuración: sirve para instalar en tus equipos, no para publicar.
    buildTypes { release { signingConfig = signingConfigs.getByName("debug") } }
    lint { checkReleaseBuilds = false }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
}
dependencies { implementation(project(":player")) }
