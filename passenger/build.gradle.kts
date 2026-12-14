plugins {
    alias(libs.plugins.android.application)
}

// "DiPlay Music": CarPlay's Now Playing on the Geely Monjaro KX11 passenger screen. A separate package
// because the car keeps one package on top of only one screen (see PassengerFeedService in :common).
// It holds no CarPlay code: DiPlay sends the state over a bound service. Signed with the same debug key
// as DiPlay's monjaroTest build, which the feed's signature permission requires.
android {
    namespace = "com.shihab.diplay.passenger"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.shihab.diplay.passenger"
        minSdk = 24
        targetSdk = 37
        versionCode = 1
        versionName = "0.1.0"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}
