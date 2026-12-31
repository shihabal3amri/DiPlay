plugins {
    id("com.android.library")
    alias(libs.plugins.kotlin.compose)
}

val mockitoAgent by configurations.creating
val mockitoCore = "org.mockito:mockito-core:5.20.0"

val officialSigningCertSha256 = providers.gradleProperty("diplayOfficialCertSha256")
    .orElse(providers.environmentVariable("DIPLAY_OFFICIAL_CERT_SHA256"))
    .getOrElse("bd533a880399f5bf12cd72dcca6714bb634f92ada3dc6ba00492ced71020d7c6")
    .trim()
    .lowercase()
require(Regex("^[a-f0-9]{64}$").matches(officialSigningCertSha256)) {
    "diplayOfficialCertSha256 must be a SHA-256 certificate digest"
}
apply(from = rootProject.file("gradle/update-site.gradle"))
val updateApiBaseUrl = extra["diplayUpdateApiBaseUrl"] as String

android {
    namespace = "com.shilapi.xcertplay.host"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        minSdk = 23
        buildConfigField(
            "String",
            "OFFICIAL_SIGNING_CERT_SHA256",
            "\"$officialSigningCertSha256\"",
        )
        buildConfigField("String", "UPDATE_API_BASE_URL", "\"$updateApiBaseUrl\"")
    }

    compileOptions {
        isCoreLibraryDesugaringEnabled = true
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }

    lint {
        abortOnError = true
        // The check only fires because an old fragment is a transitive dependency of media3;
        // this app deliberately registers activity results without using fragments.
        disable += "InvalidFragmentVersionForActivityResult"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
        // The UI suite covers several SDKs and locale-specific resource sandboxes. 1g sat right at the
        // ceiling: adding one more Robolectric class pushed a full run into OutOfMemoryError in
        // unrelated tests, on CI and locally both, which is what BydSettingsDecoyTest measured.
        unitTests.all {
            it.maxHeapSize = "2g"
            // Start instrumentation with the test JVM, including when self-attach is restricted.
            it.jvmArgs("-javaagent:" + mockitoAgent.singleFile.absolutePath)
        }
        // The Robolectric suite is the longest CI task. Each fork owns an isolated sandbox, so two
        // forks cut the wall clock without sharing locale or resource state between tests.
        unitTests.all { it.maxParallelForks = 2 }
    }
}

dependencies {
    implementation(project(":pioneer-adapter"))
    coreLibraryDesugaring(libs.desugar.jdk.libs)
    api(project(":shared"))
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.viewpager2)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.work.runtime)
    implementation(libs.androidx.media3.exoplayer)
    implementation(libs.androidx.media3.exoplayer.hls)
    implementation(libs.androidx.media3.ui)
    implementation(libs.zxing.core)
    testImplementation(libs.junit)
    testImplementation("org.robolectric:robolectric:4.17")
    testImplementation(mockitoCore)
    mockitoAgent(mockitoCore) { isTransitive = false }
    testImplementation(libs.jmdns)
}
