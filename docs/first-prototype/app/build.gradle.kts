plugins { id("com.android.application"); id("org.jetbrains.kotlin.android") }
android {
    namespace = "app.langosta.maqueta"
    compileSdk = 35
    buildToolsVersion = "35.0.0"
    defaultConfig {
        applicationId = "app.langosta.maqueta"
        minSdk = 29
        targetSdk = 34
        versionCode = 1
        versionName = "0.1-maqueta"
        // -Psecure=false solo para poder hacer capturas al probar
        resValue("bool", "secure", (findProperty("secure") ?: "true").toString())
    }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
}
