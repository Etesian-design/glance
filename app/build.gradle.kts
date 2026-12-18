plugins {
    alias(libs.plugins.android.application)
}

android {
    namespace = "com.bompotis.etesian.glance"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.bompotis.etesian.glance"
        minSdk = 31
        targetSdk = 37
        // Releases pass the version (ci/release.sh -PglanceVersion=1.2.3): versionCode 10203, so every release upgrades.
        val v = (project.findProperty("glanceVersion") as String?) ?: "0.1.0"
        versionName = v
        versionCode = v.split(".").map { it.toInt() }.let { (a, b, c) -> a * 10000 + b * 100 + c }
        // The on-device runtime (LiteRT-LM) is built for these two only: phones, and PCs and their VMs.
        ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
    }
    packaging {
        // LiteRT's GPU accelerator: Glance runs models on the CPU (LiteRtRuntime), so it is never loaded.
        jniLibs { excludes += "**/libLiteRtClGlAccelerator.so"; useLegacyPackaging = true }
    }

    // Etesian builds sign with the ROM's platform key, like the launcher and Feeds: their signature permissions
    // (the launcher reads Glance, Glance reads Feeds) and the platform's (app shortcuts, notification access) then
    // apply. Without the key (any other phone) Glance still works, with those parts left out.
    val platformKey = file(System.getProperty("user.home") + "/android/etesian/keys/platform.p12")
    signingConfigs {
        if (platformKey.exists()) create("platform") {
            storeFile = platformKey
            storePassword = "android"
            keyAlias = "platform"
            keyPassword = "android"
        }
    }

    buildTypes {
        debug {
            if (platformKey.exists()) signingConfig = signingConfigs.getByName("platform")
        }
        release {
            optimization {
                enable = false
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    // The on-device model runtime (LiteRT-LM): its own source folder, so Soong (Android.bp builds app/src/main
    // only) leaves it out until the ROM carries the library; Glance finds it by name (ai/Local.kt).
    sourceSets.getByName("main") { kotlin.srcDir("src/litert/java") }
    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.recyclerview)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.preference)
    implementation(libs.litertlm.android)
    testImplementation(libs.junit)
    testImplementation(libs.kxml2)
    testImplementation(libs.json)
}
