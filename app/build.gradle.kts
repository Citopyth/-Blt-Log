plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Fixed release key, injected by CI from repository secrets (see README).
// Without it (local builds) the debug key is used — such APKs cannot update
// an installation signed with the fixed key.
val keystoreFile: String? = System.getenv("BTW_KEYSTORE_FILE")?.takeIf { it.isNotBlank() }

android {
    namespace = "com.citopyth.btguard"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.citopyth.btguard"
        minSdk = 26
        targetSdk = 35
        versionCode = 3
        versionName = "2.1.0"
    }

    signingConfigs {
        if (keystoreFile != null) {
            create("fixed") {
                storeFile = file(keystoreFile)
                storePassword = System.getenv("BTW_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("BTW_KEY_ALIAS")
                keyPassword = System.getenv("BTW_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        val signing = signingConfigs.findByName("fixed") ?: signingConfigs.getByName("debug")
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signing
        }
        debug {
            signingConfig = signing
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        compose = true
    }
    testOptions {
        unitTests.isReturnDefaultValues = true
    }
    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")

    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui-tooling-preview")
    debugImplementation("androidx.compose.ui:ui-tooling")

    testImplementation("junit:junit:4.13.2")
    // Real org.json for codec tests (the android.jar stub returns defaults).
    testImplementation("org.json:json:20240303")
}
