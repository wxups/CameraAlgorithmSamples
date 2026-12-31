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
 * Image format enumeration. Values match the aducam family
 * ({@code com.abupdate.aducam.ImageFormat}); the JNI layer maps them to the
 * algorithm's own format constants. Only {@link #NV21} is enabled for now.
 */
public enum ImageFormat {
    I420(1),
    NV12(3),
    NV21(4);

    public final int value;

    ImageFormat(int value) {
        this.value = value;
    }
}
