// Aplicativo só para a conferência no GitHub: usa o mesmo motor de live do SkyLive com uma imagem desenhada, sem drone.
// Não vai dentro do SkyLive.
plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
}

android {
    namespace = "br.com.dennys.prova"
    compileSdk = 35
    defaultConfig { applicationId = "br.com.dennys.prova"; minSdk = 28; targetSdk = 35; versionCode = 1; versionName = "1" }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies { implementation(project(":live:engine")) }
