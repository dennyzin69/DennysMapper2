import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

// Assinatura do release: crie keystore.properties (não versionado) com
// storeFile, storePassword, keyAlias e keyPassword.
val signing = Properties().apply {
    rootProject.file("keystore.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
}

android {
    namespace = "br.com.dennysmapper.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "br.com.dennysmapper"
        // API 28: o leitor de Shapefile usa métodos de ByteBuffer ausentes antes dela.
        minSdk = 28
        targetSdk = 35
        // Cada compilação no GitHub recebe um número maior, para o Android aceitar a atualização por cima.
        versionCode = 100 + (System.getenv("BUILD_NUMBER")?.toIntOrNull() ?: 0)
        versionName = "0.15.0"
        // A versão aparece junto do nome, embaixo do ícone.
        manifestPlaceholders["APP_LABEL"] = "SkyMap $versionName"
        buildConfigField("String", "BUILD_DATE", "\"${LocalDate.now().format(DateTimeFormatter.ofPattern("dd/MM/yyyy"))}\"")

        // App Key da DJI: criada em developer.dji.com para o pacote br.com.dennysmapper.
        // Fica fora do código, na variável de ambiente (ou segredo do GitHub) DJI_APP_KEY.
        val djiKey = System.getenv("DJI_APP_KEY").orEmpty().trim()
        manifestPlaceholders["DJI_APP_KEY"] = djiKey
        buildConfigField("boolean", "HAS_DJI_KEY", djiKey.isNotEmpty().toString())
        // A SDK da DJI só traz bibliotecas nativas para arm64.
        ndk { abiFilters += "arm64-v8a" }
    }
    // Local fixo: o padrão do Android muda conforme o computador, e uma assinatura diferente impede atualizar por cima.
    val testKey = File(System.getenv("HOME") ?: System.getProperty("user.home"), ".android/debug.keystore")
    if (testKey.exists()) signingConfigs.getByName("debug") {
        storeFile = testKey
        storePassword = "android"
        keyAlias = "androiddebugkey"
        keyPassword = "android"
    }
    if (signing.isNotEmpty()) signingConfigs.create("release") {
        storeFile = rootProject.file(signing.getProperty("storeFile"))
        storePassword = signing.getProperty("storePassword")
        keyAlias = signing.getProperty("keyAlias")
        keyPassword = signing.getProperty("keyPassword")
    }
    buildTypes {
        release { signingConfigs.findByName("release")?.let { signingConfig = it } }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    packaging {
        jniLibs {
            // A DJI exige bibliotecas extraídas e sem remoção de símbolos; removê-los impede a SDK de abrir.
            useLegacyPackaging = true
            keepDebugSymbols += "**/*.so"
            pickFirsts += "lib/arm64-v8a/libc++_shared.so"
        }
        resources.excludes += setOf("META-INF/DEPENDENCIES", "META-INF/LICENSE*", "META-INF/NOTICE*", "META-INF/INDEX.LIST", "META-INF/*.kotlin_module")
    }
}

dependencies {
    implementation(project(":core:planner"))
    implementation(project(":core:gis-io"))
    implementation(project(":core:drone-api"))
    implementation(project(":drone:dji"))
    implementation(libs.maplibre)
    implementation(libs.okhttp)
    implementation(libs.lifecycle.runtime.compose)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.coroutines.android)
    implementation(libs.compose.material3)
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.viewmodel.compose)
    testImplementation(libs.junit)
}
