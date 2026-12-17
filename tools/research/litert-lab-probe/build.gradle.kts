plugins {
    id("com.android.application") version "9.5.2"
}
android {
    namespace = "dev.lsiwo.motionfg.research"
    compileSdk = 36
    buildToolsVersion = "36.0.0"
    defaultConfig {
        applicationId = "dev.lsiwo.motionfg.research.probe"
        minSdk = 34
        targetSdk = 35
        versionCode = 1
        versionName = "lab-1"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    androidResources {
        noCompress += "tflite"
    }
}
dependencies {
    implementation("com.google.ai.edge.litert:litert:2.4.1")
}
