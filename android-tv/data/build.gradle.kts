plugins {
  alias(libs.plugins.android.library)
  alias(libs.plugins.kotlin.android)
  alias(libs.plugins.kotlin.serialization)
  alias(libs.plugins.ksp)
}
android {
  namespace = "com.mehedee.myra.tv.data"
  compileSdk = 35
  defaultConfig { minSdk = 26 }
  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
  }
}
kotlin { jvmToolchain(17) }
dependencies {
  api(project(":core"))
  implementation(libs.room.runtime)
  implementation(libs.room.ktx)
  implementation(libs.room.paging)
  ksp(libs.room.compiler)
  implementation(libs.paging.runtime)
  implementation(libs.work.runtime)
  implementation(libs.okhttp)
  implementation(libs.serialization.json)
  implementation(libs.coroutines.android)
  implementation(libs.nanohttpd)
  implementation(libs.security.crypto)
  testImplementation(libs.junit)
  testImplementation(libs.okhttp.mockwebserver)
  testImplementation(libs.coroutines.test)
}
