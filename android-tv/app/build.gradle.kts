plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.kotlin.android)
  alias(libs.plugins.kotlin.compose)
}
android {
  namespace = "com.mehedee.myra.tv"
  compileSdk = 35
  defaultConfig {
    applicationId = "com.mehedee.myra.tv"
    minSdk = 26
    targetSdk = 35
    versionCode = 1
    versionName = "0.1.0"
  }
  buildTypes {
    release {
      isMinifyEnabled = true
      isShrinkResources = true
      proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
      // Personal build: signed with the debug key until a release key exists.
      signingConfig = signingConfigs.getByName("debug")
    }
  }
  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
  }
  buildFeatures { compose = true }
  testOptions {
    unitTests {
      isIncludeAndroidResources = true
      // Unit tests also record the design-review screenshots in app/screenshots.
      all { it.systemProperty("roborazzi.test.record", "true") }
    }
  }
}
kotlin { jvmToolchain(17) }
dependencies {
  implementation(project(":data"))
  implementation(project(":player"))
  implementation(platform(libs.compose.bom))
  implementation(libs.compose.ui)
  implementation(libs.compose.foundation)
  implementation(libs.compose.ui.tooling.preview)
  debugImplementation(libs.compose.ui.tooling)
  implementation(libs.tv.material)
  implementation(libs.activity.compose)
  implementation(libs.navigation.compose)
  implementation(libs.lifecycle.viewmodel.compose)
  implementation(libs.lifecycle.runtime.compose)
  implementation(libs.lifecycle.process)
  implementation(libs.paging.compose)
  implementation(libs.coil.compose)
  implementation(libs.coil.network.okhttp)
  implementation(libs.zxing.core)
  implementation(libs.profileinstaller)
  implementation(libs.coroutines.android)
  testImplementation(libs.junit)
  testImplementation(libs.robolectric)
  testImplementation(libs.roborazzi)
  testImplementation(libs.roborazzi.compose)
  testImplementation(platform(libs.compose.bom))
  testImplementation(libs.compose.ui.test.junit4)
  debugImplementation(libs.compose.ui.test.manifest)
}

// Roborazzi exercises the player's internal overlays without publishing a preview API.
tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompile>().configureEach {
  if (name == "compileDebugUnitTestKotlin") {
    friendPaths.from(project(":player").tasks.named("bundleLibCompileToJarDebug"))
  }
}
