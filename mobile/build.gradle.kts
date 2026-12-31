import java.util.Properties
import org.gradle.api.DefaultTask
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.TaskAction

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// Source validation builds never bundle the private runtime identity, even on developer machines.
// Only an explicit standalone build may bundle the runtime identity.
val sourceOnlyBuild = providers.gradleProperty("diplaySourceOnly").map { it.toBooleanStrict() }.getOrElse(true)
val requestedUpdateChannel = providers.gradleProperty("diplayUpdateChannel").orNull
    ?: providers.environmentVariable("DIPLAY_UPDATE_CHANNEL").orNull
require(requestedUpdateChannel == null || requestedUpdateChannel in setOf("stable", "beta", "alpha")) {
    "diplayUpdateChannel must be stable, beta or alpha"
}

// Release version names: x.y.z (stable), x.y.z-alpha.NN and x.y.z-beta.NN (two-digit sequence).
// versionCode is derived from the name so prereleases sort below their own stable release
// and above the previous release:
//   versionCode = x*100_000_000 + y*1_000_000 + z*10_000 + stage*1_000 + sequence
//   stage: alpha = 0, beta = 5, stable = 9; sequence: alpha/beta NN (01-999).
val releaseVersionPattern = Regex("""(\d+)\.(\d+)\.(\d+)(?:-(alpha|beta)\.(\d{1,3}))?$""")

fun versionCodeFor(name: String): Int {
    val match = releaseVersionPattern.find(name)
        ?: error("versionName must contain x.y.z, x.y.z-alpha.NN or x.y.z-beta.NN: $name")
    val major = match.groupValues[1].toInt()
    val minor = match.groupValues[2].toInt()
    val patch = match.groupValues[3].toInt()
    val stageName = match.groupValues[4]
    val sequence = match.groupValues[5].ifEmpty { "0" }.toIntOrNull()
        ?: error("versionName has an invalid prerelease sequence: $name")
    require(major in 0..20 && minor in 0..99 && patch in 0..99) {
        "version must be within 0.0.0-20.99.99: $name"
    }
    require(sequence in 0..999) { "prerelease sequence must be 0-999: $name" }
    if (stageName == "alpha" || stageName == "beta") {
        require(sequence in 1..999) { "prerelease versionName must end with -$stageName.NN: $name" }
    }
    val stage = when (stageName) {
        "alpha" -> 0
        "beta" -> 5
        "" -> 9
        else -> error("Unsupported version stage in name: $name")
    }
    val versionCode = major * 100_000_000 + minor * 1_000_000 + patch * 10_000 + stage * 1_000 + sequence
    require(versionCode in 1..2_100_000_000) { "versionCode $versionCode is outside the Android range: $name" }
    return versionCode
}

val requestedVersionName = (providers.gradleProperty("diplayVersionName").orNull
    ?: providers.environmentVariable("DIPLAY_VERSION_NAME").orNull)?.trim()?.takeIf { it.isNotEmpty() }

// The source carries the base x.y.z; CI passes the full prerelease name for alpha/beta builds.
val defaultVersionName = "DiPlay凯美瑞A导航适配版_0.6.7"
val baseVersionName = requestedVersionName ?: defaultVersionName

fun updateChannelFor(buildType: String): String =
    requestedUpdateChannel ?: if (buildType == "debug") "beta" else "stable"

if (requestedUpdateChannel != null) {
    require(releaseVersionPattern.find(baseVersionName)?.groupValues?.get(4)?.ifEmpty { "stable" } == requestedUpdateChannel) {
        "diplayUpdateChannel=$requestedUpdateChannel does not match versionName $baseVersionName"
    }
}

// Keep runtime authentication files outside Git.
// DIPLAY_AUTH_ASSETS_DIR can explicitly select a different runtime identity directory.
val localAuthenticationAssets = providers.environmentVariable("DIPLAY_AUTH_ASSETS_DIR")
    .getOrElse(rootProject.file(".private/runtime-assets").absolutePath)
    .let { file(it).canonicalFile }

android {
    namespace = "com.shilapi.xcertplay"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.gtmc.app.fengyunyx.b819"
        minSdk = 23
        targetSdk = 37
        versionCode = versionCodeFor(baseVersionName)
        versionName = baseVersionName
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
    }


    // PQC attribute tables are never used (MFi needs ECDSA/ECDH only) and cost ~1.2 MB.
    packaging {
        resources {
            excludes += "org/bouncycastle/pqc/**"
        }
    }


    if (!sourceOnlyBuild) sourceSets.getByName("main").assets.directories.add(localAuthenticationAssets.absolutePath)

    signingConfigs {
        create("release") {
            val props = Properties()
            val signingFile = rootProject.file(".signing/signing.properties")
            if (signingFile.isFile) signingFile.inputStream().use { props.load(it) }
            storeFile = rootProject.file(props.getProperty("storeFile") ?: System.getenv("ANDROID_KEYSTORE_PATH") ?: ".signing/repack.keystore")
            storePassword = props.getProperty("storePassword") ?: System.getenv("ANDROID_KEYSTORE_PASSWORD")
            keyAlias = props.getProperty("keyAlias") ?: System.getenv("ANDROID_KEY_ALIAS")
            keyPassword = props.getProperty("keyPassword") ?: System.getenv("ANDROID_KEY_PASSWORD")
        }
    }
    buildTypes {
        debug {
            manifestPlaceholders["updateChannel"] = updateChannelFor("debug")
        }
        release {
            signingConfig = signingConfigs.getByName("release")
            manifestPlaceholders["updateChannel"] = updateChannelFor("release")
            optimization {
                enable = false
            }
        }
    }
    compileOptions {
        isCoreLibraryDesugaringEnabled = true
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        compose = true
    }
}

dependencies {
    coreLibraryDesugaring(libs.desugar.jdk.libs)
    implementation(platform(libs.androidx.compose.bom))
    implementation(project(":common"))
    implementation(project(":shared"))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.app.projected)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    debugImplementation(libs.androidx.compose.ui.tooling)
}

// Only the two expected files from the selected runtime identity directory are allowed.
val credentialAssets = files(android.sourceSets.flatMap { source ->
    source.assets.directories.map { directory ->
        fileTree(directory) {
            include("**/offline-mfi/**", "**/*.pk8", "**/*.p7b", "**/*.key",
                "**/*.pem", "**/*.p12", "**/*.pfx", "**/*.jks", "**/*.keystore")
        }
    }
})
val rejectBundledCredentials by tasks.registering {
    group = "verification"
    description = "Reject unexpected credential files in APK assets."
    val filesToCheck = credentialAssets
    val sourceOnly = sourceOnlyBuild
    val allowed = localAuthenticationAssets.let { dir ->
        listOf("identity.pk8", "certificate.p7b").map { dir.resolve("offline-mfi/$it").canonicalFile }.toSet()
    }
    inputs.files(filesToCheck)
    inputs.property("sourceOnlyBuild", sourceOnly)
    doLast {
        check(sourceOnly || allowed.all { it.isFile && it.length() > 0 }) {
            "CarPlay authentication assets are missing or empty. Provision .private/runtime-assets/offline-mfi " +
                "or set DIPLAY_AUTH_ASSETS_DIR."
        }
        val unexpected = filesToCheck.files.filter { sourceOnly || it.canonicalFile !in allowed }
        check(unexpected.isEmpty()) { "Unexpected credential files in APK assets" }
    }
}
tasks.named("preBuild") { dependsOn(rejectBundledCredentials) }

// Retain the standalone task as a compatible alias with an explicit identity check.
val verifyStandaloneAuthentication by tasks.registering {
    group = "verification"
    description = "Require the selected runtime authentication files for a standalone car-test APK."
    val directory = localAuthenticationAssets
    val sourceOnly = sourceOnlyBuild
    doLast {
        check(!sourceOnly) { "Standalone builds cannot use -PdiplaySourceOnly=true" }
        check(listOf("identity.pk8", "certificate.p7b").all {
            directory.resolve("offline-mfi/$it").let { file -> file.isFile && file.length() > 0 }
        }) { "Standalone CarPlay authentication files are missing or empty" }
    }
}
tasks.named("preBuild") { mustRunAfter(verifyStandaloneAuthentication) }
tasks.register("assembleStandaloneDebug") {
    group = "build"
    description = "Build a standalone car-test APK with explicitly provisioned authentication."
    dependsOn(verifyStandaloneAuthentication, "assembleDebug")
}

tasks.register("printVersion") {
    group = "help"
    description = "Print the resolved versionName and derived versionCode."
    val name = baseVersionName
    val code = versionCodeFor(baseVersionName)
    doLast {
        println("versionName=$name versionCode=$code")
    }
}

val releaseMergedManifest = layout.buildDirectory.file(
    "intermediates/merged_manifest/release/processReleaseMainManifest/AndroidManifest.xml",
)
val adapterReleaseBuildConfig = project(":pioneer-adapter").layout.buildDirectory.file(
    "generated/source/buildConfig/release/com/shilapi/xcertplay/pioneer/BuildConfig.java",
)
abstract class VerifyReleaseDiagnosticsDisabled : DefaultTask() {
    @get:InputFile
    abstract val releaseManifest: RegularFileProperty

    @get:InputFile
    abstract val adapterBuildConfig: RegularFileProperty

    @TaskAction
    fun verify() {
        val manifest = releaseManifest.get().asFile.readText()
        fun requireComponentDisabled(name: String) {
            val index = manifest.indexOf("android:name=\"$name\"")
            check(index >= 0) { "Release manifest is missing $name" }
            val component = manifest.substring(index, minOf(manifest.length, index + 400))
            check(component.contains("android:enabled=\"false\"")) {
                "$name must be disabled in release"
            }
        }
        requireComponentDisabled("com.shilapi.xcertplay.pioneer.PioneerDebugService")
        requireComponentDisabled("com.shilapi.xcertplay.pioneer.PioneerDebugActivity")
        requireComponentDisabled("com.shilapi.xcertplay.pioneer.PioneerUpdateProvider")
        val buildConfig = adapterBuildConfig.get().asFile.readText()
        check(buildConfig.contains("DEBUG_DIAGNOSTICS = false")) {
            "Pioneer diagnostics must be disabled in release"
        }
    }
}

val verifyReleaseDiagnosticsDisabled by tasks.registering(VerifyReleaseDiagnosticsDisabled::class) {
    group = "verification"
    description = "Require release builds to disable all local debugging entry points."
    dependsOn("processReleaseManifest", ":pioneer-adapter:generateReleaseBuildConfig")
    releaseManifest.set(releaseMergedManifest)
    adapterBuildConfig.set(adapterReleaseBuildConfig)
}
tasks.matching { it.name == "assembleRelease" }.configureEach {
    dependsOn(verifyReleaseDiagnosticsDisabled)
}
