plugins {
    alias(libs.plugins.android.application)
}

// Private, local-only input for an authorized car test. Ordinary builds remain
// identity-free and therefore cannot start a standalone CarPlay session.
val localAuthenticationAssets = providers.environmentVariable("DIPLAY_AUTH_ASSETS_DIR")
    .orNull?.let { file(it).canonicalFile }

android {
    namespace = "com.shihab.monjarosuperapp"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.shihab.monjarosuperapp"
        minSdk = 24
        targetSdk = 37
        versionCode = 2
        versionName = "0.2.24-superapp"
    }

    localAuthenticationAssets?.let { sourceSets.getByName("main").assets.srcDir(it) }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}

dependencies {
    // The Super App is a single APK: embed the real DiPlay CarPlay engine and
    // its transport/media/HUD modules instead of launching a second package.
    implementation(project(":common"))
    testImplementation(libs.junit)
}
