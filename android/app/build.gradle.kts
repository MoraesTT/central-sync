plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "br.central.app"
    compileSdk = 36
    defaultConfig {
        applicationId = "br.central.app"
        minSdk = 26
        targetSdk = 35
        versionCode = 14
        versionName = "1.3"
        // Arquivo público e cifrado; só abre com a chave importada no aparelho.
        buildConfigField("String", "DADOS_URL", "\"https://raw.githubusercontent.com/MoraesTT/central-sync/dados/inbox.enc.json\"")
        buildConfigField("String", "EVENTOS_URL", "\"https://raw.githubusercontent.com/MoraesTT/central-sync/claude/project-thread-86oyao/eventos.enc.json\"")
    }
    flavorDimensions += "reels"
    productFlavors {
        // Instala direto pelo celular. Freia o app inteiro (tempo e horário).
        create("simples") { dimension = "reels"; buildConfigField("boolean", "TEM_BARREIRA", "false") }
        // Usa serviço de acessibilidade para sair só da tela do Reels/Shorts. No Brasil o Play Protect
        // bloqueia esse tipo de APK baixado no celular: instala por adb. Versão maior = atualiza a simples.
        create("completo") { dimension = "reels"; versionCode = 1014; versionNameSuffix = "-reels"; buildConfigField("boolean", "TEM_BARREIRA", "true") }
    }
    buildTypes {
        release { isMinifyEnabled = true; isShrinkResources = true; proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "regras.pro") }
        // O mesmo APK enxuto da release, assinado com a chave de teste e com a config de teste (src/prova).
        create("prova") {
            initWith(getByName("release")); signingConfig = signingConfigs.getByName("debug")
            buildConfigField("String", "DADOS_URL", "\"http://10.0.2.2:8099/inbox.enc.json\"")
        }
    }
    buildFeatures { compose = true; buildConfig = true }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
    lint { abortOnError = true; checkReleaseBuilds = false }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.core:core-ktx:1.15.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
