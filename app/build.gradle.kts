/*
 * Copyright (c) Meta Platforms, Inc. and affiliates.
 * All rights reserved.
 *
 * This source code is licensed under the license found in the
 * LICENSE file in the root directory of this source tree.
 */

import java.util.Properties
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.jetbrains.kotlin.android)
  alias(libs.plugins.compose.compiler)
}

val localProperties =
    Properties().apply {
      val file = rootDir.resolve("local.properties")
      if (file.exists()) {
        file.inputStream().use { load(it) }
      }
    }

android {
  namespace = "com.meta.wearable.dat.externalsampleapps.cameraaccess"
  compileSdk = 36

  buildFeatures { buildConfig = true }

  defaultConfig {
    applicationId = "com.stagecam.app"
    minSdk = 31
    targetSdk = 36
    // Release number: CI passes -PstageCamBuild=<N> (main's first-parent commit count, so
    // every merge to main adds 1) and -PstageCamSuffix ("-dev" on branches). The APK and
    // the app's versionName are both "v0.<NN>", e.g. N=6 -> 0.06 / StageCam-v0.06.apk.
    val stageCamBuild = (project.findProperty("stageCamBuild") as String?)?.toIntOrNull() ?: 1
    val stageCamSuffix = (project.findProperty("stageCamSuffix") as String?) ?: "-local"
    versionCode = stageCamBuild
    versionName = "0.%02d".format(stageCamBuild) + stageCamSuffix

    testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

    // Phones only: every current Android phone is 64-bit ARM. Leaving out the emulator and 32-bit
    // copies of the native libraries (Meta's SDK, Vosk speech) keeps the APK about 60 MB smaller.
    ndk { abiFilters += listOf("arm64-v8a") }

    // Meta Wearables Device Access Toolkit Setup
    // Meta's guide: dev builds use "0" for both values (Developer Mode skips attestation).
    // Release-channel or published builds need the real app ID and client token from
    // Wearables Developer Center, set in local.properties or as CI env vars.
    manifestPlaceholders["mwdat_application_id"] =
        localProperties.getProperty("mwdat_application_id")
            ?: System.getenv("MWDAT_APPLICATION_ID")?.takeIf { it.isNotBlank() }
            ?: "0"
    manifestPlaceholders["mwdat_client_token"] =
        localProperties.getProperty("mwdat_client_token")
            ?: System.getenv("MWDAT_CLIENT_TOKEN")?.takeIf { it.isNotBlank() }
            ?: "0"
  }

  // A fixed debug key, so each new APK from GitHub installs over the last one.
  signingConfigs {
    getByName("debug") {
      storeFile = file("debug.keystore")
      storePassword = "android"
      keyAlias = "androiddebugkey"
      keyPassword = "android"
    }
  }

  buildTypes {
    release {
      isMinifyEnabled = true
      proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
    }
  }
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
  implementation(libs.androidx.exifinterface)
  implementation(libs.androidx.lifecycle.runtime.compose)
  implementation(libs.androidx.lifecycle.viewmodel.compose)
  implementation(libs.androidx.material.icons.extended)
  implementation(libs.androidx.material3)
  implementation(libs.androidx.media3.common)
  implementation(libs.androidx.media3.effect)
  implementation(libs.androidx.media3.transformer)
  implementation(libs.kotlinx.collections.immutable)
  implementation(libs.mwdat.core)
  implementation(libs.mwdat.camera)
  implementation(libs.mwdat.mockdevice)
  // StageCam voice commands: offline speech recognition (Vosk) and its small English model
  // (~40 MB, packed into the APK's assets). JNA must be the Android AAR, with its native libs.
  implementation(libs.vosk.android) { artifact { type = "aar" } }
  implementation(libs.vosk.model.en)
  implementation(libs.jna) { artifact { type = "aar" } }
  testImplementation(libs.junit)
  androidTestImplementation(libs.androidx.ui.test.junit4)
  androidTestImplementation(libs.androidx.test.uiautomator)
  androidTestImplementation(libs.androidx.test.rules)
}
