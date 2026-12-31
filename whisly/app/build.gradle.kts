import com.google.gms.googleservices.GoogleServicesPlugin.MissingGoogleServicesStrategy

plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.kotlin.compose)
  alias(libs.plugins.google.devtools.ksp)
  alias(libs.plugins.secrets)
  alias(libs.plugins.google.services)
}

// Sherpa and the Java bindings require different versioned OrtGetApiBase symbols.
// Package each runtime with its own SONAME and keep the Java JNI dependency aligned.
val nativeSpeech by configurations.creating { isTransitive = false }
val nativeTranslation by configurations.creating { isTransitive = false }
val sherpaArtifact = "com.github.k2-fsa.sherpa-onnx:sherpa-onnx:1.13.5"
val translationArtifact = "com.microsoft.onnxruntime:onnxruntime-android:1.27.0"

android {
  sourceSets.getByName("main").jniLibs.srcDir(layout.buildDirectory.dir("generated/speechRuntime").get().asFile)
  packaging.jniLibs.pickFirsts += setOf("**/libonnxruntime.so", "**/libonnxruntime4j_jni.so")
  namespace = "com.example"
  compileSdk { version = release(36) { minorApiLevel = 1 } }

  defaultConfig {
    applicationId = "com.aistudio.whisly.kxmpzq"
    minSdk = 24
    targetSdk = 36
    versionCode = 7
    versionName = "1.0.7"

    testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    ndk {
      abiFilters.addAll(listOf("arm64-v8a"))
    }
  }

  // Do not remove or modify these signingConfigs. They are necessary for building, installing,
  // and updating Android apps in AI Studio.
  signingConfigs {
    create("release") {
      val defaultKeystore = file("${rootDir}/my-upload-key.jks")
      val keystoreEnv = System.getenv("KEYSTORE_PATH")
      val targetKeystore = if (keystoreEnv != null && file(keystoreEnv).exists()) {
        file(keystoreEnv)
      } else if (defaultKeystore.exists()) {
        defaultKeystore
      } else {
        file("${rootDir}/debug.keystore")
      }
      storeFile = targetKeystore
      storePassword = if (targetKeystore == defaultKeystore || keystoreEnv != null) (System.getenv("STORE_PASSWORD") ?: "android") else "android"
      keyAlias = if (targetKeystore == defaultKeystore || keystoreEnv != null) (System.getenv("KEY_ALIAS") ?: "upload") else "androiddebugkey"
      keyPassword = if (targetKeystore == defaultKeystore || keystoreEnv != null) (System.getenv("KEY_PASSWORD") ?: "android") else "android"
    }
    create("debugConfig") {
      storeFile = file("${rootDir}/debug.keystore")
      storePassword = "android"
      keyAlias = "androiddebugkey"
      keyPassword = "android"
    }
  }

  buildTypes {
    release {
      isCrunchPngs = false
      isMinifyEnabled = true
      isShrinkResources = true
      proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
      // Do not remove or modify this signingConfig assignment. It is necessary for Android apps in
      // AI Studio.
      signingConfig = signingConfigs.getByName("release")
    }
    debug {
      // Do not remove or modify this signingConfig assignment. It is necessary for Android apps in
      // AI Studio.
      signingConfig = if (file("${rootDir}/debug.keystore").exists()) {
        signingConfigs.getByName("debugConfig")
      } else {
        signingConfigs.getByName("debug")
      }
    }
  }
  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
  }
  kotlin {
    jvmToolchain(17)
  }
  buildFeatures {
    compose = true
    buildConfig = true
  }
  testOptions {
    unitTests {
      isIncludeAndroidResources = true
      all {
        val localRoboDir = file("/home/appuser/.m2/repository/org/robolectric/android-all-instrumented/16-robolectric-13921718-i7")
        if (localRoboDir.exists()) {
          it.systemProperty("robolectric.offline", "true")
          it.systemProperty("robolectric.dependency.dir", localRoboDir.absolutePath)
        }
      }
    }
  }
  dependenciesInfo {
    includeInApk = false
    includeInBundle = true
  }
}

// Configure the Secrets Gradle Plugin to use .env and .env.example files
// to match the convention used in Web projects.
secrets {
  propertiesFileName = ".env"
  defaultPropertiesFileName = ".env.example"
  ignoreList.add("FIREBASE_APPCHECK_DEBUG_TOKEN")
}

googleServices { missingGoogleServicesStrategy = MissingGoogleServicesStrategy.WARN }

// Some unused dependencies are commented out below instead of being removed.
// This makes it easy to add them back in the future if needed.
dependencies {
  implementation(platform(libs.androidx.compose.bom))
  // implementation(platform(libs.firebase.bom))
  // implementation(libs.accompanist.permissions)
  implementation(libs.androidx.activity.compose)
  // implementation(libs.androidx.camera.camera2)
  // implementation(libs.androidx.camera.core)
  // implementation(libs.androidx.camera.lifecycle)
  // implementation(libs.androidx.camera.view)
  implementation(libs.androidx.compose.material.icons.core)
  implementation(libs.androidx.compose.material.icons.extended)
  implementation(libs.androidx.compose.material3)
  implementation(libs.androidx.compose.ui)
  implementation(libs.androidx.compose.ui.graphics)
  implementation(libs.androidx.compose.ui.tooling.preview)
  implementation(libs.androidx.core.ktx)
  // Official AndroidX splash screen compat library, stable 1.2.0 verified 2026-11-22
  // from https://developer.android.com/jetpack/androidx/releases/core
  implementation("androidx.core:core-splashscreen:1.2.0")
  implementation(libs.androidx.datastore.preferences)
  implementation(libs.androidx.lifecycle.runtime.compose)
  implementation(libs.androidx.lifecycle.runtime.ktx)
  implementation(libs.androidx.lifecycle.viewmodel.compose)
  implementation(libs.androidx.navigation.compose)
  implementation(libs.androidx.room.ktx)
  // sherpa-onnx: Apache-2.0. Optional independent STT/TTS runtime (verify size impact).
  implementation(sherpaArtifact)
  nativeSpeech("$sherpaArtifact@aar")
  nativeTranslation("$translationArtifact@aar")
  implementation(translationArtifact)
  implementation(libs.androidx.room.runtime)
  implementation("com.google.mlkit:translate:17.0.3")
  // implementation(libs.coil.compose)
  implementation(libs.converter.moshi)
  // implementation(libs.firebase.ai)
  // Uncomment to use Firestore:
  // implementation(libs.firebase.firestore)

  // Uncomment ALL FOUR of the following dependencies together to use Firebase Auth and Google
  // Sign-In via Credential Manager:
  // implementation(libs.firebase.auth)
  // implementation(libs.androidx.credentials)
  // implementation(libs.androidx.credentials.play.services)
  // implementation(libs.googleid)
  // implementation(libs.firebase.appcheck.recaptcha)
  // implementation(libs.firebase.appcheck.debug)
  implementation(libs.kotlinx.coroutines.android)
  implementation(libs.kotlinx.coroutines.core)
  // implementation(libs.logging.interceptor)
  implementation(libs.moshi.kotlin)
  implementation(libs.okhttp)
  // implementation(libs.play.services.location)
  implementation(libs.retrofit)
  testImplementation(libs.androidx.compose.ui.test.junit4)
  testImplementation(libs.androidx.core)
  testImplementation(libs.androidx.junit)
  testImplementation(libs.junit)
  testImplementation(libs.kotlinx.coroutines.test)
  testImplementation(libs.robolectric)
  testImplementation("org.json:json:20240303")
  androidTestImplementation(platform(libs.androidx.compose.bom))
  androidTestImplementation(libs.androidx.compose.ui.test.junit4)
  androidTestImplementation(libs.androidx.espresso.core)
  androidTestImplementation(libs.androidx.junit)
  androidTestImplementation(libs.androidx.runner)
  debugImplementation(libs.androidx.compose.ui.test.manifest)
  debugImplementation(libs.androidx.compose.ui.tooling)
  "ksp"(libs.androidx.room.compiler)
  "ksp"(libs.moshi.kotlin.codegen)
}

ksp {
  arg("room.schemaLocation", "$projectDir/schemas")
  arg("room.incremental", "true")
}

val extractSpeechRuntime by tasks.registering(Sync::class) {
  from(zipTree(nativeSpeech.singleFile)) {
    include("jni/arm64-v8a/libonnxruntime.so")
  }
  from(zipTree(nativeTranslation.singleFile)) {
    include("jni/arm64-v8a/libonnxruntime.so", "jni/arm64-v8a/libonnxruntime4j_jni.so")
    rename("libonnxruntime[.]so", "libonnxtransmt.so")
  }
  eachFile { path = path.removePrefix("jni/") }
  includeEmptyDirs = false
  into(layout.buildDirectory.dir("generated/speechRuntime"))
  doLast {
    // Both names occupy 17 bytes. Preserve all ELF offsets and version tables.
    val oldName = "libonnxruntime.so".toByteArray()
    val newName = "libonnxtransmt.so".toByteArray()
    check(oldName.size == newName.size)
    for (name in listOf("libonnxtransmt.so", "libonnxruntime4j_jni.so")) {
      val library = destinationDir.resolve("arm64-v8a/$name")
      val bytes = library.readBytes()
      val offset = String(bytes, Charsets.ISO_8859_1).indexOf("libonnxruntime.so")
      check(offset >= 0 && bytes[offset + oldName.size] == 0.toByte())
      newName.copyInto(bytes, offset)
      library.writeBytes(bytes)
    }
  }
}

tasks.named("preBuild") { dependsOn(extractSpeechRuntime) }
