import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.jetbrains.kotlin.android)
  alias(libs.plugins.compose.compiler)
}

// The published APK is signed with the project's private key, which exists only in the
// repository's Actions secrets. Without it (a fork, a local build) Android's own throwaway debug
// key signs the build; such a build cannot be installed over the published one.
val signingKeystore: String? = System.getenv("SIGNING_KEYSTORE_FILE")

android {
  namespace = "com.keonyrus.tupovision"
  compileSdk = 36

  defaultConfig {
    applicationId = "pl.hellopl.byoaiglasses"
    minSdk = 31
    targetSdk = 36
    // The build number grows with every CI run; VERSION_OFFSET shifts it (a repository variable).
    val buildNumber =
        (System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 0) +
            (System.getenv("VERSION_OFFSET")?.toIntOrNull() ?: 0)
    val tag = System.getenv("GITHUB_REF").orEmpty().substringAfter("refs/tags/v", "")
    versionCode = maxOf(buildNumber, 1)
    versionName = tag.ifEmpty { "0.1.$buildNumber" }

    testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

    // Meta Wearables Device Access Toolkit. With Developer Mode switched on in the Meta AI app the
    // SDK skips attestation, so both values stay "0". A published build needs the real values from
    // the Wearables Developer Center.
    manifestPlaceholders["mwdat_application_id"] = "0"
    manifestPlaceholders["mwdat_client_token"] = "0"

    // Optional server address baked into the build: GLASSES_SERVER_URL.
    val serverUrl = System.getenv("GLASSES_SERVER_URL").orEmpty().filter { it != '"' && it != '\\' }
    buildConfigField("String", "DEFAULT_SERVER_URL", "\"$serverUrl\"")

    // Where the app's "Questions and problems" buttons lead (owner/repo); empty hides them.
    val issuesRepo = System.getenv("ISSUES_REPO").orEmpty().filter { it.isLetterOrDigit() || it in "/-_." }
    buildConfigField("String", "ISSUES_REPO", "\"$issuesRepo\"")
  }

  signingConfigs {
    if (signingKeystore != null) {
      create("project") {
        storeFile = file(signingKeystore)
        storeType = "pkcs12"
        storePassword = System.getenv("SIGNING_KEYSTORE_PASSWORD")
        keyAlias = System.getenv("SIGNING_KEY_ALIAS") ?: "tupovision"
        keyPassword = System.getenv("SIGNING_KEYSTORE_PASSWORD")
      }
    }
  }

  buildTypes {
    debug {
      if (signingKeystore != null) signingConfig = signingConfigs.getByName("project")
    }
    release {
      isMinifyEnabled = false
      signingConfig =
          signingConfigs.getByName(if (signingKeystore != null) "project" else "debug")
    }
  }

  buildFeatures { buildConfig = true }

  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
  }
  packaging { resources { excludes += "/META-INF/{AL2.0,LGPL2.1}" } }
}

kotlin { compilerOptions { jvmTarget = JvmTarget.JVM_17 } }

dependencies {
  implementation(libs.androidx.activity.compose)
  implementation(platform(libs.androidx.compose.bom))
  implementation(libs.androidx.material3)
  implementation(libs.androidx.lifecycle.runtime.compose)
  implementation(libs.androidx.browser)
  implementation(libs.kotlinx.coroutines.android)
  implementation(libs.okhttp)
  implementation(libs.mwdat.core)
  implementation(libs.mwdat.camera)

  androidTestImplementation(platform(libs.androidx.compose.bom))
  androidTestImplementation(libs.androidx.compose.ui.test)
  androidTestImplementation(libs.mwdat.mockdevice)
  androidTestImplementation(libs.androidx.test.runner)
  androidTestImplementation(libs.androidx.test.junit)
  debugImplementation(libs.androidx.compose.ui.test.manifest)
}
