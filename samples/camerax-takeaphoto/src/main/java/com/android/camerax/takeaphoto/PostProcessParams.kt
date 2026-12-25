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
package com.android.camerax.takeaphoto

/**
 * Tunables for the FTZ image post-processing algorithm. Levels are 0-100; saturation and
 * contrast are multipliers in 0-5 where 1.0 leaves the image unchanged.
 */
data class PostProcessParams(
    val noiseLevel: Int = 30,
    val eeLevel: Int = 0,
    val lightLevel: Int = 0,
    val saturation: Float = 1.0f,
    val contrast: Float = 1.0f,
)
