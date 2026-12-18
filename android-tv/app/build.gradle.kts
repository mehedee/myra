import java.util.Properties

plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.kotlin.android)
  alias(libs.plugins.kotlin.compose)
}
val versionText = providers.gradleProperty("myraTvVersion").get()
val versionParts = requireNotNull(Regex("""(\d{1,3})\.(\d{1,2})\.(\d{1,2})""").matchEntire(versionText)) {
  "myraTvVersion must be MAJOR.MINOR.PATCH with MINOR and PATCH below 100, not '$versionText'."
}.destructured.toList().map(String::toInt)

// The commit the build was made from, so a rebuilt APK of the same version never reads another build's catalogue.
val gitCommit = runCatching {
  providers.exec { commandLine("git", "rev-parse", "--short", "HEAD"); isIgnoreExitValue = true }
    .standardOutput.asText.get().trim()
}.getOrDefault("").ifEmpty { "unknown" }

// The release key stays outside the repository. HOME, not user.home, so a build can point elsewhere.
val signingFile = File(providers.environmentVariable("HOME").orElse(System.getProperty("user.home")).get())
  .resolve(".config/myra-tv/signing.properties")
val releaseKey = signingFile.takeIf { it.isFile }?.let { file ->
  Properties().apply { file.reader().use(::load) }
}

android {
  namespace = "com.mehedee.myra.tv"
  compileSdk = 35
  defaultConfig {
    applicationId = "com.mehedee.myra.tv"
    minSdk = 26
    targetSdk = 35
    versionCode = versionParts[0] * 10_000 + versionParts[1] * 100 + versionParts[2]
    versionName = versionText
    buildConfigField("String", "GIT_COMMIT", "\"$gitCommit\"")
  }
  signingConfigs {
    if (releaseKey != null) create("release") {
      fun value(name: String) = requireNotNull(releaseKey.getProperty(name)) { "$signingFile has no $name." }
      storeFile = signingFile.parentFile.resolve(value("storeFile"))
      storePassword = value("storePassword")
      keyAlias = value("keyAlias")
      keyPassword = value("keyPassword")
    }
  }
  buildTypes {
    release {
      isMinifyEnabled = true
      isShrinkResources = true
      proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
      signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug").also {
        logger.warn("Myra TV: $signingFile is missing, so the release build is signed with the debug key.")
      }
    }
  }
  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
  }
  buildFeatures {
    compose = true
    buildConfig = true
  }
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
  implementation(libs.okhttp)
  implementation(libs.serialization.json)
  implementation(libs.profileinstaller)
  implementation(libs.coroutines.android)
  testImplementation(libs.junit)
  testImplementation(libs.room.runtime)
  testImplementation(libs.room.ktx)
  testImplementation(libs.robolectric)
  testImplementation(libs.okhttp.mockwebserver)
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
