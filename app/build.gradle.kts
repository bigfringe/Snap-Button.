plugins { id("com.android.application"); id("org.jetbrains.kotlin.android") }
android {
 namespace = "com.snapbutton.app"
 compileSdk = 36
 defaultConfig { applicationId = "com.snapbutton.app"; minSdk = 29; targetSdk = 36; versionCode = 1; versionName = "1.0" }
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


val prepareLaunchEye by tasks.registering(Copy::class) {
    from(rootProject.file("Think_Atlas_Closing_Eye.mp4"))
    into(layout.buildDirectory.dir("generated/launchEye/res/raw"))
    rename { "think_atlas_closing_eye.mp4" }
}
android.sourceSets.getByName("main").res.srcDir(layout.buildDirectory.dir("generated/launchEye/res"))
tasks.named("preBuild").configure { dependsOn(prepareLaunchEye) }
