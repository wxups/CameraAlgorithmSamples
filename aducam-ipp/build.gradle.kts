/*
 * Copyright 2026 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "com.abupdate.aducam.ipp"
    compileSdk = 37

    ndkVersion = "28.2.13676358"

    defaultConfig {
        // Aligned with the aducam family (aducam-fb); the FTZ libs ship there at 21.
        minSdk = 21
        consumerProguardFiles("consumer-rules.pro")

        ndk {
            // The FTZ post-processing SDK only ships arm libraries.
            abiFilters += listOf("arm64-v8a", "armeabi-v7a")
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    buildTypes {
        release {
            // The SDK itself is not minified; consumer-rules.pro protects the JNI
            // surface inside the consuming app's R8 pass.
            isMinifyEnabled = false
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }
}

dependencies {
    // Zero runtime dependencies: the AAR must integrate standalone.
    testImplementation(libs.junit)
}
