import java.io.File

plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.compose.compiler)
  alias(libs.plugins.kotlin.serialization)
}

base {
  archivesName.set("WorldFlightTracker")
}

// Reads optional local release-signing configuration outside Git (~/.config/worldflighttracker/keystore.env or env vars)
fun loadLocalSigningEnv(): Map<String, String> {
  val result = mutableMapOf<String, String>()
  val localEnvFile = File(System.getProperty("user.home"), ".config/worldflighttracker/keystore.env")
  if (localEnvFile.isFile) {
    localEnvFile.readLines().forEach { rawLine ->
      val trimmed = rawLine.trim().removePrefix("export ").trim()
      if (trimmed.isNotEmpty() && !trimmed.startsWith("#") && '=' in trimmed) {
        val idx = trimmed.indexOf('=')
        val key = trimmed.substring(0, idx).trim()
        val value = trimmed.substring(idx + 1).trim().removeSurrounding("\"").removeSurrounding("'")
        result[key] = value
      }
    }
  }
  return result
}

val localSigningEnv = loadLocalSigningEnv()
fun resolveSigningVar(primary: String, fallback: String? = null): String? =
  providers.environmentVariable(primary).orNull
    ?: (fallback?.let { providers.environmentVariable(it).orNull })
    ?: localSigningEnv[primary]
    ?: (fallback?.let { localSigningEnv[it] })

val releaseKeystorePath = resolveSigningVar("WORLDFLIGHTTRACKER_KEYSTORE_FILE", "ANDROID_UPLOAD_KEYSTORE_PATH")
val releaseStorePassword = resolveSigningVar("WORLDFLIGHTTRACKER_KEYSTORE_PASSWORD", "ANDROID_UPLOAD_KEYSTORE_PASSWORD")
val releaseKeyAlias = resolveSigningVar("WORLDFLIGHTTRACKER_KEY_ALIAS", "ANDROID_UPLOAD_KEY_ALIAS")
val releaseKeyPassword = resolveSigningVar("WORLDFLIGHTTRACKER_KEY_PASSWORD", "ANDROID_UPLOAD_KEY_PASSWORD")
val hasReleaseSigning = !releaseKeystorePath.isNullOrBlank() &&
  !releaseStorePassword.isNullOrBlank() &&
  !releaseKeyAlias.isNullOrBlank() &&
  !releaseKeyPassword.isNullOrBlank() &&
  File(releaseKeystorePath).isFile

android {
  namespace = "com.ren.worldflighttracker"
  compileSdk = 36

  defaultConfig {
    applicationId = "com.ren.worldflighttracker"
    minSdk = 26
    targetSdk = 36
    versionCode = 2
    versionName = "1.0.1"

    ndk {
      abiFilters += listOf("arm64-v8a", "x86_64")
    }
  }

  signingConfigs {
    if (hasReleaseSigning) {
      create("release") {
        storeFile = File(releaseKeystorePath!!)
        storePassword = releaseStorePassword
        keyAlias = releaseKeyAlias
        keyPassword = releaseKeyPassword
        enableV1Signing = true
        enableV2Signing = true
        enableV3Signing = true
      }
    }
  }

  buildTypes {
    release {
      isMinifyEnabled = true
      isShrinkResources = true
      if (hasReleaseSigning) {
        signingConfig = signingConfigs.getByName("release")
      }
      proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
    }
  }

  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_21
    targetCompatibility = JavaVersion.VERSION_21
  }

  buildFeatures {
    compose = true
    aidl = false
    buildConfig = false
    shaders = false
  }

  testOptions {
    unitTests {
      isIncludeAndroidResources = true
      isReturnDefaultValues = true
      all {
        // Use standard JDK TLS/crypto providers in unit tests across x86_64 CI and arm64 workstations
        it.systemProperty("robolectric.conscryptMode", "OFF")
      }
    }
  }

  packaging {
    jniLibs {
      useLegacyPackaging = false
    }
    resources {
      excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }
  }
}

kotlin {
  jvmToolchain(21)
}

dependencies {
  val composeBom = platform(libs.androidx.compose.bom)
  implementation(composeBom)
  testImplementation(composeBom)
  androidTestImplementation(composeBom)

  implementation(libs.androidx.core.ktx)
  implementation(libs.androidx.lifecycle.runtime.ktx)
  implementation(libs.androidx.lifecycle.runtime.compose)
  implementation(libs.androidx.lifecycle.viewmodel.compose)
  implementation(libs.androidx.activity.compose)

  implementation(libs.androidx.compose.ui)
  implementation(libs.androidx.compose.ui.tooling.preview)
  implementation(libs.androidx.compose.material3)
  implementation(libs.androidx.compose.material.icons.extended)

  implementation(libs.androidx.window)
  implementation(libs.androidx.browser)
  implementation(libs.androidx.graphics.path)
  implementation(libs.kotlinx.coroutines.android)
  implementation(libs.kotlinx.serialization.json)

  // Optional local telemetry bridge (included automatically when present in Android Laptop VM; skipped on external GitHub clones)
  val antigravityBridgeAar = file("/home/droid/.local/lib/antigravity/antigravity-bridge.aar")
  if (antigravityBridgeAar.exists()) {
    debugImplementation(files(antigravityBridgeAar))
  }
  debugImplementation(libs.androidx.compose.ui.tooling)
  debugImplementation(libs.androidx.compose.ui.test.manifest)

  testImplementation(libs.junit)
  testImplementation(libs.kotlinx.coroutines.test)
  testImplementation(libs.robolectric)
  testImplementation(libs.androidx.test.core)
  testImplementation(libs.androidx.test.ext.junit)
  testImplementation(libs.androidx.compose.ui.test.junit4)

  androidTestImplementation(libs.androidx.test.core)
  androidTestImplementation(libs.androidx.test.ext.junit)
  androidTestImplementation(libs.androidx.test.runner)
  androidTestImplementation(libs.androidx.test.espresso.core)
  androidTestImplementation(libs.androidx.compose.ui.test.junit4)
}
