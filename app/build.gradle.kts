plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "xyz.whiledo.doagent"
    compileSdk = 37

    defaultConfig {
        applicationId = "xyz.whiledo.doagent"
        minSdk = 33
        targetSdk = 36
        versionCode = 3
        versionName = "0.1.2"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    // The signing key lives outside the repo (~/.android/doagent-signing); the password only in the
    // user environment (DOAGENT_KEYSTORE_PASSWORD), never in a project file.
    val keystorePath: String? = System.getenv("DOAGENT_KEYSTORE")
    val keystorePassword: String? = System.getenv("DOAGENT_KEYSTORE_PASSWORD")
    val hasSigning = !keystorePath.isNullOrBlank() && !keystorePassword.isNullOrBlank()
    if (hasSigning) {
        signingConfigs {
            create("release") {
                storeFile = file(keystorePath!!)
                storePassword = keystorePassword
                keyAlias = "doagent"
                keyPassword = keystorePassword
            }
        }
    }

    buildTypes {
        release {
            if (hasSigning) signingConfig = signingConfigs.getByName("release")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    packaging {
        resources.excludes += setOf("META-INF/INDEX.LIST", "META-INF/DEPENDENCIES", "META-INF/LICENSE*", "META-INF/NOTICE*", "META-INF/versions/**", "META-INF/*.kotlin_module")
    }
}

dependencies {
    implementation("xyz.whiledo.dodesign:do-design")
    implementation(platform(libs.androidx.compose.bom))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)

    implementation(libs.jsch)
    implementation(libs.jbsdiff)
    implementation(libs.commons.compress)
}
