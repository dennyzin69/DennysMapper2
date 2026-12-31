plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
}

android {
    namespace = "br.com.dennysmapper.drone.dji"
    compileSdk = 35
    defaultConfig { minSdk = 28 }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    api(project(":core:drone-api"))
    // Combinação indicada pela DJI: o pacote "provided" traz as interfaces e o principal, a implementação.
    compileOnly(libs.dji.provided)
    implementation(libs.dji.aircraft)
    runtimeOnly(libs.dji.network)
    // A SDK usa esta biblioteca ao iniciar, mas não a declara. Sem ela o app fecha com NoClassDefFoundError.
    runtimeOnly(libs.xcrash)
}
