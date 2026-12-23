// Instagram de mentira, só para o teste no emulador: mesmo pacote e mesmos nomes de tela.
plugins { id("com.android.application"); id("org.jetbrains.kotlin.android") }
android {
    namespace = "com.instagram.android"
    compileSdk = 35
    defaultConfig { applicationId = "com.instagram.android"; minSdk = 26; targetSdk = 35; versionCode = 1; versionName = "teste" }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
}
