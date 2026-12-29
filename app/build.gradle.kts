plugins { id("com.android.application"); id("org.jetbrains.kotlin.android") }
android {
 namespace = "com.snapbutton.app"
 compileSdk = 36
 defaultConfig { applicationId = "com.snapbutton.app"; minSdk = 29; targetSdk = 36; versionCode = 2; versionName = "1.1" }
    signingConfigs {
        if (System.getenv("SNAP_KEYSTORE") != null) {
            create("upload") {
                storeFile = file(requireNotNull(System.getenv("SNAP_KEYSTORE")))
                storePassword = requireNotNull(System.getenv("SNAP_STORE_PASSWORD"))
                keyAlias = requireNotNull(System.getenv("SNAP_KEY_ALIAS"))
                keyPassword = requireNotNull(System.getenv("SNAP_KEY_PASSWORD"))
            }
        }
    }
    buildTypes.getByName("release") {
        signingConfig = signingConfigs.findByName("upload")
    }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
}
dependencies { testImplementation("junit:junit:4.13.2"); implementation("androidx.core:core-ktx:1.15.0"); implementation("androidx.appcompat:appcompat:1.7.0") }
