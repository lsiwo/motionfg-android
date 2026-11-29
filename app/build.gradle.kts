plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

val android13CompatBuild = providers.gradleProperty("motionfg.android13Compat")
    .map { it.toBoolean() }
    .getOrElse(false)
val releaseVersionName = "1.1.7"

val releaseKeystorePath = providers.environmentVariable("MOTION_FG_KEYSTORE").orNull
val releaseStorePassword = providers.environmentVariable("MOTION_FG_STORE_PASS").orNull
val releaseKeyAlias = providers.environmentVariable("MOTION_FG_KEY_ALIAS").orNull
val releaseKeyPassword = providers.environmentVariable("MOTION_FG_KEY_PASS").orNull
val hasReleaseSigning = listOf(releaseKeystorePath, releaseStorePassword, releaseKeyAlias, releaseKeyPassword).all { !it.isNullOrBlank() }

android {
    namespace = "dev.lsiwo.motionfg"
    // Compose BOM 2026.09.00 / Compose 1.12.1 require compileSdk 37.
    // Normal builds target 35. A separate, non-release API 33 test build can
    // target 31 to verify whether Android 13 permits the legacy SurfaceControl
    // reflection path for max-target-S non-SDK APIs.
    compileSdk = 37
    buildToolsVersion = "36.0.0"

    // AGP 9 built-in Kotlin compiles the three Compose screens. The renderer and
    // capture pipeline remain Java; no Kotlin Android Gradle plugin is applied.
    enableKotlin = true

    defaultConfig {
        applicationId = if (android13CompatBuild) "dev.lsiwo.motionfg.android13test" else "dev.lsiwo.motionfg"
        minSdk = 33
        targetSdk = if (android13CompatBuild) 31 else 35
        maxSdk = if (android13CompatBuild) 33 else null
        versionCode = 34
        versionName = if (android13CompatBuild) "$releaseVersionName-android13-test" else releaseVersionName
    }

    // RC9 intentionally keeps its existing source layout in M1. Moving to
    // app/src/main is a separate release-structure change, not a build migration.
    sourceSets {
        getByName("main") {
            manifest.srcFile("AndroidManifest.xml")
            java.directories.clear()
            java.directories.add("java")
            kotlin.directories.clear()
            kotlin.directories.add("kotlin")
            res.directories.clear()
            res.directories.add("res")
            assets.directories.clear()
            assets.directories.add("assets")
        }
    }

    // Compose 1.12.x artifacts contain JVM 11 bytecode. AGP 9 built-in Kotlin
    // follows targetCompatibility, so Java and Kotlin must target the same JVM.
    // Runtime baseline is Android 13 (API 33); renderer source remains Java and uses no Java 11 APIs.
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }

    buildFeatures {
        buildConfig = false
        compose = true
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = file(releaseKeystorePath!!)
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildTypes {
        getByName("release") {
            // Keep shrinking disabled until device/instrumentation coverage is available.
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            if (hasReleaseSigning) signingConfig = signingConfigs.getByName("release")
        }
    }

    lint {
        // Ignore PropertyEscape only for the generated, host-specific local.properties.
        lintConfig = rootProject.file("lint.xml")
        abortOnError = true
        checkReleaseBuilds = true
    }
}

// AGP registers :app:test itself. Keep the RC9 source smoke suite under a
// distinct task name to avoid colliding with AGP's Android test lifecycle.
val windowsHost = System.getProperty("os.name").startsWith("Windows", ignoreCase = true)

// Prefer native PowerShell on Windows. Calling WSL's `bash` with a Win32
// C:\... argument loses backslashes during command-line translation.
tasks.register<Exec>("verifySource") {
    group = "verification"
    description = "Runs the existing RC9 Java and Python smoke-test suite."
    workingDir(rootProject.projectDir)
    if (windowsHost) {
        commandLine(
            "powershell.exe", "-NoLogo", "-NoProfile", "-ExecutionPolicy", "Bypass",
            "-File", rootProject.file("tools/verify.ps1").absolutePath
        )
    } else {
        commandLine("bash", rootProject.file("verify.sh").absolutePath)
    }
}

tasks.register<Exec>("verifyBuildParity") {
    group = "verification"
    description = "Builds RC9 with Gradle and the legacy toolchain, then compares package inputs and metadata."
    dependsOn("assembleDebug")
    workingDir(rootProject.projectDir)
    if (windowsHost) {
        commandLine(
            "powershell.exe", "-NoLogo", "-NoProfile", "-ExecutionPolicy", "Bypass",
            "-File", rootProject.file("tools/verify_build_parity.ps1").absolutePath
        )
    } else {
        commandLine("bash", rootProject.file("tools/verify_build_parity.sh").absolutePath)
    }
}


tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
}


dependencies {
    implementation(platform("androidx.compose:compose-bom:2026.09.00"))
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.lifecycle:lifecycle-viewmodel:2.11.1")
}
