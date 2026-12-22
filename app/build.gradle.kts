plugins {
    alias(libs.plugins.android.application)
}

// Optional application credentials, injected for official builds only.
// Never commit real values. Credentials in APKs are extractable.
// Without explicit opt-in, both debug and release builds have empty fields.
val bundleLastFm = providers.environmentVariable("OTO_LASTFM_ENABLE_BUNDLED")
    .orElse("0").get() == "1"
val otoLastFmKey = if (bundleLastFm) providers.environmentVariable("OTO_LASTFM_API_KEY")
    .orElse("").get() else ""
val otoLastFmSecret = if (bundleLastFm) providers.environmentVariable("OTO_LASTFM_SHARED_SECRET")
    .orElse("").get() else ""
if (bundleLastFm) {
    require(otoLastFmKey.matches(Regex("[0-9a-fA-F]{32}")) &&
        otoLastFmSecret.matches(Regex("[0-9a-fA-F]{32}"))) {
        "Provide both Last.fm developer credentials through environment variables"
    }
}

android {
    namespace = "dev.oto.player"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "dev.oto.player"
        minSdk = 31
        targetSdk = 37
        versionCode = 17
        versionName = "0.1.0"
        buildConfigField("String", "OTO_LASTFM_API_KEY", "\"\"")
        buildConfigField("String", "OTO_LASTFM_SHARED_SECRET", "\"\"")

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildFeatures {
        buildConfig = true
    }

    buildTypes {
        debug {
            buildConfigField("String", "OTO_LASTFM_API_KEY", "\"$otoLastFmKey\"")
            buildConfigField("String", "OTO_LASTFM_SHARED_SECRET", "\"$otoLastFmSecret\"")
        }
        release {
            buildConfigField("String", "OTO_LASTFM_API_KEY", "\"$otoLastFmKey\"")
            buildConfigField("String", "OTO_LASTFM_SHARED_SECRET", "\"$otoLastFmSecret\"")
            // Avoid the Android 12 startup IllegalAccessError from R8.
            optimization {
                enable = false
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}

dependencies {
    implementation(libs.androidx.activity.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.constraintlayout)
    implementation(libs.androidx.core.ktx)
    implementation(libs.material)
    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
}