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

import static org.junit.Assert.assertEquals;

import org.junit.Test;

/** Pure-Java coverage of parameter caching and process input validation. */
public class ProcessParamsTest {

    private final ProcessParams params = new ProcessParams();

    @Test
    public void defaultsMatchSpec() {
        assertEquals(30, params.noiseLevel);
        assertEquals(0, params.eeLevel);
        assertEquals(0, params.lightLevel);
        assertEquals(1.0f, params.saturation, 0.0f);
        assertEquals(1.0f, params.contrast, 0.0f);
    }

    @Test
    public void setOverridesAllFields() {
        params.set(10, 20, 30, 2.5f, 0.5f);
        assertEquals(10, params.noiseLevel);
        assertEquals(20, params.eeLevel);
        assertEquals(30, params.lightLevel);
        assertEquals(2.5f, params.saturation, 0.0f);
        assertEquals(0.5f, params.contrast, 0.0f);
    }

    @Test
    public void validNv21Passes() {
        byte[] yuv = new byte[64 * 48 * 3 / 2];
        assertEquals(ImagePostProcess.RESULT_OK,
                params.validate(ImageFormat.NV21.value, 64, 48, yuv));
    }

    @Test
    public void oversizedArrayPasses() {
        byte[] yuv = new byte[64 * 48 * 3 / 2 + 16];
        assertEquals(ImagePostProcess.RESULT_OK,
                params.validate(ImageFormat.NV21.value, 64, 48, yuv));
    }

    @Test
    public void unsupportedFormatsRejected() {
        byte[] yuv = new byte[64 * 48 * 3 / 2];
        assertEquals(ImagePostProcess.RESULT_UNSUPPORTED_FORMAT,
                params.validate(ImageFormat.NV12.value, 64, 48, yuv));
        assertEquals(ImagePostProcess.RESULT_UNSUPPORTED_FORMAT,
                params.validate(ImageFormat.I420.value, 64, 48, yuv));
        assertEquals(ImagePostProcess.RESULT_UNSUPPORTED_FORMAT,
                params.validate(0, 64, 48, yuv));
    }

    @Test
    public void nullArrayRejected() {
        assertEquals(ImagePostProcess.RESULT_INVALID_INPUT,
                params.validate(ImageFormat.NV21.value, 64, 48, null));
    }

    @Test
    public void invalidDimensionsRejected() {
        byte[] yuv = new byte[64 * 48 * 3 / 2];
        int nv21 = ImageFormat.NV21.value;
        assertEquals(ImagePostProcess.RESULT_INVALID_INPUT, params.validate(nv21, 0, 48, yuv));
        assertEquals(ImagePostProcess.RESULT_INVALID_INPUT, params.validate(nv21, 64, -2, yuv));
        assertEquals(ImagePostProcess.RESULT_INVALID_INPUT, params.validate(nv21, 63, 48, yuv));
        assertEquals(ImagePostProcess.RESULT_INVALID_INPUT, params.validate(nv21, 64, 47, yuv));
    }

    @Test
    public void undersizedArrayRejected() {
        byte[] yuv = new byte[64 * 48 * 3 / 2 - 1];
        assertEquals(ImagePostProcess.RESULT_INVALID_INPUT,
                params.validate(ImageFormat.NV21.value, 64, 48, yuv));
    }
}
