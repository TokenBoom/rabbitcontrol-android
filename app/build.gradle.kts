import groovy.json.JsonSlurper
import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

val keystorePropsFile = rootProject.file("keystore.properties")
val keystoreProps = Properties().apply {
    if (keystorePropsFile.isFile) {
        keystorePropsFile.inputStream().use { load(it) }
    }
}

fun signingProp(envKey: String, propKey: String): String? =
    System.getenv(envKey)?.takeIf { it.isNotBlank() }
        ?: keystoreProps.getProperty(propKey)?.takeIf { it.isNotBlank() }

@Suppress("UNCHECKED_CAST")
val vendorCoreManifest: Map<String, Any?> = run {
    val manifestFile = rootProject.file("vendor/core-manifest.json")
    if (!manifestFile.isFile) {
        emptyMap()
    } else {
        runCatching { JsonSlurper().parse(manifestFile) as? Map<String, Any?> }.getOrNull() ?: emptyMap()
    }
}

fun readPublicKeyB64(): String {
    val override = (project.findProperty("coreSigningPublicKey") as String?)?.takeIf { it.isNotBlank() }
        ?: System.getenv("CORE_SIGNING_PUBLIC_KEY_B64")?.takeIf { it.isNotBlank() }
    if (override != null) {
        return override
            .replace("-----BEGIN PUBLIC KEY-----", "")
            .replace("-----END PUBLIC KEY-----", "")
            .replace(Regex("\\s+"), "")
    }
    val pemFile = project.file("core-signing-public.pem")
    if (!pemFile.isFile) return ""
    return pemFile.readText()
        .replace("-----BEGIN PUBLIC KEY-----", "")
        .replace("-----END PUBLIC KEY-----", "")
        .replace(Regex("\\s+"), "")
}

fun escapeBuildConfigString(value: String): String =
    value.replace("\\", "\\\\").replace("\"", "\\\"")

val coreAbiVersion = 2
val manifestCoreVersion = (vendorCoreManifest["coreVersion"] as? String)?.takeIf { it.isNotBlank() }
val manifestCoreGitSha = (vendorCoreManifest["coreGitSha"] as? String)?.takeIf { it.isNotBlank() }
val manifestAbiVersion = (vendorCoreManifest["abiVersion"] as? Number)?.toInt()

val bundledCoreVersion = ((project.findProperty("coreVersion") as String?)?.takeIf { it.isNotBlank() }
    ?: System.getenv("RC_CORE_VERSION")?.takeIf { it.isNotBlank() }
    ?: manifestCoreVersion
    ?: "0.2.102")
    .trim()
    .removePrefix("v")
    .removePrefix("V")
val bundledCoreGitSha = (project.findProperty("coreGitSha") as String?)?.takeIf { it.isNotBlank() }
    ?: System.getenv("RC_CORE_GIT_SHA")?.takeIf { it.isNotBlank() }
    ?: manifestCoreGitSha
    ?: "unknown"
val coreSigningPublicKeyB64 = readPublicKeyB64()

android {
    namespace = "com.rabbitcontrol.android"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.rabbitcontrol.android"
        minSdk = 29
        targetSdk = 36
        versionCode = (project.findProperty("versionCode") as String?)?.toIntOrNull() ?: 39
        versionName = (project.findProperty("versionName") as String?)?.takeIf { it.isNotBlank() } ?: "0.2.15"
        ndk.abiFilters += "arm64-v8a"
        buildConfigField("int", "CORE_ABI_VERSION", coreAbiVersion.toString())
        buildConfigField("String", "BUNDLED_CORE_VERSION", "\"${escapeBuildConfigString(bundledCoreVersion)}\"")
        buildConfigField("String", "BUNDLED_CORE_GIT_SHA", "\"${escapeBuildConfigString(bundledCoreGitSha)}\"")
        buildConfigField("String", "CORE_SIGNING_PUBLIC_KEY_B64", "\"${escapeBuildConfigString(coreSigningPublicKeyB64)}\"")
    }

    signingConfigs {
        create("release") {
            val path = signingProp("RELEASE_STORE_FILE", "storeFile")
            if (path != null) {
                storeFile = file(path)
                storePassword = signingProp("RELEASE_STORE_PASSWORD", "storePassword")
                keyAlias = signingProp("RELEASE_KEY_ALIAS", "keyAlias")
                keyPassword = signingProp("RELEASE_KEY_PASSWORD", "keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            val releaseSigning = signingConfigs.getByName("release")
            if (releaseSigning.storeFile?.exists() == true) {
                signingConfig = releaseSigning
            }
        }
    }

    androidResources {
        localeFilters += listOf("en", "zh", "zh-rCN", "zh-rTW", "zh-rHK", "b+zh+Hant")
    }

    packaging {
        dex {
            useLegacyPackaging = true
        }
        jniLibs {
            useLegacyPackaging = true
            // The signed release is already stripped. Preserve its manifest SHA-256 in the APK.
            keepDebugSymbols += "**/librabbitcontrol_android.so"
        }
        resources {
            excludes += setOf(
                "/META-INF/{AL2.0,LGPL2.1}",
                "/META-INF/LICENSE*",
                "/META-INF/NOTICE*",
                "/META-INF/**/LICENSE*",
                "/META-INF/**/NOTICE*",
                "DebugProbesKt.bin",
                "kotlin-tooling-metadata.json",
            )
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2025.05.00")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.core:core-splashscreen:1.0.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.0")
    implementation("androidx.navigation:navigation-compose:2.9.0")
    implementation("androidx.biometric:biometric:1.1.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.1")
    implementation("io.insert-koin:koin-android:4.0.4")
    implementation("io.insert-koin:koin-androidx-compose:4.0.4")

    debugImplementation(composeBom)
    debugImplementation("androidx.compose.ui:ui-tooling")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.10.1")
    testImplementation("org.json:json:20240303")
}

val vendorJniLibsDir = rootProject.file("vendor/jniLibs")
val vendorCoreSoFile = rootProject.file("vendor/jniLibs/arm64-v8a/librabbitcontrol_android.so")
android.sourceSets["main"].jniLibs.srcDir(vendorJniLibsDir)

val verifyVendorCore by tasks.registering {
    doLast {
        if (!vendorCoreSoFile.isFile) {
            throw GradleException(
                "Missing prebuilt native core at ${vendorCoreSoFile.path}. " +
                    "Run ./scripts/fetch-core-android.sh (or set RC_LOCAL_ANDROID_SO=/path/to/librabbitcontrol_android.so) first."
            )
        }
        if (manifestAbiVersion != null && manifestAbiVersion != coreAbiVersion) {
            throw GradleException(
                "Vendor core ABI mismatch: vendor/core-manifest.json has abiVersion=$manifestAbiVersion, " +
                    "expected $coreAbiVersion. Re-run ./scripts/fetch-core-android.sh --force."
            )
        }
    }
}
tasks.named("preBuild").configure { dependsOn(verifyVendorCore) }
