plugins { id("com.android.application"); id("org.jetbrains.kotlin.android") }
android {
    namespace = "app.clawcharm"
    compileSdk = 35
    buildToolsVersion = "35.0.0"
    defaultConfig {
        applicationId = "app.clawcharm"
        minSdk = 29
        targetSdk = 34
        versionCode = 54
        versionName = "3.15.0"
        // -Psecure=false solo para poder hacer capturas al probar
        resValue("bool", "secure", (findProperty("secure") ?: "true").toString())
        buildConfigField("boolean", "PRUEBA", ((findProperty("secure") ?: "true").toString() != "true").toString())
    }
    buildTypes { release { isMinifyEnabled = true; isShrinkResources = true; signingConfig = signingConfigs.getByName("debug")
        proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt")) } }
    buildFeatures { buildConfig = true }
    lint { checkReleaseBuilds = false }
    packaging { resources.excludes += listOf("META-INF/**", "org/bouncycastle/**") }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
    // Las pruebas van en el ordenador, sin móvil: lo de Android que se cuele devuelve un valor vacío.
    testOptions { unitTests.isReturnDefaultValues = true }
}
dependencies {
    implementation("org.bouncycastle:bcprov-jdk18on:1.79")
    implementation("com.google.android.material:material:1.13.0")
    testImplementation("junit:junit:4.13.2")
    // El JSON de Android está vacío en las pruebas del ordenador: este es el de verdad.
    testImplementation("org.json:json:20240303")
}
