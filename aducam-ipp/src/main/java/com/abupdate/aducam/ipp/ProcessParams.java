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
package com.abupdate.aducam.ipp;

/**
 * Cached tuning parameters plus the pure-Java input validation for
 * {@link ImagePostProcess#process}. Kept free of native references so it is
 * unit-testable on the JVM.
 */
final class ProcessParams {
    int noiseLevel = 30;
    int eeLevel = 0;
    int lightLevel = 0;
    float saturation = 1.0f;
    float contrast = 1.0f;

    void set(int noiseLevel, int eeLevel, int lightLevel, float saturation, float contrast) {
        this.noiseLevel = noiseLevel;
        this.eeLevel = eeLevel;
        this.lightLevel = lightLevel;
        this.saturation = saturation;
        this.contrast = contrast;
    }

    /** Returns a {@code ImagePostProcess.RESULT_*} code; OK means the input is processable. */
    int validate(int formatValue, int width, int height, byte[] yuv) {
        if (formatValue != ImageFormat.NV21.value) {
            return ImagePostProcess.RESULT_UNSUPPORTED_FORMAT;
        }
        if (yuv == null || width <= 0 || height <= 0 || (width & 1) != 0 || (height & 1) != 0) {
            return ImagePostProcess.RESULT_INVALID_INPUT;
        }
        long required = (long) width * height * 3 / 2;
        if (yuv.length < required) {
            return ImagePostProcess.RESULT_INVALID_INPUT;
        }
        return ImagePostProcess.RESULT_OK;
    }
}
