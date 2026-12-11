plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

val releaseKeystorePath = providers.environmentVariable("MOTION_FG_KEYSTORE").orNull
val releaseStorePassword = providers.environmentVariable("MOTION_FG_STORE_PASS").orNull
val releaseKeyAlias = providers.environmentVariable("MOTION_FG_KEY_ALIAS").orNull
val releaseKeyPassword = providers.environmentVariable("MOTION_FG_KEY_PASS").orNull
val hasReleaseSigning = listOf(releaseKeystorePath, releaseStorePassword, releaseKeyAlias, releaseKeyPassword).all { !it.isNullOrBlank() }

// Explicit, debug-only native preview. No library is bundled by default.
val nativeReferencePreview = providers.gradleProperty("motionfgNativeReference").orNull == "true"
val nativeReferenceDir = rootProject.file("out/android-native-jniLibs")
val gpuProbe = providers.gradleProperty("motionfgGpuProbe").orNull == "true"
val learnedMotionPreview = providers.gradleProperty("motionfgLearnedMotionPreview").orNull == "true"
require(!gpuProbe || !learnedMotionPreview) { "Learned motion preview and GPU probe must be separate debug packages" }
require(!gpuProbe || nativeReferencePreview) { "GPU probe requires the explicit native reference preview" }

android {
    namespace = "dev.lsiwo.motionfg"
    // Compose BOM 2026.09.00 / Compose 1.12.1 require compileSdk 37.
    // targetSdk remains 35 to avoid opting into new runtime behavior.
    compileSdk = 37
    buildToolsVersion = "36.0.0"

    // AGP 9 built-in Kotlin compiles the three Compose screens. The renderer and
    // capture pipeline remain Java; no Kotlin Android Gradle plugin is applied.
    enableKotlin = true

    defaultConfig {
        applicationId = "dev.lsiwo.motionfg"
        minSdk = 34
        targetSdk = 35
        versionCode = 20001
        versionName = "2.0.0-alpha.1"
        if (gpuProbe) {
            testApplicationId = "dev.lsiwo.motionfg.gpuprobe.test"
            testInstrumentationRunner = "dev.lsiwo.motionfg.EngineGpuProbeInstrumentation"
        }
    }

    // The release keeps the verified source layout. Moving to app/src/main is
    // a separate release-structure change, not a build migration.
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

    if (gpuProbe) {
        // Isolate only this explicitly requested debug diagnostic target.
        sourceSets.getByName("debug").manifest.srcFile("src/gpuProbe/AndroidManifest.xml")
        // Only the opt-in instrumentation APK includes existing test sources.
        sourceSets.getByName("androidTest").java.directories.add("src/gpuProbe/java")
        // The model belongs only to the instrumentation APK in this mode.
        sourceSets.getByName("androidTest").assets.directories.add("src/learnedPreview/assets")
        sourceSets.getByName("androidTest").java.directories.add("src/test/java")
        sourceSets.getByName("androidTest").java.directories.add(rootProject.file("tests/research").absolutePath)
        // MFG1 Android research transport and its existing bridge, instrumentation only.
        sourceSets.getByName("androidTest").java.directories.add(rootProject.file("tools/research/mfg1-residual").absolutePath)
    }

    if (learnedMotionPreview) {
        sourceSets.getByName("debug").assets.directories.add("src/learnedPreview/assets")
    }

    if (nativeReferencePreview) {
        val expected = setOf("arm64-v8a", "armeabi-v7a", "x86_64", "x86")
            .map { "$it/libmotionfg_motion_jni.so" }.toSet()
        require(nativeReferenceDir.isDirectory &&
            nativeReferenceDir.walkTopDown().filter { it.isFile }
                .map { it.relativeTo(nativeReferenceDir).invariantSeparatorsPath }.toSet() == expected) {
            "Native preview requires exactly four staged, verified JNI libraries"
        }
        sourceSets.getByName("debug").jniLibs.directories.add(nativeReferenceDir.absolutePath)
        ndkVersion = "28.0.13004108"
        packaging.jniLibs.useLegacyPackaging = false
        // Preserve the cross-built bytes for the APK SHA-256 verification.
        packaging.jniLibs.keepDebugSymbols.add("**/libmotionfg_motion_jni.so")
    }

    // Compose 1.12.x artifacts contain JVM 11 bytecode. AGP 9 built-in Kotlin
    // follows targetCompatibility, so Java and Kotlin must target the same JVM.
    // Runtime baseline is Android 14 (API 34)+; device-specific behavior is capability-probed at runtime.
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
        // Alpha debug package installs beside the stable release; it never overwrites it.
        getByName("debug") {
            applicationIdSuffix = ".alpha"
        }
        if (learnedMotionPreview) {
            getByName("debug") {
                applicationIdSuffix = ".learnedpreview"
                versionNameSuffix = "-learned-motion-research"
            }
        }
        if (gpuProbe) {
            getByName("debug") {
                applicationIdSuffix = ".gpuprobe"
                versionNameSuffix = "-gpu-probe"
            }
        }
        getByName("release") {
            // Alpha release stays beside stable Motion FG; do not overwrite its package.
            applicationIdSuffix = ".alpha"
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
    testImplementation("junit:junit:4.13.2")
    if (gpuProbe) androidTestImplementation("junit:junit:4.13.2")
    implementation(platform("androidx.compose:compose-bom:2026.09.00"))
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.lifecycle:lifecycle-viewmodel:2.11.1")
}
