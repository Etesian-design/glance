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
    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

// Some tests read the sources themselves (the manifest): without this Gradle would show their last result after a change there.
tasks.withType<Test>().configureEach {
    inputs.dir("src/main").withPropertyName("sources").withPathSensitivity(PathSensitivity.RELATIVE)
}

dependencies {
    implementation(libs.etesian.ui.toolbar)
    implementation(libs.etesian.ui.controls)
    implementation(libs.etesian.ui.widgets)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.recyclerview)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.preference)
    testImplementation(libs.junit)
    testImplementation(libs.kxml2)
    testImplementation(libs.json)
}
